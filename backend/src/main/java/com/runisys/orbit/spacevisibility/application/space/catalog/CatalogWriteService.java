package com.runisys.orbit.spacevisibility.application.space.catalog;

import static com.runisys.orbit.spacevisibility.application.space.catalog.CatalogModels.*;
import static com.runisys.orbit.spacevisibility.application.space.catalog.CatalogWriteModels.*;

import com.fasterxml.jackson.core.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.runisys.orbit.spacevisibility.application.space.catalog.CatalogImportModels.Actor;
import com.runisys.orbit.spacevisibility.application.space.catalog.CatalogValidator.ValidatedRow;
import com.runisys.orbit.spacevisibility.infrastructure.space.catalog.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import org.slf4j.*;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataAccessException;

/** 内部原子目录写入。目录单写者使用数据库类型行锁；不读上传文件，不接管旧HTTP和数值域。 */
public class CatalogWriteService {
    private static final Logger LOG = LoggerFactory.getLogger(CatalogWriteService.class);
    private final CatalogWriteRepository repository;
    private final ObjectMapper mapper;
    private final ApplicationEventPublisher publisher;
    private final CatalogValidator validator;

    public CatalogWriteService(
            CatalogWriteRepository repository,
            ObjectMapper mapper,
            ApplicationEventPublisher publisher) {
        this.repository = repository;
        this.mapper = mapper.copy().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
        this.publisher = publisher;
        validator = new CatalogValidator(this.mapper);
    }
    /** 精确确认预览、行/目录版本与文件/行Issue；幂等结果先查和锁内复查，数据库唯一索引最终兜底。 */
    public ObjectNode commit(String id, CommitRequest request, Actor actor) {
        if (request == null) throw invalid();
        validate(actor, request.confirmText, "确认导入", request.reason);
        version(request.expectedVersion);
        version(request.baseCatalogVersion);
        opaque(request.idempotencyKey);
        String scope =
                request.idempotencyKey == null
                        ? null
                        : digest(Arrays.asList("COMMIT", actor.id, request.idempotencyKey));
        String fingerprint =
                digest(
                        Arrays.asList(
                                id,
                                request.confirmText,
                                request.reason,
                                request.allowWarnings,
                                request.expectedVersion,
                                request.baseCatalogVersion));
        ObjectNode previous = repository.idempotent(scope, fingerprint);
        if (previous != null) return previous;
        CatalogType type = type(repository.batch(id, false));
        ObjectNode result;
        final boolean[] wrote = {false};
        try {
            result =
                    repository.transaction(
                            () -> {
                                long currentVersion = repository.lockState(type);
                                ObjectNode batch = repository.batch(id, true);
                                ObjectNode reused = repository.idempotent(scope, fingerprint);
                                if (reused != null) return reused;
                                if ("VALIDATION_FAILED".equals(batch.path("status").asText()))
                                    throw validation();
                                if (!"VALIDATED".equals(batch.path("status").asText())
                                        || "SYSTEM".equals(batch.path("format").asText()))
                                    throw conflict("IMPORT_CONFLICT", "批次不是可提交的校验预览");
                                List<ObjectNode> rows = repository.rows(id);
                                if (rows.isEmpty()) throw validation();
                                checkIssues(batch.path("issues"), request.allowWarnings);
                                for (ObjectNode row : rows) {
                                    checkIssues(row.path("errors"), request.allowWarnings);
                                    if ("ERROR".equals(row.path("status").asText())
                                            || "WARN".equals(row.path("status").asText())
                                                    && !Boolean.TRUE.equals(request.allowWarnings))
                                        throw validation();
                                }
                                List<String> keys = new ArrayList<>();
                                for (ObjectNode row : rows)
                                    keys.add(row.path("catalogKey").asText());
                                Map<String, ObjectNode> current =
                                        repository.records(type, keys, true);
                                List<String> conflicts = new ArrayList<>();
                                for (ObjectNode row : rows) {
                                    String key = row.path("catalogKey").asText();
                                    JsonNode before = row.get("before");
                                    ObjectNode now = current.get(key);
                                    if (before == null || before.isNull()) {
                                        if (now != null) conflicts.add(key);
                                    } else if (now == null
                                            || !row.hasNonNull("baseRowVersion")
                                            || row.path("baseRowVersion").asLong()
                                                    != now.path("rowVersion").asLong()
                                            || !completeSame(type, before, now)) conflicts.add(key);
                                }
                                rowConflicts(conflicts);
                                if (batch.path("version").asLong() != request.expectedVersion)
                                    throw conflict("CATALOG_VERSION_CONFLICT", "批次版本已变化");
                                if (!batch.hasNonNull("baseCatalogVersion")
                                        || batch.path("baseCatalogVersion").asLong()
                                                != request.baseCatalogVersion
                                        || currentVersion != request.baseCatalogVersion)
                                    throw conflict("CATALOG_VERSION_CONFLICT", "目录版本已变化，请重新校验");
                                List<Row> input = new ArrayList<>();
                                for (ObjectNode row : rows) {
                                    ObjectNode patch =
                                            (ObjectNode) row.path("normalized").deepCopy();
                                    ensureWritable(type, patch);
                                    if (!row.path("catalogKey")
                                            .asText()
                                            .equals(patch.path("catalogKey").asText()))
                                        throw validation();
                                    input.add(
                                            new Row(
                                                    row.path("rowNo").asInt(),
                                                    (ObjectNode) row.path("raw").deepCopy(),
                                                    patch,
                                                    new ArrayList<>()));
                                }
                                List<ValidatedRow> validated =
                                        validator.validate(
                                                new ParsedFile(input, Collections.emptyList(), 0),
                                                type,
                                                FileFormat.valueOf(batch.path("format").asText()),
                                                ImportMode.valueOf(batch.path("mode").asText()),
                                                batch.path("defaultBelong").asText(null),
                                                repository.snapshot(type, input));
                                Set<String> previewKeys = new HashSet<>(keys);
                                for (ValidatedRow v : validated) {
                                    checkIssues(
                                            mapper.valueToTree(v.issues), request.allowWarnings);
                                    if (!previewKeys.contains(v.key)) throw validation();
                                }
                                repository.committing(id);
                                int inserts = 0, updates = 0, unchanged = 0;
                                for (ValidatedRow v : validated) {
                                    ObjectNode before = current.get(v.key);
                                    ObjectNode patch =
                                            changedPatch(type, before, v.row.getNormalized());
                                    if ("INSERT".equals(v.action)) inserts++;
                                    else if ("UPDATE".equals(v.action)) updates++;
                                    else unchanged++;
                                    if (!"UNCHANGED".equals(v.action))
                                        repository.mutate(
                                                type,
                                                v.key,
                                                before,
                                                patch,
                                                id,
                                                batch.path("format").asText(),
                                                actor,
                                                reasonText(request.reason),
                                                v.action);
                                }
                                Map<String, ObjectNode> after =
                                        repository.records(type, keys, false);
                                for (ValidatedRow v : validated) {
                                    ObjectNode before = current.get(v.key), now = after.get(v.key);
                                    repository.saveChange(
                                            id,
                                            v.row.getRowNo(),
                                            v.key,
                                            v.action,
                                            before,
                                            now,
                                            v.row.getRaw(),
                                            v.row.getNormalized(),
                                            true,
                                            type,
                                            actor,
                                            reasonText(request.reason),
                                            changedFields(type, before, now));
                                }
                                repository.finish(
                                        id,
                                        type,
                                        currentVersion + 1,
                                        actor,
                                        request.confirmText,
                                        reasonText(request.reason),
                                        inserts,
                                        updates,
                                        0,
                                        unchanged);
                                finalizeManifest(id);
                                ObjectNode done = repository.batch(id, false);
                                repository.remember(id, scope, fingerprint, done);
                                wrote[0] = true;
                                return (ObjectNode) repository.json(repository.encode(done));
                            });
        } catch (DataAccessException e) {
            try {
                ObjectNode raced = repository.idempotent(scope, fingerprint);
                if (raced != null) return raced;
            } catch (DataAccessException unavailable) {
                // 整库不可用时仍尝试独立失败标记；失败会记录日志，不能向调用方暴露SQL异常。
                LOG.error("目录提交幂等恢复查询不可用 batchId={} type={}", id, type);
            }
            markFailureAfterRollback(id, request.expectedVersion, type);
            LOG.warn("目录提交保存失败 batchId={} type={}", id, type);
            throw new CatalogException("COMMIT_FAILED", "目录提交保存失败，请重新校验", 500);
        }
        if (wrote[0]) publish(type, result);
        return result;
    }
    /** 手工编辑复用原始三态规范化及最终合并校验；无变化不创建批次、审计或版本。 */
    public ObjectNode edit(CatalogType type, String key, EditRequest request, Actor actor) {
        if (request == null || request.patch == null) throw invalid();
        validate(actor, request.confirmText, null, request.reason);
        version(request.expectedRowVersion);
        key(type, key);
        ObjectNode result =
                guarded(
                        "CATALOG_WRITE_FAILED",
                        "目录修改保存失败",
                        () -> {
                            long currentVersion = repository.lockState(type);
                            ObjectNode before = required(type, key, true);
                            expected(before, request.expectedRowVersion, key);
                            if (before.path("deleted").asInt() != 0)
                                throw conflict("IMPORT_CONFLICT", "已删除记录不能编辑");
                            ObjectNode raw = request.patch.deepCopy();
                            if (raw.has("catalogKey")
                                    && !key.equals(raw.path("catalogKey").asText()))
                                throw validation();
                            for (Iterator<String> it = raw.fieldNames(); it.hasNext(); ) {
                                String f = it.next();
                                if (readonly(type, f) || "action".equals(f)) throw validation();
                            }
                            raw.put("catalogKey", key);
                            Row row = new Row(1, raw, mapper.createObjectNode(), new ArrayList<>());
                            new CatalogRowNormalizer(mapper)
                                    .normalize(row, type, ImportMode.UPDATE_ONLY);
                            List<Row> input = Collections.singletonList(row);
                            ValidatedRow valid =
                                    validator
                                            .validate(
                                                    new ParsedFile(
                                                            input, Collections.emptyList(), 0),
                                                    type,
                                                    FileFormat.JSON,
                                                    ImportMode.UPDATE_ONLY,
                                                    null,
                                                    repository.snapshot(type, input))
                                            .get(0);
                            checkIssues(mapper.valueToTree(valid.issues), request.allowWarnings);
                            ObjectNode patch = changedPatch(type, before, row.getNormalized());
                            if (patch.size() == 0) {
                                ObjectNode unchanged = management(before, currentVersion);
                                unchanged.put("unchanged", true);
                                return unchanged;
                            }
                            String id = UUID.randomUUID().toString();
                            repository.createSystemBatch(
                                    id,
                                    type,
                                    currentVersion,
                                    actor,
                                    request.confirmText,
                                    reasonText(request.reason),
                                    null);
                            repository.mutate(
                                    type,
                                    key,
                                    before,
                                    patch,
                                    id,
                                    "MANUAL",
                                    actor,
                                    reasonText(request.reason),
                                    "UPDATE");
                            ObjectNode after = required(type, key, false);
                            repository.saveChange(
                                    id,
                                    1,
                                    key,
                                    "UPDATE",
                                    before,
                                    after,
                                    raw,
                                    row.getNormalized(),
                                    false,
                                    type,
                                    actor,
                                    reasonText(request.reason),
                                    changedFields(type, before, after));
                            repository.finish(
                                    id,
                                    type,
                                    currentVersion + 1,
                                    actor,
                                    request.confirmText,
                                    reasonText(request.reason),
                                    0,
                                    1,
                                    0,
                                    0);
                            finalizeManifest(id);
                            ObjectNode out = management(after, currentVersion + 1);
                            out.put("batchId", id);
                            out.put("unchanged", false);
                            return out;
                        });
        publish(type, result);
        return result;
    }
    /**
     * 旧载荷专用内部入口。类型锁→ID行锁→读取/转换→专用DML→权威快照/审计/版本，
     * 均在同一短事务内；transform只转换载荷，不执行外推或文件IO。调用者可信actor独立于HTTP体。
     * payload不加入普通导入/edit白名单，内部SYSTEM行标记仅供反向链恢复原文本。
     */
    public ObjectNode updateSatellitePayload(
            Long satelliteId, java.util.function.UnaryOperator<String> transform, Actor actor) {
        validate(actor, null, null, "通过旧兼容接口更新卫星载荷配置");
        if (satelliteId == null || transform == null) throw invalid();
        ObjectNode result =
                guarded(
                        "CATALOG_WRITE_FAILED",
                        "载荷修改保存失败",
                        () -> {
                            long v = repository.lockState(CatalogType.SATELLITE);
                            ObjectNode before = repository.satelliteById(satelliteId);
                            if (before.path("deleted").asInt() != 0)
                                throw new CatalogException("CATALOG_NOT_FOUND", "我方卫星不存在", 404);
                            String old =
                                    before.path("payloadJson").isNull()
                                            ? null
                                            : before.path("payloadJson").asText();
                            String value = transform.apply(old);
                            if (Objects.equals(old, value)) {
                                ObjectNode out = management(before, v);
                                out.put("unchanged", true);
                                return out;
                            }
                            String id = UUID.randomUUID().toString(),
                                    key = before.path("catalogKey").asText();
                            ObjectNode patch = mapper.createObjectNode();
                            patch.put("payload", value);
                            repository.createSystemBatch(
                                    id,
                                    CatalogType.SATELLITE,
                                    v,
                                    actor,
                                    null,
                                    "通过旧兼容接口更新卫星载荷配置",
                                    null);
                            repository.mutate(
                                    CatalogType.SATELLITE,
                                    key,
                                    before,
                                    patch,
                                    id,
                                    "MANUAL",
                                    actor,
                                    "通过旧兼容接口更新卫星载荷配置",
                                    "UPDATE");
                            ObjectNode after = required(CatalogType.SATELLITE, key, false);
                            ObjectNode internal = mapper.createObjectNode();
                            internal.put("internalPayloadChange", true);
                            repository.saveChange(
                                    id,
                                    1,
                                    key,
                                    "UPDATE",
                                    before,
                                    after,
                                    mapper.createObjectNode(),
                                    internal,
                                    false,
                                    CatalogType.SATELLITE,
                                    actor,
                                    "通过旧兼容接口更新卫星载荷配置",
                                    Collections.singletonList("payload"));
                            repository.finish(
                                    id,
                                    CatalogType.SATELLITE,
                                    v + 1,
                                    actor,
                                    null,
                                    "通过旧兼容接口更新卫星载荷配置",
                                    0,
                                    1,
                                    0,
                                    0);
                            finalizeManifest(id);
                            ObjectNode out = management(after, v + 1);
                            out.put("batchId", id);
                            return out;
                        });
        publish(CatalogType.SATELLITE, result);
        return result;
    }

    /** 软删除保留ID/稳定键/业务字段，重复删除返回409。 */
    public ObjectNode delete(CatalogType type, String key, SingleChangeRequest r, Actor a) {
        return visibility(type, key, r, a, true);
    }
    /** 恢复只改变可见性及删除元数据，不对历史业务值重新执行新导入必填校验。 */
    public ObjectNode restore(CatalogType type, String key, SingleChangeRequest r, Actor a) {
        return visibility(type, key, r, a, false);
    }

    private ObjectNode visibility(
            CatalogType type, String key, SingleChangeRequest r, Actor actor, boolean delete) {
        if (r == null) throw invalid();
        validate(actor, r.confirmText, delete ? "确认删除" : null, r.reason);
        version(r.expectedRowVersion);
        key(type, key);
        ObjectNode result =
                guarded(
                        "CATALOG_WRITE_FAILED",
                        "目录修改保存失败",
                        () -> {
                            long v = repository.lockState(type);
                            ObjectNode before = required(type, key, true);
                            expected(before, r.expectedRowVersion, key);
                            if ((before.path("deleted").asInt() != 0) == delete)
                                throw conflict("IMPORT_CONFLICT", delete ? "记录已删除" : "记录未删除");
                            String id = UUID.randomUUID().toString(),
                                    action = delete ? "DELETE" : "RESTORE";
                            repository.createSystemBatch(
                                    id, type, v, actor, r.confirmText, reasonText(r.reason), null);
                            repository.mutate(
                                    type,
                                    key,
                                    before,
                                    mapper.createObjectNode(),
                                    id,
                                    "MANUAL",
                                    actor,
                                    reasonText(r.reason),
                                    action);
                            ObjectNode after = required(type, key, false);
                            repository.saveChange(
                                    id,
                                    1,
                                    key,
                                    action,
                                    before,
                                    after,
                                    mapper.createObjectNode(),
                                    mapper.createObjectNode(),
                                    false,
                                    type,
                                    actor,
                                    reasonText(r.reason),
                                    Collections.singletonList("deleted"));
                            repository.finish(
                                    id,
                                    type,
                                    v + 1,
                                    actor,
                                    r.confirmText,
                                    reasonText(r.reason),
                                    0,
                                    delete ? 0 : 1,
                                    delete ? 1 : 0,
                                    0);
                            finalizeManifest(id);
                            ObjectNode out = management(after, v + 1);
                            out.put("batchId", id);
                            return out;
                        });
        publish(type, result);
        return result;
    }
    /** 反向批次本身仍保存权威前后像，后续可继续反向回滚；历史ID/创建时间和计数版本从不重置。 */
    public ObjectNode rollback(String id, RollbackRequest r, Actor actor) {
        if (r == null) throw invalid();
        validate(actor, r.confirmText, "确认回滚", r.reason);
        version(r.expectedVersion);
        version(r.expectedCatalogVersion);
        CatalogType type = type(repository.batch(id, false));
        ObjectNode result =
                guarded(
                        "ROLLBACK_FAILED",
                        "回滚保存失败",
                        () -> {
                            long v = repository.lockState(type);
                            ObjectNode original = repository.batch(id, true);
                            if (!"COMMITTED".equals(original.path("status").asText()))
                                throw conflict("IMPORT_CONFLICT", "批次不是可回滚的成功批次");
                            List<ObjectNode> rows = repository.rows(id);
                            List<String> keys = new ArrayList<>();
                            for (ObjectNode row : rows)
                                if (!"UNCHANGED".equals(row.path("action").asText()))
                                    keys.add(row.path("catalogKey").asText());
                            Map<String, ObjectNode> current = repository.records(type, keys, true);
                            List<String> conflicts = new ArrayList<>();
                            for (ObjectNode row : rows) {
                                if ("UNCHANGED".equals(row.path("action").asText())) continue;
                                String k = row.path("catalogKey").asText();
                                ObjectNode now = current.get(k);
                                if (now == null
                                        || !row.hasNonNull("rowVersionAfter")
                                        || now.path("rowVersion").asLong()
                                                != row.path("rowVersionAfter").asLong()
                                        || !id.equals(now.path("sourceBatchId").asText())
                                        || !completeSame(type, row.path("after"), now))
                                    conflicts.add(k);
                            }
                            rowConflicts(conflicts);
                            if (v != original.path("committedCatalogVersion").asLong())
                                throw conflict("BATCH_NOT_LATEST", "目录已有其他成功写入，不能回滚此批次");
                            if (r.expectedVersion != original.path("version").asLong()
                                    || r.expectedCatalogVersion != v)
                                throw conflict("CATALOG_VERSION_CONFLICT", "批次或目录版本已变化");
                            String inverse = UUID.randomUUID().toString();
                            repository.createSystemBatch(
                                    inverse,
                                    type,
                                    v,
                                    actor,
                                    r.confirmText,
                                    reasonText(r.reason),
                                    id);
                            Map<String, String> actions = new HashMap<>();
                            int updates = 0, deletes = 0;
                            for (ObjectNode row : rows) {
                                String oldAction = row.path("action").asText();
                                if ("UNCHANGED".equals(oldAction)) continue;
                                String k = row.path("catalogKey").asText();
                                ObjectNode before = current.get(k),
                                        patch = mapper.createObjectNode();
                                String action;
                                if ("INSERT".equals(oldAction) || "RESTORE".equals(oldAction)) {
                                    action = "DELETE";
                                    deletes++;
                                } else if ("DELETE".equals(oldAction)) {
                                    action = "RESTORE";
                                    updates++;
                                } else if ("UPDATE".equals(oldAction)) {
                                    action = "UPDATE";
                                    updates++;
                                    for (String f : CatalogRepository.fields(type).keySet()) {
                                        // 内部载荷旧入口按原文本判定修改；反向链同样比较原文本，不能被相同语义JSON掩盖。
                                        String snapshotField =
                                                "payload".equals(f) ? "payloadJson" : f;
                                        if ((writable(type, f)
                                                        || "payload".equals(f)
                                                                && internalPayload(original, row))
                                                && !CatalogRepository.same(
                                                        row.path("before").get(snapshotField),
                                                        row.path("after").get(snapshotField)))
                                            patch.set(f, row.path("before").path(snapshotField));
                                    }
                                } else throw validation();
                                actions.put(k, action);
                                repository.mutate(
                                        type,
                                        k,
                                        before,
                                        patch,
                                        inverse,
                                        "MANUAL",
                                        actor,
                                        reasonText(r.reason),
                                        action);
                            }
                            Map<String, ObjectNode> after = repository.records(type, keys, false);
                            int rowNo = 0;
                            for (ObjectNode row : rows) {
                                String k = row.path("catalogKey").asText();
                                if (!actions.containsKey(k)) continue;
                                ObjectNode before = current.get(k), now = after.get(k);
                                repository.saveChange(
                                        inverse,
                                        ++rowNo,
                                        k,
                                        actions.get(k),
                                        before,
                                        now,
                                        mapper.createObjectNode(),
                                        internalPayload(original, row)
                                                ? (ObjectNode) row.path("normalized").deepCopy()
                                                : mapper.createObjectNode(),
                                        false,
                                        type,
                                        actor,
                                        reasonText(r.reason),
                                        changedFields(type, before, now));
                            }
                            repository.rolledBack(id);
                            repository.finish(
                                    inverse,
                                    type,
                                    v + 1,
                                    actor,
                                    r.confirmText,
                                    reasonText(r.reason),
                                    0,
                                    updates,
                                    deletes,
                                    0);
                            finalizeManifest(inverse);
                            return repository.batch(inverse, false);
                        });
        publish(type, result);
        return result;
    }
    /** 依赖已持久化快照重建固定顺序JSON并校验hash；flush不关闭外部流，不依赖原始上传。 */
    public void writeManifest(String id, OutputStream out) throws IOException {
        if (out == null) throw invalid();
        ObjectNode batch = repository.batch(id, false);
        if (!batch.hasNonNull("snapshotSha256")) throw conflict("IMPORT_CONFLICT", "批次尚无已提交清单");
        String sha = manifest(batch, out);
        if (!sha.equals(batch.path("snapshotSha256").asText()))
            throw new CatalogException("SNAPSHOT_INTEGRITY_FAILED", "批次快照校验不一致", 500);
    }

    private void finalizeManifest(String id) {
        try {
            ObjectNode b = repository.batch(id, false);
            repository.manifestHash(
                    id,
                    manifest(
                            b,
                            new OutputStream() {
                                public void write(int b) {}
                            }));
        } catch (IOException e) {
            throw new IllegalStateException("清单编码失败", e);
        }
    }

    private String manifest(ObjectNode batch, OutputStream target) throws IOException {
        MessageDigest hash = sha();
        DigestOutputStream output = new DigestOutputStream(target, hash);
        JsonGenerator g = mapper.getFactory().createGenerator(output);
        g.disable(JsonGenerator.Feature.AUTO_CLOSE_TARGET);
        g.writeStartObject();
        g.writeStringField("batchId", batch.path("batchId").asText());
        g.writeStringField("catalogType", batch.path("catalogType").asText());
        g.writeNumberField("baseCatalogVersion", batch.path("baseCatalogVersion").asLong());
        g.writeNumberField(
                "committedCatalogVersion", batch.path("committedCatalogVersion").asLong());
        g.writeArrayFieldStart("rows");
        try {
            repository.manifestRows(
                    batch.path("batchId").asText(),
                    r -> {
                        try {
                            g.writeStartObject();
                            g.writeStringField("key", r.path("key").asText());
                            g.writeStringField("action", r.path("action").asText());
                            g.writeFieldName("rowVersionBefore");
                            g.writeTree(r.path("rowVersionBefore"));
                            g.writeFieldName("rowVersionAfter");
                            g.writeTree(r.path("rowVersionAfter"));
                            for (String f : Arrays.asList("before", "after")) {
                                g.writeFieldName(f + "Sha");
                                JsonNode text = r.path(f + "Text");
                                if (text.isNull()) g.writeNull();
                                else
                                    g.writeString(
                                            CatalogFileStorage.hex(
                                                    sha().digest(
                                                                    text.asText()
                                                                            .getBytes(
                                                                                    StandardCharsets
                                                                                            .UTF_8))));
                            }
                            g.writeEndObject();
                        } catch (IOException e) {
                            throw new UncheckedIOException(e);
                        }
                    });
            g.writeEndArray();
            g.writeEndObject();
            g.flush();
            return CatalogFileStorage.hex(hash.digest());
        } catch (UncheckedIOException e) {
            throw e.getCause();
        } finally {
            g.close();
        }
    }
    /** 若参与上层事务，等待实际rollback完成后再以独立短事务记录失败，不把失败标记写进待回滚事务。 */
    private void markFailureAfterRollback(String id, long version, CatalogType type) {
        if (org.springframework.transaction.support.TransactionSynchronizationManager
                .isActualTransactionActive()) {
            org.springframework.transaction.support.TransactionSynchronizationManager
                    .registerSynchronization(
                            new org.springframework.transaction.support
                                    .TransactionSynchronization() {
                                @Override
                                public void afterCompletion(int status) {
                                    if (status == STATUS_ROLLED_BACK)
                                        markFailure(id, version, type);
                                }
                            });
        } else markFailure(id, version, type);
    }

    private void markFailure(String id, long version, CatalogType type) {
        try {
            repository.markCommitFailed(id, version);
        } catch (RuntimeException failed) {
            LOG.error("目录提交失败状态无法保存 batchId={} type={}", id, type, failed);
        }
    }

    private ObjectNode guarded(
            String code, String message, java.util.function.Supplier<ObjectNode> operation) {
        try {
            return repository.transaction(operation);
        } catch (DataAccessException e) {
            LOG.warn("{} code={}", message, code);
            throw new CatalogException(code, message, 500);
        }
    }

    private CatalogType type(ObjectNode batch) {
        return CatalogType.valueOf(batch.path("catalogType").asText());
    }

    private ObjectNode required(CatalogType type, String key, boolean lock) {
        ObjectNode n = repository.records(type, Collections.singletonList(key), lock).get(key);
        if (n == null) throw new CatalogException("CATALOG_NOT_FOUND", "目录记录不存在", 404);
        return n;
    }

    private void expected(ObjectNode before, long expected, String key) {
        if (before.path("rowVersion").asLong() != expected)
            rowConflicts(Collections.singletonList(key));
    }

    private boolean completeSame(CatalogType type, JsonNode expected, ObjectNode now) {
        if (expected == null || !expected.isObject()) return false;
        for (String f : nowFieldNames(type)) {
            if (!expected.has(f) || !CatalogRepository.same(expected.get(f), now.get(f)))
                return false;
        }
        return true;
    }

    private Set<String> nowFieldNames(CatalogType type) {
        Set<String> f = new LinkedHashSet<>(CatalogRepository.fields(type).keySet());
        if (type == CatalogType.SATELLITE) f.add("payloadJson");
        return f;
    }

    private void rowConflicts(List<String> keys) {
        if (!keys.isEmpty())
            throw new CatalogException("ROW_VERSION_CONFLICT", "目录行已变化，请重新校验", 409, keys);
    }

    private void checkIssues(JsonNode issues, Boolean allow) {
        for (JsonNode issue : issues)
            if ("ERROR".equals(issue.path("level").asText())
                    || "WARN".equals(issue.path("level").asText()) && !Boolean.TRUE.equals(allow))
                throw validation();
    }

    /** 标记只能由本服务专用SYSTEM写入产生；外部导入不接受SYSTEM格式。反向链继续携带此可信标记。 */
    private boolean internalPayload(ObjectNode batch, ObjectNode row) {
        return "SYSTEM".equals(batch.path("format").asText())
                && row.path("normalized").path("internalPayloadChange").asBoolean();
    }

    private boolean writable(CatalogType type, String field) {
        return CatalogRepository.fields(type).containsKey(field)
                && ("semiMajorAxisM".equals(field) || CatalogRowNormalizer.isOfficial(field))
                && !"catalogKey".equals(field)
                && !"action".equals(field);
    }

    private boolean readonly(CatalogType type, String f) {
        return !"catalogKey".equals(f)
                && (CatalogRepository.fields(type).containsKey(f) && !writable(type, f)
                        || Arrays.asList(
                                        "payload",
                                        "payloadJson",
                                        "id",
                                        "scid",
                                        "SCID",
                                        "rowVersion",
                                        "catalogVersion",
                                        "source",
                                        "sourceBatchId",
                                        "deleted",
                                        "deletedAt",
                                        "deletedBy",
                                        "deleteReason",
                                        "version",
                                        "type",
                                        "catalogType",
                                        "createOrgId",
                                        "createdBy",
                                        "createdAt",
                                        "updatedBy",
                                        "updatedAt",
                                        "operatorId",
                                        "operatorName",
                                        "batchId",
                                        "expectedRowVersion")
                                .contains(f));
    }

    private void ensureWritable(CatalogType type, ObjectNode patch) {
        if (patch.has("action")
                && (!patch.hasNonNull("action")
                        || !Arrays.asList("INSERT", "UPDATE", "UNCHANGED")
                                .contains(patch.path("action").asText()))) throw validation();
        patch.fieldNames()
                .forEachRemaining(
                        f -> {
                            if (!"catalogKey".equals(f)
                                    && !"action".equals(f)
                                    && !writable(type, f)) throw validation();
                        });
    }

    private ObjectNode changedPatch(CatalogType type, ObjectNode before, ObjectNode patch) {
        ObjectNode changed = mapper.createObjectNode();
        patch.fields()
                .forEachRemaining(
                        e -> {
                            if (writable(type, e.getKey())
                                    && (before == null
                                            || !CatalogRepository.same(
                                                    before.get(e.getKey()), e.getValue())))
                                changed.set(e.getKey(), e.getValue());
                        });
        return changed;
    }

    private List<String> changedFields(CatalogType type, ObjectNode before, ObjectNode after) {
        List<String> fields = new ArrayList<>();
        for (String f : CatalogRepository.fields(type).keySet()) {
            // 审计沿用载荷旧入口/反向链的原文本差异，输出仍是业务字段payload，不泄露内部快照字段名。
            String snapshotField = "payload".equals(f) ? "payloadJson" : f;
            if ((writable(type, f) || "deleted".equals(f) || "payload".equals(f))
                    && !CatalogRepository.same(
                            before == null ? null : before.get(snapshotField),
                            after.get(snapshotField))) fields.add(f);
        }
        return fields;
    }
    /** 管理对象使用米字段semiMajorAxis，移除内部canonical别名；deleted统一为boolean。 */
    public static ObjectNode management(ObjectNode record, long version) {
        ObjectNode n = record.deepCopy();
        if (n.has("semiMajorAxisM")) n.set("semiMajorAxis", n.remove("semiMajorAxisM"));
        n.put("deleted", record.path("deleted").asInt() != 0);
        n.put("catalogVersion", version);
        return n;
    }

    private void publish(CatalogType type, ObjectNode result) {
        if (org.springframework.transaction.support.TransactionSynchronizationManager
                .isActualTransactionActive()) {
            org.springframework.transaction.support.TransactionSynchronizationManager
                    .registerSynchronization(
                            new org.springframework.transaction.support
                                    .TransactionSynchronization() {
                                @Override
                                public void afterCommit() {
                                    publishNow(type, result);
                                }
                            });
            return;
        }
        publishNow(type, result);
    }

    private void publishNow(CatalogType type, ObjectNode result) {
        if (result.path("unchanged").asBoolean()) return;
        String id = result.path("batchId").asText(null);
        long v =
                result.has("committedCatalogVersion")
                        ? result.path("committedCatalogVersion").asLong()
                        : result.path("catalogVersion").asLong();
        try {
            publisher.publishEvent(new CatalogChangedEvent(type, v, id));
        } catch (RuntimeException e) {
            LOG.error("目录变更通知失败，数据库已成功提交 batchId={} type={} version={}", id, type, v, e);
        }
    }

    private void key(CatalogType type, String key) {
        CatalogRepository.table(type);
        if (key == null || !key.matches("[A-Za-z0-9._:-]{1,128}")) throw invalid();
    }

    private void validate(Actor a, String actual, String confirm, String reason) {
        if (a == null
                || a.id == null
                || a.id.trim().isEmpty()
                || a.id.length() > 64
                || a.id.indexOf('\0') >= 0
                || a.name != null && (a.name.length() > 128 || a.name.indexOf('\0') >= 0))
            throw new CatalogException("INVALID_ACTOR", "需要有效可信操作人");
        if (confirm != null && !confirm.equals(actual)
                || reason == null
                || reasonText(reason).length() < 10
                || reasonText(reason).length() > 200
                || reason.indexOf('\0') >= 0) throw invalid();
    }
    /** Java8没有String.strip；原因两端剔除Unicode空白及空格，拒绝仅全角/不换行空格组成的文本。 */
    private String reasonText(String reason) {
        int start = 0, end = reason.length();
        while (start < end
                && (Character.isWhitespace(reason.charAt(start))
                        || Character.isSpaceChar(reason.charAt(start)))) start++;
        while (end > start
                && (Character.isWhitespace(reason.charAt(end - 1))
                        || Character.isSpaceChar(reason.charAt(end - 1)))) end--;
        return reason.substring(start, end);
    }

    private void opaque(String key) {
        if (key != null && (key.trim().isEmpty() || key.length() > 128 || key.indexOf('\0') >= 0))
            throw invalid();
    }

    private void version(Long v) {
        if (v == null || v < 0) throw invalid();
    }

    private CatalogException invalid() {
        return new CatalogException("INVALID_PARAMETER", "确认文字、原因或预期版本无效");
    }

    private CatalogException validation() {
        return new CatalogException("IMPORT_VALIDATION_FAILED", "目录校验存在错误或未确认警告", 422);
    }

    private CatalogException conflict(String code, String message) {
        return new CatalogException(code, message, 409);
    }

    private MessageDigest sha() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private String digest(Object value) {
        try {
            return CatalogFileStorage.hex(sha().digest(mapper.writeValueAsBytes(value)));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
