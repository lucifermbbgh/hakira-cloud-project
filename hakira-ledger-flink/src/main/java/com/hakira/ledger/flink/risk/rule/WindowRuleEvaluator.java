package com.hakira.ledger.flink.risk.rule;

import com.hakira.ledger.flink.job.FlinkTime;
import com.hakira.ledger.flink.model.NormalizedEvent;
import com.hakira.ledger.flink.risk.model.AlertHit;
import com.hakira.ledger.flink.risk.model.AlertRuleSpec;
import com.hakira.ledger.flink.risk.model.WindowAgg;
import com.hakira.ledger.flink.risk.model.WindowSpec;
import com.hakira.ledger.flink.risk.util.RiskJson;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 5 条窗口规则（DUPLICATE_FILL_EVENT / MULTI_REVERSAL_5M / HIGH_RISK_OPS_5M / TRADE_BURST_1M / ACCOUNT_DAILY_AMOUNT）纯逻辑。 */
public final class WindowRuleEvaluator {
    private WindowRuleEvaluator() {}

    public static class Bounds {
        public long startMs;
        public long endMs;
        public String key;
    }

    public static boolean matches(AlertRuleSpec rule, NormalizedEvent e, Map<String, Object> data) {
        switch (rule.ruleCode) {
            case "DUPLICATE_FILL_EVENT":
                return "ORDER_FILLED".equals(e.eventType) && EventFields.text(data, "fillId") != null
                        && EventFields.validTradeDate(e.tradeDate);
            case "TRADE_BURST_1M":
                return "ORDER_FILLED".equals(e.eventType) && EventFields.text(data, "accountId") != null;
            case "ACCOUNT_DAILY_AMOUNT":
                return "ORDER_FILLED".equals(e.eventType) && EventFields.text(data, "accountId") != null
                        && EventFields.decimal(data, "amount") != null && EventFields.validTradeDate(e.tradeDate);
            case "MULTI_REVERSAL_5M":
                return EventFields.isAudit(e) && "REVERSE_ENTRY".equals(EventFields.auditOperation(e, data))
                        && EventFields.text(data, "entityId") != null;
            case "HIGH_RISK_OPS_5M":
                return EventFields.isAudit(e)
                        && RiskRuleCatalog.isHighRiskOperation(EventFields.auditOperation(e, data))
                        && EventFields.operator(data) != null;
            default:
                return false;
        }
    }

    /** keyBy 的 key 与 subjectId 相同（fillId/entryId/operator/accountId）。 */
    public static String keyValue(AlertRuleSpec rule, NormalizedEvent e, Map<String, Object> data) {
        switch (rule.ruleCode) {
            case "DUPLICATE_FILL_EVENT":
                return EventFields.text(data, "fillId");
            case "MULTI_REVERSAL_5M":
                return EventFields.text(data, "entityId");
            case "HIGH_RISK_OPS_5M":
                return EventFields.operator(data);
            case "TRADE_BURST_1M":
            case "ACCOUNT_DAILY_AMOUNT":
                return EventFields.text(data, "accountId");
            default:
                return null;
        }
    }

    /** 分钟窗口按 occurredAt epoch 取整；日窗口按 tradeDate 的上海自然日 [00:00, 次日 00:00)。 */
    public static Bounds bounds(AlertRuleSpec rule, WindowSpec spec, NormalizedEvent e) {
        Bounds b = new Bounds();
        if (spec.byTradeDate) {
            if (!EventFields.validTradeDate(e.tradeDate)) return null;
            LocalDate d = LocalDate.parse(e.tradeDate);
            b.startMs = d.atStartOfDay(FlinkTime.SHANGHAI).toInstant().toEpochMilli();
            b.endMs = b.startMs + 86_400_000L;
            b.key = e.tradeDate;
        } else {
            long ws = Math.floorDiv(e.occurredAtEpochMs, spec.windowMs) * spec.windowMs;
            b.startMs = ws;
            b.endMs = ws + spec.windowMs;
            b.key = String.valueOf(ws);
        }
        return b;
    }

    public static BigDecimal amountFor(AlertRuleSpec rule, Map<String, Object> data) {
        return EventFields.decimal(data, "amount");
    }

    public static boolean isAmountRule(AlertRuleSpec rule) {
        return rule.decimalParam("amountGte") != null;
    }

    public static boolean thresholdReached(AlertRuleSpec rule, WindowAgg agg) {
        BigDecimal amountGte = rule.decimalParam("amountGte");
        if (amountGte != null) return agg.amountSumDecimal().compareTo(amountGte) >= 0;
        int threshold = rule.intParam("threshold", Integer.MAX_VALUE);
        return agg.count >= threshold;
    }

    public static AlertHit buildHit(AlertRuleSpec rule, WindowSpec spec, NormalizedEvent e, Map<String, Object> data,
                                    WindowAgg agg, long detectedAtMs) {
        String subjectId = keyValue(rule, e, data);
        String windowStart = FlinkTime.formatEpochMs(agg.windowStartMs);
        String windowEnd = FlinkTime.formatEpochMs(agg.windowEndMs);
        Map<String, Object> expected = new LinkedHashMap<>();
        if (isAmountRule(rule)) {
            expected.put("amountGte", rule.decimalParam("amountGte").toPlainString());
        } else {
            expected.put("threshold", String.valueOf(rule.intParam("threshold", 0)));
        }
        expected.put("window", spec.window);

        Map<String, Object> actual = new LinkedHashMap<>();
        actual.put("count", agg.count);
        actual.put("distinctEventIds", agg.seenEventIds.size());
        actual.put("amountSum", agg.amountSum);
        actual.put("windowStart", windowStart);
        actual.put("windowEnd", windowEnd);

        Map<String, Object> windowObs = new LinkedHashMap<>();
        windowObs.put("from", windowStart);
        windowObs.put("to", windowEnd);
        windowObs.put("count", agg.count);
        windowObs.put("amountSum", agg.amountSum);
        windowObs.put("distinctEventIds", agg.seenEventIds.size());
        windowObs.put("sourceEventCount", agg.count);

        Map<String, Object> actualImpact = null;
        if ("ACCOUNT_DAILY_AMOUNT".equals(rule.ruleCode)) {
            actualImpact = AlertHits.impact("EXPOSURE", agg.amountSum, "当日累计成交金额");
        }

        String title;
        String summary;
        switch (rule.ruleCode) {
            case "DUPLICATE_FILL_EVENT":
                title = "同一成交重复事件：" + subjectId;
                summary = "交易日内出现 " + agg.count + " 个不同 ORDER_FILLED 事件（阈值 " + rule.intParam("threshold", 2) + "）";
                break;
            case "MULTI_REVERSAL_5M":
                title = "短期多次冲销：" + subjectId;
                summary = "5m 窗口内冲销 " + agg.count + " 次（阈值 " + rule.intParam("threshold", 2) + "）";
                break;
            case "HIGH_RISK_OPS_5M":
                title = "高危操作频次异常：" + subjectId;
                summary = "5m 窗口内高危操作 " + agg.count + " 次（阈值 " + rule.intParam("threshold", 5) + "）";
                break;
            case "TRADE_BURST_1M":
                title = "成交频次异常：" + subjectId;
                summary = "1m 窗口内成交 " + agg.count + " 笔（阈值 " + rule.intParam("threshold", 10) + "）";
                break;
            case "ACCOUNT_DAILY_AMOUNT":
                title = "账户日累计成交额超限：" + subjectId;
                summary = "当日累计成交金额 " + agg.amountSum + " ≥ " + rule.decimalParam("amountGte").toPlainString();
                break;
            default:
                title = rule.ruleName + "：" + subjectId;
                summary = rule.ruleName + " 命中";
                break;
        }

        String accountId = data == null ? null : EventFields.text(data, "accountId");
        String code = data == null ? null : EventFields.text(data, "code");
        String fillId = "DUPLICATE_FILL_EVENT".equals(rule.ruleCode) ? subjectId
                : (data == null ? null : EventFields.text(data, "fillId"));
        String entryId = "MULTI_REVERSAL_5M".equals(rule.ruleCode) ? subjectId : null;
        AlertHit h = AlertHits.build(rule, e, detectedAtMs, subjectId,
                AlertHits.winOccurrenceKey(rule, subjectId, agg.windowKey),
                expected, actual, null, windowObs, actualImpact, null, title, summary,
                accountId, code, null, fillId, entryId);
        List<String> ids = new ArrayList<>(agg.firstEventIds(200));
        h.sourceEventIds = ids;
        h.windowStart = windowStart;
        h.windowEnd = windowEnd;
        return h;
    }
}
