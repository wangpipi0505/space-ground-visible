package com.runisys.orbit.spacevisibility.infrastructure.space.catalog;

import static com.runisys.orbit.spacevisibility.application.space.catalog.CatalogModels.*;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.runisys.orbit.spacevisibility.application.space.catalog.CatalogImportModels.Actor;
import java.sql.*;
import java.time.*;
import java.util.*;
import java.util.function.*;
import org.springframework.jdbc.core.*;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 固定白名单SQL及权威快照。所有调用在服务短事务内，锁序为目录→批次→稳定键排序分段记录。 */
public class CatalogWriteRepository {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final TransactionTemplate failureTx;
    private final ObjectMapper mapper;
    private final CatalogRepository reads;
    private final boolean h2;

    public CatalogWriteRepository(
            JdbcTemplate j, PlatformTransactionManager manager, ObjectMapper m) {
        jdbc = j;
        h2 =
                Boolean.TRUE.equals(
                        j.execute(
                                (ConnectionCallback<Boolean>)
                                        c ->
                                                "H2"
                                                        .equals(
                                                                c.getMetaData()
                                                                        .getDatabaseProductName())));
        tx = new TransactionTemplate(manager);
        failureTx = new TransactionTemplate(manager);
        failureTx.setPropagationBehavior(
                org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        mapper = m.copy().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
        reads = new CatalogRepository(j, manager, mapper);
    }
    /** 使用真实事务管理器，支持仓储内部调用，不依赖代理自调用。 */
    public <T> T transaction(Supplier<T> action) {
        return tx.execute(s -> action.get());
    }

    /** 固定类型行的排他锁是同类型目录唯一写入序列入口；禁止在持锁时做文件IO或外推。 */
    public long lockState(CatalogType type) {
        return jdbc.queryForObject(
                "SELECT VERSION_ FROM ZG_CATALOG_STATE WHERE CATALOG_TYPE_=? FOR UPDATE",
                Long.class,
                type.name());
    }

    /** 可选锁批次，始终使用公开固定投影，缺批次返回404。 */
    public ObjectNode batch(String id, boolean lock) {
        if (lock) {
            List<Long> a =
                    jdbc.queryForList(
                            "SELECT VERSION_ FROM ZG_CATALOG_IMPORT_BATCH WHERE ID_=? FOR UPDATE",
                            Long.class,
                            id);
            if (a.isEmpty()) throw new CatalogException("BATCH_NOT_FOUND", "批次不存在", 404);
        }
        return reads.batch(id);
    }

    /** 内部整批快照读取，包含UNCHANGED及软删除历史；不使用UI分页。 */
    public List<ObjectNode> rows(String id) {
        List<ObjectNode> out = new ArrayList<>();
        reads.eachRow(id, out::add);
        return out;
    }
    /** keys先排序，每组最多400绑定参数；同一事务读回after也复用，避免20k逐行查询。 */
    public Map<String, ObjectNode> records(
            CatalogType type, Collection<String> keys, boolean lock) {
        Map<String, ObjectNode> out = new LinkedHashMap<>();
        List<String> sorted = new ArrayList<>(new TreeSet<>(keys));
        for (int start = 0; start < sorted.size(); start += 400) {
            List<String> part = sorted.subList(start, Math.min(start + 400, sorted.size()));
            jdbc.query(
                    "SELECT "
                            + String.join(",", CatalogRepository.fields(type).values())
                            + " FROM "
                            + CatalogRepository.table(type)
                            + " WHERE CATALOG_KEY_ IN ("
                            + String.join(",", Collections.nCopies(part.size(), "?"))
                            + ") ORDER BY CATALOG_KEY_"
                            + (lock ? " FOR UPDATE" : ""),
                    (RowCallbackHandler)
                            rs -> {
                                ObjectNode n = reads.record(rs, CatalogRepository.fields(type));
                                out.put(n.path("catalogKey").asText(), n);
                            },
                    part.toArray());
        }
        return out;
    }

    /** 旧载荷入口先持类型锁再按真实ID锁定卫星；完整前像仍由唯一canonical映射读回。 */
    public ObjectNode satelliteById(Long id) {
        List<String> keys =
                jdbc.queryForList(
                        "SELECT CATALOG_KEY_ FROM ZG_XZ_MANAGE WHERE ID_=? FOR UPDATE",
                        String.class,
                        id);
        if (keys.isEmpty()) throw new CatalogException("CATALOG_NOT_FOUND", "我方卫星不存在", 404);
        return records(CatalogType.SATELLITE, keys, false).get(keys.get(0));
    }

    /** 复用C03候选身份、活动名称/归属和最终合并快照；已有类型锁会加入当前事务。 */
    public CatalogRepository.Snapshot snapshot(CatalogType t, List<Row> rows) {
        return reads.snapshot(t, rows);
    }

    /** 提交scope只含SHA摘要，查得首次结果即返回；同scope不同指纹返回409。 */
    public ObjectNode idempotent(String scope, String fingerprint) {
        if (scope == null) return null;
        List<ObjectNode> found =
                jdbc.query(
                        "SELECT COMMIT_REQUEST_SHA256_,COMMIT_RESULT_JSON_ FROM ZG_CATALOG_IMPORT_BATCH WHERE COMMIT_IDEMPOTENCY_KEY_=?",
                        (rs, n) -> {
                            if (!fingerprint.equals(rs.getString(1)))
                                throw new CatalogException("IMPORT_CONFLICT", "同一幂等键的提交参数不同", 409);
                            return (ObjectNode) json(rs.getString(2));
                        },
                        scope);
        return found.isEmpty() ? null : found.get(0);
    }

    /** COMMITTING仅在当前事务内过渡，对外不得残留部分目录写入。 */
    public void committing(String id) {
        jdbc.update("UPDATE ZG_CATALOG_IMPORT_BATCH SET STATUS_='COMMITTING' WHERE ID_=?", id);
    }
    /** 仅已确认业务字段写入；调用方不能提供SQL标识符。INSERT自增ID或站点UUID均由数据库实际读回。 */
    public void mutate(
            CatalogType type,
            String key,
            ObjectNode before,
            ObjectNode patch,
            String batch,
            String source,
            Actor actor,
            String reason,
            String action) {
        Map<String, String> fields = CatalogRepository.fields(type);
        Map<String, Object> values = new LinkedHashMap<>();
        patch.fields()
                .forEachRemaining(
                        e -> {
                            if (!fields.containsKey(e.getKey()))
                                throw new IllegalArgumentException("非法内部字段");
                            values.put(fields.get(e.getKey()), sql(e.getKey(), e.getValue()));
                        });
        Instant now = Instant.now();
        values.put("SOURCE_", source);
        values.put("SOURCE_BATCH_ID_", batch);
        values.put("UPDATE_BY_", actor.id);
        values.put("UPDATE_TIME_", Timestamp.from(now));
        if (before == null) {
            values.put("CATALOG_KEY_", key);
            values.put("ROW_VERSION_", 1L);
            values.put("DELETED_", 0);
            if (type == CatalogType.STATION) values.put("ID_", UUID.randomUUID().toString());
            values.put(type == CatalogType.SATELLITE ? "CREATED_BY_" : "CREATE_BY_", actor.id);
            values.put("CREATE_TIME_", Timestamp.from(now));
            jdbc.update(
                    "INSERT INTO "
                            + CatalogRepository.table(type)
                            + "("
                            + String.join(",", values.keySet())
                            + ") VALUES("
                            + String.join(",", Collections.nCopies(values.size(), "?"))
                            + ")",
                    values.values().toArray());
        } else {
            values.put("ROW_VERSION_", before.path("rowVersion").longValue() + 1);
            if ("DELETE".equals(action)) {
                values.put("DELETED_", 1);
                values.put("DELETED_AT_", Timestamp.from(now));
                values.put("DELETED_BY_", actor.id);
                values.put("DELETE_REASON_", reason);
            }
            if ("RESTORE".equals(action)) {
                values.put("DELETED_", 0);
                values.put("DELETED_AT_", null);
                values.put("DELETED_BY_", null);
                values.put("DELETE_REASON_", null);
            }
            List<Object> args = new ArrayList<>(values.values());
            args.add(key);
            List<String> sets = new ArrayList<>();
            values.keySet().forEach(c -> sets.add(c + "=?"));
            jdbc.update(
                    "UPDATE "
                            + CatalogRepository.table(type)
                            + " SET "
                            + String.join(",", sets)
                            + " WHERE CATALOG_KEY_=?",
                    args.toArray());
        }
    }

    private Object sql(String field, JsonNode value) {
        if (value == null || value.isNull()) return null;
        if ("payload".equals(field) && h2)
            return value.asText().getBytes(java.nio.charset.StandardCharsets.UTF_8);
        // 历元是 UTC 无时区 DATETIME 字面值；直接绑定 LocalDateTime，避免 Timestamp
        // 先按 JVM 本地时区构造时刻，再被 UTC JDBC 连接转换而产生八小时等偏移。
        if ("epochTime".equals(field))
            return LocalDateTime.ofInstant(Instant.parse(value.asText()), ZoneOffset.UTC);
        if ("launchDate".equals(field)) return java.sql.Date.valueOf(value.asText());
        if (value.isIntegralNumber()) return value.longValue();
        if (value.isNumber()) return value.decimalValue();
        return value.asText();
    }

    /** 创建无上传三字段的内部SYSTEM批次，反向批次通过rollbackOf连接原成功批次。 */
    public void createSystemBatch(
            String id,
            CatalogType type,
            long base,
            Actor actor,
            String confirm,
            String reason,
            String rollbackOf) {
        jdbc.update(
                "INSERT INTO ZG_CATALOG_IMPORT_BATCH(ID_,CATALOG_TYPE_,FILE_FORMAT_,MODE_,STATUS_,VERSION_,BASE_CATALOG_VERSION_,OPERATOR_ID_,OPERATOR_NAME_,CONFIRM_TEXT_,COMMIT_REASON_,CREATED_AT_,ROLLBACK_OF_,ISSUES_JSON_) VALUES(?,?,'SYSTEM','SYSTEM','COMMITTING',0,?,?,?,?,?,CURRENT_TIMESTAMP,?,'[]')",
                id,
                type.name(),
                base,
                actor.id,
                actor.name,
                confirm,
                reason,
                rollbackOf);
    }
    /** before/after必须来自锁内实际记录；原文本直接入库，清单按这些已持久化字节计算hash。 */
    public void saveChange(
            String batch,
            int rowNo,
            String key,
            String action,
            ObjectNode before,
            ObjectNode after,
            ObjectNode raw,
            ObjectNode normalized,
            boolean existing,
            CatalogType type,
            Actor actor,
            String reason,
            List<String> changed) {
        Long bv = before == null ? null : before.path("rowVersion").longValue(),
                av = after == null ? null : after.path("rowVersion").longValue();
        String b = before == null ? null : encode(before), a = after == null ? null : encode(after);
        if (existing)
            jdbc.update(
                    "UPDATE ZG_CATALOG_IMPORT_ROW SET ACTION_=?,BEFORE_JSON_=?,AFTER_JSON_=?,ROW_VERSION_BEFORE_=?,ROW_VERSION_AFTER_=? WHERE BATCH_ID_=? AND ROW_NO_=?",
                    action,
                    b,
                    a,
                    bv,
                    av,
                    batch,
                    rowNo);
        else
            jdbc.update(
                    "INSERT INTO ZG_CATALOG_IMPORT_ROW(BATCH_ID_,ROW_NO_,CATALOG_KEY_,ACTION_,STATUS_,BASE_ROW_VERSION_,ROW_VERSION_BEFORE_,ROW_VERSION_AFTER_,RAW_JSON_,NORMALIZED_JSON_,BEFORE_JSON_,AFTER_JSON_,ERRORS_JSON_) VALUES(?,?,?,?,'VALID',?,?,?,?,?,?,?,'[]')",
                    batch,
                    rowNo,
                    key,
                    action,
                    bv,
                    bv,
                    av,
                    encode(raw),
                    encode(normalized),
                    b,
                    a);
        if (!"UNCHANGED".equals(action))
            jdbc.update(
                    "INSERT INTO ZG_CATALOG_CHANGE_LOG(CATALOG_TYPE_,CATALOG_KEY_,ACTION_,BATCH_ID_,BEFORE_JSON_,AFTER_JSON_,CHANGED_FIELDS_,OPERATOR_ID_,OPERATOR_NAME_,REASON_,CREATED_AT_) VALUES(?,?,?,?,?,?,?,?,?,?,?)",
                    type.name(),
                    key,
                    "INSERT".equals(action) ? "CREATE" : action,
                    batch,
                    b,
                    a,
                    encode(changed),
                    actor.id,
                    actor.name,
                    reason,
                    Timestamp.from(Instant.now()));
    }

    /** 原子递增目录/批次版本并持久化实际统计，清单摘要仍由同一事务随后保存。 */
    public ObjectNode finish(
            String id,
            CatalogType type,
            long version,
            Actor actor,
            String confirm,
            String reason,
            int inserts,
            int updates,
            int deletes,
            int unchanged) {
        jdbc.update(
                "UPDATE ZG_CATALOG_STATE SET VERSION_=?,UPDATED_AT_=CURRENT_TIMESTAMP WHERE CATALOG_TYPE_=?",
                version,
                type.name());
        jdbc.update(
                "UPDATE ZG_CATALOG_IMPORT_BATCH SET STATUS_='COMMITTED',VERSION_=VERSION_+1,COMMITTED_CATALOG_VERSION_=?,COMMITTED_AT_=CURRENT_TIMESTAMP,OPERATOR_ID_=?,OPERATOR_NAME_=?,CONFIRM_TEXT_=?,COMMIT_REASON_=?,TOTAL_ROWS_=?,VALID_ROWS_=?,INSERT_ROWS_=?,UPDATE_ROWS_=?,DELETE_ROWS_=?,UNCHANGED_ROWS_=?,ERROR_MESSAGE_=NULL WHERE ID_=?",
                version,
                actor.id,
                actor.name,
                confirm,
                reason,
                inserts + updates + deletes + unchanged,
                inserts + updates + deletes + unchanged,
                inserts,
                updates,
                deletes,
                unchanged,
                id);
        return batch(id, false);
    }

    /** 只保存可重建流的摘要，URI保持NULL，不引入文件系统提交事务。 */
    public void manifestHash(String id, String hash) {
        jdbc.update(
                "UPDATE ZG_CATALOG_IMPORT_BATCH SET SNAPSHOT_SHA256_=?,SNAPSHOT_URI_=NULL WHERE ID_=?",
                hash,
                id);
    }

    /** 数据库唯一索引负责跨目录/并发scope冲突；仅保存小结果，不保存20k行清单。 */
    public void remember(String id, String scope, String fingerprint, ObjectNode result) {
        if (scope != null)
            jdbc.update(
                    "UPDATE ZG_CATALOG_IMPORT_BATCH SET COMMIT_IDEMPOTENCY_KEY_=?,COMMIT_REQUEST_SHA256_=?,COMMIT_RESULT_JSON_=? WHERE ID_=?",
                    scope,
                    fingerprint,
                    encode(result),
                    id);
    }

    /** 原批次只追加回滚状态/时间/版本，不修改其历史行快照和追加审计。 */
    public void rolledBack(String id) {
        jdbc.update(
                "UPDATE ZG_CATALOG_IMPORT_BATCH SET STATUS_='ROLLED_BACK',VERSION_=VERSION_+1,ROLLED_BACK_AT_=CURRENT_TIMESTAMP WHERE ID_=?",
                id);
    }
    /** 回滚后独立短事务，只在原VALIDATED版本上标失败，避免覆盖另一事务成功终态。 */
    public void markCommitFailed(String id, long version) {
        failureTx.execute(
                status -> {
                    batch(id, true);
                    jdbc.update(
                            "UPDATE ZG_CATALOG_IMPORT_BATCH SET STATUS_='COMMIT_FAILED',VERSION_=VERSION_+1,ERROR_MESSAGE_='目录提交保存失败，请重新校验' WHERE ID_=? AND VERSION_=? AND STATUS_='VALIDATED'",
                            id,
                            version);
                    return null;
                });
    }

    /** 固定rowNo顺序逐行读取实际JSON原文本，清单hash以UTF8文本字节为准。 */
    public void manifestRows(String id, Consumer<ObjectNode> consumer) {
        jdbc.query(
                "SELECT ROW_NO_,CATALOG_KEY_,ACTION_,ROW_VERSION_BEFORE_,ROW_VERSION_AFTER_,BEFORE_JSON_,AFTER_JSON_ FROM ZG_CATALOG_IMPORT_ROW WHERE BATCH_ID_=? ORDER BY ROW_NO_",
                (RowCallbackHandler)
                        rs -> {
                            ObjectNode r = mapper.createObjectNode();
                            r.put("key", rs.getString(2));
                            r.put("action", rs.getString(3));
                            for (int i = 4; i <= 5; i++) {
                                String f = i == 4 ? "rowVersionBefore" : "rowVersionAfter";
                                if (rs.getObject(i) == null) r.putNull(f);
                                else r.put(f, rs.getLong(i));
                            }
                            String b = rs.getString(6), a = rs.getString(7);
                            if (b == null) r.putNull("beforeText");
                            else r.put("beforeText", b);
                            if (a == null) r.putNull("afterText");
                            else r.put("afterText", a);
                            consumer.accept(r);
                        },
                id);
    }

    /** 精确还原已持久化JSON，不能把DECIMAL降为double。 */
    public JsonNode json(String s) {
        try {
            return s == null ? NullNode.instance : mapper.readTree(s);
        } catch (Exception e) {
            throw new IllegalStateException("目录快照JSON不可读取", e);
        }
    }

    /** 统一快照编码，输出字段顺序沿固定映射，不改载荷原文本列。 */
    public String encode(Object o) {
        try {
            return mapper.writeValueAsString(o);
        } catch (Exception e) {
            throw new IllegalStateException("目录快照JSON不可编码", e);
        }
    }

    /** 管理列表仅允许固定筛选，SQL特殊文本作为字面量绑定。 */
    public ObjectNode items(
            CatalogType type,
            com.runisys.orbit.spacevisibility.application.space.catalog.CatalogWriteModels.Query
                    q) {
        CatalogRepository.table(type);
        int p = q.pageNumber == null ? 1 : q.pageNumber, z = q.pageSize == null ? 50 : q.pageSize;
        CatalogRepository.page(p, z);
        String state = q.state == null ? "ACTIVE" : q.state;
        if (!Arrays.asList("ACTIVE", "DELETED", "ALL").contains(state))
            throw new CatalogException("INVALID_PARAMETER", "可见性筛选无效");
        if (q.source != null
                && !Arrays.asList("LEGACY", "MANUAL", "TLE", "CSV", "JSON", "EXCEL")
                        .contains(q.source))
            throw new CatalogException("INVALID_PARAMETER", "来源筛选无效");
        if (q.modelType != null
                && (type == CatalogType.STATION
                        || !Arrays.asList("KEPLER_6", "TLE_SGP4").contains(q.modelType)))
            throw new CatalogException("INVALID_PARAMETER", "模型筛选不适用或无效");
        if (q.belong != null
                && (type != CatalogType.TARGET
                        || q.belong.trim().isEmpty()
                        || q.belong.length() > 50))
            throw new CatalogException("INVALID_PARAMETER", "归属筛选不适用或无效");
        if (q.keyword != null && (q.keyword.length() > 255 || q.keyword.indexOf('\0') >= 0)
                || q.belong != null && q.belong.indexOf('\0') >= 0)
            throw new CatalogException("INVALID_PARAMETER", "筛选文字无效");
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (!"ALL".equals(state)) {
            where.append(" AND DELETED_=?");
            args.add("DELETED".equals(state) ? 1 : 0);
        }
        if (q.keyword != null && !q.keyword.isEmpty()) {
            where.append(" AND (CATALOG_KEY_ LIKE ? ESCAPE '!' OR NAME_ LIKE ? ESCAPE '!')");
            String term = "%" + escape(q.keyword) + "%";
            args.add(term);
            args.add(term);
        }
        if (q.source != null) {
            where.append(" AND SOURCE_=?");
            args.add(q.source);
        }
        if (q.modelType != null) {
            where.append(" AND MODEL_TYPE_=?");
            args.add(q.modelType);
        }
        if (q.belong != null) {
            where.append(" AND BELONG_=?");
            args.add(q.belong);
        }
        return transaction(
                () -> {
                    long version = lockState(type);
                    long total =
                            jdbc.queryForObject(
                                    "SELECT COUNT(*) FROM " + CatalogRepository.table(type) + where,
                                    Long.class,
                                    args.toArray());
                    List<Object> paged = new ArrayList<>(args);
                    paged.add(z);
                    paged.add(((long) p - 1) * z);
                    List<ObjectNode> records =
                            jdbc.query(
                                    "SELECT "
                                            + String.join(
                                                    ",",
                                                    CatalogRepository.fields(type).values().stream()
                                                            .map(
                                                                    field ->
                                                                            type
                                                                                            == CatalogType
                                                                                                    .TARGET
                                                                                    ? "c." + field
                                                                                    : field)
                                                            .collect(
                                                                    java.util.stream.Collectors
                                                                            .toList()))
                                            + " FROM "
                                            + CatalogRepository.table(type)
                                            // 深分页先只排序稳定键，再读取本页完整业务列；原筛选、偏移、顺序和事务不变。
                                            + (type == CatalogType.TARGET
                                                    ? " c JOIN (SELECT CATALOG_KEY_ FROM "
                                                            + CatalogRepository.table(type)
                                                            + where
                                                            + " ORDER BY CATALOG_KEY_ LIMIT ? OFFSET ?) p"
                                                            + " ON c.CATALOG_KEY_=p.CATALOG_KEY_ ORDER BY c.CATALOG_KEY_"
                                                    : where
                                                            + " ORDER BY CATALOG_KEY_ LIMIT ? OFFSET ?"),
                                    (rs, n) ->
                                            com.runisys.orbit.spacevisibility.application.space
                                                    .catalog.CatalogWriteService.management(
                                                    reads.record(
                                                            rs, CatalogRepository.fields(type)),
                                                    version),
                                    paged.toArray());
                    ObjectNode out = page(total, p, z, records);
                    out.put("catalogVersion", version);
                    return out;
                });
    }

    /** 对象与目录版本在同一类型锁短事务中读取；回收项必须显式包含。 */
    public ObjectNode item(CatalogType type, String key, boolean includeDeleted) {
        CatalogRepository.table(type);
        if (key == null || key.length() > 128 || key.indexOf('\0') >= 0)
            throw new CatalogException("INVALID_PARAMETER", "稳定键无效");
        return transaction(
                () -> {
                    long v = lockState(type);
                    ObjectNode row = records(type, Collections.singletonList(key), false).get(key);
                    if (row == null || !includeDeleted && row.path("deleted").asInt() != 0)
                        throw new CatalogException("CATALOG_NOT_FOUND", "目录记录不存在", 404);
                    return com.runisys.orbit.spacevisibility.application.space.catalog
                            .CatalogWriteService.management(row, v);
                });
    }

    /** 只读追加审计，所有筛选值绑定，动作只能CREATE/UPDATE/DELETE/RESTORE。 */
    public ObjectNode changes(
            com.runisys.orbit.spacevisibility.application.space.catalog.CatalogWriteModels
                            .ChangeQuery
                    q) {
        int p = q.pageNumber == null ? 1 : q.pageNumber, z = q.pageSize == null ? 50 : q.pageSize;
        CatalogRepository.page(p, z);
        if (q.action != null
                        && !Arrays.asList("CREATE", "UPDATE", "DELETE", "RESTORE")
                                .contains(q.action)
                || q.from != null && q.to != null && q.from.isAfter(q.to))
            throw new CatalogException("INVALID_PARAMETER", "审计筛选无效");
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        List<Object> args = new ArrayList<>();
        String[][] filters = {
            {"CATALOG_TYPE_", q.type == null ? null : q.type.name()},
            {"CATALOG_KEY_", q.catalogKey},
            {"BATCH_ID_", q.batchId},
            {"ACTION_", q.action},
            {"OPERATOR_ID_", q.operatorId}
        };
        for (String[] f : filters)
            if (f[1] != null) {
                if (f[1].length() > 128 || f[1].indexOf('\0') >= 0)
                    throw new CatalogException("INVALID_PARAMETER", "审计筛选无效");
                where.append(" AND ").append(f[0]).append("=?");
                args.add(f[1]);
            }
        if (q.from != null) {
            where.append(" AND CREATED_AT_>=?");
            args.add(Timestamp.from(q.from));
        }
        if (q.to != null) {
            where.append(" AND CREATED_AT_<=?");
            args.add(Timestamp.from(q.to));
        }
        return transaction(
                () -> {
                    long total =
                            jdbc.queryForObject(
                                    "SELECT COUNT(*) FROM ZG_CATALOG_CHANGE_LOG" + where,
                                    Long.class,
                                    args.toArray());
                    List<Object> paged = new ArrayList<>(args);
                    paged.add(z);
                    paged.add(((long) p - 1) * z);
                    List<ObjectNode> list =
                            jdbc.query(
                                    // 审计大JSON只为本页回表读取，不参与全库排序。
                                    "SELECT c.* FROM ZG_CATALOG_CHANGE_LOG c JOIN (SELECT ID_,CREATED_AT_ FROM ZG_CATALOG_CHANGE_LOG"
                                            + where
                                            + " ORDER BY CREATED_AT_ DESC,ID_ DESC LIMIT ? OFFSET ?) p"
                                            + " ON c.ID_=p.ID_ ORDER BY c.CREATED_AT_ DESC,c.ID_ DESC",
                                    (rs, n) -> {
                                        ObjectNode r = mapper.createObjectNode();
                                        r.put("id", rs.getLong("ID_"));
                                        String[][] f = {
                                            {"catalogType", "CATALOG_TYPE_"},
                                            {"catalogKey", "CATALOG_KEY_"},
                                            {"action", "ACTION_"},
                                            {"batchId", "BATCH_ID_"},
                                            {"operatorId", "OPERATOR_ID_"},
                                            {"operatorName", "OPERATOR_NAME_"},
                                            {"reason", "REASON_"}
                                        };
                                        for (String[] pair : f) {
                                            String value = rs.getString(pair[1]);
                                            if (value == null) r.putNull(pair[0]);
                                            else r.put(pair[0], value);
                                        }
                                        r.put(
                                                "createdAt",
                                                rs.getTimestamp("CREATED_AT_")
                                                        .toInstant()
                                                        .toString());
                                        r.set("before", json(rs.getString("BEFORE_JSON_")));
                                        r.set("after", json(rs.getString("AFTER_JSON_")));
                                        r.set(
                                                "changedFields",
                                                json(rs.getString("CHANGED_FIELDS_")));
                                        return r;
                                    },
                                    paged.toArray());
                    return page(total, p, z, list);
                });
    }

    private String escape(String s) {
        return s.replace("!", "!!").replace("%", "!%").replace("_", "!_");
    }

    private ObjectNode page(long total, int p, int z, List<ObjectNode> records) {
        ObjectNode r = mapper.createObjectNode();
        r.put("total", total);
        r.put("pageNumber", p);
        r.put("pageSize", z);
        ArrayNode a = r.putArray("records");
        records.forEach(a::add);
        return r;
    }
}
