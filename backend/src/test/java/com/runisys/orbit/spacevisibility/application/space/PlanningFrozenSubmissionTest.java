package com.runisys.orbit.spacevisibility.application.space;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.runisys.orbit.spacevisibility.application.space.contract.SpacePlanningModels;
import com.runisys.orbit.spacevisibility.domain.geometry.Vector3;
import com.runisys.orbit.spacevisibility.domain.payload.PayloadConstraint;
import com.runisys.orbit.spacevisibility.infrastructure.space.persistence.entity.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 可控真实排队：先提交冻结与落库，再改目录/请求，最后释放worker，断言原输入。 */
@SpringBootTest(
        properties = "spring.datasource.url=jdbc:h2:mem:c05_async;MODE=MySQL;DB_CLOSE_DELAY=-1")
@org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc
class PlanningFrozenSubmissionTest {
    @Autowired org.springframework.test.web.servlet.MockMvc http;
    @Autowired com.fasterxml.jackson.databind.ObjectMapper json;
    @Autowired PlanningFacadeService facade;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlanningTaskService tasks;
    @Autowired PlatformTransactionManager manager;

    @MockBean(name = "planningTaskExecutor")
    ExecutorService executor;

    @MockBean OrbitStateProviderFactory orbits;
    @MockBean PayloadConstraintFactory payload;
    final List<Runnable> queue = new ArrayList<>();

    @BeforeEach
    void setup() {
        queue.clear();
        doAnswer(
                        i -> {
                            queue.add(i.getArgument(0));
                            return null;
                        })
                .when(executor)
                .execute(any());
        jdbc.update("DELETE FROM ZG_VISIBILITY_TASK_RESULT");
        jdbc.update("DELETE FROM ZG_XZ_MANAGE");
        jdbc.update("DELETE FROM ZG_XZ_MANAGE_TARGET");
        jdbc.update(
                "INSERT INTO ZG_XZ_MANAGE(ID_,CATALOG_KEY_,NAME_,MODEL_TYPE_,A_) VALUES(1,'SAT-FROZEN','旧观测星','KEPLER_6',7000000)");
        jdbc.update(
                "INSERT INTO ZG_XZ_MANAGE_TARGET(ID_,CATALOG_KEY_,NAME_,MODEL_TYPE_,BELONG_,A_) VALUES(2,'TAR-FROZEN','旧目标','KEPLER_6','OLD',7100000)");
        jdbc.update(
                "UPDATE ZG_XZ_MANAGE SET PAYLOAD_JSON_=? WHERE ID_=1",
                "{\"marker\":\"old-payload\"}".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        when(orbits.fromSatellite(any()))
                .thenAnswer(
                        call -> {
                            assertThat(
                                            org.springframework.transaction.support
                                                    .TransactionSynchronizationManager
                                                    .isActualTransactionActive())
                                    .isFalse();
                            return (com.runisys.orbit.spacevisibility.domain.orbit
                                            .OrbitStateProvider)
                                    (t -> new Vector3(7000000, 0, 0));
                        });
        when(orbits.fromTarget(any())).thenReturn(t -> new Vector3(7000000, 1000000, 0));
        when(payload.parseProfile(any(), any()))
                .thenReturn(
                        PayloadConstraint.space(0, 4000000, null, null, null, null, 0, 0, null));
    }

    SpacePlanningModels.VisibilityPlanRequest request() {
        SpacePlanningModels.VisibilityPlanRequest r =
                new SpacePlanningModels.VisibilityPlanRequest();
        r.setObserverSatelliteIds(new ArrayList<>(Collections.singletonList(1L)));
        r.setTargetIds(new ArrayList<>(Collections.singletonList(2L)));
        r.setBelongs(Collections.singletonList("IGNORED"));
        r.setStartTime(Instant.parse("2026-01-01T00:00:00Z"));
        r.setEndTime(r.getStartTime().plusSeconds(1));
        r.setCoarseStepSec(1);
        r.setFineStepSec(1);
        return r;
    }

    @Test
    void freezeBeforeQueueAndNeverRereadChangedCatalog() {
        SpacePlanningModels.VisibilityPlanRequest r = request();
        PlanningTask task = facade.submitVisibilityTask(r);
        String snapshot =
                jdbc.queryForObject(
                        "SELECT CATALOG_SNAPSHOT_JSON_ FROM ZG_VISIBILITY_TASK_RESULT WHERE TASK_ID_=?",
                        String.class,
                        task.getTaskId());
        assertThat(snapshot).contains("旧观测星", "旧目标", "catalogVersions", "catalogKey", "rowVersion");
        r.getObserverSatelliteIds().clear();
        r.getTargetIds().clear();
        r.setEndTime(r.getStartTime().plusSeconds(100));
        jdbc.update(
                "UPDATE ZG_XZ_MANAGE SET NAME_='新星',A_=8000000,DELETED_=1,PAYLOAD_JSON_=?",
                "{\"marker\":\"new-payload\"}".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        jdbc.update("UPDATE ZG_XZ_MANAGE_TARGET SET NAME_='新目标',BELONG_='NEW',DELETED_=1");
        queue.get(0).run();
        assertThat(task.getStatus()).isEqualTo(PlanningTask.Status.SUCCEEDED);
        verify(orbits)
                .fromSatellite(
                        argThat(
                                e ->
                                        "旧观测星".equals(e.getName())
                                                && e.getSemiMajorAxis().intValue() == 7000000));
        verify(orbits)
                .fromTarget(argThat(e -> "旧目标".equals(e.getName()) && "OLD".equals(e.getBelong())));
        verify(payload)
                .parseProfile(
                        contains("old-payload"),
                        eq(com.runisys.orbit.spacevisibility.domain.payload.PayloadType.SPACE));
    }

    @Test
    void outerRollbackNeverDispatchesOrLeavesPending() {
        new TransactionTemplate(manager)
                .execute(
                        s -> {
                            facade.submitVisibilityTask(request());
                            assertThat(queue).isEmpty();
                            s.setRollbackOnly();
                            return null;
                        });
        assertThat(queue).isEmpty();
        assertThat(
                        jdbc.queryForObject(
                                "SELECT COUNT(*) FROM ZG_VISIBILITY_TASK_RESULT", Long.class))
                .isZero();
    }

    @Test
    void infrastructureInsertFailureNeverDispatchesOrLeavesPending() {
        jdbc.execute(
                "ALTER TABLE ZG_VISIBILITY_TASK_RESULT ADD CONSTRAINT C05_REJECT_TASK CHECK(TASK_TYPE_<>'VISIBILITY')");
        try {
            assertThatThrownBy(() -> facade.submitVisibilityTask(request()))
                    .hasMessage("任务输入快照保存失败");
            assertThat(queue).isEmpty();
            assertThat(
                            jdbc.queryForObject(
                                    "SELECT COUNT(*) FROM ZG_VISIBILITY_TASK_RESULT", Long.class))
                    .isZero();
        } finally {
            jdbc.execute("ALTER TABLE ZG_VISIBILITY_TASK_RESULT DROP CONSTRAINT C05_REJECT_TASK");
        }
    }

    @Test
    void rejectionAfterOuterCommitKeepsSnapshotAndPersistsFailed() {
        doThrow(new RejectedExecutionException()).when(executor).execute(any());
        assertThatThrownBy(
                        () ->
                                new TransactionTemplate(manager)
                                        .execute(s -> facade.submitVisibilityTask(request())))
                .hasMessageContaining("规划任务繁忙");
        assertThat(
                        jdbc.queryForObject(
                                "SELECT STATUS_ FROM ZG_VISIBILITY_TASK_RESULT", String.class))
                .isEqualTo("FAILED");
        assertThat(
                        jdbc.queryForObject(
                                "SELECT CATALOG_SNAPSHOT_JSON_ FROM ZG_VISIBILITY_TASK_RESULT",
                                String.class))
                .isNotBlank();
    }

    @Test
    void asynchronousKnownParameterErrorStillReturnsTaskThenFailedWithoutLiveRead() {
        SpacePlanningModels.VisibilityPlanRequest r = request();
        r.setEndTime(r.getStartTime());
        PlanningTask task = facade.submitVisibilityTask(r);
        assertThat(queue).hasSize(1);
        try (com.runisys.orbit.spacevisibility.testsupport.ExpectedServiceLogs logs =
                new com.runisys.orbit.spacevisibility.testsupport.ExpectedServiceLogs(
                        PlanningTaskService.class, "规划任务失败", 1)) {
            queue.get(0).run();
        }
        assertThat(task.getStatus()).isEqualTo(PlanningTask.Status.FAILED);
        verifyNoInteractions(orbits);
    }

    @Test
    void publicBusyAndSnapshotFailureKeepSafeCodes() throws Exception {
        doThrow(new RejectedExecutionException("secret executor")).when(executor).execute(any());
        http.perform(
                        org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(
                                        "/api/v1/space/visibility/tasks")
                                .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                                .content(json.writeValueAsBytes(request())))
                .andExpect(
                        org.springframework.test.web.servlet.result.MockMvcResultMatchers.status()
                                .isServiceUnavailable())
                .andExpect(
                        org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath(
                                        "$.code")
                                .value("PLANNING_BUSY"));
        jdbc.update("DELETE FROM ZG_VISIBILITY_TASK_RESULT");
        jdbc.execute(
                "ALTER TABLE ZG_VISIBILITY_TASK_RESULT ADD CONSTRAINT C05_REJECT_TASK CHECK(TASK_TYPE_<>'VISIBILITY')");
        try {
            http.perform(
                            org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                                    .post("/api/v1/space/visibility/tasks")
                                    .contentType(
                                            org.springframework.http.MediaType.APPLICATION_JSON)
                                    .content(json.writeValueAsBytes(request())))
                    .andExpect(
                            org.springframework.test.web.servlet.result.MockMvcResultMatchers
                                    .status()
                                    .isInternalServerError())
                    .andExpect(
                            org.springframework.test.web.servlet.result.MockMvcResultMatchers
                                    .jsonPath("$.code")
                                    .value("TASK_SNAPSHOT_FAILED"));
        } finally {
            jdbc.execute("ALTER TABLE ZG_VISIBILITY_TASK_RESULT DROP CONSTRAINT C05_REJECT_TASK");
        }
    }

    @Test
    void deletedExplicitSelectionIsRejectedInBothModesWithoutLiveWorkerQuery() {
        jdbc.update("UPDATE ZG_XZ_MANAGE_TARGET SET DELETED_=1 WHERE ID_=2");
        assertThatThrownBy(() -> facade.planVisibility(request())).hasMessage("存在未找到的空间目标");
        PlanningTask task = facade.submitVisibilityTask(request());
        try (com.runisys.orbit.spacevisibility.testsupport.ExpectedServiceLogs logs =
                new com.runisys.orbit.spacevisibility.testsupport.ExpectedServiceLogs(
                        PlanningTaskService.class, "规划任务失败", 1)) {
            queue.get(0).run();
        }
        assertThat(task.getStatus()).isEqualTo(PlanningTask.Status.FAILED);
        verifyNoInteractions(orbits);
    }

    /** 下传规划保留旧请求合同，空站点元素在目录捕获/轨道构造之前返回原400。 */
    @Test
    void nullStationInDownlinkPlanKeepsOriginalBadRequest() throws Exception {
        assertNullStationRejected("/api/v1/space/downlink/plan");
    }

    /** 窗口校验走同一原纯预检，不能因先冻结输入而把参数错误变成500。 */
    @Test
    void nullStationInWindowValidationKeepsOriginalBadRequest() throws Exception {
        assertNullStationRejected("/api/v1/space/downlink/validate-window");
    }

    private void assertNullStationRejected(String endpoint) throws Exception {
        com.fasterxml.jackson.databind.node.ObjectNode request = json.createObjectNode();
        request.put("startTime", "2026-01-01T00:00:00Z");
        request.put("endTime", "2026-01-01T00:00:01Z");
        request.put("coarseStepSec", 1);
        request.put("fineStepSec", 1);
        request.putArray("satelliteIds").add(1L);
        request.putArray("stations").addNull();
        request.putArray("links").addObject().put("satelliteId", 1L).put("stationId", "ST-C05");
        http.perform(
                        org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(
                                        endpoint)
                                .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                                .content(json.writeValueAsBytes(request)))
                .andExpect(
                        org.springframework.test.web.servlet.result.MockMvcResultMatchers.status()
                                .isBadRequest())
                .andExpect(
                        org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath(
                                        "$.code")
                                .value("INVALID_ARGUMENT"))
                .andExpect(
                        org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath(
                                        "$.error")
                                .value("地面站标识无效"));
        verifyNoInteractions(orbits);
    }
}
