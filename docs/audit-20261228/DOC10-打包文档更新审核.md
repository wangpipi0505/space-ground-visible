# DOC10 打包文档更新审核（2026-12-29）

事项：交付包内项目文档未随本轮算法/接口变更（D02/D03/D04/M1/M1-J2FIX/STK06）复核，逐篇审核、修订陈旧表述、刷新包。
分支：`codex/vue2-js-node14`。审核基准：`docs/可见窗口算法说明-20261228.md`（现行算法口径）、`docs/audit-20261228/`（ALG/接口结构兼容性核对）、git log（53e2e80 后系列提交）、现行源码实读。
对象文档（仓库 `docs/` 与包 `docs/` 同名同源）：ORBIT_VISIBILITY_API.md、TARGET_TRAJECTORY_FIT_API.md、接口文档.md、接口使用说明.md、弹道增量代码集成说明.md、空间与弹道代码集成说明.md、前端载荷配置说明.md、载荷时间与文件口径.md。

修订原则执行情况：只改陈旧的实现/语义描述；接口请求/响应结构、字段、路径一律未动（六端点结构不变已由 `接口结构兼容性核对.md` 验证，本文档亦只做文本核对）；中文表述；未新增章节；每处修订最小化。模拟弹道 Lambert/RK4 为模拟专用路径（保留），未误改；拟合本体（区间内 Hermite 插值 + 原始点硬约束）未变，仅区间外外推引擎变更，已按此区分表述。

核对依据的源码位置（本轮实读）：
- `backend/src/main/java/com/runisys/orbit/spacevisibility/domain/ballistic/propagation/`：BallisticOrbitPropagation.java（D02/D03 bind 分发、rk4StepJ2 模拟专用保留）、TwoBodyKeplerStateProvider.java、J2NumericalKeplerStateProvider.java（Orekit NumericalPropagator + HolmesFeatherstone J2-only + DP853、1800 s 规范网格星历）、TwoBodyKeplerExtrapolation.java（D04）；
- `domain/ballistic/trajectory/TargetTrajectoryFitter.java`（区间内 Hermite 插值不变、区间外经 propagateTwoBodyExtrapolation→Orekit 解析开普勒；模拟路径 Lambert + RK4 不变、警告文本合同未变）；
- `domain/ballistic/visibility/OrbitCalculator.java`（模型中文显示名与别名解析未变、单/多目标并行结构未变）、BallisticLaunchSearch.java（STK06 缺陷3 请求局部化）、BallisticVisibilityGeometry.java（DE405/EME2000 太阳、WGS84 椭球弹道口径、滞回仅旧锥分支）；
- `application/space/OrbitStateProviderFactory.java`（M1 档位路由）、`domain/space/orbit/KeplerOrbitStateProvider.java`（M1-J2FIX C̄20=C20/√5）、`application/space/PlanningFacadeService.java`（STK06 validate-window 保护外扩扫描）；
- 待办事项台账 D01—D06 执行记录（D01—D05 结项、D06 收口，"D01—D06 仍暂缓"已失真）。

## 1. 逐篇审核表

判定取值：仍准确 / 需更新（已修订）/ 观察项（超出本轮变更范围或非错误性不完整，仅登记未修订）。"位置"行号为修订前仓库版行号。

### 1.1 ORBIT_VISIBILITY_API.md

| 位置 | 原述 | 现行行为（源码核对） | 判定 | 修订内容 |
| --- | --- | --- | --- | --- |
| L129 请求字段表 `orbitModel` | 枚举 `TWO_BODY/J2_SECULAR/J2_NUMERICAL`，缺省 `J2_NUMERICAL` | 枚举与缺省未变；实现由 D02/D03 切换（下文第六章描述） | 仍准确 | — |
| L426（六-4） | "`TWO_BODY` 使用二体 Kepler 传播。" | D02 后为 Orekit `KeplerianPropagator` 解析开普勒（EME2000 承载，μ=3.986004418e14 不变） | 需更新 | 改为"`TWO_BODY` 使用二体 Kepler 解析传播（D02 底座统一后由 Orekit KeplerianPropagator 承载，μ 不变）。" |
| L428（六-6） | "`J2_NUMERICAL` 使用 RK4 数值积分 J2 摄动加速度。" | D03 后为 Orekit `NumericalPropagator` + HolmesFeatherstone J2-only 归一化引力场 + DP853；自研 RK4 步进（rk4StepJ2）仅保留供模拟弹道专用 | 需更新 | 改为"`J2_NUMERICAL` 使用 Orekit 数值传播积分二体加 J2 摄动加速度（HolmesFeatherstone J2-only 归一化引力场、Dormand–Prince 8(5,3)；D03 底座统一后替换原自研 RK4 循环，RK4 步进保留供模拟弹道专用）。" |
| L438（七-1） | "多目标搜索按 目标×offset 拆分独立任务；单目标搜索按 offset 并行。" | BallisticLaunchSearch.runOffsetSearch/recommendedSearchThreadCount：单目标按 offset 建线程池（offsetCount>1 时）、多目标按 目标×offset 拆任务 | 仍准确 | — |
| L439（七-2） | "卫星位置缓存……一次搜索中复用。" | CachedSatellitePositionProvider 请求内复用（STK06 缺陷3 后请求局部化） | 仍准确 | — |
| L111 | "原中文分类请求样例保留于 `test-data/reference/examples/orbit_visibility_multi_payload_default.json`" | 实测该文件位于 `test-data/reference/ballistic/orbit_visibility_multi_payload_default.json`（`test-data/reference/examples/` 目录不存在） | 需更新 | 路径改为 `test-data/reference/ballistic/orbit_visibility_multi_payload_default.json` |
| 其余（a.json 分组结构、阶段注记、兼容字段、示例 JSON、警告文本） | — | 与现行行为一致；模拟/拟合警告文本按既有输出合同未变 | 仍准确 | — |

### 1.2 TARGET_TRAJECTORY_FIT_API.md

| 位置 | 原述 | 现行行为（源码核对） | 判定 | 修订内容 |
| --- | --- | --- | --- | --- |
| L363（五） | "系统模拟弹道使用端点约束 Lambert 初速求解和二体 RK4 传播" | 模拟路径未变（Lambert 端点求解 + rk4StepJ2 步进保留供模拟专用，D03 明确保留） | 仍准确 | — |
| L489（8.2 例） | 示例警告 "Package102 fitting used two-body RK4 dynamics…" | 该英文串为本分册沿用原交付的结构示意（`git log -S` 未见于本分支产品代码；正文 L21 已声明"警告……不是固定计算期望值"）；现行代码实际警告中文文本亦按既有合同保留"二体RK4动力学外推"字样，D04 仅替换区间外外推引擎、警告文本未变 | 仍准确（结构示意，非本轮变更引入） | — |
| 拟合本体描述（一、二、六：原始点硬约束、Hermite 插值、模型标识、输入限制） | — | D04 仅改区间外外推引擎，拟合本体与接口未变 | 仍准确 | — |

本篇结论：全篇仍准确，零修订。

### 1.3 接口文档.md

| 位置 | 原述 | 现行行为（源码核对） | 判定 | 修订内容 |
| --- | --- | --- | --- | --- |
| L33（独立搜索 `orbit.modelType=KEPLER_6`） | "六根数使用现有空间 J2 RK4 外推。" | 独立搜索（SpaceWindowInputResolver→fromSatellite 单参重载）与目录规划、单时刻验证恒走缺省 J2_RK4；propagationMode 路由仅目标可见窗口接口（visibility-windows）适用 | 仍准确 | — |
| L97（时间、坐标与 CSV 文件合同） | "空间六根数在原 EME2000 中心引力+J2 RK4 后转 TEME。" | M1 后 KEPLER_6 源有三档：缺省 J2_RK4；目标可见窗口接口可按 propagationMode 选 TWO_BODY（Orekit 解析开普勒）/HIGH_FIDELITY（Orekit 数值传播）；输出均转 TEME | 需更新 | 改为"空间六根数在 EME2000 外推后转 TEME（缺省原中心引力+J2 RK4 档；目标可见窗口接口的 KEPLER_6 源可按 propagationMode 选 TWO_BODY/HIGH_FIDELITY 档）。" |
| L2285（模拟响应示例警告） | "系统模拟使用端点约束Lambert射击法和二体RK4传播。" | 现行代码同文本警告仍输出（TargetTrajectoryFitter L1974），模拟路径未变 | 仍准确 | — |
| L2892（`orbitModel` 字段） | 别名解析规则与"原中文显示名为二体Kepler/J2长期摄动/J2数值积分RK4" | OrbitCalculator.OrbitModel 显示名与 fromDisplayName 别名解析逐字未变（显示名为历史遗留输出口径，未随 D02/D03 改名） | 仍准确 | — |
| L2586/3367（preGuardSec/postGuardSec 字段行） | 前后保护缺省 300/0、负值语义 | 未变（STK06 仅改 validate-window 扫描时段外扩语义，字段与响应结构未动） | 仍准确 | — |
| L2681（`satisfied` 字段） | "完整请求时段是否由下传覆盖" | STK06 后语义：存在一条覆盖窗口闭区间包含请求起止；本行为结构/含义级描述，未失真 | 仍准确 | — |
| L3627（来源与普通 Java 工具入口） | "……它们不是新增HTTP路由，D01—D06仍暂缓。" | 台账执行记录：D01—D05 已全部结项、D06 收口复核完成；D02/D03/D04 已切换 Orekit 承载、D05 对照后双保留 | 需更新 | 改为"……它们不是新增HTTP路由；D01—D06 外推底座统一已按方案执行结项（弹道二体/J2 数值/拟合区间外外推已切换为 Orekit 承载，D05 对照后双保留，D06 收口复核）。" |

### 1.4 接口使用说明.md

| 位置 | 原述 | 现行行为 | 判定 | 修订内容 |
| --- | --- | --- | --- | --- |
| L25 | `POST /downlink/validate-window` → `WindowValidationResponse{satisfied,plan}` | STK06 仅改内部扫描外扩语义，路由/请求/响应结构未变 | 仍准确 | — |
| L49/L76 | 弹道窗口路由、`VisibilityRequest` 缺省 `orbitModel=J2_NUMERICAL` 等 | 枚举与缺省未变（实现切换不改变请求字段） | 仍准确 | — |
| L111 | 示例脚本对结果 CSV 逐字节黄金比较 | 拟合基准已随 D04 重录（test-data/baseline/ballistic/fit/），"脚本对黄金基准比较"的描述仍成立 | 仍准确 | — |
| L55 | "新增辅助接口共 5 条" | 现另有阶段注记 validate/export 两条（2026-12-01 T30 新增，另有专章记录） | 观察项 | 未修订（非本轮变更，且所列 5 条内容均仍准确） |

本篇结论：零修订。

### 1.5 弹道增量代码集成说明.md

| 位置 | 原述 | 现行行为（源码核对） | 判定 | 修订内容 |
| --- | --- | --- | --- | --- |
| L5 | "当前工程按原约定保留弹道数值实现，公共数学、时间、载荷判据、区间处理和外推查询入口已经抽取。" | D02/D03/D04 后弹道二体/J2 数值档由 Orekit 承载；J2 长期档与模拟专用 RK4 保持自研 | 需更新 | 改为"当前工程保留弹道域专有实现，公共数学、时间、载荷判据、区间处理和外推查询入口已经抽取；D02—D04 外推底座统一后，弹道二体与 J2 数值档由 Orekit 解析开普勒/数值传播承载，J2 长期档与模拟专用 RK4 保持自研实现。" |
| L28（目录表 domain/ballistic 行） | "10｜visibility窗口七类、trajectory拟合器及propagation两类实现" | 实测 15 个文件：visibility 窗口九类（T30 拆分与阶段约束补入）、trajectory 拟合器一类、propagation 五类（D02/D03/D04 新增 Orekit 二体解析、J2 数值与拟合区间外外推三实现） | 需更新 | 改为"15｜visibility窗口九类、trajectory拟合器及propagation五类实现（含D02—D04新增的Orekit二体解析、J2数值与拟合区间外外推实现）" |
| L29（api/ballistic 行） | "12｜窗口、拟合、模拟、重定时、文件和载荷HTTP入口……" | 实测 13 个文件（2026-12-01 新增 TargetPhaseNotesController 阶段注记入口） | 需更新 | 改为"13｜窗口、拟合、模拟、重定时、文件、载荷与阶段注记HTTP入口，请求/错误DTO、异常转换及窗口分组响应适配器" |
| L30（application/ballistic 行） | "8｜目标文件读取、窗口输入视图、计算与文件操作编排，以及contract文件用例契约" | 实测 9 个文件（新增 TargetPhaseNotesService） | 需更新 | 改为"9｜目标文件读取、窗口输入视图、计算与文件操作编排、阶段注记服务，以及contract文件用例契约" |
| L33 | "以上34个文件共同组成当前弹道功能。" | 实测 15+13+9+4=41 | 需更新 | 改为"以上41个文件共同组成当前弹道功能。" |
| L47 | "本版实际新增45个Java文件，沿用4个已有公共类型" | 41 弹道文件 + 11 个新增公共文件（geometry 2、orbit 4、payload 2、time 1、window 2，经 import 实测核对）= 52 | 需更新 | 改为"本版实际新增52个Java文件，沿用4个已有公共类型" |
| L154（六-1） | "对照迁入34个弹道文件及11个新增公共工具" | 同上 41 | 需更新 | 改为"对照迁入41个弹道文件及11个新增公共工具" |
| L163（七） | "外推工具、数值模型和原Java序列化保持。" | D02/D03/D04 已切换弹道二体、J2 数值与拟合区间外外推的承载实现；外推查询入口与原 Java 序列化未变 | 需更新 | 改为"外推查询入口与原Java序列化保持；D02—D04 外推底座统一后，弹道二体、J2数值与拟合区间外外推已由Orekit承载（J2长期档与模拟专用RK4仍为原自研实现）。" |
| 2.1 公共依赖清单（15 个公共文件、4 个已有类型） | — | domain/ballistic 实际 import 集合实测一致 | 仍准确 | — |
| L53/L165 | "A18 历史隔离接入验证采用 44 个新增文件……" | 历史事实陈述（A18 当时口径），不受本轮影响 | 仍准确 | — |

### 1.6 空间与弹道代码集成说明.md

| 位置 | 原述 | 现行行为（源码核对） | 判定 | 修订内容 |
| --- | --- | --- | --- | --- |
| L17（domain/space 行） | "29个空间模型与算法类" | 实测 34 个（M1 新增高保真/二体档位 3 类，另有 2026-12-25 T36 单时刻验证等前轮增量） | 需更新 | 改为"34个空间模型与算法类（含M1新增二体/高保真传播档位）" |
| L57（四、迁移映射表） | "domain.orbit中的空间5个传播/上下文实现" | domain/space/orbit 实测 8 个类（M1 新增 TwoBodyOrbitStateProvider、HighFidelityOrbitStateProvider、HighFidelityEphemerisMetadata） | 需更新 | 改为"domain.orbit中的空间8个传播/上下文实现（M1新增二体/高保真档位）" |
| L23 | "两侧专有传播、太阳和采样计算分别保留原口径；包整理不改变数值模型或强制改用同一传播实现。" | 架构层面仍成立：空间/弹道各自维护传播实现，D02—D04 为弹道域内部底座切换、未并入空间实现 | 仍准确 | — |
| L65 | "空间OrekitDataInitializer与传播器一起维护……" | 未变 | 仍准确 | — |

### 1.7 前端载荷配置说明.md

| 位置 | 原述 | 现行行为（源码核对） | 判定 | 修订内容 |
| --- | --- | --- | --- | --- |
| L11 | "三模型 TWO_BODY/J2_SECULAR/J2_NUMERICAL 保留原行为。" | 前端三模型枚举/入口未变；后端 D02/D03 已切换二体与 J2 数值档承载实现 | 需更新 | 改为"三模型 TWO_BODY/J2_SECULAR/J2_NUMERICAL 保留原枚举与入口，D02—D03 底座统一后弹道二体档由 Orekit 解析开普勒、J2 数值档由 Orekit 数值传播承载，J2 长期档仍为自研公式。" |
| 其余（载荷编辑器、文件上传/预览/下载、响应分组、VITE 变量、校验规则） | — | 本轮变更未触及 | 仍准确 | — |

### 1.8 载荷时间与文件口径.md

| 位置 | 原述 | 现行行为（源码核对） | 判定 | 修订内容 |
| --- | --- | --- | --- | --- |
| L20 末句 | "跟踪率为相邻真实精选视线夹角/间隔；首点或非正间隔保留原放行/零率约定。" | T33（2026-12-25）起视线角速度为矢量法 ω=|r×v|/|r|²（每采样时刻独立判定、ω<L 严格），相邻差分退役为测试对照（PayloadConstraintMath.lineOfSightAngularRateDegPerSec）；速度缺失/非有限判不可见。前轮改动未同步，本轮审核发现后按现行口径修订 | 需更新 | 改为"跟踪率为矢量法视线角速度 ω=|r×v|/|r|²（°/s），每个采样时刻独立判定且要求 ω<L 严格；目标或观测星惯性速度缺失或含非有限分量时该采样点判不可见。" |
| L22 | "太阳/遮挡上下文分别保留：空间DE405经TEME、WGS84圆柱本影（当前无半影），观测星本影豁免太阳回避；弹道解析近似太阳与旧坐标/遮挡且始终按其太阳规避条件执行。" | 空间载荷判定域为球面三态地影（γ=16′，含半影；圆柱影仅下传域，SolarGeometry javadoc 与 算法说明 8.2/8.3）；弹道标准链太阳方向为 DE405 经 J2000 秒→UTC Instant 单向转换（解析近似式已退役、生产禁用，BallisticVisibilityGeometry），坐标链仍为自研岁差/章动/恒星时链，遮挡为 WGS84 椭球弹道口径，观测星本影豁免太阳回避（空间链与弹道标准链同一写法）。前轮（T31/T32/T35）改动未同步，本轮审核发现后按现行口径修订 | 需更新 | 改为"太阳/遮挡上下文分别保留：空间DE405经TEME、球面三态地影（含半影），观测星本影豁免太阳回避；弹道DE405经EME2000单向转换与旧坐标链、WGS84椭球弹道遮挡口径，观测星本影豁免同样适用。" |
| L34 | "空间TLE原SGP4/SDP4输出TEME；空间六根数在EME2000中心引力+J2 RK4传播后转TEME。" | M1 后六根数三档（缺省 J2_RK4；目标可见窗口接口可按 propagationMode 选 TWO_BODY/HIGH_FIDELITY），均转 TEME | 需更新 | 改为"空间TLE原SGP4/SDP4输出TEME；空间六根数在EME2000外推后转TEME（缺省J2 RK4档，另有TWO_BODY/HIGH_FIDELITY档按目标可见窗口接口的propagationMode路由）。" |
| L34 后半 | "弹道ECI标作原J2000，ECEF按原岁差/章动/恒星时近似链" | 弹道坐标链未变 | 仍准确 | — |
| L52 | "稳定弧段原门槛至少2点且≥1e-3秒、退出滞回1e-6度……" | 稳定弧段门槛属实；退出滞回 1e-6° 仅旧圆锥/环形分支适用（BallisticVisibilityGeometry，标准载荷不用滞回）。原句未区分分支 | 观察项 | 未修订（非本轮变更；句子主体仍准确，区分口径已由 算法说明 7.3 承载） |
| 其余（十字段表、时间基、CSV 21 列、输出回填顺序、精度验证历史陈述） | — | 未变或为历史事实陈述 | 仍准确 | — |

## 2. 修订统计

| 文档 | 需更新处 | 仍准确（重点核对） | 观察项 |
| --- | --- | --- | --- |
| ORBIT_VISIBILITY_API.md | 3 | 并行结构、位置缓存、响应结构、兼容字段、警告文本等 | 0 |
| TARGET_TRAJECTORY_FIT_API.md | 0 | 全篇（模拟 Lambert/RK4 路径不变、拟合本体不变、示例警告为沿用原交付的结构示意） | 0 |
| 接口文档.md | 2 | 独立搜索恒 J2_RK4、orbitModel 别名/显示名、保护字段、satisfied 行、模拟警告示例 | 0 |
| 接口使用说明.md | 0 | 全篇 | 1（辅助接口条数） |
| 弹道增量代码集成说明.md | 8 | 公共依赖清单、A18 历史陈述 | 0 |
| 空间与弹道代码集成说明.md | 2 | 两侧口径分离、OrekitDataInitializer、迁移映射其余行 | 0 |
| 前端载荷配置说明.md | 1 | 其余全篇 | 0 |
| 载荷时间与文件口径.md | 3 | 十字段表、时间基、CSV 口径、历史陈述 | 1（滞回分支归属） |
| 合计 | 19 | — | 2 |

## 3. 包刷新与校验证据

本节全部为 2026-12-29 实测执行结果。执行脚本（入库备查）：`docs/audit-20261228/DOC10-repack.py`（重打包+全量自检）、`docs/audit-20261228/DOC10-verify-oldpkg.py`（老包零污染校验，老包全程只读）。

### 3.1 文档同步（同名覆盖，逐篇 sha256 仓库 == 包）

六篇修订文档覆盖至 `output/deliverables/20261229-013849/space-ground-visible-vue2-source-dist/docs/`；8 篇对象文档逐一比对，仓库与包 sha256 全部一致（含两篇零修订文档）：

| 文档 | sha256（仓库=包） | 修订 |
| --- | --- | --- |
| ORBIT_VISIBILITY_API.md | f494a978cc44c60903304479f6a2a69e5b59c85e9ac21af28d60dbd5693d9382 | 3 处 |
| TARGET_TRAJECTORY_FIT_API.md | be87297887d85b665ed4f76cb56cb0acb02a668fac35b9c94a6c8533e6187ab6 | 0 处 |
| 接口文档.md | 394f6d54ec3084e2615dbc506cf2cda9eb54697ef00a69885ab3c16e0cdcab18 | 2 处 |
| 接口使用说明.md | 652fcd05d6046ff37074c1eb367c3f3be7285486218995f47d34b18c0f4017d5 | 0 处 |
| 弹道增量代码集成说明.md | 4c7fa19078b280b0150d3f0054c87418ea75c40b60ad21f0d413a1d33828a1ed | 8 处 |
| 空间与弹道代码集成说明.md | 8f8fa9b903fa73337cdb78577670bb76a29e0ce658b1b264e65ff6cab37a842d | 2 处 |
| 前端载荷配置说明.md | 086df6a9727fd3b95641efda40dbc2f52746500d1bedc258d08ea9c5c2635d9b | 1 处 |
| 载荷时间与文件口径.md | c49ce662e6ea97d476f50b3c0050278963ec952c4d980dd9adb4ab4a9c5aca97 | 3 处 |

### 3.2 重打包（python zipfile，dist.zip 不动）

`DOC10-repack.py` 四步全 PASS：
1. 集合预检：磁盘内容文件夹 10414 文件 == 旧 zip 10414 条目（逐集合相等）；
2. 整包重建：条目名与顺序沿用旧 zip，数据一律取自磁盘，重建后 testzip 通过；
3. SHA256SUMS.txt 重建：行序沿用旧文件、10416 行逐行重算（顶层 dist.zip 行值未变=dist.zip 未动断言通过；末行 space-ground-visible.zip 为新哈希）；覆盖完整性断言通过（=顶层 2 件+内容文件夹 10414 文件）；
4. 全量自检：10416 行逐行复算全 OK；zip 10414 条目解压字节与磁盘逐字节一致；内嵌 dist.zip 与顶层 dist.zip 哈希一致。

新产物哈希：

| 产物 | 大小（B） | sha256 |
| --- | --- | --- |
| space-ground-visible.zip | 142,486,848 | eb82b4f623cf97d946e9c792bd17e80d87dbf40f978b5e1826270d5e49eb0512 |
| SHA256SUMS.txt | 1,758,980 | 9b95f3aee129d230a3e40315ab27cfd6b02a673a74f62ab4f33207fe8104b8e0 |
| dist.zip（顶层=内嵌，未动） | 1,028,619 | c76494745272d01293c1beb06d01d4ebe529c0d3371e848a90be6dbec4211c01 |

zip 内 docs/ 八篇条目解压哈希与仓库版逐一相等（在 3.1 哈希基础上经 zip 条目直读复核）。

### 3.3 sha256sum -c 全量自检

在 `output/deliverables/20261229-013849/` 目录执行 `sha256sum -c SHA256SUMS.txt`：10416 行全部 `OK`（0 FAILED、0 缺失、0 警告）。

### 3.4 老包零污染

`DOC10-verify-oldpkg.py` 将老包 `output/deliverables/20261202-141047/`（全程只读）与基线 `docs/算法说明图示-20261228/review/doc04-oldpkg-hash-before.json` 逐位比对：

- 顶层三件：SHA256SUMS.txt `16991b12…`(183 B)、dist.zip `17000c75…`(1,021,471 B)、space-ground-visible.zip `0376a6af…`(132,210,698 B) 全部与基线一致；
- content_folder：磁盘实测 10,249 文件与基线记录 10,249 条逐位一致（缺=0、多=0、哈希差异=0）。

结论：本轮未对老包产生任何写入，零污染成立（重打包前后各执行一次，结果相同）。

## 5. 提交记录

git 提交（本事项直接提交）：`docs(前后端): 打包文档随本轮算法与接口变更逐篇更新 [DOC10]`，标签 `task/DOC10`；提交内容为 6 篇修订文档 + 本审核表 + 2 个校验脚本（提交哈希见 git log）。output/ 产物不入 git（与既有口径一致）。

## 4. 结论

- 8 篇对象文档逐篇完成与现行代码行为的比对：TARGET_TRAJECTORY_FIT_API.md 与 接口使用说明.md 全篇仍准确（零修订）；其余 6 篇共修订 19 处，全部为陈旧的实现/语义描述或失真的计数/状态表述，未触碰任何接口请求/响应结构、字段与路径。
- 观察项 2 处（接口使用说明.md 辅助接口条数、载荷时间与文件口径.md 滞回分支归属）属前轮改动遗留且非错误性表述，仅登记不修订，避免超出本轮范围。
