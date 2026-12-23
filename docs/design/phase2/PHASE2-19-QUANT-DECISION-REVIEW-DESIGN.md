# PHASE2-19 量化决策记录与 T+1 复盘 — 设计文档

> **版本：** v1.0 · 2026-12-23
> **阶段：** PHASE2-19（量化研究域：决策记录 → 交易关联 → T+1 复盘）
> **状态：** 🟡 设计完成，待开发（设计先行，不含实现）
> **上游：** [PHASE2-18 量化研究域](PHASE2-18-QUANT-RESEARCH-DOMAIN-DESIGN.md)

---

## 一、目标

把 PHASE2-18 的规则运行结果接成**可验证的交易决策闭环**：

1. 从一次 `quant_rule_run`（如 12-22 的评分 Top10）生成 `quant_decision`（买前决策卡，冻结数据截止日与规则版本）；
2. 把决策与实际委托/成交关联（沿用 `trade_order.strategy = decision_id`）；
3. 到 T+1，出「开盘 gap + 可能盈亏」预览，再在卖出后生成 `quant_decision_review`：费后净收益、基准/超额、MAE/MFE、退出原因、后续观点；
4. 提供决策列表/详情报告与累计指标（胜率、累计净盈亏、Profit Factor 等），服务后续盲测。

本期**只设计**，实现另行确认。

## 二、流程（典型的一天一天）

1. **T 日 17:35 后**：`POST /quant/rules/{id}/run?tradeDate=T` 出结果（已有）；
2. **T 日盘后**：`POST /quant/decisions {runId, accountId, totalBudget, maxItems?, exitPolicy?, note}` → 生成 DRAFT 决策卡（从 run 结果取前 N：SCORE 的 triggered=1 或 TOP 分位；TRIGGER 的命中）。保存 rank/score/权重/计划数量；
3. **确认**：`POST /quant/decisions/{id}/confirm` → CONFIRMED（此后 items/规则版本结冻）；
4. **次日交易**：在 trade 域下 BUY/SELL 单，`strategy` 填 decision_id（已有字段可用，无需新关联表）；T+1 解锁后按既定退出规则卖出；
5. **卖出前**：`GET /quant/decisions/{id}/preview?tradeDate=T+1` → 开盘 gap（open/prevClose−1）、按开盘/现价估算的盈亏与是否触及止盈止损线；**不落库、不替代实际成交**；
6. **卖出后**：`POST /quant/decisions/{id}/review {reviewDate?, followUp?, followUpNote?}` → 汇总决策关联委托的成交，写 `quant_decision_review`；`GET /quant/decisions/{id}` 即含买前卡 + 复盘报告；
7. **累计**：`GET /quant/decisions/stats` → 决策数/已复盘数/胜率/累计净盈亏/费用/平均超额等。

## 三、数据模型（建议 phase37_quant_decision.sql）

| 表 | 关键字段 |
|----|----------|
| `quant_decision` | `decision_id` PK（`QD-...`）、`account_id`、`decision_date`（T）、`data_cutoff`、`rule_id`、`rule_version`、`run_id`、`total_budget`、`max_items`、`exit_policy_json`、`status`（DRAFT/CONFIRMED/CLOSED/CANCELLED）、`note`、`created_by`、`created_at`、`updated_at` |
| `quant_decision_item` | PK(decision_id, code)：`code`、`name`、`rank_no`、`score`、`triggered`、`target_weight`、`planned_qty`、`reference_price`、`estimated_amount` |
| `quant_decision_review` | `review_id` PK、`decision_id` UNIQUE、`review_date`、`buy_amount`、`sell_amount`、`fees`、`gross_pnl`、`net_pnl`、`net_return`、`benchmark_return`、`excess_return`、`mae`、`mfe`、`open_gap_pct`、`win`、`exit_reason`、`follow_up`、`follow_up_note`、`detail_json`、`created_at` |

- 关联交易：**不加新表**，约定 `trade_order.strategy = decision_id`（现 `trade_order.strategy` 长度足够）；review 按 strategy 查订单+成交。若实际下单没填 strategy，review 会报「未找到决策关联的委托」——不猜；
- 退出规则存 `exit_policy_json`：`{takeProfitNetPct:0.005, stopLossPct:0.03, stopRule:"T+1_OPEN_GAP_OR_INTRADAY", timeExit:"T+1_CLOSE"}`；
- `detail_json` 存逐股：buy/sell fill ids、buy/sell 均价、qty、buy/sell fees、net pnl/return、benchmark、excess、mae、mfe、openGapPct、exitReason。

## 四、评价口径（必须写死，避免事后解释）

- `buyAmount = Σ fill.amount(BUY)`；`buyFees = Σ(commission+stamp_duty+transfer_fee)(BUY)`；同样 sell 侧；
- `net_pnl = sellAmount − buyAmount − 全部费用`；`net_return = net_pnl / (buyAmount + buyFees)`；
- `benchmark_return`：000300 在**决策日收盘→复盘日收盘**的同窗口收益；`excess_return = net_return − benchmark_return`；
- `MAE = min(low[decision_date..review_date]) / 买入均价 − 1`；`MFE = max(high[..]) / 买入均价 − 1`（负数/正数都用小数存储，展示转 %）；
- `open_gap_pct = open(T+1) / close(T) − 1`；
- `exit_reason`：`TAKE_PROFIT_NET` / `STOP_LOSS` / `TIME_EXIT` / `MANUAL`；由 review 入参或规则推断，不自作主张；
- `win = net_pnl > 0`；
- 决策级指标：`hitCount`、`universeSize` 等来自 PHASE2-18 的 run；
- 累计：`decisions`、`reviewed`、`winRate`、`cumulativeNetPnl`、`cumulativeFees`、`avgNetReturn`、`avgExcessReturn`、`profitFactor`、`maxDrawdown`（基于复盘记录聚合；样本 <20 只是 exploratory）。

## 五、API（设计，尚未实现）

| 方法 | 路径 | 说明 |
|------|------|------|
| POST | `/quant/decisions` | 由 runId 建 DRAFT 决策卡；body：accountId/totalBudget/maxItems?/exitPolicy?/note? |
| GET | `/quant/decisions?accountId=&date=&status=&limit=20` | 决策列表 |
| GET | `/quant/decisions/{id}` | 买前决策卡 + items + review（如有） |
| POST | `/quant/decisions/{id}/confirm` | DRAFT→CONFIRMED（冻结） |
| POST | `/quant/decisions/{id}/cancel` | DRAFT→CANCELLED |
| GET | `/quant/decisions/{id}/preview?tradeDate=` | T+1 开盘 gap + 可能盈亏（不落库） |
| POST | `/quant/decisions/{id}/review` | 生成/重算复盘（用关联委托成交） |
| GET | `/quant/decisions/stats?accountId=&from=&to=` | 累计指标 |

写接口需 `QUANT_MANAGE`（沿用 PHASE2-18 权限）；读接口 JWT 即可。

## 六、与审计/大数据的边界

本期只写 quant 域（decision/review）；不直接写 ledger 凭证；不改变 trade 的订单/成交逻辑；审计链仍走 trade 成交 → outbox/Kafka → entry 凭证 → chain（已有）。「决策→审计事件推送」和「累计指标告警」留到后续阶段（可复用 Kafka）。

## 七、不做 / 限制

- 不自动下单、不自动调度；仍需调用 trade API 下单并填 `strategy=decision_id`；
- 不做做空；`follow_up` 只存观点（BULLISH/HOLD/BEARISH/NO_ACTION），不是可执行空单；
- 不做实时行情：preview 需 T+1 日线（17:35 后）；
- 不把单笔结果当统计结论；20–30 次预登记才能评估。

## 八、变更记录

| 版本 | 日期 | 变更 |
|------|------|------|
| v1.0 | 2026-12-23 | 首版：决策卡、交易关联（strategy=decision_id）、T+1 复盘与累计指标设计 |