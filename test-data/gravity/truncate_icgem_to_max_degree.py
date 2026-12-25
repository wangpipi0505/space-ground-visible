# -*- coding: utf-8 -*-
"""ICGEM .gfc 引力场文件截断工具（M1 数据引入的可复现 deriving 步骤）。

从 ICGEM 全阶 .gfc 文件截取 L<=max_degree 的系数，产出可直接供 Orekit
ICGEMFormat 读取的小文件；头部元数据同步改写 max_degree，并插入来源注释行。

用法：
    python truncate_icgem_to_max_degree.py <源文件.gfc> <目标文件.gfc> <max_degree> <来源URL> <源文件SHA-256>

溯源约定：目标文件头部插入的注释行记录源文件 URL 与 SHA-256，本脚本与
provenance 说明一并入库，任何人均可从源文件复现目标文件（逐字节一致）。
"""

import sys


def truncate(source_path: str, target_path: str, max_degree: int, source_url: str, source_sha256: str) -> int:
    kept = 0
    with open(source_path, "r", encoding="utf-8", errors="strict") as src, \
            open(target_path, "w", encoding="utf-8", newline="\n") as dst:
        dst.write("# Derived from the ICGEM distribution of the referenced model by the script\n")
        dst.write("# test-data/gravity/truncate_icgem_to_max_degree.py (space-ground-visible repository).\n")
        dst.write("# source url: %s\n" % source_url)
        dst.write("# source sha256: %s\n" % source_sha256)
        dst.write("# truncation: coefficients kept for L<=M<=%d only; header max_degree rewritten.\n" % max_degree)
        seen_end_of_head = False
        for line in src:
            stripped = line.strip()
            if not seen_end_of_head:
                if stripped.startswith("max_degree"):
                    parts = stripped.split()
                    parts[1] = str(max_degree)
                    dst.write(" ".join(parts) + "\n")
                else:
                    dst.write(line)
                if stripped.startswith("end_of_head"):
                    seen_end_of_head = True
                continue
            if stripped.startswith("gfc "):
                parts = stripped.split()
                if int(parts[1]) <= max_degree:
                    dst.write(line)
                    kept += 1
            else:
                dst.write(line)
    return kept


def main() -> None:
    if len(sys.argv) != 6:
        raise SystemExit("用法: truncate_icgem_to_max_degree.py <源.gfc> <目标.gfc> <max_degree> <来源URL> <源SHA256>")
    kept = truncate(sys.argv[1], sys.argv[2], int(sys.argv[3]), sys.argv[4], sys.argv[5])
    print("kept coefficient lines: %d" % kept)


if __name__ == "__main__":
    main()
