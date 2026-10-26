package com.runisys.orbit.spacevisibility.application.space.catalog;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.runisys.orbit.spacevisibility.application.space.catalog.CatalogModels.CatalogType;
import java.time.Instant;

/** 仅供内部可信边界构造的参数；actor单独传入，不在这些请求中自报身份。版本均必填且非负。 */
public final class CatalogWriteModels {
    private CatalogWriteModels() {}
    /** 提交确认、10..200字符原因、是否接受WARN、预览版本/目录基准及可选opaque幂等键。 */
    public static final class CommitRequest {
        public final String confirmText, reason, idempotencyKey;
        public final Boolean allowWarnings;
        public final Long expectedVersion, baseCatalogVersion;

        public CommitRequest(
                String confirmText,
                String reason,
                Boolean allowWarnings,
                Long expectedVersion,
                Long baseCatalogVersion,
                String idempotencyKey) {
            this.confirmText = confirmText;
            this.reason = reason;
            this.allowWarnings = allowWarnings;
            this.expectedVersion = expectedVersion;
            this.baseCatalogVersion = baseCatalogVersion;
            this.idempotencyKey = idempotencyKey;
        }
    }
    /** 原始三态补丁；半长轴仅接受semiMajorAxisKm公里，未提供保留，null显式清空。 */
    public static final class EditRequest {
        public final ObjectNode patch;
        public final Long expectedRowVersion;
        /** confirmText仅为内部兼容保留，编辑不校验/不要求额外口令。 */
        public final String reason, confirmText;

        public final Boolean allowWarnings;

        public EditRequest(
                ObjectNode patch,
                Long expectedRowVersion,
                String reason,
                String confirmText,
                Boolean allowWarnings) {
            this.patch = patch;
            this.expectedRowVersion = expectedRowVersion;
            this.reason = reason;
            this.confirmText = confirmText;
            this.allowWarnings = allowWarnings;
        }
    }
    /** 删除/恢复使用当前行版本；仅删除校验确认删除，恢复不要求额外口令，也不触发重导入校验。 */
    public static final class SingleChangeRequest {
        public final Long expectedRowVersion;
        public final String reason, confirmText;

        public SingleChangeRequest(Long expectedRowVersion, String reason, String confirmText) {
            this.expectedRowVersion = expectedRowVersion;
            this.reason = reason;
            this.confirmText = confirmText;
        }
    }
    /** 回滚只允许目录最近批次；两个版本均必填。 */
    public static final class RollbackRequest {
        public final Long expectedVersion, expectedCatalogVersion;
        public final String reason, confirmText;

        public RollbackRequest(
                Long expectedVersion,
                Long expectedCatalogVersion,
                String reason,
                String confirmText) {
            this.expectedVersion = expectedVersion;
            this.expectedCatalogVersion = expectedCatalogVersion;
            this.reason = reason;
            this.confirmText = confirmText;
        }
    }
    /** 分页默认1/50，最多200；state为ACTIVE/DELETED/ALL，其余筛选均按当前类型白名单检查。 */
    public static final class Query {
        public Integer pageNumber, pageSize;
        public String state, keyword, source, modelType, belong;
    }
    /** 审计筛选，时间为UTC Instant闭区间；type可空表示所有固定目录类型。 */
    public static final class ChangeQuery {
        public Integer pageNumber, pageSize;
        public CatalogType type;
        public String catalogKey, batchId, action, operatorId;
        public Instant from, to;
    }
}
