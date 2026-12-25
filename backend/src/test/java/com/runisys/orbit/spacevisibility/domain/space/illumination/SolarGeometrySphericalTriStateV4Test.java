package com.runisys.orbit.spacevisibility.domain.space.illumination;

import com.runisys.orbit.spacevisibility.domain.geometry.Vector3;
import com.runisys.orbit.spacevisibility.domain.payload.PayloadConstraint;
import com.runisys.orbit.spacevisibility.domain.payload.PayloadType;
import com.runisys.orbit.spacevisibility.domain.payload.StandardPayloads;
import com.runisys.orbit.spacevisibility.domain.space.visibility.PayloadVisibilityEvaluator;
import com.runisys.orbit.spacevisibility.domain.space.visibility.VisibilitySample;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A3/T35 球面三态地影模型的 V4 一致性验收（文档对齐改动方案第 5 节 V4）。
 *
 * <p>模型元数据：太阳视半径 γ = 16′ = 0.26666…°（内部常量），地球半径 Re = 6 378 137 m
 * （WGS84 赤道半径，{@link SolarGeometry#ILLUMINATION_EARTH_RADIUS_M} 元数据常量）。</p>
 *
 * <p>按 V4 要求用<b>两类非同源参考</b>核对生产分类：</p>
 * <ul>
 * <li>参考①（随机 1000 样本）：<b>独立几何求交/圆盘重叠距离判别</b>——中心角距用
 *     {@code atan2(|ŝ×n̂|, ŝ·n̂)}（生产用 acos(clamp(ŝ·n̂))），地球视盘角半径用
 *     {@code atan(Re/√(|P|²−Re²))}（生产用 asin(min(1,Re/|P|))），分支按“圆盘重叠/内含”
 *     几何谓词书写；与本测试之外的生产分类函数不共享任何代码。</li>
 * <li>参考②（已知解析边界样本）：几何按解析构造（|P|=2Re 时 β=asin(1/2)=30°；|P|=2×10⁹ m
 *     时 β=asin(Re/|P|)≈0.182709°≤γ 进入 β≤γ 分支），期望状态由分段表手工推导并在注释中
 *     给出算术，包括 β≤γ 环食区与 γ=0 二态退化。</li>
 * </ul>
 *
 * <p>状态边界 ±1 扫描步内样本不计入一致率分母，单独打印清单供人工核对（扫描步取生产精选
 * 步长 1 秒，样本的边界带宽度按该样本几何下 n̂ 的最大角速率（圆轨道 ω=√(μ/|P|³)）加太阳
 * 周日视运动（约 0.0042°/s）折算为度）。</p>
 */
class SolarGeometrySphericalTriStateV4Test {

    /** 解析构造与随机样本共用的基准时刻（DE405 太阳方向按 UTC 整秒取值）。 */
    private static final Instant T0 = Instant.parse("2026-07-01T10:00:00Z");

    /** 生产与参考共用的物理常量（数值同源属模型定义，分类函数不同源）。 */
    private static final double RE_M = 6_378_137.0;
    private static final double GAMMA_DEG = 16.0 / 60.0;
    /** 地心引力常数（仅用于把 1 秒扫描步折算成边界带宽度）。 */
    private static final double MU_M3_S2 = 3.986004418e14;

    /**
     * 参考①：随机 1000 样本（30% 深空 β≤γ 族 + 70% 近地 β&gt;γ 族），生产状态与独立
     * 圆盘重叠距离判别的状态一致率必须 100%；边界带样本除外并逐条打印供人工核对。
     */
    @Test
    void 随机一千样本与独立圆盘重叠参考状态一致率为百分之百() {
        System.out.println("model=spherical-tri-state gamma_deg=" + GAMMA_DEG
                + " Re_m=" + String.format(Locale.ROOT, "%.0f", RE_M)
                + " random_samples=1000 reference=disk-overlap-distance seed=20261225");
        Random random = new Random(20261225L);
        long startEpochSecond = T0.minusSeconds(90L * 24 * 3600).getEpochSecond();
        long spanSeconds = 180L * 24 * 3600;
        int matched = 0;
        int bandCount = 0;
        List<String> mismatches = new ArrayList<String>();
        List<String> bandLines = new ArrayList<String>();
        for (int i = 0; i < 1000; i++) {
            // 前 30% 为深空族（|P|≥1.4e9 m ⇒ β≤γ，覆盖环食区/半影分支），其余为近地族（β>γ）。
            boolean deepSpace = i % 10 < 3;
            Instant instant = Instant.ofEpochSecond(startEpochSecond + (long) (random.nextDouble() * spanSeconds));
            Vector3 sun = SolarGeometry.sunDirectionTeme(instant);
            double rangeM = deepSpace
                    ? 1.4e9 + random.nextDouble() * 1.6e9
                    : 6.6e6 + random.nextDouble() * (4.2e7 - 6.6e6);
            Vector3 position = randomUnitVector(random).scale(-rangeM);
            IlluminationState production = SolarGeometry.illumination(position, sun);
            IlluminationState reference = referenceDiskOverlapState(position, sun, GAMMA_DEG);
            double alphaDeg = centerAngleDeg(position, sun);
            double betaDeg = Math.toDegrees(Math.asin(Math.min(1.0, RE_M / rangeM)));
            double bandDeg = boundaryBandDeg(rangeM);
            double nearestBoundaryDeg;
            double distanceToBoundaryDeg;
            if (betaDeg > GAMMA_DEG) {
                double lower = Math.abs(alphaDeg - (betaDeg - GAMMA_DEG));
                double upper = Math.abs(alphaDeg - (betaDeg + GAMMA_DEG));
                nearestBoundaryDeg = lower <= upper ? betaDeg - GAMMA_DEG : betaDeg + GAMMA_DEG;
                distanceToBoundaryDeg = Math.min(lower, upper);
            } else {
                double lower = Math.abs(alphaDeg - (GAMMA_DEG - betaDeg));
                double upper = Math.abs(alphaDeg - (betaDeg + GAMMA_DEG));
                nearestBoundaryDeg = lower <= upper ? GAMMA_DEG - betaDeg : betaDeg + GAMMA_DEG;
                distanceToBoundaryDeg = Math.min(lower, upper);
            }
            String detail = String.format(Locale.ROOT,
                    "band sample #%d deep=%s r_km=%.1f alpha=%.9f beta=%.9f nearest_boundary=%.9f "
                            + "dist=%.9f band_width=%.9f production=%s reference=%s agree=%s",
                    i, deepSpace, rangeM / 1000.0, alphaDeg, betaDeg, nearestBoundaryDeg,
                    distanceToBoundaryDeg, bandDeg, production, reference, production == reference);
            if (distanceToBoundaryDeg <= bandDeg) {
                // ±1 扫描步边界带样本：不计入一致率分母，逐条列出供人工核对（分段表逐条复核）。
                bandCount++;
                bandLines.add(detail);
                continue;
            }
            if (production != reference) {
                mismatches.add(detail);
            } else {
                matched++;
            }
        }
        System.out.println("matched=" + matched + " band_excluded=" + bandCount
                + " mismatched=" + mismatches.size() + " (matched+band must equal 1000)");
        for (String line : bandLines) {
            System.out.println("BAND-MANUAL-REVIEW " + line);
        }
        for (String line : mismatches) {
            System.out.println("MISMATCH " + line);
        }
        assertThat(mismatches).as("边界带外随机样本必须与参考①完全一致").isEmpty();
        assertThat(matched + bandCount).as("样本总数").isEqualTo(1000);
    }

    /**
     * 状态边界 ±1 扫描步内样本单独列出人工核对（V4 要求）。
     *
     * <p>随机抽样对 180° 值域而言边界带极窄（近地族带宽约 ±0.067°，深空族约 ±0.0042°），
     * 千分位概率下随机样本可能一个都不落入（本轮随机抽样 band_excluded=0）。为使人工核对
     * 可执行，本用例在两族样本的四条分类边界（β&gt;γ 族的 β−γ、β+γ 与 β≤γ 族的 γ−β、β+γ）
     * 两侧各偏移恰好 ±1 扫描步（扫描步=1 秒内 n̂ 最大角速率折算的度数）构造确定性样本，
     * 逐条打印生产状态、参考①状态与分段表期望供人工复核；同时断言三者在带内仍一致。</p>
     */
    @Test
    void 边界一扫描步内样本单独列出人工核对() {
        Vector3 sun = SolarGeometry.sunDirectionTeme(T0);
        double range2Re = 2.0 * RE_M;
        double rangeDeep = 2.0e9;
        double beta2Re = Math.toDegrees(Math.asin(RE_M / range2Re));
        double betaDeep = Math.toDegrees(Math.asin(RE_M / rangeDeep));
        double band2Re = boundaryBandDeg(range2Re);
        double bandDeep = boundaryBandDeg(rangeDeep);
        StringBuilder report = new StringBuilder();
        int agree = 0;
        int total = 0;
        // 四条边界 × 两侧 ±1 扫描步：near 族用 band2Re，deep 族用 bandDeep。
        double[][] cases = {
                {range2Re, beta2Re - GAMMA_DEG, band2Re},
                {range2Re, beta2Re + GAMMA_DEG, band2Re},
                {rangeDeep, GAMMA_DEG - betaDeep, bandDeep},
                {rangeDeep, betaDeep + GAMMA_DEG, bandDeep}
        };
        for (double[] boundaryCase : cases) {
            for (int side = -1; side <= 1; side += 2) {
                double rangeM = boundaryCase[0];
                double alphaDeg = boundaryCase[1] + side * boundaryCase[2];
                Vector3 position = positionAt(sun, rangeM, alphaDeg);
                IlluminationState production = SolarGeometry.illumination(position, sun);
                IlluminationState reference = referenceDiskOverlapState(position, sun, GAMMA_DEG);
                String line = String.format(Locale.ROOT,
                        "band-manual r_km=%.1f alpha=%.9f beta=%.9f gamma=%.9f offset=%+d_scan_step "
                                + "production=%s reference=%s",
                        rangeM / 1000.0, alphaDeg,
                        Math.toDegrees(Math.asin(RE_M / rangeM)), GAMMA_DEG, side, production, reference);
                report.append(line).append(System.lineSeparator());
                System.out.println("BAND-MANUAL-REVIEW " + line);
                assertThat(production).as("边界 ±1 扫描步样本生产与参考①必须一致：%s", line)
                        .isEqualTo(reference);
                if (production == reference) {
                    agree++;
                }
                total++;
            }
        }
        assertThat(total).isEqualTo(8);
        assertThat(agree).isEqualTo(8);
    }

    /**
     * 参考②：已知解析边界样本（β&gt;γ 三态、β≤γ 环食区/半影、γ=0 二态退化）。
     *
     * <p>几何解析构造：取生产 DE405 太阳方向 ŝ（T0 时刻），把地心方向单位向量 n̂ 放在
     * (ŝ, u) 平面内与 ŝ 成精确角 α 处（u ⊥ ŝ），观测位置 r = −|P|·n̂，故 α、β=asin(Re/|P|)
     * 均为解析已知值；期望状态按分段表手工推导（算术见注释）。等号边界（α 恰等于 β±γ）
     * 经 acos/asin 浮点往返无法精确命中，等号归属由两侧 δ=1e-6° 邻域样本加生产代码的
     * 比较算符（UMBRA 严格小于、半影闭区间）共同固定。</p>
     */
    @Test
    void 已知解析边界样本逐条命中分段表() {
        Vector3 sun = SolarGeometry.sunDirectionTeme(T0);
        // ---- β>γ 族：|P| = 2Re ⇒ β = asin(1/2) = 30°（浮点再入约 ±1e-14°），γ = 0.266666…°。
        //      边界 β±γ 由同一公式在测试内推导，避免手抄十进制截断值压过 1e-6° 邻域偏移。
        double range2Re = 2.0 * RE_M;
        double beta2Re = Math.toDegrees(Math.asin(RE_M / range2Re));
        double lower2Re = beta2Re - GAMMA_DEG;
        double upper2Re = beta2Re + GAMMA_DEG;
        assertThat(stateAt(sun, range2Re, 0.0))
                .as("α=0 < β−γ≈29.7333：本影").isEqualTo(IlluminationState.UMBRA);
        assertThat(stateAt(sun, range2Re, 29.5))
                .as("α=29.5 < 29.7333：本影").isEqualTo(IlluminationState.UMBRA);
        assertThat(stateAt(sun, range2Re, lower2Re - 1e-6))
                .as("α=β−γ−1e-6：严格小于 → 本影").isEqualTo(IlluminationState.UMBRA);
        assertThat(stateAt(sun, range2Re, lower2Re + 1e-6))
                .as("α=β−γ+1e-6：进入闭区间 → 半影（等号归半影的邻域验证）")
                .isEqualTo(IlluminationState.PENUMBRA);
        assertThat(stateAt(sun, range2Re, 29.8))
                .as("α=29.8 ∈ (29.7333, 30.2667)：半影").isEqualTo(IlluminationState.PENUMBRA);
        assertThat(stateAt(sun, range2Re, upper2Re - 1e-6))
                .as("α=β+γ−1e-6：闭区间内 → 半影").isEqualTo(IlluminationState.PENUMBRA);
        assertThat(stateAt(sun, range2Re, upper2Re + 1e-6))
                .as("α=β+γ+1e-6：严格大于 → 光照").isEqualTo(IlluminationState.SUNLIT);
        assertThat(stateAt(sun, range2Re, 90.0))
                .as("α=90 > 30.2667：光照").isEqualTo(IlluminationState.SUNLIT);
        assertThat(stateAt(sun, range2Re, 180.0))
                .as("α=180（朝阳侧）> β+γ：光照").isEqualTo(IlluminationState.SUNLIT);

        // ---- β≤γ 族：|P| = 2e9 m ⇒ β = asin(6378137/2e9) ≈ 0.182712° ≤ γ，
        //      γ−β ≈ 0.083955°，β+γ ≈ 0.449379°。本影不成立。边界同样在测试内推导。
        double rangeDeep = 2.0e9;
        double betaDeep = Math.toDegrees(Math.asin(RE_M / rangeDeep));
        double annularUpper = GAMMA_DEG - betaDeep;
        double deepUpper = betaDeep + GAMMA_DEG;
        assertThat(stateAt(sun, rangeDeep, 0.0))
                .as("α=0 < γ−β≈0.083955：环食区（伪本影），产品归类 SUNLIT")
                .isEqualTo(IlluminationState.SUNLIT);
        assertThat(stateAt(sun, rangeDeep, 0.05))
                .as("α=0.05 < 0.083955：环食区 → SUNLIT").isEqualTo(IlluminationState.SUNLIT);
        assertThat(stateAt(sun, rangeDeep, annularUpper - 1e-6))
                .as("α=γ−β−1e-6：环食区 → SUNLIT（仍须执行太阳回避）").isEqualTo(IlluminationState.SUNLIT);
        assertThat(stateAt(sun, rangeDeep, annularUpper + 1e-6))
                .as("α=γ−β+1e-6：进入半影闭区间 → 半影").isEqualTo(IlluminationState.PENUMBRA);
        assertThat(stateAt(sun, rangeDeep, 0.1))
                .as("α=0.1 ∈ (0.083955, 0.449379)：半影").isEqualTo(IlluminationState.PENUMBRA);
        assertThat(stateAt(sun, rangeDeep, 0.4))
                .as("α=0.4 ≤ 0.449379：半影").isEqualTo(IlluminationState.PENUMBRA);
        assertThat(stateAt(sun, rangeDeep, deepUpper + 1e-6))
                .as("α=β+γ+1e-6：光照").isEqualTo(IlluminationState.SUNLIT);
        assertThat(stateAt(sun, rangeDeep, 30.0))
                .as("α=30 > 0.449379：光照").isEqualTo(IlluminationState.SUNLIT);

        // ---- γ=0 二态退化（只用于向下兼容验证）：α<β 本影、α≥β 光照（α=β 归光照）。
        assertThat(SolarGeometry.illuminationSpherical(positionAt(sun, range2Re, 29.8), sun, 0.0))
                .as("γ=0：α=29.8 < β=30 → 本影").isEqualTo(IlluminationState.UMBRA);
        assertThat(SolarGeometry.illuminationSpherical(positionAt(sun, range2Re, 30.1), sun, 0.0))
                .as("γ=0：α=30.1 ≥ β=30 → 光照").isEqualTo(IlluminationState.SUNLIT);
        assertThat(SolarGeometry.illuminationSpherical(positionAt(sun, range2Re, beta2Re - 1e-6), sun, 0.0))
                .as("γ=0：α=β−1e-6 → 本影").isEqualTo(IlluminationState.UMBRA);
        assertThat(SolarGeometry.illuminationSpherical(positionAt(sun, range2Re, beta2Re + 1e-6), sun, 0.0))
                .as("γ=0：α=β+1e-6 → 光照（α=β 归光照的邻域验证）").isEqualTo(IlluminationState.SUNLIT);
    }

    /** 有限太阳视半径的真实性：β&gt;γ 半影带内样本经生产入口返回 PENUMBRA。 */
    @Test
    void 半影状态在生产入口真实产生() {
        Vector3 sun = SolarGeometry.sunDirectionTeme(T0);
        Vector3 position = positionAt(sun, 2.0 * RE_M, 30.1); // α=30.1 ∈ (β−γ, β+γ)
        assertThat(SolarGeometry.illumination(position, sun))
                .as("β=30°>γ，α=30.1 落半影闭区间：生产入口必须输出 PENUMBRA")
                .isEqualTo(IlluminationState.PENUMBRA);
    }

    /**
     * 豁免接线（空间口径）：半影与环食区都不豁免太阳回避，只有 UMBRA 豁免。
     * 视线沿太阳方向（θ=0°，落入任何正的回避半角锥），唯一生效条件就是太阳回避。
     */
    @Test
    void 半影与环食区样本照常执行太阳回避而本影豁免() {
        Vector3 sun = SolarGeometry.sunDirectionTeme(T0);
        Vector3 axis = perpendicularAxis(sun);
        Vector3 velocity = axis.scale(7500.0); // 与径向正交，LVLH 不退化；同速目标 ⇒ 角速度零
        // 半影样本（α=30.1°，|P|=2Re；positionAt 已给出 r=−|P|·n̂，nadir=−r̂ 与 ŝ 成精确角）：
        // 状态 PENUMBRA → 回避照常执行 → 拒绝；关闭回避（0）→ 可见。
        Vector3 penumbraObserver = positionAt(sun, 2.0 * RE_M, 30.1);
        Vector3 penumbraTarget = penumbraObserver.add(sun.scale(1_000_000.0));
        VisibilitySample penumbra = PayloadVisibilityEvaluator.evaluate(penumbraObserver, velocity,
                penumbraTarget, velocity, spaceConstraint(90.0), T0);
        assertThat(penumbra.getObserverIllumination()).isEqualTo(IlluminationState.PENUMBRA);
        assertThat(penumbra.isGeometryVisible())
                .as("半影不豁免：视线在太阳回避锥内必须拒绝").isFalse();
        assertThat(PayloadVisibilityEvaluator.evaluate(penumbraObserver, velocity,
                penumbraTarget, velocity, spaceConstraint(0.0), T0).isGeometryVisible())
                .as("对照：太阳回避关闭时同几何可见，证明拒绝只来自回避条件").isTrue();

        // 环食区样本（α=0.05° < γ−β，|P|=2e9 m）：归类 SUNLIT 但仍执行太阳回避。
        Vector3 annularObserver = positionAt(sun, 2.0e9, 0.05);
        Vector3 annularTarget = annularObserver.add(sun.scale(1_000_000.0));
        VisibilitySample annular = PayloadVisibilityEvaluator.evaluate(annularObserver, velocity,
                annularTarget, velocity, spaceConstraint(90.0), T0);
        assertThat(annular.getObserverIllumination()).as("环食区产品归类 SUNLIT")
                .isEqualTo(IlluminationState.SUNLIT);
        assertThat(annular.isGeometryVisible())
                .as("环食区 SUNLIT 不是 UMBRA：太阳回避照常执行 → 拒绝").isFalse();
        assertThat(PayloadVisibilityEvaluator.evaluate(annularObserver, velocity,
                annularTarget, velocity, spaceConstraint(0.0), T0).isGeometryVisible())
                .as("对照：太阳回避关闭时同几何可见").isTrue();

        // 本影样本（α=0°，|P|=2Re）：豁免生效 → 同几何可见。
        Vector3 umbraObserver = positionAt(sun, 2.0 * RE_M, 0.0);
        Vector3 umbraTarget = umbraObserver.add(sun.scale(1_000_000.0));
        assertThat(SolarGeometry.illumination(umbraObserver, sun)).isEqualTo(IlluminationState.UMBRA);
        assertThat(PayloadVisibilityEvaluator.evaluate(umbraObserver, velocity,
                umbraTarget, velocity, spaceConstraint(90.0), T0).isGeometryVisible())
                .as("本影豁免：视线在太阳回避锥内仍可见").isTrue();
    }

    /** 距离不限（0=不限）、姿态窗口不限、有限大速率上限表达“速率不参与”，只留太阳回避一个生效条件。 */
    private static PayloadConstraint spaceConstraint(double sunAvoidHalfAngleDeg) {
        return StandardPayloads.create(PayloadType.SPACE, 0.0, 2_000_000.0, null, null, null, null,
                Double.MAX_VALUE, sunAvoidHalfAngleDeg, null);
    }

    /** 生产入口按解析角 α 构造观测位置：r = −|P|·n̂，n̂ 在 (ŝ,u) 平面内与 ŝ 成精确角 α。 */
    private static Vector3 positionAt(Vector3 sunUnit, double rangeM, double alphaDeg) {
        return nadirAt(sunUnit, alphaDeg).scale(-rangeM);
    }

    private static Vector3 nadirAt(Vector3 sunUnit, double alphaDeg) {
        double alphaRad = Math.toRadians(alphaDeg);
        return sunUnit.normalize().scale(Math.cos(alphaRad))
                .add(perpendicularAxis(sunUnit).scale(Math.sin(alphaRad)))
                .normalize();
    }

    /** 任取与 ŝ 垂直的单位轴（先试 z 叉积，退化时换 y 叉积）。 */
    private static Vector3 perpendicularAxis(Vector3 sunUnit) {
        Vector3 candidate = sunUnit.normalize().cross(new Vector3(0.0, 0.0, 1.0));
        if (candidate.norm() < 1e-12) {
            candidate = sunUnit.normalize().cross(new Vector3(0.0, 1.0, 0.0));
        }
        return candidate.normalize();
    }

    /** 均匀分布在单位球面上的随机单位向量。 */
    private static Vector3 randomUnitVector(Random random) {
        double cosTheta = 2.0 * random.nextDouble() - 1.0;
        double sinTheta = Math.sqrt(Math.max(0.0, 1.0 - cosTheta * cosTheta));
        double phi = 2.0 * Math.PI * random.nextDouble();
        return new Vector3(sinTheta * Math.cos(phi), sinTheta * Math.sin(phi), cosTheta);
    }

    /** 参考口径的中心角距 α（atan2(|ŝ×n̂|, ŝ·n̂)，与生产 acos(clamp(ŝ·n̂)) 不同源）。 */
    private static double centerAngleDeg(Vector3 position, Vector3 sunUnit) {
        Vector3 nadir = position.scale(-1.0).normalize();
        Vector3 sunN = sunUnit.normalize();
        return Math.toDegrees(Math.atan2(sunN.cross(nadir).norm(), sunN.dot(nadir)));
    }

    /**
     * 参考①分类器：独立几何求交/圆盘重叠距离判别。
     *
     * <p>地球视盘角半径 ρE = atan(Re/√(|P|²−Re²))（|P|≤Re 时取 90°），太阳视盘角半径
     * ρS = γ（独立换算为弧度），中心角距 d 见 {@link #centerAngleDeg}。圆盘几何谓词：
     * ρE&gt;ρS 时 d&lt;ρE−ρS 为太阳盘被完全遮蔽（本影）、d≤ρE+ρS 为两盘有重叠（半影）、
     * 其余光照；ρE≤ρS 时本影不成立，d&lt;ρS−ρE 为地球盘完全落入太阳盘的环食区（产品归
     * SUNLIT）、d≤ρE+ρS 为半影、其余光照。与生产实现不共享任何分类代码。</p>
     */
    private static IlluminationState referenceDiskOverlapState(Vector3 position, Vector3 sunUnit,
                                                               double gammaDeg) {
        double rangeM = position.norm();
        double dRad = Math.toRadians(centerAngleDeg(position, sunUnit));
        double rhoEarthRad = rangeM <= RE_M
                ? Math.PI / 2.0
                : Math.atan(RE_M / Math.sqrt(rangeM * rangeM - RE_M * RE_M));
        double rhoSunRad = Math.toRadians(gammaDeg);
        if (rhoEarthRad > rhoSunRad) {
            if (dRad < rhoEarthRad - rhoSunRad) {
                return IlluminationState.UMBRA;
            }
            return dRad <= rhoEarthRad + rhoSunRad
                    ? IlluminationState.PENUMBRA : IlluminationState.SUNLIT;
        }
        if (dRad < rhoSunRad - rhoEarthRad) {
            return IlluminationState.SUNLIT;
        }
        return dRad <= rhoEarthRad + rhoSunRad
                ? IlluminationState.PENUMBRA : IlluminationState.SUNLIT;
    }

    /** 边界带宽度（度）：生产精选扫描步 1 秒内 n̂ 的最大角速率（圆轨道 √(μ/|P|³)）加太阳视运动。 */
    private static double boundaryBandDeg(double rangeM) {
        double orbitRateRadPerSec = Math.sqrt(MU_M3_S2 / (rangeM * rangeM * rangeM));
        return (Math.toDegrees(orbitRateRadPerSec) + 0.0042) * 1.0;
    }

    /** 组合解析构造与生产入口，供参考②样本直接取状态。 */
    private static IlluminationState stateAt(Vector3 sunUnit, double rangeM, double alphaDeg) {
        return SolarGeometry.illumination(positionAt(sunUnit, rangeM, alphaDeg), sunUnit);
    }
}
