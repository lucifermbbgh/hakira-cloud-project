package com.hakira.ledger.trade.controller;

import com.hakira.common.pojo.common.Result;
import com.hakira.ledger.trade.dto.FillEventRequest;
import com.hakira.ledger.trade.service.TradeBookingService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 交易记账接口
 */
@RestController
@RequestMapping("/trade")
@Slf4j
@RequiredArgsConstructor
public class TradeController {

    private final TradeBookingService tradeBookingService;

    /** 成交事件记账（幂等：fillId 重复投递返回原凭证） */
    @PostMapping("/fills")
    public Result<Map<String, Object>> book(@RequestBody FillEventRequest request,
                                            @RequestHeader(value = "X-User-Name", required = false) String operator) {
        log.info("收到成交事件: fillId={}, code={}, side={}", request.getFillId(), request.getCode(), request.getSide());
        return Result.returnSuccess(tradeBookingService.book(request, operator == null ? "system" : operator));
    }

    /** 当前持仓 */
    @GetMapping("/positions")
    public Result<List<Map<String, Object>>> positions() {
        return Result.returnSuccess(tradeBookingService.positions());
    }

    /** 账户总览（现金 + 市值 = 总权益） */
    @GetMapping("/account")
    public Result<Map<String, Object>> account(
            @RequestParam(value = "accountId", defaultValue = "SIM-001") String accountId) {
        return Result.returnSuccess(tradeBookingService.accountSummary(accountId));
    }

    /** 对账明细（按标的对比持仓成本与 1101 账簿） */
    @GetMapping("/reconcile/detail")
    public Result<Map<String, Object>> reconcileDetail(
            @RequestParam(value = "accountId", defaultValue = "SIM-001") String accountId) {
        return Result.returnSuccess(tradeBookingService.reconcileDetail(accountId));
    }

    /** 成交流水（分页） */
    @GetMapping("/fills")
    public Result<com.hakira.common.pojo.common.PageResult<Map<String, Object>>> fills(
            @RequestParam(value = "code", required = false) String code,
            @RequestParam(value = "side", required = false) String side,
            @RequestParam(value = "fromDate", defaultValue = "2000-01-01") String fromDate,
            @RequestParam(value = "toDate", defaultValue = "2100-01-01") String toDate,
            @RequestParam(value = "page", defaultValue = "1") int page,
            @RequestParam(value = "size", defaultValue = "20") int size) {
        return Result.returnSuccess(tradeBookingService.fills(code, side, fromDate, toDate, page, size));
    }

    /** 委托流水（分页） */
    @GetMapping("/orders")
    public Result<com.hakira.common.pojo.common.PageResult<Map<String, Object>>> orders(
            @RequestParam(value = "page", defaultValue = "1") int page,
            @RequestParam(value = "size", defaultValue = "20") int size) {
        return Result.returnSuccess(tradeBookingService.orders(page, size));
    }

    /** 已实现盈亏日序列 */
    @GetMapping("/pnl/daily")
    public Result<List<Map<String, Object>>> pnlDaily(
            @RequestParam(value = "fromDate", defaultValue = "2000-01-01") String fromDate,
            @RequestParam(value = "toDate", defaultValue = "2100-01-01") String toDate) {
        return Result.returnSuccess(tradeBookingService.pnlDaily(fromDate, toDate));
    }

    /** 标的字典（前端下拉） */
    @GetMapping("/instruments")
    public Result<List<Map<String, Object>>> instruments() {
        return Result.returnSuccess(tradeBookingService.instruments());
    }

    /** 模拟账户字典 */
    @GetMapping("/accounts")
    public Result<List<Map<String, Object>>> accounts() {
        return Result.returnSuccess(tradeBookingService.accounts());
    }

    /** 交易域与账簿对账 */
    @GetMapping("/reconcile")
    public Result<Map<String, Object>> reconcile(
            @RequestParam(value = "accountId", defaultValue = "SIM-001") String accountId) {
        return Result.returnSuccess(tradeBookingService.reconcile(accountId));
    }
}
