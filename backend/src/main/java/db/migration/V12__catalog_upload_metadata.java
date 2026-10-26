package db.migration;

import java.sql.Statement;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

/** C03 上传指纹与文件问题。scope摘要仅含ASCII十六进制，避免数据库CI排序折叠身份或原始opaque键。 */
public class V12__catalog_upload_metadata extends BaseJavaMigration {
    @Override
    public void migrate(Context context) throws Exception {
        try (Statement statement = context.getConnection().createStatement()) {
            statement.execute(
                    "ALTER TABLE ZG_CATALOG_IMPORT_BATCH ADD COLUMN IDEMPOTENCY_KEY_ VARCHAR(128)");
            statement.execute(
                    "ALTER TABLE ZG_CATALOG_IMPORT_BATCH ADD COLUMN REQUEST_SHA256_ CHAR(64)");
            statement.execute(
                    "ALTER TABLE ZG_CATALOG_IMPORT_BATCH ADD COLUMN SOURCE_NOTE_ VARCHAR(512)");
            statement.execute(
                    "ALTER TABLE ZG_CATALOG_IMPORT_BATCH ADD COLUMN ISSUES_JSON_ LONGTEXT");
            statement.execute(
                    "CREATE UNIQUE INDEX UK_CAT_IMPORT_IDEMPOTENCY ON ZG_CATALOG_IMPORT_BATCH(IDEMPOTENCY_KEY_)");
        }
    }
}
