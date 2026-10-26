package com.runisys.orbit.spacevisibility.application.space;

import static org.assertj.core.api.Assertions.*;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** 真正启动生命周期：迁移后残留记录必须在依赖该服务的控制器/bean可用前收敛。 */
@SpringBootTest(
        classes = {
            com.runisys.orbit.spacevisibility.SpaceTargetVisibleApplication.class,
            PlanningStartupRecoveryTest.BeforeReady.class
        })
@org.springframework.test.context.ActiveProfiles("c05-startup-recovery")
class PlanningStartupRecoveryTest {
    static final String URL = "jdbc:h2:mem:c05_startup;MODE=MySQL;DB_CLOSE_DELAY=-1";

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry p) {
        DriverManagerDataSource ds = new DriverManagerDataSource(URL, "sa", "");
        Flyway.configure().dataSource(ds).load().migrate();
        JdbcTemplate jdbc = new JdbcTemplate(ds);
        for (String status : new String[] {"PENDING", "RUNNING", "SUCCEEDED"})
            jdbc.update(
                    "INSERT INTO ZG_VISIBILITY_TASK_RESULT(ID_,TASK_ID_,TASK_TYPE_,STATUS_,REQUEST_JSON_,SELECTION_JSON_,CREATE_TIME_) VALUES(?,?,'VISIBILITY',?,'{}','saved',CURRENT_TIMESTAMP)",
                    status.hashCode(),
                    "startup-" + status,
                    status);
        p.add("spring.datasource.url", () -> URL);
    }

    @TestConfiguration
    @org.springframework.context.annotation.Profile("c05-startup-recovery")
    static class BeforeReady {
        @Bean
        Object assertRecoveryBeforeReady(VisibilityTaskResultService service) {
            assertThat(service.findByTaskId("startup-PENDING").getStatus()).isEqualTo("FAILED");
            assertThat(service.findByTaskId("startup-RUNNING").getStatus()).isEqualTo("FAILED");
            return new Object();
        }
    }

    @Autowired VisibilityTaskResultService records;

    @Test
    void startupConvergesBeforeServingAndPreservesTerminal() {
        assertThat(records.findByTaskId("startup-SUCCEEDED").getStatus()).isEqualTo("SUCCEEDED");
        assertThat(records.findByTaskId("startup-RUNNING").getSelectionJson()).isEqualTo("saved");
        assertThat(records.findByTaskId("startup-RUNNING").getCompleteTime()).isNotNull();
    }
}
