#!/usr/bin/env bash
# PHASE3-05 B3-lite 运维入口（薄包装：实际逻辑在 scripts/b3_ops.py）
set -euo pipefail
cd "$(dirname "$0")/.."
exec python3 scripts/b3_ops.py "$@"

