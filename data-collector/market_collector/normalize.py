from datetime import datetime
from decimal import Decimal, ROUND_HALF_UP
from typing import Any, Iterable


def _dec(value) -> Decimal | None:
    if value is None:
        return None
    try:
        d = Decimal(str(value))
    except Exception:
        return None
    if not d.is_finite():
        return None
    return d


def normalize_calendar(raw_dates: Iterable[str]) -> list[dict]:
    days = sorted({str(d)[:10] for d in raw_dates})
    return [
        {
            "trade_date": day,
            "prev_trade_date": days[i - 1] if i > 0 else None,
            "next_trade_date": days[i + 1] if i + 1 < len(days) else None,
        }
        for i, day in enumerate(days)
    ]


def infer_market(code: str, asset_type: str = "STOCK") -> str:
    if code.startswith(("6", "5")):
        return "SSE"
    if code.startswith(("0", "1", "3")):
        return "SZSE"
    return "UNKNOWN"


def infer_board(code: str, asset_type: str) -> str:
    if asset_type == "ETF":
        return "ETF"
    if code.startswith("688") or code.startswith("689"):
        return "科创板"
    if code.startswith("300") or code.startswith("301"):
        return "创业板"
    return "主板"


def price_limit_for(code: str, name: str, asset_type: str) -> Decimal:
    """涨跌幅限制（百分比）。

    A 股：主板 10%、创业板/科创板 20%、主板 ST 5%；
    ETF：统一按 10%（跨境/商品/双创等特殊 ETF 的 20% 限制未做区分，限状态字段仅作辅助）。
    """
    if asset_type == "ETF":
        return Decimal("10.00")
    if code.startswith(("688", "689", "300", "301")):
        return Decimal("20.00")
    if "ST" in (name or "").upper():
        return Decimal("5.00")
    return Decimal("10.00")


def tick_size_for(asset_type: str) -> Decimal:
    return Decimal("0.001") if asset_type == "ETF" else Decimal("0.01")


def normalize_instruments(raw: Iterable[dict[str, Any]]) -> list[dict]:
    by_code: dict[str, dict] = {}
    for item in raw:
        code = str(item.get("code", "")).strip().zfill(6)
        name = str(item.get("name", "")).strip()
        if len(code) != 6 or not code.isdigit() or not name:
            continue
        asset_type = str(item.get("asset_type", "STOCK")).upper()
        if asset_type not in ("STOCK", "ETF"):
            asset_type = "STOCK"
        market = infer_market(code, asset_type)
        if market == "UNKNOWN":
            continue
        by_code[code] = {
            "code": code,
            "name": name,
            "market": market,
            "board": infer_board(code, asset_type),
            "asset_type": asset_type,
            "lot_size": 100,
            "tick_size": tick_size_for(asset_type),
            "price_limit_pct": price_limit_for(code, name, asset_type),
            "t_plus": 1,
            "status": "ACTIVE",
        }
    return sorted(by_code.values(), key=lambda x: x["code"])


# ============================================================
# 分钟线标准化
# ============================================================

def normalize_minute_rows(raw_rows: Iterable[dict], interval_min: int) -> dict:
    """分钟线源行 → 规范行。

    raw 行：bar_time='YYYY-MM-DD HH:MM:SS'（新浪 day 列）、OHLC、volume(股)、amount(元)。
    返回 {"rows": [...按 trade_date/bar_time 升序], "invalid_rows": n, "duplicate_bars": n}。
    """
    by_key: dict[tuple, dict] = {}
    invalid = 0
    dup = 0
    for r in raw_rows:
        bt = str(r.get("bar_time") or r.get("day") or "").strip()
        try:
            dt = datetime.strptime(bt[:19], "%Y-%m-%d %H:%M:%S")
        except ValueError:
            invalid += 1
            continue
        o = _num(r.get("open")); h = _num(r.get("high"))
        l = _num(r.get("low")); c = _num(r.get("close"))
        if None in (o, h, l, c):
            invalid += 1
            continue
        vol = _num(r.get("volume"))
        amt = _num(r.get("amount"))
        trade_date = dt.date().isoformat()
        bar_time = dt.strftime("%H:%M:%S")
        key = (trade_date, bar_time)
        if key in by_key:
            dup += 1
        by_key[key] = {
            "trade_date": trade_date,
            "bar_time": bar_time,
            "interval_min": int(interval_min),
            "open": _round(o, 4), "high": _round(h, 4),
            "low": _round(l, 4), "close": _round(c, 4),
            "volume": int(round(vol)) if vol is not None else 0,
            "amount": _round(amt, 2) if amt is not None else None,
        }
    rows = sorted(by_key.values(), key=lambda x: (x["trade_date"], x["bar_time"]))
    return {"rows": rows, "invalid_rows": invalid, "duplicate_bars": dup}


# ============================================================
# 日线标准化 / 复权上下文
# ============================================================

def _num(value) -> float | None:
    if value is None:
        return None
    try:
        f = float(value)
    except (TypeError, ValueError):
        return None
    if f != f:  # NaN
        return None
    return f


def _round(value, places: int) -> float | None:
    if value is None:
        return None
    q = Decimal(1).scaleb(-places)
    return float(Decimal(str(value)).quantize(q, rounding=ROUND_HALF_UP))


def normalize_daily_rows(raw_rows: Iterable[dict]) -> dict:
    """源标准行 → 规范日线。

    返回 {"rows": [...], "duplicate_dates": n, "invalid_rows": n}；
    rows 按 trade_date 升序，每个日期保留最后一条。
    """
    by_date: dict[str, dict] = {}
    invalid = 0
    dup = 0
    suspended = 0
    for r in raw_rows:
        d = str(r.get("date", ""))[:10]
        if len(d) != 10:
            invalid += 1
            continue
        try:
            datetime.strptime(d, "%Y-%m-%d")
        except ValueError:
            invalid += 1
            continue
        o = _num(r.get("open")); h = _num(r.get("high"))
        l = _num(r.get("low")); c = _num(r.get("close"))
        if None in (o, h, l, c):
            invalid += 1
            continue
        vol = _num(r.get("volume"))
        amt = _num(r.get("amount"))
        tr = _num(r.get("turnover_rate"))
        # 新浪对个别停牌日会返回 OHLC 全 0、成交量为 0 的占位行：按无交易处理并剔除
        if vol is not None and vol == 0 and o == 0 and h == 0 and l == 0:
            suspended += 1
            continue
        if d in by_date:
            dup += 1
        by_date[d] = {
            "trade_date": d,
            "open": _round(o, 4), "high": _round(h, 4),
            "low": _round(l, 4), "close": _round(c, 4),
            "volume": int(round(vol)) if vol is not None else 0,
            "amount": _round(amt, 2) if amt is not None else None,
            "turnover_rate": _round(tr, 6) if tr is not None else None,
        }
    return {
        "rows": sorted(by_date.values(), key=lambda x: x["trade_date"]),
        "duplicate_dates": dup,
        "invalid_rows": invalid,
        "suspended_rows": suspended,
    }


def _round_price(value: Decimal, places: int) -> Decimal:
    return value.quantize(Decimal(1).scaleb(-places), rounding=ROUND_HALF_UP)


def apply_daily_context(rows: list[dict], factor_events: list[dict],
                        asset_type: str, price_limit_pct, tick_size) -> list[dict]:
    """为日线补充 pre_close / pct_change / trade_status。

    - 常规日：pre_close = 上一交易日未复权收盘；
    - 除权除息日：股票按复权因子折算除权参考价 prev * f_prev / f_t；
      ETF 按累计分红差值折算 prev - (u_t - u_prev)；
    - 涨停/跌停：按 round_half_up(pre_close * (1 ± limit)) 与收盘价比较（精确到最小价位）。
    factor_events: [{"trade_date","factor","cum_dividend"}] 升序（来自新浪 hfq.js）。
    """
    events = [e for e in (factor_events or []) if e.get("trade_date")]
    events.sort(key=lambda e: e["trade_date"])
    event_by_date = {e["trade_date"]: e for e in events}
    is_etf = asset_type == "ETF"
    places = 3 if is_etf else 2
    limit = Decimal(str(price_limit_pct if price_limit_pct is not None else 10))

    def effective(idx: int, key: str):
        """events[0..idx] 中最后一个非空值；无则 None。"""
        for j in range(idx, -1, -1):
            v = events[j].get(key)
            if v is not None:
                return v
        return None

    out = []
    prev_close = None
    cursor = -1
    for row in rows:
        d = row["trade_date"]
        while cursor + 1 < len(events) and events[cursor + 1]["trade_date"] <= d:
            cursor += 1
        ev_index = cursor
        on_event = d in event_by_date
        event_idx = None
        if on_event:
            # 事件在 events 中的位置
            event_idx = next(i for i, e in enumerate(events) if e["trade_date"] == d)

        pre_close = prev_close
        if prev_close is not None and on_event:
            if is_etf:
                u_t = effective(event_idx, "cum_dividend")
                u_prev = effective(event_idx - 1, "cum_dividend")
                if u_t is not None:
                    diff = Decimal(str(u_t)) - Decimal(str(u_prev if u_prev is not None else 0))
                    pre_close = float(Decimal(str(prev_close)) - diff)
            else:
                f_t = effective(event_idx, "factor")
                f_prev = effective(event_idx - 1, "factor")
                if f_t is not None and f_prev is not None and f_t != 0:
                    pre_close = float(Decimal(str(prev_close)) * Decimal(str(f_prev)) / Decimal(str(f_t)))

        pct = None
        status = "NORMAL"
        if pre_close is not None and pre_close > 0:
            pc = Decimal(str(pre_close))
            close = Decimal(str(row["close"]))
            pct = float(((close / pc) - 1) * 100)
            up = _round_price(pc * (Decimal(1) + limit / Decimal(100)), places)
            down = _round_price(pc * (Decimal(1) - limit / Decimal(100)), places)
            if abs(close - up) <= Decimal("0.0005"):
                status = "LIMIT_UP"
            elif abs(close - down) <= Decimal("0.0005"):
                status = "LIMIT_DOWN"

        enriched = dict(row)
        enriched["pre_close"] = _round(pre_close, 4) if pre_close is not None else None
        enriched["pct_change"] = _round(pct, 4) if pct is not None else None
        enriched["trade_status"] = status
        out.append(enriched)
        prev_close = row["close"]
    return out
