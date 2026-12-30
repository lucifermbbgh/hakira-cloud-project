package com.hakira.ledger.quant.attribution.brinson;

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

@Tag(name = "PHASE3-12 Brinson 行业归因", description = "只读：组合相对内部50/50行业等权政策基准的配置/选股/交互效应")
@RestController
@RequestMapping("/quant/research/attributions/brinson")
@RequiredArgsConstructor
public class BrinsonAttributionController {
    private final BrinsonAttributionService service;

    @Operation(summary = "组合 Brinson 归因（只读；全期 + 分日 + 行业贡献）",
            description = "accountId 必填；fromDate 默认首个成交日，toDate 默认最后成交日（同时是 asOf）；受 QUANT_VIEW 权限保护。benchmark 可选 INTERNAL_EW_IT_SERV_100（IT服务100%等权，108只静态快照），不传默认旧 INTERNAL_EW_50_50；原 med/bank、med/semi 行为不变。")
    @GetMapping
    public Result<Map<String, Object>> portfolio(
            @RequestParam("accountId") String accountId,
            @RequestParam(value = "fromDate", required = false) String fromDate,
            @RequestParam(value = "toDate", required = false) String toDate,
            @RequestParam(value = "benchmark", required = false) String benchmark,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        QuantPermission.require(roles, "QUANT_VIEW");
        return Result.returnSuccess(service.evaluate(accountId, fromDate, toDate, benchmark));
    }
}
