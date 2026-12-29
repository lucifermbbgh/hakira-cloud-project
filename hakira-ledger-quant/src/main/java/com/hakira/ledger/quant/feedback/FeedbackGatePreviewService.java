package com.hakira.ledger.quant.feedback;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hakira.common.exception.BizErrorCode;
import com.hakira.common.exception.BizException;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** PHASE3-12 read-only shadow preview: candidate stock feedback vs a query-supplied loss-streak cutoff. */
@Service
@RequiredArgsConstructor
public class FeedbackGatePreviewService {
    private final JdbcTemplate jdbcTemplate;
    private final FeedbackService feedbackService;
    private final ObjectMapper objectMapper;

    public Map<String, Object> preview(String accountId, String ruleId, String dateStr,
                                       Integer window, Integer lossStreakThreshold, String outcomeAsOfStr) {
        String acc = accountId == null || accountId.isBlank() ? FeedbackService.DEFAULT_ACCOUNT : accountId.trim();
        if (ruleId == null || ruleId.isBlank()) throw bad("ruleId 必填");
        LocalDate date = parseDate(dateStr, "date");
        int win = window == null ? 20 : window;
        if (win <= 0) throw bad("window 必须 > 0");
        int threshold = lossStreakThreshold == null ? 2 : lossStreakThreshold;
        if (threshold < 0) throw bad("lossStreakThreshold 不能小于 0");
        LocalDate outcomeAsOf = outcomeAsOfStr == null || outcomeAsOfStr.isBlank() ? null : parseDate(outcomeAsOfStr, "outcomeAsOf");

        List<Map<String, Object>> runs = jdbcTemplate.queryForList(
                "SELECT run_id, rule_id, rule_version, trade_date, hit_count, universe_size FROM quant_rule_run " +
                "WHERE rule_id = ? AND trade_date = ? AND status = 'DONE' ORDER BY run_id DESC LIMIT 1", ruleId.trim(), date);
        if (runs.isEmpty()) throw bad("未找到该规则在该交易日的 DONE run: " + ruleId + "@" + date);
        Map<String, Object> run = runs.get(0);
        String runId = String.valueOf(run.get("run_id"));
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT code, name, rank_no, score, triggered FROM quant_rule_result WHERE run_id = ? AND triggered = 1 " +
                "ORDER BY rank_no, code", runId);

        Map<String, OutcomeAgg> outcomes = loadOutcomes(acc, date, outcomeAsOf);
        List<Map<String, Object>> candidates = new ArrayList<>();
        Set<String> candidateCodes = new HashSet<>();
        for (Map<String, Object> row : rows) {
            String code = String.valueOf(row.get("code"));
            candidateCodes.add(code);
            Map<String, Object> fb = feedbackService.summary(acc, "STOCK", code, date.toString(), win);
            @SuppressWarnings("unchecked") Map<String, Object> metrics = (Map<String, Object>) fb.get("metrics");
            Object streakObj = metrics == null ? null : metrics.get("lossStreak");
            BigDecimal streak = decimal(streakObj);
            boolean hasFeedback = "OK".equals(fb.get("status")) && fb.get("sampleCount") != null && ((Number) fb.get("sampleCount")).intValue() > 0;
            boolean wouldBlock = hasFeedback && isBlocked(streak, threshold);
            List<Map<String, Object>> reasons = new ArrayList<>();
            if (wouldBlock) {
                Map<String, Object> reason = new LinkedHashMap<>();
                reason.put("type", "LOSS_STREAK");
                reason.put("message", "最近连续净亏 " + streak.stripTrailingZeros().toPlainString() + " 次，达到 shadow 阈值 " + threshold);
                reason.put("metric", "FB_LOSS_STREAK");
                reason.put("value", streak);
                reason.put("threshold", threshold);
                reasons.add(reason);
            }
            String gateDecision = !hasFeedback ? "NO_FEEDBACK_DATA" : (wouldBlock ? "WOULD_BLOCK" : "WOULD_PASS");

            Map<String, Object> candidate = new LinkedHashMap<>();
            candidate.put("code", code);
            candidate.put("name", row.get("name"));
            candidate.put("rankNo", row.get("rank_no"));
            candidate.put("score", row.get("score"));
            candidate.put("wouldBlock", wouldBlock);
            candidate.put("gateDecision", gateDecision);
            candidate.put("blockReasons", reasons);
            Map<String, Object> feedback = new LinkedHashMap<>();
            feedback.put("asOfDate", fb.get("asOfDate"));
            feedback.put("requestedAsOf", fb.get("requestedAsOf"));
            feedback.put("status", fb.get("status"));
            feedback.put("sampleCount", fb.get("sampleCount"));
            feedback.put("fromDate", fb.get("fromDate"));
            feedback.put("toDate", fb.get("toDate"));
            feedback.put("sourceDigest", fb.get("sourceDigest"));
            feedback.put("metrics", metrics);
            candidate.put("feedback", feedback);

            OutcomeAgg agg = outcomes.get(code);
            Map<String, Object> outcome = new LinkedHashMap<>();
            if (agg == null || agg.reviewIds.isEmpty()) {
                outcome.put("status", "NO_SUBSEQUENT_REVIEW_IN_DB");
            } else {
                outcome.put("status", "KNOWN_REVIEW_LOOKBACK");
                outcome.put("reviewCount", agg.reviewIds.size());
                outcome.put("winCount", agg.winCount);
                outcome.put("netPnl", agg.netPnl.setScale(2, RoundingMode.HALF_UP));
                outcome.put("winRate", agg.reviewIds.isEmpty() ? null : BigDecimal.valueOf(agg.winCount).divide(BigDecimal.valueOf(agg.reviewIds.size()), 6, RoundingMode.HALF_UP));
            }
            outcome.put("basis", "POST_HOC_REVIEW_ITEMS_BY_CODE_NOT_A_PORTFOLIO_RETURN");
            outcome.put("retrospectiveOnly", true);
            candidate.put("subsequentOutcome", outcome);
            candidates.add(candidate);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("accountId", acc);
        out.put("ruleId", ruleId.trim());
        out.put("date", date.toString());
        out.put("runId", runId);
        out.put("ruleVersion", run.get("rule_version"));
        out.put("topN", run.get("hit_count"));
        out.put("candidateCount", candidates.size());
        out.put("windowDays", win);
        out.put("definitionVersion", "FEEDBACK_V1");
        out.put("outcomeAsOf", outcomeAsOf == null ? maxReviewDate(acc) : outcomeAsOf.toString());
        out.put("shadowOnly", true);
        out.put("productionPolicy", false);
        Map<String, Object> thresholds = new LinkedHashMap<>();
        thresholds.put("lossStreakThreshold", threshold);
        thresholds.put("source", lossStreakThreshold == null ? "DEFAULT_NOT_PRODUCTION" : "QUERY_INPUT_NOT_PRODUCTION");
        out.put("thresholds", thresholds);
        out.put("candidates", candidates);
        out.put("comparison", compare(candidates));
        out.put("warnings", warnings(rows, candidates, lossStreakThreshold != null));
        return out;
    }

    static boolean isBlocked(BigDecimal lossStreak, int threshold) {
        return lossStreak != null && lossStreak.compareTo(BigDecimal.valueOf(threshold)) >= 0;
    }

    private Map<String, OutcomeAgg> loadOutcomes(String account, LocalDate after, LocalDate asOf) {
        List<Object> args = new ArrayList<>();
        StringBuilder sql = new StringBuilder("SELECT rv.review_id, rv.review_date, rv.detail_json " +
                "FROM quant_decision_review rv JOIN quant_decision d ON d.decision_id=rv.decision_id " +
                "WHERE d.account_id = ? AND rv.review_date > ?");
        args.add(account);
        args.add(after);
        if (asOf != null) { sql.append(" AND review_date <= ?"); args.add(asOf); }
        sql.append(" ORDER BY review_date, review_id");
        List<Map<String, Object>> reviews;
        try { reviews = jdbcTemplate.queryForList(sql.toString(), args.toArray()); }
        catch (Exception e) { throw new IllegalStateException("load review outcomes failed", e); }
        Map<String, OutcomeAgg> result = new HashMap<>();
        for (Map<String, Object> r : reviews) {
            Object dj = r.get("detail_json");
            if (dj == null) continue;
            JsonNode root;
            try { root = objectMapper.readTree(String.valueOf(dj)); } catch (Exception e) { continue; }
            Set<String> seenCodes = new HashSet<>();
            for (JsonNode it : root.path("items")) {
                String code = it.path("code").asText(null);
                if (code == null || code.isBlank() || !seenCodes.add(code)) continue;
                JsonNode np = it.get("netPnl");
                if (np == null || !np.isNumber()) continue;
                OutcomeAgg a = result.computeIfAbsent(code, k -> new OutcomeAgg());
                if (a.reviewIds.add(String.valueOf(r.get("review_id")))) {
                    BigDecimal p = np.decimalValue();
                    a.netPnl = a.netPnl.add(p);
                    if (p.signum() > 0) a.winCount++;
                }
            }
        }
        return result;
    }

    private static Map<String, Object> compare(List<Map<String, Object>> candidates) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("basis", "CANDIDATE_STOCK_LEVEL_POST_HOC_LOOKBACK_NOT_PORTFOLIO_PNL");
        out.put("blocked", group(candidates, true));
        out.put("unblocked", group(candidates, false));
        return out;
    }

    private static Map<String, Object> group(List<Map<String, Object>> candidates, boolean blocked) {
        int n = 0, withOutcome = 0, reviews = 0, wins = 0; BigDecimal pnl = BigDecimal.ZERO;
        for (Map<String, Object> c : candidates) {
            if (Boolean.TRUE.equals(c.get("wouldBlock")) != blocked) continue;
            n++;
            @SuppressWarnings("unchecked") Map<String, Object> o = (Map<String, Object>) c.get("subsequentOutcome");
            if (!"KNOWN_REVIEW_LOOKBACK".equals(o.get("status"))) continue;
            withOutcome++;
            reviews += ((Number) o.get("reviewCount")).intValue();
            wins += ((Number) o.get("winCount")).intValue();
            pnl = pnl.add((BigDecimal) o.get("netPnl"));
        }
        Map<String, Object> g = new LinkedHashMap<>();
        g.put("candidateCount", n);
        g.put("candidatesWithOutcome", withOutcome);
        g.put("reviewCount", reviews);
        g.put("winCount", wins);
        g.put("netPnl", pnl.setScale(2, RoundingMode.HALF_UP));
        g.put("winRate", reviews == 0 ? null : BigDecimal.valueOf(wins).divide(BigDecimal.valueOf(reviews), 6, RoundingMode.HALF_UP));
        return g;
    }

    private static List<String> warnings(List<Map<String, Object>> rows, List<Map<String, Object>> candidates, boolean queryThreshold) {
        List<String> w = new ArrayList<>();
        w.add("SHADOW_ONLY_NOT_PRODUCTION_POLICY: no BUY decisions, orders or accounting writes; thresholds are not validated");
        w.add("FEEDBACK_FACTOR_VALIDATION_INSUFFICIENT: top-level validation is INSUFFICIENT (h20 NO_FORWARD_WINDOW; feedback coverage 0.48%)");
        w.add("RETROSPECTIVE_OUTCOMES: subsequentOutcome uses reviews after the rule date; it was not available to the rule at that date");
        w.add("OUTCOME_BASIS_STOCK_LEVEL_LOOKBACK: sums detail_json items by code from all later reviews; not a hypothetical portfolio PnL");
        w.add(queryThreshold ? "THRESHOLD_FROM_QUERY_NOT_APPROVED_POLICY" : "DEFAULT_THRESHOLD_NOT_APPROVED_POLICY");
        long noFeedback = candidates.stream().filter(c -> "NO_FEEDBACK_DATA".equals(c.get("gateDecision"))).count();
        if (noFeedback > 0) w.add("NO_FEEDBACK_DATA_CANDIDATES: " + noFeedback);
        if (rows.isEmpty()) w.add("NO_TRIGGERED_CANDIDATES_FOR_RUN");
        return w;
    }

    private String maxReviewDate(String account) {
        return jdbcTemplate.queryForObject("SELECT COALESCE(DATE_FORMAT(MAX(rv.review_date), '%Y-%m-%d'), NULL) " +
                "FROM quant_decision_review rv JOIN quant_decision d ON d.decision_id=rv.decision_id " +
                "WHERE d.account_id = ?", String.class, account);
    }

    private static BigDecimal decimal(Object o) {
        if (o == null) return null;
        if (o instanceof BigDecimal b) return b;
        if (o instanceof Number n) return new BigDecimal(String.valueOf(n));
        return new BigDecimal(String.valueOf(o));
    }

    private static LocalDate parseDate(String s, String field) {
        if (s == null || s.isBlank()) throw bad(field + " 必填 (yyyy-MM-dd)");
        try { return LocalDate.parse(s.trim()); } catch (DateTimeParseException e) { throw bad(field + " 日期格式非法: " + s); }
    }

    private static BizException bad(String message) { return new BizException(BizErrorCode.BIZ_ERROR, message); }

    private static class OutcomeAgg {
        final Set<String> reviewIds = new HashSet<>();
        int winCount;
        BigDecimal netPnl = BigDecimal.ZERO;
    }
}