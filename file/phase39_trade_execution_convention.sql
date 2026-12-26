-- ============================================================
-- PHASE3-01 模拟执行口径统一：trade_order 执行时机 + 信号日
--   execution_policy VARCHAR(16) NULL：NEXT_OPEN=信号日次一交易日开盘；NULL=legacy 既有行为
--   signal_date      DATE        NULL：信号日 T（NEXT_OPEN 必填）
-- 既有行不改：新列 NULL 即 legacy；MySQL 8 支持 ADD COLUMN IF NOT EXISTS，
-- 这里沿用 phase29/phase30 的 information_schema 判列 + 动态 ALTER 写法，可重复执行。
-- ============================================================

USE hakira_ledger;

DROP PROCEDURE IF EXISTS phase39_add_col;
DELIMITER $$
CREATE PROCEDURE phase39_add_col(IN p_col VARCHAR(64), IN p_ddl VARCHAR(1000))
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

CALL phase39_add_col('execution_policy', 'ALTER TABLE trade_order ADD COLUMN execution_policy VARCHAR(16) NULL COMMENT ''执行时机：NEXT_OPEN=信号日次一交易日开盘；NULL=legacy 既有行为'' AFTER tif');
CALL phase39_add_col('signal_date', 'ALTER TABLE trade_order ADD COLUMN signal_date DATE NULL COMMENT ''信号日 T（execution_policy=NEXT_OPEN 时必填）'' AFTER execution_policy');
DROP PROCEDURE IF EXISTS phase39_add_col;

SET @idx_exists = (SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'trade_order' AND index_name = 'idx_trade_order_policy');
SET @idx_sql = IF(@idx_exists = 0, 'ALTER TABLE trade_order ADD INDEX idx_trade_order_policy (execution_policy, status, trade_date)', 'SELECT 1');
PREPARE s FROM @idx_sql;
EXECUTE s;
DEALLOCATE PREPARE s;

-- 说明：不回填历史行；execution_policy IS NULL 即 legacy（trade_date 即执行日，GTC/DAY 原样）。
