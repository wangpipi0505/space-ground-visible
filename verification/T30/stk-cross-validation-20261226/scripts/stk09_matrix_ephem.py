# -*- coding: utf-8 -*-
"""STK09 格式/采样矩阵实验的 4 份载具星历（诊断专用，均注明用途）。

已确证事实：
- DP 装载（DataProviders 'Cartesian Position'）对 stk.v.5.0+DistanceUnit Kilometers 的
  clean50 文件逐位正确（v9 单位校验通过），但 ACCESS 对其恒为 0 窗；
- ACCESS 对官方 stk.v.4.3（米制、无 DistanceUnit 行）历元重标版 COVCTRL 出 2 窗；
- 全约束关闭（stage0）下导弹载具仍 0 窗 => 不是约束判定，是星历文件本身被 ACCESS 路径拒绝。

本脚本生成 4 份变量分离文件（只改格式/采样，不改变物理轨迹）：
1) missile-urumqi-m43.e   —— 原始 .e 数据行 x1000（km->m），stk.v.4.3 头、无 DistanceUnit 行
                             （=官方 EphemerisTimePosVel_Example.e 的米制约定），0.1s 采样；
2) missile-urumqi-km60.e  —— 原始 .e 每 60s 抽 1 行（0,60,...,900 共 16 行，数值原样），
                             stk.v.5.0+DistanceUnit Kilometers 头不变（采样密度变量）；
3) ctrl-covariance-km50.e —— 官方样例数据行 ÷1000（m->km，物理轨迹不变），
                             stk.v.5.0+DistanceUnit Kilometers 头（格式变量，与 clean50 同格式）；
4) ctrl-covariance-relabel.e 已存在（官方 v4.3 米制 60s，2 窗正控），不重生成。
DP 单位校验值三者均与既有结论一致（x=-4355.672929 / -6450.33924560369 km 显示值）。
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
            if s.startswith("Covariance") or s.startswith("END"):
                break
            if in_body and s and not s.startswith("#"):
                float(s.split()[0])
                rows.append(ln)
    return rows

def write_head(path, n, epoch9, v5):
    head = ["stk.v.5.0" if v5 else "stk.v.4.3", "", "BEGIN Ephemeris", "",
            "NumberOfEphemerisPoints     %d" % n]
    if v5:
        head.append("ScenarioEpoch               %s" % epoch9)
    else:
        head.append("ScenarioEpoch               %s" % epoch9.replace(".000000000", ".000000"))
    head += ["InterpolationMethod         Lagrange",
             "InterpolationOrder          5"]
    if v5:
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

EPOCH = "22 Dec 2026 00:00:00.000000000"

# 1) urumqi -> v4.3 米制（数据 x1000）
rows = data_rows(os.path.join(SRC_DIR, "missile-urumqi.e"))
mrows = []
for r in rows:
    t = r.split()
    mrows.append("%s %s %s %s %s %s %s" % (t[0],
                 "%.6f" % (float(t[1]) * 1000.0), "%.6f" % (float(t[2]) * 1000.0),
                 "%.6f" % (float(t[3]) * 1000.0), "%.9f" % (float(t[4]) * 1000.0),
                 "%.9f" % (float(t[5]) * 1000.0), "%.9f" % (float(t[6]) * 1000.0)))
rows = mrows
write_head(os.path.join(SRC_DIR, "missile-urumqi-m43.e"), len(rows), EPOCH, v5=False)
print("written missile-urumqi-m43.e rows", len(rows), "first:", rows[0])

# 2) urumqi -> v5.0+km 60s 抽稀（数据行原样，按 60s 步长抽取）
rows = data_rows(os.path.join(SRC_DIR, "missile-urumqi.e"))
keep = {}
for r in rows:
    t = float(r.split()[0])
    if abs(t / 60.0 - round(t / 60.0)) < 1e-9:
        keep[int(round(t))] = r
krows = [keep[i] for i in sorted(keep)]
assert len(krows) == 16 and keep[0].startswith("0.000") and keep[900].startswith("900.000"), len(krows)
rows = krows
write_head(os.path.join(SRC_DIR, "missile-urumqi-km60.e"), len(rows), EPOCH, v5=True)
print("written missile-urumqi-km60.e rows", len(rows), "first:", rows[0])

# 3) covctrl -> v5.0+km（数据 ÷1000，m->km，物理轨迹不变）
rows = data_rows(os.path.join(SRC_DIR, "ctrl-covariance-relabel.e"))
krows = []
for r in rows:
    t = r.split()
    vals = ["%.11g" % (float(x) / 1000.0) for x in t[1:]]
    krows.append(" ".join([t[0]] + vals))
assert len(krows) == 361
rows = krows
write_head(os.path.join(SRC_DIR, "ctrl-covariance-km50.e"), len(rows), EPOCH, v5=True)
print("written ctrl-covariance-km50.e rows", len(rows), "first:", rows[0])

# 自检
for fn, first_exp in (("missile-urumqi-m43.e", "-4355672.929000"),
                      ("missile-urumqi-km60.e", "-4355.672929"),
                      ("ctrl-covariance-km50.e", "-6450.3392456037")):
    with open(os.path.join(SRC_DIR, fn)) as f:
        lines = f.read().splitlines()
    body = [l for l in lines if l and l[0].isdigit()]
    ok = body[0].split()[1].startswith(first_exp[:12])
    print(fn, "rows", len(body), "epoch:", [l for l in lines if l.startswith("ScenarioEpoch")][0])
    print("   first:", body[0][:90], "check:", ok)
