package com.runisys.orbit.spacevisibility.api.space;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.runisys.orbit.spacevisibility.application.space.contract.SpacePlanningModels.VisibilityPlanRequest;
import com.runisys.orbit.spacevisibility.application.space.contract.SpacePlanningModels.VisibilityPlanResponse;
import com.runisys.orbit.spacevisibility.domain.space.visibility.VisibilityArc;
import com.runisys.orbit.spacevisibility.domain.space.visibility.VisibilityObservationResult;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/** 将单星观测结果映射为卫星、载荷、目标、弧段四层结构，弧段边界与时长直接来自空间规划。 */
final class SpaceWindowSearchResult {
    private static final JsonNodeFactory JSON = JsonNodeFactory.instance;
    private static final String PAYLOAD_NAME = "对空载荷";

    private SpaceWindowSearchResult() { }

    /** 每颗星只使用目录中保存的 SPACE 配置。响应为窗口摘要，保留空间规划的失败与星历时效信息。 */
    static ObjectNode fromPlan(long offset, VisibilityPlanRequest request, VisibilityPlanResponse plan) {
        ObjectNode candidate = JSON.objectNode().put("offsetSecond", offset).put("payloadType", "SPACE")
                .put("startTime", request.getStartTime().toString()).put("endTime", request.getEndTime().toString());
        Map<String, ObjectNode> satellites = new LinkedHashMap<>();
        Map<String, Window> satelliteWindows = new LinkedHashMap<>();
        Window overall = new Window();
        int arcCount = 0;
        Duration duration = Duration.ZERO;
        for (VisibilityObservationResult result : plan.getResults()) {
            String id = result.getObserverSatelliteIds().get(0);
            String payloadId = id + "-SPACE";
            ObjectNode satellite = satellites.computeIfAbsent(id, key -> {
                ObjectNode node = JSON.objectNode().put("satelliteId", id)
                        .put("satelliteName", result.getObserverSatelliteNames().get(0))
                        .put("satelliteIndex", request.getObserverSatelliteIds().indexOf(Long.valueOf(id)) + 1);
                node.putArray("payloadResults").addObject().put("payloadId", payloadId)
                        .put("payloadName", PAYLOAD_NAME).put("payloadType", "SPACE").putArray("targets");
                return node;
            });
            ObjectNode payload = (ObjectNode) satellite.get("payloadResults").get(0);
            ObjectNode target = ((ArrayNode) payload.get("targets")).addObject().put("targetId", result.getTargetId())
                    .put("targetName", result.getTargetName()).put("payloadId", payloadId)
                    .put("payloadName", PAYLOAD_NAME).put("payloadType", "SPACE");
            ArrayNode arcs = target.putArray("visibleArcs");
            Window bounds = satelliteWindows.computeIfAbsent(id, key -> new Window());
            for (VisibilityArc arc : result.getArcs()) {
                Duration arcDuration = Duration.between(arc.getStartTime(), arc.getEndTime());
                int arcIndex = arcs.size() + 1;
                arcs.addObject().put("arcIndex", arcIndex).put("payloadId", payloadId)
                        .put("payloadName", PAYLOAD_NAME).put("payloadType", "SPACE")
                        .put("startTime", arc.getStartTime().toString()).put("endTime", arc.getEndTime().toString())
                        .put("durationSeconds", seconds(arcDuration));
                bounds.include(arc);
                overall.include(arc);
                arcCount++;
                duration = duration.plus(arcDuration);
            }
        }
        ArrayNode visibleSatellites = candidate.putArray("visibleSatellites");
        // 卫星层按输入顺序输出，重叠窗口的累计时长仍逐星逐目标相加。
        for (Long observerId : request.getObserverSatelliteIds()) {
            String id = observerId.toString();
            ObjectNode satellite = satellites.get(id);
            if (satellite != null) {
                satellite.set("finalVisibleWindow", satelliteWindows.get(id).json());
                ((ObjectNode) satellite.get("payloadResults").get(0)).set("finalVisibleWindow", satelliteWindows.get(id).json());
                visibleSatellites.add(satellite);
            }
        }
        candidate.set("finalVisibleWindow", overall.json());
        return candidate.put("visibleArcCount", arcCount).put("visibleDurationSec", seconds(duration))
                .put("totalSkippedPairs", plan.getTotalSkippedPairs()).putPOJO("skippedPairs", plan.getSkippedPairs())
                .putPOJO("ephemerisWarnings", plan.getEphemerisWarnings());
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
