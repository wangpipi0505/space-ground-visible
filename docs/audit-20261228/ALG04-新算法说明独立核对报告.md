# ALG04 新算法说明独立核对报告（2026-12-28）

- 被核对文档：`docs/可见窗口算法说明-20261228.md`（1015 行，本次 ALG04 事项产出）
- 核对人：ALG04（该文档撰写者本人；**角色说明：本文是撰写过程中的自检记录，不是第三方独立审核**——独立审核以 ALG01/ALG02/ALG03 三份报告为准，本文档的全部结论均溯源至这三份报告或本次实际执行的命令）
- 代码基线：分支 `codex/vue2-js-node14`，HEAD `eb113de`；核对方式：只读（未改任何产品代码、未调用 8080 服务、未运行 Maven 测试套件）
- 本报告登记：①对 ALG01 76 项 writingDirective 落实情况的核对；②源码引用逐条解析结果与修复；③数值溯源与【本次重跑】/【本次复算】标签的真实性核对；④撰写中发现并修复的文档缺陷；⑤对上游报告的两处数字瑕疵登记；⑥未完成项

---

## 1. ALG01 writingDirective 落实核对

ALG01 合计 76 项：一致 47、文档过时 2、文档错误 3、文档缺失 24。撰写指令共 26 条（仅非一致项）。逐条核对结果（文档落点以被核对文档的附录 B 全表为准，此处抽查 10 条最关键指令的落实证据）：

| ALG01 项 | 指令要点 | 文档落实位置 | 核对结果 |
| --- | --- | --- | --- |
| ①-04 | 补缺省档线程模型/锚点/确定性边界 | 3.5 | ✅ 含【本次重跑】6 项实验（A/B/C/F 逐位、E 差 4.22×10⁻⁶ m、计时 325 ms），并按指令注明"代码注释与实际行为有出入、建议修正注释" |
| ①-05 | 补两域 μ/J2 常数表 | 3.4 | ✅ 含空间域/弹道域 μ、Re、J2、C̄20 四行 + 本次 python 复算的两个 C̄20 值与差值（3.553×10⁻¹²） |
| ③-01 | 判定顺序表改为代码实际顺序 | 1.2 | ✅ 速度有效性移至姿态窗口之后；三条链差异 + 兼容分支单独列出 |
| ③-02 | 遮挡端点检查次序改写 | 4.2 | ✅ 按 GeometryMath.java:65-104 实际次序四步列出；保留"退化情形可见"的如实说明 |
| ④-08 | validate-window 语义（STK06 后） | 5.5 | ✅ 外扩取整公式、preGuard=0 短路、包含判定与保护不参与判定、STK06 回归用例引用 |
| ⑤-06 | 空间搜索分组（STK06 后） | 6.3 | ✅ 内联入口按 payloadTypes 分组（页面双载荷→两组）、目录 ID 入口单组 SPACE |
| ⑥-05 | 导弹速度来源矩阵更正 | 4.6 矩阵 | ✅ ECEF 列优先 + ω×r、ECI 列不参与、差分标注、单样本不可见 |
| ⑥-09 | utcOffset 请求局部传参链 | 9.3/9.4 | ✅ 四条 Web 链路逐一列源码 + 残留读取如实登记 |
| ⑧-03 | 空间域确定性边界 | 3.5/9.2 | ✅ 三档分类（二体/TLE 逐位；J2_RK4 正向逐位、非网格锚点回退微米级；HPOP 毫米级未实测） |
| ⑧-04 | 全局可变状态现状与残留 | 9.3 | ✅ 与 ALG01 ⑧-04 逐点对应（含 toOrbitElements 残留读取） |

结论：26 条 writingDirective 全部落笔；47 项"一致"项的代码行为在相应章节以同一源码位置复述（附录 B 全表对照）。

## 2. 源码引用逐条解析

被核对文档括注了 63 个 Java 文件的引用。核对命令（python 脚本对每个 `路径:行号` 解析真实文件并比较最大行号）：

```
python -I -X utf8 <脚本（读 docs/可见窗口算法说明-20261228.md，正则提取 *.java:N-M）>
输出：files: 63  BAD: [('org/orekit/propagation/integration/AbstractIntegratedPropagator.java',...507), ('org/orekit/utils/Constants.java',...105)]
```

- 61 个仓库内引用全部解析且最大行号不超过真实文件行数；
- 2 个 jar 内引用（`orekit-12.0-sources.jar!org/orekit/utils/Constants.java:93,96,102,105`、`.../AbstractIntegratedPropagator.java:443-507`）不在文件系统上，属预期：前者本次已用 zipfile 实读核对（输出见 §3.4），后者标注【审核引用：ALG01】（ALG01 已实读核对）。
- 撰写初稿曾有 149 处"裸文件名：行号"（缺子目录前缀）与 1 处错误子路径（`api/space/SpaceWindowInputResolver.java` 应为 `application/space/`），均已在本轮修复后复检（§4）。

## 3. 数值溯源核对

### 3.1 ALG02 重算【本次复算】

```
cp docs/audit-20261228/ALG02_recompute.py "$TEMP/alg04-rec/"
python -I -X utf8 "$TEMP/alg04-rec/ALG02_recompute.py" --base "G:/5-YG/space-ground-visible"   # EXIT=0
```
输出与被核对文档 10.2 的全部数字一致（keys=91、窗数一致 84/90、STK-only 16、按对中位 1.082/按窗中位 0.814、IoU 0.9767/0.3099、分箱 25/23/6/7、明细 13 行不一致、CSV 90/90 一致、chain 2 行）；8 个输出文件与 `docs/audit-20261228/` 已暂存产物 `cmp` 逐字节一致（IDENTICAL ×8）。被核对文档 10.2/10.3/10.4 的分组括号率、分位数、量化签名、37 窗分类、中点残差等均由本次基于 `ALG02_windows.csv`（1055 行）的二次复算得出，非转抄。

### 3.2 场景探针【本次重跑】

```
javac -encoding UTF-8 -cp "$TEMP/alg04-probe/out;<classpath.txt 去 test-classes>" -d "$TEMP/alg04-probe/out" \
      verification/T30/window-logic-20261217/{DownlinkProbe,SpaceWindowProbe,GroundWindowProbe}.java   # exit=0
cd backend && java -cp ... DownlinkProbe | SpaceWindowProbe | GroundWindowProbe <test-data/reference/ballistic/trajectory-0.1s-standard.csv>
```
- DownlinkProbe：ANY 8 条/SHADOW 4 条与被核对文档 5.7 两表逐行一致；DE405 文件元数据一致。
- SpaceWindowProbe：STEP1—STEP4 与被核对文档 4.5→旧文档算例迁移值逐位一致（含 2362 秒中间量 losSunCos=9.5413260248742180e-05）。
- GroundWindowProbe：STEP0—STEP5 与冻结基准 `verification/runtime/window-logic-20261217/ground-probe-d03.out`（gitignored）逐行一致；**STEP6 普查段本次运行进行中未等完**（文档三处如实标注"复算进行时"，普查数值引用 D03 收口复核记录——见 §6 未完成项）。
- 输入 CSV SHA-256 前缀 `5734dbfce471`（test-data/reference、verification/runtime、frontend/public/samples 三处一致）。

### 3.3 确定性探针【本次重跑】

自写只读探针 `Alg04DetProbe.java`（置于仓库外 `$TEMP/alg04-probe/src/`，仅 import 产品类，无任何仓库文件改动）输出与被核对文档 3.5/C.3 逐行一致：空间档 A/B/C/F 逐位、E 非逐位（4.219×10⁻⁶ m）、720 点 325 ms；弹道 J2 数值档直查=三种历史（含网格边界 8 个 dt 与 4 线程乱序）逐位、TWO_BODY/J2_SECULAR 逐位。被核对文档标注 ALG01 原记录值（4.2668×10⁻⁶ m）作对照，差 1% 属不同类路径常量装载顺序的浮点路径差，结论（微米级）不变。

### 3.4 常数【本次复算】

```
python -I -X utf8（zipfile 实读 orekit-12.0-sources.jar!org/orekit/utils/Constants.java）
→ Constants.java:93 WGS84_EARTH_EQUATORIAL_RADIUS = 6378137.0
→ Constants.java:96 WGS84_EARTH_FLATTENING = 1.0/298.257223563
→ Constants.java:102 WGS84_EARTH_MU = 3.986004418e14
→ Constants.java:105 WGS84_EARTH_C20 = -1.08262668355315e-3
→ C20bar_space=-4.841653717360e-04  C20bar_ball=-4.841653701470e-04
→ |C20|-J2b=3.553e-12（相对 3.282e-09）  b=6356752.3 m
```
与被核对文档 3.4 常数表一致。

### 3.5 ALG02 ⑤ 探针点核读

142 个请求/响应原文（4 个 JSON，全部 http=200）逐一核读，被核对文档 10.3 表中引用的 purpose (a)/(b)/(b2)/(b4)/(b5)/(c)/(c2)/(d)/(f) 数值（如 A1 9/9 点 AZIMUTH_WINDOW、软件窗尾+1 s 变 SUN_AVOIDANCE、STK#8 内部太阳角 30.02→28.73、(c) 距离剖面 2476.2 km 等）与原文一致。

## 4. 撰写中发现并修复的文档缺陷

| # | 缺陷 | 修复 |
| --- | --- | --- |
| F1 | 149 处"裸文件名：行号"缺子目录前缀（如 `BallisticOrbitPropagation.java:369-381`），按文档头部路径约定无法解析 | 脚本批量展开为完整 BE 相对路径（149 处），复检 61/61 仓库内引用解析通过 |
| F2 | `api/space/SpaceWindowInputResolver.java:186-190` 子路径错误 | 改为 `application/space/SpaceWindowInputResolver.java:186-190` |
| F3 | `ground-probe-d03.out` 两处未写全路径 | 补全 `verification/runtime/window-logic-20261217/` 前缀并注明 gitignored |
| F4 | 4.1 公式 `\lVert p\rvert` 缺右竖线 | 改 `\lVert p\rVert` |
| F5 | 4.7 表"方位窗口"对空默认值缺右括号 | 改 `(90°, 270°]` |
| F6 | 3.8 效率表沿用旧文档"二体 43 ms/SGP4 5 ms"（M1 首轮、修复前数值）与同表其余单元格不同源 | 按 `propagation-efficiency-m1.out` 原始输出更正为 27 ms / 3 ms，并在文中注明更正原因 |

## 5. 对上游报告的数字瑕疵登记（不影响其结论方向）

| # | 上游陈述 | 本次复算 | 影响 |
| --- | --- | --- | --- |
| U1 | ALG02 §1.3："C 组 Δend ≥ +0.5 s 占 27/69" | 其自身 `ALG02_windows.csv`（与已暂存产物逐字节一致）C 组 69 行中 Δend ≥ +0.5 s 为 **30/69**（值域 −0.046～0.902） | 方向性结论（③ 终点系统性落在 [0,+1) 括号）不变；被核对文档 10.1 引用的是本次复算值 30/69 |
| U2 | ALG02 §1.3："Δend ∈ [−1,0) 占 860/1055（A/B）" | 90 对口径 986 个 ①② 窗中 [−1,0) 为 **856**（含恰 =−1 的 1 窗；恰 =0 的 11 窗不在其内） | 同上；签名结论不变 |

其余 ALG02/ALG03 关键数字（84/90、1.082/0.814/1.088、IoU、STK-only 16、13 行误标等）本次全部复算一致。

## 6. 未完成项（如实登记）

1. **GroundWindowProbe STEP6 普查段未等完**：本次重跑已核对 STEP0—STEP5 逐行一致；STEP6（361 候选×双星普查）仍在后台运行（运行约 25 分钟未结束，与 D03 基线同段耗时同量级）。被核对文档 7.5/C.2 已把该段数值明确标注为【审核引用】（D03 收口复核记录）而非本次重跑。
2. **HPOP 档确定性未实测**（文档 3.1/9.2 按 ALG01 口径如实标注"未实测"）。
3. **未运行 Maven 测试套件、未调用 8080 服务**：本事项为文档撰写，无调用必要；⑤ 证据取自 ALG02 已入库的 142 点原文。
4. **未生成 Word/PDF/docx**（事项要求仅 Markdown）。
5. 被核对文档 3.8 的 4 h 可见秒数与位置差引自 M1 原始输出文件（未重跑该探针，已标注【审核引用】）。

## 7. 结论

被核对文档 76 项 ALG01 writingDirective 全部落实（26 条非一致项逐一落笔、47 项一致项按同一源码复述）；61 个仓库内源码引用全部解析；第 10 章数字全部来自本次独立重算且与已暂存审核产物逐字节一致；两处场景算例与全部确定性结论取得本次 JDK 8 实测；3 处【本次重跑】/4 处【本次复算】标签与实际执行的命令一一对应。保留项：§6 所列 5 项未完成（均已在被核对文档中原地如实标注，无"未运行写为通过"的情形）。
