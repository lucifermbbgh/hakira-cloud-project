package com.hakira.ledger.quant.human;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hakira.common.exception.BizErrorCode;
import com.hakira.common.exception.BizException;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** PHASE3-13: read-only, human-readable pre-trade brief for a BUY decision. */
@Service
@RequiredArgsConstructor
public class HumanDecisionBriefService {
    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private final com.hakira.ledger.quant.feedback.FeedbackDecisionSnapshotService feedbackDecisionSnapshotService;

    public Map<String, Object> brief(String rawDecisionId) { return brief(rawDecisionId, null); }

    public Map<String, Object> brief(String rawDecisionId, String focusCode) {
        String decisionId = rawDecisionId == null ? "" : rawDecisionId.trim();
        List<Map<String, Object>> ds = jdbcTemplate.queryForList(
                "SELECT decision_id, account_id, source, decision_date, data_cutoff, rule_id, rule_version, run_id, " +
                "total_budget, max_items, status, note, backfill, backfill_reason, created_by, created_at " +
                "FROM quant_decision WHERE decision_id = ?", decisionId);
        if (ds.isEmpty()) {
            List<Map<String, Object>> ex = jdbcTemplate.queryForList(
                    "SELECT exit_decision_id FROM quant_exit_decision WHERE exit_decision_id = ?", decisionId);
            if (!ex.isEmpty()) throw new BizException(BizErrorCode.BIZ_ERROR, "目前只提供买入决策的事前简报，卖出决策请看事中评价");
            throw new BizException(BizErrorCode.BIZ_ERROR, "量化决策不存在: " + decisionId);
        }
        Map<String, Object> d = ds.get(0);
        String status = text(d, "status");
        String ruleId = text(d, "rule_id");
        String runId = text(d, "run_id");
        String source = text(d, "source");
        String date = dateText(d.get("decision_date"));
        String accountId = text(d, "account_id");
        BigDecimal budget = decimal(d.get("total_budget"));
        Integer maxItems = integer(d.get("max_items"));

        List<Map<String, Object>> items = jdbcTemplate.queryForList(
                "SELECT code, name, rank_no, score, triggered, target_weight, planned_qty, reference_price, estimated_amount " +
                "FROM quant_decision_item WHERE decision_id = ? ORDER BY rank_no, code", decisionId);
        Map<String, Object> rule = first(jdbcTemplate.queryForList(
                "SELECT rule_name, description, industry_code FROM quant_rule WHERE rule_id = ?", ruleId));
        Map<String, Object> run = first(jdbcTemplate.queryForList(
                "SELECT run_id, rule_id, rule_version, trade_date, industry_code, universe_size, hit_count, top_n, status " +
                "FROM quant_rule_run WHERE run_id = ?", runId));
        String industryCode = rule == null ? (run == null ? null : text(run, "industry_code")) : text(rule, "industry_code");
        String industryLabel = HumanGlossary.industryLabel(industryCode);

        Map<String, String> detailByCode = new HashMap<>();
        if (runId != null) {
            for (Map<String, Object> rr : jdbcTemplate.queryForList(
                    "SELECT code, detail_json FROM quant_rule_result WHERE run_id = ?", runId)) {
                if (rr.get("detail_json") != null) detailByCode.put(text(rr, "code"), text(rr, "detail_json"));
            }
        }

        BigDecimal plannedQtySum = BigDecimal.ZERO;
        BigDecimal estimatedSum = BigDecimal.ZERO;
        int plannedCount = 0;
        int triggeredCount = 0;
        Map<String, Object> anchor = null;
        for (Map<String, Object> it : items) {
            long q = longValue(it.get("planned_qty"));
            if (q > 0) {
                plannedCount++;
                plannedQtySum = plannedQtySum.add(BigDecimal.valueOf(q));
                estimatedSum = estimatedSum.add(decimalOrZero(it.get("estimated_amount")));
                if (anchor == null || score(it).compareTo(score(anchor)) > 0) anchor = it;
            }
            if (longValue(it.get("triggered")) == 1L) triggeredCount++;
        }
        if (anchor == null) {
            for (Map<String, Object> it : items) {
                if (anchor == null || score(it).compareTo(score(anchor)) > 0) anchor = it;
            }
        }
        if (focusCode != null && !focusCode.isBlank()) {
            Map<String, Object> focused = null;
            for (Map<String, Object> it : items) {
                if (focusCode.trim().equals(text(it, "code"))) { focused = it; break; }
            }
            if (focused == null) throw new BizException(BizErrorCode.BIZ_ERROR, "指定的股票不在本次决策候选名单中");
            anchor = focused;
        }
        String anchorCode = anchor == null ? null : text(anchor, "code");
        String anchorName = anchor == null ? null : text(anchor, "name");
        String anchorDetail = anchorCode == null ? null : detailByCode.get(anchorCode);

        List<Map<String, Object>> reasons = new ArrayList<>();
        boolean translationMissing = false;
        if (anchorDetail != null) {
            List<Factor> factors = parseFactors(anchorDetail);
            factors.sort(Comparator.comparing((Factor f) -> f.contribution).reversed());
            for (Factor f : factors) {
                if (reasons.size() >= 3) break;
                HumanGlossary.Term term = HumanGlossary.metric(f.metricCode);
                if (term == null) { translationMissing = true; continue; }
                Map<String, Object> r = new LinkedHashMap<>();
                r.put("text", reasonText(anchorName, term, f));
                r.put("evidenceRef", "EV-1");
                r.put("metricLabel", term.label());
                r.put("description", term.description());
                r.put("displayValue", displayValue(term, f));
                r.put("unit", term.unit());
                r.put("contributionText", HumanTextFormatter.contribution(f.weight, f.percentile));
                reasons.add(r);
            }
        }

        List<Map<String, Object>> reviewRows = jdbcTemplate.queryForList(
                "SELECT review_id, review_date, buy_amount, sell_amount, fees, gross_pnl, net_pnl, net_return, " +
                "benchmark_return, excess_return, mae, mfe, exit_reason, win, follow_up_note, reviewed_by, created_at " +
                "FROM quant_decision_review WHERE decision_id = ? ORDER BY created_at DESC LIMIT 1", decisionId);
        Map<String, Object> review = reviewRows.isEmpty() ? null : reviewRows.get(0);

        List<Map<String, Object>> validationRows = jdbcTemplate.queryForList(
                "SELECT validation_id, metric_code, sample_status, status, date_from, date_to, created_at " +
                "FROM quant_factor_validation WHERE metric_code IN ('FB_WIN_RATE_20D','FB_NET_PNL_20D','FB_LOSS_STREAK') " +
                "AND ? = ? ORDER BY created_at DESC, validation_id DESC", 1, 1);
        Map<String, Map<String, Object>> latestByMetric = new LinkedHashMap<>();
        for (Map<String, Object> v : validationRows) {
            latestByMetric.putIfAbsent(text(v, "metric_code"), v);
        }
        boolean hasValidation = !latestByMetric.isEmpty();
        boolean sufficient = hasValidation && latestByMetric.values().stream().allMatch(v ->
                "ADEQUATE".equals(text(v, "sample_status")) && "SUCCESS".equals(text(v, "status")));
        Map<String, Object> feedbackSnapshot = feedbackDecisionSnapshotService.view(decisionId);
        String fbState = feedbackSnapshot != null ? String.valueOf(feedbackSnapshot.get("state")) : (hasValidation ? "OBSERVED_ONLY" : "NOT_APPLICABLE");
        String fbStateText = feedbackSnapshot != null && feedbackSnapshot.get("stateText") != null
                ? String.valueOf(feedbackSnapshot.get("stateText")) : (hasValidation ? "仅观察，未用于本次买入判断" : "本次未使用反馈经验");
        String fbReason;
        if (feedbackSnapshot != null && feedbackSnapshot.get("reason") != null) fbReason = String.valueOf(feedbackSnapshot.get("reason"));
        else if (!hasValidation) fbReason = "尚未找到反馈因子验证记录，本次未使用反馈经验。";
        else if (!sufficient) fbReason = "反馈因子验证为证据不足：最长 20 日观察尚无足够的后续结果，样本或覆盖率未达门槛。本次只展示经验信息，不参与买入判断。";
        else fbReason = "反馈因子已通过验证，但尚未接入本次使用的规则版本；本次只展示，不参与买入判断。";

        int sampleCount = 0;
        String sampleFrom = null, sampleTo = null;
        if (ruleId != null) {
            Map<String, Object> sr = first(jdbcTemplate.queryForList(
                    "SELECT COUNT(*) AS n, MIN(r.review_date) AS first_date, MAX(r.review_date) AS last_date " +
                    "FROM quant_decision_review r JOIN quant_decision d ON d.decision_id = r.decision_id " +
                    "WHERE d.account_id = ? AND d.rule_id = ? AND r.review_date <= ?", accountId, ruleId, date));
            if (sr != null) {
                sampleCount = sr.get("n") == null ? 0 : ((Number) sr.get("n")).intValue();
                sampleFrom = dateText(sr.get("first_date")); sampleTo = dateText(sr.get("last_date"));
            }
        }
        String sampleText = sampleCount > 0
                ? "同规则截至该决策日已复盘 " + sampleCount + " 条（" + sampleFrom + " 至 " + sampleTo + "）。"
                : "同规则截至该决策日暂无已复盘样本。";

        String conclusion = conclusionText(date, industryLabel, status, items, plannedCount, plannedQtySum, estimatedSum, budget, maxItems);
        String action = actionText(status, plannedCount);
        String title = (date == null ? "买入决策" : date + " · " + industryLabel + " · 买入决策");

        List<Map<String, Object>> risks = buildRisks(status, items, plannedCount, anchorDetail != null, translationMissing, review, sufficient, hasValidation);

        Map<String, Object> confidence = new LinkedHashMap<>();
        confidence.put("asOfDate", date);
        confidence.put("label", "证据不足");
        confidence.put("sampleCount", sampleCount);
        confidence.put("sampleText", sampleText);
        confidence.put("explanation", "结论来自既定规则的历史行情指标打分，不代表未来收益保证；反馈因子尚未通过前瞻验证，只作观察，不参与买入判断。");

        Map<String, Object> feedbackUse = new LinkedHashMap<>();
        feedbackUse.put("state", fbState);
        feedbackUse.put("stateText", fbStateText);
        feedbackUse.put("reason", fbReason);
        feedbackUse.put("evidenceRef", "EV-3");

        List<Map<String, Object>> evidence = new ArrayList<>();
        evidence.add(evidence("EV-1", "本次规则运行与评分",
                (anchorName == null ? "" : "中文理由以 " + anchorName + " 为例；") + "本条决策按 " + (rule == null ? "既定选股规则" : safeRuleName(text(rule, "rule_name"), ruleId)) + " 产生；共 " + items.size() + " 只候选，其中 " + triggeredCount + " 只入选。"));
        evidence.add(evidence("EV-2", "买入计划与预算",
                "计划买入 " + plannedCount + " 只，合计 " + HumanTextFormatter.qty(plannedQtySum.longValue()) + "，预估 " + HumanTextFormatter.money(estimatedSum) + "；预算上限 " + HumanTextFormatter.money(budget) + "。"));
        evidence.add(evidence("EV-3", "反馈因子验证", fbStateText + "：" + fbReason));
        evidence.add(evidence("EV-4", "后续复盘状态", review == null ? "尚未形成复盘。" : "已形成复盘；复盘日期 " + dateText(review.get("review_date")) + "，净盈亏 " + HumanTextFormatter.money(decimal(review.get("net_pnl"))) + "。"));

        Map<String, Object> reviewSummary = new LinkedHashMap<>();
        reviewSummary.put("label", review == null ? "尚未形成复盘" : "已复盘（决策后的后续结果）");
        reviewSummary.put("reviewDate", review == null ? null : dateText(review.get("review_date")));
        reviewSummary.put("text", review == null ? "截至回看时，该决策尚未形成复盘；不使用其他决策的收益替代。"
                : "该决策后续已复盘，净盈亏 " + HumanTextFormatter.money(decimal(review.get("net_pnl"))) + "；这是决策后的结果，不是当时买入理由。");
        reviewSummary.put("evidenceRef", "EV-4");

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("schemaVersion", "human-pre-brief-v1");
        out.put("glossaryVersion", HumanGlossary.VERSION);
        out.put("stage", "pre");
        out.put("stageText", "事前评价");
        out.put("asOfDate", date);
        out.put("title", title);
        if (anchorName != null) out.put("focusStockName", anchorName);
        out.put("statusText", HumanGlossary.statusLabel(status));
        out.put("conclusionText", conclusion);
        out.put("reasons", reasons);
        out.put("risks", risks);
        out.put("actionText", action);
        out.put("confidence", confidence);
        out.put("feedbackUse", feedbackUse);
        out.put("reviewSummary", reviewSummary);
        out.put("evidence", evidence);

        Map<String, Object> technical = new LinkedHashMap<>();
        technical.put("decisionId", decisionId);
        technical.put("focusCode", focusCode);
        technical.put("accountId", accountId);
        technical.put("decisionDate", date);
        technical.put("dataCutoff", timestampText(d.get("data_cutoff")));
        technical.put("ruleId", ruleId);
        technical.put("ruleVersion", d.get("rule_version"));
        technical.put("runId", runId);
        technical.put("source", source);
        technical.put("status", status);
        technical.put("totalBudget", d.get("total_budget"));
        technical.put("maxItems", maxItems);
        technical.put("backfill", d.get("backfill"));
        technical.put("backfillReason", d.get("backfill_reason"));
        technical.put("note", d.get("note"));
        technical.put("createdBy", d.get("created_by"));
        technical.put("items", items);
        technical.put("rule", rule);
        technical.put("ruleRun", run);
        technical.put("ruleResultDetails", parseDetailsByCode(detailByCode));
        technical.put("review", review);
        technical.put("feedbackValidations", new ArrayList<>(latestByMetric.values()));
        technical.put("glossaryVersion", HumanGlossary.VERSION);
        technical.put("schemaVersion", "human-pre-brief-v1");
        out.put("technicalDetails", technical);
        return out;
    }

    public Map<String, Object> glossary() { return HumanGlossary.catalog(); }

    private String conclusionText(String date, String industryLabel, String status, List<Map<String, Object>> items,
                                  int plannedCount, BigDecimal plannedQtySum, BigDecimal estimatedSum, BigDecimal budget, Integer maxItems) {
        String prefix = (date == null ? "" : date + " ") + industryLabel + "选股";
        String plan;
        if (items.isEmpty()) plan = "未找到候选明细，无法形成买入计划。";
        else if (plannedCount == 0) plan = "共 " + items.size() + " 只候选，受一手金额或预算约束影响，没有形成可买数量，本次没有买入计划。";
        else {
            plan = "共 " + items.size() + " 只候选，其中 " + plannedCount + " 只形成买入计划，合计 " + HumanTextFormatter.qty(plannedQtySum.longValue()) +
                    "，预估 " + HumanTextFormatter.money(estimatedSum) + "，当日预算上限 " + HumanTextFormatter.money(budget) +
                    (maxItems == null ? "" : "，最多 " + maxItems + " 只");
            int notPlanned = Math.max(0, items.size() - plannedCount);
            if (notPlanned > 0) plan += "；其余 " + notPlanned + " 只未形成可买数量（受一手金额或预算约束）";
            plan += "。";
        }
        String statusPart = switch (status == null ? "" : status) {
            case "DRAFT" -> "决策处于草稿状态，尚未确认，不会生成委托。";
            case "CONFIRMED" -> "该买入决策已确认。";
            case "REVIEWED" -> "该买入决策已完成复盘。";
            case "CLOSED" -> "该买入决策已闭合。";
            case "CANCELLED" -> "该买入决策已取消。";
            default -> "";
        };
        return prefix + "：" + plan + statusPart;
    }

    private String actionText(String status, int plannedCount) {
        if (status == null) return "查看决策详情。";
        return switch (status) {
            case "DRAFT" -> plannedCount > 0 ? "请先核对理由和风险并确认；确认前不会生成委托。" : "当前没有可执行买入计划，无需下单。";
            case "CONFIRMED" -> plannedCount > 0 ? "已确认；按当前交易规则在次一交易日开盘执行，查看委托与成交状态。" : "已确认但没有可买数量，无需额外操作。";
            case "REVIEWED" -> "该决策已复盘，无需再做买入操作；可查看复盘结论。";
            case "CLOSED" -> "该决策已闭合，可查看复盘状态。";
            case "CANCELLED" -> "该决策已取消，无需操作。";
            default -> "查看决策详情。";
        };
    }

    private List<Map<String, Object>> buildRisks(String status, List<Map<String, Object>> items, int plannedCount,
                                                 boolean hasDetail, boolean translationMissing, Map<String, Object> review,
                                                 boolean sufficient, boolean hasValidation) {
        List<Map<String, Object>> risks = new ArrayList<>();
        risks.add(risk("medium", "中", "这是基于历史量价指标的规则评分，不代表未来收益保证；不能把“入选”当作必然会涨。"));
        if (plannedCount == 0 && !items.isEmpty()) risks.add(risk("medium", "中", "一手金额或预算约束下没有形成可买数量，本次没有实际买入计划。"));
        risks.add(risk("medium", "中", "选股集中在单一行业，存在行业集中风险。"));
        if (!hasValidation) risks.add(risk("high", "高", "尚无反馈因子验证记录，本次没有使用反馈经验。"));
        else if (!sufficient) risks.add(risk("high", "高", "反馈因子验证证据不足；刚过去的交易结果不能当作本次买入依据。"));
        if (!hasDetail) risks.add(risk("medium", "中", "未找到规则评分明细，无法列出具体的入选理由。"));
        if (translationMissing) risks.add(risk("low", "低", "有评分项尚未完成中文化，已从中文理由中省略，未展示内部代号。"));
        if (review == null) risks.add(risk("low", "低", "尚未形成复盘，不能判断本次决策最终赚亏。"));
        return risks;
    }

    private Map<String, Object> risk(String level, String levelText, String text) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("level", level); m.put("levelText", levelText); m.put("text", text);
        return m;
    }

    private Map<String, Object> evidence(String id, String label, String summary) {
        Map<String, Object> m = new LinkedHashMap<>(); m.put("id", id); m.put("label", label); m.put("summary", summary); return m;
    }

    private List<Factor> parseFactors(String detailJson) {
        List<Factor> out = new ArrayList<>();
        try {
            JsonNode root = objectMapper.readTree(detailJson);
            for (JsonNode it : root.path("items")) {
                String metric = it.path("metricCode").asText(null);
                if (metric == null) continue;
                BigDecimal weight = decimalOrZero(it.has("weight") ? it.get("weight").decimalValue() : null);
                BigDecimal percentile = decimalOrZero(it.has("percentile") ? it.get("percentile").decimalValue() : null);
                BigDecimal value = it.has("value") && it.get("value").isNumber() ? it.get("value").decimalValue() : null;
                String dir = it.path("direction").asText(null);
                out.add(new Factor(metric, weight, percentile, value, dir));
            }
        } catch (Exception e) {
            throw new IllegalStateException("规则评分明细无法解析，不能编造中文理由", e);
        }
        return out;
    }

    private static final class Factor {
        final String metricCode; final BigDecimal weight; final BigDecimal percentile; final BigDecimal value; final String direction;
        Factor(String metricCode, BigDecimal weight, BigDecimal percentile, BigDecimal value, String direction) {
            this.metricCode = metricCode; this.weight = weight; this.percentile = percentile; this.value = value; this.direction = direction;
            this.contribution = weight.multiply(percentile).setScale(6, RoundingMode.HALF_UP);
        }
        final BigDecimal contribution;
    }

    private String reasonText(String stock, HumanGlossary.Term term, Factor f) {
        String pct = HumanTextFormatter.topPercent(f.percentile);
        String contribution = HumanTextFormatter.contribution(f.weight, f.percentile);
        if ("TREND_STRENGTH".equals(f.metricCode)) return stock + "的趋势强度位于" + pct + "（" + contribution + "）";
        if ("ROC20".equals(f.metricCode)) return stock + "近20日涨幅约" + HumanTextFormatter.pct(f.value, 1) + "，20日动量位于" + pct + "（" + contribution + "）";
        if ("VOL20".equals(f.metricCode)) return stock + "20日波动率约" + HumanTextFormatter.pct(f.value, 1) + "，波动控制位于" + pct + "（" + contribution + "）";
        if ("AMT20".equals(f.metricCode)) return stock + "近20日日均成交额约" + HumanTextFormatter.largeAmount(f.value) + "，流动性位于" + pct + "（" + contribution + "）";
        if ("RSI14".equals(f.metricCode)) return stock + "14日相对强弱为" + HumanTextFormatter.factorValue("RSI14", f.value) + "，规则中该指标的得分为" + HumanTextFormatter.pct(f.percentile, 1) + "（" + contribution + "）";
        return stock + "的" + term.label() + "评分为" + HumanTextFormatter.pct(f.percentile, 1) + "（" + contribution + "）";
    }

    private String displayValue(HumanGlossary.Term term, Factor f) {
        return switch (f.metricCode) {
            case "TREND_STRENGTH", "ROC20", "VOL20", "AMT20" -> HumanTextFormatter.topPercent(f.percentile);
            case "RSI14" -> "规则得分 " + HumanTextFormatter.pct(f.percentile, 1);
            default -> HumanTextFormatter.pct(f.percentile, 1);
        };
    }

    private Map<String, Object> parseDetailsByCode(Map<String, String> raw) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : raw.entrySet()) {
            try { out.put(e.getKey(), objectMapper.readTree(e.getValue())); }
            catch (Exception ex) { out.put(e.getKey(), e.getValue()); }
        }
        return out;
    }

    private String safeRuleName(String rawName, String ruleId) {
        if (ruleId != null) {
            HumanGlossary.Term t = HumanGlossary.rule(ruleId);
            if (t != null) return t.label();
        }
        if (rawName == null) return "既定选股规则";
        String name = rawName;
        int p = name.indexOf('（');
        if (p > 0) name = name.substring(0, p);
        return name;
    }

    private Map<String, Object> first(List<Map<String, Object>> rows) { return rows == null || rows.isEmpty() ? null : rows.get(0); }
    private BigDecimal score(Map<String, Object> it) { BigDecimal s = decimal(it.get("score")); return s == null ? BigDecimal.ZERO : s; }
    private BigDecimal decimal(Object v) {
        if (v == null) return null;
        if (v instanceof BigDecimal b) return b;
        if (v instanceof Number n) return new BigDecimal(n.toString());
        try { return new BigDecimal(v.toString()); } catch (Exception e) { return null; }
    }
    private BigDecimal decimalOrZero(Object v) { BigDecimal b = decimal(v); return b == null ? BigDecimal.ZERO : b; }
    private long longValue(Object v) { if (v instanceof Boolean b) return b ? 1L : 0L; return v instanceof Number n ? n.longValue() : 0L; }
    private Integer integer(Object v) { return v == null ? null : (v instanceof Number n ? n.intValue() : Integer.valueOf(v.toString())); }
    private String text(Map<String, Object> m, String key) { return m == null || m.get(key) == null ? null : String.valueOf(m.get(key)); }
    private String dateText(Object v) { return v == null ? null : v.toString().length() >= 10 ? v.toString().substring(0, 10) : v.toString(); }
    private String timestampText(Object v) { if (v == null) return null; String s = v.toString(); return s.length() >= 19 ? s.substring(0, 19).replace('T', ' ') : s; }
}
