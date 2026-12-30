package com.hakira.ledger.quant.decision;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hakira.common.exception.BizErrorCode;
import com.hakira.common.exception.BizException;
import com.hakira.ledger.quant.mapper.QuantDecisionMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** PHASE3-06 A2 复盘前置检查：只读状态/blocker/nextStep（不抛无关联 1000）。 */
@Service
@RequiredArgsConstructor
public class DecisionPrecheckService {

    private final QuantDecisionMapper mapper;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public Map<String, Object> precheck(String decisionId) {
        Map<String, Object> d = mapper.selectDecision(decisionId);
        if (d == null) throw new BizException(BizErrorCode.BIZ_ERROR, "量化决策不存在: " + decisionId);
        List<Map<String, Object>> items = mapper.listItems(decisionId);
        List<Map<String, Object>> orders = mapper.selectLinkedOrdersAll(decisionId);
        List<Map<String, Object>> fills = mapper.selectDecisionFillsByDecision(decisionId);
        Map<String, Object> review = mapper.selectReview(decisionId);
        Map<String, Object> snapshot = mapper.selectSnapshot(decisionId);
        Map<String, Object> memo = mapper.selectLatestMemo(decisionId);
        int auditCount = mapper.countReviewAudits(decisionId);
        String status = String.valueOf(d.get("status"));
        String source = DecisionSupport.str(d.get("source"));
        boolean legacy = snapshot == null;
        boolean backfill = DecisionSupport.flag(d.get("backfill"));
        LocalDate decisionDate = DecisionSupport.dateOf(d.get("decisionDate"));
        LocalDate today = LocalDate.now(clock);
        LocalDate nextDate = mapper.selectNextTradingDate(decisionDate);
        boolean passed = nextDate != null && today.isAfter(nextDate);

        Map<String, Map<String, Object>> itemByCode = new LinkedHashMap<>();
        long plannedQty = 0;
        for (Map<String, Object> it : items) {
            itemByCode.put(String.valueOf(it.get("code")), it);
            plannedQty += (long) DecisionSupport.num(it.get("plannedQty"));
        }

        Map<String, Integer> orderStatusCounts = new LinkedHashMap<>();
        long boundBuyQty = 0, boundSellQty = 0;
        for (Map<String, Object> o : orders) {
            String st = String.valueOf(o.get("status"));
            orderStatusCounts.merge(st, 1, Integer::sum);
            long occ = occupiedQty(o);
            if ("BUY".equals(String.valueOf(o.get("side")))) boundBuyQty += occ; else if ("SELL".equals(String.valueOf(o.get("side")))) boundSellQty += occ;
        }

        Map<String, long[]> qtyByCode = new LinkedHashMap<>();
        Map<String, BigDecimal[]> amtByCode = new LinkedHashMap<>();
        long buyQty = 0, sellQty = 0; double buyAmount = 0, sellAmount = 0, fees = 0;
        for (Map<String, Object> f : fills) {
            String code = String.valueOf(f.get("code")); String side = String.valueOf(f.get("side"));
            long q = ((Number) f.get("qty")).longValue();
            double amount = DecisionSupport.num(f.get("amount"));
            double fee = DecisionSupport.num(f.get("commission")) + DecisionSupport.num(f.get("stampDuty")) + DecisionSupport.num(f.get("transferFee"));
            long[] qs = qtyByCode.computeIfAbsent(code, k -> new long[2]);
            BigDecimal[] as = amtByCode.computeIfAbsent(code, k -> new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO});
            if ("BUY".equals(side)) { qs[0] += q; buyQty += q; buyAmount += amount; as[0] = as[0].add(BigDecimal.valueOf(amount)); as[1] = as[1].add(BigDecimal.valueOf(fee)); }
            else if ("SELL".equals(side)) { qs[1] += q; sellQty += q; sellAmount += amount; as[2] = as[2].add(BigDecimal.valueOf(amount)); as[3] = as[3].add(BigDecimal.valueOf(fee)); }
            fees += fee;
        }
        long openQty = buyQty - sellQty;

        // ---- formal eligibility / warnings ----
        LocalDateTime cutoff = toLdt(d.get("dataCutoff"));
        boolean cutoffOverDate = cutoff != null && cutoff.isAfter(decisionDate.atTime(23, 59, 59));
        boolean formalEligible = !backfill && cutoff != null && !cutoffOverDate && snapshot != null
                && "CREATE".equals(String.valueOf(snapshot.get("captureStage")));

        List<Map<String, Object>> warnings = new ArrayList<>();
        boolean hasNonFormalOrder = false;
        boolean hasCancelledOrRejected = false, hasPartialExpired = false;
        for (Map<String, Object> o : orders) {
            String st = String.valueOf(o.get("status"));
            if (!"MARKET".equals(String.valueOf(o.get("orderType")))) hasNonFormalOrder = true;
            if ("CANCELLED".equals(st) || "REJECTED".equals(st)) hasCancelledOrRejected = true;
            if ("EXPIRED".equals(st) && DecisionSupport.num(o.get("filledQty")) > 0) hasPartialExpired = true;
        }
        if (hasNonFormalOrder) warnings.add(warning("NON_FORMAL_SAMPLE", "存在非 MARKET 关联委托，复盘可做但非正式评估样本"));
        if (hasCancelledOrRejected) warnings.add(warning("HAS_CANCELLED_OR_REJECTED_ORDERS", "存在已撤销/拒绝的关联委托"));
        if (hasPartialExpired) warnings.add(warning("PARTIAL_FILL_REMAINING_EXPIRED", "存在部分成交后过期（剩余未成交）的关联委托"));
        if (legacy) warnings.add(warning("LEGACY_SNAPSHOT_MISSING", "该决策创建于决策说明书冻结前，未冻结输入快照"));
        if (backfill) warnings.add(warning("BACKFILL_NON_FORMAL", "该决策为显式回溯补录，不进入正式样本"));
        if (cutoffOverDate) warnings.add(warning("NON_FORMAL_TEMPORAL", "dataCutoff 晚于决策日末，不进入正式样本"));

        // ---- blockers / state ----
        List<Map<String, Object>> blockers = new ArrayList<>();
        String state;
        if ("DRAFT".equals(status)) {
            blockers.add(blocker("NOT_CONFIRMED", "决策尚未确认", "先确认决策（手工决策需先完成最小决策说明书）", "CONFIRM_DECISION"));
            if ("MANUAL".equals(source) && memoIncomplete(memo)) {
                blockers.add(blocker("MEMO_INCOMPLETE", "决策说明书缺少必填项", "打开并补全决策说明书（question/thesis/evidence/invalidation）", "EDIT_MEMO"));
            }
            state = "NOT_READY";
        } else if ("CANCELLED".equals(status)) {
            blockers.add(blocker("DECISION_CANCELLED", "决策已取消，不可复盘", "新建决策", "CREATE_DECISION"));
            state = "NOT_READY";
        } else if ("CLOSED".equals(status) && review == null) {
            blockers.add(blocker("STATE_INCONSISTENT", "CLOSED 决策缺少 review（状态不一致）", "查看证据并联系管理员，不自动修复", "VIEW_EVIDENCE"));
            state = "NOT_READY";
        } else if ("CLOSED".equals(status) && legacy) {
            state = "LEGACY_READ_ONLY";
        } else {
            boolean integrity = false;
            for (Map<String, Object> o : orders) {
                String account = String.valueOf(d.get("accountId"));
                String code = String.valueOf(o.get("code"));
                String side = String.valueOf(o.get("side"));
                String policy = DecisionSupport.str(o.get("executionPolicy"));
                if (!account.equals(String.valueOf(o.get("accountId"))) || !itemByCode.containsKey(code)
                        || (!"BUY".equals(side) && !"SELL".equals(side)) || !("NEXT_OPEN".equals(policy) || "INTRADAY_BF".equals(policy) || "DAILY_BF".equals(policy))) integrity = true;
            }
            for (Map<String, Object> f : fills) {
                if (!itemByCode.containsKey(String.valueOf(f.get("code")))) integrity = true;
            }
            if (integrity) blockers.add(blocker("LINK_INTEGRITY_ERROR", "关联委托/成交与决策不一致", "查看证据并联系管理员，不自动修复", "VIEW_EVIDENCE"));
            if (orders.isEmpty()) {
                String ns = passed ? "执行日已过：请新建决策或带 reason 取消本决策"
                        : "在 /trade/orders 新建 NEXT_OPEN 委托并填写 decisionId、signalDate=决策日";
                blockers.add(blocker("NO_LINKED_ORDERS", "尚未关联任何委托", ns, passed ? "CREATE_DECISION" : "CREATE_LINKED_ORDER"));
            } else if (fills.isEmpty()) {
                boolean hasOpen = false;
                for (Map<String, Object> o : orders) { String st = String.valueOf(o.get("status")); if ("NEW".equals(st) || "PARTIALLY_FILLED".equals(st)) hasOpen = true; }
                if (hasOpen) blockers.add(blocker("ORDERS_PENDING_EXECUTION", "关联委托尚未执行", "到执行日执行 /trade/orders/execute", "OPEN_ORDERS"));
                else blockers.add(blocker("ORDERS_TERMINATED_NO_FILL", "关联委托全部终态且没有成交", "该执行日没有成交，可新建决策", "CREATE_DECISION"));
            } else {
                if (buyQty == 0) blockers.add(blocker("NO_BUY_FILL", "没有 BUY 成交，无法复盘", "检查关联委托/成交数据", "VIEW_ORDERS"));
                boolean closedQty = true;
                for (Map.Entry<String, Map<String, Object>> e : itemByCode.entrySet()) {
                    long[] q = qtyByCode.get(e.getKey());
                    long bq = q == null ? 0 : q[0], sq = q == null ? 0 : q[1];
                    // 未实际买入的零计划项不构成未平仓；只有买入过的代码才要求买卖数量闭合。
                    if (bq > 0 && sq != bq) closedQty = false;
                }
                if (buyQty > 0 && (!closedQty || openQty != 0)) {
                    blockers.add(blocker("NOT_CLOSED", "尚有持仓未卖出/数量不闭合", "按退出策略创建带同一 decisionId 的 SELL 委托（数量≤已买成交）", "CREATE_LINKED_ORDER"));
                }
                boolean hasOpen2 = false;
                for (Map<String, Object> o : orders) { String st = String.valueOf(o.get("status")); if ("NEW".equals(st) || "PARTIALLY_FILLED".equals(st)) hasOpen2 = true; }
                if (hasOpen2 && blockers.stream().noneMatch(b -> "ORDERS_PENDING_EXECUTION".equals(b.get("code")))) {
                    blockers.add(blocker("ORDERS_PENDING_EXECUTION", "仍有未执行完的关联委托", "到执行日执行 /trade/orders/execute", "OPEN_ORDERS"));
                }
            }
            if ("CLOSED".equals(status) && review != null && !blockers.isEmpty()) state = "NOT_READY";
            else if ("CLOSED".equals(status)) state = "REVIEWED";
            else if (blockers.isEmpty() && review == null) state = "READY";
            else if (blockers.isEmpty()) state = "REVIEWED";
            else state = "NOT_READY";
        }

        if ("REVIEWED".equals(state) && auditCount == 0) warnings.add(warning("NO_REVIEW_AUDIT", "已复盘但尚未追加复盘审核"));
        boolean canReview = "READY".equals(state);
        boolean canCancel = "DRAFT".equals(status) || ("CONFIRMED".equals(status) && orders.isEmpty() && review == null);

        Map<String, Object> counts = new LinkedHashMap<>();
        counts.put("plannedQty", plannedQty); counts.put("linkedOrderCount", orders.size());
        counts.put("orderStatusCounts", orderStatusCounts); counts.put("linkedFillCount", fills.size());
        counts.put("buyQty", buyQty); counts.put("sellQty", sellQty); counts.put("openQty", openQty);
        counts.put("buyAmount", round2(buyAmount)); counts.put("sellAmount", round2(sellAmount)); counts.put("fees", round2(fees));
        counts.put("boundBuyQty", boundBuyQty); counts.put("boundSellQty", boundSellQty);
        counts.put("reviewCount", review == null ? 0 : 1); counts.put("reviewAuditCount", auditCount);

        Map<String, Object> window = new LinkedHashMap<>();
        window.put("decisionDate", decisionDate.toString());
        window.put("nextTradingDate", nextDate == null ? null : nextDate.toString());
        window.put("today", today.toString()); window.put("passed", passed);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("decisionId", decisionId); out.put("generatedAt", DecisionSupport.iso(LocalDateTime.now(clock)));
        out.put("legacy", legacy); out.put("formalEligible", formalEligible); out.put("state", state);
        out.put("canReview", canReview); out.put("canCancel", canCancel);
        out.put("primaryBlocker", blockers.isEmpty() ? null : blockers.get(0).get("code"));
        out.put("blockers", blockers); out.put("warnings", warnings); out.put("counts", counts);
        out.put("executionWindow", window); out.put("reviewCount", review == null ? 0 : 1);
        out.put("reviewAuditCount", auditCount); out.put("latestReviewId", review == null ? null : review.get("reviewId"));
        return out;
    }

    private boolean memoIncomplete(Map<String, Object> memo) {
        if (memo == null) return true;
        Map<String, Object> content = DecisionSupport.map(DecisionSupport.parseJson(objectMapper, String.valueOf(memo.get("contentJson"))));
        List<String> missing = new ArrayList<>();
        if (isBlank(content.get("question"))) missing.add("question");
        if (isBlank(content.get("thesis"))) missing.add("thesis");
        if (DecisionSupport.stringList(content.get("evidence")).stream().allMatch(s -> s == null || s.isBlank())) missing.add("evidence");
        if (DecisionSupport.stringList(content.get("invalidation")).stream().allMatch(s -> s == null || s.isBlank())) missing.add("invalidation");
        return !missing.isEmpty();
    }

    private boolean isBlank(Object o) { return o == null || String.valueOf(o).isBlank(); }

    private long occupiedQty(Map<String, Object> o) {
        String st = String.valueOf(o.get("status"));
        long qty = ((Number) o.get("qty")).longValue();
        long filled = o.get("filledQty") == null ? 0 : ((Number) o.get("filledQty")).longValue();
        if ("NEW".equals(st) || "PARTIALLY_FILLED".equals(st) || "FILLED".equals(st)) return qty;
        if ("CANCELLED".equals(st) || "REJECTED".equals(st) || "EXPIRED".equals(st)) return Math.max(filled, 0);
        return qty;
    }

    private Map<String, Object> blocker(String code, String message, String nextStep, String action) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("code", code); m.put("message", message); m.put("nextStep", nextStep); m.put("action", action); return m;
    }

    private Map<String, Object> warning(String code, String message) {
        Map<String, Object> m = new LinkedHashMap<>(); m.put("code", code); m.put("message", message); return m;
    }

    private LocalDateTime toLdt(Object v) {
        try { return com.hakira.ledger.quant.alert.support.AlertTime.toLdt(v); } catch (Exception e) { return null; }
    }

    private double round2(double v) { return BigDecimal.valueOf(v).setScale(2, java.math.RoundingMode.HALF_UP).doubleValue(); }
}
