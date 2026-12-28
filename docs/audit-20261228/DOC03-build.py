# -*- coding: utf-8 -*-
"""DOC03 第一步：pandoc 转换 + OOXML 样式对齐。

事项：按老版 docx 格式标准重做算法说明 Word（Visio 对象嵌入）[DOC03]。
输入：
  docs/可见窗口算法说明-20261228.md                 —— 算法说明源（9 章、11 图）
  docs/空间目标与地面目标可见窗口计算逻辑.docx       —— 老版格式标准（reference-doc，只读）
输出：
  docs/可见窗口算法说明-20261228.docx               —— pandoc + 样式对齐后的目标 docx（Word COM 前状态）
  tmp-doc03/doc03-step0-pandoc.docx                 —— pandoc 原始输出（中间证据，不入库）
  tmp-doc03/doc03-step1-样式对齐.docx               —— 样式对齐后备份（中间证据，不入库）

本步完成：
  1) pandoc 转换：markdown-implicit_figures（避免 GRA05 版 alt 文本题注与正文题注重复）
     +hard_line_breaks（保留 1.2 节 ①②③④ 逐行）+ --shift-heading-level-by=-1
     （H1→Title、H2 章→heading 1、H3 节→heading 2，对齐老版 Title1/H1 9/H2 N 结构）
     + --reference-doc 老版 docx（继承样式表、A4 页面、compat14、useFELayout，公式自动转 OMML）。
  2) XML 样式对齐（DOC02 方案 3.7 节标准）：
     - 表格：tblStyle → 33（Table Grid）；单元格段落 pStyle → 167（表格文字）
     - 显示公式段（m:oMathPara）→ 168（公式块）
     - 图片容器段（w:drawing）→ 165（图片对象）
     - 题注段（整段文本形如 "图 N-M 标题"）→ 164（题注文本）
     - 正文段：pStyle 19（Body Text）/FirstParagraph → 移除，回归 Normal（宋体 12pt、
       1.5 倍行距、首行缩进 2 字符、两端对齐，与老版正文一致）
     - 列表段保留 pandoc 的 Compact，但补写 Compact 样式定义（basedOn Normal、
       取消首行缩进），否则引用未定义样式会回退 Normal 的 2 字符首行缩进，破坏列表悬挂缩进
     - 清理 pandoc 从 reference-doc 带入的 6 个孤儿 EMF 部件（老版 Visio 预览图，与新文档无关）
运行方式：python -I -X utf8 docs/audit-20261228/DOC03-build.py
"""

import hashlib
import re
import shutil
import subprocess
import sys
import zipfile
from pathlib import Path

BASE = Path(__file__).resolve().parents[2]
MD = BASE / 'docs' / '可见窗口算法说明-20261228.md'
OLD_REF = BASE / 'docs' / '空间目标与地面目标可见窗口计算逻辑.docx'
TARGET = BASE / 'docs' / '可见窗口算法说明-20261228.docx'
TMP = BASE / 'tmp-doc03'
PANDOC_OUT = TMP / 'doc03-step0-pandoc.docx'
STEP1 = TMP / 'doc03-step1-样式对齐.docx'

ORPHAN_EMF = ['image1.emf', 'image2.emf', 'image3.emf', 'image4.emf', 'image5.emf', 'image6.emf']

COMPACT_DEF = (
    '<w:style w:type="paragraph" w:customStyle="1" w:styleId="Compact">'
    '<w:name w:val="Compact"/><w:basedOn w:val="1"/><w:qFormat/><w:uiPriority w:val="0"/>'
    '<w:pPr><w:spacing w:before="20" w:after="0" w:line="360" w:lineRule="auto"/>'
    '<w:ind w:firstLine="0" w:firstLineChars="0"/></w:pPr></w:style>'
)

P_OPEN = re.compile(r'<w:p(?:\s[^>]*)?>')
P_CLOSE = '</w:p>'
CAPTION_RE = re.compile(r'^图\s*\d+(?:-\d+)?\s+\S')
WT_RE = re.compile(r'<w:t(?:\s[^>]*)?>([^<]*)</w:t>')


def para_text(pxml: str) -> str:
    return ''.join(WT_RE.findall(pxml))


def set_pstyle(pxml: str, sid: str) -> str:
    """把段落第一个 pStyle 改为 sid；无 pStyle 时插入 <w:pPr>；连 pPr 都没有时新建。"""
    if '<w:pStyle ' in pxml:
        return re.sub(r'(<w:pStyle\s+w:val=")[^"]*("\s*/>)', r'\g<1>' + sid + r'\g<2>', pxml, count=1)
    if '<w:pPr>' in pxml:
        return pxml.replace('<w:pPr>', '<w:pPr><w:pStyle w:val="%s"/>' % sid, 1)
    m = P_OPEN.search(pxml)
    return pxml[:m.end()] + '<w:pPr><w:pStyle w:val="%s"/></w:pPr>' % sid + pxml[m.end():]


def drop_body_pstyle(pxml: str) -> str:
    """移除 19（Body Text）/FirstParagraph 引用，使段落回归 Normal。"""
    return re.sub(r'<w:pStyle\s+w:val="(?:19|FirstParagraph)"\s*/>', '', pxml, count=1)


def iter_paragraphs(doc: str):
    """按 <w:p>…</w:p> 产出 (start, end, xml)；段落不嵌套，非贪婪安全。"""
    for m in re.finditer(r'<w:p(?:\s[^>]*)?>.*?</w:p>', doc, re.S):
        yield m.start(), m.end(), m.group(0)


def align_document(doc: str) -> str:
    # --- 先处理表格块：tblStyle → 33，单元格段落 → 167 ---
    n_tbl = 0
    table_spans = []
    for m in re.finditer(r'<w:tbl>.*?</w:tbl>', doc, re.S):
        table_spans.append((m.start(), m.end()))
        n_tbl += 1

    def fix_table(tbl_xml: str) -> str:
        tbl_xml = re.sub(r'<w:tblStyle\s+w:val="Table"\s*/>', '<w:tblStyle w:val="33"/>', tbl_xml)
        tbl_xml = re.sub(r'(<w:pStyle\s+w:val=")(?:Compact|19|FirstParagraph)("\s*/>)',
                         r'\g<1>167\g<2>', tbl_xml)
        return tbl_xml

    out, pos = [], 0
    for s, e in table_spans:
        out.append(doc[pos:s])
        out.append(fix_table(doc[s:e]))
        pos = e
    out.append(doc[pos:])
    doc = ''.join(out)

    # --- 再处理表外段落 ---
    replaced = {'168': 0, '165': 0, '164': 0, 'drop': 0}
    captions = []
    pieces, pos = [], 0
    for m in re.finditer(r'<w:tbl>.*?</w:tbl>', doc, re.S):
        seg = doc[pos:m.start()]
        pieces.append(process_segment(seg, replaced, captions))
        pieces.append(doc[m.start():m.end()])
        pos = m.end()
    pieces.append(process_segment(doc[pos:], replaced, captions))
    doc = ''.join(pieces)
    print('段落样式替换统计:', replaced, '| 题注段候选数:', len(captions))
    for c in captions:
        print('  题注:', c)
    assert n_tbl == 23, '表格数应为 23，实测 %d' % n_tbl
    assert replaced['168'] == 10, '公式块段应为 10，实测 %d' % replaced['168']
    assert replaced['165'] == 11, '图片容器段应为 11，实测 %d' % replaced['165']
    assert len(captions) == 11, '题注段应为 11，实测 %d' % len(captions)
    assert replaced['drop'] == 121, '正文段回落 Normal 应为 121（19×70+FirstParagraph×83−图11−公式10−题注11），实测 %d' % replaced['drop']
    return doc


def process_segment(seg: str, replaced: dict, captions: list) -> str:
    result, pos = [], 0
    for s, e, p in iter_paragraphs(seg):
        result.append(seg[pos:s])
        body = seg[s:e]
        if '<w:drawing' in body:
            body = set_pstyle(body, '165')
            replaced['165'] += 1
        elif '<m:oMathPara' in body:
            body = set_pstyle(body, '168')
            replaced['168'] += 1
        else:
            t = para_text(body).strip()
            if CAPTION_RE.match(t) and len(t) <= 60:
                body = set_pstyle(body, '164')
                captions.append(t)
                replaced['164'] += 1
            elif re.search(r'<w:pStyle\s+w:val="(?:19|FirstParagraph)"\s*/>', body):
                body = drop_body_pstyle(body)
                replaced['drop'] += 1
        result.append(body)
        pos = e
    result.append(seg[pos:])
    return ''.join(result)


def align_styles(styles: str) -> str:
    if 'w:styleId="Compact"' not in styles:
        styles = styles.replace('</w:styles>', COMPACT_DEF + '</w:styles>')
        print('styles.xml: 补写 Compact 样式定义（basedOn Normal，取消首行缩进）')
    else:
        print('styles.xml: Compact 已存在，跳过')
    return styles


def align_rels(rels: str) -> str:
    removed = []
    def drop_rel(m):
        tag = m.group(0)
        if 'Target="media/' in tag and any(f'Target="media/{f}"' in tag for f in ORPHAN_EMF):
            removed.append(re.search(r'Id="([^"]+)"', tag).group(1))
            return ''
        return tag
    rels = re.sub(r'<Relationship\b[^>]*/>', drop_rel, rels)
    print('rels: 移除孤儿 EMF 关系 %d 个: %s' % (len(removed), removed))
    assert len(removed) == 6, '孤儿 EMF 关系应恰好 6 个'
    return rels


def main():
    assert sys.version_info >= (3, 6)
    TMP.mkdir(exist_ok=True)

    # 覆盖前留证据：GRA05 直转版哈希
    pre_hash = hashlib.sha256(TARGET.read_bytes()).hexdigest()
    pre_size = TARGET.stat().st_size
    print('覆盖前 GRA05 直转版: %d 字节, sha256=%s' % (pre_size, pre_hash))

    # 1) pandoc 转换
    cmd = [
        'pandoc', str(MD),
        '-f', 'markdown-implicit_figures+hard_line_breaks',
        '-t', 'docx',
        '--shift-heading-level-by=-1',
        '--reference-doc', str(OLD_REF),
        '--resource-path', str(BASE / 'docs'),
        '-o', str(PANDOC_OUT),
    ]
    r = subprocess.run(cmd, capture_output=True, text=True, encoding='utf-8')
    print('pandoc 退出码:', r.returncode, '| stderr:', (r.stderr or '').strip() or '(空)')
    assert r.returncode == 0, 'pandoc 失败: %s' % r.stderr

    # 2) XML 样式对齐
    src = zipfile.ZipFile(PANDOC_OUT)
    parts = {n: src.read(n) for n in src.namelist()}
    src.close()
    doc = align_document(parts['word/document.xml'].decode('utf-8'))
    styles = align_styles(parts['word/styles.xml'].decode('utf-8'))
    rels = align_rels(parts['word/_rels/document.xml.rels'].decode('utf-8'))
    parts['word/document.xml'] = doc.encode('utf-8')
    parts['word/styles.xml'] = styles.encode('utf-8')
    parts['word/_rels/document.xml.rels'] = rels.encode('utf-8')
    for f in ORPHAN_EMF:
        parts.pop('word/media/' + f, None)

    # 3) 先落中间备份，再覆盖目标
    def write_zip(path: Path, data: dict):
        names = list(data.keys())
        if '[Content_Types].xml' in names:
            names.remove('[Content_Types].xml')
            names.insert(0, '[Content_Types].xml')
        with zipfile.ZipFile(path, 'w', zipfile.ZIP_DEFLATED) as zout:
            for n in names:
                zout.writestr(n, data[n])

    write_zip(STEP1, parts)
    write_zip(TARGET, parts)

    # 4) 自检（Word COM 前状态）
    chk = zipfile.ZipFile(TARGET)
    assert chk.testzip() is None, 'zip 完整性校验失败'
    d = chk.read('word/document.xml').decode('utf-8')
    st = chk.read('word/styles.xml').decode('utf-8')
    se = chk.read('word/settings.xml').decode('utf-8')
    names = chk.namelist()
    chk.close()
    report = {
        'size': TARGET.stat().st_size,
        'media': [n for n in names if n.startswith('word/media/')],
        'oMath': len(re.findall(r'<m:oMath[ >]', d)),
        'oMathPara': len(re.findall(r'<m:oMathPara[ >]', d)),
        'drawing': len(re.findall(r'<w:drawing[ >]', d)),
        'tbl': len(re.findall(r'<w:tbl>', d)),
        'tblStyle33': len(re.findall(r'<w:tblStyle\s+w:val="33"\s*/>', d)),
        'pStyle31': len(re.findall(r'<w:pStyle\s+w:val="31"\s*/>', d)),
        'pStyle3': len(re.findall(r'<w:pStyle\s+w:val="3"\s*/>', d)),
        'pStyle4': len(re.findall(r'<w:pStyle\s+w:val="4"\s*/>', d)),
        'pStyle164': len(re.findall(r'<w:pStyle\s+w:val="164"\s*/>', d)),
        'pStyle165': len(re.findall(r'<w:pStyle\s+w:val="165"\s*/>', d)),
        'pStyle167': len(re.findall(r'<w:pStyle\s+w:val="167"\s*/>', d)),
        'pStyle168': len(re.findall(r'<w:pStyle\s+w:val="168"\s*/>', d)),
        'pStyle19': len(re.findall(r'<w:pStyle\s+w:val="19"\s*/>', d)),
        'pStyleFirstParagraph': len(re.findall(r'<w:pStyle\s+w:val="FirstParagraph"\s*/>', d)),
        'wbr': len(re.findall(r'<w:br\s*/>', d)),
        'compat14': 'w:val="14"' in se and 'compatibilityMode' in se,
        'useFELayout': 'useFELayout' in se,
        'compactDef': 'w:styleId="Compact"' in st,
        'pgSzA4': '<w:pgSz w:w="11906" w:h="16838"' in d,
    }
    print('样式对齐后自检:', report)
    assert report['oMath'] > 0 and report['oMathPara'] == 10
    assert report['tbl'] == report['tblStyle33'] == 23
    assert report['pStyle31'] == 1 and report['pStyle3'] == 9 and report['pStyle4'] == 45
    assert report['pStyle164'] == 11 and report['pStyle165'] == 11
    assert report['pStyle167'] > 0 and report['pStyle168'] == 10
    assert report['pStyle19'] == 0 and report['pStyleFirstParagraph'] == 0
    assert report['compat14'] and report['useFELayout'] and report['compactDef'] and report['pgSzA4']
    assert len(report['media']) == 11, '媒体应恰好 11 张 PNG，实测 %s' % report['media']
    print('DOC03 第一步完成：目标 docx 已就绪（Word COM 前状态）')


if __name__ == '__main__':
    main()
