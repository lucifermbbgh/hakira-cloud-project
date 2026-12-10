-- ============================================================
-- PHASE-10 报表模板：利润表行次-科目映射
-- 目标库：hakira_ledger（db-init 会替换 schema）
-- ============================================================
USE hakira_ledger;

CREATE TABLE IF NOT EXISTS `report_template` (
  `id`            bigint       NOT NULL AUTO_INCREMENT,
  `report_code`   varchar(32)  NOT NULL COMMENT '报表编码，如 INCOME_STATEMENT',
  `line_code`     varchar(64)  NOT NULL COMMENT '行次编码/响应字段名',
  `line_name`     varchar(64)  NOT NULL COMMENT '行次名称',
  `subject_codes` varchar(500) NOT NULL COMMENT '科目编码，逗号分隔',
  `sort`          int          NOT NULL DEFAULT 0,
  `status`        tinyint      NOT NULL DEFAULT 1,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_report_line` (`report_code`, `line_code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='报表模板';

INSERT INTO `report_template` (`report_code`,`line_code`,`line_name`,`subject_codes`,`sort`,`status`) VALUES
 ('INCOME_STATEMENT','operatingRevenue','营业收入','6001,6051',1,1),
 ('INCOME_STATEMENT','operatingCost','营业成本','6401,6402',2,1),
 ('INCOME_STATEMENT','taxSurcharge','税金及附加','6403',3,1),
 ('INCOME_STATEMENT','sellingExpense','销售费用','6601',4,1),
 ('INCOME_STATEMENT','adminExpense','管理费用','6602',5,1),
 ('INCOME_STATEMENT','financeExpense','财务费用','6603',6,1),
 ('INCOME_STATEMENT','investmentIncome','投资收益','6111',7,1),
 ('INCOME_STATEMENT','nonOperatingIncome','营业外收入','6301',8,1),
 ('INCOME_STATEMENT','nonOperatingExpense','营业外支出','6711',9,1),
 ('INCOME_STATEMENT','incomeTax','所得税费用','6801',10,1)
ON DUPLICATE KEY UPDATE `line_name`=VALUES(`line_name`), `subject_codes`=VALUES(`subject_codes`),
 `sort`=VALUES(`sort`), `status`=VALUES(`status`);
