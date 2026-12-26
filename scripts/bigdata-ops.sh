#!/usr/bin/env bash
# PHASE3-02 B0 运维入口（薄包装：实际逻辑在 scripts/bigdata_ops.py）
set -euo pipefail
cd "$(dirname "$0")/.."
exec python3 scripts/bigdata_ops.py "$@"
