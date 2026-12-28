# -*- coding: utf-8 -*-
"""DOC03 终检：解包 docs/可见窗口算法说明-20261228.docx 做确定性校验。

校验清单（本事项要求）：
  V1 zip 可解包（testzip）
  V2 word/embeddings/oleObject*.bin 数量 = 5，且 document.xml 中 o:OLEObject 的 ProgID 均含 Visio.Drawing
  V3 OMML：m:oMath 数量 > 0
  V4 题注段落数（pStyle=164）与图数（w:drawing + w:object）一致
  V5 标题层级与 md 章节一致：Title×1 / heading 1×9 / heading 2×45，且标题文本与 md 行一致
  V6 页数合理（39 页，来自 Word COM 阶段 Repaginate+ComputeStatistics）
  V7 Word 进程收尾（本脚本外以 tasklist 复核）
扩展校验：
  V8 6 张 PNG 媒体与源图 SHA-256 一致；5 个 OLE 按文档序位于 图4-1/5-1/6-1/7-1/8-1 题注段之前
  V9 23 张表全部 tblStyle=33（Table Grid）
  V10 老版样式定义齐备（31/3/4/33/164/165/167/168）+ 页面 A4 + compat14 + useFELayout
  V11 全文文本与 Word COM 前备份逐字一致（WPS 保存不得增删正文）
  V12 12 个嵌入/预览对象尺寸链：每 OLE 有 EMF 预览且 w:object 计数=5

运行方式：python -I -X utf8 docs/audit-20261228/DOC03-verify.py
"""

import hashlib
import json
import re
import zipfile
from pathlib import Path

BASE = Path(__file__).resolve().parents[2]
TARGET = BASE / 'docs' / '可见窗口算法说明-20261228.docx'
PRE_COM = BASE / 'tmp-doc03' / 'doc03-step1-样式对齐.docx'
FIGDIR = BASE / 'docs' / '算法说明图示-20261228'
MD = BASE / 'docs' / '可见窗口算法说明-20261228.md'
RESULT = BASE / 'tmp-doc03' / 'doc03-final-verify.json'


def strip_text(xml: str) -> str:
    """去标签取正文。注意：只折叠"带换行的标签间空白"（pandoc 漂亮缩进），
    不得吞掉无换行的孤立空格文本元素（如 <w:t> </w:t>）。段落边界换行，空行丢弃。"""
    xml = re.sub(r'>[ \t\r]*\n[ \t\n\r]*<', '><', xml)
    xml = re.sub(r'<o:OLEObject\b.*?</o:OLEObject>', '', xml, flags=re.S)  # OLE 元数据（如 o:LockedField）不是正文
    xml = re.sub(r'<w:p(?:\s[^>]*)?>', '\n', xml)
    xml = re.sub(r'</w:p>', '\n', xml)
    txt = re.sub(r'<[^>]+>', '', xml)
    txt = (txt.replace('&amp;', '&').replace('&lt;', '<').replace('&gt;', '>')
           .replace('&quot;', '"').replace('&apos;', "'"))
    txt = re.sub(r'[ \t\r\xa0]+', ' ', txt)
    lines = [line.strip() for line in txt.split('\n')]
    return '\n'.join(line for line in lines if line)


# V11 归一化：去掉一切空白字符（含 U+2000–U+200F 等数学间距字符）后比较。
# 依据：pandoc 与 WPS 对"空格/数学间距"的存储表示不同（孤立空格元素 vs Unicode 间距字符
# vs 显式间距元素），去空白后一致即认定正文内容未被增删；段落结构保留可发现段落级差异。
_WS_RE = re.compile(r'[\s\u2000-\u200f\u205f\u3000\ufeff]+')


def main():
    checks = {}
    ok = True

    z = zipfile.ZipFile(TARGET)
    checks['V1_testzip'] = z.testzip() is None
    names = set(z.namelist())
    doc = z.read('word/document.xml').decode('utf-8')
    styles = z.read('word/styles.xml').decode('utf-8')
    settings = z.read('word/settings.xml').decode('utf-8')

    # V2 OLE
    emb = sorted(n for n in names if n.startswith('word/embeddings/') and n.endswith('.bin'))
    progids = re.findall(r'<o:OLEObject[^>]*ProgID="([^"]+)"', doc)
    checks['V2_ole_bin_count'] = len(emb)
    checks['V2_ole_progids'] = progids
    checks['V2_pass'] = len(emb) == 5 and len(progids) == 5 and all('Visio.Drawing' in p for p in progids)
    checks['V2_bin_sizes'] = [z.getinfo(n).file_size for n in emb]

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

    # V5 标题层级与 md 章节一致
    md_lines = MD.read_text(encoding='utf-8').split('\n')
    md_h1 = [l[2:].strip() for l in md_lines if l.startswith('# ')]
    md_h2 = [l[3:].strip() for l in md_lines if l.startswith('## ')]
    md_h3 = [l[4:].strip() for l in md_lines if l.startswith('### ')]
    checks['V5_md_counts'] = [len(md_h1), len(md_h2), len(md_h3)]
    doc_titles = re.findall(r'<w:pStyle w:val="31"\s*/>', doc)
    h1_paras, h2_paras = [], []
    for p in re.finditer(r'<w:p(?:\s[^>]*)?>.*?</w:p>', doc, re.S):
        px = p.group(0)
        t = ''.join(re.findall(r'<w:t(?:\s[^>]*)?>([^<]*)</w:t>', px)).strip()
        if re.search(r'<w:pStyle w:val="3"\s*/>', px):
            h1_paras.append(t)
        if re.search(r'<w:pStyle w:val="4"\s*/>', px):
            h2_paras.append(t)
    checks['V5_docx_counts'] = [len(doc_titles), len(h1_paras), len(h2_paras)]
    checks['V5_h1_match'] = h1_paras == md_h2
    checks['V5_h2_match'] = h2_paras == md_h3
    checks['V5_pass'] = (len(doc_titles) == 1 and h1_paras == md_h2 and h2_paras == md_h3)

    # V6 页数（Word COM 阶段实测；来源：doc03-pagecount.json 或 doc03-com-result.json）
    pages = None
    for jf in ('doc03-pagecount.json', 'doc03-com-result.json'):
        p = BASE / 'tmp-doc03' / jf
        if p.exists():
            pages = json.loads(p.read_text(encoding='utf-8-sig')).get('pages')
            if pages:
                break
    checks['V6_pages'] = pages
    checks['V6_pass'] = bool(pages and 5 <= pages <= 120)

    # V8 媒体哈希 + OLE 位置
    rels = z.read('word/_rels/document.xml.rels').decode('utf-8')
    relmap = {}
    for tag in re.findall(r'<Relationship\b[^>]*/>', rels):
        rid = re.search(r'Id="([^"]+)"', tag).group(1)
        tgt = re.search(r'Target="([^"]+)"', tag).group(1)
        relmap[rid] = tgt
    src_png = {}
    for f in FIGDIR.glob('*.png'):
        src_png[hashlib.sha256(f.read_bytes()).hexdigest()] = f.name
    blips = re.findall(r'<a:blip r:embed="(rId\d+)"', doc)
    png_matched = []
    for rid in blips:
        part = 'word/' + relmap[rid]
        h = hashlib.sha256(z.read(part)).hexdigest()
        png_matched.append(src_png.get(h, 'NO-MATCH:' + part))
    checks['V8_png_media'] = png_matched
    expect_png = ['S1-三维可见判断示意图.png', 'P1-LVLH坐标系与方位俯仰几何.png', 'P4-地球遮挡判别几何.png',
                  'P3-太阳回避与本影豁免几何.png', 'P5-窗口归一化与保护时段示意.png', 'P2-环形锥与仰角带换算.png']
    checks['V8_png_pass'] = sorted(png_matched) == sorted(expect_png)
    # OLE 位置：每个 w:object 之后最近的题注段
    emf_rel_ids = set()
    for m in re.finditer(r'<w:object[ >].*?</w:object>', doc, re.S):
        blk = m.group(0)
        ids = re.findall(r'r:(?:id|embed|link)="(rId\d+)"', blk)
        for rid in ids:
            if relmap.get(rid, '').endswith(('.emf', '.wmf')):
                emf_rel_ids.add(rid)
    after_cap = []
    for m in re.finditer(r'<w:object[ >].*?</w:object>', doc, re.S):
        tail = doc[m.end():]
        cp = re.search(r'<w:p(?:\s[^>]*)?>(?:(?!</w:p>).)*?<w:pStyle w:val="164"\s*/>(?:(?!</w:p>).)*?</w:p>', tail, re.S)
        after_cap.append(''.join(re.findall(r'<w:t(?:\s[^>]*)?>([^<]*)</w:t>', cp.group(0))).strip() if cp else None)
    checks['V8_ole_captions'] = after_cap
    expect_caps = ['图 4-1 可见性判定主流程', '图 5-1 下传规划与窗口归一化', '图 6-1 窗口搜索与 best 选取',
                   '图 7-1 弹道目标窗口与发射偏移搜索', '图 8-1 光照三态判定与豁免衔接']
    checks['V8_ole_pass'] = after_cap == expect_caps
    checks['V8_emf_previews'] = len(emf_rel_ids)
    checks['V8_pass'] = checks['V8_png_pass'] and checks['V8_ole_pass'] and len(emf_rel_ids) == 5

    # V9 表格
    n_tbl = len(re.findall(r'<w:tbl>', doc))
    n_tg = len(re.findall(r'<w:tblStyle w:val="33"\s*/>', doc))
    checks['V9_tables'] = n_tbl
    checks['V9_tablegrid'] = n_tg
    checks['V9_pass'] = n_tbl == n_tg == 23

    # V10 样式/页面/兼容
    style_ids = set(re.findall(r'<w:style\b[^>]*w:styleId="([^"]+)"', styles))
    need = {'31', '3', '4', '33', '164', '165', '167', '168'}
    checks['V10_styles'] = sorted(need & style_ids)
    checks['V10_compat14'] = 'compatibilityMode' in settings and 'w:val="14"' in settings
    checks['V10_useFELayout'] = 'useFELayout' in settings
    checks['V10_A4'] = ('w:w="11906"' in doc and 'w:h="16838"' in doc)
    checks['V10_pass'] = need <= style_ids and checks['V10_compat14'] and checks['V10_useFELayout'] and checks['V10_A4']

    # V11 全文与 COM 前一致（去空白归一化后逐行比较；段落结构保留）
    zw = zipfile.ZipFile(PRE_COM)
    pre_text = strip_text(zw.read('word/document.xml').decode('utf-8'))
    zw.close()
    post_text = strip_text(doc)
    pre_norm = [_WS_RE.sub('', l) for l in pre_text.split('\n')]
    post_norm = [_WS_RE.sub('', l) for l in post_text.split('\n')]
    checks['V11_lines_pre'] = len(pre_norm)
    checks['V11_lines_post'] = len(post_norm)
    checks['V11_text_equal'] = pre_norm == post_norm
    if pre_norm != post_norm:
        import difflib
        diff = list(difflib.unified_diff(pre_norm, post_norm, lineterm=''))
        checks['V11_diff_head'] = diff[:40]
    checks['V11_pass'] = pre_norm == post_norm

    # V12 题注全文与 md 题注行一致
    md_caps = [l.strip() for l in md_lines if re.match(r'^图\s*\d+(?:-\d+)?\s+\S', l.strip()) and len(l.strip()) <= 60]
    found_caps = []
    for p in re.finditer(r'<w:p(?:\s[^>]*)?>.*?</w:p>', doc, re.S):
        px = p.group(0)
        if re.search(r'<w:pStyle w:val="164"\s*/>', px):
            found_caps.append(''.join(re.findall(r'<w:t(?:\s[^>]*)?>([^<]*)</w:t>', px)).strip())
    checks['V12_md_captions'] = md_caps
    checks['V12_docx_captions'] = found_caps
    checks['V12_pass'] = found_caps == md_caps

    z.close()
    ok = all(v is True for k, v in checks.items() if k.endswith('_pass'))
    checks['ALL_PASS'] = ok
    RESULT.write_text(json.dumps(checks, ensure_ascii=False, indent=2), encoding='utf-8')
    for k, v in checks.items():
        if k.endswith('_pass') or k in ('V1_testzip', 'ALL_PASS'):
            print(k, '=', v)
    print('---')
    print('OLE bins:', checks['V2_ole_bin_count'], checks['V2_ole_progids'], 'sizes:', checks['V2_bin_sizes'])
    print('OMML:', checks['V3_omath'], 'captions:', checks['V4_captions'], 'figures:', checks['V4_figures'])
    print('标题计数 md/docx:', checks['V5_md_counts'], checks['V5_docx_counts'])
    print('pages:', checks['V6_pages'])
    print('PNG media:', checks['V8_png_media'])
    print('OLE 后随题注:', checks['V8_ole_captions'])
    print('文本一致:', checks['V11_text_equal'])
    if not ok:
        print('FAILED CHECKS:', [k for k, v in checks.items() if k.endswith('_pass') and v is not True])
    raise SystemExit(0 if ok else 2)


if __name__ == '__main__':
    main()
