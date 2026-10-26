package com.runisys.orbit.spacevisibility.application.space;

import static org.assertj.core.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.runisys.orbit.spacevisibility.application.space.contract.SpacePlanningModels;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

/** 捕获使用真实事务/数据库对象；请求与实体修改不得改变已经冻结的字节。 */
@SpringBootTest(
        properties = "spring.datasource.url=jdbc:h2:mem:c05_snapshot;MODE=MySQL;DB_CLOSE_DELAY=-1")
class PlanningCatalogSnapshotTest {
    @Autowired PlanningCatalogSnapshotService snapshots;
    @Autowired ReferenceDataService refs;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @Autowired org.springframework.transaction.PlatformTransactionManager manager;

    @org.junit.jupiter.api.BeforeEach
    void resetCatalogs() {
        jdbc.update("DELETE FROM ZG_XZ_MANAGE");
        jdbc.update("DELETE FROM ZG_XZ_MANAGE_TARGET");
        jdbc.update("DELETE FROM ZG_STATION");
        jdbc.update("UPDATE ZG_CATALOG_STATE SET VERSION_=0");
    }

    @Test
    void capturesFullObjectsVersionsAndDeepRequestOnce() throws Exception {
        jdbc.update(
                "INSERT INTO ZG_XZ_MANAGE(ID_,CATALOG_KEY_,NAME_,MODEL_TYPE_) VALUES(9999,'SAT-C05','冻结星','KEPLER_6')");
        Long id = refs.allSatellites().get(0).getId();
        SpacePlanningModels.VisibilityPlanRequest r =
                new SpacePlanningModels.VisibilityPlanRequest();
        r.setObserverSatelliteIds(new ArrayList<>(Collections.singletonList(id)));
        PlanningInputSnapshot frozen = snapshots.visibility(r, null, null);
        String before = frozen.json();
        r.getObserverSatelliteIds().clear();
        jdbc.update("UPDATE ZG_XZ_MANAGE SET NAME_='改名',DELETED_=1 WHERE ID_=?", id);
        assertThat(frozen.json()).isEqualTo(before);
        assertThat(frozen.satellites().get(0).getName()).isNotEqualTo("改名");
        assertThat(frozen.satellites().get(0).getCatalogKey()).isEqualTo("SAT-C05");
        assertThat(frozen.satellites().get(0).getRowVersion()).isEqualTo(0L);
        assertThat(frozen.visibilityRequest().getObserverSatelliteIds()).containsExactly(id);
        assertThat(json.readTree(before).path("catalogVersions").has("SATELLITE")).isTrue();
        assertThat(json.readTree(before).path("satellites").get(0).has("rowVersion")).isTrue();
        assertThat(json.readTree(before).path("satellites").get(0).has("catalogKey")).isTrue();
    }

    @Test
    void sameTransactionCatalogWriteCannotProduceMixedObjectsAndVersions() throws Exception {
        jdbc.update(
                "INSERT INTO ZG_XZ_MANAGE(ID_,CATALOG_KEY_,NAME_,MODEL_TYPE_) VALUES(88,'SAT-LOCK','旧星','KEPLER_6')");
        jdbc.update(
                "INSERT INTO ZG_XZ_MANAGE_TARGET(ID_,CATALOG_KEY_,NAME_,MODEL_TYPE_) VALUES(89,'TAR-LOCK','旧目标','KEPLER_6')");
        java.util.concurrent.CountDownLatch half = new java.util.concurrent.CountDownLatch(1),
                release = new java.util.concurrent.CountDownLatch(1),
                captureEntered = new java.util.concurrent.CountDownLatch(1);
        com.runisys.orbit.spacevisibility.infrastructure.space.catalog.CatalogWriteRepository repo =
                new com.runisys.orbit.spacevisibility.infrastructure.space.catalog
                        .CatalogWriteRepository(jdbc, manager, json) {
                    @Override
                    public long lockState(
                            com.runisys.orbit.spacevisibility.application.space.catalog
                                            .CatalogModels.CatalogType
                                    type) {
                        captureEntered.countDown();
                        return super.lockState(type);
                    }
                };
        PlanningCatalogSnapshotService reader =
                new PlanningCatalogSnapshotService(repo, refs, json);
        java.util.concurrent.ExecutorService pool =
                java.util.concurrent.Executors.newFixedThreadPool(2);
        SpacePlanningModels.VisibilityPlanRequest r =
                new SpacePlanningModels.VisibilityPlanRequest();
        r.setObserverSatelliteIds(Collections.singletonList(88L));
        r.setTargetIds(Collections.singletonList(89L));
        try {
            java.util.concurrent.Future<?> writer =
                    pool.submit(
                            () ->
                                    new org.springframework.transaction.support.TransactionTemplate(
                                                    manager)
                                            .execute(
                                                    status -> {
                                                        jdbc.queryForObject(
                                                                "SELECT VERSION_ FROM ZG_CATALOG_STATE WHERE CATALOG_TYPE_='SATELLITE' FOR UPDATE",
                                                                Long.class);
                                                        jdbc.queryForObject(
                                                                "SELECT VERSION_ FROM ZG_CATALOG_STATE WHERE CATALOG_TYPE_='TARGET' FOR UPDATE",
                                                                Long.class);
                                                        jdbc.update(
                                                                "UPDATE ZG_XZ_MANAGE SET NAME_='新星',ROW_VERSION_=1 WHERE ID_=88");
                                                        half.countDown();
                                                        await(release);
                                                        jdbc.update(
                                                                "UPDATE ZG_XZ_MANAGE_TARGET SET NAME_='新目标',ROW_VERSION_=1 WHERE ID_=89");
                                                        jdbc.update(
                                                                "UPDATE ZG_CATALOG_STATE SET VERSION_=1 WHERE CATALOG_TYPE_ IN('SATELLITE','TARGET')");
                                                        return null;
                                                    }));
            await(half);
            java.util.concurrent.Future<PlanningInputSnapshot> captured =
                    pool.submit(() -> reader.visibility(r, null, null));
            await(captureEntered);
            release.countDown();
            writer.get(15, java.util.concurrent.TimeUnit.SECONDS);
            com.fasterxml.jackson.databind.JsonNode n =
                    json.readTree(captured.get(15, java.util.concurrent.TimeUnit.SECONDS).json());
            assertThat(n.path("satellites").get(0).path("name").asText()).isEqualTo("新星");
            assertThat(n.path("targets").get(0).path("name").asText()).isEqualTo("新目标");
            assertThat(n.path("catalogVersions").path("SATELLITE").asLong()).isEqualTo(1);
            assertThat(n.path("catalogVersions").path("TARGET").asLong()).isEqualTo(1);
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }

    static void await(java.util.concurrent.CountDownLatch l) {
        try {
            assertThat(l.await(10, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }

    @Test
    void downlinkCapturesStationCoordinatesAndDeepNestedRequest() {
        jdbc.update(
                "INSERT INTO ZG_XZ_MANAGE(ID_,CATALOG_KEY_,NAME_,MODEL_TYPE_) VALUES(77,'SAT-DOWN','下传星','KEPLER_6')");
        jdbc.update(
                "INSERT INTO ZG_STATION(ID_,CATALOG_KEY_,NAME_,LONGITUDE_,LATITUDE_,HEIGHT_) VALUES('ST-C05','STA-DOWN','原站点',100,30,50)");
        SpacePlanningModels.DownlinkPlanRequest r = new SpacePlanningModels.DownlinkPlanRequest();
        r.setSatelliteIds(new ArrayList<>(Collections.singletonList(77L)));
        SpacePlanningModels.StationConstraintRequest constraint =
                new SpacePlanningModels.StationConstraintRequest();
        constraint.setStationId("ST-C05");
        constraint.setMinElevationDeg(12.0);
        r.setStations(new ArrayList<>(Collections.singletonList(constraint)));
        PlanningInputSnapshot frozen = snapshots.downlink(r);
        String old = frozen.json();
        constraint.setMinElevationDeg(60.0);
        r.getSatelliteIds().clear();
        r.getStations().clear();
        jdbc.update(
                "UPDATE ZG_STATION SET NAME_='新站点',LONGITUDE_=120,DELETED_=1 WHERE ID_='ST-C05'");
        assertThat(frozen.json()).isEqualTo(old);
        assertThat(frozen.stations().get(0).getName()).isEqualTo("原站点");
        assertThat(frozen.stations().get(0).getLongitude().intValue()).isEqualTo(100);
        assertThat(frozen.downlinkRequest().getStations().get(0).getMinElevationDeg())
                .isEqualTo(12.0);
        assertThat(frozen.versionsJson()).contains("SATELLITE", "STATION").doesNotContain("TARGET");
    }

    @Test
    void entitySerializationFailureIsInfrastructureFailureAndNeverSaved() {
        jdbc.update(
                "INSERT INTO ZG_XZ_MANAGE(ID_,CATALOG_KEY_,NAME_,MODEL_TYPE_) VALUES(66,'SAT-JSON','编码星','KEPLER_6')");
        ObjectMapper broken =
                new ObjectMapper() {
                    @Override
                    public <T extends com.fasterxml.jackson.databind.JsonNode> T valueToTree(
                            Object value) {
                        if (value
                                instanceof
                                com.runisys.orbit.spacevisibility.infrastructure.space.persistence
                                        .entity.SatelliteEntity)
                            throw new IllegalArgumentException("secret codec");
                        return super.valueToTree(value);
                    }
                }.registerModule(new com.fasterxml.jackson.datatype.jsr310.JavaTimeModule());
        PlanningCatalogSnapshotService capture =
                new PlanningCatalogSnapshotService(
                        new com.runisys.orbit.spacevisibility.infrastructure.space.catalog
                                .CatalogWriteRepository(jdbc, manager, json),
                        refs,
                        broken);
        SpacePlanningModels.VisibilityPlanRequest r =
                new SpacePlanningModels.VisibilityPlanRequest();
        r.setObserverSatelliteIds(Collections.singletonList(66L));
        java.util.concurrent.atomic.AtomicInteger saves =
                new java.util.concurrent.atomic.AtomicInteger();
        assertThatThrownBy(() -> capture.visibility(r, null, n -> saves.incrementAndGet()))
                .hasMessage("任务输入快照保存失败");
        assertThat(saves).hasValue(0);
    }
}
