package com.runisys.orbit.spacevisibility.infrastructure.space.persistence;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.runisys.orbit.spacevisibility.application.space.PayloadConstraintFactory;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import static org.assertj.core.api.Assertions.assertThat;

/** 演示初始化回归：验证 H2 JSON 类型、重复启动保护与正式环境隔离。 */
class DemoDataInitializerTest {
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
