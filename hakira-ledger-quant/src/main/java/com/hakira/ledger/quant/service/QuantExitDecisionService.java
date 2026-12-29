package com.hakira.ledger.quant.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hakira.common.exception.BizErrorCode;
import com.hakira.common.exception.BizException;
import com.hakira.ledger.quant.mapper.QuantDecisionMapper;
import com.hakira.ledger.quant.mapper.QuantExitDecisionMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** SELL/EXIT 决策：从父 BUY decision 的未平持仓、实际成交成本和冻结 exitPolicy 生成。
 *  第一版评估点为执行日 09:30 开盘价（不使用当日 high/low/close），只判断开盘可确定的动作。 */
@Service
@RequiredArgsConstructor
public class QuantExitDecisionService {

    private final QuantExitDecisionMapper exitMapper;
    private final QuantDecisionMapper decisionMapper;
    private final ObjectMapper objectMapper;

    private static final DateTimeFormatter ID_TS = DateTimeFormatter.ofPattern("yyyyMMddHHmmssSSS");

    public List<Map<String,Object>> list(String accountId, String date, String status, Integer limit) {
        int lim = limit == null ? 20 : Math.max(1, Math.min(100, limit));
        LocalDate d = date == null || date.isBlank() ? null : parseDate(date);
        List<Map<String,Object>> rows = exitMapper.list(blank(accountId) ? null : accountId.trim(), d,
                blank(status) ? null : status.trim(), lim);
        for (Map<String,Object> r : rows) r.put("decisionType", "SELL");
        return rows;
    }

    public Map<String,Object> page(String accountId, String date, String status, Integer page, Integer size) {
        int p = page == null || page < 1 ? 1 : page;
        int s = size == null ? 20 : Math.max(1, Math.min(100, size));
        LocalDate d = date == null || date.isBlank() ? null : parseDate(date);
        String acc = blank(accountId) ? null : accountId.trim();
        String st = blank(status) ? null : status.trim();
        long total = exitMapper.count(acc, d, st);
        List<Map<String,Object>> items = exitMapper.page(acc, d, st, s, (p - 1) * s);
        for (Map<String,Object> x : items) x.put("decisionType", "SELL");
        Map<String,Object> out = new LinkedHashMap<>(); out.put("items", items); out.put("page", p); out.put("size", s); out.put("total", total);
        out.put("totalPages", (total + s - 1) / s); return out;
    }

    public Map<String,Object> detail(String id) {
        Map<String,Object> d = exitMapper.selectById(id);
        if (d == null) throw new BizException(BizErrorCode.BIZ_ERROR, "卖出决策不存在: " + id);
        d.put("decisionType", "SELL");
        List<Map<String,Object>> items = exitMapper.listItems(id);
        for (Map<String,Object> it : items) {
            Object raw = it.remove("detailJson");
            if (raw != null) {
                try { it.put("detail", objectMapper.readValue(String.valueOf(raw), Map.class)); }
                catch (Exception ignored) { it.put("detailJson", raw); }
            }
        }
        Map<String,Object> parent = decisionMapper.selectDecision(String.valueOf(d.get("parentDecisionId")));
        Map<String,Object> out = new LinkedHashMap<>();
        out.put("decision", d);
        out.put("items", items);
        out.put("parentDecision", parent);
        out.put("execution", executionSummary(d));
        return out;
    }

    public Map<String,Object> create(Map<String,Object> body, String operator) {
        String parentId = str(body.get("parentDecisionId"));
        String td = str(body.get("tradeDate"));
        if (blank(parentId) || blank(td)) throw new BizException(BizErrorCode.BIZ_ERROR, "parentDecisionId 和 tradeDate 必填");
        LocalDate date = parseDate(td);
        Map<String,Object> parent = decisionMapper.selectDecision(parentId);
        if (parent == null) throw new BizException(BizErrorCode.BIZ_ERROR, "父买入决策不存在: " + parentId);
        if (!"CONFIRMED".equals(String.valueOf(parent.get("status"))))
            throw new BizException(BizErrorCode.BIZ_ERROR, "父买入决策必须已确认");
        LocalDate pDate = parseDate(str(parent.get("decisionDate")));
        if (!date.isAfter(pDate)) throw new BizException(BizErrorCode.BIZ_ERROR, "tradeDate 必须晚于父决策日");
        Integer open = decisionMapper.selectCalendarIsOpen(date);
        if (open == null || open != 1) throw new BizException(BizErrorCode.BIZ_ERROR, "tradeDate 不是交易日: " + date);
        Map<String,Object> existing = exitMapper.findByParentDate(parentId, date);
        if (existing != null) return detail(String.valueOf(existing.get("exitDecisionId")));
        String accountId = str(parent.get("accountId"));
        List<Map<String,Object>> items = decisionMapper.listItems(parentId);
        List<Map<String,Object>> fills = decisionMapper.selectDecisionFills(parentId, accountId);
        List<String> codes = new ArrayList<>();
        Map<String,Map<String,Object>> itemByCode = new LinkedHashMap<>();
        for (Map<String,Object> it : items) { String c = str(it.get("code")); codes.add(c); itemByCode.put(c, it); }
        Map<String,double[]> agg = new LinkedHashMap<>(); // [buyQty, buyAmount, buyFee, soldQty]
        for (Map<String,Object> f : fills) {
            LocalDate fd = parseDate(str(f.get("tradeDate")));
            if (!fd.isBefore(date)) continue; // 只算开盘前已存在的持仓，排除 evaluation date 的成交
            String code = str(f.get("code"));
            double[] a = agg.computeIfAbsent(code, k -> new double[4]);
            String side = str(f.get("side"));
            int q = ((Number)f.getOrDefault("qty", 0)).intValue();
            if ("BUY".equals(side)) {
                a[0] += q; a[1] += num(f.get("amount"));
                a[2] += num(f.get("commission")) + num(f.get("transferFee")) + num(f.get("stampDuty"));
            } else if ("SELL".equals(side)) a[3] += q;
        }
        Map<String,Map<String,Object>> bars = new LinkedHashMap<>();
        if (!codes.isEmpty()) for (Map<String,Object> b : decisionMapper.selectBars(codes, date, date)) bars.put(str(b.get("code")), b);
        Map<String,Object> policy = new LinkedHashMap<>();
        try { policy = objectMapper.readValue(String.valueOf(parent.getOrDefault("exitPolicyJson", "{}")), new TypeReference<Map<String,Object>>(){}); } catch (Exception ignored) {}
        double tp = policy.get("takeProfitNetPct") == null ? 0.005 : num(policy.get("takeProfitNetPct"));
        double sl = policy.get("stopLossPct") == null ? 0.03 : num(policy.get("stopLossPct"));
        String id = "EXD-" + LocalDateTime.now().format(ID_TS) + UUID.randomUUID().toString().substring(0,4).toUpperCase();
        LocalDateTime cutoff = LocalDateTime.of(date, LocalTime.of(9, 30));
        Map<String,Object> dec = new LinkedHashMap<>();
        dec.put("exitDecisionId", id); dec.put("parentDecisionId", parentId); dec.put("accountId", accountId);
        dec.put("decisionDate", date); dec.put("dataCutoff", cutoff); dec.put("source", "EXIT_POLICY");
        dec.put("parentRuleId", parent.get("ruleId")); dec.put("parentRuleVersion", parent.get("ruleVersion"));
        dec.put("policyJson", objectMapper.valueToTree(policy).toString()); dec.put("status", "DRAFT");
        dec.put("note", blank(str(body.get("note"))) ? "按父买入决策的 exitPolicy，以执行日 09:30 开盘价和实际成交成本生成的卖出决策" : str(body.get("note")));
        dec.put("createdBy", operator);
        exitMapper.insertDecision(dec);
        int n = 0;
        for (String code : codes) {
            double[] a = agg.get(code); if (a == null) continue;
            int held = (int)Math.round(a[0] - a[3]); if (held <= 0) continue;
            double totalBuyQty = a[0]; double allCost = a[1] + a[2];
            if (totalBuyQty <= 0) continue;
            double costBasis = allCost * held / totalBuyQty;
            Map<String,Object> bar = bars.get(code);
            Map<String,Object> it = itemByCode.get(code);
            Map<String,Object> o = new LinkedHashMap<>();
            o.put("exitDecisionId", id); o.put("code", code); o.put("name", it == null ? null : it.get("name"));
            o.put("heldQty", held); o.put("availableQty", held);
            o.put("buyAmount", round2(costBasis)); o.put("buyFees", 0.0);
            o.put("avgCost", round6(costBasis / held)); o.put("referencePrice", null);
            Map<String,Object> detail = new LinkedHashMap<>();
            detail.put("asOf", cutoff.toString()); detail.put("priceBasis", "OPEN"); detail.put("costBasis", "ACTUAL_FILL_PLUS_FEES");
            detail.put("thresholds", policy); detail.put("costBasisAmount", round2(costBasis));
            if (bar == null) {
                o.put("observedPrice", null); o.put("sellAmount", 0.0); o.put("sellFees", 0.0); o.put("netReturn", null);
                o.put("action", "NO_QUOTE"); o.put("exitReason", "NO_BAR");
                detail.put("explain", "执行日无行情，不能判定卖出/持有");
            } else {
                double openPx = num(bar.get("open"));
                double sellAmt = round2(openPx * held);
                double fees = sellFee(sellAmt);
                double net = round6((sellAmt - fees - costBasis) / costBasis);
                boolean sell = net >= tp || net <= -sl;
                o.put("observedPrice", new BigDecimal(openPx)); o.put("sellAmount", sellAmt); o.put("sellFees", round2(fees)); o.put("netReturn", new BigDecimal(net));
                o.put("action", sell ? "SELL" : "HOLD");
                o.put("exitReason", net >= tp ? "TAKE_PROFIT_NET" : (net <= -sl ? "STOP_LOSS" : "NO_TRIGGER_AT_OPEN"));
                detail.put("openPrice", openPx); detail.put("sellAmount", sellAmt); detail.put("sellFees", round2(fees)); detail.put("netReturn", net);
                detail.put("action", o.get("action")); detail.put("exitReason", o.get("exitReason"));
                detail.put("nextCheck", "OPEN".equals(o.get("action")) ? null : "INTRADAY_STOP_TAKE_OR_TIME_EXIT");
                detail.put("explain", sell
                    ? "开盘实际成本净收益 " + pct(net) + " 命中 " + (net >= tp ? "止盈" : "止损") + " 阈值"
                    : "开盘实际成本净收益 " + pct(net) + " 未命中止盈/止损；等待盘中或收盘时间退出");
            }
            o.put("detailJson", objectMapper.valueToTree(detail).toString());
            exitMapper.insertItem(o); n++;
        }
        if (n == 0) throw new BizException(BizErrorCode.BIZ_ERROR, "该父决策在指定日期开盘没有可评估的未平持仓");
        return detail(id);
    }

    public Map<String,Object> confirm(String id, String operator) {
        Map<String,Object> d = exitMapper.selectById(id);
        if (d == null) throw new BizException(BizErrorCode.BIZ_ERROR, "卖出决策不存在: " + id);
        if ("CONFIRMED".equals(String.valueOf(d.get("status")))) return detail(id);
        if (!"DRAFT".equals(String.valueOf(d.get("status")))) throw new BizException(BizErrorCode.BIZ_ERROR, "仅 DRAFT 可确认");
        exitMapper.confirm(id, operator, LocalDateTime.now());
        return detail(id);
    }

    private Map<String,Object> executionSummary(Map<String,Object> d) {
        Map<String,Object> out = new LinkedHashMap<>();
        String parentId = str(d.get("parentDecisionId"));
        String accountId = str(d.get("accountId"));
        String date = str(d.get("decisionDate"));
        List<Map<String,Object>> os = decisionMapper.selectDecisionOrders(parentId, accountId);
        List<Map<String,Object>> fs = decisionMapper.selectDecisionFills(parentId, accountId);
        List<Map<String,Object>> selO = new ArrayList<>(), selF = new ArrayList<>();
        for (Map<String,Object> o : os) if ("SELL".equals(str(o.get("side"))) && date.equals(str(o.get("tradeDate")) != null ? str(o.get("tradeDate")).substring(0,10) : "")) selO.add(o);
        for (Map<String,Object> f : fs) if ("SELL".equals(str(f.get("side"))) && date.equals(str(f.get("tradeDate")) != null ? str(f.get("tradeDate")).substring(0,10) : "")) selF.add(f);
        out.put("orders", selO); out.put("fills", selF); out.put("linked", !selO.isEmpty());
        return out;
    }

    private double sellFee(double amount) {
        if (amount <= 0) return 0;
        return Math.max(5, amount * 0.00025) + amount * 0.0005 + amount * 0.00001;
    }
    private double num(Object o) { return o == null ? 0 : ((Number)o).doubleValue(); }
    private String str(Object o) { return o == null ? null : String.valueOf(o); }
    private boolean blank(String s) { return s == null || s.isBlank(); }
    private double round2(double v) { return BigDecimal.valueOf(v).setScale(2, RoundingMode.HALF_UP).doubleValue(); }
    private double round6(double v) { return BigDecimal.valueOf(v).setScale(6, RoundingMode.HALF_UP).doubleValue(); }
    private LocalDate parseDate(String s) { try { return LocalDate.parse(s.substring(0,10)); } catch (Exception e) { throw new BizException(BizErrorCode.BIZ_ERROR, "日期格式应为 yyyy-MM-dd: " + s); } }
    private String pct(double v) { return String.format("%.2f%%", v*100); }
}
