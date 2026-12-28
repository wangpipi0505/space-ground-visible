# -*- coding: utf-8 -*-
"""DOC07 终检：解包 docs/可见窗口算法说明-20261228.docx 做确定性校验。

在 DOC03-verify.py 校验清单（V1-V12）基础上，新增本轮版面修复的确定性校验（W 系列）：
  W1 分散对齐：Alignment=wdAlignParagraphDistribute(4)（XML: w:jc w:val="distribute"）段落数=0
  W2 横线残留：空段落带下边框（w:pBdr 空段）/ VML 水平线（v:rect o:hr="t"）段数=0
  W3 手工换行：表外段落 <w:br/> 数=0（合并段已按行拆为独立段）
  W4 列表缩进一致性抽验：
     - 表外 numPr 段全部带 Compact 样式（按 w:name="Compact" 解析 id）；
     - 被引用 abstractNum 同层级缩进一致（lvl0=720/hanging360，lvl1=1440/hanging360）；
     - 拆分出的 ①②③④/N. 列表几何段 ind 均为 left=720/hanging=360 且 jc=left；
     - 拆分出的列表几何段抽验（前 4 项打印文本核对）。
  W5 正文左对齐：表外正文段（无 pStyle、无 numPr、非图/公式）全部显式 jc=left；
     引导段"空间口径（空间目标观测与地面站链路）："独立成段且 jc=left。
  W6 拆分完整性：拆分行去标签文本与 md 源行（1.2 节 4 行、4.2 节引导+4 项）逐字一致。
继承校验：
  V2 oleObject*.bin=5 且 o:OLEObject ProgID 全部=Visio.Drawing.15
  V3 m:oMath>0；V4 题注=11 且 图数=11；V9 表格 23；V10 样式/页面/兼容
  V11 全文与 COM 前备份（tmp-doc07/doc07-step1-样式对齐修复.docx）去空白逐行一致
  V6 页数（来自 doc07-com-result.json）
运行方式：python -I -X utf8 docs/audit-20261228/DOC07-verify.py
"""

import hashlib
import json
import re
import zipfile
from pathlib import Path

BASE = Path(__file__).resolve().parents[2]
TARGET = BASE / 'docs' / '可见窗口算法说明-20261228.docx'
PRE_COM = BASE / 'tmp-doc07' / 'doc07-step1-样式对齐修复.docx'
FIGDIR = BASE / 'docs' / '算法说明图示-20261228'
MD = BASE / 'docs' / '可见窗口算法说明-20261228.md'
RESULT = BASE / 'tmp-doc07' / 'doc07-final-verify.json'

_WS_RE = re.compile(r'[\s\u2000-\u200f\u205f\u3000\ufeff]+')
LIST_LINE_RE = re.compile(r'^(?:\d+\.\s+|[①②③④⑤⑥⑦⑧⑨⑩⑪⑫]\s)')


def strip_text(xml: str) -> str:
    xml = re.sub(r'>[ \t\r]*\n[ \t\n\r]*<', '><', xml)
    xml = re.sub(r'<o:OLEObject\b.*?</o:OLEObject>', '', xml, flags=re.S)
    xml = re.sub(r'<w:p(?:\s[^>]*)?>', '\n', xml)
    xml = re.sub(r'</w:p>', '\n', xml)
    txt = re.sub(r'<[^>]+>', '', xml)
    txt = (txt.replace('&amp;', '&').replace('&lt;', '<').replace('&gt;', '>')
           .replace('&quot;', '"').replace('&apos;', "'"))
    txt = re.sub(r'[ \t\r\xa0]+', ' ', txt)
    lines = [line.strip() for line in txt.split('\n')]
    return '\n'.join(line for line in lines if line)


def main():
    checks = {}
    z = zipfile.ZipFile(TARGET)
    checks['V1_testzip'] = z.testzip() is None
    names = set(z.namelist())
    doc = z.read('word/document.xml').decode('utf-8')
    styles = z.read('word/styles.xml').decode('utf-8')
    settings = z.read('word/settings.xml').decode('utf-8')
    numbering = z.read('word/numbering.xml').decode('utf-8') if 'word/numbering.xml' in names else ''

    # Compact styleId（按名解析，兼容 WPS 重编号）
    compact_id = ''
    for m in re.finditer(r'<w:style\b[^>]*w:styleId="([^"]+)"[^>]*>(.*?)</w:style>', styles, re.S):
        if re.search(r'<w:name w:val="Compact"\s*/>', m.group(2)):
            compact_id = m.group(1)
            break
    checks['W4_compact_id'] = compact_id

    tbl_spans = [(m.start(), m.end()) for m in re.finditer(r'<w:tbl>.*?</w:tbl>', doc, re.S)]
    in_tbl = lambda pos: any(s <= pos < e for s, e in tbl_spans)
    paras = [(m.start(), m.end(), m.group(0)) for m in re.finditer(r'<w:p(?:\s[^>]*)?>.*?</w:p>', doc, re.S)]

    def ptext(p):
        return ''.join(re.findall(r'<w:t(?:\s[^>]*)?>([^<]*)</w:t>', p))

    # V2 OLE：bin=5 且 ProgID 全=Visio.Drawing.15
    emb = sorted(n for n in names if n.startswith('word/embeddings/') and n.endswith('.bin'))
    progids = re.findall(r'<o:OLEObject[^>]*ProgID="([^"]+)"', doc)
    checks['V2_ole_bin_count'] = len(emb)
    checks['V2_ole_progids'] = progids
    checks['V2_pass'] = len(emb) == 5 and len(progids) == 5 and all(p == 'Visio.Drawing.15' for p in progids)

    # V3 OMML
    omath = len(re.findall(r'<m:oMath[ >]', doc))
    checks['V3_omath'] = omath
    checks['V3_omathPara'] = len(re.findall(r'<m:oMathPara[ >]', doc))
    checks['V3_pass'] = omath > 0

    # V4 题注 vs 图数
    n_cap = len(re.findall(r'<w:pStyle w:val="164"\s*/>', doc))
    n_draw = len(re.findall(r'<w:drawing[ >]', doc))
    n_obj = len(re.findall(r'<w:object[ >]', doc))
    checks['V4_captions'] = n_cap
    checks['V4_figures'] = n_draw + n_obj
    checks['V4_pass'] = n_cap == n_draw + n_obj == 11

    # V5 标题层级与 md 章节一致（shift -1：md "# "→Title(31)，"## "→heading1(3)，"### "→heading2(4)）
    md_lines = MD.read_text(encoding='utf-8').split('\n')
    md_title = [l[2:].strip() for l in md_lines if l.startswith('# ')]
    md_h2 = [l[3:].strip() for l in md_lines if l.startswith('## ')]
    md_h3 = [l[4:].strip() for l in md_lines if l.startswith('### ')]
    doc_titles = re.findall(r'<w:pStyle w:val="31"\s*/>', doc)
    title_paras, h1_paras, h2_paras = [], [], []
    for _, _, p in paras:
        t = ptext(p).strip()
        if re.search(r'<w:pStyle w:val="31"\s*/>', p):
            title_paras.append(t)
        if re.search(r'<w:pStyle w:val="3"\s*/>', p):
            h1_paras.append(t)
        if re.search(r'<w:pStyle w:val="4"\s*/>', p):
            h2_paras.append(t)
    checks['V5_pass'] = (len(doc_titles) == 1 and title_paras == md_title
                         and h1_paras == md_h2 and h2_paras == md_h3)

    # V6 页数
    pages = json.loads((BASE / 'tmp-doc07' / 'doc07-com-result.json').read_text(encoding='utf-8-sig')).get('pages')
    checks['V6_pages'] = pages
    checks['V6_pass'] = bool(pages and 5 <= pages <= 120)

    # V8 媒体哈希 + OLE 位置
    rels = z.read('word/_rels/document.xml.rels').decode('utf-8')
    relmap = {}
    for tag in re.findall(r'<Relationship\b[^>]*/>', rels):
        relmap[re.search(r'Id="([^"]+)"', tag).group(1)] = re.search(r'Target="([^"]+)"', tag).group(1)
    src_png = {}
    for f in FIGDIR.glob('*.png'):
        src_png[hashlib.sha256(f.read_bytes()).hexdigest()] = f.name
    blips = re.findall(r'<a:blip r:embed="(rId\d+)"', doc)
    png_matched = []
    for rid in blips:
        part = 'word/' + relmap[rid]
        png_matched.append(src_png.get(hashlib.sha256(z.read(part)).hexdigest(), 'NO-MATCH:' + part))
    expect_png = ['S1-三维可见判断示意图.png', 'P1-LVLH坐标系与方位俯仰几何.png', 'P4-地球遮挡判别几何.png',
                  'P3-太阳回避与本影豁免几何.png', 'P5-窗口归一化与保护时段示意.png', 'P2-环形锥与仰角带换算.png']
    checks['V8_png_pass'] = sorted(png_matched) == sorted(expect_png)
    after_cap = []
    for m in re.finditer(r'<w:object[ >].*?</w:object>', doc, re.S):
        tail = doc[m.end():]
        cp = re.search(r'<w:p(?:\s[^>]*)?>(?:(?!</w:p>).)*?<w:pStyle w:val="164"\s*/>(?:(?!</w:p>).)*?</w:p>', tail, re.S)
        after_cap.append(''.join(re.findall(r'<w:t(?:\s[^>]*)?>([^<]*)</w:t>', cp.group(0))).strip() if cp else None)
    expect_caps = ['图 4-1 可见性判定主流程', '图 5-1 下传规划与窗口归一化', '图 6-1 窗口搜索与 best 选取',
                   '图 7-1 弹道目标窗口与发射偏移搜索', '图 8-1 光照三态判定与豁免衔接']
    checks['V8_ole_captions'] = after_cap
    checks['V8_ole_pass'] = after_cap == expect_caps

    # V9 表格
    checks['V9_pass'] = len(re.findall(r'<w:tbl>', doc)) == len(re.findall(r'<w:tblStyle w:val="33"\s*/>', doc)) == 23

    # V10 样式/页面/兼容
    style_ids = set(re.findall(r'<w:style\b[^>]*w:styleId="([^"]+)"', styles))
    need = {'31', '3', '4', '33', '164', '165', '167', '168'}
    checks['V10_pass'] = (need <= style_ids and 'compatibilityMode' in settings and 'w:val="14"' in settings
                          and 'useFELayout' in settings and 'w:w="11906"' in doc and 'w:h="16838"' in doc)

    # V11 全文与 COM 前一致（去空白归一化逐行）
    zw = zipfile.ZipFile(PRE_COM)
    pre_text = strip_text(zw.read('word/document.xml').decode('utf-8'))
    zw.close()
    post_norm = [_WS_RE.sub('', l) for l in strip_text(doc).split('\n')]
    pre_norm = [_WS_RE.sub('', l) for l in pre_text.split('\n')]
    checks['V11_lines'] = (len(pre_norm), len(post_norm))
    checks['V11_text_equal'] = pre_norm == post_norm
    if pre_norm != post_norm:
        import difflib
        checks['V11_diff_head'] = list(difflib.unified_diff(pre_norm, post_norm, lineterm=''))[:40]

    # ===== W 系列（DOC07 版面）=====
    # W1 分散对齐=0
    n_distribute = len(re.findall(r'<w:jc w:val="distribute"', doc))
    checks['W1_distribute'] = n_distribute
    checks['W1_pass'] = n_distribute == 0

    # W2 横线残留=0（o:hr 水平线段 / 空段带 pBdr）
    n_hr = doc.count('o:hr="t"')
    n_border_empty = 0
    for _, _, p in paras:
        t = ptext(p).strip()
        if '<w:pBdr>' in p and t == '' and '<w:drawing' not in p and '<w:object' not in p and '<m:oMath' not in p:
            n_border_empty += 1
    checks['W2_hr'] = n_hr
    checks['W2_borderEmpty'] = n_border_empty
    checks['W2_pass'] = n_hr == 0 and n_border_empty == 0

    # W3 表外手工换行=0
    n_br_out = 0
    for s, _, p in paras:
        if not in_tbl(s):
            n_br_out += len(re.findall(r'<w:br(?:\s[^>]*)?/>', p))
    checks['W3_br'] = n_br_out
    checks['W3_pass'] = n_br_out == 0

    # W4 列表缩进一致性
    numpr_out = [(s, p) for s, _, p in paras if not in_tbl(s) and '<w:numPr>' in p]
    unstyled = [ptext(p)[:24] for _, p in numpr_out if '<w:pStyle' not in p]
    checks['W4_numpr_out'] = len(numpr_out)
    checks['W4_numpr_unstyled'] = unstyled
    # 被引用 abstractNum 同层级缩进一致
    num2abs = dict(re.findall(r'<w:num w:numId="(\d+)"[^>]*>\s*<w:abstractNumId w:val="(\d+)"\s*/>', numbering))
    used_abs = {num2abs[nid] for nid in re.findall(r'<w:numId w:val="(\d+)"\s*/>', doc) if nid in num2abs}
    lvl_inds = {}
    for m in re.finditer(r'<w:abstractNum w:abstractNumId="(\d+)"[^>]*>(.*?)</w:abstractNum>', numbering, re.S):
        if m.group(1) not in used_abs:
            continue
        for lv in re.finditer(r'<w:lvl w:ilvl="(\d+)"[^>]*>.*?</w:lvl>', m.group(2), re.S):
            ind = re.search(r'<w:ind [^>]*/>', lv.group(0))
            lvl_inds.setdefault(int(lv.group(1)), set()).add(ind.group(0) if ind else None)
    checks['W4_abs_used'] = sorted(used_abs)
    checks['W4_lvl_inds'] = {k: sorted(v, key=str) for k, v in sorted(lvl_inds.items())}
    w4_indent_uniform = all(len(v) == 1 and None not in v for k, v in lvl_inds.items() if k <= 1)
    # 拆分出的列表几何段：①②③④/N. 开头段 → Compact + ind(720,360) + jc=left
    geom_bad = []
    geom_samples = []
    for s, e, p in paras:
        if in_tbl(s):
            continue
        t = ptext(p).strip()
        if LIST_LINE_RE.match(t):
            sty = re.search(r'<w:pStyle w:val="([^"]+)"\s*/>', p)
            ind = re.search(r'<w:ind [^>]*/>', p)
            jc = re.search(r'<w:jc w:val="left"\s*/>', p)
            ok = (sty and compact_id and sty.group(1) == compact_id
                  and ind and 'w:left="720"' in ind.group(0) and 'w:hanging="360"' in ind.group(0) and jc)
            (geom_samples if ok else geom_bad).append(t[:24])
    checks['W4_geom_ok'] = len(geom_samples)
    checks['W4_geom_bad'] = geom_bad
    checks['W4_geom_samples'] = geom_samples[:6]
    checks['W4_pass'] = (not unstyled) and w4_indent_uniform and (not geom_bad) and len(geom_samples) >= 8

    # W5 正文左对齐 + 引导段独立
    body_bad = []
    n_body = 0
    for s, _, p in paras:
        if in_tbl(s):
            continue
        pstyle = re.search(r'<w:pStyle w:val="([^"]+)"\s*/>', p)
        visual = ('<w:drawing' in p) or ('<w:object' in p) or ('<w:pict' in p) or ('<m:oMath' in p)
        t = ptext(p).strip()
        is_list_geom = bool(LIST_LINE_RE.match(t))
        if pstyle or '<w:numPr>' in p or visual or is_list_geom or t == '':
            continue
        n_body += 1
        if '<w:jc w:val="left"' not in p:
            body_bad.append(t[:24])
    checks['W5_body_total'] = n_body
    checks['W5_body_bad'] = body_bad[:8]
    lead_ok = []
    for _, _, p in paras:
        t = ptext(p).strip()
        if t.startswith('空间口径（空间目标观测与地面站链路）：'):
            lead_ok.append(bool('<w:jc w:val="left"' in p and '<w:br' not in p and len(t) < 40))
    checks['W5_lead_para'] = lead_ok
    checks['W5_pass'] = (not body_bad) and len(lead_ok) == 1 and lead_ok[0]

    # W6 拆分完整性：9 个拆分/引导段（①②③④×4 + 1.2.3.×4 + 空间口径引导行）
    # 与 md 源行逐字一致（双侧均去 $数学$、**粗体**、空白；doc 侧剔除 oMath、解码 XML 实体；
    # pandoc smart 引号把直引号转成弯引号，双侧统一折叠后比对）。
    def norm(s):
        s = re.sub('[“”„‟]', '"', s)
        s = re.sub('[‘’‚‛]', "'", s)
        return re.sub(r'\s+', '', s)

    def md_skel(s):
        s = re.sub(r'\$[^$]*\$', '', s)      # 数学占位剔除
        s = s.replace('**', '')               # 粗体标记剔除
        return norm(s)

    def doc_skel(pxml):
        t = re.sub(r'<m:oMath(?:\s[^>]*)?>.*?</m:oMath>', '', pxml, flags=re.S)
        t = ptext(t)
        for a, b in (('&lt;', '<'), ('&gt;', '>'), ('&quot;', '"'), ('&apos;', "'"), ('&amp;', '&')):
            t = t.replace(a, b)
        return norm(t)

    md_pool = {md_skel(l.strip()) for l in md_lines if l.strip() and not l.strip().startswith('|')}
    doc_split, doc_unmatched = [], []
    for s, _, p in paras:
        if in_tbl(s):
            continue
        t = re.sub(r'<m:oMath(?:\s[^>]*)?>.*?</m:oMath>', '', p, flags=re.S)
        t = ptext(t).strip()
        if LIST_LINE_RE.match(t) or t.startswith('空间口径（空间目标观测与地面站链路）：'):
            doc_split.append(t)
            if doc_skel(p) not in md_pool:
                doc_unmatched.append(t[:30])
    checks['W6_doc_lines'] = len(doc_split)
    checks['W6_unmatched'] = doc_unmatched
    checks['W6_pass'] = len(doc_split) == 9 and not doc_unmatched

    # V12 题注与 md 一致
    md_caps = [l.strip() for l in md_lines if re.match(r'^图\s*\d+(?:-\d+)?\s+\S', l.strip()) and len(l.strip()) <= 60]
    found_caps = [ptext(p).strip() for _, _, p in paras if re.search(r'<w:pStyle w:val="164"\s*/>', p)]
    checks['V12_pass'] = found_caps == md_caps

    z.close()
    ok = all(v is True for k, v in checks.items() if k.endswith('_pass'))
    checks['ALL_PASS'] = ok
    RESULT.write_text(json.dumps(checks, ensure_ascii=False, indent=2, default=str), encoding='utf-8')
    for k, v in sorted(checks.items()):
        if k.endswith('_pass') or k in ('V1_testzip', 'ALL_PASS', 'W1_distribute', 'W2_hr', 'W2_borderEmpty',
                                        'W3_br', 'W4_numpr_out', 'W4_geom_ok', 'W5_body_total', 'V6_pages'):
            print(k, '=', v)
    print('---')
    print('OLE:', checks['V2_ole_progids'])
    print('V11 行数:', checks['V11_lines'], '一致:', checks['V11_text_equal'])
    print('W4 lvl0/1 缩进:', checks['W4_lvl_inds'])
    print('W4 几何段样例:', checks['W4_geom_samples'])
    if not ok:
        print('FAILED:', [k for k, v in checks.items() if k.endswith('_pass') and v is not True])
    raise SystemExit(0 if ok else 2)


if __name__ == '__main__':
    main()
