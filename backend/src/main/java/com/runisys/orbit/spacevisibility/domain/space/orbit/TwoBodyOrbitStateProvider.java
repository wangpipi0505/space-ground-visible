package com.runisys.orbit.spacevisibility.domain.space.orbit;

import com.runisys.orbit.spacevisibility.domain.geometry.Vector3;
import com.runisys.orbit.spacevisibility.domain.orbit.OrbitStateProvider;
import com.runisys.orbit.spacevisibility.domain.space.orbit.OrekitDataInitializer;
import java.time.Instant;
import org.hipparchus.util.FastMath;
import org.orekit.bodies.CelestialBodyFactory;
import org.orekit.forces.gravity.potential.NormalizedSphericalHarmonicsProvider;
import org.orekit.frames.Frame;
import org.orekit.frames.FramesFactory;
import org.orekit.orbits.KeplerianOrbit;
import org.orekit.orbits.PositionAngleType;
import org.orekit.propagation.SpacecraftState;
import org.orekit.propagation.analytical.KeplerianPropagator;
import org.orekit.time.AbsoluteDate;
import org.orekit.time.TimeScale;
import org.orekit.time.TimeScalesFactory;
import org.orekit.utils.Constants;
import org.orekit.utils.PVCoordinates;

/**
 * 二体外推档位（propagationMode=TWO_BODY，方案 M1）：Orekit {@link KeplerianPropagator}
 * 解析开普勒传播，供 2.1 目标可见窗口计算在缺省 J2 RK4 之外显式选择。
 *
 * <p>输入与缺省档位同一组历元六根数；解析开普勒传播只含中心引力（μ 取 WGS84），J2 及更高阶
 * 摄动、日月第三体、大气阻力、光压一律不参与——这正是该档位与 J2 RK4 / 高保真档位的结果差异
 * 来源，V7 效率评估以此量化档位间的位置差与耗时差。TLE 口径与本档位无关（恒 SGP4/SDP4）。</p>
 *
 * <p>坐标与速度契约与其余六根数档位一致：EME2000 惯性系传播，输出经
 * {@link SpaceTimeFrames#eme2000ToTeme} 的 Orekit 完整 PV 变换（同时变换位置与速度、含帧旋转项）
 * 转到 TEME；{@link #velocityAt} 返回解析开普勒速度（与活力公式严格一致），非位置差分。
 * 线程模型与 {@link KeplerOrbitStateProvider} 一致：每个计算线程持有独立传播器实例，
 * 并行查询不共享可变状态。</p>
 */
public final class TwoBodyOrbitStateProvider implements OrbitStateProvider {

    private static final Frame INERTIAL_FRAME = FramesFactory.getEME2000();
    private static final Frame OUTPUT_FRAME = FramesFactory.getTEME();

    private final TimeScale utc;
    private final KeplerianOrbit initialOrbit;
    private final ThreadLocal<KeplerianPropagator> propagation;

    /**
     * 使用历元六根数构建二体解析外推器，校验语义与缺省 J2 RK4 档位完全一致。
     *
     * @param semiMajorAxisM 半长轴，单位米
     * @param eccentricity 偏心率
     * @param inclinationDeg 轨道倾角，单位度
     * @param raanDeg 升交点赤经，单位度
     * @param argumentOfPerigeeDeg 近地点幅角，单位度
     * @param meanAnomalyDeg 历元平近点角，单位度
     * @param epoch 历元 UTC 时刻
     */
    public TwoBodyOrbitStateProvider(double semiMajorAxisM,
                                     double eccentricity,
                                     double inclinationDeg,
                                     double raanDeg,
                                     double argumentOfPerigeeDeg,
                                     double meanAnomalyDeg,
                                     Instant epoch) {
        KeplerOrbitStateProvider.validateElements(semiMajorAxisM, eccentricity, inclinationDeg,
                raanDeg, argumentOfPerigeeDeg, meanAnomalyDeg, epoch);
        OrekitDataInitializer.initialize();
        this.utc = TimeScalesFactory.getUTC();
        AbsoluteDate initialDate = SpaceTimeFrames.utcToAbsoluteDate(epoch, utc);
        this.initialOrbit = new KeplerianOrbit(semiMajorAxisM, eccentricity,
                FastMath.toRadians(inclinationDeg), FastMath.toRadians(argumentOfPerigeeDeg),
                FastMath.toRadians(raanDeg), FastMath.toRadians(meanAnomalyDeg),
                PositionAngleType.MEAN, INERTIAL_FRAME, initialDate, Constants.WGS84_EARTH_MU);
        this.propagation = new ThreadLocal<KeplerianPropagator>() {
            @Override
            protected KeplerianPropagator initialValue() {
                return new KeplerianPropagator(initialOrbit);
            }
        };
    }

    /** 解析开普勒外推的 EME2000 初始轨道；仅供测试断言帧变换链使用。 */
    KeplerianOrbit initialOrbit() {
        return initialOrbit;
    }

    /** 返回指定时刻的 TEME 系位置（米）：解析开普勒结果经完整 PV 变换的分量。 */
    @Override
    public Vector3 positionAt(Instant instant) {
        PVCoordinates pv = temePv(instant);
        return new Vector3(pv.getPosition().getX(), pv.getPosition().getY(), pv.getPosition().getZ());
    }

    /**
     * 返回指定时刻的 TEME 系显式瞬时速度（米/秒）。
     *
     * <p>解析开普勒速度直接取自传播器 PV（与活力公式严格一致），经完整 PV 变换含帧旋转项；
     * 与 {@code OrbitStateProvider.centralDifferenceVelocityAt} 的位置差分不是逐位相等，
     * 也不应相等——改动方案 A1 的契约测试以此为据。</p>
     */
    @Override
    public Vector3 velocityAt(Instant instant) {
        PVCoordinates pv = temePv(instant);
        return new Vector3(pv.getVelocity().getX(), pv.getVelocity().getY(), pv.getVelocity().getZ());
    }

    /** 一次解析传播取回 EME2000 完整 PV 并经完整 PV 变换转 TEME（位置米、速度米/秒）。 */
    private PVCoordinates temePv(Instant instant) {
        if (instant == null) {
            throw new IllegalArgumentException("外推时刻不能为空");
        }
        AbsoluteDate date = SpaceTimeFrames.utcToAbsoluteDate(instant, utc);
        PVCoordinates coordinates = propagation.get().propagate(date).getPVCoordinates();
        return SpaceTimeFrames.eme2000ToTeme(coordinates, date, INERTIAL_FRAME, OUTPUT_FRAME);
    }
}
