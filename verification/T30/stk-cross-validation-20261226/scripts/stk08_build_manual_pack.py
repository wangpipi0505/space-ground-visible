# -*- coding: utf-8 -*-
"""STK08 手动对比包生成脚本（确定性，stdlib-only，python -I 运行）。

用途
----
从事项 STK08：把 STK 交叉验证交付目录中的既有真实证据拆分为"逐对三件套"，
供人工在 STK 11 中逐段复验。对每个 pair-key 生成：

  manual-comparison/<key>.our.json    软件侧窗口（逐字取自 STK03/STK07 响应中该对数据）
  manual-comparison/<key>.stk.txt     STK 侧区间（逐字节复制自 STK04/STK07 导出文件）
  manual-comparison/<key>.inputs.json 两侧共同输入（TLE/根数、约束两侧值、分析时间窗、接口端点）
  manual-comparison/README.md         交付索引 / pair 总表 / 手动对比步骤 / 精度摘要

数据来源（只读，不修改任何既有文件）
------------------------------------
  对比数据.csv                        92 行 pair 源（90 对有专属 STK04 文件 + 2 行 chain 后处理行）
  results/our/STK03-*.json            软件侧请求/响应（A1/A2/C/B1/B2/B3/D）
  results/our/STK07-D-honolulu-t500-{req,resp}.json   STK07 DCONE_T500 对软件侧
  results/stk/STK04_*.txt             STK 侧区间导出（90 文件，Windows 头 + 逐窗行）
  results/stk/STK07_DCONE_T500.txt    STK07 DCONE_T500 对 STK 侧（v9 真星历，Windows=0）
  results/stk/tle/*.tle               A/C 组对象 TLE（STK 场景装载用同一份）
  results/stk/scenario-manifest.json  场景对象清单 / 场景周期 / 各组约束口径
  results/stk/stk04-constraints-sc*.json  STK 运行时约束回读
  catalog/satellites-all.json         卫星目录快照（A1 目录约束 payloadJson 来源）
  catalog/stk03-stations.json         地面站目录快照（C 组站坐标）

键（key）规范
--------------
对 CSV 每行取"对ID"列作为 key（本目录内唯一、仅含 [A-Za-z0-9_.-]），
经"STK导出文件"列与 results/stk/ 下文件一一对应；chain 2 行的 STK 侧是
"A2 区间∩W"的后处理结果、无专属 STK04 文件，不进本包（README 登记）。
STK07 产出的 DCONE_T500 对按任务要求补入（key=DCONE_T500，
stk.txt 复制自 STK07_DCONE_T500.txt），共 91 键。

确定性
------
不取当前时间、不遍历无序集合；JSON 输出 sort_keys+indent=2、UTF-8 无 BOM；
两轮运行逐字节一致。文件已存在时直接覆盖为同一内容。

内置自查（任一失败即非零退出）
------------------------------
  1) CSV 行数=92、去 chain 后 90 行、全部 STK导出文件真实存在且文件内窗数=STK原始窗数列；
  2) 每个 key 抽取出的软件窗数=CSV 软件窗数列、时长和=软件总时长s 列（±0.01s）；
  3) 91 键 × 3 文件齐全，.stk.txt 与源文件逐字节一致；
  4) DCONE_T500 软件侧恰 1 窗（00:33:14~00:36:11，177s，A0176×M-HONOLULU offset 500）。
"""

import csv
import json
import re
import shutil
import sys
from datetime import datetime, timezone
from pathlib import Path

# ---------------------------------------------------------------------------
# 路径基準：脚本位于 <交付目录>/scripts/，交付目录即工作根
# ---------------------------------------------------------------------------
BASE = Path(__file__).resolve().parent.parent
OUR = BASE / "results" / "our"
STK = BASE / "results" / "stk"
TLE = STK / "tle"
CATALOG = BASE / "catalog"
OUT = BASE / "manual-comparison"

CSV_FILE = BASE / "对比数据.csv"
MANIFEST = STK / "scenario-manifest.json"

# chain 行的 STK导出文件列是后处理占位符（无专属文件），这类行不进包
CHAIN_PLACEHOLDER = "STK04_A2_*.txt ∩ W"

# ---------------------------------------------------------------------------
# 组级静态口径（均来自已入库文件，逐条注明出处；不放任何未在文件中出现的新数值）
# ---------------------------------------------------------------------------
# 软件接口端点与页面：00-测试方案.md §1.4 路径表 / 测试报告.md §1 功能表
ENDPOINTS = {
    "A1": {"no": "①", "endpoint": "POST /api/v1/space/visibility/search",
           "page": "SpaceWindowSearchView.vue"},
    "A2": {"no": "①", "endpoint": "POST /api/v1/space/visibility/search",
           "page": "SpaceWindowSearchView.vue"},
    "C": {"no": "③", "endpoint": "POST /api/v1/space/downlink/plan",
          "page": "规划工作台（DownlinkPlanningStep / SatelliteStationLinkPanel）"},
    "BMISSILE": {"no": "②", "endpoint": "POST /api/v1/space/visibility-windows",
                 "page": "TargetVisibilityWindowsView.vue"},
    "BBLUE": {"no": "②", "endpoint": "POST /api/v1/space/visibility-windows",
              "page": "TargetVisibilityWindowsView.vue"},
    "BGPOINT": {"no": "②", "endpoint": "POST /api/v1/space/visibility-windows",
                "page": "TargetVisibilityWindowsView.vue"},
    "DCONE": {"no": "⑥", "endpoint": "POST /api/orbit/visibility/search",
              "page": "BallisticPayloadConfigurationView.vue"},
}

# A/C 组观测星目录号 → TLE 文件（results/stk/tle/，与 STK 场景装载同一份）；
# 目录号映射来自 scenario-manifest.json 与 00-测试方案.md §4.1 对象表
SAT_TLE_FILE = {1: "OB_B.tle", 2: "OB_A.tle", 3: "CZ8A_RB.tle", 5: "OB_H.tle", 6: "OB_G.tle"}
SAT_NAME = {1: "OBJECT B", 2: "OBJECT A", 3: "CZ-8A R/B", 5: "OBJECT H", 6: "OBJECT G"}
# A2 组：CSV 软件观测星 "satN OB_X_A2" → 目录号 N（映射经 scenario-manifest 核实）
A2_SAT_CATALOG = {"sat1": 1, "sat2": 2, "sat3": 3, "sat5": 5, "sat6": 6}

# C 组站号 → STK Facility 对象名（scenario-manifest.json scenario1.facilities）
STATION_STK = {"ST-CN-001": "ST_KASHI", "ST-CN-002": "ST_TAIYUAN",
               "ST-CN-003": "ST_XIAN", "ST-CN-007": "ST_SANYA"}

# B 组红方星软件命名（②链路）→ STK 对象（scenario-2）；六根数一致、
# 命名差异仅 D-SAT（②B）与 DSAT（⑥D）口径不同
B_SAT_ORDER = {"D-SAT": 0, "A0176": 1, "A0174": 2}
B_SAT_RESP_FILE = {"D-SAT": "STK03-B3-DSAT-resp.json",
                   "A0176": "STK03-B3-A0176-resp.json",
                   "A0174": "STK03-B3-A0174-resp.json"}
# ⑥D 组软件卫星命名 → ⑥响应 satelliteId（STK03-D-*-resp 中为 DSAT）
D_SAT_ID = {"D-SAT": "DSAT", "A0176": "A0176", "A0174": "A0174"}
D_RESP_FILE = {"M-URUMQI": "STK03-D-urumqi-resp.json",
               "M-HONOLULU": "STK03-D-honolulu-resp.json"}

# 场景文件与周期（scenario-manifest.json bundles）
SC1_FILE = "results/stk/stk-save/scenario-1-space.sc"
SC2_FILE = "results/stk/stk-save/scenario-2-ground.sc"

# B 组三请求文件（B1=urumqi 15min 档 / B2=honolulu 30min 档 / B3=地面点+蓝方星 02h 档，
# 出处：测试报告.md §3 "B1/B2 弹道（MISSILE）6 对" 与 STK03-B1/B2/B3 文件本身）
B_MISSILE_RESP = {"M-URUMQI": ("STK03-B1-3sat-req.json", "STK03-B1-3sat-resp.json"),
                  "M-HONOLULU": ("STK03-B2-3sat-req.json", "STK03-B2-3sat-resp.json")}

# 弹道 .e（STK 侧装载文件，scenario-manifest.json missileEphemeris）
MISSILE_E = {"M-URUMQI": "results/stk/missile-urumqi.e",
             "M-HONOLULU": "results/stk/missile-honolulu.e"}

# STK07 v9 真星历（STK07-offset-compare.md §2/§6）
T500_STK_EPH = "results/stk/missile-honolulu-t500-clean50.e"
T500_STK_FILE = "STK07_DCONE_T500.txt"

# 各组逐窗对照时的对齐注意（写进每个 inputs.json 的 alignmentNotes 与 README）
ALIGN_NOTES = {
    "A1": [
        "D-az：软件方位窗 (90,270]（LVLH，0°=速度方向）在 STK 无原生等价约束、未在场景表达，STK 结果为方位超集（scenario-manifest.json A1_catalog.deviation、对比明细.md A1 组注）",
        "软件窗界为 1 s 采样整秒，STK 窗界为连续传播毫秒值；逐窗对照按 Δ=STK−软件 秒差读取",
    ],
    "A2": [
        "D-sun：两侧本影豁免语义差已登记（对比数据.csv A2 约束口径注、测试报告.md §4.3）",
        "软件窗界为 1 s 采样整秒，STK 窗界为连续传播毫秒值；逐窗对照按 Δ=STK−软件 秒差读取",
    ],
    "C": [
        "STK 窗起点需 +300 s（软件 preGuardSec=300）对齐后再与 .our.json 逐窗对照，终点不移（对比数据.csv C 行备注、scenario-manifest.json C_downlink.note）",
        "STK Facility 仰角 Min 5 / Max 90 deg 为软件请求 minElevationDeg=10 的半角换算 5°（max 90 闭上限不换算，scenario-manifest.json C_downlink.constraints）",
    ],
    "BMISSILE": [
        "两侧同 0 窗（同 0 对照样本，测试报告.md §3）；STK 侧导弹对象保存为 Rocket 传播器、弹道 .e 未被持久化（STK07-offset-compare.md §2 铁证 build/MISSILE_URUMQI.mi），证据力降级为“两侧同 0”，建议按 v9 方法复跑（STK07-offset-compare.md §5.3 遗留）",
    ],
    "BBLUE": [
        "对照口径为 P-SPACE（对空统一约束）；软件另有 P-GROUND×蓝方星窗本轮未建 STK Access 对（对比数据.csv 备注、测试报告.md 待补）",
    ],
    "BGPOINT": [
        "对照口径为 P-GROUND（Range Max 2500 min 不限 / 俯仰 [-85,-10] / ω 0.5 / 太阳 20）；软件另有 P-SPACE×G-URUMQI 宽口径窗未建 STK Access 对（对比数据.csv 备注）",
    ],
    "DCONE": [
        "STK 侧仅偏移 0（.e 固定发射 2026-12-22T00:00Z）；软件 T+500 的一窗属 D-offset 偏差，单列为本包 DCONE_T500 条目（测试报告.md §8.2）",
        "STK 环形锥以仰角带表达：ElevationAngle Min 11 / Max 31 deg = 天底角 θ∈[59,79]°（换算 elev=90°−θ，scenario-manifest.json D_ringCone.constraints）",
    ],
    "DCONE_T500": [
        "窗数差 1（软件 1 / STK 0），无匹配窗、边界差 N/A；归因闭环：贴环形锥内边界临界窗 × 两侧系统性传播差 +0.48°~+0.51°（软件 KEPLER_6 J2 RK4 vs STK J2Perturbation Step 60 s，D-prop 同族），见 STK07-offset-compare.md §4",
        "STK 侧 v9 装载方法：卫星对象承载 stk.v.5.0 + DistanceUnit Kilometers 的 .e（历元 +500 s，数据行与 offset-0 版逐行相同），DP 单位校验通过（STK07-offset-compare.md §2）",
    ],
}

# 传播器口径（commonInputs.propagator，出处：测试报告.md §1/§对比明细.md 头注、
# STK07-offset-compare.md §4、scenario-manifest.json）
PROP_A = {"software": "目录 TLE → SGP4（Orekit 12.0）",
          "stk": "场景对象 TLE → SGP4（STK 11，.sc 装载）"}
PROP_B = {"software": "KEPLER_6 六根数 → J2_RK4（Orekit 12.0，②链路 propagationMode=J2_RK4）",
          "stk": "J2Perturbation（HPOP J2，Step 60 s，scenario-manifest/STK04 场景装载口径）"}
PROP_D = {"software": "KEPLER_6 六根数 → J2_NUMERICAL（⑥链路 orbitModel=J2_NUMERICAL）",
          "stk": "J2Perturbation（HPOP J2，Step 60 s）；DCONE_T500 目标为卫星对象承载外部 .e 星历（v9）"}

# 分析时间窗（各请求文件/场景周期，脚本内从文件读取为准，此处仅作核对基准）
EXPECTED_WINDOWS = {
    "sc1": ["2026-12-27T00:00:00.000Z", "2026-12-28T00:00:00.000Z"],
    "sc2": ["2026-12-22T00:00:00.000Z", "2026-12-22T02:00:00.000Z"],
}


# ---------------------------------------------------------------------------
# 时间解析/规范化：统一输出 "YYYY-MM-DDTHH:MM:SS.mmmZ" + epoch 秒
# ---------------------------------------------------------------------------
_FMTS = ("%Y-%m-%dT%H:%M:%S.%fZ", "%Y-%m-%dT%H:%M:%SZ",
         "%Y/%m/%d %H:%M:%S.%f", "%Y/%m/%d %H:%M:%S")


def parse_utc(s):
    """把证据文件中出现的两种时间写法（ISO Z / '2026/12/22 00:00:00.000'）解析为 aware UTC。"""
    s = s.strip()
    for f in _FMTS:
        try:
            return datetime.strptime(s, f).replace(tzinfo=timezone.utc)
        except ValueError:
            continue
    raise ValueError("无法解析时间: %r" % s)


def norm_utc(s):
    dt = parse_utc(s)
    return dt.strftime("%Y-%m-%dT%H:%M:%S.") + "%03dZ" % (dt.microsecond // 1000)


def epoch_sec(s):
    return parse_utc(s).timestamp()


def win_entry(idx, start, end):
    """规范化一个窗口（start/end 为响应原文时间串）。"""
    es, ee = epoch_sec(start), epoch_sec(end)
    return {
        "index": idx,
        "startUtc": norm_utc(start),
        "endUtc": norm_utc(end),
        "startEpochSec": es,
        "endEpochSec": ee,
        "durationSec": round(ee - es, 3),
    }


def load_json(path):
    """读证据 JSON（兼容 UTF-8 BOM）。"""
    return json.loads(Path(path).read_text(encoding="utf-8-sig"))


def dump_json(obj, path):
    """确定性写出：键排序 + 2 空格缩进 + UTF-8 无 BOM + 尾换行。"""
    text = json.dumps(obj, ensure_ascii=False, indent=2, sort_keys=True) + "\n"
    Path(path).write_bytes(text.encode("utf-8"))


def read_tle(path):
    """读 results/stk/tle/*.tle：首行对象名 + line1/line2。"""
    lines = Path(path).read_text(encoding="utf-8").splitlines()
    lines = [x.strip() for x in lines if x.strip()]
    return {"name": lines[0], "line1": lines[1], "line2": lines[2], "sourceFile": relpath(path)}


def relpath(p):
    """输出相对交付目录的 POSIX 路径（README/inputs 中引用用）。"""
    return Path(p).resolve().relative_to(BASE).as_posix()


def stk_header_field(text, field):
    """从 STK04/STK07 导出头取字段值（如 Pair / Constraints / ComputedUtc / Windows）。"""
    m = re.search(r"^%s\s*:\s*(.+)$" % re.escape(field), text, re.M)
    return m.group(1).strip() if m else None


def stk_window_lines(text):
    """数 STK 导出文件中的区间行（'  001  27 Dec ... -> ...'）。"""
    return re.findall(r"^\s*\d+\s+.+->.+$", text, re.M)


# ---------------------------------------------------------------------------
# 软件侧窗口抽取：每个函数返回 (observer, target, windows, extra)，均为响应原文
# ---------------------------------------------------------------------------
def _warn_names(resp):
    """从响应 ephemerisWarnings 建立目标名备用索引（①响应仅回显有弧目标，0 弧目标名可从此处取）。"""
    names = {}
    for w in resp.get("ephemerisWarnings", []) or []:
        if w.get("targetId") is not None:
            names[str(w["targetId"])] = w.get("targetName")
    return names


def extract_A1(row, resp):
    """A1：sat1（目录口径）× 单目标，响应结构 payloadResults[].allResults[offset0].visibleSatellites。

    ①链路响应只回显有可见弧的目标——目标不在响应中即软件侧 0 窗（本对语义，
    由"CSV 软件窗数"断言兜底验证）。"""
    tgt_id = row["软件目标"].strip()
    obs = None
    for pr in resp["payloadResults"]:
        for ar in pr["allResults"]:
            if ar["offsetSecond"] != 0:
                continue
            for sat in ar["visibleSatellites"]:
                if sat["satelliteId"] == "1":
                    obs = sat
    if obs is None:
        raise AssertionError("A1 响应中找不到 satelliteId=1")
    tgt = None
    for pl in obs["payloadResults"]:
        for t in pl["targets"]:
            if t["targetId"] == tgt_id:
                tgt = t
    windows = []
    note = None
    if tgt is None:
        # 0 弧目标不出现在响应 targets 中：0 窗是响应的真实语义，不是抽取失败
        note = "目标无可见弧：①响应仅回显有弧目标，本对 0 窗（与 CSV 软件窗数断言一致）"
    else:
        windows = [win_entry(i + 1, a["startTime"], a["endTime"])
                   for i, a in enumerate(tgt.get("visibleArcs", []))]
    stk_tgt = row["STK目标"].strip()
    observer = {"kind": "目录卫星（TLE_SGP4）", "catalogId": 1, "name": "OBJECT B",
                "stkObject": "OB_B_A1", "tle": read_tle(TLE / SAT_TLE_FILE[1])}
    target = {"kind": "目录目标（TLE_SGP4）", "catalogId": tgt_id,
              "name": (tgt or {}).get("targetName") or _warn_names(resp).get(tgt_id) or stk_tgt,
              "stkObject": stk_tgt,
              "tle": read_tle(TLE / ("%s.tle" % stk_tgt))}
    extra = {"offsetSecond": 0, "payloadName": obs["payloadResults"][0].get("payloadName")}
    if note:
        extra["zeroWindowNote"] = note
    return observer, target, windows, extra


def extract_A2(row, resp):
    """A2：satN（内联统一约束）× 单目标。0 弧目标处理同 extract_A1。"""
    m = re.match(r"^sat(\d+)", row["软件观测星"].strip())
    catalog_id = m.group(1)
    tgt_id = row["软件目标"].strip()
    obs = None
    for pr in resp["payloadResults"]:
        for ar in pr["allResults"]:
            if ar["offsetSecond"] != 0:
                continue
            for sat in ar["visibleSatellites"]:
                if sat["satelliteId"] == catalog_id:
                    obs = sat
    if obs is None:
        raise AssertionError("A2 响应中找不到 satelliteId=%s" % catalog_id)
    tgt = None
    for pl in obs["payloadResults"]:
        for t in pl["targets"]:
            if t["targetId"] == tgt_id:
                tgt = t
    windows = []
    note = None
    if tgt is None:
        note = "目标无可见弧：①响应仅回显有弧目标，本对 0 窗（与 CSV 软件窗数断言一致）"
    else:
        windows = [win_entry(i + 1, a["startTime"], a["endTime"])
                   for i, a in enumerate(tgt.get("visibleArcs", []))]
    stk_obs = row["STK观测星"].strip()
    stk_tgt = row["STK目标"].strip()
    observer = {"kind": "目录卫星（TLE_SGP4）+ 内联统一约束载荷", "catalogId": int(catalog_id),
                "name": obs["satelliteName"], "stkObject": stk_obs,
                "tle": read_tle(TLE / SAT_TLE_FILE[int(catalog_id)])}
    target = {"kind": "目录目标（TLE_SGP4）", "catalogId": tgt_id,
              "name": (tgt or {}).get("targetName") or _warn_names(resp).get(tgt_id) or stk_tgt,
              "stkObject": stk_tgt,
              "tle": read_tle(TLE / ("%s.tle" % stk_tgt))}
    extra = {"offsetSecond": 0, "payloadId": obs["payloadResults"][0].get("payloadId")}
    if note:
        extra["zeroWindowNote"] = note
    return observer, target, windows, extra


def extract_C(row, resp):
    """C：satN × 站，响应结构 satelliteStationWindows[]（窗口已含 preGuard 300 s 效果）。"""
    m = re.match(r"^C-(\d+)-(.+)$", row["对ID"].strip())
    sat_id, station_id = int(m.group(1)), m.group(2)
    entry = None
    for w in resp["satelliteStationWindows"]:
        if w["satelliteId"] == sat_id and w["stationId"] == station_id:
            entry = w
    if entry is None:
        raise AssertionError("C 响应中找不到 %d × %s" % (sat_id, station_id))
    windows = [win_entry(i + 1, w["startTime"], w["endTime"])
               for i, w in enumerate(entry.get("windows", []))]
    observer = {"kind": "目录卫星（TLE_SGP4）", "catalogId": sat_id,
                "name": SAT_NAME[sat_id], "stkObject": row["STK观测星"].strip(),
                "tle": read_tle(TLE / SAT_TLE_FILE[sat_id])}
    stations = {s["id"]: s for s in load_json(CATALOG / "stk03-stations.json")}
    st = stations[station_id]
    target = {"kind": "地面站（Facility，WGS84）", "stationId": station_id, "name": st["name"],
              "longitudeDeg": st["longitude"], "latitudeDeg": st["latitude"],
              "heightM": st["height"], "stkObject": STATION_STK[station_id],
              "sourceFile": "catalog/stk03-stations.json（GET /api/v1/space/stations 快照）"}
    return observer, target, windows, {"preGuardSec": 300}


def extract_B(row, resp):
    """B：红方星 × {导弹 / 蓝方星 / 地面点}，响应结构 satellites[].windows[]（含 payloadType）。"""
    sat_name = row["软件观测星"].strip()
    tgt_name = row["软件目标"].strip()
    sat = None
    for s in resp["satellites"]:
        if s["satelliteId"] == sat_name:
            sat = s
    if sat is None:
        raise AssertionError("B 响应中找不到 %s" % sat_name)
    group = row["组"]
    if group == "BGPOINT":
        pick = lambda w: w["targetId"] == "G-URUMQI" and w["payloadType"] == "GROUND"
    elif group == "BBLUE":
        pick = lambda w: w["targetId"] == "BLUE-2397" and w["payloadType"] == "SPACE"
    else:  # BMISSILE
        missile = "M-HONOLULU" if "HONOLULU" in tgt_name else "M-URUMQI"
        pick = lambda w: w["targetId"] == missile
    hits = [w for w in sat["windows"] if pick(w)]
    windows = [win_entry(i + 1, w["startTimeUtc"], w["endTimeUtc"]) for i, w in enumerate(hits)]
    stk_obs = row["STK观测星"].strip()
    observer = {"kind": "六根数卫星（KEPLER_6，J2_RK4）", "satelliteId": sat_name,
                "name": sat["satelliteName"], "stkObject": stk_obs}
    if group == "BGPOINT":
        target = {"kind": "地面点", "targetId": "G-URUMQI", "name": "地面点-乌鲁木齐",
                  "longitudeDeg": 87.58, "latitudeDeg": 43.83, "heightM": 800,
                  "stkObject": "G_URUMQI"}
    elif group == "BBLUE":
        target = {"kind": "TLE 目标（SGP4，目录 67397 CARBSAR）", "targetId": "BLUE-2397",
                  "name": "蓝方星-CARBSAR", "stkObject": "CARBSAR_COPY",
                  "tle": read_tle(TLE / "TGT_CARBSAR_2397.tle")}
    else:
        missile = "M-HONOLULU" if "HONOLULU" in tgt_name else "M-URUMQI"
        target = {"kind": "弹道目标（弹道 CSV 的 ECI J2000 轨迹）", "targetId": missile,
                  "name": "弹道-北京至%s" % ("夏威夷" if missile == "M-HONOLULU" else "乌鲁木齐"),
                  "stkObject": row["STK目标"].strip(),
                  "stkEphemerisFile": MISSILE_E[missile]}
    return observer, target, windows, {"payloadFilter": ("GROUND" if group == "BGPOINT" else "SPACE")}


def extract_D(row, resp, offset, resp_file):
    """D/DCONE：环形锥对空监视 × 弹道目标，响应结构 payloadResults[].allResults[offset].targets[].visibleWindows[]。"""
    sat_name = D_SAT_ID[row["软件观测星"].strip()]
    tgt_id = row["软件目标"].strip()
    ar = None
    for a in resp["payloadResults"][0]["allResults"]:
        if a["offsetSecond"] == offset:
            ar = a
    if ar is None:
        raise AssertionError("D 响应中找不到 offset=%d" % offset)
    tgt = None
    for t in ar["targets"]:
        if t["targetId"] == tgt_id:
            tgt = t
    if tgt is None:
        raise AssertionError("D 响应中找不到目标 %s" % tgt_id)
    hits = [w for w in tgt.get("visibleWindows", []) if w["satelliteId"] == sat_name]
    windows = [win_entry(i + 1, w["startTime"], w["endTime"]) for i, w in enumerate(hits)]
    observer = {"kind": "六根数卫星（KEPLER_6，J2_NUMERICAL）",
                "satelliteId": sat_name, "name": row["软件观测星"].strip(),
                "stkObject": row["STK观测星"].strip()}
    target = {"kind": "弹道目标（弹道 CSV 的 ECI J2000 轨迹）", "targetId": tgt_id,
              "name": tgt.get("targetName"), "stkObject": row["STK目标"].strip(),
              "csvPath": tgt.get("csvPath"), "baseLaunchUTC": tgt.get("baseLaunchUTC"),
              "launchUTC": tgt.get("launchUTC"),
              "stkEphemerisFile": MISSILE_E[tgt_id]}
    extra = {"offsetSecond": offset, "launchTimeUtc": ar.get("launchTimeUtc"),
             "responseFile": resp_file}
    return observer, target, windows, extra


def extract_T500(resp):
    """STK07 DCONE_T500：offset=500，A0176 × M-HONOLULU（恰 1 窗 177 s，STK07-offset-compare.md §1）。"""
    observer, target, windows, extra = extract_D(
        {"软件观测星": "A0176", "软件目标": "M-HONOLULU", "STK观测星": "A0176_DCONE",
         "STK目标": "MIS_HONOLULU_T500_EPH"},
        resp, 500, "STK07-D-honolulu-t500-resp.json")
    target["stkEphemerisFile"] = T500_STK_EPH
    return observer, target, windows, extra


# ---------------------------------------------------------------------------
# inputs.json 组装
# ---------------------------------------------------------------------------
def software_constraint(group, req, resp):
    """软件侧约束逐值（从请求/响应/目录快照取，不手填数值）。"""
    if group == "A1":
        sat1 = None
        catalog = load_json(CATALOG / "satellites-all.json")
        for s in catalog:
            if str(s.get("id")) == "1":
                sat1 = s
        payload = json.loads(sat1["payloadJson"])
        return {"source": "catalog/satellites-all.json id=1 payloadJson（目录保存配置）",
                "payload": payload}
    if group == "A2":
        return {"source": "results/our/STK03-A2-satN-req.json satellites[0].payloads[0]",
                "payload": req["satellites"][0]["payloads"][0]}
    if group == "C":
        return {"source": "results/our/STK03-C-24h-req.json",
                "stationMinElevationDeg": req["stations"][0]["minElevationDeg"],
                "stationMaxElevationDeg": req["stations"][0]["maxElevationDeg"],
                "preGuardSec": req["preGuardSec"], "postGuardSec": req["postGuardSec"],
                "allowedGapSec": req["allowedGapSec"],
                "satelliteIllumination": req["satelliteIllumination"]}
    if group in ("BMISSILE", "BBLUE", "BGPOINT"):
        pl = req["satellites"][0]["payloads"]
        pick = pl[1] if group == "BGPOINT" else pl[0]  # ②B 请求固定 [P-SPACE, P-GROUND]
        return {"source": "results/our/STK03-B*-req.json satellites[0].payloads[]",
                "payload": pick}
    # DCONE / DCONE_T500
    vis = resp["payloadResults"][0]["allResults"][0].get("visibilityConstraint", {})
    return {"source": "results/our/STK03-D-*-req.json / STK07-D-honolulu-t500-req.json + 响应 visibilityConstraint 回显",
            "payload": req["satellites"][0]["payloads"][0],
            "visibilityConstraintEcho": vis}


def build_inputs(row_or_meta, group, obs, tgt, extra, req_file, resp_file,
                 stk_txt, stk_src_rel, req_window, params, req, resp):
    """组装一个 pair 的 inputs.json。stk_txt 为导出文件全文（原文引用头字段）。"""
    header_constraints = stk_header_field(stk_txt, "Constraints")
    header_computed = stk_header_field(stk_txt, "ComputedUtc")
    header_pair = stk_header_field(stk_txt, "Pair")
    header_scenario = stk_header_field(stk_txt, "ScenarioFile")
    # 头字段可能带括注（如 STK07 的 "...(loaded unmodified, never saved)"），路径取括注前段
    scenario_path = header_scenario.split(" (")[0].strip() if header_scenario else None
    scenario_rel = ("results/stk/" + scenario_path) if scenario_path else None
    period = EXPECTED_WINDOWS["sc1"] if "scenario-1" in (header_scenario or "") else EXPECTED_WINDOWS["sc2"]
    prop = PROP_A if group in ("A1", "A2", "C") else (PROP_B if group in ("BMISSILE", "BBLUE", "BGPOINT") else PROP_D)
    meta = row_or_meta
    inputs = {
        "key": meta["key"],
        "group": group,
        "csvPath": meta.get("pathCol"),
        "pairId": meta.get("pairId"),
        "source": {"csvRow": "对比数据.csv", "generatedBy": "scripts/stk08_build_manual_pack.py"},
        "analysisWindowUtc": {"start": req_window[0], "end": req_window[1],
                              "timeSystem": "UTC",
                              "stkScenarioPeriodUtc": period},
        "software": {
            "interface": ENDPOINTS.get(group, ENDPOINTS["DCONE"]),
            "requestFile": relpath(OUR / req_file) if req_file else None,
            "responseFile": relpath(OUR / resp_file),
            "requestWindowUtc": {"start": req_window[0], "end": req_window[1]},
            "params": params,
            "constraint": software_constraint(group, req, resp),
        },
        "stk": {
            "scenarioFile": scenario_rel,
            "exportFile": stk_src_rel,
            "pairHeader": header_pair,
            "constraintsHeader": header_constraints,
            "computedUtc": header_computed,
            "observerObject": obs.get("stkObject"),
            "targetObject": tgt.get("stkObject"),
            "constraintReadback": "results/stk/stk04-constraints-sc%s.json（运行时回读）"
                                  % ("1" if "scenario-1" in (header_scenario or "") else "2"),
        },
        "commonInputs": {"observer": obs, "target": tgt, "propagator": prop},
        "alignmentNotes": ALIGN_NOTES[group],
        "ourFile": "%s.our.json" % meta["key"],
        "stkFile": "%s.stk.txt" % meta["key"],
    }
    if extra:
        inputs["software"]["extraction"] = extra
    return inputs


# ---------------------------------------------------------------------------
# 主流程
# ---------------------------------------------------------------------------
META_REQ = {}    # key -> 请求 JSON（保留：供后续扩展按 key 复查请求原文）
META_RESP = {}   # key -> 响应 JSON


def main():
    manifest = load_json(MANIFEST)
    bundles = manifest["bundles"]
    assert bundles["scenario1"]["periodUtc"] == ["2026-12-27T00:00:00", "2026-12-28T00:00:00"]
    assert bundles["scenario2"]["periodUtc"] == ["2026-12-22T00:00:00", "2026-12-22T02:00:00"]

    rows = list(csv.DictReader(open(CSV_FILE, encoding="utf-8-sig")))
    assert len(rows) == 92, "CSV 行数应为 92，实际 %d" % len(rows)

    chain_rows, pack_rows = [], []
    for r in rows:
        (chain_rows if r["STK导出文件"].strip() == CHAIN_PLACEHOLDER else pack_rows).append(r)
    assert len(pack_rows) == 90 and len(chain_rows) == 2, \
        "应 90 进包行 + 2 chain 行，实际 %d/%d" % (len(pack_rows), len(chain_rows))

    # 进包行自查①：STK 导出文件存在且窗数=原始窗数列
    for r in pack_rows:
        f = STK / r["STK导出文件"].strip()
        assert f.is_file(), "缺失 STK 导出文件: %s" % f
        text = f.read_text(encoding="utf-8")
        n_file = len(stk_window_lines(text))
        n_csv = int(r["STK原始窗数"])
        assert n_file == n_csv, "%s 文件窗数 %d != CSV 原始窗数 %d" % (f.name, n_file, n_csv)

    if OUT.exists():
        shutil.rmtree(OUT)
    OUT.mkdir(parents=True)

    table, groups_seen = [], {}
    for r in pack_rows:
        key = r["对ID"].strip()
        assert re.match(r"^[A-Za-z0-9_.-]+$", key), "key 含不安全字符: %s" % key
        group = r["组"].strip()
        groups_seen[group] = groups_seen.get(group, 0) + 1

        stk_src = STK / r["STK导出文件"].strip()
        stk_rel = relpath(stk_src)
        stk_txt = stk_src.read_text(encoding="utf-8")

        # ---- 软件侧抽取（按组路由） ----
        if group in ("A1", "A2"):
            sat = "sat1" if group == "A1" else re.match(r"^sat\d+", r["软件观测星"]).group(0)
            req_file, resp_file = "STK03-%s-%s-req.json" % (group, sat), "STK03-%s-%s-resp.json" % (group, sat)
            req, resp = load_json(OUR / req_file), load_json(OUR / resp_file)
            obs, tgt, windows, extra = (extract_A1 if group == "A1" else extract_A2)(r, resp)
            req_window = [norm_utc(req["startTime"]), norm_utc(req["endTime"])]
            params = {"startOffsetSec": req["startOffsetSec"], "stepSizeSec": req["stepSizeSec"],
                      "numCalculations": req["numCalculations"], "coarseStepSec": req["coarseStepSec"],
                      "fineStepSec": req["fineStepSec"]}
        elif group == "C":
            req_file, resp_file = "STK03-C-24h-req.json", "STK03-C-24h-resp.json"
            req, resp = load_json(OUR / req_file), load_json(OUR / resp_file)
            obs, tgt, windows, extra = extract_C(r, resp)
            req_window = [norm_utc(req["startTime"]), norm_utc(req["endTime"])]
            params = {"coarseStepSec": req["coarseStepSec"], "fineStepSec": req["fineStepSec"],
                      "preGuardSec": req["preGuardSec"], "postGuardSec": req["postGuardSec"],
                      "allowedGapSec": req["allowedGapSec"],
                      "satelliteIllumination": req["satelliteIllumination"]}
        elif group in ("BMISSILE", "BBLUE", "BGPOINT"):
            sat_name = r["软件观测星"].strip()
            if group == "BMISSILE":
                missile = "M-HONOLULU" if "HONOLULU" in r["软件目标"] else "M-URUMQI"
                req_file, resp_file = B_MISSILE_RESP[missile]
            else:
                req_file, resp_file = "STK03-B3-%s-req.json" % (
                    {"D-SAT": "DSAT", "A0176": "A0176", "A0174": "A0174"}[sat_name]), \
                    B_SAT_RESP_FILE[sat_name]
            req, resp = load_json(OUR / req_file), load_json(OUR / resp_file)
            obs, tgt, windows, extra = extract_B(r, resp)
            req_window = [norm_utc(req["startTimeUtc"]), norm_utc(req["endTimeUtc"])]
            params = {"coarseStepSec": req["coarseStepSec"], "fineStepSec": req["fineStepSec"]}
        else:  # DCONE
            tgt_soft = r["软件目标"].strip()
            req_file, resp_file = "STK03-D-%s-req.json" % ("honolulu" if "HONOLULU" in tgt_soft else "urumqi"), \
                D_RESP_FILE[tgt_soft]
            req, resp = load_json(OUR / req_file), load_json(OUR / resp_file)
            obs, tgt, windows, extra = extract_D(r, resp, 0, resp_file)
            ref = norm_utc(resp["referenceUtc"])
            req_window = [ref, ref]  # ⑥无显式首尾字段：分析基准=发射参考时刻，覆盖由弹道时长+偏移扫描决定
            params = {"startOffsetSec": req["startOffsetSec"], "stepSizeSec": req["stepSizeSec"],
                      "numCalculations": req["numCalculations"],
                      "targetSampleStepSec": req["targetSampleStepSec"],
                      "orbitModel": req["orbitModel"],
                      "note": "⑥弹道链无显式时间窗字段，以 referenceUtc（发射基准）+ 弹道时长 + 偏移扫描为覆盖范围"}

        META_REQ[key], META_RESP[key] = req, resp

        # B 组目标的请求级共同输入（弹道 CSV 路径 / 发射时刻 / 地面点经纬高）从请求原文补全
        if group in ("BMISSILE", "BBLUE", "BGPOINT"):
            req_tgt = None
            for t in req["targets"]:
                if t.get("targetId") == tgt.get("targetId"):
                    req_tgt = t
            if req_tgt is not None:
                for src_key, dst_key in (("trajectoryPath", "csvPath"),
                                         ("launchTimeUtc", "launchTimeUtc"),
                                         ("longitudeDeg", "longitudeDeg"),
                                         ("latitudeDeg", "latitudeDeg"),
                                         ("heightM", "heightM")):
                    if req_tgt.get(src_key) is not None:
                        tgt[dst_key] = req_tgt[src_key]

        # ---- 自查②：软件窗数/时长与 CSV 行一致 ----
        n_csv, dur_csv = int(r["软件窗数"]), float(r["软件总时长s"])
        assert len(windows) == n_csv, "%s 抽取窗数 %d != CSV 软件窗数 %d" % (key, len(windows), n_csv)
        dur = sum(w["durationSec"] for w in windows)
        assert abs(dur - dur_csv) < 0.01, "%s 抽取时长 %.3f != CSV %.3f" % (key, dur, dur_csv)

        meta = {"key": key, "pathCol": r["路径"].strip(), "pairId": r["对ID"].strip()}

        # ---- 三件套写出 ----
        our = {
            "key": key, "group": group, "csvPath": r["路径"].strip(), "pairId": key,
            "interface": ENDPOINTS[group],
            "responseFile": relpath(OUR / resp_file),
            "observer": {"softwareName": r["软件观测星"].strip(), "stkObject": obs.get("stkObject")},
            "target": {"softwareId": r["软件目标"].strip(), "stkObject": tgt.get("stkObject"),
                       "name": tgt.get("name")},
            "constraintMode": r["约束口径"].strip(),
            "windowCount": len(windows),
            "totalDurationSec": round(dur, 3),
            "windows": windows,
            "csvRemark": r["备注"].strip(),
            "detailDoc": "对比明细.md#%s" % key,
            "csvRow": {"软件窗数": r["软件窗数"], "软件总时长s": r["软件总时长s"],
                       "STK窗数(移位后)": r["STK窗数(移位后)"], "1:1匹配窗数": r["1:1匹配窗数"],
                       "重叠率IoU": r["重叠率IoU"], "最大边界差s": r["最大边界差s"],
                       "平均|边界差|s": r["平均|边界差|s"], "窗数一致": r["窗数一致"]},
        }
        if extra:
            our["extraction"] = extra
        dump_json(our, OUT / ("%s.our.json" % key))
        shutil.copyfile(stk_src, OUT / ("%s.stk.txt" % key))

        inputs = build_inputs(meta, group, obs, tgt, extra, req_file, resp_file,
                              stk_txt, stk_rel, req_window, params, req, resp)
        dump_json(inputs, OUT / ("%s.inputs.json" % key))

        table.append({"key": key, "group": group, "observer": r["软件观测星"].strip(),
                      "target": r["软件目标"].strip(), "stkObserver": r["STK观测星"].strip(),
                      "stkTarget": r["STK目标"].strip(), "softWin": r["软件窗数"],
                      "stkWin": r["STK窗数(移位后)"], "iou": r["重叠率IoU"] or "-"})

    # ---- STK07 DCONE_T500 补入 ----
    t500_key = "DCONE_T500"
    req, resp = load_json(OUR / "STK07-D-honolulu-t500-req.json"), load_json(OUR / "STK07-D-honolulu-t500-resp.json")
    META_REQ[t500_key], META_RESP[t500_key] = req, resp
    obs, tgt, windows, extra = extract_T500(resp)
    assert len(windows) == 1 and windows[0]["startUtc"] == "2026-12-22T00:33:14.000Z" \
        and windows[0]["endUtc"] == "2026-12-22T00:36:11.000Z" \
        and windows[0]["durationSec"] == 177.0, "DCONE_T500 软件侧应为 1 窗 00:33:14~00:36:11 177s"
    stk_src = STK / T500_STK_FILE
    assert stk_src.is_file(), "缺失 %s" % stk_src
    stk_txt = stk_src.read_text(encoding="utf-8")
    assert int(stk_header_field(stk_txt, "Windows")) == 0, "STK07 主对应为 0 窗"
    ref = norm_utc(resp["referenceUtc"])
    shutil.copyfile(stk_src, OUT / ("%s.stk.txt" % t500_key))
    our = {
        "key": t500_key, "group": "DCONE", "csvPath": "D", "pairId": t500_key,
        "interface": ENDPOINTS["DCONE"],
        "responseFile": "results/our/STK07-D-honolulu-t500-resp.json",
        "observer": {"softwareName": "A0176", "stkObject": "A0176_DCONE"},
        "target": {"softwareId": "M-HONOLULU", "stkObject": "MIS_HONOLULU_T500_EPH",
                   "name": "弹道-北京至夏威夷（T+500 移位）"},
        "constraintMode": "⑥环形锥天底角 [59,79]°（STK 仰角 11/31）+ 太阳回避 45° + 距离不限；发射偏移 T+500",
        "windowCount": len(windows), "totalDurationSec": round(sum(w["durationSec"] for w in windows), 3),
        "windows": windows,
        "csvRemark": "STK07 产出：软件 T+500 一窗而 STK 0 窗（D-offset 待补项关闭，STK07-offset-compare.md）",
        "detailDoc": "STK07-offset-compare.md",
        "extraction": extra,
        "csvRow": None,
    }
    dump_json(our, OUT / ("%s.our.json" % t500_key))
    inputs = build_inputs(
        {"key": t500_key, "pathCol": "D", "pairId": t500_key}, "DCONE_T500", obs, tgt, extra,
        "STK07-D-honolulu-t500-req.json", "STK07-D-honolulu-t500-resp.json",
        stk_txt, "results/stk/" + T500_STK_FILE,
        [ref, ref],
        {"startOffsetSec": req["startOffsetSec"], "stepSizeSec": req["stepSizeSec"],
         "numCalculations": req["numCalculations"], "targetSampleStepSec": req["targetSampleStepSec"],
         "orbitModel": req["orbitModel"],
         "note": "⑥弹道链无显式时间窗字段；本对取偏移扫描中 offset=500 档（发射 2026-12-22T00:08:20Z）"},
        req, resp)
    inputs["stk"]["v9Method"] = ("卫星对象承载 stk.v.5.0 + DistanceUnit Kilometers 的 %s"
                                 "（历元 +500 s，数据行与 offset-0 版逐行相同），DP 单位校验通过；"
                                 "场景 stk-save/scenario-2-ground.sc 加载不改（STK07-offset-compare.md §2）" % T500_STK_EPH)
    inputs["stk"]["windowsHeader"] = int(stk_header_field(stk_txt, "Windows"))
    inputs["references"] = ["STK07-offset-compare.md", "results/stk/" + T500_STK_FILE,
                            T500_STK_EPH, "results/our/STK07-D-honolulu-t500-req.json",
                            "results/our/STK07-D-honolulu-t500-resp.json",
                            "results/stk/stk07-geom-probe.json", "results/stk/stk07-t500-summary.json"]
    dump_json(inputs, OUT / ("%s.inputs.json" % t500_key))
    table.append({"key": t500_key, "group": "DCONE(T500)", "observer": "A0176",
                  "target": "M-HONOLULU", "stkObserver": "A0176_DCONE",
                  "stkTarget": "MIS_HONOLULU_T500_EPH", "softWin": "1", "stkWin": "0", "iou": "N/A"})

    # ---- 自查③：91 键 × 3 文件齐全且 stk.txt 逐字节一致 ----
    expected = set()
    for t in table:
        expected |= {"%s.our.json" % t["key"], "%s.stk.txt" % t["key"], "%s.inputs.json" % t["key"]}
    actual = {p.name for p in OUT.iterdir()}
    assert actual == expected, "产出文件与预期不一致: %s" % sorted(actual ^ expected)
    for r in pack_rows:
        key = r["对ID"].strip()
        same = (OUT / ("%s.stk.txt" % key)).read_bytes() == (STK / r["STK导出文件"].strip()).read_bytes()
        assert same, "%s.stk.txt 与源文件不一致" % key
    same = (OUT / "DCONE_T500.stk.txt").read_bytes() == stk_src.read_bytes()
    assert same, "DCONE_T500.stk.txt 与源文件不一致"

    write_readme(table, chain_rows, groups_seen)
    print("OK: %d keys × 3 files + README.md -> %s" % (len(table), relpath(OUT)))
    print("groups:", sorted(groups_seen.items()))


def write_readme(table, chain_rows, groups_seen):
    """生成 README.md（全部引用路径来自本包/既有交付文件，无运行时时间戳）。"""
    n = len(table)
    lines = []
    ap = lines.append
    ap("# 手动对比包（STK08，2026-12-27 交付）")
    ap("")
    ap("把 STK 交叉验证的既有证据拆成**逐对三件套**，供在 STK 11 中人工逐窗复验。"
       "本目录 %d 个 pair-key × 3 文件（%d 个数据文件）+ 本 README，全部由 "
       "`scripts/stk08_build_manual_pack.py`（`python -I`，stdlib，确定性，两轮运行逐字节一致）"
       "从已入库的真实证据文件生成，未做任何手工改动或数值重算。" % (n, n * 3))
    ap("")
    ap("key 规范：取 `对比数据.csv` 的“对ID”列（目录内唯一），经“STK导出文件”列与 "
       "`results/stk/STK04_*.txt` **一一对应**（90 对）；另补 STK07 产出的 DCONE_T500 对 "
       "（stk.txt 复制自 `results/stk/STK07_DCONE_T500.txt`），合计 91 键。"
       "chain 2 行不进包，见 §2 末尾说明。")
    ap("")
    ap("## ① 交付索引")
    ap("")
    ap("### STK 场景文件与加载注意")
    ap("")
    ap("| 场景 | 文件 | 周期(UTC) | 覆盖组 |")
    ap("|---|---|---|---|")
    ap("| scenario-1（空间域） | `%s` | 2026-12-27 00:00:00 ~ 2026-12-28 00:00:00 | A1 / A2 / C |" % SC1_FILE)
    ap("| scenario-2（弹道域） | `%s` | 2026-12-22 00:00:00 ~ 2026-12-22 02:00:00 | B（MISSILE/蓝方星/地面点）/ D（DCONE，含 T500） |" % SC2_FILE)
    ap("")
    ap("**加载注意（必读）**：STK 11 为**分体保存**——`.sc` 仅含场景级定义，对象定义在同名目录伴随文件"
       "（`.sa`/`.sa3`/`.f`/`.mi` 等，两场景共 86 个文件 + `Catalog/` 子目录，同存于 `results/stk/stk-save/`）。"
       "Load 指向 `.sc` 前必须保证**整目录完整在位**，不得单独复制 `.sc`；STK04/STK07 惯例为**只加载不保存**"
       "（scenario-manifest.json bundles.loadNote、测试报告.md §1）。")
    ap("")
    ap("### 输入 / 结果数据位置")
    ap("")
    ap("| 内容 | 位置 |")
    ap("|---|---|")
    ap("| pair 源表（92 行） | `对比数据.csv` |")
    ap("| 软件侧请求/响应（本包 .our.json 的抽取源） | `results/our/STK03-*.json`；DCONE_T500 为 `results/our/STK07-D-honolulu-t500-req.json` 与 `results/our/STK07-D-honolulu-t500-resp.json` |")
    ap("| STK 侧区间导出（本包 .stk.txt 的复制源） | `results/stk/STK04_*.txt`（90 文件）；DCONE_T500 为 `results/stk/STK07_DCONE_T500.txt` |")
    ap("| A/C 组对象 TLE（STK 场景与软件目录同一份） | `results/stk/tle/*.tle`（本包使用 5 观测星 + 10 目标，另含 2 个 STK03 过程文件 num-test/plain2） |")
    ap("| 目录快照（A1 目录约束 payloadJson / 站坐标） | `catalog/satellites-all.json`、`catalog/stk03-stations.json` |")
    ap("| 场景对象清单 / 各组约束口径 | `results/stk/scenario-manifest.json`；运行时回读 `results/stk/stk04-constraints-sc1.json`、`results/stk/stk04-constraints-sc2.json` |")
    ap("| 逐对对比明细（窗级判定） | `对比明细.md`（每键一节 `### <key>`） |")
    ap("| 全量统计与归因 | `对比数据.csv`、`测试报告.md`、`STK07-offset-compare.md`、`results/stk/约束偏差.md` |")
    ap("")
    ap("## ② pair 对应关系总表（%d 行）" % n)
    ap("")
    ap("每个 key 的三件套：`<key>.our.json`（软件窗，取自 STK03/STK07 响应该对数据）、"
       "`<key>.stk.txt`（STK 区间，逐字节复制）、`<key>.inputs.json`（两侧共同输入）。")
    ap("")
    ap("| # | key | 组 | 软件（观测星 × 目标） | STK（观测星 × 目标） | 软件窗数 | STK窗数(移位后) | IoU |")
    ap("|---|---|---|---|---|---|---|---|")
    for i, t in enumerate(table, 1):
        ap("| %d | `%s` | %s | %s × %s | %s × %s | %s | %s | %s |" % (
            i, t["key"], t["group"], t["observer"], t["target"],
            t["stkObserver"], t["stkTarget"], t["softWin"], t["stkWin"], t["iou"]))
    ap("")
    ap("**chain 2 行不进包**：`chain-W`、`chain-W2` 的 STK 侧是“STK04 A2 导出区间 ∩ 覆盖窗 W”的"
       "**后处理结果**（对比数据.csv 备注“无新增 STK 计算”），无专属 STK04 文件，故不在"
       "“key ↔ STK04 文件一一对应”范围内；复验请按 `对比明细.md` chain 两节与 "
       "`results/our/STK03-chain-*` 证据进行。")
    ap("")
    ap("## ③ 手动对比步骤")
    ap("")
    ap("1. **取 STK 区间**（二选一）：")
    ap("   - 直接读本包 `<key>.stk.txt`——头部 `ScenarioFile / Pair / Constraints / Windows / TotalSec`，"
       "随后每行一个区间：`001  27 Dec 2026 10:58:31.701 -> 27 Dec 2026 11:00:45.564  133.863s`（UTC）；")
    ap("   - 或在 STK 11 中 **File → Load Scenario** 指向 `results/stk/stk-save/` 下对应 `.sc`"
       "（整目录在位，见 §1 加载注意），选中观测星与目标对象重算 Access"
       "（对象约束已按场景装载，勿改动；A1 的方位窗 (90,270] 无法在 STK 表达，重算仍为方位超集）。")
    ap("2. **取软件窗**：打开 `<key>.our.json`，`windows[]` 为软件窗（`startUtc`/`endUtc` 为 UTC ISO 毫秒，"
       "附 epoch 秒便于秒差计算）；`windowCount`/`totalDurationSec` 应与 CSV 该行一致（生成时已断言）。")
    ap("3. **逐段对照**：两侧窗数一致的对（91 键中 82+1 键，见 `.our.json` 与 `.stk.txt` 头部 Windows），"
       "把 `<key>.stk.txt` 第 n 行与 `.our.json` windows[n-1] 的起止相减"
       "（Δ=STK−软件，秒；STK 为基准）；窗数不一致的对（如 A1-4436 软件 3 / STK 10），"
       ".stk.txt 保留 STK 全部区间，匹配关系以 `对比明细.md` 该键节的 1:1 匹配表为准逐段核对。"
       "**C 组例外**：STK 窗起点先 +300 s（preGuard 对齐，终点不移）再相减"
       "（`<key>.inputs.json` 的 `alignmentNotes` 已写入该键适用的全部注意项）。")
    ap("4. **判定基准**：本包用于人工抽验复现；全量窗级判定（1:1 匹配/IoU/边界差）以 "
       "`对比明细.md` 对应 `### <key>` 节与 `对比数据.csv` 行为准。")
    ap("5. **同参复算**（可选）：`<key>.inputs.json` 给出两侧端点、请求参数、约束逐值、"
       "TLE/根数与场景文件——在任何一侧重算时按其逐项装载即得同参条件。")
    ap("")
    ap("## ④ 精度摘要（引自 测试报告.md §0/§4，2026-12-27）")
    ap("")
    ap("- **规模**：90 对 Access 全量逐对对比（A1 10 + A2 50 + C 12 + B 12 + D 6）+ chain 2 行 = 92 行；"
       "两侧窗口总数 软件 1068 / STK 1084。")
    ap("- **窗数一致性**：82/90 对窗数完全一致；6 对不一致全部逐条归因闭环（D-az 方位超集 / D-sun 本影豁免 / "
       "D-prop 传播口径 / 软件 10 s 最小事件弧），未匹配窗仅 16 条（STK 侧）。")
    ap("- **边界精度**：1057 个 1:1 匹配窗，中位最大边界差 **1.082 s**（61 对有窗对），平均 4.016 s；"
       "≥10 s 的仅 7 对且全部归因已登记。")
    ap("- **重叠率**：62 个非空对 IoU 平均 **0.977**，最小 0.310（A1-4436，STK 方位超集所致，D-az）。")
    ap("- **路径 C（下传）**：12/12 链路窗数一致、69/69 窗全 1:1 匹配、边界差 ≤1.07 s——T30 P2 在同值同语义口径下未复现。")
    ap("- **路径 B/D 弹道域**：BMISSILE 6 对与 DCONE 6 对（offset 0）两侧同 0；地面点 1 窗边界 ±6.6 s（D-prop 量级）；"
       "蓝方星时长差仅 3.7 s（软件 3 相邻窗=STK 1 连续弧）。")
    ap("- **D-offset（DCONE_T500，STK07）**：软件 T+500 一窗 177 s（00:33:14~00:36:11，A0176）vs STK 0 窗——"
       "归因闭环：贴环形锥内边界临界窗 × 两侧系统性传播差 +0.48°~+0.51°（D-prop 同族），见 `STK07-offset-compare.md` §4。")
    ap("- **诚实性登记**：STK03/04/05 的 12 对导弹 Access（BMISSILE 6 + DCONE 6）STK 侧导弹对象未装载弹道星历"
       "（Rocket 传播器，`STK07-offset-compare.md` §2），证据力降级为“两侧同 0”；DCONE offset-0 已由 v9 真星历复算"
       "补强（仍 0 窗），BMISSILE 6 对复跑列为遗留。")
    ap("")
    ap("## ⑤ 生成与自查")
    ap("")
    ap("- 生成命令：`python -I scripts/stk08_build_manual_pack.py`（在交付目录内运行）。")
    ap("- 脚本内置断言：CSV 92 行（90 进包 + 2 chain）；90 个 STK导出文件存在且文件内窗数=STK原始窗数列；"
       "每键抽取窗数=软件窗数列、时长和=软件总时长s（±0.01s）；%d 键 × 3 文件齐全且 `.stk.txt` 逐字节一致；"
       "DCONE_T500 软件侧恰 1 窗（00:33:14~00:36:11，177 s）、STK 头 Windows=0。" % n)
    ap("- 覆盖组：A1=%d、A2=%d、C=%d、B（BMISSILE/BBLUE/BGPOINT）=%d、DCONE=%d（含 T500 1 键）。"
       % (groups_seen.get("A1", 0), groups_seen.get("A2", 0), groups_seen.get("C", 0),
          groups_seen.get("BMISSILE", 0) + groups_seen.get("BBLUE", 0) + groups_seen.get("BGPOINT", 0),
          groups_seen.get("DCONE", 0) + 1))
    ap("- 时间格式：`.our.json` 统一为 `YYYY-MM-DDTHH:MM:SS.mmmZ`（源文件两种写法均已无损解析）；"
       "`.stk.txt` 保留 STK 原文（`DD Mon YYYY HH:MM:SS.mmm`，UTC）。")
    Path(OUT / "README.md").write_text("\n".join(lines) + "\n", encoding="utf-8")


if __name__ == "__main__":
    main()
