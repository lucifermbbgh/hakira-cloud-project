# PHASE2-01 交易模拟器 — 详细设计

> **版本：** v1.0 · 2026-12-07
> **阶段：** PHASE2-01 · 交易模拟器
> **状态：** 🚧 进行中（AkShare 待接）
> **前置：** [PHASE2-01 设计文档](../../design/phase2/PHASE2-01-TRADE-SIMULATOR-DESIGN.md)
> **代码：** `trade-sim/`

---

## 一、模块与类

| 模块/类 | 职责 | 关键方法 |
|---------|------|---------|
| `Instrument` | 标的属性（纯数据） | — |
| `Bar` | 单根 K 线 | — |
| `Order` | 订单（状态机字段） | — |
| `Fill` | 成交（含费用） | `total_fee` |
| `FeeEngine` | 费用计算 | `calc(side, amount)` |
| `Position` | 持仓与成本 | `cost_price` |
| `Account` | 资金 + 持仓 | `apply_buy` / `apply_sell` / `end_of_day` / `market_value` |
| `MatchingEngine` | 撮合与规则校验 | `fill(order, bar, prev_close, seq)` |
| `EventEmitter` | 事件写出 | `emit(type, occurredAt, data)` |
| `Simulator` | 回放主循环 | `run(strategy, days)` |

## 二、费用公式

```
commission  = max(amount × commission_rate, commission_min)
stamp_duty  = side == SELL ? amount × stamp_duty_rate : 0
transfer_fee= amount × transfer_fee_rate
total_fee   = commission + stamp_duty + transfer_fee
```

全部字段从 `trade_instrument` 读取，代码不写死费率。

## 三、T+1 状态机

```
买入成交:  qty_total += qty          （qty_available 不变）
日终结算:  qty_available = qty_total （解锁）
卖出成交:  qty_available -= qty; qty_total -= qty
```

卖出前校验 `qty_available >= qty`，否则订单被拒（`ORDER_REJECTED`，原因 T+1 可用不足）。

## 四、日流程（回放时序）

```
for each trading_day:
  1. 取当日最后一根 K 线作为撮合价（PHASE2-01 简化）
  2. 结算前一日提交的挂单 → ORDER_FILLED / ORDER_REJECTED
  3. 调用策略 → 提交新订单（ORDER_CREATED）
  4. 日终结算 → 解锁 T+1、估值 → DAY_SETTLED
```

**为什么"下一根 K 线成交"**：避免未来函数（用当日价格决策又用当日价格成交），是回测的最小可信模型。

## 五、金额与精度

- 全部使用 `Decimal`，金额保留 2 位（`ROUND_HALF_UP`）；
- 成本金额 = 成交金额（**不含费用**，费用进 6111，见 §六）；
- 卖出成本结转按移动加权平均：`cost_basis = cost_amount × qty / qty_total`。

## 六、会计口径约定（与 PHASE2-02 对齐）

| 项 | 口径 |
|----|------|
| 1101 入账金额 | 成交金额（不含费用） |
| 交易费用 | 借 6111 投资收益（准则口径） |
| 卖出已实现 | 卖出净额 − 结转成本 |
| 盯市 | **一期不做**（浮动盈亏只进报表） |

## 七、恒等式（校验用）

```
现金 = 初始资金 − Σ买入金额 + Σ卖出金额 − Σ费用
权益 = 现金 + Σ(持仓数量 × 最新价)
初始资金 + 已实现毛收益 − 费用 + 浮动盈亏 = 权益
```

推导：买入金额 − 卖出金额 − 费用构成现金；成本与市值之差即浮动盈亏。

## 八、输出产物

| 文件 | 格式 | 用途 |
|------|------|------|
| `out/events.jsonl` | 每行一个 CloudEvents 风格事件 | PHASE2-02 消费 |
| `out/blotter.csv` | 成交单 | 人工核对 |
| `out/summary.json` | 汇总与恒等式校验结果 | 测试报告引用 |

## 九、运行方式

```bash
cd trade-sim
python3 run_demo.py     # 合成行情 60 日，118 笔成交
python3 test_rules.py   # 4 项规则单测
```

## 十、扩展点

| 扩展 | 预留方式 |
|------|---------|
| 限价单/部分成交 | `MatchingEngine.fill` 返回多笔 Fill 列表 |
| 真实行情 | 替换 `gen_bars` 为 AkShare 读取，Bar 结构不变 |
| 停牌/不可交易 | `Instrument.tradable` + 撮合前置校验 |
| 多市场（crypto/FX） | 表已预留 `market / asset_class / currency`；费用与 T+N 参数化 |
| 滑点模型 | 在 `MatchingEngine` 内对成交价加偏移，可配置 |

## 十一、变更记录

| 版本 | 日期 | 变更 |
|------|------|------|
| v1.0 | 2026-12-07 | 首版：类设计、费用公式、T+1 状态机、时序与恒等式 |
