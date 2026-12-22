# PHASE2-14 交易操作权限（RBAC）与可观测性 — 设计文档

> **版本：** v1.0 · 2026-12-22
> **阶段：** PHASE2-14（交易域三点缺口 ③）
> **状态：** ✅ 开发/测试完成（待验收）
> **模块：** hakira-ledger-trade（TradePermission / TradeOpsController / TradeOpsService / TradeOpsMapper）、`file/phase32_trade_rbac.sql`、`file/phase33_trade_ops_log.sql`

---

## 一、背景

- 原有认证：`POST /login` 签发 JWT（`roles` 声明中同时含角色名与权限码前缀），网关 `JwtAuthGatewayFilterFactory` 校验 JWT 后向下游注入 `X-User-Name` / `X-User-Roles` / `X-User-Id`；业务服务此前没有按权限码限制写操作。
- auth 已有 RBAC 表：`sys_permission`（TRADE_VIEW / TRADE_BOOK / TRADE_RECONCILE 等）、`sys_role`（ADMIN/TRADER/AUDITOR/VIEWER）、`sys_role_permission`、`sys_user_role`；`/rbac/**` 与 `/rbac/me` 可查。
- 可观测性此前只有 `scripts/docker-healthcheck.py`（容器/ERROR 日志/登录/关键接口/行情新鲜度/collector）及账务审计日志，缺少交易操作的细粒度流水与运营概览。

## 二、目标与范围

**做**：为交易写操作新增 3 个权限码并接入现有角色体系；在 trade 服务做权限码强制校验；新增 `trade_ops_log` 操作流水与 `/trade/ops/**` 只读接口。

**不做**：不改网关 JWT 认证链路；不做字段级/账户级数据隔离；不新装 Prometheus/Grafana/Loki（保留现有健康检查为技术监控基线，文档给出后续建议）；不改前端。

## 三、RBAC 设计

新增权限（`file/phase32_trade_rbac.sql`，目标库 hakira_auth，共享认证库，手工执行）：

| perm_code | 权限名 | 覆盖端点 |
|-----------|--------|----------|
| TRADE_ORDER | 交易委托操作 | `POST /trade/orders`、`POST /trade/orders/{id}/cancel`、`PATCH /trade/orders/{id}`、`POST /trade/orders/execute`、`POST /trade/positions/unlock` |
| TRADE_ACCOUNT | 交易账户开户 | `POST /trade/accounts` |
| TRADE_STRATEGY | 策略结果发布 | `POST /trade/strategy/runs` |

角色映射（幂等 INSERT IGNORE）：ADMIN 三个权限全给；TRADER 只给 TRADE_ORDER；AUDITOR、VIEWER 不新增。后续可在 RBAC 角色权限界面调整。

校验方式：trade controller 在方法上接收 `X-User-Roles`（网关 JWT 注入，逗号分隔，含角色名与权限码），调用 `TradePermission.require(roles, "TRADE_ORDER")`；不满足则抛 `BizException`（resultCode=1，消息「无权限: 需要权限 XXX（请重新登录以刷新权限…）」）。**缺失 header 也拒绝**。

- 权限变更后需重新登录（JWT `roles` 声明在登录时生成）；
- 网关 `.header("X-User-Roles", ...)` 会用 JWT 声明覆写同名头，客户端伪造无效；
- 只保护写操作；读接口仍由网关 JwtAuth 保护（登录即可读）；
- `POST /trade/fills` 作为内部记账/回放入口未纳入新权限码（`run_paper.py` 仍直接调用）；服务端口直连可绕过网关校验，仅限开发环境，生产需内网隔离；已写入限制；
- `run_paper.py` 的 unlock 调用与 `publish_strategy.py` 的发布调用同步补 `X-User-Roles: TRADE_ORDER / TRADE_STRATEGY` 头。

## 四、可观测性设计

**trade_ops_log**（`file/phase33_trade_ops_log.sql`，ledger 各环境）：`id, occurred_at, operator, action, entity_type, entity_id, detail`，索引 `(occurred_at)`、`(action, occurred_at)`。

以 best-effort 写入（失败只 warn，不阻断业务）：`ORDER_CREATED`、`ORDER_CANCELLED`、`ORDER_AMENDED`、`ORDER_EXECUTED`（每批一行，含 scanned/filled/rejected/skipped/expired）、`ACCOUNT_OPENED`、`STRATEGY_PUBLISHED`。

API：
- `GET /trade/ops/logs?action=&limit=50` → 操作流水（倒序，limit 1-200）；
- `GET /trade/ops/overview` → `ordersByStatus/orderTotal/fills/lastFillDate/accounts/strategyRuns/openRiskAlerts/generatedAt/recentOps`。

技术监控仍由 `scripts/docker-healthcheck.py` 承担（每日/人工一键；退出码 0 为准）。后续建议：加 Loki + Promtail 收 docker 日志、Prometheus + Grafana 做 dashboard/告警；本次不安装。

## 五、验收标准（实测见测试报告）

- 无 X-User-Roles 或只有 TRADE_VIEW：被拒；带 TRADE_ORDER（含网关 admin JWT）：可下单/撤单/改单/执行/解锁；
- 带 TRADE_ACCOUNT / TRADE_STRATEGY 才能开户 / 发布；admin 重新登录的 JWT 含三个新权限；
- `GET /trade/ops/logs` 能看到 ORDER_CREATED/ORDER_CANCELLED/ORDER_EXECUTED/STRATEGY_PUBLISHED；`overview` 返回统计；
- healthcheck 全绿、doc-lint 0/0；原有对账/链校验不受影响。

## 六、变更记录

| 版本 | 日期 | 变更 |
|------|------|------|
| v1.0 | 2026-12-22 | 首版：3 个新权限 + 7 端点校验 + trade_ops_log + 2 个可观测性接口 |