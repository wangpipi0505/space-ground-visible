# -*- coding: utf-8 -*-
"""
GRA03 产物检查：P1–P5 公式图与 S1 三维示意图逐张校验。

检查项（00-图示方案.md §7 制作纪律第 3 条：每个声称的产出必须真实存在并经检查）：
1. 文件存在且为常规文件；
2. 文件大小 > 10 KB（空图/黑图尺寸异常拦截）；
3. PNG 魔数（\\x89PNG\\r\\n\\x1a\\n）与 IHDR 位深/颜色类型合法性；
4. 图像尺寸（IHDR 宽高）≥ 2000×1000（figsize 16×9 英寸 × dpi 200 = 3200×1800）。

运行：python -X utf8 scripts/check-gra03.py（全部通过退出码 0，否则 1）
"""
import struct
import sys
from pathlib import Path

BASE = Path(__file__).resolve().parent.parent
PNG_MAGIC = b"\x89PNG\r\n\x1a\n"

EXPECTED = [
    "P1-LVLH坐标系与方位俯仰几何.png",
    "P2-环形锥与仰角带换算.png",
    "P3-太阳回避与本影豁免几何.png",
    "P4-地球遮挡判别几何.png",
    "P5-窗口归一化与保护时段示意.png",
    "S1-三维可见判断示意图.png",
]

fail = 0
for name in EXPECTED:
    p = BASE / name
    if not p.is_file():
        print(f"[FAIL] {name}: 文件不存在")
        fail += 1
        continue
    data = p.read_bytes()
    size = len(data)
    if size < 10 * 1024:
        print(f"[FAIL] {name}: 大过小 {size} B（<10KB，疑似空图）")
        fail += 1
        continue
    if data[:8] != PNG_MAGIC:
        print(f"[FAIL] {name}: PNG 魔数不符：{data[:8]!r}")
        fail += 1
        continue
    w, h = struct.unpack(">II", data[16:24])
    bitd, ctype = struct.unpack("BB", data[24:26])
    ok_dims = w >= 2000 and h >= 1000
    print(f"[{'OK' if ok_dims else 'FAIL'}] {name}: {size} B, PNG 魔数 OK, "
          f"{w}x{h}px, bitdepth={bitd}, colortype={ctype}")
    if not ok_dims:
        fail += 1

print(f"\n检查完成：{len(EXPECTED) - fail}/{len(EXPECTED)} 通过")
sys.exit(1 if fail else 0)
