package com.hakira.ledger.quant.evaluation.service;

import com.hakira.ledger.quant.evaluation.model.EvaluationPlan;
import com.hakira.ledger.quant.evaluation.model.EvaluationSample;
import com.hakira.ledger.quant.evaluation.support.EvaluationSupport;
import com.hakira.ledger.quant.research.support.ResearchSupport;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** PHASE3-09 门槛 / EXPLORATORY 状态机 / 停止规则解释。 */
@Service
public class EvaluationVerdictResolver {

    public static class Result {
        public String conclusionLevel;
        public String sampleStatus;
        public String verdict;
        public String verdictReason;
        public List<String> blockingReasons = new ArrayList<>();
        public BigDecimal primaryMetricValue;
        public int primaryMetricN;
    }

    public Map<String, Object> resolveStopping(EvaluationPlan plan, List<EvaluationSample> samples,
                                                BigDecimal maxDrawdown, boolean windowClosed) {
        List<EvaluationSample> R = new ArrayList<>();
        for (EvaluationSample s : samples) if (s.inMetric) R.add(s);
        R.sort(Comparator.comparing((EvaluationSample s) -> s.reviewDate, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(s -> s.decisionId, Comparator.nullsLast(String::compareTo)));
        int streak = 0;
        for (int i = R.size() - 1; i >= 0; i--) {
            BigDecimal nr = R.get(i).netReturn;
            if (nr != null && nr.signum() < 0) streak++; else break;
        }
        List<String> triggered = new ArrayList<>();
        if (plan.stopIfDrawdownExceeds != null && maxDrawdown != null
                && maxDrawdown.compareTo(plan.stopIfDrawdownExceeds) > 0) triggered.add("STOP_IF_DRAWDOWN_EXCEEDS");
        if (plan.stopIfLossStreak != null && streak >= plan.stopIfLossStreak) triggered.add("STOP_IF_LOSS_STREAK");

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("stopAfterDate", plan.stopAfterDate == null ? null : plan.stopAfterDate.toString());
        m.put("effectiveWindowEnd", plan.effectiveWindowEnd == null ? null : plan.effectiveWindowEnd.toString());
        m.put("windowClosed", windowClosed);
        m.put("stopIfDrawdownExceeds", plan.stopIfDrawdownExceeds);
        m.put("stopIfLossStreak", plan.stopIfLossStreak);
        m.put("fired", !triggered.isEmpty());
        m.put("triggered", triggered);
        m.put("maxDrawdown", maxDrawdown);
        m.put("observedLossStreak", streak);
        return m;
    }

    public int primaryMetricObservation(Map<String, Object> metrics, String primaryMetric) {
        Object obs = metrics.get("observations");
        if (obs instanceof Map<?, ?> om) {
            Object n = om.get(EvaluationSupport.metricKeyForPrimary(primaryMetric));
            if (n instanceof Number num) return num.intValue();
        }
        return 0;
    }

    public Result resolve(EvaluationPlan plan, LocalDate asOfDate, Map<String, Object> metrics,
                          Map<String, Object> counts, Map<String, Object> stopping) {
        Result r = new Result();
        String metricKey = EvaluationSupport.metricKeyForPrimary(plan.primaryMetric);
        r.primaryMetricValue = (BigDecimal) metrics.get(metricKey);
        r.primaryMetricN = primaryMetricObservation(metrics, plan.primaryMetric);

        boolean windowClosed = !asOfDate.isBefore(plan.effectiveWindowEnd);
        Object trig = stopping == null ? null : stopping.get("triggered");
        boolean stopFired = trig instanceof List<?> l && !l.isEmpty();
        int formalSampleCount = intOf(counts.get("formalSampleCount"));
        boolean insufficientSample = formalSampleCount < plan.minSamples;
        boolean insufficientMetric = r.primaryMetricN < plan.minSamples;

        List<String> blocking = new ArrayList<>();
        if (!windowClosed) blocking.add("WINDOW_NOT_CLOSED");
        if (insufficientSample) blocking.add("INSUFFICIENT_SAMPLE");
        if (insufficientMetric) blocking.add("INSUFFICIENT_PRIMARY_METRIC");

        if (!windowClosed) {
            r.sampleStatus = "WINDOW_OPEN"; r.conclusionLevel = "EXPLORATORY"; r.verdict = null;
        } else if (stopFired && (insufficientSample || insufficientMetric)) {
            r.sampleStatus = "STOPPED_BEFORE_THRESHOLD"; r.conclusionLevel = "EXPLORATORY"; r.verdict = null;
            blocking.add("STOPPING_RULE_FIRED");
        } else if (insufficientSample) {
            r.sampleStatus = "INSUFFICIENT_SAMPLE"; r.conclusionLevel = "EXPLORATORY"; r.verdict = null;
        } else if (insufficientMetric) {
            r.sampleStatus = "INSUFFICIENT_PRIMARY_METRIC"; r.conclusionLevel = "EXPLORATORY"; r.verdict = null;
        } else {
            r.sampleStatus = "READY"; r.conclusionLevel = "FORMAL"; blocking.clear();
            if (stopFired) {
                r.verdict = "STOPPED_BY_RULE";
                r.verdictReason = stoppedReason(plan, stopping);
            } else if (r.primaryMetricValue == null) {
                r.verdict = "INCONCLUSIVE";
                r.verdictReason = "PRIMARY_METRIC_UNDEFINED: " + plan.primaryMetric + "=null ("
                        + ("PROFIT_FACTOR".equals(plan.primaryMetric) ? "NO_LOSSES" : "UNDEFINED") + ")";
            } else {
                boolean match = matches(r.primaryMetricValue, plan.criteriaOperator, plan.criteriaThreshold);
                r.verdict = match ? "CRITERIA_MET" : "CRITERIA_NOT_MET";
                r.verdictReason = plan.primaryMetric + "=" + r.primaryMetricValue.toPlainString() + " "
                        + plan.criteriaOperator + " " + plan.criteriaThresholdText + " → " + match;
            }
        }
        r.blockingReasons = blocking;
        return r;
    }

    private String stoppedReason(EvaluationPlan plan, Map<String, Object> stopping) {
        Object trigObj = stopping.get("triggered");
        List<?> trig = trigObj instanceof List<?> l ? l : List.of();
        List<String> parts = new ArrayList<>();
        if (trig.contains("STOP_IF_DRAWDOWN_EXCEEDS")) {
            Object md = stopping.get("maxDrawdown");
            parts.add("stopIfDrawdownExceeds=" + plain(plan.stopIfDrawdownExceeds) + ", maxDrawdown="
                    + (md instanceof BigDecimal bd ? bd.toPlainString() : "null"));
        }
        if (trig.contains("STOP_IF_LOSS_STREAK")) {
            parts.add("stopIfLossStreak=" + plan.stopIfLossStreak + ", observedLossStreak="
                    + stopping.get("observedLossStreak"));
        }
        return "STOPPED_BY_RULE: " + String.join("; ", parts);
    }

    private static String plain(BigDecimal v) { return v == null ? "null" : v.toPlainString(); }

    public static boolean matches(BigDecimal value, String op, BigDecimal threshold) {
        if (value == null || threshold == null) return false;
        return switch (op == null ? "" : op) {
            case ">=" -> value.compareTo(threshold) >= 0;
            case ">" -> value.compareTo(threshold) > 0;
            case "<=" -> value.compareTo(threshold) <= 0;
            case "<" -> value.compareTo(threshold) < 0;
            default -> throw ResearchSupport.bad("INVALID_SUCCESS_CRITERIA", "operator=" + op);
        };
    }

    private static int intOf(Object v) {
        Integer n = EvaluationSupport.integer(v);
        return n == null ? 0 : n;
    }
}
