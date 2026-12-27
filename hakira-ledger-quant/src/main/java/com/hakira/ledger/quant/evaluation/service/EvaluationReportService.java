package com.hakira.ledger.quant.evaluation.service;

import com.hakira.ledger.quant.evaluation.mapper.EvaluationRepository;
import com.hakira.ledger.quant.evaluation.model.EvaluationInputs;
import com.hakira.ledger.quant.evaluation.model.EvaluationPlan;
import com.hakira.ledger.quant.evaluation.model.EvaluationSample;
import com.hakira.ledger.quant.evaluation.model.SampleBuildResult;
import com.hakira.ledger.quant.evaluation.support.EvaluationSupport;
import com.hakira.ledger.quant.research.mapper.ResearchAuditRepository;
import com.hakira.ledger.quant.research.r2.support.R2CanonicalJson;
import com.hakira.ledger.quant.research.r2.support.R2WriteGuard;
import com.hakira.ledger.quant.research.support.ResearchSupport;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/** PHASE3-09 评估报告：同步生成（不可变快照）/ 幂等 / 查询 / 导出。 */
@Service
@RequiredArgsConstructor
public class EvaluationReportService {
    private final EvaluationRepository repo;
    private final EvaluationSampleBuilder sampleBuilder;
    private final EvaluationMetricsCalculator metricsCalculator;
    private final EvaluationVerdictResolver verdictResolver;
    private final EvaluationComparisonCalculator comparisonCalculator;
    private final R2WriteGuard writeGuard;
    private final ResearchAuditRepository audit;
    private final Clock clock;

    private static final Set<String> CONCLUSION_LEVELS = Set.of("EXPLORATORY", "FORMAL");
    private static final Set<String> SAMPLE_STATUS = Set.of("WINDOW_OPEN", "INSUFFICIENT_SAMPLE",
            "INSUFFICIENT_PRIMARY_METRIC", "STOPPED_BEFORE_THRESHOLD", "READY");
    private static final Set<String> VERDICTS = Set.of("CRITERIA_MET", "CRITERIA_NOT_MET", "STOPPED_BY_RULE", "INCONCLUSIVE");

    public static class ExportFile {
        public final String contentType;
        public final String filename;
        public final String content;
        public ExportFile(String contentType, String filename, String content) {
            this.contentType = contentType; this.filename = filename; this.content = content;
        }
    }

    private static class GenerateRequest {
        String experimentId; LocalDate asOfDate; String requestId;
    }

    private static class Computed {
        Map<String, Object> payload;
        String reportHash;
        String markdown;
        String sampleDigest;
        List<EvaluationSample> samples;
    }

    // ================= generate =================
    public Map<String, Object> generate(Map<String, Object> body, String operator) {
        String op = ResearchSupport.requireOperator(operator);
        GenerateRequest req = parseGenerateRequest(body);
        String requestHash = requestHash(req.experimentId, req.asOfDate);
        String[] computedHash = new String[1];
        try {
            return writeGuard.withNaturalKeyLock("ev", req.experimentId + "|" + req.asOfDate,
                    () -> doGenerate(req, requestHash, op, computedHash));
        } catch (DuplicateKeyException dke) {
            if (req.requestId != null) {
                Map<String, Object> ex = repo.findEvaluationByRequestId(req.requestId);
                if (ex != null) {
                    if (!requestHash.equals(EvaluationSupport.str(ex.get("request_hash")))) {
                        throw ResearchSupport.bad("REQUEST_ID_CONFLICT", req.requestId);
                    }
                    return withReused(toDetail(ex), true);
                }
            }
            if (computedHash[0] != null) {
                Map<String, Object> ex = repo.findEvaluationByExperimentAndHash(req.experimentId, computedHash[0]);
                if (ex != null) return withReused(toDetail(ex), true);
            }
            throw ResearchSupport.bad("EVALUATION_INVARIANT_VIOLATION", "duplicate report insert");
        }
    }

    private Map<String, Object> doGenerate(GenerateRequest req, String requestHash, String op, String[] computedHash) {
        if (req.requestId != null) {
            Map<String, Object> ex = repo.findEvaluationByRequestId(req.requestId);
            if (ex != null) {
                if (!requestHash.equals(EvaluationSupport.str(ex.get("request_hash")))) {
                    throw ResearchSupport.bad("REQUEST_ID_CONFLICT", req.requestId);
                }
                return withReused(toDetail(ex), true);
            }
        }
        Map<String, Object> exp = repo.findExperiment(req.experimentId);
        if (exp == null) throw ResearchSupport.bad("EXPERIMENT_NOT_FOUND", req.experimentId);
        if (!"REGISTERED".equals(EvaluationSupport.str(exp.get("status")))) {
            throw ResearchSupport.bad("EXPERIMENT_NOT_REGISTERED", req.experimentId);
        }
        EvaluationPlan plan = EvaluationPlan.from(exp);
        validateAsOf(plan, req.asOfDate);
        String reportId = "EV-" + ResearchSupport.compactDate(req.asOfDate) + "-" + EvaluationSupport.randomHex8();
        Computed c = compute(plan, req.asOfDate, reportId);
        computedHash[0] = c.reportHash;
        Map<String, Object> existing = repo.findEvaluationByExperimentAndHash(req.experimentId, c.reportHash);
        if (existing != null) return withReused(toDetail(existing), true);

        LocalDateTime now = LocalDateTime.now(clock);
        Map<String, Object> reportRow = buildReportRow(reportId, plan, req.asOfDate, c, op, now, req.requestId, requestHash);
        List<Map<String, Object>> sampleRows = buildSampleRows(reportId, c.samples);

        repo.insertReport(reportRow);
        repo.insertSamples(sampleRows);
        Map<String, Object> detail = detailFromPayload(reportId, c.payload, c.reportHash, c.markdown, op, now);
        String detailStr = "experimentId=" + plan.experimentId + "; asOfDate=" + req.asOfDate
                + "; conclusionLevel=" + detail.get("conclusionLevel") + "; sampleStatus=" + detail.get("sampleStatus")
                + "; sampleCount=" + detail.get("sampleCount") + "; formalSampleCount=" + detail.get("formalSampleCount")
                + "; reviewedCount=" + detail.get("reviewedCount") + "; reportHash=" + c.reportHash.substring(0, 12);
        audit.insertAudit("QUANT_EVALUATION_REPORT_CREATE", op, "EVALUATION_REPORT", reportId, detailStr);
        detail.put("reused", false);
        return detail;
    }

    private GenerateRequest parseGenerateRequest(Map<String, Object> body) {
        if (body == null) throw ResearchSupport.bad("INVALID_EVALUATION_REQUEST", "请求体必填");
        for (String k : body.keySet()) {
            if (!Set.of("experimentId", "asOfDate", "requestId").contains(k)) {
                throw ResearchSupport.bad("INVALID_EVALUATION_REQUEST", "未知字段: " + k);
            }
        }
        GenerateRequest r = new GenerateRequest();
        Object eid = body.get("experimentId");
        if (eid == null || String.valueOf(eid).trim().isEmpty()) {
            throw ResearchSupport.bad("INVALID_EVALUATION_REQUEST", "experimentId 必填");
        }
        r.experimentId = String.valueOf(eid).trim();
        if (r.experimentId.length() > 48) throw ResearchSupport.bad("INVALID_EVALUATION_REQUEST", "experimentId 过长");
        Object ad = body.get("asOfDate");
        if (ad == null || String.valueOf(ad).trim().isEmpty()) {
            throw ResearchSupport.bad("INVALID_AS_OF_DATE", "asOfDate 必填（yyyy-MM-dd）");
        }
        try { r.asOfDate = LocalDate.parse(String.valueOf(ad).trim()); }
        catch (Exception e) { throw ResearchSupport.bad("INVALID_AS_OF_DATE", "asOfDate 应为 yyyy-MM-dd"); }
        Object rid = body.get("requestId");
        if (rid != null) {
            String s = String.valueOf(rid).trim();
            if (!s.isEmpty()) {
                if (s.length() > 64) throw ResearchSupport.bad("INVALID_EVALUATION_REQUEST", "requestId 最长 64");
                r.requestId = s;
            }
        }
        return r;
    }

    private String requestHash(String experimentId, LocalDate asOfDate) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("experimentId", experimentId);
        m.put("asOfDate", asOfDate.toString());
        m.put("ruleVersion", EvaluationSupport.RULE_VERSION);
        return R2CanonicalJson.sha256(m);
    }

    private void validateAsOf(EvaluationPlan plan, LocalDate asOfDate) {
        if (asOfDate.isAfter(LocalDate.now(clock))) throw ResearchSupport.bad("AS_OF_IN_FUTURE", asOfDate.toString());
        Integer open = repo.calendarIsOpen(asOfDate);
        if (open == null || open != 1) throw ResearchSupport.bad("AS_OF_NOT_TRADING_DAY", asOfDate.toString());
        if (plan.registeredDate != null && asOfDate.isBefore(plan.registeredDate)) {
            throw ResearchSupport.bad("AS_OF_BEFORE_REGISTRATION", asOfDate.toString());
        }
        if (plan.windowStartDate != null && asOfDate.isBefore(plan.windowStartDate)) {
            throw ResearchSupport.bad("AS_OF_BEFORE_WINDOW_START", asOfDate.toString());
        }
        if (repo.nextTradingDay(asOfDate) == null) throw ResearchSupport.bad("CALENDAR_NOT_COVERED", asOfDate.toString());
    }

    private Computed compute(EvaluationPlan plan, LocalDate asOfDate, String reportId) {
        LocalDateTime asOfEnd = EvaluationSupport.asOfEnd(asOfDate);
        List<Map<String, Object>> linked = repo.listLinkedDecisions(plan.experimentId);
        List<String> ids = new ArrayList<>();
        for (Map<String, Object> x : linked) {
            String id = EvaluationSupport.str(x.get("decision_id"));
            if (id != null) ids.add(id);
        }
        EvaluationInputs in = new EvaluationInputs();
        in.decisions = linked;
        if (!ids.isEmpty()) {
            List<Map<String, Object>> snaps = repo.listSnapshots(ids);
            if (snaps != null) for (Map<String, Object> s : snaps) {
                String id = EvaluationSupport.str(s.get("decision_id"));
                if (id != null) in.snapshots.put(id, s);
            }
            in.orders = orEmpty(repo.listOrders(ids));
            in.fills = orEmpty(repo.listFills(ids));
            in.reviews = orEmpty(repo.listReviews(ids));
            in.audits = orEmpty(repo.listAudits(ids));
            in.decisionItems = orEmpty(repo.listDecisionItems(ids));
            List<String> orderIds = new ArrayList<>();
            for (Map<String, Object> o : in.orders) {
                String oid = EvaluationSupport.str(o.get("order_id"));
                if (oid != null) orderIds.add(oid);
            }
            Map<String, LocalDateTime> cancel = repo.listOrderCancelTimes(orderIds, asOfEnd);
            if (cancel != null) in.cancelledAtByOrder = cancel;
        }
        Map<LocalDate, LocalDateTime> ex = repo.listExecutedAtByTradeDate(asOfEnd);
        if (ex != null) in.executedAtByTradeDate = ex;
        List<String> universeCodes = repo.listUniverseCodes(plan.universeSnapshotId);
        if (universeCodes != null) in.universeCodes = universeCodes;

        Map<LocalDate, LocalDate> ntdCache = new HashMap<>();
        Function<LocalDate, LocalDate> ntd = d -> ntdCache.computeIfAbsent(d, repo::nextTradingDay);
        SampleBuildResult br = sampleBuilder.build(plan, asOfDate, in, ntd);
        List<EvaluationSample> samples = br.samples;

        boolean defaulted = plan.benchmark == null;
        String benchmarkCode, benchmarkMethodVersion;
        if (defaulted) { benchmarkCode = "IDX-000300"; benchmarkMethodVersion = "INDEX_CLOSE_V1"; }
        else {
            benchmarkCode = EvaluationSupport.str(plan.benchmark.get("benchmarkCode"));
            benchmarkMethodVersion = EvaluationSupport.str(plan.benchmark.get("methodVersion"));
        }
        Map<String, Object> bm = benchmarkCode == null ? null : repo.findBenchmark(benchmarkCode);
        boolean resolved = bm != null
                && "ACTIVE".equals(EvaluationSupport.str(bm.get("status")))
                && "INDEX".equals(EvaluationSupport.str(bm.get("benchmark_type")))
                && "INDEX_CLOSE_V1".equals(benchmarkMethodVersion)
                && "INDEX_CLOSE_V1".equals(EvaluationSupport.str(bm.get("method_version")))
                && EvaluationSupport.str(bm.get("index_code")) != null;
        String indexCode = resolved ? EvaluationSupport.str(bm.get("index_code")) : null;
        Map<LocalDate, BigDecimal> closes = new LinkedHashMap<>();
        if (resolved) {
            Set<LocalDate> dates = new LinkedHashSet<>();
            for (EvaluationSample s : samples) {
                if (!s.inMetric) continue;
                if (s.decisionDate != null) dates.add(s.decisionDate);
                if (s.reviewDate != null) dates.add(s.reviewDate);
            }
            if (!dates.isEmpty()) {
                Map<LocalDate, BigDecimal> got = repo.indexCloses(indexCode, dates);
                if (got != null) closes = got;
            }
        }
        EvaluationMetricsCalculator.BenchmarkApplyResult bres = metricsCalculator.applyBenchmark(samples, resolved, closes);
        Map<String, Object> metrics = metricsCalculator.compute(samples);
        Map<String, Object> counts = br.counts;
        @SuppressWarnings("unchecked") Map<String, Object> countsRule = (Map<String, Object>) br.countsBySource.get("RULE");
        @SuppressWarnings("unchecked") Map<String, Object> countsManual = (Map<String, Object>) br.countsBySource.get("MANUAL");
        boolean windowClosed = !asOfDate.isBefore(plan.effectiveWindowEnd);
        BigDecimal maxDD = (BigDecimal) metrics.get("maxDrawdown");
        Map<String, Object> stopping = verdictResolver.resolveStopping(plan, samples, maxDD, windowClosed);
        EvaluationVerdictResolver.Result vr = verdictResolver.resolve(plan, asOfDate, metrics, counts, stopping);

        Map<String, List<String>> itemCodes = new LinkedHashMap<>();
        for (Map<String, Object> it : in.decisionItems) {
            String did = EvaluationSupport.str(it.get("decision_id"));
            if (did == null) continue;
            itemCodes.computeIfAbsent(did, k -> new ArrayList<>()).add(EvaluationSupport.str(it.get("code")));
        }
        Map<String, Object> comparison = comparisonCalculator.compute(plan, asOfDate, samples, itemCodes,
                new HashSet<>(in.universeCodes), countsRule, countsManual);
        String sampleDigest = EvaluationReportHasher.sampleDigest(samples);

        List<Map<String, Object>> warnings = buildWarnings(plan, defaulted, resolved, bres, counts, br.warnings);
        List<String> limitations = buildLimitations(plan, resolved, counts);

        Map<String, Object> refs = new LinkedHashMap<>();
        refs.put("experimentId", plan.experimentId);
        refs.put("definitionHash", plan.definitionHash);
        refs.put("datasetVersionId", plan.datasetVersionId);
        refs.put("universeSnapshotId", plan.universeSnapshotId);
        refs.put("strategyVersionId", plan.strategyVersionId);
        refs.put("backtestRunId", plan.backtestRunId);
        refs.put("benchmarkCode", benchmarkCode);
        refs.put("benchmarkMethodVersion", benchmarkMethodVersion);
        refs.put("benchmarkIndexCode", indexCode);
        refs.put("universeSnapshotItemCount", in.universeCodes.size());

        Map<String, Object> experimentBlock = new LinkedHashMap<>();
        experimentBlock.put("experimentId", plan.experimentId);
        experimentBlock.put("experimentGroupId", plan.experimentGroupId);
        experimentBlock.put("versionNo", plan.versionNo);
        experimentBlock.put("title", plan.title);
        experimentBlock.put("hypothesis", plan.hypothesis);
        experimentBlock.put("falsificationCondition", plan.falsificationCondition);
        experimentBlock.put("primaryMetric", plan.primaryMetric);
        experimentBlock.put("successCriteria", successCriteria(plan));
        experimentBlock.put("minSamples", plan.minSamples);
        experimentBlock.put("sampleUnit", plan.sampleUnit);
        experimentBlock.put("windowStartDate", plan.windowStartDate == null ? null : plan.windowStartDate.toString());
        experimentBlock.put("windowEndDate", plan.windowEndDate == null ? null : plan.windowEndDate.toString());
        experimentBlock.put("effectiveWindowEnd", plan.effectiveWindowEnd == null ? null : plan.effectiveWindowEnd.toString());
        experimentBlock.put("exclusionRules", plan.exclusionRules);
        experimentBlock.put("stoppingRules", plan.stoppingRules);
        experimentBlock.put("benchmark", plan.benchmark);
        experimentBlock.put("registeredAt", EvaluationSupport.iso(plan.registeredAt));
        experimentBlock.put("registeredBy", plan.registeredBy);
        experimentBlock.put("definitionHash", plan.definitionHash);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("schemaVersion", EvaluationSupport.SCHEMA_VERSION);
        payload.put("ruleVersion", EvaluationSupport.RULE_VERSION);
        payload.put("experimentId", plan.experimentId);
        payload.put("experimentDefinitionHash", plan.definitionHash);
        payload.put("experiment", experimentBlock);
        payload.put("asOfDate", asOfDate.toString());
        payload.put("windowClosed", windowClosed);
        payload.put("conclusionLevel", vr.conclusionLevel);
        payload.put("sampleStatus", vr.sampleStatus);
        payload.put("verdict", vr.verdict);
        payload.put("verdictReason", vr.verdictReason);
        payload.put("blockingReasons", vr.blockingReasons);
        payload.put("primaryMetric", plan.primaryMetric);
        payload.put("successCriteria", successCriteria(plan));
        payload.put("minSamples", plan.minSamples);
        payload.put("primaryMetricValue", vr.primaryMetricValue);
        payload.put("primaryMetricN", vr.primaryMetricN);
        payload.put("counts", counts);
        payload.put("metrics", metrics);
        payload.put("comparison", comparison);
        payload.put("stopping", stopping);
        payload.put("warnings", warnings);
        payload.put("limitations", limitations);
        payload.put("refs", refs);
        payload.put("sampleDigest", sampleDigest);
        payload.put("disclaimer", EvaluationSupport.DISCLAIMER);

        Computed c = new Computed();
        c.payload = payload;
        c.samples = samples;
        c.sampleDigest = sampleDigest;
        c.reportHash = EvaluationReportHasher.reportHash(payload);
        c.markdown = EvaluationReportHasher.markdown(payload, reportId);
        return c;
    }

    private static List<Map<String, Object>> orEmpty(List<Map<String, Object>> l) {
        return l == null ? new ArrayList<>() : l;
    }

    private Map<String, Object> successCriteria(EvaluationPlan plan) {
        Map<String, Object> sc = new LinkedHashMap<>();
        sc.put("operator", plan.criteriaOperator);
        sc.put("threshold", plan.criteriaThresholdText);
        return sc;
    }

    private List<Map<String, Object>> buildWarnings(EvaluationPlan plan, boolean defaulted, boolean resolved,
                                                     EvaluationMetricsCalculator.BenchmarkApplyResult bres,
                                                     Map<String, Object> counts, List<Map<String, Object>> builderWarnings) {
        List<Map<String, Object>> out = new ArrayList<>();
        Set<String> codes = new HashSet<>();
        for (Map<String, Object> w : plan.experimentWarnings) {
            out.add(new LinkedHashMap<>(w));
            if (w.get("code") != null) codes.add(String.valueOf(w.get("code")));
        }
        if (plan.registeredDate != null && plan.windowEndDate != null && plan.registeredDate.isAfter(plan.windowEndDate)) {
            addWarn(out, codes, "WINDOW_ENDED_BEFORE_REGISTRATION", null);
        }
        if (plan.stopAfterDateTruncates()) {
            Map<String, Object> w = new LinkedHashMap<>(); w.put("code", "WINDOW_TRUNCATED_BY_STOP_AFTER_DATE");
            w.put("stopAfterDate", plan.stopAfterDate.toString());
            addWarnMap(out, codes, w);
        }
        if (defaulted) addWarn(out, codes, "BENCHMARK_DEFAULTED_000300", null);
        if (!resolved) addWarn(out, codes, "BENCHMARK_UNRESOLVED", null);
        if (bres != null && bres.missing > 0) addWarn(out, codes, "BENCHMARK_DATA_MISSING", bres.missing);
        if (bres != null && bres.diff > 0) addWarn(out, codes, "REVIEW_BENCHMARK_BASIS_DIFFERS", bres.diff);
        int nf = EvaluationSupport.intVal(counts.get("nonFormalCount"), 0);
        int exc = EvaluationSupport.intVal(counts.get("excludedCount"), 0);
        if (nf > 0) addWarn(out, codes, "NON_FORMAL_SAMPLES_PRESENT", nf);
        if (exc > 0) addWarn(out, codes, "EXCLUDED_SAMPLES_PRESENT", exc);
        if (builderWarnings != null) {
            for (Map<String, Object> w : builderWarnings) addWarnMap(out, codes, new LinkedHashMap<>(w));
        }
        return out;
    }

    private void addWarn(List<Map<String, Object>> out, Set<String> codes, String code, Integer count) {
        Map<String, Object> w = new LinkedHashMap<>(); w.put("code", code);
        if (count != null) w.put("count", count);
        addWarnMap(out, codes, w);
    }

    /** 同 code 已存在：不新增重复项，合并 count（相加）/detail|message（拼接，不覆盖原文）/其它缺失字段。 */
    private void addWarnMap(List<Map<String, Object>> out, Set<String> codes, Map<String, Object> w) {
        Object code = w.get("code");
        if (code != null) {
            for (Map<String, Object> ex : out) {
                if (code.equals(ex.get("code"))) {
                    for (Map.Entry<String, Object> e : w.entrySet()) {
                        if ("code".equals(e.getKey())) continue;
                        Object nv = e.getValue();
                        if (nv == null) continue;
                        Object ov = ex.get(e.getKey());
                        if ("count".equals(e.getKey()) && ov instanceof Number a && nv instanceof Number b) {
                            ex.put("count", a.longValue() + b.longValue());
                        } else if ("detail".equals(e.getKey()) || "message".equals(e.getKey())) {
                            if (ov == null || String.valueOf(ov).isBlank()) ex.put(e.getKey(), nv);
                            else if (!String.valueOf(ov).contains(String.valueOf(nv))) ex.put(e.getKey(), ov + "; " + nv);
                        } else if (ov == null) {
                            ex.put(e.getKey(), nv);
                        }
                    }
                    return;
                }
            }
        }
        out.add(new LinkedHashMap<>(w));
        if (code != null) codes.add(String.valueOf(code));
    }

    private List<String> buildLimitations(EvaluationPlan plan, boolean resolved, Map<String, Object> counts) {
        List<String> out = new ArrayList<>();
        LinkedHashSet<String> seen = new LinkedHashSet<>();
        for (String x : plan.experimentLimitations) if (seen.add(x)) out.add(x);
        for (String x : EvaluationSupport.BASE_LIMITATIONS) if (seen.add(x)) out.add(x);
        if (resolved && seen.add("BENCHMARK_INDEX_CLOSE_V1")) out.add("BENCHMARK_INDEX_CLOSE_V1");
        if (seen.add("MANUAL_OVERRIDE_ONLY_BY_REVIEW_AUDIT")) out.add("MANUAL_OVERRIDE_ONLY_BY_REVIEW_AUDIT");
        if (seen.add("COMPARISON_DESCRIPTIVE_ONLY")) out.add("COMPARISON_DESCRIPTIVE_ONLY");
        if (plan.stopAfterDateTruncates() && seen.add("STOP_AFTER_DATE_TRUNCATES_WINDOW")) out.add("STOP_AFTER_DATE_TRUNCATES_WINDOW");
        if (EvaluationSupport.intVal(counts.get("formalSampleCount"), 0) == 0 && seen.add("NO_VALID_FORWARD_SAMPLES")) out.add("NO_VALID_FORWARD_SAMPLES");
        return out;
    }

    private Map<String, Object> buildReportRow(String reportId, EvaluationPlan plan, LocalDate asOfDate, Computed c,
                                                String op, LocalDateTime now, String requestId, String requestHash) {
        Map<String, Object> p = c.payload;
        Map<String, Object> counts = cast(p.get("counts"));
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("report_id", reportId);
        row.put("experiment_id", plan.experimentId);
        row.put("experiment_definition_hash", plan.definitionHash);
        row.put("as_of_date", java.sql.Date.valueOf(asOfDate));
        row.put("schema_version", EvaluationSupport.SCHEMA_VERSION);
        row.put("rule_version", EvaluationSupport.RULE_VERSION);
        row.put("conclusion_level", p.get("conclusionLevel"));
        row.put("sample_status", p.get("sampleStatus"));
        row.put("verdict", p.get("verdict"));
        row.put("primary_metric", p.get("primaryMetric"));
        row.put("success_criteria_json", EvaluationSupport.toJson(p.get("successCriteria")));
        row.put("min_samples", p.get("minSamples"));
        row.put("primary_metric_value", p.get("primaryMetricValue"));
        row.put("primary_metric_n", p.get("primaryMetricN"));
        row.put("sample_count", EvaluationSupport.intVal(counts.get("sampleCount"), 0));
        row.put("formal_sample_count", EvaluationSupport.intVal(counts.get("formalSampleCount"), 0));
        row.put("reviewed_count", EvaluationSupport.intVal(counts.get("reviewedCount"), 0));
        row.put("blocking_reasons_json", EvaluationSupport.toJson(p.get("blockingReasons")));
        row.put("counts_json", EvaluationSupport.toJson(p.get("counts")));
        row.put("metrics_json", EvaluationSupport.toJson(p.get("metrics")));
        row.put("comparison_json", EvaluationSupport.toJson(p.get("comparison")));
        row.put("stopping_json", EvaluationSupport.toJson(p.get("stopping")));
        row.put("warnings_json", EvaluationSupport.toJson(p.get("warnings")));
        row.put("limitations_json", EvaluationSupport.toJson(p.get("limitations")));
        row.put("refs_json", EvaluationSupport.toJson(p.get("refs")));
        row.put("sample_digest", p.get("sampleDigest"));
        row.put("payload_json", EvaluationSupport.toJson(p));
        row.put("markdown", c.markdown);
        row.put("report_hash", c.reportHash);
        row.put("request_id", requestId);
        row.put("request_hash", requestHash);
        row.put("generated_by", op);
        row.put("generated_at", Timestamp.valueOf(now));
        return row;
    }

    private List<Map<String, Object>> buildSampleRows(String reportId, List<EvaluationSample> samples) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (EvaluationSample s : samples) {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("report_id", reportId);
            r.put("decision_id", s.decisionId);
            r.put("decision_date", java.sql.Date.valueOf(s.decisionDate));
            r.put("account_id", s.accountId);
            r.put("source", s.source);
            r.put("disposition", s.disposition);
            r.put("disposition_reason", s.dispositionReason);
            r.put("excluded", s.excluded ? 1 : 0);
            r.put("exclusion_reasons_json", EvaluationSupport.toJson(s.exclusionReasons));
            r.put("formal_eligible", s.formalEligible ? 1 : 0);
            r.put("formal_reasons_json", EvaluationSupport.toJson(s.formalReasons));
            r.put("in_formal_sample", s.inFormalSample ? 1 : 0);
            r.put("in_metric", s.inMetric ? 1 : 0);
            r.put("review_id", s.reviewId);
            r.put("review_date", s.reviewDate == null ? null : java.sql.Date.valueOf(s.reviewDate));
            r.put("net_return", s.netReturn);
            r.put("net_pnl", s.netPnl);
            r.put("benchmark_return", s.benchmarkReturn);
            r.put("excess_return", s.excessReturn);
            r.put("review_benchmark_return", s.reviewBenchmarkReturn);
            r.put("mae", s.mae);
            r.put("mfe", s.mfe);
            r.put("win", s.win == null ? null : (s.win ? 1 : 0));
            r.put("fees", s.fees);
            r.put("buy_amount", s.buyAmount);
            r.put("sell_amount", s.sellAmount);
            r.put("total_budget", s.totalBudget);
            r.put("pair_key", s.pairKey);
            r.put("detail_json", null);
            rows.add(r);
        }
        return rows;
    }

    private Map<String, Object> toDetail(Map<String, Object> row) {
        Map<String, Object> payload = EvaluationSupport.asMap(row.get("payload_json"));
        Map<String, Object> out = new LinkedHashMap<>(payload);
        out.put("reportId", EvaluationSupport.str(row.get("report_id")));
        out.put("reportHash", EvaluationSupport.str(row.get("report_hash")));
        out.put("generatedBy", EvaluationSupport.str(row.get("generated_by")));
        out.put("generatedAt", ResearchSupport.iso(row.get("generated_at")));
        out.put("markdown", EvaluationSupport.str(row.get("markdown")));
        return out;
    }

    private Map<String, Object> detailFromPayload(String reportId, Map<String, Object> payload, String reportHash,
                                                   String markdown, String op, LocalDateTime now) {
        Map<String, Object> out = new LinkedHashMap<>(payload);
        out.put("reportId", reportId);
        out.put("reportHash", reportHash);
        out.put("generatedBy", op);
        out.put("generatedAt", EvaluationSupport.iso(now));
        out.put("markdown", markdown);
        return out;
    }

    private Map<String, Object> withReused(Map<String, Object> detail, boolean reused) {
        Map<String, Object> copy = new LinkedHashMap<>(detail);
        copy.put("reused", reused);
        return copy;
    }

    // ================= read APIs =================
    public Map<String, Object> list(String experimentId, String conclusionLevel, String sampleStatus, String verdict,
                                    String asOfFrom, String asOfTo, Integer limit, Integer offset) {
        String expId = ResearchSupport.trimToNull(experimentId);
        String cl = ResearchSupport.trimToNull(conclusionLevel);
        String ss = ResearchSupport.trimToNull(sampleStatus);
        String vd = ResearchSupport.trimToNull(verdict);
        if (cl != null && !CONCLUSION_LEVELS.contains(cl)) throw ResearchSupport.bad("INVALID_EVALUATION_REQUEST", "conclusionLevel");
        if (ss != null && !SAMPLE_STATUS.contains(ss)) throw ResearchSupport.bad("INVALID_EVALUATION_REQUEST", "sampleStatus");
        if (vd != null && !VERDICTS.contains(vd)) throw ResearchSupport.bad("INVALID_EVALUATION_REQUEST", "verdict");
        LocalDate from = parseFilterDate(asOfFrom, "asOfFrom");
        LocalDate to = parseFilterDate(asOfTo, "asOfTo");
        int lim = ResearchSupport.parseLimit(limit, 20, 200);
        int off = ResearchSupport.parseOffset(offset);
        List<Map<String, Object>> rows = repo.listEvaluations(expId, cl, ss, vd, from, to, lim, off);
        long total = repo.countEvaluations(expId, cl, ss, vd, from, to);
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map<String, Object> r : rows) items.add(toSummary(r));
        Map<String, Object> page = new LinkedHashMap<>();
        page.put("items", items); page.put("total", total); page.put("limit", lim); page.put("offset", off);
        return page;
    }

    private LocalDate parseFilterDate(String s, String field) {
        if (s == null || s.isBlank()) return null;
        try { return LocalDate.parse(s.trim()); }
        catch (Exception e) { throw ResearchSupport.bad("INVALID_EVALUATION_REQUEST", field + " 日期非法"); }
    }

    private Map<String, Object> toSummary(Map<String, Object> r) {
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("reportId", EvaluationSupport.str(r.get("report_id")));
        o.put("experimentId", EvaluationSupport.str(r.get("experiment_id")));
        o.put("experimentTitle", EvaluationSupport.str(r.get("experiment_title")));
        o.put("asOfDate", ResearchSupport.dateStr(r.get("as_of_date")));
        o.put("conclusionLevel", EvaluationSupport.str(r.get("conclusion_level")));
        o.put("sampleStatus", EvaluationSupport.str(r.get("sample_status")));
        o.put("verdict", EvaluationSupport.str(r.get("verdict")));
        o.put("primaryMetric", EvaluationSupport.str(r.get("primary_metric")));
        o.put("primaryMetricValue", r.get("primary_metric_value"));
        o.put("primaryMetricN", EvaluationSupport.integer(r.get("primary_metric_n")));
        o.put("minSamples", EvaluationSupport.integer(r.get("min_samples")));
        o.put("sampleCount", EvaluationSupport.integer(r.get("sample_count")));
        o.put("formalSampleCount", EvaluationSupport.integer(r.get("formal_sample_count")));
        o.put("reviewedCount", EvaluationSupport.integer(r.get("reviewed_count")));
        o.put("reportHash", EvaluationSupport.str(r.get("report_hash")));
        o.put("generatedBy", EvaluationSupport.str(r.get("generated_by")));
        o.put("generatedAt", ResearchSupport.iso(r.get("generated_at")));
        return o;
    }

    public Map<String, Object> get(String reportId) {
        Map<String, Object> row = repo.findEvaluation(reportId);
        if (row == null) throw ResearchSupport.bad("EVALUATION_NOT_FOUND", reportId);
        return toDetail(row);
    }

    public Map<String, Object> samples(String reportId, String source, String disposition, Boolean excluded,
                                       Boolean formalEligible, Boolean inFormalSample, Boolean inMetric,
                                       Integer limit, Integer offset) {
        if (repo.findEvaluation(reportId) == null) throw ResearchSupport.bad("EVALUATION_NOT_FOUND", reportId);
        String src = ResearchSupport.trimToNull(source);
        String disp = ResearchSupport.trimToNull(disposition);
        if (src != null && !src.equals("RULE") && !src.equals("MANUAL")) {
            throw ResearchSupport.bad("INVALID_EVALUATION_REQUEST", "source");
        }
        if (disp != null && !Set.of("REVIEWED", "OPEN", "NO_TRADE", "CANCELLED").contains(disp)) {
            throw ResearchSupport.bad("INVALID_EVALUATION_REQUEST", "disposition");
        }
        int lim = ResearchSupport.parseLimit(limit, 50, 200);
        int off = ResearchSupport.parseOffset(offset);
        List<Map<String, Object>> rows = repo.listSamples(reportId, src, disp, excluded, formalEligible, inFormalSample,
                inMetric, lim, off);
        long total = repo.countSamples(reportId, src, disp, excluded, formalEligible, inFormalSample, inMetric);
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map<String, Object> r : rows) items.add(toSampleView(r));
        Map<String, Object> page = new LinkedHashMap<>();
        page.put("items", items); page.put("total", total); page.put("limit", lim); page.put("offset", off);
        return page;
    }

    private Map<String, Object> toSampleView(Map<String, Object> r) {
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("decisionId", EvaluationSupport.str(r.get("decision_id")));
        o.put("decisionDate", ResearchSupport.dateStr(r.get("decision_date")));
        o.put("accountId", EvaluationSupport.str(r.get("account_id")));
        o.put("source", EvaluationSupport.str(r.get("source")));
        o.put("disposition", EvaluationSupport.str(r.get("disposition")));
        o.put("dispositionReason", EvaluationSupport.str(r.get("disposition_reason")));
        o.put("excluded", EvaluationSupport.bool(r.get("excluded")));
        o.put("exclusionReasons", EvaluationSupport.stringList(r.get("exclusion_reasons_json")));
        o.put("formalEligible", EvaluationSupport.bool(r.get("formal_eligible")));
        o.put("formalReasons", EvaluationSupport.stringList(r.get("formal_reasons_json")));
        o.put("inFormalSample", EvaluationSupport.bool(r.get("in_formal_sample")));
        o.put("inMetric", EvaluationSupport.bool(r.get("in_metric")));
        o.put("reviewId", EvaluationSupport.str(r.get("review_id")));
        o.put("reviewDate", ResearchSupport.dateStr(r.get("review_date")));
        o.put("netReturn", r.get("net_return"));
        o.put("netPnl", r.get("net_pnl"));
        o.put("benchmarkReturn", r.get("benchmark_return"));
        o.put("excessReturn", r.get("excess_return"));
        o.put("reviewBenchmarkReturn", r.get("review_benchmark_return"));
        o.put("mae", r.get("mae"));
        o.put("mfe", r.get("mfe"));
        Object w = r.get("win");
        o.put("win", w == null ? null : EvaluationSupport.bool(w));
        o.put("fees", r.get("fees"));
        o.put("buyAmount", r.get("buy_amount"));
        o.put("sellAmount", r.get("sell_amount"));
        o.put("totalBudget", r.get("total_budget"));
        o.put("pairKey", EvaluationSupport.str(r.get("pair_key")));
        return o;
    }

    public ExportFile export(String reportId, String format) {
        Map<String, Object> row = repo.findEvaluation(reportId);
        if (row == null) throw ResearchSupport.bad("EVALUATION_NOT_FOUND", reportId);
        String fmt = format == null || format.isBlank() ? "markdown" : format.trim().toLowerCase();
        if (!fmt.equals("json") && !fmt.equals("markdown")) {
            throw ResearchSupport.bad("INVALID_EXPORT_FORMAT", format);
        }
        if (fmt.equals("markdown")) {
            String content = EvaluationSupport.str(row.get("markdown"));
            return new ExportFile("text/markdown; charset=UTF-8", "evaluation-" + reportId + ".md",
                    content == null ? "" : content);
        }
        Map<String, Object> payload = EvaluationSupport.asMap(row.get("payload_json"));
        return new ExportFile("application/json; charset=UTF-8", "evaluation-" + reportId + ".json",
                R2CanonicalJson.canonical(payload));
    }

    private Map<String, Object> cast(Object o) {
        if (o instanceof Map<?, ?> m) {
            Map<String, Object> out = new LinkedHashMap<>();
            for (Map.Entry<?, ?> e : m.entrySet()) out.put(String.valueOf(e.getKey()), e.getValue());
            return out;
        }
        return new LinkedHashMap<>();
    }
}
