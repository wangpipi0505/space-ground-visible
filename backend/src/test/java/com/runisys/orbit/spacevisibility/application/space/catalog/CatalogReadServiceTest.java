package com.runisys.orbit.spacevisibility.application.space.catalog;

import static com.runisys.orbit.spacevisibility.application.space.catalog.CatalogModels.*;
import static com.runisys.orbit.spacevisibility.application.space.catalog.CatalogWriteModels.*;
import static org.assertj.core.api.Assertions.*;

import com.fasterxml.jackson.databind.node.*;
import org.junit.jupiter.api.Test;

/** 新管理视图不改变旧查询；验证分页边界、字面量筛选和审计字段。 */
class CatalogReadServiceTest extends CatalogWriteFixture {
    @Test
    void activeDeletedAndAllViewsWithPagination() throws Exception {
        CatalogReadService read = new CatalogReadService(writes);
        commit(station("STA-one", "测试_%站"));
        commit(station("STA-two", "第二站"));
        service.delete(
                CatalogType.STATION, "STA-one", new SingleChangeRequest(1L, REASON, "确认删除"), actor);
        assertThat(read.items(CatalogType.STATION, null).path("total").asLong()).isEqualTo(1);
        Query q = new Query();
        q.state = "DELETED";
        ObjectNode result = read.items(CatalogType.STATION, q);
        assertThat(result.path("records").get(0).path("deleted").asBoolean()).isTrue();
        assertThat(result.path("catalogVersion").asLong()).isEqualTo(3);
        assertThat(result.path("pageSize").asInt()).isEqualTo(50);
        q.state = "ALL";
        q.keyword = "_%";
        assertThat(read.items(CatalogType.STATION, q).path("total").asLong()).isEqualTo(1);
        q.keyword = "' OR 1=1 --";
        assertThat(read.items(CatalogType.STATION, q).path("total").asLong()).isZero();
        q.keyword = null;
        q.pageNumber = Integer.MAX_VALUE;
        assertThat(read.items(CatalogType.STATION, q).path("records").size()).isZero();
        assertThat(read.items(CatalogType.STATION, q).path("total").asLong()).isEqualTo(2);
        rejects(() -> read.item(CatalogType.STATION, "STA-one", false), "CATALOG_NOT_FOUND");
        assertThat(read.item(CatalogType.STATION, "STA-one", true).path("deleted").asBoolean())
                .isTrue();
        ChangeQuery c = new ChangeQuery();
        c.type = CatalogType.STATION;
        c.action = "DELETE";
        ObjectNode changes = read.changes(c);
        assertThat(changes.path("total").asLong()).isEqualTo(1);
        assertThat(changes.path("records").get(0).path("after").path("rowVersion").asLong())
                .isEqualTo(2);
    }

    @Test
    void invalidAndInapplicableFiltersAreRejected() throws Exception {
        CatalogReadService read = new CatalogReadService(writes);
        Query q = new Query();
        q.modelType = "KEPLER_6";
        rejects(() -> read.items(CatalogType.STATION, q), "INVALID_PARAMETER");
        q.modelType = null;
        q.belong = "A";
        rejects(() -> read.items(CatalogType.SATELLITE, q), "INVALID_PARAMETER");
        q.belong = null;
        q.state = "ZG_STATION";
        rejects(() -> read.items(CatalogType.STATION, q), "INVALID_PARAMETER");
        q.state = null;
        q.source = "SYSTEM";
        rejects(() -> read.items(CatalogType.STATION, q), "INVALID_PARAMETER");
        q.source = null;
        q.pageSize = 201;
        rejects(() -> read.items(CatalogType.STATION, q), "INVALID_PAGE");
        rejects(() -> read.items(null, null), "INVALID_PARAMETER");
    }

    @Test
    void deletedOnlyBelongLeavesActiveDictionaryAndRestoreReturnsIt() throws Exception {
        jdbc.update(
                "INSERT INTO ZG_XZ_MANAGE_TARGET(CATALOG_KEY_,NAME_,MODEL_TYPE_,BELONG_) VALUES('TGT-old','历史目标','历史模型','ONLY')");
        ObjectNode patch =
                node(
                        "{\"catalogKey\":\"TGT-new\",\"name\":\"新目标\",\"modelType\":\"KEPLER_6\",\"epochTime\":\"2026-01-01T00:00:00Z\",\"semiMajorAxisKm\":7000,\"eccentricity\":.01,\"inclinationDeg\":30,\"meanAnomalyDeg\":40,\"raanDeg\":50,\"argPeriapsisDeg\":60,\"belong\":\"ONLY\"}"
                                .replace(":.01", ":0.01"));
        ObjectNode data = json.createObjectNode();
        data.putArray("items").add(patch);
        String a = preview(CatalogType.TARGET, data.toString());
        assertThat(repository.rows(a, 1, 50, null, null).toString()).doesNotContain("NEW_BELONG");
        service.delete(
                CatalogType.TARGET, "TGT-old", new SingleChangeRequest(0L, REASON, "确认删除"), actor);
        String b = preview(CatalogType.TARGET, data.toString());
        assertThat(repository.rows(b, 1, 50, null, null).toString()).contains("NEW_BELONG");
        service.restore(
                CatalogType.TARGET, "TGT-old", new SingleChangeRequest(1L, REASON, "确认恢复"), actor);
        String c = preview(CatalogType.TARGET, data.toString());
        assertThat(repository.rows(c, 1, 50, null, null).toString()).doesNotContain("NEW_BELONG");
        assertThat(db(CatalogType.TARGET, "TGT-old").path("modelType").asText()).isEqualTo("历史模型");
    }

    @Test
    void disabledUploadStillAllowsLightweightInternalReadWriteBeansWithoutResources()
            throws Exception {
        java.nio.file.Path root = temp.resolve("must-not-exist");
        new org.springframework.boot.test.context.runner.ApplicationContextRunner()
                .withUserConfiguration(
                        CatalogImportConfiguration.class, CatalogWriteConfiguration.class)
                .withBean(org.springframework.jdbc.core.JdbcTemplate.class, () -> jdbc)
                .withBean(
                        org.springframework.transaction.PlatformTransactionManager.class,
                        () -> manager)
                .withBean(com.fasterxml.jackson.databind.ObjectMapper.class, () -> json)
                .withPropertyValues(
                        "space.catalog.import.enabled=false",
                        "space.catalog.import.storage-root=" + root)
                .run(
                        context -> {
                            assertThat(context).hasSingleBean(CatalogWriteService.class);
                            assertThat(context).hasSingleBean(CatalogReadService.class);
                            assertThat(context).doesNotHaveBean(CatalogImportService.class);
                            assertThat(context)
                                    .doesNotHaveBean(
                                            com.runisys.orbit.spacevisibility.infrastructure.space
                                                    .catalog.CatalogFileStorage.class);
                            assertThat(context)
                                    .doesNotHaveBean(java.util.concurrent.ThreadPoolExecutor.class);
                        });
        assertThat(java.nio.file.Files.exists(root)).isFalse();
    }
}
