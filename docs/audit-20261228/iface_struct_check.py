# -*- coding: utf-8 -*-
"""接口输出结构兼容性重放比对脚本（2026-12-28）。

用法（本仓库根目录执行）：
    python -I -X utf8 docs/audit-20261228/iface_struct_check.py \
        --base http://127.0.0.1:8080 \
        --old verification/T30/stk-cross-validation-20261226/results/our \
        --out <重放输出目录（自选，空目录）>

行为：
  1. 对下方 CASES 列出的每个用例，读取保存的请求 JSON（*-req.json），
     串行 POST 到对应端点（单次 30 秒超时、绝不重试、不并行）；
  2. 保存当前响应到 <out>/<用例名>.new.json，并记录 HTTP 状态与耗时；
  3. 对“保存响应（--old，2026-12-26 产出，STK06 修复前）”与“当前响应”
     做递归字段路径骨架比对：提取全部 JSON key 路径与取值类型集合，
     忽略具体数值与时间的差异，仅报告 路径删除 / 路径新增 / 类型集合变化；
  4. 输出 <out>/report.txt（逐用例+逐端点汇总）与 <out>/summary.json。

仅用标准库；任何重放失败如实登记，不重试、不补救。
"""

import argparse
import json
import sys
import time
import urllib.request
import urllib.error

# 端点 → 用例（old 基准目录内的文件前缀）。全部串行执行。
CASES = [
    ("POST /api/v1/space/visibility/search", [
        "STK03-A1-sat1",
        "STK03-A2-sat1", "STK03-A2-sat2", "STK03-A2-sat3",
        "STK03-A2-sat5", "STK03-A2-sat6",
        "STK03-chain-A1prime", "STK03-chain-A2prime",
        "STK03-probeA", "STK03-probeUI-same",
        "recheck-A-min", "smoke-A-min",
    ]),
    ("POST /api/v1/space/visibility-windows", [
        "STK03-B1-3sat", "STK03-B2-3sat",
        "STK03-B3-A0174", "STK03-B3-A0176", "STK03-B3-DSAT",
        "recheck-B2r-windows", "recheck-B3p-windows",
    ]),
    ("POST /api/v1/space/downlink/plan", [
        "STK03-C-24h", "recheck-C-downlink",
    ]),
    ("POST /api/v1/space/downlink/validate-window", [
        "STK03-check-C-in", "STK03-check-C-mid", "STK03-check-C-out",
        "STK03-check-C-full", "STK03-check-C-guarded",
    ]),
    ("POST /api/v1/space/visibility-check", [
        "STK03-check-A-in", "STK03-check-A-out",
        "STK03-check-B-in", "STK03-check-B-out",
        "STK03-check-D-t930", "STK03-check-D-t1770",
        "STK09-check-B-00-05-00", "recheck-check-B2r-mid",
    ]),
    ("POST /api/orbit/visibility/search", [
        "STK03-D-honolulu", "STK03-D-urumqi",
        "STK03-probeD", "recheck-D3-ballistic",
    ]),
]

TIMEOUT_SEC = 30


def kind(value):
    """JSON 取值类型标签：object/array/string/number/boolean/null。"""
    if value is None:
        return "null"
    if isinstance(value, bool):
        return "boolean"
    if isinstance(value, (int, float)):
        return "number"
    if isinstance(value, str):
        return "string"
    if isinstance(value, dict):
        return "object"
    if isinstance(value, list):
        return "array"
    return "unknown"


def skeleton(value, path="$", out=None):
    """递归提取字段路径骨架：路径 → 出现过的取值类型集合。

    数组元素统一落在 path+"[]" 下：对象元素展开其 key，标量元素只记类型。
    同一路径可有多个类型（例如 best 为对象或 null），如实累计。
    """
    if out is None:
        out = {}
    out.setdefault(path, set()).add(kind(value))
    if isinstance(value, dict):
        for key, sub in value.items():
            skeleton(sub, path + "." + key, out)
    elif isinstance(value, list):
        for sub in value:
            skeleton(sub, path + "[]", out)
    return out


def canon(types):
    return ",".join(sorted(types))


def replay(base, endpoint, req_path, out_path):
    """串行单次 POST；成功返回 (状态码, 耗时秒)，失败返回 (None, 错误说明)。"""
    with open(req_path, "rb") as handle:
        body = handle.read()
    request = urllib.request.Request(
        base.rstrip("/") + endpoint, data=body,
        headers={"Content-Type": "application/json"}, method="POST")
    started = time.perf_counter()
    try:
        with urllib.request.urlopen(request, timeout=TIMEOUT_SEC) as response:
            payload = response.read()
            status = response.status
    except urllib.error.HTTPError as exc:
        payload = exc.read()
        status = exc.code
    except Exception as exc:  # 超时/连接失败：如实登记，不重试
        return None, "%.3fs %s: %s" % (time.perf_counter() - started,
                                       type(exc).__name__, exc)
    elapsed = time.perf_counter() - started
    with open(out_path, "wb") as handle:
        handle.write(payload)
    return status, "%.3fs" % elapsed


def diff_skeleton(old, new):
    """比较两份骨架，返回 (删除路径, 新增路径, 类型变化路径)。"""
    removed = sorted(set(old) - set(new))
    added = sorted(set(new) - set(old))
    changed = []
    for path in sorted(set(old) & set(new)):
        if old[path] != new[path]:
            changed.append((path, canon(old[path]), canon(new[path])))
    return removed, added, changed


def resolve_ref(spec, node):
    """按 JSON Pointer 解析 openapi 文档内的 $ref。"""
    ref = node.get("$ref")
    target = spec
    for part in ref.lstrip("#/").split("/"):
        target = target[part.replace("~1", "/").replace("~0", "~")]
    return target


TYPE_MAP = {"string": "string", "number": "number", "integer": "number",
            "boolean": "boolean", "null": "null", "object": "object",
            "array": "array"}


def schema_skeleton(spec, schema, path, out):
    """把 openapi response schema 展开成与 skeleton() 同口径的 路径→类型集合。"""
    if schema is None:
        return
    if "$ref" in schema:
        schema = resolve_ref(spec, schema)
        return schema_skeleton(spec, schema, path, out)
    if "allOf" in schema:
        merged = dict(schema)
        merged.pop("allOf")
        props = {}
        items = None
        for sub in schema["allOf"]:
            if "$ref" in sub:
                sub = resolve_ref(spec, sub)
            props.update(sub.get("properties", {}))
            if "items" in sub:
                items = sub["items"]
            for key, value in sub.items():
                if key not in ("properties", "items", "required", "allOf"):
                    merged.setdefault(key, value)
        if props:
            merged["properties"] = props
        if items is not None and "properties" not in merged:
            merged["items"] = items
        return schema_skeleton(spec, merged, path, out)
    if "oneOf" in schema or "anyOf" in schema:
        for sub in schema.get("oneOf") or schema.get("anyOf"):
            schema_skeleton(spec, sub, path, out)
        return
    types = set()
    json_type = schema.get("type")
    if isinstance(json_type, str):
        types.add(TYPE_MAP[json_type])
    elif isinstance(json_type, list):
        types.update(TYPE_MAP[t] for t in json_type)
    if schema.get("nullable"):
        types.add("null")
    if "enum" in schema and not types:
        types.update(kind(value) for value in schema["enum"])
    if not types:
        # 无 type 的自由 schema：不再向下展开，只标记任意类型。
        return
    out.setdefault(path, set()).update(types)
    if "object" in types:
        for name, sub in (schema.get("properties") or {}).items():
            schema_skeleton(spec, sub, path + "." + name, out)
    if "array" in types and schema.get("items"):
        schema_skeleton(spec, schema["items"], path + "[]", out)


def openapi_compare(spec_path, endpoint, new_value, case_name, lines):
    """当前响应骨架 与 openapi 200 响应 schema 的对照（子集关系检查）。"""
    with open(spec_path, "r", encoding="utf-8") as handle:
        spec = json.load(handle)
    method, path = endpoint.split(" ", 1)
    node = spec.get("paths", {}).get(path, {}).get(method.lower())
    if node is None:
        lines.append("      openapi: 该路径未收录")
        return
    response = node.get("responses", {}).get("200") or \
        node.get("responses", {}).get("201") or {}
    schema = (response.get("content", {}).get("application/json", {})
              or {}).get("schema")
    contract = {}
    schema_skeleton(spec, schema, "$", contract)
    actual = skeleton(new_value)
    extra = sorted(set(actual) - set(contract))
    mismatch = []
    for p in sorted(set(actual) & set(contract)):
        if not actual[p] <= contract[p]:
            mismatch.append("%s: 响应%s / 契约%s"
                            % (p, canon(actual[p]), canon(contract[p])))
    absent = sorted(set(contract) - set(actual))
    if not extra and not mismatch:
        lines.append("      openapi: 响应路径全部在契约内（契约路径 %d，"
                     "未出现可选路径 %d）" % (len(contract), len(absent)))
        if absent:
            lines.append("        未出现(契约允许缺省): %s" % ", ".join(absent))
    else:
        lines.append("      openapi: 对照差异")
        for p in extra:
            lines.append("        + 响应多出: %s" % p)
        for m in mismatch:
            lines.append("        * 类型不符: %s" % m)


def main():
    parser = argparse.ArgumentParser(description="接口输出结构兼容性重放比对")
    parser.add_argument("--base", default="http://127.0.0.1:8080")
    parser.add_argument("--old", required=True, help="保存的修复前响应目录")
    parser.add_argument("--out", required=True, help="重放输出目录（需已存在）")
    parser.add_argument("--openapi", default=None,
                        help="可选：openapi.json 路径，进行契约对照")
    args = parser.parse_args()

    lines = []
    summary = {"base": args.base, "recordedAt": time.strftime("%Y-%m-%dT%H:%M:%S"),
               "endpoints": []}
    lines.append("接口输出结构兼容性重放比对")
    lines.append("基准(旧)目录: %s" % args.old)
    lines.append("目标服务: %s  超时: %ds 单次不重试、串行" % (args.base, TIMEOUT_SEC))

    total = ok = struct_same = 0
    for endpoint, names in CASES:
        lines.append("")
        lines.append("=" * 72)
        lines.append("端点 %s" % endpoint)
        endpoint_entry = {"endpoint": endpoint, "cases": []}
        for name in names:
            total += 1
            req_path = "%s/%s-req.json" % (args.old, name)
            old_path = "%s/%s-resp.json" % (args.old, name)
            new_path = "%s/%s.new.json" % (args.out, name)
            case = {"name": name}
            try:
                with open(req_path, "r", encoding="utf-8") as handle:
                    json.load(handle)
                with open(old_path, "r", encoding="utf-8") as handle:
                    old_value = json.load(handle)
            except Exception as exc:
                lines.append("  [%s] 基准文件不可用: %s" % (name, exc))
                case["status"] = "BASELINE_UNAVAILABLE"
                case["error"] = str(exc)
                endpoint_entry["cases"].append(case)
                continue
            status, info = replay(args.base, endpoint.split(" ", 1)[1],
                                  req_path, new_path)
            case["http"] = status
            case["elapsed"] = info
            if status is None:
                lines.append("  [%s] 重放失败: %s" % (name, info))
                case["status"] = "REPLAY_FAILED"
                endpoint_entry["cases"].append(case)
                continue
            if status != 200:
                body_head = open(new_path, "r", encoding="utf-8",
                                 errors="replace").read()[:200]
                lines.append("  [%s] HTTP %s（%s） body: %s"
                             % (name, status, info, body_head))
                case["status"] = "HTTP_%d" % status
                endpoint_entry["cases"].append(case)
                continue
            ok += 1
            with open(new_path, "r", encoding="utf-8") as handle:
                new_value = json.load(handle)
            removed, added, changed = diff_skeleton(
                skeleton(old_value), skeleton(new_value))
            case["removed"], case["added"] = removed, added
            case["typeChanged"] = ["%s: %s -> %s" % c for c in changed]
            if not removed and not added and not changed:
                struct_same += 1
                case["status"] = "STRUCT_SAME"
                lines.append("  [%s] HTTP 200（%s） 骨架一致（路径 %d 个）"
                             % (name, info, len(skeleton(new_value))))
            else:
                case["status"] = "STRUCT_DIFF"
                lines.append("  [%s] HTTP 200（%s） 骨架差异:" % (name, info))
                for path in removed:
                    lines.append("      - 删除: %s" % path)
                for path in added:
                    lines.append("      + 新增: %s" % path)
                for path, a, b in changed:
                    lines.append("      * 类型: %s  %s -> %s" % (path, a, b))
            if args.openapi and status == 200:
                openapi_compare(args.openapi, endpoint, new_value, name, lines)
            endpoint_entry["cases"].append(case)
        summary["endpoints"].append(endpoint_entry)

    lines.append("")
    lines.append("=" * 72)
    lines.append("合计: 用例 %d，重放成功(200) %d，结构一致 %d，结构差异 %d，其余 %d"
                 % (total, ok, struct_same, ok - struct_same,
                    total - ok))
    with open(args.out + "/report.txt", "w", encoding="utf-8") as handle:
        handle.write("\n".join(lines) + "\n")
    with open(args.out + "/summary.json", "w", encoding="utf-8") as handle:
        json.dump(summary, handle, ensure_ascii=False, indent=1)
    print("\n".join(lines))


if __name__ == "__main__":
    sys.exit(main())
