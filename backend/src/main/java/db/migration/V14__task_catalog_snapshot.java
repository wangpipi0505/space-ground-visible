package db.migration;

import java.sql.Statement;
import org.flywaydb.core.api.migration.*;

/** C05完整输入独立列，旧记录NULL明确表示无快照，不改变原请求/结果/选择格式。 */
public class V14__task_catalog_snapshot extends BaseJavaMigration {
    public void migrate(Context context) throws Exception {
        try (Statement s = context.getConnection().createStatement()) {
            s.execute(
                    "ALTER TABLE ZG_VISIBILITY_TASK_RESULT ADD COLUMN CATALOG_SNAPSHOT_JSON_ LONGTEXT");
            s.execute(
                    "ALTER TABLE ZG_VISIBILITY_TASK_RESULT ADD COLUMN CATALOG_VERSIONS_JSON_ LONGTEXT");
            s.execute(
                    "ALTER TABLE ZG_VISIBILITY_TASK_RESULT ADD COLUMN SNAPSHOT_SCHEMA_VERSION_ VARCHAR(16)");
        }
    }
}
