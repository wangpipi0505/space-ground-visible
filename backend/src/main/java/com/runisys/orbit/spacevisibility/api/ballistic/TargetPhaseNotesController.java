package com.runisys.orbit.spacevisibility.api.ballistic;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.runisys.orbit.spacevisibility.application.ballistic.TargetPhaseNotesService;
import com.runisys.orbit.spacevisibility.application.ballistic.TargetPhaseNotesService.InvalidNote;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 接收一个目标的人工注记，提供同一份报告的 JSON 响应与附件下载。处理过程没有写入操作。 */
@RestController
@RequestMapping(value = "/api/v1/ballistic/phase-notes", consumes = MediaType.APPLICATION_JSON_VALUE,
        produces = MediaType.APPLICATION_JSON_VALUE)
public class TargetPhaseNotesController {
    private final TargetPhaseNotesService service;
    private final ObjectReader reader;

    /** 阅读器仅作用于本接口，保留请求的十进制有效位并检查 JSON 根对象之后的内容。 */
    public TargetPhaseNotesController(TargetPhaseNotesService service, ObjectMapper mapper) {
        this.service = service;
        reader = mapper.readerFor(JsonNode.class).with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS,
                DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    }

    /** 校验原始 JSON 并返回带 UTC 的单目标注记。先读取原始字节，避免通用消息转换器提前舍入秒数。 */
    @PostMapping("/validate")
    public ObjectNode validate(@RequestBody(required = false) byte[] body) {
        if (body == null || body.length == 0) {
            throw new InvalidNote("INVALID_REQUEST", null, "请求体须为单个 JSON 对象。");
        }
        JsonNode input;
        try {
            input = reader.readValue(body);
        } catch (IOException | NumberFormatException ex) {
            throw new InvalidNote("INVALID_REQUEST", null, "请求体须为有效的单个 JSON 对象。");
        }
        return service.report(input);
    }

    /** 验证成功后才写附件头。错误由局部异常处理器转换，浏览器可直接展示错误消息。 */
    @PostMapping("/export")
    public ResponseEntity<ObjectNode> export(@RequestBody(required = false) byte[] body) {
        ObjectNode result = validate(body);
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"phase-notes.json\"")
                .body(result);
    }

    /** 保留稳定错误码和可定位的字段名；根对象非法时省略字段名。 */
    @ExceptionHandler(InvalidNote.class)
    public ResponseEntity<Map<String, String>> invalid(InvalidNote exception) {
        Map<String, String> error = new LinkedHashMap<String, String>();
        error.put("code", exception.code);
        if (exception.field != null) {
            error.put("field", exception.field);
        }
        error.put("error", exception.getMessage());
        return ResponseEntity.badRequest().body(error);
    }
}
