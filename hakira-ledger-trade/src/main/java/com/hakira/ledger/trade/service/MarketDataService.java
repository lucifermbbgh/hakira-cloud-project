package com.hakira.ledger.trade.service;

import com.hakira.common.exception.BizErrorCode;
import com.hakira.common.exception.BizException;
import com.hakira.common.pojo.common.PageResult;
import com.hakira.ledger.trade.mapper.MarketDataMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * PHASE2-05 行情数据查询。
 * <p>
 * 日线复权口径（PHASE2-05 详细设计 §五）：
 * - none：原样返回未复权行情；
 * - hfq（后复权）：股票 close × f_t；ETF close + u_t（加法复权）；
 * - qfq（前复权）：股票 close × f_t / f_latest；ETF close − (u_latest − u_t)；
 * f/u 来自 market_adjust_factor（稀疏变更点，按日期向前生效）。
 */
@Service
@RequiredArgsConstructor
public class MarketDataService {

    private static final Set<String> ADJUST_MODES = Set.of("none", "qfq", "hfq");
    private static final int PRICE_SCALE = 4;

    private final MarketDataMapper marketDataMapper;

    public PageResult<Map<String, Object>> instruments(String market, String assetType,
                                                        String status, String keyword,
                                                        int page, int size) {
        int p = Math.max(page, 1);
        int s = Math.min(Math.max(size, 1), 200);
        long total = marketDataMapper.instrumentCount(market, assetType, status, keyword);
        return PageResult.of(marketDataMapper.instruments(market, assetType, status, keyword, (p - 1) * s, s),
                total, p, s);
    }

    public List<Map<String, Object>> calendar(String start, String end) {
        return marketDataMapper.calendar(parseDate(start, "start"), parseDate(end, "end"));
    }

    public Map<String, Object> dailyBars(String code, String start, String end, String adjust) {
        if (code == null || code.isBlank()) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "code 不能为空");
        }
        String mode = (adjust == null || adjust.isBlank()) ? "none" : adjust.trim().toLowerCase();
        if (!ADJUST_MODES.contains(mode)) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "adjust 只支持 none/qfq/hfq");
        }
        LocalDate from = parseDate(start, "start");
        LocalDate to = parseDate(end, "end");
        if (from.isAfter(to)) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "start 不能晚于 end");
        }
        List<Map<String, Object>> bars = marketDataMapper.dailyBars(code, from, to);
        List<Map<String, Object>> items;
        if ("none".equals(mode) || bars.isEmpty()) {
            items = bars;
        } else {
            String assetType = marketDataMapper.instrumentAssetType(code);
            items = adjustBars(bars, marketDataMapper.adjustFactors(code),
                    "ETF".equalsIgnoreCase(assetType), mode);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("code", code);
        result.put("adjust", mode);
        result.put("items", items);
        return result;
    }

    private LocalDate parseDate(String value, String name) {
        try {
            return LocalDate.parse(value);
        } catch (DateTimeParseException | NullPointerException e) {
            throw new BizException(BizErrorCode.BIZ_ERROR, name + " 日期格式须为 yyyy-MM-dd");
        }
    }

    private static class FactorEvent {
        String date;
        BigDecimal factor;
        BigDecimal cumDividend;
    }

    private List<Map<String, Object>> adjustBars(List<Map<String, Object>> bars,
                                                 List<Map<String, Object>> factorRows,
                                                 boolean etf, String mode) {
        List<FactorEvent> events = new ArrayList<>();
        for (Map<String, Object> r : factorRows) {
            FactorEvent e = new FactorEvent();
            e.date = String.valueOf(r.get("tradeDate"));
            e.factor = toDecimal(r.get("factor"));
            e.cumDividend = toDecimal(r.get("cumDividend"));
            events.add(e);
        }
        BigDecimal latestFactor = null;
        BigDecimal latestDividend = null;
        for (FactorEvent e : events) {
            if (e.factor != null) {
                latestFactor = e.factor;
            }
            if (e.cumDividend != null) {
                latestDividend = e.cumDividend;
            }
        }
        boolean hfq = "hfq".equals(mode);
        BigDecimal effFactor = BigDecimal.ONE;
        BigDecimal effDividend = BigDecimal.ZERO;
        int cursor = -1;
        List<Map<String, Object>> out = new ArrayList<>(bars.size());
        for (Map<String, Object> bar : bars) {
            String d = String.valueOf(bar.get("tradeDate"));
            while (cursor + 1 < events.size() && events.get(cursor + 1).date.compareTo(d) <= 0) {
                cursor++;
                FactorEvent e = events.get(cursor);
                if (e.factor != null) {
                    effFactor = e.factor;
                }
                if (e.cumDividend != null) {
                    effDividend = e.cumDividend;
                }
            }
            Map<String, Object> row = new LinkedHashMap<>(bar);
            BigDecimal priceFactor;
            if (etf) {
                BigDecimal uLatest = latestDividend != null ? latestDividend : BigDecimal.ZERO;
                // hfq: p + u_t；qfq: p - (u_latest - u_t)
                BigDecimal delta = hfq ? effDividend : uLatest.subtract(effDividend);
                for (String field : new String[]{"open", "high", "low", "close", "preClose"}) {
                    BigDecimal raw = toDecimal(bar.get(field));
                    if (raw != null) {
                        row.put(field, scale(hfq ? raw.add(delta) : raw.subtract(delta)));
                    }
                }
                row.put("cumDividend", effDividend);
            } else {
                BigDecimal fLatest = latestFactor != null ? latestFactor : BigDecimal.ONE;
                priceFactor = hfq ? effFactor : effFactor.divide(fLatest, 10, RoundingMode.HALF_UP);
                for (String field : new String[]{"open", "high", "low", "close", "preClose"}) {
                    BigDecimal raw = toDecimal(bar.get(field));
                    if (raw != null) {
                        row.put(field, scale(raw.multiply(priceFactor)));
                    }
                }
                row.put("adjustFactor", effFactor);
            }
            out.add(row);
        }
        return out;
    }

    private BigDecimal toDecimal(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof BigDecimal bd) {
            return bd;
        }
        try {
            return new BigDecimal(String.valueOf(value));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private BigDecimal scale(BigDecimal value) {
        return value.setScale(PRICE_SCALE, RoundingMode.HALF_UP);
    }

    public PageResult<Map<String, Object>> jobs(int page, int size) {
        int p = Math.max(page, 1);
        int s = Math.min(Math.max(size, 1), 200);
        return PageResult.of(marketDataMapper.jobs((p - 1) * s, s), marketDataMapper.jobCount(), p, s);
    }

    public List<Map<String, Object>> datasets(String dataType) {
        return marketDataMapper.datasets(dataType, 100);
    }
}
