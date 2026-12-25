package com.runisys.orbit.spacevisibility.domain.space.orbit;

import com.runisys.orbit.spacevisibility.domain.geometry.Vector3;
import com.runisys.orbit.spacevisibility.domain.orbit.OrbitStateProvider;
import com.runisys.orbit.spacevisibility.domain.space.illumination.SolarGeometry;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.hipparchus.ode.nonstiff.DormandPrince853Integrator;
import org.orekit.attitudes.NadirPointing;
import org.orekit.bodies.CelestialBody;
import org.orekit.bodies.CelestialBodyFactory;
import org.orekit.bodies.OneAxisEllipsoid;
import org.orekit.data.DataContext;
import org.orekit.forces.drag.DragForce;
import org.orekit.forces.drag.IsotropicDrag;
import org.orekit.forces.gravity.HolmesFeatherstoneAttractionModel;
import org.orekit.forces.gravity.ThirdBodyAttraction;
import org.orekit.forces.gravity.potential.GravityFieldFactory;
import org.orekit.forces.gravity.potential.ICGEMFormatReader;
import org.orekit.forces.gravity.potential.NormalizedSphericalHarmonicsProvider;
import org.orekit.forces.radiation.IsotropicRadiationSingleCoefficient;
import org.orekit.forces.radiation.SolarRadiationPressure;
import org.orekit.frames.Frame;
import org.orekit.frames.FramesFactory;
import org.orekit.models.earth.atmosphere.NRLMSISE00;
import org.orekit.models.earth.atmosphere.data.CssiSpaceWeatherData;
import org.orekit.models.earth.atmosphere.data.CssiSpaceWeatherDataLoader;
import org.orekit.orbits.KeplerianOrbit;
import org.orekit.orbits.OrbitType;
import org.orekit.orbits.PositionAngleType;
import org.orekit.propagation.BoundedPropagator;
import org.orekit.propagation.EphemerisGenerator;
import org.orekit.propagation.SpacecraftState;
import org.orekit.propagation.numerical.NumericalPropagator;
import org.orekit.time.AbsoluteDate;
import org.orekit.time.TimeScale;
import org.orekit.time.TimeScalesFactory;
import org.orekit.utils.Constants;
import org.orekit.utils.IERSConventions;
import org.orekit.utils.PVCoordinates;

/**
 * 高保真外推档位（propagationMode=HIGH_FIDELITY，方案 M1）：Orekit
 * {@link NumericalPropagator} 自行组装的全力模型数值积分，即需求文档所称 HPOP。
 *
 * <p>力模型（版本随 M1 冻结）：引力场 EGM2008 截断 21x21（{@link HolmesFeatherstoneAttractionModel}，
 * 阶数为内部常量，用户 2026-12-25 决策不暴露配置）+ DE405 日月第三体（经
 * {@code SolarGeometry.ensureDe405Handles()} 唯一星历句柄）+ 大气阻力
 * ({@link DragForce} + {@link NRLMSISE00} + CSSI v1.2 空间天气) + 光压
 * ({@link SolarRadiationPressure}，球体航天器)；姿态默认对地指向
 * ({@link NadirPointing})；相对论与固体潮/海潮不启用（fes2004 仅既有下传用途）。</p>
 *
 * <p>力模型通用默认值（用户 2026-12-25 决策：暂不暴露用户配置）：质量 1000 kg、迎风面积
 * 10 m²、Cd 2.2、受晒面积 10 m²、Cr 1.3——同时记录进 {@link #metadata()} 结果元数据与
 * 算法说明，不只藏在代码常量里；默认参数下阻力/光压为量级正确的近似，适用边界见算法说明。</p>
 *
 * <p>积分与采样：Dormand-Prince 8(5,3) 自适应步长（位置误差控制 0.01 m，步长 0.001~300 秒）；
 * 星历生成模式（{@link EphemerisGenerator}）一次积分覆盖请求区间并外推余量，扫描期采样走
 * Hermite 插值，不再逐步积分；请求落在覆盖区间外时自历元重建覆盖（含区间两端的扩展余量），
 * 重建确定性由"同一积分路径同一结果"保证，查询顺序不同可能带来积分路径级（毫米级）差异。</p>
 *
 * <p>坐标与速度契约与其余六根数档位一致：EME2000 惯性系积分，输出经
 * {@link SpaceTimeFrames#eme2000ToTeme} 的 Orekit 完整 PV 变换转到 TEME；
 * {@link #velocityAt} 返回积分状态瞬时速度，非位置差分。</p>
 */
public final class HighFidelityOrbitStateProvider implements OrbitStateProvider {

    /** 力模型通用默认值（kg；用户 2026-12-25 决策）。 */
    public static final double DEFAULT_MASS_KG = 1000.0;
    /** 迎风面积默认值（m²，阻力）。 */
    public static final double DEFAULT_DRAG_AREA_M2 = 10.0;
    /** 阻力系数默认值 Cd。 */
    public static final double DEFAULT_DRAG_CD = 2.2;
    /** 受晒面积默认值（m²，光压；与迎风面积同值）。 */
    public static final double DEFAULT_SRP_AREA_M2 = 10.0;
    /** 反射系数默认值 Cr。 */
    public static final double DEFAULT_SRP_CR = 1.3;
    /** 引力场阶数内部常量（方案冻结 21x21）。 */
    public static final int GRAVITY_DEGREE_ORDER = 21;
    /** 引力场文件名（ICGEM 截断版，溯源见 test-data/gravity/EGM2008-t21x21.provenance.txt）。 */
    public static final String GRAVITY_FILE_NAME = "EGM2008-t21x21.gfc";
    /** 引力场标识（进结果元数据）。 */
    public static final String GRAVITY_FIELD_ID = "EGM2008-t21x21 (21x21)";
    /** CSSI 空间天气文件名（随 orekit-data 数据包入库）。 */
    public static final String SPACE_WEATHER_FILE_NAME = "SpaceWeather-All-v1.2.txt";
    static final String SPACE_WEATHER_FILE_PATTERN = "^SpaceWeather-All-v1\\.2\\.txt$";
    /** 数据新鲜度阈值：距最近实测空间天气超过该天数时输出预测通量提示（方案 M1：90 天）。 */
    public static final int WEATHER_OBSERVATION_STALE_DAYS = 90;
    /** 位置误差控制（米）——自适应积分器的相对/绝对误差基准。 */
    private static final double POSITION_ERROR_M = 0.01;
    /** 自适应积分器步长下限（秒）。 */
    private static final double MIN_STEP_SEC = 0.001;
    /** 自适应积分器步长上限（秒）。 */
    private static final double MAX_STEP_SEC = 300.0;
    /** 星历首次生成时请求点之外的初始余量（秒）。 */
    private static final double INITIAL_HORIZON_SEC = 3600.0;
    /** 星历扩展时请求点之外的余量（秒），避免逐采样点反复重建。 */
    private static final double EXTENSION_MARGIN_SEC = 3600.0;

    private static final Frame INERTIAL_FRAME = FramesFactory.getEME2000();
    private static final Frame OUTPUT_FRAME = FramesFactory.getTEME();

    /** 引力场 provider（进程内懒加载一次；文件 27KB，装载代价可忽略）。 */
    private static volatile NormalizedSphericalHarmonicsProvider gravityProvider;
    /** 力模型/数据溯源元数据（进程内懒加载一次）。 */
    private static volatile HighFidelityEphemerisMetadata metadata;

    private final TimeScale utc;
    private final AbsoluteDate epochDate;
    private final SpacecraftState initialState;
    private final ThreadLocal<ThreadEphemeris> propagation;

    /**
     * 使用历元六根数构建高保真数值外推器，校验语义与缺省 J2 RK4 档位完全一致。
     *
     * @param semiMajorAxisM 半长轴，单位米
     * @param eccentricity 偏心率
     * @param inclinationDeg 轨道倾角，单位度
     * @param raanDeg 升交点赤经，单位度
     * @param argumentOfPerigeeDeg 近地点幅角，单位度
     * @param meanAnomalyDeg 历元平近点角，单位度
     * @param epoch 历元 UTC 时刻
     */
    public HighFidelityOrbitStateProvider(double semiMajorAxisM,
                                          double eccentricity,
                                          double inclinationDeg,
                                          double raanDeg,
                                          double argumentOfPerigeeDeg,
                                          double meanAnomalyDeg,
                                          Instant epoch) {
        KeplerOrbitStateProvider.validateElements(semiMajorAxisM, eccentricity, inclinationDeg,
                raanDeg, argumentOfPerigeeDeg, meanAnomalyDeg, epoch);
        OrekitDataInitializer.initialize();
        SolarGeometry.ensureDe405Handles();
        this.utc = TimeScalesFactory.getUTC();
        this.epochDate = SpaceTimeFrames.utcToAbsoluteDate(epoch, utc);
        KeplerianOrbit orbit = new KeplerianOrbit(semiMajorAxisM, eccentricity,
                Math.toRadians(inclinationDeg), Math.toRadians(argumentOfPerigeeDeg),
                Math.toRadians(raanDeg), Math.toRadians(meanAnomalyDeg),
                PositionAngleType.MEAN, INERTIAL_FRAME, epochDate, Constants.WGS84_EARTH_MU);
        // 质量显式取通用默认值：阻力/光压加速度与质量成反比，不得依赖 Orekit 内部缺省
        this.initialState = new SpacecraftState(orbit, DEFAULT_MASS_KG);
        this.propagation = new ThreadLocal<ThreadEphemeris>() {
            @Override
            protected ThreadEphemeris initialValue() {
                return new ThreadEphemeris();
            }
        };
    }

    /** 返回指定时刻的 TEME 系位置（米）：星历插值结果经完整 PV 变换的分量。 */
    @Override
    public Vector3 positionAt(Instant instant) {
        PVCoordinates pv = temePv(instant);
        return new Vector3(pv.getPosition().getX(), pv.getPosition().getY(), pv.getPosition().getZ());
    }

    /**
     * 返回指定时刻的 TEME 系显式瞬时速度（米/秒）。
     *
     * <p>速度取自数值积分状态（Dormand-Prince 8(5,3) 同时推进位置与速度），经完整 PV 变换
     * 含帧旋转项；星历插值本身按 Hermite 同时插值位置与速度。与
     * {@code OrbitStateProvider.centralDifferenceVelocityAt} 的位置差分不是逐位相等，
     * 也不应相等——改动方案 A1 的契约测试以此为据。</p>
     */
    @Override
    public Vector3 velocityAt(Instant instant) {
        PVCoordinates pv = temePv(instant);
        return new Vector3(pv.getVelocity().getX(), pv.getVelocity().getY(), pv.getVelocity().getZ());
    }

    /** 一次星历插值取回 EME2000 完整 PV 并经完整 PV 变换转 TEME（位置米、速度米/秒）。 */
    private PVCoordinates temePv(Instant instant) {
        if (instant == null) {
            throw new IllegalArgumentException("外推时刻不能为空");
        }
        AbsoluteDate date = SpaceTimeFrames.utcToAbsoluteDate(instant, utc);
        ThreadEphemeris current = propagation.get();
        if (current.outside(date)) {
            current = current.regenerate(epochDate, date, initialState);
            propagation.set(current);
        }
        PVCoordinates coordinates = current.ephemeris.getPVCoordinates(date, INERTIAL_FRAME);
        return SpaceTimeFrames.eme2000ToTeme(coordinates, date, INERTIAL_FRAME, OUTPUT_FRAME);
    }

    /**
     * 力模型与数据溯源元数据（进程内懒加载一次，只读共享）。
     *
     * @return 元数据快照；空间天气日期在数据装载失败时为 null
     */
    public static HighFidelityEphemerisMetadata metadata() {
        HighFidelityEphemerisMetadata snapshot = metadata;
        if (snapshot == null) {
            synchronized (HighFidelityOrbitStateProvider.class) {
                snapshot = metadata;
                if (snapshot == null) {
                    OrekitDataInitializer.initialize();
                    CssiSpaceWeatherDataLoader loader =
                            new CssiSpaceWeatherDataLoader(TimeScalesFactory.getUTC());
                    // loader 构造只收 UTC 时标；供给文件由本类显式声明的 v1.2 文件名模式筛选
                    DataContext.getDefault().getDataProvidersManager()
                            .feed(SPACE_WEATHER_FILE_PATTERN, loader);
                    snapshot = new HighFidelityEphemerisMetadata(
                            GRAVITY_FIELD_ID,
                            GRAVITY_FILE_NAME,
                            SPACE_WEATHER_FILE_NAME,
                            isoOrNull(loader.getLastObservedDate()),
                            isoOrNull(loader.getLastDailyPredictedDate()),
                            "mass=1000kg, dragArea=10m2, Cd=2.2, srpArea=10m2, Cr=1.3");
                    metadata = snapshot;
                }
            }
        }
        return snapshot;
    }

    /**
     * 针对给定计算历元的空间天气新鲜度提示（规则见 {@link HighFidelityEphemerisMetadata}）。
     *
     * @param epochUtc 计算历元（UTC）
     * @return 提示文案列表；可能为空
     */
    public static List<String> weatherWarningsFor(Instant epochUtc) {
        HighFidelityEphemerisMetadata snapshot = metadata();
        return weatherWarningsFor(epochUtc, snapshot.getSpaceWeatherLastObservedUtc(),
                snapshot.getSpaceWeatherLastDailyPredictedUtc());
    }

    /** 新鲜度规则本体：日期为 null（数据装载失败）时仅给出装载异常提示。 */
    static List<String> weatherWarningsFor(Instant epochUtc, String lastObservedUtc, String lastPredictedUtc) {
        List<String> warnings = new ArrayList<String>();
        if (lastObservedUtc == null || lastPredictedUtc == null) {
            warnings.add("空间天气数据装载失败，大气阻力按缺省输入计算，请检查 orekit-data 数据目录");
            return warnings;
        }
        Instant lastObserved = Instant.parse(lastObservedUtc);
        Instant lastPredicted = Instant.parse(lastPredictedUtc);
        if (epochUtc.isAfter(lastPredicted)) {
            warnings.add("计算历元 " + epochUtc + " 晚于空间天气预测终点 " + lastPredictedUtc
                    + "，大气阻力精度不可用，请更新数据文件");
            return warnings;
        }
        if (epochUtc.isAfter(lastObserved)) {
            long staleDays = Duration.between(lastObserved, epochUtc).toDays();
            if (staleDays > WEATHER_OBSERVATION_STALE_DAYS) {
                warnings.add("计算历元距最近实测空间天气 " + lastObservedUtc + " 已 " + staleDays
                        + " 天（超过 " + WEATHER_OBSERVATION_STALE_DAYS + " 天），该时段通量为预测值");
            }
            return warnings;
        }
        long outdatedDays = Duration.between(lastObserved, epochUtc).toDays();
        if (outdatedDays > WEATHER_OBSERVATION_STALE_DAYS) {
            warnings.add("空间天气文件最近实测时刻 " + lastObservedUtc + " 距计算历元已 "
                    + outdatedDays + " 天，数据文件长期未更新，请按台账更新机制刷新");
        }
        return warnings;
    }

    /** 引力场 provider 懒加载：ICGEM 截断文件按 21x21 归一化读取。 */
    private static NormalizedSphericalHarmonicsProvider egm2008Provider() {
        NormalizedSphericalHarmonicsProvider snapshot = gravityProvider;
        if (snapshot == null) {
            synchronized (HighFidelityOrbitStateProvider.class) {
                snapshot = gravityProvider;
                if (snapshot == null) {
                    ICGEMFormatReader reader = new ICGEMFormatReader(GRAVITY_FILE_NAME, false);
                    DataContext.getDefault().getDataProvidersManager()
                            .feed(reader.getSupportedNames(), reader);
                    // Orekit 12 引力位重构：读入器进 data providers，归一化 provider 经工厂截断获取
                    snapshot = GravityFieldFactory.getNormalizedProvider(
                            GRAVITY_DEGREE_ORDER, GRAVITY_DEGREE_ORDER);
                    gravityProvider = snapshot;
                }
            }
        }
        return snapshot;
    }

    /** NRLMSISE-00 大气模型：CSSI v1.2 空间天气输入 + DE405 太阳 + WGS84 地球。 */
    private static NRLMSISE00 nrlmsise00(CelestialBody sun, OneAxisEllipsoid wgs84) {
        return new NRLMSISE00(new CssiSpaceWeatherData(SPACE_WEATHER_FILE_PATTERN), sun, wgs84);
    }

    private static String isoOrNull(AbsoluteDate date) {
        return date == null ? null : date.toString();
    }

    /**
     * 单线程星历持有：覆盖区间 + 有界星历；请求落在区间外时自历元重建并外推余量。
     * 重建确定性：同一覆盖区间由同一积分路径得到，逐位一致；区间不同则积分路径不同，
     * 差异为积分路径级（毫米级），不影响可见性判定阈值。
     */
    private static final class ThreadEphemeris {
        private BoundedPropagator ephemeris;
        private AbsoluteDate rangeStart;
        private AbsoluteDate rangeEnd;

        boolean outside(AbsoluteDate date) {
            return ephemeris == null || date.compareTo(rangeStart) < 0 || date.compareTo(rangeEnd) > 0;
        }

        ThreadEphemeris regenerate(AbsoluteDate epochDate, AbsoluteDate request, SpacecraftState initialState) {
            NumericalPropagator propagator = buildPropagatorFor(initialState);
            propagator.setInitialState(initialState);
            EphemerisGenerator generator = propagator.getEphemerisGenerator();
            AbsoluteDate newStart = rangeStart == null ? earlierOf(epochDate, request) : earlierOf(rangeStart, request);
            AbsoluteDate requestEnd = request.compareTo(epochDate) > 0 ? request : epochDate;
            double horizon = ephemeris == null ? INITIAL_HORIZON_SEC : EXTENSION_MARGIN_SEC;
            AbsoluteDate newEnd = laterOf(rangeEnd == null ? null : rangeEnd,
                    requestEnd.shiftedBy(horizon));
            newEnd = laterOf(newEnd, epochDate.shiftedBy(INITIAL_HORIZON_SEC));
            propagator.propagate(newStart, newEnd);
            BoundedPropagator generated = generator.getGeneratedEphemeris();
            this.ephemeris = generated;
            this.rangeStart = generated.getMinDate();
            this.rangeEnd = generated.getMaxDate();
            return this;
        }
    }

    /** 以给定初始状态构建传播器（force model 装配共享，初始状态由线程注入）。 */
    private static NumericalPropagator buildPropagatorFor(SpacecraftState initialState) {
        SolarGeometry.ensureDe405Handles();
        CelestialBody sun = CelestialBodyFactory.getSun();
        CelestialBody moon = CelestialBodyFactory.getMoon();
        OneAxisEllipsoid wgs84 = new OneAxisEllipsoid(
                Constants.WGS84_EARTH_EQUATORIAL_RADIUS,
                Constants.WGS84_EARTH_FLATTENING,
                FramesFactory.getITRF(IERSConventions.IERS_2010, true));
        double[][] tolerance = NumericalPropagator.tolerances(POSITION_ERROR_M,
                initialState.getOrbit(), OrbitType.CARTESIAN);
        NumericalPropagator propagator = new NumericalPropagator(
                new DormandPrince853Integrator(MIN_STEP_SEC, MAX_STEP_SEC, tolerance[0], tolerance[1]));
        propagator.setAttitudeProvider(new NadirPointing(INERTIAL_FRAME, wgs84));
        propagator.addForceModel(new HolmesFeatherstoneAttractionModel(INERTIAL_FRAME, egm2008Provider()));
        propagator.addForceModel(new ThirdBodyAttraction(sun));
        propagator.addForceModel(new ThirdBodyAttraction(moon));
        propagator.addForceModel(new DragForce(nrlmsise00(sun, wgs84),
                new IsotropicDrag(DEFAULT_DRAG_AREA_M2, DEFAULT_DRAG_CD)));
        propagator.addForceModel(new SolarRadiationPressure(sun, wgs84,
                new IsotropicRadiationSingleCoefficient(DEFAULT_SRP_AREA_M2, DEFAULT_SRP_CR)));
        return propagator;
    }

    private static AbsoluteDate earlierOf(AbsoluteDate left, AbsoluteDate right) {
        return left.compareTo(right) <= 0 ? left : right;
    }

    private static AbsoluteDate laterOf(AbsoluteDate left, AbsoluteDate right) {
        if (left == null) {
            return right;
        }
        return left.compareTo(right) >= 0 ? left : right;
    }
}
