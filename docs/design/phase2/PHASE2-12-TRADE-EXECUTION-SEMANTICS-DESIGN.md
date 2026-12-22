# PHASE2-12 交易执行语义补全 — 设计文档

> **版本：** v1.0 · 2026-12-22
> **阶段：** PHASE2-12（交易域：T+1 可卖冻结 / 部分成交·改单 / 多账户分账）
> **状态：** 🟡 设计完成，待开发（设计先行；实现后补测试报告）
> **模块：** hakira-ledger-trade（TradeBookingService、TradeOrderService、TradeOrderController、TradeMapper、TradeOrderMapper）、hakira-ledger-entry（TradeEventBookingService、TradeEventConsumer、JournalEntryLineAux）、`file/phase30_trade_execution_semantics.sql`
> **关联：** [PHASE2-10 委托管理](PHASE2-10-ORDER-MANAGEMENT-DESIGN.md) · [PHASE2-09 模拟盘闭环](PHASE2-09-PAPER-EXECUTION-DESIGN.md) · [PHASE2-06 组合风控](PHASE2-06-PORTFOLIO-RISK-DESIGN.md)

---

## 一、背景与目标

PHASE2-10 的 Java 委托层有三个刻意简化的地方，它们是“能用”而不是“规范”的：

1. **T+1 没在 Java 侧生效**：`trade_position.qty_available` 的 insert/update SQL 始终写 `qty_available = qty_total`；T+1 只存在于 PHASE2-01 的 Python 模拟器里。通过 `/trade/orders` 或 `/trade/fills` 买入后可立即卖出。
2. **只有整笔成交**：`execute` 对每笔委托「全成或跳过」，既不能部分成交，也不能撤单剩余量、不能改价/改量。
3. **单账套单账户**：`trade_account` 只有 SIM-001；账簿 1002/1101/6111 没有交易账户辅助维度；`/trade/reconcile` 用「全账套合计」对比一个账户的现金/持仓。一旦出现第二个交易账户，对账必然失准；`/trade/account`、`/trade/positions` 还用了 `listPositions()` 全量（跨账户）查询。

本阶段补齐这三块，让交易域可以支撑**多账户 / 多策略模拟盘**与前端展示。

## 二、范围

### 2.1 本期做

- **T+1 可卖冻结**：`qty_available` 语义改为“当前可卖数量”；买入当日不增加可卖；卖出校验/扣减可用数量；日终解锁（交易日 15:05 自动 + 可手工调用的解锁接口）。
- **部分成交 / 撤单余量 / 改单**：新增状态 `PARTIALLY_FILLED`；按成交量参与率限制单日成交数量；剩余可继续撮合（GTC）或当日过期（DAY）；撤单可撤剩余量；新增改价/改量接口。
- **多账户 + 账簿账户维度**：新增 `TRADE_ACCOUNT` 辅助核算维度；所有交易凭证的分录带账户辅助维度；账户级对账（现金/持仓成本/已实现损益）；账户级持仓查询；`POST /trade/accounts` 开户（开户凭证 借 1002 / 贷 4001）与账户字典。
- **多策略**：以「一策略一交易账户」实现资金隔离（策略字段仍记在 `trade_order.strategy/portfolio_id` 上）；不新增后台调度器。

### 2.2 本期不做

- 资金在账户间划转；多币种；真实券商；融资融券；
- 策略运行结果的落库与查询 API（PHASE2-13）；
- 交易操作 RBAC、Grafana/Loki 监控告警（PHASE2-14）；分钟级策略/滑点模型（更后面）；
- 跨日订单的“改单留痕表”不做：改单只更新 order 当前值（更新 `updated_at`）；
- **历史凭证不改**：既有 136 张凭证（无 TRADE_ACCOUNT 辅助维度）按「默认 SIM-001」归属，避免触发链哈希重算。

## 三、T+1 可卖冻结设计

### 3.1 状态语义

| 字段 | 语义 |
|------|------|
| `trade_position.qty_total` | 持仓总量（可卖 + 当日买入未解锁） |
| `trade_position.qty_available` | **当前可卖数量**（T+1）；日终解锁后 = qty_total |
| `trade_position.qty_frozen` | 现存字段，本期不使用（留给“卖单冻结”） |

### 3.2 记账规则（TradeBookingService.book）

| 方向 | 校验 | qty_total | qty_available |
|------|------|-----------|---------------|
| BUY | 无新增 | `+qty` | **不变**（新建持仓写入 0） |
| SELL | 必须 `qty ≤ qty_available`（不足 → 1000「可用数量不足（T+1）: 可卖 X, 卖出 Y」） | `−qty` | `−qty` |

- 成本/费用/凭证逻辑不变（费用、1101 结转、6111 收益亏、1002 收付均沿用 PHASE2-02/04）。
- 现有 `trade_position` 全部为 0 数量（PHASE2-09 回填后已清仓），无需数据迁移；若存在旧行则默认 `qty_available = qty_total`（旧语义）。

### 3.3 解锁

- 新接口 `POST /trade/positions/unlock?tradeDate=yyyy-MM-dd&accountId=`（可选 accountId）：把所有 `qty_total > 0` 的行 `qty_available = qty_total`；幂等，返回 `{tradeDate, accountId, unlockedRows}`；不写凭证、不改余额。
- 自动：trade 服务内 `@Scheduled(cron = "0 5 15 * * MON-FRI", zone = "Asia/Shanghai")` 调同一逻辑（当日日期）；幂等。
- PHASE2-09 `run_paper.py`：在每天收盘策略决策后调用 unlock（backfill 循环与 daily 均加）；否则次日卖单会被 T+1 可用数量挡住。dry-run 仍由 Python `Account.end_of_day` 解锁。
- 手工委托：买入当日 `qty_available=0` → 当日 SELL 被 `TradeOrderService.execute` 的「可卖数量」预校验拒绝（现在它用 qty_total 检查，需改为 qty_available）；同一交易日连续 BUY→SELL（PHASE2-10 测试里那组）将不再允许——这是预期修正。
- 受影响的既有测试/验收：PHASE2-10 测试中的“同日買入再卖出 100 份”用例需改为隔日；其余 smoke 不改（当前全空仓）。

## 四、部分成交 / 撤单余量 / 改单

### 4.1 状态机（扩展）

```text
NEW ──(部分成交)──▶ PARTIALLY_FILLED ──(剩余全部成交)──▶ FILLED
 │                        │
 ├─(撤单)─▶ CANCELLED      ├─(撤单剩余)─▶ CANCELLED
 ├─(资金/持仓/风控不足)─▶ REJECTED
 └─(DAY 未成交/未成交完)─▶ EXPIRED   （filled_qty 保留）
```

### 4.2 撮合数量（`POST /trade/orders/execute`）

新增可选参数 `participationRate`（0<r≤1；默认 **0.10**，与 PHASE2-01 模拟器默认一致）：

```text
cap       = floor(bar.volume × participationRate / lot_size) × lot_size
remaining = qty − filled_qty
fillQty   = min(remaining, cap)        # cap=0 → skipped（不成交）
```

- 成交价规则不变（MARKET→open；LIMIT 买 low≤限价→min(open,limit)；LIMIT 卖 high≥限价→max(open,limit)）；
- fillQty > 0 → 校验资金/持仓（按 fillQty 对应的金额/费用）/ portfolioId 风控 → `book()` → `filled_qty += fillQty`、`filled_amount += amount`、`avg_fill_price` 更新；若 `filled_qty == qty` → FILLED，否则 → **PARTIALLY_FILLED**；
- 同一订单同日多次 execute（或跨日 GTC 续撮）继续用剩余量；每天的 cap 按当日 volume 重算（**按订单**计，不做跨订单共享的成交量上限——已知简化）；
- fillId：新成交 `FILL-{orderId}-{n}`（n = 该 order 已有 fill 数 + 1；长度 ≤ 40）；既有旧 fillId（`FILL-ORD-…` 无后缀）不改；
- DAY 委托：当日 `execute` 结束后仍为 NEW 或 PARTIALLY_FILLED → 统一 EXPIRED（filled_qty/filled_amount 保留）；GTC 保留可继续；
- 被风控/资金/持仓拒绝：状态 REJECTED（原逻辑）；对 PARTIALLY_FILLED 的剩余部分拒绝时保持 PARTIALLY_FILLED 并在 reject_reason 记原因（再次 execute 可重试；若 DAY 则当日末 EXPIRED）。

### 4.3 撤单余量

- `POST /trade/orders/{orderId}/cancel`：可撤状态从仅 NEW 扩展为 **NEW / PARTIALLY_FILLED**；置 CANCELLED，保留 `filled_qty / filled_amount`（已成交部分不撤）；
- 已 FILLED / CANCELLED / EXPIRED / REJECTED → 1000。

### 4.4 改单

`PATCH /trade/orders/{orderId}`，body `{price?: decimal, qty?: int}`（拒绝改 code/side/accountId）：

- 仅 NEW / PARTIALLY_FILLED 可改；FILLED/其他 → 1000；
- `price` 只有 LIMIT 可改（正数，4 位）；MARKET 改价 → 1000；
- `qty` 必须是 lot 倍数且 **> filled_qty**（小于已成交数量 → 1000）；改量即改剩余量；
- 改单后更新 `updated_at`；不改 created_by；不新建委托、不额外写审计（沿用日志/审计 service 可后续补）；
- 改量到等于 filled_qty 不做自动 FILLED（要求 > filled_qty，想结束请撤单）。

## 五、多账户与账簿账户辅助维度

### 5.1 辅助维度

- 新增维度 `TRADE_ACCOUNT`（`auxiliary_dimension`），名称「交易账户」；每个 `trade_account` 对应一个 `auxiliary_value`（`dimension_code=TRADE_ACCOUNT, value_code=account_id, value_name=account name`）。
- **交易凭证全部分录**（1101/1002/6111 每条 line）写入一条 `journal_entry_line_aux(line_id, "TRADE_ACCOUNT", accountId)`；entry 的记账服务从 ORDER_FILLED 事件取 `accountId`。
- 凭证哈希/链：现有 `ChainHasher.voucherPayloadHash` 已包含 aux 列表 → 新凭证按新含义参与链；**旧凭证保持无 aux，不重建**。
- 开户凭证：`ACCOUNT_OPENED` 事件（trade outbox → Kafka → entry）→ 借 1002「银行存款」/ 贷 4001「实收资本」，附 `TRADE_ACCOUNT=新账户`；摘要「账户 <id> 期初资金」。新增该事件类型与 entry 的消费分支（幂等键 eventId + accountId opener）。

### 5.2 账户级对账（替代全局口径）

- 新查询（TradeMapper）`subjectBalanceByAccount(subject, accountId)`：
  - 有 `TRADE_ACCOUNT=accountId` 辅助的分录；**以及**该分录没有 TRADE_ACCOUNT 辅助且 accountId = SIM-001（历史 136 张凭证 + 其它旧文件）；
  - 这样 SIM-001 的老口径仍对（diff 0），新账户只吃自己的维度分录。
- `positions(accountId)`：`trade_position WHERE account_id=?`；`accountSummary(accountId)`、`reconcileDetail(accountId)` 改用账户级持仓（修复原先 `listPositions()` 全量的问题）；`/trade/positions` 增加可选 `accountId`（缺省全量兼容）。
- `totalPositionCost(accountId)`、`realizedGross(accountId)`、`totalFee(accountId)` 均按 account_id 过滤；`reconcile(accountId)` 的现金/成本/损益三条差额改用上述账户级口径。
- `pnlDaily` 增加可选 accountId 过滤（缺省全量兼容）。

### 5.3 账户开户 API

- `POST /trade/accounts` body `{accountId, name, initialCash}`：校验 accountId 唯一、name 非空、initialCash > 0；插入 `trade_account`（initial_cash=cash_total=cash_available=initialCash）与 auxiliary_value；写 `ACCOUNT_OPENED` outbox 事件；返回账户 + 开户凭证（异步，可轮询 `reconcile`）。
- `accountId` 由请求给出（如 `SIM-STRAT-001`）；不允许与已有重复；
- 现有 `GET /trade/accounts` 保持（补上 initialCash/cashTotal 等字段若无）。
- 多策略：每个策略账户独立一套现金/持仓/凭证辅助维度；`/trade/orders.strategy` 保留策略标签；**不做**自动按策略切账户的调度。

### 5.4 兼容与迁移

- 迁移 `file/phase30_trade_execution_semantics.sql`（幂等）：
  - `trade_order` 增列 `filled_amount decimal(18,2) NOT NULL DEFAULT 0`、`avg_fill_price decimal(18,6) NULL`；
  - 插入 auxiliary_dimension `TRADE_ACCOUNT`；为已有 `trade_account` 写 auxiliary_value；
  - 不改历史凭证/不改历史无 aux 的记录；
- 现有 `trade_account` / `trade_position` 状态：当前 SIM-001 全空仓（qty 0），`qty_available` 语义切换无历史负担；
- 对既有接口：`GET /trade/account` 仍返回 accountId 对应账户（现改为只看该账户持仓，修 bug）；`GET /trade/positions` 默认全量不变；`POST /trade/orders/execute` 默认 10% 参与率是行为变化（旧测试的整笔成交需按新规则重验）；
- PHASE2-09 的 `run_paper.py`：backfill/daily 每天收盘后调用 unlock；该脚本的 risk_check 已经读 qtyAvailable。

## 六、接口/数据变更清单

| 类型 | 项 |
|------|----|
| 新增 | `POST /trade/accounts`（开户）；`POST /trade/positions/unlock`；`PATCH /trade/orders/{orderId}`（改单） |
| 扩展 | `POST /trade/orders/execute` 增加 `participationRate` 参数、支持部分成交；`POST /trade/orders/{orderId}/cancel` 支持 PARTIALLY_FILLED；`GET /trade/positions` 增加 accountId 过滤；`GET /trade/pnl/daily` 增加 accountId 过滤 |
| 数据 | trade_order +filled_amount/avg_fill_price；新状态 PARTIALLY_FILLED；aux dimension TRADE_ACCOUNT；trade_account 多行； |
| 事件 | 新增 ACCOUNT_OPENED（outbox→entry，生成开户凭证） |
| 行为变更 | T+1：BUY 当日不可卖（qty_available=0 至解锁）；execute 默认按 10% 成交量参与率限额； |
| 文档 | API-DOCUMENT v3.31、ARCHITECTURE、INDEX、PHASE2-10 设计的“本期不做”条目回填/引用 PHASE2-12 |

## 七、验收标准

- T+1：买入后同一天 SELL 被拒「可用数量不足（T+1）」；调用 unlock 后次日可卖；双账户对账仍 0；
- 部分成交：大单按 10% volume 部分成交 → PARTIALLY_FILLED → 次日 GTC 继续 → FILLED；DAY 未成交完 → EXPIRED；撤单余量 → CANCELLED（filled_qty 保留）；改单 price/qty 生效并可撮合；
- 多账户：`POST /trade/accounts` 开户（如 SIM-ACCT-02, 100,000）→ 开户凭证（1002/4001 + TRADE_ACCOUNT）→ 两个账户各有独立持仓、独立 reconcile 三项 diff=0；SIM-001 原对账仍 0；
- 存证：新凭证（带 aux）verify 全绿；旧凭证 hash 不变（链连续）；
- `smoke_accounting.py`、`doc-lint` 0/0、healthcheck 通过；
- 测试报告与实现同批交付。

## 八、风险与已知限制

- 改 qty_available 语义影响面：TradeMapper insert/update 签名、TradeOrderService 预校验、PortfolioService 的 qtyAvailable、PHASE2-09 run_paper；须全量回归；
- 逐账户的“无 TRADE_ACCOUNT 辅助 → 归 SIM-001”的兼容规则意味着 SIM-001 仍是账套默认户；其它模块生成的无维度凭证会算进 SIM-001（与现状一致）；将来若要严格隔离需给非交易凭证也加维度（后续）；
- 成交量参与率上限按订单计，无跨订单共享、无滑点；改单不写改单历史；
- 单账户/单策略的资金划转未做；开户凭证事件链需确认 Kafka 消费幂等与失败补偿（outbox relay 已有）；
- 分钟级/滑点/RBAC/监控不在本阶段。

## 九、变更记录

| 版本 | 日期 | 变更 |
|------|------|------|
| v1.0 | 2026-12-22 | 首版设计：T+1 可卖冻结（解锁）、部分成交/撤单余量/改单、TRADE_ACCOUNT 辅助维度与账户级对账、开户 API |