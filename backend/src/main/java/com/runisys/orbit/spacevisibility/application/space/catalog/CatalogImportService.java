package com.runisys.orbit.spacevisibility.application.space.catalog;

import static com.runisys.orbit.spacevisibility.application.space.catalog.CatalogImportModels.*;
import static com.runisys.orbit.spacevisibility.application.space.catalog.CatalogModels.*;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.runisys.orbit.spacevisibility.infrastructure.space.catalog.*;
import com.runisys.orbit.spacevisibility.infrastructure.space.catalog.CatalogRepository.Snapshot;
import java.io.*;
import java.security.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;

/**
 * 单实例上传与异步只读校验编排。文件先可靠保存，再插入批次、再投有界队列； 数据库失败补偿删除，队列拒绝保留可重试批次。批次运行权由scheduled集合持有至finally，
 * 不在调用线程执行解析。无HTTP控制器，无业务目录写入入口。
 */
public class CatalogImportService {
    private static final Logger LOG = LoggerFactory.getLogger(CatalogImportService.class);
    private final CatalogRepository repository;
    private final CatalogFileStorage storage;
    private final CatalogFileParser parser;
    private final CatalogValidator validator;
    private final CatalogReportWriter reports;
    private final Executor executor;
    private final ObjectMapper mapper;
    private final Set<String> scheduled = ConcurrentHashMap.newKeySet();

    public CatalogImportService(
            CatalogRepository repository,
            CatalogFileStorage storage,
            CatalogFileParser parser,
            CatalogValidator validator,
            CatalogReportWriter reports,
            Executor executor,
            ObjectMapper mapper) {
        this.repository = repository;
        this.storage = storage;
        this.parser = parser;
        this.validator = validator;
        this.reports = reports;
        this.executor = executor;
        this.mapper = mapper;
    }
    /**
     * 接收内部可信actor，保存实际字节后计算无歧义请求摘要。同actor+精确header key幂等，元数据也参与冲突判定。 ponytail:
     * 单实例上传入口串行化，吞吐受单次20MiB复制限制；确有并发吞吐需求时再改每scope锁，数据库唯一索引仍兜底。
     */
    public synchronized ObjectNode upload(InputStream input, UploadRequest request, Actor actor) {
        validate(request, actor, input);
        String id = UUID.randomUUID().toString();
        CatalogFileStorage.StoredFile file = storage.save(id, input);
        String scope =
                request.idempotencyKey == null
                        ? null
                        : digest(Arrays.asList(actor.id, request.idempotencyKey));
        String fingerprint =
                digest(
                        Arrays.asList(
                                request.type.name(),
                                request.format.name(),
                                request.mode.name(),
                                request.defaultBelong,
                                request.sourceNote,
                                request.filename,
                                file.sha256,
                                file.size));
        Map<String, Object> existing;
        try {
            existing = scope == null ? null : repository.findIdempotent(scope);
        } catch (RuntimeException e) {
            storage.delete(id);
            throw new CatalogException("UPLOAD_DB_FAILED", "批次保存失败", 500);
        }
        if (existing != null) {
            storage.delete(id);
            return reuse(existing, fingerprint);
        }
        try {
            repository.insert(id, request, actor, file, scope, fingerprint);
        } catch (DuplicateKeyException e) {
            storage.delete(id);
            Map<String, Object> raced = scope == null ? null : repository.findIdempotent(scope);
            if (raced != null) return reuse(raced, fingerprint);
            throw new CatalogException("UPLOAD_DB_FAILED", "批次保存失败", 500);
        } catch (RuntimeException e) {
            storage.delete(id);
            throw new CatalogException("UPLOAD_DB_FAILED", "批次保存失败", 500);
        }
        schedule(id);
        return repository.batch(id);
    }

    private ObjectNode reuse(Map<String, Object> existing, String fingerprint) {
        if (!fingerprint.equals(existing.get("FINGERPRINT")))
            throw new CatalogException("IMPORT_CONFLICT", "同一幂等键的上传请求不同", 409);
        String id = existing.get("BATCH_ID").toString();
        ObjectNode batch = repository.batch(id);
        boolean busy = false;
        for (JsonNode issue : batch.path("issues"))
            busy |= "IMPORT_BUSY".equals(issue.path("code").asText());
        if (busy && "VALIDATION_FAILED".equals(batch.path("status").asText())) {
            repository.phase(id, "UPLOADED");
            schedule(id);
            return repository.batch(id);
        }
        return batch;
    }
    /** 查询持久化状态/统计/版本/文件问题，绝不返回绝对路径。 */
    public ObjectNode batch(String batchId) {
        return repository.batch(batchId);
    }
    /** pageNumber>=1，pageSize为1..200；status仅VALID/WARN/ERROR；keyword按文字匹配键或raw。 */
    public ObjectNode rows(
            String batchId, int pageNumber, int pageSize, String status, String keyword) {
        return repository.rows(batchId, pageNumber, pageSize, status, keyword);
    }
    /** 终结/系统批次禁止重校验；排队和运行中返回原状态，不重复投递。 */
    public synchronized ObjectNode revalidate(String batchId, Actor actor) {
        actor(actor);
        ObjectNode batch = repository.batch(batchId);
        String status = batch.path("status").asText();
        if (Arrays.asList("COMMITTING", "COMMITTED", "ROLLED_BACK", "SYSTEM").contains(status))
            throw new CatalogException("IMPORT_CONFLICT", "此批次不能重新校验", 409);
        if (scheduled.contains(batchId)) return batch;
        repository.phase(batchId, "UPLOADED");
        schedule(batchId);
        return repository.batch(batchId);
    }
    /** 默认第1页、50条；最大200，时间边界按UTC Instant，摘要不加载大JSON。 */
    public ObjectNode history(
            CatalogType type,
            String status,
            Instant from,
            Instant to,
            String operatorId,
            Integer pageNumber,
            Integer pageSize) {
        return repository.history(type, status, from, to, operatorId, pageNumber, pageSize);
    }

    /** 完整错误CSV由调用方流接收；本方法flush但不关闭外部输出流。 */
    public void writeErrorsCsv(String batchId, OutputStream output) throws IOException {
        reports.errors(repository, batchId, output);
    }

    /** 生成分类型空CSV/XLSX表头，模板需要调用者填写数据后再上传。 */
    public void writeTemplate(CatalogType type, FileFormat format, OutputStream output)
            throws IOException {
        reports.template(type, format, output);
    }
    /** 只在单实例启动时执行；中断状态收敛为可说明失败，原文件保留供明确重校验。 */
    public synchronized void recoverInterrupted() {
        if (!scheduled.isEmpty()) throw new IllegalStateException("运行时不可执行启动恢复");
        repository.recoverInterrupted();
    }

    private void schedule(String id) {
        if (!scheduled.add(id)) return;
        try {
            executor.execute(() -> process(id));
        } catch (RejectedExecutionException e) {
            scheduled.remove(id);
            repository.fail(
                    id, new Issue(Level.ERROR, null, "IMPORT_BUSY", "校验队列已满，请稍后使用同一幂等键或重新校验"));
            throw new CatalogException("IMPORT_BUSY", "校验队列已满，请稍后重试", 503);
        }
    }

    private void process(String id) {
        String phase = "PARSING", type = "UNKNOWN";
        try {
            ObjectNode batch = repository.batch(id);
            type = batch.path("catalogType").asText();
            repository.phase(id, phase);
            log(id, type, phase);
            CatalogType catalogType = CatalogType.valueOf(type);
            FileFormat format = FileFormat.valueOf(batch.path("format").asText());
            ImportMode mode = ImportMode.valueOf(batch.path("mode").asText());
            String belong = batch.path("defaultBelong").asText(null);
            ParsedFile parsed;
            try (InputStream input = storage.open(id)) {
                parsed =
                        parser.parse(
                                input,
                                batch.path("fileName").asText(),
                                catalogType,
                                format,
                                mode,
                                belong);
            }
            repository.phase(id, "PARSED");
            phase = "VALIDATING";
            repository.phase(id, phase);
            log(id, type, phase);
            Snapshot snapshot = repository.snapshot(catalogType, parsed.getRows());
            List<Issue> issues = new ArrayList<>(parsed.getIssues());
            if (repository.duplicateFile(
                    id,
                    catalogType,
                    batch.path("fileSha256").asText(),
                    batch.path("fileSize").asLong()))
                issues.add(new Issue(Level.WARN, null, "DUPLICATE_FILE", "24小时内已有同类型相同文件，请确认重复上传"));
            repository.complete(
                    id,
                    snapshot.version,
                    validator.validate(parsed, catalogType, format, mode, belong, snapshot),
                    issues);
            log(id, type, "COMPLETE");
        } catch (Exception e) {
            Issue issue =
                    e instanceof CatalogException
                            ? new Issue(
                                    Level.ERROR,
                                    null,
                                    ((CatalogException) e).getCode(),
                                    e.getMessage())
                            : new Issue(Level.ERROR, null, "IMPORT_FAILED", "批次校验失败，请重试或联系管理员");
            try {
                repository.fail(id, issue);
            } catch (Exception persistence) {
                LOG.error("目录校验失败状态未保存 batchId={} type={} phase={}", id, type, phase, persistence);
            }
            LOG.warn(
                    "目录校验失败 batchId={} type={} phase={} code={}", id, type, phase, issue.getCode());
        } finally {
            scheduled.remove(id);
        }
    }

    private void log(String id, String type, String phase) {
        LOG.info(
                "目录校验 batchId={} type={} phase={} version={}",
                id,
                type,
                phase,
                repository.batch(id).path("version").asLong());
    }

    private String digest(Object value) {
        try {
            return CatalogFileStorage.hex(
                    MessageDigest.getInstance("SHA-256").digest(mapper.writeValueAsBytes(value)));
        } catch (Exception e) {
            throw new IllegalStateException("摘要计算失败", e);
        }
    }

    private void validate(UploadRequest r, Actor actor, InputStream input) {
        actor(actor);
        if (input == null || r == null || r.type == null || r.format == null || r.mode == null)
            throw new CatalogException("INVALID_PARAMETER", "上传流和参数不能为空");
        CatalogFileParser.validateName(r.filename, r.format);
        if (r.type == CatalogType.STATION && r.format == FileFormat.TLE)
            throw new CatalogException("INVALID_FORMAT", "站点不支持TLE");
        text(r.defaultBelong, 50, "默认归属", true);
        text(r.sourceNote, 512, "来源说明", false);
        text(r.idempotencyKey, 128, "幂等键", true);
    }

    private void actor(Actor a) {
        if (a == null || a.id == null) throw new CatalogException("INVALID_ACTOR", "需要可信内部操作人");
        text(a.id, 64, "操作人ID", true);
        text(a.name, 128, "操作人名称", false);
    }

    private void text(String value, int max, String name, boolean nonblank) {
        if (value != null
                && (value.length() > max
                        || value.indexOf('\0') >= 0
                        || nonblank && value.trim().isEmpty()))
            throw new CatalogException("INVALID_PARAMETER", name + "无效或超过长度限制");
    }
}
