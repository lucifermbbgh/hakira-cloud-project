#!/usr/bin/env bash
# ============================================================
# 账簿系统 — 按环境初始化数据库（dev / sit / uat / prod）
# 用法：
#   bash scripts/db-init.sh --env dev            # 建库+建表（保留已有）
#   bash scripts/db-init.sh --env dev --reset    # 先删库再重建
# 说明：
#   1) SQL 文件里写死的是 hakira_ledger，本脚本执行时替换为目标 schema；
#   2) 不做数据迁移（旧库保留为 legacy）；
#   3) 认证库 hakira_auth 各环境共用，不在本脚本处理。
# ============================================================
set -euo pipefail

ENV="dev"
RESET=0
while [ $# -gt 0 ]; do
  case "$1" in
    --env) ENV="$2"; shift 2 ;;
    --env=*) ENV="${1#*=}"; shift ;;
    --reset) RESET=1; shift ;;
    *) echo "未知参数: $1"; exit 1 ;;
  esac
done

case "$ENV" in
  dev|sit|uat|prod) ;;
  *) echo "环境必须是 dev|sit|uat|prod，收到: $ENV"; exit 1 ;;
esac

CONTAINER="${MYSQL_CONTAINER:-hakira_ledger_mysql}"
DB_USER="${MYSQL_USER:-root}"
DB_PASS="${MYSQL_PASS:-root}"
SCHEMA="hakira_ledger_${ENV}"
ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
SQL_DIR="$ROOT_DIR/file"

echo "==> 环境: $ENV  目标库: $SCHEMA"
for i in $(seq 1 60); do
  if docker exec "$CONTAINER" mysqladmin ping -h127.0.0.1 -u"$DB_USER" -p"$DB_PASS" --silent >/dev/null 2>&1; then break; fi
  sleep 2
  [ "$i" -eq 60 ] && { echo "MySQL 未就绪"; exit 1; }
done

if [ "$RESET" -eq 1 ]; then
  echo "==> 删除旧库 $SCHEMA"
  docker exec -i "$CONTAINER" mysql -u"$DB_USER" -p"$DB_PASS" -e "DROP DATABASE IF EXISTS \`$SCHEMA\`;"
fi

docker exec -i "$CONTAINER" mysql -u"$DB_USER" -p"$DB_PASS" -e   "CREATE DATABASE IF NOT EXISTS \`$SCHEMA\` DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;"

run_sql() {
  local f="$1"
  echo "==> $SCHEMA <- $f"
  sed "s/hakira_ledger/$SCHEMA/g" "$SQL_DIR/$f" | docker exec -i "$CONTAINER" mysql -u"$DB_USER" -p"$DB_PASS"
}

run_sql ledger_init.sql
run_sql phase7_subject_aux.sql
run_sql phase9_closing.sql
run_sql phase11_cost.sql
run_sql phase12_fixed_asset.sql
run_sql phase14_inventory.sql
run_sql phase14_fifo.sql
run_sql phase15_budget.sql
run_sql phase16_audit.sql
run_sql phase17_voucher_seq.sql
run_sql phase18_trade.sql
run_sql phase18_trade_opening.sql
run_sql phase19_trade_booking.sql
run_sql phase20_audit_rules.sql
run_sql phase21_cashflow_aux.sql
run_sql phase22_baddebt_policy.sql
run_sql phase3_reconciliation.sql
run_sql phase10_report_template.sql
run_sql phase3_workflow_instance.sql
run_sql phase10_report_export_log.sql
run_sql phase23_market_data.sql
run_sql phase24_trade_events.sql
run_sql phase25_market_names.sql
run_sql phase26_portfolio_risk.sql
run_sql phase27_chain_proof.sql
run_sql phase28_paper_portfolio.sql
run_sql phase29_order_management.sql
run_sql phase30_trade_execution_semantics.sql
run_sql phase31_strategy_results.sql
run_sql phase33_trade_ops_log.sql
run_sql phase34_sim001_diversified_instruments.sql
run_sql phase35_quant_research.sql
run_sql phase37_quant_decision.sql
run_sql phase38_quant_pharma_trade_universe.sql
run_sql phase39_trade_execution_convention.sql
run_sql phase40_data_stream_platform.sql
run_sql phase41_realtime_alert.sql
run_sql phase42_market_watch_announcement.sql
run_sql phase43_decision_closure.sql
run_sql phase43_daily_audit_quality_reconcile.sql
run_sql phase44_research_data_foundation.sql
run_sql phase45_research_validation_backtest.sql
run_sql phase46_evaluation_report.sql
run_sql phase47_automated_daily_run.sql
run_sql phase48_quant_exit_decision.sql
run_sql phase49_quant_bank_industry.sql
run_sql phase50_quant_intraday_exit.sql
run_sql phase51_quant_intraday_exit_execution.sql
run_sql phase52_quant_feedback.sql
run_sql phase53_quant_feedback_factor_metrics.sql
run_sql phase54_quant_decision_feedback_snapshot.sql
run_sql phase55_quant_phase317_hfq_metrics.sql
run_sql phase56_quant_daily_exit.sql
run_sql phase57_quant_phase317_semiconductor_trade_instruments.sql

echo "==> 校验"
docker exec -i "$CONTAINER" mysql -u"$DB_USER" -p"$DB_PASS" -N -e "
SELECT CONCAT('schema=', '$SCHEMA');
SELECT CONCAT('tables=', COUNT(*)) FROM information_schema.tables WHERE table_schema='$SCHEMA';
SELECT CONCAT('subjects=', COUNT(*)) FROM \`$SCHEMA\`.account_subject;
SELECT CONCAT('instruments=', COUNT(*)) FROM \`$SCHEMA\`.trade_instrument;"

echo "==> 完成: $SCHEMA"
