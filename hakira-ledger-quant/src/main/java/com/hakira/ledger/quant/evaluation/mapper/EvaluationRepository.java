package com.hakira.ledger.quant.evaluation.mapper;

import com.hakira.ledger.quant.evaluation.support.EvaluationSupport;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** PHASE3-09 评估仓储：只读 3-06/3-07/3-08/行情表；只写 quant_evaluation_report / quant_evaluation_sample。 */
@Repository
@RequiredArgsConstructor
public class EvaluationRepository {
    private final JdbcTemplate jdbc;

    private static String in(int n) { return String.join(",", Collections.nCopies(n, "?")); }
    private static Object d(LocalDate v) { return v == null ? null : java.sql.Date.valueOf(v); }
    private static Object ts(LocalDateTime v) { return v == null ? null : java.sql.Timestamp.valueOf(v); }
    private static Map<String, Object> first(List<Map<String, Object>> l) { return l.isEmpty() ? null : l.get(0); }

    public Map<String, Object> findExperiment(String experimentId) {
        return first(jdbc.queryForList("SELECT * FROM quant_experiment WHERE experiment_id = ?", experimentId));
    }

    public List<Map<String, Object>> listLinkedDecisions(String experimentId) {
        return jdbc.queryForList("SELECT decision_id, account_id, source, decision_date, data_cutoff, status, backfill, " +
                "confirmed_at, cancelled_at, total_budget FROM quant_decision WHERE experiment_id = ? " +
                "ORDER BY decision_date ASC, decision_id ASC", experimentId);
    }

    public List<Map<String, Object>> listSnapshots(Collection<String> decisionIds) {
        if (decisionIds == null || decisionIds.isEmpty()) return new ArrayList<>();
        return jdbc.queryForList("SELECT decision_id, capture_stage, frozen_at FROM quant_decision_snapshot " +
                "WHERE decision_id IN (" + in(decisionIds.size()) + ")", decisionIds.toArray());
    }

    public List<Map<String, Object>> listOrders(Collection<String> decisionIds) {
        if (decisionIds == null || decisionIds.isEmpty()) return new ArrayList<>();
        return jdbc.queryForList("SELECT order_id, decision_id, account_id, code, side, order_type, tif, execution_policy, " +
                "signal_date, trade_date, create_time, updated_at, status, qty, filled_qty FROM trade_order " +
                "WHERE decision_id IN (" + in(decisionIds.size()) + ") ORDER BY decision_id ASC, order_id ASC", decisionIds.toArray());
    }

    public List<Map<String, Object>> listFills(Collection<String> decisionIds) {
        if (decisionIds == null || decisionIds.isEmpty()) return new ArrayList<>();
        return jdbc.queryForList("SELECT f.fill_id, f.order_id, o.decision_id, f.code, f.side, f.qty, f.amount, " +
                "f.commission, f.stamp_duty, f.transfer_fee, f.trade_date, f.trade_time FROM trade_fill f " +
                "JOIN trade_order o ON o.order_id = f.order_id WHERE o.decision_id IN (" + in(decisionIds.size()) + ")", decisionIds.toArray());
    }

    public List<Map<String, Object>> listReviews(Collection<String> decisionIds) {
        if (decisionIds == null || decisionIds.isEmpty()) return new ArrayList<>();
        return jdbc.queryForList("SELECT review_id, decision_id, review_date, buy_amount, sell_amount, fees, net_pnl, " +
                "net_return, benchmark_return, excess_return, mae, mfe, win FROM quant_decision_review " +
                "WHERE decision_id IN (" + in(decisionIds.size()) + ")", decisionIds.toArray());
    }

    public List<Map<String, Object>> listAudits(Collection<String> decisionIds) {
        if (decisionIds == null || decisionIds.isEmpty()) return new ArrayList<>();
        return jdbc.queryForList("SELECT decision_id, audit_no, process_verdict, created_at FROM quant_decision_review_audit " +
                "WHERE decision_id IN (" + in(decisionIds.size()) + ") ORDER BY decision_id ASC, audit_no ASC", decisionIds.toArray());
    }

    public List<Map<String, Object>> listDecisionItems(Collection<String> decisionIds) {
        if (decisionIds == null || decisionIds.isEmpty()) return new ArrayList<>();
        return jdbc.queryForList("SELECT decision_id, code FROM quant_decision_item WHERE decision_id IN (" +
                in(decisionIds.size()) + ")", decisionIds.toArray());
    }

    public List<String> listUniverseCodes(String universeSnapshotId) {
        if (universeSnapshotId == null) return new ArrayList<>();
        return jdbc.queryForList("SELECT code FROM quant_universe_snapshot_item WHERE universe_snapshot_id = ? ORDER BY code ASC",
                String.class, universeSnapshotId);
    }

    public Integer calendarIsOpen(LocalDate date) {
        List<Map<String, Object>> l = jdbc.queryForList("SELECT is_open FROM market_calendar WHERE trade_date = ?", d(date));
        if (l.isEmpty()) return null;
        return EvaluationSupport.integer(l.get(0).get("is_open"));
    }

    public LocalDate nextTradingDay(LocalDate date) {
        List<Map<String, Object>> l = jdbc.queryForList(
                "SELECT MIN(trade_date) AS next_date FROM market_calendar WHERE trade_date > ? AND is_open = 1", d(date));
        if (l.isEmpty()) return null;
        Object v = l.get(0).get("next_date");
        return v == null ? null : EvaluationSupport.date(v);
    }

    public Map<String, LocalDateTime> listOrderCancelTimes(Collection<String> orderIds, LocalDateTime asOfEnd) {
        Map<String, LocalDateTime> out = new LinkedHashMap<>();
        if (orderIds == null || orderIds.isEmpty()) return out;
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT entity_id AS order_id, MIN(occurred_at) AS cancel_at " +
                "FROM trade_ops_log WHERE entity_type = 'TRADE_ORDER' AND action = 'ORDER_CANCELLED' AND occurred_at <= ? " +
                "AND entity_id IN (" + in(orderIds.size()) + ") GROUP BY entity_id", appendFirst(ts(asOfEnd), orderIds));
        for (Map<String, Object> r : rows) {
            out.put(EvaluationSupport.str(r.get("order_id")), EvaluationSupport.dateTime(r.get("cancel_at")));
        }
        return out;
    }

    private static Object[] appendFirst(Object first, Collection<String> rest) {
        List<Object> args = new ArrayList<>(); args.add(first); args.addAll(rest);
        return args.toArray();
    }

    public Map<LocalDate, LocalDateTime> listExecutedAtByTradeDate(LocalDateTime asOfEnd) {
        Map<LocalDate, LocalDateTime> out = new LinkedHashMap<>();
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT entity_id AS trade_date, MIN(occurred_at) AS executed_at " +
                "FROM trade_ops_log WHERE entity_type = 'TRADE_ORDER' AND action = 'ORDER_EXECUTED' AND occurred_at <= ? " +
                "GROUP BY entity_id", ts(asOfEnd));
        for (Map<String, Object> r : rows) {
            LocalDate ld = EvaluationSupport.date(r.get("trade_date"));
            if (ld != null) out.put(ld, EvaluationSupport.dateTime(r.get("executed_at")));
        }
        return out;
    }

    public Map<String, Object> findBenchmark(String benchmarkCode) {
        if (benchmarkCode == null) return null;
        return first(jdbc.queryForList("SELECT benchmark_code, benchmark_type, index_code, method_version, status " +
                "FROM quant_benchmark WHERE benchmark_code = ?", benchmarkCode));
    }

    public Map<LocalDate, BigDecimal> indexCloses(String indexCode, Collection<LocalDate> dates) {
        Map<LocalDate, BigDecimal> out = new LinkedHashMap<>();
        if (indexCode == null || dates == null || dates.isEmpty()) return out;
        List<Object> args = new ArrayList<>(); args.add(indexCode);
        for (LocalDate x : dates) args.add(d(x));
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT trade_date, close FROM market_index_bar WHERE index_code = ? " +
                "AND trade_date IN (" + in(dates.size()) + ")", args.toArray());
        for (Map<String, Object> r : rows) {
            LocalDate ld = EvaluationSupport.date(r.get("trade_date"));
            if (ld != null) out.put(ld, EvaluationSupport.dec(r.get("close")));
        }
        return out;
    }

    // ================= quant_evaluation_report =================
    public Map<String, Object> findEvaluation(String reportId) {
        return first(jdbc.queryForList("SELECT * FROM quant_evaluation_report WHERE report_id = ?", reportId));
    }
    public Map<String, Object> findEvaluationByRequestId(String requestId) {
        return first(jdbc.queryForList("SELECT * FROM quant_evaluation_report WHERE request_id = ?", requestId));
    }
    public Map<String, Object> findEvaluationByExperimentAndHash(String experimentId, String reportHash) {
        return first(jdbc.queryForList("SELECT * FROM quant_evaluation_report WHERE experiment_id = ? AND report_hash = ? " +
                "ORDER BY generated_at ASC, report_id ASC LIMIT 1", experimentId, reportHash));
    }

    private static final String LIST_COLS = "r.report_id, r.experiment_id, e.title AS experiment_title, r.as_of_date, " +
            "r.conclusion_level, r.sample_status, r.verdict, r.primary_metric, r.primary_metric_value, r.primary_metric_n, " +
            "r.min_samples, r.sample_count, r.formal_sample_count, r.reviewed_count, r.report_hash, r.generated_by, r.generated_at";

    private String listWhere(String experimentId, String conclusionLevel, String sampleStatus, String verdict,
                             LocalDate asOfFrom, LocalDate asOfTo, List<Object> args) {
        StringBuilder w = new StringBuilder(" WHERE 1=1");
        if (experimentId != null) { w.append(" AND r.experiment_id = ?"); args.add(experimentId); }
        if (conclusionLevel != null) { w.append(" AND r.conclusion_level = ?"); args.add(conclusionLevel); }
        if (sampleStatus != null) { w.append(" AND r.sample_status = ?"); args.add(sampleStatus); }
        if (verdict != null) { w.append(" AND r.verdict = ?"); args.add(verdict); }
        if (asOfFrom != null) { w.append(" AND r.as_of_date >= ?"); args.add(d(asOfFrom)); }
        if (asOfTo != null) { w.append(" AND r.as_of_date <= ?"); args.add(d(asOfTo)); }
        return w.toString();
    }

    public List<Map<String, Object>> listEvaluations(String experimentId, String conclusionLevel, String sampleStatus,
                                                     String verdict, LocalDate asOfFrom, LocalDate asOfTo, int limit, int offset) {
        List<Object> args = new ArrayList<>();
        String where = listWhere(experimentId, conclusionLevel, sampleStatus, verdict, asOfFrom, asOfTo, args);
        String sql = "SELECT " + LIST_COLS + " FROM quant_evaluation_report r LEFT JOIN quant_experiment e " +
                "ON e.experiment_id = r.experiment_id" + where +
                " ORDER BY r.generated_at DESC, r.report_id DESC LIMIT ? OFFSET ?";
        args.add(limit); args.add(offset);
        return jdbc.queryForList(sql, args.toArray());
    }

    public long countEvaluations(String experimentId, String conclusionLevel, String sampleStatus, String verdict,
                                 LocalDate asOfFrom, LocalDate asOfTo) {
        List<Object> args = new ArrayList<>();
        String where = listWhere(experimentId, conclusionLevel, sampleStatus, verdict, asOfFrom, asOfTo, args);
        Long n = jdbc.queryForObject("SELECT COUNT(*) FROM quant_evaluation_report r" + where, Long.class, args.toArray());
        return n == null ? 0L : n;
    }

    private static final String SAMPLE_COLS = "decision_id, decision_date, account_id, source, disposition, " +
            "disposition_reason, excluded, exclusion_reasons_json, formal_eligible, formal_reasons_json, in_formal_sample, " +
            "in_metric, review_id, review_date, net_return, net_pnl, benchmark_return, excess_return, review_benchmark_return, " +
            "mae, mfe, win, fees, buy_amount, sell_amount, total_budget, pair_key";

    private String sampleWhere(String reportId, String source, String disposition, Boolean excluded, Boolean formalEligible,
                               Boolean inFormalSample, Boolean inMetric, List<Object> args) {
        StringBuilder w = new StringBuilder(" WHERE report_id = ?");
        args.add(reportId);
        if (source != null) { w.append(" AND source = ?"); args.add(source); }
        if (disposition != null) { w.append(" AND disposition = ?"); args.add(disposition); }
        if (excluded != null) w.append(" AND excluded = ").append(excluded ? 1 : 0);
        if (formalEligible != null) w.append(" AND formal_eligible = ").append(formalEligible ? 1 : 0);
        if (inFormalSample != null) w.append(" AND in_formal_sample = ").append(inFormalSample ? 1 : 0);
        if (inMetric != null) w.append(" AND in_metric = ").append(inMetric ? 1 : 0);
        return w.toString();
    }

    public List<Map<String, Object>> listSamples(String reportId, String source, String disposition, Boolean excluded,
                                                 Boolean formalEligible, Boolean inFormalSample, Boolean inMetric,
                                                 int limit, int offset) {
        List<Object> args = new ArrayList<>();
        String where = sampleWhere(reportId, source, disposition, excluded, formalEligible, inFormalSample, inMetric, args);
        args.add(limit); args.add(offset);
        return jdbc.queryForList("SELECT " + SAMPLE_COLS + " FROM quant_evaluation_sample" + where +
                " ORDER BY decision_date ASC, decision_id ASC LIMIT ? OFFSET ?", args.toArray());
    }

    public long countSamples(String reportId, String source, String disposition, Boolean excluded, Boolean formalEligible,
                             Boolean inFormalSample, Boolean inMetric) {
        List<Object> args = new ArrayList<>();
        String where = sampleWhere(reportId, source, disposition, excluded, formalEligible, inFormalSample, inMetric, args);
        Long n = jdbc.queryForObject("SELECT COUNT(*) FROM quant_evaluation_sample" + where, Long.class, args.toArray());
        return n == null ? 0L : n;
    }

    public int insertReport(Map<String, Object> row) {
        String sql = "INSERT INTO quant_evaluation_report (report_id, experiment_id, experiment_definition_hash, as_of_date, " +
                "schema_version, rule_version, conclusion_level, sample_status, verdict, primary_metric, success_criteria_json, " +
                "min_samples, primary_metric_value, primary_metric_n, sample_count, formal_sample_count, reviewed_count, " +
                "blocking_reasons_json, counts_json, metrics_json, comparison_json, stopping_json, warnings_json, " +
                "limitations_json, refs_json, sample_digest, payload_json, markdown, report_hash, request_id, request_hash, " +
                "generated_by, generated_at) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)";
        return jdbc.update(sql, new Object[]{
                row.get("report_id"), row.get("experiment_id"), row.get("experiment_definition_hash"), row.get("as_of_date"),
                row.get("schema_version"), row.get("rule_version"), row.get("conclusion_level"), row.get("sample_status"),
                row.get("verdict"), row.get("primary_metric"), row.get("success_criteria_json"), row.get("min_samples"),
                row.get("primary_metric_value"), row.get("primary_metric_n"), row.get("sample_count"),
                row.get("formal_sample_count"), row.get("reviewed_count"), row.get("blocking_reasons_json"),
                row.get("counts_json"), row.get("metrics_json"), row.get("comparison_json"), row.get("stopping_json"),
                row.get("warnings_json"), row.get("limitations_json"), row.get("refs_json"), row.get("sample_digest"),
                row.get("payload_json"), row.get("markdown"), row.get("report_hash"), row.get("request_id"),
                row.get("request_hash"), row.get("generated_by"), row.get("generated_at")});
    }

    public int insertSamples(List<Map<String, Object>> rows) {
        if (rows == null || rows.isEmpty()) return 0;
        String sql = "INSERT INTO quant_evaluation_sample (report_id, decision_id, decision_date, account_id, source, " +
                "disposition, disposition_reason, excluded, exclusion_reasons_json, formal_eligible, formal_reasons_json, " +
                "in_formal_sample, in_metric, review_id, review_date, net_return, net_pnl, benchmark_return, excess_return, " +
                "review_benchmark_return, mae, mfe, win, fees, buy_amount, sell_amount, total_budget, pair_key, detail_json) " +
                "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)";
        List<Object[]> args = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            args.add(new Object[]{r.get("report_id"), r.get("decision_id"), r.get("decision_date"), r.get("account_id"),
                    r.get("source"), r.get("disposition"), r.get("disposition_reason"), r.get("excluded"),
                    r.get("exclusion_reasons_json"), r.get("formal_eligible"), r.get("formal_reasons_json"),
                    r.get("in_formal_sample"), r.get("in_metric"), r.get("review_id"), r.get("review_date"),
                    r.get("net_return"), r.get("net_pnl"), r.get("benchmark_return"), r.get("excess_return"),
                    r.get("review_benchmark_return"), r.get("mae"), r.get("mfe"), r.get("win"), r.get("fees"),
                    r.get("buy_amount"), r.get("sell_amount"), r.get("total_budget"), r.get("pair_key"), r.get("detail_json")});
        }
        int[] res = jdbc.batchUpdate(sql, args);
        int n = 0; for (int x : res) n += x;
        return n;
    }
}
