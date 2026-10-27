package com.runisys.orbit.spacevisibility.api.space.catalog;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.*;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.*;
import org.springframework.test.web.servlet.*;

/** HTTP全链路使用独立H2和系统临时目录，不读取demo文件数据库或用户运行目录。 */
@SpringBootTest(
        properties = {
            "space.catalog.import.enabled=true",
            "space.catalog.demo-allow-anonymous-write=true",
            "space.visibility.web.allowed-origins=http://127.0.0.1:15130"
        })
@ActiveProfiles("demo")
@AutoConfigureMockMvc
class CatalogHttpTest {
    @org.junit.jupiter.api.io.TempDir static Path ROOT;

    @DynamicPropertySource
    static void isolated(DynamicPropertyRegistry p) {
        String db = "jdbc:h2:mem:c06_" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1";
        p.add("spring.datasource.url", () -> db);
        p.add("spring.datasource.driver-class-name", () -> "org.h2.Driver");
        p.add("spring.datasource.username", () -> "sa");
        p.add("spring.datasource.password", () -> "");
        p.add("ballistic.files.root", () -> ROOT.resolve("ballistic").toString());
        p.add("space.catalog.import.storage-root", () -> ROOT.resolve("catalog").toString());
    }

    @Autowired MockMvc http;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;
    @Autowired org.springframework.core.env.ConfigurableEnvironment environment;
    @Autowired com.runisys.orbit.spacevisibility.application.space.catalog.CatalogReadService reads;

    @Autowired
    @org.springframework.beans.factory.annotation.Qualifier("catalogImportExecutor")
    java.util.concurrent.ThreadPoolExecutor executor;

    static final String BASE = "/api/v1/space/catalog", REASON = "为目录HTTP回归验证进行本次修改";

    /** 极端JSON指数在建树/普通文本输出前拒绝；HTTP补丁无写入，异步导入明确失败而非遗留危险raw。 */
    @Test
    void extremeNumericResourcesFailSafelyWithoutCatalogOrAuditWrites() throws Exception {
        long auditBefore =
                jdbc.queryForObject("SELECT COUNT(*) FROM ZG_CATALOG_CHANGE_LOG", Long.class);
        for (String value : Arrays.asList("1e1000000000", "1e-1000000000")) {
            http.perform(
                            put(BASE + "/items/satellites/C08-NUMERIC-NOTFOUND")
                                    .contentType("application/json")
                                    .content(
                                            "{\"patch\":{\"weightKg\":"
                                                    + value
                                                    + "},\"expectedRowVersion\":0,\"reason\":\""
                                                    + REASON
                                                    + "\"}"))
                    .andExpect(status().isPayloadTooLarge())
                    .andExpect(jsonPath("$.code").value("NUMBER_LIMIT"))
                    .andExpect(jsonPath("$.requestId").isNotEmpty());
        }
        JsonNode batch =
                upload(
                        "{\"schemaVersion\":\"1.0\",\"catalogType\":\"STATION\",\"items\":[{\"catalogKey\":\"C08-NUMERIC-"
                                + UUID.randomUUID()
                                + "\",\"longitudeDeg\":1e-1000000000}]}");
        batch = ready(batch.path("batchId").asText());
        assertThat(batch.path("status").asText()).isEqualTo("VALIDATION_FAILED");
        assertThat(batch.path("issues").findValue("code").asText()).isEqualTo("NUMBER_LIMIT");
        http.perform(get(BASE + "/imports/" + batch.path("batchId").asText() + "/rows"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(0));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ZG_CATALOG_CHANGE_LOG", Long.class))
                .isEqualTo(auditBefore);
    }

    JsonNode body(MvcResult r) throws Exception {
        return mapper.readTree(r.getResponse().getContentAsByteArray());
    }

    JsonNode upload(String text) throws Exception {
        return body(
                http.perform(
                                multipart(BASE + "/imports")
                                        .file(
                                                new MockMultipartFile(
                                                        "file",
                                                        "station.json",
                                                        "application/json",
                                                        text.getBytes("UTF-8")))
                                        .param("catalogType", "STATION")
                                        .param("format", "JSON")
                                        .header("X-Operator-Id", "FAKE"))
                        .andExpect(status().isAccepted())
                        .andReturn());
    }

    JsonNode uploadFile(String filename, String type, String format, byte[] bytes)
            throws Exception {
        return body(
                http.perform(
                                multipart(BASE + "/imports")
                                        .file(
                                                new MockMultipartFile(
                                                        "file",
                                                        filename,
                                                        "application/octet-stream",
                                                        bytes))
                                        .param("catalogType", type)
                                        .param("format", format))
                        .andExpect(status().isAccepted())
                        .andReturn());
    }

    JsonNode commitBatch(String id, boolean warnings) throws Exception {
        JsonNode b = ready(id);
        return body(
                http.perform(
                                post(BASE + "/imports/" + id + "/commit")
                                        .contentType("application/json")
                                        .content(
                                                "{\"confirmText\":\"确认导入\",\"reason\":\""
                                                        + REASON
                                                        + "\",\"allowWarnings\":"
                                                        + warnings
                                                        + ",\"expectedVersion\":"
                                                        + b.path("version")
                                                        + ",\"baseCatalogVersion\":"
                                                        + b.path("baseCatalogVersion")
                                                        + "}"))
                        .andExpect(status().isOk())
                        .andReturn());
    }

    JsonNode rollbackBatch(JsonNode b, long catalogVersion) throws Exception {
        return body(
                http.perform(
                                post(BASE + "/imports/" + b.path("batchId").asText() + "/rollback")
                                        .contentType("application/json")
                                        .content(
                                                "{\"confirmText\":\"确认回滚\",\"reason\":\""
                                                        + REASON
                                                        + "\",\"expectedVersion\":"
                                                        + b.path("version")
                                                        + ",\"expectedCatalogVersion\":"
                                                        + catalogVersion
                                                        + "}"))
                        .andExpect(status().isOk())
                        .andReturn());
    }

    @Test
    void idempotencyCorsPreflightDoesNotExecuteUpload() throws Exception {
        long before =
                jdbc.queryForObject("SELECT COUNT(*) FROM ZG_CATALOG_IMPORT_BATCH", Long.class);
        http.perform(
                        options(BASE + "/imports")
                                .header("Origin", "http://127.0.0.1:15130")
                                .header("Access-Control-Request-Method", "POST")
                                .header(
                                        "Access-Control-Request-Headers",
                                        "content-type,idempotency-key"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "http://127.0.0.1:15130"))
                .andExpect(
                        header().string(
                                        "Access-Control-Allow-Headers",
                                        org.hamcrest.Matchers.containsString("idempotency-key")));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ZG_CATALOG_IMPORT_BATCH", Long.class))
                .isEqualTo(before);
    }

    JsonNode ready(String id) throws Exception {
        for (int n = 0; n < 200; n++) {
            JsonNode b =
                    body(
                            http.perform(get(BASE + "/imports/" + id))
                                    .andExpect(status().isOk())
                                    .andReturn());
            if (Arrays.asList("VALIDATED", "VALIDATION_FAILED").contains(b.path("status").asText()))
                return b;
            Thread.sleep(10);
        }
        throw new AssertionError("校验未结束");
    }

    @Test
    void capabilitiesAndStationLifecycleUseTrustedActor() throws Exception {
        http.perform(get(BASE + "/capabilities"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.identityMode").value("DEMO_ANONYMOUS"));
        String id =
                upload(
                                "{\"schemaVersion\":\"1.0\",\"catalogType\":\"STATION\",\"items\":[{\"catalogKey\":\"STA-http\",\"name\":\"测试站\",\"longitudeDeg\":123.123456,\"latitudeDeg\":32,\"heightM\":50,\"minElevationDeg\":5,\"maxElevationDeg\":90}]}")
                        .path("batchId")
                        .asText();
        JsonNode b = ready(id);
        assertThat(b.path("status").asText()).isEqualTo("VALIDATED");
        http.perform(get(BASE + "/imports/" + id + "/rows").param("pageSize", "1"))
                .andExpect(status().isOk());
        http.perform(post(BASE + "/imports/" + id + "/validate")).andExpect(status().isAccepted());
        b = ready(id);
        http.perform(
                        post(BASE + "/imports/" + id + "/commit")
                                .contentType("application/json")
                                .content(
                                        "{\"confirmText\":\"确认导入\",\"reason\":\""
                                                + REASON
                                                + "\",\"allowWarnings\":true,\"expectedVersion\":\""
                                                + b.path("version").asText()
                                                + "\",\"baseCatalogVersion\":"
                                                + b.path("baseCatalogVersion")
                                                + "}"))
                .andExpect(status().isOk());
        http.perform(get(BASE + "/items/stations/STA-http"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("测试站"));
        http.perform(
                        put(BASE + "/items/stations/STA-http")
                                .contentType("application/json")
                                .content(
                                        "{\"patch\":{\"name\":\"新站名\"},\"expectedRowVersion\":1,\"reason\":\""
                                                + REASON
                                                + "\"}"))
                .andExpect(status().isOk());
        http.perform(
                        delete(BASE + "/items/stations/STA-http")
                                .contentType("application/json")
                                .content(
                                        "{\"confirmText\":\"确认删除\",\"expectedRowVersion\":2,\"reason\":\""
                                                + REASON
                                                + "\"}"))
                .andExpect(status().isOk());
        http.perform(
                        post(BASE + "/items/stations/STA-http/restore")
                                .contentType("application/json")
                                .content(
                                        "{\"expectedRowVersion\":3,\"reason\":\"" + REASON + "\"}"))
                .andExpect(status().isOk());
        assertThat(
                        jdbc.queryForObject(
                                "SELECT COUNT(*) FROM ZG_CATALOG_CHANGE_LOG WHERE OPERATOR_ID_ <> 'DEMO_USER'",
                                Long.class))
                .isZero();
        http.perform(get(BASE + "/changes")).andExpect(status().isOk());
    }

    @Test
    void missingMultipartFileIsBadRequestAndGatesStillRunFirst() throws Exception {
        long batches =
                jdbc.queryForObject("SELECT COUNT(*) FROM ZG_CATALOG_IMPORT_BATCH", Long.class);
        java.util.List<String> files;
        try (java.util.stream.Stream<Path> paths = Files.walk(ROOT)) {
            files =
                    paths.map(Path::toString)
                            .sorted()
                            .collect(java.util.stream.Collectors.toList());
        }
        org.springframework.core.env.MapPropertySource overrides =
                new org.springframework.core.env.MapPropertySource(
                        "c06-missing-file", new HashMap<>());
        environment.getPropertySources().addFirst(overrides);
        try {
            overrides.getSource().put("space.catalog.import.enabled", false);
            http.perform(
                            multipart(BASE + "/imports")
                                    .param("catalogType", "STATION")
                                    .param("format", "CSV"))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("CATALOG_DISABLED"));
            overrides.getSource().put("space.catalog.import.enabled", true);
            overrides.getSource().put("space.catalog.demo-allow-anonymous-write", false);
            http.perform(
                            multipart(BASE + "/imports")
                                    .param("catalogType", "STATION")
                                    .param("format", "CSV"))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("CATALOG_WRITE_DISABLED"));
            overrides.getSource().put("space.catalog.demo-allow-anonymous-write", true);
            JsonNode error =
                    body(
                            http.perform(
                                            multipart(BASE + "/imports")
                                                    .param("catalogType", "STATION")
                                                    .param("format", "CSV"))
                                    .andExpect(status().isBadRequest())
                                    .andExpect(jsonPath("$.code").value("INVALID_PARAMETER"))
                                    .andExpect(jsonPath("$.requestId").isNotEmpty())
                                    .andReturn());
            assertThat(UUID.fromString(error.path("requestId").asText())).isNotNull();
        } finally {
            environment.getPropertySources().remove("c06-missing-file");
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ZG_CATALOG_IMPORT_BATCH", Long.class))
                .isEqualTo(batches);
        try (java.util.stream.Stream<Path> paths = Files.walk(ROOT)) {
            assertThat(
                            paths.map(Path::toString)
                                    .sorted()
                                    .collect(java.util.stream.Collectors.toList()))
                    .isEqualTo(files);
        }
    }

    /** 所有必填版本拒绝null/负数/小数字符串，合法long边界在绑定层精确接受，不经double。 */
    @Test
    void requiredVersionFieldsRejectNullAndInvalidTextAndAcceptLongBoundaries() throws Exception {
        String[][] actions = {
            {"commit", "expectedVersion"},
            {"commit", "baseCatalogVersion"},
            {"rollback", "expectedVersion"},
            {"rollback", "expectedCatalogVersion"},
            {"edit", "expectedRowVersion"},
            {"delete", "expectedRowVersion"},
            {"restore", "expectedRowVersion"}
        };
        for (String[] action : actions)
            for (String invalid :
                    new String[] {"null", "\"-1\"", "\"1.5\"", "\"9223372036854775808\""}) {
                com.fasterxml.jackson.databind.node.ObjectNode request = mapper.createObjectNode();
                request.put("reason", REASON);
                request.put("expectedVersion", 0);
                request.put("baseCatalogVersion", 0);
                request.put("expectedCatalogVersion", 0);
                request.put("expectedRowVersion", 0);
                request.set(action[1], mapper.readTree(invalid));
                org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder builder;
                if (action[0].equals("commit")) {
                    request.remove(Arrays.asList("expectedCatalogVersion", "expectedRowVersion"));
                    request.put("confirmText", "确认导入");
                    builder = post(BASE + "/imports/missing/commit");
                } else if (action[0].equals("rollback")) {
                    request.remove(Arrays.asList("baseCatalogVersion", "expectedRowVersion"));
                    request.put("confirmText", "确认回滚");
                    builder = post(BASE + "/imports/missing/rollback");
                } else {
                    request.remove(
                            Arrays.asList(
                                    "expectedVersion",
                                    "baseCatalogVersion",
                                    "expectedCatalogVersion"));
                    if (action[0].equals("edit")) {
                        request.putObject("patch").put("name", "版本校验");
                        builder = put(BASE + "/items/stations/missing");
                    } else if (action[0].equals("delete")) {
                        request.put("confirmText", "确认删除");
                        builder = delete(BASE + "/items/stations/missing");
                    } else builder = post(BASE + "/items/stations/missing/restore");
                }
                http.perform(builder.contentType("application/json").content(request.toString()))
                        .andExpect(status().isBadRequest())
                        .andExpect(jsonPath("$.requestId").isNotEmpty());
            }
        for (String value :
                new String[] {"0", "9223372036854775807", "\"0\"", "\"9223372036854775807\""}) {
            com.fasterxml.jackson.databind.node.ObjectNode node =
                    CatalogJson.body("{\"version\":" + value + "}", "version");
            assertThat(CatalogJson.version(node, "version"))
                    .isEqualTo(Long.valueOf(node.path("version").asText()));
        }
    }

    @Test
    void bindingAndUntrustedFieldsAreBadRequests() throws Exception {
        http.perform(get(BASE + "/items/SATELLITE"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.requestId").isNotEmpty());
        http.perform(get(BASE + "/imports").param("pageSize", "oops"))
                .andExpect(status().isBadRequest());
        http.perform(get(BASE + "/changes").param("from", "yesterday"))
                .andExpect(status().isBadRequest());
        http.perform(
                        put(BASE + "/items/stations/any")
                                .contentType("application/json")
                                .content(
                                        "{\"patch\":{},\"operatorId\":\"ADMIN\",\"allowWarnings\":true}"))
                .andExpect(status().isBadRequest());
        http.perform(
                        put(BASE + "/items/stations/any")
                                .contentType("application/json")
                                .content(
                                        "{\"patch\":{\"roles\":[\"ADMIN\"]},\"expectedRowVersion\":0,\"reason\":\""
                                                + REASON
                                                + "\",\"allowWarnings\":true}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void exactAdapterDoesNotMutateNestedCanonicalOrRoundUnsafeIntegers() throws Exception {
        ObjectMapper precise =
                mapper.copy().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
        JsonNode original =
                precise.readTree(
                        "{\"raw\":{\"a\":9007199254740993,\"v\":1.1234567890123456789},\"before\":[null,0.00000000000001]}");
        JsonNode copy = original.deepCopy(), adapted = CatalogJson.exact(original);
        assertThat(original).isEqualTo(copy);
        assertThat(original.path("raw").path("a").isIntegralNumber()).isTrue();
        assertThat(adapted.path("raw").path("a").textValue()).isEqualTo("9007199254740993");
        assertThat(adapted.path("raw").path("v").textValue()).isEqualTo("1.1234567890123456789");
        assertThat(adapted.path("before").get(1).textValue()).isEqualTo("0.00000000000001");
    }

    @Test
    void everyNonSoleDemoProfileFailsClosedBeforeBindingOrSaving() throws Exception {
        long batches =
                jdbc.queryForObject("SELECT COUNT(*) FROM ZG_CATALOG_IMPORT_BATCH", Long.class);
        long audit = jdbc.queryForObject("SELECT COUNT(*) FROM ZG_CATALOG_CHANGE_LOG", Long.class);
        try {
            for (String[] profiles :
                    new String[][] {
                        {}, {"prod"}, {"production"}, {"demo", "prod"}, {"demo", "other"}
                    }) {
                environment.setActiveProfiles(profiles);
                http.perform(
                                post(BASE + "/imports")
                                        .header("X-User", "ADMIN")
                                        .cookie(
                                                new javax.servlet.http.Cookie(
                                                        "roles", "SPACE_CATALOG_WRITE")))
                        .andExpect(status().isForbidden())
                        .andExpect(jsonPath("$.code").value("CATALOG_WRITE_DISABLED"));
                http.perform(get(BASE + "/imports")).andExpect(status().isUnauthorized());
                http.perform(delete(BASE + "/items/stations/any"))
                        .andExpect(status().isForbidden());
                for (String suffix : new String[] {"payload", "payload-profiles"})
                    http.perform(
                                    put("/api/v1/space/satellites/1/" + suffix)
                                            .contentType("application/json")
                                            .content("{}"))
                            .andExpect(status().isForbidden());
                http.perform(get(BASE + "/capabilities"))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.identityMode").value("PRODUCTION_CLOSED"))
                        .andExpect(jsonPath("$.legacyPayloadWriteAllowed").value(false));
            }
        } finally {
            environment.setActiveProfiles("demo");
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ZG_CATALOG_IMPORT_BATCH", Long.class))
                .isEqualTo(batches);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ZG_CATALOG_CHANGE_LOG", Long.class))
                .isEqualTo(audit);
    }

    @Test
    void demoReadOnlyAndDisabledFeatureHaveSeparateLegacyCapability() throws Exception {
        org.springframework.core.env.MapPropertySource overrides =
                new org.springframework.core.env.MapPropertySource("c06-gates", new HashMap<>());
        environment.getPropertySources().addFirst(overrides);
        try {
            overrides.getSource().put("space.catalog.demo-allow-anonymous-write", false);
            http.perform(get(BASE + "/imports")).andExpect(status().isOk());
            http.perform(post(BASE + "/imports")).andExpect(status().isForbidden());
            http.perform(post(BASE + "/items/stations/any/restore"))
                    .andExpect(status().isForbidden());
            http.perform(get(BASE + "/capabilities"))
                    .andExpect(jsonPath("$.identityMode").value("DEMO_READ_ONLY"))
                    .andExpect(jsonPath("$.readAllowed").value(true))
                    .andExpect(jsonPath("$.deleteAllowed").value(false));
            overrides.getSource().put("space.catalog.import.enabled", false);
            overrides.getSource().put("space.catalog.demo-allow-anonymous-write", true);
            http.perform(post(BASE + "/imports")).andExpect(status().isNotFound());
            http.perform(get(BASE + "/imports")).andExpect(status().isNotFound());
            http.perform(get(BASE + "/capabilities"))
                    .andExpect(jsonPath("$.identityMode").value("DISABLED"))
                    .andExpect(jsonPath("$.writeAllowed").value(false))
                    .andExpect(jsonPath("$.legacyPayloadWriteAllowed").value(true));
            http.perform(
                            put("/api/v1/space/satellites/1/payload")
                                    .contentType("application/json")
                                    .content(
                                            "{\"minDistanceKm\":100,\"maxDistanceKm\":8000,\"azimuthMinDeg\":10,\"azimuthMaxDeg\":350,\"elevationMinDeg\":-80,\"elevationMaxDeg\":80,\"angleRateDegPerSec\":0.5,\"sunAvoidHalfAngleDeg\":15}"))
                    .andExpect(status().isOk());
            http.perform(
                            put("/api/v1/space/satellites/1/payload-profiles")
                                    .contentType("application/json")
                                    .content(
                                            "{\"payloadType\":\"SPACE\",\"minDistanceKm\":100,\"maxDistanceKm\":8000,\"azimuthMinDeg\":10,\"azimuthMaxDeg\":350,\"elevationMinDeg\":-80,\"elevationMaxDeg\":80,\"angleRateDegPerSec\":0.5,\"sunAvoidHalfAngleDeg\":15}"))
                    .andExpect(status().isOk());
        } finally {
            environment.getPropertySources().remove("c06-gates");
        }
    }

    @Test
    void decimalBoundaryCopiesCanonicalAndNameEditPreservesAllDigits() throws Exception {
        String payload =
                "{\"schemaVersion\":\"1.0\",\"catalogType\":\"SATELLITE\",\"items\":[{\"catalogKey\":\"SAT-exact\",\"name\":\"精确卫星\",\"modelType\":\"KEPLER_6\",\"epochTime\":\"2026-01-01T00:00:00Z\",\"semiMajorAxisKm\":9007199254740.993123456,\"eccentricity\":0.000123456789,\"inclinationDeg\":30,\"meanAnomalyDeg\":40,\"raanDeg\":50,\"argPeriapsisDeg\":60}]}";
        String batch =
                uploadFile("exact.json", "SATELLITE", "JSON", payload.getBytes("UTF-8"))
                        .path("batchId")
                        .asText();
        ready(batch);
        JsonNode preview =
                body(http.perform(get(BASE + "/imports/" + batch + "/rows"))
                                .andExpect(status().isOk())
                                .andReturn())
                        .path("records")
                        .get(0);
        assertThat(preview.path("raw").path("semiMajorAxisKm").textValue())
                .isEqualTo("9007199254740.993123456");
        assertThat(preview.path("normalized").path("semiMajorAxisM").textValue())
                .isEqualTo("9007199254740993.123456");
        commitBatch(batch, true);
        JsonNode canonical =
                reads.item(
                        com.runisys.orbit.spacevisibility.application.space.catalog.CatalogModels
                                .CatalogType.SATELLITE,
                        "SAT-exact",
                        false);
        JsonNode r =
                body(
                        http.perform(get(BASE + "/items/satellites/SAT-exact"))
                                .andExpect(status().isOk())
                                .andReturn());
        assertThat(r.path("semiMajorAxis").asText()).isEqualTo("9007199254740993.123456");
        assertThat(r.path("eccentricity").asText()).isEqualTo("0.000123456789");
        assertThat(canonical.path("semiMajorAxis").isNumber()).isTrue();
        http.perform(
                        put(BASE + "/items/satellites/SAT-exact")
                                .contentType("application/json")
                                .content(
                                        "{\"patch\":{\"name\":\"精确改名\",\"semiMajorAxisKm\":\"9007199254740.993123456\"},\"expectedRowVersion\":\"1\",\"reason\":\""
                                                + REASON
                                                + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.semiMajorAxis").value("9007199254740993.123456"));
        assertThat(
                        jdbc.queryForObject(
                                "SELECT A_ FROM ZG_XZ_MANAGE WHERE CATALOG_KEY_='SAT-exact'",
                                java.math.BigDecimal.class))
                .isEqualByComparingTo("9007199254740993.123456");
        JsonNode changes =
                body(
                        http.perform(get(BASE + "/changes").param("catalogKey", "SAT-exact"))
                                .andExpect(status().isOk())
                                .andReturn());
        assertThat(changes.toString()).contains("9007199254740993.123456");
        assertThat(changes.path("records").get(0).path("before").path("semiMajorAxisM").textValue())
                .isEqualTo("9007199254740993.123456");
    }

    @Test
    void fourFormatsCommitAndLatestBatchCanReverseTwice() throws Exception {
        String csv =
                "catalogKey,name,longitudeDeg,latitudeDeg,heightM,minElevationDeg,maxElevationDeg\nSTA-csv,CSV站,120,30,10,5,90\n";
        String csvId =
                uploadFile("a.csv", "STATION", "CSV", csv.getBytes("UTF-8"))
                        .path("batchId")
                        .asText();
        commitBatch(csvId, true);
        byte[] excel;
        try (org.apache.poi.xssf.usermodel.XSSFWorkbook workbook =
                        new org.apache.poi.xssf.usermodel.XSSFWorkbook();
                java.io.ByteArrayOutputStream output = new java.io.ByteArrayOutputStream()) {
            org.apache.poi.ss.usermodel.Sheet sheet = workbook.createSheet();
            String[] fields = {
                "catalogKey",
                "name",
                "longitudeDeg",
                "latitudeDeg",
                "heightM",
                "minElevationDeg",
                "maxElevationDeg"
            };
            String[] values = {"STA-excel", "Excel站", "121", "31", "20", "5", "90"};
            org.apache.poi.ss.usermodel.Row h = sheet.createRow(0), r = sheet.createRow(1);
            for (int i = 0; i < fields.length; i++) {
                h.createCell(i).setCellValue(fields[i]);
                r.createCell(i).setCellValue(values[i]);
            }
            workbook.write(output);
            excel = output.toByteArray();
        }
        commitBatch(uploadFile("a.xlsx", "STATION", "EXCEL", excel).path("batchId").asText(), true);
        String tle =
                "1 54699U 22169A   26222.92719756 -.00000049  00000-0  34238-4 0  9991\n2 54699  59.9959  59.5305 0002059 300.6111  59.4721 14.29555684191183\n";
        String tleId =
                uploadFile("a.tle", "SATELLITE", "TLE", tle.getBytes("UTF-8"))
                        .path("batchId")
                        .asText();
        JsonNode tb = ready(tleId);
        assertThat(tb.path("status").asText()).isEqualTo("VALIDATED");
        commitBatch(tleId, true);
        String jsonId =
                upload(
                                "{\"schemaVersion\":\"1.0\",\"catalogType\":\"STATION\",\"items\":[{\"catalogKey\":\"STA-reverse\",\"name\":\"回滚站\",\"longitudeDeg\":123,\"latitudeDeg\":32,\"heightM\":50,\"minElevationDeg\":5,\"maxElevationDeg\":90}]}")
                        .path("batchId")
                        .asText();
        JsonNode committed = commitBatch(jsonId, true);
        JsonNode reversed =
                rollbackBatch(committed, committed.path("committedCatalogVersion").asLong());
        http.perform(get(BASE + "/items/stations/STA-reverse")).andExpect(status().isNotFound());
        JsonNode again = rollbackBatch(reversed, reversed.path("committedCatalogVersion").asLong());
        http.perform(get(BASE + "/items/stations/STA-reverse"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rowVersion").value(3));
        assertThat(again.path("rollbackOf").asText()).isEqualTo(reversed.path("batchId").asText());
    }

    @Test
    void warningsErrorsConflictsAndDownloadsKeepSafeContracts() throws Exception {
        StringBuilder csv =
                new StringBuilder(
                        "catalogKey,name,longitudeDeg,latitudeDeg,heightM,minElevationDeg,maxElevationDeg\n");
        for (int i = 0; i < 25; i++)
            csv.append("STA-bad-").append(i).append(",=中文公式,999,32,0,5,90\n");
        String bad =
                uploadFile("bad.csv", "STATION", "CSV", csv.toString().getBytes("UTF-8"))
                        .path("batchId")
                        .asText();
        assertThat(ready(bad).path("status").asText()).isEqualTo("VALIDATION_FAILED");
        JsonNode b = ready(bad);
        http.perform(
                        post(BASE + "/imports/" + bad + "/commit")
                                .contentType("application/json")
                                .content(
                                        "{\"confirmText\":\"确认导入\",\"reason\":\""
                                                + REASON
                                                + "\",\"allowWarnings\":true,\"expectedVersion\":"
                                                + b.path("version")
                                                + ",\"baseCatalogVersion\":"
                                                + b.path("baseCatalogVersion")
                                                + "}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.requestId").isNotEmpty());
        MvcResult download =
                http.perform(get(BASE + "/imports/" + bad + "/errors.csv"))
                        .andExpect(status().isOk())
                        .andExpect(
                                header().string(
                                                "Content-Disposition",
                                                "attachment; filename=\"catalog-errors.csv\""))
                        .andReturn();
        byte[] bytes = download.getResponse().getContentAsByteArray();
        assertThat(Arrays.copyOf(bytes, 3)).containsExactly((byte) 0xef, (byte) 0xbb, (byte) 0xbf);
        String content = new String(bytes, "UTF-8");
        assertThat(content).contains("'=中文公式", "STA-bad-24");
        for (String f : new String[] {"CSV", "EXCEL"}) {
            MvcResult template =
                    http.perform(
                                    get(BASE + "/imports/template")
                                            .param("catalogType", "STATION")
                                            .param("format", f))
                            .andExpect(status().isOk())
                            .andReturn();
            if (f.equals("EXCEL"))
                try (org.apache.poi.xssf.usermodel.XSSFWorkbook wb =
                        new org.apache.poi.xssf.usermodel.XSSFWorkbook(
                                new java.io.ByteArrayInputStream(
                                        template.getResponse().getContentAsByteArray()))) {
                    assertThat(wb.getSheetAt(0).getRow(0).getCell(0).getStringCellValue())
                            .isEqualTo("action");
                    assertThat(template.getResponse().getContentType())
                            .isEqualTo(
                                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
                }
            else
                assertThat(new String(template.getResponse().getContentAsByteArray(), "UTF-8"))
                        .contains("longitudeDeg");
        }
        String warn =
                upload(
                                "{\"schemaVersion\":\"1.0\",\"catalogType\":\"STATION\",\"items\":[{\"catalogKey\":\"STA-warn\",\"name\":\"警告站\",\"longitudeDeg\":123,\"latitudeDeg\":32,\"heightM\":50,\"minElevationDeg\":5,\"maxElevationDeg\":90,\"unknown\":1}]}")
                        .path("batchId")
                        .asText();
        b = ready(warn);
        http.perform(
                        post(BASE + "/imports/" + warn + "/commit")
                                .contentType("application/json")
                                .content(
                                        "{\"confirmText\":\"确认导入\",\"reason\":\""
                                                + REASON
                                                + "\",\"expectedVersion\":"
                                                + b.path("version")
                                                + ",\"baseCatalogVersion\":"
                                                + b.path("baseCatalogVersion")
                                                + "}"))
                .andExpect(status().isUnprocessableEntity());
        commitBatch(warn, true);
        http.perform(
                        put(BASE + "/items/stations/STA-warn")
                                .contentType("application/json")
                                .content(
                                        "{\"patch\":{\"name\":\"冲突\"},\"expectedRowVersion\":0,\"reason\":\""
                                                + REASON
                                                + "\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.conflictKeys[0]").value("STA-warn"))
                .andExpect(jsonPath("$.requestId").isNotEmpty());
    }

    @Test
    void malformedAndOverLimitInputsAreRejectedBeforeBatchSave() throws Exception {
        long before =
                jdbc.queryForObject("SELECT COUNT(*) FROM ZG_CATALOG_IMPORT_BATCH", Long.class);
        for (String version : new String[] {"-1", "1.5", "\"9223372036854775808\"", "true"})
            http.perform(
                            delete(BASE + "/items/stations/no")
                                    .contentType("application/json")
                                    .content(
                                            "{\"expectedRowVersion\":"
                                                    + version
                                                    + ",\"confirmText\":\"确认删除\",\"reason\":\""
                                                    + REASON
                                                    + "\"}"))
                    .andExpect(status().isBadRequest());
        http.perform(put(BASE + "/items/stations/no").contentType("application/json").content("{"))
                .andExpect(status().isBadRequest());
        for (String size : new String[] {"0", "201"})
            http.perform(get(BASE + "/imports").param("pageSize", size))
                    .andExpect(status().isBadRequest());
        for (String filename : new String[] {"../bad.csv", "bad.exe"})
            http.perform(
                            multipart(BASE + "/imports")
                                    .file(
                                            new MockMultipartFile(
                                                    "file", filename, "text/csv", new byte[] {1}))
                                    .param("catalogType", "STATION")
                                    .param("format", "CSV"))
                    .andExpect(status().isBadRequest());
        http.perform(
                        multipart(BASE + "/imports")
                                .file(
                                        new MockMultipartFile(
                                                "file", "a.csv", "text/csv", new byte[0]))
                                .param("catalogType", "STATION")
                                .param("format", "CSV"))
                .andExpect(status().isBadRequest());
        http.perform(
                        multipart(BASE + "/imports")
                                .file(
                                        new MockMultipartFile(
                                                "file",
                                                "large.csv",
                                                "text/csv",
                                                new byte[20 * 1024 * 1024 + 1]))
                                .param("catalogType", "STATION")
                                .param("format", "CSV"))
                .andExpect(status().isPayloadTooLarge());
        http.perform(
                        multipart(BASE + "/imports")
                                .file(
                                        new MockMultipartFile(
                                                "file", "a.csv", "text/csv", new byte[] {1}))
                                .param("catalogType", "SYSTEM")
                                .param("format", "CSV"))
                .andExpect(status().isBadRequest());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ZG_CATALOG_IMPORT_BATCH", Long.class))
                .isEqualTo(before);
    }

    @Test
    void saturatedRealQueueReturns503AndReadDatabaseFailureReturnsSafe500() throws Exception {
        java.util.concurrent.CountDownLatch started = new java.util.concurrent.CountDownLatch(1),
                release = new java.util.concurrent.CountDownLatch(1);
        executor.execute(
                () -> {
                    started.countDown();
                    try {
                        release.await();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                });
        assertThat(started.await(2, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
        try {
            for (int i = 0; i < 4; i++) executor.execute(() -> {});
            http.perform(
                            multipart(BASE + "/imports")
                                    .file(
                                            new MockMultipartFile(
                                                    "file",
                                                    "busy.csv",
                                                    "text/csv",
                                                    "catalogKey,name\nSTA-busy,繁忙\n"
                                                            .getBytes("UTF-8")))
                                    .param("catalogType", "STATION")
                                    .param("format", "CSV"))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.code").value("IMPORT_BUSY"))
                    .andExpect(jsonPath("$.requestId").isNotEmpty());
        } finally {
            release.countDown();
        }
        jdbc.execute("ALTER TABLE ZG_CATALOG_CHANGE_LOG RENAME TO C06_TEMP_CHANGE_LOG");
        try {
            String response =
                    http.perform(get(BASE + "/changes"))
                            .andExpect(status().isInternalServerError())
                            .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
                            .andReturn()
                            .getResponse()
                            .getContentAsString();
            assertThat(response).doesNotContain("SELECT", "SQL", "G:\\", "C06_TEMP");
        } finally {
            jdbc.execute("ALTER TABLE C06_TEMP_CHANGE_LOG RENAME TO ZG_CATALOG_CHANGE_LOG");
        }
    }
}
