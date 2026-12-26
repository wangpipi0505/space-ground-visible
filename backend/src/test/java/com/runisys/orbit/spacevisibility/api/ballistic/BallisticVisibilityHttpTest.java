package com.runisys.orbit.spacevisibility.api.ballistic;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.runisys.orbit.spacevisibility.testsupport.WindowEngineReference;
import com.runisys.orbit.spacevisibility.api.ballistic.VisibilityRequest;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.*;

/** 真实随机端口 Tomcat 验证 multipart→serverPath→窗口流式响应，不用 MockMvc 替代网络传输。 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "space.visibility.runtime.tomcat-protocol=org.apache.coyote.http11.Http11Nio2Protocol")
@ContextConfiguration(initializers = BallisticVisibilityHttpTest.StorageProperties.class)
class BallisticVisibilityHttpTest {
    /** 响应中的九位小数用十进制精确解析，禁止 double 舍入吞掉末位差异。 */
    private static final ObjectMapper STRICT_JSON = new ObjectMapper()
            .enable(com.fasterxml.jackson.databind.DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .setNodeFactory(com.fasterxml.jackson.databind.node.JsonNodeFactory.withExactBigDecimals(true));
    @TempDir
    static Path root;
    @Autowired
    TestRestTemplate http;
    @Autowired
    ObjectMapper mapper;

    /** 在 Spring 5.2.4 的上下文创建阶段注入 JUnit 临时目录，保证 HTTP 测试写入独立位置。 */
    public static class StorageProperties implements ApplicationContextInitializer<ConfigurableApplicationContext> {
        @Override
        public void initialize(ConfigurableApplicationContext context) {
            TestPropertyValues.of(
                    "ballistic.files.root=" + root).applyTo(context);
        }
    }

    @Test
    void 真实HTTP上传计算健康与错误状态() throws Exception {
        assertEquals("OK", http.getForObject("/api/orbit/health", String.class));
        byte[] bytes = Files.readAllBytes(Paths.get("../test-data/reference/ballistic/trajectory-0.1s-standard.csv"));
        MultiValueMap<String, Object> form = new LinkedMultiValueMap<>();
        form.add("file", new ByteArrayResource(bytes) {
            @Override public String getFilename() { return "trajectory.csv"; }
        });
        HttpHeaders uploadHeaders = new HttpHeaders();
        uploadHeaders.setContentType(MediaType.MULTIPART_FORM_DATA);
        ResponseEntity<String> upload = http.postForEntity("/api/v1/ballistic/files",
                new HttpEntity<>(form, uploadHeaders), String.class);
        assertEquals(201, upload.getStatusCodeValue());
        ObjectNode request = mapper.createObjectNode();
        request.put("ballisticCsvPath", STRICT_JSON.readTree(upload.getBody()).path("serverPath").asText());
        request.put("startOffsetSec", 1200).put("stepSizeSec", 10).put("numCalculations", 3)
                .put("payloadType", "对空跟踪").put("sunExclusionAngleDeg", 0);
        // 常规HTTP验证窗口全部字段；解释执行专跑 points=1，避免原解析器冷/热JIT高度舍入差掩盖传输断言。
        request.put("trajectoryPointOutput", Integer.getInteger("ballistic.http.points", 0));
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        ResponseEntity<byte[]> response = http.postForEntity("/api/orbit/visibility/search",
                new HttpEntity<>(mapper.writeValueAsBytes(request), headers), byte[].class);
        assertEquals(200, response.getStatusCodeValue());
        assertTrue(response.getHeaders().getContentType().isCompatibleWith(MediaType.APPLICATION_JSON));
        ByteArrayOutputStream expected = new ByteArrayOutputStream();
        ((StreamingResponseBody) new WindowEngineReference().search(
                mapper.treeToValue(request, VisibilityRequest.class)).getBody()).writeTo(expected);
        JsonNode actual = com.runisys.orbit.spacevisibility.testsupport.BallisticResponseAssertions
                .singlePayloadAsLegacy(STRICT_JSON.readTree(response.getBody()));
        assertEquals(STRICT_JSON.readTree(expected.toByteArray()), actual);
        assertTrue(actual.path("best").path("visibleArcCount").asInt() > 0);
        request.put("stepSizeSec", 0);
        ResponseEntity<JsonNode> error = http.postForEntity("/api/orbit/visibility/search",
                new HttpEntity<>(mapper.writeValueAsBytes(request), headers), JsonNode.class);
        assertEquals(400, error.getStatusCodeValue());
        assertEquals(1, error.getBody().size());
        assertTrue(error.getBody().has("error"));
        request.put("stepSizeSec", 10).put("ballisticCsvPath", root.resolve("missing.csv").toString());
        error = http.postForEntity("/api/orbit/visibility/search",
                new HttpEntity<>(mapper.writeValueAsBytes(request), headers), JsonNode.class);
        assertEquals(500, error.getStatusCodeValue());
        assertEquals(1, error.getBody().size());
        assertTrue(error.getBody().has("error"));
    }

    /**
     * STK06 缺陷3 并发回归（2026-12-27）：修复前 Web 计算链路读写 OrbitCalculator 的全局可变
     * 字段 referenceEpochSec/utcOffsetSec（⑥服务每请求写 utcOffsetSec=0、⑤弹道解析写
     * referenceEpochSec、⑥搜索链与弹道解析读全局偏移），并发请求互相踩踏（STK01 登记
     * ⑥与②并发曾出现一次 HTTP 500，requestId 63cfe461-cbcc-41b4-9ccb-5d8729d1f06a）。
     * 修复后⑥请求链路全部改为请求局部传参；本用例以两个并发同参请求证明并发不再 500，
     * 并与一次串行请求的响应逐字节比较，证明并发不改变单线程数值（golden 基准保护）。
     */
    @Test
    void 并发窗口请求与串行结果一致且不再500() throws Exception {
        assertEquals("OK", http.getForObject("/api/orbit/health", String.class));
        byte[] bytes = Files.readAllBytes(Paths.get("../test-data/reference/ballistic/trajectory-0.1s-standard.csv"));
        MultiValueMap<String, Object> form = new LinkedMultiValueMap<>();
        form.add("file", new ByteArrayResource(bytes) {
            @Override public String getFilename() { return "trajectory.csv"; }
        });
        HttpHeaders uploadHeaders = new HttpHeaders();
        uploadHeaders.setContentType(MediaType.MULTIPART_FORM_DATA);
        ResponseEntity<String> upload = http.postForEntity("/api/v1/ballistic/files",
                new HttpEntity<>(form, uploadHeaders), String.class);
        assertEquals(201, upload.getStatusCodeValue());
        ObjectNode request = mapper.createObjectNode();
        request.put("ballisticCsvPath", STRICT_JSON.readTree(upload.getBody()).path("serverPath").asText());
        request.put("startOffsetSec", 1200).put("stepSizeSec", 10).put("numCalculations", 3)
                .put("payloadType", "对空跟踪").put("sunExclusionAngleDeg", 0);
        request.put("trajectoryPointOutput", 0);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        byte[] body = mapper.writeValueAsBytes(request);
        HttpEntity<byte[]> entity = new HttpEntity<>(body, headers);

        // 两个并发同参请求：修复前全局态互扰会偶发 500，修复后请求局部态应双双 200 且结果一致。
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            java.util.concurrent.Future<ResponseEntity<byte[]>> first = pool.submit(
                    () -> http.postForEntity("/api/orbit/visibility/search", entity, byte[].class));
            java.util.concurrent.Future<ResponseEntity<byte[]>> second = pool.submit(
                    () -> http.postForEntity("/api/orbit/visibility/search", entity, byte[].class));
            ResponseEntity<byte[]> concurrentFirst = first.get(180, java.util.concurrent.TimeUnit.SECONDS);
            ResponseEntity<byte[]> concurrentSecond = second.get(180, java.util.concurrent.TimeUnit.SECONDS);
            assertEquals(200, concurrentFirst.getStatusCodeValue());
            assertEquals(200, concurrentSecond.getStatusCodeValue());

            // 串行对照请求：与并发结果逐字节一致（流式 JSON 字段顺序确定）。
            ResponseEntity<byte[]> serial = http.postForEntity("/api/orbit/visibility/search",
                    entity, byte[].class);
            assertEquals(200, serial.getStatusCodeValue());
            JsonNode concurrentFirstBody = STRICT_JSON.readTree(concurrentFirst.getBody());
            JsonNode concurrentSecondBody = STRICT_JSON.readTree(concurrentSecond.getBody());
            JsonNode serialBody = STRICT_JSON.readTree(serial.getBody());
            assertEquals(concurrentFirstBody, concurrentSecondBody);
            assertEquals(concurrentFirstBody, serialBody);
            // 结果有效性：请求参数复用既有用例，正常路径必然产出可见弧段。
            assertTrue(com.runisys.orbit.spacevisibility.testsupport.BallisticResponseAssertions
                    .singlePayloadAsLegacy(concurrentFirstBody).path("best").path("visibleArcCount").asInt() > 0);
        } finally {
            pool.shutdownNow();
        }
    }
}
