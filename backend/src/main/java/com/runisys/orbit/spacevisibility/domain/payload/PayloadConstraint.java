package com.runisys.orbit.spacevisibility.domain.payload;

/**
 * 表示一颗我方卫星载荷的长期观测约束。
 *
 * <p>新保存的对地、对空载荷都使用相同的距离区间、LVLH 方位/俯仰窗口、
 * 跟踪角速度和太阳回避约束。仅为兼容历史数据库中只有“天底全锥角”的对地配置，
 * 才保留 {@link #legacyGroundCone(double, double, double)} 这一显式旧格式。</p>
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
                              double sunAvoidHalfAngleDeg) {
        if (sensorFullConeAngleDeg < 0.0 || sensorFullConeAngleDeg > 180.0
                || minDetectRangeM < 0.0 || maxDetectRangeM < 0.0
                || (maxDetectRangeM > 0.0 && maxDetectRangeM <= minDetectRangeM)
                || angleRateDegPerSec < 0.0
                || (startupAngleRateDegPerSec != null && startupAngleRateDegPerSec < 0.0)
                || sunAvoidHalfAngleDeg < 0.0 || sunAvoidHalfAngleDeg > 180.0) {
            throw new IllegalArgumentException("载荷参数无效");
        }
        // A5/T34：方位窗口语义定稿为左开右闭 (min, max]，支持跨 0° 环绕区间。
        // 校验放宽：允许下限大于上限（环绕区间，如 330→30）；两端点仍须 ∈ [0,360] 且成对必现；
        // 360 按圆周归一化为 0（360→10 等同于 0→10）。归一化后 min == max 表示零宽/全周歧义，
        // 必须拒绝——全周不限制只能用双 null 表达，不设 0..360 特例。
        if ((azimuthMinDeg == null) != (azimuthMaxDeg == null)
                || (azimuthMinDeg != null && (azimuthMinDeg < 0.0 || azimuthMinDeg > 360.0
                || azimuthMaxDeg < 0.0 || azimuthMaxDeg > 360.0))) {
            throw new IllegalArgumentException("载荷方位角范围无效");
        }
        if (azimuthMinDeg != null) {
            double normalizedAzimuthMin = normalizeAzimuthDeg(azimuthMinDeg);
            double normalizedAzimuthMax = normalizeAzimuthDeg(azimuthMaxDeg);
            if (normalizedAzimuthMin == normalizedAzimuthMax) {
                throw new IllegalArgumentException("载荷方位角范围无效");
            }
            azimuthMinDeg = normalizedAzimuthMin;
            azimuthMaxDeg = normalizedAzimuthMax;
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
    }

    /**
     * 方位角按圆周归一化到 [0,360)：即 360 规范为 0（A5/T34 实现规范化）。
     * 采用 Math.floorMod 同款的 floor 除法语义（value − floor(value/360)×360），
     * 结果恒在 [0,360)，不会出现负余数；构造时即归一化并存储，
     * 使 {@link PayloadConstraintMath} 的统一判定公式可直接使用归一化端点。
     */
    private static double normalizeAzimuthDeg(double azimuthDeg) {
        return azimuthDeg - 360.0 * Math.floor(azimuthDeg / 360.0);
    }

    /**
     * 创建历史简化对地载荷约束，保持旧数据的天底指向全锥角逻辑不变。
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
                maxDetectRangeKm * 1_000.0, null, null, null, null, 0.0, null, sunAvoidHalfAngleDeg);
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
     */
    public static PayloadConstraint ground(double minDetectRangeM,
                                           double maxDetectRangeM,
                                           Double azimuthMinDeg,
                                           Double azimuthMaxDeg,
                                           Double elevationMinDeg,
                                           Double elevationMaxDeg,
                                           double angleRateDegPerSec,
                                           double sunAvoidHalfAngleDeg,
                                           Double startupAngleRateDegPerSec) {
        return new PayloadConstraint(PayloadType.GROUND, false, 0.0, minDetectRangeM, maxDetectRangeM,
                azimuthMinDeg, azimuthMaxDeg, elevationMinDeg, elevationMaxDeg,
                angleRateDegPerSec, startupAngleRateDegPerSec, sunAvoidHalfAngleDeg);
    }

    /**
     * 创建对空载荷约束。方位、俯仰窗口成对可选，null 表示不启用对应姿态窗口约束；
     * 最远探测距离为 0 表示不限，启动角速度仅作为可空的长期配置元数据保留。
     *
     * @param minDetectRangeM 最近探测距离（米）
     * @param maxDetectRangeM 最远探测距离（米），0 表示不限
     * @param azimuthMinDeg LVLH 方位角下限（度），0 度为沿速度方向；窗口左开右闭，
     *                      下限可大于上限表示跨 0° 环绕区间，360 归一化为 0，下限等于上限拒绝
     * @param azimuthMaxDeg LVLH 方位角上限（度），窗口上限处可见（右闭）
     * @param elevationMinDeg LVLH 俯仰角下限（度），0 度为当地水平面
     * @param elevationMaxDeg LVLH 俯仰角上限（度）
     * @param angleRateDegPerSec 跟踪角速度上限（度/秒）
     * @param sunAvoidHalfAngleDeg 太阳回避半角（度），0 表示不启用
     * @param startupAngleRateDegPerSec 启动角速度元数据（度/秒），可空表示禁用且当前不参与窗口计算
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
                                          Double startupAngleRateDegPerSec) {
        return new PayloadConstraint(PayloadType.SPACE, false, 0.0, minDetectRangeM, maxDetectRangeM,
                azimuthMinDeg, azimuthMaxDeg, elevationMinDeg, elevationMaxDeg,
                angleRateDegPerSec, startupAngleRateDegPerSec, sunAvoidHalfAngleDeg);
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
}
