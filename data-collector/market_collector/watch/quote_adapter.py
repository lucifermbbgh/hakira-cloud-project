"""Eastmoney push2 single-symbol quote adapter (the only quote source in v1).

Pure parsing/validation lives here; no DB writes and no network unless the
default HTTP getter is called. HTTP is injectable for unit tests.
"""
from __future__ import annotations

import json
from dataclasses import dataclass
from datetime import datetime, timedelta
from decimal import Decimal, InvalidOperation
from typing import Any, Callable, Protocol

from .envelope import canon_dec, iso_cst
from .http import HttpTimeoutError, http_get as default_http_get
from .session import CST, OPEN, to_cst

SOURCE = "EASTMONEY_PUSH2"
QUOTE_URL = "https://push2.eastmoney.com/api/qt/stock/get"

TENCENT_QUOTE_URL = "https://qt.gtimg.cn/q="
TENCENT_SOURCE = "TENCENT_QT"
USER_AGENT = "hakira-cloud-project/PHASE3-04-POC (internal)"
QUOTE_FIELDS = "f43,f44,f45,f46,f47,f48,f50,f51,f52,f57,f58,f60,f86,f169,f170,f168,f124"
FUTURE_TOLERANCE_SECONDS = 60
STALE_REASON_OLD = "QUOTE_TIME_OLD"
STALE_REASON_PREV_DAY = "PREV_TRADING_DAY"


class QuoteFetchError(Exception):
    """Typed quote failure carrying the design error code."""

    def __init__(self, code: str, message: str = ""):
        super().__init__(message or code)
        self.code = code
        self.message = message or code


@dataclass
class QuoteRaw:
    code: str
    market: str
    price: str | None
    prev_close: str | None
    change_pct: str | None
    high: str | None
    low: str | None
    volume: int | None
    amount: str | None
    limit_up: str | None
    limit_down: str | None
    halted: None
    quote_time: datetime
    fetched_at: datetime
    trade_date: str
    stale: bool
    stale_reason: str | None
    is_poc: bool = True
    source: str = SOURCE
    volume_unit: str = "LOT"

    def to_data(self) -> dict:
        """Canonical MARKET.QUOTE_SNAPSHOT data payload (all fields, no guessing)."""
        return {
            "code": self.code,
            "market": self.market,
            "price": self.price,
            "prevClose": self.prev_close,
            "changePct": self.change_pct,
            "volume": self.volume,
            "volumeUnit": self.volume_unit,
            "amount": self.amount,
            "high": self.high,
            "low": self.low,
            "limitUp": self.limit_up,
            "limitDown": self.limit_down,
            "halted": None,
            "quoteTime": iso_cst(self.quote_time),
            "fetchedAt": iso_cst(self.fetched_at),
            "tradeDate": self.trade_date,
            "stale": self.stale,
            "staleReason": self.stale_reason,
            "isPoc": self.is_poc,
            "source": self.source,
        }


class QuoteSourceAdapter(Protocol):
    """Reserved quote source interface: v1 only implements EASTMONEY_PUSH2 (no silent fallback)."""

    source: str

    def fetch_quote(self, code: str, market: str, *, phase: str,
                    stale_after_seconds: float = 300, timeout_seconds: float = 10.0,
                    http_get: Callable | None = None,
                    now_fn: Callable[[], datetime] | None = None) -> "QuoteRaw": ...


def secid_for(market: str, code: str) -> str:

    """market_instrument.market decides the push2 prefix; never guess from the code."""
    mkt = str(market or "").strip().upper()
    if mkt == "SSE":
        return f"1.{code}"
    if mkt == "SZSE":
        return f"0.{code}"
    raise QuoteFetchError("MARKET_UNSUPPORTED", f"unsupported market {market!r} for {code}")


def build_params(secid: str) -> dict:
    return {"secid": secid, "fltt": "2", "invt": "2", "fields": QUOTE_FIELDS}


def _request_headers() -> dict:
    return {"User-Agent": USER_AGENT, "Accept": "application/json"}


def parse_quote_epoch(value: Any) -> datetime | None:
    """Parse f86: epoch seconds normally, milliseconds when the magnitude says so."""
    if value is None or isinstance(value, bool):
        return None
    try:
        if isinstance(value, str):
            text = value.strip()
            if not text or text == "-":
                return None
            num = Decimal(text)
        elif isinstance(value, (int, float, Decimal)):
            num = Decimal(str(value))
        else:
            return None
    except InvalidOperation:
        return None
    if not num.is_finite() or num <= 0:
        return None
    # > 10^12 is milliseconds; otherwise seconds. Normalise to epoch milliseconds.
    ms_value = num if num > Decimal(10) ** 12 else num * Decimal(1000)
    total_ms = int(ms_value.to_integral_value())
    seconds, millis = divmod(total_ms, 1000)
    try:
        return datetime.fromtimestamp(seconds, tz=CST) + timedelta(milliseconds=millis)
    except (OverflowError, OSError, ValueError):
        return None


def _positive_dec(value: Any) -> str | None:
    dec = canon_dec(value)
    if dec is None:
        return None
    try:
        if Decimal(dec) <= 0:
            return None
    except InvalidOperation:
        return None
    return dec


def _volume_or_none(value: Any) -> int | None:
    if value is None or isinstance(value, bool):
        return None
    if isinstance(value, str):
        text = value.strip()
        if not text or text == "-":
            return None
        try:
            dec = Decimal(text)
        except InvalidOperation:
            return None
    elif isinstance(value, (int, float, Decimal)):
        if isinstance(value, float) and (value != value or value in (float("inf"), float("-inf"))):
            return None
        dec = Decimal(str(value))
    else:
        return None
    if not dec.is_finite() or dec < 0:
        return None
    return int(dec)


def compute_stale(quote_time: datetime, fetched_at: datetime, phase: str,
                  stale_after_seconds: float) -> tuple[bool, str | None]:
    """Staleness decided at fetch time using the round's session phase once."""
    qt = to_cst(quote_time)
    ft = to_cst(fetched_at)
    if phase != OPEN:
        return False, None
    if qt.date() != ft.date():
        return True, STALE_REASON_PREV_DAY
    if (ft - qt).total_seconds() > stale_after_seconds:
        return True, STALE_REASON_OLD
    return False, None


def parse_quote_payload(payload: Any, *, code: str, market: str, fetched_at: datetime,
                        phase: str, stale_after_seconds: float = 300) -> QuoteRaw:
    """Validate one push2 response and map it to QuoteRaw (or raise QuoteFetchError)."""
    if not isinstance(payload, dict):
        raise QuoteFetchError("PARSE_ERROR", "quote payload is not a JSON object")
    rc = payload.get("rc")
    if rc is not None and str(rc).strip() not in ("0", "0.0"):
        raise QuoteFetchError("NO_DATA", f"push2 rc={rc}")
    data = payload.get("data")
    if data is None or (isinstance(data, (dict, list, str)) and len(data) == 0):
        raise QuoteFetchError("RATE_LIMITED", "empty push2 data (rate-limit hint)")
    if not isinstance(data, dict):
        raise QuoteFetchError("PARSE_ERROR", "push2 data is not an object")
    f57 = data.get("f57")
    if f57 is None or str(f57).strip() != str(code):
        raise QuoteFetchError("CODE_MISMATCH", f"f57={f57!r} expected {code!r}")
    quote_time = parse_quote_epoch(data.get("f86"))
    if quote_time is None:
        raise QuoteFetchError("QUOTE_TIME_MISSING", "f86 missing/invalid; not publishing")
    ft = to_cst(fetched_at)
    if quote_time > ft + timedelta(seconds=FUTURE_TOLERANCE_SECONDS):
        raise QuoteFetchError("QUOTE_TIME_FUTURE", "quoteTime is more than 60s ahead of fetchedAt")
    stale, reason = compute_stale(quote_time, ft, phase, stale_after_seconds)
    mkt = str(market or "").strip().upper()
    trade_date = quote_time.astimezone(CST).date().isoformat()
    return QuoteRaw(
        code=str(code),
        market=mkt,
        price=_positive_dec(data.get("f43")),
        prev_close=_positive_dec(data.get("f60")),
        change_pct=canon_dec(data.get("f170")),
        high=_positive_dec(data.get("f44")),
        low=_positive_dec(data.get("f45")),
        volume=_volume_or_none(data.get("f47")),
        amount=canon_dec(data.get("f48")),
        limit_up=_positive_dec(data.get("f51")),
        limit_down=_positive_dec(data.get("f52")),
        halted=None,
        quote_time=quote_time,
        fetched_at=ft,
        trade_date=trade_date,
        stale=stale,
        stale_reason=reason,
    )


def _classify_http_exception(exc: Exception) -> QuoteFetchError:
    if isinstance(exc, QuoteFetchError):
        return exc
    if isinstance(exc, (HttpTimeoutError, TimeoutError)):
        return QuoteFetchError("HTTP_TIMEOUT", str(exc))
    return QuoteFetchError("HTTP_ERROR", str(exc))


def fetch_quote_json(code: str, market: str, *, timeout_seconds: float = 10.0,
                     http_get: Callable | None = None) -> dict:
    """Issue one GET and return the decoded payload; errors are QuoteFetchError."""
    params = build_params(secid_for(market, code))
    getter = http_get or default_http_get
    try:
        status, body = getter(
            QUOTE_URL, params=params, headers=_request_headers(), timeout=timeout_seconds,
        )
    except Exception as exc:  # noqa: BLE001 - classified below
        raise _classify_http_exception(exc) from exc
    if status == 429:
        raise QuoteFetchError("RATE_LIMITED", "HTTP 429")
    if status != 200:
        raise QuoteFetchError(f"HTTP_{status}", f"HTTP {status}")
    try:
        text = body.decode("utf-8") if isinstance(body, (bytes, bytearray)) else str(body)
        payload = json.loads(text)
    except Exception as exc:  # noqa: BLE001
        raise QuoteFetchError("PARSE_ERROR", f"not valid JSON: {exc}") from exc
    if not isinstance(payload, dict):
        raise QuoteFetchError("PARSE_ERROR", "quote payload is not a JSON object")
    return payload



def tencent_symbol(market: str, code: str) -> str:
    mkt = str(market or "").strip().upper()
    if mkt == "SSE":
        return "sh" + str(code)
    if mkt == "SZSE":
        return "sz" + str(code)
    raise QuoteFetchError("MARKET_UNSUPPORTED", f"unsupported market {market!r} for {code}")


def fetch_tencent_quote_text(code: str, market: str, *, timeout_seconds: float = 10.0,
                             http_get: Callable | None = None) -> str:
    """Public Tencent quote POC; used only when the primary Eastmoney fetch fails."""
    sym = tencent_symbol(market, code)
    getter = http_get or default_http_get
    try:
        status, body = getter(
            TENCENT_QUOTE_URL + sym, params=None,
            headers={"User-Agent": USER_AGENT, "Accept": "*/*"}, timeout=timeout_seconds,
        )
    except Exception as exc:  # noqa: BLE001 - classified below
        raise _classify_http_exception(exc) from exc
    if status == 429:
        raise QuoteFetchError("RATE_LIMITED", "TENCENT HTTP 429")
    if status != 200:
        raise QuoteFetchError(f"HTTP_{status}", f"TENCENT HTTP {status}")
    try:
        return body.decode("gbk") if isinstance(body, (bytes, bytearray)) else str(body)
    except Exception as exc:  # noqa: BLE001
        raise QuoteFetchError("PARSE_ERROR", f"Tencent decode: {exc}") from exc


def parse_tencent_quote_text(text: str, *, code: str, market: str, fetched_at: datetime,
                             phase: str, stale_after_seconds: float = 300) -> QuoteRaw:
    """Parse the public Tencent qt.gtimg.cn quote string into the canonical QuoteRaw."""
    sym = tencent_symbol(market, code)
    prefix = 'v_' + sym + '="'
    start = text.find(prefix)
    if start < 0:
        raise QuoteFetchError("PARSE_ERROR", "Tencent quote record missing")
    end = text.find('"', start + len(prefix))
    if end < 0:
        raise QuoteFetchError("PARSE_ERROR", "Tencent quote record not closed")
    fields = text[start + len(prefix):end].split("~")
    if len(fields) < 49 or fields[2] != str(code):
        raise QuoteFetchError("CODE_MISMATCH", f"Tencent code={fields[2] if len(fields) > 2 else None!r}")
    try:
        quote_time = datetime.strptime(fields[30].strip(), "%Y%m%d%H%M%S").replace(tzinfo=CST)
    except (ValueError, IndexError):
        raise QuoteFetchError("QUOTE_TIME_MISSING", "Tencent quote time missing/invalid")
    ft = to_cst(fetched_at)
    if quote_time > ft + timedelta(seconds=FUTURE_TOLERANCE_SECONDS):
        raise QuoteFetchError("QUOTE_TIME_FUTURE", "quoteTime is more than 60s ahead of fetchedAt")
    stale, reason = compute_stale(quote_time, ft, phase, stale_after_seconds)
    amount = None
    if fields[37] not in ("", "-"):
        raw_amount = canon_dec(fields[37])
        if raw_amount is not None:
            amount = str(Decimal(raw_amount) * 10000)
    return QuoteRaw(
        code=str(code), market=str(market or "").strip().upper(),
        price=_positive_dec(fields[3]), prev_close=_positive_dec(fields[4]),
        change_pct=canon_dec(fields[32]), high=_positive_dec(fields[33]),
        low=_positive_dec(fields[34]), volume=_volume_or_none(fields[6]), amount=amount,
        limit_up=_positive_dec(fields[47]), limit_down=_positive_dec(fields[48]),
        halted=None, quote_time=quote_time, fetched_at=ft,
        trade_date=quote_time.astimezone(CST).date().isoformat(),
        stale=stale, stale_reason=reason, is_poc=True, source=TENCENT_SOURCE, volume_unit="LOT",
    )


def fetch_quote(code: str, market: str, *, phase: str, stale_after_seconds: float = 300,
                timeout_seconds: float = 10.0, http_get: Callable | None = None,
                now_fn: Callable[[], datetime] | None = None) -> QuoteRaw:
    """Fetch one quote; primary Eastmoney, then public Tencent POC on failure."""
    primary_code = "UNKNOWN"
    try:
        payload = fetch_quote_json(code, market, timeout_seconds=timeout_seconds, http_get=http_get)
        fetched_at = (now_fn or (lambda: datetime.now(CST)))()
        return parse_quote_payload(
            payload, code=code, market=market, fetched_at=fetched_at, phase=phase,
            stale_after_seconds=stale_after_seconds,
        )
    except QuoteFetchError as primary:
        primary_code = primary.code
        if primary_code == "MARKET_UNSUPPORTED":
            raise
    try:
        text = fetch_tencent_quote_text(code, market, timeout_seconds=timeout_seconds, http_get=http_get)
        fetched_at = (now_fn or (lambda: datetime.now(CST)))()
        return parse_tencent_quote_text(
            text, code=code, market=market, fetched_at=fetched_at, phase=phase,
            stale_after_seconds=stale_after_seconds,
        )
    except QuoteFetchError as fallback_error:
        raise QuoteFetchError(
            fallback_error.code,
            f"eastmoney={primary_code}; tencent={fallback_error.code}: {fallback_error.message}",
        ) from fallback_error
