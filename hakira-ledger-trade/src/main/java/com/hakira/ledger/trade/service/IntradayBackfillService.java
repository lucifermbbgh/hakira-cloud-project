package com.hakira.ledger.trade.service;

import com.hakira.common.exception.BizErrorCode;
import com.hakira.common.exception.BizException;
import com.hakira.common.util.IdGeneratorUtil;
import com.hakira.ledger.trade.dto.FillEventRequest;
import com.hakira.ledger.trade.mapper.IntradayBackfillMapper;
import com.hakira.ledger.trade.mapper.TradeMapper;
import com.hakira.ledger.trade.mapper.TradeOrderMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 受控的 1 分钟盘中退出回放成交：把 SIMULATED_* 结果按模拟时间/价格/数量写成正式 trade_order + trade_fill。
 *  仅内部回补/复盘用的非正式前瞻 API。不自动运行，必须显式 confirm + reason；只处理已确认的检查。
 */
@Service
@RequiredArgsConstructor
public class IntradayBackfillService {
    private final IntradayBackfillMapper backfillMapper;
    private final TradeMapper tradeMapper;
    private final TradeOrderMapper orderMapper;
    private final TradeBookingService tradeBookingService;
    private final TradeOpsService tradeOpsService;

    private static final Set<String> ACCEPTED = Set.of(
            "SIMULATED_FILLED_TAKE_PROFIT", "SIMULATED_FILLED_STOP_LOSS", "SIMULATED_TIME_EXIT", "SIMULATED_PARTIAL_VOLUME_CAP");

    @Transactional(rollbackFor = Exception.class)
    public Map<String,Object> execute(Map<String,Object> body, String operator) {
        String runId = str(body.get("runId"));
        if (blank(runId)) throw new BizException(BizErrorCode.BIZ_ERROR, "runId 必填");
        if (!"EXECUTE_INTRADAY_BACKFILL".equals(str(body.get("confirm"))))
            throw new BizException(BizErrorCode.BIZ_ERROR, "必须显式 confirm=EXECUTE_INTRADAY_BACKFILL");
        String reason = str(body.get("reason"));
        if (blank(reason) || reason.trim().length() < 8) throw new BizException(BizErrorCode.BIZ_ERROR, "reason 必填（至少8字），记录回补原因");
        Map<String,Object> run = backfillMapper.selectRun(runId);
        if (run == null) throw new BizException(BizErrorCode.BIZ_ERROR, "盘中退出评估不存在: " + runId);
        if (!"DONE".equals(str(run.get("status")))) throw new BizException(BizErrorCode.BIZ_ERROR, "评估 run 未完成");
        String accountId = str(run.get("accountId"));
        String parentId = str(run.get("parentDecisionId"));
        String exitId = str(run.get("exitDecisionId"));
        LocalDate tradeDate = parseDate(str(run.get("tradeDate")));
        Integer open = orderMapper.selectCalendarIsOpen(tradeDate);
        if (open == null || open != 1) throw new BizException(BizErrorCode.BIZ_ERROR, "非交易日: " + tradeDate);
        Map<String,Object> parent = backfillMapper.selectParentDecision(parentId);
        if (parent == null) throw new BizException(BizErrorCode.BIZ_ERROR, "父买入决策不存在: " + parentId);
        if (!"CONFIRMED".equals(str(parent.get("status")))) throw new BizException(BizErrorCode.BIZ_ERROR, "父买入决策未确认");
        if (!accountId.equals(str(parent.get("accountId")))) throw new BizException(BizErrorCode.BIZ_ERROR, "父买入决策账户与run账户不一致");
        String portfolioId = backfillMapper.selectPortfolioId(parentId);
        if (blank(portfolioId)) throw new BizException(BizErrorCode.BIZ_ERROR, "找不到父买入决策的 portfolioId，拒绝回补");
        LocalDate signalDate = parseDate(str(parent.get("decisionDate")));

        List<Map<String,Object>> executions = backfillMapper.listExecutions(runId);
        Set<String> bookedCodes = new HashSet<>();
        for (Map<String,Object> x : executions) bookedCodes.add(str(x.get("code")));
        List<Map<String,Object>> candidates = new ArrayList<>();
        List<Map<String,Object>> skipped = new ArrayList<>();
        for (Map<String,Object> it : backfillMapper.listItems(runId)) {
            String code = str(it.get("code"));
            if (bookedCodes.contains(code)) continue;
            String outcome = str(it.get("outcome"));
            if (!ACCEPTED.contains(outcome)) {
                Map<String,Object> s = new LinkedHashMap<>(); s.put("code", code); s.put("outcome", outcome); s.put("reason", "不是可回放成交的模拟结果；不伪造"); skipped.add(s); continue;
            }
            int qty = intNum(it.get("simFillQty")); double price = num(it.get("simFillPrice")); String ft = str(it.get("simFillTime"));
            if (qty <= 0 || price <= 0 || blank(ft)) throw new BizException(BizErrorCode.BIZ_ERROR, code + " 的模拟成交缺 qty/price/time，拒绝回补");
            int held = intNum(it.get("heldQty"));
            if (qty > held) throw new BizException(BizErrorCode.BIZ_ERROR, code + " 模拟成交量超过 heldQty，拒绝回补");
            Map<String,Object> pos = tradeMapper.selectPosition(accountId, code);
            int avail = pos == null ? 0 : intNum(pos.get("qty_available"));
            if (avail < qty) throw new BizException(BizErrorCode.BIZ_ERROR, code + " T+1可用不足: 需要 " + qty + "，当前可用 " + avail + "；拒绝回补");
            Map<String,Object> c = new LinkedHashMap<>(it); c.put("code", code); candidates.add(c);
        }
        if (candidates.isEmpty()) {
            Map<String,Object> out = new LinkedHashMap<>(); out.put("runId", runId); out.put("status", executions.isEmpty() ? "NOTHING_TO_BOOK" : "ALREADY_BOOKED");
            out.put("booked", 0); out.put("executions", executions); out.put("skipped", skipped); out.put("warning", "NOT_A_LIVE_FORWARD_TEST：内部回补，非正式前瞻"); return out;
        }

        String op = operator == null ? "system" : operator;
        List<Map<String,Object>> newly = new ArrayList<>();
        for (Map<String,Object> c : candidates) {
            String code = str(c.get("code")); int qty = intNum(c.get("simFillQty"));
            BigDecimal price = BigDecimal.valueOf(num(c.get("simFillPrice"))).setScale(4, RoundingMode.HALF_UP);
            LocalTime fillTime = parseTime(str(c.get("simFillTime")));
            BigDecimal amount = price.multiply(BigDecimal.valueOf(qty)).setScale(2, RoundingMode.HALF_UP);
            Map<String,Object> inst = orderMapper.selectInstrument(code);
            if (inst == null) throw new BizException(BizErrorCode.BIZ_ERROR, "标的不存在: " + code);
            int lot = inst.get("lotSize") == null ? 100 : ((Number)inst.get("lotSize")).intValue();
            if (lot > 0 && qty % lot != 0) throw new BizException(BizErrorCode.BIZ_ERROR, code + " 数量不是整手: " + qty);
            BigDecimal commission = amount.multiply(decimal(inst.get("commissionRate"))).setScale(2, RoundingMode.HALF_UP);
            BigDecimal minComm = inst.get("commissionMin") == null ? BigDecimal.ZERO : decimal(inst.get("commissionMin"));
            if (commission.compareTo(minComm) < 0) commission = minComm;
            BigDecimal stampDuty = amount.multiply(decimal(inst.get("stampDutyRate"))).setScale(2, RoundingMode.HALF_UP);
            BigDecimal transferFee = amount.multiply(decimal(inst.get("transferFeeRate"))).setScale(2, RoundingMode.HALF_UP);

            String orderId = "ORD-" + IdGeneratorUtil.getId();
            String fillId = "FILL-" + orderId + "-1";
            FillEventRequest fill = new FillEventRequest();
            fill.setFillId(fillId); fill.setOrderId(orderId); fill.setAccountId(accountId); fill.setCode(code);
            fill.setSide("SELL"); fill.setPrice(price); fill.setQty(qty); fill.setAmount(amount);
            fill.setCommission(commission); fill.setStampDuty(stampDuty); fill.setTransferFee(transferFee);
            fill.setTradeDate(tradeDate.toString());
            Map<String,Object> booked = tradeBookingService.book(fill, op, tradeDate.atTime(fillTime));
            orderMapper.updateOrderFill(orderId, qty, amount, price, "FILLED", null);
            backfillMapper.linkOrder(orderId, price, portfolioId, parentId, signalDate);

            Map<String,Object> e = new LinkedHashMap<>();
            e.put("runId", runId); e.put("code", code); e.put("exitDecisionId", exitId); e.put("parentDecisionId", parentId);
            e.put("accountId", accountId); e.put("outcome", str(c.get("outcome"))); e.put("simulatedFillTime", fillTime);
            e.put("consumedTradeTime", tradeDate.atTime(fillTime)); e.put("price", price);
            int requested = intNum(c.get("heldQty")); e.put("requestedQty", requested); e.put("bookedQty", qty);
            e.put("unfilledQty", Math.max(0, requested - qty)); e.put("amount", amount);
            e.put("commission", commission); e.put("stampDuty", stampDuty); e.put("transferFee", transferFee);
            e.put("orderId", orderId); e.put("fillId", fillId); e.put("entryId", booked.get("entryId")); e.put("voucherNo", booked.get("voucherNo")); e.put("createdBy", op);
            backfillMapper.insertExecution(e);
            tradeOpsService.log(op, "ORDER_FILLED", "TRADE_ORDER", orderId,
                    "INTRADAY_BACKFILL runId=" + runId + " exitDecisionId=" + exitId + " fillId=" + fillId
                            + " qty=" + qty + " price=" + price + " tradeTime=" + tradeDate.atTime(fillTime) + " reason=" + reason.trim());
            newly.add(e);
        }
        Map<String,Object> out = new LinkedHashMap<>();
        out.put("runId", runId); out.put("status", "BOOKED"); out.put("booked", newly.size());
        out.put("executions", backfillMapper.listExecutions(runId)); out.put("skipped", skipped);
        out.put("warning", "NOT_A_LIVE_FORWARD_TEST：内部回补，非正式前瞻；正式前瞻仍只允许NEXT_OPEN+MARKET"); return out;
    }

    public List<Map<String,Object>> executions(String runId) { return backfillMapper.listExecutions(runId); }

    private BigDecimal decimal(Object o) { return o == null ? BigDecimal.ZERO : new BigDecimal(String.valueOf(o)); }
    private String str(Object o) { return o == null ? null : String.valueOf(o); }
    private boolean blank(String s) { return s == null || s.isBlank(); }
    private int intNum(Object o) { return o == null ? 0 : ((Number)o).intValue(); }
    private double num(Object o) { return o == null ? 0 : ((Number)o).doubleValue(); }
    private LocalDate parseDate(String s) { try { return LocalDate.parse(s.substring(0,10)); } catch(Exception e) { throw new BizException(BizErrorCode.BIZ_ERROR, "日期格式错误: " + s); } }
    private LocalTime parseTime(String s) { try { return LocalTime.parse(s.substring(0,8)); } catch(Exception e) { throw new BizException(BizErrorCode.BIZ_ERROR, "时间格式错误: " + s); } }
}
