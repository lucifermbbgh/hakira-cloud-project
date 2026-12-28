package com.hakira.ledger.quant.service;

import com.hakira.common.exception.BizErrorCode;
import com.hakira.common.exception.BizException;
import com.hakira.ledger.quant.mapper.QuantIndustryMapper;
import com.hakira.ledger.quant.mapper.QuantMetricMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** PHASE2-18 指标计算：日线 → MA/趋势/动量/波动/流动性/RSI → quant_metric_value 快照。 */
@Service
@Slf4j
@RequiredArgsConstructor
public class QuantMetricService {

    public static final String STANDARD = "SW2021";
    private final QuantMetricMapper metricMapper;
    private final QuantIndustryMapper industryMapper;

    public List<Map<String, Object>> listMetrics() { return metricMapper.listMetrics(); }

    public LocalDate resolveDate(String s) {
        if (s == null || s.isBlank()) {
            LocalDate d = metricMapper.latestTradeDate();
            if (d == null) throw new BizException(BizErrorCode.BIZ_ERROR, "market_daily_bar 无行情");
            return d;
        }
        try { return LocalDate.parse(s.trim()); }
        catch (Exception e) { throw new BizException(BizErrorCode.BIZ_ERROR, "tradeDate 格式应为 yyyy-MM-dd"); }
    }

    public List<Map<String, Object>> industries() {
        List<Map<String, Object>> nodes = industryMapper.listNodes(STANDARD);
        List<Map<String, Object>> members = industryMapper.listMembers(STANDARD);
        for (Map<String, Object> n : nodes) {
            String code = String.valueOf(n.get("industryCode"));
            long c = 0;
            for (Map<String, Object> m : members) {
                String ic = String.valueOf(m.get("industryCode"));
                if (ic.equals(code) || ic.startsWith(code + "-")) c++;
            }
            n.put("memberCount", c);
        }
        return nodes;
    }

    public List<Map<String, Object>> members(String industryCode) {
        List<Map<String, Object>> all = industryMapper.listMembers(STANDARD);
        if (industryCode == null || industryCode.isBlank()) return all;
        String c = industryCode.trim();
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> m : all) {
            String ic = String.valueOf(m.get("industryCode"));
            if (ic.equals(c) || ic.startsWith(c + "-")) out.add(m);
        }
        return out;
    }

    public Set<String> industryCodes() {
        Set<String> s = new HashSet<>();
        for (Map<String, Object> n : industryMapper.listNodes(STANDARD)) s.add(String.valueOf(n.get("industryCode")));
        return s;
    }

    public List<Map<String, Object>> values(String dateStr, String code) {
        LocalDate date = resolveDate(dateStr);
        return metricMapper.listValuesForCode(date, code);
    }

    public List<Map<String, Object>> series(String metricCode, String code, String fromStr, String toStr, boolean cumulative) {
        if (metricCode == null || metricCode.isBlank()) throw new BizException(BizErrorCode.BIZ_ERROR, "metricCode 必填");
        if (code == null || code.isBlank()) throw new BizException(BizErrorCode.BIZ_ERROR, "code 必填");
        LocalDate to = resolveDate(toStr);
        LocalDate from = fromStr == null || fromStr.isBlank() ? to.minusDays(90) : resolveDate(fromStr);
        if (from.isAfter(to)) throw new BizException(BizErrorCode.BIZ_ERROR, "from 不能晚于 to");
        if (from.isBefore(to.minusDays(366))) throw new BizException(BizErrorCode.BIZ_ERROR, "时间序列最多 366 天");
        List<Map<String, Object>> rows = metricMapper.listSeries(metricCode.trim(), code.trim(), from, to);
        if (cumulative) {
            BigDecimal running = BigDecimal.ZERO;
            for (Map<String, Object> row : rows) {
                Object v = row.get("value");
                if (v instanceof Number n) running = running.add(new BigDecimal(n.toString()));
                row.put("cumulativeValue", running);
            }
        }
        return rows;
    }

    /** 计算并持久化某日、某行业（L1 含所有二级）的 9 个指标；幂等 upsert。 */
    public Map<String, Object> compute(String dateStr, String industryCode) {
        LocalDate date = resolveDate(dateStr);
        List<Map<String, Object>> universe = members(industryCode);
        if (universe.isEmpty()) throw new BizException(BizErrorCode.BIZ_ERROR, "行业股票池为空: " + industryCode);
        List<String> codes = new ArrayList<>();
        for (Map<String, Object> m : universe) codes.add(String.valueOf(m.get("code")));
        List<Map<String, Object>> bars = metricMapper.selectBars(codes, date.minusDays(250), date);
        Map<String, List<Map<String, Object>>> byCode = new HashMap<>();
        for (Map<String, Object> b : bars) {
            byCode.computeIfAbsent(String.valueOf(b.get("code")), k -> new ArrayList<>()).add(b);
        }
        int valueRows = 0;
        int codeWithMetrics = 0;
        for (String code : codes) {
            List<Map<String, Object>> bs = byCode.getOrDefault(code, List.of());
            if (bs.isEmpty()) continue;
            Map<String, Double> vals = calc(bs);
            if (vals.isEmpty()) continue;
            codeWithMetrics++;
            for (Map.Entry<String, Double> e : vals.entrySet()) {
                BigDecimal v = BigDecimal.valueOf(e.getValue()).setScale(6, RoundingMode.HALF_UP);
                metricMapper.upsertValue(date, code, e.getKey(), v);
                valueRows++;
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("tradeDate", date.toString());
        out.put("industryCode", industryCode);
        out.put("universeSize", codes.size());
        out.put("codesWithMetrics", codeWithMetrics);
        out.put("valueRows", valueRows);
        log.info("量化指标已计算: date={}, industry={}, universe={}, valueRows={}", date, industryCode, codes.size(), valueRows);
        return out;
    }

    private Map<String, Double> calc(List<Map<String, Object>> raw) {
        // PHASE3-07：公式抽到研究底座共享 FactorCalculator，旧 /quant/metrics/compute 行为与数值不变
        return com.hakira.ledger.quant.research.support.FactorCalculator.calc(raw);
    }
}
