# PHASE2-19 量化决策记录与 T+1 复盘 — 详细设计

> **版本：** v1.0 · 2026-12-23
> **阶段：** PHASE2-19（量化研究域：决策记录 → 交易关联 → T+1 复盘）
> **状态：** ✅ 开发/测试完成（待验收）
> **上游：** [设计文档](../../design/phase2/PHASE2-19-QUANT-DECISION-REVIEW-DESIGN.md)

---

## 一、未来要改的文件（建议）

- `file/phase37_quant_decision.sql`：`quant_decision`、`quant_decision_item`、`quant_decision_review`；
- `hakira-ledger-quant/.../controller/QuantDecisionController.java`、`service/QuantDecisionService.java`、`mapper/QuantDecisionMapper.java`、`dto/Decision*Request.java`；
- `QuantMetricService` 增加按日期/代码取 `market_daily_bar`（MAE/MFE/open gap/benchmark）——可复用 `QuantMetricMapper.selectBars` 扩展；
- 如需链接交易：只读 `trade_order` / `trade_fill`（同库）；**不**新增表、**不改** trade 写逻辑；
- `docs/design/API-DOCUMENT.md` 下次实现时追加 8 个 `/quant/decisions/**` 端点。

## 二、决策生成规则

输入 `runId`：取 `quant_rule_run` 的 `rule_id/rule_version/trade_date/industry_code/rule_type`，以及 `quant_rule_result` 的 `rank_no/score/triggered`。

- `SCORE`：取 `triggered=1`（即 run 时 topN）并按 `rank_no` 升序，最多 `maxItems`（默认 10）；
- `TRIGGER`：取 `triggered=1` 的命中，按 `rank_no` 升序，最多 `maxItems`（默认 10）；
- `totalBudget` 为本次预算；`target_weight = min(1/N, 0.10)`（10 只等权约 10%；默认单票≤10%）；`planned_qty = floor(totalBudget × target_weight / reference_price / 100) × 100`；`reference_price = tradeDate 收盘价`；target_weight 之和 ≤100% 并留手续费余量；
- `exitPolicy` 默认 `{takeProfitNetPct:0.005, stopLossPct:0.03, stopRule:"T+1_OPEN_GAP_OR_INTRADAY", timeExit:"T+1_CLOSE"}`；
- 冻结：`CONFIRMED` 之后禁止改 items/rule_version/decision_date；`DRAFT` 可取消。

## 三、预览（不落库）

`GET /quant/decisions/{id}/preview?tradeDate=T+1`：
- 对每个 item 取 `market_daily_bar` T+1 的 `open/high/low/close`（必须已有，否则 1000「行情未到」）；
- `openGapPct = open(T+1)/close(T) − 1`；`hypoNetReturnOpen` = 若 open 卖出的费后收益（费用按买卖金额估）；`hypoNetReturnClose` = 按 close；
- 与 exitPolicy 对比：open≤−3% → `STOP_OPEN`，high 达到止盈价 → `TAKE_PROFIT_HIT`（同一天两者都触及时显示「ambiguous，需要分钟线」）；
- 返回 `{tradeDate, items, portfolio:{openGapPct, avgHypoNetReturnOpen, avgHypoNetReturnClose, stopCandidates, takeProfitCandidates}}`。

## 四、复盘计算

1. 找 `trade_order` where `strategy = decision_id`（且 account_id 匹配）→ 所有订单 ids；
2. 查 `trade_fill` where `order_id in (...)` → buys/sells；按 code 聚合 `qty`、`amount`、`commission+stamp_duty+transfer_fee`；
3. 逐 code：`buyAmount`, `buyFees`, `sellAmount`, `sellFees`；`netPnl=sellAmount−buyAmount−buyFees−sellFees`；`netReturn=netPnl/(buyAmount+buyFees)`；
4. 基准 000300：`close(decision_date)`→`close(review_date)` 收益；`excess=netReturn−benchmark`；
5. `MAE = min(low from decision_date to review_date)/buyAvg−1`（买入均价 = buyAmount/qty）；`MFE` 同理用 high；`openGapPct` 用 T+1 open / decision close；
6. 汇总：`buyAmount=Σ`，等；portfolio `netReturn=netPnl/(buyAmount+buyFees)`；`win=netPnl>0`；
7. `exit_reason` 从 review 请求参数传（TAKE_PROFIT_NET / STOP_LOSS / TIME_EXIT / MANUAL）；不传则 `MANUAL`；
8. `followUp`（BULLISH/HOLD/BEARISH/NO_ACTION）+ `followUpNote` 为用户复盘的后续观点，仅留痕，不触发交易；
9. `detailJson` 为逐股明细；`quant_decision_review` 每个 decision 唯一；再次 review 覆盖旧记录（也可考虑 history，先简化）；
10. 没找到策略=decisionId 的成交 → 1000「未找到决策关联的委托（trade_order.strategy=decision_id）」；不要猜其他订单。

## 五、累计指标

`GET /quant/decisions/stats?accountId=&from=&to=` 聚合 `quant_decision_review`：
- `decisions`、`reviewed`、`winRate`（win=1 / reviewed）、`cumulativeNetPnl`、`cumulativeFees`、`avgNetReturn`、`avgExcessReturn`、`profitFactor`（Σ盈利/|Σ亏损|，无亏损时 null）、`maxDrawdown`（按 review 按时间序列的累计 netPnl 近似）；
- 未来可加按 `rule_id` 分组（`groupBy=rule`）；样本少时在 UI 标注 exploratory。

## 六、测试计划（实现后）

- 从 2026-12-22 `QR-MED-SCORE-V1` 的运行生成 decision：items=Top10、预算 100,000、检查 planned_qty 100 股整数倍；
- 确认后再改 → 1000；cancelled → 不可再 confirm；
- 模拟成交（填 strategy=decision_id）→ review 净收益/基准/超额/MAE/MFE 与手算一致；
- 未关联任何委托 → 明确 1000；没有数据/日期未来 → 1000；
- 权限：QUANT_MANAGE 写；无权限 resultCode=1；
- 回归：PHASE2-18 的 run/结果计数不变；healthcheck 全绿；doc-lint 0/0。

## 七、变更记录

| 版本 | 日期 | 变更 |
|------|------|------|
| v1.0 | 2026-12-23 | 首版：决策物品/预览/复盘/累计设计 + 测试计划 |
