# PHASE3-17 2026 全年医药+半导体日线交易模拟 — 详细设计

> **文档 ID：** DOC-PHASE3-17-DETAILED
> **版本：** v0.1 · 2026-12-30
> **阶段：** PHASE3-17
> **状态：** 设计中，待评审；尚未开始日线回补
> **维护人：** hakira
> **上游：** [PHASE3-17 设计](../../design/phase3/PHASE3-17-ANNUAL-2026-MED-SEMI-SIMULATION-DESIGN.md) · [INDEX](../../INDEX.md)

## 1. 冻结的输入

- 账户：SIM-QTEST-03 / 年度模拟-医药半导体（已建，initialCash=2,000,000，cash=2,000,000，无持仓）。
- 每日预算：100,000，医药 50,000 + 半导体 50,000，每行业 maxItems=10。
- 区间：2026-01-05～2026-12-30，241 个交易日。
- 主行情：market_daily_bar 日线未复权价格 + market_adjust_factor 后复权因子。
- 医药池：SW21-MED，现有 79 只。半导体池：PHASE3-17-内部半导体研究池-V1（申万 801081 当前成分 180 只；来源和 sha256 在 .runtime/phase317/meta）。
- 指标规则（同公式、独立版本）：TREND_STRENGTH_HFQ 30%、ROC20_HFQ 25%、VOL20_HFQ 20%、AMT20_HFQ 15%、RSI14_HFQ 10%；行业横截面百分位，Top10；新建规则 QR-MED-SCORE-V1-HFQ 与 QR-SEMI-SCORE-V1-HFQ。
- 现有 SIM-QTEST-01 的 12 月历史不读写。

## 2. 数据补充步骤（实施前置）

1. 在 quant_industry_node 新增 SW21-SEMI「半导体」；沿用现有 node 结构。
2. 用冻结的 180 只 pool 写 quant_industry_member/quant_industry_snapshot（as_of_date=2026-12-30；source=SW801081_CURRENT_SNAPSHOT_20261230）；由于不是历史时点成员，related notes 必须标静态研究池。
3. 新增 5 个 _HFQ 指标定义/计算（与旧 5 指标公式相同但输入为 hfq 价）；**绝不覆盖旧 quant_metric_value**，旧指标定义/数值不变。
4. 12-30 收盘后执行日线采集；未到数据前 12-30 不计算。
5. 计算准备期：用 2025-09-01～2025-12-31 数据预热，不产生交易。窗口不足的个股不为它补造数据。
6. 新增规则 QR-MED-SCORE-V1-HFQ 与 QR-SEMI-SCORE-V1-HFQ（version=1, SCORE, topN=10, 分别 industry_code=SW21-MED / SW21-SEMI, ACTIVE），指标引用 5 个 _HFQ 码；原 QR-MED-SCORE-V1 不改。

## 3. 后复权研究价格（必须先测试）

- 采用 hfq 复权：hfq_price = raw_price × factor_t；factor 来自 market_adjust_factor，按日期向前生效。无复权记录时，依现有市场数据规则按无公司行动延续（无已知值则1）；但须对有/无记录的代码进行校验，写入报告。
- 信号指标、账户交易价、持仓估值全部统一使用同一 hfq 序列；这是研究模拟价，不是交易所实际报价。
- 采用 hfq 后不在账务外再重复记现金分红/送转；该口径是总回报式研究近似。
- trade_status（涨跌停/停牌）仍用原日线实际状态；无 bar 视为当日不可交易；不用复权价反推涨跌停。
- 四价（open/high/low/close）统一复权，不混用 raw 与 hfq。用 600285 2026-06-11（factor=9.0526）做手工核对并报告差异。

## 4. 逐日循环（T 日，按 market_calendar 顺序）

1. **开盘前 T：** 解锁上一交易日（用于 T 日 T+1 可卖）；取活跃 BUY 持仓。
2. **T 09:30 开盘决策：** 调用现有 exit decision 逻辑（按开盘价判阈值）生成所有 active parent 的退出决定；action=SELL 生成 SELL NEXT_OPEN 订单；未触发的为 HOLD。
3. **T 开盘执行：** 执行当日 SELL 及前一日产生的 BUY（executionPolicy=NEXT_OPEN），使用 T 日 hfq open 作为成交价。受停牌/涨跌停/可用数量/资金约束，失败原因保留。
4. **T 日内：** 对 HOLD 项使用 PHASE3-17 daily exit engine，以 T 日 hfq open/high/low/close 评估。09:30 已 SELL 的 item 不再参与；未成交的持仓保留。
5. **T 收盘：** 生成次日 BUY 决策（指标用 T 日数据及预热序列；规则 Top10；每行业50k；先 DRAFT，由研究回补受权确认）并生成买入计划；写 decision/item/memo。
6. **日终：** 更新 T 日持仓估值、T+1 unlock；生成/刷新 feedback 指标所需 review（仅完整闭合）。
7. 固定交易日顺序，禁止未来数据：T 的日高/低不得用于早于 T 开盘的决策；T 的指标仅用于 T+1 的 BUY。第3步已 SELL 的项，第4步不重复，保证只卖一次。

## 5. 日线退出引擎（新模块：daily exit）

输入：parent BUY 的剩余持仓、avgCost（含买入费用）、exitPolicy（takeProfitNetPct=0.5%、stopLossPct=3%、timeExit=T+1_CLOSE）、T 日 hfq OHLC、trade_status、volume、availableQty。

确定性算法：

1. 若没有日线、无 open/high/low/close、停牌，不生成成交。
2. 若 T 日 open ≥ 止盈价（按净收益）→ outcome=DAILY_OPEN_TAKE_PROFIT，成交价=open；若 open ≤ 止损价 → DAILY_OPEN_STOP_LOSS，成交价=open。
3. 否则，若 high≥止盈价 且 low≤止损价 → AMBIGUOUS_DAILY_BAR（不推断哪边先到）；因为当天 T+1_CLOSE 到期，按收盘价执行 TIME_EXIT，outcome=AMBIGUOUS_DAILY_BAR_CLOSE_TIME_EXIT，记录“无法判断止盈/止损先后”，不声称止损止盈。
4. 否则，仅 high≥止盈价 → DAILY_TAKE_PROFIT，成交价=止盈价（限价）；仅 low≤止损价 → DAILY_STOP_LOSS，成交价=止损价。
5. 若 T 是 T+1_CLOSE 到期日、当日未成交 → 以 close 作为 TIME_EXIT，outcome=DAILY_CLOSE_TIME_EXIT。
6. 跌停检查：若 trade_status=LIMIT_DOWN 或整日无可卖成交 → UNFILLED_DAILY_LIMIT_DOWN（不确认成交）；该持仓继续下一交易日。
7. 成交量限制：默认 participationRate=0.10；可成交量=floor(volume×0.10/100)×100；若 0 → UNFILLED_DAILY_VOLUME；不足持仓则部分成交，余量次日继续。
8. 若没有足够下一日（12-30 收尾）：未完成持仓保留，列入期末未平仓，不强行结算。
9. 所有结果保留：trigger reason、阈值、触发价、bar 日期、买入 signal date、simulated fill price、qty、费用、状态、可追溯原 exit decision。默认人类文案不出现内部枚举，raw code 只在 technicalDetails。
10. 未成交/部分成交剩余次日重新评估；已成交数量从持仓扣减；余额不能重复卖出。
11. 日线引擎不得把 1 分钟 run 当作成交依据；全年度主实验不使用 quant_intraday_exit。

## 6. 结算 / 记账

- 新 DB 表（拟 phase55）：quant_daily_exit_run、quant_daily_exit_item、quant_daily_exit_execution。
- 通过现有 TradeBookingService.book 正式落 trade_order/trade_fill/outbox -> journal_entry，更新 trade_position/cash。
- 日线成交 order 使用 execution_policy=DAILY_BF、strategy=DAILY_EXIT；trade_date=T 日；开盘成交 trade_time=09:30:00；日内阈值/收盘成交不能可靠还原到分钟，记录 trade_time=15:00:00 并写 fill_time_precision=DAY_APPROXIMATE warning，不声称分钟级精确。
- 不修改借贷规则；重复请求幂等；整笔预检后写，失败回滚。
- decision_id=parent BUY，signal_date=买入决策日，与既有退出闭环一致。
- UNFILLED/AMBIGUOUS/NO_BAR 只保留 evidence/detail，不产生订单。
- 把 DAILY_BF 纳入 precheck 合法 executionPolicy（与 INTRADAY_BF 同类），并测试不影响旧 precheck。

## 7. 回补顺序与规模

- 先完成 2026-01-05 前的预热口径、SW21-SEMI 行业和规则定义。
- 正序 2026-01-05→12-30：每天按第4节；checkpoint/幂等 key (accountId, tradeDate, stage) 防重复；失败可重试。
- 12-30 当天必须等收盘日线 + 指标完成再补。
- 每 N 个交易日写 checkpoint（至少逐日），runId 记录批次。
- 先小范围 dry-run（5日）核对账务/持仓/precheck，再全量运行。
- 记录 runId、asOf、处理日期、失败原因、已写/跳过数量；不为赶进度改规则、手插凭证或绕过成交校验。

## 8. 反馈指标与验证

- 全年/按月运行 quant_feedback_daily，窗口20/60，按 STOCK/INDUSTRY/RULE/ACCOUNT 维度。
- 年度 review 仅来自闭合 decisions；未平仓不当 review。
- 反馈因子验证按时间切分：前段建立、后段验证；禁止用全年数据回看过去。报告预登记方案。
- 3-12 的 validation 起始仍 INSUFFICIENT；加入今年数据后重新验证；不达标仍 OBSERVED_ONLY，不启用 gate。
- 多重检验记录；不能只挑最好窗口。
- 输出年度 TWR/Sharpe/Sortino/Calmar、Brinson、TCA、表现/归因/执行/经验四类评价；全量可追溯。

## 9. 明确不做/边界

- 不使用全年 1 分钟/5 分钟（现有不足）；不将“分钟级精确触发”混进年度主结果。
- 不使用没有数据的新闻/战争/科技突破；不伪造外部新闻分析。
- 不做实盘、不承诺收益。
- 不能把静态半导体当前名单当历史时点名单；报告必须标当前快照/前视偏差。
- 不改 SIM-QTEST-01/02；不补钱；不改已有 3-12 规则/数据。

## 10. 验收

1. 2026-01-05～12-30 日历 241 天全覆盖；12-30 使用当日收盘后数据。
2. 每日 BUY/SELL 成交凭证 100% POSTED、outbox SENT，现金/持仓与账户对平。
3. 每个成交对应 trigger/exit decision、bar、价格、数量、费用；无无法解释的仓或现金差。
4. 无未来数据；决策只引用当时可得日期；asOf/证据可回查。
5. 反馈/评价/归因/人类 Brief 从年度账户可读，默认文案不泄漏内部 code。
6. healthcheck 全绿、chain verify valid=true。
7. 输出年度完整报告（实现/测试/限制/失败/样本量）。
8. 以数据与研究价值、账务正确、审计可靠为验收标准，不以收益高低判断。

## 11. 待完成项清单

- 固化 SW21-SEMI 行业成员并录入（当前仅 .runtime 文件，尚未写 quant_industry_node/member）。
- 建立 5 个 _HFQ 指标 + QR-MED-SCORE-V1-HFQ / QR-SEMI-SCORE-V1-HFQ 规则并验证（不覆盖旧指标/规则）。
- 实现 daily exit evaluator + execution/backfill（+ migration phase55）。
- 测试 5 日试跑 -> 全量 241 日。
- 12-30 收盘数据等待。
- 全量报告与验收。

## 12. 实施注（2026-12-30，HFQ 指标数据底座）

- phase55 已落地：quant_industry_node SW21-SEMI（半导体）、180 只 quant_industry_member（as_of_date=2026-12-30，source=SW801081_CURRENT_SNAPSHOT_20261230）；quant_industry_snapshot IND-SW2021-20261230-50a43444（9节点/297成员，非官方静态，checksum 50a43444f285fd0a3147d891a83074370c27f1826afc16a24e16a61d3e2d7205）。
- SW21-MED 79只与 SW21-BANK 38只成员未改。QuantIndustryMapper.listMembers 改为按 industry_code 各自取最新 as_of，否则 SW21-SEMI 的 12-30 会遮住旧医药池。
- 新增 5 个 _HFQ 指标和 quant_metric_version；新增 POST /quant/metrics/compute-hfq（也可由 _HFQ 规则 run 自动触发）；hfq 四价使用 4 位价格舍入、factor 按日期向前生效、AMT20_HFQ 使用原 amount。
- 新规则 QR-MED-SCORE-V1-HFQ / QR-SEMI-SCORE-V1-HFQ，原 QR-MED-SCORE-V1 与旧指标值未改：2026-11-30～12-28 旧值 22113 行 sha256 前后一致（392af288...554f4）；旧指标定义 sha256 一致。
- 预热 2025-09-01～12-31（82日）+ 2026-01-05～12-29（240日）共322日，HFQ 值403,859条，两规则各322条 run、hitCount 均10；12-30 未到，未算。
- 600285 2026-06-11 手工核对：TREND -0.004774、ROC20 -0.011063、VOL20 0.212766、RSI14 55.020753、AMT20 142,589,463.90，与存值一致（4位复权价）。
- 测试报告：docs/test/phase3/PHASE3-17-HFQ-METRIC-BASELINE-TEST-REPORT.md。

## 13. 实施注（2026-12-30，日线退出引擎与受控回补）

- phase56 已落地：quant_daily_exit_run/item/execution；实际编号 56（设计稿中的拟 phase55 已被 HFQ 指标迁移占用）。
- 新 API：POST /quant/daily-exit/evaluate、GET /quant/daily-exit、GET /quant/daily-exit/{runId}、POST /trade/daily-exit-backfill/execute、GET /trade/daily-exit-backfill/executions。
- 日线 evaluate 只允许 PHASE3-17 HFQ 账户 SIM-QTEST-03；非该账户（如 SIM-QTEST-01）直接拒绝，防止旧未复权成本与 HFQ 价混用。
- 日线价格采用 market_daily_bar × market_adjust_factor 生效因子的 hfq OHLC（与 _HFQ 指标同口径）；不用 1 分钟；不改变旧指标。
- daily exit 采用 09:30 exit decision 的 HOLD 项（也已确认）；SELL 项记 SKIPPED_OPEN_ACTION_*；T+1 可用不足则 SKIPPED_NOT_T1_AVAILABLE。
- 成交可落地的 outcome：DAILY_OPEN_TAKE_PROFIT、DAILY_OPEN_STOP_LOSS、DAILY_TAKE_PROFIT、DAILY_STOP_LOSS、DAILY_CLOSE_TIME_EXIT、AMBIGUOUS_DAILY_BAR_CLOSE_TIME_EXIT。部分成交量仍用同一 outcome，simRemainingQty>0，下一交易日重评。
- 非开盘成交用 15:00 作日级别近似，fill_time_precision=DAY_APPROXIMATE 并写入 warnings（不是分钟证据）；开盘 gap 为 09:30/SESSION_OPEN。
- DAILY_BF 已加入 DecisionPrecheckService 的关联委托执行策略合法枚举；原 NEXT_OPEN/INTRADAY_BF 语义未变。
- 未启动 2026 决策/241 日回补，未改旧账户；回补前 await 2026-12-30 日线及指标。
- 测试：DailyExitEngineTest 18/18；QuantDailyExitServiceTest 4/4；DecisionPrecheckServiceTest 9/9；DailyExitBackfillServiceIT 1/1（@Transactional，PHASE317_IT_DB_URL，回滚检查无残留）。详见 PHASE3-17-DAILY-EXIT-TEST-REPORT。

## 14. 实施注（2026-12-30，2026-01-05 首日编排试跑）

- 新增 scripts/phase317_annual_loop.py（API 写、只读 SQL 找 HFQ run 与活跃 parent；仅 ACCOUNT= SIM-QTEST-03）。run-day 从空账户开始：unlock -> 活跃持仓 exit-decision -> 前日种子 BUY decisions/orders -> execute -> daily-exit -> 收盘生成当日 CONFIRMED 次日 BUY decision；只允许 --date 逐日推进。state/runs 写在 .runtime/phase317/annual-loop/。
- 首日按 2025-12-31 号 HFQ 信号做入期种子，2026-01-05 开盘买：2 个 seed decision（QD-...441929 医药 / QD-...173613 半导体）；8 笔 NEXT_OPEN BUY，7 FILLED + 1 EXPIRED（603127 昭衍新药 2026-01-05 LIMIT_UP，未成交）；成交 2,500 股，25,671.00 元，费用 35.28 元。
- 7 张凭证 PZ-20260105-001..007 全部 POSTED；7 个 ORDER_FILLED outbox SENT；7 笔 fills 与 vouchers 一一对应；reconcile diffCash/diffCost/diffPnl=0；7 个持仓 qtyAvailable=0。
- 当日 09:30 没有可卖持仓（期初为空）；走完 1-05 未产生 exit decision / daily-exit run / review；未创建 1-06 委托。
- 收盘后 1-05 HFQ 信号生成 2 个 CONFIRMED 次日 decision（QD-...546543 医药 1800 股计划，QD-...781288 半导体 500 股计划），无 orders/fills。
- 发现并修复：300053 在首次下单报“标的不存在”。根因 trade_instrument 只有 124 条，180 只半导体研究池全部缺失（quant_industry_member 不等于可下单 instrument）。新增并应用 phase57_quant_phase317_semiconductor_trade_instruments.sql：从 market_instrument 以交易参数 INSERT IGNORE 补齐 180 只半导体（交易费率/涨跌停等）；trade_instrument 124->304。复跑后成功，不绕过校验。
- 幂等重跑（--force）：decisions=4, orders=8, fills=7, voucher links=7 不变；unlock 识别当日已有成交拒绝再解锁，execute scanned 0。
- 2026-01-05 后会重新 anchor 202601（7 vouchers + 1 period）：height=36 blockHash=58bd8e220b21b6b1ab9680d70e731ddaf1977396a611fad0c3f03f9c6e20f455；chain verify valid=true，mismatchedPeriods=0，unanchoredVouchers=0。
- 试跑证据：.runtime/phase317/annual-loop/runs/2026-01-05.json；test/phase3/PHASE3-17-ANNUAL-LOOP-DAY1-TEST-REPORT.md。未继续 2026-01-06 及以后。
- 首日复检：15:44:10 默认 docker-healthcheck 全部通过；chain verify valid=true，mismatchedPeriods=0。
