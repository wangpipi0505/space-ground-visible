package com.runisys.orbit.spacevisibility.domain.payload;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.runisys.orbit.spacevisibility.application.space.PayloadConstraintFactory;
import com.runisys.orbit.spacevisibility.domain.geometry.Vector3;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 视场锥半角与指向约束模式测试：两种模式二选一，只校验/使用对应的一组参数；
 * 视场锥边界、非有限值、参数互斥及旧标准缺模式时的转换均覆盖。
 */
class FovHalfAngleConeTest {
    private static final Vector3 OBSERVER = new Vector3(7_000_000.0, 0.0, 0.0);
    private static final Vector3 VELOCITY = new Vector3(0.0, 1.0, 0.0);

    private static Vector3 targetAtOffAxis(double offAxisDeg) {
        double rangeM = 5_000_000.0;
        double radians = Math.toRadians(offAxisDeg);
        return new Vector3(OBSERVER.getX() + rangeM * -Math.cos(radians),
                OBSERVER.getY() + rangeM * Math.sin(radians), 0.0);
    }

    private static PayloadConstraint groundCone(double fovHalfAngleDeg) {
        return StandardPayloads.create(PayloadType.GROUND, 0.0, 40_000_000.0,
                null, null, null, null, 0.0, 0.0, null, fovHalfAngleDeg, PayloadPointingMode.FOV_CONE);
    }

    private static PayloadConstraint window(double elMin, double elMax) {
        return StandardPayloads.create(PayloadType.GROUND, 0.0, 40_000_000.0,
                null, null, elMin, elMax, 0.0, 0.0, null, null, PayloadPointingMode.ATTITUDE_WINDOW);
    }

    @Test
    void fovConeValidationRequiresFiniteHalfAngleInRange() {
        assertThatThrownBy(() -> groundCone(Double.NaN)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("视场锥半角");
        assertThatThrownBy(() -> groundCone(0.0)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("大于0");
        assertThatThrownBy(() -> groundCone(-1.0)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("大于0");
        assertThatThrownBy(() -> groundCone(180.1)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("不超过180");
        assertThat(groundCone(57.5).getFovHalfAngleDeg()).isEqualTo(57.5);
        assertThat(groundCone(180.0).getFovHalfAngleDeg()).isEqualTo(180.0);
    }

    @Test
    void pointingModeRejectsNullAndInactiveParameters() {
        assertThatThrownBy(() -> StandardPayloads.create(PayloadType.SPACE, 0.0, 40_000_000.0,
                null, null, null, null, 0.0, 0.0, null, null, null)).hasMessageContaining("指向约束模式");
        PayloadConstraint cone = StandardPayloads.create(PayloadType.GROUND, 0.0, 40_000_000.0,
                null, null, -91.0, 0.0, 0.0, 0.0, null, 57.5, PayloadPointingMode.FOV_CONE);
        assertThat(cone.getPointingMode()).isEqualTo(PayloadPointingMode.FOV_CONE);
        assertThat(cone.getAzimuthMinDeg()).isNull();
        PayloadConstraint range = StandardPayloads.create(PayloadType.SPACE, 0.0, 40_000_000.0,
                90.0, 270.0, -4.0, 60.0, 0.3, 90.0, null, null, PayloadPointingMode.ATTITUDE_WINDOW);
        assertThat(range.getPointingMode()).isEqualTo(PayloadPointingMode.ATTITUDE_WINDOW);
        assertThat(range.getFovHalfAngleDeg()).isNull();
        // 姿态范围模式四端全空合法：表示该模式不限制方向。
        assertThat(StandardPayloads.create(PayloadType.SPACE, 0.0, 40_000_000.0,
                null, null, null, null, 0.0, 0.0, null, null, PayloadPointingMode.ATTITUDE_WINDOW).getPointingMode())
                .isEqualTo(PayloadPointingMode.ATTITUDE_WINDOW);
    }

    @Test
    void insideFovConeAppliesNadirAxisHalfAngle() {
        Vector3 los60 = targetAtOffAxis(60.0).subtract(OBSERVER);
        assertThat(PayloadConstraintMath.insideFovCone(OBSERVER, los60, groundCone(57.5))).isFalse();
        assertThat(PayloadConstraintMath.insideFovCone(OBSERVER, los60, groundCone(65.0))).isTrue();
        assertThat(PayloadConstraintMath.insideFovCone(OBSERVER, los60, groundCone(180.0))).isTrue();
        Vector3 nadir = targetAtOffAxis(0.0).subtract(OBSERVER);
        assertThat(PayloadConstraintMath.insideFovCone(OBSERVER, nadir, groundCone(57.5))).isTrue();
        Vector3 horizon = new Vector3(0.0, 5_000_000.0, 0.0);
        assertThat(PayloadConstraintMath.insideFovCone(OBSERVER, horizon, groundCone(90.0))).isTrue();
        assertThat(PayloadConstraintMath.insideFovCone(OBSERVER, horizon, groundCone(89.9))).isFalse();
    }

    /** 同一个视线样本位于姿态窗口内但不在57.5°锥内：两个模式得出不同结果，证明只走所选分支。 */
    @Test
    void pointingModeChoosesOnlyItsOwnDirectionCheck() {
        Vector3 target = targetAtOffAxis(60.0);
        Vector3 sun = new Vector3(0.0, 0.0, 1.0);
        assertThat(PayloadConstraintMath.isVisible(OBSERVER, VELOCITY, target, groundCone(57.5),
                null, 0.0, true, sun, true)).isFalse();
        assertThat(PayloadConstraintMath.isVisible(OBSERVER, VELOCITY, target, window(-40.0, 0.0),
                null, 0.0, true, sun, true)).isTrue();
        assertThat(PayloadConstraintMath.isVisible(OBSERVER, VELOCITY, target, groundCone(65.0),
                null, 0.0, true, sun, true)).isTrue();
    }

    @Test
    void legacyStandardProfileWithoutModeIsConvertedByOldSemantics() throws Exception {
        PayloadConstraintFactory factory = new PayloadConstraintFactory(new ObjectMapper());
        String oldSpace = "{\"payloadType\":\"SPACE\",\"distance\":[1000000,4000000],"
                + "\"distanceUnit\":\"M\",\"azimuth\":[90,270],\"elevation\":[-4,60],"
                + "\"angleRate\":0.3,\"sunAvoidHalfAngle\":90}";
        PayloadConstraint space = factory.parse(oldSpace);
        assertThat(space.getPointingMode()).isEqualTo(PayloadPointingMode.ATTITUDE_WINDOW);
        assertThat(space.getFovHalfAngleDeg()).isNull();
        assertThat(space.getAzimuthMinDeg()).isEqualTo(90.0);

        String cone = "{\"payloadType\":\"GROUND\",\"distance\":[1000000,4000000],"
                + "\"distanceUnit\":\"M\",\"angleRate\":1,\"sunAvoidHalfAngle\":45,"
                + "\"pointingMode\":\"FOV_CONE\",\"fovHalfAngleDeg\":57.5}";
        PayloadConstraint ground = factory.parse(cone);
        assertThat(ground.getPointingMode()).isEqualTo(PayloadPointingMode.FOV_CONE);
        assertThat(ground.getFovHalfAngleDeg()).isEqualTo(57.5);
        assertThat(ground.getAzimuthMinDeg()).isNull();
        // 新模式选中视场锥但缺半角时明确拒绝。
        assertThatThrownBy(() -> factory.parse("{\"payloadType\":\"GROUND\",\"distance\":[1000000,4000000],"
                + "\"distanceUnit\":\"M\",\"angleRate\":1,\"sunAvoidHalfAngle\":45,"
                + "\"pointingMode\":\"FOV_CONE\"}")).hasMessageContaining("视场锥半角");
    }

    @Test
    void directFactoryRejectsNonFiniteFovOnlyInConeMode() {
        assertThrows(IllegalArgumentException.class, () -> PayloadConstraint.space(
                0.0, 40_000_000.0, null, null, null, null, 0.0, 0.0, null,
                Double.NaN, PayloadPointingMode.FOV_CONE));
        assertThrows(IllegalArgumentException.class, () -> PayloadConstraint.ground(
                0.0, 40_000_000.0, null, null, null, null, 0.0, 0.0, null,
                Double.POSITIVE_INFINITY, PayloadPointingMode.FOV_CONE));
    }
}
