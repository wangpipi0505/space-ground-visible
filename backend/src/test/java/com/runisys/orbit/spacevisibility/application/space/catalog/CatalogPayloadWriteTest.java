package com.runisys.orbit.spacevisibility.application.space.catalog;

import static com.runisys.orbit.spacevisibility.application.space.catalog.CatalogModels.*;
import static com.runisys.orbit.spacevisibility.application.space.catalog.CatalogWriteModels.*;
import static org.assertj.core.api.Assertions.*;

import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

/** C05旧入口须与管理写入共用同一版本、审计和反向链。 */
class CatalogPayloadWriteTest extends CatalogWriteFixture {
    private ObjectNode invokePayload() throws Exception {
        return (ObjectNode)
                CatalogWriteService.class
                        .getMethod(
                                "updateSatellitePayload",
                                Long.class,
                                java.util.function.UnaryOperator.class,
                                CatalogImportModels.Actor.class)
                        .invoke(
                                service,
                                1L,
                                (java.util.function.UnaryOperator<String>)
                                        (old -> "{\"payloadType\":\"GROUND\"}"),
                                actor);
    }

    @Test
    void legacyPayloadParticipatesInAuditAndReverseRollback() throws Exception {
        jdbc.update(
                "INSERT INTO ZG_XZ_MANAGE(ID_,CATALOG_KEY_,NAME_,MODEL_TYPE_,PAYLOAD_JSON_) VALUES(1,'SAT-P','旧星','KEPLER_6','{\"payloadType\":\"SPACE\"}')");
        String oldPayload = db(CatalogType.SATELLITE, "SAT-P").path("payloadJson").asText();
        ObjectNode result = invokePayload();
        ObjectNode after = db(CatalogType.SATELLITE, "SAT-P");
        assertThat(after.path("rowVersion").asLong()).isEqualTo(1);
        assertThat(after.path("source").asText()).isEqualTo("MANUAL");
        assertThat(version(CatalogType.SATELLITE)).isEqualTo(1);
        assertThat(count("ZG_CATALOG_CHANGE_LOG")).isEqualTo(1);
        assertThat(events).hasSize(1);
        String batch = result.path("batchId").asText();
        service.rollback(batch, new RollbackRequest(1L, 1L, REASON, "确认回滚"), actor);
        assertThat(db(CatalogType.SATELLITE, "SAT-P").path("payloadJson").asText())
                .isEqualTo(oldPayload);
        assertThat(events).hasSize(2);
    }

    private void seed() {
        jdbc.update(
                "INSERT INTO ZG_XZ_MANAGE(ID_,CATALOG_KEY_,NAME_,MODEL_TYPE_) VALUES(1,'SAT-P','旧星','KEPLER_6')");
    }

    @Test
    void rawPayloadChangeCanReverseTwice() {
        seed();
        ObjectNode first = service.updateSatellitePayload(1L, old -> "{\"x\":1}", actor);
        String old = db(CatalogType.SATELLITE, "SAT-P").path("payloadJson").asText();
        ObjectNode second = service.updateSatellitePayload(1L, value -> "{ \"x\" : 1 }", actor);
        String newer = db(CatalogType.SATELLITE, "SAT-P").path("payloadJson").asText();
        // H2的JSON对象存储会规范化空格；这一旧用例实际未制造原文本差异，不能代替下面的双层JSON探针。
        assertThat(newer).isEqualTo(old);
        ObjectNode reversed =
                service.rollback(
                        second.path("batchId").asText(),
                        new RollbackRequest(1L, 2L, REASON, "确认回滚"),
                        actor);
        assertThat(db(CatalogType.SATELLITE, "SAT-P").path("payloadJson").asText()).isEqualTo(old);
        service.rollback(
                reversed.path("batchId").asText(),
                new RollbackRequest(1L, 3L, REASON, "确认回滚"),
                actor);
        assertThat(db(CatalogType.SATELLITE, "SAT-P").path("payloadJson").asText())
                .isEqualTo(newer);
    }

    /** 内部公开载荷服务及历史记录允许双层JSON；外层字符串使H2保留内部空格，HTTP强类型入口不接受任意根字符串。 */
    @Test
    void internallyEncodedJsonPayloadRestoresDistinctRawTextAcrossBothRollbacks() throws Exception {
        seed();
        String firstText = json.writeValueAsString("{\"x\":1}");
        String secondText = json.writeValueAsString("{ \"x\" : 1 }");
        service.updateSatellitePayload(1L, old -> firstText, actor);
        ObjectNode before = db(CatalogType.SATELLITE, "SAT-P");
        ObjectNode second = service.updateSatellitePayload(1L, old -> secondText, actor);
        ObjectNode after = db(CatalogType.SATELLITE, "SAT-P");
        String old = before.path("payloadJson").asText(),
                newer = after.path("payloadJson").asText();
        assertThat(old).isEqualTo(firstText);
        assertThat(newer).isEqualTo(secondText).isNotEqualTo(old);
        assertThat(after.path("payload"))
                .isEqualTo(before.path("payload"))
                .isEqualTo(json.readTree("{\"x\":1}"));
        assertThat(
                        new String(
                                jdbc.queryForObject(
                                        "SELECT PAYLOAD_JSON_ FROM ZG_XZ_MANAGE WHERE ID_=1",
                                        byte[].class),
                                java.nio.charset.StandardCharsets.UTF_8))
                .isEqualTo(newer);
        System.out.println(
                "C08 raw payload probe: before="
                        + old
                        + "; after="
                        + newer
                        + "; distinctRaw=true; equalSemanticPayload=true; entry=internal-service-not-arbitrary-HTTP");
        ObjectNode reversed =
                service.rollback(
                        second.path("batchId").asText(),
                        new RollbackRequest(1L, 2L, REASON, "确认回滚"),
                        actor);
        assertThat(db(CatalogType.SATELLITE, "SAT-P").path("payloadJson").asText()).isEqualTo(old);
        ObjectNode reversedAgain =
                service.rollback(
                        reversed.path("batchId").asText(),
                        new RollbackRequest(1L, 3L, REASON, "确认回滚"),
                        actor);
        assertThat(db(CatalogType.SATELLITE, "SAT-P").path("payloadJson").asText())
                .isEqualTo(newer);
        assertThat(version(CatalogType.SATELLITE)).isEqualTo(4);
        assertThat(events).hasSize(4);
        // 审计摘要必须标记真实改变的载荷原文；两次反向各有且仅有payload，不能以相同语义树吞掉字段。
        String firstAudit =
                jdbc.queryForObject(
                        "SELECT CHANGED_FIELDS_ FROM ZG_CATALOG_CHANGE_LOG WHERE BATCH_ID_=?",
                        String.class,
                        reversed.path("batchId").asText());
        String secondAudit =
                jdbc.queryForObject(
                        "SELECT CHANGED_FIELDS_ FROM ZG_CATALOG_CHANGE_LOG WHERE BATCH_ID_=?",
                        String.class,
                        reversedAgain.path("batchId").asText());
        com.fasterxml.jackson.databind.JsonNode expected = json.readTree("[\"payload\"]");
        com.fasterxml.jackson.databind.JsonNode firstChanged = json.readTree(firstAudit),
                secondChanged = json.readTree(secondAudit);
        org.assertj.core.api.SoftAssertions.assertSoftly(
                softly -> {
                    softly.assertThat(firstChanged).as("首次逆批次真实DB审计摘要").isEqualTo(expected);
                    softly.assertThat(secondChanged).as("再次逆批次真实DB审计摘要").isEqualTo(expected);
                });
    }

    @Test
    void noChangeDoesNotWriteAndDeletedCannotWrite() {
        seed();
        service.updateSatellitePayload(1L, old -> "{\"x\":1}", actor);
        String old = db(CatalogType.SATELLITE, "SAT-P").path("payloadJson").asText();
        assertThat(
                        service.updateSatellitePayload(1L, value -> old, actor)
                                .path("unchanged")
                                .asBoolean())
                .isTrue();
        assertThat(version(CatalogType.SATELLITE)).isEqualTo(1);
        assertThat(events).hasSize(1);
        service.delete(
                CatalogType.SATELLITE, "SAT-P", new SingleChangeRequest(1L, REASON, "确认删除"), actor);
        rejects(
                () -> service.updateSatellitePayload(1L, value -> "{}", actor),
                "CATALOG_NOT_FOUND");
    }

    @Test
    void auditFailureRollsBackPayloadBatchAndVersions() {
        seed();
        jdbc.execute(
                "ALTER TABLE ZG_CATALOG_CHANGE_LOG ADD CONSTRAINT C05_NO_UPDATE CHECK(ACTION_<>'UPDATE')");
        try (ExpectedLogs logs = new ExpectedLogs(CatalogWriteService.class, "载荷修改保存失败", 1)) {
            rejects(
                    () -> service.updateSatellitePayload(1L, value -> "{}", actor),
                    "CATALOG_WRITE_FAILED");
        }
        assertThat(db(CatalogType.SATELLITE, "SAT-P").path("payloadJson").isNull()).isTrue();
        assertThat(version(CatalogType.SATELLITE)).isZero();
        assertThat(count("ZG_CATALOG_IMPORT_BATCH")).isZero();
        assertThat(events).isEmpty();
    }

    @Test
    void concurrentProfileMergesSeePreviousCommittedProfile() throws Exception {
        seed();
        com.runisys.orbit.spacevisibility.application.space.PayloadConstraintFactory factory =
                new com.runisys.orbit.spacevisibility.application.space.PayloadConstraintFactory(
                        json);
        com.runisys.orbit.spacevisibility.application.space.PayloadConstraintFactory
                        .PayloadDefinition
                space =
                        json.treeToValue(
                                node(
                                        "{\"payloadType\":\"SPACE\",\"distance\":[1000,4000000],\"distanceUnit\":\"M\",\"angleRate\":1}"),
                                com.runisys.orbit.spacevisibility.application.space
                                        .PayloadConstraintFactory.PayloadDefinition.class);
        com.runisys.orbit.spacevisibility.application.space.PayloadConstraintFactory
                        .PayloadDefinition
                ground =
                        json.treeToValue(
                                node(
                                        "{\"payloadType\":\"GROUND\",\"distance\":[2000,5000000],\"distanceUnit\":\"M\",\"angleRate\":2}"),
                                com.runisys.orbit.spacevisibility.application.space
                                        .PayloadConstraintFactory.PayloadDefinition.class);
        java.util.concurrent.CountDownLatch locked = new java.util.concurrent.CountDownLatch(1),
                release = new java.util.concurrent.CountDownLatch(1),
                entered = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.ExecutorService pool =
                java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            java.util.concurrent.Future<?> a =
                    pool.submit(
                            () ->
                                    service.updateSatellitePayload(
                                            1L,
                                            old -> {
                                                locked.countDown();
                                                CatalogWriteConcurrencyTest.await(release);
                                                return factory.replaceActiveProfile(old, space);
                                            },
                                            actor));
            CatalogWriteConcurrencyTest.await(locked);
            java.util.concurrent.Future<?> b =
                    pool.submit(
                            () -> {
                                entered.countDown();
                                return service.updateSatellitePayload(
                                        1L,
                                        old -> {
                                            return factory.replaceActiveProfile(old, ground);
                                        },
                                        actor);
                            });
            CatalogWriteConcurrencyTest.await(entered);
            release.countDown();
            a.get(15, java.util.concurrent.TimeUnit.SECONDS);
            b.get(15, java.util.concurrent.TimeUnit.SECONDS);
            assertThat(
                            db(CatalogType.SATELLITE, "SAT-P")
                                    .path("payload")
                                    .path("payloadProfiles")
                                    .path("SPACE")
                                    .path("distance")
                                    .get(0)
                                    .asInt())
                    .isEqualTo(1000);
            assertThat(
                            db(CatalogType.SATELLITE, "SAT-P")
                                    .path("payload")
                                    .path("payloadProfiles")
                                    .path("GROUND")
                                    .path("distance")
                                    .get(0)
                                    .asInt())
                    .isEqualTo(2000);
            assertThat(version(CatalogType.SATELLITE)).isEqualTo(2);
            assertThat(events).hasSize(2);
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    void oldPreviewAndOldRollbackRejectPayloadChangeByRowVersion() throws Exception {
        seed();
        jdbc.update(
                "UPDATE ZG_XZ_MANAGE SET EPOCH_TIME_='2026-01-01 00:00:00',A_=7000000,E_=0.01,I_=30,M_=40,RAAN_=50,ARG_PER_=60");
        String preview =
                preview(
                        CatalogType.SATELLITE,
                        "{\"items\":[{\"catalogKey\":\"SAT-P\",\"name\":\"预览修改星名\"}]}");
        CommitRequest old = commitRequest(preview, null);
        ObjectNode payload = service.updateSatellitePayload(1L, v -> "{\"x\":1}", actor);
        rejects(() -> service.commit(preview, old, actor), "ROW_VERSION_CONFLICT");
        service.updateSatellitePayload(1L, v -> "{\"x\":2}", actor);
        rejects(
                () ->
                        service.rollback(
                                payload.path("batchId").asText(),
                                new RollbackRequest(1L, 1L, REASON, "确认回滚"),
                                actor),
                "ROW_VERSION_CONFLICT");
        assertThat(db(CatalogType.SATELLITE, "SAT-P").path("name").asText()).isEqualTo("旧星");
    }

    @Test
    void catalogVersionSaveFailureRollsBackEveryPayloadArtifact() {
        seed();
        jdbc.execute(
                "ALTER TABLE ZG_CATALOG_STATE ADD CONSTRAINT C05_NO_VERSION CHECK(VERSION_=0)");
        try (ExpectedLogs logs = new ExpectedLogs(CatalogWriteService.class, "载荷修改保存失败", 1)) {
            rejects(
                    () -> service.updateSatellitePayload(1L, v -> "{}", actor),
                    "CATALOG_WRITE_FAILED");
        }
        assertThat(db(CatalogType.SATELLITE, "SAT-P").path("rowVersion").asLong()).isZero();
        assertThat(count("ZG_CATALOG_IMPORT_ROW")).isZero();
        assertThat(count("ZG_CATALOG_CHANGE_LOG")).isZero();
        assertThat(events).isEmpty();
    }

    @Test
    void payloadHoldingSameStateLockMakesConcurrentDeleteFailItsOldRowVersion() throws Exception {
        seed();
        java.util.concurrent.CountDownLatch held = new java.util.concurrent.CountDownLatch(1),
                release = new java.util.concurrent.CountDownLatch(1),
                deleteEntered = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.ExecutorService pool =
                java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            java.util.concurrent.Future<?> payload =
                    pool.submit(
                            () ->
                                    service.updateSatellitePayload(
                                            1L,
                                            old -> {
                                                held.countDown();
                                                CatalogWriteConcurrencyTest.await(release);
                                                return "{}";
                                            },
                                            actor));
            CatalogWriteConcurrencyTest.await(held);
            java.util.concurrent.Future<String> deleted =
                    pool.submit(
                            () -> {
                                deleteEntered.countDown();
                                try {
                                    service.delete(
                                            CatalogType.SATELLITE,
                                            "SAT-P",
                                            new SingleChangeRequest(0L, REASON, "确认删除"),
                                            actor);
                                    return "unexpected";
                                } catch (CatalogException e) {
                                    return e.getCode();
                                }
                            });
            CatalogWriteConcurrencyTest.await(deleteEntered);
            release.countDown();
            payload.get(15, java.util.concurrent.TimeUnit.SECONDS);
            assertThat(deleted.get(15, java.util.concurrent.TimeUnit.SECONDS))
                    .isEqualTo("ROW_VERSION_CONFLICT");
            assertThat(db(CatalogType.SATELLITE, "SAT-P").path("deleted").asInt()).isZero();
            assertThat(events).hasSize(1);
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }
}
