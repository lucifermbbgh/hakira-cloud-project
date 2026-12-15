"""P1 规则单测：T+1、最小单位、涨跌停、费用口径。"""
from datetime import date, datetime, time
from decimal import Decimal

from trade_sim import (Account, Bar, EventEmitter, FeeEngine, Fill, Instrument,
                       MatchingEngine, Order, Simulator, money)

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


class CollectEmitter:
    """测试用事件收集器（不落盘）。"""

    def __init__(self):
        self.events = []

    def emit(self, event_type, occurred_at, data):
        self.events.append((event_type, data))
        return {"type": event_type, "data": data}

    def close(self):
        pass


def sim_bars(code, days, price, volume=0, low=None, high=None):
    """构造等价的日线 Bar 列表。"""
    bars = []
    for d in days:
        p = D(str(price))
        bars.append(Bar(d, "15:00", p, D(str(high)) if high is not None else p,
                        D(str(low)) if low is not None else p, p, volume=volume))
    return bars


def test_limit_order_rules():
    inst = stock()
    eng = MatchingEngine({"600000": inst})
    # 限价买：开盘 10.20 高于限价 10.00，最低 9.80 触达 → 成交价 = 限价 10.00
    bar = Bar(date(2026, 1, 5), "15:00", D("10.20"), D("10.30"), D("9.80"), D("10.10"))
    o = Order("O1", "T", "600000", "BUY", 1000, order_type="LIMIT", price=D("10.00"))
    m = eng.match(o, bar, D("10.00"), None)
    assert m and m.price == D("10.00") and m.qty == 1000, m
    # 限价买：开盘 9.90 低于限价 10.00 → 成交价 = 开盘价 9.90（更优）
    bar2 = Bar(date(2026, 1, 5), "15:00", D("9.90"), D("10.20"), D("9.80"), D("10.10"))
    m2 = eng.match(o, bar2, D("10.00"), None)
    assert m2 and m2.price == D("9.90"), m2
    # 限价买：最低 10.10 未触达 → 不成交
    bar3 = Bar(date(2026, 1, 5), "15:00", D("10.30"), D("10.30"), D("10.10"), D("10.20"))
    assert eng.match(o, bar3, D("10.00"), None) is None
    # 限价卖：开盘 9.90 低于限价 10.00，最高 10.20 触达 → 成交价 = 限价 10.00
    os_ = Order("O2", "T", "600000", "SELL", 1000, order_type="LIMIT", price=D("10.00"))
    m3 = eng.match(os_, bar2, D("10.00"), None)
    assert m3 and m3.price == D("10.00"), m3
    # 限价卖：开盘 10.20 高于限价 → 成交价 = 开盘价 10.20（更优）
    bar4 = Bar(date(2026, 1, 5), "15:00", D("10.20"), D("10.30"), D("9.80"), D("10.10"))
    m4 = eng.match(os_, bar4, D("10.00"), None)
    assert m4 and m4.price == D("10.20"), m4
    # 限价卖：最高 9.90 未触达 → 不成交
    bar5 = Bar(date(2026, 1, 5), "15:00", D("9.80"), D("9.90"), D("9.70"), D("9.80"))
    assert eng.match(os_, bar5, D("10.00"), None) is None
    # 限价超出涨跌停带（前收 10，买限价 12）→ 拒绝
    o_bad = Order("O3", "T", "600000", "BUY", 1000, order_type="LIMIT", price=D("12.00"))
    try:
        eng.match(o_bad, bar, D("10.00"), None)
        raise AssertionError("限价涨跌停校验缺失")
    except ValueError as exc:
        assert "涨跌停" in str(exc), exc
    print("[PASS] 限价撮合：触达规则/成交价取 min(open,限价) 或 max(open,限价)/未触达不成交/超涨跌停拒绝")


def test_partial_fill():
    inst = stock()
    d1, d2 = date(2026, 1, 5), date(2026, 1, 6)
    # 每日成交量 1500，参与率 10% → 每日最多 150 → 取整手 100
    bars = {"600000": sim_bars("600000", [d1, d2], "10.00", volume=1500)}
    acc = Account("T", D("100000"))
    emitter = CollectEmitter()
    sim = Simulator(acc, {"600000": inst}, bars, emitter, participation_rate=D("0.1"))
    sim.new_order("600000", "BUY", 1000, datetime.combine(d1, time(9, 0)),
                  order_type="LIMIT", price=D("10.00"))
    sim.run(lambda *a: None, [d1, d2])
    order = sim.orders[0]
    assert len(sim.fills) == 2, [f.qty for f in sim.fills]
    assert [f.qty for f in sim.fills] == [100, 100], [f.qty for f in sim.fills]
    assert order.status == "PARTIALLY_FILLED" and order.filled_qty == 200, (order.status, order.filled_qty)
    assert acc.positions["600000"].qty_total == 200
    assert sum(1 for t, _ in emitter.events if t == "ORDER_FILLED") == 2
    print("[PASS] 部分成交：单日量约束 1500×10%→整手 100，两日分两笔成交共 200，订单 PARTIALLY_FILLED")


def test_cancel_order():
    inst = stock()
    d1, d2 = date(2026, 1, 5), date(2026, 1, 6)
    bars = {"600000": sim_bars("600000", [d1, d2], "10.00", volume=0)}
    acc = Account("T", D("100000"))
    emitter = CollectEmitter()
    sim = Simulator(acc, {"600000": inst}, bars, emitter)
    order = sim.new_order("600000", "BUY", 1000, datetime.combine(d1, time(9, 0)),
                          order_type="LIMIT", price=D("9.00"))
    sim.run(lambda *a: None, [d1, d2])
    assert order.status == "NEW" and len(sim.fills) == 0
    assert sim.cancel_order(order.order_id, datetime.combine(d2, time(14, 50))) is True
    assert order.status == "CANCELLED" and len(sim.pending) == 0
    cancels = [d for t, d in emitter.events if t == "ORDER_CANCELLED"]
    assert cancels and cancels[0]["reason"] == "USER_CANCEL" and cancels[0]["cancelledQty"] == 1000
    assert sim.cancel_order(order.order_id) is False
    print("[PASS] 撤单：未成交限价单撤销生成 ORDER_CANCELLED，重复撤单返回 False")


def test_day_order_expiry():
    inst = stock()
    d1, d2 = date(2026, 1, 5), date(2026, 1, 6)
    bars = {"600000": sim_bars("600000", [d1, d2], "10.00", volume=0)}
    acc = Account("T", D("100000"))
    emitter = CollectEmitter()
    sim = Simulator(acc, {"600000": inst}, bars, emitter)

    def strategy(simulator, day, now, prices):
        if day == d1:
            simulator.new_order("600000", "BUY", 1000, now, order_type="LIMIT",
                                price=D("8.50"), tif="DAY")

    sim.run(strategy, [d1, d2])
    order = sim.orders[0]
    assert order.status == "CANCELLED", order.status
    cancels = [d for t, d in emitter.events if t == "ORDER_CANCELLED"]
    assert cancels and cancels[0]["reason"] == "EXPIRED"
    print("[PASS] DAY 单：次一交易日未成交 → 过期撤销（ORDER_CANCELLED/EXPIRED）")


def test_suspension_keeps_pending():
    inst = stock()
    d1, d2, d3 = date(2026, 1, 5), date(2026, 1, 6), date(2026, 1, 7)
    # d2 无行情（停牌），d3 复牌
    bars = {"600000": [Bar(d1, "15:00", D("10.00"), D("10.00"), D("10.00"), D("10.00")),
                       Bar(d3, "15:00", D("10.10"), D("10.20"), D("10.00"), D("10.10"))]}
    acc = Account("T", D("100000"))
    emitter = CollectEmitter()
    sim = Simulator(acc, {"600000": inst}, bars, emitter)
    order = sim.new_order("600000", "BUY", 1000, datetime.combine(d1, time(9, 0)),
                          order_type="LIMIT", price=D("10.05"))
    sim.run(lambda *a: None, [d1, d2, d3])
    # d1: low 10.00 <= 10.05 → 成交价 min(10.00, 10.05) = 10.00
    assert len(sim.fills) == 1 and sim.fills[0].trade_date == d1
    assert order.status == "FILLED" and sim.fills[0].price == D("10.00")
    # 另一笔挂单：d2 停牌期间保留，d3 最低 10.00 未触达 9.50 → 仍为 NEW
    sim2 = Simulator(Account("T2", D("100000")), {"600000": inst}, bars, CollectEmitter())
    o2 = sim2.new_order("600000", "BUY", 1000, datetime.combine(d1, time(15, 0)),
                        order_type="LIMIT", price=D("9.50"))
    sim2.run(lambda *a: None, [d2, d3])
    assert o2.status == "NEW", o2.status
    print("[PASS] 停牌：无行情日不撮合、挂单保留；复牌日正常触发")


if __name__ == "__main__":
    test_t_plus_1()
    test_lot_size()
    test_price_limit()
    test_fees()
    test_limit_order_rules()
    test_partial_fill()
    test_cancel_order()
    test_day_order_expiry()
    test_suspension_keeps_pending()
    print("\n[ALL PASS] 9 项规则校验通过")
