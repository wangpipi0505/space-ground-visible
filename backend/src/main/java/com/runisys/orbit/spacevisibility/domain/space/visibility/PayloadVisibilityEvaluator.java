package com.runisys.orbit.spacevisibility.domain.space.visibility;

import com.runisys.orbit.spacevisibility.domain.geometry.Vector3;
import com.runisys.orbit.spacevisibility.domain.payload.PayloadConstraint;
import com.runisys.orbit.spacevisibility.domain.payload.PayloadConstraintMath;
import com.runisys.orbit.spacevisibility.domain.space.geometry.GroundStationGeometry;
import com.runisys.orbit.spacevisibility.domain.space.illumination.IlluminationState;
import com.runisys.orbit.spacevisibility.domain.space.illumination.SolarGeometry;
import java.time.Instant;

import static com.runisys.orbit.spacevisibility.domain.payload.PayloadConstraintMath.*;

/**
 * 空间载荷几何/光照联合采样器；复用距离、LVLH角及矢量法视线角速度数学，保留DE405太阳。
 * 观察星本影按原规则豁免太阳回避；该上下文不同于弹道解析太阳。
 * 改动方案 A1/T33：视线角速度改矢量法 ω=|r×v|/|r|²，不再使用相邻采样视线差分，
 * 也不再有“首点无上一采样自动放行”分支——每个采样时刻都可独立判定；
 * 目标速度缺失或非有限时样本判不可见并在 {@link VisibilitySample#getRejectionReason()} 标注原因。
 */
public final class PayloadVisibilityEvaluator {

    private PayloadVisibilityEvaluator() {
    }

    /**
     * 按载荷约束判断观测星是否可以稳定观测目标。统一检查地球遮挡、探测距离区间、太阳回避半角和目标阳照；
     * 太阳规避仅在观测星能直接看到太阳（阳照或半影）时生效，本影内太阳已被地球遮挡；
     * 随后仅为历史锥角格式补充天底全锥角；标准对地与对空载荷均继续经过
     * LVLH 方位/俯仰窗口和矢量法视线角速度约束。
     *
     * @param observer 观测星在 ECI（TEME）坐标系的位置
     * @param observerVelocity 观测星在 ECI（TEME）坐标系的显式瞬时速度（外推器速度，非差分）
     * @param target 目标在 ECI（TEME）坐标系的位置
     * @param targetVelocity 目标在 ECI（TEME）坐标系的显式瞬时速度，来源遵守 A1 速度矩阵
     * @param constraint 当前载荷的有效约束
     * @param instant 当前计算时刻
     * @return 当前时刻是否满足全部可见条件
     */
    public static boolean isVisible(Vector3 observer,
                                    Vector3 observerVelocity,
                                    Vector3 target,
                                    Vector3 targetVelocity,
                                    PayloadConstraint constraint,
                                    Instant instant) {
        return evaluate(observer, observerVelocity, target, targetVelocity, constraint, instant)
                .isGeometryVisible();
    }

    /**
     * 在同一个采样时刻计算既有几何/载荷可见性与双方光照状态。
     * 太阳方向只计算一次，供太阳规避角和两颗卫星的光照判断共同使用。
     *
     * @param observer 观测星在 ECI（TEME）坐标系的位置
     * @param observerVelocity 观测星在 ECI（TEME）坐标系的显式瞬时速度
     * @param target 目标在 ECI（TEME）坐标系的位置
     * @param targetVelocity 目标在 ECI（TEME）坐标系的显式瞬时速度
     * @param constraint 当前对空或对地载荷的长期约束
     * @param instant 当前计算时刻
     * @return 包含几何判定、矢量法视线角速度和双方精确光照状态的采样快照
     */
    public static VisibilitySample evaluate(Vector3 observer,
                                            Vector3 observerVelocity,
                                            Vector3 target,
                                            Vector3 targetVelocity,
                                            PayloadConstraint constraint,
                                            Instant instant) {
        return evaluate(observer, observerVelocity, target, targetVelocity, constraint, instant,
                SolarGeometry.DEFAULT_SUN_ANGULAR_RADIUS_DEG);
    }

    /**
     * 在同一个采样时刻计算几何/载荷可见性与双方光照状态。太阳视半径形参为历史兼容形参：
     * A3/T35 起双方光照一律按 {@code SolarGeometry} 球面三态模型判定（γ=16′ 内部常量，
     * 半影真实产生，豁免只认 UMBRA），传入值不参与判定。
     * 相对速度 = 目标惯性速度 − 观测星惯性速度（A1 唯一相对口径），位置/速度必须同系同刻。
     */
    public static VisibilitySample evaluate(Vector3 observer,
                                            Vector3 observerVelocity,
                                            Vector3 target,
                                            Vector3 targetVelocity,
                                            PayloadConstraint constraint,
                                            Instant instant,
                                            double sunAngularRadiusDeg) {
        Vector3 sunDirection = SolarGeometry.sunDirectionEci(instant);
        IlluminationState observerIllumination = SolarGeometry.illumination(observer, sunDirection, sunAngularRadiusDeg);
        IlluminationState targetIllumination = SolarGeometry.illumination(target, sunDirection, sunAngularRadiusDeg);
        Vector3 lineOfSight = target.subtract(observer);
        double rangeM = lineOfSight.norm();
        // 矢量法角速度：速度缺失/非有限时不可判定，样本按不可见处理并标注原因；
        // |r|=0 由距离闸门拒绝，此处不给速率赋非有限值，避免统计或序列化出现 NaN/Infinity。
        boolean velocityUsable = hasFiniteVelocity(targetVelocity) && hasFiniteVelocity(observerVelocity)
                && rangeM > 0.0;
        double lineOfSightRateDegPerSec = velocityUsable
                ? lineOfSightAngularRateDegPerSec(lineOfSight,
                        relativeVelocity(targetVelocity, observerVelocity))
                : 0.0;
        // LVLH 方位/俯仰无条件计算：姿态窗口判定与“距离/方位/俯仰/角速度”统计共用同一套数值，
        // 保证输出统计与判定条件永远出自同一参考系。观测星速度缺失/非有限时无法构造参考系，
        // 退化为 null（姿态窗口按未可判定处理），样本随后在速率判定处显式拒绝并标注原因。
        LvlhAngles angles = lvlhAngles(observer, velocityUsable ? observerVelocity : Vector3.ZERO, lineOfSight);
        Double azimuthDeg = angles == null ? null : angles.azimuthDeg;
        Double elevationDeg = angles == null ? null : angles.elevationDeg;
        if (rangeM == 0.0 || !GroundStationGeometry.hasLineOfSight(observer, target)) {
            return new VisibilitySample(false, observerIllumination, targetIllumination,
                    lineOfSightRateDegPerSec, rangeM == 0.0 ? null : rangeM, azimuthDeg, elevationDeg, null);
        }
        if (!insideRange(rangeM, constraint)) {
            return new VisibilitySample(false, observerIllumination, targetIllumination,
                    lineOfSightRateDegPerSec, rangeM, azimuthDeg, elevationDeg, null);
        }
        // 太阳规避保护的是传感器免受直射太阳影响，而不是把太阳方向作为永久几何禁区。
        // 当观测星处于本影时，地球已完全遮住太阳盘，视线即使接近地心—太阳方向也不存在
        // 直射风险。若继续用夹角拒绝，会把 WinTool 文档窗口 4 中 A 星整段本影观测错误截断。
        // A3/T35 球面三态落地：半影（部分太阳直射）与 β≤γ 环食区（归类 SUNLIT 的伪本影区，
        // 太阳环仍直射）均按保守原则继续执行规避；只有 UMBRA 才能豁免。
        if (!outsideSunAvoidance(lineOfSight, sunDirection, constraint,
                observerIllumination != IlluminationState.UMBRA)) {
            return new VisibilitySample(false, observerIllumination, targetIllumination,
                    lineOfSightRateDegPerSec, rangeM, azimuthDeg, elevationDeg, null);
        }
        // 历史数据没有统一姿态字段，只能沿用旧锥角规则；不能以载荷类型作为分支，
        // 否则新保存的对地参数会被静默忽略。
        if (constraint.isLegacyGroundCone()) {
            return new VisibilitySample(observer.scale(-1.0).angleDeg(lineOfSight)
                    <= constraint.getSensorFullConeAngleDeg() / 2.0, observerIllumination, targetIllumination,
                    lineOfSightRateDegPerSec, rangeM, azimuthDeg, elevationDeg, null);
        }
        if (!insideAttitudeWindow(angles, constraint)) {
            return new VisibilitySample(false, observerIllumination, targetIllumination,
                    lineOfSightRateDegPerSec, rangeM, azimuthDeg, elevationDeg, null);
        }
        // 视线角速度矢量判定：速度不可用时显式拒绝并标注原因，不做除零放行或首点自动放行。
        if (!velocityUsable) {
            return new VisibilitySample(false, observerIllumination, targetIllumination,
                    lineOfSightRateDegPerSec, rangeM, azimuthDeg, elevationDeg,
                    "目标速度或观测星速度缺失或含非有限分量，矢量法视线角速度不可判定");
        }
        boolean visible = insideRate(lineOfSightRateDegPerSec, constraint);
        return new VisibilitySample(visible, observerIllumination, targetIllumination,
                lineOfSightRateDegPerSec, rangeM, azimuthDeg, elevationDeg, null);
    }

}
