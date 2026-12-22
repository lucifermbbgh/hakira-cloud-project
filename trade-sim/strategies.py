"""PHASE2-08 交易策略（信号 -> 下单决策）。

约定（防未来函数）：
- 策略在交易日收盘后调用（Simulator 的 strategy 回调），只能读取 trade_date <= day 的行情；
- 生成的订单由 Simulator 在下一交易日开盘撮合（市价单=次日开盘价）；
- 先卖后买提交订单；持仓/资金由模拟器按 T+1、每手 100、真实费用与成交量参与率维护。
"""
from __future__ import annotations

from decimal import Decimal

from indicators import sma, momentum, rsi

D = Decimal

DEFAULT_PARAMS = {
    "etf_momentum": {
        "momentum_days": 20, "ma_days": 60, "top_n": 3, "rebalance_days": 5,
        "max_total_weight": "0.95", "stop_loss": "0.06", "take_profit": "0.20",
        "market_filter": True, "min_trade_ratio": "0.01",
    },
    "ma_cross": {
        "short": 10, "long": 30, "max_total_weight": "0.95",
        "stop_loss": "0.06", "take_profit": "0",
    },
    "rsi_reversal": {
        "rsi_n": 14, "buy_below": 35, "sell_above": 65,
        "max_total_weight": "0.95", "stop_loss": "0.08", "take_profit": "0",
    },
}

STRATEGY_LABELS = {
    "etf_momentum": "ETF 动量轮动（20 日动量 Top3、周度调仓，MA60 趋势过滤 + 大盘 MA60 风控，6% 止损/20% 止盈）",
    "ma_cross": "双均线趋势（10/30 日金叉买入、死叉卖出，6% 止损保护）",
    "rsi_reversal": "RSI 超卖反转（RSI<=35 买入，>=65 卖出，止损保护）",
}


def resolve_params(name: str, params=None):
    base = dict(DEFAULT_PARAMS.get(name, {}))
    base.update({k: v for k, v in (params or {}).items() if v is not None})
    return base


def build_strategy(name: str, codes, benchmark_bars, params=None):
    if name not in DEFAULT_PARAMS:
        raise ValueError(f"未知策略: {name}（可选：{", ".join(DEFAULT_PARAMS)}）")
    p = resolve_params(name, params)
    if name == "etf_momentum":
        return _make_etf_momentum(list(codes), benchmark_bars or [], p)
    if name == "ma_cross":
        return _make_ma_cross(list(codes), p)
    return _make_rsi_reversal(list(codes), p)


# ==================== 公共辅助 ====================

def _bars_until(sim, code, day):
    return [b for b in sim.bars.get(code, []) if b.trade_date <= day]


def _closes_until(sim, code, day):
    return [b.close for b in _bars_until(sim, code, day)]


def _last_price(sim, code, prices, day):
    p = prices.get(code)
    if p is not None:
        return p
    hist = _bars_until(sim, code, day)
    return hist[-1].close if hist else None


def _equity(sim, prices, day):
    eq = sim.account.cash
    for code, pos in sim.account.positions.items():
        if pos.qty_total <= 0:
            continue
        p = _last_price(sim, code, prices, day)
        if p is not None:
            eq += p * D(pos.qty_total)
    return eq


def _held(sim, code):
    pos = sim.account.positions.get(code)
    return pos.qty_total if pos else 0


def _has_pending(sim, code):
    return any(o.code == code and o.status in ("NEW", "PARTIALLY_FILLED") for o in sim.pending)


def _decide(state, day, event, data=None):
    rec = {"date": day.isoformat(), "event": event}
    if data:
        rec.update(data)
    state["decisions"].append(rec)


def _submit_targets(sim, state, day, now, targets, prices, min_trade_ratio="0"):
    """按目标权重（合计 <= 1）生成先卖后买的市价单，返回目标数量。

    min_trade_ratio：小于该比例（占总权益）的调仓跳过（目标为 0 的清仓仍执行），减少频繁小额调仓。
    """
    equity = _equity(sim, prices, day)
    min_trade_value = equity * D(str(min_trade_ratio)) if min_trade_ratio else D("0")
    desired = {}
    for code, w in (targets or {}).items():
        lot = sim.instruments[code].lot_size
        price = _last_price(sim, code, prices, day)
        if price is None or price <= 0 or w is None or D(str(w)) <= 0:
            desired[code] = 0
            continue
        desired[code] = int(equity * D(str(w)) / price / lot) * lot
    codes_all = list(dict.fromkeys(
        [c for c, p in sim.account.positions.items() if p.qty_total > 0] + list(desired.keys())))
    sells, buys = [], []
    for code in codes_all:
        cur = _held(sim, code)
        tgt = desired.get(code, 0)
        if cur > tgt:
            sells.append((code, cur - tgt))
        elif tgt > cur:
            buys.append((code, tgt - cur))
    orders = []
    for code, qty in sells:
        if qty <= 0 or _has_pending(sim, code):
            continue
        if desired.get(code, 0) > 0 and min_trade_value > 0:
            px = _last_price(sim, code, prices, day)
            if px is not None and D(qty) * px < min_trade_value:
                continue
        sim.new_order(code, "SELL", qty, now, order_type="MARKET")
        orders.append({"side": "SELL", "code": code, "qty": qty})
    for code, qty in buys:
        lot = sim.instruments[code].lot_size
        qty = (qty // lot) * lot
        if qty <= 0 or _has_pending(sim, code):
            continue
        if min_trade_value > 0:
            px = _last_price(sim, code, prices, day)
            if px is not None and D(qty) * px < min_trade_value:
                continue
        sim.new_order(code, "BUY", qty, now, order_type="MARKET")
        orders.append({"side": "BUY", "code": code, "qty": qty})
    if orders:
        _decide(state, day, "orders", {
            "orders": orders,
            "targets": {k: v for k, v in desired.items() if v > 0},
        })
    return desired


def _pnl_pct(pos, price):
    if pos is None or pos.qty_total <= 0 or price is None or pos.cost_price is None or pos.cost_price <= 0:
        return None
    return price / pos.cost_price - D("1")


# ==================== 策略 1：ETF 动量轮动 ====================

def _make_etf_momentum(codes, benchmark_bars, p):
    state = {"strategy": "etf_momentum", "params": dict(p), "decisions": [], "step": 0, "last_rebalance": None}
    mom_days = int(p["momentum_days"])
    ma_days = int(p["ma_days"])
    top_n = int(p["top_n"])
    rebalance_days = max(int(p["rebalance_days"]), 1)
    max_w = D(str(p["max_total_weight"]))
    stop = D(str(p["stop_loss"]))
    take = D(str(p["take_profit"]))
    market_filter = bool(p.get("market_filter", True))
    min_trade_ratio = D(str(p.get("min_trade_ratio", "0.01")))

    def strategy(sim, day, now, prices):
        step = state["step"]
        state["step"] += 1
        exit_codes = set()
        for code, pos in sim.account.positions.items():
            if pos.qty_total <= 0:
                continue
            pnl = _pnl_pct(pos, _last_price(sim, code, prices, day))
            if pnl is None:
                continue
            if stop > 0 and pnl <= -stop:
                exit_codes.add(code)
            elif take > 0 and pnl >= take:
                exit_codes.add(code)
        do_rebalance = state["last_rebalance"] is None or (step - state["last_rebalance"]) >= rebalance_days
        bench = [b.close for b in benchmark_bars if b.trade_date <= day]
        risk_off = False
        bench_ma = None
        if market_filter and len(bench) >= ma_days:
            bench_ma = sma(bench, ma_days)
            risk_off = bench_ma is not None and bench[-1] < bench_ma
        if do_rebalance:
            state["last_rebalance"] = step
            selected = []
            if not risk_off:
                ranked = []
                for code in codes:
                    closes = _closes_until(sim, code, day)
                    if len(closes) <= mom_days:
                        continue
                    mom = momentum(closes, mom_days)
                    ma = sma(closes, ma_days)
                    if mom is None or ma is None:
                        continue
                    if closes[-1] > ma and mom > 0:
                        ranked.append((code, mom))
                ranked.sort(key=lambda x: x[1], reverse=True)
                ranked = [x for x in ranked if x[0] not in exit_codes]
                selected = ranked[:top_n]
            weight = (max_w / D(len(selected))) if selected else D("0")
            targets = {code: weight for code, _ in selected}
            if exit_codes:
                _decide(state, day, "exit", {"codes": sorted(exit_codes), "reason": "stop_loss/take_profit"})
            _decide(state, day, "rebalance_signal", {
                "risk_off": risk_off,
                "benchmark_close": str(bench[-1]) if bench else None,
                "benchmark_ma": str(bench_ma) if bench_ma is not None else None,
                "selected": [{"code": c, "momentum": str(m)} for c, m in selected],
                "weight": str(weight.quantize(D("0.0001"))),
            })
            _submit_targets(sim, state, day, now, targets, prices, min_trade_ratio)
        elif exit_codes:
            _decide(state, day, "exit", {"codes": sorted(exit_codes), "reason": "stop_loss/take_profit"})
            for code in sorted(exit_codes):
                pos = sim.account.positions.get(code)
                if pos and pos.qty_total > 0 and not _has_pending(sim, code):
                    sim.new_order(code, "SELL", pos.qty_total, now, order_type="MARKET")
                    _decide(state, day, "orders", {"orders": [{"side": "SELL", "code": code, "qty": pos.qty_total}]})

    return strategy, state


# ==================== 策略 2：双均线趋势 ====================

def _make_ma_cross(codes, p):
    code = codes[0]
    state = {"strategy": "ma_cross", "params": dict(p), "decisions": [], "focus": code}
    short = int(p["short"])
    long_ = int(p["long"])
    max_w = D(str(p["max_total_weight"]))
    stop = D(str(p["stop_loss"]))
    take = D(str(p["take_profit"]))

    def strategy(sim, day, now, prices):
        closes = _closes_until(sim, code, day)
        if len(closes) <= long_:
            return
        sp, lp = sma(closes[:-1], short), sma(closes[:-1], long_)
        sn, ln = sma(closes, short), sma(closes, long_)
        if None in (sp, lp, sn, ln):
            return
        cross_up = sp <= lp and sn > ln and closes[-1] > ln
        cross_down = sp >= lp and sn < ln
        held = _held(sim, code)
        pos = sim.account.positions.get(code)
        price = _last_price(sim, code, prices, day)
        pnl = _pnl_pct(pos, price)
        exit_reason = None
        if held > 0 and pnl is not None:
            if stop > 0 and pnl <= -stop:
                exit_reason = "stop_loss"
            elif take > 0 and pnl >= take:
                exit_reason = "take_profit"
        if (exit_reason or (cross_down and held > 0)) and not _has_pending(sim, code):
            sim.new_order(code, "SELL", held, now, order_type="MARKET")
            _decide(state, day, "sell", {"code": code, "qty": held, "reason": exit_reason or "death_cross",
                                         "ma_short": str(sn), "ma_long": str(ln), "close": str(closes[-1])})
            return
        if cross_up and held == 0 and price and price > 0 and not _has_pending(sim, code):
            lot = sim.instruments[code].lot_size
            qty = int(_equity(sim, prices, day) * max_w / price / lot) * lot
            if qty > 0:
                sim.new_order(code, "BUY", qty, now, order_type="MARKET")
                _decide(state, day, "buy", {"code": code, "qty": qty, "reason": "golden_cross",
                                            "ma_short": str(sn), "ma_long": str(ln), "close": str(closes[-1])})

    return strategy, state


# ==================== 策略 3：RSI 超卖反转 ====================

def _make_rsi_reversal(codes, p):
    code = codes[0]
    state = {"strategy": "rsi_reversal", "params": dict(p), "decisions": [], "focus": code}
    n = int(p["rsi_n"])
    buy_below = D(str(p["buy_below"]))
    sell_above = D(str(p["sell_above"]))
    max_w = D(str(p["max_total_weight"]))
    stop = D(str(p["stop_loss"]))
    take = D(str(p["take_profit"]))

    def strategy(sim, day, now, prices):
        closes = _closes_until(sim, code, day)
        value = rsi(closes, n)
        if value is None:
            return
        held = _held(sim, code)
        pos = sim.account.positions.get(code)
        price = _last_price(sim, code, prices, day)
        pnl = _pnl_pct(pos, price)
        exit_reason = None
        if held > 0:
            if value >= sell_above:
                exit_reason = "rsi_overbought"
            elif stop > 0 and pnl is not None and pnl <= -stop:
                exit_reason = "stop_loss"
            elif take > 0 and pnl is not None and pnl >= take:
                exit_reason = "take_profit"
        if exit_reason and not _has_pending(sim, code):
            sim.new_order(code, "SELL", held, now, order_type="MARKET")
            _decide(state, day, "sell", {"code": code, "qty": held, "reason": exit_reason, "rsi": str(value.quantize(D("0.01"))), "close": str(closes[-1])})
            return
        if held == 0 and value <= buy_below and price and price > 0 and not _has_pending(sim, code):
            lot = sim.instruments[code].lot_size
            qty = int(_equity(sim, prices, day) * max_w / price / lot) * lot
            if qty > 0:
                sim.new_order(code, "BUY", qty, now, order_type="MARKET")
                _decide(state, day, "buy", {"code": code, "qty": qty, "reason": "rsi_oversold", "rsi": str(value.quantize(D("0.01"))), "close": str(closes[-1])})

    return strategy, state
