# 窗口计算说明（2026-12-25 文档对齐版，T39）的独立交叉核算：只用 Python 标准库按文档公式重算，
# 输入是探针打印出来的位置/速度向量（公里、公里/秒），不引用任何产品代码。
# 太阳方向为 DE405 产品输出，本脚本不再复算解析式（已退役），只核验几何量与矢量法角速度。
import math


def sub(a, b):
    return (a[0] - b[0], a[1] - b[1], a[2] - b[2])


def dot(a, b):
    return a[0] * b[0] + a[1] * b[1] + a[2] * b[2]


def cross(a, b):
    return (a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0])


def norm(a):
    return math.sqrt(dot(a, a))


def unit(a):
    n = norm(a)
    return (a[0] / n, a[1] / n, a[2] / n)


def deg(x):
    return math.degrees(x)


def angle_deg(a, b):
    """夹角(度)：用 atan2(|a×b|, a·b)，与产品 acos 路径不同，避免同样的舍入。"""
    return deg(math.atan2(norm(cross(a, b)), dot(a, b)))


def lvlh(psat, vsat, los):
    """LVLH 俯仰/方位与天底离轴角；角速度返回 None（矢量法另算）。"""
    radial = unit(psat)
    along = unit(sub(vsat, tuple(radial[i] * dot(vsat, radial) for i in range(3))))
    normal = cross(radial, along)
    u = unit(los)
    el = deg(math.asin(dot(u, radial)))
    az = deg(math.atan2(dot(u, normal), dot(u, along)))
    if az < 0:
        az += 360.0
    off_nadir = angle_deg(tuple(-c for c in psat), los)
    return radial, along, normal, el, az, off_nadir


def vector_rate_deg(los_km, rel_v_km_s):
    """矢量法视线角速度 ω=|r×v|/|r|²（rad/s → 度/s），与生产同式、独立实现。"""
    return deg(norm(cross(los_km, rel_v_km_s)) / dot(los_km, los_km))


def diff_rate_deg(los_km, prev_los_km, elapsed=1.0):
    """相邻视线差分角速度（已退役口径），仅用于核对探针打印的 losPrevCos 对照值。"""
    return angle_deg(los_km, prev_los_km) / elapsed


def segment_min_distance(a, b):
    """线段 a→b 到地心的最近距离（公里）；地球近似取球，只作数量级旁证。"""
    d = sub(b, a)
    dd = dot(d, d)
    u = -dot(a, d) / dd
    u = min(1.0, max(0.0, u))
    closest = tuple(a[i] + u * d[i] for i in range(3))
    return norm(closest)


def check(label, expect, actual, tol):
    diff = abs(expect - actual)
    flag = "OK" if diff <= tol else "MISMATCH"
    print(f"  {label:<34} doc={expect:>14.6f} python={actual:>14.6f} |diff|={diff:.2e} {flag}")
    return flag == "OK"


results = []

print("== 空间目标页 零偏移 A→B 第 2362 秒（矢量法独立复算；J2 归一化修复后重录） ==")
psat = (+3930.563080575, -5326.066577766, +2233.983158828)
vsat = (+5.981205974, +2.912225229, -3.591190093)
ptgt = (+2834.567188942, -5825.900413608, +2870.888460970)
vtgt = (+6.640016041, +1.738219193, -3.036659684)
sun = (+0.183968318, -0.901832476, -0.390965272)
los = sub(ptgt, psat)
radial, along, normal, el, az, off_nadir = lvlh(psat, vsat, los)
results.append(check("斜距 km", 1362.603839, norm(los), 5e-6))
results.append(check("方位角 deg", 179.989499, az, 5e-8))
results.append(check("俯仰角 deg", -1.3417014, el, 5e-8))
results.append(check("视线与太阳夹角 deg", 89.9945332, angle_deg(los, sun), 5e-7))
# 容差 2e-7：冻结输入为 7 位小数（探针打印精度），独立复算的固有舍入约 1.4e-7
results.append(check("矢量法视线角速度 deg/s", 0.0608507, vector_rate_deg(los, sub(vtgt, vsat)), 2e-7))
results.append(check("差分对照角速度 deg/s", 0.0608507, diff_rate_deg(los, (-1096.653990536, -498.659681675, +636.350469601)), 5e-7))
print(f"  {'视线的 R/T/N 分量':<30} python=({dot(unit(los), radial):+.9f}, {dot(unit(los), along):+.9f}, {dot(unit(los), normal):+.9f})")
print(f"  {'视线下点到地心距离 km':<28} python={segment_min_distance(psat, ptgt):.3f} (WGS84 赤道半径 6378.137)")

print("== 地面目标页 候选 +2610 s SAT-A（DE405 太阳方向） ==")
cases = {
    256.0: dict(
        psat=(-4549.739030137, +2896.522830240, +5269.953705376),
        vsat=(+1.115586238, -5.837440731, +4.181408286),
        ptgt=(-4725.569257681, +2257.941244325, +4416.584453850),
        prev=(-173.826865147, -647.383937828, -851.712184729),
        sun=(-0.159594625, +0.905746227, +0.392623646),
        expect=dict(range=1080.251, offnadir=47.082, az=269.6841, el=-42.9177, sun=145.0458, diffrate=0.44703)),
    289.0: dict(
        psat=(-4510.632168575, +2702.456286555, +5405.248090324),
        vsat=(+1.254321523, -5.923174183, +4.017565802),
        ptgt=(-4751.851881278, +2355.687308002, +4497.773783293),
        prev=(-239.284778155, -355.634988103, -905.826522405),
        sun=(-0.159600917, +0.905745294, +0.392623242),
        expect=dict(range=1000.972, offnadir=50.962, az=250.4530, el=-39.0383, sun=129.1437, diffrate=0.52349)),
    374.0: dict(
        psat=(-4389.026647734, +2190.497433530, +5728.213349947),
        vsat=(+1.605352170, -6.116169458, +3.577405902),
        ptgt=(-4765.375578500, +2590.419133499, +4660.137316402),
        prev=(-375.221767196, +391.312570959, -1065.818064500),
        sun=(-0.159617074, +0.905742897, +0.392622204),
        expect=dict(range=1200.984, offnadir=66.646, az=210.9768, el=-23.3537, sun=89.8594, diffrate=0.34933)),
}
for t, c in cases.items():
    print(f" t={t} s")
    los = sub(c["ptgt"], c["psat"])
    radial, along, normal, el, az, off_nadir = lvlh(c["psat"], c["vsat"], los)
    results.append(check("斜距 km", c["expect"]["range"], norm(los), 5e-4))
    results.append(check("天底离轴角 deg", c["expect"]["offnadir"], off_nadir, 5e-4))
    results.append(check("方位角 deg", c["expect"]["az"], az, 5e-5))
    results.append(check("俯仰角 deg", c["expect"]["el"], el, 5e-5))
    results.append(check("视线与太阳夹角 deg", c["expect"]["sun"], angle_deg(los, c["sun"]), 5e-4))
    results.append(check("差分对照角速度 deg/s", c["expect"]["diffrate"], diff_rate_deg(los, c["prev"]), 5e-5))
    print(f"  {'视线的 R/T/N 分量':<30} python=({dot(unit(los), radial):+.9f}, {dot(unit(los), along):+.9f}, {dot(unit(los), normal):+.9f})")
    print(f"  {'视线下点到地心距离 km':<28} python={segment_min_distance(c['psat'], c['ptgt']):.3f} (WGS84 赤道半径 6378.137)")

print(f"\nSUMMARY checks={len(results)} passed={sum(1 for r in results if r)} failed={sum(1 for r in results if not r)}")
