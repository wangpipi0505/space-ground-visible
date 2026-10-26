package com.runisys.orbit.spacevisibility.application.space;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.runisys.orbit.spacevisibility.application.space.catalog.CatalogModels.CatalogType;
import com.runisys.orbit.spacevisibility.application.space.contract.SpacePlanningModels;
import com.runisys.orbit.spacevisibility.infrastructure.space.catalog.CatalogWriteRepository;
import com.runisys.orbit.spacevisibility.infrastructure.space.persistence.entity.*;
import java.time.Instant;
import java.util.*;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

/**
 * 规划的一致读边界。短事务固定SATELLITE→TARGET/STATION锁序，首次目录普通读前取齐实际涉及类型锁。
 * 可选持久化回调在锁内执行，保证原请求与全快照可靠写入后才释放锁；不允许在回调中投递计算。 调用者不得在外层事务提前建立目录一致性读快照；MySQL既有外层RR快照不在本期实机保证内。
 */
@Service
public class PlanningCatalogSnapshotService {
    private final CatalogWriteRepository repository;
    private final ReferenceDataService refs;
    private final ObjectMapper json;

    public PlanningCatalogSnapshotService(
            CatalogWriteRepository repository, ReferenceDataService refs, ObjectMapper json) {
        this.repository = repository;
        this.refs = refs;
        this.json = json;
    }
    /** 同步调用save为空；异步回调仅保存任务记录，epochStart沿用门面原兼容历元转换结果。 */
    public PlanningInputSnapshot visibility(
            SpacePlanningModels.VisibilityPlanRequest original,
            Instant epochStart,
            Consumer<PlanningInputSnapshot> save) {
        return visibility(original, epochStart, save, null);
    }
    /** inputError只接收门面已知参数错误；数据库与编码失败必须抛出，不能变成可排队的失败任务。 */
    public PlanningInputSnapshot visibility(
            SpacePlanningModels.VisibilityPlanRequest original,
            Instant epochStart,
            Consumer<PlanningInputSnapshot> save,
            String inputError) {
        SpacePlanningModels.VisibilityPlanRequest r =
                copy(original, SpacePlanningModels.VisibilityPlanRequest.class);
        return repository.transaction(
                () -> {
                    ObjectNode n = base(r, CatalogType.TARGET);
                    if (inputError != null) captureError(n, save, inputError);
                    List<Long> observerIds = r.getObserverSatelliteIds();
                    List<SatelliteEntity> satellites =
                            observerIds == null || observerIds.isEmpty()
                                    ? Collections.emptyList()
                                    : refs.findSatellites(observerIds);
                    if (observerIds == null || observerIds.isEmpty())
                        captureError(n, save, "请至少选择一颗观测卫星");
                    if (observerIds != null
                            && (observerIds.contains(null)
                                    || satellites.size() != new HashSet<>(observerIds).size()))
                        captureError(n, save, "存在未找到的观测卫星");
                    boolean explicit = r.getTargetIds() != null && !r.getTargetIds().isEmpty();
                    List<TargetEntity> targets;
                    try {
                        targets =
                                inputError != null
                                        ? Collections.emptyList()
                                        : explicit
                                                ? refs.findTargetsByIds(r.getTargetIds())
                                                : refs.findTargetsForPlanning(
                                                        null,
                                                        r.getBelongs(),
                                                        r.getMinWeight(),
                                                        r.getMaxWeight(),
                                                        epochStart,
                                                        r.getEpochEndTime(),
                                                        r.getExcludeNameRegex());
                    } catch (IllegalArgumentException e) {
                        captureError(n, save, e.getMessage());
                        targets = Collections.emptyList();
                    }
                    if (explicit
                            && (r.getTargetIds().contains(null)
                                    || targets.size() != new HashSet<>(r.getTargetIds()).size()))
                        captureError(n, save, "存在未找到的空间目标");
                    n.set("satellites", entities(satellites));
                    n.set("targets", entities(targets));
                    n.set(
                            "filterBreakdown",
                            tree(
                                    explicit || n.has("validationError")
                                            ? new SpacePlanningModels.TargetFilterBreakdownResponse(
                                                    targets.size(),
                                                    targets.size(),
                                                    targets.size(),
                                                    targets.size())
                                            : refs.buildTargetFilterBreakdown(
                                                    null,
                                                    r.getBelongs(),
                                                    r.getMinWeight(),
                                                    r.getMaxWeight(),
                                                    epochStart,
                                                    r.getEpochEndTime(),
                                                    targets.size(),
                                                    0,
                                                    0)));
                    PlanningInputSnapshot out = new PlanningInputSnapshot(json, n);
                    if (save != null) save.accept(out);
                    return out;
                });
    }
    /** 下传只锁SATELLITE/STATION，冻结长期坐标/仰角与临时站星约束，锁内不构造轨道。 */
    public PlanningInputSnapshot downlink(SpacePlanningModels.DownlinkPlanRequest original) {
        SpacePlanningModels.DownlinkPlanRequest r =
                copy(original, SpacePlanningModels.DownlinkPlanRequest.class);
        return repository.transaction(
                () -> {
                    ObjectNode n = base(r, CatalogType.STATION);
                    n.set("satellites", entities(refs.findSatellites(r.getSatelliteIds())));
                    List<String> ids =
                            r.getStations() == null
                                    ? Collections.emptyList()
                                    : r.getStations().stream()
                                            .map(
                                                    SpacePlanningModels.StationConstraintRequest
                                                            ::getStationId)
                                            .collect(Collectors.toList());
                    n.set("stations", entities(refs.findStations(ids)));
                    return new PlanningInputSnapshot(json, n);
                });
    }
    /** 异步保留旧200→FAILED协议；错误冻结后只发布该事实，不在worker回查目录。同步仍直接拒绝。 */
    private void captureError(ObjectNode n, Consumer<PlanningInputSnapshot> save, String message) {
        if (save == null) throw new IllegalArgumentException(message);
        if (!n.has("validationError")) n.put("validationError", message);
    }

    private ObjectNode base(Object request, CatalogType second) {
        ObjectNode n = json.createObjectNode();
        n.put("schemaVersion", PlanningInputSnapshot.SCHEMA_VERSION);
        ObjectNode versions = n.putObject("catalogVersions");
        versions.put("SATELLITE", repository.lockState(CatalogType.SATELLITE));
        versions.put(second.name(), repository.lockState(second));
        n.put("capturedAt", Instant.now().toString());
        n.set("request", tree(request));
        return n;
    }
    /** 隐藏管理元数据只在专用快照中显式添加，旧实体JSON合同不受影响。 */
    private ArrayNode entities(List<?> rows) {
        ArrayNode a = json.createArrayNode();
        for (Object row : rows) {
            ObjectNode n = tree(row);
            if (row instanceof SatelliteEntity) {
                SatelliteEntity e = (SatelliteEntity) row;
                n.put("catalogKey", e.getCatalogKey());
                n.put("rowVersion", e.getRowVersion());
            }
            if (row instanceof TargetEntity) {
                TargetEntity e = (TargetEntity) row;
                n.put("catalogKey", e.getCatalogKey());
                n.put("rowVersion", e.getRowVersion());
            }
            if (row instanceof StationEntity) {
                StationEntity e = (StationEntity) row;
                n.put("catalogKey", e.getCatalogKey());
                n.put("rowVersion", e.getRowVersion());
            }
            a.add(n);
        }
        return a;
    }
    /** 编码故障属于基础设施失败，不能被包装成可排队的业务validationError。 */
    private <T extends JsonNode> T tree(Object value) {
        try {
            return json.valueToTree(value);
        } catch (RuntimeException e) {
            throw PlanningInputSnapshot.failed();
        }
    }

    private <T> T copy(T request, Class<T> type) {
        try {
            return json.readValue(json.writeValueAsBytes(request), type);
        } catch (Exception e) {
            throw PlanningInputSnapshot.failed();
        }
    }
}
