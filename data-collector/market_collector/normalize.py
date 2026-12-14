from datetime import date
from typing import Any, Iterable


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
    if code.startswith("688"):
        return "科创板"
    if code.startswith("300"):
        return "创业板"
    return "主板"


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
            "tick_size": 0.01,
            "price_limit_pct": 10.00,
            "t_plus": 1,
            "status": "ACTIVE",
        }
    return sorted(by_code.values(), key=lambda x: x["code"])
