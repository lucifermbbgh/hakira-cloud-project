#!/usr/bin/env bash
# ============================================================
# 行情每日增量采集（PHASE2-05 每日调度）
# 建议 cron（交易日收盘后，本地时区 Asia/Shanghai）：
#   30 17 * * 1-5 cd /Users/hakira/app/hakira-cloud-project && bash scripts/market-collect-daily.sh >> logs/market-cron.log 2>&1
# 说明：
#   1) 锁目录防止并发重复采集（.runtime/locks/market-collect.lock）；
#   2) 15:05 前运行会按“上一已结算交易日”处理，不会把当日未收盘数据标记为已完成；
#   3) 可用环境变量跳过某类采集：SKIP_DAILY=1 / SKIP_INDEX=1 / SKIP_MINUTE=1。
# ============================================================
set -uo pipefail

ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
LOCK_DIR="$ROOT_DIR/.runtime/locks"
LOCK="$LOCK_DIR/market-collect.lock"
mkdir -p "$LOCK_DIR" "$ROOT_DIR/logs"

if ! mkdir "$LOCK" 2>/dev/null; then
  echo "[market-collect] 已在运行（锁存在：$LOCK），本次跳过"
  exit 0
fi
trap 'rmdir "$LOCK" 2>/dev/null || true' EXIT

PY="$ROOT_DIR/data-collector/.venv/bin/python"
if [ ! -x "$PY" ]; then
  echo "[market-collect] 缺少 venv：$PY（请按 data-collector/README.md 安装）"
  exit 1
fi

cd "$ROOT_DIR/data-collector"
echo "[market-collect] start $(date '+%Y-%m-%d %H:%M:%S')"
FAILED=0
run() {
  local name="$1"; shift
  echo "---- $name ----"
  if "$PY" -m market_collector "$@"; then
    :
  else
    echo "[market-collect] $name FAILED"
    FAILED=1
  fi
}

run calendar sync-calendar
if [ "${SKIP_DAILY:-0}" != "1" ]; then
  run daily sync-daily --incremental --workers 4 --sleep 0.05 --retries 3
fi
if [ "${SKIP_INDEX:-0}" != "1" ]; then
  run index sync-index --retries 3
fi
if [ "${SKIP_MINUTE:-0}" != "1" ]; then
  run minute sync-minute --interval 5 --workers 3 --sleep 0.03 --retries 3
fi

echo "[market-collect] done $(date '+%Y-%m-%d %H:%M:%S') failed=$FAILED"
exit $FAILED
