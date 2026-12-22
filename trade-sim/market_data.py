"""真实行情数据源（PHASE2-01）：通过 trade 服务 /market/** 只读接口读取行情。

仅使用 Python 标准库（urllib）；trade 服务直连 9040（dev 环境直接放行，网关才校验 JWT）。
行情来自我们已采集的 market_* 表（经标准化）：日线为未复权价 + preClose（除权日已折算）。
"""
from __future__ import annotations

import json
import urllib.parse
import urllib.request
from datetime import date
from decimal import Decimal
from typing import Dict, List, Optional

from trade_sim import Bar, Instrument

D = Decimal

DEFAULT_BASE_URL = "http://localhost:9040"

# 费用默认参数（market_instrument 不含费率；交易模拟按资产类别取默认值）
FEE_TABLE = {
    "STOCK": {"commission_rate": "0.000250", "commission_min": "5.00",
              "stamp_duty_rate": "0.0005", "transfer_fee_rate": "0.00001"},
    "ETF": {"commission_rate": "0.000250", "commission_min": "5.00",
            "stamp_duty_rate": "0", "transfer_fee_rate": "0"},
}


class MarketDataError(RuntimeError):
    pass


def _get(base_url: str, path: str, params: Optional[dict] = None, timeout: int = 20) -> dict:
    url = base_url.rstrip("/") + path
    if params:
        url += "?" + urllib.parse.urlencode({k: v for k, v in params.items() if v is not None})
    try:
        with urllib.request.urlopen(url, timeout=timeout) as resp:
            body = json.loads(resp.read().decode("utf-8"))
    except Exception as exc:  # noqa: BLE001
        raise MarketDataError(f"行情接口不可用: {url} ({exc})") from exc
    if body.get("resultCode") != 0:
        raise MarketDataError(f"行情接口返回错误: {url} -> {body.get('errorInfo')}")
    return body.get("data")


def fetch_calendar(base_url: str, start: date, end: date) -> List[dict]:
    """交易日历（start~end 的开市日，按日期升序）。"""
    data = _get(base_url, "/market/calendar", {"start": start.isoformat(), "end": end.isoformat()})
    return data or []


def find_instrument(base_url: str, code: str) -> dict:
    """按代码精确查找标的信息（分页接口按 keyword 模糊搜索后精确匹配）。"""
    data = _get(base_url, "/market/instruments", {"keyword": code, "page": 1, "size": 50})
    for item in (data or {}).get("items", []):
        if item.get("code") == code:
            return item
    raise MarketDataError(f"未找到标的: {code}")


def fetch_instrument(base_url: str, code: str) -> Instrument:
    meta = find_instrument(base_url, code)
    asset = meta.get("assetType") or "STOCK"
    fee = FEE_TABLE.get(asset, FEE_TABLE["STOCK"])
    return Instrument(
        code=code,
        name=meta.get("name") or "",
        market=meta.get("market") or "SSE",
        asset_class=asset,
        lot_size=int(meta.get("lotSize") or 100),
        tick_size=D(str(meta.get("tickSize") or "0.01")),
        price_limit_pct=D(str(meta.get("priceLimitPct") if meta.get("priceLimitPct") is not None else "10")),
        t_plus=int(meta.get("tPlus") or 1),
        commission_rate=D(fee["commission_rate"]),
        commission_min=D(fee["commission_min"]),
        stamp_duty_rate=D(fee["stamp_duty_rate"]),
        transfer_fee_rate=D(fee["transfer_fee_rate"]),
    )


def _dec(value) -> Optional[Decimal]:
    return None if value is None else D(str(value))


def fetch_daily_bars(base_url: str, code: str, start: date, end: date) -> List[Bar]:
    """真实日线（未复权），带 preClose / volume。"""
    data = _get(base_url, "/market/bars/daily", {
        "code": code, "start": start.isoformat(), "end": end.isoformat(), "adjust": "none"})
    bars: List[Bar] = []
    for row in (data or {}).get("items", []):
        bars.append(Bar(
            trade_date=date.fromisoformat(row["tradeDate"]),
            time="15:00",
            open=D(str(row["open"])), high=D(str(row["high"])),
            low=D(str(row["low"])), close=D(str(row["close"])),
            volume=int(row.get("volume") or 0),
            pre_close=_dec(row.get("preClose")),
            trade_status=row.get("tradeStatus") or "NORMAL",
        ))
    return bars


def fetch_minute_bars(base_url: str, code: str, trade_date: date, interval: int = 5) -> List[Bar]:
    """真实分钟线（默认 5 分钟），返回当日按时间升序的 Bar（pre_close 由调用方补充）。"""
    data = _get(base_url, "/market/bars/minute", {
        "code": code, "tradeDate": trade_date.isoformat(), "interval": interval})
    rows = (data or {}).get("items", []) if data else []
    bars: List[Bar] = []
    for row in rows:
        bar_time = str(row["barTime"])[:5]  # HH:MM
        bars.append(Bar(
            trade_date=date.fromisoformat(row["tradeDate"]),
            time=bar_time,
            open=D(str(row["open"])), high=D(str(row["high"])),
            low=D(str(row["low"])), close=D(str(row["close"])),
            volume=int(row.get("volume") or 0),
            pre_close=None,
        ))
    bars.sort(key=lambda b: b.time)
    return bars


def fetch_index_bars(base_url: str, code: str, start: date, end: date) -> List[Bar]:
    """真实指数日线（/market/index/bars）：仅用于基准（benchmark）与趋势过滤。"""
    data = _get(base_url, "/market/index/bars", {
        "code": code, "start": start.isoformat(), "end": end.isoformat()})
    bars: List[Bar] = []
    for row in (data or {}).get("items", []):
        bars.append(Bar(
            trade_date=date.fromisoformat(row["tradeDate"]),
            time="15:00",
            open=D(str(row["open"])), high=D(str(row["high"])),
            low=D(str(row["low"])), close=D(str(row["close"])),
            volume=int(row.get("volume") or 0),
        ))
    return bars


def last_n_trading_days(bars_by_code: Dict[str, List[Bar]], n: int) -> List[date]:
    """从已取到的行情日期里取最近 n 个交易日（升序）。"""
    days = sorted({b.trade_date for bars in bars_by_code.values() for b in bars})
    return days[-n:] if n > 0 else days
