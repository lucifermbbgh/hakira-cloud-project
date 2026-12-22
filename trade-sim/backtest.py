"""PHASE2-08 回测统计与产物输出（纯标准库）。"""
from __future__ import annotations

import csv
import json
import math
import os
from collections import defaultdict
from decimal import Decimal, ROUND_HALF_UP

D = Decimal


class CollectEmitter:
    """收集模拟器事件（不落盘），供回测统计使用。"""

    def __init__(self):
        self.events = []
        self.days = []

    def emit(self, event_type, occurred_at, data):
        occurred = occurred_at.isoformat() if hasattr(occurred_at, "isoformat") else str(occurred_at)
        self.events.append({"type": event_type, "occurredAt": occurred, "data": data})
        if event_type == "DAY_SETTLED":
            self.days.append(dict(data))
        return None

    def close(self):
        pass


def _money(v):
    return D(str(v)).quantize(D("0.01"), rounding=ROUND_HALF_UP)


def round_trips(fills):
    """按移动平均成本归因卖出盈亏：pnl = 卖出金额 - 结转成本 - 卖出费用（买入费用不摊入单笔，但计入总费用）。"""
    qty = defaultdict(int)
    cost = defaultdict(lambda: D("0.00"))
    out = []
    for f in fills:
        if f.side == "BUY":
            qty[f.code] += f.qty
            cost[f.code] += f.amount
            continue
        q = qty[f.code]
        if q <= 0:
            continue
        basis = (cost[f.code] * D(f.qty) / D(q)).quantize(D("0.01"), rounding=ROUND_HALF_UP)
        pnl = f.amount - basis - f.total_fee
        out.append({
            "date": f.trade_date.isoformat(), "code": f.code, "qty": f.qty, "price": str(f.price),
            "amount": str(_money(f.amount)), "fee": str(_money(f.total_fee)),
            "cost_basis": str(_money(basis)), "pnl": str(_money(pnl)),
        })
        qty[f.code] = q - f.qty
        cost[f.code] -= basis
    return out


def max_drawdown(series):
    """series: [(date, float)]；返回 (maxdd, peak_date, trough_date)。"""
    peak = None
    peak_date = None
    worst = 0.0
    dd_peak = None
    dd_trough = None
    for day, value in series:
        if peak is None or value > peak:
            peak = value
            peak_date = day
        if peak and peak > 0:
            cur = value / peak - 1
            if cur < worst:
                worst = cur
                dd_peak, dd_trough = peak_date, day
    return worst, dd_peak, dd_trough


def _return_stats(returns):
    n = len(returns)
    if n == 0:
        return {"volatility": None, "sharpe": None}
    mean = sum(returns) / n
    std = math.sqrt(sum((r - mean) ** 2 for r in returns) / (n - 1)) if n > 1 else 0.0
    vol = std * math.sqrt(252)
    sharpe = (mean / std * math.sqrt(252)) if std > 1e-12 else None
    return {"volatility": vol, "sharpe": sharpe}


def compute_summary(strategy, label, params, days, initial_cash, day_rows, fills, orders,
                    decisions, benchmark_closes, benchmark_code):
    """day_rows: DAY_SETTLED data（date/cash/equity/positions）；benchmark_closes: 与 days 对齐的收盘价。"""
    n = len(days)
    init = float(initial_cash)
    eqs = [float(D(str(r["equity"]))) for r in day_rows]
    cashs = [float(D(str(r["cash"]))) for r in day_rows]
    exposures = [(eq - c) / eq if eq > 0 else 0.0 for eq, c in zip(eqs, cashs)]
    equity_series = [(d.isoformat(), v) for d, v in zip(days, eqs)]
    maxdd, dd_peak, dd_trough = max_drawdown(equity_series)
    rets = []
    prev = init
    for v in eqs:
        rets.append(v / prev - 1)
        prev = v
    stats = _return_stats(rets)
    total_return = eqs[-1] / init - 1 if eqs else 0.0
    annualized = (eqs[-1] / init) ** (252 / n) - 1 if n > 0 and eqs and eqs[-1] > 0 else None

    bench = [float(x) for x in benchmark_closes if x is not None]
    bench_total = (bench[-1] / bench[0] - 1) if len(bench) >= 2 else None
    bench_dd = None
    bench_sharpe = None
    if len(bench) >= 2:
        bench_dd, _, _ = max_drawdown([(d.isoformat(), v) for d, v in zip(days, bench)])
        b_rets = [bench[i] / bench[i - 1] - 1 for i in range(1, len(bench))]
        bench_sharpe = _return_stats(b_rets)["sharpe"]

    realized = round_trips(fills)
    pnls = [float(D(r["pnl"])) for r in realized]
    wins = [p for p in pnls if p > 0]
    losses = [p for p in pnls if p < 0]
    win_rate = len(wins) / len(pnls) if pnls else None
    profit_factor = (sum(wins) / abs(sum(losses))) if losses and abs(sum(losses)) > 1e-9 else None
    total_fee = sum(float(f.total_fee) for f in fills)
    traded = sum(float(f.amount) for f in fills)
    mean_equity = sum(eqs) / n if n else init
    rejected = [o for o in orders if o.status == "REJECTED"]
    pending = [o for o in orders if o.status in ("NEW", "PARTIALLY_FILLED")]

    def _r(x, k=6):
        return None if x is None else round(x, k)

    summary = {
        "strategy": strategy,
        "label": label,
        "params": params,
        "window": {"start": days[0].isoformat(), "end": days[-1].isoformat(), "trading_days": n},
        "initial_cash": f"{init:.2f}",
        "final_equity": f"{eqs[-1]:.2f}" if eqs else None,
        "total_return": _r(total_return),
        "annualized_return": _r(annualized),
        "benchmark_code": benchmark_code,
        "benchmark_total_return": _r(bench_total),
        "excess_return": _r(total_return - bench_total) if bench_total is not None else None,
        "max_drawdown": _r(maxdd),
        "max_drawdown_peak": dd_peak,
        "max_drawdown_trough": dd_trough,
        "benchmark_max_drawdown": _r(bench_dd),
        "volatility": _r(stats["volatility"]),
        "sharpe": _r(stats["sharpe"]),
        "calmar": _r(annualized / abs(maxdd)) if (annualized is not None and maxdd < 0) else None,
        "benchmark_sharpe": _r(bench_sharpe),
        "exposure": _r(sum(exposures) / n if n else None),
        "turnover": _r(traded / mean_equity) if mean_equity > 0 else None,
        "fees_total": f"{total_fee:.2f}",
        "fills": len(fills),
        "buy_fills": sum(1 for f in fills if f.side == "BUY"),
        "sell_fills": sum(1 for f in fills if f.side == "SELL"),
        "orders_total": len(orders),
        "orders_rejected": len(rejected),
        "orders_pending": len(pending),
        "closed_trades": len(realized),
        "win_rate": _r(win_rate),
        "avg_win": f"{(sum(wins) / len(wins)):.2f}" if wins else None,
        "avg_loss": f"{(sum(losses) / len(losses)):.2f}" if losses else None,
        "profit_factor": _r(profit_factor),
        "final_positions": day_rows[-1].get("positions") if day_rows else None,
        "last_decisions": decisions[-10:],
    }
    return summary, realized, rets


def _csv_write(path, header, rows):
    with open(path, "w", newline="", encoding="utf-8") as fh:
        w = csv.writer(fh)
        w.writerow(header)
        for row in rows:
            w.writerow(row)


def write_products(out_dir, summary, days, day_rows, fills, realized, decisions, events,
                   benchmark_closes, initial_cash):
    os.makedirs(out_dir, exist_ok=True)
    with open(os.path.join(out_dir, "summary.json"), "w", encoding="utf-8") as fh:
        json.dump(summary, fh, ensure_ascii=False, indent=2)
    init = float(initial_cash)
    bench0 = next((float(c) for c in benchmark_closes if c is not None), None)
    eq_rows = []
    for i, d in enumerate(days):
        eq = float(D(str(day_rows[i]["equity"])))
        cash = float(D(str(day_rows[i]["cash"])))
        b = benchmark_closes[i] if i < len(benchmark_closes) and benchmark_closes[i] is not None else None
        eq_rows.append([
            d.isoformat(), f"{eq:.2f}", f"{cash:.2f}",
            f"{(eq / init * 100):.4f}" if init > 0 else "",
            f"{(float(b) / bench0 * 100):.4f}" if (b is not None and bench0) else "",
            f"{float(b):.4f}" if b is not None else "",
            f"{((eq - cash) / eq):.4f}" if eq > 0 else "",
        ])
    _csv_write(os.path.join(out_dir, "equity.csv"),
               ["date", "equity", "cash", "strategy_nav", "benchmark_nav", "benchmark_close", "exposure"],
               eq_rows)
    _csv_write(os.path.join(out_dir, "fills.csv"),
               ["fill_id", "order_id", "trade_date", "time", "code", "side", "price", "qty", "amount",
                "commission", "stamp_duty", "transfer_fee", "total_fee"],
               [[f.fill_id, f.order_id, f.trade_date, f.trade_time.strftime("%H:%M"), f.code, f.side,
                 str(f.price), f.qty, str(f.amount), str(f.commission), str(f.stamp_duty),
                 str(f.transfer_fee), str(f.total_fee)] for f in fills])
    _csv_write(os.path.join(out_dir, "realized_trades.csv"),
               ["date", "code", "qty", "price", "amount", "fee", "cost_basis", "pnl"],
               [[r["date"], r["code"], r["qty"], r["price"], r["amount"], r["fee"], r["cost_basis"], r["pnl"]]
                for r in realized])
    with open(os.path.join(out_dir, "decisions.csv"), "w", newline="", encoding="utf-8") as fh:
        w = csv.writer(fh)
        w.writerow(["date", "event", "detail"])
        for d in decisions:
            detail = {k: v for k, v in d.items() if k not in ("date", "event")}
            w.writerow([d["date"], d["event"], json.dumps(detail, ensure_ascii=False)])
    with open(os.path.join(out_dir, "events.jsonl"), "w", encoding="utf-8") as fh:
        for e in events:
            fh.write(json.dumps(e, ensure_ascii=False) + "\n")
