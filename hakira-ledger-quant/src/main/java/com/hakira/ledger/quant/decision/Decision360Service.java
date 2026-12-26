package com.hakira.ledger.quant.decision;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hakira.common.exception.BizErrorCode;
import com.hakira.common.exception.BizException;
import com.hakira.ledger.quant.alert.support.AlertTime;
import com.hakira.ledger.quant.mapper.QuantDecisionMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** PHASE3-06 A2 Decision 360 只读聚合（显式 ID 链；legacy/missing 不编造）。 */
@Service
@RequiredArgsConstructor
public class Decision360Service {

    private final QuantDecisionMapper mapper;
    private final ObjectMapper objectMapper;
    private final DecisionPrecheckService precheckService;
    private final Clock clock;

    public Map<String, Object> build(String decisionId) {
        Map<String, Object> d = mapper.selectDecision(decisionId);
        if (d == null) throw new BizException(BizErrorCode.BIZ_ERROR, "量化决策不存在: " + decisionId);
        if (d.get("exitPolicyJson") != null) d.put("exitPolicy", DecisionSupport.parseJson(objectMapper, String.valueOf(d.get("exitPolicyJson"))));
        d.put("backfill", DecisionSupport.flag(d.get("backfill")));
        List<Map<String, Object>> items = mapper.listItems(decisionId);
        Map<String, Object> snapshotRow = mapper.selectSnapshot(decisionId);
        Map<String, Object> memoRow = mapper.selectLatestMemo(decisionId);
        List<Map<String, Object>> memoVersions = mapper.listMemoVersions(decisionId);
        if (memoVersions == null) memoVersions = new ArrayList<>();
        if (memoVersions.isEmpty() && memoRow != null) memoVersions.add(memoRow);
        Map<String, Object> reviewRaw = mapper.selectReview(decisionId);
        List<Map<String, Object>> auditRows = mapper.selectReviewAudits(decisionId);
        List<Map<String, Object>> orders = mapper.selectLinkedOrdersAll(decisionId);
        List<Map<String, Object>> fills = mapper.selectDecisionFillsByDecision(decisionId);
        Map<String, Object> precheck = precheckService.precheck(decisionId);
        boolean legacy = snapshotRow == null;
        Map<String, Object> snapshot = snapshotView(snapshotRow, "MANUAL".equals(String.valueOf(d.get("source"))));
        Map<String, Object> memo = memoView(memoRow);
        Map<String, Object> memoContent = memo == null ? null : DecisionSupport.map(memo.get("content"));

        List<Map<String, Object>> missing = new ArrayList<>();
        if (snapshot == null) missing.add(missing("snapshot", "LEGACY_UNFROZEN"));
        if (memo == null) missing.add(missing("memo", "NOT_RECORDED"));
        if (reviewRaw == null) missing.add(missing("review", "NOT_YET"));

        Map<String, Object> execution = execution(decisionId, orders, fills, items, missing);

        Map<String, Object> review = DecisionSupport.reviewView(objectMapper, reviewRaw);
        if (review != null && legacy) review.put("legacy", true);
        List<Map<String, Object>> auditViews = new ArrayList<>();
        for (Map<String, Object> a : auditRows) auditViews.add(auditView(a));

        Map<String, Object> decisionDoc = new LinkedHashMap<>();
        Map<String, Object> completeness = new LinkedHashMap<>();
        completeness.put("frozen", snapshotRow != null && snapshotRow.get("frozenAt") != null);
        completeness.put("memoFrozen", memoRow != null && "FROZEN".equals(String.valueOf(memoRow.get("state"))));
        decisionDoc.put("completeness", completeness);
        decisionDoc.put("provenance", provenance(d, memoContent, snapshot, legacy));
        decisionDoc.put("memo", memo); decisionDoc.put("snapshot", snapshot);

        List<Map<String, Object>> timeline = timeline(d, memoVersions, orders, fills, reviewRaw, auditRows);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("generatedAt", DecisionSupport.iso(LocalDateTime.now(clock)));
        out.put("decisionId", decisionId); out.put("legacy", legacy); out.put("formalEligible", precheck.get("formalEligible"));
        out.put("decision", d); out.put("items", items); out.put("decisionDoc", decisionDoc);
        out.put("execution", execution); out.put("precheck", precheck);
        out.put("review", review); out.put("reviewAudits", auditViews); out.put("timeline", timeline);
        out.put("missing", missing);
        if (legacy) {
            List<String> hints = mapper.selectStrategyMatchedOrderIds(decisionId, String.valueOf(d.get("accountId")));
            Map<String, Object> lc = new LinkedHashMap<>();
            lc.put("isLegacy", true); lc.put("snapshotMissing", true);
            lc.put("strategyMatchedOrderCount", hints.size()); lc.put("strategyMatchedOrderIds", hints);
            lc.put("notice", "旧数据（PHASE3-06 前）：未冻结决策说明书/输入快照，未建立显式委托链接。以上 strategy 命中仅供历史查阅，不是决策关联依据，也不计入执行证据/复盘。");
            out.put("legacyCompat", lc);
        } else out.put("legacyCompat", null);
        return out;
    }

    private Map<String, Object> execSummary(List<Map<String, Object>> orders, List<Map<String, Object>> fills) {
        Map<String, Object> s = new LinkedHashMap<>();
        Long bq = null, sq = null;
        BigDecimal ba = null, sa = null, fee = null;
        for (Map<String, Object> f : fills) {
            long q = ((Number) f.get("qty")).longValue();
            BigDecimal a = DecisionSupport.dec(f.get("amount")); if (a == null) a = BigDecimal.ZERO;
            BigDecimal fsum = DecisionSupport.dec(f.get("commission") == null ? 0 : f.get("commission"))
                    .add(DecisionSupport.dec(f.get("stampDuty") == null ? 0 : f.get("stampDuty")))
                    .add(DecisionSupport.dec(f.get("transferFee") == null ? 0 : f.get("transferFee")));
            if ("BUY".equals(String.valueOf(f.get("side")))) {
                bq = (bq == null ? 0L : bq) + q; ba = (ba == null ? BigDecimal.ZERO : ba).add(a);
            } else if ("SELL".equals(String.valueOf(f.get("side")))) {
                sq = (sq == null ? 0L : sq) + q; sa = (sa == null ? BigDecimal.ZERO : sa).add(a);
            }
            fee = (fee == null ? BigDecimal.ZERO : fee).add(fsum);
        }
        s.put("orderCount", orders.size()); s.put("fillCount", fills.size());
        s.put("buyQty", bq); s.put("sellQty", sq);
        s.put("buyAmount", ba == null ? null : ba.setScale(2, RoundingMode.HALF_UP));
        s.put("sellAmount", sa == null ? null : sa.setScale(2, RoundingMode.HALF_UP));
        s.put("fees", fee == null ? null : fee.setScale(2, RoundingMode.HALF_UP));
        return s;
    }

    private Map<String, Object> execution(String decisionId, List<Map<String, Object>> orders, List<Map<String, Object>> fills,
                                          List<Map<String, Object>> items, List<Map<String, Object>> missing) {
        Map<String, List<Map<String, Object>>> byOrder = new LinkedHashMap<>();
        for (Map<String, Object> f : fills) byOrder.computeIfAbsent(String.valueOf(f.get("orderId")), k -> new ArrayList<>()).add(f);
        List<Map<String, Object>> orderViews = new ArrayList<>();
        Set<String> orderIds = new LinkedHashSet<>();
        for (Map<String, Object> o : orders) {
            Map<String, Object> ov = new LinkedHashMap<>(o);
            String oid = String.valueOf(o.get("orderId")); orderIds.add(oid);
            ov.put("fills", byOrder.getOrDefault(oid, new ArrayList<>())); orderViews.add(ov);
        }
        List<String> fillIds = new ArrayList<>(); for (Map<String, Object> f : fills) fillIds.add(String.valueOf(f.get("fillId")));
        List<Map<String, Object>> vouchers = fillIds.isEmpty() ? new ArrayList<>() : mapper.selectVoucherLinksByFillIds(fillIds);
        Set<String> haveVoucher = new LinkedHashSet<>();
        for (Map<String, Object> v : vouchers) haveVoucher.add(String.valueOf(v.get("fillId")));
        List<String> gaps = new ArrayList<>(); for (String fid : fillIds) if (!haveVoucher.contains(fid)) gaps.add(fid);
        if (!gaps.isEmpty()) missing.add(missing("voucher", "MISSING_FOR_" + gaps.size() + "_FILLS"));

        List<Map<String, Object>> recon = reconciliation(items, orders, fills);
        Set<String> itemCodes = new LinkedHashSet<>(); for (Map<String, Object> it : items) itemCodes.add(String.valueOf(it.get("code")));
        Set<String> warned = new LinkedHashSet<>();
        for (Map<String, Object> f : fills) {
            String fc = String.valueOf(f.get("code"));
            if (!itemCodes.contains(fc) && warned.add(fc)) missing.add(missing("reconciliation", "FILL_CODE_NOT_IN_ITEMS:" + fc));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("linked", !orders.isEmpty()); out.put("orders", orderViews); out.put("fills", fills);
        out.put("vouchers", vouchers); out.put("voucherGaps", gaps); out.put("reconciliation", recon);
        out.put("summary", execSummary(orders, fills));
        List<Map<String, Object>> ops = orderIds.isEmpty() ? new ArrayList<>() : mapper.selectTradeOpsByEntityIds(new ArrayList<>(orderIds));
        out.put("ops", ops);
        Set<String> auditIds = new LinkedHashSet<>(); auditIds.add(decisionId); auditIds.addAll(orderIds); auditIds.addAll(fillIds);
        out.put("auditLog", mapper.selectAuditLogsByEntityIds(new ArrayList<>(auditIds)));
        return out;
    }

    private List<Map<String, Object>> reconciliation(List<Map<String, Object>> items, List<Map<String, Object>> orders, List<Map<String, Object>> fills) {
        Map<String, Map<String, Object>> byCode = new LinkedHashMap<>();
        for (Map<String, Object> it : items) {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("code", it.get("code")); r.put("plannedQty", it.get("plannedQty"));
            r.put("linkedBuyQty", null); r.put("filledBuyQty", null); r.put("linkedSellQty", null); r.put("filledSellQty", null);
            r.put("openQty", null); r.put("buyAmount", null); r.put("sellAmount", null); r.put("fees", null);
            byCode.put(String.valueOf(it.get("code")), r);
        }
        Map<String, Long> linkedBuy = new LinkedHashMap<>(), linkedSell = new LinkedHashMap<>();
        Map<String, Long> filledBuy = new LinkedHashMap<>(), filledSell = new LinkedHashMap<>();
        Map<String, BigDecimal> buyAmount = new LinkedHashMap<>(), sellAmount = new LinkedHashMap<>(), feeSum = new LinkedHashMap<>();
        Set<String> fillCodes = new LinkedHashSet<>();
        for (Map<String, Object> o : orders) {
            String code = String.valueOf(o.get("code")); if (!byCode.containsKey(code)) continue;
            long q = ((Number) o.get("qty")).longValue();
            String side = String.valueOf(o.get("side"));
            if ("BUY".equals(side)) linkedBuy.put(code, linkedBuy.getOrDefault(code, 0L) + q);
            else if ("SELL".equals(side)) linkedSell.put(code, linkedSell.getOrDefault(code, 0L) + q);
        }
        for (Map<String, Object> f : fills) {
            String code = String.valueOf(f.get("code")); if (!byCode.containsKey(code)) continue;
            fillCodes.add(code);
            long q = ((Number) f.get("qty")).longValue();
            BigDecimal a = DecisionSupport.dec(f.get("amount")); if (a == null) a = BigDecimal.ZERO;
            BigDecimal fee = DecisionSupport.dec(f.get("commission") == null ? 0 : f.get("commission"))
                    .add(DecisionSupport.dec(f.get("stampDuty") == null ? 0 : f.get("stampDuty")))
                    .add(DecisionSupport.dec(f.get("transferFee") == null ? 0 : f.get("transferFee")));
            feeSum.put(code, feeSum.getOrDefault(code, BigDecimal.ZERO).add(fee));
            String side = String.valueOf(f.get("side"));
            if ("BUY".equals(side)) {
                filledBuy.put(code, filledBuy.getOrDefault(code, 0L) + q);
                buyAmount.put(code, buyAmount.getOrDefault(code, BigDecimal.ZERO).add(a));
            } else if ("SELL".equals(side)) {
                filledSell.put(code, filledSell.getOrDefault(code, 0L) + q);
                sellAmount.put(code, sellAmount.getOrDefault(code, BigDecimal.ZERO).add(a));
            }
        }
        for (Map.Entry<String, Map<String, Object>> e : byCode.entrySet()) {
            String code = e.getKey(); Map<String, Object> r = e.getValue();
            r.put("linkedBuyQty", linkedBuy.get(code)); r.put("linkedSellQty", linkedSell.get(code));
            r.put("filledBuyQty", filledBuy.get(code)); r.put("filledSellQty", filledSell.get(code));
            if (fillCodes.contains(code)) {
                r.put("openQty", filledBuy.getOrDefault(code, 0L) - filledSell.getOrDefault(code, 0L));
                r.put("fees", feeSum.getOrDefault(code, BigDecimal.ZERO));
            }
            r.put("buyAmount", buyAmount.get(code)); r.put("sellAmount", sellAmount.get(code));
        }
        return new ArrayList<>(byCode.values());
    }

    private Map<String, Object> snapshotView(Map<String, Object> row, boolean manual) {
        if (row == null) return null;
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("schemaVersion", row.get("schemaVersion")); s.put("captureStage", row.get("captureStage"));
        s.put("contentHash", row.get("snapshotHash")); s.put("dataCutoff", row.get("dataCutoff"));
        s.put("createdAt", row.get("createdAt")); s.put("frozenAt", row.get("frozenAt"));
        s.put("universe", parse(row.get("universeJson"))); s.put("rule", parse(row.get("ruleJson")));
        s.put("metrics", parse(row.get("metricsJson"))); s.put("metricsDefinitionComplete", DecisionSupport.flag(row.get("metricsDefinitionComplete")));
        s.put("factorTrace", parse(row.get("factorTraceJson"))); s.put("candidates", parse(row.get("candidatesJson")));
        s.put("constraints", parse(row.get("constraintsJson"))); s.put("calculation", parse(row.get("calculationJson")));
        s.put("sourceRefs", parse(row.get("sourceRefsJson"))); s.put("unknowns", parse(row.get("unknownsJson")));
        s.put("roundingNote", DecisionSnapshotBuilder.ROUNDING_NOTE);
        s.put("factorTraceNotApplicable", manual ? Boolean.TRUE : null);
        Object metrics = s.get("metrics"); if (metrics == null) s.put("metrics", new ArrayList<>());
        Object srcRefs = s.get("sourceRefs"); if (srcRefs == null) s.put("sourceRefs", new ArrayList<>());
        Object unk = s.get("unknowns"); if (unk == null) s.put("unknowns", new ArrayList<>());
        return s;
    }

    private Map<String, Object> memoView(Map<String, Object> row) {
        if (row == null) return null;
        Map<String, Object> m = new LinkedHashMap<>(row);
        m.put("content", DecisionSupport.parseJson(objectMapper, String.valueOf(row.get("contentJson"))));
        m.remove("contentJson");
        return m;
    }

    private Object parse(Object raw) {
        if (raw == null) return null;
        Object v = DecisionSupport.parseJson(objectMapper, String.valueOf(raw));
        return v == null ? new ArrayList<>() : v;
    }

    private Map<String, Object> auditView(Map<String, Object> a) {
        Map<String, Object> out = new LinkedHashMap<>(a);
        out.put("attribution", parseOrList(a.get("attributionJson"))); out.put("sampleLimitations", parseOrList(a.get("sampleLimitationsJson")));
        out.put("nextLessons", parseOrList(a.get("nextLessonsJson"))); out.put("evidenceRefs", parseOrList(a.get("evidenceRefsJson")));
        out.remove("attributionJson"); out.remove("sampleLimitationsJson"); out.remove("nextLessonsJson"); out.remove("evidenceRefsJson");
        out.remove("requestId"); out.remove("requestHash"); out.remove("decisionId");
        return out;
    }

    private Object parseOrList(Object raw) {
        if (raw == null) return new ArrayList<>();
        Object v = DecisionSupport.parseJson(objectMapper, String.valueOf(raw));
        return v == null ? new ArrayList<>() : v;
    }

    private Map<String, Object> provenance(Map<String, Object> d, Map<String, Object> memo, Map<String, Object> snapshot, boolean legacy) {
        Map<String, Object> p = new LinkedHashMap<>();
        boolean manual = "MANUAL".equals(String.valueOf(d.get("source")));
        Map<String, Object> rule = snapshot == null ? null : DecisionSupport.map(snapshot.get("rule"));
        boolean hasSnap = snapshot != null;
        p.put("question", nonblank(memo == null ? null : memo.get("question")) ? "AUTHORED"
                : (rule != null && nonblank(rule.get("description")) ? "RULE_METADATA" : "MISSING"));
        boolean ruleThesisDerived = !manual && hasSnap && rule != null && !rule.isEmpty();
        p.put("thesis", nonblank(memo == null ? null : memo.get("thesis")) ? "AUTHORED"
                : (ruleThesisDerived ? "DERIVED" : "MISSING"));
        for (String k : List.of("assumptions", "evidence", "invalidation", "alternatives", "risks")) {
            p.put(k, nonEmpty(memo == null ? null : memo.get(k)) ? "AUTHORED" : "MISSING");
        }
        p.put("dataCutoff", hasSnap ? "SNAPSHOT_FACT" : "MISSING");
        p.put("universe", hasSnap ? "SNAPSHOT_FACT" : "MISSING");
        p.put("ruleVersion", manual ? "NOT_APPLICABLE" : (hasSnap ? "RULE_METADATA" : "MISSING"));
        p.put("metrics", manual ? "NOT_APPLICABLE" : (hasSnap ? "RULE_METADATA" : "MISSING"));
        p.put("factorTrace", manual ? "NOT_APPLICABLE" : (hasSnap ? "DERIVED" : "MISSING"));
        p.put("constraints", hasSnap ? "SNAPSHOT_FACT" : "MISSING");
        p.put("calculation", hasSnap ? "DERIVED" : "MISSING");
        p.put("notSelected", manual ? "NOT_APPLICABLE" : (hasSnap ? "DERIVED" : "MISSING"));
        p.put("exitPolicy", hasSnap ? "SNAPSHOT_FACT" : "MISSING");
        return p;
    }

    private boolean nonblank(Object o) { return o != null && !String.valueOf(o).isBlank(); }
    private boolean nonEmpty(Object o) {
        if (o instanceof List) return !((List<?>) o).isEmpty();
        return nonblank(o);
    }

    private List<Map<String, Object>> timeline(Map<String, Object> d, List<Map<String, Object>> memos,
            List<Map<String, Object>> orders, List<Map<String, Object>> fills, Map<String, Object> review, List<Map<String, Object>> audits) {
        List<Map<String, Object>> ev = new ArrayList<>();
        addEv(ev, d.get("createdAt"), "CREATED", "QD", "决策创建", d.get("createdBy"));
        for (Map<String, Object> memo : memos) {
            addEv(ev, memo.get("createdAt"), "MEMO_SAVED", memo.get("memoId"),
                    "决策说明书 v" + memo.get("memoVersion"), memo.get("createdBy"));
        }
        addEv(ev, d.get("confirmedAt"), "CONFIRMED", "QD", "决策确认", d.get("confirmedBy"));
        for (Map<String, Object> o : orders) addEv(ev, o.get("createTime"), "ORDER_CREATED", o.get("orderId"), "委托创建", o.get("createdBy"));
        for (Map<String, Object> f : fills) addEv(ev, f.get("tradeTime"), "FILL", f.get("fillId"), "成交", null);
        if (review != null) addEv(ev, review.get("createdAt"), "REVIEWED", review.get("reviewId"), "复盘完成", review.get("reviewedBy"));
        for (Map<String, Object> a : audits) addEv(ev, a.get("createdAt"), "REVIEW_AUDITED", a.get("auditId"), "复盘审核", a.get("operator"));
        addEv(ev, d.get("cancelledAt"), "CANCELLED", "QD", "决策取消", d.get("cancelledBy"));
        ev.sort(Comparator.comparing(e -> String.valueOf(e.get("at"))));
        return ev;
    }

    private void addEv(List<Map<String, Object>> ev, Object at, String type, Object refId, String title, Object actor) {
        if (at == null) return;
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("at", AlertTime.iso(at)); e.put("type", type); e.put("refId", refId == null ? null : String.valueOf(refId));
        e.put("title", title); e.put("actor", actor); ev.add(e);
    }

    private Map<String, Object> missing(String field, String reason) {
        Map<String, Object> m = new LinkedHashMap<>(); m.put("field", field); m.put("reason", reason); return m;
    }

    private double round2(double v) { return BigDecimal.valueOf(v).setScale(2, RoundingMode.HALF_UP).doubleValue(); }
}
