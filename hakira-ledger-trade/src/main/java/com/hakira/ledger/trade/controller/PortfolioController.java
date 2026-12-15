package com.hakira.ledger.trade.controller;

import com.hakira.common.pojo.common.Result;
import com.hakira.ledger.trade.dto.portfolio.PortfolioCreateRequest;
import com.hakira.ledger.trade.dto.portfolio.PortfolioDetail;
import com.hakira.ledger.trade.dto.portfolio.PortfolioItemRequest;
import com.hakira.ledger.trade.dto.portfolio.PortfolioSummary;
import com.hakira.ledger.trade.dto.portfolio.RebalanceResponse;
import com.hakira.ledger.trade.dto.portfolio.RiskLimitRequest;
import com.hakira.ledger.trade.dto.portfolio.RiskLimitView;
import com.hakira.ledger.trade.service.PortfolioService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.parameters.RequestBody;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * PHASE2-06 投资组合接口
 */
@Tag(name = "组合", description = "PHASE2-06 投资组合：目标权重、当前持仓对照、再平衡建议、风控限额")
@RestController
@RequestMapping("/trade/portfolio")
@RequiredArgsConstructor
public class PortfolioController {

    private final PortfolioService portfolioService;

    @Operation(summary = "组合列表", description = "列出全部投资组合（含账户名、成分数量），按组合 ID 升序。")
    @GetMapping
    public Result<List<PortfolioSummary>> list() {
        return Result.returnSuccess(portfolioService.list());
    }

    @Operation(summary = "创建组合",
            description = "创建投资组合：名称同一账户下唯一；可同时设置成分（目标权重 0~1）与风控限额（缺省单标的 50%、总仓位 100%、单笔不限、不启用止盈止损）。"
                    + "校验：标的存在、权重 0~1、单标的权重 ≤ maxSingleWeight、合计 ≤ maxTotalPosition。返回组合详情。")
    @PostMapping
    public Result<PortfolioDetail> create(
            @RequestBody(description = "组合名称、账户（默认 SIM-001）、说明、成分与限额")
            @org.springframework.web.bind.annotation.RequestBody PortfolioCreateRequest request) {
        return Result.returnSuccess(portfolioService.create(request));
    }

    @Operation(summary = "组合详情",
            description = "目标权重 vs 当前持仓：当前价优先取最新日线收盘价（其次持仓最后价、成本价）；总权益=账户现金+持仓市值；"
                    + "同时返回风控违规项（单标的超限/总仓位超限/止损/止盈触发）与组合外持仓。")
    @GetMapping("/{portfolioId}")
    public Result<PortfolioDetail> detail(
            @Parameter(description = "组合 ID", example = "PF-001")
            @PathVariable("portfolioId") String portfolioId) {
        return Result.returnSuccess(portfolioService.detail(portfolioId));
    }

    @Operation(summary = "设置组合成分",
            description = "整体替换成分（目标权重 0~1，可选止盈/止损阈值；为空用组合默认）。"
                    + "校验：标的存在、代码不重复、单标的权重 ≤ maxSingleWeight、合计 ≤ maxTotalPosition、止损在 (-1,0)、止盈 >0。")
    @PutMapping("/{portfolioId}/items")
    public Result<PortfolioDetail> updateItems(
            @Parameter(description = "组合 ID", example = "PF-001")
            @PathVariable("portfolioId") String portfolioId,
            @RequestBody(description = "成分列表（整体替换）")
            @org.springframework.web.bind.annotation.RequestBody List<PortfolioItemRequest> items) {
        return Result.returnSuccess(portfolioService.updateItems(portfolioId, items));
    }

    @Operation(summary = "再平衡建议",
            description = "按目标权重与最新价计算目标数量 = floor(总权益×目标权重/价格/每手)×每手，给出差额买卖建议（未计费用；卖出受 T+1 可卖数量限制）；"
                    + "返回合计买入/卖出金额与剩余现金（现金−买入金额，为负表示需减仓）。")
    @GetMapping("/{portfolioId}/rebalance")
    public Result<RebalanceResponse> rebalance(
            @Parameter(description = "组合 ID", example = "PF-001")
            @PathVariable("portfolioId") String portfolioId) {
        return Result.returnSuccess(portfolioService.rebalance(portfolioId));
    }

    @Operation(summary = "查询风控限额", description = "返回组合当前生效的限额（单标的上限/总仓位上限/单笔金额上限/默认止损止盈）。")
    @GetMapping("/{portfolioId}/risk-limit")
    public Result<RiskLimitView> getLimit(
            @Parameter(description = "组合 ID", example = "PF-001")
            @PathVariable("portfolioId") String portfolioId) {
        return Result.returnSuccess(portfolioService.getLimit(portfolioId));
    }

    @Operation(summary = "更新风控限额",
            description = "整体更新限额：maxSingleWeight/maxTotalPosition 必填 (0,1]，且 maxSingleWeight ≤ maxTotalPosition；"
                    + "可选 maxOrderAmount（≥0，为空不限）、defaultStopLossPct（(-1,0)，为空不做止损检查）、defaultTakeProfitPct（>0）。"
                    + "校验现有成分：单标的权重 ≤ 新单标的上限、合计 ≤ 新总仓位上限。返回组合详情。")
    @PutMapping("/{portfolioId}/risk-limit")
    public Result<PortfolioDetail> updateLimit(
            @Parameter(description = "组合 ID", example = "PF-001")
            @PathVariable("portfolioId") String portfolioId,
            @RequestBody(description = "风控限额（整体替换）")
            @org.springframework.web.bind.annotation.RequestBody RiskLimitRequest request) {
        return Result.returnSuccess(portfolioService.updateLimit(portfolioId, request));
    }
}
