package com.runisys.orbit.spacevisibility.domain.payload;

import com.runisys.orbit.spacevisibility.domain.geometry.Vector3;

/**
 * 标准载荷共用纯数学主体。位置、速度、太阳、LOS必须由调用方保证同一时刻同参考系。
 * 不选择太阳历表、光照或地球模型；各业务显式提供遮挡结果和太阳回避是否生效。
 */
public final class PayloadConstraintMath {
    private PayloadConstraintMath() { }

    /** 距离米，闭边界；最大0表示不限，零距离由调用方在几何入口拒绝。 */
    public static boolean insideRange(double rangeM, PayloadConstraint constraint) {
        return !(rangeM < constraint.getMinDetectRangeM()
                || (constraint.getMaxDetectRangeM() > 0.0 && rangeM > constraint.getMaxDetectRangeM()));
    }

    /**
     * 已退役的相邻采样视线差分角速度（度/秒），仅供收敛对照测试使用。
     *
     * <p>改动方案 A1/T33 起生产判定改用 {@link #lineOfSightAngularRateDegPerSec} 矢量法，
     * 本差分实现不再进入任何生产判定链：旧口径以“当前时刻视线相对上一采样视线的夹角除以
     * 实际采样间隔”估计角速度，首点没有上一采样时返回 0（自动放行语义）。保留本方法是为了
     * 收敛性验收（V2：同一场景多步长下差分结果随 Δt 缩小趋近矢量法）与历史口径归因复现，
     * 生产代码调用本方法属于实现错误。</p>
     *
     * @param lineOfSight 当前采样时刻视线向量（目标位置减观测星位置）
     * @param previous 上一采样时刻视线向量；null 表示首点（返回 0）
     * @param elapsedSec 与上一采样的实际间隔秒数；非正视为无效间隔（返回 0）
     * @return 差分视线角速度（度/秒），无效输入返回 0
     */
    public static double lineOfSightRate(Vector3 lineOfSight, Vector3 previous, double elapsedSec) {
        return previous == null || elapsedSec <= 0.0 ? 0.0 : lineOfSight.angleDeg(previous) / elapsedSec;
    }

    /**
     * 矢量法视线角速度（度/秒）：ω = |r × v| / |r|²，r 为目标相对观测星的位置、v 为目标相对
     * 观测星的速度（同一惯性系、同一时刻），模长非负，rad/s 换算度/秒参与判定与统计。
     *
     * <p>改动方案 A1/T33：与差分法不同，矢量法每个采样时刻都可独立判定，不依赖“上一采样”，
     * 因此首点自动放行语义随之消失。|r| = 0 已由调用方距离闸门在进入本式之前拒绝；
     * 调用方还必须先保证两个输入向量全部分量有限（见 {@link #hasFiniteVelocity}），
     * 速度缺失或非有限的样本按“不可见并标注原因”处理，而不是除零放行。</p>
     *
     * @param relativePosition 目标相对观测星的位置（米），与 relativeVelocity 同惯性系
     * @param relativeVelocity 目标相对观测星的速度（米/秒），与 relativePosition 同惯性系
     * @return 视线角速度（度/秒），恒非负
     */
    public static double lineOfSightAngularRateDegPerSec(Vector3 relativePosition, Vector3 relativeVelocity) {
        double rangeSq = relativePosition.dot(relativePosition);
        double rateRadPerSec = relativePosition.cross(relativeVelocity).norm() / rangeSq;
        return Math.toDegrees(rateRadPerSec);
    }

    /**
     * 相对速度 = 目标惯性速度 − 观测星惯性速度（改动方案 A1 速度矩阵的唯一相对口径）。
     * 两个输入必须已经统一到同一惯性系（空间口径 TEME、弹道口径原 J2000/EME2000）。
     *
     * @param targetVelocity 目标惯性速度（米/秒）
     * @param observerVelocity 观测星惯性速度（米/秒）
     * @return 目标相对观测星的惯性速度（米/秒）
     */
    public static Vector3 relativeVelocity(Vector3 targetVelocity, Vector3 observerVelocity) {
        return targetVelocity.subtract(observerVelocity);
    }

    /** 速度向量必须非空且全部分量有限；缺失或非有限时调用方将该样本判不可见并标注原因。 */
    public static boolean hasFiniteVelocity(Vector3 velocity) {
        return velocity != null && Double.isFinite(velocity.getX())
                && Double.isFinite(velocity.getY()) && Double.isFinite(velocity.getZ());
    }

    /**
     * 视线角速度阈值判定：实际角速度不超过配置上限即放行（闭边界，A6 严格性另行处理）。
     * 矢量法下每个采样时刻都可判定，不再有“首点/无效间隔自动放行”分支；
     * SPACE 的 0/−1“不限”哨兵已在输入归一层（{@code StandardPayloads.normalizeAngleRate}）
     * 转为 Double.MAX_VALUE（有限 +∞），GROUND 的 0 是真零上限，均不依赖本方法特判。
     */
    public static boolean insideRate(double rateDegPerSec, PayloadConstraint constraint) {
        return rateDegPerSec <= constraint.getAngleRateDegPerSec();
    }

    /** 太阳角等于半角允许；0关闭。sunAvoidanceApplies 由调用方按观测星本影状态传入（空间与弹道口径自 T32 起一致：本影豁免、非本影执行）。 */
    public static boolean outsideSunAvoidance(Vector3 los, Vector3 sunDirection,
            PayloadConstraint constraint, boolean sunAvoidanceApplies) {
        return !(constraint.getSunAvoidHalfAngleDeg() > 0.0 && sunAvoidanceApplies
                && los.angleDeg(sunDirection) < constraint.getSunAvoidHalfAngleDeg());
    }

    /**
     * 在调用方原几何/太阳上下文内判定标准载荷；无圆锥映射或启动角速度判定。
     * 弹道只用此入口，不调用空间完整evaluate；太阳回避是否生效由调用方按观测星本影状态
     * 算好后经 sunAvoidanceApplies 传入（本类不选光照模型）。
     *
     * <p>改动方案 A1/T33 起视线角速度按矢量法判定：相对速度 = 目标惯性速度 − 观测星惯性速度，
     * ω = |r × v| / |r|²。四个位置/速度向量必须同处同一惯性系（调用方保证）。
     * 目标速度或观测星速度缺失（null）或含非有限分量时，本样本直接判不可见——由调用方
     * （空间 VisibilitySample、弹道结果来源标注）负责呈现“速度无效”原因，本类只负责拒绝，
     * 不做除零放行；|r| = 0 由既有距离闸门拒绝，不进入速率判定。</p>
     *
     * @param observer 观测星惯性位置（米）
     * @param observerVelocity 观测星惯性速度（米/秒），显式瞬时速度（外推器/解析速度，非差分）
     * @param target 目标惯性位置（米）
     * @param targetVelocity 目标惯性速度（米/秒），来源遵守改动方案 A1 速度矩阵：
     *                       空间目标=外推器速度；TLE=SGP4 瞬时 PV；导弹=轨迹速度列或点差分；
     *                       地面目标=ω_earth×r_ecef 转惯性系
     * @param constraint 当前载荷的有效约束
     * @param hasLineOfSight 调用方按各自口径算好的地球遮挡判定
     * @param sunDirection 与位置同惯性系的太阳单位方向
     * @param sunAvoidanceApplies 太阳回避是否生效（观测星本影时为 false，A2 豁免）
     * @return 当前时刻是否满足全部可见条件
     */
    public static boolean isVisible(Vector3 observer, Vector3 observerVelocity, Vector3 target,
            Vector3 targetVelocity, PayloadConstraint constraint,
            boolean hasLineOfSight, Vector3 sunDirection, boolean sunAvoidanceApplies) {
        Vector3 los = target.subtract(observer);
        double range = los.norm();
        if (range == 0.0 || !hasLineOfSight || !insideRange(range, constraint)) return false;
        // 速度缺失/非有限先于速率判定拒绝：矢量法没有“首点放行”兜底，无效速度必须显式不可见。
        if (!hasFiniteVelocity(targetVelocity) || !hasFiniteVelocity(observerVelocity)) return false;
        return outsideSunAvoidance(los, sunDirection, constraint, sunAvoidanceApplies)
                && insideAttitudeWindow(lvlhAngles(observer, observerVelocity, los), constraint)
                && insideRate(lineOfSightAngularRateDegPerSec(los,
                        relativeVelocity(targetVelocity, observerVelocity)), constraint);
    }

    /**
     * 判断目标视线是否落入对空载荷的 LVLH 方位/俯仰窗口。
     * 参考系：R 为径向单位向量，T 为速度在垂直 R 平面上的投影单位向量，N = R × T；
     * 俯仰角为视线与当地水平面夹角（正值背向地球），方位角 0 度为沿速度方向。
     * 姿态窗口未配置（方位、俯仰均为 null）时视为不限制。
     */
    public static boolean insideAttitudeWindow(LvlhAngles angles, PayloadConstraint constraint) {
        if (angles == null) {
            // 速度退化（沿径向飞行）时无法构造 LVLH 参考系；此时若配置了姿态窗口只能判不可见。
            return constraint.getAzimuthMinDeg() == null && constraint.getElevationMinDeg() == null;
        }
        if (constraint.getElevationMinDeg() != null) {
            if (angles.elevationDeg < constraint.getElevationMinDeg()
                    || angles.elevationDeg > constraint.getElevationMaxDeg()) {
                return false;
            }
        }
        if (constraint.getAzimuthMinDeg() != null) {
            if (angles.azimuthDeg < constraint.getAzimuthMinDeg()
                    || angles.azimuthDeg > constraint.getAzimuthMaxDeg()) {
                return false;
            }
        }
        return true;
    }

    /**
     * 计算视线在观测星 LVLH 坐标系下的方位/俯仰角。
     * R 为径向单位向量，T 为速度在垂直 R 平面上的投影单位向量，N = R × T；
     * 俯仰 = asin(视线单位向量·R)，范围 [-90,90]；方位 = atan2(视线·N, 视线·T)，
     * 归一化到 [0,360)。观测星速度与径向平行（退化构型）时返回 null。
     */
    public static LvlhAngles lvlhAngles(Vector3 observer, Vector3 observerVelocity, Vector3 lineOfSight) {
        Vector3 radial = observer.normalize();
        Vector3 alongTrackFlat = observerVelocity.subtract(radial.scale(observerVelocity.dot(radial)));
        if (alongTrackFlat.norm() == 0.0) {
            return null;
        }
        Vector3 alongTrack = alongTrackFlat.normalize();
        Vector3 normal = radial.cross(alongTrack);
        Vector3 losUnit = lineOfSight.normalize();
        double elevationDeg = Math.toDegrees(Math.asin(Math.max(-1.0, Math.min(1.0, losUnit.dot(radial)))));
        double azimuthDeg = Math.toDegrees(Math.atan2(losUnit.dot(normal), losUnit.dot(alongTrack)));
        if (azimuthDeg < 0.0) {
            azimuthDeg += 360.0;
        }
        return new LvlhAngles(azimuthDeg, elevationDeg);
    }

    /** 一个采样时刻的 LVLH 方位/俯仰角（度）。 */
    public static final class LvlhAngles {
        public final double azimuthDeg;
        public final double elevationDeg;

        private LvlhAngles(double azimuthDeg, double elevationDeg) {
            this.azimuthDeg = azimuthDeg;
            this.elevationDeg = elevationDeg;
        }
    }
}
