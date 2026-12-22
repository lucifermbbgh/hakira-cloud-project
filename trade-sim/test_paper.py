"""PHASE2-09 模拟盘执行闭环单测（纯标准库；不访问 Java）。"""
from datetime import date, datetime
from decimal import Decimal

import run_paper as rp
from trade_sim import Bar, Instrument

D = Decimal


def _etf(code: str) -> Instrument:
    return Instrument(code, code, "SSE", "ETF", 100, D("0.001"), D("10"), 1,
                      D("0.000250"), D("5.00"), D("0"), D("0"))


def test_account_from_detail():
    detail = {"cash": "100000.00",
              "items": [{"code": "510300", "quantity": 1000, "qtyAvailable": 1000, "costPrice": "4.157"}],
              "otherPositions": [{"code": "600000", "quantity": 500, "qtyAvailable": 500,
                                  "costPrice": "9.215000"}]}
    acc = rp.account_from_detail(detail)
    assert acc.cash == D("100000.00")
    assert acc.positions["510300"].qty_total == 1000 and acc.positions["510300"].cost_amount == D("4157.00")
    assert acc.positions["600000"].cost_price == D("9.215000")
    print("[PASS] 组合详情 → 账户视图（现金/持仓/成本）")


def test_plan_and_shadow_execution():
    bars = {"510300": [Bar(date(2026, 6, 22), "15:00", D("4.00"), D("4.10"), D("3.95"), D("4.05"))]}
    inst = {"510300": _etf("510300")}
    acc = rp.PaperAccount(D("100000"), {})
    sim = rp.PaperSim(bars, inst, acc)
    sim.new_order("510300", "BUY", 1000, datetime(2026, 6, 22, 14, 55))
    assert sim.orders == [{"code": "510300", "side": "BUY", "qty": 1000, "order_type": "MARKET"}]
    # 次日开盘 4.20 成交：金额 4200，佣金 max(1.05, 5)=5（ETF 免印花税/过户费）→ 现金 95795
    bars["510300"].append(Bar(date(2026, 6, 23), "15:00", D("4.20"), D("4.30"), D("4.10"), D("4.25")))
    shadow = rp.shadow_account_from_detail({"cash": "100000.00", "items": [], "otherPositions": []}, "SIM-001")
    results = []
    rp.execute_shadow(None, shadow, sim.orders, date(2026, 6, 23), bars, inst, results)
    assert results[0]["status"] == "FILLED", results
    assert shadow.cash == D("95795.00"), shadow.cash
    assert shadow.positions["510300"].qty_total == 1000
    shadow.end_of_day({"510300": D("4.25")})
    assert shadow.positions["510300"].qty_available == 1000
    print("[PASS] 计划订单 → 次日开盘价成交（费用/T+1 解锁）")


def test_fee_and_fill_id():
    inst = _etf("510300")
    # 卖出侧：金额 4200，佣金 5，印花税 0，过户费 0
    c, s, t = rp.FeeEngine(inst).calc("SELL", D("4200.00"))
    assert (c, s, t) == (D("5.00"), D("0.00"), D("0.00")), (c, s, t)
    assert rp._money(D("4.20") * D(1000)) == D("4200.00")
    print("[PASS] 费用与小计口径（ETF）")


if __name__ == "__main__":
    test_account_from_detail()
    test_plan_and_shadow_execution()
    test_fee_and_fill_id()
    print("\n[ALL PASS] PHASE2-09 模拟盘执行闭环单测通过")
