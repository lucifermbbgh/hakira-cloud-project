-- ============================================================
-- PHASE2-05 接口验收样例（仅测试用，不是 AkShare 采集结果）
-- 使用：mysql ... hakira_ledger_dev < file/phase2_market_sample.sql
-- 清理：DELETE ... WHERE batch_id='SAMPLE';
-- ============================================================

USE hakira_ledger;

INSERT INTO market_calendar(trade_date, prev_trade_date, next_trade_date, is_open) VALUES
('2026-12-14', '2026-12-11', '2026-12-15', 1),
('2026-12-15', '2026-12-14', '2026-12-16', 1),
('2026-12-16', '2026-12-15', NULL, 1)
ON DUPLICATE KEY UPDATE is_open = VALUES(is_open);

INSERT INTO market_instrument(code, name, market, board, asset_type, lot_size, tick_size, price_limit_pct, t_plus, status) VALUES
('600000', '浦发银行', 'SSE', '主板', 'STOCK', 100, 0.01, 10.00, 1, 'ACTIVE'),
('510300', '沪深300ETF', 'SSE', 'ETF', 'ETF', 100, 0.001, 10.00, 1, 'ACTIVE')
ON DUPLICATE KEY UPDATE name=VALUES(name), status=VALUES(status);

INSERT INTO market_daily_bar(code, trade_date, open, high, low, close, pre_close, volume, amount, trade_status, batch_id) VALUES
('600000', '2026-12-15', 10.0000, 10.2000, 9.9800, 10.1500, 10.0000, 1234567, 12500000.00, 'NORMAL', 'SAMPLE'),
('600000', '2026-12-16', 10.1500, 10.3000, 10.1000, 10.2500, 10.1500, 987654, 10100000.00, 'NORMAL', 'SAMPLE')
ON DUPLICATE KEY UPDATE batch_id=VALUES(batch_id);

INSERT INTO market_collect_job(job_type, status, batch_id, fetched_rows, inserted_rows, started_at, finished_at)
VALUES ('SAMPLE', 'SUCCESS', 'SAMPLE', 2, 2, NOW(), NOW());

INSERT INTO market_dataset(data_type, date_from, date_to, row_count, quality_status, batch_id)
VALUES ('DAILY', '2026-12-15', '2026-12-16', 2, 'PENDING', 'SAMPLE');
