package com.runisys.orbit.spacevisibility.domain.space.visibility;

import com.runisys.orbit.spacevisibility.domain.payload.PayloadConstraint;
import com.runisys.orbit.spacevisibility.domain.space.illumination.SolarGeometry;

import com.runisys.orbit.spacevisibility.domain.geometry.Vector3;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class PayloadVisibilityEvaluatorTest {

    private static final Instant INSTANT = Instant.parse("2026-01-01T00:00:00Z");
    /** 观测星固定在 (7000km, 0, 0)，速度沿 +Y：LVLH 参考系 R=+X，T=+Y，N=+Z。 */
    private static final Vector3 OBSERVER = new Vector3(7_000_000.0, 0.0, 0.0);
    private static final Vector3 OBSERVER_VELOCITY = new Vector3(0.0, 7_500.0, 0.0);
    /** 默认与观测星同速的目标：相对速度为零、视线角速度为零，供不关注速率条件的场景复用。 */
    private static final Vector3 CO_MOVING_TARGET_VELOCITY = OBSERVER_VELOCITY;

    /** 验证一次采样同时返回既有几何可见性和观测星、目标的精确光照状态；速率取矢量法瞬时值。 */
    @Test
    void evaluatesGeometryAndBothIlluminationStatesAtOneSample() {
        // A6/T34 前 rate=0 依赖旧闭边界 0 ≤ 0 放行同速样本（ω=0）；严格化后 0 是“恒拒绝”的
        // 真零上限，表达“速率不参与”必须显式使用有限大上限（与 SPACE 哨兵归一化结果一致）。
        VisibilitySample sample = PayloadVisibilityEvaluator.evaluate(
                OBSERVER, OBSERVER_VELOCITY,
                new Vector3(7_000_000.0, 1_000_000.0, 0.0),
                CO_MOVING_TARGET_VELOCITY,
                PayloadConstraint.space(0.0, 2_000_000.0, null, null, null, null,
                        Double.MAX_VALUE, 0.0, null),
                INSTANT);

        assertThat(sample.isGeometryVisible()).isTrue();
        assertThat(sample.getObserverIllumination()).isNotNull();
        assertThat(sample.getTargetIllumination()).isNotNull();
        assertThat(sample.getLineOfSightRateDegPerSec()).isEqualTo(0.0);
        assertThat(sample.getRejectionReason()).isNull();
    }

    @Test
    void acceptsGroundTargetInsideNadirFullCone() {
        PayloadConstraint constraint = PayloadConstraint.legacyGroundCone(30.0, 2_000.0, 0.0);

        boolean visible = PayloadVisibilityEvaluator.isVisible(
                OBSERVER, OBSERVER_VELOCITY,
                new Vector3(6_500_000.0, 0.0, 0.0),
                new Vector3(0.0, 7_500.0, 0.0),
                constraint,
                INSTANT);

        assertThat(visible).isTrue();
    }

    /**
     * 文档中的对地载荷也采用统一的距离、LVLH 姿态与角速度参数。俯仰下限 -91 度
     * 用于包含严格天底方向（-90 度），不能再被旧的对空参数校验错误拒绝。
     */
    @Test
    void evaluatesStandardGroundPayloadWithUnifiedAttitudeConstraints() {
        PayloadConstraint constraint = PayloadConstraint.ground(400_000.0, 3_500_000.0,
                null, null, -91.0, -26.0, 2.0, 0.0, 10.0);

        boolean visible = PayloadVisibilityEvaluator.isVisible(
                OBSERVER, OBSERVER_VELOCITY,
                new Vector3(6_500_000.0, 0.0, 0.0),
                new Vector3(0.0, 7_500.0, 0.0),
                constraint,
                INSTANT);

        assertThat(constraint.isLegacyGroundCone()).isFalse();
        assertThat(visible).isTrue();
    }

    /** 验证目标距离低于最近探测距离时不可见。 */
    @Test
    void rejectsSpaceTargetBelowMinimumDetectRange() {
        PayloadConstraint constraint = PayloadConstraint.space(500_000.0, 2_000_000.0,
                null, null, null, null, 0.0, 0.0, null);

        boolean visible = PayloadVisibilityEvaluator.isVisible(
                OBSERVER, OBSERVER_VELOCITY,
                new Vector3(7_000_000.0, 100_000.0, 0.0),
                CO_MOVING_TARGET_VELOCITY,
                constraint,
                INSTANT);

        assertThat(visible).isFalse();
    }

    /**
     * 验证 LVLH 方位角窗口（A5/T34 左开右闭 (min, max]）：沿迹方向方位角 0 度在窗口外；
     * 轨道法线方向方位角 90 度恰等于下限——旧闭区间断言可见，A5 左开后改为不可见；
     * 窗口中点（180 度）与恰等于上限（270 度，右闭）保持可见。
     */
    @Test
    void rejectsSpaceTargetOutsideAzimuthWindow() {
        // A6/T34 前 rate=0 依赖旧闭边界 0 ≤ 0 放行同速样本；严格化后改用有限大上限表达“速率不参与”。
        PayloadConstraint constraint = PayloadConstraint.space(0.0, 2_000_000.0,
                90.0, 270.0, null, null, Double.MAX_VALUE, 0.0, null);

        boolean alongTrackVisible = PayloadVisibilityEvaluator.isVisible(
                OBSERVER, OBSERVER_VELOCITY,
                new Vector3(7_000_000.0, 1_000_000.0, 0.0),
                CO_MOVING_TARGET_VELOCITY,
                constraint, INSTANT);
        boolean orbitNormalVisible = PayloadVisibilityEvaluator.isVisible(
                OBSERVER, OBSERVER_VELOCITY,
                new Vector3(7_000_000.0, 0.0, 1_000_000.0),
                CO_MOVING_TARGET_VELOCITY,
                constraint, INSTANT);
        boolean antiVelocityVisible = PayloadVisibilityEvaluator.isVisible(
                OBSERVER, OBSERVER_VELOCITY,
                new Vector3(7_000_000.0, -1_000_000.0, 0.0),
                CO_MOVING_TARGET_VELOCITY,
                constraint, INSTANT);
        boolean upperBoundVisible = PayloadVisibilityEvaluator.isVisible(
                OBSERVER, OBSERVER_VELOCITY,
                new Vector3(7_000_000.0, 0.0, -1_000_000.0),
                CO_MOVING_TARGET_VELOCITY,
                constraint, INSTANT);

        assertThat(alongTrackVisible).isFalse();
        // A5/T34 下限开：方位 90 恰等于下限。旧断言（A5 前，闭区间 [90,270] 含下限）：
        // assertThat(orbitNormalVisible).isTrue();
        assertThat(orbitNormalVisible).isFalse();
        assertThat(antiVelocityVisible).isTrue();
        // A5/T34 上限闭：方位 270 恰等于上限仍可见（与下限开形成等号对照）。
        assertThat(upperBoundVisible).isTrue();
    }

    /** 验证 LVLH 俯仰角窗口（闭区间不变）：当地水平面内视线俯仰角 0 度，背向地球视线俯仰角 90 度。 */
    @Test
    void rejectsSpaceTargetOutsideElevationWindow() {
        // A6/T34 前 rate=0 依赖旧闭边界 0 ≤ 0 放行同速样本；严格化后改用有限大上限表达“速率不参与”。
        PayloadConstraint constraint = PayloadConstraint.space(0.0, 2_000_000.0,
                null, null, 10.0, 80.0, Double.MAX_VALUE, 0.0, null);

        boolean horizontalVisible = PayloadVisibilityEvaluator.isVisible(
                OBSERVER, OBSERVER_VELOCITY,
                new Vector3(7_000_000.0, 1_000_000.0, 0.0),
                CO_MOVING_TARGET_VELOCITY,
                constraint, INSTANT);
        boolean zenithVisible = PayloadVisibilityEvaluator.isVisible(
                OBSERVER, OBSERVER_VELOCITY,
                new Vector3(8_000_000.0, 0.0, 0.0),
                CO_MOVING_TARGET_VELOCITY,
                constraint, INSTANT);
        boolean elevatedVisible = PayloadVisibilityEvaluator.isVisible(
                OBSERVER, OBSERVER_VELOCITY,
                new Vector3(7_700_000.0, 700_000.0, 0.0),
                CO_MOVING_TARGET_VELOCITY,
                constraint, INSTANT);

        assertThat(horizontalVisible).isFalse();
        assertThat(zenithVisible).isFalse();
        assertThat(elevatedVisible).isTrue();
    }

    /** 验证视线指向太阳方向且夹角小于太阳回避半角时不可见。 */
    @Test
    void rejectsSpaceTargetInsideSunAvoidanceHalfAngle() {
        Vector3 sunDirection = SolarGeometry.sunDirectionEci(INSTANT);
        Vector3 target = OBSERVER.add(sunDirection.scale(1_000_000.0));
        // A6/T34 前 notAvoided 的 rate=0 依赖旧闭边界 0 ≤ 0 放行同速样本；严格化后改用有限大上限。
        PayloadConstraint avoided = PayloadConstraint.space(0.0, 2_000_000.0,
                null, null, null, null, Double.MAX_VALUE, 90.0, null);
        PayloadConstraint notAvoided = PayloadConstraint.space(0.0, 2_000_000.0,
                null, null, null, null, Double.MAX_VALUE, 0.0, null);

        assertThat(PayloadVisibilityEvaluator.isVisible(OBSERVER, OBSERVER_VELOCITY, target,
                CO_MOVING_TARGET_VELOCITY, avoided, INSTANT)).isFalse();
        assertThat(PayloadVisibilityEvaluator.isVisible(OBSERVER, OBSERVER_VELOCITY, target,
                CO_MOVING_TARGET_VELOCITY, notAvoided, INSTANT)).isTrue();
    }

    /**
     * 矢量法角速度上限判定（A1/T33）：视线沿 +Y（1e6 m），相对速度沿 −X 7500 m/s 时
     * ω = |r×v|/|r|² = 7500/1e6 rad/s ≈ 0.4297°/s，超过 0.3°/s 上限判不可见；
     * 采样不再依赖“上一视线”，首点同样受速率约束。
     */
    @Test
    void rejectsSpaceTargetWhenVectorTrackingRateExceedsPayloadLimit() {
        PayloadConstraint constraint = PayloadConstraint.space(0.0, 2_000_000.0,
                null, null, null, null, 0.3, 0.0, null);
        Vector3 target = new Vector3(7_000_000.0, 1_000_000.0, 0.0);
        // 相对速度 (−7500,0,0)：与视线 +Y 垂直，ω = 7500/1e6 rad/s ≈ 0.4297°/s。
        Vector3 fastTargetVelocity = OBSERVER_VELOCITY.add(new Vector3(-7_500.0, 0.0, 0.0));

        VisibilitySample rejected = PayloadVisibilityEvaluator.evaluate(
                OBSERVER, OBSERVER_VELOCITY, target, fastTargetVelocity, constraint, INSTANT);
        assertThat(rejected.isGeometryVisible()).isFalse();
        assertThat(rejected.getLineOfSightRateDegPerSec()).isCloseTo(0.4297, org.assertj.core.data.Offset.offset(1e-4));
        assertThat(rejected.getRejectionReason()).isNull();

        // 同一几何放宽上限到 0.5°/s 即可见：拒绝只来自速率条件。
        PayloadConstraint relaxed = PayloadConstraint.space(0.0, 2_000_000.0,
                null, null, null, null, 0.5, 0.0, null);
        VisibilitySample accepted = PayloadVisibilityEvaluator.evaluate(
                OBSERVER, OBSERVER_VELOCITY, target, fastTargetVelocity, relaxed, INSTANT);
        assertThat(accepted.isGeometryVisible()).isTrue();
    }

    /**
     * 速度缺失或非有限（A1/T33 哨兵规则）：该样本判不可见，角速度记 0，
     * 并在 rejectionReason 显式标注原因，不做除零放行或首点自动放行。
     */
    @Test
    void rejectsSampleAndAnnotatesReasonWhenTargetVelocityMissingOrNonFinite() {
        PayloadConstraint constraint = PayloadConstraint.space(0.0, 2_000_000.0,
                null, null, null, null, 0.0, 0.0, null);
        Vector3 target = new Vector3(7_000_000.0, 1_000_000.0, 0.0);

        VisibilitySample missing = PayloadVisibilityEvaluator.evaluate(
                OBSERVER, OBSERVER_VELOCITY, target, null, constraint, INSTANT);
        assertThat(missing.isGeometryVisible()).isFalse();
        assertThat(missing.getLineOfSightRateDegPerSec()).isEqualTo(0.0);
        assertThat(missing.getRejectionReason()).contains("速度");

        VisibilitySample nonFinite = PayloadVisibilityEvaluator.evaluate(
                OBSERVER, OBSERVER_VELOCITY, target,
                new Vector3(Double.NaN, 7_500.0, 0.0), constraint, INSTANT);
        assertThat(nonFinite.isGeometryVisible()).isFalse();
        assertThat(nonFinite.getRejectionReason()).contains("非有限");

        // 观测星速度同样受该规则约束。
        VisibilitySample observerInvalid = PayloadVisibilityEvaluator.evaluate(
                OBSERVER, null, target, CO_MOVING_TARGET_VELOCITY, constraint, INSTANT);
        assertThat(observerInvalid.isGeometryVisible()).isFalse();
        assertThat(observerInvalid.getRejectionReason()).contains("观测星速度");
    }
}
