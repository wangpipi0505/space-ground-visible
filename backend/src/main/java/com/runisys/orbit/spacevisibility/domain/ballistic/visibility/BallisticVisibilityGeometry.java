package com.runisys.orbit.spacevisibility.domain.ballistic.visibility;

import com.runisys.orbit.spacevisibility.domain.geometry.GeometryMath;
import com.runisys.orbit.spacevisibility.domain.payload.PayloadConstraint;
import com.runisys.orbit.spacevisibility.domain.payload.PayloadConstraintMath;
import com.runisys.orbit.spacevisibility.domain.space.illumination.IlluminationState;
import com.runisys.orbit.spacevisibility.domain.space.illumination.SolarGeometry;
import com.runisys.orbit.spacevisibility.domain.time.LegacyJ2000Time;

import static com.runisys.orbit.spacevisibility.domain.ballistic.visibility.OrbitCalculator.*;

/**
 * 弹道载荷视场、太阳回避和地球遮挡判定，输入位置单位米、时刻单位J2000秒。
 * 标准载荷使用共享PayloadConstraintMath；圆锥、椭球相切及退出滞回沿用各入口的验收口径。
 * 此类不读取轨迹文件、不扫描偏移，不管理HTTP或结果序列化。
 */
final class BallisticVisibilityGeometry {
    private BallisticVisibilityGeometry() {
    }

    /** 进入视场的角度容差，单位度；只用于抵消浮点边界误差。 */
    private static final double VISIBILITY_ENTER_TOLERANCE_DEG = 1e-9;

    /** 已进入弧段后的退出滞回容差，单位度；用于减少视场边界附近的碎片弧段。 */
    private static final double VISIBILITY_EXIT_HYSTERESIS_DEG = 1e-6;

    static boolean isTargetObservableFromSatellite(Vector3 satellite, Vector3 target, double sensorFovDeg) {
        Vector3 nadir = satellite.scale(-1.0);               // 天底方向 = 卫星指向地心
        Vector3 lineOfSight = target.subtract(satellite);     // 视线矢量 = 目标 - 卫星
        double angle = degrees(angleBetween(nadir, lineOfSight));
        return angle <= sensorFovDeg / 2.0 && hasLineOfSight(satellite, target);
    }

    static boolean isTargetObservableFromSatellite(Vector3 satellite, Vector3 target, double sensorFovDeg,
            double absoluteJ2000Sec) {
        Vector3 nadir = satellite.scale(-1.0);
        Vector3 lineOfSight = target.subtract(satellite);
        double angle = degrees(angleBetween(nadir, lineOfSight));
        return angle <= sensorFovDeg / 2.0
                && hasLineOfSightWgs84Ellipsoid(satellite, target, absoluteJ2000Sec);
    }

    static boolean isTargetObservableFromSatellite(Vector3 satellite, Vector3 target,
            SensorVisibilityConfig sensorConfig, double absoluteJ2000Sec, Vector3 sunDirectionEci) {
        return isTargetObservableFromSatellite(
                satellite,
                target,
                normalizeSensorConfig(sensorConfig, 140.0),
                absoluteJ2000Sec,
                sunDirectionEci,
                false);
    }

    static boolean isTargetObservableFromSatelliteStable(Vector3 satellite, Vector3 target, double sensorFovDeg,
            double absoluteJ2000Sec, boolean alreadyInArc) {
        Vector3 nadir = satellite.scale(-1.0);
        Vector3 lineOfSight = target.subtract(satellite);
        double angle = degrees(angleBetween(nadir, lineOfSight));
        double tolerance = alreadyInArc ? VISIBILITY_EXIT_HYSTERESIS_DEG : VISIBILITY_ENTER_TOLERANCE_DEG;
        // 先保留原有视场角判定，再加入极小边界容差；遮挡判断仍使用原 WGS84 椭球线段相交逻辑。
        return angle <= sensorFovDeg / 2.0 + tolerance
                && hasLineOfSightWgs84Ellipsoid(satellite, target, absoluteJ2000Sec);
    }

    /**
     * 旧口径稳定判定入口（保留全局时区偏移读取）：未显式传入请求局部 utcOffsetSec 的
     * 既有 Java 调用走本重载，行为与 STK06 缺陷3 修复前逐位一致。
     * Web 请求路径（STK06 缺陷3）一律走带 utcOffsetSec 参数的重载，不再读全局可变状态。
     */
    static boolean isTargetObservableFromSatelliteStable(Vector3 satellite, Vector3 target,
            SensorVisibilityConfig sensorConfig, double absoluteJ2000Sec, boolean alreadyInArc) {
        return isTargetObservableFromSatelliteStable(satellite, target, sensorConfig, absoluteJ2000Sec,
                alreadyInArc, OrbitCalculator.utcOffsetSec);
    }

    /**
     * 请求局部时区偏移口径的稳定判定入口（STK06 缺陷3）：太阳方向计算使用调用方显式传入的
     * utcOffsetSec，不再读取 {@link OrbitCalculator#utcOffsetSec} 全局可变字段，
     * 并发请求之间无互扰；判定几何与旧口径完全一致，单线程数值逐位不变。
     */
    static boolean isTargetObservableFromSatelliteStable(Vector3 satellite, Vector3 target,
            SensorVisibilityConfig sensorConfig, double absoluteJ2000Sec, boolean alreadyInArc,
            double utcOffsetSec) {
        return isTargetObservableFromSatellite(
                satellite,
                target,
                sensorConfig,
                absoluteJ2000Sec,
                sunDirectionEci(absoluteJ2000Sec, utcOffsetSec),
                alreadyInArc);
    }

    static boolean isTargetObservableFromSatellite(Vector3 satellite, Vector3 target,
            SensorVisibilityConfig sensorConfig, double absoluteJ2000Sec, Vector3 sunDirectionEci,
            boolean alreadyInArc) {
        if (satellite == null || target == null) {
            return false;
        }
        SensorVisibilityConfig config = normalizeSensorConfig(sensorConfig, 140.0);
        if (config.standardConstraint != null) {
            throw new IllegalArgumentException("标准载荷需使用含卫星速度与相邻LOS历史的标准判定入口");
        }
        Vector3 lineOfSight = target.subtract(satellite);
        double range = lineOfSight.norm();
        if (range <= 0.0) {
            return false;
        }
        if (isPositiveFinite(config.maxDetectRangeM) && range > config.maxDetectRangeM) {
            return false;
        }

        Vector3 nadir = satellite.scale(-1.0);
        double angle = degrees(angleBetween(nadir, lineOfSight));
        double tolerance = alreadyInArc ? VISIBILITY_EXIT_HYSTERESIS_DEG : VISIBILITY_ENTER_TOLERANCE_DEG;
        if (!isInPayloadFieldOfView(angle, config, tolerance)) {
            return false;
        }

        // 太阳规避角对所有载荷类型（含对地监视/跟踪）生效，仅当 sunExclusionAngleDeg 设为0才关闭；
        // 政策已由改动方案 A2 明确：太阳回避保护的是观测相机免受直射，对地载荷同样执行。观测星
        // 本影豁免已在标准载荷入口 isStandardTargetObservable 按观测星地影状态落地；本入口属
        // 历史 legacy 天底锥角兼容路径（不做清单第4项只读兼容），行为保持不变，不接入豁免。
        if (isPositiveFinite(config.sunExclusionAngleDeg) && sunDirectionEci != null) {
            double sunAngle = degrees(angleBetween(lineOfSight, sunDirectionEci));
            if (sunAngle < config.sunExclusionAngleDeg - tolerance) {
                return false;
            }
        }
        return hasLineOfSightWgs84Ellipsoid(satellite, target, absoluteJ2000Sec);
    }

    /**
     * 按载荷分类做视场判定，switch 天然互斥——单次判定只走一个分支。
     * 多载荷场景下由外层循环为每台载荷传入各自的 config 逐台判定，
     * 因此对空/对地载荷可在同一次计算中分别出窗口（见 resolveSatellitePayloads）。
     * simpleConeHalfAngleDeg 为正时走旧版简单圆锥分支，忽略载荷分类。
     */
    private static boolean isInPayloadFieldOfView(double angleDeg, SensorVisibilityConfig config,
            double toleranceDeg) {
        if (isPositiveFinite(config.simpleConeHalfAngleDeg)) {
            return angleDeg <= config.simpleConeHalfAngleDeg + toleranceDeg;
        }
        PayloadType type = config.payloadType == null ? PayloadType.GROUND_SURVEILLANCE : config.payloadType;
        switch (type) {
            case GROUND_TRACKING:
                return angleDeg <= DEFAULT_GROUND_TRACKING_HALF_ANGLE_DEG + toleranceDeg;
            case AIR_SURVEILLANCE:
                return angleDeg >= DEFAULT_AIR_SURVEILLANCE_INNER_ANGLE_DEG - toleranceDeg
                        && angleDeg <= DEFAULT_AIR_SURVEILLANCE_OUTER_ANGLE_DEG + toleranceDeg;
            case AIR_TRACKING:
                return angleDeg >= DEFAULT_AIR_TRACKING_INNER_ANGLE_DEG - toleranceDeg
                        && angleDeg <= DEFAULT_AIR_TRACKING_OUTER_ANGLE_DEG + toleranceDeg;
            case GROUND_SURVEILLANCE:
            default:
                return angleDeg <= DEFAULT_GROUND_SURVEILLANCE_HALF_ANGLE_DEG + toleranceDeg;
        }
    }

    /**
     * 标准弹道载荷判定入口；对地口径太阳回避按观测星地影状态豁免（文档对齐改动方案 A2/T32 落地，
     * A3/T35 起地影状态升级为球面三态模型）。
     *
     * <p>豁免政策（文档 1.2.2/1.2.3 注“卫星如果在地影区域则不需要考虑太阳规避角”）：太阳回避保护
     * 的是观测相机免受太阳直射，判定主体是观测星（红方卫星）自身的地影状态，与目标是否处于
     * 地影无关；观测星处于本影（{@link SolarGeometry#illumination} 球面三态模型输出
     * {@link IlluminationState#UMBRA}）时豁免太阳回避。A3/T35 起该模型启用有限太阳视半径
     * γ=16′（内部常量），可输出半影——半影仍有部分太阳直射，按保守原则<b>照常执行</b>太阳回避
     * （β≤γ 的环食区归类 SUNLIT，同样照常执行），本方法自 T32 起按“非 UMBRA 即生效”书写，
     * 三态落地后自动扩展，豁免逻辑与归因不变。旧语义（恒回避）不设运行时开关，
     * 语义一次切换；旧口径窗口由保留的旧黄金基准与探针复现，不双口径并存。</p>
     *
     * <p>帧一致性：观测星位置、目标位置与太阳方向同处 EME2000——弹道位置经 LegacyJ2000Frames 的
     * IAU1976 岁差/简化 IAU1980 章动/GAST 链定义在 EME2000 口径，T31 起 {@link #sunDirectionEci}
     * 已输出 DE405/EME2000 太阳方向，视线与太阳夹角、观测星与背日射线的几何均在同一系内计算，
     * 无跨帧混用。A3/T35 起观测星地影判定换用 {@link SolarGeometry#illumination} 的球面三态
     * 模型：地球取正球体（Re=6 378 137 m，见 SolarGeometry.ILLUMINATION_EARTH_RADIUS_M 元数据），
     * 判定只用量值 |r| 与夹角 α，球对称使结果与惯性系旋转无关；WGS84 椭球射线求交已在载荷判定
     * 域退役为测试对照实现，本影边界随模型口径的变化（椭球赤道隆起的秒级漂移）由探针量化记账，
     * 不作为缺陷处理。</p>
     *
     * <p>速度口径（改动方案 A1/T33）：视线角速度按矢量法判定，相对速度 = 目标惯性速度 −
     * 观测星惯性速度，二者必须同处 EME2000 且为显式瞬时速度（观测星=传播器解析/积分速度，
     * 目标=弹道轨迹速度列或相邻点差分）；不再传入“上一采样视线”，本项也不再有首点自动放行。</p>
     *
     * @param satellite 观测星 EME2000 位置（米）
     * @param velocity 观测星 EME2000 显式瞬时速度（米/秒）
     * @param target 目标 EME2000 位置（米）
     * @param targetVelocity 目标 EME2000 惯性速度（米/秒），来源见 BallisticLaunchSearch 速度矩阵
     * @param constraint 当前载荷的有效约束
     * @param absoluteJ2000Sec 绝对旧 J2000 秒
     */
    /**
     * 标准载荷判定旧入口（保留全局时区偏移读取）：既有 Java 调用走本重载，行为与
     * STK06 缺陷3 修复前逐位一致；Web 请求路径走带 utcOffsetSec 参数的重载。
     */
    static boolean isStandardTargetObservable(Vector3 satellite,
            com.runisys.orbit.spacevisibility.domain.geometry.Vector3 velocity, Vector3 target,
            com.runisys.orbit.spacevisibility.domain.geometry.Vector3 targetVelocity,
            PayloadConstraint constraint, double absoluteJ2000Sec) {
        return isStandardTargetObservable(satellite, velocity, target, targetVelocity, constraint,
                absoluteJ2000Sec, OrbitCalculator.utcOffsetSec);
    }

    /**
     * 请求局部时区偏移口径的标准载荷判定入口（STK06 缺陷3）：太阳方向与地影判定使用
     * 调用方显式传入的 utcOffsetSec，不再读取全局可变字段，并发请求之间无互扰；
     * 判定几何与旧口径完全一致，单线程数值逐位不变。
     */
    static boolean isStandardTargetObservable(Vector3 satellite,
            com.runisys.orbit.spacevisibility.domain.geometry.Vector3 velocity, Vector3 target,
            com.runisys.orbit.spacevisibility.domain.geometry.Vector3 targetVelocity,
            PayloadConstraint constraint, double absoluteJ2000Sec, double utcOffsetSec) {
        // 太阳方向只取一次，同时供太阳回避夹角与观测星地影判定使用（DE405 方向按 UTC 整秒缓存）。
        com.runisys.orbit.spacevisibility.domain.geometry.Vector3 sunDirection =
                toDomainVector(sunDirectionEci(absoluteJ2000Sec, utcOffsetSec));
        // A3/T35 球面三态：观测星处于本影（UMBRA）→ 豁免（sunAvoidanceApplies=false）；
        // 半影与光照（含 β≤γ 环食区的 SUNLIT 归类）→ 照常执行太阳回避。豁免主体与 T32 一致，
        // 仍按“非 UMBRA 即生效”比较，三态输出自动扩展，无需改接线。
        boolean sunAvoidanceApplies = SolarGeometry.illumination(toDomainVector(satellite), sunDirection)
                != IlluminationState.UMBRA;
        return PayloadConstraintMath.isVisible(toDomainVector(satellite), velocity, toDomainVector(target),
                targetVelocity, constraint, hasLineOfSightWgs84Ellipsoid(satellite, target, absoluteJ2000Sec),
                sunDirection, sunAvoidanceApplies);
    }

    static SensorVisibilityConfig normalizeSensorConfig(SensorVisibilityConfig sensorConfig,
            double fallbackSensorFovDeg) {
        SensorVisibilityConfig source = sensorConfig == null
                ? SensorVisibilityConfig.legacySimpleCone(fallbackSensorFovDeg)
                : sensorConfig;
        SensorVisibilityConfig normalized = new SensorVisibilityConfig();
        normalized.standardConstraint = source.standardConstraint;
        normalized.cameraRole = source.cameraRole;
        normalized.payloadType = source.payloadType == null ? PayloadType.GROUND_SURVEILLANCE : source.payloadType;
        normalized.maxDetectRangeM = isPositiveFinite(source.maxDetectRangeM) ? source.maxDetectRangeM : Double.NaN;
        normalized.sunExclusionAngleDeg = isNonNegativeFinite(source.sunExclusionAngleDeg)
                ? source.sunExclusionAngleDeg
                : DEFAULT_SUN_EXCLUSION_ANGLE_DEG;
        normalized.simpleConeHalfAngleDeg = isPositiveFinite(source.simpleConeHalfAngleDeg)
                ? source.simpleConeHalfAngleDeg
                : Double.NaN;
        return normalized;
    }

    /**
     * 返回弹道判定用太阳单位方向（原 Vector3，位于本口径 EME2000/J2000）。
     *
     * <p>T31（2026-12-25）起生产方向统一来自 {@link SolarGeometry#sunDirectionJ2000(Instant)}
     * 的 JPL DE405 星历：时间链以旧 UTC 日历零点 2000-01-01T12:00:00Z（非 Orekit J2000 TT）
     * 为起点，先扣除时区偏移再经 {@link LegacyJ2000Time#j2000ToInstant(double, double)} 转
     * UTC Instant；DE405 数据缺失时直接失败，不做解析式降级。原解析公式为当日分点口径，
     * 相对 EME2000 位置存在岁差级帧错位，已退役为
     * {@link #legacyAnalyticSunDirectionEci(double)} 对照实现。</p>
     *
     * <p>STK06 缺陷3：本单参重载保留给未显式传偏移的既有 Java 调用（读取全局
     * {@link OrbitCalculator#utcOffsetSec}，由调用方串行管理）；Web 请求路径一律走带
     * utcOffsetSec 参数的重载，不读全局可变状态。</p>
     */
    static Vector3 sunDirectionEci(double absoluteJ2000Sec) {
        return sunDirectionEci(absoluteJ2000Sec, OrbitCalculator.utcOffsetSec);
    }

    /**
     * 请求局部时区偏移口径的太阳方向（STK06 缺陷3）：偏移量由调用方显式传入，
     * 正常 UTC 流程为 0，计算链路与单参口径逐位一致。
     */
    static Vector3 sunDirectionEci(double absoluteJ2000Sec, double utcOffsetSec) {
        com.runisys.orbit.spacevisibility.domain.geometry.Vector3 direction =
                SolarGeometry.sunDirectionJ2000(
                        LegacyJ2000Time.j2000ToInstant(absoluteJ2000Sec, utcOffsetSec));
        return new Vector3(direction.getX(), direction.getY(), direction.getZ());
    }

    /**
     * 已退役的原解析太阳公式（低精度当日分点黄经式）。仅保留给对照测试与 SunCompareProbe
     * 量化 DE405 改造前后的角差与帧错位规模；生产判定禁止调用本方法。
     */
    static Vector3 legacyAnalyticSunDirectionEci(double absoluteJ2000Sec) {
        double jd = 2451545.0 + absoluteJ2000Sec / 86400.0;
        double n = jd - 2451545.0;
        double meanLon = Math.toRadians(normalizeDegrees(280.460 + 0.9856474 * n));
        double meanAnomaly = Math.toRadians(normalizeDegrees(357.528 + 0.9856003 * n));
        double eclipticLon = meanLon
                + Math.toRadians(1.915) * Math.sin(meanAnomaly)
                + Math.toRadians(0.020) * Math.sin(2.0 * meanAnomaly);
        double obliquity = Math.toRadians(23.439 - 0.0000004 * n);
        return new Vector3(
                Math.cos(eclipticLon),
                Math.cos(obliquity) * Math.sin(eclipticLon),
                Math.sin(obliquity) * Math.sin(eclipticLon));
    }

    static boolean isPositiveFinite(double value) {
        return value > 0.0 && !Double.isNaN(value) && !Double.isInfinite(value);
    }

    static boolean isNonNegativeFinite(double value) {
        return value >= 0.0 && !Double.isNaN(value) && !Double.isInfinite(value);
    }

    private static double normalizeDegrees(double degrees) {
        double value = degrees % 360.0;
        return value < 0.0 ? value + 360.0 : value;
    }

    /** 原单锥球体政策：同系位置单位米，投影端点直接可见、内部相切不可见，不能替换椭球。 */
    private static boolean hasLineOfSight(Vector3 satellite, Vector3 target) {
        return GeometryMath.ballisticSphereLineOfSight(satellite.x, satellite.y, satellite.z,
                target.x, target.y, target.z);
    }

    /**
     * 原弹道椭球适配：绝对旧 J2000 秒先经原岁差/章动/恒星时链转 ECEF，再进入共用求交。
     * 保留相切可见、无额外内部端点排除、1e-9 根容差，不能套用空间 TEME 的历史政策。
     */
    private static boolean hasLineOfSightWgs84Ellipsoid(Vector3 satelliteEci, Vector3 targetEci,
            double absoluteJ2000Sec) {
        Vector3 satellite = eciToEcefPos(satelliteEci, absoluteJ2000Sec);
        Vector3 target = eciToEcefPos(targetEci, absoluteJ2000Sec);
        return GeometryMath.ballisticEllipsoidLineOfSight(satellite.x, satellite.y, satellite.z,
                target.x, target.y, target.z);
    }
    private static double angleBetween(Vector3 a, Vector3 b) {
        double denom = a.norm() * b.norm();
        if (denom == 0.0) {
            return Math.PI;
        }
        return GeometryMath.angleRad(a.dot(b), denom);
    }
}
