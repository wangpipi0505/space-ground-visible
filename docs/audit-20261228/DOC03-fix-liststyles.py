# -*- coding: utf-8 -*-
"""DOC03 第三步（修复）：WPS 保存后的列表样式补丁。

背景：pandoc 对"松散列表"（条目间有空行的列表，如 2.1/2.2 的要点列表）的条目段给 Body Text
样式；DOC03-build 的正文对齐把 pStyle 19 回落为 Normal，但 numPr 保留——这些列表段继承
Normal 的 2 字符首行缩进，与编号的悬挂缩进叠加，破坏弹点对齐。
WPS 保存后 Compact 已被重编号为 styleId 201（名称/定义不变），本脚本把
"含 <w:numPr> 且无 pStyle 的表外段落"补上 pStyle=201，恢复列表段惯例（取消首行缩进）。

运行方式：python -I -X utf8 docs/audit-20261228/DOC03-fix-liststyles.py
"""

import re
import zipfile
from pathlib import Path

BASE = Path(__file__).resolve().parents[2]
TARGET = BASE / 'docs' / '可见窗口算法说明-20261228.docx'


def main():
    src = zipfile.ZipFile(TARGET)
    parts = {n: src.read(n) for n in src.namelist()}
    infos = src.infolist()
    src.close()
    doc = parts['word/document.xml'].decode('utf-8')

    tbl_spans = [(m.start(), m.end()) for m in re.finditer(r'<w:tbl>.*?</w:tbl>', doc, re.S)]

    def in_table(pos: int) -> bool:
        return any(s <= pos < e for s, e in tbl_spans)

    fixed = []
    out, pos = [], 0
    for m in re.finditer(r'<w:p(?:\s[^>]*)?>.*?</w:p>', doc, re.S):
        out.append(doc[pos:m.start()])
        p = m.group(0)
        pos = m.end()
        if in_table(m.start()) or '<w:numPr>' not in p or '<w:pStyle' in p:
            out.append(p)
            continue
        if '<w:pPr>' in p:
            p = p.replace('<w:pPr>', '<w:pPr><w:pStyle w:val="201"/>', 1)
        else:
            mo = re.match(r'(<w:p(?:\s[^>]*)?>)', p)
            p = p[:mo.end()] + '<w:pPr><w:pStyle w:val="201"/></w:pPr>' + p[mo.end():]
        fixed.append(p)
        out.append(p)
    out.append(doc[pos:])
    doc2 = ''.join(out)
    print('补 201 样式的列表段数:', len(fixed))
    for p in fixed:
        t = ''.join(re.findall(r'<w:t(?:\s[^>]*)?>([^<]*)</w:t>', p))
        print('  -', t[:40])
    assert len(fixed) == 9, '应恰好 9 段（2.1 的 4 个 + 2.2 的 5 个松散列表项），实测 %d' % len(fixed)
    parts['word/document.xml'] = doc2.encode('utf-8')

    names = [i.filename for i in infos]
    with zipfile.ZipFile(TARGET, 'w', zipfile.ZIP_DEFLATED) as zout:
        for n in names:
            zout.writestr(n, parts[n])

    chk = zipfile.ZipFile(TARGET)
    assert chk.testzip() is None
    d = chk.read('word/document.xml').decode('utf-8')
    chk.close()
    n201 = len(re.findall(r'<w:pStyle w:val="201"\s*/>', d))
    nnum = len(re.findall(r'<w:numPr>', d))
    print('复核: pStyle 201 = %d, numPr = %d' % (n201, nnum))
    assert n201 == 60, '201 应 60（51 紧凑 + 9 松散），实测 %d' % n201
    assert nnum == 60, 'numPr 应 60，实测 %d' % nnum
    print('DOC03 列表样式修复完成')


if __name__ == '__main__':
    main()
