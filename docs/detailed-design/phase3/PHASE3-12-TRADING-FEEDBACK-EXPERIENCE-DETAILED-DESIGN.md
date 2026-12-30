# PHASE3-12 交易反馈指标与决策经验闭环 — 详细设计

> **文档 ID：** DOC-PHASE3-12-DETAILED
> **版本：** v1.0 · 2026-12-30
> **阶段：** PHASE3-12（用户 2026-12-30 确认阶段完成）
> **状态：** 实现记录 — 反馈指标层、评估 v2、因子验证接入、Brinson、TCA、Shadow 预览已上线；生产闸门未启用
> **维护人：** hakira
> **上游：** [PHASE3-12 设计](../../design/phase3/PHASE3-12-TRADING-FEEDBACK-EXPERIENCE-DESIGN.md) · [INDEX](../../INDEX.md)

## 1. 实施范围与硬边界

本轮只实现只读反馈/评价层与 shadow 预览，**不改 v1 SCORE、不改历史决策、不生成 BUY/SELL**。反馈因子验证仍为 `INSUFFICIENT`，没有把这些因子提升为生产规则。

## 2. 模块与入口

| 模块 | 路径/入口 | 写入 |
|---|---|---|
| 反馈指标 | `quant.feedback`；phase52 `quant_feedback_daily` | `POST /quant/feedback/rebuild` 只写反馈表 |
| 评估 v2 | `quant.evaluation.v2`；GET `/quant/research/evaluations/v2/portfolio` | 只读 |
| 反馈因子 | phase53 三条 `FB_*` metric；复用 R2 FactorPanel / FactorValidation | 研究对象，不改规则 |
| Brinson | `quant.attribution.brinson`；GET `/quant/research/attributions/brinson` | 只读 |
| TCA | `quant.tca`；GET `/quant/research/tca/summary` | 只读 |
| 闸门预览 | `FeedbackGatePreview*`；GET `/quant/feedback/gate-preview` | 只读，shadowOnly=true |

## 3. 反馈指标 `quant_feedback_daily`

- PK：`account_id, as_of_date, scope_type, scope_id, window_days, metric_code`。
- 其他列：metric_value、sample_count、source_review_ids、source_digest、from_date、to_date、computed_at、computed_by。
- 来源：`quant_decision_review.detail_json.items` 的逐股票 netPnl/buyAmount/buyFees；STOCK 按 code，INDUSTRY 以 `quant_industry_member` 汇总到 SW21-MED / SW21-BANK。
- 公式：win=netPnl>0；netReturn=netPnl/(buyAmount+buyFees)；avgLoss 为负数；pctStopped 0..1；daysSinceLastLoss 按交易日。
- 11 个指标：reviewCount、winRate、netPnl、netReturn、profitFactor、avgWin、avgLoss、lossStreak、stopLossCount、pctStopped、daysSinceLastLoss。
- 已物化 20D：17 个 as-of（12-07～12-29）、5,016 行；`asOf` 取 ≤ 请求日的最新快照；12-15 的 600285 返回 sample=9, toDate=12-15，未含未来。
- 样本不足返回 NULL、status=NO_FEEDBACK_DATA，不显示 0%。当前 review 的 exit_reason 全为 MANUAL，因此 stopLossCount/pctStopped=0 是数据现状，不是 bug。
- 当前只重建 20D；5/60D 等后续需要扩展。

### API

- `GET /quant/feedback/summary?accountId=&scopeType=STOCK|INDUSTRY&scopeId=&asOf=&window=20`：返回 asOfDate、status、sampleCount、fromDate/toDate、sourceReviewIds/sourceDigest、metrics。
- `GET /quant/feedback/reviews?...`：回溯构成指标的源 review 行（含逐 code 归因）。
- `POST /quant/feedback/rebuild?accountId=&window=20&fromDate=&toDate=`：QUANT_MANAGE + X-User-Name；只写 quant_feedback_daily。

## 4. 评估 v2（EVAL_STD_V2）

- 接口：`GET /quant/research/evaluations/v2/portfolio`；QUANT_VIEW，纯只读。
- 通过 trade_fill 重放每日持仓与现金，用 market_daily_bar.close 重建日终权益；日收益率连乘得到 TWR；252 交易日年化。
- 指标：TWR、annualizedReturn、annualizedVolatility、Sharpe、Sortino、Calmar、maxDrawdown、maxDrawdownDurationDays、benchmarkTwr、excessReturn、annualizedExcessReturn、trackingErrorAnnualized、informationRatio。
- 资本处理：11-30 的 1.9M 注入计入期初权益，不作为 TWR 收益；期间出现新外部资本流抛 `EVAL_V2_IN_PERIOD_CAPITAL_FLOW_UNSUPPORTED`。
- 数据质量：computedCash=accountCash、cashReconciles、priceMissingCount、benchmarkMissingCount。
- 默认 riskFreeRate=0 并给 warning；21 天样本机械年化，仅信息性，不是预测。

真实结果：SIM-QTEST-01 12-01～12-29：TWR −0.1571%，Sharpe −2.368，Sortino −3.419，Calmar −5.07，最大回撤 0.369%（17日），基准 TWR −4.917%，超额 +4.76%、IR 7.44（短样本）。

## 5. 反馈因子接入 R2 验证

- phase53 注册 `FB_WIN_RATE_20D`、`FB_NET_PNL_20D`、`FB_LOSS_STREAK` 到 quant_metric/quant_metric_version。
- 用专用适配把 quant_feedback_daily(STOCK,20D,as_of_date) 物化到 quant_factor_panel_value；未写 quant_metric_value；缺失显式 MISSING/NO_FEEDBACK_VALUE。
- DSV-20261229-0001 / US-20261229-7a2e3058801a（全 A 5,214）覆盖至 12-29；3 个面板日期 12-07～12-29。
- 验证使用既有 Spark `ResearchFactorValidationJob`：horizons=1/2/5/20，minObs=10/minDates=5 的探索性放宽。
- 顶层全部 `INSUFFICIENT`（h20 无 forward window），覆盖率 0.48%（425/88,638）。h5：WIN_RATE RankIC +0.1514；NET_PNL −0.1705；LOSS_STREAK −0.1919（方向与 LOWER 假设一致）。仅 9 日/215 观测，不可晋级。
- 因此没有改变 v1 SCORE，也没有把任何反馈因子写进生产 BUY。

## 6. Brinson 行业归因

- 接口：`GET /quant/research/attributions/brinson?accountId=&fromDate=&toDate=`；QUANT_VIEW。
- Brinson-Fachler 三项：allocation/selection/interaction；现金作为独立 sector；组合权重由 trade_fill 重建（日初持仓用 pre_close→close）。
- 基准为 `INTERNAL_EW_50_50` 内部 50/50 行业等权政策基准；非官方、非可交易；静态 2026-12-23 成员，不能用作正式评价。
- 20 个可用日（12-01 无前收持仓跳过）。组合累计 +0.0843%，基准 +0.7731%，超额 −0.6888%；allocation −0.8296%、selection +3.6043%、interaction −3.4801%、linking gap +0.0166%。平均现金权重 93.33%，现金拖累 −0.7881%。

## 7. TCA 执行质量

- 接口：`GET /quant/research/tca/summary?accountId=&fromDate=&toDate=&asOf=`；QUANT_VIEW。
- 仅 source=STRATEGY 订单，按 policy/side 汇总；指标包括成交率、数量成交率、费用、换手、NEXT_OPEN 对比日线 open 的滑点/implementation shortfall。
- INTRADAY_BF 无独立基准，滑点返回 null；未分类 policy 不纳入滑点；决策参考价变动标 INFORMATIONAL_ONLY；asOf 仅按 trade_date 截断且订单状态为当前快照。
- 真实结果：策略订单 594（583 FILLED / 11 CANCELLED），成单率 98.15%，数量成交率 99.50%，费用 3,151.99，换手1.20x；NEXT_OPEN 434 笔滑点 0 bps；INTRADAY_BF 137 笔 null；撤单均 admin。

## 8. 反馈闸门 Shadow 预览

- 接口：`GET /quant/feedback/gate-preview?accountId=&ruleId=&date=&window=20&lossStreakThreshold=2&outcomeAsOf=`；QUANT_VIEW。
- 返回 shadowOnly=true、productionPolicy=false、candidates[gateDecision=WOULD_BLOCK|WOULD_PASS|NO_FEEDBACK_DATA、feedback、subsequentOutcome（retrospectiveOnly=true）]、comparison、warnings。
- 不修改 v1 规则/不生成决策。阈值可来自 query（THRESHOLD_FROM_QUERY_NOT_APPROVED_POLICY）；所有后续 review 只是事后回看。
- 一个 smoke：BANK 12-25 默认阈值2 → 1 只 WOULD_BLOCK（002142 宁波银行 lossStreak=3）；未被挡候选回看 14 条 review，netPnl+99.46、胜率57.14%。此结果不是组合收益，不可当策略验证。

## 9. 未完成/后续

- 反馈指标只物化 20D；5/60D、平均持仓天数、成交率并入反馈层未做（TCA 有执行率）。
- 没有生产闸门、没有更改评分；因子验证未通过、h20 样本不足。
- 正式因子晋级需要更多前瞻样本，重新验证后另批。
- 详细实现提交：eecf92d5、61dc0c7a、3055210f、a14eb098、6362c62d。
