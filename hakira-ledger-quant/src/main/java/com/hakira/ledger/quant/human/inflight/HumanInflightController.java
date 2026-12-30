package com.hakira.ledger.quant.human.inflight;

import com.hakira.common.pojo.common.Result;
import com.hakira.ledger.quant.security.QuantPermission;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** PHASE3-14: read-only human in-flight (T+1 disposition and review) view. */
@Tag(name = "PHASE3-14 人类事中评价", description = "只读：T+1 持仓处置、退出原因、成交结果与复盘的中文人类视图")
@RestController
@RequestMapping("/quant/human/in-flight")
@RequiredArgsConstructor
public class HumanInflightController {
    private final HumanInflightService service;

    @Operation(summary = "事中评价列表", description = "只读；需要 QUANT_VIEW。按交易日展示持仓处置组，含中文结论、数量与状态")
    @GetMapping
    public Result<Map<String, Object>> list(
            @RequestParam("accountId") String accountId,
            @RequestParam(value = "asOfDate", required = false) String asOfDate,
            @RequestParam(value = "page", defaultValue = "1") Integer page,
            @RequestParam(value = "size", defaultValue = "20") Integer size,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        QuantPermission.require(roles, "QUANT_VIEW");
        return Result.returnSuccess(service.list(accountId, asOfDate, page, size));
    }

    @Operation(summary = "事中评价详情（按父买入决策）", description = "只读；需要 QUANT_VIEW。返回该决策最新一次（不晚于 asOfDate）持仓处置的中文说明与逐股事项")
    @GetMapping("/{parentDecisionId}")
    public Result<Map<String, Object>> detail(
            @PathVariable("parentDecisionId") String parentDecisionId,
            @RequestParam(value = "accountId", required = false) String accountId,
            @RequestParam(value = "asOfDate", required = false) String asOfDate,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        QuantPermission.require(roles, "QUANT_VIEW");
        return Result.returnSuccess(service.detail(parentDecisionId, accountId, asOfDate));
    }
}
