"""PHASE2-08 信号与策略回测（真实行情；纯标准库）。

用法（在 trade-sim/ 目录执行；先启动 trade 9040 且行情已采集）：
    python3 run_strategy.py                              # 默认 ETF 动量轮动，最近 120 交易日
    python3 run_strategy.py --strategy all               # 三个策略 + 基准对比
    python3 run_strategy.py --strategy etf_momentum --top-n 3 --rebalance-days 5
    python3 run_strategy.py --strategy ma_cross --ma-short 5 --ma-long 20
    python3 run_strategy.py --strategy rsi_reversal --rsi-n 14 --buy-below 35 --sell-above 65

口径：
- 数据源 /market/**（日线未复权；基准指数日线）；策略只使用 <= 当日 的数据（防未来函数）；
- 收盘后生成订单、下一交易日开盘成交（Simulator 市价单）；T+1 / 100 股整手 / 真实费用 / 成交量参与率；
- 回测区间 = 最近 --days 个交易日；指标预热用更早的日线（不计入区间）；
- 输出 out-strategy/<strategy>/：summary.json、equity.csv、fills.csv、realized_trades.csv、
  decisions.csv、events.jsonl；--strategy all 另输出 comparison.json、comparison.csv、equity_compare.csv。
"""
from __future__ import annotations

import argparse
import csv
import json
import os
from datetime import date, timedelta
from decimal import Decimal

from backtest import CollectEmitter, compute_summary, write_products
from market_data import (DEFAULT_BASE_URL, MarketDataError, fetch_daily_bars, fetch_index_bars,
                         fetch_instrument)
from strategies import STRATEGY_LABELS, build_strategy
from trade_sim import Account, Simulator

D = Decimal
HERE = os.path.dirname(os.path.abspath(__file__))
ETF_CODES = ["510300", "510050", "510500", "159915", "159919", "588000", "512880", "512690", "159949", "512100"]
DEFAULT_CODES = {"etf_momentum": ETF_CODES, "ma_cross": ["510300"], "rsi_reversal": ["510300"]}


def parse_args():
    p = argparse.ArgumentParser(description="PHASE2-08 信号与策略回测（真实行情）")
    p.add_argument("--strategy", default="etf_momentum",
                   help="etf_momentum（默认）/ ma_cross / rsi_reversal / all")
    p.add_argument("--days", type=int, default=120, help="回测交易日数（默认 120，约半年）")
    p.add_argument("--codes", default="", help="标的代码，逗号分隔；默认按策略：etf_momentum=10 只宽基/风格 ETF，其余=510300")
    p.add_argument("--benchmark", default="000300", help="基准指数（默认 000300 沪深300）")
    p.add_argument("--base-url", default=DEFAULT_BASE_URL)
    p.add_argument("--cash", default="200000", help="初始资金（默认 200000）")
    p.add_argument("--participation-rate", default="0.10", help="单日成交量参与率（默认 0.10）")
    p.add_argument("--out", default="out-strategy", help="输出根目录（默认 out-strategy）")
    p.add_argument("--top-n", type=int, default=None, help="动量策略持仓数（默认 3）")
    p.add_argument("--momentum-days", type=int, default=None, help="动量回看天数（默认 20）")
    p.add_argument("--rebalance-days", type=int, default=None, help="调仓间隔交易日（默认 5）")
    p.add_argument("--ma-short", type=int, default=None, help="短均线（ma_cross 默认 5）")
    p.add_argument("--ma-long", type=int, default=None, help="长均线（ma_cross 默认 20；etf_momentum 的 ma_days）")
    p.add_argument("--rsi-n", type=int, default=None, help="RSI 周期（默认 14）")
    p.add_argument("--buy-below", type=float, default=None, help="RSI 买入阈值（默认 35）")
    p.add_argument("--sell-above", type=float, default=None, help="RSI 卖出阈值（默认 65）")
    p.add_argument("--stop-loss", type=float, default=None, help="止损阈值（如 0.06=6%%；默认按策略）")
    p.add_argument("--take-profit", type=float, default=None, help="止盈阈值（如 0.20=20%%；默认按策略）")
    p.add_argument("--no-market-filter", action="store_true", help="关闭 etf_momentum 的大盘 MA 过滤")
    return p.parse_args()


def param_overrides(args):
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
    return {"etf_momentum": mom, "ma_cross": ma, "rsi_reversal": rsi}


def main():
    args = parse_args()
    if args.strategy == "all":
        names = list(DEFAULT_CODES)
    elif args.strategy in DEFAULT_CODES:
        names = [args.strategy]
    else:
        print(f"[ERROR] 未知策略 {args.strategy}（可选：etf_momentum / ma_cross / rsi_reversal / all）")
        return 2
    overrides = param_overrides(args)
    codes_override = [c.strip() for c in args.codes.split(",") if c.strip()] or None
    codes_by_strategy = {n: (codes_override or DEFAULT_CODES[n]) for n in names}
    all_codes = list(dict.fromkeys(c for n in names for c in codes_by_strategy[n]))

    end = date.today()
    days_req = max(args.days, 1)
    probe_start = end - timedelta(days=int(days_req * 2.0) + 60)
    try:
        instruments = {c: fetch_instrument(args.base_url, c) for c in all_codes}
        daily = {c: fetch_daily_bars(args.base_url, c, probe_start, end) for c in all_codes}
        bench_bars = fetch_index_bars(args.base_url, args.benchmark, probe_start, end)
    except MarketDataError as exc:
        print(f"[ERROR] {exc}")
        return 2
    all_dates = sorted({b.trade_date for rows in daily.values() for b in rows})
    if not all_dates:
        print("[ERROR] 没有可用行情（请先采集行情并确认 --base-url）")
        return 2
    days = all_dates[-days_req:]
    if len(days) < days_req:
        print(f"[WARN] 可用交易日仅 {len(days)} 个（请求 {days_req}）")
    bench_map = {b.trade_date: b.close for b in bench_bars}
    bench_closes = []
    last = None
    for d in days:
        if d in bench_map:
            last = bench_map[d]
        bench_closes.append(last)
    if any(c is None for c in bench_closes):
        print(f"[ERROR] 基准 {args.benchmark} 缺少区间数据")
        return 2

    out_root = args.out if os.path.isabs(args.out) else os.path.join(HERE, args.out)
    initial = D(str(args.cash))
    summaries = []
    eq_series = {}
    latest = {}
    for name in names:
        codes = codes_by_strategy[name]
        strategy_fn, state = build_strategy(name, codes, bench_bars, overrides.get(name) or {})
        account = Account("SIM-STRAT", initial)
        emitter = CollectEmitter()
        bars = {c: daily[c] for c in codes}
        sim = Simulator(account, {c: instruments[c] for c in codes}, bars, emitter,
                        participation_rate=D(str(args.participation_rate)))
        sim.run(strategy_fn, days)
        # 恒等式校验（现金）
        buy_amt = sum((f.amount for f in sim.fills if f.side == "BUY"), D("0"))
        sell_amt = sum((f.amount for f in sim.fills if f.side == "SELL"), D("0"))
        cash_expected = initial - buy_amt + sell_amt - account.total_fee
        cash_diff = account.cash - cash_expected
        if cash_diff != 0:
            print(f"[ERROR] {name} 现金恒等式不平: {cash_diff}")
            return 1
        summary, realized, _ = compute_summary(
            name, STRATEGY_LABELS.get(name, name), state["params"], days, initial, emitter.days,
            sim.fills, sim.orders, state["decisions"], bench_closes, args.benchmark)
        write_products(os.path.join(out_root, name), summary, days, emitter.days, sim.fills,
                       realized, state["decisions"], emitter.events, bench_closes, initial)
        summaries.append(summary)
        eq_series[name] = [float(D(str(r["equity"]))) for r in emitter.days]
        sig = [d for d in state["decisions"] if d["event"] == "rebalance_signal"]
        latest[name] = {
            "date": sig[-1]["date"] if sig else None,
            "selected": sig[-1].get("selected") if sig else None,
            "risk_off": sig[-1].get("risk_off") if sig else None,
            "last_orders": [d for d in state["decisions"] if d["event"] == "orders"][-1:] if any(d["event"] == "orders" for d in state["decisions"]) else [],
        }
        print(f"[{name}] 区间 {days[0]}~{days[-1]}（{len(days)} 日） 收益 {summary['total_return']*100:.2f}% "
              f"基准 {summary['benchmark_total_return']*100:.2f}% 最大回撤 {summary['max_drawdown']*100:.2f}% "
              f"Sharpe {summary['sharpe']} 成交 {summary['fills']} 笔 胜率 {summary['win_rate']} "
              f"-> {os.path.join(out_root, name)}")

    # 汇总对比（无论单策略还是 all 都输出）
    os.makedirs(out_root, exist_ok=True)
    with open(os.path.join(out_root, "comparison.json"), "w", encoding="utf-8") as fh:
        json.dump({"window": {"start": days[0].isoformat(), "end": days[-1].isoformat(), "trading_days": len(days)},
                   "benchmark": args.benchmark, "initial_cash": f"{float(initial):.2f}",
                   "latest": latest, "summaries": summaries}, fh, ensure_ascii=False, indent=2)
    cols = ["strategy", "label", "total_return", "benchmark_total_return", "excess_return",
            "annualized_return", "max_drawdown", "sharpe", "calmar", "exposure", "turnover",
            "fees_total", "fills", "closed_trades", "win_rate", "profit_factor", "final_equity"]
    with open(os.path.join(out_root, "comparison.csv"), "w", newline="", encoding="utf-8") as fh:
        w = csv.writer(fh)
        w.writerow(cols)
        for s in summaries:
            w.writerow([s.get(c) if s.get(c) is not None else "" for c in cols])
    init_f = float(initial)
    b0 = float(bench_closes[0])
    with open(os.path.join(out_root, "equity_compare.csv"), "w", newline="", encoding="utf-8") as fh:
        w = csv.writer(fh)
        w.writerow(["date"] + names + ["benchmark"])
        for i, d in enumerate(days):
            row = [d.isoformat()] + [f"{(eq_series[n][i] / init_f * 100):.4f}" for n in names]
            row.append(f"{(float(bench_closes[i]) / b0 * 100):.4f}")
            w.writerow(row)

    print("\n===== 策略对比（%s ~ %s，基准 %s）=====" % (days[0], days[-1], args.benchmark))
    print(f"{'策略':<14}{'总收益':>9}{'基准收益':>10}{'超额':>9}{'最大回撤':>10}{'Sharpe':>8}{'成交笔数':>9}{'胜率':>8}")
    for s in summaries:
        tr = s.get("total_return") or 0
        br = s.get("benchmark_total_return") or 0
        er = s.get("excess_return") or 0
        md = s.get("max_drawdown") or 0
        sh = s.get("sharpe")
        wr = s.get("win_rate")
        print(f"{s['strategy']:<14}{tr*100:>8.2f}%{br*100:>9.2f}%{er*100:>8.2f}%{md*100:>9.2f}%"
              f"{(f'{sh:.2f}' if sh is not None else '-'):>8}{s.get('fills',0):>9}{(f'{wr*100:.1f}%' if wr is not None else '-'):>8}")
    print("\n输出目录:", out_root)
    print("最新决策:", json.dumps(latest, ensure_ascii=False)[:800])
    print("\n[PASS] 策略回测完成（真实行情，现金恒等式差额 0）")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
