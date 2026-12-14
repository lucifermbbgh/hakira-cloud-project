# 账簿系统 — A股交易闭环与量化路线（v1.0）

> **版本：** v1.1 · 2026-12-14
> **范围：** 本阶段只做 **A 股（含 ETF）二级市场**；加密货币 / 外汇**只记录、不开发**，仅预留扩展字段
> **目标：** 用自建薄模拟器打通「成交 → 记账 → 对账 → 审计」闭环，为长期自用量化平台打底
> **关联：** [V3 需求](V3-BLOCKCHAIN-QUANT-REQUIREMENTS.md) · [待推进清单](PENDING-WORK-CHECKLIST.md) · [命名约定](../conventions/NAMING-CONVENTIONS.md)

---

## 0. 一句话

先不碰真实交易和区块链：用 300 行左右的 Python 模拟器产出「订单/成交/费用/持仓」事件，让现有 Java 账簿把凭证记对、把账对平、把异常查出来。验证通过后，再把成交来源换成真实网关（QMT）、把审计换成流式、把存证换成链上。

---

## 1. 范围与非目标

### 1.1 本期范围

| 维度 | 内容 |
|---|---|
| 市场 | A 股股票、场内 ETF（上交所 / 深交所） |
| 交易方式 | 二级市场买入/卖出；市价单、限价单；部分成交 |
| 交易制度 | T+1（当日买入不可卖）、涨跌停、100 股/份最小单位、交易时段 |
| 费用 | 佣金（万 2.5，最低 5 元）、印花税（股票卖出 0.05%，ETF 免）、过户费（0.001%）、滑点模型 |
| 账户 | 单模拟资金账户，初始虚拟资金 **20 万元**（对齐同花顺模拟盘习惯） |
| 数据 | 日线 + 分钟线（AkShare/Tushare），交易日历 |
| 记账 | 成交 → 凭证；持仓/现金/成本/已实现盈亏 |
| 审计 | 事件与凭证一致性、规则校验、对账报告 |

### 1.2 明确不做（本期）

- ❌ 加密 / 外汇交易（只留字段）
- ❌ 融资融券、期权、期货、ETF 一级申赎
- ❌ 真实券商下单、真实资金
- ❌ Kafka/Flink/Spark（先用 Java 定时任务 + SQL）
- ❌ 区块链上链（等闭环验证后再做）
- ❌ 前端（后端完成后另开对话）

### 1.3 为未来预留（只加字段，不实现）

`market`（SSE/SZSE/BINANCE/FX）、`asset_class`（STOCK/ETF/CRYPTO/FX）、`currency`（CNY/USDT/USD）、`multiplier`、`margin_rate`、`settle_cycle`。

---

## 2. 目标架构

```
┌────────────────────────────┐        事件(JSON)        ┌─────────────────────────┐
│  Python 模拟器              │ ───────────────────────▶ │  Java 交易域(Trade)      │
│  · 行情回放/撮合            │   ORDER_FILLED 等        │  · 订单/成交/持仓/账户    │
│  · 费用/滑点/T+1           │ ◀─────────────────────── │  · 记账适配(生成凭证)     │
│  · 账户/持仓状态            │       HTTP/REST          │  · 幂等 + outbox         │
└────────────────────────────┘                          └───────────┬─────────────┘
                                                                     │ 复用现有 Mapper
                                                                     ▼
                                                          ┌─────────────────────────┐
                                                          │ MySQL hakira_ledger      │
                                                          │ trade_* + journal_*      │
                                                          └───────────┬─────────────┘
                                                                     ▼
                                                          ┌─────────────────────────┐
                                                          │ 对账 + 审计规则(定时 SQL) │
                                                          └─────────────────────────┘
```

**边界原则**：
1. 模拟器只负责"成交是否合理"，不碰会计；
2. 记账只认事件，不认模拟器内部状态；
3. 对账是独立进程/任务，不嵌在记账里（保证可怀疑、可复核）。

---

## 3. 关键设计决策（ADR 摘要）

| ID | 决策 | 理由 |
|----|------|------|
| ADR-Q1 | **A 股先行**，crypto/FX 只留字段 | 先验证最复杂的 A 股规则（T+1、涨跌停、印花税），其余市场是"简化版" |
| ADR-Q2 | **自建薄模拟器**，不接现成平台 | 需要可控的边界场景与事件格式；QMT 依赖 Windows + 券商权限 |
| ADR-Q3 | 事件先走 **HTTP/REST + outbox 表**，Kafka 后置 | 当前量级不需要消息中间件；先保证幂等和可重放 |
| ADR-Q4 | 交易域**独立模块** `hakira-ledger-trade` | 与会计域解耦，未来换真实网关不动账务 |
| ADR-Q5 | 会计口径：**交易性金融资产（1101）** | 自用组合按公允价值计量；是否日终盯市待确认（见 §9 问题 1） |

---

## 4. 最小数据模型

| 表 | 关键字段 | 说明 |
|----|---------|------|
| `trade_instrument` | code, name, market, type, lot_size, tick_size, price_limit_pct, t_plus, stamp_duty_rate, transfer_fee_rate, commission_rate, commission_min | 标的属性（股票/ETF 差异全在这里） |
| `trade_account` | account_id, initial_cash, cash_total, cash_available, frozen_cash | 模拟资金账户 |
| `trade_order` | order_id, account_id, code, side, order_type, price, qty, filled_qty, status, created_at | 订单状态机 |
| `trade_fill` | fill_id ⭐唯一, order_id, code, side, price, qty, amount, commission, stamp_duty, transfer_fee, trade_date, trade_time | 成交明细 |
| `trade_position` | account_id, code, qty_total, qty_available, qty_frozen, cost_amount, cost_price, last_price | 持仓（T+1 可用数量） |
| `trade_settlement` | trade_date, cash_delta, position_delta, status | 日终结算 |
| `trade_event_outbox` | event_id ⭐唯一, type, payload, status, retry_count | 事件发件箱（幂等重放） |

**凭证关联键**：`trade_fill.fill_id` → `journal_entry.voucher_no`（一成交一凭证），用于对账与追溯。

---

## 5. 事件契约

```json
{
  "eventId": "EVT-20261208-000001",
  "type": "ORDER_FILLED",
  "occurredAt": "2026-12-08T09:35:12+08:00",
  "data": {
    "fillId": "FILL-20261208-000001",
    "orderId": "ORD-20261208-000001",
    "accountId": "SIM-001",
    "code": "600000",
    "side": "BUY",
    "price": 10.25,
    "qty": 1000,
    "amount": 10250.00,
    "commission": 5.00,
    "stampDuty": 0.00,
    "transferFee": 0.10,
    "tradeDate": "2026-12-08"
  }
}
```

事件类型：`ORDER_CREATED` / `ORDER_FILLED` / `ORDER_CANCELLED` / `DAY_SETTLED`。
幂等键：`fillId`（或 `eventId`），重复投递只记一次账。

---

## 6. 凭证映射规则（A 股）

| 场景 | 借方 | 贷方 | 说明 |
|---|---|---|---|
| 买入成交 | 1101 交易性金融资产（成交金额） | 1002 银行存款 | 成本按成交价 × 数量 |
| 买入费用 | 6111 投资收益 | 1002 银行存款 | 佣金/过户费计入当期损益（准则口径） |
| 卖出成交 | 1002 银行存款 | 1101 交易性金融资产（结转成本） | 结转成本按移动加权平均或 FIFO |
| 卖出差额 | 1002 / 6111 | 6111 / 1002 | 盈利贷 6111，亏损借 6111 |
| 卖出费用 | 6111 投资收益 | 1002 银行存款 | 佣金 + 印花税 + 过户费 |
| 分红（后期） | 1002 / 1121 | 6111 | 红利税按持股期限 |
| 日终盯市（可选） | 1101 / 6101 | 6101 / 1101 | 公允价值变动，待确认是否启用 |

**规则**：每张凭证必须借贷平衡；`fill_id` 唯一防重复；凭证摘要含成交编号便于追溯。

---

## 7. 对账口径（差异必须 = 0）

| 对账项 | 左侧（交易域） | 右侧（账簿） |
|---|---|---|
| 持仓数量 | `trade_position.qty_total` | 1101 明细按标的汇总的数量 |
| 持仓成本 | `trade_position.cost_amount` | 1101 明细按标的汇总的余额 |
| 可用资金 | `trade_account.cash_available` | 1002 余额 − 冻结 |
| 已实现盈亏 | Σ 成交（卖价−成本）×数量 − 费用 | 6111 本期发生额 |
| 费用合计 | Σ 佣金 + 印花税 + 过户费 | 6111 中费用部分 |

输出：每日 `reconciliation_report`（差异明细 + 结论）。

---

## 8. 审计规则（先批后流）

| # | 规则 | 触发方式 |
|---|------|---------|
| 1 | 同一 `fill_id` 重复记账 | 定时 SQL |
| 2 | 成交无对应凭证 / 凭证无对应成交 | 定时 SQL |
| 3 | 卖出数量 > 可用数量（T+1 违规） | 模拟器拦截 + 事后复核 |
| 4 | 成交价格偏离当日行情 > 5% | 定时 SQL |
| 5 | 现金余额为负 | 定时 SQL |
| 6 | 成本结转金额与持仓成本不符 | 定时 SQL |
| 7 | 记账日期跨期（成交日 ≠ 凭证日） | 定时 SQL |
| 8 | 涨跌停/停牌期间成交 | 模拟器拦截 + 复核 |

---

## 9. 待确认问题（开发前）

| # | 问题 | 建议默认 |
|---|------|---------|
| 1 | 是否做**日终盯市**（公允价值变动 6101）？ | ✅ 已定：**一期不做**，二期再做 |
| 2 | 交易费用计入**投资收益**还是计入**成本**？ | ✅ 已定：按准则计入 **6111 投资收益** |
| 3 | 数据源用 **AkShare（免费）** 还是 Tushare Pro（需积分）？ | ✅ 已定：**AkShare** |
| 4 | 初始虚拟资金、账户数？ | ✅ 已定：**20 万、单账户** |
| 5 | 是否需要"底仓 T+0 回转"（先卖后买）？ | ✅ 已定：**一期支持** |
| 6 | 分红送转是否一期做？ | ✅ 已定：**一期不做**，二期再做 |

---

## 10. 分期路线与排期

> **2026-12-14 重排**：二期交易先做数据；范围限定 A 股/ETF，存储先用 MySQL。阶段验收勾选见本文 §10.5。

### 10.1 执行顺序

| 顺序 | 阶段 | 周次 | 日期 | 交付物 | 状态 |
|---:|------|------|------|--------|------|
| 1 | PHASE2-05 行情数据采集 | W1–W4 | 12-15 ~ 01-09 | 标的/日历/日线/复权/质量/查询 API | 🚧 开发中（表/API/采集器骨架） |
| 2 | PHASE2-04 事件化 | W5 | 01-12 ~ 01-16 | outbox、事件重放、幂等消费 | ⬜ 设计待补 |
| 3 | PHASE2-01 模拟器接真实行情 | W6 | 01-19 ~ 01-23 | 真实行情回放、限价/部分成交 | 🚧 合成行情完成 |
| 4 | PHASE2-06 组合与风控 | W7–W8 | 01-26 ~ 02-06 | 多标的组合、仓位、限额/止损 | ⬜ 设计待补 |
| 5 | 信号 / 区块链 | 待排 | — | 因子、信号、存证 | ⬜ 后续 |

> PHASE2-02 交易记账、PHASE2-03 审计规则已提前完成，不重复排期。

### 10.2 阶段出口

| 阶段 | 出口标准 |
|------|---------|
| PHASE2-05 | 日线覆盖率 ≥ 99%；重复/OHLC 违规 0；任务可重跑；查询 API 可用 |
| PHASE2-04 | 事件重放 10 次账簿结果不变 |
| PHASE2-01 | 真实行情回放一周，现金/持仓/权益差额 0 |
| PHASE2-06 | 组合净值曲线 + 风险指标 + 每日对账 |

### 10.3 文档索引

| 阶段 | 设计 | 详细设计 | 测试报告 |
|------|------|---------|---------|
| PHASE2-01 | [设计](../design/phase2/PHASE2-01-TRADE-SIMULATOR-DESIGN.md) | [详设](../detailed-design/phase2/PHASE2-01-TRADE-SIMULATOR-DETAILED-DESIGN.md) | [测试](../test/phase2/PHASE2-01-TRADE-SIMULATOR-TEST-REPORT.md) |
| PHASE2-02 | [设计](../design/phase2/PHASE2-02-TRADE-BOOKING-DESIGN.md) | [详设](../detailed-design/phase2/PHASE2-02-TRADE-BOOKING-DETAILED-DESIGN.md) | [测试](../test/phase2/PHASE2-02-TRADE-BOOKING-TEST-REPORT.md) |
| PHASE2-03 | [设计](../design/phase2/PHASE2-03-AUDIT-RULES-DESIGN.md) | [详设](../detailed-design/phase2/PHASE2-03-AUDIT-RULES-DETAILED-DESIGN.md) | [测试](../test/phase2/PHASE2-03-AUDIT-RULES-TEST-REPORT.md) |
| PHASE2-05 | [设计](../design/phase2/PHASE2-05-MARKET-DATA-DESIGN.md) | [详设](../detailed-design/phase2/PHASE2-05-MARKET-DATA-DETAILED-DESIGN.md) | 开发后补 |

### 10.4 总工期

| 阶段 | 周数 |
|------|------|
| PHASE2-05 数据采集 | 4 周 |
| PHASE2-04 事件化 | 1 周 |
| PHASE2-01 真实行情 | 1 周 |
| PHASE2-06 组合/风控 | 2 周 |
| 小计 | 8 周 |

信号、区块链另排；春节假期顺延。

### 10.5 阶段验收勾选

> 只使用正式的 PHASE2-NN 编号；不再使用 M1/M2 等临时编号。勾选规则：开发/测试/验收三列全部 `[x]` 才算完成，且必须有测试报告或验收记录。

| 阶段 | 交付内容 | 开发 | 测试 | 验收 | 证据 |
|------|---------|:---:|:---:|:---:|------|
| PHASE2-01 | 合成行情、撮合、T+1、费用 | [x] | [x] | [x] | [测试报告](../test/phase2/PHASE2-01-TRADE-SIMULATOR-TEST-REPORT.md) |
| PHASE2-01 | AkShare 真实行情、限价/部分成交 | [ ] | [ ] | [ ] | 待办 |
| PHASE2-02 | 成交→凭证、幂等、四项对账 | [x] | [x] | [x] | [测试报告](../test/phase2/PHASE2-02-TRADE-BOOKING-TEST-REPORT.md) |
| PHASE2-03 | 8 条审计规则、异常/处置/跑批 | [x] | [x] | [x] | [测试报告](../test/phase2/PHASE2-03-AUDIT-RULES-TEST-REPORT.md) |
| PHASE2-04 | outbox、事件重放、幂等消费 | [ ] | [ ] | [ ] | 设计待补 |
| PHASE2-05 | 标的、交易日历、数据源适配 | [ ] | [ ] | [ ] | 开发中；[设计](../design/phase2/PHASE2-05-MARKET-DATA-DESIGN.md) |
| PHASE2-05 | 日线、复权因子、历史回填 | [ ] | [ ] | [ ] | 待开发 |
| PHASE2-05 | 质量规则、任务状态、重试/幂等 | [ ] | [ ] | [ ] | 待开发 |
| PHASE2-05 | 分钟线/指数/查询 API | [ ] | [ ] | [ ] | 查询 API 已就绪，分钟/指数待开发 |
| PHASE2-06 | 多标的组合、仓位、限额/止损 | [ ] | [ ] | [ ] | 设计待补 |

阶段结束由复核人对照证据勾选；代码提交不等于验收。

---

## 11. 风险与预案

| 风险 | 影响 | 预案 |
|------|------|------|
| 复权价 vs 成交价混用 | 记账金额错 | 数据层存未复权价 + 复权因子；记账只用真实成交价 |
| 分红送转/除权 | 持仓与成本失真 | 二期实现；一期样本避开除权日 |
| 停牌/ST/退市 | 模拟成交不合理 | 标的配置加 `tradable` 标记；停牌日拒单 |
| 会计口径争议 | 后期返工 | 先按 §9 默认口径，PHASE2-02 结束前确认 |
| 模拟器与真实规则差异 | 验证结论失真 | 规则表化（涨跌停/费用/T+1 全配置）；二期用真实成交样本回归 |
| 事件丢失/重复 | 账实不符 | outbox + 幂等键 + 重放测试 |

---

## 12. 变更记录

| 版本 | 日期 | 变更 |
|------|------|------|
| v1.0 | 2026-12-07 | 首版：确定 A 股范围、自建模拟器、PHASE2-01–06 路线与 12 周排期 |
| v1.1 | 2026-12-14 | 数据先行重排；A股/ETF + MySQL；修复排期表格 |
