# PHASE3-17 HFQ 缺失日线修正与 2026-02-02～02-06 继续试跑 — 测试报告

> **阶段：** PHASE3-17（2026 全年日线交易模拟 · 缺失bar指标修正）
> **时间：** 2026-12-30
> **状态：** 🧪 HFQ 缺失bar修正、150个受影响规则重算、04 恢复至2-06通过；未进入2-09
> **版本：** v0.1

## 1. 触发与根因

SIM-QTEST-04 在 2026-02-02 创建当日 BUY decision 时失败：

> 缺少参考价（300666 2026-02-02 无收盘价）

根因不是缺价格数据，而是 QuantMetricService.computeHfq 没有要求「目标日期有日线bar」：
- 它取 [date-250,date] 全部 bars，300666 的旧 bar 被当成当天的指标序列；
- 300666 在 1-30、2-02～2-05 停牌/无日线，却被算为半导体第3（2-02）并进入 top10；
- 2-02 的 SEMI decision 需要 300666 的当日 reference close，因此失败。
- 复核全库：2026-01-05～12-29共 396 条 *_HFQ 值、12 个 code、75 个日期属于 stale（目标日无 daily bar）。
- 1-05～1-30 的已执行 top10/triggered 中无 stale 票；但 2-02～2-05 top10 均含 300666。

## 2. 最小修复

- QuantMetricService.computeHfq：必须存在 trade_date=目标日的 daily bar 才计算；否则跳过该 code。
- 对缺bar的 code，调用 QuantMetricMapper.deleteHfqValues(date,code)，只删该日/该code的5个 *_HFQ 指标；不会留旧值，也不会触非HFQ指标。
- computeHfq 加 @Transactional，返回 codesSkippedNoBar / staleHfqRowsRemoved；原旧 compute 路径未改。
- 新回归测试：HfqMetricServiceTest.missingBarSkipsHfqAndDeletesStaleValuesForThatDate（带旧bar但无目标日bar→不upsert、删除旧值）。

## 3. 重算与历史影响

- 重算全部75个受影响日期 × 2条HFQ规则 = 150次 rule run；对应 computeHfq 同步删除旧bar结果。
- *_HFQ 2026-01-05～12-29：304,082 → 303,686 行（删除396条）；stale=0。
- **已执行日期 1-05～1-30：40个规则集合的 top10 成员、triggered 全部不变（changed=0）。**
  - 但 5 个 SEMI 集合的排名顺序变化：1-05、1-06、1-07、1-12、1-14；
  - 9 个 SEMI 集合的 score 数值变化：1-05、06、07、08、09、12、13、14、30。
  - 原因：删除 stale 002049 后横截面百分位参考集变化；仅影响分数/顺序，未改变 top10 成员/triggered。
  - 现有 1-05～1-30 的40个历史 decision 共400个 item 全部 target_weight=0.0950；QuantDecisionService 的 perWeight 为 0.95/10 固定，每只计划数量只依据相同预算/相同参考价，不依赖 rank 顺序。
  - 结论：不须回滚，也不须修改旧决策/旧委托/旧成交/旧凭证；历史 plan 不变。
- 2-02～2-06 pre-fix vs post-fix top10：
  - 2-02 SEMI：去 300666、补 002156；
  - 2-03 SEMI：去 300666、补 603061；
  - 2-04 SEMI：去 300666、补 600584；
  - 2-05 SEMI：去 300666、补 300672；
  - 2-06：不变（300666 恢复有当日 bar）。
- 其余未来受影响日期（尚未执行）也有 top10 变化；全部75个受影响日期中总共22个 top10 集合变化，已统一使用修正后最新 run。

## 4. 2-02 恢复与继续 2-03～2-06

- 2-02 state 保持 in_progress；核对后发现仅 MED decision（QD-20261230160345475082）在失败前已创建并CONFIRMED（无 orders），其 top10 与修复后一致，原样复用；
- 2-02 重跑后，新建并确认 SEMI decision QD-20261230160756048115（corrected run QRUN-20261230160652886930）；items 无300666，后10包含002156；
- 随后运行2-03、2-04、2-05、2-06全部成功；状态 lastCompletedTradeDate=2026-02-06；未进入2-09。
- 2-02至2-06每日 verify-day 通过：SELL action 合计22个，NEXT_OPEN SELL订单22笔、全部FILLED，missing=0、qtyMismatch=0、nonTerminal=0。
- 2-02～2-06 top10 每项均有对应 raw daily bar（10/10 × 10组）。

## 5. 2-02～2-06 五日结果

| 日期 | BUY笔数/股数/金额 | SELL笔数/股数/金额 |
|---|---:|---:|
| 2026-02-02 | 9 / 2,100 / 35,414.00 | 9 / 1,400 / 31,702.57 |
| 2026-02-03 | 11 / 2,200 / 44,700.00 | 9 / 2,100 / 35,347.94 |
| 2026-02-04 | 8 / 1,800 / 29,554.00 | 11 / 2,200 / 44,756.04 |
| 2026-02-05 | 11 / 2,000 / 39,163.00 | 8 / 1,800 / 29,639.97 |
| 2026-02-06 | 9 / 2,000 / 33,762.00 | 11 / 2,000 / 39,085.57 |
| **合计** | **48 / 10,100 / 182,593.00** | **48 / 9,500 / 180,532.09** |

- 当日委托全部 FILLED：2-02 18笔、2-03 20笔、2-04 19笔、2-05 19笔、2-06 20笔，合计96笔。
- 2-02～2-06 /trade/pnl/summary：cumulativeNetPnl=-1,167.80，cumulativeFees=573.85，days=5。
- 2-06 末现金1,960,888.74；持仓9只、2,000股、成本33,846.70；2-06 raw close 市值33,701.00；总权益1,994,589.74。
- 2-06末 positions 全部 qtyAvailable=0（2-06当日买入未解锁）。
- trade/reconcile diffCash=0、diffCost=0、diffPnl=0；无2-06之后 decision/order。

## 6. 测试/审计/健康

- HfqMetricServiceTest 4/4（含缺bar回归）；QuantDailyExitServiceTest 5/5；quant全量 Maven test exit0（surefire 382 tests，0 fail，0 error，5 skipped）。
- 202612/202601/202602 锚定后 chain verify valid=true，blockCount=41，mismatchedPeriods=0，unanchoredVouchers=0；默认 docker-healthcheck 全部通过。
- 未删除或修改 SIM-QTEST-04 的已有交易/凭证；2-02之前已建的决策、订单不重写。
- 03废例未动；旧非HFQ指标未改（修改仅限 *_HFQ 删除/upsert 和规则新run）。

## 7. 结论

- 2-02 failure 已修复，2-02～2-06 五日通过 verify。
- 对1-05～1-30已运行区间：top10/triggered未变，只有排名/score的截面重算变化；无历史账面需要纠正或回滚。
- 可以继续 2-09 之后；当前暂停在2-06，未创建2-09订单；2026-12-30日线仍缺，全年验收未完成。
