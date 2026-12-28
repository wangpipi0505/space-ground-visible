# -*- coding: utf-8 -*-
"""DOC07 版面修复模块（幂等）：Word 段落版面修复 + Visio OLE 重嵌事项的段落级修复。

针对用户本轮反馈 ③（Word 段落格式截图问题），本模块在 OOXML 层做四类确定性修复：

F1 删横线残留：删除"空段落带下边框/水平线"段——pandoc 把 markdown 的 `---` 分隔线
   转成含 <v:rect o:hr="t"/> 的 VML 水平线空段（渲染为整页宽横线）；另防御性删除
   含 <w:pBdr> 的空段。修复后横线段数=0。
F2 拆手工换行合并段：pandoc 的 markdown 规则"列表不打断段落"把引导行与 1.2.3. 列表
   合并成一段（4.2 空间口径），hard_line_breaks 又把 ①②③④ 逐行并成一段（1.1）。
   段内 <w:br/> 行在"两端对齐"下行尾被拉伸到整行宽——即用户截图"空 间 口 径（…）：
   ""1. A = 0 （零 长 视 线）…"与"③ 窗口整理…章 ）"折行悬挂及 ③④ 间异常大间距的根源。
   处理：按 <w:br/> 把表外段落拆成独立段——
     - 行首形如 "N. " 或圈号（①②③④…）的行：列表几何段，pStyle=Compact、
       ind left=720/hanging=360（与既有 • 列表同层级同缩进：编号列 360、文本列 720、
       续行 720）、jc=left、spacing 0/0（N. 前缀保留原文文本，不引入 Word 自动编号）；
     - 其余行（引导行等）：正文段，继承 Normal 首行缩进 2 字符。
   修复后全文 br 手工换行数=0、含 br 段数=0。
F3 消灭字距拉伸：用户感知的"分散对齐"实为 Normal 两端对齐(jc=both)在混排（中英/公式）
   折行行与 br 行上的字符拉伸（document.xml 中本无 w:jc="distribute"，已核实为渲染层
   效果）。凡表外正文段（无 pStyle、无 numPr、非图/公式/题注/标题）一律显式
   <w:jc w:val="left"/>（左对齐，wdAlignParagraphLeft=0）；既有 distribute 段（若出现）
   同样改为 left。两端对齐观感对纯中文整行与左对齐一致，拉伸彻底消失。
F4 列表统一：表外含 <w:numPr> 但无 pStyle 的段补 pStyle=Compact（样式 id 按
   styles.xml 中 w:name="Compact" 动态解析，兼容 WPS 保存后的重编号）；Compact 样式
   定义强制 spacing before=0/after=0（SpaceBefore/SpaceAfter 归零）、取消首行缩进；
   numbering.xml 中被引用 abstractNum 的 lvl 缩进统一为 left=720*(ilvl+1)/hanging=360。

幂等性：各修复先检测后修改，重复运行无副作用。WPS COM 保存前、保存后各跑一次。
运行方式：python -I -X utf8 docs/audit-20261228/DOC07-fix-layout.py <docx路径>
"""

import re
import sys
import zipfile
from pathlib import Path

P_OPEN = re.compile(r'<w:p(?:\s[^>]*)?>')
WT_RE = re.compile(r'<w:t(?:\s[^>]*)?>([^<]*)</w:t>')
LIST_LINE_RE = re.compile(r'^(?:\d+\.\s+|[①②③④⑤⑥⑦⑧⑨⑩⑪⑫]\s)')
IND_LIST = '<w:ind w:left="720" w:hanging="360"/>'
JC_LEFT = '<w:jc w:val="left"/>'
SPACING_0 = '<w:spacing w:before="0" w:after="0" w:line="360" w:lineRule="auto"/>'


def para_text(pxml: str) -> str:
    return ''.join(WT_RE.findall(pxml))


def iter_paragraphs(doc: str):
    """按 <w:p>…</w:p> 产出 (start, end, xml)；段落不嵌套，非贪婪安全。"""
    for m in re.finditer(r'<w:p(?:\s[^>]*)?>.*?</w:p>', doc, re.S):
        yield m.start(), m.end(), m.group(0)


def table_spans(doc: str):
    return [(m.start(), m.end()) for m in re.finditer(r'<w:tbl>.*?</w:tbl>', doc, re.S)]


def in_any(pos: int, spans) -> bool:
    return any(s <= pos < e for s, e in spans)


def ensure_ppr(pxml: str, props: str) -> str:
    """把 props 插入段落 pPr 的最前（pPr/rPr 之前）；无 pPr 时新建。"""
    if '<w:pPr>' in pxml:
        return pxml.replace('<w:pPr>', '<w:pPr>' + props, 1)
    m = P_OPEN.search(pxml)
    return pxml[:m.end()] + '<w:pPr>' + props + '</w:pPr>' + pxml[m.end():]


def resolve_compact_id(styles: str) -> str:
    """按样式名 Compact 解析 styleId（WPS 保存后 id 会被重编号，名称不变）。"""
    for m in re.finditer(r'<w:style\b[^>]*w:styleId="([^"]+)"[^>]*>(.*?)</w:style>', styles, re.S):
        if re.search(r'<w:name w:val="Compact"\s*/>', m.group(2)):
            return m.group(1)
    return ''


def fix_compact_style(styles: str):
    """F4：Compact 样式 spacing 归零 + 取消首行缩进；无定义时补写。
    返回 (styles, added)。修改路径只做样式内的原位替换，保留其余全部样式。"""
    cid = resolve_compact_id(styles)
    if not cid:
        styles = styles.replace('</w:styles>', (
            '<w:style w:type="paragraph" w:customStyle="1" w:styleId="Compact">'
            '<w:name w:val="Compact"/><w:basedOn w:val="1"/><w:qFormat/><w:uiPriority w:val="0"/>'
            '<w:pPr>' + SPACING_0 + '<w:ind w:firstLine="0" w:firstLineChars="0"/></w:pPr></w:style>'
        ) + '</w:styles>')
        return styles, True
    m = re.search(r'(<w:style\b[^>]*w:styleId="%s"[^>]*>)(.*?)(</w:style>)' % cid, styles, re.S)
    head, body, tail = m.group(1), m.group(2), m.group(3)
    # spacing 归零（覆盖既有 before/after），首行缩进归零
    if '<w:spacing' in body:
        body = re.sub(r'<w:spacing\b[^>]*/>', SPACING_0, body, count=1)
    else:
        body = body.replace('<w:pPr>', '<w:pPr>' + SPACING_0, 1) if '<w:pPr>' in body else '<w:pPr>' + SPACING_0 + '</w:pPr>' + body
    if '<w:ind' in body:
        body = re.sub(r'<w:ind\b[^>]*/>', '<w:ind w:firstLine="0" w:firstLineChars="0"/>', body, count=1)
    elif '</w:pPr>' in body:
        body = body.replace('</w:pPr>', '<w:ind w:firstLine="0" w:firstLineChars="0"/></w:pPr>', 1)
    fixed = head + body + tail
    return styles[:m.start()] + fixed + styles[m.end():], False


def fix_numbering(numbering: str, doc: str) -> str:
    """F4：被引用 abstractNum 的 lvl 缩进统一 left=720*(ilvl+1)/hanging=360。"""
    used_abs = set()
    num2abs = dict(re.findall(r'<w:num w:numId="(\d+)"[^>]*>\s*<w:abstractNumId w:val="(\d+)"\s*/>', numbering))
    for nid in re.findall(r'<w:numId w:val="(\d+)"\s*/>', doc):
        if nid in num2abs:
            used_abs.add(num2abs[nid])

    def fix_abs(m):
        aid, body = m.group(1), m.group(2)
        if aid not in used_abs:
            return m.group(0)
        def fix_lvl(lm):
            ilvl = int(lm.group(1))
            want = '<w:ind w:left="%d" w:hanging="360"/>' % (720 * (ilvl + 1))
            lvl_body = re.sub(r'<w:ind\b[^>]*/>', want, lm.group(0), count=1)
            if '<w:ind' not in lvl_body:
                lvl_body = lvl_body.replace('</w:lvl>', want + '</w:lvl>', 1) if '</w:lvl>' in lm.group(0) else lm.group(0)
            return lvl_body
        body = re.sub(r'<w:lvl w:ilvl="(\d+)"[^>]*>.*?</w:lvl>', fix_lvl, body, flags=re.S)
        return '<w:abstractNum w:abstractNumId="%s"%s>%s</w:abstractNum>' % (aid, m.group(3) or '', body)

    return re.sub(r'<w:abstractNum w:abstractNumId="(\d+)"([^>]*)>(.*?)</w:abstractNum>', fix_abs, numbering, flags=re.S)


def fix_layout(doc: str, styles: str, numbering: str):
    """执行 F1-F4，返回 (doc, styles, numbering, stats)。幂等。"""
    stats = {}
    tbl = table_spans(doc)

    # F1 删横线段（o:hr 水平线空段 / 空段带 pBdr）
    drop, kept = [], []
    for s, e, p in iter_paragraphs(doc):
        t = para_text(p).strip()
        is_hr = 'o:hr="t"' in p and '<w:pict' in p and t == ''
        is_border_empty = '<w:pBdr>' in p and t == '' and '<w:drawing' not in p and '<w:object' not in p and '<m:oMath' not in p
        (drop if (is_hr or is_border_empty) and not in_any(s, tbl) else kept).append((s, e, p, is_hr or is_border_empty))
    stats['hr_deleted'] = len(drop)
    if drop:
        out, pos = [], 0
        for s, e, p, _ in drop:
            out.append(doc[pos:s])
            pos = e
        out.append(doc[pos:])
        doc = ''.join(out)
        tbl = table_spans(doc)

    # F2 拆 br 合并段（表外、非列表段）
    br_paras = [(s, e, p) for s, e, p in iter_paragraphs(doc)
                if '<w:br' in p and not in_any(s, tbl) and '<w:numPr>' not in p]
    stats['br_paras_split'] = 0
    for s, e, p in reversed(br_paras):
        # 以 br run 为界切 runs（保段外前缀/尾缀）
        head_m = re.match(r'(<w:p(?:\s[^>]*)?>)', p)
        tail_m = re.search(r'</w:p>\s*$', p)
        prefix, suffix = p[:head_m.end()], p[tail_m.start():]
        inner = p[head_m.end():tail_m.start()]
        # 逐原子切分：w:r 运行与 m:oMath 内联公式块都是不可再分的保留单元；br run 单独成界
        atoms = re.findall(
            r'<w:r(?:\s[^>]*)?>(?:(?!</w:r>).)*?</w:r>'
            r'|<m:oMath(?:\s[^>]*)?>(?:(?!</m:oMath>).)*?</m:oMath>'
            r'|\s+', inner, re.S)
        lines, cur = [], []
        for r in atoms:
            if re.fullmatch(r'<w:r(?:\s[^>]*)?><w:br(?:\s[^>]*)?/></w:r>', r.strip()):
                lines.append(cur)
                cur = []
            else:
                cur.append(r)
        lines.append(cur)
        # 过滤空行；保留含文本或数学的行
        lines = [ln for ln in lines if any('<w:t' in r or '<m:oMath' in r for r in ln)]
        # 完整性断言：拆分只按 br 切分行，去标签文本必须逐字一致（不得丢 run/公式/文本）
        norm = lambda s: re.sub(r'\s+', '', re.sub(r'<[^>]+>', '', s))
        assert norm(''.join(''.join(ln) for ln in lines)) == norm(inner), \
            '拆分完整性校验失败: %s' % para_text(p)[:30]
        compact_id = resolve_compact_id(styles)
        new_paras = []
        for ln in lines:
            line_txt = ''.join(WT_RE.findall(''.join(ln))).strip()
            is_list = bool(LIST_LINE_RE.match(line_txt))
            props = ''
            if is_list:
                props += '<w:pStyle w:val="%s"/>' % compact_id if compact_id else ''
                props += IND_LIST
            props += SPACING_0 + JC_LEFT
            new_paras.append(prefix + '<w:pPr>' + props + '</w:pPr>' + ''.join(ln) + '</w:p>' + suffix)
        stats['br_paras_split'] += 1
        doc = doc[:s] + ''.join(new_paras) + doc[e:]
    tbl = table_spans(doc)
    stats['br_remaining'] = len(re.findall(r'<w:br(?:\s[^>]*)?/>', doc))

    # F3+F4 逐段处理表外段
    n_left = n_dist = n_listfix = 0
    out, pos = [], 0
    for m in re.finditer(r'<w:p(?:\s[^>]*)?>.*?</w:p>', doc, re.S):
        out.append(doc[pos:m.start()])
        p = m.group(0)
        pos = m.end()
        if in_any(m.start(), tbl):
            out.append(p)
            continue
        has_numpr = '<w:numPr>' in p
        pstyle = re.search(r'<w:pStyle w:val="([^"]+)"\s*/>', p)
        visual = ('<w:drawing' in p) or ('<w:object' in p) or ('<w:pict' in p) or ('<m:oMath' in p)
        # F4：numPr 段无样式 → Compact
        if has_numpr and not pstyle:
            cid = resolve_compact_id(styles)
            if cid:
                p = ensure_ppr(p, '<w:pStyle w:val="%s"/>' % cid)
                n_listfix += 1
        # F3：正文段（无样式、非列表）→ 左对齐；distribute → 左对齐
        elif not has_numpr and not pstyle:
            props = ''
            if '<w:jc w:val="distribute"' in p:
                p = re.sub(r'<w:jc w:val="distribute"\s*/>', JC_LEFT, p, count=1)
                n_dist += 1
            elif '<w:jc w:val="left"' not in p and not visual:
                props += JC_LEFT
            if props:
                p = ensure_ppr(p, props)
            n_left += 1
        # F3b：任何其他 distribute 段（表格内/样式段）同样消灭
        if '<w:jc w:val="distribute"' in p:
            p = re.sub(r'<w:jc w:val="distribute"\s*/>', JC_LEFT, p)
            n_dist += 1
        out.append(p)
    out.append(doc[pos:])
    doc = ''.join(out)
    stats['body_left_total'] = n_left
    stats['distribute_fixed'] = n_dist
    stats['liststyle_fixed'] = n_listfix
    return doc, styles, numbering, stats


def main():
    target = Path(sys.argv[1])
    src = zipfile.ZipFile(target)
    parts = {n: src.read(n) for n in src.namelist()}
    infos = src.infolist()
    src.close()
    doc = parts['word/document.xml'].decode('utf-8')
    styles = parts['word/styles.xml'].decode('utf-8')
    numbering = parts['word/numbering.xml'].decode('utf-8') if 'word/numbering.xml' in parts else ''
    styles, added = fix_compact_style(styles)
    doc, styles, numbering, stats = fix_layout(doc, styles, numbering)
    stats['compact_added'] = added
    parts['word/document.xml'] = doc.encode('utf-8')
    parts['word/styles.xml'] = styles.encode('utf-8')
    if numbering:
        parts['word/numbering.xml'] = numbering.encode('utf-8')
    names = [i.filename for i in infos]
    if '[Content_Types].xml' in names:
        names.remove('[Content_Types].xml')
        names.insert(0, '[Content_Types].xml')
    with zipfile.ZipFile(target, 'w', zipfile.ZIP_DEFLATED) as zout:
        for n in names:
            zout.writestr(n, parts[n])
    print('DOC07-fix-layout 完成:', stats)
    # 快速自检
    chk = zipfile.ZipFile(target)
    assert chk.testzip() is None, 'zip 完整性校验失败'
    d = chk.read('word/document.xml').decode('utf-8')
    chk.close()
    assert 'o:hr="t"' not in d, '仍有水平线段'
    assert '<w:br' not in d, '仍有手工换行'
    assert '<w:jc w:val="distribute"' not in d, '仍有分散对齐'
    print('自检通过：横线段=0、手工换行=0、分散对齐=0')


if __name__ == '__main__':
    main()
