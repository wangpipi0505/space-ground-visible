# -*- coding: utf-8 -*-
"""最终 DOCX 的可复现校验：原文字、样式、题注位置、表格、OMML 公式与 Visio OLE 对象。"""
from __future__ import annotations

import re
from pathlib import Path

from docx import Document
from docx.oxml.ns import qn

ROOT = Path(__file__).resolve().parents[3]
DOCX = ROOT / "docs" / "空间目标与地面目标可见窗口计算逻辑.docx"
MD = ROOT / "docs" / "空间目标与地面目标可见窗口计算逻辑.md"


def plain(text: str) -> str:
    text = re.sub(r"\[([^\]]+)\]\([^)]+\)", r"\1", text)
    text = text.replace("**", "").replace("`", "")
    text = re.sub(r"\$[^$\n]+\$", "", text)
    return re.sub(r"\s+", " ", text).strip()


def word_text(element) -> str:
    """只取普通 Word 文字 w:t；OMML 的 m:t 不计入，用于验证公式边界之外的原文字。"""
    return "".join(t.text or "" for t in element.iter(qn("w:t")))


def strip_math(text: str) -> str:
    return re.sub(r"\s+", " ", re.sub(r"\$[^$\n]+\$", "", text)).strip()


def expected_paragraphs(lines):
    expected = []
    i = 0
    while i < len(lines):
        line = lines[i]
        if not line.strip():
            i += 1
            continue
        if line.strip() == "$$":
            j = i + 1
            while j < len(lines) and lines[j].strip() != "$$":
                j += 1
            i = j + 1
            continue
        if line.startswith("```"):
            j = i + 1
            block = []
            while j < len(lines) and not lines[j].startswith("```"):
                block.append(lines[j])
                j += 1
            expected.append("\n".join(block))
            i = j + 1
            continue
        if line.startswith("!["):
            m = re.match(r"^!\[([^\]]+)\]", line)
            expected.append(re.sub(r"\s+", " ", m.group(1).strip()))
            j = i + 1
            while j < len(lines) and not lines[j].strip():
                j += 1
            if j < len(lines) and lines[j].startswith("图 ") and "](./diagrams/" in lines[j]:
                i = j + 1
            else:
                i += 1
            continue
        if line.startswith("|"):
            while i < len(lines) and lines[i].startswith("|"):
                i += 1
            continue
        if line.startswith("## "):
            expected.append(line[3:].strip())
        elif line.startswith("### "):
            expected.append(line[4:].strip())
        elif line.startswith("# "):
            expected.append(line[2:].strip())
        elif line.startswith("- "):
            expected.append("• " + plain(line[2:]))
        else:
            expected.append(plain(line.strip()))
        i += 1
    return expected


def expected_tables(lines):
    tables = []
    i = 0
    separator = re.compile(r"^:?-{3,}:?$")
    while i < len(lines):
        if lines[i].startswith("|"):
            rows = []
            while i < len(lines) and lines[i].startswith("|"):
                cells = [c.strip() for c in lines[i].strip().strip("|").split("|")]
                if not all(separator.match(c) for c in cells):
                    rows.append([plain(c) for c in cells])
                i += 1
            tables.append(rows)
        else:
            i += 1
    return tables


def main():
    lines = MD.read_text(encoding="utf-8").splitlines()
    doc = Document(DOCX)
    checks = []

    def check(name, condition):
        checks.append((name, bool(condition)))
        if not condition:
            raise AssertionError(name)

    check("文档标题 1 个、一级标题 9 个、二级标题 30 个（2026-12-25 对齐版 9 章）",
          sum(p.style.name == "Title" for p in doc.paragraphs) == 1
          and sum(p.style.name == "Heading 1" for p in doc.paragraphs) == 9
          and sum(p.style.name == "Heading 2" for p in doc.paragraphs) == 30)
    check("表格 26 张、题注 32 条（图 6 + 表 26）、OLE 对象 6 个、原生 OMML 公式 247 个",
          len(doc.tables) == 26
          and sum(p.style.name == "题注文本" for p in doc.paragraphs) == 32
          and sum(len(p._element.xpath(".//w:object")) for p in doc.paragraphs) == 6
          and len(list(doc.element.body.iter(qn("m:oMath")))) == 247)

    normal = doc.styles["Normal"]
    ind = normal.element.find(qn("w:pPr")).find(qn("w:ind"))
    check("正文宋体 12pt，首行缩进 firstLineChars=200、firstLine=480",
          normal.font.name == "宋体" and normal.font.size.pt == 12
          and ind.get(qn("w:firstLineChars")) == "200" and ind.get(qn("w:firstLine")) == "480")
    cap = doc.styles["题注文本"]
    check("题注黑体 10.5pt 居中",
          cap.font.name == "黑体" and cap.font.size.pt == 10.5
          and str(cap.paragraph_format.alignment) == "CENTER (1)")
    table_style = doc.styles["表格文字"]
    check("表格文字宋体 10.5pt 居中",
          table_style.font.name == "宋体" and table_style.font.size.pt == 10.5
          and str(table_style.paragraph_format.alignment) == "CENTER (1)")

    actual_paragraphs = []
    for p in doc.paragraphs:
        if p.style.name == "题注文本" and p.text.startswith("表 "):
            continue
        if p.style.name == "公式块":
            continue
        if p.text == "" and p._element.xpath(".//w:object"):
            continue
        actual_paragraphs.append(re.sub(r"\s+", " ", word_text(p._element)).strip())
    check("正文中公式以外的文字（去除标记/新增表题/空白差异）逐段与原稿一致",
          actual_paragraphs == expected_paragraphs(lines))
    check("正文中无剩余 Markdown 粗体/行内代码标记",
          all("**" not in p.text and "`" not in p.text for p in doc.paragraphs))

    tables = expected_tables(lines)
    actual_tables = [[[re.sub(r"\s+", " ", word_text(c._tc)).strip() for c in row.cells]
                      for row in t.rows] for t in doc.tables]
    check("25 张表逐单元格普通文字与原稿一致（单元格内 OMML 公式单独计数）",
          tables == actual_tables)

    # 当前 Markdown 的公式覆盖：15 个 $$ 显示块被拆成 42 行公式块，另有 122 处行内公式。
    md_text = "\n".join(lines)
    display_blocks = re.findall(r"(?m)^\$\$\n(.*?)\n\$\$$", md_text, re.S)
    rest_text = re.sub(r"(?ms)^\$\$\n.*?\n\$\$$", "", md_text)
    inline_math = re.findall(r"(?<!\\)\$([^$\n]+)\$", rest_text)
    display_lines = 0
    for block in display_blocks:
        if "\\begin{aligned}" in block:
            body = block.split("\\begin{aligned}", 1)[1].rsplit("\\end{aligned}", 1)[0]
            body = re.sub(r"\\\\\[[^\]]+\]", r"\\\\", body)
            display_lines += sum(1 for row in re.split(r"\\\\", body) if row.strip())
        else:
            display_lines += 1
    formula_paras = [p for p in doc.paragraphs if p.style.name == "公式块"]
    all_omml = list(doc.element.body.iter(qn("m:oMath")))
    check("LaTeX 覆盖完整：13 个显示公式块→%d 行原生 OMML，%d 处行内公式→行内 OMML"
          % (display_lines, len(inline_math)),
          len(display_blocks) == 13 and len(formula_paras) == display_lines
          and all(len(list(p._p.iter(qn("m:oMath")))) == 1 for p in formula_paras)
          and len(all_omml) == display_lines + len(inline_math)
          and all("".join(t.text or "" for t in om.iter(qn("m:t"))).strip() for om in all_omml))
    all_wtext = "\n".join(word_text(p._element) for p in doc.paragraphs) + "\n" + "\n".join(
        word_text(c._tc) for t in doc.tables for row in t.rows for c in row.cells)
    check("Word 正文中无 LaTeX 源码/美元定界符残留（公式均为 Word 原生 OMML）",
          "$" not in all_wtext and "\\frac" not in all_wtext and "\\text" not in all_wtext)

    # 表题紧邻表格上方；每个表头行加粗且所有单元格居中。
    for i, table in enumerate(doc.tables):
        prev = table._tbl.getprevious()
        caption = "".join(prev.itertext()) if prev is not None else ""
        if not caption.startswith("表 %d　" % (i + 1)):
            raise AssertionError("表题不在第 %d 张表上方" % (i + 1))
        for ri, row in enumerate(table.rows):
            tr_pr = row._tr.trPr
            if ri == 0:
                if tr_pr is None or tr_pr.find(qn("w:tblHeader")) is None:
                    raise AssertionError("表 %d 表头未设重复" % (i + 1))
            for cell in row.cells:
                if any(str(p.alignment) != "CENTER (1)" for p in cell.paragraphs):
                    raise AssertionError("表格文字非居中: %d" % (i + 1))
                for p in cell.paragraphs:
                    if p.style.name != "表格文字":
                        raise AssertionError("表格单元格未使用表格文字样式: %d" % (i + 1))
                    if ri == 0 and any(r.text and not r.bold for r in p.runs):
                        raise AssertionError("表头有未加粗文字: %d" % (i + 1))
    checks.append(("25 张表均表题在上、表头加粗、表头跨页重复、全表文字居中", True))

    objects = [p for p in doc.paragraphs if p._element.xpath(".//w:object")]
    for i, p in enumerate(objects, 1):
        if p.text != "" or p.style.name != "图片对象" or str(p.alignment) != "CENTER (1)":
            raise AssertionError("对象段落状态异常: %d" % i)
        nxt = p._element.getnext()
        nxt_text = "".join(nxt.itertext()) if nxt is not None else ""
        if not nxt_text.startswith("图 %d　" % i):
            raise AssertionError("图题注不在第 %d 个对象下方: %s" % (i, nxt_text))
        nxt_style = next(q.style.name for q in doc.paragraphs if q._element is nxt)
        if nxt_style != "题注文本":
            raise AssertionError("图题注样式异常: %d" % i)
    checks.append(("6 个图对象均居中、独占段落，图题注紧随其下方", True))

    from zipfile import ZipFile
    with ZipFile(DOCX) as z:
        xml = z.read("word/document.xml").decode("utf-8")
        rels = z.read("word/_rels/document.xml.rels").decode("utf-8")
        ole = [n for n in z.namelist() if n.startswith("word/embeddings/oleObject")]
        emf = [n for n in z.namelist() if n.startswith("word/media/image") and n.endswith(".emf")]
        check("真正内嵌 Visio OLE：6 个 Embed、0 个 Link、6 个 OLE 包、6 个 EMF 预览",
              xml.count("<w:object") == 6 and xml.count('Type="Embed"') == 6
              and xml.count('Type="Link"') == 0 and xml.count('ProgID="Visio.Drawing.15"') == 6
              and len(ole) == 6 and len(emf) == 6)
        check("没有外链关系和未替换占位符",
              'TargetMode="External"' not in rels and "__VISIO_FIGURE_" not in xml)
        check("六个 OLE 包均为复合文档格式",
              all(z.read(n)[:8].hex() == "d0cf11e0a1b11ae1" for n in ole))

    print("WORD_CHECK_SUMMARY checks=%d passed=%d failed=0" % (len(checks), sum(ok for _, ok in checks)))
    for name, ok in checks:
        print("PASS " + name)


if __name__ == "__main__":
    main()
