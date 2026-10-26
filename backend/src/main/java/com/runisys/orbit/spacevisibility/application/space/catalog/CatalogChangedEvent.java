package com.runisys.orbit.spacevisibility.application.space.catalog;

import com.runisys.orbit.spacevisibility.application.space.catalog.CatalogModels.CatalogType;

/** 仅在数据库提交成功后同步发布；不创建缓存、线程或异步执行器。 */
public final class CatalogChangedEvent {
    public final CatalogType catalogType;
    public final long catalogVersion;
    public final String batchId;

    public CatalogChangedEvent(CatalogType type, long version, String id) {
        catalogType = type;
        catalogVersion = version;
        batchId = id;
    }
}
