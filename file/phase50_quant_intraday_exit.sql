-- ============================================================
-- QUANT 1-MINUTE INTRADAY EXIT EVALUATION（模拟，不写真实成交）
-- 基于已确认的 09:30 exit decision；对其 HOLD 项用 1min bars 做盘中触发评估。
-- ============================================================
USE hakira_ledger;

CREATE TABLE IF NOT EXISTS quant_intraday_exit_run (
  run_id varchar(40) NOT NULL,
  exit_decision_id varchar(40) NOT NULL,
  parent_decision_id varchar(40) NOT NULL,
  account_id varchar(32) NOT NULL,
  trade_date date NOT NULL,
  interval_min int NOT NULL DEFAULT 1,
  participation_rate decimal(8,6) NOT NULL DEFAULT 0.10,
  policy_json varchar(1000) NOT NULL,
  status varchar(16) NOT NULL DEFAULT 'DONE',
  summary_json longtext NULL,
  created_by varchar(64) NULL,
  created_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (run_id),
  UNIQUE KEY uk_intraday_run_exit (exit_decision_id, interval_min),
  KEY idx_intraday_run_account_date (account_id, trade_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='1分钟盘中退出评估（模拟）';

CREATE TABLE IF NOT EXISTS quant_intraday_exit_item (
  run_id varchar(40) NOT NULL,
  code varchar(16) NOT NULL,
  name varchar(64) NULL,
  held_qty int NOT NULL DEFAULT 0,
  cost_basis decimal(18,2) NOT NULL DEFAULT 0.00,
  avg_cost decimal(18,6) NULL,
  take_profit_price decimal(18,4) NULL,
  stop_loss_price decimal(18,4) NULL,
  outcome varchar(40) NOT NULL,
  trigger_reason varchar(32) NULL,
  trigger_bar_time time NULL,
  trigger_high decimal(18,4) NULL,
  trigger_low decimal(18,4) NULL,
  sim_fill_time time NULL,
  sim_fill_price decimal(18,4) NULL,
  sim_fill_qty int NOT NULL DEFAULT 0,
  sim_remaining_qty int NOT NULL DEFAULT 0,
  sim_net_return decimal(14,6) NULL,
  detail_json longtext NULL,
  PRIMARY KEY (run_id, code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='1分钟盘中退出评估逐股结果（模拟状态，不生成真实委托/成交）';
