package com.runisys.orbit.spacevisibility.domain.payload;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.runisys.orbit.spacevisibility.application.space.PayloadConstraintFactory;
import com.runisys.orbit.spacevisibility.domain.geometry.Vector3;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 天底轴视场半角锥的边界与注入位置测试。
 * 覆盖四类边界：参数校验、纯几何锥判定、弹道标准判定链拦截、
 * 空间 profile 的严格/宽松解析分支；均以 180 度为等效不限的上边界。
 */
class FovHalfAngleConeTest {

    /** 观测星固定在 +X 轴 7000 公里处，天底方向为 -X 轴；目标沿天底方向偏转给定离轴角。 */
    private static final Vector3 OBSERVER = new Vector3(7_000_000.0, 0.0, 0.0);

    /** 构造相对天底方向偏转 offAxisDeg 离轴角、斜距 5000 公里的目标位置。 */
    private static Vector3 targetAtOffAxis(double offAxisDeg) {
        double rangeM = 5_000_000.0;
        double radians = Math.toRadians(offAxisDeg);
        return new Vector3(
                OBSERVER.getX() + rangeM * -Math.cos(radians),
                OBSERVER.getY() + rangeM * Math.sin(radians),
                0.0);
    }

    /** 构造视场半角为 fovHalfAngleDeg、其余条件全部放开的对地载荷。 */
    private static PayloadConstraint groundWithFov(double fovHalfAngleDeg) {
        return StandardPayloads.create(PayloadType.GROUND, 0.0, 40_000_000.0,
                null, null, null, null, 0.0, 0.0, null, fovHalfAngleDeg);
    }

    /** 视场半角必填且取值 (0,180]：缺字段、零、负数、超界、非有限全部拒绝，边界值保留。 */
    @Test
    void fovHalfAngleValidationCoversRequiredAndRange() {
        assertThatThrownBy(() -> groundWithFov(Double.NaN))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("视场半角");
        assertThatThrownBy(() -> StandardPayloads.create(PayloadType.GROUND, 0.0, 40_000_000.0,
                null, null, null, null, 0.0, 0.0, null, null))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("视场半角");
        assertThatThrownBy(() -> groundWithFov(0.0))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("大于0且不超过180");
        assertThatThrownBy(() -> groundWithFov(-1.0))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("大于0且不超过180");
        assertThatThrownBy(() -> groundWithFov(180.1))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("大于0且不超过180");
        assertThat(groundWithFov(57.5).getFovHalfAngleDeg()).isEqualTo(57.5);
        assertThat(groundWithFov(180.0).getFovHalfAngleDeg()).isEqualTo(180.0);
    }

    /** 纯几何锥判定：离轴角等于半角通过，超过半角拒绝；180 度对全空间恒通过。 */
    @Test
    void insideFovConeAppliesNadirAxisHalfAngle() {
        Vector3 lineOfSightAt60Deg = targetAtOffAxis(60.0).subtract(OBSERVER);
        assertThat(PayloadConstraintMath.insideFovCone(OBSERVER, lineOfSightAt60Deg, groundWithFov(57.5))).isFalse();
        assertThat(PayloadConstraintMath.insideFovCone(OBSERVER, lineOfSightAt60Deg, groundWithFov(58.0))).isFalse();
        assertThat(PayloadConstraintMath.insideFovCone(OBSERVER, lineOfSightAt60Deg, groundWithFov(65.0))).isTrue();
        assertThat(PayloadConstraintMath.insideFovCone(OBSERVER, lineOfSightAt60Deg, groundWithFov(180.0))).isTrue();
        Vector3 nadirLineOfSight = targetAtOffAxis(0.0).subtract(OBSERVER);
        assertThat(PayloadConstraintMath.insideFovCone(OBSERVER, nadirLineOfSight, groundWithFov(57.5))).isTrue();
        // 等值边界取 90 度水平视线：acos(0) 精确返回 90，离轴角等于半角视为通过。
        Vector3 lineOfSightAtHorizon = new Vector3(0.0, 5_000_000.0, 0.0);
        assertThat(PayloadConstraintMath.insideFovCone(OBSERVER, lineOfSightAtHorizon, groundWithFov(90.0))).isTrue();
        assertThat(PayloadConstraintMath.insideFovCone(OBSERVER, lineOfSightAtHorizon, groundWithFov(89.9))).isFalse();
    }

    /** 弹道标准判定链：视场锥在斜距之后、太阳回避之前拦截，锥外样本即使其余条件全部放开也不可见。 */
    @Test
    void ballisticStandardJudgementRejectsOutsideFovCone() {
        Vector3 targetAt60Deg = targetAtOffAxis(60.0);
        Vector3 lineOfSight = targetAt60Deg.subtract(OBSERVER);
        Vector3 arbitrarySun = new Vector3(0.0, 0.0, 1.0);
        // 太阳回避关闭、姿态窗口不限、无前一条视线（角速度放行）：视场锥成为唯一可拒绝项。
        assertThat(PayloadConstraintMath.isVisible(OBSERVER, new Vector3(0.0, 1.0, 0.0), targetAt60Deg,
                groundWithFov(57.5), null, 0.0, true, arbitrarySun, true)).isFalse();
        assertThat(PayloadConstraintMath.isVisible(OBSERVER, new Vector3(0.0, 1.0, 0.0), targetAt60Deg,
                groundWithFov(65.0), null, 0.0, true, arbitrarySun, true)).isTrue();
    }

    /** 空间 profile 解析：保存/计算严格要求视场半角，回显宽松以 180 度占位且不报错。 */
    @Test
    void factoryParsesFovStrictlyForSaveAndLenientlyForEcho() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        PayloadConstraintFactory factory = new PayloadConstraintFactory(mapper);
        String jsonWithoutFov = "{\"payloadType\":\"SPACE\",\"distance\":[1000000,4000000],"
                + "\"distanceUnit\":\"M\",\"angleRate\":0.3,\"sunAvoidHalfAngle\":90}";
        assertThatThrownBy(() -> factory.parse(jsonWithoutFov))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("载荷缺少视场半角，请重新保存配置");
        PayloadConstraint lenient = factory.parseLenient(
                mapper.readValue(jsonWithoutFov, PayloadConstraintFactory.PayloadDefinition.class));
        assertThat(lenient.getFovHalfAngleDeg()).isEqualTo(180.0);
        String jsonWithFov = "{\"payloadType\":\"SPACE\",\"distance\":[1000000,4000000],"
                + "\"distanceUnit\":\"M\",\"angleRate\":0.3,\"sunAvoidHalfAngle\":90,\"fovHalfAngleDeg\":57.5}";
        assertThat(factory.parse(jsonWithFov).getFovHalfAngleDeg()).isEqualTo(57.5);
    }


    /** 构造器自身也拒绝 NaN/Infinity：绕过 StandardPayloads 的直接工厂调用同样不能漏过。 */
    @Test
    void payloadConstraintConstructorRejectsNonFiniteFov() {
        assertThrows(IllegalArgumentException.class, () -> PayloadConstraint.space(
                0.0, 40_000_000.0, null, null, null, null, 0.0, 0.0, null, Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> PayloadConstraint.ground(
                0.0, 40_000_000.0, null, null, null, null, 0.0, 0.0, null, Double.POSITIVE_INFINITY));
    }

    /** 视场锥与姿态窗口独立生效取交集：窗口内锥外、锥内窗口外都不可见，交集内才可见。 */
    @Test
    void fovConeAndAttitudeWindowIntersect() {
        Vector3 targetAt60Deg = targetAtOffAxis(60.0);
        // 天底离轴角 60°；俯仰 −30°（arcsin(−0.5)）。
        // 组合一：俯仰窗口含 −30°（窗口内），视场半角 57.5°（锥外）→ 不可见。
        PayloadConstraint windowInsideFovOutside = StandardPayloads.create(PayloadType.GROUND,
                0.0, 40_000_000.0, null, null, -91.0, 0.0, 0.0, 0.0, null, 57.5);
        assertThat(PayloadConstraintMath.isVisible(OBSERVER, new Vector3(0.0, 1.0, 0.0), targetAt60Deg,
                windowInsideFovOutside, null, 0.0, true, new Vector3(0.0, 0.0, 1.0), true)).isFalse();
        // 组合二：视场半角 65°（锥内），俯仰窗口 −10°～0° 不含 −30°（窗口外）→ 不可见。
        PayloadConstraint fovInsideWindowOutside = StandardPayloads.create(PayloadType.GROUND,
                0.0, 40_000_000.0, null, null, -10.0, 0.0, 0.0, 0.0, null, 65.0);
        assertThat(PayloadConstraintMath.isVisible(OBSERVER, new Vector3(0.0, 1.0, 0.0), targetAt60Deg,
                fovInsideWindowOutside, null, 0.0, true, new Vector3(0.0, 0.0, 1.0), true)).isFalse();
        // 组合三：两者都满足 → 可见。
        PayloadConstraint bothInside = StandardPayloads.create(PayloadType.GROUND,
                0.0, 40_000_000.0, null, null, -91.0, 0.0, 0.0, 0.0, null, 65.0);
        assertThat(PayloadConstraintMath.isVisible(OBSERVER, new Vector3(0.0, 1.0, 0.0), targetAt60Deg,
                bothInside, null, 0.0, true, new Vector3(0.0, 0.0, 1.0), true)).isTrue();
    }
}
