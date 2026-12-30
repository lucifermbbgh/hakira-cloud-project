# PHASE3-18 第二轮 IT服务 2026 全年交易模拟 — 执行设计

> **文档 ID：** DOC-PHASE3-18-IT-SERVICE-EXECUTION-LOOP  
> **版本：** v0.2 · 2026-12-30  
> **阶段：** PHASE3-18（第二轮 IT服务，唯一账户 SIM-QTEST-03）  
> **状态：** 🧪 loop 已实现；首周 2026-01-05～01-09 已实际执行（5/240）；daily-exit guard 已允许03  
> **上游：** [行业名录](../../test/phase3/PHASE3-18-IT-SERVICES-UNIVERSE-DATA-PREP-TEST-REPORT.md) · [HFQ规则/信号](../../test/phase3/PHASE3-18-IT-SERVICE-HFQ-RULE-SIGNAL-TEST-REPORT.md) · [首日测试报告](../../test/phase3/PHASE3-18-IT-SERVICE-ANNUAL-LOOP-DAY1-TEST-REPORT.md) · [首周测试报告](../../test/phase3/PHASE3-18-IT-SERVICE-ANNUAL-LOOP-WEEK1-TEST-REPORT.md)

## 0. 结论

- 仅使用 **SIM-QTEST-03（量化AI账户二）**，`initial_cash=100,000`；无追加资金、无其他账户划拨、无换账户。
- 区间：2026-01-05～2026-12-29（240 个交易日）；2025-12-31 只用于产生首日种子信号。
- 行业 `SW21-IT-SERV`；eligible **108**（研究快照 `IND-SW2021-20261229-da8ab1b1`，PUBLIC_POC，非官方）。
- 每日选股：`QR-IT-SERV-SCORE-V1-HFQ` 的 RuleRun Top10。每人手工决策 `MANUAL` 仅负责数量合规：**每只 100 股，最多 10 只，总股数 ≤ 1000**；现金不足时按原排名跳过买不起的候选。
- 当前执行层采用 **日线 NEXT_OPEN** 与第一轮已验收日线退出；全年 5 分钟已采集，但第一版不以未验证的 5 分钟成交价冒充，后续再升级。

## 1. 固定边界

| 项 | 值 |
|---|---|
| 账户 | `SIM-QTEST-03`（量化AI账户二） |
| 初始资金 | 100,000.00，自有资金；不补钱 |
| 换账户 | 禁止 |
| 区间 | 2026-01-05～2026-12-29（240 交易日） |
| 首日种子信号 | 2025-12-31 |
| 行业 | SW21-IT-SERV；108 eligible |
| 选股规则 | QR-IT-SERV-SCORE-V1-HFQ，topN=10，同日后复权横截面评分 |
| 风控尺寸 | 每只 100 股；最多 10 只；总股数 ≤1000；最少 1 只×100 股 |
| 数据 | 日线 HFQ 指标（信号）；raw OHLC（成交/账务）；5min 已采集、首版未用于成交 |

## 2. 信号与成交时点

- T 日收盘后使用 T 日及以前的 HFQ 指标评分，RuleRun top10 是 T+1 的候选。
- `run-day(T)` 使用 `previous_trading_day(T)` 的 top10 建 `MANUAL` 决策，再建 NEXT_OPEN 的 BUY 委托，T 开盘执行。
- 首个交易日 2026-01-05 使用 2025-12-31 的 RuleRun 信号，无持仓所以不会产生 SELL。
- 不使用晚于 T 的数据；不使用 T 日收盘后才知道的候选回填更早的成交。
- 5min 2026 全年已回补并 QA（见分钟/ Baostock 报告），但执行层第一版仍用已验收的日线 NEXT_OPEN；5min high/low 与日线存在 0.01–0.2 元差异，不能未经测试把 5min 当成交价。

## 3. 数量：从 RuleRun 到 MANUAL sizing

规则引擎按预算/参考价算出的 `plannedQty` 可能 >1000 股，不能直接下单。执行层采用：

1. 读取已存证 `QR-IT-SERV-SCORE-V1-HFQ` 的当日 RuleRun `triggered=1` top10（原排名）。
2. 对每只候选 `amount = day.close × 100`，估算买入费用（佣金 max(amount×0.00025,5)+transfee amount×0.00001）；
3. `totalBudget=min(100000, account.cashAvailable)`；按 rank 从小到大，若累计 amount+估算费用 ≤ totalBudget 则选入，否则跳过；最多10只。
4. 每只 `plannedQty=100`；总股数 ≤1000；至少1只×100。
5. 用 **MANUAL** 决策创建（DRAFT→CONFIRMED），`backfill=true`，并写：
   - `note` 内含 `RuleRun=<runId>`、`rule=QR-IT-SERV-SCORE-V1-HFQ`、`MANUAL sizing override...selected/shares`
   - `memo.evidence` 含 ruleRunId / ruleId / rank:code:close / selectedGross / estimatedBuyFees / cashAvailable / totalBudget
   - 原 RuleRun 不修改；MANUAL 不写 `ruleId`/`runId`（API 固定 ruleId=null）。
6. `sourceRefs` API 只支持 ANNOUNCEMENT/ALERT，不能用 RuleRun；因此 sourceRefs 留空，不伪造来源；追溯由 note/memo/ruleRunId 验证。

## 4. 每日 loop（顺序固定）

`unlock → ensure_exit_decisions → ensure_seed_decisions(prev) → exit_sell_orders → seed_orders → execute_orders → daily_exit → review_ready → ensure_today_decisions`

- 只对本账户的 CONFIRMED 父决策做退出，不换账户。
- `review-pending` 只查 `SIM-QTEST-03`，从 2025-12-31 起，READY 才 review；reviewDate 用最后 SELL fill 日期，`exitReason=MANUAL`，不填 followUp。
- 今日 create today 的 MANUAL 决策但不建今日订单；下一交易日再转入订单。
- 状态文件：`.runtime/phase318/annual-loop/state.json`；每日记录 `.runtime/phase318/annual-loop/runs/<date>.json`；review `.runtime/phase318/annual-loop/reviews/`。

## 5. 退出

沿用第一轮已验收的参数：`exitPolicy = {takeProfitNetPct:0.005, stopLossPct:0.03, timeExit:'T+1_CLOSE', stopRule:'T+1_OPEN_GAP_OR_INTRADAY'}`。

- T 日 09:30 已确认的 exit decision 检查过期持仓；SELL action 必须转 NEXT_OPEN SELL；HOLD 项按 daily-exit 引擎用当日 raw 日线评估。
- 成交受 T+1 可卖、停牌、涨跌停、participationRate 0.10、整手/资金约束。
- 同日买入不能卖；首日没有 exit decision、没有 SELL。

## 6. 验证与审计

- `verify-day` 保留第一轮所有对账/voucher/exit 断言，并新增：
  - 每个决策 item 1–10，100 的整数倍，总 plannedQty 100–1000；两日均为 10 只/1000 股；
  - 每天 BUY order/fill 总股数 ≤1000；首日 BUY ≥100、SELL=0、exit decisions=0；
  - 所有 PHASE3-18 决策必须 `source=MANUAL` 且 note 含 RuleRun/规则证据。
- **注意**：`GET /trade/account` 的 marketValue/totalEquity 使用数据库最新交易日（2026-12-30）的行情，不是模拟日估值。脚本只读它的 `cashAvailable` 用于预算；`verify_day` 另计算 `asOfCloseValuation`（本日 raw close × positions + cash）用于日报，不得用 late account.marketValue 作决策输入。
- 每次写入后 anchor 受影响月份、chain/verify、`/audit/run`、healthcheck。

## 7. 数据前提与限制

- 108 eligible 的 trade_instrument 原为0行/缺失；为使下单可执行，按 market_instrument 元数据补 108 行 STOCK 交易主数据（手续费/印花/过户/涨跌停等），total trade_instrument 304→412；未改旧 instrument/账户。
- 801103 只有当前成员 + 计入日期，非完整 2025-12-31 历史时点成员；有 survivor/前视偏差，报告须披露。
- `market_instrument.list_date/delist_date` 全空；退市/上市按2025/2026日线存在性。
- 全年1min不可得，5min已采集；5min未作为首版成交价。
- 当前首日只用 2025-12-31 top10；未运行后续日期。

## 8. 下一阶段

1. 逐日执行 2026-01-06～12-29，先小批测试（如 1/6 一天）确认首次 T+1 退出、review、T+1 释放/卖出无 bug 后再周批推进。
2. 全周期完成后运行反馈重建、因子再验证、EVAL v2/Brinson/TCA/human、最终审计与验收。
3. 不得修改本设计中的“只账户03、不补钱、不换账户、日总股数≤1000、不使用未来数据”。

## 9. 2026-12-30 首周执行及 daily-exit guard 补记

- 1-06 首次 `daily-exit` 因 guard 只允许 SIM-QTEST-01 被拒；已把 **SIM-QTEST-03** 加入 `QuantDailyExitService` 与 `DailyExitBackfillService` 允许集合（保留 SIM-QTEST-01 及 SIM-QTEST-01-IT-* 测试夹具；04/05 仍拒），并更新注释/测试/API文档。
- 1-06 重跑幂等补完：失败前5笔SELL/9笔BUY/1笔EXPIRED BUY未重复；5个HOLD项由 daily-exit 处理，末尾当日SELL 1000股。未改state伪装成功。
- 1-07～1-09 逐日 `run-day` + `verify-day` 均通过；state 2026-01-05～01-09 完成，**5/240**，lastCompletedTradeDate=2026-01-09。
- 1-09 收盘：现金71,596.24、持仓10只/1,000股/成本28,689.25、当日raw close市值30,073.00、权益 **101,669.24（首周+1.67%）**。
- 首周 BUY 45笔/4,500股/205,356.00元，SELL 35笔/3,500股/177,449.52元；80笔全部有POSTED凭证；7笔EXPIRED（涨跌停）；3条review已闭环，剩余1-07/1-08 NOT_CLOSED、1-09 review步骤后生成。
- 周终 anchor 202601后 chain valid（blockCount=22，recordCount=19227，mismatch/unanchored均为0），audit hit/open=0，health通过。
- 首周详情见[首周测试报告](../../test/phase3/PHASE3-18-IT-SERVICE-ANNUAL-LOOP-WEEK1-TEST-REPORT.md)。
