package com.runisys.orbit.spacevisibility.domain.ballistic.visibility;

import static com.runisys.orbit.spacevisibility.domain.ballistic.visibility.BallisticLaunchSearch.differenceVelocity;
import static com.runisys.orbit.spacevisibility.domain.ballistic.visibility.BallisticLaunchSearch.velocityFromTrajectoryColumns;
import static com.runisys.orbit.spacevisibility.domain.ballistic.visibility.BallisticSampledWindows.interpolateAt;
import static com.runisys.orbit.spacevisibility.domain.ballistic.visibility.BallisticSampledWindows.sortedBallistic;
import static com.runisys.orbit.spacevisibility.domain.ballistic.visibility.OrbitCalculator.ballisticPointToEciAtTime;

import com.runisys.orbit.spacevisibility.domain.geometry.Vector3;
import java.util.List;

/**
 * 弹道目标的单时刻状态查询（改动方案 B1/T36 新增，服务 2.5 单时刻验证接口）。
 *
 * <p>复用既有弹道窗口扫描的同一套状态口径，不另造插值或速度规则：</p>
 * <ul>
 *   <li>位置：采样点先按请求时刻线性插值（{@code BallisticSampledWindows#interpolateAt}，
 *       与 {@code interpolateBallistic} 逐样本插值同源），再按绝对时刻把 ECEF 列经
 *       {@code OrbitCalculator#ballisticPointToEciAtTime} 的岁差/章动/GAST 链重旋转到
 *       原弹道 EME2000——与扫描主循环逐点判定使用的位置完全同一入口；</li>
 *   <li>速度：改动方案 A1/T33 速度矩阵的导弹行——优先轨迹 ECEF 速度列经与位置同刻的
 *       ECEF→ECI 旋转并叠加地球自转 ω×r 项（{@code velocityFromTrajectoryColumns}），
 *       速度列缺失/全零时按相邻采样点差分（{@code differenceVelocity}，中心差分端点单侧）。
 *       查询时刻恰在原生采样点时取前后原生邻点中心差分，位于两点之间时对该区间端点
 *       前向差分，与扫描在原生网格上的口径一致；</li>
 *   <li>时间：入参与既有弹道接口同为"旧 J2000 绝对秒"（历元 2000-01-01T12:00:00Z UTC 日历）；
 *       覆盖判定沿用 {@code sampleBallisticAtAbsoluteTime} 的 ±1e-9 秒容差，超出轨迹时间
 *       范围返回 null，由调用方决定报错方式。</li>
 * </ul>
 *
 * <p>输出仍在原弹道 EME2000 口径；与空间 TEME 观测星联算的帧归一由调用方
 * （2.5 应用服务）经 Orekit 完整 PV 变换完成，本类不引入跨帧混用。</p>
 */
public final class BallisticInstantState {

    /** 与 {@code OrbitCalculator#sampleBallisticAtAbsoluteTime} 一致的端点容差（秒）。 */
    private static final double COVERAGE_TOLERANCE_SEC = 1e-9;

    private BallisticInstantState() {
    }

    /**
     * 查询弹道目标在给定绝对时刻的状态。
     *
     * @param points 弹道轨迹点（相对发射时刻秒与 ECEF/速度列），文件解析原序即可
     * @param launchJ2000Sec 发射时刻的旧 J2000 绝对秒（点 tSec 以发射时刻为零点）
     * @param absoluteJ2000Sec 查询时刻的旧 J2000 绝对秒
     * @return 原弹道 EME2000 口径的位置与速度（米、米/秒）；查询时刻超出轨迹覆盖范围时为 null
     */
    public static MissileState stateAt(List<OrbitCalculator.BallisticPoint> points,
                                       double launchJ2000Sec,
                                       double absoluteJ2000Sec) {
        List<OrbitCalculator.BallisticPoint> sorted = sortedBallistic(points);
        double relativeSec = absoluteJ2000Sec - launchJ2000Sec;
        double firstSec = sorted.get(0).tSec;
        double lastSec = sorted.get(sorted.size() - 1).tSec;
        if (relativeSec < firstSec - COVERAGE_TOLERANCE_SEC || relativeSec > lastSec + COVERAGE_TOLERANCE_SEC) {
            return null;
        }
        OrbitCalculator.BallisticPoint point = interpolateAt(sorted, relativeSec);
        Vector3 positionEci = toDomainVector(ballisticPointToEciAtTime(point, absoluteJ2000Sec));
        Vector3 velocityEci = velocityAt(sorted, point, relativeSec, launchJ2000Sec);
        return new MissileState(positionEci, velocityEci);
    }

    /**
     * A1/T33 速度矩阵导弹行：轨迹速度列优先，缺列/全零回退相邻点差分。
     * 与扫描链 {@code targetVelocitySeries} 的唯一差别是查询点可以是插值点：
     * 插值点继承速度列插值结果，差分参考点取其所在区间的原生端点。
     */
    private static Vector3 velocityAt(List<OrbitCalculator.BallisticPoint> sorted,
                                      OrbitCalculator.BallisticPoint interpolated,
                                      double relativeSec,
                                      double launchJ2000Sec) {
        com.runisys.orbit.spacevisibility.domain.geometry.Vector3 fromColumns =
                velocityFromTrajectoryColumns(interpolated, launchJ2000Sec + relativeSec);
        if (fromColumns != null) {
            return fromColumns;
        }
        int nativeIndex = nativePointIndex(sorted, relativeSec);
        // 恰在原生采样点（±1e-9 秒容差命中）时取 [前一点, 本点, 后一点] 中心差分；
        // 位于两点之间时取区间端点前向差分；端点情形退化为单侧差分。无参考点（单样本）
        // 返回 null，由调用方按"速度缺失判不可见"处理（A1/T33 口径）。
        List<OrbitCalculator.BallisticPoint> reference;
        int index;
        if (nativeIndex >= 0) {
            boolean hasPrevious = nativeIndex > 0;
            boolean hasNext = nativeIndex < sorted.size() - 1;
            if (!hasPrevious && !hasNext) {
                return null;
            }
            reference = subset(sorted, hasPrevious ? nativeIndex - 1 : nativeIndex,
                    hasNext ? nativeIndex + 1 : nativeIndex);
            index = hasPrevious ? 1 : 0;
        } else {
            int bracketIndex = bracketIndex(sorted, relativeSec);
            reference = subset(sorted, bracketIndex, bracketIndex + 1);
            index = 0;
        }
        com.runisys.orbit.spacevisibility.domain.geometry.Vector3 differenced =
                differenceVelocity(reference, index, launchJ2000Sec);
        return differenced == null ? null : differenced;
    }

    /** 定位 relativeSec 命中的原生采样点下标（±1e-9 秒容差）；无命中返回 -1。 */
    private static int nativePointIndex(List<OrbitCalculator.BallisticPoint> sorted, double relativeSec) {
        for (int i = 0; i < sorted.size(); i++) {
            if (Math.abs(sorted.get(i).tSec - relativeSec) <= COVERAGE_TOLERANCE_SEC) {
                return i;
            }
        }
        return -1;
    }

    /** 定位 relativeSec 所在区间的左端点索引；早于首点归 0，晚于末点归倒数第二点。 */
    private static int bracketIndex(List<OrbitCalculator.BallisticPoint> sorted, double relativeSec) {
        for (int i = 0; i < sorted.size() - 1; i++) {
            if (relativeSec <= sorted.get(i + 1).tSec + COVERAGE_TOLERANCE_SEC) {
                return i;
            }
        }
        return sorted.size() - 2;
    }

    /** 复制闭区间 [from, to] 的原生采样点引用（浅拷贝列表，点对象不复制）。 */
    private static List<OrbitCalculator.BallisticPoint> subset(List<OrbitCalculator.BallisticPoint> sorted,
                                                               int from, int to) {
        return sorted.subList(from, to + 1);
    }

    /** 旧弹道 Vector3（公开 x/y/z 字段）转领域不可变向量。 */
    private static Vector3 toDomainVector(OrbitCalculator.Vector3 legacy) {
        return new Vector3(legacy.x, legacy.y, legacy.z);
    }

    /** 弹道目标在单时刻的状态：原弹道 EME2000 口径位置与惯性速度（米、米/秒）。 */
    public static final class MissileState {
        private final Vector3 positionEci;
        private final Vector3 velocityEci;

        private MissileState(Vector3 positionEci, Vector3 velocityEci) {
            this.positionEci = positionEci;
            this.velocityEci = velocityEci;
        }

        /** @return 原弹道 EME2000 位置（米）。 */
        public Vector3 getPositionEci() {
            return positionEci;
        }

        /** @return 原弹道 EME2000 惯性速度（米/秒）；速度列缺失且无参考点可差分时为 null。 */
        public Vector3 getVelocityEci() {
            return velocityEci;
        }
    }
}
