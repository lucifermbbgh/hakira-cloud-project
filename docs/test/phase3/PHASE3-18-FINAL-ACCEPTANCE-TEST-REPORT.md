# PHASE3-18 第二轮 2026 全年 IT服务交易模拟 — 最终验收测试报告

> **文档 ID：** DOC-PHASE3-18-FINAL-ACCEPTANCE
> **版本：** v1.0 · 2026-12-30
> **阶段：** PHASE3-18
> **状态：** ✅ 已完成，待用户验收
> **账户：** SIM-QTEST-03（量化AI账户二），初始资金 100,000.00，无追加资金
> **区间：** 2026-01-05～2026-12-29，240/240 个交易日
> **上游：** [设计](../../design/phase3/PHASE3-18-IT-SERVICES-SECOND-ROUND-EXECUTION-DESIGN.md) · [INDEX](../../INDEX.md)

## 1. 最终结论

- 唯一交易账户为 **SIM-QTEST-03**；没有换账户，没有从其他账户划拨、没有追加资金。
- 240 个交易日连续完成；`state.json` 的 `lastCompletedTradeDate=2026-12-29`。
- 期末（2026-12-29 raw close）：现金 41,108.14，持仓成本 14,750.24，持仓市值 15,141.00，**总权益 56,249.14**，相对初始 100,000 为 **−43.75086%**。
- 已实现盈亏 −44,141.62；未实现盈亏 +390.76；累计成交费用 25,773.21。
- 全部 238 条 CLOSED 决策均有 review；0 条 CLOSED 未 review。另有 3 条 CONFIRMED 未闭合，原因见 §6。
- 全 240 日 `run-day` + `verify-day` 命令均成功退出，sizing / 首日无卖出 / evidence 三类断言均无失败。
- 最终 `trade/reconcile` 的 diffCash / diffCost / diffPnl 均为 0；4,355/4,355 条成交均有关联凭证；当前 `/audit/run` 为 hitCount=0、openCount=0。
- 成交绩效：EVAL_STD_V2 240 日 **TWR −43.75086%**、最大回撤 **49.28295%**、年化收益 −45.34603%、年化波动 28.97439%、Sharpe −1.93839。
- 5min 全年行情已采集，但本版**执行层实际仍为日线 NEXT_OPEN + daily-exit**，不能称为分钟级或任意时刻成交。

## 2. 冻结输入与边界

- 账户：SIM-QTEST-03，名称「量化AI账户二」；`initial_cash=100000.00`。资金来源为 2026-01-01 SIM-001→SIM-QTEST-03 的 100,000 元转账；开户凭证 `PZ-20251231-001`（2025-12-31）已按用户更正。
- 期间：2026-01-05（首个交易日）～2026-12-29（最后交易日）。2026-01-01 非交易日；共 240 个开市日。
- 初始资金流（EVAL v2）：仅 2025-12-31 开户的 `OPENING_CAPITAL_NOT_NEW_FLOW` 100,000；无期间追加。
- 禁止换账户、禁止其他账户划拨资金；无违反记录。

## 3. IT服务行业名录与行情

- 行业：申万 801103 IT服务Ⅱ；当前成分 123。
- eligible **108**；excluded **15**：当前 ST/退 10、2026 摘帽 1（300096）、指数计入日期晚于 2025-12-31 的 4；2026 新上市 0、2026-12-29 前退市/无日线 0。
- 300300 海峡创新在 2025 年内曾 ST、但 2025-08-14 已摘帽；按「2025-12-31 时点为非 ST」口径仍在 108 中。
- **重要限制**：没有取得完整 2025-12-31 的 801103 历史时点成员表；当前口径是「2026-12-30 当前 801103 之中计入日期 <= 2025-12-31」的 **current-survivor 代理**，2025/2026 已调出 801103 的股票不在其中，仍有幸存者/前视偏差。沪市历史 ST 资料也不完整。
- 快照：`IND-SW2021-20261229-da8ab1b1`（PUBLIC_POC，非官方）；节点 `SW21-COMPUTER`/`SW21-IT-SERV`；成员与源码链见 INDEX 的 PHASE3-18 数据准备报告。
- 行情：Baostock 0.9.4，5min 不复权（adjustflag=3），2026-01-05～12-29、123 只，1,416,384 行/29,508 股票日；`market_minute_bar.interval_min=5`。覆盖 115 只×240日、7只×239日、301218×235日（缺 12 股票日，同日 daily 也缺；不补 0）。每天有数据日 48 根，09:35～15:00。
- **全年 1min 不可得**；不得把 10-19 之后的 1min 片段当作全年。
- 5min 与日线聚合核对：open/close/volume 99.41% 在容差内；high/low 有较多小差异和个别极端差异。本版没有拿日线 high/low 去冒充 5min 可成交点；也没有执行任何 5min 成交。
- 108 只的 `trade_instrument` 主数据已补齐（原 trade_instrument 缺 IT 标的）；旧有行未改。

## 4. 选股规则与执行口径

- 规则：`QR-IT-SERV-SCORE-V1-HFQ`，行业 SW21-IT-SERV，SCORE TopN10；权重 趋势强度30 / ROC20 25 / 低波动20 / 流动性15 / RSI14 10；定义哈希 `ccc8de12de3e637e9a0f6009dacf3bd854d2da6116bf6e8631db576b70b28143`。
- 指标：2025-01-02～2026-12-29，共 483 日；2026 每日 108 只均有指标/规则运行。真实缺口（301218 5日、301638历史不足的 TREND_STRENGTH）保留为空，不补造。
- 每日信号：前一交易日收盘后的 Top10；入期种子信号日 2025-12-31，2026-01-05 执行首日买入；最后信号日 2026-12-29。
- 每日决策用 **MANUAL** 决策保存 Top10（source=MANUAL；note/memo 留 ruleRunId、排名、价格、费用、现金证据），每只 **plannedQty=100股**，最多10只、合计≤1,000股；选股按排名，现金不足时只选可负担者，不追加资金。
- 首日 2026-01-05 只有 BUY、无 SELL（验证断言 `firstDayNoSellAssertion.ok=true`；exitDecision/卖出订单/卖出成交均为0）。
- 退出：沿用 PHASE3-17 的 **日线** daily-exit `takeProfitNetPct=0.5%`、`stopLossPct=3%`、`timeExit=T+1_CLOSE`；NEXT_OPEN 买入、日线退出评估与 DAILY_BF 受控回填。
- **执行不足**：5min 数据已入库，但本版根本没用 5min 实际成交或 5min 止盈止损；不能声称分钟级交易、任意时刻成交或精确成交时点。
- 用户口径说明：「每天最多10只、总计≤1,000股」定义为**每日新选买入**的限额。卖出属于旧仓退出，不在该 10只/1,000股的新选买入限额内。
- 该口径下，只有 2026-06-10、2026-10-26、2026-11-03 三天出现卖出成交 1,100股/11只（旧仓退出触发）；若按「每日买卖合计」或「每日总持仓」≤1,000股，这三天构成超限，需要另行修正口径。每日买入从未超过 1,000股或10只。

## 5. 成交、账簿与绩效

### 5.1 全期成交

| 方向 | 成交笔数 | 成交股数 | 成交金额 | 费用 |
|---|---:|---:|---:|---:|
| BUY | 2,183 | 218,300 | 7,489,296.00 | 11,048.55 |
| SELL | 2,172 | 217,200 | 7,456,177.35 | 14,724.66 |
| **合计** | **4,355** | **435,500** | **14,945,473.35** | **25,773.21** |

- 委托 4,579 笔：FILLED 4,355、EXPIRED 220、REJECTED 4；订单成交率 95.1081%，数量成交率 95.1081%。买入计划 231,300 股，计划内成交 218,300 股（94.3796%）。
- 4,355 条 fill 全部有 `trade_voucher_link`（unlinked=0）；outbox 终态 SENT；4,355 条成交凭证全部 POSTED。
- 当前账户 reconcile：diffCash=0、diffCost=0、diffPnl=0。
- 已实现盈亏 −44,141.62；未实现盈亏（12-29 close） +390.76；净变动 −43,750.86。

### 5.2 EVAL_STD_V2（SIM-QTEST-03，2026-01-05～2026-12-29，240日）

- status=OK，sampleDays=240；opening 2025-12-31 equity 100,000；closing equity **56,249.14**；cash 41,108.14；positionValue 15,141.00。
- `dataQuality`: fillCount=4,355；priceMissingCount=0；missingCloseCount=0；carriedForwardCloseCount=0；benchmarkMissingCount=0；cashReconciles=true。warnings: `RISK_FREE_RATE_ZERO_ASSUMED`（仅此一条）。

| 指标 | 值 |
|---|---:|
| TWR | −43.75086% |
| 年化收益 | −45.34603% |
| 年化波动 | 28.97439% |
| Sharpe | −1.93839 |
| Sortino | −2.59387 |
| Calmar | −0.92012 |
| 最大回撤 | 49.28295% |
| 最大回撤历时 | 160 交易日 |
| 沪深300 TWR | −15.50625% |
| 超额收益 | −28.24461 个百分点 |
| 跟踪误差（年化） | 25.04414% |
| 信息比率 | −1.60162 |

- 最大回撤路径：2026-05-08 峰值 110,360.80 → 2026-12-28 低点 55,971.74；随后 12-29 收 56,249.14。
- 日胜率：按 EVAL dailyReturn 的 240 个交易日，97 个正收益日、143 个负收益日：**40.4167%**（不是年化胜率，也不是单笔交易胜率）。

### 5.3 TCA

- status=OK（`/quant/research/tca/summary`）；订单 4,579、成交 4,355、未成交 224；成单率 95.1081%、数量成交率 95.1081%。
- 费用 25,773.21；成交额 14,945,473.35；averageEquity 82,799.15（240日）；**换手率 180.50274**（gross filled notional / avg daily equity，非年化）。
- 数量加权平均滑点 0.0 bps（NEXT_OPEN）；TCA warnings：`CURRENT_ORDER_STATUS_NOT_RECONSTRUCTED_HISTORICALLY`、`DECISION_REFERENCE_MOVE_IS_NOT_EXECUTION_SLIPPAGE`。
- **不适用而未跑**：Brinson 当前实现仅支持医药/银行与医药/半导体基准，本账户只有 IT服务；未用旧基准硬套。Human post-trade 亦因当前默认基准不是 IT服务而未作为验收依据。

## 6. Review 与未闭合

- 决策 241 条：CLOSED 238、CONFIRMED 3；review 238 条；CLOSED 未 review = **0**。
- 最后 `review-pending --as-of 2026-12-29`：candidateCount=3，reviewedCount=0，notReadyCount=3，errorCount=0。

| decisionDate | decisionId | blocker | 说明 |
|---|---|---|---|
| 2026-12-25 | QD-20261230225347278475 | NOT_CLOSED | 买800股、卖700股，尚余100股；18委托/15成交，3笔EXPIRED |
| 2026-12-28 | QD-20261230225413560009 | NOT_CLOSED | 买入1000股，卖0股；T+1尚未完成退出，区间已结束 |
| 2026-12-29 | QD-20261230225417192734 | NO_LINKED_ORDERS | 区间最后交易日收盘信号，下一交易日2026-12-30在区间外，未生成委托 |

- 账户 12-29 收盘 11 只持仓 / 1,100 股，全部与最后未闭环决策相关；未新交易、未强行补卖。

## 7. 反馈指标积累

- 已重建 **SIM-QTEST-03** feedback（from 2026-01-05 to 2026-12-29）：
  - window=20：240 asOfDates、7,404 scopes、**81,444 行**；落库 239 个 asOf 日期（2026-01-06～12-29）。
  - window=5：240 asOfDates、4,130 scopes、**45,430 行**；落库 239 个 asOf 日期。
  - 已有 241 条 `quant_decision_feedback_snapshot`，无需补建；未修改 review/交易。
- asOf=2026-12-29 INDUSTRY `SW21-IT-SERV` 20D：sampleCount=20，winRate=35%，netPnl=−4,888.75，netReturn=−1.5615%，profitFactor=0.25193，avgWin=235.20，avgLoss=−502.70，lossStreak=2，stopLossCount=0。
- asOf=2026-12-29 INDUSTRY 5D：sampleCount=6，winRate=33.33%，netPnl=−1,730.79，netReturn=−1.7972%，profitFactor=0.10269。
- 全期 review 238 条，其中净盈亏>0的 109 条（45.80%）；review netPnl 合计 −43,886.33。
- **本轮没有建立 IT服务专属 feedback factor validation panel，也没有声称因子验证通过**；仅做 feedback rebuild/summary 观察，未启用 gate，未将 feedback 用于选股或拦截。PHASE3-17 的旧验证结论不是本账户 IT服务的验证结果。

## 8. 审计、链和异常处理

- 240/240 run-day 与 verify-day 均成功；状态中所有天为 completed；`sizingAssertions` / `firstDayNoSellAssertion` / `decisionEvidenceAssertions` 无失败。
- **验收取证注意**：逐日 run 内嵌 verification 快照是在异步凭证/outbox 尚在到达时抓取，其中 86 天的 `reconcile` 快照有临时差异；这不代表漏凭证。最终复核 4,355/4,355 条 fill 全部有 voucher link，当前 `trade/reconcile` 三项均 0。12-29 重新执行 verify-day 时 reconcile 已为 0。
- 2026-01-06 daily-exit 的旧授权 guard 只允许 SIM-QTEST-01，已扩展为允许 SIM-QTEST-01 与 SIM-QTEST-03（04/05 仍拒）；1-06 幂等补完，无重复成交。
- 2026-11-06 周终首次 `/audit/run` 瞬时出现 20 条 `FILL_WITHOUT_VOUCHER`（成交凭证尚异步）；复核 20/20 已 link，按证据标 RESOLVED；当前 OPEN=0。
- `chain/verify`：valid=true，blockCount=76，recordCount=32,192，mismatchedVouchers=0，mismatchedPeriods=0，unanchoredVouchers=0，unanchoredAuditEvents=0。
- 最终 `/audit/run`：hitCount=0，openCount=0（audit_finding 当前 ACK 13、RESOLVED 57、FALSE_POSITIVE 3，OPEN 0）。
- 最终 `docker-healthcheck.py`：全部通过。

## 9. 明确限制（不可当已解决）

1. **5min 已采集但没有用于实际执行**；执行层仍是日线 NEXT_OPEN + daily-exit（日级近似），不能声称分钟级交易或精确成交时点。
2. 行业池为 current-survivor 代理（2026-12-30 当前 801103 + 计入日期<=2025-12-31），不是 2025-12-31 完整历史时点成员；仍有幸存者/前视偏差；历史 ST 信息不完整。
3. 每日 Top10 是新选买入限额；06-10、10-26、11-03 的旧仓退出为 1,100股/11只，超过1,000股/10只；若限额指每日买卖合计或每日总持仓，这三天不符合。
4. 3 条 CONFIRMED 未闭环未 review（见 §6）；账户期末 11 只持仓是上述未完结的仓，不是漏记。
5. 公司行动未入账；本报告是价格/费用口径，不是完整总回报口径；没有正式年度审计意见。
6. Brinson / human post-trade 没有 IT服务适配基准，未作为验收依据；TCA 的订单状态是当前快照（警告已保留）。
7. 逐日 verification 快照的 86 天异步对账临时差异见 §8；应以最终完成态 reconciliation/全凭证 link 校验为准。
8. 本轮无 IT 专属 feedback factor validation；feedback 只重建与观察，未开闸门。

## 10. 证据文件

- 状态：`.runtime/phase318/annual-loop/state.json`
- 逐日 run：`.runtime/phase318/annual-loop/runs/YYYY-MM-DD.json`
- 评价响应：`.runtime/phase318/eval_final/eval.json`、`tca.json`
- 行业名录：`.runtime/phase318/raw/sw_index_component_801103.csv`、`.runtime/phase318/eligible_codes.txt`
- 规则/信号：`.runtime/phase318/rule/top10_daily_241dates.csv`、`rule_runs_2026.jsonl`
- 5min回补：`.runtime/phase318/baostock5m/dataset_meta.json`、`qa_report.json`、`apply_report.json`

## 11. 验收结论

**交易执行、账务、逐日 review、EVAL v2、TCA、feedback 重建与审计链取证均已完成，可进入用户验收。**
以上限制尤其是「5min 未用于执行」「current-survivor 池」「旧仓卖出超1000口径」「3条未闭环」「公司行动/正式审计缺口」必须随验收结果一起阅读，不能把本报告解读为无限制的实盘/分钟级验证。
