package com.hakira.ledger.quant.research.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hakira.ledger.quant.research.mapper.ResearchFactorRepository;
import com.hakira.ledger.quant.research.r2.service.R2OverviewService;
import com.hakira.ledger.quant.research.support.ResearchSupport;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** PHASE3-07 研究底座只读概览（healthcheck 也可消费）。 */
@Service
@RequiredArgsConstructor
public class ResearchOverviewService {
    private final IndustryService industryService;
    private final DatasetQueryService datasetQueryService;
    private final UniverseService universeService;
    private final FactorBatchService factorBatchService;
    private final FactorCatalogService factorCatalogService;
    private final ResearchFactorRepository factorRepo;
    private final ObjectMapper objectMapper;
    private final R2OverviewService r2OverviewService;

    public Map<String, Object> overview() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("industrySnapshots", industryService.latestSnapshotSummaries(20));
        out.put("latestDatasetVersions", datasetQueryService.latestSummaries(10));
        out.put("latestFactorBatches", factorBatchService.latestSummaries(10));
        out.put("latestDatasetBuild", latestDatasetBuild());
        Map<String, Object> counts = new LinkedHashMap<>();
        counts.put("industrySnapshots", industryService.countSnapshots());
        counts.put("datasetVersions", datasetQueryService.countVersions());
        counts.put("universeSnapshots", universeService.countAll());
        counts.put("factorBatches", factorBatchService.countAll());
        counts.put("metricVersions", factorRepo.countMetricVersions());
        out.put("counts", counts);
        out.put("r2", r2OverviewService.overview());
        return out;
    }

    private Map<String, Object> latestDatasetBuild() {
        List<Map<String, Object>> rows = factorRepo.latestDatasetBuildAttempts(1);
        if (rows.isEmpty()) return null;
        Map<String, Object> r = rows.get(0);
        Map<String, Object> metrics = ResearchSupport.map(ResearchSupport.parseJson(r.get("metrics_json"), objectMapper));
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("runId", ResearchSupport.str(r.get("run_id")));
        o.put("attemptId", ResearchSupport.str(r.get("attempt_id")));
        o.put("tradeDate", ResearchSupport.dateStr(r.get("trade_date")));
        o.put("status", ResearchSupport.str(r.get("status")));
        o.put("startedAt", ResearchSupport.iso(r.get("started_at")));
        o.put("finishedAt", ResearchSupport.iso(r.get("finished_at")));
        o.put("errorCode", ResearchSupport.str(r.get("error_code")));
        o.put("errorMsg", ResearchSupport.str(r.get("error_msg")));
        String dsv = ResearchSupport.str(r.get("output_snapshot_id"));
        if ((dsv == null || dsv.isBlank()) && metrics.get("datasetVersionId") != null) dsv = String.valueOf(metrics.get("datasetVersionId"));
        o.put("datasetVersionId", dsv);
        Object qs = metrics.get("qualityStatus");
        o.put("qualityStatus", qs == null ? null : String.valueOf(qs));
        return o;
    }
}