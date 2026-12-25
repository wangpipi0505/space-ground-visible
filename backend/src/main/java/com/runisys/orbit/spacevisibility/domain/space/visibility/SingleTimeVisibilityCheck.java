package com.runisys.orbit.spacevisibility.domain.space.visibility;

import com.runisys.orbit.spacevisibility.domain.geometry.Vector3;
import com.runisys.orbit.spacevisibility.domain.payload.PayloadConstraint;
import com.runisys.orbit.spacevisibility.domain.payload.PayloadConstraintMath;
import com.runisys.orbit.spacevisibility.domain.space.geometry.GroundStationGeometry;
import com.runisys.orbit.spacevisibility.domain.space.illumination.IlluminationState;
import com.runisys.orbit.spacevisibility.domain.space.illumination.SolarGeometry;
import java.time.Instant;

import static com.runisys.orbit.spacevisibility.domain.payload.PayloadConstraintMath.hasFiniteVelocity;
import static com.runisys.orbit.spacevisibility.domain.payload.PayloadConstraintMath.insideAttitudeWindow;
import static com.runisys.orbit.spacevisibility.domain.payload.PayloadConstraintMath.insideRange;
import static com.runisys.orbit.spacevisibility.domain.payload.PayloadConstraintMath.insideRate;
import static com.runisys.orbit.spacevisibility.domain.payload.PayloadConstraintMath.lineOfSightAngularRateDegPerSec;
import static com.runisys.orbit.spacevisibility.domain.payload.PayloadConstraintMath.lvlhAngles;
import static com.runisys.orbit.spacevisibility.domain.payload.PayloadConstraintMath.outsideSunAvoidance;
import static com.runisys.orbit.spacevisibility.domain.payload.PayloadConstraintMath.relativeVelocity;

/**
 * 2.5 单时刻可见性验证的命名判定器（改动方案 B1/T36 新增）。
 *
 * <p>与窗口扫描的采样器 {@link PayloadVisibilityEvaluator} 同源同序：两者都调用
 * {@link PayloadConstraintMath} 的同一组纯数学主体，按"地球遮挡 → 距离闭区间 → 太阳回避 →
 * LVLH 姿态窗口 → 矢量 ω"的既有链路逐步判定；区别仅在于本类把每个拒绝步骤归因到
 * {@link VisibilityCondition} 冻结条件名，并返回该时刻的全量几何量（d、α、λ、E、θ、ω），
 * 供 2.5 接口逐行输出。单时刻直查不扫描：调用方传入同一时刻、同一惯性系（TEME）的
 * 双方位置与显式瞬时速度即可，不依赖任何采样步长或相邻时刻。</p>
 *
 * <p>帧与速度口径与 A1/T33 速度矩阵一致：位置为 TEME（米），速度为显式瞬时速度（米/秒）；
 * 相对速度 = 目标惯性速度 − 观测星惯性速度。速度缺失或非有限不除零放行——样本按
 * {@link VisibilityCondition#RATE_LIMIT} 拒绝（与 {@code PayloadVisibilityEvaluator} 的
 * "速度无效判不可见并标注原因"完全同义，只是条件名口径）。</p>
 *
 * <p>历史锥角兼容分支不进入本判定器：2.5 接口的载荷一律经标准载荷入口
 * （{@code StandardPayloads.create}）构造，不会产生 {@code isLegacyGroundCone()} 约束；
 * 遗留锥角数据仍由既有窗口链路按原规则处理。</p>
 */
public final class SingleTimeVisibilityCheck {

    private SingleTimeVisibilityCheck() {
    }

    /**
     * 对一个（观测星 × 载荷 × 目标）组合执行单时刻判定。
     *
     * @param observerTeme 观测星 TEME 位置（米），来自空间外推器
     * @param observerVelocityTeme 观测星 TEME 显式瞬时速度（米/秒）
     * @param targetTeme 目标 TEME 位置（米），空间目标与观测星同源，导弹/地面目标经帧变换归一
     * @param targetVelocityTeme 目标 TEME 显式瞬时速度（米/秒），来源遵守 A1 速度矩阵
     * @param constraint 当前载荷的有效约束
     * @param instant 仿真时刻（与全部位置/速度同一 UTC 时刻）
     * @return 含几何量、判定与首个未满足条件名的结果；条件名仅在不可见时非空
     */
    public static Result evaluate(Vector3 observerTeme,
                                  Vector3 observerVelocityTeme,
                                  Vector3 targetTeme,
                                  Vector3 targetVelocityTeme,
                                  PayloadConstraint constraint,
                                  Instant instant) {
        // 退化保护：任一位置为零向量时太阳光照球面模型与视线归一化都无定义（T35 起光照入口
        // 显式拒绝零位置）。此时不存在有效观测几何，按地球遮挡拒绝并省略全部视线几何量，
        // 与窗口链路"视线无效样本不进入后续统计"的处理一致。
        if (observerTeme == null || targetTeme == null
                || observerTeme.norm() == 0.0 || targetTeme.norm() == 0.0) {
            return Result.invisible(VisibilityCondition.EARTH_BLOCK, 0.0, null, null, null, null, 0.0);
        }
        // 太阳方向只取一次：供太阳回避夹角 θ 与观测星本影豁免判定共同使用（DE405/TEME）。
        Vector3 sunDirection = SolarGeometry.sunDirectionTeme(instant);
        IlluminationState observerIllumination = SolarGeometry.illumination(observerTeme, sunDirection);
        Vector3 lineOfSight = targetTeme.subtract(observerTeme);
        double rangeM = lineOfSight.norm();
        boolean velocityUsable = hasFiniteVelocity(targetVelocityTeme) && hasFiniteVelocity(observerVelocityTeme)
                && rangeM > 0.0;
        // 矢量法角速度与 LVLH 角无条件先算（与 PayloadVisibilityEvaluator 相同）：
        // 判定条件与输出几何量永远出自同一参考系，不可判定时 ω 记 0、姿态角记 null。
        double rateDegPerSec = velocityUsable
                ? lineOfSightAngularRateDegPerSec(lineOfSight, relativeVelocity(targetVelocityTeme, observerVelocityTeme))
                : 0.0;
        PayloadConstraintMath.LvlhAngles angles = lvlhAngles(observerTeme,
                velocityUsable ? observerVelocityTeme : Vector3.ZERO, lineOfSight);
        Double azimuthDeg = angles == null ? null : angles.azimuthDeg;
        Double elevationDeg = angles == null ? null : angles.elevationDeg;
        Double alphaDeg = elevationDeg == null ? null : elevationDeg + 90.0;
        Double sunAvoidanceAngleDeg = rangeM > 0.0 ? lineOfSight.angleDeg(sunDirection) : null;
        Result partial = new Result(rangeM, alphaDeg, azimuthDeg, elevationDeg, sunAvoidanceAngleDeg, rateDegPerSec);

        // 条件①地球遮挡（A7 闸门）：视线长度为零视为无效视线，同样归因地球遮挡。
        if (rangeM == 0.0 || !GroundStationGeometry.hasLineOfSight(observerTeme, targetTeme)) {
            return partial.invisible(VisibilityCondition.EARTH_BLOCK);
        }
        // 条件②探测距离闭区间 [J2, J1]（最大 0 表示不限，闭边界）。
        if (!insideRange(rangeM, constraint)) {
            return partial.invisible(VisibilityCondition.DISTANCE);
        }
        // 条件③太阳回避（A3/A4/A6）：θ＞半角 G 严格放行；观测星本影豁免（T32），
        // 半影与环食区 SUNLIT 保守照常执行（T35 球面三态）。
        if (!outsideSunAvoidance(lineOfSight, sunDirection, constraint,
                observerIllumination != IlluminationState.UMBRA)) {
            return partial.invisible(VisibilityCondition.SUN_AVOIDANCE);
        }
        // 条件④LVLH 姿态窗口（A5/A6）：俯仰闭区间在前、方位左开右闭在后，
        // 与 insideAttitudeWindow 内部判定顺序一致，因此两者同时越界时归因俯仰；
        // 速度退化导致参考系不可构造（angles == null）时按已配置窗口拒绝，
        // 已配置哪项就归因哪项（俯仰优先，保持与窗口链路同一顺序）。
        if (!insideAttitudeWindow(angles, constraint)) {
            return partial.invisible(resolveAttitudeCondition(angles, constraint));
        }
        // 条件⑤矢量法视线角速度（A1/A6）：ω＜上限 L 严格放行；速度缺失或非有限时
        // 矢量法不可判定，与窗口链路一样显式拒绝，统一归因 RATE_LIMIT。
        if (!velocityUsable || !insideRate(rateDegPerSec, constraint)) {
            return partial.invisible(VisibilityCondition.RATE_LIMIT);
        }
        return partial.visible();
    }

    /**
     * 姿态窗口失败时的条件名归属：俯仰窗口先判（闭区间），方位窗口后判（左开右闭）。
     * 参考系不可构造（angles == null）时两个窗口判定都无法通过，按配置顺序归因：
     * 配置了俯仰窗口归因俯仰，否则归因方位（此时方位窗口必然已配置）。
     */
    private static VisibilityCondition resolveAttitudeCondition(PayloadConstraintMath.LvlhAngles angles,
                                                                PayloadConstraint constraint) {
        if (constraint.getElevationMinDeg() != null
                && (angles == null || angles.elevationDeg < constraint.getElevationMinDeg()
                || angles.elevationDeg > constraint.getElevationMaxDeg())) {
            return VisibilityCondition.ELEVATION_WINDOW;
        }
        return VisibilityCondition.AZIMUTH_WINDOW;
    }

    /** 单时刻判定结果：全量几何量、判定与首个未满足条件名（不可见时才非空）。 */
    public static final class Result {
        private final boolean visible;
        private final VisibilityCondition firstFailedCondition;
        private final double distanceM;
        private final Double alphaDeg;
        private final Double azimuthDeg;
        private final Double elevationDeg;
        private final Double sunAvoidanceAngleDeg;
        private final double lineOfSightRateDegPerSec;

        private Result(double distanceM, Double alphaDeg, Double azimuthDeg, Double elevationDeg,
                       Double sunAvoidanceAngleDeg, double lineOfSightRateDegPerSec) {
            this.distanceM = distanceM;
            this.alphaDeg = alphaDeg;
            this.azimuthDeg = azimuthDeg;
            this.elevationDeg = elevationDeg;
            this.sunAvoidanceAngleDeg = sunAvoidanceAngleDeg;
            this.lineOfSightRateDegPerSec = lineOfSightRateDegPerSec;
            this.visible = false;
            this.firstFailedCondition = null;
        }

        private Result(Result geometry, boolean visible, VisibilityCondition condition) {
            this.distanceM = geometry.distanceM;
            this.alphaDeg = geometry.alphaDeg;
            this.azimuthDeg = geometry.azimuthDeg;
            this.elevationDeg = geometry.elevationDeg;
            this.sunAvoidanceAngleDeg = geometry.sunAvoidanceAngleDeg;
            this.lineOfSightRateDegPerSec = geometry.lineOfSightRateDegPerSec;
            this.visible = visible;
            this.firstFailedCondition = condition;
        }

        /** 判定中间体：仅携带几何量，待判定完成后补充结论。 */
        private static Result create(double distanceM, Double alphaDeg, Double azimuthDeg, Double elevationDeg,
                                     Double sunAvoidanceAngleDeg, double lineOfSightRateDegPerSec) {
            return new Result(distanceM, alphaDeg, azimuthDeg, elevationDeg, sunAvoidanceAngleDeg,
                    lineOfSightRateDegPerSec);
        }

        private Result invisible(VisibilityCondition condition) {
            return new Result(this, false, condition);
        }

        private Result visible() {
            return new Result(this, true, null);
        }

        private static Result invisible(VisibilityCondition condition, double distanceM, Double alphaDeg,
                                        Double azimuthDeg, Double elevationDeg, Double sunAvoidanceAngleDeg,
                                        double lineOfSightRateDegPerSec) {
            return create(distanceM, alphaDeg, azimuthDeg, elevationDeg, sunAvoidanceAngleDeg,
                    lineOfSightRateDegPerSec).invisible(condition);
        }

        /** @return 全部条件是否满足。 */
        public boolean isVisible() {
            return visible;
        }

        /** @return 首个未满足条件名；可见时为 null。 */
        public VisibilityCondition getFirstFailedCondition() {
            return firstFailedCondition;
        }

        /** @return 视线距离（米）；观测星与目标重合时为 0。 */
        public double getDistanceM() {
            return distanceM;
        }

        /** @return 天底离轴角 α = 90°+俯仰角 E（度）；姿态参考系不可构造时为 null。 */
        public Double getAlphaDeg() {
            return alphaDeg;
        }

        /** @return LVLH 方位角 λ（度，0° 沿飞行速度，[0,360)）；参考系不可构造时为 null。 */
        public Double getAzimuthDeg() {
            return azimuthDeg;
        }

        /** @return LVLH 俯仰角 E（度，0° 当地水平面，正值背向地球，[-90,90]）；参考系不可构造时为 null。 */
        public Double getElevationDeg() {
            return elevationDeg;
        }

        /** @return 视线与太阳方向夹角 θ（度）；视线无效时为 null。 */
        public Double getSunAvoidanceAngleDeg() {
            return sunAvoidanceAngleDeg;
        }

        /** @return 矢量法视线角速度 ω（度/秒，非负）；速度不可判定时为 0。 */
        public double getLineOfSightRateDegPerSec() {
            return lineOfSightRateDegPerSec;
        }
    }
}
