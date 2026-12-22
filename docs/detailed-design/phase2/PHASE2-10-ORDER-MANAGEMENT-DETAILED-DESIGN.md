# PHASE2-10 委托管理 — 详细设计

> **版本：** v1.0 · 2026-12-22
> **阶段：** PHASE2-10
> **状态：** ✅ 开发/测试完成（待验收）
> **上游：** [设计文档](../../design/phase2/PHASE2-10-ORDER-MANAGEMENT-DESIGN.md)

---

## 一、代码与数据文件

| 文件 | 内容 |
|------|------|
| `hakira-ledger-trade/.../dto/order/OrderCreateRequest.java` | 创建委托请求 DTO（Swagger schema） |
| `hakira-ledger-trade/.../mapper/TradeOrderMapper.java` | 委托详情/分页/计数/新建/状态更新/待撮合查询/日线/标的/日历/成交明细查询 |
| `hakira-ledger-trade/.../service/TradeOrderService.java` | 下单、详情、撤单、按日撮合执行、校验/费用/风控重算 |
| `hakira-ledger-trade/.../controller/TradeOrderController.java` | `/trade/orders` 的 POST / `{orderId}` / `{orderId}/cancel` / `execute` |
| `hakira-ledger-trade/.../controller/TradeController.java` | `GET /trade/orders` 扩展 7 个可选过滤参数并委托 `TradeOrderService.list(...)`（原 `TradeBookingService.orders(page,size)` 不再被 controller 调用） |
| `hakira-ledger-entry/.../service/ChainService.java` | anchor 期间快照版本化；verify 取最新期间快照 |
| `hakira-ledger-entry/.../mapper/ChainMapper.java` | 新增 `latestPeriodRecord(baseBizKey)`、`periodSnapshotCount(baseBizKey)` |
| `file/phase29_order_management.sql` | trade_order 6 个扩展列 + 索引，幂等 ALTER 存储过程；已登记 db-init / 目录约定；dev + uat 已执行 |
| `trade-sim/run_paper.py` | `finalize()` 增加 PERIOD_MISMATCH → 对该期间调用 anchor（追加快照） |

## 二、DDL（file/phase29_order_management.sql）

```sql
-- trade_order 原列：order_id, account_id, code, side, order_type, price, qty, filled_qty,
--   status, reject_reason, trade_date, create_time
-- 新增：
source      varchar(16) NOT NULL DEFAULT 'FILL'    -- FILL 成交入账 / MANUAL 手工委托 / STRATEGY 策略委托
strategy    varchar(64) NULL
tif         varchar(8)  NOT NULL DEFAULT 'GTC'     -- GTC / DAY
portfolio_id varchar(32) NULL
created_by  varchar(64) NULL
updated_at  datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
INDEX idx_trade_order_status_date (status, trade_date)
```

幂等实现：临时存储过程 `phase29_add_col(col, ddl)` 查 `information_schema.columns` 后动态 `PREPARE/EXECUTE`；索引先查 `information_schema.statistics` 再决定是否 ALTER；脚本末尾 DROP PROCEDURE。重复执行无副作用（已验证）。

## 三、接口契约

### 3.1 POST /trade/orders（创建）

请求体（OrderCreateRequest）：

| 字段 | 类型 | 必填 | 说明 |
|------|------|------|------|
| accountId | string | 否 | 默认 SIM-001；必须存在 |
| portfolioId | string | 否 | 传入则创建前调用风控试算；不通过 → 1000 |
| code | string | 是 | 必须在 trade_instrument 且 tradable=1 |
| side | string | 是 | BUY / SELL |
| qty | int | 是 | >0 且为 lot_size 整数倍 |
| orderType | string | 否 | MARKET（默认）/ LIMIT |
| price | decimal | LIMIT 必填 | 正数，保留 4 位 |
| tif | string | 否 | GTC（默认）/ DAY |
| strategy | string | 否 | 非空 → source=STRATEGY；否则 MANUAL |
| tradeDate | string | 否 | yyyy-MM-dd，默认今天；market_calendar is_open=0 → 1000 |

成功响应 `data` = 委托详情（同 GET /trade/orders/{orderId}）。创建成功后代码：`orderId = "ORD-" + IdGeneratorUtil.getId()`（20 位秒级时间戳+随机 6 位；总 24 位）。

### 3.2 GET /trade/orders/{orderId}（详情）

`data`：`orderId, accountId, code, name, side, orderType, price, qty, filledQty, status, rejectReason, tradeDate, source, strategy, tif, portfolioId, createdBy, createTime, updatedAt, fills[]`；`fills[]` 每项：`fillId, orderId, accountId, code, side, price, qty, amount, costBasis, commission, stampDuty, transferFee, tradeDate, tradeTime, entryId, voucherNo`（凭证异步，刚成交时 voucherNo 可能为空）。

### 3.3 POST /trade/orders/{orderId}/cancel

- 仅 `status=NEW` 可撤：`filled_qty` 不变、status=CANCELLED、reject_reason=`已撤单（{operator}）`；
- 非 NEW → 1000 `仅待成交（NEW）委托可撤单，当前状态: X`；不存在 → 1000。

### 3.4 POST /trade/orders/execute?tradeDate=&accountId=

处理 `status=NEW 且 trade_date ≤ tradeDate`（可选 accountId 过滤）的委托，顺序按 order_id：

1. 读取 `market_daily_bar(code, tradeDate)`；无 → skipped「无行情（停牌或未采集）」；trade_status≠NORMAL → skipped；
2. 算成交价：MARKET→open；LIMIT BUY 且 low≤price→min(open,price)；LIMIT SELL 且 high≥price→max(open,price)；否则 skipped「限价未触达」；
3. 费用：amount=price×qty（2dp）；commission=max(amount×commission_rate, commission_min)（2dp）；stamp_duty（仅 SELL）=amount×stamp_duty_rate（2dp）；transfer_fee=amount×transfer_fee_rate（2dp）；
4. 资金/持仓：BUY 现金 < amount+fees → REJECTED（原因写 reject_reason）；SELL qty > qty_total → REJECTED；
5. portfolioId 非空 → `portfolioRiskService.check(portfolioId, {code, side, qty, price})`；allowed=false → REJECTED「执行前风控未通过: ...」；
6. `fillId = "FILL-" + orderId`；`FillEventRequest` → `tradeBookingService.book(fill, operator)`；成功 → `updateOrderState(orderId, qty, FILLED, null)`；
7. 循环结束后 `selectDayOrdersToExpire(tradeDate, accountId)` → `expireDayOrders(tradeDate, "当日有效未成交（DAY）")`。

返回：`{tradeDate, accountId, scanned, filled[], rejected[], skipped[], expired[], filledCount, rejectedCount, skippedCount, expiredCount}`。

> 事务：`@Transactional(rollbackFor=Exception.class)`；`book()` 使用 REQUIRED 加入当前事务；单笔业务校验失败通过直接 UPDATE 状态+continue 处理（不抛异常）；`book()` 异常则整批回滚。

### 3.5 GET /trade/orders（查询，扩展）

新增可选参数：`accountId, status, code, side, source, fromDate, toDate`（from/to 比较 trade_date）；`page`/`size` 保留（1 起始、1-200，默认 1/20）。额外返回列：`orderType, price, tif, source, strategy, portfolioId, createdBy, rejectReason, updatedAt`。默认排序 `trade_date DESC, create_time DESC, order_id DESC`。

## 四、期间快照版本化（ChainService / ChainMapper）

**根因**：`chain_record` 对 `(record_type, biz_key)` 唯一；PHASE2-07 的期间快照 bizKey=`period@status`。期间内新增凭证会改变 `periodSummary` → `periodPayloadHash` 变化 → verify 对比旧快照 → PERIOD_MISMATCH。

**改动**：

| 位置 | 改动 |
|------|------|
| `ChainMapper.latestPeriodRecord(String baseBizKey)` | `WHERE record_type='PERIOD' AND (biz_key=#{baseBizKey} OR biz_key LIKE CONCAT(#{baseBizKey},'#%')) ORDER BY block_height DESC, record_index DESC LIMIT 1` |
| `ChainMapper.periodSnapshotCount(String baseBizKey)` | 统计同前缀快照数，用于下一个序号 |
| `ChainService.anchor`（period 分支） | 没有快照 → bizKey=base（原行为）；有且 payload 不同 → `base#N`（N=count+1）的新草稿，summary「期间 … 快照#N，凭证 N 张」；相同 → 无草稿 |
| `ChainService.verify`（期间循环） | 用 `latestPeriodRecord(bizKey)`（bizKey 仍是 base）代替 `recordByBiz(TYPE_PERIOD, base)`；currentPayloadHash(base) 仍按 @ 前取期间重算 |
| `run_paper.finalize` | 轮询 verify：`unanchoredPeriods` + issues 中 `type=PERIOD_MISMATCH` 的 `bizKey` → 各自 `POST /chain/anchor {period}`，直到无待处理 |

**效果（dev 实测）**：2 张新凭证（202612）入链后 verify 报 matchedPeriods 5 / mismatchedPeriods 1（旧 202612@OPEN 快照）；调用 `anchor {period:"202612"}` → block 9 新增 1 条记录 bizKey `202612@OPEN#2`；verify valid=true，matchedPeriods 6；chain reconcile PASS。旧 block 1 的 202612@OPEN 快照与区块哈希保持不变。

## 五、错误与边界

- 请求体缺字段/非法值 → BizException 1000（message 中文）；
- `market_calendar` 无该日行或 is_open=0 → 1000 非交易日（实测 2026-12-13 被拒）；原版仅禁止显式 is_open=0（该表只有开市日行），已修复；
- LIMIT 价格未对齐 tick 不做强校验（按输入 4 位）；
- `tradeDate` 是最新交易日（ETF 日线到 2026-12-14；12-15 无 ETF 日线）→ 12-15 委托 execute 会 skipped；
- 手工委托 `GET /trade/orders` 响应里 MARKET 单的 `price` 键可能缺省（MyBatis Map 对 NULL 列不放入 map）；前端需要用 `?? null` 兜底（runtime 适配）；
- 初始 133 条既有 `FILL` 行在新列上的默认值：source=FILL, tif=GTC, strategy/portfolio_id/created_by 为空；
- 旧 `TradeBookingService.orders(page,size)` 方法保留（未删除），不再被 controller 使用。

## 六、测试计划

| 场景 | 期望 |
|------|------|
| POST /trade/orders 非法 qty/缺 price | 1000 校验错误 |
| 带 portfolioId 超大单 | 1000 + 4 条 violations，不落单 |
| LIMIT 未触达 GTC → execute | skipped，仍 NEW |
| 撤单 NEW → cancel | CANCELLED；再撤 → 1000 |
| LIMIT 未触达 DAY → execute | skipped + EXPIRED（reason 当日有效未成交） |
| LIMIT BUY low≤limit<open | 成交价=limit（4.057），金额 405.70，佣金 5，FILLED，fillId=FILL-ORD-… |
| MARKET SELL → execute | 成交价=open（4.07），金额 407.00，佣金 5，FILLED；凭证 PZ-20261214-002 |
| 带 portfolioId 的小单（allowed）→ cancel | 创建成功，撤单成功 |
| 既有 GET /trade/orders 无参数 | 仍分页；返回新字段；total 140 |
| 对账 / 存证 | 三项 diff=0；verify valid；chain reconcile PASS |

## 七、变更记录

| 版本 | 日期 | 变更 |
|------|------|------|
| v1.0 | 2026-12-22 | 首版：DDL / API 契约 / 撮合 / 快照版本化 / 测试计划 |