package com.runisys.orbit.spacevisibility.api.space.catalog;

import static org.assertj.core.api.Assertions.*;

import com.fasterxml.jackson.databind.*;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;

/** 静态合同同时验证新增实际路由、状态、关键字段和全部内部引用，防止只验证JSON语法。 */
class CatalogOpenApiTest {
    /** 入站版本独立于可空响应/有符号DECIMAL，声明非空非负long及精确整数文本。 */
    @Test
    void requiredRequestVersionSchemaIsNonNullableNonnegativeLong() throws Exception {
        JsonNode schemas =
                new ObjectMapper()
                        .readTree(Files.readAllBytes(Paths.get("../docs/openapi/openapi.json")))
                        .path("components")
                        .path("schemas");
        String[][] fields = {
            {"CatalogCommitRequest", "expectedVersion", "baseCatalogVersion"},
            {"CatalogRollbackRequest", "expectedVersion", "expectedCatalogVersion"},
            {"CatalogEditRequest", "expectedRowVersion"},
            {"CatalogDeleteRequest", "expectedRowVersion"},
            {"CatalogRestoreRequest", "expectedRowVersion"}
        };
        for (String[] entry : fields)
            for (int i = 1; i < entry.length; i++) {
                JsonNode property = schemas.path(entry[0]).path("properties").path(entry[i]);
                assertThat(property.path("$ref").asText())
                        .isEqualTo("#/components/schemas/CatalogRequestVersion");
                assertThat(schemas.path(entry[0]).path("required").toString()).contains(entry[i]);
            }
        JsonNode schema = schemas.path("CatalogRequestVersion");
        assertThat(schema.path("nullable").asBoolean()).isFalse();
        JsonNode integer = schema.path("oneOf").get(0), text = schema.path("oneOf").get(1);
        assertThat(integer.path("type").asText()).isEqualTo("integer");
        assertThat(integer.path("minimum").bigIntegerValue()).isEqualTo(java.math.BigInteger.ZERO);
        assertThat(integer.path("maximum").bigIntegerValue())
                .isEqualTo(java.math.BigInteger.valueOf(Long.MAX_VALUE));
        assertThat(text.path("type").asText()).isEqualTo("string");
        assertThat(text.path("description").asText()).contains("9223372036854775807");
        for (String valid : new String[] {"0", "9223372036854775807"})
            assertThat(valid.matches(text.path("pattern").asText())).isTrue();
        for (String invalid : new String[] {"-1", "1.5", "null", ""})
            assertThat(invalid.matches(text.path("pattern").asText())).isFalse();
        // 响应版本仍允许null，普通DECIMAL响应字符串仍可表达负数和小数。
        assertThat(
                        schemas.path("CatalogBatch")
                                .path("properties")
                                .path("baseCatalogVersion")
                                .path("nullable")
                                .asBoolean())
                .isTrue();
        assertThat(
                        "-1.5"
                                .matches(
                                        schemas.path("CatalogItem")
                                                .path("properties")
                                                .path("longitudeDeg")
                                                .path("oneOf")
                                                .get(1)
                                                .path("pattern")
                                                .asText()))
                .isTrue();
    }

    @Test
    void catalogOperationsAndSchemasMatchHttpBoundary() throws Exception {
        JsonNode api =
                new ObjectMapper()
                        .readTree(Files.readAllBytes(Paths.get("../docs/openapi/openapi.json")));
        String root = CatalogController.BASE;
        String[][] operations = {
            {"post", "/imports", "202"},
            {"get", "/imports", "200"},
            {"get", "/imports/template", "200"},
            {"get", "/imports/{batchId}", "200"},
            {"get", "/imports/{batchId}/rows", "200"},
            {"get", "/imports/{batchId}/errors.csv", "200"},
            {"post", "/imports/{batchId}/validate", "202"},
            {"post", "/imports/{batchId}/commit", "200"},
            {"post", "/imports/{batchId}/rollback", "200"},
            {"get", "/items/{catalogType}", "200"},
            {"get", "/items/{catalogType}/{catalogKey}", "200"},
            {"put", "/items/{catalogType}/{catalogKey}", "200"},
            {"delete", "/items/{catalogType}/{catalogKey}", "200"},
            {"post", "/items/{catalogType}/{catalogKey}/restore", "200"},
            {"get", "/changes", "200"},
            {"get", "/capabilities", "200"}
        };
        for (String[] o : operations) {
            JsonNode op = api.path("paths").path(root + o[1]).path(o[0]);
            assertThat(op.isObject()).as(Arrays.toString(o)).isTrue();
            assertThat(op.path("responses").has(o[2])).isTrue();
            if (!o[1].equals("/capabilities")) assertThat(op.path("responses").has("404")).isTrue();
        }
        int actual = 0;
        for (java.lang.reflect.Method method : CatalogController.class.getDeclaredMethods()) {
            org.springframework.web.bind.annotation.RequestMapping mapping =
                    org.springframework.core.annotation.AnnotatedElementUtils.findMergedAnnotation(
                            method, org.springframework.web.bind.annotation.RequestMapping.class);
            if (mapping == null) continue;
            for (String path : mapping.value())
                for (org.springframework.web.bind.annotation.RequestMethod verb :
                        mapping.method()) {
                    assertThat(
                                    api.path("paths")
                                            .path(root + path)
                                            .has(verb.name().toLowerCase(Locale.ROOT)))
                            .as(method.getName())
                            .isTrue();
                    actual++;
                }
        }
        assertThat(actual).isEqualTo(16);
        Set<String> verbs =
                new HashSet<>(
                        Arrays.asList("get", "post", "put", "delete", "patch", "head", "options"));
        int count = 0;
        for (JsonNode p : api.path("paths")) {
            Iterator<String> fields = p.fieldNames();
            while (fields.hasNext()) if (verbs.contains(fields.next())) count++;
        }
        assertThat(count).isEqualTo(51);
        JsonNode schemas = api.path("components").path("schemas");
        assertThat(schemas.path("CatalogError").path("required").toString()).contains("requestId");
        assertThat(
                        schemas.path("CatalogCapabilities")
                                .path("properties")
                                .has("legacyPayloadWriteAllowed"))
                .isTrue();
        assertThat(
                        schemas.path("CatalogItem")
                                .path("properties")
                                .path("semiMajorAxis")
                                .path("oneOf")
                                .size())
                .isEqualTo(2);
        for (String f :
                new String[] {
                    "snapshotSchemaVersion",
                    "catalogVersions",
                    "catalogSnapshotJson",
                    "catalogSnapshotAvailable"
                })
            assertThat(schemas.path("VisibilityTaskResultDetailResponse").path("properties").has(f))
                    .as(f)
                    .isTrue();
        refs(api, api);
    }

    void refs(JsonNode node, JsonNode root) {
        if (node.isObject() && node.has("$ref")) {
            String ref = node.path("$ref").asText();
            assertThat(ref).startsWith("#/");
            assertThat(root.at(ref.substring(1)).isMissingNode()).as(ref).isFalse();
        }
        if (node.isContainerNode()) node.forEach(n -> refs(n, root));
    }
}
