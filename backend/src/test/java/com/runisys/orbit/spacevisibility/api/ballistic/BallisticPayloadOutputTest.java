package com.runisys.orbit.spacevisibility.api.ballistic;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.runisys.orbit.spacevisibility.application.ballistic.BallisticVisibilityService;
import org.junit.jupiter.api.Test;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.io.ByteArrayOutputStream;
import java.util.Arrays;
import java.util.Collections;

import static com.runisys.orbit.spacevisibility.domain.ballistic.visibility.OrbitCalculator.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** 人工元数据仅检查a.json的输出合同，不作为物理窗口黄金；原算法结果须保持不变。 */
class BallisticPayloadOutputTest {
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void 按类型分组保留全部偏移且独立选优并过滤目标窗口() throws Exception {
        LaunchOffsetCalcResult first = offset(-10, 20, 5);
        LaunchOffsetCalcResult second = offset(10, 3, 40);
        LaunchSearchResultV2 original = new LaunchSearchResultV2(Arrays.asList(first, second), second, "参考UTC");
        String before = original.toJson();
        JsonNode output = output(original, request());
        assertEquals(3, output.size(), "顶层包含referenceUtc、payloadResults与未启用阶段的null phasePayloadResults");
        assertTrue(output.get("phasePayloadResults").isNull());
        assertFalse(output.has("best"));
        JsonNode groups = output.path("payloadResults");
        assertEquals(3, groups.size(), "已配置但不可见的类型也必须输出");
        for (int i = 0; i < groups.size(); i++) {
            JsonNode group = groups.get(i);
            String type = group.path("payloadType").asText();
            assertEquals(3, group.size());
            assertEquals(2, group.path("allResults").size());
            assertEquals(i == 1 ? 10 : -10, group.path("best").path("offsetSecond").asInt());
            for (JsonNode calc : group.path("allResults")) {
                assertEquals(type, calc.path("payloadType").asText());
                assertEquals(type, calc.path("visibilityConstraint").path("payloadType").asText());
                assertEquals(2, calc.path("targets").size(), "不可见目标的源信息仍保留");
                for (JsonNode target : calc.path("targets")) {
                    assertEquals(type, target.path("payloadType").asText());
                    for (JsonNode window : target.path("visibleWindows")) {
                        assertEquals(type, window.path("payloadType").asText());
                    }
                }
                for (JsonNode satellite : calc.path("visibleSatellites")) {
                    for (JsonNode payload : satellite.path("payloadResults")) {
                        assertEquals(type, payload.path("payloadType").asText());
                    }
                }
            }
        }
        assertEquals(20, groups.get(0).path("best").path("visibleDurationSec").asInt());
        assertEquals(40, groups.get(1).path("best").path("visibleDurationSec").asInt());
        JsonNode empty = groups.get(2).path("best");
        assertEquals(0, empty.path("visibleArcCount").asInt());
        assertTrue(empty.path("finalVisibleWindow").isNull());
        assertEquals(0, empty.path("visibleSatellites").size());
        assertEquals(before, original.toJson(), "分组不能修改既有领域结果或原Java输出");
        // 弧段仍由原格式器输出，数值和轨迹点完全相同。
        JsonNode oldPayload = mapper.readTree(first.toJson()).path("visibleSatellites").get(0).path("payloadResults").get(0);
        assertEquals(oldPayload, groups.get(0).path("allResults").get(0)
                .path("visibleSatellites").get(0).path("payloadResults").get(0));
    }

    @Test
    void 无嵌套载荷仍分组且并列首偏移不变() throws Exception {
        VisibilityRequest request = mapper.readValue("{\"payloadType\":\"对空跟踪\"}", VisibilityRequest.class);
        LaunchOffsetCalcResult first = offset(-10, 20, 0);
        LaunchOffsetCalcResult second = offset(10, 20, 0);
        JsonNode groups = output(new LaunchSearchResultV2(Arrays.asList(first, second), first, "UTC"), request)
                .path("payloadResults");
        assertEquals("对空跟踪", groups.get(0).path("payloadType").asText());
        assertEquals(-10, groups.get(0).path("best").path("offsetSecond").asInt());
    }

    @Test
    void 没有候选时各已配置类型保留空列表和空最优() throws Exception {
        JsonNode groups = output(new LaunchSearchResultV2(Collections.emptyList(), null, "UTC"), request())
                .path("payloadResults");
        assertEquals(3, groups.size());
        for (JsonNode group : groups) {
            assertTrue(group.path("best").isNull());
            assertEquals(0, group.path("allResults").size());
        }
    }

    private VisibilityRequest request() throws Exception {
        return mapper.readValue("{\"satellites\":[{\"name\":\"S\",\"payloads\":["
                + "{\"payloadType\":\"对空跟踪\"},{\"payloadType\":\"对地监视\"},"
                + "{\"payloadType\":\"对地跟踪\"}]}]}", VisibilityRequest.class);
    }

    private JsonNode output(LaunchSearchResultV2 result, VisibilityRequest request) throws Exception {
        BallisticVisibilityService service = mock(BallisticVisibilityService.class);
        when(service.search(any())).thenReturn(result);
        StreamingResponseBody body = new BallisticVisibilityController(service).search(request).getBody();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        body.writeTo(bytes);
        return mapper.readTree(bytes.toByteArray());
    }

    private LaunchOffsetCalcResult offset(long offset, int airDuration, int groundDuration) {
        LaunchOffsetCalcResult result = new LaunchOffsetCalcResult();
        result.offsetSecond = offset;
        result.launchTimeJ2000Sec = 836164620 + offset;
        result.launchTimeUtc = "2026/07/01 07:57:00.000";
        for (String targetId : new String[]{"T1", "T2"}) {
            TargetVisibilitySummary target = new TargetVisibilitySummary();
            target.targetId = targetId;
            target.targetName = targetId;
            target.csvPath = "人工合同夹具.csv";
            target.launchUTC = result.launchTimeUtc;
            target.launchTimeJ2000Sec = result.launchTimeJ2000Sec;
            result.targets.add(target);
        }
        for (int i = 0; i < 2; i++) {
            SatelliteVisibilityResult arc = new SatelliteVisibilityResult();
            arc.satelliteId = "S"; arc.satelliteName = "S"; arc.satelliteIndex = 1; arc.arcIndex = 1;
            arc.payloadId = "P" + i; arc.payloadName = "载荷" + i; arc.targetId = "T1"; arc.targetName = "T1";
            arc.payloadType = i == 0 ? "对空跟踪" : "对地监视";
            arc.visibilityConstraint = VisibilityConstraintSummary.fromConfig(SensorVisibilityConfig.forPayload(arc.payloadType, 40000000, 0));
            arc.startJ2000Sec = result.launchTimeJ2000Sec;
            arc.endJ2000Sec = arc.startJ2000Sec + (i == 0 ? airDuration : groundDuration);
            arc.startRelativeTimeSec = 0;
            arc.endRelativeTimeSec = i == 0 ? airDuration : groundDuration;
            arc.visiblePointCount = (i == 0 ? airDuration : groundDuration) + 1;
            result.visibleSatellites.add(arc);
            VisibleWindowSummary window = new VisibleWindowSummary();
            window.payloadType = arc.payloadType; window.startJ2000Sec = arc.startJ2000Sec;
            window.endJ2000Sec = arc.endJ2000Sec; window.pointCount = arc.visiblePointCount;
            result.targets.get(0).visibleWindows.add(window);
        }
        return result;
    }
}
