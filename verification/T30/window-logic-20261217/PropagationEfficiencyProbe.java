package com.runisys.orbit.spacevisibility.domain.space.orbit;

import com.runisys.orbit.spacevisibility.domain.geometry.Vector3;
import com.runisys.orbit.spacevisibility.domain.orbit.OrbitStateProvider;
import com.runisys.orbit.spacevisibility.domain.payload.PayloadConstraint;
import com.runisys.orbit.spacevisibility.domain.space.illumination.SolarGeometry;
import java.time.Instant;
import java.util.Locale;

/**
 * M1 V7 效率评估探针：二体 / J2 RK4 / 高保真（HPOP）/ SGP4 四档的实测对比。
 *
 * <p>输出直接供算法说明"轨道外推档位与效率评估"小节引用：单点外推耗时（预热后 720 次
 * positionAt+velocityAt）、星历首次生成耗时（高保真档单独列）、粗量级内存占用、
 * 高保真相对 J2 RK4 的位置差（+1h/+12h/+24h）与 4 小时 1 秒采样的可见时长差
 * （固定对空载荷 + 空间目标 TLE，判定链 PayloadConstraintMath 同源；遮挡与地影豁免对
 * 各档位等价，探针统一按"不判遮挡、回避恒生效"口径，不影响档位间差异的可比性）。</p>
 */
public final class PropagationEfficiencyProbe {
    private PropagationEfficiencyProbe() {
    }

    private static final Instant EPOCH = Instant.parse("2026-07-01T10:00:00Z");
    /** 参考星 ISS 两行根数（与 HTTP 测试同源样例，仅供 SGP4 档耗时测量）。 */
    private static final String TLE_LINE1 = "1 25544U 98067A   24100.51782528  .00014321  00000+0  25813-3 0  9997";
    private static final String TLE_LINE2 = "2 25544  51.6416 247.4627 0006703 130.5360 325.0288 15.72125391563537";

    public static void main(String[] args) {
        double a = 7_000_000.0;
        TleOrbitStateProvider sgp4 = new TleOrbitStateProvider(TLE_LINE1, TLE_LINE2);
        // 窗口差目标：与参考星同构但 RAAN 偏 +60°、平近点角偏 +20° 的伴随星——异面保证横迹向
        // LOS 落进方位窗口 [90,270]，窗口非空；伴随星构形使各档位差异可横向比较
        TwoBodyOrbitStateProvider blueTarget = new TwoBodyOrbitStateProvider(a, 0.001, 51.4, 180.0, 30.0, 20.0, EPOCH);
        TwoBodyOrbitStateProvider twoBody = new TwoBodyOrbitStateProvider(a, 0.001, 51.4, 120.0, 30.0, 0.0, EPOCH);
        KeplerOrbitStateProvider j2 = new KeplerOrbitStateProvider(a, 0.001, 51.4, 120.0, 30.0, 0.0, EPOCH);
        // 高保真档首次生成星历的耗时单独实测（含引力场/天气装载），列在表头行
        long hpopBuildStart = System.nanoTime();
        HighFidelityOrbitStateProvider hpop = new HighFidelityOrbitStateProvider(a, 0.001, 51.4, 120.0, 30.0, 0.0, EPOCH);
        hpop.positionAt(EPOCH.plusSeconds(600));
        long hpopBuildMs = (System.nanoTime() - hpopBuildStart) / 1_000_000L;

        OrbitStateProvider[] providers = {twoBody, j2, sgp4, hpop};
        String[] names = {"TWO_BODY", "J2_RK4", "SGP4", "HIGH_FIDELITY"};
        System.out.println("mode sample720Ms perPointUs heapMb firstDatePosKm visibleSecOf14400");
        // 探针约束匹配伴随星场景：方位不限（LOS 恒贴速度向）、俯仰覆盖 -60..0、
        // 太阳规避关闭（不同档位的太阳角一致，不影响档位间可比性）、保留角速率阈值
        // 俯仰窗口收窄到 [-40,-30]：横跨伴随星 -27~-37 的几何带，档位间位置差会在窗口
        // 边界处产生真实的可见秒数差异（V7 窗口差列的度量点）
        PayloadConstraint constraint = PayloadConstraint.space(0.0, 0.0, null, null,
                -40.0, -30.0, 0.3, 0.0, null);
        for (int index = 0; index < providers.length; index++) {
            OrbitStateProvider provider = providers[index];
            // 预热：触发懒加载/星历生成/帧缓存
            provider.positionAt(EPOCH.plusSeconds(600));
            provider.velocityAt(EPOCH.plusSeconds(600));
            long heapBefore = usedHeapMb();
            long start = System.nanoTime();
            for (int sample = 0; sample < 720; sample++) {
                Instant instant = EPOCH.plusSeconds(600 + sample);
                provider.positionAt(instant);
                provider.velocityAt(instant);
            }
            long elapsedMs = (System.nanoTime() - start) / 1_000_000L;
            long heapAfter = usedHeapMb();
            // 可见时长：4 小时 1 秒采样（14400 点），判定链与生产同源
            int visible = 0;
            Vector3 sun = SolarGeometry.sunDirectionTeme(EPOCH.plusSeconds(7200));
            for (int sample = 0; sample < 14400; sample++) {
                Instant instant = EPOCH.plusSeconds(sample);
                Vector3 observer = provider.positionAt(instant);
                Vector3 observerVelocity = provider.velocityAt(instant);
                Vector3 target = blueTarget.positionAt(instant);
                Vector3 targetVelocity = blueTarget.velocityAt(instant);
                if (com.runisys.orbit.spacevisibility.domain.payload.PayloadConstraintMath.isVisible(
                        observer, observerVelocity, target, targetVelocity, constraint,
                        true, sun, true)) {
                    visible++;
                }
            }
            double firstHourPosKm = positionDiffKm(j2, hpop, EPOCH.plusSeconds(3600));
            System.out.println(String.format(Locale.ROOT, "%s %d %.1f %d %.1f %d",
                    names[index], elapsedMs, elapsedMs * 1000.0 / 720.0,
                    heapAfter - heapBefore, firstHourPosKm, visible));
        }
        // 判定量诊断：J2_RK4 观测星对伴随星的五条件采样（定位窗口为 0 的原因）
        com.runisys.orbit.spacevisibility.domain.payload.PayloadConstraintMath math =
                null; // 占位避免未用告警；实际用静态方法
        for (int sample : new int[]{0, 600, 1200, 1800, 2400, 3600}) {
            Instant instant = EPOCH.plusSeconds(sample);
            Vector3 observer = j2.positionAt(instant);
            Vector3 observerVelocity = j2.velocityAt(instant);
            Vector3 target = blueTarget.positionAt(instant);
            Vector3 targetVelocity = blueTarget.velocityAt(instant);
            Vector3 los = target.subtract(observer);
            com.runisys.orbit.spacevisibility.domain.payload.PayloadConstraintMath.LvlhAngles angles =
                    com.runisys.orbit.spacevisibility.domain.payload.PayloadConstraintMath.lvlhAngles(
                            observer, observerVelocity, los);
            double rate = com.runisys.orbit.spacevisibility.domain.payload.PayloadConstraintMath
                    .lineOfSightAngularRateDegPerSec(los, targetVelocity.subtract(observerVelocity));
            Vector3 sun = SolarGeometry.sunDirectionTeme(instant);
            System.out.println(String.format(Locale.ROOT,
                    "judge t=%04ds range=%.0fkm az=%.2f el=%.2f rate=%.3f sunAngle=%.1f",
                    sample, los.norm() / 1000.0, angles.azimuthDeg, angles.elevationDeg, rate,
                    los.angleDeg(sun)));
        }
        // 高保真相对 J2 RK4 的位置差（+1h/+12h/+24h）
        System.out.println("hpopVsJ2 posDiffKm +1h=" + String.format(Locale.ROOT,
                "%.3f", positionDiffKm(j2, hpop, EPOCH.plusSeconds(3600)))
                + " +12h=" + String.format(Locale.ROOT, "%.3f", positionDiffKm(j2, hpop, EPOCH.plusSeconds(43200)))
                + " +24h=" + String.format(Locale.ROOT, "%.3f", positionDiffKm(j2, hpop, EPOCH.plusSeconds(86400))));
        System.out.println("hpopFirstEphemerisBuildMs=" + hpopBuildMs);
    }

    /** 高保真/J2 在指定时刻的位置差（km）。 */
    private static double positionDiffKm(KeplerOrbitStateProvider j2, HighFidelityOrbitStateProvider hpop,
            Instant instant) {
        return hpop.positionAt(instant).subtract(j2.positionAt(instant)).norm() / 1000.0;
    }

    private static long usedHeapMb() {
        Runtime runtime = Runtime.getRuntime();
        return (runtime.totalMemory() - runtime.freeMemory()) / (1024L * 1024L);
    }
}
