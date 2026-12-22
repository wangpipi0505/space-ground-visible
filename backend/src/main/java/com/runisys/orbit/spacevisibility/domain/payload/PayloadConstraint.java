package com.runisys.orbit.spacevisibility.domain.payload;

/**
 * 表示一颗我方卫星载荷的长期观测约束。
 *
 * <p>新保存的对地、对空载荷都使用距离区间、跟踪角速度、太阳回避及
 * 天底轴视场锥半角或 LVLH 方位/俯仰窗口之一：由 {@link PayloadPointingMode}
 * 明确选择方向约束，两种判据不再同时叠加。仅为兼容历史数据库中只有
 * “天底全锥角”的对地配置，才保留 {@link #legacyGroundCone(double, double, double)}
 * 这一显式旧格式；历史分支的天底锥角语义由 {@code sensorFullConeAngleDeg} 承载，
 * 与新格式的视场半角互不混用。</p>
 */
public final class PayloadConstraint {

    private final PayloadType payloadType;
    /** 仅历史简化对地载荷为 {@code true}；新格式对地载荷必须参与统一姿态判定。 */
    private final boolean legacyGroundCone;
    private final double sensorFullConeAngleDeg;
    private final double minDetectRangeM;
    private final double maxDetectRangeM;
    private final Double azimuthMinDeg;
    private final Double azimuthMaxDeg;
    private final Double elevationMinDeg;
    private final Double elevationMaxDeg;
    private final double angleRateDegPerSec;
    private final Double startupAngleRateDegPerSec;
    private final double sunAvoidHalfAngleDeg;
    /** {@link PayloadPointingMode#FOV_CONE} 的视场锥半角（度）；姿态范围模式为 null。 */
    private final Double fovHalfAngleDeg;
    /** 标准载荷的指向约束模式；旧对地锥角兼容约束为 null。 */
    private final PayloadPointingMode pointingMode;

    private PayloadConstraint(PayloadType payloadType,
                              boolean legacyGroundCone,
                              double sensorFullConeAngleDeg,
                              double minDetectRangeM,
                              double maxDetectRangeM,
                              Double azimuthMinDeg,
                              Double azimuthMaxDeg,
                              Double elevationMinDeg,
                              Double elevationMaxDeg,
                              double angleRateDegPerSec,
                              Double startupAngleRateDegPerSec,
                              double sunAvoidHalfAngleDeg,
                              Double fovHalfAngleDeg,
                              PayloadPointingMode pointingMode) {
        if (sensorFullConeAngleDeg < 0.0 || sensorFullConeAngleDeg > 180.0
                || minDetectRangeM < 0.0 || maxDetectRangeM < 0.0
                || (maxDetectRangeM > 0.0 && maxDetectRangeM <= minDetectRangeM)
                || angleRateDegPerSec < 0.0
                || (startupAngleRateDegPerSec != null && startupAngleRateDegPerSec < 0.0)
                || sunAvoidHalfAngleDeg < 0.0 || sunAvoidHalfAngleDeg > 180.0) {
            throw new IllegalArgumentException("载荷参数无效");
        }
        if (!legacyGroundCone && pointingMode == null) {
            throw new IllegalArgumentException("载荷缺少指向约束模式");
        }
        if (pointingMode == PayloadPointingMode.FOV_CONE) {
            if (fovHalfAngleDeg == null || !Double.isFinite(fovHalfAngleDeg)
                    || fovHalfAngleDeg <= 0.0 || fovHalfAngleDeg > 180.0) {
                throw new IllegalArgumentException("视场锥半角必须为大于 0 且不超过 180 的数值（度）");
            }
        }
        if ((azimuthMinDeg == null) != (azimuthMaxDeg == null)
                || (azimuthMinDeg != null && (azimuthMinDeg < 0.0 || azimuthMaxDeg > 360.0
                || azimuthMinDeg >= azimuthMaxDeg))) {
            throw new IllegalArgumentException("载荷方位角范围无效");
        }
        // 对地目标可处于严格天底方向（-90 度）。使用 -91 作为可配置下界，
        // 与交付文档参数完全一致，同时不改变对空载荷原有的 -90 度边界。
        double minElevationLimit = payloadType == PayloadType.GROUND ? -91.0 : -90.0;
        if ((elevationMinDeg == null) != (elevationMaxDeg == null)
                || (elevationMinDeg != null && (elevationMinDeg < minElevationLimit || elevationMaxDeg > 90.0
                || elevationMinDeg >= elevationMaxDeg))) {
            throw new IllegalArgumentException("载荷俯仰角范围无效");
        }
        this.payloadType = payloadType;
        this.legacyGroundCone = legacyGroundCone;
        this.sensorFullConeAngleDeg = sensorFullConeAngleDeg;
        this.minDetectRangeM = minDetectRangeM;
        this.maxDetectRangeM = maxDetectRangeM;
        this.azimuthMinDeg = azimuthMinDeg;
        this.azimuthMaxDeg = azimuthMaxDeg;
        this.elevationMinDeg = elevationMinDeg;
        this.elevationMaxDeg = elevationMaxDeg;
        this.angleRateDegPerSec = angleRateDegPerSec;
        this.startupAngleRateDegPerSec = startupAngleRateDegPerSec;
        this.sunAvoidHalfAngleDeg = sunAvoidHalfAngleDeg;
        this.fovHalfAngleDeg = fovHalfAngleDeg;
        this.pointingMode = pointingMode;
    }

    /**
     * 创建历史简化对地载荷约束，保持旧数据的天底锥角逻辑不变。
     * 视场半角对历史分支不生效，固定以 180 度（全空间）占位。
     *
     * @param sensorFullConeAngleDeg 载荷全锥角（度）
     * @param maxDetectRangeKm 最远探测距离（km），0 表示不限
     * @param sunAvoidHalfAngleDeg 太阳回避半角（度），0 表示不启用
     * @return 对地载荷约束
     */
    public static PayloadConstraint legacyGroundCone(double sensorFullConeAngleDeg,
                                                     double maxDetectRangeKm,
                                                     double sunAvoidHalfAngleDeg) {
        return new PayloadConstraint(PayloadType.GROUND, true, sensorFullConeAngleDeg, 0.0,
                maxDetectRangeKm * 1_000.0, null, null, null, null, 0.0, null, sunAvoidHalfAngleDeg, null, null);
    }

    /**
     * 保持二进制和源码兼容的历史入口。新增代码应使用 {@link #legacyGroundCone(double, double, double)}，
     * 使旧锥角规则不会被误用于标准对地载荷。
     */
    @Deprecated
    public static PayloadConstraint ground(double sensorFullConeAngleDeg,
                                           double maxDetectRangeKm,
                                           double sunAvoidHalfAngleDeg) {
        return legacyGroundCone(sensorFullConeAngleDeg, maxDetectRangeKm, sunAvoidHalfAngleDeg);
    }

    /**
     * 创建标准对地载荷约束。字段、单位和判定步骤均与对空载荷一致，距离统一使用米。
     * 对地俯仰下限允许 -91 度，以表达包含严格天底方向的配置。
     * 视场半角为天底轴半角锥的必填参数：视线与天底方向的离轴角不超过该值才可见。
     */
    public static PayloadConstraint ground(double minDetectRangeM,
                                           double maxDetectRangeM,
                                           Double azimuthMinDeg,
                                           Double azimuthMaxDeg,
                                           Double elevationMinDeg,
                                           Double elevationMaxDeg,
                                           double angleRateDegPerSec,
                                           double sunAvoidHalfAngleDeg,
                                           Double startupAngleRateDegPerSec,
                                           Double fovHalfAngleDeg,
                                           PayloadPointingMode pointingMode) {
        return new PayloadConstraint(PayloadType.GROUND, false, 0.0, minDetectRangeM, maxDetectRangeM,
                azimuthMinDeg, azimuthMaxDeg, elevationMinDeg, elevationMaxDeg,
                angleRateDegPerSec, startupAngleRateDegPerSec, sunAvoidHalfAngleDeg, fovHalfAngleDeg, pointingMode);
    }

    /** 兼容改造前的Java调用：旧标准只按方位/俯仰姿态范围判定，忽略已废弃的视场半角入参。 */
    @Deprecated
    public static PayloadConstraint ground(double minDetectRangeM, double maxDetectRangeM,
                                           Double azimuthMinDeg, Double azimuthMaxDeg, Double elevationMinDeg,
                                           Double elevationMaxDeg, double angleRateDegPerSec,
                                           double sunAvoidHalfAngleDeg, Double startupAngleRateDegPerSec,
                                           double fovHalfAngleDeg) {
        return ground(minDetectRangeM, maxDetectRangeM, azimuthMinDeg, azimuthMaxDeg, elevationMinDeg,
                elevationMaxDeg, angleRateDegPerSec, sunAvoidHalfAngleDeg, startupAngleRateDegPerSec,
                null, PayloadPointingMode.ATTITUDE_WINDOW);
    }

    /**
     * 创建对空载荷约束。方位、俯仰窗口成对可选，null 表示不启用对应姿态窗口约束；
     * 最远探测距离为 0 表示不限，启动角速度仅作为可空的长期配置元数据保留。
     * 视场半角为天底轴半角锥的必填参数；对空载荷覆盖水平面以上视场时半角须大于 90 度。
     *
     * @param minDetectRangeM 最近探测距离（米）
     * @param maxDetectRangeM 最远探测距离（米），0 表示不限
     * @param azimuthMinDeg LVLH 方位角下限（度），0 度为沿速度方向
     * @param azimuthMaxDeg LVLH 方位角上限（度）
     * @param elevationMinDeg LVLH 俯仰角下限（度），0 度为当地水平面
     * @param elevationMaxDeg LVLH 俯仰角上限（度）
     * @param angleRateDegPerSec 跟踪角速度上限（度/秒）
     * @param sunAvoidHalfAngleDeg 太阳回避半角（度），0 表示不启用
     * @param startupAngleRateDegPerSec 启动角速度元数据（度/秒），可空表示禁用且当前不参与窗口计算
     * @param fovHalfAngleDeg 天底轴视场半角（度），0 < 半角 ≤ 180，180 等效全空间
     * @return 对空载荷约束
     */
    public static PayloadConstraint space(double minDetectRangeM,
                                          double maxDetectRangeM,
                                          Double azimuthMinDeg,
                                          Double azimuthMaxDeg,
                                          Double elevationMinDeg,
                                          Double elevationMaxDeg,
                                          double angleRateDegPerSec,
                                          double sunAvoidHalfAngleDeg,
                                          Double startupAngleRateDegPerSec,
                                          Double fovHalfAngleDeg,
                                          PayloadPointingMode pointingMode) {
        return new PayloadConstraint(PayloadType.SPACE, false, 0.0, minDetectRangeM, maxDetectRangeM,
                azimuthMinDeg, azimuthMaxDeg, elevationMinDeg, elevationMaxDeg,
                angleRateDegPerSec, startupAngleRateDegPerSec, sunAvoidHalfAngleDeg, fovHalfAngleDeg, pointingMode);
    }

    /** 兼容改造前的Java调用：旧标准只按方位/俯仰姿态范围判定，忽略已废弃的视场半角入参。 */
    @Deprecated
    public static PayloadConstraint space(double minDetectRangeM, double maxDetectRangeM,
                                          Double azimuthMinDeg, Double azimuthMaxDeg, Double elevationMinDeg,
                                          Double elevationMaxDeg, double angleRateDegPerSec,
                                          double sunAvoidHalfAngleDeg, Double startupAngleRateDegPerSec,
                                          double fovHalfAngleDeg) {
        return space(minDetectRangeM, maxDetectRangeM, azimuthMinDeg, azimuthMaxDeg, elevationMinDeg,
                elevationMaxDeg, angleRateDegPerSec, sunAvoidHalfAngleDeg, startupAngleRateDegPerSec,
                null, PayloadPointingMode.ATTITUDE_WINDOW);
    }

    public PayloadType getPayloadType() { return payloadType; }
    public boolean isLegacyGroundCone() { return legacyGroundCone; }
    public double getSensorFullConeAngleDeg() { return sensorFullConeAngleDeg; }
    public double getMinDetectRangeM() { return minDetectRangeM; }
    public double getMaxDetectRangeM() { return maxDetectRangeM; }
    public Double getAzimuthMinDeg() { return azimuthMinDeg; }
    public Double getAzimuthMaxDeg() { return azimuthMaxDeg; }
    public Double getElevationMinDeg() { return elevationMinDeg; }
    public Double getElevationMaxDeg() { return elevationMaxDeg; }
    public double getAngleRateDegPerSec() { return angleRateDegPerSec; }
    public Double getStartupAngleRateDegPerSec() { return startupAngleRateDegPerSec; }
    public double getSunAvoidHalfAngleDeg() { return sunAvoidHalfAngleDeg; }
    /** @return 天底轴视场半角（度）；视线与天底方向的离轴角不超过该值才可见。 */
    public Double getFovHalfAngleDeg() { return fovHalfAngleDeg; }
    public PayloadPointingMode getPointingMode() { return pointingMode; }
}
