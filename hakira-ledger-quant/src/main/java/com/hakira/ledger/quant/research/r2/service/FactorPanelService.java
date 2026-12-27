package com.hakira.ledger.quant.research.r2.service;

import com.hakira.ledger.quant.research.mapper.ResearchAuditRepository;
import com.hakira.ledger.quant.research.mapper.ResearchFactorRepository;
import com.hakira.ledger.quant.research.r2.mapper.R2Repository;
import com.hakira.ledger.quant.research.r2.support.R2CanonicalJson;
import com.hakira.ledger.quant.research.r2.support.R2Checksums;
import com.hakira.ledger.quant.research.r2.support.R2Config;
import com.hakira.ledger.quant.research.r2.support.R2Req;
import com.hakira.ledger.quant.research.r2.support.R2Views;
import com.hakira.ledger.quant.research.r2.support.R2WriteGuard;
import com.hakira.ledger.quant.research.support.ResearchSupport;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** PHASE3-08 FactorPanel：POST 创建/复用（自然键 inputChecksum 锁）、详情/列表/值读。 */
@Service
@RequiredArgsConstructor
public class FactorPanelService {
    private static final String CODE = "INVALID_FACTOR_PANEL_REQUEST";
    private final R2Repository repo;
    private final R2GuardService guard;
    private final ResearchFactorRepository factorRepo;
    private final ResearchAuditRepository audit;
    private final R2WriteGuard writeGuard;
    private final R2Config config;

    private record MetricInfo(String metricCode, String metricName, String version, String definitionHash, String direction) {}

    public Map<String, Object> create(Map<String, Object> body, String operator) {
        R2Req.body(body, CODE);
        R2Req.onlyKeys(body, CODE, "datasetVersionId", "universeSnapshotId", "metricCodes", "dateFrom", "dateTo");
        String datasetId = R2Req.reqStr(body, "datasetVersionId", CODE);
        String universeId = R2Req.reqStr(body, "universeSnapshotId", CODE);
        LocalDate dateFrom = R2Req.reqDate(body, "dateFrom", CODE);
        LocalDate dateTo = R2Req.reqDate(body, "dateTo", CODE);
        if (dateFrom.isAfter(dateTo)) throw ResearchSupport.bad("INVALID_DATE_RANGE", "dateFrom > dateTo");

        Map<String, Object> ds = guard.requireDataset(datasetId);
        LocalDate dsFrom = ResearchSupport.toLocalDate(ds.get("date_from"));
        LocalDate dsAsOf = ResearchSupport.toLocalDate(ds.get("as_of_date"));
        if (dsFrom != null && dateFrom.isBefore(dsFrom)) throw ResearchSupport.bad("DATE_OUT_OF_DATASET_RANGE", "dateFrom < dataset.dateFrom");
        if (dsAsOf != null && dateTo.isAfter(dsAsOf)) throw ResearchSupport.bad("DATE_OUT_OF_DATASET_RANGE", "dateTo > dataset.asOfDate");
        if (!repo.isTradingDay(dateFrom) || !repo.isTradingDay(dateTo)) throw ResearchSupport.bad("DATE_NOT_TRADING_DAY", "dateFrom/dateTo 必须为交易日");

        Map<String, Object> universe = guard.requireUniverse(universeId);
        LocalDate uAsOf = ResearchSupport.toLocalDate(universe.get("as_of_date"));
        if (uAsOf == null || !uAsOf.equals(dsAsOf)) throw ResearchSupport.bad("UNIVERSE_ASOF_MISMATCH", "universe.asOf=" + uAsOf);
        R2GuardService.WindowSnapshot snapshot = guard.industryWindow(universe, dateFrom, dateTo);
        String warningsJson = R2CanonicalJson.canonical(snapshot.warnings());
        String limitationsJson = R2CanonicalJson.canonical(snapshot.limitations());

        Integer universeSize = ResearchSupport.intVal(universe.get("code_count"));
        if (universeSize == null || universeSize <= 0) throw ResearchSupport.bad("EMPTY_UNIVERSE", universeId);
        if (universeSize > config.getMaxPanelUniverseSize()) throw ResearchSupport.bad("FACTOR_PANEL_TOO_LARGE", "universe=" + universeSize);

        List<MetricInfo> metrics = resolveMetrics(body.get("metricCodes"));
        String datasetChecksum = ResearchSupport.str(ds.get("checksum"));
        String universeChecksum = ResearchSupport.str(universe.get("checksum"));

        // 先完成请求级全部校验，再逐 metric 原子创建（请求级错误不建任何 panel）。
        List<Map<String, Object>> plans = new ArrayList<>();
        for (MetricInfo m : metrics) {
            String checksum = R2Checksums.factorPanelInput(m.metricCode(), m.version(), m.definitionHash(), datasetId,
                    datasetChecksum, universeId, universeChecksum, dateFrom, dateTo);
            plans.add(Map.of("metric", m, "checksum", checksum));
        }
        List<Map<String, Object>> panels = new ArrayList<>();
        for (Map<String, Object> plan : plans) {
            @SuppressWarnings("unchecked") MetricInfo m = (MetricInfo) plan.get("metric");
            String checksum = String.valueOf(plan.get("checksum"));
            Map<String, Object> d = writeGuard.withNaturalKeyLock("fp", checksum, () -> {
                Map<String, Object> existing = repo.findReusablePanel(checksum);
                if (existing != null) {
                    Map<String, Object> v = detail(existing); v.put("reused", true);
                    audit.insertAudit("QUANT_FACTOR_PANEL_REQUEST", operator, "FACTOR_PANEL", String.valueOf(existing.get("panel_id")),
                            "reused=true panelId=" + existing.get("panel_id") + " metric=" + m.metricCode() + "@" + m.version());
                    return v;
                }
                String id = "FP-" + R2Req.compact(dateTo) + "-" + ResearchSupport.randomHex12().substring(0, 8);
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("panel_id", id); row.put("metric_code", m.metricCode()); row.put("metric_version", m.version());
                row.put("definition_hash", m.definitionHash()); row.put("dataset_version_id", datasetId);
                row.put("universe_snapshot_id", universeId); row.put("date_from", java.sql.Date.valueOf(dateFrom));
                row.put("date_to", java.sql.Date.valueOf(dateTo)); row.put("engine_version", "spark-factor-v1");
                row.put("input_checksum", checksum); row.put("universe_size", universeSize);
                row.put("trade_day_count", 0); row.put("row_count", 0L); row.put("ok_count", 0L);
                row.put("missing_count", 0L); row.put("invalid_count", 0L); row.put("anomaly_count", 0L);
                row.put("missing_reasons_json", "{}"); row.put("stats_json", "{}");
                row.put("warnings_json", warningsJson); row.put("limitations_json", limitationsJson);
                row.put("status", "REQUESTED"); row.put("created_by", operator);
                row.put("created_at", java.sql.Timestamp.valueOf(ResearchSupport.nowShanghai()));
                repo.insertPanel(row);
                audit.insertAudit("QUANT_FACTOR_PANEL_REQUEST", operator, "FACTOR_PANEL", id,
                        "panelId=" + id + " metric=" + m.metricCode() + "@" + m.version() + " checksum=" + checksum.substring(0, 12));
                Map<String, Object> v = detail(repo.findPanel(id));
                v.put("reused", false);
                return v;
            });
            panels.add(d);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("panels", panels);
        return out;
    }

    private List<MetricInfo> resolveMetrics(Object metricCodesRaw) {
        List<MetricInfo> out = new ArrayList<>();
        Set<String> codes = new LinkedHashSet<>();
        if (metricCodesRaw != null) {
            if (!(metricCodesRaw instanceof List<?> l)) throw ResearchSupport.bad(CODE, "metricCodes 必须为数组");
            for (Object o : l) { String s = o == null ? null : String.valueOf(o).trim(); if (s != null && !s.isEmpty()) codes.add(s); }
        }
        if (codes.isEmpty()) {
            // metricCodes 省略或空 → 全部 ACTIVE metric（§3.1）
            for (Map<String, Object> m : repo.listActiveMetrics()) codes.add(ResearchSupport.str(m.get("metric_code")));
            if (codes.isEmpty()) throw ResearchSupport.bad("METRIC_NOT_FOUND", "无 ACTIVE 指标");
        }
        for (String code : codes) {
            Map<String, Object> cur = repo.findCurrentMetric(code);
            if (cur == null) throw ResearchSupport.bad("METRIC_NOT_FOUND", code);
            String version = ResearchSupport.str(cur.get("version"));
            Map<String, Object> mv = version == null ? null : factorRepo.findMetricVersion(code, version);
            if (mv == null) throw ResearchSupport.bad("METRIC_VERSION_NOT_FOUND", code + "@" + version);
            String hash = ResearchSupport.str(mv.get("definition_hash"));
            String name = ResearchSupport.str(mv.get("metric_name"));
            String direction = ResearchSupport.str(mv.get("direction"));
            out.add(new MetricInfo(code, name, version, hash, direction));
        }
        return out;
    }

    public Map<String, Object> get(String panelId) {
        Map<String, Object> row = repo.findPanel(panelId);
        if (row == null) throw ResearchSupport.bad("FACTOR_PANEL_NOT_FOUND", panelId);
        return detail(row);
    }

    public Map<String, Object> list(String metricCode, String datasetVersionId, String universeSnapshotId, String status,
                                    String dateFrom, String dateTo, Integer limit, Integer offset) {
        int lim = ResearchSupport.parseLimit(limit, 20, 200);
        int off = ResearchSupport.parseOffset(offset);
        LocalDate from = ResearchSupport.parseDateOrNull(dateFrom, "dateFrom");
        LocalDate to = ResearchSupport.parseDateOrNull(dateTo, "dateTo");
        String metric = ResearchSupport.trimToNull(metricCode);
        String ds = ResearchSupport.trimToNull(datasetVersionId);
        String us = ResearchSupport.trimToNull(universeSnapshotId);
        String st = ResearchSupport.trimToNull(status);
        List<Map<String, Object>> rows = repo.listPanels(metric, ds, us, st, from, to, lim, off);
        long total = repo.countPanels(metric, ds, us, st, from, to);
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map<String, Object> r : rows) items.add(detail(r));
        return R2Views.page(items, total, lim, off);
    }

    public Map<String, Object> values(String panelId, String tradeDate, String code, String status, Boolean anomalyOnly, Integer limit, Integer offset) {
        if (repo.findPanel(panelId) == null) throw ResearchSupport.bad("FACTOR_PANEL_NOT_FOUND", panelId);
        int lim = ResearchSupport.parseLimit(limit, 100, 500);
        int off = ResearchSupport.parseOffset(offset);
        LocalDate td = ResearchSupport.parseDateOrNull(tradeDate, "tradeDate");
        String cd = ResearchSupport.trimToNull(code);
        String st = ResearchSupport.trimToNull(status);
        List<Map<String, Object>> rows = repo.panelValues(panelId, td, cd, st, anomalyOnly, lim, off);
        long total = repo.countPanelValues(panelId, td, cd, st, anomalyOnly);
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("tradeDate", R2Views.date(r.get("trade_date")));
            o.put("code", R2Views.str(r.get("code")));
            o.put("value", r.get("value"));
            o.put("valueStatus", R2Views.str(r.get("value_status")));
            o.put("reasonCode", R2Views.str(r.get("reason_code")));
            o.put("anomalyFlags", R2Views.list(r.get("anomaly_flags_json")));
            items.add(o);
        }
        return R2Views.page(items, total, lim, off);
    }

    public Map<String, Object> detail(Map<String, Object> r) {
        Map<String, Object> o = R2Views.panel(r);
        if (o.get("metricName") == null) {
            Map<String, Object> cur = repo.findCurrentMetric(R2Views.str(r.get("metric_code")));
            o.put("metricName", cur == null ? null : R2Views.str(cur.get("metric_name")));
        }
        return o;
    }
}
