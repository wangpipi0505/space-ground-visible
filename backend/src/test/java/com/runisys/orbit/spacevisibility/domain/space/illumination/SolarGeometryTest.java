package com.runisys.orbit.spacevisibility.domain.space.illumination;

import com.runisys.orbit.spacevisibility.domain.geometry.Vector3;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 地影判定的两个域口径用例（A3/T35 起载荷判定为球面三态、下传保持 WinTool 确认的椭球圆柱影）。
 *
 * <p>几何样本：位置 (-7000, 0, 6360) km，位于 WGS84 极半径（约 6356.75 km）之上、
 * 球体半径（6378.137 km）之内；太阳方向取 +X。样本模长约 9457.8 km：
 * 球面三态口径下 β≈42.42°、α≈42.24°，太阳中心方向被球体遮挡（沿 +X 射线最近点
 * z=6360 km &lt; Re）而太阳视盘边缘仍可见，恰好落进 (β−γ, β+γ) 半影带；椭球圆柱影
 * 口径下同一射线从极半径之上掠过，仍为光照。同一样本在两域的结论差异正是 A3 模型
 * 口径变更的直观写照（本影边界随地球模型与有限太阳视半径漂移，探针量化记账）。</p>
 */
class SolarGeometryTest {

    private static final Vector3 OBJECT_POSITION = new Vector3(-7_000_000.0, 0.0, 6_360_000.0);
    private static final Vector3 SUN_DIRECTION = new Vector3(1.0, 0.0, 0.0);
    private static final Instant INSTANT = Instant.parse("2026-07-01T10:00:00Z");

    /**
     * 载荷判定域（球面三态，生产入口）：样本 α≈42.24° 落半影带 (β−γ≈42.15°, β+γ≈42.68°)
     * ——太阳中心方向被球体遮挡而视盘边缘仍可见，生产必须输出 PENUMBRA。A3/T35 前该入口
     * 为椭球圆柱影二态（同一样本输出 SUNLIT，见下方下传域用例），两域结论差异即模型口径变更。
     */
    @Test
    void payloadDomainSphericalTriStateClassifiesLimbSampleAsPenumbra() {
        assertThat(SolarGeometry.illumination(OBJECT_POSITION, SUN_DIRECTION))
                .isEqualTo(IlluminationState.PENUMBRA);
    }

    /**
     * 下传 WinTool 域（WGS84 椭球圆柱影二态，现状 #6 确认语义，A3 明确不修改）：
     * 朝阳射线从极半径（约 6356.75 km）之上 z=6360 km 处掠过椭球，必须为光照且不得产生
     * 半影——该断言固定下传域实现未随 A3 模型切换而改变。
     */
    @Test
    void downlinkDomainCylindricalShadowTreatsRayOutsideWgs84PolarRadiusAsSunlit() {
        assertThat(SolarGeometry.illumination(OBJECT_POSITION, INSTANT))
                .isEqualTo(IlluminationState.SUNLIT);
    }
}
