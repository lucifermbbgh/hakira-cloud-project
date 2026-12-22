"""PHASE2-08 指标 / 回测口径 / 防未来函数 单测（纯标准库）。"""
from datetime import date, datetime
from decimal import Decimal

from backtest import max_drawdown, round_trips
from indicators import highest, lowest, momentum, rsi, sma
from strategies import DEFAULT_PARAMS, _bars_until, build_strategy
from trade_sim import Bar, Fill

D = Decimal


def test_indicators():
    assert sma([D("1"), D("2"), D("3"), D("4")], 2) == D("3.5")
    assert sma([D("1")], 2) is None
    assert momentum([D("100"), D("110"), D("121")], 2) == D("0.21")
    assert momentum([D("100")], 2) is None
    up = [D(x) for x in range(1, 30)]
    down = [D(30 - i) for i in range(30)]
    assert rsi(up, 14) == D("100")
    assert rsi(down, 14) == D("0")
    assert highest([D("1"), D("5"), D("3"), D("4")], 2) == D("5")  # 不含最新
    assert lowest([D("1"), D("5"), D("3"), D("4")], 2) == D("3")
    print("[PASS] 指标：SMA / 动量 / RSI / 区间高低点")


def test_no_lookahead():
    class Dummy:
        bars = {}

    sim = Dummy()
    sim.bars = {"X": [
        Bar(date(2026, 1, 5), "15:00", D("1"), D("1"), D("1"), D("1")),
        Bar(date(2026, 1, 6), "15:00", D("2"), D("2"), D("2"), D("2")),
        Bar(date(2026, 1, 8), "15:00", D("99"), D("99"), D("99"), D("99")),
    ]}
    got = _bars_until(sim, "X", date(2026, 1, 6))
    assert [b.close for b in got] == [D("1"), D("2")]
    # 1 月 8 日的数据只在 1 月 8 日及以后可见（策略调用时过滤 <= day）
    assert len(_bars_until(sim, "X", date(2026, 1, 7))) == 2
    assert len(_bars_until(sim, "X", date(2026, 1, 8))) == 3
    print("[PASS] 防未来函数：策略只能看到 trade_date <= day 的行情")


def test_round_trip_and_drawdown():
    dt = date(2026, 1, 5)
    tm = datetime(2026, 1, 5, 15, 0)
    buy = Fill("F1", "O1", "T", "510300", "BUY", D("10.00"), 100, D("1000.00"),
               D("5.00"), D("0.00"), D("0.00"), dt, tm)
    sell = Fill("F2", "O2", "T", "510300", "SELL", D("11.00"), 100, D("1100.00"),
                D("5.00"), D("0.00"), D("0.00"), dt, tm)
    realized = round_trips([buy, sell])
    assert len(realized) == 1 and realized[0]["pnl"] == "95.00", realized
    dd, peak, trough = max_drawdown([("d1", 100.0), ("d2", 120.0), ("d3", 90.0), ("d4", 110.0)])
    assert abs(dd - (-0.25)) < 1e-9 and peak == "d2" and trough == "d3", (dd, peak, trough)
    print("[PASS] 成交盈亏归因：11 元卖出 10 元成本扣 5 元费用 = +95；最大回撤 -25%")


def test_strategy_defaults():
    assert DEFAULT_PARAMS["etf_momentum"]["ma_days"] == 60
    fn, state = build_strategy("etf_momentum", ["510300", "159915"], [], {})
    assert callable(fn) and state["strategy"] == "etf_momentum"
    assert state["params"]["top_n"] == 3 and state["params"]["rebalance_days"] == 5
    fn2, state2 = build_strategy("ma_cross", ["510300"], [], {})
    assert state2["params"]["short"] == 10 and state2["params"]["long"] == 30
    fn3, state3 = build_strategy("rsi_reversal", ["510300"], [], {})
    assert state3["params"]["buy_below"] == 35 and state3["params"]["sell_above"] == 65
    print("[PASS] 策略默认参数：ETF动量(20/MA60/Top3/周度) / 双均线10-30 / RSI 14-35-65")


if __name__ == "__main__":
    test_indicators()
    test_no_lookahead()
    test_round_trip_and_drawdown()
    test_strategy_defaults()
    print("\n[ALL PASS] PHASE2-08 指标与回测口径单测通过")
