package com.runisys.orbit.spacevisibility.infrastructure.space.catalog;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.runisys.orbit.spacevisibility.application.space.catalog.CatalogImportModels.Actor;
import com.runisys.orbit.spacevisibility.application.space.catalog.CatalogModels.CatalogType;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.assertj.core.api.Assertions.assertThatCode;

/** UTC JDBC 边界回归；实际 MySQL 驱动探针另存 C09，测试不连接用户数据库。 */
class CatalogJdbcUtcTest {
    @Test
    void epochBindingPreservesUtcWallClockAcrossJvmTimeZones() {
        TimeZone previous = TimeZone.getDefault();
        try {
            for (String zone : Arrays.asList("UTC", "Asia/Shanghai")) {
                TimeZone.setDefault(TimeZone.getTimeZone(zone));
                List<Object[]> writes = new ArrayList<>();
                JdbcTemplate jdbc = mock(JdbcTemplate.class, invocation -> {
                    if ("execute".equals(invocation.getMethod().getName())) return false;
                    if ("update".equals(invocation.getMethod().getName())) {
                        Object[] args = invocation.getArguments();
                        writes.add(Arrays.copyOfRange(args, 1, args.length));
                        return 1;
                    }
                    return org.mockito.Answers.RETURNS_DEFAULTS.answer(invocation);
                });
                CatalogWriteRepository repository = new CatalogWriteRepository(jdbc,
                        mock(PlatformTransactionManager.class), new ObjectMapper());
                ObjectNode patch = new ObjectMapper().createObjectNode()
                        .put("epochTime", "2026-07-01T10:00:00.123Z");
                repository.mutate(CatalogType.TARGET, "TGT-clock", null, patch, "batch",
                        "JSON", new Actor("clock", "时区回归"), "验证UTC历元", "CREATE");
                assertThat(writes).hasSize(1);
                Object bound = writes.get(0)[0];
                // 重现已实测的 UTC 连接语义：Timestamp 代表时刻，LocalDateTime 保留 DATETIME 字面字段。
                LocalDateTime stored = bound instanceof Timestamp
                        ? LocalDateTime.ofInstant(((Timestamp) bound).toInstant(), ZoneOffset.UTC)
                        : (LocalDateTime) bound;
                assertThat(stored).as("JVM时区%s不应改变UTC无时区历元", zone)
                        .isEqualTo(LocalDateTime.parse("2026-07-01T10:00:00.123"));
            }
        } finally {
            TimeZone.setDefault(previous);
        }
    }

    @Test
    void mysqlLocalDateTimeRecordsUseExplicitUtcForEpochAndAudit() throws Exception {
        // Connector/J 的 DATETIME getObject 实测为 LocalDateTime，走公开 record 映射，不反射私有转换。
        java.sql.ResultSet rs = mock(java.sql.ResultSet.class);
        when(rs.getObject("EPOCH_TIME_")).thenReturn(LocalDateTime.parse("2026-07-01T10:00:00.123"));
        when(rs.getObject("UPDATE_TIME_")).thenReturn(LocalDateTime.parse("2026-10-27T06:55:13.817"));
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("epochTime", "EPOCH_TIME_");
        fields.put("updateTime", "UPDATE_TIME_");
        CatalogRepository repository = new CatalogRepository(mock(JdbcTemplate.class),
                mock(PlatformTransactionManager.class), new ObjectMapper());
        assertThatCode(() -> repository.record(rs, fields)).doesNotThrowAnyException();
        ObjectNode record = repository.record(rs, fields);
        assertThat(record.path("epochTime").asText()).isEqualTo("2026-07-01T10:00:00.123Z");
        assertThat(record.path("updateTime").asText()).isEqualTo("2026-10-27T06:55:13.817Z");
    }

    @Test
    void defaultMysqlConnectionAlignsSessionWithUtcAuditClock() {
        // serverTimezone 只指定驱动解释；还须同步会话以保证 NOW() 的审计时刻。
        YamlPropertiesFactoryBean yaml = new YamlPropertiesFactoryBean();
        yaml.setResources(new FileSystemResource("src/main/resources/application.yml"));
        assertThat(yaml.getObject().getProperty("spring.datasource.url"))
                .contains("serverTimezone=UTC", "forceConnectionTimeZoneToSession=true");
    }
}
