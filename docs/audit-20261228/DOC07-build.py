# -*- coding: utf-8 -*-
"""DOC07 第一步：pandoc 全量重建 + OOXML 样式对齐 + 段落版面修复（Word COM 前状态）。

事项：Word 段落版面修复（列表对齐/去横线/去分散对齐）并重嵌重绘后 Visio 对象 [DOC07]。
沿用 DOC03 已验证链路（docs/audit-20261228/DOC03-build.py），本步在其末尾追加
DOC07-fix-layout.figma 版面修复（F1 删横线 / F2 拆 br 合并段 / F3 左对齐 / F4 列表统一）。
输入：
  docs/可见窗口算法说明-20261228.md                 —— 算法说明源（9 章、11 图，只读不动）
  docs/空间目标与地面目标可见窗口计算逻辑.docx       —— 老版格式标准（reference-doc，只读）
输出：
  docs/可见窗口算法说明-20261228.docx               —— 本步产物（Word COM 重嵌前状态）
  tmp-doc07/doc07-step0-pandoc.docx                 —— pandoc 原始输出（中间证据，不入库）
  tmp-doc07/doc07-step1-样式对齐修复.docx           —— 样式对齐+版面修复后备份（verify 的文本基准）

运行方式：python -I -X utf8 docs/audit-20261228/DOC07-build.py
"""

import hashlib
import importlib.util
import re
import subprocess
import sys
import zipfile
from pathlib import Path

# -I 隔离模式下按文件位置加载同目录 DOC07-fix-layout.py（连字符文件名不能直接 import）
_spec = importlib.util.spec_from_file_location(
    'doc07_fix_layout', str(Path(__file__).resolve().parent / 'DOC07-fix-layout.py'))
_mod = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(_mod)
fix_compact_style = _mod.fix_compact_style
fix_layout = _mod.fix_layout

BASE = Path(__file__).resolve().parents[2]
MD = BASE / 'docs' / '可见窗口算法说明-20261228.md'
OLD_REF = BASE / 'docs' / '空间目标与地面目标可见窗口计算逻辑.docx'
TARGET = BASE / 'docs' / '可见窗口算法说明-20261228.docx'
TMP = BASE / 'tmp-doc07'
PANDOC_OUT = TMP / 'doc07-step0-pandoc.docx'
STEP1 = TMP / 'doc07-step1-样式对齐修复.docx'

ORPHAN_EMF = ['image1.emf', 'image2.emf', 'image3.emf', 'image4.emf', 'image5.emf', 'image6.emf']

P_OPEN = re.compile(r'<w:p(?:\s[^>]*)?>')
CAPTION_RE = re.compile(r'^图\s*\d+(?:-\d+)?\s+\S')
WT_RE = re.compile(r'<w:t(?:\s[^>]*)?>([^<]*)</w:t>')


def para_text(pxml: str) -> str:
    return ''.join(WT_RE.findall(pxml))


def set_pstyle(pxml: str, sid: str) -> str:
    if '<w:pStyle ' in pxml:
        return re.sub(r'(<w:pStyle\s+w:val=")[^"]*("\s*/>)', r'\g<1>' + sid + r'\g<2>', pxml, count=1)
    if '<w:pPr>' in pxml:
        return pxml.replace('<w:pPr>', '<w:pPr><w:pStyle w:val="%s"/>' % sid, 1)
    m = P_OPEN.search(pxml)
    return pxml[:m.end()] + '<w:pPr><w:pStyle w:val="%s"/></w:pPr>' % sid + pxml[m.end():]


def drop_body_pstyle(pxml: str) -> str:
    return re.sub(r'<w:pStyle\s+w:val="(?:19|FirstParagraph)"\s*/>', '', pxml, count=1)


def iter_paragraphs(doc: str):
    for m in re.finditer(r'<w:p(?:\s[^>]*)?>.*?</w:p>', doc, re.S):
        yield m.start(), m.end(), m.group(0)


def align_document(doc: str) -> str:
    """DOC03 已验证的样式对齐（表格 33/167、公式 168、图片 165、题注 164、正文回落 Normal）。"""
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
    assert replaced['drop'] == 121, '正文段回落 Normal 应为 121，实测 %d' % replaced['drop']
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


def write_zip(path: Path, data: dict):
    names = list(data.keys())
    if '[Content_Types].xml' in names:
        names.remove('[Content_Types].xml')
        names.insert(0, '[Content_Types].xml')
    with zipfile.ZipFile(path, 'w', zipfile.ZIP_DEFLATED) as zout:
        for n in names:
            zout.writestr(n, data[n])


def main():
    assert sys.version_info >= (3, 6)
    TMP.mkdir(exist_ok=True)

    # 覆盖前留证据：DOC03 交付版哈希
    pre_hash = hashlib.sha256(TARGET.read_bytes()).hexdigest()
    print('覆盖前 DOC03 工作区版: %d 字节, sha256=%s' % (TARGET.stat().st_size, pre_hash))

    # 1) pandoc 转换（DOC03 参数：禁 implicit_figures、保硬换行、标题降级、老版 reference-doc）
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

    # 2) XML 样式对齐（DOC03 已验证逻辑）
    src = zipfile.ZipFile(PANDOC_OUT)
    parts = {n: src.read(n) for n in src.namelist()}
    src.close()
    doc = align_document(parts['word/document.xml'].decode('utf-8'))
    styles = parts['word/styles.xml'].decode('utf-8')
    rels = align_rels(parts['word/_rels/document.xml.rels'].decode('utf-8'))
    parts['word/document.xml'] = doc.encode('utf-8')
    parts['word/styles.xml'] = styles.encode('utf-8')
    parts['word/_rels/document.xml.rels'] = rels.encode('utf-8')
    for f in ORPHAN_EMF:
        parts.pop('word/media/' + f, None)

    # 中间备份（对齐后、版面修复前）——供对比定位
    write_zip(TMP / 'doc07-step1-仅对齐.docx', parts)

    # 3) DOC07 版面修复（F1-F4）：Compact 样式 + 段落修复 + numbering 统一
    styles, added = fix_compact_style(parts['word/styles.xml'].decode('utf-8'))
    numbering = parts['word/numbering.xml'].decode('utf-8')
    doc, styles, numbering, stats = fix_layout(parts['word/document.xml'].decode('utf-8'),
                                               styles, numbering)
    stats['compact_added'] = added
    print('DOC07 版面修复统计:', stats)
    parts['word/document.xml'] = doc.encode('utf-8')
    parts['word/styles.xml'] = styles.encode('utf-8')
    parts['word/numbering.xml'] = numbering.encode('utf-8')

    # 4) 落中间备份 + 覆盖目标
    write_zip(STEP1, parts)
    write_zip(TARGET, parts)

    # 5) 自检（Word COM 前状态）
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
        'compat14': 'w:val="14"' in se and 'compatibilityMode' in se,
        'useFELayout': 'useFELayout' in se,
        'compactDef': 'w:styleId="Compact"' in st,
        'pgSzA4': '<w:pgSz w:w="11906" w:h="16838"' in d,
        # —— DOC07 版面项 ——
        'hrLine': d.count('o:hr="t"'),
        'br': len(re.findall(r'<w:br(?:\s[^>]*)?/>', d)),
        'jcDistribute': d.count('<w:jc w:val="distribute"'),
        'jcLeft': len(re.findall(r'<w:jc w:val="left"\s*/>', d)),
    }
    print('构建自检:', report)
    assert report['oMath'] > 0 and report['oMathPara'] == 10
    assert report['tbl'] == report['tblStyle33'] == 23
    assert report['pStyle31'] == 1 and report['pStyle3'] == 9 and report['pStyle4'] == 45
    assert report['pStyle164'] == 11 and report['pStyle165'] == 11
    assert report['pStyle167'] > 0 and report['pStyle168'] == 10
    assert report['pStyle19'] == 0
    assert report['compat14'] and report['useFELayout'], 'compat14/useFELayout 应由 reference-doc 继承'
    assert report['compactDef'] and report['pgSzA4']
    assert len(report['media']) == 11, '媒体应恰好 11 张 PNG，实测 %s' % report['media']
    # DOC07 版面断言
    assert report['hrLine'] == 0, '水平线残留应为 0，实测 %d' % report['hrLine']
    assert report['br'] == 0, '手工换行应为 0（已拆段），实测 %d' % report['br']
    assert report['jcDistribute'] == 0, '分散对齐应为 0，实测 %d' % report['jcDistribute']
    assert report['jcLeft'] > 0, '正文左对齐段应存在'
    print('DOC07 第一步完成：目标 docx 已就绪（Word COM 重嵌前状态）')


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


if __name__ == '__main__':
    main()
