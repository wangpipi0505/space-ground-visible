# C06 空间目录 HTTP 使用说明

本分册连接导入、校验、事务、管理读及审计服务，使用 demo 验证边界。没有生产登录、Bearer 或可信网关认证。生产目录写入始终关闭；完整使用、外置运行根与部署流程见[目录使用与部署说明](空间目录使用与部署说明.md)，C08实际容量证据见[实现报告](../verification/C08/实现报告.md)。

## 能力与配置

先请求 `GET /api/v1/space/catalog/capabilities`。响应固定 camelCase：`enabled/readAllowed/writeAllowed/deleteAllowed/legacyPayloadWriteAllowed/identityMode/operatorName/maxFileSizeBytes/maxRows`。最大目录文件 20971520 字节、20000 行。能力接口不查询目录大表，不创建导入存储或 worker；不输出本地路径或角色来源。

`space.catalog.import.enabled` 默认 false，关闭时除能力接口外新目录路由均 404，导入存储和 worker 不注册。`identityMode` 为 DISABLED。轻量内部读写服务仍可供旧载荷事务使用。

唯一活动 profile 必须精确为 `demo`。开启导入即可读，默认 `space.catalog.demo-allow-anonymous-write=false` 时为 DEMO_READ_ONLY。仅以显式启动参数 `--space.catalog.demo-allow-anonymous-write=true` 授权本期演示写/删，此时 DEMO_ANONYMOUS。`application-demo.yml` 不默认开放写入。启动示意参数（数据库与运行根由隔离环境另行明确配置）：

```text
--spring.profiles.active=demo
--space.catalog.import.enabled=true
--space.catalog.import.storage-root=<独立运行目录>
--space.catalog.demo-allow-anonymous-write=true
```

无活动 profile、prod、production、demo+prod 或任意其他组合，即使显式开关 true 也禁止写入。新目录生产读没有可信身份返回 401 UNAUTHENTICATED，写入返回 403 CATALOG_WRITE_DISABLED；能力为 PRODUCTION_CLOSED。此规则不是生产认证实现。

可信演示身份固定为 `DEMO_USER` / `演示操作人`。不信任 X-Operator-Id、X-User、roles 等头、Cookie 或请求体。权限精确为 SPACE_CATALOG_READ（查询/下载）、SPACE_CATALOG_WRITE（上传/重校验/提交/编辑）、SPACE_CATALOG_DELETE（删除/恢复/回滚）。OPTIONS 不执行业务动作。明确配置允许来源时，目录专属 CORS 映射允许 Content-Type 与 Idempotency-Key，下载暴露 Content-Disposition；旧接口 CORS 头白名单保持。

两个旧 PUT `/api/v1/space/satellites/{satelliteId}/payload` 与 `/payload-profiles` 同样要求唯一 demo 加显式写开关，并使用上述 Actor 和 C05 事务；不绑定 import.enabled。能力 `legacyPayloadWriteAllowed` 单独表达此权限，不能用新目录 writeAllowed 代替。旧 URL、字段、成功响应与其他旧读/计算/弹道接口保持原合同。

## HTTP 合同

根路径 `/api/v1/space/catalog`。完整逐字段 schema 为 [静态 OpenAPI](openapi/openapi.json)，没有 `/v3/api-docs`。

| 方法 | 相对 URL | 正常状态 | 请求/响应 |
| --- | --- | --- | --- |
| POST | /imports | 202 | multipart 文件与导入参数 → CatalogBatch |
| GET | /imports | 200 | 历史筛选 → CatalogBatchPage |
| GET | /imports/template | 200 | catalogType/format → CSV/XLSX |
| GET | /imports/{batchId} | 200 | CatalogBatch |
| GET | /imports/{batchId}/rows | 200 | status/keyword/分页 → CatalogRowPage |
| GET | /imports/{batchId}/errors.csv | 200 | 完整错误 CSV |
| POST | /imports/{batchId}/validate | 202 | 无业务请求体 → CatalogBatch |
| POST | /imports/{batchId}/commit | 200 | CatalogCommitRequest → CatalogBatch |
| POST | /imports/{batchId}/rollback | 200 | CatalogRollbackRequest → 新反向 CatalogBatch |
| GET | /items/{catalogType} | 200 | state/keyword/source/modelType/belong/分页 → CatalogItemPage |
| GET | /items/{catalogType}/{catalogKey} | 200 | includeDeleted 默认 false → CatalogItem |
| PUT | /items/{catalogType}/{catalogKey} | 200 | CatalogEditRequest → CatalogItem |
| DELETE | /items/{catalogType}/{catalogKey} | 200 | CatalogDeleteRequest → CatalogItem |
| POST | /items/{catalogType}/{catalogKey}/restore | 200 | CatalogRestoreRequest → CatalogItem |
| GET | /changes | 200 | 审计筛选 → CatalogChangePage |
| GET | /capabilities | 200 | CatalogCapabilities |

路径类型仅 `satellites/targets/stations`；上传、历史、模板和审计的 catalogType 仅 `SATELLITE/TARGET/STATION`。模板统一参数名 catalogType，不提供 type 别名。上传字段 `file/catalogType/format/mode/defaultBelong/sourceNote`，format 为 TLE/CSV/JSON/EXCEL，mode 默认 UPSERT，可选 UPDATE_ONLY；SYSTEM 不允许外部伪造。可选 Idempotency-Key 头原值传入已有服务。可靠文件及批次保存后返回 202，异步可能已完成，不承诺仍 PARSING；按批次 URL 轮询。

所有分页为 pageNumber 默认 1、pageSize 默认 50、最大 200。历史筛选 catalogType/status/from/to/operatorId；审计筛选 catalogType/catalogKey/batchId/action/operatorId/from/to，action 为 CREATE/UPDATE/DELETE/RESTORE。from/to 是 UTC ISO Instant 闭区间。行预览 status 为 VALID/WARN/ERROR；管理 state 为 ACTIVE/DELETED/ALL。

提交 JSON 仅 `confirmText/reason/allowWarnings/expectedVersion/baseCatalogVersion`，确认文字“确认导入”；幂等头独立。回滚仅 `confirmText/reason/expectedVersion/expectedCatalogVersion`，确认文字“确认回滚”。编辑仅 `patch/expectedRowVersion/reason/allowWarnings`；删除仅 `confirmText/reason/expectedRowVersion`，确认文字“确认删除”；恢复仅 `reason/expectedRowVersion`。编辑与恢复不需要手工确认口令。所有变更原因去两端 Unicode 空白后 10..200 字符；版本必填非负 long。新 JSON 顶层未知字段（含 operatorId/operatorName/roles 及只读控制字段）400，不能用 allowWarnings 绕过。补丁沿用三态业务字段：无键保留、null 清空、有值设置；只读字段由已有服务阻断。ERROR 始终阻断，WARN 需明确 allowWarnings=true。

## 精确数值与下载

仅新增目录 JSON 响应递归将 DECIMAL/浮点节点变成十进制普通文本，超过 JS 安全整数 9007199254740991 的整数也变成十进制文本；安全计数/版本/页码仍数字。raw/normalized/before/after/审计嵌套同样处理，null 与三态保留，不改服务原节点及内部快照。OpenAPI 用 number|string 或 integer|string 表达。前端必须按精确文本保存和编辑小数，不能经 double 来回换算。

管理 CatalogItem 半长轴字段 `semiMajorAxis` 为米，不返回 semiMajorAxisM 别名。文件和编辑 patch 只接收 `semiMajorAxisKm` 公里；预览 normalized/before 及审计 canonical 快照保留 `semiMajorAxisM` 米。其他角度为度、heightM 米、weightKg 千克。版本请求允许合法非负整数文本，拒绝小数、超 long 或负值。旧计算 JSON 不适用此文本适配。

错误统一 `{code,error,requestId,conflictKeys?}`；requestId 每次失败生成 UUID，conflictKeys 仅非空时返回，最多 20 稳定键。非法参数/绑定/JSON 400，无身份读 401，写关闭 403，关闭/不存在 404，版本/动作/幂等冲突 409，字节/资源超限 413，WARN/ERROR 校验 422，导入队列满 503，安全持久化或意外故障 500。错误不输出 SQL、本地绝对路径或完整栈。

CSV UTF-8 带 BOM，下载仅固定附件名 `catalog-errors.csv` 或 `catalog-template.csv`；XLSX MIME 为 application/vnd.openxmlformats-officedocument.spreadsheetml.sheet，固定 `catalog-template.xlsx`。完整错误下载不截断为首屏 20 条；中文与公式前缀按已有 writer 中和，不改变数据库原值。仍用既有全局 multipart 配置（默认 64MiB 文件与额外 65536 字节请求开销），目录服务实际流固定 20MiB；仅目录精确上传 URL 适配容器 multipart 400/413。

C08收紧解析放大边界：行/对象最多64字段、字段名128字符、全文件未知字段20,000个、JSON最多2,000,000 token（原深度64、单元格65,536字符、20MiB/20k行保持）。JSON数值token最多1100字符，有效位数/scale绝对值最多1000；正常1e3等科学记数仍精确接受。JSON文件在建树前超限则批次NUMBER_LIMIT失败；HTTP补丁及已有历史raw出站超限明确413 NUMBER_LIMIT，不展开异常指数，也不静默改为0或丢值。CSV/JSON文本既有数值守卫仍返回行INVALID_NUMBER。稳定键拒绝单独`.`/`..`。异步解析超限可能先202接收，随后批次VALIDATION_FAILED，GET仍200并带明确limit issue；不会截断后标为已校验，错误CSV不代表未处理行已全部校验，须修正重传。前置实际字节/容器或JSON补丁/历史数值资源超限直接413。

任务详情保留 requestJson/resultJson/skippedPairsJson/selectionJson，C05 新增 snapshotSchemaVersion/catalogVersions/catalogSnapshotJson/catalogSnapshotAvailable。旧 NULL 快照显示不可用，不能用当前目录冒充历史输入或重算。
