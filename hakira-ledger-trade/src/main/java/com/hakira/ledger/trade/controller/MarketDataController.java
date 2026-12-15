package com.hakira.ledger.trade.controller;

import com.hakira.common.pojo.common.PageResult;
import com.hakira.common.pojo.common.Result;
import com.hakira.ledger.trade.service.MarketDataService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * PHASE2-05 行情数据只读接口。
 */
@RestController
@RequestMapping("/market")
@RequiredArgsConstructor
public class MarketDataController {

    private final MarketDataService marketDataService;

    @GetMapping("/instruments")
    public Result<PageResult<Map<String, Object>>> instruments(
            @RequestParam(value = "market", required = false) String market,
            @RequestParam(value = "assetType", required = false) String assetType,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "keyword", required = false) String keyword,
            @RequestParam(value = "page", defaultValue = "1") int page,
            @RequestParam(value = "size", defaultValue = "20") int size) {
        return Result.returnSuccess(marketDataService.instruments(market, assetType, status, keyword, page, size));
    }

    @GetMapping("/calendar")
    public Result<List<Map<String, Object>>> calendar(
            @RequestParam("start") String start,
            @RequestParam("end") String end) {
        return Result.returnSuccess(marketDataService.calendar(start, end));
    }

    @GetMapping("/bars/daily")
    public Result<Map<String, Object>> dailyBars(
            @RequestParam("code") String code,
            @RequestParam("start") String start,
            @RequestParam("end") String end,
            @RequestParam(value = "adjust", defaultValue = "none") String adjust) {
        return Result.returnSuccess(marketDataService.dailyBars(code, start, end, adjust));
    }

    @GetMapping("/jobs")
    public Result<PageResult<Map<String, Object>>> jobs(
            @RequestParam(value = "page", defaultValue = "1") int page,
            @RequestParam(value = "size", defaultValue = "20") int size) {
        return Result.returnSuccess(marketDataService.jobs(page, size));
    }

    @GetMapping("/datasets")
    public Result<List<Map<String, Object>>> datasets(
            @RequestParam(value = "dataType", required = false) String dataType) {
        return Result.returnSuccess(marketDataService.datasets(dataType));
    }
}
