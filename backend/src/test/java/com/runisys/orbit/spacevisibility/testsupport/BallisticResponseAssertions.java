package com.runisys.orbit.spacevisibility.testsupport;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import static org.junit.jupiter.api.Assertions.*;

/** 单一载荷案例只还原新外层包装，以继续对全部内层字段执行原有精确黄金比较。 */
public final class BallisticResponseAssertions {
    private BallisticResponseAssertions() { }

    public static JsonNode singlePayloadAsLegacy(JsonNode response) {
        assertEquals(3, response.size());
        assertTrue(response.get("phasePayloadResults").isNull());
        assertEquals(1, response.path("payloadResults").size());
        ObjectNode legacy = ((ObjectNode) response.path("payloadResults").get(0)).deepCopy();
        assertEquals(3, legacy.size());
        for (JsonNode calc : legacy.path("allResults")) {
            assertGroupType(legacy, calc);
        }
        if (!legacy.path("best").isNull()) assertGroupType(legacy, legacy.path("best"));
        legacy.set("referenceUtc", response.path("referenceUtc"));
        legacy.set("visibilityConstraint", legacy.path("best").path("visibilityConstraint"));
        return legacy;
    }

    /** 分组后类型与约束摘要按本组重映射，不能再继承旧任务首载荷的混合摘要。 */
    private static void assertGroupType(JsonNode group, JsonNode calc) {
        assertEquals(group.path("payloadType"), calc.path("payloadType"));
        assertEquals(group.path("payloadType"), calc.path("visibilityConstraint").path("payloadType"));
        for (JsonNode target : calc.path("targets")) {
            assertEquals(group.path("payloadType"), target.path("payloadType"));
        }
    }

    /**
     * 新合同明确重映射组/偏移/目标的类型及摘要；仅剥离这些展示元数据后比较旧黄金。
     * 其余窗口边界、统计、源信息、卫星载荷约束和全部轨迹点仍逐字段精确比较。
     */
    public static JsonNode withoutGroupingMetadata(JsonNode response) {
        ObjectNode copy = response.deepCopy();
        copy.remove("payloadType");
        copy.remove("visibilityConstraint");
        stripOffset(copy.path("best"));
        for (JsonNode calc : copy.path("allResults")) stripOffset(calc);
        return copy;
    }

    private static void stripOffset(JsonNode calc) {
        if (!calc.isObject()) return;
        ((ObjectNode) calc).remove("payloadType");
        ((ObjectNode) calc).remove("visibilityConstraint");
        for (JsonNode target : calc.path("targets")) ((ObjectNode) target).remove("payloadType");
    }
}
