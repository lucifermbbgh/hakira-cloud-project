-- ============================================================
-- PHASE2-10 委托管理（订单生命周期）：trade_order 扩展列
-- 兼容既有成交入账生成的 trade_order 行（source 默认 FILL，tif 默认 GTC）
-- 幂等：用 information_schema 判断后动态 ALTER（可重复执行）
-- ============================================================

USE hakira_ledger;

DROP PROCEDURE IF EXISTS phase29_add_col;
DELIMITER $$
CREATE PROCEDURE phase29_add_col(IN p_col VARCHAR(64), IN p_ddl VARCHAR(1000))
BEGIN
  IF NOT EXISTS (SELECT 1 FROM information_schema.columns
                 WHERE table_schema = DATABASE() AND table_name = 'trade_order' AND column_name = p_col) THEN
    SET @ddl = p_ddl;
    PREPARE s FROM @ddl;
    EXECUTE s;
    DEALLOCATE PREPARE s;
  END IF;
END$$
DELIMITER ;

CALL phase29_add_col('source', 'ALTER TABLE trade_order ADD COLUMN source VARCHAR(16) NOT NULL DEFAULT ''FILL'' COMMENT ''来源: FILL 成交入账 / MANUAL 手工委托 / STRATEGY 策略委托'' AFTER status');
CALL phase29_add_col('strategy', 'ALTER TABLE trade_order ADD COLUMN strategy VARCHAR(64) NULL COMMENT ''策略名（策略委托）'' AFTER source');
CALL phase29_add_col('tif', 'ALTER TABLE trade_order ADD COLUMN tif VARCHAR(8) NOT NULL DEFAULT ''GTC'' COMMENT ''有效期: GTC 撤销前有效 / DAY 当日有效'' AFTER strategy');
CALL phase29_add_col('portfolio_id', 'ALTER TABLE trade_order ADD COLUMN portfolio_id VARCHAR(32) NULL COMMENT ''风控组合 ID（可选）'' AFTER tif');
CALL phase29_add_col('created_by', 'ALTER TABLE trade_order ADD COLUMN created_by VARCHAR(64) NULL COMMENT ''创建人（X-User-Name）'' AFTER portfolio_id');
CALL phase29_add_col('updated_at', 'ALTER TABLE trade_order ADD COLUMN updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT ''更新时间'' AFTER create_time');

DROP PROCEDURE IF EXISTS phase29_add_col;

SET @idx_exists = (SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'trade_order' AND index_name = 'idx_trade_order_status_date');
SET @idx_sql = IF(@idx_exists = 0, 'ALTER TABLE trade_order ADD INDEX idx_trade_order_status_date (status, trade_date)', 'SELECT 1');
PREPARE s FROM @idx_sql;
EXECUTE s;
DEALLOCATE PREPARE s;
