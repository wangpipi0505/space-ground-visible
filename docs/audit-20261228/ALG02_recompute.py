# -*- coding: utf-8 -*-
"""
ALG02 STK 精度独立重算脚本（2026-12-28，审核员独立编写，不复用 stk05_compare.py 任何代码）

目的：对 STK05/STK07/STK08/STK09 交付的 91 键三件套（manual-comparison/<key>.our.json / .stk.txt /
.inputs.json）做**独立**重算，再与 对比数据.csv 的 92 行逐项比对，输出：
  ALG02_pairs.csv        每对指标（窗数/匹配/IoU/边界差/only 清单），含与报告 CSV 的逐列对照
  ALG02_windows.csv      每个 1:1 匹配窗的 Δstart/Δend（STK−软件，秒）
  ALG02_unmatched.csv    软件-only / STK-only / 拆分合并域 窗清单
  ALG02_summary.json     汇总统计（含多口径敏感性）
  ALG02_detail_label_check.csv  对比明细.md 逐窗"判定"列与本脚本分类的对照（登记渲染缺陷）

运行：python -I -X utf8 docs/audit-20261228/ALG02_recompute.py [--base <仓库根>]
仅依赖标准库；确定性输出；不调用任何服务、不修改任何输入。

匹配规则（显式声明，见 match_exclusive）：
  M1 "互最优+排他"：软件窗 i 与 STK 窗 j 正时长相交，且 j 是 i 的最大交集窗、i 是 j 的最大交集窗，
      并且 i 只与 1 个 STK 窗相交、j 只与 1 个软件窗相交 → 1:1 匹配（计入边界差）。
      **不设起止容差**：匹配只看区间相交关系，不看边界差大小；边界差是匹配后的观测量。
      一窗对多窗 → 拆分/合并域（不计边界差，另以"包络差"给出）；零交集 → only。
  M3 "相邻合并后再 M1"：先把软件侧首尾相接（next.start == cur.end）的窗合并为包络，再做 M1。
      用于检验 B-blue "软件相邻窗拆分" 归因。
  容差敏感性：对 M1 匹配窗统计 max(|Δstart|,|Δend|) ≤ T 的比例，T∈{1,2,5,10,30,60} s。
"""
import argparse
import csv
import json
import os
import re
import statistics
import sys
from collections import OrderedDict, defaultdict

MONTH = {'Jan': 1, 'Feb': 2, 'Mar': 3, 'Apr': 4, 'May': 5, 'Jun': 6,
         'Jul': 7, 'Aug': 8, 'Sep': 9, 'Oct': 10, 'Nov': 11, 'Dec': 12}
TOLS = (1.0, 2.0, 5.0, 10.0, 30.0, 60.0)
EPS = 1e-6


# ---------------------------------------------------------------- 时间解析（独立实现）
def _to_epoch(y, mo, d, h, mi, s, ms):
    """用历元日算法独立计算 UTC 秒，避免依赖 datetime 的平台本地时区。"""
    # 天数：1970-01-01 起的整数日（proleptic Gregorian）
    a = (14 - mo) // 12
    yy = y + 4800 - a
    mm = mo + 12 * a - 3
    jdn = d + (153 * mm + 2) // 5 + 365 * yy + yy // 4 - yy // 100 + yy // 400 - 32045
    days = jdn - 2440588  # 1970-01-01 的 JDN = 2440588
    return days * 86400.0 + h * 3600 + mi * 60 + s + ms / 1000.0


def parse_stk_time(t):
    """'27 Dec 2026 10:58:31.701' -> epoch 秒（UTC）。"""
    m = re.fullmatch(r'\s*(\d{1,2}) (\w{3}) (\d{4}) (\d{2}):(\d{2}):(\d{2})(?:\.(\d+))?\s*', t)
    if not m:
        raise ValueError('bad STK time: %r' % t)
    d, mon, y, hh, mm, ss, frac = m.groups()
    ms = int((frac or '0').ljust(3, '0')[:3])
    return _to_epoch(int(y), MONTH[mon], int(d), int(hh), int(mm), int(ss), ms)


def parse_iso_time(t):
    """'2026-12-27T20:04:26.000Z' / '...Z' / '2026/12/22 00:08:20.000' -> epoch 秒（UTC）。"""
    t = t.strip()
    t = t.replace('/', '-')
    m = re.fullmatch(r'(\d{4})-(\d{2})-(\d{2})[T ](\d{2}):(\d{2}):(\d{2})(?:\.(\d+))?(?:Z|\+00:00)?', t)
    if not m:
        raise ValueError('bad ISO time: %r' % t)
    y, mo, d, hh, mm, ss, frac = m.groups()
    ms = int((frac or '0').ljust(3, '0')[:3])
    return _to_epoch(int(y), int(mo), int(d), int(hh), int(mm), int(ss), ms)


def fmt_epoch(ep):
    """epoch 秒 -> 'YYYY-MM-DDTHH:MM:SS.mmmZ'（独立反算，用于落盘）。"""
    ms_total = int(round(ep * 1000))
    days, rem = divmod(ms_total, 86400000)
    jdn = days + 2440588
    a = jdn + 32044
    b = (4 * a + 3) // 146097
    c = a - 146097 * b // 4
    d = (4 * c + 3) // 1461
    e = c - 1461 * d // 4
    mm = (5 * e + 2) // 153
    day = e - (153 * mm + 2) // 5 + 1
    month = mm + 3 - 12 * (mm // 10)
    year = 100 * b + d - 4800 + mm // 10
    h, rem = divmod(rem, 3600000)
    mi, rem = divmod(rem, 60000)
    s, ms = divmod(rem, 1000)
    return '%04d-%02d-%02dT%02d:%02d:%02d.%03dZ' % (year, month, day, h, mi, s, ms)


def fmt_hms(ep):
    return fmt_epoch(ep)[11:23]


# ---------------------------------------------------------------- 文件装载
def load_our(path):
    d = json.load(open(path, encoding='utf-8'))
    wins = []
    for w in d['windows']:
        s, e = parse_iso_time(w['startUtc']), parse_iso_time(w['endTime' if 'endTime' in w else 'endUtc'])
        # 交叉核对：ISO 字符串解析值与文件内 epoch 字段（若存在）应一致到 1 ms
        if 'startEpochSec' in w and abs(w['startEpochSec'] - s) > 1e-3:
            raise AssertionError('our epoch/startUtc mismatch %s: %r vs %r' % (path, w['startEpochSec'], s))
        if 'endEpochSec' in w and abs(w['endEpochSec'] - e) > 1e-3:
            raise AssertionError('our epoch/endUtc mismatch %s: %r vs %r' % (path, w['endEpochSec'], e))
        wins.append((s, e))
    wins.sort()
    return d, wins


def load_stk(path):
    txt = open(path, encoding='utf-8').read()
    head = {}
    for line in txt.splitlines():
        m = re.match(r'^([A-Za-z0-9]+)\s*:\s*(.*)$', line)
        if m:
            head[m.group(1)] = m.group(2).strip()
    wins = []
    pat = re.compile(r'^\s*(\d+)\s+(\d{1,2} \w{3} \d{4} \d{2}:\d{2}:\d{2}(?:\.\d+)?)\s*->\s*'
                     r'(\d{1,2} \w{3} \d{4} \d{2}:\d{2}:\d{2}(?:\.\d+)?)\s+([\d.]+)s\s*$')
    for line in txt.splitlines():
        m = pat.match(line)
        if m:
            s, e = parse_stk_time(m.group(2)), parse_stk_time(m.group(3))
            dur = float(m.group(4))
            if abs((e - s) - dur) > 0.0015:
                raise AssertionError('STK dur mismatch %s: %r' % (path, line))
            wins.append((s, e))
    declared = int(head.get('Windows', '-1'))
    if declared != len(wins):
        raise AssertionError('STK Windows header %d != parsed %d in %s' % (declared, len(wins), path))
    total = float(head.get('TotalSec', 'nan'))
    if abs(total - sum(e - s for s, e in wins)) > 0.01 * max(1, len(wins)):
        raise AssertionError('STK TotalSec header %.3f != sum in %s' % (total, path))
    return head, wins


def load_inputs(path):
    return json.load(open(path, encoding='utf-8'))


# ---------------------------------------------------------------- 区间运算
def overlap(a, b):
    return min(a[1], b[1]) - max(a[0], b[0])


def merge_touching(ivs, gap=0.0):
    """合并相接/重叠区间（next.start <= cur.end + gap）。"""
    out = []
    for s, e in sorted(ivs):
        if out and s <= out[-1][1] + gap:
            out[-1] = (out[-1][0], max(out[-1][1], e))
        else:
            out.append((s, e))
    return out


def iou(a_ivs, b_ivs):
    """Σ交集/Σ并集（两侧全部区间，扫描线；相邻相接区间在端点处自然连续）。"""
    pts = sorted({x for iv in a_ivs + b_ivs for x in iv})
    if not pts:
        return 1.0
    inter = union = 0.0
    for p, q in zip(pts, pts[1:]):
        mid = (p + q) / 2.0
        ia = any(s <= mid < e for s, e in a_ivs)
        ib = any(s <= mid < e for s, e in b_ivs)
        if ia and ib:
            inter += q - p
        if ia or ib:
            union += q - p
    return inter / union if union > 0 else 1.0


def match_exclusive(our, stk):
    """M1：互最优+排他。返回 dict：
       pairs=[(i,j)], domain_our=set(i), our_only=set(i), stk_only=set(j),
       n_stk_per_our[i], n_our_per_stk[j]"""
    n, m = len(our), len(stk)
    ov = [[overlap(a, b) for b in stk] for a in our]
    n_stk = [sum(1 for x in row if x > EPS) for row in ov]           # 每软件窗相交的 STK 窗数
    n_our = [sum(1 for i in range(n) if ov[i][j] > EPS) for j in range(m)]  # 每 STK 窗相交的软件窗数

    def best(row):
        bj, bv = None, 0.0
        for j, v in enumerate(row):
            if v > bv:
                bj, bv = j, v
        return bj
    o2s = [best(row) for row in ov]
    s2o = [best([ov[i][j] for i in range(n)]) for j in range(m)]
    pairs, dom, oo = [], set(), set()
    for i in range(n):
        j = o2s[i]
        if j is None:
            oo.add(i)
        elif s2o[j] == i and n_stk[i] == 1 and n_our[j] == 1:
            pairs.append((i, j))
        else:
            dom.add(i)
    so = {j for j in range(m) if n_our[j] == 0}
    return dict(pairs=pairs, domain_our=dom, our_only=oo, stk_only=so,
                n_stk_per_our=n_stk, n_our_per_stk=n_our, o2s=o2s, s2o=s2o)


def pct(vals, p):
    """线性插值分位数（与 numpy 默认 'linear' 一致）。"""
    if not vals:
        return None
    v = sorted(vals)
    k = (len(v) - 1) * p
    f, c = int(k), min(int(k) + 1, len(v) - 1)
    return v[f] + (v[c] - v[f]) * (k - f)


def stats(vals):
    if not vals:
        return dict(n=0)
    return dict(n=len(vals), median=round(statistics.median(vals), 4), mean=round(statistics.fmean(vals), 4),
                p95=round(pct(vals, 0.95), 4), max=round(max(vals), 4), min=round(min(vals), 4))


# ---------------------------------------------------------------- 主流程
def analyze_pair(key, our, stk_raw, shift, our_json, inputs, head):
    """单对全量指标（M1 与 M3 两套匹配）。"""
    shifted = [(s + shift, e) for s, e in stk_raw]
    degen = [(s, e) for s, e in shifted if e <= s]
    stk = [(s, e) for s, e in shifted if e > s]
    M = match_exclusive(our, stk)
    our_m = merge_touching(our, 0.0)
    M3 = match_exclusive(our_m, stk)
    rows_w, rows_u = [], []
    for i, j in M['pairs']:
        ds, de = stk[j][0] - our[i][0], stk[j][1] - our[i][1]
        # 采样口径（TimeWindowScanner.java）：start=首个可见采样（真值∈(our_start-1, our_start]）；
        # end：①/② 用 scanStates → 首个不可见采样（真值∈[our_end-1, our_end]）；③ 用 scan → 最后可见采样
        # （真值∈[our_end, our_end+1]，DownlinkPlanner.java:245 / TimeWindowScanner.java:82-83）。
        end_inclusive = inputs.get('group') == 'C'
        lo_s, hi_s = our[i][0] - 1.0, our[i][0]
        lo_e, hi_e = (our[i][1], our[i][1] + 1.0) if end_inclusive else (our[i][1] - 1.0, our[i][1])
        mid_s, mid_e = (lo_s + hi_s) / 2.0, (lo_e + hi_e) / 2.0
        rows_w.append(OrderedDict([
            ('key', key), ('group', inputs.get('group', '')), ('ourIdx', i + 1), ('stkIdx', j + 1),
            ('endSemantic', 'lastVisible(C/③)' if end_inclusive else 'firstInvisible(A/B/chain,①②)'),
            ('ourStartUtc', fmt_epoch(our[i][0])), ('ourEndUtc', fmt_epoch(our[i][1])),
            ('stkStartUtc', fmt_epoch(stk[j][0])), ('stkEndUtc', fmt_epoch(stk[j][1])),
            ('ourDurSec', round(our[i][1] - our[i][0], 3)), ('stkDurSec', round(stk[j][1] - stk[j][0], 3)),
            ('deltaStartSec', round(ds, 3)), ('deltaEndSec', round(de, 3)),
            ('absDeltaStart', round(abs(ds), 3)), ('absDeltaEnd', round(abs(de), 3)),
            ('maxAbsBoundarySec', round(max(abs(ds), abs(de)), 3)),
            ('quantStartInMinus1To0', -1.0 < ds <= 0.0), ('quantEndIn0To1', 0.0 <= de < 1.0),
            ('stkStartInsideStartBracket', lo_s < stk[j][0] <= hi_s),
            ('stkEndInsideEndBracket', lo_e <= stk[j][1] <= hi_e),
            ('residStartVsBracketMid', round(stk[j][0] - mid_s, 3)),
            ('residEndVsBracketMid', round(stk[j][1] - mid_e, 3)),
            # 超出采样括号的余量（STK 边界到软件 1 s 括号最近端点的距离；在括号内为 0）
            ('excessStartSec', round(max(0.0, lo_s - stk[j][0], stk[j][0] - hi_s), 3)),
            ('excessEndSec', round(max(0.0, lo_e - stk[j][1], stk[j][1] - hi_e), 3)),
        ]))
    # 拆分/合并域：软件包络 vs 其最大交集 STK 窗 的包络差
    env_rows = []
    emitted_domain = set()
    for i in sorted(M['domain_our']):
        j = M['o2s'][i]
        # 找出与该 STK 窗相交的全部软件窗，合并为包络
        grp = [k for k in range(len(our)) if overlap(our[k], stk[j]) > EPS]
        if j in emitted_domain:
            continue
        emitted_domain.add(j)
        s0 = min(our[k][0] for k in grp)
        e0 = max(our[k][1] for k in grp)
        # 与该软件窗组相交的全部 STK 窗（合并域另一侧可能是多个 STK 窗），取其并集包络
        stk_grp = sorted(k2 for k2 in range(len(stk)) if any(overlap(our[k], stk[k2]) > EPS for k in grp))
        t0 = min(stk[k2][0] for k2 in stk_grp)
        t1 = max(stk[k2][1] for k2 in stk_grp)
        env_rows.append(OrderedDict([
            ('key', key), ('group', inputs.get('group', '')), ('stkIdx', ';'.join(str(k2 + 1) for k2 in stk_grp)),
            ('softwareWindows', ';'.join(str(k + 1) for k in grp)),
            ('softwareEnvelopeUtc', '%s ~ %s' % (fmt_epoch(s0), fmt_epoch(e0))),
            ('stkEnvelopeUtc', '%s ~ %s' % (fmt_epoch(t0), fmt_epoch(t1))),
            ('stkGapInsideEnvelopeSec', round(sum(stk[stk_grp[m + 1]][0] - stk[stk_grp[m]][1] for m in range(len(stk_grp) - 1)), 3)),
            ('envDeltaStartSec', round(t0 - s0, 3)), ('envDeltaEndSec', round(t1 - e0, 3)),
            ('envMaxAbsBoundarySec', round(max(abs(t0 - s0), abs(t1 - e0)), 3)),
        ]))
        for k in grp:
            rows_u.append(OrderedDict([('key', key), ('group', inputs.get('group', '')), ('side', '软件'),
                                       ('kind', '拆分/合并域'), ('idx', k + 1),
                                       ('startUtc', fmt_epoch(our[k][0])), ('endUtc', fmt_epoch(our[k][1])),
                                       ('durSec', round(our[k][1] - our[k][0], 3))]))
    for i in sorted(M['our_only']):
        rows_u.append(OrderedDict([('key', key), ('group', inputs.get('group', '')), ('side', '软件'),
                                   ('kind', '软件-only'), ('idx', i + 1),
                                   ('startUtc', fmt_epoch(our[i][0])), ('endUtc', fmt_epoch(our[i][1])),
                                   ('durSec', round(our[i][1] - our[i][0], 3))]))
    for j in sorted(M['stk_only']):
        rows_u.append(OrderedDict([('key', key), ('group', inputs.get('group', '')), ('side', 'STK'),
                                   ('kind', 'STK-only'), ('idx', j + 1),
                                   ('startUtc', fmt_epoch(stk[j][0])), ('endUtc', fmt_epoch(stk[j][1])),
                                   ('durSec', round(stk[j][1] - stk[j][0], 3))]))
    for s, e in degen:
        rows_u.append(OrderedDict([('key', key), ('group', inputs.get('group', '')), ('side', 'STK'),
                                   ('kind', 'STK-退化(移位后end<=start)'), ('idx', ''),
                                   ('startUtc', fmt_epoch(s)), ('endUtc', fmt_epoch(e)),
                                   ('durSec', round(e - s, 3))]))
    bd = [r['maxAbsBoundarySec'] for r in rows_w]
    our_dur = sum(e - s for s, e in our)
    stk_dur = sum(e - s for s, e in stk)
    bd3 = []
    for i, j in M3['pairs']:
        bd3.append(max(abs(stk[j][0] - our_m[i][0]), abs(stk[j][1] - our_m[i][1])))
    row = OrderedDict([
        ('key', key), ('group', inputs.get('group', '')),
        ('path', inputs.get('csvPath', '')),
        ('ourCount', len(our)), ('stkCountRaw', len(stk_raw)), ('stkShiftSec', shift),
        ('stkDegenerateCount', len(degen)), ('stkCountShifted', len(stk)),
        ('matched1to1', len(M['pairs'])), ('domainOurCount', len(M['domain_our'])),
        ('ourOnlyCount', len(M['our_only'])), ('stkOnlyCount', len(M['stk_only'])),
        ('countEqual', 'Y' if len(our) == len(stk) else 'N'),
        ('ourDurSec', round(our_dur, 3)), ('stkDurSec', round(stk_dur, 3)),
        ('durDiffStkMinusOur', round(stk_dur - our_dur, 3)),
        ('iou', round(iou(our, stk), 4)),
        ('maxBoundarySec', round(max(bd), 3) if bd else ''),
        ('minBoundarySec', round(min(bd), 3) if bd else ''),
        ('meanBoundarySec', round(statistics.fmean(bd), 3) if bd else ''),
        ('medianBoundarySec', round(statistics.median(bd), 3) if bd else ''),
        ('mergedOurCount', len(our_m)), ('mergedMatched1to1', len(M3['pairs'])),
        ('mergedMaxBoundarySec', round(max(bd3), 3) if bd3 else ''),
        ('ourWindowsJsonCount', our_json.get('windowCount')),
        ('stkWindowsHeader', head.get('Windows')),
        ('stkConstraints', head.get('Constraints', '')),
    ])
    return row, rows_w, rows_u, env_rows, M


def load_report_csv(path):
    """读取 对比数据.csv（UTF-8 BOM），按 对ID 建索引。"""
    rows = {}
    with open(path, encoding='utf-8-sig', newline='') as f:
        for r in csv.DictReader(f):
            rows[r['对ID']] = r
    return rows


def num(v):
    if v is None or v == '':
        return None
    try:
        return float(v)
    except ValueError:
        return None


def compare_with_report(pairs_rows, report_rows):
    out = []
    for r in pairs_rows:
        rep = report_rows.get(r['key'])
        if rep is None:
            out.append(OrderedDict([('key', r['key']), ('inReportCsv', 'N')] + list(r.items())))
            continue
        checks = [
            ('软件窗数', r['ourCount'], num(rep['软件窗数'])),
            ('STK窗数(移位后)', r['stkCountShifted'], num(rep['STK窗数(移位后)'])),
            ('STK原始窗数', r['stkCountRaw'], num(rep['STK原始窗数'])),
            ('1:1匹配窗数', r['matched1to1'], num(rep['1:1匹配窗数'])),
            ('软件总时长s', r['ourDurSec'], num(rep['软件总时长s'])),
            ('STK总时长s', r['stkDurSec'], num(rep['STK总时长s'])),
            ('重叠率IoU', r['iou'], num(rep['重叠率IoU'])),
            ('窗数一致', r['countEqual'], rep['窗数一致']),
        ]
        if r['maxBoundarySec'] != '':
            checks += [('最大边界差s', r['maxBoundarySec'], num(rep['最大边界差s'])),
                       ('最小边界差s', r['minBoundarySec'], num(rep['最小边界差s'])),
                       ('平均|边界差|s', r['meanBoundarySec'], num(rep['平均|边界差|s']))]
        diffs = []
        for name, mine, theirs in checks:
            if isinstance(mine, (int, float)) and isinstance(theirs, (int, float)):
                if abs(float(mine) - float(theirs)) > 0.0015:
                    diffs.append('%s: 我=%s 报告=%s' % (name, mine, theirs))
            elif str(mine) != str(theirs):
                diffs.append('%s: 我=%s 报告=%s' % (name, mine, theirs))
        out.append(OrderedDict([('key', r['key']), ('inReportCsv', 'Y'),
                                ('reportCsvConsistent', 'Y' if not diffs else 'N'),
                                ('reportCsvDiffs', ' | '.join(diffs))] + list(r.items())))
    return out


def check_detail_labels(detail_path, per_pair_M, per_pair_windows):
    """解析 对比明细.md 每键表格的 判定 列，与本脚本分类对照。"""
    if not os.path.exists(detail_path):
        return [], 'missing'
    txt = open(detail_path, encoding='utf-8').read()
    sections = re.split(r'^### ', txt, flags=re.M)[1:]
    out = []
    for sec in sections:
        key = sec.split()[0]
        if key not in per_pair_M:
            continue
        M = per_pair_M[key]
        pairs = {(i + 1, j + 1) for i, j in M['pairs']}
        dom = {i + 1 for i in M['domain_our']}
        for line in sec.splitlines():
            cells = [c.strip() for c in line.strip().strip('|').split('|')]
            # 表头 9 列：软件# | 软件起止 | dur | STK# | STK起止 | dur | Δstart | Δend | 判定
            if len(cells) < 9 or not re.fullmatch(r'\d+', cells[0]):
                continue
            i = int(cells[0])
            if cells[3] == '—' or cells[3] == '-':
                continue
            j = int(cells[3])
            shown = cells[8]
            if (i, j) in pairs:
                mine = '1:1'
            elif i in dom:
                mine = '拆分/合并域'
            else:
                mine = '其他'
            shown_cls = '1:1' if shown.startswith('1:1') else ('拆分/合并域' if shown.startswith('拆分/合并域') else shown)
            out.append(OrderedDict([('key', key), ('ourIdx', i), ('stkIdx', j),
                                    ('detailDocLabel', shown_cls), ('recomputeLabel', mine),
                                    ('consistent', 'Y' if shown_cls == mine else 'N')]))
    return out, 'ok'


def recompute_chain(data, report_rows):
    """串联链 2 行：软件=STK03-chain-*-resp.json 全部弧段（按所选星）；STK=STK04 A2 区间 ∩ W（后处理）。"""
    our_dir = os.path.join(data, 'results', 'our')
    stk_dir = os.path.join(data, 'results', 'stk')
    sel_path = os.path.join(our_dir, 'STK03-chain-selections.json')
    if not os.path.exists(sel_path):
        return [], []
    sel = json.load(open(sel_path, encoding='utf-8'))
    Ws = {'chain-W': (parse_iso_time(sel['W_longestCoverage']['startTime']), parse_iso_time(sel['W_longestCoverage']['endTime'])),
          'chain-W2': (parse_iso_time(sel['W2_singleLink']['startTime']), parse_iso_time(sel['W2_singleLink']['endTime']))}
    sats = {'chain-W': ('5', '1'), 'chain-W2': ('1',)}
    files = {'chain-W': 'STK03-chain-A1prime-resp.json', 'chain-W2': 'STK03-chain-A2prime-resp.json'}
    stk_sat = {'5': 'OB_H_A2', '1': 'OB_B_A2'}
    # STK04 A2 文件索引（按观测星）
    stk_by_obs = defaultdict(list)
    for fn in sorted(os.listdir(stk_dir)):
        if fn.startswith('STK04_A2_') and fn.endswith('.txt'):
            obs = fn[len('STK04_A2_'):].split('__')[0]
            _, wins = load_stk(os.path.join(stk_dir, fn))
            stk_by_obs[obs].extend(wins)
    rows, wrows = [], []
    for cname in ('chain-W', 'chain-W2'):
        W = Ws[cname]
        resp = json.load(open(os.path.join(our_dir, files[cname]), encoding='utf-8'))
        our = []
        for pr in resp['payloadResults']:
            for off in pr['allResults']:
                for vs in off.get('visibleSatellites', []):
                    for plr in vs['payloadResults']:
                        for tg in plr['targets']:
                            for a in tg['visibleArcs']:
                                our.append((parse_iso_time(a['startTime']), parse_iso_time(a['endTime']),
                                            str(vs['satelliteId']), str(tg['targetId'])))
        our.sort()
        stk = []
        for sid in sats[cname]:
            for s, e in stk_by_obs[stk_sat[sid]]:
                a2, b2 = max(s, W[0]), min(e, W[1])
                if b2 > a2:
                    stk.append((a2, b2))
        stk.sort()
        M = match_exclusive([(s, e) for s, e, _, _ in our], stk)
        bd = [max(abs(stk[j][0] - our[i][0]), abs(stk[j][1] - our[i][1])) for i, j in M['pairs']]
        clipped = sum(1 for i, j in M['pairs'] for (a, b) in ((our[i][0], W[0]), (our[i][1], W[1])) if abs(a - b) < 1e-6)
        rows.append(OrderedDict([
            ('key', cname), ('W', '%s ~ %s' % (fmt_epoch(W[0]), fmt_epoch(W[1]))),
            ('ourCount', len(our)), ('stkCountIntersected', len(stk)), ('matched1to1', len(M['pairs'])),
            ('domainOurCount', len(M['domain_our'])), ('ourOnlyCount', len(M['our_only'])), ('stkOnlyCount', len(M['stk_only'])),
            ('ourDurSec', round(sum(e - s for s, e, _, _ in our), 3)), ('stkDurSec', round(sum(e - s for s, e in stk), 3)),
            ('iou', round(iou([(s, e) for s, e, _, _ in our], stk), 4)),
            ('maxBoundarySec', round(max(bd), 3) if bd else ''), ('minBoundarySec', round(min(bd), 3) if bd else ''),
            ('meanBoundarySec', round(statistics.fmean(bd), 3) if bd else ''),
            ('edgesClippedAtW', clipped),
            ('reportMaxBoundary', (report_rows.get(cname) or {}).get('最大边界差s')),
            ('reportIoU', (report_rows.get(cname) or {}).get('重叠率IoU')),
            ('reportMatched', (report_rows.get(cname) or {}).get('1:1匹配窗数')),
        ]))
        for i, j in M['pairs']:
            wrows.append(OrderedDict([('key', cname), ('group', 'chain'), ('ourIdx', i + 1), ('stkIdx', j + 1),
                                      ('ourStartUtc', fmt_epoch(our[i][0])), ('ourEndUtc', fmt_epoch(our[i][1])),
                                      ('stkStartUtc', fmt_epoch(stk[j][0])), ('stkEndUtc', fmt_epoch(stk[j][1])),
                                      ('ourDurSec', round(our[i][1] - our[i][0], 3)), ('stkDurSec', round(stk[j][1] - stk[j][0], 3)),
                                      ('deltaStartSec', round(stk[j][0] - our[i][0], 3)), ('deltaEndSec', round(stk[j][1] - our[i][1], 3)),
                                      ('absDeltaStart', round(abs(stk[j][0] - our[i][0]), 3)), ('absDeltaEnd', round(abs(stk[j][1] - our[i][1]), 3)),
                                      ('maxAbsBoundarySec', round(max(abs(stk[j][0] - our[i][0]), abs(stk[j][1] - our[i][1])), 3)),
                                      ('quantStartInMinus1To0', -1.0 < stk[j][0] - our[i][0] <= 0.0),
                                      ('quantEndIn0To1', 0.0 <= stk[j][1] - our[i][1] < 1.0),
                                      ('endSemantic', 'firstInvisible(A/B/chain,①②)'),
                                      ('stkStartInsideStartBracket', our[i][0] - 1.0 < stk[j][0] <= our[i][0]),
                                      ('stkEndInsideEndBracket', our[i][1] - 1.0 <= stk[j][1] <= our[i][1]),
                                      ('residStartVsBracketMid', round(stk[j][0] - (our[i][0] - 0.5), 3)),
                                      ('residEndVsBracketMid', round(stk[j][1] - (our[i][1] - 0.5), 3))]))
    return rows, wrows


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--base', default=os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', '..'))
    args = ap.parse_args()
    base = os.path.abspath(args.base)
    data = os.path.join(base, 'verification', 'T30', 'stk-cross-validation-20261226')
    mc = os.path.join(data, 'manual-comparison')
    out_dir = os.path.dirname(os.path.abspath(__file__))

    keys = sorted(f[:-len('.our.json')] for f in os.listdir(mc) if f.endswith('.our.json'))
    report_rows = load_report_csv(os.path.join(data, '对比数据.csv'))

    pairs_rows, all_w, all_u, all_env = [], [], [], []
    per_pair_M = {}
    for key in keys:
        our_json, our = load_our(os.path.join(mc, key + '.our.json'))
        head, stk_raw = load_stk(os.path.join(mc, key + '.stk.txt'))
        inputs = load_inputs(os.path.join(mc, key + '.inputs.json'))
        pre = (inputs.get('software', {}).get('params') or {}).get('preGuardSec', 0) or 0
        shift = float(pre)
        if our_json.get('windowCount') != len(our):
            raise AssertionError('windowCount mismatch ' + key)
        row, rows_w, rows_u, env, M = analyze_pair(key, our, stk_raw, shift, our_json, inputs, head)
        pairs_rows.append(row)
        per_pair_M[key] = M
        all_w += rows_w
        all_u += rows_u
        all_env += env

    cmp_rows = compare_with_report(pairs_rows, report_rows)
    label_rows, label_status = check_detail_labels(os.path.join(data, '对比明细.md'), per_pair_M, all_w)
    chain_rows, chain_w = recompute_chain(data, report_rows)

    def write_csv(name, rows):
        if not rows:
            return
        with open(os.path.join(out_dir, name), 'w', newline='', encoding='utf-8-sig') as f:
            w = csv.DictWriter(f, fieldnames=list(rows[0].keys()))
            w.writeheader()
            for r in rows:
                w.writerow(r)
    write_csv('ALG02_pairs.csv', cmp_rows)
    write_csv('ALG02_windows.csv', all_w)
    write_csv('ALG02_unmatched.csv', all_u)
    write_csv('ALG02_domain_envelope.csv', all_env)
    write_csv('ALG02_chain.csv', chain_rows)
    write_csv('ALG02_chain_windows.csv', chain_w)
    write_csv('ALG02_detail_label_check.csv', label_rows)

    # ---------------- 汇总统计 ----------------
    g90 = [r for r in pairs_rows if r['key'] != 'DCONE_T500']
    S = OrderedDict()
    S['keys_total'] = len(pairs_rows)
    S['keys_90pairs'] = len(g90)
    S['T500'] = [r for r in pairs_rows if r['key'] == 'DCONE_T500']
    S['sum_our_windows_90'] = sum(r['ourCount'] for r in g90)
    S['sum_stk_windows_90_shifted'] = sum(r['stkCountShifted'] for r in g90)
    S['sum_stk_windows_90_raw'] = sum(r['stkCountRaw'] for r in g90)
    S['sum_matched_90'] = sum(r['matched1to1'] for r in g90)
    S['sum_matched_90_plus_chain'] = sum(r['matched1to1'] for r in g90) + sum(r['matched1to1'] for r in chain_rows)
    S['count_equal_pairs_90'] = sum(1 for r in g90 if r['countEqual'] == 'Y')
    S['count_mismatch_pairs_90'] = [dict(key=r['key'], our=r['ourCount'], stk=r['stkCountShifted']) for r in g90 if r['countEqual'] == 'N']
    S['stk_only_total_90'] = sum(r['stkOnlyCount'] for r in g90)
    S['our_only_total_90'] = sum(r['ourOnlyCount'] for r in g90)
    S['domain_our_total_90'] = sum(r['domainOurCount'] for r in g90)
    S['our_only_T500'] = [dict(key=r['key'], our=r['ourCount'], stk=r['stkCountShifted']) for r in S['T500'] if r['ourOnlyCount']]
    S['report_csv_consistent_keys'] = sum(1 for r in cmp_rows if r.get('reportCsvConsistent') == 'Y')
    S['report_csv_inconsistent_keys'] = [dict(key=r['key'], diffs=r.get('reportCsvDiffs')) for r in cmp_rows if r.get('reportCsvConsistent') == 'N']
    S['report_csv_missing_keys'] = [r['key'] for r in cmp_rows if r.get('inReportCsv') == 'N']
    label_bad_by_pair = defaultdict(int)
    for r in label_rows:
        if r['consistent'] == 'N':
            label_bad_by_pair[r['key']] += 1
    S['detail_label_check'] = dict(status=label_status, rows=len(label_rows),
                                   inconsistent=sum(1 for r in label_rows if r['consistent'] == 'N'),
                                   inconsistent_by_pair=dict(sorted(label_bad_by_pair.items())))

    # 边界差分布（多口径）
    def dist(ws):
        if not ws:
            return {}
        mb = [w['maxAbsBoundarySec'] for w in ws]
        ds = [abs(w['deltaStartSec']) for w in ws]
        de = [abs(w['deltaEndSec']) for w in ws]
        return dict(per_window_maxAbs=stats(mb), per_window_absStart=stats(ds), per_window_absEnd=stats(de),
                    within_tol={('<=%.0fs' % t): sum(1 for x in mb if x <= t) for t in TOLS},
                    frac_within_tol={('<=%.0fs' % t): round(sum(1 for x in mb if x <= t) / len(mb), 4) for t in TOLS},
                    quant_signature=dict(
                        start_in_minus1_to_0=sum(1 for w in ws if w['quantStartInMinus1To0']),
                        end_in_0_to_1=sum(1 for w in ws if w['quantEndIn0To1']),
                        both=sum(1 for w in ws if w['quantStartInMinus1To0'] and w['quantEndIn0To1']),
                        n=len(ws)),
                    signed_mean=dict(start=round(statistics.fmean(w['deltaStartSec'] for w in ws), 4),
                                     end=round(statistics.fmean(w['deltaEndSec'] for w in ws), 4)),
                    top10=sorted([dict(key=w['key'], our=w['ourIdx'], dS=w['deltaStartSec'], dE=w['deltaEndSec'],
                                       m=w['maxAbsBoundarySec']) for w in ws], key=lambda x: -x['m'])[:10],
                    bracket=dict(
                        start_inside=sum(1 for w in ws if w.get('stkStartInsideStartBracket')),
                        end_inside=sum(1 for w in ws if w.get('stkEndInsideEndBracket')),
                        both_inside=sum(1 for w in ws if w.get('stkStartInsideStartBracket') and w.get('stkEndInsideEndBracket')),
                        n=len(ws)),
                    excess_outside_bracket=dict(
                        start=stats([w['excessStartSec'] for w in ws if 'excessStartSec' in w]),
                        end=stats([w['excessEndSec'] for w in ws if 'excessEndSec' in w]),
                        max_of_start_end=stats([max(w['excessStartSec'], w['excessEndSec']) for w in ws if 'excessStartSec' in w]),
                        windows_excess_gt_0=sum(1 for w in ws if 'excessStartSec' in w and max(w['excessStartSec'], w['excessEndSec']) > 0),
                        windows_excess_le_1=sum(1 for w in ws if 'excessStartSec' in w and max(w['excessStartSec'], w['excessEndSec']) <= 1.0),
                        windows_excess_gt_2=sum(1 for w in ws if 'excessStartSec' in w and max(w['excessStartSec'], w['excessEndSec']) > 2.0)),
                    residual_vs_bracket_mid=dict(
                        start=stats([abs(w['residStartVsBracketMid']) for w in ws if 'residStartVsBracketMid' in w]),
                        end=stats([abs(w['residEndVsBracketMid']) for w in ws if 'residEndVsBracketMid' in w]),
                        both_inside_absmax=stats([max(abs(w['residStartVsBracketMid']), abs(w['residEndVsBracketMid']))
                                                  for w in ws if 'residStartVsBracketMid' in w
                                                  and w['stkStartInsideStartBracket'] and w['stkEndInsideEndBracket']])))
    w90 = [w for w in all_w if w['key'] != 'DCONE_T500']
    wA2 = [w for w in w90 if w['group'] == 'A2']
    wC = [w for w in w90 if w['group'] == 'C']
    wA1 = [w for w in w90 if w['group'] == 'A1']
    wB = [w for w in w90 if w['group'] in ('BBLUE', 'BGPOINT')]
    S['boundary_all_90'] = dist(w90)
    S['boundary_all_90_plus_chain'] = dist(w90 + chain_w)
    S['boundary_by_group'] = dict(A1=dist(wA1), A2=dist(wA2), C=dist(wC), B=dist(wB))
    # 按对的最大边界差（报告口径：61 行中位/均值）
    def per_pair_max(rows):
        v = [r['maxBoundarySec'] for r in rows if r['maxBoundarySec'] != '']
        return stats(v)
    S['per_pair_max_90'] = per_pair_max(g90)
    S['per_pair_max_90_plus_chain'] = per_pair_max(g90 + chain_rows)
    nonempty = [r for r in g90 if r['ourCount'] + r['stkCountShifted'] > 0]
    S['nonempty_pairs_90'] = len(nonempty)
    S['nonempty_pairs_90_plus_chain'] = len(nonempty) + 2
    ious = [r['iou'] for r in nonempty]
    S['iou_nonempty_90'] = dict(n=len(ious), mean=round(statistics.fmean(ious), 4), min=round(min(ious), 4),
                                argmin=min(nonempty, key=lambda r: r['iou'])['key'],
                                argmin2=sorted(nonempty, key=lambda r: r['iou'])[1]['key'],
                                iou2=round(sorted(nonempty, key=lambda r: r['iou'])[1]['iou'], 4))
    chain_ious = [r['iou'] for r in chain_rows]
    S['iou_nonempty_90_plus_chain'] = dict(n=len(ious) + len(chain_ious),
                                           mean=round(statistics.fmean(ious + chain_ious), 4))
    ious_ex = [r['iou'] for r in nonempty if r['key'] not in ('A1-4436', 'A1-10539')]
    S['iou_nonempty_90_excl_A1_Daz2'] = dict(n=len(ious_ex), mean=round(statistics.fmean(ious_ex), 4), min=round(min(ious_ex), 4),
                                            argmin=min([r for r in nonempty if r['key'] not in ('A1-4436', 'A1-10539')], key=lambda r: r['iou'])['key'])
    S['iou_distribution_90'] = dict(le_0_5=[r['key'] for r in nonempty if r['iou'] <= 0.5],
                                    le_0_9=[r['key'] for r in nonempty if r['iou'] <= 0.9],
                                    le_0_99=[r['key'] for r in nonempty if r['iou'] <= 0.99],
                                    ge_0_995=sum(1 for r in nonempty if r['iou'] >= 0.995))
    # 分组统计
    def gstat(rows):
        return dict(pairs=len(rows), our=sum(r['ourCount'] for r in rows), stk=sum(r['stkCountShifted'] for r in rows),
                    stkRaw=sum(r['stkCountRaw'] for r in rows), matched=sum(r['matched1to1'] for r in rows),
                    countEqual=sum(1 for r in rows if r['countEqual'] == 'Y'),
                    ourDur=round(sum(r['ourDurSec'] for r in rows), 3), stkDur=round(sum(r['stkDurSec'] for r in rows), 3),
                    durDiff=round(sum(r['durDiffStkMinusOur'] for r in rows), 3),
                    maxBoundary_pairs=per_pair_max(rows))
    S['groups_90'] = {g: gstat([r for r in g90 if r['group'] == g]) for g in ('A1', 'A2', 'C', 'BMISSILE', 'BBLUE', 'BGPOINT', 'DCONE')}
    S['chain'] = chain_rows
    # 长尾：>10 s 的窗/对
    S['tail'] = dict(
        windows_gt5s=[dict(key=w['key'], our=w['ourIdx'], stk=w['stkIdx'], dS=w['deltaStartSec'], dE=w['deltaEndSec'], m=w['maxAbsBoundarySec']) for w in w90 if w['maxAbsBoundarySec'] > 5],
        windows_gt10s=[dict(key=w['key'], our=w['ourIdx'], stk=w['stkIdx'], dS=w['deltaStartSec'], dE=w['deltaEndSec'], m=w['maxAbsBoundarySec']) for w in w90 if w['maxAbsBoundarySec'] > 10],
        pairs_gt5s=[dict(key=r['key'], m=r['maxBoundarySec']) for r in g90 if r['maxBoundarySec'] != '' and r['maxBoundarySec'] > 5],
        pairs_gt10s=[dict(key=r['key'], m=r['maxBoundarySec']) for r in g90 if r['maxBoundarySec'] != '' and r['maxBoundarySec'] > 10],
        pairs_ge10s=[dict(key=r['key'], m=r['maxBoundarySec']) for r in g90 if r['maxBoundarySec'] != '' and r['maxBoundarySec'] >= 10],
    )
    # 报告 §4.2 分箱复算（按对最大边界差）
    pm = [r for r in g90 + chain_rows if r['maxBoundarySec'] != '']
    bins = OrderedDict([('<=1.07', 0), ('(1.07,5]', 0), ('(5,10]', 0), ('>10', 0)])
    for r in pm:
        m = float(r['maxBoundarySec'])
        if m <= 1.07:
            bins['<=1.07'] += 1
        elif m <= 5:
            bins['(1.07,5]'] += 1
        elif m <= 10:
            bins['(5,10]'] += 1
        else:
            bins['>10'] += 1
    S['report_4_2_bins_recomputed'] = dict(rows_with_max=len(pm), bins=bins)
    pm_core = [r for r in pm if float(r['maxBoundarySec']) <= 5]
    S['per_pair_max_excl_tail13'] = stats([float(r['maxBoundarySec']) for r in pm_core])
    S['tail13_keys'] = [r['key'] for r in pm if float(r['maxBoundarySec']) > 5]
    # A2 去除 D-sun 尾差对后的分布（敏感性）
    dsun_keys = ['A2-sat5-10539', 'A2-sat6-2397', 'A2-sat5-8639', 'A2-sat6-151', 'A2-sat6-8639', 'A2-sat5-2397']
    S['boundary_A2_excluding_Dsun6'] = dist([w for w in wA2 if w['key'] not in dsun_keys])
    S['boundary_A2_Dsun6_only'] = dist([w for w in wA2 if w['key'] in dsun_keys])
    S['per_pair_max_A2_excluding_Dsun6'] = per_pair_max([r for r in g90 if r['group'] == 'A2' and r['key'] not in dsun_keys])

    # 幸存者偏差：未匹配窗与 STK-only 的时长占比
    S['survivorship'] = dict(
        matched_windows=len(w90), matched_our_dur=round(sum(w['ourDurSec'] for w in w90), 3),
        unmatched_our_windows=S['domain_our_total_90'] + S['our_only_total_90'],
        stk_only_windows=S['stk_only_total_90'], stk_only_dur=round(sum(u['durSec'] for u in all_u if u['kind'] == 'STK-only'), 3),
        stk_total_dur_90=round(sum(r['stkDurSec'] for r in g90), 3))
    S['report_claims_recomputed'] = dict(
        rows_92=len(g90) + len(chain_rows),
        our_1068=S['sum_our_windows_90'], stk_1084=S['sum_stk_windows_90_shifted'],
        eq_82_of_90='%d/%d' % (S['count_equal_pairs_90'], len(g90)),
        matched_1057=S['sum_matched_90_plus_chain'],
        median_per_pair_max_1_082=S['per_pair_max_90_plus_chain']['median'],
        mean_per_pair_max_4_016=S['per_pair_max_90_plus_chain']['mean'],
        iou_mean_0_977=S['iou_nonempty_90_plus_chain']['mean'],
        iou_min=S['iou_nonempty_90']['argmin'] + ' ' + str(S['iou_nonempty_90']['min']),
        C_all_1to1=all(r['matched1to1'] == r['ourCount'] == r['stkCountShifted'] for r in g90 if r['group'] == 'C'),
        C_max_boundary=max(r['maxBoundarySec'] for r in g90 if r['group'] == 'C'),
        C_min_of_pair_max=min(r['maxBoundarySec'] for r in g90 if r['group'] == 'C'),
        C_windows=sum(r['ourCount'] for r in g90 if r['group'] == 'C'),
    )

    with open(os.path.join(out_dir, 'ALG02_summary.json'), 'w', encoding='utf-8') as f:
        json.dump(S, f, ensure_ascii=False, indent=1)
    # 控制台摘要
    print('keys=%d (90对+T500)  chain_rows=%d' % (len(pairs_rows), len(chain_rows)))
    print('90对: 软件窗=%d STK窗(移位后)=%d STK原始=%d 1:1=%d  窗数一致=%d/90' % (
        S['sum_our_windows_90'], S['sum_stk_windows_90_shifted'], S['sum_stk_windows_90_raw'],
        S['sum_matched_90'], S['count_equal_pairs_90']))
    print('STK-only=%d 软件-only(90对)=%d 拆分合并域软件窗=%d  T500软件-only=%s' % (
        S['stk_only_total_90'], S['our_only_total_90'], S['domain_our_total_90'], S['our_only_T500']))
    rc = S['report_claims_recomputed']
    print('报告口径复算: 行=%s 软件=%s STK=%s 窗数一致=%s 1:1=%s' % (
        rc['rows_92'], rc['our_1068'], rc['stk_1084'], rc['eq_82_of_90'], rc['matched_1057']))
    print('按对最大边界差(90对+chain): n=%d 中位=%s 均值=%s P95=%s 最大=%s' % (
        S['per_pair_max_90_plus_chain']['n'], S['per_pair_max_90_plus_chain']['median'],
        S['per_pair_max_90_plus_chain']['mean'], S['per_pair_max_90_plus_chain']['p95'],
        S['per_pair_max_90_plus_chain']['max']))
    print('按窗 max(|Δs|,|Δe|) (90对): n=%d 中位=%s 均值=%s P95=%s 最大=%s' % (
        S['boundary_all_90']['per_window_maxAbs']['n'], S['boundary_all_90']['per_window_maxAbs']['median'],
        S['boundary_all_90']['per_window_maxAbs']['mean'], S['boundary_all_90']['per_window_maxAbs']['p95'],
        S['boundary_all_90']['per_window_maxAbs']['max']))
    print('IoU 非空(60对+2链)=%s  非空(60对)=%s' % (S['iou_nonempty_90_plus_chain'], S['iou_nonempty_90']))
    print('明细判定列对照: %s' % json.dumps(S['detail_label_check'], ensure_ascii=False))
    print('报告CSV逐键对照: 一致=%d 不一致=%s 缺键=%s' % (
        S['report_csv_consistent_keys'], S['report_csv_inconsistent_keys'], S['report_csv_missing_keys']))
    print('§4.2 分箱复算: %s' % json.dumps(S['report_4_2_bins_recomputed'], ensure_ascii=False))
    print('chain: %s' % json.dumps(chain_rows, ensure_ascii=False))


if __name__ == '__main__':
    sys.stdout.reconfigure(encoding='utf-8', errors='replace')
    main()
