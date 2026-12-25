package com.runisys.orbit.spacevisibility.domain.ballistic.visibility;

import com.runisys.orbit.spacevisibility.domain.geometry.Vector3;
import com.runisys.orbit.spacevisibility.domain.space.illumination.SolarGeometry;
import com.runisys.orbit.spacevisibility.domain.time.LegacyJ2000Time;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/**
 * T31（2026-12-25）弹道太阳方向统一 DE405 的领域验收。
 *
 * <p>帧口径结论（由 {@code LegacyJ2000Frames} 的 IAU1976 岁差+简化 IAU1980 章动+GAST 链与
 * 既有 SunCompareProbe 实测共同证实）：弹道位置为 EME2000；退役解析式为当日分点口径，
 * 与 DE405/TEME 仅差星历级小量、与 EME2000 相差岁差量级。生产入口
 * {@code sunDirectionEci} 必须给出 DE405/EME2000 方向，以修正该帧错位。</p>
 */
class BallisticSunDirectionSourceTest {

    /** 2026 年每月 1 日 12:00 UTC 加两至前后各一天，与既有 SunCompareProbe 抽样一致。 */
    private static final String[] DATES = {"2026-01-01", "2026-02-01", "2026-03-01", "2026-03-20", "2026-04-01",
            "2026-05-01", "2026-06-01", "2026-06-21", "2026-07-01", "2026-08-01", "2026-09-01",
            "2026-09-23", "2026-11-01", "2026-12-01"};

    @Test
    void productionSunDirectionMatchesSolarGeometryJ2000Source() {
        for (String date : DATES) {
            double seconds = legacySecondsFor(date);
            OrbitCalculator.Vector3 production = BallisticVisibilityGeometry.sunDirectionEci(seconds);
            assertThat(production.norm()).isCloseTo(1.0, within(1e-12));
            Vector3 domain = SolarGeometry.sunDirectionJ2000(instantFor(date));
            assertThat(angleDeg(production, domain)).isCloseTo(0.0, within(1e-12));
        }
    }

    @Test
    void retiredAnalyticStaysInHistoricTemeBandAndDiffersFromEme2000ByPrecession() {
        double maxTemeBand = 0.0;
        double minPrecession = Double.MAX_VALUE;
        double maxPrecession = 0.0;
        for (String date : DATES) {
            double seconds = legacySecondsFor(date);
            OrbitCalculator.Vector3 analytic = BallisticVisibilityGeometry.legacyAnalyticSunDirectionEci(seconds);
            Instant instant = instantFor(date);
            // 退役式与 DE405/TEME 维持既有探针实测差带（2026 年最大约 0.011°；放宽到 0.05° 防星历边界抖动）
            maxTemeBand = Math.max(maxTemeBand, angleDeg(analytic, SolarGeometry.sunDirectionTeme(instant)));
            // 退役式与生产 DE405/EME2000 之差即被修正的帧错位，2026 年应为岁差量级
            double precession = angleDeg(analytic, BallisticVisibilityGeometry.sunDirectionEci(seconds));
            minPrecession = Math.min(minPrecession, precession);
            maxPrecession = Math.max(maxPrecession, precession);
        }
        assertThat(maxTemeBand).isLessThan(0.05);
        assertThat(minPrecession).isGreaterThan(0.05);
        assertThat(maxPrecession).isLessThan(1.5);
        System.out.println(String.format(Locale.ROOT,
                "T31太阳口径对照: 退役解析vsDE405/TEME max=%.6f°, 退役解析vsDE405/EME2000 min=%.6f° max=%.6f°",
                maxTemeBand, minPrecession, maxPrecession));
    }

    @Test
    void legacySecondsRoundTripToUtcInstantThroughAuthoritativeCalendarArithmetic() {
        // 时间链验收：旧秒以 UTC 日历 2000-01-01T12:00:00Z 为零点（非 TT/TDB），
        // 经 LegacyJ2000Time 日历正算转秒、j2000ToInstant 反转回 Instant，两端必须一致
        String utc = "2026/07/01 10:00:00";
        double seconds = LegacyJ2000Time.utcToJ2000Sec(utc, 0.0);
        assertThat(LegacyJ2000Time.j2000ToInstant(seconds, 0.0))
                .isEqualTo(Instant.parse("2026-07-01T10:00:00Z"));
        // 子秒精度：历元后 0.5 秒按纳秒携带，不落入整秒截断
        assertThat(LegacyJ2000Time.j2000ToInstant(0.5, 0.0))
                .isEqualTo(Instant.parse("2000-01-01T12:00:00.500Z"));
        // 非有限输入拒绝
        assertThatThrownByIllegal(() -> LegacyJ2000Time.j2000ToInstant(Double.NaN, 0.0));
        assertThatThrownByIllegal(() -> LegacyJ2000Time.j2000ToInstant(0.0, Double.POSITIVE_INFINITY));
    }

    private static void assertThatThrownByIllegal(Runnable action) {
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, action::run);
    }

    /** 用权威日历正算旧秒，避免在测试里二次硬编码历元。 */
    private static double legacySecondsFor(String date) {
        return LegacyJ2000Time.utcToJ2000Sec(date.replace('-', '/') + " 12:00:00", 0.0);
    }

    private static Instant instantFor(String date) {
        return LocalDate.parse(date).atTime(12, 0).toInstant(ZoneOffset.UTC);
    }

    /** 原向量与领域向量之间的夹角（度）；两类型不共享接口，就地换算。 */
    private static double angleDeg(OrbitCalculator.Vector3 legacy, Vector3 domain) {
        double ax = legacy.x, ay = legacy.y, az = legacy.z;
        double bx = domain.getX(), by = domain.getY(), bz = domain.getZ();
        double dot = ax * bx + ay * by + az * bz;
        double crossNorm = Math.sqrt(Math.pow(ay * bz - az * by, 2.0)
                + Math.pow(az * bx - ax * bz, 2.0)
                + Math.pow(ax * by - ay * bx, 2.0));
        return Math.toDegrees(Math.atan2(crossNorm, dot));
    }

    /** 原向量之间的夹角（度）。 */
    private static double angleDeg(OrbitCalculator.Vector3 a, OrbitCalculator.Vector3 b) {
        double crossNorm = Math.sqrt(Math.pow(a.y * b.z - a.z * b.y, 2.0)
                + Math.pow(a.z * b.x - a.x * b.z, 2.0)
                + Math.pow(a.x * b.y - a.y * b.x, 2.0));
        return Math.toDegrees(Math.atan2(crossNorm, a.x * b.x + a.y * b.y + a.z * b.z));
    }
}
