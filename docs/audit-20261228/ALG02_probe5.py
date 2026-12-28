# -*- coding: utf-8 -*-
"""
ALG02 ⑤ 单时刻判定探针（审核员独立抽样；串行、单次超时 30 s、零重试、不并发）

目的：对 STK05 报告的归因做独立复核——用 POST /api/v1/space/visibility-check 在审核员自选的时刻点
取软件判定（visible / firstFailedCondition / 距离 / 方位 / 俯仰 / 太阳回避角 / 视线角速度）。
请求体完全由 manual-comparison/<key>.inputs.json 的两侧共同输入（TLE/根数/约束）构造，
不手改任何约束值。输出 ALG02_probe5_results.json（含每个请求的 purpose、请求体、HTTP 码、响应、耗时）。

运行：python -I -X utf8 docs/audit-20261228/ALG02_probe5.py [--base 仓库根] [--url http://127.0.0.1:8080]
"""
import argparse
import csv
import json
import os
import sys
import time
import urllib.error
import urllib.request
from datetime import datetime, timezone

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from ALG02_recompute import parse_iso_time, fmt_epoch, load_inputs  # noqa: E402

TIMEOUT = 30


def payload_from_inputs(inp, payload_id=None):
    """把 inputs.json software.constraint.payload（两种字段命名）转成 ⑤ 请求的 payloads[] 元素。"""
    p = inp['software']['constraint']['payload']
    out = {
        'payloadId': p.get('payloadId') or payload_id or 'PROBE',
        'payloadName': p.get('payloadName') or 'probe',
        'payloadType': p.get('payloadType', 'SPACE'),
        'minDistanceKm': p.get('minDistanceKm', (p.get('distance') or [None, None])[0]),
        'maxDistanceKm': p.get('maxDistanceKm', (p.get('distance') or [None, None])[1]),
        'azimuthMinDeg': p.get('azimuthMinDeg', (p.get('azimuth') or [None, None])[0]),
        'azimuthMaxDeg': p.get('azimuthMaxDeg', (p.get('azimuth') or [None, None])[1]),
        'elevationMinDeg': p.get('elevationMinDeg', (p.get('elevation') or [None, None])[0]),
        'elevationMaxDeg': p.get('elevationMaxDeg', (p.get('elevation') or [None, None])[1]),
        'angleRateDegPerSec': p.get('angleRateDegPerSec', p.get('angleRate')),
        'sunAvoidHalfAngleDeg': p.get('sunAvoidHalfAngleDeg', p.get('sunAvoidHalfAngle')),
        'startupAngleRateDegPerSec': p.get('startupAngleRateDegPerSec', p.get('startupAngleRate')),
    }
    return out


def sat_block_from_inputs(inp):
    """由 inputs.json commonInputs.observer 构造 ⑤ 请求的 satellites[] 元素（TLE 或 KEPLER_6）。
    注意：B 组（六根数红方星）的 inputs.json **不含轨道根数**（commonInputs.observer 仅 kind/name/id/stkObject），
    故 B 组改从 inputs.json software.requestFile 指向的原始请求文件中原样取 satellites[0]（根数+双载荷）。"""
    ob = inp['commonInputs']['observer']
    cid = ob.get('catalogId', ob.get('satelliteId'))
    tle = ob.get('tle')
    if tle:
        payloads = [payload_from_inputs(inp)]
        return {'satelliteId': str(cid), 'name': ob.get('name'), 'propMode': 'TLE',
                'tle': {'modelType': 'TLE_SGP4', 'line1': tle['line1'], 'line2': tle['line2']},
                'payloads': payloads}
    if ob.get('elements'):
        return {'satelliteId': str(cid), 'name': ob.get('name'), 'elements': ob['elements'],
                'payloads': [payload_from_inputs(inp)]}
    req_file = inp.get('software', {}).get('requestFile')
    orig = json.load(open(os.path.join(DATA_DIR, req_file.replace('/', os.sep)), encoding='utf-8'))
    for s in orig['satellites']:
        if str(s.get('satelliteId')) == str(cid):
            return s
    raise KeyError('satellite %s not found in %s' % (cid, req_file))


def tgt_block_from_inputs(inp):
    tg = inp['commonInputs']['target']
    tle = tg.get('tle')
    if tle:
        return {'targetId': str(tg.get('catalogId') or tg.get('targetId') or tle.get('name')), 'name': tg.get('name'),
                'type': 'SATELLITE', 'tle': {'modelType': 'TLE_SGP4', 'line1': tle['line1'], 'line2': tle['line2']}}
    if tg.get('targetId') and tg.get('kind') == '地面点':
        return {'targetId': tg.get('targetId'), 'name': tg.get('name'), 'type': 'GROUND',
                'longitudeDeg': tg.get('longitudeDeg'), 'latitudeDeg': tg.get('latitudeDeg'), 'heightM': tg.get('heightM')}
    # 蓝方星：inputs.json target.tle 存在（TLE 目标），已在上一分支返回
    return None


def build_space_req(key, t):
    inp = load_inputs(os.path.join(MC_DIR, key + '.inputs.json'))
    sat = sat_block_from_inputs(inp)
    tgt = tgt_block_from_inputs(inp)
    if tgt is None:
        # 回退：从原始请求文件取该 key 对应的 target（B 组蓝方星）
        req_file = inp['software']['requestFile']
        orig = json.load(open(os.path.join(DATA_DIR, req_file.replace('/', os.sep)), encoding='utf-8'))
        want = 'BLUE-2397' if inp['group'] == 'BBLUE' else 'G-URUMQI'
        tgt = [x for x in orig['targets'] if x.get('targetId') == want][0]
    return {'simulationTimeUtc': t, 'satellites': [sat], 'targets': [tgt]}


def post(url, body):
    data = json.dumps(body, ensure_ascii=False).encode('utf-8')
    req = urllib.request.Request(url, data=data, method='POST',
                                 headers={'Content-Type': 'application/json', 'Accept': 'application/json'})
    t0 = time.perf_counter()
    try:
        with urllib.request.urlopen(req, timeout=TIMEOUT) as r:
            code, raw = r.status, r.read().decode('utf-8')
    except urllib.error.HTTPError as e:
        code, raw = e.code, e.read().decode('utf-8', 'replace')
    except Exception as e:  # noqa: BLE001 —— 超时/连接失败如实登记，不重试
        return None, 'EXC: %r' % (e,), time.perf_counter() - t0
    return code, raw, time.perf_counter() - t0


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--base', default=os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', '..'))
    ap.add_argument('--url', default='http://127.0.0.1:8080')
    ap.add_argument('--dry-run', action='store_true', help='只构造请求不发送')
    ap.add_argument('--section', default='', help='只发送 purpose 以该前缀开头的样本（如 "(b4)"）')
    ap.add_argument('--out', default='ALG02_probe5_results.json')
    args = ap.parse_args()
    global MC_DIR, WIN, DATA_DIR
    base = os.path.abspath(args.base)
    data = os.path.join(base, 'verification', 'T30', 'stk-cross-validation-20261226')
    DATA_DIR = data
    MC_DIR = os.path.join(data, 'manual-comparison')
    endpoint = args.url.rstrip('/') + '/api/v1/space/visibility-check'
    # 1:1 匹配窗表（取自审核员重算输出）
    WIN = {}
    with open(os.path.join(os.path.dirname(os.path.abspath(__file__)), 'ALG02_windows.csv'), encoding='utf-8-sig', newline='') as f:
        for r in csv.DictReader(f):
            WIN[(r['key'], int(r['ourIdx']))] = r
    # STK 窗（移位后）按 key/jidx 从三件套直接解析
    from ALG02_recompute import load_stk
    STK = {}
    for key in ('A1-4436', 'A1-10539'):
        _, w = load_stk(os.path.join(MC_DIR, key + '.stk.txt'))
        STK[key] = w

    def iso(ep):
        return fmt_epoch(ep)

    plan = []  # (purpose, key, time_str)

    # ---- (a) A1 STK-only 窗：3 窗 × 3 点，期望 AZIMUTH_WINDOW ----
    for key, j in (('A1-4436', 2), ('A1-4436', 6), ('A1-10539', 5)):
        s, e = STK[key][j - 1]
        for tag, ep in (('start+5', s + 5), ('mid', (s + e) / 2), ('end-5', e - 5)):
            plan.append(('(a)A1-STKonly-%s-STK#%d-%s' % (key, j, tag), key, iso(ep)))
    # ---- (a2) A1-10539 our#1 起点差异带（D-az 边界）：STK 起点 07:31:06.351 ~ 软件 07:31:31 ----
    for tag, ep in (('stkStart+2', parse_iso_time('2026-12-27T07:31:08.000Z')),
                    ('mid', parse_iso_time('2026-12-27T07:31:20.000Z')),
                    ('ourStart-1', parse_iso_time('2026-12-27T07:31:30.000Z')),
                    ('ourStart+1', parse_iso_time('2026-12-27T07:31:32.000Z'))):
        plan.append(('(a2)A1-10539-our#1-%s' % tag, 'A1-10539', iso(ep)))
    # ---- (b) D-sun 尾侧（软件窗尾晚于 STK 窗尾 17~27 s 的 6 对）----
    for key, i in (('A2-sat5-10539', 8), ('A2-sat6-2397', 43), ('A2-sat5-8639', 34), ('A2-sat6-151', 10)):
        w = WIN[(key, i)]
        se, oe = parse_iso_time(w['stkEndUtc']), parse_iso_time(w['ourEndUtc'])
        for tag, ep in (('stkEnd+1', se + 1), ('mid-gap', (se + oe) / 2), ('ourEnd-1', oe - 1), ('ourEnd+1', oe + 1)):
            plan.append(('(b)Dsun-end-%s-our#%d-%s' % (key, i, tag), key, iso(ep)))
    # ---- (b2) 起侧 +5 s（报告未逐条归因的 5~10 s 档 A2 对）：软件起点早于 STK 起点 ----
    for key, i in (('A2-sat2-2397', 7), ('A2-sat1-10539', 25), ('A2-sat1-8639', 4), ('A2-sat6-2397', 46), ('A2-sat2-10539', 21)):
        w = WIN[(key, i)]
        ss, os_ = parse_iso_time(w['stkStartUtc']), parse_iso_time(w['ourStartUtc'])
        for tag, ep in (('ourStart-1', os_ - 1), ('ourStart+1', os_ + 1), ('mid-gap', (os_ + ss) / 2), ('stkStart-1', ss - 1), ('stkStart+1', ss + 1)):
            plan.append(('(b2)start-gap-%s-our#%d-%s' % (key, i, tag), key, iso(ep)))
    # ---- (b3) A2-sat2-2397 our#30 尾差 -8.04 与 #28 尾差 -2.58（该对报告归因为"边界抖动"）----
    for key, i in (('A2-sat2-2397', 30), ('A2-sat2-2397', 28)):
        w = WIN[(key, i)]
        se, oe = parse_iso_time(w['stkEndUtc']), parse_iso_time(w['ourEndUtc'])
        for tag, ep in (('stkEnd+1', se + 1), ('mid-gap', (se + oe) / 2), ('ourEnd-1', oe - 1)):
            plan.append(('(b3)end-gap-%s-our#%d-%s' % (key, i, tag), key, iso(ep)))
    # ---- (d) 布尔 B-blue 拆分点两侧 ----
    for tag, t in (('003607', '2026-12-22T00:36:07.000Z'), ('003608', '2026-12-22T00:36:08.000Z'),
                   ('003610', '2026-12-22T00:36:10.000Z'), ('003615', '2026-12-22T00:36:15.000Z'),
                   ('003620', '2026-12-22T00:36:20.000Z'), ('003622', '2026-12-22T00:36:22.000Z'),
                   ('003623', '2026-12-22T00:36:23.000Z')):
        plan.append(('(d)Bblue-split-%s' % tag, 'B-blue-D-SAT', t))
    # ---- (c) B-gnd 距离剖面：STK 起点/终点、软件起点/终点及前后 ----
    for tag, t in (('003830', '2026-12-22T00:38:30.000Z'), ('003900', '2026-12-22T00:39:00.000Z'),
                   ('stkStart', '2026-12-22T00:39:00.436Z'), ('003905', '2026-12-22T00:39:05.000Z'),
                   ('ourStart', '2026-12-22T00:39:07.000Z'), ('003930', '2026-12-22T00:39:30.000Z'),
                   ('004000', '2026-12-22T00:40:00.000Z'), ('004030', '2026-12-22T00:40:30.000Z'),
                   ('ourEnd', '2026-12-22T00:40:59.000Z'), ('004101', '2026-12-22T00:41:01.000Z'),
                   ('stkEnd', '2026-12-22T00:41:03.015Z'), ('004110', '2026-12-22T00:41:10.000Z'),
                   ('004200', '2026-12-22T00:42:00.000Z')):
        plan.append(('(c)Bgnd-profile-%s' % tag, 'B-gnd-D-SAT', t))

    # ---- (b4) D-sun 长窗内部太阳角轨迹：检验 STK 是否真的"无本影豁免" ----
    # 若 STK 严格按 30° 几何判离，则 STK 窗内不应出现软件太阳角 <30° 的时刻（软件此时只能靠本影豁免放行）。
    for tag, t in (('stkStart+1', '2026-12-27T22:03:20.891Z'), ('2210', '2026-12-27T22:10:00.000Z'),
                   ('2230', '2026-12-27T22:30:00.000Z'), ('2300', '2026-12-27T23:00:00.000Z'),
                   ('2315', '2026-12-27T23:15:00.000Z'), ('2325', '2026-12-27T23:25:00.000Z'),
                   ('2330', '2026-12-27T23:30:00.000Z'), ('2331', '2026-12-27T23:31:00.000Z'),
                   ('2332', '2026-12-27T23:32:00.000Z'), ('2333', '2026-12-27T23:33:00.000Z'),
                   ('233400', '2026-12-27T23:34:00.000Z'), ('233420', '2026-12-27T23:34:20.000Z'),
                   ('233430', '2026-12-27T23:34:30.000Z')):
        plan.append(('(b4)Dsun-inside-A2-sat5-10539-STK#8-%s' % tag, 'A2-sat5-10539', t))
    w = WIN[('A2-sat6-2397', 43)]
    ss, se = parse_iso_time(w['stkStartUtc']), parse_iso_time(w['stkEndUtc'])
    for tag, ep in (('stkStart+1', ss + 1), ('q1', ss + (se - ss) * 0.25), ('mid', (ss + se) / 2),
                    ('q3', ss + (se - ss) * 0.75), ('stkEnd-60', se - 60), ('stkEnd-30', se - 30),
                    ('stkEnd-10', se - 10), ('stkEnd-1', se - 1)):
        plan.append(('(b4)Dsun-inside-A2-sat6-2397-STK#43-%s' % tag, 'A2-sat6-2397', iso(ep)))
    # ---- (c2) B-blue 1:1 窗边界两侧：判定哪个约束在切换、切换速率（区分"传播漂移"与"基准面差×慢速率"）----
    for tag, t in (('w1-end-2', '2026-12-22T00:01:37.000Z'), ('w1-end-1', '2026-12-22T00:01:38.000Z'),
                   ('w1-end', '2026-12-22T00:01:39.000Z'), ('w1-end+1', '2026-12-22T00:01:40.000Z'),
                   ('w5-stkStart-1', '2026-12-22T00:45:20.000Z'), ('w5-stkStart', '2026-12-22T00:45:21.157Z'),
                   ('w5-stkStart+1', '2026-12-22T00:45:22.157Z'), ('w5-ourStart-1', '2026-12-22T00:45:21.000Z'),
                   ('w5-ourStart', '2026-12-22T00:45:22.000Z'),
                   ('w5-stkEnd', '2026-12-22T00:52:28.700Z'), ('w5-ourEnd-1', '2026-12-22T00:52:31.000Z'),
                   ('w5-ourEnd', '2026-12-22T00:52:32.000Z'), ('w5-ourEnd+1', '2026-12-22T00:52:33.000Z'),
                   ('w6-stkStart-1', '2026-12-22T01:25:40.819Z'), ('w6-stkStart', '2026-12-22T01:25:41.819Z'),
                   ('w6-ourStart-1', '2026-12-22T01:25:44.000Z'), ('w6-ourStart', '2026-12-22T01:25:45.000Z'),
                   ('w6-stkEnd', '2026-12-22T01:32:50.216Z'), ('w6-ourEnd-1', '2026-12-22T01:32:53.000Z'),
                   ('w6-ourEnd', '2026-12-22T01:32:54.000Z'), ('w6-ourEnd+1', '2026-12-22T01:32:55.000Z'),
                   ('w7-stkStart-2', '2026-12-22T01:35:53.157Z'), ('w7-stkStart', '2026-12-22T01:35:55.157Z'),
                   ('w7-stkStart+2', '2026-12-22T01:35:57.157Z'), ('w7-ourStart-1', '2026-12-22T01:35:59.000Z'),
                   ('w7-ourStart', '2026-12-22T01:36:00.000Z'),
                   ('w7-stkEnd', '2026-12-22T01:42:57.420Z'), ('w7-ourEnd-1', '2026-12-22T01:43:01.000Z'),
                   ('w7-ourEnd', '2026-12-22T01:43:02.000Z'), ('w7-ourEnd+1', '2026-12-22T01:43:03.000Z')):
        plan.append(('(c2)Bblue-boundary-%s' % tag, 'B-blue-D-SAT', t))
    # ---- (b5) A2-sat2-4436 / sat2-2397 "STK 判离间隙"两侧：看哪个量贴限 ----
    for tag, t in (('gapStart', '2026-12-27T10:53:15.234Z'), ('gapMid', '2026-12-27T10:53:18.500Z'),
                   ('gapEnd', '2026-12-27T10:53:21.788Z'), ('pre-5', '2026-12-27T10:53:10.000Z'),
                   ('post+6', '2026-12-27T10:53:28.000Z')):
        plan.append(('(b5)stkGap-A2-sat2-2397-w4-%s' % tag, 'A2-sat2-2397', t))
    for tag, t in (('gapStart', '2026-12-27T16:14:37.279Z'), ('gapMid', '2026-12-27T16:14:39.300Z'),
                   ('gapEnd', '2026-12-27T16:14:41.285Z'), ('pre-5', '2026-12-27T16:14:32.000Z'),
                   ('post+6', '2026-12-27T16:14:47.000Z')):
        plan.append(('(b5)stkGap-A2-sat2-4436-w26-%s' % tag, 'A2-sat2-4436', t))
    if args.section:
        plan = [x for x in plan if x[0].startswith(args.section)]

    results = []
    for purpose, key, t in plan:
        body = build_space_req(key, t)
        rec = {'purpose': purpose, 'key': key, 'timeUtc': t, 'request': body}
        if args.dry_run:
            rec.update(http=None, elapsedSec=None, response=None)
        else:
            code, raw, el = post(endpoint, body)
            try:
                resp = json.loads(raw) if isinstance(raw, str) else raw
            except ValueError:
                resp = raw
            rec.update(http=code, elapsedSec=round(el, 4), response=resp)
        results.append(rec)
        if not args.dry_run:
            r0 = (rec['response'] or {}).get('results') if isinstance(rec['response'], dict) else None
            brief = ''
            if r0:
                parts = []
                for x in r0:
                    parts.append('[%s×%s] vis=%s cond=%s dist=%.1fkm az=%.3f el=%.3f sun=%.3f rate=%.5f' % (
                        x.get('payloadId'), x.get('targetId'), x.get('visible'), x.get('firstFailedCondition'),
                        (x.get('distanceM') or 0) / 1000.0, x.get('azimuthDeg') or 0, x.get('elevationDeg') or 0,
                        x.get('sunAvoidanceAngleDeg') or 0, x.get('lineOfSightRateDegPerSec') or 0))
                brief = ' || '.join(parts)
            print('%-46s %s http=%s %.3fs %s' % (purpose, t, code, el, brief), flush=True)
    # ---- (f) BMISSILE：直接重放 STK09-check-B-00-10-00-req.json（三星 × 两弹道，同刻）----
    bm_req_path = os.path.join(data, 'results', 'our', 'STK09-check-B-00-10-00-req.json')
    if os.path.exists(bm_req_path) and not args.section:
        body = json.load(open(bm_req_path, encoding='utf-8'))
        rec = {'purpose': '(f)BMISSILE-replay-STK09-check-B-00-10-00', 'key': 'B-MISSILE_*', 'timeUtc': body['simulationTimeUtc'], 'request': body}
        if args.dry_run:
            rec.update(http=None, elapsedSec=None, response=None)
        else:
            code, raw, el = post(endpoint, body)
            rec.update(http=code, elapsedSec=round(el, 4), response=json.loads(raw) if isinstance(raw, str) else raw)
            print('%-48s %s http=%s %.3fs' % (rec['purpose'], rec['timeUtc'], code, el), flush=True)
        results.append(rec)
    out = os.path.join(os.path.dirname(os.path.abspath(__file__)), args.out)
    with open(out, 'w', encoding='utf-8') as f:
        json.dump({'endpoint': endpoint, 'timeoutSec': TIMEOUT, 'retry': 0, 'mode': 'serial',
                   'dryRun': args.dry_run, 'generatedUtc': datetime.now(timezone.utc).strftime('%Y-%m-%dT%H:%M:%SZ'),
                   'count': len(results), 'results': results}, f, ensure_ascii=False, indent=1)
    print('wrote %s (%d samples)' % (out, len(results)))


if __name__ == '__main__':
    sys.stdout.reconfigure(encoding='utf-8', errors='replace')
    main()
