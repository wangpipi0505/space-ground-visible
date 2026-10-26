package com.runisys.orbit.spacevisibility.application.space.catalog;

import static com.runisys.orbit.spacevisibility.application.space.catalog.CatalogFileParser.error;
import static com.runisys.orbit.spacevisibility.application.space.catalog.CatalogModels.*;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.runisys.orbit.spacevisibility.application.space.catalog.parser.TleCatalogReader;
import com.runisys.orbit.spacevisibility.infrastructure.space.catalog.CatalogRepository;
import com.runisys.orbit.spacevisibility.infrastructure.space.catalog.CatalogRepository.Snapshot;
import java.math.*;
import java.time.*;
import java.util.*;

/** 在一次目录快照上执行三态合并：未提供保留、null清空、其余覆盖。校验的是最终记录， 精度只约束本次提供的数值，不重写历史小数或非活动模型列。所有结果仅是可重校验的预览。 */
public class CatalogValidator {
    // 按MySQL 8.0官方文档保证范围定义本期可移植输入合同；不依赖H2更宽的日期容量。
    // DATETIME(3)先完成UTC毫秒HALF_UP，文档带小数秒的上界.499999对应本列最大毫秒.499。
    private static final Instant MYSQL_DATETIME_MIN = Instant.parse("1000-01-01T00:00:00Z");
    private static final Instant MYSQL_DATETIME_MAX = Instant.parse("9999-12-31T23:59:59.499Z");
    private static final LocalDate MYSQL_DATE_MIN = LocalDate.of(1000, 1, 1),
            MYSQL_DATE_MAX = LocalDate.of(9999, 12, 31);
    private final ObjectMapper mapper;

    public CatalogValidator(ObjectMapper mapper) {
        this.mapper = mapper;
    }
    /** 推导动作、别名和最终约束。C02 normalized已是米，严禁再次单位转换。 */
    public List<ValidatedRow> validate(
            ParsedFile parsed,
            CatalogType type,
            FileFormat format,
            ImportMode mode,
            String defaultBelong,
            Snapshot snapshot) {
        List<ValidatedRow> result = new ArrayList<>();
        Map<String, List<ValidatedRow>> keys = new LinkedHashMap<>();
        Map<String, List<ValidatedRow>> names = new HashMap<>();
        Map<String, ObjectNode> byKey = new HashMap<>();
        Map<String, List<ObjectNode>> byNorad = new HashMap<>(), byObject = new HashMap<>();
        for (ObjectNode old : snapshot.records) {
            byKey.put(old.path("catalogKey").asText(), old);
            if (old.hasNonNull("noradCatId"))
                byNorad.computeIfAbsent(old.get("noradCatId").asText(), k -> new ArrayList<>())
                        .add(old);
            if (old.hasNonNull("objectId"))
                byObject.computeIfAbsent(
                                old.get("objectId").asText().trim(), k -> new ArrayList<>())
                        .add(old);
        }
        Set<String> applicableFields = CatalogRepository.fields(type).keySet();
        for (Row row : parsed.getRows()) {
            List<Issue> issues = new ArrayList<>(row.getIssues());
            ObjectNode patch = row.getNormalized();
            normalizeEpoch(patch, issues);
            String key = patch.hasNonNull("catalogKey") ? patch.get("catalogKey").asText() : null;
            ObjectNode before = byKey.get(key);
            Map<String, ObjectNode> matches = new LinkedHashMap<>();
            Set<String> fileNorads = new LinkedHashSet<>();
            boolean contradictoryTleIdentity = false;
            if (patch.hasNonNull("noradCatId")) fileNorads.add(patch.get("noradCatId").asText());
            // 结构化TLE可带错误声明号，外部冲突检查必须同时考虑双行中实际身份，不能静默修正声明。
            if (patch.hasNonNull("firstOrbit") && patch.hasNonNull("secondOrbit"))
                try {
                    JsonNode actualNorad =
                            TleCatalogReader.orbit(
                                            mapper,
                                            patch.get("firstOrbit").asText(),
                                            patch.get("secondOrbit").asText())
                                    .get("noradCatId");
                    fileNorads.add(actualNorad.asText());
                    contradictoryTleIdentity =
                            patch.hasNonNull("noradCatId")
                                    && !CatalogRepository.same(
                                            patch.get("noradCatId"), actualNorad);
                } catch (IllegalArgumentException ex) {
                    // 这里只补充候选身份；C02及最终合并校验负责格式ERROR，坏TLE不构造伪身份。
                }
            for (String identity : fileNorads)
                for (ObjectNode old : byNorad.getOrDefault(identity, Collections.emptyList()))
                    matches.put(old.path("id").asText(), old);
            if (patch.hasNonNull("objectId"))
                for (ObjectNode old :
                        byObject.getOrDefault(
                                patch.get("objectId").asText().trim(), Collections.emptyList()))
                    matches.put(old.path("id").asText(), old);
            List<ObjectNode> external = new ArrayList<>(matches.values());
            if (external.size() > 1)
                issues.add(error("catalogKey", "EXTERNAL_ID_AMBIGUOUS", "外部标识对应多条目录记录"));
            boolean externalConflict = false;
            for (ObjectNode match : external)
                if (before == null || !before.path("id").equals(match.path("id")))
                    externalConflict = true;
            // 声明号和TLE实际号矛盾时保留文件派生键，不能借唯一实际候选把错误行重定向到另一旧对象。
            if (!row.getRaw().has("catalogKey")
                    && external.size() == 1
                    && !contradictoryTleIdentity) {
                ObjectNode alias = external.get(0);
                if (before != null && !before.path("id").equals(alias.path("id")))
                    issues.add(error("catalogKey", "EXTERNAL_ID_CONFLICT", "派生键和外部标识属于不同记录"));
                else {
                    before = alias;
                    key = alias.path("catalogKey").asText();
                    patch.put("catalogKey", key);
                }
            } else if ((row.getRaw().has("catalogKey") || contradictoryTleIdentity)
                    && externalConflict)
                issues.add(error("catalogKey", "EXTERNAL_ID_CONFLICT", "明确稳定键与其他键外部标识冲突"));
            if (before != null && before.path("deleted").asInt() != 0)
                issues.add(error("catalogKey", "DELETED_KEY", "稳定键已软删除，请使用后续恢复入口"));
            String requested = patch.path("action").asText(null);
            if (mode == ImportMode.UPDATE_ONLY) {
                if ("INSERT".equals(requested))
                    issues.add(error("action", "MODE_CONFLICT", "UPDATE_ONLY禁止INSERT"));
                if (before == null)
                    issues.add(error("catalogKey", "KEY_NOT_FOUND", "UPDATE_ONLY目录键不存在"));
            } else {
                if ("INSERT".equals(requested) && before != null)
                    issues.add(error("catalogKey", "DUPLICATE_KEY", "显式INSERT键已存在"));
                if (("UPDATE".equals(requested) || "UNCHANGED".equals(requested)) && before == null)
                    issues.add(error("catalogKey", "KEY_NOT_FOUND", "显式更新键不存在"));
            }
            if (before == null && format == FileFormat.TLE) {
                if (!patch.has("name")) {
                    patch.put("name", key);
                    issues.add(
                            new Issue(Level.WARN, "name", "TLE_NAME_DEFAULTED", "双行TLE新建名称使用稳定键"));
                }
                if (type == CatalogType.TARGET && !patch.has("belong") && defaultBelong != null)
                    patch.put("belong", defaultBelong);
            }
            ObjectNode merged = before == null ? mapper.createObjectNode() : before.deepCopy();
            Iterator<Map.Entry<String, JsonNode>> entries = patch.fields();
            boolean changed = false;
            while (entries.hasNext()) {
                Map.Entry<String, JsonNode> e = entries.next();
                if (e.getKey().equals("action") || e.getKey().equals("catalogKey")) continue;
                if (!applicableFields.contains(e.getKey())) {
                    issues.add(error(e.getKey(), "FIELD_NOT_APPLICABLE", "字段不适用于当前目录类型"));
                    continue;
                }
                if (!CatalogRepository.same(merged.get(e.getKey()), e.getValue())) changed = true;
                merged.set(e.getKey(), e.getValue());
            }
            if ("UNCHANGED".equals(requested) && changed)
                issues.add(error("action", "UNCHANGED_CONFLICT", "声明UNCHANGED但最终值发生变化"));
            finalChecks(type, merged, patch, issues);
            String action = before == null ? "INSERT" : changed ? "UPDATE" : "UNCHANGED";
            if (merged.hasNonNull("name")) {
                String name = merged.get("name").asText();
                if (snapshot.names.contains(name)
                        && (before == null || !name.equals(before.path("name").asText())))
                    issues.add(new Issue(Level.WARN, "name", "DUPLICATE_NAME", "目录中已有同名对象"));
            }
            if (type == CatalogType.TARGET
                    && patch.hasNonNull("belong")
                    && !snapshot.belongs.contains(patch.get("belong").asText()))
                issues.add(new Issue(Level.WARN, "belong", "NEW_BELONG", "新增归属编码，请确认字典含义"));
            ValidatedRow value = new ValidatedRow(row, key, action, before, issues);
            result.add(value);
            if (key != null) keys.computeIfAbsent(key, k -> new ArrayList<>()).add(value);
            if (merged.hasNonNull("name"))
                names.computeIfAbsent(merged.get("name").asText(), k -> new ArrayList<>())
                        .add(value);
        }
        for (List<ValidatedRow> duplicates : keys.values())
            if (duplicates.size() > 1) {
                StringJoiner numbers = new StringJoiner(",");
                for (ValidatedRow r : duplicates) numbers.add(Integer.toString(r.row.getRowNo()));
                for (ValidatedRow r : duplicates)
                    r.issues.add(error("catalogKey", "DUPLICATE_KEY", "文件重复稳定键，涉及行：" + numbers));
            }
        for (List<ValidatedRow> duplicates : names.values())
            if (duplicates.size() > 1)
                for (ValidatedRow r : duplicates)
                    r.issues.add(new Issue(Level.WARN, "name", "DUPLICATE_NAME", "文件中存在同名对象"));
        for (ValidatedRow r : result)
            r.status = r.has(Level.ERROR) ? "ERROR" : r.has(Level.WARN) ? "WARN" : "VALID";
        return result;
    }
    /** DATETIME(3)只保存毫秒，HALF_UP显式规范化本次历元，原TLE及raw保持完整精度供确认。 */
    private void normalizeEpoch(ObjectNode patch, List<Issue> issues) {
        if (!patch.hasNonNull("epochTime")) return;
        try {
            String original = patch.get("epochTime").asText();
            Instant instant = Instant.parse(original);
            BigDecimal millis =
                    BigDecimal.valueOf(instant.getEpochSecond())
                            .add(BigDecimal.valueOf(instant.getNano(), 9))
                            .movePointRight(3);
            String effective =
                    Instant.ofEpochMilli(millis.setScale(0, RoundingMode.HALF_UP).longValueExact())
                            .toString();
            Instant effectiveInstant = Instant.parse(effective);
            if (effectiveInstant.isBefore(MYSQL_DATETIME_MIN)
                    || effectiveInstant.isAfter(MYSQL_DATETIME_MAX))
                issues.add(
                        error(
                                "epochTime",
                                "MYSQL_DATETIME_RANGE",
                                "本次历元舍入后超出MySQL文档保证的DATETIME(3)范围：1000-01-01T00:00:00.000Z至9999-12-31T23:59:59.499Z"));
            if (!instant.equals(effectiveInstant)) {
                patch.put("epochTime", effective);
                issues.add(
                        new Issue(
                                Level.WARN,
                                "epochTime",
                                "TIME_PRECISION_NORMALIZED",
                                "历元按UTC毫秒HALF_UP规范化，原值=" + original + "，有效值=" + effective));
            }
        } catch (Exception ex) {
            issues.add(error("epochTime", "INVALID_TIME", "历元超出可存储范围"));
        }
    }

    private void finalChecks(CatalogType type, ObjectNode n, ObjectNode patch, List<Issue> issues) {
        required(n, issues, "name");
        if (type == CatalogType.STATION) {
            required(
                    n,
                    issues,
                    "longitudeDeg",
                    "latitudeDeg",
                    "heightM",
                    "minElevationDeg",
                    "maxElevationDeg");
            range(n, issues, "longitudeDeg", -180, 180, false, false);
            range(n, issues, "latitudeDeg", -90, 90, false, false);
            range(n, issues, "minElevationDeg", 0, 90, false, false);
            range(n, issues, "maxElevationDeg", 0, 90, false, false);
            if (n.hasNonNull("minElevationDeg")
                    && n.hasNonNull("maxElevationDeg")
                    && n.get("minElevationDeg")
                                    .decimalValue()
                                    .compareTo(n.get("maxElevationDeg").decimalValue())
                            > 0)
                issues.add(error("minElevationDeg", "OUT_OF_RANGE", "最终最小仰角大于最大仰角"));
        } else {
            required(n, issues, "modelType", "epochTime");
            String model = n.path("modelType").asText();
            if ("TLE_SGP4".equals(model)) {
                required(n, issues, "firstOrbit", "secondOrbit");
                if (n.hasNonNull("firstOrbit") && n.hasNonNull("secondOrbit"))
                    try {
                        ObjectNode orbit =
                                TleCatalogReader.orbit(
                                        mapper,
                                        n.get("firstOrbit").asText(),
                                        n.get("secondOrbit").asText());
                        if (n.hasNonNull("noradCatId")
                                && !CatalogRepository.same(
                                        n.get("noradCatId"), orbit.get("noradCatId")))
                            issues.add(
                                    error(
                                            "noradCatId",
                                            "TLE_NORAD_MISMATCH",
                                            "最终声明或历史NORAD="
                                                    + n.get("noradCatId").asText()
                                                    + "，与双行TLE实际NORAD="
                                                    + orbit.get("noradCatId").asText()
                                                    + "不一致"));
                    } catch (IllegalArgumentException ex) {
                        issues.add(error("firstOrbit", "INVALID_TLE", "最终TLE轨道组无效"));
                    }
                for (String field :
                        Arrays.asList(
                                "semiMajorAxisM",
                                "eccentricity",
                                "inclinationDeg",
                                "raanDeg",
                                "argPeriapsisDeg",
                                "meanAnomalyDeg"))
                    if (patch.hasNonNull(field))
                        issues.add(error(field, "MODEL_CONFLICT", "TLE模型不能提供新的六根数值；历史非活动列可保留"));
            } else if ("KEPLER_6".equals(model)) {
                required(
                        n,
                        issues,
                        "semiMajorAxisM",
                        "eccentricity",
                        "inclinationDeg",
                        "raanDeg",
                        "argPeriapsisDeg",
                        "meanAnomalyDeg");
                range(n, issues, "semiMajorAxisM", 0, Double.MAX_VALUE, true, false);
                range(n, issues, "eccentricity", 0, 1, false, true);
                range(n, issues, "inclinationDeg", 0, 180, false, false);
                for (String angle : Arrays.asList("raanDeg", "argPeriapsisDeg", "meanAnomalyDeg"))
                    range(n, issues, angle, 0, 360, false, true);
            } else if (n.hasNonNull("modelType"))
                issues.add(error("modelType", "INVALID_ENUM", "最终轨道模型无效"));
            range(n, issues, "weightKg", 0, Double.MAX_VALUE, false, false);
            if (type == CatalogType.TARGET) required(n, issues, "belong");
        }
        Iterator<Map.Entry<String, JsonNode>> fields = patch.fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> e = fields.next();
            String f = e.getKey();
            JsonNode v = e.getValue();
            if (v.isNull()) continue;
            if (v.isNumber()) {
                int precision = 22, scale = 6;
                if (f.equals("noradCatId")) continue;
                if (f.equals("eccentricity")) scale = 12;
                if (Arrays.asList(
                                "longitudeDeg",
                                "latitudeDeg",
                                "heightM",
                                "minElevationDeg",
                                "maxElevationDeg")
                        .contains(f)) precision = 10;
                if (Arrays.asList("heightM", "minElevationDeg", "maxElevationDeg").contains(f))
                    scale = 2;
                BigDecimal d = v.decimalValue().stripTrailingZeros();
                int fraction = Math.max(0, d.scale()),
                        integer = Math.max(0, d.precision() - d.scale());
                if (fraction > scale || integer > precision - scale)
                    issues.add(
                            error(
                                    f,
                                    "NUMBER_PRECISION",
                                    "新值超出数据库DECIMAL(" + precision + "," + scale + ")精度"));
            }
            if (f.equals("launchDate"))
                try {
                    LocalDate date = LocalDate.parse(v.asText());
                    if (date.isBefore(MYSQL_DATE_MIN) || date.isAfter(MYSQL_DATE_MAX))
                        issues.add(
                                error(
                                        f,
                                        "MYSQL_DATE_RANGE",
                                        "本次发射日期超出MySQL文档保证的DATE范围：1000-01-01至9999-12-31"));
                } catch (DateTimeException ex) {
                    issues.add(error(f, "INVALID_DATE", "发射日期无效"));
                }
            if (f.equals("epochTime"))
                try {
                    if (Instant.parse(v.asText()).getNano() % 1000000 != 0)
                        issues.add(error(f, "TIME_PRECISION", "历元最多保留毫秒"));
                } catch (Exception ex) {
                    issues.add(error(f, "INVALID_TIME", "最终历元无效"));
                }
        }
        // 历史必填字符串为空白也不能因本次补丁省略而通过；其他历史字段保持原样。
        for (String f : Arrays.asList("name", "belong", "firstOrbit", "secondOrbit"))
            if (n.hasNonNull(f) && n.get(f).isTextual() && n.get(f).asText().trim().isEmpty())
                issues.add(error(f, "REQUIRED_FIELD", "最终字段不能为空白"));
    }

    private void required(ObjectNode n, List<Issue> issues, String... fields) {
        for (String f : fields)
            if (!n.hasNonNull(f) || n.get(f).isTextual() && n.get(f).asText().trim().isEmpty())
                issues.add(error(f, "REQUIRED_FIELD", "最终记录缺少必填字段"));
    }

    private void range(
            ObjectNode n,
            List<Issue> issues,
            String field,
            double min,
            double max,
            boolean minExclusive,
            boolean maxExclusive) {
        if (!n.hasNonNull(field)) return;
        JsonNode value = n.get(field);
        if (!value.isNumber()) {
            issues.add(error(field, "INVALID_NUMBER", "最终值必须是数值"));
            return;
        }
        BigDecimal d = value.decimalValue(),
                lo = BigDecimal.valueOf(min),
                hi = BigDecimal.valueOf(max);
        if (d.compareTo(lo) < 0
                || minExclusive && d.compareTo(lo) == 0
                || d.compareTo(hi) > 0
                || maxExclusive && d.compareTo(hi) == 0)
            issues.add(error(field, "OUT_OF_RANGE", "最终数值超出允许范围"));
    }
    /** 持久化行使用原始/补丁/之前快照；不生成C04才有权保存的after快照。 */
    public static final class ValidatedRow {
        public final Row row;
        public final String key, action;
        public final ObjectNode before;
        public final List<Issue> issues;
        public String status;

        public ValidatedRow(
                Row row, String key, String action, ObjectNode before, List<Issue> issues) {
            this.row = row;
            this.key = key;
            this.action = action;
            this.before = before;
            this.issues = issues;
        }

        public boolean has(Level level) {
            return issues.stream().anyMatch(i -> i.getLevel() == level);
        }
    }
}
