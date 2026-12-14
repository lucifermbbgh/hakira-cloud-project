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
                           CONCAT('账户现金=', a.cash_total, ', 1002 余额=', j.balance,
                                  ', 差额=', a.cash_total - j.balance) AS detail
                    FROM trade_account a
                    CROSS JOIN (SELECT COALESCE(SUM(debit_amount - credit_amount), 0) AS balance
                                FROM journal_entry_line WHERE subject_code = '1002') j
                    WHERE ABS(a.cash_total - j.balance) > 0.005
                    """),
            new AuditRule("BIG_AMOUNT", "大额成交", "MEDIUM", "TRADE_FILL", """
                    SELECT f.fill_id AS entity_id,
                           CONCAT('大额成交 ', f.amount, '（阈值 1000000）') AS detail
                    FROM trade_fill f
                    WHERE f.amount >= 1000000
                    """)
    );
}
