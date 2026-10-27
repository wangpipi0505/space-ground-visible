package com.runisys.orbit.spacevisibility.application.space.catalog;

import static com.runisys.orbit.spacevisibility.application.space.catalog.CatalogFileParser.*;
import static com.runisys.orbit.spacevisibility.application.space.catalog.CatalogModels.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.runisys.orbit.spacevisibility.application.space.catalog.parser.TleCatalogReader;
import java.math.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.*;

/** 只校验文件内可判断的局部约束。缺失不补null，CLEAR原样保留，库内合并后必填交给C03。 */
public final class CatalogRowNormalizer {
    private static final Set<String> FIELDS =
            new HashSet<>(
                    Arrays.asList(
                            "action",
                            "catalogKey",
                            "name",
                            "noradCatId",
                            "objectId",
                            "modelType",
                            "epochTime",
                            "firstOrbit",
                            "secondOrbit",
                            "semiMajorAxisKm",
                            "eccentricity",
                            "inclinationDeg",
                            "raanDeg",
                            "argPeriapsisDeg",
                            "meanAnomalyDeg",
                            "belong",
                            "country",
                            "weightKg",
                            "launchDate",
                            "rcsSize",
                            "comment",
                            "longitudeDeg",
                            "latitudeDeg",
                            "heightM",
                            "minElevationDeg",
                            "maxElevationDeg"));
    private static final Set<String> NUMBERS =
            new HashSet<>(
                    Arrays.asList(
                            "semiMajorAxisKm",
                            "eccentricity",
                            "inclinationDeg",
                            "raanDeg",
                            "argPeriapsisDeg",
                            "meanAnomalyDeg",
                            "weightKg",
                            "longitudeDeg",
                            "latitudeDeg",
                            "heightM",
                            "minElevationDeg",
                            "maxElevationDeg"));
    private final ObjectMapper mapper;

    public CatalogRowNormalizer(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    public static boolean isOfficial(String field) {
        return FIELDS.contains(field);
    }

    /**
     * 逐字段执行白名单、三态、类型、标识、时间和局部数值约束；非法字段只产生行错误。 半长轴唯一入口是公里，精确乘1000后要求DECIMAL(22,6)，不借助double或舍入。
     * 库内必填与模型切换需要旧值，本方法不会以缺列为理由误判业务字段缺失。
     */
    public void normalize(Row row, CatalogType type, ImportMode mode) {
        ObjectNode raw = row.getRaw(), n = row.getNormalized();
        boolean oldUnits = raw.has("semiMajorAxisM") || raw.has("semiMajorAxis");
        if (oldUnits)
            row.getIssues()
                    .add(
                            error(
                                    "semiMajorAxisKm",
                                    raw.has("semiMajorAxisKm")
                                                    || raw.has("semiMajorAxisM")
                                                            && raw.has("semiMajorAxis")
                                            ? "UNIT_CONFLICT"
                                            : "INVALID_UNIT",
                                    "文件只接受公里字段semiMajorAxisKm"));
        Iterator<Map.Entry<String, JsonNode>> fields = raw.fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> e = fields.next();
            String f = e.getKey();
            JsonNode v = e.getValue();
            if (f.indexOf('\0') >= 0 || containsNul(v))
                row.getIssues().add(error(f, "NUL_CHARACTER", "字段名或值含NUL字符"));
            if (!FIELDS.contains(f)) {
                if (!f.equals("semiMajorAxisM") && !f.equals("semiMajorAxis"))
                    row.getIssues().add(new Issue(Level.WARN, f, "UNKNOWN_FIELD", "未知字段未用于目录补丁"));
                continue;
            }
            String target = f.equals("semiMajorAxisKm") ? "semiMajorAxisM" : f;
            if (v.isNull()) {
                n.putNull(target);
                continue;
            }
            try {
                if (!v.isTextual() && !v.isNumber()) throw bad("INVALID_TYPE", "字段必须是字符串或数值");
                String s = v.asText();
                checkCell(s.length());
                if (s.indexOf('\0') >= 0) throw bad("NUL_CHARACTER", "字段含NUL字符");
                if (s.trim().isEmpty()) throw bad("EMPTY_STRING", "空字符串不能表达清空，请使用null");
                if (NUMBERS.contains(f)) {
                    BigDecimal d = decimal(v);
                    range(f, d);
                    if (f.equals("semiMajorAxisKm")) {
                        d =
                                d.multiply(new BigDecimal("1000"))
                                        .setScale(6, RoundingMode.UNNECESSARY);
                        if (d.precision() > 22)
                            throw bad("NUMBER_PRECISION", "米值超过DECIMAL(22,6)容量");
                    }
                    n.put(target, d);
                    continue;
                }
                if (f.equals("noradCatId")) {
                    if (!s.matches("[0-9]+")) throw bad("INVALID_NORAD", "NORAD必须为正整数");
                    long id;
                    try {
                        id = Long.parseLong(s);
                    } catch (NumberFormatException ex) {
                        throw bad("INVALID_NORAD", "NORAD超出long容量");
                    }
                    if (id <= 0) throw bad("INVALID_NORAD", "NORAD必须为正整数");
                    n.put(f, id);
                    continue;
                }
                if (!v.isTextual()) throw bad("INVALID_TYPE", "字段必须为字符串");
                int max =
                        f.equals("catalogKey")
                                ? 128
                                : f.equals("objectId")
                                        ? 64
                                        : Arrays.asList("belong", "country", "rcsSize").contains(f)
                                                ? 50
                                                : 255;
                if (s.length() > max) throw bad("TOO_LONG", "字段超过最大长度" + max);
                if (f.equals("catalogKey")
                        && (!s.matches("[A-Za-z0-9._:-]{1,128}")
                                || s.equals(".")
                                || s.equals(".."))) throw bad("INVALID_KEY", "稳定键字符集无效");
                if (f.equals("modelType") && !Arrays.asList("KEPLER_6", "TLE_SGP4").contains(s)
                        || f.equals("action")
                                && !Arrays.asList("INSERT", "UPDATE", "UNCHANGED").contains(s))
                    throw bad("INVALID_ENUM", "枚举值不在文件允许范围");
                if (f.equals("action") && mode == ImportMode.UPDATE_ONLY && s.equals("INSERT"))
                    throw bad("MODE_CONFLICT", "UPDATE_ONLY不能声明INSERT");
                if (f.equals("epochTime")) {
                    try {
                        s = OffsetDateTime.parse(s).toInstant().toString();
                    } catch (Exception ex) {
                        throw bad("INVALID_TIME", "历元须为含时区的ISO-8601时间");
                    }
                }
                if (f.equals("launchDate")) {
                    try {
                        s =
                                LocalDate.parse(
                                                s,
                                                DateTimeFormatter.ofPattern("uuuu-MM-dd")
                                                        .withResolverStyle(ResolverStyle.STRICT))
                                        .toString();
                    } catch (Exception ex) {
                        throw bad("INVALID_DATE", "日期必须为有效yyyy-MM-dd");
                    }
                }
                n.put(f, s);
            } catch (CatalogException ex) {
                row.getIssues().add(error(f, ex.getCode(), ex.getMessage()));
            } catch (ArithmeticException ex) {
                row.getIssues().add(error(f, "NUMBER_PRECISION", "数值无法无损表示为米值6位小数"));
            }
        }
        if (!n.hasNonNull("catalogKey")) {
            String external =
                    n.hasNonNull("noradCatId")
                            ? n.get("noradCatId").asText()
                            : n.hasNonNull("objectId") ? n.get("objectId").asText() : null;
            if (!raw.has("catalogKey") && external != null && type != CatalogType.STATION) {
                String key = (type == CatalogType.SATELLITE ? "SAT-" : "TGT-") + external;
                if (key.matches("[A-Za-z0-9._:-]{1,128}")) n.put("catalogKey", key);
                else row.getIssues().add(error("catalogKey", "INVALID_KEY", "生成的稳定键字符集或长度无效"));
            } else
                row.getIssues()
                        .add(
                                error(
                                        "catalogKey",
                                        "CATALOG_KEY_REQUIRED",
                                        "需要稳定键或NORAD/OBJECT_ID；不得由名称生成"));
        }
        boolean first = raw.has("firstOrbit"), second = raw.has("secondOrbit");
        if (first != second
                || first && (raw.get("firstOrbit").isNull() != raw.get("secondOrbit").isNull()))
            row.getIssues().add(error("firstOrbit", "TLE_PAIR_REQUIRED", "TLE轨道组必须同时提供或同时清空"));
        else if (first
                && !raw.get("firstOrbit").isNull()
                && n.hasNonNull("firstOrbit")
                && n.hasNonNull("secondOrbit")) {
            try {
                ObjectNode tle =
                        TleCatalogReader.orbit(
                                mapper,
                                n.get("firstOrbit").asText(),
                                n.get("secondOrbit").asText());
                // 只有NOT_PROVIDED可推导。显式SET需要一致，CLEAR必须保留，不能被派生值静默覆盖。
                for (String field : Arrays.asList("modelType", "epochTime")) {
                    if (!raw.has(field)) n.set(field, tle.get(field));
                    else if (raw.get(field).isNull())
                        row.getIssues()
                                .add(error(field, "REQUIRED_FIELD_CLEARED", "有效TLE轨道组不能清空模型或历元"));
                    else if (n.hasNonNull(field) && !n.get(field).equals(tle.get(field)))
                        row.getIssues()
                                .add(
                                        error(
                                                field,
                                                field.equals("modelType")
                                                        ? "MODEL_CONFLICT"
                                                        : "TLE_EPOCH_CONFLICT",
                                                "显式元数据与TLE轨道组不一致"));
                }
            } catch (IllegalArgumentException ex) {
                row.getIssues().add(error("firstOrbit", "INVALID_TLE", ex.getMessage()));
            }
        }
        if (n.hasNonNull("modelType")
                && n.get("modelType").asText().equals("TLE_SGP4")
                && n.hasNonNull("semiMajorAxisM"))
            row.getIssues().add(error("semiMajorAxisKm", "MODEL_CONFLICT", "TLE模型不能提供半长轴"));
        if (n.hasNonNull("minElevationDeg")
                && n.hasNonNull("maxElevationDeg")
                && n.get("minElevationDeg")
                                .decimalValue()
                                .compareTo(n.get("maxElevationDeg").decimalValue())
                        > 0)
            row.getIssues().add(error("minElevationDeg", "OUT_OF_RANGE", "最小仰角不能大于最大仰角"));
    }

    private static boolean containsNul(JsonNode root) {
        Deque<JsonNode> pending = new ArrayDeque<>();
        pending.push(root);
        while (!pending.isEmpty()) {
            JsonNode node = pending.pop();
            if (node.isTextual()) {
                checkCell(node.textValue().length());
                if (node.textValue().indexOf('\0') >= 0) return true;
            } else if (node.isObject()) {
                Iterator<Map.Entry<String, JsonNode>> it = node.fields();
                while (it.hasNext()) {
                    Map.Entry<String, JsonNode> e = it.next();
                    if (e.getKey().indexOf('\0') >= 0) return true;
                    pending.push(e.getValue());
                }
            } else if (node.isArray()) for (JsonNode item : node) pending.push(item);
        }
        return false;
    }

    private static CatalogException bad(String code, String message) {
        return new CatalogException(code, message);
    }

    private static BigDecimal decimal(JsonNode v) {
        try {
            String s = v.asText();
            if (!s.matches("[+-]?(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)(?:[eE][+-]?[0-9]+)?"))
                throw new NumberFormatException();
            BigDecimal d = new BigDecimal(s);
            if (Math.abs((long) d.scale()) > 1000 || d.precision() > 1000)
                throw new NumberFormatException();
            return d;
        } catch (NumberFormatException ex) {
            throw bad("INVALID_NUMBER", "必须为有限十进制数值");
        }
    }

    private static void range(String f, BigDecimal d) {
        BigDecimal min = null, max = null;
        boolean exclusiveMax = false, exclusiveMin = false;
        if (f.equals("semiMajorAxisKm")) {
            min = BigDecimal.ZERO;
            exclusiveMin = true;
        }
        if (f.equals("weightKg")) min = BigDecimal.ZERO;
        if (f.equals("eccentricity")) {
            min = BigDecimal.ZERO;
            max = BigDecimal.ONE;
            exclusiveMax = true;
        }
        if (f.equals("inclinationDeg")) {
            min = BigDecimal.ZERO;
            max = new BigDecimal("180");
        }
        if (Arrays.asList("raanDeg", "argPeriapsisDeg", "meanAnomalyDeg").contains(f)) {
            min = BigDecimal.ZERO;
            max = new BigDecimal("360");
            exclusiveMax = true;
        }
        if (f.equals("longitudeDeg")) {
            min = new BigDecimal("-180");
            max = new BigDecimal("180");
        }
        if (f.equals("latitudeDeg")) {
            min = new BigDecimal("-90");
            max = new BigDecimal("90");
        }
        if (f.equals("minElevationDeg") || f.equals("maxElevationDeg")) {
            min = BigDecimal.ZERO;
            max = new BigDecimal("90");
        }
        if (min != null && (d.compareTo(min) < 0 || exclusiveMin && d.compareTo(min) == 0)
                || max != null && (d.compareTo(max) > 0 || exclusiveMax && d.compareTo(max) == 0))
            throw bad("OUT_OF_RANGE", "数值超出字段允许范围");
    }
}
