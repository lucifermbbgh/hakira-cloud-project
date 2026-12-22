#!/usr/bin/env bash
# ============================================================
# PHASE2-09 模拟盘每日闭环（交易日收盘后运行）
# 流程：行情增量采集 → 执行上一交易日信号（风控试算+入账）→ 生成下一交易日信号 → 对账 → 存证
# 建议 cron（工作日 17:40，Asia/Shanghai）：
#   40 17 * * 1-5 cd /Users/hakira/app/hakira-cloud-project && bash scripts/paper-trade-daily.sh >> logs/paper-cron.log 2>&1
# 说明：
#   1) SKIP_COLLECT=1 可跳过行情采集（只跑策略闭环）；
#   2) 采集失败不阻断策略闭环（run_paper 会检测到无新交易日并跳过，same-day 幂等）；
#   3) 当日重复运行由 trade-sim/out-paper/state.json 的 last_run_date 保护。
# ============================================================
set -uo pipefail

ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
mkdir -p "$ROOT_DIR/logs"
PYTHON_BIN="${PYTHON_BIN:-python3}"

echo "[paper-trade] start $(date '+%Y-%m-%d %H:%M:%S')"
if [ "${SKIP_COLLECT:-0}" != "1" ]; then
  echo "---- 行情增量采集 ----"
  bash "$ROOT_DIR/scripts/market-collect-daily.sh" || echo "[paper-trade] 采集失败，继续尝试执行当日闭环"
fi
cd "$ROOT_DIR/trade-sim" || exit 1
echo "---- 模拟盘闭环 ----"
"$PYTHON_BIN" run_paper.py daily --out out-paper
RC=$?
if [ "$RC" -eq 0 ]; then
  echo "[paper-trade] done $(date '+%Y-%m-%d %H:%M:%S')"
else
  echo "[paper-trade] FAILED rc=$RC $(date '+%Y-%m-%d %H:%M:%S')"
fi
exit "$RC"
