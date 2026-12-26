#!/usr/bin/env bash
# 仓库根统一门禁入口（STK06，2026-12-27）：转发到 verification/runtime/window-logic-20261217/
# 下的主线门禁脚本（T32—T39 创建并经 T37/T38/M1 各轮验收沿用）。该 runtime 目录不入库，
# 而工程执行约定以"仓库根 stage-gate.sh [backend|frontend|both]"为统一入口——
# 此前门禁调用直接在仓库根执行 stage-gate.sh 时因文件不在根目录而报
# "stage-gate.sh: No such file or directory"，本转发入口修复该调用路径。
# 用法: stage-gate.sh [backend|frontend|both]
#   backend  = JDK 8 离线全量 Maven 测试
#   frontend = Node 14.21.3 + pnpm 7.33.7 的 Vitest 全量与生产构建
#   both     = 依次执行 backend 与 frontend，任一失败即门禁失败
set -u
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
GATE="$SCRIPT_DIR/verification/runtime/window-logic-20261217/stage-gate.sh"
if [ ! -f "$GATE" ]; then
  echo "stage-gate: 未找到主线门禁脚本（$GATE）" >&2
  exit 3
fi
exec bash "$GATE" "$@"
