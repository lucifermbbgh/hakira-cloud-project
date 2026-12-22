# PHASE2-09 模拟盘执行闭环 — 详细设计

> **版本：** v1.0 · 2026-12-22
> **阶段：** PHASE2-09
> **状态：** ✅ 开发/测试完成（待验收）
> **上游：** [设计文档](../../design/phase2/PHASE2-09-PAPER-EXECUTION-DESIGN.md)

---

## 一、代码与数据文件

| 文件 | 内容 |
|------|------|
| `trade-sim/run_paper.py` | 执行闭环入口（backfill / daily）；HTTP 客户端 `PaperApi`；策略适配器 `PaperSim`；`execute_plan` / `execute_shadow`；`finalize`；输出 |
| `trade-sim/test_paper.py` | 3 组单测：组合详情→账户视图、计划→开盘成交/费用/T+1、ETF 费用 |
| `file/phase28_paper_portfolio.sql` | PF-PAPER 组合、10 只 ETF 目标权重（0.095×10）、限额（0.50/1.00/150000/−0.06/+0.20） |
| `scripts/paper-trade-daily.sh` | 每日闭环：行情增量采集 → `run_paper.py daily`（cron 示例在注释） |
| `docs/conventions/目录约定.md`、`scripts/db-init.sh` | 已登记 phase28 SQL |

## 二、CLI

```bash
cd trade-sim
python3 run_paper.py backfill --days 120                 # 历史窗口逐日执行（真实入账/对账/存证）
python3 run_paper.py backfill --days 120 --dry-run       # 本地影子账户；不写 Java/不上链
python3 run_paper.py daily                               # 每日运行（取最新有行情的交易日）
python3 run_paper.py daily --date 2026-12-22             # 指定交易日
python3 run_paper.py daily --strategy ma_cross --portfolio PF-PAPER
```

| 参数 | 默认 | 说明 |
|------|------|------|
| `mode`（位置参数） | daily | daily / backfill |
| `--strategy` | etf_momentum | etf_momentum / ma_cross / rsi_reversal |
| `--days` | 120 | backfill 交易日窗口 |
| `--date` | 最新有行情日 | daily 运行日 |
| `--codes` | 按策略 | 覆盖股票池 |
| `--benchmark` | 000300 | 基准 / 大盘过滤指数 |
| `--account` | SIM-001 | 交易账户（**单账套，复用**） |
| `--portfolio` | PF-PAPER | 组合（风控限额/成分） |
| `--trade-url` / `--entry-url` | http://localhost:9040 / :9020 | Java 服务地址 |
| `--operator` | paper-strategy | X-User-Name / 审计操作人 |
| `--out` | out-paper | 输出目录（相对 trade-sim/） |
| `--dry-run` | 关 | 影子账户执行（backfill 用）；不调 Java、不存证 |
| `--no-finalize` | 关 | 跳过结束对账/存证（调试） |
| 策略参数 | 同 PHASE2-08 | `--top-n` `--momentum-days` `--rebalance-days` `--ma-short` `--ma-long` `--rsi-n` `--buy-below` `--sell-above` `--stop-loss` `--take-profit` `--no-market-filter` |

## 三、数据结构与适配器

```python
class PaperPosition:  qty_total, qty_available, cost_price, cost_amount
class PaperAccount:   cash, positions{code: PaperPosition}, position(code)
class PaperSim:       bars, instruments, account, pending=[], orders=[]
                      new_order(code, side, qty, now, order_type="MARKET") -> 捕获到 orders, 返回 NEW 订单对象
```

- `account_from_detail(detail)`：把 `/trade/portfolio/PF-PAPER` 的 `items` + `otherPositions` 转为 `PaperPosition`；`cost_amount = costPrice × quantity`（2 位）；`qty_available` 取详情；
- `shadow_account_from_detail(detail, account_id)`：干跑时构造 `trade_sim.Account`（复用 `apply_buy/apply_sell/end_of_day`）；
- `PaperSim` 只提供策略所需的字段：`bars`（日线数组，策略只读 ≤day 的）、`instruments`（lot_size 等）、`account`、`pending`（空，计划在收盘提交前已全部执行）、`new_order`（捕获计划）；
- 数据加载：`load_market(args, data_codes)` — `data_codes = 策略 codes ∪ 当前 Java 持仓代码`（起点有 600000/510300，必须加载 600000 的日线才能卖出；否则会每日重复发出卖单）。

## 四、核心流程

### 4.1 backfill

```text
api = PaperApi(...), detail0 = api.portfolio()
data_codes = codes ∪ held_codes(detail0); instruments,daily,bench,all_dates = load_market(...)
days = all_dates[-days:]
strategy_fn, state = build_strategy(...)
plan = []
for day in days:
    if plan: execute_plan(api, plan, day, daily, instruments, results)   # 卖先买后
    detail = api.portfolio(); account = account_from_detail(detail)
    ps = PaperSim(daily, instruments, account)
    strategy_fn(ps, day, 14:55, prices=当日收盘价)
    plan = ps.orders              # 下一交易日开盘执行
    equity_rows.append(local_equity(account, daily, day))   # 按当日 close 估值
finalize(api)     # reconcile → anchor → 期间 → chain reconcile → verify
write_outputs(...)
```

`daily` 与其一致，区别：`state.json` 保存/恢复 `pending_orders` 与 `strategy_state{step,last_rebalance}`；同一 `last_run_date` 直接跳过；每次运行写 `runs/<date>.json`。

### 4.2 执行（`execute_plan`）

```text
ordered = [SELL...] + [BUY...]
for i, o in enumerate(ordered):
    bar = 当日 bar; 无 → SKIPPED_NO_BAR
    price = bar.open
    chk = api.risk_check(code, side, qty, price) → allowed? 否 → RISK_REJECTED + violations（跳过）
    amount = round(price×qty,2); commission=max(amount×0.00025,5); stamp=transfer=0 (FeeEngine)
    fillId = PAPER-{yyyyMMdd}-{i+1:04d}; orderId = PAPER-ORD-{yyyyMMdd}-{i+1:04d}
    resp = POST /trade/fills (X-User-Name: operator)
    resultCode != 0 → BOOK_FAILED；否则 ACCEPTED（duplicate 字段透传）
```

结果状态：`ACCEPTED` / `RISK_REJECTED` / `RISK_CHECK_ERROR` / `SKIPPED_NO_BAR` / `BOOK_ERROR` / `BOOK_FAILED`；dry-run：`FILLED` / `REJECTED`。

### 4.3 风控试算

- `POST /trade/portfolio/PF-PAPER/risk/check`：`{code, side, qty, price}` → `{allowed, violations[{ruleType, metricValue, limitValue, message}]}`；
- 限额：单票 50%、总仓位 100%、单笔 150,000、默认止损 −6% / 止盈 +20%（`portfolio_risk_limit`）；
- 回填时风控试算用**最新**收盘价估值（Java 组合详情用最新日线价）——历史日期的权重/止损评估会与当时价格存在偏差，属回填的已知限制；
- 下单前的风控拒绝不影响后续计划（`execute_plan` 继续下一笔）；
- `onFill` 事后告警（PHASE2-06）对同账户所有组合（PF-001 与 PF-PAPER）都会评估。

### 4.4 收尾 `finalize`

1. 每 2s `GET /trade/reconcile?accountId=SIM-001`，直到 `diffCash == diffCost == diffPnl == 0`（最长 90s，超时抛错）；
2. `POST /chain/anchor {includeAudit:true, limit:2000}` 循环；返回 `resultCode != 0` 且错误含「没有需要锚定」→ 结束；返回数据：height/blockHash/merkleRoot/anchorType/itemCount/voucherCount/auditCount/periodCount；
3. `GET /chain/verify` → `unanchoredPeriods`（如 `202606@OPEN`）→ 对每个 period `POST /chain/anchor {period}`，直到无未锚定期间；
4. `POST /chain/reconcile` → `runId/status/matchedVouchers/mismatchedVouchers/unanchoredVouchers`；
5. `GET /chain/verify` 摘要写入 `finalization.chain.verify`。

### 4.5 输出 schema

`backfill_summary.json`：`mode, strategy, label, dry_run, window{start,end,trading_days}, account_id, portfolio_id, initial_equity, final_equity, total_return, benchmark_total_return, max_drawdown, fills, buy_fills, sell_fills, risk_rejected, failed, finalization, last_decisions, decisions_total`；

`state.json`（daily）：`strategy, params, account_id, portfolio_id, last_run_date, strategy_state{step,last_rebalance}, pending_orders[], history[30]{date, executed, new_plan}`；

`fills.json`：执行结果数组；`equity.csv`：date,equity,cash,positions,benchmark_close；`decisions.csv`：date,event,detail(JSON)。

## 五、错误与幂等

- HTTP 非 2xx / 网络错误 → `ApiError` 上抛，运行中断；已入账的成交保留，重跑相同 `fillId` 返回 duplicate（需人工确认位置后继续，backfill 不提供自动断点续跑）；
- `state.json` 原子写（tmp + os.replace）；同日 daily 重跑直接跳过；
- 当日 plan 在 daily 中若执行失败，`state.pending_orders` 仍是旧计划（先执行再保存新 state）；
- 停牌/无 bar → SKIPPED_NO_BAR，计划作废；
- 风控拒绝 → 记录并继续；
- 回填后曾运行 `daily --date 2026-12-14`：无成交（risk_off），写入 state（step=1,last_rebalance=0），再跑被拒（幂等）。

## 六、测试计划

| 用例 | 方法 |
|------|------|
| 账户视图 | `test_account_from_detail`：items+otherPositions → 现金/持仓/成本 |
| 计划→成交 | `test_plan_and_shadow_execution`：4.20 开盘/1000 股/佣金 5 元 → 现金 95795；T+1 解锁 |
| 费用 | `test_fee_and_fill_id`：ETF 卖出 4200 → (5,0,0) |
| 干跑 | `backfill --dry-run`：15 笔与实盘一致，初始 199037.81 → 184253.93 |
| 实盘 | `backfill --days 120`：15 笔 ACCEPTED、0 风控拒绝；reconcile 0；链 7 区块 291 记录全匹配 |
| daily | 2026-12-14 首次运行：0 成交、存 state；再跑跳过；state 含 strategy_state |
| 回归 | `test_signals.py` 4/4、`test_rules.py` 9/9、`test_paper.py` 3/3、`smoke_accounting.py`、`doc-lint` |

## 七、扩展点

- 把 `PaperSim`/`execute_plan` 抽成通用执行器，接入新策略或 Java 委托 API；
- `state.json` 加入多策略各自状态与子账户；
- 多账户分账需为 1002/1101/6111 引入账户辅助维度（后续阶段）；
- `paper-trade-daily.sh` 部署 cron + 采集；数据补齐后即可每日运行。

## 八、变更记录

| 版本 | 日期 | 变更 |
|------|------|------|
| v1.0 | 2026-12-22 | 首版：CLI/适配器/执行/风控/收尾/状态与输出/测试计划 |