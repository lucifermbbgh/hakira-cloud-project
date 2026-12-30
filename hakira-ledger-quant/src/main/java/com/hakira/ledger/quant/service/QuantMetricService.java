package com.hakira.ledger.quant.service;

import com.hakira.common.exception.BizErrorCode;
import com.hakira.common.exception.BizException;
import com.hakira.ledger.quant.mapper.QuantIndustryMapper;
import com.hakira.ledger.quant.mapper.QuantMetricMapper;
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
    public static final List<String> HFQ_METRIC_CODES = List.of(
            "TREND_STRENGTH_HFQ", "ROC20_HFQ", "VOL20_HFQ", "AMT20_HFQ", "RSI14_HFQ");
    private static final String[] HFQ_BASE_CODES = {
            "TREND_STRENGTH", "ROC20", "VOL20", "AMT20", "RSI14"};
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

    /**
     * PHASE3-17：计算同一公式的后复权指标集，仅写 *_HFQ 指标码；不触碰旧 quant_metric_value。
     * hfq 四价 = raw open/high/low/close × 生效的后复权因子（与 MarketDataService hfq 同口径、价格保留4位小数）；
     * amount 保持原始成交额（不随复权价缩放），供 AMT20_HFQ 使用。
     */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> computeHfq(String dateStr, String industryCode) {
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
        List<Map<String, Object>> factors = metricMapper.selectAdjustFactors(codes);
        Map<String, List<Map<String, Object>>> factorsByCode = new HashMap<>();
        for (Map<String, Object> f : factors) {
            factorsByCode.computeIfAbsent(String.valueOf(f.get("code")), k -> new ArrayList<>()).add(f);
        }
        int valueRows = 0;
        int codeWithMetrics = 0;
        int skippedNoBar = 0;
        int staleRowsRemoved = 0;
        for (String code : codes) {
            List<Map<String, Object>> bs = byCode.getOrDefault(code, List.of());
            // A suspended/no-bar day must NOT reuse an older bar for ranking.
            boolean hasCurrentBar = bs.stream().anyMatch(b -> date.equals(toLocalDate(b.get("tradeDate"))));
            if (!hasCurrentBar) {
                staleRowsRemoved += metricMapper.deleteHfqValues(date, code);
                skippedNoBar++;
                continue;
            }
            Map<String, Double> base = calc(adjustHfqBars(bs, factorsByCode.getOrDefault(code, List.of())));
            Map<String, Double> vals = new LinkedHashMap<>();
            for (String baseCode : HFQ_BASE_CODES) {
                Double v = base.get(baseCode);
                if (v != null) vals.put(baseCode + "_HFQ", v);
            }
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
        out.put("metricSet", "HFQ");
        out.put("universeSize", codes.size());
        out.put("codesWithMetrics", codeWithMetrics);
        out.put("valueRows", valueRows);
        out.put("codesSkippedNoBar", skippedNoBar);
        out.put("staleHfqRowsRemoved", staleRowsRemoved);
        log.info("HFQ 指标已计算: date={}, industry={}, universe={}, valueRows={}, skippedNoBar={}, staleRemoved={}", date, industryCode, codes.size(), valueRows, skippedNoBar, staleRowsRemoved);
        return out;
    }

    /** 后复权四价 + 原始成交额；factor 按 tradeDate 向前生效，无记录/首次记录前为1。 */
    static List<Map<String, Object>> adjustHfqBars(List<Map<String, Object>> bars,
                                                   List<Map<String, Object>> factorRows) {
        if (bars == null || bars.isEmpty()) return List.of();
        List<Map<String, Object>> factors = new ArrayList<>(factorRows == null ? List.of() : factorRows);
        factors.sort(Comparator.comparing(f -> toLocalDate(f.get("tradeDate"))));
        BigDecimal factor = BigDecimal.ONE;
        int cursor = 0;
        List<Map<String, Object>> out = new ArrayList<>(bars.size());
        for (Map<String, Object> bar : bars) {
            LocalDate d = toLocalDate(bar.get("tradeDate"));
            while (cursor < factors.size() && !toLocalDate(factors.get(cursor).get("tradeDate")).isAfter(d)) {
                Object fv = factors.get(cursor).get("factor");
                if (fv != null) factor = new BigDecimal(fv.toString());
                cursor++;
            }
            Map<String, Object> copy = new LinkedHashMap<>(bar);
            for (String field : new String[]{"open", "high", "low", "close"}) {
                Object raw = bar.get(field);
                if (raw == null) continue;
                BigDecimal price = raw instanceof BigDecimal bd ? bd : new BigDecimal(raw.toString());
                copy.put(field, price.multiply(factor).setScale(4, RoundingMode.HALF_UP));
            }
            copy.put("hfqFactor", factor);
            copy.put("tradeDate", d);
            out.add(copy);
        }
        return out;
    }

    private static LocalDate toLocalDate(Object o) {
        if (o instanceof LocalDate d) return d;
        if (o instanceof java.sql.Date sd) return sd.toLocalDate();
        if (o instanceof java.sql.Timestamp ts) return ts.toLocalDateTime().toLocalDate();
        return LocalDate.parse(String.valueOf(o).substring(0, 10));
    }

    private Map<String, Double> calc(List<Map<String, Object>> raw) {
        // PHASE3-07：公式抽到研究底座共享 FactorCalculator，旧 /quant/metrics/compute 行为与数值不变
        return com.hakira.ledger.quant.research.support.FactorCalculator.calc(raw);
    }
}
