"""P1 规则单测：T+1、最小单位、涨跌停、费用口径。"""
from datetime import date, datetime
from decimal import Decimal

from trade_sim import Account, Bar, FeeEngine, Fill, Instrument, MatchingEngine, Order, money

D = Decimal


def stock():
    return Instrument("600000", "浦发银行", "SSE", "STOCK", 100, D("0.01"), D("10"), 1,
                      D("0.000250"), D("5.00"), D("0.0005"), D("0.00001"))


def etf():
    return Instrument("510300", "沪深300ETF", "SSE", "ETF", 100, D("0.001"), D("10"), 1,
                      D("0.000250"), D("5.00"), D("0"), D("0"))


def make_fill(code, side, price, qty, commission, stamp, transfer):
    amount = money(price * D(qty))
    return Fill("F1", "O1", "T", code, side, price, qty, amount,
                commission, stamp, transfer, date(2026, 1, 5), datetime(2026, 1, 5, 10, 0))


def test_t_plus_1():
    acc = Account("T", D("100000"))
    buy = make_fill("600000", "BUY", D("10"), 1000, D("5"), D("0"), D("0.10"))
    acc.apply_buy(buy)
    try:
        acc.apply_sell(make_fill("600000", "SELL", D("10"), 1000, D("5"), D("5"), D("0.10")))
        raise AssertionError("T+1 校验缺失：当日买入竟可卖出")
    except ValueError as exc:
        assert "T+1" in str(exc)
    acc.end_of_day({"600000": D("10")})
    acc.apply_sell(make_fill("600000", "SELL", D("10"), 1000, D("5"), D("5"), D("0.10")))
    print("[PASS] T+1：当日买入不可卖，日终解锁后可卖")


def test_lot_size():
    eng = MatchingEngine({"600000": stock()})
    order = Order("O1", "T", "600000", "BUY", 150)
    bar = Bar(date(2026, 1, 5), "15:00", D("10"), D("10"), D("10"), D("10"))
    try:
        eng.fill(order, bar, D("10"), 1)
        raise AssertionError("最小单位校验缺失")
    except ValueError as exc:
        assert "整数倍" in str(exc)
    print("[PASS] 最小交易单位：150 股被拒绝")


def test_price_limit():
    eng = MatchingEngine({"600000": stock()})
    order = Order("O1", "T", "600000", "BUY", 100)
    bar = Bar(date(2026, 1, 5), "15:00", D("11.5"), D("11.5"), D("11.5"), D("11.5"))
    try:
        eng.fill(order, bar, D("10"), 1)
        raise AssertionError("涨跌停校验缺失")
    except ValueError as exc:
        assert "涨跌停" in str(exc)
    print("[PASS] 涨跌停：10 元 → 11.5 元 被拒绝")


def test_fees():
    amount = D("10000.00")
    c, s, t = FeeEngine(stock()).calc("SELL", amount)
    assert (c, s, t) == (D("5.00"), D("5.00"), D("0.10")), (c, s, t)
    c2, s2, t2 = FeeEngine(stock()).calc("BUY", amount)
    assert s2 == D("0.00")
    ce, se, te = FeeEngine(etf()).calc("SELL", amount)
    assert se == D("0.00"), "ETF 应免印花税"
    small = FeeEngine(stock()).calc("BUY", D("1000"))
    assert small[0] == D("5.00"), "佣金不应低于 5 元"
    print("[PASS] 费用：卖出印花税 5 元 / 买入 0 / ETF 免印花税 / 佣金最低 5 元")


if __name__ == "__main__":
    test_t_plus_1()
    test_lot_size()
    test_price_limit()
    test_fees()
    print("\n[ALL PASS] 4 项规则校验通过")
