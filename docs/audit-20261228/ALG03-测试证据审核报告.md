# ALG03 测试结果与证据链审核报告

- 审核对象：`verification/T30/stk-cross-validation-20261226/` 全部交付物（STK01~STK09，分支 `codex/vue2-js-node14`，HEAD `eb113de`）
- 审核日期：2026-12-28（后端门禁实跑 2026-12-28 02:58~03:00，前端门禁随后后台运行完成）；审核方式：只读；全部结论附 路径:行号 或 实际执行的命令+输出
- 审核脚本：`C:/Users/Administrator/AppData/Local/Temp/alg03-audit/a01_csv_rows.py`、`a02_manual.py`、`a02b_fieldcmp.py`、`a04_constraints.py`、`a11_surefire.py`（`python -I -X utf8`）；门禁日志 `stage-gate-both.log`、`stage-gate-frontend.log` 同目录
- 未修改任何产品代码、测试数据或被审对象；8080 调用 4 次均串行、`-m 30`、无重试
- **总体判定：有保留通过**。证据链 6 项与有效性 5 项在文件/数据层面全部核实成立；保留项集中在 STK06 修复后的回归闭环（服务未重启、无实弹重放）、一处已扩散的根因误述、以及台账/报告未同步。

---

## 0. 结论速览

| 维度 | 结果 | 关键证据 |
|---|---|---|
| ①CSV 92 行证据文件 | **通过** | 我方 92/92 存在非空、重算窗数 92/92 一致；STK 90/92 直接文件 + 2 行派生（chain） |
| ②manual-comparison 91 键 | **通过**（有悬空引用） | 三件套 91/91；抽 10 键逐字段一致 10/10；84+6+1 个 .stk.txt 字节级 == 源文件；75/91 inputs.json 引用未入库 `results/stk/tle/` |
| ③截图 | **通过**（有注记） | 8 文件 49 KB~264 KB、PNG 魔数全部正确；`06-缺陷1修复验证.png` 零引用；报告"= 6 文件"陈述过时 |
| ④STK04 约束回读 | **通过** | 10/10 导出头 == .sa/.f 落盘 == 运行时回读（log + json） |
| ⑤.sc bundle vs manifest | **通过** | SubObjects 20/17 对象 == manifest == `LOADED children=20/17`；伴随文件 33 == 20+17−4 |
| ⑥未入库日志转抄 | **通过**（有根因误述） | 5/5 处关键数值已转抄一致；但"Rocket 传播器"结论与已入库 bundle 矛盾（§2.6） |
| 有效性①约束非平凡 | **通过** | 四路径请求约束与方案 §2 逐字段一致，A1 8 窗 vs A2 975 窗等实证 |
| 有效性②组合规模 | **通过** | 对空 60 对（≥20）、下传 12 链路（≥9） |
| 有效性③STK06 后有效性 | **有保留** | 代码审查：修复仅参数贯穿无公式改动；但 8080 为修复前进程，重放只证明修复前可复现 |
| 有效性④⑤抽查覆盖 | **通过** | 四路径窗内/窗外 + 104 归因点 + STK07/09 补点 |
| 有效性⑤性能数据 | **通过** | 33 请求全含 code/time；4714 ms、1068/1084/1057、中位 1.082 s 独立重算一致 |
| STK06 回归 | **有保留** | git log/tag 存在；门禁实跑：后端 481 用例（2 环境性失败，单跑 14/14 通过）、前端 194 用例通过；**修复后服务未重启、无实弹验证** |

---

## 1. 证据链完整性（逐项）

### 1.1 对比数据.csv 92 行逐行证据

| 检查项 | 方法 | 结果 | 问题 | 证据 |
|---|---|---|---|---|
| CSV 行数与分组 | `csv.DictReader` 读 `对比数据.csv` | 92 数据行：A1 10 / A2 50 / C 12 / BMISSILE 6 / BBLUE 3 / BGPOINT 3 / DCONE 6 / chain 2 | — | `a01_csv_rows.py` 输出 `CSV data rows: 92` |
| 每行我方证据文件存在且非空 | 按对ID 映射到 `results/our/STK03-*-req/resp.json`（A1→A1-sat1、A2→A2-sat{1,2,3,5,6}、C→C-24h、B→B1/B2/B3-{DSAT,A0176,A0174}、D→D-{urumqi,honolulu}、chain→chain-A1prime/A2prime+selections） | **92/92** 全部存在、>0 字节 | — | `rows with all our-side evidence present & non-empty: 92/92` |
| 软件窗数独立重算 | 直接解析响应结构计数（不复用 stk05_compare.py） | **92/92** 与 CSV 软件窗数一致 | — | `rows where independent recount of 软件窗数 == CSV: 92/92` |
| 每行 STK 导出文件存在 | CSV `STK导出文件` 列 → `results/stk/` | **90/92** 存在非空；chain-W/W2 为 `STK04_A2_*.txt ∩ W`（派生，无单独文件） | 派生行已在 CSV 备注与 `scripts/stk05_compare.py:282-317` 说明，可接受 | `rows with STK export file present & non-empty: 90/92` |
| STK 导出自校验 | 头部 `Windows:` vs 数据行数；vs CSV `STK原始窗数` | 90/90 一致、90/90 一致 | — | `STK04 exports with header/line window count mismatch: none (90/90 consistent)` |
| 入库状态 | `git ls-files` 分组计数 | STK03-* 64/64、STK05-* 209/209、STK07-* 16/16、STK09-* 6/6、STK04_* 90/90、STK07_* 1/1、STK09_* 50/50、stk-save 86/86、manual-comparison 280/280、screenshots 8/8 均已入库 | — | `on_disk=… tracked=…` 计数输出 |

### 1.2 manual-comparison 91 键三件套

| 检查项 | 方法 | 结果 | 问题 | 证据 |
|---|---|---|---|---|
| 三件套齐全 | 正则拆 `{key}.{inputs.json\|our.json\|stk.txt}` | **91 键 91/91 齐全，0 空文件**；分布 A1 10 / A2 50 / B 12 / C 12 / D 6 / DCONE_T500 1 | — | `keys missing any of the 3-piece set: NONE (91/91 complete)` |
| 抽 10 键两侧约束逐字段比对 | 解析 inputs.json `software.constraint` vs `stk.constraintsHeader`（含登记换算：C 10°×0.5=5°、D 天底角 [59,79]⇔仰角 [31,11]），并回溯原始请求体 | **10/10 一致**：A1-4436、A1-10539、A2-sat3-2397、A2-sat6-151、C-1-ST-CN-001、C-5-ST-CN-007、B-MISSILE_HONOLULU-A0176、B-blue-D-SAT、B-gnd-D-SAT、D-DSAT-MISSILE_URUMQI；inputs.json 头行与 STK04 导出 `Constraints:` 行逐字一致 10/10 | A1 方位窗 (90,270] 软件独有（D-az 已登记）；D 路径请求体无显式载荷字段，约束链经响应 `visibilityConstraint` 回显建立（innerCone 59/outerCone 79/sun 45/max 0，`STK03-D-*-resp.json` `allResults[*].visibilityConstraint`） | `a02b_fieldcmp.py` 输出（`export header == inputs.json header: True` ×10） |
| .stk.txt 字节级来源 | sha256 比对 | 84/84 非 BMISSILE == CSV 指向的 STK04 导出；6/6 BMISSILE == STK09 真星历导出、`.stk.rocket.txt` == STK04 原件；DCONE_T500.stk.txt == STK07_DCONE_T500.txt | — | `non-BMISSILE .stk.txt byte-identical … 84 / 84`；BMISSILE 6 行 `(key, True, False, True)` |
| .our.json 窗数 | `windowCount` vs CSV 软件窗数 | 90/90 一致（DCONE_T500 无 CSV 行） | — | `our.json windowCount vs CSV 软件窗数: 90 / 90 match` |
| **悬空引用** | `git status --porcelain` + 正则扫 inputs.json/README/manifest | `results/stk/tle/`（18 文件）**未入库**；75/91 inputs.json `sourceFile` 指向该目录；README 与 `scenario-manifest.json:135` 引用 `values.json` 亦未入库 | **P2 可追溯性**：新克隆中 75/91 键的 TLE 来源文件缺失；TLE 内容可由 `00-测试方案.md` §4.1 与 `catalog/stk03-scenario-tles.json`（已入库）恢复 | `?? results/stk/tle/*.tle`（18 行）；`inputs.json files referencing untracked results/stk/tle/: 75 of 91` |

### 1.3 截图

| 检查项 | 方法 | 结果 | 问题 | 证据 |
|---|---|---|---|---|
| 文件存在且非空 | `ls -la screenshots` + `head -c 8 \| xxd` 魔数 | **8 文件，49,075~264,227 字节，8/8 魔数 `89504e470d0a1a0a`**；8/8 已入库 | — | `ls -la` 输出；`git ls-files screenshots` 8 |
| 报告引用可解析 | grep `.png` 引用 | 测试报告.md §6 引 00~05 共 6 张、§9.1 引 `04-观测规划.png`；环境状态.md 引 `00-smoke.png`；全部存在 | (a) `测试报告.md:288` "ls screenshots/*.png = 6 文件" 为 STK05 时点陈述，当前 8 文件（后增 `04-观测规划.png` 02:23、`06-缺陷1修复验证.png` 01:43）未同步；(b) **`06-缺陷1修复验证.png` 在全部已入库 .md/.json/.py/.ps1 中零引用**（`git grep "06-缺陷1修复验证"` 无命中），为 STK06 提交 d8e8222 唯一非代码产物，孤证；(c) 方案 §6 规划 S-01~S-12 共 12 张，实交 8 张（报告 §6:289 已自述裁剪）；`05-弹道-结果.png` 使用示例弹道 trajectory-0.1s-standard.csv 而非对比用 beijing_to_* CSV（报告已自述）；两文件同以 `04-` 开头 | grep 输出；`git grep` 空结果 |
| 页面截图与 API 证据对应 | 读 测试报告.md §6 说明 | 01/03/04 为功能走通画面；02 为 UI 缺陷实证（0 行） | ④ 观测规划截图为参数就绪画面而非结果画面（页面"开始规划"固定走异步 /tasks，报告 §9.1 已自述） | 测试报告.md:244-289、:377-384 |

### 1.4 STK04 导出头部约束 vs 场景落盘约束（抽 10）

| 检查项 | 方法 | 结果 | 问题 | 证据 |
|---|---|---|---|---|
| 导出头 == 落盘 == 运行时回读 | 解析 `STK04_*.txt` 的 `Constraints:`、`stk-save/*.sa\|*.f` 的 `BEGIN AccessConstraints`（Range 米→km）、`stk04-run-sc{1,2}.log` CSTR-READBACK、`stk04-constraints-sc{1,2}.json` | **10/10 一致**：A1×2（OB_B_A1：Range 1000/4000、Elev −4/60、Rate 0.3、Sun 90）、A2×3（OB_A_A2/CZ8A_RB_A2/OB_G_A2：500/12000、−60/60、0.3、30）、C×2（ST_KASHI/ST_SANYA：Elev 5/90）、BBLUE（DSAT_BSPACE 同 A2）、BGPOINT（DSAT_BGROUND：Max 2500 Min 关、−85/−10、0.5、20）、DCONE（A0176_DCONE：Elev 11/31、Sun 45） | 无（脚本对 Facility/DCONE 的 item 序号假设导致 3 行 `header==readback: False` 为解析伪影，手工核对原始 CSTR-READBACK 行一致） | `a04_constraints.py` 输出；`grep "CSTR-READBACK ST_KASHI\|ST_SANYA\|A0176_DCONE" stk04-run-sc*.log` |
| C 路径观测星约束摘除 | 读 `stk04-constraints-sc1.json` cSurgery | CZ8A_RB_A2/OB_B_A2/OB_H_A2 items 5→1，removedTypes [34,14,3,29]，failedTypes [] | — | `stk04-run-sc1.log:81,84` `CSTR-SURGERY … removed=[34,14,3,29] failed=[] items 5->1` |

### 1.5 STK03 .sc bundle vs manifest

| 检查项 | 方法 | 结果 | 问题 | 证据 |
|---|---|---|---|---|
| 对象清单一致 | 解析两份 .sc 的 `BEGIN SubObjects` 段 vs `scenario-manifest.json` bundles | scenario-1-space.sc：Facility 4 + Satellite 16 = **20** == manifest 20；scenario-2-ground.sc：Facility 5 + Missile 2 + Satellite 10 = **17** == manifest 17 | — | `sed -n '1834,1866p' scenario-1-space.sc`；`stk04-run-sc1.log:4` `LOADED children=20`；`stk04-run-sc2.log` `LOADED children=17` |
| 伴随文件 | `ls stk-save/*.sa *.f *.mi` | 33 == 20 + 17 − 4（共享站）；目录 86 文件全部入库 | 共享站 .f 在 scenario-2 保存时（23:16:03）重写，晚于 scenario-1-space.sc（23:01:12）；站 .f `EcfAltitude`（喀什 1247.5 / 太原 769.6 / 西安 378.9 / 三亚 −3.1 m）低于目录 `height`（1290/800/400/7 m）10~43 m（`UseTerrainInfo On`），对 5° 仰角影响 <0.001°，不改变 1 s 粒度结论，但未在文档登记 | `ls -la --time-style=full-iso stk-save/*.f`；`catalog/stk03-stations.json` 前两条 |

### 1.6 未入库日志关键数值转抄（抽 5 处）

| 检查项 | 方法 | 结果 | 问题 | 证据 |
|---|---|---|---|---|
| 未入库日志清单 | `git check-ignore -v` | stk07-*.log 11 个、stk09-*.log 5 个被 `.gitignore:16 verification/**/*.log` 忽略；stk04-run-sc1/sc2.log、stk04-probe-constraints.log 已入库 | — | check-ignore 输出 16 行 `UNTRACKED … .gitignore:16` |
| (1) v9 单位校验值 | 读 `stk07-run-t500-v9.log` → 搜入库文件 | `UNIT-CHECK-OK … x=-4355.672929 km` == `STK07_DCONE_T500.txt` RunVersion 行、`stk07-t500-summary.json` runVersion | — | v9.log 行 `UNIT-CHECK-OK offset0 x=-4355.672929 km matches .e row 1` |
| (2) STK 天顶角 9 点 | v9.log GEOM 行 → `stk07-geom-probe.json` | 58.4734/58.5053/58.5511/58.7904/58.8892/58.8159/58.5837/58.5276/58.4874 **逐值一致** | — | `stk07-geom-probe.json` samples 9 条 |
| (3) STK09 基线复现 | `stk09-run-bmissile.log` → `stk09-bmissile-summary.json` | DSAT_BSPACE×CARBSAR_COPY 5 窗 1804.296 s（区间 ms 级一致）；CSTR-READBACK 三星 + A0176_DCONE + CARBSAR_COPY 全部转抄 | — | summary `bbluePositiveControlWindows: 5`、`constraintsReadback` 5 条 |
| (4) 正控目标 | `stk09-ctrl-stkext.log` → `stk09-ctrl-summary.json` | MIS_COVCTRL 2 窗 2096.556 s；DP 首点 x=−6450.33924560369 km | — | `stkextControls[].windows: 2`、`totalSec: 2096.556` |
| (5) 遮挡统计 | `stk09-run-bmissile.log` GEOM → `stk09-geom-corrected.json` | 16/16 ×3、31/31 ×3 earthBlocked == blockedCount/totalCount | — | geom-corrected 6 对 `blockedCount == totalCount` |
| **根因表述核对** | 读入库 `stk-save/MISSILE_*.mi` vs 所引 `build/MISSILE_URUMQI.mi`；时间戳；未入库 `stk07-diag-prop.log` | **"STK03 场景导弹对象保存为 Rocket 传播器"与入库 bundle 矛盾**：`stk-save/MISSILE_URUMQI.mi:13-16` 与 `MISSILE_HONOLULU.mi:13-16` 均为 `BEGIN StkExternal / Format StkPL / Filename …missile-*.e`（`grep -c -i rocket` = 0）；所引 `build/MISSILE_URUMQI.mi` 未入库、mtime 21:52:23 早于 .e 生成 21:53:23 与最终落盘 23:16:03，属中间构建产物；`stk07-diag-prop.log` `PTYPE-READBACK 6` + `P1 filename readback: …missile-honolulu.e` 证明 as-loaded 为 StkExternal。真实根因是 **.e 文件头被 STK 拒绝**（`stk07-run-t500-v3.log` `ABORT: … .e format itself rejected`；入库 `stk07-t500-summary.json` note 亦写 "STK03 .e headers were silently rejected"）。"无星历数据→0 窗证据力降级"的结论本身成立（`stk07-probe-bare.log` `POS-EMPTY MIS0 … DataSets=0`），但机制表述错误并已扩散至 **4 份入库文件** | **P1 事实性误述**：`STK07-offset-compare.md:31`、`测试报告.md:401`、`STK09-bmissile-compare.md:40`、`stk09-bmissile-summary.json` runVersion、manual-comparison 6 个 BMISSILE `.stk.txt` 头部 RunVersion 行 | 上列路径:行号；`grep -n "BEGIN (Rocket\|StkExternal)" stk-save/MISSILE_URUMQI.mi` → `13: BEGIN StkExternal` |

---

## 2. 测试设计与执行有效性

### 2.1 四路径约束真实非平凡（对照 00-测试方案.md §2）

| 路径 | 方案取值 | 实际请求 | 判定 | 证据 |
|---|---|---|---|---|
| A1（目录口径） | 1000~4000 km、方位 (90,270]、俯仰 [−4,60]、ω<0.3、太阳 90 | `{"satellites":[{"catalogId":1}]}` 无内联载荷 → 目录 payloadJson：`azimuth [90,270] distance [1000,4000] elevation [-4,60] angleRate 0.3 sunAvoidHalfAngle 90` | **一致** | `STK03-A1-sat1-req.json`；`catalog/satellites-all.json` id=1 payloadJson |
| A2（统一） | 500~12000、方位不限、[−60,60]、0.3、30 | 内联 `PAYLOAD-A2`：500/12000/az null/−60/60/0.3/30（5 份请求同值） | **一致** | `STK03-A2-sat{1,2,3,5,6}-req.json` |
| B | P-SPACE 同 A2；P-GROUND 0~2500、[−85,−10]、0.5、20；MISSILE trajectoryPath+launchTimeUtc；GROUND 87.58/43.83/800 | B1/B2/B3 三星各带 P-SPACE+P-GROUND 同值；目标字段一致 | **一致** | `STK03-B1-3sat-req.json`、`STK03-B2-3sat-req.json`、`STK03-B3-DSAT-req.json` |
| C | minElev 10 / maxElev 90 / preGuard 300 / postGuard 0 / ANY | stations 全部 `minElevationDeg 10 maxElevationDeg 90`；`preGuardSec 300 postGuardSec 0 allowedGapSec 0 satelliteIllumination ANY` | **一致** | `STK03-C-24h-req.json` |
| D | 对空监视 环形锥 59~79、maxRange 0、sun 45 | 请求体无显式载荷字段（服务端缺省"对空监视"）；响应回显 `innerConeAngleDeg 59.0 outerConeAngleDeg 79.0 sunExclusionAngleDeg 45.0 maxDetectRangeKm 0.0` | **一致（经回显）** | `STK03-D-{urumqi,honolulu}-req/resp.json` `allResults[*].visibilityConstraint` |
| 非平凡性实证 | — | 同 50 对：A1 **8 窗** vs A2 **975 窗**（方位+距离收紧生效）；B3 G-URUMQI P-GROUND 1 窗 vs P-SPACE 2 窗；C 5° 仰角 69 窗；⑤ 窗外点返回具体条件名 | **非平凡** | CSV A1/A2 组汇总；`STK03-B3-DSAT-resp.json` 14 窗 |

### 2.2 组合规模（方案 §8：对空 ≥20、下传 ≥9）

| 项 | 要求 | 实际 | 判定 | 证据 |
|---|---|---|---|---|
| 对空（A） | ≥20 组 | A1 10 + A2 50 = **60 对** | 达标 | CSV A 组 60 行 |
| 下传（C） | ≥9 组 | 3 星 × 4 站 = **12 链路** | 达标 | CSV C 组 12 行 |
| B / D / chain | — | B 12 对、D 6 对 + DCONE_T500 1、chain 2 | — | CSV 分组计数 |

### 2.3 STK06 修复后 STK03/04/05 结果有效性

**代码判定**（`git show d8e8222`，16 文件 +542/−61）：

| 缺陷 | 改动范围 | 对 STK03/04/05 证据的影响 | 证据 |
|---|---|---|---|
| 1 页面显式双载荷 | 仅 `frontend/src/views/TargetVisibilityWindowsView.vue`（+31） | **无**：STK03 API 请求体已显式带 payloads，不经过页面 | diff 新增 `standardPayloadsRequest()` |
| 2 validate-window | 仅 `PlanningFacadeService.validateWindow()` → `withGuardExpandedScanRange()`（+61）；`/downlink/validate-window` 独占 | **不影响** `/downlink/plan`（C 组 12 链路）与 ①②⑤⑥；但 `STK03-check-C-{full,guarded,mid}-resp.json` 三个 `satisfied=false` 为修复前缺陷快照 | diff；重放 1 结果 |
| 3 ⑥全局态 | OrbitCalculator/BallisticLaunchSearch/BallisticVisibilityGeometry/BallisticTrajectoryReader/BallisticVisibilityService/BallisticTrajectoryService/VisibilityCheckService/TrajectoryFileResolver | **无公式改动**：全部为 `utcOffsetSec` 参数贯穿，旧入口保留读全局、Web 入口显式传 0；`LegacyJ2000Time` 调用链不变 | diff 全文（`+ double utcOffsetSec,` 贯穿） |

**8080 实弹重放（4 次，串行，`curl -m 30 --max-time 30`，无重试）**：

| # | 请求 | HTTP / 耗时 | 与 -resp.json 比对 | 结论 |
|---|---|---|---|---|
| 1 | `POST /api/v1/space/downlink/validate-window` ← `STK03-check-C-guarded-req.json` | 200 / 0.058 s | `satisfied=False`、coverageWindows 0，**逐字节一致** | 返回修复前行为 → 服务为修复前代码 |
| 2 | `POST /api/orbit/visibility/search` ← `STK03-D-honolulu-req.json` | 200 / 11.24 s | 18,834 字节 **逐字节一致** | ⑥ 修复前代码确定可复现 |
| 3 | `POST /api/v1/space/visibility-check` ← `STK03-check-D-t930-req.json` | 200 / 0.147 s | 509 字节 **逐字节一致** | ⑤ 修复前代码确定可复现 |
| 4 | `POST /api/v1/space/visibility/search` ← `STK03-A2-sat3-req.json` | 200 / 0.282 s | 91,408 字节 **逐字节一致** | ① 对照 |

**服务进程判定**：`Get-Process -Id 12776` → StartTime **2026-12-26 21:23:26**，早于 STK06 提交 02:04:35；classpath `backend/target/classes`，`PlanningFacadeService.class` mtime 2026-12-27 01:23:08（`javap` 已含 `withGuardExpandedScanRange`/`guardExpansionNanos`），但 pom.xml 无 spring-boot-devtools，JVM 不会重载 → **运行中的 8080 为修复前字节码**。`STK03-timing-meta.json` backend 字段亦记 "PID 12776"。

**结论**：
- STK03/04/05 的 A/B/C/D 对比数值按代码审查**判断有效**（无公式改动；重放证明修复前结果确定可复现）。
- 但 **"修复后数值逐位不变"缺少服务级实证**：STK07 于 02:07（提交后 3 分钟）的"⑥ 同参复跑逐位一致"与 STK09 的 ⑤ 判定均在**同一修复前进程**上完成；修复后仅有测试 JVM 证据（`SpaceVisibilityControllerIntegrationTest.validatesSelectedSubRangeAgainstGuardAdjustedCoverageWindow` PASS、`BallisticVisibilityHttpTest.并发窗口请求与串行结果一致且不再500` PASS——后者用 `trajectory-0.1s-standard.csv`/对空跟踪，而非 beijing_to_*/对空监视）。**"修复后未重新验证"的结论成立**（服务级）。
- 文档未标注 `STK03-check-C-{full,guarded,mid}-resp.json` 已过时。

### 2.4 ⑤ 单时刻抽查覆盖

| 路径 | 窗内点 | 窗外点 | 补充 | 判定 |
|---|---|---|---|---|
| A | `STK03/05-check-A-in` visible=true（5,805,182 m，俯仰 −28.70°） | `A-out` EARTH_BLOCK（13,955,887 m，−79.83°） | — | 覆盖 |
| B3 | `B-in` visible=true（2,476,208 m） | `B-out` EARTH_BLOCK | STK09 00:05:00/00:10:00 共 12 组合全 EARTH_BLOCK；00:26:00 边界拒绝 | 覆盖 |
| C | `check-C-in`（preGuard 0）satisfied=true | `check-C-out` false | `check-C-full/guarded/mid`（preGuard 300）修复前全 false（缺陷 2 证据） | 覆盖 |
| D | STK07 T500 窗内 5 点 visible=true | `check-D-t930/t1770` EARTH_BLOCK | — | 覆盖 |
| 归因 | STK05 104 点（100 对 attrib + 4 对 check）：AZIMUTH_WINDOW 80 / DISTANCE 2 / visible 18 | | | 充分 |

### 2.5 性能观察数据完整性

| 项 | 核对 | 结果 | 证据 |
|---|---|---|---|
| 软件侧耗时 | `STK03-timing-meta.json` 33 请求 | 33/33 含 `code` 与 `timeTotalSec` | 脚本输出 |
| STK 侧耗时 | CSV `STK计算耗时ms` 90 对求和 | **4714 ms**（min 20 / max 137）== 报告 4.71 s | 脚本输出 |
| 场景装载 | 日志 `loadMs` | 46,492 / 46,981 ms == 报告 46.5/47.0 s | `stk04-run-sc{1,2}.log` |
| 汇总数值 | 独立重算 | 软件 1068 / STK 移位后 1084 / 原始 1088（−chain 8 = 1080）/ 1:1 1057；61 对中位 **1.082 s**、均值 4.016 s、>10 s 7 对、>5 s 13 对；6 对窗数不一致——**全部与报告一致** | 脚本输出 |
| 注记 | — | 性能为热缓存值（③ 0.04 s vs 冷 229 s），报告已自述；⑥ 实际步长 100 s/11 档 vs 方案 §2.4 的 10 s/101 档，`scenario-manifest.json:89,135` 仍写 101 档与实际请求不符 | `STK03-D-honolulu-req.json` `stepSizeSec 100 numCalculations 11` |

---

## 3. STK06 修复后的回归状态

| 检查项 | 方法 | 结果 | 问题 | 证据 |
|---|---|---|---|---|
| git log | `git log --oneline -15` | `d8e8222 fix(前后端): STK06修复三缺陷…[STK06]` 存在，2026-12-27 02:04:35 +0800 | — | git log 输出 |
| tag | `git rev-parse task/STK0x^{commit}` | task/STK06 → d8e8222（annotated）；STK03~STK08 annotated、STK09 lightweight，全部存在 | — | 7 行 `task/STK0x -> <sha>` |
| 门禁（实跑） | `bash ./stage-gate.sh both`（2026-12-28 02:58~03:00）→ 后端失败短路 → `bash ./stage-gate.sh frontend`（随后后台运行） | **后端** `mvn -o test`：481 用例，**2 失败**（`BallisticRetimeHttpTest.显式内外输出目录保持原路径及辅助登记范围:197`、`BallisticSimulationHttpTest.原坐标标签单位别名及UTC斜杠格式均由原解析器处理:195`，后者为 `AccessDeniedException` 于沙箱 TEMP `D:\00-Work\…\DeepSeek\temp\junit…\metadata\*.tmp → *.json` 原子移动）；将 `TEMP/TMP` 指回 `C:\Users\Administrator\AppData\Local\Temp` 后 `mvn -o -q test -Dtest=BallisticSimulationHttpTest,BallisticRetimeHttpTest` → 14/14 **通过**（exit 0）。STK06 三项新增测试在本跑均 PASS（SpaceVisibilityControllerIntegrationTest 46/46、BallisticVisibilityHttpTest 2/2、TimeFrameAdaptersTest 8/8）。**前端**：Vitest 34 文件 194 用例全通过 + 构建 6.52 s，`FRONTEND_GATE_EXIT=0` | 2 个失败为**环境性**（沙箱 TEMP 路径），非代码回归；但门禁脚本在沙箱中不能一次通过 | `stage-gate-both.log`（`Tests run: 481, Failures: 2` / `BUILD FAILURE` / `EXIT=1`）；`stage-gate-frontend.log`（`Tests 194 passed (194)` / `✓ built in 6.52s` / `FRONTEND_GATE_EXIT=0`）；surefire 报告 mtime 03:01:21/03:01:25 |
| 提交前门禁留痕 | 读 `target/surefire-reports/*.txt` mtime 与汇总 | 2026-12-27 02:02:13~02:04:19 全量 101 类 481 用例 0 失败 1 跳过——即 STK06 提交前门禁确曾通过 | 该证据在 gitignored `target/`，**不入库**；前端门禁提交前后均无留痕（`frontend/dist` 为 2026-12-26 11:12，无 vitest 日志），本次审核补跑通过 | `a11_surefire.py` 输出（本次审核前读取的 02:0x 报告；审核重跑后已被覆盖为 02:59~03:01） |
| 台账 | `grep -c STK docs/待办事项台账.md` | **0 条 STK01~STK09 记录**（文件末次 2026-12-26 15:53，"STK" 仅 2 处为 T04/T05 上下文） | **P2 流程**：违反 AGENTS.md "每项保存实际验证证据，更新台账后提交" | grep 输出 |
| STK06 报告 | `git grep -l STK06` | 仅 15 个代码/测试/脚本文件命中；**无任何 .md 报告、无 docs/ 记录** | **P2**：测试报告.md §8.2 待补 #3（②页面空目标、validate-window preGuard 恒 false）与 #4（⑥并发 500）在 STK06 已修复后仍列为未关闭；§9.3 "原 3/4/5 维持原状" | `git grep -l STK06` 输出；测试报告.md:340-341、:438 |

---

## 4. 其他登记

| # | 事项 | 级别 | 证据 |
|---|---|---|---|
| O-1 | `测试报告.md:390`、`STK07-offset-compare.md:14,58` 称 STK07_DCONE_T500 `ComputeMs=21`；该导出文件**无 ComputeMs 行**，`stk07-run-t500-v9.log` 亦无 computeMs；v1 日志中 A0176_DCONE×T500 为 `computeMs=33`——数值来源不明 | P3 | `cat STK07_DCONE_T500.txt`（止于 `TotalSec : 0`）；`stk07-run-t500.log` |
| O-2 | `results/stk/build-step*.ps1`（12 个场景构建脚本）未入库 → STK 场景构建过程不可从 git 复现 | P3 | `?? results/stk/build-step*.ps1` |
| O-3 | 未入库 STK01/02 主控产物（`results/our/probe-*`、`catalog/env-verify-*`、`scripts/stk-com-smoke*`、`window_plan_check.py`、`check-run-1.log`）按方案 §10 声明由相应事项负责，不计入本审缺陷 | 登记 | `00-测试方案.md:425-428` |
| O-4 | 测试报告.md §3.2/§3.4 在 STK05 时点将 BMISSILE/DCONE "两侧同 0"作为几何确认；STK07 §9.2 已如实降级为"目标无数据"，STK09 以真星历补强——降级与补强链本身透明，但 §3.2/§3.4 原文未回链到 §9.2/§9.3 | P3 | 测试报告.md:99-101、:131-139 vs :409-412、:414-442 |

---

## 5. 问题清单（按级别）

**P1（影响结论表述，需更正）**
1. "STK03 场景导弹对象为 Rocket 传播器（build/MISSILE_URUMQI.mi 铁证）"与已入库 `stk-save/MISSILE_*.mi`（StkExternal）矛盾；真实根因为 .e 文件头被 STK 拒绝。已扩散至 `STK07-offset-compare.md:31`、`测试报告.md:401`、`STK09-bmissile-compare.md:40`、`stk09-bmissile-summary.json` runVersion、6 个 BMISSILE `.stk.txt` 头部。结论（无数据→降级）不变，机制需改写。

**P2（影响回归闭环与可追溯性）**
2. STK06 修复后 8080 服务（PID 12776，2026-12-26 21:23 启动）未重启，运行修复前字节码；STK07/09 的 HTTP 证据与本次 4 次重放均为修复前代码；"修复后数值逐位不变"仅有测试 JVM 证据，且并发用例未用 beijing_to_*/对空监视口径。需重启服务后以 `STK03-D-honolulu-req.json`、`STK03-check-D-t930-req.json`、`STK03-check-C-guarded-req.json`（预期 satisfied=true）重放并落盘。
3. 台账无 STK01~STK09 条目；STK06 无报告；测试报告.md §8.2 待补 #3/#4 未随 STK06 关闭；`06-缺陷1修复验证.png` 零引用。
4. `results/stk/tle/`（18 文件）与 `results/stk/build-step*.ps1`（12）未入库，75/91 inputs.json、README、manifest 存在悬空引用。
5. 门禁通过证据仅在 gitignored `target/`；前端门禁无留痕（本次补跑通过）。

**P3（文档同步/精度）**
6. `测试报告.md:288` "6 文件"陈述过时（现 8 文件）；`scenario-manifest.json:89,135` D 路径 softwareRequest 写 101 档/步长 10 s，实际 11 档/100 s；`ComputeMs=21` 无出处；STK03-check-C-{full,guarded,mid}-resp.json 未标注为修复前快照。
7. 共享站 .f 高程低于目录 10~43 m（UseTerrainInfo），未登记（对结论无影响）。

---

## 6. 审核结论

**有保留通过**。STK 交叉验证交付物的证据链在文件与数据层面完整、自洽、可复算：92 行 CSV 每行可溯源、91 键三件套齐全且字节级等于源文件、STK04 约束三方一致、bundle 与 manifest 对象清单一致、未入库日志关键数值已转抄、四路径约束与方案逐字段一致且非平凡、规模达标、⑤ 覆盖充分、性能数据完整；STK06 提交与 tag 存在，门禁经本审核实跑（后端 481 用例除 2 个沙箱 TEMP 环境性失败外全部通过、该 2 个在标准 TEMP 下 14/14 通过；前端 194 用例通过）。

保留项：① STK06 修复后服务未重启、无服务级实弹重放，"修复后未重新验证"在服务级成立；② "Rocket 传播器"根因误述与入库 bundle 矛盾并已扩散至 4 份入库文件；③ 台账无 STK 条目、STK06 无报告、待补 #3/#4 未关闭、STK06 截图零引用；④ `results/stk/tle/` 与构建脚本未入库造成悬空引用。建议按 §5 顺序整改后复核。
