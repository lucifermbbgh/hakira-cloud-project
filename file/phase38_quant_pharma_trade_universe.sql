-- PHASE2-19 让 quant 的 79 只医药种子股成为可交易标的（真实 trade 流程用）
-- 从 market_instrument 复制交易参数；幂等 INSERT IGNORE
USE hakira_ledger;

INSERT IGNORE INTO trade_instrument
  (code, name, market, asset_class, currency, lot_size, tick_size, price_limit_pct, t_plus,
   commission_rate, commission_min, stamp_duty_rate, transfer_fee_rate, tradable)
SELECT mi.code, mi.name, mi.market, mi.asset_type, 'CNY', mi.lot_size, mi.tick_size,
       COALESCE(mi.price_limit_pct, 10), mi.t_plus, 0.000250, 5.00, 0.000500, 0.000010, 1
FROM market_instrument mi
JOIN quant_industry_member m ON m.code = mi.code AND m.standard_code = 'SW2021'
WHERE mi.asset_type = 'STOCK' AND mi.status = 'ACTIVE'
  AND m.as_of_date = (SELECT MAX(x.as_of_date) FROM quant_industry_member x WHERE x.standard_code = 'SW2021');
