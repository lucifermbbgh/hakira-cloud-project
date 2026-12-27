package com.hakira.ledger.quant.research.service;

import com.hakira.ledger.quant.research.mapper.ResearchFactorRepository;
import com.hakira.ledger.quant.research.support.FactorDefinitionHash;
import com.hakira.ledger.quant.research.support.ResearchSupport;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** PHASE3-07 因子目录（当前 quant_metric + 不可变 quant_metric_version 验证）。 */
@Service
@RequiredArgsConstructor
public class FactorCatalogService {
    private final ResearchFactorRepository repo;

    public Map<String, Object> listFactors() {
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map<String, Object> m : repo.listMetrics()) {
            String code = ResearchSupport.str(m.get("metric_code"));
            String version = ResearchSupport.str(m.get("version"));
            Map<String, Object> v = repo.findMetricVersion(code, version);
            String computed = FactorDefinitionHash.hash(m);
            boolean verified = v != null && computed.equals(ResearchSupport.str(v.get("definition_hash")))
                    && (m.get("definition_hash") == null || computed.equals(ResearchSupport.str(m.get("definition_hash"))));
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("metricCode", code);
            o.put("metricName", ResearchSupport.str(m.get("metric_name")));
            o.put("category", ResearchSupport.str(m.get("category")));
            o.put("unit", ResearchSupport.str(m.get("unit")));
            o.put("direction", ResearchSupport.str(m.get("direction")));
            o.put("formula", ResearchSupport.str(m.get("formula")));
            o.put("windowDays", ResearchSupport.intVal(m.get("window_days")));
            o.put("minHistoryBars", ResearchSupport.intVal(m.get("min_history_bars")));
            o.put("dataSource", ResearchSupport.str(m.get("data_source")));
            o.put("dependencies", ResearchSupport.stringList(m.get("dependencies_json")));
            o.put("description", ResearchSupport.str(m.get("description")));
            o.put("version", version);
            o.put("definitionHash", m.get("definition_hash") != null ? ResearchSupport.str(m.get("definition_hash")) : computed);
            o.put("definitionVerified", verified);
            o.put("status", ResearchSupport.str(m.get("status")));
            items.add(o);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items);
        return out;
    }

    public Map<String, Object> versions(String metricCode) {
        Map<String, Object> cur = repo.findMetric(metricCode);
        if (cur == null) throw ResearchSupport.bad("METRIC_NOT_FOUND", metricCode);
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map<String, Object> v : repo.listMetricVersions(metricCode)) {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("version", ResearchSupport.str(v.get("version")));
            o.put("metricName", ResearchSupport.str(v.get("metric_name")));
            o.put("category", ResearchSupport.str(v.get("category")));
            o.put("unit", ResearchSupport.str(v.get("unit")));
            o.put("direction", ResearchSupport.str(v.get("direction")));
            o.put("formula", ResearchSupport.str(v.get("formula")));
            o.put("windowDays", ResearchSupport.intVal(v.get("window_days")));
            o.put("minHistoryBars", ResearchSupport.intVal(v.get("min_history_bars")));
            o.put("dataSource", ResearchSupport.str(v.get("data_source")));
            o.put("dependencies", ResearchSupport.stringList(v.get("dependencies_json")));
            o.put("description", ResearchSupport.str(v.get("description")));
            o.put("definitionHash", ResearchSupport.str(v.get("definition_hash")));
            o.put("status", ResearchSupport.str(v.get("status")));
            o.put("createdBy", ResearchSupport.str(v.get("created_by")));
            o.put("createdAt", ResearchSupport.iso(v.get("created_at")));
            items.add(o);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("metricCode", metricCode); out.put("items", items);
        return out;
    }
}