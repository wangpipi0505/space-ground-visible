# 窗口计算说明（2026-12-25 文档对齐版，T39）的文稿一致性检查：报告中的关键数值必须能在
# HEAD 复跑探针原始输出（*-t39.out）中找到，同时检查 Markdown 表格列数、相对链接和已知错字。
# 只读，不修改任何文件。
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
space = read(os.path.join(RUNTIME, "space-probe-t39.out"))
ground = read(os.path.join(RUNTIME, "ground-probe-t39.out"))
downlink = read(os.path.join(RUNTIME, "downlink-probe-t39.out"))
sun = read(os.path.join(RUNTIME, "sun-compare-t39.out"))
v4v2 = read(os.path.join(RUNTIME, "v4v2-t39.out"), encoding="utf-8", errors="replace")
cross = read(os.path.join(RUNTIME, "crosscheck.out"), encoding="utf-8", errors="replace")

problems = []

# 1. 数值取证：每项 (报告中的文本, 应出现在哪份输出中)。
evidence = [
    # 空间目标（对齐后口径）：分组与弧段
    ("Group=GROUND best=300 bestVisibleDurationSec=4421", space),
    ("Group=SPACE best=-300 bestVisibleDurationSec=2743", space),
    ("offset=   +0 s range=[00:00:00,01:30:00) [00:21:19..01:30:00) arcs=1 sum=4121", space),
    ("[00:01:12..00:39:19) [01:13:12..01:20:48) arcs=2 sum=2743", space),
    ("[00:05:00..00:39:19) [01:13:12..01:20:48) arcs=2 sum=2515", space),
    # 空间目标：光照分段（半影保守与本影豁免的直观样本）
    ("raw arc [1279 s, 4377 s) observer=阳照 target=阳照", space),
    ("raw arc [4377 s, 4392 s) observer=半影 target=阳照", space),
    ("raw arc [4392 s, 4656 s) observer=本影 target=阳照", space),
    ("  1279  1189.0910   179.9976  -0.000576  0.060692  127.3638 SUNLIT SUNLIT true true", space),
    ("  2359  1360.6760   179.9766  -1.327554  0.061135   89.9801 SUNLIT SUNLIT true false", space),
    ("  4391  1690.2121   179.9883  -3.537420  0.060984   56.4002 PENUMBRA SUNLIT true false", space),
    ("  4392  1690.3740   179.9883  -3.538462  0.060983   56.4276 UMBRA  SUNLIT true true", space),
    ("  4848  1764.1899   180.0099  -4.000146  0.060918   71.6810 UMBRA  UMBRA  true false", space),
    # 空间目标：第 2359 秒单点（矢量法角速度 + 太阳严格边界）
    ("pA_km = (+3926.725527307, -5316.163651623, +2210.936283191)", space),
    ("pB_km = (+2834.164904421, -5816.332552563, +2849.357402718)", space),
    ("vA_km_s = (+5.983260602, +2.927442270, -3.611730354)", space),
    ("vB_km_s = (+6.645629122, +1.749447237, -3.057184326)", space),
    ("L_unit_RTN = (-0.023168123, -0.999731500, +0.000408531)", space),
    ("losSunCos=3.4713071603721060e-04 losPrevCos=9.9999943074597750e-01", space),
    ("geometry 1360.675997 km, az 179.9765866, el -1.3275545, sun 89.9801109, rate 0.0611353, rateDiff 0.0611351", space),
    ("sample[GROUND] visible=true", space),
    ("sample[SPACE] visible=false", space),
    # 地面目标（对齐后口径）：搜索结果与弧段
    ("type=GROUND bestOffset=+2610 s bestLaunchUtc=2026/07/01 08:40:30.000 bestTotal=1328.9 s withWindows=180 offsets=[+1310, +3100]", ground),
    ("+2580->1280.9 +2590->1295.9 +2600->1314.9 +2610->1328.9 +2620->1316.9 +2630->1296.9 +2640->1281.9", ground),
    ("arc SAT-A SAT-A-P1(GROUND) #1 rel=[0.0 s, 289.0 s] dur=289.0 s points=290 utc=[2026/07/01 08:40:30.000, 2026/07/01 08:45:19.000]", ground),
    ("arc SAT-B SAT-B-P1(GROUND) #1 rel=[235.0 s, 665.0 s] dur=430.0 s points=431 utc=[2026/07/01 08:44:25.000, 2026/07/01 08:51:35.000]", ground),
    ("arc SAT-A SAT-A-P1(GROUND) #2 rel=[314.0 s, 750.0 s] dur=436.0 s points=437 utc=[2026/07/01 08:45:44.000, 2026/07/01 08:53:00.000]", ground),
    ("arc SAT-B SAT-B-P1(GROUND) #2 rel=[682.0 s, 855.9 s] dur=173.9 s points=175 utc=[2026/07/01 08:51:52.000, 2026/07/01 08:54:45.900]", ground),
    ("type=SPACE bestOffset=+2880 s bestLaunchUtc=2026/07/01 08:45:00.000 bestTotal=244.0 s withWindows=95 offsets=[+1980, +3100]", ground),
    ("type=SPACE bestOffset=+2780 s bestLaunchUtc=2026/07/01 08:43:20.000 bestTotal=262.0 s withWindows=100 offsets=[+1950, +3100]", ground),
    # 地面目标：阶段约束
    ("type=GROUND bestOffset=+2610 s bestLaunchUtc=2026/07/01 08:40:30.000 bestTotal=1444.8 s withWindows=180 offsets=[+1310, +3100]", ground),
    ("arc SAT-A SAT-A-P4(GROUND) #1 rel=[0.0 s, 60.0 s] dur=60.0 s points=61 utc=[2026/07/01 08:40:30.000, 2026/07/01 08:41:30.000] role=FINE_TRACKING phases=[BOOST]", ground),
    ("arc SAT-B SAT-B-P4(GROUND) #1 rel=[800.0 s, 855.9 s] dur=55.9 s points=57 utc=[2026/07/01 08:53:50.000, 2026/07/01 08:54:45.900] role=FINE_TRACKING phases=[REENTRY]", ground),
    ("arc SAT-B SAT-B-P2(SPACE) #1 rel=[804.0 s, 855.9 s] dur=51.9 s points=53", ground),
    # 地面目标：+2610/+2780 边界采样点表（方位右闭、距离闭边界、太阳严格、矢量角速度首点）
    ("      0.0 2026/07/01 08:40:30.000   38.7000   111.5700     1600.0 |  2647.310   54.379  324.9743  -35.6207  156.3196  0.10877 true | true false false", ground),
    ("    255.0 2026/07/01 08:44:45.000   40.1789   104.2708   478453.7 |  1083.852   47.011  270.2357  -42.9887  145.4809  0.44555 true | true false false", ground),
    ("    256.0 2026/07/01 08:44:46.000   40.1838   104.2416   481675.5 |  1080.251   47.082  269.6841  -42.9177  145.0458  0.44860 true | true true false", ground),
    ("    289.0 2026/07/01 08:45:19.000   40.3409   103.2752   584870.5 |  1000.972   50.962  250.4530  -39.0383  129.1437  0.52414 true | true true false", ground),
    ("    290.0 2026/07/01 08:45:20.000   40.3455   103.2459   587859.5 |   999.903   51.125  249.8623  -38.8748  128.6272  0.52525 true | false false false", ground),
    ("    314.0 2026/07/01 08:45:44.000   40.4545   102.5402   655926.6 |  1000.203   55.628  236.2438  -34.3723  116.1194  0.52325 true | true true false", ground),
    ("    373.0 2026/07/01 08:46:43.000   40.7042   100.7961   780411.6 |  1195.778   66.510  211.2885  -23.4896   90.1985  0.35109 true | true true false", ground),
    ("    374.0 2026/07/01 08:46:44.000   40.7082   100.7664   781860.4 |  1200.984   66.646  210.9768  -23.3537   89.8594  0.34764 true | true false false", ground),
    ("    750.0 2026/07/01 08:53:00.000   41.6608    89.4138    73583.0 |  3998.124   58.644  176.3004  -31.3563   60.1384  0.03646 true | true false false", ground),
    ("    751.0 2026/07/01 08:53:01.000   41.6619    89.3833    71967.4 |  4005.508   58.619  176.2749  -31.3808   60.1021  0.03661 true | false false false", ground),
    ("    478.0 2026/07/01 08:51:18.000   41.0829    97.6622   787203.4 |  1000.983   63.310  333.6613  -26.6896  150.3122  0.29720 true | true false false", ground),
    ("    479.0 2026/07/01 08:51:19.000   41.0861    97.6322   785850.2 |   993.733   63.078  333.5572  -26.9215  150.6103  0.30254 true | false false false", ground),
    ("t=374.0 GROUND clear=true rangeOK=true sunOK=true elOK=true azOK=true rateOK=true -> true", ground),
    ("t=374.0 SPACE  clear=true rangeOK=true sunOK=false elOK=true azOK=true rateOK=true -> false", ground),
    # 地面目标：第 289 秒完整中间量
    ("    pSat_km = (-4510.632168575, +2702.456286555, +5405.248090324)", ground),
    ("    vSat_km_s = (+1.254321523, -5.923174183, +4.017565802)", ground),
    ("    pTgt_km = (-4751.851881278, +2355.687308002, +4497.773783293)", ground),
    ("    L_km = (-241.219712703, -346.768978554, -907.474307031)", ground),
    ("    sun = (-0.159600917, +0.905745294, +0.392623242)", ground),
    ("    L_unit_RTN = (-0.629839359, -0.259877397, -0.731960464)", ground),
    ("    losSunCos=-6.3126728626998900e-01 losPrevCos=9.9995826158746180e-01", ground),
    # 地面目标：俯仰普查（默认对空无窗口的成因）
    ("satellite=SAT-A samplesInRange=85959 elevationMin=-74.9231 elevationMax=-17.4710 samplesInsideDefaultSpaceElevation[-4,60]=0", ground),
    ("satellite=SAT-B samplesInRange=55444 elevationMin=-83.6588 elevationMax=-17.7084 samplesInsideDefaultSpaceElevation[-4,60]=0", ground),
    ("best standard: offset=+2610 dur=1328.9 s | best cone57.5: offset=+2450 dur=621.9 s | best cone65: offset=+3030 dur=973.9 s", ground),
    # 地面站：下传（对齐期间零变化，V5 字节级对照基线）
    ("station lon=116.00 lat=40.00 h=50 m; configuredMinElevation=10.0 deg effectiveMinElevation=5.0 deg maxElevation=90.0 deg", downlink),
    ("4 2026-01-01T16:46:25Z 2026-01-01T16:52:22Z 357.0 13.0686 5.0114 UMBRA UMBRA", downlink),
    ("1 2026-01-01T16:41:25Z 2026-01-01T16:52:22Z 657.0 5.0262 5.0114 UMBRA UMBRA", downlink),
    # 太阳方向统一 DE405（岁差量级帧错位修正 + 星历差）
    ("SUMMARY samples=14 maxAnalyticVsProductionDeg=0.371649 maxTemeVsJ2000Deg=0.376435 maxAnalyticVsTemeDeg=0.011353", sun),
    # 球面三态地影（V4 一致性）与矢量角速度收敛（V2）
    ("model=spherical-tri-state gamma_deg=0.26666666666666666 Re_m=6378137 random_samples=1000 reference=disk-overlap-distance seed=20261225", v4v2),
    ("matched=1000 band_excluded=0 mismatched=0 (matched+band must equal 1000)", v4v2),
    ("1.076771e-03 (0.1077%)", v4v2),
    ("1.098597e-04 (0.0110%)", v4v2),
    ("BAND-MANUAL-REVIEW band-manual r_km=12756.3 alpha=29.704025701 beta=30.000000000 gamma=0.266666667 offset=-1_scan_step production=UMBRA reference=UMBRA", v4v2),
    # 独立核算
    ("SUMMARY checks=24 passed=24 failed=0", cross),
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
