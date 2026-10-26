package com.runisys.orbit.spacevisibility.application.space.catalog;

import static com.runisys.orbit.spacevisibility.application.space.catalog.CatalogModels.*;
import static com.runisys.orbit.spacevisibility.application.space.catalog.CatalogWriteModels.*;
import static org.assertj.core.api.Assertions.*;

import com.fasterxml.jackson.databind.node.*;
import org.junit.jupiter.api.Test;

/** 反向批次的链、版本和真实约束失败边界，全部使用隔离H2。 */
class CatalogRollbackServiceTest extends CatalogWriteFixture {
    ObjectNode rollback(String id) {
        ObjectNode b = repository.batch(id);
        return service.rollback(
                id,
                new RollbackRequest(
                        b.path("version").longValue(),
                        version(CatalogType.valueOf(b.path("catalogType").asText())),
                        REASON,
                        "确认回滚"),
                actor);
    }

    @Test
    void insertInverseDeleteThenRestoreKeepsIdAndMonotonicVersions() throws Exception {
        String a = station("STA-one", "测试站");
        CommitRequest req = commitRequest(a, "remember");
        ObjectNode first = service.commit(a, req, actor);
        String originalId = db(CatalogType.STATION, "STA-one").path("id").asText();
        String b = rollback(a).path("batchId").asText();
        assertThat(db(CatalogType.STATION, "STA-one").path("deleted").intValue()).isEqualTo(1);
        assertThat(repository.batch(a).path("status").asText()).isEqualTo("ROLLED_BACK");
        String c = rollback(b).path("batchId").asText();
        ObjectNode row = db(CatalogType.STATION, "STA-one");
        assertThat(row.path("deleted").intValue()).isZero();
        assertThat(row.path("id").asText()).isEqualTo(originalId);
        assertThat(row.path("rowVersion").asLong()).isEqualTo(3);
        assertThat(row.path("sourceBatchId").asText()).isEqualTo(c);
        assertThat(repository.batch(c).path("rollbackOf").asText()).isEqualTo(b);
        assertThat(repository.batch(c).path("fileName").isNull()).isTrue();
        assertThat(service.commit(a, req, actor)).isEqualTo(first);
        assertThat(count("ZG_CATALOG_CHANGE_LOG")).isEqualTo(3);
        rollback(c);
        assertThat(db(CatalogType.STATION, "STA-one").path("rowVersion").asLong()).isEqualTo(4);
    }

    @Test
    void mixedInsertUpdateUnchangedRollbackAndInverseRollback() throws Exception {
        commit(station("STA-change", "旧名称"));
        commit(station("STA-same", "保留名称"));
        String batch =
                preview(
                        CatalogType.STATION,
                        "{\"items\":[{\"catalogKey\":\"STA-change\",\"name\":\"新名称\"},{\"catalogKey\":\"STA-same\",\"name\":\"保留名称\"},{\"catalogKey\":\"STA-new\",\"name\":\"新增名称\",\"longitudeDeg\":1,\"latitudeDeg\":2,\"heightM\":3,\"minElevationDeg\":4,\"maxElevationDeg\":90}]}");
        commit(batch);
        String inverse = rollback(batch).path("batchId").asText();
        assertThat(db(CatalogType.STATION, "STA-change").path("name").asText()).isEqualTo("旧名称");
        assertThat(db(CatalogType.STATION, "STA-same").path("rowVersion").asLong()).isEqualTo(1);
        assertThat(db(CatalogType.STATION, "STA-new").path("deleted").intValue()).isEqualTo(1);
        rollback(inverse);
        assertThat(db(CatalogType.STATION, "STA-change").path("name").asText()).isEqualTo("新名称");
        assertThat(db(CatalogType.STATION, "STA-new").path("deleted").intValue()).isZero();
        assertThat(db(CatalogType.STATION, "STA-change").path("rowVersion").asLong()).isEqualTo(4);
    }

    @Test
    void manualDeleteRestoreBothHaveReversibleSystemBatches() throws Exception {
        commit(station("STA-one", "测试站"));
        String del =
                service.delete(
                                CatalogType.STATION,
                                "STA-one",
                                new SingleChangeRequest(1L, REASON, "确认删除"),
                                actor)
                        .path("batchId")
                        .asText();
        String restored = rollback(del).path("batchId").asText();
        assertThat(db(CatalogType.STATION, "STA-one").path("deleted").intValue()).isZero();
        rollback(restored);
        assertThat(db(CatalogType.STATION, "STA-one").path("deleted").intValue()).isEqualTo(1);
        String explicit =
                service.restore(
                                CatalogType.STATION,
                                "STA-one",
                                new SingleChangeRequest(4L, REASON, "确认恢复"),
                                actor)
                        .path("batchId")
                        .asText();
        rollback(explicit);
        assertThat(db(CatalogType.STATION, "STA-one").path("deleted").intValue()).isEqualTo(1);
    }

    @Test
    void rowConflictWinsOverNotLatestAndOtherWriteGivesNotLatest() throws Exception {
        String a = station("STA-one", "测试站");
        commit(a);
        commit(station("STA-other", "其他站"));
        rejects(() -> rollback(a), "BATCH_NOT_LATEST");
        jdbc.update("UPDATE ZG_STATION SET HEIGHT_=75 WHERE CATALOG_KEY_='STA-one'");
        rejects(() -> rollback(a), "ROW_VERSION_CONFLICT");
        assertThat(repository.batch(a).path("status").asText()).isEqualTo("COMMITTED");
    }

    @Test
    void rollbackAuditFailureLeavesOriginalBatchAndCatalogUntouched() throws Exception {
        String a = station("STA-one", "测试站");
        commit(a);
        jdbc.execute(
                "ALTER TABLE ZG_CATALOG_CHANGE_LOG ADD CONSTRAINT no_inverse CHECK (ACTION_<>'DELETE')");
        long batches = count("ZG_CATALOG_IMPORT_BATCH");
        try (ExpectedLogs logs = new ExpectedLogs(CatalogWriteService.class, "回滚保存失败", 1)) {
            rejects(() -> rollback(a), "ROLLBACK_FAILED");
        }
        assertThat(count("ZG_CATALOG_IMPORT_BATCH")).isEqualTo(batches);
        assertThat(count("ZG_CATALOG_CHANGE_LOG")).isEqualTo(1);
        assertThat(version(CatalogType.STATION)).isEqualTo(1);
        assertThat(db(CatalogType.STATION, "STA-one").path("deleted").intValue()).isZero();
        assertThat(repository.batch(a).path("status").asText()).isEqualTo("COMMITTED");
    }

    @Test
    void allUnchangedBatchIsLatestAndRollsBackWithoutFakeAudit() throws Exception {
        commit(station("STA-one", "测试站"));
        String b = station("STA-one", "测试站");
        commit(b);
        String inverse = rollback(b).path("batchId").asText();
        assertThat(count("ZG_CATALOG_CHANGE_LOG")).isEqualTo(1);
        assertThat(writes.rows(inverse)).isEmpty();
        assertThat(version(CatalogType.STATION)).isEqualTo(3);
        rollback(inverse);
        assertThat(count("ZG_CATALOG_CHANGE_LOG")).isEqualTo(1);
    }
}
