# C08 实现报告：全链路、容量、安全恢复与独立部署验收

基线 `70661ad58afde75ed6833a98eefa54b27e087466`，分支 `codex/space-catalog-management`。本项按 `执行说明.md` 完成当前 C08，实现与报告交回根代理独审；未提交、未改索引/标签、未推进 D 阶段或部署生产。台账及总计划原有修改归根代理维护。本报告不把历史 C06/C07 结果冒充本轮通过。

## 1. 最终结果与范围

- Java8 完整测试 **539项：537实际通过、0失败、0错误、2个旧Windows符号链接权限skip**；仅统计最终命令UTC时间窗内新写XML，共 104 份，目录与每份SHA见 `最终验证摘要.json`。两个skip不计通过。
- 最终前端 **35文件190项全部通过（实际参数--maxWorkers=1）**，同版本vue-tsc与Vite构建退出0；保留初轮180项、首修182项及前轮184项各自源SHA与双流。
- 真实 Vue 四格式 multipart→批次/行预览→确认提交→旧工作台→真实下传/异步规划 SUCCEEDED→历史详情；CSV星与TLE星分别得到8窗、6窗，任务均完成2/2组合。观测结果本场景为空弧段，属于实际计算结果，不声称存在非空观测弧段。
- 20k纯解析 **0.747844s**；真实上传、排队、解析及首次含库比对校验总等待 **3.319109s**；实际新轮重校验（含重解析及10万库比对） **2.490431s**；提交 **4.452564s**。实入库/审计各20,000，版本与抽样米值正确。
- 数值修复后/本轮全分支修复前冻结字节、同一100k业务数据、原V1—V14 schema：50样本目录P95 **204.295200ms**，100k审计历史 **138.375800ms**，3条实际导入批次历史 **24.962200ms**；达成本机H2验收目标，不外推生产SLA。
- 实际中断 RUNNING 任务与 UPLOADED 批次并重启，均明确失败且未自动续算；已持久化成功结果、完整快照与回滚审计仍可查。单独JAR实际启动、外置Orekit/运行根、独立最终静态前端和标准库同源网关已验证。

保留 Java8、Boot2.7.18、Orekit12.0、Vue/TS/ElementPlus及锁文件；数值模型/时间坐标/扫描口径和旧HTTP字段/格式不变。生产目录写入保持关闭，未接生产身份，未访问原版算法目录或停止原服务。

## 2. 本项实际缺陷、RED/GREEN及最小修复

### 2.1 保留段稳定键与解析资源边界

隔离空库成功提交稳定键 `.`，浏览器实际 `/items/stations/.` 被URL规范化到列表URL并返回分页对象，证明对象无法通过该详情入口往返。有限增长探针只取10行、16/128/512未知列，835/3561/13161字节分别产生160/1280/5120个issue；这是实测线性放大，不是实测OOM。

`red-parser`：3项断言级失败/0错误；新增键、列数、全文件未知字段预算回归。`red-field-name`：长字段名断言真实失败。修复仅拒绝新增`.`/`..`，不批改存量键；每行/JSON对象64字段、字段名128字符、全文件未知字段20,000个、JSON2,000,000 token（原20MiB、20k行、65536单元格字符、64层深度保持）。CSV/JSON/XLSX在构造大量行/诊断前施加适用边界；失败明确，不截断后仍标VALIDATED。相应CSV/XLSX/JSON边界与既有38项解析回归进入最终完整测试。

异步合同按实际观测表述：上传可能先202，随后批次VALIDATION_FAILED带FIELD_LIMIT等问题，GET仍200；只有前置流/容器超限直接413。错误下载不证明未处理行已全部校验。修正原文件后重传；超限失败无部分目录写入。旧宽表探针仅留在隔离历史中，未确认提交。

### 2.2 真实深分页瓶颈

初始100k目录P95 305.878700ms，未达300ms；原审计460.875900ms。完整SELECT投影大量字段后排序，H2优先选择单列软删除/审计过滤索引。曾试加联合索引、调整排序、移除冗余旧索引；保留实际未达样本与EXPLAIN/断言失败。中间删除旧索引的实验不进入最终代码或最终库，未改已交付V11—V14，也没有V15交付。

分页最终只修改 `CatalogWriteRepository`：同一短事务内按原where/order/limit/offset先选目标稳定键或审计ID，再回表取本页完整对象/JSON，外层保持原稳定顺序。没有缓存、分页协议、字段或索引DDL变化。真实深页/状态筛选/全字段、相同时间审计ID倒序回归6项定向通过；进入最终完整534项。

`red-pagination-index`/`green-pagination-index`/`red-pagination-order`/`red-audit-order`为当时实际断言证据，索引实验类已撤。曾有目录305.959700ms、审计463.668100ms仍排序；中间前缀/删索引方案目录36.543000ms而审计513.401400ms仍未达，不作为最终通过。最终新Temp输出无已删class，JAR不含V15或测试类。

严格同数据处理：初次原schema新库纯seed的185.88/99.01ms只作探索，不当作同数据前后比较。随后以受控JDBC只复制5张业务表，不复制DDL/索引/Flyway，逐表有序内容摘要完全相同（`capacity-same-data-copy`）：批次3、批次行40000、目标100000、审计100000、状态3。包含原20k真实导入和其余受控seed；原目标总数含1条demo，seed目标79,999。最终源重启后才采最终50样本，`capacity-schema-explain`保存真实repository完整SELECT/实际参数/EXPLAIN、原索引集合及Flyway1—14；摘要与版本保持。

### 2.3 历史快照提示及三态差异展示

原任务ID服务本来就返回字符串，真实ID `2114864694660472834` 成功在浏览器详情打开；关闭该风险候选，没有改ID解析或旧HTTP类型。

原历史抽屉没有明确快照状态。`red-history-snapshot`新增真实组件3项失败，修复后新记录只读显示“目录输入已冻结”、schema 1.0和目录版本；旧/缺失flag显示“无完整目录快照，不能按历史目录重算”。不查当前目录、不加重算按钮、不默认展开大快照。

人工查看真实清空预览发现未提供id/name/轨道等被误标“更新”。`red-diff-missing-keys`真实组件1失败1通过；`CatalogDiff`先判断after是否有键，缺键保留，显式null/0/false含义保持。首修静态浏览器又证明真实预览行after:null、规范化补丁在normalized，故只改state不足。`red-preview-normalized-source`实际 `CatalogBatchRows` 组件1失败1通过（断言DOM保留/将清空及旧值），最小补上after空时用normalized，已提交真实after仍优先；ImportRow仅补准确nullable类型。两级修复最终8项相关组件定向通过，最终35文件184项全通过。真实最终静态浏览器核对id/名称/米值保留、备注将清空，见 `fix2-browser-diff-state-static`。

所有失败原双流/命令不覆盖。差异修复阶段仅5个前端文件相对初轮冻结改变，当时后端源SHA一致，没有重复后端529；随后数值资源实证导致后端修复，已另外重新运行最终534项、打包、启动及相关容量，见下节。

### 2.4 独立小堆实证的极端JSON指数raw放大

根代理复核提出具体数值候选。读代码确认原`CatalogRowNormalizer.decimal`已有precision<=1000/abs(scale)<=1000，故关闭“文本/CSV在乘1000/setScale前无守卫”的假设，没有改该既有守卫。探针仅在独立`-Xms32m -Xmx128m` JVM、每次10秒超时，未将危险输入投递预览服务。

实际正指数1e1000000000被Jackson转为DoubleNode Infinity，归一化行错误，直接exact为NumberFormatException；持久化后quoted Infinity有界。实际负指数1e-1000000000保留DecimalNode，归一化虽有行错误，但对raw调用CatalogJson.exact真实触发小堆OOM、受控退出23。首探针因预设DecimalNode读取正指数而先NumberFormatException的失败原字节保留，不冒称该轮OOM。证据为`isolated-numeric-actual-raw`。

`red-numeric-resource`实际4项/3断言失败/0错误；历史raw防线的RED也在子JVM内完成（主JUnit不承受OOM）。最小修复仅在JSON数值token建树前、HTTP补丁入口及历史raw精确输出前检查：数值token<=1100字符，precision及abs(scale)<=1000；异常明确NUMBER_LIMIT/413，禁止toPlainString展开异常指数，不静默丢值。正常1e3/1e-3精确值保持；CSV/JSON文本原INVALID_NUMBER行语义不变。JSON文件仍是202接收后异步批次NUMBER_LIMIT失败；直接JSON补丁或历史raw出站资源拒绝是HTTP413。新增真实MVC补丁及异步上传断言证明无审计/目录写入、无危险raw预览遗留。

修复后61项相关解析/HTTP定向、18项数值/HTTP复核通过；独立小堆正负指数都明确NUMBER_LIMIT/413并退出0，历史raw子JVM回归也安全拒绝。最终Java8完整534项（532通过、2skip）、同源新JAR打包/实际启动、真实TLE页面及同数据50容量样本均重跑通过。只有后端与两份限额文档变化，前端184项相关字节完全相同，因此不重复前端整套。正常资源边界为校验限额，不是新增数值模型。

## 3. 真实HTTP与Vue矩阵

| 场景 | 本轮证据及实际结论 |
| --- | --- |
| CSV含BOM、引号、空comment | `c08-satellite.csv`真实控件上传/202→VALIDATED→COMMITTED，C08-SAT；原成功CSV在`browser-four-formats-corrected-selectors`首段/截图，命令整体随后因其他fixture警告终止，不能把整条命令当通过；最终HTTP批次和规划快照复核该成功事实 |
| JSON省略/null/空字符串 | C08-TARGET原文件省略country、comment:null；修正fixture归属为已知US后无警告提交；空字符串另批VALIDATION_FAILED，allowWarnings=true仍422、原名称不变；`functional-followup`及浏览器错误下载 |
| XLSX真实OOXML | `c08-station.xlsx`真实上传C08-STATION，无警告提交；初夹具误加站点不适用comment的失败保留，没有绕过ERROR |
| TLE三行/两行 | 三行合成NORAD99981真实浏览器导入；唯一TIME_PRECISION_NORMALIZED合法WARN先阻断、逐项认可后提交；双行HTTP更新保留名称，WARN不认可422、明确认可200 |
| 批次/行预览/校验/确认/查询 | 浏览器四格式全走真实服务，包含真实multipart、异步轮询、行差异和旧工作台刷新；成功/失败夹具分开，不把ERROR靠allowWarnings绕过 |
| 下载 | 真实Vue下载CSV/XLSX模板、完整错误CSV；文件在ignored runtime，`browser-management`/`browser-error-download-final`；MIME/BOM/公式中和合同另由本轮完整后端测试覆盖 |
| 清空/并发冲突/重校验 | `browser-management`真实comment旧值差异；并发PUT后409含请求号/冲突键C08-TARGET，重新校验确认后成功；最后静态保留/清空语义经新组件与浏览器复核 |
| 编辑/删除/恢复 | 真实Vue编辑，软删确认及原因、恢复无需额外口令；`functional-followup`另HTTP404/版本冲突/恢复与历史快照不变 |
| 最近/反向回滚/审计 | `browser-management`最新SYSTEM恢复批次→反向批次→再次反向回滚，实际审计前后像可见，未删除审计 |
| CSV星/XLSX站/JSON目标实际计算 | `browser-planning-corrected`：站星下传8窗、选第一868s窗口，观测任务9ff4492d-8d76-492e-bb93-985bd10f9029实际SUCCEEDED 2/2，历史详情200，含C08-SAT/C08-TARGET完整对象与SATELLITE3/TARGET1、米值7078137/7278137 |
| TLE也进入实际计算 | `browser-tle-planning-package-final`：最终独立JAR+静态页面，SAT-99981下传6窗、908s首窗，观测SUCCEEDED 2/2、历史详情200；原始结果在双流，不仅taskId |
| 历史冻结 | 原成功记录 `2114864694660472834` 在编辑/软删后快照与结果JSON原字节不变，恢复/回滚/真实重启/最终静态页面仍一致；`functional-followup`、`recovery-result.json`、`最终运行交接.json` |
| 视口 | 未变布局不重做C07全部三视口排列；本轮人工检查最终历史提示、保留/清空差异，C07三视口证据仍为历史，不冒称本轮重跑 |

夹具来源/生成规则及两套长度/SHA在 `test-data/reference/catalog/C08/来源与校验.md` 分列：历史真实上传的CSV为233字节、带BOM/CRLF；最终交付CSV为228字节、无BOM/LF。两个TLE与目标JSON也区分历史CRLF和最终LF；XLSX、clear.json字节未变。本目录为六个输入加来源说明共七文件，最终交付字节不是历史BOM输入的原字节，重放该历史场景须按来源说明在内存中可逆构造，不能混用两套SHA。TLE仅替换既有回归NORAD并重算校验位，不代表真实星；所有目录均为隔离合成数据，没有生产运行输出。

截图取证首轮曾在ElementPlus过渡动画/加载遮罩中截图，原图保留（含`*-first-transition.png`）；最终等待加载遮罩隐藏并禁用动画，保留字段顶部与清空行分别截图、人工复核，不拿被遮挡截图宣称可读。旧错误蓝标截图 `c08-diff-missing-keys-wrong-update.png` 与最终 `c08-diff-fixed-retained.png`/`c08-diff-fixed-cleared.png`均保留。

## 4. 性能环境、计时边界与容量事实

机器Windows11专业版10.0.26200，i5-14600KF（14核/20逻辑），可见内存33,337,620KiB；Java Temurin1.8.0_472，`-Xms256m -Xmx1536m`，H2 1.4.200文件库/MySQL模式。容量服务独立loopback18089，目录小demo18088不加载10万活动对象，未给仍供预览的服务投递OOM。

20k生成规则为唯一C08-CAP-000000..019999稳定键/名称、固定合成KEPLER/US/120kg；CSV **1780135字节**，SHA `25bfe2b8bb95a4471c88cf500eacbdb61359b205d65fc04d8fc4c125de8e2975`。首次文件未预热导入，服务已启动并初始化demo。纯解析是冷JVM main内计时，含ObjectMapper初始化与解析规范化，不含JVM进程创建或DB。上传总等待包含multipart构造/网络/可靠存储/排队/解析/校验/结果保存/100ms轮询，不能拆造独立解析阶段。实际重校验版本4→9、validatedAt推进，2.490431s还包括重解析及10万比对；最早8.6ms请求命中仍在scheduled中的no-op，不作为实际重校验指标。

| 指标 | 目标 | 最终实测 | 边界/样本 |
| --- | --- | --- | --- |
| 20k CSV纯解析 | ≤10s | 0.747844s | 单次冷JVM、真实文件、20000行 |
| 初次上传+解析+校验总等待 | 校验≤20s | 3.319109s | 含排队等更宽边界，不伪造独立阶段 |
| 真实新轮20k重校验 | ≤20s | 2.490431s | 版本/validatedAt真实推进；含10万库比对 |
| 20k提交 | ≤30s | 4.452564s | 客户端发起前至响应体读完；事务、审计/版本均含 |
| 100k目标ACTIVE分页P95 | ≤300ms | 204.295200ms | 原schema/同数据、pageSize50 |
| 100k审计历史P95 | ≤500ms | 138.375800ms | catalogType=TARGET、pageSize50 |
| 实际导入历史P95 | ≤500ms | 24.962200ms | 真实3条批次；不声称有10万批次 |

每类10次预热后50次串行样本；目录/审计页序列page=(i×37)%2000+1（i=0..49，最深1814页/offset90650），筛选/页深与初始失败一致。P95为排序后第ceil(0.95×50)=48个样本，nearest rank；起点在urllib请求前，终点原始响应体read完成，含网络/服务查询/序列化/传输，不含客户端随后JSON解码。重启后预热/暖态实测，不声称冷盘P95。完整50个毫秒样本在`capacity-100k-samples.json`，前后失败和所有中间样本分别留文件，未挑选一次通过。

提交复核20,000活动匹配行、20,000审计，行版本1、目录版本1；样本首/中/末名/半长轴7278137米正确。20,001另批异步ROW_LIMIT失败、目录仍20,000匹配且无部分提交。100k来自20k真实API、1条demo与79,999受控seed，另补80,000标明C08_SEED的审计；不是全走同一路径上传。最终新原schema库复制业务行后的SHA与原数据完全匹配，索引/迁移元数据未复制。H2性能不能外推MySQL/达梦生产SLA，二者未实机。

## 5. 权限、异常、安全及恢复矩阵

以下是本轮最终完整Java测试的实际覆盖，非只引用历史结果；没有为每个边界重复开浏览器。

| 边界 | 实际覆盖位置/结论 |
| --- | --- |
| 默认关闭/只读demo/唯一demo显式写/生产及混合profile关闭 | CatalogDisabledHttpTest、CatalogHttpTest及策略相关测试；功能关闭不创建worker/存储，生产写失败关闭 |
| 伪身份/角色 | CatalogHttpTest头/Cookie/JSON未知身份字段拒绝，固定DEMO_USER审计，未接生产身份 |
| 400/404/409/413/422/503与请求号/冲突键 | CatalogHttpTest/CatalogMultipartHttpTest、队列真实拒绝测试；本轮Vue实际409与错误422、HTTP恢复/404另有双流 |
| 文件/DB一致性、失败无部分写、队列恢复 | CatalogImportServiceTest、CatalogWriteFailureTest、CatalogWriteConcurrencyTest、CatalogRollbackServiceTest；不删除审计 |
| ZIP/宏/XXE/公式/文件名 | CatalogFileParserTest真实ZIP/XLSX宏和编码宏、压缩展开量、XXE、公式缓存拒绝、非法文件名；CatalogFileStorage/原弹道文件回归 |
| 单位、重复键、三态、deleted不可隐式复活 | CatalogFileParserTest、CatalogWriteServiceTest/CatalogReadServiceTest及新增真实深页测试；旧数值接口不改 |
| 原payload独立门控、审计与取消 | CatalogPayloadWriteTest/CatalogPayload相关HTTP、PlanningTaskControllerIntegrationTest及既有取消/快照回归全部在本轮完整命令中运行 |
| 新资源限制/保留段 | CatalogResourceBoundaryTest的6个用例及本轮实际HTTP异步失败；未实测OOM |
| 两个符号链接权限缺失 | CatalogImportServiceTest.rejectsPreexistingSymbolicStorageRoot、BallisticFileStorageTest旧结果符号链接用例skip；理由与完整XML索引见摘要，不计通过 |

真实重启恢复 `actual-restart-recovery-corrected`：实际RUNNING任务c0a00ae4-73d1-4fce-ad14-5272d76d54be、实际UPLOADED批次a0c46207-5718-447d-88c1-1db55f60570f；核对本任务PID/命令/Temp根后停止并重启。批次变VALIDATION_FAILED+INTERRUPTED，任务FAILED“上次进程未保存终态，未自动续算”；未使用受控seed非终态冒充。原文件source.bin SHA与上传SHA一致，成功记录结果/快照原字节不变，至少8条目标审计仍可查；快照、回滚审计及终态均持久化。首轮驱动误期待IMPORT_INTERRUPTED而真实码为INTERRUPTED的失败保留，修正驱动后再做一次真实中断，非改产品掩盖。

## 6. 冻结、原始命令与模块绑定

最终源映射395文件，整体指纹 `f387fcbeb22def38c6aeaf4b33263f5818a72ce4bb7a3f46f229b684c1899ab3`；后端指纹 `9b1958c428772fd22c254739da798e7af42168f9a1422457687a799de00b62b7`，前端指纹 `1c73c8b73c86dbec8abdc4f36ae7d547552616014538b63923a058c7dce70491`。`最终冻结源码.json`给逐文件SHA，`源码白名单.json`共37项；全分支修复前的395源映射、30项白名单及交接/报告均按final-review-fix-before-*保留原字节，其他历史前缀继续保留。七个夹具目录文件均未改，来源/BOM声明仍匹配。

每条命令保留实际argv/cwd/UTC/退出码、执行前后395源SHA及分离原始双流。以下四条为本轮最终权威命令，均exit0且前后相关模块映射等于最终冻结（审计末轮只变后端两文件，前端190/构建沿用完全相同前端模块字节）：

| 命令标签 | 时长 | UTC时间窗 |
| --- | --- | --- |
| `audit-final-java8-full` | 123.240s | `2026-10-27T01:44:02.429428+00:00` → `2026-10-27T01:46:05.669883+00:00` |
| `final-review-frontend-full-cleanup` | 79.114s | `2026-10-27T01:29:18.561463+00:00` → `2026-10-27T01:30:37.675892+00:00` |
| `final-review-frontend-build` | 20.319s | `2026-10-27T01:31:07.737048+00:00` → `2026-10-27T01:31:28.055716+00:00` |
| `audit-final-isolated-package` | 4.454s | `2026-10-27T01:46:52.856575+00:00` → `2026-10-27T01:46:57.310768+00:00` |

后端Java8下mvn -f <全新Temp>/pom.xml test；前端实际node node_modules/vitest/vitest.mjs run --maxWorkers=1运行全部35文件190项，原20秒超时未改；构建实际node调用已安装pnpm入口执行同锁定vue-tsc -b及Vite build；同源mvn package -DskipTests。隔离POM不改变产品POM/依赖/插件版本，资源排除本地配置与历史static，Surefire cwd为真实backend。首次新Temp POM漏设cwd导致539项20失败88错误2skip，属于环境配置失败，保留原双流与Temp初始POM/报告XML；可复跑setup驱动已补同一设置。默认并行和首次串行全套均189通过/T25 20秒超时1失败，单例原样通过。App测试文件13次挂载多数未卸载，采用VTU标准enableAutoUnmount(afterEach)修正测试生命周期；App整文件从78.134s/1超时降为18.61s/13项全通过，断言/20秒阈值/产品不变，再以--maxWorkers=1完成全套190项。原默认并行和首次串行不写通过。另有pnpm路径不存在导致CreateProcess未启动（无子进程退出码、两个空流另名前缀保存），及保护驱动发现历史25384已被外部38776取代而在停止任何服务前退出；均保存原记录。浏览器首轮已通过编辑/丢响应，因重复文件DUPLICATE_FILE警告未认可而提交按钮正确禁用；明确核对该已知警告后重跑全聚焦链通过，失败原截图另前缀保留。历史测试、驱动失败、产品RED和容量命令均保留，不被本轮覆盖。

前轮全分支审查修复四个已验证问题，产品/测试改变9文件（四问题8文件+既有App测试生命周期1文件）见第10节。容量与四格式全链未重跑，原实测是相应历史源的实际结果；本轮不改分页/CSV容量链路，不把历史容量冒称当前新后端全模块指纹完全相同。

## 7. 独立打包与本地交接

本轮全新Temp build同源独立JAR SHA **`193caefca64792e396a289fd0c5b0380cc162f848dfcf2f23612d647a1caa35a`**，365个产品class全部major52；V14存在，V15/已删索引测试/测试类/历史static/本地配置均未入包。未用mvn clean，未覆盖锁定主target JAR，旧交付包仍保留。

- 页面 http://127.0.0.1:5188 ，同源网关PID **54384**；静态根 `C:\Users\ADMINI~1\AppData\Local\Temp\space-c08-final-review-rwklo9a3\delivery\frontend`，HTTP index与完整manifest匹配新dist。
- 后端loopback18088 PID **64696**，实际java -jar `C:\Users\ADMINI~1\AppData\Local\Temp\space-c08-final-review-rwklo9a3\audit-final\backend\server.jar`；静态交付根仍为 `C:\Users\ADMINI~1\AppData\Local\Temp\space-c08-final-review-rwklo9a3\delivery`，Orekit外置，运行数据根仍为原C08隔离小型demo Temp `C:\Users\ADMINI~1\AppData\Local\Temp\space-c08-b4fx7fyr`。
- 最终运行产物权威元数据为 `package-runtime-audit-final.json` 与 `最终运行交接.json`；numeric/初轮/前端首修包及交接均保留历史原件。只核对并替换自有18088/5188进程，外部服务按启动前实际拥有者保护：18080/PID38776、18086/PID31456前后不变；旧25384已不在，C07的18087/5187当前均未监听（非本任务停止）。前后端口及实际命令快照分别在产物元数据/外部服务快照。

新静态包已真实验证：服务写入成功后延迟编辑响应→背景刷新入口同步守卫→详情DOM保留→旧工作台引用刷新一次；删除实际成功后浏览器响应abort→详情重读真实新版本/删除态→引用刷新一次→同版本再次重读不重复；恢复目标后再真实向导提交，服务已COMMITTED但响应延迟时刷新入口不会卸载向导，放行后只刷新一次并可关闭。模态遮罩阻止背景指针，本专项明确用真实DOM button.click触发相同刷新处理入口，不冒称背景按钮在模态内可直接指针点击。三张截图及最终CLI原始结果在final-review-browser-static-complete证据。历史成功任务完整快照/resultJson原字节仍匹配。没有重跑四格式或容量全链。

标准库网关仅loopback验收代理，不声称生产Nginx实机。MySQL/达梦/身份及既有生产边界保持。

## 8. 交付白名单与限制

本项源码/合同/必要夹具白名单如下；原用户文件、两原版、storage/output生产运行结果、实际Temp POM/DB/JAR/大容量CSV/本地配置/密码均不在白名单。截图复制入verification/C08/screenshots，output原图保留。`证据白名单.json`列本项报告/命令/双流/小型驱动/截图摘要，不覆盖根代理核验文件。

| 文件 | SHA256 |
| --- | --- |
| `backend/src/main/java/com/runisys/orbit/spacevisibility/application/space/catalog/CatalogFileParser.java` | `685de5f4e1519493254cfb26f897c72a245fd374c31f3da8b35f75d794950c7c` |
| `backend/src/main/java/com/runisys/orbit/spacevisibility/application/space/catalog/CatalogRowNormalizer.java` | `7250386b84b4d376623280138f9b4b9b2e6f5cdfae9b483b7bae7be8868fb53c` |
| `backend/src/main/java/com/runisys/orbit/spacevisibility/application/space/catalog/parser/CsvCatalogReader.java` | `e6beba8b979e1f2832d1f1ebea394d2cbb7e57cf8d212964ff24f6880fa10565` |
| `backend/src/main/java/com/runisys/orbit/spacevisibility/application/space/catalog/parser/JsonCatalogReader.java` | `50f72937229da59c3e5981ff2bcee68b203115a7b3df0dcbe2a879ab715e1b7b` |
| `backend/src/main/java/com/runisys/orbit/spacevisibility/application/space/catalog/parser/XlsxCatalogReader.java` | `554b8a04cc5d3acf49c8e2d70596bba31f774ebbc6495ca1eaa961c8396dba78` |
| `backend/src/main/java/com/runisys/orbit/spacevisibility/infrastructure/space/catalog/CatalogWriteRepository.java` | `d39cb8c570974290e194e689c2d4efcc1cedb859d22b3abc969969d1fb8c4ef0` |
| `backend/src/test/java/com/runisys/orbit/spacevisibility/application/space/catalog/CatalogResourceBoundaryTest.java` | `56ca296464148fd7125256bbc901a9f99bd377ecf41832d5bbe87d4c543b43b4` |
| `backend/src/test/java/com/runisys/orbit/spacevisibility/application/space/catalog/CatalogPaginationOrderingTest.java` | `99922cc93fc1a1f26e1acc91c238a8bafb46ea91a59159b9dc1aa93f2e6a21f8` |
| `backend/src/main/java/com/runisys/orbit/spacevisibility/api/space/catalog/CatalogJson.java` | `fa003956091834bc1e54e2c9b0e9768bfc963216af2b71b3f2a42a15efbd766f` |
| `backend/src/test/java/com/runisys/orbit/spacevisibility/api/space/catalog/CatalogHttpTest.java` | `7bee57c3413f65360f95880816bd057391564560747a376a58fbdc379b5e92ad` |
| `backend/src/test/java/com/runisys/orbit/spacevisibility/api/space/catalog/CatalogNumericResourceTest.java` | `766af273bbe6e24acfa4ff718b2f6d2c4800163ee09255256292e7bbef390804` |
| `frontend/src/api/types.ts` | `3bae78027020d07322f770f849376edfa151ddc59263cf7dfac2ab2588838f58` |
| `frontend/src/components/TaskResultDetailDrawer.vue` | `20d7a2d7896c2f3bcaf122a4ebaf75e57943f267c20f8574fcdded08b4b885b6` |
| `frontend/src/components/TaskResultDetailDrawer.spec.ts` | `461732e5a99469e47383f07d9992f2544e9249767ceb41170dcf38b2608953c1` |
| `frontend/src/components/catalog/CatalogDiff.vue` | `ace68ee420cdb3ce65753764af400750f24b5fed4d6a9ea3af9fdc27cd9ba973` |
| `frontend/src/components/catalog/CatalogDiff.spec.ts` | `2e7ed2bd4def0ff8956c8ade87ed1d2e24770eb0e597a5e01a4a33f632d4f2ef` |
| `README.md` | `f928563f74f30d190f88103d816ea22d128ba5a0f2bc50326cf23f437cf41e44` |
| `docs/接口文档.md` | `a1b811cafd079b30c7a1fe2fa3d09d1cde04c97173e36640d51ba18622620b86` |
| `docs/空间目录HTTP使用说明.md` | `b3a40f1603b74265e116284c3c114042247db9a61cc78d60f49d6ffad31597b8` |
| `docs/空间目录使用与部署说明.md` | `86359ca5e2bdb98fc632e56fb6ed5a5335509bd10052e6af790495228f6bb68e` |
| `frontend/src/api/catalog.ts` | `92a95f680224d03844f32bcfc5f094a9801eb270cfc618904b873454501e0d95` |
| `frontend/src/components/catalog/CatalogBatchRows.vue` | `3539e940894242b0da3122e160132bf01b209684bdaec08774ad505a0ca097b0` |
| `frontend/src/components/catalog/CatalogBatchRows.spec.ts` | `0b5f95fa9fe63c8046bf246a7538417e029847a291b27309250f0dbac57aa3d5` |
| `test-data/reference/catalog/C08/c08-clear.json` | `de367897046abc860cc53a177bc5d9b4562a7876d50eef522c0d38af5082cb19` |
| `test-data/reference/catalog/C08/c08-satellite-three.tle` | `f8a4cb69c253170edf6836b8e829d49a4da30db996d35225be4275dac370f402` |
| `test-data/reference/catalog/C08/c08-satellite-two.tle` | `af3c04257b1a62d2d8b8f9c0df287e33c2ca6729bf4764824b075e1d2ea6a994` |
| `test-data/reference/catalog/C08/c08-satellite.csv` | `6e74310ff2efbe5994524c424d0e9675a94e77175ae4ed7eaa9a8532960ed47f` |
| `test-data/reference/catalog/C08/c08-station.xlsx` | `12efe0f029bfa5e68cd2cfcaf958af52368a2a77f16974c18a665b948f98b4d9` |
| `test-data/reference/catalog/C08/c08-target.json` | `c7c5b4608d0632135506840b5edc949867ff1ad61ae2e94baf527bb5958b3b45` |
| `test-data/reference/catalog/C08/来源与校验.md` | `0c3443d79a25d7ae4d0e0d90ec1f3580baece9f3e6993a74138c64fe31b9bba9` |
| `backend/src/main/java/com/runisys/orbit/spacevisibility/application/space/catalog/CatalogWriteService.java` | `bc7f234149bcfb9dfbb03599cf3115bc11f020f5cf54186e1d2fde2a629e147a` |
| `backend/src/test/java/com/runisys/orbit/spacevisibility/application/space/catalog/CatalogPayloadWriteTest.java` | `0ac51ca4485f330232f16c77698db62828a1d04f28eb19ad66515814f3e28f19` |
| `frontend/src/App.spec.ts` | `0f1ffd9894750a1b415c50ad2da717eb70ed1ce94b4141b038c576a283bb5a92` |
| `frontend/src/components/catalog/CatalogImportWizard.vue` | `a151706aff816d17ea9a64055881d0f5e94258453f8d344c6b580e06ef34fd0f` |
| `frontend/src/components/catalog/CatalogItemDetail.vue` | `095ec413ffe94c16d938fc8806b4b636655d132605690e8d663b819079f2be77` |
| `frontend/src/components/catalog/CatalogManagement.spec.ts` | `3737483359b978c6cf0ce4d5af55ab3e7cfc70904ebc50e73e1f0153e86fa24a` |
| `frontend/src/components/catalog/CatalogManagement.vue` | `ee440b0d11e7981aefe9fc26db60ef8e7298f6e740b3456f43a2286949de235b` |

MySQL/达梦实机、生产身份、多实例、生产规模运维备份恢复、独立STK传播精度未在C08新增验收；H2、标准库网关和本地demo结果不替代这些环境。宽表仅有限增长探针、未实测OOM；负指数OOM仅在独立128MiB子JVM实证并已修复，无生产压力或预览服务OOM。已知Windows符号链接权限场景仍skip。本报告交回根代理独立任务审查及最终全分支审查，审查后按明确缺陷继续本项收口。

## 9. 单项独审P2：夹具来源说明与冻结驱动修复

独立审查候选树29167b835867f1a10bf1e4e27b9eb9b529079c89仅指出本项交付来源表过时；未发现新增产品阻断。本轮只修来源说明及验收驱动，保留所有六个输入文件，不恢复BOM/CRLF、不重新上传、不重跑前后端全套、数值、构建、容量或恢复。原534/184与产物证据仍按未变模块字节消费，不能把本轮校验冒充产品测试。

- 历史三行TLE165→最终162字节，双行TLE142→140，目标JSON471→451：历史CRLF在最终交付转换为LF；CSV历史233字节含BOM/CRLF，最终228字节无BOM/LF。XLSX1519、clear.json100字节均不变。六项旧长度/SHA均通过内存中可逆CRLF/BOM构造复算，并与隔离demo已持久化上传fileSize/fileSha256逐项匹配；本次GET只是读取已有历史摘要，原响应新存provenance-fix-history-response.bin，没有伪造新上传或覆盖原始.bin/json。
- 来源说明把“历史真实上传”与“最终交付”分列，当前六个输入的长度/SHA/BOM/LF声明与原字节一致；本说明是目录第七个文件，其自身长度/SHA在外部核验JSON，避免自引用哈希。
- verification/C08/scripts/runtime-drivers/freeze.py在任何格式化前核对最终交付表；夹具目录整体排除重编码，来源说明也不再自动追加或重写。--check-fixtures-only实际通过；另在Temp复制件中只改声明SHA，实际预检拒绝。未运行该驱动的产品格式化分支。ignored runtime同名镜像同步，未扩展通用工具或修改产品行为。
- 实际命令证据为provenance-fix-inventory、provenance-fix-prepare、provenance-fix-freeze-check、provenance-fix-verification、provenance-fix-report、provenance-fix-final-check的-command.json与分离双流；provenance-fix-verification.json逐项记录七个目录文件、六输入前后不变、历史重建、模块/产物/索引/根代理证据绑定，provenance-fix-final-check.json记录原历史证据保真与最终增量范围。
- 原报告、来源说明、冻结映射、源码/证据白名单及驱动保留为provenance-fix-before-*原字节快照；原最终运行交接.json、最终验证摘要.json和历史命令不改。当前整体源指纹因来源文档更新变为`dea9afc2f4db371b2a3ee63306731481becb9d7bb9b30394f97509027dce0b5b`，但后端`40ad028e166bbf3c1c90ef60f0c5ed46b81ef3d26c98c1278e930abf0fbf82b4`、前端`b157305c52e08fcb7da1f3826cb524b18afdb97775617a871fcd632a5692083f`均不变，JAR SHA及完整静态manifest也匹配原交接。旧交接的整体指纹是修复前快照，不应冒称包含本轮文档修改。
- 逻辑修复文件精确为test-data/reference/catalog/C08/来源与校验.md、verification/C08/scripts/runtime-drivers/freeze.py及本报告；新增专用核验驱动verification/C08/scripts/provenance_check.py。派生更新仅当前源码白名单.json、最终冻结源码.json、运行驱动源码摘要.json、证据白名单.json及本轮新核验/命令/快照文件；完整列表见provenance-fix-changed-files.json。没有修改backend/、frontend/、六个输入、原JAR/静态文件、Git索引、HEAD、标签、服务或根代理证据核验.json。

本修复的实际核验入口为[provenance-fix-verification.json](provenance-fix-verification.json)，当前来源文档入口为[来源与校验](../../test-data/reference/catalog/C08/来源与校验.md)。这是说明/驱动修复，待根代理只作增量复审；不推进D阶段或提交。


## 10. 全分支最终审查四项修复

候选657ae0182ced342cafd0cec0df1db04b94814478的原分域审查仍保留原结论，本节记录串行修复及新证据，等待根代理复审；未提交、未git add/动索引/标签或推进D阶段。

1. F01：真实CatalogManagement/ElementPlus/详情/向导组件延迟编辑、删除、提交三例先RED（能力API被再次调用而本应保持1次），最小在initialize检查原非响应式itemSaving与新增非响应式importBusy；向导busy同步事件通知父级，保留C07关闭回调和UID策略。三个GREEN均断言原UID、changed一次、完成后关闭/重新刷新可用，未把保存锁改响应式或调整ElementPlus动态关闭属性。
2. F02：编辑/删除/恢复真实组件写入reject后重读三例先RED（没有changed）；reload比较上次已观察rowVersion精确字符串及deleted状态后再通知，先发布latest使相同版本重复读不无限通知；reload期间同样通知busy保持挂载。GREEN断言新版本/页面值、第一次通知、重复不通知及同版本删除状态变化通知；实际静态浏览器另外做真实服务删除成功后route.abort、重读恢复父级引用核对。
3. XLSX：合法单列表头+第65列普通值/公式/错误、单个稀疏XFD远列四例实际RED（均未抛FIELD_LIMIT）。最小在SAX c开始、值与公式/错误诊断分配前checkFields(col+1)及本行cells.size()+1，表头与数据同预算；专项10项GREEN，全套含全部四格式及安全合同。不是压垮进程测试，不声称实测OOM。
4. 原始载荷：旧rawPayloadChangeCanReverseTwice在H2规范化对象JSON时旧/新raw实际相等，补明确断言解释其覆盖局限。新内部服务探针用JSON字符串根值保存内部相同对象但空格不同，严格断言DB byte[]/payloadJson旧新不等且双层解码payload语义相等，再实际RED证明首回滚保留新raw。最小只把反向链payload的差异比较改为payloadJson，与恢复字段一致；载荷专项GREEN并断言双反转raw恢复、目录版本4、四次事件，最终全套包括原子审计/版本及并发。HTTP控制器始终从强类型载荷请求构建JSON，不接受任意raw字符串；本缺陷裁决依据内部公开service/历史双层JSON合同，不能外推任意raw HTTP入口。

RED/GREEN标签分别为final-review-f01-red/green、final-review-f02-red/green、final-review-xlsx-red/green、final-review-payload-red/green，各有源SHA、实际退出码及原始双流。环境cwd失败与两次T25超时不算四项产品RED；T25单例正常、整文件累积失败是测试生命周期对照证据，仅补标准自动卸载，未改产品或放宽断言/超时，后端字节保持539验证版本。本轮9文件SHA、37项白名单、395源冻结及4权威命令相关模块映射一致。来源说明和全部六输入均未改；P2原文分列/无BOM约束仍适用，第9节是此前文档修复时点的历史记录。精确增量清单与白名单绑定见final-review-fix-changed-files.json、final-review-fix-verification.json。


## 11. 原文本反向变更的审计字段摘要补齐

目录/规划复审共同指出changedFields仍按payload语义比较。本轮只修改CatalogWriteService和CatalogPayloadWriteTest，前端/HTTP/规划冻结/目录字段合同均未变；开工前冻结/37白名单/报告/摘要/交接及两份根代理核验原件已保存audit-fix-before-*。

audit-payload-red-assertions是实质RED：严格保留旧/新DB原文不等与语义树相等、双反转恢复/版本4/事件4，再用两个实际逆批次ID查询ZG_CATALOG_CHANGE_LOG.CHANGED_FIELDS_；两条DB摘要均为[]而应精确为["payload"]，SoftAssertions同时报告两项失败。首草稿audit-payload-red因局部变量绑错方法编译失败，保留原件，明确不算产品RED。

最小修复只在changedFields将payload比较键映射到payloadJson，输出标签仍payload，其他字段仍按原键。audit-payload-green载荷专项9项通过，两次逆批次数据库摘要恰为payload；审计原子失败/无变更/并发等原专项与最终完整539项全部重新运行。末轮539=537实际通过/2既有Windows符号链接权限skip、0失败/错误，104份XML均来自audit-final-java8-full真实UTC窗口；同源audit-final-isolated-package打包并用audit-final-package-start真实启动新JAR。

前端模块SHA与190项/构建完全一致，不重跑前端、浏览器、四格式或容量。已验证的静态manifest、前端根与网关PID54384保持，只有旧自有18088/PID59884经当前PID/端口/确切旧JAR命令核对后被替换；外部18080/18086及C07端口实际拥有者前后严格一致，未停止任何外部服务。新JAR/源SHA/健康/旧任务冻结快照及结果不变见package-runtime-audit-final.json；新后端包单独放在Temp的audit-final/backend，静态仍用原delivery/frontend，不覆盖旧包或锁定主target JAR，也未mvn clean。

新冻结仍395源/37白名单，只两后端文件SHA改变。4条权威命令按相关模块逐项匹配最终冻结；前轮所有命令/原始双流保留，根代理当前核验文件不由实现者刷新。验收驱动原51项加本轮5项保存源/校验清单audit-final-drivers.json（共56项），运行驱动摘要同步。精确增量与最终证据核验见audit-fix-changed-files.json、audit-final-verification.json。本项未git add/提交/标签或推进D，交根代理定点复审。
