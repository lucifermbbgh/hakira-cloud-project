-- ============================================================
-- 报表导出审计（PHASE1-10）
-- ============================================================
USE hakira_ledger;

CREATE TABLE IF NOT EXISTS `report_export_log` (
  `id`          bigint       NOT NULL AUTO_INCREMENT,
  `report_type` varchar(32)  NOT NULL,
  `period`      varchar(8)   NOT NULL,
  `template_id` varchar(64)  NULL,
  `format`      varchar(16)  NOT NULL,
  `operator`    varchar(64)  NOT NULL,
  `ip`          varchar(64)  NULL,
  `status`      varchar(16)  NOT NULL,
  `error_msg`   varchar(500) NULL,
  `created_at`  datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_export_time` (`created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='报表导出审计';
