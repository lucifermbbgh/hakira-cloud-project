#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
git config core.hooksPath .githooks
chmod +x .githooks/pre-commit scripts/doc-lint.sh
echo "已安装 git hooks（core.hooksPath=.githooks）"
