package com.hakira.ledger.quant.research.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hakira.ledger.quant.research.dto.FactorBatchRequest;
import com.hakira.ledger.quant.research.mapper.ResearchDatasetRepository;
import com.hakira.ledger.quant.research.mapper.ResearchFactorRepository;
import com.hakira.ledger.quant.research.mapper.ResearchUniverseRepository;
import com.hakira.ledger.quant.research.support.FactorAnomalyDetector;
import com.hakira.ledger.quant.research.support.FactorCalculator;
import com.hakira.ledger.quant.research.support.FactorDefinitionHash;
import com.hakira.ledger.quant.research.support.ResearchSupport;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** PHASE3-07 FactorBatch：请求校验/值网格/覆盖/异常/复用；数据写入委托 FactorBatchWriter（事务）。 */
@Service
@RequiredArgsConstructor
public class FactorBatchService {
    public static final String ENGINE_VERSION = "quant-factor-v1";
    private static final List<String> VALUE_REASONS = List.of(
            "INSUFFICIENT_HISTORY", "NO_BAR_ON_T", "INVALID_CLOSE_ON_T", "FORMULA_NOT_AVAILABLE", "NON_FINITE_VALUE");

    private final ResearchFactorRepository factorRepo;
    private final ResearchUniverseRepository universeRepo;
    private final ResearchDatasetRepository datasetRepo;
    private final FactorBatchWriter writer;

    @Value("${quant.research.factor-batch.max-universe-size:1000}")
    private int maxUniverseSize = 1000;

    private record MetricDef(String code, String version, String definitionHash, int minHistory, String metricName) {}

    public Map<String, Object> createBatches(FactorBatchRequest req, String operator) {
        if (req == null) throw ResearchSupport.bad("INVALID_UNIVERSE_REQUEST", "请求体必填");
        String universeId = ResearchSupport.trimToNull(req.getUniverseSnapshotId());
        if (universeId == null) throw ResearchSupport.bad("UNIVERSE_SNAPSHOT_NOT_FOUND", "universeSnapshotId 必填");
        Map<String, Object> universe = universeRepo.findById(universeId);
        if (universe == null) throw ResearchSupport.bad("UNIVERSE_SNAPSHOT_NOT_FOUND", universeId);
        if (!"PUBLISHED".equals(ResearchSupport.str(universe.get("status")))) {
            throw ResearchSupport.bad("UNIVERSE_SNAPSHOT_NOT_FOUND", "universe 非 PUBLISHED");
        }
        String datasetId = ResearchSupport.str(universe.get("dataset_version_id"));
        Map<String, Object> dataset = datasetRepo.findVersion(datasetId);
        if (dataset == null) throw ResearchSupport.bad("DATASET_VERSION_NOT_FOUND", String.valueOf(datasetId));
        if (!"PUBLISHED".equals(ResearchSupport.str(dataset.get("status")))
                || "FAIL".equals(ResearchSupport.str(dataset.get("quality_status")))) {
            throw ResearchSupport.bad("DATASET_VERSION_NOT_PUBLISHED", datasetId);
        }
        LocalDate tradeDate = ResearchSupport.toLocalDate(universe.get("as_of_date"));
        LocalDate dsAsOf = ResearchSupport.toLocalDate(dataset.get("as_of_date"));
        if (tradeDate == null || !tradeDate.equals(dsAsOf)) throw ResearchSupport.bad("UNIVERSE_ASOF_MISMATCH", "universe.asOfDate != dataset.asOfDate");
        if (req.getTradeDate() != null && !req.getTradeDate().isBlank()) {
            LocalDate reqTd = ResearchSupport.parseDate(req.getTradeDate(), "tradeDate");
            if (!reqTd.equals(tradeDate)) throw ResearchSupport.bad("INVALID_UNIVERSE_REQUEST", "tradeDate 必须等于 universe.asOfDate");
        }

        List<String> codes = universeRepo.itemCodes(universeId);
        int universeSize = codes.size();
        if (universeSize == 0) throw ResearchSupport.bad("EMPTY_UNIVERSE", universeId);
        if (universeSize > maxUniverseSize) throw ResearchSupport.bad("FACTOR_BATCH_TOO_LARGE", "universeSize=" + universeSize + ",max=" + maxUniverseSize);

        List<String> metricCodes = new ArrayList<>();
        if (req.getMetricCodes() != null && !req.getMetricCodes().isEmpty()) {
            Set<String> seen = new LinkedHashSet<>();
            for (String c : req.getMetricCodes()) {
                if (c == null || c.isBlank()) throw ResearchSupport.bad("METRIC_NOT_FOUND", "空白 metricCode");
                if (seen.add(c.trim())) metricCodes.add(c.trim());
            }
        } else {
            for (Map<String, Object> m : factorRepo.listMetrics()) {
                if ("ACTIVE".equals(ResearchSupport.str(m.get("status")))) metricCodes.add(ResearchSupport.str(m.get("metric_code")));
            }
        }

        List<MetricDef> defs = new ArrayList<>();
        for (String code : metricCodes) {
            Map<String, Object> cur = factorRepo.findMetric(code);
            if (cur == null) throw ResearchSupport.bad("METRIC_NOT_FOUND", code);
            String version = ResearchSupport.str(cur.get("version"));
            Map<String, Object> ver = factorRepo.findMetricVersion(code, version);
            if (ver == null) throw ResearchSupport.bad("METRIC_VERSION_NOT_FOUND", code + "@" + version);
            String computed = FactorDefinitionHash.hash(cur);
            if (!computed.equals(ResearchSupport.str(ver.get("definition_hash")))
                    || (cur.get("definition_hash") != null && !computed.equals(ResearchSupport.str(cur.get("definition_hash"))))) {
                throw ResearchSupport.bad("METRIC_VERSION_NOT_FOUND", code + "@" + version + " definition hash mismatch");
            }
            Integer mh = ResearchSupport.intVal(cur.get("min_history_bars"));
            int minHistory = mh == null ? FactorCalculator.minHistory(code) : mh;
            defs.add(new MetricDef(code, version, computed, minHistory, ResearchSupport.str(cur.get("metric_name"))));
        }

        LocalDate winFrom = tradeDate.minusDays(250);
        LocalDate dsFrom = ResearchSupport.toLocalDate(dataset.get("date_from"));
        if (dsFrom != null && dsFrom.isAfter(winFrom)) winFrom = dsFrom;
        List<Map<String, Object>> barRows = factorRepo.barsForCodes(codes, winFrom, tradeDate);
        Map<String, List<Map<String, Object>>> byCode = new LinkedHashMap<>();
        for (Map<String, Object> b : barRows) byCode.computeIfAbsent(ResearchSupport.str(b.get("code")), k -> new ArrayList<>()).add(b);
        String barsChecksum = barsChecksum(barRows);
        String datasetChecksum = ResearchSupport.str(dataset.get("checksum"));
        String universeChecksum = ResearchSupport.str(universe.get("checksum"));

        List<Map<String, Object>> batches = new ArrayList<>();
        for (MetricDef def : defs) {
            String inputChecksum = inputChecksum(def, tradeDate, datasetId, datasetChecksum, universeId, universeChecksum, barsChecksum);
            Map<String, Object> existing = factorRepo.findReusableBatch(def.code(), def.version(), def.definitionHash(), tradeDate,
                    datasetId, universeId, ENGINE_VERSION, inputChecksum);
            if (existing != null) { batches.add(batchDetail(existing, true)); continue; }
            try {
                List<Map<String, Object>> values = new ArrayList<>();
                Map<String, BigDecimal> okValues = new LinkedHashMap<>();
                Map<String, Integer> reasonCounts = new LinkedHashMap<>();
                for (String r : VALUE_REASONS) reasonCounts.put(r, 0);
                int missing = 0, invalid = 0;
                for (String code : codes) {
                    List<Map<String, Object>> bs = byCode.getOrDefault(code, List.of());
                    Map<String, Object> tbar = null;
                    for (Map<String, Object> b : bs) {
                        if (tradeDate.equals(ResearchSupport.toLocalDate(b.get("trade_date")))) { tbar = b; break; }
                    }
                    BigDecimal tclose = tbar == null ? null : ResearchSupport.decVal(tbar.get("close"));
                    if (tbar == null) {
                        values.add(invalidValue(code, "MISSING", "NO_BAR_ON_T"));
                        missing++; reasonCounts.merge("NO_BAR_ON_T", 1, Integer::sum);
                        continue;
                    }
                    if (tclose == null || tclose.signum() <= 0) {
                        values.add(invalidValue(code, "INVALID", "INVALID_CLOSE_ON_T"));
                        invalid++; reasonCounts.merge("INVALID_CLOSE_ON_T", 1, Integer::sum);
                        continue;
                    }
                    int validBars = 0;
                    for (Map<String, Object> b : bs) {
                        BigDecimal cl = ResearchSupport.decVal(b.get("close"));
                        if (cl != null && cl.signum() > 0) validBars++;
                    }
                    if (validBars < def.minHistory()) {
                        values.add(invalidValue(code, "MISSING", "INSUFFICIENT_HISTORY"));
                        missing++; reasonCounts.merge("INSUFFICIENT_HISTORY", 1, Integer::sum);
                        continue;
                    }
                    Map<String, Double> calc = FactorCalculator.calc(bs);
                    Double dv = calc.get(def.code());
                    if (dv == null) {
                        values.add(invalidValue(code, "MISSING", "FORMULA_NOT_AVAILABLE"));
                        missing++; reasonCounts.merge("FORMULA_NOT_AVAILABLE", 1, Integer::sum);
                        continue;
                    }
                    if (!Double.isFinite(dv)) {
                        values.add(invalidValue(code, "INVALID", "NON_FINITE_VALUE"));
                        invalid++; reasonCounts.merge("NON_FINITE_VALUE", 1, Integer::sum);
                        continue;
                    }
                    BigDecimal v = BigDecimal.valueOf(dv).setScale(6, RoundingMode.HALF_UP);
                    okValues.put(code, v);
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("code", code); row.put("value", v); row.put("valueStatus", "OK");
                    row.put("reasonCode", null); row.put("anomalyFlagsJson", null);
                    values.add(row);
                }
                FactorAnomalyDetector.Outcome ano = FactorAnomalyDetector.detect(okValues);
                int anomalyCount = 0;
                for (Map<String, Object> v : values) {
                    if (!"OK".equals(v.get("valueStatus"))) continue;
                    List<String> flags = ano.flags().get(ResearchSupport.str(v.get("code")));
                    if (flags != null && !flags.isEmpty()) {
                        v.put("anomalyFlagsJson", ResearchSupport.compactJson(flags)); anomalyCount++;
                    }
                }
                int valueCount = okValues.size();
                BigDecimal coverage = BigDecimal.valueOf(valueCount).divide(BigDecimal.valueOf(universeSize), 6, RoundingMode.HALF_UP);
                LocalDateTime now = ResearchSupport.nowShanghai();
                Timestamp ts = Timestamp.valueOf(now);
                Map<String, Object> row = new LinkedHashMap<>();
                String batchId = "FB-" + ResearchSupport.compactDate(tradeDate) + "-" + ResearchSupport.randomHex12();
                row.put("batch_id", batchId); row.put("metric_code", def.code()); row.put("metric_version", def.version());
                row.put("definition_hash", def.definitionHash()); row.put("trade_date", java.sql.Date.valueOf(tradeDate));
                row.put("dataset_version_id", datasetId); row.put("universe_snapshot_id", universeId);
                row.put("engine_version", ENGINE_VERSION); row.put("input_checksum", inputChecksum);
                row.put("universe_size", universeSize); row.put("value_count", valueCount);
                row.put("missing_count", missing); row.put("invalid_count", invalid); row.put("anomaly_count", anomalyCount);
                row.put("coverage_ratio", coverage);
                row.put("missing_reasons_json", ResearchSupport.compactJson(reasonCounts));
                row.put("stats_json", ResearchSupport.compactJson(ano.stats()));
                row.put("status", "SUCCESS"); row.put("error_code", null); row.put("error_msg", null);
                row.put("started_at", ts); row.put("finished_at", ts); row.put("created_by", operator); row.put("created_at", ts);
                Map<String, Object> wr = writer.writeSuccessIfAbsent(row, values, operator);
                @SuppressWarnings("unchecked") Map<String, Object> written = (Map<String, Object>) wr.get("row");
                batches.add(batchDetail(written, (Boolean) wr.get("reused")));
            } catch (Exception e) {
                String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                if (msg.length() > 500) msg = msg.substring(0, 500);
                LocalDateTime now = ResearchSupport.nowShanghai();
                Timestamp ts = Timestamp.valueOf(now);
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("batch_id", "FB-" + ResearchSupport.compactDate(tradeDate) + "-" + ResearchSupport.randomHex12());
                row.put("metric_code", def.code()); row.put("metric_version", def.version()); row.put("definition_hash", def.definitionHash());
                row.put("trade_date", java.sql.Date.valueOf(tradeDate)); row.put("dataset_version_id", datasetId);
                row.put("universe_snapshot_id", universeId); row.put("engine_version", ENGINE_VERSION); row.put("input_checksum", inputChecksum);
                row.put("universe_size", universeSize); row.put("value_count", 0); row.put("missing_count", 0);
                row.put("invalid_count", 0); row.put("anomaly_count", 0); row.put("coverage_ratio", null);
                row.put("missing_reasons_json", null); row.put("stats_json", null); row.put("status", "FAILED");
                row.put("error_code", "FACTOR_COMPUTE_FAILED"); row.put("error_msg", msg);
                row.put("started_at", ts); row.put("finished_at", ts); row.put("created_by", operator); row.put("created_at", ts);
                try { writer.writeFailed(row); batches.add(batchDetail(row, false)); }
                catch (Exception we) { throw we instanceof RuntimeException re ? re : new RuntimeException(we); }
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("tradeDate", tradeDate.toString()); out.put("datasetVersionId", datasetId);
        out.put("universeSnapshotId", universeId); out.put("engineVersion", ENGINE_VERSION);
        out.put("batches", batches);
        return out;
    }

    private Map<String, Object> invalidValue(String code, String status, String reason) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("code", code); row.put("value", null); row.put("valueStatus", status);
        row.put("reasonCode", reason); row.put("anomalyFlagsJson", null);
        return row;
    }

    private String barsChecksum(List<Map<String, Object>> bars) {
        StringBuilder sb = new StringBuilder("FACTOR_BARS_V1\n");
        for (Map<String, Object> b : bars) {
            BigDecimal close = ResearchSupport.decVal(b.get("close"));
            BigDecimal amount = ResearchSupport.decVal(b.get("amount"));
            sb.append(ResearchSupport.str(b.get("code"))).append('|')
              .append(ResearchSupport.dateStr(b.get("trade_date"))).append('|')
              .append(close == null ? "\\N" : close.toPlainString()).append('|')
              .append(amount == null ? "\\N" : amount.toPlainString()).append('\n');
        }
        return ResearchSupport.sha256Hex(sb.toString());
    }

    private String inputChecksum(MetricDef def, LocalDate tradeDate, String datasetId, String datasetChecksum,
                                 String universeId, String universeChecksum, String barsChecksum) {
        StringBuilder sb = new StringBuilder();
        sb.append("FACTOR_INPUT_V1\n");
        sb.append("metricCode=").append(def.code()).append('\n');
        sb.append("metricVersion=").append(def.version()).append('\n');
        sb.append("definitionHash=").append(def.definitionHash()).append('\n');
        sb.append("engineVersion=").append(ENGINE_VERSION).append('\n');
        sb.append("tradeDate=").append(tradeDate).append('\n');
        sb.append("datasetVersionId=").append(datasetId).append('\n');
        sb.append("datasetChecksum=").append(datasetChecksum == null ? "" : datasetChecksum).append('\n');
        sb.append("universeSnapshotId=").append(universeId).append('\n');
        sb.append("universeChecksum=").append(universeChecksum == null ? "" : universeChecksum).append('\n');
        sb.append("barsChecksum=").append(barsChecksum).append('\n');
        return ResearchSupport.sha256Hex(sb.toString());
    }

    public Map<String, Object> list(String metricCode, String tradeDateRaw, String universeSnapshotId, String datasetVersionId,
                                    String status, Integer limitRaw, Integer offsetRaw) {
        LocalDate tradeDate = ResearchSupport.parseDateOrNull(tradeDateRaw, "tradeDate");
        int limit = ResearchSupport.parseLimit(limitRaw, 20, 200);
        int offset = ResearchSupport.parseOffset(offsetRaw);
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map<String, Object> r : factorRepo.listBatches(metricCode, tradeDate, universeSnapshotId, datasetVersionId, status, limit, offset)) {
            items.add(summary(r));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items); out.put("total", factorRepo.countBatches(metricCode, tradeDate, universeSnapshotId, datasetVersionId, status));
        out.put("limit", limit); out.put("offset", offset);
        return out;
    }

    public Map<String, Object> detail(String batchId) {
        Map<String, Object> r = factorRepo.findBatch(batchId);
        if (r == null) throw ResearchSupport.bad("FACTOR_BATCH_NOT_FOUND", batchId);
        Map<String, Object> out = batchDetail(r, null);
        List<Map<String, Object>> edges = new ArrayList<>();
        for (Map<String, Object> e : factorRepo.lineageEdges(batchId)) {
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
        out.put("lineage", edges);
        return out;
    }

    public Map<String, Object> values(String batchId, String code, String status, Boolean anomalyOnly, Integer limitRaw, Integer offsetRaw) {
        Map<String, Object> b = factorRepo.findBatch(batchId);
        if (b == null) throw ResearchSupport.bad("FACTOR_BATCH_NOT_FOUND", batchId);
        int limit = ResearchSupport.parseLimit(limitRaw, 100, 500);
        int offset = ResearchSupport.parseOffset(offsetRaw);
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map<String, Object> v : factorRepo.values(batchId, code, status, anomalyOnly, limit, offset)) {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("code", ResearchSupport.str(v.get("code")));
            o.put("value", ResearchSupport.decVal(v.get("value")));
            o.put("valueStatus", ResearchSupport.str(v.get("value_status")));
            o.put("reasonCode", ResearchSupport.str(v.get("reason_code")));
            Object flags = ResearchSupport.parseJson(v.get("anomaly_flags_json"), new ObjectMapper());
            o.put("anomalyFlags", flags == null ? List.of() : flags);
            items.add(o);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items); out.put("total", factorRepo.countValues(batchId, code, status, anomalyOnly));
        out.put("limit", limit); out.put("offset", offset);
        return out;
    }

    private Map<String, Object> batchDetail(Map<String, Object> r, Boolean reused) {
        Map<String, Object> out = new LinkedHashMap<>();
        String code = ResearchSupport.str(r.get("metric_code"));
        String ver = ResearchSupport.str(r.get("metric_version"));
        Map<String, Object> vr = factorRepo.findMetricVersion(code, ver);
        boolean verified = vr != null && ResearchSupport.str(r.get("definition_hash")).equals(ResearchSupport.str(vr.get("definition_hash")));
        out.put("batchId", ResearchSupport.str(r.get("batch_id")));
        out.put("metricCode", code);
        out.put("metricName", vr == null ? null : ResearchSupport.str(vr.get("metric_name")));
        out.put("metricVersion", ver);
        out.put("definitionHash", ResearchSupport.str(r.get("definition_hash")));
        out.put("definitionVerified", verified);
        out.put("tradeDate", ResearchSupport.dateStr(r.get("trade_date")));
        out.put("datasetVersionId", ResearchSupport.str(r.get("dataset_version_id")));
        out.put("universeSnapshotId", ResearchSupport.str(r.get("universe_snapshot_id")));
        out.put("engineVersion", ResearchSupport.str(r.get("engine_version")));
        out.put("inputChecksum", ResearchSupport.str(r.get("input_checksum")));
        out.put("universeSize", ResearchSupport.intVal(r.get("universe_size")));
        out.put("valueCount", ResearchSupport.intVal(r.get("value_count")));
        out.put("missingCount", ResearchSupport.intVal(r.get("missing_count")));
        out.put("invalidCount", ResearchSupport.intVal(r.get("invalid_count")));
        out.put("anomalyCount", ResearchSupport.intVal(r.get("anomaly_count")));
        out.put("coverageRatio", ResearchSupport.decVal(r.get("coverage_ratio")));
        out.put("missingReasons", ResearchSupport.parseJson(r.get("missing_reasons_json"), new ObjectMapper()));
        out.put("stats", ResearchSupport.parseJson(r.get("stats_json"), new ObjectMapper()));
        out.put("status", ResearchSupport.str(r.get("status")));
        out.put("errorCode", ResearchSupport.str(r.get("error_code")));
        out.put("errorMsg", ResearchSupport.str(r.get("error_msg")));
        out.put("startedAt", ResearchSupport.iso(r.get("started_at")));
        out.put("finishedAt", ResearchSupport.iso(r.get("finished_at")));
        out.put("createdBy", ResearchSupport.str(r.get("created_by")));
        if (reused != null) out.put("reused", reused);
        return out;
    }

    private Map<String, Object> summary(Map<String, Object> r) {
        Map<String, Object> out = batchDetail(r, null);
        return out;
    }

    public List<Map<String, Object>> latestSummaries(int limit) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> r : factorRepo.listBatches(null, null, null, null, null, limit, 0)) out.add(summary(r));
        return out;
    }

    public long countAll() { return factorRepo.countAllBatches(); }
}