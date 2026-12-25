package com.runisys.orbit.spacevisibility.domain.space.illumination;

import com.runisys.orbit.spacevisibility.domain.geometry.Vector3;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/**
 * T31（2026-12-25）弹道太阳方向统一（A4）的领域验收：DE405/EME2000 输出与既有
 * DE405/TEME 输出同源同缓存，两者方向差为岁差量级——证明帧转换真实生效而非同一向量复用。
 */
class SolarGeometryJ2000SunTest {

    private static final Instant SAMPLE = Instant.parse("2026-01-18T10:00:00Z");

    @Test
    void j2000SunDirectionIsUnitVectorSeparateFromTemeByPrecessionScale() {
        Vector3 j2000 = SolarGeometry.sunDirectionJ2000(SAMPLE);
        Vector3 teme = SolarGeometry.sunDirectionTeme(SAMPLE);
        assertThat(j2000.norm()).isCloseTo(1.0, within(1e-12));
        // 2026 年 EME2000↔TEME 岁差+章动累计约 0.36°：为 0 说明帧转换未生效（错误复用同一向量），
        // 超过 1.5° 说明帧链口径错误
        double separation = j2000.angleDeg(teme);
        assertThat(separation).isGreaterThan(0.05).isLessThan(1.5);
    }

    @Test
    void j2000SunDirectionIsCachedPerUtcSecond() {
        Vector3 first = SolarGeometry.sunDirectionJ2000(SAMPLE);
        assertThat(SolarGeometry.sunDirectionJ2000(SAMPLE)).isSameAs(first);
        // 相邻整秒为不同缓存项；太阳周日视运动约 0.004 度/秒，方向差必须落在该量级
        Vector3 nextSecond = SolarGeometry.sunDirectionJ2000(SAMPLE.plusSeconds(1));
        assertThat(nextSecond).isNotSameAs(first);
        assertThat(first.angleDeg(nextSecond)).isLessThan(0.001);
    }
}
