package com.hakira.ledger.spark.b3;

import com.hakira.ledger.spark.job.DailyFullAuditJob;
import org.apache.spark.sql.SparkSession;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** AC-01/02/03/06 integration：真实 MySQL fixtures + Spark local 跑 8 条规则的 SQL、CASH@2.0 和 job 写入。 */
class B3FullAuditIntegrationTest {
    private static final LocalDateTime OBSERVED = LocalDateTime.of(2026, 12, 25, 18, 5);
    private static SparkSession spark;

    @BeforeAll
    static void beforeAll() throws Exception {
        Assumptions.assumeTrue(B3IntegrationSupport.available(), "local MySQL 3307 unavailable; integration test skipped");
        B3IntegrationSupport.init("full_audit");
    }

    @AfterAll
    static void afterAll() {
        if (spark != null) { try { spark.stop(); } catch (Exception ignored) {} }
        B3IntegrationSupport.drop();
    }

    @BeforeEach
    void setUp() throws Exception {
        B3IntegrationSupport.reset();
        B3IntegrationSupport.seedCalendar(B3IntegrationSupport.T, true);
        seedEightRuleFixture();
    }

    private static SparkSession ensureSpark() {
        if (spark == null || spark.sparkContext().isStopped()) {
            spark = SparkSession.builder().appName("B3AuditIntegrationTest").getOrCreate();
            spark.sparkContext().setLogLevel("ERROR");
        }
        return spark;
    }

    private static void seedEightRuleFixture() throws Exception {
        String t = B3IntegrationSupport.T;
        B3IntegrationSupport.insert("trade_account", "account_id", "A-CASH", "name", "A-CASH",
                "initial_cash", 0, "cash_total", 1000, "cash_available", 1000);
        B3IntegrationSupport.insert("trade_account", "account_id", "A-NEG", "name", "A-NEG",
                "initial_cash", 0, "cash_total", -100, "cash_available", -100);
        B3IntegrationSupport.insert("trade_position", "account_id", "A-CASH", "code", "600000",
                "qty_total", 100, "qty_available", 100, "cost_amount", 100, "cost_price", 1.0);
        B3IntegrationSupport.insert("trade_fill", "fill_id", "F-AMT", "order_id", "O-1",
                "account_id", "A-CASH", "code", "600000", "side", "BUY", "price", 100,
                "qty", 10000, "amount", 1000000, "trade_date", t, "trade_time", t + " 14:00:00");
        B3IntegrationSupport.insert("trade_fill", "fill_id", "F-LINK", "order_id", "O-2",
                "account_id", "A-CASH", "code", "600000", "side", "BUY", "price", 20,
                "qty", 10, "amount", 200, "trade_date", t, "trade_time", t + " 14:01:00");
        B3IntegrationSupport.insert("trade_fill", "fill_id", "F-CROSS", "order_id", "O-3",
                "account_id", "A-CASH", "code", "000001", "side", "BUY", "price", 10,
                "qty", 10, "amount", 100, "trade_date", t, "trade_time", t + " 14:02:00");

        // Duplicate voucher V-DUP (2 entries); one is same-month linked fill, the other breaks no other rule.
        insertJournalEntry("E-DUP1", t, "V-DUP");
        insertJournalEntry("E-DUP2", "2026-12-24", "V-DUP"); // uk_voucher_date allows same voucher on a different entry_date
        insertJournalEntry("E-CROSS", "2027-01-02", "V-CROSS");
        insertJournalEntry("E-1101", t, "V-1101");
        insertJournalEntry("E-CASH2", t, "V-CASH2");
        B3IntegrationSupport.insert("trade_voucher_link", "fill_id", "F-LINK", "entry_id", "E-DUP1", "voucher_no", "V-DUP", "operator", "it");
        B3IntegrationSupport.insert("trade_voucher_link", "fill_id", "F-CROSS", "entry_id", "E-CROSS", "voucher_no", "V-CROSS", "operator", "it");
        B3IntegrationSupport.insert("trade_voucher_link", "fill_id", "F-NOFILL", "entry_id", "E-NOFILL", "voucher_no", "V-NOFILL", "operator", "it");

        // COST_MISMATCH: ledger 1101=500 vs position cost=100 -> GLOBAL finding (diff 400).
        B3IntegrationSupport.insert("journal_entry_line", "line_id", 9001, "entry_id", "E-1101",
                "entry_date", t, "line_no", 1, "subject_code", "1101", "debit_amount", 500, "credit_amount", 0);
        // CASH_MISMATCH@2.0: A-CASH has no 1002 line -> 1000; A-NEG has aux A-NEG net -100 -> matches -100.
        // The A-NEG aux line proves only its own account is attributed (no global fallback double hit).
        B3IntegrationSupport.insert("journal_entry_line", "line_id", 9002, "entry_id", "E-CASH2",
                "entry_date", t, "line_no", 1, "subject_code", "1002", "debit_amount", 0, "credit_amount", 100);
        B3IntegrationSupport.insert("journal_entry_line_aux", "line_id", 9002, "dimension_code", "TRADE_ACCOUNT", "value_code", "A-NEG");
    }

    private static void insertJournalEntry(String id, String date, String voucher) throws Exception {
        B3IntegrationSupport.insert("journal_entry", "entry_id", id, "entry_date", date, "voucher_no", voucher,
                "total_debit", 0, "total_credit", 0, "status", "POSTED");
    }

    private static Map<String, AuditFinding> byRule(FullAuditResult result) {
        Map<String, AuditFinding> m = new LinkedHashMap<>();
        for (AuditFinding f : result.findings()) {
            assertFalse(m.containsKey(f.ruleCode()), "duplicate rule finding " + f.ruleCode());
            m.put(f.ruleCode(), f);
        }
        return m;
    }

    @Test
    void sparkSqlAllEightRulesAndExactFivePlusThreeSubjects() throws Exception {
        FullAuditResult result = FullAuditComputer.compute(ensureSpark(), B3IntegrationSupport.settings(),
                LocalDate.parse(B3IntegrationSupport.T), OBSERVED);
        assertEquals(8, result.findings().size(), "fixture must hit every rule exactly once");
        assertEquals(FullAuditCatalog.RULES.stream().map(FullAuditCatalog.Rule::ruleCode).toList(),
                result.findings().stream().map(AuditFinding::ruleCode).toList());
        Map<String, AuditFinding> m = byRule(result);
        assertEquals("F-AMT", m.get("BIG_AMOUNT").subjectId());
        assertEquals("TRADE_FILL", m.get("BIG_AMOUNT").subjectType());
        assertEquals(LocalDate.parse(B3IntegrationSupport.T), m.get("BIG_AMOUNT").entityDate());
        assertEquals("F-AMT", m.get("FILL_WITHOUT_VOUCHER").subjectId());
        assertEquals("A-NEG", m.get("NEGATIVE_CASH").subjectId());
        assertEquals("TRADE_ACCOUNT", m.get("NEGATIVE_CASH").subjectType());
        assertEquals("F-NOFILL", m.get("VOUCHER_WITHOUT_FILL").subjectId());
        assertEquals("TRADE_VOUCHER_LINK", m.get("VOUCHER_WITHOUT_FILL").subjectType());
        assertEquals("F-CROSS", m.get("CROSS_PERIOD").subjectId());
        assertEquals("TRADE_FILL", m.get("CROSS_PERIOD").subjectType());
        assertEquals("V-DUP", m.get("DUPLICATE_VOUCHER").subjectId());
        assertEquals("JOURNAL_ENTRY", m.get("DUPLICATE_VOUCHER").subjectType());
        assertEquals("GLOBAL", m.get("COST_MISMATCH").subjectId());
        assertEquals("GLOBAL", m.get("COST_MISMATCH").subjectType());
        assertEquals("A-CASH", m.get("CASH_MISMATCH").subjectId());
        assertEquals("TRADE_ACCOUNT", m.get("CASH_MISMATCH").subjectType());
        assertEquals("2.0", m.get("CASH_MISMATCH").ruleVersion());
        for (AuditFinding f : result.findings()) {
            assertFalse(f.subjectId().startsWith(f.subjectType() + ":"), "subject_id must be bare: " + f.subjectId());
        }
        assertEquals(2L, ((Number) m.get("DUPLICATE_VOUCHER").evidence().get("count")).longValue());
        assertEquals(2, ((List<?>) m.get("DUPLICATE_VOUCHER").evidence().get("entries")).size());
        Map<?, ?> cashEv = m.get("CASH_MISMATCH").evidence();
        assertEquals("TRADE_ACCOUNT_AUX_PLUS_SIM001_FALLBACK_V1", cashEv.get("accountingBasis"));
        assertBigDecimalEquals("1000", cashEv.get("cashTotal"));
        assertBigDecimalEquals("0", cashEv.get("ledger1002"));
        assertBigDecimalEquals("1000", cashEv.get("diff"));
        assertBigDecimalEquals("400", ((Map<?, ?>) m.get("COST_MISMATCH").evidence()).get("diff"));

        Map<String, Object> metrics = result.metrics();
        assertEquals(8, metrics.get("ruleCount"));
        assertEquals(8L, ((Number) metrics.get("totalHits")).longValue());
        assertEquals(5L, ((Number) metrics.get("dailyAnomalyHits")).longValue());
        assertEquals(3L, ((Number) metrics.get("reconcileOnlyHits")).longValue());
        @SuppressWarnings("unchecked") List<Map<String, Object>> rules = (List<Map<String, Object>>) metrics.get("rules");
        assertEquals(8, rules.size());
        for (Map<String, Object> r : rules) {
            assertEquals(1L, ((Number) r.get("hitCount")).longValue(), (String) r.get("ruleCode"));
        }
        Map<String, Map<String, Object>> byCode = new LinkedHashMap<>();
        for (Map<String, Object> r : rules) byCode.put((String) r.get("ruleCode"), r);
        assertEquals(3L, ((Number) byCode.get("BIG_AMOUNT").get("checkedCount")).longValue());
        assertEquals(2L, ((Number) byCode.get("NEGATIVE_CASH").get("checkedCount")).longValue());
        assertEquals(3L, ((Number) byCode.get("VOUCHER_WITHOUT_FILL").get("checkedCount")).longValue());
        assertEquals(2L, ((Number) byCode.get("CROSS_PERIOD").get("checkedCount")).longValue());
        assertEquals(4L, ((Number) byCode.get("DUPLICATE_VOUCHER").get("checkedCount")).longValue());
    }

    @Test
    void cashMismatchV2IsolatesFallbackToSim001AndNotEveryAccount() throws Exception {
        B3IntegrationSupport.reset();
        B3IntegrationSupport.seedCalendar(B3IntegrationSupport.T, true);
        // A1: explicit aux 100 = cash 100; A2: cash 1000, no aux -> hit 1000; SIM-001: fallback 100 = cash 100.
        // Under legacy global 1002 the total 1100 vs 1200 would falsely implicate A1 too; v2 must emit only A2.
        B3IntegrationSupport.insert("trade_account", "account_id", "A1", "name", "A1", "initial_cash", 0, "cash_total", 100, "cash_available", 100);
        B3IntegrationSupport.insert("trade_account", "account_id", "A2", "name", "A2", "initial_cash", 0, "cash_total", 1000, "cash_available", 1000);
        B3IntegrationSupport.insert("trade_account", "account_id", "SIM-001", "name", "SIM", "initial_cash", 0, "cash_total", 100, "cash_available", 100);
        insertJournalEntry("E-C1", B3IntegrationSupport.T, "V-C1");
        insertJournalEntry("E-C2", B3IntegrationSupport.T, "V-C2");
        B3IntegrationSupport.insert("journal_entry_line", "line_id", 9101, "entry_id", "E-C1",
                "entry_date", B3IntegrationSupport.T, "line_no", 1, "subject_code", "1002",
                "debit_amount", 100, "credit_amount", 0);
        B3IntegrationSupport.insert("journal_entry_line_aux", "line_id", 9101, "dimension_code", "TRADE_ACCOUNT", "value_code", "A1");
        B3IntegrationSupport.insert("journal_entry_line", "line_id", 9102, "entry_id", "E-C2",
                "entry_date", B3IntegrationSupport.T, "line_no", 1, "subject_code", "1002",
                "debit_amount", 100, "credit_amount", 0);
        FullAuditResult result = FullAuditComputer.compute(ensureSpark(), B3IntegrationSupport.settings(),
                LocalDate.parse(B3IntegrationSupport.T), OBSERVED);
        List<AuditFinding> cash = result.findings().stream().filter(f -> f.ruleCode().equals("CASH_MISMATCH")).toList();
        assertEquals(1, cash.size());
        assertEquals("A2", cash.get(0).subjectId());
        assertEquals("TRADE_ACCOUNT", cash.get(0).subjectType());
        assertBigDecimalEquals("0", cash.get(0).evidence().get("ledger1002"));
        assertBigDecimalEquals("1000", cash.get(0).evidence().get("diff"));
        assertFalse(result.findings().stream().anyMatch(f -> f.ruleCode().equals("CASH_MISMATCH")
                && (f.subjectId().equals("A1") || f.subjectId().equals("SIM-001"))));
        // SIM-001's fallback ledger equals its cash: no finding. This is a fixture assertion, not a claim of real ownership.
        assertEquals("TRADE_ACCOUNT_AUX_PLUS_SIM001_FALLBACK_V1", cash.get(0).evidence().get("accountingBasis"));
    }

    @Test
    void fullAuditJobWritesAttemptThenAttemptTwoIsIsolatedAndHistoricalFindingsImmutable() throws Exception {
        assertEquals(0, DailyFullAuditJob.run(new String[]{"--tradeDate", B3IntegrationSupport.T, "--triggeredBy", "it"}));
        Map<String, Object> att1 = B3IntegrationSupport.one("SELECT a.attempt_id,a.attempt,a.status,a.data_cutoff,a.metrics_json,a.output_snapshot_id " +
                "FROM quant_pipeline_run_attempt a JOIN quant_pipeline_run r ON r.run_id=a.run_id " +
                "WHERE r.stage='AUDIT_FULL' AND r.trade_date=? ORDER BY a.attempt DESC LIMIT 1", B3IntegrationSupport.T);
        assertNotNull(att1);
        assertEquals("SUCCESS", att1.get("status"));
        String a1 = String.valueOf(att1.get("attempt_id"));
        Map<String, Object> m1 = B3Json.readMap(String.valueOf(att1.get("metrics_json")));
        assertEquals(8, m1.get("ruleCount")); assertEquals(8L, ((Number) m1.get("totalHits")).longValue());
        assertEquals(8L, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM daily_audit_finding WHERE attempt_id=?", a1));
        List<Map<String, Object>> firstRows = B3IntegrationSupport.query(
                "SELECT finding_id,run_id,attempt_id,trade_date,observed_at,rule_code,rule_version,rule_name,severity," +
                        "delivery_class,subject_type,subject_id,entity_date,detail,evidence_json,created_at " +
                        "FROM daily_audit_finding WHERE attempt_id=? ORDER BY finding_id", a1);
        assertEquals(8, firstRows.size());
        assertEquals(0L, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM (SELECT rule_code,subject_type,subject_id " +
                "FROM daily_audit_finding WHERE attempt_id=? GROUP BY rule_code,subject_type,subject_id HAVING COUNT(*)>1) x", a1));
        // subject_type distinct and bare subject_id in persisted rows
        assertEquals(0L, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM daily_audit_finding WHERE attempt_id=? " +
                "AND subject_id LIKE CONCAT(subject_type, ':%')", a1));
        assertEquals(1L, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM daily_audit_finding WHERE attempt_id=? AND rule_code='CASH_MISMATCH' " +
                "AND subject_type='TRADE_ACCOUNT' AND subject_id='A-CASH' AND rule_version='2.0'", a1));

        assertEquals(0, DailyFullAuditJob.run(new String[]{"--tradeDate", B3IntegrationSupport.T, "--triggeredBy", "it"}));
        Map<String, Object> att2 = B3IntegrationSupport.one("SELECT a.attempt_id,a.attempt,a.status FROM quant_pipeline_run_attempt a " +
                "JOIN quant_pipeline_run r ON r.run_id=a.run_id WHERE r.stage='AUDIT_FULL' AND r.trade_date=? " +
                "ORDER BY a.attempt DESC LIMIT 1", B3IntegrationSupport.T);
        assertEquals("SUCCESS", att2.get("status")); assertEquals(2, ((Number) att2.get("attempt")).intValue());
        String a2 = String.valueOf(att2.get("attempt_id"));
        assertFalse(a1.equals(a2));
        assertEquals(8L, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM daily_audit_finding WHERE attempt_id=?", a2));
        // attempt 1 rows are byte-for-byte field-identical to before the rerun
        assertEquals(firstRows, B3IntegrationSupport.query(
                "SELECT finding_id,run_id,attempt_id,trade_date,observed_at,rule_code,rule_version,rule_name,severity," +
                        "delivery_class,subject_type,subject_id,entity_date,detail,evidence_json,created_at " +
                        "FROM daily_audit_finding WHERE attempt_id=? ORDER BY finding_id", a1));
        // same finding set on attempt 2
        assertEquals(B3IntegrationSupport.query("SELECT rule_code,subject_type,subject_id,rule_version FROM daily_audit_finding " +
                        "WHERE attempt_id=? ORDER BY rule_code,subject_type,subject_id", a1),
                B3IntegrationSupport.query("SELECT rule_code,subject_type,subject_id,rule_version FROM daily_audit_finding " +
                        "WHERE attempt_id=? ORDER BY rule_code,subject_type,subject_id", a2));
        Map<String, Object> run = B3IntegrationSupport.one("SELECT attempt,current_attempt_id,status FROM quant_pipeline_run " +
                "WHERE pipeline_definition_id='P3_B3_DAILY_LITE' AND trade_date=? AND stage='AUDIT_FULL'", B3IntegrationSupport.T);
        assertEquals(2, ((Number) run.get("attempt")).intValue()); assertEquals(a2, run.get("current_attempt_id"));
        assertEquals("SUCCESS", run.get("status"));
        assertEquals(16L, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM daily_audit_finding"));
    }

    private static void assertBigDecimalEquals(String expected, Object actual) {
        assertNotNull(actual, "decimal evidence missing");
        assertEquals(0, new BigDecimal(expected).compareTo(new BigDecimal(String.valueOf(actual))),
                "expected " + expected + " got " + actual);
    }
}
