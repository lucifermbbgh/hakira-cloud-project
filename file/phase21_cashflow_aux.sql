-- ============================================================
-- PHASE-21：现金流量辅助核算回填（一次性补丁，幂等）
-- 交易凭证的 1002 现金行 → 投资活动 CF002
-- 期初资金凭证 → 筹资活动 CF003
-- ============================================================
USE hakira_ledger;

INSERT INTO journal_entry_line_aux(line_id, dimension_code, value_code)
SELECT l.line_id, 'CASH_FLOW', 'CF002'
FROM journal_entry_line l
JOIN trade_voucher_link vl ON vl.entry_id = l.entry_id
WHERE l.subject_code = '1002'
  AND NOT EXISTS (SELECT 1 FROM journal_entry_line_aux a
                  WHERE a.line_id = l.line_id AND a.dimension_code = 'CASH_FLOW');

INSERT INTO journal_entry_line_aux(line_id, dimension_code, value_code)
SELECT l.line_id, 'CASH_FLOW', 'CF003'
FROM journal_entry_line l
WHERE l.entry_id = '20260101000000000001' AND l.subject_code = '1002'
  AND NOT EXISTS (SELECT 1 FROM journal_entry_line_aux a
                  WHERE a.line_id = l.line_id AND a.dimension_code = 'CASH_FLOW');
