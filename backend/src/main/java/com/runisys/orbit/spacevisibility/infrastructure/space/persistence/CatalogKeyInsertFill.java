package com.runisys.orbit.spacevisibility.infrastructure.space.persistence;

import com.baomidou.mybatisplus.core.handlers.MetaObjectHandler;
import com.runisys.orbit.spacevisibility.infrastructure.space.persistence.entity.SatelliteEntity;
import com.runisys.orbit.spacevisibility.infrastructure.space.persistence.entity.StationEntity;
import com.runisys.orbit.spacevisibility.infrastructure.space.persistence.entity.TargetEntity;
import java.util.UUID;
import org.apache.ibatis.reflection.MetaObject;
import org.springframework.stereotype.Component;

/**
 * 为既有受控 Mapper 插入补目录键，确保 V11 的非空约束不破坏旧内部路径。
 * 本处理器不承担新导入入口的键校验：后续导入仍必须显式提供键或足够的 NORAD/OBJECT_ID。
 * 自增 ID 尚未知时仅在无外部标识的旧内部插入生成一次 UUID；名称与 SCID 都不能冒充 NORAD。
 */
@Component
public class CatalogKeyInsertFill implements MetaObjectHandler {
    /** 插入时缺失才补；已有 ID 优先用于 LEGACY，生成后的键不会因后补外部标识自动变化。 */
    @Override
    public void insertFill(MetaObject object) {
        Object entity = object.getOriginalObject();
        String key;
        if (entity instanceof SatelliteEntity) {
            SatelliteEntity satellite = (SatelliteEntity) entity;
            key = orbitalKey("SAT", satellite.getNoradCatId(), satellite.getObjectId(), satellite.getId());
        } else if (entity instanceof TargetEntity) {
            TargetEntity target = (TargetEntity) entity;
            key = orbitalKey("TGT", target.getNoradCatId(), target.getObjectId(), target.getId());
        } else if (entity instanceof StationEntity) {
            String id = ((StationEntity) entity).getId();
            key = id == null ? "STA-LEGACY-" + UUID.randomUUID() : "STA-" + id;
        } else {
            return;
        }
        if (object.getValue("catalogKey") == null) {
            if (key.length() > 128 || !key.matches("[A-Za-z0-9._:-]+")) {
                throw new IllegalArgumentException("旧内部插入无法生成合法 catalogKey：" + key);
            }
            object.setValue("catalogKey", key);
        }
    }

    /** 更新保持稳定键，版本/审计统一写协议由后续事项接管。 */
    @Override
    public void updateFill(MetaObject object) { }

    private String orbitalKey(String prefix, Long norad, String objectId, Long id) {
        if (norad != null) { return prefix + "-" + norad; }
        if (objectId != null && !objectId.trim().isEmpty()) { return prefix + "-OBJ-" + objectId.trim(); }
        return prefix + "-LEGACY-" + (id == null ? UUID.randomUUID() : id);
    }
}
