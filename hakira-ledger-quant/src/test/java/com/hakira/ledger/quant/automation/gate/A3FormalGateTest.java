package com.hakira.ledger.quant.automation.gate;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** PHASE3-10 AC-05：A3FormalGate 与 3-09 v1.1 F-01–F-08 同口径/null 安全/边界。 */
class A3FormalGateTest {
    static final LocalDate D = LocalDate.of(2026, 12, 28);
    static final LocalDate E = LocalDate.of(2026, 12, 29);
    static final LocalDateTime DEADLINE = LocalDateTime.of(E, java.time.LocalTime.of(9, 30));
    static final LocalDateTime AS_OF_END = E.atTime(23, 59, 59, 999_000_000);
    static final CalendarPort CAL = new CalendarPort() {
        public LocalDate nextTradingDay(LocalDate d) { return E.equals(d) || D.equals(d) ? (D.equals(d) ? E : D.plusDays(2)) : null; }
        public LocalDateTime executionOpen(LocalDate d) { LocalDate n = nextTradingDay(d); return n == null ? null : n.atTime(9, 30); }
    };
    static A3FormalGate.DecisionRow goodD() { return new A3FormalGate.DecisionRow("QD-1", 0, D, D.atTime(17, 0), E.atTime(8, 0), "QR-1", 1); }
    static A3FormalGate.SnapshotRow goodS() { return new A3FormalGate.SnapshotRow("QD-1", "CREATE", E.atTime(8, 0)); }
    static A3FormalGate.OrderRow goodO() { return new A3FormalGate.OrderRow("ORD-1", "QD-1", "600000", "BUY", "NEXT_OPEN", "MARKET", "DAY", D, E, E.atTime(8, 5), "ACC-1"); }
    static A3FormalGate.GateResult ev(A3FormalGate.DecisionRow d, A3FormalGate.SnapshotRow s, List<A3FormalGate.OrderRow> o) {
        return A3FormalGate.evaluate(d, s, o, E, AS_OF_END, CAL);
    }
    @Test void positiveAndExactBoundaries() {
        assertTrue(ev(goodD(), goodS(), List.of(goodO())).eligible());
        A3FormalGate.DecisionRow d = new A3FormalGate.DecisionRow("QD-1", 0, D, D.atTime(23,59,59), E.atTime(9,30,0), "QR-1", 1);
        A3FormalGate.SnapshotRow s = new A3FormalGate.SnapshotRow("QD-1", "CREATE", AS_OF_END);
        A3FormalGate.OrderRow o = new A3FormalGate.OrderRow("ORD-1", "QD-1", "600000", "BUY", "NEXT_OPEN", "MARKET", "DAY", D, E, E.atTime(9,30,0), "ACC-1");
        assertTrue(ev(d, s, List.of(o)).eligible(), "asOfEnd/09:30:00 含相等");
    }
    @Test void f01Backfill() { assertTrue(ev(new A3FormalGate.DecisionRow("QD-1",1,D,D.atTime(17,0),E.atTime(8,0),"QR-1",1), goodS(), List.of(goodO())).reasons().contains("BACKFILL")); }
    @Test void f02NullAndAfterBoundary() {
        A3FormalGate.DecisionRow n = new A3FormalGate.DecisionRow("QD-1",0,D,null,E.atTime(8,0),"QR-1",1);
        assertEquals(List.of("DATA_CUTOFF_MISSING"), ev(n, goodS(), List.of(goodO())).reasons());
        A3FormalGate.DecisionRow a = new A3FormalGate.DecisionRow("QD-1",0,D,D.atTime(23,59,59,1),E.atTime(8,0),"QR-1",1);
        assertTrue(ev(a, goodS(), List.of(goodO())).reasons().contains("DATA_CUTOFF_AFTER_DECISION_DAY"));
    }
    @Test void f03AllReasonsNoNpe() {
        assertTrue(ev(goodD(), null, List.of()).reasons().contains("SNAPSHOT_MISSING"));
        assertTrue(ev(goodD(), new A3FormalGate.SnapshotRow("QD-1","BACKFILL",E.atTime(8,0)), List.of()).reasons().contains("SNAPSHOT_NOT_CREATE"));
        assertTrue(ev(goodD(), new A3FormalGate.SnapshotRow("QD-1","CREATE",null), List.of()).reasons().contains("SNAPSHOT_NOT_FROZEN"));
        assertTrue(ev(goodD(), new A3FormalGate.SnapshotRow("QD-1","CREATE",AS_OF_END.plusNanos(1_000_000)), List.of()).reasons().contains("SNAPSHOT_FROZEN_AFTER_ASOF"));
    }
    @Test void f04NullBoundaryAndCalendar() {
        A3FormalGate.DecisionRow n = new A3FormalGate.DecisionRow("QD-1",0,D,D.atTime(17,0),null,"QR-1",1);
        assertTrue(ev(n, goodS(), List.of()).reasons().contains("CONFIRMED_AT_MISSING"));
        A3FormalGate.DecisionRow late = new A3FormalGate.DecisionRow("QD-1",0,D,D.atTime(17,0),E.atTime(9,30,1),"QR-1",1);
        assertTrue(ev(late, goodS(), List.of()).reasons().contains("CONFIRMED_AFTER_EXECUTION_OPEN"));
        A3FormalGate.DecisionRow d2 = new A3FormalGate.DecisionRow("QD-1",0,D.minusDays(5),D.atTime(17,0),D.atTime(8,0),"QR-1",1);
        assertTrue(ev(d2, goodS(), List.of()).reasons().contains("CALENDAR_NOT_COVERED"));
    }
    @Test void f05OrderPolicyTypeTif() {
        A3FormalGate.OrderRow o = new A3FormalGate.OrderRow("ORD-1","QD-1","600000","BUY","LEGACY","LIMIT","GTC",D,E,E.atTime(8,5),"ACC-1");
        List<String> r = ev(goodD(), goodS(), List.of(o)).reasons();
        assertTrue(r.contains("ORDER_POLICY_NOT_NEXT_OPEN")); assertTrue(r.contains("ORDER_TYPE_NOT_MARKET")); assertTrue(r.contains("ORDER_TIF_NOT_DAY"));
    }
    @Test void f06NullSignalDateSkipsSubsequentNoNpe() {
        A3FormalGate.OrderRow o = new A3FormalGate.OrderRow("ORD-1","QD-1","600000","BUY","NEXT_OPEN","MARKET","DAY",null,E.minusDays(1),null,"ACC-1");
        List<String> r = ev(goodD(), goodS(), List.of(o)).reasons();
        assertEquals(List.of("ORDER_SIGNAL_DATE_MISSING"), r);
        A3FormalGate.OrderRow m = new A3FormalGate.OrderRow("ORD-1","QD-1","600000","SELL","NEXT_OPEN","MARKET","DAY",D,E.plusDays(1),E.atTime(8,5),"ACC-1");
        assertTrue(ev(goodD(), goodS(), List.of(m)).reasons().contains("ORDER_TRADE_DATE_MISMATCH"));
    }
    @Test void f07CreateTimeBoundaryAndNull() {
        A3FormalGate.OrderRow o = new A3FormalGate.OrderRow("ORD-1","QD-1","600000","BUY","NEXT_OPEN","MARKET","DAY",D,E,DEADLINE.plusSeconds(1),"ACC-1");
        assertTrue(ev(goodD(), goodS(), List.of(o)).reasons().contains("ORDER_CREATED_AFTER_EXECUTION_OPEN"));
        A3FormalGate.OrderRow n = new A3FormalGate.OrderRow("ORD-1","QD-1","600000","BUY","NEXT_OPEN","MARKET","DAY",D,E,null,"ACC-1");
        assertTrue(ev(goodD(), goodS(), List.of(n)).reasons().contains("ORDER_CREATED_AFTER_EXECUTION_OPEN"));
    }
    @Test void f08BuySignalDateMismatch() {
        A3FormalGate.OrderRow o = new A3FormalGate.OrderRow("ORD-1","QD-1","600000","BUY","NEXT_OPEN","MARKET","DAY",D.minusDays(1),E,DEADLINE.minusHours(1),"ACC-1");
        assertTrue(ev(goodD(), goodS(), List.of(o)).reasons().contains("BUY_SIGNAL_DATE_MISMATCH"));
    }
    @Test void preConfirmDoesNotRequireFrozenOrConfirmedAndChecksNullsAndDeadline() {
        A3FormalGate.DecisionRow unconfirmed = new A3FormalGate.DecisionRow("QD-1",0,D,D.atTime(17,0),null,"QR-1",1);
        A3FormalGate.SnapshotRow unfrozen = new A3FormalGate.SnapshotRow("QD-1","CREATE",null);
        assertTrue(A3FormalGate.preConfirm(unconfirmed, unfrozen, E.atTime(8,0), DEADLINE).eligible());
        assertTrue(A3FormalGate.preConfirm(unconfirmed, unfrozen, DEADLINE.plusSeconds(1), DEADLINE).reasons().contains("FORMAL_WINDOW_CLOSED"));
        assertTrue(A3FormalGate.preConfirm(new A3FormalGate.DecisionRow("QD-1",0,D,null,null,"QR-1",1), unfrozen, E.atTime(8,0), DEADLINE).reasons().contains("DATA_CUTOFF_MISSING"));
        assertTrue(A3FormalGate.preConfirm(unconfirmed, null, E.atTime(8,0), DEADLINE).reasons().contains("SNAPSHOT_MISSING"));
    }
    @Test void noGateDependencyOnMutableClockOrCurrentStatus() {
        // 同一个输入 + 相同 asOfEnd 始终得到同一有序去重 reasons
        A3FormalGate.DecisionRow d = new A3FormalGate.DecisionRow("QD-1",1,D,null,E.atTime(10,0),"QR-1",1);
        List<String> r1 = ev(d, null, List.of(new A3FormalGate.OrderRow("ORD-1","QD-1","600000","BUY","LEGACY","LIMIT","DAY",null,E,null,"ACC-1"))).reasons();
        List<String> r2 = ev(d, null, List.of(new A3FormalGate.OrderRow("ORD-1","QD-1","600000","BUY","LEGACY","LIMIT","DAY",null,E,null,"ACC-1"))).reasons();
        assertEquals(r1, r2); assertEquals(r1.size(), new java.util.LinkedHashSet<>(r1).size());
    }
}
