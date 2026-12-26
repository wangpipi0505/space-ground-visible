# -*- coding: utf-8 -*-
"""STK03 ①：T30 弹道轨迹 CSV -> STK 外部星历 .e 文件。

源 CSV：verification/T30/stk-accuracy-20261222/ballistic-input/
  beijing_to_urumqi.csv  900s / 9001 点 / 0.1s 采样
  beijing_to_honolulu.csv 1800s / 18001 点 / 0.1s 采样
取 ECI(J2000) 位置/速度列（米 -> 千米），场景历元 2026-12-22T00:00:00Z（与 CSV t=0 对齐）。
.e 行格式：Time(sec) X(km) Y(km) Z(km) Vx(km/s) Vy(km/s) Vz(km/s)
"""
import csv
import os

BASE = os.path.dirname(os.path.abspath(__file__))
SRC = os.path.normpath(os.path.join(BASE, "..", "..", "..", "stk-accuracy-20261222", "ballistic-input"))

TRAJ = [
    ("beijing_to_urumqi.csv", "missile-urumqi.e"),
    ("beijing_to_honolulu.csv", "missile-honolulu.e"),
]

HEADER = """stk.v.4.3

BEGIN Ephemeris

NumberOfEphemerisPoints     {n}
ScenarioEpoch               22 Dec 2026 00:00:00.000000
InterpolationMethod         Lagrange
InterpolationOrder          5
DistanceUnit                Kilometers
CentralBody                 Earth
CoordinateSystem            J2000

EphemerisTimePosVel

# STK03 2026-12-26 generated from {src} ECI(J2000) columns (m -> km)
# t=0 aligned to 2026-12-22T00:00:00Z (CSV epoch, trajectories-manifest.json)
# Time (sec) X(km) Y(km) Z(km) Vx(km/sec) Vy(km/sec) Vz(km/sec)
"""

FOOTER = """
END Ephemeris
"""


def convert(src_name, dst_name):
    src = os.path.join(SRC, src_name)
    dst = os.path.join(BASE, dst_name)
    rows = []
    with open(src, newline="") as f:
        reader = csv.reader(f)
        head = next(reader)
        ix = {name: i for i, name in enumerate(head)}
        c_t = ix["dt(ms)"]
        c_x, c_y, c_z = ix["ECI_X(m)"], ix["ECI_Y(m)"], ix["ECI_Z(m)"]
        c_vx, c_vy, c_vz = ix["ECI_Vx(m/s)"], ix["ECI_Vy(m/s)"], ix["ECI_Vz(m/s)"]
        for r in reader:
            if not r or not r[c_x]:
                continue
            t = float(r[c_t]) / 1000.0
            rows.append((t,
                         float(r[c_x]) / 1000.0, float(r[c_y]) / 1000.0, float(r[c_z]) / 1000.0,
                         float(r[c_vx]) / 1000.0, float(r[c_vy]) / 1000.0, float(r[c_vz]) / 1000.0))
    with open(dst, "w", newline="\n") as f:
        f.write(HEADER.format(src=src_name, n=len(rows)))
        for t, x, y, z, vx, vy, vz in rows:
            f.write("%.3f %.6f %.6f %.6f %.9f %.9f %.9f\n" % (t, x, y, z, vx, vy, vz))
        f.write(FOOTER)
    print(dst_name, "points:", len(rows), "t_end:", rows[-1][0])
    return rows


if __name__ == "__main__":
    all_rows = {}
    for s, d in TRAJ:
        all_rows[d] = convert(s, d)
    # 回验：起点/终点位置模长（km），应与 manifest 顶点/射程量级一致
    for d, rows in all_rows.items():
        r0 = sum(v * v for v in rows[0][1:4]) ** 0.5
        print(d, "t0 |r|=%.3f km" % r0, "first=", ["%.3f" % v for v in rows[0][1:7]])
