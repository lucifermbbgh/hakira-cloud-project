-- PHASE3-16: immutable feedbackUse snapshot for BUY decisions (validation gated; no APPLIED/EXCLUDED while validation insufficient)
USE hakira_ledger;

CREATE TABLE IF NOT EXISTS quant_decision_feedback_snapshot (
  decision_id varchar(40) NOT NULL,
  account_id varchar(32) NULL,
  rule_id varchar(32) NULL,
  rule_version int NULL,
  decision_date date NULL,
  as_of_date date NULL,
  feedback_use varchar(24) NOT NULL,
  feedback_profile_version varchar(64) NULL,
  validation_status varchar(24) NULL,
  validation_id varchar(48) NULL,
  reason_text varchar(1000) NOT NULL,
  metrics_json json NULL,
  policy_version varchar(64) NULL,
  created_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  created_by varchar(64) NULL,
  PRIMARY KEY (decision_id),
  KEY idx_qdfs_account_date (account_id, decision_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE3-16 决策 feedbackUse 快照（只插入，不更新；当前验证门禁只允许 OBSERVED_ONLY/NOT_APPLICABLE）';
