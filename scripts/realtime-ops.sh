#!/usr/bin/env bash
# PHASE3-03 B1 运维入口（薄包装：实际逻辑在 scripts/realtime_ops.py）
set -euo pipefail
cd "$(dirname "$0")/.."
exec python3 scripts/realtime_ops.py "$@"
