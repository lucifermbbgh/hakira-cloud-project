# PHASE3-12 交易反馈指标与决策经验闭环 — 测试报告

> **文档 ID：** DOC-PHASE3-12-REPORT
> **版本：** v1.0 · 2026-12-30
> **阶段：** PHASE3-12（用户 2026-12-30 确认阶段完成）
> **状态：** ✅ 阶段完成（用户确认，2026-12-30）；因子验证不充分，未启用生产规则；未完成项转 PHASE3-13
> **维护人：** hakira
> **上游：** [设计](../../design/phase3/PHASE3-12-TRADING-FEEDBACK-EXPERIENCE-DESIGN.md) · [详细设计](../../detailed-design/phase3/PHASE3-12-TRADING-FEEDBACK-EXPERIENCE-DETAILED-DESIGN.md) · [INDEX](../../INDEX.md)

## 1. 本轮交付

| 能力 | 证据 | 状态 |
|---|---|---|
| 反馈指标层 phase52 | FeedbackCalculatorTest 4/4；真实 5,016 行；11指标/20D；as-of 12-15 未见未来 | ✅ |
| 评估 v2 | EvaluationV2CalculatorTest 3/3；真实 SIM-QTEST-01：computedCash=accountCash，cashReconciles=true | ✅ |
| 反馈因子接入 | phase53；3个 metric + 3个 panel；3个 validation API；Spark 既有算法 | ✅（探索性） |
| Brinson 归因 | BrinsonAttributionCalculatorTest 3/3；20日；现金权重93.33%，权重和=1 | ✅ |
| TCA | TcaCalculatorTest 5/5；594策略订单、583 filled；NEXT_OPEN 434滑点0bps；INTRADAY_BF基准null | ✅ |
| 闸门 shadow | FeedbackGatePreviewServiceTest / ContractTest 通过；shadowOnly=true/productionPolicy=false | ✅ |

## 2. 自动测试

- `FeedbackCalculatorTest` 4/4；`EvaluationV2CalculatorTest` 3/3；`BrinsonAttributionCalculatorTest` 3/3；`TcaCalculatorTest` 5/5。
- `FeedbackGatePreviewServiceTest` / `FeedbackGatePreviewContractTest` 通过（两文件各1 test）。
- 各子智能体返回的 Maven 编译/打包/模块测试为 exit 0；本报告不把它们合并成一次未实际执行的 ci。
- doc-lint：**0 error / 0 warning**；三份文档已登记 INDEX。

## 3. 真实 API smoke

- `/quant/feedback/summary?...600285&asOf=2026-12-29&window=20`: sampleCount20、winRate0.6、profitFactor1.8934、lossStreak2。
- 无数据 asOf=2026-11-01：status NO_FEEDBACK_DATA，metrics null。
- `/quant/feedback/reviews`: 返回20条来源，sourceDigest 可对平 sampleCount。
- `/quant/feedback/rebuild`：17个asOf、5016行（已由 feedback-builder 重建）；数据不变量 to_date<=as_of_date 等0违规。
- `/quant/research/evaluations/v2/portfolio`: TWR −0.1571%，Sharpe −2.368，Sortino −3.419，Calmar −5.07，maxDD 0.369%/17日，benchmarkTwr −4.917%，excess0.0476，IR7.44；riskFreeRate0 warning。
- `/quant/research/attributions/brinson`: allocation−0.8296%、selection+3.6043%、interaction−3.4801%、total−0.7053%；warning 标示内部/静态/毛收益。
- `/quant/research/tca/summary`: 594策略订单，583FILLED/11CANCELLED，成单率98.15%，费用3151.99，NEXT_OPEN 434笔滑点0bps，INTRADAY_BF 137笔无非独立基准。
- `/quant/feedback/gate-preview`: shadowOnly=true、productionPolicy=false；12-25 BANK 阈值2下 1只WOULD_BLOCK（002142 lossStreak3）；只读。

## 4. 因子验证结果（探索性，不通过）

- 3 个 panel：FB_WIN_RATE_20D、FB_NET_PNL_20D、FB_LOSS_STREAK；数据覆盖17日，有效425个、缺失88213，coverage0.48%。
- validation：`VL-20261229-3b66d411`、`VL-20261229-272f3017`、`VL-20261229-40e8fa49`；均 SUCCESS；顶层 sampleStatus INSUFFICIENT（h20 NO_FORWARD_WINDOW）。
- 探索阈值 minObs=10/minDates=5（非默认20/20）。h5：WIN_RATE RankIC +0.1514、NET_PNL −0.1705、LOSS_STREAK −0.1919；仅9日/215观测。
- 结论：不能作为生产规则；没有改变 v1 SCORE、没有创建 BUY 决策/订单。

## 5. 限制和未验项

- 20D feedback 覆盖只覆盖有 review 的股票；全A覆盖0.48%。h20 forward window 不足。
- Brinson 基准内部/静态、非官方；归因毛收益未扣费；20日诊断。
- TCA asOf 按 trade_date 截断，订单状态为当前快照；INTRADAY_BF 无独立执行基准，滑点null。
- 评估 v2 只有21日，年化/Sharpe/IR仅信息性，riskFreeRate默认0。
- 测试尚未作为用户验收签收。

## 6. 待办

- 需要在后续前瞻样本足够后，重新做 feedback factor 的正式验证再考虑晋级；当前建议保持观察/shadow。
- 最终 healthcheck（2026-12-29 23:59）**全部通过**；此前因 quant 并发重建产生的 gateway 短时 UnknownHostException 日志窗口已过。chain/verify 仍 valid=true、mismatch=0。用户 2026-12-30 已确认 PHASE3-12 阶段完成；未完成项转入 PHASE3-13。
- feedback 指标 5/60D、执行质量并入反馈、订单级TCA明细暂未做。
