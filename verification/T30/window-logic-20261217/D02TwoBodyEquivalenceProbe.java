package com.runisys.orbit.spacevisibility.domain.ballistic.propagation;

import com.runisys.orbit.spacevisibility.domain.geometry.Vector3;
import com.runisys.orbit.spacevisibility.domain.orbit.OrbitDefinition;
import com.runisys.orbit.spacevisibility.domain.orbit.OrbitTime;
import java.time.Instant;

/**
 * D02 等价对照：TwoBodyKeplerStateProvider（Orekit 解析开普勒）对照 D01 冻结的
 * 自研二体基准（S1-A TWO_BODY 行，d01-equivalence.out）。等价判据=状态级 1e-9 相对。
 */
public final class D02TwoBodyEquivalenceProbe {
    private D02TwoBodyEquivalenceProbe() {
    }

    private static final Instant EPOCH = Instant.parse("2026-07-01T10:00:00Z");
    /** 冻结历元旧秒：经 LegacyJ2000Time 权威日历换算（等价对照只依赖 dt，绝对值不参与物理）。 */
    private static final double EPOCH_SEC =
            com.runisys.orbit.spacevisibility.domain.time.LegacyJ2000Time.utcToJ2000Sec("2026/07/01 10:00:00", 0.0);

    /** D01 冻结基准（d01-equivalence.out S1-A TWO_BODY 行，9 位小数原样）。 */
    private static final double[][] FROZEN_P = {
            {-2115275.364361912, 6544118.915905332, -3060532.458404470},
            {1036415.921004844, -5987737.077929130, 4454877.061827327},
            {-4419041.064504361, 2353137.114687067, 5632457.393612447},
    };
    private static final double[][] FROZEN_V = {
            {-4034.228883768, 1452.748256051, 5880.961816459},
            {4404.628418171, -2939.211835257, -4983.196303589},
            {1489.729383191, -6072.142816385, 3710.285687403},
    };
    private static final long[] OFFSETS = {600, 3600, 21600};

    public static void main(String[] args) {
        OrbitDefinition.Elements elements = new OrbitDefinition.Elements(
                OrbitDefinition.Model.TWO_BODY, 7530612.0, 0.00085, 64.8, 120.0, 270.0, 30.0,
                OrbitTime.legacyJ2000(EPOCH_SEC, 0.0), 0.0);
        TwoBodyKeplerStateProvider provider = new TwoBodyKeplerStateProvider(elements);
        double maxRelative = 0.0;
        int index = 0;
        for (long offset : OFFSETS) {
            Vector3 p = provider.positionAt(
                    OrbitTime.legacyJ2000(EPOCH_SEC + offset, 0.0));
            Vector3 v = provider.velocityAt(
                    OrbitTime.legacyJ2000(EPOCH_SEC + offset, 0.0));
            double pRel = relative(p, FROZEN_P[index]);
            double vRel = relative(v, FROZEN_V[index]);
            maxRelative = Math.max(maxRelative, Math.max(pRel, vRel));
            System.out.println(String.format(java.util.Locale.ROOT,
                    "+%ds pRel=%.3e vRel=%.3e", offset, pRel, vRel));
            index++;
        }
        System.out.println(String.format(java.util.Locale.ROOT,
                "D02 EQUIVALENCE maxRelative=%.3e threshold=1e-9 verdict=%s",
                maxRelative, maxRelative <= 1e-9 ? "PASS" : "FAIL"));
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
