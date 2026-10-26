package com.runisys.orbit.spacevisibility.application.space;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.runisys.orbit.spacevisibility.application.space.contract.SpacePlanningModels;
import com.runisys.orbit.spacevisibility.infrastructure.space.persistence.entity.*;
import java.util.*;

/**
 * 版本1.0的不可变输入字节：请求、完整计算对象和目录/行版本一起冻结。 内部只持有私有JSON深副本；每次交计算层时重建实体，调用方无法修改排队任务输入。
 * 轨道provider不进入JSON，不在捕获事务内创建或外推。
 */
public final class PlanningInputSnapshot {
    /** 新增schema可显式迁移；本期旧NULL记录绝不以实时目录补全。 */
    public static final String SCHEMA_VERSION = "1.0";

    private final ObjectMapper mapper;
    private final ObjectNode data;

    public PlanningInputSnapshot(ObjectMapper mapper, ObjectNode data) {
        this.mapper = mapper;
        this.data = data.deepCopy();
    }
    /** 完整持久化原文，包含schema/capturedAt/request/对象数组/类型版本/筛选统计。 */
    public String json() {
        try {
            return mapper.writeValueAsString(data);
        } catch (Exception e) {
            throw failed();
        }
    }
    /** 只用于保持旧异步已知输入错误的200→FAILED协议；成功捕获时为空。 */
    public String validationError() {
        return data.path("validationError").asText(null);
    }
    /** 以目录类型为键的版本Map，空结果也记录实际读过的两种类型。 */
    public String versionsJson() {
        return data.path("catalogVersions").toString();
    }
    /** 每次返回新的完整请求副本，嵌套列表与约束不共享。 */
    public SpacePlanningModels.VisibilityPlanRequest visibilityRequest() {
        return mapper.convertValue(
                data.path("request"), SpacePlanningModels.VisibilityPlanRequest.class);
    }

    public SpacePlanningModels.DownlinkPlanRequest downlinkRequest() {
        return mapper.convertValue(
                data.path("request"), SpacePlanningModels.DownlinkPlanRequest.class);
    }
    /** 完整对象由冻结JSON重建，隐藏稳定键/行版本显式恢复；旧HTTP仍忽略这些元数据。 */
    public List<SatelliteEntity> satellites() {
        return objects("satellites", SatelliteEntity.class);
    }

    public List<TargetEntity> targets() {
        return objects("targets", TargetEntity.class);
    }

    public List<StationEntity> stations() {
        return objects("stations", StationEntity.class);
    }

    private <T> List<T> objects(String field, Class<T> type) {
        List<T> out = new ArrayList<>();
        for (JsonNode n : data.path(field)) {
            T entity = mapper.convertValue(n, type);
            String key = n.path("catalogKey").asText(null);
            Long version = n.hasNonNull("rowVersion") ? n.path("rowVersion").asLong() : null;
            if (entity instanceof SatelliteEntity) {
                ((SatelliteEntity) entity).setCatalogKey(key);
                ((SatelliteEntity) entity).setRowVersion(version);
            }
            if (entity instanceof TargetEntity) {
                ((TargetEntity) entity).setCatalogKey(key);
                ((TargetEntity) entity).setRowVersion(version);
            }
            if (entity instanceof StationEntity) {
                ((StationEntity) entity).setCatalogKey(key);
                ((StationEntity) entity).setRowVersion(version);
            }
            out.add(entity);
        }
        return out;
    }
    /** 已在同一目录锁内统计的筛选分解，星历风险只加提示，不重新筛选。 */
    public SpacePlanningModels.TargetFilterBreakdownResponse breakdown(long warnings, long days) {
        JsonNode n = data.path("filterBreakdown");
        return new SpacePlanningModels.TargetFilterBreakdownResponse(
                n.path("belongsHit").asLong(),
                n.path("weightHit").asLong(),
                n.path("epochHit").asLong(),
                n.path("excludeHit").asLong(),
                warnings,
                days);
    }

    static RuntimeException failed() {
        return new com.runisys.orbit.spacevisibility.application.space.catalog.CatalogModels
                .CatalogException("TASK_SNAPSHOT_FAILED", "任务输入快照保存失败", 500);
    }
}
