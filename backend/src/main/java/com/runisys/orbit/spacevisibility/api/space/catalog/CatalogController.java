package com.runisys.orbit.spacevisibility.api.space.catalog;

import static com.runisys.orbit.spacevisibility.api.space.catalog.CatalogJson.*;
import static com.runisys.orbit.spacevisibility.application.space.catalog.CatalogModels.*;
import static com.runisys.orbit.spacevisibility.application.space.catalog.CatalogWriteModels.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.runisys.orbit.spacevisibility.application.space.catalog.*;
import com.runisys.orbit.spacevisibility.application.space.catalog.CatalogImportModels.*;
import java.io.*;
import java.time.Instant;
import java.util.*;
import javax.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

/** 新目录管理HTTP薄边界；绑定白名单和可信操作人后调用已有服务，不重新实现解析、校验或事务。 */
@RestController
@RequestMapping(CatalogController.BASE)
public class CatalogController {
    public static final String BASE = "/api/v1/space/catalog";
    private final CatalogAccessPolicy policy;
    private final ObjectProvider<CatalogImportService> imports;
    private final CatalogReadService reads;
    private final CatalogWriteService writes;

    public CatalogController(
            CatalogAccessPolicy policy,
            ObjectProvider<CatalogImportService> imports,
            CatalogReadService reads,
            CatalogWriteService writes) {
        this.policy = policy;
        this.imports = imports;
        this.reads = reads;
        this.writes = writes;
    }
    /** 公开轻量能力发现；无目录查询和运行资源副作用，分别声明新目录与旧载荷写权限。 */
    @GetMapping("/capabilities")
    public Map<String, Object> capabilities() {
        return policy.capabilities();
    }
    /** multipart流交既有上传服务，原幂等头不做trim；正常202仅保证可靠落盘及批次保存，不固定异步阶段。 */
    @PostMapping(value = "/imports", consumes = "multipart/form-data")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public JsonNode upload(
            @RequestParam MultipartFile file,
            @RequestParam String catalogType,
            @RequestParam String format,
            @RequestParam(defaultValue = "UPSERT") String mode,
            @RequestParam(required = false) String defaultBelong,
            @RequestParam(required = false) String sourceNote,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @RequestParam Map<String, String> fields)
            throws IOException {
        Actor actor = policy.require(CatalogAccessPolicy.WRITE);
        if (!new HashSet<>(
                        Arrays.asList(
                                "catalogType", "format", "mode", "defaultBelong", "sourceNote"))
                .containsAll(fields.keySet())) throw invalid();
        if (file.isEmpty()) throw new CatalogException("EMPTY_FILE", "上传文件不能为空", 400);
        try (InputStream input = file.getInputStream()) {
            return exact(
                    imports.getObject()
                            .upload(
                                    input,
                                    new UploadRequest(
                                            file.getOriginalFilename(),
                                            type(catalogType),
                                            format(format),
                                            mode(mode),
                                            defaultBelong,
                                            sourceNote,
                                            key),
                                    actor));
        }
    }
    /** UTC闭区间和操作人历史查询；页码默认1、每页50、上限200，由已有服务复核。 */
    @GetMapping("/imports")
    public JsonNode history(
            @RequestParam(required = false) String catalogType,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(required = false) String operatorId,
            @RequestParam(defaultValue = "1") int pageNumber,
            @RequestParam(defaultValue = "50") int pageSize) {
        policy.require(CatalogAccessPolicy.READ);
        return exact(
                imports.getObject()
                        .history(
                                catalogType == null ? null : type(catalogType),
                                status,
                                instant(from),
                                instant(to),
                                operatorId,
                                pageNumber,
                                pageSize));
    }
    /** 读取持久化批次小视图及问题；返回完整camelCase合同，不暴露运行文件路径。 */
    @GetMapping("/imports/{batchId}")
    public JsonNode batch(@PathVariable String batchId) {
        policy.require(CatalogAccessPolicy.READ);
        return exact(imports.getObject().batch(batchId));
    }
    /** 分页预览仅过滤VALID/WARN/ERROR及关键词，raw/normalized/before/after递归适配精确数值副本。 */
    @GetMapping("/imports/{batchId}/rows")
    public JsonNode rows(
            @PathVariable String batchId,
            @RequestParam(defaultValue = "1") int pageNumber,
            @RequestParam(defaultValue = "50") int pageSize,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String keyword) {
        policy.require(CatalogAccessPolicy.READ);
        return exact(imports.getObject().rows(batchId, pageNumber, pageSize, status, keyword));
    }
    /** 显式重校验无业务请求体，不能自报操作人；沿用已有异步校验和终态限制，正常202。 */
    @PostMapping("/imports/{batchId}/validate")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public JsonNode validate(
            @PathVariable String batchId, @RequestBody(required = false) String body) {
        Actor a = policy.require(CatalogAccessPolicy.WRITE);
        if (body != null && !body.trim().isEmpty()) throw invalid();
        return exact(imports.getObject().revalidate(batchId, a));
    }
    /** 仅允许提交确认、原因、WARN授权和两个版本；确认口令及事务/幂等冲突由已有写服务检查。 */
    @PostMapping("/imports/{batchId}/commit")
    public JsonNode commit(
            @PathVariable String batchId,
            @RequestBody String body,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        Actor a = policy.require(CatalogAccessPolicy.WRITE);
        ObjectNode n =
                body(
                        body,
                        "confirmText",
                        "reason",
                        "allowWarnings",
                        "expectedVersion",
                        "baseCatalogVersion");
        return exact(
                writes.commit(
                        batchId,
                        new CommitRequest(
                                text(n, "confirmText"),
                                text(n, "reason"),
                                bool(n, "allowWarnings"),
                                version(n, "expectedVersion"),
                                version(n, "baseCatalogVersion"),
                                key),
                        a));
    }
    /** DELETE权限保护最近批次反向回滚；传入批次/目录版本，不重新解析源文件或冻结旧版本。 */
    @PostMapping("/imports/{batchId}/rollback")
    public JsonNode rollback(@PathVariable String batchId, @RequestBody String body) {
        Actor a = policy.require(CatalogAccessPolicy.DELETE);
        ObjectNode n =
                body(body, "confirmText", "reason", "expectedVersion", "expectedCatalogVersion");
        return exact(
                writes.rollback(
                        batchId,
                        new RollbackRequest(
                                version(n, "expectedVersion"),
                                version(n, "expectedCatalogVersion"),
                                text(n, "reason"),
                                text(n, "confirmText")),
                        a));
    }
    /** 管理读默认ACTIVE；路径类型只接受三个小写复数，稳定版本随同一短事务读取。 */
    @GetMapping("/items/{catalogType}")
    public JsonNode items(
            @PathVariable String catalogType,
            @RequestParam(defaultValue = "ACTIVE") String state,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String source,
            @RequestParam(required = false) String modelType,
            @RequestParam(required = false) String belong,
            @RequestParam(defaultValue = "1") int pageNumber,
            @RequestParam(defaultValue = "50") int pageSize) {
        policy.require(CatalogAccessPolicy.READ);
        Query q = new Query();
        q.state = state;
        q.keyword = keyword;
        q.source = source;
        q.modelType = modelType;
        q.belong = belong;
        q.pageNumber = pageNumber;
        q.pageSize = pageSize;
        return exact(reads.items(pathType(catalogType), q));
    }
    /** 单条管理对象默认隐藏软删除项；半长轴管理字段semiMajorAxis保持米单位。 */
    @GetMapping("/items/{catalogType}/{catalogKey}")
    public JsonNode item(
            @PathVariable String catalogType,
            @PathVariable String catalogKey,
            @RequestParam(defaultValue = "false") boolean includeDeleted) {
        policy.require(CatalogAccessPolicy.READ);
        return exact(reads.item(pathType(catalogType), catalogKey, includeDeleted));
    }
    /** 原三态patch交已有归一化器；半长轴仅semiMajorAxisKm公里，编辑无需额外确认口令。 */
    @PutMapping("/items/{catalogType}/{catalogKey}")
    public JsonNode edit(
            @PathVariable String catalogType,
            @PathVariable String catalogKey,
            @RequestBody String body) {
        Actor a = policy.require(CatalogAccessPolicy.WRITE);
        ObjectNode n = body(body, "patch", "expectedRowVersion", "reason", "allowWarnings");
        if (!n.path("patch").isObject()) throw invalid();
        // 身份字段即使嵌入patch也不作为可忽略业务WARN；必须在进入事务前明确拒绝。
        for (String identity : Arrays.asList("operatorId", "operatorName", "roles", "actor"))
            if (n.path("patch").has(identity)) throw invalid();
        return exact(
                writes.edit(
                        pathType(catalogType),
                        catalogKey,
                        new EditRequest(
                                (ObjectNode) n.get("patch"),
                                version(n, "expectedRowVersion"),
                                text(n, "reason"),
                                null,
                                bool(n, "allowWarnings")),
                        a));
    }
    /** 原因、当前行版本及确认删除口令由服务校验，保留记录ID和业务值，仅执行软删除。 */
    @DeleteMapping("/items/{catalogType}/{catalogKey}")
    public JsonNode delete(
            @PathVariable String catalogType,
            @PathVariable String catalogKey,
            @RequestBody String body) {
        Actor a = policy.require(CatalogAccessPolicy.DELETE);
        ObjectNode n = body(body, "confirmText", "reason", "expectedRowVersion");
        return exact(
                writes.delete(
                        pathType(catalogType),
                        catalogKey,
                        new SingleChangeRequest(
                                version(n, "expectedRowVersion"),
                                text(n, "reason"),
                                text(n, "confirmText")),
                        a));
    }
    /** DELETE权限恢复原记录；只要求原因与当前行版本，不新增手工确认口令或重新导入。 */
    @PostMapping("/items/{catalogType}/{catalogKey}/restore")
    public JsonNode restore(
            @PathVariable String catalogType,
            @PathVariable String catalogKey,
            @RequestBody String body) {
        Actor a = policy.require(CatalogAccessPolicy.DELETE);
        ObjectNode n = body(body, "reason", "expectedRowVersion");
        return exact(
                writes.restore(
                        pathType(catalogType),
                        catalogKey,
                        new SingleChangeRequest(
                                version(n, "expectedRowVersion"), text(n, "reason"), null),
                        a));
    }
    /** 追加审计只读分页，完整ChangeQuery字段透传，前后像仍为canonical米值并局部精确序列化。 */
    @GetMapping("/changes")
    public JsonNode changes(
            @RequestParam(required = false) String catalogType,
            @RequestParam(required = false) String catalogKey,
            @RequestParam(required = false) String batchId,
            @RequestParam(required = false) String action,
            @RequestParam(required = false) String operatorId,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(defaultValue = "1") int pageNumber,
            @RequestParam(defaultValue = "50") int pageSize) {
        policy.require(CatalogAccessPolicy.READ);
        ChangeQuery q = new ChangeQuery();
        q.type = catalogType == null ? null : type(catalogType);
        q.catalogKey = catalogKey;
        q.batchId = batchId;
        q.action = action;
        q.operatorId = operatorId;
        q.from = instant(from);
        q.to = instant(to);
        q.pageNumber = pageNumber;
        q.pageSize = pageSize;
        return exact(reads.changes(q));
    }
    /** 下载全部问题CSV，固定安全附件名和UTF-8 BOM；writer负责中文/公式中和且不关闭调用方流。 */
    @GetMapping("/imports/{batchId}/errors.csv")
    public void errors(@PathVariable String batchId, HttpServletResponse response)
            throws IOException {
        policy.require(CatalogAccessPolicy.READ);
        // 先校验批次存在，避免流开始后再尝试写入JSON错误。
        imports.getObject().batch(batchId);
        download(response, false, "catalog-errors.csv");
        imports.getObject().writeErrorsCsv(batchId, response.getOutputStream());
    }
    /** 统一catalogType参数选择CSV/XLSX官方模板；校验所有参数后才开始附件响应。 */
    @GetMapping("/imports/template")
    public void template(
            @RequestParam String catalogType,
            @RequestParam String format,
            HttpServletResponse response)
            throws IOException {
        policy.require(CatalogAccessPolicy.READ);
        CatalogType t = type(catalogType);
        FileFormat f = format(format);
        if (f != FileFormat.CSV && f != FileFormat.EXCEL) throw invalid();
        download(
                response,
                f == FileFormat.EXCEL,
                f == FileFormat.EXCEL ? "catalog-template.xlsx" : "catalog-template.csv");
        imports.getObject().writeTemplate(t, f, response.getOutputStream());
    }

    private void download(HttpServletResponse r, boolean excel, String filename)
            throws IOException {
        r.setContentType(
                excel
                        ? "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
                        : "text/csv;charset=UTF-8");
        r.setHeader("Content-Disposition", "attachment; filename=\"" + filename + "\"");
        if (!excel) r.getOutputStream().write(new byte[] {(byte) 0xef, (byte) 0xbb, (byte) 0xbf});
    }

    static CatalogType pathType(String value) {
        if ("satellites".equals(value)) return CatalogType.SATELLITE;
        if ("targets".equals(value)) return CatalogType.TARGET;
        if ("stations".equals(value)) return CatalogType.STATION;
        throw invalid();
    }

    static CatalogType type(String value) {
        try {
            return CatalogType.valueOf(value);
        } catch (RuntimeException e) {
            throw invalid();
        }
    }

    static FileFormat format(String value) {
        try {
            return FileFormat.valueOf(value);
        } catch (RuntimeException e) {
            throw invalid();
        }
    }

    static ImportMode mode(String value) {
        try {
            return ImportMode.valueOf(value);
        } catch (RuntimeException e) {
            throw invalid();
        }
    }

    static Instant instant(String value) {
        try {
            return value == null ? null : Instant.parse(value);
        } catch (RuntimeException e) {
            throw invalid();
        }
    }
}
