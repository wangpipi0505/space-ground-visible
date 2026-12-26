# -*- coding: utf-8 -*-
"""STK07 ⑥偏移维：为 M-HONOLULU 生成 T+500s 移位 .e 外部星历。

方法（对应 STK07 事项要求"平移轨迹 CSV 时间列重生成 .e，头部历元同步移位"）：
- 轨迹数据行与 STK03 生成的 missile-honolulu.e 逐行一致（该文件由弹道 CSV
  beijing_to_honolulu.csv 的 ECI(J2000) 列生成，t=0 对应基准发射 2026-12-22T00:00:00Z）；
- 头部 ScenarioEpoch 同步移位 +500 s（00:00:00 -> 00:08:20），即 T+500 发射时刻；
- 时间列（相对历元）保持 0..1800 不变——绝对时间轴整体后移 500 s，
  与"时间列全部 +500、历元不变"严格等价（t_abs = ScenarioEpoch + t_rel）。
- 移位后星历覆盖绝对时间 00:08:20 ~ 00:38:20（发射后 30 min），
  软件侧 T+500 可见窗 00:33:14~00:36:11（相对发射 1494~1671 s）落于覆盖区间内。
"""
import os

BASE = os.path.dirname(os.path.abspath(__file__))
SRC = os.path.normpath(os.path.join(BASE, "..", "results", "stk", "missile-honolulu.e"))
DST = os.path.normpath(os.path.join(BASE, "..", "results", "stk", "missile-honolulu-t500.e"))

OLD_EPOCH = "ScenarioEpoch               22 Dec 2026 00:00:00.000000"
NEW_EPOCH = "ScenarioEpoch               22 Dec 2026 00:08:20.000000"

with open(SRC, "r") as f:
    lines = f.read().splitlines()

out = []
data_rows = 0
for ln in lines:
    if ln.startswith("ScenarioEpoch"):
        out.append(NEW_EPOCH)
    elif ln.startswith("# STK03 2026-12-26 generated"):
        # 原来源注释整行替换为 STK07 移位说明（保持数据行不动）
        out.append("# STK07 2026-12-27 T+500s shifted copy of missile-honolulu.e (data rows identical)")
        out.append("# ScenarioEpoch shifted +500s: launch 2026-12-22T00:08:20Z (offset +500)")
        out.append("# Equivalent to regenerating from beijing_to_honolulu.csv with epoch 00:08:20")
    elif ln.startswith("# t=0 aligned to"):
        out.append("# t=0 aligned to new epoch 2026-12-22T00:08:20Z (absolute time = epoch + t)")
    elif ln.startswith("#"):
        out.append(ln)
    else:
        s = ln.strip()
        if s and s[0].isdigit():
            # 数据行：逐行原样复制（时间列相对新历元不变），校验首列为数值时刻
            float(s.split()[0])
            data_rows += 1
        out.append(ln)

with open(DST, "w", newline="\n") as f:
    f.write("\n".join(out) + "\n")

print("written:", DST)
print("data rows:", data_rows)
# 自检：头部历元与首尾数据行
with open(DST, "r") as f:
    chk = f.read().splitlines()
for ln in chk:
    if ln.startswith("ScenarioEpoch") or ln.startswith("NumberOfEphemerisPoints"):
        print(ln)
first = [l for l in chk if l and l[0].isdigit()]
print("first row:", first[0])
print("last  row:", first[-1])
