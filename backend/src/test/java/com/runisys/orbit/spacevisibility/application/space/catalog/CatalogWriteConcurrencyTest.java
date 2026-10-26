package com.runisys.orbit.spacevisibility.application.space.catalog;

import static com.runisys.orbit.spacevisibility.application.space.catalog.CatalogModels.*;
import static com.runisys.orbit.spacevisibility.application.space.catalog.CatalogWriteModels.*;
import static org.assertj.core.api.Assertions.*;

import com.fasterxml.jackson.databind.node.*;
import com.runisys.orbit.spacevisibility.application.space.catalog.CatalogImportModels.Actor;
import com.runisys.orbit.spacevisibility.infrastructure.space.catalog.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import org.junit.jupiter.api.Test;

/** 使用真实事务锁与锁存器控制发生顺序，不用sleep推测竞争窗口。 */
class CatalogWriteConcurrencyTest extends CatalogWriteFixture {
    static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(10, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }

    String outcome(java.util.function.Supplier<ObjectNode> action) {
        try {
            return action.get().path("status").asText();
        } catch (CatalogException e) {
            return e.getCode();
        }
    }

    @Test
    void twoBatchesOnDifferentKeysOfSameCatalogOnlyOneCommits() throws Exception {
        String a = station("STA-a", "A站"), b = station("STA-b", "B站");
        CommitRequest ra = commitRequest(a, null), rb = commitRequest(b, null);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<String>
                    fa =
                            pool.submit(
                                    () -> {
                                        await(start);
                                        return outcome(() -> service.commit(a, ra, actor));
                                    }),
                    fb =
                            pool.submit(
                                    () -> {
                                        await(start);
                                        return outcome(() -> service.commit(b, rb, actor));
                                    });
            start.countDown();
            assertThat(Arrays.asList(fa.get(15, TimeUnit.SECONDS), fb.get(15, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder("COMMITTED", "CATALOG_VERSION_CONFLICT");
            assertThat(count("ZG_STATION")).isEqualTo(1);
            assertThat(count("ZG_CATALOG_CHANGE_LOG")).isEqualTo(1);
            assertThat(version(CatalogType.STATION)).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void sameBatchConcurrentIdempotencyReturnsFirstResultAndEmitsOneEvent() throws Exception {
        String id = station("STA-one", "测试站");
        CommitRequest request = commitRequest(id, "same opaque");
        CountDownLatch read = new CountDownLatch(2);
        CatalogWriteRepository gated =
                new CatalogWriteRepository(jdbc, manager, json) {
                    final ThreadLocal<Boolean> first = ThreadLocal.withInitial(() -> true);

                    @Override
                    public ObjectNode idempotent(String s, String fingerprint) {
                        ObjectNode result = super.idempotent(s, fingerprint);
                        if (first.get()) {
                            first.set(false);
                            read.countDown();
                            await(read);
                        }
                        return result;
                    }
                };
        CatalogWriteService writer = new CatalogWriteService(gated, json, events::add);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<ObjectNode> a = pool.submit(() -> writer.commit(id, request, actor)),
                    b = pool.submit(() -> writer.commit(id, request, actor));
            assertThat(a.get(15, TimeUnit.SECONDS)).isEqualTo(b.get(15, TimeUnit.SECONDS));
            assertThat(count("ZG_STATION")).isEqualTo(1);
            assertThat(count("ZG_CATALOG_CHANGE_LOG")).isEqualTo(1);
            assertThat(version(CatalogType.STATION)).isEqualTo(1);
            assertThat(events).hasSize(1);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void idempotencyConflictsOnChangedRequestOrBatchAndSeparatesExactActor() throws Exception {
        String a = station("STA-a", "A站");
        CommitRequest ra = commitRequest(a, " Key ");
        service.commit(a, ra, actor);
        rejects(
                () ->
                        service.commit(
                                a,
                                new CommitRequest(
                                        "确认导入",
                                        REASON + "改变",
                                        true,
                                        ra.expectedVersion,
                                        ra.baseCatalogVersion,
                                        " Key "),
                                actor),
                "IMPORT_CONFLICT");
        String b = station("STA-b", "B站");
        rejects(() -> service.commit(b, commitRequest(b, " Key "), actor), "IMPORT_CONFLICT");
        service.commit(b, commitRequest(b, " Key "), new Actor("Internal-1", "大小写不同身份"));
        assertThat(count("ZG_STATION")).isEqualTo(2);
        rejects(() -> service.commit(a, commitRequest(a, null), actor), "IMPORT_CONFLICT");
    }

    @Test
    void commitHoldingBatchLockWinsRevalidationAndStaleWorkerCannotOverwriteTerminal()
            throws Exception {
        String id = station("STA-one", "测试站");
        CommitRequest request = commitRequest(id, null);
        CountDownLatch locked = new CountDownLatch(1),
                release = new CountDownLatch(1),
                revalidationEntered = new CountDownLatch(1);
        CatalogWriteRepository gated =
                new CatalogWriteRepository(jdbc, manager, json) {
                    @Override
                    public ObjectNode batch(String key, boolean lock) {
                        ObjectNode b = super.batch(key, lock);
                        if (lock) {
                            locked.countDown();
                            await(release);
                        }
                        return b;
                    }
                };
        CatalogWriteService writer = new CatalogWriteService(gated, json, events::add);
        CatalogRepository revalidator =
                new CatalogRepository(jdbc, manager, json) {
                    @Override
                    public ObjectNode beginRevalidation(String key) {
                        revalidationEntered.countDown();
                        return super.beginRevalidation(key);
                    }
                };
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<ObjectNode> committed = pool.submit(() -> writer.commit(id, request, actor));
            await(locked);
            Future<String> retry =
                    pool.submit(() -> outcome(() -> revalidator.beginRevalidation(id)));
            await(revalidationEntered);
            release.countDown();
            assertThat(committed.get(15, TimeUnit.SECONDS).path("status").asText())
                    .isEqualTo("COMMITTED");
            assertThat(retry.get(15, TimeUnit.SECONDS)).isEqualTo("IMPORT_CONFLICT");
            long version = repository.batch(id).path("version").asLong();
            repository.phase(id, "PARSING");
            repository.fail(id, new Issue(Level.ERROR, null, "OLD_WORKER", "旧worker"));
            repository.complete(id, 0, Collections.emptyList(), Collections.emptyList());
            assertThat(repository.batch(id).path("status").asText()).isEqualTo("COMMITTED");
            assertThat(repository.batch(id).path("version").asLong()).isEqualTo(version);
            assertThat(writes.rows(id)).hasSize(1);
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    void revalidationHoldingBatchLockWinsCommitWithoutDeadlock() throws Exception {
        String id = station("STA-one", "测试站");
        CommitRequest request = commitRequest(id, null);
        CountDownLatch held = new CountDownLatch(1),
                release = new CountDownLatch(1),
                stateLocked = new CountDownLatch(1);
        CatalogRepository revalidator =
                new CatalogRepository(jdbc, manager, json) {
                    @Override
                    public ObjectNode beginRevalidation(String key) {
                        return tx.execute(
                                s -> {
                                    jdbc.queryForObject(
                                            "SELECT VERSION_ FROM ZG_CATALOG_IMPORT_BATCH WHERE ID_=? FOR UPDATE",
                                            Long.class,
                                            key);
                                    held.countDown();
                                    await(release);
                                    return super.beginRevalidation(key);
                                });
                    }
                };
        CatalogWriteRepository gated =
                new CatalogWriteRepository(jdbc, manager, json) {
                    @Override
                    public long lockState(CatalogType type) {
                        long v = super.lockState(type);
                        stateLocked.countDown();
                        return v;
                    }
                };
        CatalogWriteService writer = new CatalogWriteService(gated, json, events::add);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<ObjectNode> retry = pool.submit(() -> revalidator.beginRevalidation(id));
            await(held);
            Future<String> committed =
                    pool.submit(() -> outcome(() -> writer.commit(id, request, actor)));
            await(stateLocked);
            release.countDown();
            assertThat(retry.get(15, TimeUnit.SECONDS).path("status").asText())
                    .isEqualTo("UPLOADED");
            assertThat(committed.get(15, TimeUnit.SECONDS)).isEqualTo("IMPORT_CONFLICT");
            assertThat(count("ZG_STATION")).isZero();
            assertThat(version(CatalogType.STATION)).isZero();
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    void eventIsAfterOuterCommitAndNeverOnRolledBackTransaction() throws Exception {
        String id = station("STA-one", "测试站");
        tx.execute(
                s -> {
                    commit(id);
                    assertThat(events).isEmpty();
                    s.setRollbackOnly();
                    return null;
                });
        assertThat(events).isEmpty();
        assertThat(count("ZG_STATION")).isZero();
        tx.execute(
                s -> {
                    commit(id);
                    assertThat(events).isEmpty();
                    return null;
                });
        assertThat(events).hasSize(1);
    }

    @Test
    void throwingEventListenerCannotTurnSuccessfulCommitIntoFailure() throws Exception {
        String id = station("STA-one", "测试站");
        CatalogWriteService writer =
                new CatalogWriteService(
                        writes,
                        json,
                        event -> {
                            throw new IllegalStateException("预期监听故障");
                        });
        try (ExpectedLogs logs = new ExpectedLogs(CatalogWriteService.class, "数据库已成功提交", 1)) {
            assertThat(writer.commit(id, commitRequest(id, null), actor).path("status").asText())
                    .isEqualTo("COMMITTED");
        }
        assertThat(count("ZG_STATION")).isEqualTo(1);
    }

    @Test
    void databaseUniqueCommitScopeResolvesConcurrentDifferentCatalogs() throws Exception {
        String a = station("STA-one", "测试站"),
                b =
                        preview(
                                CatalogType.SATELLITE,
                                "{\"items\":[{\"catalogKey\":\"SAT-one\",\"name\":\"测试卫星\",\"modelType\":\"KEPLER_6\",\"epochTime\":\"2026-01-01T00:00:00Z\",\"semiMajorAxisKm\":7000,\"eccentricity\":0.01,\"inclinationDeg\":30,\"meanAnomalyDeg\":40,\"raanDeg\":50,\"argPeriapsisDeg\":60}]}");
        CommitRequest ra = commitRequest(a, "shared"), rb = commitRequest(b, "shared");
        CountDownLatch beforeUnique = new CountDownLatch(2);
        CatalogWriteRepository gated =
                new CatalogWriteRepository(jdbc, manager, json) {
                    @Override
                    public void remember(
                            String id, String scope, String fingerprint, ObjectNode result) {
                        beforeUnique.countDown();
                        await(beforeUnique);
                        super.remember(id, scope, fingerprint, result);
                    }
                };
        CatalogWriteService writer = new CatalogWriteService(gated, json, events::add);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<String> fa = pool.submit(() -> outcome(() -> writer.commit(a, ra, actor))),
                    fb = pool.submit(() -> outcome(() -> writer.commit(b, rb, actor)));
            assertThat(Arrays.asList(fa.get(15, TimeUnit.SECONDS), fb.get(15, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder("COMMITTED", "IMPORT_CONFLICT");
            assertThat(count("ZG_STATION") + count("ZG_XZ_MANAGE")).isEqualTo(1);
            assertThat(count("ZG_CATALOG_CHANGE_LOG")).isEqualTo(1);
            assertThat(version(CatalogType.STATION) + version(CatalogType.SATELLITE)).isEqualTo(1);
            assertThat(events).hasSize(1);
            assertThat(
                            Arrays.asList(
                                    repository.batch(a).path("status").asText(),
                                    repository.batch(b).path("status").asText()))
                    .containsExactlyInAnyOrder("COMMITTED", "VALIDATED");
        } finally {
            pool.shutdownNow();
        }
    }
}
