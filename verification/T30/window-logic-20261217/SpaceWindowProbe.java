import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.runisys.orbit.spacevisibility.api.space.SpaceWindowSearchController;
import com.runisys.orbit.spacevisibility.application.space.OrbitStateProviderFactory;
import com.runisys.orbit.spacevisibility.application.space.PayloadConstraintFactory;
import com.runisys.orbit.spacevisibility.application.space.PlanningFacadeService;
import com.runisys.orbit.spacevisibility.application.space.SpaceWindowInputResolver;
import com.runisys.orbit.spacevisibility.application.space.VisibilityPlanningService;
import com.runisys.orbit.spacevisibility.application.space.contract.SpaceWindowInput;
import com.runisys.orbit.spacevisibility.domain.geometry.Vector3;
import com.runisys.orbit.spacevisibility.domain.orbit.OrbitStateProvider;
import com.runisys.orbit.spacevisibility.domain.payload.PayloadConstraint;
import com.runisys.orbit.spacevisibility.domain.payload.PayloadConstraintMath;
import com.runisys.orbit.spacevisibility.domain.payload.PayloadType;
import com.runisys.orbit.spacevisibility.domain.payload.StandardPayloads;
import com.runisys.orbit.spacevisibility.domain.space.geometry.GroundStationGeometry;
import com.runisys.orbit.spacevisibility.domain.space.illumination.IlluminationState;
import com.runisys.orbit.spacevisibility.domain.space.illumination.SolarGeometry;
import com.runisys.orbit.spacevisibility.domain.space.orbit.SpaceOrbitStateProvider;
import com.runisys.orbit.spacevisibility.domain.space.visibility.ObservationSampleEvaluator;
import com.runisys.orbit.spacevisibility.domain.space.visibility.OrbitPositionCache;
import com.runisys.orbit.spacevisibility.domain.space.visibility.VisibilityArc;
import com.runisys.orbit.spacevisibility.domain.space.visibility.VisibilityObserver;
import com.runisys.orbit.spacevisibility.domain.space.visibility.VisibilityPairResult;
import com.runisys.orbit.spacevisibility.domain.space.visibility.VisibilitySample;
import com.runisys.orbit.spacevisibility.domain.space.visibility.VisibilityTarget;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 窗口计算说明第四版的核验探针（空间目标页）。只读取产品类，不修改任何产品代码。
 * 第一步按页面请求结构在进程内调用真实控制器；第二步直接调用领域服务取光照分段；
 * 第三步用与扫描完全相同的采样判定函数复算边界前后各秒的中间量。
 */
public final class SpaceWindowProbe {
    private static final Instant START = Instant.parse("2026-01-01T00:00:00Z");
    private static final Instant END = Instant.parse("2026-01-01T01:30:00Z");
    private static final double COARSE = 60.0;
    private static final double FINE = 1.0;

    private SpaceWindowProbe() {
    }

    public static void main(String[] args) throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(4);
        try {
            step1Controller();
            step2DomainArcs(executor);
            step3Samples(executor);
            step4Detail(executor);
        } finally {
            executor.shutdownNow();
        }
    }

    private static SpaceWindowInput.Orbit orbit(double semiMajorAxisM, double meanAnomalyDeg) {
        SpaceWindowInput.Orbit orbit = new SpaceWindowInput.Orbit();
        orbit.modelType = "KEPLER_6";
        orbit.semiMajorAxisM = BigDecimal.valueOf(semiMajorAxisM);
        orbit.eccentricity = BigDecimal.ZERO;
        orbit.inclinationDeg = BigDecimal.valueOf(35);
        orbit.raanDeg = BigDecimal.valueOf(155);
        orbit.argumentOfPerigeeDeg = BigDecimal.ZERO;
        orbit.meanAnomalyDeg = BigDecimal.valueOf(meanAnomalyDeg);
        orbit.epochUtc = "2026-01-01T00:00:00Z";
        return orbit;
    }

    private static SpaceWindowInput.Payload payload(String type) {
        SpaceWindowInput.Payload payload = new SpaceWindowInput.Payload();
        boolean space = "SPACE".equals(type);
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

    private static PayloadConstraint constraint(String type) {
        boolean space = "SPACE".equals(type);
        return StandardPayloads.create(PayloadType.valueOf(type), 1_000_000.0, 4_000_000.0,
                space ? 90.0 : null, space ? 270.0 : null, space ? -4.0 : -91.0, space ? 60.0 : 0.0,
                space ? 0.3 : 1.0, space ? 90.0 : 45.0, space ? 0.07 : null);
    }

    private static SpaceWindowSearchController.Request request() {
        SpaceWindowSearchController.Request request = new SpaceWindowSearchController.Request();
        request.startTime = START;
        request.endTime = END;
        request.coarseStepSec = COARSE;
        request.fineStepSec = FINE;
        request.startOffsetSec = new BigDecimal("-300");
        request.stepSizeSec = new BigDecimal("300");
        request.numCalculations = new BigDecimal("3");
        SpaceWindowInput.Observer observer = new SpaceWindowInput.Observer();
        observer.satelliteId = "A";
        observer.orbit = orbit(7000000, 0);
        observer.payloads = new ArrayList<SpaceWindowInput.Payload>(
                Arrays.asList(payload("GROUND"), payload("SPACE")));
        request.satellites = Collections.singletonList(observer);
        SpaceWindowInput.Target target = new SpaceWindowInput.Target();
        target.targetId = "B";
        target.orbit = orbit(7100000, 352);
        request.targets = Collections.singletonList(target);
        return request;
    }

    private static PlanningFacadeService facade(ExecutorService executor) {
        OrbitStateProviderFactory orbitFactory = new OrbitStateProviderFactory(10.0);
        PayloadConstraintFactory payloadFactory = new PayloadConstraintFactory(new ObjectMapper());
        VisibilityPlanningService planning =
                new VisibilityPlanningService(executor, 32, 10000, 10.0, SolarGeometry.DEFAULT_SUN_ANGULAR_RADIUS_DEG);
        return new PlanningFacadeService(null, orbitFactory, payloadFactory, planning, null, null, null,
                300.0, 0.0, 0.0, 10.0, 90.0, 14L, "23340");
    }

    private static SpaceWindowInputResolver resolver() {
        return new SpaceWindowInputResolver(null, new PayloadConstraintFactory(new ObjectMapper()),
                new OrbitStateProviderFactory(10.0));
    }

    /** 真实控制器：按载荷类型分组，逐候选列出弧段，并读出各组 best。 */
    private static void step1Controller() {
        ExecutorService executor = Executors.newFixedThreadPool(4);
        try {
            ObjectNode response = new SpaceWindowSearchController(facade(executor), resolver()).search(request());
            printControllerResponse(response);
        } finally {
            executor.shutdownNow();
        }
    }

    private static void printControllerResponse(ObjectNode response) {
        System.out.println("== STEP1 controller ==");
        System.out.println("referenceUtc=" + response.get("referenceUtc").asText());
        ArrayNode groups = (ArrayNode) response.get("payloadResults");
        for (JsonNode group : groups) {
            JsonNode best = group.get("best");
            System.out.println("Group=" + group.get("payloadType").asText() + " best=" + best.get("offsetSecond").asLong()
                    + " bestVisibleDurationSec=" + best.get("visibleDurationSec").decimalValue().toPlainString());
            for (JsonNode candidate : group.get("allResults")) {
                StringBuilder line = new StringBuilder();
                line.append(String.format(Locale.ROOT, "  offset=%+5d s range=[%s,%s)",
                        candidate.get("offsetSecond").asLong(), candidate.get("startTime").asText().substring(11, 19),
                        candidate.get("endTime").asText().substring(11, 19)));
                double sum = 0.0;
                int count = 0;
                for (JsonNode satellite : candidate.get("visibleSatellites")) {
                    for (JsonNode payload : satellite.get("payloadResults")) {
                        for (JsonNode target : payload.get("targets")) {
                            for (JsonNode arc : target.get("visibleArcs")) {
                                count++;
                                double duration = arc.get("durationSeconds").decimalValue().doubleValue();
                                sum += duration;
                                line.append(String.format(Locale.ROOT, " [%s..%s)", arc.get("startTime").asText().substring(11, 19),
                                        arc.get("endTime").asText().substring(11, 19)));
                            }
                        }
                    }
                }
                line.append(String.format(Locale.ROOT, " arcs=%d sum=%.0f visibleDurationSec=%s", count, sum,
                        candidate.get("visibleDurationSec").decimalValue().toPlainString()));
                System.out.println(line);
            }
        }
    }

    /** 领域服务：零偏移候选的扫描原始状态分段（按光照签名切分）。 */
    private static void step2DomainArcs(ExecutorService executor) {
        System.out.println("== STEP2 domain arcs (offset 0) ==");
        VisibilityPlanningService planning =
                new VisibilityPlanningService(executor, 32, 10000, 10.0, SolarGeometry.DEFAULT_SUN_ANGULAR_RADIUS_DEG);
        OrbitStateProvider orbitA = SpaceOrbitStateProvider.fromElements(7000000, 0, 35, 155, 0, 0, START, 10.0);
        OrbitStateProvider orbitB = SpaceOrbitStateProvider.fromElements(7100000, 0, 35, 155, 0, 352, START, 10.0);
        List<VisibilityObserver> observers = Arrays.asList(
                new VisibilityObserver("A-GROUND", orbitA, constraint("GROUND")),
                new VisibilityObserver("A-SPACE", orbitA, constraint("SPACE")));
        List<VisibilityPairResult> pairs = planning.plan(observers,
                Collections.singletonList(new VisibilityTarget("B", orbitB)), START, END, COARSE, FINE);
        for (VisibilityPairResult pair : pairs) {
            System.out.println("pair=" + pair.getObserverSatelliteId() + " -> " + pair.getTargetId());
            for (VisibilityArc arc : pair.getArcs()) {
                System.out.println(String.format(Locale.ROOT, "  raw arc [%d s, %d s) observer=%s target=%s",
                        seconds(arc.getStartTime()), seconds(arc.getEndTime()),
                        arc.getObserverIlluminations().isEmpty() ? "-" : arc.getObserverIlluminations().get(0).getStateName(),
                        arc.getTargetIllumination() == null ? "-" : arc.getTargetIllumination().getStateName()));
            }
        }
    }

    /** 与扫描相同的采样判定函数：边界前后各取一秒。 */
    private static VisibilitySample sample(VisibilityObserver observer, VisibilityTarget target, long offsetSec) {
        ObservationSampleEvaluator evaluator = new ObservationSampleEvaluator();
        OrbitPositionCache observerCache = new OrbitPositionCache(4);
        OrbitPositionCache targetCache = new OrbitPositionCache(4);
        // J2 修复后重录：evaluate 已收敛为（…Instant[, 太阳视半径兼容形参]）签名，步长形参随
        // 粗选/精选两段扫描移除，采样点直接按时刻求值
        return evaluator.evaluate(observer, target, observerCache, targetCache, START.plusSeconds(offsetSec));
    }

    private static String state(IlluminationState state) {
        return state == null ? "-" : state.name();
    }

    private static void step3Samples(ExecutorService executor) {
        System.out.println("== STEP3 samples (offset 0) ==");
        OrbitStateProvider orbitA = SpaceOrbitStateProvider.fromElements(7000000, 0, 35, 155, 0, 0, START, 10.0);
        OrbitStateProvider orbitB = SpaceOrbitStateProvider.fromElements(7100000, 0, 35, 155, 0, 352, START, 10.0);
        VisibilityTarget target = new VisibilityTarget("B", orbitB);
        VisibilityObserver ground = new VisibilityObserver("A-GROUND", orbitA, constraint("GROUND"));
        VisibilityObserver space = new VisibilityObserver("A-SPACE", orbitA, constraint("SPACE"));
        System.out.println("offset range_km az_deg el_deg rate_deg_s sun_deg A_illum B_illum GROUND SPACE");
        // J2 修复后重录：窗口边界移动（对空第一段止于 2362、本影豁免段起于 4412、止于 4897），
        // 采样点取新旧边界邻域，用于定位太阳跨阈秒与本影豁免秒
        long[] offsets = {0, 71, 72, 1263, 1264, 2358, 2359, 2360, 2361, 2362, 2363, 2364,
                4411, 4412, 4896, 4897, 5399, 5400};
        for (long offset : offsets) {
            VisibilitySample groundSample = sample(ground, target, offset);
            VisibilitySample spaceSample = sample(space, target, offset);
            Vector3 los = orbitB.positionAt(START.plusSeconds(offset)).subtract(orbitA.positionAt(START.plusSeconds(offset)));
            double sunAngle = los.angleDeg(SolarGeometry.sunDirectionTeme(START.plusSeconds(offset)));
            System.out.println(String.format(Locale.ROOT, "%6d %10.4f %10.4f %10.6f %9.6f %9.4f %-6s %-6s %s %s", offset,
                    groundSample.getRangeM() / 1000.0, groundSample.getAzimuthDeg(), groundSample.getElevationDeg(),
                    groundSample.getLineOfSightRateDegPerSec(), sunAngle,
                    state(groundSample.getObserverIllumination()), state(groundSample.getTargetIllumination()),
                    groundSample.isGeometryVisible(), spaceSample.isGeometryVisible()));
        }
    }

    /** 第 2362 秒的全部中间量：位置、速度、视线、LVLH 三轴、太阳与遮挡（J2 修复后对空拒绝秒）。 */
    private static void step4Detail(ExecutorService executor) {
        System.out.println("== STEP4 detail at offset 2362 ==");
        long offset = 2362L;
        Instant instant = START.plusSeconds(offset);
        OrbitStateProvider orbitA = SpaceOrbitStateProvider.fromElements(7000000, 0, 35, 155, 0, 0, START, 10.0);
        OrbitStateProvider orbitB = SpaceOrbitStateProvider.fromElements(7100000, 0, 35, 155, 0, 352, START, 10.0);
        Vector3 pA = orbitA.positionAt(instant);
        Vector3 pB = orbitB.positionAt(instant);
        // A1/T33：显式瞬时速度（禁止位置差分冒充）
        Vector3 vA = orbitA.velocityAt(instant);
        Vector3 vB = orbitB.velocityAt(instant);
        Vector3 los = pB.subtract(pA);
        Vector3 previousLos = orbitB.positionAt(instant.minusSeconds(1)).subtract(orbitA.positionAt(instant.minusSeconds(1)));
        Vector3 sun = SolarGeometry.sunDirectionTeme(instant);
        Vector3 radial = pA.normalize();
        Vector3 alongTrack = vA.subtract(radial.scale(vA.dot(radial))).normalize();
        Vector3 normal = radial.cross(alongTrack);
        Vector3 unit = los.normalize();
        printVector("pA_km", pA, 0.001);
        printVector("pB_km", pB, 0.001);
        printVector("vA_km_s", vA, 0.001);
        printVector("vB_km_s", vB, 0.001);
        printVector("L_km", los, 0.001);
        printVector("previous_L_km", previousLos, 0.001);
        printVector("sun", sun, 1.0);
        printVector("R", radial, 1.0);
        printVector("T", alongTrack, 1.0);
        printVector("N", normal, 1.0);
        System.out.println(String.format(Locale.ROOT, "L_unit_RTN = (%+.9f, %+.9f, %+.9f)", unit.dot(radial), unit.dot(alongTrack), unit.dot(normal)));
        System.out.println("ellipsoidClear=" + GroundStationGeometry.hasLineOfSight(pA, pB));
        System.out.println(String.format(Locale.ROOT, "losSunCos=%.16e", los.dot(sun) / (los.norm() * sun.norm())));
        System.out.println(String.format(Locale.ROOT, "losPrevCos=%.16e", los.dot(previousLos) / (los.norm() * previousLos.norm())));
        PayloadConstraintMath.LvlhAngles angles = PayloadConstraintMath.lvlhAngles(pA, vA, los);
        double rate = PayloadConstraintMath.lineOfSightRate(los, previousLos, 1.0);
        System.out.println(String.format(Locale.ROOT, "geometry %.6f km, az %.7f, el %.7f, sun %.7f, rate %.7f", los.norm() / 1000.0,
                angles.azimuthDeg, angles.elevationDeg, los.angleDeg(sun), rate));
        System.out.println("observerIllumination=" + SolarGeometry.illumination(pA, sun)
                + " targetIllumination=" + SolarGeometry.illumination(pB, sun));
        VisibilityTarget target = new VisibilityTarget("B", orbitB);
        for (String type : new String[] {"GROUND", "SPACE"}) {
            VisibilitySample sample = sample(new VisibilityObserver("A-" + type, orbitA, constraint(type)), target, offset);
            System.out.println("sample[" + type + "] visible=" + sample.isGeometryVisible());
        }
    }

    private static void printVector(String label, Vector3 vector, double scale) {
        System.out.println(String.format(Locale.ROOT, "%s = (%+.9f, %+.9f, %+.9f)", label,
                vector.getX() * scale, vector.getY() * scale, vector.getZ() * scale));
    }

    private static long seconds(Instant instant) {
        return instant.getEpochSecond() - START.getEpochSecond();
    }
}
