package com.hakira.ledger.trade.controller;

import com.hakira.common.pojo.common.Result;
import com.hakira.ledger.trade.dto.order.OrderCreateRequest;
import com.hakira.ledger.trade.security.TradePermission;
import com.hakira.ledger.trade.dto.order.OrderAmendRequest;
import com.hakira.ledger.trade.service.TradeOrderService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.util.Map;

/**
 * PHASE2-10 委托管理接口：下单、撤单、详情、按日撮合执行。
 */
@Tag(name = "委托管理", description = "PHASE2-10 / PHASE3-01 委托：下单（MARKET/LIMIT · NEXT_OPEN/legacy · GTC/DAY）→ 撤单/改单 → 按日撮合 → 成交入账")
@RestController
@RequestMapping("/trade/orders")
@RequiredArgsConstructor
public class TradeOrderController {

    private final TradeOrderService tradeOrderService;

    @Operation(summary = "创建委托（PHASE2-10 / PHASE3-01 NEXT_OPEN）",
            description = "创建一笔模拟委托：市价单（执行日开盘价成交）或限价单（low≤限价/ high≥限价）。"
                    + "executionPolicy=NEXT_OPEN 时 signalDate 必填且须为交易日，后端按 market_calendar 计算下一交易日作为 tradeDate（传了须相等），tif 只许 DAY（缺省 DAY），portfolioId 必填且 portfolio.account_id 须等于 accountId；"
                    + "executionPolicy 为空=legacy（tradeDate 即执行日，tif 默认 GTC，portfolioId 可选；单传 signalDate 拒绝）。"
                    + "传 portfolioId 时（NEXT_OPEN 强制）先做委托前风控试算，不通过则拒绝创建（不落单）。委托状态 NEW，用 POST /trade/orders/execute 撮合。")
    @PostMapping
    public Result<Map<String, Object>> create(
            @RequestBody OrderCreateRequest request,
            @Parameter(description = "操作人（X-User-Name，直连可省略）")
            @RequestHeader(value = "X-User-Name", required = false) String operator,
            @Parameter(description = "权限码（网关 JWT 注入 X-User-Roles，PHASE2-14）")
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        TradePermission.require(roles, "TRADE_ORDER");
        return Result.returnSuccess(tradeOrderService.create(request, operator == null ? "system" : operator));
    }

    @Operation(summary = "委托详情（含成交/凭证）", description = "按 orderId 查询委托详情，附该委托的成交与凭证号；返回 executionPolicy / signalDate（legacy 为 null）。")
    @GetMapping("/{orderId}")
    public Result<Map<String, Object>> detail(
            @Parameter(description = "委托 ID", example = "ORD-20261222180000000001") @PathVariable("orderId") String orderId) {
        return Result.returnSuccess(tradeOrderService.detail(orderId));
    }

    @Operation(summary = "撤单（NEW / PARTIALLY_FILLED）", description = "将待成交（NEW）或部分成交（PARTIALLY_FILLED）的剩余委托置为 CANCELLED（保留已成交部分）；已成交/已撤/已过期返回 1000。")
    @PostMapping("/{orderId}/cancel")
    public Result<Map<String, Object>> cancel(
            @Parameter(description = "委托 ID") @PathVariable("orderId") String orderId,
            @Parameter(description = "操作人（X-User-Name）")
            @RequestHeader(value = "X-User-Name", required = false) String operator,
            @Parameter(description = "权限码（网关 JWT 注入 X-User-Roles，PHASE2-14）")
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        TradePermission.require(roles, "TRADE_ORDER");
        return Result.returnSuccess(tradeOrderService.cancel(orderId, operator == null ? "system" : operator));
    }

    @Operation(summary = "改单（PHASE2-12 / PHASE3-01）", description = "仅 NEW / PARTIALLY_FILLED 可改；可改 LIMIT price 与 qty（qty 须为 lot 倍数且 > filled_qty）。"
            + "改单不接受 executionPolicy / signalDate / tradeDate；有 portfolioId 的委托（含全部 NEXT_OPEN）按生效价量重新做组合风控试算，不通过返回 1000 且不改单。")
    @PatchMapping("/{orderId}")
    public Result<Map<String, Object>> amend(
            @Parameter(description = "委托 ID") @PathVariable("orderId") String orderId,
            @RequestBody OrderAmendRequest request,
            @Parameter(description = "操作人（X-User-Name）")
            @RequestHeader(value = "X-User-Name", required = false) String operator,
            @Parameter(description = "权限码（网关 JWT 注入 X-User-Roles，PHASE2-14）")
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        TradePermission.require(roles, "TRADE_ORDER");
        return Result.returnSuccess(tradeOrderService.amend(orderId, request, operator == null ? "system" : operator));
    }

    @Operation(summary = "按交易日撮合执行委托（PHASE2-12 部分成交 / PHASE3-01 NEXT_OPEN）",
            description = "按该日行情撮合：市价单=开盘价；限价买 low≤限价→min(开,限价)，限价卖 high≥限价→max(开,限价)；成交 trade_time=执行日 09:30 并逐笔写 ORDER_FILLED ops。"
                    + "NEXT_OPEN 仅扫描 trade_date=executionDate 的委托（signalDate=T → 下一交易日才可成交），当日末未成完（含部分成交剩余）→EXPIRED；"
                    + "legacy 扫描 trade_date≤executionDate（GTC 可续撮，DAY 当日末过期）。"
                    + "单日成交量上限 cap=floor(volume×participationRate/lot)×lot，再扣除该委托当日 trade_fill.qty 之和（同日重复 execute 幂等，不突破参与率额度）。"
                    + "无行情/非 NORMAL 跳过；资金不足/持仓不足/执行前风控未通过→REJECTED（已有部分成交保留 PARTIALLY_FILLED 并记原因）。")
    @PostMapping("/execute")
    public Result<Map<String, Object>> execute(
            @Parameter(description = "执行日 yyyy-MM-dd（默认今天）", example = "2026-12-14")
            @RequestParam(value = "tradeDate", required = false) String tradeDate,
            @Parameter(description = "限定账户（可选）", example = "SIM-001")
            @RequestParam(value = "accountId", required = false) String accountId,
            @Parameter(description = "成交量参与率 (0,1]，默认 0.10", example = "0.10")
            @RequestParam(value = "participationRate", defaultValue = "0.10") BigDecimal participationRate,
            @Parameter(description = "操作人（X-User-Name）")
            @RequestHeader(value = "X-User-Name", required = false) String operator,
            @Parameter(description = "权限码（网关 JWT 注入 X-User-Roles，PHASE2-14）")
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        TradePermission.require(roles, "TRADE_ORDER");
        return Result.returnSuccess(tradeOrderService.execute(tradeDate, accountId, operator == null ? "system" : operator, participationRate));
    }
}
