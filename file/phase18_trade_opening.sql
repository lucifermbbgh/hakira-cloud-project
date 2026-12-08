-- ============================================================
-- 模拟账户期初资金凭证（幂等）
-- 说明：账户 20 万初始资金必须有来源，否则 1002 余额与账户现金无法对平
-- ============================================================
USE hakira_ledger;

INSERT INTO journal_entry(entry_id, entry_date, voucher_no, description, total_debit, total_credit, status, version)
SELECT '20260101000000000001', '2026-01-01', 'PZ-OPEN-001', '模拟账户期初资金', 200000.00, 200000.00, 'POSTED', 0
WHERE NOT EXISTS (SELECT 1 FROM journal_entry WHERE entry_id = '20260101000000000001');

INSERT INTO journal_entry_line(entry_id, entry_date, line_no, subject_code, subject_name, description, debit_amount, credit_amount)
SELECT '20260101000000000001', '2026-01-01', 1, '1002', '银行存款', '期初资金', 200000.00, 0.00
WHERE NOT EXISTS (SELECT 1 FROM journal_entry_line WHERE entry_id = '20260101000000000001' AND line_no = 1);

INSERT INTO journal_entry_line(entry_id, entry_date, line_no, subject_code, subject_name, description, debit_amount, credit_amount)
SELECT '20260101000000000001', '2026-01-01', 2, '4001', '实收资本', '期初资金', 0.00, 200000.00
WHERE NOT EXISTS (SELECT 1 FROM journal_entry_line WHERE entry_id = '20260101000000000001' AND line_no = 2);
