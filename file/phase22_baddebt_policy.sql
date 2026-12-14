-- ============================================================
-- 坏账计提政策（按账龄段配置）
-- 目标库：hakira_ledger（db-init 会替换 schema）
-- 幂等：可重复执行
-- ============================================================
USE hakira_ledger;

CREATE TABLE IF NOT EXISTS `baddebt_policy` (
  `id`          bigint       NOT NULL AUTO_INCREMENT,
  `bucket_name` varchar(20)  NOT NULL COMMENT '账龄段名称',
  `min_days`    int          NOT NULL COMMENT '最小天数（含）',
  `max_days`    int          NOT NULL COMMENT '最大天数（含）',
  `rate`        decimal(6,4) NOT NULL COMMENT '计提比例',
  `sort`        int          NOT NULL DEFAULT 0,
  `status`      tinyint      NOT NULL DEFAULT 1,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_bucket_name` (`bucket_name`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='坏账计提政策';

INSERT INTO `baddebt_policy` (`bucket_name`,`min_days`,`max_days`,`rate`,`sort`,`status`) VALUES
 ('1年内',0,365,0.0500,1,1),
 ('1-2年',366,730,0.1000,2,1),
 ('2-3年',731,1095,0.3000,3,1),
 ('3年以上',1096,99999,0.5000,4,1)
ON DUPLICATE KEY UPDATE `min_days`=VALUES(`min_days`), `max_days`=VALUES(`max_days`),
 `rate`=VALUES(`rate`), `sort`=VALUES(`sort`), `status`=VALUES(`status`);
