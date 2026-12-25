package com.runisys.orbit.spacevisibility.api.space;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.runisys.orbit.spacevisibility.application.space.VisibilityWindowsService;
import com.runisys.orbit.spacevisibility.application.space.VisibilityWindowsService.Computation;
import com.runisys.orbit.spacevisibility.application.space.VisibilityWindowsService.DetailWindow;
import com.runisys.orbit.spacevisibility.application.space.VisibilityWindowsService.SatelliteWindows;
import com.runisys.orbit.spacevisibility.application.space.contract.VisibilityWindowsRequest.WindowsRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 2.1 目标可见窗口计算接口的 HTTP 边界（改动方案 B3/T38 新增）。
 *
 * <p>路径沿用既有 {@code /api/v1/space} 前缀与控制器风格：参数非法返回 400（中文
 * {@code error} 文案，{@code code=INVALID_ARGUMENT}，由既有全局异常边界统一转换），服务异常
 * 返回 500；请求体绑定错误按既有空间搜索入口先例在本控制器内转为参数错误。响应输出
 * 行头卫星列表（名称、目标数量、观测总时长）+ 窗口详情行（目标、载荷类型对空/对地、起止、
 * 时长），并按 B4 元数据口径回显 {@code propagationMode}（缺省请求同样返回默认档位
 * {@code J2_RK4}）与生效扫描步长。</p>
 */
@RestController
@RequestMapping("/api/v1/space")
public class VisibilityWindowsController {

    private final VisibilityWindowsService service;

    public VisibilityWindowsController(VisibilityWindowsService service) {
        this.service = service;
    }

    /**
     * 目标可见窗口计算：按"开始时间 + 结束时间/时长"扫描红方卫星对蓝方三类目标的可见窗口。
     *
     * @param request 红方卫星数组（propMode 显式指定）、蓝方目标数组、时间输入与可选档位/步长
     * @return 生效元数据回显与逐卫星窗口结果
     */
    @PostMapping(value = "/visibility-windows", consumes = "application/json", produces = "application/json")
    public ObjectNode windows(@RequestBody WindowsRequest request) {
        Computation computation = service.compute(request);
        ObjectNode response = JsonNodeFactory.instance.objectNode();
        // B4 元数据口径：propagationMode 为向后兼容的格式扩展，缺省请求也返回默认档位。
        response.put("propagationMode", computation.propagationMode);
        // M1：高保真档位附带力模型/数据溯源元数据与天气新鲜度提示；其余档位不输出该对象。
        if (computation.propagationDetails != null) {
            com.fasterxml.jackson.databind.node.ObjectNode details = response.putObject("propagationDetails");
            details.put("gravityFieldId", computation.propagationDetails.gravityFieldId);
            details.put("gravityFileName", computation.propagationDetails.gravityFileName);
            details.put("spaceWeatherFileName", computation.propagationDetails.spaceWeatherFileName);
            details.put("spaceWeatherLastObservedUtc", computation.propagationDetails.spaceWeatherLastObservedUtc);
            details.put("spaceWeatherLastDailyPredictedUtc",
                    computation.propagationDetails.spaceWeatherLastDailyPredictedUtc);
            details.put("forceModelDefaults", computation.propagationDetails.forceModelDefaults);
            com.fasterxml.jackson.databind.node.ArrayNode warnings = details.putArray("weatherWarnings");
            for (String warning : computation.propagationDetails.weatherWarnings) {
                warnings.add(warning);
            }
        }
        // 时间回显保持 ISO-8601 UTC（Instant.toString 原样保留输入精度；时长输入回显推算结束时刻）。
        response.put("startTimeUtc", computation.startTimeUtc.toString());
        response.put("endTimeUtc", computation.endTimeUtc.toString());
        response.put("coarseStepSec", computation.coarseStepSec);
        response.put("fineStepSec", computation.fineStepSec);
        ArrayNode satellites = response.putArray("satellites");
        for (SatelliteWindows satellite : computation.satellites) {
            satellites.add(toSatellite(satellite));
        }
        return response;
    }

    /** 请求体非有效 JSON 或时间字段无法按 ISO UTC 解析时，按既有空间入口先例转为 400。 */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public ObjectNode invalidBody() {
        return JsonNodeFactory.instance.objectNode().put("code", "INVALID_ARGUMENT")
                .put("error", "请求须为有效 JSON，开始/结束时间须为 ISO UTC 时间");
    }

    /** 行头卫星输出：身份 + 目标数量 + 观测总时长 + 窗口详情行数组（零窗口卫星同样输出）。 */
    private static ObjectNode toSatellite(SatelliteWindows satellite) {
        ObjectNode node = JsonNodeFactory.instance.objectNode();
        node.put("satelliteId", satellite.satelliteId);
        node.put("satelliteName", satellite.satelliteName);
        node.put("targetCount", satellite.targetCount);
        node.put("totalVisibleDurationSec", satellite.totalVisibleDurationSec);
        ArrayNode windows = node.putArray("windows");
        for (DetailWindow window : satellite.windows) {
            windows.add(toWindow(window));
        }
        return node;
    }

    /** 窗口详情行输出：目标身份 + 载荷类型（对空/对地原始码）+ 起止（ISO UTC）+ 时长（秒）。 */
    private static ObjectNode toWindow(DetailWindow window) {
        ObjectNode node = JsonNodeFactory.instance.objectNode();
        node.put("targetId", window.targetId);
        node.put("targetName", window.targetName);
        node.put("targetType", window.targetType);
        node.put("payloadId", window.payloadId);
        node.put("payloadName", window.payloadName);
        node.put("payloadType", window.payloadType);
        node.put("startTimeUtc", window.startTimeUtc.toString());
        node.put("endTimeUtc", window.endTimeUtc.toString());
        node.put("durationSec", window.durationSec);
        return node;
    }
}
