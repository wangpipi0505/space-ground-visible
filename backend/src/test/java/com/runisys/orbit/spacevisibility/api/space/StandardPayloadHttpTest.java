package com.runisys.orbit.spacevisibility.api.space;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.ResponseEntity;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.test.context.ContextConfiguration;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import static org.junit.jupiter.api.Assertions.*;

/** 真实随机端口Tomcat：标准/旧混合、双目标双星多载荷、点开关与完整预览原值。 */
@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties="space.visibility.runtime.tomcat-protocol=org.apache.coyote.http11.Http11Nio2Protocol")
@ContextConfiguration(initializers = StandardPayloadHttpTest.StorageProperties.class)
class StandardPayloadHttpTest {
    @TempDir static Path root;
    @Autowired TestRestTemplate http;
    @Autowired ObjectMapper mapper;
    /** 在 Spring 5.2.4 的上下文创建阶段注入 JUnit 临时目录，保证 HTTP 测试写入独立位置。 */
    public static class StorageProperties implements ApplicationContextInitializer<ConfigurableApplicationContext> {
        @Override
        public void initialize(ConfigurableApplicationContext context) {
            TestPropertyValues.of(
                    "ballistic.files.root=" + root).applyTo(context);
        }
    }
    private ObjectNode standard(String id,String type) {
        ObjectNode p=mapper.createObjectNode();p.put("payloadId",id).put("payloadName",id).put("payloadType",type);
        p.put("minDistanceKm",0.0).put("maxDistanceKm",0.0).put("angleRateDegPerSec",type.equals("SPACE")?-1.0:180.0)
                .put("sunAvoidHalfAngleDeg", 0.0).put("fovHalfAngleDeg", 180.0).put("startupAngleRateDegPerSec",-1.0).put("pointingMode","FOV_CONE");
        p.putNull("azimuthMinDeg").putNull("azimuthMaxDeg").putNull("elevationMinDeg").putNull("elevationMaxDeg");
        return p;
    }
    @Test void 辅助配置完整回显和非法参数400() {
        ObjectNode p=standard("P","SPACE");
        ResponseEntity<JsonNode> response=http.postForEntity("/api/v1/ballistic/payloads/preview",p,JsonNode.class);
        assertEquals(200,response.getStatusCodeValue());assertEquals(p,response.getBody());
        assertEquals(-1,response.getBody().path("angleRateDegPerSec").asInt());
        p.put("pointingMode","ATTITUDE_WINDOW").put("azimuthMinDeg",0);
        response=http.postForEntity("/api/v1/ballistic/payloads/preview",p,JsonNode.class);
        assertEquals(400,response.getStatusCodeValue());assertEquals("INVALID_ARGUMENT",response.getBody().path("code").asText());
        p=standard("P","GROUND");p.put("angleRateDegPerSec",-1);
        assertEquals(400,http.postForEntity("/api/v1/ballistic/payloads/preview",p,JsonNode.class).getStatusCodeValue());
        p=standard("P","SPACE");p.remove("minDistanceKm");
        assertEquals(400,http.postForEntity("/api/v1/ballistic/payloads/preview",p,JsonNode.class).getStatusCodeValue());
    }
    @Test void 双目标双星标准旧载荷真实分层摘要点开关() throws Exception {
        JsonNode conditions=mapper.readTree(Files.readAllBytes(Paths.get("../test-data/baseline/ballistic/conditions.json")));
        ObjectNode request=null;
        for(JsonNode condition:conditions)if(condition.path("name").asText().equals("visibility-http-ground"))
            request=(ObjectNode)condition.path("request").deepCopy();
        assertNotNull(request);
        String csv=Paths.get("../test-data/reference/ballistic/trajectory-0.1s-standard.csv").toAbsolutePath().normalize().toString();
        for(JsonNode target:request.path("ballistics"))((ObjectNode)target).put("csvPath",csv);
        // 原基准仅SAT-A在该时段可见；复制其轨道而保留两个平台身份，以明确覆盖双星输出。
        ObjectNode second=((ObjectNode)request.path("satellites").get(0)).deepCopy();
        second.put("satelliteId","SAT-B").put("name","SAT-B");
        ((ArrayNode)request.path("satellites")).set(1,second);
        for(JsonNode satellite:request.path("satellites")) {
            ArrayNode payloads=((ObjectNode)satellite).putArray("payloads");
            payloads.add(standard("STD-SPACE","SPACE"));payloads.add(standard("STD-GROUND","GROUND"));
            payloads.addObject().put("payloadId","LEGACY").put("payloadName","LEGACY")
                    .put("payloadType","对空跟踪").put("sunExclusionAngleDeg",0);
        }
        java.util.Map<String,JsonNode> summaries=new java.util.HashMap<>();
        for(int output:new int[]{0,1}) {
            request.put("trajectoryPointOutput",output);
            ResponseEntity<JsonNode> response=http.postForEntity("/api/orbit/visibility/search",request,JsonNode.class);
            assertEquals(200,response.getStatusCodeValue(),String.valueOf(response.getBody()));
            assertEquals(3,response.getBody().size());
            assertTrue(response.getBody().get("phasePayloadResults").isNull());
            assertEquals(3,response.getBody().path("payloadResults").size());
            for(JsonNode result:response.getBody().path("payloadResults")) {
            assertEquals(3,result.path("allResults").size());assertEquals(2,result.path("best").path("targets").size());
            JsonNode best=result.path("best");assertTrue(best.path("visibleArcCount").asInt()>0);
            String groupType=result.path("payloadType").asText();
            if(output==0)summaries.put(groupType,best);
            else {assertEquals(summaries.get(groupType).path("visiblePointCount"),best.path("visiblePointCount"));
                assertEquals(summaries.get(groupType).path("visibleDurationSec"),best.path("visibleDurationSec"));}
            assertEquals(2,best.path("visibleSatellites").size());
            for(JsonNode satellite:best.path("visibleSatellites")) {
                assertEquals(1,satellite.path("payloadResults").size());
                for(JsonNode payload:satellite.path("payloadResults")) {
                    String type=payload.path("payloadType").asText();
                    assertEquals(groupType,type);
                    if(type.equals("对空跟踪"))assertEquals(53,payload.path("visibilityConstraint").path("innerConeAngleDeg").asInt());
                    else for(String field:new String[]{"simpleConeHalfAngleDeg","halfConeAngleDeg","innerConeAngleDeg","outerConeAngleDeg"})
                        assertTrue(payload.path("visibilityConstraint").path(field).isNull());
                    assertEquals(2,payload.path("targets").size());
                    for(JsonNode target:payload.path("targets"))for(JsonNode arc:target.path("visibleArcs")) {
                        assertEquals(payload.path("payloadId"),arc.path("payloadId"));
                        assertEquals(type,arc.path("payloadType").asText());
                        assertEquals(output==1,arc.path("trajectoryPoints").size()>0);
                    }
                }
            }
            }
        }
        // 新非法载荷仍由原计算入口返回400单error，不套辅助接口错误wrapper。
        ((ObjectNode)request.path("satellites").get(0).path("payloads").get(0)).put("minDistanceKm",-1);
        ResponseEntity<JsonNode> error=http.postForEntity("/api/orbit/visibility/search",request,JsonNode.class);
        assertEquals(400,error.getStatusCodeValue());assertEquals(1,error.getBody().size());assertTrue(error.getBody().has("error"));
    }
}
