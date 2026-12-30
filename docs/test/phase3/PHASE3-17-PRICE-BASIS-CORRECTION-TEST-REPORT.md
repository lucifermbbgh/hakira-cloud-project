# PHASE3-17 价格口径与 SELL 漏单纠偏 — 测试报告

> **阶段：** PHASE3-17（2026 全年日线交易模拟 · 复核纠偏）
> **时间：** 2026-12-30
> **状态：** 🧪 SIM-QTEST-04 校正账户 2026-01-05～01-09 五日重新试跑通过；仅至 01-09，未进入 01-12
> **版本：** v0.1

## 1. 复核发现（2026-12-30）

原 2026-01-05～01-09 的 SIM-QTEST-03 试跑被判定为**无效废例**，发现两个阻断性缺陷：

1. **执行价格口径错配**
   - NEXT_OPEN 买入与 09:30 exit decision 使用未复权 raw 价；
   - QuantDailyExitService 的 daily-exit 却用 market_adjust_factor 后的 hfq 价。
   - 例：600332 2026-01-05 以 raw 25.74 买入，daily-exit 以 hfq 385.539 卖出 → 虚假利润。
   - 03 试跑因此出现数十万虚假已实现盈利（03 reconcile realizedPnl=393,886.00，仍原样保留为废例证据）。
2. **exit decision 的 SELL 未转委托**
   - 5日内 quant_exit_decision 有 28 个 action=SELL，但 NEXT_OPEN SELL 委托为 0；
   - run_day 只把 HOLD 项交 daily-exit，SELL 项仅被 daily-exit 标为 SKIPPED_OPEN_ACTION_SELL；
   - 持仓未能按开盘信号退出，导致状态失真。

## 2. 纠正决策

- **信号/指标仍用 HFQ**：_HFQ 指标与两条 HFQ 规则不改；
- **执行/退出/账务/估值改 raw**：09:30 exit decision、daily-exit 的阈值和成交、NEXT_OPEN 成交价、成本、现金、凭证统一使用 market_daily_bar 未复权 raw OHLC。
- **旧账户冻结**：SIM-QTEST-03 不改账、不删凭证、不改已有审计；作为废例保留，且 daily-exit 与回补的新守卫都拒绝03。
- **新账户**：SIM-QTEST-04 / 年度模拟-医药半导体-校正，initialCash=2,000,000，无持仓开始；旧03 annual-loop state/runs 移至 .runtime/phase317/annual-loop-SIM-QTEST-03-invalid/。
- **漏单修复**：exit decision action=SELL 必须转换成 NEXT_OPEN SELL 委托。
  - strategy=EXIT_POLICY；signalDate=上一交易日；tradeDate=当日；
  - decisionId=父 BUY 决策；qty=availableQty（fallback heldQty）；
  - 走 /trade/orders/execute，以当日 raw open 成交；
  - verify-day 对每个 SELL action 断言：有 SELL 订单、数量对平、终态为 FILLED 或 EXPIRED；否则抛错。

## 3. 修复内容

- QuantDailyExitService：读取 raw 日线 OHLC；detail.priceBasis=RAW_EXECUTION_PRICE，保存 rawOpen/rawHigh/rawLow/rawClose；只允许 SIM-QTEST-04，拒绝03废例。
- DailyExitBackfillService：同样守卫，只回补04（集成测试用 SIM-QTEST-04-IT-* 夹具）。
- scripts/phase317_annual_loop.py：ACCOUNT=SIM-QTEST-04；state schema v2；新增 exit_sell_orders 步骤（在 execute 前）；verify-day 增加 exitSellAssertions，缺/错/非终态直接失败。
- QuantDailyExitServiceTest：改 raw fixture（open10）；断言不调用 selectAdjustFactors；priceBasis=RAW_EXECUTION_PRICE；新增03拒绝测试。
- 旧03 annual-loop state/runs 已归档为无效；旧03 DB记录与 baseline 比对 unchanged=True，未作任何改动。

## 4. SIM-QTEST-04 五日试跑（2026-01-05～01-09）

- 新账户：SIM-QTEST-04；initialCash=2,000,000；portfolio PF-20261230155759547212。
- 2026-01-05 用 2025-12-31 HFQ 种子信号开盘执行；每天执行 unlock → exit decisions → SELL orders → 前日BUY orders → execute → daily-exit → 收盘生成下一日BUY decisions。
- 只跑到 01-09；01-12 及以后 0 个 decision/order。

### 4.1 每日成交（raw 价）

| 日期 | BUY笔数/股数/金额 | SELL笔数/股数/金额 |
|---|---:|---:|
| 2026-01-05 | 7 / 2,500 / 25,671.00 | 0 |
| 2026-01-06 | 7 / 2,200 / 26,341.00 | 7 / 2,500 / 25,741.29 |
| 2026-01-07 | 6 / 2,000 / 24,448.00 | 7 / 2,200 / 26,135.00 |
| 2026-01-08 | 5 / 600 / 18,647.00 | 6 / 2,000 / 24,214.04 |
| 2026-01-09 | 6 / 1,400 / 24,564.00 | 5 / 600 / 19,022.00 |
| **合计** | **31 / 8,700 / 119,671.00** | **25 / 7,300 / 95,112.33** |

- 委托：**59 笔**（FILLED 56、EXPIRED 3、CANCELLED 0、REJECTED 0）
  - BUY NEXT_OPEN：FILLED 31、EXPIRED 3
  - SELL NEXT_OPEN：FILLED 14
  - SELL DAILY_BF：FILLED 11
- BUY EXPIRED 3 笔：603127 100股、605358 100股、300244 200股（当日 NEXT_OPEN 未成交，按日终过期，非漏单）。
- SELL 漏单回归：5日 **SELL action 14 个 → NEXT_OPEN SELL 委托 14 笔、全部 FILLED；缺失0、数量不符0、非终态0**。
  - 1-06: 4/4；1-07: 2/2；1-08: 3/3；1-09: 5/5；1-05: 0/0。
- exit decisions 8 个、daily-exit runs 8 个；
  - 所有 run 的 priceBasis=RAW_EXECUTION_PRICE（8/8），HFQ priceBasis=0；
  - 可成交模拟明细 11 条，sim_fill_price 全在对应 raw 日线 low/high 内（0 条越界）；
  - 600332 1-06 DAILY_TAKE_PROFIT @25.9825，对应 raw low25.87/high25.99；不再是385.539。
- 所有成交均在 SIM-QTEST-04；1-05～1-09 其他账户新增委托/决策为 0（按 creation time 查询）。
- 旧 SIM-QTEST-03：account/reconcile 与停跑时 baseline 完全相等；新增 orders/decisions/exit decisions/daily runs 均为0。

### 4.2 账户/对账

- 5日末现金：**1,975,111.57**
- 期末 6 只持仓、1,400 股；持仓成本 24,566.12；qtyAvailable 均为0（1-09 新买入 T+1）
- 按 **2026-01-09 raw close** 估值：持仓市值 25,153.00；总权益 **2,000,264.57**；较初始 +264.57（+0.0132%）
- 已实现净盈亏 -322.31（realizedGross 7.45，累计费用 329.76）；浮动盈利 586.88
- trade/reconcile：diffCash=0、diffCost=0、diffPnl=0
- 说明：/trade/account 的 totalEquity 用当前最新日线（12-29）估值，非1-09收盘；上表以1-09 raw close 重新估值，不将该接口 latest 值当日期收益。

### 4.3 审计、健康、边界

- 04 开户后 anchor 202612/202601；五日结束后再次 anchor 202601：height=39，note VOUCHER=56, PERIOD=1；
  chain/verify valid=true，blockCount=39，mismatchedPeriods=0，unanchoredVouchers=0。
- 15:59 后运行默认 docker-healthcheck：全部通过（HEALTH=0）。
- 只跑 2026-01-05～01-09；state.lastCompletedTradeDate=2026-01-09；无 1-12 委托/决策（按 trade_date/decision_date >01-09 查询0）。
- 未做 review/feedback验证；反馈仍需后续正式闭合后再计算。
- SW21-SEMI 仍是静态当前研究池；本实验信号HFQ/执行raw，不是总回报口径，不声称覆盖现金分红/送转。

## 5. 是否可继续全量

**可以从 2026-01-12 按同一脚本继续；尚不宣称全年已验收。**

前置确认：
1. 04 五日 SELL action 无漏单、无价格错配、账实对平；
2. 03 已废例冻结，04 是唯一允许 daily-exit 的账户；
3. 12-30 日线仍未入库（全年最后一天需另等数据）；
4. 后续仍需覆盖 2026-01-12～12-30 的剩余交易日并滚动验证反馈，不自动跳过缺口。
