-- ============================================================
-- 旧版报表取数模板表（保留表结构，不再预置旧模板）
-- 新系统模板见 file/report-templates/quant-cas-v1/
-- ============================================================
USE hakira_ledger;

CREATE TABLE IF NOT EXISTS `report_template` (
  `id`            bigint       NOT NULL AUTO_INCREMENT,
  `report_code`   varchar(32)  NOT NULL COMMENT '报表编码（旧取数模板兼容）',
  `line_code`     varchar(64)  NOT NULL COMMENT '行次编码',
  `line_name`     varchar(64)  NOT NULL COMMENT '行次名称',
  `subject_codes` varchar(500) NOT NULL COMMENT '科目编码，逗号分隔',
  `sort`          int          NOT NULL DEFAULT 0,
  `status`        tinyint      NOT NULL DEFAULT 1,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_report_line` (`report_code`, `line_code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='旧版报表取数模板（新模板见 file/report-templates）';
