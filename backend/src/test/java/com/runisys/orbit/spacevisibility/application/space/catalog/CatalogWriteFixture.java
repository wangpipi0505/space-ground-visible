package com.runisys.orbit.spacevisibility.application.space.catalog;

import static com.runisys.orbit.spacevisibility.application.space.catalog.CatalogImportModels.*;
import static com.runisys.orbit.spacevisibility.application.space.catalog.CatalogModels.*;
import static com.runisys.orbit.spacevisibility.application.space.catalog.CatalogWriteModels.*;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.runisys.orbit.spacevisibility.infrastructure.space.catalog.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.support.TransactionTemplate;

/** 每例独立真实Flyway/H2及事务，上传只用JUnit临时根与同步可控执行器。 */
abstract class CatalogWriteFixture {
    @TempDir Path temp;
    final ObjectMapper json =
            new ObjectMapper().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
    final Actor actor = new Actor("internal-1", "可信操作员");
    static final String REASON = "为目录管理回归验证执行本次修改";
    DataSourceTransactionManager manager;
    JdbcTemplate jdbc;
    CatalogRepository repository;
    CatalogWriteRepository writes;
    CatalogImportService imports;
    CatalogWriteService service;
    TransactionTemplate tx;
    List<Object> events;

    @BeforeEach
    void setup() {
        DriverManagerDataSource ds =
                new DriverManagerDataSource(
                        "jdbc:h2:mem:c04_"
                                + UUID.randomUUID()
                                + ";MODE=MySQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000",
                        "sa",
                        "");
        Flyway.configure().dataSource(ds).load().migrate();
        jdbc = new JdbcTemplate(ds);
        manager = new DataSourceTransactionManager(ds);
        tx = new TransactionTemplate(manager);
        repository = new CatalogRepository(jdbc, manager, json);
        writes = new CatalogWriteRepository(jdbc, manager, json);
        imports =
                new CatalogImportService(
                        repository,
                        new CatalogFileStorage(temp.resolve("uploads")),
                        new CatalogFileParser(json),
                        new CatalogValidator(json),
                        new CatalogReportWriter(json),
                        Runnable::run,
                        json);
        events = java.util.Collections.synchronizedList(new ArrayList<>());
        service = new CatalogWriteService(writes, json, events::add);
    }

    ObjectNode node(String text) throws Exception {
        return (ObjectNode) json.readTree(text);
    }

    String preview(CatalogType type, String data) throws Exception {
        ObjectNode envelope = node(data);
        envelope.put("schemaVersion", "1.0");
        envelope.put("catalogType", type.name());
        ObjectNode b =
                imports.upload(
                        new ByteArrayInputStream(json.writeValueAsBytes(envelope)),
                        new UploadRequest(
                                "a.json",
                                type,
                                FileFormat.JSON,
                                ImportMode.UPSERT,
                                null,
                                null,
                                null),
                        actor);
        return b.path("batchId").asText();
    }

    String station(String key, String name) throws Exception {
        return preview(
                CatalogType.STATION,
                "{\"items\":[{\"catalogKey\":\""
                        + key
                        + "\",\"name\":\""
                        + name
                        + "\",\"longitudeDeg\":123.123456,\"latitudeDeg\":32,\"heightM\":50,\"minElevationDeg\":5,\"maxElevationDeg\":90}]}");
    }

    CommitRequest commitRequest(String id, String key) {
        ObjectNode b = repository.batch(id);
        return new CommitRequest(
                "确认导入",
                REASON,
                true,
                b.path("version").longValue(),
                b.path("baseCatalogVersion").longValue(),
                key);
    }

    ObjectNode commit(String id) {
        return service.commit(id, commitRequest(id, null), actor);
    }

    ObjectNode db(CatalogType t, String key) {
        return jdbc.queryForObject(
                "SELECT * FROM " + CatalogRepository.table(t) + " WHERE CATALOG_KEY_=?",
                (rs, n) -> repository.record(rs, CatalogRepository.fields(t)),
                key);
    }

    long count(String table) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Long.class);
    }

    long version(CatalogType t) {
        return jdbc.queryForObject(
                "SELECT VERSION_ FROM ZG_CATALOG_STATE WHERE CATALOG_TYPE_=?",
                Long.class,
                t.name());
    }

    void rejects(Runnable call, String code) {
        org.assertj.core.api.Assertions.assertThatThrownBy(call::run)
                .isInstanceOfSatisfying(
                        CatalogException.class,
                        e -> {
                            org.assertj.core.api.Assertions.assertThat(e.getCode()).isEqualTo(code);
                        });
    }

    /** 仅捕获明确故障注入产生的服务WARN/ERROR，退出先恢复logger再断言，不吞掉未知组件异常。 */
    static final class ExpectedLogs implements AutoCloseable {
        final ch.qos.logback.classic.Logger logger;
        final boolean additive;
        final ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent>
                capture = new ch.qos.logback.core.read.ListAppender<>();
        final String text;
        final int count;

        ExpectedLogs(Class<?> type, String text, int count) {
            logger = (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(type);
            this.text = text;
            this.count = count;
            additive = logger.isAdditive();
            capture.start();
            logger.addAppender(capture);
            logger.setAdditive(false);
        }

        public void close() {
            logger.detachAppender(capture);
            logger.setAdditive(additive);
            capture.stop();
            List<String> messages = new ArrayList<>();
            for (ch.qos.logback.classic.spi.ILoggingEvent e : capture.list)
                if (e.getLevel().isGreaterOrEqual(ch.qos.logback.classic.Level.WARN))
                    messages.add(e.getFormattedMessage());
            org.assertj.core.api.Assertions.assertThat(messages).hasSize(count);
            messages.forEach(m -> org.assertj.core.api.Assertions.assertThat(m).contains(text));
        }
    }
}
