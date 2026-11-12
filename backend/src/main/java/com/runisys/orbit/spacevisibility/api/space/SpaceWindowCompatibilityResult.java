package com.runisys.orbit.spacevisibility.api.space;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.ResolverStyle;
import java.time.temporal.ChronoField;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 空间结果的弹道 JSON 表示。只读取已经计算的弧段边界、累计秒数和最优偏移。 */
final class SpaceWindowCompatibilityResult {
    private static final JsonNodeFactory JSON = JsonNodeFactory.instance;
    private static final Instant J2000_UTC = Instant.parse("2000-01-01T12:00:00Z");
    private static final DateTimeFormatter UTC_INPUT = new DateTimeFormatterBuilder()
            .appendPattern("uuuu-MM-dd HH:mm:ss")
            .appendFraction(ChronoField.NANO_OF_SECOND, 0, 9, true)
            .toFormatter(Locale.ROOT).withResolverStyle(ResolverStyle.STRICT);
    private static final DateTimeFormatter UTC_MILLIS = DateTimeFormatter.ofPattern("uuuu/MM/dd HH:mm:ss.SSS", Locale.ROOT)
            .withZone(ZoneOffset.UTC);

    private SpaceWindowCompatibilityResult() { }

    /** 弹道的斜杠或连字符日期以 UTC 解释，空间 ISO 时间也可提交。 */
    static Instant parseUtc(String value, String field) {
        try {
            String utc = value == null ? "" : value.trim();
            if (utc.endsWith("Z")) return Instant.parse(utc);
            return LocalDateTime.parse(utc.replace('/', '-'), UTC_INPUT).toInstant(ZoneOffset.UTC);
        } catch (DateTimeException exception) {
            throw new IllegalArgumentException(field + " 须为有效 UTC 时间", exception);
        }
    }

    /** 改写本次搜索专用的结果树。按原最优偏移复用已格式化的候选，保留原搜索与并列判定。 */
    static ObjectNode format(ObjectNode result, Map<String, String> targetNames,
                             Map<String, ObjectNode> groupConstraints,
                             List<Map<String, ObjectNode>> satelliteConstraints) {
        result.put("referenceUtc", formatUtc(Instant.parse(result.path("referenceUtc").asText())));
        for (JsonNode group : result.path("payloadResults")) {
            long bestOffset = group.path("best").path("offsetSecond").longValue();
            for (JsonNode item : group.path("allResults")) {
                ObjectNode candidate = (ObjectNode) item;
                formatCandidate(candidate, targetNames, groupConstraints, satelliteConstraints);
                if (item.path("offsetSecond").longValue() == bestOffset) {
                    ((ObjectNode) group).set("best", candidate);
                }
            }
        }
        return result;
    }

    private static void formatCandidate(ObjectNode candidate, Map<String, String> targetNames,
                                        Map<String, ObjectNode> groupConstraints,
                                        List<Map<String, ObjectNode>> satelliteConstraints) {
        String type = candidate.path("payloadType").asText();
        ObjectNode fallbackConstraint = groupConstraints.get(type);
        // 空间窗口是连续弧段，保留弹道字段的空字符串、null、零计数及空列表表示。
        candidate.put("launchTimeUtc", "").putNull("launchTimeJ2000Sec").put("visiblePointCount", 0);
        candidate.remove(Arrays.asList("startTime", "endTime", "skippedPairs", "totalSkippedPairs", "ephemerisWarnings"));
        formatWindow(candidate.get("finalVisibleWindow"));
        Map<String, TargetSummary> summaries = new LinkedHashMap<>();
        targetNames.forEach((id, name) -> summaries.put(id, new TargetSummary(id, name, type)));
        ObjectNode firstVisibleConstraint = null;
        for (JsonNode satellite : candidate.path("visibleSatellites")) {
            formatWindow(satellite.get("finalVisibleWindow"));
            int satelliteIndex = satellite.path("satelliteIndex").intValue();
            for (JsonNode payload : satellite.path("payloadResults")) {
                formatWindow(payload.get("finalVisibleWindow"));
                ObjectNode constraint = satelliteConstraints.get(satelliteIndex - 1).get(payload.path("payloadId").asText());
                ((ObjectNode) payload).set("visibilityConstraint", constraint);
                if (firstVisibleConstraint == null) firstVisibleConstraint = constraint;
                for (JsonNode target : payload.path("targets")) {
                    TargetSummary summary = summaries.get(target.path("targetId").asText());
                    for (JsonNode arc : target.path("visibleArcs")) {
                        summary.addWindow(satellite, (ObjectNode) arc);
                    }
                }
            }
        }
        candidate.set("visibilityConstraint", firstVisibleConstraint == null ? fallbackConstraint : firstVisibleConstraint);
        candidate.putArray("targets");
        for (TargetSummary summary : summaries.values()) {
            candidate.withArray("targets").add(summary.finish());
        }
    }

    /** UTC 文本按毫秒取整，与弹道显示口径一致。秒字段和时长保留弧段原精度。 */
    private static String formatUtc(Instant instant) {
        return UTC_MILLIS.format(instant.plusNanos(500_000));
    }

    private static BigDecimal seconds(Duration duration) {
        return BigDecimal.valueOf(duration.getSeconds()).add(BigDecimal.valueOf(duration.getNano(), 9));
    }

    private static void formatWindow(JsonNode node) {
        if (!node.isObject()) return;
        setWindowTimes((ObjectNode) node, Instant.parse(node.path("startTime").asText()),
                Instant.parse(node.path("endTime").asText()));
    }

    private static void setWindowTimes(ObjectNode window, Instant start, Instant end) {
        window.put("startTime", formatUtc(start)).put("endTime", formatUtc(end))
                .put("startJ2000Sec", seconds(Duration.between(J2000_UTC, start)))
                .put("endJ2000Sec", seconds(Duration.between(J2000_UTC, end)));
    }

    /** 候选级目标摘要按请求顺序保留。每个窗口对应一条真实弧段，外包区间包含弧间空档。 */
    private static final class TargetSummary {
        private final ObjectNode node;
        private Instant first;
        private Instant last;

        private TargetSummary(String id, String name, String type) {
            node = JSON.objectNode().put("targetId", id).put("targetName", name).put("payloadType", type)
                    .put("csvPath", "").put("baseLaunchUTC", "").put("launchUTC", "").putNull("launchTimeJ2000Sec");
            node.putArray("visibleWindows");
        }

        private void addWindow(JsonNode satellite, ObjectNode arc) {
            Instant start = Instant.parse(arc.path("startTime").asText());
            Instant end = Instant.parse(arc.path("endTime").asText());
            if (first == null || start.isBefore(first)) first = start;
            if (last == null || end.isAfter(last)) last = end;
            setWindowTimes(arc, start, end);
            arc.put("pointCount", 0);
            ObjectNode window = arc.deepCopy().put("satelliteId", satellite.path("satelliteId").asText())
                    .put("satelliteName", satellite.path("satelliteName").asText())
                    .put("satelliteIndex", satellite.path("satelliteIndex").intValue());
            node.withArray("visibleWindows").add(window);
            arc.putArray("trajectoryPoints");
        }

        private ObjectNode finish() {
            if (first == null) {
                node.putNull("finalVisibleWindow");
            } else {
                ObjectNode window = node.putObject("finalVisibleWindow").put("durationSeconds", seconds(Duration.between(first, last)));
                setWindowTimes(window, first, last);
            }
            return node;
        }
    }
}
