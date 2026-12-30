# PHASE3-17 日线退出引擎与 DAILY_BF 受控回补 — 测试报告

> ⚠ **2026-12-30 校正说明：** 本报告测试的是早期 HFQ 执行价版本；该口径已错误，被后续 raw 执行口径取代。当前 daily-exit 只用 raw 未复权日线，只用 SIM-QTEST-04；原 SIM-QTEST-03 为废例。请看 PHASE3-17-PRICE-BASIS-CORRECTION-TEST-REPORT。本文件保留为历史证据，不再作为当前验收依据。

> **阶段：** PHASE3-17（日线退出引擎与受控回补；241 日回补未开始）
> **时间：** 2026-12-30
> **提交范围：** phase56 / quant_daily_exit_* / DAILY_BF / 日线退出 API
> **状态：** 🧪 引擎、服务、预检、可逆真实记账开发自测通过（待用户验收）
> **版本：** v0.1

## 1. 本轮实现的检查项

- phase56：quant_daily_exit_run / quant_daily_exit_item / quant_daily_exit_execution。
- POST /quant/daily-exit/evaluate、GET /quant/daily-exit、GET /quant/daily-exit/{runId}
- POST /trade/daily-exit-backfill/execute、GET /trade/daily-exit-backfill/executions
- 新执行策略 DAILY_BF；DecisionPrecheckService 关联委托完整性枚举加入 DAILY_BF，NEXT_OPEN / INTRADAY_BF 旧语义不变。
- 日线退出只用 HFQ 日线 OHLC；不混 1 分钟，不写旧 3-12 指标、不写旧账户；evaluate 只接受 SIM-QTEST-03。

## 2. 测试与结果（2026-12-30）

### 2.1 Quant 单测

命令：

    mvn -q -Dmaven.repo.local=.m2repo -pl hakira-ledger-quant -Dtest=DailyExitEngineTest,QuantDailyExitServiceTest,DecisionPrecheckServiceTest test

结果：**Exit 0**

| 测试 | 结果 |
|---|---|
| DailyExitEngineTest | 18 / 18，0 failures |
| QuantDailyExitServiceTest | 4 / 4，0 failures |
| DecisionPrecheckServiceTest | 9 / 9，0 failures |

DailyExitEngineTest 覆盖：zero qty、no bar、invalid OHLC、no cost、not T+1 可卖、unsupported timeExit、跌停、suspend、零成交量、open gap 止盈/止损、仅触止盈、仅触止损、high&low 同触（AMBIGUOUS→收盘 timeExit）、无触发收盘 timeExit、量约束部分成交、T+1 部分可卖、limit up 可卖。

QuantDailyExitServiceTest 覆盖：HFQ 价进入评估并按 DAILY_TAKE_PROFIT 落模拟结果、exitDecisionId 幂等不重插、SELL 项 SKIPPED_OPEN_ACTION_SELL、SIM-QTEST-01 旧账户被拒绝。

DecisionPrecheckServiceTest 新增：关联委托 executionPolicy=DAILY_BF 不触发 LINK_INTEGRITY_ERROR，READY 正常保持。

### 2.2 日线回补真实记账 — 可逆事务 IT

仅在提供 PHASE317_IT_DB_URL 时执行（默认普通测试跳过）：

    PHASE317_IT_DB_URL='jdbc:mysql://localhost:3307/hakira_ledger_dev?...' \
      mvn -q -Dmaven.repo.local=.m2repo -pl hakira-ledger-trade -Dtest=DailyExitBackfillServiceIT test

结果：**Exit 0，1/1 通过**

测试在 @Transactional 持有一个临时账户/母公司决策/日线 run/持仓/父订单，调用真实 DailyExitBackfillService.execute，并断言：

- 正式 trade_order 写为 execution_policy=DAILY_BF、strategy=DAILY_EXIT、order_type=LIMIT；
- trade_fill 数量 100、持仓可用数量归零、账户现金变化；
- 写入 ORDER_FILLED trade_event_outbox（后续原 outbox→entry 凭证链）；
- quant_daily_exit_execution 有 fill_time_precision=DAY_APPROXIMATE 与 warnings；
- 重复 execute 返回 ALREADY_BOOKED、booked=0，不产生重复 order/fill。

测试后查询：DIT-% 临时账户/决策/run/execution/order/fill/position **全部 0 条**，事务回滚无残留。

### 2.3 服务已重建部署

- quant、trade 已用新代码构建并重建容器；GET /quant/daily-exit 返回 resultCode=0。
- 未启动 241 日回补，未创建 2026 决策/订单/凭证。
- 之前一次使用旧 12-18 exit decision 的 evaluate 冒烟暴露了 raw 成本与 HFQ 价混用风险；已删除该模拟 run，并加 SIM-QTEST-03-only 守卫与回归测试。未动任何交易账。

## 3. 已知限制 / 后续待集成

1. **全量 241 日未开始**：需要等 12-30 日线后按详细设计编排：解锁→09:30 exit decision→BUY/SELL NEXT_OPEN→HOLD 项 daily evaluate→confirm/execute→收盘后指标/规则。
2. **TCA 等评价层未改**：现有 TCA 政策分类只认 NEXT_OPEN / INTRADAY_BF；DAILY_BF 可能进入 UNCLASSIFIED_POLICY，需后续年度评价接入或单独改造（不在本轮范围）。
3. **日内阈值成交是日级别近似**：trade_time 统一 15:00，fill_time_precision=DAY_APPROXIMATE；只有开盘 gap 使用 09:30/SESSION_OPEN。不能宣称分钟级精确。
4. **只覆盖可成交的 6 类 outcome**；未成交的跌停/量不足等不落单；剩余持仓下一交易日重评。
5. **voucher 是异步链**：事务 IT 只能验证 ORDER_FILLED outbox 写入，不能在同一回滚事务中等待 entry 消费后的 voucher；正式部署后的重放链仍由既有 outbox 机制产生。
6. **账户 guard**：本轮 evaluate 只允许 SIM-QTEST-03；若未来需要别的 HFQ 账户，需显式改造而不是复用旧账户。
