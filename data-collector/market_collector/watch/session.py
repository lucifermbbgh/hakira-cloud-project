"""Asia/Shanghai market session phase from ``market_calendar`` (read-only).

Rules (PHASE3-04 detailed design 3.2):
- market_calendar only stores open days (is_open=1).
- today > max(trade_date) or no calendar rows -> UNKNOWN (calendarCovered=false).
- today <= max(trade_date) without an open row -> NON_TRADING_DAY.
- open day: <09:30 PRE_OPEN, [09:30,11:30) OPEN, [11:30,13:00) BREAK,
  [13:00,15:00) OPEN, >=15:00 AFTER_CLOSE.
"""
from __future__ import annotations

from dataclasses import dataclass
from datetime import date, datetime, time
from typing import Any
from zoneinfo import ZoneInfo

CST = ZoneInfo("Asia/Shanghai")

UNKNOWN = "UNKNOWN"
NON_TRADING_DAY = "NON_TRADING_DAY"
PRE_OPEN = "PRE_OPEN"
OPEN = "OPEN"
BREAK = "BREAK"
AFTER_CLOSE = "AFTER_CLOSE"

_OPEN_MORNING_START = time(9, 30)
_OPEN_MORNING_END = time(11, 30)
_OPEN_AFTERNOON_START = time(13, 0)
_OPEN_AFTERNOON_END = time(15, 0)


@dataclass(frozen=True)
class CalendarState:
    """Result of evaluating the exchange calendar at one instant."""

    phase: str
    calendar_covered: bool
    trading_day: bool
    at: datetime
    max_trade_date: date | None = None
    has_open_row: bool = False

    def as_dict(self) -> dict[str, Any]:
        return {
            "sessionPhase": self.phase,
            "calendarCovered": self.calendar_covered,
            "tradingDay": self.trading_day,
        }


def to_cst(at: datetime) -> datetime:
    """Return an aware Asia/Shanghai datetime; naive inputs are treated as CST."""
    if at.tzinfo is None:
        return at.replace(tzinfo=CST)
    return at.astimezone(CST)


def _as_date(value: Any) -> date | None:
    if value is None:
        return None
    if isinstance(value, datetime):
        return value.date()
    if isinstance(value, date):
        return value
    try:
        return date.fromisoformat(str(value)[:10])
    except (TypeError, ValueError):
        return None


def _row_get(row: Any, key: str, index: int = 0) -> Any:
    if row is None:
        return None
    if isinstance(row, dict):
        return row.get(key)
    try:
        return row[index]
    except (IndexError, KeyError, TypeError):
        return None


def phase_for_time(t: time) -> str:
    """Session phase for an open trading day at Shanghai wall-clock time ``t``."""
    if t.tzinfo is not None:
        t = t.timetz().replace(tzinfo=None)
    if t < _OPEN_MORNING_START:
        return PRE_OPEN
    if t < _OPEN_MORNING_END:
        return OPEN
    if t < _OPEN_AFTERNOON_START:
        return BREAK
    if t < _OPEN_AFTERNOON_END:
        return OPEN
    return AFTER_CLOSE


def calendar_state(conn, at: datetime) -> CalendarState:
    """Read market_calendar (read-only) and return a CalendarState at ``at``."""
    at_cst = to_cst(at)
    today = at_cst.date()
    with conn.cursor() as cur:
        cur.execute("SELECT MAX(trade_date) AS max_trade_date FROM market_calendar")
        row = cur.fetchone()
        maxd = _as_date(_row_get(row, "max_trade_date", 0))
        if maxd is None or today > maxd:
            return CalendarState(UNKNOWN, False, False, at_cst, maxd)
        cur.execute(
            "SELECT is_open FROM market_calendar WHERE trade_date=%s",
            (today,),
        )
        open_row = cur.fetchone()
    is_open = bool(_row_get(open_row, "is_open", 0)) if open_row is not None else False
    if not is_open:
        return CalendarState(NON_TRADING_DAY, True, False, at_cst, maxd)
    return CalendarState(phase_for_time(at_cst.time()), True, True, at_cst, maxd, True)


def session_phase(conn, at: datetime) -> str:
    """Convenience wrapper returning only the session phase string."""
    return calendar_state(conn, at).phase


def in_window(t: time, start: time, end: time) -> bool:
    """Inclusive time window; supports an overnight window when start > end."""
    if t.tzinfo is not None:
        t = t.replace(tzinfo=None)
    if start.tzinfo is not None:
        start = start.replace(tzinfo=None)
    if end.tzinfo is not None:
        end = end.replace(tzinfo=None)
    if start <= end:
        return start <= t <= end
    return t >= start or t <= end
