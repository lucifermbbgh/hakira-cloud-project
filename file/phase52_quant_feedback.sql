-- ============================================================
-- PHASE3-12 v0.2 feedback layer: materialized per-scope, per-window
-- trading outcome feedback metrics. Read-only evidence for future rules.
-- Do NOT modify v1 quant rules or create decisions/orders here.
-- ============================================================
USE hakira_ledger;

CREATE TABLE IF NOT EXISTS quant_feedback_daily (
  account_id varchar(32) NOT NULL,
  as_of_date date NOT NULL,
  scope_type varchar(16) NOT NULL,
  scope_id varchar(64) NOT NULL,
  window_days int NOT NULL,
  metric_code varchar(64) NOT NULL,
  metric_value decimal(24,8) NULL,
  sample_count int NOT NULL DEFAULT 0,
  source_review_ids json NULL,
  source_digest char(64) NULL,
  from_date date NULL,
  to_date date NULL,
  computed_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  computed_by varchar(64) NULL,
  PRIMARY KEY (account_id, as_of_date, scope_type, scope_id, window_days, metric_code),
  KEY idx_qfd_scope (scope_type, scope_id, as_of_date, window_days)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE3-12 交易反馈指标（as-of 可回放；STOCK/INDUSTRY；样本不足 value NULL）';