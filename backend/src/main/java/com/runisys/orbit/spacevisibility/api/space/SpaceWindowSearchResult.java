package com.runisys.orbit.spacevisibility.api.space;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.runisys.orbit.spacevisibility.application.space.SpaceWindowInputResolver.Observer;
import com.runisys.orbit.spacevisibility.application.space.SpaceWindowInputResolver.Prepared;
import com.runisys.orbit.spacevisibility.application.space.contract.SpacePlanningModels.EphemerisWarningResponse;
import com.runisys.orbit.spacevisibility.application.space.contract.SpacePlanningModels.SkippedPairResponse;
import com.runisys.orbit.spacevisibility.application.space.contract.SpacePlanningModels.VisibilityPlanRequest;
import com.runisys.orbit.spacevisibility.application.space.contract.SpacePlanningModels.VisibilityPlanResponse;
import com.runisys.orbit.spacevisibility.domain.space.visibility.VisibilityArc;
import com.runisys.orbit.spacevisibility.domain.space.visibility.VisibilityObservationResult;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

/** 将单星观测结果映射为卫星、载荷、目标、弧段四层结构，弧段边界与时长直接来自空间规划。 */
final class SpaceWindowSearchResult {
    private static final JsonNodeFactory JSON = JsonNodeFactory.instance;
    private static final String PAYLOAD_NAME = "对空载荷";

    private SpaceWindowSearchResult() { }

    /** 按有效载荷类型拆分同一次规划的结果，各组保留该候选的零窗口状态及失败信息。 */
    static ObjectNode fromPlan(long offset, VisibilityPlanRequest request, VisibilityPlanResponse plan,
                               Prepared input, String type) {
        ObjectNode candidate = JSON.objectNode().put("offsetSecond", offset).put("payloadType", type)
                .put("startTime", request.getStartTime().toString()).put("endTime", request.getEndTime().toString());
        Map<Integer, ObjectNode> satellites = new TreeMap<>();
        Map<Integer, Window> satelliteWindows = new LinkedHashMap<>();
        Map<String, ObjectNode> payloads = new LinkedHashMap<>();
        Map<String, Window> payloadWindows = new LinkedHashMap<>();
        Map<String, Integer> payloadSatelliteIndices = new LinkedHashMap<>();
        Window overall = new Window();
        int arcCount = 0;
        Duration duration = Duration.ZERO;
        for (VisibilityObservationResult result : plan.getResults()) {
            String key = result.getObserverSatelliteIds().get(0);
            Observer observer = input == null ? new Observer(key, result.getObserverSatelliteNames().get(0),
                    request.getObserverSatelliteIds().indexOf(Long.valueOf(key)) + 1, key + "-SPACE", PAYLOAD_NAME, "SPACE")
                    : input.observers.get(key);
            if (!type.equals(observer.payloadType)) continue;
            satellites.computeIfAbsent(observer.index, unused -> {
                ObjectNode node = JSON.objectNode().put("satelliteId", observer.id)
                        .put("satelliteName", observer.name).put("satelliteIndex", observer.index);
                node.putArray("payloadResults");
                return node;
            });
            ObjectNode payload = payloads.computeIfAbsent(key, unused -> {
                ObjectNode node = identity(JSON.objectNode(), observer);
                node.putArray("targets");
                return node;
            });
            payloadSatelliteIndices.put(key, observer.index);
            String targetId = input == null ? result.getTargetId() : input.targetIds.get(result.getTargetId());
            ObjectNode target = identity(((ArrayNode) payload.get("targets")).addObject(), observer)
                    .put("targetId", targetId).put("targetName", result.getTargetName());
            ArrayNode arcs = target.putArray("visibleArcs");
            Window bounds = satelliteWindows.computeIfAbsent(observer.index, unused -> new Window());
            Window payloadBounds = payloadWindows.computeIfAbsent(key, unused -> new Window());
            for (VisibilityArc arc : result.getArcs()) {
                Duration arcDuration = Duration.between(arc.getStartTime(), arc.getEndTime());
                int arcIndex = arcs.size() + 1;
                identity(arcs.addObject().put("arcIndex", arcIndex), observer)
                        .put("startTime", arc.getStartTime().toString()).put("endTime", arc.getEndTime().toString())
                        .put("durationSeconds", seconds(arcDuration));
                bounds.include(arc);
                payloadBounds.include(arc);
                overall.include(arc);
                arcCount++;
                duration = duration.plus(arcDuration);
            }
        }
        ArrayNode visibleSatellites = candidate.putArray("visibleSatellites");
        // 卫星和载荷按输入顺序输出。重叠时长逐星逐载荷逐目标相加。
        for (Long observerKey : request.getObserverSatelliteIds()) {
            String key = observerKey.toString();
            ObjectNode payload = payloads.get(key);
            if (payload != null) {
                payload.set("finalVisibleWindow", payloadWindows.get(key).json());
                ((ArrayNode) satellites.get(payloadSatelliteIndices.get(key)).get("payloadResults")).add(payload);
            }
        }
        satellites.forEach((index, satellite) -> {
            satellite.set("finalVisibleWindow", satelliteWindows.get(index).json());
            visibleSatellites.add(satellite);
        });
        candidate.set("finalVisibleWindow", overall.json());
        candidate.put("visibleArcCount", arcCount).put("visibleDurationSec", seconds(duration));
        if (input == null) {
            return candidate.put("totalSkippedPairs", plan.getTotalSkippedPairs()).putPOJO("skippedPairs", plan.getSkippedPairs())
                    .putPOJO("ephemerisWarnings", plan.getEphemerisWarnings());
        }
        List<SkippedPairResponse> skipped = new ArrayList<>();
        long totalSkipped = 0;
        for (SkippedPairResponse pair : plan.getAllSkippedPairs()) {
            Observer observer = input.observers.get(pair.getObserverSatelliteId());
            if (!type.equals(observer.payloadType)) continue;
            totalSkipped++;
            if (skipped.size() < 500) {
                skipped.add(new SkippedPairResponse(observer.id, observer.name, input.targetIds.get(pair.getTargetId()),
                        pair.getTargetName(), pair.getStage(), pair.getReason()));
            }
        }
        List<EphemerisWarningResponse> warnings = plan.getEphemerisWarnings().stream()
                .map(warning -> new EphemerisWarningResponse(input.targetIds.get(warning.getTargetId()), warning.getTargetName(), warning.getReason()))
                .collect(Collectors.toList());
        return candidate.put("totalSkippedPairs", totalSkipped).putPOJO("skippedPairs", skipped).putPOJO("ephemerisWarnings", warnings);
    }

    private static ObjectNode identity(ObjectNode node, Observer observer) {
        return node.put("payloadId", observer.payloadId).put("payloadName", observer.payloadName).put("payloadType", observer.payloadType);
    }

    /** 按 UTC 边界以纳秒精度计时，避免浮点累加导致等长候选被错误地重新排序。 */
    private static BigDecimal seconds(Duration duration) {
        return BigDecimal.valueOf(duration.getSeconds()).add(BigDecimal.valueOf(duration.getNano(), 9));
    }

    /** 外包范围可跨越不可见空档。无弧段时写 null，具体连续弧段仍以 visibleArcs 为准。 */
    private static final class Window {
        private Instant start;
        private Instant end;

        void include(VisibilityArc arc) {
            if (start == null || arc.getStartTime().isBefore(start)) start = arc.getStartTime();
            if (end == null || arc.getEndTime().isAfter(end)) end = arc.getEndTime();
        }

        JsonNode json() {
            if (start == null) return JSON.nullNode();
            return JSON.objectNode().put("startTime", start.toString()).put("endTime", end.toString())
                    .put("durationSeconds", seconds(Duration.between(start, end)));
        }
    }
}
