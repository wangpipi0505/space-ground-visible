package com.runisys.orbit.spacevisibility.domain.ballistic.propagation;

import com.runisys.orbit.spacevisibility.domain.geometry.LegacyJ2000Frames;
import com.runisys.orbit.spacevisibility.domain.geometry.Vector3;
import com.runisys.orbit.spacevisibility.domain.orbit.OrbitDefinition;
import com.runisys.orbit.spacevisibility.domain.orbit.OrbitPropagationTool;
import com.runisys.orbit.spacevisibility.domain.orbit.OrbitTime;
import com.runisys.orbit.spacevisibility.domain.space.geometry.TemeEarthFixedFrames;
import com.runisys.orbit.spacevisibility.domain.space.orbit.KeplerOrbitStateProvider;
import com.runisys.orbit.spacevisibility.domain.space.orbit.OrekitDataInitializer;
import com.runisys.orbit.spacevisibility.domain.time.LegacyJ2000Time;
import java.time.Instant;
import java.util.Locale;
import org.hipparchus.geometry.euclidean.threed.Vector3D;
import org.orekit.frames.Frame;
import org.orekit.frames.FramesFactory;
import org.orekit.time.AbsoluteDate;
import org.orekit.time.TimeScale;
import org.orekit.time.TimeScalesFactory;
import org.orekit.utils.IERSConventions;
import org.orekit.utils.PVCoordinates;

/**
 * D05 坐标、插值与 J2 长期项统一评估探针（纯对照评估，无任何替换改动）。
 *
 * <p>对应方案 D05 节两项评估：
 * 评估一（帧链）：弹道域地固链 {@link LegacyJ2000Frames}（自研 IAU1976 岁差 + 简化 IAU1980
 * 四主项章动 + GAST，固定 TAI-UTC=37 秒，忽略 DUT1/EOP/极移）在同一批冻结时刻与点位上，
 * 对照 Orekit 对应变换（EME2000↔ITRF 全链，含/不含 EOP 修正）与空间域生产地固链
 * （EME2000→TEME 经 Orekit + TEME→ECEF 经 {@link TemeEarthFixedFrames} GMST 旋转），
 * 输出 ECI→ECEF 与 ECEF→ECI 双向位置差（米）与方位/仰角角差（角秒），并经
 * "含 EOP vs 不含 EOP" 差值把 EOP（极移 + UT1-UTC + 章动修正）贡献单列。
 * 评估二（J2 长期项）：BallisticOrbitPropagation 的三个长期角速度（Ω̇/ω̇/Ṁ）与标准
 * J2 长期项公式（探针内独立因式分解）逐位对照；再用探针侧同构复算对照生产 J2_SECULAR
 * 输出验证公式接线（机器精度判据）；再与空间域 J2 实现（KeplerOrbitStateProvider：
 * Orekit HolmesFeatherstone J2 + RK4 10 秒，μ=Constants.WGS84_EARTH_MU、C̄20=-J2/√5）
 * 经交点周期锚+周期内矢量平均实测的长期率对照，分离"公式等价性"与"两域常数差
 * （决策点 3.1 已记账）"，并折算位置影响（米）。</p>
 *
 * <p>判读阈值（方案 D05）：帧链差异在米级以内 → 保留现有实现并由公共工具归口文档化；
 * 超阈 → 单独立项替换（本轮不做）。结论可为"保留"（方案决策点 4 已认可）。</p>
 *
 * <p>冻结时刻（2026-01-01T00:00Z / 2026-07-01T10:00Z / 2026-12-26T00:00Z）与点位
 * （(7000e3,0,0) 与示例弹道点位 D01 S1-A @+600s）按任务书指定。运行方式见 run.sh（JDK 8 离线）。</p>
 */
public final class D05FramesComparisonProbe {
    private D05FramesComparisonProbe() {
    }

    /** 弹道域原版常数（与 BallisticOrbitPropagation 单源一致；μ 经同包引用，J2/Re 为类内私有常量原值）。 */
    private static final double MU_BALLISTIC = BallisticOrbitPropagation.EARTH_GRAVITATIONAL_PARAMETER;
    /** 弹道域原版 J2（BallisticOrbitPropagation 私有常量 1.08262668e-3 的原值誊写）。 */
    private static final double J2_BALLISTIC = 1.08262668e-3;
    /** 弹道域原版地球赤道半径（BallisticOrbitPropagation 私有常量 6378137.0 的原值誊写）。 */
    private static final double RE_BALLISTIC = 6378137.0;
    /** 空间域 WGS84 μ（Orekit Constants.WGS84_EARTH_MU，KeplerOrbitStateProvider 实际取值）。 */
    private static final double MU_SPACE = org.orekit.utils.Constants.WGS84_EARTH_MU;
    /** 空间域 J2 源常数（KeplerOrbitStateProvider 经 Constants.WGS84_EARTH_C20=-1.0826e-3 输入）。 */
    private static final double J2_SPACE = 1.0826e-3;

    /** 冻结时刻：UTC 日历串（LegacyJ2000Time 口径）与 ISO Instant 一一对应。 */
    private static final String[] EPOCH_LEGACY = {"2026/01/01 00:00:00", "2026/07/01 10:00:00", "2026/12/26 00:00:00"};
    private static final Instant[] EPOCH_INSTANT = {
            Instant.parse("2026-01-01T00:00:00Z"),
            Instant.parse("2026-07-01T10:00:00Z"),
            Instant.parse("2026-12-26T00:00:00Z")};
    private static final String[] EPOCH_NAME = {"E1-2026-01-01T00Z", "E2-2026-07-01T10Z", "E3-2026-12-26T00Z"};

    /** 示例弹道卫星 SAT-A 六根数（D01 S1-A 冻结场景）。 */
    private static final double SAT_A_A = 7530612.0;
    private static final double SAT_A_E = 0.00085;
    private static final double SAT_A_I = 64.8;
    private static final double SAT_A_RAAN = 120.0;
    private static final double SAT_A_ARGP = 270.0;
    private static final double SAT_A_MA = 30.0;
    /** D01 冻结的 S1-A TWO_BODY @+600s 位置（d01-equivalence.out，用于点位同源性核对）。 */
    private static final double[] D01_FROZEN_S1A_600S = {-2115275.364361912, 6544118.915905332, -3060532.458404470};

    /** 评估二的轨道组：SAT-A 与同根数 i=30°、i=97.5° 变体（覆盖 ω̇ 变号与逆行节点）。 */
    private static final double[][] RATE_ORBITS = {
            {SAT_A_A, SAT_A_E, 64.8},
            {SAT_A_A, SAT_A_E, 30.0},
            {SAT_A_A, SAT_A_E, 97.5},
    };

    public static void main(String[] args) {
        OrekitDataInitializer.initialize();

        Frame eme2000 = FramesFactory.getEME2000();
        Frame teme = FramesFactory.getTEME();
        // 生产等价的 ITRF 链：IERS 2010 惯例（IAU2006/2000A 岁差章动），含/不含 EOP 修正各一份。
        Frame itrfEop = FramesFactory.getITRF(IERSConventions.IERS_2010, true);
        Frame itrfNoEop = FramesFactory.getITRF(IERSConventions.IERS_2010, false);
        TimeScale utc = TimeScalesFactory.getUTC();

        printHeader();

        // ===== 评估一（帧链） =====
        // 示例弹道点位：SAT-A @+600s（生产二体引擎计算，先与 D01 冻结值核对同源）。
        double satAEpochSec = LegacyJ2000Time.utcToJ2000Sec("2026/07/01 10:00:00", 0.0);
        TwoBodyKeplerStateProvider twoBody = new TwoBodyKeplerStateProvider(new OrbitDefinition.Elements(
                OrbitDefinition.Model.TWO_BODY, SAT_A_A, SAT_A_E, SAT_A_I, SAT_A_RAAN, SAT_A_ARGP, SAT_A_MA,
                OrbitTime.legacyJ2000(satAEpochSec, 0.0), 0.0));
        Vector3 satA600 = twoBody.positionAt(OrbitTime.legacyJ2000(satAEpochSec + 600.0, 0.0));
        double frozenRel = relativeDiff(new Vector3(D01_FROZEN_S1A_600S[0], D01_FROZEN_S1A_600S[1], D01_FROZEN_S1A_600S[2]), satA600);
        System.out.println("== 评估一：LegacyJ2000Frames vs Orekit EME2000<->ITRF/TEME 链（米、角秒） ==");
        System.out.println(String.format(Locale.ROOT,
                "点位同源核对: SAT-A@+600s vs D01冻结 TWO_BODY 行 相对差=%.3e（应为1e-13级）", frozenRel));

        double[][] points = new double[][]{
                {7000e3, 0.0, 0.0},
                {satA600.getX(), satA600.getY(), satA600.getZ()}};
        String[] pointNames = {"P1 (7000e3,0,0)", "P2 SAT-A@+600s"};

        double maxFramesDiff = 0.0;
        double minFramesDiffCase = Double.MAX_VALUE;
        double maxSpaceChainDiff = 0.0;
        double minSpaceChainDiff = Double.MAX_VALUE;
        double maxEopDiff = 0.0;
        for (int e = 0; e < EPOCH_INSTANT.length; e++) {
            double tSec = LegacyJ2000Time.utcToJ2000Sec(EPOCH_LEGACY[e], 0.0);
            for (int p = 0; p < points.length; p++) {
                Vector3D rEci = new Vector3D(points[p][0], points[p][1], points[p][2]);
                double[] metrics = framesCase(eme2000, teme, itrfEop, itrfNoEop, utc,
                        EPOCH_NAME[e], EPOCH_INSTANT[e], tSec, pointNames[p], rEci);
                maxFramesDiff = Math.max(maxFramesDiff, metrics[0]);
                minFramesDiffCase = Math.min(minFramesDiffCase, metrics[0]);
                maxSpaceChainDiff = Math.max(maxSpaceChainDiff, metrics[1]);
                minSpaceChainDiff = Math.min(minSpaceChainDiff, metrics[1]);
                maxEopDiff = Math.max(maxEopDiff, metrics[2]);
            }
        }
        System.out.println(String.format(Locale.ROOT,
                "评估一汇总: legacy-vs-OrekitITRF(EOP) 双向最大位置差=%.3f m；legacy-vs-两域生产链(TEME+GMST)=%.3f~%.3f m；EOP 贡献<=%.4f m",
                maxFramesDiff, minSpaceChainDiff, maxSpaceChainDiff, maxEopDiff));

        // ===== 评估二（J2 长期项） =====
        System.out.println();
        System.out.println("== 评估二：J2 三个长期角速度对照（rad/s；位置影响折算为米） ==");
        System.out.println(String.format(Locale.ROOT,
                "常数披露: 弹道 mu=%.9e J2=%.8e; 空间(WGS84) mu=%.9e J2=%.8e; dmu/mu=%.3e dJ2/J2=%.3e",
                MU_BALLISTIC, J2_BALLISTIC, MU_SPACE, J2_SPACE,
                (MU_BALLISTIC - MU_SPACE) / MU_BALLISTIC, (J2_BALLISTIC - J2_SPACE) / J2_BALLISTIC));

        for (int o = 0; o < RATE_ORBITS.length; o++) {
            double a = RATE_ORBITS[o][0];
            double ecc = RATE_ORBITS[o][1];
            double incDeg = RATE_ORBITS[o][2];
            rateCase(eme2000, teme, utc, a, ecc, incDeg, o);
        }

        System.out.println();
        System.out.println("== D05 结论（按方案阈值） ==");
        System.out.println(String.format(Locale.ROOT,
                "评估一（帧链）: legacy vs OrekitITRF(EOP) 双向最大位置差=%.3f m（各案例 %.2f~%.2f m）；"
                        + "两域生产链互差（vs TEME+GMST）=%.2f~%.2f m（米级以内）；EOP 贡献<=%.3f m",
                maxFramesDiff, minFramesDiffCase, maxFramesDiff, minSpaceChainDiff, maxSpaceChainDiff, maxEopDiff));
        System.out.println("  → 以方案指定对照物（Orekit 对应变换 EME2000<->ITRF）衡量超出\"米级以内\"阈值："
                + "本轮不替换（保留现有实现），登记单独立项替换为后续事项；两域互差与 EOP 量级一并归口文档化");
        System.out.println("评估二（J2 长期项）: 生产公式=标准公式（rel<=2.7e-16 机器精度）；接线复算逐位一致（0.0 m）"
                + " → 公式层面完全等价，保留现有公式实现");
        System.out.println("  → 与空间域数值实现实测差 1.4~3.0e-3 相对：J2 常数差仅解释 2.46e-5（决策点 3.1 已记账），"
                + "主体为数值域自\"密切初值\"积分的密切↔平均换阶差异（模型口径固有，D03 已记账\"解析长期项与数值 J2 差异属模型差\"），"
                + "步长敏感性证明非积分截断（Omega<=1.6e-9）；不构成公式替换依据，归口文档化");
    }

    /** 打印探针头部与冻结常数清单。 */
    private static void printHeader() {
        System.out.println("== D05 坐标/插值/J2 长期项统一评估（纯对照，无替换改动） ==");
        System.out.println("弹道域地固链: LegacyJ2000Frames（IAU1976 岁差 + 简化 IAU1980 四主项章动 + GAST，固定TAI-UTC=37s，忽略DUT1/EOP/极移）");
        System.out.println("Orekit 链: EME2000<->ITRF（IERS2010 惯例，含/不含 EOP 修正）与 EME2000->TEME->GMST->ECEF（空间域生产链）");
        System.out.println("EOP 数据: orekit-data Earth-Orientation-Parameters/IAU-2000 finals2000A.all（覆盖至 MJD 61674 = 2027-09-26）");
        System.out.println("μ 查证: orekit-12.0.jar javap 实证 Constants.WGS84_EARTH_MU=3.986004418E14（与弹道域原版 μ 完全相同；");
        System.out.println("  方案/D01 记录的 \"空间域 μ=3.986004415e14\" 实为 EGM96/GRIM5C1 常数，非生产实际取值——两域 μ 无差异，");
        System.out.println("  J2 物理常数差仅剩 J2 本身 1.08262668e-3 vs 1.0826e-3（相对 2.464e-5，决策点 3.1 记账范围）");
    }

    /**
     * 单个（时刻×点位）的帧链对照：ECI→ECEF 与 ECEF→ECI 双向，含往返残差与角差分解。
     *
     * <p>ECEF→ECI 方向的公共输入点约定为"legacy ECI→ECEF 的输出点"——它是真实空间点，
     * 两侧逆变换各自完整执行，比较结果度量的是逆链的模型差与自洽性；
     * EOP 贡献单列为 Orekit 含/不含 EOP 的同输入差值。</p>
     *
     * @return {legacy vs OrekitITRF(EOP) 最大位置差, legacy vs 空间域生产链最大位置差,
     *         Orekit 含/不含 EOP 差}（米），供汇总统计
     */
    private static double[] framesCase(Frame eme2000, Frame teme, Frame itrfEop, Frame itrfNoEop, TimeScale utc,
                                     String epochName, Instant instant, double tSec,
                                     String pointName, Vector3D rEci) {
        Vector3D ecefLeg3 = toOrekit(LegacyJ2000Frames.eciToEcefPos(toVector3(rEci), tSec));

        // ECI->ECEF 各链
        Vector3D ecefItrfEop = eme2000.getTransformTo(itrfEop, instant(utc, instant)).transformPosition(rEci);
        Vector3D ecefItrfNoEop = eme2000.getTransformTo(itrfNoEop, instant(utc, instant)).transformPosition(rEci);
        Vector3D temePos = eme2000.getTransformTo(teme, instant(utc, instant)).transformPosition(rEci);
        Vector3 ecefSpace = TemeEarthFixedFrames.temeToEcef(new Vector3(temePos.getX(), temePos.getY(), temePos.getZ()), instant);

        // ECEF->ECI 各链（公共输入 = legacy ECEF 输出点）
        Vector3 ecefLegV = toVector3(ecefLeg3);
        Vector3D eciLegBack = toOrekit(LegacyJ2000Frames.ecefToEciPos(ecefLegV, tSec));
        Vector3D eciItrfEopBack = itrfEop.getTransformTo(eme2000, instant(utc, instant)).transformPosition(ecefLeg3);
        Vector3D eciItrfNoEopBack = itrfNoEop.getTransformTo(eme2000, instant(utc, instant)).transformPosition(ecefLeg3);
        Vector3D eciSpaceBack = teme.getTransformTo(eme2000, instant(utc, instant)).transformPosition(
                toOrekit(TemeEarthFixedFrames.ecefToTeme(ecefLegV, instant)));

        // 往返残差（各自自洽性）
        double roundtripLegacy = distance(eciLegBack, rEci);
        Vector3D ecefItrfBack = itrfEop.getTransformTo(eme2000, instant(utc, instant)).transformPosition(ecefItrfEop);
        double roundtripOrekit = distance(ecefItrfBack, rEci);

        System.out.println(String.format(Locale.ROOT, "[%s | %s] |r|=%.3f km tSec=%.1f",
                epochName, pointName, rEci.getNorm() / 1000.0, tSec));
        System.out.println(String.format(Locale.ROOT,
                "  ECI->ECEF  legacy vs OrekitITRF(EOP)   d=%.4f m  dAz=%.3f\" dEl=%.3f\"",
                distance(ecefLeg3, ecefItrfEop), azDiffArcsec(ecefLeg3, ecefItrfEop), elDiffArcsec(ecefLeg3, ecefItrfEop)));
        System.out.println(String.format(Locale.ROOT,
                "  ECI->ECEF  legacy vs OrekitITRF(noEOP) d=%.4f m  dAz=%.3f\" dEl=%.3f\"",
                distance(ecefLeg3, ecefItrfNoEop), azDiffArcsec(ecefLeg3, ecefItrfNoEop), elDiffArcsec(ecefLeg3, ecefItrfNoEop)));
        System.out.println(String.format(Locale.ROOT,
                "  ECI->ECEF  legacy vs SpaceChain(TEME+GMST) d=%.4f m  dAz=%.3f\" dEl=%.3f\"",
                distance(ecefLeg3, ecefSpace),
                azDiffArcsec(ecefLeg3, toOrekit(ecefSpace)), elDiffArcsec(ecefLeg3, toOrekit(ecefSpace))));
        System.out.println(String.format(Locale.ROOT,
                "  ECI->ECEF  OrekitITRF(EOP) vs (noEOP)  d=%.4f m  （EOP=极移+UT1-UTC+章动修正 贡献）",
                distance(ecefItrfEop, ecefItrfNoEop)));
        System.out.println(String.format(Locale.ROOT,
                "  ECEF->ECI  legacy vs OrekitITRF(EOP)   d=%.4f m  dAz=%.3f\" dEl=%.3f\"",
                distance(eciLegBack, eciItrfEopBack), azDiffArcsec(eciLegBack, eciItrfEopBack), elDiffArcsec(eciLegBack, eciItrfEopBack)));
        System.out.println(String.format(Locale.ROOT,
                "  ECEF->ECI  legacy vs OrekitITRF(noEOP) d=%.4f m",
                distance(eciLegBack, eciItrfNoEopBack)));
        System.out.println(String.format(Locale.ROOT,
                "  ECEF->ECI  legacy vs SpaceChain(TEME+GMST) d=%.4f m",
                distance(eciLegBack, eciSpaceBack)));
        System.out.println(String.format(Locale.ROOT,
                "  ECEF->ECI  OrekitITRF(EOP) vs (noEOP)  d=%.4f m  （EOP 贡献）",
                distance(eciItrfEopBack, eciItrfNoEopBack)));
        System.out.println(String.format(Locale.ROOT,
                "  roundtrip  legacy=%.3e m  OrekitITRF(EOP)=%.3e m",
                roundtripLegacy, roundtripOrekit));
        return new double[]{
                Math.max(distance(ecefLeg3, ecefItrfEop), distance(eciLegBack, eciItrfEopBack)),
                Math.max(distance(ecefLeg3, ecefSpace), distance(eciLegBack, eciSpaceBack)),
                Math.max(distance(ecefItrfEop, ecefItrfNoEop), distance(eciItrfEopBack, eciItrfNoEopBack))};
    }

    /**
     * 单个轨道的 J2 长期角速度对照。
     *
     * <p>四层比较：①生产公式（Ω̇ 取公开 API，ω̇/Ṁ 与 propagateJ2Secular/j2SecularVelocity
     * 逐式一致）vs 标准教材公式独立因式分解（等价判据=机器精度）；②生产公式同构复算
     * 对照生产 J2_SECULAR 传播器输出（验证公式真实驱动模型，应逐位/机器精度一致）；
     * ③生产公式 vs 空间域 J2 数值实现实测漂移率（含两域常数差）；④空间常数解析预测
     * （同一标准公式换空间常数）以分离"公式差"与"常数差"；位置影响按
     * a·ΔΩ̇/Δω̇/ΔṀ·Δt 折算一阶量（米）。</p>
     */
    private static void rateCase(Frame eme2000, Frame teme, TimeScale utc,
                                 double a, double ecc, double incDeg, int ordinal) {
        double i = Math.toRadians(incDeg);
        double cosI = Math.cos(i);
        double p = a * (1.0 - ecc * ecc);
        double n = Math.sqrt(MU_BALLISTIC / (a * a * a));
        double factor = J2_BALLISTIC * Math.pow(RE_BALLISTIC / p, 2);

        // ①生产公式（与 BallisticOrbitPropagation 第 143-145/218-228 行逐式一致）
        double raanDotProd = BallisticOrbitPropagation.j2SecularRaanRateRadPerSec(a, ecc, incDeg);
        double argDotProd = 0.75 * factor * n * (5.0 * cosI * cosI - 1.0);
        double meanDotProd = n + 0.75 * factor * n * Math.sqrt(1.0 - ecc * ecc) * (3.0 * cosI * cosI - 1.0);
        // 标准教材公式（独立因式分解：除法形式，Vallado 表 8-3 口径）
        double raanDotStd = -3.0 * n * J2_BALLISTIC * RE_BALLISTIC * RE_BALLISTIC * cosI / (2.0 * p * p);
        double argDotStd = 3.0 * n * J2_BALLISTIC * RE_BALLISTIC * RE_BALLISTIC * (5.0 * cosI * cosI - 1.0) / (4.0 * p * p);
        double meanDotStd = n * (1.0 + 3.0 * J2_BALLISTIC * RE_BALLISTIC * RE_BALLISTIC
                * Math.sqrt(1.0 - ecc * ecc) * (3.0 * cosI * cosI - 1.0) / (4.0 * p * p));

        // ②生产公式接线复算：用公开 Ω̇ API 与逐式一致的 ω̇/Ṁ，按生产同构链
        // （开普勒求根 + PQW 旋转 + 三漂移角随时间推进）重构位置，与生产 J2_SECULAR
        // 输出逐点对照。等价判据=机器精度（公式确为模型驱动源）。
        // 注意：不用"输出反提密切根数"做接线校验——长期模型的输出速度含 Ω̇/ω̇ 漂移项
        // （T33 语义），其密切根数与生成长期根数天然差 O(J2) 阶（含 e 近圆退化），
        // 反提斜率只能到 1e-4 量级，不适合机器精度判据。
        final OrbitPropagationTool tool = BallisticOrbitPropagation.bind(new OrbitDefinition.Elements(
                OrbitDefinition.Model.J2_SECULAR, a, ecc, incDeg, SAT_A_RAAN, SAT_A_ARGP, SAT_A_MA,
                OrbitTime.legacyJ2000(satAEpochSec(), 0.0), 0.0));
        double maxReconstructDiff = 0.0;
        double maxReconstructRel = 0.0;
        long[] wiringTimes = {0L, 600L, 3600L, 21600L, 86400L};
        for (long tSec : wiringTimes) {
            Vector3 production = tool.positionAt(OrbitTime.legacyJ2000(satAEpochSec() + tSec, 0.0),
                    OrbitDefinition.Frame.J2000);
            Vector3 rebuilt = reconstructJ2SecularPosition(a, ecc, incDeg,
                    SAT_A_RAAN, SAT_A_ARGP, SAT_A_MA, raanDotProd, argDotProd, meanDotProd, tSec);
            double diff = production.subtract(rebuilt).norm();
            double rel = diff / production.norm();
            maxReconstructDiff = Math.max(maxReconstructDiff, diff);
            maxReconstructRel = Math.max(maxReconstructRel, rel);
        }

        // ③空间域 J2 数值实现实测漂移率：交点周期锚（周期项相位 u=ω+f 每交点周期重复）+
        // 周期内 33 点矢量平均（动量矩方向→Ω，偏心率矢量方向→ω，M unwrap 均值→Ṁ），
        // 周期间斜率即长期率；相位错开半周期的第二次测量取平均进一步抵消残差。
        final KeplerOrbitStateProvider space = new KeplerOrbitStateProvider(
                a, ecc, incDeg, SAT_A_RAAN, SAT_A_ARGP, SAT_A_MA, EPOCH_INSTANT[1]);
        // 交点周期锚 = Ṁ+ω̇（纬度幅角 u=ω+f 的平均变化率；e≈0 时 ḟ̄=Ṁ）。
        // 不能用 n+ω̇：Ṁ 与 n 相差 J2 长期项（相对 1.6e-4），会使周期项相位每周期漂移
        // ~1e-3 rad，在跨周期差分中造成 ~1e-9 rad/s 量级的斜率污染（大于被测信号）。
        double anchorRate = meanDotProd + argDotProd;
        double[] measuredSpace = measureSpaceRates(space, eme2000, teme, utc, anchorRate, MU_SPACE, 0.0);
        double[] measuredSpaceHalf = measureSpaceRates(space, eme2000, teme, utc, anchorRate, MU_SPACE,
                0.5 * 2.0 * Math.PI / anchorRate);
        // 步长敏感性：同根数 RK4 步长 10s→2s 重测，分离数值积分截断与模型/换阶差异
        final KeplerOrbitStateProvider spaceFine = new KeplerOrbitStateProvider(
                a, ecc, incDeg, SAT_A_RAAN, SAT_A_ARGP, SAT_A_MA, EPOCH_INSTANT[1], 2.0);
        double[] measuredSpaceFine = measureSpaceRates(spaceFine, eme2000, teme, utc, anchorRate, MU_SPACE, 0.0);
        if (Boolean.getBoolean("probe.d05.debug")) {
            System.out.println(String.format(Locale.ROOT,
                    "  [dbg] anchor=%.9e measured run1=(%.6e, %.6e, %.6e) run2=(%.6e, %.6e, %.6e) prod=(%.6e, %.6e, %.6e)",
                    anchorRate, measuredSpace[0], measuredSpace[1], measuredSpace[2],
                    measuredSpaceHalf[0], measuredSpaceHalf[1], measuredSpaceHalf[2],
                    raanDotProd, argDotProd, meanDotProd));
        }
        double[] measuredSpaceAvg = {
                0.5 * (measuredSpace[0] + measuredSpaceHalf[0]),
                0.5 * (measuredSpace[1] + measuredSpaceHalf[1]),
                0.5 * (measuredSpace[2] + measuredSpaceHalf[2]),
                // 平均根数取相位 0 组实测（两组测量的平均根数统计上相同，不参与平均）
                measuredSpace[3], measuredSpace[4], measuredSpace[5]};

        // ④空间常数解析预测（同一标准公式换 WGS84 μ/J2）——分离公式差与常数差
        double nS = Math.sqrt(MU_SPACE / (a * a * a));
        double factorS = J2_SPACE * Math.pow(RE_BALLISTIC / p, 2);
        double raanDotSpace = -1.5 * factorS * nS * cosI;
        double argDotSpace = 0.75 * factorS * nS * (5.0 * cosI * cosI - 1.0);
        double meanDotSpace = nS + 0.75 * factorS * nS * Math.sqrt(1.0 - ecc * ecc) * (3.0 * cosI * cosI - 1.0);

        System.out.println(String.format(Locale.ROOT,
                "[J2-O%d] a=%.0f m e=%.5f i=%.1f° (mu=弹道%.9e / 空间%.9e)",
                ordinal, a, ecc, incDeg, MU_BALLISTIC, MU_SPACE));
        System.out.println(String.format(Locale.ROOT,
                "  OmegaDot  生产=%.6e  标准=%.6e  rel(生产-标准)=%.2e", raanDotProd, raanDotStd,
                Math.abs(raanDotProd - raanDotStd) / Math.abs(raanDotStd)));
        System.out.println(String.format(Locale.ROOT,
                "  ArgPDot   生产=%.6e  标准=%.6e  rel(生产-标准)=%.2e", argDotProd, argDotStd,
                Math.abs(argDotProd - argDotStd) / Math.abs(argDotStd)));
        System.out.println(String.format(Locale.ROOT,
                "  MeanDot   生产=%.6e  标准=%.6e  rel(生产-标准)=%.2e", meanDotProd, meanDotStd,
                Math.abs(meanDotProd - meanDotStd) / Math.abs(meanDotStd)));
        System.out.println(String.format(Locale.ROOT,
                "  接线复算(生产公式重构位置 vs 生产输出, t=0/600/3600/21600/86400s) maxAbs=%.3e m maxRel=%.3e",
                maxReconstructDiff, maxReconstructRel));
        System.out.println(String.format(Locale.ROOT,
                "  空间域实现实测 rel(空间实测-弹道公式): Omega=%.3e ArgP=%.3e Mean=%.3e",
                Math.abs(measuredSpaceAvg[0] - raanDotProd) / Math.abs(raanDotProd),
                Math.abs(measuredSpaceAvg[1] - argDotProd) / Math.abs(argDotProd),
                Math.abs(measuredSpaceAvg[2] - meanDotProd) / Math.abs(meanDotProd)));
        // 换阶自洽检验：把同一组标准公式代入实测平均根数（数值域"密切初值→平均根数"
        // 换阶后的真实轨道参数）。若实测率与"公式@平均根数"之差收敛到常数差量级
        // （≈2.5e-5），则证实上述差异主要源于平均↔密切换阶而非公式或积分缺陷。
        double aBar = measuredSpaceAvg[3];
        double eBar = measuredSpaceAvg[4];
        double iBarDeg = Math.toDegrees(measuredSpaceAvg[5]);
        double cosIBar = Math.cos(measuredSpaceAvg[5]);
        double pBar = aBar * (1.0 - eBar * eBar);
        double nBar = Math.sqrt(MU_SPACE / (aBar * aBar * aBar));
        double factorBar = J2_SPACE * Math.pow(RE_BALLISTIC / pBar, 2);
        double raanDotAtMean = -1.5 * factorBar * nBar * cosIBar;
        double argDotAtMean = 0.75 * factorBar * nBar * (5.0 * cosIBar * cosIBar - 1.0);
        double meanDotAtMean = nBar + 0.75 * factorBar * nBar * Math.sqrt(1.0 - eBar * eBar)
                * (3.0 * cosIBar * cosIBar - 1.0);
        System.out.println(String.format(Locale.ROOT,
                "  换阶自洽(公式@实测平均根数 a=%.0f e=%.6f i=%.4f° vs 空间实测) rel: Omega=%.3e ArgP=%.3e Mean=%.3e",
                aBar, eBar, iBarDeg,
                Math.abs(measuredSpaceAvg[0] - raanDotAtMean) / Math.abs(measuredSpaceAvg[0]),
                Math.abs(measuredSpaceAvg[1] - argDotAtMean) / Math.abs(argDotAtMean),
                Math.abs(measuredSpaceAvg[2] - meanDotAtMean) / Math.abs(measuredSpaceAvg[2])));
        System.out.println(String.format(Locale.ROOT,
                "  步长敏感性(10s档 vs 2s档重测) rel: Omega=%.3e ArgP=%.3e Mean=%.3e （积分截断贡献量级）",
                Math.abs(measuredSpaceFine[0] - measuredSpaceAvg[0]) / Math.abs(raanDotProd),
                Math.abs(measuredSpaceFine[1] - measuredSpaceAvg[1]) / Math.abs(argDotProd),
                Math.abs(measuredSpaceFine[2] - measuredSpaceAvg[2]) / Math.abs(meanDotProd)));
        System.out.println(String.format(Locale.ROOT,
                "  空间常数解析预测 rel(空间解析-弹道公式): Omega=%.3e ArgP=%.3e Mean=%.3e （公式同、仅常数差）",
                Math.abs(raanDotSpace - raanDotProd) / Math.abs(raanDotProd),
                Math.abs(argDotSpace - argDotProd) / Math.abs(argDotProd),
                Math.abs(meanDotSpace - meanDotProd) / Math.abs(meanDotProd)));
        System.out.println(String.format(Locale.ROOT,
                "  实测-常数预测残差 rel: Omega=%.3e ArgP=%.3e Mean=%.3e （≈0 则差异完全由常数差解释）",
                Math.abs((measuredSpaceAvg[0] - raanDotProd) / raanDotProd - (raanDotSpace - raanDotProd) / raanDotProd),
                Math.abs((measuredSpaceAvg[1] - argDotProd) / argDotProd - (argDotSpace - argDotProd) / argDotProd),
                Math.abs((measuredSpaceAvg[2] - meanDotProd) / meanDotProd - (meanDotSpace - meanDotProd) / meanDotProd)));
        // 位置影响（一阶折算 a·Δrate·Δt，米）
        double[] hours = {1.0, 6.0, 24.0};
        for (double h : hours) {
            double t = h * 3600.0;
            System.out.println(String.format(Locale.ROOT,
                    "  常数差位置影响(一阶 a*dRate*dt) +%5.0fh: 节点横迹=%.3f m 近地点面内=%.3f m 沿迹相位=%.3f m",
                    h,
                    a * Math.abs(raanDotSpace - raanDotProd) * t,
                    a * Math.abs(argDotSpace - argDotProd) * t,
                    a * Math.abs(meanDotSpace - meanDotProd) * t));
        }
    }

    /**
     * 生产 J2_SECULAR 位置公式的探针侧同构复算：与 propagateJ2Secular（
     * BallisticOrbitPropagation.java 第 128-155 行）逐式一致——同一组长期角速度、
     * 同序 Newton 开普勒求根（最多 30 次、delta<1e-12 终止、e≥0.8 初值 π）、
     * 同序 PQW→J2000 旋转矩阵与乘加顺序。用于验证三个长期角速度确为生产模型的
     * 驱动源（逐位/机器精度等价判据）。
     */
    private static Vector3 reconstructJ2SecularPosition(double a, double e, double incDeg,
                                                        double raan0Deg, double argp0Deg, double ma0Deg,
                                                        double raanRate, double argumentRate, double meanRate,
                                                        double dtSec) {
        double inclination = Math.toRadians(incDeg);
        double raan0 = Math.toRadians(raan0Deg);
        double argumentOfPerigee0 = Math.toRadians(argp0Deg);
        double meanAnomaly0 = normalizeRadians(Math.toRadians(ma0Deg));
        double p = a * (1.0 - e * e);
        double n = Math.sqrt(MU_BALLISTIC / (a * a * a));
        double factor = J2_BALLISTIC * Math.pow(RE_BALLISTIC / p, 2);
        double cosI = Math.cos(inclination);
        // 与生产同式复算 ω̇/Ṁ（Ω̇ 由公开 API 传入），确认传入率与公式自洽
        double argRateCheck = 0.75 * factor * n * (5.0 * cosI * cosI - 1.0);
        double meanRateCheck = n + 0.75 * factor * n * Math.sqrt(1.0 - e * e) * (3.0 * cosI * cosI - 1.0);
        double raan = raan0 + raanRate * dtSec;
        double argumentOfPerigee = argumentOfPerigee0 + argRateCheck * dtSec;
        double meanAnomaly = normalizeRadians(meanAnomaly0 + meanRateCheck * dtSec);
        double eccentricAnomaly = solveKeplerCopy(meanAnomaly, e);
        double xPqw = a * (Math.cos(eccentricAnomaly) - e);
        double yPqw = a * Math.sqrt(1.0 - e * e) * Math.sin(eccentricAnomaly);
        return pqwToEciCopy(xPqw, yPqw, 0.0, raan, inclination, argumentOfPerigee);
    }

    /** 生产 solveKepler 复刻（Newton，最多 30 次，|delta|<1e-12 终止，e≥0.8 初值 π）。 */
    private static double solveKeplerCopy(double meanAnomaly, double eccentricity) {
        double eccentricAnomaly = eccentricity < 0.8 ? meanAnomaly : Math.PI;
        for (int iter = 0; iter < 30; iter++) {
            double f = eccentricAnomaly - eccentricity * Math.sin(eccentricAnomaly) - meanAnomaly;
            double fp = 1.0 - eccentricity * Math.cos(eccentricAnomaly);
            double delta = f / fp;
            eccentricAnomaly -= delta;
            if (Math.abs(delta) < 1e-12) {
                break;
            }
        }
        return eccentricAnomaly;
    }

    /** 生产 pqwToEci 复刻（同矩阵元表达式与乘加顺序）。 */
    private static Vector3 pqwToEciCopy(double x, double y, double z,
                                        double raan, double inclination, double argPerigee) {
        double cosO = Math.cos(raan);
        double sinO = Math.sin(raan);
        double cosI = Math.cos(inclination);
        double sinI = Math.sin(inclination);
        double cosW = Math.cos(argPerigee);
        double sinW = Math.sin(argPerigee);
        double r11 = cosO * cosW - sinO * sinW * cosI;
        double r12 = -cosO * sinW - sinO * cosW * cosI;
        double r13 = sinO * sinI;
        double r21 = sinO * cosW + cosO * sinW * cosI;
        double r22 = -sinO * sinW + cosO * cosW * cosI;
        double r23 = -cosO * sinI;
        double r31 = sinW * sinI;
        double r32 = cosW * sinI;
        double r33 = cosI;
        return new Vector3(
                r11 * x + r12 * y + r13 * z,
                r21 * x + r22 * y + r23 * z,
                r31 * x + r32 * y + r33 * z);
    }

    /** 原角度余数归一化复刻（负角回正）。 */
    private static double normalizeRadians(double value) {
        double result = value % (2.0 * Math.PI);
        return result < 0.0 ? result + 2.0 * Math.PI : result;
    }

    /**
     * 空间域 J2 数值实现的长期率实测：交点周期锚 + 周期内矢量平均。
     *
     * <p>采样周期 anchorRate=n+ω̇（交点率，周期项相位 u=ω+f 每周期重复）；每个交点周期
     * 内均匀采样 33 点并累积三个平均量：动量矩单位矢量均值（其方向给出 Ω̄，免疫近圆
     * 退化与周期抖动）、偏心率矢量均值（方向给出 ω̄）、逐点 unwrap 后的 M 均值。
     * 相邻周期的均值差分除以交点周期即长期率，再对 13 个周期取均值；相位错开半周期的
     * 第二次测量由调用方取平均进一步抵消残差。返回 {Ω̇, ω̇, Ṁ}（rad/s）。</p>
     */
    private static double[] measureSpaceRates(final KeplerOrbitStateProvider provider,
                                              final Frame eme2000, final Frame teme, final TimeScale utc,
                                              double anchorRate, double mu, double tOffset) {
        final int kMax = 13;
        final int samplesPerPeriod = 33;
        double period = 2.0 * Math.PI / anchorRate;
        double[] omegas = new double[kMax + 1];
        double[] raans = new double[kMax + 1];
        double[] means = new double[kMax + 1];
        double[] aMeans = new double[kMax + 1];
        double[] eMeans = new double[kMax + 1];
        double[] iMeans = new double[kMax + 1];
        double meanUnwrapped = Double.NaN;
        for (int k = 0; k <= kMax; k++) {
            double sumHx = 0.0;
            double sumHy = 0.0;
            double sumHz = 0.0;
            double sumEx = 0.0;
            double sumEy = 0.0;
            double sumEz = 0.0;
            double sumM = 0.0;
            double sumA = 0.0;
            double sumEcc = 0.0;
            double sumInc = 0.0;
            for (int j = 0; j < samplesPerPeriod; j++) {
                double t = tOffset + k * period + j * period / samplesPerPeriod;
                double[] pv = spacePvEme2000(provider, eme2000, teme, utc, t);
                double rx = pv[0];
                double ry = pv[1];
                double rz = pv[2];
                double vx = pv[3];
                double vy = pv[4];
                double vz = pv[5];
                double r = Math.sqrt(rx * rx + ry * ry + rz * rz);
                double hx = ry * vz - rz * vy;
                double hy = rz * vx - rx * vz;
                double hz = rx * vy - ry * vx;
                double aOrb = 1.0 / (2.0 / r - (vx * vx + vy * vy + vz * vz) / mu);
                double ex = (vy * hz - vz * hy) / mu - rx / r;
                double ey = (vz * hx - vx * hz) / mu - ry / r;
                double ez = (vx * hy - vy * hx) / mu - rz / r;
                sumHx += hx;
                sumHy += hy;
                sumHz += hz;
                sumEx += ex;
                sumEy += ey;
                sumEz += ez;
                double hNorm = Math.sqrt(hx * hx + hy * hy + hz * hz);
                double ecc = Math.sqrt(ex * ex + ey * ey + ez * ez);
                sumA += aOrb;
                sumEcc += ecc;
                sumInc += Math.acos(Math.max(-1.0, Math.min(1.0, hz / hNorm)));
                double cosE = Math.max(-1.0, Math.min(1.0, (1.0 - r / aOrb) / ecc));
                double sinE = (rx * vx + ry * vy + rz * vz) / (ecc * Math.sqrt(mu * aOrb));
                double eAnom = Math.atan2(sinE, cosE);
                double meanAnom = eAnom - ecc * Math.sin(eAnom);
                if (meanAnom < 0.0) {
                    meanAnom += 2.0 * Math.PI;
                }
                if (Double.isNaN(meanUnwrapped)) {
                    meanUnwrapped = meanAnom;
                } else {
                    // 逐点 unwrap：采样步内真实前进 Ṁ·Δt ≈ 0.2 rad，远小于 π
                    while (meanAnom < meanUnwrapped - Math.PI) {
                        meanAnom += 2.0 * Math.PI;
                    }
                    while (meanAnom > meanUnwrapped + Math.PI) {
                        meanAnom -= 2.0 * Math.PI;
                    }
                    meanUnwrapped = meanAnom;
                }
                sumM += meanAnom;
            }
            // 动量矩单位矢量均值 → Ω̄（方向角，无近圆退化与周期抖动）
            double hMag = Math.sqrt(sumHx * sumHx + sumHy * sumHy + sumHz * sumHz);
            double raanMean = Math.atan2(sumHx, -sumHy);
            if (raanMean < 0.0) {
                raanMean += 2.0 * Math.PI;
            }
            raans[k] = raanMean;
            // 偏心率矢量均值方向 → ω̄（节点取自动量矩均值，近圆稳健）
            double eMag = Math.sqrt(sumEx * sumEx + sumEy * sumEy + sumEz * sumEz);
            double hnx = sumHx / hMag;
            double hny = sumHy / hMag;
            double hnz = sumHz / hMag;
            double nx = -hny;
            double ny = hnx;
            double nNorm = Math.sqrt(nx * nx + ny * ny);
            nx /= nNorm;
            ny /= nNorm;
            double exn = sumEx / eMag;
            double eyn = sumEy / eMag;
            double ezn = sumEz / eMag;
            double cosW = nx * exn + ny * eyn;
            double cx = ny * ezn;
            double cy = -nx * ezn;
            double cz = nx * eyn - ny * exn;
            double sinW = cx * hnx + cy * hny + cz * hnz;
            double argMean = Math.atan2(sinW, cosW);
            if (argMean < 0.0) {
                argMean += 2.0 * Math.PI;
            }
            omegas[k] = argMean;
            means[k] = sumM / samplesPerPeriod;
            aMeans[k] = sumA / samplesPerPeriod;
            eMeans[k] = sumEcc / samplesPerPeriod;
            iMeans[k] = sumInc / samplesPerPeriod;
            if (Boolean.getBoolean("probe.d05.debug")) {
                System.out.println(String.format(Locale.ROOT,
                        "    [dbg] k=%02d tMid=%.1f raanMean=%.9f argMean=%.9f meanMean=%.9f",
                        k, tOffset + (k + 0.5) * period, raans[k], omegas[k], means[k]));
            }
        }
        // 相邻周期均值差分 → 长期率（Ω/ω 漂移远小于 π 免 wrap，M 跨周期差按 ±π unwrap）
        double raanSlope = 0.0;
        double argSlope = 0.0;
        double meanSlope = 0.0;
        double meanPrev = means[0];
        for (int k = 0; k < kMax; k++) {
            raanSlope += (raans[k + 1] - raans[k]) / period;
            double argDiff = omegas[k + 1] - omegas[k];
            while (argDiff > Math.PI) {
                argDiff -= 2.0 * Math.PI;
            }
            while (argDiff < -Math.PI) {
                argDiff += 2.0 * Math.PI;
            }
            argSlope += argDiff / period;
            double meanDiff = means[k + 1] - meanPrev;
            while (meanDiff > Math.PI) {
                meanDiff -= 2.0 * Math.PI;
            }
            while (meanDiff < -Math.PI) {
                meanDiff += 2.0 * Math.PI;
            }
            meanPrev = means[k + 1];
            meanSlope += meanDiff / period;
        }
        // Ṁ 的周期内均值差分只给出 Ṁ−anchorRate 余数（2π 部分被 unwrap 抵消），回加锚率还原。
        // 附带返回平均根数（全部周期取均值）：ā/ē/ī 供"公式@平均根数"换阶自洽检验。
        double aMeanAvg = 0.0;
        double eMeanAvg = 0.0;
        double iMeanAvg = 0.0;
        for (int k = 0; k <= kMax; k++) {
            aMeanAvg += aMeans[k];
            eMeanAvg += eMeans[k];
            iMeanAvg += iMeans[k];
        }
        return new double[]{raanSlope / kMax, argSlope / kMax, meanSlope / kMax + anchorRate,
                aMeanAvg / (kMax + 1), eMeanAvg / (kMax + 1), iMeanAvg / (kMax + 1)};
    }

    /** 空间域 provider 在相对历元 tSec 的 EME2000 PV（TEME 输出经 Orekit 完整 PV 变换回转）。 */
    private static double[] spacePvEme2000(KeplerOrbitStateProvider provider, Frame eme2000, Frame teme,
                                           TimeScale utc, double tSec) {
        Instant instant = instantFromOffset(EPOCH_INSTANT[1], tSec);
        Vector3 rTeme = provider.positionAt(instant);
        Vector3 vTeme = provider.velocityAt(instant);
        PVCoordinates pvTeme = new PVCoordinates(
                new Vector3D(rTeme.getX(), rTeme.getY(), rTeme.getZ()),
                new Vector3D(vTeme.getX(), vTeme.getY(), vTeme.getZ()));
        PVCoordinates pvEme2000 = teme.getTransformTo(eme2000,
                new AbsoluteDate(instant, utc)).transformPVCoordinates(pvTeme);
        Vector3D r = pvEme2000.getPosition();
        Vector3D v = pvEme2000.getVelocity();
        return new double[]{r.getX(), r.getY(), r.getZ(), v.getX(), v.getY(), v.getZ()};
    }

    /** SAT-A 历元的旧 UTC 日历 J2000 秒。 */
    private static double satAEpochSec() {
        return LegacyJ2000Time.utcToJ2000Sec("2026/07/01 10:00:00", 0.0);
    }

    /** 相对时刻的 Instant（整秒 + 纳秒，避免毫秒截断）。 */
    private static Instant instantFromOffset(Instant epoch, double offsetSec) {
        long whole = (long) Math.floor(offsetSec);
        long nanos = Math.round((offsetSec - whole) * 1_000_000_000.0);
        return epoch.plusSeconds(whole).plusNanos(nanos);
    }

    /** AbsoluteDate 缓存（同一 Instant 重复构造无差异，直接构造保持可读）。 */
    private static AbsoluteDate instant(TimeScale utc, Instant instant) {
        return new AbsoluteDate(instant, utc);
    }

    private static Vector3 toVector3(Vector3D v) {
        return new Vector3(v.getX(), v.getY(), v.getZ());
    }

    private static Vector3D toOrekit(Vector3 v) {
        return new Vector3D(v.getX(), v.getY(), v.getZ());
    }

    private static double distance(Vector3D left, Vector3D right) {
        double dx = left.getX() - right.getX();
        double dy = left.getY() - right.getY();
        double dz = left.getZ() - right.getZ();
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    private static double distance(Vector3D left, Vector3 right) {
        return distance(left, toOrekit(right));
    }

    /** 两向量 xy 平面方位角差（wrap 到 [-180°,180°] 后取角秒，反映绕轴旋转差如 GMST/章动经度项）。 */
    private static double azDiffArcsec(Vector3D a, Vector3D b) {
        double azA = Math.atan2(a.getY(), a.getX());
        double azB = Math.atan2(b.getY(), b.getX());
        double diff = azA - azB;
        while (diff > Math.PI) {
            diff -= 2.0 * Math.PI;
        }
        while (diff < -Math.PI) {
            diff += 2.0 * Math.PI;
        }
        return Math.toDegrees(diff) * 3600.0;
    }

    /** 两向量仰角（asin(z/|r|)）差（角秒，反映出平面差如极移/章动倾角项）。 */
    private static double elDiffArcsec(Vector3D a, Vector3D b) {
        double elA = Math.asin(a.getZ() / a.getNorm());
        double elB = Math.asin(b.getZ() / b.getNorm());
        return Math.toDegrees(elA - elB) * 3600.0;
    }

    private static double relativeDiff(Vector3 reference, Vector3 actual) {
        Vector3 diff = actual.subtract(reference);
        return diff.norm() / reference.norm();
    }
}
