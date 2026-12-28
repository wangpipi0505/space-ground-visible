# ALG05 审读响应（第 1 轮，2026-12-28）

- 处理人：ALG05 文档修订员（独立于 ALG01—ALG04 撰写链）。
- 输入：独立审读员 Readback 反馈——必改 3 项（MF1—MF3）、建议澄清 5 项（SC1—SC5）。
- 修订对象：`docs/可见窗口算法说明-20261228.md`（修订前 1015 行 → 修订后 1178 行）。全部改动仅在该文档；未改任何产品代码。
- 原则：每条意见先实读源码/数据核实，再决定采纳与否；审读意见本身有误处用证据订正并登记（见 SC2）。
- 未运行项（全程未执行，特此声明）：Maven 测试套件、8080 服务调用、Java 探针复跑（C.3 数值采信 ALG04 运行副本输出；探针源码现已在附录 C.6 全文登记，可复跑）、STK 复跑。

## 处理总表

| 意见 | 判定核实结论 | 处理 | 修订落点 |
| --- | --- | --- | --- |
| MF1 附录 D 缺失 | **属实**（修订前 grep "附录" 仅 A/B/C 与 :3 一次 D 引用） | 采纳，新增附录 D | 新文档 :1129「附录 D 旧文档 29 项改写对照」；附录 B 头部加指向 |
| MF2 J2000≈EME2000 "岁差量级"错位 | **属实**（源码实读 + 数量级复算证实） | 采纳，改写 | 2.2 坐标链条目末句；附录 A "J2000（弹道域）"行 |
| MF3 10.3 KEPLER_6 行数字错误 | **属实**（windows.csv 逐窗复算证实） | 采纳，改正 | 10.3 表 KEPLER_6 行 |
| SC1 ①②③ 三义未定义 | **属实**（修订前全文无定义；ALG02 报告 §1.3 :71-73 有定义） | 采纳 | 6.1 新增"记号约定（①②③，全文唯一定义处）"段；附录 A 增词条 |
| SC2 10.1 与 ALG02 报告数字分歧未点明 | **成立**（本文复算值全部证实；报告 §1.3 两处 Δend 数字与其 CSV 不符）+ **一处细节订正**（残差三元组与 summary.json 并非"对不上"，见下） | 采纳并订正 | 第 10 章开头；10.1 末注；10.2 残差口径注；C.1 标签 |
| SC3 5.3 交叉引用 6.2 应为 6.1 | **属实** | 采纳 | 5.3 :423 |
| SC4 GMST 公式未展开 | **属实**（已实读两处源码转写公式） | 采纳 | 2.1 GMST 公式本体；2.2 Legacy 链 GMST 秒公式 |
| SC5 探针源码不入库不可复现 | **属实**（运行副本仍在 `$TEMP/alg04-probe/`） | 采纳（按审读建议的"至少全文登记于附录 C"路径） | 新增附录 C.6；C.2 指引更新 |

---

## MF1 附录 D 缺失（结构性承诺未兑现）

**核实**（修订前状态）：

```
grep -n "附录" docs/可见窗口算法说明-20261228.md
→ 命中 :3（承诺"对照见附录 D"）、:17、:185、:206、:628、:722、:759（均为指向 C）、
   :854（## 附录 A）、:879（## 附录 B）、:960（## 附录 C）——无附录 D。
```

29 项构成证实：`docs/audit-20261228/ALG01-算法核对表.md:7` 合计行"合计 76 项：一致 47、文档过时 2、文档错误 3、文档缺失 24"→ 非"一致"= 2+3+24 = 29；逐项内容（文档原述/证据/撰写指令）实读同文件 :29-175。

**处理**：新增「附录 D 旧文档 29 项改写对照」——29 行对照表，列为：核对项｜判定｜旧文档原述（ALG01"文档原述"列摘录；缺失项登记 ALG01 的检索证据）｜本文改写（落点 · 要点）。附录 B 头部增加指向说明。修订后正文 :3 的"对照见附录 D"承诺兑现。

## MF2 2.2 弹道"J2000"与 EME2000 之差引用错位

**核实 1（源码实读）**：`backend/src/main/java/com/runisys/orbit/spacevisibility/domain/geometry/LegacyJ2000Frames.java`

- :96-101 `ecefToEci` = rotZ(+gast) → `nutateTrueToMean`（:121-127 逆章动）→ `precessDateToJ2000`（:109-111，ζ/θ/z 的 IAU1976 **逆**旋转）——链内已把岁差与章动本身抵消；
- :135-143 岁差系数 2306.2181″/Julian century 级；:129-166 `earthOrientation`（固定 TAI−UTC=37 s、4 主项章动、忽略 DUT1/EOP）。

结论：输出按定义是 J2000 平赤道系（≈EME2000）的**近似实现**；其与标准 EME2000 之差为模型近似误差，与 D05 实测一致（本文 2.2 末条：角差 0.02″～1.13″、位置差 3.68～40.12 m）。

**核实 2（数量级复算）**：

```
python -I -X utf8（IAU1976 岁差积累量 @2026-12-28，T=(2026.99−2000)/100）：
zeta+z = 1245.0″ = 0.346°；general precession in longitude = 1357.4″ = 0.377°；
0.36° = 1296″，为 D05 残差上限 1.13″ 的 1147 倍。
```

即 0.36° 只能是"J2000 平赤道系 vs 真赤道瞬时系"的帧差（TEME↔EME2000），不可能是自研近似实现与标准 EME2000 之差。0.36° 的正确归属即本文 8.1（:676）的"TEME 与 EME2000 表达相差约 0.36°【审核引用：旧文档 2.5 的 2026 年 14 时刻抽样 0.3635°～0.3764°】"——审读员指认正确。

**核实 3（同段自相矛盾）**：修订前 2.2 同一节 :122 已引 D05"角差 0.02″～1.13″"，与 :121"相差 0.36°（=1296″）"相差三个数量级——矛盾属实。

**处理**：2.2 坐标链条目末句改写（链内逆变换已抵消岁差章动→近似实现→模型近似误差 0.02″～1.13″→0.36° 归还 TEME↔EME2000，并标注"ALG05 审读订正"）；附录 A"J2000（弹道域）"行同步改写。

## MF3 10.3 KEPLER_6 行"4 窗，0.33～6.56 s"数字错误

**核实命令与输出**（本次实际运行）：

```
python -I -X utf8 读 docs/audit-20261228/ALG02_windows.csv（1055 行），取 group 以 B 开头的 5 行：
B-blue-D-SAT our#1 maxAbs=0.33  (dE=-0.33)
B-blue-D-SAT our#5 maxAbs=3.299 (dE=-3.299)
B-blue-D-SAT our#6 maxAbs=3.784 (dE=-3.784)
B-blue-D-SAT our#7 maxAbs=4.843 (dE=-4.843)
B-gnd-D-SAT  our#1 maxAbs=6.564 (dE=+4.015)
```

>2 s 的 4 窗 = B-blue #5/#6/#7 + B-gnd #1，范围 3.299～6.564 ≈ **3.30～6.56 s**；0.330 属不在该 4 窗内的第 5 窗（B-blue #1，Δend −0.330）。ALG02 报告 :134"KEPLER_6 传播差 4 窗（B-blue ×3、B-gnd ×1）"证实 4 窗口径即 >2 s 4 窗；报告 :342"仅 5 个 1:1 窗，边界差 0.33~6.56 s"证实 5 窗口径。修订前 10.3 把 5 窗范围安到 4 窗头上——审读属实。

**处理**：10.3 改为"（4 窗，3.30～6.56 s；B 组 5 个 1:1 窗合计范围 0.33～6.56 s，其中 0.330 s 的 B-blue #1 不属本家族，见 10.4）"；10.4 的 5 窗口径（0.33～6.56 s）保持不变。

## SC1 ①②③ 记号三义且未定义

**核实**：修订前 6.1（:506/:508）与 10.1（:766）直接使用"①②③"，全文（含附录 A）无定义；1.1/1.2 的判定步骤亦用①—④。ALG02 报告 §1.3 :71-73 给出定义：①=`VisibilityPlanningService.java:336`（空间规划）、②=`VisibilityWindowsService.java:278`（2.1 接口）、③=`DownlinkPlanner.java:245`（下传布尔 scan）；A/B 组走 ①② 状态签名语义、C 组走 ③ 布尔语义（与 windows.csv `endSemantic` 列两取值 firstInvisible 986 / lastVisible 69 一致）。

**处理**：采纳。6.1 首现处新增"记号约定（①②③，全文唯一定义处）"段（并显式声明与 1.1/1.2 步骤序号①—④无关、两套编号不复用）；附录 A 增词条"①②③（对照链编号）"。

## SC2 10.1 与 ALG02 报告正文的三处数字分歧未点明

**核实 1（本文数字逐项复算，全部证实正确）**——本次实际运行输出：

```
python -I -X utf8 读 ALG02_windows.csv（1055 行）：
Δstart ∈ (−1,0]：909/1055
①②（endSemantic=firstInvisible，n=986）：Δend ∈ [−1,0) = 856/986；Δend=0 共 11 个
③（endSemantic=lastVisible，n=69）：Δend ≥ +0.5 s = 30/69（Δend>0.5 亦为 30，无恰等 0.5 s 的窗）
两端均在括号内（stkStartInsideStartBracket=True 且 stkEndInsideEndBracket=True）：808 窗
括号中点残差（两端合并 1616 个 |resid| 值）：中位 0.219 / P95 0.472 / 最大 0.500
```

与本文 10.1/10.2 所载完全一致。

**核实 2（ALG02 报告正文分歧证实）**：`ALG02-精度审核报告.md:73` 原文"Δend ∈ [−1,0) 占 **860/1055**（A/B），C 组 Δend ≥ +0.5 s 占 27/69"。复算：860 = **全部** 1055 窗中 Δend∈[−1,0) 的计数（= 856 个①②窗 + 4 条 Δend 微负的 C 窗 −0.046/−0.019/−0.043/−0.032），报告错标"（A/B）"；①② 口径应为 856/986。"27/69"在 CSV 中按 ≥+0.5 s 复算为 30（> 与 ≥ 同值，无恰等窗），任何常用阈值下均不复现 27。

**核实 3（审读意见一处细节订正）**：审读称报告的"0.314/0.489/0.500""与其自身 CSV 及 ALG02_summary.json 的 quant_signature 均对不上"。实查 `ALG02_summary.json` `boundary_all_90.residual_vs_bracket_mid.both_inside_absmax` = `{n:808, median:0.3135, mean:0.3061, p95:0.4886, max:0.5}`——报告 §2.3 :132 的三元组与该字段**一致**：它是"每窗取两端残差较大者"的聚合（808 值），而本文 10.2 是"两端合并"聚合（1616 值，中位 0.219/P95 0.472/最大 0.500，本次复算证实）。即：Δend 两个数字的审读指认成立；残差三元组是**同源数据不同聚合口径**，并非"与 summary.json 对不上"。审读意见此处过度概括，据实订正登记。

**处理**：第 10 章开头改为"数字以 ALG02 独立重算为源……其中三处与 ALG02 报告正文数字不同，本文一律以逐窗复算为准并在 10.1/10.2 注明差异"；10.1 末注删"同结论"，改列报告 §1.3 两处 Δend 数字的 CSV 复核结论；10.2 残差句加聚合口径注（引 summary.json both_inside_absmax 数值）；C.1 加"两端合并 1616 值"标签。

## SC3 5.3 末交叉引用指向错误

**核实**：修订前 :423"（布尔 `scan` 把状态区间终点回退一个精选步长，6.2）"；终点回退实定义于 6.1（"**布尔 `scan()` 的窗口终点回退（下传语义）**"，TimeWindowScanner.java:64-90），6.2 讲 2.1 接口窗口输出、不涉及布尔 scan。属实。

**处理**：6.2 → 6.1。

## SC4 GMST/岁差章动公式未展开

**核实**：`TemeEarthFixedFrames.java:63-71` 实读——`greenwichMeanSiderealAngleRad`：JD=2440587.5+epochSecond/86400+nano/86400000000000（:64-65），GMST=280.46061837+360.98564736629·(JD−2451545)+0.000387933·T²−T³/38710000（度），T=(JD−2451545)/36525，对 360° 取模。`LegacyJ2000Frames.java:168-180` 实读——`gmstIauSeconds`：seconds=67310.54841+(876600·3600+8640184.812866)·T+0.093104·T²−6.2e-6·T³（秒），T=(jd−2451545)/36525，对 86400 s 取模后 ×π/43200 化弧度；形参名义 jdUt1、实传 jdUtc（:131）。ALG01 ②-04 给出的公式与代码一致。

**处理**：采纳。2.1 补 GMST 公式本体（LaTeX）与 JD 来源、UTC 即作 UT1 使用的说明；2.2 补 Legacy 链 GMST 秒公式与源码行号。

## SC5 重跑探针源码不入库、不可第三方复现

**核实**：`$TEMP/alg04-probe/src/Alg04DetProbe.java`（实际路径 `D:/00-Work/02-Application/01-CodeIDE/DeepSeek/temp/alg04-probe/src/Alg04DetProbe.java`）仍存在，98 行；SHA-256 `29f1bbb76a5b46dbbc1a96dd97cce33e1d988cc065efd83d5f3d1061abb4fcac`。ALG01 同类探针同样不入库，本文附录 C.2 已声明——审读指认的现状属实。

**处理**：采纳审读建议的第二路径（"至少全文登记于附录 C"）。附录新增 C.6 全文登记 Alg04DetProbe 源码（照录自运行副本；已做归一化哈希比对：文档代码块按 LF 归一后 SHA-256 与运行副本完全一致）；C.2 指引更新。第三方可按 C.2 的编译/类路径方式复跑 C.3 全部输出。未把探针源码作为独立文件入库（保持"运行数据与源码分离、探针不入库"的既有口径，登记于文档而非 verification/ 目录）。

---

# ALG05 审读响应（第 2 轮，2026-12-28）

- 处理人：ALG05 文档修订员（第 2 轮，独立于撰写链）。
- 输入：独立审读员第 2 轮 Readback 反馈——必改 1 项（MF-1）、建议澄清 5 项（SC1—SC5）；反馈同时附"本轮实查通过清单"（源码引用抽查 45+ 处、第 10 章数字独立复算、7.5 中间量自洽、哈希与基准、附录 B/D 与 ALG01/ALG03 一致性、跨章一致性等，全部通过，本节不重复转述）。
- 修订对象：`docs/可见窗口算法说明-20261228.md`（修订前 1178 行）；本文追加第 2 轮节。未改任何产品代码。
- 原则：每条意见先实读源码/实跑核实，再决定采纳与否。本轮全部采纳，其中对 MF-1 反馈中的两处细节按实证收窄/订正（见 MF-1 节"对反馈的订正"）。
- 本轮新增实跑（均为第 2 轮修订期间在本机实际执行）：JDK 8（Temurin 1.8.0_472-b08）`javac`/`java` 对 Alg04DetProbe 的编译与多组类路径运行、`mvn -o dependency:build-classpath` 离线生成依赖清单、GroundWindowProbe 全 STEP0—STEP6 完整重跑并与冻结基准逐行比对。仍未运行：Maven 测试套件、8080 服务调用、STK 复跑。

## 处理总表（第 2 轮）

| 意见 | 判定核实结论 | 处理 | 修订落点 |
| --- | --- | --- | --- |
| MF-1 C.2 类路径描述按字面不可复现 | **属实**（JDK 8 实跑复现同一失败；classpath.txt 确不入库） | 采纳，C.2/C.6 全部改写为实证配方 | 新文档 C.2 类路径段（重写）、C.3 后补第 2 轮复现注记、C.6 引言类路径句；另对齐 :210/:460/:730 的"当前类路径"指称 |
| SC1 EPOCH_SEC 与 EPOCH 并非同历元 | **属实**（python 复算：836 172 000 vs 839 000 000，差 2 828 000 s≈32.73 天） | 采纳 | C.6 代码块前新增"历元说明"注（不改代码块，保 SHA-256 有效） |
| SC2 "两条缓存共用上限 2²⁰"易误读 | **属实**（SolarGeometry.java:90,131-132,162-163 各自计数/清空） | 采纳 | 8.1 缓存句改写 |
| SC3 正则缺 (?i) | **属实**（OrekitDataInitializer.java:32 实为 `"(?i)^unx[mp]\\d{4}\\.405$"`） | 采纳 | 8.1 正则文本补 `(?i)` 并注明不区分大小写 |
| SC4 e² 未定义 | **属实**（全文无 e² 定义/数值；5.1 公式使用） | 采纳 | 5.1 公式下补 e²=1−(b/a)²=2f−f²≈0.00669438 |
| SC5 STEP6 普查未等完、证据未闭合 | **属实** | 采纳并以实测闭合 | GroundWindowProbe 完整重跑至 STEP6 结束，与冻结基准归一化后逐行一致（mismatch=0）；C.5 改写 |

## MF-1（第 2 轮）C.2 类路径描述按字面不可复现

**核实 1——复现审读所述失败**（本机 JDK 8，非审读机的 JDK 17）：

```
# 从文档 C.6 代码块提取（sed -n '1027,1124p' → tr -d '\r'），98 行，
# SHA-256 = 29f1bbb76a5b46dbbc1a96dd97cce33e1d988cc065efd83d5f3d1061abb4fcac（与文中登记值逐位一致）

# 按初版 C.2 字面编译（backend/target/classes + orekit-12.0 + hipparchus core/ode/geometry）：
javac -encoding UTF-8 -cp "<classes>;orekit-12.0.jar;hipparchus-{core,ode,geometry}-3.0.jar" Alg04DetProbe.java
→ COMPILE_OK

# 同类路径运行（工作目录 backend）：
→ == SPACE KEPLER_6 J2_RK4 (10 s step) ==
→ Exception in thread "main" java.lang.NoClassDefFoundError: org/slf4j/LoggerFactory
→   at com.runisys.orbit.spacevisibility.domain.space.orbit.OrekitDataInitializer.<clinit>(OrekitDataInitializer.java:27)
→   at com.runisys.orbit.spacevisibility.domain.space.orbit.KeplerOrbitStateProvider.<init>(KeplerOrbitStateProvider.java:83)
```

即：初版 C.2 的类路径按字面操作**编译可过、运行必失败**——审读指认成立（审读机 JDK 17 报错栈顶同为 `KeplerOrbitStateProvider.java:83`）。

**核实 2——补 slf4j 后完整复现 C.3**（追加项目自用 `slf4j-api-1.7.30.jar`，JDK 8 运行）：A/B/C/F `bitsEqual=true diffM=0.0`、E `bitsEqual=false diffM=4.219191232231285E-6` 与 C.3 逐字符一致；弹道 8 个网格 dt 全 true、4 线程 true、TWO_BODY/J2_SECULAR true；TIMING 本机 332 ms（初版 325 ms；机器时延差异）。slf4j 无绑定时打 NOP 警告，不影响输出。

**核实 3——hipparchus 模块最小化**（每组去一个模块重跑，错误即证必需性）：

```
core+ode（去 geometry）→ NoClassDefFoundError: org/hipparchus/geometry/Vector
core+geometry（去 ode）→ NoClassDefFoundError: org/hipparchus/ode/ODEIntegrator
仅 core                → NoClassDefFoundError: org/hipparchus/ode/ODEIntegrator
```

→ 对本探针组必需模块 = **core/ode/geometry 三模块**；filtering/fitting/optim/stat 不需要。

**核实 4——三个窗口探针需全量依赖**（仅最小集 + slf4j 运行 `GroundWindowProbe`）：

```
→ Exception in thread "main" java.lang.NoClassDefFoundError: io/minio/GetObjectResponse
→   at com.runisys.orbit.spacevisibility.domain.ballistic.visibility.GroundWindowProbe.main(GroundWindowProbe.java:61)
```

→ 服务栈探针需全量运行时依赖。可复现生成方式（JDK 8 离线实测成功）：

```
cd backend && mvn -o dependency:build-classpath -Dmdep.outputFile=target/classpath-build.txt
→ 111 个 jar；jar 名清单与 gitignored 的 verification/runtime/window-logic-20261217/classpath.txt
  完全一致（后者仅另含 target/test-classes、target/classes 两个类目录前缀）
```

**核实 5——classpath.txt 不在仓库内属实**：`git check-ignore -v` 命中 `.gitignore:15: verification/runtime/`，`git ls-files verification/runtime/` 为空。（订正一处表述：审读称 `find . -name classpath.txt` 无结果——实查仓库内有 49 个同名文件（均在 `verification/runtime/**`），只是全部被 gitignore 不入库；审读的结论"所指 classpath.txt 不在仓库内"仍然成立。）

**对反馈的订正**（据实登记，非拒绝意见）：

1. 审读建议"hipparchus 需 core/ode/geometry/filtering/fitting/optim/statistics/migration 全模块"——按核实 3 实证收窄：本探针组仅需 core/ode/geometry；且本项目依赖树中无 migration 模块（classpath.txt 与 `.m2/org/hipparchus/` 均无），stat 模块名为 hipparchus-stat（非 statistics）。文档按实证的 3 模块口径书写，并注明 orekit 完整传递依赖为 7 模块。
2. 审读所用 slf4j-api-1.7.36 为其本地版本；项目实际解析版本为 1.7.30（classpath.txt 第 88 项、新清单一致），文档按 1.7.30 书写（版本仅影响日志门面、不影响 C.3 数值）。

**处理**：

- C.2 类路径段全部改写为实证配方（编译 3 模块 / 运行 C.3 探针 +slf4j-api / 窗口探针全量依赖 + `mvn -o dependency:build-classpath` 重建指引），并写明初版描述失效原因与 gitignore 出处。
- C.3 代码块后新增"【ALG05 第 2 轮复核】"注记（JDK 8 复现结果与 TIMING 差异口径）。
- C.6 引言的类路径句同步更正；:991 的"第三方可按 C.2 的编译/类路径方式复跑"随 C.2 更正后成立。
- 第 1 轮响应节的 SC5 条目追加指针（说明该轮的类路径描述已被第 2 轮更正）。
- :210/:460/:730 三处"当前类路径"改为指向附录 C.2 的明确指称。

## SC1（第 2 轮）EPOCH_SEC 并非 EPOCH 的旧 J2000 秒

**核实**（本机实际运行）：

```
python -I -X utf8（2000-01-01T12:00Z → 2026-07-01T10:00Z）：
old-J2000-sec of 2026-07-01T10:00Z = 836172000.0
EPOCH_SEC - that = 2828000.0
diff days = 32.73148148148148
EPOCH_SEC date = 2026-08-03 03:33:20+00:00   （同一 86400 s 日历折算）
```

与审读所述（应为 836 172 000、相差 2 828 000 s ≈ 32.7 天）一致；源码两历元并存属实（C.6 源码 :12 `EPOCH`、:13 `EPOCH_SEC`，空间链 :21/:24 用 EPOCH、弹道链 :24/:25 用 EPOCH_SEC）。

**处理**：采纳。在 C.6 代码块**前**新增"历元说明"注——`EPOCH_SEC` 为任取确定性常量、两链独立计时、C.3 各实验链内比较故不影响确定性结论、第三方对照 7.5 复跑勿当同一历元。不动代码块本身，保持已登记 SHA-256（`29f1bbb7…`）与代码块的一致性有效。

## SC2（第 2 轮）"两条缓存共用上限 2²⁰ 条"易误读

**核实**：`SolarGeometry.java:90` `SUN_CACHE_MAX_ENTRIES = 1 << 20`；`:131-132` TEME 缓存 `if (TEME_SUN_BY_UTC_SECOND.size() >= SUN_CACHE_MAX_ENTRIES) TEME_SUN_BY_UTC_SECOND.clear();`；`:162-163` J2000 缓存同构——两 map 各自独立计数、各自清空，仅共用同一常量。审读指认属实。

**处理**：采纳。8.1 改为"两缓存**各自独立计数、各自上限 2²⁰ 条、各自达到后各自整体清空**，共用同一常量 `SUN_CACHE_MAX_ENTRIES` 而非共享总预算（`SolarGeometry.java:90,131-132,162-163`）"。

## SC3（第 2 轮）装载器正则缺 (?i)

**核实**：`OrekitDataInitializer.java:32` `private static final String DE405_FILE_NAME_PATTERN = "(?i)^unx[mp]\\d{4}\\.405$";`——带 `(?i)`（大小写不敏感）。文档 8.1 原文写 `^unx[mp]\d{4}\.405$` 漏 `(?i)`，属实。

**处理**：采纳。8.1 正则文本补 `(?i)` 并注明"不区分大小写"（原句本就引用 `OrekitDataInitializer.java:29-32`，行号引用无需改）。

## SC4（第 2 轮）e² 未定义

**核实**：全文检索 `e²|e^2|第一偏心率`：5.1 站址公式（原 :401/:404）使用 $e^2$，4.2（原 :284）仅给 $a$、$b=a(1-1/f)$，3.4 常数表仅给 $f$、$b$——全文无 $e^2$ 定义/数值。审读属实。

**核实**（数值）：`python -I -X utf8`：`f = 1/298.257223563; e2 = 2*f - f*f` → `0.0066943799901413165` ≈ 0.00669438。

**处理**：采纳。5.1 公式下补一句：$e$ 为 WGS84 第一偏心率，$e^2=1-(b/a)^2=2f-f^2\approx 0.00669438$（$f$、$a$、$b$ 来源指引 3.4 常数表与 4.2）。

## SC5（第 2 轮）STEP6 普查"本次未等完"证据未闭合

**核实与闭合**（本轮实际执行）：按 MF-1 核实 4 的完整类路径，在 JDK 8 把 `GroundWindowProbe` 全 STEP0—STEP6 两次独立重跑至进程正常结束（`exit=0`，实测 wall 分别 **2 214 s** 与 **3 538 s**——机器负载不同）。首次尝试曾以 3000 s 包装超时截断于 STEP6 中段，实测 STEP0—STEP4 约 18 min、STEP6 单段 ≥47 min（据此预计完整重跑约 40～60 min）。比对冻结基准 `verification/runtime/window-logic-20261217/ground-probe-d03.out`（gitignored，D03 收口复核记录；395 原始行）：剔除机器时延字段（STEP1/1b/2 的 `elapsedMs=` 与 logback 日志时间戳行 2 行）后逐行比对 **mismatch=0/393 行**（第 1 次标准命令重跑在中途即 386/386 全零差异，第 2 次全量 393/393）——STEP6 普查四数（standardVisibleSamples=141403、cone57.5=59835、cone65=99345、产品最优偏移复算 1328.9 s）与基准逐字一致。

**本轮新增发现（如实登记）**：同命令追加 `-Xmx2g` 的一次运行出现 2 行 STEP4 诊断打印差异——t=855.9（utc 08:57:35.900，缓存整秒键 535；`SolarGeometry.java:125-133` 取整秒为键、按完整时刻计算）的 `sun` 向量第 9 位小数与 `losSunCos` 第 9 位有效数字（2.4248858776132134e-01 → 2.4248859291591116e-01，1e-9 量级）；该运行的全部窗口与普查统计数值仍与基准一致。同二进制、同数据的三次标准命令运行中两次达全零差异（另一次被超时截断，截断前 386/386 全零），判定为 JVM 执行态（JIT 编译状态等）尾位抖动、仅涉探针诊断打印；与 9.1/9.2 的 PV 确定性结论不冲突（各运行的卫星/弹道状态向量各行全部逐位一致）。未深挖到唯一机理，如实登记现象与边界。

**处理**：采纳。C.5 第三条改写：不再写"未等完"，改为"第 2 轮已按 C.2 完整类路径两次独立重跑至 STEP6 结束（实测耗时、归一化比对口径、mismatch=0 与 -Xmx2g 尾差附注见本文档）"，证据链闭合。文档 C.2 的 GroundWindowProbe 条目与审读响应第 2 轮 SC5 条目同步。

---

## 第 2 轮修订文件清单

| 文件 | 变更 |
| --- | --- |
| `docs/可见窗口算法说明-20261228.md` | MF-1（C.2 类路径段重写、C.3 后注记、C.6 引言句、:210/:460/:730 指称对齐）＋SC1（C.6 历元说明）＋SC2/SC3（8.1）＋SC4（5.1 e²）＋SC5（C.2 条目与 C.5 改写）；1178 行 → 1206 行；文末"审读响应"改两轮结构并新增第 2 轮要点 |
| `docs/audit-20261228/ALG05-审读响应.md` | 本文件追加第 2 轮节 |

---

## 第 1 轮修订文件清单

| 文件 | 变更 |
| --- | --- |
| `docs/可见窗口算法说明-20261228.md` | MF1—MF3、SC1—SC5 全部修订；1015 行 → 1178 行；新增附录 C.6、附录 D、文末"审读响应"节 |
| `docs/audit-20261228/ALG05-审读响应.md` | 本文件（新增） |
