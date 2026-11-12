package com.runisys.orbit.spacevisibility.api.space;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.runisys.orbit.spacevisibility.application.space.PlanningFacadeService;
import com.runisys.orbit.spacevisibility.application.space.SpaceWindowInputResolver;
import com.runisys.orbit.spacevisibility.application.space.contract.SpacePlanningModels.VisibilityPlanRequest;
import com.runisys.orbit.spacevisibility.application.space.contract.SpacePlanningModels.VisibilityPlanResponse;
import com.runisys.orbit.spacevisibility.application.space.contract.SpaceWindowInput;
import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 空间目标独立窗口搜索。将观测时段候选交给既有空间规划，并输出与弹道窗口同层级的候选与弧段。 */
@RestController
@RequestMapping("/api/v1/space/visibility")
public class SpaceWindowSearchController {
    private static final int MAX_CANDIDATES = 361;
    private static final long MAX_SAFE_INTEGER = 9_007_199_254_740_991L;
    private final PlanningFacadeService planningFacadeService;
    private final SpaceWindowInputResolver inputResolver;

    public SpaceWindowSearchController(PlanningFacadeService planningFacadeService, SpaceWindowInputResolver inputResolver) {
        this.planningFacadeService = planningFacadeService;
        this.inputResolver = inputResolver;
    }

    /**
     * 用同一份目录配置逐个计算平移后的 UTC 区间。累计时长取单星对各目标弧段之和，并列时保留首个候选。
     * @param request 观测星与目标的目录或内联轨道、基准 UTC 区间、偏移搜索和粗精选步长
     * @return 以基准开始时刻为 referenceUtc 的载荷分组，含全部候选及各组最优候选
     */
    @PostMapping("/search")
    public ObjectNode search(@RequestBody Request request) {
        boolean hasOrbitEntries = request.satellites != null || request.targets != null;
        if (hasOrbitEntries && (request.observerSatelliteIds != null || request.targetIds != null)) {
            throw new IllegalArgumentException("satellites/targets 与旧目录 ID 数组不能同时提交");
        }
        if (request.startTime == null || request.endTime == null || !request.endTime.isAfter(request.startTime)) {
            throw new IllegalArgumentException("请填写有效的 UTC 观测起止时间");
        }
        long first = wholeNumber(request.startOffsetSec, "起始偏移");
        long step = wholeNumber(request.stepSizeSec, "偏移步长");
        long count = wholeNumber(request.numCalculations, "计算次数");
        if (step <= 0 || count < 1 || count > MAX_CANDIDATES) {
            throw new IllegalArgumentException("偏移步长须大于 0 秒，计算次数须为 1 到 " + MAX_CANDIDATES);
        }
        // 正步长下只需提前验证两端，避免运行若干候选后才因末次偏移无效退出。
        long last = first + step * (count - 1);
        if (last > MAX_SAFE_INTEGER) {
            throw new IllegalArgumentException("末次偏移超出安全整数范围");
        }
        shifted(request.startTime, first);
        shifted(request.endTime, last);

        SpaceWindowInputResolver.Prepared input = hasOrbitEntries
                ? inputResolver.resolve(request.satellites, request.targets) : null;
        List<Long> observerIds = input == null ? requiredIds(request.observerSatelliteIds, "观测卫星") : input.observerKeys;
        List<Long> targetIds = input == null ? requiredIds(request.targetIds, "空间目标") : input.targetKeys;
        PlanningFacadeService.VisibilityCatalog catalog = input == null
                ? planningFacadeService.snapshotVisibilityCatalog(observerIds, targetIds) : input.catalog;
        ObjectNode response = JsonNodeFactory.instance.objectNode().put("referenceUtc", request.startTime.toString());
        ArrayNode results = response.putArray("payloadResults");
        Map<String, ObjectNode> groups = new LinkedHashMap<>();
        for (String type : input == null ? Collections.singleton("SPACE") : input.payloadTypes) {
            ObjectNode group = results.addObject().put("payloadType", type);
            group.putArray("allResults");
            groups.put(type, group);
        }
        for (int index = 0; index < count; index++) {
            long offset = first + step * index;
            VisibilityPlanRequest plan = new VisibilityPlanRequest();
            plan.setObserverSatelliteIds(observerIds);
            plan.setTargetIds(targetIds);
            plan.setStartTime(shifted(request.startTime, offset));
            plan.setEndTime(shifted(request.endTime, offset));
            plan.setCoarseStepSec(request.coarseStepSec);
            plan.setFineStepSec(request.fineStepSec);
            VisibilityPlanResponse planned = planningFacadeService.planVisibility(plan, catalog);
            for (Map.Entry<String, ObjectNode> entry : groups.entrySet()) {
                ObjectNode candidate = SpaceWindowSearchResult.fromPlan(offset, plan, planned, input, entry.getKey());
                ObjectNode group = entry.getValue();
                ((ArrayNode) group.get("allResults")).add(candidate);
                if (!group.has("best") || candidate.get("visibleDurationSec").decimalValue()
                        .compareTo(group.get("best").get("visibleDurationSec").decimalValue()) > 0) {
                    group.set("best", candidate);
                }
            }
        }
        return response;
    }

    /** 仅此入口将 JSON 绑定错误标为参数错误，沿用空间错误体的 code/error 字段。 */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public ObjectNode invalidBody() {
        return JsonNodeFactory.instance.objectNode().put("code", "INVALID_ARGUMENT")
                .put("error", "请求须为有效 JSON，观测起止时间须为 ISO UTC");
    }

    /** 先核对数值再转目录 Long，避免 Jackson 把小数 ID 截断为另一个真实对象。 */
    private static List<Long> requiredIds(List<BigDecimal> ids, String label) {
        if (ids == null || ids.isEmpty()) {
            throw new IllegalArgumentException("请至少选择一个" + label);
        }
        Set<Long> distinct = new LinkedHashSet<>();
        for (BigDecimal id : ids) {
            long exact;
            try {
                exact = id == null ? 0 : id.longValueExact();
            } catch (ArithmeticException exception) {
                throw new IllegalArgumentException(label + " ID 须为不重复的正整数", exception);
            }
            if (exact <= 0 || !distinct.add(exact)) {
                throw new IllegalArgumentException(label + " ID 须为不重复的正整数");
            }
        }
        return new ArrayList<>(distinct);
    }

    /** 以十进制接收偏移字段，避免 JSON 小数被绑定为 long 时静默截断。 */
    private static long wholeNumber(BigDecimal value, String label) {
        try {
            if (value != null) {
                long number = value.longValueExact();
                if (number >= -MAX_SAFE_INTEGER && number <= MAX_SAFE_INTEGER) {
                    return number;
                }
            }
        } catch (ArithmeticException ignored) {
            // 小数和 long 溢出均按同一输入错误返回。
        }
        throw new IllegalArgumentException(label + "须为安全整数");
    }

    private static Instant shifted(Instant time, long seconds) {
        try {
            return time.plusSeconds(seconds);
        } catch (DateTimeException | ArithmeticException exception) {
            throw new IllegalArgumentException("偏移后的观测时间超出支持范围", exception);
        }
    }

    /** JSON 时间采用 ISO UTC，偏移和采样步长单位为秒。目录 ID 数组为兼容输入。 */
    public static final class Request {
        public List<BigDecimal> observerSatelliteIds;
        public List<BigDecimal> targetIds;
        public List<SpaceWindowInput.Observer> satellites;
        public List<SpaceWindowInput.Target> targets;
        public Instant startTime;
        public Instant endTime;
        public BigDecimal startOffsetSec = BigDecimal.ZERO;
        public BigDecimal stepSizeSec = BigDecimal.TEN;
        public BigDecimal numCalculations = BigDecimal.ONE;
        public double coarseStepSec = 60.0;
        public double fineStepSec = 1.0;
    }
}
