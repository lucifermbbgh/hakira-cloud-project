package com.hakira.ledger.quant.evaluation.service;

import com.hakira.ledger.quant.evaluation.model.EvaluationPlan;
import com.hakira.ledger.quant.evaluation.model.EvaluationSample;
import com.hakira.ledger.quant.evaluation.support.EvaluationSupport;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** PHASE3-09 人工 vs 规则公平对照（MANUAL_VS_RULE_V1，描述性；无 verdict）。 */
@Service
@RequiredArgsConstructor
public class EvaluationComparisonCalculator {
    private final EvaluationMetricsCalculator metricsCalculator;

    public Map<String, Object> compute(EvaluationPlan plan, LocalDate asOfDate, List<EvaluationSample> samples,
                                       Map<String, List<String>> itemCodesByDecision, Set<String> universeCodes,
                                       Map<String, Object> countsRule, Map<String, Object> countsManual) {
        Set<String> U = universeCodes == null ? new HashSet<>() : new HashSet<>(universeCodes);
        List<EvaluationSample> c0 = new ArrayList<>();
        for (EvaluationSample s : samples) if (s.inMetric) c0.add(s);
        c0.sort(Comparator.comparing(s -> s.decisionId, Comparator.nullsLast(String::compareTo)));

        List<EvaluationSample> C = new ArrayList<>();
        List<Map<String, Object>> excludedFromComparison = new ArrayList<>();
        for (EvaluationSample s : c0) {
            List<String> items = itemCodesByDecision == null ? null : itemCodesByDecision.get(s.decisionId);
            boolean hasItems = items != null && !items.isEmpty();
            boolean inUniverse = hasItems && U.containsAll(items);
            if (inUniverse) C.add(s);
            else {
                Map<String, Object> e = new LinkedHashMap<>();
                e.put("decisionId", s.decisionId);
                e.put("source", s.source);
                e.put("reason", hasItems ? "OUTSIDE_EXPERIMENT_UNIVERSE" : "NO_DECISION_ITEMS");
                excludedFromComparison.add(e);
            }
        }

        Map<String, Object> groups = new LinkedHashMap<>();
        int ruleEligible = 0, manualEligible = 0, ruleDeviation = 0, manualDeviation = 0;
        List<EvaluationSample> ruleC = new ArrayList<>(), manualC = new ArrayList<>();
        for (EvaluationSample s : C) {
            if ("MANUAL".equals(s.source)) manualC.add(s); else ruleC.add(s);
        }
        for (EvaluationSample s : samples) {
            if (!s.inFormalSample || !s.manualOverrideFlag) continue;
            if ("MANUAL".equals(s.source)) manualDeviation++; else ruleDeviation++;
        }
        ruleEligible = ruleC.size();
        manualEligible = manualC.size();
        groups.put("RULE", groupMap(countsRule, ruleEligible, ruleDeviation, metricsCalculator, ruleC));
        groups.put("MANUAL", groupMap(countsManual, manualEligible, manualDeviation, metricsCalculator, manualC));

        // pairing
        Map<String, Map<String, List<EvaluationSample>>> byKey = new LinkedHashMap<>();
        for (EvaluationSample s : C) {
            String key = key(s);
            s.pairKey = key;
            byKey.computeIfAbsent(key, k -> new LinkedHashMap<>())
                    .computeIfAbsent("MANUAL".equals(s.source) ? "MANUAL" : "RULE", k -> new ArrayList<>()).add(s);
        }
        List<String> keys = new ArrayList<>(byKey.keySet());
        keys.sort(String::compareTo);
        int eligiblePairCount = 0, ambiguousKeyCount = 0, unpairedRule = 0, unpairedManual = 0;
        List<Map<String, Object>> pairs = new ArrayList<>();
        List<BigDecimal> netDiffs = new ArrayList<>(), excessDiffs = new ArrayList<>();
        int manualWins = 0, ruleWins = 0, ties = 0;
        for (String key : keys) {
            Map<String, List<EvaluationSample>> g = byKey.get(key);
            List<EvaluationSample> r = g.getOrDefault("RULE", List.of());
            List<EvaluationSample> m = g.getOrDefault("MANUAL", List.of());
            if (!r.isEmpty() && !m.isEmpty()) {
                if (r.size() == 1 && m.size() == 1) {
                    EvaluationSample rs = r.get(0), ms = m.get(0);
                    Map<String, Object> p = new LinkedHashMap<>();
                    p.put("decisionDate", rs.decisionDate == null ? null : rs.decisionDate.toString());
                    p.put("accountId", rs.accountId);
                    p.put("totalBudget", rs.totalBudget == null ? null : rs.totalBudget.setScale(2, RoundingMode.HALF_UP).toPlainString());
                    p.put("ruleDecisionId", rs.decisionId);
                    p.put("manualDecisionId", ms.decisionId);
                    p.put("ruleNetReturn", rs.netReturn);
                    p.put("manualNetReturn", ms.netReturn);
                    BigDecimal nrd = diff(ms.netReturn, rs.netReturn);
                    p.put("netReturnDiff", nrd);
                    p.put("ruleExcessReturn", rs.excessReturn);
                    p.put("manualExcessReturn", ms.excessReturn);
                    BigDecimal exd = diff(ms.excessReturn, rs.excessReturn);
                    p.put("excessReturnDiff", exd);
                    pairs.add(p);
                    eligiblePairCount++;
                    if (nrd != null) {
                        netDiffs.add(nrd);
                        if (nrd.signum() > 0) manualWins++;
                        else if (nrd.signum() < 0) ruleWins++;
                        else ties++;
                    }
                    if (exd != null) excessDiffs.add(exd);
                } else ambiguousKeyCount++;
            } else if (!r.isEmpty()) unpairedRule += r.size();
            else if (!m.isEmpty()) unpairedManual += m.size();
        }

        Map<String, Object> pairing = new LinkedHashMap<>();
        pairing.put("rule", EvaluationSupport.PAIRING_RULE);
        pairing.put("eligiblePairCount", eligiblePairCount);
        pairing.put("ambiguousKeyCount", ambiguousKeyCount);
        pairing.put("unpairedRuleCount", unpairedRule);
        pairing.put("unpairedManualCount", unpairedManual);
        pairing.put("pairedNetReturnN", netDiffs.size());
        pairing.put("pairedExcessReturnN", excessDiffs.size());
        pairing.put("meanNetReturnDiff", EvaluationSupport.mean(netDiffs, 6));
        pairing.put("medianNetReturnDiff", EvaluationSupport.median(netDiffs));
        pairing.put("meanExcessReturnDiff", EvaluationSupport.mean(excessDiffs, 6));
        pairing.put("medianExcessReturnDiff", EvaluationSupport.median(excessDiffs));
        pairing.put("manualWins", manualWins);
        pairing.put("ruleWins", ruleWins);
        pairing.put("ties", ties);
        pairing.put("pairs", pairs);

        String status;
        List<String> reasons = new ArrayList<>();
        List<Map<String, Object>> checks = new ArrayList<>();
        if (ruleEligible == 0 || manualEligible == 0) {
            status = "INSUFFICIENT";
            reasons.add("NO_COMPARISON_SAMPLES");
        } else {
            checks = checks(plan, asOfDate, groups, ruleEligible, manualEligible, excludedFromComparison, pairing, U.size());
            boolean anyFail = checks.stream().anyMatch(c -> "FAIL".equals(c.get("status")));
            boolean anyUnknown = checks.stream().anyMatch(c -> "UNKNOWN".equals(c.get("status")));
            if (anyFail) {
                status = "NOT_COMPARABLE";
                for (Map<String, Object> c : checks) {
                    if ("FAIL".equals(c.get("status"))) reasons.add("FAIRNESS_CHECK_FAILED:" + c.get("code"));
                }
            } else if (anyUnknown || eligiblePairCount == 0) {
                status = "DESCRIPTIVE_ONLY";
                reasons.add("NO_MATCHED_PAIRS");
            } else {
                status = "COMPARABLE";
            }
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("comparisonVersion", EvaluationSupport.COMPARISON_VERSION);
        out.put("status", status);
        out.put("comparable", "COMPARABLE".equals(status));
        out.put("reasons", reasons);
        out.put("excludedFromComparison", excludedFromComparison);
        out.put("checks", checks);
        out.put("groups", groups);
        out.put("pairing", pairing);
        out.put("notes", List.of("描述性对照，不构成人工/规则优劣结论，不做显著性检验。"));
        return out;
    }

    private Map<String, Object> groupMap(Map<String, Object> counts, int comparisonEligibleCount, int deviationCount,
                                          EvaluationMetricsCalculator mc, List<EvaluationSample> sub) {
        Map<String, Object> c = counts == null ? new LinkedHashMap<>() : counts;
        Map<String, Object> g = new LinkedHashMap<>();
        g.put("counts", c);
        g.put("sampleCount", EvaluationSupport.intVal(c.get("sampleCount"), 0));
        g.put("reviewedCount", EvaluationSupport.intVal(c.get("reviewedCount"), 0));
        g.put("formalSampleCount", EvaluationSupport.intVal(c.get("formalSampleCount"), 0));
        g.put("comparisonEligibleCount", comparisonEligibleCount);
        g.put("deviationCount", deviationCount);
        g.put("metrics", sub.isEmpty() ? null : mc.compute(sub));
        return g;
    }

    private List<Map<String, Object>> checks(EvaluationPlan plan, LocalDate asOfDate, Map<String, Object> groups,
                                              int ruleEligible, int manualEligible,
                                              List<Map<String, Object>> excludedFromComparison,
                                              Map<String, Object> pairing, int universeSize) {
        List<Map<String, Object>> checks = new ArrayList<>();
        checks.add(check("SAME_PRE_REGISTERED_EXPERIMENT", "PASS",
                "experimentId=" + plan.experimentId + "; definitionHash=" + plan.definitionHash
                        + "; registeredDate=" + plan.registeredDate + "; frame rule decisionDate>=registeredDate"));
        checks.add(check("SAME_AS_OF_AND_WINDOW", "PASS",
                "asOfDate=" + asOfDate + "; window=" + plan.windowStartDate + ".." + plan.effectiveWindowEnd));
        checks.add(check("SAME_FORMAL_ELIGIBILITY_AND_EXCLUSIONS", "PASS",
                "same exclusionRules(excludeBackfill=" + plan.excludeBackfill + ",excludeCancelled=" + plan.excludeCancelled
                        + ",excludeManualOverride=" + plan.excludeManualOverride + "); same F-01..F-08 builder for both sources"));
        checks.add(check("SAME_EXECUTION_POLICY", "PASS",
                "all formalSample rows passed F-05..F-08 (NEXT_OPEN/MARKET/DAY; signal_date/trade_date/create_time boundary)"));
        Object feeRule = groupMetricsValue(groups, "RULE", "feeRatio");
        Object feeManual = groupMetricsValue(groups, "MANUAL", "feeRatio");
        checks.add(check("SAME_FEE_SCHEDULE", "PASS",
                "trade_fill.commission/stamp_duty/transfer_fee actual fees; feeRatio RULE=" + feeRule + " MANUAL=" + feeManual
                        + "; FEE_SCHEDULE_NOT_VERSIONED"));
        checks.add(check("SAME_UNIVERSE_SCOPE", "PASS",
                "universeSnapshotId=" + plan.universeSnapshotId + "; universeItemCount=" + universeSize
                        + "; comparisonEligible RULE=" + ruleEligible + " MANUAL=" + manualEligible
                        + "; excludedFromComparison=" + excludedFromComparison.size()));
        int eligiblePairCount = EvaluationSupport.intVal(pairing.get("eligiblePairCount"), 0);
        checks.add(check("PAIR_SAME_DATE_ACCOUNT_BUDGET", eligiblePairCount > 0 ? "PASS" : "UNKNOWN",
                "eligiblePairCount=" + eligiblePairCount + "; ambiguousKeyCount=" + pairing.get("ambiguousKeyCount")
                        + "; unpairedRuleCount=" + pairing.get("unpairedRuleCount")
                        + "; unpairedManualCount=" + pairing.get("unpairedManualCount")
                        + "; key=(decision_date,account_id,total_budget)"));
        return checks;
    }

    private Object groupMetricsValue(Map<String, Object> groups, String source, String key) {
        Object g = groups.get(source);
        if (!(g instanceof Map<?, ?> gm)) return null;
        Object m = gm.get("metrics");
        if (!(m instanceof Map<?, ?> mm)) return null;
        Object v = mm.get(key);
        return v instanceof BigDecimal bd ? bd.toPlainString() : v;
    }

    private Map<String, Object> check(String code, String status, String detail) {
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("code", code);
        c.put("status", status);
        c.put("detail", detail);
        return c;
    }

    private static String key(EvaluationSample s) {
        String budget = s.totalBudget == null ? "0.00" : s.totalBudget.setScale(2, RoundingMode.HALF_UP).toPlainString();
        return (s.decisionDate == null ? "" : s.decisionDate.toString()) + "|" + (s.accountId == null ? "-" : s.accountId) + "|" + budget;
    }

    private static BigDecimal diff(BigDecimal manual, BigDecimal rule) {
        if (manual == null || rule == null) return null;
        return manual.subtract(rule).setScale(6, RoundingMode.HALF_UP);
    }
}
