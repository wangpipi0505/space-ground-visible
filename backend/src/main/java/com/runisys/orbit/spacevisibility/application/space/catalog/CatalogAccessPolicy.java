package com.runisys.orbit.spacevisibility.application.space.catalog;

import com.runisys.orbit.spacevisibility.application.space.catalog.CatalogImportModels.Actor;
import com.runisys.orbit.spacevisibility.application.space.catalog.CatalogModels.CatalogException;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/** 本期仅提供显式授权的单一demo身份；不从HTTP头、Cookie或请求JSON获取身份和权限。生产写入始终关闭。 */
@Component
public class CatalogAccessPolicy {
    public static final String READ = "SPACE_CATALOG_READ",
            WRITE = "SPACE_CATALOG_WRITE",
            DELETE = "SPACE_CATALOG_DELETE";
    private final Environment environment;

    public CatalogAccessPolicy(Environment environment) {
        this.environment = environment;
    }

    public boolean enabled() {
        return environment.getProperty("space.catalog.import.enabled", Boolean.class, false);
    }

    public boolean demo() {
        String[] profiles = environment.getActiveProfiles();
        return profiles.length == 1 && "demo".equals(profiles[0]);
    }

    public boolean legacyPayloadWriteAllowed() {
        return demo()
                && environment.getProperty(
                        "space.catalog.demo-allow-anonymous-write", Boolean.class, false);
    }
    /** 新目录权限始终先验证功能开关；该检查不触发文件存储、工作线程或数据库查询。 */
    public Actor require(String permission) {
        if (!enabled()) throw new CatalogException("CATALOG_DISABLED", "目录管理未启用", 404);
        if (READ.equals(permission)) {
            if (!demo()) throw new CatalogException("UNAUTHENTICATED", "需要可信身份", 401);
        } else if (!legacyPayloadWriteAllowed()) {
            throw new CatalogException("CATALOG_WRITE_DISABLED", "目录写入未启用", 403);
        }
        return new Actor("DEMO_USER", "演示操作人");
    }
    /** 旧载荷写入保留原URL和参数，仅共用显式demo写授权；不依赖导入功能是否开启。 */
    public Actor requireLegacyPayloadWrite() {
        if (!legacyPayloadWriteAllowed())
            throw new CatalogException("CATALOG_WRITE_DISABLED", "目录写入未启用", 403);
        return new Actor("DEMO_USER", "演示操作人");
    }

    public Map<String, Object> capabilities() {
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("enabled", enabled());
        c.put("readAllowed", enabled() && demo());
        c.put("writeAllowed", enabled() && legacyPayloadWriteAllowed());
        c.put("deleteAllowed", enabled() && legacyPayloadWriteAllowed());
        c.put("legacyPayloadWriteAllowed", legacyPayloadWriteAllowed());
        c.put(
                "identityMode",
                !enabled()
                        ? "DISABLED"
                        : !demo()
                                ? "PRODUCTION_CLOSED"
                                : legacyPayloadWriteAllowed()
                                        ? "DEMO_ANONYMOUS"
                                        : "DEMO_READ_ONLY");
        c.put("operatorName", enabled() && demo() ? "演示操作人" : null);
        c.put("maxFileSizeBytes", CatalogFileParser.MAX_BYTES);
        c.put("maxRows", CatalogFileParser.MAX_ROWS);
        return c;
    }
}
