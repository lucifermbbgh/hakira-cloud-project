# PHASE2-09 模拟盘执行闭环 — 设计文档

> **版本：** v1.0 · 2026-12-22
> **阶段：** PHASE2-09（交易域：策略执行 → 风控试算 → 成交入账 → 凭证/对账 → 存证）
> **状态：** ✅ 开发/测试完成（待验收）
> **模块：** `trade-sim/run_paper.py`、`file/phase28_paper_portfolio.sql`、`scripts/paper-trade-daily.sh`（复用 PHASE2-01/02/04/06/07/08 的后端与模拟器）
> **关联：** [ARCHITECTURE](../ARCHITECTURE.md) §6.2 · [PHASE2-08 设计](PHASE2-08-SIGNAL-BACKTEST-DESIGN.md)

---

## 一、阶段目标

PHASE2-08 的策略只做到「本地回测」：能算信号、能模拟成交、能出绩效，但没有接到真实账簿。PHASE2-09 补齐**执行闭环**：

```text
交易日 T 收盘后：行情（≤T）→ 策略信号 → 下一交易日执行计划（pending）
交易日 T+1 开盘：先卖后买 → 逐笔风控试算（PF-PAPER）→ POST /trade/fills
        → trade 更新账户/持仓/成交 → outbox → Kafka → entry 幂等生成凭证
        → /trade/reconcile 三项差额=0 → /chain/anchor（新凭证+审计）→ 期间快照 → /chain/reconcile /verify
```

目标：用真实日线行情与真实 Java 账务服务，把一笔策略决策完整走到「成交—凭证—对账—存证」，而不是停在纸上回测。

## 二、范围

### 2.1 本期做

- `run_paper.py backfill`：**历史窗口逐日闭环**——对每个交易日：①执行上一交易日收盘生成的计划（开票价、风控试算、POST /trade/fills）；②从 Java 组合详情读回最新现金/持仓；③用 ≤ 当日的行情运行 PHASE2-08 策略，生成下一交易日计划；④记录当日权益/决策/成交；⑤窗口结束统一对账+存证。
- `run_paper.py daily`：**每日运行**——读取 `out-paper/state.json` 的上次计划与策略步进状态，在当日开盘执行 pending → 收盘生成新计划并保存；同一交易日重复运行被拒绝（幂等）；
- 组合风控：每笔成交提交前调用 `/trade/portfolio/PF-PAPER/risk/check`（单票/总仓位/单笔金额/现金/可卖数量）；未通过则记录并跳过该笔（不自动拆单）；
- 成交幂等：`fillId = PAPER-YYYYMMDD-NNNN`、`orderId = PAPER-ORD-YYYYMMDD-NNNN`；
- 收尾 `finalize()`：轮询 `/trade/reconcile?accountId=SIM-001` 至现金/成本/损益三项差额为 0 → `/chain/anchor`（新凭证+审计事件）→ 补齐新期间快照（202606、202607）→ `/chain/reconcile` → `/chain/verify`；
- 组合种子：新增 `PF-PAPER`（挂 SIM-001）供策略风控试算；`file/phase28_paper_portfolio.sql` 已登记 db-init 与目录约定；
- 每日脚本 `scripts/paper-trade-daily.sh`：行情增量采集 → `run_paper.py daily`（带 cron 示例）；
- 单测 `test_paper.py` 3 组（组合详情→账户视图、计划→开盘成交/费用/T+1、费用口径）。

### 2.2 本期不做（留后续）

- Java 侧「委托/订单 API」（人工下单、撤单、挂单状态、资金冻结）——策略闭环用「计划(pending_orders) + 成交入账」即可；前端的交易操作页待该 API 立项；
- 多账户/多策略分账（账簿 1002/1101/6111 未按账户维度核算；本期沿用唯一交易账户 SIM-001，PF-PAPER 只是该账户下的风控组合）；
- 滑点/冲击模型、分钟级执行、实盘；
- 定时任务安装与 2026-12-16 之后的行情补齐（脚本已有，需在运行环境配置 cron/手工触发；行情最新 2026-12-15，ETF 日线 12-14）。

## 三、总体设计与组件

| 组件 | 作用 |
|------|------|
| `trade-sim/run_paper.py` | 执行引擎：读行情/账户 → 策略适配器 → 计划 → 风控试算 → 成交入账 → 对账/存证 → 输出 |
| `trade-sim/strategies.py` / `indicators.py` | 复用 PHASE2-08 策略与指标（不另起规则） |
| `trade-sim/market_data.py` | 读 `/market/bars/daily`、`/market/index/bars`、`/market/instruments` |
| Java trade（9040） | `/trade/portfolio/PF-PAPER`、`.../risk/check`、`POST /trade/fills`、`/trade/reconcile` |
| Java entry（9020） | `/chain/anchor`、`/chain/reconcile`、`/chain/verify`（消费 ORDER_FILLED → 凭证） |
| `file/phase28_paper_portfolio.sql` | PF-PAPER 组合 + 10 只 ETF 目标权重 + 限额（幂等 INSERT IGNORE） |
| `scripts/paper-trade-daily.sh` | 每日闭环入口（采集→daily→日志；可 SKIP_COLLECT=1） |

### 3.1 账户与组合（重要口径）

- 账簿为**单账套**：`journal_entry` / `journal_entry_line` 的 1002/1101/6111 未按交易账户设辅助维度，`/trade/reconcile` 也是全账套口径。因此**模拟盘复用现有交易账户 SIM-001**（不再新建 trade_account，避免全局对账失去口径）；
- 新增 `PF-PAPER` 组合挂在 SIM-001：10 只 ETF 目标权重各 0.095（合计 0.95）；限额 `maxSingleWeight=0.50, maxTotalPosition=1.00, maxOrderAmount=150000, defaultStopLossPct=−0.06, defaultTakeProfitPct=0.20`；
- `PF-001`（PHASE2-06 种子）保持不变；因同一账户有两个组合，`onFill` 会同时对 PF-001 与 PF-PAPER 评估，可能产生额外告警；
- 起点账户有历史持仓（600000 1,000 股、510300 1,000 份）与现金 184,786.81：策略首个调仓日（2026-06-22）的自然处理是卖出不在 ETF 股票池的 600000 与未被选中的 510300（因此比纯回测多 2 笔卖出、金额略有差异）。

### 3.2 执行时序与规则

| 步骤 | 规则 |
|------|------|
| 决策 | 交易日 T 收盘后，使用 `trade_date ≤ T` 的日线/指数运行 PHASE2-08 策略；`t` 日状态来自 Java 组合详情（cash、持仓数量、可用数量、成本价）；
| 计划 | 策略的 `new_order()` 被 `PaperSim` 捕获为 `pending_orders`；不做撮合；
| 执行 | 下一交易日 T+1：卖单在前、买单在后；成交价 = T+1 日开盘价（`market_daily_bar.open`）；无当日行情（停牌）→ SKIPPED_NO_BAR；
| 风控 | 每笔先 `POST /trade/portfolio/PF-PAPER/risk/check {code,side,qty,price}`；`allowed=false` → RISK_REJECTED（记录 violations）并跳过；
| 入账 | `POST /trade/fills`（Header `X-User-Name: paper-strategy`）：fillId/orderId/accountId/code/side/price/qty/amount/commission/stampDuty/transferFee/tradeDate；trade 同步更新现金/持仓/订单/成交并写 outbox；
| 凭证 | trade outbox → Kafka → entry 幂等消费 → 生成 1101/1002/6111 凭证（PHASE2-02/04 既有链路）；
| 费用 | 复用 `trade_sim.FeeEngine`：ETF 佣金=max(amount×0.00025, 5 元)、印花税 0、过户费 0；
| 幂等 | fillId 按「日期+当日序号」确定性生成；重复提交由 trade `trade_fill` 主键/幂等返回 duplicate；daily 用 state.last_run_date 拒绝同日重跑；
| T+1 | Java trade 记账层把 `qty_available=qty_total`（不做冻结）；本闭环以「T 收盘决策 → T+1 开盘成交」保证无当日回转；回测里的 T+1 规则仍由 PHASE2-01 Simulator 保证；
| 收尾 | `finalize()`：轮询 reconcile（≤90s）直到 diffCash/diffCost/diffPnl 全为 0 → anchor → period anchors → chain reconcile → verify → 返回证据；
| 失败 | 风控/入账失败记录在 decisions.csv / fills.json，不中断后续计划（策略继续按 Java 实际账户状态决策）；HTTP 异常向上抛出（可重跑，fillId 幂等）。

### 3.3 状态文件和输出

- `out-paper/state.json`（daily）：`strategy/params/account_id/portfolio_id/last_run_date/strategy_state{step,last_rebalance}/pending_orders/history`；`strategy_state` 用于恢复 momentum 的调仓节奏（否则每天重置 step 会变成每日调仓）；
- `out-paper/backfill_summary.json`：窗口、初始/期末权益、收益、基准、最大回撤、成交数量、风控拒绝数、finalization（reconcile + chain）；
- `out-paper/fills.json`：全部执行结果（含风控拒绝/SKIP/失败与 ACCEPTED 明细）；
- `out-paper/decisions.csv`：date/event/detail（rebalance_signal、orders、exit、buy/sell 策略决策 + execution 执行结果）；
- `out-paper/equity.csv`：date/equity/cash/positions/benchmark_close（本地按当日收盘价估值，不用 Java portfolio 的 latest 价，保证历史窗口估值正确）；
- `out-paper/runs/<date>.json`（daily）：当日执行结果 + 新计划 + 权益 + 收尾证据；
- `out-paper*/` 已 gitignore。

## 四、本期实测（2026-12-22，dev）

| 指标 | 值 |
|------|------|
| 窗口 | 2026-06-22 ~ 2026-12-14（120 交易日），策略 etf_momentum（PHASE2-08 默认参数） |
| 初始权益 → 期末权益 | 199,037.81 → 184,253.93（本地收盘估值） |
| 收益 / 基准（000300） | −7.43% / −20.98% |
| 最大回撤 | −8.26% |
| 成交 | 15 笔（卖 9 / 买 6），风控拒绝 0，失败 0，费用合计 195.12 |
| 账实核对 | 现金 184,253.93 = 1002 账簿；持仓成本 0 = 1101；已实现 −15,746.07 = 6111；三项 diff = 0 |
| 凭证 | 新增 15 张 → journal_entry 119→134；trade_fill 118→133；trade_voucher_link 133 |
| 存证 | 区块 4→7（height5 MIXED 30=15 凭证+15 审计；height6 PERIOD 202606；height7 PERIOD 202607）；记录 259→291；verify 134/134、151/151、6/6 全匹配；链上对账 CR-20261222174905970022 PASS |
| 日常模式 | `daily` 在 2026-12-14 运行：执行 0 笔（risk_off，无新计划），state 写入；同日重跑被拒绝 |

详见 [测试报告](../../test/phase2/PHASE2-09-PAPER-EXECUTION-TEST-REPORT.md)。

## 五、限制与后续

- 回填使用最新（12-14）收盘价做 Java onFill 风控评估，会产生 11 条「回填伪影」告警（10 STOP_LOSS + 1 MAX_TOTAL_POSITION）；这些不是当时交易日的真实告警；
- `onFill` 同时对 PF-001（0.90 上限）与 PF-PAPER 评估，PF-001 的 0.9 上限在策略满仓 0.95 时触发 1 条告警（属正常监控，不代表策略被拒）；
- 风控试算按最新收盘价估值，回填历史日期时与当时价格有偏差；当期后只做 `daily` 时无此问题；
- 多账户/多策略分账、Java 委托 API、前端、cron 安装与 12-16 之后行情补齐留后续。

## 六、验收标准

- [x] backfill 120 日闭环跑通（策略→风控试算→POST /trade/fills→凭证→对账→存证）；
- [x] 对账三项 diff=0；新增 15 张凭证与 15 笔成交、链上 134 凭证/151 审计/6 期间全匹配；
- [x] daily 模式可运行、同日幂等、state 保存；
- [x] 单测 3/3；`doc-lint` 0/0；`smoke_accounting.py` 通过；
- [x] SQL 种子已登记 db-init 与目录约定，dev/uat 已执行；
- [ ] （待用户确认）安装 cron 并补齐 12-16 之后行情后开始每日运行。

## 七、变更记录

| 版本 | 日期 | 变更 |
|------|------|------|
| v1.0 | 2026-12-22 | 首版：模拟盘执行闭环（backfill + daily + 风控试算 + 入账/对账/存证），PF-PAPER 组合，120 日实测 15 笔 |