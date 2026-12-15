package com.hakira.ledger.trade.service;

import com.hakira.common.exception.BizErrorCode;
import com.hakira.common.exception.BizException;
import com.hakira.common.pojo.common.PageResult;
import com.hakira.ledger.trade.dto.market.MarketCalendarItem;
import com.hakira.ledger.trade.dto.market.MarketDailyBarItem;
import com.hakira.ledger.trade.dto.market.MarketDailyBarResponse;
import com.hakira.ledger.trade.dto.market.MarketDatasetItem;
import com.hakira.ledger.trade.dto.market.MarketFactorEvent;
import com.hakira.ledger.trade.dto.market.MarketIndexBarItem;
import com.hakira.ledger.trade.dto.market.MarketIndexBarResponse;
import com.hakira.ledger.trade.dto.market.MarketInstrumentItem;
import com.hakira.ledger.trade.dto.market.MarketMinuteBarItem;
import com.hakira.ledger.trade.dto.market.MarketMinuteBarResponse;
import com.hakira.ledger.trade.dto.market.MarketJobItem;
import com.hakira.ledger.trade.mapper.MarketDataMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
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
    private static final Set<Integer> MINUTE_INTERVALS = Set.of(1, 5, 15, 30, 60);
    private static final int PRICE_SCALE = 4;

    private final MarketDataMapper marketDataMapper;

    public PageResult<MarketInstrumentItem> instruments(String market, String assetType,
                                                         String status, String keyword,
                                                         int page, int size) {
        int p = Math.max(page, 1);
        int s = Math.min(Math.max(size, 1), 200);
        long total = marketDataMapper.instrumentCount(market, assetType, status, keyword);
        return PageResult.of(marketDataMapper.instruments(market, assetType, status, keyword, (p - 1) * s, s),
                total, p, s);
    }

    public List<MarketCalendarItem> calendar(String start, String end) {
        return marketDataMapper.calendar(parseDate(start, "start"), parseDate(end, "end"));
    }

    public MarketDailyBarResponse dailyBars(String code, String start, String end, String adjust) {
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
        List<MarketDailyBarItem> bars = marketDataMapper.dailyBars(code, from, to);
        MarketDailyBarResponse response = new MarketDailyBarResponse();
        response.setCode(code);
        response.setName(marketDataMapper.instrumentName(code));
        response.setAdjust(mode);
        if ("none".equals(mode) || bars.isEmpty()) {
            response.setItems(bars);
        } else {
            String assetType = marketDataMapper.instrumentAssetType(code);
            response.setItems(adjustBars(bars, marketDataMapper.adjustFactors(code),
                    "ETF".equalsIgnoreCase(assetType), mode));
        }
        return response;
    }

    private LocalDate parseDate(String value, String name) {
        try {
            return LocalDate.parse(value);
        } catch (DateTimeParseException | NullPointerException e) {
            throw new BizException(BizErrorCode.BIZ_ERROR, name + " 日期格式须为 yyyy-MM-dd");
        }
    }

    private List<MarketDailyBarItem> adjustBars(List<MarketDailyBarItem> bars,
                                                List<MarketFactorEvent> events,
                                                boolean etf, String mode) {
        BigDecimal latestFactor = null;
        BigDecimal latestDividend = null;
        for (MarketFactorEvent e : events) {
            if (e.getFactor() != null) {
                latestFactor = e.getFactor();
            }
            if (e.getCumDividend() != null) {
                latestDividend = e.getCumDividend();
            }
        }
        boolean hfq = "hfq".equals(mode);
        BigDecimal effFactor = BigDecimal.ONE;
        BigDecimal effDividend = BigDecimal.ZERO;
        int cursor = -1;
        List<MarketDailyBarItem> out = new ArrayList<>(bars.size());
        for (MarketDailyBarItem bar : bars) {
            LocalDate d = bar.getTradeDate();
            while (cursor + 1 < events.size() && !events.get(cursor + 1).getTradeDate().isAfter(d)) {
                cursor++;
                MarketFactorEvent e = events.get(cursor);
                if (e.getFactor() != null) {
                    effFactor = e.getFactor();
                }
                if (e.getCumDividend() != null) {
                    effDividend = e.getCumDividend();
                }
            }
            MarketDailyBarItem row = copyOf(bar);
            if (etf) {
                BigDecimal uLatest = latestDividend != null ? latestDividend : BigDecimal.ZERO;
                // hfq: p + u_t；qfq: p - (u_latest - u_t)
                BigDecimal delta = hfq ? effDividend : uLatest.subtract(effDividend);
                row.setOpen(shift(row.getOpen(), delta, hfq));
                row.setHigh(shift(row.getHigh(), delta, hfq));
                row.setLow(shift(row.getLow(), delta, hfq));
                row.setClose(shift(row.getClose(), delta, hfq));
                row.setPreClose(shift(row.getPreClose(), delta, hfq));
                row.setCumDividend(effDividend);
            } else {
                BigDecimal fLatest = latestFactor != null ? latestFactor : BigDecimal.ONE;
                BigDecimal priceFactor = hfq ? effFactor
                        : effFactor.divide(fLatest, 10, RoundingMode.HALF_UP);
                row.setOpen(multiply(row.getOpen(), priceFactor));
                row.setHigh(multiply(row.getHigh(), priceFactor));
                row.setLow(multiply(row.getLow(), priceFactor));
                row.setClose(multiply(row.getClose(), priceFactor));
                row.setPreClose(multiply(row.getPreClose(), priceFactor));
                row.setAdjustFactor(effFactor);
            }
            out.add(row);
        }
        return out;
    }

    private MarketDailyBarItem copyOf(MarketDailyBarItem bar) {
        MarketDailyBarItem row = new MarketDailyBarItem();
        row.setCode(bar.getCode());
        row.setTradeDate(bar.getTradeDate());
        row.setOpen(bar.getOpen());
        row.setHigh(bar.getHigh());
        row.setLow(bar.getLow());
        row.setClose(bar.getClose());
        row.setPreClose(bar.getPreClose());
        row.setVolume(bar.getVolume());
        row.setAmount(bar.getAmount());
        row.setTurnoverRate(bar.getTurnoverRate());
        row.setTradeStatus(bar.getTradeStatus());
        row.setBatchId(bar.getBatchId());
        return row;
    }

    private BigDecimal multiply(BigDecimal raw, BigDecimal factor) {
        return raw == null ? null : raw.multiply(factor).setScale(PRICE_SCALE, RoundingMode.HALF_UP);
    }

    private BigDecimal shift(BigDecimal raw, BigDecimal delta, boolean plus) {
        if (raw == null) {
            return null;
        }
        return (plus ? raw.add(delta) : raw.subtract(delta)).setScale(PRICE_SCALE, RoundingMode.HALF_UP);
    }

    public MarketMinuteBarResponse minuteBars(String code, String tradeDate, Integer interval) {
        if (code == null || code.isBlank()) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "code 不能为空");
        }
        int period = interval == null ? 5 : interval;
        if (!MINUTE_INTERVALS.contains(period)) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "interval 只支持 1/5/15/30/60");
        }
        MarketMinuteBarResponse response = new MarketMinuteBarResponse();
        response.setCode(code);
        response.setName(marketDataMapper.instrumentName(code));
        response.setInterval(period);
        LocalDate date;
        if (tradeDate != null && !tradeDate.isBlank()) {
            date = parseDate(tradeDate, "tradeDate");
        } else {
            date = marketDataMapper.latestMinuteDate(code, period);
        }
        if (date == null) {
            response.setItems(List.of());
            return response;
        }
        response.setTradeDate(date);
        response.setItems(marketDataMapper.minuteBars(code, date, period));
        return response;
    }

    public MarketIndexBarResponse indexBars(String code, String start, String end) {
        if (code == null || code.isBlank()) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "code 不能为空");
        }
        LocalDate from = parseDate(start, "start");
        LocalDate to = parseDate(end, "end");
        if (from.isAfter(to)) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "start 不能晚于 end");
        }
        MarketIndexBarResponse response = new MarketIndexBarResponse();
        response.setCode(code);
        response.setName(marketDataMapper.indexName(code));
        response.setItems(marketDataMapper.indexBars(code, from, to));
        return response;
    }

    public PageResult<MarketJobItem> jobs(int page, int size) {
        int p = Math.max(page, 1);
        int s = Math.min(Math.max(size, 1), 200);
        return PageResult.of(marketDataMapper.jobs((p - 1) * s, s), marketDataMapper.jobCount(), p, s);
    }

    public List<MarketDatasetItem> datasets(String dataType) {
        return marketDataMapper.datasets(dataType, 100);
    }
}
