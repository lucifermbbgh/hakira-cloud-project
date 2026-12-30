package com.hakira.ledger.entry.rule;

import java.util.List;

/**
 * 审计规则目录（PHASE-19）：每条规则 = 一段只读 SQL，返回 entity_id + detail。
 * <p>
 * 不依赖 Flink：由定时任务逐条执行，命中结果写 audit_finding（幂等）。
 *
 * @author hakiraKafka
 */
public record AuditRule(String code, String name, String severity, String entityType, String sql) {

    public static final List<AuditRule> ALL = List.of(
            new AuditRule("FILL_WITHOUT_VOUCHER", "成交无凭证", "HIGH", "TRADE_FILL", """
                    SELECT f.fill_id AS entity_id,
                           CONCAT('成交 ', f.fill_id, ' 无凭证') AS detail
                    FROM trade_fill f
                    LEFT JOIN trade_voucher_link l ON l.fill_id = f.fill_id
                    WHERE l.fill_id IS NULL
                    """),
            new AuditRule("VOUCHER_WITHOUT_FILL", "凭证无成交", "HIGH", "TRADE_VOUCHER_LINK", """
                    SELECT l.fill_id AS entity_id,
                           CONCAT('凭证关联 ', l.fill_id, ' 无对应成交') AS detail
                    FROM trade_voucher_link l
                    LEFT JOIN trade_fill f ON f.fill_id = l.fill_id
                    WHERE f.fill_id IS NULL
                    """),
            new AuditRule("NEGATIVE_CASH", "账户现金为负", "CRITICAL", "TRADE_ACCOUNT", """
                    SELECT account_id AS entity_id,
                           CONCAT('账户 ', account_id, ' 现金为负: ', cash_total) AS detail
                    FROM trade_account
                    WHERE cash_total < 0
                    """),
            new AuditRule("COST_MISMATCH", "持仓成本与账簿不符", "HIGH", "GLOBAL", """
                    SELECT 'GLOBAL' AS entity_id,
                           CONCAT('1101 账簿余额=', j.balance, ', 持仓成本=', p.cost,
                                  ', 差额=', j.balance - p.cost) AS detail
                    FROM (SELECT COALESCE(SUM(debit_amount - credit_amount), 0) AS balance
                          FROM journal_entry_line WHERE subject_code = '1101') j
                    CROSS JOIN (SELECT COALESCE(SUM(cost_amount), 0) AS cost FROM trade_position) p
                    WHERE ABS(j.balance - p.cost) > 0.005
                    """),
            new AuditRule("CROSS_PERIOD", "成交与凭证跨期", "MEDIUM", "TRADE_FILL", """
                    SELECT f.fill_id AS entity_id,
                           CONCAT('成交日 ', f.trade_date, ' 与凭证日 ', e.entry_date, ' 跨期') AS detail
                    FROM trade_fill f
                    JOIN trade_voucher_link l ON l.fill_id = f.fill_id
                    JOIN journal_entry e ON e.entry_id = l.entry_id
                    WHERE DATE_FORMAT(f.trade_date, '%Y%m') <> DATE_FORMAT(e.entry_date, '%Y%m')
                    """),
            new AuditRule("DUPLICATE_VOUCHER", "凭证号重复", "HIGH", "JOURNAL_ENTRY", """
                    SELECT voucher_no AS entity_id,
                           CONCAT('凭证号 ', voucher_no, ' 重复 ', COUNT(*), ' 次') AS detail
                    FROM journal_entry
                    GROUP BY voucher_no
                    HAVING COUNT(*) > 1
                    """),
            new AuditRule("CASH_MISMATCH", "账户现金与账簿不符", "HIGH", "TRADE_ACCOUNT", """
                    SELECT a.account_id AS entity_id,
                           CONCAT('账户现金=', a.cash_total, ', 该账户 1002 账簿余额=', COALESCE(l.balance, 0),
                                  ', 差额=', a.cash_total - COALESCE(l.balance, 0)) AS detail
                    FROM trade_account a
                    LEFT JOIN (
                        SELECT x.account_id, SUM(x.amt) AS balance
                        FROM (
                            SELECT COALESCE(
                                       (SELECT MAX(ax.value_code) FROM journal_entry_line_aux ax
                                        WHERE ax.line_id = jl.line_id AND ax.dimension_code = 'TRADE_ACCOUNT'),
                                       f.account_id,
                                       -- 历史期初凭证 PZ-OPEN-001 无 account 辅助核算；其 200000 元
                                       -- 与唯一账户 SIM-001 initial_cash 一致。仅此单据使用明确归属。
                                       CASE WHEN je.voucher_no = 'PZ-OPEN-001' THEN 'SIM-001' END
                                   ) AS account_id,
                                   jl.debit_amount - jl.credit_amount AS amt
                            FROM journal_entry_line jl
                            JOIN journal_entry je ON je.entry_id = jl.entry_id
                            LEFT JOIN trade_voucher_link tvl ON tvl.entry_id = je.entry_id
                            LEFT JOIN trade_fill f ON f.fill_id = tvl.fill_id
                            WHERE jl.subject_code = '1002'
                        ) x
                        WHERE x.account_id IS NOT NULL
                        GROUP BY x.account_id
                    ) l ON l.account_id = a.account_id
                    WHERE ABS(a.cash_total - COALESCE(l.balance, 0)) > 0.005
                    """),
            new AuditRule("BIG_AMOUNT", "大额成交", "MEDIUM", "TRADE_FILL", """
                    SELECT f.fill_id AS entity_id,
                           CONCAT('大额成交 ', f.amount, '（阈值 1000000）') AS detail
                    FROM trade_fill f
                    WHERE f.amount >= 1000000
                    """)
    );
}
