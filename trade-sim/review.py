"""模拟交易复核工具：汇总 / 成交流水 / 事件统计 / 按标的汇总。

用法：
    python3 review.py            # 默认展示首尾各 5 笔（合成回放 out/）
    python3 review.py --n 10     # 展示首尾各 10 笔
    python3 review.py --dir out-real   # 真实行情回放结果
"""
from __future__ import annotations

import argparse
import collections
import csv
import json
import os

HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.join(HERE, "out")


def load_summary():
    with open(os.path.join(OUT, "summary.json"), encoding="utf-8") as fh:
        return json.load(fh)


def load_blotter():
    with open(os.path.join(OUT, "blotter.csv"), encoding="utf-8") as fh:
        return list(csv.DictReader(fh))


def load_event_types():
    counter = collections.Counter()
    with open(os.path.join(OUT, "events.jsonl"), encoding="utf-8") as fh:
        for line in fh:
            if line.strip():
                counter[json.loads(line)["type"]] += 1
    return counter


def print_rows(rows):
    header = f"{'成交号':<22}{'日期':<12}{'代码':<8}{'方向':<6}{'价格':>8}{'数量':>7}{'金额':>12}{'费用':>9}"
    print(header)
    print("-" * len(header))
    for r in rows:
        print(f"{r['fill_id']:<22}{r['trade_date']:<12}{r['code']:<8}{r['side']:<6}"
              f"{r['price']:>8}{r['qty']:>7}{r['amount']:>12}{r['total_fee']:>9}")


def per_code(rows):
    stats = collections.defaultdict(lambda: {"buy": 0, "sell": 0, "buy_amt": 0.0, "sell_amt": 0.0, "fee": 0.0})
    for r in rows:
        s = stats[r["code"]]
        side = r["side"].lower()
        s[side] += 1
        s[f"{side}_amt"] += float(r["amount"])
        s["fee"] += float(r["total_fee"])
    print(f"{'代码':<8}{'买入笔':>7}{'卖出笔':>7}{'买入金额':>14}{'卖出金额':>14}{'费用':>10}")
    print("-" * 62)
    for code, s in stats.items():
        print(f"{code:<8}{s['buy']:>7}{s['sell']:>7}{s['buy_amt']:>14.2f}{s['sell_amt']:>14.2f}{s['fee']:>10.2f}")


def main():
    global OUT
    parser = argparse.ArgumentParser()
    parser.add_argument("--n", type=int, default=5, help="展示首尾各 N 笔")
    parser.add_argument("--dir", default="out", help="结果目录（out=合成回放；out-real=真实行情回放）")
    args = parser.parse_args()
    OUT = args.dir if os.path.isabs(args.dir) else os.path.join(HERE, args.dir)

    summary = load_summary()
    rows = load_blotter()
    events = load_event_types()

    orders = summary.get("orders")
    trading_days = summary.get("trading_days") or summary.get("window", {}).get("trading_days")
    rejected = summary.get("rejected_orders", (orders or {}).get("rejected", 0))
    pending = summary.get("pending_orders", (orders or {}).get("pending", 0))

    print("=" * 72)
    print("模拟交易复核报告")
    print("=" * 72)
    print(f"数据源        : {summary.get('data_source', '合成行情（随机游走）')}")
    print(f"交易日数      : {trading_days}")
    print(f"成交笔数      : {summary['fills']}（买 {summary['buy_fills']} / 卖 {summary['sell_fills']}）")
    if orders:
        print(f"订单统计      : 市价 {orders['market']} / 限价 {orders['limit']} / 已成交 {orders['filled']} / 部分成交 {orders['partially_filled']} / 撤单 {orders['cancelled']}")
    print(f"被拒订单      : {rejected}")
    print(f"未处理订单    : {pending}")
    print(f"初始资金      : {summary['initial_cash']}")
    print(f"期末现金      : {summary['cash']}")
    print(f"持仓市值      : {summary['market_value']}")
    print(f"已实现毛收益  : {summary['realized_gross']}")
    print(f"费用合计      : {summary['total_fee']}")
    print(f"浮动盈亏      : {summary['unrealized_pnl']}")
    print(f"期末权益      : {summary['equity']}")
    print(f"现金校验差额  : {summary['cash_diff']}")
    print(f"权益校验差额  : {summary['equity_diff']}")
    print(f"事件统计      : {dict(events)}")

    print("\n" + "=" * 72)
    print(f"成交明细（首 {args.n} 笔）")
    print("=" * 72)
    print_rows(rows[: args.n])

    print("\n" + "=" * 72)
    print(f"成交明细（末 {args.n} 笔）")
    print("=" * 72)
    print_rows(rows[-args.n:])

    print("\n" + "=" * 72)
    print("按标的汇总")
    print("=" * 72)
    per_code(rows)


if __name__ == "__main__":
    main()
