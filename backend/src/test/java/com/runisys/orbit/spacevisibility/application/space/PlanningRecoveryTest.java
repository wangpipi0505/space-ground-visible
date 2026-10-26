package com.runisys.orbit.spacevisibility.application.space;

import static org.assertj.core.api.Assertions.*;

import com.runisys.orbit.spacevisibility.application.space.contract.SpacePlanningModels;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

/** 重启收敛必须保留已保存输入和已有终态，活跃记录禁止删除。 */
@SpringBootTest(
        properties = "spring.datasource.url=jdbc:h2:mem:c05_recovery;MODE=MySQL;DB_CLOSE_DELAY=-1")
@org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc
class PlanningRecoveryTest {
    @Autowired org.springframework.test.web.servlet.MockMvc http;
    @Autowired VisibilityTaskResultService results;
    @Autowired JdbcTemplate jdbc;

    @Test
    void restartOnlyConvergesUnfinishedAndOldSnapshotIsUnavailable() {
        results.recordSubmitted("old-pending", new SpacePlanningModels.VisibilityPlanRequest());
        Long id =
                jdbc.queryForObject(
                        "SELECT ID_ FROM ZG_VISIBILITY_TASK_RESULT WHERE TASK_ID_='old-pending'",
                        Long.class);
        assertThatThrownBy(() -> results.delete(id)).hasMessageContaining("运行中的任务记录不能删除");
        results.recoverInterruptedTasks();
        assertThat(results.findDetail(id).getStatus()).isEqualTo("FAILED");
        assertThat(results.findDetail(id).getErrorMessage()).contains("未自动续算");
        assertThat(results.findDetail(id).isCatalogSnapshotAvailable()).isFalse();
        assertThat(results.findDetail(id).getCatalogSnapshotJson()).isNull();
    }

    @Test
    void terminalHistoryAndSelectionRemainReadableWithoutMemoryOrCurrentCatalog() throws Exception {
        for (String status : new String[] {"SUCCEEDED", "FAILED", "CANCELLED", "RUNNING"}) {
            String task = "saved-" + status;
            results.recordSubmitted(task, new SpacePlanningModels.VisibilityPlanRequest());
            jdbc.update(
                    "UPDATE ZG_VISIBILITY_TASK_RESULT SET STATUS_=?,RESULT_JSON_=?,SELECTION_JSON_=?,CATALOG_SNAPSHOT_JSON_=?,CATALOG_VERSIONS_JSON_=?,SNAPSHOT_SCHEMA_VERSION_='1.0' WHERE TASK_ID_=?",
                    status,
                    "{\"results\":[],\"oldName\":\"历史名称\"}",
                    "{\"selections\":[1]}",
                    "{\"schemaVersion\":\"1.0\",\"satellites\":[],\"targets\":[]}",
                    "{\"SATELLITE\":3,\"TARGET\":4}",
                    task);
        }
        results.recoverInterruptedTasks();
        for (String status : new String[] {"SUCCEEDED", "FAILED", "CANCELLED"}) {
            String task = "saved-" + status;
            assertThat(results.findByTaskId(task).getStatus()).isEqualTo(status);
            assertThat(results.findByTaskId(task).getSelectionJson())
                    .isEqualTo("{\"selections\":[1]}");
            http.perform(
                            org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(
                                    "/api/v1/space/visibility/tasks/" + task))
                    .andExpect(
                            org.springframework.test.web.servlet.result.MockMvcResultMatchers
                                    .status()
                                    .isOk())
                    .andExpect(
                            org.springframework.test.web.servlet.result.MockMvcResultMatchers
                                    .jsonPath("$.status")
                                    .value(status));
            http.perform(
                            org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                                    .delete("/api/v1/space/visibility/tasks/" + task))
                    .andExpect(
                            org.springframework.test.web.servlet.result.MockMvcResultMatchers
                                    .jsonPath("$.status")
                                    .value(status));
        }
        http.perform(
                        org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(
                                "/api/v1/space/visibility/tasks/saved-SUCCEEDED/result"))
                .andExpect(
                        org.springframework.test.web.servlet.result.MockMvcResultMatchers.status()
                                .isOk())
                .andExpect(
                        org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath(
                                        "$.oldName")
                                .value("历史名称"));
        http.perform(
                        org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(
                                "/api/v1/space/visibility/tasks/saved-FAILED/result"))
                .andExpect(
                        org.springframework.test.web.servlet.result.MockMvcResultMatchers.status()
                                .isConflict());
        assertThat(results.findByTaskId("saved-RUNNING").getStatus()).isEqualTo("FAILED");
        Long id = results.findByTaskId("saved-SUCCEEDED").getId();
        assertThat(results.findDetail(id).isCatalogSnapshotAvailable()).isTrue();
        assertThat(results.findDetail(id).getCatalogVersions().path("TARGET").asLong())
                .isEqualTo(4);
        assertThat(results.findDetail(id).getCatalogSnapshotJson()).contains("schemaVersion");
        assertThat(results.delete(id)).isTrue();
    }
}
