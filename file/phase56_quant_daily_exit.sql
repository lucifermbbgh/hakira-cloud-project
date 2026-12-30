-- ============================================================
-- PHASE3-17 2026 annual daily-resolution exit (pure simulation + controlled backfill execution)
-- Input: confirmed 09:30 exit decision HOLD items, hfq daily OHLC. Not a 1-minute path.
-- ============================================================
USE hakira_ledger;

CREATE TABLE IF NOT EXISTS quant_daily_exit_run (
  run_id varchar(40) NOT NULL,
  exit_decision_id varchar(40) NOT NULL,
  parent_decision_id varchar(40) NOT NULL,
  account_id varchar(32) NOT NULL,
  trade_date date NOT NULL,
  participation_rate decimal(8,6) NOT NULL DEFAULT 0.10,
  policy_json varchar(1000) NOT NULL,
  status varchar(16) NOT NULL DEFAULT 'DONE',
  summary_json longtext NULL,
  created_by varchar(64) NULL,
  created_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (run_id),
  UNIQUE KEY uk_daily_run_exit (exit_decision_id),
  KEY idx_daily_run_account_date (account_id, trade_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE3-17日线退出评估（模拟；不写订单）';

CREATE TABLE IF NOT EXISTS quant_daily_exit_item (
  run_id varchar(40) NOT NULL,
  code varchar(16) NOT NULL,
  name varchar(64) NULL,
  held_qty int NOT NULL DEFAULT 0,
  available_qty int NOT NULL DEFAULT 0,
  cost_basis decimal(18,2) NOT NULL DEFAULT 0.00,
  avg_cost decimal(18,6) NULL,
  take_profit_price decimal(18,4) NULL,
  stop_loss_price decimal(18,4) NULL,
  outcome varchar(48) NOT NULL,
  trigger_reason varchar(48) NULL,
  trigger_high decimal(18,4) NULL,
  trigger_low decimal(18,4) NULL,
  sim_fill_time time NULL,
  sim_fill_price decimal(18,4) NULL,
  sim_fill_qty int NOT NULL DEFAULT 0,
  sim_remaining_qty int NOT NULL DEFAULT 0,
  sim_net_return decimal(14,6) NULL,
  fill_phase varchar(16) NULL,
  fill_time_precision varchar(24) NULL,
  detail_json longtext NULL,
  PRIMARY KEY (run_id, code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE3-17日线退出逐股评估（模拟；不生成真实委托/成交）';

CREATE TABLE IF NOT EXISTS quant_daily_exit_execution (
  run_id varchar(40) NOT NULL,
  code varchar(16) NOT NULL,
  exit_decision_id varchar(40) NOT NULL,
  parent_decision_id varchar(40) NOT NULL,
  account_id varchar(32) NOT NULL,
  outcome varchar(48) NOT NULL,
  simulated_fill_time time NULL,
  consumed_trade_time datetime NOT NULL,
  price decimal(18,4) NOT NULL,
  requested_qty int NOT NULL DEFAULT 0,
  booked_qty int NOT NULL DEFAULT 0,
  unfilled_qty int NOT NULL DEFAULT 0,
  amount decimal(18,2) NOT NULL DEFAULT 0.00,
  commission decimal(18,2) NOT NULL DEFAULT 0.00,
  stamp_duty decimal(18,2) NOT NULL DEFAULT 0.00,
  transfer_fee decimal(18,2) NOT NULL DEFAULT 0.00,
  order_id varchar(40) NOT NULL,
  fill_id varchar(40) NOT NULL,
  entry_id varchar(40) NULL,
  voucher_no varchar(64) NULL,
  fill_phase varchar(16) NULL,
  fill_time_precision varchar(24) NULL,
  warnings_json longtext NULL,
  status varchar(16) NOT NULL DEFAULT 'BOOKED',
  created_by varchar(64) NULL,
  created_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (run_id, code),
  UNIQUE KEY uk_daily_exec_order (order_id),
  UNIQUE KEY uk_daily_exec_fill (fill_id),
  KEY idx_daily_exec_parent (parent_decision_id),
  KEY idx_daily_exec_account_date (account_id, consumed_trade_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE3-17日线退出回放成交落地映射（受控内部API；非正式前瞻）';
