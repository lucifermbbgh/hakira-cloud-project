# PHASE3-17 最终验收报告

> **文档 ID：** DOC-PHASE3-17-FINAL-ACCEPTANCE
> **版本：** v1.0 · 2026-12-30
> **阶段：** PHASE3-17
> **状态：** ✅ 已完成，待用户验收
> **账户：** SIM-QTEST-01（唯一 AI 账户，量化对照-AI）
> **区间：** 2026-01-05～2026-11-30，219 个交易日
> **上游：** [设计](../../design/phase3/PHASE3-17-ANNUAL-2026-MED-SEMI-SIMULATION-DESIGN.md) · [详细设计](../../detailed-design/phase3/PHASE3-17-ANNUAL-2026-MED-SEMI-SIMULATION-DETAILED-DESIGN.md) · [INDEX](../../INDEX.md)

## 0. 结论

PHASE3-17 已按最终确认口径完成：**唯一 AI 账户 SIM-QTEST-01** 上，从 2026-01-05 到 2026-11-30 共 219 个交易日逐日回放，逐日 review、反馈指标重建、反馈因子再验证、组合评价、Brinson、TCA 与人类评价接口均完成。

- 最终账户只使用了原 AI 账户 SIM-QTEST-01；旧 12 月历史没有删除或重写。
- 未经许可的 SIM-QTEST-03、SIM-QTEST-04、SIM-QTEST-05 及其账簿、交易、决策已清理，不作为成果。
- 12-30 不做交易；12 月历史保留在账户中，但不计入本次年度窗口。
- 年度评价 v2 在停牌延续估值修复后可用；Brinson 使用医药/半导体基准可用 218/219 日。
- 反馈因子新样本的数量门槛已通过，但方向证据不支持，**未启用生产闸门**。
- 当前状态为已完成、待用户验收，不是“用户已签收”。

## 1. 最终执行口径

| 项目 | 最终口径 |
|---|---|
| 账户 | SIM-QTEST-01（唯一 AI 账户） |
| 区间 | 2026-01-05～2026-11-30（219 个交易日） |
| 12 月与 12-30 | 保留已有 12 月历史；12-30 不交易，不补 12-30 日线价 |
| 初始资金/预算 | 2,000,000；每日 100,000，医药 50,000 + 半导体 50,000 |
| 行业 | SW21-MED（79 只）+ SW21-SEMI（180 只，内部静态研究池 V1） |
| 信号 | HFQ 指标/规则（5 个 _HFQ 指标，QR-MED-SCORE-V1-HFQ、QR-SEMI-SCORE-V1-HFQ） |
| 执行/账务 | 未复权 raw open/high/low/close；NEXT_OPEN 与 DAILY_BF 一致，不使用 HFQ 当成交价 |
| review | 年度 loop 内含 review_ready；READY-only，reviewDate=最后卖出成交日；未就绪不伪造 |
| 评价 | EVAL_STD_V2、Brinson 新基准 INTERNAL_EW_MED_SEMI_50_50、TCA、human post-trade |

此表覆盖设计和详细设计中较早的“新账户/241 日/等收盘价/原基准”等历史方案。

## 2. 账户与脏数据清理

最终有效账户只有原量化 AI 账户 SIM-QTEST-01。清理后账户表仅保留 SIM-001、SIM-ACCT-02、SIM-QTEST-01、SIM-QTEST-02；未经许可生成的 03、04、05 已全部移除：

- 852 条决策、8,520 条决策明细
- 810 条退出决策、3,073 条退出明细
- 810 条日线退出 run、3,073 条 output item、1,678 条执行记录
- 6,120 笔委托、6,012 笔成交、185 条持仓
- 6,015 张凭证、21,023 条凭证行、6,012 条凭证链接
- 6,015 条 outbox、3 个组合及关联风控
- 5,297 条引用这些账户的 audit_log

清理前记录的 SIM-QTEST-01 账户、持仓、委托、成交、决策、退出决策、38 条 review 的 hash 在清理后全部一致；旧 42 条决策、615 笔旧委托仍存在。旧 12 月数据在加入本年度历史交易前没有被改写。

为消除已删除凭证导致的失效审计链，已按干净账簿重建链并重新锚定。清理后的最终链校验为 valid=true。

证据：.runtime/phase317/cleanup/sim01_baseline_hashes.json；清理与链重建为 2026-12-30 的数据库维护操作，不是代码提交。

## 3. 交易和逐日 review

- 交易日：**219 / 219**，状态文件 lastCompletedTradeDate=2026-11-30
- 期间 HFQ 决策：**438 条**；其中 CLOSED 390、CONFIRMED 48
- 期间旧口径残留：CLOSED 1、CANCELLED 1（保留历史，不计 HFQ 新决策）
- 期间 review：**391 条**；覆盖 391 条 CLOSED 决策，closed 未 review = **0**
- 48 条 CONFIRMED 不等于 48 个未卖持仓：其中 46 条没有任何成交（36 条未形成买入计划，10 条有买入计划/委托但未成交），只有 2 条（11-27 医药/半导体各 1 条，各净 900 股）仍有净持仓。这些未形成完整闭环，不当作漏 review。只读核对时账户 24 只持仓/7300 股中还包含既有 12 月历史仓位。
- 期间订单 3,197、成交 3,143
- review 的 exitReason 沿用现有自动复盘 MANUAL 默认口径，不能把 stopLossCount 当成经济意义上的止损次数

证据：[逐日 review 自动补录报告](PHASE3-17-ANNUAL-REVIEW-STEP-TEST-REPORT.md)、状态文件 .runtime/phase317/annual-loop/state.json。

## 4. 反馈积累与再验证

- 重建 quant_feedback_daily（仅反馈表）：
  - 20D 新增 63,844 行；含旧 12 月共 68,860 行
  - 5D 新增 35,233 行
  - 有值 asOf 日期 217（2026-01-07～11-30）；首两日无样本不补 0
  - 旧 12 月反馈 5,016 行 hash 不变
- 20D asOf=2026-11-30：
  - 医药行业 n=20，胜率 35%，净盈亏 −2,189.44
  - 半导体行业 n=20，胜率 50%，净盈亏 +127.86
- 年度新 panel，探索阈值 minObs=10、minDates=5，三个反馈因子顶层 sampleStatus 均为 **ADEQUATE**：
  - FB_WIN_RATE_20D：VL-20261130-94f15b7e
  - FB_NET_PNL_20D：VL-20261130-56cb2507
  - FB_LOSS_STREAK：VL-20261130-0e4388c4
  - h20 已从旧 0 日/0 观测扩大到 212 日 / 5,243 观测
- 默认阈值 minObs=20、minDates=20 也复跑为 ADEQUATE（h20 168 日 / 4,499 观测，验证 ID：VL-20261130-4afd0382、VL-20261130-fcf721a8、VL-20261130-331ce08a）
- **方向不支持，不可用于生产**：
  - WIN_RATE 定义 HIGHER，新样本 h1/h2/h5/h20 全为负
  - LOSS_STREAK 定义 LOWER，新样本全为正
  - NET_PNL 符号不稳定
  - coverage 仅 0.47%；存在静态 universe、幸存者偏差、覆盖偏差
- 因此反馈结论仍为“只研究/观察”，**未启用闸门、未改 v1 SCORE、未写新规则版本、未开 OBSERVED_ONLY 之外的状态**。

证据：[反馈与评价验证报告](PHASE3-17-FEEDBACK-AND-EVALUATION-TEST-REPORT.md)。

## 5. 最终组合评价（EVAL_STD_V2，2026-01-05～11-30）

- status=OK，sampleDays=**219**
- openingDate=2025-12-31，opening equity=2,000,000，closing equity=1,954,967.77
- **TWR −2.2516%**
- 年化收益 −2.5865%；年化波动 0.5024%
- Sharpe −5.2137；Sortino −5.8320；Calmar −1.0558
- **最大回撤 2.4498%**，持续 211 交易日
- 沪深300 TWR **−11.1366%**；超额 **+8.8850 个百分点**
- 跟踪误差 18.5274%；信息比率 0.4967
- 688432 有研硅在 2026-08-31～09-11 停牌的 10 个交易日以最后可得收盘延续估值，当日收益 0；未造 K 线、未用未来价
- warnings：SUSPENDED_CLOSE_CARRIED_FORWARD、RISK_FREE_RATE_ZERO_ASSUMED
- 因 toDate 不是账户最后成交日（之后保留了 12 月历史），cashReconciles=null；computedCash 1,920,038.77 是期内回放结果，不是当前现金
- 期间 1.9M 资金凭证被识别为已含 initial_cash 的资本，不当作收益，未掩盖真正期间注资

## 6. Brinson：新医药/半导体基准

- 新基准 **INTERNAL_EW_MED_SEMI_50_50**：SW21-MED 50% + SW21-SEMI 50%，静态成员 259 只
- 旧 INTERNAL_EW_50_50（医药/银行）保留为默认值，旧 3-12 结果不变；本年度调用显式传新 benchmark
- usedDays=**218 / 219**，usedFrom=2026-01-06，usedTo=2026-11-30
- 唯一 skip：2026-01-05，首日无开盘持仓，不能构造期初权重；未回填
- 组合累计 **−0.9720%**；基准累计 **+5.3517%**；累计超额 **−6.3236 个百分点**
- 行业配置贡献 −9.8732%；选股贡献 −74.8169%；交互贡献 +73.9265%；算术合计 −10.7635%
- 平均现金约 98.6%；结果为内部、非官方、静态成员、毛收益诊断值，不能当官方基准归因
- 价格补正：停牌无 bar 持仓沿用最后收盘；pre_close 为 NULL 用前一日可得收盘；无未来数据

## 7. TCA 与 human post-trade

- TCA status=OK：订单 3,197；成交 3,143；未成交 54；成单率 98.31%；数量成交率 98.44%
- 成交额 11,835,171.74；费用 18,776.97；averageEquity 1,978,073.93（219 日）；**换手率 5.98317968**
- NEXT_OPEN 2,319 笔（成交 2,265、滑点 0.0bp）；DAILY_BF 878 笔无独立执行基准，滑点 null，不造假
- Human post-trade：headline “时间加权收益 −2.25%，最大回撤 2.45%；同期沪深300 −11.14%，跑赢 8.89 个百分点”；归因显示新基准名称；执行区块显示换手 5.98 倍
- 警告保留：CURRENT_ORDER_STATUS_NOT_RECONSTRUCTED_HISTORICALLY、DECISION_REFERENCE_MOVE_IS_NOT_EXECUTION_SLIPPAGE

## 8. 剩余限制（验收时必须一并阅读）

1. 这是**历史逐日回放**，不是实盘，也不是当日实时前瞻；所有交易和历史决策记录均为 backfill 研究记录。
2. 12-30 不交易；本报告不包含 12-30，也不使用 12 月数据作为年度评价。
3. SIM-QTEST-01 原有 2026-12 历史保留；账户当前快照混有旧 12 月，不能直接当年度收益。年度口径只看 2026-01-05～11-30 的 fill 回放。
4. 行业池为静态当前研究池，非历史时点成员；半导体成员来自申万 801081 当前快照；存在前视/幸存者偏差。
5. 信号用 HFQ，但成交、账务、估值用 raw 未复权价格；公司行动（分红/送转）未另做现金/股份入账，本年度不是复权总回报口径。
6. 无全年分钟级执行、无全年新闻/战争/科技突破数据；daily exit 的阈值/收盘成交时点只能日级近似，不是市场逐秒复现。
7. Brinson 新基准仅 218/219 日，首日无开盘持仓跳过；基准为内部非官方政策基准。
8. 反馈因子 sampleStatus=ADEQUATE 只是样本量条件，方向未复现；不启用生产闸门，也不代表有可交易 alpha。
9. 48 条 HFQ CONFIRMED 中仅 2 条有净持仓（11-27 两条各 900 股）；其余 46 条没有任何成交（36 条未形成买入计划，10 条有买入计划/委托但未成交），不是漏 review。
10. eval v2/human 的期间评价与账户当前快照分离；当前 equity 1,951,856.69（含旧 12 月）不是年度 TWR 的分母结论。

## 9. 验收判据与结果

| 判据 | 结果 |
|---|---|
| 唯一 AI 账户 SIM-QTEST-01 | ✅ |
| 219/219 交易日，无缺口，逐日 verify | ✅ |
| 逐日 review（READY-only，0 条 closed 未 review） | ✅ |
| feedback 5D/20D 重建，旧 12 月 hash 未变 | ✅ |
| feedback validation 样本量达标 | ✅（但方向不支持，不启用） |
| EVAL_STD_V2 status=OK，sampleDays 219 | ✅ |
| 新医药/半导体 Brinson 基准 | ✅ 218/219 |
| TCA 可用、换手可算 | ✅ |
| human post-trade 可输出 | ✅ |
| 审计链 valid、healthcheck 通过 | ✅ |
| 旧错误账户/账/决策已清理 | ✅ |
| 用户最终签收 | ⏳ 待验收 |

## 10. 证据与提交

### 报告

- [EVAL_STD_V2 与 Brinson 基准修复追补报告](PHASE3-17-EVALUATION-REPAIR-TEST-REPORT.md)
- [反馈与评价验证报告](PHASE3-17-FEEDBACK-AND-EVALUATION-TEST-REPORT.md)
- [逐日 review 自动补录报告](PHASE3-17-ANNUAL-REVIEW-STEP-TEST-REPORT.md)
- [日线退出测试报告](PHASE3-17-DAILY-EXIT-TEST-REPORT.md)
- [HFQ 指标数据底座测试报告](PHASE3-17-HFQ-METRIC-BASELINE-TEST-REPORT.md)
- 其余试跑/纠偏记录见 [INDEX](../../INDEX.md)

### 关键提交

- 990e3aa8：HFQ 指标、SW21-SEMI 数据底座与规则
- 79a78450：daily exit 引擎与 DAILY_BF
- 7ad27266：年度 loop 与首日试跑
- 23d4cf76：HFQ 信号/raw 执行纠偏、SELL 漏单修复
- b0aa2757：缺失 bar 不计 HFQ 并修正历史 top10
- fd5e82f0：逐日 review 自动补录
- 225f50ca：daily-exit guard 锁定 SIM-QTEST-01
- 7bb6cf07：反馈与评价验证报告
- ad03b794：eval 停牌延续、Brinson 新基准、TCA 修复
- a61a3d7a：Brinson 新基准价格可得性补至 218/219

### 运行时证据

- .runtime/phase317/annual-loop/state.json
- .runtime/phase317/cleanup/sim01_baseline_hashes.json
- .runtime/phase317/eval_fixed/eval.json
- .runtime/phase317/eval_fixed/brinson_new2.json
- .runtime/phase317/eval_fixed/human2.json
- .runtime/phase317/feedback_dec_baseline.sha

### 状态

- 用户已验证通过/签收：**否**（本报告状态为“已完成，待用户验收”）
- 未启用反馈闸门、未改 v1 规则、未创建任何实盘委托。
