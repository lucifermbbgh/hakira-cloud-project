-- ============================================================
-- PHASE-03 批处理对账：运行记录与规则结果
-- 目标库：hakira_ledger（db-init 会替换 schema）
-- ============================================================
USE hakira_ledger;

CREATE TABLE IF NOT EXISTS `reconciliation_run` (
  `run_id`     varchar(32) NOT NULL,
  `start_time` datetime    NOT NULL,
  `end_time`   datetime    NULL,
  `rule_count` int         NOT NULL DEFAULT 0,
  `hit_count`  int         NOT NULL DEFAULT 0,
  `status`     varchar(16) NOT NULL,
  PRIMARY KEY (`run_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='对账运行记录';

CREATE TABLE IF NOT EXISTS `reconciliation_result` (
  `id`         bigint       NOT NULL AUTO_INCREMENT,
  `run_id`     varchar(32)  NOT NULL,
  `rule_code`  varchar(32)  NOT NULL,
  `rule_name`  varchar(64)  NOT NULL,
  `status`     varchar(16)  NOT NULL COMMENT 'PASS/FAIL',
  `hit_count`  int          NOT NULL DEFAULT 0,
  `detail`     varchar(1000) NULL,
  `created_at` datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_run_id` (`run_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='对账规则结果';
