-- ============================================================
-- PHASE2-19 量化决策记录与 T+1 复盘
--   quant_decision：买前决策卡（冻结 run / 规则版本 / 数据截止 / 退出政策）
--   quant_decision_item：选股明细（rank/score/权重/计划数量/参考价）
--   quant_decision_review：T+1 复盘（费后收益/基准超额/MAE/MFE/开盘 gap/后续观点）
--   交易关联：trade_order.strategy = decision_id（不新增关系表）
-- ============================================================
USE hakira_ledger;

CREATE TABLE IF NOT EXISTS quant_decision (
  decision_id varchar(40) NOT NULL,
  account_id varchar(32) NOT NULL,
  decision_date date NOT NULL,
  data_cutoff datetime NOT NULL,
  rule_id varchar(32) NOT NULL,
  rule_version int NOT NULL,
  run_id varchar(40) NOT NULL,
  total_budget decimal(18,2) NOT NULL,
  max_items int NULL,
  exit_policy_json varchar(500) NULL,
  status varchar(16) NOT NULL DEFAULT 'DRAFT',
  note varchar(1000) NULL,
  created_by varchar(64) NULL,
  created_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (decision_id),
  KEY idx_qd_account_date (account_id, decision_date),
  KEY idx_qd_run (run_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE2-19 量化决策卡';

CREATE TABLE IF NOT EXISTS quant_decision_item (
  decision_id varchar(40) NOT NULL,
  code varchar(16) NOT NULL,
  name varchar(64) NULL,
  rank_no int NULL,
  score decimal(8,2) NULL,
  triggered tinyint(1) NOT NULL DEFAULT 0,
  target_weight decimal(8,4) NULL,
  planned_qty int NULL,
  reference_price decimal(18,4) NULL,
  estimated_amount decimal(18,2) NULL,
  PRIMARY KEY (decision_id, code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE2-19 决策选股明细';

CREATE TABLE IF NOT EXISTS quant_decision_review (
  review_id varchar(40) NOT NULL,
  decision_id varchar(40) NOT NULL,
  review_date date NOT NULL,
  buy_amount decimal(18,2) NOT NULL DEFAULT 0,
  sell_amount decimal(18,2) NOT NULL DEFAULT 0,
  fees decimal(18,2) NOT NULL DEFAULT 0,
  gross_pnl decimal(18,2) NOT NULL DEFAULT 0,
  net_pnl decimal(18,2) NOT NULL DEFAULT 0,
  net_return decimal(14,6) NULL,
  benchmark_return decimal(14,6) NULL,
  excess_return decimal(14,6) NULL,
  mae decimal(14,6) NULL,
  mfe decimal(14,6) NULL,
  open_gap_pct decimal(14,6) NULL,
  win tinyint(1) NOT NULL DEFAULT 0,
  exit_reason varchar(32) NULL,
  follow_up varchar(16) NULL,
  follow_up_note varchar(1000) NULL,
  detail_json longtext NULL,
  created_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (review_id),
  UNIQUE KEY uk_qdr_decision (decision_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE2-19 决策 T+1 复盘';
