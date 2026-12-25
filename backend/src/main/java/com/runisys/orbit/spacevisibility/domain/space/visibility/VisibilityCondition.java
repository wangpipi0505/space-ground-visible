package com.runisys.orbit.spacevisibility.domain.space.visibility;

/**
 * 单时刻可见性判定的条件名集合（改动方案 B1/T36 冻结契约，2.5 单时刻验证接口输出）。
 *
 * <p>本集合同时是 2.5 单时刻验证接口（B1/T36）与 3.1 页面验证按钮、2.1 目标可见窗口计算
 * 接口（B3/T38）的统一条件名口径：任何"不可见"结论都必须能够归因到且仅能归因到下列
 * 六个条件名之一，禁止发明集合外的新条件名。判定链顺序与条件名一一对应：</p>
 * <ol>
 *   <li>{@link #EARTH_BLOCK}　地球遮挡（视线与 WGS84 椭球相交或视线长度为零，空间口径
 *       相切可见政策，见 {@code GroundStationGeometry#hasLineOfSight}；文档五条件缺失此项
 *       属文档缺陷，改动方案 A7 认可保留该闸门）；</li>
 *   <li>{@link #DISTANCE}　探测距离超出闭区间 [J2, J1]；</li>
 *   <li>{@link #SUN_AVOIDANCE}　视线与太阳方向夹角 θ ≤ 太阳回避半角 G（A6/T34 严格性：
 *       θ＞G 才放行；观测星本影豁免，A2/T32 豁免、A3/T35 球面三态半影保守照常执行）；</li>
 *   <li>{@link #ELEVATION_WINDOW}　LVLH 俯仰角 E 超出闭区间 [A2, A1]；与方位窗口同属
 *       姿态窗口一步，内部先判俯仰后判方位，故两者同时越界时首个未满足条件名为俯仰；</li>
 *   <li>{@link #AZIMUTH_WINDOW}　LVLH 方位角 λ 落在左开右闭 (min, max] 窗口之外
 *       （A5/T34 统一公式，支持跨 0° 环绕区间）；</li>
 *   <li>{@link #RATE_LIMIT}　矢量法视线角速度 ω ≥ 配置上限 L（A6/T34 严格性：ω＜L 才放行；
 *       含目标/观测星速度缺失或非有限时矢量法不可判定的显式拒绝）。</li>
 * </ol>
 */
public enum VisibilityCondition {
    /** 地球遮挡：视线被 WGS84 椭球阻断（或视线长度为零）。 */
    EARTH_BLOCK,
    /** 探测距离：视线距离不在载荷闭区间 [最近, 最远] 内。 */
    DISTANCE,
    /** 太阳回避：视线与太阳方向夹角不大于回避半角（观测星本影时豁免本条件）。 */
    SUN_AVOIDANCE,
    /** LVLH 方位窗口：视线方位角不在左开右闭方位窗口内。 */
    AZIMUTH_WINDOW,
    /** LVLH 俯仰窗口：视线俯仰角不在闭区间俯仰窗口内。 */
    ELEVATION_WINDOW,
    /** 跟踪角速度：矢量法视线角速度不低于配置上限（含速度缺失不可判定）。 */
    RATE_LIMIT
}
