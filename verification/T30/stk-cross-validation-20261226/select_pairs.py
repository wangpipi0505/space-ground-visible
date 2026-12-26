# -*- coding: utf-8 -*-
"""STK01 方案设计辅助脚本：从真实库目录快照中筛选路径A组合。
只读 catalog/ 下已保存的接口响应，不修改任何业务数据。
输出：路径A我方卫星候选与目标候选的代表性样本清单（JSON）。
"""
import json
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding='utf-8')
BASE = 'verification/T30/stk-cross-validation-20261226/catalog/'

sats = json.load(open(BASE + 'satellites-all.json', encoding='utf-8'))
targets = []
for f in ('targets-cis-p1.json', 'targets-us-p1.json', 'targets-uk-p1.json'):
    targets.extend(json.load(open(BASE + f, encoding='utf-8'))['targets'])

print('== 我方卫星候选（观测星）：优先用户点名的 OBJECT A/B、CZ-8A R/B、OBJECT G/H/J，覆盖 97~98 SSO 与 50° LEO ==')
# 用户点名的对象：id1 OBJECT B(98.55), id2 OBJECT A(98.55), id3 CZ-8A R/B(50), id5 OBJECT H(50), id6 OBJECT G(50), id4 OBJECT J(50)
named = [s for s in sats if s['id'] in (1, 2, 3, 4, 5, 6)]
for s in named:
    print(s['id'], s['name'], 'i=', s.get('catalogInclination'), 'period=', s.get('period'),
          'apg=', s.get('apogee'), 'prg=', s.get('perigee'), 'launch=', s.get('launchDate'))
    print('   L1:', s.get('firstOrbit'))
    print('   L2:', s.get('secondOrbit'))

print()
print('== 目标候选：LEO(300~1200km)、倾角30~100、历元编码>=26100，按倾角分层挑代表 ==')
cands = []
for t in targets:
    inc = t.get('catalogInclination') or 0.0
    prg = t.get('perigee')
    apg = t.get('apogee')
    if prg is None or apg is None:
        continue
    if not (200.0 <= prg <= 1400.0 and apg <= 1600.0):
        continue
    if not (30.0 <= inc <= 100.0):
        continue
    if not t.get('secondOrbit'):
        continue
    cands.append(t)
print('LEO candidates:', len(cands))
# 按倾角带分层：30-55 / 55-75 / 75-98 / 98-100，各挑历元最新的
bands = [(30, 55), (55, 75), (75, 98), (98, 100)]
picked = []
for lo, hi in bands:
    pool = sorted([t for t in cands if lo <= (t.get('catalogInclination') or 0) < hi],
                  key=lambda x: x.get('epochTime') or '', reverse=True)
    print('band %d-%d: %d candidates' % (lo, hi, len(pool)))
    for t in pool[:5]:
        print('  ', t['id'], t['name'], 'i=', t.get('catalogInclination'), 'period=', t.get('period'),
              'apg=', t.get('apogee'), 'prg=', t.get('perigee'), 'launch=', t.get('launchDate'),
              'epoch=', t.get('epochTime'), 'belong=', t.get('belong'))

out = {
    'ourSatellites': named,
    'targetBands': {('%d-%d' % (lo, hi)): [t for t in cands if lo <= (t.get('catalogInclination') or 0) < hi]
                    for lo, hi in bands},
}
with open(BASE + 'selected-candidates.json', 'w', encoding='utf-8') as f:
    json.dump(out, f, ensure_ascii=False, indent=1)
print('saved catalog/selected-candidates.json')
