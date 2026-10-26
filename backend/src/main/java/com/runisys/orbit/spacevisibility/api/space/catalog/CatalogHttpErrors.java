package com.runisys.orbit.spacevisibility.api.space.catalog;

import com.runisys.orbit.spacevisibility.application.space.catalog.CatalogModels.CatalogException;
import java.util.*;

/** 新目录边界统一安全错误；只带受控业务信息和至多20个稳定冲突键，不暴露底层异常。 */
final class CatalogHttpErrors {
    private CatalogHttpErrors() {}

    static Map<String, Object> body(CatalogException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", e.getCode());
        body.put("error", e.getMessage());
        body.put("requestId", UUID.randomUUID().toString());
        if (!e.getConflictKeys().isEmpty()) body.put("conflictKeys", e.getConflictKeys());
        return body;
    }
}
