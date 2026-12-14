package com.hakira.ledger.trade.service;

import com.hakira.common.pojo.common.PageResult;
import com.hakira.ledger.trade.mapper.MarketDataMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * PHASE2-05 行情数据查询。
 */
@Service
@RequiredArgsConstructor
public class MarketDataService {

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
        return marketDataMapper.calendar(LocalDate.parse(start), LocalDate.parse(end));
    }

    public List<Map<String, Object>> dailyBars(String code, String start, String end) {
        return marketDataMapper.dailyBars(code, LocalDate.parse(start), LocalDate.parse(end));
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
