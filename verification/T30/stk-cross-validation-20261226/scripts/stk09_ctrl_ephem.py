# -*- coding: utf-8 -*-
"""STK09 正控实验输入：官方样例星历的历元重标版（控制变量专用，非弹道数据）。

目的：本项目所有 STK Access 中，StkExternal（stk.v.5.0/.4.3 外部星历）承载的目标
从未产生过正窗口（BMISSILE 6 对、DCONE offset-0、DCONE T500 均 0 窗），而 SGP4/
经典根数目标（CARBSAR_COPY、A2 目标）均有窗口。需要一个"确定能出窗"的 StkExternal
正控目标来判定：0 窗是 StkExternal 目标装载/可用性机制问题，还是几何/约束判定结果。

方法：取 STK 官方训练样例 Covariance_Example.e（stk07-diag-prop.log 已实证本环境可
装载、DP 首点逐位一致）的数据行原样保留，仅把 ScenarioEpoch 从 01 Jul 2006 12:00:00
重标为场景周期内 22 Dec 2026 00:00:00（样例跨度 0~21600s，覆盖场景全周期 2h）。
头部与其官方格式逐字段一致（stk.v.4.3、无 DistanceUnit 行=按米解析，样例数据本为米）。
文件用途仅限 STK09 正控实验，不进入任何对比数值。
"""
import os

BASE = os.path.dirname(os.path.abspath(__file__))
SRC = r"C:\Program Files\AGI\STK 11\Help\stktraining\text\Covariance_Example.e"
DST = os.path.normpath(os.path.join(BASE, "..", "results", "stk", "ctrl-covariance-relabel.e"))

with open(SRC, "r") as f:
    text = f.read()

old_epoch = "ScenarioEpoch               01 Jul 2006 12:00:00.000000"
new_epoch = "ScenarioEpoch               22 Dec 2026 00:00:00.000000"
assert old_epoch in text, "official sample epoch line not found"
out = text.replace(old_epoch, new_epoch)
assert out != text

# 数据行数与首末行自检（与官方文件一致，仅历元变化）。
# 文件含 EphemerisTimePosVel（361 行 7 列）与协方差块（361 行 6 列），自检按 7 列行计数。
def data_rows(t):
    rows = []
    in_body = False
    for ln in t.read().splitlines() if hasattr(t, "read") else t.splitlines():
        s = ln.strip()
        if s.startswith("EphemerisTimePosVel"):
            in_body = True
            continue
        if s.startswith("Covariance") or s.startswith("END"):
            break
        if in_body and s and not s.startswith("#"):
            toks = s.split()
            if len(toks) == 7:
                float(toks[0])
                rows.append(ln)
    return rows

rows_src = data_rows(text)
rows_dst = data_rows(out)
assert rows_src == rows_dst and len(rows_dst) == 361, ("row mismatch", len(rows_dst))
print("rows:", len(rows_dst))
print("epoch line:", [l for l in out.splitlines() if l.startswith("ScenarioEpoch")][0])

with open(DST, "w", newline="\n") as f:
    f.write(out)
print("written", DST)
