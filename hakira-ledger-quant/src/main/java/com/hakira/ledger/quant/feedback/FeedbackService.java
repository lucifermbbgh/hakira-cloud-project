package com.hakira.ledger.quant.feedback;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hakira.common.exception.BizErrorCode;
import com.hakira.common.exception.BizException;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.sql.Date;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** PHASE3-12 v0.2 feedback indicator layer (read-only consumption; rebuild materializes table). */
@Service
@RequiredArgsConstructor
public class FeedbackService {
    public static final String DEFAULT_ACCOUNT = "SIM-QTEST-01";
    private static final int DEFAULT_WINDOW = FeedbackCalculator.WINDOW_20;

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;

    public Map<String, Object> summary(String accountId, String scopeType, String scopeId, String asOf, Integer window) {
        String acc = accountId == null || accountId.isBlank() ? DEFAULT_ACCOUNT : accountId.trim();
        String st = normalizeScope(scopeType);
        if (scopeId == null || scopeId.isBlank()) throw bad("scopeId 必填");
        int win = window == null ? DEFAULT_WINDOW : window;
        LocalDate requested = parseDate(asOf, "asOf");
        LocalDate actual = latestAsOf(acc, st, scopeId.trim(), win, requested);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("accountId", acc); out.put("scopeType", st); out.put("scopeId", scopeId.trim());
        out.put("windowDays", win); out.put("requestedAsOf", requested == null ? null : requested.toString());
        out.put("definitionVersion", "FEEDBACK_V1");
        if (actual == null) {
            out.put("asOfDate", null); out.put("sampleCount", 0); out.put("status", "NO_FEEDBACK_DATA");
            Map<String, Object> nullMetrics = new LinkedHashMap<>();
            for (FeedbackCalculator.MetricDef d : FeedbackCalculator.METRICS) nullMetrics.put(d.key(), null);
            out.put("metrics", nullMetrics); return out;
        }
        List<FeedbackRow> rows = loadRows(acc, st, scopeId.trim(), win, actual, actual);
        out.put("asOfDate", actual.toString()); out.put("status", "OK");
        if (rows.isEmpty()) { out.put("sampleCount", 0); return out; }
        FeedbackRow first = rows.get(0);
        out.put("sampleCount", first.sampleCount()); out.put("fromDate", first.fromDate() == null ? null : first.fromDate().toString());
        out.put("toDate", first.toDate() == null ? null : first.toDate().toString());
        out.put("sourceDigest", first.sourceDigest());
        out.put("sourceReviewIds", parseIds(first.sourceReviewIds()));
        Map<String, Object> metrics = new LinkedHashMap<>();
        Map<String, FeedbackRow> byCode = new HashMap<>();
        for (FeedbackRow r : rows) byCode.put(r.metricCode(), r);
        for (FeedbackCalculator.MetricDef d : FeedbackCalculator.METRICS) {
            FeedbackRow r = byCode.get(d.code());
            metrics.put(d.key(), r == null ? null : r.metricValue());
        }
        out.put("metrics", metrics); return out;
    }

    public Map<String, Object> reviews(String accountId, String scopeType, String scopeId, String asOf, Integer window) {
        Map<String, Object> summary = summary(accountId, scopeType, scopeId, asOf, window);
        String acc = (String) summary.get("accountId");
        String st = (String) summary.get("scopeType"); String sid = (String) summary.get("scopeId");
        int win = (Integer) summary.get("windowDays");
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("accountId", acc); out.put("scopeType", st); out.put("scopeId", sid); out.put("windowDays", win);
        out.put("asOfDate", summary.get("asOfDate")); out.put("sampleCount", summary.get("sampleCount"));
        out.put("sourceDigest", summary.get("sourceDigest"));
        @SuppressWarnings("unchecked") List<String> ids = (List<String>) summary.get("sourceReviewIds");
        if (ids == null || ids.isEmpty()) { out.put("items", List.of()); return out; }
        Loaded loaded = load(acc);
        Map<String, FeedbackCalculator.Outcome> selected = new HashMap<>();
        List<FeedbackCalculator.Outcome> outcomes = "STOCK".equals(st)
                ? loaded.stockOutcomes().getOrDefault(sid, List.of())
                : loaded.industryOutcomes().getOrDefault(sid, List.of());
        for (FeedbackCalculator.Outcome o : outcomes) selected.put(o.reviewId(), o);
        List<Map<String, Object>> items = new ArrayList<>();
        for (String id : ids) {
            ReviewRow rr = loaded.reviewById().get(id);
            FeedbackCalculator.Outcome o = selected.get(id);
            if (rr == null || o == null) continue;
            Map<String, Object> it = new LinkedHashMap<>();
            it.put("reviewId", rr.reviewId()); it.put("decisionId", rr.decisionId());
            it.put("reviewDate", rr.reviewDate().toString());
            it.put("netPnl", o.netPnl().setScale(2, RoundingMode.HALF_UP)); it.put("buyAmount", o.buyAmount().setScale(2, RoundingMode.HALF_UP)); it.put("buyFees", o.buyFees().setScale(2, RoundingMode.HALF_UP));
            it.put("exitReason", o.exitReason()); it.put("win", o.isWin());
            it.put("netReturn", o.cost().signum() == 0 ? null
                    : o.netPnl().divide(o.cost(), MathContext.DECIMAL128).setScale(8, RoundingMode.HALF_UP));
            it.put("reviewNetPnl", rr.netPnl()); it.put("reviewWin", rr.win());
            it.put("source", "STOCK".equals(st) ? "review.detail_json.items" : "detail.items aggregated by industry");
            items.add(it);
        }
        items.sort(Comparator.comparing((Map<String, Object> m) -> (String) m.get("reviewDate"))
                .thenComparing(m -> (String) m.get("reviewId")));
        out.put("items", items); return out;
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> rebuild(String accountId, Integer window, String fromDateStr, String toDateStr, String operator) {
        String acc = accountId == null || accountId.isBlank() ? DEFAULT_ACCOUNT : accountId.trim();
        int win = window == null ? DEFAULT_WINDOW : window;
        if (win < 1 || win > 250) throw bad("window 必须在 1..250");
        Loaded loaded = load(acc);
        if (loaded.reviews().isEmpty()) return rebuildResult(acc, win, 0, 0, 0);
        LocalDate minReview = loaded.reviews().stream().map(ReviewRow::reviewDate).min(Comparator.naturalOrder()).orElseThrow();
        LocalDate maxReview = loaded.reviews().stream().map(ReviewRow::reviewDate).max(Comparator.naturalOrder()).orElseThrow();
        LocalDate from = fromDateStr == null || fromDateStr.isBlank() ? minReview : parseRequiredDate(fromDateStr, "fromDate");
        LocalDate to = toDateStr == null || toDateStr.isBlank() ? maxReview : parseRequiredDate(toDateStr, "toDate");
        if (from.isAfter(to)) throw bad("fromDate 不能晚于 toDate");
        List<LocalDate> tradeDates = jdbcTemplate.queryForList(
                "SELECT trade_date FROM market_calendar WHERE is_open=1 ORDER BY trade_date", LocalDate.class);
        List<LocalDate> buildDates = new ArrayList<>();
        for (LocalDate d : tradeDates) if (!d.isBefore(from) && !d.isAfter(to)) buildDates.add(d);

        jdbcTemplate.update("DELETE FROM quant_feedback_daily WHERE account_id=? AND window_days=? AND as_of_date BETWEEN ? AND ?",
                acc, win, from, to);
        List<Object[]> rows = new ArrayList<>();
        int scopes = 0;
        for (LocalDate asOf : buildDates) {
            for (Map.Entry<String, List<FeedbackCalculator.Outcome>> e : loaded.stockOutcomes().entrySet()) {
                if (addScopeRows(rows, "STOCK", e.getKey(), loaded, e.getValue(), tradeDates, asOf, win, acc, operator)) scopes++;
            }
            for (Map.Entry<String, List<FeedbackCalculator.Outcome>> e : loaded.industryOutcomes().entrySet()) {
                if (addScopeRows(rows, "INDUSTRY", e.getKey(), loaded, e.getValue(), tradeDates, asOf, win, acc, operator)) scopes++;
            }
        }
        rows.sort(Comparator.comparing((Object[] a) -> (LocalDate) a[1]).thenComparing(a -> (String) a[2]).thenComparing(a -> (String) a[3]).thenComparing(a -> (String) a[5]));
        jdbcTemplate.batchUpdate("INSERT INTO quant_feedback_daily(account_id,as_of_date,scope_type,scope_id,window_days,metric_code," +
                "metric_value,sample_count,source_review_ids,source_digest,from_date,to_date,computed_by) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)", rows);
        Map<String, Object> result = rebuildResult(acc, win, buildDates.size(), scopes, rows.size());
        result.put("fromDate", from.toString()); result.put("toDate", to.toString()); return result;
    }

    private boolean addScopeRows(List<Object[]> rows, String scopeType, String scopeId, Loaded loaded,
                                 List<FeedbackCalculator.Outcome> all, List<LocalDate> tradeDates,
                                 LocalDate asOf, int window, String accountId, String operator) {
        List<FeedbackCalculator.Outcome> selected = FeedbackCalculator.selectWindow(all, tradeDates, asOf, window);
        if (selected.isEmpty()) return false;
        Map<String, BigDecimal> values = FeedbackCalculator.calculate(selected, tradeDates, asOf);
        Set<String> reviewIds = new LinkedHashSet<>();
        for (FeedbackCalculator.Outcome o : selected) reviewIds.add(o.reviewId());
        String idsJson;
        try { idsJson = objectMapper.writeValueAsString(new ArrayList<>(reviewIds)); }
        catch (Exception e) { throw new IllegalStateException(e); }
        String digest = FeedbackCalculator.digest(selected);
        LocalDate min = selected.stream().map(FeedbackCalculator.Outcome::reviewDate).min(Comparator.naturalOrder()).orElse(null);
        LocalDate max = selected.stream().map(FeedbackCalculator.Outcome::reviewDate).max(Comparator.naturalOrder()).orElse(null);
        for (FeedbackCalculator.MetricDef def : FeedbackCalculator.METRICS) {
            rows.add(new Object[]{accountId, asOf, scopeType, scopeId, window, def.code(), values.get(def.key()),
                    selected.size(), idsJson, digest, min, max, operator});
        }
        return true;
    }

    private Loaded load(String accountId) {
        List<ReviewRow> reviews = jdbcTemplate.query(
                "SELECT r.review_id,r.decision_id,r.review_date,r.win,r.net_pnl,r.fees,r.exit_reason,r.detail_json " +
                "FROM quant_decision_review r JOIN quant_decision d ON d.decision_id=r.decision_id " +
                "WHERE d.account_id=? ORDER BY r.review_date,r.review_id",
                (rs, i) -> new ReviewRow(rs.getString("review_id"), rs.getString("decision_id"),
                        rs.getDate("review_date").toLocalDate(), rs.getInt("win") != 0,
                        rs.getBigDecimal("net_pnl"), rs.getBigDecimal("fees"), rs.getString("exit_reason"),
                        rs.getString("detail_json")), accountId);
        Map<String, String> industryByCode = industryByCode();
        Map<String, ReviewRow> byId = new HashMap<>();
        Map<String, List<FeedbackCalculator.Outcome>> stock = new LinkedHashMap<>();
        Map<String, List<FeedbackCalculator.Outcome>> industry = new LinkedHashMap<>();
        for (ReviewRow r : reviews) {
            byId.put(r.reviewId(), r);
            if (r.detailJson() == null || r.detailJson().isBlank()) continue;
            JsonNode root;
            try { root = objectMapper.readTree(r.detailJson()); }
            catch (Exception e) { throw new IllegalStateException("review.detail_json 无法解析: " + r.reviewId(), e); }
            Map<String, Agg> byCode = new LinkedHashMap<>();
            for (JsonNode it : root.path("items")) {
                String code = it.path("code").asText(null);
                if (code == null || code.isBlank()) continue;
                Agg agg = byCode.computeIfAbsent(code, k -> new Agg());
                agg.add(decimal(it, "netPnl"), decimal(it, "buyAmount"), decimal(it, "buyFees"));
            }
            Map<String, Agg> byIndustry = new LinkedHashMap<>();
            for (Map.Entry<String, Agg> e : byCode.entrySet()) {
                Agg agg = e.getValue();
                stock.computeIfAbsent(e.getKey(), k -> new ArrayList<>()).add(new FeedbackCalculator.Outcome(
                        r.reviewId(), r.reviewDate(), agg.netPnl(), agg.buyAmount(), agg.buyFees(), r.exitReason()));
                String ind = industryByCode.get(e.getKey());
                if (ind != null) {
                    Agg ia = byIndustry.computeIfAbsent(ind, k -> new Agg());
                    ia.add(agg.netPnl(), agg.buyAmount(), agg.buyFees());
                }
            }
            for (Map.Entry<String, Agg> e : byIndustry.entrySet()) {
                Agg agg = e.getValue();
                industry.computeIfAbsent(e.getKey(), k -> new ArrayList<>()).add(new FeedbackCalculator.Outcome(
                        r.reviewId(), r.reviewDate(), agg.netPnl(), agg.buyAmount(), agg.buyFees(), r.exitReason()));
            }
        }
        return new Loaded(reviews, byId, stock, industry);
    }

    private Map<String, String> industryByCode() {
        Map<String, String> result = new HashMap<>();
        jdbcTemplate.query("SELECT code, industry_code FROM quant_industry_member", rs -> {
            String code = rs.getString("code"); String ic = rs.getString("industry_code");
            if (code != null && ic != null) {
                String top = ic.startsWith("SW21-MED") ? "SW21-MED" : ic;
                String old = result.get(code);
                if (old == null || "SW21-BANK".equals(top)) result.put(code, top);
            }
        });
        return result;
    }

    private List<FeedbackRow> loadRows(String account, String type, String id, int window, LocalDate from, LocalDate to) {
        return jdbcTemplate.query("SELECT as_of_date,metric_code,metric_value,sample_count,source_review_ids,source_digest,from_date,to_date " +
                "FROM quant_feedback_daily WHERE account_id=? AND scope_type=? AND scope_id=? AND window_days=? " +
                "AND as_of_date BETWEEN ? AND ? ORDER BY metric_code",
                (rs, i) -> new FeedbackRow(rs.getDate("as_of_date").toLocalDate(), rs.getString("metric_code"),
                        rs.getBigDecimal("metric_value"), rs.getInt("sample_count"), rs.getString("source_review_ids"),
                        rs.getString("source_digest"), rs.getDate("from_date") == null ? null : rs.getDate("from_date").toLocalDate(),
                        rs.getDate("to_date") == null ? null : rs.getDate("to_date").toLocalDate()), account, type, id, window, from, to);
    }

    private LocalDate latestAsOf(String account, String type, String id, int window, LocalDate requested) {
        String sql = "SELECT MAX(as_of_date) FROM quant_feedback_daily WHERE account_id=? AND scope_type=? AND scope_id=? AND window_days=?" +
                (requested == null ? "" : " AND as_of_date <= ?");
        List<LocalDate> dates = requested == null
                ? jdbcTemplate.queryForList(sql, LocalDate.class, account, type, id, window)
                : jdbcTemplate.queryForList(sql, LocalDate.class, account, type, id, window, requested);
        return dates.isEmpty() ? null : dates.get(0);
    }

    private List<String> parseIds(String json) {
        if (json == null || json.isBlank()) return List.of();
        try { return objectMapper.readValue(json, new TypeReference<List<String>>() {}); }
        catch (Exception e) { throw new IllegalStateException("source_review_ids JSON 解析失败", e); }
    }

    private static String normalizeScope(String scopeType) {
        String s = scopeType == null ? "" : scopeType.trim().toUpperCase();
        if (!"STOCK".equals(s) && !"INDUSTRY".equals(s)) throw bad("scopeType 只支持 STOCK 或 INDUSTRY");
        return s;
    }

    private static LocalDate parseRequiredDate(String s, String field) {
        try { return LocalDate.parse(s.trim()); }
        catch (DateTimeParseException e) { throw bad(field + " 日期格式必须为 yyyy-MM-dd"); }
    }

    private static LocalDate parseDate(String s, String field) { return s == null || s.isBlank() ? null : parseRequiredDate(s, field); }

    private static BizException bad(String msg) { return new BizException(BizErrorCode.BIZ_ERROR, msg); }

    private static BigDecimal decimal(JsonNode node, String field) {
        JsonNode n = node.path(field);
        if (n.isMissingNode() || n.isNull()) return BigDecimal.ZERO;
        try { return new BigDecimal(n.asText()); } catch (Exception e) { return BigDecimal.ZERO; }
    }

    private static Map<String, Object> rebuildResult(String accountId, int window, int dates, int scopes, int rows) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("accountId", accountId); out.put("windowDays", window); out.put("asOfDates", dates);
        out.put("scopes", scopes); out.put("metricRows", rows); return out;
    }

    private record FeedbackRow(LocalDate asOfDate, String metricCode, BigDecimal metricValue, int sampleCount,
                               String sourceReviewIds, String sourceDigest, LocalDate fromDate, LocalDate toDate) {}
    private record ReviewRow(String reviewId, String decisionId, LocalDate reviewDate, boolean win,
                             BigDecimal netPnl, BigDecimal fees, String exitReason, String detailJson) {}
    private record Loaded(List<ReviewRow> reviews, Map<String, ReviewRow> reviewById,
                          Map<String, List<FeedbackCalculator.Outcome>> stockOutcomes,
                          Map<String, List<FeedbackCalculator.Outcome>> industryOutcomes) {}
    private static final class Agg {
        BigDecimal netPnl = BigDecimal.ZERO, buyAmount = BigDecimal.ZERO, buyFees = BigDecimal.ZERO;
        void add(BigDecimal p, BigDecimal a, BigDecimal f) { netPnl = netPnl.add(p); buyAmount = buyAmount.add(a); buyFees = buyFees.add(f); }
        BigDecimal netPnl() { return netPnl; } BigDecimal buyAmount() { return buyAmount; } BigDecimal buyFees() { return buyFees; }
    }
}
