package com.runisys.orbit.spacevisibility.domain.ballistic.visibility;

import com.runisys.orbit.spacevisibility.api.ballistic.VisibilityRequest;
import com.runisys.orbit.spacevisibility.application.ballistic.BallisticVisibilityService;
import com.runisys.orbit.spacevisibility.domain.ballistic.propagation.BallisticOrbitPropagation;
import com.runisys.orbit.spacevisibility.domain.geometry.GeometryMath;
import com.runisys.orbit.spacevisibility.domain.geometry.Vector3;
import com.runisys.orbit.spacevisibility.domain.orbit.OrbitDefinition;
import com.runisys.orbit.spacevisibility.domain.orbit.OrbitPropagationTool;
import com.runisys.orbit.spacevisibility.domain.orbit.OrbitTime;
import com.runisys.orbit.spacevisibility.domain.payload.PayloadConstraint;
import com.runisys.orbit.spacevisibility.domain.payload.PayloadConstraintMath;
import com.runisys.orbit.spacevisibility.domain.payload.PayloadType;
import com.runisys.orbit.spacevisibility.domain.payload.StandardPayloads;
import com.runisys.orbit.spacevisibility.infrastructure.ballistic.files.TrajectoryFileResolver;
import java.io.IOException;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import static com.runisys.orbit.spacevisibility.domain.ballistic.visibility.BallisticArcSupport.arcDurationSec;
import static com.runisys.orbit.spacevisibility.domain.ballistic.visibility.BallisticArcSupport.arcPointCount;
import static com.runisys.orbit.spacevisibility.domain.ballistic.visibility.BallisticSampledWindows.interpolateBallistic;
import static com.runisys.orbit.spacevisibility.domain.ballistic.visibility.BallisticSampledWindows.sortedBallistic;
import static com.runisys.orbit.spacevisibility.domain.ballistic.visibility.BallisticVisibilityGeometry.isStandardTargetObservable;
import static com.runisys.orbit.spacevisibility.domain.ballistic.visibility.BallisticVisibilityGeometry.sunDirectionEci;
import static com.runisys.orbit.spacevisibility.domain.ballistic.visibility.OrbitCalculator.ballisticPointToEciAtTime;
import static com.runisys.orbit.spacevisibility.domain.ballistic.visibility.OrbitCalculator.ecefToGeodetic;
import static com.runisys.orbit.spacevisibility.domain.ballistic.visibility.OrbitCalculator.eciToEcefPos;
import static com.runisys.orbit.spacevisibility.domain.ballistic.visibility.OrbitCalculator.j2000ToUtcMillis;
import static com.runisys.orbit.spacevisibility.domain.ballistic.visibility.OrbitCalculator.propagateAtAbsolute;
import static com.runisys.orbit.spacevisibility.domain.ballistic.visibility.OrbitCalculator.toDomainVector;
import com.runisys.orbit.spacevisibility.domain.ballistic.visibility.OrbitCalculator.BallisticPoint;
import com.runisys.orbit.spacevisibility.domain.ballistic.visibility.OrbitCalculator.LaunchOffsetCalcResult;
import com.runisys.orbit.spacevisibility.domain.ballistic.visibility.OrbitCalculator.LaunchSearchResultV2;
import com.runisys.orbit.spacevisibility.domain.ballistic.visibility.OrbitCalculator.OrbitElements;
import com.runisys.orbit.spacevisibility.domain.ballistic.visibility.OrbitCalculator.OrbitModel;
import com.runisys.orbit.spacevisibility.domain.ballistic.visibility.OrbitCalculator.ParsedBallisticCsv;
import com.runisys.orbit.spacevisibility.domain.ballistic.visibility.OrbitCalculator.SatelliteVisibilityResult;

/**
 * 窗口计算说明第四版的核验探针（地面目标页）。与产品搜索同包，仅为调用包内几何函数；
 * 不修改任何产品代码。第一步按页面默认参数走真实搜索服务；第二步把对空载荷改为朝下再搜一次；
 * 第三步对同一请求并列比较阶段约束结果；第四步用与搜索完全相同的标准判定入口复算边界点和
 * “对地可见、对空不可见”等样本的中间量。
 */
public final class GroundWindowProbe {
    private static final String GROUND = "GROUND";
    private static final String SPACE = "SPACE";
    private static final OrbitModel MODEL = OrbitModel.J2_NUMERICAL;

    private GroundWindowProbe() {
    }

    public static void main(String[] args) throws IOException {
        String csv = args[0];
        OrbitCalculator.utcOffsetSec = 0.0;
        ParsedBallisticCsv parsed = TrajectoryFileResolver.parseBallisticCsvWithReference(csv);
        System.out.println("== STEP0 trajectory ==");
        System.out.println("file=" + Paths.get(csv).getFileName());
        System.out.println("referenceUtc=" + parsed.referenceUtc + " points=" + parsed.points.size()
                + " firstT=" + parsed.points.get(0).tSec + " lastT=" + parsed.points.get(parsed.points.size() - 1).tSec);
        double[] geo0 = geo(parsed.points.get(0));
        double[] geo1 = geo(parsed.points.get(parsed.points.size() - 1));
        System.out.println(String.format(Locale.ROOT, "launch lat=%.4f lon=%.4f h=%.1f m; end lat=%.4f lon=%.4f h=%.1f m",
                geo0[0], geo0[1], geo0[2], geo1[0], geo1[1], geo1[2]));

        // 第一步：与页面默认提交等价（默认双星，各带一个默认对地和一个默认对空载荷）。
        long started = System.nanoTime();
        LaunchSearchResultV2 page = new BallisticVisibilityService().search(request(csv, false));
        System.out.println("== STEP1 page-default search ==");
        System.out.println("referenceUtc=" + page.referenceUtc + " candidates=" + page.allResults.size()
                + " phaseResults=" + (page.phaseAllResults == null ? "null" : String.valueOf(page.phaseAllResults.size()))
                + " elapsedMs=" + (System.nanoTime() - started) / 1000000L);
        printTypes(page.allResults);

        // 第一步补充：页面打开时的初始“示例配置”——每颗星只有一个对空类型载荷，俯仰窗口已被示例改为 -90~0 度。
        started = System.nanoTime();
        LaunchSearchResultV2 example = new BallisticVisibilityService().search(exampleRequest(csv));
        System.out.println("== STEP1b page-initial-example search (single SPACE payload, elevation -90..0) ==");
        System.out.println("elapsedMs=" + (System.nanoTime() - started) / 1000000L);
        printTypes(example.allResults);

        // 第二步：仅把对空载荷的俯仰窗口改为朝下、跟踪角速度改为不限，其余保持默认。
        started = System.nanoTime();
        LaunchSearchResultV2 down = new BallisticVisibilityService().search(request(csv, true));
        System.out.println("== STEP2 down-looking SPACE search ==");
        System.out.println("elapsedMs=" + (System.nanoTime() - started) / 1000000L);
        printTypes(down.allResults);
        LaunchOffsetCalcResult bestGround = best(down.allResults, GROUND);
        LaunchOffsetCalcResult bestSpace = best(down.allResults, SPACE);

        // 第三步：同一份卫星与载荷，目标声明为弹道目标（助推 60 秒、再入从 800 秒开始、最低海拔 0 米），
        // 并多带一个“对地精跟”载荷，比较同一发射偏移下的原始弧段与阶段约束弧段。
        System.out.println("== STEP3 phase-constrained search ==");
        VisibilityRequest phaseRequest = request(csv, true);
        phaseRequest.getSatellites().get(0).getPayloads().add(payload("SAT-A-P4", "对地精跟", GROUND));
        phaseRequest.getSatellites().get(1).getPayloads().add(payload("SAT-B-P4", "对地精跟", GROUND));
        for (VisibilityRequest.SatelliteDef satellite : phaseRequest.getSatellites()) {
            // 第三个载荷即新加的“对地精跟”，其余参数与默认对地相同，只有相机角色不同。
            satellite.getPayloads().get(2).setCameraRole("FINE_TRACKING");
        }
        VisibilityRequest.BallisticDef phaseDef = phaseRequest.getBallistics().get(0);
        phaseDef.setTargetType("BALLISTIC");
        phaseDef.setBoostDurationSec(60.0);
        phaseDef.setReentryStartSec(800.0);
        phaseDef.setMinimumAltitudeM(0.0);
        LaunchSearchResultV2 phase = new BallisticVisibilityService().search(phaseRequest);
        System.out.println("phaseCandidates=" + (phase.phaseAllResults == null ? "null" : String.valueOf(phase.phaseAllResults.size())));
        printTypes(phase.phaseAllResults);
        long fixedOffset = bestGround.offsetSecond;
        LaunchOffsetCalcResult rawFixed = at(phase.allResults, fixedOffset);
        LaunchOffsetCalcResult phaseFixed = at(phase.phaseAllResults, fixedOffset);
        System.out.println("-- fixed offset=" + fixedOffset + " launchUtc=" + rawFixed.launchTimeUtc);
        System.out.println("raw arcs:");
        printArcs(rawFixed);
        System.out.println("phase arcs:");
        printArcs(phaseFixed);

        // 第四步：单点中间量；第五步俯仰普查与第六步视锥量化为高耗普查段
        // （逐候选 fresh-bind 全程积分），窗口级判据只需 STEP1-3，可用
        // -Dprobe.surveys=false 跳过（D03 判据实测使用）。
        boolean surveys = !"false".equals(System.getProperty("probe.surveys", "true"));
        if (surveys) {
            System.out.println("== STEP4 single points ==");
            step4(parsed, request(csv, true).toSatellites(), bestGround);
            if (bestSpace.offsetSecond != bestGround.offsetSecond) {
                step4(parsed, request(csv, true).toSatellites(), bestSpace);
            }

            // 第五步：普查全部 361 个候选、两颗卫星中斜距落在 1000~4000 km 的采样点，看俯仰角是否进入过默认对空窗口。
            System.out.println("== STEP5 elevation survey over all candidates ==");
            step5(parsed, request(csv, false).toSatellites());

            // 第六步：视锥影响量化。在全部 361 个候选上按产品同款标准对地判定逐点复算，
            // 统计判可见采样点落在旧视锥（57.5°/65.0° 天底半角）内外的数量，
            // 并按“可见 且 在锥内”重算逐候选累计时长与最优偏移，与不加锥的标准结果对照。
            System.out.println("== STEP6 cone impact survey over all candidates ==");
            step6(parsed, request(csv, false).toSatellites());
        } else {
            System.out.println("== STEP4/5/6 skipped by -Dprobe.surveys=false（D03 窗口级判据仅用 STEP1-3） ==");
        }
    }

    private static void step6(ParsedBallisticCsv parsed, List<OrbitElements> satellites) {
        List<BallisticPoint> samples = interpolateBallistic(sortedBallistic(parsed.points), 1.0);
        PayloadConstraint ground = constraint(payload("P1", "对地", GROUND));
        double[] coneHalf = {57.5, 65.0};
        long standardVisible = 0L;
        long[] coneVisible = new long[coneHalf.length];
        double bestStandard = 0.0;
        double[] bestCone = new double[coneHalf.length];
        long bestStandardOffset = 0;
        long[] bestConeOffset = new long[coneHalf.length];
        double standardTotalAll = 0.0;
        double[] coneTotalAll = new double[coneHalf.length];
        int candidatesWithStandard = 0;
        int[] candidatesWithCone = new int[coneHalf.length];
        double standardBestTotalAtProductBest = 0.0;
        for (int candidate = 0; candidate < 361; candidate++) {
            long offset = -500L + 10L * candidate;
            double launch = parsed.referenceEpochSec + offset;
            double standardDuration = 0.0;
            double[] coneDuration = new double[coneHalf.length];
            for (OrbitElements elements : satellites) {
                OrbitPropagationTool tool = BallisticOrbitPropagation.bind(definition(elements));
                double runStartStandard = Double.NaN;
                double lastStandard = Double.NaN;
                int runLengthStandard = 0;
                double[] runStartCone = new double[coneHalf.length];
                double[] lastCone = new double[coneHalf.length];
                int[] runLengthCone = new int[coneHalf.length];
                for (int i = 0; i < samples.size(); i++) {
                    Sample sample = evaluate(elements, tool, samples, i, launch);
                    double t = samples.get(i).tSec;
                    boolean visible = sample.visible(ground);
                    if (visible) {
                        standardVisible++;
                        if (runLengthStandard == 0) runStartStandard = t;
                        lastStandard = t;
                        runLengthStandard++;
                    } else if (runLengthStandard >= 2) {
                        standardDuration += lastStandard - runStartStandard;
                        runLengthStandard = 0;
                    } else {
                        runLengthStandard = 0;
                    }
                    for (int c = 0; c < coneHalf.length; c++) {
                        boolean inCone = visible && sample.offNadirDeg <= coneHalf[c];
                        if (inCone) {
                            coneVisible[c]++;
                            if (runLengthCone[c] == 0) runStartCone[c] = t;
                            lastCone[c] = t;
                            runLengthCone[c]++;
                        } else if (runLengthCone[c] >= 2) {
                            coneDuration[c] += lastCone[c] - runStartCone[c];
                            runLengthCone[c] = 0;
                        } else {
                            runLengthCone[c] = 0;
                        }
                    }
                }
                if (runLengthStandard >= 2) standardDuration += lastStandard - runStartStandard;
                for (int c = 0; c < coneHalf.length; c++) {
                    if (runLengthCone[c] >= 2) coneDuration[c] += lastCone[c] - runStartCone[c];
                }
            }
            standardTotalAll += standardDuration;
            if (standardDuration > 0.0) candidatesWithStandard++;
            if (standardDuration > bestStandard) {
                bestStandard = standardDuration;
                bestStandardOffset = offset;
            }
            if (offset == 2610L) standardBestTotalAtProductBest = standardDuration;
            for (int c = 0; c < coneHalf.length; c++) {
                coneTotalAll[c] += coneDuration[c];
                if (coneDuration[c] > 0.0) candidatesWithCone[c]++;
                if (coneDuration[c] > bestCone[c]) {
                    bestCone[c] = coneDuration[c];
                    bestConeOffset[c] = offset;
                }
            }
        }
        System.out.println(String.format(Locale.ROOT,
                "standardVisibleSamples=%d cone57.5=%d cone65=%d visibleOutside57.5=%d (%.2f%%) visibleOutside65=%d (%.2f%%)",
                standardVisible, coneVisible[0], coneVisible[1],
                standardVisible - coneVisible[0], 100.0 * (standardVisible - coneVisible[0]) / Math.max(1, standardVisible),
                standardVisible - coneVisible[1], 100.0 * (standardVisible - coneVisible[1]) / Math.max(1, standardVisible)));
        System.out.println(String.format(Locale.ROOT,
                "totalAll standard=%.1f cone57.5=%.1f cone65=%.1f candidatesWithWindows standard=%d cone57.5=%d cone65=%d",
                standardTotalAll, coneTotalAll[0], coneTotalAll[1], candidatesWithStandard, candidatesWithCone[0], candidatesWithCone[1]));
        System.out.println(String.format(Locale.ROOT,
                "best standard: offset=%+d dur=%.1f s | best cone57.5: offset=%+d dur=%.1f s | best cone65: offset=%+d dur=%.1f s",
                bestStandardOffset, bestStandard, bestConeOffset[0], bestCone[0], bestConeOffset[1], bestCone[1]));
        System.out.println(String.format(Locale.ROOT,
                "probe standard total at product best offset +2610 = %.1f s (product reported 1328.9 s)",
                standardBestTotalAtProductBest));
    }

    private static void step5(ParsedBallisticCsv parsed, List<OrbitElements> satellites) {
        List<BallisticPoint> samples = interpolateBallistic(sortedBallistic(parsed.points), 1.0);
        for (OrbitElements elements : satellites) {
            OrbitPropagationTool tool = BallisticOrbitPropagation.bind(definition(elements));
            double maxElevation = -Double.MAX_VALUE;
            double minElevation = Double.MAX_VALUE;
            long inRange = 0L;
            long inDefaultSpaceElevationWindow = 0L;
            for (int candidate = 0; candidate < 361; candidate++) {
                double launch = parsed.referenceEpochSec + (-500L + 10L * candidate);
                for (BallisticPoint point : samples) {
                    double absoluteTime = launch + point.tSec;
                    OrbitCalculator.Vector3 satellite = propagateAtAbsolute(elements, absoluteTime, MODEL);
                    OrbitCalculator.Vector3 target = ballisticPointToEciAtTime(point, absoluteTime);
                    Vector3 los = toDomainVector(target.subtract(satellite));
                    double rangeM = los.norm();
                    if (rangeM < 1_000_000.0 || rangeM > 4_000_000.0) continue;
                    inRange++;
                    Vector3 velocity = tool.velocityAt(OrbitTime.legacyJ2000(absoluteTime, OrbitCalculator.utcOffsetSec),
                            OrbitDefinition.Frame.J2000);
                    double elevation = PayloadConstraintMath.lvlhAngles(toDomainVector(satellite), velocity, los).elevationDeg;
                    maxElevation = Math.max(maxElevation, elevation);
                    minElevation = Math.min(minElevation, elevation);
                    if (elevation >= -4.0 && elevation <= 60.0) inDefaultSpaceElevationWindow++;
                }
            }
            System.out.println(String.format(Locale.ROOT,
                    "satellite=%s samplesInRange=%d elevationMin=%.4f elevationMax=%.4f samplesInsideDefaultSpaceElevation[-4,60]=%d",
                    elements.satelliteId, inRange, minElevation, maxElevation, inDefaultSpaceElevationWindow));
        }
    }

    private static double[] geo(BallisticPoint point) {
        return ecefToGeodetic(new OrbitCalculator.Vector3(point.ecefX, point.ecefY, point.ecefZ));
    }

    /** 与页面“计算可见窗口”等价的请求：默认双星、示例弹道、361 个发射偏移、J2 数值积分、1 秒采样。 */
    private static VisibilityRequest request(String csv, boolean spaceLookingDown) {
        VisibilityRequest request = new VisibilityRequest();
        request.setStartOffsetSec(-500L);
        request.setStepSizeSec(10L);
        request.setNumCalculations(361L);
        request.setTargetSampleStepSec(1.0);
        request.setTrajectoryPointOutput(1);
        request.setOrbitModel("J2_NUMERICAL");
        VisibilityRequest.BallisticDef def = new VisibilityRequest.BallisticDef();
        def.setCsvPath(csv);
        def.setTargetId("TGT-1");
        def.setTargetName("目标1");
        request.setBallistics(Collections.singletonList(def));
        request.setSatellites(Arrays.asList(satellite("SAT-A", 30.0, spaceLookingDown),
                satellite("SAT-B", 0.0, spaceLookingDown)));
        return request;
    }

    /** 页面初始示例配置：replaceManualSatellites(..., true) 先加一个默认对空载荷，再把俯仰窗口改成 -90~0 度。 */
    private static VisibilityRequest exampleRequest(String csv) {
        VisibilityRequest request = request(csv, false);
        for (VisibilityRequest.SatelliteDef satellite : request.getSatellites()) {
            VisibilityRequest.PayloadDef example = payload(satellite.getSatelliteId() + "-P1", "载荷1", SPACE);
            example.setElevationMinDeg(-90.0);
            example.setElevationMaxDeg(0.0);
            satellite.setPayloads(new ArrayList<VisibilityRequest.PayloadDef>(Collections.singletonList(example)));
        }
        return request;
    }

    private static VisibilityRequest.SatelliteDef satellite(String id, double meanAnomalyDeg, boolean spaceLookingDown) {
        VisibilityRequest.SatelliteDef satellite = new VisibilityRequest.SatelliteDef();
        satellite.setSatelliteId(id);
        satellite.setName(id);
        satellite.setSemiMajorAxisM(7530612.0);
        satellite.setEccentricity(0.00085);
        satellite.setInclinationDeg(64.8);
        satellite.setRaanDeg(120.0);
        satellite.setArgumentOfPerigeeDeg(270.0);
        satellite.setMeanAnomalyDeg(meanAnomalyDeg);
        satellite.setEpochUtc("2026/07/01 10:00:00.000");
        VisibilityRequest.PayloadDef space = payload(id + "-P2", "对空", SPACE);
        if (spaceLookingDown) {
            space.setElevationMinDeg(-60.0);
            space.setElevationMaxDeg(-5.0);
            space.setAngleRateDegPerSec(-1.0);
        }
        // 可变列表：第三步还要往同一颗星上追加“对地精跟”载荷。
        satellite.setPayloads(new ArrayList<VisibilityRequest.PayloadDef>(
                Arrays.asList(payload(id + "-P1", "对地", GROUND), space)));
        return satellite;
    }

    /** 与前端 createDefaultPayload 一致的标准载荷默认值；相机角色留空即监视引导。 */
    private static VisibilityRequest.PayloadDef payload(String id, String name, String type) {
        boolean space = SPACE.equals(type);
        VisibilityRequest.PayloadDef payload = new VisibilityRequest.PayloadDef();
        payload.setPayloadId(id);
        payload.setPayloadName(name);
        payload.setPayloadType(type);
        payload.setMinDistanceKm(1000.0);
        payload.setMaxDistanceKm(4000.0);
        payload.setAzimuthMinDeg(space ? 90.0 : null);
        payload.setAzimuthMaxDeg(space ? 270.0 : null);
        payload.setElevationMinDeg(space ? -4.0 : -91.0);
        payload.setElevationMaxDeg(space ? 60.0 : 0.0);
        payload.setAngleRateDegPerSec(space ? 0.3 : 1.0);
        payload.setSunAvoidHalfAngleDeg(space ? 90.0 : 45.0);
        payload.setStartupAngleRateDegPerSec(space ? 0.07 : null);
        return payload;
    }

    /** 与搜索完全相同的约束对象：公里转米，0/-1 标记在入口归一。 */
    private static PayloadConstraint constraint(VisibilityRequest.PayloadDef def) {
        return def.toStandardConstraint();
    }

    /** 与响应适配器一致：按弧段 payloadType 过滤后逐弧段相加；非正时长有点数时回退点数。 */
    private static double total(LaunchOffsetCalcResult calc, String type) {
        double duration = 0.0;
        long points = 0L;
        for (SatelliteVisibilityResult arc : calc.visibleSatellites) {
            if (!type.equals(arc.payloadType)) continue;
            duration += arcDurationSec(arc);
            points += arcPointCount(arc);
        }
        return duration <= 0.0 && points > 0L ? points : duration;
    }

    private static LaunchOffsetCalcResult best(List<LaunchOffsetCalcResult> all, String type) {
        LaunchOffsetCalcResult best = null;
        for (LaunchOffsetCalcResult calc : all) {
            if (best == null || total(calc, type) > total(best, type)) best = calc;
        }
        return best;
    }

    private static LaunchOffsetCalcResult at(List<LaunchOffsetCalcResult> all, long offsetSecond) {
        for (LaunchOffsetCalcResult calc : all) {
            if (calc.offsetSecond == offsetSecond) return calc;
        }
        throw new IllegalStateException("offset not found: " + offsetSecond);
    }

    private static void printTypes(List<LaunchOffsetCalcResult> all) {
        for (String type : new String[] {GROUND, SPACE}) {
            LaunchOffsetCalcResult best = best(all, type);
            int withWindows = 0;
            long firstOffset = Long.MAX_VALUE;
            long lastOffset = Long.MIN_VALUE;
            for (LaunchOffsetCalcResult calc : all) {
                if (total(calc, type) > 0.0) {
                    withWindows++;
                    firstOffset = Math.min(firstOffset, calc.offsetSecond);
                    lastOffset = Math.max(lastOffset, calc.offsetSecond);
                }
            }
            System.out.println(String.format(Locale.ROOT,
                    "type=%s bestOffset=%+d s bestLaunchUtc=%s bestTotal=%.1f s withWindows=%d offsets=[%+d, %+d]",
                    type, best.offsetSecond, best.launchTimeUtc, total(best, type), withWindows, firstOffset, lastOffset));
            StringBuilder line = new StringBuilder("  neighbours:");
            for (LaunchOffsetCalcResult calc : all) {
                if (Math.abs(calc.offsetSecond - best.offsetSecond) <= 30L) {
                    line.append(String.format(Locale.ROOT, " %+d->%.1f", calc.offsetSecond, total(calc, type)));
                }
            }
            System.out.println(line);
            for (SatelliteVisibilityResult arc : best.visibleSatellites) {
                if (type.equals(arc.payloadType)) printArc(arc);
            }
        }
    }

    private static void printArc(SatelliteVisibilityResult arc) {
        System.out.println(String.format(Locale.ROOT,
                "  arc %s %s(%s) #%d rel=[%.1f s, %.1f s] dur=%.1f s points=%d utc=[%s, %s] role=%s phases=%s",
                arc.satelliteId, arc.payloadId, arc.payloadType, arc.arcIndex, arc.startRelativeTimeSec,
                arc.endRelativeTimeSec, arcDurationSec(arc), arcPointCount(arc), j2000ToUtcMillis(arc.startJ2000Sec),
                j2000ToUtcMillis(arc.endJ2000Sec), arc.cameraRole, arc.flightPhases));
    }

    private static void printArcs(LaunchOffsetCalcResult calc) {
        for (SatelliteVisibilityResult arc : calc.visibleSatellites) printArc(arc);
    }

    private static OrbitElements elementOf(List<OrbitElements> satellites, String satelliteId) {
        for (OrbitElements elements : satellites) {
            if (satelliteId.equals(elements.satelliteId)) return elements;
        }
        throw new IllegalStateException("satellite not found: " + satelliteId);
    }

    private static String describe(List<BallisticPoint> samples, int index) {
        return index < 0 ? "none" : String.format(Locale.ROOT, "t=%.1f", samples.get(index).tSec);
    }

    /** 对最优候选逐秒复算两种载荷，列出首个“仅对地可见”“仅对空可见”“仅太阳回避不同”的采样点及弧段首末边界。 */
    private static void step4(ParsedBallisticCsv parsed, List<OrbitElements> satellites,
                              LaunchOffsetCalcResult best) throws IOException {
        String satelliteId = null;
        double arcStart = Double.NaN;
        double arcEnd = Double.NaN;
        for (SatelliteVisibilityResult arc : best.visibleSatellites) {
            if (GROUND.equals(arc.payloadType)) {
                satelliteId = arc.satelliteId;
                arcStart = arc.startRelativeTimeSec;
                arcEnd = arc.endRelativeTimeSec;
                break;
            }
        }
        System.out.println("-- candidate: offset=" + best.offsetSecond + " launchUtc=" + best.launchTimeUtc
                + " satellite=" + satelliteId + " firstGroundArcRel=[" + arcStart + ", " + arcEnd + "]");
        OrbitElements elements = elementOf(satellites, satelliteId);
        List<BallisticPoint> samples = interpolateBallistic(sortedBallistic(parsed.points), 1.0);
        OrbitPropagationTool tool = BallisticOrbitPropagation.bind(definition(elements));
        // 与第二步请求相同的两个载荷：默认对地 P1、朝下对空 P2；另加页面默认对空（P2 的默认值）作对照。
        VisibilityRequest.PayloadDef groundDef = payload("P1", "对地", GROUND);
        VisibilityRequest.PayloadDef downDef = payload("P2", "对空朝下", SPACE);
        downDef.setElevationMinDeg(-60.0);
        downDef.setElevationMaxDeg(-5.0);
        downDef.setAngleRateDegPerSec(-1.0);
        VisibilityRequest.PayloadDef defaultSpaceDef = payload("P2-default", "对空默认", SPACE);
        PayloadConstraint ground = constraint(groundDef);
        PayloadConstraint down = constraint(downDef);
        PayloadConstraint defaultSpace = constraint(defaultSpaceDef);
        int count = samples.size();
        boolean[] groundVisible = new boolean[count];
        boolean[] downVisible = new boolean[count];
        Sample[] cache = new Sample[count];
        for (int i = 0; i < count; i++) {
            cache[i] = evaluate(elements, tool, samples, i, best.launchTimeJ2000Sec);
            groundVisible[i] = cache[i].visible(ground);
            downVisible[i] = cache[i].visible(down);
        }
        int onlyGround = -1;
        int onlyDown = -1;
        int both = -1;
        int sunSplit = -1;
        for (int i = 0; i < count; i++) {
            if (groundVisible[i] && !downVisible[i] && onlyGround < 0) onlyGround = i;
            if (!groundVisible[i] && downVisible[i] && onlyDown < 0) onlyDown = i;
            if (groundVisible[i] && downVisible[i] && both < 0) both = i;
            // 太阳夹角落在 [45, 90)：对地（半角 45）允许而默认对空（半角 90）拒绝。
            if (cache[i].sunAngleDeg >= 45.0 && cache[i].sunAngleDeg < 90.0 && sunSplit < 0) sunSplit = i;
        }
        // 边界点：该星在此候选下每条对地、对空弧段的首末采样点及其外侧一秒。
        List<Integer> bounds = new ArrayList<Integer>();
        for (SatelliteVisibilityResult arc : best.visibleSatellites) {
            if (!satelliteId.equals(arc.satelliteId)) continue;
            int start = (int) Math.round(arc.startRelativeTimeSec);
            int end = (int) Math.round(arc.endRelativeTimeSec);
            if (start > 0 && !bounds.contains(start - 1)) bounds.add(start - 1);
            if (!bounds.contains(start)) bounds.add(start);
            if (!bounds.contains(end)) bounds.add(end);
            if (end + 1 < count && !bounds.contains(end + 1)) bounds.add(end + 1);
        }
        System.out.println("  firstOnlyGround=" + describe(samples, onlyGround) + " firstOnlySpaceDown=" + describe(samples, onlyDown)
                + " firstBoth=" + describe(samples, both) + " firstSunAngleIn[45,90)=" + describe(samples, sunSplit));
        List<Integer> interesting = new ArrayList<Integer>(bounds);
        for (int index : new int[] {onlyGround, onlyDown, both, sunSplit}) {
            if (index >= 0 && !interesting.contains(index)) interesting.add(index);
        }
        Collections.reverse(interesting);
        Collections.sort(interesting);
        System.out.println("  t(s) utc lat lon h | range offNadir az el sun rate clear | GROUND SPACE-down SPACE-default");
        for (int index : interesting) {
            Sample sample = cache[index];
            System.out.println(String.format(Locale.ROOT,
                    "  %7.1f %s %9.4f %10.4f %10.1f | %9.3f %8.3f %9.4f %9.4f %9.4f %8.5f %s | %s %s %s",
                    samples.get(index).tSec, j2000ToUtcMillis(sample.absoluteTime), sample.geo[0], sample.geo[1], sample.geo[2],
                    sample.range / 1000.0, sample.offNadirDeg, sample.angles.azimuthDeg, sample.angles.elevationDeg,
                    sample.sunAngleDeg, sample.rate, sample.clear, sample.visible(ground), sample.visible(down),
                    sample.visible(defaultSpace)));
        }
        for (int index : interesting) {
            for (PayloadConstraint constraint : new PayloadConstraint[] {ground, down, defaultSpace}) {
                Sample sample = cache[index];
                System.out.println(String.format(Locale.ROOT,
                        "  t=%.1f %-6s clear=%s rangeOK=%s sunOK=%s elOK=%s azOK=%s rateOK=%s -> %s",
                        samples.get(index).tSec, constraint.getPayloadType(), sample.clear, sample.insideRange(constraint),
                        sample.outsideSun(constraint), sample.elevationOk(constraint), sample.azimuthOk(constraint),
                        sample.rateOk(constraint), sample.visible(constraint)));
            }
        }
        List<Integer> details = new ArrayList<Integer>();
        for (int index : bounds) {
            if (index > 0) details.add(index);
        }
        for (int index : details) {
            Sample sample = cache[index];
            System.out.println(String.format(Locale.ROOT, "  detail t=%.1f utc=%s", samples.get(index).tSec,
                    j2000ToUtcMillis(sample.absoluteTime)));
            System.out.println("    pSat_km = " + format(sample.satellite, 0.001));
            System.out.println("    vSat_km_s = " + format(sample.velocity, 0.001));
            System.out.println("    pTgt_km = " + format(sample.target, 0.001));
            System.out.println("    L_km = " + format(sample.los, 0.001));
            System.out.println("    prevL_km = " + (sample.previousLos == null ? "none(first sample)" : format(sample.previousLos, 0.001)));
            System.out.println("    R = " + format(sample.radial, 1.0));
            System.out.println("    T = " + format(sample.alongTrack, 1.0));
            System.out.println("    N = " + format(sample.normal, 1.0));
            System.out.println("    sun = " + format(sample.sun, 1.0));
            System.out.println(String.format(Locale.ROOT, "    L_unit_RTN = (%+.9f, %+.9f, %+.9f)", sample.unit.dot(sample.radial),
                    sample.unit.dot(sample.alongTrack), sample.unit.dot(sample.normal)));
            System.out.println(String.format(Locale.ROOT, "    losSunCos=%.16e losPrevCos=%s", sample.losSunCos,
                    Double.isNaN(sample.losPrevCos) ? "n/a" : String.format(Locale.ROOT, "%.16e", sample.losPrevCos)));
        }
    }

    private static OrbitDefinition.Elements definition(OrbitElements elements) {
        return new OrbitDefinition.Elements(OrbitDefinition.Model.valueOf(MODEL.name()), elements.semiMajorAxisM,
                elements.eccentricity, elements.inclinationDeg, elements.raanDeg, elements.argumentOfPerigeeDeg,
                elements.meanAnomalyDeg, OrbitTime.legacyJ2000(elements.epochSec, OrbitCalculator.utcOffsetSec), 0.0);
    }

    private static String format(Vector3 vector, double scale) {
        return String.format(Locale.ROOT, "(%+.9f, %+.9f, %+.9f)", vector.getX() * scale, vector.getY() * scale,
                vector.getZ() * scale);
    }

    private static PayloadConstraint elevationOnly(PayloadConstraint constraint) {
        return StandardPayloads.createNormalized(constraint.getPayloadType(), 0.0, 0.0, null, null,
                constraint.getElevationMinDeg(), constraint.getElevationMaxDeg(), Double.MAX_VALUE, 0.0, null);
    }

    private static PayloadConstraint azimuthOnly(PayloadConstraint constraint) {
        return StandardPayloads.createNormalized(constraint.getPayloadType(), 0.0, 0.0,
                constraint.getAzimuthMinDeg(), constraint.getAzimuthMaxDeg(), null, null, Double.MAX_VALUE, 0.0, null);
    }

    private static OrbitCalculator.Vector3 legacy(Vector3 vector) {
        return new OrbitCalculator.Vector3(vector.getX(), vector.getY(), vector.getZ());
    }

    /** 产品内为私有方法，这里按同一公式复刻：先按同一时刻转到 ECEF，再与 WGS84 椭球求交（弹道策略）。 */
    private static boolean ellipsoidClear(OrbitCalculator.Vector3 satelliteEci, OrbitCalculator.Vector3 targetEci,
                                          double absoluteJ2000Sec) {
        OrbitCalculator.Vector3 satellite = eciToEcefPos(satelliteEci, absoluteJ2000Sec);
        OrbitCalculator.Vector3 target = eciToEcefPos(targetEci, absoluteJ2000Sec);
        return GeometryMath.ballisticEllipsoidLineOfSight(satellite.x, satellite.y, satellite.z,
                target.x, target.y, target.z);
    }

    /** 单个采样点的全部中间量；位置米、时间 J2000 秒。 */
    private static final class Sample {
        double absoluteTime;
        double elapsed;
        Vector3 satellite;
        Vector3 velocity;
        Vector3 target;
        /** 目标惯性速度（轨迹相邻采样差分，A1/T33 矢量法输入）。 */
        Vector3 targetVelocity;
        Vector3 los;
        Vector3 previousLos;
        Vector3 unit;
        Vector3 radial;
        Vector3 alongTrack;
        Vector3 normal;
        Vector3 sun;
        double range;
        double offNadirDeg;
        double sunAngleDeg;
        double rate;
        double losSunCos;
        double losPrevCos;
        boolean clear;
        PayloadConstraintMath.LvlhAngles angles;
        double[] geo;

        boolean insideRange(PayloadConstraint constraint) {
            return PayloadConstraintMath.insideRange(range, constraint);
        }

        /** 弹道页恒传 true：观测星不计算本影，太阳回避始终生效。 */
        boolean outsideSun(PayloadConstraint constraint) {
            return PayloadConstraintMath.outsideSunAvoidance(los, sun, constraint, true);
        }

        boolean elevationOk(PayloadConstraint constraint) {
            return PayloadConstraintMath.insideAttitudeWindow(angles, elevationOnly(constraint));
        }

        boolean azimuthOk(PayloadConstraint constraint) {
            return PayloadConstraintMath.insideAttitudeWindow(angles, azimuthOnly(constraint));
        }

        boolean rateOk(PayloadConstraint constraint) {
            // A1/T33：insideRate 收敛为双参（矢量 ω 已含相对速度），previousLos/elapsed 仅留作显示
            return PayloadConstraintMath.insideRate(rate, constraint);
        }

        /** 与搜索完全相同的标准判定入口（A3/T35：太阳方向与本影豁免在入口内统一处理）。 */
        boolean visible(PayloadConstraint constraint) {
            // A1/T33：目标速度按生产差分口径（轨迹相邻采样中心差分，端点单侧）
            return isStandardTargetObservable(legacy(satellite), velocity, legacy(target), targetVelocity,
                    constraint, absoluteTime);
        }
    }

    private static Sample evaluate(OrbitElements elements, OrbitPropagationTool tool, List<BallisticPoint> samples,
                                   int index, double launchJ2000Sec) {
        BallisticPoint point = samples.get(index);
        Sample sample = new Sample();
        sample.absoluteTime = launchJ2000Sec + point.tSec;
        OrbitCalculator.Vector3 satellite = propagateAtAbsolute(elements, sample.absoluteTime, MODEL);
        sample.satellite = toDomainVector(satellite);
        sample.velocity = tool.velocityAt(OrbitTime.legacyJ2000(sample.absoluteTime, OrbitCalculator.utcOffsetSec),
                OrbitDefinition.Frame.J2000);
        OrbitCalculator.Vector3 target = ballisticPointToEciAtTime(point, sample.absoluteTime);
        sample.target = toDomainVector(target);
        // 目标惯性速度：相邻轨迹采样中心差分（端点单侧），与生产"轨迹速度列缺失时差分"口径一致
        if (index > 0 && index + 1 < samples.size()) {
            BallisticPoint nextPoint = samples.get(index + 1);
            BallisticPoint prevPoint = samples.get(index - 1);
            double dtSec = nextPoint.tSec - prevPoint.tSec;
            OrbitCalculator.Vector3 nextEci = ballisticPointToEciAtTime(nextPoint, launchJ2000Sec + nextPoint.tSec);
            OrbitCalculator.Vector3 prevEci = ballisticPointToEciAtTime(prevPoint, launchJ2000Sec + prevPoint.tSec);
            sample.targetVelocity = toDomainVector(nextEci.subtract(prevEci).scale(1.0 / dtSec));
        } else if (index + 1 < samples.size()) {
            BallisticPoint nextPoint = samples.get(index + 1);
            double dtSec = nextPoint.tSec - point.tSec;
            sample.targetVelocity = toDomainVector(
                    ballisticPointToEciAtTime(nextPoint, launchJ2000Sec + nextPoint.tSec).subtract(target)
                            .scale(1.0 / dtSec));
        } else {
            BallisticPoint prevPoint = samples.get(index - 1);
            double dtSec = point.tSec - prevPoint.tSec;
            sample.targetVelocity = toDomainVector(target.subtract(
                    ballisticPointToEciAtTime(prevPoint, launchJ2000Sec + prevPoint.tSec)).scale(1.0 / dtSec));
        }
        OrbitCalculator.Vector3 los = target.subtract(satellite);
        sample.los = toDomainVector(los);
        sample.range = sample.los.norm();
        sample.unit = sample.los.normalize();
        OrbitCalculator.Vector3 nadir = satellite.scale(-1.0);
        sample.offNadirDeg = Math.toDegrees(GeometryMath.angleRad(nadir.dot(los), nadir.norm() * los.norm()));
        sample.radial = sample.satellite.normalize();
        sample.alongTrack = sample.velocity.subtract(sample.radial.scale(sample.velocity.dot(sample.radial))).normalize();
        sample.normal = sample.radial.cross(sample.alongTrack);
        // 弹道页的太阳方向为解析式，与空间页的 DE405 星历不是同一来源。
        sample.sun = toDomainVector(sunDirectionEci(sample.absoluteTime));
        sample.angles = PayloadConstraintMath.lvlhAngles(sample.satellite, sample.velocity, sample.los);
        sample.clear = ellipsoidClear(satellite, target, sample.absoluteTime);
        if (index > 0) {
            BallisticPoint previous = samples.get(index - 1);
            double previousTime = launchJ2000Sec + previous.tSec;
            sample.previousLos = toDomainVector(ballisticPointToEciAtTime(previous, previousTime)
                    .subtract(propagateAtAbsolute(elements, previousTime, MODEL)));
            sample.elapsed = point.tSec - previous.tSec;
        }
        // A1/T33：显示列与生产判定同源——矢量法视线角速度（含目标相对速度）
        sample.rate = PayloadConstraintMath.lineOfSightAngularRateDegPerSec(sample.los,
                sample.targetVelocity.subtract(sample.velocity));
        sample.sunAngleDeg = sample.los.angleDeg(sample.sun);
        sample.losSunCos = sample.los.dot(sample.sun) / sample.los.norm();
        sample.losPrevCos = sample.previousLos == null ? Double.NaN
                : sample.los.dot(sample.previousLos) / (sample.los.norm() * sample.previousLos.norm());
        sample.geo = ecefToGeodetic(eciToEcefPos(target, sample.absoluteTime));
        return sample;
    }
}
