package com.hakira.ledger.quant.evaluation.v2;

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

import java.math.BigDecimal;
import java.util.Map;

/** PHASE3-12 Evaluation V2：只读组合风险收益评估。不生成/不改 EVAL_STD_V1 报告。 */
@Tag(name = "PHASE3-12 评估 v2", description = "只读组合层 TWR / 风险调整 / 基准超额指标")
@RestController
@RequestMapping("/quant/research/evaluations/v2")
@RequiredArgsConstructor
public class EvaluationV2Controller {
    private final EvaluationV2Service service;

    @Operation(summary = "组合风险收益评估 v2（只读；由成交与日线重建日终权益）", description = "GET /quant/research/evaluations/v2/portfolio?accountId=SIM-QTEST-01；fromDate 默认账户首个成交日；asOfDate=toDate")
    @GetMapping("/portfolio")
    public Result<Map<String, Object>> portfolio(
            @RequestParam("accountId") String accountId,
            @RequestParam(value = "fromDate", required = false) String fromDate,
            @RequestParam(value = "toDate", required = false) String toDate,
            @RequestParam(value = "benchmarkCode", defaultValue = "IDX-000300") String benchmarkCode,
            @RequestParam(value = "riskFreeRate", required = false) BigDecimal riskFreeRate,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        QuantPermission.require(roles, "QUANT_VIEW");
        return Result.returnSuccess(service.evaluate(accountId, fromDate, toDate, benchmarkCode, riskFreeRate));
    }
}