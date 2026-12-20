# 窗口计算说明第四版的文稿一致性检查：报告中的关键数值必须能在探针原始输出中找到，
# 同时检查 Markdown 表格列数、相对链接和已知错字。只读，不修改任何文件。
import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__)))))
DOC = os.path.join(ROOT, "docs", "空间目标与地面目标可见窗口计算逻辑.md")
RUNTIME = os.path.join(ROOT, "verification", "runtime", "window-logic-20261217")


def read(path, encoding="utf-8", errors="strict"):
    with open(path, "rb") as handle:
        data = handle.read()
    try:
        return data.decode(encoding)
    except UnicodeDecodeError:
        # 控制台重定向写出的文件可能采用系统代码页；只取其中的 ASCII 汇总行做比对。
        return data.decode("gbk", errors=errors)


doc = read(DOC)
space_fov = read(os.path.join(RUNTIME, "space-probe-fov.out"))
ground_fov = read(os.path.join(RUNTIME, "ground-probe-fov.out"))
downlink = read(os.path.join(RUNTIME, "downlink-probe-new.out"))
sun = read(os.path.join(RUNTIME, "sun-compare.out"))
cross = read(os.path.join(RUNTIME, "crosscheck.out"), encoding="utf-8", errors="replace")

problems = []

# 1. 数值取证：每项 (报告中的文本, 应出现在哪份输出中)。
evidence = [
    # 空间目标（fov 57.5/120 新口径）：分组与弧段
    ("Group=GROUND best=-300 bestVisibleDurationSec=0", space_fov),
    ("Group=SPACE best=-300 bestVisibleDurationSec=2743", space_fov),
    ("[00:01:12..00:39:19) [01:13:12..01:20:48) arcs=2 sum=2743", space_fov),
    ("[00:05:00..00:39:19) [01:13:12..01:20:48) arcs=2 sum=2515", space_fov),
    # 空间目标：第 2359 秒单点（几何量与旧口径一致，判定随视场变化）
    ("pA_km = (+3926.725527307, -5316.163651623, +2210.936283191)", space_fov),
    ("L_unit_RTN = (-0.023168123, -0.999731500, +0.000408535)", space_fov),
    ("geometry 1360.675997 km, az 179.9765864, el -1.3275545, sun 89.9801109, rate 0.0611351", space_fov),
    ("sample[GROUND] visible=false", space_fov),
    ("sample[SPACE] visible=false", space_fov),
    # 空间目标：fov 口径采样边界
    ("  1279  1189.0910   179.9976  -0.000576  0.060692  127.3638 SUNLIT SUNLIT false true", space_fov),
    ("  4392  1690.3740   179.9883  -3.538462  0.060983   56.4276 UMBRA  SUNLIT false true", space_fov),
    ("  4848  1764.1899   180.0099  -4.000146  0.060918   71.6810 UMBRA  UMBRA  false false", space_fov),
    # 地面目标（fov 57.5/120）：搜索结果与弧段
    ("type=GROUND bestOffset=+2450 s bestLaunchUtc=2026/07/01 08:37:50.000 bestTotal=621.9 s withWindows=174 offsets=[+1370, +3100]", ground_fov),
    ("+2440->559.9 +2450->621.9 +2460->581.9", ground_fov),
    ("arc SAT-A SAT-A-P1(GROUND) #1 rel=[0.0 s, 318.0 s] dur=318.0 s points=319 utc=[2026/07/01 08:37:50.000, 2026/07/01 08:43:08.000]", ground_fov),
    ("arc SAT-A SAT-A-P1(GROUND) #2 rel=[754.0 s, 841.0 s] dur=87.0 s points=88 utc=[2026/07/01 08:50:24.000, 2026/07/01 08:51:51.000]", ground_fov),
    ("arc SAT-B SAT-B-P1(GROUND) #1 rel=[639.0 s, 855.9 s] dur=216.9 s points=218 utc=[2026/07/01 08:48:29.000, 2026/07/01 08:52:05.900]", ground_fov),
    ("type=SPACE bestOffset=+2780 s bestLaunchUtc=2026/07/01 08:43:20.000 bestTotal=262.0 s withWindows=101 offsets=[+1950, +3100]", ground_fov),
    ("type=SPACE bestOffset=+2880 s bestLaunchUtc=2026/07/01 08:45:00.000 bestTotal=244.0 s withWindows=96 offsets=[+1980, +3100]", ground_fov),
    # 地面目标：+2450 SAT-A 单点表（视场边界 753/754）
    ("      0.0 2026/07/01 08:37:50.000   38.7000   111.5700     1600.0 |  3433.963   57.241  335.5526  -32.7591  141.5226  0.00000 true | true false false", ground_fov),
    ("    753.0 2026/07/01 08:50:23.000   41.6639    89.3222    68794.4 |  3068.607   57.505  173.9289  -32.4945   67.9652  0.05092 true | false false false", ground_fov),
    ("    754.0 2026/07/01 08:50:24.000   41.6649    89.2916    67237.1 |  3076.200   57.498  173.9021  -32.5022   67.9141  0.05108 true | true false false", ground_fov),
    ("    841.0 2026/07/01 08:51:51.000   41.7215    86.6307     1583.3 |  3724.929   57.498  171.9752  -32.5020   63.0152  0.06003 true | true false false", ground_fov),
    ("    842.0 2026/07/01 08:51:52.000   41.7218    86.6001     1491.4 |  3732.322   57.502  171.9567  -32.4977   62.9563  0.06002 true | false false false", ground_fov),
    # 地面目标：阶段约束
    ("arc SAT-A SAT-A-P4(GROUND) #1 rel=[0.0 s, 60.0 s] dur=60.0 s points=61", ground_fov),
    ("arc SAT-B SAT-B-P4(GROUND) #1 rel=[800.0 s, 855.9 s] dur=55.9 s points=57", ground_fov),
    # 地面目标：俯仰普查（与旧口径一致）
    ("satellite=SAT-A samplesInRange=85959 elevationMin=-74.9231 elevationMax=-17.4710 samplesInsideDefaultSpaceElevation[-4,60]=0", ground_fov),
    ("satellite=SAT-B samplesInRange=55444 elevationMin=-83.6588 elevationMax=-17.7084 samplesInsideDefaultSpaceElevation[-4,60]=0", ground_fov),
    # 地面目标：第 754 秒完整中间量
    ("    pSat_km = (-3940.406257059, +806.026721422, +6381.059976367)", ground_fov),
    ("    L_unit_RTN = (-0.537332127, -0.838598725, +0.089589975)", ground_fov),
    ("    losSunCos=3.7599547948642530e-01 losPrevCos=9.9999960254960200e-01", ground_fov),
    # 地面站：下传（与载荷无关，输出不变）
    ("station lon=116.00 lat=40.00 h=50 m; configuredMinElevation=10.0 deg effectiveMinElevation=5.0 deg maxElevation=90.0 deg", downlink),
    ("4 2026-01-01T16:46:25Z 2026-01-01T16:52:22Z 357.0 13.0686 5.0114 UMBRA UMBRA", downlink),
    ("1 2026-01-01T16:41:25Z 2026-01-01T16:52:22Z 657.0 5.0262 5.0114 UMBRA UMBRA", downlink),
    # 太阳模型对比
    ("SUMMARY samples=14 minDeg=0.000595 maxDeg=0.011353 minRad=1.038e-05 maxRad=1.982e-04", sun),
    # 独立核算
    ("SUMMARY checks=26 passed=26 failed=0", cross),
]
def squeeze(text):
    """忽略空白宽度与换行符差异，只比较非空白片段。"""
    return " ".join(text.split())


for text, source in evidence:
    if squeeze(text) not in squeeze(source):
        problems.append("数值未在原始输出中找到: " + text)

# 2. Markdown 表格列数一致。
lines = doc.split("\n")
index = 0
tables = 0
while index < len(lines):
    if lines[index].startswith("|"):
        start = index
        while index < len(lines) and lines[index].startswith("|"):
            index += 1
        tables += 1
        counts = {len(re.findall(r"(?<!\\)\|", line)) for line in lines[start:index]}
        if len(counts) != 1:
            problems.append(f"表格列数不一致: 第 {start + 1} 行起 {counts}")
    else:
        index += 1

# 3. 相对链接目标存在。
for target in re.findall(r"\]\((\.\./[^)#]+)(?:#[^)]*)?\)", doc):
    if not os.path.exists(os.path.normpath(os.path.join(os.path.dirname(DOC), target))):
        problems.append("链接目标不存在: " + target)

# 4. 已知错字与遗留占位。
for bad in ["対空", "穗例", "TODO", "待补"]:
    if bad in doc:
        problems.append("发现错字或占位: " + bad)

print(f"evidence items={len(evidence)} tables={tables} docChars={len(doc)} problems={len(problems)}")
for problem in problems:
    print("  PROBLEM " + problem)
sys.exit(1 if problems else 0)
