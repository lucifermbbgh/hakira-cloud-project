package com.hakira.ledger.spark.job;

import com.hakira.ledger.spark.b3.B3CalendarGuard;
import com.hakira.ledger.spark.b3.B3Constants;
import com.hakira.ledger.spark.b3.B3Db;
import com.hakira.ledger.spark.b3.B3Json;
import com.hakira.ledger.spark.b3.B3Lock;
import com.hakira.ledger.spark.b3.B3Options;
import com.hakira.ledger.spark.b3.B3RunLedger;
import com.hakira.ledger.spark.b3.B3Time;
import com.hakira.ledger.spark.b3.ReconcileClassifier;
import com.hakira.ledger.spark.b3.ReconcileClassifier.CurrentState;
import com.hakira.ledger.spark.b3.ReconcileClassifier.Decision;
import com.hakira.ledger.spark.b3.ReconcileClassifier.EventFact;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/** PHASE3-05 B3-lite 流批对账（只比 3 条重叠规则；原因分类过滤 replay；NEEDS_REVIEW 不改 SUCCESS）。 */
public class DailyReconcileJob {
    private static final List<String> RULES = ReconcileClassifier.OVERLAP_RULES;
    private static final Comparator<Subject> SUBJECT_ORDER =
            Comparator.comparing(Subject::type).thenComparing(Subject::id);

    private record Subject(String type, String id) {}
    private record AuditAttempt(String attemptId, String runId, String status, LocalDateTime observedAt) {}
    private record SkipFact(long skipId, String reasonCode) {}
    private record CurrentInfo(CurrentState state, Map<String, Object> evidence) {}
    private record SummaryRow(String ruleCode, int batchCount, int streamCount, int bothCount,
                              int batchOnlyCount, int streamOnlyCount, int explainedCount,
                              int unexplainedCount, String overallStatus) {}
    private record DiffRow(String ruleCode, Subject subject, String diffType, String reasonCode,
                           boolean explained, String explanation, Map<String, Object> evidence) {}

    public static void main(String[] args) {
        int code;
        try {
            code = run(args);
        } catch (IllegalArgumentException e) {
            System.err.println("INVALID_ARGUMENT: " + e.getMessage());
            code = 2;
        } catch (Throwable t) {
            System.err.println("DAILY_RECONCILE failed: " + t);
            t.printStackTrace(System.err);
            code = 1;
        }
        if (code != 0) System.exit(code);
    }

    public static int run(String[] args) throws Exception {
        B3Options.ReconcileOptions o = B3Options.parseReconcile(args);
        B3Db.Settings db = B3Db.fromEnv();
        LocalDate tradeDate = o.tradeDate();
        String triggeredBy = o.triggeredBy();

        try (B3Lock lock = new B3Lock(db, B3Lock.nameFor(tradeDate))) {
            if (!lock.acquire()) {
                System.out.println("LOCK_BUSY " + lock.name());
                return 3;
            }
            B3RunLedger.AttemptContext ctx = B3RunLedger.begin(db, B3Constants.STAGE_RECONCILE,
                    tradeDate, null, triggeredBy);
            boolean terminal = false;
            try {
                if (!lock.verifyOwner()) throw new IllegalStateException("B3 lock owner lost");
                B3CalendarGuard.Result guard;
                try (Connection c = db.connect()) { guard = B3CalendarGuard.check(c, tradeDate, B3Time.today()); }
                if (guard.isSkipped() || guard.isFailed()) {
                    String status = guard.isSkipped() ? B3Constants.STATUS_SKIPPED : B3Constants.STATUS_FAILED;
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("engineVersion", B3Constants.ENGINE_VERSION);
                    m.put("observedAt", B3Time.iso(B3Time.now()));
                    m.put("reason", guard.errorCode());
                    finishTerminal(db, ctx, status, guard.errorCode(), guard.message(), null, B3Json.write(m));
                    terminal = true;
                    System.out.println("DAILY_RECONCILE " + status + " tradeDate=" + tradeDate
                            + " attemptId=" + ctx.attemptId() + " reason=" + guard.errorCode());
                    return guard.isSkipped() ? 0 : 1;
                }

                AuditAttempt audit;
                try (Connection c = db.connect()) { audit = loadAuditAttempt(c, tradeDate); }
                if (audit == null) {
                    finishTerminal(db, ctx, B3Constants.STATUS_FAILED, B3Constants.ERROR_AUDIT_PREREQUISITE_MISSING,
                            "no AUDIT_FULL attempt for tradeDate " + tradeDate, null, B3Json.write(minimalMetrics(B3Constants.ERROR_AUDIT_PREREQUISITE_MISSING)));
                    terminal = true;
                    return 1;
                }
                if (!"SUCCESS".equals(audit.status())) {
                    finishTerminal(db, ctx, B3Constants.STATUS_FAILED, B3Constants.ERROR_AUDIT_PREREQUISITE_NOT_SUCCESS,
                            "latest AUDIT_FULL attempt status=" + audit.status(),
                            audit.observedAt(), B3Json.write(minimalMetrics(B3Constants.ERROR_AUDIT_PREREQUISITE_NOT_SUCCESS)));
                    terminal = true;
                    return 1;
                }
                if (audit.observedAt() == null) {
                    finishTerminal(db, ctx, B3Constants.STATUS_FAILED, B3Constants.ERROR_AUDIT_PREREQUISITE_NOT_SUCCESS,
                            "AUDIT_FULL attempt has no observedAt/data_cutoff", null,
                            B3Json.write(minimalMetrics(B3Constants.ERROR_AUDIT_PREREQUISITE_NOT_SUCCESS)));
                    terminal = true;
                    return 1;
                }
                LocalDateTime cutoff = audit.observedAt();
                String cutoffDb = B3Time.db(cutoff);
                long t0 = System.currentTimeMillis();
                LocalDateTime reconciledAt = B3Time.now();

                List<Map<String, Object>> versionCheck;
                LocalDateTime firstLiveStart;
                long graceMs;
                Map<String, Set<Subject>> batchSets;
                Map<String, Set<Subject>> streamSets;
                Map<String, Map<String, List<EventFact>>> liveEventsByRule = new LinkedHashMap<>();
                Map<String, Map<String, List<EventFact>>> replayEventsByRule = new LinkedHashMap<>();
                Map<String, Map<String, SkipFact>> skipsByRule;

                try (Connection c = db.connect()) {
                    List<String[]> enabled = loadEnabledVersions(c);
                    Map<String, Integer> counts = new LinkedHashMap<>();
                    for (String rule : RULES) counts.put(rule, 0);
                    boolean versionOk = true;
                    for (String[] rv : enabled) {
                        if (!counts.containsKey(rv[0])) { versionOk = false; continue; }
                        counts.put(rv[0], counts.get(rv[0]) + 1);
                        if (!"1.0".equals(rv[1])) versionOk = false;
                    }
                    for (String rule : RULES) if (counts.get(rule) != 1) versionOk = false;
                    if (!versionOk) {
                        Map<String, Object> m = minimalMetrics(B3Constants.ERROR_RULE_VERSION_MISMATCH);
                        m.put("auditAttemptId", audit.attemptId());
                        m.put("enabledVersions", enabledVersionMaps(enabled));
                        finishTerminal(db, ctx, B3Constants.STATUS_FAILED, B3Constants.ERROR_RULE_VERSION_MISMATCH,
                                "enabled B1 rule versions must be exactly one per overlap rule @1.0",
                                cutoff, B3Json.write(m));
                        terminal = true;
                        return 1;
                    }
                    versionCheck = enabledVersionMaps(enabled);
                    firstLiveStart = loadFirstLiveStart(c, cutoffDb);
                    graceMs = loadGraceMs(c);
                    skipsByRule = loadSkips(c, cutoffDb);
                    batchSets = loadBatchSets(c, audit.attemptId(), tradeDate);
                    streamSets = loadStreamSets(c, tradeDate, cutoffDb);
                    for (String rule : RULES) {
                        loadOrderEvents(c, rule, tradeDate, cutoffDb, liveEventsByRule, replayEventsByRule);
                    }
                }

                List<SummaryRow> summaries = new ArrayList<>();
                List<DiffRow> diffs = new ArrayList<>();
                for (String rule : RULES) {
                    Set<Subject> batch = batchSets.getOrDefault(rule, new TreeSet<>(SUBJECT_ORDER));
                    Set<Subject> stream = streamSets.getOrDefault(rule, new TreeSet<>(SUBJECT_ORDER));
                    Set<Subject> both = new TreeSet<>(SUBJECT_ORDER);
                    for (Subject s : batch) if (stream.contains(s)) both.add(s);
                    Set<Subject> batchOnly = new TreeSet<>(SUBJECT_ORDER);
                    Set<Subject> streamOnly = new TreeSet<>(SUBJECT_ORDER);
                    for (Subject s : batch) if (!stream.contains(s)) batchOnly.add(s);
                    for (Subject s : stream) if (!batch.contains(s)) streamOnly.add(s);

                    int explainedCount = 0, unexplainedCount = 0;
                    Map<String, List<EventFact>> liveMap = liveEventsByRule.getOrDefault(rule, Map.of());
                    Map<String, List<EventFact>> replayMap = replayEventsByRule.getOrDefault(rule, Map.of());
                    Map<String, SkipFact> skipMap = skipsByRule.getOrDefault(rule, Map.of());
                    for (Subject s : batchOnly) {
                        List<EventFact> live = liveMap.getOrDefault(s.id(), List.of());
                        List<EventFact> replay = replayMap.getOrDefault(s.id(), List.of());
                        Decision dec = ReconcileClassifier.classifyBatchOnly(rule, live, replay, cutoff,
                                firstLiveStart, graceMs, skipMap.keySet());
                        Map<String, Object> ev = new LinkedHashMap<>();
                        ev.put("firstLiveStartAt", B3Time.iso(firstLiveStart));
                        ev.put("orderEventIds", eventIds(live));
                        ev.put("replayEventIds", eventIds(replay));
                        if (ReconcileClassifier.FILL_WITHOUT_VOUCHER.equals(rule)) ev.put("graceMs", graceMs);
                        SkipFact skip = firstSkip(live, skipMap);
                        if (skip != null) { ev.put("skipId", skip.skipId()); ev.put("skipReason", skip.reasonCode()); }
                        String expl = ReconcileClassifier.explanation(dec.reasonCode());
                        if (skip != null) expl = expl + "（skipId=" + skip.skipId() + ", reason=" + skip.reasonCode() + "）";
                        diffs.add(new DiffRow(rule, s, "BATCH_ONLY", dec.reasonCode(), dec.explained(),
                                B3RunLedger.trunc(expl, 1000), ev));
                        if (dec.explained()) explainedCount++; else unexplainedCount++;
                    }
                    for (Subject s : streamOnly) {
                        CurrentInfo ci;
                        try (Connection c = db.connect()) { ci = currentInfo(c, rule, s); }
                        Decision dec = ReconcileClassifier.classifyStreamOnly(ci.state());
                        Map<String, Object> ev = new LinkedHashMap<>(ci.evidence());
                        ev.put("currentState", ci.state().name());
                        diffs.add(new DiffRow(rule, s, "STREAM_ONLY", dec.reasonCode(), dec.explained(),
                                ReconcileClassifier.explanation(dec.reasonCode()), ev));
                        if (dec.explained()) explainedCount++; else unexplainedCount++;
                    }
                    int diffCount = batchOnly.size() + streamOnly.size();
                    String status = ReconcileClassifier.overallStatus(diffCount, unexplainedCount);
                    summaries.add(new SummaryRow(rule, batch.size(), stream.size(), both.size(),
                            batchOnly.size(), streamOnly.size(), explainedCount, unexplainedCount, status));
                }

                List<String> ruleStatuses = new ArrayList<>();
                for (SummaryRow s : summaries) ruleStatuses.add(s.overallStatus());
                String overall = ReconcileClassifier.overallStatusForAll(ruleStatuses);
                int diffCount = 0, explainedTotal = 0, unexplainedTotal = 0;
                for (SummaryRow s : summaries) {
                    diffCount += s.batchOnlyCount() + s.streamOnlyCount();
                    explainedTotal += s.explainedCount(); unexplainedTotal += s.unexplainedCount();
                }
                List<Map<String, Object>> ruleMetrics = new ArrayList<>();
                for (SummaryRow s : summaries) {
                    Map<String, Object> rm = new LinkedHashMap<>();
                    rm.put("ruleCode", s.ruleCode()); rm.put("ruleVersion", "1.0");
                    rm.put("batchCount", s.batchCount()); rm.put("streamCount", s.streamCount());
                    rm.put("bothCount", s.bothCount()); rm.put("batchOnlyCount", s.batchOnlyCount());
                    rm.put("streamOnlyCount", s.streamOnlyCount()); rm.put("explainedCount", s.explainedCount());
                    rm.put("unexplainedCount", s.unexplainedCount()); rm.put("overallStatus", s.overallStatus());
                    ruleMetrics.add(rm);
                }
                Map<String, Object> metrics = new LinkedHashMap<>();
                metrics.put("engineVersion", B3Constants.ENGINE_VERSION);
                metrics.put("auditAttemptId", audit.attemptId());
                metrics.put("auditRunId", audit.runId());
                metrics.put("cutoffAt", B3Time.iso(cutoff));
                metrics.put("reconciledAt", B3Time.iso(reconciledAt));
                metrics.put("firstLiveStartAt", B3Time.iso(firstLiveStart));
                metrics.put("ruleVersionCheck", versionCheck);
                metrics.put("rules", ruleMetrics);
                metrics.put("diffCount", diffCount);
                metrics.put("explainedCount", explainedTotal);
                metrics.put("unexplainedCount", unexplainedTotal);
                metrics.put("overallStatus", overall);
                metrics.put("durationMs", System.currentTimeMillis() - t0);
                String metricsJson = B3Json.write(metrics);

                try (Connection c = db.connect()) {
                    c.setAutoCommit(false);
                    try {
                        if (!lock.verifyOwner()) throw new IllegalStateException("B3 lock owner lost before write");
                        insertSummaries(c, ctx, tradeDate, cutoff, audit.attemptId(), summaries);
                        insertDiffs(c, ctx, tradeDate, cutoff, diffs);
                        B3RunLedger.finish(c, ctx, B3Constants.STATUS_SUCCESS, null, null, null,
                                cutoff, metricsJson);
                        c.commit();
                    } catch (Exception e) {
                        try { c.rollback(); } catch (SQLException ignored) {}
                        throw e;
                    }
                }
                terminal = true;
                System.out.println("DAILY_RECONCILE SUCCESS tradeDate=" + tradeDate + " attemptId=" + ctx.attemptId()
                        + " overall=" + overall + " diffCount=" + diffCount + " unexplained=" + unexplainedTotal);
                return (o.strict() && "NEEDS_REVIEW".equals(overall)) ? 1 : 0;
            } catch (Throwable t) {
                if (!terminal) B3RunLedger.markFailed(db, ctx, B3Constants.ERROR_SPARK_JOB_FAILED, String.valueOf(t));
                System.err.println("DAILY_RECONCILE FAILED tradeDate=" + tradeDate + " attemptId=" + ctx.attemptId() + ": " + t);
                t.printStackTrace(System.err);
                return 1;
            }
        }
    }

    private static AuditAttempt loadAuditAttempt(Connection c, LocalDate T) throws SQLException {
        String sql = "SELECT a.attempt_id,a.run_id,a.status,a.data_cutoff,a.metrics_json " +
                "FROM quant_pipeline_run r JOIN quant_pipeline_run_attempt a ON a.run_id=r.run_id " +
                "WHERE r.pipeline_definition_id=? AND r.trade_date=? AND r.stage=? " +
                "ORDER BY a.attempt DESC LIMIT 1";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, B3Constants.PIPELINE_DEFINITION_ID);
            ps.setString(2, T.toString());
            ps.setString(3, B3Constants.STAGE_AUDIT_FULL);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                LocalDateTime observed = B3Time.fromTimestamp(rs.getTimestamp(4));
                if (observed == null) {
                    String mj = rs.getString(5);
                    if (mj != null) {
                        try {
                            Map<String, Object> m = B3Json.readMap(mj);
                            Object ov = m.get("observedAt");
                            if (ov != null) observed = B3Time.parseAsOf(String.valueOf(ov));
                        } catch (Exception ignored) {}
                    }
                }
                return new AuditAttempt(rs.getString(1), rs.getString(2), rs.getString(3), observed);
            }
        }
    }

    private static List<String[]> loadEnabledVersions(Connection c) throws SQLException {
        List<String[]> out = new ArrayList<>();
        String sql = "SELECT rule_code,rule_version FROM alert_rule WHERE enabled=1 AND rule_code IN (?,?,?)";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, ReconcileClassifier.BIG_AMOUNT);
            ps.setString(2, ReconcileClassifier.FILL_WITHOUT_VOUCHER);
            ps.setString(3, ReconcileClassifier.NEGATIVE_CASH);
            try (ResultSet rs = ps.executeQuery()) { while (rs.next()) out.add(new String[]{rs.getString(1), rs.getString(2)}); }
        }
        return out;
    }

    private static List<Map<String, Object>> enabledVersionMaps(List<String[]> enabled) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (String[] rv : enabled) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("ruleCode", rv[0]); m.put("ruleVersion", rv[1]); m.put("enabledCount", 1);
            out.add(m);
        }
        return out;
    }

    private static LocalDateTime loadFirstLiveStart(Connection c, String cutoffDb) throws SQLException {
        // v1.1: 只有在 audit cutoff 之前已经启动的 LIVE 作业才可用来解释差异，避免未来启动反推早于 live。
        String sql = "SELECT MIN(started_at) FROM stream_job_run WHERE job_code=? AND run_mode='LIVE' " +
                "AND started_at<=?";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, B3Constants.STREAM_RISK_JOB_CODE);
            ps.setString(2, cutoffDb);
            try (ResultSet rs = ps.executeQuery()) { if (rs.next()) return B3Time.fromTimestamp(rs.getTimestamp(1)); }
        }
        return null;
    }

    private static long loadGraceMs(Connection c) throws SQLException {
        String sql = "SELECT params_json FROM alert_rule WHERE rule_code=? AND enabled=1 ORDER BY rule_version DESC LIMIT 1";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, ReconcileClassifier.FILL_WITHOUT_VOUCHER);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    String p = rs.getString(1);
                    if (p != null) {
                        try {
                            Object v = B3Json.readMap(p).get("graceMs");
                            if (v instanceof Number) return ((Number) v).longValue();
                        } catch (Exception ignored) {}
                    }
                }
            }
        }
        return 120000L;
    }

    private static Map<String, Map<String, SkipFact>> loadSkips(Connection c, String cutoffDb) throws SQLException {
        Map<String, Map<String, SkipFact>> out = new LinkedHashMap<>();
        String sql = "SELECT s.skip_id,s.rule_code,s.event_id,s.reason_code FROM alert_eval_skip s " +
                "JOIN stream_event_record e ON e.event_id=s.event_id AND e.is_replay=0 " +
                "WHERE s.rule_code IN (?,?,?) AND s.rule_version='1.0' AND s.is_replay=0 " +
                "AND s.detected_at<=? AND s.event_id IS NOT NULL";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, ReconcileClassifier.BIG_AMOUNT);
            ps.setString(2, ReconcileClassifier.FILL_WITHOUT_VOUCHER);
            ps.setString(3, ReconcileClassifier.NEGATIVE_CASH);
            ps.setString(4, cutoffDb);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String rule = rs.getString(2), eid = rs.getString(3);
                    out.computeIfAbsent(rule, k -> new LinkedHashMap<>())
                            .putIfAbsent(eid, new SkipFact(rs.getLong(1), rs.getString(4)));
                }
            }
        }
        return out;
    }

    private static Map<String, Set<Subject>> loadBatchSets(Connection c, String auditAttemptId, LocalDate T) throws SQLException {
        Map<String, Set<Subject>> out = new LinkedHashMap<>();
        for (String rule : RULES) {
            Set<Subject> set = new TreeSet<>(SUBJECT_ORDER);
            boolean tScoped = !ReconcileClassifier.NEGATIVE_CASH.equals(rule);
            String sql = "SELECT subject_type,subject_id FROM daily_audit_finding WHERE attempt_id=? " +
                    "AND rule_code=? AND rule_version='1.0'" + (tScoped ? " AND entity_date=?" : "");
            try (PreparedStatement ps = c.prepareStatement(sql)) {
                ps.setString(1, auditAttemptId); ps.setString(2, rule);
                if (tScoped) ps.setString(3, T.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) set.add(new Subject(rs.getString(1), rs.getString(2)));
                }
            }
            out.put(rule, set);
        }
        return out;
    }

    private static Map<String, Set<Subject>> loadStreamSets(Connection c, LocalDate T, String cutoffDb) throws SQLException {
        Map<String, Set<Subject>> out = new LinkedHashMap<>();
        for (String rule : RULES) {
            Set<Subject> set = new TreeSet<>(SUBJECT_ORDER);
            String sql;
            if (ReconcileClassifier.NEGATIVE_CASH.equals(rule)) {
                sql = "SELECT DISTINCT a.subject_type,a.subject_id FROM realtime_alert a " +
                        "WHERE a.rule_code=? AND a.rule_version='1.0' AND a.has_live_occurrence=1 " +
                        "AND EXISTS (SELECT 1 FROM alert_occurrence o WHERE o.alert_id=a.alert_id " +
                        " AND o.rule_code=? AND o.rule_version='1.0' AND o.is_replay=0 AND o.visible_at<=?)";
            } else {
                sql = "SELECT DISTINCT a.subject_type,a.subject_id FROM realtime_alert a " +
                        "JOIN alert_occurrence o ON o.alert_id=a.alert_id " +
                        "JOIN stream_event_record e ON e.event_id=o.event_id " +
                        "WHERE a.rule_code=? AND a.rule_version='1.0' AND a.has_live_occurrence=1 " +
                        "AND o.rule_code=? AND o.rule_version='1.0' AND o.is_replay=0 " +
                        "AND o.visible_at<=? AND e.trade_date=?";
            }
            try (PreparedStatement ps = c.prepareStatement(sql)) {
                ps.setString(1, rule); ps.setString(2, rule); ps.setString(3, cutoffDb);
                if (!ReconcileClassifier.NEGATIVE_CASH.equals(rule)) ps.setString(4, T.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) set.add(new Subject(rs.getString(1), rs.getString(2)));
                }
            }
            out.put(rule, set);
        }
        return out;
    }

    private static void loadOrderEvents(Connection c, String rule, LocalDate T, String cutoffDb,
                                        Map<String, Map<String, List<EventFact>>> liveOut,
                                        Map<String, Map<String, List<EventFact>>> replayOut) throws SQLException {
        boolean negative = ReconcileClassifier.NEGATIVE_CASH.equals(rule);
        String jsonKey = negative ? "accountId" : "fillId";
        String sql = "SELECT event_id,is_replay,visible_at, " +
                "JSON_UNQUOTE(JSON_EXTRACT(data_json, '$" + "." + jsonKey + "')) AS subject_key " +
                "FROM stream_event_record WHERE event_type='ORDER_FILLED' AND visible_at<=? " +
                (negative ? "" : "AND trade_date=? ") + "ORDER BY visible_at,event_id";
        Map<String, List<EventFact>> live = new LinkedHashMap<>();
        Map<String, List<EventFact>> replay = new LinkedHashMap<>();
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, cutoffDb);
            if (!negative) ps.setString(2, T.toString());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String subjectId = rs.getString(4);
                    if (subjectId == null || subjectId.isBlank()) continue;
                    String eventId = rs.getString(1);
                    int isReplay = rs.getInt(2);
                    LocalDateTime visible = B3Time.fromTimestamp(rs.getTimestamp(3));
                    EventFact fact = new EventFact(eventId, visible, isReplay == 1);
                    Map<String, List<EventFact>> dest = isReplay == 1 ? replay : live;
                    dest.computeIfAbsent(subjectId, k -> new ArrayList<>()).add(fact);
                }
            }
        }
        liveOut.put(rule, live); replayOut.put(rule, replay);
    }

    private static CurrentInfo currentInfo(Connection c, String rule, Subject s) throws SQLException {
        Map<String, Object> ev = new LinkedHashMap<>();
        if (ReconcileClassifier.BIG_AMOUNT.equals(rule)) {
            try (PreparedStatement ps = c.prepareStatement("SELECT amount FROM trade_fill WHERE fill_id=?")) {
                ps.setString(1, s.id());
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) { ev.put("fillFound", false); return new CurrentInfo(CurrentState.MISSING, ev); }
                    BigDecimal amount = rs.getBigDecimal(1);
                    ev.put("fillFound", true); ev.put("amount", amount == null ? null : amount.toPlainString());
                    if (amount != null && amount.compareTo(new BigDecimal("1000000")) < 0)
                        return new CurrentInfo(CurrentState.PREDICATE_FALSE, ev);
                    return new CurrentInfo(CurrentState.PREDICATE_TRUE, ev);
                }
            }
        }
        if (ReconcileClassifier.FILL_WITHOUT_VOUCHER.equals(rule)) {
            try (PreparedStatement ps = c.prepareStatement("SELECT 1 FROM trade_fill WHERE fill_id=?")) {
                ps.setString(1, s.id());
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) { ev.put("fillFound", false); return new CurrentInfo(CurrentState.MISSING, ev); }
                }
            }
            ev.put("fillFound", true);
            try (PreparedStatement ps = c.prepareStatement("SELECT 1 FROM trade_voucher_link WHERE fill_id=?")) {
                ps.setString(1, s.id());
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) { ev.put("linkFound", true); return new CurrentInfo(CurrentState.PREDICATE_FALSE, ev); }
                }
            }
            ev.put("linkFound", false);
            return new CurrentInfo(CurrentState.PREDICATE_TRUE, ev);
        }
        try (PreparedStatement ps = c.prepareStatement("SELECT cash_total FROM trade_account WHERE account_id=?")) {
            ps.setString(1, s.id());
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) { ev.put("accountFound", false); return new CurrentInfo(CurrentState.MISSING, ev); }
                BigDecimal cash = rs.getBigDecimal(1);
                ev.put("accountFound", true); ev.put("cashTotal", cash == null ? null : cash.toPlainString());
                if (cash != null && cash.signum() >= 0) return new CurrentInfo(CurrentState.PREDICATE_FALSE, ev);
                return new CurrentInfo(CurrentState.PREDICATE_TRUE, ev);
            }
        }
    }

    private static SkipFact firstSkip(List<EventFact> live, Map<String, SkipFact> skipMap) {
        for (EventFact e : live) { SkipFact s = skipMap.get(e.eventId()); if (s != null) return s; }
        return null;
    }

    private static List<String> eventIds(List<EventFact> events) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < events.size() && i < 50; i++) out.add(events.get(i).eventId());
        return out;
    }

    private static Map<String, Object> minimalMetrics(String errorCode) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("engineVersion", B3Constants.ENGINE_VERSION);
        m.put("reason", errorCode);
        return m;
    }

    private static void finishTerminal(B3Db.Settings db, B3RunLedger.AttemptContext ctx, String status,
                                       String errorCode, String errorMsg, LocalDateTime cutoff,
                                       String metricsJson) throws SQLException {
        try (Connection c = db.connect()) {
            c.setAutoCommit(false);
            try {
                B3RunLedger.finish(c, ctx, status, errorCode, errorMsg, null, cutoff, metricsJson);
                c.commit();
            } catch (SQLException e) {
                try { c.rollback(); } catch (SQLException ignored) {}
                throw e;
            }
        }
    }

    private static void insertSummaries(Connection c, B3RunLedger.AttemptContext ctx, LocalDate T,
                                        LocalDateTime cutoff, String auditAttemptId,
                                        List<SummaryRow> rows) throws SQLException {
        String sql = "INSERT INTO stream_batch_reconcile_summary(run_id,attempt_id,trade_date,observed_at," +
                "audit_attempt_id,rule_code,rule_version,batch_count,stream_count,both_count,batch_only_count," +
                "stream_only_count,explained_count,unexplained_count,overall_status) " +
                "VALUES(?,?,?,?,?,?,'1.0',?,?,?,?,?,?,?,?)";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            for (SummaryRow r : rows) {
                ps.setString(1, ctx.runId()); ps.setString(2, ctx.attemptId()); ps.setString(3, T.toString());
                ps.setString(4, B3Time.db(cutoff)); ps.setString(5, auditAttemptId); ps.setString(6, r.ruleCode());
                ps.setInt(7, r.batchCount()); ps.setInt(8, r.streamCount()); ps.setInt(9, r.bothCount());
                ps.setInt(10, r.batchOnlyCount()); ps.setInt(11, r.streamOnlyCount());
                ps.setInt(12, r.explainedCount()); ps.setInt(13, r.unexplainedCount());
                ps.setString(14, r.overallStatus());
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    private static void insertDiffs(Connection c, B3RunLedger.AttemptContext ctx, LocalDate T,
                                    LocalDateTime cutoff, List<DiffRow> rows) throws SQLException {
        if (rows.isEmpty()) return;
        String sql = "INSERT INTO stream_batch_reconcile_diff(run_id,attempt_id,trade_date,observed_at," +
                "rule_code,rule_version,subject_type,subject_id,diff_type,reason_code,explained," +
                "explanation,evidence_json) VALUES(?,?,?,?,?,'1.0',?,?,?,?,?,?,?)";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            for (DiffRow r : rows) {
                ps.setString(1, ctx.runId()); ps.setString(2, ctx.attemptId()); ps.setString(3, T.toString());
                ps.setString(4, B3Time.db(cutoff)); ps.setString(5, r.ruleCode());
                ps.setString(6, r.subject().type()); ps.setString(7, r.subject().id());
                ps.setString(8, r.diffType()); ps.setString(9, r.reasonCode());
                ps.setInt(10, r.explained() ? 1 : 0);
                ps.setString(11, B3RunLedger.trunc(r.explanation(), 1000));
                ps.setString(12, B3Json.write(r.evidence()));
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }
}
