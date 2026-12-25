package com.runisys.orbit.spacevisibility.domain.ballistic.visibility;

import com.runisys.orbit.spacevisibility.domain.geometry.Vector3;
import com.runisys.orbit.spacevisibility.domain.space.illumination.SolarGeometry;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Locale;

/**
 * T31（2026-12-25）太阳方向统一的核验探针：实测三条对照在 2026 年 14 个抽样时刻的夹角差。
 *
 * <ul>
 *   <li>analyticVsProductionDeg：退役解析式（当日分点口径） vs 生产 DE405/EME2000 ——
 *       生产判定实际角差，含被修正的岁差级帧错位（2026 年约 0.36°）；</li>
 *   <li>temeVsJ2000Deg：DE405/TEME vs DE405/EME2000 —— 帧链旋转量；</li>
 *   <li>analyticVsTemeDeg：退役解析式 vs DE405/TEME —— 历史差带（改造前实测 0.001°~0.011°）。</li>
 * </ul>
 * 与产品同包仅为调用包内太阳函数；不修改任何产品代码。
 */
public final class SunCompareProbe {
    private SunCompareProbe() {
    }

    public static void main(String[] args) {
        System.out.println("date analyticVsProductionDeg temeVsJ2000Deg analyticVsTemeDeg");
        double maxAnalyticProduction = 0.0;
        double maxTemeJ2000 = 0.0;
        double maxAnalyticTeme = 0.0;
        // 2026 年每月 1 日 12:00 UTC，另加两至前后各一天，共 14 个抽样时刻。
        String[] dates = {"2026-01-01", "2026-02-01", "2026-03-01", "2026-03-20", "2026-04-01",
                "2026-05-01", "2026-06-01", "2026-06-21", "2026-07-01", "2026-08-01", "2026-09-01",
                "2026-09-23", "2026-11-01", "2026-12-01"};
        for (String date : dates) {
            Instant instant = LocalDate.parse(date).atTime(12, 0).toInstant(ZoneOffset.UTC);
            double j2000Sec = (instant.getEpochSecond() - 946728000L)
                    + instant.getNano() / 1_000_000_000.0;
            Vector3 production = toDomain(BallisticVisibilityGeometry.sunDirectionEci(j2000Sec));
            Vector3 analytic = toDomain(BallisticVisibilityGeometry.legacyAnalyticSunDirectionEci(j2000Sec));
            Vector3 teme = SolarGeometry.sunDirectionTeme(instant);
            double analyticProduction = angleDeg(analytic, production);
            double temeJ2000 = angleDeg(teme, production);
            double analyticTeme = angleDeg(analytic, teme);
            maxAnalyticProduction = Math.max(maxAnalyticProduction, analyticProduction);
            maxTemeJ2000 = Math.max(maxTemeJ2000, temeJ2000);
            maxAnalyticTeme = Math.max(maxAnalyticTeme, analyticTeme);
            System.out.println(String.format(Locale.ROOT, "%s %.6f %.6f %.6f",
                    date, analyticProduction, temeJ2000, analyticTeme));
        }
        System.out.println(String.format(Locale.ROOT,
                "SUMMARY samples=%d maxAnalyticVsProductionDeg=%.6f maxTemeVsJ2000Deg=%.6f maxAnalyticVsTemeDeg=%.6f",
                dates.length, maxAnalyticProduction, maxTemeJ2000, maxAnalyticTeme));
    }

    /** 原向量在兼容边界拷贝到领域类型，不执行任何数值转换。 */
    private static Vector3 toDomain(OrbitCalculator.Vector3 legacy) {
        return new Vector3(legacy.x, legacy.y, legacy.z);
    }

    private static double angleDeg(Vector3 a, Vector3 b) {
        return Math.toDegrees(Math.atan2(a.cross(b).norm(), a.dot(b)));
    }
}
