package com.hakira.ledger.quant.controller;

import com.hakira.common.pojo.common.Result;
import com.hakira.ledger.quant.decision.DecisionSupport;
import com.hakira.ledger.quant.security.QuantPermission;
import com.hakira.ledger.quant.service.QuantExitDecisionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@Tag(name = "量化卖出决策", description = "SELL/EXIT 决策：与 BUY 决策同层级的独立决策档案（基于父买入决策与 exitPolicy）")
@RestController
@RequestMapping("/quant/exit-decisions")
@RequiredArgsConstructor
public class QuantExitDecisionController {
    private final QuantExitDecisionService service;

    @Operation(summary = "卖出决策列表", description = "accountId/date/status 过滤；limit 1-100 默认20")
    @GetMapping
    public Result<Object> list(@RequestParam(value="accountId", required=false) String accountId,
            @RequestParam(value="date", required=false) String date, @RequestParam(value="status", required=false) String status,
            @RequestParam(value="limit", defaultValue="20") Integer limit,
            @RequestParam(value="page", required=false) Integer page, @RequestParam(value="size", required=false) Integer size) {
        if (page != null) return Result.returnSuccess(service.page(accountId, date, status, page, size));
        return Result.returnSuccess(service.list(accountId, date, status, limit));
    }

    @Operation(summary = "卖出决策服务端分页", description = "page>=1,size 1..100；返回 {items,page,size,total,totalPages}")
    @GetMapping("/page")
    public Result<Map<String,Object>> page(@RequestParam(value="accountId", required=false) String accountId,
            @RequestParam(value="date", required=false) String date, @RequestParam(value="status", required=false) String status,
            @RequestParam(value="page", defaultValue="1") Integer page, @RequestParam(value="size", defaultValue="20") Integer size) {
        return Result.returnSuccess(service.page(accountId, date, status, page, size));
    }

    @Operation(summary = "卖出决策详情")
    @GetMapping("/{exitDecisionId}")
    public Result<Map<String,Object>> detail(@PathVariable("exitDecisionId") String id) { return Result.returnSuccess(service.detail(id)); }

    @Operation(summary = "生成卖出决策（按父BUY决策+执行日开盘）", description = "body {parentDecisionId, tradeDate, note?}；需 QUANT_MANAGE + X-User-Name；同 parent+date 幂等")
    @PostMapping
    public Result<Map<String,Object>> create(@RequestBody Map<String,Object> body,
            @RequestHeader(value="X-User-Name", required=false) String operator,
            @RequestHeader(value="X-User-Roles", required=false) String roles) {
        QuantPermission.require(roles, "QUANT_MANAGE");
        return Result.returnSuccess(service.create(body, DecisionSupport.requireOperator(operator)));
    }

    @Operation(summary = "确认卖出决策（DRAFT→CONFIRMED）")
    @PostMapping("/{exitDecisionId}/confirm")
    public Result<Map<String,Object>> confirm(@PathVariable("exitDecisionId") String id,
            @RequestHeader(value="X-User-Name", required=false) String operator,
            @RequestHeader(value="X-User-Roles", required=false) String roles) {
        QuantPermission.require(roles, "QUANT_MANAGE");
        return Result.returnSuccess(service.confirm(id, DecisionSupport.requireOperator(operator)));
    }
}
