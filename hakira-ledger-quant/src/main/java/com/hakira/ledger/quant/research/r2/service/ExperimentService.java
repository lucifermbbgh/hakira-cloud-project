package com.hakira.ledger.quant.research.r2.service;

import com.hakira.ledger.quant.research.mapper.ResearchAuditRepository;
import com.hakira.ledger.quant.research.r2.mapper.R2Repository;
import com.hakira.ledger.quant.research.r2.support.R2CanonicalJson;
import com.hakira.ledger.quant.research.r2.support.R2Req;
import com.hakira.ledger.quant.research.r2.support.R2Views;
import com.hakira.ledger.quant.research.r2.support.R2WriteGuard;
import com.hakira.ledger.quant.research.support.ResearchSupport;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** PHASE3-08 实验预登记：REGISTERED 不可变、definitionHash 复用、new-version group 锁、关联决策只读。 */
@Service
@RequiredArgsConstructor
public class ExperimentService {
    private static final String CODE = "INVALID_EXPERIMENT";
    private static final Set<String> PRIMARY_METRICS = Set.of("NET_RETURN", "EXCESS_RETURN", "MAX_DRAWDOWN", "WIN_RATE", "PROFIT_FACTOR");
    private static final Set<String> OPERATORS = Set.of(">=", ">", "<=", "<");
    private final R2Repository repo;
    private final R2GuardService guard;
    private final R2ReferenceService referenceService;
    private final ResearchAuditRepository audit;
    private final R2WriteGuard writeGuard;

    private record Draft(String title, String hypothesis, String falsification, LocalDate windowStart, LocalDate windowEnd,
                         String datasetId, String universeId, String strategyId, String backtestRunId,
                         Map<String, Object> benchmark, String primaryMetric, Map<String, Object> successCriteria,
                         int minSamples, String sampleUnit, Map<String, Object> exclusionRules,
                         Map<String, Object> stoppingRules, boolean autoConfirmAllowed, String requestId,
                         Map<String, Object> spec, String definitionHash, List<Map<String, Object>> warnings,
                         List<String> limitations) {}

    private Draft prepare(Map<String, Object> body) {
        R2Req.body(body, CODE);
        R2Req.onlyKeys(body, CODE, "title", "hypothesis", "falsificationCondition", "windowStartDate", "windowEndDate",
                "datasetVersionId", "universeSnapshotId", "strategyVersionId", "backtestRunId", "benchmark",
                "primaryMetric", "successCriteria", "minSamples", "sampleUnit", "exclusionRules", "stoppingRules",
                "autoConfirmAllowed", "requestId");
        String title = R2Req.reqStr(body, "title", CODE);
        if (title.length() > 200) throw ResearchSupport.bad(CODE, "title 最长 200");
        String hypothesis = R2Req.reqStr(body, "hypothesis", CODE);
        if (hypothesis.length() > 2000) throw ResearchSupport.bad(CODE, "hypothesis 最长 2000");
        String falsification = R2Req.reqStr(body, "falsificationCondition", CODE);
        if (falsification.length() > 2000) throw ResearchSupport.bad(CODE, "falsificationCondition 最长 2000");
        LocalDate windowStart = ResearchSupport.parseDate(R2Req.reqStr(body, "windowStartDate", "INVALID_DATE_RANGE"), "windowStartDate");
        LocalDate windowEnd = ResearchSupport.parseDate(R2Req.reqStr(body, "windowEndDate", "INVALID_DATE_RANGE"), "windowEndDate");
        if (windowStart.isAfter(windowEnd)) throw ResearchSupport.bad("INVALID_DATE_RANGE", "windowStartDate > windowEndDate");

        String datasetId = R2Req.reqStr(body, "datasetVersionId", CODE);
        String universeId = R2Req.reqStr(body, "universeSnapshotId", CODE);
        String strategyId = R2Req.reqStr(body, "strategyVersionId", CODE);
        Map<String, Object> ds = guard.requireDataset(datasetId);
        Map<String, Object> universe = guard.requireUniverse(universeId);
        if (!ResearchSupport.toLocalDate(ds.get("as_of_date")).equals(ResearchSupport.toLocalDate(universe.get("as_of_date")))) {
            throw ResearchSupport.bad("UNIVERSE_ASOF_MISMATCH", universeId);
        }
        Map<String, Object> strat = repo.findStrategy(strategyId);
        if (strat == null) throw ResearchSupport.bad("STRATEGY_VERSION_NOT_FOUND", strategyId);
        if (!"ACTIVE".equals(ResearchSupport.str(strat.get("status")))) throw ResearchSupport.bad("STRATEGY_VERSION_NOT_ACTIVE", strategyId);

        String backtestId = R2Req.optStr(body, "backtestRunId");
        Map<String, Object> backtestRow = null;
        if (backtestId != null) {
            backtestRow = repo.findBacktest(backtestId);
            if (backtestRow == null) throw ResearchSupport.bad("BACKTEST_NOT_FOUND", backtestId);
            if (!"SUCCESS".equals(ResearchSupport.str(backtestRow.get("status")))) throw ResearchSupport.bad("BACKTEST_NOT_SUCCESS", backtestId);
            if (!strategyId.equals(ResearchSupport.str(backtestRow.get("strategy_version_id")))
                    || !datasetId.equals(ResearchSupport.str(backtestRow.get("dataset_version_id")))
                    || !universeId.equals(ResearchSupport.str(backtestRow.get("universe_snapshot_id")))) {
                throw ResearchSupport.bad("INVALID_EXPERIMENT_REF", "backtest 与 strategy/dataset/universe 不一致");
            }
        }

        Map<String, Object> benchmark = referenceService.normalizeBenchmark(body.get("benchmark"), false);

        String primaryMetric = R2Req.reqStr(body, "primaryMetric", CODE);
        if (!PRIMARY_METRICS.contains(primaryMetric)) throw ResearchSupport.bad("UNSUPPORTED_PRIMARY_METRIC", primaryMetric);
        Map<String, Object> sc = R2Req.mapOrNull(body.get("successCriteria"));
        if (sc == null) throw ResearchSupport.bad("INVALID_SUCCESS_CRITERIA", "successCriteria 必填");
        R2Req.onlyKeys(sc, "INVALID_SUCCESS_CRITERIA", "operator", "threshold");
        String op = R2Req.reqStr(sc, "operator", "INVALID_SUCCESS_CRITERIA");
        if (!OPERATORS.contains(op)) throw ResearchSupport.bad("INVALID_SUCCESS_CRITERIA", "operator=" + op);
        BigDecimal threshold = R2Req.decOrNull(sc.get("threshold"));
        if (threshold == null || threshold.abs().compareTo(new BigDecimal("1000000000")) > 0) throw ResearchSupport.bad("INVALID_SUCCESS_CRITERIA", "threshold 非法");
        Map<String, Object> successCriteria = new LinkedHashMap<>();
        successCriteria.put("operator", op); successCriteria.put("threshold", R2CanonicalJson.decimal(threshold));

        int minSamples = R2Req.reqInt(body, "minSamples", CODE);
        if (minSamples < 20) throw ResearchSupport.bad("MIN_SAMPLES_BELOW_FLOOR", "minSamples 硬下限 20");
        if (minSamples > 10000) throw ResearchSupport.bad(CODE, "minSamples 最大 10000");
        String sampleUnit = R2Req.optStr(body, "sampleUnit");
        if (sampleUnit == null) sampleUnit = "DECISION_CYCLE";
        if (!"DECISION_CYCLE".equals(sampleUnit)) throw ResearchSupport.bad("UNSUPPORTED_SAMPLE_UNIT", sampleUnit);

        Map<String, Object> exclusionRules = new LinkedHashMap<>();
        Object exRaw = body.get("exclusionRules");
        if (exRaw != null) {
            Map<String, Object> ex = R2Req.mapOrNull(exRaw);
            for (String k : ex.keySet()) {
                if (!Set.of("excludeBackfill", "excludeCancelled", "excludeManualOverride").contains(k)) {
                    throw ResearchSupport.bad("UNSUPPORTED_EXCLUSION_RULE:" + k, k);
                }
                Object v = ex.get(k);
                if (v != null && !(v instanceof Boolean)) throw ResearchSupport.bad("UNSUPPORTED_EXCLUSION_RULE:" + k, k);
            }
            Boolean bf = ex.get("excludeBackfill") == null ? Boolean.TRUE : R2Req.optBool(ex, "excludeBackfill");
            Boolean ca = ex.get("excludeCancelled") == null ? Boolean.TRUE : R2Req.optBool(ex, "excludeCancelled");
            Boolean mo = ex.get("excludeManualOverride") == null ? Boolean.FALSE : R2Req.optBool(ex, "excludeManualOverride");
            exclusionRules.put("excludeBackfill", bf); exclusionRules.put("excludeCancelled", ca); exclusionRules.put("excludeManualOverride", mo);
        } else {
            exclusionRules.put("excludeBackfill", true); exclusionRules.put("excludeCancelled", true); exclusionRules.put("excludeManualOverride", false);
        }

        Map<String, Object> stoppingRules = new LinkedHashMap<>();
        Object stopRaw = body.get("stoppingRules");
        Object afterObj = null, ddObj = null, streakObj = null;
        if (stopRaw != null) {
            Map<String, Object> sr = R2Req.mapOrNull(stopRaw);
            for (String k : sr.keySet()) {
                if (!Set.of("stopAfterDate", "stopIfDrawdownExceeds", "stopIfLossStreak").contains(k)) {
                    throw ResearchSupport.bad("UNSUPPORTED_STOPPING_RULE:" + k, k);
                }
            }
            afterObj = sr.get("stopAfterDate"); ddObj = sr.get("stopIfDrawdownExceeds"); streakObj = sr.get("stopIfLossStreak");
        }
        String stopAfter = null;
        if (afterObj != null) {
            LocalDate ad = ResearchSupport.parseDate(String.valueOf(afterObj), "stopAfterDate");
            if (ad.isBefore(windowStart) || ad.isAfter(windowEnd)) throw ResearchSupport.bad("INVALID_STOPPING_RULE", "stopAfterDate 需在窗口内");
            stopAfter = ad.toString();
        }
        String stopDrawdown = null;
        if (ddObj != null) {
            BigDecimal dd = ResearchSupport.decVal(ddObj);
            if (dd == null || dd.signum() <= 0 || dd.compareTo(BigDecimal.ONE) >= 0) throw ResearchSupport.bad("INVALID_STOPPING_RULE", "stopIfDrawdownExceeds (0,1)");
            stopDrawdown = R2CanonicalJson.decimal(dd);
        }
        Integer stopStreak = null;
        if (streakObj != null) {
            Integer s = ResearchSupport.intVal(streakObj);
            if (s == null || s < 1 || s > 100) throw ResearchSupport.bad("INVALID_STOPPING_RULE", "stopIfLossStreak 1..100");
            stopStreak = s;
        }
        stoppingRules.put("stopAfterDate", stopAfter); stoppingRules.put("stopIfDrawdownExceeds", stopDrawdown);
        stoppingRules.put("stopIfLossStreak", stopStreak);

        Boolean aca = R2Req.optBool(body, "autoConfirmAllowed");
        boolean autoConfirmAllowed = aca != null && aca;
        String requestId = R2Req.optStr(body, "requestId");
        if (requestId != null && requestId.length() > 64) throw ResearchSupport.bad("INVALID_REQUEST_ID", "requestId 最长 64");

        R2GuardService.WindowSnapshot snapshot = guard.experimentSnapshot(universe, windowStart, backtestRow);
        List<Map<String, Object>> warnings = new ArrayList<>(snapshot.warnings());
        if (minSamples < 30) {
            Map<String, Object> w = new LinkedHashMap<>(); w.put("code", "MIN_SAMPLES_BELOW_RECOMMENDED");
            boolean present = warnings.stream().anyMatch(x -> "MIN_SAMPLES_BELOW_RECOMMENDED".equals(ResearchSupport.str(x.get("code"))));
            if (!present) warnings.add(w);
        }
        List<String> limitations = new ArrayList<>(snapshot.limitations());

        Map<String, Object> spec = new LinkedHashMap<>();
        spec.put("schemaVersion", "r2-experiment-v1");
        spec.put("title", title); spec.put("hypothesis", hypothesis); spec.put("falsificationCondition", falsification);
        spec.put("primaryMetric", primaryMetric); spec.put("successCriteria", successCriteria);
        spec.put("minSamples", minSamples); spec.put("sampleUnit", "DECISION_CYCLE");
        Map<String, Object> window = new LinkedHashMap<>(); window.put("startDate", windowStart.toString()); window.put("endDate", windowEnd.toString());
        spec.put("window", window);
        spec.put("datasetVersionId", datasetId); spec.put("universeSnapshotId", universeId); spec.put("strategyVersionId", strategyId);
        spec.put("backtestRunId", backtestId); spec.put("benchmark", benchmark);
        spec.put("exclusionRules", exclusionRules); spec.put("stoppingRules", stoppingRules);
        spec.put("autoConfirmAllowed", autoConfirmAllowed);
        String definitionHash = R2CanonicalJson.sha256(spec);
        return new Draft(title, hypothesis, falsification, windowStart, windowEnd, datasetId, universeId, strategyId,
                backtestId, benchmark, primaryMetric, successCriteria, minSamples, sampleUnit, exclusionRules, stoppingRules,
                autoConfirmAllowed, requestId, spec, definitionHash, warnings, limitations);
    }

    public Map<String, Object> create(Map<String, Object> body, String operator) {
        Draft d = prepare(body);
        Map<String, Object> reqCanon = new LinkedHashMap<>(); reqCanon.put("spec", d.spec());
        String requestHash = R2CanonicalJson.sha256(reqCanon);
        try {
        return writeGuard.withNaturalKeyLock("ex", d.definitionHash(), () -> {
            if (d.requestId() != null) {
                Map<String, Object> ex = repo.findExperimentByRequestId(d.requestId());
                if (ex != null) {
                    if (!requestHash.equals(ResearchSupport.str(ex.get("request_hash")))) throw ResearchSupport.bad("REQUEST_ID_CONFLICT", d.requestId());
                    Map<String, Object> v = detail(ex); v.put("reused", true);
                    audit.insertAudit("QUANT_EXPERIMENT_REGISTER", operator, "EXPERIMENT", String.valueOf(ex.get("experiment_id")), "reused=true requestId=" + d.requestId());
                    return v;
                }
            }
            Map<String, Object> existing = repo.findExperimentByDefinitionHash(d.definitionHash());
            if (existing != null) {
                Map<String, Object> v = detail(existing); v.put("reused", true);
                audit.insertAudit("QUANT_EXPERIMENT_REGISTER", operator, "EXPERIMENT", String.valueOf(existing.get("experiment_id")), "reused=true definitionHash=" + d.definitionHash().substring(0, 12));
                return v;
            }
            String id = "EXP-" + R2Req.todayCompact() + "-" + ResearchSupport.randomHex12().substring(0, 8);
            Map<String, Object> row = experimentRow(id, id, 1, null, d, operator, requestHash);
            repo.insertExperiment(row);
            audit.insertAudit("QUANT_EXPERIMENT_REGISTER", operator, "EXPERIMENT", id,
                    "experimentId=" + id + " definitionHash=" + d.definitionHash().substring(0, 12));
            Map<String, Object> v = detail(repo.findExperiment(id)); v.put("reused", false); return v;
        });
        } catch (DuplicateKeyException e) {
            if (d.requestId() != null) {
                Map<String, Object> ex = repo.findExperimentByRequestId(d.requestId());
                if (ex != null) {
                    if (!requestHash.equals(ResearchSupport.str(ex.get("request_hash")))) throw ResearchSupport.bad("REQUEST_ID_CONFLICT", d.requestId());
                    Map<String, Object> v = detail(ex); v.put("reused", true); return v;
                }
            }
            Map<String, Object> byHash = repo.findExperimentByDefinitionHash(d.definitionHash());
            if (byHash != null) { Map<String, Object> v = detail(byHash); v.put("reused", true); return v; }
            throw e;
        }
    }

    private Map<String, Object> experimentRow(String id, String group, int versionNo, String previousId, Draft d,
                                              String operator, String requestHash) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("experiment_id", id); row.put("experiment_group_id", group); row.put("version_no", versionNo);
        if (previousId != null) row.put("previous_experiment_id", previousId);
        row.put("status", "REGISTERED"); row.put("schema_version", "r2-experiment-v1");
        row.put("title", d.title()); row.put("hypothesis", d.hypothesis()); row.put("falsification_condition", d.falsification());
        row.put("primary_metric", d.primaryMetric()); row.put("success_criteria_json", R2CanonicalJson.canonical(d.successCriteria()));
        row.put("min_samples", d.minSamples()); row.put("sample_unit", "DECISION_CYCLE");
        row.put("window_start_date", java.sql.Date.valueOf(d.windowStart())); row.put("window_end_date", java.sql.Date.valueOf(d.windowEnd()));
        row.put("dataset_version_id", d.datasetId()); row.put("universe_snapshot_id", d.universeId());
        row.put("strategy_version_id", d.strategyId()); if (d.backtestRunId() != null) row.put("backtest_run_id", d.backtestRunId());
        if (d.benchmark() != null) row.put("benchmark_json", R2CanonicalJson.canonical(d.benchmark()));
        row.put("warnings_json", R2CanonicalJson.canonical(d.warnings()));
        row.put("limitations_json", R2CanonicalJson.canonical(d.limitations()));
        row.put("spec_json", R2CanonicalJson.canonical(d.spec()));
        row.put("definition_hash", d.definitionHash());
        row.put("registered_by", operator); row.put("registered_at", java.sql.Timestamp.valueOf(ResearchSupport.nowShanghai()));
        if (d.requestId() != null) { row.put("request_id", d.requestId()); row.put("request_hash", requestHash); }
        return row;
    }

    public Map<String, Object> newVersion(String oldId, Map<String, Object> body, String operator) {
        Map<String, Object> old = repo.findExperiment(oldId);
        if (old == null) throw ResearchSupport.bad("EXPERIMENT_NOT_FOUND", oldId);
        String group = ResearchSupport.str(old.get("experiment_group_id"));
        Draft d = prepare(body);
        Map<String, Object> reqCanon = new LinkedHashMap<>();
        reqCanon.put("previousExperimentId", oldId); reqCanon.put("spec", d.spec());
        String requestHash = R2CanonicalJson.sha256(reqCanon);
        for (int attempt = 1; attempt <= 2; attempt++) {
            try {
                return writeGuard.withNaturalKeyLock("exg", group, () -> {
                    if (repo.findExperimentByGroupAndHash(group, d.definitionHash()) != null) {
                        throw ResearchSupport.bad("IDENTICAL_EXPERIMENT_DEFINITION", "同 group 已存在相同定义");
                    }
                    if (d.requestId() != null) {
                        Map<String, Object> ex = repo.findExperimentByRequestId(d.requestId());
                        if (ex != null) {
                            if (!requestHash.equals(ResearchSupport.str(ex.get("request_hash")))) throw ResearchSupport.bad("REQUEST_ID_CONFLICT", d.requestId());
                            Map<String, Object> v = detail(ex); v.put("reused", true); return v;
                        }
                    }
                    int next = repo.maxExperimentVersion(group) + 1;
                    String id = "EXP-" + R2Req.todayCompact() + "-" + ResearchSupport.randomHex12().substring(0, 8);
                    Map<String, Object> row = experimentRow(id, group, next, oldId, d, operator, requestHash);
                    repo.insertExperiment(row);
                    audit.insertAudit("QUANT_EXPERIMENT_NEW_VERSION", operator, "EXPERIMENT", id,
                            "new=" + id + " old=" + oldId + " group=" + group + " version=" + next);
                    Map<String, Object> v = detail(repo.findExperiment(id)); v.put("reused", false); return v;
                });
            } catch (DuplicateKeyException e) {
                if (attempt == 2) throw ResearchSupport.bad("EXPERIMENT_VERSION_CONFLICT", group);
            }
        }
        throw ResearchSupport.bad("EXPERIMENT_VERSION_CONFLICT", group);
    }

    public Map<String, Object> get(String experimentId) {
        Map<String, Object> row = repo.findExperiment(experimentId);
        if (row == null) throw ResearchSupport.bad("EXPERIMENT_NOT_FOUND", experimentId);
        return detail(row);
    }

    public Map<String, Object> list(String status, String strategyVersionId, String datasetVersionId, String primaryMetric,
                                    Integer limit, Integer offset) {
        int lim = ResearchSupport.parseLimit(limit, 20, 200);
        int off = ResearchSupport.parseOffset(offset);
        List<Map<String, Object>> rows = repo.listExperiments(ResearchSupport.trimToNull(status),
                ResearchSupport.trimToNull(strategyVersionId), ResearchSupport.trimToNull(datasetVersionId),
                ResearchSupport.trimToNull(primaryMetric), lim, off);
        long total = repo.countExperiments(ResearchSupport.trimToNull(status), ResearchSupport.trimToNull(strategyVersionId),
                ResearchSupport.trimToNull(datasetVersionId), ResearchSupport.trimToNull(primaryMetric));
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map<String, Object> r : rows) items.add(detail(r));
        return R2Views.page(items, total, lim, off);
    }

    public Map<String, Object> decisions(String experimentId, Integer limit, Integer offset) {
        if (repo.findExperiment(experimentId) == null) throw ResearchSupport.bad("EXPERIMENT_NOT_FOUND", experimentId);
        int lim = ResearchSupport.parseLimit(limit, 20, 200);
        int off = ResearchSupport.parseOffset(offset);
        List<Map<String, Object>> rows = repo.experimentDecisions(experimentId, lim, off);
        long total = repo.countExperimentDecisions(experimentId);
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("decisionId", R2Views.str(r.get("decision_id")));
            o.put("decisionDate", R2Views.date(r.get("decision_date")));
            o.put("source", R2Views.str(r.get("source")));
            o.put("ruleId", R2Views.str(r.get("rule_id")));
            o.put("runId", R2Views.str(r.get("run_id")));
            o.put("status", R2Views.str(r.get("status")));
            o.put("totalBudget", R2Views.plain(r.get("total_budget")));
            o.put("createdAt", R2Views.iso(r.get("created_at")));
            items.add(o);
        }
        return R2Views.page(items, total, lim, off);
    }

    public Map<String, Object> detail(Map<String, Object> row) {
        int linked = (int) repo.countExperimentDecisions(ResearchSupport.str(row.get("experiment_id")));
        return R2Views.experiment(row, linked);
    }
}
