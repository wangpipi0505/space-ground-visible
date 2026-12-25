package com.runisys.orbit.spacevisibility.domain.space.geometry;

import com.runisys.orbit.spacevisibility.domain.geometry.Vector3;
import java.time.Instant;

/**
 * 空间地面几何的TEME↔ECEF位置适配，唯一保留原GMST公式与运算顺序。
 * 不能用于原弹道J2000向量，也不提供未经原实现定义的速度转换。
 * 调用方需保证向量与UTC Instant属于同一物理时刻，位置统一使用米。
 */
public final class TemeEarthFixedFrames {
    private TemeEarthFixedFrames() {
    }

    /** 同一UTC Instant的TEME位置（米）转ECEF，保留原GMST旋转。 */
    public static Vector3 temeToEcef(Vector3 eci, Instant instant) {
        double theta = greenwichMeanSiderealAngleRad(instant);
        double cos = Math.cos(theta);
        double sin = Math.sin(theta);
        return new Vector3(
                cos * eci.getX() + sin * eci.getY(),
                -sin * eci.getX() + cos * eci.getY(),
                eci.getZ());
    }

    /** 同一UTC Instant的ECEF位置（米）转TEME，使用与正向完全相反的GMST旋转。 */
    public static Vector3 ecefToTeme(Vector3 ecef, Instant instant) {
        double theta = greenwichMeanSiderealAngleRad(instant);
        double cos = Math.cos(theta);
        double sin = Math.sin(theta);
        return new Vector3(
                cos * ecef.getX() - sin * ecef.getY(),
                sin * ecef.getX() + cos * ecef.getY(),
                ecef.getZ());
    }

    /**
     * 本类 GMST 公式的恒星时角速率（弧度/秒）：位置旋转链每天 360.98564736629°，
     * 与 {@link #temeToEcef}/{@link #ecefToTeme} 使用的同一常数严格自洽。
     */
    public static double earthRotationRateRadPerSec() {
        return Math.toRadians(360.98564736629 / 86_400.0);
    }

    /**
     * 地固固定点（地面站、地面建筑）的 TEME 惯性速度：v = ω_earth × r（改动方案 A1 速度矩阵地面行）。
     *
     * <p>地固坐标固定的点其 ECEF 速度为零，惯性速度全部来自地球自转：
     * r_teme(t) = R(θ(t))·r_ecef，求导得 v_teme = θ̇·(ẑ × r_teme)，θ̇ 即 {@link #earthRotationRateRadPerSec()}。
     * 本方法实现“ω_earth×r_ecef 后显式转到惯性系”的同一物理量——输入的 r_teme 就是该转换的结果，
     * 自转速率与位置映射共用同一 GMST 常数。输入必须是与目标地固坐标对应的同一 UTC 时刻的 TEME 位置；
     * 视线角速度判定禁止改用相邻时刻位置差分替代本显式速度。</p>
     *
     * @param rTeme 地固固定点在同一 UTC 时刻的 TEME 位置（米）
     * @return TEME 惯性速度（米/秒）
     */
    public static Vector3 earthFixedPointVelocityTeme(Vector3 rTeme) {
        double rate = earthRotationRateRadPerSec();
        return new Vector3(-rate * rTeme.getY(), rate * rTeme.getX(), 0.0);
    }

    /** 原UTC近似GMST公式，使用Instant秒及纳秒，忽略DUT1与极移，不改用弹道GAST或Orekit EOP。 */
    private static double greenwichMeanSiderealAngleRad(Instant instant) {
        double julianDate = 2_440_587.5 + instant.getEpochSecond() / 86_400.0
                + instant.getNano() / 86_400_000_000_000.0;
        double centuries = (julianDate - 2_451_545.0) / 36_525.0;
        double degrees = 280.46061837 + 360.98564736629 * (julianDate - 2_451_545.0)
                + 0.000387933 * centuries * centuries
                - centuries * centuries * centuries / 38_710_000.0;
        return Math.toRadians(((degrees % 360.0) + 360.0) % 360.0);
    }
}
