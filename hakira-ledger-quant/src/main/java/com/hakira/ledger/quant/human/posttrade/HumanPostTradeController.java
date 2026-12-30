package com.hakira.ledger.quant.human.posttrade;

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

/** PHASE3-15: read-only human post-trade evaluation (four question-oriented blocks). */
@Tag(name = "PHASE3-15 人类事后评价", description = "只读：表现、归因、执行、经验是否可用的人类摘要；原始3-12 API不改")
@RestController
@RequestMapping("/quant/human/post-trade")
@RequiredArgsConstructor
public class HumanPostTradeController {
    private final HumanPostTradeService service;

    @Operation(summary = "事后评价人类视图", description = "只读；需QUANT_VIEW。参数accountId必填；fromDate/toDate可选，toDate即数据截至日；benchmark可选；省略时 SIM-QTEST-03 默认INTERNAL_EW_IT_SERV_100（IT服务100%等权，108只静态快照），其他账户默认INTERNAL_EW_MED_SEMI_50_50；显式旧基准仍可；数值来自现有评价/归因/TCA/因子验证，不重算")
    @GetMapping
    public Result<Map<String, Object>> view(
            @RequestParam("accountId") String accountId,
            @RequestParam(value = "fromDate", required = false) String fromDate,
            @RequestParam(value = "toDate", required = false) String toDate,
            @RequestParam(value = "benchmark", required = false) String benchmark,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        QuantPermission.require(roles, "QUANT_VIEW");
        return Result.returnSuccess(service.view(accountId, fromDate, toDate, benchmark));
    }

    /** Backward-compatible Java overload for existing contract tests; not a second mapped route. */
    public Result<Map<String, Object>> view(String accountId, String fromDate, String toDate, String roles) {
        QuantPermission.require(roles, "QUANT_VIEW");
        return Result.returnSuccess(service.view(accountId, fromDate, toDate));
    }
}
