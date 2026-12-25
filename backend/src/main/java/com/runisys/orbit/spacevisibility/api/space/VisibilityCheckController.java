package com.runisys.orbit.spacevisibility.api.space;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.runisys.orbit.spacevisibility.application.space.VisibilityCheckService;
import com.runisys.orbit.spacevisibility.application.space.VisibilityCheckService.CheckRow;
import com.runisys.orbit.spacevisibility.application.space.contract.VisibilityCheckRequest.CheckRequest;
import com.runisys.orbit.spacevisibility.domain.space.visibility.VisibilityCondition;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 2.5 目标是否可见验证接口的 HTTP 边界（改动方案 B1/T36 新增）。
 *
 * <p>路径沿用既有 {@code /api/v1/space} 前缀与控制器风格：参数非法返回 400（中文
 * {@code error} 文案，{@code code=INVALID_ARGUMENT}，由既有全局异常边界
 * {@code ApiExceptionHandler} 统一转换），服务异常返回 500。请求体绑定错误按既有空间搜索
 * 入口的先例在本控制器内转为参数错误。成功输出按（卫星 × 载荷 × 目标）逐行给出距离、
 * 天底离轴角 α、LVLH 方位角 λ、俯仰角 E、太阳夹角 θ、矢量法视线角速度 ω、判定与首个
 * 未满足条件名（B1/T36 冻结契约，条件名集与窗口接口统一）。</p>
 */
@RestController
@RequestMapping("/api/v1/space")
public class VisibilityCheckController {

    /** 角度类输出统一保留 6 位小数（B1 契约）；距离输出双精度米、不取整。 */
    private static final int ANGLE_SCALE = 6;

    private final VisibilityCheckService service;

    public VisibilityCheckController(VisibilityCheckService service) {
        this.service = service;
    }

    /**
     * 单时刻可见性验证：直查判定，不做窗口扫描。
     *
     * @param request 红方卫星数组、蓝方三类目标与仿真时刻（ISO-8601 UTC）
     * @return 仿真时刻回显与逐行判定结果
     */
    @PostMapping(value = "/visibility-check", consumes = "application/json", produces = "application/json")
    public ObjectNode check(@RequestBody CheckRequest request) {
        List<CheckRow> rows = service.check(request);
        ObjectNode response = JsonNodeFactory.instance.objectNode();
        // 时间回显保持 ISO-8601 UTC（Instant.toString 原样保留输入精度）。
        response.put("simulationTimeUtc", request.simulationTimeUtc.toString());
        ArrayNode results = response.putArray("results");
        for (CheckRow row : rows) {
            results.add(toRow(row));
        }
        return response;
    }

    /** 请求体非有效 JSON 或时间字段无法按 ISO UTC 解析时，按既有空间入口先例转为 400。 */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public ObjectNode invalidBody() {
        return JsonNodeFactory.instance.objectNode().put("code", "INVALID_ARGUMENT")
                .put("error", "请求须为有效 JSON，仿真时刻须为 ISO UTC 时间");
    }

    /** 单行输出：身份字段 + 几何量（角度 6 位小数、距离双精度米）+ 判定与条件名。 */
    private static ObjectNode toRow(CheckRow row) {
        ObjectNode node = JsonNodeFactory.instance.objectNode();
        node.put("satelliteId", row.getSatelliteId());
        node.put("satelliteName", row.getSatelliteName());
        node.put("payloadId", row.getPayloadId());
        node.put("payloadName", row.getPayloadName());
        node.put("payloadType", row.getPayloadType());
        node.put("targetId", row.getTargetId());
        node.put("targetName", row.getTargetName());
        node.put("targetType", row.getTargetType());
        node.put("distanceM", row.getResult().getDistanceM());
        node.put("alphaDeg", angle(row.getResult().getAlphaDeg()));
        node.put("azimuthDeg", angle(row.getResult().getAzimuthDeg()));
        node.put("elevationDeg", angle(row.getResult().getElevationDeg()));
        node.put("sunAvoidanceAngleDeg", angle(row.getResult().getSunAvoidanceAngleDeg()));
        node.put("lineOfSightRateDegPerSec", angle(row.getResult().getLineOfSightRateDegPerSec()));
        node.put("visible", row.getResult().isVisible());
        VisibilityCondition condition = row.getResult().getFirstFailedCondition();
        if (condition == null) {
            node.putNull("firstFailedCondition");
        } else {
            node.put("firstFailedCondition", condition.name());
        }
        return node;
    }

    /** 角度量按 B1 契约四舍五入到 6 位小数；几何量缺失（参考系不可构造等）输出 null。 */
    private static BigDecimal angle(Double value) {
        return value == null ? null : BigDecimal.valueOf(value).setScale(ANGLE_SCALE, RoundingMode.HALF_UP);
    }

    /** ω 为 double 基本类型：不可判定时为 0，同样按角度口径保留 6 位小数。 */
    private static BigDecimal angle(double value) {
        return BigDecimal.valueOf(value).setScale(ANGLE_SCALE, RoundingMode.HALF_UP);
    }
}
