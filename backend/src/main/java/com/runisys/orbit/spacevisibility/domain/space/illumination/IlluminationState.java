package com.runisys.orbit.spacevisibility.domain.space.illumination;

/**
 * 空间光照状态标签，供筛选/窗口分段；具体判据由 SolarGeometry 按域执行：
 * 载荷判定域（A3/T35 起）为球面三态模型，PENUMBRA 真实产生（β>γ 时 β−γ≤α≤β+γ 归半影，
 * β≤γ 时 γ−β≤α≤β+γ 归半影）；下传 WinTool 域保持圆柱影二态，不会产生 PENUMBRA。
 * 太阳回避豁免只认 UMBRA（半影与光照含环食区 SUNLIT 均照常执行）。
 */
public enum IlluminationState {
    SUNLIT,
    PENUMBRA,
    UMBRA
}
