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
space = read(os.path.join(RUNTIME, "space-probe.out"))
ground = read(os.path.join(RUNTIME, "ground-probe.out"))
downlink = read(os.path.join(RUNTIME, "downlink-probe.out"))
sun = read(os.path.join(RUNTIME, "sun-compare.out"))
cross = read(os.path.join(RUNTIME, "crosscheck.out"), encoding="utf-8", errors="replace")

problems = []

# 1. 数值取证：每项 (报告中的文本, 应出现在哪份输出中)。
evidence = [
    # 空间页：控制器分组结果
    ("Group=GROUND best=300 bestVisibleDurationSec=4421", space),
    ("Group=SPACE best=-300 bestVisibleDurationSec=2743", space),
    ("[00:21:19..01:25:00) arcs=1 sum=3821", space),
    ("[00:21:19..01:30:00) arcs=1 sum=4121", space),
    ("[00:21:19..01:35:00) arcs=1 sum=4421", space),
    ("[00:01:12..00:39:19) [01:13:12..01:20:48) arcs=2 sum=2743", space),
    ("[00:05:00..00:39:19) [01:13:12..01:20:48) arcs=2 sum=2515", space),
    # 空间页：第 2359 秒单点
    ("pA_km = (+3926.725527307, -5316.163651623, +2210.936283191)", space),
    ("L_km = (-1092.560622886, -500.168900940, +638.421119528)", space),
    ("L_unit_RTN = (-0.023168123, -0.999731500, +0.000408535)", space),
    ("losSunCos=3.4713071603721060e-04", space),
    ("losPrevCos=9.9999943074597750e-01", space),
    ("geometry 1360.675997 km, az 179.9765864, el -1.3275545, sun 89.9801109, rate 0.0611351", space),
    # 空间页：边界前后
    ("    71   999.8732   180.0000   1.679659  0.060208  116.0811 UMBRA  UMBRA  false false", space),
    ("    72  1000.0316   180.0000   1.678102  0.060209  116.1146 UMBRA  UMBRA  false true", space),
    ("  1278  1188.9345   179.9977   0.000714  0.060692  127.3846 SUNLIT SUNLIT false true", space),
    ("  1279  1189.0910   179.9976  -0.000576  0.060692  127.3638 SUNLIT SUNLIT true true", space),
    ("  2358  1360.5146   179.9766  -1.326395  0.061135   90.0208 SUNLIT SUNLIT true true", space),
    ("  2359  1360.6760   179.9766  -1.327554  0.061135   89.9801 SUNLIT SUNLIT true false", space),
    ("  4391  1690.2121   179.9883  -3.537420  0.060984   56.4002 SUNLIT SUNLIT true false", space),
    ("  4392  1690.3740   179.9883  -3.538462  0.060983   56.4276 UMBRA  SUNLIT true true", space),
    ("  4847  1764.0282   180.0098  -3.999169  0.060918   71.6432 UMBRA  UMBRA  true true", space),
    ("  4848  1764.1899   180.0099  -4.000146  0.060918   71.6810 UMBRA  UMBRA  true false", space),
    # 地面页：四次搜索的汇总
    ("type=GROUND bestOffset=+2610 s bestLaunchUtc=2026/07/01 08:40:30.000 bestTotal=1328.9 s withWindows=180 offsets=[+1310, +3100]", ground),
    ("+2600->1314.9 +2610->1328.9 +2620->1316.9", ground),
    ("type=SPACE bestOffset=-500 s bestLaunchUtc=2026/07/01 07:48:40.000 bestTotal=0.0 s withWindows=0", ground),
    ("type=SPACE bestOffset=+2880 s bestLaunchUtc=2026/07/01 08:45:00.000 bestTotal=244.0 s withWindows=96", ground),
    ("rel=[33.0 s, 228.0 s] dur=195.0 s points=196", ground),
    ("rel=[585.0 s, 634.0 s] dur=49.0 s points=50", ground),
    ("type=SPACE bestOffset=+2780 s bestLaunchUtc=2026/07/01 08:43:20.000 bestTotal=262.0 s withWindows=101 offsets=[+1950, +3100]", ground),
    ("rel=[116.0 s, 280.0 s] dur=164.0 s points=165", ground),
    ("rel=[645.0 s, 743.0 s] dur=98.0 s points=99", ground),
    # 地面页：+2610 的对地弧段
    ("arc SAT-A SAT-A-P1(GROUND) #1 rel=[0.0 s, 289.0 s] dur=289.0 s points=290 utc=[2026/07/01 08:40:30.000, 2026/07/01 08:45:19.000]", ground),
    ("arc SAT-B SAT-B-P1(GROUND) #1 rel=[235.0 s, 665.0 s] dur=430.0 s points=431 utc=[2026/07/01 08:44:25.000, 2026/07/01 08:51:35.000]", ground),
    ("arc SAT-A SAT-A-P1(GROUND) #2 rel=[314.0 s, 750.0 s] dur=436.0 s points=437 utc=[2026/07/01 08:45:44.000, 2026/07/01 08:53:00.000]", ground),
    ("arc SAT-B SAT-B-P1(GROUND) #2 rel=[682.0 s, 855.9 s] dur=173.9 s points=175 utc=[2026/07/01 08:51:52.000, 2026/07/01 08:54:45.900]", ground),
    # 地面页：+2610 SAT-A 单点表
    ("      0.0 2026/07/01 08:40:30.000   38.7000   111.5700     1600.0 |  2647.310   54.379  324.9743  -35.6207  156.1814  0.00000 true | true false false", ground),
    ("    255.0 2026/07/01 08:44:45.000   40.1789   104.2708  478453.7 |  1083.852   47.011  270.2357  -42.9887  145.2870  0.44397 true | true false false", ground),
    ("    256.0 2026/07/01 08:44:46.000   40.1838   104.2416  481675.5 |  1080.251   47.082  269.6841  -42.9177  144.8528  0.44703 true | true true false", ground),
    ("    289.0 2026/07/01 08:45:19.000   40.3409   103.2752  584870.5 |  1000.972   50.962  250.4530  -39.0383  128.9780  0.52349 true | true true false", ground),
    ("    290.0 2026/07/01 08:45:20.000   40.3455   103.2459  587859.5 |   999.903   51.125  249.8623  -38.8748  128.4621  0.52465 true | false false false", ground),
    ("    314.0 2026/07/01 08:45:44.000   40.4545   102.5402  655926.6 |  1000.203   55.628  236.2438  -34.3723  115.9696  0.52381 true | true true false", ground),
    ("    373.0 2026/07/01 08:46:43.000   40.7042   100.7961  780411.6 |  1195.778   66.510  211.2885  -23.4896   90.0806  0.35279 true | true true false", ground),
    ("    374.0 2026/07/01 08:46:44.000   40.7082   100.7664  781860.4 |  1200.984   66.646  210.9768  -23.3537   89.7420  0.34933 true | true false false", ground),
    ("    750.0 2026/07/01 08:53:00.000   41.6608    89.4138   73583.0 |  3998.124   58.644  176.3004  -31.3563   60.1441  0.03639 true | true false false", ground),
    ("    751.0 2026/07/01 08:53:01.000   41.6619    89.3833   71967.4 |  4005.508   58.619  176.2749  -31.3808   60.1077  0.03654 true | false false false", ground),
    # 地面页：逐条件结果
    ("  t=256.0 GROUND clear=true rangeOK=true sunOK=true elOK=true azOK=true rateOK=true -> true", ground),
    ("  t=374.0 GROUND clear=true rangeOK=true sunOK=true elOK=true azOK=true rateOK=true -> true", ground),
    # 地面页：第 289 秒中间量
    ("    pSat_km = (-4510.632168575, +2702.456286555, +5405.248090324)", ground),
    ("    vSat_km_s = (+1.254321523, -5.923174183, +4.017565802)", ground),
    ("    pTgt_km = (-4751.851881278, +2355.687308002, +4497.773783293)", ground),
    ("    L_km = (-241.219712703, -346.768978554, -907.474307031)", ground),
    ("    prevL_km = (-239.284778155, -355.634988103, -905.826522405)", ground),
    ("    sun = (-0.165941907, +0.904790153, +0.392196459)", ground),
    ("    L_unit_RTN = (-0.629839359, -0.259877397, -0.731960464)", ground),
    ("    losSunCos=-6.2902138996541180e-01 losPrevCos=9.9995826158746180e-01", ground),
    # 地面页：阶段约束
    ("arc SAT-A SAT-A-P4(GROUND) #1 rel=[0.0 s, 60.0 s] dur=60.0 s points=61", ground),
    ("arc SAT-B SAT-B-P4(GROUND) #1 rel=[800.0 s, 855.9 s] dur=55.9 s points=57", ground),
    ("arc SAT-A SAT-A-P2(SPACE) #1 rel=[256.0 s, 289.0 s] dur=33.0 s points=34", ground),
    ("arc SAT-A SAT-A-P2(SPACE) #2 rel=[314.0 s, 373.0 s] dur=59.0 s points=60", ground),
    ("arc SAT-B SAT-B-P2(SPACE) #1 rel=[804.0 s, 855.9 s] dur=51.9 s points=53", ground),
    # 地面页：俯仰角普查
    ("satellite=SAT-A samplesInRange=85959 elevationMin=-74.9231 elevationMax=-17.4710 samplesInsideDefaultSpaceElevation[-4,60]=0", ground),
    ("satellite=SAT-B samplesInRange=55444 elevationMin=-83.6588 elevationMax=-17.7084 samplesInsideDefaultSpaceElevation[-4,60]=0", ground),
    # 独立核算
    ("SUMMARY checks=26 passed=26 failed=0", cross),
    # 地面站：下传探针（ANY 与 SHADOW）
    ("station lon=116.00 lat=40.00 h=50 m; configuredMinElevation=10.0 deg effectiveMinElevation=5.0 deg maxElevation=90.0 deg", downlink),
    ("1 2026-01-01T00:49:36Z 2026-01-01T00:55:40Z 364.0 12.0729 5.0049 SUNLIT SUNLIT", downlink),
    ("2 2026-01-01T02:41:35Z 2026-01-01T02:52:58Z 683.0 25.8725 5.0531 SUNLIT SUNLIT", downlink),
    ("3 2026-01-01T04:33:44Z 2026-01-01T04:45:37Z 713.0 30.5269 5.0086 SUNLIT SUNLIT", downlink),
    ("4 2026-01-01T16:46:25Z 2026-01-01T16:52:22Z 357.0 13.0686 5.0114 UMBRA UMBRA", downlink),
    ("5 2026-01-01T18:34:15Z 2026-01-01T18:46:29Z 734.0 34.0583 5.0450 UMBRA SUNLIT", downlink),
    ("6 2026-01-01T20:28:11Z 2026-01-01T20:38:24Z 613.0 21.8400 5.0429 UMBRA SUNLIT", downlink),
    ("7 2026-01-01T22:26:13Z 2026-01-01T22:30:49Z 276.0 9.9869 5.0245 SUNLIT SUNLIT", downlink),
    ("1 2026-01-01T16:41:25Z 2026-01-01T16:52:22Z 657.0 5.0262 5.0114 UMBRA UMBRA", downlink),
    ("2 2026-01-01T18:29:15Z 2026-01-01T18:45:51Z 996.0 5.0491 7.4600 UMBRA UMBRA", downlink),
    ("3 2026-01-01T20:23:11Z 2026-01-01T20:34:34Z 683.0 5.0033 17.7730 UMBRA UMBRA", downlink),
    ("4 2026-01-01T22:21:13Z 2026-01-01T22:23:18Z 125.0 5.0001 8.2257 UMBRA UMBRA", downlink),
    # 太阳模型对比探针
    ("2026-03-01 0.000595 1.038e-05", sun),
    ("2026-09-23 0.011353 1.982e-04", sun),
    ("SUMMARY samples=14 minDeg=0.000595 maxDeg=0.011353 minRad=1.038e-05 maxRad=1.982e-04", sun),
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
