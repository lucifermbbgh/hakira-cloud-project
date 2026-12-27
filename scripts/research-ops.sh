#!/usr/bin/env bash
# PHASE3-07/08 研究数据与验证运维入口（薄包装：实际逻辑在 scripts/research_ops.py）
set -euo pipefail
cd "$(dirname "$0")/.."
exec python3 scripts/research_ops.py "$@"
