# 空间目录导入与管理 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: 使用 subagent-driven-development 串行实施，每次只分派当前 C 项；执行者和审查者使用独立上下文。用户追加要求新开分支，已从 Vue 3 基线 bb2238a 新建 codex/space-catalog-management；使用本目录，不再切换分支。

**Goal:** 将空间三类目录从只读数据库数据升级为支持四格式校验导入、单人确认、增删改恢复、版本保护和审计的浏览器管理能力。

**Architecture:** 保留现有四层分包与所有数值计算接口。用增量迁移和已有 Spring JDBC/MyBatis、Jackson、POI、Orekit 依赖建设目录子域；文件只在导入期使用，运行任务冻结数据库对象。目录类型状态行串行保护所有写入口，任务和导入执行均使用有界队列。

**Tech Stack:** Java 8、Spring Boot 2.7.18、Orekit 12.0、Flyway 7.15.0、MyBatis Plus 3.5.5、H2 1.4.200；当前分支 Vue 3/TypeScript/Element Plus/Vite 与 pnpm 锁文件。

## Global Constraints

- 保持 Java 8、Spring Boot 2.7.18、Orekit 12.0；实施分支为 codex/space-catalog-management，源分支 codex/ballistic-workbench-ui，保留 Vue 3 和本分支锁文件。
- 本阶段不替换数值模型。保留既有计算接口及文件格式；旧空间目录半长轴字段是 semiMajorAxis，单位为米。
- 所有产品代码在本目录；两个原版目录只读。运行数据与源码分离。
- 业务注释详细且使用中文；Git 格式为 类型(前端/后端/前后端): 中文说明 [T30]，正文注明当前 C 编号。
- 每项保存实际验证证据，更新台账后提交；只推进当前事项，测试失败先修复。D01—D06 继续暂缓。
- 不提交密码、本地配置、生产运行结果或冻结副本。不覆盖已有未跟踪文件，不移动历史标签，不自行推送。

设计全文见 `docs/空间目录导入与管理方案.md`，其元数据记录审核源分支；实际实施分支与执行状态以 `docs/空间目录实施台账.md` 为准。该方案已在本会话修订、独立复核并获用户实施授权，无需重新请求常规设计/实现/测试/提交许可。

## 顺序和文件职责

1. C01：`backend/src/main/java/db/migration/V11__catalog_import_and_audit.java` 建表、回填并建立约束；`backend/src/test/java/db/migration/CatalogMigrationTest.java` 从 V10 模拟升级及迁移失败边界。
2. C02：`domain/space/catalog` 定义目录类型、字段映射和规范化行；`application/space/catalog/CatalogFileParser.java` 解析四格式；相同子包单测三态、单位、TLE 和限额。使用已有依赖，CSV 需支持引号、跨行与 BOM，不能用简单 split。
3. C03：`infrastructure/space/catalog/CatalogRepository.java` 受控 SQL 和分页，`application/space/catalog/CatalogImportService.java` 管理持久化上传、解析校验与有界执行，`CatalogValidator.java` 对合并后的记录校验；上传和错误/模板文件放配置运行根。
4. C04：`application/space/catalog/CatalogWriteService.java` 在同一事务中加目录/行锁，提交、编辑、删除、恢复、回滚并审计；只允许白名单表列；系统反向批次包含 DELETE/RESTORE，版本持续递增。
5. C05：改 `ReferenceDataService`、载荷控制器事务入口、`PlanningFacadeService` 和任务存储模型，所有查询过滤 DELETED_；任务提交事务读取对象与各目录版本并可靠持久化后才排队，执行只使用冻结对象。
6. C06：`api/space/catalog` 控制器/异常处理/身份边界和 `docs/openapi/openapi.json`。功能开关默认 false；没有可信身份配置的生产请求失败关闭，demo 匿名仅由显式 demo 配置启用，不信任请求体 operatorId。
7. C07：`frontend/src/api/catalog.ts`、`components/catalog` 管理页面、向导、历史/审计，接入 App 保留挂载的 Tab；沿用 Element Plus、项目 token，覆盖窄屏操作，组件测试先行。
8. C08：补真实 HTTP/浏览器/容量/恢复与安全驱动、部署使用说明及全回归结果，独立全分支审查后收口。

后续事项启动时在 `verification/Cxx/执行说明.md` 写明该项的精确文件、接口和覆盖用例；不能在前项未提交前同时开发后项。

身份边界确认：用户已选择先完成 demo 验证、生产写入保持关闭。C06 本期实现 demo profile + 显式开关的可审计演示身份，生产目录管理写请求失败关闭；不新增猜测的网关签名协议或服务登录系统。

## Task C01：增量表、历史键和目录版本状态

**Files:**
- Create: `backend/src/main/java/db/migration/V11__catalog_import_and_audit.java`
- Test: `backend/src/test/java/db/migration/CatalogMigrationTest.java`
- Compatibility: 三目录实体的插入填充字段及统一 MetaObjectHandler；`DemoDataInitializer.java` 的直接 JDBC 插入和 `DemoDataInitializerTest.java` 的简表测试需补新键，原轨道/载荷数值保持。
- Evidence: `verification/C01/`
- Update: `docs/空间目录实施台账.md`、本计划 C01 清单、`docs/待办事项台账.md` 本轮关联入口。

**Consumes:** Flyway V1—V10 的三张目录表；Satellite/Target 使用 Long ID，Station 使用 VARCHAR ID。

**Produces:** 三表新增 CATALOG_KEY_/SOURCE_/SOURCE_BATCH_ID_/ROW_VERSION_/DELETED_/DELETED_AT_/DELETED_BY_/DELETE_REASON_；沿用 UPDATE_BY_。建立四张方案辅助表及三行初始目录版本，旧 Mapper 对尚未赋 catalogKey 的内部写入仍能工作，后续生产目录写入口必须写键。新增键索引唯一，存量回填后非空；需评估并在 C01 说明旧 demo 初始化/测试插入兼容做法，不能直接让其违反新 NOT NULL。

### 可运行验收用例

用 JUnit 5、Spring JDBC 与 Flyway 创建独立命名的 H2 内存库，先 target=10：

```java
Flyway.configure().dataSource(url, "sa", "").target("10").load().migrate();
JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(url, "sa", ""));
jdbc.update("INSERT INTO ZG_XZ_MANAGE (NAME_,MODEL_TYPE_,NORAD_CAT_ID_,SCID_) VALUES ('同名','KEPLER_6',25544,101)");
jdbc.update("INSERT INTO ZG_XZ_MANAGE (NAME_,MODEL_TYPE_,OBJECT_ID_,SCID_) VALUES ('同名','KEPLER_6','1998-067A',102)");
Flyway.configure().dataSource(url, "sa", "").load().migrate();
assertThat(jdbc.queryForList("SELECT CATALOG_KEY_ FROM ZG_XZ_MANAGE ORDER BY ID_", String.class))
    .containsExactly("SAT-25544", "SAT-OBJ-1998-067A");
assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ZG_CATALOG_STATE", Integer.class)).isEqualTo(3);
```

其余必要用例：

- 空库全迁移得到 11 个版本（8 SQL + V2/V6/V11 Java）；三表默认 ROW_VERSION_=0、DELETED_=0，来源 LEGACY。
- 目标 NORAD/OBJECT_ID/LEGACY 和站点 STA-ID 正确；OBJECT_ID 空白按缺失处理；原 ID/轨道/载荷/归属字节值保持。
- 同名不同 SCID 允许；重复 SCID 仍拒绝；重复 catalogKey 预检失败，包含表/键/ID 定位，不自动合并或删记录；无效字符/超长键明确拒绝。
- 第二次 Flyway migrate 无额外迁移且数据不变；四辅助表能保存上传行及无上传文件的 SYSTEM 反向批次。
- 按现有 DemoDataInitializer 和 MapperIntegrationTest 插入路径验证兼容，不能用放宽已有 SCID 约束或改旧迁移来通过。

### TDD 和提交步骤

- [x] 编写 CatalogMigrationTest；Java 8 运行定向测试，确认失败原因是 V11 能力缺失，原始双流存 verification/C01/red-*.txt。
- [x] 实现最小 V11：预检历史键冲突与合法性→增列/回填→唯一/非空约束与必要普通索引→四表/三状态行。只使用固定表列，H2/MySQL 方言从连接元数据决定。
- [x] 定向测试通过，检查 H2 自建库隔离；补跑旧 Mapper 和 demo 初始化定向回归，完整适用后端测试评估迁移影响。
- [x] 保存命令、实际退出码/测试统计和源文件哈希，说明 MySQL/达梦本轮未运行；独立任务审查规格与质量，修复后复审。
- [x] 更新台账与本清单，检查中文注释、git diff --check 与暂存白名单；按规范提交并新建 catalog/2026-10-27/C01 标签，不改历史标签。

### C01 兼容性决策

设计要求历史回填后 catalogKey 非空，但旧内部插入路径（演示初始化器、测试、现有 Mapper）未传新字段。C01 必须以最小方式给这些受控路径提供稳定键并测试，不把数据库约束改成长期可空；可在既有 DemoDataInitializer 和测试工厂上补键，或在三实体插入填充处理器中生成 LEGACY/SCID 外部键。选择不得新增对外 HTTP 字段或导致同一对象键随后补 NORAD 自动变化。最终取舍及触及文件写入 C01 证据与台账。

实际收口：C01选择三实体隐藏插入字段 + CatalogKeyInsertFill，以及demo固定ID直接SQL补键；SCID不等同NORAD，键仅NORAD/OBJECT_ID/既有ID/旧内部无ID的UUID回退。H2/MySQL新键列均显式字符精确比较。代码df6a60c，原始证据规则收口7e97e59，原标签保留；独立规格/质量通过。下一项只执行C02。

## Task C02：四格式纯解析与三态规范化

**Files / Interfaces / exact acceptance:** `verification/C02/执行说明.md`，该文件已给出精确目录、CatalogModels嵌套类型、CatalogFileParser.parse签名和可运行断言。

- [x] 编写四格式和三态/单位边界测试，运行RED并保存实际失败原因。
- [x] 实现有界输入、四格式读取和规范化，文件级错误与行级问题分开；不接数据库/HTTP。
- [x] 定向迭代至通过；最终完整Java8后端回归，保存命令双流、退出码、统计、源码SHA和环境限制。
- [x] 对最终候选字节进行独立规格/质量审查，修复后复测复审。
- [x] 更新台账与当前清单，按白名单提交并创建catalog/2026-10-27/C02，不移动已有标签。

C02收口：bb87770，catalog/2026-10-27/C02；3个初审Important各补RED/GREEN并复审通过。最终定向38/38，完整397项0失败0错误1既有Windows权限skip，8源SHA与暂存blob及本轮XML一致。进入C03。

## Task C03：持久化上传/异步校验/预览报告

**Files / Interfaces / exact acceptance:** `verification/C03/执行说明.md`。消费C02固定parse接口，在C01四表上通过V12补上传元数据，不回改V11。无HTTP、无业务目录写入。

- [x] 编写隔离H2/临时目录的真实上传、三态合并、状态机、幂等和导出测试，实际运行RED。
- [x] 实现参数化仓储、受控文件流、有界worker、持久化校验和恢复、报告与模板；默认关闭无文件/线程副作用。
- [x] 定向迭代及最终Java8完整回归；记录公共接口、实际命令/字节哈希/统计及环境边界。
- [x] 对最终候选进行独立规格/质量审查；具体问题按RED/GREEN修复并复审。
- [x] 更新台账、检查白名单/空白与原始证据blob，提交并新建catalog/2026-10-27/C03后才能进入C04。

C03收口：catalog/2026-10-27/C03；初审2个Important和1个Minor均补真实回归闭环、复审规格/质量通过。最终定向29项28通过1权限skip，完整426项424通过2权限skip，241个源SHA及12源Git blob/85份本轮XML核对一致。没有HTTP或三类目录写入，功能默认关闭。进入C04。

## Task C04：目录事务/审计/编辑删除恢复与双向回滚

**Files / Interfaces / exact acceptance:** `verification/C04/执行说明.md`；基线e76ed86。复用C02/C03规范化及最终校验，不开放HTTP或接管C05任务。

- [x] 真实H2先写提交/冲突/幂等/故障原子性/反向回滚和管理查询测试，运行RED。
- [x] 实现锁及三版本协议、全量快照/实际差异写入/审计、单条操作、重建清单及状态竞争保护。
- [x] 定向修复迭代，冻结源后最终Java8完整回归并记录SHA/实际结果与精确接入合同。
- [x] 对最终候选独立规格/质量审查，具体问题修复、复测和复审。
- [x] 更新台账/计划，白名单及原始证据字节检查后提交并新增C04标签，才进入C05。

C04收口：catalog/2026-10-27/C04，独审规格与质量Approved、0问题。最终46定向全过，完整472项470通过2权限skip，254源SHA/16源Git blob/90份本轮XML一致。根代理裁决记录MySQL外层RR未实机和后续入口先锁后读约束，生产写入继续关闭。进入C05。

## Task C05：旧载荷版本审计与任务完整输入冻结

**Files / Interfaces / exact acceptance:** `verification/C05/执行说明.md`；基线54e367b。接管既有入口而不改变请求字段/数值模型，新目录管理HTTP留C06。

- [x] 隔离H2/可控任务执行器的载荷并发、软删除查询、冻结与可靠保存测试，实际运行RED。
- [x] 同锁审计旧写入口；短事务捕获完整对象/类型版本并可靠存储后派发，有限队列与恢复/历史元数据。
- [x] 定向迭代及最终冻结Java8全套，保存源SHA/双流/XML与精确C06衔接合同。
- [x] 独立规格/质量审查，问题修复复测复审。
- [x] 更新台账/计划、核验白名单/原始证据字节，提交并新增C05标签后进入C06。

C05收口：catalog/2026-10-27/C05；独审2个Important真实RED/GREEN闭合，复审规格/质量通过。最终504项502通过2权限skip，新增32项全过；265源SHA/29源Git blob/97份本轮XML一致。原始.bin字节规则及根代理边界裁决一并记录，新目录HTTP及demo身份门控仍留C06。

## Task C06：HTTP管理接口与demo身份门控

**Files / Interfaces / exact acceptance:** `verification/C06/执行说明.md`；基线0e5de91。16项目录操作/能力发现、旧载荷写门控及静态合同，生产写入始终关闭。

- [x] 隔离H2/MVC先写管理流程、权限矩阵、错误与精度/下载/合同测试，实际RED。
- [x] 接通既有服务，默认关闭/唯一demo+显式写开关、可信Actor及角色检查，旧字段保持。
- [x] 更新OpenAPI与接口/配置说明，规范冻结后最终Java8全套和真实证据核验。
- [x] 独立规格/质量审查，具体问题修复复测复审。
- [x] 更新台账/计划、白名单与原始字节核验，提交新C06标签后进入C07。

C06收口：catalog/2026-10-27/C06；Important/Minor均闭合，独立复审通过。最终521项519通过2权限skip，276后端源+4合同SHA/18blob/101本轮XML一致。唯一demo+显式写开关、旧载荷独立授权及生产目录写入失败关闭，静态51操作合同同步。进入C07。

## Task C07：Vue 3 目录管理与四步导入

**Files / Interfaces / exact acceptance:** `verification/C07/执行说明.md`；基线5b55331。接入C06精确HTTP及能力门控，保留工作台/弹道草稿，生产写入关闭。

- [x] 定向真实RED/GREEN覆盖精确patch/权限/向导生命周期/刷新保留与回滚规则。
- [x] 完成目录管理、四步向导、编辑删除恢复、历史/审计及冲突与下载操作。
- [x] 最终前端全套/构建和隔离demo真实浏览器1440/1024/390，保存SHA及证据。
- [x] 独立规格/质量审查，具体问题修复复测复审。
- [x] 更新台账/计划、白名单及原始证据字节核验，提交新C07标签后进入C08。

C07收口：catalog/2026-10-27/C07；独审3项及根代理补充保存关闭问题均真实RED/GREEN闭合、独立复审通过。最终定向62项/全量33文件177项通过，101源SHA/19blob零差，真实三视口/只读关闭及两项修复专项保留；旧失败历史未改写。生产写入继续关闭，进入C08。

## Task C08：全链路、容量、安全恢复与部署使用验收

**Files / Interfaces / exact acceptance:** `verification/C08/执行说明.md`；基线70661ad。完成四格式真实浏览器/HTTP与实际规划历史、性能实测、错误恢复、独立同源打包与使用部署文档，生产写入关闭。

- [x] 四格式真实导入及三类型进入实际规划、完整快照和浏览器历史详情。
- [x] 20k解析/校验/提交与100k分页P95实际测量，容量与安全具体探针/恢复矩阵。
- [x] 必要缺陷先真实RED/GREEN、完善说明，最终Java8/前端全套/独立包与真实启动，保留源SHA和原始双流。
- [x] C08独立任务审查，具体问题修复/复测/复审。
- [x] 最强模型独立全分支审查，所有阻断问题闭合、必要验证和复审。
- [x] 更新台账/计划、字节/白名单/凭据/提交格式核验，本地提交并新增C08标签，报告最终demo与未测范围。

C08收口：catalog/2026-10-27/C08；三域完整净变更及修复复审通过，最强模型完整审查唯一I01修正后增量双裁决Approved，无遗留问题。最终Java8完整539项537通过/2权限skip、前端35文件190通过及构建；最后静态OpenAPI只改18处description，独立合同2项验证与实际语义复审单列，不冒称旧完整结果读过新文案。395冻结源/38源码/59驱动/766原始证据及实际Java8JAR/静态资源/进程核对，原始失败和容量源时点完整保留。保留本地新分支，生产写入关闭，MySQL/达梦/多实例/生产身份未实机，D01—D06继续暂缓。
