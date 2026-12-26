# PHASE3-01 模拟执行口径统一 — 详细设计

> **版本：** v1.1 · 2026-12-26
> **阶段：** PHASE3-01（三期 A1：模拟执行口径统一）
> **状态：** 🚧 实现中（设计已获用户确认 2026-12-25；2026-12-26 用户批准开发；实现评审中）
> **上游：** [PHASE3-01 设计](../../design/phase3/PHASE3-01-SIM-EXECUTION-CONVENTION-DESIGN.md)
> **关联：** [PHASE2-10 详细设计](../phase2/PHASE2-10-ORDER-MANAGEMENT-DETAILED-DESIGN.md) · [PHASE2-12 详细设计](../phase2/PHASE2-12-TRADE-EXECUTION-SEMANTICS-DETAILED-DESIGN.md)

---

## 一、实现范围与文件清单

| 文件 | 变更 |
|---|---|
| `file/phase39_trade_execution_convention.sql`（暂拟，编号随实现落定） | 幂等迁移：`trade_order.execution_policy`、`trade_order.signal_date`；可选索引；登记目录约定 + db-init |
| `hakira-ledger-trade/.../dto/order/OrderCreateRequest.java` | 增加 `executionPolicy`、`signalDate` 字段与 schema 说明 |
| `hakira-ledger-trade/.../service/TradeOrderService.java` | NEXT_OPEN 校验 / 下一交易日 / execute 过滤与过期 / 同日额度幂等 / 改单风控 / per-fill ops / tradeTime |
| `hakira-ledger-trade/.../controller/TradeOrderController.java` | OpenAPI 描述、接口契约注释（字段/语义/权限） |
| `hakira-ledger-trade/.../mapper/TradeOrderMapper.java` | 新列读写、下一交易日查询、当日已成交量、NEXT_OPEN 过期、legacy 过滤 |
| `hakira-ledger-trade/.../controller/TradeController.java` | `POST /trade/fills` 加 `TRADE_ORDER` + `LEGACY_FILL_BOOKED`，随后停用 POST |
| `hakira-ledger-trade/.../service/TradeBookingService.java` | 新增 `book(fill, operator, tradeTime)` 重载（缺省 15:00 保持 legacy 兼容） |
| `trade-sim/run_paper.py` | `execute_plan` 迁到 `POST /trade/orders`（NEXT_OPEN）→ `POST /trade/orders/execute` |
| `trade-sim/replay.py` | 标注 legacy（`/trade/fills` 停用后不可直写） |
| `docs/design/API-DOCUMENT.md` | 实现时更新 v3.36：新字段、NEXT_OPEN 口径、权限、`/trade/fills` 停用、trade_time 口径 |
| `frontend/src/api/types/trade.ts` | 后端实现后 `npm run typegen`（Kimi / FE-5 负责；本阶段不手改） |
| `docs/test/phase3/PHASE3-01-SIM-EXECUTION-CONVENTION-TEST-REPORT.md` | 实现/测试完成后新增 |

> 说明：`frontend/` 归 Kimi，本阶段只提供契约；FE-5 由 Kimi 另立三件套（用户 2026-12-25 已批）。实现前先读最新 `docs/frontend/README.md`。

## 二、数据模型（DDL）

沿用 PHASE2-10/12 的幂等迁移模式（information_schema 判列 + 动态 ALTER）：

```sql
-- trade_order 新增（NULL = legacy，不改既有 220 行）
execution_policy varchar(16) NULL COMMENT '执行时机：NEXT_OPEN=信号日次一交易日开盘；NULL=legacy 既有行为'
signal_date      date        NULL COMMENT '信号日 T（execution_policy=NEXT_OPEN 时必填）'
-- 可选索引
INDEX idx_trade_order_policy (execution_policy, status, trade_date)
```

- `execution_policy` 取值只有 `NEXT_OPEN`（v1）；其他值 1000。
- `signal_date` 只在 execution_policy=NEXT_OPEN 时有值；legacy 行留 NULL，**不回填**。
- `ORDER_COLUMNS` 增加 `o.execution_policy AS executionPolicy, o.signal_date AS signalDate`；`insertNewOrder` 增加两列参数；既有调用处补传。
- 迁移后 dev、uat 各执行一次并复跑验证幂等；`docs/conventions/目录约定.md` 与 `scripts/db-init.sh` 登记（实现时）。

## 三、API 契约

### 3.1 `POST /trade/orders` 请求新增

```json
{
  "accountId": "SIM-001",
  "portfolioId": "PF-PAPER",
  "code": "600036",
  "side": "BUY",
  "qty": 100,
  "orderType": "MARKET",
  "tif": "DAY",
  "strategy": "QD-...",
  "executionPolicy": "NEXT_OPEN",
  "signalDate": "2026-12-25"
}
```

| 规则 | 校验失败（1000） |
|---|---|
| executionPolicy 为空 → legacy，原行为 | — |
| executionPolicy 非空且 != `NEXT_OPEN` | `executionPolicy 只支持 NEXT_OPEN` |
| NEXT_OPEN 未传 signalDate | `executionPolicy=NEXT_OPEN 时 signalDate 必填` |
| signalDate 非 yyyy-MM-dd | `signalDate 格式应为 yyyy-MM-dd` |
| signalDate 非交易日（is_open != 1 或无日历） | `signalDate 不是交易日: ...` |
| market_calendar 无 signalDate 之后的开市日 | `signalDate 之后没有下一交易日` |
| 传了 tradeDate 且 != nextTradingDay(signalDate) | `tradeDate 必须等于信号日下一交易日: yyyy-MM-dd` |
| 未传 tradeDate（NEXT_OPEN） | 后端写入 nextTradingDay(signalDate) |
| NEXT_OPEN 且 tif != DAY（默认 DAY） | `executionPolicy=NEXT_OPEN 仅支持 tif=DAY` |
| NEXT_OPEN 且 portfolioId 空 | `executionPolicy=NEXT_OPEN 必须提供 portfolioId` |
| portfolio 不存在，或 portfolio.account_id != accountId | `portfolioId 不属于该 account: ...` |
| legacy 且 signalDate 单独传入 | `signalDate 只能用于 executionPolicy=NEXT_OPEN` |
| 创建时 portfolio 风控 allowed=false（仅 NEXT_OPEN 强制；legacy 传了也沿用现行为） | 现有 `风控试算未通过: ...` 1000，不落单 |

- 新增/变更响应字段：`executionPolicy`、`signalDate`（列表、详情同增）。`tradeDate` 仍返回（NEXT_OPEN 时为计算出的执行日）。
- `GET /trade/orders` 可按 status/code/... 现有过滤不变；可选新增 `executionPolicy` 过滤（实现可选，文档写清才做）。
- `PATCH /trade/orders/{id}`：只允许 price/qty；不接受 executionPolicy/signalDate/tradeDate（传了忽略或 1000，建议 1000）；qty 校验仍为 lot 倍数且 > filled_qty。

### 3.2 下一交易日算法

- Mapper：`SELECT MIN(trade_date) FROM market_calendar WHERE trade_date > #{signalDate} AND is_open = 1`。
- signalDate 是交易日 = `selectCalendarIsOpen(signalDate)` 返回 1。
- 无行/无下一交易日 → 1000；不用 Java `plusDays(1)` 猜（周末/节假日/日历缺口都会错）。
- 前端（Kimi FE-5）：不得再用 `dayjs(decisionDate).add(1,'day')`（`QuantDecisionReview.vue:45`）；用 `/market/calendar` 真日历或委托响应中的 tradeDate。

## 四、TradeOrderService 改动（伪代码级）

### 4.1 create()

```text
executionPolicy = upper(trim(req.executionPolicy))
if executionPolicy != null && != NEXT_OPEN -> 1000
if executionPolicy == NEXT_OPEN:
   signalDate = parse(req.signalDate)  // 必填
   if selectCalendarIsOpen(signalDate) != 1 -> 1000
   next = selectNextTradingDate(signalDate); if null -> 1000
   if req.tradeDate != null && != next -> 1000 (正确日期 ex: next)
   tradeDate = next
   tif = req.tif 缺省 DAY; != DAY -> 1000
   portfolioId = trim(req.portfolioId); if null -> 1000
   assertPortfolioBelongsTo(portfolioId, accountId)  // 新校验
   // 以下沿用：risk.check(portfolioId, {code, side, qty, price}); allowed=false -> 1000
else:
   // legacy：原校验/默认/risk 逻辑不变（仅额外拒绝孤立 signalDate）
insertNewOrder(..., executionPolicy, signalDate, ...)
ops: ORDER_CREATED detail 增加 executionPolicy/signalDate
```

- `assertPortfolioBelongsTo`：查询 `portfolio.account_id`（PortfolioMapper.selectPortfolio）比较；portfolio 不存在/不匹配 → 1000。
- 创建时 MARKET 的 risk.check 仍用 price=null（由 PortfolioRiskService 取最新价——对 T 收盘后的信号来说是 T 收盘价，可作试算）；执行时用实际 fillPrice 复算（已有）。

### 4.2 execute()

1. 取 eligible 订单的 SQL 改为：

```sql
WHERE status IN ('NEW','PARTIALLY_FILLED')
  AND (
        (execution_policy = 'NEXT_OPEN' AND trade_date = #{tradeDate})
     OR (execution_policy IS NULL AND trade_date <= #{tradeDate})
      )
  [AND account_id = #{accountId}]
ORDER BY order_id
```

2. 每单成交量上限改为 **当日累计** 口径：

```text
cap   = floor(volume × participationRate / lot) × lot
used  = SELECT COALESCE(SUM(qty),0) FROM trade_fill WHERE order_id=? AND trade_date=?
fillQty = min(remaining, cap − used)   // ≤0 → skipped「当日参与率额度已用尽」
```
   - 新 Mapper：`sumFillQtyOnDate(orderId, tradeDate)`；重复 execute 同日不再多成交。
   - 参与率/费用/涨跌停/停牌/资金/持仓/T+1/风控复算/部分成交/`FILL-{orderId}-{n}` 全沿用现实现。
3. 成交计时：调用 `tradeBookingService.book(fill, op, date.atTime(9,30))`（新重载）；两参入口继续 15:00（legacy 兼容）。
4. 收尾（顺序）：
   - 先取并 EXPIRED NEXT_OPEN 的 NEW/PARTIALLY_FILLED 剩余（`trade_date <= 执行日`）：`accountId` 传入时只处理本账户，`accountId` 为空/缺省时保持原全量语义。查询与 UPDATE 必须使用同一个 account 过滤条件（否则会静默过期其他账户的当日到期单）：
     `UPDATE trade_order SET status='EXPIRED', reject_reason='NEXT_OPEN 当日未成交（剩余未成交）' WHERE execution_policy='NEXT_OPEN' AND status IN ('NEW','PARTIALLY_FILLED') AND trade_date <= #{tradeDate} [AND account_id = #{accountId}]`；
   - 原 DAY 过期 SQL 加 `AND execution_policy IS NULL`（避免再碰 NEXT_OPEN）且同样加 optional `AND account_id = #{accountId}`（与查询条件保持一致）；
   - 结果仍返回 `scanned/filled/rejected/skipped/expired` 与 counts；expired 列表新增 NEXT_OPEN 的条目（含 orderId/code/side/qty/reason）。
5. 每笔成交成功后写 ops：`ORDER_FILLED`（operator、orderId、fillId、qty、price、amount、fees、status）；失败/拒绝沿用返回列表与 reject_reason，不新增强制 ops。

### 4.3 amend() 风控补口

- 加载原订单，计算 effective price（LIMIT 用新 price，否则原 price）与 effective qty（新 qty 或原 qty）；
- 若订单带 `portfolioId`（NEXT_OPEN 必有，legacy 可能没有）：调用 risk.check(portfolioId, {code, side, qty: effectiveQty, price: effectivePrice})；allowed=false → 1000 并**不落改单**；
- 之后才执行原 `updateOrderPrice/updateOrderQty`；amend 不改 signalDate/executionPolicy/tradeDate；
- 对没有 portfolioId 的 legacy 订单维持原行为。

### 4.4 TradeBookingService

- 新增 `book(FillEventRequest req, String operator, LocalDateTime tradeTime)` 重载：原两参 `book(req, op)` 以 `tradeDate.atTime(15,0)` 调三参；
- `insertFill` 的 `trade_time` 使用传入值（NEXT_OPEN 为执行日 09:30）；其余记账逻辑（幂等、T+1、outbox、onFill）不变；
- 事件 payload 仍不含 tradeTime（无契约变化）。

## 五、权限 / 风控 / ops 落地

- `TradeOrderController` 的 create/cancel/amend/execute 已 `TradePermission.require(roles,"TRADE_ORDER")`，不改。
- `TradeController.book`（`POST /trade/fills`）：增加 `@RequestHeader X-User-Roles` 与 `TradePermission.require(roles,"TRADE_ORDER")`；成功写 `LEGACY_FILL_BOOKED`（entityType=TRADE_FILL，entityId=fillId，detail=orderId/accountId/qty/price）。
- **停用 POST**：`run_paper.py` 迁移验证通过后，把 `TradeController.book` 改为抛 `BizException(BIZ_ERROR, "/trade/fills 已停用，请使用 /trade/orders + /trade/orders/execute")`（GET /trade/fills 不动）。保留路径但不接受写入，便于给旧客户端明确 1000。
- `run_paper.py` 迁移（实现要点）：
  - `PaperApi.create_order(...)`：`POST /trade/orders`，headers 带 `X-User-Name` + `X-User-Roles: TRADE_ORDER`；body 用 `accountId/code/side/qty/orderType=MARKET/tif=DAY/portfolioId/executionPolicy=NEXT_OPEN/signalDate`；
  - `PaperApi.execute_orders(day, participationRate)`：`POST /trade/orders/execute?tradeDate=&accountId=&participationRate=`（同样 headers）；
  - `execute_plan()`：仍按 SELL 先/ BUY 后；对每个计划（signal_day=上一交易日）创建订单 → 执行 → 从 `filled[] / rejected[] / skipped[] / expired[]` 取结果回填 `results`（状态映射：FILLED/PARTIALLY_FILLED/REJECTED/SKIPPED/EXPIRED）；无 bar 维持 `SKIPPED_NO_BAR`；
  - 由于 execute 按 account 扫描所有 open 单，建议**先创建并执行卖单，再创建并执行买单**（保证先卖后买的现金/风控顺序），逐笔或分批均可；
  - `dry-run` 的 `execute_shadow()` 不变；`PaperApi.book()` 删除或标 deprecated（不再被调用）；
  - `signal_day` 取 `days[i-1]`（backfill）或 all_dates 中 `day` 的前一交易日（daily，不盲用 state.last_run_date；若与 state.last_run_date 不一致打 WARN 但用前一交易日，防漏跑时 nextTradingDay≠day 导致 execute 扫不到）；daily 同日幂等逻辑保持不变。

## 六、测试设计与验收命令

### 6.1 单测（新增，Mockito；不改现有）

- `TradeOrderServiceConventionTest`：signalDate 非交易日 1000；下一交易日不存在 1000；tradeDate 不等于 T+1 1000；executionPolicy 非法 1000；NEXT_OPEN+GTC 1000；无 portfolioId 1000；portfolio 归属不符 1000；create 成功写 executionPolicy/signalDate。
- `execute`：NEXT_OPEN 只在 trade_date=执行日 被选；当日末剩余 → EXPIRED；legacy 仍按 <= 选；同日已有 fill 时 cap 扣减（重复调用不超 cap）；ORDER_FILLED ops 调用。
- `amend`：有 portfolio 时试算失败不改；成功才改价/量。
- 现有 `trade-sim/test_paper.py`、`test_signals.py`、`test_rules.py` 保持通过；`run_paper.py` 迁移后加 `execute_plan` 的结果映射单测（可用本地 fake API）。

### 6.2 API 验收（dev，写操作需用户另行授权；用专用测试账户/组合，测后清理或明确保留）

用例（每项记录实际请求/响应/结果）：
1. `signalDate=2026-12-25（周五）` + NEXT_OPEN → 返回 tradeDate=`2026-12-28`（周一；真日历）；execute(12-25) 扫不到，execute(12-28) 才成交。
2. `signalDate` 选节假日 → 1000；tradeDate 自传不等于下一交易日 → 1000；NEXT_OPEN+GTC → 1000；缺 portfolioId → 1000；portfolio 归属不符 → 1000。
3. 12-28 的 MARKET OPEN 价成交：核对 `price==open`、`filled_qty/filled_amount/avg_fill_price/remainingQty` 与 fills 一致，ops 有 ORDER_FILLED，凭证已入账、reconcile 三项差 0、chain verify 仍 valid。
4. NEXT_OPEN 部分成交 → 当日末剩余 EXPIRED；同日再 execute 不超 cap；legacy DAY/GTC 用例回归。
5. 无 TRADE_ORDER 调 create/execute 与 POST /trade/fills 被拒；有 TRADE_ORDER 通过；停用后 POST /trade/fills 返回 1000 明确文案。
6. 改单风控：修改 qty/price 触发风险试算，allowed=false 不改单；执行前风控拒绝仍按现有 REJECTED 语义。
7. `run_paper.py --dry-run` 无回归；真实模拟盘烟测（需授权）后 `/trade/reconcile?accountId=SIM-001` 三项差 0；历史 12-23/24 的 31 笔不改。

### 6.3 回归门禁

```bash
bash scripts/doc-lint.sh
bash scripts/ci-local.sh
python3 scripts/docker-healthcheck.py
# /chain/verify、/trade/reconcile 只读核对
cd frontend && npm run typecheck && npm run test:unit && npm run build && npm run test:e2e
```

- 量化基线（7 节点 / 79 成员 / 3 规则 / 1422 指标值）不动；compose 15 容器；近 10 分钟 ERROR 0。
- 迁移在 dev/uat 各验证一次并复跑幂等；SQL 登记 `docs/conventions/目录约定.md` + `scripts/db-init.sh`。

## 七、实施顺序与回退

1. SQL 迁移 + DTO/Mapper 加字段（不改行为，先过编译/冒烟）；
2. create 校验/下一交易日 + execute 过滤/过期/幂等 + amend 风控 + per-fill ops + tradeTime；
3. 加 `POST /trade/fills` 的 TRADE_ORDER + LEGACY_FILL_BOOKED（先不停止）；
4. 迁移 `run_paper.py` 到委托链并验证；停用 POST /trade/fills；
5. 更新 API-DOCUMENT/OpenAPI/typegen（Kimi FE-5）、写测试报告、INDEX/ARCHITECTURE/ROADMAP 收口（实现完成后）。

回退：execution_policy/signal_date 是新增可空列（无破坏性）；停用 POST /trade/fills 若需回退，仅恢复旧 controller 并保留 TRADE_ORDER 校验；历史数据从不改写。

## 八、风险与未决

- SIM-QTEST-01/02 等没有 portfolio：实现前需确认种子的组合/限额（不能硬编码 PF-001）；否则 NEXT_OPEN 创建会 1000。
- `trade_time` 改为 09:30 是展示语义变化：需在 API-DOCUMENT 说明；仅影响新委托链成交（历史 15:00 不动）。
- 前端 `QuantDecisionReview.vue` 的 dayjs+1 修正属于 FE-5；后端 A1 不修改 frontend。
- LIMIT 的触价口径与 MARKET 开盘价口径不混；正式评估只取 `NEXT_OPEN + MARKET`。
- 未做：跨订单共享成交量上限、滑点/分钟级、A2 决策强绑定（strategy 仍为字符串约定）、A3 调度。

## 九、变更记录

| 版本 | 日期 | 变更 |
|---|---|---|
| v1.0 | 2026-12-25 | 首版：PHASE3-01 详细设计（DDL、API 校验、Service 伪代码、run_paper 迁移、测试/验收、实施顺序） |
| v1.1 | 2026-12-26 | 实现评审修复：execute 日终 EXPIRED 的 UPDATE 必须与查询同一 account 过滤（accountId 非空仅本账户）；run_paper daily signal_day 取真实前一交易日（防漏跑）；状态进入实现中 |
