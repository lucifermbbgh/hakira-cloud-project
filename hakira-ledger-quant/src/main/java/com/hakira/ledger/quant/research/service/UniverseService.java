package com.hakira.ledger.quant.research.service;

import com.hakira.ledger.quant.research.dto.UniverseCreateRequest;
import com.hakira.ledger.quant.research.mapper.ResearchAuditRepository;
import com.hakira.ledger.quant.research.mapper.ResearchDatasetRepository;
import com.hakira.ledger.quant.research.mapper.ResearchIndustryRepository;
import com.hakira.ledger.quant.research.mapper.ResearchUniverseRepository;
import com.hakira.ledger.quant.research.support.IndustryTreeBuilder;
import com.hakira.ledger.quant.research.support.ResearchSupport;
import com.hakira.ledger.quant.research.support.UniverseFilterEngine;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/** PHASE3-07 UniverseSnapshot：确定性过滤/排除汇总/checksum/冻结/幂等创建/详情。 */
@Service
@RequiredArgsConstructor
public class UniverseService {
    private final ResearchUniverseRepository repo;
    private final ResearchDatasetRepository datasetRepo;
    private final ResearchIndustryRepository industryRepo;
    private final ResearchAuditRepository auditRepo;
    private final IndustryService industryService;

    private record NormalizedFilters(boolean requireBarOnT, Set<String> excludeTradeStatuses,
                                     Set<String> markets, Set<String> boards, BigDecimal minAvgAmount20,
                                     String canonicalJson, Map<String, Object> map) {}

    @Transactional
    public Map<String, Object> create(UniverseCreateRequest req, String operator) {
        if (req == null) throw ResearchSupport.bad("INVALID_UNIVERSE_REQUEST", "请求体必填");
        String kind = ResearchSupport.trimToNull(req.getUniverseKind());
        if (!"ALL_A_SHARE".equals(kind) && !"INDUSTRY".equals(kind)) {
            throw ResearchSupport.bad("INVALID_UNIVERSE_REQUEST", "universeKind 仅 ALL_A_SHARE/INDUSTRY");
        }
        LocalDate asOf = ResearchSupport.parseDate(req.getAsOfDate(), "asOfDate");
        String datasetId = ResearchSupport.trimToNull(req.getDatasetVersionId());
        if (datasetId == null) throw ResearchSupport.bad("INVALID_UNIVERSE_REQUEST", "datasetVersionId 必填");
        Map<String, Object> dataset = datasetRepo.findVersion(datasetId);
        if (dataset == null) throw ResearchSupport.bad("DATASET_VERSION_NOT_FOUND", datasetId);
        if (!"PUBLISHED".equals(ResearchSupport.str(dataset.get("status")))
                || "FAIL".equals(ResearchSupport.str(dataset.get("quality_status")))) {
            throw ResearchSupport.bad("DATASET_VERSION_NOT_PUBLISHED", datasetId);
        }
        LocalDate dsAsOf = ResearchSupport.toLocalDate(dataset.get("as_of_date"));
        if (!asOf.equals(dsAsOf)) throw ResearchSupport.bad("UNIVERSE_ASOF_MISMATCH", "dataset.asOfDate=" + dsAsOf);
        NormalizedFilters flt = normalizeFilters(req.getFilters());

        Map<String, Object> snap = null;
        IndustryTreeBuilder.Forest forest = null;
        String industryCode = ResearchSupport.trimToNull(req.getIndustryCode());
        boolean includeDesc = req.getIncludeDescendants() == null || req.getIncludeDescendants();
        Map<String, String> memberIndustry = new LinkedHashMap<>();
        List<String> baseCodes = new ArrayList<>();
        Set<String> industryBase = new HashSet<>();
        if ("ALL_A_SHARE".equals(kind)) {
            if (industryCode != null || ResearchSupport.trimToNull(req.getIndustrySnapshotId()) != null) {
                throw ResearchSupport.bad("INVALID_UNIVERSE_REQUEST", "ALL_A_SHARE 不接受行业字段");
            }
        } else {
            if (industryCode == null) throw ResearchSupport.bad("INVALID_UNIVERSE_REQUEST", "INDUSTRY 需要 industryCode");
            snap = industryService.resolveForCreation(req.getStandardCode(), asOf, req.getIndustrySnapshotId());
            forest = industryService.buildForest(snap);
            IndustryTreeBuilder.Node node = forest.nodesByCode.get(industryCode);
            if (node == null) throw ResearchSupport.bad("INDUSTRY_CODE_NOT_FOUND", industryCode);
            if (!forest.validCodes.contains(industryCode)) throw ResearchSupport.bad("INDUSTRY_CODE_NOT_REACHABLE", industryCode);
            Set<String> subtreeNodes = forest.subtreeCodes(industryCode, includeDesc);
            String snapId = ResearchSupport.str(snap.get("snapshot_id"));
            for (Map<String, Object> m : industryRepo.members(snapId, new ArrayList<>(subtreeNodes))) {
                String mc = ResearchSupport.str(m.get("code"));
                memberIndustry.put(mc, ResearchSupport.str(m.get("industry_code")));
                baseCodes.add(mc);
            }
        }

        Map<String, Object> instrumentRows = new LinkedHashMap<>();
        Map<String, UniverseFilterEngine.Instrument> instruments = new LinkedHashMap<>();
        for (Map<String, Object> i : repo.allInstruments()) {
            String c = ResearchSupport.str(i.get("code"));
            instruments.put(c, new UniverseFilterEngine.Instrument(c, ResearchSupport.str(i.get("name")),
                    ResearchSupport.str(i.get("market")), ResearchSupport.str(i.get("board")), ResearchSupport.str(i.get("asset_type"))));
            instrumentRows.put(c, i);
        }
        if ("ALL_A_SHARE".equals(kind)) {
            List<String> stockCodes = new ArrayList<>();
            for (Map.Entry<String, UniverseFilterEngine.Instrument> e : instruments.entrySet()) {
                if ("STOCK".equals(e.getValue().assetType())) stockCodes.add(e.getKey());
            }
            baseCodes.addAll(stockCodes);
        }

        Set<String> barOnT = new HashSet<>();
        Map<String, String> tradeStatusOnT = new LinkedHashMap<>();
        for (Map<String, Object> b : repo.barsForDate(asOf)) {
            String c = ResearchSupport.str(b.get("code"));
            barOnT.add(c); tradeStatusOnT.put(c, ResearchSupport.str(b.get("trade_status")));
        }

        List<LocalDate> days20 = null;
        Map<String, Map<LocalDate, BigDecimal>> amounts20 = null;
        if (flt.minAvgAmount20() != null) {
            days20 = repo.recentOpenDays(asOf, 20);
            if (days20.size() < 20) throw ResearchSupport.bad("FILTER_LOOKBACK_INSUFFICIENT", "不足 20 个开市日");
            LocalDate earliest = days20.get(days20.size() - 1);
            LocalDate dsFrom = ResearchSupport.toLocalDate(dataset.get("date_from"));
            if (dsFrom != null && earliest.isBefore(dsFrom)) throw ResearchSupport.bad("FILTER_LOOKBACK_INSUFFICIENT", "dataset range 不足 20 个开市日");
            amounts20 = new LinkedHashMap<>();
            for (Map<String, Object> a : repo.amountsForDays(days20)) {
                String c = ResearchSupport.str(a.get("code"));
                LocalDate d = ResearchSupport.toLocalDate(a.get("trade_date"));
                amounts20.computeIfAbsent(c, k -> new LinkedHashMap<>()).put(d, ResearchSupport.decVal(a.get("amount")));
            }
        }

        UniverseFilterEngine.Filters engineFilters = new UniverseFilterEngine.Filters(
                flt.requireBarOnT(), flt.excludeTradeStatuses(), flt.markets(), flt.boards(), flt.minAvgAmount20());
        UniverseFilterEngine.Result res = UniverseFilterEngine.apply(baseCodes, instruments, memberIndustry,
                barOnT, tradeStatusOnT, amounts20, days20, engineFilters);

        String snapshotId = snap == null ? null : ResearchSupport.str(snap.get("snapshot_id"));
        String industrySnapshotIdOut = snapshotId;
        String canonical = flt.canonicalJson();
        StringBuilder sb = new StringBuilder();
        sb.append("UNIVERSE_V1\n");
        sb.append("universeKind=").append(kind).append('\n');
        sb.append("asOfDate=").append(asOf).append('\n');
        sb.append("datasetVersionId=").append(datasetId).append('\n');
        sb.append("industrySnapshotId=").append(snapshotId == null ? "" : snapshotId).append('\n');
        sb.append("industryCode=").append(industryCode == null ? "" : industryCode).append('\n');
        sb.append("includeDescendants=").append(includeDesc ? 1 : 0).append('\n');
        sb.append("filters=").append(canonical).append('\n');
        for (Map<String, Object> it : res.items()) sb.append("code|").append(it.get("code")).append('\n');
        String checksum = ResearchSupport.sha256Hex(sb.toString());
        String universeId = "US-" + ResearchSupport.compactDate(asOf) + "-" + checksum.substring(0, 12);

        Map<String, Object> existing = repo.findByChecksum(checksum);
        if (existing != null) {
            Map<String, Object> out = detailByRow(existing);
            out.put("reused", true);
            return out;
        }

        List<String> limitations = new ArrayList<>();
        limitations.add("LIST_DATE_UNAVAILABLE");
        limitations.add("INSTRUMENT_STATUS_NOT_HISTORICAL");
        if ("ALL_A_SHARE".equals(kind)) limitations.add("SURVIVORSHIP_BIAS_RISK");
        if ("INDUSTRY".equals(kind) && snap != null && !ResearchSupport.bool(snap.get("is_official"))) limitations.add("INDUSTRY_SNAPSHOT_NON_OFFICIAL");
        if (flt.requireBarOnT() || !flt.excludeTradeStatuses().isEmpty() || flt.minAvgAmount20() != null) limitations.add("DAILY_BAR_NO_VISIBLE_AT");
        if (flt.minAvgAmount20() != null) limitations.add("AMOUNT20_FILTER_USES_DATASET_RANGE");
        if (snap != null) {
            LocalDate cap = ResearchSupport.toLocalDate(snap.get("captured_at"));
            if (cap != null && cap.isAfter(asOf)) limitations.add("INDUSTRY_SNAPSHOT_CAPTURED_AFTER_ASOF");
        }

        LocalDateTime now = ResearchSupport.nowShanghai();
        Timestamp ts = Timestamp.valueOf(now);
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("universe_snapshot_id", universeId);
        row.put("universe_kind", kind);
        row.put("as_of_date", java.sql.Date.valueOf(asOf));
        row.put("dataset_version_id", datasetId);
        row.put("industry_snapshot_id", industrySnapshotIdOut);
        row.put("industry_code", industryCode);
        row.put("include_descendants", includeDesc ? 1 : 0);
        row.put("filters_json", canonical);
        row.put("checksum", checksum);
        row.put("checksum_version", "UNIVERSE_V1");
        row.put("base_count", res.baseCount());
        row.put("code_count", res.codeCount());
        row.put("excluded_count", res.excludedCount());
        row.put("excluded_summary_json", ResearchSupport.compactJson(res.excludedSummary()));
        row.put("limitations_json", ResearchSupport.compactJson(limitations));
        row.put("status", "PUBLISHED");
        row.put("created_by", operator);
        row.put("created_at", ts);
        row.put("frozen_at", ts);
        repo.insertHeader(row);
        repo.insertItems(universeId, res.items());
        auditRepo.insertLineage("UNIVERSE_SNAPSHOT", universeId, "DATASET_VERSION", datasetId, "DERIVED_FROM", "RESEARCH_UNIVERSE_BUILD", null);
        if (snapshotId != null) {
            auditRepo.insertLineage("UNIVERSE_SNAPSHOT", universeId, "INDUSTRY_SNAPSHOT", snapshotId, "DERIVED_FROM", "RESEARCH_UNIVERSE_BUILD", null);
        }
        String detail = "kind=" + kind + ";asOfDate=" + asOf + ";codeCount=" + res.codeCount() + ";excludedCount=" + res.excludedCount() + ";checksum=" + checksum.substring(0, 12);
        auditRepo.insertAudit("QUANT_UNIVERSE_CREATE", operator, "UNIVERSE_SNAPSHOT", universeId, detail);
        Map<String, Object> out = detailByRow(row);
        out.put("reused", false);
        return out;
    }

    private NormalizedFilters normalizeFilters(Map<String, Object> raw) {
        Set<String> allowed = Set.of("requireBarOnT", "excludeTradeStatuses", "markets", "boards", "minAvgAmount20");
        Map<String, Object> in = raw == null ? Map.of() : raw;
        for (String k : in.keySet()) if (!allowed.contains(k)) throw ResearchSupport.bad("UNSUPPORTED_FILTER:" + k, "不支持的过滤键");
        boolean requireBar = true;
        if (in.containsKey("requireBarOnT") && in.get("requireBarOnT") != null) {
            Object v = in.get("requireBarOnT");
            if (v instanceof Boolean b) requireBar = b;
            else if (v instanceof String s && (s.equalsIgnoreCase("true") || s.equalsIgnoreCase("false"))) requireBar = Boolean.parseBoolean(s);
            else throw ResearchSupport.bad("INVALID_UNIVERSE_REQUEST", "requireBarOnT 应为 boolean");
        }
        Set<String> statuses = normalizeStringSet(in.get("excludeTradeStatuses"), "excludeTradeStatuses", true);
        if (statuses == null) statuses = new TreeSet<>();
        Set<String> markets = normalizeStringSet(in.get("markets"), "markets", false);
        Set<String> boards = normalizeStringSet(in.get("boards"), "boards", false);
        BigDecimal minAvg = null; String minAvgStr = null;
        if (in.get("minAvgAmount20") != null) {
            Object v = in.get("minAvgAmount20");
            if (!(v instanceof Number) && !(v instanceof String)) throw ResearchSupport.bad("INVALID_UNIVERSE_REQUEST", "minAvgAmount20 应为数字");
            try { minAvg = new BigDecimal(String.valueOf(v)); } catch (Exception e) { throw ResearchSupport.bad("INVALID_UNIVERSE_REQUEST", "minAvgAmount20 应为数字"); }
            if (minAvg.signum() < 0) throw ResearchSupport.bad("INVALID_UNIVERSE_REQUEST", "minAvgAmount20 不能为负");
            if (minAvg.stripTrailingZeros().scale() > 2) throw ResearchSupport.bad("INVALID_UNIVERSE_REQUEST", "minAvgAmount20 最多 2 位小数");
            minAvgStr = minAvg.stripTrailingZeros().toPlainString();
            if (minAvgStr.isEmpty()) minAvgStr = "0";
        }
        Map<String, Object> canon = new TreeMap<>();
        canon.put("boards", boards == null || boards.isEmpty() ? null : new ArrayList<>(boards));
        canon.put("excludeTradeStatuses", new ArrayList<>(statuses));
        canon.put("markets", markets == null || markets.isEmpty() ? null : new ArrayList<>(markets));
        canon.put("minAvgAmount20", minAvgStr);
        canon.put("requireBarOnT", requireBar);
        String canonical = ResearchSupport.canonicalJson(canon);
        return new NormalizedFilters(requireBar, statuses, markets == null || markets.isEmpty() ? null : markets,
                boards == null || boards.isEmpty() ? null : boards, minAvg, canonical, canon);
    }

    private Set<String> normalizeStringSet(Object v, String field, boolean statusEnum) {
        if (v == null) return null;
        if (!(v instanceof List<?> l)) throw ResearchSupport.bad("INVALID_UNIVERSE_REQUEST", field + " 应为字符串数组");
        Set<String> out = new TreeSet<>();
        for (Object o : l) {
            if (!(o instanceof String s) || s.isBlank()) throw ResearchSupport.bad("INVALID_UNIVERSE_REQUEST", field + " 元素应为非空字符串");
            String t = s.trim();
            if (statusEnum && !Set.of("NORMAL", "LIMIT_UP", "LIMIT_DOWN", "SUSPENDED").contains(t)) {
                throw ResearchSupport.bad("INVALID_UNIVERSE_REQUEST", field + " 非法状态 " + t);
            }
            out.add(t);
        }
        return out;
    }

    public Map<String, Object> list(String datasetVersionId, String asOfRaw, String industryCode, Integer limitRaw, Integer offsetRaw) {
        LocalDate asOf = ResearchSupport.parseDateOrNull(asOfRaw, "asOfDate");
        int limit = ResearchSupport.parseLimit(limitRaw, 20, 200);
        int offset = ResearchSupport.parseOffset(offsetRaw);
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map<String, Object> r : repo.list(datasetVersionId, asOf, industryCode, limit, offset)) items.add(summary(r));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items); out.put("total", repo.count(datasetVersionId, asOf, industryCode));
        out.put("limit", limit); out.put("offset", offset);
        return out;
    }

    public Map<String, Object> detail(String id) {
        Map<String, Object> r = repo.findById(id);
        if (r == null) throw ResearchSupport.bad("UNIVERSE_SNAPSHOT_NOT_FOUND", id);
        return detailByRow(r);
    }

    public Map<String, Object> items(String id, String code, String industryCode, Integer limitRaw, Integer offsetRaw) {
        Map<String, Object> r = repo.findById(id);
        if (r == null) throw ResearchSupport.bad("UNIVERSE_SNAPSHOT_NOT_FOUND", id);
        int limit = ResearchSupport.parseLimit(limitRaw, 100, 500);
        int offset = ResearchSupport.parseOffset(offsetRaw);
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map<String, Object> it : repo.items(id, code, industryCode, limit, offset)) {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("code", ResearchSupport.str(it.get("code")));
            o.put("name", ResearchSupport.str(it.get("name")));
            o.put("market", ResearchSupport.str(it.get("market")));
            o.put("board", ResearchSupport.str(it.get("board")));
            o.put("industryCode", ResearchSupport.str(it.get("industry_code")));
            items.add(o);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items); out.put("total", repo.countItems(id, code, industryCode));
        out.put("limit", limit); out.put("offset", offset);
        return out;
    }

    private Map<String, Object> summary(Map<String, Object> r) {
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("universeSnapshotId", ResearchSupport.str(r.get("universe_snapshot_id")));
        o.put("universeKind", ResearchSupport.str(r.get("universe_kind")));
        o.put("asOfDate", ResearchSupport.dateStr(r.get("as_of_date")));
        o.put("datasetVersionId", ResearchSupport.str(r.get("dataset_version_id")));
        o.put("industrySnapshotId", ResearchSupport.str(r.get("industry_snapshot_id")));
        o.put("industryCode", ResearchSupport.str(r.get("industry_code")));
        o.put("includeDescendants", ResearchSupport.bool(r.get("include_descendants")));
        o.put("filters", ResearchSupport.parseJson(r.get("filters_json"), new com.fasterxml.jackson.databind.ObjectMapper()));
        o.put("checksum", ResearchSupport.str(r.get("checksum")));
        o.put("codeCount", ResearchSupport.intVal(r.get("code_count")));
        o.put("excludedCount", ResearchSupport.intVal(r.get("excluded_count")));
        o.put("createdBy", ResearchSupport.str(r.get("created_by")));
        o.put("frozenAt", ResearchSupport.iso(r.get("frozen_at")));
        o.put("createdAt", ResearchSupport.iso(r.get("created_at")));
        return o;
    }

    private Map<String, Object> detailByRow(Map<String, Object> r) {
        String id = ResearchSupport.str(r.get("universe_snapshot_id"));
        Map<String, Object> out = summary(r);
        out.put("checksumVersion", ResearchSupport.str(r.get("checksum_version")));
        out.put("baseCount", ResearchSupport.intVal(r.get("base_count")));
        out.put("excludedSummary", ResearchSupport.parseJson(r.get("excluded_summary_json"), new com.fasterxml.jackson.databind.ObjectMapper()));
        out.put("limitations", ResearchSupport.parseJson(r.get("limitations_json"), new com.fasterxml.jackson.databind.ObjectMapper()));
        out.put("status", ResearchSupport.str(r.get("status")));
        String dsId = ResearchSupport.str(r.get("dataset_version_id"));
        Map<String, Object> ds = dsId == null ? null : datasetRepo.findVersion(dsId);
        if (ds != null) {
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("datasetVersionId", dsId); d.put("asOfDate", ResearchSupport.dateStr(ds.get("as_of_date")));
            d.put("checksum", ResearchSupport.str(ds.get("checksum"))); d.put("qualityStatus", ResearchSupport.str(ds.get("quality_status")));
            out.put("dataset", d);
        } else out.put("dataset", null);
        String indId = ResearchSupport.str(r.get("industry_snapshot_id"));
        Map<String, Object> ind = indId == null ? null : industryRepo.snapshotById(indId);
        if (ind != null) {
            Map<String, Object> mi = new LinkedHashMap<>();
            mi.put("standardCode", ResearchSupport.str(ind.get("standard_code")));
            mi.put("snapshotId", indId);
            mi.put("asOfDate", ResearchSupport.dateStr(ind.get("as_of_date")));
            mi.put("authority", ResearchSupport.str(ind.get("authority")));
            mi.put("isOfficial", ResearchSupport.bool(ind.get("is_official")));
            mi.put("isPoc", ResearchSupport.bool(ind.get("is_poc")));
            mi.put("licenseNote", ResearchSupport.str(ind.get("license_note")));
            out.put("industry", mi);
        } else out.put("industry", null);
        return out;
    }

    public List<Map<String, Object>> latestSummaries(int limit) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> r : repo.list(null, null, null, limit, 0)) out.add(summary(r));
        return out;
    }

    public long countAll() { return repo.countAll(); }
}
