import unittest
from datetime import date, datetime, time, timedelta, timezone

from market_collector.watch.session import (
    AFTER_CLOSE,
    BREAK,
    CST,
    NON_TRADING_DAY,
    OPEN,
    PRE_OPEN,
    UNKNOWN,
    calendar_state,
    in_window,
    phase_for_time,
    session_phase,
)
from tests.watch_fakes import ScriptedConnection


def calendar_conn(max_date, open_days=()):
    open_days = set(open_days)
    def handler(sql, params):
        if "MAX(trade_date)" in sql:
            return [] if max_date is None else [{"max_trade_date": max_date}]
        if "SELECT is_open" in sql:
            day = params[0]
            return [{"is_open": 1}] if day in open_days else []
        raise AssertionError("unexpected SQL: " + sql)
    return ScriptedConnection(handler=handler)


class SessionTest(unittest.TestCase):
    def test_no_calendar_rows_is_unknown(self):
        conn = calendar_conn(None)
        state = calendar_state(conn, datetime(2026, 12, 25, 10, 0, tzinfo=CST))
        self.assertEqual(state.phase, UNKNOWN)
        self.assertFalse(state.calendar_covered)
        self.assertFalse(state.trading_day)

    def test_today_after_calendar_max_is_unknown_not_guessed(self):
        conn = calendar_conn(date(2026, 12, 31), [date(2026, 12, 31)])
        state = calendar_state(conn, datetime(2027, 1, 4, 10, 0, tzinfo=CST))
        self.assertEqual(state.phase, UNKNOWN)
        self.assertFalse(state.calendar_covered)
        self.assertFalse(state.trading_day)

    def test_missing_day_within_covered_range_is_non_trading_day(self):
        # market_calendar stores open days only: Saturday missing -> NON_TRADING_DAY
        conn = calendar_conn(date(2026, 12, 31), [date(2026, 12, 25)])
        state = calendar_state(conn, datetime(2026, 12, 26, 10, 0, tzinfo=CST))
        self.assertEqual(state.phase, NON_TRADING_DAY)
        self.assertTrue(state.calendar_covered)
        self.assertFalse(state.trading_day)

    def test_is_open_zero_row_is_non_trading(self):
        maxd = date(2026, 12, 31)
        conn = ScriptedConnection(results=[[{"max_trade_date": maxd}], [{"is_open": 0}]])
        state = calendar_state(conn, datetime(2026, 12, 25, 10, 0, tzinfo=CST))
        self.assertEqual(state.phase, NON_TRADING_DAY)

    def test_phase_boundaries_on_open_day(self):
        day = date(2026, 12, 25)
        conn = calendar_conn(date(2026, 12, 31), [day])
        cases = [
            (time(0, 0), PRE_OPEN),
            (time(9, 29, 59), PRE_OPEN),
            (time(9, 30), OPEN),
            (time(11, 29, 59), OPEN),
            (time(11, 30), BREAK),
            (time(12, 59, 59), BREAK),
            (time(13, 0), OPEN),
            (time(14, 59, 59), OPEN),
            (time(15, 0), AFTER_CLOSE),
            (time(23, 59, 59), AFTER_CLOSE),
        ]
        for clock, expected in cases:
            with self.subTest(clock=clock):
                at = datetime.combine(day, clock, tzinfo=CST)
                self.assertEqual(session_phase(conn, at), expected)
                self.assertEqual(phase_for_time(clock), expected)

    def test_utc_input_is_converted_to_shanghai(self):
        day = date(2026, 12, 25)
        conn = calendar_conn(date(2026, 12, 31), [day])
        # 01:30 UTC == 09:30 Asia/Shanghai -> OPEN
        at_utc = datetime(2026, 12, 25, 1, 30, tzinfo=timezone.utc)
        self.assertEqual(session_phase(conn, at_utc), OPEN)
        # 16:30 UTC (previous day) == 00:30 CST -> PRE_OPEN on the 25th
        at_utc2 = datetime(2026, 12, 24, 16, 30, tzinfo=timezone.utc)
        self.assertEqual(session_phase(conn, at_utc2), PRE_OPEN)

    def test_naive_input_is_treated_as_shanghai(self):
        day = date(2026, 12, 25)
        conn = calendar_conn(date(2026, 12, 31), [day])
        self.assertEqual(session_phase(conn, datetime(2026, 12, 25, 9, 30)), OPEN)

    def test_in_window_inclusive_and_overnight(self):
        self.assertTrue(in_window(time(7, 0), time(7, 0), time(23, 30)))
        self.assertTrue(in_window(time(23, 30), time(7, 0), time(23, 30)))
        self.assertFalse(in_window(time(23, 30, 1), time(7, 0), time(23, 30)))
        self.assertFalse(in_window(time(6, 59, 59), time(7, 0), time(23, 30)))
        self.assertTrue(in_window(time(12, 0), time(7, 0), time(23, 30)))
        self.assertTrue(in_window(time(23, 0), time(22, 0), time(6, 0)))
        self.assertFalse(in_window(time(12, 0), time(22, 0), time(6, 0)))


if __name__ == "__main__":
    unittest.main()
