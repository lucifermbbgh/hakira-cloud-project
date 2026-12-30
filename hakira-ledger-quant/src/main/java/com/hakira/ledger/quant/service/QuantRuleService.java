package com.hakira.ledger.quant.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hakira.common.exception.BizErrorCode;
import com.hakira.common.exception.BizException;
import com.hakira.common.util.IdGeneratorUtil;
import com.hakira.ledger.quant.dto.QuantRuleItemRequest;
import com.hakira.ledger.quant.dto.QuantRuleRequest;
import com.hakira.ledger.quant.mapper.QuantMetricMapper;
import com.hakira.ledger.quant.mapper.QuantRuleMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** PHASE2-18 规则服务：TRIGGER（布尔条件）/ SCORE（百分位加权评分）的 CRUD 与 run。 */
@Service
@Slf4j
@RequiredArgsConstructor
public class QuantRuleService {

    private static final java.util.Set<String> OPS = java.util.Set.of(">", ">=", "<", "<=", "BETWEEN");

    private final QuantRuleMapper ruleMapper;
    private final QuantMetricMapper metricMapper;
    private final QuantMetricService metricService;
    private final ObjectMapper objectMapper;

    public List<Map<String, Object>> list() {
        List<Map<String, Object>> rules = ruleMapper.listRules();
        for (Map<String, Object> r : rules) r.put("items", ruleMapper.listItems(String.valueOf(r.get("ruleId"))));
        return rules;
    }

    public Map<String, Object> detail(String ruleId) {
        Map<String, Object> r = ruleMapper.selectRule(ruleId);
        if (r == null) throw new BizException(BizErrorCode.BIZ_ERROR, "量化规则不存在: " + ruleId);
        r.put("items", ruleMapper.listItems(ruleId));
        return r;
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> create(QuantRuleRequest req, String operator) {
        normalize(req);
        String ruleId = req.getRuleId() == null || req.getRuleId().isBlank()
                ? "QR-" + IdGeneratorUtil.getId() : req.getRuleId().trim();
        if (!ruleId.matches("[A-Za-z0-9_:-]{1,32}")) throw new BizException(BizErrorCode.BIZ_ERROR, "ruleId 只允许字母数字 _ : -，最长 32");
        if (ruleMapper.selectRule(ruleId) != null) throw new BizException(BizErrorCode.BIZ_ERROR, "规则已存在: " + ruleId);
        Map<String, Object> row = toRow(ruleId, req, 1, operator == null ? "system" : operator);
        ruleMapper.insertRule(row);
        insertItems(ruleId, req.getItems());
        log.info("量化规则已创建: {} type={} items={}", ruleId, req.getRuleType(), req.getItems().size());
        return detail(ruleId);
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> update(String ruleId, QuantRuleRequest req) {
        Map<String, Object> old = ruleMapper.selectRule(ruleId);
        if (old == null) throw new BizException(BizErrorCode.BIZ_ERROR, "量化规则不存在: " + ruleId);
        normalize(req);
        int newVersion = (old.get("version") == null ? 0 : ((Number) old.get("version")).intValue()) + 1;
        Map<String, Object> row = toRow(ruleId, req, newVersion, String.valueOf(old.getOrDefault("createdBy", "system")));
        ruleMapper.updateRule(row);
        ruleMapper.deleteItems(ruleId);
        insertItems(ruleId, req.getItems());
        log.info("量化规则已更新: {} v{} type={}", ruleId, newVersion, req.getRuleType());
        return detail(ruleId);
    }

    private Map<String, Object> toRow(String ruleId, QuantRuleRequest req, int version, String createdBy) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("ruleId", ruleId);
        row.put("ruleName", req.getRuleName().trim());
        row.put("ruleType", req.getRuleType());
        row.put("logicOp", req.getLogicOp());
        row.put("industryCode", req.getIndustryCode());
        row.put("description", req.getDescription());
        row.put("version", version);
        row.put("topN", req.getTopN());
        row.put("status", req.getStatus());
        row.put("createdBy", createdBy);
        return row;
    }

    private void insertItems(String ruleId, List<QuantRuleItemRequest> items) {
        int seq = 1;
        for (QuantRuleItemRequest it : items) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("ruleId", ruleId);
            row.put("seq", seq++);
            row.put("metricCode", it.getMetricCode().trim());
            row.put("operator", it.getOperator());
            row.put("threshold1", it.getThreshold1());
            row.put("threshold2", it.getThreshold2());
            row.put("weight", it.getWeight());
            ruleMapper.insertItem(row);
        }
    }

    private void normalize(QuantRuleRequest r) {
        if (r == null) throw new BizException(BizErrorCode.BIZ_ERROR, "规则请求不能为空");
        if (r.getRuleName() == null || r.getRuleName().isBlank()) throw new BizException(BizErrorCode.BIZ_ERROR, "ruleName 不能为空");
        String type = r.getRuleType() == null ? "" : r.getRuleType().trim().toUpperCase();
        if (!"TRIGGER".equals(type) && !"SCORE".equals(type)) throw new BizException(BizErrorCode.BIZ_ERROR, "ruleType 只支持 TRIGGER / SCORE");
        r.setRuleType(type);
        String logic = r.getLogicOp() == null || r.getLogicOp().isBlank() ? "AND" : r.getLogicOp().trim().toUpperCase();
        if (!"AND".equals(logic) && !"OR".equals(logic)) throw new BizException(BizErrorCode.BIZ_ERROR, "logicOp 只支持 AND / OR");
        r.setLogicOp(logic);
        String ind = r.getIndustryCode() == null || r.getIndustryCode().isBlank() ? "SW21-MED" : r.getIndustryCode().trim();
        if (!metricService.industryCodes().contains(ind)) throw new BizException(BizErrorCode.BIZ_ERROR, "industryCode 不存在: " + ind);
        r.setIndustryCode(ind);
        String st = r.getStatus() == null || r.getStatus().isBlank() ? "DRAFT" : r.getStatus().trim().toUpperCase();
        if (!"DRAFT".equals(st) && !"ACTIVE".equals(st) && !"ARCHIVED".equals(st)) throw new BizException(BizErrorCode.BIZ_ERROR, "status 只支持 DRAFT / ACTIVE / ARCHIVED");
        r.setStatus(st);
        if ("SCORE".equals(type)) {
            int tn = r.getTopN() == null ? 10 : r.getTopN();
            if (tn < 1 || tn > 100) throw new BizException(BizErrorCode.BIZ_ERROR, "topN 需在 1-100");
            r.setTopN(tn);
        } else {
            r.setTopN(null);
        }
        if (r.getItems() == null || r.getItems().isEmpty()) throw new BizException(BizErrorCode.BIZ_ERROR, "items 不能为空");
        Map<String, Map<String, Object>> mm = new HashMap<>();
        for (Map<String, Object> m : metricMapper.listMetrics()) mm.put(String.valueOf(m.get("metricCode")), m);
        for (QuantRuleItemRequest it : r.getItems()) {
            if (it.getMetricCode() == null || !mm.containsKey(it.getMetricCode().trim())) throw new BizException(BizErrorCode.BIZ_ERROR, "未知指标: " + it.getMetricCode());
            it.setMetricCode(it.getMetricCode().trim());
            if ("TRIGGER".equals(type)) {
                String op = it.getOperator() == null ? "" : it.getOperator().trim().toUpperCase();
                if (!OPS.contains(op)) throw new BizException(BizErrorCode.BIZ_ERROR, "operator 只支持 > >= < <= BETWEEN: " + it.getOperator());
                if (it.getThreshold1() == null) throw new BizException(BizErrorCode.BIZ_ERROR, "触发条件缺少 threshold1: " + it.getMetricCode());
                if ("BETWEEN".equals(op)) {
                    if (it.getThreshold2() == null || it.getThreshold2().compareTo(it.getThreshold1()) < 0)
                        throw new BizException(BizErrorCode.BIZ_ERROR, "BETWEEN 的 threshold2 必须 >= threshold1");
                } else it.setThreshold2(null);
                it.setOperator(op);
                it.setWeight(null);
            } else {
                if (it.getWeight() == null || it.getWeight().signum() <= 0) throw new BizException(BizErrorCode.BIZ_ERROR, "评分项 weight 必须 > 0: " + it.getMetricCode());
                it.setOperator(null);
                it.setThreshold1(null);
                it.setThreshold2(null);
            }
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> run(String ruleId, String dateStr) {
        Map<String, Object> rule = ruleMapper.selectRule(ruleId);
        if (rule == null) throw new BizException(BizErrorCode.BIZ_ERROR, "量化规则不存在: " + ruleId);
        LocalDate date = metricService.resolveDate(dateStr);
        String industryCode = String.valueOf(rule.get("industryCode"));
        List<Map<String, Object>> universe = metricService.members(industryCode);
        if (universe.isEmpty()) throw new BizException(BizErrorCode.BIZ_ERROR, "行业股票池为空: " + industryCode);
        List<Map<String, Object>> items = ruleMapper.listItems(ruleId);
        // PHASE3-17：*_HFQ 规则走独立的后复权指标路径，不重算/覆盖旧 quant_metric_value。
        boolean hfqRule = items.stream().anyMatch(it -> String.valueOf(it.get("metricCode")).endsWith("_HFQ"));
        if (hfqRule) metricService.computeHfq(date.toString(), industryCode);
        else metricService.compute(date.toString(), industryCode);
        List<String> codes = new ArrayList<>();
        Map<String, String> nameByCode = new HashMap<>();
        for (Map<String, Object> u : universe) {
            String c = String.valueOf(u.get("code"));
            codes.add(c);
            nameByCode.put(c, u.get("name") == null ? c : String.valueOf(u.get("name")));
        }
        List<Map<String, Object>> vrows = metricMapper.listValuesForCodes(date, codes);
        Map<String, Map<String, Double>> vmap = new HashMap<>();
        for (Map<String, Object> vr : vrows) {
            String c = String.valueOf(vr.get("code"));
            vmap.computeIfAbsent(c, k -> new HashMap<>())
                .put(String.valueOf(vr.get("metricCode")), vr.get("value") == null ? null : ((Number) vr.get("value")).doubleValue());
        }
        Map<String, Map<String, Object>> metricByCode = new HashMap<>();
        for (Map<String, Object> m : metricMapper.listMetrics()) metricByCode.put(String.valueOf(m.get("metricCode")), m);

        String type = String.valueOf(rule.get("ruleType"));
        List<Map<String, Object>> results = new ArrayList<>();
        if ("TRIGGER".equals(type)) {
            String logic = String.valueOf(rule.getOrDefault("logicOp", "AND"));
            for (String code : codes) {
                List<Map<String, Object>> det = new ArrayList<>();
                boolean any = false, all = true;
                for (Map<String, Object> it : items) {
                    String metric = String.valueOf(it.get("metricCode"));
                    Double v = vmap.getOrDefault(code, Map.of()).get(metric);
                    boolean pass = v != null && compare(v, String.valueOf(it.get("operator")),
                            it.get("threshold1") == null ? null : ((Number) it.get("threshold1")).doubleValue(),
                            it.get("threshold2") == null ? null : ((Number) it.get("threshold2")).doubleValue());
                    any |= pass; all &= pass;
                    Map<String, Object> d = new LinkedHashMap<>();
                    d.put("metricCode", metric); d.put("value", v); d.put("operator", it.get("operator"));
                    d.put("threshold1", it.get("threshold1")); d.put("threshold2", it.get("threshold2")); d.put("pass", pass);
                    det.add(d);
                }
                boolean hit = "OR".equals(logic) ? any : all;
                Map<String, Object> detail = new LinkedHashMap<>();
                detail.put("logic", logic); detail.put("passed", hit); detail.put("items", det);
                Map<String, Object> r = new LinkedHashMap<>();
                r.put("code", code); r.put("name", nameByCode.get(code)); r.put("triggered", hit ? 1 : 0);
                r.put("score", null); r.put("detail", detail);
                results.add(r);
            }
            results.sort(Comparator.comparing((Map<String, Object> x) -> ((Number) x.get("triggered")).intValue() == 0 ? 1 : 0)
                    .thenComparing(x -> String.valueOf(x.get("code"))));
            for (int i = 0; i < results.size(); i++) results.get(i).put("rankNo", i + 1);
        } else {
            Map<String, double[]> sortedByMetric = new HashMap<>();
            for (Map<String, Object> it : items) {
                String metric = String.valueOf(it.get("metricCode"));
                double[] arr = codes.stream().map(c -> vmap.getOrDefault(c, Map.of()).get(metric))
                        .filter(java.util.Objects::nonNull).mapToDouble(Double::doubleValue).sorted().toArray();
                sortedByMetric.put(metric, arr);
            }
            double totalWeight = 0;
            for (Map<String, Object> it : items) totalWeight += ((Number) it.get("weight")).doubleValue();
            for (String code : codes) {
                double sw = 0;
                List<Map<String, Object>> det = new ArrayList<>();
                for (Map<String, Object> it : items) {
                    String metric = String.valueOf(it.get("metricCode"));
                    Double v = vmap.getOrDefault(code, Map.of()).get(metric);
                    double weight = ((Number) it.get("weight")).doubleValue();
                    double p;
                    if (v == null) p = 0;
                    else {
                        String dir = String.valueOf(metricByCode.get(metric).get("direction"));
                        if ("NEUTRAL".equals(dir)) p = Math.max(0, 1 - Math.abs(v - 50) / 50.0);
                        else {
                            double rank = percentile(sortedByMetric.get(metric), v);
                            p = "LOWER".equals(dir) ? 1 - rank : rank;
                        }
                    }
                    sw += weight * p;
                    Map<String, Object> d = new LinkedHashMap<>();
                    d.put("metricCode", metric); d.put("value", v); d.put("weight", weight);
                    d.put("percentile", round4(p)); d.put("direction", metricByCode.get(metric).get("direction"));
                    det.add(d);
                }
                double score = totalWeight == 0 ? 0 : 100 * sw / totalWeight;
                Map<String, Object> r = new LinkedHashMap<>();
                r.put("code", code); r.put("name", nameByCode.get(code)); r.put("triggered", 0);
                r.put("score", BigDecimal.valueOf(score).setScale(2, RoundingMode.HALF_UP));
                r.put("detail", Map.of("items", det));
                results.add(r);
            }
            results.sort((a, b) -> Double.compare(((BigDecimal) b.get("score")).doubleValue(), ((BigDecimal) a.get("score")).doubleValue()));
            int topN = rule.get("topN") == null ? 10 : ((Number) rule.get("topN")).intValue();
            for (int i = 0; i < results.size(); i++) {
                results.get(i).put("rankNo", i + 1);
                if (i < topN) results.get(i).put("triggered", 1);
            }
        }

        long hits = results.stream().filter(x -> ((Number) x.get("triggered")).intValue() == 1).count();
        double avgScore = 0; int sc = 0;
        for (Map<String, Object> r : results) if (r.get("score") != null) { avgScore += ((BigDecimal) r.get("score")).doubleValue(); sc++; }
        String runId = "QRUN-" + IdGeneratorUtil.getId();
        Map<String, Object> run = new LinkedHashMap<>();
        run.put("runId", runId); run.put("ruleId", ruleId); run.put("ruleVersion", rule.get("version"));
        run.put("tradeDate", date); run.put("industryCode", industryCode); run.put("universeSize", results.size());
        run.put("hitCount", (int) hits); run.put("avgScore", sc == 0 ? null : BigDecimal.valueOf(avgScore / sc).setScale(2, RoundingMode.HALF_UP));
        run.put("topN", rule.get("topN"));
        ruleMapper.insertRun(run);
        for (Map<String, Object> r : results) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("runId", runId); row.put("code", r.get("code")); row.put("name", r.get("name"));
            row.put("triggered", r.get("triggered")); row.put("score", r.get("score")); row.put("rankNo", r.get("rankNo"));
            row.put("detailJson", json(r.get("detail")));
            ruleMapper.insertResult(row);
        }
        log.info("量化规则已运行: {} runId={} date={} universe={} hits={}", ruleId, runId, date, results.size(), hits);
        return getRun(runId);
    }

    public List<Map<String, Object>> listRuns(String ruleId, Integer limit) {
        if (ruleMapper.selectRule(ruleId) == null) throw new BizException(BizErrorCode.BIZ_ERROR, "量化规则不存在: " + ruleId);
        int lim = limit == null ? 20 : Math.min(Math.max(limit, 1), 100);
        return ruleMapper.listRuns(ruleId, lim);
    }

    public Map<String, Object> getRun(String runId) {
        Map<String, Object> run = ruleMapper.selectRun(runId);
        if (run == null) throw new BizException(BizErrorCode.BIZ_ERROR, "规则运行不存在: " + runId);
        List<Map<String, Object>> results = ruleMapper.listResults(runId);
        for (Map<String, Object> r : results) {
            Object raw = r.remove("detailJson");
            if (raw != null) {
                try { r.put("detail", objectMapper.readValue(String.valueOf(raw), Object.class)); }
                catch (Exception e) { r.put("detail", String.valueOf(raw)); }
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("run", run); out.put("results", results);
        return out;
    }

    private boolean compare(double v, String op, Double t1, Double t2) {
        if (t1 == null) return false;
        switch (op) {
            case ">": return v > t1;
            case ">=": return v >= t1;
            case "<": return v < t1;
            case "<=": return v <= t1;
            case "BETWEEN": return t2 != null && v >= t1 && v <= t2;
            default: return false;
        }
    }

    private double percentile(double[] sorted, double v) {
        if (sorted == null || sorted.length == 0) return 0;
        int less = 0, eq = 0;
        for (double x : sorted) { if (x < v) less++; else if (x == v) eq++; }
        return (less + 0.5 * eq) / sorted.length;
    }

    private double round4(double v) { return Math.round(v * 10000d) / 10000d; }

    private String json(Object v) {
        try { return objectMapper.writeValueAsString(v); }
        catch (Exception e) { return "{}"; }
    }
}
