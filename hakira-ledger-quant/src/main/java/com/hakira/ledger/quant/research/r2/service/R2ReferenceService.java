package com.hakira.ledger.quant.research.r2.service;

import com.hakira.ledger.quant.research.r2.mapper.R2Repository;
import com.hakira.ledger.quant.research.r2.support.R2Req;
import com.hakira.ledger.quant.research.r2.support.R2Views;
import com.hakira.ledger.quant.research.support.ResearchSupport;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.Map;

/** PHASE3-08 共同引用校验：基准（v1 仅 INDEX_CLOSE_V1/INDEX 类型）规范化。 */
@Service
@RequiredArgsConstructor
public class R2ReferenceService {
    private final R2Repository repo;

    /** raw==null：defaultIfNull=true 用 IDX-000300+INDEX_CLOSE_V1；defaultIfNull=false 返回 null。 */
    public Map<String, Object> normalizeBenchmark(Object raw, boolean defaultIfNull) {
        if (raw == null) {
            if (!defaultIfNull) return null;
            raw = new LinkedHashMap<String, Object>();
        }
        if (!(raw instanceof Map<?, ?> rawMap)) throw ResearchSupport.bad("INVALID_BENCHMARK", "benchmark 必须为对象");
        @SuppressWarnings("unchecked") Map<String, Object> bm = new LinkedHashMap<>((Map<String, Object>) rawMap);
        R2Req.onlyKeys(bm, "INVALID_BENCHMARK", "benchmarkCode", "methodVersion");
        String code = R2Req.optStr(bm, "benchmarkCode");
        if (code == null || code.isBlank()) code = "IDX-000300";
        Map<String, Object> row = repo.findBenchmark(code);
        if (row == null || !"ACTIVE".equals(ResearchSupport.str(row.get("status")))) {
            throw ResearchSupport.bad("BENCHMARK_NOT_FOUND", code);
        }
        if (!"INDEX".equals(ResearchSupport.str(row.get("benchmark_type")))) {
            throw ResearchSupport.bad("UNSUPPORTED_BENCHMARK_TYPE", ResearchSupport.str(row.get("benchmark_type")));
        }
        String statusMethod = ResearchSupport.str(row.get("method_version"));
        String reqMethod = R2Req.optStr(bm, "methodVersion");
        if (reqMethod != null && !reqMethod.equals(statusMethod)) throw ResearchSupport.bad("BENCHMARK_METHOD_MISMATCH", reqMethod);
        String indexCode = ResearchSupport.str(row.get("index_code"));
        if (indexCode == null || indexCode.isBlank()) throw ResearchSupport.bad("UNSUPPORTED_BENCHMARK_TYPE", "indexCode 为空");
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("indexCode", indexCode);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("benchmarkCode", ResearchSupport.str(row.get("benchmark_code")));
        out.put("methodVersion", statusMethod);
        out.put("params", params);
        return out;
    }

    public static String plainParam(Object o) { return o == null ? null : R2Views.plain(o); }
}
