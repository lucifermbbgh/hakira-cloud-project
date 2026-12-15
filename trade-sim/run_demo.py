"""P1 演示：用合成行情跑 100+ 笔模拟成交，校验账户/持仓/损益恒等式。

运行：python3 run_demo.py
输出：out/events.jsonl（事件流）、out/blotter.csv（成交单）、out/summary.json（校验结果）
"""
from __future__ import annotations

import csv
import json
import os
import random
from datetime import date, datetime, timedelta
from decimal import Decimal, ROUND_HALF_UP

from trade_sim import (Account, Bar, EventEmitter, Instrument, Simulator, money)

D = Decimal
HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.join(HERE, "out")


def build_instruments() -> dict:
    return {
        "600000": Instrument(
            code="600000", name="浦发银行", market="SSE", asset_class="STOCK",
            lot_size=100, tick_size=D("0.01"), price_limit_pct=D("10"), t_plus=1,
            commission_rate=D("0.000250"), commission_min=D("5.00"),
            stamp_duty_rate=D("0.0005"), transfer_fee_rate=D("0.00001"),
        ),
        "510300": Instrument(
            code="510300", name="沪深300ETF", market="SSE", asset_class="ETF",
            lot_size=100, tick_size=D("0.001"), price_limit_pct=D("10"), t_plus=1,
            commission_rate=D("0.000250"), commission_min=D("5.00"),
            stamp_duty_rate=D("0"), transfer_fee_rate=D("0"),
        ),
    }


def trading_days(start: date, count: int):
    days, cur = [], start
    while len(days) < count:
        if cur.weekday() < 5:
            days.append(cur)
        cur += timedelta(days=1)
    return days


def gen_bars(codes, days, seed=42):
    rnd = random.Random(seed)
    bases = {"600000": D("10.00"), "510300": D("4.000")}
    ticks = {"600000": D("0.01"), "510300": D("0.001")}
    result, price = {}, dict(bases)
    for code in codes:
        bars = []
        for day in days:
            change = D(str(round(rnd.uniform(-0.015, 0.015), 4)))
            price[code] = max(price[code] * (D("1") + change), D("1"))
            close = (price[code] / ticks[code]).quantize(D("1"), rounding=ROUND_HALF_UP) * ticks[code]
            price[code] = close
            bars.append(Bar(trade_date=day, time="15:00", open=close, high=close, low=close, close=close))
        result[code] = bars
    return result


def strategy(sim: Simulator, day: date, now: datetime, prices: dict):
    """极简策略：可用数量足够就卖，否则买，制造持续成交。"""
    for code in prices:
        inst = sim.instruments[code]
        lot = inst.lot_size * 10  # 1000 股/份
        pos = sim.account.position(code)
        if pos.qty_available >= lot:
            sim.new_order(code, "SELL", lot, now)
        else:
            sim.new_order(code, "BUY", lot, now)


def main():
    os.makedirs(OUT, exist_ok=True)
    instruments = build_instruments()
    days = trading_days(date(2026, 1, 5), 60)
    bars = gen_bars(list(instruments.keys()), days)

    account = Account("SIM-001", D("200000.00"))
    emitter = EventEmitter(os.path.join(OUT, "events.jsonl"))
    sim = Simulator(account, instruments, bars, emitter)
    last_day = days[-1]

    def guarded_strategy(simulator, day, now, prices):
        # 最后一天不再下新单，避免收盘后残留未成交订单
        if day == last_day:
            return
        strategy(simulator, day, now, prices)

    sim.run(guarded_strategy, days)
    emitter.close()

    # 成交单
    with open(os.path.join(OUT, "blotter.csv"), "w", newline="", encoding="utf-8") as fh:
        writer = csv.writer(fh)
        writer.writerow(["fill_id", "order_id", "trade_date", "time", "code", "side", "price",
                         "qty", "amount", "commission", "stamp_duty", "transfer_fee", "total_fee"])
        for f in sim.fills:
            writer.writerow([f.fill_id, f.order_id, f.trade_date, f.trade_time.strftime("%H:%M"),
                             f.code, f.side, f.price, f.qty, f.amount, f.commission,
                             f.stamp_duty, f.transfer_fee, f.total_fee])

    # 恒等式校验
    last_prices = {code: bars[code][-1].close for code in bars}
    cash = money(account.cash)
    market_value = account.market_value(last_prices)
    cost_value = account.cost_value()
    unrealized = money(market_value - cost_value)
    equity = money(cash + market_value)
    expected = money(account.initial_cash + account.realized_gross - account.total_fee + unrealized)
    diff = money(equity - expected)

    buy_amount = sum((f.amount for f in sim.fills if f.side == "BUY"), D("0"))
    sell_amount = sum((f.amount for f in sim.fills if f.side == "SELL"), D("0"))
    cash_expected = money(account.initial_cash - buy_amount + sell_amount - account.total_fee)
    cash_diff = money(cash - cash_expected)
    pending = [o for o in sim.orders if o.status in ("NEW", "PARTIALLY_FILLED")]
    rejected = [o for o in sim.orders if o.status == "REJECTED"]

    summary = {
        "trading_days": len(days),
        "fills": len(sim.fills),
        "buy_fills": sum(1 for f in sim.fills if f.side == "BUY"),
        "sell_fills": sum(1 for f in sim.fills if f.side == "SELL"),
        "rejected_orders": len(rejected),
        "pending_orders": len(pending),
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
        "equity_diff": str(diff),
        "cash_expected": str(cash_expected),
        "cash_diff": str(cash_diff),
        "positions": {c: {"qty": p.qty_total, "cost": str(money(p.cost_amount))}
                      for c, p in account.positions.items() if p.qty_total},
    }
    with open(os.path.join(OUT, "summary.json"), "w", encoding="utf-8") as fh:
        json.dump(summary, fh, ensure_ascii=False, indent=2)

    print(json.dumps(summary, ensure_ascii=False, indent=2))
    assert summary["fills"] >= 100, "成交笔数不足 100"
    assert summary["equity_diff"] == "0.00", f"权益恒等式不平: {summary['equity_diff']}"
    assert summary["cash_diff"] == "0.00", f"现金恒等式不平: {summary['cash_diff']}"
    assert summary["pending_orders"] == 0, "存在未处理订单"
    assert account.cash >= 0, "现金为负"
    print("\n[PASS] 恒等式校验通过：成交 >= 100，现金/权益差额均为 0")


if __name__ == "__main__":
    main()
