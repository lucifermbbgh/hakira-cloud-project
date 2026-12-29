-- ============================================================
-- PHASE3 量化研究：银行行业研究池（行业名录补齐）
--   注意：这是按 A 股名称包含“银行”的 38 只 ACTIVE 银行股研究池（source=bank_name_pool_20261229），
--   不是官方申万 SW21-BANK 快照（当前官方快照仅有 9 只）。不修改官方快照表。
-- ============================================================
USE hakira_ledger;

INSERT INTO quant_industry_node(standard_code, industry_code, industry_name, level, parent_code)
VALUES ('SW2021','SW21-BANK','银行',1,NULL)
ON DUPLICATE KEY UPDATE industry_name=VALUES(industry_name), level=VALUES(level), parent_code=VALUES(parent_code);

INSERT IGNORE INTO quant_industry_member(standard_code, code, industry_code, as_of_date, source)
SELECT 'SW2021', m.code, 'SW21-BANK', '2026-12-29', 'bank_name_pool_20261229'
FROM market_instrument m
WHERE m.asset_type='STOCK' AND m.status='ACTIVE' AND m.name LIKE '%银行%'
  AND m.name NOT REGEXP 'ST|退';

-- 银行评分规则：与 QR-MED-SCORE-V1 相同 5 指标与权重/topN；只把行业换为 SW21-BANK。
INSERT IGNORE INTO quant_rule(rule_id, rule_name, rule_type, logic_op, industry_code, description, version, top_n, status, created_by)
VALUES ('QR-BANK-SCORE-V1', '银行趋势质量评分（评分式 v0.1）', 'SCORE', 'AND', 'SW21-BANK',
        '趋势强度30 + 20日动量25 + 低波动20 + 流动性15 + RSI健康10；同日横截面百分位后加权，取TopN（银行名称研究池，与医药同公式）',
        1, 10, 'ACTIVE', 'seed');
INSERT IGNORE INTO quant_rule_item(rule_id, seq, metric_code, weight)
VALUES ('QR-BANK-SCORE-V1', 1, 'TREND_STRENGTH', 30.00),
       ('QR-BANK-SCORE-V1', 2, 'ROC20', 25.00),
       ('QR-BANK-SCORE-V1', 3, 'VOL20', 20.00),
       ('QR-BANK-SCORE-V1', 4, 'AMT20', 15.00),
       ('QR-BANK-SCORE-V1', 5, 'RSI14', 10.00);

-- 交易域标的白名单：TradeOrderService 校验 trade_instrument，而 quant 行业池只看 market_instrument。
INSERT IGNORE INTO trade_instrument(code,name,market,asset_class,currency,lot_size,tick_size,price_limit_pct,t_plus,commission_rate,commission_min,stamp_duty_rate,transfer_fee_rate,tradable)
SELECT code,name,market,asset_type,'CNY',lot_size,tick_size,COALESCE(price_limit_pct,10),t_plus,0.000250,5.00,0.000000,0.000010,1
FROM market_instrument
WHERE asset_type='STOCK' AND status='ACTIVE' AND name LIKE '%银行%'
  AND code NOT IN (SELECT code FROM trade_instrument);
