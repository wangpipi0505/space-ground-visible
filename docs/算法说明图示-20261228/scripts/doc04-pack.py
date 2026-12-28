# -*- coding: utf-8 -*-
"""DOC04：按老包(20261202-141047)内容重打源码交付包。

流水线（全部依据 docs/audit-20261228/DOC02-重打包映射方案.md 第 4 节）：
  A  新建 output/deliverables/<时间戳>/space-ground-visible-vue2-source-dist/
  B  backend：git 跟踪的 src/db/orekit-data + pom.xml/maven-settings.xml/代码说明.md 取仓库现行版；
     maven-repository/ 仓库无来源 → 老包只读镜像（M7，pom.xml 与老包逐字节一致故配套）；
     排除 .idea(M2)/target/logs/storage/verification/agentplatform/.zcode
  C  frontend：git 跟踪的 src/public/scripts/顶层9件取仓库现行版；dist/ 取磁盘现行构建产物；
     node_modules 老包只读镜像（M6：package.json/pnpm-lock.yaml 与老包逐字节一致＝同一把锁，
     老包为 hoisted 实体布局、zip 解压后可直接构建；排除 .playwright-cli）
  D  docs：8 个 md + openapi/ 全部 + 算法说明 docx/md + 算法说明图示-20261228/（git 跟踪全部）＝
     老包 docs 12 件 + 新增三件（M3）
  E  源码包说明.md：仓库现行版复制后在包内副本更新版本段并补算法说明阅读入口（M4）
  F  dist.zip：以仓库 frontend/dist 重打（dist/ 为根，DEFLATED，与老包结构一致），顶层与内嵌两处字节一致（M5）
  G  space-ground-visible.zip：整包 zip＝内容文件夹（老包口径：仅文件条目、无目录条目、排除 .idea）
  H  SHA256SUMS.txt：覆盖内容文件夹全部文件与两个 zip（修正老包 sums 缺陷，M1），
     两空格、LF、/ 分隔、相对时间戳目录根、末尾换行
  I  自校验：sums 逐行复算、两 zip testzip、整包 namelist 与内容文件夹一致、
     dist.zip 两处一致且 ≡ frontend/dist、关键文件存在性、禁区路径零存在
输出统计 JSON → docs/算法说明图示-20261228/review/doc04-pack-result.json

老包全程只读：仅 open(...,'rb')/zipfile 读取。
"""
import hashlib
import json
import os
import shutil
import stat
import subprocess
import sys
import zipfile

OLD_TS_DIR = os.path.join("output", "deliverables", "20261202-141047")
OLD_CONTENT = os.path.join(OLD_TS_DIR, "space-ground-visible-vue2-source-dist")
REVIEW = os.path.join("docs", "算法说明图示-20261228", "review")

DOCS_MD = [
    "docs/ORBIT_VISIBILITY_API.md",
    "docs/TARGET_TRAJECTORY_FIT_API.md",
    "docs/接口文档.md",
    "docs/接口使用说明.md",
    "docs/前端载荷配置说明.md",
    "docs/弹道增量代码集成说明.md",
    "docs/空间与弹道代码集成说明.md",
    "docs/载荷时间与文件口径.md",
]

FORBIDDEN_PREFIXES = [
    "backend/.idea/",
    "backend/target/",
    "backend/logs/",
    "backend/storage/",
    "backend/verification/",
    "backend/src/main/java/com/runisys/orbit/spacevisibility/agentplatform/",
    "backend/src/main/resources/.zcode/",
    "frontend/.playwright-cli/",
    "docs/diagrams/",
    "docs/audit-20261228/",
    "docs/superpowers/",
    "docs/交付/",
    "docs/20261222 窗口计算功能计算方法.docx",
    "docs/弹道代码集成说明.md",
    "docs/空间目标与地面目标可见窗口计算逻辑.pdf",
]

SRC_NOTE_EDITS = [
    # (old, new) 精确字符串替换；全部必须恰好命中一次
    (
        "本次交付更新日期为 2026-12-02，业务源码来自 Vue2 分支 `codex/vue2-js-node14` 的 `87a5452`。"
        "本版在 2026-11-23 包的基础上增加目标阶段注记的校验与导出接口，以及按目标飞行阶段和最低海拔高度约束的弹道可见窗口；"
        "空间目标窗口页支持目录、六根数 CSV、TLE 和手工输入，并提供面向弹道客户端的兼容接口。"
        "本包沿用 2026-11-23 源码包的平铺目录，包内根目录和同级交付目录提供相同的前端 `dist.zip`。",
        "本次交付更新日期为 2026-12-29，业务源码来自 Vue2 分支 `codex/vue2-js-node14` 的 `84f2d03`。"
        "本版在 2026-12-02 包的基础上：统一弹道与拟合的外推底座为 Orekit（二体解析开普勒、J2 数值传播及拟合区间外外推），"
        "接入高保真 HPOP 外推档位并修复缺省 J2 档 C20 归一化缺陷；对地口径观测增加星本影豁免、太阳方向统一 DE405，"
        "视线角速度改为矢量法，方位窗口支持左开右闭环绕，载荷地影判定升级为球面三态；"
        "新增 2.5 单时刻可见性验证接口 `visibility-check`、2.1 目标可见窗口计算接口 `visibility-windows` 及配套独立页面，"
        "规划工作台新增当前时刻可见性验证按钮；修复页面显式标准双载荷出窗、validate-window 保护外扩判定与弹道链并发一致性缺陷。"
        "docs/ 下新增《可见窗口算法说明-20261228》及其配套图示目录。"
        "本包沿用既有源码包的平铺目录，包内根目录和同级交付目录提供相同的前端 `dist.zip`。",
    ),
    (
        "   ├─ 空间与弹道代码集成说明.md  两侧分层、调用入口和Java包迁移\n"
        "   └─ openapi/\n",
        "   ├─ 空间与弹道代码集成说明.md  两侧分层、调用入口和Java包迁移\n"
        "   ├─ 可见窗口算法说明-20261228.docx  可见窗口算法正式说明（Word版，含Visio流程图与公式）\n"
        "   ├─ 可见窗口算法说明-20261228.md    同一算法说明的Markdown版本\n"
        "   ├─ 算法说明图示-20261228/          流程图Visio源文件、PNG图示与校对记录\n"
        "   └─ openapi/\n",
    ),
    (
        "└─ examples/              空间窗口兼容接口的请求、成功与错误JSON",
        "└─ examples/              空间窗口兼容接口与阶段注记的请求、成功与错误JSON",
    ),
    (
        "理解前端先看[前端代码说明](frontend/代码说明.md)，理解后端先看[后端代码说明](backend/代码说明.md)。",
        "理解前端先看[前端代码说明](frontend/代码说明.md)，理解后端先看[后端代码说明](backend/代码说明.md)。"
        "理解可见窗口算法先看[可见窗口算法说明](docs/可见窗口算法说明-20261228.md)，Word版含Visio流程图、公式与三维图示。",
    ),
]


def sha256_file(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest()


def git_tracked(pathspec):
    out = subprocess.run(
        ["git", "-c", "core.quotepath=false", "ls-files", "-z", "--", pathspec],
        capture_output=True, check=True).stdout
    return [p.decode("utf-8") for p in out.split(b"\0") if p]


def copy_from_repo(rel, dst_root):
    dst = os.path.join(dst_root, rel.replace("/", os.sep))
    os.makedirs(os.path.dirname(dst), exist_ok=True)
    shutil.copy2(rel, dst)


def mirror_from_old(rel, dst_root, stats):
    src = os.path.join(OLD_CONTENT, rel.replace("/", os.sep))
    dst = os.path.join(dst_root, rel.replace("/", os.sep))
    os.makedirs(os.path.dirname(dst), exist_ok=True)
    shutil.copy2(src, dst)  # 只读老包，仅读取
    stats["old_mirrored"] += 1


def is_reparse(path):
    try:
        return bool(os.lstat(path).st_file_attributes & stat.FILE_ATTRIBUTE_REPARSE_POINT)
    except (AttributeError, OSError):
        return False


def assert_no_reparse(root, label):
    n = 0
    for dp, dns, _fns in os.walk(root):
        for d in dns:
            if is_reparse(os.path.join(dp, d)):
                n += 1
    if n:
        raise SystemExit("FAIL: %s contains %d reparse points" % (label, n))


def build_content_folder(content_root):
    stats = {"repo_copied": 0, "old_mirrored": 0}
    # --- backend：git 跟踪 ---
    for rel in git_tracked("backend/src") + git_tracked("backend/db") + git_tracked("backend/orekit-data"):
        copy_from_repo(rel, content_root); stats["repo_copied"] += 1
    for rel in ["backend/pom.xml", "backend/maven-settings.xml", "backend/代码说明.md"]:
        copy_from_repo(rel, content_root); stats["repo_copied"] += 1
    # --- backend：maven-repository 老包镜像（M7） ---
    for dp, _dns, fns in os.walk(os.path.join(OLD_CONTENT, "backend", "maven-repository")):
        for fn in fns:
            rel = os.path.relpath(os.path.join(dp, fn), OLD_CONTENT).replace(os.sep, "/")
            mirror_from_old(rel, content_root, stats)
    # --- frontend：git 跟踪 ---
    for rel in (git_tracked("frontend/src") + git_tracked("frontend/public")
                + git_tracked("frontend/scripts") + git_tracked("frontend/代码说明.md")):
        copy_from_repo(rel, content_root); stats["repo_copied"] += 1
    for rel in [".node-version", ".npmrc", ".nvmrc", "index.html", "package.json",
                "pnpm-lock.yaml", "vite.config.js", "vitest.config.js"]:
        copy_from_repo("frontend/" + rel, content_root); stats["repo_copied"] += 1
    # --- frontend：dist/ 磁盘现行构建产物 ---
    for dp, _dns, fns in os.walk("frontend/dist"):
        for fn in fns:
            src = os.path.join(dp, fn)
            rel = os.path.relpath(src).replace(os.sep, "/")
            dst = os.path.join(content_root, rel.replace("/", os.sep))
            os.makedirs(os.path.dirname(dst), exist_ok=True)
            shutil.copy2(src, dst); stats["repo_copied"] += 1
    # --- frontend：node_modules 老包镜像（M6） ---
    assert_no_reparse(os.path.join(OLD_CONTENT, "frontend", "node_modules"), "old node_modules")
    for dp, _dns, fns in os.walk(os.path.join(OLD_CONTENT, "frontend", "node_modules")):
        for fn in fns:
            rel = os.path.relpath(os.path.join(dp, fn), OLD_CONTENT).replace(os.sep, "/")
            mirror_from_old(rel, content_root, stats)
    # --- docs：8 md + openapi + 算法说明三件 ---
    for rel in DOCS_MD:
        copy_from_repo(rel, content_root); stats["repo_copied"] += 1
    for rel in git_tracked("docs/openapi"):
        copy_from_repo(rel, content_root); stats["repo_copied"] += 1
    for rel in ["docs/可见窗口算法说明-20261228.docx", "docs/可见窗口算法说明-20261228.md"]:
        copy_from_repo(rel, content_root); stats["repo_copied"] += 1
    for rel in git_tracked("docs/算法说明图示-20261228"):
        copy_from_repo(rel, content_root); stats["repo_copied"] += 1
    # --- 源码包说明.md：仓库现行版 + M4 编辑（仅包内副本） ---
    note_dst = os.path.join(content_root, "源码包说明.md")
    shutil.copy2("源码包说明.md", note_dst)
    text = open(note_dst, encoding="utf-8", newline="").read()
    for old, new in SRC_NOTE_EDITS:
        if text.count(old) != 1:
            raise SystemExit("FAIL: 源码包说明 edit anchor hit=%d: %s..." % (text.count(old), old[:40]))
        text = text.replace(old, new)
    with open(note_dst, "w", encoding="utf-8", newline="") as f:
        f.write(text)
    stats["repo_copied"] += 1
    return stats


def walk_content_files(content_root):
    out = []
    for dp, _dns, fns in os.walk(content_root):
        for fn in fns:
            rel = os.path.relpath(os.path.join(dp, fn), content_root).replace(os.sep, "/")
            out.append(rel)
    return sorted(out)


def build_dist_zip(ts_dir, content_root):
    """以仓库 frontend/dist 重打 dist/ 为根的 zip；顶层与内容文件夹内嵌两处字节一致（M5）。"""
    tmp = os.path.join(ts_dir, ".tmp-dist.zip")
    src_files = []
    for dp, _dns, fns in os.walk("frontend/dist"):
        for fn in fns:
            src_files.append(os.path.normpath(os.path.join(dp, fn)))
    with zipfile.ZipFile(tmp, "w", zipfile.ZIP_DEFLATED) as z:
        for p in sorted(src_files):
            arc = "dist/" + os.path.relpath(p, "frontend/dist").replace(os.sep, "/")
            z.write(p, arc)
    top_zip = os.path.join(ts_dir, "dist.zip")
    inner_zip = os.path.join(content_root, "dist.zip")
    shutil.move(tmp, top_zip)
    shutil.copy2(top_zip, inner_zip)  # 两处字节一致
    return top_zip, inner_zip


def build_full_zip(ts_dir, content_root):
    """整包 zip：内容文件夹全部文件条目（老包口径：无目录条目；新包无 .idea）。"""
    full = os.path.join(ts_dir, "space-ground-visible.zip")
    files = walk_content_files(content_root)
    with zipfile.ZipFile(full, "w", zipfile.ZIP_DEFLATED) as z:
        for rel in files:
            z.write(os.path.join(content_root, rel.replace("/", os.sep)), rel)
    return full, files


def build_sums(ts_dir, content_root, dist_zip, full_zip):
    lines = []
    for dp, _dns, fns in os.walk(content_root):
        for fn in fns:
            p = os.path.join(dp, fn)
            rel = os.path.relpath(p, ts_dir).replace(os.sep, "/")
            lines.append("%s  %s" % (sha256_file(p), rel))
    for p in [dist_zip, full_zip]:
        lines.append("%s  %s" % (sha256_file(p), os.path.relpath(p, ts_dir).replace(os.sep, "/")))
    lines.sort(key=lambda l: l.split("  ", 1)[1])
    sums = os.path.join(ts_dir, "SHA256SUMS.txt")
    with open(sums, "w", encoding="utf-8", newline="\n") as f:
        f.write("\n".join(lines) + "\n")
    return sums, len(lines)


def verify(ts_dir, content_root, dist_zip, inner_dist_zip, full_zip, files, sums_path):
    res = {}
    # sums 逐行复算
    bad = 0
    n = 0
    for line in open(sums_path, encoding="utf-8", newline=""):
        line = line.rstrip("\n")
        if not line:
            continue
        digest, rel = line.split("  ", 1)
        n += 1
        if sha256_file(os.path.join(ts_dir, rel.replace("/", os.sep))) != digest:
            bad += 1
            print("SUMS MISMATCH:", rel)
    res["sums_lines"] = n
    res["sums_mismatch"] = bad
    raw = open(sums_path, "rb").read()
    res["sums_lf_only"] = b"\r" not in raw
    res["sums_trailing_newline"] = raw.endswith(b"\n")
    # testzip
    res["dist_testzip"] = zipfile.ZipFile(dist_zip).testzip() is None
    res["full_testzip"] = zipfile.ZipFile(full_zip).testzip() is None
    # 整包 namelist 与内容文件夹一致（文件条目集合）
    names = [i.filename for i in zipfile.ZipFile(full_zip).infolist()]
    res["zip_entries"] = len(names)
    res["zip_vs_folder_equal"] = sorted(names) == files
    # dist.zip 两处一致 + ≡ frontend/dist
    res["dist_two_copies_identical"] = (sha256_file(dist_zip) == sha256_file(inner_dist_zip))
    z = zipfile.ZipFile(dist_zip)
    repo_files = {}
    for dp, _dns, fns in os.walk("frontend/dist"):
        for fn in fns:
            p = os.path.normpath(os.path.join(dp, fn))
            repo_files["dist/" + os.path.relpath(p, "frontend/dist").replace(os.sep, "/")] = p
    zip_names = [i.filename for i in z.infolist()]
    ok = sorted(zip_names) == sorted(repo_files)
    if ok:
        for arc, p in repo_files.items():
            if hashlib.sha256(z.read(arc)).hexdigest() != sha256_file(p):
                ok = False
                print("DIST ENTRY MISMATCH:", arc)
                break
    res["dist_zip_matches_frontend_dist"] = ok
    # 关键存在性
    must_exist = [
        "docs/可见窗口算法说明-20261228.docx", "docs/可见窗口算法说明-20261228.md",
        "docs/算法说明图示-20261228/00-图示方案.md", "docs/openapi/openapi.json",
        "docs/openapi/examples/space-window-compat-response.json",
        "docs/openapi/examples/phase-notes-response.json",
        "frontend/node_modules/vue/package.json", "frontend/node_modules/vite/package.json",
        "backend/maven-repository/aopalliance/aopalliance/1.0/aopalliance-1.0.jar",
        "源码包说明.md", "dist.zip",
    ]
    res["missing_required"] = [r for r in must_exist
                               if not os.path.isfile(os.path.join(content_root, r.replace("/", os.sep)))]
    # 禁区零存在（磁盘与 zip 双查）
    res["forbidden_on_disk"] = [p for p in FORBIDDEN_PREFIXES
                                if os.path.exists(os.path.join(content_root, p.replace("/", os.sep)))]
    forbidden_in_zip = [p for p in FORBIDDEN_PREFIXES
                        if any(nm.startswith(p) for nm in names)]
    res["forbidden_in_zip"] = forbidden_in_zip
    # node_modules 版本抽验
    import_version = {}
    for pkg in ["vue", "element-ui", "vite"]:
        pj = os.path.join(content_root, "frontend", "node_modules", pkg, "package.json")
        import_version[pkg] = json.load(open(pj, encoding="utf-8"))["version"]
    res["node_modules_versions"] = import_version
    return res


def main():
    ts = sys.argv[1]
    ts_dir = os.path.join("output", "deliverables", ts)
    content_root = os.path.join(ts_dir, "space-ground-visible-vue2-source-dist")
    if os.path.exists(ts_dir):
        raise SystemExit("FAIL: target dir already exists: %s" % ts_dir)
    os.makedirs(content_root)

    stats = build_content_folder(content_root)
    dist_zip, inner_dist_zip = build_dist_zip(ts_dir, content_root)
    files = walk_content_files(content_root)  # 含内嵌 dist.zip
    full_zip, _ = build_full_zip(ts_dir, content_root)
    sums_path, sums_lines = build_sums(ts_dir, content_root, dist_zip, full_zip)
    res = verify(ts_dir, content_root, dist_zip, inner_dist_zip, full_zip, files, sums_path)
    res.update({
        "timestamp_dir": ts_dir.replace(os.sep, "/"),
        "content_files": len(files),
        "repo_copied": stats["repo_copied"],
        "old_mirrored": stats["old_mirrored"],
        "dist_zip_sha256": sha256_file(dist_zip),
        "full_zip_sha256": sha256_file(full_zip),
        "full_zip_size": os.path.getsize(full_zip),
        "dist_zip_size": os.path.getsize(dist_zip),
        "content_folder_bytes": sum(os.path.getsize(os.path.join(content_root, r.replace("/", os.sep))) for r in files),
        "sums_lines": res["sums_lines"],
    })
    out_json = os.path.join(REVIEW, "doc04-pack-result.json")
    with open(out_json, "w", encoding="utf-8") as f:
        json.dump(res, f, ensure_ascii=False, indent=1)
    print(json.dumps({k: v for k, v in res.items() if not isinstance(v, list)}, ensure_ascii=False, indent=1))
    print("lists:", {k: v for k, v in res.items() if isinstance(v, list)})
    print("json ->", out_json)
    fails = [k for k in ("sums_mismatch",) if res[k]] + \
            [k for k in ("dist_testzip", "full_testzip", "zip_vs_folder_equal",
                         "dist_two_copies_identical", "dist_zip_matches_frontend_dist",
                         "sums_lf_only", "sums_trailing_newline") if not res[k]] + \
            ["missing_required", "forbidden_on_disk", "forbidden_in_zip"]
    fails = [k for k in fails if res.get(k)]
    if fails:
        raise SystemExit("FAIL: " + ", ".join(fails))
    print("PACK OK")


if __name__ == "__main__":
    main()
