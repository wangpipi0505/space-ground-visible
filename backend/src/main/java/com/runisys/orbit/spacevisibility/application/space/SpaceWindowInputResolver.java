package com.runisys.orbit.spacevisibility.application.space;

import com.runisys.orbit.spacevisibility.application.space.contract.SpaceWindowInput;
import com.runisys.orbit.spacevisibility.domain.payload.PayloadConstraint;
import com.runisys.orbit.spacevisibility.domain.payload.PayloadType;
import com.runisys.orbit.spacevisibility.domain.payload.StandardPayloads;
import com.runisys.orbit.spacevisibility.domain.space.orbit.TleOrbitStateProvider;
import com.runisys.orbit.spacevisibility.infrastructure.space.persistence.entity.SatelliteEntity;
import com.runisys.orbit.spacevisibility.infrastructure.space.persistence.entity.TargetEntity;
import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.orekit.errors.OrekitException;
import org.orekit.errors.OrekitMessages;
import org.springframework.beans.BeanUtils;
import org.springframework.stereotype.Component;

/** 冻结一次搜索的目录及内联轨道。为每个观测星载荷分配内部键，以复用既有单星规划和弧段处理。 */
@Component
public final class SpaceWindowInputResolver {
    private final ReferenceDataService referenceData;
    private final PayloadConstraintFactory payloadFactory;
    private final OrbitStateProviderFactory orbitFactory;

    public SpaceWindowInputResolver(ReferenceDataService referenceData, PayloadConstraintFactory payloadFactory,
                                    OrbitStateProviderFactory orbitFactory) {
        this.referenceData = referenceData;
        this.payloadFactory = payloadFactory;
        this.orbitFactory = orbitFactory;
    }

    /** 临时实体仅用于原空间门面读取轨道及元数据。所有候选使用这批对象，目录中不创建或更新记录。 */
    public Prepared resolve(List<SpaceWindowInput.Observer> satellites, List<SpaceWindowInput.Target> targets) {
        if (satellites == null || satellites.isEmpty() || targets == null || targets.isEmpty()) {
            throw new IllegalArgumentException("satellites 和 targets 均须至少包含一个对象");
        }
        List<SatelliteEntity> observerRows = new ArrayList<>();
        List<TargetEntity> targetRows = new ArrayList<>();
        Map<Long, PayloadConstraint> constraints = new LinkedHashMap<>();
        Map<String, Observer> observers = new LinkedHashMap<>();
        Map<String, String> targetIds = new LinkedHashMap<>();
        Set<String> observerIds = new HashSet<>();
        for (int index = 0; index < satellites.size(); index++) {
            SpaceWindowInput.Observer item = satellites.get(index);
            Long catalogId = sourceId(item);
            SatelliteEntity source = catalogId == null ? inlineOrbit(item.orbit) : referenceData.requireSatellite(catalogId);
            String id = identity(item.satelliteId, catalogId, observerIds, "观测卫星");
            String name = name(item.name, source.getName(), id);
            Set<String> payloadIds = new HashSet<>();
            List<SpaceWindowInput.Payload> payloads = item.payloads == null || item.payloads.isEmpty()
                    ? Collections.singletonList(null) : item.payloads;
            for (int payloadIndex = 0; payloadIndex < payloads.size(); payloadIndex++) {
                SpaceWindowInput.Payload payload = payloads.get(payloadIndex);
                if (payload == null && item.payloads != null && !item.payloads.isEmpty()) {
                    throw new IllegalArgumentException("载荷条目不能为空");
                }
                PayloadConstraint constraint = payload == null ? defaultPayload(source) : standardPayload(payload);
                String type = constraint.getPayloadType().name();
                String payloadId = payload == null ? id + "-SPACE"
                        : name(payload.payloadId, null, id + "-PAYLOAD-" + (payloadIndex + 1));
                if (!payloadIds.add(payloadId)) throw new IllegalArgumentException("同一观测卫星载荷 ID 不能重复");
                String defaultName = "SPACE".equals(type) ? "对空载荷" : "对地载荷";
                long key = observerRows.size() + 1L;
                SatelliteEntity copy = new SatelliteEntity();
                BeanUtils.copyProperties(source, copy);
                copy.setId(key);
                copy.setName(name);
                observerRows.add(copy);
                constraints.put(key, constraint);
                observers.put(Long.toString(key), new Observer(id, name, index + 1, payloadId,
                        payload == null ? defaultName : name(payload.payloadName, null, defaultName), type));
            }
        }
        Set<String> externalTargetIds = new HashSet<>();
        for (SpaceWindowInput.Target item : targets) {
            Long catalogId = sourceId(item);
            TargetEntity copy = new TargetEntity();
            if (catalogId == null) {
                BeanUtils.copyProperties(inlineOrbit(item.orbit), copy);
            } else {
                List<TargetEntity> found = referenceData.findTargetsByIds(Collections.singletonList(catalogId));
                if (found.isEmpty()) throw new IllegalArgumentException("存在未找到的空间目标");
                BeanUtils.copyProperties(found.get(0), copy);
            }
            String id = identity(item.targetId, catalogId, externalTargetIds, "空间目标");
            long key = targetRows.size() + 1L;
            copy.setId(key);
            copy.setName(name(item.name, copy.getName(), id));
            targetRows.add(copy);
            targetIds.put(Long.toString(key), id);
        }
        return new Prepared(new PlanningFacadeService.VisibilityCatalog(observerRows, targetRows, constraints),
                new ArrayList<>(constraints.keySet()), targetRows, observers, targetIds);
    }

    private static Long sourceId(SpaceWindowInput.ObjectInput item) {
        if (item == null || (item.catalogId == null) == (item.orbit == null)) {
            throw new IllegalArgumentException("每个对象须且只能提供 catalogId 或 orbit");
        }
        if (item.catalogId == null) return null;
        try {
            long id = item.catalogId.longValueExact();
            if (id > 0) return id;
        } catch (ArithmeticException ignored) {
            // 小数及溢出的目录 ID 都不能用于定位目录对象。
        }
        throw new IllegalArgumentException("catalogId 须为正整数");
    }

    private static String identity(String value, Long catalogId, Set<String> used, String label) {
        String id = name(value, catalogId == null ? null : catalogId.toString(), "");
        if (id.isEmpty() || !used.add(id)) throw new IllegalArgumentException(label + "须提供不重复的 ID");
        return id;
    }

    private static String name(String value, String alternative, String fallback) {
        if (value != null && !value.trim().isEmpty()) return value.trim();
        return alternative == null || alternative.trim().isEmpty() ? fallback : alternative.trim();
    }

    /** 复用原空间轨道工厂校验，目录已有的 TLE 与六根数传播模型继续使用原参数和积分步长。 */
    private SatelliteEntity inlineOrbit(SpaceWindowInput.Orbit orbit) {
        SatelliteEntity row = new SatelliteEntity();
        row.setModelType(orbit.modelType);
        if ("TLE_SGP4".equals(orbit.modelType)) {
            if (orbit.line1 == null || orbit.line2 == null || orbit.line1.length() != 69 || orbit.line2.length() != 69
                    || !orbit.line1.startsWith("1 ") || !orbit.line2.startsWith("2 ")
                    || !orbit.line1.substring(2, 7).equals(orbit.line2.substring(2, 7))) {
                throw new IllegalArgumentException("TLE 须提供同一编号的完整两行根数");
            }
            row.setFirstOrbit(orbit.line1);
            row.setSecondOrbit(orbit.line2);
            try {
                TleOrbitStateProvider provider = new TleOrbitStateProvider(orbit.line1, orbit.line2);
                row.setEpochTime(LocalDateTime.ofInstant(provider.epochUtc(), ZoneOffset.UTC));
            } catch (OrekitException exception) {
                // 只把明确的输入错误转换为 400，星历数据缺失等运行故障仍交由原异常处理。
                if (exception.getSpecifier() == OrekitMessages.TLE_CHECKSUM_ERROR
                        || exception.getSpecifier() == OrekitMessages.TLE_LINES_DO_NOT_REFER_TO_SAME_OBJECT
                        || exception.getSpecifier() == OrekitMessages.TLE_INVALID_PARAMETER) {
                    throw new IllegalArgumentException("TLE 格式或校验位无效", exception);
                }
                throw exception;
            }
            return row;
        } else if ("KEPLER_6".equals(orbit.modelType)) {
            row.setSemiMajorAxis(orbit.semiMajorAxisM);
            row.setEccentricity(orbit.eccentricity);
            row.setInclination(orbit.inclinationDeg);
            row.setRaan(orbit.raanDeg);
            row.setArgumentOfPerigee(orbit.argumentOfPerigeeDeg);
            row.setMeanAnomaly(orbit.meanAnomalyDeg);
            try {
                if (orbit.epochUtc == null || !orbit.epochUtc.endsWith("Z")) throw new DateTimeException("UTC required");
                row.setEpochTime(LocalDateTime.ofInstant(Instant.parse(orbit.epochUtc), ZoneOffset.UTC));
            } catch (DateTimeException exception) {
                throw new IllegalArgumentException("六根数 epochUtc 须为 ISO UTC 时间", exception);
            }
        } else {
            throw new IllegalArgumentException("轨道 modelType 仅支持 KEPLER_6 或 TLE_SGP4");
        }
        orbitFactory.fromSatellite(row);
        return row;
    }

    private PayloadConstraint defaultPayload(SatelliteEntity source) {
        if (payloadFactory.readProfiles(source.getPayloadJson()).getDefinition(PayloadType.SPACE) != null) {
            return payloadFactory.parseProfile(source.getPayloadJson(), PayloadType.SPACE);
        }
        return defaultSpacePayload();
    }

    /** 无目录对空配置时的标准默认约束。兼容入口用同一个配置回显约束摘要。 */
    public static PayloadConstraint defaultSpacePayload() {
        // 与页面共用编辑器的对空默认参数一致，公里按标准入口转米；
        // 缺省采用姿态范围，保留原对空默认方位/俯仰窗口；该模式不使用视场锥半角。
        return StandardPayloads.create(PayloadType.SPACE, 1_000_000.0, 4_000_000.0,
                90.0, 270.0, -4.0, 60.0, 0.3, 90.0, 0.07, null,
                com.runisys.orbit.spacevisibility.domain.payload.PayloadPointingMode.ATTITUDE_WINDOW);
    }

    private static PayloadConstraint standardPayload(SpaceWindowInput.Payload payload) {
        String configuredType = name(payload.getPayloadType(), null, "SPACE").toUpperCase(Locale.ROOT);
        PayloadType type;
        try {
            type = PayloadType.valueOf(configuredType);
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("载荷类型仅支持 SPACE 或 GROUND", exception);
        }
        Double min = payload.getMinDistanceKm();
        Double max = payload.getMaxDistanceKm();
        return StandardPayloads.create(type, min == null ? null : min * 1000, max == null ? null : max * 1000,
                payload.getAzimuthMinDeg(), payload.getAzimuthMaxDeg(), payload.getElevationMinDeg(), payload.getElevationMaxDeg(),
                payload.getAngleRateDegPerSec(), payload.getSunAvoidHalfAngleDeg(), payload.getStartupAngleRateDegPerSec(),
                payload.getFovHalfAngleDeg(), requiredPointingMode(payload.getPointingMode()));
    }

    /** 内联窗口请求必须显式选择当前唯一的指向约束模式，缺值不静默推断。 */
    private static com.runisys.orbit.spacevisibility.domain.payload.PayloadPointingMode requiredPointingMode(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            // 旧标准窗口请求未带模式时沿用原方位/俯仰姿态范围。
            return com.runisys.orbit.spacevisibility.domain.payload.PayloadPointingMode.ATTITUDE_WINDOW;
        }
        try {
            return com.runisys.orbit.spacevisibility.domain.payload.PayloadPointingMode.valueOf(
                    raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("指向约束模式仅支持视场锥或姿态范围");
        }
    }

    /** 响应使用真实请求身份，不暴露为原计算分配的内部键。 */
    public static final class Observer {
        public final String id, name, payloadId, payloadName, payloadType;
        public final int index;

        public Observer(String id, String name, int index, String payloadId, String payloadName, String payloadType) {
            this.id = id;
            this.name = name;
            this.index = index;
            this.payloadId = payloadId;
            this.payloadName = payloadName;
            this.payloadType = payloadType;
        }
    }

    public static final class Prepared {
        public final PlanningFacadeService.VisibilityCatalog catalog;
        public final List<Long> observerKeys, targetKeys;
        public final Map<String, Observer> observers;
        public final Map<String, String> targetIds;
        public final Set<String> payloadTypes = new java.util.LinkedHashSet<>();

        private Prepared(PlanningFacadeService.VisibilityCatalog catalog, List<Long> observerKeys,
                         List<TargetEntity> targets, Map<String, Observer> observers, Map<String, String> targetIds) {
            this.catalog = catalog;
            this.observerKeys = observerKeys;
            this.targetKeys = new ArrayList<>();
            for (TargetEntity target : targets) targetKeys.add(target.getId());
            this.observers = observers;
            this.targetIds = targetIds;
            for (Observer observer : observers.values()) payloadTypes.add(observer.payloadType);
        }
    }
}
