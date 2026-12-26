# 手动对比包（STK08，2026-12-27 交付）

把 STK 交叉验证的既有证据拆成**逐对三件套**，供在 STK 11 中人工逐窗复验。本目录 91 个 pair-key × 3 文件（273 个数据文件）+ 本 README，全部由 `scripts/stk08_build_manual_pack.py`（`python -I`，stdlib，确定性，两轮运行逐字节一致）从已入库的真实证据文件生成，未做任何手工改动或数值重算。

key 规范：取 `对比数据.csv` 的“对ID”列（目录内唯一），经“STK导出文件”列与 `results/stk/STK04_*.txt` **一一对应**（90 对）；另补 STK07 产出的 DCONE_T500 对 （stk.txt 复制自 `results/stk/STK07_DCONE_T500.txt`），合计 91 键。chain 2 行不进包，见 §2 末尾说明。

## ① 交付索引

### STK 场景文件与加载注意

| 场景 | 文件 | 周期(UTC) | 覆盖组 |
|---|---|---|---|
| scenario-1（空间域） | `results/stk/stk-save/scenario-1-space.sc` | 2026-12-27 00:00:00 ~ 2026-12-28 00:00:00 | A1 / A2 / C |
| scenario-2（弹道域） | `results/stk/stk-save/scenario-2-ground.sc` | 2026-12-22 00:00:00 ~ 2026-12-22 02:00:00 | B（MISSILE/蓝方星/地面点）/ D（DCONE，含 T500） |

**加载注意（必读）**：STK 11 为**分体保存**——`.sc` 仅含场景级定义，对象定义在同名目录伴随文件（`.sa`/`.sa3`/`.f`/`.mi` 等，两场景共 86 个文件 + `Catalog/` 子目录，同存于 `results/stk/stk-save/`）。Load 指向 `.sc` 前必须保证**整目录完整在位**，不得单独复制 `.sc`；STK04/STK07 惯例为**只加载不保存**（scenario-manifest.json bundles.loadNote、测试报告.md §1）。

### 输入 / 结果数据位置

| 内容 | 位置 |
|---|---|
| pair 源表（92 行） | `对比数据.csv` |
| 软件侧请求/响应（本包 .our.json 的抽取源） | `results/our/STK03-*.json`；DCONE_T500 为 `results/our/STK07-D-honolulu-t500-req.json` 与 `results/our/STK07-D-honolulu-t500-resp.json` |
| STK 侧区间导出（本包 .stk.txt 的复制源） | `results/stk/STK04_*.txt`（90 文件）；DCONE_T500 为 `results/stk/STK07_DCONE_T500.txt` |
| A/C 组对象 TLE（STK 场景与软件目录同一份） | `results/stk/tle/*.tle`（本包使用 5 观测星 + 10 目标，另含 2 个 STK03 过程文件 num-test/plain2） |
| 目录快照（A1 目录约束 payloadJson / 站坐标） | `catalog/satellites-all.json`、`catalog/stk03-stations.json` |
| 场景对象清单 / 各组约束口径 | `results/stk/scenario-manifest.json`；运行时回读 `results/stk/stk04-constraints-sc1.json`、`results/stk/stk04-constraints-sc2.json` |
| 逐对对比明细（窗级判定） | `对比明细.md`（每键一节 `### <key>`） |
| 全量统计与归因 | `对比数据.csv`、`测试报告.md`、`STK07-offset-compare.md`、`results/stk/约束偏差.md` |

## ② pair 对应关系总表（91 行）

每个 key 的三件套：`<key>.our.json`（软件窗，取自 STK03/STK07 响应该对数据）、`<key>.stk.txt`（STK 区间，逐字节复制）、`<key>.inputs.json`（两侧共同输入）。

| # | key | 组 | 软件（观测星 × 目标） | STK（观测星 × 目标） | 软件窗数 | STK窗数(移位后) | IoU |
|---|---|---|---|---|---|---|---|
| 1 | `A1-2` | A1 | sat1 OBJECT B × 2 | OB_B_A1 × TGT_ELECTRON_KICK_STAGE_R_B_2 | 0 | 0 | 1.0 |
| 2 | `A1-151` | A1 | sat1 OBJECT B × 151 | OB_B_A1 × TGT_SOYUZ_MS_29_151 | 0 | 0 | 1.0 |
| 3 | `A1-4436` | A1 | sat1 OBJECT B × 4436 | OB_B_A1 × TGT_COSMOS_970_DEB_4436 | 3 | 10 | 0.3099 |
| 4 | `A1-4447` | A1 | sat1 OBJECT B × 4447 | OB_B_A1 × TGT_COSMOS_970_DEB_4447 | 0 | 0 | 1.0 |
| 5 | `A1-10539` | A1 | sat1 OBJECT B × 10539 | OB_B_A1 × TGT_ONEWEB_0552_10539 | 5 | 12 | 0.4685 |
| 6 | `A1-2397` | A1 | sat1 OBJECT B × 2397 | OB_B_A1 × TGT_CARBSAR_2397 | 0 | 0 | 1.0 |
| 7 | `A1-8639` | A1 | sat1 OBJECT B × 8639 | OB_B_A1 × TGT_AAC_AIS_SAT3_8639 | 0 | 0 | 1.0 |
| 8 | `A1-10019` | A1 | sat1 OBJECT B × 10019 | OB_B_A1 × TGT_AAC_HSI_SAT2_10019 | 0 | 0 | 1.0 |
| 9 | `A1-1209` | A1 | sat1 OBJECT B × 1209 | OB_B_A1 × TGT_COSMOS_2609_1209 | 0 | 0 | 1.0 |
| 10 | `A1-1210` | A1 | sat1 OBJECT B × 1210 | OB_B_A1 × TGT_SL_4_R_B_1210 | 0 | 0 | 1.0 |
| 11 | `A2-sat1-2` | A2 | sat1 OB_B_A2 × 2 | OB_B_A2 × TGT_ELECTRON_KICK_STAGE_R_B_2 | 25 | 25 | 0.9976 |
| 12 | `A2-sat1-151` | A2 | sat1 OB_B_A2 × 151 | OB_B_A2 × TGT_SOYUZ_MS_29_151 | 16 | 16 | 0.9992 |
| 13 | `A2-sat1-4436` | A2 | sat1 OB_B_A2 × 4436 | OB_B_A2 × TGT_COSMOS_970_DEB_4436 | 38 | 38 | 0.9979 |
| 14 | `A2-sat1-4447` | A2 | sat1 OB_B_A2 × 4447 | OB_B_A2 × TGT_COSMOS_970_DEB_4447 | 3 | 3 | 0.9997 |
| 15 | `A2-sat1-10539` | A2 | sat1 OB_B_A2 × 10539 | OB_B_A2 × TGT_ONEWEB_0552_10539 | 37 | 37 | 0.9977 |
| 16 | `A2-sat1-2397` | A2 | sat1 OB_B_A2 × 2397 | OB_B_A2 × TGT_CARBSAR_2397 | 15 | 15 | 0.9972 |
| 17 | `A2-sat1-8639` | A2 | sat1 OB_B_A2 × 8639 | OB_B_A2 × TGT_AAC_AIS_SAT3_8639 | 4 | 4 | 0.9987 |
| 18 | `A2-sat1-10019` | A2 | sat1 OB_B_A2 × 10019 | OB_B_A2 × TGT_AAC_HSI_SAT2_10019 | 13 | 13 | 0.9978 |
| 19 | `A2-sat1-1209` | A2 | sat1 OB_B_A2 × 1209 | OB_B_A2 × TGT_COSMOS_2609_1209 | 7 | 7 | 0.9975 |
| 20 | `A2-sat1-1210` | A2 | sat1 OB_B_A2 × 1210 | OB_B_A2 × TGT_SL_4_R_B_1210 | 19 | 19 | 0.9975 |
| 21 | `A2-sat2-2` | A2 | sat2 OB_A_A2 × 2 | OB_A_A2 × TGT_ELECTRON_KICK_STAGE_R_B_2 | 0 | 0 | 1.0 |
| 22 | `A2-sat2-151` | A2 | sat2 OB_A_A2 × 151 | OB_A_A2 × TGT_SOYUZ_MS_29_151 | 8 | 8 | 0.9989 |
| 23 | `A2-sat2-4436` | A2 | sat2 OB_A_A2 × 4436 | OB_A_A2 × TGT_COSMOS_970_DEB_4436 | 35 | 36 | 0.997 |
| 24 | `A2-sat2-4447` | A2 | sat2 OB_A_A2 × 4447 | OB_A_A2 × TGT_COSMOS_970_DEB_4447 | 4 | 4 | 0.9995 |
| 25 | `A2-sat2-10539` | A2 | sat2 OB_A_A2 × 10539 | OB_A_A2 × TGT_ONEWEB_0552_10539 | 42 | 42 | 0.9973 |
| 26 | `A2-sat2-2397` | A2 | sat2 OB_A_A2 × 2397 | OB_A_A2 × TGT_CARBSAR_2397 | 33 | 34 | 0.9954 |
| 27 | `A2-sat2-8639` | A2 | sat2 OB_A_A2 × 8639 | OB_A_A2 × TGT_AAC_AIS_SAT3_8639 | 0 | 0 | 1.0 |
| 28 | `A2-sat2-10019` | A2 | sat2 OB_A_A2 × 10019 | OB_A_A2 × TGT_AAC_HSI_SAT2_10019 | 19 | 19 | 0.9976 |
| 29 | `A2-sat2-1209` | A2 | sat2 OB_A_A2 × 1209 | OB_A_A2 × TGT_COSMOS_2609_1209 | 0 | 0 | 1.0 |
| 30 | `A2-sat2-1210` | A2 | sat2 OB_A_A2 × 1210 | OB_A_A2 × TGT_SL_4_R_B_1210 | 0 | 0 | 1.0 |
| 31 | `A2-sat3-2` | A2 | sat3 CZ8A_RB_A2 × 2 | CZ8A_RB_A2 × TGT_ELECTRON_KICK_STAGE_R_B_2 | 14 | 14 | 0.998 |
| 32 | `A2-sat3-151` | A2 | sat3 CZ8A_RB_A2 × 151 | CZ8A_RB_A2 × TGT_SOYUZ_MS_29_151 | 14 | 14 | 0.9978 |
| 33 | `A2-sat3-4436` | A2 | sat3 CZ8A_RB_A2 × 4436 | CZ8A_RB_A2 × TGT_COSMOS_970_DEB_4436 | 0 | 0 | 1.0 |
| 34 | `A2-sat3-4447` | A2 | sat3 CZ8A_RB_A2 × 4447 | CZ8A_RB_A2 × TGT_COSMOS_970_DEB_4447 | 47 | 47 | 0.998 |
| 35 | `A2-sat3-10539` | A2 | sat3 CZ8A_RB_A2 × 10539 | CZ8A_RB_A2 × TGT_ONEWEB_0552_10539 | 7 | 7 | 0.9998 |
| 36 | `A2-sat3-2397` | A2 | sat3 CZ8A_RB_A2 × 2397 | CZ8A_RB_A2 × TGT_CARBSAR_2397 | 50 | 50 | 0.997 |
| 37 | `A2-sat3-8639` | A2 | sat3 CZ8A_RB_A2 × 8639 | CZ8A_RB_A2 × TGT_AAC_AIS_SAT3_8639 | 46 | 48 | 0.9969 |
| 38 | `A2-sat3-10019` | A2 | sat3 CZ8A_RB_A2 × 10019 | CZ8A_RB_A2 × TGT_AAC_HSI_SAT2_10019 | 14 | 14 | 0.999 |
| 39 | `A2-sat3-1209` | A2 | sat3 CZ8A_RB_A2 × 1209 | CZ8A_RB_A2 × TGT_COSMOS_2609_1209 | 16 | 16 | 0.9989 |
| 40 | `A2-sat3-1210` | A2 | sat3 CZ8A_RB_A2 × 1210 | CZ8A_RB_A2 × TGT_SL_4_R_B_1210 | 14 | 14 | 0.999 |
| 41 | `A2-sat5-2` | A2 | sat5 OB_H_A2 × 2 | OB_H_A2 × TGT_ELECTRON_KICK_STAGE_R_B_2 | 18 | 18 | 0.9988 |
| 42 | `A2-sat5-151` | A2 | sat5 OB_H_A2 × 151 | OB_H_A2 × TGT_SOYUZ_MS_29_151 | 18 | 18 | 0.9979 |
| 43 | `A2-sat5-4436` | A2 | sat5 OB_H_A2 × 4436 | OB_H_A2 × TGT_COSMOS_970_DEB_4436 | 13 | 13 | 0.9982 |
| 44 | `A2-sat5-4447` | A2 | sat5 OB_H_A2 × 4447 | OB_H_A2 × TGT_COSMOS_970_DEB_4447 | 30 | 30 | 0.9986 |
| 45 | `A2-sat5-10539` | A2 | sat5 OB_H_A2 × 10539 | OB_H_A2 × TGT_ONEWEB_0552_10539 | 9 | 9 | 0.9972 |
| 46 | `A2-sat5-2397` | A2 | sat5 OB_H_A2 × 2397 | OB_H_A2 × TGT_CARBSAR_2397 | 45 | 45 | 0.9949 |
| 47 | `A2-sat5-8639` | A2 | sat5 OB_H_A2 × 8639 | OB_H_A2 × TGT_AAC_AIS_SAT3_8639 | 47 | 47 | 0.9958 |
| 48 | `A2-sat5-10019` | A2 | sat5 OB_H_A2 × 10019 | OB_H_A2 × TGT_AAC_HSI_SAT2_10019 | 16 | 16 | 0.9982 |
| 49 | `A2-sat5-1209` | A2 | sat5 OB_H_A2 × 1209 | OB_H_A2 × TGT_COSMOS_2609_1209 | 13 | 13 | 0.9986 |
| 50 | `A2-sat5-1210` | A2 | sat5 OB_H_A2 × 1210 | OB_H_A2 × TGT_SL_4_R_B_1210 | 8 | 8 | 0.9988 |
| 51 | `A2-sat6-2` | A2 | sat6 OB_G_A2 × 2 | OB_G_A2 × TGT_ELECTRON_KICK_STAGE_R_B_2 | 18 | 18 | 0.9987 |
| 52 | `A2-sat6-151` | A2 | sat6 OB_G_A2 × 151 | OB_G_A2 × TGT_SOYUZ_MS_29_151 | 18 | 18 | 0.9961 |
| 53 | `A2-sat6-4436` | A2 | sat6 OB_G_A2 × 4436 | OB_G_A2 × TGT_COSMOS_970_DEB_4436 | 37 | 37 | 0.999 |
| 54 | `A2-sat6-4447` | A2 | sat6 OB_G_A2 × 4447 | OB_G_A2 × TGT_COSMOS_970_DEB_4447 | 17 | 17 | 0.9979 |
| 55 | `A2-sat6-10539` | A2 | sat6 OB_G_A2 × 10539 | OB_G_A2 × TGT_ONEWEB_0552_10539 | 0 | 0 | 1.0 |
| 56 | `A2-sat6-2397` | A2 | sat6 OB_G_A2 × 2397 | OB_G_A2 × TGT_CARBSAR_2397 | 46 | 46 | 0.994 |
| 57 | `A2-sat6-8639` | A2 | sat6 OB_G_A2 × 8639 | OB_G_A2 × TGT_AAC_AIS_SAT3_8639 | 48 | 48 | 0.9965 |
| 58 | `A2-sat6-10019` | A2 | sat6 OB_G_A2 × 10019 | OB_G_A2 × TGT_AAC_HSI_SAT2_10019 | 13 | 13 | 0.9985 |
| 59 | `A2-sat6-1209` | A2 | sat6 OB_G_A2 × 1209 | OB_G_A2 × TGT_COSMOS_2609_1209 | 10 | 10 | 0.9985 |
| 60 | `A2-sat6-1210` | A2 | sat6 OB_G_A2 × 1210 | OB_G_A2 × TGT_SL_4_R_B_1210 | 11 | 11 | 0.9986 |
| 61 | `C-1-ST-CN-001` | C | OBJECT B(id1) × ST-CN-001 | OB_B_A2 × ST_KASHI | 4 | 4 | 0.998 |
| 62 | `C-1-ST-CN-002` | C | OBJECT B(id1) × ST-CN-002 | OB_B_A2 × ST_TAIYUAN | 4 | 4 | 0.9975 |
| 63 | `C-1-ST-CN-003` | C | OBJECT B(id1) × ST-CN-003 | OB_B_A2 × ST_XIAN | 5 | 5 | 0.9959 |
| 64 | `C-1-ST-CN-007` | C | OBJECT B(id1) × ST-CN-007 | OB_B_A2 × ST_SANYA | 3 | 3 | 0.9968 |
| 65 | `C-3-ST-CN-001` | C | CZ-8A R/B(id3) × ST-CN-001 | CZ8A_RB_A2 × ST_KASHI | 7 | 7 | 0.9978 |
| 66 | `C-3-ST-CN-002` | C | CZ-8A R/B(id3) × ST-CN-002 | CZ8A_RB_A2 × ST_TAIYUAN | 7 | 7 | 0.998 |
| 67 | `C-3-ST-CN-003` | C | CZ-8A R/B(id3) × ST-CN-003 | CZ8A_RB_A2 × ST_XIAN | 8 | 8 | 0.998 |
| 68 | `C-3-ST-CN-007` | C | CZ-8A R/B(id3) × ST-CN-007 | CZ8A_RB_A2 × ST_SANYA | 6 | 6 | 0.9973 |
| 69 | `C-5-ST-CN-001` | C | OBJECT H(id5) × ST-CN-001 | OB_H_A2 × ST_KASHI | 6 | 6 | 0.9982 |
| 70 | `C-5-ST-CN-002` | C | OBJECT H(id5) × ST-CN-002 | OB_H_A2 × ST_TAIYUAN | 7 | 7 | 0.9977 |
| 71 | `C-5-ST-CN-003` | C | OBJECT H(id5) × ST-CN-003 | OB_H_A2 × ST_XIAN | 7 | 7 | 0.9982 |
| 72 | `C-5-ST-CN-007` | C | OBJECT H(id5) × ST-CN-007 | OB_H_A2 × ST_SANYA | 5 | 5 | 0.9985 |
| 73 | `B-MISSILE_URUMQI-D-SAT` | BMISSILE | D-SAT × M-URUMQI | DSAT_BSPACE × MISSILE_URUMQI（STK09 复跑后结果） | 0 | 0 | 1.0 |
| 74 | `B-MISSILE_URUMQI-A0176` | BMISSILE | A0176 × M-URUMQI | A0176_BSPACE × MISSILE_URUMQI（STK09 复跑后结果） | 0 | 0 | 1.0 |
| 75 | `B-MISSILE_URUMQI-A0174` | BMISSILE | A0174 × M-URUMQI | A0174_BSPACE × MISSILE_URUMQI（STK09 复跑后结果） | 0 | 0 | 1.0 |
| 76 | `B-MISSILE_HONOLULU-D-SAT` | BMISSILE | D-SAT × M-HONOLULU | DSAT_BSPACE × MISSILE_HONOLULU（STK09 复跑后结果） | 0 | 0 | 1.0 |
| 77 | `B-MISSILE_HONOLULU-A0176` | BMISSILE | A0176 × M-HONOLULU | A0176_BSPACE × MISSILE_HONOLULU（STK09 复跑后结果） | 0 | 0 | 1.0 |
| 78 | `B-MISSILE_HONOLULU-A0174` | BMISSILE | A0174 × M-HONOLULU | A0174_BSPACE × MISSILE_HONOLULU（STK09 复跑后结果） | 0 | 0 | 1.0 |
| 79 | `B-blue-D-SAT` | BBLUE | D-SAT × BLUE-2397(CARBSAR) | DSAT_BSPACE × CARBSAR_COPY | 7 | 5 | 0.9881 |
| 80 | `B-gnd-D-SAT` | BGPOINT | D-SAT × G-URUMQI | DSAT_BGROUND × G_URUMQI | 1 | 1 | 0.9137 |
| 81 | `B-blue-A0176` | BBLUE | A0176 × BLUE-2397(CARBSAR) | A0176_BSPACE × CARBSAR_COPY | 0 | 0 | 1.0 |
| 82 | `B-gnd-A0176` | BGPOINT | A0176 × G-URUMQI | A0176_BGROUND × G_URUMQI | 0 | 0 | 1.0 |
| 83 | `B-blue-A0174` | BBLUE | A0174 × BLUE-2397(CARBSAR) | A0174_BSPACE × CARBSAR_COPY | 0 | 0 | 1.0 |
| 84 | `B-gnd-A0174` | BGPOINT | A0174 × G-URUMQI | A0174_BGROUND × G_URUMQI | 0 | 0 | 1.0 |
| 85 | `D-DSAT-MISSILE_URUMQI` | DCONE | D-SAT × M-URUMQI | DSAT_DCONE × MISSILE_URUMQI | 0 | 0 | 1.0 |
| 86 | `D-A0176-MISSILE_URUMQI` | DCONE | A0176 × M-URUMQI | A0176_DCONE × MISSILE_URUMQI | 0 | 0 | 1.0 |
| 87 | `D-A0174-MISSILE_URUMQI` | DCONE | A0174 × M-URUMQI | A0174_DCONE × MISSILE_URUMQI | 0 | 0 | 1.0 |
| 88 | `D-DSAT-MISSILE_HONOLULU` | DCONE | D-SAT × M-HONOLULU | DSAT_DCONE × MISSILE_HONOLULU | 0 | 0 | 1.0 |
| 89 | `D-A0176-MISSILE_HONOLULU` | DCONE | A0176 × M-HONOLULU | A0176_DCONE × MISSILE_HONOLULU | 0 | 0 | 1.0 |
| 90 | `D-A0174-MISSILE_HONOLULU` | DCONE | A0174 × M-HONOLULU | A0174_DCONE × MISSILE_HONOLULU | 0 | 0 | 1.0 |
| 91 | `DCONE_T500` | DCONE(T500) | A0176 × M-HONOLULU | A0176_DCONE × MIS_HONOLULU_T500_EPH | 1 | 0 | N/A |

**chain 2 行不进包**：`chain-W`、`chain-W2` 的 STK 侧是“STK04 A2 导出区间 ∩ 覆盖窗 W”的**后处理结果**（对比数据.csv 备注“无新增 STK 计算”），无专属 STK04 文件，故不在“key ↔ STK04 文件一一对应”范围内；复验请按 `对比明细.md` chain 两节与 `results/our/STK03-chain-*` 证据进行。

## ③ 手动对比步骤

1. **取 STK 区间**（二选一）：
   - 直接读本包 `<key>.stk.txt`——头部 `ScenarioFile / Pair / Constraints / Windows / TotalSec`，随后每行一个区间：`001  27 Dec 2026 10:58:31.701 -> 27 Dec 2026 11:00:45.564  133.863s`（UTC）；
   - 或在 STK 11 中 **File → Load Scenario** 指向 `results/stk/stk-save/` 下对应 `.sc`（整目录在位，见 §1 加载注意），选中观测星与目标对象重算 Access（对象约束已按场景装载，勿改动；A1 的方位窗 (90,270] 无法在 STK 表达，重算仍为方位超集）。
2. **取软件窗**：打开 `<key>.our.json`，`windows[]` 为软件窗（`startUtc`/`endUtc` 为 UTC ISO 毫秒，附 epoch 秒便于秒差计算）；`windowCount`/`totalDurationSec` 应与 CSV 该行一致（生成时已断言）。
3. **逐段对照**：两侧窗数一致的对（91 键中 82+1 键，见 `.our.json` 与 `.stk.txt` 头部 Windows），把 `<key>.stk.txt` 第 n 行与 `.our.json` windows[n-1] 的起止相减（Δ=STK−软件，秒；STK 为基准）；窗数不一致的对（如 A1-4436 软件 3 / STK 10），.stk.txt 保留 STK 全部区间，匹配关系以 `对比明细.md` 该键节的 1:1 匹配表为准逐段核对。**C 组例外**：STK 窗起点先 +300 s（preGuard 对齐，终点不移）再相减（`<key>.inputs.json` 的 `alignmentNotes` 已写入该键适用的全部注意项）。
4. **判定基准**：本包用于人工抽验复现；全量窗级判定（1:1 匹配/IoU/边界差）以 `对比明细.md` 对应 `### <key>` 节与 `对比数据.csv` 行为准。
5. **同参复算**（可选）：`<key>.inputs.json` 给出两侧端点、请求参数、约束逐值、TLE/根数与场景文件——在任何一侧重算时按其逐项装载即得同参条件。

## ④ 精度摘要（引自 测试报告.md §0/§4，2026-12-27）

- **规模**：90 对 Access 全量逐对对比（A1 10 + A2 50 + C 12 + B 12 + D 6）+ chain 2 行 = 92 行；两侧窗口总数 软件 1068 / STK 1084。
- **窗数一致性**：82/90 对窗数完全一致；6 对不一致全部逐条归因闭环（D-az 方位超集 / D-sun 本影豁免 / D-prop 传播口径 / 软件 10 s 最小事件弧），未匹配窗仅 16 条（STK 侧）。
- **边界精度**：1057 个 1:1 匹配窗，中位最大边界差 **1.082 s**（61 对有窗对），平均 4.016 s；≥10 s 的仅 7 对且全部归因已登记。
- **重叠率**：62 个非空对 IoU 平均 **0.977**，最小 0.310（A1-4436，STK 方位超集所致，D-az）。
- **路径 C（下传）**：12/12 链路窗数一致、69/69 窗全 1:1 匹配、边界差 ≤1.07 s——T30 P2 在同值同语义口径下未复现。
- **路径 B/D 弹道域**：BMISSILE 6 对与 DCONE 6 对（offset 0）两侧同 0；地面点 1 窗边界 ±6.6 s（D-prop 量级）；蓝方星时长差仅 3.7 s（软件 3 相邻窗=STK 1 连续弧）。
- **D-offset（DCONE_T500，STK07）**：软件 T+500 一窗 177 s（00:33:14~00:36:11，A0176）vs STK 0 窗——归因闭环：贴环形锥内边界临界窗 × 两侧系统性传播差 +0.48°~+0.51°（D-prop 同族），见 `STK07-offset-compare.md` §4。
- **诚实性登记**：STK03/04/05 的 12 对导弹 Access（BMISSILE 6 + DCONE 6）STK 侧导弹对象未装载弹道星历（Rocket 传播器，`STK07-offset-compare.md` §2），证据力降级为“两侧同 0”；DCONE offset-0 已由 v9 真星历复算补强（仍 0 窗），BMISSILE 6 对复跑列为遗留。

## ⑤ 生成与自查

> **STK09 变更登记（2026-12-27）**：6 个 BMISSILE 键（总表 73~78 行）的 `<key>.stk.txt` 已由 STK09 真星历复跑导出（`results/stk/STK09_BMISSILE_*.txt`，v9 装载+单位校验，窗数仍为 0，头部 RunVersion/CarrierObject/TargetEphem 更新）替换，原 STK04 生成版保留为 `<key>.stk.rocket.txt` 备查；其余 85 键三件套未改动。归因与证据链见 `../STK09-bmissile-compare.md`。

- 生成命令：`python -I scripts/stk08_build_manual_pack.py`（在交付目录内运行）。
- 脚本内置断言：CSV 92 行（90 进包 + 2 chain）；90 个 STK导出文件存在且文件内窗数=STK原始窗数列；每键抽取窗数=软件窗数列、时长和=软件总时长s（±0.01s）；91 键 × 3 文件齐全且 `.stk.txt` 逐字节一致；DCONE_T500 软件侧恰 1 窗（00:33:14~00:36:11，177 s）、STK 头 Windows=0。
- 覆盖组：A1=10、A2=50、C=12、B（BMISSILE/BBLUE/BGPOINT）=12、DCONE=7（含 T500 1 键）。
- 时间格式：`.our.json` 统一为 `YYYY-MM-DDTHH:MM:SS.mmmZ`（源文件两种写法均已无损解析）；`.stk.txt` 保留 STK 原文（`DD Mon YYYY HH:MM:SS.mmm`，UTC）。
