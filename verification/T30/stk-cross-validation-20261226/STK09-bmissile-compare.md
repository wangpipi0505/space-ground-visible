# STK09 BMISSILE 6 对真星历复跑对照（2026-12-27）

关闭 STK07-offset-compare.md §5.3 / 测试报告.md §9.3 遗留新1：BMISSILE 6 对（3 观测星
DSAT_BSPACE/A0176_BSPACE/A0174_BSPACE × M-URUMQI/M-HONOLULU）在 STK 侧按 v9 真星历方法
复跑 Access。本文件全部数值来自本轮真实运行产物，引用文件逐项列出；运行日志
（results/stk/stk09-*.log）因 .gitignore 未入库，关键数值已全部转抄至入库的
summary JSON 与导出文件。

## 1. 结论速览

**两侧同 0 结论在真星历下成立并升级为几何归因闭环**：6 对在 STK 侧装载真实弹道星历后
仍全为 0 窗，且经"太阳消融 → 四约束逐级分解 → 格式/采样矩阵 → 正控目标"四级对照实验
排除约束与机制因素后，归因收敛到唯一原因——**导弹全程被地球遮挡（视线在地平线下
38°~72°，实际距离 7221~14021 km 超出该高度组合最大可见距离 3993~9408 km 的 1.2~3.3 倍）**；
我方侧 ⑤ 单时刻判定在同一批时刻全部返回 `EARTH_BLOCK`，其余条件（距离/仰角/角速率/太阳）
双侧均入带。两侧同 0 且同因。

## 2. v9 装载与运行纪律（stk09-run-bmissile.ps1，最终重跑含修正后遮挡判定）

| 项 | 证据 |
|---|---|
| 场景装载 | stk-save/scenario-2-ground.sc 整目录加载，children=17（log `LOADED children=17`）；**场景只加载不保存** |
| 弹道星历 | URUMQI 用 missile-urumqi-clean50.e、HONOLULU 用 missile-honolulu-clean50.e（均 offset-0，stk.v.5.0 + DistanceUnit Kilometers 头，数据行与 STK03 原始 .e 逐行相同——生成脚本 scripts/stk09_clean_ephem.py 含数据行 sha256 与逐行一致性自检） |
| 承载方式 | 卫星对象 ePropagatorStkExternal（SetPropagatorType 6）+ Filename + Propagate（v9 方法，STK07-offset-compare.md §2 九轮迭代结论） |
| DP 单位校验 | MIS_URUMQI_EPH0 与 MIS_HONOLULU_EPH0 首点 `x=-4355.672929 y=-2216.748622 z=4087.039517`（km）与 .e 行 1 逐位一致（log `UNIT-CHECK-OK` 两条） |
| 约束回读 | DSAT/A0176/A0174_BSPACE：Range 500/12000、ElevationAngle −60/60、AngularRate Max0.3（EnableMin=false）、LOSSunExclusion 30——与 stk04-constraints-sc2.json 逐字一致 |
| 场景一致性 sanity | A0176_DCONE × MIS_HONOLULU_EPH0（offset-0）= **0 窗**（v9 基线复现）；DSAT_BSPACE × CARBSAR_COPY = **5 窗 1804.296s**（STK04 基线逐窗复现，区间 ms 级一致，导出 STK09_SANITY_BBLUE_DSAT_BSPACE__CARBSAR_COPY.txt） |

## 3. 6 对窗口表（真星历，最终运行 2026-12-27T03:25:50Z）

| # | 观测星（STK） | 目标（载具） | 星历覆盖 | 窗数 | 总时长 s | 计算耗时 ms | 导出 |
|---|---|---|---|---|---|---|---|
| B1-1 | DSAT_BSPACE | MIS_URUMQI_EPH0 | 00:00:00~00:15:00 | **0** | 0 | 68 | STK09_BMISSILE_DSAT_BSPACE__MISSILE_URUMQI.txt |
| B1-2 | A0176_BSPACE | MIS_URUMQI_EPH0 | 同上 | **0** | 0 | 34 | STK09_BMISSILE_A0176_BSPACE__MISSILE_URUMQI.txt |
| B1-3 | A0174_BSPACE | MIS_URUMQI_EPH0 | 同上 | **0** | 0 | 28 | STK09_BMISSILE_A0174_BSPACE__MISSILE_URUMQI.txt |
| B2-1 | DSAT_BSPACE | MIS_HONOLULU_EPH0 | 00:00:00~00:30:00 | **0** | 0 | 22 | STK09_BMISSILE_DSAT_BSPACE__MISSILE_HONOLULU.txt |
| B2-2 | A0176_BSPACE | MIS_HONOLULU_EPH0 | 同上 | **0** | 0 | 23 | STK09_BMISSILE_A0176_BSPACE__MISSILE_HONOLULU.txt |
| B2-3 | A0174_BSPACE | MIS_HONOLULU_EPH0 | 同上 | **0** | 0 | 27 | STK09_BMISSILE_A0174_BSPACE__MISSILE_HONOLULU.txt |

STK04 同 6 对（导弹对象为 Rocket 传播器、无星历数据）同为 0 窗——**窗数差 0，两侧同 0 由
"无数据"升级为"真实弹道下的几何判定"**。

## 4. 与我方侧对照

我方证据：results/our/STK03-B1-3sat-{req,resp}.json（M-URUMQI，00:00~00:15，D-SAT/A0176/A0174
全 0 窗）与 STK03-B2-3sat-{req,resp}.json（M-HONOLULU，00:00~00:30，全 0 窗）。本轮 6 对
窗数差全部为 0，无匹配窗需求（边界差 N/A），IoU=1.0。

同因验证（⑤ 单时刻判定，POST /api/v1/space/visibility-check，串行单次 30s 无重试，请求体
复用 B1 请求的卫星六根数与 P-SPACE 载荷真值 + 两弹道目标）：

| 时刻 (UTC) | 判定 | 证据 |
|---|---|---|
| 00:05:00 | 6 组合（3 星 × 2 弹）全部 `visible=false, firstFailedCondition=EARTH_BLOCK`；仰角 −44.82°~−66.88°，距离 9878~13830 km，角速率 ≤0.05°/s，太阳夹角 44.5°~87.6°（≥30 入带） | STK09-check-B-00-05-00-{req,resp}.json |
| 00:10:00 | 同上全部 EARTH_BLOCK；仰角 −52.19°~−62.03°，距离 11250~14000 km，太阳 58.5°~102.0° | STK09-check-B-00-10-00-{req,resp}.json |
| 00:26:00 | M-URUMQI 被拒：`导弹目标 M-URUMQI：仿真时刻不在弹道轨迹时间覆盖范围内`（覆盖 00:00~00:15 边界行为佐证） | STK09-check-B-00-26-00-{req,resp}.json |

## 5. 归因链（四级对照实验，排除法收敛）

### 5.1 太阳消融（stk09-ablate-sun.ps1）——排除 LOSSunExclusion

3 观测星 LOSSunExclusion Angle 30→0（回读 0），重算 6 对：**仍全 0 窗**（导出
STK09_ABLATE_NOSUN_*.txt 六件，summary stk09-ablate-summary.json）；随后回设 30（回读 30）。
同时转储 6 对原始 J2000 位置（stk09-ablate-pos.json，60s 网格）。

### 5.2 四约束逐级分解（stk09-ablate-all.ps1）——排除全部四约束

stage0=四约束全关（纯几何）→ stage1=+Range → stage2=+仰角 → stage3=+角速率 →
stage4=+太阳（=原配置）。3 观测星 × 2 弹全部 stage0~4 均 **0 窗**（导出
STK09_DECOMP_*_STAGE0..4.txt，summary stk09-decomp-summary.json 含全 30 行区间）。
**约束不是 0 窗原因**。同轮 A0176_BSPACE × MIS_COVCTRL 在 stage0 与 stage4 均出 **2 窗
2096.556s**（约束全开与全关同窗——该目标几何上不受四约束影响），约束恢复后回读原值。

### 5.3 正控目标与格式/采样矩阵（stk09-ctrl-stkext.ps1、stk09-matrix.ps1）——排除 StkExternal 机制

正控载具 MIS_COVCTRL = 官方样例 Covariance_Example.e 数据行原样、历元重标入场景周期
（scripts/stk09_ctrl_ephem.py；DP 校验 x=−6450.33924560369 km 与官方行 1 一致）。结果：

| 载具 | 格式/采样 | A0176_BSPACE stage0 窗数 | 结论 |
|---|---|---|---|
| MIS_COVCTRL | v4.3 米制 60s×361（官方样例） | **2 窗** 00:13:36.836~00:43:37.471、01:14:56.979~01:19:52.900 | **StkExternal 目标能出窗，机制可用** |
| MIS_COV_KM50 | 同数据 ÷1000（m→km），v5.0+DistanceUnit 60s | **2 窗**（与上逐位同区间） | **v5.0+DistanceUnit 头不破坏 ACCESS** |
| MIS_URUMQI_KM50 | v5.0+km 0.1s×9001（=正式 clean50） | 0 | — |
| MIS_URUMQI_M43 | 同数据 ×1000（km→m），v4.3 米制 0.1s | 0 | 文件格式/采样都不是原因 |
| MIS_URUMQI_KM60 | 同数据 60s 抽稀 16 行，v5.0+km | 0 | 采样密度不是原因 |

DSAT_BSPACE/A0174_BSPACE × MIS_COVCTRL = 0 窗（其轨道几何本就看不见该目标，与 A0176 形成组内
正负对照）。正控 A0176×MIS_COVCTRL 在 sun=30 与 sun=0 下同为 2 窗。

### 5.4 修正后的视线几何（唯一成立的原因：地球遮挡）

首版脚本 Geom-Sample 的遮挡分支有符号错误（把视线段最近点参数 t* 误用 o·u 的符号，导致
首版 probe earthBlocked 全 false——诚实登记，未据其下结论）。修正后重跑主运行并把
t* = −(o·u) 钳位到段内重算，两路独立结果一致（scripts/stk09_geom_corrected.py 用
stk09-ablate-pos.json 原始位置离线复算，输出 stk09-geom-corrected.json）：

| 对 | 遮挡样本 | 径向仰角 | 实际距离 km | 该高度组合最大可见距离 km | 实际/可见上限 |
|---|---|---|---|---|---|
| DSAT × URUMQI | 16/16 | −71.67~−45.60° | 8962~13084 | 3993~7130 | 1.60~3.27× |
| A0176 × URUMQI | 16/16 | −57.72~−52.33° | 10790~11472 | 3999~7137 | 1.60~2.83× |
| A0174 × URUMQI | 16/16 | −48.69~−44.23° | 9491~9885 | 4008~7146 | 1.38~2.40× |
| DSAT × HONOLULU | 31/31 | −71.67~−51.53° | 10475~14021 | 3993~9408 | 1.42~3.27× |
| A0176 × HONOLULU | 31/31 | −54.65~−38.25° | 7221~12736 | 3997~9406 | 1.20~2.69× |
| A0174 × HONOLULU | 31/31 | −58.70~−48.69° | 9641~13721 | 4001~9415 | 1.43~2.77× |

最大可见距离 = 两切线长之和 sqrt(r_obs²−Re²)+sqrt(r_tgt²−Re²)（r≈|位置|，Re=6378.137 km）。
视线段到地心最小距离全程 <6378 km（真穿过地球），径向仰角全程 <0°。**"轨迹窗口太短/
几何不覆盖皆可能"中的"几何不覆盖"成立且为唯一原因**：1150 km 高度观测星对 ≤2000 km 高度
导弹的可见距离上限 ~4000-9400 km，而实际距离全程 7221~14021 km。

## 6. 与既有登记的关系

- **BMISSILE（本项）**：两侧同 0 在真星历下成立，且归因从"证据力降级"升级为"双侧同因
  （EARTH_BLOCK）几何判定"，遗留关闭。
- **DCONE offset-0 6 对**：v9 已补强（仍 0 窗）；本轮正控进一步证明 StkExternal 机制可用，
  其 0 窗同样为真实几何判定（DCONE 仰角带 11°~31° 对应的临界几何，见 STK07-offset-compare.md §4，
  测量值不变，无需改写）。
- **DCONE T500**：STK07 §4 的"STK 侧整窗判带外"依据的实测天底角 58.47°~58.89°（>59° 带内
  等价仰角 >31°）不变；本轮正控证明机制可用后，该测量仍为有效归因（仰角实测出带）。
- 手动对比包 manual-comparison/ 中 6 个 BMISSILE 键的 .stk.txt 已替换为本轮真星历导出
  （窗数仍为 0，头部 RunVersion/CarrierObject/TargetEphem 更新），旧 STK04 版保留为
  .stk.rocket.txt 备查；README 对应行加注。

## 7. 诚实性登记

1. 首版 probe 遮挡分支符号错误：已修正重跑（主运行最终版含修正），并以独立 Python 离线
   复算（scripts/stk09_geom_corrected.py，输入为原始位置转储）交叉验证；未依据错误输出下
   任何结论。
2. 消融/分解/矩阵实验对观测星约束做了**内存内**修改（每次运行后回读恢复原值并留痕
   ABLATE/RESTORE/RESTORED 行）；场景从未保存，磁盘对象保持 30° 原值。
3. 运行日志 stk09-*.log 留在工作区未入库（.gitignore），关键数值全部转抄至入库 JSON/导出。
4. MIS_COVCTRL/COV_KM50/M43/KM60 为诊断专用合成载具（官方样例数据行原样或 ÷/×1000、
   60s 抽稀），只用于机制正控与变量分离，不进入任何对比数值。

## 8. 本轮产物清单

- 主运行：`results/stk/stk09-run-bmissile.ps1`、`STK09_BMISSILE_*.txt` 六件、
  `STK09_SANITY_BBLUE_DSAT_BSPACE__CARBSAR_COPY.txt`、`stk09-bmissile-summary.json`、
  `stk09-geom-probe.json`（修正后）、`missile-urumqi-clean50.e`、`scripts/stk09_clean_ephem.py`
- 太阳消融：`stk09-ablate-sun.ps1`、`STK09_ABLATE_NOSUN_*.txt` 六件、
  `stk09-ablate-summary.json`、`stk09-ablate-pos.json`
- 四约束分解：`stk09-ablate-all.ps1`、`STK09_DECOMP_*_STAGE0..4.txt` 三十二件、
  `stk09-decomp-summary.json`、`stk09-decomp-pos.json`
- 正控与矩阵：`stk09-ctrl-stkext.ps1`、`stk09-matrix.ps1`、`STK09_CTRL_STKEXT_*.txt` 五件、
  `STK09_CTRL_SUNABLATE_DSAT_BSPACE__CARBSAR_COPY.txt`、`stk09-ctrl-summary.json`、
  `stk09-matrix-summary.json`、`ctrl-covariance-relabel.e`、`ctrl-covariance-km50.e`、
  `missile-urumqi-m43.e`、`missile-urumqi-km60.e`、`scripts/stk09_ctrl_ephem.py`、
  `scripts/stk09_matrix_ephem.py`
- 归因复算：`scripts/stk09_geom_corrected.py`、`stk09-geom-corrected.json`
- 我方侧：`results/our/STK09-check-B-00-{05,10}-00-{req,resp}.json`、
  `results/our/STK09-check-B-00-26-00-{req,resp}.json`（含覆盖边界拒绝响应）
- 文档：本文档；测试报告.md §9.3；对比明细.md BMISSILE 六节；manual-comparison/ 包六键替换
