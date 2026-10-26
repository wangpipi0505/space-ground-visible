package com.runisys.orbit.spacevisibility.application.space.catalog;

import static com.runisys.orbit.spacevisibility.application.space.catalog.CatalogModels.*;
import static com.runisys.orbit.spacevisibility.application.space.catalog.CatalogWriteModels.*;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.runisys.orbit.spacevisibility.infrastructure.space.catalog.CatalogWriteRepository;

/** 独立管理查询，旧ReferenceDataService保持原接口与查询行为。 */
public class CatalogReadService {
    private final CatalogWriteRepository repository;

    public CatalogReadService(CatalogWriteRepository r) {
        repository = r;
    }
    /** 默认活动记录，目录版本与记录在同一短事务内一致读取。 */
    public ObjectNode items(CatalogType type, Query query) {
        return repository.items(type, query == null ? new Query() : query);
    }
    /** includeDeleted明确控制回收项；缺失/不可见返回404。 */
    public ObjectNode item(CatalogType type, String key, boolean includeDeleted) {
        return repository.item(type, key, includeDeleted);
    }
    /** 只读追加审计，固定camelCase分页结果。 */
    public ObjectNode changes(ChangeQuery query) {
        return repository.changes(query == null ? new ChangeQuery() : query);
    }
}
