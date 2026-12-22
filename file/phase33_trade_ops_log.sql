-- ============================================================
-- PHASE2-14 交易操作可观测性：trade_ops_log（订单/开户/策略发布的细粒度操作流水）
-- ============================================================
USE hakira_ledger;

CREATE TABLE IF NOT EXISTS trade_ops_log (
  id            bigint       NOT NULL AUTO_INCREMENT,
  occurred_at   datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  operator      varchar(64)  NULL,
  action        varchar(32)  NOT NULL,
  entity_type   varchar(32)  NULL,
  entity_id     varchar(64)  NULL,
  detail        varchar(1000) NULL,
  PRIMARY KEY (id),
  KEY idx_trade_ops_log_time (occurred_at),
  KEY idx_trade_ops_log_action (action, occurred_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE2-14 交易操作审计/可观测性日志';
