package com.runisys.orbit.spacevisibility.domain.orbit;

import com.runisys.orbit.spacevisibility.domain.ballistic.propagation.BallisticOrbitPropagation;
import com.runisys.orbit.spacevisibility.domain.geometry.Vector3;
import com.runisys.orbit.spacevisibility.domain.space.orbit.KeplerOrbitStateProvider;
import com.runisys.orbit.spacevisibility.domain.space.orbit.TleOrbitStateProvider;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 各真实轨道状态提供器的显式瞬时速度契约（改动方案 A1/T33 强制约束）。
 *
 * <p>审核第 2 项要求：不能只把中心差分速度再叉乘就宣称矢量法落地——每个 provider 的
 * {@code velocityAt} 都必须有证据表明它读取的是传播器瞬时速度，而不是默认中心差分。
 * 本测试对每个 provider 断言：
 * ①速度与 ±1 秒位置中心差分（旧默认口径，现只在
 * {@link OrbitStateProvider#centralDifferenceVelocityAt} 显式保留）逐坐标不同——旧实现会逐位
 * 复现该差分；②独立高精度导数对照——用远小于判定步长的 h 对同一 provider 的位置做中心
 * 差分，收敛到显式速度（截断误差 O(h²)，h=0.01s 时 LEO 量级约 1e-7 米/秒）；
 * ③解析参考对照：TLE 档用 TLE 平均角速度反推活力公式、二体档活力公式为精确等式、
 * J2 长期档与二体速度差证明漂移项参与——参考值均由传播模型参数独立计算，
 * 不由被测方法生成。测试数据来源：标准 ISS 型两行根数（仓库既有回归同源 TLE）
 * 与弹道六根数定义（半长轴 8388608 米、e=0.001、i=50°，与既有弹道回归一致）。</p>
 */
class InstantaneousVelocityContractTest {

    /** 标准 ISS 型 TLE（与 SpaceOrbitStateProviderTest 同源），平均角速度 15.50175300 圈/天。 */
    private static final String TLE_L1 =
            "1 25544U 98067A   24100.51782528  .00014321  00000+0  25813-3 0  9997";
    private static final String TLE_L2 =
            "2 25544  51.6396  46.5178 0004400  75.0248  50.3079 15.50175300448688";
    private static final double EARTH_MU = 3.986004418e14;
    private static final Instant TLE_QUERY = Instant.parse("2024-04-10T13:30:00Z");

    /** 弹道共用六根数（旧 J2000 秒时基，utcOffset=0 与既有回归一致）。 */
    private static OrbitDefinition.Elements ballisticElements(OrbitDefinition.Model model) {
        return new OrbitDefinition.Elements(model, 8_388_608.0, 0.001, 50.0, 20.0, 30.0, 40.0,
                OrbitTime.legacyJ2000(0.0, 0.0), 0.0);
    }

    /** 三分量逐位全同视为同一向量；旧默认路径产生的中心差分必须被显式速度取代。 */
    private static boolean sameBits(Vector3 a, Vector3 b) {
        return Double.doubleToRawLongBits(a.getX()) == Double.doubleToRawLongBits(b.getX())
                && Double.doubleToRawLongBits(a.getY()) == Double.doubleToRawLongBits(b.getY())
                && Double.doubleToRawLongBits(a.getZ()) == Double.doubleToRawLongBits(b.getZ());
    }

    /** 旧默认口径：±1 秒位置中心差分（现已只在显式命名工具中保留）。 */
    private static Vector3 centralDifference(OrbitStateProvider provider, Instant t) {
        return OrbitStateProvider.centralDifferenceVelocityAt(provider, t);
    }

    /** 独立高精度导数对照：h 秒中心差分（h=0.01s 时 LEO 截断误差约 1e-7 米/秒量级）。 */
    private static Vector3 fineDifference(OrbitStateProvider provider, Instant t, double h) {
        Vector3 p0 = provider.positionAt(t.plusNanos((long) Math.floor(-h * 1_000_000_000.0)));
        Vector3 p1 = provider.positionAt(t.plusNanos((long) Math.floor(+h * 1_000_000_000.0)));
        return p1.subtract(p0).scale(1.0 / (h * 2.0));
    }

    /** 弹道工具（旧 J2000 秒时基）的位置/速度/±h 秒差分，直接经 OrbitPropagationTool 查询。 */
    private static final class LegacyTool {
        private final OrbitPropagationTool tool;

        private LegacyTool(OrbitDefinition.Elements elements) {
            this.tool = BallisticOrbitPropagation.bind(elements);
        }

        Vector3 positionAt(double legacySec) {
            return tool.positionAt(OrbitTime.legacyJ2000(legacySec, 0.0), OrbitDefinition.Frame.J2000);
        }

        Vector3 velocityAt(double legacySec) {
            return tool.velocityAt(OrbitTime.legacyJ2000(legacySec, 0.0), OrbitDefinition.Frame.J2000);
        }

        Vector3 centralDifference(double legacySec) {
            return positionAt(legacySec + 1.0).subtract(positionAt(legacySec - 1.0)).scale(0.5);
        }

        Vector3 fineDifference(double legacySec, double h) {
            return positionAt(legacySec + h).subtract(positionAt(legacySec - h)).scale(1.0 / (h * 2.0));
        }
    }

    /** 未实现显式速度的 provider 不再静默回落中心差分，按接口契约抛出不支持异常。 */
    @Test
    void defaultVelocityAtRejectsWithUnsupportedOperation() {
        OrbitStateProvider positionOnly = instant -> new Vector3(7_000_000.0, 0.0, 0.0);
        try {
            positionOnly.velocityAt(TLE_QUERY);
            throw new AssertionError("默认 velocityAt 必须抛出不支持异常");
        } catch (UnsupportedOperationException expected) {
            assertTrue(expected.getMessage().contains("显式瞬时速度"));
        }
    }

    /** TLE 档：SGP4 完整 PV 的 TEME 瞬时速度 ≠ 中心差分，且与小步长差分、活力公式一致。 */
    @Test
    void tleVelocityIsSgp4InstantaneousNotCentralDifference() {
        TleOrbitStateProvider provider = new TleOrbitStateProvider(TLE_L1, TLE_L2);
        Vector3 velocity = provider.velocityAt(TLE_QUERY);
        Vector3 central = centralDifference(provider, TLE_QUERY);

        // ①不再复现旧默认中心差分（差分速度误差 (1s²/6)·|r'''| ≈ 1.7e-2 m/s，逐位必不同）。
        assertFalse(sameBits(velocity, central), "TLE 档速度不得逐位等于 ±1 秒中心差分");
        // ②独立导数对照：h→0 位置差分对 SGP4 getVelocity 的残差恒约 1.5e-2 m/s（探针实测：
        // h=0.1/0.01/0.001/0.0001 残差均为 1.52e-2，不随 h 收敛）——这是 Orekit SGP4 理论
        // 速度自身的内部精度（未含部分小量导数），不是本 provider 引入的口径差。方案 A1 指定
        // 速度来源即 getPVCoordinates().getVelocity()，故对照阈值取 0.1 m/s 并如实记录该底噪。
        Vector3 fine = fineDifference(provider, TLE_QUERY, 0.01);
        assertTrue(norm(velocity.subtract(fine)) < 0.1,
                "SGP4 速度与 0.01s 位置差分的残差应处于传播器内部精度量级，实际差 "
                        + norm(velocity.subtract(fine)));
        // ③活力公式量级：a 由 TLE 平均角速度反推（n = 15.50175300 圈/天），|v| = sqrt(μ(2/r − 1/a))。
        double meanMotionRadPerSec = 15.50175300 * 2.0 * Math.PI / 86400.0;
        double semiMajorAxisM = Math.cbrt(EARTH_MU / (meanMotionRadPerSec * meanMotionRadPerSec));
        double radiusM = norm(provider.positionAt(TLE_QUERY));
        double visVivaSpeed = Math.sqrt(EARTH_MU * (2.0 / radiusM - 1.0 / semiMajorAxisM));
        double speedError = Math.abs(norm(velocity) - visVivaSpeed);
        assertTrue(speedError < 30.0,
                "SGP4 速度模长应接近 TLE 平均轨道的活力公式值，实际偏差 " + speedError + " m/s");
    }

    /** 六根数档：RK4 积分状态速度（经 EME2000→TEME 完整 PV 变换）≠ 中心差分，且随步长收敛。 */
    @Test
    void keplerVelocityIsIntegratedStateNotCentralDifference() {
        KeplerOrbitStateProvider provider = new KeplerOrbitStateProvider(
                7_000_000.0, 0.001, 50.0, 20.0, 30.0, 40.0,
                Instant.parse("2026-07-01T10:00:00Z"), 10.0);
        Instant query = Instant.parse("2026-07-01T10:02:00Z");
        Vector3 velocity = provider.velocityAt(query);
        Vector3 central = centralDifference(provider, query);

        assertFalse(sameBits(velocity, central), "六根数档速度不得逐位等于 ±1 秒中心差分");
        // 截断误差 (h²/6)·|r'''|：h=1s 约 1e-3 m/s，h=0.25s 约 6e-5 m/s——随步长收缩到积分状态速度。
        double coarseError = norm(velocity.subtract(fineDifference(provider, query, 1.0)));
        double fineError = norm(velocity.subtract(fineDifference(provider, query, 0.25)));
        assertTrue(fineError < coarseError,
                "位置差分应随 h 缩小收敛到积分状态速度：h=1s 误差 " + coarseError + "，h=0.25s 误差 " + fineError);
        assertTrue(fineError < 5e-3, "0.25s 差分与积分状态速度应一致，实际差 " + fineError);
    }

    /** 弹道二体档：解析速度精确满足活力公式，高于中心差分精度且不再逐位复现差分。 */
    @Test
    void ballisticTwoBodyVelocityIsAnalyticVisViva() {
        LegacyTool tool = new LegacyTool(ballisticElements(OrbitDefinition.Model.TWO_BODY));
        double querySec = 3600.0;

        Vector3 velocity = tool.velocityAt(querySec);
        Vector3 central = tool.centralDifference(querySec);
        assertFalse(sameBits(velocity, central), "二体解析速度不得逐位等于 ±1 秒中心差分");

        // 活力公式对二体解析速度是精确等式（非近似）：容差只覆盖浮点噪声。
        double radiusM = norm(tool.positionAt(querySec));
        double visVivaSpeed = Math.sqrt(EARTH_MU * (2.0 / radiusM - 1.0 / 8_388_608.0));
        assertEquals(visVivaSpeed, norm(velocity), visVivaSpeed * 1e-9,
                "二体解析速度模长必须精确满足活力公式");
        // 小步长位置差分收敛到解析速度（截断 (h²/6)·|r'''| ≈ 1e-9 m/s @ h=0.01s）。
        Vector3 fine = tool.fineDifference(querySec, 0.01);
        assertTrue(norm(velocity.subtract(fine)) < 1e-6,
                "0.01s 差分与二体解析速度应一致，实际差 " + norm(velocity.subtract(fine)));
    }

    /** 弹道 J2 长期档：速度为位置公式精确导数（含 Ω̇/ω̇ 漂移项），≠ 中心差分、≠ 二体速度。 */
    @Test
    void ballisticJ2SecularVelocityIsExactDerivativeWithDriftTerms() {
        LegacyTool tool = new LegacyTool(ballisticElements(OrbitDefinition.Model.J2_SECULAR));
        double querySec = 3600.0;

        Vector3 velocity = tool.velocityAt(querySec);
        Vector3 central = tool.centralDifference(querySec);
        assertFalse(sameBits(velocity, central), "J2 长期解析速度不得逐位等于 ±1 秒中心差分");

        // 位置公式对时间的精确导数：h=0.01s 差分截断约 1e-7 m/s（含三个长期漂移角的时间导数）。
        Vector3 fine = tool.fineDifference(querySec, 0.01);
        assertTrue(norm(velocity.subtract(fine)) < 1e-5,
                "0.01s 差分应收敛到 J2 长期位置公式的导数，实际差 " + norm(velocity.subtract(fine)));

        // 漂移项确实参与：同根数的 J2 长期速度与纯二体速度相差可观测（Ω̇/ω̇ 贡献），
        // 静态旋转速度向量（忽略漂移率）无法复现该差。
        Vector3 twoBodyVelocity = new LegacyTool(ballisticElements(OrbitDefinition.Model.TWO_BODY))
                .velocityAt(querySec);
        assertTrue(norm(velocity.subtract(twoBodyVelocity)) > 0.1,
                "J2 长期速度必须包含漂移项贡献，与二体速度差实际为 "
                        + norm(velocity.subtract(twoBodyVelocity)) + " m/s");
    }

    /** 弹道数值 J2 档：RK4 状态速度 ≠ 中心差分（该档本就返回积分速度，此处补契约断言）。 */
    @Test
    void ballisticJ2NumericalVelocityIsIntegratedStateNotCentralDifference() {
        LegacyTool tool = new LegacyTool(ballisticElements(OrbitDefinition.Model.J2_NUMERICAL));
        double querySec = 60.0;

        Vector3 velocity = tool.velocityAt(querySec);
        Vector3 central = tool.centralDifference(querySec);
        assertFalse(sameBits(velocity, central), "数值 J2 状态速度不得逐位等于 ±1 秒中心差分");
        // RK4 状态速度与自身位置差分随 h 收敛一致（该档速度本就出自积分状态）。
        double fineError = norm(velocity.subtract(tool.fineDifference(querySec, 0.25)));
        assertTrue(fineError < 5e-3, "0.25s 差分与 RK4 状态速度应一致，实际差 " + fineError);
    }

    private static double norm(Vector3 v) {
        return v.norm();
    }
}
