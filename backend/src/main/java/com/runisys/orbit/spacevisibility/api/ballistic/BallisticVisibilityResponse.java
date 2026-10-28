package com.runisys.orbit.spacevisibility.api.ballistic;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonGenerator;
import java.io.IOException;
import java.io.Writer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.runisys.orbit.spacevisibility.domain.ballistic.visibility.OrbitCalculator.*;

/**
 * 地面/弹道窗口HTTP响应适配：按载荷类型分组原有搜索结果，不重新运行传播或窗口扫描。
 * 顶层为referenceUtc和payloadResults；每组包含payloadType、best和全部偏移allResults。
 * 仅创建摘要容器，弧段及轨迹点只读复用；独立Java入口和空间目标接口不使用此适配器。
 */
final class BallisticVisibilityResponse {
    private final LaunchSearchResultV2 source;
    private final Map<String, List<LaunchOffsetCalcResult>> groups = new LinkedHashMap<>();

    /**
     * 类型按请求配置首次出现的顺序保留；没有窗口的类型也生成全部零计数候选。
     * 同类型不同载荷的具体约束仍保留在卫星明细中，组摘要优先使用当前偏移首条可见弧段的约束。
     */
    BallisticVisibilityResponse(LaunchSearchResultV2 source, VisibilityRequest request) {
        this.source = source;
        Map<String, VisibilityConstraintSummary> constraints = new LinkedHashMap<>();
        VisibilityConstraintSummary fallback = VisibilityConstraintSummary.fromConfig(request.toSensorVisibilityConfig());
        List<OrbitElements> satellites = request.toSatellites();
        for (OrbitElements satellite : satellites) {
            if (satellite.payloads.isEmpty()) {
                constraints.putIfAbsent(fallback.payloadType, fallback);
            }
            for (SatellitePayloadConfig payload : satellite.payloads) {
                VisibilityConstraintSummary summary = VisibilityConstraintSummary.fromConfig(payload.sensorConfig);
                constraints.putIfAbsent(summary.payloadType, summary);
            }
        }
        if (satellites.isEmpty()) {
            constraints.put(fallback.payloadType, fallback);
        }
        for (Map.Entry<String, VisibilityConstraintSummary> entry : constraints.entrySet()) {
            List<LaunchOffsetCalcResult> offsets = new ArrayList<>();
            for (LaunchOffsetCalcResult calc : source.allResults) {
                offsets.add(filter(calc, entry.getKey(), entry.getValue()));
            }
            groups.put(entry.getKey(), offsets);
        }
    }

    /**
     * 过滤窗口与目标摘要，发射时刻、源路径、偏移及点明细保持原值；空目标也保留身份和源信息。
     * 所有统计和finalVisibleWindow由原LaunchOffsetCalcResult格式器从过滤后的弧段计算，
     * 因此重叠弧段逐载荷相加、零连续时长点数回退等历史规则不发生变化。
     */
    private static LaunchOffsetCalcResult filter(LaunchOffsetCalcResult source, String type,
                                                VisibilityConstraintSummary constraint) {
        LaunchOffsetCalcResult result = new LaunchOffsetCalcResult();
        result.targetId = source.targetId;
        result.targetName = source.targetName;
        result.ballisticCsvPath = source.ballisticCsvPath;
        result.baseLaunchUTC = source.baseLaunchUTC;
        result.launchTimeUtc = source.launchTimeUtc;
        result.launchTimeJ2000Sec = source.launchTimeJ2000Sec;
        result.sourceReferenceEpochSec = source.sourceReferenceEpochSec;
        result.offsetSecond = source.offsetSecond;
        result.payloadType = type;
        result.visibilityConstraint = constraint;
        for (SatelliteVisibilityResult arc : source.visibleSatellites) {
            if (type.equals(arc.payloadType)) {
                if (result.visibleSatellites.isEmpty() && arc.visibilityConstraint != null) {
                    result.visibilityConstraint = arc.visibilityConstraint;
                }
                result.visibleSatellites.add(arc);
            }
        }
        for (TargetVisibilitySummary original : source.targets) {
            TargetVisibilitySummary target = new TargetVisibilitySummary();
            target.targetId = original.targetId;
            target.targetName = original.targetName;
            target.csvPath = original.csvPath;
            target.baseLaunchUTC = original.baseLaunchUTC;
            target.launchUTC = original.launchUTC;
            target.launchTimeJ2000Sec = original.launchTimeJ2000Sec;
            target.payloadType = type;
            for (VisibleWindowSummary window : original.visibleWindows) {
                if (type.equals(window.payloadType)) {
                    target.visibleWindows.add(window);
                }
            }
            result.targets.add(target);
        }
        return result;
    }

    /**
     * 流式写出新外层合同；内层调用原格式器，保留九位小数、UTC字面值、null及空数组。
     * 每组按原累计时长严格大于比较选优，并列保留首偏移；没有候选时best为null。
     * 不关闭调用方Writer，HTTP层负责刷新及底层流生命周期。
     */
    void writeJsonTo(Writer writer) throws IOException {
        try (JsonGenerator json = new JsonFactory().createGenerator(writer)
                .disable(JsonGenerator.Feature.AUTO_CLOSE_TARGET)) {
            json.writeStartObject();
            json.writeStringField("referenceUtc", source.referenceUtc);
            json.writeArrayFieldStart("payloadResults");
            for (Map.Entry<String, List<LaunchOffsetCalcResult>> entry : groups.entrySet()) {
                LaunchOffsetCalcResult best = null;
                for (LaunchOffsetCalcResult result : entry.getValue()) {
                    if (best == null || result.totalObservableDurationSec() > best.totalObservableDurationSec()) {
                        best = result;
                    }
                }
                json.writeStartObject();
                json.writeStringField("payloadType", entry.getKey());
                json.writeFieldName("best");
                if (best == null) json.writeNull();
                else json.writeRawValue(best.toJson());
                json.writeArrayFieldStart("allResults");
                for (LaunchOffsetCalcResult result : entry.getValue()) {
                    json.writeRawValue(result.toJson());
                }
                json.writeEndArray();
                json.writeEndObject();
            }
            json.writeEndArray();
            json.writeEndObject();
        }
    }
}
