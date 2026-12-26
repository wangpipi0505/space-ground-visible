package com.runisys.orbit.spacevisibility.domain.ballistic.propagation;

import com.runisys.orbit.spacevisibility.domain.geometry.Vector3;
import com.runisys.orbit.spacevisibility.domain.orbit.OrbitDefinition;
import com.runisys.orbit.spacevisibility.domain.orbit.OrbitTime;
import java.time.Instant;

/**
 * D03 状态级参考对照：J2NumericalKeplerStateProvider（Orekit 数值 J2-only）对照 D01 冻结的
 * 自研 RK4 J2_NUMERICAL 基准（S1-A 行）。判据=窗口级（≤1 秒边界漂移，另由地面探针实测）；
 * 本状态级报告仅作参考——两套积分器的节点路径不同，位置差为积分路径级。
 */
public final class D03J2NumericalEquivalenceProbe {
    private D03J2NumericalEquivalenceProbe() {
    }

    private static final Instant EPOCH = Instant.parse("2026-07-01T10:00:00Z");
    private static final double EPOCH_SEC =
            com.runisys.orbit.spacevisibility.domain.time.LegacyJ2000Time.utcToJ2000Sec("2026/07/01 10:00:00", 0.0);

    /** D01 冻结基准（d01-equivalence.out S1-A J2_NUMERICAL 行，9 位小数原样）。 */
    private static final double[][] FROZEN_P = {
            {-2115319.906838836, 6545499.538830518, -3059981.195933588},
            {1014521.352238517, -5989038.809383041, 4477037.362158868},
            {-4426806.853702304, 2522046.830673463, 5559911.566584681},
    };
    private static final double[][] FROZEN_V = {
            {-4034.512940305, 1456.229684857, 5883.430439639},
            {4396.942379654, -2962.921990539, -4963.417343705},
            {1343.524971664, -6035.037126160, 3816.265214919},
    };
    private static final long[] OFFSETS = {600, 3600, 21600};

    public static void main(String[] args) {
        OrbitDefinition.Elements elements = new OrbitDefinition.Elements(
                OrbitDefinition.Model.J2_NUMERICAL, 7530612.0, 0.00085, 64.8, 120.0, 270.0, 30.0,
                OrbitTime.legacyJ2000(EPOCH_SEC, 0.0), 0.0);
        J2NumericalKeplerStateProvider provider = new J2NumericalKeplerStateProvider(elements);
        double maxRelative = 0.0;
        for (int index = 0; index < OFFSETS.length; index++) {
            long offset = OFFSETS[index];
            Vector3 p = provider.positionAt(OrbitTime.legacyJ2000(EPOCH_SEC + offset, 0.0));
            Vector3 v = provider.velocityAt(OrbitTime.legacyJ2000(EPOCH_SEC + offset, 0.0));
            double pRel = relative(p, FROZEN_P[index]);
            double vRel = relative(v, FROZEN_V[index]);
            maxRelative = Math.max(maxRelative, Math.max(pRel, vRel));
            System.out.println(String.format(java.util.Locale.ROOT,
                    "+%ds pRel=%.3e vRel=%.3e", offset, pRel, vRel));
        }
        System.out.println(String.format(java.util.Locale.ROOT,
                "D03 STATE-LEVEL maxRelative=%.3e（参考值：积分路径级差异属预期，判定以窗口级为准）",
                maxRelative));
    }

    private static double relative(Vector3 actual, double[] frozen) {
        double dx = actual.getX() - frozen[0];
        double dy = actual.getY() - frozen[1];
        double dz = actual.getZ() - frozen[2];
        double diffNorm = Math.sqrt(dx * dx + dy * dy + dz * dz);
        double refNorm = Math.sqrt(frozen[0] * frozen[0] + frozen[1] * frozen[1] + frozen[2] * frozen[2]);
        return diffNorm / refNorm;
    }
}
