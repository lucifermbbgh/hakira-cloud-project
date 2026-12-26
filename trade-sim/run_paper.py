"""PHASE2-09 / PHASE3-01 模拟盘执行闭环：策略 → 委托（NEXT_OPEN）→ 按日撮合(Java) → 凭证/对账 → 存证。

用法（在 trade-sim/ 目录执行；需 trade 9040 / entry 9020 在线且行情已采集）：
    python3 run_paper.py backfill --days 120            # 按历史交易日逐日执行（真实行情、真实入账）
    python3 run_paper.py backfill --dry-run             # 干跑：本地影子账户，不写 Java、不上链
    python3 run_paper.py daily                          # 每日运行（读取最新交易日；执行上次信号 → 生成新信号）
    python3 run_paper.py daily --date 2026-12-22

机制（PHASE3-01 起走委托链，原 POST /trade/fills 已停用）：
- 复刻 PHASE2-08 策略（默认 etf_momentum）：t 日收盘后用 ≤t 的行情计算信号，形成下一交易日（t+1）开盘执行的计划；
- 执行计划：先卖后买；每笔 POST /trade/orders（executionPolicy=NEXT_OPEN，signalDate=上一交易日，portfolioId=组合，tif=DAY），
  再 POST /trade/orders/execute?tradeDate=<执行日>（trade_time=09:30、按开盘价成交、未成完当日末 EXPIRED）；
  结果按 filled/rejected/skipped/expired 映射；直连调用带 X-User-Roles: TRADE_ORDER；
- 每日再从 Java 组合详情（/trade/portfolio/PF-PAPER）读取现金/持仓，作为下一日决策的账户状态（Java 为唯一事实来源）；
- 结束：轮询 /trade/reconcile?accountId=SIM-001 直到现金/成本/损益差额为 0（凭证已由 entry 记入）；
  然后 /chain/anchor（新凭证+审计事件）→ 补齐期间快照 → /chain/reconcile → /chain/verify。
- 输出：out-paper/（backfill_summary.json、fills.json、decisions.csv、equity.csv；daily 另有 state.json 与 runs/<date>.json）。
"""
from __future__ import annotations

import argparse
import csv
import json
import os
import time
import urllib.error
import urllib.request
from datetime import date, datetime, time as dtime, timedelta
from decimal import Decimal, ROUND_HALF_UP
from types import SimpleNamespace
from urllib.parse import urlencode

from backtest import max_drawdown
from market_data import (DEFAULT_BASE_URL, MarketDataError, fetch_daily_bars, fetch_index_bars,
                         fetch_instrument)
from strategies import STRATEGY_LABELS, build_strategy
from trade_sim import Account, FeeEngine, Fill, Position

D = Decimal
HERE = os.path.dirname(os.path.abspath(__file__))
ETF_CODES = ["510300", "510050", "510500", "159915", "159919", "588000", "512880", "512690", "159949", "512100"]
DEFAULT_CODES = {"etf_momentum": ETF_CODES, "ma_cross": ["510300"], "rsi_reversal": ["510300"]}


# ==================== HTTP ====================

class ApiError(RuntimeError):
    pass


def _http_json(method: str, url: str, body=None, headers=None, timeout: int = 40) -> dict:
    data = None if body is None else json.dumps(body).encode("utf-8")
    req = urllib.request.Request(url, data=data, method=method,
                                 headers={"Content-Type": "application/json", **(headers or {})})
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            return json.loads(resp.read().decode("utf-8"))
    except urllib.error.HTTPError as exc:
        raise ApiError(f"{method} {url} -> HTTP {exc.code}: {exc.read().decode('utf-8', 'ignore')[:300]}")
    except Exception as exc:
        raise ApiError(f"{method} {url} -> {exc}")


class PaperApi:
    """Java 服务客户端（trade: 组合/风控试算/成交入账/对账；entry: 存证）。"""

    def __init__(self, trade_url: str, entry_url: str, portfolio_id: str, account_id: str,
                 operator: str = "paper-strategy"):
        self.trade_url = trade_url.rstrip("/")
        self.entry_url = entry_url.rstrip("/")
        self.portfolio_id = portfolio_id
        self.account_id = account_id
        self.operator = operator

    def portfolio(self) -> dict:
        r = _http_json("GET", f"{self.trade_url}/trade/portfolio/{self.portfolio_id}")
        if r.get("resultCode") != 0:
            raise ApiError(f"组合详情失败: {r.get('errorInfo')}")
        return r["data"]

    def risk_check(self, code: str, side: str, qty: int, price) -> dict:
        r = _http_json("POST", f"{self.trade_url}/trade/portfolio/{self.portfolio_id}/risk/check",
                       {"code": code, "side": side, "qty": int(qty), "price": str(price)})
        if r.get("resultCode") != 0:
            raise ApiError(f"风控试算失败: {r.get('errorInfo')}")
        return r["data"]

    def _trade_headers(self) -> dict:
        return {"X-User-Name": self.operator, "X-User-Roles": "TRADE_ORDER"}

    def create_order(self, code: str, side: str, qty: int, signal_date,
                     portfolio_id: str = None, order_type: str = "MARKET", tif: str = "DAY") -> dict:
        """PHASE3-01 NEXT_OPEN 委托：signalDate=上一交易日，后端按 market_calendar 计算执行日。"""
        sd = signal_date.isoformat() if hasattr(signal_date, "isoformat") else str(signal_date)
        body = {"accountId": self.account_id, "portfolioId": portfolio_id or self.portfolio_id,
                "code": code, "side": side, "qty": int(qty), "orderType": order_type, "tif": tif,
                "executionPolicy": "NEXT_OPEN", "signalDate": sd}
        r = _http_json("POST", f"{self.trade_url}/trade/orders", body, headers=self._trade_headers())
        if r.get("resultCode") != 0:
            raise ApiError(f"创建委托失败: {r.get('errorInfo')}")
        return r["data"]

    def execute_orders(self, day, participation_rate=None) -> dict:
        """按执行日撮合该账户的全部可撮合委托（NEXT_OPEN 只在当日；同日额度幂等）。"""
        ds = day.isoformat() if hasattr(day, "isoformat") else str(day)
        params = {"tradeDate": ds, "accountId": self.account_id}
        if participation_rate is not None:
            params["participationRate"] = str(participation_rate)
        r = _http_json("POST", f"{self.trade_url}/trade/orders/execute?{urlencode(params)}", None,
                       headers=self._trade_headers())
        if r.get("resultCode") != 0:
            raise ApiError(f"委托撮合失败: {r.get('errorInfo')}")
        return r["data"]

    def reconcile(self) -> dict:
        r = _http_json("GET", f"{self.trade_url}/trade/reconcile?accountId={self.account_id}")
        if r.get("resultCode") != 0:
            raise ApiError(f"对账失败: {r.get('errorInfo')}")
        return r["data"]

    def chain_anchor(self, period=None, include_audit=False) -> dict:
        body = {"includeAudit": bool(include_audit), "limit": 2000}
        if period:
            body["period"] = period
        return _http_json("POST", f"{self.entry_url}/chain/anchor", body)

    def chain_verify(self) -> dict:
        r = _http_json("GET", f"{self.entry_url}/chain/verify")
        if r.get("resultCode") != 0:
            raise ApiError(f"存证校验失败: {r.get('errorInfo')}")
        return r["data"]

    def chain_reconcile(self) -> dict:
        r = _http_json("POST", f"{self.entry_url}/chain/reconcile")
        if r.get("resultCode") != 0:
            raise ApiError(f"链上对账失败: {r.get('errorInfo')}")
        return r["data"]

    def unlock_positions(self, trade_date) -> dict:
        """PHASE2-12 T+1 日终解锁（当日买入 → 次日可卖）。"""
        ds = trade_date.isoformat() if hasattr(trade_date, "isoformat") else str(trade_date)
        r = _http_json("POST", f"{self.trade_url}/trade/positions/unlock?tradeDate={ds}&accountId={self.account_id}",
                        headers={"X-User-Name": self.operator, "X-User-Roles": "TRADE_ORDER"})
        if r.get("resultCode") != 0:
            raise ApiError(f"T+1 解锁失败: {r.get('errorInfo')}")
        return r["data"]


# ==================== 账户/模拟器适配器 ====================

class PaperPosition:
    __slots__ = ("qty_total", "qty_available", "cost_price", "cost_amount")

    def __init__(self, qty_total: int, qty_available: int, cost_price, cost_amount):
        self.qty_total = int(qty_total)
        self.qty_available = int(qty_available)
        self.cost_price = D(str(cost_price))
        self.cost_amount = D(str(cost_amount))


class PaperAccount:
    """从 Java 组合详情构建的只读账户视图（策略只需要 cash / positions / position()）。"""

    def __init__(self, cash, positions: dict):
        self.cash = D(str(cash))
        self.positions = positions

    def position(self, code: str):
        return self.positions.get(code)


class PaperSim:
    """给 PHASE2-08 策略用的模拟器适配器：不撮合，只把订单收集为下一交易日的计划。"""

    def __init__(self, bars: dict, instruments: dict, account):
        self.bars = bars
        self.instruments = instruments
        self.account = account
        self.pending = []
        self.orders = []

    def new_order(self, code: str, side: str, qty: int, now: datetime, order_type: str = "MARKET",
                  price=None, tif: str = "GTC"):
        self.orders.append({"code": code, "side": side, "qty": int(qty), "order_type": order_type})
        return SimpleNamespace(order_id=f"PLAN-{now.strftime('%Y%m%d')}-{len(self.orders):04d}",
                               code=code, side=side, qty=int(qty), status="NEW",
                               order_type=order_type, price=price, tif=tif)


def account_from_detail(detail: dict) -> PaperAccount:
    positions = {}
    for v in list(detail.get("items") or []) + list(detail.get("otherPositions") or []):
        qty = int(v.get("quantity") or 0)
        if qty <= 0:
            continue
        cost_price = D(str(v.get("costPrice") or "0"))
        positions[v["code"]] = PaperPosition(qty, int(v.get("qtyAvailable") or qty), cost_price,
                                             (cost_price * D(qty)).quantize(D("0.01"), rounding=ROUND_HALF_UP))
    return PaperAccount(detail.get("cash") or 0, positions)


def shadow_account_from_detail(detail: dict, account_id: str) -> Account:
    """干跑用的本地影子账户（近似 Java 账户：可用数量按 current qty）。"""
    acc = Account(account_id, D("0"))
    acc.cash = D(str(detail.get("cash") or "0"))
    acc.positions = {}
    for v in list(detail.get("items") or []) + list(detail.get("otherPositions") or []):
        qty = int(v.get("quantity") or 0)
        if qty <= 0:
            continue
        pos = Position()
        pos.qty_total = qty
        pos.qty_available = int(v.get("qtyAvailable") or qty)
        pos.cost_amount = (D(str(v.get("costPrice") or "0")) * D(qty)).quantize(D("0.01"), rounding=ROUND_HALF_UP)
        acc.positions[v["code"]] = pos
    return acc


# ==================== 数据/工具 ====================

def parse_args():
    p = argparse.ArgumentParser(description="PHASE2-09 模拟盘执行闭环")
    p.add_argument("mode", nargs="?", default="daily", choices=["daily", "backfill"],
                   help="daily=每日运行（执行上次信号并生成新信号）；backfill=历史窗口逐日执行")
    p.add_argument("--strategy", default="etf_momentum", choices=list(DEFAULT_CODES),
                   help="策略（默认 etf_momentum）")
    p.add_argument("--days", type=int, default=120, help="backfill 窗口交易日数（默认 120）")
    p.add_argument("--date", default=None, help="daily 指定运行交易日 yyyy-MM-dd（默认最新有行情的交易日）")
    p.add_argument("--codes", default="", help="覆盖标的列表（逗号分隔）")
    p.add_argument("--benchmark", default="000300")
    p.add_argument("--account", default="SIM-001")
    p.add_argument("--portfolio", default="PF-PAPER")
    p.add_argument("--trade-url", default=DEFAULT_BASE_URL)
    p.add_argument("--entry-url", default="http://localhost:9020")
    p.add_argument("--operator", default="paper-strategy")
    p.add_argument("--out", default="out-paper")
    p.add_argument("--dry-run", action="store_true", help="干跑：本地影子账户执行，不调用 Java/存证")
    p.add_argument("--no-finalize", action="store_true", help="跳过结束对账/存证（调试用）")
    p.add_argument("--top-n", type=int, default=None)
    p.add_argument("--momentum-days", type=int, default=None)
    p.add_argument("--rebalance-days", type=int, default=None)
    p.add_argument("--ma-short", type=int, default=None)
    p.add_argument("--ma-long", type=int, default=None)
    p.add_argument("--rsi-n", type=int, default=None)
    p.add_argument("--buy-below", type=float, default=None)
    p.add_argument("--sell-above", type=float, default=None)
    p.add_argument("--stop-loss", type=float, default=None)
    p.add_argument("--take-profit", type=float, default=None)
    p.add_argument("--no-market-filter", action="store_true")
    return p.parse_args()


def param_overrides(args):
    out = {}
    common = {}
    if args.stop_loss is not None:
        common["stop_loss"] = str(args.stop_loss)
    if args.take_profit is not None:
        common["take_profit"] = str(args.take_profit)
    mom = dict(common)
    if args.top_n is not None:
        mom["top_n"] = args.top_n
    if args.momentum_days is not None:
        mom["momentum_days"] = args.momentum_days
    if args.rebalance_days is not None:
        mom["rebalance_days"] = args.rebalance_days
    if args.ma_long is not None:
        mom["ma_days"] = args.ma_long
    if args.no_market_filter:
        mom["market_filter"] = False
    ma = dict(common)
    if args.ma_short is not None:
        ma["short"] = args.ma_short
    if args.ma_long is not None:
        ma["long"] = args.ma_long
    rsi = dict(common)
    if args.rsi_n is not None:
        rsi["rsi_n"] = args.rsi_n
    if args.buy_below is not None:
        rsi["buy_below"] = str(args.buy_below)
    if args.sell_above is not None:
        rsi["sell_above"] = str(args.sell_above)
    out["etf_momentum"] = mom
    out["ma_cross"] = ma
    out["rsi_reversal"] = rsi
    return out


def load_market(args, codes):
    days_req = max(args.days, 1)
    end = date.today()
    probe_start = end - timedelta(days=int(days_req * 2.2) + 120)
    try:
        instruments = {c: fetch_instrument(DEFAULT_BASE_URL, c) for c in codes}
        daily = {c: fetch_daily_bars(DEFAULT_BASE_URL, c, probe_start, end) for c in codes}
        bench_bars = fetch_index_bars(DEFAULT_BASE_URL, args.benchmark, probe_start, end)
    except MarketDataError as exc:
        print(f"[ERROR] {exc}")
        raise SystemExit(2)
    all_dates = sorted({b.trade_date for rows in daily.values() for b in rows})
    if not all_dates:
        print("[ERROR] 没有可用行情")
        raise SystemExit(2)
    return instruments, daily, bench_bars, all_dates


def held_codes(detail: dict) -> list:
    out = []
    for v in list(detail.get("items") or []) + list(detail.get("otherPositions") or []):
        if int(v.get("quantity") or 0) > 0 and v.get("code"):
            out.append(v["code"])
    return out


def day_bar(daily, code, day):
    for b in daily.get(code, []):
        if b.trade_date == day:
            return b
    return None


def last_close_until(daily, code, day):
    rows = [b for b in daily.get(code, []) if b.trade_date <= day]
    return rows[-1].close if rows else None


def _money(v: Decimal) -> Decimal:
    return v.quantize(D("0.01"), rounding=ROUND_HALF_UP)


# ==================== 执行 ====================

def previous_trading_day(daily, day: date):
    """按已加载的日线日期找 day 之前的最近交易日（正常由调用方传 signal_day；仅作回退）。"""
    days = sorted({b.trade_date for rows in daily.values() for b in rows if b.trade_date < day})
    return days[-1] if days else None


def daily_signal_day(last_run_date, all_dates, day: date):
    """daily 的 signalDate 取执行日的前一交易日（all_dates 日序），不盲用可能过期的 state.last_run_date。

    漏跑过交易日后 state.last_run_date 可能早于执行日前一交易日：此时若用它当 signalDate，
    后端 nextTradingDay(signalDate) != day，execute 扫不到该单而当日末 EXPIRED。
    state.last_run_date 与前一交易日不一致时打 WARN，signalDate 一律取真实的前一交易日。
    """
    prior = sorted({d for d in all_dates if d < day})
    if not prior:
        return None
    prev = prior[-1]
    stated = last_run_date
    if isinstance(stated, str) and stated:
        try:
            stated = date.fromisoformat(stated)
        except ValueError:
            stated = None
    if stated is not None and stated != prev:
        print(f"[WARN] state.last_run_date={stated} 与执行日前一交易日 {prev} 不一致（可能漏跑）；signalDate 用 {prev}")
    return prev


def execute_plan(api: PaperApi, plan, day: date, daily, instruments, results: list,
                 signal_day: date = None, participation_rate=None):
    """在 day 开盘执行上一交易日收盘生成的计划（PHASE3-01 委托链）。

    先卖后买：每一侧先 POST /trade/orders（NEXT_OPEN，signalDate=上一交易日，portfolioId=组合，tif=DAY），
    再 POST /trade/orders/execute?tradeDate=day（NEXT_OPEN 只在执行日当日撮合，未成完当日末 EXPIRED）。
    结果按 filled[] / rejected[] / skipped[] / expired[] 映射为 FILLED / PARTIALLY_FILLED /
    REJECTED / SKIPPED / EXPIRED；当日无行情维持 SKIPPED_NO_BAR（不创建委托）。
    """
    if signal_day is None:
        signal_day = previous_trading_day(daily, day)
    for side in ("SELL", "BUY"):
        phase = [o for o in plan if o["side"] == side]
        if phase:
            _execute_phase(api, phase, day, daily, results, signal_day, participation_rate)
    return results


def _execute_phase(api: PaperApi, phase, day: date, daily, results: list, signal_day, participation_rate=None):
    """创建并撮合一侧（SELL 或 BUY）的计划：POST /trade/orders → POST /trade/orders/execute。"""
    created = []
    for o in phase:
        code, side, qty = o["code"], o["side"], int(o["qty"])
        rec = {"date": day.isoformat(), "code": code, "side": side, "qty": qty,
               "signalDate": signal_day.isoformat() if hasattr(signal_day, "isoformat") else signal_day}
        if day_bar(daily, code, day) is None:
            rec["status"] = "SKIPPED_NO_BAR"
            results.append(rec)
            continue
        if signal_day is None:
            rec["status"] = "CREATE_FAILED"
            rec["error"] = "无法确定 signalDate（缺少上一交易日）"
            results.append(rec)
            continue
        try:
            order = api.create_order(code, side, qty, signal_day)
        except ApiError as exc:
            message = str(exc)
            rec["status"] = "RISK_REJECTED" if "风控试算未通过" in message else "CREATE_FAILED"
            rec["error"] = message[:200]
            results.append(rec)
            continue
        rec["orderId"] = order.get("orderId")
        rec["tradeDate"] = order.get("tradeDate")
        rec["executionPolicy"] = order.get("executionPolicy")
        results.append(rec)
        created.append(rec)
    if not created:
        return results
    try:
        data = api.execute_orders(day, participation_rate)
    except ApiError as exc:
        for rec in created:
            rec["status"] = "EXECUTE_FAILED"
            rec["error"] = str(exc)[:200]
        return results
    filled = {str(x.get("orderId")): x for x in (data.get("filled") or [])}
    rejected = {str(x.get("orderId")): x for x in (data.get("rejected") or [])}
    skipped = {str(x.get("orderId")): x for x in (data.get("skipped") or [])}
    expired = {str(x.get("orderId")): x for x in (data.get("expired") or [])}
    for rec in created:
        oid = str(rec.get("orderId"))
        f, r, s, e = filled.get(oid), rejected.get(oid), skipped.get(oid), expired.get(oid)
        if f:
            rec.update({"status": f.get("status") or "FILLED",
                        "fillId": f.get("fillId"), "fillQty": f.get("fillQty"),
                        "fillPrice": f.get("fillPrice"), "price": str(f.get("fillPrice")),
                        "amount": f.get("amount"), "commission": f.get("commission"),
                        "stampDuty": f.get("stampDuty"), "transferFee": f.get("transferFee"),
                        "filledQty": f.get("filledQty"), "filledAmount": f.get("filledAmount"),
                        "avgFillPrice": f.get("avgFillPrice"),
                        "entryId": f.get("entryId"), "voucherNo": f.get("voucherNo")})
            if e:
                rec["orderStatus"] = "EXPIRED"
                rec["expiredQty"] = int(rec["qty"]) - int(f.get("filledQty") or 0)
                rec["reason"] = e.get("reason")
        elif r:
            rec["status"] = "REJECTED"
            rec["error"] = r.get("reason")
        elif s:
            rec["status"] = "SKIPPED"
            rec["reason"] = s.get("reason")
            if e:
                rec["orderStatus"] = "EXPIRED"
        elif e:
            rec["status"] = "EXPIRED"
            rec["reason"] = e.get("reason")
        else:
            rec["status"] = "UNFILLED"
    return results


def execute_shadow(api: PaperApi, account: Account, plan, day: date, daily, instruments, results: list):
    """干跑：在本地影子账户按开盘价执行计划（不调用 Java；不进行风控试算）。"""
    ordered = [o for o in plan if o["side"] == "SELL"] + [o for o in plan if o["side"] == "BUY"]
    for i, o in enumerate(ordered):
        code, side, qty = o["code"], o["side"], int(o["qty"])
        bar = day_bar(daily, code, day)
        rec = {"date": day.isoformat(), "code": code, "side": side, "qty": qty}
        if bar is None:
            rec["status"] = "SKIPPED_NO_BAR"
            results.append(rec)
            continue
        price = bar.open
        amount = _money(price * D(qty))
        commission, stamp, transfer = FeeEngine(instruments[code]).calc(side, amount)
        fill = Fill(f"PAPER-{day.strftime('%Y%m%d')}-{i + 1:04d}", f"PAPER-ORD-{day.strftime('%Y%m%d')}-{i + 1:04d}",
                    account.account_id, code, side, price, qty, amount, commission, stamp, transfer,
                    day, datetime.combine(day, dtime(15, 0)))
        try:
            if side == "BUY":
                account.apply_buy(fill)
            else:
                account.apply_sell(fill)
            rec.update({"price": str(price), "status": "FILLED", "fillId": fill.fill_id})
        except ValueError as exc:
            rec.update({"price": str(price), "status": "REJECTED", "error": str(exc)[:200]})
        results.append(rec)
    return results


def local_equity(account, daily, day, cash_override=None) -> Decimal:
    eq = cash_override if cash_override is not None else account.cash
    for code, pos in account.positions.items():
        qty = pos.qty_total if hasattr(pos, "qty_total") else 0
        if qty <= 0:
            continue
        px = None
        b = day_bar(daily, code, day)
        if b is not None:
            px = b.close
        else:
            px = last_close_until(daily, code, day)
        if px is not None:
            eq += px * D(qty)
    return eq


# ==================== 结束收尾 ====================

def finalize(api: PaperApi, include_anchor=True):
    """等 entry 记完账 → 核对账实一致 → 存证出块 → 补齐期间 → 链上对账/校验。"""
    out = {}
    # 1) 等 entry 消费 outbox 并生成凭证：以 /trade/reconcile 三项差额为 0 为准
    deadline = time.time() + 90
    rec = None
    while True:
        rec = api.reconcile()
        diffs = [D(str(rec.get("diffCash") or 0)), D(str(rec.get("diffCost") or 0)), D(str(rec.get("diffPnl") or 0))]
        if all(d == 0 for d in diffs):
            break
        if time.time() > deadline:
            raise ApiError(f"凭证未在超时内入账 / 对账不平: {rec}")
        time.sleep(2)
    out["reconcile"] = {k: str(rec.get(k)) for k in ("cashAccount", "cashLedger", "diffCash", "positionCost",
                                                     "costLedger", "diffCost", "realizedPnl", "pnlLedger", "diffPnl")}
    if not include_anchor:
        return out
    # 2) 存证：新凭证 + 审计事件（如已全部存证会返回 1000「没有需要锚定的记录」）
    blocks = []
    for _ in range(5):
        r = api.chain_anchor(include_audit=True)
        if r.get("resultCode") != 0:
            if "没有需要锚定" in str(r.get("errorInfo")):
                break
            raise ApiError(f"存证出块失败: {r}")
        data = r["data"]
        blocks.append({k: data.get(k) for k in ("height", "blockHash", "merkleRoot", "anchorType", "itemCount", "voucherCount", "auditCount", "periodCount")})
    # 3) 补齐尚未存证的期间当前状态，以及因期间内新增凭证而变化的期间快照（PERIOD_MISMATCH → 追加 #N 快照）
    period_blocks = []
    for _ in range(12):
        v = api.chain_verify()
        pending = list(v.get("unanchoredPeriods") or [])
        for issue in (v.get("issues") or []):
            if issue.get("type") == "PERIOD_MISMATCH" and issue.get("bizKey"):
                pending.append(issue["bizKey"])
        if not pending:
            break
        periods = sorted({m.split("@")[0] for m in pending})
        progressed = False
        for p in periods:
            r = api.chain_anchor(period=p)
            if r.get("resultCode") == 0:
                progressed = True
                data = r["data"]
                period_blocks.append({k: data.get(k) for k in ("height", "period", "itemCount", "voucherCount", "periodCount")})
            elif "没有需要锚定" not in str(r.get("errorInfo")):
                raise ApiError(f"期间存证失败: {r}")
        if not progressed:
            break
    # 4) 链上链下对账 + 最终校验摘要
    cr = api.chain_reconcile()
    v = api.chain_verify()
    out["chain"] = {"blocks": blocks, "periodBlocks": period_blocks,
                    "reconcile": {k: cr.get(k) for k in ("runId", "runTime", "status", "matchedVouchers",
                                                          "mismatchedVouchers", "unanchoredVouchers")},
                    "verify": {k: v.get(k) for k in ("valid", "chainValid", "blockCount", "recordCount",
                                                     "voucherRecords", "matchedVouchers", "mismatchedVouchers",
                                                     "matchedAudit", "mismatchedAudit", "matchedPeriods",
                                                     "mismatchedPeriods", "unanchoredVouchers", "unanchoredAuditEvents")}}
    return out


# ==================== 输出 ====================

def write_outputs(out_dir: str, prefix: str, summary: dict, fills: list, decisions: list, equity_rows: list):
    os.makedirs(out_dir, exist_ok=True)
    with open(os.path.join(out_dir, f"{prefix}_summary.json"), "w", encoding="utf-8") as fh:
        json.dump(summary, fh, ensure_ascii=False, indent=2)
    with open(os.path.join(out_dir, "fills.json"), "w", encoding="utf-8") as fh:
        json.dump(fills, fh, ensure_ascii=False, indent=2)
    with open(os.path.join(out_dir, "decisions.csv"), "w", newline="", encoding="utf-8") as fh:
        w = csv.writer(fh)
        w.writerow(["date", "event", "detail"])
        for d in decisions:
            detail = {k: v for k, v in d.items() if k not in ("date", "event")}
            w.writerow([d.get("date", ""), d.get("event", ""), json.dumps(detail, ensure_ascii=False)])
    with open(os.path.join(out_dir, "equity.csv"), "w", newline="", encoding="utf-8") as fh:
        w = csv.DictWriter(fh, fieldnames=["date", "equity", "cash", "positions", "benchmark_close"])
        w.writeheader()
        for row in equity_rows:
            w.writerow(row)


def summarize(api, args, codes, days, equity_rows, fills, results, bench_close_map, finalize_out, dry_run,
              decisions=None):
    init = float(D(equity_rows[0]["equity"])) if equity_rows else None
    final = float(D(equity_rows[-1]["equity"])) if equity_rows else None
    total = (final / init - 1) if init and final else None
    series = [(r["date"], float(D(r["equity"]))) for r in equity_rows]
    dd, _, _ = max_drawdown(series) if series else (0.0, None, None)
    b0 = bench_close_map.get(days[0]) if days else None
    b1 = bench_close_map.get(days[-1]) if days else None
    bench_ret = (float(b1) / float(b0) - 1) if (b0 and b1) else None
    accepted = [r for r in results if r.get("status") in ("ACCEPTED", "FILLED", "PARTIALLY_FILLED")]
    return {
        "mode": args.mode,
        "strategy": args.strategy,
        "label": STRATEGY_LABELS.get(args.strategy, args.strategy),
        "dry_run": dry_run,
        "window": {"start": days[0].isoformat() if days else None, "end": days[-1].isoformat() if days else None,
                   "trading_days": len(days)},
        "account_id": args.account,
        "portfolio_id": args.portfolio,
        "initial_equity": f"{init:.2f}" if init is not None else None,
        "final_equity": f"{final:.2f}" if final is not None else None,
        "total_return": round(total, 6) if total is not None else None,
        "benchmark_total_return": round(bench_ret, 6) if bench_ret is not None else None,
        "max_drawdown": round(dd, 6),
        "fills": len(accepted),
        "buy_fills": sum(1 for r in accepted if r.get("side") == "BUY"),
        "sell_fills": sum(1 for r in accepted if r.get("side") == "SELL"),
        "risk_rejected": sum(1 for r in results if r.get("status") in ("RISK_REJECTED", "REJECTED")),
        "failed": sum(1 for r in results if str(r.get("status", "")).endswith(("FAILED", "ERROR"))),
        "finalization": finalize_out,
        "last_decisions": (decisions or [])[-8:],
    }


# ==================== backfill ====================

def run_backfill(args):
    overrides = param_overrides(args)
    codes = [c.strip() for c in args.codes.split(",") if c.strip()] or DEFAULT_CODES[args.strategy]
    api = PaperApi(args.trade_url, args.entry_url, args.portfolio, args.account, args.operator)
    detail0 = api.portfolio()
    data_codes = list(dict.fromkeys(codes + held_codes(detail0)))
    instruments, daily, bench_bars, all_dates = load_market(args, data_codes)
    days = all_dates[-max(args.days, 1):]
    if not days:
        print("[ERROR] 无交易日"); return 2
    shadow = shadow_account_from_detail(detail0, args.account) if args.dry_run else None
    os.makedirs(args.out, exist_ok=True)
    out_dir = args.out if os.path.isabs(args.out) else os.path.join(HERE, args.out)
    strategy_fn, state = build_strategy(args.strategy, codes, bench_bars, overrides.get(args.strategy) or {})
    plan, decisions, fills, results, equity_rows = [], [], [], [], []
    bench_close_map = {b.trade_date: b.close for b in bench_bars}
    print(f"[backfill] {args.strategy} 窗口 {days[0]}~{days[-1]}（{len(days)} 交易日） 账户 {args.account} 组合 {args.portfolio}" + (" [dry-run]" if args.dry_run else ""))
    for i, day in enumerate(days):
        prev_day = days[i - 1] if i > 0 else None
        day_results = []
        if plan:
            if args.dry_run:
                execute_shadow(api, shadow, plan, day, daily, instruments, day_results)
            else:
                execute_plan(api, plan, day, daily, instruments, day_results, signal_day=prev_day)
            for r in day_results:
                results.append(r)
                fills.append(r)
                decisions.append({"date": day.isoformat(), "event": "execution", "detail": r})
        if args.dry_run:
            account = shadow
            detail = detail0  # 仅用于结构，不参与账户状态
        else:
            detail = api.portfolio()
            account = account_from_detail(detail)
        ps = PaperSim(daily, instruments, account)
        today_bars = {c: day_bar(daily, c, day) for c in codes}
        prices = {c: b.close for c, b in today_bars.items() if b is not None}
        before = len(state["decisions"])
        strategy_fn(ps, day, datetime.combine(day, dtime(14, 55)), prices)
        for d in state["decisions"][before:]:
            decisions.append(d)
        plan = ps.orders
        # 当日收盘估值（本地按当日 close；Java 组合详情中的价格可能取最新日线，不用于这段历史回填）
        cash = account.cash if args.dry_run else D(str(detail.get("cash") or "0"))
        eq = local_equity(account, daily, day, cash_override=cash)
        equity_rows.append({"date": day.isoformat(), "equity": f"{eq:.2f}", "cash": f"{cash:.2f}",
                            "positions": sum(1 for p in account.positions.values() if p.qty_total > 0),
                            "benchmark_close": str(bench_close_map.get(day, ""))})
        if args.dry_run:
            shadow.end_of_day(prices)
        else:
            # PHASE2-12：日终解锁 T+1 可卖数量（否则次日卖单被 qty_available=0 挡住）
            api.unlock_positions(day)
        executed = len([r for r in day_results if r.get("status") in ("ACCEPTED", "FILLED", "PARTIALLY_FILLED")])
        if executed or plan:
            print(f"  {day} 成交 {executed} 笔；下一日计划 {[(o['side'], o['code'], o['qty']) for o in plan][:6]}")
    finalize_out = {}
    if not args.dry_run and not args.no_finalize:
        print("[backfill] 等待 entry 记账并完成对账/存证 ...")
        finalize_out = finalize(api)
    summary = summarize(api, args, codes, days, equity_rows, fills, results, bench_close_map, finalize_out, args.dry_run, decisions)
    summary["decisions_total"] = len(decisions)
    write_outputs(out_dir, "backfill", summary, fills, decisions, equity_rows)
    print("[backfill] summary:", json.dumps({k: summary.get(k) for k in ("initial_equity", "final_equity", "total_return", "benchmark_total_return", "max_drawdown", "fills", "buy_fills", "sell_fills", "risk_rejected", "failed")}, ensure_ascii=False))
    if finalize_out:
        print("[backfill] finalize:", json.dumps(finalize_out, ensure_ascii=False)[:800])
    print("[PASS] backfill 完成" + ("（dry-run，未写 Java）" if args.dry_run else "（Java 入账 + 对账 + 存证）"))
    return 0


# ==================== daily ====================

def run_daily(args):
    overrides = param_overrides(args)
    codes = [c.strip() for c in args.codes.split(",") if c.strip()] or DEFAULT_CODES[args.strategy]
    api = PaperApi(args.trade_url, args.entry_url, args.portfolio, args.account, args.operator)
    detail_now = api.portfolio()
    data_codes = list(dict.fromkeys(codes + held_codes(detail_now)))
    instruments, daily, bench_bars, all_dates = load_market(args, data_codes)
    day = date.fromisoformat(args.date) if args.date else all_dates[-1]
    if day not in all_dates:
        print(f"[ERROR] {day} 无行情（最新有行情日 {all_dates[-1]}）；请先运行行情采集"); return 2
    out_dir = args.out if os.path.isabs(args.out) else os.path.join(HERE, args.out)
    os.makedirs(out_dir, exist_ok=True)
    state_file = os.path.join(out_dir, "state.json")
    st = {}
    if os.path.exists(state_file):
        st = json.load(open(state_file, encoding="utf-8"))
    if st.get("last_run_date") == day.isoformat():
        print(f"[daily] {day} 已运行过（state.last_run_date 相同），跳过"); return 0
    saved_state = st.get("strategy_state") or {}
    strategy_fn, sstate = build_strategy(args.strategy, codes, bench_bars, overrides.get(args.strategy) or {})
    if saved_state.get("step") is not None:
        sstate["step"] = saved_state["step"]
    if saved_state.get("last_rebalance") is not None:
        sstate["last_rebalance"] = saved_state["last_rebalance"]
    plan = st.get("pending_orders") or []
    results, fills, decisions = [], [], []
    if plan and args.dry_run:
        print("[ERROR] daily 暂不支持 --dry-run（请用 backfill --dry-run 验证）"); return 2
    if plan:
        signal_day = daily_signal_day(st.get("last_run_date"), all_dates, day)
        execute_plan(api, plan, day, daily, instruments, results, signal_day=signal_day)
        for r in results:
            fills.append(r)
            decisions.append({"date": day.isoformat(), "event": "execution", "detail": r})
    detail = api.portfolio()
    account = account_from_detail(detail)
    ps = PaperSim(daily, instruments, account)
    prices = {c: b.close for c in codes if (b := day_bar(daily, c, day)) is not None}
    before = len(sstate["decisions"])
    strategy_fn(ps, day, datetime.combine(day, dtime(14, 55)), prices)
    for d in sstate["decisions"][before:]:
        decisions.append(d)
    new_plan = ps.orders
    eq = local_equity(account, daily, day, cash_override=D(str(detail.get("cash") or "0")))
    if not args.dry_run:
        api.unlock_positions(day)  # PHASE2-12 T+1 日终解锁
    finalize_out = {}
    if fills and not args.no_finalize:
        print("[daily] 等待 entry 记账并完成对账/存证 ...")
        finalize_out = finalize(api)
    new_st = {
        "strategy": args.strategy, "params": sstate.get("params"), "account_id": args.account,
        "portfolio_id": args.portfolio, "last_run_date": day.isoformat(),
        "strategy_state": {"step": sstate.get("step"), "last_rebalance": sstate.get("last_rebalance")},
        "pending_orders": new_plan,
        "history": (st.get("history") or [])[-30:] + [{"date": day.isoformat(), "executed": len(fills),
                                                       "new_plan": new_plan}],
    }
    tmp = state_file + ".tmp"
    with open(tmp, "w", encoding="utf-8") as fh:
        json.dump(new_st, fh, ensure_ascii=False, indent=2)
    os.replace(tmp, state_file)
    run_row = {"date": day.isoformat(), "executed": results, "new_plan": new_plan,
               "equity": f"{eq:.2f}", "cash": str(detail.get("cash")), "decisions": decisions,
               "finalization": finalize_out}
    os.makedirs(os.path.join(out_dir, "runs"), exist_ok=True)
    with open(os.path.join(out_dir, "runs", f"{day.isoformat()}.json"), "w", encoding="utf-8") as fh:
        json.dump(run_row, fh, ensure_ascii=False, indent=2)
    print(f"[daily] {day}：执行 {len([r for r in results if r.get('status') in ('ACCEPTED', 'FILLED', 'PARTIALLY_FILLED')])} 笔；下一日计划 {[(o['side'], o['code'], o['qty']) for o in new_plan][:6]}；权益 {eq:.2f}")
    if finalize_out:
        print("[daily] finalize:", json.dumps(finalize_out, ensure_ascii=False)[:700])
    print("[PASS] daily 完成（计划已保存到 state.json）")
    return 0


def main():
    args = parse_args()
    if args.mode == "backfill":
        return run_backfill(args)
    return run_daily(args)


if __name__ == "__main__":
    raise SystemExit(main())
