package com.runisys.orbit.spacevisibility.domain.ballistic.visibility;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.runisys.orbit.spacevisibility.domain.payload.PayloadConstraint;

/**
 * 目标飞行阶段划分、相机角色映射与最低海拔高度判定的纯领域单元测试。
 *
 * <p>不启动卫星传播与窗口扫描，直接针对 {@link TargetPhaseVisibility} 的静态规则验证：
 * <ol>
 *   <li>阶段划分的区间开闭与边界容差：助推段、关机后自由段、再入段，以及高超目标的滑翔前过渡段、滑翔段、
 *       滑翔后间隔段；发射前相对秒数为负时返回 null；</li>
 *   <li>相机允许矩阵与用户口径逐项一致：对“目标类型 × 飞行阶段 × 对地/对空 × 精跟/监视引导”做全组合枚举，
 *       任何未在规则中明确允许的组合一律不可见；</li>
 *   <li>最低海拔门槛恰好等于时满足、NaN/无穷不满足；</li>
 *   <li>标准载荷缺省角色为监视引导，旧中文四类及其别名“对地引导”的角色解析。</li>
 * </ol>
 * </p>
 */
class TargetPhaseVisibilityTest {

    private static final OrbitCalculator.TargetPhaseConfig BALLISTIC = phase(
            OrbitCalculator.TargetCategory.BALLISTIC, 8.0, null, null, 20.0, 10000.0);
    private static final OrbitCalculator.TargetPhaseConfig HYPERSONIC = phase(
            OrbitCalculator.TargetCategory.HYPERSONIC, 5.0, 10.0, 18.0, 24.0, 5000.0);

    private static OrbitCalculator.TargetPhaseConfig phase(OrbitCalculator.TargetCategory type,
                                                           Double boost, Double glideStart, Double glideEnd,
                                                           Double reentry, Double minimumAltitudeM) {
        return new OrbitCalculator.TargetPhaseConfig(type, boost, glideStart, glideEnd, reentry, minimumAltitudeM);
    }

    private static void assertPhase(OrbitCalculator.TargetPhaseConfig config, double relativeSec,
                                    OrbitCalculator.FlightPhase expected) {
        assertEquals(expected, TargetPhaseVisibility.classifyPhase(config, relativeSec),
                "相对发射 " + relativeSec + " 秒应划入 " + expected);
    }

    @Test
    void 弹道目标三阶段区间开闭与边界容差正确() {
        // 发射前（相对秒为负）不属于任何飞行阶段
        assertNull(TargetPhaseVisibility.classifyPhase(BALLISTIC, -1.0));
        assertNull(TargetPhaseVisibility.classifyPhase(BALLISTIC, -1e-6));
        // [0, boost] 为助推段；浮点步进累加误差（如 0.1*80=8.000000000000000）在 1e-9 容差内仍归助推段
        assertPhase(BALLISTIC, 0.0, OrbitCalculator.FlightPhase.BOOST);
        assertPhase(BALLISTIC, 8.0, OrbitCalculator.FlightPhase.BOOST);
        assertPhase(BALLISTIC, 8.0 + 5e-10, OrbitCalculator.FlightPhase.BOOST);
        // (boost, reentry) 为关机后自由段
        assertPhase(BALLISTIC, 8.001, OrbitCalculator.FlightPhase.MIDCOURSE);
        assertPhase(BALLISTIC, 14.0, OrbitCalculator.FlightPhase.MIDCOURSE);
        assertPhase(BALLISTIC, 19.999, OrbitCalculator.FlightPhase.MIDCOURSE);
        // [reentry, +∞) 为再入段
        assertPhase(BALLISTIC, 20.0, OrbitCalculator.FlightPhase.REENTRY);
        assertPhase(BALLISTIC, 20.0 - 5e-10, OrbitCalculator.FlightPhase.REENTRY);
        assertPhase(BALLISTIC, 3600.0, OrbitCalculator.FlightPhase.REENTRY);
    }

    @Test
    void 弹道目标特殊取值不产生空区间() {
        // 助推时长为 0：不划分助推段，发射即进入关机后自由段
        OrbitCalculator.TargetPhaseConfig zeroBoost = phase(
                OrbitCalculator.TargetCategory.BALLISTIC, 0.0, null, null, 20.0, 0.0);
        assertPhase(zeroBoost, 0.0, OrbitCalculator.FlightPhase.MIDCOURSE);
        assertPhase(zeroBoost, 19.999, OrbitCalculator.FlightPhase.MIDCOURSE);
        assertPhase(zeroBoost, 20.0, OrbitCalculator.FlightPhase.REENTRY);
        // 助推结束即再入：没有自由段
        OrbitCalculator.TargetPhaseConfig noMidcourse = phase(
                OrbitCalculator.TargetCategory.BALLISTIC, 20.0, null, null, 20.0, 0.0);
        assertPhase(noMidcourse, 19.999, OrbitCalculator.FlightPhase.BOOST);
        assertPhase(noMidcourse, 20.0, OrbitCalculator.FlightPhase.BOOST);
        assertPhase(noMidcourse, 20.001, OrbitCalculator.FlightPhase.REENTRY);
        // 未配置阶段时任何时刻都不划阶段
        assertNull(TargetPhaseVisibility.classifyPhase(null, 5.0));
    }

    @Test
    void 高超目标五阶段区间与紧邻边界正确() {
        assertNull(TargetPhaseVisibility.classifyPhase(HYPERSONIC, -0.5));
        assertPhase(HYPERSONIC, 0.0, OrbitCalculator.FlightPhase.BOOST);
        assertPhase(HYPERSONIC, 5.0, OrbitCalculator.FlightPhase.BOOST);
        assertPhase(HYPERSONIC, 5.001, OrbitCalculator.FlightPhase.PRE_GLIDE);
        assertPhase(HYPERSONIC, 9.999, OrbitCalculator.FlightPhase.PRE_GLIDE);
        assertPhase(HYPERSONIC, 10.0, OrbitCalculator.FlightPhase.GLIDE);
        assertPhase(HYPERSONIC, 18.0, OrbitCalculator.FlightPhase.GLIDE);
        assertPhase(HYPERSONIC, 18.001, OrbitCalculator.FlightPhase.POST_GLIDE);
        assertPhase(HYPERSONIC, 23.999, OrbitCalculator.FlightPhase.POST_GLIDE);
        assertPhase(HYPERSONIC, 24.0, OrbitCalculator.FlightPhase.REENTRY);
        assertPhase(HYPERSONIC, 600.0, OrbitCalculator.FlightPhase.REENTRY);
    }

    @Test
    void 高超目标紧邻边界不留过渡缝隙() {
        // boost == glideStart 且 glideEnd == reentryStart：助推结束后直接滑翔、滑翔结束后直接再入
        OrbitCalculator.TargetPhaseConfig seamless = phase(
                OrbitCalculator.TargetCategory.HYPERSONIC, 5.0, 5.0, 18.0, 18.0, 0.0);
        assertPhase(seamless, 5.0, OrbitCalculator.FlightPhase.BOOST);
        assertPhase(seamless, 5.001, OrbitCalculator.FlightPhase.GLIDE);
        assertPhase(seamless, 18.0, OrbitCalculator.FlightPhase.GLIDE);
        assertPhase(seamless, 18.001, OrbitCalculator.FlightPhase.REENTRY);
    }

    @Test
    void 相机允许矩阵与用户口径全组合一致() {
        // 弹道目标：助推段与再入段仅对地两类相机；关机后自由段为对地监视引导 + 对空两类（对地精跟不可见）
        for (OrbitCalculator.FlightPhase p : OrbitCalculator.FlightPhase.values()) {
            boolean ground = p == OrbitCalculator.FlightPhase.BOOST || p == OrbitCalculator.FlightPhase.REENTRY;
            assertEquals(ground, allowedInPhase(OrbitCalculator.TargetCategory.BALLISTIC, p, true,
                    OrbitCalculator.CameraRole.FINE_TRACKING), "弹道/对地精跟/" + p);
            assertEquals(ground || p == OrbitCalculator.FlightPhase.MIDCOURSE, allowedInPhase(
                    OrbitCalculator.TargetCategory.BALLISTIC, p, true,
                    OrbitCalculator.CameraRole.SURVEILLANCE_GUIDANCE), "弹道/对地监视引导/" + p);
            assertEquals(p == OrbitCalculator.FlightPhase.MIDCOURSE, allowedInPhase(
                    OrbitCalculator.TargetCategory.BALLISTIC, p, false,
                    OrbitCalculator.CameraRole.FINE_TRACKING), "弹道/对空精跟/" + p);
            assertEquals(p == OrbitCalculator.FlightPhase.MIDCOURSE, allowedInPhase(
                    OrbitCalculator.TargetCategory.BALLISTIC, p, false,
                    OrbitCalculator.CameraRole.SURVEILLANCE_GUIDANCE), "弹道/对空监视引导/" + p);
        }
        // 高超目标：助推段、滑翔段、再入段仅对地两类；其余（滑翔前过渡段、滑翔后间隔段）仅对空两类。
        // 弹道专属的关机后自由段对高超目标不是合法阶段，必须一律不可见。
        for (OrbitCalculator.FlightPhase p : OrbitCalculator.FlightPhase.values()) {
            boolean ground = p == OrbitCalculator.FlightPhase.BOOST || p == OrbitCalculator.FlightPhase.GLIDE
                    || p == OrbitCalculator.FlightPhase.REENTRY;
            boolean air = p == OrbitCalculator.FlightPhase.PRE_GLIDE || p == OrbitCalculator.FlightPhase.POST_GLIDE;
            for (OrbitCalculator.CameraRole role : OrbitCalculator.CameraRole.values()) {
                assertEquals(ground, allowedInPhase(OrbitCalculator.TargetCategory.HYPERSONIC, p, true, role),
                        "高超/对地" + role + "/" + p);
                assertEquals(air, allowedInPhase(OrbitCalculator.TargetCategory.HYPERSONIC, p, false, role),
                        "高超/对空" + role + "/" + p);
            }
        }
        // 阶段未知（发射前）或目标类型缺失时一律不可见
        assertFalse(allowedInPhase(OrbitCalculator.TargetCategory.BALLISTIC, null, true,
                OrbitCalculator.CameraRole.FINE_TRACKING));
        assertFalse(TargetPhaseVisibility.isCameraAllowedInPhase(null, OrbitCalculator.FlightPhase.BOOST,
                true, OrbitCalculator.CameraRole.FINE_TRACKING));
    }

    @Test
    void 最低海拔恰好等于门槛时满足且非有限数不满足() {
        assertTrue(TargetPhaseVisibility.isAltitudeAllowed(10000.0, BALLISTIC));
        assertTrue(TargetPhaseVisibility.isAltitudeAllowed(10000.0 - 5e-9, BALLISTIC), "椭球高往返舍入误差在容差内");
        assertTrue(TargetPhaseVisibility.isAltitudeAllowed(10000.01, BALLISTIC));
        assertFalse(TargetPhaseVisibility.isAltitudeAllowed(9999.99, BALLISTIC));
        assertFalse(TargetPhaseVisibility.isAltitudeAllowed(Double.NaN, BALLISTIC));
        assertFalse(TargetPhaseVisibility.isAltitudeAllowed(Double.POSITIVE_INFINITY, BALLISTIC));
        assertFalse(TargetPhaseVisibility.isAltitudeAllowed(-500.0, BALLISTIC), "低于正门槛不可见");
        // 门槛允许零与负值；未配置阶段时不做海拔限制
        OrbitCalculator.TargetPhaseConfig negative = phase(
                OrbitCalculator.TargetCategory.BALLISTIC, 1.0, null, null, 2.0, -1000.0);
        assertTrue(TargetPhaseVisibility.isAltitudeAllowed(-999.0, negative));
        assertFalse(TargetPhaseVisibility.isAltitudeAllowed(-1000.01, negative));
        assertTrue(TargetPhaseVisibility.isAltitudeAllowed(Double.NaN, null));
    }

    @Test
    void 相机角色解析标准载荷缺省为监视引导且旧别名对地引导为监视引导() {
        // 标准载荷未显式给角色：按监视引导兼容
        OrbitCalculator.SensorVisibilityConfig standard = OrbitCalculator.SensorVisibilityConfig.standard(
                PayloadConstraint.ground(0.0, 800000.0, null, null, -91.0, -87.0, 10.0, 0.0, null, 180.0));
        assertTrue(TargetPhaseVisibility.isGroundPayload(standard));
        assertEquals(OrbitCalculator.CameraRole.SURVEILLANCE_GUIDANCE, TargetPhaseVisibility.resolveCameraRole(standard));
        // 显式角色优先
        OrbitCalculator.SensorVisibilityConfig explicit = OrbitCalculator.SensorVisibilityConfig.standard(
                PayloadConstraint.ground(0.0, 800000.0, null, null, -91.0, -87.0, 10.0, 0.0, null, 180.0),
                OrbitCalculator.CameraRole.FINE_TRACKING);
        assertEquals(OrbitCalculator.CameraRole.FINE_TRACKING, TargetPhaseVisibility.resolveCameraRole(explicit));
        // 旧中文四类：对地跟踪/对空跟踪为精跟，对地监视/对空监视为监视引导
        assertEquals(OrbitCalculator.CameraRole.FINE_TRACKING, legacyRole("对地跟踪"));
        assertEquals(OrbitCalculator.CameraRole.SURVEILLANCE_GUIDANCE, legacyRole("对地监视"));
        assertEquals(OrbitCalculator.CameraRole.FINE_TRACKING, legacyRole("对空跟踪"));
        assertEquals(OrbitCalculator.CameraRole.SURVEILLANCE_GUIDANCE, legacyRole("对空监视"));
        // 历史别名“对地引导”按业务口径属监视引导；“对空引导”沿用对空跟踪的精跟（对空角色不影响阶段可见性）
        assertEquals(OrbitCalculator.CameraRole.SURVEILLANCE_GUIDANCE, legacyRole("对地引导"));
        assertEquals(OrbitCalculator.CameraRole.FINE_TRACKING, legacyRole("对空引导"));
        // 大地/地对空归类
        assertTrue(TargetPhaseVisibility.isGroundPayload(legacy("对地监视")));
        assertFalse(TargetPhaseVisibility.isGroundPayload(legacy("对空监视")));
        assertFalse(TargetPhaseVisibility.isGroundPayload(OrbitCalculator.SensorVisibilityConfig.standard(
                PayloadConstraint.space(0.0, 8000000.0, null, null, null, null, 0.0, 0.0, null, 180.0), null)));
        // 归一化配置时角色须随配置复制，避免在窗口扫描入口丢失
        assertEquals(OrbitCalculator.CameraRole.FINE_TRACKING,
                BallisticVisibilityGeometry.normalizeSensorConfig(explicit, 140.0).cameraRole);
    }

    private static boolean allowedInPhase(OrbitCalculator.TargetCategory type, OrbitCalculator.FlightPhase phase,
                                          boolean ground, OrbitCalculator.CameraRole role) {
        return TargetPhaseVisibility.isCameraAllowedInPhase(type, phase, ground, role);
    }

    private static OrbitCalculator.SensorVisibilityConfig legacy(String text) {
        return OrbitCalculator.SensorVisibilityConfig.forPayload(text, 0.0, 45.0);
    }

    private static OrbitCalculator.CameraRole legacyRole(String text) {
        return TargetPhaseVisibility.resolveCameraRole(legacy(text));
    }
}
