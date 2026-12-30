# PHASE3-17 反馈与评价验证报告（SIM-QTEST-01，2026-01-05～11-30）

> **阶段：** PHASE3-17（2026 全年反馈与评价验证）
> **状态：** 🧪 初查：样本量达标但方向未复现；EVAL_STD_V2/Brinson阻断已由追补修复；未开闸门
> **版本：** v0.2
> **时间：** 2026-12-30
> **账户：** SIM-QTEST-01（唯一AI账户）
> **区间：** 2026-01-05～2026-11-30（219个交易日）
> **性质：** 只读评价 + 允许的反馈指标重建；未开反馈闸门，未修改旧决策/旧review/旧12月数据
> **结论摘要：** 交易与逐日review已闭合；反馈因子新样本的“样本量是否足够”通过，但方向没有复现旧的正信号；正式组合评价被688432缺收盘价阻断，Brinson仍使用旧的医药/银行基准，不能当作本年度正式结论。

> **修复追补（2026-12-30）：** EVAL_STD_V2 的缺价阻断与 Brinson 基准问题已修复并可重跑，见 [PHASE3-17 评价修复追补测试报告](PHASE3-17-EVALUATION-REPAIR-TEST-REPORT.md)。第4-6节保留的是修复前记录，最终数字以追补为准。

## 1. 最终交易与review状态

- 状态文件：account SIM-QTEST-01，completed 219，lastCompletedTradeDate=2026-11-30。
- 期间决策共440条：
  - HFQ决策438条：CLOSED 390（医药217 + 半导体173），CONFIRMED 48；
  - 旧口径残留：QR-MED-SCORE-V1 CLOSED 1条，CANCELLED 1条（未删除，作为历史保留）。
- 期间review共391条：覆盖所有391条CLOSED决策（包括390条HFQ + 1条旧QR-MED），**closed且未review=0**。
- 48条CONFIRMED未到可review状态（未闭合），不计为漏review。另有1条CANCELLED旧决策。
- 账户全量review = 428（含历史12月review与本期review）。
- 账户当前快照（注意：含既有的2026-12月历史，不能当成本年收益）：
  - initialCash=2,000,000.00，cash=1,850,185.69，positionCost=98,744.08，marketValue=101,671.00，unrealizedPnl=2,926.92，totalEquity=1,951,856.69，positionCount=24。
  - 该快照不作为2026年TWR或收益结论。

## 2. quant_feedback_daily 重建（仅反馈表）

### before（SIM-QTEST-01）

- 只有20D：STOCK 4,675行 + INDUSTRY 341行 = **5,016行**；17个asOf日期（2026-12-07～12-29）。
- 旧12月反馈行hash基线：cc60019978307f25…；重建后再次计算 **完全一致**。

### 重建

- POST /quant/feedback/rebuild?accountId=SIM-QTEST-01&window=20&fromDate=2026-01-05&toDate=2026-11-30
  - 返回：asOfDates=219，scopes=5,804，metricRows=63,844。
- POST /quant/feedback/rebuild?accountId=SIM-QTEST-01&window=5&fromDate=2026-01-05&toDate=2026-11-30
  - 返回：asOfDates=219，scopes=3,203，metricRows=35,233。
- rebuild 只写 quant_feedback_daily；未写 quant_decision、trade_order、trade_fill、review、账户，也未改旧12月反馈行。
- 实际有值的日期：20D和5D均为217个（2026-01-07～11-30）；首两日无review样本，故不产生值，不补0。

### after

| window | scope | 行数 | asOf日期 | distinct scope |
|---|---:|---:|---:|---:|
| 5D | STOCK | 30,580 | 217 | 89 |
| 5D | INDUSTRY | 4,653 | 217 | 2 |
| 20D | STOCK | 59,070 | 217 | 89 |
| 20D | INDUSTRY | 4,774 | 217 | 2 |

- 含历史12月后，总20D行数68,860；总5D行数35,233。
- STOCK范围只有89只；INDUSTRY为SW21-MED和SW21-SEMI。该89只来自已实盘研究闭环命中的股票，不是全市场随机样本，反馈覆盖存在明显选择偏差。

### 反馈摘要（asOf=2026-11-30）

- INDUSTRY SW21-MED / 20D：sampleCount=20，winRate=0.35，netPnl=-2,189.44，netReturn=-0.6354%，profitFactor=0.2887，lossStreak=8；avgWin=126.95，avgLoss=-236.78。
- INDUSTRY SW21-SEMI / 20D：sampleCount=20，winRate=0.50，netPnl=+127.86，netReturn=+0.0530%，profitFactor=1.0383，lossStreak=0。
- STOCK 300015 / 20D：sampleCount=19，winRate=57.89%，netPnl=-266.39，profitFactor=0.6487；5D：sampleCount=5，winRate=40.0%。
- STOCK 600285 / 20D：sampleCount=6，winRate=50.0%，netPnl=-152.66，profitFactor=0.4615。
- 所有样本的 stopLossCount=0、pctStopped=0：来自现有 review 的 exitReason 全是 MANUAL/自动复盘默认口径，不代表没有经济意义上的止损。不能据此推断系统从未止损。
- 这些是已实现结果的统计描述，不是用于下一笔买入的已验证信号；不再以“旧3-12 INSUFFICIENT”作为当前唯一状态。

## 3. 反馈因子重新验证（新建年度panel + 新validation；不修改旧validation）

### 年度panel（新）

- 数据集 DSV-20261229-0001；universe US-20261229-7a2e3058801a；日期2026-01-05～11-30。
- 新panel（使用既有adapter把quant_feedback_daily→factor panel value，未改算法）：
  - FB_WIN_RATE_20D：FP-20261130-2c8df266
  - FB_NET_PNL_20D：FP-20261130-72c8e2ea
  - FB_LOSS_STREAK：FP-20261130-043b1d21
- 每个panel：trade_day_count=217，row_count=1,131,438（5214只×217日），ok_count=5,370，missing=1,126,068，coverage=0.4700%。
- 这些panel仍继承UNIVERSE_FROZEN_AT_ASOF、SURVIVORSHIP_BIAS_RISK、LIST_DATE_UNAVAILABLE、INSTRUMENT_STATUS_NOT_HISTORICAL、DAILY_BAR_NO_VISIBLE_AT；coverage低，不能忽略。

### 新validation（沿用PHASE3-12的探索阈值 minObs=10,minDates=5）

| 指标 | validationId | 顶层 sampleStatus | h1 n/obs RankIC | h2 | h5 | h20 |
|---|---|---|---:|---:|---:|---:|
| FB_WIN_RATE_20D | VL-20261130-94f15b7e | ADEQUATE | 212/5246 -0.0140 | 212/5245 -0.0534 | 212/5244 -0.0812 | 212/5243 -0.0779 |
| FB_NET_PNL_20D | VL-20261130-56cb2507 | ADEQUATE | 212/5246 +0.0154 | 212/5245 -0.0023 | 212/5244 -0.0121 | 212/5243 +0.0199 |
| FB_LOSS_STREAK | VL-20261130-0e4388c4 | ADEQUATE | 212/5246 +0.0035 | 212/5245 +0.0329 | 212/5244 +0.0604 | 212/5243 +0.0510 |

- 三个 validation 状态均为 SUCCESS，warnings_json=[]。旧验证仍保留（VL-20261229-3b66d411 / 272f3017 / 40e8fa49；样本只到12-29）。
- 对比旧：旧h20 n_dates=0/n_obs=0（NO_FORWARD_WINDOW），现在h20 212日/5,243观测；旧h5 RankIC（WIN +0.1514，NET -0.1705，LOSS -0.1919）在新期间没有复现，WIN 反而为 -0.0812。
- 方向：WIN_RATE与NET_PNL定义为HIGHER，LOSS_STREAK定义为LOWER。新样本中WIN全horizon为负、LOSS_STREAK全为正，均与预期方向相反；NET_PNL符号不稳定。**样本量达标≠因子有效或可用于生产**。
- 默认阈值复核（minObs=20,minDates=20）：三指标顶层sampleStatus仍为ADEQUATE；h1..h20 n_dates=168、n_obs=4502/4501/4500/4499。新validation IDs：
  - FB_WIN_RATE_20D VL-20261130-4afd0382
  - FB_NET_PNL_20D VL-20261130-fcf721a8
  - FB_LOSS_STREAK VL-20261130-331ce08a
- 未启用生产闸门，未修改v1 SCORE，未改旧3-12数据或旧12月review。
- 注意：horizon明细的reasons_json仍含 INSUFFICIENT_SAMPLES 计数7；引擎顶层判定为ADEQUATE，但该提示应保留给后续研究复核。

## 4. 组合评价 v2（EVAL_STD_V2）— 被数据缺口阻断

- GET /quant/research/evaluations/v2/portfolio?accountId=SIM-QTEST-01&fromDate=2026-01-05&toDate=2026-11-30&benchmarkCode=IDX-000300&riskFreeRate=0
- 返回 resultCode=0，但 **status=INSUFFICIENT_DATA，sampleDays=0，metrics=null**。
- warnings = MISSING_CLOSE_FOR_HELD_POSITION。
- dataQuality：fillCount=3,143，missingCloseCount=10，missingCloseExamples为 688432 在 2026-08-31～09-11 连续10日；computedCash=1,920,038.77。
- 688432 有研硅在 2026-08-27/28 的决策中被选入（plannedQty=100），随后停牌/无bar窗口内仍为持仓；无法取得该10日收盘价，评价拒绝产出，而不是填0。
- 因此：**没有可引用的全年TWR/Sharpe/最大回撤/基准对比**。human post-trade 的 performance 亦显示“暂无数据 / 0个交易日”。这是当前最重要的评价缺口；需修复688432缺价处理（或经批准的估值口径）后重算，不能把空值当0或默认收益。

## 5. Brinson 归因 — 仍使用旧医药/银行基准，不可作为半导体年度正式结论

- GET /quant/research/attributions/brinson?accountId=SIM-QTEST-01&fromDate=2026-01-05&toDate=2026-11-30
- resultCode=0，status=OK，使用203日（usedFrom=2026-01-06，usedTo=2026-11-27）。
- **重要偏差：benchmark仍是 INTERNAL_EW_50_50（SW21-MED 0.50 + SW21-BANK 0.50，79+38=117只）**，不是当前医药+半导体策略。输出是旧基准口径，不能用作本年度对照组结论。
- 即使作为诊断，数也很大且需保留警告：组合累计-0.82%，基准+1.20%，累计超额-2.02%；配置-2.31%、选股-18.88%、交互+18.16%（日度效应相加，与复利超额有1.00%linkingGap）；平均现金98.6%、现金拖累-2.23%。
- 其它警告：内部非官方基准、固定50/50非市值权重、静态行业成员（asOf2026-12-30）、毛收益未扣费、未复权、仅203日诊断。
- 结论：**当前Brinson(以及human post-trade里基于它的行业归因)不能作为“医药+半导体”年度评价**；需要为当前两行业建立专用内部等权基准并按同口径重跑。

## 6. TCA 执行质量 — 可用，但边界明确

- GET /quant/research/tca/summary?...&asOf=2026-11-30 → resultCode=0，status=OK。
- overview：策略订单3,197；成交3,143；未成交54；成单率98.31%；数量成交率98.44%；费用18,776.97元；成交额11,835,171.74元（买5,948,178.00、卖5,886,993.74）。
- 委托路径：
  - NEXT_OPEN 2,319笔（成交2,265，成交率97.67%；滑点基准为market_daily_bar.open，数量加权滑点0.00bp）；
  - DAILY_BF 878笔（全部成交；无执行基准，benchmarkStatus=NO_EXECUTION_POLICY，不能给滑点）。
- 未成交原因：54笔NEXT_OPEN EXPIRED（当日未成交），请求11,600股；均未成交。
- 换手率返回null（averageEquity为空；因eval_v2无sampleDays）；不能编造为0。
- 保留警告：CURRENT_ORDER_STATUS_NOT_RECONSTRUCTED_HISTORICALLY（订单状态是当前快照）、DECISION_REFERENCE_MOVE_IS_NOT_EXECUTION_SLIPPAGE。

## 7. Human post-trade

- GET /quant/human/post-trade?... → 有 headline/四个区块，但：
  - performance：暂无数据，0个交易日（因eval_v2失败）。
  - attribution：引用的仍是“医药/银行各50%”基准；数值见上，**非本年度正确比较**。
  - execution：显示TCA的订单/成单/费用等；换手暂无数据，DAILY_BF无基准。
  - experience：已读取新的年度验证；statusText=“有待复核”，usableForDecision=false；三因子h5/h20 RankIC和0.47%覆盖率均按新样本显示。仍不能自动启用。
- 页面可读性已保留；但“可用”需明确“样本达标≠可用于下一笔买入”。

## 8. 最终判断

1. **逐日交易/review闭环已实现**：219交易日、438条HFQ决策、390条HFQ CLOSED全部有review，0条closed未review；48条CONFIRMED未闭合，另有1条旧CANCELLED，不应算漏review。
2. **反馈样本量已经跨越最低样本门槛**（默认20/20也ADEQUATE），旧h20“无前瞻窗口”问题被解决；但因子方向没有复现，WIN_RATE/LOSS_STREAK与预期方向相反，NET不稳定，coverage仅0.47%。所以“可进入生产/可开闸门”不成立，继续OBSERVED_ONLY/只研究。
3. **组合收益/风险评价当前不可信/不可用**：EVAL_STD_V2返回INSUFFICIENT_DATA（688432十连缺bar），无全年TWR等指标；不能从别处补造。
4. **Brinson归因用错基准（医药/银行）**，因此不能作为医药+半导体年度归因；需专用基准/配置修正后才能重跑。
5. **TCA可用**：3,197订单、98.31%成单率、费用18,776.97元；DAILY_BF 878笔无独立执行基准，滑点不可算，换手因平均权益为空而不可算。
6. **账户现值（1,951,856.69、24只持仓等）包含历史悠久12月账，有混期，不能当年度TWR。**
7. 未开启feedback gate；未改旧review/旧决策/旧12月数据/旧validations；只重建feedback_daily并新建年度panels+validations。

## 9. 请求/产出

- 原始响应保存：.runtime/phase317/eval/eval_v2.json、brinson.json、tca.json、human_post.json。
- 旧12月反馈hash基线：.runtime/phase317/feedback_dec_baseline.sha。
- 年度面板：FP-20261130-2c8df266、FP-20261130-72c8e2ea、FP-20261130-043b1d21。
- 年度验证（探索阈值）：VL-20261130-94f15b7e、VL-20261130-56cb2507、VL-20261130-0e4388c4。
- 年度验证（默认阈值）：VL-20261130-4afd0382、VL-20261130-fcf721a8、VL-20261130-331ce08a。
- 本次未修改任何规则、订单、成交、凭证、账户、旧review、旧decision。
