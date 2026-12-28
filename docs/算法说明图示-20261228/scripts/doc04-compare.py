# -*- coding: utf-8 -*-
"""DOC04：老包(20261202-141047)内容文件夹 vs 仓库工作树 逐路径对照。

老包全程只读；仅打开文件做 SHA-256 与存在性检查，不写入任何老包路径。
输出按二级目录组聚合的差异统计，以及每组 repo_missing 的文件样本，
作为 DOC04 映射决策（同名取现行版 / 无更新来源保留老版 / 退役移除）的依据。
"""
import hashlib
import json
import os
import sys

OLD_ROOT = os.path.join("output", "deliverables", "20261202-141047",
                        "space-ground-visible-vue2-source-dist")


def sha256_file(path, buf_size=1024 * 1024):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        while True:
            chunk = f.read(buf_size)
            if not chunk:
                break
            h.update(chunk)
    return h.hexdigest()


def walk_files(root):
    """os.walk 默认不跟随符号链接/junction，与 DOC02 老包清单口径一致。"""
    out = []
    for dp, _dns, fns in os.walk(root):
        for fn in fns:
            out.append(os.path.relpath(os.path.join(dp, fn), root).replace(os.sep, "/"))
    return out


def group_of(rel):
    parts = rel.split("/")
    if len(parts) == 1:
        return "<root>"
    if len(parts) == 2:
        return parts[0] + "/<top>"
    return parts[0] + "/" + parts[1]


def main():
    old_files = walk_files(OLD_ROOT)
    print("old files:", len(old_files))

    SKIP_HASH_GROUPS = {"frontend/node_modules"}  # 依赖整体按 M6 决策，不逐文件哈希
    stats = {}   # group -> dict
    missing_detail = {}  # group -> [rel, ...]
    diff_detail = {}     # group -> [rel, ...]
    for rel in old_files:
        g = group_of(rel)
        st = stats.setdefault(g, dict(old=0, same=0, diff=0, missing=0))
        st["old"] += 1
        repo_path = rel
        if os.path.isfile(repo_path):
            if g in SKIP_HASH_GROUPS:
                st["same"] += 1  # 占位：跳过哈希的组不做 same/diff 区分
                continue
            try:
                same = sha256_file(os.path.join(OLD_ROOT, rel)) == sha256_file(repo_path)
            except OSError as e:
                print("READ ERR", rel, e)
                same = False
            if same:
                st["same"] += 1
            else:
                st["diff"] += 1
                diff_detail.setdefault(g, []).append(rel)
        else:
            st["missing"] += 1
            missing_detail.setdefault(g, []).append(rel)

    # 反向：仓库工作树有而老包无（候选新增）；walk_files(top) 相对路径补前缀
    repo_only = {}
    for top in ("backend", "frontend", "docs"):
        repo_files = set(top + "/" + r for r in walk_files(top))
        old_set = set(r for r in old_files if r.startswith(top + "/"))
        only = sorted(repo_files - old_set)
        repo_only[top] = only

    print("\n== per-group stats ==")
    for g in sorted(stats):
        st = stats[g]
        print("%-42s old=%5d same=%5d diff=%5d missing=%5d" %
              (g, st["old"], st["same"], st["diff"], st["missing"]))

    print("\n== repo_missing detail (per group, up to 40 shown, full to json) ==")
    for g in sorted(missing_detail):
        lst = missing_detail[g]
        print("### %s (%d missing)" % (g, len(lst)))
        for r in lst[:40]:
            print("   ", r)

    print("\n== repo-only files (in worktree, not in old package) ==")
    for top in ("backend", "frontend", "docs"):
        lst = repo_only[top]
        print("### %s: %d" % (top, len(lst)))
        for r in lst[:60]:
            print("   ", r)

    with open(sys.argv[1], "w", encoding="utf-8") as f:
        json.dump({"stats": stats,
                   "missing": {k: v for k, v in missing_detail.items()},
                   "repo_only": repo_only}, f, ensure_ascii=False, indent=1)
    print("\njson ->", sys.argv[1])


if __name__ == "__main__":
    main()
