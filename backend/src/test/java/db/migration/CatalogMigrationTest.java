package db.migration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.runisys.orbit.spacevisibility.SpaceTargetVisibleApplication;
import com.runisys.orbit.spacevisibility.infrastructure.space.persistence.DemoDataInitializer;
import com.runisys.orbit.spacevisibility.infrastructure.space.persistence.entity.SatelliteEntity;
import com.runisys.orbit.spacevisibility.infrastructure.space.persistence.entity.TargetEntity;
import com.runisys.orbit.spacevisibility.infrastructure.space.persistence.entity.StationEntity;
import com.runisys.orbit.spacevisibility.infrastructure.space.persistence.mapper.SatelliteMapper;
import com.runisys.orbit.spacevisibility.infrastructure.space.persistence.mapper.TargetMapper;
import com.runisys.orbit.spacevisibility.infrastructure.space.persistence.mapper.StationMapper;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** C01 隔离回归：历史回填只改变元数据；冲突在任何增量 DDL 前拒绝，旧内部写入仍可执行。 */
@SpringBootTest(classes = SpaceTargetVisibleApplication.class)
class CatalogMigrationTest {
    @Autowired private SatelliteMapper satellites;
    @Autowired private TargetMapper targets;
    @Autowired private StationMapper stations;
    @Autowired private JdbcTemplate applicationJdbc;
    @Autowired private ObjectMapper json;

    @Test
    void migratesEmptyDatabaseThroughElevenVersionsAndInitializesState() {
        Database db = database();
        assertThat(db.flyway().migrate().migrationsExecuted).isEqualTo(11);
        assertThat(db.jdbc.queryForList("SELECT CATALOG_TYPE_ FROM ZG_CATALOG_STATE ORDER BY CATALOG_TYPE_", String.class))
                .containsExactly("SATELLITE", "STATION", "TARGET");
        assertThat(db.jdbc.queryForList("SELECT VERSION_ FROM ZG_CATALOG_STATE", Long.class)).containsOnly(0L);
        for (String table : tables()) {
            String id = table.equals("ZG_STATION") ? "'station-default'" : "1";
            String required = table.equals("ZG_STATION") ? "" : ",MODEL_TYPE_";
            String values = table.equals("ZG_STATION") ? "" : ",'KEPLER_6'";
            db.jdbc.update("INSERT INTO " + table + " (ID_,NAME_,CATALOG_KEY_" + required + ") VALUES (" + id + ",'同名','key-default'" + values + ")");
            assertThat(db.jdbc.queryForObject("SELECT ROW_VERSION_ FROM " + table, Long.class)).isZero();
            assertThat(db.jdbc.queryForObject("SELECT DELETED_ FROM " + table, Integer.class)).isZero();
            assertThat(db.jdbc.queryForObject("SELECT SOURCE_ FROM " + table, String.class)).isEqualTo("LEGACY");
            assertThatThrownBy(() -> db.jdbc.update("UPDATE " + table + " SET CATALOG_KEY_=NULL"))
                    .isInstanceOf(DataIntegrityViolationException.class);
            assertThatThrownBy(() -> db.jdbc.update("UPDATE " + table + " SET ROW_VERSION_=NULL"))
                    .isInstanceOf(DataIntegrityViolationException.class);
            assertThatThrownBy(() -> db.jdbc.update("UPDATE " + table + " SET DELETED_=NULL"))
                    .isInstanceOf(DataIntegrityViolationException.class);
        }
        assertThat(db.flyway().migrate().migrationsExecuted).isZero();
        assertThat(db.jdbc.queryForObject("SELECT COUNT(*) FROM ZG_CATALOG_STATE", Integer.class)).isEqualTo(3);
    }

    @Test
    void backfillsStableKeysWithoutChangingHistoricalBusinessValues() {
        Database db = legacyDatabase();
        db.jdbc.update("INSERT INTO ZG_XZ_MANAGE (ID_,NAME_,MODEL_TYPE_,NORAD_CAT_ID_,SCID_,A_,FIRST_ORBIT_,PAYLOAD_JSON_) VALUES (11,'同名','KEPLER_6',25544,101,7000000.123456,'轨道原文',? FORMAT JSON)", "{\"distance\":[100000,8000000]}");
        db.jdbc.update("INSERT INTO ZG_XZ_MANAGE (ID_,NAME_,MODEL_TYPE_,OBJECT_ID_,SCID_) VALUES (12,'同名','KEPLER_6','1998-067A',102)");
        db.jdbc.update("INSERT INTO ZG_XZ_MANAGE (ID_,NAME_,MODEL_TYPE_,OBJECT_ID_,SCID_) VALUES (13,'同名','KEPLER_6','   ',103)");
        db.jdbc.update("INSERT INTO ZG_XZ_MANAGE_TARGET (ID_,NAME_,MODEL_TYPE_,NORAD_CAT_ID_,BELONG_) VALUES (21,'目标','KEPLER_6',99,'原归属')");
        db.jdbc.update("INSERT INTO ZG_XZ_MANAGE_TARGET (ID_,NAME_,MODEL_TYPE_,OBJECT_ID_) VALUES (22,'目标','KEPLER_6','  2001-001A  ')");
        db.jdbc.update("INSERT INTO ZG_XZ_MANAGE_TARGET (ID_,NAME_,MODEL_TYPE_,OBJECT_ID_) VALUES (23,'目标','KEPLER_6','\t')");
        db.jdbc.update("INSERT INTO ZG_STATION (ID_,NAME_,LONGITUDE_) VALUES ('old:station-1','原站点',123.123456)");
        List<Map<String, Object>> satelliteBefore = db.jdbc.queryForList("SELECT ID_,NAME_,MODEL_TYPE_,NORAD_CAT_ID_,OBJECT_ID_,SCID_,A_,FIRST_ORBIT_,PAYLOAD_JSON_ FROM ZG_XZ_MANAGE ORDER BY ID_");
        List<Map<String, Object>> targetBefore = db.jdbc.queryForList("SELECT ID_,NAME_,OBJECT_ID_,BELONG_ FROM ZG_XZ_MANAGE_TARGET ORDER BY ID_");
        List<Map<String, Object>> stationBefore = db.jdbc.queryForList("SELECT ID_,NAME_,LONGITUDE_ FROM ZG_STATION");
        assertThat(db.flyway().migrate().migrationsExecuted).isEqualTo(1);
        assertThat(db.jdbc.queryForList("SELECT CATALOG_KEY_ FROM ZG_XZ_MANAGE ORDER BY ID_", String.class))
                .containsExactly("SAT-25544", "SAT-OBJ-1998-067A", "SAT-LEGACY-13");
        assertThat(db.jdbc.queryForList("SELECT CATALOG_KEY_ FROM ZG_XZ_MANAGE_TARGET ORDER BY ID_", String.class))
                .containsExactly("TGT-99", "TGT-OBJ-2001-001A", "TGT-LEGACY-23");
        assertThat(db.jdbc.queryForObject("SELECT CATALOG_KEY_ FROM ZG_STATION", String.class)).isEqualTo("STA-old:station-1");
        assertThat(db.jdbc.queryForList("SELECT ID_,NAME_,MODEL_TYPE_,NORAD_CAT_ID_,OBJECT_ID_,SCID_,A_,FIRST_ORBIT_,PAYLOAD_JSON_ FROM ZG_XZ_MANAGE ORDER BY ID_"))
                .usingRecursiveComparison().isEqualTo(satelliteBefore);
        assertThat(db.jdbc.queryForList("SELECT ID_,NAME_,OBJECT_ID_,BELONG_ FROM ZG_XZ_MANAGE_TARGET ORDER BY ID_"))
                .isEqualTo(targetBefore);
        assertThat(db.jdbc.queryForList("SELECT ID_,NAME_,LONGITUDE_ FROM ZG_STATION")).isEqualTo(stationBefore);
        assertThatThrownBy(() -> db.jdbc.update("INSERT INTO ZG_XZ_MANAGE (NAME_,MODEL_TYPE_,SCID_,CATALOG_KEY_) VALUES ('同名','KEPLER_6',101,'SAT-new')"))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> db.jdbc.update("INSERT INTO ZG_XZ_MANAGE (NAME_,MODEL_TYPE_,SCID_,CATALOG_KEY_) VALUES ('同名','KEPLER_6',104,'SAT-25544')"))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(db.flyway().migrate().migrationsExecuted).isZero();
    }

    @Test
    void rejectsDuplicateHistoricalKeysBeforeDdlAndPreservesRows() {
        for (String table : new String[] {"ZG_XZ_MANAGE", "ZG_XZ_MANAGE_TARGET"}) {
            Database db = legacyDatabase();
            db.jdbc.update("INSERT INTO " + table + " (ID_,NAME_,MODEL_TYPE_,NORAD_CAT_ID_,SCID_) VALUES (41,'同名','KEPLER_6',123,1),(42,'同名','KEPLER_6',123,2)");
            String prefix = table.equals("ZG_XZ_MANAGE") ? "SAT-123" : "TGT-123";
            assertThatThrownBy(() -> db.flyway().migrate()).hasStackTraceContaining(table)
                    .hasStackTraceContaining(prefix).hasStackTraceContaining("41").hasStackTraceContaining("42");
            assertThat(db.jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class)).isEqualTo(2);
            assertThat(db.jdbc.queryForObject("SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_NAME='ZG_XZ_MANAGE' AND COLUMN_NAME='CATALOG_KEY_'", Integer.class)).isZero();
        }
    }

    @Test
    void preservesCharacterExactKeysUnderCaseInsensitiveDatabaseDefaults() {
        // H2 的 IGNORECASE 模拟部署库默认不区分大小写；稳定业务键须显式保留字符精确语义。
        Database db = new Database(database().url + ";IGNORECASE=TRUE");
        Flyway.configure().dataSource(db.url, "sa", "").target("10").load().migrate();
        db.jdbc.update("INSERT INTO ZG_XZ_MANAGE (ID_,NAME_,MODEL_TYPE_,OBJECT_ID_) VALUES (61,'同名','KEPLER_6','CaseA'),(62,'同名','KEPLER_6','casea')");
        assertThat(db.flyway().migrate().migrationsExecuted).isEqualTo(1);
        assertThat(db.jdbc.queryForList("SELECT CATALOG_KEY_ FROM ZG_XZ_MANAGE ORDER BY ID_", String.class))
                .containsExactly("SAT-OBJ-CaseA", "SAT-OBJ-casea");
        assertThat(db.jdbc.queryForObject("SELECT COUNT(*) FROM ZG_XZ_MANAGE WHERE CATALOG_KEY_='SAT-OBJ-CaseA'", Integer.class)).isEqualTo(1);
    }

    @Test
    void rejectsInvalidAndOversizeHistoricalKeysWithLocation() {
        for (String value : new String[] {"bad/object", repeat('A', 122)}) {
            Database db = legacyDatabase();
            // 正常 V3 列宽已限制为 64；模拟历史人工扩列后脏值，确认迁移仍独立校验最终键长。
            db.jdbc.execute("ALTER TABLE ZG_XZ_MANAGE_TARGET ALTER COLUMN OBJECT_ID_ VARCHAR(256)");
            db.jdbc.update("INSERT INTO ZG_XZ_MANAGE_TARGET (ID_,NAME_,MODEL_TYPE_,OBJECT_ID_) VALUES (51,'目标','KEPLER_6',?)", value);
            assertThatThrownBy(() -> db.flyway().migrate()).hasStackTraceContaining("ZG_XZ_MANAGE_TARGET")
                    .hasStackTraceContaining("TGT-OBJ-" + value).hasStackTraceContaining("51");
        }
        Database db = legacyDatabase();
        db.jdbc.update("INSERT INTO ZG_STATION (ID_,NAME_) VALUES ('bad station','站点')");
        assertThatThrownBy(() -> db.flyway().migrate()).hasStackTraceContaining("ZG_STATION").hasStackTraceContaining("STA-bad station");
    }

    @Test
    void storesUploadRowsAuditAndSystemRollbackWithoutFabricatedFile() {
        Database db = database();
        db.flyway().migrate();
        db.jdbc.update("INSERT INTO ZG_CATALOG_IMPORT_BATCH (ID_,CATALOG_TYPE_,FILE_FORMAT_,FILE_NAME_,FILE_SHA256_,FILE_SIZE_,STATUS_,OPERATOR_ID_,CREATED_AT_) VALUES ('upload','SATELLITE','CSV','source.csv',?,123,'UPLOADED','tester',CURRENT_TIMESTAMP)", repeat('a', 64));
        db.jdbc.update("INSERT INTO ZG_CATALOG_IMPORT_BATCH (ID_,CATALOG_TYPE_,FILE_FORMAT_,MODE_,STATUS_,ROLLBACK_OF_,OPERATOR_ID_,CREATED_AT_) VALUES ('reverse','SATELLITE','SYSTEM','SYSTEM','COMMITTED','upload','tester',CURRENT_TIMESTAMP)");
        db.jdbc.update("INSERT INTO ZG_CATALOG_IMPORT_ROW (BATCH_ID_,ROW_NO_,CATALOG_KEY_,ACTION_,STATUS_,RAW_JSON_,NORMALIZED_JSON_,BEFORE_JSON_,AFTER_JSON_,ERRORS_JSON_,BASE_ROW_VERSION_,ROW_VERSION_BEFORE_,ROW_VERSION_AFTER_) VALUES ('upload',1,'SAT-1','INSERT','VALID','{}','{}',NULL,'{}','[]',NULL,NULL,1)");
        db.jdbc.update("INSERT INTO ZG_CATALOG_IMPORT_ROW (BATCH_ID_,ROW_NO_,CATALOG_KEY_,ACTION_,STATUS_,BEFORE_JSON_,AFTER_JSON_,ROW_VERSION_BEFORE_,ROW_VERSION_AFTER_) VALUES ('reverse',1,'SAT-1','DELETE','VALID','{}','{}',1,2)");
        db.jdbc.update("INSERT INTO ZG_CATALOG_CHANGE_LOG (CATALOG_TYPE_,CATALOG_KEY_,ACTION_,BATCH_ID_,BEFORE_JSON_,AFTER_JSON_,OPERATOR_ID_,CREATED_AT_) VALUES ('SATELLITE','SAT-1','DELETE','reverse','{}','{}','tester',CURRENT_TIMESTAMP)");
        assertThat(db.jdbc.queryForMap("SELECT FILE_NAME_,FILE_SHA256_,FILE_SIZE_ FROM ZG_CATALOG_IMPORT_BATCH WHERE ID_='reverse'").values()).containsOnlyNulls();
        assertThat(db.jdbc.queryForObject("SELECT MODE_ FROM ZG_CATALOG_IMPORT_BATCH WHERE ID_='upload'", String.class)).isEqualTo("UPSERT");
        assertThatThrownBy(() -> db.jdbc.update("INSERT INTO ZG_CATALOG_IMPORT_ROW (BATCH_ID_,ROW_NO_,ACTION_,STATUS_) VALUES ('upload',1,'INSERT','VALID')"))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void fillsOnlyInternalMapperInsertKeysAndKeepsOldJsonContract() throws Exception {
        SatelliteEntity satellite = new SatelliteEntity();
        satellite.setName("C01兼容"); satellite.setModelType("KEPLER_6"); satellite.setNoradCatId(99101L); satellite.setObjectId("LOWER-PRIORITY");
        satellites.insert(satellite);
        assertThat(key("ZG_XZ_MANAGE", satellite.getId())).isEqualTo("SAT-99101");
        satellite.setNoradCatId(99102L); satellites.updateById(satellite);
        assertThat(key("ZG_XZ_MANAGE", satellite.getId())).isEqualTo("SAT-99101");
        TargetEntity target = new TargetEntity();
        target.setName("C01兼容"); target.setModelType("KEPLER_6"); target.setObjectId(" 2026-001A "); targets.insert(target);
        assertThat(key("ZG_XZ_MANAGE_TARGET", target.getId())).isEqualTo("TGT-OBJ-2026-001A");
        SatelliteEntity legacy = new SatelliteEntity();
        legacy.setName("C01兼容"); legacy.setModelType("KEPLER_6"); legacy.setScid(919191L); satellites.insert(legacy);
        assertThat(key("ZG_XZ_MANAGE", legacy.getId())).matches("SAT-LEGACY-[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}");
        TargetEntity knownId = json.readValue("{\"id\":80000000001,\"name\":\"C01旧ID\",\"modelType\":\"KEPLER_6\",\"objectId\":\"  \",\"catalogKey\":\"client-must-not-set\"}", TargetEntity.class);
        targets.insert(knownId);
        assertThat(key("ZG_XZ_MANAGE_TARGET", knownId.getId())).isEqualTo("TGT-LEGACY-80000000001");
        StationEntity station = new StationEntity(); station.setId("c01-station"); station.setName("C01站点"); stations.insert(station);
        assertThat(key("ZG_STATION", station.getId())).isEqualTo("STA-c01-station");
        for (Object entity : new Object[] {satellite, target, legacy, station}) {
            assertThat(json.writeValueAsString(entity)).doesNotContain("catalogKey", "rowVersion", "deleted");
        }
        satellites.deleteById(satellite.getId()); satellites.deleteById(legacy.getId());
        targets.deleteById(target.getId()); targets.deleteById(knownId.getId()); stations.deleteById(station.getId());
    }

    @Test
    void initializesDemoAgainstFullyMigratedDatabaseAndPreservesEdits() {
        Database db = database(); db.flyway().migrate();
        DemoDataInitializer initializer = new DemoDataInitializer(db.jdbc); initializer.run(null);
        assertThat(db.jdbc.queryForObject("SELECT CATALOG_KEY_ FROM ZG_XZ_MANAGE", String.class)).isEqualTo("SAT-LEGACY-1");
        assertThat(db.jdbc.queryForObject("SELECT CATALOG_KEY_ FROM ZG_XZ_MANAGE_TARGET", String.class)).isEqualTo("TGT-LEGACY-2");
        assertThat(db.jdbc.queryForObject("SELECT CATALOG_KEY_ FROM ZG_STATION", String.class)).isEqualTo("STA-DEMO-STATION");
        db.jdbc.update("UPDATE ZG_XZ_MANAGE SET NAME_='保留编辑'"); initializer.run(null);
        assertThat(db.jdbc.queryForObject("SELECT NAME_ FROM ZG_XZ_MANAGE", String.class)).isEqualTo("保留编辑");
    }

    private String key(String table, Object id) {
        return applicationJdbc.queryForObject("SELECT CATALOG_KEY_ FROM " + table + " WHERE ID_=?", String.class, id);
    }

    private static String[] tables() { return new String[] {"ZG_XZ_MANAGE", "ZG_XZ_MANAGE_TARGET", "ZG_STATION"}; }
    private static String repeat(char c, int n) { return new String(new char[n]).replace('\0', c); }
    private static Database database() { return new Database("jdbc:h2:mem:c01_" + UUID.randomUUID().toString().replace("-", "") + ";MODE=MySQL;DB_CLOSE_DELAY=-1"); }
    private static Database legacyDatabase() {
        Database db = database(); Flyway.configure().dataSource(db.url, "sa", "").target("10").load().migrate(); return db;
    }

    /** 每个迁移场景独占随机命名内存库，无文件、网络服务或部署 storage 依赖。 */
    private static final class Database {
        private final String url;
        private final JdbcTemplate jdbc;
        private Database(String url) { this.url = url; this.jdbc = new JdbcTemplate(new DriverManagerDataSource(url, "sa", "")); }
        private Flyway flyway() { return Flyway.configure().dataSource(url, "sa", "").target("11").load(); }
    }
}
