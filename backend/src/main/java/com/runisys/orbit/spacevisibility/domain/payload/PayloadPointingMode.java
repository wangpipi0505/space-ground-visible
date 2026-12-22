package com.runisys.orbit.spacevisibility.domain.payload;

/**
 * 标准载荷指向约束模式。每份载荷配置只选择一种模式，不把两种方向判据叠加：
 * FOV_CONE 以天底轴视场锥半角限制离轴角；ATTITUDE_WINDOW 以 LVLH 方位/俯仰窗口限制视线。
 */
public enum PayloadPointingMode {
    /** 视场锥：天底轴，按视场锥半角判定。 */
    FOV_CONE,
    /** 姿态范围：LVLH 方位/俯仰窗口，双端可空表示该轴不限。 */
    ATTITUDE_WINDOW
}
