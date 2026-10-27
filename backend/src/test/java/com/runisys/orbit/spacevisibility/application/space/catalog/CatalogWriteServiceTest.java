package com.runisys.orbit.spacevisibility.application.space.catalog;

import static com.runisys.orbit.spacevisibility.application.space.catalog.CatalogModels.*;
import static com.runisys.orbit.spacevisibility.application.space.catalog.CatalogWriteModels.*;
import static org.assertj.core.api.Assertions.*;

import com.fasterxml.jackson.databind.node.*;
import com.runisys.orbit.spacevisibility.infrastructure.space.catalog.CatalogFileStorage;
import com.runisys.orbit.spacevisibility.infrastructure.space.catalog.CatalogRepository;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.junit.jupiter.api.Test;

/** C04先验证缺失的写服务及完整业务前像合同，后续使用真实H2事务。 */
class CatalogWriteServiceTest extends CatalogWriteFixture {
    @Test
    void writeServiceMustExistAndPreviewMustContainHistoricalBusinessFields() {
        boolean present;
        try {
            Class.forName(
                    "com.runisys.orbit.spacevisibility.application.space.catalog.CatalogWriteService");
            present = true;
        } catch (ClassNotFoundException e) {
            present = false;
        }
        assertThat(present).as("C04内部原子写服务").isTrue();
        assertThat(CatalogRepository.fields(CatalogType.SATELLITE))
                .containsKeys(
                        "type",
                        "libraryModelId",
                        "objectName",
                        "period",
                        "inclination",
                        "apogee",
                        "perigee",
                        "rcsValue",
                        "sourceBatchId",
                        "payload");
    }

    @Test
    void commitsStationWithRealIdAuditManifestAndIdempotency() throws Exception {
        String id = station("STA-one", "测试站");
        CommitRequest request = commitRequest(id, "opaque Key");
        ObjectNode result = service.commit(id, request, actor);
        assertThat(count("ZG_STATION")).isEqualTo(1);
        ObjectNode row = db(CatalogType.STATION, "STA-one");
        assertThat(row.path("id").asText()).isNotBlank();
        assertThat(row.path("rowVersion").asLong()).isEqualTo(1);
        assertThat(row.path("source").asText()).isEqualTo("JSON");
        assertThat(version(CatalogType.STATION)).isEqualTo(1);
        assertThat(count("ZG_CATALOG_CHANGE_LOG")).isEqualTo(1);
        assertThat(events).hasSize(1);
        assertThat(service.commit(id, request, actor)).isEqualTo(result);
        assertThat(count("ZG_CATALOG_CHANGE_LOG")).isEqualTo(1);
        ByteArrayOutputStream a = new ByteArrayOutputStream(), b = new ByteArrayOutputStream();
        service.writeManifest(id, a);
        service.writeManifest(id, b);
        assertThat(a.toByteArray()).isEqualTo(b.toByteArray()).isNotEmpty();
        assertThat(repository.batch(id).path("snapshotSha256").asText()).hasSize(64);
    }

    @Test
    void sameVersionBusinessTamperWinsOverCatalogConflict() throws Exception {
        String id = station("STA-one", "测试站");
        commit(id);
        String update =
                preview(
                        CatalogType.STATION,
                        "{\"items\":[{\"catalogKey\":\"STA-one\",\"name\":\"新站名\"}]}");
        jdbc.update("UPDATE ZG_STATION SET HEIGHT_=88 WHERE CATALOG_KEY_='STA-one'");
        jdbc.update(
                "UPDATE ZG_CATALOG_STATE SET VERSION_=VERSION_+1 WHERE CATALOG_TYPE_='STATION'");
        rejects(() -> commit(update), "ROW_VERSION_CONFLICT");
        assertThat(db(CatalogType.STATION, "STA-one").path("name").asText()).isEqualTo("测试站");
    }

    @Test
    void unchangedStillChecksVersionAndIncrementsOnlyCatalogAndBatch() throws Exception {
        String a = station("STA-one", "测试站");
        commit(a);
        String b = station("STA-one", "测试站");
        long old = repository.batch(b).path("version").asLong();
        commit(b);
        assertThat(version(CatalogType.STATION)).isEqualTo(2);
        assertThat(db(CatalogType.STATION, "STA-one").path("rowVersion").asLong()).isEqualTo(1);
        assertThat(count("ZG_CATALOG_CHANGE_LOG")).isEqualTo(1);
        assertThat(repository.batch(b).path("version").asLong()).isEqualTo(old + 1);
    }

    @Test
    void auditConstraintFailureRollsBackEntireCommitAndMarksRecoverableFailure() throws Exception {
        String id = station("STA-one", "测试站");
        jdbc.execute(
                "ALTER TABLE ZG_CATALOG_CHANGE_LOG ADD CONSTRAINT reject_audit CHECK (ACTION_ <> 'CREATE')");
        try (ExpectedLogs logs = new ExpectedLogs(CatalogWriteService.class, "目录提交保存失败", 1)) {
            rejects(() -> commit(id), "COMMIT_FAILED");
        }
        assertThat(count("ZG_STATION")).isZero();
        assertThat(count("ZG_CATALOG_CHANGE_LOG")).isZero();
        assertThat(version(CatalogType.STATION)).isZero();
        assertThat(events).isEmpty();
        assertThat(repository.batch(id).path("status").asText()).isEqualTo("COMMIT_FAILED");
        imports.revalidate(id, actor);
        assertThat(repository.batch(id).path("status").asText()).isEqualTo("VALIDATED");
    }

    @Test
    void manualEditDeleteRestorePreserveIdAndThreeState() throws Exception {
        String id = station("STA-one", "测试站");
        commit(id);
        String original = db(CatalogType.STATION, "STA-one").path("id").asText();
        service.edit(
                CatalogType.STATION,
                "STA-one",
                new EditRequest(node("{\"name\":\"新站名\"}"), 1L, REASON, "确认修改", false),
                actor);
        assertThat(db(CatalogType.STATION, "STA-one").path("heightM").intValue()).isEqualTo(50);
        service.delete(
                CatalogType.STATION, "STA-one", new SingleChangeRequest(2L, REASON, "确认删除"), actor);
        rejects(
                () ->
                        service.delete(
                                CatalogType.STATION,
                                "STA-one",
                                new SingleChangeRequest(3L, REASON, "确认删除"),
                                actor),
                "IMPORT_CONFLICT");
        service.restore(
                CatalogType.STATION, "STA-one", new SingleChangeRequest(3L, REASON, "确认恢复"), actor);
        ObjectNode row = db(CatalogType.STATION, "STA-one");
        assertThat(row.path("id").asText()).isEqualTo(original);
        assertThat(row.path("rowVersion").asLong()).isEqualTo(4);
        assertThat(row.path("deleted").intValue()).isZero();
        assertThat(row.path("deletedAt").isNull()).isTrue();
    }

    @Test
    void orbitInsertsHaveSingleUnitConversionExactDecimalAndUtcEpoch() throws Exception {
        for (CatalogType t : Arrays.asList(CatalogType.SATELLITE, CatalogType.TARGET)) {
            String key = t == CatalogType.SATELLITE ? "SAT-unit" : "TGT-unit";
            String id =
                    preview(
                            t,
                            "{\"items\":[{\"catalogKey\":\""
                                    + key
                                    + "\",\"name\":\"单位验证\",\"modelType\":\"KEPLER_6\",\"epochTime\":\"2026-01-02T08:00:00+08:00\",\"semiMajorAxisKm\":7000.123456789,\"eccentricity\":0.000123456789,\"inclinationDeg\":30,\"meanAnomalyDeg\":60,\"raanDeg\":40,\"argPeriapsisDeg\":50"
                                    + (t == CatalogType.TARGET ? ",\"belong\":\"A\"" : "")
                                    + "}]}");
            commit(id);
            ObjectNode row = db(t, key);
            assertThat(row.path("semiMajorAxisM").decimalValue())
                    .isEqualByComparingTo("7000123.456789");
            assertThat(row.path("eccentricity").decimalValue())
                    .isEqualByComparingTo("0.000123456789");
            assertThat(row.path("epochTime").asText()).isEqualTo("2026-01-02T00:00:00Z");
            // 直接读取持久化字面值，避免规范化读写两端的相反时区偏移抵消后误判。
            assertThat(jdbc.queryForObject("SELECT CAST(EPOCH_TIME_ AS VARCHAR) FROM "
                            + CatalogRepository.table(t) + " WHERE CATALOG_KEY_=?", String.class, key))
                    .startsWith("2026-01-02 00:00:00");
            assertThat(row.path("scid").isNull()).isTrue();
            assertThat(row.path("id").asLong()).isPositive();
            ObjectNode managed = new CatalogReadService(writes).item(t, key, false);
            assertThat(managed.has("semiMajorAxisM")).isFalse();
            assertThat(managed.path("semiMajorAxis").decimalValue())
                    .isEqualByComparingTo("7000123.456789");
            String update =
                    preview(t, "{\"items\":[{\"catalogKey\":\"" + key + "\",\"name\":\"更新名称\"}]}");
            commit(update);
            String unchanged =
                    preview(t, "{\"items\":[{\"catalogKey\":\"" + key + "\",\"name\":\"更新名称\"}]}");
            commit(unchanged);
            assertThat(db(t, key).path("rowVersion").asLong()).isEqualTo(2);
            assertThat(version(t)).isEqualTo(3);
        }
    }

    @Test
    void editAndImportPreserveHistoricalColumnsPayloadTextAndExplicitNull() throws Exception {
        jdbc.update(
                "INSERT INTO ZG_XZ_MANAGE(CATALOG_KEY_,NAME_,MODEL_TYPE_,EPOCH_TIME_,A_,E_,I_,M_,RAAN_,ARG_PER_,PAYLOAD_JSON_,TYPE_,LIBRARY_MODEL_ID_,OBJECT_NAME_,PERIOD_,INCLINATION_,APOGEE_,PERIGEE_,RCSVALUE_,SCID_,COMMENT_,CREATED_BY_,CREATE_TIME_) VALUES('SAT-old','旧卫星','KEPLER_6','2026-01-01 00:00:00',7000000,.01,30,40,50,60,?,'历史类型',91,'旧对象',100,30,1000,900,2.5,998,'旧备注','creator','2020-01-01 00:00:00')",
                "{ \"legacy\" : [1,2] }");
        ObjectNode before = db(CatalogType.SATELLITE, "SAT-old");
        String raw = before.path("payloadJson").asText();
        String id =
                preview(
                        CatalogType.SATELLITE,
                        "{\"items\":[{\"catalogKey\":\"SAT-old\",\"name\":\"新卫星\",\"comment\":null}]}");
        commit(id);
        ObjectNode after = db(CatalogType.SATELLITE, "SAT-old");
        for (String f :
                Arrays.asList(
                        "id",
                        "scid",
                        "type",
                        "libraryModelId",
                        "objectName",
                        "period",
                        "inclination",
                        "apogee",
                        "perigee",
                        "rcsValue",
                        "createBy",
                        "createTime",
                        "payloadJson",
                        "semiMajorAxisM")) assertThat(after.get(f)).as(f).isEqualTo(before.get(f));
        assertThat(after.path("payloadJson").asText()).isEqualTo(raw);
        assertThat(after.path("comment").isNull()).isTrue();
        service.edit(
                CatalogType.SATELLITE,
                "SAT-old",
                new EditRequest(node("{\"name\":\"再改名称\"}"), 1L, REASON, "确认修改", false),
                actor);
        assertThat(db(CatalogType.SATELLITE, "SAT-old").path("payloadJson").asText())
                .isEqualTo(raw);
    }

    @Test
    void filesAndRowsIssuesBlockAndReadonlyCannotBypassWarningConsent() throws Exception {
        String id = station("STA-one", "测试站");
        CommitRequest good = commitRequest(id, null);
        jdbc.update(
                "UPDATE ZG_CATALOG_IMPORT_BATCH SET ISSUES_JSON_=? WHERE ID_=?",
                "[{\"level\":\"WARN\",\"code\":\"FILE_WARN\"}]",
                id);
        rejects(
                () ->
                        service.commit(
                                id,
                                new CommitRequest(
                                        "确认导入",
                                        REASON,
                                        false,
                                        good.expectedVersion,
                                        good.baseCatalogVersion,
                                        null),
                                actor),
                "IMPORT_VALIDATION_FAILED");
        assertThat(count("ZG_STATION")).isZero();
        jdbc.update(
                "UPDATE ZG_CATALOG_IMPORT_BATCH SET ISSUES_JSON_=? WHERE ID_=?",
                "[{\"level\":\"ERROR\",\"code\":\"FILE_ERROR\"}]",
                id);
        rejects(() -> service.commit(id, good, actor), "IMPORT_VALIDATION_FAILED");
        jdbc.update("UPDATE ZG_CATALOG_IMPORT_BATCH SET ISSUES_JSON_='[]' WHERE ID_=?", id);
        jdbc.update(
                "UPDATE ZG_CATALOG_IMPORT_ROW SET ERRORS_JSON_=? WHERE BATCH_ID_=?",
                "[{\"level\":\"ERROR\",\"code\":\"ROW_ERROR\"}]",
                id);
        rejects(() -> service.commit(id, good, actor), "IMPORT_VALIDATION_FAILED");
        jdbc.update("UPDATE ZG_CATALOG_IMPORT_ROW SET ERRORS_JSON_='[]' WHERE BATCH_ID_=?", id);
        service.commit(id, good, actor);
        for (String f :
                Arrays.asList(
                        "id",
                        "scid",
                        "payload",
                        "source",
                        "deleted",
                        "rowVersion",
                        "catalogVersion")) {
            ObjectNode patch = json.createObjectNode();
            patch.put(f, "bad");
            rejects(
                    () ->
                            service.edit(
                                    CatalogType.STATION,
                                    "STA-one",
                                    new EditRequest(patch, 1L, REASON, "确认修改", true),
                                    actor),
                    "IMPORT_VALIDATION_FAILED");
        }
    }

    @Test
    void editNoopUnknownFieldAndRequiredNullHaveExplicitOutcomes() throws Exception {
        commit(station("STA-one", "测试站"));
        long batches = count("ZG_CATALOG_IMPORT_BATCH");
        ObjectNode same =
                service.edit(
                        CatalogType.STATION,
                        "STA-one",
                        new EditRequest(node("{\"name\":\"测试站\"}"), 1L, REASON, "确认修改", false),
                        actor);
        assertThat(same.path("unchanged").asBoolean()).isTrue();
        assertThat(count("ZG_CATALOG_IMPORT_BATCH")).isEqualTo(batches);
        assertThat(version(CatalogType.STATION)).isEqualTo(1);
        EditRequest unknown =
                new EditRequest(
                        node("{\"extra\":\"信息\",\"name\":\"新名称\"}"), 1L, REASON, "确认修改", false);
        rejects(
                () -> service.edit(CatalogType.STATION, "STA-one", unknown, actor),
                "IMPORT_VALIDATION_FAILED");
        service.edit(
                CatalogType.STATION,
                "STA-one",
                new EditRequest(unknown.patch, 1L, REASON, "确认修改", true),
                actor);
        EditRequest clear = new EditRequest(node("{\"name\":null}"), 2L, REASON, "确认修改", true);
        rejects(
                () -> service.edit(CatalogType.STATION, "STA-one", clear, actor),
                "IMPORT_VALIDATION_FAILED");
    }

    @Test
    void stalePreviewMissingFullBeforeAndUnchangedTamperRequireRevalidation() throws Exception {
        commit(station("STA-one", "测试站"));
        String id = station("STA-one", "测试站");
        ObjectNode b =
                (ObjectNode)
                        repository
                                .rows(id, 1, 50, null, null)
                                .path("records")
                                .get(0)
                                .path("before");
        b.remove("source");
        jdbc.update(
                "UPDATE ZG_CATALOG_IMPORT_ROW SET BEFORE_JSON_=? WHERE BATCH_ID_=?",
                b.toString(),
                id);
        rejects(() -> commit(id), "ROW_VERSION_CONFLICT");
        imports.revalidate(id, actor);
        jdbc.update("UPDATE ZG_STATION SET HEIGHT_=51 WHERE CATALOG_KEY_='STA-one'");
        rejects(() -> commit(id), "ROW_VERSION_CONFLICT");
    }

    @Test
    void wrongConfirmReasonVersionAndModeRejectWithoutWrites() throws Exception {
        String id = station("STA-one", "测试站");
        CommitRequest good = commitRequest(id, null);
        rejects(
                () ->
                        service.commit(
                                id,
                                new CommitRequest(
                                        "确认修改", REASON, true, good.expectedVersion, 0L, null),
                                actor),
                "INVALID_PARAMETER");
        rejects(
                () ->
                        service.commit(
                                id,
                                new CommitRequest(
                                        "确认导入", "短原因", true, good.expectedVersion, 0L, null),
                                actor),
                "INVALID_PARAMETER");
        rejects(
                () ->
                        service.commit(
                                id, new CommitRequest("确认导入", REASON, true, null, 0L, null), actor),
                "INVALID_PARAMETER");
        jdbc.update("UPDATE ZG_CATALOG_IMPORT_BATCH SET MODE_='UPDATE_ONLY' WHERE ID_=?", id);
        jdbc.update("UPDATE ZG_CATALOG_IMPORT_ROW SET ACTION_='UPDATE' WHERE BATCH_ID_=?", id);
        rejects(() -> commit(id), "IMPORT_VALIDATION_FAILED");
        assertThat(count("ZG_STATION")).isZero();
        assertThat(version(CatalogType.STATION)).isZero();
    }

    @Test
    void manifestRebuildsWithoutUploadAndDetectsPersistedSnapshotTamper() throws Exception {
        String id = station("STA-one", "测试站");
        commit(id);
        java.nio.file.Files.delete(temp.resolve("uploads").resolve(id).resolve("source.bin"));
        class Stream extends ByteArrayOutputStream {
            boolean closed;

            public void close() {
                closed = true;
            }
        }
        Stream out = new Stream();
        service.writeManifest(id, out);
        assertThat(out.closed).isFalse();
        String sha =
                CatalogFileStorage.hex(
                        java.security.MessageDigest.getInstance("SHA-256")
                                .digest(out.toByteArray()));
        assertThat(sha).isEqualTo(repository.batch(id).path("snapshotSha256").asText());
        jdbc.update("UPDATE ZG_CATALOG_IMPORT_ROW SET AFTER_JSON_='{}' WHERE BATCH_ID_=?", id);
        rejects(
                () -> {
                    try {
                        service.writeManifest(id, new ByteArrayOutputStream());
                    } catch (IOException e) {
                        throw new RuntimeException(e);
                    }
                },
                "SNAPSHOT_INTEGRITY_FAILED");
    }

    @Test
    void bulkPreviewAndCommitUsesBoundedJdbcChunks() throws Exception {
        org.springframework.jdbc.core.JdbcTemplate limited =
                new org.springframework.jdbc.core.JdbcTemplate(jdbc.getDataSource()) {
                    @Override
                    public int[] batchUpdate(
                            String sql,
                            org.springframework.jdbc.core.BatchPreparedStatementSetter setter) {
                        assertThat(setter.getBatchSize()).isLessThanOrEqualTo(500);
                        return super.batchUpdate(sql, setter);
                    }
                };
        repository = new CatalogRepository(limited, manager, json);
        imports =
                new CatalogImportService(
                        repository,
                        new com.runisys.orbit.spacevisibility.infrastructure.space.catalog
                                .CatalogFileStorage(temp.resolve("uploads")),
                        new CatalogFileParser(json),
                        new CatalogValidator(json),
                        new CatalogReportWriter(json),
                        Runnable::run,
                        json);
        ObjectNode data = json.createObjectNode();
        ArrayNode rows = data.putArray("items");
        for (int n = 0; n < 501; n++) {
            ObjectNode r = rows.addObject();
            r.put("catalogKey", "STA-bulk-" + n);
            r.put("name", "分段站" + n);
            r.put("longitudeDeg", 1);
            r.put("latitudeDeg", 2);
            r.put("heightM", 3);
            r.put("minElevationDeg", 4);
            r.put("maxElevationDeg", 90);
        }
        String id = preview(CatalogType.STATION, data.toString());
        assertThat(repository.batch(id).path("status").asText()).isEqualTo("VALIDATED");
        commit(id);
        assertThat(count("ZG_STATION")).isEqualTo(501);
        assertThat(count("ZG_CATALOG_CHANGE_LOG")).isEqualTo(501);
    }

    @Test
    void editAndRestoreNeedReasonAndVersionWithoutExtraConfirmationText() throws Exception {
        commit(station("STA-one", "测试站"));
        service.edit(
                CatalogType.STATION,
                "STA-one",
                new EditRequest(node("{\"name\":\"新站名\"}"), 1L, REASON, null, false),
                actor);
        service.delete(
                CatalogType.STATION, "STA-one", new SingleChangeRequest(2L, REASON, "确认删除"), actor);
        service.restore(
                CatalogType.STATION, "STA-one", new SingleChangeRequest(3L, REASON, null), actor);
        assertThat(db(CatalogType.STATION, "STA-one").path("deleted").intValue()).isZero();
    }

    @Test
    void csvXlsxAndTleCommitPersistedNormalizedWithoutOpeningSource() throws Exception {
        String csv =
                "catalogKey,name,longitudeDeg,latitudeDeg,heightM,minElevationDeg,maxElevationDeg\nSTA-csv,CSV站,1,2,3,4,90\n";
        String a =
                imports.upload(
                                new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)),
                                new CatalogImportModels.UploadRequest(
                                        "a.csv",
                                        CatalogType.STATION,
                                        FileFormat.CSV,
                                        ImportMode.UPSERT,
                                        null,
                                        null,
                                        null),
                                actor)
                        .path("batchId")
                        .asText();
        java.nio.file.Files.delete(temp.resolve("uploads").resolve(a).resolve("source.bin"));
        commit(a);
        assertThat(db(CatalogType.STATION, "STA-csv").path("source").asText()).isEqualTo("CSV");
        ByteArrayOutputStream excel = new ByteArrayOutputStream();
        try (org.apache.poi.xssf.usermodel.XSSFWorkbook book =
                new org.apache.poi.xssf.usermodel.XSSFWorkbook()) {
            org.apache.poi.ss.usermodel.Sheet sheet = book.createSheet("目录");
            String[]
                    headers =
                            {
                                "catalogKey",
                                "name",
                                "longitudeDeg",
                                "latitudeDeg",
                                "heightM",
                                "minElevationDeg",
                                "maxElevationDeg"
                            },
                    values = {"STA-excel", "Excel站", "1", "2", "3", "4", "90"};
            org.apache.poi.ss.usermodel.Row h = sheet.createRow(0), r = sheet.createRow(1);
            for (int i = 0; i < headers.length; i++) {
                h.createCell(i).setCellValue(headers[i]);
                r.createCell(i).setCellValue(values[i]);
            }
            book.write(excel);
        }
        String b =
                imports.upload(
                                new ByteArrayInputStream(excel.toByteArray()),
                                new CatalogImportModels.UploadRequest(
                                        "a.xlsx",
                                        CatalogType.STATION,
                                        FileFormat.EXCEL,
                                        ImportMode.UPSERT,
                                        null,
                                        null,
                                        null),
                                actor)
                        .path("batchId")
                        .asText();
        java.nio.file.Files.delete(temp.resolve("uploads").resolve(b).resolve("source.bin"));
        commit(b);
        assertThat(db(CatalogType.STATION, "STA-excel").path("source").asText()).isEqualTo("EXCEL");
        String tle =
                "样本卫星\n1 54699U 22169A   26222.92719756 -.00000049  00000-0  34238-4 0  9991\n2 54699  59.9959  59.5305 0002059 300.6111  59.4721 14.29555684191183\n";
        String c =
                imports.upload(
                                new ByteArrayInputStream(tle.getBytes(StandardCharsets.UTF_8)),
                                new CatalogImportModels.UploadRequest(
                                        "a.tle",
                                        CatalogType.SATELLITE,
                                        FileFormat.TLE,
                                        ImportMode.UPSERT,
                                        null,
                                        null,
                                        null),
                                actor)
                        .path("batchId")
                        .asText();
        java.nio.file.Files.delete(temp.resolve("uploads").resolve(c).resolve("source.bin"));
        commit(c);
        assertThat(db(CatalogType.SATELLITE, "SAT-54699").path("source").asText()).isEqualTo("TLE");
        assertThat(db(CatalogType.SATELLITE, "SAT-54699").path("scid").isNull()).isTrue();
    }

    @Test
    void conflictListIsBoundedAndReadonly() throws Exception {
        ObjectNode data = json.createObjectNode();
        ArrayNode rows = data.putArray("items");
        for (int n = 0; n < 25; n++) {
            ObjectNode r = rows.addObject();
            r.put("catalogKey", "STA-conflict-" + n);
            r.put("name", "冲突站" + n);
            r.put("longitudeDeg", 1);
            r.put("latitudeDeg", 2);
            r.put("heightM", 3);
            r.put("minElevationDeg", 4);
            r.put("maxElevationDeg", 90);
        }
        commit(preview(CatalogType.STATION, data.toString()));
        String id = preview(CatalogType.STATION, data.toString());
        jdbc.update("UPDATE ZG_STATION SET ROW_VERSION_=ROW_VERSION_+1");
        assertThatThrownBy(() -> commit(id))
                .isInstanceOfSatisfying(
                        CatalogException.class,
                        e -> {
                            assertThat(e.getCode()).isEqualTo("ROW_VERSION_CONFLICT");
                            assertThat(e.getConflictKeys()).hasSize(20);
                            assertThatThrownBy(() -> e.getConflictKeys().add("evil"))
                                    .isInstanceOf(UnsupportedOperationException.class);
                        });
        assertThat(version(CatalogType.STATION)).isEqualTo(1);
    }

    @Test
    void rowExistenceAndBatchOrCatalogVersionConflictsDoNotWrite() throws Exception {
        String id = station("STA-one", "测试站");
        CommitRequest good = commitRequest(id, null);
        rejects(
                () ->
                        service.commit(
                                id,
                                new CommitRequest(
                                        "确认导入", REASON, true, good.expectedVersion + 1, 0L, null),
                                actor),
                "CATALOG_VERSION_CONFLICT");
        rejects(
                () ->
                        service.commit(
                                id,
                                new CommitRequest(
                                        "确认导入", REASON, true, good.expectedVersion, 1L, null),
                                actor),
                "CATALOG_VERSION_CONFLICT");
        jdbc.update(
                "INSERT INTO ZG_STATION(ID_,CATALOG_KEY_,NAME_) VALUES('direct','STA-one','绕过版本写入')");
        rejects(() -> commit(id), "ROW_VERSION_CONFLICT");
        assertThat(count("ZG_CATALOG_CHANGE_LOG")).isZero();
        assertThat(version(CatalogType.STATION)).isZero();
    }

    @Test
    void realInvalidPreviewReturnsValidation422EvenWithWarningConsent() throws Exception {
        String id =
                preview(
                        CatalogType.STATION,
                        "{\"items\":[{\"catalogKey\":\"STA-invalid\",\"name\":\"缺必填站\"}]}");
        assertThat(repository.batch(id).path("status").asText()).isEqualTo("VALIDATION_FAILED");
        rejects(() -> commit(id), "IMPORT_VALIDATION_FAILED");
        assertThat(count("ZG_STATION")).isZero();
    }

    @Test
    void unicodeWhitespaceOnlyReasonCannotPassLengthCheck() throws Exception {
        String id = station("STA-one", "测试站");
        CommitRequest good = commitRequest(id, null);
        rejects(
                () ->
                        service.commit(
                                id,
                                new CommitRequest(
                                        "确认导入",
                                        "　　　　　　　\u00a0　　　　　　",
                                        true,
                                        good.expectedVersion,
                                        good.baseCatalogVersion,
                                        null),
                                actor),
                "INVALID_PARAMETER");
        assertThat(count("ZG_STATION")).isZero();
    }
}
