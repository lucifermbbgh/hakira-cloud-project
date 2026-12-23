# PHASE2-19 量化决策记录与 T+1 复盘 — 测试报告

> **版本：** v1.0 · 2026-12-23
> **阶段：** PHASE2-19
> **状态：** ✅ 开发/测试通过（待验收）
> **设计：** [设计文档](../../design/phase2/PHASE2-19-QUANT-DECISION-REVIEW-DESIGN.md) · [详细设计](../../detailed-design/phase2/PHASE2-19-QUANT-DECISION-REVIEW-DETAILED-DESIGN.md)

---

## 一、结论

PHASE2-19 已实现：`quant_decision` / `quant_decision_item` / `quant_decision_review` 3 张表、8 个 `/quant/decisions/**` 端点；从 rule run 建决策卡 → confirm → T+1 preview → 真实成交关联（trade_order.strategy=decisionId）→ review → stats 全链路跑通。真实 T+1 联调：6 只成交、净赚 **74.30 元**（+0.1398%）、同期沪深300 −0.8557%、**超额 +0.9955%**；该结果是**回放联调样例，不是盲测结论**。

## 二、实现与接入

- 迁移 `file/phase37_quant_decision.sql`：quant_decision（decision_id PK、account_id、decision_date、data_cutoff、rule_id/rule_version/run_id、total_budget、max_items、exit_policy_json、status DRAFT/CONFIRMED/CLOSED/CANCELLED、note、created_by），quant_decision_item（rank_no/score/triggered/target_weight/planned_qty/reference_price/estimated_amount），quant_decision_review（buy/sell amounts、fees、gross/net pnl、net_return、benchmark_return、excess_return、mae、mfe、open_gap_pct、win、exit_reason、follow_up、detail_json）；已入 db-init 与目录约定，dev/uat 已执行；
- `file/phase38_quant_pharma_trade_universe.sql`：把 79 只医药种子成员加入 `trade_instrument`（8→87），使决策标的可真实下单；
- 新增 QuantDecisionService/QuantDecisionController/QuantDecisionMapper/DTO；`target_weight=min(0.95/N, 0.10)` 单票封顶 10%；
- 权限沿用 `QUANT_MANAGE`（写：create/confirm/cancel/review）；读：列表/详情/preview/stats JWT 即可；
- 未改 trade 写逻辑；read-only 查 `trade_order`（strategy=decisionId）与 `trade_fill`。

## 三、API 实测

| 用例 | 结果 |
|------|------|
| 用 12-22 `QR-MED-SCORE-V1` run `QRUN-20261223221053891405` 建 decision（SIM-001，100000，10 只） | 成功 `QD-20261223224905901357`；DRAFT；10 items；targetWeight 9.5%/只（300/100/400/0/300/100/300/100/0/100 股）；`dataCutoff=2026-12-22T15:00:00` |
| confirm | DRAFT→CONFIRMED |
| preview(12-23) | summary：openGapPct −0.000863、avgHypoNetReturnOpen −0.002789、avgHypoNetReturnClose +0.001203、openStopCount 0、intradayStopCount 0、takeProfitCount 3、allBarsAvailable=true |
| review without orders | resultCode=1「未找到决策关联的委托：下单时请把 trade_order.strategy 设为 QD-...」 |
| closed 再 confirm | resultCode=1「当前状态 CLOSED 不能确认（仅 DRAFT）」 |
| list/detail/stats | list 可按 accountId/date/status 过滤；detail 返回 decision+items+review；stats 返回 decisions/reviewed/winRate/cumulativeNetPnl/... |

## 四、真实 T+1 联调（12-18 决策 → 12-21 买入 → 12-22 卖出）

1. 为测试新建 `SIM-QTEST-01`（100,000）→ `POST /trade/accounts`；等开户凭证入账后 cash=100000；
2. `POST /quant/rules/QR-MED-SCORE-V1/run?tradeDate=2026-12-18` → run `QRUN-20261223224918451360`（79 只，avgScore 53.05，Top10：惠泰医疗/大参林/益丰药房/羚锐制药/百济神州…）；
3. 以该 run 建 `QD-20261223225038781576`（100000，10 只，9.5%/只）→ confirm；10 只中 7 只有 100 股整数倍计划（大参林 400、益丰药房 300、羚锐制药 300、康龙化成 200、鱼跃医疗 300、科伦药业 200、九安医疗 100）；
4. **12-21**（12-19 是周六，系统正确拒绝「非交易日」）以 `strategy=decisionId` 下 7 笔 MARKET BUY：6 成交，**002432 九安医疗 12-21 状态 LIMIT_UP 被 skip**，该 NEW 单随后 cancel；
5. 买入后 unlock(12-21)=6 行；12-22 以 `strategy=decisionId` 下 6 笔 MARKET SELL，6 笔全部成交；
6. 等 entry 消费后 `reconcile(SIM-QTEST-01)`：cash 100,074.30、positionCost 0、realizedPnl +74.30，**diffCash/diffCost/diffPnl = 0**；
7. `POST /quant/decisions/{id}/review`（reviewDate=12-22，exitReason=TIME_EXIT，followUp=NO_ACTION）→ decision CLOSED，review：
   - buyAmount 53,123.00；sellAmount 53,285.00；fees 87.70；grossPnl 162.00；**netPnl 74.30**；**netReturn 0.001398**；
   - benchmarkReturn −0.008557；**excessReturn +0.009955**；MAE −0.027709；MFE +0.023850；openGapPct +0.003049；win=true；
   - detail 逐股：鱼跃医疗 netPnl −56.68 / netReturn −0.6267% / mae −3.2858% / mfe +0.7302% / openGap −0.4647%；科伦药业 −50.57 / −0.573% / −2.4943% / +1.2698% / −0.4082%；
8. `stats?accountId=SIM-QTEST-01`：decisions=1、reviewed=1、unreviewed=0、winRate=1.0、cumulativeNetPnl=74.30、cumulativeFees=87.70、avgNetReturn=0.001398、avgExcessReturn=0.009955、profitFactor=null（无亏损样本）、maxDrawdownPct=0.0；
9. review 后链锚定：block 17→19，record 332→359，matchedVouchers 152→165，matchedPeriods 6，valid=true；chain reconcile PASS。

## 五、计数（PHASE2-18 → 现在）

| 表 | before | after |
|----|-------:|------:|
| quant_decision / items / review | 0 | 2 / 20 / 1 |
| quant_metric_value | 711 | 1422（+12-18 的 711） |
| quant_rule_run / results | 3 / 237 | 4 / 316 |
| trade_account | 2 | 3（SIM-QTEST-01） |
| trade_instrument | 8 | 87（+79 医药） |
| trade_order / fill | 156 / 150 | 169 / 162 |
| journal_entry | 152 | 165（+开户 1 + 12 成交） |
| chain block / record | 17 / 332 | 19 / 359 |

## 六、实现中发现的 Bug（已修）

- MyBatis 把 TINYINT 的 triggered/win 映射成 Boolean，`(Number)` 强转抛出 `Boolean cannot be cast to Number` → 加 `flag(Object)` 兼容 Boolean/Number；
- 2026-12-19 是周六，12-19 建 BUY 被「非交易日」拒绝（正确），改用 12-21；
- target_weight 实现最初用 0.95/N 未做 10% 单票上限（与设计不一致）→ 改成 min(0.95/N, 0.10)；
- 12-21 九安医疗 LIMIT_UP 导致 BUY skipped，验证了执行限制（不是所有命中都能成交）。

## 七、限制

- review 要求按 strategy=decisionId 能找到成交，且 BUY/SELL 总股数相等（尚未卖完则 1000）；
- review 只按成交汇总，不做额外税费/融资；基准取 000300 的 decision_date→review_date 收盘；
- preview 是估算（固定标准股票费率：佣金0.025%最低5、卖出印花0.05%、过户0.001%），实际以 trade_fill 为准；
- 本次 T+1 联调是**回放验证**，不是预登记盲测，不能作为获利依据；exitReason 由调用方给定；
- 尚未有自动调度/自动下单/做空；未动 Flink/Spark。

## 八、变更记录

| 版本 | 日期 | 变更 |
|------|------|------|
| v1.0 | 2026-12-23 | 首版：PHASE2-19 实现与真实 T+1 联调（74.30 元、+0.14%、超额 +1.00%） |