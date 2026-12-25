package com.runisys.orbit.spacevisibility.domain.ballistic.visibility;

import com.runisys.orbit.spacevisibility.domain.ballistic.visibility.BallisticInstantState.MissileState;
import com.runisys.orbit.spacevisibility.domain.geometry.Vector3;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 弹道目标单时刻状态查询（B1/T36）领域用例。
 *
 * <p>验收：覆盖判定（±1e-9 容差）、原生采样点命中（位置=该点 ECEF 按绝对时刻重旋转）、
 * 区间插值点（ECEF 线性插值后重旋转）、A1/T33 速度矩阵（速度列优先、缺列回退相邻点差分、
 * 单样本速度缺失为 null）。期望值均取自同一政策源（{@code OrbitCalculator} 公开入口与
 * 扫描链同款差分），验证的是"选点与口径"，不重复推导帧变换。</p>
 */
class BallisticInstantStateTest {

    /** 构造一个带 ECEF 位置与速度列的弹道点。 */
    private static OrbitCalculator.BallisticPoint point(double tSec,
                                                        double x, double y, double z,
                                                        double vx, double vy, double vz) {
        OrbitCalculator.BallisticPoint point = new OrbitCalculator.BallisticPoint();
        point.tSec = tSec;
        point.ecefX = x;
        point.ecefY = y;
        point.ecefZ = z;
        point.ecefVx = vx;
        point.ecefVy = vy;
        point.ecefVz = vz;
        return point;
    }

    /** 三个相邻采样点（间隔 1 秒，含速度列），发射时刻为 J2000 零点。 */
    private List<OrbitCalculator.BallisticPoint> threePoints() {
        return Arrays.asList(
                point(0.0, 6_378_137.0, 0.0, 0.0, 0.0, 100.0, 0.0),
                point(1.0, 6_378_137.0, 100.0, 0.0, 0.0, 120.0, 0.0),
                point(2.0, 6_378_137.0, 300.0, 0.0, 0.0, 200.0, 0.0));
    }

    /** 原生采样点命中：位置与速度列口径逐位一致。 */
    @Test
    void 原生采样点命中与速度列() {
        double launch = 0.0;
        double query = 1.0;
        MissileState state = BallisticInstantState.stateAt(threePoints(), launch, query);
        assertNotNull(state);
        OrbitCalculator.Vector3 expectedPosition =
                OrbitCalculator.ballisticPointToEciAtTime(threePoints().get(1), query);
        assertEquals(expectedPosition.x, state.getPositionEci().getX(), 1.0e-6);
        assertEquals(expectedPosition.y, state.getPositionEci().getY(), 1.0e-6);
        assertEquals(expectedPosition.z, state.getPositionEci().getZ(), 1.0e-6);
        // 速度列路径：与扫描链 velocityFromTrajectoryColumns 同一公式（旋转 + ω×r）。
        Vector3 expectedVelocity = BallisticLaunchSearch.velocityFromTrajectoryColumns(
                threePoints().get(1), query);
        assertEquals(expectedVelocity.getX(), state.getVelocityEci().getX(), 1.0e-9);
        assertEquals(expectedVelocity.getY(), state.getVelocityEci().getY(), 1.0e-9);
        assertEquals(expectedVelocity.getZ(), state.getVelocityEci().getZ(), 1.0e-9);
    }

    /** 区间插值点：ECEF 线性插值后按查询时刻重旋转；差分取区间端点。 */
    @Test
    void 区间插值点位置与差分速度() {
        double launch = 0.0;
        double query = 1.5;
        MissileState state = BallisticInstantState.stateAt(threePoints(), launch, query);
        assertNotNull(state);
        // 期望位置：t=1.5 的插值点（ECEF lerp）按绝对时刻 1.5 重旋转。
        List<OrbitCalculator.BallisticPoint> sorted = threePoints();
        OrbitCalculator.BallisticPoint expected = new OrbitCalculator.BallisticPoint();
        expected.tSec = 1.5;
        expected.ecefX = 6_378_137.0;
        expected.ecefY = 200.0;
        expected.ecefZ = 0.0;
        expected.ecefVx = 0.0;
        expected.ecefVy = 160.0;
        expected.ecefVz = 0.0;
        OrbitCalculator.Vector3 expectedPosition = OrbitCalculator.ballisticPointToEciAtTime(expected, query);
        assertEquals(expectedPosition.x, state.getPositionEci().getX(), 1.0e-6);
        assertEquals(expectedPosition.y, state.getPositionEci().getY(), 1.0e-6);
        assertEquals(expectedPosition.z, state.getPositionEci().getZ(), 1.0e-6);
        // 差分速度：区间 [1.0, 2.0] 端点前向差分（速度列全零使列路径失效才走差分）。
        List<OrbitCalculator.BallisticPoint> noColumns = Arrays.asList(
                point(0.0, 6_378_137.0, 0.0, 0.0, 0.0, 0.0, 0.0),
                point(1.0, 6_378_137.0, 100.0, 0.0, 0.0, 0.0, 0.0),
                point(2.0, 6_378_137.0, 300.0, 0.0, 0.0, 0.0, 0.0));
        MissileState differenced = BallisticInstantState.stateAt(noColumns, launch, 1.5);
        assertNotNull(differenced);
        OrbitCalculator.Vector3 before =
                OrbitCalculator.ballisticPointToEciAtTime(noColumns.get(1), 1.0);
        OrbitCalculator.Vector3 after =
                OrbitCalculator.ballisticPointToEciAtTime(noColumns.get(2), 2.0);
        assertEquals((after.x - before.x) / 1.0, differenced.getVelocityEci().getX(), 1.0e-6);
        assertEquals((after.y - before.y) / 1.0, differenced.getVelocityEci().getY(), 1.0e-6);
        assertEquals((after.z - before.z) / 1.0, differenced.getVelocityEci().getZ(), 1.0e-6);
    }

    /** 覆盖判定：端点容差内命中，超出范围返回 null；发射时刻平移同步生效。 */
    @Test
    void 覆盖判定与发射时刻平移() {
        List<OrbitCalculator.BallisticPoint> points = threePoints();
        assertNotNull(BallisticInstantState.stateAt(points, 0.0, 0.0));
        assertNotNull(BallisticInstantState.stateAt(points, 0.0, 2.0 + 9.9e-10));
        assertNull(BallisticInstantState.stateAt(points, 0.0, 2.1));
        assertNull(BallisticInstantState.stateAt(points, 0.0, -0.1));
        // 发射时刻平移 100 秒：查询窗口整体后移（绝对时刻 102 = 相对 2 秒仍在覆盖内）。
        assertNotNull(BallisticInstantState.stateAt(points, 100.0, 102.0));
        assertNull(BallisticInstantState.stateAt(points, 100.0, 99.9));
    }

    /** 单样本轨迹：速度列缺失且无参考点可差分时速度为 null（判不可见口径）。 */
    @Test
    void 单样本无参考点速度缺失() {
        List<OrbitCalculator.BallisticPoint> single = new ArrayList<OrbitCalculator.BallisticPoint>();
        single.add(point(0.0, 6_378_137.0, 0.0, 0.0, 0.0, 0.0, 0.0));
        MissileState state = BallisticInstantState.stateAt(single, 0.0, 0.0);
        assertNotNull(state);
        assertNull(state.getVelocityEci());
    }

    /** 乱序输入：查询按排序后的时间轴命中（与扫描链 sortedBallistic 同一排序）。 */
    @Test
    void 乱序输入按时间轴命中() {
        List<OrbitCalculator.BallisticPoint> shuffled = Arrays.asList(
                point(2.0, 6_378_137.0, 300.0, 0.0, 0.0, 200.0, 0.0),
                point(0.0, 6_378_137.0, 0.0, 0.0, 0.0, 100.0, 0.0),
                point(1.0, 6_378_137.0, 100.0, 0.0, 0.0, 120.0, 0.0));
        MissileState state = BallisticInstantState.stateAt(shuffled, 0.0, 1.0);
        assertNotNull(state);
        OrbitCalculator.Vector3 expected =
                OrbitCalculator.ballisticPointToEciAtTime(shuffled.get(2), 1.0);
        assertEquals(expected.y, state.getPositionEci().getY(), 1.0e-6);
    }
}
