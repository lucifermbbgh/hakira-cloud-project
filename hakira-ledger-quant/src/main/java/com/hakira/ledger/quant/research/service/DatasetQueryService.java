package com.hakira.ledger.quant.research.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hakira.ledger.quant.research.mapper.ResearchDatasetRepository;
import com.hakira.ledger.quant.research.support.ResearchSupport;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** PHASE3-07 DatasetVersion 只读查询（版本/组件/覆盖/质量/血缘）。 */
@Service
@RequiredArgsConstructor
public class DatasetQueryService {
    private final ResearchDatasetRepository repo;
    private final ObjectMapper objectMapper;

    public Map<String, Object> list(String datasetCode, String asOfRaw, String status, Integer limitRaw, Integer offsetRaw) {
        LocalDate asOf = ResearchSupport.parseDateOrNull(asOfRaw, "asOfDate");
        int limit = ResearchSupport.parseLimit(limitRaw, 20, 200);
        int offset = ResearchSupport.parseOffset(offsetRaw);
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map<String, Object> r : repo.listVersions(datasetCode, asOf, status, limit, offset)) items.add(summary(r));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items); out.put("total", repo.countVersions(datasetCode, asOf, status));
        out.put("limit", limit); out.put("offset", offset);
        return out;
    }

    public Map<String, Object> detail(String id) {
        Map<String, Object> r = repo.findVersion(id);
        if (r == null) throw ResearchSupport.bad("DATASET_VERSION_NOT_FOUND", id);
        Map<String, Object> out = summary(r);
        List<Map<String, Object>> components = new ArrayList<>();
        for (Map<String, Object> c : repo.components(id)) {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("componentType", ResearchSupport.str(c.get("component_type")));
            o.put("sourceTable", ResearchSupport.str(c.get("source_table")));
            o.put("dateFrom", ResearchSupport.dateStr(c.get("date_from")));
            o.put("dateTo", ResearchSupport.dateStr(c.get("date_to")));
            o.put("rowCount", ResearchSupport.longVal(c.get("row_count")));
            o.put("distinctCodeCount", ResearchSupport.longVal(c.get("distinct_code_count")));
            o.put("checksum", ResearchSupport.str(c.get("checksum")));
            o.put("checksumVersion", ResearchSupport.str(c.get("checksum_version")));
            o.put("qualityStatus", ResearchSupport.str(c.get("quality_status")));
            o.put("detail", ResearchSupport.parseJson(c.get("detail_json"), objectMapper));
            components.add(o);
        }
        out.put("components", components);
        out.put("coverageSummary", ResearchSupport.parseJson(r.get("coverage_summary_json"), objectMapper));
        List<Map<String, Object>> quality = new ArrayList<>();
        for (Map<String, Object> q : repo.quality(id)) {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("ruleCode", ResearchSupport.str(q.get("rule_code")));
            o.put("severity", ResearchSupport.str(q.get("severity")));
            o.put("status", ResearchSupport.str(q.get("status")));
            o.put("checkedCount", ResearchSupport.longVal(q.get("checked_count")));
            o.put("failedCount", ResearchSupport.longVal(q.get("failed_count")));
            o.put("detail", ResearchSupport.str(q.get("detail")));
            o.put("runId", ResearchSupport.str(q.get("run_id")));
            o.put("asOf", ResearchSupport.iso(q.get("as_of")));
            quality.add(o);
        }
        out.put("quality", quality);
        List<Map<String, Object>> edges = new ArrayList<>();
        for (Map<String, Object> e : repo.lineageEdges(id)) {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("targetType", ResearchSupport.str(e.get("target_type")));
            o.put("targetId", ResearchSupport.str(e.get("target_id")));
            o.put("sourceType", ResearchSupport.str(e.get("source_type")));
            o.put("sourceId", ResearchSupport.str(e.get("source_id")));
            o.put("relation", ResearchSupport.str(e.get("relation")));
            o.put("jobCode", ResearchSupport.str(e.get("job_code")));
            o.put("runId", ResearchSupport.str(e.get("run_id")));
            edges.add(o);
        }
        out.put("lineageEdges", edges);
        out.put("sourceRefs", ResearchSupport.parseJson(r.get("source_refs_json"), objectMapper));
        out.put("limitations", List.of("DAILY_BAR_NO_VISIBLE_AT", "INSTRUMENT_LIST_DATE_UNAVAILABLE",
                "DATASET_IS_CHECKSUM_MANIFEST_NOT_PHYSICAL_COPY"));
        return out;
    }

    public Map<String, Object> coverage(String id, String fromRaw, String toRaw) {
        Map<String, Object> r = repo.findVersion(id);
        if (r == null) throw ResearchSupport.bad("DATASET_VERSION_NOT_FOUND", id);
        LocalDate defaultFrom = ResearchSupport.toLocalDate(r.get("date_from"));
        LocalDate defaultTo = ResearchSupport.toLocalDate(r.get("date_to"));
        LocalDate from = fromRaw == null || fromRaw.isBlank() ? defaultFrom : ResearchSupport.parseDate(fromRaw, "from");
        LocalDate to = toRaw == null || toRaw.isBlank() ? defaultTo : ResearchSupport.parseDate(toRaw, "to");
        if (from == null || to == null || from.isAfter(to)) throw ResearchSupport.bad("INVALID_DATE_RANGE", "from<=to 必填");
        LocalDate dsFrom = ResearchSupport.toLocalDate(r.get("date_from"));
        LocalDate dsTo = ResearchSupport.toLocalDate(r.get("date_to"));
        if (dsFrom != null && from.isBefore(dsFrom) || dsTo != null && to.isAfter(dsTo)) {
            throw ResearchSupport.bad("INVALID_DATE_RANGE", "coverage 区间应在 dataset 范围内");
        }
        long total = repo.countCoverage(id, from, to);
        if (total > 2000) throw ResearchSupport.bad("COVERAGE_RANGE_TOO_LARGE", "total=" + total);
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map<String, Object> c : repo.coverage(id, from, to, 2000, 0)) {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("tradeDate", ResearchSupport.dateStr(c.get("trade_date")));
            o.put("rowCount", ResearchSupport.longVal(c.get("row_count")));
            o.put("codeCount", ResearchSupport.intVal(c.get("code_count")));
            o.put("referenceCodeCount", ResearchSupport.intVal(c.get("reference_code_count")));
            o.put("coverageRatio", ResearchSupport.decVal(c.get("coverage_ratio")));
            o.put("invalidRowCount", ResearchSupport.intVal(c.get("invalid_row_count")));
            o.put("status", ResearchSupport.str(c.get("status")));
            items.add(o);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("datasetVersionId", id); out.put("from", from.toString()); out.put("to", to.toString());
        out.put("total", total); out.put("items", items);
        return out;
    }

    public Map<String, Object> summary(Map<String, Object> r) {
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("datasetVersionId", ResearchSupport.str(r.get("dataset_version_id")));
        o.put("datasetCode", ResearchSupport.str(r.get("dataset_code")));
        o.put("versionNo", ResearchSupport.intVal(r.get("version_no")));
        o.put("scope", ResearchSupport.str(r.get("scope")));
        o.put("asOfDate", ResearchSupport.dateStr(r.get("as_of_date")));
        o.put("asOfTime", ResearchSupport.iso(r.get("as_of_time")));
        o.put("dateFrom", ResearchSupport.dateStr(r.get("date_from")));
        o.put("dateTo", ResearchSupport.dateStr(r.get("date_to")));
        o.put("rowCount", ResearchSupport.longVal(r.get("row_count")));
        o.put("checksum", ResearchSupport.str(r.get("checksum")));
        o.put("checksumVersion", ResearchSupport.str(r.get("checksum_version")));
        o.put("qualityStatus", ResearchSupport.str(r.get("quality_status")));
        o.put("status", ResearchSupport.str(r.get("status")));
        o.put("source", ResearchSupport.str(r.get("source")));
        o.put("engineVersion", ResearchSupport.str(r.get("engine_version")));
        o.put("runId", ResearchSupport.str(r.get("run_id")));
        o.put("createdAt", ResearchSupport.iso(r.get("created_at")));
        o.put("createdBy", ResearchSupport.str(r.get("created_by")));
        o.put("supersedesDatasetVersionId", ResearchSupport.str(r.get("supersedes_dataset_version_id")));
        return o;
    }

    public List<Map<String, Object>> latestSummaries(int limit) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> r : repo.listVersions(null, null, null, limit, 0)) out.add(summary(r));
        return out;
    }

    public long countVersions() { return repo.countVersions(null, null, null); }
}