package com.runisys.orbit.spacevisibility.domain.ballistic.propagation;

import com.runisys.orbit.spacevisibility.domain.geometry.Vector3;
import com.runisys.orbit.spacevisibility.domain.orbit.OrbitDefinition;
import com.runisys.orbit.spacevisibility.domain.orbit.OrbitPropagationTool;
import com.runisys.orbit.spacevisibility.domain.orbit.OrbitTime;
import org.orekit.orbits.KeplerianOrbit;
import org.orekit.orbits.PositionAngleType;
import org.orekit.propagation.SpacecraftState;
import org.orekit.propagation.analytical.KeplerianPropagator;
import org.orekit.time.AbsoluteDate;
import org.orekit.utils.PVCoordinates;

/**
 * 弹道卫星二体外推档位（D02 底座统一）：Orekit {@link KeplerianPropagator} 解析开普勒传播，
 * 替换 {@link BallisticOrbitPropagation} 的自研二体分支（对照基准见 D01 探针 S1-A TWO_BODY 行，
 * 等价判据=状态级 1e-9 相对，用户 2026-12-26 认可）。
 *
 * <p>口径保持弹道域原版：μ = 3.986004418e14（决策点 3.1，保留弹道域常数，不统一为 WGS84 值——
 * μ 敏感性实测两者位置差仅毫米级@1h，见 D01）；坐标为原 J2000 惯性系（与 EME2000 同为地心
 * J2000 惯性系，直接以 EME2000 实例承载，输出不做帧变换）；时间为旧 UTC 日历 J2000 秒。
 * 解析开普勒与自研活力公式在同一 μ/同一根数下数学等价，仅开普勒方程求根与浮点取整路径
 * 不同（状态级 1e-9 相对以内）。解析二体与绝对历元原点无关：积分起点取 Orekit 的
 * {@link AbsoluteDate#J2000_EPOCH}、目标点按 dt 平移，纯 dt 语义，不依赖时标数据文件。</p>
 *
 * <p>线程模型：每个计算线程持有独立传播器实例（解析传播无共享可变状态，实例轻量）。</p>
 */
public final class TwoBodyKeplerStateProvider implements OrbitPropagationTool.NativePropagation {

    /** 弹道域原版 μ（决策点 3.1：保留原版常数；与空间域 WGS84 值差 3e-6 相对，实测毫米级@1h）。 */
    static final double MU = BallisticOrbitPropagation.EARTH_GRAVITATIONAL_PARAMETER;

    private final OrbitDefinition.Elements elements;
    private final ThreadLocal<KeplerianPropagator> propagation;

    /**
     * 使用弹道六根数定义构建二体解析外推器；模型必须为 TWO_BODY。
     *
     * @param elements 弹道六根数定义（原 J2000 口径、旧 J2000 秒历元）
     */
    public TwoBodyKeplerStateProvider(OrbitDefinition.Elements elements) {
        if (elements == null || elements.model != OrbitDefinition.Model.TWO_BODY) {
            throw new IllegalArgumentException("二体档位需要 TWO_BODY 模型的六根数定义");
        }
        BallisticOrbitPropagation.validateOrbit(elements);
        this.elements = elements;
        this.propagation = new ThreadLocal<KeplerianPropagator>() {
            @Override
            protected KeplerianPropagator initialValue() {
                return new KeplerianPropagator(initialOrbit());
            }
        };
    }

    /** 历元时刻的 EME2000 开普勒轨道（μ 取弹道域原版常数；积分历元原点任取，见类注释）。 */
    private KeplerianOrbit initialOrbit() {
        return new KeplerianOrbit(elements.semiMajorAxisM, elements.eccentricity,
                Math.toRadians(elements.inclinationDeg), Math.toRadians(elements.argumentOfPerigeeDeg),
                Math.toRadians(elements.raanDeg), Math.toRadians(elements.meanAnomalyDeg),
                PositionAngleType.MEAN, org.orekit.frames.FramesFactory.getEME2000(),
                AbsoluteDate.J2000_EPOCH, MU);
    }

    /** 返回指定旧秒时刻的原 J2000 位置（米）：解析开普勒结果直接输出，不做帧变换。 */
    @Override
    public Vector3 positionAt(OrbitTime time) {
        PVCoordinates pv = state(time);
        return new Vector3(pv.getPosition().getX(), pv.getPosition().getY(), pv.getPosition().getZ());
    }

    /**
     * 返回指定旧秒时刻的原 J2000 显式瞬时速度（米/秒）。
     * Orekit 解析开普勒速度与自研活力公式在同一根数下数学等价（状态级 1e-9 相对以内）。
     */
    @Override
    public Vector3 velocityAt(OrbitTime time) {
        PVCoordinates pv = state(time);
        return new Vector3(pv.getVelocity().getX(), pv.getVelocity().getY(), pv.getVelocity().getZ());
    }

    /** 一次解析传播取回完整 PV（dt = 旧秒时刻 − 历元旧秒，正负双向均可）。 */
    private PVCoordinates state(OrbitTime time) {
        return stateByDt(time.legacySeconds() - elements.epoch.legacySeconds());
    }

    private PVCoordinates stateByDt(double dt) {
        if (!Double.isFinite(dt)) {
            // 旧兼容口径（legacyNonFinitePosition 契约）：非有限时间沿历史行为传播 NaN，
            // 不进入 Orekit 传播器（其对非有限目标时刻会抛异常而非透传）。
            org.hipparchus.geometry.euclidean.threed.Vector3D nan =
                    new org.hipparchus.geometry.euclidean.threed.Vector3D(Double.NaN, Double.NaN, Double.NaN);
            return new PVCoordinates(nan, nan);
        }
        SpacecraftState state = propagation.get().propagate(AbsoluteDate.J2000_EPOCH.shiftedBy(dt));
        return state.getPVCoordinates();
    }

    /**
     * 旧公有入口的非有限时间兼容（D02）：dt 直通（不经 OrbitTime 构造的有限性校验），
     * 保持 legacyNonFinitePosition 的 NaN 透传历史行为。
     */
    static Vector3 positionAtRawDt(OrbitDefinition.Elements elements, double dt) {
        TwoBodyKeplerStateProvider provider = new TwoBodyKeplerStateProvider(elements);
        PVCoordinates pv = provider.stateByDt(dt);
        return new Vector3(pv.getPosition().getX(), pv.getPosition().getY(), pv.getPosition().getZ());
    }
}
