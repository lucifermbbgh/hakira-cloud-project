-- ============================================================
-- PHASE2-16 SIM-001 多品类持仓样例：补充可交易 ETF 标的（trade_instrument 词典）
-- 原字典仅有 510300/600000；以下 6 只从 market_instrument 复制交易参数，仅加词典，不入账
-- 幂等：INSERT IGNORE；已加入 scripts/db-init.sh 与目录约定
-- ============================================================
USE hakira_ledger;

INSERT IGNORE INTO trade_instrument
  (code, name, market, asset_class, currency, lot_size, tick_size, price_limit_pct, t_plus,
   commission_rate, commission_min, stamp_duty_rate, transfer_fee_rate, tradable)
SELECT code, name, market, asset_type, 'CNY', lot_size, tick_size, COALESCE(price_limit_pct, 10), t_plus,
       0.000250, 5.00, 0.000000, 0.000000, 1
FROM market_instrument
WHERE code IN ('159915', '510500', '510880', '511010', '512880', '518880')
  AND asset_type = 'ETF' AND status = 'ACTIVE';
