# -*- coding: utf-8 -*-
"""把正式版 Markdown 排成 Word，供后续嵌入 Visio OLE 对象和最终导出 PDF。

本脚本只生成带六个 OLE 占位段落的 DOCX 草稿，不改 Markdown 原文。
版式：A4；正文宋体小四、首行缩进 2 字符；表内宋体五号居中、表头加粗；
图表题注黑体五号居中；表题注在表上、图题注在对象下（图题注由本脚本写入，
OLE 对象由随后运行的 embed_visio_objects.ps1 替换占位段落）。
"""

from __future__ import annotations

import json
import re
import sys
from pathlib import Path

from docx import Document
from docx.enum.style import WD_STYLE_TYPE
from docx.enum.table import WD_CELL_VERTICAL_ALIGNMENT, WD_TABLE_ALIGNMENT
from docx.enum.text import WD_ALIGN_PARAGRAPH, WD_BREAK, WD_LINE_SPACING
from docx.oxml import OxmlElement, parse_xml
from docx.oxml.ns import qn
from docx.shared import Cm, Pt, RGBColor

ROOT = Path(__file__).resolve().parents[3]
SOURCE = ROOT / "docs" / "空间目标与地面目标可见窗口计算逻辑.md"
RUNTIME = ROOT / "verification" / "runtime" / "word-20261217"
DRAFT = RUNTIME / "window-logic-word-draft.docx"
MANIFEST = RUNTIME / "window-logic-word-figures.json"

# Markdown 中的 LaTeX 公式转成 Word 原生公式（OMML）：latex2mathml 负责 LaTeX→MathML，
# mathml2omml 负责 MathML→OMML。两个解析库仅用于本次文档转换，安装在工作区忽略目录
# tmp/latexcheck 与 tmp/mathml2omml；生成的 DOCX 不依赖它们，公式是 Word 自己的 oMath。
for _tool in ("latexcheck", "mathml2omml"):
    sys.path.insert(0, str(ROOT / "tmp" / _tool))
from latex2mathml.converter import convert as latex_to_mathml  # type: ignore  # noqa: E402
from mathml2omml import convert as mathml_to_omml  # type: ignore  # noqa: E402

M_NS = "http://schemas.openxmlformats.org/officeDocument/2006/math"

# Word 中表格要求有表题；表题只进入 Word 版式，不改 Markdown 正文。
TABLE_CAPTIONS = [
    "单时刻可见判定的地球遮挡闸门与五条件",
    "各判定项的边界语义",
    "空间口径与弹道口径的遮挡边界对照",
    "方位窗口的配置语义与判定示例",
    "对地与对空载荷的姿态窗口默认值",
    "视线角速度的惯性速度来源矩阵",
    "单时刻判定步骤与执行顺序",
    "球面三态地影判定分段表",
    "空间目标轨道输入与外推方式",
    "虚构双星弧段起止与成因",
    "虚构双星单点判定代入结果",
    "虚构双星候选偏移与累计时长比较",
    "地面目标观测星轨道模型",
    "地面目标飞行阶段与载荷允许矩阵",
    "示例弹道默认载荷的搜索结果",
    "示例弹道最优候选的可见弧段",
    "示例弹道边界采样点复算",
    "示例弹道原始窗口与阶段约束窗口对照",
    "地面站卫星光照要求",
    "单星单站不限光照（ANY）的窗口",
    "单星单站本影要求（SHADOW）的窗口",
    "空间目标、地面目标与地面站计算差异对照",
    "与需求文档的差异对照",
    "轨道外推档位现状",
    "HPOP 力模型通用默认值",
    "轨道外推档位效率评估实测",
]

FIGURES = [
    {"token": "__VISIO_FIGURE_1__", "number": 1, "page": 1,
     "alt": "图 1　可见窗口计算算法总体流程", "file": "visible-window-algorithm-flow-overview.png"},
    {"token": "__VISIO_FIGURE_2__", "number": 2, "page": 2,
     "alt": "图 2　标准载荷单时刻可见判定流程", "file": "visible-window-algorithm-flow-single-sample.png"},
    {"token": "__VISIO_FIGURE_3__", "number": 3, "page": 3,
     "alt": "图 3　标准对空载荷观测流程", "file": "visible-window-algorithm-flow-air-payload.png"},
    {"token": "__VISIO_FIGURE_4__", "number": 4, "page": 4,
     "alt": "图 4　标准对地载荷观测流程", "file": "visible-window-algorithm-flow-ground-payload.png"},
    {"token": "__VISIO_FIGURE_5__", "number": 5, "page": 5,
     "alt": "图 5　地面目标阶段约束窗口流程", "file": "visible-window-algorithm-flow-target-phase.png"},
    {"token": "__VISIO_FIGURE_6__", "number": 6, "page": 6,
     "alt": "图 6　地面站下传窗口算法流程", "file": "visible-window-algorithm-flow-ground-station.png"},
]

BODY_FONT = "宋体"
HEADING_FONT = "黑体"
# 宋体的西文/数字与汉字都按固定宽度显示，适合保留等宽文本的列对齐，也能避免
# WPS/LibreOffice 缺少 Consolas 时回退导致多列错位。代码块字号另行设为 9.5 pt。
CODE_FONT = "宋体"
INK = RGBColor(0, 0, 0)

# 每张表按各列内容长度指定版心内列宽（厘米），合计约 15.8 cm。
# 这避免 python-docx 默认等宽列让“短序号列”和“长说明列”一样宽、继而产生大量拆字换行。
TABLE_WIDTHS_CM = [
    [1.4, 4.2, 5.2, 5.0],
    [2.6, 6.6, 6.6],
    [1.6, 5.6, 1.9, 2.0, 2.1, 2.6],
    [2.2, 3.4, 10.2],
    [2.4, 2.5, 2.6, 8.3],
    [4.4, 11.4],
    [1.2, 3.6, 2.4, 8.6],
    [2.4, 6.2, 7.2],
    [2.2, 6.8, 6.8],
    [2.0, 2.6, 2.6, 1.7, 6.9],
    [2.2, 5.0, 4.3, 4.3],
    [1.8, 3.0, 2.5, 1.8, 4.9, 1.8],
    [2.6, 8.6, 4.6],
    [1.5, 2.4, 3.6, 2.7, 2.7, 2.9],
    [2.4, 4.6, 2.0, 4.1, 2.7],
    [2.0, 3.6, 5.1, 2.3, 2.6],
    [1.7, 2.0, 1.9, 1.9, 1.9, 1.9, 1.5, 1.5, 1.5],
    [2.6, 6.5, 6.7],
    [2.1, 13.7],
    [1.0, 2.4, 2.4, 1.6, 1.8, 1.8, 4.8],
    [1.0, 2.4, 2.4, 1.6, 1.8, 1.8, 4.8],
    [2.2, 3.2, 6.2, 4.2],
    [1.0, 3.0, 5.6, 6.2],
    [1.6, 2.4, 2.4, 9.4],
    [3.6, 2.6, 9.6],
    [4.2, 4.6, 3.4, 3.6],

]


def set_rfonts(rpr, latin: str, east_asia: str) -> None:
    """明确设置西文与东亚字体，并清除模板中优先级更高的主题字体属性。"""
    rfonts = rpr.find(qn("w:rFonts"))
    if rfonts is None:
        rfonts = OxmlElement("w:rFonts")
        rpr.insert(0, rfonts)
    for attr in ("asciiTheme", "hAnsiTheme", "eastAsiaTheme", "cstheme"):
        rfonts.attrib.pop(qn("w:" + attr), None)
    for attr in ("ascii", "hAnsi", "cs"):
        rfonts.set(qn("w:" + attr), latin)
    rfonts.set(qn("w:eastAsia"), east_asia)


def set_style_font(style, latin: str, east_asia: str, size_pt: float,
                   bold: bool = False, color: RGBColor = INK) -> None:
    style.font.name = latin
    style.font.size = Pt(size_pt)
    style.font.bold = bold
    style.font.italic = False
    style.font.color.rgb = color
    rpr = style.element.get_or_add_rPr()
    set_rfonts(rpr, latin, east_asia)
    # 有些内置样式带主题色，显式覆盖为纯黑，避免主题重新着色。
    color_el = rpr.find(qn("w:color"))
    if color_el is not None:
        for attr in ("themeColor", "themeShade", "themeTint"):
            color_el.attrib.pop(qn("w:" + attr), None)
    # 同时写入西文复杂脚本字号，Word/WPS 显示一致。
    for tag in ("w:sz", "w:szCs"):
        element = rpr.find(qn(tag))
        if element is None:
            element = OxmlElement(tag)
            rpr.append(element)
        element.set(qn("w:val"), str(int(round(size_pt * 2))))


def set_first_line_chars(style, chars: int) -> None:
    """设置首行缩进字符数；同时保留磅制值供 LibreOffice/WPS 回退读取。"""
    ppr = style.element.get_or_add_pPr()
    ind = ppr.find(qn("w:ind"))
    if ind is None:
        ind = OxmlElement("w:ind")
        ppr.append(ind)
    if chars:
        ind.set(qn("w:firstLineChars"), str(chars))
        # 12 pt 正文每字符 240 twips；firstLineChars=200 对应 2 字符即 480 twips。
        ind.set(qn("w:firstLine"), str((chars // 100) * 240))
    else:
        ind.set(qn("w:firstLineChars"), "0")
        ind.set(qn("w:firstLine"), "0")


def configure_styles(doc: Document):
    # 正文及列表继承 Normal：宋体小四，首行缩进 2 字符，1.5 倍行距。
    normal = doc.styles["Normal"]
    set_style_font(normal, BODY_FONT, BODY_FONT, 12.0, False)
    pf = normal.paragraph_format
    pf.line_spacing_rule = WD_LINE_SPACING.ONE_POINT_FIVE
    pf.space_before = Pt(0)
    pf.space_after = Pt(0)
    pf.first_line_indent = Pt(24)
    pf.alignment = WD_ALIGN_PARAGRAPH.JUSTIFY
    pf.widow_control = True
    set_first_line_chars(normal, 200)

    # 文档标题（不是 Markdown 的章编号；章编号保留在各级标题文字中）。
    title = doc.styles["Title"]
    # 22 pt 会让 22 字标题在 A4 纵向版心折成“逻辑”孤行；18 pt 可完整单行且仍是正式标题。
    set_style_font(title, HEADING_FONT, HEADING_FONT, 18.0, True)
    ppr = title.element.get_or_add_pPr()
    for child in list(ppr):
        if child.tag == qn("w:pBdr"):
            ppr.remove(child)
    title.paragraph_format.alignment = WD_ALIGN_PARAGRAPH.CENTER
    title.paragraph_format.space_before = Pt(0)
    title.paragraph_format.space_after = Pt(18)
    title.paragraph_format.line_spacing = 1.2
    title.paragraph_format.first_line_indent = Pt(0)
    title.paragraph_format.keep_with_next = True
    set_first_line_chars(title, 0)

    # 一级章标题：数字层级保留原 Markdown 文本（1、2、3……）。
    h1 = doc.styles["Heading 1"]
    set_style_font(h1, HEADING_FONT, HEADING_FONT, 16.0, True)
    h1.paragraph_format.alignment = WD_ALIGN_PARAGRAPH.LEFT
    h1.paragraph_format.space_before = Pt(18)
    h1.paragraph_format.space_after = Pt(10)
    h1.paragraph_format.line_spacing = 1.15
    h1.paragraph_format.first_line_indent = Pt(0)
    h1.paragraph_format.keep_with_next = True
    set_first_line_chars(h1, 0)

    # 二级节标题（如 2.1、4.5）：保留原编号，不重复编号。
    h2 = doc.styles["Heading 2"]
    set_style_font(h2, HEADING_FONT, HEADING_FONT, 14.0, True)
    h2.paragraph_format.alignment = WD_ALIGN_PARAGRAPH.LEFT
    h2.paragraph_format.space_before = Pt(12)
    h2.paragraph_format.space_after = Pt(6)
    h2.paragraph_format.line_spacing = 1.15
    h2.paragraph_format.first_line_indent = Pt(0)
    h2.paragraph_format.keep_with_next = True
    set_first_line_chars(h2, 0)

    caption = doc.styles.add_style("题注文本", WD_STYLE_TYPE.PARAGRAPH)
    caption.base_style = normal
    caption.quick_style = True
    set_style_font(caption, HEADING_FONT, HEADING_FONT, 10.5, False)
    cp = caption.paragraph_format
    cp.alignment = WD_ALIGN_PARAGRAPH.CENTER
    cp.first_line_indent = Pt(0)
    cp.space_before = Pt(3)
    cp.space_after = Pt(5)
    cp.line_spacing = 1.0
    cp.keep_together = True
    set_first_line_chars(caption, 0)

    figure_box = doc.styles.add_style("图片对象", WD_STYLE_TYPE.PARAGRAPH)
    figure_box.base_style = normal
    figure_box.quick_style = True
    set_style_font(figure_box, BODY_FONT, BODY_FONT, 12.0, False)
    fp = figure_box.paragraph_format
    fp.alignment = WD_ALIGN_PARAGRAPH.CENTER
    fp.first_line_indent = Pt(0)
    fp.space_before = Pt(8)
    fp.space_after = Pt(3)
    fp.line_spacing = 1.0
    fp.keep_together = True
    fp.keep_with_next = True
    set_first_line_chars(figure_box, 0)

    code = doc.styles.add_style("代码块", WD_STYLE_TYPE.PARAGRAPH)
    code.base_style = normal
    code.quick_style = True
    set_style_font(code, CODE_FONT, BODY_FONT, 9.5, False)
    cp2 = code.paragraph_format
    cp2.alignment = WD_ALIGN_PARAGRAPH.LEFT
    cp2.first_line_indent = Pt(0)
    cp2.left_indent = Cm(0.18)
    cp2.right_indent = Cm(0.1)
    cp2.space_before = Pt(4)
    cp2.space_after = Pt(4)
    cp2.line_spacing = 1.0
    cp2.keep_together = True
    set_first_line_chars(code, 0)
    # 浅灰底纹，和正文区分，同时保持黑白打印友好。
    ppr2 = code.element.get_or_add_pPr()
    shd = OxmlElement("w:shd")
    shd.set(qn("w:val"), "clear")
    shd.set(qn("w:color"), "auto")
    shd.set(qn("w:fill"), "F2F4F7")
    ppr2.append(shd)

    table_text = doc.styles.add_style("表格文字", WD_STYLE_TYPE.PARAGRAPH)
    table_text.base_style = normal
    table_text.quick_style = True
    set_style_font(table_text, BODY_FONT, BODY_FONT, 10.5, False)
    tp = table_text.paragraph_format
    tp.alignment = WD_ALIGN_PARAGRAPH.CENTER
    tp.first_line_indent = Pt(0)
    tp.space_before = Pt(0)
    tp.space_after = Pt(0)
    tp.line_spacing = 1.0
    tp.keep_together = False
    set_first_line_chars(table_text, 0)

    formula = doc.styles.add_style("公式块", WD_STYLE_TYPE.PARAGRAPH)
    formula.base_style = normal
    formula.quick_style = True
    set_style_font(formula, "Cambria Math", BODY_FONT, 12.0, False)
    ff = formula.paragraph_format
    ff.alignment = WD_ALIGN_PARAGRAPH.CENTER
    ff.first_line_indent = Pt(0)
    ff.left_indent = Pt(0)
    ff.right_indent = Pt(0)
    ff.space_before = Pt(4)
    ff.space_after = Pt(4)
    ff.line_spacing = 1.0
    ff.keep_together = True
    set_first_line_chars(formula, 0)


def _adapt_aligned(latex: str) -> str:
    """把 Markdown 里的 amsmath aligned 适配成 latex2mathml 支持的 array。"""
    if "\\begin{aligned}" not in latex:
        return latex
    body = latex.split("\\begin{aligned}", 1)[1].rsplit("\\end{aligned}", 1)[0]
    # latex2mathml 会把 array 行尾的可选间距 \\[4pt] 当成字面量 "[4pt]"；丢弃该间距。
    body = re.sub(r"\\\\\[\d+(?:\.\d+)?pt\]", r"\\\\", body)
    has_annotation = any("&&" in line for line in body.splitlines() if line.strip())
    if has_annotation:
        body = body.replace("&&", "&").replace("&=", "& =")
        spec = "rll"
    else:
        body = body.replace("&=", "& =")
        spec = "rl"
    return "\\begin{array}{" + spec + "}" + body + "\\end{array}"


def latex_to_omml(latex: str):
    """LaTeX → MathML → Word 原生 OMML（m:oMath）。"""
    mathml = latex_to_mathml(_adapt_aligned(latex))
    omml = mathml_to_omml(mathml)
    if not omml.startswith("<m:oMath"):
        raise ValueError("MathML→OMML 输出不是 m:oMath")
    omml = omml.replace("<m:oMath>", '<m:oMath xmlns:m="%s">' % M_NS, 1)
    return parse_xml(omml)


def display_math_lines(latex: str):
    """把 aligned 多行公式拆成逐行表达式，Word 中按行居中排放。

    WPS/Word 的 OMML 表格列宽策略与 MathJax 的 & 对齐不完全一致，直接用 m:m
    矩阵会让等号列忽左忽右。逐行居中更接近论文里多行公式的常见排法，也能避免
    注释列把公式本体挤压变形。
    """
    if "\\begin{aligned}" not in latex:
        return [latex]
    body = latex.split("\\begin{aligned}", 1)[1].rsplit("\\end{aligned}", 1)[0]
    body = re.sub(r"\\\\\[\d+(?:\.\d+)?pt\]", r"\\\\", body)
    rows = [row.strip() for row in re.split(r"\\\\", body) if row.strip()]
    lines = []
    for row in rows:
        if "&&" in row:
            main, annotation = row.split("&&", 1)
            # WPS 不渲染 OMML 里由 \qquad 生成的 mspace；用全角空格 \text{　　}
            # 保持公式与右侧中文注释之间的可见间隔。
            row = main.replace("&", " ").strip() + "\\text{　　}" + annotation.strip()
        else:
            row = row.replace("&", "")
        lines.append(row)
    return lines


def add_inline_runs(paragraph, text: str, bold: bool = False) -> None:
    """解析 **加粗**、`行内代码`、行内 $LaTeX$ 和 [文本](链接)。

    公式直接写入 Word 原生 OMML，而不是把 LaTeX 源码作为普通文字打印。
    """
    token_re = re.compile(r"(\*\*.*?\*\*|\$[^$\n]+\$|`[^`]*`|\[[^\]]+\]\([^)]+\))")
    position = 0
    for match in token_re.finditer(text):
        if match.start() > position:
            run = paragraph.add_run(text[position:match.start()])
            if bold:
                run.bold = True
        token = match.group(1)
        if token.startswith("**") and token.endswith("**"):
            add_inline_runs(paragraph, token[2:-2], bold=True)
        elif token.startswith("$") and token.endswith("$"):
            paragraph._p.append(latex_to_omml(token[1:-1]))
        elif token.startswith("`") and token.endswith("`"):
            inner = token[1:-1]
            run = paragraph.add_run(inner)
            rpr = run._element.get_or_add_rPr()
            set_rfonts(rpr, CODE_FONT, BODY_FONT)
            if bold:
                run.bold = True
        else:
            link_match = re.match(r"\[([^\]]+)\]\(([^)]+)\)", token)
            if link_match:
                # 正文中的链接保留可见文字；图题注中的源文件提示不进入 Word 题注。
                run = paragraph.add_run(link_match.group(1))
                if bold:
                    run.bold = True
        position = match.end()
    if position < len(text):
        run = paragraph.add_run(text[position:])
        if bold:
            run.bold = True


def add_code_block(doc: Document, lines):
    p = doc.add_paragraph(style="代码块")
    for index, line in enumerate(lines):
        run = p.add_run(line)
        # 明确保留连续空格；OOXML 默认仅在必要时保留首尾空格。
        t = run._element.find(qn("w:t"))
        if t is not None:
            t.set(qn("xml:space"), "preserve")
        if index < len(lines) - 1:
            run.add_break(WD_BREAK.LINE)


def shade_cell(cell, fill: str) -> None:
    tc_pr = cell._tc.get_or_add_tcPr()
    shd = OxmlElement("w:shd")
    shd.set(qn("w:val"), "clear")
    shd.set(qn("w:color"), "auto")
    shd.set(qn("w:fill"), fill)
    tc_pr.append(shd)


def add_table(doc: Document, rows, table_number: int) -> None:
    if table_number < 1 or table_number > len(TABLE_CAPTIONS):
        raise ValueError("表题数量与表格数量不匹配")
    cap = doc.add_paragraph("表 %d　%s" % (table_number, TABLE_CAPTIONS[table_number - 1]), style="题注文本")
    cap.paragraph_format.keep_with_next = True
    cap.paragraph_format.space_before = Pt(8)
    cap.paragraph_format.space_after = Pt(3)
    if table_number == 22:
        # 第 19 张表紧接章标题；略收紧章题/表题的段前后距，整表同页。
        cap.paragraph_format.space_before = Pt(3)
        cap.paragraph_format.space_after = Pt(1)

    header, body = rows[0], rows[1:]
    cols = len(header)
    table = doc.add_table(rows=len(body) + 1, cols=cols)
    table.style = "Table Grid"
    table.alignment = WD_TABLE_ALIGNMENT.CENTER
    table.autofit = False
    # 表宽占版心 100%，防止个别表因自动宽度溢出右边界。
    tbl_pr = table._tbl.tblPr
    tbl_w = tbl_pr.find(qn("w:tblW"))
    if tbl_w is None:
        tbl_w = OxmlElement("w:tblW")
        tbl_pr.append(tbl_w)
    tbl_w.set(qn("w:w"), "5000")
    tbl_w.set(qn("w:type"), "pct")
    widths = TABLE_WIDTHS_CM[table_number - 1]
    if len(widths) != cols:
        raise ValueError("第 %d 张表的列宽数量不符" % table_number)
    # 紧凑的单元格内边距，五号字长表也能保住连续数字不拆行。
    tbl_mar = OxmlElement("w:tblCellMar")
    vertical_pad = "0" if table_number == 22 else "20"
    horizontal_pad = "0" if table_number == 17 else "30"
    for side, value in (("top", vertical_pad), ("left", horizontal_pad), ("bottom", vertical_pad), ("right", horizontal_pad)):
        node = OxmlElement("w:" + side)
        node.set(qn("w:w"), value)
        node.set(qn("w:type"), "dxa")
        tbl_mar.append(node)
    tbl_pr.append(tbl_mar)
    for c_idx, width_cm in enumerate(widths):
        table.columns[c_idx].width = Cm(width_cm)
        for cell in table.columns[c_idx].cells:
            cell.width = Cm(width_cm)

    for r_idx in range(len(body) + 1):
        values = header if r_idx == 0 else body[r_idx - 1]
        if len(values) != cols:
            raise ValueError("第 %d 张表的列数不一致" % table_number)
        row = table.rows[r_idx]
        tr_pr = row._tr.get_or_add_trPr()
        cant = OxmlElement("w:cantSplit")
        tr_pr.append(cant)
        if r_idx == 0:
            header_flag = OxmlElement("w:tblHeader")
            header_flag.set(qn("w:val"), "true")
            tr_pr.append(header_flag)
        for c_idx, value in enumerate(values):
            cell = row.cells[c_idx]
            cell.vertical_alignment = WD_CELL_VERTICAL_ALIGNMENT.CENTER
            p = cell.paragraphs[0]
            p.style = doc.styles["表格文字"]
            p.alignment = WD_ALIGN_PARAGRAPH.CENTER
            p.paragraph_format.first_line_indent = Pt(0)
            p.paragraph_format.space_before = Pt(0)
            p.paragraph_format.space_after = Pt(0)
            if table_number == 22:
                p.paragraph_format.line_spacing = 0.95
            # 小表尽量整表同页，避免只剩一行跨页；第 14、19 张本身跨页，交给表头重复。
            if table_number not in (17, 22) and r_idx < len(body):
                p.paragraph_format.keep_with_next = True
            add_inline_runs(p, value)
            if r_idx == 0:
                for run in p.runs:
                    run.bold = True
                shade_cell(cell, "E8EDF3")


def parse_table(lines, start):
    raw = []
    index = start
    while index < len(lines) and lines[index].startswith("|"):
        raw.append(lines[index])
        index += 1
    rows = []
    separator = re.compile(r"^:?-{3,}:?$")
    for raw_row in raw:
        cells = [cell.strip() for cell in raw_row.strip().strip("|").split("|")]
        if cells and all(separator.match(cell) for cell in cells):
            continue
        rows.append(cells)
    if len(rows) < 2:
        raise ValueError("表格解析失败：第 %d 行" % (start + 1))
    return rows, index


def main():
    RUNTIME.mkdir(parents=True, exist_ok=True)
    lines = SOURCE.read_text(encoding="utf-8").splitlines()
    doc = Document()
    section = doc.sections[0]
    section.page_width = Cm(21.0)
    section.page_height = Cm(29.7)
    section.top_margin = Cm(2.54)
    section.bottom_margin = Cm(2.54)
    section.left_margin = Cm(2.6)
    section.right_margin = Cm(2.6)
    section.header_distance = Cm(1.5)
    section.footer_distance = Cm(1.75)
    configure_styles(doc)
    doc.core_properties.title = "空间目标、地面目标与地面站的可见窗口计算逻辑"
    doc.core_properties.subject = "可见窗口计算逻辑"
    doc.core_properties.author = "space-ground-visible"
    doc.core_properties.comments = "由正式版 Markdown 排版生成；六幅流程图为 Visio 嵌入对象。"

    i = 0
    table_no = 0
    figure_no = 0
    display_math_no = 0
    display_formula_lines = 0
    seen_title = False
    while i < len(lines):
        line = lines[i]
        if not line.strip():
            i += 1
            continue
        if line.strip() == "$$":
            j = i + 1
            block = []
            while j < len(lines) and lines[j].strip() != "$$":
                block.append(lines[j])
                j += 1
            if j >= len(lines):
                raise ValueError("公式块未闭合：第 %d 行" % (i + 1))
            formula_lines = display_math_lines("\n".join(block))
            display_formula_lines += len(formula_lines)
            for line_no, formula_line in enumerate(formula_lines):
                p = doc.add_paragraph(style="公式块")
                p.alignment = WD_ALIGN_PARAGRAPH.CENTER
                # 多行公式拆成同块相邻段落：每行分别居中，块首尾保留原公式段前后距。
                p.paragraph_format.space_before = Pt(4 if line_no == 0 else 0)
                p.paragraph_format.space_after = Pt(4 if line_no == len(formula_lines) - 1 else 0)
                p.paragraph_format.keep_with_next = line_no < len(formula_lines) - 1
                p._p.append(latex_to_omml(formula_line))
            display_math_no += 1
            i = j + 1
            continue
        if line.startswith("```"):
            j = i + 1
            block = []
            while j < len(lines) and not lines[j].startswith("```"):
                block.append(lines[j])
                j += 1
            if j >= len(lines):
                raise ValueError("代码围栏未闭合：第 %d 行" % (i + 1))
            add_code_block(doc, block)
            i = j + 1
            continue
        if line.startswith("# "):
            doc.add_paragraph(line[2:].strip(), style="Title")
            seen_title = True
            i += 1
            continue
        if line.startswith("## "):
            heading = doc.add_paragraph(line[3:].strip(), style="Heading 1")
            # 第 6 章只有一张大表，略收紧章前距和表注前后距，使表尾不单独落一页。
            if line.startswith("## 7 "):
                heading.paragraph_format.space_before = Pt(6)
                heading.paragraph_format.space_after = Pt(2)
            i += 1
            continue
        if line.startswith("### "):
            doc.add_paragraph(line[4:].strip(), style="Heading 2")
            i += 1
            continue
        if line.startswith("|"):
            rows, end = parse_table(lines, i)
            table_no += 1
            add_table(doc, rows, table_no)
            i = end
            continue
        image_match = re.match(r"^!\[([^\]]+)\]\(([^)]+)\)\s*$", line)
        if image_match:
            alt = image_match.group(1).strip()
            figure_no += 1
            if figure_no > len(FIGURES):
                raise ValueError("图片数量超过预设")
            expected = FIGURES[figure_no - 1]
            if alt != expected["alt"]:
                raise ValueError("图片题注与顺序不符：%s != %s" % (alt, expected["alt"]))
            p = doc.add_paragraph(expected["token"], style="图片对象")
            p.alignment = WD_ALIGN_PARAGRAPH.CENTER
            # 原 Markdown 紧随图片的“图 N……（Visio 源文件链接）”仅用于 Markdown 预览。
            # Word 中题注由图片对象下方的独立“题注”段落承担，不带内部链接。
            cap = doc.add_paragraph(alt, style="题注文本")
            cap.paragraph_format.keep_with_next = False
            j = i + 1
            while j < len(lines) and not lines[j].strip():
                j += 1
            if j < len(lines) and lines[j].startswith("图 ") and "](./diagrams/" in lines[j]:
                i = j + 1
            else:
                i += 1
            continue
        if line.startswith("- "):
            p = doc.add_paragraph(style="Normal")
            p.paragraph_format.keep_together = True
            prefix = p.add_run("• ")
            add_inline_runs(p, line[2:])
            i += 1
            continue
        ordered = re.match(r"^(\d+\.)\s(.*)$", line)
        if ordered:
            p = doc.add_paragraph(style="Normal")
            p.paragraph_format.keep_together = True
            prefix = p.add_run(ordered.group(1) + " ")
            add_inline_runs(p, ordered.group(2))
            i += 1
            continue
        if line.strip() == "---":
            i += 1
            continue
        # 普通正文段落；保留 Markdown 的加粗和行内代码含义。
        p = doc.add_paragraph(style="Normal")
        # 【公式定义】【实算中间量】等标签与紧随其后的公式/数据块同页。
        if line.startswith("【") and line.rstrip().endswith("】"):
            p.paragraph_format.keep_with_next = True
        # 算例的“输入。”标签与紧随其后的第一条参数项同页，避免标签单独留在页尾。
        if line.startswith("**输入。**"):
            p.paragraph_format.keep_with_next = True
        add_inline_runs(p, line)
        i += 1

    if not seen_title:
        raise ValueError("未找到文档标题")
    if table_no != len(TABLE_CAPTIONS):
        raise ValueError("表格数量不符：%d != %d" % (table_no, len(TABLE_CAPTIONS)))
    if figure_no != len(FIGURES):
        raise ValueError("图片数量不符：%d != %d" % (figure_no, len(FIGURES)))
    doc.save(DRAFT)
    manifest = []
    for item in FIGURES:
        manifest.append({
            "token": item["token"], "number": item["number"], "page": item["page"],
            "caption": item["alt"], "png": item["file"],
        })
    MANIFEST.write_text(json.dumps({"draft": str(DRAFT), "figures": manifest}, ensure_ascii=False, indent=2), encoding="utf-8")
    print("draft=%s" % DRAFT)
    print("manifest=%s" % MANIFEST)
    math_nodes = len(list(doc.element.body.iter(qn("m:oMath"))))
    print("tables=%d figures=%d paragraphs=%d display_math=%d display_lines=%d omml_nodes=%d inline_math=%d" %
          (table_no, figure_no, len(doc.paragraphs), display_math_no, display_formula_lines,
           math_nodes, math_nodes - display_formula_lines))


if __name__ == "__main__":
    main()
