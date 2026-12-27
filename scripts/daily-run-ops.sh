#!/usr/bin/env bash
# PHASE3-10 A3 自动化日跑运维入口（薄包装：实际逻辑在 scripts/daily_run_ops.py）
set -euo pipefail
cd "$(dirname "$0")/.."
exec python3 scripts/daily_run_ops.py "$@"
