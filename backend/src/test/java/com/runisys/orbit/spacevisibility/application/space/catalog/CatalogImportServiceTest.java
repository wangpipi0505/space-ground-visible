package com.runisys.orbit.spacevisibility.application.space.catalog;

import static com.runisys.orbit.spacevisibility.application.space.catalog.CatalogImportModels.*;
import static com.runisys.orbit.spacevisibility.application.space.catalog.CatalogModels.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.runisys.orbit.spacevisibility.infrastructure.space.catalog.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** C03 所有数据库均为独立内存库，验证上传元数据能够在重启后重建。 */
class CatalogImportServiceTest {
    @TempDir Path temp;
    static final ObjectMapper JSON = new ObjectMapper();
    final Actor actor = new Actor("internal-1", "测试操作员");
    static final String STATION =
            "catalogKey,name,longitudeDeg,latitudeDeg,heightM,minElevationDeg,maxElevationDeg\nSTA-test,测试站,123,32,50,5,90\n";

    static final class ManualExecutor implements Executor {
        final Deque<Runnable> work = new ArrayDeque<>();
        boolean reject;

        public void execute(Runnable r) {
            if (reject) throw new RejectedExecutionException();
            work.add(r);
        }

        void drain() {
            while (!work.isEmpty()) work.remove().run();
        }
    }

    /**
     * M1：只在预期文件/事务失败的同步测试窗口捕获本服务日志并断言WARN。 不改生产级别或根logger；退出时先恢复additivity/移除appender，再断言，避免污染后续用例。
     */
    static final class ExpectedFailureLogs implements AutoCloseable {
        final Logger logger = (Logger) LoggerFactory.getLogger(CatalogImportService.class);
        final ListAppender<ILoggingEvent> capture = new ListAppender<>();
        final boolean additive;
        final String code;

        ExpectedFailureLogs(String code) {
            this.code = code;
            additive = logger.isAdditive();
            capture.start();
            logger.addAppender(capture);
            logger.setAdditive(false);
        }

        public void close() {
            logger.detachAppender(capture);
            logger.setAdditive(additive);
            capture.stop();
            List<String> warnings = new ArrayList<>();
            for (ILoggingEvent event : capture.list)
                if (event.getLevel().isGreaterOrEqual(Level.WARN))
                    warnings.add(event.getFormattedMessage());
            assertThat(warnings).hasSize(1);
            assertThat(warnings.get(0)).contains("code=" + code, "batchId=", "phase=");
        }
    }

    final ManualExecutor executor = new ManualExecutor();
    JdbcTemplate jdbc;
    CatalogRepository repository;
    CatalogImportService service;
    CatalogFileStorage storage;

    void setup() {
        DriverManagerDataSource ds =
                new DriverManagerDataSource(
                        "jdbc:h2:mem:c03_" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1",
                        "sa",
                        "");
        Flyway.configure().dataSource(ds).load().migrate();
        jdbc = new JdbcTemplate(ds);
        repository = new CatalogRepository(jdbc, new DataSourceTransactionManager(ds), JSON);
        storage = new CatalogFileStorage(temp.resolve("catalog"));
        service =
                new CatalogImportService(
                        repository,
                        storage,
                        new CatalogFileParser(JSON),
                        new CatalogValidator(JSON),
                        new CatalogReportWriter(JSON),
                        executor,
                        JSON);
    }

    UploadRequest request(
            String name, CatalogType type, FileFormat format, ImportMode mode, String key) {
        return new UploadRequest(name, type, format, mode, null, "测试来源", key);
    }

    ObjectNode upload(String data, UploadRequest request) throws Exception {
        return service.upload(
                new ByteArrayInputStream(data.getBytes(StandardCharsets.UTF_8)), request, actor);
    }

    String station(String key) throws Exception {
        return upload(
                        STATION,
                        request(
                                "a.csv",
                                CatalogType.STATION,
                                FileFormat.CSV,
                                ImportMode.UPSERT,
                                key))
                .path("batchId")
                .asText();
    }

    ObjectNode first(String id) {
        return (ObjectNode) service.rows(id, 1, 50, null, null).path("records").get(0);
    }

    @Test
    void uploadPersistsAndRebuildsPreviewWithoutWritingBusinessTables() throws Exception {
        setup();
        String id = station("same");
        assertThat(service.batch(id).path("catalogType").asText()).isEqualTo("STATION");
        assertThat(service.batch(id).has("type")).isFalse();
        ObjectNode history =
                (ObjectNode)
                        service.history(null, null, null, null, null, 1, 50).path("records").get(0);
        assertThat(history.path("catalogType").asText()).isEqualTo("STATION");
        assertThat(history.has("type")).isFalse();
        assertThat(service.batch(id).path("status").asText()).isEqualTo("UPLOADED");
        try (InputStream original = storage.open(id)) {
            assertThat(original.read()).isNotEqualTo(-1);
        }
        executor.drain();
        assertThat(service.batch(id).path("status").asText()).isEqualTo("VALIDATED");
        assertThat(service.batch(id).path("totalRows").asInt()).isEqualTo(1);
        assertThat(first(id).path("action").asText()).isEqualTo("INSERT");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ZG_STATION", Integer.class))
                .isEqualTo(0);
        assertThat(jdbc.queryForList("SELECT VERSION_ FROM ZG_CATALOG_STATE", Long.class))
                .containsOnly(0L);
        assertThat(
                        new CatalogRepository(
                                        jdbc,
                                        new DataSourceTransactionManager(jdbc.getDataSource()),
                                        JSON)
                                .batch(id))
                .isEqualTo(service.batch(id));
        assertThat(service.batch(id).toString()).doesNotContain(temp.toString());
    }

    @Test
    void idempotencyIsExactActorScopedAndConflictsOnMetadata() throws Exception {
        setup();
        String id = station("opaque");
        assertThat(station("opaque")).isEqualTo(id);
        assertThat(executor.work).hasSize(1);
        assertThatThrownBy(
                        () ->
                                upload(
                                        STATION + "\n",
                                        request(
                                                "a.csv",
                                                CatalogType.STATION,
                                                FileFormat.CSV,
                                                ImportMode.UPSERT,
                                                "opaque")))
                .isInstanceOf(CatalogException.class)
                .extracting("code")
                .isEqualTo("IMPORT_CONFLICT");
        assertThatThrownBy(
                        () ->
                                upload(
                                        STATION,
                                        request(
                                                "a.csv",
                                                CatalogType.STATION,
                                                FileFormat.CSV,
                                                ImportMode.UPDATE_ONLY,
                                                "opaque")))
                .isInstanceOf(CatalogException.class);
        ObjectNode other =
                service.upload(
                        new ByteArrayInputStream(STATION.getBytes(StandardCharsets.UTF_8)),
                        request(
                                "a.csv",
                                CatalogType.STATION,
                                FileFormat.CSV,
                                ImportMode.UPSERT,
                                "opaque"),
                        new Actor("INTERNAL-1", "另一人"));
        assertThat(other.path("batchId").asText()).isNotEqualTo(id);
        executor.drain();
        assertThat(
                        jdbc.queryForObject(
                                "SELECT COUNT(*) FROM ZG_CATALOG_IMPORT_ROW WHERE BATCH_ID_=?",
                                Integer.class,
                                id))
                .isEqualTo(1);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT IDEMPOTENCY_KEY_ FROM ZG_CATALOG_IMPORT_BATCH WHERE ID_=?",
                                String.class,
                                id))
                .matches("[a-f0-9]{64}");
    }

    @Test
    void busyFailureCanBeRescheduledAndStartupConvergesIncompleteStates() throws Exception {
        setup();
        executor.reject = true;
        assertThatThrownBy(() -> station("retry"))
                .isInstanceOf(CatalogException.class)
                .extracting("httpStatus")
                .isEqualTo(503);
        String id = jdbc.queryForObject("SELECT ID_ FROM ZG_CATALOG_IMPORT_BATCH", String.class);
        assertThat(service.batch(id).path("status").asText()).isEqualTo("VALIDATION_FAILED");
        executor.reject = false;
        assertThat(station("retry")).isEqualTo(id);
        service.revalidate(id, actor);
        assertThat(executor.work).hasSize(1);
        executor.drain();
        assertThat(service.batch(id).path("status").asText()).isEqualTo("VALIDATED");
        long version = service.batch(id).path("version").asLong();
        service.revalidate(id, actor);
        executor.drain();
        assertThat(service.batch(id).path("version").asLong()).isGreaterThan(version);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ZG_CATALOG_IMPORT_ROW", Integer.class))
                .isEqualTo(1);
        jdbc.update("UPDATE ZG_CATALOG_IMPORT_BATCH SET STATUS_='PARSING' WHERE ID_=?", id);
        service.recoverInterrupted();
        assertThat(service.batch(id).path("issues").toString()).contains("INTERRUPTED");
    }

    @Test
    void mergesFinalRecordPreservesBeforeAndRejectsMissingOrClearedRequiredValues()
            throws Exception {
        setup();
        jdbc.update(
                "INSERT INTO ZG_STATION(ID_,CATALOG_KEY_,NAME_,LONGITUDE_,LATITUDE_,HEIGHT_,MIN_ELEVATION_,MAX_ELEVATION_) VALUES('s','STA-old','旧站',123,32,100,5,90)");
        String id =
                upload(
                                "catalogKey,name\nSTA-old,新站\n",
                                request(
                                        "a.csv",
                                        CatalogType.STATION,
                                        FileFormat.CSV,
                                        ImportMode.UPDATE_ONLY,
                                        null))
                        .path("batchId")
                        .asText();
        executor.drain();
        assertThat(first(id).path("status").asText()).isEqualTo("VALID");
        assertThat(first(id).path("before").path("longitudeDeg").asInt()).isEqualTo(123);
        assertThat(first(id).path("changedFields").toString())
                .contains("name")
                .doesNotContain("longitudeDeg");
        assertThat(jdbc.queryForObject("SELECT NAME_ FROM ZG_STATION", String.class))
                .isEqualTo("旧站");
        String bad =
                upload(
                                "{\"schemaVersion\":\"1.0\",\"catalogType\":\"STATION\",\"items\":[{\"catalogKey\":\"STA-old\",\"name\":null},{\"catalogKey\":\"STA-new\",\"name\":\"缺字段\"}]}",
                                request(
                                        "a.json",
                                        CatalogType.STATION,
                                        FileFormat.JSON,
                                        ImportMode.UPSERT,
                                        null))
                        .path("batchId")
                        .asText();
        executor.drain();
        assertThat(service.batch(bad).path("errorRows").asInt()).isEqualTo(2);
        assertThat(first(bad).path("clearedFields").toString()).contains("name");
    }

    @Test
    void modesDuplicatesUnknownFieldsPrecisionAndFinalCrossRangeAreReported() throws Exception {
        setup();
        jdbc.update(
                "INSERT INTO ZG_STATION(ID_,CATALOG_KEY_,NAME_,LONGITUDE_,LATITUDE_,HEIGHT_,MIN_ELEVATION_,MAX_ELEVATION_) VALUES('s','STA-old','旧站',123,32,100,5,30)");
        String id =
                upload(
                                "catalogKey,minElevationDeg,mystery\nSTA-old,40,x\nSTA-new,3,x\nSTA-new,4,x\n",
                                request(
                                        "a.csv",
                                        CatalogType.STATION,
                                        FileFormat.CSV,
                                        ImportMode.UPDATE_ONLY,
                                        null))
                        .path("batchId")
                        .asText();
        executor.drain();
        assertThat(service.batch(id).path("errorRows").asInt()).isEqualTo(3);
        assertThat(service.batch(id).path("warnRows").asInt()).isEqualTo(3);
        assertThat(service.rows(id, 1, 50, null, null).toString())
                .contains("DUPLICATE_KEY", "KEY_NOT_FOUND", "OUT_OF_RANGE", "UNKNOWN_FIELD");
        String precise =
                upload(
                                STATION.replace(",50,", ",50.001,"),
                                request(
                                        "a.csv",
                                        CatalogType.STATION,
                                        FileFormat.CSV,
                                        ImportMode.UPSERT,
                                        null))
                        .path("batchId")
                        .asText();
        executor.drain();
        assertThat(first(precise).path("errors").toString()).contains("NUMBER_PRECISION");
    }

    @Test
    void failurePersistsFileIssuesAndReportIncludesAllRowsAndNeutralizesFormulas()
            throws Exception {
        setup();
        String id =
                upload(
                                "{bad",
                                request(
                                        "a.json",
                                        CatalogType.STATION,
                                        FileFormat.JSON,
                                        ImportMode.UPSERT,
                                        null))
                        .path("batchId")
                        .asText();
        try (ExpectedFailureLogs logs = new ExpectedFailureLogs("INVALID_JSON")) {
            executor.drain();
        }
        assertThat(service.batch(id).path("status").asText()).isEqualTo("VALIDATION_FAILED");
        assertThat(service.batch(id).path("issues").size()).isGreaterThan(0);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        service.writeErrorsCsv(id, output);
        assertThat(output.toString("UTF-8")).contains("INVALID_JSON");
        StringBuilder bad = new StringBuilder("catalogKey,name\n");
        for (int i = 0; i < 25; i++) bad.append("STA-").append(i).append(",=恶意公式\n");
        String many =
                upload(
                                bad.toString(),
                                request(
                                        "a.csv",
                                        CatalogType.STATION,
                                        FileFormat.CSV,
                                        ImportMode.UPSERT,
                                        null))
                        .path("batchId")
                        .asText();
        executor.drain();
        output.reset();
        service.writeErrorsCsv(many, output);
        assertThat(output.toString("UTF-8")).contains("STA-24", "'=恶意公式");
        assertThat(service.rows(many, 99, 10, "ERROR", null).path("total").asInt()).isEqualTo(25);
        assertThat(service.rows(many, 99, 10, "ERROR", null).path("records").size()).isEqualTo(0);
        assertThatThrownBy(
                        () -> service.rows(many, Integer.MAX_VALUE, Integer.MAX_VALUE, null, null))
                .isInstanceOf(CatalogException.class);
        assertThatThrownBy(() -> service.history(null, "bad", null, null, null, 1, 50))
                .isInstanceOf(CatalogException.class);
        for (FileFormat f : new FileFormat[] {FileFormat.CSV, FileFormat.EXCEL}) {
            output.reset();
            service.writeTemplate(CatalogType.STATION, f, output);
            assertThatThrownBy(
                            () ->
                                    new CatalogFileParser(JSON)
                                            .parse(
                                                    new ByteArrayInputStream(output.toByteArray()),
                                                    f == FileFormat.CSV ? "t.csv" : "t.xlsx",
                                                    CatalogType.STATION,
                                                    f,
                                                    ImportMode.UPSERT,
                                                    null))
                    .isInstanceOf(CatalogException.class)
                    .extracting("code")
                    .isEqualTo("EMPTY_FILE");
        }
    }

    @Test
    void storageRejectsBadNameEmptyOversizeIoFailureAndSymbolicRoot() throws Exception {
        setup();
        assertThatThrownBy(
                        () ->
                                upload(
                                        STATION,
                                        request(
                                                "../a.csv",
                                                CatalogType.STATION,
                                                FileFormat.CSV,
                                                ImportMode.UPSERT,
                                                null)))
                .isInstanceOf(CatalogException.class);
        assertThatThrownBy(
                        () ->
                                upload(
                                        "",
                                        request(
                                                "a.csv",
                                                CatalogType.STATION,
                                                FileFormat.CSV,
                                                ImportMode.UPSERT,
                                                null)))
                .isInstanceOf(CatalogException.class);
        InputStream broken =
                new InputStream() {
                    public int read() throws IOException {
                        throw new IOException("secret path");
                    }
                };
        assertThatThrownBy(
                        () ->
                                service.upload(
                                        broken,
                                        request(
                                                "a.csv",
                                                CatalogType.STATION,
                                                FileFormat.CSV,
                                                ImportMode.UPSERT,
                                                null),
                                        actor))
                .isInstanceOf(CatalogException.class)
                .hasMessageNotContaining("secret");
        InputStream huge =
                new InputStream() {
                    long n;

                    public int read() {
                        return n++ <= CatalogFileParser.MAX_BYTES ? 'a' : -1;
                    }

                    public int read(byte[] b, int o, int l) {
                        if (n > CatalogFileParser.MAX_BYTES) return -1;
                        int count = (int) Math.min(l, CatalogFileParser.MAX_BYTES + 1 - n);
                        Arrays.fill(b, o, o + count, (byte) 'a');
                        n += count;
                        return count;
                    }
                };
        assertThatThrownBy(
                        () ->
                                service.upload(
                                        huge,
                                        request(
                                                "a.csv",
                                                CatalogType.STATION,
                                                FileFormat.CSV,
                                                ImportMode.UPSERT,
                                                null),
                                        actor))
                .isInstanceOf(CatalogException.class)
                .extracting("httpStatus")
                .isEqualTo(413);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT COUNT(*) FROM ZG_CATALOG_IMPORT_BATCH", Integer.class))
                .isZero();
        assertThatThrownBy(() -> storage.open("../outside")).isInstanceOf(CatalogException.class);
    }

    static final String L1 =
            "1 54699U 22169A   26222.92719756 -.00000049  00000-0  34238-4 0  9991";
    static final String L2 =
            "2 54699  59.9959  59.5305 0002059 300.6111  59.4721 14.29555684191183";

    String envelope(CatalogType type, ObjectNode... items) {
        ObjectNode root = JSON.createObjectNode();
        root.put("schemaVersion", "1.0").put("catalogType", type.name());
        for (ObjectNode item : items) root.withArray("items").add(item);
        return root.toString();
    }

    ObjectNode orbit(String key) {
        return JSON.createObjectNode()
                .put("catalogKey", key)
                .put("name", "测试轨道")
                .put("modelType", "KEPLER_6")
                .put("epochTime", "2026-01-01T00:00:00Z")
                .put("semiMajorAxisKm", 7000.123)
                .put("eccentricity", 0.001)
                .put("inclinationDeg", 30)
                .put("raanDeg", 40)
                .put("argPeriapsisDeg", 50)
                .put("meanAnomalyDeg", 60);
    }

    @Test
    void jsonAndExcelHaveValidInsertAndExistingUpdatePreviewsAndKmOnlyOnce() throws Exception {
        setup();
        ObjectNode record = orbit("SAT-new");
        String id =
                upload(
                                envelope(CatalogType.SATELLITE, record),
                                request(
                                        "a.json",
                                        CatalogType.SATELLITE,
                                        FileFormat.JSON,
                                        ImportMode.UPSERT,
                                        null))
                        .path("batchId")
                        .asText();
        executor.drain();
        assertThat(service.batch(id).path("status").asText()).isEqualTo("VALIDATED");
        assertThat(first(id).path("normalized").path("semiMajorAxisM").decimalValue())
                .isEqualByComparingTo("7000123");
        jdbc.update(
                "INSERT INTO ZG_XZ_MANAGE(ID_,CATALOG_KEY_,NAME_,MODEL_TYPE_,EPOCH_TIME_,A_,E_,I_,M_,RAAN_,ARG_PER_,COMMENT_,PAYLOAD_JSON_) VALUES(1,'SAT-old','原轨道','KEPLER_6','2026-01-01 00:00:00',7000000,0.001,30,60,40,50,'旧备注',? FORMAT JSON)",
                "{\"camera\":true}");
        ObjectNode patch =
                JSON.createObjectNode()
                        .put("catalogKey", "SAT-old")
                        .put("name", "新名称")
                        .putNull("comment");
        String update =
                upload(
                                envelope(CatalogType.SATELLITE, patch),
                                request(
                                        "a.json",
                                        CatalogType.SATELLITE,
                                        FileFormat.JSON,
                                        ImportMode.UPDATE_ONLY,
                                        null))
                        .path("batchId")
                        .asText();
        executor.drain();
        assertThat(first(update).path("clearedFields").toString()).contains("comment");
        assertThat(first(update).path("before").path("payloadJson").asText())
                .isEqualTo("{\"camera\":true}");
        assertThat(first(update).path("action").asText()).isEqualTo("UPDATE");
        assertThat(first(update).path("before").path("payload").path("camera").asBoolean())
                .isTrue();
        for (boolean existing : new boolean[] {false, true}) {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            try (XSSFWorkbook wb = new XSSFWorkbook()) {
                org.apache.poi.ss.usermodel.Sheet sheet = wb.createSheet();
                org.apache.poi.ss.usermodel.Row h = sheet.createRow(0), r = sheet.createRow(1);
                ObjectNode input = existing ? patch : record;
                int c = 0;
                Iterator<Map.Entry<String, com.fasterxml.jackson.databind.JsonNode>> fields =
                        input.fields();
                while (fields.hasNext()) {
                    Map.Entry<String, com.fasterxml.jackson.databind.JsonNode> e = fields.next();
                    h.createCell(c).setCellValue(e.getKey());
                    if (!e.getValue().isNull()) r.createCell(c).setCellValue(e.getValue().asText());
                    c++;
                }
                wb.write(output);
            }
            String excel =
                    service.upload(
                                    new ByteArrayInputStream(output.toByteArray()),
                                    request(
                                            "a.xlsx",
                                            CatalogType.SATELLITE,
                                            FileFormat.EXCEL,
                                            ImportMode.UPSERT,
                                            null),
                                    actor)
                            .path("batchId")
                            .asText();
            executor.drain();
            assertThat(service.batch(excel).path("status").asText()).isEqualTo("VALIDATED");
            assertThat(first(excel).path("action").asText())
                    .isEqualTo(existing ? "UPDATE" : "INSERT");
        }
    }

    @Test
    void tleNewRequiresBelongButUpdateKeepsOldIdentityMassAndInactiveElements() throws Exception {
        setup();
        String tle = L1 + "\n" + L2;
        String missing =
                upload(
                                tle,
                                request(
                                        "a.tle",
                                        CatalogType.TARGET,
                                        FileFormat.TLE,
                                        ImportMode.UPSERT,
                                        null))
                        .path("batchId")
                        .asText();
        executor.drain();
        assertThat(first(missing).path("errors").toString()).contains("belong", "REQUIRED_FIELD");
        String fresh =
                upload(
                                tle,
                                new UploadRequest(
                                        "a.tle",
                                        CatalogType.TARGET,
                                        FileFormat.TLE,
                                        ImportMode.UPSERT,
                                        "CN",
                                        null,
                                        null))
                        .path("batchId")
                        .asText();
        executor.drain();
        assertThat(service.batch(fresh).path("status").asText()).isEqualTo("VALIDATED");
        assertThat(first(fresh).path("normalized").path("name").asText()).isEqualTo("TGT-54699");
        assertThat(first(fresh).path("errors").toString()).contains("TIME_PRECISION_NORMALIZED");
        assertThat(
                        Instant.parse(first(fresh).path("normalized").path("epochTime").asText())
                                        .getNano()
                                % 1000000)
                .isZero();
        jdbc.update(
                "INSERT INTO ZG_XZ_MANAGE_TARGET(ID_,CATALOG_KEY_,NAME_,MODEL_TYPE_,EPOCH_TIME_,NORAD_CAT_ID_,A_,E_,I_,M_,RAAN_,ARG_PER_,BELONG_,WEIGHT_,SCID_) VALUES(1,'TGT-LEGACY-1','旧名称','KEPLER_6','2026-01-01 00:00:00',54699,7000000,0.001,30,60,40,50,'OLD',123,998)");
        String changed =
                upload(
                                tle,
                                new UploadRequest(
                                        "a.tle",
                                        CatalogType.TARGET,
                                        FileFormat.TLE,
                                        ImportMode.UPDATE_ONLY,
                                        "NEW",
                                        null,
                                        null))
                        .path("batchId")
                        .asText();
        executor.drain();
        assertThat(service.batch(changed).path("status").asText()).isEqualTo("VALIDATED");
        assertThat(first(changed).path("catalogKey").asText()).isEqualTo("TGT-LEGACY-1");
        assertThat(first(changed).path("normalized").has("belong")).isFalse();
        assertThat(first(changed).path("normalized").has("name")).isFalse();
        assertThat(first(changed).path("before").path("weightKg").asInt()).isEqualTo(123);
        assertThat(first(changed).path("before").path("belong").asText()).isEqualTo("OLD");
        assertThat(first(changed).path("before").path("semiMajorAxisM").asInt()).isEqualTo(7000000);
        assertThat(jdbc.queryForObject("SELECT MODEL_TYPE_ FROM ZG_XZ_MANAGE_TARGET", String.class))
                .isEqualTo("KEPLER_6");
        ObjectNode explicit = orbit("TGT-other").put("belong", "CN").put("noradCatId", 54699);
        String conflict =
                upload(
                                envelope(CatalogType.TARGET, explicit),
                                request(
                                        "a.json",
                                        CatalogType.TARGET,
                                        FileFormat.JSON,
                                        ImportMode.UPSERT,
                                        null))
                        .path("batchId")
                        .asText();
        executor.drain();
        assertThat(first(conflict).path("errors").toString()).contains("EXTERNAL_ID_CONFLICT");
        jdbc.update("UPDATE ZG_XZ_MANAGE_TARGET SET DELETED_=1");
        String deleted =
                upload(
                                tle,
                                request(
                                        "a.tle",
                                        CatalogType.TARGET,
                                        FileFormat.TLE,
                                        ImportMode.UPSERT,
                                        null))
                        .path("batchId")
                        .asText();
        executor.drain();
        assertThat(first(deleted).path("errors").toString()).contains("DELETED_KEY");
    }

    @Test
    void noScidNoradConfusionAndUnchangedCannotHidePatchAndFileWarningsPersist() throws Exception {
        setup();
        jdbc.update(
                "INSERT INTO ZG_XZ_MANAGE(ID_,CATALOG_KEY_,NAME_,MODEL_TYPE_,SCID_) VALUES(1,'SAT-LEGACY-1','旧值','KEPLER_6',54699)");
        String id =
                upload(
                                L1 + "\n" + L2,
                                request(
                                        "a.tle",
                                        CatalogType.SATELLITE,
                                        FileFormat.TLE,
                                        ImportMode.UPDATE_ONLY,
                                        null))
                        .path("batchId")
                        .asText();
        executor.drain();
        assertThat(first(id).path("errors").toString()).contains("KEY_NOT_FOUND");
        jdbc.update(
                "INSERT INTO ZG_STATION(ID_,CATALOG_KEY_,NAME_,LONGITUDE_,LATITUDE_,HEIGHT_,MIN_ELEVATION_,MAX_ELEVATION_) VALUES('s','STA-old','旧站',123,32,100,5,90)");
        ObjectNode item =
                JSON.createObjectNode()
                        .put("catalogKey", "STA-old")
                        .put("name", "变化")
                        .put("action", "UNCHANGED");
        ObjectNode root = (ObjectNode) JSON.readTree(envelope(CatalogType.STATION, item));
        root.put("unknownEnvelope", "test");
        String changed =
                upload(
                                root.toString(),
                                request(
                                        "a.json",
                                        CatalogType.STATION,
                                        FileFormat.JSON,
                                        ImportMode.UPSERT,
                                        null))
                        .path("batchId")
                        .asText();
        executor.drain();
        assertThat(first(changed).path("errors").toString()).contains("UNCHANGED_CONFLICT");
        assertThat(service.batch(changed).path("issues").toString()).contains("UNKNOWN_FIELD");
        String duplicate =
                upload(
                                root.toString(),
                                request(
                                        "a.json",
                                        CatalogType.STATION,
                                        FileFormat.JSON,
                                        ImportMode.UPSERT,
                                        null))
                        .path("batchId")
                        .asText();
        executor.drain();
        assertThat(service.batch(duplicate).path("issues").toString())
                .contains("DUPLICATE_FILE", "UNKNOWN_FIELD");
        executor.reject = true;
        assertThatThrownBy(() -> service.revalidate(duplicate, actor))
                .isInstanceOf(CatalogException.class);
        assertThat(service.batch(duplicate).path("issues").toString())
                .contains("DUPLICATE_FILE", "UNKNOWN_FIELD", "IMPORT_BUSY");
    }

    @Test
    void realBoundedExecutorRejectsWithoutCallerRunsAndPreventsConcurrentDuplicateWork()
            throws Exception {
        setup();
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        AtomicReference<String> thread = new AtomicReference<>();
        AtomicInteger calls = new AtomicInteger();
        ThreadPoolExecutor pool =
                new ThreadPoolExecutor(
                        1,
                        1,
                        0,
                        TimeUnit.MILLISECONDS,
                        new ArrayBlockingQueue<Runnable>(1),
                        r -> new Thread(r, "catalog-real-test"),
                        new ThreadPoolExecutor.AbortPolicy());
        CatalogFileParser blocking =
                new CatalogFileParser(JSON) {
                    @Override
                    public ParsedFile parse(
                            InputStream in,
                            String name,
                            CatalogType type,
                            FileFormat format,
                            ImportMode mode,
                            String belong) {
                        calls.incrementAndGet();
                        thread.set(Thread.currentThread().getName());
                        entered.countDown();
                        try {
                            if (!release.await(10, TimeUnit.SECONDS))
                                throw new IllegalStateException("测试锁存器超时");
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            throw new IllegalStateException(e);
                        }
                        return super.parse(in, name, type, format, mode, belong);
                    }
                };
        service =
                new CatalogImportService(
                        repository,
                        storage,
                        blocking,
                        new CatalogValidator(JSON),
                        new CatalogReportWriter(JSON),
                        pool,
                        JSON);
        try {
            String id = station("running");
            assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
            service.revalidate(id, actor);
            assertThat(station("running")).isEqualTo(id);
            station("queued");
            assertThatThrownBy(() -> station("busy"))
                    .isInstanceOf(CatalogException.class)
                    .extracting("httpStatus")
                    .isEqualTo(503);
            assertThat(calls.get()).isEqualTo(1);
            assertThat(thread.get()).isEqualTo("catalog-real-test");
        } finally {
            release.countDown();
            pool.shutdown();
            assertThat(pool.awaitTermination(15, TimeUnit.SECONDS)).isTrue();
        }
        assertThat(calls.get()).isEqualTo(2);
    }

    @Test
    void concurrentSameKeyReturnsSameBatchAndDbFailureCleansFile() throws Exception {
        setup();
        ExecutorService callers = Executors.newFixedThreadPool(2);
        try {
            Callable<String> upload = () -> station("concurrent");
            Future<String> a = callers.submit(upload), b = callers.submit(upload);
            assertThat(a.get(10, TimeUnit.SECONDS)).isEqualTo(b.get(10, TimeUnit.SECONDS));
            assertThat(executor.work).hasSize(1);
        } finally {
            callers.shutdownNow();
        }
        executor.drain();
        jdbc.execute("DROP TABLE ZG_CATALOG_IMPORT_BATCH");
        long before;
        try (java.util.stream.Stream<Path> files = Files.list(temp.resolve("catalog"))) {
            before = files.count();
        }
        assertThatThrownBy(() -> station(null))
                .isInstanceOf(CatalogException.class)
                .extracting("code")
                .isEqualTo("UPLOAD_DB_FAILED");
        try (java.util.stream.Stream<Path> files = Files.list(temp.resolve("catalog"))) {
            assertThat(files.count()).isEqualTo(before);
        }
    }

    @Test
    void disabledFeatureDoesNotCreateStorageOrThreadsAndValidatesPositiveBounds() {
        Path disabled = temp.resolve("must-not-create");
        new ApplicationContextRunner()
                .withUserConfiguration(CatalogImportConfiguration.class)
                .withPropertyValues("space.catalog.import.storage-root=" + disabled)
                .run(
                        context -> {
                            assertThat(context).doesNotHaveBean(CatalogImportService.class);
                            assertThat(context).doesNotHaveBean(CatalogFileStorage.class);
                            assertThat(context).doesNotHaveBean(ThreadPoolExecutor.class);
                            assertThat(Files.exists(disabled)).isFalse();
                        });
        CatalogImportProperties p = new CatalogImportProperties();
        assertThat(p.isEnabled()).isFalse();
        assertThat(p.getWorkerThreads()).isEqualTo(1);
        assertThat(p.getQueueCapacity()).isEqualTo(4);
        assertThatThrownBy(() -> p.setWorkerThreads(0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> p.setQueueCapacity(-1))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsPreexistingSymbolicStorageRoot() throws Exception {
        Path real = Files.createDirectory(temp.resolve("real")), link = temp.resolve("link");
        try {
            Files.createSymbolicLink(link, real);
        } catch (IOException | UnsupportedOperationException | SecurityException e) {
            Assumptions.assumeTrue(false, "当前系统无创建符号链接权限：" + e.getClass().getSimpleName());
        }
        CatalogFileStorage linked = new CatalogFileStorage(link);
        assertThatThrownBy(
                        () ->
                                linked.save(
                                        UUID.randomUUID().toString(),
                                        new ByteArrayInputStream(new byte[] {1})))
                .isInstanceOf(CatalogException.class);
        try (java.util.stream.Stream<Path> files = Files.list(real)) {
            assertThat(files.count()).isZero();
        }
    }

    @Test
    void decimalPreviewRoundTripsWithoutBinaryFloatLoss() throws Exception {
        setup();
        ObjectNode item = orbit("SAT-precision");
        item.put("semiMajorAxisKm", new java.math.BigDecimal("1234567890123.456123456"));
        String id =
                upload(
                                envelope(CatalogType.SATELLITE, item),
                                request(
                                        "a.json",
                                        CatalogType.SATELLITE,
                                        FileFormat.JSON,
                                        ImportMode.UPSERT,
                                        null))
                        .path("batchId")
                        .asText();
        executor.drain();
        assertThat(first(id).path("normalized").path("semiMajorAxisM").decimalValue())
                .isEqualByComparingTo("1234567890123456.123456");
    }

    @Test
    void failedReplacementTransactionRetainsWholeOldPreviewAndPublishesFailure() throws Exception {
        setup();
        jdbc.update(
                "INSERT INTO ZG_STATION(ID_,CATALOG_KEY_,NAME_,LONGITUDE_,LATITUDE_,HEIGHT_,MIN_ELEVATION_,MAX_ELEVATION_) VALUES('s','STA-old','旧站',123,32,100,5,90)");
        String id =
                upload(
                                "catalogKey,name\nSTA-old,新站\n",
                                request(
                                        "a.csv",
                                        CatalogType.STATION,
                                        FileFormat.CSV,
                                        ImportMode.UPDATE_ONLY,
                                        null))
                        .path("batchId")
                        .asText();
        executor.drain();
        ObjectNode old = first(id);
        jdbc.execute("ALTER TABLE ZG_CATALOG_IMPORT_ROW ALTER COLUMN ERRORS_JSON_ VARCHAR(5)");
        jdbc.update("UPDATE ZG_STATION SET MIN_ELEVATION_=95");
        service.revalidate(id, actor);
        try (ExpectedFailureLogs logs = new ExpectedFailureLogs("IMPORT_FAILED")) {
            executor.drain();
        }
        assertThat(service.batch(id).path("status").asText()).isEqualTo("VALIDATION_FAILED");
        assertThat(first(id)).isEqualTo(old);
        assertThat(service.batch(id).path("issues").toString()).contains("IMPORT_FAILED");
        assertThat(service.batch(id).path("totalRows").asInt()).isEqualTo(1);
    }

    @Test
    void finalTleCannotAcceptNewInactiveElementsAndHistoricalBrokenTleFails() throws Exception {
        setup();
        jdbc.update(
                "INSERT INTO ZG_XZ_MANAGE(ID_,CATALOG_KEY_,NAME_,MODEL_TYPE_,EPOCH_TIME_,FIRST_ORBIT_,SECOND_ORBIT_) VALUES(1,'SAT-old','旧轨道','TLE_SGP4','2026-01-01 00:00:00',?,?)",
                L1,
                L2);
        ObjectNode patch =
                JSON.createObjectNode().put("catalogKey", "SAT-old").put("inclinationDeg", 20);
        String id =
                upload(
                                envelope(CatalogType.SATELLITE, patch),
                                request(
                                        "a.json",
                                        CatalogType.SATELLITE,
                                        FileFormat.JSON,
                                        ImportMode.UPDATE_ONLY,
                                        null))
                        .path("batchId")
                        .asText();
        executor.drain();
        assertThat(first(id).path("errors").toString()).contains("MODEL_CONFLICT");
        jdbc.update("UPDATE ZG_XZ_MANAGE SET FIRST_ORBIT_='broken'");
        patch = JSON.createObjectNode().put("catalogKey", "SAT-old").put("name", "新名称");
        String broken =
                upload(
                                envelope(CatalogType.SATELLITE, patch),
                                request(
                                        "a.json",
                                        CatalogType.SATELLITE,
                                        FileFormat.JSON,
                                        ImportMode.UPDATE_ONLY,
                                        null))
                        .path("batchId")
                        .asText();
        executor.drain();
        assertThat(first(broken).path("errors").toString()).contains("INVALID_TLE");
    }

    @Test
    void snapshotsMoreThanFiveHundredKeysAndAmbiguousExternalAliasesFail() throws Exception {
        setup();
        StringBuilder many =
                new StringBuilder(
                        "catalogKey,name,longitudeDeg,latitudeDeg,heightM,minElevationDeg,maxElevationDeg\n");
        for (int i = 0; i < 501; i++)
            many.append("STA-").append(i).append(",站").append(i).append(",123,32,100,5,90\n");
        String id =
                upload(
                                many.toString(),
                                request(
                                        "a.csv",
                                        CatalogType.STATION,
                                        FileFormat.CSV,
                                        ImportMode.UPSERT,
                                        null))
                        .path("batchId")
                        .asText();
        executor.drain();
        assertThat(service.batch(id).path("validRows").asInt()).isEqualTo(501);
        assertThat(service.rows(id, 3, 200, "VALID", "STA-").path("records").size()).isEqualTo(101);
        jdbc.update(
                "INSERT INTO ZG_XZ_MANAGE(ID_,CATALOG_KEY_,NAME_,MODEL_TYPE_,NORAD_CAT_ID_) VALUES(1,'SAT-old-1','一','KEPLER_6',54699),(2,'SAT-old-2','二','KEPLER_6',54699)");
        String duplicate =
                upload(
                                L1 + "\n" + L2,
                                request(
                                        "a.tle",
                                        CatalogType.SATELLITE,
                                        FileFormat.TLE,
                                        ImportMode.UPSERT,
                                        null))
                        .path("batchId")
                        .asText();
        executor.drain();
        assertThat(first(duplicate).path("errors").toString()).contains("EXTERNAL_ID_AMBIGUOUS");
    }

    @Test
    void historyFiltersAndTerminalBatchesAndExplicitActionsAreStrict() throws Exception {
        setup();
        String id = station(null);
        executor.drain();
        assertThat(
                        service.history(
                                        CatalogType.STATION,
                                        "VALIDATED",
                                        Instant.parse("2000-01-01T00:00:00Z"),
                                        Instant.parse("2100-01-01T00:00:00Z"),
                                        actor.id,
                                        null,
                                        null)
                                .path("total")
                                .asInt())
                .isEqualTo(1);
        assertThat(service.history(null, null, null, null, "other", 99, 50).path("total").asInt())
                .isZero();
        for (String status : new String[] {"COMMITTED", "ROLLED_BACK", "SYSTEM"}) {
            jdbc.update("UPDATE ZG_CATALOG_IMPORT_BATCH SET STATUS_=? WHERE ID_=?", status, id);
            assertThatThrownBy(() -> service.revalidate(id, actor))
                    .isInstanceOf(CatalogException.class)
                    .extracting("httpStatus")
                    .isEqualTo(409);
        }
        String bad =
                upload(
                                STATION.replace("catalogKey,name", "action,catalogKey,name")
                                        .replace("STA-test,", "INSERT,STA-test,"),
                                request(
                                        "a.csv",
                                        CatalogType.STATION,
                                        FileFormat.CSV,
                                        ImportMode.UPDATE_ONLY,
                                        null))
                        .path("batchId")
                        .asText();
        executor.drain();
        assertThat(first(bad).path("errors").toString()).contains("MODE_CONFLICT", "KEY_NOT_FOUND");
        assertThatThrownBy(
                        () ->
                                service.history(
                                        null,
                                        null,
                                        Instant.parse("2100-01-01T00:00:00Z"),
                                        Instant.parse("2000-01-01T00:00:00Z"),
                                        null,
                                        1,
                                        50))
                .isInstanceOf(CatalogException.class);
    }

    @Test
    void enabledConfigurationOwnsBoundedExecutorAndClosesIt() throws Exception {
        setup();
        AtomicReference<ThreadPoolExecutor> owned = new AtomicReference<>();
        new ApplicationContextRunner()
                .withUserConfiguration(CatalogImportConfiguration.class)
                .withBean(JdbcTemplate.class, () -> jdbc)
                .withBean(
                        org.springframework.transaction.PlatformTransactionManager.class,
                        () -> new DataSourceTransactionManager(jdbc.getDataSource()))
                .withBean(ObjectMapper.class, () -> JSON)
                .withBean(CatalogFileParser.class, () -> new CatalogFileParser(JSON))
                .withPropertyValues(
                        "space.catalog.import.enabled=true",
                        "space.catalog.import.storage-root=" + temp.resolve("enabled"))
                .run(
                        context -> {
                            assertThat(context).hasSingleBean(CatalogImportService.class);
                            ThreadPoolExecutor pool = context.getBean(ThreadPoolExecutor.class);
                            owned.set(pool);
                            assertThat(pool.getCorePoolSize()).isEqualTo(1);
                            assertThat(pool.getQueue().remainingCapacity()).isEqualTo(4);
                            assertThat(pool.getRejectedExecutionHandler())
                                    .isInstanceOf(ThreadPoolExecutor.AbortPolicy.class);
                            CountDownLatch done = new CountDownLatch(1);
                            pool.execute(done::countDown);
                            assertThat(done.await(10, TimeUnit.SECONDS)).isTrue();
                        });
        assertThat(owned.get().isShutdown()).isTrue();
        assertThat(owned.get().awaitTermination(10, TimeUnit.SECONDS)).isTrue();
    }

    @Test
    void objectIdentityUsesJavaTrimAndPreservesRawBeforeIncludingTabs() throws Exception {
        setup();
        String original = "\t 2001-001A \r\n";
        jdbc.update(
                "INSERT INTO ZG_XZ_MANAGE(ID_,CATALOG_KEY_,NAME_,MODEL_TYPE_,EPOCH_TIME_,NORAD_CAT_ID_,OBJECT_ID_,A_,E_,I_,M_,RAAN_,ARG_PER_) VALUES(1,'SAT-54699','旧名称','KEPLER_6','2026-01-01 00:00:00',54699,?,7000000,0.001,30,60,40,50)",
                original);
        ObjectNode patch = JSON.createObjectNode().put("objectId", "2001-001A").put("name", "新名称");
        String id =
                upload(
                                envelope(CatalogType.SATELLITE, patch),
                                request(
                                        "a.json",
                                        CatalogType.SATELLITE,
                                        FileFormat.JSON,
                                        ImportMode.UPDATE_ONLY,
                                        null))
                        .path("batchId")
                        .asText();
        executor.drain();
        assertThat(service.batch(id).path("status").asText()).isEqualTo("VALIDATED");
        assertThat(first(id).path("catalogKey").asText()).isEqualTo("SAT-54699");
        assertThat(first(id).path("before").path("objectId").asText()).isEqualTo(original);
        assertThat(first(id).path("normalized").path("objectId").asText()).isEqualTo("2001-001A");
        assertThat(first(id).path("changedFields").toString()).contains("objectId");
        assertThat(
                        jdbc.queryForObject(
                                "SELECT OBJECT_ID_ FROM ZG_XZ_MANAGE WHERE ID_=1", String.class))
                .isEqualTo(original);
        String tle =
                upload(
                                L1 + "\n" + L2,
                                request(
                                        "a.tle",
                                        CatalogType.SATELLITE,
                                        FileFormat.TLE,
                                        ImportMode.UPDATE_ONLY,
                                        null))
                        .path("batchId")
                        .asText();
        executor.drain();
        assertThat(first(tle).path("normalized").has("objectId")).isFalse();
        assertThat(first(tle).path("before").path("objectId").asText()).isEqualTo(original);
        jdbc.update(
                "INSERT INTO ZG_XZ_MANAGE(ID_,CATALOG_KEY_,NAME_,MODEL_TYPE_,NORAD_CAT_ID_,OBJECT_ID_) VALUES(2,'SAT-777','另一个','KEPLER_6',777,'2001-001A')");
        String ambiguous =
                upload(
                                envelope(CatalogType.SATELLITE, patch),
                                request(
                                        "a.json",
                                        CatalogType.SATELLITE,
                                        FileFormat.JSON,
                                        ImportMode.UPDATE_ONLY,
                                        null))
                        .path("batchId")
                        .asText();
        executor.drain();
        assertThat(first(ambiguous).path("errors").toString()).contains("EXTERNAL_ID_AMBIGUOUS");
    }

    /** I1：三种结构化文件不能让声明身份和合法双行内部身份互相矛盾。 */
    @Test
    void structuredTleNewRejectsDeclaredNoradMismatchWithoutChangingExplicitKey() throws Exception {
        setup();
        ObjectNode patch =
                JSON.createObjectNode()
                        .put("catalogKey", "SAT-explicit")
                        .put("name", "Probe")
                        .put("noradCatId", 123)
                        .put("firstOrbit", L1)
                        .put("secondOrbit", L2);
        for (FileFormat format :
                new FileFormat[] {FileFormat.JSON, FileFormat.CSV, FileFormat.EXCEL}) {
            String id = structuredTle(patch, format, ImportMode.UPSERT);
            executor.drain();
            assertThat(first(id).path("status").asText()).isEqualTo("ERROR");
            assertThat(first(id).path("errors").toString())
                    .contains("TLE_NORAD_MISMATCH", "noradCatId");
            assertThat(first(id).path("normalized").path("noradCatId").asLong()).isEqualTo(123);
            assertThat(first(id).path("catalogKey").asText()).isEqualTo("SAT-explicit");
            assertThat(first(id).path("before").isNull()).isTrue();
        }
        for (FileFormat format :
                new FileFormat[] {FileFormat.JSON, FileFormat.CSV, FileFormat.EXCEL}) {
            String valid =
                    structuredTle(
                            patch.deepCopy().put("noradCatId", 54699), format, ImportMode.UPSERT);
            executor.drain();
            assertThat(first(valid).path("status").asText()).isNotEqualTo("ERROR");
            assertThat(first(valid).path("normalized").path("noradCatId").asLong())
                    .isEqualTo(54699);
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ZG_XZ_MANAGE", Integer.class))
                .isZero();
    }

    /** I1：最终合并须检查旧NORAD；只改名称也不能掩盖历史轨道身份冲突。 */
    @Test
    void structuredTleUpdateChecksHistoricalNoradWithoutRewritingIdentity() throws Exception {
        setup();
        seedKepler("SAT-existing", 123);
        ObjectNode patch =
                JSON.createObjectNode()
                        .put("catalogKey", "SAT-existing")
                        .put("firstOrbit", L1)
                        .put("secondOrbit", L2);
        String id = structuredTle(patch, FileFormat.JSON, ImportMode.UPDATE_ONLY);
        executor.drain();
        assertThat(first(id).path("errors").toString()).contains("TLE_NORAD_MISMATCH");
        assertThat(first(id).path("catalogKey").asText()).isEqualTo("SAT-existing");
        assertThat(first(id).path("normalized").has("noradCatId")).isFalse();
        assertThat(first(id).path("before").path("noradCatId").asLong()).isEqualTo(123);
        assertThat(jdbc.queryForObject("SELECT NORAD_CAT_ID_ FROM ZG_XZ_MANAGE", Long.class))
                .isEqualTo(123);
        jdbc.update(
                "UPDATE ZG_XZ_MANAGE SET MODEL_TYPE_='TLE_SGP4',FIRST_ORBIT_=?,SECOND_ORBIT_=?",
                L1,
                L2);
        String historical =
                structuredTle(
                        JSON.createObjectNode().put("catalogKey", "SAT-existing").put("name", "新名"),
                        FileFormat.JSON,
                        ImportMode.UPDATE_ONLY);
        executor.drain();
        assertThat(first(historical).path("errors").toString()).contains("TLE_NORAD_MISMATCH");
    }

    /** 错误声明号不能借由实际TLE候选把文件派生键重新指向另一个旧对象。 */
    @Test
    void structuredTleMismatchDoesNotRetargetDerivedKeyToActualOtherRecord() throws Exception {
        setup();
        seedKepler("SAT-real-tle", 54699);
        ObjectNode patch =
                JSON.createObjectNode()
                        .put("name", "Probe")
                        .put("noradCatId", 123)
                        .put("firstOrbit", L1)
                        .put("secondOrbit", L2);
        String id = structuredTle(patch, FileFormat.JSON, ImportMode.UPSERT);
        executor.drain();
        assertThat(first(id).path("catalogKey").asText()).isEqualTo("SAT-123");
        assertThat(first(id).path("errors").toString())
                .contains("TLE_NORAD_MISMATCH", "EXTERNAL_ID_CONFLICT");
        assertThat(first(id).path("normalized").path("noradCatId").asLong()).isEqualTo(123);
        assertThat(first(id).path("before").isNull()).isTrue();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ZG_XZ_MANAGE", Integer.class))
                .isEqualTo(1);
    }

    /** I1：仓储候选必须包含文件双行实际NORAD，不能只按错误声明漏查另一稳定键。 */
    @Test
    void structuredTleActualNoradIsIncludedInSnapshotAndRejectsOtherStableKey() throws Exception {
        setup();
        seedKepler("SAT-explicit", 123);
        seedKepler("SAT-real-tle", 54699);
        ObjectNode patch =
                JSON.createObjectNode()
                        .put("catalogKey", "SAT-explicit")
                        .put("noradCatId", 123)
                        .put("firstOrbit", L1)
                        .put("secondOrbit", L2);
        String input = envelope(CatalogType.SATELLITE, patch);
        ParsedFile parsed =
                new CatalogFileParser(JSON)
                        .parse(
                                new ByteArrayInputStream(input.getBytes(StandardCharsets.UTF_8)),
                                "a.json",
                                CatalogType.SATELLITE,
                                FileFormat.JSON,
                                ImportMode.UPDATE_ONLY,
                                null);
        CatalogRepository.Snapshot snapshot =
                repository.snapshot(CatalogType.SATELLITE, parsed.getRows());
        assertThat(snapshot.records)
                .extracting(n -> n.path("catalogKey").asText())
                .containsExactlyInAnyOrder("SAT-explicit", "SAT-real-tle");
        String id = structuredTle(patch, FileFormat.JSON, ImportMode.UPDATE_ONLY);
        executor.drain();
        assertThat(first(id).path("errors").toString())
                .contains("TLE_NORAD_MISMATCH", "EXTERNAL_ID_CONFLICT");
        assertThat(first(id).path("catalogKey").asText()).isEqualTo("SAT-explicit");
        assertThat(first(id).path("before").path("catalogKey").asText()).isEqualTo("SAT-explicit");
        assertThat(
                        jdbc.queryForList(
                                "SELECT CATALOG_KEY_ FROM ZG_XZ_MANAGE ORDER BY NORAD_CAT_ID_",
                                String.class))
                .containsExactly("SAT-explicit", "SAT-real-tle");
    }

    void seedKepler(String key, long norad) {
        jdbc.update(
                "INSERT INTO ZG_XZ_MANAGE(CATALOG_KEY_,NAME_,MODEL_TYPE_,EPOCH_TIME_,NORAD_CAT_ID_,A_,E_,I_,M_,RAAN_,ARG_PER_) VALUES(?,?,'KEPLER_6','2026-01-01 00:00:00',?,7000000,0.001,30,60,40,50)",
                key,
                key,
                norad);
    }

    /** 真实C02解析三格式，测试夹具不直接构造normalized来绕开文件入口。 */
    String structuredTle(ObjectNode patch, FileFormat format, ImportMode mode) throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        String name;
        if (format == FileFormat.JSON) {
            name = "a.json";
            output.write(envelope(CatalogType.SATELLITE, patch).getBytes(StandardCharsets.UTF_8));
        } else if (format == FileFormat.CSV) {
            name = "a.csv";
            StringJoiner headers = new StringJoiner(","), values = new StringJoiner(",");
            Iterator<Map.Entry<String, com.fasterxml.jackson.databind.JsonNode>> it =
                    patch.fields();
            while (it.hasNext()) {
                Map.Entry<String, com.fasterxml.jackson.databind.JsonNode> e = it.next();
                headers.add(e.getKey());
                values.add("\"" + e.getValue().asText().replace("\"", "\"\"") + "\"");
            }
            output.write((headers + "\n" + values + "\n").getBytes(StandardCharsets.UTF_8));
        } else {
            name = "a.xlsx";
            try (XSSFWorkbook wb = new XSSFWorkbook()) {
                org.apache.poi.ss.usermodel.Sheet sheet = wb.createSheet();
                org.apache.poi.ss.usermodel.Row h = sheet.createRow(0), r = sheet.createRow(1);
                int c = 0;
                Iterator<Map.Entry<String, com.fasterxml.jackson.databind.JsonNode>> it =
                        patch.fields();
                while (it.hasNext()) {
                    Map.Entry<String, com.fasterxml.jackson.databind.JsonNode> e = it.next();
                    h.createCell(c).setCellValue(e.getKey());
                    r.createCell(c++).setCellValue(e.getValue().asText());
                }
                wb.write(output);
            }
        }
        return service.upload(
                        new ByteArrayInputStream(output.toByteArray()),
                        request(name, CatalogType.SATELLITE, format, mode, null),
                        actor)
                .path("batchId")
                .asText();
    }

    /** I2：这是目标MySQL文档支持范围的输入合同，不是在H2上模拟MySQL写表。 */
    @Test
    void providedEpochMustFitMysqlDocumentedRangeAfterUtcHalfUp() throws Exception {
        setup();
        String[] values = {
            "0999-12-31T23:59:59.999Z",
            "1000-01-01T00:00:00Z",
            "9999-12-31T23:59:59.499Z",
            "9999-12-31T23:59:59.4994Z",
            "9999-12-31T23:59:59.4995Z",
            "9999-12-31T23:59:59.9995Z",
            "+10000-01-01T00:00:00Z",
            "+10000-01-01T00:00:00+00:30",
            "1000-01-01T00:00:00+00:30"
        };
        boolean[] invalid = {true, false, false, false, true, true, true, false, true};
        for (int i = 0; i < values.length; i++) {
            ObjectNode item = orbit("SAT-time-" + i).put("epochTime", values[i]);
            String id = structuredTle(item, FileFormat.JSON, ImportMode.UPSERT);
            executor.drain();
            assertThat(first(id).path("status").asText().equals("ERROR"))
                    .as(values[i])
                    .isEqualTo(invalid[i]);
            if (invalid[i])
                assertThat(first(id).path("errors").toString())
                        .as(values[i])
                        .contains("MYSQL_DATETIME_RANGE", "epochTime");
            if (i == 3)
                assertThat(first(id).path("normalized").path("epochTime").asText())
                        .isEqualTo("9999-12-31T23:59:59.499Z");
            if (i == 4)
                assertThat(first(id).path("normalized").path("epochTime").asText())
                        .isEqualTo("9999-12-31T23:59:59.500Z");
            if (i == 5)
                assertThat(first(id).path("normalized").path("epochTime").asText())
                        .isEqualTo("+10000-01-01T00:00:00Z");
        }
    }

    @Test
    void providedLaunchDateUsesMysqlDateRangeAndUnprovidedHistoryIsPreserved() throws Exception {
        setup();
        String[] values = {"0999-12-31", "1000-01-01", "9999-12-31", "+10000-01-01"};
        for (int i = 0; i < values.length; i++) {
            String id =
                    structuredTle(
                            orbit("SAT-launch-" + i).put("launchDate", values[i]),
                            FileFormat.JSON,
                            ImportMode.UPSERT);
            executor.drain();
            if (i == 0 || i == 3)
                assertThat(first(id).path("errors").toString())
                        .contains("MYSQL_DATE_RANGE", "launchDate");
            else assertThat(first(id).path("status").asText()).isNotEqualTo("ERROR");
        }
        seedKepler("SAT-history", 123);
        jdbc.update(
                "UPDATE ZG_XZ_MANAGE SET EPOCH_TIME_='0999-12-31 23:59:59',LAUNCH_='0999-12-31' WHERE CATALOG_KEY_='SAT-history'");
        String before =
                jdbc.queryForObject(
                        "SELECT CAST(EPOCH_TIME_ AS VARCHAR) FROM ZG_XZ_MANAGE WHERE CATALOG_KEY_='SAT-history'",
                        String.class);
        String id =
                structuredTle(
                        JSON.createObjectNode().put("catalogKey", "SAT-history").put("name", "新名称"),
                        FileFormat.JSON,
                        ImportMode.UPDATE_ONLY);
        executor.drain();
        assertThat(first(id).path("status").asText()).isNotEqualTo("ERROR");
        assertThat(first(id).path("normalized").has("epochTime")).isFalse();
        assertThat(first(id).path("normalized").has("launchDate")).isFalse();
        assertThat(
                        jdbc.queryForObject(
                                "SELECT CAST(EPOCH_TIME_ AS VARCHAR) FROM ZG_XZ_MANAGE WHERE CATALOG_KEY_='SAT-history'",
                                String.class))
                .isEqualTo(before);
    }

    @Test
    void metadataTimesAreActualUtcInstants() throws Exception {
        setup();
        String id = station(null);
        assertThat(
                        java.time.Duration.between(
                                        Instant.parse(service.batch(id).path("createdAt").asText()),
                                        Instant.now())
                                .abs()
                                .getSeconds())
                .isLessThan(10);
    }

    @Test
    void persistsUploadIdentityAndIssuesWithoutChangingCatalogVersion() {
        DriverManagerDataSource ds =
                new DriverManagerDataSource(
                        "jdbc:h2:mem:c03_" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1",
                        "sa",
                        "");
        Flyway.configure().dataSource(ds).load().migrate();
        JdbcTemplate jdbc = new JdbcTemplate(ds);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_NAME='ZG_CATALOG_IMPORT_BATCH' AND COLUMN_NAME='IDEMPOTENCY_KEY_'",
                                Integer.class))
                .isEqualTo(1);
        assertThat(jdbc.queryForList("SELECT VERSION_ FROM ZG_CATALOG_STATE", Long.class))
                .containsOnly(0L);
    }
}
