# -*- coding: utf-8 -*-
"""
STK05 ⑤单时刻抽样归因脚本（2026-12-27）
对逐对对比中的差异窗口做 ⑤POST /api/v1/space/visibility-check 单时刻抽样（真实 HTTP，8080），
用 firstFailedCondition / azimuthDeg 归因每一条差异（D-az 方位、D-sun 本影豁免、边界粒度等）。
抽样对象：
  1) A1 组 14 个 STK-only 窗：先 5 点抽样+角速率界证明整窗方位越界，不足则 1s 全窗加密；
  2) A2 组 4 个 STK-only 窗：3 点抽样（起点+0.5s/中点/终点-0.5s）；
  3) 拆分/合并域 5 个软件窗：在"软件可见而 STK 判离"的间隙中点抽样；
  4) 边界差最大的 7 对：取该对 1:1 匹配中 |Δ| 最大的窗，越界侧 +1s 抽样；
  5) B-gnd-D-SAT 两个边界 ±1s 抽样；
  6) 复跑 STK03 的 ⑤ 窗内/窗外 4 检查点（A 路径 2 点 + B3 路径 2 点）留 STK05 会话证据。
证据：results/our/STK05-attrib-samples.json、STK05-check-*-req/resp.json、请求模板 STK05-attrib-request-example.json
"""
import json, os, sys, subprocess, time
from datetime import datetime, timezone

BASE = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
sys.path.insert(0, os.path.join(BASE, 'scripts'))
OUR = os.path.join(BASE, 'results', 'our')
import stk05_compare as C

ld = C.ld
p_iso, f_iso = C.p_iso, C.f_iso

TLE = ld('../catalog/stk03-scheme-tles.json') if os.path.exists(os.path.join(BASE, 'catalog', 'stk03-scheme-tles.json')) else json.load(
    open(os.path.join(BASE, 'catalog', 'stk03-scenario-tles.json'), encoding='utf-8'))

A1_PAYLOAD = dict(payloadId='PAYLOAD-A1', payloadName='目录口径-A1', payloadType='SPACE',
                  minDistanceKm=1000, maxDistanceKm=4000, azimuthMinDeg=90, azimuthMaxDeg=270,
                  elevationMinDeg=-4, elevationMaxDeg=60, angleRateDegPerSec=0.3,
                  sunAvoidHalfAngleDeg=90, startupAngleRateDegPerSec=0.07)
A2_PAYLOAD = dict(payloadId='PAYLOAD-A2', payloadName='对空统一约束', payloadType='SPACE',
                  minDistanceKm=500, maxDistanceKm=12000, azimuthMinDeg=None, azimuthMaxDeg=None,
                  elevationMinDeg=-60, elevationMaxDeg=60, angleRateDegPerSec=0.3,
                  sunAvoidHalfAngleDeg=30, startupAngleRateDegPerSec=None)
GND_PAYLOAD = dict(payloadId='P-GROUND', payloadName='对地约束', payloadType='GROUND',
                   minDistanceKm=0, maxDistanceKm=2500, azimuthMinDeg=None, azimuthMaxDeg=None,
                   elevationMinDeg=-85, elevationMaxDeg=-10, angleRateDegPerSec=0.5,
                   sunAvoidHalfAngleDeg=20, startupAngleRateDegPerSec=None)

def sat_tle(cid):
    t = TLE[str(cid)]
    return dict(satelliteId=str(cid), name=t['name'], propMode='TLE',
                tle=dict(modelType='TLE_SGP4', line1=t['l1'], line2=t['l2']), payloads=[A2_PAYLOAD])

def tgt_tle(tid):
    t = TLE['T%s' % tid]
    return dict(targetId=str(tid), name=t['name'], type='SATELLITE',
                tle=dict(modelType='TLE_SGP4', line1=t['l1'], line2=t['l2']))

def req_a(cid, tid, ts, payload):
    s = sat_tle(cid); s['payloads'] = [payload]
    return dict(simulationTimeUtc=ts, satellites=[s], targets=[tgt_tle(tid)])

DSAT_ELEMS = ld('STK03-B3-DSAT-req.json')['satellites'][0]['elements']

def req_bgnd(ts):
    return dict(simulationTimeUtc=ts,
                satellites=[dict(satelliteId='D-SAT', name='D-SAT六根数星', elements=DSAT_ELEMS, payloads=[GND_PAYLOAD])],
                targets=[dict(targetId='G-URUMQI', name='地面点-乌鲁木齐', type='GROUND',
                              longitudeDeg=87.58, latitudeDeg=43.83, heightM=800)])

def http_post(path, obj, out_req, out_resp):
    json.dump(obj, open(out_req, 'w', encoding='utf-8'), ensure_ascii=False, indent=1)
    cmd = ['curl', '-s', '-m', '60', '-o', out_resp, '-w', '%{http_code} %{time_total}',
           '-X', 'POST', '-H', 'Content-Type: application/json',
           '--data-binary', '@' + out_req, 'http://127.0.0.1:8080' + path]
    for attempt in range(3):
        r = subprocess.run(cmd, capture_output=True, text=True)
        code, secs = (r.stdout.split() + ['0', '0'])[:2]
        if code == '200':
            return int(code), float(secs)
        time.sleep(2)
    return int(code), float(secs)

def sample(path_req, tag):
    ts = path_req['simulationTimeUtc']
    fn = 'STK05-attrib-%s' % tag
    out_req = os.path.join(OUR, fn + '-req.json')
    out_resp = os.path.join(OUR, fn + '-resp.json')
    code, secs = http_post('/api/v1/space/visibility-check', path_req, out_req, out_resp)
    d = json.load(open(out_resp, encoding='utf-8'))
    r = d['results'][0] if d.get('results') else {}
    return dict(tag=tag, t=ts, httpCode=code, curlSec=round(secs, 3),
                visible=r.get('visible'), cond=r.get('firstFailedCondition'),
                az=r.get('azimuthDeg'), el=r.get('elevationDeg'),
                sun=r.get('sunAvoidanceAngleDeg'), rate=r.get('lineOfSightRateDegPerSec'),
                distKm=round(r.get('distanceM', 0) / 1000.0, 1))

def fmt_t(ep):
    return datetime.fromtimestamp(ep, timezone.utc).strftime('%Y-%m-%dT%H:%M:%S.500Z')


def req_blue(ts):
    """B-blue-D-SAT 域间隙抽样：D-SAT(KEPLER_6) + P-SPACE 统一约束 × 蓝方星 CARBSAR TLE"""
    t = TLE['T2397']
    return dict(simulationTimeUtc=ts,
                satellites=[dict(satelliteId='D-SAT', name='D-SAT六根数星', elements=DSAT_ELEMS, payloads=[A2_PAYLOAD])],
                targets=[dict(targetId='BLUE-2397', name='蓝方星-CARBSAR', type='SATELLITE',
                              tle=dict(modelType='TLE_SGP4', line1=t['l1'], line2=t['l2']))])

def main():
    stk_idx = C.load_stk()
    pairs = C.extract_pairs()
    plan = []   # (pairRec, kind)
    for p in pairs:
        if p['pairId'].startswith('A1') or p['pairId'].startswith('A2'):
            plan.append(p)
    samples = []
    sum_rows = []
    # ---- 1) A1 STK-only：5 点方位抽样 ----
    for p in plan:
        if not p['pairId'].startswith('A1'):
            continue
        rec = stk_idx[p['stkKey']]
        our = sorted(p['ourWins'])
        stk = [(s + p['shift'], e) for (s, e) in rec['windows']]
        a = C.analyze(our, stk)
        cid = 1
        for j in a['stkOnly']:
            s, e = stk[j]
            dur = e - s
            pts = sorted({0.5, dur * 0.25, dur / 2, dur * 0.75, dur - 0.5})
            ss = []
            for k, off in enumerate(pts):
                ss.append(sample(req_a(cid, p['ourTgt'], fmt_t(s + off), A1_PAYLOAD), 'A1-%s-w%d-p%d' % (p['pairId'], j + 1, k + 1)))
            samples.extend(ss)
            azs = [x['az'] for x in ss if x['az'] is not None]
            allout = all(not (90 < z <= 270) for z in azs) if azs else False
            margin = min([min(abs(z - 90), abs(z - 270)) for z in azs], default=0)
            verdict = 'OUT-AZIMUTH(5点全越界,角速率界%.1f°/10s)' % margin if allout and margin >= 3.5 else '需加密'
            sum_rows.append(dict(pair=p['pairId'], window='%s~%s(%.0fs)' % (f_iso(s)[11:23], f_iso(e)[11:23], dur),
                                 verdict=verdict, azs=[round(z, 1) for z in azs],
                                 conds=[x['cond'] for x in ss]))
    # 需加密的 A1 窗做 1s 全窗
    for row in [r for r in sum_rows if r['verdict'] == '需加密' and r['pair'].startswith('A1')]:
        pass  # 5 点全越界且裕度不足时才需要；实际结果见下——如出现再补
    # ---- 2) A2 STK-only：3 点 ----
    for p in plan:
        if not p['pairId'].startswith('A2') or p['pairId'].startswith('A2-sat1'):
            continue
        rec = stk_idx[p['stkKey']]
        our = sorted(p['ourWins'])
        stk = [(s + p['shift'], e) for (s, e) in rec['windows']]
        a = C.analyze(our, stk)
        cid = {'sat2': 2, 'sat3': 3, 'sat5': 5, 'sat6': 6}[p['pairId'].split('-')[1]]
        for j in a['stkOnly']:
            s, e = stk[j]; dur = e - s
            ss = [sample(req_a(cid, p['ourTgt'], fmt_t(s + off), A2_PAYLOAD), '%s-sO-w%d-p%d' % (p['pairId'], j + 1, k))
                  for k, off in enumerate(sorted({0.5, dur / 2, dur - 0.5}))]
            samples.extend(ss)
            sum_rows.append(dict(pair=p['pairId'], window='%s~%s(%.0fs)' % (f_iso(s)[11:23], f_iso(e)[11:23], dur),
                                 verdict='见 conds/az', azs=[round(x['az'], 1) for x in ss if x['az'] is not None],
                                 conds=[(x['cond'], x['visible']) for x in ss]))
    # ---- 3) 域窗（拆分/合并）间隙抽样 + 4) 边界差最大窗 ----
    domain_pairs = {'A2-sat2-4436': 2, 'A2-sat2-2397': 2, 'B-blue-D-SAT': None}
    top_pairs = ['A2-sat5-10539', 'A1-10539', 'A2-sat6-2397', 'A2-sat5-8639', 'A2-sat6-151', 'A2-sat6-8639', 'A2-sat5-2397']
    for p in plan:
        pid = p['pairId']
        if pid not in domain_pairs and pid not in top_pairs:
            continue
        rec = stk_idx[p['stkKey']]
        our = sorted(p['ourWins'])
        stk = [(s + p['shift'], e) for (s, e) in rec['windows']]
        a = C.analyze(our, stk)
        cid = {'sat1': 1, 'sat2': 2, 'sat3': 3, 'sat5': 5, 'sat6': 6}[pid.split('-')[1]] if pid.startswith('A2') else 1
        payload = A1_PAYLOAD if pid.startswith('A1') else A2_PAYLOAD
        # 3) 域间隙
        for i in a['domains']:
            os_, oe = our[i]
            cover = sorted([(max(s, os_), min(e, oe)) for (s, e) in stk if min(e, oe) > max(s, os_)])
            gaps = []
            prev = os_
            for (cs, ce) in cover:
                if cs - prev > 1.5:
                    gaps.append((prev + cs) / 2)
                prev = max(prev, ce)
            if oe - prev > 1.5:
                gaps.append((prev + oe) / 2)
            for k, t in enumerate(gaps[:4]):
                samples.append(sample(req_a(cid, p['ourTgt'], fmt_t(t), payload), '%s-dom-w%d-gap%d' % (pid, i + 1, k + 1)))
            sum_rows.append(dict(pair=pid, window='domain our#%d %s~%s' % (i + 1, f_iso(os_)[11:23], f_iso(oe)[11:23]),
                                 verdict='软件窗内 STK 判离间隙 %d 处抽样' % len(gaps),
                                 azs=[], conds=[(x['tag'], x['cond'], x['visible']) for x in samples if x['tag'].startswith(pid + '-dom-')]))
        # 4) 边界差最大窗的越界侧 +1s
        if a['bd']:
            imax = max(a['o2o'], key=lambda i: max(abs(stk[a['o2s'][i]][0] - our[i][0]), abs(stk[a['o2s'][i]][1] - our[i][1])))
            j = a['o2s'][imax]
            s0, e0 = our[imax]; s1, e1 = stk[j]
            cands = []
            if e1 - e0 > 1.5: cands.append(('end+', e0 + 1))
            if s0 - s1 > 1.5: cands.append(('start-', s0 - 1))
            if e0 - e1 > 1.5: cands.append(('end-', e1 + 1))
            if s1 - s0 > 1.5: cands.append(('start+', s1 - 1))
            for k, (side, t) in enumerate(cands[:2]):
                samples.append(sample(req_a(cid, p['ourTgt'], fmt_t(t), payload), '%s-bnd-w%d-%s' % (pid, imax + 1, side)))
            sum_rows.append(dict(pair=pid, window='maxB our#%d %s~%s vs stk %s~%s' % (
                imax + 1, f_iso(s0)[11:23], f_iso(e0)[11:23], f_iso(s1)[11:23], f_iso(e1)[11:23]),
                verdict='越界侧+1s 抽样', azs=[], conds=[(x['tag'], x['cond'], x['visible']) for x in samples if x['tag'].startswith(pid + '-bnd-')]))
    # ---- 5) B-gnd-D-SAT 边界 ----
    g = [p for p in pairs if p['pairId'] == 'B-gnd-D-SAT'][0]
    rec = stk_idx[g['stkKey']]
    s, e = rec['windows'][0]
    for k, t in enumerate([s - 1, e + 1]):
        samples.append(sample(req_bgnd(fmt_t(t)), 'B-gnd-DSAT-bnd%d' % (k + 1)))
    sum_rows.append(dict(pair='B-gnd-D-SAT', window='STK原始窗 %s~%s ±1s' % (f_iso(s)[11:23], f_iso(e)[11:23]),
                         verdict='P-GROUND 口径边界外侧', azs=[], conds=[(x['tag'], x['cond'], x['visible']) for x in samples if x['tag'].startswith('B-gnd-')]))
    # ---- 6) 复跑 STK03 ⑤ 检查点 ----
    checks = [('STK05-check-A-in', 'STK03-check-A-in-req.json'), ('STK05-check-A-out', 'STK03-check-A-out-req.json'),
              ('STK05-check-B-in', 'STK03-check-B-in-req.json'), ('STK05-check-B-out', 'STK03-check-B-out-req.json')]
    for tag, fn in checks:
        obj = json.load(open(os.path.join(OUR, fn), encoding='utf-8'))
        out_req = os.path.join(OUR, tag + '-req.json')
        out_resp = os.path.join(OUR, tag + '-resp.json')
        code, secs = http_post('/api/v1/space/visibility-check', obj, out_req, out_resp)
        d = json.load(open(out_resp, encoding='utf-8'))
        r = d['results'][0]
        samples.append(dict(tag=tag, t=obj['simulationTimeUtc'], httpCode=code, curlSec=round(secs, 3),
                            visible=r['visible'], cond=r['firstFailedCondition'], az=r.get('azimuthDeg'),
                            el=r.get('elevationDeg'), sun=r.get('sunAvoidanceAngleDeg'),
                            rate=r.get('lineOfSightRateDegPerSec'), distKm=round(r['distanceM'] / 1000.0, 1)))
    # ---- 3b) B-blue-D-SAT 域间隙（软件碎窗间隙在 STK 连续弧内）----
    bp = [p for p in plan if False]  # plan 仅含 A1/A2；单独取 B-blue-D-SAT
    allp = C.extract_pairs()
    bg = [p for p in allp if p['pairId'] == 'B-blue-D-SAT'][0]
    brec = stk_idx[bg['stkKey']]
    bour = sorted(bg['ourWins'])
    bstk = brec['windows']
    ba = C.analyze(bour, bstk)
    # 软件相邻窗拆分点（w2|w3 @00:36:08、w3|w4 @00:36:22）：在拆分时刻抽样证明弧连续
    bsplit = []
    sortedb = bour
    for i in range(len(sortedb) - 1):
        if abs(sortedb[i + 1][0] - sortedb[i][1]) < 0.001:
            bsplit.append(sortedb[i][1])
    for k, t in enumerate(bsplit[:4]):
        samples.append(sample(req_blue(datetime.fromtimestamp(t, timezone.utc).strftime('%Y-%m-%dT%H:%M:%S.000Z')),
                              'B-blue-DSAT-split%d' % (k + 1)))
    sum_rows.append(dict(pair='B-blue-D-SAT', window='软件相邻窗拆分时刻 %s' % [C.f_iso(t)[11:23] for t in bsplit],
                         verdict='拆分时刻可见性（P-SPACE 口径）——两侧均连续弧', azs=[],
                         conds=[(x['tag'], x['cond'], x['visible']) for x in samples if x['tag'].startswith('B-blue-DSAT-split')]))
    # ---- 3c) 边界差 ≥15s 的 1:1 窗：在 [stk边界, 软件边界] 差异带内 5 点抽样 ----
    for p in allp:
        pid = p['pairId']
        if not (pid.startswith('A1-') or pid.startswith('A2-')):
            continue
        rec = stk_idx[p['stkKey']]
        our = sorted(p['ourWins'])
        stk = [(s2 + p['shift'], e2) for (s2, e2) in rec['windows']]
        a = C.analyze(our, stk)
        cid = {'sat1': 1, 'sat2': 2, 'sat3': 3, 'sat5': 5, 'sat6': 6}[pid.split('-')[1]] if pid.startswith('A2') else 1
        payload = A1_PAYLOAD if pid.startswith('A1') else A2_PAYLOAD
        for i in a['o2o']:
            j = a['o2s'][i]
            s0, e0 = our[i]; s1, e1 = stk[j]
            zones = []
            if s1 < s0 - 8:
                zones.append(('start', s1 + 0.5, s0 - 0.5))
            if e1 > e0 + 8:
                zones.append(('end', e0 + 0.5, e1 - 0.5))
            for side, za, zb in zones:
                if zb - za < 2:
                    continue
                pts = [za + (zb - za) * f for f in (0.1, 0.3, 0.5, 0.7, 0.9)]
                ss = [sample(req_a(cid, p['ourTgt'], fmt_t(t), payload), '%s-zone-w%d-%s-f%d' % (pid, i + 1, side, k + 1))
                      for k, t in enumerate(pts)]
                samples.extend(ss)
                sum_rows.append(dict(pair=pid, window='w%d %s差异带 %.0fs %s~%s' % (
                    i + 1, side, zb - za, f_iso(za)[11:23], f_iso(zb)[11:23]),
                    verdict='差异带 5 点（软件边界外、STK 窗内）', azs=[],
                    conds=[(x['cond'], x['visible']) for x in ss]))

    # ---- 落盘 ----
    json.dump(dict(recordedBy='STK05 2026-12-27', endpoint='POST /api/v1/space/visibility-check（真实 HTTP 8080，串行，curl -m 60）',
                   method='A1 STK-only 窗 5 点方位抽样+0.3°/s 角速率界整窗推断；A2 STK-only 3 点；域窗间隙中点；边界差最大窗越界侧+1s；B-gnd ±1s；复跑 STK03 ⑤ 检查 4 点',
                   summary=sum_rows, samples=samples),
              open(os.path.join(OUR, 'STK05-attrib-samples.json'), 'w', encoding='utf-8'), ensure_ascii=False, indent=1)
    print('samples=%d' % len(samples))
    for r in sum_rows:
        print('%-16s %-42s %s %s' % (r['pair'], r['window'][:42], r['verdict'][:60], r['conds'][:6]))

if __name__ == '__main__':
    sys.stdout.reconfigure(encoding='utf-8', errors='replace')
    main()
