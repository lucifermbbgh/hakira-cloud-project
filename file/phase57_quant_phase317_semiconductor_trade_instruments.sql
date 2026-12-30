-- PHASE3-17: SW21-SEMI static research pool needs trade_instrument seeds (TradeOrderService validates trade_instrument).
-- This is a static 2026-12-30 research universe, not point-in-time membership.
USE hakira_ledger;

INSERT IGNORE INTO trade_instrument
  (code, name, market, asset_class, currency, lot_size, tick_size, price_limit_pct, t_plus,
   commission_rate, commission_min, stamp_duty_rate, transfer_fee_rate, tradable)
SELECT mi.code, mi.name, mi.market, mi.asset_type, 'CNY', mi.lot_size, mi.tick_size,
       COALESCE(mi.price_limit_pct, 10), mi.t_plus, 0.000250, 5.00, 0.000500, 0.000010, 1
FROM market_instrument mi
JOIN quant_industry_member m ON m.code = mi.code AND m.industry_code = 'SW21-SEMI'
WHERE mi.asset_type = 'STOCK' AND mi.status = 'ACTIVE'
  AND m.as_of_date = (SELECT MAX(x.as_of_date) FROM quant_industry_member x WHERE x.industry_code = 'SW21-SEMI')
  AND mi.code NOT IN (SELECT code FROM trade_instrument);
