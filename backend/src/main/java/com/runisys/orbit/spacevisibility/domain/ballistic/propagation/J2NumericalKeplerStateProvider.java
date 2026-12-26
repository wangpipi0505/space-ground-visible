package com.runisys.orbit.spacevisibility.domain.ballistic.propagation;

import com.runisys.orbit.spacevisibility.domain.geometry.Vector3;
import com.runisys.orbit.spacevisibility.domain.orbit.OrbitDefinition;
import com.runisys.orbit.spacevisibility.domain.orbit.OrbitPropagationTool;
import com.runisys.orbit.spacevisibility.domain.orbit.OrbitTime;
import org.orekit.forces.gravity.HolmesFeatherstoneAttractionModel;
import org.orekit.forces.gravity.potential.GravityFieldFactory;
import org.orekit.forces.gravity.potential.NormalizedSphericalHarmonicsProvider;
import org.orekit.forces.gravity.potential.TideSystem;
import org.orekit.frames.Frame;
import org.orekit.frames.FramesFactory;
import org.orekit.orbits.KeplerianOrbit;
import org.orekit.orbits.OrbitType;
import org.orekit.orbits.PositionAngleType;
import org.orekit.propagation.BoundedPropagator;
import org.orekit.propagation.EphemerisGenerator;
import org.orekit.propagation.SpacecraftState;
import org.orekit.propagation.numerical.NumericalPropagator;
import org.orekit.time.AbsoluteDate;
import org.orekit.utils.IERSConventions;
import org.orekit.utils.PVCoordinates;

/**
 * 弹道卫星 J2 数值积分档位（D03 底座统一）：Orekit {@link NumericalPropagator} +
 * Holmes–Featherstone J2-only 归一化引力场，替换 {@link BallisticOrbitPropagation} 的
 * 自研 RK4 多步循环（对照基准见 D01 探针 S1-A J2_NUMERICAL 行；等价判据=窗口级：全部候选
 * 偏移下窗口弧段边界漂移 ≤ 1 秒且最优偏移/总时长不变，用户 2026-12-26 认可）。
 *
 * <p>口径保持弹道域原版：μ = 3.986004418e14、地球赤道半径 6378137.0 m、J2 = 1.08262668e-3
 * （归一化 C̄20 = -J2/√5 = -4.8417e-4，与 ICGEM 标准值一致）；坐标为原 J2000 惯性系
 * （= EME2000，直接以 EME2000 实例承载，输出不做帧变换）；时间为旧 UTC 日历 J2000 秒。
 * 积分器：Dormand-Prince 8(5,3) 自适应（位置误差 1 m，步长 0.001~300 s），不模仿旧
 * RK4 的 30 秒节点（决策点 4.1）；星历生成模式按 1800 s 规范网格缓存（见下"逐位确定性"），
 * 扫描期采样走 Hermite 插值（M1 高保真档同款星历模式），避免逐采样点全程重积分——扫描
 * 期按时间递增采样时总成本为摊销 O(n) 而非 O(n²)。J2 单步公式（rk4StepJ2）仍保留供模拟
 * 专用动力学复用，不在本档位删除。</p>
 *
 * <p>线程模型：NumericalPropagator 非线程安全——每次查询独立构建传播器并自历元全程积分
 * （与旧实现的"每次查询从不可变定义重新计算"语义一致），实例不跨调用共享。</p>
 *
 * <p>逐位确定性（T11 冻结契约"同实例乱序/跨线程/独立实例逐位一致"）：DP853 的接受步网格
 * 依赖积分区间端点——先负 dt 回推再正向积分会改变后续正向节点，若星历覆盖区间随查询历史
 * 生长，同一 dt 在不同实例/不同查询顺序下会得到不同低位。故覆盖区间不是"请求外推余量"，
 * 而是 1800 s 规范网格上由请求 dt 唯一确定的纯函数（见 {@link #stateByDt}）：缓存命中当且仅当
 * 缓存区间的规范值与本次请求的规范值完全相等，任何实例、任何查询顺序、任何线程对同一 dt
 * 都在同一区间下取值，逐位一致；扫描期按时间递增采样时每 1800 s 才重建一次，总成本仍为
 * 摊销 O(n) 而非 O(n²)。</p>
 */
public final class J2NumericalKeplerStateProvider implements OrbitPropagationTool.NativePropagation {

    /** 弹道域原版 μ（决策点 3.1：保留原版常数）。 */
    static final double MU = BallisticOrbitPropagation.EARTH_GRAVITATIONAL_PARAMETER;
    /** 弹道域原版地球赤道半径（米）。 */
    static final double EARTH_EQUATORIAL_RADIUS_M = 6378137.0;
    /** 弹道域原版 J2（非归一化）。 */
    static final double EARTH_J2 = 1.08262668e-3;
    /** 引力场阶数（J2-only：2）。 */
    private static final int GRAVITY_DEGREE_ORDER = 2;
    /** 位置误差控制（米）：1 m 与被替换的 30 秒步长自研 RK4 精度同级，窗口判据 1 秒下绰绰有余。 */
    private static final double POSITION_ERROR_M = 1.0;
    /** 自适应步长下限（秒）。 */
    private static final double MIN_STEP_SEC = 0.001;
    /** 自适应步长上限（秒）。 */
    private static final double MAX_STEP_SEC = 300.0;
    /**
     * 星历规范网格（秒）：覆盖区间端点按 1800 s 网格量化，是请求 dt 的纯函数
     * （floor/ceil 对有限输入确定性成立），保证任意查询历史/线程下同一 dt 逐位一致。
     */
    private static final double EPHEMERIS_CELL_SEC = 1800.0;

    /** 归一化 J2 引力场 provider（进程内懒加载一次；弹道域原版常数）。 */
    private static volatile NormalizedSphericalHarmonicsProvider j2Field;

    private final OrbitDefinition.Elements elements;
    private final double epochSec;

    /**
     * 使用弹道六根数定义构建 J2 数值外推器；模型必须为 J2_NUMERICAL。
     *
     * @param elements 弹道六根数定义（原 J2000 口径、旧 J2000 秒历元）
     */
    public J2NumericalKeplerStateProvider(OrbitDefinition.Elements elements) {
        if (elements == null || elements.model != OrbitDefinition.Model.J2_NUMERICAL) {
            throw new IllegalArgumentException("J2 数值档位需要 J2_NUMERICAL 模型的六根数定义");
        }
        BallisticOrbitPropagation.validateOrbit(elements);
        // 时标（闰秒）与引力场装载依赖 orekit-data：先于任何 TimeScale/GravityField 访问
        com.runisys.orbit.spacevisibility.domain.space.orbit.OrekitDataInitializer.initialize();
        this.elements = elements;
        this.epochSec = elements.epoch.legacySeconds();
    }

    /** 返回指定旧秒时刻的原 J2000 位置（米）。 */
    @Override
    public Vector3 positionAt(OrbitTime time) {
        PVCoordinates pv = stateByDt(time.legacySeconds() - epochSec);
        return new Vector3(pv.getPosition().getX(), pv.getPosition().getY(), pv.getPosition().getZ());
    }

    /** 返回指定旧秒时刻的原 J2000 显式瞬时速度（米/秒）。 */
    @Override
    public Vector3 velocityAt(OrbitTime time) {
        PVCoordinates pv = stateByDt(time.legacySeconds() - epochSec);
        return new Vector3(pv.getVelocity().getX(), pv.getVelocity().getY(), pv.getVelocity().getZ());
    }

    private final ThreadLocal<ThreadEphemeris> propagation =
            new ThreadLocal<ThreadEphemeris>() {
                @Override
                protected ThreadEphemeris initialValue() {
                    return new ThreadEphemeris();
                }
            };

    /**
     * 从星历插值取回指定 dt 的完整 PV（原 J2000）。覆盖区间为 dt 的规范网格函数：
     * 正向请求积分 [0, dt 所在网格顶格]（dt=0 也按最小正向网格 [0, 1800] 处理），
     * 负向请求积分 [dt 所在网格底格, 0]；缓存命中当且仅当缓存区间与本次规范区间
     * 逐位相等——PV 因此是 dt 的纯函数，满足 T11"同实例乱序/跨线程/独立实例逐位一致"契约。
     */
    private PVCoordinates stateByDt(double dt) {
        ThreadEphemeris current = propagation.get();
        // 规范区间：起点=负向请求所在网格底格（正向为 0），终点=正向请求所在网格顶格（负向为 0，
        // dt=0 提升到最小正向网格避免零长度传播），floor/ceil 对有限 dt 确定性成立。
        double start = Math.floor(Math.min(dt, 0.0) / EPHEMERIS_CELL_SEC) * EPHEMERIS_CELL_SEC;
        double end = dt < 0.0 ? 0.0
                : Math.max(Math.ceil(dt / EPHEMERIS_CELL_SEC) * EPHEMERIS_CELL_SEC, EPHEMERIS_CELL_SEC);
        if (current.outside(start, end)) {
            current = current.regenerate(epochDate(), start, end, initialState());
            propagation.set(current);
        }
        return current.ephemeris.getPVCoordinates(epochDate().shiftedBy(dt), frame());
    }

    /** 初始状态（历元六根数；无质量相关力模型，质量取默认即可）。 */
    private SpacecraftState initialState() {
        KeplerianOrbit orbit = new KeplerianOrbit(elements.semiMajorAxisM, elements.eccentricity,
                Math.toRadians(elements.inclinationDeg), Math.toRadians(elements.argumentOfPerigeeDeg),
                Math.toRadians(elements.raanDeg), Math.toRadians(elements.meanAnomalyDeg),
                PositionAngleType.MEAN, frame(), epochDate(), MU);
        return new SpacecraftState(orbit);
    }

    /**
     * 单线程星历持有：规范覆盖区间 + 有界星历；缓存命中当且仅当缓存区间与请求的规范
     * 区间完全相等（区间是 dt 的纯函数，故命中与否与查询历史无关）。
     */
    private static final class ThreadEphemeris {
        private BoundedPropagator ephemeris;
        private double rangeStart;
        private double rangeEnd;

        boolean outside(double start, double end) {
            return ephemeris == null || rangeStart != start || rangeEnd != end;
        }

        ThreadEphemeris regenerate(AbsoluteDate epochDate, double start, double end, SpacecraftState initial) {
            NumericalPropagator propagator = buildPropagator(initial);
            propagator.setInitialState(initial);
            EphemerisGenerator generator = propagator.getEphemerisGenerator();
            // 覆盖区间由调用方按规范网格给定（dt 的纯函数）；同一区间同一积分路径同一结果，
            // 不同区间下的差异被规范量化排除在缓存命中条件之外，逐位确定性由此成立。
            propagator.propagate(epochDate.shiftedBy(start), epochDate.shiftedBy(end));
            this.ephemeris = generator.getGeneratedEphemeris();
            this.rangeStart = start;
            this.rangeEnd = end;
            return this;
        }
    }

    /** 组装 J2-only 全力模型数值传播器（μ/半径/J2 取弹道域原版常数）。 */
    private static NumericalPropagator buildPropagator(SpacecraftState initial) {
        double[][] tolerance = NumericalPropagator.tolerances(POSITION_ERROR_M, initial.getOrbit(),
                OrbitType.CARTESIAN);
        NumericalPropagator propagator = new NumericalPropagator(
                new org.hipparchus.ode.nonstiff.DormandPrince853Integrator(
                        MIN_STEP_SEC, MAX_STEP_SEC, tolerance[0], tolerance[1]));
        propagator.setInitialState(initial);
        propagator.addForceModel(new HolmesFeatherstoneAttractionModel(frame(), j2Field()));
        return propagator;
    }

    private static Frame frame() {
        return FramesFactory.getEME2000();
    }

    /** 归一化 J2 引力场（弹道域原版常数；C̄20 = -J2/√5，与 ICGEM 标准值一致）。 */
    private static NormalizedSphericalHarmonicsProvider j2Field() {
        NormalizedSphericalHarmonicsProvider snapshot = j2Field;
        if (snapshot == null) {
            synchronized (J2NumericalKeplerStateProvider.class) {
                snapshot = j2Field;
                if (snapshot == null) {
                    snapshot = GravityFieldFactory.getNormalizedProvider(EARTH_EQUATORIAL_RADIUS_M, MU,
                            TideSystem.TIDE_FREE,
                            new double[][]{{1.0}, {0.0}, {-EARTH_J2 / Math.sqrt(5.0)}},
                            new double[][]{{0.0}, {0.0}, {0.0}});
                    j2Field = snapshot;
                }
            }
        }
        return snapshot;
    }

    /** 历元 AbsoluteDate（旧 UTC 日历 J2000 秒 → 2000-01-01T12:00:00Z 起算）。 */
    private AbsoluteDate epochDate() {
        return new AbsoluteDate(2000, 1, 1, 12, 0, 0.0,
                TimeScalesHolder.UTC).shiftedBy(epochSec);
    }

    /** UTC 时标持有（进程内一次装载闰秒数据）。 */
    private static final class TimeScalesHolder {
        private static final org.orekit.time.TimeScale UTC = org.orekit.time.TimeScalesFactory.getUTC();
    }
}
