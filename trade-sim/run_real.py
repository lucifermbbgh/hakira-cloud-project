"""交易模拟器：真实行情回放（PHASE2-01 收尾）。

用法（在 trade-sim/ 目录执行）：
    python3 run_real.py                         # 默认最近 7 个交易日、日线、5 个标的
    python3 run_real.py --days 7 --codes 600000,510300
    python3 run_real.py --interval minute       # 5 分钟线（仅覆盖已采集的标的/区间）
    python3 run_real.py --participation-rate 0.0001   # 观察部分成交

数据源：trade 服务 /market/**（先启动 trade 9040 且行情已采集）。
输出：<out>/events.jsonl、blotter.csv、summary.json；--out 默认 out-real（不覆盖合成回放 out/）。
"""
from __future__ import annotations

import argparse
import csv
import json
import os
from datetime import date, datetime, timedelta
from decimal import Decimal

from market_data import (DEFAULT_BASE_URL, MarketDataError, fetch_daily_bars, fetch_instrument,
                         fetch_minute_bars, last_n_trading_days)
from trade_sim import Account, Simulator, EventEmitter, money, round_to_tick

D = Decimal
HERE = os.path.dirname(os.path.abspath(__file__))
DEFAULT_CODES = "600000,510300,000001,159915,512880"


def parse_args():
    parser = argparse.ArgumentParser(description="交易模拟器：真实行情回放（PHASE2-01）")
    parser.add_argument("--days", type=int, default=7,
                        help="回放交易日数（默认 7；量化高频定位，不必拉满长历史）")
    parser.add_argument("--codes", default=DEFAULT_CODES, help="标的代码，逗号分隔")
    parser.add_argument("--base-url", default=DEFAULT_BASE_URL, help="trade 服务地址（/market/** 只读）")
    parser.add_argument("--interval", choices=["daily", "minute"], default="daily",
                        help="行情粒度：daily（默认）/ minute（分钟线）")
    parser.add_argument("--minute-interval", type=int, default=5, help="分钟线周期（1/5/15/30/60，默认 5）")
    parser.add_argument("--cash", default="200000", help="初始资金（默认 200000）")
    parser.add_argument("--participation-rate", default="0.10",
                        help="单日最大成交量占当日成交量的比例（默认 0.10；0 表示不约束）")
    parser.add_argument("--out", default="out-real", help="输出目录（默认 out-real）")
    return parser.parse_args()


def build_strategy(codes):
    """演示策略：有可用持仓就卖、否则买；部分标的用限价单（±0.5%），其余用市价单。

    每个交易日开盘前，把挂了超过 1 个交易日仍未成交的限价单撤销（ORDER_CANCELLED / TIMEOUT）。
    """
    def strategy(sim: Simulator, day: date, now: datetime, prices: dict):
        for order in list(sim.pending):
            if order.order_type == "LIMIT" and order.created_date is not None and order.created_date < day:
                sim.cancel_order(order.order_id, now, reason="TIMEOUT")
        for idx, code in enumerate(codes):
            if code not in prices:
                continue
            inst = sim.instruments[code]
            lot = inst.lot_size * 10
            pos = sim.account.position(code)
            use_limit = (idx % 2 == 1)
            if pos.qty_available >= lot:
                if use_limit:
                    price = round_to_tick(prices[code] * D("1.005"), inst.tick_size)
                    sim.new_order(code, "SELL", lot, now, order_type="LIMIT", price=price)
                else:
                    sim.new_order(code, "SELL", lot, now)
            else:
                if use_limit:
                    price = round_to_tick(prices[code] * D("0.995"), inst.tick_size)
                    sim.new_order(code, "BUY", lot, now, order_type="LIMIT", price=price)
                else:
                    sim.new_order(code, "BUY", lot, now)
    return strategy


def load_market(args, codes, end, probe_start):
    """取标的元数据与行情；返回 (instruments, bars, days, source_label)。"""
    instruments = {}
    for code in codes:
        instruments[code] = fetch_instrument(args.base_url, code)
    daily_by_code = {}
    for code in codes:
        daily_by_code[code] = fetch_daily_bars(args.base_url, code, probe_start, end)
    days = last_n_trading_days(daily_by_code, args.days)
    if not days:
        raise MarketDataError("没有可用行情（请先在 trade 服务完成行情采集，或检查 --base-url）")
    window_start, window_end = days[0], days[-1]
    bars = {}
    if args.interval == "daily":
        for code in codes:
            bars[code] = [b for b in daily_by_code[code] if window_start <= b.trade_date <= window_end]
        source = f"market_daily_bar（/market/bars/daily，未复权，{args.base_url}）"
    else:
        for code in codes:
            day_map = {b.trade_date: b for b in daily_by_code[code]}
            rows = []
            for d in days:
                minute_rows = fetch_minute_bars(args.base_url, code, d, args.minute_interval)
                pc = day_map[d].pre_close if day_map.get(d) else None
                for b in minute_rows:
                    b.pre_close = pc
                rows.extend(minute_rows)
            bars[code] = rows
        source = f"market_minute_bar（{args.minute_interval} 分钟，{args.base_url}）"
    return instruments, bars, days, source


def main():
    args = parse_args()
    codes = [c.strip() for c in args.codes.split(",") if c.strip()]
    out = args.out if os.path.isabs(args.out) else os.path.join(HERE, args.out)
    os.makedirs(out, exist_ok=True)

    end = date.today()
    probe_start = end - timedelta(days=45)
    try:
        instruments, bars, days, source = load_market(args, codes, end, probe_start)
    except MarketDataError as exc:
        print(f"[ERROR] {exc}")
        raise SystemExit(2)

    account = Account("SIM-001", D(args.cash))
    emitter = EventEmitter(os.path.join(out, "events.jsonl"))
    sim = Simulator(account, instruments, bars, emitter,
                    participation_rate=D(args.participation_rate))
    strategy = build_strategy(codes)
    last_day = days[-1]

    def guarded(simulator, day, now, prices):
        if day == last_day:
            return   # 最后一天不再下新单，避免演示结束后残留挂单
        strategy(simulator, day, now, prices)

    sim.run(guarded, days)
    emitter.close()

    with open(os.path.join(out, "blotter.csv"), "w", newline="", encoding="utf-8") as fh:
        writer = csv.writer(fh)
        writer.writerow(["fill_id", "order_id", "trade_date", "time", "code", "side", "price",
                         "qty", "amount", "commission", "stamp_duty", "transfer_fee", "total_fee"])
        for f in sim.fills:
            writer.writerow([f.fill_id, f.order_id, f.trade_date, f.trade_time.strftime("%H:%M"),
                             f.code, f.side, f.price, f.qty, f.amount, f.commission,
                             f.stamp_duty, f.transfer_fee, f.total_fee])

    # 恒等式校验（口径同合成回放）
    last_prices = {}
    for code in codes:
        code_bars = [b for b in bars[code] if b.trade_date <= last_day]
        if code_bars:
            last_prices[code] = code_bars[-1].close
    cash = money(account.cash)
    market_value = account.market_value(last_prices)
    cost_value = account.cost_value()
    unrealized = money(market_value - cost_value)
    equity = money(cash + market_value)
    expected = money(account.initial_cash + account.realized_gross - account.total_fee + unrealized)
    equity_diff = money(equity - expected)
    buy_amount = sum((f.amount for f in sim.fills if f.side == "BUY"), D("0"))
    sell_amount = sum((f.amount for f in sim.fills if f.side == "SELL"), D("0"))
    cash_expected = money(account.initial_cash - buy_amount + sell_amount - account.total_fee)
    cash_diff = money(cash - cash_expected)
    pending = [o for o in sim.orders if o.status in ("NEW", "PARTIALLY_FILLED")]
    rejected = [o for o in sim.orders if o.status == "REJECTED"]
    cancelled = [o for o in sim.orders if o.status == "CANCELLED"]
    partial_orders = [o for o in sim.orders if 0 < o.filled_qty < o.qty]

    summary = {
        "data_source": source,
        "strategy": "demo（有可用持仓卖出、否则买入；部分标的限价单 ±0.5%，挂单超时撤销）",
        "window": {"start": days[0].isoformat(), "end": days[-1].isoformat(), "trading_days": len(days)},
        "codes": codes,
        "participation_rate": str(args.participation_rate),
        "orders": {
            "total": len(sim.orders),
            "market": sum(1 for o in sim.orders if o.order_type == "MARKET"),
            "limit": sum(1 for o in sim.orders if o.order_type == "LIMIT"),
            "filled": sum(1 for o in sim.orders if o.status == "FILLED"),
            "partially_filled": sum(1 for o in sim.orders if o.status == "PARTIALLY_FILLED"),
            "cancelled": len(cancelled),
            "rejected": len(rejected),
            "pending": len(pending),
        },
        "fills": len(sim.fills),
        "buy_fills": sum(1 for f in sim.fills if f.side == "BUY"),
        "sell_fills": sum(1 for f in sim.fills if f.side == "SELL"),
        "partial_fill_orders": len(partial_orders),
        "initial_cash": str(account.initial_cash),
        "cash": str(cash),
        "market_value": str(market_value),
        "cost_value": str(cost_value),
        "unrealized_pnl": str(unrealized),
        "realized_gross": str(money(account.realized_gross)),
        "total_fee": str(money(account.total_fee)),
        "net_pnl": str(money(account.realized_gross - account.total_fee + unrealized)),
        "equity": str(equity),
        "equity_expected": str(expected),
        "equity_diff": str(equity_diff),
        "cash_expected": str(cash_expected),
        "cash_diff": str(cash_diff),
        "positions": {c: {"qty": p.qty_total, "cost": str(money(p.cost_amount))}
                      for c, p in account.positions.items() if p.qty_total},
    }
    with open(os.path.join(out, "summary.json"), "w", encoding="utf-8") as fh:
        json.dump(summary, fh, ensure_ascii=False, indent=2)
    print(json.dumps(summary, ensure_ascii=False, indent=2))
    assert summary["fills"] > 0, "没有产生成交"
    assert summary["equity_diff"] == "0.00", f"权益恒等式不平: {summary['equity_diff']}"
    assert summary["cash_diff"] == "0.00", f"现金恒等式不平: {summary['cash_diff']}"
    assert account.cash >= 0, "现金为负"
    print("\n[PASS] 真实行情回放通过：现金/权益恒等式差额均为 0")


if __name__ == "__main__":
    main()
