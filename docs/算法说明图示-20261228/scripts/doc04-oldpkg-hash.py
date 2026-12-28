# -*- coding: utf-8 -*-
"""DOC04：老交付包(20261202-141047)零污染证明。

模式：
  before  打包开始前对老包顶层三件(dist.zip / space-ground-visible.zip / SHA256SUMS.txt)
          与内容文件夹全部 10249 个文件逐一 SHA-256，落盘 review/doc04-oldpkg-hash-<mode>.json；
  after   打包结束后重新做同样的哈希并落盘；
  check   比对 before/after 两个 JSON，逐文件一致则输出 PASS。

老包全程只读：仅 open(...,'rb') 与 os.walk 读取，绝不写入。
"""
import hashlib
import json
import os
import sys

OLD_DIR = os.path.join("output", "deliverables", "20261202-141047")
REVIEW = os.path.join("docs", "算法说明图示-20261228", "review")
TOP_FILES = ["dist.zip", "space-ground-visible.zip", "SHA256SUMS.txt"]
CONTENT = os.path.join(OLD_DIR, "space-ground-visible-vue2-source-dist")


def sha256_file(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest()


def snapshot():
    data = {}
    for name in TOP_FILES:
        p = os.path.join(OLD_DIR, name)
        data[name] = {"size": os.path.getsize(p), "sha256": sha256_file(p)}
    files = {}
    for dp, _dns, fns in os.walk(CONTENT):
        for fn in fns:
            p = os.path.join(dp, fn)
            rel = os.path.relpath(p, OLD_DIR).replace(os.sep, "/")
            files[rel] = sha256_file(p)
    data["content_folder"] = {"file_count": len(files), "files": files}
    return data


def main():
    mode = sys.argv[1]
    out = os.path.join(REVIEW, "doc04-oldpkg-hash-%s.json" % mode)
    if mode in ("before", "after"):
        data = snapshot()
        with open(out, "w", encoding="utf-8") as f:
            json.dump(data, f, ensure_ascii=False, indent=1, sort_keys=True)
        print("snapshot %s -> %s" % (mode, out))
        for name in TOP_FILES:
            print("  %-28s %s  %s" % (name, data[name]["size"], data[name]["sha256"]))
        print("  content_folder files: %d" % data["content_folder"]["file_count"])
        print("  content fingerprint: %s" % hashlib.sha256(
            json.dumps(data["content_folder"]["files"], sort_keys=True).encode("utf-8")
        ).hexdigest())
    elif mode == "check":
        with open(os.path.join(REVIEW, "doc04-oldpkg-hash-before.json"), encoding="utf-8") as f:
            before = json.load(f)
        with open(os.path.join(REVIEW, "doc04-oldpkg-hash-after.json"), encoding="utf-8") as f:
            after = json.load(f)
        bad = []
        for name in TOP_FILES:
            if before[name] != after[name]:
                bad.append(name)
        fb, fa = before["content_folder"]["files"], after["content_folder"]["files"]
        if fb.keys() != fa.keys():
            bad.append("content_folder file set changed: only_before=%d only_after=%d"
                       % (len(set(fb) - set(fa)), len(set(fa) - set(fb))))
        else:
            for k in fb:
                if fb[k] != fa[k]:
                    bad.append(k)
        if bad:
            print("FAIL: %d differences" % len(bad))
            for b in bad[:50]:
                print("  DIFF:", b)
            sys.exit(1)
        print("PASS: old package untouched — 3 top files identical, %d content files identical"
              % len(fb))
    else:
        raise SystemExit("usage: doc04-oldpkg-hash.py before|after|check")


if __name__ == "__main__":
    main()
