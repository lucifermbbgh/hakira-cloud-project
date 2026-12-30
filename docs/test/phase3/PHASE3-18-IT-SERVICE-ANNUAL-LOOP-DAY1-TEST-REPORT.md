# PHASE3-18 第二轮 IT服务交易循环与首个交易日 2026-01-05 测试报告

> **文档 ID：** DOC-PHASE3-18-IT-SERVICE-ANNUAL-LOOP-DAY1  
> **版本：** v0.1 · 2026-12-30  
> **阶段：** PHASE3-18（第二轮 IT服务；唯一账户 SIM-QTEST-03）  
> **状态：** 🧪 首日历史记录；后续 1-06～1-09 已完成（5/240）；见 [首周测试报告](PHASE3-18-IT-SERVICE-ANNUAL-LOOP-WEEK1-TEST-REPORT.md)  
> **设计：** [执行设计](../../design/phase3/PHASE3-18-IT-SERVICES-SECOND-ROUND-EXECUTION-DESIGN.md)  
> **数据前置：** [行业名录](PHASE3-18-IT-SERVICES-UNIVERSE-DATA-PREP-TEST-REPORT.md) · [HFQ规则/信号](PHASE3-18-IT-SERVICE-HFQ-RULE-SIGNAL-TEST-REPORT.md) · [5min回补](PHASE3-18-BAOSTOCK-5MIN-BACKFILL-TEST-REPORT.md)

## 0. 结论

1. 新建 `scripts/phase318_annual_loop.py`，只为 `SIM-QTEST-03` 服务，状态在 `.runtime/phase318/annual-loop/`；只读 SQL、写入全走网关 API。
2. 每日 Top10 保留于 `QR-IT-SERV-SCORE-V1-HFQ` 的 RuleRun；执行 loop 用 **MANUAL** 决策把数量限定为每只100股、最多10只/1000股，并在 note/memo 保存 `ruleRunId` 与 RuleRun 证据（API 的 `sourceRefs` 不支持 RuleRun，故不伪造 sourceRefs）。
3. 首日 2026-01-05 已实际执行：**10只×100股=1000股 BUY 全部 FILLED；无 SELL、无 exit decision**。成交金额 32,061.00，费用 50.31，现金 67,888.69。
4. `trade/reconcile` 的 diffCash/diffCost/diffPnl 全为0；10条成交均有 POSTED 凭证、trade_voucher_link 和 SENT outbox。
5. 按 2026-01-05 当日 raw close 重估的 `asOfCloseValuation` = 现金67,888.69 + 持仓市值32,382.00 = **100,270.69**（不是 late API 的 latest-date 估值）。
6. 这是首日 smoke，不是全年验收；2026-01-06及以后尚未执行。

## 1. 新增/修改文件

- `scripts/phase318_annual_loop.py`：从 phase317 loop 派生并重写 signal 决策块为 MANUAL；覆盖 `run-day / verify-day / review-pending / state`。
- `trade_instrument` 新增108只 eligible IT服务的 STOCK 主数据（304→412）；此为下单必要前置，旧 instrument 未改。
- 本报告 + [执行设计](../../design/phase3/PHASE3-18-IT-SERVICES-SECOND-ROUND-EXECUTION-DESIGN.md)；INDEX 登记。

## 2. 初始状态与规则

- `SIM-QTEST-03` 起始：initialCash=100,000、cash=100,000、0持仓、0决策、0订单。
- 行业 SW21-IT-SERV；eligible108；信号规则 `QR-IT-SERV-SCORE-V1-HFQ`（241个 DONE run，2025-12-31+2026 240日）。
- 首日信号：`QRUN-20261230215637863323`（2025-12-31）top10：688568、600271、300674、688562、600850、002373、688158、002657、300496、301248。
- 每只100股；最多10只；总股数≤1000；最少100股。现金不足时按 RuleRun 原排名跳过不可负担候选。
- 退出沿用第一轮 daily exit：TP 0.5%、SL 3%、T+1_CLOSE；首版执行层用日线 NEXT_OPEN/已验收 daily-exit，不把未测试的5min当成交价。5min全量已采集留待后续升级。

## 3. 实际首日执行证据

### 3.1 决策

| 决策 | 日期 | 类型 | 状态 | totalBudget | 项数/股数 |
|---|---|---|---|---:|---:|
| QD-20261230220622290780 | 2025-12-31（入期种子） | MANUAL，RuleRun=QRUN-20261230215637863323 | CONFIRMED | 100,000.00 | 10 / 1,000 |
| QD-20261230220651117561 | 2026-01-05（Jan5收盘后生成，次日用） | MANUAL，RuleRun=QRUN-20261230215645118518 | CONFIRMED | 67,888.69 | 10 / 1,000 |

- 两个决策均为 `source=MANUAL`，note 包含 `RuleRun=<runId>`、`rule=QR-IT-SERV-SCORE-V1-HFQ`、每只100股/最多10只/1000股证据。
- 决策 memo 的 evidence 包含 ruleRunId、rank:code:close、selectedGross、estimatedBuyFees、cashAvailable、totalBudget。
- 2026-01-05 收盘后 top10 估算总买额 48,687.00，按现有现金67,888.69全部可负担。

### 3.2 成交、凭证、账户

- 订单：**BUY 10 / FILLED 10**，qty 1,000、filled 1,000；SELL 0、exitDecision 0。
- 成交：BUY 10笔，qty 1,000，amount 32,061.00，费用 50.31；无SELL。
- 10条 BUY 均有 POSTED voucher（voucher_links=10、posted_vouchers=10）且 outbox SENT=10；`verify-day` 的 voucherGap=0。
- 现金：100,000 − 32,061.00 − 50.31 = **67,888.69**；positionCost 32,061.00。
- 以 2026-01-05 当日收盘价重估：持仓市值 32,382.00、totalEquity **100,270.69**（未实现+321.00，扣除费用50.31后较初始+270.69）。
- `trade/reconcile`: diffCash=0、diffCost=0、diffPnl=0。

### 3.3 断言

- `sizingAssertions.ok=true`：两个决策均10项、plannedShares=1000、badLotCount=0；问题[]。
- `dailyOrderSizing`：buyOrderQty=1000、buyFilledQty=1000、sellOrderQty=0、sellFilledQty=0。
- `firstDayNoSellAssertion`：firstDay=true、ok=true、sellOrderQty=0、sellFilledQty=0、exitDecisionCount=0。
- `decisionEvidenceAssertions.ok=true`：两个决策均 source=MANUAL、note含RuleRun与规则ID。
- `reviewCoverage`：newDecisionCount=2（含种子），newReviewedCount=0（首日尚无闭合，不是漏 review）。

### 3.4 review / 状态

- review_pending：候选1（2025-12-31种子），READY=0、notReady=1、error=0；notReady原因是持仓未闭合，留待后续日自动重试。
- `state.json`：accountId=SIM-QTEST-03，lastCompletedTradeDate=2026-01-05，days只包含2026-01-05；portfolioId=PF-20261230220622540581。
- 未执行 2026-01-06 及以后。

## 4. 首日执行时发现并修复的前置问题

- 第一次 `run-day` 在 `seed_orders` 失败：`POST /trade/orders` 返回 `业务处理失败：标的不存在: 688568`。已核对为 `trade_instrument` 仅有304只旧标的，108只 eligible IT服务均无 trade_instrument 行；当时订单数为0。
- 按 `market_instrument` 的代码/名称/交易所/ tick_size / price_limit_pct / lot_size 从宽导入 108 行 `trade_instrument`（STOCK，佣金0.00025 min5，印花0.0005，过户0.00001，T+1），总数 304→412；缺品数0。未改变已有的旧 instrument/账户/交易。
- 之后同一日重跑成功；无重复订单、无重复决策（幂等复用 seed decision）。

## 5. 审计、链、Health

- `POST /chain/anchor` 覆盖202601并 includeAudit；`GET /chain/verify`：valid=true，blockCount=21，mismatchedVouchers=0，mismatchedPeriods=0，unanchoredVouchers=0，unanchoredAuditEvents=0。
- `POST /audit/run`：ruleCount=8，hitCount=0，newCount=0，openCount=0。
- `python3 scripts/docker-healthcheck.py`：全部通过（exit0）。
- 旧 `SIM-QTEST-01` 现金仍 1,850,185.69、24只持仓；旧年度状态目录未改；本次只使 `SIM-QTEST-03`。

## 6. 关键限制 / 必须披露

1. 只跑首日：2026-01-05是1/240；不是全年验收，也未进入第二日T+1退出/复卖验证。
2. `trade/account` 的 marketValue 按数据库最新日（2026-12-30）估值；`verify-day` 新增 `asOfCloseValuation` 按本日 raw close 计算。执行层只使用 `cashAvailable`（非市值）决定预算，不能把 latest marketValue 当历史日估值。
3. 5min 已全量采集（123只），但首版执行层仍用日线 NEXT_OPEN + 日线退出；不能声称精确到5min/任意时点，后续需额外测试与升级。
4. 行业成员是当前801103 + 计入日期≤2025-12-31的研究代理，不是完整2025-12-31历史时点名单，仍有幸存者/前视限制；沪市历史ST不完整。
5. API 的 sourceRefs 只允许 ANNOUNCEMENT/ALERT；RuleRun证据用 note/memo 保存；没有伪造 sourceRefs。
6. 尚未做全期反馈/指标再验证/评价，不是完整审计结论。

## 7. 下一步

1. 先跑 2026-01-06 一天，验证首笔 T+1 exit decision → SELL orders → daily-exit backfill → review；通过后再周批推进至 12-29。
2. 继续严格每日子序列（不使用未来日数据），每批做 verify、anchor、audit、healthcheck；全部结束后做 feedback/Eval/Brinson/TCA/human 与最终验收。
