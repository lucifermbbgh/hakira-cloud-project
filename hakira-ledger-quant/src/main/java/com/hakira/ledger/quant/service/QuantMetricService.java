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
        List<Map<String, Object>> bars = new ArrayList<>();
        for (Map<String, Object> r : raw) {
            Object cl = r.get("close");
            if (cl != null && dbl(cl) > 0) bars.add(r);
        }
        int n = bars.size();
        double[] c = new double[n];
        double[] amt = new double[n];
        for (int i = 0; i < n; i++) {
            c[i] = dbl(bars.get(i).get("close"));
            Object a = bars.get(i).get("amount");
            amt[i] = a == null ? 0 : dbl(a);
        }
        Map<String, Double> m = new LinkedHashMap<>();
        if (n >= 20) {
            double ma20 = avg(c, n - 20, n);
            m.put("MA20", ma20);
            m.put("CLOSE_MA20_DIST", c[n - 1] / ma20 - 1);
            m.put("AMT20", avg(amt, n - 20, n));
        }
        if (n >= 60) {
            double ma60 = avg(c, n - 60, n);
            m.put("MA60", ma60);
            m.put("TREND_STRENGTH", c[n - 1] / ma60 - 1);
        }
        if (n >= 21) {
            m.put("ROC20", c[n - 1] / c[n - 21] - 1);
            double[] rs = new double[20];
            for (int i = n - 20, j = 0; i < n; i++, j++) rs[j] = c[i] / c[i - 1] - 1;
            double mean = 0; for (double x : rs) mean += x; mean /= rs.length;
            double sq = 0; for (double x : rs) sq += (x - mean) * (x - mean);
            double st = rs.length > 1 ? Math.sqrt(sq / (rs.length - 1)) : 0;
            m.put("VOL20", st * Math.sqrt(252));
        }
        if (n >= 15) {
            double gain = 0, loss = 0;
            for (int i = n - 14; i < n; i++) {
                double d = c[i] - c[i - 1];
                if (d > 0) gain += d; else loss -= d;
            }
            double rsi;
            if (loss == 0) rsi = gain == 0 ? 50 : 100;
            else { double rs = gain / loss; rsi = 100 - 100 / (1 + rs); }
            m.put("RSI14", rsi);
        }
        if (n >= 25) {
            double now = avg(c, n - 20, n);
            double prev = avg(c, n - 25, n - 5);
            m.put("MA20_SLOPE", now / prev - 1);
        }
        return m;
    }

    private double avg(double[] a, int from, int to) {
        double s = 0; for (int i = from; i < to; i++) s += a[i];
        return s / (to - from);
    }
    private double dbl(Object o) { return o == null ? 0 : ((Number) o).doubleValue(); }
}
