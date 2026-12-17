package com.runisys.orbit.spacevisibility.domain.ballistic.visibility;

import com.runisys.orbit.spacevisibility.domain.geometry.Vector3;
import com.runisys.orbit.spacevisibility.domain.space.illumination.SolarGeometry;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Locale;

import static com.runisys.orbit.spacevisibility.domain.ballistic.visibility.BallisticVisibilityGeometry.sunDirectionEci;

/**
 * 窗口计算说明第七版修订的核验探针：实测地面目标计算的解析太阳方向与
 * 空间目标/地面站计算的 DE405/TEME 太阳方向在同一时刻的夹角差。
 * 与产品同包仅为调用包内解析太阳函数；不修改任何产品代码。
 */
public final class SunCompareProbe {
    private SunCompareProbe() {
    }

    public static void main(String[] args) {
        System.out.println("date angleDeg angleRad");
        double minDeg = Double.MAX_VALUE;
        double maxDeg = -Double.MAX_VALUE;
        // 2026 年每月 1 日 12:00 UTC，另加两至前后各一天，共 14 个抽样时刻。
        String[] dates = {"2026-01-01", "2026-02-01", "2026-03-01", "2026-03-20", "2026-04-01",
                "2026-05-01", "2026-06-01", "2026-06-21", "2026-07-01", "2026-08-01", "2026-09-01",
                "2026-09-23", "2026-11-01", "2026-12-01"};
        for (String date : dates) {
            Instant instant = LocalDate.parse(date).atTime(12, 0).toInstant(ZoneOffset.UTC);
            double j2000Sec = (instant.getEpochSecond() - 946728000L)
                    + instant.getNano() / 1_000_000_000.0;
            OrbitCalculator.Vector3 analyticLegacy = sunDirectionEci(j2000Sec);
            Vector3 analytic = new Vector3(analyticLegacy.x, analyticLegacy.y, analyticLegacy.z);
            Vector3 de405 = SolarGeometry.sunDirectionTeme(instant);
            double angleRad = Math.atan2(analytic.cross(de405).norm(), analytic.dot(de405));
            double angleDeg = Math.toDegrees(angleRad);
            minDeg = Math.min(minDeg, angleDeg);
            maxDeg = Math.max(maxDeg, angleDeg);
            System.out.println(String.format(Locale.ROOT, "%s %.6f %.3e", date, angleDeg, angleRad));
        }
        System.out.println(String.format(Locale.ROOT,
                "SUMMARY samples=%d minDeg=%.6f maxDeg=%.6f minRad=%.3e maxRad=%.3e",
                dates.length, minDeg, maxDeg, Math.toRadians(minDeg), Math.toRadians(maxDeg)));
    }
}
