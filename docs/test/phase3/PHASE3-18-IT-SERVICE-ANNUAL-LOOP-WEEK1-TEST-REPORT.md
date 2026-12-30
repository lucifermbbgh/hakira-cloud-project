# PHASE3-18 第二轮 IT服务交易循环：首周 2026-01-05～01-09 测试报告

> **文档 ID：** DOC-PHASE3-18-IT-SERVICE-ANNUAL-LOOP-WEEK1  
> **版本：** v0.1 · 2026-12-30  
> **阶段：** PHASE3-18（第二轮 IT服务；唯一账户 SIM-QTEST-03）  
> **状态：** 🧪 首周 5/240 交易日完成；daily-exit guard 允许03已修复；后续逐日继续  
> **设计：** [执行设计](../../design/phase3/PHASE3-18-IT-SERVICES-SECOND-ROUND-EXECUTION-DESIGN.md) · [首日报告](PHASE3-18-IT-SERVICE-ANNUAL-LOOP-DAY1-TEST-REPORT.md)

## 0. 结论

1. 2026-01-05 首日后，**2026-01-06 daily-exit 的 SIM-QTEST-01-only guard 拒绝 SIM-QTEST-03**；已把 SIM-QTEST-03 加入允许集合（保留 SIM-QTEST-01 与 SIM-QTEST-01-IT-* 测试夹具，仍拒04/05），重新 build/deploy quant+trade，并安全补完1-6。
2. 1-6 重跑使用幂等步骤：已有 exit decision、5笔早盘SELL、9笔BUY成交和1笔EXPIRED BUY均未重复；随后5个 HOLD 项由 daily-exit 评估并执行（共5个新SELL），同日总计SELL 1000股。**未修改 state 伪装失败**。
3. 首周 5 个交易日 `run-day` + `verify-day` 均通过；state 仅有 1-05～1-09，lastCompletedTradeDate=2026-01-09，进度 **5/240**。
4. 首周结束 2026-01-09 当日 raw close 估值：现金71,596.24 + 持仓市值30,073.00 = **101,669.24**（较初始100,000 **+1.67%**）。
5. 首周共 BUY 45笔/4,500股，SELL 35笔/3,500股；订单87条中80 FILLED、7 EXPIRED（涨跌停导致）。80笔成交全部有POSTED凭证；reconcile diff全0。
6. 已review 3条（2025-12-31、2026-01-05、2026-01-06），净盈亏合计 +914.80；剩3条 CONFIRMED：1-07、1-08 NOT_CLOSED；1-09 决策在review步骤后生成。

## 1. Guard 修复与部署

- 修改 `QuantDailyExitService.evaluate`：允许 `SIM-QTEST-01`、`SIM-QTEST-03`、`SIM-QTEST-01-IT-*`；拒绝 `SIM-QTEST-04`/`05` 及旧账户，错误中明确原因。
- 修改 `DailyExitBackfillService.execute`：同一允许集合；注释由“03是废例”改为“03是重开的第二轮账户”。
- 更新 `QuantDailyExitServiceTest`：03 accepted，新增04/05 denied；新增 `DailyExitBackfillServiceGuardTest`（03进入下一校验，04/05被拒）。
- 单测：`mvn -q -Dmaven.repo.local=.m2repo -pl hakira-ledger-quant -Dtest=QuantDailyExitServiceTest test` → 6 tests / 0 fail；trade guard test 2 / 0 fail。
- package + legacy Docker builder（DOCKER_BUILDKIT=0）重建 quant/trade，force-recreate；API真实daily-exit已成功调用。

## 2. 2026-01-06 失败时的 partial state 与幂等补完

失败前（来自DB/state核对）：

- state: 1-05 completed；1-06 in_progress；lastCompletedTradeDate=2026-01-05。
- 1-06 已有 exit decision `EXD-2026123022093397476A4`（seed parent，CONFIRMED）。
- 已有1-06 SELL FILLED 5笔/500股、BUY FILLED 9笔/900股、BUY EXPIRED 1笔/100股（002195在1-6全天LIMIT_UP，open=close=8.58，无法成交）。
- 没有 `quant_daily_exit_run` 行、没有新 review、没有 1-06 的今日决策（daily_exit 在review/today前失败）。

修复后重跑 `run-day --date 2026-01-06` 结果：

- `unlock` 因当日已有fills而跳过，保护T+1；exit decisions 复用了既有记录；已有订单/成交没有重复创建。
- 新增 `quant_daily_exit_run` `DXR-20261230221256070F597`：5条可执行日线退出（1 TP、2 AMBIGUOUS_DAILY_BAR_CLOSE_TIME_EXIT、2 DAILY_CLOSE_TIME_EXIT）；5个早盘SELL项为 `SKIPPED_OPEN_ACTION_SELL`。
- 1-06 最终 SELL FILLED 10笔/1000股，BUY FILLED 9笔/900股、EXPIRED 1笔；无重复订单。
- review_ready：reviewed 1（种子2025-12-31）、notReady 1（2026-01-05 NOT_CLOSED）、error 0；1-06 收盘生成 Jan6 的 MANUAL 决策。
- verify-day 通过并生成 `asOfCloseValuation`。

## 3. 首周逐日结果

| 交易日 | BUY filled(qty) | SELL filled(qty) | 当日EXPIRED | new reviewed | 当日close权益 |
|---|---:|---:|---:|---:|---:|
| 2026-01-05 | 10 / 1000 | 0 / 0 | 0 | 0 | 100,270.69 |
| 2026-01-06 | 9 / 900 | 10 / 1000 | 1 BUY | 1 | 102,296.51 |
| 2026-01-07 | 9 / 900 | 9 / 900 | 1 BUY | 1 | 101,654.28 |
| 2026-01-08 | 8 / 800 | 8 / 800 | 2 BUY + 1 SELL | 0 | 100,616.38 |
| 2026-01-09 | 9 / 900 | 8 / 800 | 1 BUY + 1 SELL | 1 | 101,669.24 |

- 每日 max10个候选、单个100股、计划总股数1000（首周每天均为10个planned items），无超额。
- 首周合计 BUY 45笔/4,500股，金额205,356.00，费用229.51；SELL 35笔/3,500股，金额177,449.52，费用267.77。
- 订单合计87条：80 FILLED、7 EXPIRED。EXPIRED 均来自涨跌停不可成交（002195 1/6-1/8 LIMIT_UP、600271 1/8 LIMIT_UP、600589 1/9 LIMIT_UP等），不是重复或漏单。
- 每日planned `totalBudget` = min(100000, 当时 `cashAvailable`)；当日新买 qty 不超1000，至少100。

## 4. 退出/review 首周

- daily exit 已覆盖 action=HOLD 项，首周 outcomes：DAILY_TAKE_PROFIT 6次/600股、DAILY_STOP_LOSS 4次/400股、DAILY_CLOSE_TIME_EXIT 3次/300股、AMBIGUOUS_DAILY_BAR_CLOSE_TIME_EXIT 2次/200股、SKIPPED_OPEN_ACTION_SELL 22次/0股。
- 3条已闭环并review：
  - 2025-12-31：reviewDate 2026-01-06，netPnl 616.49，netReturn 1.92%
  - 2026-01-05：reviewDate 2026-01-07，netPnl 3,860.68，netReturn 8.07%
  - 2026-01-06：reviewDate 2026-01-09，netPnl -3,562.37，netReturn -6.88%
  - review net合计 +914.80。
- 剩余3条 CONFIRMED：1-07、1-08 NOT_CLOSED；1-09 是1-09 review步骤之后生成的今日决策，留待下一交易日。没有漏review。

## 5. 首周结束账户/对账/审计

- 1-09 asOfClose：现金71,596.24，持仓10只/1,000股，positionCost 28,689.25，当日close市值30,073.00，totalEquity **101,669.24**。
- trade/reconcile：diffCash=0，diffCost=0，diffPnl=0；account realizedPnl=285.49（账户口径）。
- fills 80，全部 POSTED vouchers：accountVoucherLinks=80，accountPostedVouchers=80，accountOutboxSent=80；vouchers全部已生成。
- 首周最后 verify-day 输出：`sizingAssertions.ok=true`；`reviewCoverage.newDecisionCount=6，newReviewedCount=3，otherReviewCount=0`。
- 周终 anchor 202601（含audit）成功；chain verify valid=true，blockCount=22，recordCount=19227，mismatchedVouchers=0，mismatchedPeriods=0，unanchoredVouchers=0，unanchoredAuditEvents=0。
- `/audit/run` hitCount=0，openCount=0；healthcheck全部通过。
- 旧 SIM-QTEST-01 未改：现金仍1,850,185.69，24只持仓；state仍只有 SIM-QTEST-03 的5日。

## 6. 仍未完成 / 限制

1. 仅5/240日，后续1-12～12-29未跑；feedback/因子验证/EVAL v2/Brinson/TCA/human/全年验收未做。
2. 5min 全年数据已回补，但首版执行仍是 daily NEXT_OPEN + daily-exit；不能声称精确到5分钟。
3. `trade/account` 的marketValue/latest价来自2026-12-30，非模拟日估值；verify_day 的 `asOfCloseValuation` 才是本日 close估值；执行决策只用了 `cashAvailable`。
4. 行业成员为当前801103+计入日期≤2025-12-31的研究代理，不是完整2025-12-31历史时点；幸存者/前视限制仍存在。
5. 1-06 002195 LIMIT_UP导致BUY EXPIRED(0成交)；1-08/1-09另有涨跌停 EXPIRED。未补钱/未换账户，按实际可成交执行。
6. 非正式年度审计；API sourceRefs限制未伪造。
