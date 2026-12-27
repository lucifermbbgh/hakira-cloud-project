package com.hakira.ledger.quant.research.r2.service;

import com.hakira.ledger.quant.research.mapper.ResearchAuditRepository;
import com.hakira.ledger.quant.research.mapper.ResearchFactorRepository;
import com.hakira.ledger.quant.research.r2.mapper.R2Repository;
import com.hakira.ledger.quant.research.r2.support.R2CanonicalJson;
import com.hakira.ledger.quant.research.r2.support.R2Req;
import com.hakira.ledger.quant.research.r2.support.R2Views;
import com.hakira.ledger.quant.research.r2.support.R2WriteGuard;
import com.hakira.ledger.quant.research.support.ResearchSupport;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** PHASE3-08 StrategyVersion：不可变 spec 校验/规范化/definitionHash/同 hash 复用/列表详情。 */
@Service
@RequiredArgsConstructor
public class StrategyService {
    private static final String CODE = "INVALID_STRATEGY";
    private final R2Repository repo;
    private final ResearchFactorRepository factorRepo;
    private final ResearchAuditRepository audit;
    private final R2WriteGuard writeGuard;

    public Map<String, Object> create(Map<String, Object> body, String operator) {
        R2Req.body(body, CODE);
        R2Req.onlyKeys(body, CODE, "strategyName", "description", "ruleType", "logicOp", "topN", "weighting",
                "items", "rebalance", "exitPolicy", "executionPolicy", "previousStrategyVersionId", "sourceRuleId");
        String name = R2Req.reqStr(body, "strategyName", CODE);
        if (name.length() > 128) throw ResearchSupport.bad(CODE, "strategyName 最长 128");
        String description = R2Req.optStr(body, "description");
        if (description != null && description.length() > 500) throw ResearchSupport.bad(CODE, "description 最长 500");
        String ruleType = R2Req.reqStr(body, "ruleType", CODE);
        if (!"SCORE".equals(ruleType) && !"TRIGGER".equals(ruleType)) throw ResearchSupport.bad(CODE, "ruleType 仅 SCORE/TRIGGER");
        int topN = R2Req.reqInt(body, "topN", CODE);
        if (topN < 1 || topN > 100) throw ResearchSupport.bad("TOP_N_OUT_OF_RANGE", "1..100");

        Object logicRaw = body.get("logicOp");
        String logicOp = R2Req.optStr(body, "logicOp");
        if ("SCORE".equals(ruleType) && logicOp != null) throw ResearchSupport.bad(CODE, "SCORE 的 logicOp 必须为 null");
        if ("TRIGGER".equals(ruleType)) { if (logicOp == null) logicOp = "AND"; if (!"AND".equals(logicOp) && !"OR".equals(logicOp)) throw ResearchSupport.bad(CODE, "logicOp 仅 AND/OR"); }
        else logicOp = null;

        String weighting = R2Req.reqStr(body, "weighting", CODE);
        if ("SCORE".equals(ruleType)) {
            if (!"EQUAL_WEIGHT".equals(weighting) && !"SCORE_PROPORTIONAL".equals(weighting)) throw ResearchSupport.bad("INVALID_WEIGHTING", weighting);
        } else if (!"EQUAL_WEIGHT".equals(weighting)) {
            throw ResearchSupport.bad("INVALID_WEIGHTING", "TRIGGER 只支持 EQUAL_WEIGHT");
        }

        String executionPolicy = R2Req.optStr(body, "executionPolicy");
        if (executionPolicy == null) executionPolicy = "NEXT_OPEN";
        if (!"NEXT_OPEN".equals(executionPolicy)) throw ResearchSupport.bad(CODE, "executionPolicy 仅 NEXT_OPEN");

        Object itemsRaw = body.get("items");
        if (!(itemsRaw instanceof List<?> itemList) || itemList.isEmpty() || itemList.size() > 20) {
            throw ResearchSupport.bad(CODE, "items 需 1..20 项");
        }
        List<Map<String, Object>> items = new ArrayList<>();
        BigDecimal totalWeight = BigDecimal.ZERO;
        for (Object io : itemList) {
            if (!(io instanceof Map<?, ?> rawItem)) throw ResearchSupport.bad("INVALID_STRATEGY_ITEM", "item 必须为对象");
            @SuppressWarnings("unchecked") Map<String, Object> it = new LinkedHashMap<>((Map<String, Object>) rawItem);
            String metricCode = R2Req.reqStr(it, "metricCode", "INVALID_STRATEGY_ITEM");
            String metricVersion = R2Req.reqStr(it, "metricVersion", "INVALID_STRATEGY_ITEM");
            Map<String, Object> mv = factorRepo.findMetricVersion(metricCode, metricVersion);
            if (mv == null) throw ResearchSupport.bad("METRIC_VERSION_NOT_FOUND", metricCode + "@" + metricVersion);
            String direction = ResearchSupport.str(mv.get("direction"));
            if ("SCORE".equals(ruleType)) {
                R2Req.onlyKeys(it, "INVALID_STRATEGY_ITEM", "metricCode", "metricVersion", "weight");
                BigDecimal weight = R2Req.decOrNull(it.get("weight"));
                if (weight == null || weight.signum() <= 0 || weight.compareTo(new BigDecimal("1000")) > 0) {
                    throw ResearchSupport.bad("INVALID_STRATEGY_ITEM", "SCORE weight 需 >0 且 ≤1000");
                }
                totalWeight = totalWeight.add(weight);
                Map<String, Object> norm = new LinkedHashMap<>();
                norm.put("metricCode", metricCode); norm.put("metricVersion", metricVersion);
                norm.put("direction", direction); norm.put("weight", R2CanonicalJson.decimal(weight));
                items.add(norm);
            } else {
                R2Req.onlyKeys(it, "INVALID_STRATEGY_ITEM", "metricCode", "metricVersion", "operator", "threshold1", "threshold2");
                String op = R2Req.reqStr(it, "operator", "INVALID_STRATEGY_ITEM");
                if (!Set.of(">", ">=", "<", "<=", "BETWEEN").contains(op)) throw ResearchSupport.bad("INVALID_STRATEGY_ITEM", "operator 非法: " + op);
                BigDecimal t1 = R2Req.decOrNull(it.get("threshold1"));
                if (t1 == null) throw ResearchSupport.bad("INVALID_STRATEGY_ITEM", "threshold1 必填");
                BigDecimal t2 = R2Req.decOrNull(it.get("threshold2"));
                if ("BETWEEN".equals(op)) {
                    if (t2 == null || t1.compareTo(t2) > 0) throw ResearchSupport.bad("INVALID_STRATEGY_ITEM", "BETWEEN 需 threshold1≤threshold2");
                } else if (t2 != null) {
                    throw ResearchSupport.bad("INVALID_STRATEGY_ITEM", "非 BETWEEN 的 threshold2 必须为 null");
                }
                Map<String, Object> norm = new LinkedHashMap<>();
                norm.put("metricCode", metricCode); norm.put("metricVersion", metricVersion);
                norm.put("operator", op); norm.put("threshold1", R2CanonicalJson.decimal(t1));
                norm.put("threshold2", t2 == null ? null : R2CanonicalJson.decimal(t2));
                items.add(norm);
            }
        }
        if ("SCORE".equals(ruleType) && totalWeight.signum() <= 0) throw ResearchSupport.bad("INVALID_STRATEGY_ITEM", "总权重需 >0");

        Object rebRaw = body.get("rebalance");
        if (!(rebRaw instanceof Map<?, ?>)) throw ResearchSupport.bad("INVALID_REBALANCE", "rebalance 必填对象");
        @SuppressWarnings("unchecked") Map<String, Object> reb = new LinkedHashMap<>((Map<String, Object>) rebRaw);
        R2Req.onlyKeys(reb, "INVALID_REBALANCE", "frequency", "n");
        String frequency = R2Req.reqStr(reb, "frequency", "INVALID_REBALANCE");
        Map<String, Object> rebalance = new LinkedHashMap<>();
        if ("DAILY".equals(frequency)) {
            if (reb.get("n") != null) throw ResearchSupport.bad("INVALID_REBALANCE", "DAILY 时 n 必须为 null");
            rebalance.put("frequency", "DAILY"); rebalance.put("n", null);
        } else if ("EVERY_N_DAYS".equals(frequency)) {
            int n = R2Req.reqInt(reb, "n", "INVALID_REBALANCE");
            if (n < 2 || n > 60) throw ResearchSupport.bad("INVALID_REBALANCE", "EVERY_N_DAYS n 需 2..60");
            rebalance.put("frequency", "EVERY_N_DAYS"); rebalance.put("n", n);
        } else throw ResearchSupport.bad("INVALID_REBALANCE", "frequency 仅 DAILY/EVERY_N_DAYS");

        Map<String, Object> exitPolicy = new LinkedHashMap<>();
        Object exitRaw = body.get("exitPolicy");
        if (exitRaw != null) {
            if (!(exitRaw instanceof Map<?, ?>)) throw ResearchSupport.bad("INVALID_EXIT_POLICY", "exitPolicy 必须为对象");
            @SuppressWarnings("unchecked") Map<String, Object> ex = new LinkedHashMap<>((Map<String, Object>) exitRaw);
            R2Req.onlyKeys(ex, "INVALID_EXIT_POLICY", "stopLossPct", "takeProfitPct", "maxHoldDays");
            BigDecimal stop = R2Req.decOrNull(ex.get("stopLossPct"));
            if (stop != null && (stop.signum() <= 0 || stop.compareTo(BigDecimal.ONE) >= 0)) throw ResearchSupport.bad("INVALID_EXIT_POLICY", "stopLossPct (0,1)");
            BigDecimal take = R2Req.decOrNull(ex.get("takeProfitPct"));
            if (take != null && (take.signum() <= 0 || take.compareTo(new BigDecimal("2")) >= 0)) throw ResearchSupport.bad("INVALID_EXIT_POLICY", "takeProfitPct (0,2)");
            Integer hold = R2Req.intOrNull(ex.get("maxHoldDays"));
            if (ex.get("maxHoldDays") != null && (hold == null || hold < 1 || hold > 250)) throw ResearchSupport.bad("INVALID_EXIT_POLICY", "maxHoldDays 1..250");
            exitPolicy.put("stopLossPct", stop == null ? null : R2CanonicalJson.decimal(stop));
            exitPolicy.put("takeProfitPct", take == null ? null : R2CanonicalJson.decimal(take));
            exitPolicy.put("maxHoldDays", hold);
        } else {
            exitPolicy.put("stopLossPct", null); exitPolicy.put("takeProfitPct", null); exitPolicy.put("maxHoldDays", null);
        }

        Map<String, Object> spec = new LinkedHashMap<>();
        spec.put("schemaVersion", "strategy-spec-v1");
        spec.put("strategyName", name); spec.put("description", description);
        spec.put("ruleType", ruleType); spec.put("logicOp", logicOp); spec.put("topN", topN);
        spec.put("weighting", weighting); spec.put("executionPolicy", "NEXT_OPEN");
        spec.put("items", items); spec.put("rebalance", rebalance); spec.put("exitPolicy", exitPolicy);
        String definitionHash = R2CanonicalJson.sha256(spec);

        String previousId = R2Req.optStr(body, "previousStrategyVersionId");
        Map<String, Object> prev = null;
        if (previousId != null) { prev = repo.findStrategy(previousId); if (prev == null) throw ResearchSupport.bad("STRATEGY_VERSION_NOT_FOUND", previousId); }
        int versionNo = prev == null ? 1 : (R2Req.intOrNull(prev.get("version_no")) == null ? 1 : R2Req.intOrNull(prev.get("version_no")) + 1);
        String sourceRuleId = R2Req.optStr(body, "sourceRuleId");
        Integer sourceRuleVersion = null;
        if (sourceRuleId != null) { Map<String, Object> r = repo.findRule(sourceRuleId); if (r == null) throw ResearchSupport.bad("RULE_NOT_FOUND", sourceRuleId); sourceRuleVersion = R2Req.intOrNull(r.get("version")); }

        String specJson = R2CanonicalJson.canonical(spec);
        final Integer sourceVerF = sourceRuleVersion;
        final String logicOpF = logicOp;
        try {
            return writeGuard.inTransaction(() -> {
                Map<String, Object> existing = repo.findStrategyByHash(definitionHash);
                if (existing != null) {
                    Map<String, Object> v = R2Views.strategy(existing); v.put("reused", true);
                    audit.insertAudit("QUANT_STRATEGY_CREATE", operator, "STRATEGY_VERSION", String.valueOf(existing.get("strategy_version_id")), "reused=true definitionHash=" + definitionHash.substring(0, 12));
                    return v;
                }
                String id = "SV-" + R2Req.todayCompact() + "-" + ResearchSupport.randomHex12().substring(0, 8);
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("strategy_version_id", id); row.put("strategy_name", name); row.put("description", description);
                row.put("version_no", versionNo);
                if (previousId != null) row.put("previous_strategy_version_id", previousId);
                row.put("rule_type", ruleType); row.put("logic_op", logicOpF); row.put("top_n", topN); row.put("weighting", weighting);
                if (sourceRuleId != null) { row.put("source_rule_id", sourceRuleId); row.put("source_rule_version", sourceVerF); }
                row.put("spec_json", specJson); row.put("definition_hash", definitionHash); row.put("status", "ACTIVE");
                row.put("created_by", operator); row.put("created_at", java.sql.Timestamp.valueOf(ResearchSupport.nowShanghai()));
                repo.insertStrategy(row);
                audit.insertAudit("QUANT_STRATEGY_CREATE", operator, "STRATEGY_VERSION", id,
                        "strategyVersionId=" + id + " definitionHash=" + definitionHash.substring(0, 12));
                Map<String, Object> v = R2Views.strategy(repo.findStrategy(id)); v.put("reused", false); return v;
            });
        } catch (DuplicateKeyException e) {
            Map<String, Object> existing = repo.findStrategyByHash(definitionHash);
            if (existing == null) throw e;
            Map<String, Object> v = R2Views.strategy(existing); v.put("reused", true); return v;
        }
    }

    public Map<String, Object> get(String id) {
        Map<String, Object> row = repo.findStrategy(id);
        if (row == null) throw ResearchSupport.bad("STRATEGY_VERSION_NOT_FOUND", id);
        return R2Views.strategy(row);
    }

    public Map<String, Object> list(String ruleType, String status, Integer limit, Integer offset) {
        int lim = ResearchSupport.parseLimit(limit, 20, 200);
        int off = ResearchSupport.parseOffset(offset);
        String rt = ResearchSupport.trimToNull(ruleType);
        String st = ResearchSupport.trimToNull(status);
        List<Map<String, Object>> rows = repo.listStrategies(rt, st, lim, off);
        long total = repo.countStrategies(rt, st);
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map<String, Object> r : rows) items.add(R2Views.strategy(r));
        return R2Views.page(items, total, lim, off);
    }
}
