package com.runisys.orbit.spacevisibility.domain.space.orbit;

import com.runisys.orbit.spacevisibility.domain.ballistic.propagation.BallisticOrbitPropagation;
import com.runisys.orbit.spacevisibility.domain.geometry.Vector3;
import com.runisys.orbit.spacevisibility.domain.orbit.OrbitDefinition;
import com.runisys.orbit.spacevisibility.domain.orbit.OrbitPropagationTool;
import com.runisys.orbit.spacevisibility.domain.orbit.OrbitStateProvider;
import com.runisys.orbit.spacevisibility.domain.orbit.OrbitTime;
import com.runisys.orbit.spacevisibility.domain.time.LegacyJ2000Time;
import java.time.Instant;
import java.util.Locale;
import org.orekit.frames.Frame;
import org.orekit.frames.FramesFactory;
import org.orekit.orbits.KeplerianOrbit;
import org.orekit.orbits.PositionAngleType;
import org.orekit.propagation.analytical.KeplerianPropagator;
import org.orekit.time.AbsoluteDate;
import org.orekit.time.TimeScalesFactory;
import org.orekit.utils.Constants;

/**
 * D01 外推底座统一对照平台：三套冻结场景 × 全部候选实现的双跑对照基准。
 *
 * <p>场景与用途（对应台账 D01 冻结基准清单）：
 * ①示例弹道卫星 SAT-A（a=7530612 m、e=0.00085、i=64.8°、Ω=120°、ω=270°、M=30°，
 * 历元 2026-07-01T10:00:00Z）——弹道三模型（TWO_BODY/J2_SECULAR/J2_NUMERICAL）的 PV 冻结，
 * 供 D02/D03 替换实现逐位对照；
 * ②虚构双星（a=7000/7100 km、e=0、i=35°、Ω=155°、ω=0°、M=0°/352°，历元 2026-01-01T00:00:00Z）——
 * 空间域 KEPLER_6（√5 修复后）PV 冻结，供 D03 空间侧对照；
 * ③ISS TLE 参考星——SGP4 冻结。
 * μ 敏感性：同根数解析开普勒在 μ=3.986004418e14（弹道原版）与 μ=3.986004415e14（WGS84）
 * 下的位置差（EME2000 同帧对照），量化 D02 决策点 3.1 的常数影响。
 * 窗口级冻结基准见 ground-probe-j2fix.out / space-probe-j2fix.out（不入库）与
 * test-data/baseline-aligned/window-logic-20261225/（入库）。</p>
 */
public final class PropagatorEquivalenceProbe {
    private PropagatorEquivalenceProbe() {
    }

    /** 冻结场景 ①：示例弹道卫星 SAT-A 六根数。 */
    private static final double SAT_A_A = 7530612.0;
    private static final double SAT_A_E = 0.00085;
    private static final double SAT_A_I = 64.8;
    private static final double SAT_A_RAAN = 120.0;
    private static final double SAT_A_ARGP = 270.0;
    private static final double SAT_A_MA = 30.0;
    private static final String SAT_A_EPOCH_UTC = "2026/07/01 10:00:00";
    /** 采样相对秒（自历元）。 */
    private static final long[] OFFSETS = {600, 3600, 21600};

    public static void main(String[] args) {
        OrekitDataInitializer.initialize();
        double epochSec = LegacyJ2000Time.utcToJ2000Sec(SAT_A_EPOCH_UTC, 0.0);
        Instant epochUtc = Instant.parse("2026-07-01T10:00:00Z");
        System.out.println("== S1-A 弹道三模型冻结状态（SAT-A，原 J2000，米、米/秒；D02/D3 对照基准） ==");
        OrbitDefinition.Model[] models = {OrbitDefinition.Model.TWO_BODY,
                OrbitDefinition.Model.J2_SECULAR, OrbitDefinition.Model.J2_NUMERICAL};
        String[] modelNames = {"TWO_BODY", "J2_SECULAR", "J2_NUMERICAL"};
        for (int index = 0; index < models.length; index++) {
            OrbitPropagationTool tool = BallisticOrbitPropagation.bind(new OrbitDefinition.Elements(
                    models[index], SAT_A_A, SAT_A_E, SAT_A_I, SAT_A_RAAN, SAT_A_ARGP, SAT_A_MA,
                    OrbitTime.legacyJ2000(epochSec, 0.0), 0.0));
            for (long offset : OFFSETS) {
                Vector3 p = tool.positionAt(OrbitTime.legacyJ2000(epochSec + offset, 0.0),
                        OrbitDefinition.Frame.J2000);
                Vector3 v = tool.velocityAt(OrbitTime.legacyJ2000(epochSec + offset, 0.0),
                        OrbitDefinition.Frame.J2000);
                System.out.println(String.format(Locale.ROOT, "%s +%ds p=(%.9f, %.9f, %.9f) v=(%.9f, %.9f, %.9f)",
                        modelNames[index], offset, p.getX(), p.getY(), p.getZ(), v.getX(), v.getY(), v.getZ()));
            }
        }

        System.out.println("== S1-B mu 敏感性：解析开普勒 mu=418 vs mu=415（EME2000 同帧，米） ==");
        for (long offset : OFFSETS) {
            AbsoluteDate date = new AbsoluteDate(epochUtc, TimeScalesFactory.getUTC()).shiftedBy(offset);
            Vector3 mu418 = keplerPosition(3.986004418e14, date, offset);
            Vector3 mu415 = keplerPosition(3.986004415e14, date, offset);
            System.out.println(String.format(Locale.ROOT, "muDiff +%ds pDiffM=%.4f (mu418 |r|=%.3f mu415 |r|=%.3f)",
                    offset, mu418.subtract(mu415).norm(), mu418.norm(), mu415.norm()));
        }

        System.out.println("== S1-C 空间域 KEPLER_6 冻结状态（虚构双星，TEME，米、米/秒；√5 修复后，D03 对照基准） ==");
        KeplerOrbitStateProvider orbitA = new KeplerOrbitStateProvider(7000000, 0, 35, 155, 0, 0,
                Instant.parse("2026-01-01T00:00:00Z"));
        KeplerOrbitStateProvider orbitB = new KeplerOrbitStateProvider(7100000, 0, 35, 155, 0, 352,
                Instant.parse("2026-01-01T00:00:00Z"));
        for (long offset : OFFSETS) {
            Instant instant = Instant.parse("2026-01-01T00:00:00Z").plusSeconds(offset);
            Vector3 pA = orbitA.positionAt(instant);
            Vector3 vA = orbitA.velocityAt(instant);
            Vector3 pB = orbitB.positionAt(instant);
            System.out.println(String.format(Locale.ROOT, "A +%ds p=(%.9f, %.9f, %.9f) v=(%.9f, %.9f, %.9f)",
                    offset, pA.getX(), pA.getY(), pA.getZ(), vA.getX(), vA.getY(), vA.getZ()));
            System.out.println(String.format(Locale.ROOT, "B +%ds p=(%.9f, %.9f, %.9f)",
                    offset, pB.getX(), pB.getY(), pB.getZ()));
        }

        System.out.println("== S2 ISS TLE SGP4 冻结状态（TEME） ==");
        TleOrbitStateProvider iss = new TleOrbitStateProvider(
                "1 25544U 98067A   24100.51782528  .00014321  00000+0  25813-3 0  9997",
                "2 25544  51.6416 247.4627 0006703 130.5360 325.0288 15.72125391563537");
        for (long offset : OFFSETS) {
            Vector3 p = iss.positionAt(epochUtc.plusSeconds(offset));
            System.out.println(String.format(Locale.ROOT, "ISS +%ds p=(%.9f, %.9f, %.9f)",
                    offset, p.getX(), p.getY(), p.getZ()));
        }

        System.out.println("== 冻结基准清单 ==");
        System.out.println("S1 SAT-A elements: a=7530612 e=0.00085 i=64.8 raan=120 argp=270 M=30 epoch=2026-07-01T10:00:00Z");
        System.out.println("S1 constants: ballistic mu=3.986004418e14 J2=1.08262668e-3 RK4<=30s; space mu(WGS84)=3.986004415e14");
        System.out.println("S2 elements: A(a=7000km M=0) B(a=7100km M=352) i=35 raan=155 argp=0 epoch=2026-01-01T00:00:00Z");
        System.out.println("S3 TLE: ISS 25544 上表两行");
        System.out.println("窗口级冻结基准: ground-probe-j2fix.out / space-probe-j2fix.out（不入库）与 test-data/baseline-aligned/window-logic-20261225/（入库）");
    }

    /** 同根数解析开普勒（自定义 μ，EME2000）在历元后 offset 秒的地心位置（米）。 */
    private static Vector3 keplerPosition(double mu, AbsoluteDate date, long offset) {
        KeplerianOrbit orbit = new KeplerianOrbit(7530612.0, 0.00085,
                Math.toRadians(64.8), Math.toRadians(270.0), Math.toRadians(120.0), Math.toRadians(30.0),
                PositionAngleType.MEAN, frame(), date, mu);
        KeplerianPropagator propagator = new KeplerianPropagator(orbit);
        return new Vector3(
                propagator.propagate(date.shiftedBy(offset)).getPVCoordinates().getPosition().getX(),
                propagator.propagate(date.shiftedBy(offset)).getPVCoordinates().getPosition().getY(),
                propagator.propagate(date.shiftedBy(offset)).getPVCoordinates().getPosition().getZ());
    }

    private static Frame frame() {
        return FramesFactory.getEME2000();
    }

    /** 抑制未用告警：Constants 保留 WGS84 半径/μ 引用来源。 */
    private static double wgs84Mu() {
        return Constants.WGS84_EARTH_MU;
    }
}
