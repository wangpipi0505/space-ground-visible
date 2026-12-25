package com.runisys.orbit.spacevisibility.domain.space.orbit;

import com.runisys.orbit.spacevisibility.domain.geometry.Vector3;
import com.runisys.orbit.spacevisibility.domain.orbit.OrbitStateProvider;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/** M1：二体档位契约——显式瞬时速度、活力公式量级、TEME 输出帧链、解析确定性。 */
class TwoBodyOrbitStateProviderTest {

    private static final Instant EPOCH = Instant.parse("2026-07-01T10:00:00Z");
    private static final double SEMI_MAJOR_M = 7_000_000.0;

    private TwoBodyOrbitStateProvider provider() {
        return new TwoBodyOrbitStateProvider(SEMI_MAJOR_M, 0.001, 51.4, 120.0, 30.0, 0.0, EPOCH);
    }

    /** 改动方案 A1 契约：velocityAt 必须是解析速度，与 ±1s 位置差分不是逐位相等但量级一致。 */
    @Test
    void explicitVelocityDiffersFromCentralDifferenceContract() {
        TwoBodyOrbitStateProvider provider = provider();
        Instant sample = EPOCH.plusSeconds(600);
        Vector3 explicit = provider.velocityAt(sample);
        Vector3 differenced = OrbitStateProvider.centralDifferenceVelocityAt(provider, sample);
        assertThat(explicit.getX()).isNotEqualTo(differenced.getX());
        assertThat(explicit.norm()).isCloseTo(differenced.norm(), within(0.01));
    }

    /** 解析开普勒的圆轨道速度与活力公式严格一致（μ 取 WGS84）。 */
    @Test
    void circularOrbitSpeedMatchesVisViva() {
        TwoBodyOrbitStateProvider provider = new TwoBodyOrbitStateProvider(
                SEMI_MAJOR_M, 0.0, 51.4, 120.0, 0.0, 0.0, EPOCH);
        double expected = Math.sqrt(3.986004415e14 / SEMI_MAJOR_M);
        assertThat(provider.velocityAt(EPOCH.plusSeconds(1800)).norm()).isCloseTo(expected, within(1.0));
    }

    /** 输出帧链：解析结果在 EME2000 得到后必须经完整 PV 变换转 TEME（岁差量级夹角证明转换生效）。 */
    @Test
    void outputIsTemeNotRawEme2000() {
        TwoBodyOrbitStateProvider provider = provider();
        Vector3 teme = provider.positionAt(EPOCH);
        org.hipparchus.geometry.euclidean.threed.Vector3D raw =
                provider.initialOrbit().getPVCoordinates().getPosition();
        Vector3 eme2000 = new Vector3(raw.getX(), raw.getY(), raw.getZ());
        double separation = teme.angleDeg(eme2000);
        assertThat(separation).isGreaterThan(0.05).isLessThan(1.5);
    }

    /** 解析传播与查询顺序无关：任意顺序查询与全新实例逐位一致。 */
    @Test
    void analyticPropagationIsDeterministicAcrossQueryOrder() {
        TwoBodyOrbitStateProvider provider = provider();
        provider.positionAt(EPOCH.plusSeconds(3600));
        Vector3 earlier = provider.positionAt(EPOCH.plusSeconds(60));
        TwoBodyOrbitStateProvider fresh = provider();
        Vector3 expected = fresh.positionAt(EPOCH.plusSeconds(60));
        assertThat(earlier.getX()).isEqualTo(expected.getX());
        assertThat(earlier.getY()).isEqualTo(expected.getY());
        assertThat(earlier.getZ()).isEqualTo(expected.getZ());
    }
}
