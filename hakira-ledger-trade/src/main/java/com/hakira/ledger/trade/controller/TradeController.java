package com.hakira.ledger.trade.controller;

import com.hakira.common.exception.BizErrorCode;
import com.hakira.common.exception.BizException;
import com.hakira.common.pojo.common.Result;
import com.hakira.ledger.trade.dto.FillEventRequest;
import com.hakira.ledger.trade.service.TradeBookingService;
import com.hakira.ledger.trade.service.TradeOpsService;
import com.hakira.ledger.trade.security.TradePermission;
import com.hakira.ledger.trade.service.TradeOrderService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.parameters.RequestBody;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 交易记账接口
 */
@Tag(name = "交易", description = "PHASE2-01/02 交易域：成交记账（幂等）、持仓、账户、成交流水、委托、盈亏、对账")
@RestController
@RequestMapping("/trade")
@Slf4j
@RequiredArgsConstructor
public class TradeController {

    /** PHASE3-01：POST /trade/fills 已停用（固定 1000）；该开关仅在回退时临时打开（保留 TRADE_ORDER + LEGACY_FILL_BOOKED）。 */
    private static final boolean LEGACY_FILL_BOOKING_ENABLED = false;

    private final TradeBookingService tradeBookingService;
    private final TradeOrderService tradeOrderService;
    private final TradeOpsService tradeOpsService;

    @Operation(summary = "成交事件记账（PHASE2-01；PHASE3-01 已停用）",
            description = "PHASE3-01 起已停用：固定返回 1000，提示 /trade/fills 已停用，请使用 /trade/orders + /trade/orders/execute；请求需 X-User-Roles 含 TRADE_ORDER（网关 JWT 注入）。历史成交流水查询保留：GET /trade/fills。")
    @PostMapping("/fills")
    public Result<Map<String, Object>> book(
            @RequestBody(description = "成交事件（已停用）：fillId、side、code、price、qty、费用与交易日")
            @org.springframework.web.bind.annotation.RequestBody FillEventRequest request,
            @Parameter(description = "操作人（由网关注入 X-User-Name，直连可省略）")
            @RequestHeader(value = "X-User-Name", required = false) String operator,
            @Parameter(description = "权限码（网关 JWT 注入 X-User-Roles，PHASE2-14）")
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        TradePermission.require(roles, "TRADE_ORDER");
        if (LEGACY_FILL_BOOKING_ENABLED) {
            // PHASE3-01 退役顺序：先补 TRADE_ORDER + LEGACY_FILL_BOOKED 审计，再停用；此分支仅供回退时打开。
            log.info("收到成交事件（legacy 直写）: fillId={}, code={}, side={}", request.getFillId(), request.getCode(), request.getSide());
            String op = operator == null ? "system" : operator;
            Map<String, Object> data = tradeBookingService.book(request, op);
            tradeOpsService.log(op, "LEGACY_FILL_BOOKED", "TRADE_FILL", request.getFillId(),
                    "orderId=" + request.getOrderId() + " accountId=" + request.getAccountId()
                            + " qty=" + request.getQty() + " price=" + request.getPrice());
            return Result.returnSuccess(data);
        }
        throw new BizException(BizErrorCode.BIZ_ERROR,
                "/trade/fills 已停用，请使用 /trade/orders + /trade/orders/execute");
    }

    @Operation(summary = "当前持仓", description = "返回模拟账户当前持仓列表（含持仓数量、成本、市值与浮动盈亏；无行情时按成本价估值）。PHASE2-12：可传 accountId 只看该账户；不传=全部账户（兼容）。")
    @GetMapping("/positions")
    public Result<List<Map<String, Object>>> positions(
            @Parameter(description = "账户过滤（可选）", example = "SIM-001")
            @RequestParam(value = "accountId", required = false) String accountId) {
        return Result.returnSuccess(tradeBookingService.positions(accountId));
    }

    @Operation(summary = "当前持仓服务端分页", description = "返回当前正持仓 items + page/size/total；按最新日线收盘估值")
    @GetMapping("/positions/page")
    public Result<Map<String, Object>> positionsPage(@RequestParam("accountId") String accountId,
            @RequestParam(value="page", defaultValue="1") Integer page,
            @RequestParam(value="size", defaultValue="20") Integer size) {
        return Result.returnSuccess(tradeBookingService.positionsPage(accountId, page, size));
    }

    @Operation(summary = "T+1 日终解锁（PHASE2-12）", description = "交易日日终把 qty_available 置为 qty_total（T+1 可卖解锁）；可按 accountId；幂等，不产生凭证。交易日 15:05 另有自动解锁。")
    @PostMapping("/positions/unlock")
    public Result<Map<String, Object>> unlockPositions(
            @Parameter(description = "解锁所属交易日 yyyy-MM-dd（默认今天）", example = "2026-12-22")
            @RequestParam(value = "tradeDate", required = false) String tradeDate,
            @Parameter(description = "账户过滤（可选）", example = "SIM-001")
            @RequestParam(value = "accountId", required = false) String accountId,
            @Parameter(description = "权限码（网关 JWT 注入 X-User-Roles，PHASE2-14）")
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        TradePermission.require(roles, "TRADE_ORDER");
        return Result.returnSuccess(tradeBookingService.unlock(tradeDate, accountId));
    }

    @Operation(summary = "账户总览", description = "返回指定账户的现金、持仓市值与总权益（现金 + 市值 = 总权益）。")
    @GetMapping("/account")
    public Result<Map<String, Object>> account(
            @Parameter(description = "模拟账户 ID", example = "SIM-001")
            @RequestParam(value = "accountId", defaultValue = "SIM-001") String accountId) {
        return Result.returnSuccess(tradeBookingService.accountSummary(accountId));
    }

    @Operation(summary = "对账明细（按标的）", description = "按标的对比交易域持仓成本与账簿 1101 科目余额，返回差异明细。")
    @GetMapping("/reconcile/detail")
    public Result<Map<String, Object>> reconcileDetail(
            @Parameter(description = "模拟账户 ID", example = "SIM-001")
            @RequestParam(value = "accountId", defaultValue = "SIM-001") String accountId) {
        return Result.returnSuccess(tradeBookingService.reconcileDetail(accountId));
    }

    @Operation(summary = "成交流水（分页）", description = "分页查询成交记录，可按标的、方向、日期区间过滤；按成交时间倒序。")
    @GetMapping("/fills")
    public Result<com.hakira.common.pojo.common.PageResult<Map<String, Object>>> fills(
            @Parameter(description = "标的代码过滤", example = "600000")
            @RequestParam(value = "code", required = false) String code,
            @Parameter(description = "方向过滤：BUY / SELL", example = "BUY")
            @RequestParam(value = "side", required = false) String side,
            @Parameter(description = "起始交易日（含），yyyy-MM-dd", example = "2026-01-01")
            @RequestParam(value = "fromDate", defaultValue = "2000-01-01") String fromDate,
            @Parameter(description = "结束交易日（含），yyyy-MM-dd", example = "2026-12-31")
            @RequestParam(value = "toDate", defaultValue = "2100-01-01") String toDate,
            @Parameter(description = "页码，从 1 开始", example = "1")
            @RequestParam(value = "page", defaultValue = "1") int page,
            @Parameter(description = "每页条数，1-200", example = "20")
            @RequestParam(value = "size", defaultValue = "20") int size) {
        return Result.returnSuccess(tradeBookingService.fills(code, side, fromDate, toDate, page, size));
    }

    @Operation(summary = "委托流水（分页）", description = "分页查询委托记录（PHASE2-10：含手工/策略委托的 NEW/FILLED/CANCELLED/REJECTED/EXPIRED；含 orderType/price/tif/source 等）。可按账户/状态/标的/方向/来源/日期过滤，按交易日期倒序。")
    @GetMapping("/orders")
    public Result<com.hakira.common.pojo.common.PageResult<Map<String, Object>>> orders(
            @Parameter(description = "账户 ID 过滤", example = "SIM-001")
            @RequestParam(value = "accountId", required = false) String accountId,
            @Parameter(description = "状态过滤：NEW / FILLED / CANCELLED / REJECTED / EXPIRED", example = "NEW")
            @RequestParam(value = "status", required = false) String status,
            @Parameter(description = "标的代码过滤", example = "510300")
            @RequestParam(value = "code", required = false) String code,
            @Parameter(description = "方向过滤：BUY / SELL", example = "BUY")
            @RequestParam(value = "side", required = false) String side,
            @Parameter(description = "来源过滤：FILL / MANUAL / STRATEGY", example = "MANUAL")
            @RequestParam(value = "source", required = false) String source,
            @Parameter(description = "PHASE3-06 A2：按 decision_id 精确过滤（可选）")
            @RequestParam(value = "decisionId", required = false) String decisionId,
            @Parameter(description = "起始交易日（含），yyyy-MM-dd", example = "2026-01-01")
            @RequestParam(value = "fromDate", required = false) String fromDate,
            @Parameter(description = "结束交易日（含），yyyy-MM-dd", example = "2026-12-31")
            @RequestParam(value = "toDate", required = false) String toDate,
            @Parameter(description = "页码，从 1 开始", example = "1")
            @RequestParam(value = "page", defaultValue = "1") int page,
            @Parameter(description = "每页条数，1-200", example = "20")
            @RequestParam(value = "size", defaultValue = "20") int size) {
        return Result.returnSuccess(tradeOrderService.list(accountId, status, code, side, source, decisionId, fromDate, toDate, page, size));
    }

    @Operation(summary = "已实现盈亏日序列", description = "返回指定日期区间内每个交易日的已实现盈亏汇总。")
    @GetMapping("/pnl/daily")
    public Result<List<Map<String, Object>>> pnlDaily(
            @Parameter(description = "起始日期，yyyy-MM-dd", example = "2026-01-01")
            @RequestParam(value = "fromDate", defaultValue = "2000-01-01") String fromDate,
            @Parameter(description = "结束日期，yyyy-MM-dd", example = "2026-12-31")
            @RequestParam(value = "toDate", defaultValue = "2100-01-01") String toDate,
            @Parameter(description = "账户过滤（可选）", example = "SIM-001")
            @RequestParam(value = "accountId", required = false) String accountId) {
        return Result.returnSuccess(tradeBookingService.pnlDaily(fromDate, toDate, accountId));
    }

    @Operation(summary = "账户已实现盈亏汇总", description = "聚合 /trade/pnl/daily 的 netPnl/fees/realizedGross；按账户和日期区间过滤")
    @GetMapping("/pnl/summary")
    public Result<Map<String, Object>> pnlSummary(
            @RequestParam(value = "fromDate", defaultValue = "2000-01-01") String fromDate,
            @RequestParam(value = "toDate", defaultValue = "2100-01-01") String toDate,
            @RequestParam(value = "accountId", required = false) String accountId) {
        return Result.returnSuccess(tradeBookingService.pnlSummary(fromDate, toDate, accountId));
    }

    @Operation(summary = "标的字典（前端下拉）", description = "返回交易域可交易的标的列表（代码、名称等）。")
    @GetMapping("/instruments")
    public Result<List<Map<String, Object>>> instruments() {
        return Result.returnSuccess(tradeBookingService.instruments());
    }

    @Operation(summary = "模拟账户字典", description = "返回模拟账户列表（账户 ID、名称等）。")
    @GetMapping("/accounts")
    public Result<List<Map<String, Object>>> accounts() {
        return Result.returnSuccess(tradeBookingService.accounts());
    }

    @Operation(summary = "交易域与账簿对账", description = "汇总对比交易域数据与账簿账务数据（如证券市值、现金、持仓成本），用于一致性对账。")
    @GetMapping("/reconcile")
    public Result<Map<String, Object>> reconcile(
            @Parameter(description = "模拟账户 ID", example = "SIM-001")
            @RequestParam(value = "accountId", defaultValue = "SIM-001") String accountId) {
        return Result.returnSuccess(tradeBookingService.reconcile(accountId));
    }
}
