# PHASE2-01 交易模拟器 — 详细设计

> **版本：** v1.1 · 2026-12-15
> **阶段：** PHASE2-01 · 交易模拟器
> **状态：** ✅ 开发/测试完成（真实行情、限价/部分成交；待验收）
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
| `MatchingEngine` | 撮合与规则校验 | `validate(...)`、`match(order, bar, prev_close, available_qty)`、`fill()`（兼容旧接口） |
| `market_data.py`（v1.1） | 真实行情读取（`/market/**`，纯标准库 urllib） | `fetch_instrument` / `fetch_daily_bars` / `fetch_minute_bars` / `last_n_trading_days` |
| `run_real.py`（v1.1） | 真实行情回放入口 | 默认 7 交易日；`--interval daily\|minute`、`--participation-rate`、`--codes` |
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

## 十、真实行情与限价/部分成交（v1.1）

### 10.1 数据源

- `market_data.py` 直连 trade 服务 `http://localhost:9040`（dev 免 JWT；生产需网关 token）：
  `/market/instruments`（名称/最小单位/最小价位/涨跌停/T+N）、`/market/bars/daily`（未复权 OHLCV + preClose + volume）、`/market/bars/minute`（5 分钟线）、`/market/calendar`；
- `Bar` 增加 `volume`、`pre_close`、`trade_status`；`pre_close` 优先取行情自带值（除权日已折算），否则取上一根 K 线收盘；
- 费率按资产类别默认（STOCK：佣金万 2.5 最低 5 元、印花税 0.05%、过户费 0.001%；ETF：印花税/过户费 0）；
- **默认回放窗口 7 个交易日**（`--days`，量化高频定位不拉长历史）；已采集的 42 个交易日 5 分钟线保留用于日内路径验证；
- 停牌（当日无 bar）不撮合、挂单保留；回放策略只使用 ≤ 当日数据。

### 10.2 订单与撮合

| 项 | 规则 |
|----|------|
| `Order` 新增字段 | `order_type`（MARKET/LIMIT）、`price`、`tif`（GTC/DAY）、`created_date`、`remaining_qty` |
| 市价单 | 下一根 K 线开盘价成交（日线=次日开盘；分钟线=次日首个时段开盘） |
| 限价买 | 当日 low ≤ 限价 触达，成交价 = min(open, 限价) |
| 限价卖 | 当日 high ≥ 限价 触达，成交价 = max(open, 限价) |
| 涨跌停 | 限价与成交价 ∈ 前收 × (1 ± price_limit_pct)（按最小价位取整后比较），否则 ORDER_REJECTED |
| 部分成交 | 单日单标的可成交量 = 当日 volume × participation_rate（默认 0.10，按手取整）；不足部分留待后续 K 线（GTC），订单状态 PARTIALLY_FILLED |
| 撤单 | `Simulator.cancel_order(order_id, now, reason)` → ORDER_CANCELLED；DAY 单次一交易日未成交 → EXPIRED |
| 多 K 线 | `Simulator.run` 按当日所有时间片（日线 1 个 / 分钟线按时间）逐根撮合，日终再调用策略并结算 |
| 流动性扣减 | 同一标的当日多笔订单共享当日可成交量上限（成交后扣减） |
| 卖出约束 | T+1：`qty_available` 不足的部分不成交（可用为 0 则拒单）；买入现金不足 → 拒单 |

### 10.3 真实行情回放输出

- `run_real.py` 默认：日线、最近 7 个交易日、标的 600000/510300/000001/159915/512880、参与率 10%、初始资金 20 万；
- 演示策略：有可用持仓则卖、否则买；奇数位标的用限价单（买 -0.5% / 卖 +0.5%），超 1 个交易日未成交的限价单撤销（TIMEOUT）；最后一日不下新单；
- 产物：`out-real/events.jsonl`、`blotter.csv`、`summary.json`；`review.py --dir out-real`、`replay.py --events out-real/events.jsonl`；
- 恒等式口径不变；`summary.json` 增加 orders（market/limit/filled/partially_filled/cancelled/rejected/pending）与 window。

## 十一、扩展点

| 扩展 | 预留方式 |
|------|---------|
| 限价单/部分成交 | `MatchingEngine.fill` 返回多笔 Fill 列表 |
| 真实行情 | 替换 `gen_bars` 为 AkShare 读取，Bar 结构不变 |
| 停牌/不可交易 | `Instrument.tradable` + 撮合前置校验 |
| 多市场（crypto/FX） | 表已预留 `market / asset_class / currency`；费用与 T+N 参数化 |
| 滑点模型 | 在 `MatchingEngine` 内对成交价加偏移，可配置 |

## 十二、变更记录

| 版本 | 日期 | 变更 |
|------|------|------|
| v1.0 | 2026-12-07 | 首版：类设计、费用公式、T+1 状态机、时序与恒等式 |
| v1.1 | 2026-12-15 | 真实行情源 market_data、run_real、限价/部分成交/撤单/DAY/停牌、多 K 线逐根撮合、默认 7 日窗口 |
