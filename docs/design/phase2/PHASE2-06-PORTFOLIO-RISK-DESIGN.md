# PHASE2-06 组合与风控 — 设计文档

> **版本：** v1.0 · 2026-12-16
> **阶段：** PHASE2-06（组合与风控）
> **状态：** ✅ 开发/测试完成（待验收）
> **模块：** hakira-ledger-trade（组合/风控接口）· data-collector（行情来源）
> **关联：** [ROADMAP](../../requirements/ROADMAP.md) · [ARCHITECTURE](../ARCHITECTURE.md) §6.2 / §6.2.4

---

## 一、阶段目标

在真实行情与事件化交易闭环之上提供**多标的组合**与**风控**能力：目标权重、当前持仓/仓位对照、再平衡建议、限额校验、止损/止盈与告警。

## 二、范围

### 2.1 本期做

- 投资组合（`portfolio`）：挂在交易账户（`trade_account`）上，含成分（`portfolio_item`）与目标权重（0~1）；
- 组合详情：目标权重 vs 当前持仓，现金/持仓市值/总权益、当前权重、浮动盈亏、止损/止盈触发状态、违规项；
- 再平衡建议：按目标权重与最新价计算目标数量（按手取整）与买卖差额；
- 风控限额（`portfolio_risk_limit`）：单标的最大权重、总仓位上限、单笔委托金额上限、默认止损/止盈；
- 风控评估与委托前试算：限额/止损/止盈与单笔金额、现金、T+1 可卖数量检查；
- 风控告警（`risk_alert`）：扫描（手动）与成交后触发（自动）生成，OPEN/ACKED 状态，去重与确认；
- 接口：`/trade/portfolio/**` 与 `/trade/risk/**`（Knife4j 分组「组合」「风控」）。

### 2.2 本期不做

- 多账户/多组合资金分配、跨账户再平衡；
- 自动下单（再平衡/止损只给建议与告警，**不自动执行交易**）；
- 净值曲线/绩效归因（历史快照）；
- 组合级信号/因子模型；
- 定时自动扫描（本期为手动 `/trade/risk/scan` + 成交后触发；后续可加调度）。

## 三、总体设计

```text
行情（market_daily_bar 最新收盘）       交易账户（trade_account / trade_position）
        │                                              │
        └──────────────┬───────────────────────────────┘
                       ▼
              PortfolioService.detail —— 目标权重 vs 当前持仓、现金/权益、止损止盈状态、违规项
                       │
         ┌─────────────┼─────────────────┬──────────────────────┐
         ▼             ▼                 ▼                      ▼
  /trade/portfolio  /rebalance    /risk（只读评估）   /portfolio/{id}/risk/check（试算）
                                                       │
                                        /trade/risk/scan（落告警） ←─ TradeBookingService.book() 成交后触发
                                                       │
                                                  risk_alert（OPEN → ACKED）
```

**关键口径：**

| 项 | 口径 |
|----|------|
| 当前价 | 最新日线收盘价（`market_daily_bar`），无行情时依次取 `trade_position.last_price`、`cost_price` |
| 持仓市值 | Σ 数量 × 当前价（`trade_position.qty_total`） |
| 总权益 | 账户现金（`cash_total`）+ 持仓市值 |
| 权重 | 状态持仓市值 / 总权益（0~1 小数，保留 4 位） |
| 浮盈浮亏 | (当前价 − 成本价) / 成本价（`cost_price`） |
| 止损/止盈 | 成分级阈值优先，否则组合默认；`pnlPct ≤ stopLossPct` 触发止损，`pnlPct ≥ takeProfitPct` 触发止盈 |
| 再平衡 | 目标数量 = floor(总权益×目标权重/价格/每手)×每手；差额 = 目标 − 当前；金额按最新价估算（未计费用） |

## 四、数据模型（file/phase26_portfolio_risk.sql）

| 表 | 关键字段 | 说明 |
|----|---------|------|
| `portfolio` | portfolio_id(PK), name, account_id, status, description | 组合；同账户名称唯一 |
| `portfolio_item` | portfolio_id+code(PK), target_weight, stop_loss_pct, take_profit_pct, enabled | 成分与目标权重（0~1）、止损（负值）/止盈（正值） |
| `portfolio_risk_limit` | portfolio_id(PK), max_single_weight, max_total_position, max_order_amount, default_stop_loss_pct, default_take_profit_pct | 限额；默认单标的 50%、总仓位 100% |
| `risk_alert` | alert_id(PK), portfolio_id, account_id, code, rule_type, severity, status, message, metric_value, limit_value, trade_date, created_at, acked_at, acked_by | 风控告警（OPEN/ACKED） |

种子：`PF-001 模拟组合-核心`（SIM-001）：600000 40% / 510300 30% / 000001 20%（现金 10%）；限额：单标的 50%、总仓位 90%、单笔 50,000、默认止损 −8%、默认止盈 +15%。

## 五、风控规则

| 规则类型 | 级别 | 触发 | 来源 |
|---------|------|------|------|
| `MAX_SINGLE_WEIGHT` | HIGH | 持仓权重 > maxSingleWeight | 评估/扫描/成交后触发 |
| `MAX_TOTAL_POSITION` | MEDIUM | 总仓位 > maxTotalPosition | 评估/扫描/成交后触发 |
| `STOP_LOSS` | HIGH | pnlPct ≤ 生效止损阈值 | 评估/扫描/成交后触发 |
| `TAKE_PROFIT` | LOW | pnlPct ≥ 生效止盈阈值 | 评估/扫描/成交后触发 |
| `MAX_ORDER_AMOUNT` | MEDIUM | 委托金额 > maxOrderAmount | 仅委托前试算 |
| `INSUFFICIENT_CASH` | HIGH | 买入委托金额 > 可用现金 | 仅委托前试算 |
| `INSUFFICIENT_POSITION` | HIGH | 卖出数量 > T+1 可卖数量 | 仅委托前试算 |

- 告警去重：同一 组合 + 标的 + 规则 已有 OPEN 告警时不再创建；
- 告警不自动关闭：需人工确认（`POST /trade/risk/alerts/{alertId}/ack`）→ ACKED（记录 acked_at/acked_by）；
- 配置校验：目标权重 0~1、单标的权重 ≤ maxSingleWeight、合计 ≤ maxTotalPosition；更新限额时也校验既有成分是否满足新限额；
- 只做建议与告警，**不阻断** `POST /trade/fills` 成交受理（成交后触发评估仅记告警）。

## 六、接口

| 方法 | 路径 | 说明 |
|------|------|------|
| GET | /trade/portfolio | 组合列表 |
| POST | /trade/portfolio | 创建组合（名称/账户/成分/限额） |
| GET | /trade/portfolio/{portfolioId} | 组合详情（目标 vs 当前、权益、违规项） |
| PUT | /trade/portfolio/{portfolioId}/items | 整体替换成分 |
| GET | /trade/portfolio/{portfolioId}/rebalance | 再平衡建议 |
| GET | /trade/portfolio/{portfolioId}/risk-limit | 查询限额 |
| PUT | /trade/portfolio/{portfolioId}/risk-limit | 更新限额 |
| GET | /trade/portfolio/{portfolioId}/risk | 风控评估（只读） |
| POST | /trade/portfolio/{portfolioId}/risk/check | 委托前试算（不落库） |
| POST | /trade/risk/scan?portfolioId= | 扫描并生成告警 |
| GET | /trade/risk/alerts?portfolioId=&status=&ruleType=&limit= | 告警列表 |
| POST | /trade/risk/alerts/{alertId}/ack | 确认告警 |

## 七、验收标准

- [x] 组合/成分/限额表与示例组合 PF-001（dev/uat 建表并种子）；
- [x] 组合详情、再平衡建议、风控评估、委托前试算、告警扫描/确认接口可用（Knife4j 中文说明）；
- [x] 限额校验：单标的/总仓位/合计超限被 1000 拒绝；
- [x] 扫描生成 STOP_LOSS/TAKE_PROFIT 告警并去重；告警确认后再确认返回 1000；
- [x] 成交受理后自动触发评估并生成告警（onFill）；
- [x] 清理测试数据后 dev 恢复基线：成交 118 / 关联 118 / 凭证 119 / 现金 184,786.81 / 对账差额 0；
- [x] `smoke_accounting.py`（含 portfolio & risk 只读检查）通过、`doc-lint` 0/0。

## 八、风险与边界

| 风险/边界 | 说明 |
|-----------|------|
| 估值用最新日线收盘（非实时） | 盘后/回放定位；实时监控需接入分钟线/盘中价（后续） |
| 仅告警不自动平仓/拒单 | 符合"不做实盘自动执行"的合规边界；执行层如需接入可消费 risk_alert |
| 定时扫描未启用 | 手动扫描 + 成交后触发；后续可加调度（注意去重与噪声） |
| 再平衡未考虑费用/滑点/停牌/T+1 可卖 | 建议为估算，实际下单前用委托前试算与人工确认 |
| 单账户单组合 | 多账户分配/多组合资金划转未做 |

## 九、变更记录

| 版本 | 日期 | 变更 |
|------|------|------|
| v1.0 | 2026-12-16 | 首版：组合/成分/限额/告警数据模型、评估与试算口径、接口与验收标准 |