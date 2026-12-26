package com.hakira.ledger.flink.risk.rule;

import com.hakira.ledger.flink.model.NormalizedEvent;
import com.hakira.ledger.flink.risk.model.AlertHit;
import com.hakira.ledger.flink.risk.model.AlertRuleSpec;
import com.hakira.ledger.flink.risk.model.EvalSkip;
import com.hakira.ledger.flink.risk.model.PendingFill;
import com.hakira.ledger.flink.risk.util.RiskJson;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * 观测型规则（NEGATIVE_CASH / ORDER_FILL_CHAIN_INVALID / VOUCHER_BOOKING_MISMATCH）与宽限到点命中构造。
 * 判定为纯函数（decide*），JDBC 读取集中在 RiskObservationDao；查询异常一律 LOOKUP_FAILED skip，不误报。
 */
public final class ObservationRuleEvaluator {
    private ObservationRuleEvaluator() {}

    public static class Outcome {
        public final List<AlertHit> hits = new ArrayList<>();
        public final List<EvalSkip> skips = new ArrayList<>();
    }

    private static Map<String, Object> decimalsToPlain(Map<String, Object> m) { return m; }

    // ------------------------------------------------------------------ NEGATIVE_CASH + ORDER_FILL_CHAIN_INVALID (ORDER_FILLED)

    public static Outcome observeOrderFilled(NormalizedEvent e, Map<String, Object> data, RiskObservationDao dao, long detectedAtMs) {
        Outcome out = new Outcome();
        if (!"ORDER_FILLED".equals(e.eventType)) return out;
        String observedAt = com.hakira.ledger.flink.job.FlinkTime.formatEpochMs(detectedAtMs);
        String accountId = EventFields.text(data, "accountId");
        if (accountId != null) {
            AlertRuleSpec cash = RiskRuleCatalog.require("NEGATIVE_CASH");
            try {
                RiskObservationDao.AccountRow row = dao.findAccount(accountId);
                if (row == null || row.cashTotal == null) {
                    out.skips.add(EvalSkip.of(cash, e, detectedAtMs, "LOOKUP_FAILED", "ACCOUNT_NOT_FOUND"));
                } else {
                    Map<String, Object> values = new LinkedHashMap<>();
                    values.put("cashTotal", row.cashTotal.toPlainString());
                    values.put("cashAvailable", row.cashAvailable == null ? null : row.cashAvailable.toPlainString());
                    values.put("updateTime", row.updateTime);
                    List<Map<String, Object>> lookups = new ArrayList<>();
                    lookups.add(AlertHits.lookup("trade_account", accountId, observedAt, values));
                    if (row.cashTotal.compareTo(BigDecimal.ZERO) < 0) {
                        Map<String, Object> expected = RiskJson.map("cashBelow", "0");
                        Map<String, Object> actual = new LinkedHashMap<>();
                        actual.put("cashTotal", row.cashTotal.toPlainString());
                        actual.put("cashAvailable", row.cashAvailable == null ? null : row.cashAvailable.toPlainString());
                        Map<String, Object> impact = AlertHits.impact("CASH_DEFICIT", row.cashTotal.abs().toPlainString(),
                                "账户现金为负的缺口（绝对值）");
                        out.hits.add(AlertHits.build(cash, e, detectedAtMs, accountId, AlertHits.evtOccurrenceKey(cash, e.eventId),
                                expected, actual, lookups, null, impact, null,
                                "账户现金为负：" + accountId,
                                "cash_total=" + row.cashTotal.toPlainString() + " < 0，cash_available="
                                        + (row.cashAvailable == null ? "null" : row.cashAvailable.toPlainString()),
                                accountId, EventFields.text(data, "code"), EventFields.text(data, "orderId"),
                                EventFields.text(data, "fillId"), null));
                    }
                }
            } catch (SQLException ex) {
                out.skips.add(EvalSkip.of(cash, e, detectedAtMs, "LOOKUP_FAILED", sqlDetail(ex)));
            }
        }

        AlertRuleSpec chain = RiskRuleCatalog.require("ORDER_FILL_CHAIN_INVALID");
        String fillId = EventFields.text(data, "fillId");
        String orderId = EventFields.text(data, "orderId");
        String code = EventFields.text(data, "code");
        String side = EventFields.text(data, "side");
        BigDecimal price = EventFields.decimal(data, "price");
        BigDecimal qty = EventFields.decimal(data, "qty");
        BigDecimal amount = EventFields.decimal(data, "amount");
        if (fillId != null && orderId != null && accountId != null && code != null && side != null
                && price != null && qty != null && amount != null) {
            try {
                RiskObservationDao.OrderRow order = dao.findOrder(orderId);
                BigDecimal tol = chain.decimalParam("amountTolerance");
                if (tol == null) tol = new BigDecimal("0.01");
                List<String> reasons = new ArrayList<>();
                decideChainReasons(order, accountId, code, side, price, qty, amount, tol, reasons);

                Map<String, Object> expected = null;
                Map<String, Object> orderValues = new LinkedHashMap<>();
                if (order == null) {
                    orderValues.put("found", false);
                } else {
                    orderValues.put("found", true);
                    orderValues.put("orderId", order.orderId);
                    orderValues.put("accountId", order.accountId);
                    orderValues.put("code", order.code);
                    orderValues.put("side", order.side);
                    orderValues.put("orderType", order.orderType);
                    orderValues.put("price", order.price == null ? null : order.price.toPlainString());
                    orderValues.put("qty", order.qty == null ? null : order.qty.toPlainString());
                    orderValues.put("filledQty", order.filledQty == null ? null : order.filledQty.toPlainString());
                    orderValues.put("status", order.status);
                    orderValues.put("rejectReason", order.rejectReason);
                    orderValues.put("tradeDate", order.tradeDate);
                    expected = new LinkedHashMap<>();
                    expected.put("orderType", order.orderType);
                    expected.put("orderPrice", order.price == null ? null : order.price.toPlainString());
                    expected.put("orderQty", order.qty);
                    expected.put("orderStatus", order.status);
                }
                List<Map<String, Object>> lookups = new ArrayList<>();
                lookups.add(AlertHits.lookup("trade_order", orderId, observedAt, orderValues));

                if (!reasons.isEmpty()) {
                    Map<String, Object> actual = new LinkedHashMap<>();
                    actual.put("accountId", accountId);
                    actual.put("code", code);
                    actual.put("side", side);
                    actual.put("price", price.toPlainString());
                    actual.put("qty", qty);
                    actual.put("amount", amount.toPlainString());
                    actual.put("orderFilledQty", order == null ? null : order.filledQty);
                    actual.put("reasonCodes", reasons);
                    Map<String, Object> impact = AlertHits.impact("EXPOSURE", amount.toPlainString(), "成交金额（已发生）");
                    out.hits.add(AlertHits.build(chain, e, detectedAtMs, fillId, AlertHits.evtOccurrenceKey(chain, e.eventId),
                            expected, actual, lookups, null, impact, null,
                            "委托-成交链路不一致：" + fillId,
                            "reasonCodes=" + String.join(",", reasons) + "；orderId=" + orderId + "；成交金额=" + amount.toPlainString(),
                            accountId, code, orderId, fillId, null));
                }
            } catch (SQLException ex) {
                out.skips.add(EvalSkip.of(chain, e, detectedAtMs, "LOOKUP_FAILED", sqlDetail(ex)));
            }
        }
        return out;
    }

    /** 按详设 §3.3.2 顺序收集全部原因；order 为 null 仍会收集 AMOUNT_MISMATCH。 */
    public static void decideChainReasons(RiskObservationDao.OrderRow order, String accountId, String code, String side,
                                          BigDecimal price, BigDecimal qty, BigDecimal amount, BigDecimal tol,
                                          List<String> reasons) {
        if (order == null) {
            reasons.add("ORDER_NOT_FOUND");
            if (amount.subtract(price.multiply(qty)).abs().compareTo(tol) > 0) reasons.add("AMOUNT_MISMATCH");
            return;
        }
        if (!Objects.equals(order.accountId, accountId)) reasons.add("ACCOUNT_MISMATCH");
        if (!Objects.equals(order.code, code)) reasons.add("CODE_MISMATCH");
        if (!eqIgnoreCase(order.side, side)) reasons.add("SIDE_MISMATCH");
        if (order.status != null
                && ("REJECTED".equalsIgnoreCase(order.status) || "CANCELLED".equalsIgnoreCase(order.status))) {
            reasons.add("ORDER_STATUS_INVALID");
        }
        if (order.qty != null && qty.compareTo(order.qty) > 0) reasons.add("FILL_QTY_EXCEEDS_ORDER");
        if (order.qty != null && order.filledQty != null && order.filledQty.compareTo(order.qty) > 0) reasons.add("OVERFILL");
        if (order.orderType != null && "LIMIT".equalsIgnoreCase(order.orderType) && order.price != null && price != null) {
            if (("BUY".equalsIgnoreCase(side) && price.compareTo(order.price) > 0)
                    || ("SELL".equalsIgnoreCase(side) && price.compareTo(order.price) < 0)) {
                reasons.add("LIMIT_PRICE_BREACH");
            }
        }
        if (amount.subtract(price.multiply(qty)).abs().compareTo(tol) > 0) reasons.add("AMOUNT_MISMATCH");
    }

    // ------------------------------------------------------------------ VOUCHER_BOOKING_MISMATCH (after CommitVisibilityGate)

    public static Outcome voucherBooking(AlertRuleSpec rule, NormalizedEvent e, String entryId, RiskObservationDao dao,
                                         long detectedAtMs) {
        Outcome out = new Outcome();
        String observedAt = com.hakira.ledger.flink.job.FlinkTime.formatEpochMs(detectedAtMs);
        try {
            RiskObservationDao.JournalRow journal = dao.findJournal(entryId);
            if (journal == null) return out; // not visible -> gate owns retries; never a Hit
            RiskObservationDao.LineSums sums = dao.findLineSums(entryId);
            RiskObservationDao.LinkRow link = dao.findLinkByEntryId(entryId);
            RiskObservationDao.FillRow fill = link == null ? null : dao.findFill(link.fillId);
            BigDecimal tol = rule.decimalParam("amountTolerance");
            if (tol == null) tol = new BigDecimal("0.01");
            List<String> reasons = new ArrayList<>();
            decideVoucherReasons(journal, sums, link, fill, tol, reasons);

            List<Map<String, Object>> lookups = new ArrayList<>();
            Map<String, Object> jv = new LinkedHashMap<>();
            jv.put("entryId", journal.entryId);
            jv.put("entryDate", journal.entryDate);
            jv.put("voucherNo", journal.voucherNo);
            jv.put("totalDebit", journal.totalDebit == null ? null : journal.totalDebit.toPlainString());
            jv.put("totalCredit", journal.totalCredit == null ? null : journal.totalCredit.toPlainString());
            jv.put("status", journal.status);
            lookups.add(AlertHits.lookup("journal_entry", entryId, observedAt, jv));
            Map<String, Object> lsv = new LinkedHashMap<>();
            lsv.put("entryId", entryId);
            lsv.put("debitSum", sums.debitSum.toPlainString());
            lsv.put("creditSum", sums.creditSum.toPlainString());
            lsv.put("lineCount", sums.lineCount);
            lookups.add(AlertHits.lookup("journal_entry_line", entryId, observedAt, lsv));
            Map<String, Object> linkValues = new LinkedHashMap<>();
            linkValues.put("found", link != null);
            if (link != null) {
                linkValues.put("fillId", link.fillId);
                linkValues.put("entryId", link.entryId);
                linkValues.put("voucherNo", link.voucherNo);
            }
            lookups.add(AlertHits.lookup("trade_voucher_link", entryId, observedAt, linkValues));
            Map<String, Object> fillValues = new LinkedHashMap<>();
            fillValues.put("found", fill != null);
            if (fill != null) {
                fillValues.put("fillId", fill.fillId);
                fillValues.put("accountId", fill.accountId);
                fillValues.put("code", fill.code);
                fillValues.put("side", fill.side);
                fillValues.put("amount", fill.amount == null ? null : fill.amount.toPlainString());
                fillValues.put("costBasis", fill.costBasis == null ? null : fill.costBasis.toPlainString());
                fillValues.put("commission", fill.commission == null ? null : fill.commission.toPlainString());
                fillValues.put("stampDuty", fill.stampDuty == null ? null : fill.stampDuty.toPlainString());
                fillValues.put("transferFee", fill.transferFee == null ? null : fill.transferFee.toPlainString());
            }
            lookups.add(AlertHits.lookup("trade_fill", link == null ? null : link.fillId, observedAt, fillValues));

            if (!reasons.isEmpty()) {
                Map<String, Object> expected = RiskJson.map("balanced", true, "lineSumMatchesTotal", true,
                        "matchBookingFormula", true);
                Map<String, Object> actual = new LinkedHashMap<>();
                actual.put("totalDebit", journal.totalDebit == null ? null : journal.totalDebit.toPlainString());
                actual.put("totalCredit", journal.totalCredit == null ? null : journal.totalCredit.toPlainString());
                actual.put("lineDebitSum", sums.debitSum.toPlainString());
                actual.put("lineCreditSum", sums.creditSum.toPlainString());
                actual.put("reasonCodes", reasons);
                actual.put("fillId", link == null ? null : link.fillId);
                Map<String, Object> impact = AlertHits.impact("EXPOSURE",
                        journal.totalDebit == null ? null : journal.totalDebit.toPlainString(),
                        "凭证合计金额（凭证-账簿不一致）");
                out.hits.add(AlertHits.build(rule, e, detectedAtMs, entryId, AlertHits.evtOccurrenceKey(rule, e.eventId),
                        expected, actual, lookups, null, impact, null,
                        "凭证金额与成交不一致：" + entryId,
                        "reasonCodes=" + String.join(",", reasons) + "；totalDebit="
                                + (journal.totalDebit == null ? "null" : journal.totalDebit.toPlainString())
                                + "；totalCredit=" + (journal.totalCredit == null ? "null" : journal.totalCredit.toPlainString()),
                        fill == null ? null : fill.accountId, fill == null ? null : fill.code, null,
                        link == null ? null : link.fillId, entryId));
            }
        } catch (SQLException ex) {
            out.skips.add(EvalSkip.of(rule, e, detectedAtMs, "LOOKUP_FAILED", sqlDetail(ex)));
        }
        return out;
    }

    public static void decideVoucherReasons(RiskObservationDao.JournalRow j, RiskObservationDao.LineSums ls,
                                            RiskObservationDao.LinkRow link, RiskObservationDao.FillRow fill,
                                            BigDecimal tol, List<String> reasons) {
        BigDecimal totalDebit = j.totalDebit == null ? BigDecimal.ZERO : j.totalDebit;
        BigDecimal totalCredit = j.totalCredit == null ? BigDecimal.ZERO : j.totalCredit;
        BigDecimal lineDebit = ls == null || ls.debitSum == null ? BigDecimal.ZERO : ls.debitSum;
        BigDecimal lineCredit = ls == null || ls.creditSum == null ? BigDecimal.ZERO : ls.creditSum;
        if (totalDebit.compareTo(totalCredit) != 0) reasons.add("NOT_BALANCED");
        if (totalDebit.subtract(lineDebit).abs().compareTo(tol) > 0
                || totalCredit.subtract(lineCredit).abs().compareTo(tol) > 0) {
            reasons.add("LINE_SUM_MISMATCH");
        }
        if (link != null && fill != null && fill.amount != null && fill.side != null) {
            BigDecimal fees = BigDecimal.ZERO;
            if (fill.commission != null) fees = fees.add(fill.commission);
            if (fill.stampDuty != null) fees = fees.add(fill.stampDuty);
            if (fill.transferFee != null) fees = fees.add(fill.transferFee);
            BigDecimal expected = null;
            if ("BUY".equalsIgnoreCase(fill.side)) {
                expected = fill.amount.add(fees);
            } else if ("SELL".equalsIgnoreCase(fill.side)) {
                BigDecimal cost = fill.costBasis == null ? fill.amount : fill.costBasis;
                expected = fill.amount.max(cost);
            }
            if (expected != null && totalDebit.subtract(expected).abs().compareTo(tol) > 0) {
                reasons.add("AMOUNT_MISMATCH");
            }
        }
    }

    // ------------------------------------------------------------------ FILL_WITHOUT_VOUCHER grace hit

    public static AlertHit fillWithoutVoucherHit(AlertRuleSpec rule, PendingFill p, RiskObservationDao.ConsumeLogRow log,
                                                 long detectedAtMs, boolean lateArrival, boolean isReplay, String observedAt) {
        NormalizedEvent e = new NormalizedEvent();
        e.eventId = p.eventId;
        e.eventType = "ORDER_FILLED";
        e.occurredAt = p.occurredAt;
        e.publishedAt = p.publishedAt;
        e.receivedAt = p.receivedAt;
        e.occurredAtEpochMs = p.occurredAtEpochMs;
        e.lateArrival = lateArrival;

        List<Map<String, Object>> lookups = new ArrayList<>();
        Map<String, Object> linkValues = new LinkedHashMap<>();
        linkValues.put("found", false);
        lookups.add(AlertHits.lookup("trade_voucher_link", p.fillId, observedAt, linkValues));
        Map<String, Object> logValues = new LinkedHashMap<>();
        logValues.put("found", log != null);
        if (log != null) {
            logValues.put("status", log.status);
            logValues.put("entryId", log.entryId);
            logValues.put("voucherNo", log.voucherNo);
            logValues.put("errorMsg", log.errorMsg);
        }
        lookups.add(AlertHits.lookup("event_consume_log", p.fillId, observedAt, logValues));

        long graceMs = rule.longParam("graceMs", 120000L);
        Map<String, Object> expected = RiskJson.map("voucherLink", "MISSING_AFTER_" + graceMs + "ms");
        Map<String, Object> actual = new LinkedHashMap<>();
        actual.put("linkFound", false);
        actual.put("consumeLogStatus", log == null ? null : log.status);
        actual.put("amount", p.amount);
        actual.put("fees", p.fees);
        BigDecimal unbooked = new BigDecimal(p.amount == null ? "0" : p.amount)
                .add(new BigDecimal(p.fees == null ? "0" : p.fees));
        Map<String, Object> potential = AlertHits.impact("UNBOOKED_AMOUNT", unbooked.toPlainString(),
                "成交已发生但未生成凭证的金额（推断）");
        AlertHit h = AlertHits.build(rule, e, detectedAtMs, p.fillId, AlertHits.timerOccurrenceKey(rule, p.eventId),
                expected, actual, lookups, null, null, potential,
                "成交无凭证：" + p.fillId,
                "宽限 " + graceMs + "ms 到期仍无 trade_voucher_link（金额=" + p.amount + "，费用=" + p.fees + "）",
                p.accountId, p.code, null, p.fillId, null);
        h.lateArrival = lateArrival;
        h.isReplay = isReplay;
        return h;
    }

    public static String sqlDetail(SQLException ex) {
        String msg = ex.getClass().getSimpleName() + ": " + (ex.getMessage() == null ? "" : ex.getMessage());
        return msg.length() > 400 ? msg.substring(0, 400) : msg;
    }

    private static boolean eqIgnoreCase(String a, String b) {
        if (a == null) return b == null;
        return b != null && a.trim().equalsIgnoreCase(b.trim());
    }
}
