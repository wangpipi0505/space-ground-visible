package com.runisys.orbit.spacevisibility.application.space.catalog;

import static com.runisys.orbit.spacevisibility.application.space.catalog.CatalogModels.*;
import static org.assertj.core.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.*;
import org.junit.jupiter.api.Test;

/** C08深分页优化语义回归：状态过滤、稳定顺序、全字段与审计相同时间的ID倒序。 */
class CatalogPaginationOrderingTest extends CatalogWriteFixture {
    @Test
    void targetDeepPageRetainsFilteringOrderAndFullRows() {
        List<String> active = new ArrayList<>();
        for (int i = 1; i <= 300; i++) {
            String key = String.format("C08-%04d", i);
            int deleted = i % 3 == 0 ? 1 : 0;
            jdbc.update(
                    "INSERT INTO ZG_XZ_MANAGE_TARGET(ID_,CATALOG_KEY_,NAME_,MODEL_TYPE_,DELETED_,COMMENT_) VALUES(?,?,?,'KEPLER_6',?,?)",
                    i,
                    key,
                    "name-" + i,
                    deleted,
                    "完整备注-" + i);
            if (deleted == 0) active.add(key);
        }
        CatalogWriteModels.Query q = new CatalogWriteModels.Query();
        q.pageNumber = 3;
        q.pageSize = 50;
        JsonNode page = writes.items(CatalogType.TARGET, q);
        assertThat(page.get("total").asInt()).isEqualTo(200);
        List<String> keys = new ArrayList<>();
        for (JsonNode row : page.get("records")) {
            keys.add(row.get("catalogKey").asText());
            assertThat(row.get("comment").asText()).startsWith("完整备注-");
            assertThat(row.get("deleted").asBoolean()).isFalse();
        }
        assertThat(keys).containsExactlyElementsOf(active.subList(100, 150));
        q.state = "ALL";
        q.keyword = "C08-01";
        q.pageNumber = 1;
        assertThat(writes.items(CatalogType.TARGET, q).get("total").asInt()).isEqualTo(100);
    }

    @Test
    void auditDeepPageKeepsTieBreakAndBeforeAfterObjects() {
        for (int i = 1; i <= 250; i++)
            jdbc.update(
                    "INSERT INTO ZG_CATALOG_CHANGE_LOG(ID_,CATALOG_TYPE_,CATALOG_KEY_,ACTION_,OPERATOR_ID_,CREATED_AT_,BEFORE_JSON_,AFTER_JSON_) VALUES(?,'TARGET',?,'UPDATE','C08',TIMESTAMP '2026-07-01 10:00:00',?,?)",
                    i,
                    "C08-" + i,
                    "{\"name\":\"before\"}",
                    "{\"name\":\"after\"}");
        CatalogWriteModels.ChangeQuery q = new CatalogWriteModels.ChangeQuery();
        q.type = CatalogType.TARGET;
        q.pageNumber = 3;
        q.pageSize = 50;
        JsonNode page = writes.changes(q);
        assertThat(page.get("total").asInt()).isEqualTo(250);
        assertThat(page.get("records").size()).isEqualTo(50);
        int expected = 150;
        for (JsonNode row : page.get("records")) {
            assertThat(row.get("id").asInt()).isEqualTo(expected--);
            assertThat(row.get("before").get("name").asText()).isEqualTo("before");
            assertThat(row.get("after").get("name").asText()).isEqualTo("after");
        }
    }
}
