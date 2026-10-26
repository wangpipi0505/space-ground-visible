package com.runisys.orbit.spacevisibility.application.space.catalog;

import static com.runisys.orbit.spacevisibility.application.space.catalog.CatalogModels.*;
import static com.runisys.orbit.spacevisibility.application.space.catalog.CatalogWriteModels.*;
import static org.assertj.core.api.Assertions.*;

import com.fasterxml.jackson.databind.node.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** 真实CHECK约束在目录DML之后触发，证明行快照/清单/目录状态/批次状态失败均无部分落库。 */
class CatalogWriteFailureTest extends CatalogWriteFixture {
    @ParameterizedTest
    @ValueSource(
            strings = {
                "ZG_CATALOG_IMPORT_ROW|AFTER_JSON_ IS NULL",
                "ZG_CATALOG_IMPORT_BATCH|SNAPSHOT_SHA256_ IS NULL",
                "ZG_CATALOG_STATE|VERSION_=0",
                "ZG_CATALOG_IMPORT_BATCH|STATUS_<>'COMMITTED'"
            })
    void latePersistenceFailureRollsBackAllBusinessWrites(String definition) throws Exception {
        String id = station("STA-one", "测试站");
        long expected = repository.batch(id).path("version").asLong();
        String[] d = definition.split("\\|");
        jdbc.execute(
                "ALTER TABLE " + d[0] + " ADD CONSTRAINT expected_failure CHECK (" + d[1] + ")");
        try (ExpectedLogs logs = new ExpectedLogs(CatalogWriteService.class, "目录提交保存失败", 1)) {
            rejects(() -> commit(id), "COMMIT_FAILED");
        }
        assertThat(count("ZG_STATION")).isZero();
        assertThat(count("ZG_CATALOG_CHANGE_LOG")).isZero();
        assertThat(version(CatalogType.STATION)).isZero();
        assertThat(repository.batch(id).path("status").asText()).isEqualTo("COMMIT_FAILED");
        assertThat(repository.batch(id).path("version").asLong()).isEqualTo(expected + 1);
        assertThat(writes.rows(id).get(0).path("after").isNull()).isTrue();
        assertThat(events).isEmpty();
    }

    @Test
    void reverseBatchStateFailureIsAtomicAndPublicErrorDoesNotExposeSql() throws Exception {
        String id = station("STA-one", "测试站");
        commit(id);
        ObjectNode b = repository.batch(id);
        jdbc.execute(
                "ALTER TABLE ZG_CATALOG_IMPORT_BATCH ADD CONSTRAINT no_rolledback CHECK (ROLLED_BACK_AT_ IS NULL)");
        try (ExpectedLogs logs = new ExpectedLogs(CatalogWriteService.class, "回滚保存失败", 1)) {
            rejects(
                    () ->
                            service.rollback(
                                    id,
                                    new RollbackRequest(
                                            b.path("version").longValue(), 1L, REASON, "确认回滚"),
                                    actor),
                    "ROLLBACK_FAILED");
        }
        assertThat(count("ZG_CATALOG_IMPORT_BATCH")).isEqualTo(1);
        assertThat(count("ZG_CATALOG_CHANGE_LOG")).isEqualTo(1);
        assertThat(version(CatalogType.STATION)).isEqualTo(1);
        assertThat(db(CatalogType.STATION, "STA-one").path("deleted").intValue()).isZero();
        assertThat(repository.batch(id).path("status").asText()).isEqualTo("COMMITTED");
    }

    @Test
    void manualAuditFailureIsAtomicAndPublicErrorDoesNotExposeSql() throws Exception {
        commit(station("STA-one", "测试站"));
        jdbc.execute(
                "ALTER TABLE ZG_CATALOG_CHANGE_LOG ADD CONSTRAINT no_delete CHECK (ACTION_<>'DELETE')");
        try (ExpectedLogs logs = new ExpectedLogs(CatalogWriteService.class, "目录修改保存失败", 1)) {
            rejects(
                    () ->
                            service.delete(
                                    CatalogType.STATION,
                                    "STA-one",
                                    new SingleChangeRequest(1L, REASON, "确认删除"),
                                    actor),
                    "CATALOG_WRITE_FAILED");
        }
        assertThat(count("ZG_CATALOG_IMPORT_BATCH")).isEqualTo(1);
        assertThat(count("ZG_CATALOG_CHANGE_LOG")).isEqualTo(1);
        assertThat(version(CatalogType.STATION)).isEqualTo(1);
        assertThat(db(CatalogType.STATION, "STA-one").path("deleted").intValue()).isZero();
    }

    @Test
    void commitFailureJoinedToOuterTransactionMarksFailureAfterRealRollback() throws Exception {
        String id = station("STA-one", "测试站");
        jdbc.execute(
                "ALTER TABLE ZG_CATALOG_CHANGE_LOG ADD CONSTRAINT no_create CHECK (ACTION_<>'CREATE')");
        try (ExpectedLogs logs = new ExpectedLogs(CatalogWriteService.class, "目录提交保存失败", 1)) {
            tx.execute(
                    status -> {
                        rejects(() -> commit(id), "COMMIT_FAILED");
                        status.setRollbackOnly();
                        return null;
                    });
        }
        assertThat(count("ZG_STATION")).isZero();
        assertThat(repository.batch(id).path("status").asText()).isEqualTo("COMMIT_FAILED");
    }

    @Test
    void secondAuditFailureUndoesEarlierSuccessfulRowAndAudit() throws Exception {
        ObjectNode data = json.createObjectNode();
        ArrayNode rows = data.putArray("items");
        for (String key : new String[] {"STA-a", "STA-b"}) {
            ObjectNode r = rows.addObject();
            r.put("catalogKey", key);
            r.put("name", key);
            r.put("longitudeDeg", 1);
            r.put("latitudeDeg", 2);
            r.put("heightM", 3);
            r.put("minElevationDeg", 4);
            r.put("maxElevationDeg", 90);
        }
        String id = preview(CatalogType.STATION, data.toString());
        jdbc.execute(
                "ALTER TABLE ZG_CATALOG_CHANGE_LOG ADD CONSTRAINT second_row_failure CHECK (CATALOG_KEY_<>'STA-b')");
        try (ExpectedLogs logs = new ExpectedLogs(CatalogWriteService.class, "目录提交保存失败", 1)) {
            rejects(() -> commit(id), "COMMIT_FAILED");
        }
        assertThat(count("ZG_STATION")).isZero();
        assertThat(count("ZG_CATALOG_CHANGE_LOG")).isZero();
        assertThat(version(CatalogType.STATION)).isZero();
        for (ObjectNode row : writes.rows(id)) assertThat(row.path("after").isNull()).isTrue();
    }
}
