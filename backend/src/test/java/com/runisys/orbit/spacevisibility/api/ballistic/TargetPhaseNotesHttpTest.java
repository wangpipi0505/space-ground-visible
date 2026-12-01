package com.runisys.orbit.spacevisibility.api.ballistic;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** T30 单目标阶段注记 HTTP 合同。所有时刻与海拔均为人工填写的格式样例。 */
@SpringBootTest
@AutoConfigureMockMvc
class TargetPhaseNotesHttpTest {
    private static final String ROOT = "/api/v1/ballistic/phase-notes/";

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper mapper;

    private ObjectNode basicNote() {
        return mapper.createObjectNode()
                .put("targetId", " 样例-01 ").put("targetName", "")
                .put("targetType", "BALLISTIC").put("baseLaunchUtc", "2026-12-01T23:59:59.750Z")
                .put("boostDurationSec", 0.5).put("reentryStartSec", 3).put("minimumAltitudeM", 0);
    }

    private ObjectNode glideNote() {
        return basicNote().put("targetType", "HYPERSONIC").put("glideStartSec", 1.375).put("glideEndSec", 2);
    }

    private ResultActions request(String action, String json) throws Exception {
        return mvc.perform(post(ROOT + action).contentType(MediaType.APPLICATION_JSON).content(json));
    }

    /** 从实际响应字节读取 JSON，保留中文、空字符串以及输入的原始标识。 */
    private JsonNode success(String action, String json) throws Exception {
        ResultActions result = request(action, json).andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON));
        if ("export".equals(action)) {
            result.andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"phase-notes.json\""));
        } else {
            result.andExpect(header().doesNotExist(HttpHeaders.CONTENT_DISPOSITION));
        }
        return mapper.readTree(result.andReturn().getResponse().getContentAsByteArray());
    }

    /** 在导出入口检查校验错误，尤其是失败响应不能作为附件保存。 */
    private void invalid(String json, String code, String field) throws Exception {
        ResultActions result = request("export", json).andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(header().doesNotExist(HttpHeaders.CONTENT_DISPOSITION))
                .andExpect(jsonPath("$.code").value(code)).andExpect(jsonPath("$.error").isNotEmpty());
        if (field == null) {
            result.andExpect(jsonPath("$.field").doesNotExist());
        } else {
            result.andExpect(jsonPath("$.field").value(field));
        }
    }

    @Test
    void 校验与导出的完整对象一致且跨日时刻精确到毫秒() throws Exception {
        ObjectNode input = glideNote().put("targetName", "注记样例");
        ObjectNode expected = input.deepCopy().put("schemaVersion", 1);
        expected.putObject("phaseUtc")
                .put("boostEndUtc", "2026-12-02T00:00:00.250Z")
                .put("glideStartUtc", "2026-12-02T00:00:01.125Z")
                .put("glideEndUtc", "2026-12-02T00:00:01.750Z")
                .put("reentryStartUtc", "2026-12-02T00:00:02.750Z");
        assertEquals(expected, success("validate", input.toString()));
        assertEquals(expected, success("export", input.toString()));
    }

    @Test
    void 滑翔可紧贴相邻事件且切换另一份报告不会遗留字段() throws Exception {
        ObjectNode first = glideNote().put("glideStartSec", 0.5).put("reentryStartSec", 2);
        JsonNode times = success("validate", first.toString()).get("phaseUtc");
        assertEquals(times.get("boostEndUtc"), times.get("glideStartUtc"));
        assertEquals(times.get("glideEndUtc"), times.get("reentryStartUtc"));

        ObjectNode second = basicNote().put("minimumAltitudeM", -5.5).put("reentryStartSec", 0.5);
        JsonNode other = success("export", second.toString());
        assertEquals(second.get("minimumAltitudeM"), other.get("minimumAltitudeM"));
        assertEquals("", other.get("targetName").textValue());
        assertFalse(other.has("glideEndSec"));
        assertFalse(other.has("glideStartSec"));
        assertEquals(2, other.get("phaseUtc").size());
        assertEquals(other.at("/phaseUtc/boostEndUtc"), other.at("/phaseUtc/reentryStartUtc"));
    }

    @ParameterizedTest
    @CsvSource({
        "0100-01-01T00:00:00Z,0100-01-01T00:00:00.000Z",
        "2000-02-29T12:10:20.1Z,2000-02-29T12:10:20.100Z",
        "2026-12-01T08:00:00.12Z,2026-12-01T08:00:00.120Z",
        "9999-12-31T23:59:59.999Z,9999-12-31T23:59:59.999Z"
    })
    void 合法基准总是输出三位毫秒(String inputUtc, String expectedUtc) throws Exception {
        ObjectNode input = basicNote().put("baseLaunchUtc", inputUtc).put("boostDurationSec", 0).put("reentryStartSec", 0);
        JsonNode report = success("validate", input.toString());
        assertEquals(expectedUtc, report.get("baseLaunchUtc").textValue());
        assertEquals(expectedUtc, report.at("/phaseUtc/reentryStartUtc").textValue());
    }

    @ParameterizedTest
    @ValueSource(strings = {"2026-02-29T00:00:00Z", "2026-12-01T24:00:00Z", "2026-12-01T23:59:60Z",
        "2026-12-01T01:00:00+01:00", "2026-12-01T01:00:00", "0099-12-31T23:59:59Z",
        "2026-12-01T00:00:00.0001Z"})
    void 严格拒绝无效日期时区与精度(String utc) throws Exception {
        invalid(basicNote().put("baseLaunchUtc", utc).toString(), "INVALID_UTC", "baseLaunchUtc");
    }

    @ParameterizedTest
    @CsvSource({
        "boostDurationSec,-0.001,INVALID_SECONDS",
        "boostDurationSec,1.3751,INVALID_SECONDS",
        "boostDurationSec,1.3750000000000001,INVALID_SECONDS",
        "boostDurationSec,\"1.375\",INVALID_FIELD",
        "reentryStartSec,1e400,TIME_OUT_OF_RANGE",
        "minimumAltitudeM,1e400,INVALID_FIELD"
    })
    void 原始数值词法参与精度类型和溢出校验(String field, String literal, String code) throws Exception {
        ObjectNode input = basicNote().put(field, "__数值原文__");
        invalid(input.toString().replace("\"__数值原文__\"", literal), code, field);
    }

    @Test
    void 毫秒尾零可接受且派生日期不可超出四位年份() throws Exception {
        String trailingZeros = glideNote().toString().replace("1.375", "1.3750");
        assertEquals("2026-12-02T00:00:01.125Z", success("validate", trailingZeros).at("/phaseUtc/glideStartUtc").textValue());
        ObjectNode lastMillis = basicNote().put("baseLaunchUtc", "9999-12-31T23:59:59.999Z")
                .put("boostDurationSec", 0).put("reentryStartSec", 0.001);
        invalid(lastMillis.toString(), "TIME_OUT_OF_RANGE", "reentryStartSec");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "{", "null", "[]", "{}{}", "true"})
    void 缺失或非单对象的请求返回根错误(String json) throws Exception {
        invalid(json, "INVALID_REQUEST", null);
    }

    @Test
    void 必填项白名单和多错优先级固定() throws Exception {
        ObjectNode input = glideNote().put("baseLaunchUtc", "非法");
        input.remove("minimumAltitudeM");
        invalid(input.toString(), "INVALID_FIELD", "minimumAltitudeM");
        invalid(input.put("minimumAltitudeM", 0).toString(), "INVALID_UTC", "baseLaunchUtc");
        invalid(glideNote().putNull("glideEndSec").toString(), "INVALID_FIELD", "glideEndSec");
        invalid(basicNote().putNull("glideStartSec").toString(), "INVALID_FIELD", "glideStartSec");
        invalid(basicNote().put("targetId", "  ").toString(), "INVALID_FIELD", "targetId");
        invalid(basicNote().put("targetType", "ballistic").toString(), "INVALID_FIELD", "targetType");
        ObjectNode withGeneratedField = basicNote();
        withGeneratedField.putObject("phaseUtc");
        invalid(withGeneratedField.toString(), "INVALID_REQUEST", "phaseUtc");
    }

    @Test
    void 阶段顺序错误定位首个冲突阶段并提供中文提示() throws Exception {
        invalid(basicNote().put("reentryStartSec", 0).toString(), "INVALID_PHASE_ORDER", "reentryStartSec");
        invalid(glideNote().put("glideStartSec", 0).toString(), "INVALID_PHASE_ORDER", "glideStartSec");
        invalid(glideNote().put("glideEndSec", 1.375).toString(), "INVALID_PHASE_ORDER", "glideEndSec");
        String earlyReentry = glideNote().put("reentryStartSec", 1.5).toString();
        invalid(earlyReentry, "INVALID_PHASE_ORDER", "reentryStartSec");
        request("validate", earlyReentry).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("再入开始不得早于滑翔结束。"));
    }
}
