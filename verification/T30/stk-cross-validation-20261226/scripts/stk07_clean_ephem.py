# -*- coding: utf-8 -*-
"""STK07 v8：从 STK 官方样例对照修正 .e 头部格式，生成干净版外部星历。

STK07 诊断链（stk07-diag-prop.log）证明：
- 同一装载方法（卫星对象 ePropagatorStkExternal + Filename + Propagate）对 STK 官方样例
  Covariance_Example.e 装载成功（DP J2000 首点与样例逐位一致）；
- 对 STK03 生成的 missile-honolulu.e / missile-honolulu-t500.e 装载后无任何数据（静默失败）。
两者头部差异：STK03 版在 stk.v.4.3 头里多了官方 v4.3 样例没有的
`DistanceUnit Kilometers` 行与 EphemerisTimePosVel 段内 3 行 `#` 注释行——
解析器对非法/未知关键字静默拒绝整份星历（Filename 赋值只存字符串，不读文件）。

干净版头部：
- 变体 X：stk.v.4.3，无 DistanceUnit 行，无注释行（v4.3 默认单位即公里）；
- 变体 Y：stk.v.5.0，保留 DistanceUnit Kilometers，无注释行（v5.0 官方样例先例）。
数据行与 STK03 版逐行相同（取自弹道 CSV ECI 列）。
"""
import os

BASE = os.path.dirname(os.path.abspath(__file__))
SRC_DIR = os.path.normpath(os.path.join(BASE, "..", "results", "stk"))

def data_rows(path):
    rows = []
    with open(path, "r") as f:
        in_body = False
        for ln in f.read().splitlines():
            s = ln.strip()
            if s == "EphemerisTimePosVel":
                in_body = True
                continue
            if s == "END Ephemeris":
                break
            if in_body and s and not s.startswith("#"):
                float(s.split()[0])  # 校验首列为时刻
                rows.append(ln)
    return rows

def write_variant(path, rows, version, with_distance_unit, epoch):
    head = ["stk.v.%s" % version, "", "BEGIN Ephemeris", "",
            "NumberOfEphemerisPoints     %d" % len(rows)]
    if version == "5.0":
        head.append("ScenarioEpoch               %s" % epoch.replace(".000000", ".000000000"))
    else:
        head.append("ScenarioEpoch               %s" % epoch)
    head += ["InterpolationMethod         Lagrange",
             "InterpolationOrder          5"]
    if with_distance_unit:
        head.append("DistanceUnit                Kilometers")
    head += ["CentralBody                 Earth",
                     "CoordinateSystem            J2000",
                     "",
                     "EphemerisTimePosVel",
                     ""]
    with open(path, "w", newline="\n") as f:
        f.write("\n".join(head))
        for r in rows:
            f.write(r + "\n")
        f.write("\nEND Ephemeris\n")
    print("written", path, "rows", len(rows))

rows_h = data_rows(os.path.join(SRC_DIR, "missile-honolulu.e"))
rows_ht = data_rows(os.path.join(SRC_DIR, "missile-honolulu-t500.e"))

# 变体 X：stk.v.4.3、无 DistanceUnit、无注释（主选）
write_variant(os.path.join(SRC_DIR, "missile-honolulu-clean.e"), rows_h, "4.3", False, "22 Dec 2026 00:00:00.000000")
write_variant(os.path.join(SRC_DIR, "missile-honolulu-t500-clean.e"), rows_ht, "4.3", False, "22 Dec 2026 00:08:20.000000")
# 变体 Y：stk.v.5.0、带 DistanceUnit、无注释（备选）
write_variant(os.path.join(SRC_DIR, "missile-honolulu-t500-clean50.e"), rows_ht, "5.0", True, "22 Dec 2026 00:08:20.000000")

# 自检：首行/尾行
for fn in ("missile-honolulu-clean.e", "missile-honolulu-t500-clean.e", "missile-honolulu-t500-clean50.e"):
    with open(os.path.join(SRC_DIR, fn)) as f:
        lines = f.read().splitlines()
    body = [l for l in lines if l and l[0].isdigit()]
    print(fn, "epoch-line:", [l for l in lines if l.startswith("ScenarioEpoch")][0])
    print("  first:", body[0])
    print("  last :", body[-1])
