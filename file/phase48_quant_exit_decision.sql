-- ============================================================
-- PHASE3 SELL/EXIT DECISION — 与 QUANT BUY DECISION 同层级的卖出决策
--   EXIT_POLICY 决策：按父 BUY decision 的未平持仓、实际成交成本与冻结 exitPolicy 评估
--   默认按执行日开盘价计算；不是买入决策上的复盘字段。
-- ============================================================
USE hakira_ledger;

CREATE TABLE IF NOT EXISTS quant_exit_decision (
  exit_decision_id varchar(40) NOT NULL,
  parent_decision_id varchar(40) NOT NULL,
  account_id varchar(32) NOT NULL,
  decision_date date NOT NULL,
  data_cutoff datetime NOT NULL,
  source varchar(16) NOT NULL DEFAULT 'EXIT_POLICY',
  parent_rule_id varchar(32) NULL,
  parent_rule_version int NULL,
  policy_json varchar(1000) NOT NULL,
  status varchar(16) NOT NULL DEFAULT 'DRAFT',
  note varchar(1000) NULL,
  created_by varchar(64) NULL,
  created_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  confirmed_by varchar(64) NULL,
  confirmed_at datetime NULL,
  PRIMARY KEY (exit_decision_id),
  UNIQUE KEY uk_qed_parent_date (parent_decision_id, decision_date),
  KEY idx_qed_account_date (account_id, decision_date),
  KEY idx_qed_status (status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='SELL/EXIT 决策：与 BUY 决策同层级';

CREATE TABLE IF NOT EXISTS quant_exit_decision_item (
  exit_decision_id varchar(40) NOT NULL,
  code varchar(16) NOT NULL,
  name varchar(64) NULL,
  held_qty int NOT NULL DEFAULT 0,
  available_qty int NOT NULL DEFAULT 0,
  buy_amount decimal(18,2) NOT NULL DEFAULT 0.00,
  buy_fees decimal(18,2) NOT NULL DEFAULT 0.00,
  avg_cost decimal(18,6) NULL,
  reference_price decimal(18,4) NULL,
  observed_price decimal(18,4) NULL,
  sell_amount decimal(18,2) NOT NULL DEFAULT 0.00,
  sell_fees decimal(18,2) NOT NULL DEFAULT 0.00,
  net_return decimal(14,6) NULL,
  action varchar(16) NOT NULL,
  exit_reason varchar(32) NULL,
  detail_json longtext NULL,
  PRIMARY KEY (exit_decision_id, code),
  KEY idx_qedi_action (exit_decision_id, action)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='SELL/EXIT 决策逐股证据：持有数量/实际成本/开盘观察/阈值/动作';
