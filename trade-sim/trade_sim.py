"""A股模拟交易核心（P1 最小实现）

设计原则：
1. 只负责"成交是否合理"，不碰会计；
2. 费用规则表化（佣金/印花税/过户费/T+1/涨跌停）；
3. 输出 ORDER_CREATED / ORDER_FILLED / ORDER_REJECTED / DAY_SETTLED 事件。

金额一律用 Decimal，避免浮点误差。
"""
from __future__ import annotations

import json
from dataclasses import dataclass, field
from datetime import date, datetime, timedelta
from decimal import Decimal, ROUND_HALF_UP
from typing import Dict, List, Optional

D = Decimal
CENT = D("0.01")


def money(value) -> Decimal:
    return D(value).quantize(CENT, rounding=ROUND_HALF_UP)


@dataclass
class Instrument:
    code: str
    name: str
    market: str
    asset_class: str          # STOCK / ETF
    lot_size: int
    tick_size: Decimal
    price_limit_pct: Decimal
    t_plus: int
    commission_rate: Decimal
    commission_min: Decimal
    stamp_duty_rate: Decimal  # 仅卖出，ETF 为 0
    transfer_fee_rate: Decimal


@dataclass
class Bar:
    trade_date: date
    time: str
    open: Decimal
    high: Decimal
    low: Decimal
    close: Decimal


@dataclass
class Order:
    order_id: str
    account_id: str
    code: str
    side: str
    qty: int
    order_type: str = "MARKET"
    price: Optional[Decimal] = None
    status: str = "NEW"
    filled_qty: int = 0
    reject_reason: str = ""


@dataclass
class Fill:
    fill_id: str
    order_id: str
    account_id: str
    code: str
    side: str
    price: Decimal
    qty: int
    amount: Decimal
    commission: Decimal
    stamp_duty: Decimal
    transfer_fee: Decimal
    trade_date: date
    trade_time: datetime

    @property
    def total_fee(self) -> Decimal:
        return self.commission + self.stamp_duty + self.transfer_fee


class FeeEngine:
    """费用引擎：佣金（有最低额）、印花税（仅卖出）、过户费。"""

    def __init__(self, instrument: Instrument):
        self.inst = instrument

    def calc(self, side: str, amount: Decimal):
        commission = max(amount * self.inst.commission_rate, self.inst.commission_min)
        stamp_duty = amount * self.inst.stamp_duty_rate if side == "SELL" else D("0")
        transfer_fee = amount * self.inst.transfer_fee_rate
        return money(commission), money(stamp_duty), money(transfer_fee)


class Position:
    def __init__(self):
        self.qty_total = 0
        self.qty_available = 0
        self.cost_amount = D("0.00")

    @property
    def cost_price(self) -> Decimal:
        if self.qty_total == 0:
            return D("0")
        return self.cost_amount / D(self.qty_total)


class Account:
    """资金账户 + 持仓，实现 T+1 可用数量。"""

    def __init__(self, account_id: str, initial_cash: Decimal):
        self.account_id = account_id
        self.initial_cash = money(initial_cash)
        self.cash = money(initial_cash)
        self.positions: Dict[str, Position] = {}
        self.realized_gross = D("0.00")   # 卖出净额 - 成本（含卖出费用）
        self.total_fee = D("0.00")

    def position(self, code: str) -> Position:
        if code not in self.positions:
            self.positions[code] = Position()
        return self.positions[code]

    def apply_buy(self, fill: Fill):
        pos = self.position(fill.code)
        cash_out = fill.amount + fill.total_fee
        if cash_out > self.cash:
            raise ValueError(f"现金不足: 需要 {cash_out}, 可用 {self.cash}")
        self.cash -= cash_out
        self.total_fee += fill.total_fee
        pos.qty_total += fill.qty
        # 当日买入不可卖：qty_available 不变
        pos.cost_amount += fill.amount

    def apply_sell(self, fill: Fill):
        pos = self.position(fill.code)
        if fill.qty > pos.qty_available:
            raise ValueError(f"T+1 违规: 可卖 {pos.qty_available}, 卖出 {fill.qty}")
        cash_in = fill.amount - fill.total_fee
        cost_basis = (pos.cost_amount * D(fill.qty) / D(pos.qty_total)).quantize(CENT, rounding=ROUND_HALF_UP)
        self.cash += cash_in
        self.total_fee += fill.total_fee
        pos.qty_total -= fill.qty
        pos.qty_available -= fill.qty
        pos.cost_amount -= cost_basis
        self.realized_gross += (fill.amount - cost_basis)

    def end_of_day(self, last_prices: Dict[str, Decimal]):
        """日终结算：T+1 解锁 + 估值。"""
        for pos in self.positions.values():
            pos.qty_available = pos.qty_total
        equity = self.cash
        for code, pos in self.positions.items():
            price = last_prices.get(code)
            if price is not None and pos.qty_total > 0:
                equity += price * D(pos.qty_total)
        return equity

    def market_value(self, last_prices: Dict[str, Decimal]) -> Decimal:
        value = D("0.00")
        for code, pos in self.positions.items():
            price = last_prices.get(code)
            if price is not None and pos.qty_total > 0:
                value += price * D(pos.qty_total)
        return money(value)

    def cost_value(self) -> Decimal:
        return money(sum((p.cost_amount for p in self.positions.values()), D("0.00")))


class MatchingEngine:
    """极简撮合：订单在下一根 K 线以收盘价成交；校验最小单位与涨跌停。"""

    def __init__(self, instruments: Dict[str, Instrument]):
        self.instruments = instruments

    def fill(self, order: Order, bar: Bar, prev_close: Optional[Decimal], seq: int) -> Optional[Fill]:
        inst = self.instruments[order.code]
        if order.qty % inst.lot_size != 0:
            raise ValueError(f"数量必须是 {inst.lot_size} 的整数倍")
        price = bar.close
        if prev_close is not None:
            limit = inst.price_limit_pct / D("100")
            upper = prev_close * (D("1") + limit)
            lower = prev_close * (D("1") - limit)
            if price > upper or price < lower:
                raise ValueError("成交价超出涨跌停范围")
        if order.side == "SELL":
            return None  # 卖出需要账户可用数量校验，由调用方处理
        amount = money(price * D(order.qty))
        commissions, stamp, transfer = FeeEngine(inst).calc(order.side, amount)
        return Fill(
            fill_id=f"FILL-{bar.trade_date.strftime('%Y%m%d')}-{seq:06d}",
            order_id=order.order_id,
            account_id=order.account_id,
            code=order.code,
            side=order.side,
            price=price,
            qty=order.qty,
            amount=amount,
            commission=commissions,
            stamp_duty=stamp,
            transfer_fee=transfer,
            trade_date=bar.trade_date,
            trade_time=datetime.combine(bar.trade_date, datetime.strptime(bar.time, "%H:%M").time()),
        )


class EventEmitter:
    def __init__(self, path: str):
        self.path = path
        self.seq = 0
        self._fh = open(path, "w", encoding="utf-8")

    def emit(self, event_type: str, occurred_at: datetime, data: dict):
        self.seq += 1
        event = {
            "eventId": f"EVT-{occurred_at.strftime('%Y%m%d')}-{self.seq:06d}",
            "type": event_type,
            "occurredAt": occurred_at.isoformat(),
            "data": data,
        }
        self._fh.write(json.dumps(event, ensure_ascii=False) + "\n")
        return event

    def close(self):
        self._fh.close()


class Simulator:
    """回放行情 → 收单 → 下一根 K 线成交 → 日终结算。"""

    def __init__(self, account: Account, instruments: Dict[str, Instrument],
                 bars: Dict[str, List[Bar]], emitter: EventEmitter):
        self.account = account
        self.instruments = instruments
        self.bars = bars
        self.emitter = emitter
        self.engine = MatchingEngine(instruments)
        self.pending: List[Order] = []
        self.orders: List[Order] = []
        self.fills: List[Fill] = []
        self._order_seq = 0
        self._fill_seq = 0

    def new_order(self, code: str, side: str, qty: int, now: datetime) -> Order:
        self._order_seq += 1
        order = Order(
            order_id=f"ORD-{now.strftime('%Y%m%d')}-{self._order_seq:06d}",
            account_id=self.account.account_id,
            code=code,
            side=side,
            qty=qty,
        )
        self.pending.append(order)
        self.orders.append(order)
        self.emitter.emit("ORDER_CREATED", now, {
            "orderId": order.order_id, "code": code, "side": side, "qty": qty,
            "orderType": order.order_type,
        })
        return order

    def _settle_pending(self, bars_by_code: Dict[str, Bar], prev_close: Dict[str, Optional[Decimal]]):
        still_pending: List[Order] = []
        for order in self.pending:
            bar = bars_by_code.get(order.code)
            if bar is None:
                still_pending.append(order)
                continue
            now = datetime.combine(bar.trade_date, datetime.strptime(bar.time, "%H:%M").time())
            try:
                if order.side == "SELL":
                    pos = self.account.position(order.code)
                    if pos.qty_available < order.qty:
                        order.status = "REJECTED"
                        order.reject_reason = f"T+1 可用不足(可用 {pos.qty_available})"
                        self.emitter.emit("ORDER_REJECTED", now, {
                            "orderId": order.order_id, "reason": order.reject_reason})
                        continue
                    amount = money(bar.close * D(order.qty))
                    commission, stamp, transfer = FeeEngine(self.instruments[order.code]).calc("SELL", amount)
                    self._fill_seq += 1
                    fill = Fill(
                        fill_id=f"FILL-{bar.trade_date.strftime('%Y%m%d')}-{self._fill_seq:06d}",
                        order_id=order.order_id, account_id=order.account_id, code=order.code,
                        side="SELL", price=bar.close, qty=order.qty, amount=amount,
                        commission=commission, stamp_duty=stamp, transfer_fee=transfer,
                        trade_date=bar.trade_date, trade_time=now,
                    )
                else:
                    self._fill_seq += 1
                    fill = self.engine.fill(order, bar, prev_close.get(order.code), self._fill_seq)
                    if fill is None:
                        still_pending.append(order)
                        continue
                self.account.apply_buy(fill) if fill.side == "BUY" else self.account.apply_sell(fill)
                order.status = "FILLED"
                order.filled_qty = fill.qty
                self.fills.append(fill)
                self.emitter.emit("ORDER_FILLED", now, {
                    "fillId": fill.fill_id, "orderId": fill.order_id, "accountId": fill.account_id,
                    "code": fill.code, "side": fill.side, "price": str(fill.price), "qty": fill.qty,
                    "amount": str(fill.amount), "commission": str(fill.commission),
                    "stampDuty": str(fill.stamp_duty), "transferFee": str(fill.transfer_fee),
                    "tradeDate": fill.trade_date.isoformat(),
                })
            except ValueError as exc:
                order.status = "REJECTED"
                order.reject_reason = str(exc)
                self.emitter.emit("ORDER_REJECTED", now, {
                    "orderId": order.order_id, "reason": str(exc)})
        self.pending = still_pending

    def run(self, strategy, days: List[date]):
        codes = list(self.bars.keys())
        for day in days:
            bars_by_code: Dict[str, Bar] = {}
            prev_close: Dict[str, Optional[Decimal]] = {}
            for code in codes:
                day_bars = [b for b in self.bars[code] if b.trade_date == day]
                if not day_bars:
                    continue
                bars_by_code[code] = day_bars[-1]  # 简化：取当日最后一根 K 线撮合
                earlier = [b for b in self.bars[code] if b.trade_date < day]
                prev_close[code] = earlier[-1].close if earlier else None
            self._settle_pending(bars_by_code, prev_close)
            now = datetime.combine(day, datetime.strptime("14:55", "%H:%M").time())
            strategy(self, day, now, {c: bars_by_code[c].close for c in bars_by_code})
            last_prices = {c: bars_by_code[c].close for c in bars_by_code}
            equity = self.account.end_of_day(last_prices)
            self.emitter.emit("DAY_SETTLED", now, {
                "tradeDate": day.isoformat(), "cash": str(money(self.account.cash)),
                "equity": str(money(equity)),
                "positions": {c: p.qty_total for c, p in self.account.positions.items() if p.qty_total},
            })
