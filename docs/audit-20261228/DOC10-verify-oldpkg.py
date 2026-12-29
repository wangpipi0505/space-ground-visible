# -*- coding: utf-8 -*-
"""DOC10 老包零污染校验：将 output/deliverables/20261202-141047/ 的顶层三件与
content_folder 全量哈希与基线 docs/算法说明图示-20261228/review/doc04-oldpkg-hash-before.json
逐位比对。老包全程只读。

用法（仓库根）：python -I docs/audit-20261228/DOC10-verify-oldpkg.py
"""
import hashlib
import json
import os
import sys

REPO = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
OLD_PKG = os.path.join(REPO, "output", "deliverables", "20261202-141047")
BASELINE = os.path.join(REPO, "docs", "算法说明图示-20261228", "review", "doc04-oldpkg-hash-before.json")


def sha256_file(path):
    h = hashlib.sha256()
    with open(path, "rb") as fh:
        for chunk in iter(lambda: fh.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest()


def main():
    base = json.load(open(BASELINE, encoding="utf-8"))
    bad = 0

    # 顶层三件：SHA256SUMS.txt / dist.zip / space-ground-visible.zip
    for name in ("SHA256SUMS.txt", "dist.zip", "space-ground-visible.zip"):
        p = os.path.join(OLD_PKG, name)
        h, size = sha256_file(p), os.path.getsize(p)
        rec = base.get(name, {})
        ok = (h == rec.get("sha256") and size == rec.get("size"))
        if not ok:
            bad += 1
        print("%s %s sha256=%s size=%d" % ("OK  " if ok else "FAIL", name, h[:16] + "...", size))

    # content_folder 全量
    cf = base["content_folder"]
    dist = os.path.join(OLD_PKG, "space-ground-visible-vue2-source-dist")
    disk = {}
    for root, _dirs, files in os.walk(dist):
        for f in files:
            full = os.path.join(root, f)
            rel = os.path.relpath(full, OLD_PKG).replace(os.sep, "/")
            disk[rel] = sha256_file(full)
    recorded = cf["files"]
    missing = sorted(set(recorded) - set(disk))
    extra = sorted(set(disk) - set(recorded))
    diff = sorted(k for k in set(recorded) & set(disk) if recorded[k] != disk[k])
    if missing or extra or diff:
        bad += 1
        print("FAIL content_folder：缺=%s 多=%s 哈希差异=%s"
              % (missing[:5], extra[:5], diff[:5]))
    else:
        print("OK   content_folder 全量 %d 文件逐位一致（基线记录 %d）"
              % (len(disk), cf["file_count"]))
    if len(disk) != cf["file_count"]:
        bad += 1
        print("FAIL 文件数不一致：磁盘 %d vs 基线 %d" % (len(disk), cf["file_count"]))
    if bad:
        sys.exit(1)
    print("DONE：老包 20261202-141047 零污染——顶层三件与 content_folder 全量哈希逐位一致")


if __name__ == "__main__":
    main()
