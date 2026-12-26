# STK07 ⑥偏移维对照：M-HONOLULU T+500s 移位 .e × A0176_DCONE（2026-12-27）

关闭 STK05 测试报告 §8.2 待补#1（D-offset：软件 honolulu T+500 一窗 177 s 无 STK 对照）。
本文件全部数值来自本轮真实运行产物，引用文件逐项列出。

## 1. 对照口径

| 项 | 软件侧（⑥ /api/orbit/visibility/search） | STK 侧（COM，stk-save/scenario-2-ground.sc 加载不改） |
|---|---|---|
| 目标轨迹 | beijing_to_honolulu.csv（弹道 CSV，ECI J2000） | missile-honolulu-t500-clean50.e（同一弹道 CSV 的 ECI 列，头部 stk.v.5.0 + DistanceUnit Kilometers，数据行与 STK03 版逐行相同） |
| 发射偏移 | T+500（发射 2026-12-22T00:08:20Z，best.offsetSecond=500） | .e ScenarioEpoch 移位 +500 s → 22 Dec 2026 00:08:20.000000，时间列 0..1800 不变（绝对时间覆盖 00:08:20~00:38:20，与"时间列 +500、历元不变"严格等价） |
| 观测星 | A0176（六根数 KEPLER_6，J2 RK4 OREKIT） | A0176_DCONE（同一六根数，J2Perturbation，Step 60 s，约束随场景载入） |
| 约束 | 环形锥天底角 [59,79]°、太阳回避 45°（⑥回显 innerCone59/outerCone79/sun45/max0） | ElevationAngle [11,31]°（elev=90°−θ 换算）+ LOSSunExclusion 45° |
| 结果 | **1 窗**：2026-12-22 00:33:14.000 ~ 00:36:11.000，177.0 s，178 点（1 s 采样） | **0 窗**（Windows=0，TotalSec=0，ComputeMs=21，`results/stk/STK07_DCONE_T500.txt`） |

软件侧证据：`results/our/STK07-D-honolulu-t500-req.json`（与 `STK03-D-honolulu-req.json` 同参请求体，
startOffsetSec=−500/stepSizeSec=100/numCalculations=11/targetSampleStepSec=1.0，3 星同参）、
`results/our/STK07-D-honolulu-t500-resp.json`（HTTP 200，14.0 s）。复跑结果与 STK03 源响应
`STK03-D-honolulu-resp.json` 逐位一致：best.offsetSecond=500、launchTimeUtc=2026/12/22 00:08:20.000、
A0176 弧段 00:33:14.000~00:36:11.000（177.0 s、178 点），其余 10 偏移×3 星全 0 点——**⑥ 链路可复现**。

## 2. STK 侧星历装载的修复过程（本轮最大发现）

v1~v8 六轮失败、第九轮成功的完整证据链（日志均在 `results/stk/`）：

| 轮 | 方法 | 结果 | 教训/发现 |
|---|---|---|---|
| v1（stk07-run-t500.log） | 按stk04-run-sc2.ps1 模板：Missile 对象 SetTrajectoryType(6)+Filename+Propagate | Access 0 窗（事后证明无效） | — |
| 裸星检验（stk07-probe-bare.log） | 新建无约束裸卫星 × 导弹对象 | **0 窗且 DP J2000 全空**——导弹对象自始至终无星历数据，v1 的 0 窗是"无数据"而非几何判定 | 决定性排除实验 |
| 可用性诊断（stk07-diag-avail.log） | offset-0 导弹（as-loaded 与显式 REPROP 后）DP | 全空——含 offset-0，说明问题在星历装载方法而非移位 | — |
| .mi 检查（results/stk/build/MISSILE_URUMQI.mi） | 读保存的对象定义 | `BEGIN Rocket`（LaunchTime/ImpactTime 内置弹道模型）——**STK03 场景里导弹对象保存的传播器是 Rocket，.e 从未被持久化** | 上游 STK03/04/05 的导弹目标从未真正装载弹道 CSV 星历 |
| v2（stk07-run-t500-v2.log） | 加载后重设 Filename+Propagate | 仍无数据 | — |
| v3/v4（stk07-run-t500-v3.log） | 卫星对象 SetPropagatorType(6) + **Marshal cast** IAgVePropagatorStkExternal | Filename 可 set/get 但 StartTime 赋值抛"找不到成员"——cast 不做 QueryInterface，接口错位 | 弃用 interop cast |
| v5（stk07-run-t500-v5.log） | Connect `SetState Trajectory StkExternal Filename ...` 与 `Import ... Ephemeris` | 全部 Command has failed | — |
| 传播器身份诊断（stk07-diag-prop.log） | 动态派发（无 cast）+ `$p \| Get-Member` + **装载 STK 官方样例 Covariance_Example.e** | **官方样例装载成功且 DP J2000 首点与样例逐位一致**（x=-6450.33924560369）——装载方法正确，问题在 .e 文件本身 | 方法基线建立 |
| v8（stk07-run-t500-v8.log） | 干净版 stk.v.4.3（去掉 DistanceUnit 行与 # 注释行，`scripts/stk07_clean_ephem.py`） | 装载成功但 **单位按米解析**（-4355 km 显示为 -4.3557 km）——stk.v.4.3 无 DistanceUnit 行时默认米；官方样例数据本就是米所以 v7 碰巧一致 | 单位陷阱 |
| **v9（stk07-run-t500-v9.log）** | **stk.v.5.0 + DistanceUnit Kilometers**（数据行不变），卫星对象承载 | **装载成功 + 单位校验通过**（DP 首点 x=-4355.672929 km 与 .e 行 1 逐位一致） | 最终方法 |

最终方法（v9）：目标以**卫星对象**承载同一份弹道 .e（STK Access 对目标类型的几何处理相同，
仅对象标签不同；卫星 StkExternal 路径在本场景有 CARBSAR_COPY 先例）。offset-0 sanity
（A0176_DCONE × MIS_HONOLULU_EPH0，同法装载 missile-honolulu-clean50.e）= **0 窗**，
与 STK04 基线一致。

**上游影响登记（不改已有章节，供后续复跑参考）**：STK03/04/05 的 12 对导弹目标 Access
（BMISSILE 6 + DCONE 6）在目标无数据状态下算得 0 窗，其"STK 侧几何确认不可见"的证据力
降级为"两侧结果同为 0，但 STK 侧目标轨迹未按弹道 CSV 建立"。本轮 v9 在**真星历**下复算
DCONE offset-0 对仍为 0 窗，DCONE 组"两侧同 0"结论反而得到补强；BMISSILE 6 对建议后续
按 v9 方法复跑补强（不在本事项范围，登记至 §遗留）。

## 3. 窗数与边界差

| 指标 | 值 |
|---|---|
| 软件窗数 | 1（A0176×M-HONOLULU，T+500：00:33:14~00:36:11，177.0 s） |
| STK 窗数 | 0（Windows=0，TotalSec=0） |
| 1:1 匹配窗 | 0 —— 边界差 **N/A（无匹配窗可配）** |
| 窗数差 | 软件 − STK = **1 − 0 = 1** |
| STK 计算耗时 | 21 ms（v9 主对），offset-0 sanity 0 窗 |

## 4. 边界差归因（几何级实测，非推断）

软件窗是**贴环形锥内边界的临界窗**。两侧同点视线几何（同一弹道目标，差全部来自观测星
轨道传播：软件 KEPLER_6 J2 RK4/OREKIT vs STK J2Perturbation Step 60 s）：

| 时刻（UTC） | 软件天底角 α（⑤ 实测，results/our/STK07-check-T500-*） | STK 天底角 θ（DP J2000 实测，stk07-geom-probe.json） | 差（软件−STK） |
|---|---|---|---|
| 00:33:20 | 59.0545° | 58.5511° | +0.5034° |
| 00:34:00 | 59.2975° | 58.7904° | +0.5071° |
| 00:34:32 | 59.3955° | 58.8892° | +0.5063° |
| 00:35:30 | 59.3096° | 58.8159° | +0.4937° |
| 00:36:05 | 59.0611° | 58.5837° | +0.4774° |

- 软件侧：α=59.05°~59.40°，≥59° → **整窗判带内**（贴 59° 内边界，出带余量仅 0~0.40°）。
- STK 侧：θ=58.47°~58.89°（9 点，含窗端点 00:33:14=58.5053°、00:36:11=58.5276°），全部 <59°
  （等价仰角 >31° 上限）→ **整窗判带外**，距带界 0.11°~0.53°。
- 两侧几何差**系统性 +0.48°~+0.51°**（非噪声），方向恒定——软件传播下 A0176 视线更靠近星下点
  方向 0.5°。该差与既有登记 D-prop（B 组 J2 RK4 vs J2Perturbation 边界差 6.6 s 量级、垂线偏差
  ≤0.19°）同一族：**传播模型差×贴边界窗**。软件窗的出带余量（0~0.4°）小于两侧传播差（~0.5°），
  整窗归属随传播模型翻转——窗数差 1 vs 0 与几何差方向完全自洽，**归因闭环**。
- ⑤ 单点判定佐证：软件 5 点 visible=true、firstFailedCondition=null（几何开放载荷），
  `results/our/STK07-check-T500-003320/003400/003432/003530/003605-{req,resp}.json`。

## 5. 结论

1. **⑥偏移维对照关闭**：软件 T+500 的 177 s 窗（A0176）在 STK 同参约束下不存在——
   窗数差 1 vs 0，边界差无匹配窗（N/A），差异由"贴边界窗 + 0.5° 系统传播差"完整解释，
   与 STK05 报告 §4.3 D-prop/D-cone 登记一致。⑥软件链路本身可复现（复跑逐位一致）。
2. **STK 侧弹道目标装载方法重建**（v9）：stk.v.5.0+DistanceUnit Kilometers 的 .e +
   卫星对象承载 + DP 单位校验——后续任何弹道 STK 对照必须沿用此方法与单位校验。
3. **上游登记**：STK03/04/05 导弹对 STK 侧"0 窗"未含有效弹道星历；DCONE offset-0 组
   经 v9 真星历复算仍 0 窗（补强）；BMISSILE 6 对待 v9 方法复跑（遗留）。

## 6. 本轮产物清单

- `results/stk/STK07_DCONE_T500.txt`（主对导出，v9，Windows=0）
- `results/stk/missile-honolulu-t500.e`（v1 移位版，stk.v.4.3 头，保留作过程证据）
- `results/stk/missile-honolulu-clean50.e`、`missile-honolulu-t500-clean50.e`（v9 采用，stk.v.5.0）
- `results/stk/missile-honolulu-clean.e`、`missile-honolulu-t500-clean.e`（v8 变体 X，保留作单位陷阱证据）
- `results/stk/stk07-t500-summary.json`、`stk07-geom-probe.json`（汇总与几何探针）
- `results/stk/stk07-run-t500.ps1`（v1）及 `stk07-run-t500-v2/v3/v5/v6/v8/v9.ps1`、
  `stk07-probe-bare.ps1`、`stk07-probe-geom.ps1`、`stk07-diag-avail.ps1`、`stk07-diag-prop.ps1`
  （诊断链脚本均已入库）；运行日志 `results/stk/stk07-*.log` 因仓库 `.gitignore`
  （`verification/**/*.log`）未入库，留在工作区，其关键数值已全部转抄至
  `stk07-t500-summary.json`、`stk07-geom-probe.json`、`STK07_DCONE_T500.txt` 与本文档
- `results/our/STK07-D-honolulu-t500-{req,resp}.json`（软件复跑）、
  `results/our/STK07-check-T500-*-req/resp.json`（⑤几何采样 5 对）、
  `STK07-plan-smoke-{req,json}`、`STK07-plan-smoke-empty-slot{,-req}.json`（④冒烟，
  见 STK07-plan-smoke 说明与测试报告 §STK07 节）
- 脚本：`scripts/stk07_shift_ephem.py`（+500s 移位）、`scripts/stk07_clean_ephem.py`（头部格式修正）
