package com.runisys.orbit.spacevisibility.domain.ballistic.propagation;

import com.runisys.orbit.spacevisibility.domain.ballistic.trajectory.TargetTrajectoryFitter;
import com.runisys.orbit.spacevisibility.domain.ballistic.visibility.OrbitCalculator;
import com.runisys.orbit.spacevisibility.domain.geometry.Vector3;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * D04 拟合区间外外推底座统一等价对照：Orekit 解析开普勒（{@link TwoBodyKeplerExtrapolation}）
 * 对照 fitter-state.csv 冻结的 T10 原版工具二体 RK4 位模式（26 条，覆盖 1e-5 秒不传播阈值
 * 两侧、1 秒节点、重复/反向/非整步，最大 |dt|=125.375 秒）。
 *
 * <p>判据（D04 精度级"不劣于"+ 状态级上限）：同 μ（3.986004418e14，决策点 3.1）下两套二体
 * 实现数学等价，差异仅允许为 RK4 步进截断误差与浮点取整路径级；本用例以 1e-9 相对差为
 * 断言上限（与 D02 状态级判据同量级，实测预计 1e-13 上下），并在输出中记录实测最大差供
 * 台账登记。拟合路径锁用例进一步证明：拟合输出区间外点逐位等于新引擎从端点锚状态的外推
 * 结果，且原始时刻严格回填源样本（硬约束回填行为不变）。</p>
 */
class TwoBodyKeplerExtrapolationEquivalenceTest {

    /** D04 状态级等价上限：与 D02 采用的 1e-9 相对差同量级（实测远小于该上限）。 */
    private static final double RELATIVE_TOLERANCE = 1e-9;

    /** 对照冻结基准逐行求值：短间隔行为逐位一致，其余行 PV 相对差不超过状态级上限并记录实测值。 */
    @Test
    void 区间外外推对照fitterState冻结RK4基准在状态级判据内() throws Exception {
        List<String> lines = Files.readAllLines(
                Paths.get("..", "test-data", "baseline", "ballistic-propagation", "fitter-state.csv"),
                StandardCharsets.UTF_8);
        assertEquals(27, lines.size(), "fitter-state.csv 冻结基准应为表头+26条，出现行数漂移说明基准被意外改动");

        int propagatedRows = 0;
        int shortIntervalRows = 0;
        double maxPositionAbs = 0.0;
        double maxPositionRel = 0.0;
        double maxVelocityAbs = 0.0;
        double maxVelocityRel = 0.0;
        for (String line : lines.subList(1, lines.size())) {
            String[] row = line.split(",");
            Vector3 initialPosition = new Vector3(number(row, 1), number(row, 2), number(row, 3));
            Vector3 initialVelocity = new Vector3(number(row, 4), number(row, 5), number(row, 6));
            double dt = number(row, 7);
            BallisticCartesianPropagation.State initial =
                    new BallisticCartesianPropagation.State(initialPosition, initialVelocity);
            BallisticCartesianPropagation.State golden = new BallisticCartesianPropagation.State(
                    new Vector3(number(row, 8), number(row, 9), number(row, 10)),
                    new Vector3(number(row, 11), number(row, 12), number(row, 13)));
            BallisticCartesianPropagation.State actual = TwoBodyKeplerExtrapolation.propagateRelative(initial, dt);

            if (Math.abs(dt) <= 1e-5) {
                // 短间隔不传播阈值两侧：原样返回初始对象，与冻结基准逐位一致（含 -0.0）。
                shortIntervalRows++;
                assertBits(golden.r.getX(), actual.r.getX());
                assertBits(golden.r.getY(), actual.r.getY());
                assertBits(golden.r.getZ(), actual.r.getZ());
                assertBits(golden.v.getX(), actual.v.getX());
                assertBits(golden.v.getY(), actual.v.getY());
                assertBits(golden.v.getZ(), actual.v.getZ());
                continue;
            }
            propagatedRows++;
            maxPositionAbs = Math.max(maxPositionAbs, delta(golden.r, actual.r));
            maxVelocityAbs = Math.max(maxVelocityAbs, delta(golden.v, actual.v));
            maxPositionRel = Math.max(maxPositionRel, delta(golden.r, actual.r) / golden.r.norm());
            maxVelocityRel = Math.max(maxVelocityRel, delta(golden.v, actual.v) / golden.v.norm());
        }
        assertTrue(shortIntervalRows >= 4, "1e-5 秒阈值两侧的冻结样例应至少覆盖正负两侧与零，实际=" + shortIntervalRows);
        // 实测分布：26 条中 8 条落在本轮阈值内（含重复 dt 的两条基准样例），18 条参与传播对照。
        assertTrue(propagatedRows >= 18, "参与传播对照的冻结样例应占大多数，实际=" + propagatedRows);
        assertTrue(maxPositionRel <= RELATIVE_TOLERANCE,
                "位置相对差 " + maxPositionRel + " 超过状态级上限 " + RELATIVE_TOLERANCE);
        assertTrue(maxVelocityRel <= RELATIVE_TOLERANCE,
                "速度相对差 " + maxVelocityRel + " 超过状态级上限 " + RELATIVE_TOLERANCE);
        System.out.println("D04 fitter extrapolation equivalence: 26 golden rows (propagated=" + propagatedRows
                + ", shortInterval=" + shortIntervalRows + "); maxAbs p=" + maxPositionAbs
                + " m, v=" + maxVelocityAbs + " m/s; maxRel p=" + maxPositionRel
                + ", v=" + maxVelocityRel + " (tolerance " + RELATIVE_TOLERANCE + ")");
    }

    /** 非有限 dt、空状态与短间隔返回初始对象的合同与原引擎逐字一致（只换引擎不换错误合同）。 */
    @Test
    void 错误合同与短间隔阈值保持原引擎行为() {
        BallisticCartesianPropagation.State state = new BallisticCartesianPropagation.State(
                new Vector3(7000000.0, 0.0, 0.0), new Vector3(0.0, 7500.0, 0.0));

        assertSame(state, TwoBodyKeplerExtrapolation.propagateRelative(state, 0.0),
                "零间隔必须原样返回初始对象");
        assertSame(state, TwoBodyKeplerExtrapolation.propagateRelative(state, 1e-5),
                "1e-5 秒阈值上不得传播");
        assertSame(state, TwoBodyKeplerExtrapolation.propagateRelative(state, -1e-5),
                "1e-5 秒阈值下不得传播");

        IllegalArgumentException nanDt = assertThrows(IllegalArgumentException.class,
                () -> TwoBodyKeplerExtrapolation.propagateRelative(state, Double.NaN));
        assertEquals("二体RK4外推时间间隔无效，dt=NaN 秒。", nanDt.getMessage());
        IllegalArgumentException infiniteDt = assertThrows(IllegalArgumentException.class,
                () -> TwoBodyKeplerExtrapolation.propagateRelative(state, Double.POSITIVE_INFINITY));
        assertEquals("二体RK4外推时间间隔无效，dt=Infinity 秒。", infiniteDt.getMessage());

        IllegalStateException nullState = assertThrows(IllegalStateException.class,
                () -> TwoBodyKeplerExtrapolation.propagateRelative(null, 10.0));
        assertEquals("二体RK4外推初始状态为空，无法继续弹道外推。dt=10.000000 秒。", nullState.getMessage());

        BallisticCartesianPropagation.State tinyRadius = new BallisticCartesianPropagation.State(
                new Vector3(0.5, 0.0, 0.0), new Vector3(0.0, 7500.0, 0.0));
        IllegalStateException tiny = assertThrows(IllegalStateException.class,
                () -> TwoBodyKeplerExtrapolation.propagateRelative(tinyRadius, 10.0));
        assertTrue(tiny.getMessage().startsWith("二体RK4外推初始状态位置半径过小"),
                "半径过小错误文本应与原引擎一致：" + tiny.getMessage());
    }

    /**
     * 拟合路径锁：观测间隔超过端点速度拟合的 120 秒参与范围时端点锚状态即原始样本状态，
     * 据此从外部可精确复算区间外输出——拟合输出的区间外点必须逐位等于
     * {@link TwoBodyKeplerExtrapolation} 从端点锚状态按 dt 原值的外推结果，
     * 且命中观测时刻的输出严格回填源样本位置（原始点硬约束回填不变）。
     */
    @Test
    void 拟合输出区间外点逐位等于新引擎从端点锚状态外推() {
        // 干净二体状态构造两个相距 200 秒（>120 秒拟合参与上限）的观测样本。
        Vector3 r0 = new Vector3(7000000.0, 0.0, 0.0);
        Vector3 v0 = new Vector3(0.0, 7500.0, 0.0);
        BallisticCartesianPropagation.State initial = new BallisticCartesianPropagation.State(r0, v0);
        BallisticCartesianPropagation.State full = BallisticCartesianPropagation.propagateRelative(initial, 200.0);

        List<TargetTrajectoryFitter.TrajectorySample> samples =
                new java.util.ArrayList<TargetTrajectoryFitter.TrajectorySample>();
        samples.add(sample(0.0, r0, v0));
        samples.add(sample(200.0, full.r, full.v));

        TargetTrajectoryFitter.FittedTrajectory trajectory =
                TargetTrajectoryFitter.fitSamples(samples, 5.0, -60.0, 260.0);

        int headPoints = 0;
        int tailPoints = 0;
        int originalPoints = 0;
        for (TargetTrajectoryFitter.FittedPoint point : trajectory.points) {
            double t = point.absoluteTimeSec;
            if (Math.abs(t) <= 1e-5) {
                // 命中原始观测时刻：严格回填源样本（原始点硬约束）。
                originalPoints++;
                assertTrue(point.original, "原始观测时刻必须保留 original 标记");
                assertBits(r0.getX(), point.positionEciM.x);
                assertBits(r0.getY(), point.positionEciM.y);
                assertBits(r0.getZ(), point.positionEciM.z);
                continue;
            }
            if (Math.abs(t - 200.0) <= 1e-5) {
                originalPoints++;
                assertTrue(point.original, "原始观测时刻必须保留 original 标记");
                assertBits(full.r.getX(), point.positionEciM.x);
                assertBits(full.r.getY(), point.positionEciM.y);
                assertBits(full.r.getZ(), point.positionEciM.z);
                continue;
            }
            if (t < -1e-5) {
                // 首点前：从首端点锚状态按 dt 原值外推，逐位等于新引擎。
                headPoints++;
                BallisticCartesianPropagation.State expected =
                        TwoBodyKeplerExtrapolation.propagateRelative(initial, t - 0.0);
                assertBits(expected.r.getX(), point.positionEciM.x);
                assertBits(expected.r.getY(), point.positionEciM.y);
                assertBits(expected.r.getZ(), point.positionEciM.z);
                assertBits(expected.v.getX(), point.velocityEciMs.x);
                assertBits(expected.v.getY(), point.velocityEciMs.y);
                assertBits(expected.v.getZ(), point.velocityEciMs.z);
            } else if (t > 200.0 + 1e-5) {
                // 末点后：从未端点锚状态按 dt 原值外推，逐位等于新引擎。
                tailPoints++;
                BallisticCartesianPropagation.State expected =
                        TwoBodyKeplerExtrapolation.propagateRelative(
                                new BallisticCartesianPropagation.State(full.r, full.v), t - 200.0);
                assertBits(expected.r.getX(), point.positionEciM.x);
                assertBits(expected.r.getY(), point.positionEciM.y);
                assertBits(expected.r.getZ(), point.positionEciM.z);
                assertBits(expected.v.getX(), point.velocityEciMs.x);
                assertBits(expected.v.getY(), point.velocityEciMs.y);
                assertBits(expected.v.getZ(), point.velocityEciMs.z);
            } else {
                // 区间内：仍为 Hermite 插值/回填分支（形状与容差由 TargetTrajectoryFitterInterpolationTest 锁定），
                // 不进入动力学外推分支，此处不做额外断言。
            }
        }
        assertTrue(headPoints >= 10, "首点前应有完整外推输出段，实际=" + headPoints);
        assertTrue(tailPoints >= 10, "末点后应有完整外推输出段，实际=" + tailPoints);
        assertEquals(2, originalPoints, "两个观测时刻均应严格回填");
    }

    /** 冻结基准十六进制浮点直接按 double 语义恢复（含 -0.0 与非规约位）。 */
    private static double number(String[] row, int index) {
        return Double.parseDouble(row[index]);
    }

    /** 逐位断言：D04 拟合路径要求与引擎输出完全同位，不允许任何静默容差。 */
    private static void assertBits(double expected, double actual) {
        assertEquals(Double.doubleToRawLongBits(expected), Double.doubleToRawLongBits(actual),
                "期望逐位一致：" + expected + " vs " + actual);
    }

    /** 逐分量绝对差的最大值。 */
    private static double delta(Vector3 expected, Vector3 actual) {
        return Math.max(
                Math.max(Math.abs(expected.getX() - actual.getX()), Math.abs(expected.getY() - actual.getY())),
                Math.abs(expected.getZ() - actual.getZ()));
    }

    /** 构造带显式速度的观测样本（原 fitSamples 入参形态）。 */
    private static TargetTrajectoryFitter.TrajectorySample sample(double timeSec, Vector3 position, Vector3 velocity) {
        TargetTrajectoryFitter.TrajectorySample sample = new TargetTrajectoryFitter.TrajectorySample();
        sample.targetId = "T-D04";
        sample.absoluteTimeSec = timeSec;
        sample.positionEciM = new OrbitCalculator.Vector3(position.getX(), position.getY(), position.getZ());
        sample.velocityEciMs = new OrbitCalculator.Vector3(velocity.getX(), velocity.getY(), velocity.getZ());
        sample.accelerationEciMs2 = new OrbitCalculator.Vector3(0.0, 0.0, 0.0);
        sample.targetInfo = new TargetTrajectoryFitter.TargetInfo();
        sample.originalConstraint = true;
        return sample;
    }
}
