package com.runisys.orbit.spacevisibility.application.space;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.runisys.orbit.spacevisibility.application.space.contract.SpacePlanningModels;
import com.runisys.orbit.spacevisibility.infrastructure.space.persistence.mapper.VisibilityTaskResultMapper;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/** 真实失败前置：拒绝/取消必须立即收敛，提交失败不得被吞。 */
class PlanningSubmissionReliabilityTest {
    @Test
    void rejectionLeavesTerminalAndNotifiesOnce() {
        PlanningTaskService tasks =
                new PlanningTaskService(
                        r -> {
                            throw new RejectedExecutionException();
                        },
                        2);
        AtomicInteger terminals = new AtomicInteger();
        assertThatThrownBy(() -> tasks.submit("busy", t -> null, t -> terminals.incrementAndGet()))
                .hasMessageContaining("规划任务繁忙");
        assertThat(tasks.find("busy").getStatus()).isEqualTo(PlanningTask.Status.FAILED);
        assertThat(terminals).hasValue(1);
    }

    @Test
    void queuedCancellationNotifiesWithoutWaitingForWorker() {
        java.util.List<Runnable> queue = new java.util.ArrayList<>();
        PlanningTaskService tasks = new PlanningTaskService(queue::add, 2);
        AtomicInteger terminals = new AtomicInteger();
        tasks.submit(
                "cancel",
                t -> {
                    throw new AssertionError("不应执行");
                },
                t -> terminals.incrementAndGet());
        assertThat(tasks.cancel("cancel").getStatus()).isEqualTo(PlanningTask.Status.CANCELLED);
        assertThat(terminals).hasValue(1);
        queue.get(0).run();
        assertThat(terminals).hasValue(1);
    }

    @Test
    void initialPersistenceFailureIsPublicAndStrict() {
        VisibilityTaskResultMapper mapper = mock(VisibilityTaskResultMapper.class);
        when(mapper.insert(any())).thenThrow(new IllegalStateException("secret sql"));
        VisibilityTaskResultService service =
                new VisibilityTaskResultService(mapper, new ObjectMapper());
        assertThatThrownBy(
                        () ->
                                service.recordSubmitted(
                                        "bad", new SpacePlanningModels.VisibilityPlanRequest()))
                .hasMessage("任务输入快照保存失败")
                .hasMessageNotContaining("secret");
    }

    @Test
    void realBoundedExecutorRejectsWithoutRunningOnCallingThread() throws Exception {
        java.util.concurrent.ExecutorService executor =
                new VisibilityExecutorConfiguration().planningTaskExecutor(1);
        java.util.concurrent.CountDownLatch running = new java.util.concurrent.CountDownLatch(1),
                release = new java.util.concurrent.CountDownLatch(1);
        PlanningTaskService service = new PlanningTaskService(executor, 2);
        try {
            service.submit(
                    "running",
                    t -> {
                        running.countDown();
                        try {
                            release.await(10, java.util.concurrent.TimeUnit.SECONDS);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        }
                        return null;
                    },
                    null);
            assertThat(running.await(10, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            service.submit("queued", t -> null, null);
            AtomicInteger ran = new AtomicInteger();
            assertThatThrownBy(
                            () ->
                                    service.submit(
                                            "rejected",
                                            t -> {
                                                ran.incrementAndGet();
                                                return null;
                                            },
                                            null))
                    .hasMessageContaining("规划任务繁忙");
            assertThat(ran).hasValue(0);
            assertThat(service.find("rejected").getStatus()).isEqualTo(PlanningTask.Status.FAILED);
            assertThat(((java.util.concurrent.ThreadPoolExecutor) executor).getQueue()).hasSize(1);
        } finally {
            release.countDown();
            executor.shutdownNow();
            executor.awaitTermination(10, java.util.concurrent.TimeUnit.SECONDS);
        }
    }

    @Test
    void jsonSerializationFailureNeverInsertsARecord() throws Exception {
        VisibilityTaskResultMapper mapper = mock(VisibilityTaskResultMapper.class);
        ObjectMapper broken =
                new ObjectMapper() {
                    @Override
                    public String writeValueAsString(Object v)
                            throws com.fasterxml.jackson.core.JsonProcessingException {
                        throw new com.fasterxml.jackson.core.JsonProcessingException(
                                "secret serializer") {};
                    }
                };
        assertThatThrownBy(
                        () ->
                                new VisibilityTaskResultService(mapper, broken)
                                        .recordSubmitted(
                                                "bad-json",
                                                new SpacePlanningModels.VisibilityPlanRequest()))
                .hasMessage("任务输入快照保存失败");
        verifyNoInteractions(mapper);
    }

    @Test
    void terminalDatabaseUnavailabilityDoesNotFalsifySuccessfulMemoryResult() {
        VisibilityTaskResultMapper mapper = mock(VisibilityTaskResultMapper.class);
        when(mapper.update(any(), any())).thenThrow(new IllegalStateException("database offline"));
        VisibilityTaskResultService service =
                new VisibilityTaskResultService(mapper, new ObjectMapper());
        PlanningTask task = new PlanningTask("offline-terminal");
        task.markSucceeded(
                new SpacePlanningModels.VisibilityPlanResponse(java.util.Collections.emptyList()));
        try (com.runisys.orbit.spacevisibility.testsupport.ExpectedServiceLogs logs =
                new com.runisys.orbit.spacevisibility.testsupport.ExpectedServiceLogs(
                        VisibilityTaskResultService.class, "失败", 3)) {
            service.onTerminal(task);
        }
        assertThat(task.getStatus()).isEqualTo(PlanningTask.Status.SUCCEEDED);
        assertThat(task.getResult()).isNotNull();
    }

    /** 仅持续提交也要释放过期终态及其大结果；用真实Map观察，严禁find触发清理掩盖回归。 */
    @Test
    @SuppressWarnings("unchecked")
    void directDispatchCleansExpiredTerminalWithoutPollingAndStillQueuesNewWork() {
        java.util.List<Runnable> queue = new java.util.ArrayList<>();
        PlanningTaskService service = new PlanningTaskService(queue::add, 2);
        java.util.Map<String, PlanningTask> registered =
                (java.util.Map<String, PlanningTask>)
                        org.springframework.test.util.ReflectionTestUtils.getField(
                                service, "tasks");
        PlanningTask expired = new PlanningTask("expired-result");
        expired.markSucceeded(
                new SpacePlanningModels.VisibilityPlanResponse(java.util.Collections.emptyList()));
        org.springframework.test.util.ReflectionTestUtils.setField(
                expired, "completedAt", java.time.Instant.now().minusSeconds(3 * 3600));
        registered.put(expired.getTaskId(), expired);
        PlanningTask current = new PlanningTask("current-dispatch");
        AtomicInteger executions = new AtomicInteger();
        service.dispatch(
                current,
                task -> {
                    executions.incrementAndGet();
                    return new SpacePlanningModels.VisibilityPlanResponse(
                            java.util.Collections.emptyList());
                },
                null);
        assertThat(registered).containsOnlyKeys(current.getTaskId());
        assertThat(queue).hasSize(1);
        assertThat(executions).hasValue(0);
        queue.get(0).run();
        assertThat(executions).hasValue(1);
        assertThat(current.getStatus()).isEqualTo(PlanningTask.Status.SUCCEEDED);
    }
}
