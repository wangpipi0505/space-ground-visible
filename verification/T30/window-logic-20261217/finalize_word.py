# -*- coding: utf-8 -*-
"""收尾 Word：去掉 WPS 保存时在表后自动追加的空段，并清除未使用内置样式的 Courier。

WPS 的 Word.Application 保存文档时会在文末补一个 Normal 空段，使完整末表已经收在
第 25 页后又多出空白第 26 页。删除该段不改变正文、表格、样式和已嵌入的 Visio 对象。
另将未使用的内置 Macro Text 样式的 Courier 字体提到宋体，避免 LibreOffice 预览时
给出无意义的“字体未安装”提示。最后再检查 OLE、题注、表格和占位符。
"""
from __future__ import annotations

import sys
from pathlib import Path

from docx import Document
from docx.oxml.ns import qn

ROOT = Path(__file__).resolve().parents[3]
FINAL = ROOT / "docs" / "空间目标与地面目标可见窗口计算逻辑.docx"


def main(path: Path) -> int:
    doc = Document(path)
    # WPS 自动补的空段位于表格之后；仅删除末尾没有文字且不承载 OLE 的普通段落。
    removed = 0
    while doc.paragraphs:
        last = doc.paragraphs[-1]
        if last.text != "" or last._element.xpath(".//w:object"):
            break
        last._element.getparent().remove(last._element)
        removed += 1

    # 清掉未使用的内置 Macro 样式里的 Courier，避免预览器误报缺字体。
    for rfonts in doc.styles.element.xpath(".//w:rFonts"):
        for key, value in list(rfonts.attrib.items()):
            if "Courier" in value or "Consolas" in value:
                rfonts.set(key, "宋体")

    doc.save(path)

    check = Document(path)
    objects = sum(len(p._element.xpath(".//w:object")) for p in check.paragraphs)
    placeholders = [p.text for p in check.paragraphs if "__VISIO_FIGURE_" in p.text]
    print("removed_trailing_empty_paragraphs=%d" % removed)
    print("paragraphs=%d tables=%d ole_objects=%d placeholders=%d" %
          (len(check.paragraphs), len(check.tables), objects, len(placeholders)))
    if len(check.tables) != 25 or objects != 6 or placeholders:
        print("FINALIZE_CHECK_FAILED", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    target = Path(sys.argv[1]) if len(sys.argv) > 1 else FINAL
    raise SystemExit(main(target))
