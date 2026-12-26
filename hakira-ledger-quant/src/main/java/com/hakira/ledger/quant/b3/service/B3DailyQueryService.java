package com.hakira.ledger.quant.b3.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hakira.common.exception.BizErrorCode;
import com.hakira.common.exception.BizException;
import com.hakira.ledger.quant.b3.mapper.B3DailyQueryMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** PHASE3-05 B3-lite 只读查询（QUANT_VIEW）：overview/findings/market-daily/reconcile。 */
@Service
@RequiredArgsConstructor
public class B3DailyQueryService {
    public static final String PIPELINE = "P3_B3_DAILY_LITE";
    public static final String STAGE_AUDIT = "AUDIT_FULL";
    public static final String STAGE_MARKET = "MARKET_QUALITY_SNAPSHOT";
    public static final String STAGE_RECONCILE = "RECONCILE_STREAM_BATCH";
    private static final List<String> STAGES = List.of(STAGE_AUDIT, STAGE_MARKET, STAGE_RECONCILE);
    private static final DateTimeFormatter ISO_OFFSET = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSXXX");
    private static final ZoneOffset SHANGHAI_OFFSET = ZoneOffset.ofHours(8);

    private final B3DailyQueryMapper mapper;
    private final ObjectMapper objectMapper;

    private static Map<String, Object> map(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]);
        return m;
    }

    private static BizException bad(String msg) { return new BizException(BizErrorCode.BIZ_ERROR, msg); }

    private static String requireDate(String raw) {
        if (raw == null || raw.isBlank()) throw bad("tradeDate 必填（yyyy-MM-dd）");
        try { return LocalDate.parse(raw.trim()).toString(); }
        catch (Exception e) { throw bad("tradeDate 格式应为 yyyy-MM-dd"); }
    }

    private static int parseLimit(String raw, int def, int max) {
        if (raw == null || raw.isBlank()) return def;
        try {
            int v = Integer.parseInt(raw.trim());
            if (v < 1 || v > max) throw bad("limit 应在 1.." + max);
            return v;
        } catch (NumberFormatException e) { throw bad("limit 应为整数"); }
    }

    private static int parseOffset(String raw) {
        if (raw == null || raw.isBlank()) return 0;
        try {
            int v = Integer.parseInt(raw.trim());
            if (v < 0) throw bad("offset 不能为负");
            return v;
        } catch (NumberFormatException e) { throw bad("offset 应为整数"); }
    }

    private static Boolean parseExplained(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String v = raw.trim().toLowerCase(Locale.ROOT);
        if (v.equals("true")) return Boolean.TRUE;
        if (v.equals("false")) return Boolean.FALSE;
        throw bad("explained 应为 true/false");
    }

    private static String checkDeliveryClass(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String v = raw.trim().toUpperCase(Locale.ROOT);
        if (!v.equals("DAILY_ANOMALY") && !v.equals("RECONCILE_ONLY")) throw bad("deliveryClass 应为 DAILY_ANOMALY/RECONCILE_ONLY");
        return v;
    }

    private static String str(Object o) { return o == null ? null : String.valueOf(o); }
    private static Long asLong(Object o) {
        if (o == null) return null;
        if (o instanceof Number) return ((Number) o).longValue();
        try { return Long.parseLong(String.valueOf(o)); } catch (Exception e) { return null; }
    }
    private static Integer asInt(Object o) { Long l = asLong(o); return l == null ? null : l.intValue(); }
    private static Boolean asBool(Object o) {
        if (o == null) return null;
        if (o instanceof Boolean) return (Boolean) o;
        if (o instanceof Number) return ((Number) o).intValue() != 0;
        String s = String.valueOf(o).trim().toLowerCase(Locale.ROOT);
        return s.equals("true") || s.equals("1");
    }

    private static String formatTime(Object o) {
        if (o == null) return null;
        if (o instanceof Timestamp) return ((Timestamp) o).toLocalDateTime().atOffset(SHANGHAI_OFFSET).format(ISO_OFFSET);
        if (o instanceof LocalDateTime) return ((LocalDateTime) o).atOffset(SHANGHAI_OFFSET).format(ISO_OFFSET);
        if (o instanceof Date) return ((Date) o).toLocalDate().toString();
        if (o instanceof LocalDate) return o.toString();
        if (o instanceof OffsetDateTime) return ((OffsetDateTime) o).format(ISO_OFFSET);
        return String.valueOf(o);
    }

    private static String nowIso() {
        return OffsetDateTime.now(SHANGHAI_OFFSET).format(ISO_OFFSET);
    }

    private Object parseJson(Object raw) {
        if (raw == null) return null;
        if (raw instanceof Map || raw instanceof List) return raw;
        String s;
        if (raw instanceof byte[]) s = new String((byte[]) raw, java.nio.charset.StandardCharsets.UTF_8);
        else s = String.valueOf(raw);
        s = s.trim();
        if (s.startsWith("{") || s.startsWith("[")) {
            try { return objectMapper.readValue(s, Object.class); }
            catch (Exception e) { throw bad("JSON 字段解析失败"); }
        }
        return raw;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> parseObject(Object raw) {
        Object p = parseJson(raw);
        if (p instanceof Map) return (Map<String, Object>) p;
        return new LinkedHashMap<>();
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> parseList(Object raw) {
        Object p = parseJson(raw);
        if (p instanceof List) return (List<Map<String, Object>>) p;
        return new ArrayList<>();
    }

    private Map<String, Object> findingMap(Map<String, Object> r) {
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("findingId", r.get("finding_id"));
        o.put("runId", r.get("run_id"));
        o.put("attemptId", r.get("attempt_id"));
        o.put("tradeDate", formatTime(r.get("trade_date")));
        o.put("observedAt", formatTime(r.get("observed_at")));
        o.put("ruleCode", r.get("rule_code"));
        o.put("ruleVersion", r.get("rule_version"));
        o.put("ruleName", r.get("rule_name"));
        o.put("severity", r.get("severity"));
        o.put("deliveryClass", r.get("delivery_class"));
        o.put("subjectType", r.get("subject_type"));
        o.put("subjectId", r.get("subject_id"));
        o.put("entityDate", formatTime(r.get("entity_date")));
        o.put("detail", r.get("detail"));
        o.put("evidence", parseJson(r.get("evidence_json")));
        o.put("createdAt", formatTime(r.get("created_at")));
        return o;
    }

    private Map<String, Object> stageSummary(Map<String, Object> row, Map<String, Object> metrics) {
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("stage", row.get("stage"));
        o.put("runId", row.get("run_id"));
        o.put("attemptId", row.get("attempt_id"));
        o.put("attempt", asInt(row.get("attempt")));
        o.put("status", row.get("status"));
        o.put("dataCutoff", formatTime(row.get("data_cutoff")));
        o.put("startedAt", formatTime(row.get("started_at")));
        o.put("finishedAt", formatTime(row.get("finished_at")));
        o.put("errorCode", row.get("error_code"));
        o.put("errorMsg", row.get("error_msg"));
        o.put("metrics", metrics);
        return o;
    }

    private Map<String, Object> summaryRuleMap(Map<String, Object> r) {
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("ruleCode", r.get("rule_code")); o.put("ruleVersion", r.get("rule_version"));
        o.put("batchCount", asInt(r.get("batch_count"))); o.put("streamCount", asInt(r.get("stream_count")));
        o.put("bothCount", asInt(r.get("both_count"))); o.put("batchOnlyCount", asInt(r.get("batch_only_count")));
        o.put("streamOnlyCount", asInt(r.get("stream_only_count")));
        o.put("explainedCount", asInt(r.get("explained_count")));
        o.put("unexplainedCount", asInt(r.get("unexplained_count")));
        o.put("overallStatus", r.get("overall_status"));
        return o;
    }

    private Map<String, Object> reconcileObject(String attemptId, String attemptStatus, Map<String, Object> attempt,
                                                Map<String, Object> metrics, List<Map<String, Object>> summaries) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("attemptId", attemptId); out.put("attemptStatus", attemptStatus);
        out.put("runId", attempt == null ? null : attempt.get("run_id"));
        out.put("auditAttemptId", summaries.isEmpty() ? null : summaries.get(0).get("audit_attempt_id"));
        out.put("cutoffAt", summaries.isEmpty() ? null : formatTime(summaries.get(0).get("observed_at")));
        out.put("reconciledAt", formatTime(metrics.get("reconciledAt")));
        int diff = 0, expl = 0, unexp = 0;
        List<Map<String, Object>> rules = new ArrayList<>();
        for (Map<String, Object> r : summaries) {
            Map<String, Object> sr = summaryRuleMap(r); rules.add(sr);
            Integer bo = asInt(r.get("batch_only_count")), so = asInt(r.get("stream_only_count"));
            Integer ex = asInt(r.get("explained_count")), un = asInt(r.get("unexplained_count"));
            diff += (bo == null ? 0 : bo) + (so == null ? 0 : so);
            expl += ex == null ? 0 : ex; unexp += un == null ? 0 : un;
        }
        out.put("diffCount", metrics.get("diffCount") != null ? asInt(metrics.get("diffCount")) : diff);
        out.put("explainedCount", metrics.get("explainedCount") != null ? asInt(metrics.get("explainedCount")) : expl);
        out.put("unexplainedCount", metrics.get("unexplainedCount") != null ? asInt(metrics.get("unexplainedCount")) : unexp);
        String overall = str(metrics.get("overallStatus"));
        if (overall == null) {
            if (summaries.isEmpty()) overall = null;
            else if (rules.stream().allMatch(x -> "CONSISTENT".equals(x.get("overallStatus")))) overall = "CONSISTENT";
            else if (rules.stream().anyMatch(x -> "NEEDS_REVIEW".equals(x.get("overallStatus")))) overall = "NEEDS_REVIEW";
            else overall = "EXPLAINED";
        }
        out.put("overallStatus", overall);
        out.put("rules", rules);
        return out;
    }

    public Map<String, Object> overview(String tradeDate) {
        String td = requireDate(tradeDate);
        List<Map<String, Object>> rows = mapper.latestRuns(td);
        Map<String, Map<String, Object>> byStage = new LinkedHashMap<>();
        for (Map<String, Object> r : rows) byStage.put(str(r.get("stage")), r);
        List<Map<String, Object>> stages = new ArrayList<>();
        Map<String, Map<String, Object>> metricsByStage = new LinkedHashMap<>();
        for (String stage : STAGES) {
            Map<String, Object> row = byStage.get(stage);
            Map<String, Object> sm = new LinkedHashMap<>();
            if (row == null || row.get("attempt_id") == null) {
                sm.put("stage", stage); sm.put("status", "NOT_RUN"); stages.add(sm); continue;
            }
            Map<String, Object> metrics = parseObject(row.get("metrics_json"));
            metricsByStage.put(stage, metrics);
            stages.add(stageSummary(row, metrics));
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("tradeDate", td); data.put("generatedAt", nowIso()); data.put("stages", stages);

        Map<String, Object> arow = byStage.get(STAGE_AUDIT);
        if (arow != null && arow.get("attempt_id") != null) {
            Map<String, Object> m = metricsByStage.getOrDefault(STAGE_AUDIT, new LinkedHashMap<>());
            List<Map<String, Object>> byRule = parseList(m.get("rules"));
            long daily = 0, recon = 0;
            for (Map<String, Object> rr : byRule) {
                Long h = asLong(rr.get("hitCount")); long hh = h == null ? 0 : h;
                if ("DAILY_ANOMALY".equals(rr.get("deliveryClass"))) daily += hh; else recon += hh;
            }
            Map<String, Object> audit = new LinkedHashMap<>();
            audit.put("attemptId", arow.get("attempt_id"));
            audit.put("observedAt", m.get("observedAt") != null ? m.get("observedAt") : formatTime(arow.get("data_cutoff")));
            audit.put("ruleCount", asInt(m.get("ruleCount")) != null ? asInt(m.get("ruleCount")) : byRule.size());
            audit.put("dailyAnomalyCount", asInt(m.get("dailyAnomalyHits")) != null ? asInt(m.get("dailyAnomalyHits")) : (int) daily);
            audit.put("reconcileOnlyCount", asInt(m.get("reconcileOnlyHits")) != null ? asInt(m.get("reconcileOnlyHits")) : (int) recon);
            audit.put("byRule", byRule);
            data.put("audit", audit);
        } else data.put("audit", null);

        Map<String, Object> mrow = byStage.get(STAGE_MARKET);
        if (mrow != null && mrow.get("attempt_id") != null) {
            Map<String, Object> m = metricsByStage.getOrDefault(STAGE_MARKET, new LinkedHashMap<>());
            String snapId = str(mrow.get("output_snapshot_id")); if (snapId == null) snapId = str(m.get("snapshotId"));
            Map<String, Object> snap = snapId == null ? null : mapper.snapshot(snapId);
            Map<String, Object> refs = snap == null ? new LinkedHashMap<>() : parseObject(snap.get("source_refs_json"));
            Map<String, Object> md = new LinkedHashMap<>();
            md.put("attemptId", mrow.get("attempt_id"));
            md.put("asOf", m.get("asOf") != null ? m.get("asOf") : formatTime(mrow.get("data_cutoff")));
            md.put("snapshotId", snapId);
            md.put("status", snap == null ? null : snap.get("status"));
            md.put("qualityStatus", m.get("qualityOverall"));
            md.put("rowCount", m.get("selectedRowCount") != null ? asInt(m.get("selectedRowCount")) : (snap == null ? null : asInt(snap.get("row_count"))));
            md.put("scopeCount", m.get("scopeCount") != null ? asInt(m.get("scopeCount")) : asInt(refs.get("scopeCount")));
            md.put("missingCount", m.get("missingCount") != null ? asInt(m.get("missingCount")) : asInt(refs.get("missingCount")));
            md.put("snapshotReused", Boolean.TRUE.equals(m.get("snapshotReused")));
            md.put("coverageScope", refs.get("coverageScope") != null ? refs.get("coverageScope") : m.get("coverageScope"));
            md.put("notFullMarket", refs.get("notFullMarket") != null ? refs.get("notFullMarket") : m.get("notFullMarket"));
            md.put("isPoc", refs.get("isPoc") != null ? refs.get("isPoc") : m.get("isPoc"));
            md.put("scopeCapturedAt", refs.get("scopeCapturedAt") != null ? refs.get("scopeCapturedAt") : m.get("scopeCapturedAt"));
            data.put("marketDaily", md);
        } else data.put("marketDaily", null);

        Map<String, Object> rrow = byStage.get(STAGE_RECONCILE);
        if (rrow != null && rrow.get("attempt_id") != null) {
            String aid = str(rrow.get("attempt_id"));
            Map<String, Object> m = metricsByStage.getOrDefault(STAGE_RECONCILE, new LinkedHashMap<>());
            List<Map<String, Object>> summaries = mapper.reconcileSummaries(aid);
            data.put("reconcile", summaries.isEmpty() ? null : reconcileObject(aid, str(rrow.get("status")), rrow, m, summaries));
        } else data.put("reconcile", null);
        return data;
    }

    private Map<String, Object> resolveAttempt(String tradeDate, String attemptId, String stage) {
        if (attemptId == null || attemptId.isBlank()) return mapper.latestAttempt(tradeDate, stage);
        Map<String, Object> a = mapper.attemptInStage(attemptId.trim(), tradeDate, stage);
        if (a == null) throw bad("attemptId 不存在或不属于该 tradeDate/stage: " + attemptId);
        return a;
    }

    public Map<String, Object> findings(String tradeDate, String attemptId, String ruleCode,
                                        String deliveryClass, String limit, String offset) {
        String td = requireDate(tradeDate);
        String dc = checkDeliveryClass(deliveryClass);
        int lim = parseLimit(limit, 20, 100); int off = parseOffset(offset);
        Map<String, Object> att = resolveAttempt(td, attemptId, STAGE_AUDIT);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("tradeDate", td); data.put("limit", lim); data.put("offset", off);
        if (att == null) {
            data.put("attemptId", null); data.put("attemptStatus", null); data.put("observedAt", null);
            data.put("items", List.of()); data.put("total", 0L); return data;
        }
        String aid = str(att.get("attempt_id"));
        String rc = (ruleCode == null || ruleCode.isBlank()) ? null : ruleCode.trim();
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map<String, Object> r : mapper.findings(aid, rc, dc, lim, off)) items.add(findingMap(r));
        data.put("attemptId", aid); data.put("attemptStatus", att.get("status"));
        data.put("observedAt", formatTime(att.get("data_cutoff")));
        data.put("items", items); data.put("total", mapper.countFindings(aid, rc, dc));
        return data;
    }

    public Map<String, Object> marketDaily(String snapshotId, String limit, String offset) {
        if (snapshotId == null || snapshotId.isBlank()) throw bad("snapshotId 必填");
        int lim = parseLimit(limit, 100, 500); int off = parseOffset(offset);
        Map<String, Object> snap = mapper.snapshot(snapshotId.trim());
        if (snap == null || !"MARKET_QUOTE_DAILY".equals(snap.get("snapshot_type")))
            throw bad("不是 MARKET_QUOTE_DAILY 快照或不存在: " + snapshotId);
        String sid = str(snap.get("snapshot_id"));
        Map<String, Object> refs = parseObject(snap.get("source_refs_json"));
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map<String, Object> r : mapper.snapshotItems(sid, lim, off)) {
            Map<String, Object> it = new LinkedHashMap<>();
            it.put("code", r.get("code")); it.put("eventId", r.get("event_id"));
            it.put("quoteTime", formatTime(r.get("quote_time"))); it.put("fetchedAt", formatTime(r.get("fetched_at")));
            it.put("source", r.get("source")); it.put("isPoc", asBool(r.get("is_poc")));
            it.put("stale", asBool(r.get("stale"))); it.put("staleReason", r.get("stale_reason"));
            it.put("visibleAt", formatTime(r.get("visible_at"))); it.put("isReplay", asBool(r.get("is_replay")));
            it.put("price", r.get("price")); it.put("prevClose", r.get("prev_close"));
            it.put("changePct", r.get("change_pct")); it.put("volume", r.get("volume"));
            it.put("amount", r.get("amount")); it.put("high", r.get("high")); it.put("low", r.get("low"));
            it.put("limitUp", r.get("limit_up")); it.put("limitDown", r.get("limit_down"));
            it.put("halted", asBool(r.get("halted"))); it.put("quoteMissing", Boolean.TRUE.equals(asBool(r.get("quote_missing"))));
            items.add(it);
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("snapshotId", sid); data.put("snapshotType", snap.get("snapshot_type"));
        data.put("targetDate", formatTime(snap.get("target_date"))); data.put("asOf", formatTime(snap.get("as_of")));
        data.put("rowCount", asLong(snap.get("row_count"))); data.put("checksum", snap.get("checksum"));
        data.put("qualityStatus", snap.get("quality_status")); data.put("status", snap.get("status"));
        data.put("runId", snap.get("run_id")); data.put("createdBy", snap.get("created_by"));
        data.put("createdAt", formatTime(snap.get("created_at")));
        data.put("coverageScope", refs.get("coverageScope")); data.put("notFullMarket", refs.get("notFullMarket"));
        data.put("isPoc", refs.get("isPoc")); data.put("snapshotKind", refs.get("snapshotKind"));
        data.put("scopeCapturedAt", refs.get("scopeCapturedAt"));
        Object sc = refs.get("scopeCodes");
        Object miss = refs.get("missingCodes");
        data.put("scopeCount", refs.get("scopeCount") != null ? asInt(refs.get("scopeCount")) : (sc instanceof List ? ((List<?>) sc).size() : null));
        data.put("missingCount", refs.get("missingCount") != null ? asInt(refs.get("missingCount")) : (miss instanceof List ? ((List<?>) miss).size() : null));
        data.put("missingCodes", miss == null ? List.of() : miss);
        data.put("sourceRefs", refs);
        List<Map<String, Object>> lineage = new ArrayList<>();
        for (Map<String, Object> l : mapper.lineage(sid)) lineage.add(camelRow(l));
        data.put("lineage", lineage); data.put("items", items);
        data.put("limit", lim); data.put("offset", off); data.put("total", mapper.countSnapshotItems(sid));
        return data;
    }

    public Map<String, Object> reconcileSummary(String tradeDate, String attemptId) {
        String td = requireDate(tradeDate);
        Map<String, Object> att = resolveAttempt(td, attemptId, STAGE_RECONCILE);
        if (att == null) {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("tradeDate", td); data.put("runId", null); data.put("attemptId", null);
            data.put("attemptStatus", null); data.put("auditAttemptId", null); data.put("cutoffAt", null);
            data.put("reconciledAt", null); data.put("overallStatus", "NOT_RUN"); data.put("rules", List.of());
            data.put("diffCount", 0); data.put("explainedCount", 0); data.put("unexplainedCount", 0);
            return data;
        }
        String aid = str(att.get("attempt_id"));
        Map<String, Object> m = parseObject(att.get("metrics_json"));
        List<Map<String, Object>> summaries = mapper.reconcileSummaries(aid);
        Map<String, Object> out = reconcileObject(aid, str(att.get("status")), att, m, summaries);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("tradeDate", td); data.put("runId", att.get("run_id"));
        data.put("attemptId", aid); data.put("attemptStatus", att.get("status"));
        data.put("auditAttemptId", out.get("auditAttemptId")); data.put("cutoffAt", out.get("cutoffAt"));
        data.put("reconciledAt", out.get("reconciledAt")); data.put("overallStatus", out.get("overallStatus"));
        data.put("diffCount", out.get("diffCount")); data.put("explainedCount", out.get("explainedCount"));
        data.put("unexplainedCount", out.get("unexplainedCount")); data.put("rules", out.get("rules"));
        return data;
    }

    public Map<String, Object> reconcileDiffs(String tradeDate, String attemptId, String ruleCode,
                                              String explained, String limit, String offset) {
        String td = requireDate(tradeDate);
        Boolean ex = parseExplained(explained);
        int lim = parseLimit(limit, 20, 100); int off = parseOffset(offset);
        Map<String, Object> att = resolveAttempt(td, attemptId, STAGE_RECONCILE);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("limit", lim); data.put("offset", off);
        if (att == null) { data.put("attemptId", null); data.put("items", List.of()); data.put("total", 0L); return data; }
        String aid = str(att.get("attempt_id"));
        String rc = (ruleCode == null || ruleCode.isBlank()) ? null : ruleCode.trim();
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map<String, Object> r : mapper.reconcileDiffs(aid, rc, ex, lim, off)) {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("diffId", r.get("diff_id")); o.put("runId", r.get("run_id"));
            o.put("attemptId", r.get("attempt_id")); o.put("tradeDate", formatTime(r.get("trade_date")));
            o.put("observedAt", formatTime(r.get("observed_at"))); o.put("ruleCode", r.get("rule_code"));
            o.put("ruleVersion", r.get("rule_version")); o.put("subjectType", r.get("subject_type"));
            o.put("subjectId", r.get("subject_id")); o.put("diffType", r.get("diff_type"));
            o.put("reasonCode", r.get("reason_code")); o.put("explained", asBool(r.get("explained")));
            o.put("explanation", r.get("explanation")); o.put("evidence", parseJson(r.get("evidence_json")));
            o.put("createdAt", formatTime(r.get("created_at")));
            items.add(o);
        }
        data.put("attemptId", aid); data.put("items", items);
        data.put("total", mapper.countReconcileDiffs(aid, rc, ex));
        return data;
    }

    private Map<String, Object> camelRow(Map<String, Object> src) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (src == null) return out;
        for (Map.Entry<String, Object> e : src.entrySet()) {
            String key = e.getKey();
            StringBuilder sb = new StringBuilder(); boolean up = false;
            for (int i = 0; i < key.length(); i++) {
                char c = key.charAt(i);
                if (c == '_') { up = true; continue; }
                sb.append(up ? Character.toUpperCase(c) : c); up = false;
            }
            Object v = e.getValue();
            if (v instanceof Timestamp || v instanceof LocalDateTime || v instanceof Date || v instanceof LocalDate)
                v = formatTime(v);
            out.put(sb.toString(), v);
        }
        return out;
    }
}
