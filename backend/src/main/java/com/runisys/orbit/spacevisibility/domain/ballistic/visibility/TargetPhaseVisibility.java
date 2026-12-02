package com.runisys.orbit.spacevisibility.domain.ballistic.visibility;

import com.runisys.orbit.spacevisibility.domain.payload.PayloadType;

import static com.runisys.orbit.spacevisibility.domain.ballistic.visibility.OrbitCalculator.CameraRole;
import static com.runisys.orbit.spacevisibility.domain.ballistic.visibility.OrbitCalculator.FlightPhase;
import static com.runisys.orbit.spacevisibility.domain.ballistic.visibility.OrbitCalculator.SensorVisibilityConfig;
import static com.runisys.orbit.spacevisibility.domain.ballistic.visibility.OrbitCalculator.TargetCategory;
import static com.runisys.orbit.spacevisibility.domain.ballistic.visibility.OrbitCalculator.TargetPhaseConfig;

/**
 * 目标飞行阶段划分、相机角色映射与最低海拔高度判定规则。
 *
 * <p>物理与业务规则：
 * <ul>
 *   <li>时间基准：以目标当前候选发射时刻为零点（相对飞行秒数 {@code relativeTimeSec >= 0}）。</li>
 *   <li>海拔门槛：在全部飞行阶段均要求目标 WGS84 海拔高度满足 {@code heightM >= minimumAltitudeM}，
 *       恰好等于门槛时判为满足高度条件；无需地形高程数据。</li>
 *   <li>弹道目标（{@link TargetCategory#BALLISTIC}）：
 *     <ul>
 *       <li>助推段 {@code [0, boostDurationSec]}（当 {@code boostDurationSec > 0}）：对地精跟、对地监视引导可见，对空不可见；</li>
 *       <li>关机后自由段 {@code (boostDurationSec, reentryStartSec)}：对地监视引导、对空精跟、对空监视可见，对地精跟不可见；</li>
 *       <li>再入段 {@code [reentryStartSec, +∞)}：对地精跟、对地监视引导可见，对空不可见。</li>
 *     </ul>
 *   </li>
 *   <li>高超目标（{@link TargetCategory#HYPERSONIC}）：
 *     <ul>
 *       <li>助推段 {@code [0, boostDurationSec]}（当 {@code boostDurationSec > 0}）：对地精跟、对地监视引导可见；</li>
 *       <li>滑翔前过渡段 {@code (boostDurationSec, glideStartSec)}：对空精跟、对空监视可见；</li>
 *       <li>滑翔段 {@code [glideStartSec, glideEndSec]}：对地精跟、对地监视引导可见；</li>
 *       <li>滑翔后间隔段 {@code (glideEndSec, reentryStartSec)}（若存在间隔）：对空精跟、对空监视可见；</li>
 *       <li>再入段 {@code [reentryStartSec, +∞)}：对地精跟、对地监视引导可见。</li>
 *     </ul>
 *   </li>
 * </ul>
 * </p>
 */
final class TargetPhaseVisibility {

    /**
     * 采样时间边界容差（秒）。弹道采样最小步长为 1e-3 秒（毫秒级），
     * 1e-9 秒（1 纳秒）仅用于消除 IEEE-754 浮点步进累加（如 0.1 * 3 = 0.30000000000000004）带来的端点漂移。
     */
    private static final double PHASE_TIME_EPSILON_SEC = 1e-9;

    /**
     * 海拔高度数值容差（米）。WGS84 椭球 {@code ecefToGeodetic} 在地球半径量级（6.378e6 m）下的双精度舍入误差约为 1e-9 m，
     * 使用 1e-8 m（10 纳米）保证由精确门槛海拔构造的坐标在往返转换后严格满足“恰好等于门槛时可见”的约定。
     */
    private static final double ALTITUDE_EPSILON_M = 1e-8;

    private TargetPhaseVisibility() {
    }

    /**
     * 判断载荷是否属于对地观测大类（{@code GROUND} 或历史对地监视/对地跟踪）。
     *
     * @param config 归一化后的传感器配置
     * @return {@code true} 表示对地载荷，{@code false} 表示对空载荷
     */
    static boolean isGroundPayload(SensorVisibilityConfig config) {
        if (config == null) {
            return true;
        }
        if (config.standardConstraint != null) {
            return config.standardConstraint.getPayloadType() == PayloadType.GROUND;
        }
        OrbitCalculator.PayloadType legacyType = config.payloadType == null
                ? OrbitCalculator.PayloadType.GROUND_SURVEILLANCE
                : config.payloadType;
        return legacyType == OrbitCalculator.PayloadType.GROUND_SURVEILLANCE
                || legacyType == OrbitCalculator.PayloadType.GROUND_TRACKING;
    }

    /**
     * 解析载荷的相机细分角色（精跟 vs 监视引导）。
     * 显式指定 {@code cameraRole} 时优先采用；未指定时标准载荷默认按 {@link CameraRole#SURVEILLANCE_GUIDANCE} 兼容，
     * 历史中文四类按 对地跟踪=精跟、对地监视=监视引导、对空跟踪=精跟、对空监视=监视引导 映射。
     * 历史别名“对地引导”在配置创建时已显式记为监视引导（见
     * {@link SensorVisibilityConfig#forPayload(String, double, double)}），到此处按显式角色处理，不会落入精跟。
     * 对空载荷两类角色在各飞行阶段的允许规则相同，映射结果不影响对空可见性。
     *
     * @param config 传感器配置
     * @return 非空的相机角色枚举
     */
    static CameraRole resolveCameraRole(SensorVisibilityConfig config) {
        if (config == null) {
            return CameraRole.SURVEILLANCE_GUIDANCE;
        }
        if (config.cameraRole != null) {
            return config.cameraRole;
        }
        if (config.standardConstraint != null) {
            return CameraRole.SURVEILLANCE_GUIDANCE;
        }
        OrbitCalculator.PayloadType legacyType = config.payloadType == null
                ? OrbitCalculator.PayloadType.GROUND_SURVEILLANCE
                : config.payloadType;
        switch (legacyType) {
            case GROUND_TRACKING:
            case AIR_TRACKING:
                return CameraRole.FINE_TRACKING;
            case GROUND_SURVEILLANCE:
            case AIR_SURVEILLANCE:
            default:
                return CameraRole.SURVEILLANCE_GUIDANCE;
        }
    }

    /**
     * 根据目标阶段配置与相对发射时刻的秒数划分当前采样点所属飞行阶段。
     *
     * @param phaseConfig     目标阶段与高度配置
     * @param relativeTimeSec 相对该目标发射时刻的飞行秒数
     * @return 当前所属飞行阶段；发射前（{@code relativeTimeSec < 0}）返回 {@code null}
     */
    static FlightPhase classifyPhase(TargetPhaseConfig phaseConfig, double relativeTimeSec) {
        if (phaseConfig == null || relativeTimeSec < -PHASE_TIME_EPSILON_SEC) {
            return null;
        }
        if (phaseConfig.targetType == TargetCategory.BALLISTIC) {
            if (phaseConfig.boostDurationSec > 0.0
                    && relativeTimeSec <= phaseConfig.boostDurationSec + PHASE_TIME_EPSILON_SEC) {
                return FlightPhase.BOOST;
            }
            if (relativeTimeSec >= phaseConfig.reentryStartSec - PHASE_TIME_EPSILON_SEC) {
                return FlightPhase.REENTRY;
            }
            return FlightPhase.MIDCOURSE;
        }
        if (phaseConfig.boostDurationSec > 0.0
                && relativeTimeSec <= phaseConfig.boostDurationSec + PHASE_TIME_EPSILON_SEC) {
            return FlightPhase.BOOST;
        }
        if (relativeTimeSec < phaseConfig.glideStartSec.doubleValue() - PHASE_TIME_EPSILON_SEC) {
            return FlightPhase.PRE_GLIDE;
        }
        if (relativeTimeSec <= phaseConfig.glideEndSec.doubleValue() + PHASE_TIME_EPSILON_SEC) {
            return FlightPhase.GLIDE;
        }
        if (relativeTimeSec < phaseConfig.reentryStartSec - PHASE_TIME_EPSILON_SEC) {
            return FlightPhase.POST_GLIDE;
        }
        return FlightPhase.REENTRY;
    }

    /**
     * 判断目标海拔高度是否满足最低海拔高度门槛（全飞行阶段生效，恰好等于门槛时满足条件）。
     *
     * @param heightM     目标当前 WGS84 大地高（米）
     * @param phaseConfig 目标阶段与高度配置
     * @return 满足高度条件返回 {@code true}
     */
    static boolean isAltitudeAllowed(double heightM, TargetPhaseConfig phaseConfig) {
        if (phaseConfig == null) {
            return true;
        }
        if (Double.isNaN(heightM) || Double.isInfinite(heightM)) {
            return false;
        }
        return heightM + ALTITUDE_EPSILON_M >= phaseConfig.minimumAltitudeM;
    }

    /**
     * 判断指定大类与相机角色的载荷在给定目标类型和飞行阶段下是否允许观测。
     *
     * @param targetType    目标类型（弹道 / 高超）
     * @param phase         当前采样点所属飞行阶段
     * @param groundPayload 是否为对地载荷
     * @param role          相机细分角色（精跟 / 监视引导）
     * @return 允许观测返回 {@code true}
     */
    static boolean isCameraAllowedInPhase(TargetCategory targetType,
                                          FlightPhase phase,
                                          boolean groundPayload,
                                          CameraRole role) {
        if (targetType == null || phase == null) {
            return false;
        }
        if (targetType == TargetCategory.BALLISTIC) {
            switch (phase) {
                case BOOST:
                case REENTRY:
                    return groundPayload;
                case MIDCOURSE:
                    return !groundPayload || role == CameraRole.SURVEILLANCE_GUIDANCE;
                default:
                    return false;
            }
        }
        switch (phase) {
            case BOOST:
            case GLIDE:
            case REENTRY:
                return groundPayload;
            case PRE_GLIDE:
            case POST_GLIDE:
                return !groundPayload;
            default:
                return false;
        }
    }
}
