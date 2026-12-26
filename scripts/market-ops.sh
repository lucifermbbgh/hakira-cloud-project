#!/usr/bin/env bash
# PHASE3-04 B2 运维入口（薄包装：实际逻辑在 scripts/market_ops.py）
set -euo pipefail
cd "$(dirname "$0")/.."
exec python3 scripts/market_ops.py "$@"
