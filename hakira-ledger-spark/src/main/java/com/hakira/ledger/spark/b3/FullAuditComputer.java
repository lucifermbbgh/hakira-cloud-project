package com.hakira.ledger.spark.b3;

import org.apache.spark.sql.Column;
import org.apache.spark.sql.Dataset;
import org.apache.spark.sql.Row;
import org.apache.spark.sql.SparkSession;

import java.math.BigDecimal;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.apache.spark.sql.functions.col;

/** 全量审计 8 条规则（Spark SQL 读取；MySQL 字段语义）。findings 的 subject_id 一律裸值。 */
public final class FullAuditComputer {
    private FullAuditComputer() {}

    private static final BigDecimal TOLERANCE = new BigDecimal("0.005");

    public static FullAuditResult compute(SparkSession spark, B3Db.Settings db, LocalDate T, LocalDateTime observedAt) {
        loadViews(spark, db);

        List<AuditFinding> findings = new ArrayList<>();
        Map<String, Long> checked = new LinkedHashMap<>();
        Map<String, Long> hits = new LinkedHashMap<>();
        for (FullAuditCatalog.Rule r : FullAuditCatalog.RULES) { checked.put(r.ruleCode(), 0L); hits.put(r.ruleCode(), 0L); }

        long fillCount = spark.table("trade_fill").count();
        long accountCount = spark.table("trade_account").count();
        checked.put("BIG_AMOUNT", fillCount);
        checked.put("FILL_WITHOUT_VOUCHER", fillCount);
        checked.put("NEGATIVE_CASH", accountCount);
        checked.put("VOUCHER_WITHOUT_FILL", spark.table("trade_voucher_link").count());
        checked.put("COST_MISMATCH", 1L);
        checked.put("CASH_MISMATCH", accountCount);

        // 1. BIG_AMOUNT
        for (Row row : spark.sql("SELECT fill_id, account_id, code, amount, trade_date FROM trade_fill WHERE amount >= 1000000").collectAsList()) {
            String id = str(row, "fill_id");
            String amount = decStr(row, "amount");
            LocalDate td = date(row, "trade_date");
            Map<String, Object> ev = map(
                    "amount", amount, "threshold", "1000000", "accountId", str(row, "account_id"),
                    "code", str(row, "code"), "tradeDate", str(td));
            add(findings, rule("BIG_AMOUNT"), id, td,
                    "大额成交 " + id + "：amount=" + amount + " ≥ 1000000", ev);
        }

        // 2. FILL_WITHOUT_VOUCHER
        for (Row row : spark.sql("SELECT f.fill_id, f.account_id, f.code, f.amount, f.trade_date " +
                "FROM trade_fill f LEFT JOIN trade_voucher_link l ON l.fill_id=f.fill_id WHERE l.fill_id IS NULL").collectAsList()) {
            String id = str(row, "fill_id");
            String amount = decStr(row, "amount");
            LocalDate td = date(row, "trade_date");
            Map<String, Object> ev = map(
                    "amount", amount, "accountId", str(row, "account_id"), "code", str(row, "code"),
                    "tradeDate", str(td), "linkFound", false);
            add(findings, rule("FILL_WITHOUT_VOUCHER"), id, td,
                    "成交 " + id + " 无凭证（amount=" + amount + "，tradeDate=" + td + "）", ev);
        }

        // 3. NEGATIVE_CASH
        for (Row row : spark.sql("SELECT account_id, name, cash_total, cash_available, frozen_cash FROM trade_account WHERE cash_total < 0").collectAsList()) {
            String id = str(row, "account_id");
            String cash = decStr(row, "cash_total");
            Map<String, Object> ev = map("cashTotal", cash, "cashAvailable", decStr(row, "cash_available"),
                    "frozenCash", decStr(row, "frozen_cash"));
            add(findings, rule("NEGATIVE_CASH"), id, null,
                    "账户 " + id + " 现金为负：cash_total=" + cash, ev);
        }

        // 4. VOUCHER_WITHOUT_FILL
        for (Row row : spark.sql("SELECT l.fill_id, l.entry_id, l.voucher_no, l.operator " +
                "FROM trade_voucher_link l LEFT JOIN trade_fill f ON f.fill_id=l.fill_id WHERE f.fill_id IS NULL").collectAsList()) {
            String id = str(row, "fill_id");
            Map<String, Object> ev = map("fillId", id, "entryId", str(row, "entry_id"),
                    "voucherNo", str(row, "voucher_no"), "fillFound", false);
            add(findings, rule("VOUCHER_WITHOUT_FILL"), id, null,
                    "凭证关联 " + id + " 无对应成交（entryId=" + str(row, "entry_id") + "）", ev);
        }

        // 5. CROSS_PERIOD
        Dataset<Row> joined = spark.sql("SELECT f.fill_id, f.trade_date AS fill_trade_date, l.entry_id, e.entry_date, l.voucher_no " +
                "FROM trade_fill f JOIN trade_voucher_link l ON l.fill_id=f.fill_id " +
                "JOIN journal_entry e ON e.entry_id=l.entry_id");
        checked.put("CROSS_PERIOD", joined.count());
        for (Row row : spark.sql("SELECT f.fill_id, f.trade_date AS fill_trade_date, l.entry_id, e.entry_date, l.voucher_no " +
                "FROM trade_fill f JOIN trade_voucher_link l ON l.fill_id=f.fill_id " +
                "JOIN journal_entry e ON e.entry_id=l.entry_id " +
                "WHERE YEAR(f.trade_date)*100 + MONTH(f.trade_date) <> YEAR(e.entry_date)*100 + MONTH(e.entry_date)").collectAsList()) {
            String id = str(row, "fill_id");
            LocalDate fillDate = date(row, "fill_trade_date");
            LocalDate entryDate = date(row, "entry_date");
            Map<String, Object> ev = map("fillTradeDate", str(fillDate), "entryDate", str(entryDate),
                    "entryId", str(row, "entry_id"), "voucherNo", str(row, "voucher_no"));
            add(findings, rule("CROSS_PERIOD"), id, fillDate,
                    "成交日 " + fillDate + " 与凭证日 " + entryDate + " 跨期（entryId=" + str(row, "entry_id") + "）", ev);
        }

        // 6. DUPLICATE_VOUCHER
        Dataset<Row> dupGroups = spark.sql("SELECT voucher_no, COUNT(*) AS cnt FROM journal_entry GROUP BY voucher_no HAVING COUNT(*) > 1");
        checked.put("DUPLICATE_VOUCHER", spark.sql("SELECT COUNT(*) AS c FROM (SELECT voucher_no FROM journal_entry GROUP BY voucher_no) g")
                .first().getLong(0));
        for (Row row : dupGroups.collectAsList()) {
            String rawVoucher = row.isNullAt(row.fieldIndex("voucher_no")) ? null : str(row, "voucher_no");
            String subjectId = rawVoucher == null ? "(NULL)" : rawVoucher;
            long cnt = ((Number) row.getAs("cnt")).longValue();
            Column cond = rawVoucher == null ? col("voucher_no").isNull() : col("voucher_no").equalTo(rawVoucher);
            List<Row> entries = spark.table("journal_entry")
                    .select("entry_id", "entry_date", "status")
                    .filter(cond).orderBy("entry_id").limit(50).collectAsList();
            List<Map<String, Object>> evEntries = new ArrayList<>();
            for (Row e : entries) {
                evEntries.add(map("entryId", str(e, "entry_id"), "entryDate", str(date(e, "entry_date")),
                        "status", str(e, "status")));
            }
            Map<String, Object> ev = map("voucherNo", rawVoucher, "count", cnt, "entries", evEntries,
                    "truncated", cnt > entries.size());
            add(findings, rule("DUPLICATE_VOUCHER"), subjectId, null,
                    "凭证号 " + subjectId + " 重复 " + cnt + " 次", ev);
        }

        // 7. COST_MISMATCH (global legacy predicate + byAccount evidence)
        String ledger1101 = decStrFromFirst(spark, "SELECT COALESCE(SUM(debit_amount - credit_amount), 0) AS v FROM journal_entry_line WHERE subject_code='1101'");
        String positionCost = decStrFromFirst(spark, "SELECT COALESCE(SUM(cost_amount), 0) AS v FROM trade_position");
        BigDecimal led = new BigDecimal(ledger1101);
        BigDecimal cost = new BigDecimal(positionCost);
        BigDecimal costDiff = led.subtract(cost);
        if (costDiff.abs().compareTo(TOLERANCE) > 0) {
            Map<String, Object> ev = map("ledger1101", ledger1101, "positionCost", positionCost,
                    "diff", costDiff.toPlainString(), "tolerance", "0.005", "byAccount", costByAccount(spark));
            add(findings, rule("COST_MISMATCH"), "GLOBAL", null,
                    "1101 账簿余额=" + ledger1101 + ", 持仓成本=" + positionCost + ", 差额=" + costDiff.toPlainString(), ev);
        }

        // 8. CASH_MISMATCH@2.0 (per-account, TRADE_ACCOUNT aux + SIM-001 fallback; no status filter)
        String cashSql = "WITH attributed AS (" +
                " SELECT COALESCE(aux.value_code,'SIM-001') AS account_id, SUM(l.debit_amount - l.credit_amount) AS net " +
                " FROM journal_entry_line l LEFT JOIN journal_entry_line_aux aux " +
                "   ON aux.line_id=l.line_id AND aux.dimension_code='TRADE_ACCOUNT' " +
                " WHERE l.subject_code='1002' GROUP BY COALESCE(aux.value_code,'SIM-001')" +
                "), per_account AS (SELECT account_id, SUM(net) AS ledger_1002 FROM attributed GROUP BY account_id) " +
                "SELECT a.account_id, a.cash_total, COALESCE(p.ledger_1002, 0) AS ledger_1002, " +
                "       a.cash_total - COALESCE(p.ledger_1002, 0) AS diff " +
                "FROM trade_account a LEFT JOIN per_account p ON p.account_id=a.account_id " +
                "WHERE ABS(a.cash_total - COALESCE(p.ledger_1002, 0)) > 0.005";
        for (Row row : spark.sql(cashSql).collectAsList()) {
            String id = str(row, "account_id");
            Map<String, Object> ev = map("cashTotal", decStr(row, "cash_total"),
                    "ledger1002", decStr(row, "ledger_1002"), "diff", decStr(row, "diff"),
                    "tolerance", "0.005", "accountingBasis", "TRADE_ACCOUNT_AUX_PLUS_SIM001_FALLBACK_V1");
            add(findings, rule("CASH_MISMATCH"), id, null,
                    "账户 " + id + " 现金与 1002 账簿不符：cash_total=" + decStr(row, "cash_total") +
                            ", ledger1002=" + decStr(row, "ledger_1002") + ", diff=" + decStr(row, "diff"), ev);
        }

        findings.sort(Comparator.comparingInt((AuditFinding f) -> FullAuditCatalog.orderOf(f.ruleCode()))
                .thenComparing(AuditFinding::subjectId));
        Map<String, AuditFinding> dedup = new LinkedHashMap<>();
        for (AuditFinding f : findings) dedup.putIfAbsent(f.uniqueKey(), f);
        List<AuditFinding> finalFindings = new ArrayList<>(dedup.values());
        for (AuditFinding f : finalFindings) hits.merge(f.ruleCode(), 1L, Long::sum);

        List<Map<String, Object>> ruleMetrics = new ArrayList<>();
        long totalHits = 0, dailyHits = 0, reconcileHits = 0;
        for (FullAuditCatalog.Rule r : FullAuditCatalog.RULES) {
            long hit = hits.getOrDefault(r.ruleCode(), 0L);
            totalHits += hit;
            if (FullAuditCatalog.DAILY_ANOMALY.equals(r.deliveryClass())) dailyHits += hit;
            else reconcileHits += hit;
            ruleMetrics.add(map("ruleCode", r.ruleCode(), "ruleVersion", r.ruleVersion(),
                    "deliveryClass", r.deliveryClass(), "severity", r.severity(),
                    "checkedCount", checked.getOrDefault(r.ruleCode(), 0L), "hitCount", hit));
        }
        Map<String, Object> metrics = new LinkedHashMap<>();
        metrics.put("engineVersion", B3Constants.ENGINE_VERSION);
        metrics.put("ruleCatalogVersion", B3Constants.RULE_CATALOG_VERSION);
        metrics.put("observedAt", B3Time.iso(observedAt));
        metrics.put("scope", "ALL_CURRENT_DATA");
        metrics.put("ruleCount", FullAuditCatalog.RULES.size());
        metrics.put("totalHits", totalHits);
        metrics.put("dailyAnomalyHits", dailyHits);
        metrics.put("reconcileOnlyHits", reconcileHits);
        metrics.put("rules", ruleMetrics);
        return new FullAuditResult(finalFindings, metrics);
    }

    private static void loadViews(SparkSession spark, B3Db.Settings db) {
        register(spark, db, "trade_fill", "SELECT fill_id, account_id, code, amount, trade_date FROM trade_fill");
        register(spark, db, "trade_voucher_link", "SELECT fill_id, entry_id, voucher_no, operator FROM trade_voucher_link");
        register(spark, db, "journal_entry", "SELECT entry_id, entry_date, voucher_no, status FROM journal_entry");
        register(spark, db, "trade_account", "SELECT account_id, name, cash_total, cash_available, frozen_cash FROM trade_account");
        register(spark, db, "trade_position", "SELECT account_id, code, cost_amount FROM trade_position");
        register(spark, db, "journal_entry_line", "SELECT line_id, entry_id, entry_date, subject_code, debit_amount, credit_amount FROM journal_entry_line");
        register(spark, db, "journal_entry_line_aux", "SELECT line_id, dimension_code, value_code FROM journal_entry_line_aux");
    }

    private static void register(SparkSession spark, B3Db.Settings db, String view, String sql) {
        Dataset<Row> df = spark.read().format("jdbc")
                .option("url", db.url()).option("user", db.user()).option("password", db.password())
                .option("driver", "com.mysql.cj.jdbc.Driver")
                .option("dbtable", "(" + sql + ") t").load();
        df.createOrReplaceTempView(view);
    }

    private static FullAuditCatalog.Rule rule(String code) { return FullAuditCatalog.get(code); }

    private static void add(List<AuditFinding> out, FullAuditCatalog.Rule r, String subjectId, LocalDate entityDate,
                            String detail, Map<String, Object> evidence) {
        out.add(new AuditFinding(r.ruleCode(), r.ruleVersion(), r.ruleName(), r.severity(),
                r.deliveryClass(), r.subjectType(), subjectId, entityDate, B3RunLedger.trunc(detail, 1000), evidence));
    }

    private static Map<String, Object> map(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]);
        return m;
    }

    private static String str(Row row, String col) {
        Object o = row.getAs(col); return o == null ? null : String.valueOf(o);
    }

    private static String decStr(Row row, String col) {
        Object o = row.getAs(col);
        if (o == null) return null;
        if (o instanceof BigDecimal) return ((BigDecimal) o).toPlainString();
        return new BigDecimal(String.valueOf(o)).toPlainString();
    }

    private static String decStrFromFirst(SparkSession spark, String sql) { return decStr(spark.sql(sql).first(), "v"); }

    private static LocalDate date(Row row, String col) {
        Object o = row.getAs(col);
        if (o == null) return null;
        if (o instanceof Date) return ((Date) o).toLocalDate();
        if (o instanceof LocalDate) return (LocalDate) o;
        return LocalDate.parse(String.valueOf(o));
    }

    private static String str(LocalDate d) { return d == null ? null : d.toString(); }

    private static List<Map<String, Object>> costByAccount(SparkSession spark) {
        Map<String, Map<String, Object>> by = new TreeMap<>();
        for (Row r : spark.sql("SELECT COALESCE(aux.value_code,'SIM-001') AS account_id, SUM(l.debit_amount - l.credit_amount) AS v " +
                "FROM journal_entry_line l LEFT JOIN journal_entry_line_aux aux " +
                " ON aux.line_id=l.line_id AND aux.dimension_code='TRADE_ACCOUNT' " +
                "WHERE l.subject_code='1101' GROUP BY COALESCE(aux.value_code,'SIM-001')").collectAsList()) {
            String aid = str(r, "account_id");
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("accountId", aid); m.put("ledger1101", decStr(r, "v"));
            by.put(aid, m);
        }
        for (Row r : spark.sql("SELECT account_id, SUM(cost_amount) AS v FROM trade_position GROUP BY account_id").collectAsList()) {
            String aid = str(r, "account_id");
            Map<String, Object> m = by.computeIfAbsent(aid, k -> map("accountId", aid, "ledger1101", null));
            m.put("positionCost", decStr(r, "v"));
        }
        return new ArrayList<>(by.values());
    }
}
