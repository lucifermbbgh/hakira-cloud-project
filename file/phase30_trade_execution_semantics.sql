-- ============================================================
-- PHASE2-12 交易执行语义补全
--  trade_order: filled_amount / avg_fill_price
--  auxiliary_dimension/auxiliary_value: TRADE_ACCOUNT（交易账户辅助核算维度）
-- ============================================================

USE hakira_ledger;

DROP PROCEDURE IF EXISTS phase30_add_col;
DELIMITER $$
CREATE PROCEDURE phase30_add_col(IN p_col VARCHAR(64), IN p_ddl VARCHAR(1000))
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

CALL phase30_add_col('filled_amount', 'ALTER TABLE trade_order ADD COLUMN filled_amount decimal(18,2) NOT NULL DEFAULT 0.00 COMMENT \'累计成交金额\' AFTER filled_qty');
CALL phase30_add_col('avg_fill_price', 'ALTER TABLE trade_order ADD COLUMN avg_fill_price decimal(18,6) NULL COMMENT \'成交均价\' AFTER filled_amount');
DROP PROCEDURE IF EXISTS phase30_add_col;

INSERT IGNORE INTO auxiliary_dimension(dimension_code, dimension_name, status)
VALUES ('TRADE_ACCOUNT', '交易账户', 'ACTIVE');

INSERT IGNORE INTO auxiliary_value(dimension_code, value_code, value_name, status)
SELECT 'TRADE_ACCOUNT', account_id, name, 'ACTIVE' FROM trade_account;
