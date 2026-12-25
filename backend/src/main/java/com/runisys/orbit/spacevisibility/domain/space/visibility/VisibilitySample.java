package com.runisys.orbit.spacevisibility.domain.space.visibility;

import com.runisys.orbit.spacevisibility.domain.space.illumination.IlluminationState;

/**
 * 表示一个计算时刻的几何载荷判定及观测星、目标的精确光照状态。
 * 光照状态即使在几何不可见时也会保留，供上层定位状态边界和诊断结果使用；
 * 视线角速度供统计摘要与诊断使用。
 *
 * <p>改动方案 A1/T33：视线角速度为矢量法瞬时值 ω=|r×v|/|r|²（度/秒，非负），
 * r、v 为同一惯性系下目标相对观测星的位置与速度；不再依赖相邻采样差分，
 * 每个采样时刻都有独立可判定的角速度值。速度缺失或非有限时角速度记 0，
 * 样本判不可见并经 {@link #getRejectionReason()} 标注原因。</p>
 *
 * <p>采样快照同时携带该时刻的距离（米）与视线在观测星 LVLH 坐标系下的方位/俯仰角，
 * 供上层在可见采样点上累计“距离范围 / 方位范围 / 俯仰范围 / 最大相对角速度”统计；
 * 几何不可见时这些几何量可能为 null，使用方必须按 {@link #isGeometryVisible()} 先行判断。</p>
 */
public final class VisibilitySample {

    private final boolean geometryVisible;
    private final IlluminationState observerIllumination;
    private final IlluminationState targetIllumination;
    private final double lineOfSightRateDegPerSec;
    /** 观测星到目标的距离，单位米；几何量缺失时为 null。 */
    private final Double rangeM;
    /** 视线在观测星 LVLH 坐标系下的方位角（度），0° 沿飞行速度方向，范围 [0,360)。 */
    private final Double azimuthDeg;
    /** 视线在观测星 LVLH 坐标系下的俯仰角（度），0° 为当地水平面，正值背向地球，范围 [-90,90]。 */
    private final Double elevationDeg;
    /**
     * 不可见原因标注（可空）。改动方案 A1/T33：目标速度或观测星速度缺失/非有限时样本判不可见，
     * 在此标注“矢量法视线角速度不可判定”类原因；其余拒绝路径保持 null（判定的具体条件由
     * 各调用链的既有统计与日志呈现，不逐样本展开）。
     */
    private final String rejectionReason;

    public VisibilitySample(boolean geometryVisible,
                            IlluminationState observerIllumination,
                            IlluminationState targetIllumination) {
        this(geometryVisible, observerIllumination, targetIllumination, 0.0);
    }

    public VisibilitySample(boolean geometryVisible,
                            IlluminationState observerIllumination,
                            IlluminationState targetIllumination,
                            double lineOfSightRateDegPerSec) {
        this(geometryVisible, observerIllumination, targetIllumination, lineOfSightRateDegPerSec,
                null, null, null);
    }

    /** 完整采样快照：几何量仅在视线有效时提供，允许为 null。 */
    public VisibilitySample(boolean geometryVisible,
                            IlluminationState observerIllumination,
                            IlluminationState targetIllumination,
                            double lineOfSightRateDegPerSec,
                            Double rangeM,
                            Double azimuthDeg,
                            Double elevationDeg) {
        this(geometryVisible, observerIllumination, targetIllumination, lineOfSightRateDegPerSec,
                rangeM, azimuthDeg, elevationDeg, null);
    }

    /** 完整采样快照（含不可见原因）：原因仅在速度不可判定等需要显式标注的拒绝路径给出。 */
    public VisibilitySample(boolean geometryVisible,
                            IlluminationState observerIllumination,
                            IlluminationState targetIllumination,
                            double lineOfSightRateDegPerSec,
                            Double rangeM,
                            Double azimuthDeg,
                            Double elevationDeg,
                            String rejectionReason) {
        if (observerIllumination == null || targetIllumination == null) {
            throw new IllegalArgumentException("观测采样光照状态不能为空");
        }
        this.geometryVisible = geometryVisible;
        this.observerIllumination = observerIllumination;
        this.targetIllumination = targetIllumination;
        this.lineOfSightRateDegPerSec = lineOfSightRateDegPerSec;
        this.rangeM = rangeM;
        this.azimuthDeg = azimuthDeg;
        this.elevationDeg = elevationDeg;
        this.rejectionReason = rejectionReason;
    }

    /** @return 既有地球遮挡、距离、太阳规避、姿态窗口和载荷角速度约束是否同时满足。 */
    public boolean isGeometryVisible() {
        return geometryVisible;
    }

    /** @return 观测卫星的精确光照状态。 */
    public IlluminationState getObserverIllumination() {
        return observerIllumination;
    }

    /** @return 目标卫星的精确光照状态。 */
    public IlluminationState getTargetIllumination() {
        return targetIllumination;
    }

    /** @return 当前采样时刻的矢量法视线角速度（度/秒，ω=|r×v|/|r|²）；速度不可判定时为 0。 */
    public double getLineOfSightRateDegPerSec() {
        return lineOfSightRateDegPerSec;
    }

    /** @return 不可见原因标注；无显式标注（含可见样本）时为 null。 */
    public String getRejectionReason() {
        return rejectionReason;
    }

    /** @return 观测星到目标的距离（米）；几何量缺失时为 null。 */
    public Double getRangeM() {
        return rangeM;
    }

    /** @return 视线 LVLH 方位角（度，0° 沿飞行速度，[0,360)）；几何量缺失时为 null。 */
    public Double getAzimuthDeg() {
        return azimuthDeg;
    }

    /** @return 视线 LVLH 俯仰角（度，0° 当地水平面，[-90,90]）；几何量缺失时为 null。 */
    public Double getElevationDeg() {
        return elevationDeg;
    }
}
