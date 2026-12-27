package com.hakira.ledger.quant.research.r2.service;

import com.hakira.ledger.quant.research.mapper.ResearchAuditRepository;
import com.hakira.ledger.quant.research.mapper.ResearchFactorRepository;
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

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** PHASE3-08 BacktestRun：请求校验、inputChecksum、幂等/复跑、详情与 equity/trades/positions 读。 */
@Service
@RequiredArgsConstructor
public class BacktestService {
    private static final String CODE = "INVALID_BACKTEST_REQUEST";
    private static final BigDecimal MAX_DECIMAL = new BigDecimal("1000000000000000");
    private final R2Repository repo;
    private final R2GuardService guard;
    private final R2ReferenceService referenceService;
    private final ResearchFactorRepository factorRepo;
    private final ResearchAuditRepository audit;
    private final R2WriteGuard writeGuard;

    private record InitialPortfolio(Map<String, Object> state, String canonicalJson, BigDecimal initialEquity) {}

    public Map<String, Object> create(Map<String, Object> body, String operator) {
        R2Req.body(body, CODE);
        R2Req.onlyKeys(body, CODE, "strategyVersionId", "datasetVersionId", "universeSnapshotId", "factorPanelIds",
                "startDate", "endDate", "benchmark", "initialPortfolioState", "participationRate", "feeModel",
                "executionPolicy", "orderType", "tif", "engineVersion", "requestId", "reproduceOf");
        String strategyId = R2Req.reqStr(body, "strategyVersionId", CODE);
        String datasetId = R2Req.reqStr(body, "datasetVersionId", CODE);
        String universeId = R2Req.reqStr(body, "universeSnapshotId", CODE);
        LocalDate startDate = R2Req.reqDate(body, "startDate", CODE);
        LocalDate endDate = R2Req.reqDate(body, "endDate", CODE);
        String requestId = R2Req.optStr(body, "requestId");
        if (requestId != null && requestId.length() > 64) throw ResearchSupport.bad("INVALID_REQUEST_ID", "requestId 最长 64");
        String reproduceOf = R2Req.optStr(body, "reproduceOf");

        Map<String, Object> strat = repo.findStrategy(strategyId);
        if (strat == null) throw ResearchSupport.bad("STRATEGY_VERSION_NOT_FOUND", strategyId);
        if (!"ACTIVE".equals(ResearchSupport.str(strat.get("status")))) throw ResearchSupport.bad("STRATEGY_VERSION_NOT_ACTIVE", strategyId);
        Map<String, Object> stratSpec = ResearchSupport.map(strat.get("spec_json"));
        String strategyDefinitionHash = ResearchSupport.str(strat.get("definition_hash"));
        if (!R2CanonicalJson.sha256(stratSpec).equals(strategyDefinitionHash)) {
            throw ResearchSupport.bad("STRATEGY_DEFINITION_INVALID", strategyId);
        }

        Map<String, Object> ds = guard.requireDataset(datasetId);
        Map<String, Object> universe = guard.requireUniverse(universeId);
        LocalDate dsAsOf = ResearchSupport.toLocalDate(ds.get("as_of_date"));
        LocalDate uAsOf = ResearchSupport.toLocalDate(universe.get("as_of_date"));
        if (uAsOf == null || !uAsOf.equals(dsAsOf)) throw ResearchSupport.bad("UNIVERSE_ASOF_MISMATCH", "universe.asOf=" + uAsOf);
        LocalDate dsFrom = ResearchSupport.toLocalDate(ds.get("date_from"));
        if (dsFrom != null && startDate.isBefore(dsFrom)) throw ResearchSupport.bad("DATE_OUT_OF_DATASET_RANGE", "startDate < dataset.dateFrom");
        if (dsAsOf != null && endDate.isAfter(dsAsOf)) throw ResearchSupport.bad("DATE_OUT_OF_DATASET_RANGE", "endDate > dataset.asOfDate");
        if (!startDate.isBefore(endDate)) throw ResearchSupport.bad("BACKTEST_WINDOW_TOO_SHORT", "startDate 必须 < endDate");
        if (!repo.isTradingDay(startDate) || !repo.isTradingDay(endDate)) throw ResearchSupport.bad("DATE_NOT_TRADING_DAY", "start/end 必须为交易日");

        R2GuardService.WindowSnapshot windowSnapshot = guard.industryWindow(universe, startDate, endDate);

        // factorPanelIds：去重、与策略所需集合精确相等
        Object rawIds = body.get("factorPanelIds");
        if (!(rawIds instanceof List<?> idList) || idList.isEmpty()) throw ResearchSupport.bad("FACTOR_PANEL_SET_MISMATCH", "factorPanelIds 必填非空");
        List<String> ids = new ArrayList<>();
        Set<String> idSet = new LinkedHashSet<>();
        for (Object o : idList) {
            String s = o == null ? null : String.valueOf(o).trim();
            if (s == null || s.isEmpty()) throw ResearchSupport.bad("FACTOR_PANEL_SET_MISMATCH", "panelId 为空");
            if (!idSet.add(s)) throw ResearchSupport.bad("FACTOR_PANEL_SET_MISMATCH", "重复 panelId: " + s);
            ids.add(s);
        }
        List<Map<String, Object>> panels = new ArrayList<>();
        Set<String> actualTriples = new HashSet<>();
        Set<String> actualMetricVersions = new HashSet<>();
        for (String id : ids) {
            Map<String, Object> p = repo.findPanel(id);
            if (p == null) throw ResearchSupport.bad("FACTOR_PANEL_NOT_FOUND", id);
            if (!"SUCCESS".equals(ResearchSupport.str(p.get("status")))) throw ResearchSupport.bad("FACTOR_PANEL_NOT_SUCCESS", id);
            if (!datasetId.equals(ResearchSupport.str(p.get("dataset_version_id")))
                    || !universeId.equals(ResearchSupport.str(p.get("universe_snapshot_id")))) {
                throw ResearchSupport.bad("FACTOR_PANEL_MISMATCH", id);
            }
            LocalDate pf = ResearchSupport.toLocalDate(p.get("date_from"));
            LocalDate pt = ResearchSupport.toLocalDate(p.get("date_to"));
            if (pf == null || pt == null || pf.isAfter(startDate) || pt.isBefore(endDate)) {
                throw ResearchSupport.bad("FACTOR_PANEL_RANGE_INSUFFICIENT", id);
            }
            // 同一 (metricCode, metricVersion) 只能对应一个 panel；否则 Spark 按 code@version 建 map 会互相覆盖。
            String metricVersionKey = ResearchSupport.str(p.get("metric_code")) + "@" + ResearchSupport.str(p.get("metric_version"));
            if (!actualMetricVersions.add(metricVersionKey)) {
                throw ResearchSupport.bad("FACTOR_PANEL_SET_MISMATCH",
                        "duplicate metricCode/metricVersion panel: " + metricVersionKey + " (" + id + ")");
            }
            panels.add(p);
            actualTriples.add(ResearchSupport.str(p.get("metric_code")) + "|" + ResearchSupport.str(p.get("metric_version"))
                    + "|" + ResearchSupport.str(p.get("definition_hash")));
        }
        Set<String> requiredTriples = new HashSet<>();
        Object itemsObj = stratSpec.get("items");
        if (itemsObj instanceof List<?> sil) {
            for (Object io : sil) {
                if (!(io instanceof Map<?, ?> im)) continue;
                String mc = ResearchSupport.str(im.get("metricCode"));
                String mv = ResearchSupport.str(im.get("metricVersion"));
                Map<String, Object> version = mc == null || mv == null ? null : factorRepo.findMetricVersion(mc, mv);
                if (version == null) throw ResearchSupport.bad("METRIC_VERSION_NOT_FOUND", mc + "@" + mv);
                requiredTriples.add(mc + "|" + mv + "|" + ResearchSupport.str(version.get("definition_hash")));
            }
        }
        if (!requiredTriples.equals(actualTriples)) throw ResearchSupport.bad("FACTOR_PANEL_SET_MISMATCH",
                "expected=" + requiredTriples.size() + " actual=" + actualTriples.size());
        panels.sort(Comparator.comparing(p -> ResearchSupport.str(p.get("panel_id"))));
        List<Map<String, String>> panelRefs = new ArrayList<>();
        for (Map<String, Object> p : panels) {
            panelRefs.add(R2Checksums.panelRef(ResearchSupport.str(p.get("panel_id")), ResearchSupport.str(p.get("input_checksum"))));
        }

        Map<String, Object> benchmark = referenceService.normalizeBenchmark(body.get("benchmark"), true);
        String benchmarkCode = ResearchSupport.str(benchmark.get("benchmarkCode"));
        String benchmarkMethod = ResearchSupport.str(benchmark.get("methodVersion"));
        String benchmarkParamsJson = R2CanonicalJson.canonical(benchmark.get("params"));

        BigDecimal rate = R2Req.optDec(body, "participationRate");
        if (rate == null) rate = new BigDecimal("0.10");
        if (rate.signum() <= 0 || rate.compareTo(BigDecimal.ONE) > 0 || rate.stripTrailingZeros().scale() > 6) {
            throw ResearchSupport.bad("INVALID_PARTICIPATION_RATE", "0<rate≤1 且 scale≤6");
        }
        String rateText = R2CanonicalJson.decimal(rate);

        Map<String, Object> feeModel = normalizeFeeModel(body.get("feeModel"));
        String feeModelJson = R2CanonicalJson.canonical(feeModel);
        String executionPolicy = R2Req.optStr(body, "executionPolicy"); if (executionPolicy == null) executionPolicy = "NEXT_OPEN";
        if (!"NEXT_OPEN".equals(executionPolicy)) throw ResearchSupport.bad("BACKTEST_EXECUTION_NOT_SUPPORTED", "executionPolicy=" + executionPolicy);
        String orderType = R2Req.optStr(body, "orderType"); if (orderType == null) orderType = "MARKET";
        if (!"MARKET".equals(orderType)) throw ResearchSupport.bad("BACKTEST_EXECUTION_NOT_SUPPORTED", "orderType=" + orderType);
        String tif = R2Req.optStr(body, "tif"); if (tif == null) tif = "DAY";
        if (!"DAY".equals(tif)) throw ResearchSupport.bad("BACKTEST_EXECUTION_NOT_SUPPORTED", "tif=" + tif);
        String engineVersion = R2Req.optStr(body, "engineVersion"); if (engineVersion == null) engineVersion = "spark-backtest-v1";
        if (engineVersion.length() > 32) throw ResearchSupport.bad(CODE, "engineVersion 最长 32");

        InitialPortfolio initial = normalizeInitialState(body.get("initialPortfolioState"), universeId, startDate);

        String inputChecksum = R2Checksums.backtestInput(strategyId, strategyDefinitionHash, datasetId,
                ResearchSupport.str(ds.get("checksum")), universeId, ResearchSupport.str(universe.get("checksum")),
                panelRefs, startDate, endDate, benchmarkCode, benchmarkMethod, benchmarkParamsJson, initial.canonicalJson(),
                rateText, feeModelJson, executionPolicy, orderType, tif, engineVersion);

        Map<String, Object> reqCanon = new LinkedHashMap<>();
        reqCanon.put("strategyVersionId", strategyId); reqCanon.put("datasetVersionId", datasetId);
        reqCanon.put("universeSnapshotId", universeId); reqCanon.put("factorPanelIds", ids);
        reqCanon.put("startDate", startDate.toString()); reqCanon.put("endDate", endDate.toString());
        reqCanon.put("benchmark", Map.of("benchmarkCode", benchmarkCode, "methodVersion", benchmarkMethod));
        reqCanon.put("initialPortfolioState", initial.state()); reqCanon.put("participationRate", rateText);
        reqCanon.put("feeModel", feeModel); reqCanon.put("executionPolicy", executionPolicy); reqCanon.put("orderType", orderType);
        reqCanon.put("tif", tif); reqCanon.put("engineVersion", engineVersion); reqCanon.put("reproduceOf", reproduceOf);
        String requestHash = R2CanonicalJson.sha256(reqCanon);

        if (reproduceOf != null) {
            Map<String, Object> orig = repo.findBacktest(reproduceOf);
            if (orig == null) throw ResearchSupport.bad("REPRODUCE_OF_NOT_FOUND", reproduceOf);
            if (!"SUCCESS".equals(ResearchSupport.str(orig.get("status")))) throw ResearchSupport.bad("BACKTEST_NOT_SUCCESS", reproduceOf);
            if (!inputChecksum.equals(ResearchSupport.str(orig.get("input_checksum")))) throw ResearchSupport.bad("REPRODUCE_INPUT_MISMATCH", reproduceOf);
        }

        String warningsJson = R2CanonicalJson.canonical(windowSnapshot.warnings());
        String limitationsJson = R2CanonicalJson.canonical(windowSnapshot.limitations());
        String stratSpecCanonical = R2CanonicalJson.canonical(stratSpec);
        String panelIdsJson = R2CanonicalJson.canonical(ids);
        final BigDecimal rateF = rate;
        final String executionPolicyF = executionPolicy; final String orderTypeF = orderType; final String tifF = tif;
        final String engineVersionF = engineVersion;
        try {
        return writeGuard.withNaturalKeyLock("bt", inputChecksum, () -> {
            if (requestId != null) {
                Map<String, Object> existingReq = repo.findBacktestByRequestId(requestId);
                if (existingReq != null) {
                    if (!requestHash.equals(ResearchSupport.str(existingReq.get("request_hash")))) {
                        throw ResearchSupport.bad("REQUEST_ID_CONFLICT", requestId);
                    }
                    Map<String, Object> v = detail(existingReq); v.put("reused", true);
                    audit.insertAudit("QUANT_BACKTEST_REQUEST", operator, "BACKTEST", String.valueOf(existingReq.get("backtest_id")), "reused=true requestId=" + requestId);
                    return v;
                }
            }
            if (reproduceOf == null) {
                Map<String, Object> reusable = repo.findReusableBacktest(inputChecksum);
                if (reusable != null) {
                    Map<String, Object> v = detail(reusable); v.put("reused", true);
                    audit.insertAudit("QUANT_BACKTEST_REQUEST", operator, "BACKTEST", String.valueOf(reusable.get("backtest_id")), "reused=true checksum=" + inputChecksum.substring(0, 12));
                    return v;
                }
            }
            String id = "BT-" + R2Req.compact(startDate) + "-" + ResearchSupport.randomHex12().substring(0, 8);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("backtest_id", id); row.put("strategy_version_id", strategyId);
            row.put("strategy_definition_hash", strategyDefinitionHash); row.put("strategy_spec_json", stratSpecCanonical);
            row.put("dataset_version_id", datasetId); row.put("universe_snapshot_id", universeId);
            row.put("factor_panel_ids_json", panelIdsJson);
            row.put("start_date", java.sql.Date.valueOf(startDate)); row.put("end_date", java.sql.Date.valueOf(endDate));
            row.put("benchmark_code", benchmarkCode); row.put("benchmark_method_version", benchmarkMethod);
            row.put("benchmark_params_json", benchmarkParamsJson);
            row.put("initial_portfolio_state_json", initial.canonicalJson());
            row.put("initial_equity", initial.initialEquity());
            row.put("participation_rate", rateF); row.put("fee_model_json", feeModelJson);
            row.put("execution_policy", executionPolicyF); row.put("order_type", orderTypeF); row.put("tif", tifF);
            row.put("engine_version", engineVersionF); row.put("input_checksum", inputChecksum);
            row.put("status", "REQUESTED"); row.put("warnings_json", warningsJson); row.put("limitations_json", limitationsJson);
            if (reproduceOf != null) row.put("reproduce_of", reproduceOf);
            if (requestId != null) { row.put("request_id", requestId); row.put("request_hash", requestHash); }
            row.put("created_by", operator); row.put("created_at", java.sql.Timestamp.valueOf(ResearchSupport.nowShanghai()));
            repo.insertBacktest(row);
            audit.insertAudit("QUANT_BACKTEST_REQUEST", operator, "BACKTEST", id,
                    "backtestId=" + id + " strategy=" + strategyId + " window=" + startDate + ".." + endDate + " checksum=" + inputChecksum.substring(0, 12));
            Map<String, Object> v = detail(repo.findBacktest(id)); v.put("reused", false); return v;
        });
        } catch (DuplicateKeyException e) {
            if (requestId != null) {
                Map<String, Object> ex = repo.findBacktestByRequestId(requestId);
                if (ex != null) {
                    if (!requestHash.equals(ResearchSupport.str(ex.get("request_hash")))) throw ResearchSupport.bad("REQUEST_ID_CONFLICT", requestId);
                    Map<String, Object> v = detail(ex); v.put("reused", true); return v;
                }
            }
            throw e;
        }
    }

    private Integer strictInt(Object v) {
        if (v == null) return null;
        if (v instanceof Number n) {
            double d = n.doubleValue();
            if (Double.isNaN(d) || Double.isInfinite(d) || d != Math.rint(d)) return null;
            return (int) d;
        }
        if (v instanceof String s) { try { return Integer.parseInt(s.trim()); } catch (Exception e) { return null; } }
        return null;
    }

    private Map<String, Object> normalizeFeeModel(Object raw) {
        Map<String, Object> m = raw == null ? new LinkedHashMap<>() : R2Req.mapOrNull(raw);
        if (m == null) throw ResearchSupport.bad("INVALID_FEE_MODEL", "feeModel 必须为对象");
        R2Req.onlyKeys(m, "INVALID_FEE_MODEL", "model", "commissionRate", "commissionMin", "stampDutyRate",
                "transferFeeRate", "lotSize");
        String model = R2Req.optStr(m, "model");
        if (model != null && !"RESEARCH_FEE_V1".equals(model)) throw ResearchSupport.bad("INVALID_FEE_MODEL", "model 仅 RESEARCH_FEE_V1");
        BigDecimal cr = R2Req.decOrNull(m.get("commissionRate")); if (cr == null) cr = new BigDecimal("0.00025");
        BigDecimal cm = R2Req.decOrNull(m.get("commissionMin")); if (cm == null) cm = new BigDecimal("5");
        BigDecimal sd = R2Req.decOrNull(m.get("stampDutyRate")); if (sd == null) sd = new BigDecimal("0.0005");
        BigDecimal tf = R2Req.decOrNull(m.get("transferFeeRate")); if (tf == null) tf = new BigDecimal("0.00001");
        if (cr.signum() < 0 || cr.compareTo(new BigDecimal("0.01")) > 0) throw ResearchSupport.bad("INVALID_FEE_MODEL", "commissionRate");
        if (cm.signum() < 0 || cm.compareTo(new BigDecimal("1000")) > 0) throw ResearchSupport.bad("INVALID_FEE_MODEL", "commissionMin");
        if (sd.signum() < 0 || sd.compareTo(new BigDecimal("0.01")) > 0) throw ResearchSupport.bad("INVALID_FEE_MODEL", "stampDutyRate");
        if (tf.signum() < 0 || tf.compareTo(new BigDecimal("0.01")) > 0) throw ResearchSupport.bad("INVALID_FEE_MODEL", "transferFeeRate");
        Integer lot = m.get("lotSize") == null ? 100 : strictInt(m.get("lotSize"));
        if (lot == null || lot != 100) throw ResearchSupport.bad("INVALID_FEE_MODEL", "lotSize 仅 100");
        // §5.2.9：规范化十进制字符串（rates 6 位、min 2 位）
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("commissionMin", cm.setScale(2, RoundingMode.HALF_UP).toPlainString());
        out.put("commissionRate", cr.setScale(6, RoundingMode.HALF_UP).toPlainString());
        out.put("lotSize", 100); out.put("model", "RESEARCH_FEE_V1");
        out.put("stampDutyRate", sd.setScale(6, RoundingMode.HALF_UP).toPlainString());
        out.put("transferFeeRate", tf.setScale(6, RoundingMode.HALF_UP).toPlainString());
        return out;
    }

    private InitialPortfolio normalizeInitialState(Object raw, String universeId, LocalDate startDate) {
        Map<String, Object> m = R2Req.mapOrNull(raw);
        if (m == null) throw ResearchSupport.bad("INVALID_INITIAL_STATE", "initialPortfolioState 必填对象");
        R2Req.onlyKeys(m, "INVALID_INITIAL_STATE", "cash", "positions");
        BigDecimal cash = R2Req.decOrNull(m.get("cash"));
        if (cash == null || cash.signum() < 0 || cash.compareTo(MAX_DECIMAL) > 0) throw ResearchSupport.bad("INVALID_INITIAL_STATE", "cash 非法");
        if (cash.stripTrailingZeros().scale() > 2) throw ResearchSupport.bad("INVALID_INITIAL_STATE", "cash scale ≤2");
        BigDecimal cash2 = cash.setScale(2, RoundingMode.HALF_UP);
        List<Map<String, Object>> positions = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        BigDecimal sumMv = BigDecimal.ZERO;
        Object posRaw = m.get("positions");
        if (posRaw != null) {
            if (!(posRaw instanceof List<?> pl)) throw ResearchSupport.bad("INVALID_INITIAL_STATE", "positions 必须为数组");
            if (pl.size() > 200) throw ResearchSupport.bad("INVALID_INITIAL_STATE", "positions 最多 200");
            for (Object po : pl) {
                Map<String, Object> pm = R2Req.mapOrNull(po);
                if (pm == null) throw ResearchSupport.bad("INVALID_INITIAL_STATE", "position 必须为对象");
                R2Req.onlyKeys(pm, "INVALID_INITIAL_STATE", "code", "qty", "avgCost");
                String code = R2Req.reqStr(pm, "code", "INVALID_INITIAL_STATE");
                if (code.length() > 16) throw ResearchSupport.bad("INVALID_INITIAL_STATE", "code 过长");
                Integer qty = strictInt(pm.get("qty"));
                if (qty == null || qty <= 0 || qty % 100 != 0) throw ResearchSupport.bad("INVALID_INITIAL_STATE", "qty 需为正且 100 倍数");
                BigDecimal avg = R2Req.decOrNull(pm.get("avgCost"));
                if (avg == null || avg.signum() <= 0 || avg.compareTo(new BigDecimal("1000000")) > 0) throw ResearchSupport.bad("INVALID_INITIAL_STATE", "avgCost 非法");
                if (avg.stripTrailingZeros().scale() > 6) throw ResearchSupport.bad("INVALID_INITIAL_STATE", "avgCost scale ≤6");
                if (!seen.add(code)) throw ResearchSupport.bad("INVALID_INITIAL_STATE", "重复持仓: " + code);
                if (!repo.universeItemExists(universeId, code)) throw ResearchSupport.bad("INITIAL_POSITION_NOT_IN_UNIVERSE", code);
                BigDecimal close = repo.closeOn(code, startDate);
                if (close == null || close.signum() <= 0) throw ResearchSupport.bad("INITIAL_STATE_VALUATION_FAILED", code);
                BigDecimal mv = close.multiply(BigDecimal.valueOf(qty)).setScale(2, RoundingMode.HALF_UP);
                sumMv = sumMv.add(mv);
                Map<String, Object> norm = new LinkedHashMap<>();
                norm.put("avgCost", avg.setScale(6, RoundingMode.HALF_UP).toPlainString());
                norm.put("code", code); norm.put("qty", qty);
                positions.add(norm);
            }
        }
        positions.sort(Comparator.comparing(p -> String.valueOf(p.get("code"))));
        BigDecimal initialEquity = cash2.add(sumMv);
        if (initialEquity.compareTo(new BigDecimal("0.01")) < 0) throw ResearchSupport.bad("INITIAL_EQUITY_ZERO", "initialEquity < 0.01");
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("cash", cash2.toPlainString()); state.put("positions", positions);
        return new InitialPortfolio(state, R2CanonicalJson.canonical(state), initialEquity);
    }

    public Map<String, Object> get(String backtestId) {
        Map<String, Object> row = repo.findBacktest(backtestId);
        if (row == null) throw ResearchSupport.bad("BACKTEST_NOT_FOUND", backtestId);
        return detail(row);
    }

    public Map<String, Object> list(String strategyVersionId, String datasetVersionId, String universeSnapshotId, String status,
                                    String inputChecksum, String reproduceOf, Integer limit, Integer offset) {
        int lim = ResearchSupport.parseLimit(limit, 20, 200);
        int off = ResearchSupport.parseOffset(offset);
        List<Map<String, Object>> rows = repo.listBacktests(ResearchSupport.trimToNull(strategyVersionId),
                ResearchSupport.trimToNull(datasetVersionId), ResearchSupport.trimToNull(universeSnapshotId),
                ResearchSupport.trimToNull(status), ResearchSupport.trimToNull(inputChecksum),
                ResearchSupport.trimToNull(reproduceOf), lim, off);
        long total = repo.countBacktests(ResearchSupport.trimToNull(strategyVersionId), ResearchSupport.trimToNull(datasetVersionId),
                ResearchSupport.trimToNull(universeSnapshotId), ResearchSupport.trimToNull(status),
                ResearchSupport.trimToNull(inputChecksum), ResearchSupport.trimToNull(reproduceOf));
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map<String, Object> r : rows) items.add(detail(r));
        return R2Views.page(items, total, lim, off);
    }

    public Map<String, Object> equity(String backtestId, String from, String to) {
        Map<String, Object> row = repo.findBacktest(backtestId);
        if (row == null) throw ResearchSupport.bad("BACKTEST_NOT_FOUND", backtestId);
        LocalDate f = ResearchSupport.parseDateOrNull(from, "from");
        LocalDate t = ResearchSupport.parseDateOrNull(to, "to");
        if (f != null && t != null && f.isAfter(t)) throw ResearchSupport.bad("INVALID_DATE_RANGE", "from > to");
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map<String, Object> r : repo.backtestEquity(backtestId, f, t)) items.add(R2Views.equityRow(r));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("backtestId", backtestId); out.put("from", f == null ? null : f.toString()); out.put("to", t == null ? null : t.toString());
        out.put("items", items);
        return out;
    }

    public Map<String, Object> trades(String backtestId, String signalDate, String executionDate, String code, String status,
                                      String side, Integer limit, Integer offset) {
        if (repo.findBacktest(backtestId) == null) throw ResearchSupport.bad("BACKTEST_NOT_FOUND", backtestId);
        int lim = ResearchSupport.parseLimit(limit, 100, 500);
        int off = ResearchSupport.parseOffset(offset);
        LocalDate sd = ResearchSupport.parseDateOrNull(signalDate, "signalDate");
        LocalDate ed = ResearchSupport.parseDateOrNull(executionDate, "executionDate");
        String cd = ResearchSupport.trimToNull(code), st = ResearchSupport.trimToNull(status), si = ResearchSupport.trimToNull(side);
        List<Map<String, Object>> rows = repo.backtestTrades(backtestId, sd, ed, cd, st, si, lim, off);
        long total = repo.countBacktestTrades(backtestId, sd, ed, cd, st, si);
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map<String, Object> r : rows) items.add(R2Views.tradeRow(r));
        return R2Views.page(items, total, lim, off);
    }

    public Map<String, Object> positions(String backtestId, String tradeDate, String code, Integer limit, Integer offset) {
        Map<String, Object> row = repo.findBacktest(backtestId);
        if (row == null) throw ResearchSupport.bad("BACKTEST_NOT_FOUND", backtestId);
        int lim = ResearchSupport.parseLimit(limit, 100, 500);
        int off = ResearchSupport.parseOffset(offset);
        LocalDate td = ResearchSupport.parseDateOrNull(tradeDate, "tradeDate");
        if (td == null) td = ResearchSupport.toLocalDate(row.get("end_date"));
        String cd = ResearchSupport.trimToNull(code);
        List<Map<String, Object>> rows = repo.backtestPositions(backtestId, td, cd, lim, off);
        long total = repo.countBacktestPositions(backtestId, td, cd);
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map<String, Object> r : rows) items.add(R2Views.positionRow(r));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("backtestId", backtestId); out.put("tradeDate", td == null ? null : td.toString());
        out.put("items", items); out.put("total", total); out.put("limit", lim); out.put("offset", off);
        return out;
    }

    public Map<String, Object> detail(Map<String, Object> row) { return R2Views.backtest(row); }
}
