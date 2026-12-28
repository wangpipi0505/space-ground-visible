# -*- coding: utf-8 -*-
"""DOC06 交付校验（持久化层）：解析每个 .vsdx 的 visio/pages/page1.xml，
遍历 1-D 连接线形状（存在 BeginX 单元格的 Shape），核对粘连与清单：
  ①每条连接线两端均已粘连：节点端为端点公式 PAR(PNT(Sheet.N!...))（粘连到节点形状
    的连接点，端点跟随节点移动）；链内关节为页面 <Connect> 记录
    （FromSheet=本段 FromCell='EndX' → ToSheet=下一段，1-D→1-D 端点粘连的持久化形式）；
  ②GlueType ≠ 0（绘制时置 3）；
  ③与绘图粘连清单 doc06-glue-manifest-F?.json 交叉核对：
    链头 BeginX 公式引用 Sheet.<srcId>!、链尾 EndX 公式引用 Sheet.<dstId>!、
    关节 seg[j] EndX 有指向 Sheet.<segIds[j+1]> 的 Connect 记录；
  ④页面所有 1-D 连接线均被清单覆盖（无裸线）。
说明：vsdx XML 的 Cell F 属性即 Visio COM Cells(...).FormulaU 所读公式；Visio COM
重开验证另见 probe-open-chart.ps1 运行记录（review/doc06-glue-com-reopen.log）。
运行：python -I -X utf8 check-gra02-glue.py
产出：review/doc06-glue-check.json；全部通过退出码 0，任一失败 1。
"""
import json
import re
import sys
import zipfile
from pathlib import Path

BASE = Path(__file__).resolve().parent.parent
CHARTS = [
    ('F1', 'F1-可见性判定主流程'),
    ('F2', 'F2-下传规划与窗口归一化'),
    ('F3', 'F3-窗口搜索与best选取'),
    ('F4', 'F4-弹道目标窗口与发射偏移搜索'),
    ('F5', 'F5-光照三态判定与豁免衔接'),
]
GLUE_PAT = 'PAR(PNT(Sheet.'


def parse_attrs(s: str):
    return dict(re.findall(r"(\w+)=['\"]([^'\"]*)['\"]", s))


def check_chart(short: str, name: str):
    vsdx = BASE / (name + '.vsdx')
    mani_path = BASE / 'review' / ('doc06-glue-manifest-' + short + '.json')
    fails = []
    with zipfile.ZipFile(vsdx) as z:
        xml = z.read('visio/pages/page1.xml').decode('utf-8')

    # 1-D 连接线形状
    conns = {}
    for sm in re.finditer(r"<Shape\s+([^>]*?)(?:/>|>(.*?)</Shape>)", xml, re.S):
        attrs = parse_attrs(sm.group(1))
        sid = attrs.get('ID')
        body = sm.group(2) or ''
        cells = {}
        for m in re.finditer(r'<Cell\s+([^>]*?)/>', body):
            a = parse_attrs(m.group(1))
            n = a.get('N')
            if n:
                cells[n] = (a.get('F'), a.get('V'))
        if 'BeginX' not in cells:
            continue
        f_beg = cells['BeginX'][0] or ''
        f_end = cells['EndX'][0] or ''
        gt_f, gt_v = cells.get('GlueType', (None, None))
        glue = gt_f if gt_f not in (None, 'No Formula') else gt_v
        conns[sid] = {'beginFormula': f_beg, 'endFormula': f_end, 'glueType': glue}

    # 页面 Connect 记录（粘连关系）
    connects = []
    cm = re.search(r'<Connects>(.*?)</Connects>', xml, re.S)
    if cm:
        for m in re.finditer(r'<Connect\s+([^>]*?)/>', cm.group(1)):
            a = parse_attrs(m.group(1))
            connects.append((a.get('FromSheet'), a.get('FromCell'), a.get('ToSheet'), a.get('ToCell')))
    end_connects = {}  # FromSheet -> [ToSheet,...] 其中 FromCell='EndX'
    for fs, fc, ts, tc in connects:
        if fc == 'EndX':
            end_connects.setdefault(fs, []).append(ts)

    mani = json.loads(mani_path.read_text(encoding='utf-8-sig'))
    covered = set()
    n_node_beg = 0
    n_node_end = 0
    n_joints = 0
    for m in mani:
        segs = [str(x) for x in m['segIds']]
        covered.update(segs)
        for sid in segs:
            if sid not in conns:
                fails.append(f"{m['tag']} 清单段 {sid} 不在页面")
        head = conns.get(segs[0])
        tail = conns.get(segs[-1])
        if head is None or tail is None:
            continue
        # 链头 BeginX：公式引用源形状（粘到节点）
        if head['beginFormula'].startswith(GLUE_PAT) and f'Sheet.{m["srcId"]}!' in head['beginFormula']:
            n_node_beg += 1
        else:
            fails.append(f"{m['tag']} 链头({segs[0]}) BeginX 未粘到源 Sheet.{m['srcId']}! 实际 {head['beginFormula']!r}")
        # 链尾 EndX：公式引用目标形状（粘到节点）
        if tail['endFormula'].startswith(GLUE_PAT) and f'Sheet.{m["dstId"]}!' in tail['endFormula']:
            n_node_end += 1
        else:
            fails.append(f"{m['tag']} 链尾({segs[-1]}) EndX 未粘到目标 Sheet.{m['dstId']}! 实际 {tail['endFormula']!r}")
        # 链内关节：seg[j] EndX 的 Connect 记录指向 seg[j+1]
        for j in range(len(segs) - 1):
            tgt = end_connects.get(segs[j], [])
            if segs[j + 1] not in tgt:
                fails.append(f"{m['tag']} 关节 {segs[j]}→{segs[j + 1]} 无 Connect 粘连记录 实际 {tgt}")
            else:
                n_joints += 1

    # 无裸线：页面 1-D 连接线均被清单覆盖
    for sid in conns:
        if sid not in covered:
            fails.append(f'页面存在清单外连接线 #{sid}')

    # GlueType 检查
    n_gt = 0
    for sid, c in conns.items():
        if c['glueType'] in (None, '0'):
            fails.append(f'线#{sid} GlueType={c["glueType"]}')
        else:
            n_gt += 1

    ok = not fails
    total_ends = 2 * len(conns)
    glued_ends = n_node_beg + n_node_end + n_joints
    print(f'[{short}] 连接线 {len(conns)} 条（{total_ends} 个端点）/ 粘连端点 {glued_ends}'
          f'（节点端 {n_node_beg + n_node_end} + 链内关节 {n_joints}）/ GlueType≠0 {n_gt} / 清单链 {len(mani)} → {"PASS" if ok else "FAIL"}')
    for f_ in fails:
        print('   FAIL ' + f_)
    return {'chart': short, 'connectors': len(conns), 'endpoints': total_ends,
            'nodeGluedEnds': n_node_beg + n_node_end, 'jointGluedEnds': n_joints,
            'glueTypeNonZero': n_gt, 'manifestChains': len(mani), 'fails': fails, 'pass': ok}


def main():
    report = [check_chart(s, n) for s, n in CHARTS]
    all_ok = all(r['pass'] for r in report)
    out = BASE / 'review' / 'doc06-glue-check.json'
    out.write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding='utf-8')
    print('==== DOC06 粘连校验总结: ' + ('全部通过' if all_ok else '存在失败项') + ' → ' + str(out))
    return 0 if all_ok else 1


if __name__ == '__main__':
    sys.exit(main())
