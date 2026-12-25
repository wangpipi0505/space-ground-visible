package com.runisys.orbit.spacevisibility.domain.space.visibility;

import com.runisys.orbit.spacevisibility.domain.geometry.Vector3;
import com.runisys.orbit.spacevisibility.domain.payload.PayloadConstraint;
import com.runisys.orbit.spacevisibility.domain.payload.PayloadType;
import com.runisys.orbit.spacevisibility.domain.payload.StandardPayloads;
import com.runisys.orbit.spacevisibility.domain.space.visibility.SingleTimeVisibilityCheck.Result;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 2.5 单时刻命名判定器（B1/T36）领域用例。
 *
 * <p>核心验收：与窗口扫描采样器 {@link PayloadVisibilityEvaluator} 同源——同一几何在任意
 * 随机组合下判定逐条一致、几何量逐位一致；六个条件名各自可被确定性触发且链序正确；
 * α=90°+E、θ=视线与太阳夹角、ω=矢量法视线角速度等输出口径成立。</p>
 */
class SingleTimeVisibilityCheckTest {

    /** 判定基准时刻（固定可复现；太阳方向与几何由该时刻决定）。 */
    private static final Instant INSTANT = Instant.parse("2026-07-01T08:00:00Z");

    /** 不限载荷：距离 0 不限、无姿态窗口、SPACE -1 不限速率、太阳回避关闭。 */
    private static PayloadConstraint openConstraint() {
        return StandardPayloads.create(PayloadType.SPACE, 0.0, 0.0,
                null, null, null, null, -1.0, 0.0, -1.0);
    }

    /**
     * 同源一致性：随机观测星/目标位置速度与随机载荷参数下，命名判定器的"是否可见"
     * 与窗口采样器逐条一致，距离/方位/俯仰/角速度逐位一致（两者共用同一数学主体）。
     */
    @Test
    void 与窗口采样器判定和几何量逐条一致() {
        Random random = new Random(20261225L);
        for (int caseIndex = 0; caseIndex < 300; caseIndex++) {
            Vector3 observer = randomVector(random, 6.6e6, 4.6e7);
            Vector3 observerVelocity = randomVector(random, 1.0e2, 9.0e3);
            Vector3 target = randomVector(random, 6.6e6, 4.6e7);
            Vector3 targetVelocity = randomVector(random, 1.0e2, 9.0e3);
            double[] azimuth = randomWindow(random, 0.0, 359.0);
            double[] elevation = randomWindow(random, -90.0, 89.0);
            double minRange = random.nextDouble() * 5.0e5;
            PayloadConstraint constraint = StandardPayloads.create(PayloadType.SPACE,
                    minRange, minRange + 1.0 + random.nextDouble() * 8.0e6,
                    azimuth == null ? null : azimuth[0], azimuth == null ? null : azimuth[1],
                    elevation == null ? null : elevation[0], elevation == null ? null : elevation[1],
                    random.nextDouble() * 2.0, random.nextDouble() * 180.0, -1.0);
            Result result = SingleTimeVisibilityCheck.evaluate(observer, observerVelocity,
                    target, targetVelocity, constraint, INSTANT);
            VisibilitySample sample = PayloadVisibilityEvaluator.evaluate(observer, observerVelocity,
                    target, targetVelocity, constraint, INSTANT);
            assertEquals(sample.isGeometryVisible(), result.isVisible(), "case " + caseIndex);
            if (sample.getRangeM() != null) {
                assertEquals(sample.getRangeM(), result.getDistanceM(), 0.0, "case " + caseIndex);
            }
            if (sample.getAzimuthDeg() != null) {
                assertEquals(sample.getAzimuthDeg(), result.getAzimuthDeg(), 0.0, "case " + caseIndex);
                assertEquals(sample.getElevationDeg(), result.getElevationDeg(), 0.0, "case " + caseIndex);
            }
            assertEquals(sample.getLineOfSightRateDegPerSec(), result.getLineOfSightRateDegPerSec(), 0.0,
                    "case " + caseIndex);
            // 可见 ⇔ 无条件名；不可见 ⇔ 条件名落在冻结集合内。
            if (result.isVisible()) {
                assertNull(result.getFirstFailedCondition(), "case " + caseIndex);
            } else {
                assertTrue(VisibilityConditionEnum.contains(result.getFirstFailedCondition().name()),
                        "case " + caseIndex);
            }
        }
    }

    /** 简单的冻结条件名集合检查（避免测试内再引静态列表）。 */
    private enum VisibilityConditionEnum {
        EARTH_BLOCK, DISTANCE, SUN_AVOIDANCE, AZIMUTH_WINDOW, ELEVATION_WINDOW, RATE_LIMIT;

        static boolean contains(String name) {
            for (VisibilityConditionEnum value : values()) {
                if (value.name().equals(name)) {
                    return true;
                }
            }
            return false;
        }
    }

    /** 均匀区间随机向量（米/秒量级由调用方指定）。 */
    private static Vector3 randomVector(Random random, double minNorm, double maxNorm) {
        double norm = minNorm + random.nextDouble() * (maxNorm - minNorm);
        double x = random.nextDouble() * 2.0 - 1.0;
        double y = random.nextDouble() * 2.0 - 1.0;
        double z = random.nextDouble() * 2.0 - 1.0;
        Vector3 raw = new Vector3(x, y, z);
        double rawNorm = raw.norm();
        if (rawNorm == 0.0) {
            return new Vector3(norm, 0.0, 0.0);
        }
        return raw.scale(norm / rawNorm);
    }

    /**
     * 随机成对窗口：50% 返回 null（不限）；否则返回 [min, max]，min ∈ [lower, upper)，
     * max ∈ (min, upper+1]（俯仰上限 90、方位上限 <360），与载荷约束校验一致。
     */
    private static double[] randomWindow(Random random, double lower, double upper) {
        if (random.nextDouble() < 0.5) {
            return null;
        }
        double min = lower + random.nextDouble() * (upper - lower);
        double max = min + 1.0 + random.nextDouble() * (upper + 1.0 - min - 1.0);
        return new double[]{min, max};
    }

    /** 条件①地球遮挡：目标置于观测星天底（地球内部方向），链序最先触发。 */
    @Test
    void 地球遮挡与链序优先() {
        Vector3 observer = new Vector3(7.2e6, 0, 0);
        Vector3 observerVelocity = new Vector3(0, 7.4e3, 0);
        // 天底方向目标：位于观测星与地心之间（地球内部），视线必被遮挡。
        Vector3 target = new Vector3(6.3e6, 0, 0);
        Vector3 targetVelocity = Vector3.ZERO;
        Result result = SingleTimeVisibilityCheck.evaluate(observer, observerVelocity,
                target, targetVelocity, openConstraint(), INSTANT);
        assertFalse(result.isVisible());
        assertEquals(VisibilityCondition.EARTH_BLOCK, result.getFirstFailedCondition());
        // 距离与 θ 仍给出（视线有效）：d = 0.9e6 米。
        assertEquals(9.0e5, result.getDistanceM(), 1.0);
        // 视线无效（观测星与目标重合）同样归因地球遮挡，几何量按缺省口径给出。
        Result zero = SingleTimeVisibilityCheck.evaluate(observer, observerVelocity,
                observer, Vector3.ZERO, openConstraint(), INSTANT);
        assertFalse(zero.isVisible());
        assertEquals(VisibilityCondition.EARTH_BLOCK, zero.getFirstFailedCondition());
        assertEquals(0.0, zero.getDistanceM(), 0.0);
        assertNull(zero.getAzimuthDeg());
        assertNull(zero.getSunAvoidanceAngleDeg());
    }

    /** 条件②距离闭区间：开约束几何可见后，用上限 1 米构造确定拒绝。 */
    @Test
    void 距离闭区间拒绝() {
        // 目标置于观测星正上方（背向地球），视线不被遮挡，几何其余条件全部开放。
        Vector3 observer = new Vector3(7.2e6, 0, 0);
        Vector3 observerVelocity = new Vector3(0, 7.4e3, 0);
        Vector3 target = new Vector3(8.1e6, 0, 0);
        Vector3 targetVelocity = Vector3.ZERO;
        PayloadConstraint capped = StandardPayloads.create(PayloadType.SPACE, 0.0, 1.0,
                null, null, null, null, -1.0, 0.0, -1.0);
        Result result = SingleTimeVisibilityCheck.evaluate(observer, observerVelocity,
                target, targetVelocity, capped, INSTANT);
        assertFalse(result.isVisible());
        assertEquals(VisibilityCondition.DISTANCE, result.getFirstFailedCondition());
        assertEquals(9.0e5, result.getDistanceM(), 1.0);
    }

    /** 条件③太阳回避：θ≤G（观测星非本影）拒绝；观测星本影时豁免放行。 */
    @Test
    void 太阳回避与半影保守豁免本影() {
        // 太阳方向从 SolarGeometry 取（DE405/TEME），把目标摆在观测星—太阳视线上构造 θ≈0。
        Vector3 sunDirection = com.runisys.orbit.spacevisibility.domain.space.illumination.SolarGeometry
                .sunDirectionTeme(INSTANT).normalize();
        // 观测星摆在太阳方向一侧（阳照），目标沿同一方向再往外 100 km：视线与太阳夹角≈0。
        Vector3 observer = sunDirection.scale(7.2e6);
        Vector3 observerVelocity = new Vector3(0, 7.4e3, 0);
        Vector3 target = sunDirection.scale(7.3e6);
        Vector3 targetVelocity = Vector3.ZERO;
        PayloadConstraint avoid = StandardPayloads.create(PayloadType.SPACE, 0.0, 0.0,
                null, null, null, null, -1.0, 45.0, -1.0);
        Result result = SingleTimeVisibilityCheck.evaluate(observer, observerVelocity,
                target, targetVelocity, avoid, INSTANT);
        assertFalse(result.isVisible());
        assertEquals(VisibilityCondition.SUN_AVOIDANCE, result.getFirstFailedCondition());
        assertTrue(result.getSunAvoidanceAngleDeg() < 45.0, "构造几何 θ 应小于半角");
        // 本影豁免（T32/T35）：把观测星移到背日侧地球本影深处，同一回避半角不再拒绝。
        Vector3 umbraObserver = sunDirection.scale(-4.2e7);
        Vector3 umbraTarget = sunDirection.scale(-4.2e7 + 1.0e4);
        // 背日侧视线仍朝太阳，θ≈180 度；本影豁免后太阳回避放行，距离 10 km 在 [0,0] 开区间通过。
        Result umbraResult = SingleTimeVisibilityCheck.evaluate(umbraObserver, observerVelocity,
                umbraTarget, targetVelocity, avoid, INSTANT);
        // 深空本影样本仅用于验证太阳回避豁免后的链序推进：速率与姿态窗口未配置即放行。
        assertTrue(umbraResult.isVisible() || umbraResult.getFirstFailedCondition() != VisibilityCondition.SUN_AVOIDANCE,
                "本影样本不得被太阳回避拒绝");
    }

    /** 条件④姿态窗口：俯仰闭区间先判，方位左开右闭后判；同时越界归因俯仰。 */
    @Test
    void 姿态窗口俯仰优先于方位() {
        Vector3 observer = new Vector3(7.2e6, 0, 0);
        Vector3 observerVelocity = new Vector3(0, 7.4e3, 0);
        // 目标在观测星背向地球方向正上方：俯仰≈+90 度（越出 (−4,60)），方位任意。
        Vector3 target = new Vector3(8.1e6, 0, 0);
        Vector3 targetVelocity = Vector3.ZERO;
        PayloadConstraint bothFailing = StandardPayloads.create(PayloadType.SPACE, 0.0, 0.0,
                90.0, 270.0, -4.0, 60.0, -1.0, 0.0, -1.0);
        Result result = SingleTimeVisibilityCheck.evaluate(observer, observerVelocity,
                target, targetVelocity, bothFailing, INSTANT);
        assertFalse(result.isVisible());
        assertEquals(VisibilityCondition.ELEVATION_WINDOW, result.getFirstFailedCondition());
        // 方位单独失败：俯仰窗口放开（含 +90 度需上限 90），方位 (90,270] 排除该视线方位。
        PayloadConstraint azimuthOnly = StandardPayloads.create(PayloadType.SPACE, 0.0, 0.0,
                90.0, 270.0, -90.0, 90.0, -1.0, 0.0, -1.0);
        Result azimuthResult = SingleTimeVisibilityCheck.evaluate(observer, observerVelocity,
                target, targetVelocity, azimuthOnly, INSTANT);
        assertFalse(azimuthResult.isVisible());
        assertEquals(VisibilityCondition.AZIMUTH_WINDOW, azimuthResult.getFirstFailedCondition());
        // 俯仰角与 α 口径：E=+90 度，α=180 度。
        assertEquals(90.0, azimuthResult.getElevationDeg(), 0.01);
        assertEquals(180.0, azimuthResult.getAlphaDeg(), 0.01);
    }

    /** 条件⑤速率：ω≥L 严格拒绝；速度缺失/非有限同样归因 RATE_LIMIT。 */
    @Test
    void 速率上限与速度缺失拒绝() {
        Vector3 observer = new Vector3(7.2e6, 0, 0);
        Vector3 observerVelocity = new Vector3(0, 7.4e3, 0);
        Vector3 target = new Vector3(8.1e6, 0, 0);
        Vector3 targetVelocity = Vector3.ZERO;
        PayloadConstraint tinyRate = StandardPayloads.create(PayloadType.SPACE, 0.0, 0.0,
                null, null, null, null, 1.0e-6, 0.0, -1.0);
        Result result = SingleTimeVisibilityCheck.evaluate(observer, observerVelocity,
                target, targetVelocity, tinyRate, INSTANT);
        assertFalse(result.isVisible());
        assertEquals(VisibilityCondition.RATE_LIMIT, result.getFirstFailedCondition());
        // 矢量法 ω = |r×v|/|r|²：目标静止（相对速度≈−观测星速度），r=9e5、v=7.4e3。
        double expectedRate = Math.toDegrees(9.0e5 * 7.4e3 / (9.0e5 * 9.0e5));
        assertEquals(expectedRate, result.getLineOfSightRateDegPerSec(), 0.01);
        // 目标速度为 null：矢量法不可判定，按 RATE_LIMIT 显式拒绝，ω 记 0。
        Result missingVelocity = SingleTimeVisibilityCheck.evaluate(observer, observerVelocity,
                target, null, openConstraint(), INSTANT);
        assertFalse(missingVelocity.isVisible());
        assertEquals(VisibilityCondition.RATE_LIMIT, missingVelocity.getFirstFailedCondition());
        assertEquals(0.0, missingVelocity.getLineOfSightRateDegPerSec(), 0.0);
    }

    /** 可见样本：全部条件开放的构造几何返回可见且无条件名。 */
    @Test
    void 全条件开放构造几何可见() {
        // 目标摆在观测星轨道速度方向（沿迹）同高度处：视线沿速度方向，方位=0（窗口未配置不限）。
        Vector3 observer = new Vector3(7.2e6, 0, 0);
        double speed = 7400.0;
        Vector3 observerVelocity = new Vector3(0, speed, 0);
        Vector3 target = new Vector3(7.2e6, 1.0e5, 0);
        Vector3 targetVelocity = new Vector3(0, speed, 0);
        Result result = SingleTimeVisibilityCheck.evaluate(observer, observerVelocity,
                target, targetVelocity, openConstraint(), INSTANT);
        assertTrue(result.isVisible());
        assertNull(result.getFirstFailedCondition());
        assertEquals(1.0e5, result.getDistanceM(), 1.0);
        // 相对速度为零 → ω=0；视线接近沿迹方向 → 方位≈0、俯仰≈0。
        assertEquals(0.0, result.getLineOfSightRateDegPerSec(), 1.0e-9);
        assertEquals(0.0, result.getAzimuthDeg(), 1.0e-6);
        assertEquals(0.0, result.getElevationDeg(), 1.0e-6);
        assertEquals(90.0, result.getAlphaDeg(), 1.0e-6);
    }
}
