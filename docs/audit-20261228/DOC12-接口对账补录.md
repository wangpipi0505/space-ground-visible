# DOC12 接口对账补录审核（2026-12-29）

事项：接口文档全量对账——以 `backend/src/main/java/com/runisys/orbit/spacevisibility/api/` 代码枚举全部 REST 端点，与 docs/接口文档.md、docs/接口使用说明.md 已收录端点做完整 diff；缺失端点逐个按现行契约补录；刷新交付包并校验老包零污染。
分支：`codex/vue2-js-node14`。延续 DOC11 口径：文档只写现状，历史措辞零容忍。

## 1. 端点全集（以代码为准）

枚举脚本：`docs/audit-20261228/DOC12-verify-endpoints.py`（解析各 Controller 类级 `@RequestMapping` 与方法级 `@GetMapping/@PostMapping/@PutMapping/@DeleteMapping`，含中间注解与跨行参数；脚本曾三次修正：中间注解 `@ResponseStatus`、路径拼接、返回类型 `ResponseEntity<?>` 通配符——最终全集与手工 grep 逐一核对一致）。

全集共 **41** 个端点（空间 28、弹道计算 6、辅助 7），与各 Controller 对应：

| Controller | 端点 |
| --- | --- |
| SpaceVisibilityController（15） | GET `/api/v1/space/health`、GET `/satellites`、GET `/satellites/page`、GET `/satellites/options`、GET/PUT `/satellites/{satelliteId}/payload`、GET/PUT `/satellites/{satelliteId}/payload-profiles`、GET `/stations`、GET `/defaults`、POST `/targets/query`、GET `/targets/belong-options`、POST `/downlink/plan`、POST `/downlink/validate-window`、POST `/visibility/plan` |
| PlanningTaskController（4） | POST `/api/v1/space/visibility/tasks`、GET `/{taskId}`、GET `/{taskId}/result`、DELETE `/{taskId}` |
| VisibilityTaskResultController（5） | GET `/api/v1/space/visibility/task-results`、GET/PUT/DELETE `/{id}`、PUT `/{id}/selection` |
| VisibilityCheckController（1） | POST `/api/v1/space/visibility-check` |
| VisibilityWindowsController（1） | POST `/api/v1/space/visibility-windows` |
| SpaceWindowSearchController（1） | POST `/api/v1/space/visibility/search` |
| SpaceWindowCompatibilityController（1） | POST `/api/v1/space/visibility/search/compat` |
| BallisticVisibilityController（2） | GET `/api/orbit/health`、POST `/api/orbit/visibility/search` |
| BallisticFitController（2） | GET `/api/trajectory/health`、POST `/fit/package102` |
| BallisticSimulationController（1） | POST `/api/trajectory/simulate` |
| BallisticRetimeController（1） | POST `/api/trajectory/retime` |
| BallisticPayloadController（1） | POST `/api/v1/ballistic/payloads/preview` |
| BallisticFileController（4） | POST `/api/v1/ballistic/files`、POST `/register-result`、GET `/{fileId}/preview`、GET `/{fileId}/download` |
| TargetPhaseNotesController（2） | POST `/api/v1/ballistic/phase-notes/validate`、POST `/export` |

范围说明：`backend/.../spacevisibility/agentplatform/AgentPlatformDispatchController.java` 不在本轮枚举范围（未跟踪工作目录文件，不属于 api/ 交付包）。

## 2. 对账 diff

- 补录前已收录 40 个：接口文档.md ### 01—### 36（36 个）+ 阶段注记 2 个（validate/export）+ 独立搜索/兼容接口 2 个（### 30—35 与分册重复承载）。
- **缺失 1 个：`POST /api/v1/space/visibility-windows`**（目标可见窗口计算，功能②；VisibilityWindowsController.windows）。任务书预怀疑的 ④ 观测规划 plan/tasks（### 15/16）、文件上传下载（### 25—28）、载荷预览（### 29）均已在册，diff 确认不缺。
- 补录后复核：`python -I docs/audit-20261228/DOC12-verify-endpoints.py` → 端点全集=41，缺失=0，每条路由唯一注册（输出：DOC12-endpoints-reconcile.txt）。

## 3. 逐个补录位置

| 文档 | 位置 | 内容 |
| --- | --- | --- |
| docs/接口文档.md | 头部计数行 | “覆盖 40 个操作，空间 27 个” → “41 个操作，空间 28 个” |
| docs/接口文档.md | `### 37 目标可见窗口计算`（### 36 之后、“## 完整字段组件”之前，编号顺延） | 端点行、总述（输入解析链与单时刻验证接口同源、扫描复用空间规划同一粗选/精选判定，链接算法说明 6.1/6.2、页面 TargetVisibilityWindowsView.vue、三份源码链接）、请求顶层字段表（8 字段）、响应字段表（顶层 6 项 + satellites[] 行头 4 字段 + windows[] 详情行 9 字段 + HIGH_FIDELITY propagationDetails 7 子字段）、扫描与校验说明（判定链、光照分段、7 天上限、导弹覆盖预检、无组合跳过语义、400/500 错误体）、T30 保存样例链接、curl 示例。样式与 ### 36 一致 |
| docs/接口使用说明.md | 空间路由表引言 | “以下25条空间路由全部在用” → “26条” |
| docs/接口使用说明.md | 空间路由表新行（`POST /visibility-check` 行后） | `POST /visibility-windows`：开始时间 + 结束时间/时长二选一，条目结构与 visibility-check 一致，输出行头卫星列表与窗口详情行，时段上限 7 天，propagationMode 缺省 J2_RK4 |

契约实读来源：VisibilityWindowsController（响应装配、HttpMessageNotReadable 400）、VisibilityWindowsRequest.WindowsRequest（8 字段与二选一规则）、VisibilityCheckService.resolveSatellites/resolvePayloads（propMode 缺省、载荷缺省 `{satelliteId}-SPACE`/对空对地回填）、VisibilityWindowsService（7 天上限、步长校验、TWO_BODY/HIGH_FIDELITY 解禁与 propagationDetails 仅 HIGH_FIDELITY 输出、导弹覆盖预检、纳秒精度时长）、OrbitStateProviderFactory.normalizePropagationMode（三档归一与未知拒绝）、ApiExceptionHandler（400/500 错误体）。行为语义与 docs/可见窗口算法说明-20261228.md 6.1/6.2 现行口径一致。

## 4. 实测验证（8080 串行 30s 不重试）

- 保存样例复现：`verification/T30/stk-cross-validation-20261226/results/our/STK03-B3-A0174-req.json` 与 `STK03-B3-DSAT-req.json`（均为本端点请求，功能②）实测 HTTP 200，响应解析后与保存的 resp 文件逐位一致（A0174 零窗口行、DSAT 14 条窗口行）。
- 字段比对：响应顶层/satellites[]/windows[] 键集与 ### 37 字段表逐字段一致；HIGH_FIDELITY 请求实测返回 `propagationDetails` 七个子键一致；J2_RK4 响应无 `propagationDetails`。
- 语义验证：`durationSec=7200` 实测 endTimeUtc 推算回显；`endTimeUtc+durationSec` 同供实测 400 `{"code":"INVALID_ARGUMENT","error":"endTimeUtc 与 durationSec 二选一，不能同时提供"}`；正文 curl 示例实测 200（零窗口卫星同样输出）。
- 明细：DOC12-live-check.txt（10 项全 PASS）。

## 5. 包刷新与零污染

- docs/接口文档.md（395f4887ec81fc10…）、docs/接口使用说明.md（7a01e7488a2824de…）逐字节覆盖至 `output/deliverables/20261229-013849/space-ground-visible-vue2-source-dist/docs/`；交付包 9 篇文档逐篇 sha256 仓库与 dist 一致。
- 复用 `DOC10-repack.py` 重建 `space-ground-visible.zip` 与 `SHA256SUMS.txt`：PASS 1 集合预检 10414 条目、PASS 2 整包重建 testzip 通过、PASS 3 SHA256SUMS 10416 行重建（dist.zip 两处哈希一致且未变）、PASS 4 全量逐行复算全 OK（DOC12-repack-result.txt）。
- 老包 `output/deliverables/20261202-141047/` 复用 `DOC10-verify-oldpkg.py` 与 `doc04-oldpkg-hash-before.json` 逐位比对：顶层三件与 content_folder 10249 文件全量哈希一致，零污染（DOC12-verify-oldpkg-result.txt）。

## 6. 自查

- 补录后 diff（端点全集 41 vs 两文档）零缺失；分册承载的端点（orbit search、fit/simulate/retime、phase-notes 2 个）登记“分册/专项说明承载”。
- 新增文本违禁词自查（原版/旧版/以前/此前/已改为/已执行/暂缓/退役/保留原/不再使用/原始交付/旧/历史/新增/沿原/按原/原有）：### 37 小节与使用说明新行均 0 命中。
- `docs/openapi/openapi.json` 未收录本端点——OpenAPI 为机器合同而非本轮对账对象（任务范围为两篇文档），如实记录，未改动 openapi.json 与 A02 证据链。
- 接口文档.md 中“35条curl方法”“35路由验证矩阵”为 A01 证据工件名，非现路由数声明，保持原样。

## 7. 提交

- 提交：`docs(前后端): 接口文档全量对账补录缺失端点 [DOC12]`，标签 `task/DOC12`。
