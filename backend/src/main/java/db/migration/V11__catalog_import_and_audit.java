package db.migration;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

/**
 * C01 目录元数据迁移。先在三表全部完成键和 V2 约束预检，再执行增量 DDL，
 * 防止 MySQL/H2 的隐式 DDL 提交使可预见的历史数据冲突留下半迁移结构。
 * 只读既有业务字段，保留轨道、载荷、SCID 和原 ID；所有 SQL 标识符均为本类固定值。
 */
public class V11__catalog_import_and_audit extends BaseJavaMigration {
    private static final String[] TABLES = {"ZG_XZ_MANAGE", "ZG_XZ_MANAGE_TARGET", "ZG_STATION"};
    private static final String[] PREFIXES = {"SAT", "TGT", "STA"};

    /** 仅支持已确定的 H2/MySQL 方言；其他数据库须先完成实际 DDL 验证，不能默认为 MySQL。 */
    @Override
    public void migrate(Context context) throws Exception {
        Connection connection = context.getConnection();
        String product = connection.getMetaData().getDatabaseProductName();
        boolean h2 = "H2".equalsIgnoreCase(product);
        if (!h2 && !"MySQL".equalsIgnoreCase(product)) {
            throw new SQLException("C01 尚未验证数据库方言：" + product);
        }
        List<Map<String, String>> historicalKeys = new ArrayList<Map<String, String>>();
        List<String> problems = new ArrayList<String>();
        for (int i = 0; i < TABLES.length; i++) {
            historicalKeys.add(preflightKeys(connection, TABLES[i], PREFIXES[i], problems));
            if (i < 2) {
                if (hasSingleColumnIndex(connection, TABLES[i], "NAME_", true)) {
                    problems.add(TABLES[i] + " 仍有 NAME_ 单列唯一索引，须先核对 V2");
                }
                if (!hasSingleColumnIndex(connection, TABLES[i], "SCID_", true)) {
                    problems.add(TABLES[i] + " 缺少 V2 的 SCID_ 单列唯一索引");
                }
            }
        }
        if (!problems.isEmpty()) {
            throw new SQLException("C01 历史目录预检失败（未执行增量 DDL）：" + problems);
        }
        for (int i = 0; i < TABLES.length; i++) {
            migrateCatalog(connection, TABLES[i], PREFIXES[i], historicalKeys.get(i), h2);
        }
        createAuxiliaryTables(connection, h2);
    }

    /**
     * 返回 ID 到最终键的映射。OBJECT_ID 两端空白只在生成键时去除，不修改原字段；
     * 空白视为缺失，SCID 永不替代 NORAD。重复键记录全部 ID，不丢弃或合并记录。
     */
    private Map<String, String> preflightKeys(Connection connection, String table, String prefix,
            List<String> problems) throws SQLException {
        Map<String, String> keys = new LinkedHashMap<String, String>();
        Map<String, List<String>> idsByKey = new LinkedHashMap<String, List<String>>();
        String columns = "STA".equals(prefix) ? "ID_" : "ID_,NORAD_CAT_ID_,OBJECT_ID_";
        try (Statement statement = connection.createStatement();
                ResultSet rows = statement.executeQuery("SELECT " + columns + " FROM " + table + " ORDER BY ID_")) {
            while (rows.next()) {
                String id = rows.getString("ID_");
                String key;
                if ("STA".equals(prefix)) {
                    key = "STA-" + id;
                } else {
                    Object norad = rows.getObject("NORAD_CAT_ID_");
                    String objectId = rows.getString("OBJECT_ID_");
                    objectId = objectId == null ? "" : objectId.trim();
                    key = norad != null ? prefix + "-" + norad
                            : !objectId.isEmpty() ? prefix + "-OBJ-" + objectId : prefix + "-LEGACY-" + id;
                }
                if (key.length() > 128 || !key.matches("[A-Za-z0-9._:-]+")) {
                    problems.add(table + " 非法 catalogKey=" + key + " ID=" + id + "（长度须≤128，字符集 A-Za-z0-9._:-）");
                }
                keys.put(id, key);
                if (!idsByKey.containsKey(key)) {
                    idsByKey.put(key, new ArrayList<String>());
                }
                idsByKey.get(key).add(id);
            }
        }
        for (Map.Entry<String, List<String>> entry : idsByKey.entrySet()) {
            if (entry.getValue().size() > 1) {
                problems.add(table + " 重复 catalogKey=" + entry.getKey() + " IDs=" + entry.getValue());
            }
        }
        return keys;
    }

    /** 加列后只回填本次元数据，再收紧键与版本约束；修改人沿用原 UPDATE_BY_。 */
    private void migrateCatalog(Connection connection, String table, String prefix, Map<String, String> keys,
            boolean h2) throws SQLException {
        String[] columns = {"CATALOG_KEY_ " + keyType(h2), "SOURCE_ VARCHAR(32) DEFAULT 'LEGACY'",
                "SOURCE_BATCH_ID_ VARCHAR(64)", "ROW_VERSION_ BIGINT DEFAULT 0", "DELETED_ TINYINT DEFAULT 0",
                "DELETED_AT_ DATETIME(3)", "DELETED_BY_ VARCHAR(64)", "DELETE_REASON_ VARCHAR(512)"};
        for (String column : columns) {
            execute(connection, "ALTER TABLE " + table + " ADD COLUMN " + column);
        }
        try (PreparedStatement statement = connection.prepareStatement("UPDATE " + table + " SET CATALOG_KEY_=? WHERE ID_=?")) {
            for (Map.Entry<String, String> entry : keys.entrySet()) {
                statement.setString(1, entry.getValue());
                statement.setString(2, entry.getKey());
                statement.addBatch();
            }
            statement.executeBatch();
        }
        execute(connection, "UPDATE " + table + " SET SOURCE_='LEGACY',ROW_VERSION_=0,DELETED_=0");
        execute(connection, "CREATE UNIQUE INDEX UK_CAT_" + prefix + "_KEY ON " + table + " (CATALOG_KEY_)");
        String[] nonNull = {"CATALOG_KEY_ " + keyType(h2) + " NOT NULL", "ROW_VERSION_ BIGINT NOT NULL DEFAULT 0", "DELETED_ TINYINT NOT NULL DEFAULT 0"};
        for (String definition : nonNull) {
            execute(connection, "ALTER TABLE " + table + (h2 ? " ALTER COLUMN " + definition.split(" ")[0] + " SET NOT NULL"
                    : " MODIFY COLUMN " + definition));
        }
        if (!hasSingleColumnIndex(connection, table, "NAME_", false)) {
            execute(connection, "CREATE INDEX IDX_CAT_" + prefix + "_NAME ON " + table + " (NAME_)");
        }
        execute(connection, "CREATE INDEX IDX_CAT_" + prefix + "_BATCH ON " + table + " (SOURCE_BATCH_ID_)");
        execute(connection, "CREATE INDEX IDX_CAT_" + prefix + "_DELETED ON " + table + " (DELETED_)");
    }

    /** 四张辅助表只提供持久化结构，上传、校验、事务锁及版本递增由后续事项实现。 */
    private void createAuxiliaryTables(Connection connection, boolean h2) throws SQLException {
        execute(connection, "CREATE TABLE ZG_CATALOG_IMPORT_BATCH ("
                + "ID_ VARCHAR(64) NOT NULL PRIMARY KEY,CATALOG_TYPE_ VARCHAR(32) NOT NULL,"
                + "FILE_FORMAT_ VARCHAR(16) NOT NULL,MODE_ VARCHAR(16) NOT NULL DEFAULT 'UPSERT',"
                + "FILE_NAME_ VARCHAR(255),FILE_SHA256_ CHAR(64),FILE_SIZE_ BIGINT,DEFAULT_BELONG_ VARCHAR(50),"
                + "STATUS_ VARCHAR(32) NOT NULL,TOTAL_ROWS_ INT NOT NULL DEFAULT 0,VALID_ROWS_ INT NOT NULL DEFAULT 0,"
                + "ERROR_ROWS_ INT NOT NULL DEFAULT 0,WARN_ROWS_ INT NOT NULL DEFAULT 0,INSERT_ROWS_ INT NOT NULL DEFAULT 0,"
                + "UPDATE_ROWS_ INT NOT NULL DEFAULT 0,UNCHANGED_ROWS_ INT NOT NULL DEFAULT 0,DELETE_ROWS_ INT NOT NULL DEFAULT 0,"
                + "VERSION_ BIGINT NOT NULL DEFAULT 0,BASE_CATALOG_VERSION_ BIGINT,COMMITTED_CATALOG_VERSION_ BIGINT,"
                + "ROLLBACK_OF_ VARCHAR(64),SNAPSHOT_URI_ VARCHAR(512),SNAPSHOT_SHA256_ CHAR(64),"
                + "OPERATOR_ID_ VARCHAR(64) NOT NULL,OPERATOR_NAME_ VARCHAR(128),CONFIRM_TEXT_ VARCHAR(64),"
                + "COMMIT_REASON_ VARCHAR(512),ERROR_MESSAGE_ VARCHAR(1024),CREATED_AT_ DATETIME(3) NOT NULL,"
                + "VALIDATED_AT_ DATETIME(3),COMMITTED_AT_ DATETIME(3),ROLLED_BACK_AT_ DATETIME(3))");
        execute(connection, "CREATE INDEX IDX_CAT_IMPORT_SHA ON ZG_CATALOG_IMPORT_BATCH (CATALOG_TYPE_,FILE_SHA256_,FILE_SIZE_)");
        execute(connection, "CREATE INDEX IDX_CAT_IMPORT_STATUS ON ZG_CATALOG_IMPORT_BATCH (STATUS_)");
        execute(connection, "CREATE INDEX IDX_CAT_IMPORT_CREATED ON ZG_CATALOG_IMPORT_BATCH (CREATED_AT_)");
        execute(connection, "CREATE TABLE ZG_CATALOG_IMPORT_ROW (ID_ BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,"
                + "BATCH_ID_ VARCHAR(64) NOT NULL,ROW_NO_ INT NOT NULL,CATALOG_KEY_ " + keyType(h2) + ",ACTION_ VARCHAR(16) NOT NULL,"
                + "STATUS_ VARCHAR(16) NOT NULL,BASE_ROW_VERSION_ BIGINT,ROW_VERSION_BEFORE_ BIGINT,ROW_VERSION_AFTER_ BIGINT,"
                + "RAW_JSON_ LONGTEXT,NORMALIZED_JSON_ LONGTEXT,BEFORE_JSON_ LONGTEXT,AFTER_JSON_ LONGTEXT,ERRORS_JSON_ LONGTEXT)");
        execute(connection, "CREATE UNIQUE INDEX UK_CAT_IMPORT_ROW ON ZG_CATALOG_IMPORT_ROW (BATCH_ID_,ROW_NO_)");
        execute(connection, "CREATE INDEX IDX_CAT_IMPORT_ROW_KEY ON ZG_CATALOG_IMPORT_ROW (BATCH_ID_,CATALOG_KEY_)");
        execute(connection, "CREATE INDEX IDX_CAT_IMPORT_ROW_STATUS ON ZG_CATALOG_IMPORT_ROW (BATCH_ID_,STATUS_)");
        execute(connection, "CREATE TABLE ZG_CATALOG_CHANGE_LOG (ID_ BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,"
                + "CATALOG_TYPE_ VARCHAR(32) NOT NULL,CATALOG_KEY_ " + keyType(h2) + " NOT NULL,ACTION_ VARCHAR(16) NOT NULL,"
                + "BATCH_ID_ VARCHAR(64),BEFORE_JSON_ LONGTEXT,AFTER_JSON_ LONGTEXT,CHANGED_FIELDS_ VARCHAR(1024),"
                + "OPERATOR_ID_ VARCHAR(64) NOT NULL,OPERATOR_NAME_ VARCHAR(128),REASON_ VARCHAR(512),CREATED_AT_ DATETIME(3) NOT NULL)");
        execute(connection, "CREATE INDEX IDX_CAT_CHANGE_KEY ON ZG_CATALOG_CHANGE_LOG (CATALOG_TYPE_,CATALOG_KEY_,CREATED_AT_)");
        execute(connection, "CREATE INDEX IDX_CAT_CHANGE_BATCH ON ZG_CATALOG_CHANGE_LOG (BATCH_ID_)");
        execute(connection, "CREATE TABLE ZG_CATALOG_STATE (CATALOG_TYPE_ VARCHAR(32) NOT NULL PRIMARY KEY,"
                + "VERSION_ BIGINT NOT NULL DEFAULT 0,UPDATED_AT_ DATETIME(3) NOT NULL)");
        execute(connection, "INSERT INTO ZG_CATALOG_STATE (CATALOG_TYPE_,VERSION_,UPDATED_AT_) VALUES "
                + "('SATELLITE',0,CURRENT_TIMESTAMP),('TARGET',0,CURRENT_TIMESTAMP),('STATION',0,CURRENT_TIMESTAMP)");
    }

    /** 通过真实表名/模式读取元数据，兼容 H2 DATABASE_TO_LOWER 与 MySQL 表名大小写配置。 */
    private boolean hasSingleColumnIndex(Connection connection, String table, String column, boolean uniqueOnly)
            throws SQLException {
        String actual = table;
        String schema = null;
        try (ResultSet tables = connection.getMetaData().getTables(connection.getCatalog(), null, "%", null)) {
            while (tables.next()) {
                if (table.equalsIgnoreCase(tables.getString("TABLE_NAME"))) {
                    actual = tables.getString("TABLE_NAME"); schema = tables.getString("TABLE_SCHEM"); break;
                }
            }
        }
        Map<String, List<String>> indexes = new LinkedHashMap<String, List<String>>();
        try (ResultSet rows = connection.getMetaData().getIndexInfo(connection.getCatalog(), schema, actual, uniqueOnly, false)) {
            while (rows.next()) {
                String name = rows.getString("INDEX_NAME");
                String indexedColumn = rows.getString("COLUMN_NAME");
                if (name == null || indexedColumn == null || (uniqueOnly && rows.getBoolean("NON_UNIQUE"))) { continue; }
                if (!indexes.containsKey(name)) { indexes.put(name, new ArrayList<String>()); }
                indexes.get(name).add(indexedColumn);
            }
        }
        for (List<String> columns : indexes.values()) {
            if (columns.size() == 1 && column.equalsIgnoreCase(columns.get(0))) { return true; }
        }
        return false;
    }

    private void execute(Connection connection, String sql) throws SQLException {
        try (Statement statement = connection.createStatement()) { statement.execute(sql); }
    }

    /**
     * 稳定键仅允许 ASCII，并按字符精确区分大小写。显式覆盖库默认 CI 排序，
     * 使 Java 预检与唯一索引一致；H2 的显式类型也防止 IGNORECASE 配置隐式改写 VARCHAR。
     * MySQL MODIFY COLUMN 时必须继续带上字符集/排序规则，否则可能退回表默认值。
     */
    private String keyType(boolean h2) {
        return h2 ? "VARCHAR_CASESENSITIVE(128)" : "VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin";
    }
}
