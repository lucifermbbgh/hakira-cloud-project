# PHASE2-14 交易操作权限（RBAC）与可观测性 — 详细设计

> **版本：** v1.0 · 2026-12-22
> **阶段：** PHASE2-14
> **状态：** ✅ 开发/测试完成（待验收）
> **上游：** [设计文档](../../design/phase2/PHASE2-14-TRADE-RBAC-OBSERVABILITY-DESIGN.md)

---

## 一、文件清单

| 文件 | 内容 |
|------|------|
| `file/phase32_trade_rbac.sql` | hakira_auth：新增 TRADE_ORDER/TRADE_ACCOUNT/TRADE_STRATEGY 权限 + 角色映射（ADMIN 全给，TRADER→TRADE_ORDER）；已登记目录约定 |
| `file/phase33_trade_ops_log.sql` | hakira_ledger：`trade_ops_log` 表；已登记 db-init 与目录约定，dev/uat 已执行 |
| `.../security/TradePermission.java` | has(rolesHeader, permission) / require(rolesHeader, permission) |
| `.../mapper/TradeOpsMapper.java` | insertLog/listLogs/orderStatusCounts/countFills/lastFillDate/countAccounts/countStrategyRuns/countOpenRiskAlerts |
| `.../service/TradeOpsService.java` | log（best-effort）/logs/overview |
| `.../controller/TradeOpsController.java` | `GET /trade/ops/logs`、`GET /trade/ops/overview` |
| `TradeOrderController` / `TradeAccountController` / `TradeController` / `StrategyRunController` | 7 个写端点加 `X-User-Roles` 参数 + `TradePermission.require(...)` |
| `TradeOrderService` / `TradeAccountService` / `StrategyRunService` | 注入 TradeOpsService，在写操作成功后写操作流水 |
| `trade-sim/run_paper.py` | unlock 请求带 `X-User-Roles: TRADE_ORDER` |
| `trade-sim/publish_strategy.py` | 发布请求带 `X-User-Roles: TRADE_STRATEGY` |

## 二、权限校验流程

1. 前端 → 网关 `/trade/orders`，`Authorization: Bearer <JWT>`；
2. `JwtAuthGatewayFilterFactory` 验签：`username=sub`，`roles=claim.roles`（登录时由 auth 组装，包含 `ROLE_ADMIN` 与权限码如 `TRADE_VIEW`/`TRADE_ORDER`）；
3. 网关 mutate request：`X-User-Name=username`、`X-User-Roles=join(roles, ",")`、`X-User-Id`；下游同名头会被覆盖；
4. trade controller 方法接收 `@RequestHeader(value="X-User-Roles", required=false) String roles`，先 `TradePermission.require(roles, "TRADE_ORDER")`；
5. `TradePermission.has` 按逗号切分做 trim 精确 equals；不通过抛 `BizException(BIZ_ERROR, "无权限: 需要权限 ...")` → HTTP 200 + resultCode=1（前端 Result 解包会提示错误）。

权限-端点矩阵：

| 端点 | 权限 |
|------|------|
| POST /trade/orders | TRADE_ORDER |
| POST /trade/orders/{orderId}/cancel | TRADE_ORDER |
| PATCH /trade/orders/{orderId} | TRADE_ORDER |
| POST /trade/orders/execute | TRADE_ORDER |
| POST /trade/positions/unlock | TRADE_ORDER |
| POST /trade/accounts | TRADE_ACCOUNT |
| POST /trade/strategy/runs | TRADE_STRATEGY |

> `/trade/fills`（成交入账，内部/回放）未加权限码；读接口由 JwtAuth 保护。直连 9040 绕过网关时无身份校验，仅开发便利，已在设计限制中注明。

## 三、RBAC migration（hakira_auth）

```sql
INSERT INTO sys_permission (perm_code, perm_name, perm_type, parent_code, sort, status) VALUES
 ('TRADE_ORDER','交易委托操作','BUTTON','MENU_TRADE',4,1),
 ('TRADE_ACCOUNT','交易账户开户','BUTTON','MENU_TRADE',5,1),
 ('TRADE_STRATEGY','策略结果发布','BUTTON','MENU_TRADE',6,1)
ON DUPLICATE KEY UPDATE ...;
-- ADMIN 三个全给；TRADER 只给 TRADE_ORDER
INSERT IGNORE INTO sys_role_permission SELECT r.id,p.id FROM sys_role r JOIN sys_permission p ...;
```

**未并入 `scripts/db-init.sh`**：该脚本只处理 ledger 各环境，auth 是共享库（见脚本头部注释）；执行方式：`docker exec -i hakira_ledger_mysql mysql -uroot -proot < file/phase32_trade_rbac.sql`。

## 四、trade_ops_log 与可观测性接口

```sql
CREATE TABLE IF NOT EXISTS trade_ops_log (
  id bigint AUTO_INCREMENT PRIMARY KEY, occurred_at datetime DEFAULT CURRENT_TIMESTAMP,
  operator varchar(64), action varchar(32) NOT NULL, entity_type varchar(32), entity_id varchar(64),
  detail varchar(1000), KEY(occurred_at), KEY(action, occurred_at)
)
```

| action | 触发点 | detail 示例 |
|--------|--------|-------------|
| ORDER_CREATED | TradeOrderService.create | side/code/qty/type/price/tif/strategy/portfolio |
| ORDER_CANCELLED | cancel | prevStatus/filledQty |
| ORDER_AMENDED | amend | price/qty |
| ORDER_EXECUTED | execute 末尾 | accountId/scanned/filled/rejected/skipped/expired/rate |
| ACCOUNT_OPENED | TradeAccountService.createAccount | name/initialCash/eventId |
| STRATEGY_PUBLISHED | StrategyRunService.publish | strategy/mode/window/equity |

- `TradeOpsService.log` try/catch，仅 warn，不改变业务事务；detail 截断 950 字符；
- `GET /trade/ops/logs`：按 id 倒序，action 可选、limit 1-200 默认 50；返回 `{id, occurredAt, operator, action, entityType, entityId, detail}`；
- `GET /trade/ops/overview`：`ordersByStatus`（GROUP BY status）、`orderTotal`、`fills`、`lastFillDate`、`accounts`、`strategyRuns`、`openRiskAlerts`（risk_alert status=OPEN）、`generatedAt`（OffsetDateTime）、`recentOps`（最近 5 条流水）。

## 五、测试计划

- 无 header / 只带 TRADE_VIEW → 1000 无权限（order/account/strategy/unlock）；
- 带 TRADE_ORDER → 下单、撤单、execute、unlock 可执行；
- 网关 admin 重新登录 JWT 含 3 新权限 → POST/GET 网关下单、撤单成功；
- 带 TRADE_ACCOUNT → 到达参数校验；无 → 无权限；TRADE_STRATEGY → publish 脚本 7 run upsert；
- ops logs 出现 ORDER_CREATED/ORDER_CANCELLED/ORDER_EXECUTED/STRATEGY_PUBLISHED；overview 数值与 DB 计数一致；
- healthcheck、doc-lint 通过；未破坏既有账务/链校验。

## 六、变更记录

| 版本 | 日期 | 变更 |
|------|------|------|
| v1.0 | 2026-12-22 | 首版：RBAC 权限矩阵、trade_ops_log、可观测性 API、脚本头 |