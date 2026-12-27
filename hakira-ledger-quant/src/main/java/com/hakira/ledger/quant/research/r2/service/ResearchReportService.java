package com.hakira.ledger.quant.research.r2.service;

import com.hakira.ledger.quant.research.mapper.ResearchAuditRepository;
import com.hakira.ledger.quant.research.mapper.ResearchDatasetRepository;
import com.hakira.ledger.quant.research.r2.mapper.R2Repository;
import com.hakira.ledger.quant.research.r2.support.R2CanonicalJson;
import com.hakira.ledger.quant.research.r2.support.R2Req;
import com.hakira.ledger.quant.research.r2.support.R2Views;
import com.hakira.ledger.quant.research.r2.support.R2WriteGuard;
import com.hakira.ledger.quant.research.support.ResearchSupport;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** PHASE3-08 ResearchReport：不可变事实报告快照（FACTOR_VALIDATION/FACTOR_CORRELATION/BACKTEST/EXPERIMENT_REGISTRATION）。 */
@Service
@RequiredArgsConstructor
public class ResearchReportService {
    private static final String CODE = "REPORT_TYPE_INVALID";
    private static final String DISCLAIMER = "本报告是历史研究的事实描述，不构成投资建议，也不构成任何有效性结论；正式评估按预登记与 PHASE3-09 评估口径。";
    private final R2Repository repo;
    private final ResearchDatasetRepository datasetRepo;
    private final ResearchAuditRepository audit;
    private final R2WriteGuard writeGuard;

    public Map<String, Object> create(Map<String, Object> body, String operator) {
        R2Req.body(body, CODE);
        R2Req.onlyKeys(body, CODE, "reportType", "refId");
        String reportType = R2Req.reqStr(body, "reportType", CODE);
        String refId = R2Req.reqStr(body, "refId", CODE);
        if (!List.of("FACTOR_VALIDATION", "FACTOR_CORRELATION", "BACKTEST", "EXPERIMENT_REGISTRATION").contains(reportType)) {
            throw ResearchSupport.bad("REPORT_TYPE_INVALID", reportType);
        }
        Map<String, Object> built = build(reportType, refId);
        @SuppressWarnings("unchecked") Map<String, Object> payload = (Map<String, Object>) built.get("payload");
        String title = String.valueOf(built.get("title"));
        String reportHash = R2CanonicalJson.sha256(payload);
        Map<String, Object> existing = repo.findReportByRefHash(reportType, refId, reportHash);
        if (existing != null) { Map<String, Object> v = reportDetail(existing); v.put("reused", true); return v; }
        String markdown = markdown(payload);
        String id = "RPT-" + R2Req.todayCompact() + "-" + ResearchSupport.randomHex12().substring(0, 8);
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("report_id", id); row.put("report_type", reportType); row.put("ref_id", refId); row.put("title", title);
        row.put("schema_version", "r2-report-v1"); row.put("payload_json", R2CanonicalJson.canonical(payload));
        row.put("markdown", markdown); row.put("report_hash", reportHash);
        row.put("limitations_json", R2CanonicalJson.canonical(payload.get("limitations")));
        row.put("generated_by", operator); row.put("generated_at", java.sql.Timestamp.valueOf(ResearchSupport.nowShanghai()));
        try {
            writeGuard.inTransaction(() -> {
                repo.insertReport(row);
                audit.insertAudit("QUANT_REPORT_CREATE", operator, "RESEARCH_REPORT", id,
                        "reportId=" + id + " type=" + reportType + " ref=" + refId + " hash=" + reportHash.substring(0, 12));
                return null;
            });
        } catch (DuplicateKeyException e) {
            Map<String, Object> again = repo.findReportByRefHash(reportType, refId, reportHash);
            if (again == null) throw e;
            Map<String, Object> v = reportDetail(again); v.put("reused", true); return v;
        }
        Map<String, Object> v = reportDetail(repo.findReport(id)); v.put("reused", false); return v;
    }

    private Map<String, Object> build(String reportType, String refId) {
        switch (reportType) {
            case "FACTOR_VALIDATION": return buildValidation(refId);
            case "FACTOR_CORRELATION": return buildCorrelation(refId);
            case "BACKTEST": return buildBacktest(refId);
            case "EXPERIMENT_REGISTRATION": return buildExperiment(refId);
            default: throw ResearchSupport.bad("REPORT_TYPE_INVALID", reportType);
        }
    }

    private String dataAsOf(String datasetVersionId) {
        if (datasetVersionId == null) return null;
        Map<String, Object> ds = datasetRepo.findVersion(datasetVersionId);
        return ds == null ? null : ResearchSupport.dateStr(ds.get("as_of_date"));
    }

    private static String text(Object v) {
        if (v == null) return "null";
        if (v instanceof java.math.BigDecimal bd) return R2CanonicalJson.decimal(bd);
        if (v instanceof String s) return s;
        if (v instanceof Number || v instanceof Boolean) return String.valueOf(v);
        return R2CanonicalJson.canonical(v);
    }

    private static Map<String, Object> item(String label, Object value) {
        Map<String, Object> i = new LinkedHashMap<>(); i.put("label", label); i.put("value", text(value)); return i;
    }

    private static Map<String, Object> section(String key, String title, List<Map<String, Object>> items) {
        Map<String, Object> s = new LinkedHashMap<>(); s.put("key", key); s.put("title", title); s.put("items", items); return s;
    }

    private Map<String, Object> base(String reportType, String refId, String title, String dataAsOf,
                                     List<String> summary, List<Map<String, Object>> sections, Object metrics,
                                     Map<String, Object> refs, List<String> limitations, List<Map<String, Object>> warnings) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("schemaVersion", "r2-report-v1"); p.put("reportType", reportType); p.put("refId", refId);
        p.put("title", title); p.put("dataAsOf", dataAsOf); p.put("summary", summary); p.put("sections", sections);
        p.put("metrics", metrics); p.put("refs", refs); p.put("limitations", limitations); p.put("warnings", warnings);
        p.put("disclaimer", DISCLAIMER);
        Map<String, Object> conclusion = new LinkedHashMap<>(); conclusion.put("level", "DESCRIPTIVE_ONLY"); conclusion.put("verdict", null);
        p.put("conclusion", conclusion); p.put("evaluationStatus", "NOT_EVALUATED");
        return p;
    }

    private static String add(String v, List<String> list) { if (v != null && !list.contains(v)) list.add(v); return v; }

    private Map<String, Object> buildValidation(String refId) {
        Map<String, Object> r = repo.findValidation(refId);
        if (r == null) throw ResearchSupport.bad("REPORT_REF_NOT_FOUND", refId);
        if (!"SUCCESS".equals(ResearchSupport.str(r.get("status")))) throw ResearchSupport.bad("REPORT_REF_NOT_READY", refId);
        Map<String, Object> v = R2Views.validation(r);
        List<Map<String, Object>> hs = new ArrayList<>();
        for (Map<String, Object> h : repo.validationHorizons(refId)) hs.add(R2Views.horizonSummary(h));
        v.put("horizonSummaries", hs);
        String title = "因子验证研究报告 · " + v.get("metricCode") + "@" + v.get("metricVersion") + " · " + refId;
        String dataAsOf = dataAsOf(ResearchSupport.str(r.get("dataset_version_id")));
        List<String> limitations = new ArrayList<>(ResearchSupport.stringList(r.get("limitations_json")));
        add("FACTOR_VALIDATION_DESCRIPTIVE_ONLY", limitations);
        List<Map<String, Object>> warnings = R2GuardService.warningList(r.get("warnings_json"));
        Map<String, Object> refs = new LinkedHashMap<>();
        refs.put("panelId", v.get("panelId")); refs.put("metricCode", v.get("metricCode")); refs.put("metricVersion", v.get("metricVersion"));
        refs.put("definitionHash", v.get("definitionHash")); refs.put("datasetVersionId", v.get("datasetVersionId"));
        refs.put("universeSnapshotId", v.get("universeSnapshotId"));
        Map<String, Object> metrics = new LinkedHashMap<>();
        metrics.put("sampleStatus", v.get("sampleStatus")); metrics.put("horizons", v.get("horizons"));
        metrics.put("horizonSummaries", hs); metrics.put("quantileCount", v.get("quantileCount"));
        metrics.put("minObs", v.get("minObs")); metrics.put("minDates", v.get("minDates"));
        List<String> summary = new ArrayList<>();
        summary.add("因子验证（历史描述）；sampleStatus=" + v.get("sampleStatus"));
        summary.add("样本日期 " + v.get("dateFrom") + "～" + v.get("dateTo") + "；horizons=" + v.get("horizons"));
        List<Map<String, Object>> sections = new ArrayList<>();
        sections.add(section("QUESTION", "问题与假设", List.of(item("研究类型", "因子验证（历史描述）"))));
        sections.add(section("DATA", "数据与口径", List.of(item("panelId", v.get("panelId")), item("datasetVersionId", v.get("datasetVersionId")),
                item("universeSnapshotId", v.get("universeSnapshotId")), item("dateFrom", v.get("dateFrom")), item("dateTo", v.get("dateTo")))));
        sections.add(section("METHOD", "方法与参数", List.of(item("forwardReturnMethod", v.get("forwardReturnMethod")),
                item("quantileCount", v.get("quantileCount")), item("minObs", v.get("minObs")), item("minDates", v.get("minDates")))));
        sections.add(section("RESULTS", "结果", List.of(item("sampleStatus", v.get("sampleStatus")), item("horizonCount", hs.size()),
                item("warningCount", warnings.size()))));
        List<Map<String, Object>> limItems = new ArrayList<>(); for (String s : limitations) limItems.add(item("limitation", s));
        sections.add(section("LIMITATIONS", "限制与未验证", limItems));
        sections.add(section("REPRODUCE", "复现", List.of(item("inputChecksum", v.get("inputChecksum")), item("resultHash", v.get("resultHash")),
                item("reproduceOf", v.get("reproduceOf")))));
        Map<String, Object> payload = base("FACTOR_VALIDATION", refId, title, dataAsOf, summary, sections, metrics, refs, limitations, warnings);
        Map<String, Object> out = new LinkedHashMap<>(); out.put("payload", payload); out.put("title", title); return out;
    }

    private Map<String, Object> buildCorrelation(String refId) {
        Map<String, Object> r = repo.findCorrelation(refId);
        if (r == null) throw ResearchSupport.bad("REPORT_REF_NOT_FOUND", refId);
        if (!"SUCCESS".equals(ResearchSupport.str(r.get("status")))) throw ResearchSupport.bad("REPORT_REF_NOT_READY", refId);
        Map<String, Object> v = R2Views.correlation(r);
        String title = "因子相关性研究报告 · " + refId;
        String dataAsOf = dataAsOf(ResearchSupport.str(r.get("dataset_version_id")));
        List<String> limitations = new ArrayList<>(ResearchSupport.stringList(r.get("limitations_json")));
        List<Map<String, Object>> warnings = R2GuardService.warningList(r.get("warnings_json"));
        Map<String, Object> refs = new LinkedHashMap<>();
        refs.put("panelAId", v.get("panelAId")); refs.put("panelBId", v.get("panelBId"));
        refs.put("datasetVersionId", v.get("datasetVersionId")); refs.put("universeSnapshotId", v.get("universeSnapshotId"));
        Map<String, Object> metrics = new LinkedHashMap<>();
        for (String k : List.of("method", "nDates", "nObs", "meanCorr", "stdCorr", "minCorr", "maxCorr", "positiveRatio", "sampleStatus")) metrics.put(k, v.get(k));
        List<String> summary = new ArrayList<>(); summary.add("因子相关性（历史描述）；nDates=" + v.get("nDates") + "；meanCorr=" + v.get("meanCorr"));
        List<Map<String, Object>> sections = new ArrayList<>();
        sections.add(section("QUESTION", "问题与假设", List.of(item("研究类型", "因子相关性（历史描述）"))));
        sections.add(section("DATA", "数据与口径", List.of(item("panelAId", v.get("panelAId")), item("panelBId", v.get("panelBId")),
                item("dateFrom", v.get("dateFrom")), item("dateTo", v.get("dateTo")))));
        sections.add(section("METHOD", "方法与参数", List.of(item("method", v.get("method")), item("minObs", v.get("minObs")), item("minDates", v.get("minDates")))));
        sections.add(section("RESULTS", "结果", List.of(item("nDates", v.get("nDates")), item("meanCorr", v.get("meanCorr")), item("sampleStatus", v.get("sampleStatus")))));
        List<Map<String, Object>> limItems = new ArrayList<>(); for (String s : limitations) limItems.add(item("limitation", s));
        sections.add(section("LIMITATIONS", "限制与未验证", limItems));
        sections.add(section("REPRODUCE", "复现", List.of(item("inputChecksum", v.get("inputChecksum")), item("resultHash", v.get("resultHash")))));
        Map<String, Object> payload = base("FACTOR_CORRELATION", refId, title, dataAsOf, summary, sections, metrics, refs, limitations, warnings);
        Map<String, Object> out = new LinkedHashMap<>(); out.put("payload", payload); out.put("title", title); return out;
    }

    private Map<String, Object> buildBacktest(String refId) {
        Map<String, Object> r = repo.findBacktest(refId);
        if (r == null) throw ResearchSupport.bad("REPORT_REF_NOT_FOUND", refId);
        if (!"SUCCESS".equals(ResearchSupport.str(r.get("status")))) throw ResearchSupport.bad("REPORT_REF_NOT_READY", refId);
        Map<String, Object> v = R2Views.backtest(r);
        String title = "回测研究报告 · " + v.get("strategyVersionId") + " · " + v.get("datasetVersionId");
        String dataAsOf = dataAsOf(ResearchSupport.str(r.get("dataset_version_id")));
        List<String> limitations = new ArrayList<>(ResearchSupport.stringList(r.get("limitations_json")));
        List<Map<String, Object>> warnings = R2GuardService.warningList(r.get("warnings_json"));
        Map<String, Object> refs = new LinkedHashMap<>();
        refs.put("datasetVersionId", v.get("datasetVersionId")); refs.put("universeSnapshotId", v.get("universeSnapshotId"));
        refs.put("factorPanelIds", v.get("factorPanelIds")); refs.put("strategyVersionId", v.get("strategyVersionId"));
        refs.put("backtestId", refId); refs.put("experimentId", null);
        Map<String, Object> metrics = v.get("metrics") == null ? new LinkedHashMap<>() : castMap(v.get("metrics"));
        Map<String, Object> stratSpec = ResearchSupport.map(r.get("strategy_spec_json"));
        Object strategyName = stratSpec.get("strategyName");
        List<String> summary = new ArrayList<>();
        summary.add("历史回测（描述性）；窗口 " + v.get("startDate") + "～" + v.get("endDate") + "；engine=" + v.get("engineVersion"));
        List<Map<String, Object>> sections = new ArrayList<>();
        sections.add(section("QUESTION", "问题与假设", List.of(item("研究类型", "策略回测（历史描述）"), item("strategyVersionId", v.get("strategyVersionId")))));
        sections.add(section("DATA", "数据与口径", List.of(item("datasetVersionId", v.get("datasetVersionId")),
                item("universeSnapshotId", v.get("universeSnapshotId")), item("startDate", v.get("startDate")), item("endDate", v.get("endDate")))));
        sections.add(section("METHOD", "方法与参数", List.of(item("strategyName", strategyName),
                item("strategyDefinitionHash", v.get("strategyDefinitionHash")), item("strategyVersionId", v.get("strategyVersionId")),
                item("executionPolicy", v.get("executionPolicy")),
                item("orderType", v.get("orderType")), item("tif", v.get("tif")), item("participationRate", v.get("participationRate")),
                item("benchmark", v.get("benchmark")), item("initialPortfolioState", v.get("initialPortfolioState")),
                item("feeModel", v.get("feeModel")), item("engineVersion", v.get("engineVersion")))));
        List<Map<String, Object>> resultItems = new ArrayList<>();
        for (String k : List.of("initialEquity", "totalReturn", "annualizedReturn", "annualizedVolatility", "maxDrawdown",
                "benchmarkTotalReturn", "excessTotalReturn", "turnoverRatio", "totalFees", "feeRatio")) {
            if (metrics.get(k) != null) resultItems.add(item(k, metrics.get(k)));
        }
        sections.add(section("RESULTS", "结果", resultItems));
        List<Map<String, Object>> limItems = new ArrayList<>(); for (String s : limitations) limItems.add(item("limitation", s));
        sections.add(section("LIMITATIONS", "限制与未验证", limItems));
        sections.add(section("REPRODUCE", "复现", List.of(item("inputChecksum", v.get("inputChecksum")), item("resultHash", v.get("resultHash")),
                item("reproduceOf", v.get("reproduceOf")))));
        Map<String, Object> payload = base("BACKTEST", refId, title, dataAsOf, summary, sections, metrics, refs, limitations, warnings);
        Map<String, Object> out = new LinkedHashMap<>(); out.put("payload", payload); out.put("title", title); return out;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> castMap(Object o) { return o instanceof Map ? (Map<String, Object>) o : new LinkedHashMap<>(); }

    private Map<String, Object> buildExperiment(String refId) {
        Map<String, Object> r = repo.findExperiment(refId);
        if (r == null) throw ResearchSupport.bad("REPORT_REF_NOT_FOUND", refId);
        if (!"REGISTERED".equals(ResearchSupport.str(r.get("status")))) throw ResearchSupport.bad("REPORT_REF_NOT_READY", refId);
        Map<String, Object> v = R2Views.experiment(r, 0);
        String title = "实验预登记报告 · " + refId;
        String dataAsOf = dataAsOf(ResearchSupport.str(r.get("dataset_version_id")));
        List<String> limitations = new ArrayList<>(ResearchSupport.stringList(r.get("limitations_json")));
        List<Map<String, Object>> warnings = R2GuardService.warningList(r.get("warnings_json"));
        Map<String, Object> refs = new LinkedHashMap<>();
        refs.put("experimentId", refId); refs.put("datasetVersionId", v.get("datasetVersionId"));
        refs.put("universeSnapshotId", v.get("universeSnapshotId")); refs.put("strategyVersionId", v.get("strategyVersionId"));
        refs.put("backtestRunId", v.get("backtestRunId")); refs.put("benchmark", v.get("benchmark"));
        List<String> summary = new ArrayList<>(); summary.add("实验预登记（REGISTERED）；尚无前瞻评估/无结论；evaluationStatus=NOT_EVALUATED");
        List<Map<String, Object>> sections = new ArrayList<>();
        sections.add(section("QUESTION", "问题与假设", List.of(item("hypothesis", v.get("hypothesis")),
                item("falsificationCondition", v.get("falsificationCondition")))));
        sections.add(section("DATA", "数据与口径", List.of(item("windowStartDate", v.get("windowStartDate")),
                item("windowEndDate", v.get("windowEndDate")), item("datasetVersionId", v.get("datasetVersionId")),
                item("universeSnapshotId", v.get("universeSnapshotId")), item("strategyVersionId", v.get("strategyVersionId")),
                item("backtestRunId", v.get("backtestRunId")), item("benchmark", v.get("benchmark")))));
        sections.add(section("METHOD", "方法与参数", List.of(item("primaryMetric", v.get("primaryMetric")),
                item("successCriteria", v.get("successCriteria")), item("minSamples", v.get("minSamples")),
                item("sampleUnit", v.get("sampleUnit")), item("exclusionRules", v.get("spec") == null ? null : castMap(v.get("spec")).get("exclusionRules")),
                item("stoppingRules", v.get("spec") == null ? null : castMap(v.get("spec")).get("stoppingRules")),
                item("autoConfirmAllowed", v.get("spec") == null ? null : castMap(v.get("spec")).get("autoConfirmAllowed")))));
        sections.add(section("RESULTS", "结果", List.of(item("status", v.get("status")), item("evaluationStatus", "NOT_EVALUATED"),
                item("note", "已预登记；尚无前瞻评估/无结论"))));
        List<Map<String, Object>> limItems = new ArrayList<>(); for (String s : limitations) limItems.add(item("limitation", s));
        sections.add(section("LIMITATIONS", "限制与未验证", limItems));
        sections.add(section("REPRODUCE", "复现", List.of(item("definitionHash", v.get("definitionHash")),
                item("registeredAt", v.get("registeredAt")), item("registeredBy", v.get("registeredBy")))));
        Map<String, Object> payload = base("EXPERIMENT_REGISTRATION", refId, title, dataAsOf, summary, sections, null, refs, limitations, warnings);
        Map<String, Object> out = new LinkedHashMap<>(); out.put("payload", payload); out.put("title", title); return out;
    }

    private String markdown(Map<String, Object> payload) {
        StringBuilder sb = new StringBuilder();
        sb.append("# ").append(payload.get("title")).append("\n\n");
        sb.append("- reportType: ").append(payload.get("reportType")).append("\n");
        sb.append("- refId: ").append(payload.get("refId")).append("\n");
        sb.append("- schemaVersion: ").append(payload.get("schemaVersion")).append("\n");
        sb.append("- dataAsOf: ").append(payload.get("dataAsOf")).append("\n\n");
        sb.append("## 摘要\n");
        for (Object s : ResearchSupport.list(payload.get("summary"))) sb.append("- ").append(s).append("\n");
        sb.append("\n");
        for (Object so : ResearchSupport.list(payload.get("sections"))) {
            Map<String, Object> s = castMap(so);
            sb.append("## ").append(s.get("title")).append("\n");
            for (Object io : ResearchSupport.list(s.get("items"))) {
                Map<String, Object> it = castMap(io);
                sb.append("- ").append(it.get("label")).append(": ").append(it.get("value")).append("\n");
            }
            sb.append("\n");
        }
        if (payload.get("metrics") != null) {
            sb.append("## 指标（metrics）\n```json\n").append(R2CanonicalJson.canonical(payload.get("metrics"))).append("\n```\n\n");
        }
        sb.append("## 限制与未验证\n");
        for (Object l : ResearchSupport.list(payload.get("limitations"))) sb.append("- ").append(l).append("\n");
        sb.append("\n## 警告\n");
        for (Object wo : ResearchSupport.list(payload.get("warnings"))) {
            Map<String, Object> w = castMap(wo);
            sb.append("- ").append(w.get("code"));
            if (w.get("capturedAt") != null) sb.append(" (").append(w.get("capturedAt")).append(")");
            sb.append("\n");
        }
        sb.append("\n## 结论\n- level: DESCRIPTIVE_ONLY\n- verdict: null\n\n");
        sb.append("> ").append(payload.get("disclaimer")).append("\n");
        return sb.toString();
    }

    public Map<String, Object> get(String reportId) {
        Map<String, Object> row = repo.findReport(reportId);
        if (row == null) throw ResearchSupport.bad("REPORT_NOT_FOUND", reportId);
        return reportDetail(row);
    }

    public Map<String, Object> list(String reportType, String refId, Integer limit, Integer offset) {
        int lim = ResearchSupport.parseLimit(limit, 20, 200);
        int off = ResearchSupport.parseOffset(offset);
        String rt = ResearchSupport.trimToNull(reportType), rf = ResearchSupport.trimToNull(refId);
        List<Map<String, Object>> rows = repo.listReports(rt, rf, lim, off);
        long total = repo.countReports(rt, rf);
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map<String, Object> r : rows) items.add(R2Views.report(r));
        return R2Views.page(items, total, lim, off);
    }

    public Map<String, Object> reportDetail(Map<String, Object> row) { return R2Views.report(row); }
}
