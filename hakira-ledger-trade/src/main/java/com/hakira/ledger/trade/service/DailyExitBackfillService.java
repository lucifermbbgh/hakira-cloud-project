package com.hakira.ledger.trade.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hakira.common.exception.BizErrorCode;
import com.hakira.common.exception.BizException;
import com.hakira.common.util.IdGeneratorUtil;
import com.hakira.ledger.trade.dto.FillEventRequest;
import com.hakira.ledger.trade.mapper.DailyExitBackfillMapper;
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

/**
 * PHASE3-17 daily-exit controlled replay: turns accepted DAILY simulated exits into
 * formal trade_order/trade_fill and the existing outbox→voucher chain.
 * Non-live-forward; explicit confirm + reason required. Never called automatically.
 */
@Service
@RequiredArgsConstructor
public class DailyExitBackfillService {
    private final DailyExitBackfillMapper backfillMapper;
    private final TradeMapper tradeMapper;
    private final TradeOrderMapper orderMapper;
    private final TradeBookingService tradeBookingService;
    private final TradeOpsService tradeOpsService;
    private final ObjectMapper objectMapper;

    private static final Set<String> ACCEPTED = Set.of(
            "DAILY_OPEN_TAKE_PROFIT", "DAILY_OPEN_STOP_LOSS", "DAILY_TAKE_PROFIT", "DAILY_STOP_LOSS",
            "DAILY_CLOSE_TIME_EXIT", "AMBIGUOUS_DAILY_BAR_CLOSE_TIME_EXIT");

    @Transactional(rollbackFor = Exception.class)
    public Map<String,Object> execute(Map<String,Object> body, String operator) {
        String runId = str(body.get("runId"));
        if (blank(runId)) throw new BizException(BizErrorCode.BIZ_ERROR, "runId 必填");
        if (!"EXECUTE_DAILY_BACKFILL".equals(str(body.get("confirm"))))
            throw new BizException(BizErrorCode.BIZ_ERROR, "必须显式 confirm=EXECUTE_DAILY_BACKFILL");
        String reason = str(body.get("reason"));
        if (blank(reason) || reason.trim().length() < 8) throw new BizException(BizErrorCode.BIZ_ERROR, "reason 必填（至少8字），记录回补原因");
        Map<String,Object> run = backfillMapper.selectRun(runId);
        if (run == null) throw new BizException(BizErrorCode.BIZ_ERROR, "日线退出评估不存在: " + runId);
        if (!"DONE".equals(str(run.get("status")))) throw new BizException(BizErrorCode.BIZ_ERROR, "日线退出评估 run 未完成");
        String accountId = str(run.get("accountId"));
        // PHASE3-18: 03 is the reopened second-round IT-services account (prior 03/04/05
        // dirty accounts were cleaned). Allow 01 + its test fixtures + 03; keep 04/05 rejected.
        if (!("SIM-QTEST-01".equals(accountId) || "SIM-QTEST-03".equals(accountId)
                || accountId.startsWith("SIM-QTEST-01-IT-")))
            throw new BizException(BizErrorCode.BIZ_ERROR, "PHASE3-17/18 daily-exit 只可回补 SIM-QTEST-01、SIM-QTEST-03（第二轮 IT服务）及 SIM-QTEST-01-IT- 测试夹具，拒绝04/05/旧账户");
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
                Map<String,Object> s = new LinkedHashMap<>(); s.put("code", code); s.put("outcome", outcome);
                s.put("reason", "不是可回放成交的日线模拟结果；不伪造"); skipped.add(s); continue;
            }
            int qty = intNum(it.get("simFillQty")); double price = num(it.get("simFillPrice"));
            String ft = str(it.get("simFillTime"));
            if (qty <= 0 || price <= 0 || blank(ft)) throw new BizException(BizErrorCode.BIZ_ERROR, code + " 的日线模拟成交缺 qty/price/time，拒绝回补");
            int held = intNum(it.get("heldQty"));
            if (qty > held) throw new BizException(BizErrorCode.BIZ_ERROR, code + " 日线模拟成交量超过 heldQty，拒绝回补");
            Map<String,Object> pos = tradeMapper.selectPosition(accountId, code);
            int avail = pos == null ? 0 : intNum(pos.get("qty_available"));
            if (avail < qty) throw new BizException(BizErrorCode.BIZ_ERROR, code + " T+1可用不足: 需要 " + qty + "，当前可用 " + avail + "；拒绝回补");
            Map<String,Object> c = new LinkedHashMap<>(it); c.put("code", code); candidates.add(c);
        }
        if (candidates.isEmpty()) {
            Map<String,Object> out = new LinkedHashMap<>(); out.put("runId", runId);
            out.put("status", executions.isEmpty() ? "NOTHING_TO_BOOK" : "ALREADY_BOOKED");
            out.put("booked", 0); out.put("executions", executions); out.put("skipped", skipped);
            out.put("warning", "NOT_A_LIVE_FORWARD_TEST：PHASE3-17日线回补，非正式前瞻"); return out;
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

            String precision = str(c.get("fillTimePrecision"));
            if (blank(precision)) precision = "DAY_APPROXIMATE";
            List<String> warnings = new ArrayList<>();
            if (!"SESSION_OPEN".equals(precision)) {
                warnings.add("DAY_APPROXIMATE: fill_time is a day-level placeholder (15:00:00); the exact intraday trigger time is unknown");
            }
            String warningsJson = json(warnings);
            Map<String,Object> e = new LinkedHashMap<>();
            e.put("runId", runId); e.put("code", code); e.put("exitDecisionId", exitId); e.put("parentDecisionId", parentId);
            e.put("accountId", accountId); e.put("outcome", str(c.get("outcome")));
            e.put("simulatedFillTime", fillTime); e.put("consumedTradeTime", tradeDate.atTime(fillTime));
            e.put("price", price); e.put("requestedQty", intNum(c.get("heldQty"))); e.put("bookedQty", qty);
            e.put("unfilledQty", Math.max(0, intNum(c.get("heldQty")) - qty)); e.put("amount", amount);
            e.put("commission", commission); e.put("stampDuty", stampDuty); e.put("transferFee", transferFee);
            e.put("orderId", orderId); e.put("fillId", fillId); e.put("entryId", booked.get("entryId")); e.put("voucherNo", booked.get("voucherNo"));
            e.put("fillPhase", c.get("fillPhase")); e.put("fillTimePrecision", precision); e.put("warningsJson", warningsJson);
            e.put("createdBy", op);
            backfillMapper.insertExecution(e);
            tradeOpsService.log(op, "ORDER_FILLED", "TRADE_ORDER", orderId,
                    "PHASE317_DAILY_BACKFILL runId=" + runId + " exitDecisionId=" + exitId + " fillId=" + fillId
                            + " qty=" + qty + " price=" + price + " tradeTime=" + tradeDate.atTime(fillTime) + " reason=" + reason.trim());
            newly.add(e);
        }
        Map<String,Object> out = new LinkedHashMap<>();
        out.put("runId", runId); out.put("status", "BOOKED"); out.put("booked", newly.size());
        out.put("executions", backfillMapper.listExecutions(runId));
        out.put("skipped", skipped);
        out.put("warning", "NOT_A_LIVE_FORWARD_TEST：PHASE3-17日线回补，非正式前瞻");
        return out;
    }

    public List<Map<String,Object>> executions(String runId) {
        List<Map<String,Object>> rows = backfillMapper.listExecutions(runId);
        for (Map<String,Object> r : rows) {
            String w = str(r.remove("warningsJson"));
            if (w != null) { try { r.put("warnings", objectMapper.readValue(w, List.class)); } catch (Exception e) { r.put("warningsJson", w); } }
        }
        return rows;
    }

    private String json(Object o) { try { return objectMapper.writeValueAsString(o); } catch (Exception e) { return "[]"; } }
    private BigDecimal decimal(Object o) { return o == null ? BigDecimal.ZERO : new BigDecimal(String.valueOf(o)); }
    private String str(Object o) { return o == null ? null : String.valueOf(o); }
    private boolean blank(String s) { return s == null || s.isBlank(); }
    private int intNum(Object o) { return o == null ? 0 : ((Number)o).intValue(); }
    private double num(Object o) { return o == null ? 0 : ((Number)o).doubleValue(); }
    private LocalDate parseDate(String s) { try { return LocalDate.parse(s.substring(0,10)); } catch(Exception e) { throw new BizException(BizErrorCode.BIZ_ERROR, "日期格式错误: " + s); } }
    private LocalTime parseTime(String s) { try { return LocalTime.parse(s.substring(0,8)); } catch(Exception e) { throw new BizException(BizErrorCode.BIZ_ERROR, "时间格式错误: " + s); } }
}
