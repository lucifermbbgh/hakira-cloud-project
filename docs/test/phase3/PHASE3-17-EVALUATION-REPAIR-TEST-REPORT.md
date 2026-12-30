# PHASE3-17 EVAL_STD_V2 与 Brinson 基准修复 — 追补测试报告

> **阶段：** PHASE3-17（SIM-QTEST-01，2026-01-05～2026-11-30）
> **状态：** ✅ 修复后 EVAL_STD_V2 OK（219日）、Brinson 新基准 218日可用、TCA 换手可算；未开反馈闸门
> **版本：** v0.2 · 2026-12-30（补价格可得性修复）
> **上游：** [PHASE3-17 反馈与评价验证报告](PHASE3-17-FEEDBACK-AND-EVALUATION-TEST-REPORT.md)
> **原始响应快照：** .runtime/phase317/eval_fixed/

## 0. 结论

上一份报告指出的两个正式评价阻断已修复：

1. 688432（有研硅）2026-08-31～09-11 停牌无当日 bar 时，评估 v2 不再判整个报告 INSUFFICIENT，而是按最近一个可得收盘延续估值、当日收益 0；没有前收仍保留 INSUFFICIENT，不补造日 K。
2. Brinson 新增医药/半导体 50/50 内部政策基准，旧医药/银行基准仍是默认；年度调用显式传新 benchmark。
3. 修完缺价后还暴露一个原有资本流门槛：2026-11-30 的 1.9M“追加资金”凭证在年度区间内，被旧逻辑判 IN_PERIOD_CAPITAL_FLOW_UNSUPPORTED。它是既有账户的已实收资本，已通过“总实收资本 = initial_cash”判定为已经在期初资金中体现的资本，不再作为新的期间流入；原有无法证明的期间流入仍拒绝。

## 1. 缺价修复

- EvaluationV2Repository.latestClosesOnOrBefore(codes, date)：每个代码取 <= date 的最近一个有效收盘。
- EvaluationV2Service：从起始日之前的最近收盘初始化 lastKnownClose；某日无 close 时，若该日之前（含起始日前）有可得收盘，沿用该收盘作为停牌估值，收益为 0；只把使用哪一天的 close 写进审计字段。
- 不插入、不修改 market_daily_bar，不重造 K 线；无任何前收仍返回 INSUFFICIENT_DATA + MISSING_CLOSE_FOR_HELD_POSITION；未来日期 close 永不参与。
- 新警告：SUSPENDED_CLOSE_CARRIED_FORWARD。
- dataQuality 新字段：missingCloseCount、carriedForwardCloseCount、carriedForwardCloseExamples。
- assumptions 新字段：suspensionPriceTreatment = CARRY_LAST_AVAILABLE_CLOSE_NO_FUTURE_DATA。
- 2026-01-05～11-30 实测：missingCloseCount=0，carriedForwardCloseCount=10，例：688432 的 8-31、9-1、9-2、9-3、9-4、9-7、9-8、9-9、9-10、9-11。

## 2. Brinson 新内部基准

- 新增代码：INTERNAL_EW_MED_SEMI_50_50。
- 权重：SW21-MED 50% + SW21-SEMI 50%；成员为静态研究池 79 + 180 = 259 只。
- 构建方法与旧基准一致：行业成员等权日收益 close/pre_close-1；非官方、静态成员、毛收益、未复权等警告保留。
- **v0.2 价格可得性补正（仅新基准启用，旧基准不变）：**
  - 持仓股当日无 bar 或 SUSPENDED：沿用此前最近可得 close 作 pre 和 close，日收益0；SUSPENDED_CLOSE_CARRIED_FORWARD；carriedForwardCloseCount=10（688432，8-31～9-11）。
  - 当日有 close 但 pre_close 为 NULL：用截至前一日最近可得 close 作 preClose；当日计算结束后才把当日 close 放入 previousClose，绝不用未来；PRE_CLOSE_FALLBACK_PRIOR_CLOSE；preCloseFallbackCount=1278（持仓+基准成员的 stock-day 观测，首次出现在2026-11-10，覆盖11-16/23/24/25/30）。
  - benchmark 成员无当日 bar 仍不纳入当日等权（不改）。首日无持仓仍按原设计跳过（保留）。
  - 旧 INTERNAL_EW_50_50 未启用该回退：summary/warnings/weights/dataQuality 与 v0.1 实测完全相同，usedDays仍203；未改旧基准。
- 可选参数：
  - GET /quant/research/attributions/brinson?...&benchmark=INTERNAL_EW_MED_SEMI_50_50
  - GET /quant/human/post-trade?...&benchmark=INTERNAL_EW_MED_SEMI_50_50
  - 不传 benchmark 默认仍是 INTERNAL_EW_50_50（医药/银行），旧 3-12 结果语义不变。
- 旧基准回归：summary/usedFrom/usedTo/warnings 与修复前一致，权重仍 MED+BANK 各0.5，成员117；新输出只多 dataQuality.benchmarkCode。
- 新基准 usedDays=**218 / 219**，usedFrom=2026-01-06，usedTo=2026-11-30；**唯一剩余skip**为 2026-01-05（NO_OPENING_HOLDINGS_FIRST_DAY_EXCLUDED：首日无开盘持仓，不能构造期初权重）。不计入当日等权、不回填首日。

## 3. 资本流修正

- capitalFlowView 先判断总实收资本（4001）是否等于 account.initial_cash；若相等，期间内 4001 凭证标记 CAPITAL_ALREADY_IN_INITIAL_CASH_NOT_NEW_FLOW，因为 eval 从 initial_cash 起算已包含这笔资本。
- 本账户：1.9M“追加资金 SIM-QTEST-01（2026-11-30）” + 0.1M（2026-12-23 期初资金） = 2.0M = initial_cash，故 11-30 这笔不再阻断 2026-01-05～11-30 的评价；它不是新收益。
- 若总实收资本不等于 initial_cash，仍走原有 IN_PERIOD_CAPITAL_FLOW_UNSUPPORTED，不隐藏真正期间注资。

## 4. 重跑结果（2026-01-05～11-30）

### 4.1 EVAL_STD_V2

- status=OK，sampleDays=219，openingDate=2025-12-31，opening equity=2,000,000.00，closing equity=1,954,967.77（cash=1,920,038.77，positionValue=34,929.00）。
- warnings：SUSPENDED_CLOSE_CARRIED_FORWARD、RISK_FREE_RATE_ZERO_ASSUMED。
- 指标：TWR −2.2516%；年化收益 −2.5865%；年化波动 0.5024%；Sharpe −5.2137；Sortino −5.8320；Calmar −1.0558；最大回撤 2.4498%；最大回撤持续 211交易日；沪深300 TWR −11.1366%；超额 +8.8850个百分点；跟踪误差年化18.5274%；信息比率0.4967。
- 因 toDate 不是账户最后成交日（保留了后续12月历史），cashReconciles=null，不与当前账户余额混比；computedCash 1,920,038.77 是期内回放结果。
- 评价期间从2M资金基数出发，只使用2026-01-05～11-30范围内 fills 回放；旧12月交易不被删除、不计入该窗口。

### 4.2 Brinson（新基准）

- status=OK，usedDays=218，usedFrom=2026-01-06，usedTo=2026-11-30；唯一skip=2026-01-05 NO_OPENING_HOLDINGS_FIRST_DAY_EXCLUDED。
- benchmark：INTERNAL_EW_MED_SEMI_50_50，名称“内部医药/半导体 50/50 行业等权政策基准”，weights MED .5/SEMI .5，成员259（79+180），methodVersion INTERNAL_EW_MED_SEMI_50_50_V1，official=false，investable=false。
- 新补正后组合累计收益 −0.9720%；基准累计收益 +5.3517%；累计超额 −6.3236个百分点。
- 行业配置贡献 −9.8732%；选股贡献 −74.8169%；交互贡献 +73.9265%；算术合计 −10.7635%；linkingGap 4.4399个百分点。
- 平均现金约98.6%；警告还包括 SUSPENDED_CLOSE_CARRIED_FORWARD、PRE_CLOSE_FALLBACK_PRIOR_CLOSE。仍含非官方、静态成员、毛收益、静态成员分类等原有警告；不能称为官方基准。

### 4.3 TCA

- status=OK；订单3,197、成交3,143、未成交54；成单率98.31%、数量成交率98.44%；成交额11,835,171.74；费用18,776.97。
- AVERAGE_EQUITY_UNAVAILABLE 警告消失：averageEquity=1,978,073.93，averageEquitySampleDays=219；换手率=5.98317968（原为空）。
- NEXT_OPEN 2,319笔，成交2,265，滑点0.0bp；DAILY_BF 878笔 benchmarkStatus=NO_EXECUTION_POLICY，滑点 null（无法判断），不造假。
- 仍保留当前订单状态快照等边界警告。

### 4.4 Human post-trade（新benchmark）

- headline：2026-01-05 至 2026-11-30：时间加权收益 −2.25%，最大回撤2.45%；同期沪深300 −11.14%，跑赢8.89个百分点。
- attribution headline：“按内部医药/半导体 50/50 行业等权政策基准，行业配置贡献 −9.87%，选股贡献 −74.82%，交互贡献73.93%；平均现金仓位98.6%，现金拖累 −9.58%。”
- benchmarkText 正确显示新基准名；停牌沿用前收与无风险利率0假设均有中文警告。
- execution 显示换手5.98倍，不再缺平均权益。

## 5. 验证

- 新增 EvaluationV2ServiceSuspensionTest：3/3（停牌沿用前收且不使用未来 close；无前收仍不足；已含初始资本的贡献不阻断）。
- 新增 BrinsonAttributionServiceBenchmarkTest：2/2（新MED/SEMI权重、成员、警告；旧默认仍MED/BANK）。
- 新增 BrinsonAttributionServicePriceFallbackTest：2/2（持仓无bar沿用前收；pre_close NULL用前一日close且断言不使用未来价）。
- HumanPostTradeServiceTest、HumanPostTradeContractTest通过（可选 benchmark 未破坏原签名测试）。
- QuantDailyExitServiceTest：修正陈旧 fixture 为真实未授权账户 SIM-QTEST-02 后通过（guard仍只允许 SIM-QTEST-01）。
- quant 全量：389 tests，0 failures，0 errors，5 skipped。
- 部署：quant no-cache build，容器重建，实测 API；healthcheck 全部通过。
- 未改任何交易/凭证/旧review/旧validations/旧12月数据；未开反馈闸门；validation结论仍是 ADEQUATE 但方向不支持，不启用。

## 6. 证据路径

- .runtime/phase317/eval_fixed/eval.json
- .runtime/phase317/eval_fixed/brinson_new.json
- .runtime/phase317/eval_fixed/brinson_old.json
- .runtime/phase317/eval_fixed/tca.json
- .runtime/phase317/eval_fixed/human.json
- v0.2 补正快照：.runtime/phase317/eval_fixed/brinson_new2.json、brinson_old2.json、human2.json
