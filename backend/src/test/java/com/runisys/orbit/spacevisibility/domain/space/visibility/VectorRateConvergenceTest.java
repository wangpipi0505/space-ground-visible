package com.runisys.orbit.spacevisibility.domain.space.visibility;

import com.runisys.orbit.spacevisibility.domain.geometry.Vector3;
import com.runisys.orbit.spacevisibility.domain.orbit.OrbitStateProvider;
import com.runisys.orbit.spacevisibility.domain.payload.PayloadConstraintMath;
import com.runisys.orbit.spacevisibility.domain.space.orbit.TleOrbitStateProvider;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A1/T33 数学验收（V2 收敛性测试）：同一场景、同一时刻集合下，已退役的相邻采样视线差分
 * 角速度与矢量法瞬时角速度 ω=|r×v|/|r|² 的相对差随采样步长 Δt 缩小而整体趋近。
 *
 * <p>方案第 5 节验收阈值：Δt=1s 时最大相对差 <1%，Δt=0.1s 时 <0.1%；
 * Δt∈{30,10,3,1,0.3,0.1}s 列出完整相对差表，不要求逐点单调（极小步长允许浮点噪声），
 * 只要求整体收敛方向。差分值由 {@link PayloadConstraintMath#lineOfSightRate}（A1 退役的
 * 测试对照工具）生成，矢量值由 {@link PayloadConstraintMath#lineOfSightAngularRateDegPerSec}
 * 生成，两者消费同一组 provider 显式瞬时速度与位置。</p>
 *
 * <p>场景：观测星与空间目标均为真实 TLE/SGP4（WinTool 文档窗口 4 同源根数），扫描约 10 分钟，
 * 每个步长档在相同时刻集合上取全体样本的最大相对差。理论截断 O(Δθ²/6)：
 * 最大视线角速度约 0.4°/s 时 Δt=1s 相对差约 1e-5，远低于 1% 阈值。</p>
 */
class VectorRateConvergenceTest {

    private static final OrbitStateProvider OBSERVER = new TleOrbitStateProvider(
            "1 54699U 22169A   26222.92719756 -.00000049  00000-0  34238-4 0  9991",
            "2 54699  59.9959  59.5305 0002059 300.6111  59.4721 14.29555684191183");
    private static final OrbitStateProvider TARGET = new TleOrbitStateProvider(
            "1 48044U 21025C   26222.78657939  .00000111  00000-0  26805-3 0  9995",
            "2 48044  87.8980 309.3625 0001977  97.4800 262.6554 13.13470485260714");
    private static final Instant START = Instant.parse("2026-01-18T15:27:32.968Z");
    /** 每档固定 240 个对照时刻，间隔 5 秒铺满约 20 分钟，避免不同档的样本集合不同引入偏置。 */
    private static final int SAMPLE_COUNT = 240;
    private static final double SAMPLE_SPACING_SEC = 5.0;

    /** 单档相对差：该档全部样本上 |差分 − 矢量| / 矢量 的最大值。 */
    private double maxRelativeDifference(double stepSec) {
        double maxRelative = 0.0;
        for (int i = 0; i < SAMPLE_COUNT; i++) {
            Instant instant = START.plusNanos(Math.round(i * SAMPLE_SPACING_SEC * 1_000_000_000.0));
            Instant previous = instant.minusNanos(Math.round(stepSec * 1_000_000_000.0));
            Vector3 position = TARGET.positionAt(instant).subtract(OBSERVER.positionAt(instant));
            Vector3 previousPosition = TARGET.positionAt(previous).subtract(OBSERVER.positionAt(previous));
            Vector3 relativeVelocity = TARGET.velocityAt(instant).subtract(OBSERVER.velocityAt(instant));
            double vectorRate = PayloadConstraintMath.lineOfSightAngularRateDegPerSec(position, relativeVelocity);
            double differentialRate = PayloadConstraintMath.lineOfSightRate(position, previousPosition, stepSec);
            double relative = Math.abs(differentialRate - vectorRate) / vectorRate;
            maxRelative = Math.max(maxRelative, relative);
        }
        return maxRelative;
    }

    @Test
    void differentialRateConvergesToVectorRateAsSamplingStepShrinks() {
        double[] steps = {30.0, 10.0, 3.0, 1.0, 0.3, 0.1};
        double[] maxRelative = new double[steps.length];
        StringBuilder table = new StringBuilder(String.format(Locale.ROOT,
                "%nA1/T33 V2 收敛对照表（差分 vs 矢量，样本=%d x %.0fs）%n", SAMPLE_COUNT, SAMPLE_SPACING_SEC));
        for (int i = 0; i < steps.length; i++) {
            maxRelative[i] = maxRelativeDifference(steps[i]);
            table.append(String.format(Locale.ROOT, "Δt=%6.1fs  最大相对差=%.6e (%.4f%%)%n",
                    steps[i], maxRelative[i], 100.0 * maxRelative[i]));
        }
        table.append(String.format(Locale.ROOT, "最大视线角速度（矢量法，Δt 无关）=%.4f°/s%n",
                maxVectorRate()));
        System.out.print(table);

        // 整体收敛：Δt=30s 的最大相对差显著大于 Δt=1s（约两个量级），确认随步长趋近。
        assertThat(maxRelative[0]).as("Δt=30s 相对差应大于 Δt=1s（整体收敛方向）")
                .isGreaterThan(maxRelative[3] * 10.0);
        // 方案第 5 节阈值。
        assertThat(maxRelative[3]).as("Δt=1s 最大相对差阈值 1%").isLessThan(0.01);
        assertThat(maxRelative[5]).as("Δt=0.1s 最大相对差阈值 0.1%").isLessThan(0.001);
    }

    /** 矢量法角速度在该场景的量级（供差表解读；与 Δt 无关）。 */
    private double maxVectorRate() {
        double max = 0.0;
        for (int i = 0; i < SAMPLE_COUNT; i++) {
            Instant instant = START.plusNanos(Math.round(i * SAMPLE_SPACING_SEC * 1_000_000_000.0));
            Vector3 position = TARGET.positionAt(instant).subtract(OBSERVER.positionAt(instant));
            Vector3 relativeVelocity = TARGET.velocityAt(instant).subtract(OBSERVER.velocityAt(instant));
            max = Math.max(max, PayloadConstraintMath.lineOfSightAngularRateDegPerSec(position, relativeVelocity));
        }
        return max;
    }
}
