package com.hakira.ledger.trade.controller;

import com.hakira.common.pojo.common.PageResult;
import com.hakira.common.pojo.common.Result;
import com.hakira.ledger.trade.dto.market.MarketCalendarItem;
import com.hakira.ledger.trade.dto.market.MarketDailyBarResponse;
import com.hakira.ledger.trade.dto.market.MarketDatasetItem;
import com.hakira.ledger.trade.dto.market.MarketInstrumentItem;
import com.hakira.ledger.trade.dto.market.MarketJobItem;
import com.hakira.ledger.trade.service.MarketDataService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * PHASE2-05 行情数据只读接口。
 */
@Tag(name = "行情数据", description = "PHASE2-05 行情数据只读接口：标的、交易日历、日线（支持前复权/后复权）、采集任务、数据集")
@RestController
@RequestMapping("/market")
@RequiredArgsConstructor
public class MarketDataController {

    private final MarketDataService marketDataService;

    @Operation(summary = "行情标的列表（分页）",
            description = "分页查询 A 股/ETF 标的元数据（当前为 6972 只在市标的）。可按市场、资产类型、状态、代码/名称关键词筛选；结果按 market、code 排序；data.total 为满足条件的总数。")
    @GetMapping("/instruments")
    public Result<PageResult<MarketInstrumentItem>> instruments(
            @Parameter(description = "市场：SSE=上交所，SZSE=深交所", example = "SSE")
            @RequestParam(value = "market", required = false) String market,
            @Parameter(description = "资产类型：STOCK=股票，ETF=交易型基金", example = "STOCK")
            @RequestParam(value = "assetType", required = false) String assetType,
            @Parameter(description = "状态：ACTIVE=在市", example = "ACTIVE")
            @RequestParam(value = "status", required = false) String status,
            @Parameter(description = "代码或名称关键词（模糊匹配）", example = "600000")
            @RequestParam(value = "keyword", required = false) String keyword,
            @Parameter(description = "页码，从 1 开始", example = "1")
            @RequestParam(value = "page", defaultValue = "1") int page,
            @Parameter(description = "每页条数，取值 1-200", example = "20")
            @RequestParam(value = "size", defaultValue = "20") int size) {
        return Result.returnSuccess(marketDataService.instruments(market, assetType, status, keyword, page, size));
    }

    @Operation(summary = "交易日历查询",
            description = "按日期区间返回交易日历（每个交易日含上一/下一交易日）。start、end 必填，格式 yyyy-MM-dd；区间内无交易日时返回空数组。")
    @GetMapping("/calendar")
    public Result<List<MarketCalendarItem>> calendar(
            @Parameter(description = "起始日期（含），格式 yyyy-MM-dd", example = "2026-12-01")
            @RequestParam("start") String start,
            @Parameter(description = "结束日期（含），格式 yyyy-MM-dd", example = "2026-12-31")
            @RequestParam("end") String end) {
        return Result.returnSuccess(marketDataService.calendar(start, end));
    }

    @Operation(summary = "日线查询（支持复权）",
            description = "按标的与日期区间返回日线，按交易日升序。adjust=none 未复权原值（默认）；hfq 后复权（股票：原价×复权因子；ETF：原价+累计分红）；qfq 前复权（股票：原价×f_t/f_latest；ETF：原价−(u_latest−u_t)）。参数非法或 start>end 返回错误码 1000；无数据时 items 为空数组。")
    @GetMapping("/bars/daily")
    public Result<MarketDailyBarResponse> dailyBars(
            @Parameter(description = "标的代码，如 600000 / 510300", example = "600000")
            @RequestParam("code") String code,
            @Parameter(description = "起始日期（含），格式 yyyy-MM-dd", example = "2024-12-02")
            @RequestParam("start") String start,
            @Parameter(description = "结束日期（含），格式 yyyy-MM-dd", example = "2024-12-03")
            @RequestParam("end") String end,
            @Parameter(description = "复权方式：none=不复权（默认），qfq=前复权，hfq=后复权", example = "none")
            @RequestParam(value = "adjust", defaultValue = "none") String adjust) {
        return Result.returnSuccess(marketDataService.dailyBars(code, start, end, adjust));
    }

    @Operation(summary = "采集任务列表（分页）",
            description = "按任务 ID 倒序返回行情采集任务（CALENDAR/INSTRUMENT/DAILY 等）。日线任务按标的各记一条：targetCode 为标的、dataDate 为数据截止交易日、status 为 SUCCESS/FAILED、errorMsg 为失败原因。")
    @GetMapping("/jobs")
    public Result<PageResult<MarketJobItem>> jobs(
            @Parameter(description = "页码，从 1 开始", example = "1")
            @RequestParam(value = "page", defaultValue = "1") int page,
            @Parameter(description = "每页条数，取值 1-200", example = "20")
            @RequestParam(value = "size", defaultValue = "20") int size) {
        return Result.returnSuccess(marketDataService.jobs(page, size));
    }

    @Operation(summary = "数据集版本列表",
            description = "返回行情数据集批次（每次采集运行一条），可按 dataType 过滤（如 DAILY）。qualityStatus：PASS/WARN/FAIL；rowCount 为本次写入/覆盖行数；按 datasetId 倒序，最多返回 100 条。")
    @GetMapping("/datasets")
    public Result<List<MarketDatasetItem>> datasets(
            @Parameter(description = "数据类型过滤：DAILY / MINUTE / INDEX", example = "DAILY")
            @RequestParam(value = "dataType", required = false) String dataType) {
        return Result.returnSuccess(marketDataService.datasets(dataType));
    }
}
