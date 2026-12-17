# 窗口计算说明第四版的独立交叉核算：只用 Python 标准库按文档公式重算，
# 输入是探针打印出来的位置/速度向量（公里、公里/秒），不引用任何产品代码。
import math

START_2000 = "2000-01-01 12:00:00"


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


def lvlh(psat, vsat, los, prev_los=None, elapsed=1.0):
    radial = unit(psat)
    along = unit(sub(vsat, tuple(radial[i] * dot(vsat, radial) for i in range(3))))
    normal = cross(radial, along)
    u = unit(los)
    el = deg(math.asin(dot(u, radial)))
    az = deg(math.atan2(dot(u, normal), dot(u, along)))
    if az < 0:
        az += 360.0
    off_nadir = angle_deg(tuple(-c for c in psat), los)
    rate = None if prev_los is None else angle_deg(los, prev_los) / elapsed
    return radial, along, normal, el, az, off_nadir, rate


def analytic_sun(j2000_sec):
    """地面目标页使用的低精度太阳方向（与文档公式逐项一致）。"""
    n = j2000_sec / 86400.0
    mean_lon = math.radians((280.460 + 0.9856474 * n) % 360.0)
    mean_anomaly = math.radians((357.528 + 0.9856003 * n) % 360.0)
    ecliptic_lon = mean_lon + math.radians(1.915) * math.sin(mean_anomaly) + math.radians(0.020) * math.sin(2 * mean_anomaly)
    obliquity = math.radians(23.439 - 0.0000004 * n)
    return (math.cos(ecliptic_lon), math.cos(obliquity) * math.sin(ecliptic_lon),
            math.sin(obliquity) * math.sin(ecliptic_lon))


def j2000_seconds(y, mo, d, h, mi, s):
    import datetime
    t = datetime.datetime(y, mo, d, h, mi, int(s), int(round((s - int(s)) * 1_000_000)), tzinfo=datetime.timezone.utc)
    t0 = datetime.datetime(2000, 1, 1, 12, 0, 0, tzinfo=datetime.timezone.utc)
    return (t - t0).total_seconds()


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

print("== 地面目标页 候选 +2610 s SAT-A ==")
cases = {
    256.0: dict(
        psat=(-4549.739030137, +2896.522830240, +5269.953705376),
        vsat=(+1.115586238, -5.837440731, +4.181408286),
        ptgt=(-4725.569257681, +2257.941244325, +4416.584453850),
        prev=(-173.826865147, -647.383937828, -851.712184729),
        utc=(2026, 7, 1, 8, 44, 46.0),
        sun=(-0.165935639, +0.904791121, +0.392196878),
        expect=dict(range=1080.251, offnadir=47.082, az=269.6841, el=-42.9177, sun=144.8528, rate=0.44703)),
    289.0: dict(
        psat=(-4510.632168575, +2702.456286555, +5405.248090324),
        vsat=(+1.254321523, -5.923174183, +4.017565802),
        ptgt=(-4751.851881278, +2355.687308002, +4497.773783293),
        prev=(-239.284778155, -355.634988103, -905.826522405),
        utc=(2026, 7, 1, 8, 45, 19.0),
        sun=(-0.165941907, +0.904790153, +0.392196459),
        expect=dict(range=1000.972, offnadir=50.962, az=250.4530, el=-39.0383, sun=128.9780, rate=0.52349)),
    374.0: dict(
        psat=(-4389.026647734, +2190.497433530, +5728.213349947),
        vsat=(+1.605352170, -6.116169458, +3.577405902),
        ptgt=(-4765.375578500, +2590.419133499, +4660.137316402),
        prev=(-375.221767196, +391.312570959, -1065.818064500),
        utc=(2026, 7, 1, 8, 46, 44.0),
        sun=(-0.165958051, +0.904787660, +0.392195378),
        expect=dict(range=1200.984, offnadir=66.646, az=210.9768, el=-23.3537, sun=89.7420, rate=0.34933)),
}
for t, c in cases.items():
    print(f" t={t} s")
    los = sub(c["ptgt"], c["psat"])
    radial, along, normal, el, az, off_nadir, rate = lvlh(c["psat"], c["vsat"], los, c["prev"], 1.0)
    sun = analytic_sun(j2000_seconds(*c["utc"]))
    results.append(check("斜距 km", c["expect"]["range"], norm(los), 5e-4))
    results.append(check("天底离轴角 deg", c["expect"]["offnadir"], off_nadir, 5e-4))
    results.append(check("方位角 deg", c["expect"]["az"], az, 5e-5))
    results.append(check("俯仰角 deg", c["expect"]["el"], el, 5e-5))
    results.append(check("视线与太阳夹角 deg", c["expect"]["sun"], angle_deg(los, sun), 5e-4))
    results.append(check("视线角速度 deg/s", c["expect"]["rate"], rate, 5e-5))
    sun_diff = max(abs(sun[i] - c["sun"][i]) for i in range(3))
    print(f"  {'解析太阳方向最大分量差':<30} python={sun} |diff|max={sun_diff:.2e} {'OK' if sun_diff < 5e-9 else 'MISMATCH'}")
    results.append(sun_diff < 5e-9)
    print(f"  {'视线的 R/T/N 分量':<30} python=({dot(unit(los), radial):+.9f}, {dot(unit(los), along):+.9f}, {dot(unit(los), normal):+.9f})")
    print(f"  {'视线下点到地心距离 km':<28} python={segment_min_distance(c['psat'], c['ptgt']):.3f} (WGS84 赤道半径 6378.137)")

print("== 空间目标页 零偏移 A→B 第 2359 秒 ==")
psat = (+3926.725527307, -5316.163651623, +2210.936283191)
vsat = (+5.983259448, +2.927441730, -3.611729630)
ptgt = (+2834.164904421, -5816.332552563, +2849.357402718)
prev = (-1093.222275196, -498.990758656, +637.866267810)
sun = (+0.183967610, -0.901832597, -0.390965325)
los = sub(ptgt, psat)
radial, along, normal, el, az, off_nadir, rate = lvlh(psat, vsat, los, prev, 1.0)
results.append(check("斜距 km", 1360.675997, norm(los), 5e-6))
results.append(check("方位角 deg", 179.9765864, az, 5e-8))
results.append(check("俯仰角 deg", -1.3275545, el, 5e-8))
results.append(check("视线与太阳夹角 deg", 89.9801109, angle_deg(los, sun), 5e-7))
results.append(check("视线角速度 deg/s", 0.0611351, rate, 5e-8))
print(f"  {'视线的 R/T/N 分量':<30} python=({dot(unit(los), radial):+.9f}, {dot(unit(los), along):+.9f}, {dot(unit(los), normal):+.9f})")
print(f"  {'视线下点到地心距离 km':<28} python={segment_min_distance(psat, ptgt):.3f} (WGS84 赤道半径 6378.137)")

print(f"\nSUMMARY checks={len(results)} passed={sum(1 for r in results if r)} failed={sum(1 for r in results if not r)}")
