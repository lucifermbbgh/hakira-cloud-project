package com.hakira.ledger.quant.evaluation.service;

import com.hakira.ledger.quant.evaluation.model.EvaluationInputs;
import com.hakira.ledger.quant.evaluation.model.EvaluationPlan;
import com.hakira.ledger.quant.evaluation.model.EvaluationSample;
import com.hakira.ledger.quant.evaluation.model.SampleBuildResult;
import com.hakira.ledger.quant.evaluation.support.EvaluationSupport;
import com.hakira.ledger.quant.research.support.ResearchSupport;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * PHASE3-09 样本构建：frame → due → sample → exclusion → formal eligibility（F-01..F-08）→ counts。
 * 只做确定性计算（输入为只读 map 列表），不访问数据库。
 */
@Service
public class EvaluationSampleBuilder {
    private static final String INCONSISTENT = "INCONSISTENT";

    public SampleBuildResult build(EvaluationPlan plan, LocalDate asOfDate, EvaluationInputs in,
                                   Function<LocalDate, LocalDate> nextTradingDay) {
        LocalDateTime asOfEnd = EvaluationSupport.asOfEnd(asOfDate);

        Map<String, List<Map<String, Object>>> ordersByDecision = new HashMap<>();
        Map<String, String> orderDecision = new HashMap<>();
        for (Map<String, Object> o : in.orders) {
            String did = EvaluationSupport.str(o.get("decision_id"));
            if (did == null) continue;
            ordersByDecision.computeIfAbsent(did, k -> new ArrayList<>()).add(o);
            orderDecision.put(EvaluationSupport.str(o.get("order_id")), did);
        }
        Map<String, List<Map<String, Object>>> fillsByDecision = new HashMap<>();
        for (Map<String, Object> f : in.fills) {
            String did = EvaluationSupport.str(f.get("decision_id"));
            if (did == null) did = orderDecision.get(EvaluationSupport.str(f.get("order_id")));
            if (did == null) continue;
            fillsByDecision.computeIfAbsent(did, k -> new ArrayList<>()).add(f);
        }
        Map<String, Map<String, Object>> reviewByDecision = new HashMap<>();
        for (Map<String, Object> r : in.reviews) {
            String did = EvaluationSupport.str(r.get("decision_id"));
            if (did != null) reviewByDecision.put(did, r);
        }
        Map<String, List<Map<String, Object>>> auditsByDecision = new HashMap<>();
        for (Map<String, Object> a : in.audits) {
            String did = EvaluationSupport.str(a.get("decision_id"));
            if (did != null) auditsByDecision.computeIfAbsent(did, k -> new ArrayList<>()).add(a);
        }
        Map<String, Boolean> latestDeviation = new HashMap<>();
        for (Map.Entry<String, List<Map<String, Object>>> e : auditsByDecision.entrySet()) {
            Integer bestNo = null; String bestVerdict = null;
            for (Map<String, Object> a : e.getValue()) {
                LocalDateTime cat = EvaluationSupport.dateTime(a.get("created_at"));
                if (cat == null || cat.isAfter(asOfEnd)) continue;
                Integer no = EvaluationSupport.integer(a.get("audit_no"));
                int n = no == null ? -1 : no;
                if (bestNo == null || n >= bestNo) {
                    bestNo = n;
                    bestVerdict = EvaluationSupport.str(a.get("process_verdict"));
                }
            }
            latestDeviation.put(e.getKey(), "DEVIATION".equals(bestVerdict));
        }

        CountsAccumulator all = new CountsAccumulator();
        CountsAccumulator rule = new CountsAccumulator();
        CountsAccumulator manual = new CountsAccumulator();
        SampleBuildResult result = new SampleBuildResult();
        List<EvaluationSample> samples = new ArrayList<>();
        int cancelledAtMissing = 0, reviewsAfterAsOf = 0, orderMismatch = 0;

        for (Map<String, Object> d : in.decisions) {
            String src = EvaluationSupport.str(d.get("source"));
            if (src == null) src = "RULE";
            CountsAccumulator cs = "MANUAL".equals(src) ? manual : rule;
            all.linkedCount++; cs.linkedCount++;

            LocalDate decisionDate = EvaluationSupport.date(d.get("decision_date"));
            boolean inFrame = decisionDate != null
                    && !decisionDate.isBefore(plan.windowStartDate)
                    && !decisionDate.isAfter(plan.effectiveWindowEnd)
                    && !decisionDate.isBefore(plan.registeredDate)
                    && !decisionDate.isAfter(asOfDate);
            if (!inFrame) continue;
            all.frameCount++; cs.frameCount++;

            LocalDate nd = nextTradingDay.apply(decisionDate);
            if (nd == null) throw ResearchSupport.bad("CALENDAR_NOT_COVERED", "nextTradingDay(" + decisionDate + ")");
            if (nd.isAfter(asOfDate)) { all.pendingDueCount++; cs.pendingDueCount++; continue; }

            LocalDateTime confirmedAt = EvaluationSupport.dateTime(d.get("confirmed_at"));
            if (confirmedAt == null || confirmedAt.isAfter(asOfEnd)) { all.notConfirmedCount++; cs.notConfirmedCount++; continue; }
            all.sampleCount++; cs.sampleCount++;

            String decisionId = EvaluationSupport.str(d.get("decision_id"));
            EvaluationSample s = new EvaluationSample();
            s.decisionId = decisionId;
            s.decisionDate = decisionDate;
            s.accountId = EvaluationSupport.str(d.get("account_id"));
            s.source = src;
            s.totalBudget = EvaluationSupport.dec(d.get("total_budget"));
            s.manualOverrideFlag = Boolean.TRUE.equals(latestDeviation.get(decisionId));

            // as-of orders / fills
            List<Map<String, Object>> ordersAsOf = new ArrayList<>();
            for (Map<String, Object> o : ordersByDecision.getOrDefault(decisionId, List.of())) {
                LocalDateTime ct = EvaluationSupport.dateTime(o.get("create_time"));
                if (ct == null || ct.isAfter(asOfEnd)) continue;
                LocalDate signalDate = EvaluationSupport.date(o.get("signal_date"));
                LocalDate tradeDate = EvaluationSupport.date(o.get("trade_date"));
                boolean bizOk = signalDate != null ? !signalDate.isAfter(asOfDate)
                        : (tradeDate != null && !tradeDate.isAfter(asOfDate));
                if (!bizOk) continue;
                ordersAsOf.add(o);
            }
            List<Map<String, Object>> fillsAsOf = new ArrayList<>();
            Map<String, BigDecimal> filledByOrder = new HashMap<>();
            for (Map<String, Object> f : fillsByDecision.getOrDefault(decisionId, List.of())) {
                LocalDate td = EvaluationSupport.date(f.get("trade_date"));
                LocalDateTime tt = EvaluationSupport.dateTime(f.get("trade_time"));
                boolean included = td != null && (td.isBefore(asOfDate)
                        || (td.isEqual(asOfDate) && tt != null && !tt.isAfter(asOfEnd)));
                if (!included) continue;
                fillsAsOf.add(f);
                String oid = EvaluationSupport.str(f.get("order_id"));
                BigDecimal q = EvaluationSupport.dec(f.get("qty"));
                if (q == null) q = BigDecimal.ZERO;
                filledByOrder.merge(oid == null ? "" : oid, q, BigDecimal::add);
            }
            Map<String, String> asOfStatus = new LinkedHashMap<>();
            for (Map<String, Object> o : ordersAsOf) {
                String oid = EvaluationSupport.str(o.get("order_id"));
                String st = asOfOrderStatus(o, filledByOrder, in.cancelledAtByOrder, in.executedAtByTradeDate, asOfEnd, new int[]{0});
                asOfStatus.put(oid == null ? "" : oid, st);
            }
            // mismatch counting (independent of ordering): recompute flag by comparing updated_at <= asOfEnd path
            for (Map<String, Object> o : ordersAsOf) {
                LocalDateTime updatedAt = EvaluationSupport.dateTime(o.get("updated_at"));
                if (updatedAt != null && !updatedAt.isAfter(asOfEnd)) {
                    BigDecimal asOfQty = filledByOrder.getOrDefault(EvaluationSupport.str(o.get("order_id")), BigDecimal.ZERO);
                    BigDecimal filledQty = EvaluationSupport.dec(o.get("filled_qty"));
                    if (filledQty == null || asOfQty.compareTo(filledQty) != 0) orderMismatch++;
                }
            }

            Map<String, Object> rv = reviewByDecision.get(decisionId);
            LocalDate rvDate = rv == null ? null : EvaluationSupport.date(rv.get("review_date"));
            boolean reviewed = rv != null && rvDate != null && !rvDate.isAfter(asOfDate);
            boolean hasFutureReview = rv != null && rvDate != null && rvDate.isAfter(asOfDate);
            if (hasFutureReview) reviewsAfterAsOf++;

            if (reviewed) {
                s.disposition = "REVIEWED"; s.dispositionReason = "REVIEW_EXISTS";
                s.reviewId = EvaluationSupport.str(rv.get("review_id"));
                s.reviewDate = rvDate;
                s.netReturn = EvaluationSupport.dec(rv.get("net_return"));
                s.netPnl = EvaluationSupport.dec(rv.get("net_pnl"));
                s.reviewBenchmarkReturn = EvaluationSupport.dec(rv.get("benchmark_return"));
                s.mae = EvaluationSupport.dec(rv.get("mae"));
                s.mfe = EvaluationSupport.dec(rv.get("mfe"));
                s.fees = EvaluationSupport.dec(rv.get("fees"));
                s.buyAmount = EvaluationSupport.dec(rv.get("buy_amount"));
                s.sellAmount = EvaluationSupport.dec(rv.get("sell_amount"));
                s.win = s.netPnl == null ? null : s.netPnl.signum() > 0;
            } else if (cancelledAsOf(d, asOfEnd)) {
                s.disposition = "CANCELLED"; s.dispositionReason = "DECISION_CANCELLED";
                if (EvaluationSupport.dateTime(d.get("cancelled_at")) == null) cancelledAtMissing++;
            } else {
                boolean openOrder = asOfStatus.values().stream().anyMatch(st ->
                        "NEW".equals(st) || "PARTIALLY_FILLED".equals(st) || INCONSISTENT.equals(st));
                if (fillsAsOf.isEmpty()) {
                    if (ordersAsOf.isEmpty()) { s.disposition = "NO_TRADE"; s.dispositionReason = "NO_LINKED_ORDERS"; }
                    else if (openOrder) { s.disposition = "OPEN"; s.dispositionReason = "ORDERS_ACTIVE"; }
                    else if (asOfStatus.values().stream().anyMatch("FILLED"::equals)) { s.disposition = "OPEN"; s.dispositionReason = "INCONSISTENT_STATE"; }
                    else { s.disposition = "NO_TRADE"; s.dispositionReason = "ORDERS_TERMINAL_NO_FILL"; }
                } else {
                    if (hasFutureReview) { s.disposition = "OPEN"; s.dispositionReason = "REVIEW_PENDING"; }
                    else if (openOrder) { s.disposition = "OPEN"; s.dispositionReason = "ORDERS_ACTIVE"; }
                    else { s.disposition = "OPEN"; s.dispositionReason = "POSITION_OPEN"; }
                }
            }
            all.incDispositionReason(s.dispositionReason); cs.incDispositionReason(s.dispositionReason);

            // exclusion rules
            if (plan.excludeBackfill && EvaluationSupport.intVal(d.get("backfill"), 0) == 1) s.exclusionReasons.add("BACKFILL");
            if (plan.excludeCancelled && "CANCELLED".equals(s.disposition)) s.exclusionReasons.add("CANCELLED");
            if (plan.excludeManualOverride && s.manualOverrideFlag) s.exclusionReasons.add("MANUAL_OVERRIDE");
            s.excluded = !s.exclusionReasons.isEmpty();

            // F-01..F-08 formal eligibility
            Set<String> fr = new LinkedHashSet<>();
            if (EvaluationSupport.intVal(d.get("backfill"), 0) == 1) fr.add("BACKFILL");
            LocalDateTime dataCutoff = EvaluationSupport.dateTime(d.get("data_cutoff"));
            if (dataCutoff == null) fr.add("DATA_CUTOFF_MISSING");
            else if (dataCutoff.isAfter(decisionDate.atTime(23, 59, 59))) fr.add("DATA_CUTOFF_AFTER_DECISION_DAY");
            Map<String, Object> snap = in.snapshots.get(decisionId);
            if (snap == null) fr.add("SNAPSHOT_MISSING");
            else if (!"CREATE".equals(EvaluationSupport.str(snap.get("capture_stage")))) fr.add("SNAPSHOT_NOT_CREATE");
            else {
                LocalDateTime frozenAt = EvaluationSupport.dateTime(snap.get("frozen_at"));
                if (frozenAt == null) fr.add("SNAPSHOT_NOT_FROZEN");
                else if (frozenAt.isAfter(asOfEnd)) fr.add("SNAPSHOT_FROZEN_AFTER_ASOF");
            }
            if (confirmedAt == null) fr.add("CONFIRMED_AT_MISSING");
            else if (confirmedAt.isAfter(EvaluationSupport.executionOpen(nd))) fr.add("CONFIRMED_AFTER_EXECUTION_OPEN");
            for (Map<String, Object> o : ordersAsOf) {
                String policy = EvaluationSupport.str(o.get("execution_policy"));
                if (!"NEXT_OPEN".equals(policy)) fr.add("ORDER_POLICY_NOT_NEXT_OPEN");
                if (!"MARKET".equals(EvaluationSupport.str(o.get("order_type")))) fr.add("ORDER_TYPE_NOT_MARKET");
                if (!"DAY".equals(EvaluationSupport.str(o.get("tif")))) fr.add("ORDER_TIF_NOT_DAY");
                LocalDate sd = EvaluationSupport.date(o.get("signal_date"));
                LocalDate td = EvaluationSupport.date(o.get("trade_date"));
                if (sd == null) fr.add("ORDER_SIGNAL_DATE_MISSING");
                else {
                    LocalDate next = nextTradingDay.apply(sd);
                    if (next == null) throw ResearchSupport.bad("CALENDAR_NOT_COVERED", "nextTradingDay(" + sd + ")");
                    if (td == null || !td.isEqual(next)) fr.add("ORDER_TRADE_DATE_MISMATCH");
                    LocalDateTime oct = EvaluationSupport.dateTime(o.get("create_time"));
                    // F-07 防御性：create_time 缺失无法证明「执行日 09:30 前建单」→ 同码失败
                    if (oct == null || oct.isAfter(EvaluationSupport.executionOpen(next))) fr.add("ORDER_CREATED_AFTER_EXECUTION_OPEN");
                }
                if ("BUY".equals(EvaluationSupport.str(o.get("side"))) && sd != null && !sd.isEqual(decisionDate)) {
                    fr.add("BUY_SIGNAL_DATE_MISMATCH");
                }
            }
            // F-07 防御性：create_time 为 null 的订单会被 ordersAsOf 过滤（create_time ≤ asOfEnd 不成立），
            // 这里按业务日期仍可见的订单补一次失败，避免「缺失时间戳」被当成正式样本。
            for (Map<String, Object> o : ordersByDecision.getOrDefault(decisionId, List.of())) {
                LocalDate sd2 = EvaluationSupport.date(o.get("signal_date"));
                LocalDate td2 = EvaluationSupport.date(o.get("trade_date"));
                boolean bizAsOf = sd2 != null ? !sd2.isAfter(asOfDate) : (td2 != null && !td2.isAfter(asOfDate));
                if (bizAsOf && EvaluationSupport.dateTime(o.get("create_time")) == null) {
                    fr.add("ORDER_CREATED_AFTER_EXECUTION_OPEN");
                }
            }
            // canonical order for formal reasons
            List<String> ordered = new ArrayList<>();
            for (String k : EvaluationSupport.NON_FORMAL_REASONS) if (fr.contains(k)) ordered.add(k);
            s.formalReasons = ordered;
            s.formalEligible = ordered.isEmpty();
            s.inFormalSample = !s.excluded && s.formalEligible;
            s.inMetric = s.inFormalSample && "REVIEWED".equals(s.disposition);

            // counts
            if (s.excluded) {
                all.excludedCount++; cs.excludedCount++;
                String first = s.exclusionReasons.get(0);
                all.incExcluded(first); cs.incExcluded(first);
            } else if (!s.formalEligible) {
                all.nonFormalCount++; cs.nonFormalCount++;
                String first = ordered.get(0);
                all.incNonFormal(first); cs.incNonFormal(first);
            }
            if (s.inFormalSample) {
                all.formalSampleCount++; cs.formalSampleCount++;
                switch (s.disposition) {
                    case "REVIEWED" -> { all.reviewedCount++; cs.reviewedCount++; }
                    case "OPEN" -> { all.openCount++; cs.openCount++; }
                    case "NO_TRADE" -> { all.noTradeCount++; cs.noTradeCount++; }
                    case "CANCELLED" -> { all.cancelledCount++; cs.cancelledCount++; }
                    default -> { }
                }
                for (Map<String, Object> o : ordersAsOf) {
                    String st = asOfStatus.get(EvaluationSupport.str(o.get("order_id")));
                    all.recordOrderOutcome(st); cs.recordOrderOutcome(st);
                }
            }
            samples.add(s);
        }

        result.samples = samples;
        result.counts = all.toMap();
        result.countsBySource.put("RULE", rule.toMap());
        result.countsBySource.put("MANUAL", manual.toMap());
        if (cancelledAtMissing > 0) result.warnings.add(warn("CANCELLED_AT_MISSING", cancelledAtMissing));
        if (reviewsAfterAsOf > 0) result.warnings.add(warn("REVIEWS_AFTER_ASOF_EXCLUDED", reviewsAfterAsOf));
        if (orderMismatch > 0) result.warnings.add(warn("ORDER_ASOF_FILL_MISMATCH", orderMismatch));
        return result;
    }

    private static Map<String, Object> warn(String code, int count) {
        Map<String, Object> w = new LinkedHashMap<>();
        w.put("code", code); w.put("count", count);
        return w;
    }

    private static boolean cancelledAsOf(Map<String, Object> d, LocalDateTime asOfEnd) {
        LocalDateTime ca = EvaluationSupport.dateTime(d.get("cancelled_at"));
        if (ca != null) return !ca.isAfter(asOfEnd);
        return "CANCELLED".equals(EvaluationSupport.str(d.get("status")));
    }

    /** as-of 订单状态；见 detailed v1.1 §3.3。 */
    public static String asOfOrderStatus(Map<String, Object> o, Map<String, BigDecimal> filledByOrder,
                                         Map<String, LocalDateTime> cancelledAtByOrder,
                                         Map<LocalDate, LocalDateTime> executedAtByTradeDate,
                                         LocalDateTime asOfEnd, int[] mismatchCounter) {
        String oid = EvaluationSupport.str(o.get("order_id"));
        BigDecimal filled = filledByOrder.getOrDefault(oid == null ? "" : oid, BigDecimal.ZERO);
        BigDecimal qty = EvaluationSupport.dec(o.get("qty"));
        if (qty == null) qty = BigDecimal.ZERO;
        LocalDateTime updatedAt = EvaluationSupport.dateTime(o.get("updated_at"));
        String cur = EvaluationSupport.str(o.get("status"));
        if (updatedAt != null && !updatedAt.isAfter(asOfEnd)) {
            BigDecimal dbFilled = EvaluationSupport.dec(o.get("filled_qty"));
            if (dbFilled == null) dbFilled = BigDecimal.ZERO;
            if (filled.compareTo(dbFilled) != 0) {
                if (mismatchCounter != null) mismatchCounter[0]++;
                return INCONSISTENT;
            }
            return cur == null ? "NEW" : cur;
        }
        if (qty.signum() > 0 && filled.compareTo(qty) >= 0) return "FILLED";
        LocalDateTime cancel = cancelledAtByOrder.get(oid == null ? "" : oid);
        if (cancel != null && !cancel.isAfter(asOfEnd)) return "CANCELLED";
        LocalDate td = EvaluationSupport.date(o.get("trade_date"));
        LocalDateTime exec = td == null ? null : executedAtByTradeDate.get(td);
        if (exec != null && !exec.isAfter(asOfEnd)) {
            if ("REJECTED".equals(cur)) return "REJECTED";
            if ("EXPIRED".equals(cur)) return "EXPIRED";
        }
        if (filled.signum() > 0) return "PARTIALLY_FILLED";
        return "NEW";
    }

    private static final class CountsAccumulator {
        int linkedCount, frameCount, pendingDueCount, notConfirmedCount, sampleCount, excludedCount, nonFormalCount;
        int formalSampleCount, reviewedCount, openCount, noTradeCount, cancelledCount;
        final Map<String, Integer> excludedByReason = new LinkedHashMap<>();
        final Map<String, Integer> nonFormalByReason = new LinkedHashMap<>();
        final Map<String, Integer> dispositionReasonCounts = new LinkedHashMap<>();
        final Map<String, Integer> orderOutcomes = new LinkedHashMap<>();

        CountsAccumulator() {
            for (String k : EvaluationSupport.EXCLUSION_REASONS) excludedByReason.put(k, 0);
            for (String k : EvaluationSupport.NON_FORMAL_REASONS) nonFormalByReason.put(k, 0);
            for (String k : EvaluationSupport.DISPOSITION_REASONS) dispositionReasonCounts.put(k, 0);
            for (String k : EvaluationSupport.ORDER_OUTCOME_KEYS) orderOutcomes.put(k, 0);
        }
        void incExcluded(String k) { excludedByReason.merge(k, 1, Integer::sum); }
        void incNonFormal(String k) { nonFormalByReason.merge(k, 1, Integer::sum); }
        void incDispositionReason(String k) { if (k != null) dispositionReasonCounts.merge(k, 1, Integer::sum); }
        void recordOrderOutcome(String st) {
            orderOutcomes.merge("total", 1, Integer::sum);
            String key = switch (st == null ? "" : st) {
                case "FILLED" -> "filled";
                case "PARTIALLY_FILLED" -> "partiallyFilled";
                case "EXPIRED" -> "expired";
                case "REJECTED" -> "rejected";
                case "CANCELLED" -> "cancelled";
                case "NEW" -> "new";
                default -> "other";
            };
            orderOutcomes.merge(key, 1, Integer::sum);
            if ("NEW".equals(st) || "PARTIALLY_FILLED".equals(st)) orderOutcomes.merge("active", 1, Integer::sum);
        }
        Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("linkedCount", linkedCount);
            m.put("frameCount", frameCount);
            m.put("pendingDueCount", pendingDueCount);
            m.put("notConfirmedCount", notConfirmedCount);
            m.put("sampleCount", sampleCount);
            m.put("excludedCount", excludedCount);
            m.put("excludedByReason", new LinkedHashMap<>(excludedByReason));
            m.put("afterExclusionCount", sampleCount - excludedCount);
            m.put("nonFormalCount", nonFormalCount);
            m.put("nonFormalByReason", new LinkedHashMap<>(nonFormalByReason));
            m.put("formalSampleCount", formalSampleCount);
            m.put("reviewedCount", reviewedCount);
            m.put("openCount", openCount);
            m.put("noTradeCount", noTradeCount);
            m.put("cancelledCount", cancelledCount);
            m.put("outOfFrameCount", linkedCount - frameCount);
            m.put("dispositionReasonCounts", new LinkedHashMap<>(dispositionReasonCounts));
            m.put("orderOutcomes", new LinkedHashMap<>(orderOutcomes));
            return m;
        }
    }
}
