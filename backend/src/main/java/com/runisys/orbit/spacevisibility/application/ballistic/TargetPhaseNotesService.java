package com.runisys.orbit.spacevisibility.application.ballistic;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.time.temporal.ChronoField;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import org.springframework.stereotype.Service;

/**
 * 将单个目标的人工阶段注记整理为版本 1 报告。所有时间均由同一显式 UTC 基准和十进制相对秒数换算。
 * 请求和输出仅保存在本次调用中，供界面预览、下载和集成方直接调用。
 */
@Service
public class TargetPhaseNotesService {
    private static final List<String> FIELDS = Arrays.asList("targetId", "targetName", "targetType", "baseLaunchUtc",
            "boostDurationSec", "glideStartSec", "glideEndSec", "reentryStartSec", "minimumAltitudeM");
    private static final DateTimeFormatter INPUT_UTC = new DateTimeFormatterBuilder()
            .appendValue(ChronoField.YEAR, 4).appendPattern("-MM-dd'T'HH:mm:ss")
            .optionalStart().appendFraction(ChronoField.NANO_OF_SECOND, 1, 3, true).optionalEnd()
            .appendLiteral('Z').toFormatter(Locale.ROOT).withResolverStyle(ResolverStyle.STRICT);
    private static final DateTimeFormatter REPORT_UTC = new DateTimeFormatterBuilder()
            .appendInstant(3).toFormatter(Locale.ROOT);
    private static final long MAX_UTC_MILLIS = Instant.parse("9999-12-31T23:59:59.999Z").toEpochMilli();

    /**
     * 验证注记并生成可直接序列化的报告。先校验字段形状，再依次校验基准、秒数、阶段顺序和海拔。
     * 两个入口共享此方法，因此同一份输入对应相同的字段、UTC 和首条错误。
     */
    public ObjectNode report(JsonNode input) {
        if (input == null || !input.isObject()) {
            throw new InvalidNote("INVALID_REQUEST", null, "请求体须为单个 JSON 对象。");
        }
        for (Iterator<String> names = input.fieldNames(); names.hasNext();) {
            String name = names.next();
            if (!FIELDS.contains(name)) {
                throw new InvalidNote("INVALID_REQUEST", name, "注记包含未知字段。");
            }
        }
        String type = input.path("targetType").textValue();
        boolean hasGlide = "HYPERSONIC".equals(type);
        if (!hasGlide && !"BALLISTIC".equals(type)) {
            throw new InvalidNote("INVALID_FIELD", "targetType", "目标类型须为 BALLISTIC 或 HYPERSONIC。");
        }
        validateShape(input, hasGlide);

        String id = input.get("targetId").textValue();
        if (id.codePoints().allMatch(ch -> Character.isWhitespace(ch) || Character.isSpaceChar(ch))) {
            throw new InvalidNote("INVALID_FIELD", "targetId", "目标标识不能为空白。");
        }
        Instant base = parseBaseUtc(input.get("baseLaunchUtc").textValue());
        // 检查秒数上界后再转整毫秒，可以区分时间越界与小数精度错误。
        BigDecimal maxSeconds = BigDecimal.valueOf(MAX_UTC_MILLIS - base.toEpochMilli(), 3);
        ObjectNode report = JsonNodeFactory.instance.objectNode();
        report.put("schemaVersion", 1);
        report.put("targetId", id);
        report.put("targetName", input.get("targetName").textValue());
        report.put("targetType", type);
        report.put("baseLaunchUtc", REPORT_UTC.format(base));
        ObjectNode phaseUtc = JsonNodeFactory.instance.objectNode();
        long boost = appendTime(input, report, phaseUtc, "boostDurationSec", "boostEndUtc", base, maxSeconds);
        long glideStart = 0L;
        long glideEnd = 0L;
        if (hasGlide) {
            glideStart = appendTime(input, report, phaseUtc, "glideStartSec", "glideStartUtc", base, maxSeconds);
            glideEnd = appendTime(input, report, phaseUtc, "glideEndSec", "glideEndUtc", base, maxSeconds);
        }
        long reentry = appendTime(input, report, phaseUtc, "reentryStartSec", "reentryStartUtc", base, maxSeconds);
        if (hasGlide && glideStart < boost) {
            throw new InvalidNote("INVALID_PHASE_ORDER", "glideStartSec", "滑翔开始不得早于助推结束。");
        }
        if (hasGlide && glideEnd <= glideStart) {
            throw new InvalidNote("INVALID_PHASE_ORDER", "glideEndSec", "滑翔结束须晚于滑翔开始。");
        }
        if (reentry < (hasGlide ? glideEnd : boost)) {
            throw new InvalidNote("INVALID_PHASE_ORDER", "reentryStartSec",
                    hasGlide ? "再入开始不得早于滑翔结束。" : "再入开始不得早于助推结束。");
        }
        JsonNode altitude = input.get("minimumAltitudeM");
        if (!Double.isFinite(altitude.doubleValue())) {
            throw new InvalidNote("INVALID_FIELD", "minimumAltitudeM", "最低海拔高度须为有限数值（米）。");
        }
        report.set("minimumAltitudeM", altitude);
        report.set("phaseUtc", phaseUtc);
        return report;
    }

    /** 校验按合同次序进行。高超类型提交两个滑翔字段；弹道类型须省略它们，包括值为 null 的键。 */
    private void validateShape(JsonNode input, boolean hasGlide) {
        for (String name : FIELDS) {
            boolean glideField = name.equals("glideStartSec") || name.equals("glideEndSec");
            JsonNode value = input.path(name);
            if (glideField && !hasGlide) {
                if (!value.isMissingNode()) {
                    throw new InvalidNote("INVALID_FIELD", name, "弹道类型的注记须省略滑翔字段。");
                }
                continue;
            }
            boolean text = name.equals("targetId") || name.equals("targetName")
                    || name.equals("targetType") || name.equals("baseLaunchUtc");
            if (text ? !value.isTextual() : !value.isNumber()) {
                throw new InvalidNote("INVALID_FIELD", name, name + (text ? " 须为字符串。" : " 须为 JSON 数值。"));
            }
        }
    }

    /** 严格使用日历年份和 UTC 字面量，拒绝 24 时、闰秒和跨月归一化，输出总是固定三位毫秒。 */
    private Instant parseBaseUtc(String value) {
        try {
            LocalDateTime parsed = LocalDateTime.parse(value, INPUT_UTC);
            if (parsed.getYear() >= 100) {
                return parsed.toInstant(ZoneOffset.UTC);
            }
        } catch (DateTimeParseException ex) {
            // 将格式与日历错误统一映射为可定位的业务错误。
        }
        throw new InvalidNote("INVALID_UTC", "baseLaunchUtc", "请填写有效的 UTC 基准时刻（末尾 Z，最多三位毫秒）。");
    }

    /** 将相对秒精确转换为整毫秒，填入秒数和派生 UTC。形状检查已确保字段存在且为 JSON 数值。 */
    private long appendTime(JsonNode input, ObjectNode report, ObjectNode times, String name, String utcName,
                            Instant base, BigDecimal maxSeconds) {
        JsonNode value = input.get(name);
        // 部分 Jackson 2.10 数值节点会把过大的正负指数返回为无穷值，先处理再取十进制数。
        if (value.doubleValue() < 0) {
            throw new InvalidNote("INVALID_SECONDS", name, name + " 须为非负秒数。");
        }
        if (!Double.isFinite(value.doubleValue())) {
            throw new InvalidNote("TIME_OUT_OF_RANGE", name, name + " 超出可换算的时间范围。");
        }
        BigDecimal seconds = value.decimalValue().stripTrailingZeros();
        if (seconds.signum() < 0 || seconds.scale() > 3) {
            throw new InvalidNote("INVALID_SECONDS", name, name + " 须为非负秒数且精确到整毫秒。");
        }
        if (seconds.compareTo(maxSeconds) > 0) {
            throw new InvalidNote("TIME_OUT_OF_RANGE", name, name + " 超出可换算的时间范围。");
        }
        long millis = seconds.movePointRight(3).longValueExact();
        report.set(name, value);
        times.put(utcName, REPORT_UTC.format(base.plusMillis(millis)));
        return millis;
    }

    /** 注记输入错误。field 为空表示错误属于整个请求体。 */
    public static final class InvalidNote extends IllegalArgumentException {
        private static final long serialVersionUID = 1L;
        public final String code;
        public final String field;

        public InvalidNote(String code, String field, String message) {
            super(message);
            this.code = code;
            this.field = field;
        }
    }
}
