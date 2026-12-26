# -*- coding: utf-8 -*-
"""STK09：按 STK07 v9 最终方法生成 MISSILE_URUMQI 的干净版外部星历（offset-0）。

背景（STK07-offset-compare.md §2 九轮迭代结论）：
- STK03 生成的 missile-urumqi.e 是 stk.v.4.3 头 + DistanceUnit 行 + # 注释行，
  STK 11 解析器对非法/未知关键字静默拒绝整份星历（v6-v8 实证）；
- stk.v.4.3 去 DistanceUnit 后虽可装载但数值按米解析（v8 单位陷阱）；
- 最终方法 v9：stk.v.5.0 头 + DistanceUnit Kilometers + 数据行逐行不变。

本脚本生成 results/stk/missile-urumqi-clean50.e（数据行取自 missile-urumqi.e，
跳过 # 注释行，逐行原样保留），并对既有 missile-honolulu-clean50.e 做数据行
完整性自检（与 missile-honolulu.e 数据行逐行比对）。两份 .e 的 t=0 首点位置
相同（北京发射点 x=-4355.672929 km），STK09 脚本对两者做同一 DP 首点单位校验。
"""
import os
import hashlib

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


def rows_digest(rows):
    return hashlib.sha256("\n".join(rows).encode("utf-8")).hexdigest()


def write_clean50(path, rows, epoch):
    head = ["stk.v.5.0", "", "BEGIN Ephemeris", "",
            "NumberOfEphemerisPoints     %d" % len(rows),
            "ScenarioEpoch               %s" % epoch.replace(".000000", ".000000000"),
            "InterpolationMethod         Lagrange",
            "InterpolationOrder          5",
            "DistanceUnit                Kilometers",
            "CentralBody                 Earth",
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


rows_u = data_rows(os.path.join(SRC_DIR, "missile-urumqi.e"))
write_clean50(os.path.join(SRC_DIR, "missile-urumqi-clean50.e"), rows_u,
              "22 Dec 2026 00:00:00.000000")

# 完整性自检 1：新生成的 clean50 数据行必须与源文件数据行逐行一致
rows_u2 = data_rows(os.path.join(SRC_DIR, "missile-urumqi-clean50.e"))
assert rows_u2 == rows_u, "urumqi clean50 data rows differ from source"
print("CHECK urumqi rows identical:", len(rows_u), "digest", rows_digest(rows_u))

# 完整性自检 2：既有 honolulu-clean50（STK07 v9 已装载通过）数据行与原始 .e 一致
rows_h = data_rows(os.path.join(SRC_DIR, "missile-honolulu.e"))
rows_h50 = data_rows(os.path.join(SRC_DIR, "missile-honolulu-clean50.e"))
print("CHECK honolulu rows identical:", rows_h == rows_h50,
      len(rows_h50), "digest", rows_digest(rows_h50))

# 自检 3：首行/尾行与头部
for fn in ("missile-urumqi-clean50.e", "missile-honolulu-clean50.e"):
    with open(os.path.join(SRC_DIR, fn)) as f:
        lines = f.read().splitlines()
    body = [l for l in lines if l and l[0].isdigit()]
    print(fn, "epoch:", [l for l in lines if l.startswith("ScenarioEpoch")][0])
    print("  first:", body[0])
    print("  last :", body[-1])
