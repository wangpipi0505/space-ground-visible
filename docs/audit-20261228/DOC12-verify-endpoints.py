# -*- coding: utf-8 -*-
"""DOC12 接口对账复核：以 backend api/ 包代码枚举全部 REST 端点，逐个核对
docs/接口文档.md 与 docs/接口使用说明.md（含两分册/阶段注记章节承载的端点）已收录。

匹配规则（对每个代码端点，任一命中即视为已收录）：
 1) 完整路径出现在任一文档正文；
 2) 空间前缀端点在接口使用说明.md 空间路由表中以"相对路径 + 方法"收录（一行可含多个方法）。
用法（仓库根）：python -I docs/audit-20261228/DOC12-verify-endpoints.py
输出逐端点 PASS/MISSING 与总数；退出码 0 表示零缺失。
"""
import os
import re
import sys

REPO = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
API_DIR = os.path.join(REPO, "backend", "src", "main", "java", "com", "runisys", "orbit",
                       "spacevisibility", "api")
DOCS = [
    os.path.join(REPO, "docs", "接口文档.md"),
    os.path.join(REPO, "docs", "接口使用说明.md"),
    # 分册与阶段注记说明承载的端点也算已收录
    os.path.join(REPO, "docs", "ORBIT_VISIBILITY_API.md"),
    os.path.join(REPO, "docs", "TARGET_TRAJECTORY_FIT_API.md"),
    os.path.join(REPO, "docs", "目标阶段注记后端实施方案.md"),
]

MAPPING = {"GetMapping": "GET", "PostMapping": "POST", "PutMapping": "PUT",
           "DeleteMapping": "DELETE", "PatchMapping": "PATCH"}


def strip_comment_text(text):
    """去掉块注释与行注释，避免把示例/注释里的路径当端点声明。"""
    text = re.sub(r"/\*.*?\*/", "", text, flags=re.S)
    text = re.sub(r"^\s*//.*$", "", text, flags=re.M)
    return text


def collect_endpoints():
    endpoints = []
    for root, _dirs, files in os.walk(API_DIR):
        for name in sorted(files):
            if not name.endswith("Controller.java"):
                continue
            path = os.path.join(root, name)
            raw = open(path, encoding="utf-8").read()
            text = strip_comment_text(raw)
            cls = re.search(r"@RequestMapping\(([^)]*)\)", text)
            class_path = ""
            if cls:
                m = re.search(r"(?:value\s*=\s*)?\"([^\"]*)\"", cls.group(1))
                class_path = m.group(1) if m else ""
            for mm in re.finditer(r"@(%s)(?:\(([^)]*)\))?\s*(?:@\w+(?:\([^)]*\))?\s*)*"
                                  r"(?:public|protected|private)?\s*[\w<>\[\], .?]+?\s+(\w+)\s*\("
                                  % "|".join(MAPPING), text):
                anno, args, method = mm.group(1), mm.group(2) or "", mm.group(3)
                pm = re.search(r"(?:value\s*=\s*)?\"([^\"]*)\"", args)
                sub = pm.group(1) if pm else ""
                parts = [p for p in (class_path, sub) if p]
                full = parts[0].rstrip("/")
                for part in parts[1:]:
                    full = full + "/" + part.lstrip("/")
                if not full.startswith("/"):
                    full = "/" + full
                endpoints.append((MAPPING[anno], full, os.path.basename(name)[:-5], method))
    return endpoints


def documented(full):
    """完整路径收录：路径出现且其后不是更长路径（后随 / { 或路径字符视为另一条路由前缀）。"""
    hits = []
    for doc in DOCS:
        if not os.path.exists(doc):
            continue
        content = open(doc, encoding="utf-8").read()
        start = 0
        while True:
            idx = content.find(full, start)
            if idx < 0:
                break
            end = idx + len(full)
            nxt = content[end] if end < len(content) else ""
            if nxt not in "/{" and not nxt.isalnum() and nxt != "_":
                hits.append(os.path.basename(doc) + "#fullpath")
                break
            start = idx + 1
    return hits


def documented_space_row(method, full):
    """空间前缀路由表相对路径匹配：/api/v1/space/xxx → `/xxx` 行含 GET/POST/PUT/DELETE。"""
    if not full.startswith("/api/v1/space/"):
        return None
    rel = full[len("/api/v1/space"):]
    needle = "`%s`" % rel
    content = open(DOCS[1], encoding="utf-8").read()
    for line in content.splitlines():
        if needle not in line:
            continue
        methods = set(re.findall(r"\b(GET|POST|PUT|DELETE)\b", line))
        if method in methods:
            return "接口使用说明.md#空间路由表(%s %s)" % (method, rel)
    return None


def main():
    endpoints = collect_endpoints()
    missing = []
    seen = set()
    for method, full, ctrl, meth in endpoints:
        key = (method, full)
        if key in seen:
            print("DUPLICATE 每条路由仅一份声明检查失败: %s %s (%s.%s)" % (method, full, ctrl, meth))
            return 2
        seen.add(key)
        hits = documented(full)
        row = documented_space_row(method, full)
        if hits or row:
            where = hits + ([row] if row else [])
            print("PASS %-6s %-52s -> %s" % (method, full, ", ".join(where)))
        else:
            print("MISSING %-6s %s (%s.%s)" % (method, full, ctrl, meth))
            missing.append((method, full, ctrl, meth))
    print()
    print("端点全集=%d，缺失=%d" % (len(endpoints), len(missing)))
    return 0 if not missing else 1


if __name__ == "__main__":
    sys.exit(main())
