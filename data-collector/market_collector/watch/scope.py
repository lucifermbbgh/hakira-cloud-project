"""Read-only scope queries: positions union manual watchlist + instruments.

The collector never writes any business table: only SELECT statements live
in this module. The effective scope is always derived dynamically from
``trade_position.qty_total > 0`` union ``market_watch_item.enabled = 1``.
"""
from __future__ import annotations

from dataclasses import dataclass, field
from typing import Any, Iterable, Sequence

HOLDING = "HOLDING"
WATCHLIST = "WATCHLIST"
HOLDING_AND_WATCHLIST = "HOLDING_AND_WATCHLIST"


def _rows(conn, sql: str, params: Sequence[Any] = ()) -> list[dict]:
    with conn.cursor() as cur:
        cur.execute(sql, tuple(params))
        rows = cur.fetchall() or []
    return [dict(r) for r in rows]


def norm_code(value: Any) -> str:
    return str(value or "").strip()


def _int(value: Any) -> int:
    try:
        return int(value or 0)
    except (TypeError, ValueError):
        return 0


def load_holdings(conn, codes: Sequence[str] | None = None) -> list[dict]:
    """Positions with qty_total > 0 (all accounts). Read-only."""
    sql = (
        "SELECT account_id, code, qty_total, qty_available, cost_price, last_price "
        "FROM trade_position WHERE qty_total > 0"
    )
    params: list[Any] = []
    if codes is not None:
        codes = [norm_code(c) for c in codes if norm_code(c)]
        if not codes:
            return []
        sql += " AND code IN (" + ",".join(["%s"] * len(codes)) + ")"
        params.extend(codes)
    sql += " ORDER BY account_id, code"
    out = []
    for row in _rows(conn, sql, params):
        if _int(row.get("qty_total")) <= 0:
            continue
        row["code"] = norm_code(row.get("code"))
        row["qty_total"] = _int(row.get("qty_total"))
        if row["code"]:
            out.append(row)
    return out


WATCH_ITEM_COLUMNS = "code, enabled, alert_below_price, alert_above_price, change_pct_abs, note"


def load_watch_items(conn) -> list[dict]:
    """All manual watchlist rows (enabled filter happens in merge_effective_codes)."""
    rows = _rows(
        conn,
        f"SELECT {WATCH_ITEM_COLUMNS} FROM market_watch_item ORDER BY code",
    )
    for row in rows:
        row["code"] = norm_code(row.get("code"))
    return [r for r in rows if r.get("code")]


def load_watch_item(conn, code: str) -> dict | None:
    """Return the enabled manual watch row for ``code`` (disabled rows are ignored)."""
    rows = _rows(
        conn,
        f"SELECT {WATCH_ITEM_COLUMNS} FROM market_watch_item WHERE code=%s",
        (norm_code(code),),
    )
    for row in rows:
        if _int(row.get("enabled")) == 1:
            row["code"] = norm_code(row.get("code"))
            return row
    return None


def load_instruments(conn, codes: Sequence[str] | None = None) -> dict[str, dict]:
    """code -> market_instrument row (name/market/asset_type/status)."""
    sql = (
        "SELECT code, name, market, asset_type, status FROM market_instrument"
    )
    params: list[Any] = []
    if codes is not None:
        codes = [norm_code(c) for c in codes if norm_code(c)]
        if not codes:
            return {}
        sql += " WHERE code IN (" + ",".join(["%s"] * len(codes)) + ")"
        params.extend(codes)
    sql += " ORDER BY code"
    out: dict[str, dict] = {}
    for row in _rows(conn, sql, params):
        code = norm_code(row.get("code"))
        if code:
            out[code] = row
    return out


def load_portfolios(conn, active_only: bool = True) -> list[dict]:
    """Read-only account/portfolio view (portfolio + risk limit defaults)."""
    sql = (
        "SELECT p.portfolio_id, p.name, p.account_id, p.status, "
        "r.default_stop_loss_pct, r.default_take_profit_pct "
        "FROM portfolio p LEFT JOIN portfolio_risk_limit r "
        "ON r.portfolio_id = p.portfolio_id"
    )
    if active_only:
        sql += " WHERE p.status = 'ACTIVE'"
    sql += " ORDER BY p.portfolio_id"
    return _rows(conn, sql)


def merge_effective_codes(holdings: Iterable[dict], watch_items: Iterable[dict]) -> list[str]:
    """Pure merge: holdings(qty>0) union manual(enabled=1), de-duplicated and sorted."""
    codes: set[str] = set()
    for row in holdings or []:
        code = norm_code(row.get("code"))
        if code and _int(row.get("qty_total")) > 0:
            codes.add(code)
    for row in watch_items or []:
        code = norm_code(row.get("code"))
        if code and _int(row.get("enabled")) == 1:
            codes.add(code)
    return sorted(codes)


def scope_role(code: str, holdings: Iterable[dict], watch_items: Iterable[dict]) -> str | None:
    """HOLDING / WATCHLIST / HOLDING_AND_WATCHLIST, or None when out of scope."""
    code = norm_code(code)
    held = any(
        norm_code(h.get("code")) == code and _int(h.get("qty_total")) > 0
        for h in (holdings or [])
    )
    watched = any(
        norm_code(w.get("code")) == code and _int(w.get("enabled")) == 1
        for w in (watch_items or [])
    )
    if held and watched:
        return HOLDING_AND_WATCHLIST
    if held:
        return HOLDING
    if watched:
        return WATCHLIST
    return None


def effective_codes(conn) -> list[str]:
    """Dynamic effective scope (never persisted as a copy)."""
    return merge_effective_codes(load_holdings(conn), load_watch_items(conn))


@dataclass
class ScopeSnapshot:
    codes: list[str] = field(default_factory=list)
    holdings: list[dict] = field(default_factory=list)
    watch_items: list[dict] = field(default_factory=list)
    instruments: dict[str, dict] = field(default_factory=dict)

    def role(self, code: str) -> str | None:
        return scope_role(code, self.holdings, self.watch_items)

    def instrument(self, code: str) -> dict:
        return self.instruments.get(norm_code(code)) or {}


def load_scope(conn) -> ScopeSnapshot:
    """Single read-only snapshot used by the watch loops for one round."""
    holdings = load_holdings(conn)
    watch_items = load_watch_items(conn)
    codes = merge_effective_codes(holdings, watch_items)
    instruments = load_instruments(conn, codes)
    return ScopeSnapshot(codes=codes, holdings=holdings, watch_items=watch_items,
                         instruments=instruments)
