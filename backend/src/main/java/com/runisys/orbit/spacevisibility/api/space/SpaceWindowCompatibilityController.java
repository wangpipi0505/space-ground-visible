package com.runisys.orbit.spacevisibility.api.space;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.runisys.orbit.spacevisibility.api.ballistic.VisibilityRequest;
import com.runisys.orbit.spacevisibility.application.space.SpaceWindowInputResolver;
import com.runisys.orbit.spacevisibility.application.space.contract.SpaceWindowInput;
import com.runisys.orbit.spacevisibility.domain.ballistic.visibility.OrbitCalculator;
import com.runisys.orbit.spacevisibility.domain.payload.PayloadConstraint;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.BeanUtils;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 弹道客户端使用的独立空间窗口入口，只转换 HTTP 输入和输出，所有候选仍交给原空间搜索。 */
@RestController
public class SpaceWindowCompatibilityController {
    private static final Logger LOGGER = LoggerFactory.getLogger(SpaceWindowCompatibilityController.class);
    private final SpaceWindowSearchController spaceSearch;

    public SpaceWindowCompatibilityController(SpaceWindowSearchController spaceSearch) {
        this.spaceSearch = spaceSearch;
    }

    /**
     * 保留弹道卫星、标准载荷和偏移字段。目标使用空间六根数或 TLE，偏移整体平移观测区间。
     * 请求只使用临时轨道和载荷，计算完成后将同一批弧段序列化为弹道结果布局。
     */
    @PostMapping(value = "/api/v1/space/visibility/search/compat", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    public ObjectNode search(@RequestBody Request input) {
        if (input.satellites == null || input.satellites.isEmpty() || input.targets == null || input.targets.isEmpty()) {
            throw new IllegalArgumentException("satellites 和 targets 均须至少包含一个对象");
        }
        SpaceWindowSearchController.Request request = new SpaceWindowSearchController.Request();
        request.startTime = SpaceWindowCompatibilityResult.parseUtc(input.startTime, "startTime");
        request.endTime = SpaceWindowCompatibilityResult.parseUtc(input.endTime, "endTime");
        request.startOffsetSec = input.startOffsetSec;
        request.stepSizeSec = input.stepSizeSec;
        request.numCalculations = input.numCalculations;
        request.coarseStepSec = input.coarseStepSec;
        request.fineStepSec = input.fineStepSec;
        request.satellites = new ArrayList<>();
        request.targets = new ArrayList<>();
        Map<String, String> targetNames = new LinkedHashMap<>();
        Map<String, ObjectNode> groupConstraints = new LinkedHashMap<>();
        List<Map<String, ObjectNode>> satelliteConstraints = new ArrayList<>();
        for (VisibilityRequest.SatelliteDef satellite : input.satellites) {
            Map<String, ObjectNode> constraints = new LinkedHashMap<>();
            request.satellites.add(toObserver(satellite, satelliteConstraints.size() + 1, input, constraints));
            satelliteConstraints.add(constraints);
            constraints.values().forEach(constraint ->
                    groupConstraints.putIfAbsent(constraint.path("payloadType").asText(), constraint));
        }
        for (Target entry : input.targets) {
            if (entry == null || entry.orbit == null) {
                throw new IllegalArgumentException("空间目标须提供 orbit");
            }
            SpaceWindowInput.Target target = new SpaceWindowInput.Target();
            target.targetId = textOr(entry.targetId, "TGT-" + (request.targets.size() + 1));
            target.name = textOr(entry.targetName, target.targetId);
            target.orbit = entry.orbit;
            if ("KEPLER_6".equals(target.orbit.modelType)) {
                target.orbit.epochUtc = SpaceWindowCompatibilityResult.parseUtc(target.orbit.epochUtc, "目标 epochUtc").toString();
            }
            request.targets.add(target);
            targetNames.put(target.targetId, target.name);
        }
        return SpaceWindowCompatibilityResult.format(spaceSearch.search(request),
                targetNames, groupConstraints, satelliteConstraints);
    }

    /** 六根数字段及身份缺省来自弹道 DTO。已配置标准载荷的单位和校验沿用该 DTO。 */
    private static SpaceWindowInput.Observer toObserver(VisibilityRequest.SatelliteDef input, int index, Request request,
                                                        Map<String, ObjectNode> constraints) {
        if (input == null) throw new IllegalArgumentException("卫星条目不能为空");
        SpaceWindowInput.Observer observer = new SpaceWindowInput.Observer();
        observer.satelliteId = textOr(input.getSatelliteId(), textOr(input.getName(), "SAT-" + index));
        observer.name = textOr(input.getName(), observer.satelliteId);
        SpaceWindowInput.Orbit orbit = new SpaceWindowInput.Orbit();
        orbit.modelType = "KEPLER_6";
        orbit.semiMajorAxisM = BigDecimal.valueOf(input.getSemiMajorAxisM());
        orbit.eccentricity = BigDecimal.valueOf(input.getEccentricity());
        orbit.inclinationDeg = BigDecimal.valueOf(input.getInclinationDeg());
        orbit.raanDeg = BigDecimal.valueOf(input.getRaanDeg());
        orbit.argumentOfPerigeeDeg = BigDecimal.valueOf(input.getArgumentOfPerigeeDeg());
        orbit.meanAnomalyDeg = BigDecimal.valueOf(input.getMeanAnomalyDeg());
        orbit.epochUtc = SpaceWindowCompatibilityResult.parseUtc(
                textOr(input.getEpochUtc(), OrbitCalculator.DEFAULT_SATELLITE_EPOCH_UTC), "卫星 epochUtc").toString();
        observer.orbit = orbit;
        if (input.getPayloads().isEmpty()) {
            if (request.payloadType != null || request.maxDetectRangeKm != null || request.sunExclusionAngleDeg != null) {
                throw new IllegalArgumentException("空间兼容接口须使用卫星内嵌的 SPACE/GROUND 标准载荷，"
                        + "顶层旧载荷参数不适用于空间可见计算");
            }
            constraints.put(observer.satelliteId + "-SPACE", summary(SpaceWindowInputResolver.defaultSpacePayload()));
            return observer;
        }
        observer.payloads = new ArrayList<>();
        for (VisibilityRequest.PayloadDef definition : input.getPayloads()) {
            if (definition == null || !definition.isStandard()) {
                throw new IllegalArgumentException("空间兼容接口的载荷类型须为 SPACE 或 GROUND");
            }
            PayloadConstraint constraint = definition.toStandardConstraint();
            SpaceWindowInput.Payload payload = new SpaceWindowInput.Payload();
            BeanUtils.copyProperties(definition, payload, "maxDetectRangeKm", "sunExclusionAngleDeg");
            payload.payloadId = textOr(definition.getPayloadId(),
                    observer.satelliteId + "-PAYLOAD-" + (observer.payloads.size() + 1));
            payload.payloadName = textOr(definition.getPayloadName(), payload.payloadId);
            observer.payloads.add(payload);
            constraints.put(payload.payloadId, summary(constraint));
        }
        return observer;
    }

    private static ObjectNode summary(PayloadConstraint constraint) {
        return JsonNodeFactory.instance.objectNode().put("payloadType", constraint.getPayloadType().name())
                .put("maxDetectRangeKm", constraint.getMaxDetectRangeM() / 1000.0)
                .put("sunExclusionAngleDeg", constraint.getSunAvoidHalfAngleDeg())
                .put("pointingMode", constraint.getPointingMode().name())
                .put("fovHalfAngleDeg", constraint.getFovHalfAngleDeg() == null ? null : constraint.getFovHalfAngleDeg())
                .putNull("simpleConeHalfAngleDeg").putNull("halfConeAngleDeg")
                .putNull("innerConeAngleDeg").putNull("outerConeAngleDeg");
    }

    private static String textOr(String text, String fallback) {
        return text == null || text.trim().isEmpty() ? fallback : text.trim();
    }

    /** 兼容入口的参数错误只返回弹道的 error 字段，原空间入口继续使用原错误契约。 */
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    @ExceptionHandler(IllegalArgumentException.class)
    public ObjectNode invalidInput(IllegalArgumentException exception) {
        return error(exception.getMessage());
    }

    @ResponseStatus(HttpStatus.BAD_REQUEST)
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ObjectNode invalidBody() {
        return error("请求须为有效 JSON，字段类型须符合空间窗口兼容接口");
    }

    /** 记录内部异常以便定位，HTTP 错误体沿用单字段结构并避免泄露内部信息。 */
    @ResponseStatus(HttpStatus.INTERNAL_SERVER_ERROR)
    @ExceptionHandler(Exception.class)
    public ObjectNode executionFailed(Exception exception) {
        LOGGER.error("空间窗口兼容接口执行失败", exception);
        return error("服务处理失败");
    }

    private static ObjectNode error(String message) {
        return JsonNodeFactory.instance.objectNode().put("error", message);
    }

    /** 起止为 UTC，搜索默认值沿用弹道 HTTP 接口。粗精选步长和 361 次上限沿用空间搜索。 */
    public static final class Request {
        public List<VisibilityRequest.SatelliteDef> satellites;
        public List<Target> targets;
        public String startTime;
        public String endTime;
        public BigDecimal startOffsetSec = BigDecimal.valueOf(-500);
        public BigDecimal stepSizeSec = BigDecimal.TEN;
        public BigDecimal numCalculations = BigDecimal.valueOf(101);
        public double coarseStepSec = 60.0;
        public double fineStepSec = 1.0;
        /** 识别弹道旧顶层回退配置，避免在没有标准载荷时静默丢弃。 */
        public String payloadType;
        public Double maxDetectRangeKm;
        public Double sunExclusionAngleDeg;
    }

    /** 空间目标使用轨道代替轨迹文件，身份字段沿用弹道目标的 targetId/targetName。 */
    public static final class Target {
        public String targetId;
        public String targetName;
        public SpaceWindowInput.Orbit orbit;
    }
}
