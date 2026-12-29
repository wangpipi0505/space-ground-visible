# -*- coding: utf-8 -*-
"""DOC10 重打包脚本：内容文件夹 docs/ 六篇文档更新后，重建 space-ground-visible.zip
与 SHA256SUMS.txt（dist.zip 不动）。

用法（仓库根，Python 3，只写新包目录，不触碰老包与其他 output/ 目录）：
    python -I docs/audit-20261228/DOC10-repack.py \
        --pkg-dir output/deliverables/20261229-013849

步骤与校验（全部实测后打印 PASS/FAIL）：
 1) 预检：磁盘内容文件夹文件集合与旧 zip 条目集合完全相等（含 dist.zip 与 源码包说明.md）；
 2) 重建整包 zip：条目名与顺序沿用旧 zip namelist，数据一律取自磁盘文件（zip 与磁盘逐字节一致），
    压缩方式 ZIP_DEFLATED，与旧包一致；重建后 testzip() 通过；
 3) 重建 SHA256SUMS.txt：行序沿用旧文件，逐行重算哈希——顶层 dist.zip 行值应保持不变
    （dist.zip 不动），其余内容文件行按磁盘重算，末行 space-ground-visible.zip 为新包哈希；
    覆盖完整性断言：sums 路径集合 == {dist.zip, space-ground-visible.zip} ∪ 内容文件夹全集；
 4) 全量自检：逐行复算（sha256sum -c 等价的 python 实现）全部 OK；
    zip 每条目解压字节 == 磁盘文件字节；内嵌 dist.zip 与顶层 dist.zip 哈希一致。
"""
import argparse
import hashlib
import os
import sys
import zipfile

CONTENT_DIR_NAME = "space-ground-visible-vue2-source-dist"
ZIP_NAME = "space-ground-visible.zip"
SUMS_NAME = "SHA256SUMS.txt"
DIST_ZIP_NAME = "dist.zip"


def sha256_file(path):
    h = hashlib.sha256()
    with open(path, "rb") as fh:
        for chunk in iter(lambda: fh.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest()


def fail(msg):
    print("FAIL:", msg)
    sys.exit(1)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--pkg-dir", required=True)
    args = ap.parse_args()
    pkg = args.pkg_dir
    dist = os.path.join(pkg, CONTENT_DIR_NAME)
    zip_path = os.path.join(pkg, ZIP_NAME)
    sums_path = os.path.join(pkg, SUMS_NAME)
    top_dist_zip = os.path.join(pkg, DIST_ZIP_NAME)

    # 1) 预检：磁盘集合 vs 旧 zip 条目集合
    old_zip = zipfile.ZipFile(zip_path)
    old_names = old_zip.namelist()
    disk_rel = set()
    for root, _dirs, files in os.walk(dist):
        for f in files:
            disk_rel.add(os.path.relpath(os.path.join(root, f), dist).replace(os.sep, "/"))
    old_set = set(old_names)
    if old_set != disk_rel:
        fail("旧zip条目与磁盘集合不等：zip-only=%s disk-only=%s"
             % (sorted(old_set - disk_rel)[:5], sorted(disk_rel - old_set)[:5]))
    print("PASS 1 集合预检：zip=%d 条目 == 磁盘=%d 文件" % (len(old_names), len(disk_rel)))

    # 2) 重建整包 zip（条目顺序沿用旧 zip；数据取自磁盘）
    tmp_zip = zip_path + ".doc10-tmp"
    with zipfile.ZipFile(tmp_zip, "w", zipfile.ZIP_DEFLATED) as zf:
        for name in old_names:
            zf.write(os.path.join(dist, *name.split("/")), arcname=name)
    old_zip.close()
    os.replace(tmp_zip, zip_path)
    new_zip = zipfile.ZipFile(zip_path)
    if new_zip.testzip() is not None:
        fail("新 zip testzip 出现损坏条目")
    if set(new_zip.namelist()) != old_set:
        fail("新 zip 条目集合与旧集合不等")
    print("PASS 2 整包重建：%d 条目，testzip 通过" % len(new_zip.namelist()))

    # 3) 重建 SHA256SUMS.txt（行序沿用旧文件；逐行重算）
    old_lines = open(sums_path, encoding="utf-8").read().splitlines()
    prefix = CONTENT_DIR_NAME + "/"
    out_lines = []
    dist_zip_hash = sha256_file(top_dist_zip)
    embedded_hash = sha256_file(os.path.join(dist, DIST_ZIP_NAME))
    if embedded_hash != dist_zip_hash:
        fail("dist.zip 不动校验失败：顶层与内嵌哈希不一致")
    sums_paths = []
    for line in old_lines:
        h, sep, path = line.partition("  ")
        if not sep or len(h) != 64:
            fail("SHA256SUMS 行格式异常：%s" % line[:80])
        sums_paths.append(path)
        if path == DIST_ZIP_NAME:
            new_h = dist_zip_hash
            if new_h != h:
                fail("顶层 dist.zip 哈希发生变化，违反“dist.zip 不动”约束")
        elif path == ZIP_NAME:
            new_h = sha256_file(zip_path)
        elif path.startswith(prefix):
            rel = path[len(prefix):]
            if rel not in disk_rel:
                fail("sums 引用了磁盘不存在的文件：%s" % path)
            new_h = sha256_file(os.path.join(dist, *rel.split("/")))
        else:
            fail("sums 出现未知路径：%s" % path)
        out_lines.append("%s  %s" % (new_h, path))
    expected = {DIST_ZIP_NAME, ZIP_NAME} | {prefix + r for r in disk_rel}
    if set(sums_paths) != expected:
        fail("sums 覆盖不完整：缺 %s 多 %s"
             % (sorted(expected - set(sums_paths))[:3], sorted(set(sums_paths) - expected)[:3]))
    with open(sums_path, "w", encoding="utf-8", newline="\n") as fh:
        fh.write("\n".join(out_lines) + "\n")
    print("PASS 3 SHA256SUMS 重建：%d 行，覆盖=顶层2件+内容文件夹%d文件；dist.zip 两处哈希一致且未变"
          % (len(out_lines), len(disk_rel)))

    # 4) 全量自检：逐行复算 + zip 条目逐字节比对磁盘
    bad = 0
    for line in out_lines:
        h, _, path = line.partition("  ")
        if path == ZIP_NAME:
            actual = sha256_file(zip_path)
        elif path == DIST_ZIP_NAME:
            actual = sha256_file(top_dist_zip)
        else:
            actual = sha256_file(os.path.join(pkg, *path.split("/")))
        if actual != h:
            bad += 1
            print("  不一致行：", path)
    if bad:
        fail("sums 自检 %d 行不一致" % bad)
    mismatch = 0
    for name in new_zip.namelist():
        if name == DIST_ZIP_NAME:
            target = top_dist_zip
        else:
            target = os.path.join(dist, *name.split("/"))
        if hashlib.sha256(new_zip.read(name)).hexdigest() != sha256_file(target):
            mismatch += 1
    if mismatch:
        fail("zip 条目与磁盘字节不一致 %d 条" % mismatch)
    print("PASS 4 全量自检：sums %d 行逐行复算全 OK；zip %d 条目与磁盘逐字节一致"
          % (len(out_lines), len(new_zip.namelist())))
    new_zip.close()
    print("DONE：%s 已重建（dist.zip 未动）" % ZIP_NAME)


if __name__ == "__main__":
    main()
