# PHASE2-12 交易执行语义补全 — 详细设计

> **版本：** v1.0 · 2026-12-22
> **阶段：** PHASE2-12
> **状态：** ✅ 开发/测试完成（待验收）
> **上游：** [设计文档](../../design/phase2/PHASE2-12-TRADE-EXECUTION-SEMANTICS-DESIGN.md)

---

## 一、代码改动面（预计）

| 文件 | 改动 |
|------|------|
| `file/phase30_trade_execution_semantics.sql` | 新迁移（幂等）：`trade_order` + `filled_amount`/`avg_fill_price`；`auxiliary_dimension` + `TRADE_ACCOUNT`；`auxiliary_value` 已有账户；`db-init.sh`、目录约定登记 |
| `TradeBookingService.book` | BUY：`qty_available` 不变；SELL：先校验 `qty ≤ qty_available`，再扣减；`updatePosition` 需传 `available`（原来传 qty）；`insertPosition` 新仓 `qty_available=0`；`selectPosition` 增查 `qty_available` |
| `TradeBookingService` | 新增 `unlock(tradeDate, accountId)`：`UPDATE trade_position SET qty_available=qty_total WHERE qty_total>0 [AND account_id=…]`；`@Scheduled(cron="0 5 15 * * MON-FRI", zone="Asia/Shanghai")` 自动 unlock 当日；`accountSummary`/`positions`/`reconcile*` 用账户级查询 |
| `TradeMapper` | `updatePosition(accountId, code, qty, available, cost, costPrice)` 签名加 available；`insertPosition` SQL `qty_available=0`；`selectPosition` 加 `qty_available`；新增 `listPositionsByAccount`、`subjectBalanceByAccount(subject,accountId)`、`totalPositionCostByAccount`、`realizedGrossByAccount`、`totalFeeByAccount`、`insertAccount`、`unlockAll(accountId)`、`pnlDaily` 可选 accountId |
| `TradeOrderService.execute` | 计算 cap（volume×participationRate/手）；按剩余量 `fillQty=min(remaining,cap)`；fillId `FILL-{orderId}-{n}`；部分成交 STATE PARTIALLY_FILLED；累计 `filled_amount`、`avg_fill_price`；DAY 收盘后 PARTIALLY_FILLED→EXPIRED；参数 `participationRate` 默认 0.10 |
| `TradeOrderService.cancel` | 允许 NEW **与 PARTIALLY_FILLED**；保留 filled_qty/filled_amount |
| `TradeOrderService.amend` | 新增；校验价格/数量/状态；直接更新 order price/qty/updated_at |
| `TradeOrderController` | 新 `PATCH /trade/orders/{orderId}`；`execute` 加 `participationRate` 参数说明 |
| `TradeOrderMapper` | update 时写 `filled_amount/avg_fill_price`；查询列表加两字段；新增 amend SQL |
| `TradeEventBookingService.book` | 用事件 data.accountId，在所有 journal_entry_line 插入后，为每行写 `journal_entry_line_aux`(TRADE_ACCOUNT, accountId)；新增 `bookAccountOpened(data)` |
| `TradeEventConsumer` | 支持 `ACCOUNT_OPENED` 事件 → 调用开户记账（幂等键 eventId/accountId） |
| `TradeAccountService`（新） + `TradeAccountController`（或放 TradeController） | `POST /trade/accounts` 开户：校验→insert trade_account→auxiliary_value→outbox ACCOUNT_OPENED |
| `TradeMapper`/`JournalEntryLineMapper` | 获取 line_id（若 mapper 不回填 lineId，则 `select line_id by entryId+line_no`）再插 aux |
| `trade-sim/run_paper.py` | 每日（backfill + daily）策略决策之后调用 `POST /trade/positions/unlock`（dry-run 沿用 Account.end_of_day） |

## 二、DDL 草案（file/phase30_trade_execution_semantics.sql）

```sql
-- 幂等：存储过程查 information_schema 后动态 ALTER（同 phase29）
ALTER TABLE trade_order ADD COLUMN filled_amount decimal(18,2) NOT NULL DEFAULT 0.00;
ALTER TABLE trade_order ADD COLUMN avg_fill_price decimal(18,6) NULL;

INSERT IGNORE INTO auxiliary_dimension(dimension_code, dimension_name, status)
VALUES ('TRADE_ACCOUNT', '交易账户', 'ACTIVE');
INSERT IGNORE INTO auxiliary_value(dimension_code, value_code, value_name, status)
SELECT 'TRADE_ACCOUNT', account_id, name, 'ACTIVE' FROM trade_account;
```

- 既有 `auxiliary_dimension` 无 `TRADE_ACCOUNT`（现 6 维：CASH_FLOW/COST_ITEM/CUSTOMER/DEPT/PROJECT/SUPPLIER）；新维度不改动任何旧值；
- `trade_account` 现有列已含 initial_cash/cash_total/cash_available/frozen_cash/version，无需改表。

## 三、T+1 详细流程

```text
book(BUY):  newQty=posQty+qty; newAvail=posAvail（新仓 0）; newCost=…
book(SELL): if qty > pos.available → BizException(1000, 可用数量不足（T+1）…)
            newQty=posQty−qty; newAvail=posAvail−qty; costBasis=…

unlock(tradeDate, accountId?):
  UPDATE trade_position SET qty_available=qty_total WHERE qty_total>0 [AND account_id=?]
  返回 {tradeDate, accountId, unlockedRows}
  @Scheduled 0 5 15 * * MON-FRI Asia/Shanghai → unlock(today, null)

run_paper 日循环（非 dry-run）:
  开盘执行 → 读组合详情 → 收盘策略 → POST /trade/positions/unlock {tradeDate=当日} → 保存计划
```

- `TradeOrderService.execute` 的 SELL 预校验必须从 `qty_total` 改为 `qty_available`；否则 book 也会拒，但报错信息不一致；
- `PortfolioService` 的 `qtyAvailable` 读取自 `PortfolioMapper` 的 `qty_available` → 自动反映新语义，无需改 SQL；
- 冒烟/验收脚本：原 PHASE2-10 的「同日买入 100→卖出 100」用例要改到隔日；
- 边界：新买 qty_available=0 的持仓仍计入 total；unlock 幂等；若用户在 15:05 前下 SELL，一律不够。

## 四、部分成交与改单详细流程

```text
execute(tradeDate, accountId?, participationRate=0.10):
  for o in selectOpenOrders(tradeDate, accountId):        # 现在还含 PARTIALLY_FILLED 的 GTC?
    # selectOpenOrders 需包含 status IN (NEW, PARTIALLY_FILLED)
    bar = selectDailyBar(code, tradeDate); 若不存在/非NORMAL → skipped
    fillPrice = 规则价；未触达 → skipped
    remaining = qty − filled_qty
    cap = floor(bar.volume × participationRate / lot) × lot
    fillQty = min(remaining, cap); 若 0 → skipped
    amount = fillPrice × fillQty；费用按 fillQty 重算
    资金/持仓（可用）/ portfolio风险校验（qty=fillQty）
    fillId = "FILL-" + orderId + "-" + (existingFillCount+1)
    book(fill) → update order: filled_qty+=fillQty, filled_amount+=amount, avg_fill_price=…,
                 status = filled_qty==qty ? FILLED : PARTIALLY_FILLED
  收尾：tif=DAY 且 (NEW|PARTIALLY_FILLED) → EXPIRED;
        （GTC 的 PARTIALLY_FILLED 留待下一次 execute）
```

- 查询「可撮合订单」的 `selectOpenOrders` 条件：`status IN ('NEW','PARTIALLY_FILLED') AND trade_date <= #{tradeDate}`；
- 每个 fill 仍照旧调用 `TradeBookingService.book()`（带参与率后 cash/pos 校验同样执行）；
- 同一天内若同一订单执行后剩余 cap 仍在（本次按量一次），不再同日重试；
- `cancel`: `NEW` / `PARTIALLY_FILLED` → `CANCELLED`；`reject_reason` 写「已撤单（operator），剩余 X」；
- `PATCH /trade/orders/{orderId}` body：`{"price":4.01,"qty":200}` → 修改后返回 detail；
- 显式的改单接口校验：order 存在；status IN (NEW, PARTIALLY_FILLED)；price 仅 LIMIT 且 >0；qty % lot==0 且 qty>filled_qty；body 至少一个字段。

## 五、账户维度与对账 SQL 草案

```sql
-- 账户级科目余额（accountId = SIM-001 兼容无维度旧分录）
SELECT COALESCE(SUM(l.debit_amount − l.credit_amount),0)
FROM journal_entry_line l
WHERE l.subject_code = #{subject}
  AND (EXISTS (SELECT 1 FROM journal_entry_line_aux a WHERE a.line_id=l.line_id
               AND a.dimension_code='TRADE_ACCOUNT' AND a.value_code=#{accountId})
       OR (#{accountId} = 'SIM-001' AND NOT EXISTS (SELECT 1 FROM journal_entry_line_aux a
               WHERE a.line_id=l.line_id AND a.dimension_code='TRADE_ACCOUNT')))
```

```sql
SELECT COALESCE(SUM(cost_amount),0) FROM trade_position WHERE account_id=#{accountId}
SELECT COALESCE(SUM(amount−cost_basis),0) FROM trade_fill WHERE side='SELL' AND account_id=#{accountId}
SELECT COALESCE(SUM(commission+stamp_duty+transfer_fee),0) FROM trade_fill WHERE account_id=#{accountId}
```

- `reconcileDetail` 的逐标的 ledgerByCode 也要按同上 account 条件重写；
- 迁移后对 SIM-001 必须保持 diffCash/diffCost/diffPnl = 0（旧无维度分录 masih 归 SIM-001）；
- 新账户：所有其交易凭证带 TRADE_ACCOUNT=新账户，且开户凭证同样带；对账应 0。

### 开户（ACCOUNT_OPENED）

- `POST /trade/accounts`：账号 admin 校验（沿用网关 JWT，操作人 X-User-Name）；插 account 行 + auxiliary_value + outbox `ACCOUNT_OPENED`；返回 `{accountId, name, initialCash, status:'PENDING'}`；
- entry `TradeEventConsumer`：处理 `ACCOUNT_OPENED`（新分支）：幂等（eventId 记录）；生成凭证：借 1002（initialCash） / 贷 4001「实收资本」（initialCash），description「账户 <id> 期初资金」，全部分录 aux TRADE_ACCOUNT=accountId；
- 周期检查（期间 CLOSED 拒绝）、凭证号生成沿既有实现；
- 该事件也走 outbox → relay（Kafka）→ entry，与 ORDER_FILLED 同管道；
- `GET /trade/accounts` 目前返回 id/name 等（看现有 SQL）；可补初始资金。

## 六、测试计划

| 用例 | 期望 |
|------|------|
| T+1：创建账户，买入 100 当日 SELL | 1000「可用数量不足（T+1）」；unlock 后次日 SELL 成功 |
| unlock 幂等 / accountId 过滤 | unlockedRows 对；只影响指定账户 |
| 部分成交：大单、participationRate 0.01 | 首日 filled_qty<qty，status PARTIALLY_FILLED；次日 GTC 继续；最终 FILLED |
| DAY 部分成交 | 当日末 EXPIRED，filled_qty 保留；不能继续 |
| 撤单余量 | PARTIALLY_FILLED → CANCELLED，filled_qty 保留 |
| 改单 | NEW/PARTIALLY_FILLED 改 price/qty → 下次 execute 用新值；非法状态/price/qty 返回 1000 |
| 多账户：开 SIM-ACCT-02 100,000 | 开户凭证（1002/4001、TRADE_ACCOUNT）；reconcile=0；两账户独立持仓 |
| 账户级对账与 SIM-001 兼容 | SIM-001 diff=0 不变；新账户 diff=0；跨账户不串 |
| 存证 | `/chain/verify` valid=true（新凭证带 aux、旧 hash 不变）；chain reconcile PASS |
| 回归 | open/close 回填、PHASE2-09 run_paper（补 unlock）、smoke_accounting、doc-lint、healthcheck |

## 七、变更记录

| 版本 | 日期 | 变更 |
|------|------|------|
| v1.0 | 2026-12-22 | 首版：代码改动面、DDL、T+1 流程、部分成交/改单流程、账户维度 SQL、开户事件、测试计划 |