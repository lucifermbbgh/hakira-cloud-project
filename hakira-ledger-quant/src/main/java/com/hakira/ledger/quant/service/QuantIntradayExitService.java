package com.hakira.ledger.quant.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hakira.common.exception.BizErrorCode;
import com.hakira.common.exception.BizException;
import com.hakira.ledger.quant.mapper.QuantExitDecisionMapper;
import com.hakira.ledger.quant.mapper.QuantIntradayExitMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 1分钟盘中退出评估（模拟）。基于已确认的09:30 exit decision，对其 action=HOLD 的项进行逐分钟评估。
 *  不写 trade_order / trade_fill / voucher；所有结果以 SIMULATED_ / UNFILLED_ / AMBIGUOUS_ 状态保存。 */
@Service
@RequiredArgsConstructor
public class QuantIntradayExitService {
    private final QuantIntradayExitMapper intradayMapper;
    private final QuantExitDecisionMapper exitMapper;
    private final ObjectMapper objectMapper;
    private static final DateTimeFormatter ID_TS = DateTimeFormatter.ofPattern("yyyyMMddHHmmssSSS");

    public Map<String,Object> evaluate(Map<String,Object> body, String operator) {
        String exitId = str(body.get("exitDecisionId"));
        if (blank(exitId)) throw new BizException(BizErrorCode.BIZ_ERROR, "exitDecisionId 必填");
        Map<String,Object> ex = exitMapper.selectById(exitId);
        if (ex == null) throw new BizException(BizErrorCode.BIZ_ERROR, "退出决策不存在: " + exitId);
        Map<String,Object> existing = intradayMapper.findByExitDecision(exitId);
        if (existing != null) return detail(str(existing.get("runId")));
        if (!"CONFIRMED".equals(str(ex.get("status")))) throw new BizException(BizErrorCode.BIZ_ERROR, "退出决策必须已确认");
        BigDecimal rateBd = body.get("participationRate") == null ? new BigDecimal("0.10")
                : new BigDecimal(str(body.get("participationRate")));
        if (rateBd.signum() <= 0 || rateBd.compareTo(BigDecimal.ONE) > 0) throw new BizException(BizErrorCode.BIZ_ERROR, "participationRate 需在 (0,1] 之间");
        double rate = rateBd.doubleValue();
        LocalDate date = parseDate(str(ex.get("decisionDate")));
        Map<String,Object> policy = new LinkedHashMap<>();
        try { policy = objectMapper.readValue(String.valueOf(ex.getOrDefault("policyJson", "{}")), new TypeReference<Map<String,Object>>(){}); } catch (Exception ignored) {}
        double tp = policy.get("takeProfitNetPct") == null ? 0.005 : num(policy.get("takeProfitNetPct"));
        double sl = policy.get("stopLossPct") == null ? 0.03 : num(policy.get("stopLossPct"));
        String timeExit = str(policy.get("timeExit"));
        List<Map<String,Object>> exitItems = exitMapper.listItems(exitId);
        List<String> codes = new ArrayList<>();
        for (Map<String,Object> it : exitItems) { String c = str(it.get("code")); if (c != null && !codes.contains(c)) codes.add(c); }
        Map<String,List<IntradayExitEngine.Bar>> barBy = new LinkedHashMap<>();
        Map<String,Map<String,Object>> daily = new LinkedHashMap<>(), meta = new LinkedHashMap<>();
        if (!codes.isEmpty()) {
            for (Map<String,Object> b : intradayMapper.selectMinuteBars(codes, date)) {
                String c = str(b.get("code")); String t = str(b.get("barTime"));
                if (t == null || t.compareTo("09:30:00") <= 0) continue;
                barBy.computeIfAbsent(c, k -> new ArrayList<>()).add(new IntradayExitEngine.Bar(t, num(b.get("open")), num(b.get("high")), num(b.get("low")), num(b.get("close")), ((Number)b.getOrDefault("volume", 0)).longValue()));
            }
            for (Map<String,Object> m : intradayMapper.selectDailyProfile(codes, date)) daily.put(str(m.get("code")), m);
            for (Map<String,Object> m : intradayMapper.selectInstrumentMeta(codes)) meta.put(str(m.get("code")), m);
        }
        String runId = "IXR-" + LocalDateTime.now().format(ID_TS) + UUID.randomUUID().toString().substring(0,4).toUpperCase();
        List<Map<String,Object>> outItems = new ArrayList<>();
        Map<String,Integer> counts = new LinkedHashMap<>(); int holdQty=0, fillQty=0, remainQty=0, skipped=0;
        for (Map<String,Object> it : exitItems) {
            String code = str(it.get("code")); Map<String,Object> o = new LinkedHashMap<>();
            o.put("runId", runId); o.put("code", code); o.put("name", it.get("name"));
            int held = ((Number)it.getOrDefault("heldQty", 0)).intValue(); o.put("heldQty", held);
            double cost = num(it.get("buyAmount")) + num(it.get("buyFees"));
            if (cost <= 0 && num(it.get("avgCost")) > 0) cost = num(it.get("avgCost")) * held;
            o.put("costBasis", round2(cost)); o.put("avgCost", it.get("avgCost"));
            String action = str(it.get("action"));
            if (!"HOLD".equals(action)) {
                o.put("outcome", "SKIPPED_OPEN_ACTION_" + (action == null ? "UNKNOWN" : action)); o.put("triggerReason", "OPEN_ACTION"); o.put("simFillQty", 0); o.put("simRemainingQty", held);
                o.put("detailJson", json(Map.of("why", "09:30退出决策已给出该动作，不重复做盘中触发", "openAction", action == null ? "" : action)));
                outItems.add(o); skipped++; continue;
            }
            Map<String,Object> prof = daily.get(code); String status = prof == null ? null : str(prof.get("tradeStatus"));
            if (status != null && !"NORMAL".equals(status)) {
                o.put("outcome", "NO_TRADE"); o.put("triggerReason", "TRADE_STATUS_" + status); o.put("simFillQty", 0); o.put("simRemainingQty", held);
                o.put("detailJson", json(Map.of("why", "执行日非正常交易状态", "tradeStatus", status)));
                outItems.add(o); counts.merge("NO_TRADE",1,Integer::sum); holdQty += held; remainQty += held; continue;
            }
            IntradayExitEngine.Input in = new IntradayExitEngine.Input();
            in.heldQty=held; in.costBasis=cost; in.takeProfitNetPct=tp; in.stopLossPct=sl; in.participationRate=rate;
            Map<String,Object> mt = meta.get(code); in.lotSize = mt!=null && mt.get("lotSize")!=null ? ((Number)mt.get("lotSize")).intValue() : 100;
            in.priceLimitPct = mt!=null && mt.get("priceLimitPct")!=null ? num(mt.get("priceLimitPct")) : 10.0;
            in.preClose = prof!=null ? num(prof.get("preClose")) : 0;
            in.bars = barBy.getOrDefault(code, new ArrayList<>());
            String policyIssue = timeExit != null && !timeExit.isBlank() && !"T+1_CLOSE".equals(timeExit) ? "UNSUPPORTED_TIME_EXIT_POLICY" : null;
            IntradayExitEngine.Result rr;
            if (policyIssue != null) { rr = new IntradayExitEngine.Result(); rr.outcome=policyIssue; rr.detail="仅支持 T+1_CLOSE；当前="+timeExit; }
            else rr = IntradayExitEngine.evaluate(in);
            o.put("takeProfitPrice", new BigDecimal(IntradayExitEngine.netPrice(cost,held,tp)).setScale(4,RoundingMode.HALF_UP));
            o.put("stopLossPrice", new BigDecimal(IntradayExitEngine.netPrice(cost,held,-sl)).setScale(4,RoundingMode.HALF_UP));
            o.put("outcome", rr.outcome); o.put("triggerReason", rr.triggerReason); o.put("triggerBarTime", rr.triggerBarTime);
            o.put("triggerHigh", rr.triggerHigh); o.put("triggerLow", rr.triggerLow); o.put("simFillTime", rr.simFillTime);
            o.put("simFillPrice", rr.simFillPrice); o.put("simFillQty", rr.simFillQty); o.put("simRemainingQty", rr.simRemainingQty);
            o.put("simNetReturn", rr.netReturn != null ? new BigDecimal(rr.netReturn) : null);
            o.put("detailJson", json(Map.of("detail", rr.detail == null ? "" : rr.detail, "barSource", "market_minute_bar interval_min=1", "priceBasis", "NEXT_1M_OPEN or LAST_CLOSE", "costBasis", round2(cost), "thresholds", Map.of("takeProfitNetPct", tp, "stopLossPct", sl, "timeExit", timeExit == null ? "T+1_CLOSE" : timeExit), "participationRate", rate)));
            counts.merge(rr.outcome,1,Integer::sum); holdQty += held; fillQty += rr.simFillQty; remainQty += rr.simRemainingQty;
            outItems.add(o);
        }
        Map<String,Object> summary = new LinkedHashMap<>();
        summary.put("totalItems", exitItems.size()); summary.put("holdCandidates", exitItems.size() - skipped); summary.put("skippedOpenActions", skipped);
        summary.put("holdQty", holdQty); summary.put("simFillQty", fillQty); summary.put("simRemainingQty", remainQty); summary.put("outcomes", counts);
        summary.put("note", "模拟评估，未写 trade_order/trade_fill/voucher；仅 SKIPPED_OPEN_ACTION 为09:30原 exit decision 的动作");
        Map<String,Object> run = new LinkedHashMap<>();
        run.put("runId", runId); run.put("exitDecisionId", exitId); run.put("parentDecisionId", ex.get("parentDecisionId"));
        run.put("accountId", ex.get("accountId")); run.put("tradeDate", date); run.put("intervalMin", 1);
        run.put("participationRate", rateBd.setScale(6, RoundingMode.HALF_UP)); run.put("policyJson", str(ex.get("policyJson")));
        run.put("status", "DONE"); run.put("summaryJson", json(summary)); run.put("createdBy", operator);
        intradayMapper.insertRun(run);
        for (Map<String,Object> o : outItems) intradayMapper.insertItem(o);
        return detail(runId);
    }

    public Map<String,Object> detail(String runId) {
        Map<String,Object> d = intradayMapper.selectRun(runId);
        if (d == null) throw new BizException(BizErrorCode.BIZ_ERROR, "盘中退出评估不存在: " + runId);
        Object sm = d.remove("summaryJson"); if (sm != null) { try { d.put("summary", objectMapper.readValue(String.valueOf(sm), Map.class)); } catch (Exception e) { d.put("summaryJson", sm); } }
        List<Map<String,Object>> items = intradayMapper.listItems(runId);
        for (Map<String,Object> it : items) { Object raw = it.remove("detailJson"); if (raw != null) { try { it.put("detail", objectMapper.readValue(String.valueOf(raw), Map.class)); } catch (Exception e) { it.put("detailJson", raw); } } }
        Map<String,Object> out = new LinkedHashMap<>(); out.put("run", d); out.put("items", items); return out;
    }

    public List<Map<String,Object>> list(String accountId, String tradeDate, Integer limit) {
        LocalDate d = blank(tradeDate) ? null : parseDate(tradeDate); int lim = limit == null ? 20 : Math.max(1, Math.min(100, limit));
        List<Map<String,Object>> rows = intradayMapper.listRuns(blank(accountId) ? null : accountId.trim(), d, lim);
        for (Map<String,Object> r : rows) { Object sm = r.remove("summaryJson"); if (sm != null) { try { r.put("summary", objectMapper.readValue(String.valueOf(sm), Map.class)); } catch (Exception e) { r.put("summaryJson", sm); } } r.put("intervalMin", 1); }
        return rows;
    }

    private String json(Object o) { try { return objectMapper.writeValueAsString(o); } catch (Exception e) { return "{}"; } }
    private double num(Object o) { return o == null ? 0 : ((Number)o).doubleValue(); }
    private String str(Object o) { return o == null ? null : String.valueOf(o); }
    private boolean blank(String s) { return s == null || s.isBlank(); }
    private double round2(double v) { return BigDecimal.valueOf(v).setScale(2, RoundingMode.HALF_UP).doubleValue(); }
    private LocalDate parseDate(String s) { try { return LocalDate.parse(s.substring(0,10)); } catch (Exception e) { throw new BizException(BizErrorCode.BIZ_ERROR, "日期格式应为 yyyy-MM-dd: " + s); } }
}
