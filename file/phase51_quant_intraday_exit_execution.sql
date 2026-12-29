-- ============================================================
-- 1-minute intraday exit: controlled backfill execution link.
-- Only a separately confirmed internal API may turn a SIMULATED result into a real trade_fill.
-- ============================================================
USE hakira_ledger;

CREATE TABLE IF NOT EXISTS quant_intraday_exit_execution (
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
  status varchar(16) NOT NULL DEFAULT 'BOOKED',
  created_by varchar(64) NULL,
  created_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (run_id, code),
  UNIQUE KEY uk_intraday_exec_order (order_id),
  UNIQUE KEY uk_intraday_exec_fill (fill_id),
  KEY idx_intraday_exec_parent (parent_decision_id),
  KEY idx_intraday_exec_account_date (account_id, consumed_trade_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='1分钟盘中退出回放成交落地映射（受控内部API；非正式前瞻）';
