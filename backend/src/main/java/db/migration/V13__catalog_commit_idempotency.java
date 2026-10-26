package db.migration;

import java.sql.Statement;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

/** C04只增加提交幂等摘要及首次结果；opaque key不落库，上传幂等不变。 */
public class V13__catalog_commit_idempotency extends BaseJavaMigration {
    @Override
    public void migrate(Context context) throws Exception {
        try (Statement s = context.getConnection().createStatement()) {
            s.execute(
                    "ALTER TABLE ZG_CATALOG_IMPORT_BATCH ADD COLUMN COMMIT_IDEMPOTENCY_KEY_ CHAR(64)");
            s.execute(
                    "ALTER TABLE ZG_CATALOG_IMPORT_BATCH ADD COLUMN COMMIT_REQUEST_SHA256_ CHAR(64)");
            s.execute(
                    "ALTER TABLE ZG_CATALOG_IMPORT_BATCH ADD COLUMN COMMIT_RESULT_JSON_ LONGTEXT");
            s.execute(
                    "CREATE UNIQUE INDEX UK_CAT_COMMIT_IDEMPOTENCY ON ZG_CATALOG_IMPORT_BATCH(COMMIT_IDEMPOTENCY_KEY_)");
        }
    }
}
