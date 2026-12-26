package com.hakira.ledger.flink.risk.rule;

import com.hakira.ledger.flink.job.FlinkTime;
import com.hakira.ledger.flink.model.NormalizedEvent;
import com.hakira.ledger.flink.risk.ledger.RiskTestSupport;
import com.hakira.ledger.flink.risk.model.AlertHit;
import com.hakira.ledger.flink.risk.model.AlertRuleSpec;
import com.hakira.ledger.flink.risk.model.EvalSkip;
import com.hakira.ledger.flink.risk.model.PendingFill;
import com.hakira.ledger.flink.risk.util.RiskJson;
import com.hakira.ledger.flink.testsupport.RecordingJdbc;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** PHASE3-03 B1: NEGATIVE_CASH / ORDER_FILL_CHAIN_INVALID / VOUCHER_BOOKING_MISMATCH / 宽限命中构造。 */
class ObservationRuleTest {
    private RecordingJdbc.State db;

    @BeforeEach
    void setUp() { db = RecordingJdbc.install(); }

    @AfterEach
    void tearDown() { if (db != null) db.close(); }

    private RiskObservationDao dao() throws SQLException {
        return new RiskObservationDao(DriverManager.getConnection(db.url, "u", "p"));
    }

    private static Map<String, Object> fillData() {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("fillId", "FILL-1"); d.put("orderId", "ORD-1"); d.put("accountId", "ACC-1");
        d.put("code", "600000"); d.put("side", "BUY"); d.put("price", "100"); d.put("qty", "10");
        d.put("amount", "1000"); d.put("commission", "1.5"); d.put("stampDuty", "2.5"); d.put("transferFee", "1");
        d.put("tradeDate", "2026-12-26");
        return d;
    }

    private static Object[] orderRow(String account, String code, String side, String type, String price, String qty,
                                     String filledQty, String status) {
        return new Object[]{"ORD-1", account, code, side, type, new BigDecimal(price), new BigDecimal(qty),
                new BigDecimal(filledQty), status, null, "2026-12-26"};
    }

    private void respondAccount(String cashTotal) {
        db.respond(call -> {
            String s = call.oneLineSql();
            if (s.startsWith("SELECT cash_total")) {
                if (cashTotal == null) return RecordingJdbc.Reply.rows();
                return RecordingJdbc.Reply.rows(new Object[]{new BigDecimal(cashTotal), new BigDecimal("50.00"),
                        "2026-12-26 14:30:00.000"});
            }
            if (s.startsWith("SELECT order_id")) {
                return RecordingJdbc.Reply.rows(orderRow("ACC-1", "600000", "BUY", "LIMIT", "100", "10", "10", "FILLED"));
            }
            throw new AssertionError("unexpected SQL: " + s);
        });
    }

    @Test
    void negativeCashHitsWhenStrictlyBelowZeroWithObservedLookups() throws Exception {
        respondAccount("-0.01");
        NormalizedEvent e = RiskTestSupport.event("EVT-N1", "ORDER_FILLED", fillData());
        ObservationRuleEvaluator.Outcome out = ObservationRuleEvaluator.observeOrderFilled(
                e, RiskJson.parseData(e.dataJson), dao(), 5000L);
        AlertHit hit = out.hits.stream().filter(h -> h.ruleCode.equals("NEGATIVE_CASH")).findFirst().orElseThrow();
        assertEquals("CRITICAL", hit.severity);
        assertEquals("TRADE_ACCOUNT", hit.subjectType);
        assertEquals("ACC-1", hit.subjectId);
        assertEquals("ACC-1", hit.accountId);
        assertEquals("NEGATIVE_CASH@1.0|EVT:EVT-N1", hit.occurrenceKey);
        assertEquals("NEGATIVE_CASH@1.0|TRADE_ACCOUNT:ACC-1", hit.dedupeKey());
        assertEquals("{\"cashBelow\":\"0\"}", hit.expectedJson);
        Map<String, Object> actual = RiskJson.parseData(hit.actualJson);
        assertEquals("-0.01", actual.get("cashTotal"));
        assertEquals("50.00", actual.get("cashAvailable"));
        assertEquals("CASH_DEFICIT", RiskJson.parseData(hit.actualImpactJson).get("type"));
        assertEquals("0.01", RiskJson.parseData(hit.actualImpactJson).get("amount"));
        assertNull(hit.potentialImpactJson);
        Map<String, Object> observed = RiskJson.parseData(hit.observedJson);
        List<Map<String, Object>> lookups = (List<Map<String, Object>>) observed.get("lookups");
        assertEquals(1, lookups.size());
        assertEquals("trade_account", lookups.get(0).get("table"));
        assertEquals("ACC-1", lookups.get(0).get("key"));
        assertEquals(FlinkTime.formatEpochMs(5000L), lookups.get(0).get("observedAt"));
        Map<String, Object> values = (Map<String, Object>) lookups.get(0).get("values");
        assertEquals("-0.01", values.get("cashTotal"));
        assertEquals("50.00", values.get("cashAvailable"));
        assertEquals("2026-12-26 14:30:00.000", values.get("updateTime"));
    }

    @Test
    void negativeCashZeroDoesNotHitAndMissingAccountEmitsLookupFailedSkip() throws Exception {
        respondAccount("0");
        NormalizedEvent e = RiskTestSupport.event("EVT-N2", "ORDER_FILLED", fillData());
        ObservationRuleEvaluator.Outcome out = ObservationRuleEvaluator.observeOrderFilled(
                e, RiskJson.parseData(e.dataJson), dao(), 5000L);
        assertTrue(out.hits.stream().noneMatch(h -> h.ruleCode.equals("NEGATIVE_CASH")));
        assertTrue(out.skips.stream().noneMatch(s -> s.ruleCode.equals("NEGATIVE_CASH")));

        db.respond(call -> {
            String s = call.oneLineSql();
            if (s.startsWith("SELECT cash_total")) return RecordingJdbc.Reply.rows();
            if (s.startsWith("SELECT order_id")) {
                return RecordingJdbc.Reply.rows(orderRow("ACC-1", "600000", "BUY", "LIMIT", "100", "10", "10", "FILLED"));
            }
            throw new AssertionError("unexpected SQL: " + s);
        });
        ObservationRuleEvaluator.Outcome missing = ObservationRuleEvaluator.observeOrderFilled(
                e, RiskJson.parseData(e.dataJson), dao(), 5000L);
        EvalSkip skip = missing.skips.stream().filter(s -> s.ruleCode.equals("NEGATIVE_CASH")).findFirst().orElseThrow();
        assertEquals("LOOKUP_FAILED", skip.reasonCode);
        assertEquals("ACCOUNT_NOT_FOUND", skip.detail);
        assertTrue(missing.hits.stream().noneMatch(h -> h.ruleCode.equals("NEGATIVE_CASH")));
    }

    @Test
    void negativeCashDbExceptionEmitsLookupFailedNotHit() throws Exception {
        db.respond(call -> {
            String s = call.oneLineSql();
            if (s.startsWith("SELECT cash_total")) throw new SQLException("db down", "08001", 0);
            if (s.startsWith("SELECT order_id")) {
                return RecordingJdbc.Reply.rows(orderRow("ACC-1", "600000", "BUY", "LIMIT", "100", "10", "10", "FILLED"));
            }
            throw new AssertionError("unexpected SQL: " + s);
        });
        NormalizedEvent e = RiskTestSupport.event("EVT-N3", "ORDER_FILLED", fillData());
        ObservationRuleEvaluator.Outcome out = ObservationRuleEvaluator.observeOrderFilled(
                e, RiskJson.parseData(e.dataJson), dao(), 5000L);
        assertTrue(out.hits.stream().noneMatch(h -> h.ruleCode.equals("NEGATIVE_CASH")));
        EvalSkip skip = out.skips.stream().filter(s -> s.ruleCode.equals("NEGATIVE_CASH")).findFirst().orElseThrow();
        assertEquals("LOOKUP_FAILED", skip.reasonCode);
        assertTrue(skip.detail.contains("db down"));
    }

    private static List<String> chain(String account, String code, String side, String price, String qty, String amount,
                                      RiskObservationDao.OrderRow order) {
        List<String> reasons = new ArrayList<>();
        ObservationRuleEvaluator.decideChainReasons(order, account, code, side,
                new BigDecimal(price), new BigDecimal(qty), new BigDecimal(amount), new BigDecimal("0.01"), reasons);
        return reasons;
    }

    private static RiskObservationDao.OrderRow baseOrder() {
        RiskObservationDao.OrderRow o = new RiskObservationDao.OrderRow();
        o.orderId = "ORD-1"; o.accountId = "ACC-1"; o.code = "600000"; o.side = "BUY"; o.orderType = "LIMIT";
        o.price = new BigDecimal("100"); o.qty = new BigDecimal("100"); o.filledQty = new BigDecimal("100");
        o.status = "FILLED"; o.tradeDate = "2026-12-26";
        return o;
    }

    @Test
    void chainConsistentFillHasNoReasonAndLimitBoundaryIsNotBreached() {
        assertTrue(chain("ACC-1", "600000", "BUY", "99", "100", "9900", baseOrder()).isEmpty());
        assertTrue(chain("ACC-1", "600000", "BUY", "100", "100", "10000", baseOrder()).isEmpty(),
                "BUY price == limit price is allowed");
        RiskObservationDao.OrderRow sell = baseOrder();
        sell.side = "SELL";
        assertTrue(chain("ACC-1", "600000", "SELL", "100", "100", "10000", sell).isEmpty(),
                "SELL price == limit price is allowed");
    }

    @Test
    void chainCollectsEveryReasonCodeInDocumentedOrder() {
        RiskObservationDao.OrderRow o = baseOrder();
        o.orderType = "MARKET";
        assertEquals(List.of("SIDE_MISMATCH"), chain("ACC-1", "600000", "SELL", "99", "100", "9900", o));

        o = baseOrder();
        o.status = "REJECTED";
        assertEquals(List.of("ORDER_STATUS_INVALID"), chain("ACC-1", "600000", "BUY", "99", "100", "9900", o));
        o.status = "CANCELLED";
        assertEquals(List.of("ORDER_STATUS_INVALID"), chain("ACC-1", "600000", "BUY", "99", "100", "9900", o));

        assertEquals(List.of("FILL_QTY_EXCEEDS_ORDER"), chain("ACC-1", "600000", "BUY", "100", "101", "10100", baseOrder()));
        o = baseOrder();
        o.filledQty = new BigDecimal("101");
        assertEquals(List.of("OVERFILL"), chain("ACC-1", "600000", "BUY", "99", "100", "9900", o));

        assertEquals(List.of("LIMIT_PRICE_BREACH"), chain("ACC-1", "600000", "BUY", "100.01", "100", "10001", baseOrder()));
        RiskObservationDao.OrderRow sellOrder = baseOrder();
        sellOrder.side = "SELL";
        assertEquals(List.of("LIMIT_PRICE_BREACH"), chain("ACC-1", "600000", "SELL", "99.99", "100", "9999", sellOrder));
        assertTrue(chain("ACC-1", "600000", "SELL", "100.01", "100", "10001", sellOrder).isEmpty());

        assertEquals(List.of("AMOUNT_MISMATCH"), chain("ACC-1", "600000", "BUY", "99", "100", "9900.02", baseOrder()));
        assertTrue(chain("ACC-1", "600000", "BUY", "99", "100", "9900.01", baseOrder()).isEmpty(),
                "diff exactly 0.01 is not > 0.01");

        o = baseOrder();
        o.accountId = "OTHER"; o.code = "000001"; o.status = "REJECTED";
        assertEquals(List.of("ACCOUNT_MISMATCH", "CODE_MISMATCH", "ORDER_STATUS_INVALID"),
                chain("ACC-1", "600000", "BUY", "99", "100", "9900", o));

        assertEquals(List.of("ORDER_NOT_FOUND"), chain("ACC-1", "600000", "BUY", "99", "100", "9900", null));
        assertEquals(List.of("ORDER_NOT_FOUND", "AMOUNT_MISMATCH"),
                chain("ACC-1", "600000", "BUY", "99", "100", "9900.02", null));
    }

    private void respondOrder(Object[] row, boolean throwOnOrder) {
        db.respond(call -> {
            String s = call.oneLineSql();
            if (s.startsWith("SELECT cash_total")) {
                return RecordingJdbc.Reply.rows(new Object[]{new BigDecimal("5.00"), new BigDecimal("5.00"),
                        "2026-12-26 14:30:00.000"});
            }
            if (s.startsWith("SELECT order_id")) {
                if (throwOnOrder) throw new SQLException("order lookup failed", "08001", 0);
                return row == null ? RecordingJdbc.Reply.rows() : RecordingJdbc.Reply.rows(row);
            }
            throw new AssertionError("unexpected SQL: " + s);
        });
    }

    @Test
    void chainDaoHitCarriesReasonCodesExpectedActualAndLookups() throws Exception {
        respondOrder(orderRow("ACC-1", "600000", "BUY", "LIMIT", "100", "100", "100", "CANCELLED"), false);
        NormalizedEvent e = RiskTestSupport.event("EVT-C1", "ORDER_FILLED", fillData());
        ObservationRuleEvaluator.Outcome out = ObservationRuleEvaluator.observeOrderFilled(
                e, RiskJson.parseData(e.dataJson), dao(), 5000L);
        AlertHit hit = out.hits.stream().filter(h -> h.ruleCode.equals("ORDER_FILL_CHAIN_INVALID")).findFirst().orElseThrow();
        assertEquals("HIGH", hit.severity);
        assertEquals("TRADE_FILL", hit.subjectType);
        assertEquals("FILL-1", hit.subjectId);
        assertEquals("FILL-1", hit.fillId);
        assertEquals("ORD-1", hit.orderId);
        assertEquals("ORDER_FILL_CHAIN_INVALID@1.0|EVT:EVT-C1", hit.occurrenceKey);
        assertEquals("ORDER_FILL_CHAIN_INVALID@1.0|TRADE_FILL:FILL-1", hit.dedupeKey());
        Map<String, Object> expected = RiskJson.parseData(hit.expectedJson);
        assertEquals("LIMIT", expected.get("orderType"));
        assertEquals("100", expected.get("orderPrice"));
        assertEquals("CANCELLED", expected.get("orderStatus"));
        Map<String, Object> actual = RiskJson.parseData(hit.actualJson);
        assertEquals(List.of("ORDER_STATUS_INVALID"), actual.get("reasonCodes"));
        assertEquals("1000", actual.get("amount"));
        assertEquals("100", actual.get("price"));
        assertEquals("ACC-1", actual.get("accountId"));
        assertEquals(100, ((Number) actual.get("orderFilledQty")).intValue());
        Map<String, Object> impact = RiskJson.parseData(hit.actualImpactJson);
        assertEquals("EXPOSURE", impact.get("type"));
        assertEquals("1000", impact.get("amount"));
        List<Map<String, Object>> lookups = (List<Map<String, Object>>) RiskJson.parseData(hit.observedJson).get("lookups");
        assertEquals("trade_order", lookups.get(0).get("table"));
        Map<String, Object> orderValues = (Map<String, Object>) lookups.get(0).get("values");
        assertEquals(true, orderValues.get("found"));
        assertEquals("CANCELLED", orderValues.get("status"));
        assertEquals("100", orderValues.get("price"));
    }

    @Test
    void chainOrderNotFoundStillProducesHitWithMissingLookup() throws Exception {
        respondOrder(null, false);
        NormalizedEvent e = RiskTestSupport.event("EVT-C2", "ORDER_FILLED", fillData());
        ObservationRuleEvaluator.Outcome out = ObservationRuleEvaluator.observeOrderFilled(
                e, RiskJson.parseData(e.dataJson), dao(), 5000L);
        AlertHit hit = out.hits.stream().filter(h -> h.ruleCode.equals("ORDER_FILL_CHAIN_INVALID")).findFirst().orElseThrow();
        assertNull(hit.expectedJson);
        Map<String, Object> actual = RiskJson.parseData(hit.actualJson);
        assertEquals(List.of("ORDER_NOT_FOUND"), actual.get("reasonCodes"));
        List<Map<String, Object>> lookups = (List<Map<String, Object>>) RiskJson.parseData(hit.observedJson).get("lookups");
        Map<String, Object> values = (Map<String, Object>) lookups.get(0).get("values");
        assertEquals(false, values.get("found"));
    }

    @Test
    void chainLookupExceptionEmitsLookupFailedSkipWithoutHit() throws Exception {
        respondOrder(null, true);
        NormalizedEvent e = RiskTestSupport.event("EVT-C3", "ORDER_FILLED", fillData());
        ObservationRuleEvaluator.Outcome out = ObservationRuleEvaluator.observeOrderFilled(
                e, RiskJson.parseData(e.dataJson), dao(), 5000L);
        assertTrue(out.hits.stream().noneMatch(h -> h.ruleCode.equals("ORDER_FILL_CHAIN_INVALID")));
        EvalSkip skip = out.skips.stream().filter(s -> s.ruleCode.equals("ORDER_FILL_CHAIN_INVALID")).findFirst().orElseThrow();
        assertEquals("LOOKUP_FAILED", skip.reasonCode);
        assertTrue(skip.detail.contains("order lookup failed"));
    }

    // ---------------------------------------------------------------- voucher

    private static RiskObservationDao.JournalRow journal(String debit, String credit) {
        RiskObservationDao.JournalRow j = new RiskObservationDao.JournalRow();
        j.entryId = "JE-1"; j.entryDate = "2026-12-26"; j.voucherNo = "V-1";
        j.totalDebit = new BigDecimal(debit); j.totalCredit = new BigDecimal(credit); j.status = "POSTED";
        return j;
    }

    private static RiskObservationDao.LineSums sums(String debit, String credit) {
        RiskObservationDao.LineSums s = new RiskObservationDao.LineSums();
        s.debitSum = new BigDecimal(debit); s.creditSum = new BigDecimal(credit); s.lineCount = 2;
        return s;
    }

    private static RiskObservationDao.LinkRow link() {
        RiskObservationDao.LinkRow l = new RiskObservationDao.LinkRow();
        l.fillId = "FILL-1"; l.entryId = "JE-1"; l.voucherNo = "V-1"; l.createTime = "2026-12-26 14:00:00.000";
        return l;
    }

    private static RiskObservationDao.FillRow fill(String side, String amount, String costBasis, String fees) {
        RiskObservationDao.FillRow f = new RiskObservationDao.FillRow();
        f.fillId = "FILL-1"; f.accountId = "ACC-1"; f.code = "600000"; f.side = side;
        f.amount = new BigDecimal(amount); f.costBasis = new BigDecimal(costBasis);
        f.commission = new BigDecimal(fees); f.stampDuty = BigDecimal.ZERO; f.transferFee = BigDecimal.ZERO;
        return f;
    }

    private static List<String> voucherReasons(RiskObservationDao.JournalRow j, RiskObservationDao.LineSums ls,
                                               RiskObservationDao.LinkRow link, RiskObservationDao.FillRow fill) {
        List<String> reasons = new ArrayList<>();
        ObservationRuleEvaluator.decideVoucherReasons(j, ls, link, fill, new BigDecimal("0.01"), reasons);
        return reasons;
    }

    @Test
    void voucherBookingBalancedAndMatchingHasNoReason() {
        assertTrue(voucherReasons(journal("1020", "1020"), sums("1020", "1020"), link(),
                fill("BUY", "1000", "1000", "20")).isEmpty());
        // SELL 口径 = max(amount, costBasis)；costBasis 更高时按成本
        assertTrue(voucherReasons(journal("1200", "1200"), sums("1200", "1200"), link(),
                fill("SELL", "1000", "1200", "20")).isEmpty());
        assertTrue(voucherReasons(journal("1000", "1000"), sums("1000", "1000"), link(),
                fill("SELL", "1000", "900", "20")).isEmpty());
    }

    @Test
    void voucherBookingDetectsNotBalancedLineSumAndAmountMismatch() {
        assertEquals(List.of("NOT_BALANCED"),
                voucherReasons(journal("1020", "1000"), sums("1020", "1000"), link(), fill("BUY", "1000", "1000", "20")));
        assertEquals(List.of("LINE_SUM_MISMATCH"),
                voucherReasons(journal("1020", "1020"), sums("1000", "1000"), link(), null));
        assertEquals(List.of("AMOUNT_MISMATCH"),
                voucherReasons(journal("1010", "1010"), sums("1010", "1010"), link(), fill("BUY", "1000", "1000", "20")));
        assertEquals(List.of("AMOUNT_MISMATCH"),
                voucherReasons(journal("1020", "1020"), sums("1020", "1020"), link(), fill("SELL", "1000", "1200", "20")));
        assertEquals(List.of("NOT_BALANCED", "LINE_SUM_MISMATCH", "AMOUNT_MISMATCH"),
                voucherReasons(journal("1000", "900"), sums("900", "900"), link(), fill("BUY", "1000", "1000", "20")));
    }

    @Test
    void voucherBookingSkipsAmountCheckWhenLinkOrFillIsMissing() {
        assertTrue(voucherReasons(journal("9999", "9999"), sums("9999", "9999"), null, null).isEmpty());
        assertTrue(voucherReasons(journal("9999", "9999"), sums("9999", "9999"), link(), null).isEmpty());
        assertTrue(voucherReasons(journal("9999", "9999"), sums("9999", "9999"), null,
                fill("BUY", "1000", "1000", "20")).isEmpty());
    }

    private void respondVoucher(boolean journalExists, boolean fail) {
        db.respond(call -> {
            String s = call.oneLineSql();
            if (fail) throw new SQLException("voucher db down", "08001", 0);
            if (s.startsWith("SELECT entry_id, entry_date")) {
                if (!journalExists) return RecordingJdbc.Reply.rows();
                return RecordingJdbc.Reply.rows(new Object[]{"JE-1", "2026-12-26", "V-1",
                        new BigDecimal("1100"), new BigDecimal("1000"), "POSTED"});
            }
            if (s.startsWith("SELECT COALESCE(SUM(debit_amount)")) {
                return RecordingJdbc.Reply.rows(new Object[]{new BigDecimal("1000"), new BigDecimal("1000"), 2L});
            }
            if (s.startsWith("SELECT fill_id, entry_id")) {
                return RecordingJdbc.Reply.rows(new Object[]{"FILL-1", "JE-1", "V-1", "2026-12-26 14:00:00.000"});
            }
            if (s.startsWith("SELECT fill_id, account_id")) {
                return RecordingJdbc.Reply.rows(new Object[]{"FILL-1", "ACC-1", "600000", "BUY",
                        new BigDecimal("1000"), new BigDecimal("1000"), new BigDecimal("80"), new BigDecimal("10"),
                        new BigDecimal("10")});
            }
            throw new AssertionError("unexpected SQL: " + s);
        });
    }

    @Test
    void voucherBookingViaDaoProducesHitWithReasonCodesAndLookups() throws Exception {
        respondVoucher(true, false);
        AlertRuleSpec rule = RiskRuleCatalog.require("VOUCHER_BOOKING_MISMATCH");
        NormalizedEvent e = RiskTestSupport.event("EVT-V1", "AUDIT.TRADE_BOOKED",
                RiskJson.map("operation", "TRADE_BOOKED", "entityType", "JOURNAL_ENTRY", "entityId", "JE-1", "operator", "t"));
        ObservationRuleEvaluator.Outcome out = ObservationRuleEvaluator.voucherBooking(rule, e, "JE-1", dao(), 5000L);
        assertEquals(1, out.hits.size());
        AlertHit hit = out.hits.get(0);
        assertEquals("VOUCHER_BOOKING_MISMATCH", hit.ruleCode);
        assertEquals("JOURNAL_ENTRY", hit.subjectType);
        assertEquals("JE-1", hit.subjectId);
        assertEquals("JE-1", hit.entryId);
        assertEquals("FILL-1", hit.fillId);
        assertEquals("ACC-1", hit.accountId);
        assertEquals("600000", hit.code);
        assertEquals("VOUCHER_BOOKING_MISMATCH@1.0|EVT:EVT-V1", hit.occurrenceKey);
        assertEquals("VOUCHER_BOOKING_MISMATCH@1.0|JOURNAL_ENTRY:JE-1", hit.dedupeKey());
        Map<String, Object> expected = RiskJson.parseData(hit.expectedJson);
        assertEquals(true, expected.get("balanced"));
        assertEquals(true, expected.get("lineSumMatchesTotal"));
        assertEquals(true, expected.get("matchBookingFormula"));
        Map<String, Object> actual = RiskJson.parseData(hit.actualJson);
        assertEquals(List.of("NOT_BALANCED", "LINE_SUM_MISMATCH"), actual.get("reasonCodes"));
        assertEquals("1100", actual.get("totalDebit"));
        assertEquals("1000", actual.get("totalCredit"));
        assertEquals("FILL-1", actual.get("fillId"));
        assertEquals("1100", RiskJson.parseData(hit.actualImpactJson).get("amount"));
        List<Map<String, Object>> lookups = (List<Map<String, Object>>) RiskJson.parseData(hit.observedJson).get("lookups");
        assertEquals(4, lookups.size());
        assertEquals("journal_entry", lookups.get(0).get("table"));
        assertEquals("journal_entry_line", lookups.get(1).get("table"));
        assertEquals("trade_voucher_link", lookups.get(2).get("table"));
        assertEquals("trade_fill", lookups.get(3).get("table"));
        assertEquals(true, ((Map<?, ?>) lookups.get(3).get("values")).get("found"));
    }

    @Test
    void voucherBookingReturnsEmptyWhenJournalMissingAndSkipOnDbError() throws Exception {
        respondVoucher(false, false);
        AlertRuleSpec rule = RiskRuleCatalog.require("VOUCHER_BOOKING_MISMATCH");
        NormalizedEvent e = RiskTestSupport.event("EVT-V2", "AUDIT.TRADE_BOOKED",
                RiskJson.map("operation", "TRADE_BOOKED", "entityType", "JOURNAL_ENTRY", "entityId", "JE-1"));
        ObservationRuleEvaluator.Outcome empty = ObservationRuleEvaluator.voucherBooking(rule, e, "JE-1", dao(), 5000L);
        assertTrue(empty.hits.isEmpty());
        assertTrue(empty.skips.isEmpty(), "invisible journal is handled by gate (LOOKUP_NOT_VISIBLE), not a hit");

        respondVoucher(false, true);
        ObservationRuleEvaluator.Outcome failed = ObservationRuleEvaluator.voucherBooking(rule, e, "JE-1", dao(), 5000L);
        assertTrue(failed.hits.isEmpty());
        EvalSkip skip = failed.skips.stream().filter(s -> s.ruleCode.equals("VOUCHER_BOOKING_MISMATCH")).findFirst().orElseThrow();
        assertEquals("LOOKUP_FAILED", skip.reasonCode);
    }

    // ---------------------------------------------------------------- grace hit

    @Test
    void fillWithoutVoucherHitHasTimerKeyLookupsAndPotentialImpact() {
        AlertRuleSpec rule = RiskRuleCatalog.require("FILL_WITHOUT_VOUCHER");
        PendingFill p = new PendingFill();
        p.eventId = "EVT-G1"; p.fillId = "FILL-G1"; p.occurredAt = "2026-12-26 14:30:00.000";
        p.publishedAt = "2026-12-26 14:30:00.100"; p.receivedAt = "2026-12-26 14:30:00.200";
        p.occurredAtEpochMs = 1L; p.tradeDate = "2026-12-26"; p.accountId = "ACC-1"; p.code = "600000";
        p.side = "BUY"; p.amount = "1000"; p.fees = "5"; p.deadlineMs = 2L;
        RiskObservationDao.ConsumeLogRow log = new RiskObservationDao.ConsumeLogRow();
        log.status = "FAILED"; log.entryId = null; log.voucherNo = null; log.errorMsg = "boom";

        AlertHit h = ObservationRuleEvaluator.fillWithoutVoucherHit(rule, p, log, 1234567890000L, true, false,
                "2026-12-26 14:32:00.000");
        assertEquals("FILL_WITHOUT_VOUCHER", h.ruleCode);
        assertEquals("HIGH", h.severity);
        assertEquals("TRADE_FILL", h.subjectType);
        assertEquals("FILL-G1", h.subjectId);
        assertEquals("FILL-G1", h.fillId);
        assertEquals("ACC-1", h.accountId);
        assertEquals("FILL_WITHOUT_VOUCHER@1.0|TIMER:EVT-G1", h.occurrenceKey);
        assertEquals("FILL_WITHOUT_VOUCHER@1.0|TRADE_FILL:FILL-G1", h.dedupeKey());
        assertEquals("2026-12-26 14:30:00.000", h.occurredAt);
        assertEquals("2026-12-26 14:30:00.100", h.publishedAt);
        assertEquals("2026-12-26 14:30:00.200", h.receivedAt);
        assertEquals(FlinkTime.formatEpochMs(1234567890000L), h.detectedAt);
        assertTrue(h.lateArrival);
        assertFalse(h.isReplay);
        assertNull(h.windowStart);
        assertEquals("{\"voucherLink\":\"MISSING_AFTER_120000ms\"}", h.expectedJson);
        Map<String, Object> actual = RiskJson.parseData(h.actualJson);
        assertEquals(false, actual.get("linkFound"));
        assertEquals("FAILED", actual.get("consumeLogStatus"));
        assertEquals("1000", actual.get("amount"));
        assertEquals("5", actual.get("fees"));
        assertNull(h.actualImpactJson);
        Map<String, Object> potential = RiskJson.parseData(h.potentialImpactJson);
        assertEquals("UNBOOKED_AMOUNT", potential.get("type"));
        assertEquals("1005", potential.get("amount"));
        List<Map<String, Object>> lookups = (List<Map<String, Object>>) RiskJson.parseData(h.observedJson).get("lookups");
        assertEquals(2, lookups.size());
        assertEquals("trade_voucher_link", lookups.get(0).get("table"));
        assertEquals(false, ((Map<?, ?>) lookups.get(0).get("values")).get("found"));
        assertEquals("event_consume_log", lookups.get(1).get("table"));
        assertEquals("FAILED", ((Map<?, ?>) lookups.get(1).get("values")).get("status"));

        AlertHit noLog = ObservationRuleEvaluator.fillWithoutVoucherHit(rule, p, null, 1234567890000L, false, true,
                "2026-12-26 14:32:00.000");
        assertNull(RiskJson.parseData(noLog.actualJson).get("consumeLogStatus"));
        assertEquals(false, ((Map<?, ?>) ((List<Map<String, Object>>) RiskJson.parseData(noLog.observedJson).get("lookups"))
                .get(1).get("values")).get("found"));
        assertTrue(noLog.isReplay);
    }

    @Test
    void sumFeesDefaultsMissingComponentsToZero() {
        assertEquals(new BigDecimal("5.0"), EventFields.sumFees(fillData()));
        assertEquals(BigDecimal.ZERO, EventFields.sumFees(RiskJson.map("fillId", "F")));
        assertEquals(new BigDecimal("0.5"), EventFields.sumFees(RiskJson.map("commission", "0.5")));
    }
}
