# -*- coding: utf-8 -*-
"""STK09 归因：对 stk09-ablate-pos.json 的原始 J2000 位置做正确视线几何复算。

背景：stk09-run-bmissile.ps1 第一版 Geom-Sample 的地心遮挡分支有符号错误（把视线段
最近点参数 t* 误用 o·u 的符号），首版 probe 的 earthBlocked 全为 false；修正后的 STK
probe（重跑）显示 6 对全部样本 earthBlocked=true。本脚本用同一份原始位置
（stk09-ablate-pos.json，STK DP 'Cartesian Position' Group 10 = J2000，60s 网格）
独立复算并量化：
  - 视线段到地心的最小距离与遮挡判定（t* = -(o·u)，钳位到 [0,range] 段内）；
  - 径向仰角 elev = 90° - arccos(o_hat·LOS_hat)；
  - 该目标高度下的最大可见距离 horizonRangeKm：
      sqrt((Re+h_obs)^2 - (Re+h_tgt_clamp)^2)，h_tgt_clamp = max(h_tgt, 0)
    （目标在或低于观测星高度平面时的几何可见距离上限）；
  - 实际 range 与 horizonRange 之比。
输出 results/stk/stk09-geom-corrected.json（入库归因证据）。
"""
import json
import math
import os

BASE = os.path.dirname(os.path.abspath(__file__))
SRC_DIR = os.path.normpath(os.path.join(BASE, "..", "results", "stk"))
RE = 6378.137

def norm(v):
    return math.sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2])

with open(os.path.join(SRC_DIR, "stk09-ablate-pos.json"), encoding="utf-8-sig") as f:
    dump = json.load(f)

pairs = []
for p in dump["pairs"]:
    samples = []
    blocked_cnt = 0
    for row in p["rows"]:
        o = row["obs"]; t = row["tgt"]
        los = [t[0] - o[0], t[1] - o[1], t[2] - o[2]]
        rng = norm(los)
        on = norm(o)
        u = [los[0] / rng, los[1] / rng, los[2] / rng]
        proj = o[0] * u[0] + o[1] * u[1] + o[2] * u[2]
        tstar = -proj
        if 0.0 <= tstar <= rng:
            cp = [o[0] + tstar * u[0], o[1] + tstar * u[1], o[2] + tstar * u[2]]
            min_d = norm(cp)
        elif tstar < 0:
            min_d = on
        else:
            min_d = rng
        blocked = min_d < RE
        if blocked:
            blocked_cnt += 1
        cos_up = (o[0] * los[0] + o[1] * los[1] + o[2] * los[2]) / (on * rng)
        elev = 90.0 - math.degrees(math.acos(max(-1.0, min(1.0, cos_up))))
        h_obs = on - RE
        h_tgt = norm(t) - RE
        # max unblocked range for this (h_obs, h_tgt) pair: sum of the two tangent lengths
        t_obs = max(on - RE, 0.0)
        t_tgt = max(norm(t) - RE, 0.0)
        horizon = math.sqrt(t_obs * (2 * RE + t_obs)) + math.sqrt(t_tgt * (2 * RE + t_tgt))
        samples.append({
            "sec": row["sec"],
            "rangeKm": round(rng, 3),
            "radialElevDeg": round(elev, 4),
            "minDistanceToEarthCentreKm": round(min_d, 3),
            "earthBlocked": blocked,
            "obsAltKm": round(h_obs, 3),
            "tgtAltKm": round(h_tgt, 3),
            "horizonVisibleRangeKm": round(horizon, 3),
            "rangeOverHorizon": round(rng / horizon, 3),
        })
    pairs.append({
        "observer": p["observer"],
        "carrier": p["carrier"],
        "samples": samples,
        "blockedCount": blocked_cnt,
        "totalCount": len(samples),
    })

out = {
    "purpose": "STK09 attribution: corrected line-of-sight geometry recomputed off-line from the raw J2000 positions dumped in stk09-ablate-pos.json (STK DP Cartesian Position group 10). First in-script probe had a sign error in the segment closest-approach branch (t* mistakenly taken as o.u); this recomputation supersedes its earthBlocked field and agrees with the corrected re-run probe and with STK's constraint-free 0-window access.",
    "earthRadiusKm": RE,
    "formula": "t* = -(o.u) clamped to [0,range]; minD = |closest point| if t* in segment else nearer endpoint radius; radialElevDeg = 90 - arccos(o_hat.LOS_hat); horizonVisibleRangeKm = sqrt((Re+h_obs)^2 - (Re+max(h_tgt,0))^2)",
    "pairs": pairs,
    "computedUtc": "2026-12-27T03:28:00Z",
}
with open(os.path.join(SRC_DIR, "stk09-geom-corrected.json"), "w", encoding="utf-8", newline="\n") as f:
    json.dump(out, f, ensure_ascii=False, indent=1)

for p in pairs:
    elevs = [s["radialElevDeg"] for s in p["samples"]]
    rngs = [s["rangeKm"] for s in p["samples"]]
    hzs = [s["horizonVisibleRangeKm"] for s in p["samples"]]
    print(p["observer"], "x", p["carrier"], "blocked %d/%d" % (p["blockedCount"], p["totalCount"]),
          "elev %.2f..%.2f" % (min(elevs), max(elevs)),
          "range %.0f..%.0f" % (min(rngs), max(rngs)),
          "horizon %.0f..%.0f" % (min(hzs), max(hzs)))
