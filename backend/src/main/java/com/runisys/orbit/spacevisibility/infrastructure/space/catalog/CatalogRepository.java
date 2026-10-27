package com.runisys.orbit.spacevisibility.infrastructure.space.catalog;

import static com.runisys.orbit.spacevisibility.application.space.catalog.CatalogImportModels.*;
import static com.runisys.orbit.spacevisibility.application.space.catalog.CatalogModels.*;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.runisys.orbit.spacevisibility.application.space.catalog.CatalogValidator.ValidatedRow;
import com.runisys.orbit.spacevisibility.application.space.catalog.parser.TleCatalogReader;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.time.*;
import java.util.*;
import java.util.function.Consumer;
import org.springframework.jdbc.core.*;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** C03参数化持久化和只读目录快照。SQL标识符只来自固定映射；值全部绑定。 快照先锁目录状态、再分段读候选；完成结果先锁批次、原子替换行和统计，不写任何目录表。 */
public class CatalogRepository {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final ObjectMapper mapper;
    public static final Set<String> BATCH_STATUSES =
            Collections.unmodifiableSet(
                    new HashSet<>(
                            Arrays.asList(
                                    "UPLOADED",
                                    "PARSING",
                                    "PARSED",
                                    "VALIDATING",
                                    "VALIDATED",
                                    "VALIDATION_FAILED",
                                    "COMMITTING",
                                    "COMMIT_FAILED",
                                    "COMMITTED",
                                    "ROLLED_BACK",
                                    "SYSTEM")));

    public CatalogRepository(
            JdbcTemplate jdbc, PlatformTransactionManager manager, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(manager);
        this.mapper = mapper.copy().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
    }
    /** 原始请求及摘要可靠保存后才允许调度，目录版本始终不变。 */
    public void insert(
            String id,
            UploadRequest r,
            Actor actor,
            CatalogFileStorage.StoredFile file,
            String scope,
            String fingerprint) {
        jdbc.update(
                "INSERT INTO ZG_CATALOG_IMPORT_BATCH(ID_,CATALOG_TYPE_,FILE_FORMAT_,MODE_,FILE_NAME_,FILE_SHA256_,FILE_SIZE_,DEFAULT_BELONG_,STATUS_,VERSION_,OPERATOR_ID_,OPERATOR_NAME_,CREATED_AT_,IDEMPOTENCY_KEY_,REQUEST_SHA256_,SOURCE_NOTE_,ISSUES_JSON_) VALUES(?,?,?,?,?,?,?,?,?,0,?,?,CURRENT_TIMESTAMP,?,?,?,?)",
                id,
                r.type.name(),
                r.format.name(),
                r.mode.name(),
                r.filename,
                file.sha256,
                file.size,
                r.defaultBelong,
                "UPLOADED",
                actor.id,
                actor.name,
                scope,
                fingerprint,
                r.sourceNote,
                "[]");
    }
    /** 内部幂等索引查询只返回批次ID/请求摘要，摘要不属于公开批次视图。 */
    public Map<String, Object> findIdempotent(String scope) {
        List<Map<String, Object>> result =
                jdbc.queryForList(
                        "SELECT ID_ AS BATCH_ID,REQUEST_SHA256_ AS FINGERPRINT FROM ZG_CATALOG_IMPORT_BATCH WHERE IDEMPOTENCY_KEY_=?",
                        scope);
        if (result.isEmpty()) return null;
        Map<String, Object> value = new HashMap<>();
        result.get(0).forEach((k, v) -> value.put(k.toUpperCase(Locale.ROOT), v));
        return value;
    }

    public boolean duplicateFile(String id, CatalogType type, String sha, long size) {
        Timestamp since = Timestamp.from(Instant.now().minusSeconds(86400));
        return jdbc.queryForObject(
                        "SELECT COUNT(*) FROM ZG_CATALOG_IMPORT_BATCH WHERE ID_<>? AND CATALOG_TYPE_=? AND FILE_SHA256_=? AND FILE_SIZE_=? AND CREATED_AT_>=?",
                        Long.class,
                        id,
                        type.name(),
                        sha,
                        size,
                        since)
                > 0;
    }
    /** 公开视图使用固定camelCase字段，不含scope指纹、服务端路径或回滚权威快照。 */
    public ObjectNode batch(String id) {
        List<ObjectNode> values =
                jdbc.query(
                        "SELECT * FROM ZG_CATALOG_IMPORT_BATCH WHERE ID_=?",
                        (rs, n) -> batchView(rs, true),
                        id);
        if (values.isEmpty()) throw new CatalogException("BATCH_NOT_FOUND", "批次不存在", 404);
        return values.get(0);
    }

    private ObjectNode batchView(ResultSet rs, boolean detail) throws SQLException {
        ObjectNode n = mapper.createObjectNode();
        String[][] fields = {
            {"batchId", "ID_"},
            {"catalogType", "CATALOG_TYPE_"},
            {"format", "FILE_FORMAT_"},
            {"mode", "MODE_"},
            {"fileName", "FILE_NAME_"},
            {"fileSha256", "FILE_SHA256_"},
            {"fileSize", "FILE_SIZE_"},
            {"defaultBelong", "DEFAULT_BELONG_"},
            {"status", "STATUS_"},
            {"version", "VERSION_"},
            {"baseCatalogVersion", "BASE_CATALOG_VERSION_"},
            {"totalRows", "TOTAL_ROWS_"},
            {"validRows", "VALID_ROWS_"},
            {"errorRows", "ERROR_ROWS_"},
            {"warnRows", "WARN_ROWS_"},
            {"insertRows", "INSERT_ROWS_"},
            {"updateRows", "UPDATE_ROWS_"},
            {"unchangedRows", "UNCHANGED_ROWS_"},
            {"operatorId", "OPERATOR_ID_"},
            {"operatorName", "OPERATOR_NAME_"},
            {"sourceNote", "SOURCE_NOTE_"},
            {"createdAt", "CREATED_AT_"},
            {"validatedAt", "VALIDATED_AT_"},
            {"committedCatalogVersion", "COMMITTED_CATALOG_VERSION_"},
            {"committedAt", "COMMITTED_AT_"},
            {"rolledBackAt", "ROLLED_BACK_AT_"},
            {"rollbackOf", "ROLLBACK_OF_"},
            {"deleteRows", "DELETE_ROWS_"},
            {"snapshotSha256", "SNAPSHOT_SHA256_"}
        };
        for (String[] pair : fields) putSql(n, pair[0], rs.getObject(pair[1]));
        if (detail) n.set("issues", json(rs.getString("ISSUES_JSON_"), true));
        return n;
    }
    /** 状态和版本同一SQL改变。worker持有本机批次排他运行权，C04须使用同一批次锁协议。 */
    public void phase(String id, String status) {
        if (!BATCH_STATUSES.contains(status)) throw new CatalogException("INVALID_STATUS", "状态无效");
        tx.execute(
                s -> {
                    lockBatch(id);
                    if (!terminal(id))
                        jdbc.update(
                                "UPDATE ZG_CATALOG_IMPORT_BATCH SET STATUS_=?,VERSION_=VERSION_+1 WHERE ID_=?",
                                status,
                                id);
                    return null;
                });
    }
    /** 文件级失败保留原文件和已完整保存的旧预览；状态/文件问题原子发布，不泄露异常栈。 */
    public void fail(String id, Issue issue) {
        tx.execute(
                s -> {
                    lockBatch(id);
                    if (terminal(id)) return null;
                    ArrayNode issues = mapper.createArrayNode();
                    String old =
                            jdbc.queryForObject(
                                    "SELECT ISSUES_JSON_ FROM ZG_CATALOG_IMPORT_BATCH WHERE ID_=?",
                                    String.class,
                                    id);
                    for (JsonNode previous : json(old, true))
                        if (!"ERROR".equals(previous.path("level").asText())) issues.add(previous);
                    issues.add(mapper.valueToTree(issue));
                    jdbc.update(
                            "UPDATE ZG_CATALOG_IMPORT_BATCH SET STATUS_='VALIDATION_FAILED',VERSION_=VERSION_+1,ISSUES_JSON_=?,ERROR_MESSAGE_=?,VALIDATED_AT_=CURRENT_TIMESTAMP WHERE ID_=?",
                            encode(issues),
                            issue.getMessage(),
                            id);
                    return null;
                });
    }

    public void recoverInterrupted() {
        for (String id :
                jdbc.queryForList(
                        "SELECT ID_ FROM ZG_CATALOG_IMPORT_BATCH WHERE STATUS_ IN ('UPLOADED','PARSING','PARSED','VALIDATING')",
                        String.class))
            fail(id, new Issue(Level.ERROR, null, "INTERRUPTED", "上次进程中断，请重新校验"));
    }

    /** 结果替换事务只锁批次，不再获取目录锁，避免与后续提交的目录→批次顺序形成环。 */
    public void complete(
            String id, long catalogVersion, List<ValidatedRow> rows, List<Issue> issues) {
        tx.execute(
                s -> {
                    lockBatch(id);
                    if (terminal(id)) return null;
                    jdbc.update("DELETE FROM ZG_CATALOG_IMPORT_ROW WHERE BATCH_ID_=?", id);
                    // 与提交锁读一致，JDBC批量写每组至多400行，避免驱动参数/批次上限。
                    for (int start = 0; start < rows.size(); start += 400) {
                        List<ValidatedRow> segment =
                                rows.subList(start, Math.min(start + 400, rows.size()));
                        jdbc.batchUpdate(
                                "INSERT INTO ZG_CATALOG_IMPORT_ROW(BATCH_ID_,ROW_NO_,CATALOG_KEY_,ACTION_,STATUS_,BASE_ROW_VERSION_,RAW_JSON_,NORMALIZED_JSON_,BEFORE_JSON_,ERRORS_JSON_) VALUES(?,?,?,?,?,?,?,?,?,?)",
                                new BatchPreparedStatementSetter() {
                                    public int getBatchSize() {
                                        return segment.size();
                                    }

                                    public void setValues(PreparedStatement ps, int i)
                                            throws SQLException {
                                        ValidatedRow r = segment.get(i);
                                        Object[] args = {
                                            id,
                                            r.row.getRowNo(),
                                            r.key,
                                            r.action,
                                            r.status,
                                            r.before == null
                                                    ? null
                                                    : r.before.path("rowVersion").asLong(),
                                            encode(r.row.getRaw()),
                                            encode(r.row.getNormalized()),
                                            r.before == null ? null : encode(r.before),
                                            encode(r.issues)
                                        };
                                        for (int j = 0; j < args.length; j++)
                                            ps.setObject(j + 1, args[j]);
                                    }
                                });
                    }
                    int error = 0, warn = 0, insert = 0, update = 0, unchanged = 0;
                    for (ValidatedRow r : rows) {
                        if (r.has(Level.ERROR)) error++;
                        if (r.has(Level.WARN)) warn++;
                        if ("INSERT".equals(r.action)) insert++;
                        if ("UPDATE".equals(r.action)) update++;
                        if ("UNCHANGED".equals(r.action)) unchanged++;
                    }
                    boolean fileError = issues.stream().anyMatch(i -> i.getLevel() == Level.ERROR);
                    jdbc.update(
                            "UPDATE ZG_CATALOG_IMPORT_BATCH SET STATUS_=?,VERSION_=VERSION_+1,BASE_CATALOG_VERSION_=?,TOTAL_ROWS_=?,VALID_ROWS_=?,ERROR_ROWS_=?,WARN_ROWS_=?,INSERT_ROWS_=?,UPDATE_ROWS_=?,UNCHANGED_ROWS_=?,ISSUES_JSON_=?,ERROR_MESSAGE_=NULL,VALIDATED_AT_=CURRENT_TIMESTAMP WHERE ID_=?",
                            error == 0 && !fileError ? "VALIDATED" : "VALIDATION_FAILED",
                            catalogVersion,
                            rows.size(),
                            rows.size() - error,
                            error,
                            warn,
                            insert,
                            update,
                            unchanged,
                            encode(issues),
                            id);
                    return null;
                });
    }

    /** 重校验仅持批次锁，终态检查和UPLOADED更新原子，不在锁内获取目录锁或解析文件。 */
    public ObjectNode beginRevalidation(String id) {
        return tx.execute(
                s -> {
                    lockBatch(id);
                    if (terminal(id))
                        throw new CatalogException("IMPORT_CONFLICT", "此批次不能重新校验", 409);
                    jdbc.update(
                            "UPDATE ZG_CATALOG_IMPORT_BATCH SET STATUS_='UPLOADED',VERSION_=VERSION_+1 WHERE ID_=?",
                            id);
                    return batch(id);
                });
    }

    private boolean terminal(String id) {
        ObjectNode b = batch(id);
        return "SYSTEM".equals(b.path("format").asText())
                || Arrays.asList("COMMITTING", "COMMITTED", "ROLLED_BACK")
                        .contains(b.path("status").asText());
    }

    private void lockBatch(String id) {
        jdbc.queryForObject(
                "SELECT VERSION_ FROM ZG_CATALOG_IMPORT_BATCH WHERE ID_=? FOR UPDATE",
                Long.class,
                id);
    }
    /** 分页先求总数再读取，空页也保留total。long乘法保证大页码不产生负偏移。 */
    public ObjectNode rows(String id, int page, int size, String status, String keyword) {
        page(page, size);
        rowStatus(status);
        batch(id);
        List<Object> args = new ArrayList<>();
        args.add(id);
        String where = " WHERE BATCH_ID_=?";
        if (status != null) {
            where += " AND STATUS_=?";
            args.add(status);
        }
        if (keyword != null && !keyword.isEmpty()) {
            where += " AND (CATALOG_KEY_ LIKE ? ESCAPE '!' OR RAW_JSON_ LIKE ? ESCAPE '!')";
            String term = "%" + escape(keyword) + "%";
            args.add(term);
            args.add(term);
        }
        long total =
                jdbc.queryForObject(
                        "SELECT COUNT(*) FROM ZG_CATALOG_IMPORT_ROW" + where,
                        Long.class,
                        args.toArray());
        args.add(size);
        args.add(((long) page - 1) * size);
        List<ObjectNode> result =
                jdbc.query(
                        "SELECT * FROM ZG_CATALOG_IMPORT_ROW"
                                + where
                                + " ORDER BY ROW_NO_ LIMIT ? OFFSET ?",
                        (rs, n) -> rowView(rs),
                        args.toArray());
        return pageView(total, page, size, result);
    }

    private ObjectNode rowView(ResultSet rs) throws SQLException {
        ObjectNode n = mapper.createObjectNode();
        n.put("rowNo", rs.getInt("ROW_NO_"));
        n.put("catalogKey", rs.getString("CATALOG_KEY_"));
        n.put("action", rs.getString("ACTION_"));
        n.put("status", rs.getString("STATUS_"));
        putSql(n, "baseRowVersion", rs.getObject("BASE_ROW_VERSION_"));
        putSql(n, "rowVersionBefore", rs.getObject("ROW_VERSION_BEFORE_"));
        putSql(n, "rowVersionAfter", rs.getObject("ROW_VERSION_AFTER_"));
        n.set("after", json(rs.getString("AFTER_JSON_"), false));
        n.set("raw", json(rs.getString("RAW_JSON_"), false));
        n.set("normalized", json(rs.getString("NORMALIZED_JSON_"), false));
        n.set("before", json(rs.getString("BEFORE_JSON_"), false));
        n.set("errors", json(rs.getString("ERRORS_JSON_"), true));
        ArrayNode changed = n.putArray("changedFields"), cleared = n.putArray("clearedFields");
        Iterator<Map.Entry<String, JsonNode>> it = n.path("normalized").fields();
        while (it.hasNext()) {
            Map.Entry<String, JsonNode> e = it.next();
            if ("catalogKey".equals(e.getKey()) || "action".equals(e.getKey())) continue;
            JsonNode previous = n.path("before").get(e.getKey());
            if (!same(previous, e.getValue())) {
                changed.add(e.getKey());
                if (e.getValue().isNull()) cleared.add(e.getKey());
            }
        }
        return n;
    }
    /** 报告逐行回调完整数据，不使用UI的分页或20条提示上限。 */
    public void eachRow(String id, Consumer<ObjectNode> consumer) {
        batch(id);
        jdbc.query(
                "SELECT * FROM ZG_CATALOG_IMPORT_ROW WHERE BATCH_ID_=? ORDER BY ROW_NO_",
                (RowCallbackHandler) rs -> consumer.accept(rowView(rs)),
                id);
    }

    public ObjectNode history(
            CatalogType type,
            String status,
            Instant from,
            Instant to,
            String operator,
            Integer page,
            Integer size) {
        int p = page == null ? 1 : page, z = size == null ? 50 : size;
        page(p, z);
        if (status != null && !BATCH_STATUSES.contains(status))
            throw new CatalogException("INVALID_STATUS", "批次状态无效");
        if (from != null && to != null && from.isAfter(to))
            throw new CatalogException("INVALID_PARAMETER", "开始时间不能晚于结束时间");
        String where = " WHERE 1=1";
        List<Object> args = new ArrayList<>();
        if (type != null) {
            where += " AND CATALOG_TYPE_=?";
            args.add(type.name());
        }
        if (status != null) {
            where += " AND STATUS_=?";
            args.add(status);
        }
        if (from != null) {
            where += " AND CREATED_AT_>=?";
            args.add(Timestamp.from(from));
        }
        if (to != null) {
            where += " AND CREATED_AT_<=?";
            args.add(Timestamp.from(to));
        }
        if (operator != null) {
            where += " AND OPERATOR_ID_=?";
            args.add(operator);
        }
        long total =
                jdbc.queryForObject(
                        "SELECT COUNT(*) FROM ZG_CATALOG_IMPORT_BATCH" + where,
                        Long.class,
                        args.toArray());
        args.add(z);
        args.add(((long) p - 1) * z);
        // history使用显式投影，不从数据库读取大文件问题或逐行JSON。
        String columns =
                "ID_,CATALOG_TYPE_,FILE_FORMAT_,MODE_,FILE_NAME_,FILE_SHA256_,FILE_SIZE_,DEFAULT_BELONG_,STATUS_,VERSION_,BASE_CATALOG_VERSION_,TOTAL_ROWS_,VALID_ROWS_,ERROR_ROWS_,WARN_ROWS_,INSERT_ROWS_,UPDATE_ROWS_,UNCHANGED_ROWS_,OPERATOR_ID_,OPERATOR_NAME_,SOURCE_NOTE_,CREATED_AT_,VALIDATED_AT_,COMMITTED_CATALOG_VERSION_,COMMITTED_AT_,ROLLED_BACK_AT_,ROLLBACK_OF_,DELETE_ROWS_,SNAPSHOT_SHA256_";
        return pageView(
                total,
                p,
                z,
                jdbc.query(
                        "SELECT "
                                + columns
                                + " FROM ZG_CATALOG_IMPORT_BATCH"
                                + where
                                + " ORDER BY CREATED_AT_ DESC,ID_ LIMIT ? OFFSET ?",
                        (rs, n) -> batchView(rs, false),
                        args.toArray()));
    }

    public static void page(int p, int s) {
        if (p < 1 || s < 1 || s > 200)
            throw new CatalogException("INVALID_PAGE", "页码须>=1，页大小须1..200");
    }

    private void rowStatus(String status) {
        if (status != null && !Arrays.asList("VALID", "WARN", "ERROR").contains(status))
            throw new CatalogException("INVALID_STATUS", "行状态无效");
    }

    private String escape(String s) {
        return s.replace("!", "!!").replace("%", "!%").replace("_", "!_");
    }

    private ObjectNode pageView(long total, int p, int s, List<ObjectNode> records) {
        ObjectNode n = mapper.createObjectNode();
        n.put("total", total);
        n.put("pageNumber", p);
        n.put("pageSize", s);
        ArrayNode a = n.putArray("records");
        records.forEach(a::add);
        return n;
    }
    /** 固定映射的候选快照，单次短事务获取目录版本、所有候选和字典；每段最多400个绑定参数。 */
    public Snapshot snapshot(CatalogType type, List<Row> rows) {
        return tx.execute(
                s -> {
                    long version =
                            jdbc.queryForObject(
                                    "SELECT VERSION_ FROM ZG_CATALOG_STATE WHERE CATALOG_TYPE_=? FOR UPDATE",
                                    Long.class,
                                    type.name());
                    Map<String, String> fields = fields(type);
                    String table = table(type);
                    Set<Object> keys = new LinkedHashSet<>(),
                            norads = new LinkedHashSet<>(),
                            objects = new LinkedHashSet<>();
                    for (Row row : rows) {
                        ObjectNode n = row.getNormalized();
                        if (n.hasNonNull("catalogKey")) keys.add(n.get("catalogKey").asText());
                        if (n.hasNonNull("noradCatId")) norads.add(n.get("noradCatId").asLong());
                        // 同时查询合法文件TLE实际身份，防止结构化文件错误声明号掩盖另一稳定键的对象。
                        if (type != CatalogType.STATION
                                && n.hasNonNull("firstOrbit")
                                && n.hasNonNull("secondOrbit"))
                            try {
                                norads.add(
                                        TleCatalogReader.orbit(
                                                        mapper,
                                                        n.get("firstOrbit").asText(),
                                                        n.get("secondOrbit").asText())
                                                .get("noradCatId")
                                                .asLong());
                            } catch (IllegalArgumentException ex) {
                                // 候选读取不接管格式诊断；C02/最终校验会持久化INVALID_TLE，坏轨道不派生身份。
                            }
                        if (n.hasNonNull("objectId"))
                            objects.add(n.get("objectId").asText().trim());
                    }
                    Map<String, ObjectNode> candidates = new LinkedHashMap<>();
                    load(table, fields, "CATALOG_KEY_", keys, candidates);
                    if (type != CatalogType.STATION) {
                        load(table, fields, "NORAD_CAT_ID_", norads, candidates);
                        loadObjects(table, fields, objects, candidates);
                    }
                    Set<String> names =
                            new HashSet<>(
                                    jdbc.queryForList(
                                            "SELECT NAME_ FROM " + table + " WHERE DELETED_=0",
                                            String.class));
                    Set<String> belongs =
                            type == CatalogType.TARGET
                                    ? new HashSet<>(
                                            jdbc.queryForList(
                                                    "SELECT DISTINCT BELONG_ FROM "
                                                            + table
                                                            + " WHERE DELETED_=0 AND BELONG_ IS NOT NULL",
                                                    String.class))
                                    : Collections.emptySet();
                    return new Snapshot(
                            version, new ArrayList<>(candidates.values()), names, belongs);
                });
    }

    /**
     * OBJECT_ID身份沿用C01的Java trim(所有<=U+0020的两端字符)，不依赖SQL TRIM仅去空格的方言口径。
     * 先在同一快照事务读轻量ID/原标识并以Java过滤，再按匹配ID分段取完整前像；原列不改动。 ponytail:
     * 含OBJECT_ID的导入增加一次O(目录行数)轻量扫描，目录达到大规模后可另建规范身份索引， 不能在本项为优化而改变历史字段或把方言TRIM冒充Java trim。
     */
    private void loadObjects(
            String table,
            Map<String, String> fields,
            Set<Object> identities,
            Map<String, ObjectNode> out) {
        if (identities.isEmpty()) return;
        Set<Object> ids = new LinkedHashSet<>();
        jdbc.query(
                "SELECT ID_,OBJECT_ID_ FROM " + table + " WHERE OBJECT_ID_ IS NOT NULL",
                (RowCallbackHandler)
                        rs -> {
                            if (identities.contains(rs.getString("OBJECT_ID_").trim()))
                                ids.add(rs.getObject("ID_"));
                        });
        load(table, fields, "ID_", ids, out);
    }

    private void load(
            String table,
            Map<String, String> fields,
            String column,
            Set<Object> values,
            Map<String, ObjectNode> out) {
        List<Object> list = new ArrayList<>(values);
        for (int start = 0; start < list.size(); start += 400) {
            List<Object> part = list.subList(start, Math.min(start + 400, list.size()));
            String columns = String.join(",", fields.values());
            String placeholders = String.join(",", Collections.nCopies(part.size(), "?"));
            jdbc.query(
                    "SELECT "
                            + columns
                            + " FROM "
                            + table
                            + " WHERE "
                            + column
                            + " IN ("
                            + placeholders
                            + ")",
                    (RowCallbackHandler)
                            rs -> {
                                ObjectNode n = record(rs, fields);
                                out.put(n.path("id").asText(), n);
                            },
                    part.toArray());
        }
    }

    /** 预览和权威快照共用固定完整列映射，保留载荷原文本。 */
    public ObjectNode record(ResultSet rs, Map<String, String> fields) throws SQLException {
        ObjectNode n = mapper.createObjectNode();
        for (Map.Entry<String, String> e : fields.entrySet()) {
            Object value = rs.getObject(e.getValue());
            if ("payload".equals(e.getKey()) && value != null) {
                String text =
                        value instanceof byte[]
                                ? new String((byte[]) value, StandardCharsets.UTF_8)
                                : value.toString();
                n.put("payloadJson", text);
                JsonNode payload = json(text, false);
                if (payload.isTextual()) payload = json(payload.textValue(), false);
                n.set(e.getKey(), payload);
            } else putSql(n, e.getKey(), value);
        }
        if (fields.containsKey("payload") && !n.has("payloadJson")) n.putNull("payloadJson");
        return n;
    }

    public static String table(CatalogType type) {
        if (type == null) throw new CatalogException("INVALID_PARAMETER", "目录类型不能为空");
        return type == CatalogType.STATION
                ? "ZG_STATION"
                : type == CatalogType.SATELLITE ? "ZG_XZ_MANAGE" : "ZG_XZ_MANAGE_TARGET";
    }
    /** canonical米值直接映射A_；SCID及载荷只读保留，不属于文件可写字段。 */
    public static Map<String, String> fields(CatalogType type) {
        Map<String, String> f = new LinkedHashMap<>();
        String[][] common = {
            {"id", "ID_"},
            {"catalogKey", "CATALOG_KEY_"},
            {"rowVersion", "ROW_VERSION_"},
            {"deleted", "DELETED_"},
            {"name", "NAME_"}
        };
        for (String[] p : common) f.put(p[0], p[1]);
        String[][] extra =
                type == CatalogType.STATION
                        ? new String[][] {
                            {"longitudeDeg", "LONGITUDE_"},
                            {"latitudeDeg", "LATITUDE_"},
                            {"heightM", "HEIGHT_"},
                            {"minElevationDeg", "MIN_ELEVATION_"},
                            {"maxElevationDeg", "MAX_ELEVATION_"}
                        }
                        : new String[][] {
                            {"scid", "SCID_"},
                            {"noradCatId", "NORAD_CAT_ID_"},
                            {"objectId", "OBJECT_ID_"},
                            {"modelType", "MODEL_TYPE_"},
                            {"epochTime", "EPOCH_TIME_"},
                            {"firstOrbit", "FIRST_ORBIT_"},
                            {"secondOrbit", "SECOND_ORBIT_"},
                            {"semiMajorAxisM", "A_"},
                            {"eccentricity", "E_"},
                            {"inclinationDeg", "I_"},
                            {"meanAnomalyDeg", "M_"},
                            {"raanDeg", "RAAN_"},
                            {"argPeriapsisDeg", "ARG_PER_"},
                            {"country", "COUNTRY_"},
                            {"weightKg", "WEIGHT_"},
                            {"launchDate", "LAUNCH_"},
                            {"rcsSize", "RCS_SIZE_"},
                            {"comment", "COMMENT_"}
                        };
        for (String[] p : extra) f.put(p[0], p[1]);
        if (type == CatalogType.TARGET) f.put("belong", "BELONG_");
        if (type == CatalogType.SATELLITE) f.put("payload", "PAYLOAD_JSON_");
        if (type != CatalogType.STATION) {
            String[][] historical = {
                {"type", "TYPE_"},
                {"libraryModelId", "LIBRARY_MODEL_ID_"},
                {"objectName", "OBJECT_NAME_"},
                {"period", "PERIOD_"},
                {"inclination", "INCLINATION_"},
                {"apogee", "APOGEE_"},
                {"perigee", "PERIGEE_"},
                {"rcsValue", "RCSVALUE_"}
            };
            for (String[] pair : historical) f.put(pair[0], pair[1]);
        }
        String[][] metadata = {
            {"source", "SOURCE_"},
            {"sourceBatchId", "SOURCE_BATCH_ID_"},
            {"deletedAt", "DELETED_AT_"},
            {"deletedBy", "DELETED_BY_"},
            {"deleteReason", "DELETE_REASON_"},
            {"createTime", "CREATE_TIME_"},
            {"updateBy", "UPDATE_BY_"},
            {"updateTime", "UPDATE_TIME_"}
        };
        for (String[] pair : metadata) f.put(pair[0], pair[1]);
        f.put("createBy", type == CatalogType.SATELLITE ? "CREATED_BY_" : "CREATE_BY_");
        if (type != CatalogType.SATELLITE) f.put("createOrgId", "CREATE_ORG_ID_");
        return Collections.unmodifiableMap(f);
    }

    private void putSql(ObjectNode n, String key, Object value) {
        if (value == null) n.putNull(key);
        else if (value instanceof LocalDateTime)
            // MySQL DATETIME 的 getObject 返回无时区值；历元本就采用 UTC 字面值，
            // 审计列依赖连接会话强制 UTC，统一显式输出 Z，避免浏览器按本地时区解释。
            n.put(key, ((LocalDateTime) value).toInstant(ZoneOffset.UTC).toString());
        else if (value instanceof Timestamp)
            // 历元列按既有UTC无时区业务值解释；审计CURRENT_TIMESTAMP由JDBC还原实际时刻。
            n.put(
                    key,
                    "epochTime".equals(key)
                            ? ((Timestamp) value)
                                    .toLocalDateTime()
                                    .toInstant(ZoneOffset.UTC)
                                    .toString()
                            : ((Timestamp) value).toInstant().toString());
        else if (value instanceof java.sql.Date)
            n.put(key, ((java.sql.Date) value).toLocalDate().toString());
        else n.set(key, mapper.valueToTree(value));
    }

    private JsonNode json(String s, boolean array) {
        try {
            return s == null
                    ? (array ? mapper.createArrayNode() : NullNode.instance)
                    : mapper.readTree(s);
        } catch (Exception e) {
            throw new IllegalStateException("持久化JSON无法还原", e);
        }
    }

    private String encode(Object value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalStateException("目录JSON编码失败", e);
        }
    }

    public static boolean same(JsonNode a, JsonNode b) {
        if (a == null || a.isNull()) return b == null || b.isNull();
        if (b == null || b.isNull()) return false;
        return a.isNumber() && b.isNumber()
                ? a.decimalValue().compareTo(b.decimalValue()) == 0
                : a.equals(b);
    }
    /** 纯内存快照不持有数据库锁；候选包括软删除项以便拒绝隐式复活。 */
    public static final class Snapshot {
        public final long version;
        public final List<ObjectNode> records;
        public final Set<String> names, belongs;

        public Snapshot(
                long version, List<ObjectNode> records, Set<String> names, Set<String> belongs) {
            this.version = version;
            this.records = records;
            this.names = names;
            this.belongs = belongs;
        }
    }
}
