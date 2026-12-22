# PHASE2-10 委托管理（订单生命周期）— 设计文档

> **版本：** v1.0 · 2026-12-22
> **阶段：** PHASE2-10（交易域：委托 / 订单生命周期 / 按日撮合）
> **状态：** ✅ 开发/测试完成（待验收）
> **模块：** hakira-ledger-trade（TradeOrderService / TradeOrderController / TradeOrderMapper / OrderCreateRequest、TradeController 委托查询扩展）+ hakira-ledger-entry（ChainService 期间快照版本化）+ `file/phase29_order_management.sql`
> **关联：** [ARCHITECTURE](../ARCHITECTURE.md) §6.2 · [PHASE2-09 设计](PHASE2-09-PAPER-EXECUTION-DESIGN.md)

---

## 一、阶段背景与目标

PHASE2-09 打通了「策略信号 → 风控试算 → 成交入账 → 凭证 → 对账 → 存证」，但它是「策略直接提交成交」：Java 侧仍然只有 **成交记账**（`POST /trade/fills`），没有 **委托**——不能下单、不能撤单、不能查委托状态、没有限价单撮合。PHASE2-10 在 trade 域补齐委托管理层：

```text
POST /trade/orders（下单，可选风控试算）→ NEW
        ↓ POST /trade/orders/execute?tradeDate=…（按日撮合）
   市价单：执行日开盘价；限价单：low≤限价（买）/ high≥限价（卖）
        ↓ tradeBookingService.book()（复用 PHASE2-02/04 入账链路）
   成交 + 持仓/现金 + outbox → Kafka → entry 凭证
        ↓
   FILLED（成交）/ REJECTED（资金/持仓/风控不足）/ EXPIRED（DAY 未成交）/ CANCELLED（撤单）
```

## 二、范围

### 2.1 本期做

- `trade_order` 扩展列（幂等 ALTER）：`source`（FILL/MANUAL/STRATEGY）、`strategy`、`tif`（GTC/DAY）、`portfolio_id`、`created_by`、`updated_at`，索引 `(status, trade_date)`；既有 133 条成交入账生成的委托默认 `source=FILL, tif=GTC`；
- 新接口：`POST /trade/orders`（下单）、`GET /trade/orders/{orderId}`（详情含成交/凭证）、`POST /trade/orders/{orderId}/cancel`（撤单）、`POST /trade/orders/execute?tradeDate=&accountId=`（按日撮合）；
- `GET /trade/orders` 增加可选过滤 `accountId/status/code/side/source/fromDate/toDate`，返回新增字段；向后兼容（无参数时仍按日期倒序分页，total 133→140）；
- 委托状态机：NEW → FILLED / CANCELLED / REJECTED / EXPIRED；
- 风控：下单时传 `portfolioId` 则调用既有 `POST /trade/portfolio/{id}/risk/check`（不通过则拒绝创建）；执行时对带 portfolio 的委托再校验一次；不传 portfolio 的委托只做账户级校验（整手/资金/持仓）；
- 成交复用 `TradeBookingService.book()`：同一事务、`fillId="FILL-"+orderId`、`orderId` 不变（`insertOrder` INSERT IGNORE 不会覆盖手工委托行）；成交后更新 `filled_qty/status`；
- **期间快照版本化（入口修复）**：新凭证会让既有 `period@status` 快照的哈希变化 → verify 报 PERIOD_MISMATCH。`POST /chain/anchor {period}` 现在会对比最新快照，载荷变化时追加 `period@status#N` 快照（旧快照保留在历史记录中），`GET /chain/verify` 以最新快照为准；PHASE2-09 `finalize()` 也补齐对 PERIOD_MISMATCH 的处理。

### 2.2 本期不做

- 部分成交 / 撤单剩余量、改单、冰山单；一笔委托只整笔成交或整笔不成交；
- 盘中/分钟撮合（按日 EOD 批处理，读取 `market_daily_bar`）；
- T+1 可卖冻结（沿用 trade 记账层 `qty_available=qty_total` 的现状，API 不做当日回转禁令）；
- 真实券商接口；多账户分账（仍为单账套 SIM-001）；
- 前端页面 / 类型生成（由 Kimi 按通知 `npm run typegen` 后接入）；策略执行器 `run_paper.py` 仍直接走 fills+风控（未改为调用本委托 API）。

## 三、接口一览（新增，API-DOCUMENT v3.30）

| 方法 | 路径 | 说明 |
|------|------|------|
| POST | `/trade/orders` | 创建委托（body：accountId/code/side/qty/orderType/price/tif/portfolioId/strategy/tradeDate）→ 返回委托详情（status=NEW） |
| GET | `/trade/orders/{orderId}` | 委托详情 + `fills`（含 fillId/价格/费用/voucherNo/entryId） |
| POST | `/trade/orders/{orderId}/cancel` | 仅 NEW 可撤 → CANCELLED；非 NEW 返回 1000 |
| POST | `/trade/orders/execute?tradeDate=yyyy-MM-dd&accountId=SIM-001` | 对 `status=NEW 且 trade_date ≤ tradeDate` 的委托按该交易日行情撮合；返回 {scanned, filled[], rejected[], skipped[], expired[], 计数} |
| GET | `/trade/orders?accountId=&status=&code=&side=&source=&fromDate=&toDate=&page=&size=` | 委托流水（扩展过滤与字段：price/orderType/tif/source/strategy/portfolioId/createdBy/rejectReason/updatedAt） |

请求字段约束：`side`∈{BUY,SELL}；`qty>0` 且为 `trade_instrument.lot_size` 整数倍；`orderType`∈{MARKET（默认）,LIMIT}；LIMIT 必填正数 `price`（4 位）；`tif`∈{GTC（默认）,DAY}；`tradeDate` 默认今天，`market_calendar.is_open=0` 拒绝；`accountId` 默认 SIM-001；`portfolioId` 可空；`strategy` 非空则 `source=STRATEGY`，否则 `MANUAL`。

## 四、委托状态机与撮合规则

| 状态 | 含义 | 进入条件 |
|------|------|---------|
| NEW | 待撮合 | 下单成功 |
| FILLED | 已成交 | 撮合成交并 book() 成功；filled_qty=qty |
| CANCELLED | 已撤单 | 用户撤单（仅 NEW） |
| REJECTED | 已拒绝 | 撮合时资金不足 / 持仓不足 / 执行前风控未通过；写 reject_reason |
| EXPIRED | 已过期 | tif=DAY 且当日未成交（含限价未触达/停牌跳过） |
| （既有） | 成交入账生成的行 | source=FILL, status=FILLED（133 条） |

**撮合（EOD 批量，`POST /trade/orders/execute`）**：

| 类型 | 条件 | 成交价 |
|------|------|--------|
| MARKET | 有 `market_daily_bar` 且 trade_status=NORMAL | `open` |
| LIMIT BUY | `low ≤ price` | `min(open, price)` |
| LIMIT SELL | `high ≥ price` | `max(open, price)` |
| 无行情/非 NORMAL | 跳过（`skipped`）；DAY 随后批量 EXPIRED | — |
| 限价未触达 | 跳过（skipped）；DAY → EXPIRED；GTC 保留 NEW | — |

- 先查资金/持仓：BUY 需 `cash_total ≥ amount + 费用`；SELL 需 `qty_total ≥ qty`（`trade_position`）。不满足 → REJECTED（不调用 book）；
- 带 `portfolioId` 的委托在成交前再调用风控试算；未通过 → REJECTED；
- 费用按 `trade_instrument` 费率：`commission=max(amount×commission_rate, commission_min)`；SELL 计 `stamp_duty=amount×stamp_duty_rate`；`transfer_fee=amount×transfer_fee_rate`（ETF 均为 0）；金额/费用 2 位四舍五入；
- 成交：`FillEventRequest{fillId="FILL-"+orderId, orderId, accountId, code, side, price, qty, amount, commission, stampDuty, transferFee, tradeDate}` → `TradeBookingService.book(fill, X-User-Name)`（已含幂等/持仓/期间/事件/风控 onFill）；成功后 `updateOrderState(orderId, qty, FILLED, null)`；
- `execute` 为整批事务：单笔校验失败只置该委托状态并继续；book() 抛异常则整批回滚；
- 权限：沿用网关 `/trade/**` JWT；操作人 `X-User-Name` → created_by / voucher operator。

## 五、期间快照版本化（PHASE2-07 口径的补充）

**问题**：PHASE2-07 的期间记录 bizKey=`period@status` 且唯一。实测在 202612 新增 2 张凭证后，旧 `202612@OPEN` 快照的 `periodPayloadHash` 与当前期间汇总不再一致 → `/chain/verify` = `valid=false`（matchedPeriods 5 / mismatchedPeriods 1），`/chain/reconcile` FAIL。这是「期间状态会随新凭证变化」与「每期间只存一次快照」的固有矛盾。

**处理**：
- `POST /chain/anchor {period}`：若该期间尚无快照 → 与原先一致，bizKey=`period@status`；若最新快照的 `payload_hash` 与当前重算不同 → **追加** `period@status#2`（再变 `#3`…），旧快照与所在区块保持不变（不篡改历史）；载荷相同 → 不重复出块（仍返回「没有需要锚定的记录」）；
- `GET /chain/verify`：按 `period@status` 前缀取**最新**快照（`ORDER BY block_height DESC`）与当前载荷比较 → 一致计 matchedPeriods；无快照的期间仍进 unanchoredPeriods；issues 中 PERIOD_MISMATCH 的 bizKey 仍为 `period@status`；
- 变更文件：`ChainService`（anchor 期间草稿生成、verify 期间对比、新增 mapper 方法）；`ChainMapper.latestPeriodRecord` / `periodSnapshotCount`；
- 兼容性：既有 4 个历史快照（202601/02/03/202612@OPEN）bizKey 不变；新增 `202612@OPEN#2` 后 verify 全绿；API 路径/请求不变（语义补充已写入 API-DOCUMENT v3.30）；
- `trade-sim/run_paper.py finalize()`：原仅处理 unanchoredPeriods，现额外读 verify 的 issues，对 PERIOD_MISMATCH 的期间调用 anchor（追加 #N 快照）后重校验。

## 六、验收与结果（摘要）

- 迁移 `file/phase29_order_management.sql` 幂等应用到 dev、uat；已登记 db-init 与目录约定；
- 7 笔手工委托（5 笔主流程 + 2 笔边界校验）验证全生命周期：限价未触达（NEW→CANCELLED）、DAY 未成交（EXPIRED）、限价触达成交（FILLED @4.057，金额 405.70）、市价卖成交（FILLED @4.07，金额 407.00）、带 PF-PAPER 风控试算 allowed 下单再撤单（CANCELLED）；另有 1 笔周末日期被初版放行（因 market_calendar 只有开市日、无 is_open=0 行），已改为「日历无该日行亦视为非交易日」并实测拒绝；
- 字段校验实测：非整手 qty → 1000「数量必须是 100 的整数倍」；LIMIT 缺 price → 1000；非交易日 2026-12-13 → 1000（修复后）；
- 风控拒绝示例：BUY 510300 50000@4.0 + PF-PAPER → 1000 返回 4 条 violations（MAX_ORDER_AMOUNT/MAX_SINGLE_WEIGHT/MAX_TOTAL_POSITION/INSUFFICIENT_CASH），未落单；
- 成交后：trade_fill 133→135、journal_entry 134→136、trade_order 133→140（7 条 MANUAL：2 FILLED / 4 CANCELLED / 1 EXPIRED）；对账三项 diff 仍为 0（cash 184,245.23）;
- 存证：新增 2 凭证 2 审计 → block 8 MIXED(4)；期间快照追加 → block 9 PERIOD `202612@OPEN#2`；verify valid=true, block 9, record 296, matched 136/136、153/153、6/6；chain reconcile PASS；
- 单测/回归：`smoke_accounting.py` PASS、`doc-lint` 0/0、既有 `test_paper/test_signals/test_rules` 不变。

详见 [测试报告](../../test/phase2/PHASE2-10-ORDER-MANAGEMENT-TEST-REPORT.md)。

## 七、限制与后续

- 委托无部分成交/改单；DAY 委托在 execute 时统一过期；不处理盘中序列；
- 不传 portfolioId 的手工委托没有组合限额校验（仅资金/持仓）；建议前端默认带 PF-PAPER；
- T+1 可卖限制仍未在 Java 层强制（trade 层 qty_available 与 qty_total 同步；须靠下单时段约束/后续补 T+1 冻结）；
- 前端需重新 `npm run typegen` 并接入；`run_paper.py` 仍直接 fills（后续可改为「下单→execute」统一走委托 API）；
- 期间快照版本化只在 `anchor {period}` 时触发；如期间内新增凭证后未再调用 anchor，verify 仍会报 PERIOD_MISMATCH（需在日终 finalize 触发；已在 run_paper 中处理）。

## 八、变更记录

| 版本 | 日期 | 变更 |
|------|------|------|
| v1.0 | 2026-12-22 | 首版：委托 API（下单/撤单/详情/查询/按日撮合）、trade_order 扩展列、风控试算、期间快照版本化修复 |
