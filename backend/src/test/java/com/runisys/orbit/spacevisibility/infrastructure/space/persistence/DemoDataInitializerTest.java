package com.runisys.orbit.spacevisibility.infrastructure.space.persistence;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.runisys.orbit.spacevisibility.application.space.PayloadConstraintFactory;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ConnectionCallback;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.util.ArrayList;
import java.util.List;
import static org.mockito.Mockito.*;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import static org.assertj.core.api.Assertions.assertThat;

/** 演示初始化回归：验证 H2 JSON 类型、重复启动保护与正式环境隔离。 */
class DemoDataInitializerTest {
    @Test
    void mysqlUsesSupportedJsonBindingForMissingDemoRows() throws Exception {
        // 不连接用户数据库：仅替代 JDBC 边界，以 MySQL 元数据执行真实初始化器分支。
        // 捕获全部实际写入，断言 JSON 参数仍是对象且不泄漏 H2 专用语法，不锁死整段 SQL 文本。
        Connection connection = mock(Connection.class);
        DatabaseMetaData metadata = mock(DatabaseMetaData.class);
        when(connection.getMetaData()).thenReturn(metadata);
        when(metadata.getDatabaseProductName()).thenReturn("MySQL");
        List<String> statements = new ArrayList<>();
        List<Object[]> parameters = new ArrayList<>();
        JdbcTemplate jdbc = mock(JdbcTemplate.class, invocation -> {
            if ("execute".equals(invocation.getMethod().getName())) {
                return ((ConnectionCallback<?>) invocation.getArgument(0)).doInConnection(connection);
            }
            if ("queryForObject".equals(invocation.getMethod().getName())) return 0;
            if ("update".equals(invocation.getMethod().getName())) {
                statements.add(invocation.getArgument(0));
                Object[] arguments = invocation.getArguments();
                parameters.add(java.util.Arrays.copyOfRange(arguments, 1, arguments.length));
                return 1;
            }
            return org.mockito.Answers.RETURNS_DEFAULTS.answer(invocation);
        });
        new DemoDataInitializer(jdbc).run(null);
        assertThat(statements).hasSize(3).allSatisfy(sql -> assertThat(sql).doesNotContain("FORMAT JSON"));
        int satellite = java.util.stream.IntStream.range(0, statements.size())
                .filter(i -> statements.get(i).contains("PAYLOAD_JSON_")).findFirst().getAsInt();
        Object[] values = parameters.get(satellite);
        assertThat(values[0]).isEqualTo(1L);
        assertThat(values[1]).isEqualTo("SAT-LEGACY-1");
        assertThat(new ObjectMapper().readTree((String) values[values.length - 1]).isObject()).isTrue();
    }

    @Test
    void jsonObjectRemainsReadableAndExistingRecordsAreNotOverwritten() {
        // 采用真实迁移链验证 demo 与当前 NOT NULL 约束，避免旧简表掩盖初始化失败。
        String url = "jdbc:h2:mem:demo_initializer_" + java.util.UUID.randomUUID().toString().replace("-", "")
                + ";MODE=MySQL;DB_CLOSE_DELAY=-1";
        org.flywaydb.core.Flyway.configure().dataSource(url, "sa", "").load().migrate();
        JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(url, "sa", ""));
        DemoDataInitializer initializer = new DemoDataInitializer(jdbc);
        initializer.run(null);
        String json = jdbc.queryForObject("SELECT PAYLOAD_JSON_ FROM ZG_XZ_MANAGE", String.class);
        assertThat(json).startsWith("{");
        PayloadConstraintFactory.PayloadDefinition definition = new PayloadConstraintFactory(new ObjectMapper()).readDefinition(json);
        assertThat(definition.getDistance()).containsExactly(100000, 8000000);
        assertThat(definition.getAngleRate()).isEqualTo(0.5);
        assertThat(definition.getSunAvoidHalfAngle()).isEqualTo(15);
        assertThat(new PayloadConstraintFactory(new ObjectMapper()).parse(json).getMinDetectRangeM()).isEqualTo(100000);
        jdbc.update("UPDATE ZG_XZ_MANAGE SET NAME_ = '用户修改'");
        jdbc.update("UPDATE ZG_STATION SET NAME_ = '用户站点'");
        jdbc.update("UPDATE ZG_XZ_MANAGE_TARGET SET NAME_ = '用户目标'");
        initializer.run(null);
        assertThat(jdbc.queryForObject("SELECT NAME_ FROM ZG_XZ_MANAGE", String.class)).isEqualTo("用户修改");
        assertThat(jdbc.queryForObject("SELECT NAME_ FROM ZG_STATION", String.class)).isEqualTo("用户站点");
        assertThat(jdbc.queryForObject("SELECT NAME_ FROM ZG_XZ_MANAGE_TARGET", String.class)).isEqualTo("用户目标");
    }

    @Test
    void productionContextDoesNotRegisterDemoInitializer() {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            context.register(DemoDataInitializer.class);
            context.refresh();
            assertThat(context.getBeansOfType(DemoDataInitializer.class)).isEmpty();
        }
    }
}
