package com.hakira.ledger.quant.tca;

import com.hakira.common.pojo.common.Result;
import com.hakira.ledger.quant.security.QuantPermission;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** PHASE3-12 TCA: read-only execution quality; it does not judge selection alpha. */
@Tag(name = "PHASE3-12 交易执行质量 TCA", description = "只读执行质量：成交率、滑点/implementation shortfall、费用、换手、未成交原因")
@RestController
@RequestMapping("/quant/research/tca")
@RequiredArgsConstructor
public class TcaController {
    private final TcaService service;

    @Operation(summary = "执行质量汇总（只读）", description = "范围 source=STRATEGY；NEXT_OPEN 用 market_daily_bar.open 比较，INTRADAY_BF 无独立基准记 null；asOf 截断至 <= asOf；不计算选股 alpha / 已实现盈亏")
    @GetMapping("/summary")
    public Result<Map<String,Object>> summary(
            @RequestParam("accountId") String accountId,
            @RequestParam(value="fromDate", required=false) String fromDate,
            @RequestParam(value="toDate", required=false) String toDate,
            @RequestParam(value="asOf", required=false) String asOf,
            @RequestHeader(value="X-User-Roles", required=false) String roles) {
        QuantPermission.require(roles, "QUANT_VIEW");
        return Result.returnSuccess(service.summary(accountId, fromDate, toDate, asOf));
    }
}
