package com.hakira.ledger.spark.b3;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class B3CalendarGuardTest {
    private static final LocalDate T = LocalDate.of(2026, 12, 25);
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 27);

    @Test
    void openRowContinues() {
        B3CalendarGuard.Result r = B3CalendarGuard.evaluate(T, TODAY, new B3CalendarGuard.Snapshot(10, T, 1));
        assertTrue(r.isOpen());
    }

    @Test
    void closedRowSkips() {
        B3CalendarGuard.Result r = B3CalendarGuard.evaluate(T, TODAY, new B3CalendarGuard.Snapshot(10, T, 0));
        assertTrue(r.isSkipped()); assertEquals(B3Constants.ERROR_NON_TRADING_DAY, r.errorCode());
    }

    @Test
    void missingRowInsideCoverageIsNonTradingDay() {
        B3CalendarGuard.Result r = B3CalendarGuard.evaluate(T, TODAY, new B3CalendarGuard.Snapshot(10, T, null));
        assertTrue(r.isSkipped()); assertEquals(B3Constants.ERROR_NON_TRADING_DAY, r.errorCode());
    }

    @Test
    void noCoverageRowsIsFailureNotSkip() {
        B3CalendarGuard.Result r = B3CalendarGuard.evaluate(T, TODAY, new B3CalendarGuard.Snapshot(0, null, null));
        assertTrue(r.isFailed()); assertEquals(B3Constants.ERROR_CALENDAR_NOT_COVERED, r.errorCode());
    }

    @Test
    void beyondMaxTradeDateIsFailure() {
        LocalDate max = LocalDate.of(2026, 12, 20);
        B3CalendarGuard.Result r = B3CalendarGuard.evaluate(T, TODAY, new B3CalendarGuard.Snapshot(10, max, null));
        assertTrue(r.isFailed()); assertEquals(B3Constants.ERROR_CALENDAR_NOT_COVERED, r.errorCode());
    }

    @Test
    void futureDateIsFailureBeforeCalendar() {
        LocalDate today = LocalDate.of(2026, 12, 24);
        B3CalendarGuard.Result r = B3CalendarGuard.evaluate(T, today, new B3CalendarGuard.Snapshot(10, T, 1));
        assertTrue(r.isFailed()); assertEquals(B3Constants.ERROR_TRADE_DATE_IN_FUTURE, r.errorCode());
        assertFalse(r.isOpen());
    }
}
