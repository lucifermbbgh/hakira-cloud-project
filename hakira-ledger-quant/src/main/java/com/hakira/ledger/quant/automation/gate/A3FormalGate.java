package com.hakira.ledger.quant.automation.gate;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** PHASE3-10 A3FormalGate：与 PHASE3-09 v1.1 F-01–F-08 同口径（稳定 reason 对齐 3-09）。 */
public final class A3FormalGate {
    private A3FormalGate() {}

    public record DecisionRow(String decisionId, int backfill, LocalDate decisionDate, LocalDateTime dataCutoff,
                              LocalDateTime confirmedAt, String ruleId, Integer ruleVersion) {}
    public record SnapshotRow(String decisionId, String captureStage, LocalDateTime frozenAt) {}
    public record OrderRow(String orderId, String decisionId, String code, String side, String executionPolicy,
                           String orderType, String tif, LocalDate signalDate, LocalDate tradeDate,
                           LocalDateTime createTime, String accountId) {}
    public record GateResult(boolean eligible, List<String> reasons) {
        public boolean hasReason(String r) { return reasons != null && reasons.contains(r); }
    }

    public static GateResult evaluate(DecisionRow d, SnapshotRow snap, List<OrderRow> orders,
                                      LocalDate asOfDate, LocalDateTime asOfEnd, CalendarPort calendar) {
        LinkedHashSet<String> reasons = new LinkedHashSet<>();
        if (d == null) return new GateResult(false, List.of("DECISION_MISSING"));
        if (d.backfill != 0) reasons.add("BACKFILL");
        if (d.dataCutoff == null) reasons.add("DATA_CUTOFF_MISSING");
        else if (d.dataCutoff.isAfter(d.decisionDate.atTime(23, 59, 59))) reasons.add("DATA_CUTOFF_AFTER_DECISION_DAY");
        if (snap == null) reasons.add("SNAPSHOT_MISSING");
        else if (!"CREATE".equals(snap.captureStage)) reasons.add("SNAPSHOT_NOT_CREATE");
        else if (snap.frozenAt == null) reasons.add("SNAPSHOT_NOT_FROZEN");
        else if (asOfEnd != null && snap.frozenAt.isAfter(asOfEnd)) reasons.add("SNAPSHOT_FROZEN_AFTER_ASOF");
        if (d.confirmedAt == null) reasons.add("CONFIRMED_AT_MISSING");
        else {
            LocalDateTime open = calendar == null ? null : calendar.executionOpen(d.decisionDate);
            if (open == null) reasons.add("CALENDAR_NOT_COVERED");
            else if (d.confirmedAt.isAfter(open)) reasons.add("CONFIRMED_AFTER_EXECUTION_OPEN");
        }
        if (orders != null) {
            for (OrderRow o : orders) {
                if (o == null) continue;
                if (!"NEXT_OPEN".equals(o.executionPolicy)) reasons.add("ORDER_POLICY_NOT_NEXT_OPEN");
                if (!"MARKET".equals(o.orderType)) reasons.add("ORDER_TYPE_NOT_MARKET");
                if (!"DAY".equals(o.tif)) reasons.add("ORDER_TIF_NOT_DAY");
                if (o.signalDate == null) { reasons.add("ORDER_SIGNAL_DATE_MISSING"); continue; }
                LocalDate next = calendar == null ? null : calendar.nextTradingDay(o.signalDate);
                if (next == null) reasons.add("CALENDAR_NOT_COVERED");
                else if (!next.equals(o.tradeDate)) reasons.add("ORDER_TRADE_DATE_MISMATCH");
                LocalDateTime oo = calendar == null ? null : calendar.executionOpen(o.signalDate);
                if (oo != null && (o.createTime == null || o.createTime.isAfter(oo))) reasons.add("ORDER_CREATED_AFTER_EXECUTION_OPEN");
                if ("BUY".equals(o.side) && !o.signalDate.equals(d.decisionDate)) reasons.add("BUY_SIGNAL_DATE_MISMATCH");
            }
        }
        return new GateResult(reasons.isEmpty(), List.copyOf(reasons));
    }

    /** AUTO_CONFIRM 用：F-01、F-02、snapshot 存在且 CREATE、now<=formal_deadline；不检查 frozen_at/confirmed_at。 */
    public static GateResult preConfirm(DecisionRow d, SnapshotRow snap, LocalDateTime now, LocalDateTime formalDeadlineAt) {
        LinkedHashSet<String> reasons = new LinkedHashSet<>();
        if (d == null) return new GateResult(false, List.of("DECISION_MISSING"));
        if (d.backfill != 0) reasons.add("BACKFILL");
        if (d.dataCutoff == null) reasons.add("DATA_CUTOFF_MISSING");
        else if (d.dataCutoff.isAfter(d.decisionDate.atTime(23, 59, 59))) reasons.add("DATA_CUTOFF_AFTER_DECISION_DAY");
        if (snap == null) reasons.add("SNAPSHOT_MISSING");
        else if (!"CREATE".equals(snap.captureStage)) reasons.add("SNAPSHOT_NOT_CREATE");
        if (formalDeadlineAt == null || now == null || now.isAfter(formalDeadlineAt)) reasons.add("FORMAL_WINDOW_CLOSED");
        return new GateResult(reasons.isEmpty(), List.copyOf(reasons));
    }
}
