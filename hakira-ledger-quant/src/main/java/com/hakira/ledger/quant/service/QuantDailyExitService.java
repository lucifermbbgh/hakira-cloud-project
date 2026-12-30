package com.hakira.ledger.quant.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hakira.common.exception.BizErrorCode;
import com.hakira.common.exception.BizException;
import com.hakira.ledger.quant.mapper.QuantDailyExitMapper;
import com.hakira.ledger.quant.mapper.QuantExitDecisionMapper;
import com.hakira.ledger.quant.mapper.QuantMetricMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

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

/**
 * PHASE3-17 daily-resolution exit evaluation (simulation only).
 * Uses confirmed 09:30 exit-decision HOLD items and RAW unadjusted daily OHLC for execution.
 * Signals/metrics stay HFQ; only the corrected SIM-QTEST-01 raw-ledger account is allowed.
 */
@Service
@RequiredArgsConstructor
public class QuantDailyExitService {
    private final QuantDailyExitMapper dailyMapper;
    private final QuantExitDecisionMapper exitMapper;
    private final QuantMetricMapper metricMapper;
    private final ObjectMapper objectMapper;
    private static final DateTimeFormatter ID_TS = DateTimeFormatter.ofPattern("yyyyMMddHHmmssSSS");

    @Transactional(rollbackFor = Exception.class)
    public Map<String,Object> evaluate(Map<String,Object> body, String operator) {
        String exitId = str(body.get("exitDecisionId"));
        if (blank(exitId)) throw new BizException(BizErrorCode.BIZ_ERROR, "exitDecisionId 必填");
        Map<String,Object> ex = exitMapper.selectById(exitId);
        if (ex == null) throw new BizException(BizErrorCode.BIZ_ERROR, "退出决策不存在: " + exitId);
        String exitAccountId = str(ex.get("accountId"));
        // PHASE3-18: SIM-QTEST-03 is the newly opened second-round IT-services account.
        // Keep the legacy corrected account and its test fixtures; 04/05 stay rejected.
        if (!("SIM-QTEST-01".equals(exitAccountId) || "SIM-QTEST-03".equals(exitAccountId)
                || (exitAccountId != null && exitAccountId.startsWith("SIM-QTEST-01-IT-"))))
            throw new BizException(BizErrorCode.BIZ_ERROR, "PHASE3-17/18 daily-exit 只可用于 SIM-QTEST-01、SIM-QTEST-03（第二轮 IT服务）及 SIM-QTEST-01-IT- 测试夹具，拒绝04/05/旧账户");
        Map<String,Object> existing = dailyMapper.findByExitDecision(exitId);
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

        // EXECUTION PRICE: raw/unadjusted daily bar. HFQ is for signals/metrics only.
        Map<String, Map<String,Object>> rawBar = new LinkedHashMap<>();
        if (!codes.isEmpty()) {
            List<Map<String,Object>> rawBars = metricMapper.selectBars(codes, date, date);
            for (Map<String,Object> b : rawBars) rawBar.putIfAbsent(str(b.get("code")), b);
        }

        String runId = "DXR-" + LocalDateTime.now().format(ID_TS) + UUID.randomUUID().toString().substring(0,4).toUpperCase();
        List<Map<String,Object>> outItems = new ArrayList<>();
        Map<String,Integer> counts = new LinkedHashMap<>();
        int holdQty=0, availQty=0, fillQty=0, remainQty=0, skipped=0, holdCandidates=0;
        for (Map<String,Object> it : exitItems) {
            String code = str(it.get("code")); Map<String,Object> o = new LinkedHashMap<>();
            o.put("runId", runId); o.put("code", code); o.put("name", it.get("name"));
            int held = ((Number)it.getOrDefault("heldQty", 0)).intValue();
            int avail = ((Number)it.getOrDefault("availableQty", 0)).intValue();
            o.put("heldQty", held); o.put("availableQty", avail);
            double cost = num(it.get("buyAmount")) + num(it.get("buyFees"));
            if (cost <= 0 && num(it.get("avgCost")) > 0) cost = num(it.get("avgCost")) * held;
            o.put("costBasis", round2(cost)); o.put("avgCost", it.get("avgCost"));
            String action = str(it.get("action"));
            if (!"HOLD".equals(action)) {
                o.put("outcome", "SKIPPED_OPEN_ACTION_" + (action == null ? "UNKNOWN" : action));
                o.put("triggerReason", "OPEN_ACTION"); o.put("simFillQty", 0); o.put("simRemainingQty", held);
                o.put("detailJson", json(Map.of("why", "09:30退出决策已给出该动作，不重复做日线触发", "openAction", action == null ? "" : action)));
                outItems.add(o); skipped++; holdQty += held; availQty += avail; remainQty += held; continue;
            }
            holdCandidates++;
            Map<String,Object> b = rawBar.get(code);
            DailyExitEngine.Input in = new DailyExitEngine.Input();
            in.heldQty = held; in.availableQty = avail; in.costBasis = cost; in.takeProfitNetPct = tp; in.stopLossPct = sl;
            in.participationRate = rate; in.lotSize = 100; in.timeExit = timeExit;
            if (b != null) {
                in.tradeStatus = str(b.get("tradeStatus"));
                in.bar = new DailyExitEngine.Bar(str(b.get("tradeDate")), num(b.get("open")), num(b.get("high")),
                        num(b.get("low")), num(b.get("close")), b.get("volume") == null ? 0L : ((Number)b.get("volume")).longValue());
            }
            DailyExitEngine.Result rr = DailyExitEngine.evaluate(in);
            o.put("takeProfitPrice", dec4(rr.takeProfitPrice));
            o.put("stopLossPrice", dec4(rr.stopLossPrice));
            o.put("outcome", rr.outcome); o.put("triggerReason", rr.triggerReason);
            o.put("triggerHigh", dec4(rr.triggerHigh)); o.put("triggerLow", dec4(rr.triggerLow));
            o.put("simFillTime", rr.simFillTime); o.put("simFillPrice", dec4(rr.simFillPrice));
            o.put("simFillQty", rr.simFillQty); o.put("simRemainingQty", rr.simRemainingQty);
            o.put("fillPhase", rr.fillPhase); o.put("fillTimePrecision", rr.fillTimePrecision);
            o.put("simNetReturn", rr.netReturn == null ? null : BigDecimal.valueOf(rr.netReturn).setScale(6, RoundingMode.HALF_UP));
            Map<String,Object> detailMap = new LinkedHashMap<>();
            detailMap.put("detail", rr.detail == null ? "" : rr.detail);
            detailMap.put("barSource", "market_daily_bar (raw/unadjusted; signals use separate HFQ metrics)");
            detailMap.put("priceBasis", "RAW_EXECUTION_PRICE");
            detailMap.put("barDate", date.toString());
            detailMap.put("costBasis", round2(cost));
            if (b != null) {
                detailMap.put("rawOpen", dec4(num(b.get("open")))); detailMap.put("rawHigh", dec4(num(b.get("high"))));
                detailMap.put("rawLow", dec4(num(b.get("low")))); detailMap.put("rawClose", dec4(num(b.get("close"))));
                detailMap.put("tradeStatus", b.get("tradeStatus")); detailMap.put("volume", b.get("volume"));
            }
            Map<String,Object> th = new LinkedHashMap<>(); th.put("takeProfitNetPct", tp); th.put("stopLossPct", sl);
            th.put("timeExit", timeExit == null ? "T+1_CLOSE" : timeExit); detailMap.put("thresholds", th);
            detailMap.put("participationRate", rate);
            detailMap.put("note", "PHASE3-17日线回放；HFQ仅用于信号/指标，退出与成交按raw未复权日线价；不使用1分钟数据；日内触发/收盘fillTime仅为日级别近似");
            o.put("detailJson", json(detailMap));
            counts.merge(rr.outcome, 1, Integer::sum);
            holdQty += held; availQty += avail; fillQty += rr.simFillQty; remainQty += rr.simRemainingQty;
            outItems.add(o);
        }
        Map<String,Object> summary = new LinkedHashMap<>();
        summary.put("totalItems", exitItems.size()); summary.put("holdCandidates", holdCandidates);
        summary.put("skippedOpenActions", skipped); summary.put("heldQty", holdQty); summary.put("availableQty", availQty);
        summary.put("simFillQty", fillQty); summary.put("simRemainingQty", remainQty); summary.put("outcomes", counts);
        summary.put("priceBasis", "RAW_EXECUTION_PRICE");
        summary.put("note", "PHASE3-17日线模拟，未写 trade_order/trade_fill/voucher；仅显式确认后才可执行日线回放");
        Map<String,Object> run = new LinkedHashMap<>();
        run.put("runId", runId); run.put("exitDecisionId", exitId); run.put("parentDecisionId", ex.get("parentDecisionId"));
        run.put("accountId", ex.get("accountId")); run.put("tradeDate", date);
        run.put("participationRate", rateBd.setScale(6, RoundingMode.HALF_UP)); run.put("policyJson", str(ex.get("policyJson")));
        run.put("status", "DONE"); run.put("summaryJson", json(summary)); run.put("createdBy", operator);
        dailyMapper.insertRun(run);
        for (Map<String,Object> o : outItems) dailyMapper.insertItem(o);
        return detail(runId);
    }

    public Map<String,Object> detail(String runId) {
        Map<String,Object> d = dailyMapper.selectRun(runId);
        if (d == null) throw new BizException(BizErrorCode.BIZ_ERROR, "日线退出评估不存在: " + runId);
        Object sm = d.remove("summaryJson");
        if (sm != null) { try { d.put("summary", objectMapper.readValue(String.valueOf(sm), Map.class)); } catch (Exception e) { d.put("summaryJson", sm); } }
        List<Map<String,Object>> items = dailyMapper.listItems(runId);
        for (Map<String,Object> it : items) {
            Object raw = it.remove("detailJson");
            if (raw != null) { try { it.put("detail", objectMapper.readValue(String.valueOf(raw), Map.class)); } catch (Exception e) { it.put("detailJson", raw); } }
        }
        Map<String,Object> out = new LinkedHashMap<>(); out.put("run", d); out.put("items", items); return out;
    }

    public List<Map<String,Object>> list(String accountId, String tradeDate, Integer limit) {
        LocalDate d = blank(tradeDate) ? null : parseDate(tradeDate);
        int lim = limit == null ? 20 : Math.max(1, Math.min(100, limit));
        List<Map<String,Object>> rows = dailyMapper.listRuns(blank(accountId) ? null : accountId.trim(), d, lim);
        for (Map<String,Object> r : rows) {
            Object sm = r.remove("summaryJson");
            if (sm != null) { try { r.put("summary", objectMapper.readValue(String.valueOf(sm), Map.class)); } catch (Exception e) { r.put("summaryJson", sm); } }
        }
        return rows;
    }

    private Double dec4(Double v) { return v == null ? null : BigDecimal.valueOf(v).setScale(4, RoundingMode.HALF_UP).doubleValue(); }
    private String json(Object o) { try { return objectMapper.writeValueAsString(o); } catch (Exception e) { return "{}"; } }
    private double num(Object o) { return o == null ? 0 : ((Number)o).doubleValue(); }
    private String str(Object o) { return o == null ? null : String.valueOf(o); }
    private boolean blank(String s) { return s == null || s.isBlank(); }
    private double round2(double v) { return BigDecimal.valueOf(v).setScale(2, RoundingMode.HALF_UP).doubleValue(); }
    private LocalDate parseDate(String s) { try { return LocalDate.parse(s.substring(0,10)); } catch (Exception e) { throw new BizException(BizErrorCode.BIZ_ERROR, "日期格式应为 yyyy-MM-dd: " + s); } }
}
