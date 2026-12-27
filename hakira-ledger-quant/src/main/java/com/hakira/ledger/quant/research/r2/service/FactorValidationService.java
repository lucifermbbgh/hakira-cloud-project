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
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/** PHASE3-08 FactorValidation：POST 创建/复用（自然键 inputChecksum 锁）、列表/详情/逐日读。 */
@Service
@RequiredArgsConstructor
public class FactorValidationService {
    private static final String CODE = "INVALID_VALIDATION_REQUEST";
    private final R2Repository repo;
    private final R2GuardService guard;
    private final ResearchAuditRepository audit;
    private final R2WriteGuard writeGuard;

    @SuppressWarnings("unchecked")
    public Map<String, Object> create(Map<String, Object> body, String operator) {
        R2Req.body(body, CODE);
        R2Req.onlyKeys(body, CODE, "panelId", "dateFrom", "dateTo", "horizons", "quantileCount", "minObs", "minDates",
                "requestId", "reproduceOf");
        String panelId = R2Req.reqStr(body, "panelId", CODE);
        int quantileCount = R2Req.intOrDefault(body, "quantileCount", 5, CODE);
        if (quantileCount < 2 || quantileCount > 10) throw ResearchSupport.bad("INVALID_QUANTILE_COUNT", "2..10");
        int minObs = R2Req.intOrDefault(body, "minObs", 20, CODE);
        if (minObs < 5 || minObs > 5000) throw ResearchSupport.bad("INVALID_MIN_OBS", "5..5000");
        int minDates = R2Req.intOrDefault(body, "minDates", 20, CODE);
        if (minDates < 5 || minDates > 2000) throw ResearchSupport.bad("INVALID_MIN_DATES", "5..2000");
        String requestId = R2Req.optStr(body, "requestId");
        if (requestId != null && requestId.length() > 64) throw ResearchSupport.bad("INVALID_REQUEST_ID", "requestId 最长 64");
        String reproduceOf = R2Req.optStr(body, "reproduceOf");

        Map<String, Object> panel = repo.findPanel(panelId);
        if (panel == null) throw ResearchSupport.bad("FACTOR_PANEL_NOT_FOUND", panelId);
        if (!"SUCCESS".equals(ResearchSupport.str(panel.get("status")))) throw ResearchSupport.bad("FACTOR_PANEL_NOT_SUCCESS", panelId);
        LocalDate panelFrom = ResearchSupport.toLocalDate(panel.get("date_from"));
        LocalDate panelTo = ResearchSupport.toLocalDate(panel.get("date_to"));
        LocalDate dateFrom = R2Req.optDate(body, "dateFrom");
        LocalDate dateTo = R2Req.optDate(body, "dateTo");
        if (dateFrom == null) dateFrom = panelFrom;
        if (dateTo == null) dateTo = panelTo;
        if (dateFrom.isAfter(dateTo)) throw ResearchSupport.bad("INVALID_DATE_RANGE", "dateFrom > dateTo");
        if (dateFrom.isBefore(panelFrom) || dateTo.isAfter(panelTo)) throw ResearchSupport.bad("INVALID_DATE_RANGE", "超出 panel 范围");

        List<Integer> horizons = parseHorizons(body.get("horizons"));
        String metricCode = ResearchSupport.str(panel.get("metric_code"));
        String metricVersion = ResearchSupport.str(panel.get("metric_version"));
        String definitionHash = ResearchSupport.str(panel.get("definition_hash"));

        Map<String, Object> ds = guard.requireDataset(ResearchSupport.str(panel.get("dataset_version_id")));
        Map<String, Object> universe = guard.requireUniverse(ResearchSupport.str(panel.get("universe_snapshot_id")));
        if (!ResearchSupport.toLocalDate(ds.get("as_of_date")).equals(ResearchSupport.toLocalDate(universe.get("as_of_date")))) {
            throw ResearchSupport.bad("UNIVERSE_ASOF_MISMATCH", String.valueOf(panel.get("universe_snapshot_id")));
        }
        R2GuardService.WindowSnapshot snapshot = guard.industryWindow(universe, dateFrom, dateTo);
        String warningsJson = R2CanonicalJson.canonical(snapshot.warnings());
        String limitationsJson = R2CanonicalJson.canonical(snapshot.limitations());

        String inputChecksum = R2Checksums.factorValidationInput(panelId, ResearchSupport.str(panel.get("input_checksum")),
                metricCode, metricVersion, definitionHash, dateFrom, dateTo, horizons, quantileCount, minObs, minDates);
        Map<String, Object> reqCanon = new LinkedHashMap<>();
        reqCanon.put("panelId", panelId); reqCanon.put("dateFrom", dateFrom.toString()); reqCanon.put("dateTo", dateTo.toString());
        reqCanon.put("horizons", horizons); reqCanon.put("quantileCount", quantileCount); reqCanon.put("minObs", minObs);
        reqCanon.put("minDates", minDates); reqCanon.put("reproduceOf", reproduceOf);
        String requestHash = R2CanonicalJson.sha256(reqCanon);

        if (reproduceOf != null) {
            Map<String, Object> orig = repo.findValidation(reproduceOf);
            if (orig == null) throw ResearchSupport.bad("REPRODUCE_OF_NOT_FOUND", reproduceOf);
            if (!"SUCCESS".equals(ResearchSupport.str(orig.get("status")))) throw ResearchSupport.bad("REPRODUCE_OF_NOT_SUCCESS", reproduceOf);
            if (!inputChecksum.equals(ResearchSupport.str(orig.get("input_checksum")))) throw ResearchSupport.bad("REPRODUCE_INPUT_MISMATCH", reproduceOf);
        }

        final LocalDate fromF = dateFrom; final LocalDate toF = dateTo;
        try {
        return writeGuard.withNaturalKeyLock("fv", inputChecksum, () -> {
            if (requestId != null) {
                Map<String, Object> existingReq = repo.findValidationByRequestId(requestId);
                if (existingReq != null) {
                    if (!requestHash.equals(ResearchSupport.str(existingReq.get("request_hash")))) {
                        throw ResearchSupport.bad("REQUEST_ID_CONFLICT", requestId);
                    }
                    Map<String, Object> v = detail(existingReq); v.put("reused", true);
                    audit.insertAudit("QUANT_FACTOR_VALIDATION_REQUEST", operator, "FACTOR_VALIDATION", String.valueOf(existingReq.get("validation_id")), "reused=true requestId=" + requestId);
                    return v;
                }
            }
            if (reproduceOf == null) {
                Map<String, Object> reusable = repo.findReusableValidation(inputChecksum);
                if (reusable != null) {
                    Map<String, Object> v = detail(reusable); v.put("reused", true);
                    audit.insertAudit("QUANT_FACTOR_VALIDATION_REQUEST", operator, "FACTOR_VALIDATION", String.valueOf(reusable.get("validation_id")), "reused=true checksum=" + inputChecksum.substring(0, 12));
                    return v;
                }
            }
            String id = "VL-" + R2Req.compact(toF) + "-" + ResearchSupport.randomHex12().substring(0, 8);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("validation_id", id); row.put("panel_id", panelId); row.put("metric_code", metricCode);
            row.put("metric_version", metricVersion); row.put("definition_hash", definitionHash);
            row.put("dataset_version_id", panel.get("dataset_version_id")); row.put("universe_snapshot_id", panel.get("universe_snapshot_id"));
            row.put("date_from", java.sql.Date.valueOf(fromF)); row.put("date_to", java.sql.Date.valueOf(toF));
            row.put("horizons_json", R2CanonicalJson.canonical(horizons)); row.put("quantile_count", quantileCount);
            row.put("min_obs", minObs); row.put("min_dates", minDates); row.put("forward_return_method", "NEXT_OPEN_TO_CLOSE_V1");
            row.put("engine_version", "spark-validation-v1"); row.put("input_checksum", inputChecksum);
            row.put("warnings_json", warningsJson); row.put("limitations_json", limitationsJson);
            row.put("status", "REQUESTED"); row.put("created_by", operator);
            row.put("created_at", java.sql.Timestamp.valueOf(ResearchSupport.nowShanghai()));
            if (reproduceOf != null) row.put("reproduce_of", reproduceOf);
            if (requestId != null) { row.put("request_id", requestId); row.put("request_hash", requestHash); }
            repo.insertValidation(row);
            audit.insertAudit("QUANT_FACTOR_VALIDATION_REQUEST", operator, "FACTOR_VALIDATION", id,
                    "validationId=" + id + " panelId=" + panelId + " checksum=" + inputChecksum.substring(0, 12));
            Map<String, Object> v = detail(repo.findValidation(id)); v.put("reused", false); return v;
        });
        } catch (DuplicateKeyException e) {
            if (requestId != null) {
                Map<String, Object> ex = repo.findValidationByRequestId(requestId);
                if (ex != null) {
                    if (!requestHash.equals(ResearchSupport.str(ex.get("request_hash")))) throw ResearchSupport.bad("REQUEST_ID_CONFLICT", requestId);
                    Map<String, Object> v = detail(ex); v.put("reused", true); return v;
                }
            }
            throw e;
        }
    }

    private List<Integer> parseHorizons(Object raw) {
        if (raw == null) return List.of(1, 2, 3, 5, 10, 20);
        if (!(raw instanceof List<?> l)) throw ResearchSupport.bad("INVALID_HORIZONS", "horizons 必须为整数数组");
        TreeSet<Integer> set = new TreeSet<>();
        for (Object o : l) {
            Integer n = ResearchSupport.intVal(o);
            if (n == null || n < 1 || n > 120) throw ResearchSupport.bad("INVALID_HORIZONS", String.valueOf(o));
            set.add(n);
        }
        if (set.isEmpty() || set.size() > 8) throw ResearchSupport.bad("INVALID_HORIZONS", "需 1..8 个 horizon（1..120）");
        return new ArrayList<>(set);
    }

    public Map<String, Object> get(String validationId) {
        Map<String, Object> row = repo.findValidation(validationId);
        if (row == null) throw ResearchSupport.bad("FACTOR_VALIDATION_NOT_FOUND", validationId);
        return detail(row);
    }

    public Map<String, Object> list(String panelId, String metricCode, String status, String sampleStatus,
                                    Integer limit, Integer offset) {
        int lim = ResearchSupport.parseLimit(limit, 20, 200);
        int off = ResearchSupport.parseOffset(offset);
        List<Map<String, Object>> rows = repo.listValidations(ResearchSupport.trimToNull(panelId),
                ResearchSupport.trimToNull(metricCode), ResearchSupport.trimToNull(status),
                ResearchSupport.trimToNull(sampleStatus), lim, off);
        long total = repo.countValidations(ResearchSupport.trimToNull(panelId), ResearchSupport.trimToNull(metricCode),
                ResearchSupport.trimToNull(status), ResearchSupport.trimToNull(sampleStatus));
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map<String, Object> r : rows) items.add(detail(r));
        return R2Views.page(items, total, lim, off);
    }

    public Map<String, Object> daily(String validationId, Integer horizonDays, String from, String to, Integer limit, Integer offset) {
        if (repo.findValidation(validationId) == null) throw ResearchSupport.bad("FACTOR_VALIDATION_NOT_FOUND", validationId);
        int lim = ResearchSupport.parseLimit(limit, 200, 500);
        int off = ResearchSupport.parseOffset(offset);
        LocalDate fromD = ResearchSupport.parseDateOrNull(from, "from");
        LocalDate toD = ResearchSupport.parseDateOrNull(to, "to");
        List<Map<String, Object>> rows = repo.validationDaily(validationId, horizonDays, fromD, toD, lim, off);
        long total = repo.countValidationDaily(validationId, horizonDays, fromD, toD);
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map<String, Object> r : rows) items.add(R2Views.validationDaily(r));
        return R2Views.page(items, total, lim, off);
    }

    public Map<String, Object> detail(Map<String, Object> row) {
        Map<String, Object> o = R2Views.validation(row);
        List<Map<String, Object>> hs = new ArrayList<>();
        for (Map<String, Object> h : repo.validationHorizons(ResearchSupport.str(row.get("validation_id")))) {
            hs.add(R2Views.horizonSummary(h));
        }
        o.put("horizonSummaries", hs);
        return o;
    }
}
