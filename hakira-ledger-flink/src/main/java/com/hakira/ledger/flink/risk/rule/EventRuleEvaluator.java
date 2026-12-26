package com.hakira.ledger.flink.risk.rule;

import com.hakira.ledger.flink.job.FlinkTime;
import com.hakira.ledger.flink.model.NormalizedEvent;
import com.hakira.ledger.flink.risk.model.AlertHit;
import com.hakira.ledger.flink.risk.model.AlertRuleSpec;
import com.hakira.ledger.flink.risk.model.EvalSkip;
import com.hakira.ledger.flink.risk.util.RiskJson;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 事件型规则纯函数（STREAM-001 / STREAM-002 / BIG_AMOUNT）与必填字段校验。
 * 观测型/宽限/窗口规则的字段校验也集中在这里，避免重复写 skip。
 */
public final class EventRuleEvaluator {
    private EventRuleEvaluator() {}

    public static class Outcome {
        public final List<AlertHit> hits = new ArrayList<>();
        public final List<EvalSkip> skips = new ArrayList<>();
    }

    public static Outcome evaluateOrderFilled(NormalizedEvent e, Map<String, Object> data, long detectedAtMs) {
        Outcome out = new Outcome();
        String fillId = EventFields.text(data, "fillId");
        String code = EventFields.text(data, "code");
        String side = EventFields.text(data, "side");
        BigDecimal amount = EventFields.decimal(data, "amount");
        if (fillId == null || code == null || side == null || amount == null) return out;
        AlertRuleSpec big = RiskRuleCatalog.require("BIG_AMOUNT");
        BigDecimal threshold = big.decimalParam("amountGte");
        if (threshold == null) threshold = new BigDecimal("1000000");
        if (amount.compareTo(threshold) < 0) return out;

        Map<String, Object> expected = RiskJson.map("threshold", threshold.toPlainString(), "comparator", ">=");
        Map<String, Object> actual = RiskJson.map(
                "amount", amount.toPlainString(), "code", code, "side", side);
        Map<String, Object> impact = AlertHits.impact("EXPOSURE", amount.toPlainString(), "单笔成交金额（已发生）");
        AlertHit hit = AlertHits.build(big, e, detectedAtMs, fillId, AlertHits.evtOccurrenceKey(big, e.eventId),
                expected, actual, null, null, impact, null,
                "大额成交：" + fillId,
                "成交金额 " + amount.toPlainString() + " ≥ " + threshold.toPlainString(),
                EventFields.text(data, "accountId"), code, EventFields.text(data, "orderId"), fillId, null);
        out.hits.add(hit);
        return out;
    }

    public static Outcome evaluateAudit(NormalizedEvent e, Map<String, Object> data, long detectedAtMs) {
        Outcome out = new Outcome();
        if (!EventFields.isAudit(e)) return out;
        String op = EventFields.auditOperation(e, data);
        if (!RiskRuleCatalog.isHighRiskOperation(op)) return out;
        String entityType = EventFields.text(data, "entityType");
        String entityId = EventFields.text(data, "entityId");
        if (entityType == null || entityId == null) return out;
        String operator = EventFields.operator(data);
        String detail = EventFields.text(data, "detail");
        String entryId = "JOURNAL_ENTRY".equals(entityType) ? entityId : null;

        AlertRuleSpec r1 = RiskRuleCatalog.require("STREAM-001");
        Map<String, Object> expected1 = RiskJson.map("operations", RiskRuleCatalog.HIGH_RISK_OPS);
        Map<String, Object> actual1 = new LinkedHashMap<>();
        actual1.put("operation", op);
        actual1.put("operator", operator);
        actual1.put("entityType", entityType);
        actual1.put("entityId", entityId);
        actual1.put("detail", detail);
        out.hits.add(AlertHits.build(r1, e, detectedAtMs, entityId, AlertHits.evtOccurrenceKey(r1, e.eventId),
                expected1, actual1, null, null, null, null,
                "高危操作：" + op,
                "操作人=" + operator + "，对象=" + entityType + ":" + entityId + "，详情=" + (detail == null ? "" : detail),
                null, null, null, null, entryId));

        int hourSh = Instant.ofEpochMilli(e.occurredAtEpochMs).atZone(FlinkTime.SHANGHAI).getHour();
        int workStart = 6;
        int workEnd = 22;
        AlertRuleSpec r2 = RiskRuleCatalog.require("STREAM-002");
        workStart = r2.intParam("workStartHour", 6);
        workEnd = r2.intParam("workEndHour", 22);
        if (hourSh < workStart || hourSh >= workEnd) {
            Map<String, Object> expected2 = RiskJson.map("workStartHour", workStart, "workEndHour", workEnd);
            Map<String, Object> actual2 = RiskJson.map("hourSh", hourSh, "occurredAt", e.occurredAt);
            out.hits.add(AlertHits.build(r2, e, detectedAtMs, entityId, AlertHits.evtOccurrenceKey(r2, e.eventId),
                    expected2, actual2, null, null, null, null,
                    "非工作时间高危操作：" + op,
                    "操作人=" + operator + "，对象=" + entityType + ":" + entityId + "，上海时间 " + hourSh + " 时，occurredAt=" + e.occurredAt,
                    null, null, null, null, entryId));
        }
        return out;
    }

    /** ORDER_FILLED 各规则的必填字段校验：缺失 → 对应规则一条 EVENT_FIELD_MISSING（detail=缺失字段名）。 */
    public static List<EvalSkip> validateOrderFilledFields(NormalizedEvent e, Map<String, Object> data, long detectedAtMs) {
        List<EvalSkip> skips = new ArrayList<>();
        if (!"ORDER_FILLED".equals(e.eventType)) return skips;
        Map<String, List<String>> textFields = new LinkedHashMap<>();
        Map<String, List<String>> decimalFields = new LinkedHashMap<>();
        textFields.put("BIG_AMOUNT", Arrays.asList("fillId", "code", "side"));
        decimalFields.put("BIG_AMOUNT", Arrays.asList("amount"));
        textFields.put("FILL_WITHOUT_VOUCHER", Arrays.asList("fillId", "code", "side"));
        decimalFields.put("FILL_WITHOUT_VOUCHER", Arrays.asList("amount"));
        textFields.put("NEGATIVE_CASH", Arrays.asList("accountId"));
        decimalFields.put("NEGATIVE_CASH", new ArrayList<>());
        textFields.put("ORDER_FILL_CHAIN_INVALID", Arrays.asList("fillId", "orderId", "accountId", "code", "side"));
        decimalFields.put("ORDER_FILL_CHAIN_INVALID", Arrays.asList("price", "qty", "amount"));
        textFields.put("DUPLICATE_FILL_EVENT", Arrays.asList("fillId"));
        decimalFields.put("DUPLICATE_FILL_EVENT", new ArrayList<>());
        textFields.put("TRADE_BURST_1M", Arrays.asList("accountId"));
        decimalFields.put("TRADE_BURST_1M", new ArrayList<>());
        textFields.put("ACCOUNT_DAILY_AMOUNT", Arrays.asList("accountId"));
        decimalFields.put("ACCOUNT_DAILY_AMOUNT", Arrays.asList("amount"));

        for (Map.Entry<String, List<String>> en : textFields.entrySet()) {
            String code = en.getKey();
            List<String> miss = EventFields.missing(data, e, en.getValue(), decimalFields.getOrDefault(code, new ArrayList<>()));
            if ((code.equals("DUPLICATE_FILL_EVENT") || code.equals("ACCOUNT_DAILY_AMOUNT"))
                    && !EventFields.validTradeDate(e.tradeDate) && !miss.contains("tradeDate")) {
                miss.add("tradeDate");
            }
            if (!miss.isEmpty()) {
                AlertRuleSpec rule = RiskRuleCatalog.require(code);
                skips.add(EvalSkip.of(rule, e, detectedAtMs, "EVENT_FIELD_MISSING", String.join(",", miss)));
            }
        }
        return skips;
    }

    /** AUDIT.* 各规则的必填字段校验。operator 缺失按 system，不算缺失。 */
    public static List<EvalSkip> validateAuditFields(NormalizedEvent e, Map<String, Object> data, long detectedAtMs) {
        List<EvalSkip> skips = new ArrayList<>();
        if (!EventFields.isAudit(e)) return skips;
        String op = EventFields.auditOperation(e, data);
        String entityType = EventFields.text(data, "entityType");
        String entityId = EventFields.text(data, "entityId");
        if (RiskRuleCatalog.isHighRiskOperation(op)) {
            List<String> miss = new ArrayList<>();
            if (entityType == null) miss.add("entityType");
            if (entityId == null) miss.add("entityId");
            if (!miss.isEmpty()) {
                for (String code : new String[]{"STREAM-001", "STREAM-002"}) {
                    skips.add(EvalSkip.of(RiskRuleCatalog.require(code), e, detectedAtMs,
                            "EVENT_FIELD_MISSING", String.join(",", miss)));
                }
            }
        }
        if ("REVERSE_ENTRY".equals(op) && entityId == null) {
            skips.add(EvalSkip.of(RiskRuleCatalog.require("MULTI_REVERSAL_5M"), e, detectedAtMs,
                    "EVENT_FIELD_MISSING", "entityId"));
        }
        if ("AUDIT.TRADE_BOOKED".equals(e.eventType) && entityId == null) {
            skips.add(EvalSkip.of(RiskRuleCatalog.require("VOUCHER_BOOKING_MISMATCH"), e, detectedAtMs,
                    "EVENT_FIELD_MISSING", "entityId"));
        }
        return skips;
    }
}
