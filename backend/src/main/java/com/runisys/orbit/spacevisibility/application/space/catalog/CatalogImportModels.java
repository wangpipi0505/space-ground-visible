package com.runisys.orbit.spacevisibility.application.space.catalog;

import static com.runisys.orbit.spacevisibility.application.space.catalog.CatalogModels.*;

/** C03 内部调用参数。Actor只由可信认证边界创建，不属于上传JSON。 */
public final class CatalogImportModels {
    private CatalogImportModels() {}
    /** 内部操作人，id精确区分大小写；服务入口校验长度及非空。 */
    public static final class Actor {
        public final String id, name;

        public Actor(String id, String name) {
            this.id = id;
            this.name = name;
        }
    }
    /** 原始上传参数；文件名仅展示和校验，key保持原始opaque字节语义，不trim。 */
    public static final class UploadRequest {
        public final String filename, defaultBelong, sourceNote, idempotencyKey;
        public final CatalogType type;
        public final FileFormat format;
        public final ImportMode mode;

        public UploadRequest(
                String filename,
                CatalogType type,
                FileFormat format,
                ImportMode mode,
                String defaultBelong,
                String sourceNote,
                String idempotencyKey) {
            this.filename = filename;
            this.type = type;
            this.format = format;
            this.mode = mode;
            this.defaultBelong = defaultBelong;
            this.sourceNote = sourceNote;
            this.idempotencyKey = idempotencyKey;
        }
    }
}
