# -*- coding: utf-8 -*-
"""
STK05 逐对对比分析脚本（2026-12-27）
输入：results/our/*.json（软件窗口证据，STK03 会话真实 HTTP 响应）
      results/stk/STK04_*.txt（STK 11 Access 区间导出，STK04 会话真实 COM 计算）
输出：对比数据.csv（92 行逐对指标）
      对比明细.md（每对两侧完整区间并列 + 1:1 边界差 + 拆分/合并/未匹配窗清单）
      scripts/stk05_mismatches.json（未匹配窗清单，供 stk05_attrib.py ⑤抽样归因）
配对口径（与 STK04 约束偏差.md / STK03 scenario-manifest.json 一致）：
  A1  10 对  OB_B_A1 × 10 TGT（软件=① sat1 目录约束；STK 原生无方位约束，STK 为方位超集）
  A2  50 对  5 星 × 10 TGT（软件=① 统一约束 500/12000/[-60,60]/0.3/30）
  C   12 对  3 星 × 4 站（STK 窗【起点】+300s preGuard 对齐，终点不移；站仰角 5/90）
  B   12 对  BMISSILE 6 + BBLUE 3 + BGPOINT 3（软件=② B1/B2/B3 响应按 target+payloadType 提取）
  D    6 对  DCONE 3 星 × 2 弹道（软件=⑥ offset 0）
  链   2 行  软件串联链 A'（W/W2 窗内 ① 计算）vs STK04 A2 区间与 W/W2 求交（无新增 STK 计算）
匹配算法：每软件窗取最大交集 STK 窗、每 STK 窗取最大交集软件窗；互为最优 = 1:1 匹配（计入边界差）；
一方一窗对另一方多窗 = 合并域（单独列出，不计边界差）；无交集 = only。
"""
import json, os, re, sys, csv
from datetime import datetime, timezone
from collections import Counter, defaultdict

BASE = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
OUR = os.path.join(BASE, 'results', 'our')
STK = os.path.join(BASE, 'results', 'stk')
MONTH = {'Jan':1,'Feb':2,'Mar':3,'Apr':4,'May':5,'Jun':6,'Jul':7,'Aug':8,'Sep':9,'Oct':10,'Nov':11,'Dec':12}

def p_stk(t):
    m = re.match(r'(\d+) (\w+) (\d+) (\d+):(\d+):(\d+)(?:\.(\d+))?', t)
    assert m, t
    d, mon, y, H, M, S, f = m.groups()
    ms = int((f or '0').ljust(3, '0')[:3])
    return datetime(int(y), MONTH[mon], int(d), int(H), int(M), int(S), ms*1000, tzinfo=timezone.utc).timestamp()

def p_iso(t):
    t = t.strip().replace('Z', '').replace('/', '-')
    if ' ' in t and 'T' not in t:
        t = t.replace(' ', 'T')
    fmt = '%Y-%m-%dT%H:%M:%S.%f' if '.' in t else '%Y-%m-%dT%H:%M:%S'
    return datetime.strptime(t, fmt).replace(tzinfo=timezone.utc).timestamp()

def f_iso(ep):
    return datetime.fromtimestamp(ep, timezone.utc).strftime('%Y-%m-%dT%H:%M:%S.') + '%03d' % int(ep % 1 * 1000)

SAT_STK = {1: 'OB_B_A2', 2: 'OB_A_A2', 3: 'CZ8A_RB_A2', 5: 'OB_H_A2', 6: 'OB_G_A2'}
TGT_STK = {2: 'TGT_ELECTRON_KICK_STAGE_R_B_2', 151: 'TGT_SOYUZ_MS_29_151',
           4436: 'TGT_COSMOS_970_DEB_4436', 4447: 'TGT_COSMOS_970_DEB_4447',
           10539: 'TGT_ONEWEB_0552_10539', 2397: 'TGT_CARBSAR_2397',
           8639: 'TGT_AAC_AIS_SAT3_8639', 10019: 'TGT_AAC_HSI_SAT2_10019',
           1209: 'TGT_COSMOS_2609_1209', 1210: 'TGT_SL_4_R_B_1210'}
STATION_STK = {'ST-CN-001': 'ST_KASHI', 'ST-CN-002': 'ST_TAIYUAN',
               'ST-CN-003': 'ST_XIAN', 'ST-CN-007': 'ST_SANYA'}
RED_STK = {'D-SAT': 'DSAT', 'A0176': 'A0176', 'A0174': 'A0174'}
MISSILE_STK = {'M-URUMQI': 'MISSILE_URUMQI', 'M-HONOLULU': 'MISSILE_HONOLULU'}
J = lambda *p: os.path.join(OUR, *p)
ld = lambda fn: json.load(open(J(fn), encoding='utf-8'))

def load_stk():
    idx = {}
    for fn in os.listdir(STK):
        if not (fn.startswith('STK04_') and fn.endswith('.txt')):
            continue
        txt = open(os.path.join(STK, fn), encoding='utf-8').read()
        g = re.search(r'^Group\s*:\s*(\S+)', txt, re.M).group(1)
        o, t = re.search(r'^Pair\s*:\s*(\S+)\s*->\s*(\S+)', txt, re.M).groups()
        cs = re.search(r'^Constraints\s*:\s*(.+)$', txt, re.M).group(1)
        wn = int(re.search(r'^Windows\s*:\s*(\d+)', txt, re.M).group(1))
        ts = float(re.search(r'^TotalSec\s*:\s*([\d.]+)', txt, re.M).group(1))
        cms = int(re.search(r'^ComputeMs\s*:\s*(\d+)', txt, re.M).group(1))
        wins = [(p_stk(m.group(1)), p_stk(m.group(2)))
                for m in re.finditer(r'^\s*\d+\s+(.+?)\s*->\s*(.+?)\s+[\d.]+s$', txt, re.M)]
        assert len(wins) == wn, (fn, len(wins), wn)
        idx[(g, o, t)] = dict(file=fn, group=g, obs=o, tgt=t, constraints=cs, windows=wins, totalSec=ts, computeMs=cms)
    return idx

def arcs_from_search(resp):
    out = {}
    for pr in resp['payloadResults']:
        for off in pr['allResults']:
            for vs in off.get('visibleSatellites', []):
                for plr in vs['payloadResults']:
                    for tg in plr['targets']:
                        out.setdefault((vs['satelliteId'], tg['targetId']), []).extend(
                            (p_iso(a['startTime']), p_iso(a['endTime'])) for a in tg['visibleArcs'])
    for k in out: out[k].sort()
    return out

def cross_search(req_fn, resp_fn):
    """① 请求（sat×tgt 全组合）+ 响应 -> [(satId,tgtId,窗口)] 全对（无窗为 []）"""
    req = ld(req_fn)
    arcs = arcs_from_search(ld(resp_fn))
    sids = [str(s.get('catalogId')) for s in req['satellites']]
    tids = [str(t.get('catalogId')) for t in req['targets']]
    return [(s, t, sorted(arcs.get((s, t), []))) for s in sids for t in tids]

def extract_pairs():
    P = []
    # --- A1 全组合 10 对 ---
    for s, t, w in cross_search('STK03-A1-sat1-req.json', 'STK03-A1-sat1-resp.json'):
        P.append(dict(path='A', group='A1', pairId='A1-%s' % t, ourObs='sat1 OBJECT B', stkObs='OB_B_A1',
                      ourTgt=t, stkTgt=TGT_STK[int(t)], ourWins=w,
                      stkKey=('A1', 'OB_B_A1', TGT_STK[int(t)]), shift=0.0,
                      constraint='目录口径 Range1000-4000/俯仰[-4,60]/ω<0.3/太阳90/方位(90,270]',
                      note='STK 未表达方位窗（D-az），STK 为方位超集'))
    # --- A2 全组合 50 对 ---
    for n, cid in [(1, 1), (2, 2), (3, 3), (5, 5), (6, 6)]:
        for s, t, w in cross_search('STK03-A2-sat%d-req.json' % n, 'STK03-A2-sat%d-resp.json' % n):
            assert s == str(cid)
            P.append(dict(path='A', group='A2', pairId='A2-sat%d-%s' % (n, t),
                          ourObs='sat%d %s' % (cid, SAT_STK[cid]), stkObs=SAT_STK[cid],
                          ourTgt=t, stkTgt=TGT_STK[int(t)], ourWins=w,
                          stkKey=('A2', SAT_STK[cid], TGT_STK[int(t)]), shift=0.0,
                          constraint='统一约束 Range500-12000/俯仰[-60,60]/ω<0.3/太阳30（D-sun 本影豁免差）', note=''))
    # --- C 12 对 ---
    c = ld('STK03-C-24h-resp.json')
    cname = {1: 'OBJECT B(id1)', 3: 'CZ-8A R/B(id3)', 5: 'OBJECT H(id5)'}
    for lsw in c['satelliteStationWindows']:
        sid, st = lsw['satelliteId'], lsw['stationId']
        P.append(dict(path='C', group='C', pairId='C-%d-%s' % (sid, st), ourObs=cname[sid], stkObs=SAT_STK[sid],
                      ourTgt=st, stkTgt=STATION_STK[st],
                      ourWins=[(p_iso(w['startTime']), p_iso(w['endTime'])) for w in lsw['windows']],
                      stkKey=('C', SAT_STK[sid], STATION_STK[st]), shift=300.0,
                      constraint='站仰角5/90（软件 minElevationDeg=10 半角换算）；STK 起点+300s 对齐 preGuard，终点不移',
                      note=''))
    # --- B1/B2 弹道 6 对 ---
    for src, tid, tg in [(ld('STK03-B1-3sat-resp.json'), 'M-URUMQI', 'MISSILE_URUMQI'),
                         (ld('STK03-B2-3sat-resp.json'), 'M-HONOLULU', 'MISSILE_HONOLULU')]:
        for sat in src['satellites']:
            P.append(dict(path='B', group='BMISSILE', pairId='B-%s-%s' % (tg, sat['satelliteId']),
                          ourObs=sat['satelliteId'], stkObs=RED_STK[sat['satelliteId']] + '_BSPACE',
                          ourTgt=tid, stkTgt=tg,
                          ourWins=[(p_iso(w['startTimeUtc']), p_iso(w['endTimeUtc'])) for w in sat['windows']
                                   if w.get('targetId') == tid],
                          stkKey=('BMISSILE', RED_STK[sat['satelliteId']] + '_BSPACE', tg), shift=0.0,
                          constraint='统一约束（同 A2），弹道 .e 星历 launch 00:00', note=''))
    # --- B3 蓝方星/地面点 6 对 ---
    for satid in ['D-SAT', 'A0176', 'A0174']:
        sat = ld('STK03-B3-%s-resp.json' % RED_STK[satid])['satellites'][0]
        by = lambda tid, pt: [(p_iso(w['startTimeUtc']), p_iso(w['endTimeUtc'])) for w in sat['windows']
                              if w.get('targetId') == tid and w.get('payloadType') == pt]
        blue, gnd = by('BLUE-2397', 'SPACE'), by('G-URUMQI', 'GROUND')
        gndSpc, bluePg = by('G-URUMQI', 'SPACE'), by('BLUE-2397', 'GROUND')
        P.append(dict(path='B', group='BBLUE', pairId='B-blue-%s' % satid, ourObs=satid,
                      stkObs=RED_STK[satid] + '_BSPACE', ourTgt='BLUE-2397(CARBSAR)', stkTgt='CARBSAR_COPY',
                      ourWins=blue, stkKey=('BBLUE', RED_STK[satid] + '_BSPACE', 'CARBSAR_COPY'), shift=0.0,
                      constraint='统一约束（同 A2）',
                      note='软件另有 P-GROUND×蓝方星 %d 窗，本轮 STK 未建该口径 Access 对（见报告待补）' % len(bluePg)))
        P.append(dict(path='B', group='BGPOINT', pairId='B-gnd-%s' % satid, ourObs=satid,
                      stkObs=RED_STK[satid] + '_BGROUND', ourTgt='G-URUMQI', stkTgt='G_URUMQI',
                      ourWins=gnd, stkKey=('BGPOINT', RED_STK[satid] + '_BGROUND', 'G_URUMQI'), shift=0.0,
                      constraint='对地约束 Range≤2500/俯仰[-85,-10]/ω<0.5/太阳20',
                      note='软件另有 P-SPACE×G-URUMQI %d 窗（俯仰[-60,60]宽口径），本轮 STK 未建该口径 Access 对' % len(gndSpc)))
    # --- D 6 对 ---
    for mid, tid, tg in [('urumqi', 'M-URUMQI', 'MISSILE_URUMQI'),
                         ('honolulu', 'M-HONOLULU', 'MISSILE_HONOLULU')]:
        pr = ld('STK03-D-%s-resp.json' % mid)['payloadResults'][0]
        off0 = [a for a in pr['allResults'] if a['offsetSecond'] == 0][0]
        non0 = [(a['offsetSecond'], a['visibleArcCount'], [v['satelliteId'] for v in a.get('visibleSatellites', [])])
                for a in pr['allResults'] if a['visibleArcCount'] > 0 or a.get('visibleSatellites')]
        for satid in ['D-SAT', 'A0176', 'A0174']:
            w = []
            for vs in off0.get('visibleSatellites', []):
                if vs['satelliteId'] == satid:
                    for plr in vs['payloadResults']:
                        for t in plr['targets']:
                            w.extend((p_iso(a['startTime']), p_iso(a['endTime'])) for a in t['visibleArcs'])
            P.append(dict(path='D', group='DCONE', pairId='D-%s-%s' % (RED_STK[satid], tg), ourObs=satid,
                          stkObs=RED_STK[satid] + '_DCONE', ourTgt=tid, stkTgt=tg, ourWins=w,
                          stkKey=('DCONE', RED_STK[satid] + '_DCONE', tg), shift=0.0,
                          constraint='环形锥天底角[59,79]⇔STK Elevation[11,31]+太阳45（D-cone 换算）',
                          note='软件非 0 偏移窗（STK .e 仅偏移 0，D-offset 偏差）：%s' % (non0 if non0 else '无')))
    return P

def best_maps(our, stk):
    EPS = 1e-6
    def ov(a, b): return min(a[1], b[1]) - max(a[0], b[0])
    def best(lst, other):
        res = {}
        for i, w in enumerate(lst):
            b, bj = 0.0, None
            for j, w2 in enumerate(other):
                o = ov(w, w2)
                if o > b: b, bj = o, j
            res[i] = bj
        return res
    o2s = best(our, stk)
    s2o = best(stk, our)
    n_stk = [sum(1 for w2 in stk if ov(w, w2) > EPS) for w in our]   # 该软件窗相交的 STK 窗数
    n_our = [sum(1 for w in our if ov(w, w2) > EPS) for w2 in stk]   # 该 STK 窗相交的软件窗数
    one2one = [i for i in range(len(our))
               if o2s[i] is not None and s2o[o2s[i]] == i
               and n_stk[i] == 1 and n_our[o2s[i]] == 1]
    return o2s, s2o, one2one, n_stk, n_our

def iou(our, stk):
    pts = sorted({x for iv in our + stk for x in iv})
    if not pts: return 1.0
    inter = union = 0.0
    for a, b in zip(pts, pts[1:]):
        ino = any(s <= a and b <= e for s, e in our)
        ins = any(s <= a and b <= e for s, e in stk)
        if ino and ins: inter += b - a
        if ino or ins: union += b - a
    return inter / union if union > 0 else 1.0

def analyze(our, stk):
    o2s, s2o, o2o, n_stk, n_our = best_maps(our, stk)
    durs_o = sum(e - s for s, e in our); durs_s = sum(e - s for s, e in stk)
    bd = [max(abs(stk[o2s[i]][0] - our[i][0]), abs(stk[o2s[i]][1] - our[i][1])) for i in o2o]
    domains = [i for i in range(len(our)) if o2s[i] is not None and i not in o2o]  # 拆分/合并域软件窗
    stkOnly = [j for j in range(len(stk)) if s2o[j] is None and n_our[j] == 0]
    ourOnly = [i for i in range(len(our)) if o2s[i] is None]
    return dict(o2s=o2s, s2o=s2o, o2o=o2o, ourDur=durs_o, stkDur=durs_s, bd=bd, domains=domains,
                stkOnly=stkOnly, ourOnly=ourOnly, n_stk=n_stk, n_our=n_our, iou=iou(our, stk))

def main():
    stk_idx = load_stk()
    pairs = extract_pairs()
    used_stk = set()
    rows, details, mism = [], [], []
    for p in pairs:
        key = p['stkKey']
        rec = stk_idx[key]; used_stk.add(key)
        stk = [(s + p['shift'], e) for (s, e) in rec['windows']]
        degen = [(s, e) for (s, e) in stk if e <= s]
        stk = [(s, e) for (s, e) in stk if e > s]
        our = sorted(p['ourWins'])
        a = analyze(our, stk)
        n_stk = a['n_stk']
        bd = a['bd']; stkRawN = len(rec['windows'])
        note = p['note']
        if degen:
            note = (note + '；' if note else '') + (
                'STK 原始 %d 窗中 %d 窗起点+300s 后退化（原始弧长<300s，软件 WindowNormalizer 同语义剔除）：%s'
                % (stkRawN, len(degen), '; '.join('%s~%s(%.0fs)' % (f_iso(s)[11:19], f_iso(e)[11:19], e - s) for s, e in degen)))
        rows.append(dict(path=p['path'], group=p['group'], pairId=p['pairId'], ourObs=p['ourObs'], stkObs=p['stkObs'],
                         ourTgt=p['ourTgt'], stkTgt=p['stkTgt'], constraint=p['constraint'],
                         ourN=len(our), stkN=len(stk), stkRawN=stkRawN, matchedN=len(a['o2o']),
                         ourDur=round(a['ourDur'], 3), stkDur=round(a['stkDur'], 3),
                         durDiff=round(a['stkDur'] - a['ourDur'], 3),
                         maxB=round(max(bd), 3) if bd else '', minB=round(min(bd), 3) if bd else '',
                         avgB=round(sum(bd) / len(bd), 3) if bd else '',
                         iou=round(a['iou'], 4), sameCount='Y' if len(our) == len(stk) else 'N',
                         note=note, stkFile=rec['file'], computeMs=rec['computeMs']))
        mism.append(dict(pairId=p['pairId'], group=p['group'], path=p['path'], constraint=p['constraint'],
                         stkOnly=[dict(j=j, start=f_iso(stk[j][0]), end=f_iso(stk[j][1]), dur=round(stk[j][1]-stk[j][0], 3)) for j in a['stkOnly']],
                         ourOnly=[dict(i=i, start=f_iso(our[i][0]), end=f_iso(our[i][1]), dur=round(our[i][1]-our[i][0], 3)) for i in a['ourOnly']],
                         domains=[dict(ourIdx=i, stkIdx=a['o2s'][i]) for i in a['domains']]))
        det = ['### %s [%s/%s]  %s × %s' % (p['pairId'], p['path'], p['group'], p['ourObs'], p['ourTgt']),
               '- 约束口径：%s' % p['constraint'],
               '- STK 导出：`results/stk/%s`（%s）' % (rec['file'], rec['constraints']),
               '- 软件 %d 窗 %.3fs / STK %d 窗 %.3fs（原始 %d）/ 1:1 匹配 %d / 总时长差 %+.3fs / IoU %.4f' % (
                   len(our), a['ourDur'], len(stk), a['stkDur'], stkRawN, len(a['o2o']),
                   a['stkDur'] - a['ourDur'], a['iou'])]
        if our or stk:
            det += ['', '| 软件# | 软件起止(UTC) | dur s | STK# | STK起止(移位后) | dur s | Δstart s | Δend s | 判定 |',
                    '|---|---|---|---|---|---|---|---|---|']
            for i, (s, e) in enumerate(our):
                oc = '%s ~ %s' % (f_iso(s)[11:23], f_iso(e)[11:23])
                j = a['o2s'][i]
                if j is None:
                    det.append('| %d | %s | %.0f | — | — | — | — | — | 软件-only |' % (i + 1, oc, e - s))
                elif j in a['o2o']:
                    ss, se = stk[j]
                    dS, dE = ss - s, se - e
                    flag = '' if max(abs(dS), abs(dE)) <= 30 else '；大边界差见归因'
                    det.append('| %d | %s | %.0f | %d | %s ~ %s | %.3f | %+.3f | %+.3f | 1:1%s |' % (
                        i + 1, oc, e - s, j + 1, f_iso(ss)[11:23], f_iso(se)[11:23], se - ss, dS, dE, flag))
                else:
                    ss, se = stk[j]
                    det.append('| %d | %s | %.0f | %d | %s ~ %s | %.3f | — | — | 拆分/合并域(软件窗与%d个STK窗相交) |' % (
                        i + 1, oc, e - s, j + 1, f_iso(ss)[11:23], f_iso(se)[11:23], se - ss, n_stk[i]))
            for j in a['stkOnly']:
                det.append('| — | — | — | %d | %s ~ %s | %.3f | — | — | STK-only |' % (
                    j + 1, f_iso(stk[j][0])[11:23], f_iso(stk[j][1])[11:23], stk[j][1] - stk[j][0]))
        if note:
            det.append('- 注：%s' % note)
        details.append('\n'.join(det))

    unused = set(stk_idx) - used_stk
    assert not unused, ('STK 文件未配对', sorted(unused))
    # ---- 串联链 2 行 ----
    sel = ld('STK03-chain-selections.json')
    W1 = (p_iso(sel['W_longestCoverage']['startTime']), p_iso(sel['W_longestCoverage']['endTime']))
    W2 = (p_iso(sel['W2_singleLink']['startTime']), p_iso(sel['W2_singleLink']['endTime']))
    for cname, W, fn, sats in [('chain-W', W1, 'STK03-chain-A1prime-resp.json', ['5', '1']),
                               ('chain-W2', W2, 'STK03-chain-A2prime-resp.json', ['1'])]:
        cr = arcs_from_search(ld(fn))
        our_all = sorted([iv for (sid, t), w in cr.items() if sid in sats for iv in w])
        stk_all = []
        for (g, ob, tg), rec in stk_idx.items():
            if g != 'A2' or ob not in [SAT_STK[int(s)] for s in sats]:
                continue
            for (s, e) in rec['windows']:
                a2, b2 = max(s, W[0]), min(e, W[1])
                if b2 > a2: stk_all.append((a2, b2))
        stk_all.sort()
        a = analyze(our_all, stk_all)
        rows.append(dict(path='链', group='chain', pairId=cname,
                         ourObs='+'.join('sat' + s for s in sats), stkObs='+'.join(SAT_STK[int(s)] for s in sats),
                         ourTgt='10TGT窗内', stkTgt='A2区间∩W',
                         constraint='所选覆盖窗 %s~%s 内 ① 统一约束（串联链）' % (f_iso(W[0])[11:19], f_iso(W[1])[11:19]),
                         ourN=len(our_all), stkN=len(stk_all), stkRawN=len(stk_all), matchedN=len(a['o2o']),
                         ourDur=round(a['ourDur'], 3), stkDur=round(a['stkDur'], 3),
                         durDiff=round(a['stkDur'] - a['ourDur'], 3),
                         maxB=round(max(a['bd']), 3) if a['bd'] else '', minB=round(min(a['bd']), 3) if a['bd'] else '',
                         avgB=round(sum(a['bd']) / len(a['bd']), 3) if a['bd'] else '',
                         iou=round(a['iou'], 4), sameCount='Y' if len(our_all) == len(stk_all) else 'N',
                         note='STK 侧=STK04 A2 导出区间与 W 求交（后处理，无新增 STK 计算）',
                         stkFile='STK04_A2_*.txt ∩ W', computeMs=0))
        details.append('\n'.join([
            '### %s [链/chain] 所选覆盖窗内可见对照 W=%s ~ %s' % (cname, f_iso(W[0]), f_iso(W[1])),
            '- 软件 %d 窗 %.3fs / STK(∩W) %d 窗 %.3fs / 1:1 匹配 %d / IoU %.4f / 最大边界差 %s' % (
                len(our_all), a['ourDur'], len(stk_all), a['stkDur'], len(a['o2o']), a['iou'],
                ('%.3fs' % max(a['bd'])) if a['bd'] else 'n/a'),
            '- 软件窗：' + ('; '.join('%s ~ %s' % (f_iso(s)[11:23], f_iso(e)[11:23]) for s, e in our_all) or '无'),
            '- STK窗：' + ('; '.join('%s ~ %s' % (f_iso(s)[11:23], f_iso(e)[11:23]) for s, e in stk_all) or '无')]))
    # ---- CSV ----
    cols = ['path','group','pairId','ourObs','stkObs','ourTgt','stkTgt','constraint','ourN','stkN','stkRawN','matchedN',
            'ourDur','stkDur','durDiff','maxB','minB','avgB','iou','sameCount','computeMs','stkFile','note']
    head = ['路径','组','对ID','软件观测星','STK观测星','软件目标','STK目标','约束口径','软件窗数','STK窗数(移位后)','STK原始窗数','1:1匹配窗数',
            '软件总时长s','STK总时长s','总时长差s(STK-软件)','最大边界差s','最小边界差s','平均|边界差|s','重叠率IoU','窗数一致','STK计算耗时ms','STK导出文件','备注']
    with open(os.path.join(BASE, '对比数据.csv'), 'w', newline='', encoding='utf-8-sig') as f:
        w = csv.writer(f); w.writerow(head)
        for r in rows: w.writerow([str(r[c]) for c in cols])
    with open(os.path.join(BASE, '对比明细.md'), 'w', encoding='utf-8') as f:
        f.write('# STK05 逐对对比明细（软件 vs STK，2026-12-27）\n\n')
        f.write('口径：Δstart/Δend = STK − 软件（秒，STK 为基准，仅 1:1 匹配窗计）；C 组 STK 窗**起点**+300s（preGuard 对齐，终点不移）；'
                'IoU = Σ交集/Σ并集（该对两侧全部区间）；匹配 = 双向最大交集互最优记 1:1，一窗对多窗记合并域，无交集记 only。\n\n')
        f.write('\n\n---\n\n'.join(details) + '\n')
    json.dump(mism, open(os.path.join(BASE, 'scripts', 'stk05_mismatches.json'), 'w', encoding='utf-8'),
              ensure_ascii=False, indent=1)
    # ---- 摘要 ----
    print('rows=%d (expect 92)' % len(rows))
    cnt = Counter((r['path'], r['group']) for r in rows)
    print(dict(cnt))
    nm = [r for r in rows if r['sameCount'] == 'N']
    print('count-mismatch pairs: %d' % len(nm))
    for r in nm:
        print('  %-18s our=%-3s stk=%-3s raw=%-3s m1=%-3s maxB=%s iou=%s' % (
            r['pairId'], r['ourN'], r['stkN'], r['stkRawN'], r['matchedN'], r['maxB'], r['iou']))
    allb = [r['maxB'] for r in rows if r['maxB'] != '']
    print('1:1 matched windows=%d, global maxB=%s' % (sum(r['matchedN'] for r in rows), max(allb) if allb else 'n/a'))
    big = [r for r in rows if r['maxB'] != '' and r['maxB'] > 30]
    print('pairs with maxB>30s: %d -> %s' % (len(big), [(r['pairId'], r['maxB']) for r in big]))
    oo = sum(len(x['ourOnly']) for x in mism); so = sum(len(x['stkOnly']) for x in mism)
    mg = sum(len(x['domains']) for x in mism)
    print('unmatched: ourOnly=%d stkOnly=%d domain-our-windows=%d' % (oo, so, mg))
    print('D note sample:', [r['note'] for r in rows if r['group'] == 'DCONE'])

if __name__ == '__main__':
    sys.stdout.reconfigure(encoding='utf-8', errors='replace')
    main()
