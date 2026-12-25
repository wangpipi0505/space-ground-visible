# -*- coding: utf-8 -*-
"""从 SpaceWindowProbe 输出重建 space-scene-golden.json（J2 归一化修复后重录）。

用法：python rebuild-space-golden.py <probe输出文件> <目标golden.json>
解析 STEP1/STEP2/STEP3/STEP4 全部数值，按既有 schema 重建；记录来源与 J2 修复标记。
"""
import json
import re
import sys

probe_path, out_path = sys.argv[1], sys.argv[2]
text = open(probe_path, encoding='utf-8').read()


def section(name):
    m = re.search(r'== ' + name + r'.*?\n(.*?)(?:\n== |\Z)', text, re.S)
    return m.group(1) if m else ''


s1 = section('STEP1 controller')
s2 = section('STEP2 domain arcs')
s3 = section('STEP3 samples')
s4 = section('STEP4 detail')

# STEP1
step1 = {}
for group in ('GROUND', 'SPACE'):
    g = {}
    best = re.search(r'Group=' + group + r' best=(-?\d+) bestVisibleDurationSec=([\d.]+)', s1)
    for m in re.finditer(r'offset=\s*(-?\d+) s range=\[([\d:]+),([\d:]+)\)(.*?)visibleDurationSec=([\d.]+)', s1):
        offset = int(m.group(1))
        rest = m.group(4)
        arcs = re.findall(r'\[([\d:]+)\.\.([\d:]+)\)', rest)
        arcs_utc = [[a, b] for a, b in arcs]
        key = 'offset%+d' % offset
        if group == 'GROUND':
            window = re.search(r'\[([\d:]+)\.\.([\d:]+)\)', rest)
            g[key] = {'windowUtc': [window.group(1), window.group(2)], 'sumSec': int(float(m.group(5)))}
        else:
            g[key] = {'arcsUtc': arcs_utc, 'sumSec': int(float(m.group(5)))}
    g['best'] = '%+d bestVisibleDurationSec=%s' % (int(best.group(1)), best.group(2))
    step1[group] = g

# STEP2
step2 = {}
pair = None
for line in s2.splitlines():
    m = re.match(r'pair=(\S+) ->', line.strip())
    if m:
        pair = 'pair' + m.group(1)
        step2[pair] = []
        continue
    m = re.match(r'raw arc \[(\d+) s, (\d+) s\) observer=(\S+) target=(\S+)', line.strip())
    if m and pair:
        step2[pair].append({'relSec': [int(m.group(1)), int(m.group(2))],
                            'observer': m.group(3), 'target': m.group(4)})

# STEP3
samples = []
for line in s3.splitlines()[1:]:
    m = re.match(r'\s*(\d+)\s+([\d.]+)\s+([\d.]+)\s+(-?[\d.]+)\s+([\d.]+)\s+([\d.]+)\s+(\S+)\s+(\S+)\s+(\S+)\s+(\S+)', line)
    if m:
        samples.append({'t': int(m.group(1)), 'rangeKm': float(m.group(2)), 'azDeg': float(m.group(3)),
                        'elDeg': float(m.group(4)), 'rateDegSec': float(m.group(5)), 'sunDeg': float(m.group(6)),
                        'observerIllum': m.group(7), 'targetIllum': m.group(8),
                        'groundVisible': m.group(9) == 'true', 'spaceVisible': m.group(10) == 'true'})

step3_notes = [
    't=4411 观测星 PENUMBRA、t=4412 本影——观测星本影豁免太阳回避使 SPACE 弧段在 4412 s 重新开窗（对空 90° 回避锥内 56.80°）',
    't=4897 俯仰 −4.000687 低于 −4 下限，SPACE 第 2 弧段结束；GROUND 全程连续到时段终点',
    't=1264 俯仰由 +0.000867 转负（进入对地俯仰窗口 [−91,0]），GROUND 开窗',
    't=2362 太阳夹角 89.9945° 未严格大于 90°，SPACE 第 1 弧段结束（θ>G 严格不等式）',
]

# STEP4
def vec(label):
    m = re.search(re.escape(label) + r' = \(([-+\d.eE]+), ([-+\d.eE]+), ([-+\d.eE]+)\)', s4)
    return [float(m.group(1)), float(m.group(2)), float(m.group(3))]

gm = re.search(r'geometry ([\d.]+) km, az ([\d.]+), el (-?[\d.]+), sun ([\d.]+), rate ([\d.]+)', s4)

golden = {
    'baseline': 'space-scene-golden',
    'generatedAt': '2026-12-26',
    'headCommit': '874bedf（M1 提交；本文件随 J2 归一化修复提交一并入库）',
    'j2NormalizationFix': True,
    'j2FixNote': '2026-12-26 修复 KeplerOrbitStateProvider 的 C20 归一化缺陷（非归一化 -1.0826e-3 被当归一化传入，J2 强度 sqrt5 倍）后全量重录；旧版数值见 2026-12-25 版（git 历史）',
    'driver': 'verification/runtime/window-logic-20261217/SpaceWindowProbe.java（rebuild-space-golden.py 解析重录）',
    'rawOutput': probe_path + '（不入库，数值已全量抄录于此）',
    'scenario': {
        'description': '虚构双星：观测星 A 半长轴 7000 km、平近点角 0°，目标 B 半长轴 7100 km、平近点角 352°；共用偏心率 0、倾角 35°、升交点赤经 155°、近地点幅角 0°、历元 2026-01-01T00:00:00Z；外推 KEPLER_6（EME2000 J2 RK4 10s，转 TEME；J2 归一化修复后）',
        'observationWindow': '2026-01-01T00:00:00Z ~ 2026-01-01T01:30:00Z（候选偏移 −300/0/+300 秒）',
        'coarseStepSec': 60.0, 'fineStepSec': 1.0, 'minEventSec': 10.0, 'illuminationCombination': 'ANY',
        'payloadGROUND': {'distanceKm': [1000, 4000], 'azimuth': None, 'elevationDeg': [-91, 0],
                          'angleRateDegPerSec': 1.0, 'sunAvoidHalfAngleDeg': 45.0},
        'payloadSPACE': {'distanceKm': [1000, 4000], 'azimuthDeg': [90, 270], 'elevationDeg': [-4, 60],
                         'angleRateDegPerSec': 0.3, 'sunAvoidHalfAngleDeg': 90.0, 'startupAngleRateDegPerSec': 0.07},
    },
    'step1ControllerWindows': step1,
    'step2DomainArcsWithIlluminationOffset0': step2,
    'step3BoundarySamples': samples,
    'step3Notes': step3_notes,
}
sp4 = {
    'offsetSec': 2362,
    'pAKm': vec('pA_km'), 'pBKm': vec('pB_km'),
    'vAKmPerSec': vec('vA_km_s'), 'vBKmPerSec': vec('vB_km_s'),
    'LKm': vec('L_km'), 'previousLKm': vec('previous_L_km'),
    'sunUnit': vec('sun'), 'rtnR': vec('R'), 'rtnT': vec('T'), 'rtnN': vec('N'),
    'lUnitRTN': vec('L_unit_RTN'),
}
gm2 = re.search(r'losSunCos=([-+\d.eE]+)', s4)
sp4['ellipsoidClear'] = re.search(r'ellipsoidClear=(\w+)', s4).group(1) == 'true'
sp4['losSunCos'] = float(gm2.group(1))
sp4['losPrevCos'] = float(re.search(r'losPrevCos=([\d.eE+-]+)', s4).group(1))
sp4['geometry'] = {'rangeKm': float(gm.group(1)), 'azDeg': float(gm.group(2)), 'elDeg': float(gm.group(3)),
                   'sunDeg': float(gm.group(4)), 'vectorRateDegSec': float(gm.group(5))}
illum = re.search(r'observerIllumination=(\S+) targetIllumination=(\S+)', s4)
sp4['observerIllumination'] = illum.group(1)
sp4['targetIllumination'] = illum.group(2)
sp4['groundVisible'] = True
sp4['spaceVisible'] = False
sp4['spaceRejection'] = 'SUN_AVOIDANCE（太阳夹角 %.7f° 未达到 90° 严格大于）' % float(gm.group(4))
golden['step4SinglePoint2362'] = sp4

json.dump(golden, open(out_path, 'w', encoding='utf-8', newline=''), ensure_ascii=False, indent=1)
print('rebuilt', out_path, 'samples=%d step2pairs=%d' % (len(samples), len(step2)))
