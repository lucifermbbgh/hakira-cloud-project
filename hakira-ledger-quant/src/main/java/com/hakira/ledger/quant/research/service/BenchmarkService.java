package com.hakira.ledger.quant.research.service;

import com.hakira.ledger.quant.research.mapper.ResearchBenchmarkRepository;
import com.hakira.ledger.quant.research.mapper.ResearchDatasetRepository;
import com.hakira.ledger.quant.research.mapper.ResearchIndustryRepository;
import com.hakira.ledger.quant.research.support.IndustryTreeBuilder;
import com.hakira.ledger.quant.research.support.ResearchSupport;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/** PHASE3-07 基准：指数 close-to-close 与行业等权价格收益（只读、不落库、不构成投资建议）。 */
@Service
@RequiredArgsConstructor
public class BenchmarkService {
    private final ResearchBenchmarkRepository repo;
    private final ResearchDatasetRepository datasetRepo;
    private final ResearchIndustryRepository industryRepo;
    private final IndustryService industryService;

    public Map<String, Object> benchmarks() {
        List<Map<String, Object>> indexes = new ArrayList<>();
        Map<String, Object> ew = null;
        for (Map<String, Object> b : repo.listActiveBenchmarks()) {
            if ("INDEX".equals(ResearchSupport.str(b.get("benchmark_type")))) {
                indexes.add(benchmarkItem(b));
            } else if ("INDUSTRY_EQUAL_WEIGHT".equals(ResearchSupport.str(b.get("benchmark_type")))) {
                Map<String, Object> w = new LinkedHashMap<>();
                w.put("benchmarkCode", ResearchSupport.str(b.get("benchmark_code")));
                w.put("benchmarkName", ResearchSupport.str(b.get("benchmark_name")));
                w.put("benchmarkType", ResearchSupport.str(b.get("benchmark_type")));
                w.put("standardCode", ResearchSupport.str(b.get("standard_code")));
                w.put("methodVersion", ResearchSupport.str(b.get("method_version")));
                w.put("weighting", ResearchSupport.str(b.get("weighting")));
                w.put("formula", "mean(close_t/pre_close_t - 1) over as-of industry subtree eligible members");
                w.put("sourceTable", ResearchSupport.str(b.get("source_table")));
                w.put("isPoc", ResearchSupport.bool(b.get("is_poc"))); w.put("isOfficial", ResearchSupport.bool(b.get("is_official")));
                w.put("status", ResearchSupport.str(b.get("status")));
                ew = w;
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("indexes", indexes); out.put("industryEqualWeight", ew);
        return out;
    }

    private Map<String, Object> benchmarkItem(Map<String, Object> b) {
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("benchmarkCode", ResearchSupport.str(b.get("benchmark_code")));
        o.put("benchmarkName", ResearchSupport.str(b.get("benchmark_name")));
        o.put("benchmarkType", ResearchSupport.str(b.get("benchmark_type")));
        o.put("indexCode", ResearchSupport.str(b.get("index_code")));
        o.put("methodVersion", ResearchSupport.str(b.get("method_version")));
        o.put("sourceTable", ResearchSupport.str(b.get("source_table")));
        o.put("isPoc", ResearchSupport.bool(b.get("is_poc"))); o.put("isOfficial", ResearchSupport.bool(b.get("is_official")));
        o.put("status", ResearchSupport.str(b.get("status")));
        return o;
    }

    public Map<String, Object> series(String benchmarkCode, String datasetVersionId, String fromRaw, String toRaw) {
        Map<String, Object> b = repo.benchmarkByCode(benchmarkCode);
        if (b == null || !"ACTIVE".equals(ResearchSupport.str(b.get("status")))
                || !"INDEX".equals(ResearchSupport.str(b.get("benchmark_type")))) {
            throw ResearchSupport.bad("BENCHMARK_NOT_FOUND", benchmarkCode);
        }
        Map<String, Object> ds = requireDataset(datasetVersionId);
        LocalDate[] range = range(ds, fromRaw, toRaw);
        LocalDate from = range[0], to = range[1];
        LocalDate asOf = ResearchSupport.toLocalDate(ds.get("as_of_date"));
        List<LocalDate> days = repo.openDays(from, to);
        String indexCode = ResearchSupport.str(b.get("index_code"));
        TreeMap<LocalDate, BigDecimal> closes = new TreeMap<>();
        for (Map<String, Object> r : repo.indexBars(indexCode, ResearchSupport.toLocalDate(ds.get("date_from")), asOf)) {
            closes.put(ResearchSupport.toLocalDate(r.get("trade_date")), ResearchSupport.decVal(r.get("close")));
        }
        List<Map<String, Object>> items = new ArrayList<>();
        int ok = 0, missing = 0;
        for (LocalDate t : days) {
            Map<String, Object> it = new LinkedHashMap<>();
            it.put("tradeDate", t.toString());
            BigDecimal close = closes.get(t);
            it.put("close", close);
            BigDecimal ret = null; String status; String reason = null;
            if (!closes.containsKey(t)) { status = "MISSING"; reason = "NO_INDEX_BAR"; }
            else if (close == null || close.signum() <= 0) { status = "MISSING"; reason = "NULL_CLOSE"; }
            else {
                Map.Entry<LocalDate, BigDecimal> prev = closes.lowerEntry(t);
                BigDecimal p = prev == null ? null : prev.getValue();
                if (p == null || p.signum() <= 0) { status = "MISSING"; reason = "NO_PREV_CLOSE"; }
                else { ret = close.divide(p, MathContext.DECIMAL128).subtract(BigDecimal.ONE).setScale(12, RoundingMode.HALF_UP); status = "OK"; ok++; }
            }
            if ("MISSING".equals(status)) missing++;
            it.put("dailyReturn", ret); it.put("status", status); it.put("reasonCode", reason);
            items.add(it);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("benchmarkCode", ResearchSupport.str(b.get("benchmark_code")));
        out.put("benchmarkName", ResearchSupport.str(b.get("benchmark_name")));
        out.put("benchmarkType", "INDEX");
        out.put("methodVersion", ResearchSupport.str(b.get("method_version")));
        out.put("datasetVersionId", datasetVersionId); out.put("from", from.toString()); out.put("to", to.toString());
        out.put("source", ResearchSupport.str(b.get("source_table")));
        out.put("isPoc", ResearchSupport.bool(b.get("is_poc")));
        out.put("limitations", List.of("PUBLIC_POC_INDEX_DATA_NOT_LICENSED", "INDEX_PRICE_RETURN_NO_DIVIDENDS", "NOT_INVESTABLE_REFERENCE"));
        out.put("items", items);
        Map<String, Object> sum = new LinkedHashMap<>(); sum.put("days", days.size()); sum.put("okDays", ok); sum.put("missingDays", missing);
        out.put("summary", sum);
        return out;
    }

    public Map<String, Object> industryEqualWeight(String industryCodeRaw, String standardCodeRaw, String datasetVersionId,
                                                    String industrySnapshotId, String fromRaw, String toRaw) {
        String industryCode = ResearchSupport.trimToNull(industryCodeRaw);
        if (industryCode == null) throw ResearchSupport.bad("INVALID_UNIVERSE_REQUEST", "industryCode 必填");
        String standard = standardCodeRaw == null || standardCodeRaw.isBlank() ? IndustryService.DEFAULT_STANDARD : standardCodeRaw.trim();
        Map<String, Object> ds = requireDataset(datasetVersionId);
        LocalDate[] range = range(ds, fromRaw, toRaw);
        LocalDate from = range[0], to = range[1];
        LocalDate asOf = ResearchSupport.toLocalDate(ds.get("as_of_date"));
        List<LocalDate> days = repo.openDays(from, to);
        Map<String, Object> explicitSnap = null;
        if (industrySnapshotId != null && !industrySnapshotId.isBlank()) {
            explicitSnap = industryRepo.snapshotById(industrySnapshotId.trim());
            if (explicitSnap == null) throw ResearchSupport.bad("INDUSTRY_SNAPSHOT_NOT_FOUND", industrySnapshotId);
            if (!standard.equals(ResearchSupport.str(explicitSnap.get("standard_code")))) throw ResearchSupport.bad("BENCHMARK_NOT_FOUND", "snapshot standard mismatch");
            LocalDate sAsOf = ResearchSupport.toLocalDate(explicitSnap.get("as_of_date"));
            if (sAsOf != null && sAsOf.isAfter(from)) throw ResearchSupport.bad("INDUSTRY_SNAPSHOT_FUTURE", industrySnapshotId);
        }
        List<Map<String, Object>> snaps = explicitSnap != null ? List.of(explicitSnap)
                : industryRepo.listSnapshots(standard, "PUBLISHED", 1000, 0);

        // 需要各日解析快照 + 子树；缓存快照→forest/subtree
        Map<String, Map<String, Object>> snapById = new LinkedHashMap<>();
        for (Map<String, Object> s : snaps) snapById.put(ResearchSupport.str(s.get("snapshot_id")), s);
        Map<String, IndustryTreeBuilder.Forest> forestCache = new LinkedHashMap<>();
        Map<String, TreeSet<String>> subtreeCache = new LinkedHashMap<>();
        List<LocalDate> snapAsOfs = new ArrayList<>(); for (Map<String,Object> s : snaps) snapAsOfs.add(ResearchSupport.toLocalDate(s.get("as_of_date")));

        TreeSet<String> unionCodes = new TreeSet<>();
        String industryName = null;
        List<Map<String, Object>> resolvedPerDay = new ArrayList<>();
        for (LocalDate t : days) {
            Map<String, Object> snap = null;
            if (explicitSnap != null) snap = explicitSnap;
            else { for (int i = 0; i < snaps.size(); i++) { LocalDate sa = snapAsOfs.get(i); if (sa != null && !sa.isAfter(t)) { snap = snaps.get(i); break; } } }
            resolvedPerDay.add(snap);
            if (snap == null) continue;
            String sid = ResearchSupport.str(snap.get("snapshot_id"));
            IndustryTreeBuilder.Forest f = forestCache.get(sid);
            if (f == null) { f = industryService.buildForest(snap); forestCache.put(sid, f); }
            TreeSet<String> sub = subtreeCache.get(sid);
            if (sub == null) {
                sub = new TreeSet<>();
                if (f.validCodes.contains(industryCode)) {
                    Set<String> nodeCodes = f.subtreeCodes(industryCode, true);
                    for (Map<String, Object> m : industryRepo.members(sid, new ArrayList<>(nodeCodes))) {
                        String mc = ResearchSupport.str(m.get("code"));
                        if (mc != null) sub.add(mc);
                    }
                }
                subtreeCache.put(sid, sub);
                IndustryTreeBuilder.Node nd = f.nodesByCode.get(industryCode);
                if (nd != null && industryName == null) industryName = nd.name();
            }
            unionCodes.addAll(sub);
        }

        Map<LocalDate, Map<String, Map<String, Object>>> barsByDate = new LinkedHashMap<>();
        if (!unionCodes.isEmpty()) {
            for (Map<String, Object> row : repo.stockBarsForCodes(new ArrayList<>(unionCodes), from, to)) {
                LocalDate d = ResearchSupport.toLocalDate(row.get("trade_date"));
                barsByDate.computeIfAbsent(d, k -> new LinkedHashMap<>()).put(ResearchSupport.str(row.get("code")), row);
            }
        }

        List<Map<String, Object>> items = new ArrayList<>();
        int ok = 0, missing = 0;
        for (int di = 0; di < days.size(); di++) {
            LocalDate t = days.get(di);
            Map<String, Object> snap = resolvedPerDay.get(di);
            Map<String, Object> it = new LinkedHashMap<>();
            it.put("tradeDate", t.toString());
            BigDecimal ret = null; String status; String reason = null;
            int eligible = 0; int subtree = 0; BigDecimal coverage = null;
            String sid = null; String sasof = null;
            if (snap == null) { status = "MISSING"; reason = "INDUSTRY_SNAPSHOT_NOT_AVAILABLE"; }
            else {
                sid = ResearchSupport.str(snap.get("snapshot_id")); sasof = ResearchSupport.dateStr(snap.get("as_of_date"));
                IndustryTreeBuilder.Forest f = forestCache.get(sid);
                IndustryTreeBuilder.Node node = f.nodesByCode.get(industryCode);
                if (node == null) { status = "MISSING"; reason = "INDUSTRY_CODE_NOT_FOUND_IN_SNAPSHOT"; }
                else if (!f.validCodes.contains(industryCode)) { status = "MISSING"; reason = "INDUSTRY_CODE_NOT_REACHABLE"; }
                else {
                    TreeSet<String> sub = subtreeCache.get(sid);
                    subtree = sub.size();
                    if (subtree == 0) { status = "MISSING"; reason = "NO_SUBTREE_MEMBERS"; }
                    else {
                        Map<String, Map<String, Object>> bars = barsByDate.getOrDefault(t, Map.of());
                        BigDecimal sum = BigDecimal.ZERO;
                        for (String c : sub) {
                            Map<String, Object> bar = bars.get(c);
                            if (bar == null) continue;
                            BigDecimal cl = ResearchSupport.decVal(bar.get("close"));
                            BigDecimal pc = ResearchSupport.decVal(bar.get("pre_close"));
                            String st = ResearchSupport.str(bar.get("trade_status"));
                            if (cl == null || cl.signum() <= 0 || pc == null || pc.signum() <= 0 || "SUSPENDED".equals(st)) continue;
                            sum = sum.add(cl.divide(pc, MathContext.DECIMAL128).subtract(BigDecimal.ONE));
                            eligible++;
                        }
                        if (eligible == 0) { status = "MISSING"; reason = "NO_ELIGIBLE_MEMBER"; coverage = BigDecimal.ZERO.setScale(6); }
                        else {
                            ret = sum.divide(BigDecimal.valueOf(eligible), MathContext.DECIMAL128).setScale(12, RoundingMode.HALF_UP);
                            coverage = BigDecimal.valueOf(eligible).divide(BigDecimal.valueOf(subtree), 6, RoundingMode.HALF_UP);
                            status = "OK"; ok++;
                        }
                    }
                }
            }
            if ("MISSING".equals(status)) missing++;
            it.put("dailyReturn", ret); it.put("eligibleCount", eligible); it.put("subtreeMemberCount", subtree);
            it.put("coverageRatio", coverage); it.put("industrySnapshotId", sid); it.put("industrySnapshotAsOfDate", sasof);
            it.put("status", status); it.put("reasonCode", reason);
            items.add(it);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("industryCode", industryCode); out.put("industryName", industryName); out.put("standardCode", standard);
        out.put("benchmarkType", "INDUSTRY_EQUAL_WEIGHT"); out.put("methodVersion", "INDUSTRY_EW_DAILY_V1");
        out.put("datasetVersionId", datasetVersionId); out.put("from", from.toString()); out.put("to", to.toString());
        out.put("limitations", List.of("NOT_INVESTABLE_REFERENCE", "INDUSTRY_EQUAL_WEIGHT_DAILY", "PRICE_RETURN_USES_PRE_CLOSE",
                "NO_TRADING_COST", "NO_DIVIDEND_ADJUSTMENT", "ASOF_SNAPSHOT_PER_DAY"));
        out.put("items", items);
        Map<String, Object> sum = new LinkedHashMap<>(); sum.put("days", days.size()); sum.put("okDays", ok); sum.put("missingDays", missing);
        out.put("summary", sum);
        return out;
    }

    private Map<String, Object> requireDataset(String id) {
        if (id == null || id.isBlank()) throw ResearchSupport.bad("DATASET_VERSION_NOT_FOUND", "datasetVersionId 必填");
        Map<String, Object> ds = datasetRepo.findVersion(id);
        if (ds == null) throw ResearchSupport.bad("DATASET_VERSION_NOT_FOUND", id);
        if (!"PUBLISHED".equals(ResearchSupport.str(ds.get("status")))
                || "FAIL".equals(ResearchSupport.str(ds.get("quality_status")))) {
            throw ResearchSupport.bad("DATASET_VERSION_NOT_PUBLISHED", id);
        }
        return ds;
    }

    private LocalDate[] range(Map<String, Object> ds, String fromRaw, String toRaw) {
        LocalDate dsFrom = ResearchSupport.toLocalDate(ds.get("date_from"));
        LocalDate dsTo = ResearchSupport.toLocalDate(ds.get("as_of_date"));
        LocalDate from = fromRaw == null || fromRaw.isBlank() ? dsFrom : ResearchSupport.parseDate(fromRaw, "from");
        LocalDate to = toRaw == null || toRaw.isBlank() ? dsTo : ResearchSupport.parseDate(toRaw, "to");
        if (from == null || to == null || from.isAfter(to) || (dsFrom != null && from.isBefore(dsFrom)) || (dsTo != null && to.isAfter(dsTo))) {
            throw ResearchSupport.bad("BENCHMARK_RANGE_INVALID", "from/to 必须在 dataset 范围 [" + dsFrom + "," + dsTo + "] 且 from<=to");
        }
        return new LocalDate[]{from, to};
    }
}
