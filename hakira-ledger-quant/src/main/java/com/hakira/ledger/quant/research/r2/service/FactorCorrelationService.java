package com.hakira.ledger.quant.research.r2.service;

import com.hakira.ledger.quant.research.mapper.ResearchAuditRepository;
import com.hakira.ledger.quant.research.r2.mapper.R2Repository;
import com.hakira.ledger.quant.research.r2.support.R2CanonicalJson;
import com.hakira.ledger.quant.research.r2.support.R2Checksums;
import com.hakira.ledger.quant.research.r2.support.R2Req;
import com.hakira.ledger.quant.research.r2.support.R2Views;
import com.hakira.ledger.quant.research.r2.support.R2WriteGuard;
import com.hakira.ledger.quant.research.support.ResearchSupport;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** PHASE3-08 FactorCorrelation：POST 创建/复用（自然键 inputChecksum 锁）、列表/详情读。 */
@Service
@RequiredArgsConstructor
public class FactorCorrelationService {
    private static final String CODE = "INVALID_CORRELATION_REQUEST";
    private final R2Repository repo;
    private final ResearchAuditRepository audit;
    private final R2WriteGuard writeGuard;

    public Map<String, Object> create(Map<String, Object> body, String operator) {
        R2Req.body(body, CODE);
        R2Req.onlyKeys(body, CODE, "panelAId", "panelBId", "dateFrom", "dateTo", "minObs", "minDates", "method",
                "requestId", "reproduceOf");
        String panelAId = R2Req.reqStr(body, "panelAId", CODE);
        String panelBId = R2Req.reqStr(body, "panelBId", CODE);
        int minObs = R2Req.intOrDefault(body, "minObs", 20, CODE);
        if (minObs < 5 || minObs > 5000) throw ResearchSupport.bad("INVALID_MIN_OBS", "5..5000");
        int minDates = R2Req.intOrDefault(body, "minDates", 20, CODE);
        if (minDates < 5 || minDates > 2000) throw ResearchSupport.bad("INVALID_MIN_DATES", "5..2000");
        String method = R2Req.optStr(body, "method");
        if (method == null) method = "SPEARMAN";
        if (!"SPEARMAN".equals(method)) throw ResearchSupport.bad("UNSUPPORTED_CORRELATION_METHOD", method);
        String requestId = R2Req.optStr(body, "requestId");
        if (requestId != null && requestId.length() > 64) throw ResearchSupport.bad("INVALID_REQUEST_ID", "requestId 最长 64");
        String reproduceOf = R2Req.optStr(body, "reproduceOf");

        Map<String, Object> a = repo.findPanel(panelAId);
        if (a == null) throw ResearchSupport.bad("FACTOR_PANEL_NOT_FOUND", panelAId);
        Map<String, Object> b = repo.findPanel(panelBId);
        if (b == null) throw ResearchSupport.bad("FACTOR_PANEL_NOT_FOUND", panelBId);
        if (!"SUCCESS".equals(ResearchSupport.str(a.get("status")))) throw ResearchSupport.bad("FACTOR_PANEL_NOT_SUCCESS", panelAId);
        if (!"SUCCESS".equals(ResearchSupport.str(b.get("status")))) throw ResearchSupport.bad("FACTOR_PANEL_NOT_SUCCESS", panelBId);
        if (!ResearchSupport.str(a.get("dataset_version_id")).equals(ResearchSupport.str(b.get("dataset_version_id")))
                || !ResearchSupport.str(a.get("universe_snapshot_id")).equals(ResearchSupport.str(b.get("universe_snapshot_id")))) {
            throw ResearchSupport.bad("FACTOR_CORRELATION_PANEL_MISMATCH", "dataset/universe 不一致");
        }
        LocalDate aFrom = ResearchSupport.toLocalDate(a.get("date_from"));
        LocalDate aTo = ResearchSupport.toLocalDate(a.get("date_to"));
        LocalDate bFrom = ResearchSupport.toLocalDate(b.get("date_from"));
        LocalDate bTo = ResearchSupport.toLocalDate(b.get("date_to"));
        LocalDate lo = aFrom.isAfter(bFrom) ? aFrom : bFrom;
        LocalDate hi = aTo.isBefore(bTo) ? aTo : bTo;
        if (lo.isAfter(hi)) throw ResearchSupport.bad("INVALID_DATE_RANGE", "两 panel 日期交集为空");
        LocalDate dateFrom = R2Req.optDate(body, "dateFrom");
        LocalDate dateTo = R2Req.optDate(body, "dateTo");
        if (dateFrom == null) dateFrom = lo;
        if (dateTo == null) dateTo = hi;
        if (dateFrom.isAfter(dateTo) || dateFrom.isBefore(lo) || dateTo.isAfter(hi)) {
            throw ResearchSupport.bad("INVALID_DATE_RANGE", "日期需在两 panel 交集内");
        }

        List<Map<String, Object>> warnings = mergeWarnings(a, b);
        Set<String> limSet = new LinkedHashSet<>(ResearchSupport.stringList(a.get("limitations_json")));
        limSet.addAll(ResearchSupport.stringList(b.get("limitations_json")));
        List<String> limitations = new ArrayList<>(limSet);
        String warningsJson = R2CanonicalJson.canonical(warnings);
        String limitationsJson = R2CanonicalJson.canonical(limitations);

        String inputChecksum = R2Checksums.factorCorrelationInput(panelAId, ResearchSupport.str(a.get("input_checksum")),
                panelBId, ResearchSupport.str(b.get("input_checksum")), dateFrom, dateTo, method, minObs, minDates);
        Map<String, Object> reqCanon = new LinkedHashMap<>();
        reqCanon.put("panelAId", panelAId); reqCanon.put("panelBId", panelBId);
        reqCanon.put("dateFrom", dateFrom.toString()); reqCanon.put("dateTo", dateTo.toString());
        reqCanon.put("method", method); reqCanon.put("minObs", minObs); reqCanon.put("minDates", minDates);
        reqCanon.put("reproduceOf", reproduceOf);
        String requestHash = R2CanonicalJson.sha256(reqCanon);

        if (reproduceOf != null) {
            Map<String, Object> orig = repo.findCorrelation(reproduceOf);
            if (orig == null) throw ResearchSupport.bad("REPRODUCE_OF_NOT_FOUND", reproduceOf);
            if (!"SUCCESS".equals(ResearchSupport.str(orig.get("status")))) throw ResearchSupport.bad("REPRODUCE_OF_NOT_SUCCESS", reproduceOf);
            if (!inputChecksum.equals(ResearchSupport.str(orig.get("input_checksum")))) throw ResearchSupport.bad("REPRODUCE_INPUT_MISMATCH", reproduceOf);
        }

        final LocalDate fromF = dateFrom; final LocalDate toF = dateTo; final List<Map<String, Object>> warnF = warnings;
        final String methodF = method;
        try {
        return writeGuard.withNaturalKeyLock("fc", inputChecksum, () -> {
            if (requestId != null) {
                Map<String, Object> existingReq = repo.findCorrelationByRequestId(requestId);
                if (existingReq != null) {
                    if (!requestHash.equals(ResearchSupport.str(existingReq.get("request_hash")))) {
                        throw ResearchSupport.bad("REQUEST_ID_CONFLICT", requestId);
                    }
                    Map<String, Object> v = detail(existingReq); v.put("reused", true);
                    audit.insertAudit("QUANT_FACTOR_CORRELATION_REQUEST", operator, "FACTOR_CORRELATION", String.valueOf(existingReq.get("correlation_id")), "reused=true requestId=" + requestId);
                    return v;
                }
            }
            if (reproduceOf == null) {
                Map<String, Object> reusable = repo.findReusableCorrelation(inputChecksum);
                if (reusable != null) {
                    Map<String, Object> v = detail(reusable); v.put("reused", true);
                    audit.insertAudit("QUANT_FACTOR_CORRELATION_REQUEST", operator, "FACTOR_CORRELATION", String.valueOf(reusable.get("correlation_id")), "reused=true checksum=" + inputChecksum.substring(0, 12));
                    return v;
                }
            }
            String id = "FC-" + R2Req.compact(toF) + "-" + ResearchSupport.randomHex12().substring(0, 8);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("correlation_id", id); row.put("panel_a_id", panelAId); row.put("panel_b_id", panelBId);
            row.put("metric_a_code", a.get("metric_code")); row.put("metric_a_version", a.get("metric_version"));
            row.put("metric_a_definition_hash", a.get("definition_hash"));
            row.put("metric_b_code", b.get("metric_code")); row.put("metric_b_version", b.get("metric_version"));
            row.put("metric_b_definition_hash", b.get("definition_hash"));
            row.put("dataset_version_id", a.get("dataset_version_id")); row.put("universe_snapshot_id", a.get("universe_snapshot_id"));
            row.put("date_from", java.sql.Date.valueOf(fromF)); row.put("date_to", java.sql.Date.valueOf(toF));
            row.put("method", methodF); row.put("min_obs", minObs); row.put("min_dates", minDates);
            row.put("engine_version", "spark-validation-v1"); row.put("input_checksum", inputChecksum);
            row.put("warnings_json", warningsJson); row.put("limitations_json", limitationsJson);
            row.put("status", "REQUESTED"); row.put("created_by", operator);
            row.put("created_at", java.sql.Timestamp.valueOf(ResearchSupport.nowShanghai()));
            if (reproduceOf != null) row.put("reproduce_of", reproduceOf);
            if (requestId != null) { row.put("request_id", requestId); row.put("request_hash", requestHash); }
            repo.insertCorrelation(row);
            audit.insertAudit("QUANT_FACTOR_CORRELATION_REQUEST", operator, "FACTOR_CORRELATION", id,
                    "correlationId=" + id + " panelA=" + panelAId + " panelB=" + panelBId + " checksum=" + inputChecksum.substring(0, 12));
            Map<String, Object> v = detail(repo.findCorrelation(id)); v.put("reused", false); return v;
        });
        } catch (DuplicateKeyException e) {
            if (requestId != null) {
                Map<String, Object> ex = repo.findCorrelationByRequestId(requestId);
                if (ex != null) {
                    if (!requestHash.equals(ResearchSupport.str(ex.get("request_hash")))) throw ResearchSupport.bad("REQUEST_ID_CONFLICT", requestId);
                    Map<String, Object> v = detail(ex); v.put("reused", true); return v;
                }
            }
            throw e;
        }
    }

    private List<Map<String, Object>> mergeWarnings(Map<String, Object> a, Map<String, Object> b) {
        List<Map<String, Object>> out = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (Map<String, Object> p : List.of(a, b)) {
            for (Map<String, Object> w : R2GuardService.warningList(p.get("warnings_json"))) {
                String key = R2CanonicalJson.canonical(w);
                if (seen.add(key)) out.add(w);
            }
        }
        return out;
    }

    public Map<String, Object> get(String correlationId) {
        Map<String, Object> row = repo.findCorrelation(correlationId);
        if (row == null) throw ResearchSupport.bad("FACTOR_CORRELATION_NOT_FOUND", correlationId);
        return detail(row);
    }

    public Map<String, Object> list(String panelAId, String panelBId, String status, Integer limit, Integer offset) {
        int lim = ResearchSupport.parseLimit(limit, 20, 200);
        int off = ResearchSupport.parseOffset(offset);
        List<Map<String, Object>> rows = repo.listCorrelations(ResearchSupport.trimToNull(panelAId),
                ResearchSupport.trimToNull(panelBId), ResearchSupport.trimToNull(status), lim, off);
        long total = repo.countCorrelations(ResearchSupport.trimToNull(panelAId), ResearchSupport.trimToNull(panelBId),
                ResearchSupport.trimToNull(status));
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map<String, Object> r : rows) items.add(detail(r));
        return R2Views.page(items, total, lim, off);
    }

    public Map<String, Object> detail(Map<String, Object> row) {
        return R2Views.correlation(row);
    }
}
