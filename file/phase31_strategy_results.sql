-- ============================================================
-- PHASE2-13 策略运行结果持久化（BACKTEST/PAPER）
--   strategy_run：汇总列 + payload_json（完整发布体：equity/fills/decisions/latestSignal）
-- ============================================================

USE hakira_ledger;

CREATE TABLE IF NOT EXISTS strategy_run (
  run_id            varchar(64)   NOT NULL,
  strategy          varchar(64)   NOT NULL,
  label             varchar(128)  NULL,
  mode              varchar(16)   NOT NULL DEFAULT 'BACKTEST',
  window_start      date          NULL,
  window_end        date          NULL,
  trading_days      int           NULL,
  initial_cash      decimal(18,2) NULL,
  final_equity      decimal(18,2) NULL,
  total_return      decimal(12,6) NULL,
  benchmark_code    varchar(16)   NULL,
  benchmark_return  decimal(12,6) NULL,
  excess_return     decimal(12,6) NULL,
  annualized_return decimal(12,6) NULL,
  max_drawdown      decimal(12,6) NULL,
  sharpe            decimal(12,6) NULL,
  calmar            decimal(12,6) NULL,
  exposure          decimal(12,6) NULL,
  turnover          decimal(12,6) NULL,
  fees_total        decimal(18,2) NULL,
  fills             int           NULL,
  closed_trades     int           NULL,
  win_rate          decimal(12,6) NULL,
  profit_factor     decimal(12,6) NULL,
  params_json       longtext      NULL,
  summary_json      longtext      NULL,
  payload_json      longtext      NOT NULL,
  latest_signal_json longtext     NULL,
  created_at        datetime      NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at        datetime      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (run_id),
  KEY idx_strategy_run_strategy (strategy, mode, created_at),
  KEY idx_strategy_run_window (window_end)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE2-13 策略运行结果（回测/模拟盘）';
