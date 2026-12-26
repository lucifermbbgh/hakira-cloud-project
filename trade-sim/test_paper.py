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


# ==================== PHASE3-01 委托链 ====================

class FakeOrderApi:
    """本地 fake：只记录 create/execute 调用，按 created 列表构造 execute 返回。"""

    def __init__(self, build=None, fail_create=None):
        self.account_id = "SIM-001"
        self.portfolio_id = "PF-PAPER"
        self.created = []
        self.calls = []
        self.build = build
        self.fail_create = set(fail_create or [])

    def create_order(self, code, side, qty, signal_date, portfolio_id=None, order_type="MARKET", tif="DAY"):
        self.calls.append(("create", code, side))
        if (code, side) in self.fail_create:
            raise rp.ApiError("创建委托失败: 风控试算未通过: MAX_ORDER_AMOUNT(x)")
        rec = {"orderId": f"ORD-T-{len(self.created) + 1}", "code": code, "side": side, "qty": int(qty),
               "signalDate": str(signal_date), "tif": tif, "orderType": order_type,
               "portfolioId": portfolio_id or self.portfolio_id}
        self.created.append(rec)
        return {"orderId": rec["orderId"], "tradeDate": "2026-06-23", "executionPolicy": "NEXT_OPEN",
                "signalDate": str(signal_date), "status": "NEW"}

    def execute_orders(self, day, participation_rate=None):
        self.calls.append(("execute", str(day)))
        if self.build is None:
            return {"filled": [], "rejected": [], "skipped": [], "expired": []}
        return self.build(self.created)


def _bars_for(*codes):
    out = {}
    for code in codes:
        out[code] = [Bar(date(2026, 6, 22), "15:00", D("4.00"), D("4.10"), D("3.95"), D("4.05")),
                     Bar(date(2026, 6, 23), "15:00", D("4.20"), D("4.30"), D("4.10"), D("4.25"))]
    return out


def test_execute_plan_sell_before_buy_and_mapping():
    daily = _bars_for("510300", "600000")
    plan = [{"code": "600000", "side": "BUY", "qty": 200},
            {"code": "510300", "side": "SELL", "qty": 1000}]

    def build(created):
        out = {"filled": [{"orderId": created[0]["orderId"], "status": "FILLED",
                           "fillId": "FILL-ORD-T-1-1", "fillQty": 1000, "fillPrice": "4.20",
                           "amount": "4200.00", "commission": "5.00", "stampDuty": "0.00",
                           "transferFee": "0.00", "filledQty": 1000, "filledAmount": "4200.00",
                           "avgFillPrice": "4.200000", "entryId": "E-1", "voucherNo": "PZ-1"}],
               "rejected": [], "skipped": [], "expired": []}
        if len(created) > 1:
            out["expired"] = [{"orderId": created[1]["orderId"], "reason": "NEXT_OPEN 当日未成交（剩余未成交）"}]
        return out

    api = FakeOrderApi(build=build)
    results = []
    rp.execute_plan(api, plan, date(2026, 6, 23), daily, {}, results, signal_day=date(2026, 6, 22))
    # 先卖（创建→执行）再买（创建→执行）
    assert api.calls == [("create", "510300", "SELL"), ("execute", "2026-06-23"),
                         ("create", "600000", "BUY"), ("execute", "2026-06-23")], api.calls
    assert [r["side"] for r in results] == ["SELL", "BUY"]
    assert results[0]["status"] == "FILLED" and results[0]["fillId"] == "FILL-ORD-T-1-1"
    assert results[0]["price"] == "4.20" and results[0]["entryId"] == "E-1"
    assert results[1]["status"] == "EXPIRED" and "NEXT_OPEN" in results[1]["reason"]
    assert results[0]["tradeDate"] == "2026-06-23"
    assert api.created[0]["signalDate"] == "2026-06-22" and api.created[0]["tif"] == "DAY"
    assert api.created[0]["orderType"] == "MARKET" and api.created[0]["portfolioId"] == "PF-PAPER"
    print("[PASS] execute_plan：先卖后买，NEXT_OPEN 委托 → execute 结果回填 FILLED")


def test_execute_plan_expired_partial_and_failures():
    daily = _bars_for("510300", "600000")
    plan = [{"code": "601528", "side": "BUY", "qty": 100},   # 无 bar → SKIPPED_NO_BAR
            {"code": "600000", "side": "BUY", "qty": 200},   # create 风控拒绝 → RISK_REJECTED
            {"code": "510300", "side": "BUY", "qty": 1000}]  # 部分成交 + 当日末剩余 EXPIRED

    def build(created):
        assert len(created) == 1 and created[0]["code"] == "510300"
        oid = created[0]["orderId"]
        return {"filled": [{"orderId": oid, "status": "PARTIALLY_FILLED", "fillId": "FILL-" + oid + "-1",
                            "fillQty": 500, "fillPrice": "4.20", "amount": "2100.00",
                            "commission": "5.00", "stampDuty": "0.00", "transferFee": "0.00",
                            "filledQty": 500, "filledAmount": "2100.00", "avgFillPrice": "4.200000"}],
                "rejected": [], "skipped": [],
                "expired": [{"orderId": oid, "reason": "NEXT_OPEN 当日未成交（剩余未成交）"}]}

    api = FakeOrderApi(build=build, fail_create={("600000", "BUY")})
    results = []
    rp.execute_plan(api, plan, date(2026, 6, 23), daily, {}, results, signal_day=date(2026, 6, 22))
    assert [r["status"] for r in results] == ["SKIPPED_NO_BAR", "RISK_REJECTED", "PARTIALLY_FILLED"], results
    assert results[2]["orderStatus"] == "EXPIRED" and results[2]["expiredQty"] == 500
    assert "NEXT_OPEN" in results[2]["reason"]
    assert api.calls == [("create", "600000", "BUY"), ("create", "510300", "BUY"),
                         ("execute", "2026-06-23")], api.calls
    print("[PASS] execute_plan：SKIPPED_NO_BAR / RISK_REJECTED / PARTIALLY_FILLED+EXPIRED 映射")


def test_execute_plan_rejected_and_skipped_mapping():
    daily = _bars_for("510300", "600000")
    plan = [{"code": "510300", "side": "BUY", "qty": 100}, {"code": "600000", "side": "BUY", "qty": 200}]

    def build(created):
        return {"filled": [],
                "rejected": [{"orderId": created[0]["orderId"], "reason": "可用资金不足: 需 100"}],
                "skipped": [{"orderId": created[1]["orderId"], "reason": "无行情（停牌或未采集）"}],
                "expired": []}

    api = FakeOrderApi(build=build)
    results = []
    rp.execute_plan(api, plan, date(2026, 6, 23), daily, {}, results, signal_day=date(2026, 6, 22))
    assert results[0]["status"] == "REJECTED" and "可用资金不足" in results[0]["error"]
    assert results[1]["status"] == "SKIPPED" and "无行情" in results[1]["reason"]
    print("[PASS] execute_plan：REJECTED / SKIPPED 映射")


def test_daily_signal_day_uses_previous_trading_day():
    days = [date(2026, 6, 22), date(2026, 6, 23), date(2026, 6, 24), date(2026, 6, 25)]
    # 正常：state.last_run_date = 执行日前一交易日
    assert rp.daily_signal_day("2026-06-24", days, date(2026, 6, 25)) == date(2026, 6, 24)
    # 漏跑：state 停在更早日期，仍取执行日前一交易日（否则 nextTradingDay(signal) != day → 扫不到而 EXPIRED）
    assert rp.daily_signal_day("2026-06-22", days, date(2026, 6, 25)) == date(2026, 6, 24)
    assert rp.daily_signal_day(None, days, date(2026, 6, 25)) == date(2026, 6, 24)
    assert rp.daily_signal_day("bad-date", days, date(2026, 6, 23)) == date(2026, 6, 22)
    assert rp.daily_signal_day("2026-06-24", [date(2026, 6, 25)], date(2026, 6, 25)) is None
    print("[PASS] daily signal_day：取执行日前一交易日（漏跑 state 不盲用）")


if __name__ == "__main__":
    test_account_from_detail()
    test_plan_and_shadow_execution()
    test_fee_and_fill_id()
    test_execute_plan_sell_before_buy_and_mapping()
    test_execute_plan_expired_partial_and_failures()
    test_execute_plan_rejected_and_skipped_mapping()
    test_daily_signal_day_uses_previous_trading_day()
    print("\n[ALL PASS] PHASE2-09 / PHASE3-01 模拟盘执行闭环单测通过")
