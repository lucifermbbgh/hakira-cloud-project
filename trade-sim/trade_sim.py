"""A股模拟交易核心（PHASE2-01：市价/限价、部分成交、撤单、真实行情）

设计原则：
1. 只负责"成交是否合理"，不碰会计；
2. 费用规则表化（佣金/印花税/过户费/T+1/涨跌停）；
3. 输出 ORDER_CREATED / ORDER_FILLED / ORDER_REJECTED / ORDER_CANCELLED / DAY_SETTLED 事件。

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


def round_to_tick(value, tick) -> Decimal:
    """按最小价位（tick）四舍五入。"""
    t = D(str(tick))
    return (D(str(value)) / t).quantize(D("1"), rounding=ROUND_HALF_UP) * t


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
    volume: int = 0            # 成交量（股）；0=未知（不做流动性约束）
    pre_close: Optional[Decimal] = None  # 前收盘（除权日已按复权折算）；None 时用上一根 K 线收盘
    trade_status: str = "NORMAL"


@dataclass
class Order:
    order_id: str
    account_id: str
    code: str
    side: str
    qty: int
    order_type: str = "MARKET"   # MARKET / LIMIT
    price: Optional[Decimal] = None
    status: str = "NEW"          # NEW / PARTIALLY_FILLED / FILLED / CANCELLED / REJECTED
    filled_qty: int = 0
    reject_reason: str = ""
    tif: str = "GTC"             # GTC / DAY
    created_date: Optional[date] = None

    @property
    def remaining_qty(self) -> int:
        return self.qty - self.filled_qty


@dataclass
class Match:
    price: Decimal
    qty: int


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
    """撮合器：市价单按当日开盘价成交；限价单触达后按 min(open, 限价)/max(open, 限价) 成交。

    规则（PHASE2-01 v1.1）：
    - 限价买单：当日 low <= 限价 即触达，成交价 = min(open, 限价)；
    - 限价卖单：当日 high >= 限价 即触达，成交价 = max(open, 限价)；
    - 市价单：成交价 = 当日 open；
    - 成交价/限价必须在 prev_close 的涨跌停范围内（按最小价位取整后比较）；
    - 委托数量必须为最小交易单位的整数倍；
    - 单笔/单日可成交数量由调用方通过 available_qty 约束（部分成交）。
    """

    def __init__(self, instruments: Dict[str, Instrument]):
        self.instruments = instruments

    def _check_band(self, price: Decimal, inst: Instrument, prev_close: Optional[Decimal], label: str):
        if prev_close is None:
            return
        limit = inst.price_limit_pct / D("100")
        upper = round_to_tick(prev_close * (D("1") + limit), inst.tick_size)
        lower = round_to_tick(prev_close * (D("1") - limit), inst.tick_size)
        if price > upper or price < lower:
            raise ValueError(f"{label}超出涨跌停范围")

    def validate(self, order: Order, inst: Instrument, prev_close: Optional[Decimal]):
        if order.qty <= 0 or order.qty % inst.lot_size != 0:
            raise ValueError(f"数量必须是 {inst.lot_size} 的整数倍")
        if order.order_type not in ("MARKET", "LIMIT"):
            raise ValueError("订单类型只支持 MARKET/LIMIT")
        if order.order_type == "LIMIT":
            if order.price is None or order.price <= 0:
                raise ValueError("限价单必须提供正的限价")
            ticks = order.price / inst.tick_size
            if ticks != ticks.to_integral_value():
                raise ValueError(f"限价必须是 {inst.tick_size} 的整数倍")
            self._check_band(order.price, inst, prev_close, "限价")

    def match(self, order: Order, bar: Bar, prev_close: Optional[Decimal],
              available_qty: Optional[int] = None) -> Optional[Match]:
        """返回 Match（price, qty）；未触达/无可用量返回 None；委托非法抛 ValueError。"""
        inst = self.instruments[order.code]
        self.validate(order, inst, prev_close)
        if order.order_type == "LIMIT":
            if order.side == "BUY":
                if bar.low > order.price:
                    return None
                price = min(bar.open, order.price)
            else:
                if bar.high < order.price:
                    return None
                price = max(bar.open, order.price)
        else:
            price = bar.open
        self._check_band(price, inst, prev_close, "成交价")
        qty = order.remaining_qty
        if available_qty is not None:
            qty = min(qty, available_qty)
        qty = (qty // inst.lot_size) * inst.lot_size
        if qty <= 0:
            return None
        return Match(price=price, qty=qty)

    def fill(self, order: Order, bar: Bar, prev_close: Optional[Decimal], seq: int) -> Optional[Fill]:
        """兼容旧接口：按撮合结果生成整笔 Fill（不施加流动性/可用量约束）。"""
        m = self.match(order, bar, prev_close, None)
        if m is None:
            return None
        inst = self.instruments[order.code]
        amount = money(m.price * D(m.qty))
        commissions, stamp, transfer = FeeEngine(inst).calc(order.side, amount)
        return Fill(
            fill_id=f"FILL-{bar.trade_date.strftime('%Y%m%d')}-{seq:06d}",
            order_id=order.order_id,
            account_id=order.account_id,
            code=order.code,
            side=order.side,
            price=m.price,
            qty=m.qty,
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
    """回放行情 → 收单 → 后续 K 线撮合 → 日终结算。

    - 交易日内的多根 K 线（如 5 分钟线）按时间顺序逐根撮合；日线则一天一根；
    - 每个交易日结束前调用策略一次（只使用当日及此前数据）；
    - 流动性约束：单日单标的可成交量 = 当日成交量 × participation_rate（取整到最小交易单位）；
      Bar.volume == 0 表示未知，不做约束；
    - 支持市价/限价、GTC/DAY、部分成交与撤单（ORDER_CANCELLED）。
    """

    def __init__(self, account: Account, instruments: Dict[str, Instrument],
                 bars: Dict[str, List[Bar]], emitter: EventEmitter,
                 participation_rate: Decimal = D("0.10")):
        self.account = account
        self.instruments = instruments
        self.bars = bars
        self.emitter = emitter
        self.engine = MatchingEngine(instruments)
        self.participation_rate = D(str(participation_rate))
        self.pending: List[Order] = []
        self.orders: List[Order] = []
        self.fills: List[Fill] = []
        self._order_seq = 0
        self._fill_seq = 0

    # ---------- 下单 / 撤单 ----------

    def new_order(self, code: str, side: str, qty: int, now: datetime,
                  order_type: str = "MARKET", price: Optional[Decimal] = None,
                  tif: str = "GTC") -> Order:
        self._order_seq += 1
        order = Order(
            order_id=f"ORD-{now.strftime('%Y%m%d')}-{self._order_seq:06d}",
            account_id=self.account.account_id,
            code=code,
            side=side,
            qty=qty,
            order_type=order_type,
            price=D(str(price)) if price is not None else None,
            tif=tif,
            created_date=now.date(),
        )
        self.pending.append(order)
        self.orders.append(order)
        self.emitter.emit("ORDER_CREATED", now, {
            "orderId": order.order_id, "code": code, "side": side, "qty": qty,
            "orderType": order_type,
            "price": str(order.price) if order.price is not None else None,
            "tif": tif,
        })
        return order

    def cancel_order(self, order_id: str, now: Optional[datetime] = None,
                     reason: str = "USER_CANCEL") -> bool:
        """撤销一笔未完成的挂单（NEW/PARTIALLY_FILLED）。"""
        for order in list(self.pending):
            if order.order_id == order_id:
                order.status = "CANCELLED"
                self.pending.remove(order)
                ts = now or datetime.now()
                self.emitter.emit("ORDER_CANCELLED", ts, {
                    "orderId": order.order_id, "code": order.code, "side": order.side,
                    "qty": order.qty, "filledQty": order.filled_qty,
                    "cancelledQty": order.remaining_qty,
                    "reason": reason, "orderType": order.order_type,
                    "price": str(order.price) if order.price is not None else None,
                })
                return True
        return False

    # ---------- 撮合 ----------

    def _liquidity(self, bars_by_code: Dict[str, Bar]) -> Dict[str, Optional[int]]:
        result: Dict[str, Optional[int]] = {}
        for code, bar in bars_by_code.items():
            inst = self.instruments[code]
            vol = getattr(bar, "volume", 0) or 0
            if self.participation_rate > 0 and vol > 0:
                cap = int((D(vol) * self.participation_rate) // inst.lot_size) * inst.lot_size
                result[code] = cap
            else:
                result[code] = None
        return result

    def _emit_fill(self, fill: Fill, now: datetime):
        self.emitter.emit("ORDER_FILLED", now, {
            "fillId": fill.fill_id, "orderId": fill.order_id, "accountId": fill.account_id,
            "code": fill.code, "side": fill.side, "price": str(fill.price), "qty": fill.qty,
            "amount": str(fill.amount), "commission": str(fill.commission),
            "stampDuty": str(fill.stamp_duty), "transferFee": str(fill.transfer_fee),
            "tradeDate": fill.trade_date.isoformat(),
        })

    def _settle_pending(self, bars_by_code: Dict[str, Bar], prev_close: Dict[str, Optional[Decimal]]):
        liquidity = self._liquidity(bars_by_code)
        still_pending: List[Order] = []
        for order in self.pending:
            bar = bars_by_code.get(order.code)
            if bar is None:
                still_pending.append(order)   # 停牌/无行情：挂单保留
                continue
            now = datetime.combine(bar.trade_date, datetime.strptime(bar.time, "%H:%M").time())
            # DAY 单：次一交易日仍未成交则过期
            if order.tif == "DAY" and order.created_date is not None and order.created_date < bar.trade_date:
                order.status = "CANCELLED"
                self.emitter.emit("ORDER_CANCELLED", now, {
                    "orderId": order.order_id, "code": order.code, "side": order.side,
                    "qty": order.qty, "filledQty": order.filled_qty,
                    "cancelledQty": order.remaining_qty,
                    "reason": "EXPIRED", "orderType": order.order_type,
                    "price": str(order.price) if order.price is not None else None,
                })
                continue
            try:
                inst = self.instruments[order.code]
                avail = liquidity.get(order.code)
                if order.side == "SELL":
                    pos = self.account.position(order.code)
                    if pos.qty_available <= 0:
                        order.status = "REJECTED"
                        order.reject_reason = f"T+1 可用不足(可用 {pos.qty_available})"
                        self.emitter.emit("ORDER_REJECTED", now, {
                            "orderId": order.order_id, "reason": order.reject_reason})
                        continue
                    avail_qty = pos.qty_available if avail is None else min(avail, pos.qty_available)
                else:
                    avail_qty = avail
                m = self.engine.match(order, bar, prev_close.get(order.code), avail_qty)
                if m is None:
                    still_pending.append(order)
                    continue
                amount = money(m.price * D(m.qty))
                commission, stamp, transfer = FeeEngine(inst).calc(order.side, amount)
                self._fill_seq += 1
                fill = Fill(
                    fill_id=f"FILL-{bar.trade_date.strftime('%Y%m%d')}-{self._fill_seq:06d}",
                    order_id=order.order_id, account_id=order.account_id, code=order.code,
                    side=order.side, price=m.price, qty=m.qty, amount=amount,
                    commission=commission, stamp_duty=stamp, transfer_fee=transfer,
                    trade_date=bar.trade_date, trade_time=now,
                )
                try:
                    if fill.side == "BUY":
                        self.account.apply_buy(fill)
                    else:
                        self.account.apply_sell(fill)
                except ValueError as exc:
                    order.status = "REJECTED"
                    order.reject_reason = str(exc)
                    self.emitter.emit("ORDER_REJECTED", now, {
                        "orderId": order.order_id, "reason": str(exc)})
                    continue
                order.filled_qty += fill.qty
                order.status = "FILLED" if order.filled_qty >= order.qty else "PARTIALLY_FILLED"
                if order.status == "PARTIALLY_FILLED":
                    still_pending.append(order)
                self.fills.append(fill)
                self._emit_fill(fill, now)
                if liquidity.get(order.code) is not None:
                    liquidity[order.code] -= fill.qty
            except ValueError as exc:
                order.status = "REJECTED"
                order.reject_reason = str(exc)
                self.emitter.emit("ORDER_REJECTED", now, {
                    "orderId": order.order_id, "reason": str(exc)})
        self.pending = still_pending

    # ---------- 回放主循环 ----------

    def _prev_close(self, code: str, day: date, day_bars: List[Bar]) -> Optional[Decimal]:
        # 优先使用行情自带的前收盘（除权日已按复权折算）
        for b in day_bars:
            if b.pre_close is not None:
                return b.pre_close
        earlier = [b for b in self.bars.get(code, []) if b.trade_date < day]
        if not earlier:
            return None
        earlier.sort(key=lambda b: (b.trade_date, b.time))
        return earlier[-1].close

    def run(self, strategy, days: List[date]):
        last_close: Dict[str, Decimal] = {}
        for day in days:
            day_bars_by_code: Dict[str, List[Bar]] = {}
            for code in self.bars:
                todays = sorted([b for b in self.bars[code] if b.trade_date == day], key=lambda b: b.time)
                if todays:
                    day_bars_by_code[code] = todays
            # 当日所有时间片（日线只有 1 个；分钟线按时间顺序逐根撮合）
            times = sorted({b.time for lst in day_bars_by_code.values() for b in lst})
            prev_close = {code: self._prev_close(code, day, lst) for code, lst in day_bars_by_code.items()}
            for t in times:
                bars_at_t = {code: next(b for b in lst if b.time == t)
                             for code, lst in day_bars_by_code.items() if any(b.time == t for b in lst)}
                self._settle_pending(bars_at_t, prev_close)
            last_prices = {code: lst[-1].close for code, lst in day_bars_by_code.items()}
            last_close.update(last_prices)
            now = datetime.combine(day, datetime.strptime("14:55", "%H:%M").time())
            strategy(self, day, now, dict(last_prices))
            equity = self.account.end_of_day(last_close)
            self.emitter.emit("DAY_SETTLED", now, {
                "tradeDate": day.isoformat(), "cash": str(money(self.account.cash)),
                "equity": str(money(equity)),
                "positions": {c: p.qty_total for c, p in self.account.positions.items() if p.qty_total},
            })
