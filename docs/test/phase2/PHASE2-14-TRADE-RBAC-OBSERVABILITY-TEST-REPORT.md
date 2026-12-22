# PHASE2-14 交易操作权限（RBAC）与可观测性 — 测试报告

> **版本：** v1.0 · 2026-12-22
> **阶段：** PHASE2-14
> **状态：** ✅ 开发/测试通过（待验收）
> **设计：** [设计文档](../../design/phase2/PHASE2-14-TRADE-RBAC-OBSERVABILITY-DESIGN.md) · [详细设计](../../detailed-design/phase2/PHASE2-14-TRADE-RBAC-OBSERVABILITY-DETAILED-DESIGN.md)

---

## 一、结论

PHASE2-14 v1.0 完成：**交易写操作 RBAC**（TRADE_ORDER / TRADE_ACCOUNT / TRADE_STRATEGY）已接入现有 auth 角色体系并在 trade 服务强制执行；**可观测性**新增 `trade_ops_log` 操作流水与 `/trade/ops/logs`、`/trade/ops/overview`。`docker-healthcheck.py` 仍全绿。

## 二、部署与迁移

- `file/phase32_trade_rbac.sql` 已对共享 `hakira_auth` 执行：权限码与角色映射（ADMIN → 3 个；TRADER → TRADE_ORDER）；已登记目录约定；**不并入 db-init**（auth 共享库）；
- `file/phase33_trade_ops_log.sql` 已在 dev/uat 执行，并加入 `scripts/db-init.sh` 与目录约定；
- trade 模块重新编译、镜像重建、容器重启；healthcheck 全部通过；
- 网关无需改动（JWT roles 声明本就包含权限码，gateway 继续注入 `X-User-Roles`）。

## 三、RBAC 实测

| 用例 | 结果 |
|------|------|
| admin 重新登录：JWT roles 中新增 TRADE_ORDER / TRADE_ACCOUNT / TRADE_STRATEGY | 三项均在 |
| 直连 POST /trade/orders 不带 X-User-Roles | resultCode=1「无权限: 需要权限 TRADE_ORDER（请重新登录以刷新权限；权限由角色分配）」 |
| 直连 POST /trade/orders 带 `X-User-Roles: ROLE_VIEWER,TRADE_VIEW` | resultCode=1（被拒） |
| 经网关（admin Bearer）POST /trade/orders（LIMIT 4.50，100 股 510300，SIM-001，12-22，GTC） | resultCode=0，生成 `ORD-20261222221955243579` |
| 经网关（admin Bearer）POST /trade/orders/{id}/cancel | resultCode=0，状态 CANCELLED |
| POST /trade/positions/unlock 不带 header | resultCode=1，需要 TRADE_ORDER |
| 同上传 `X-User-Roles: TRADE_ORDER`（SIM-001，12-22） | resultCode=0，unlockedRows=0 |
| POST /trade/strategy/runs 不带 header | resultCode=1，需要 TRADE_STRATEGY |
| 发布脚本（带 TRADE_STRATEGY 头）重跑 | 7 个 run 全部 OK（upsert）；`strategy_run` 仍 7 行 |
| POST /trade/accounts 不带 header | resultCode=1，需要 TRADE_ACCOUNT |
| POST /trade/accounts 带 `X-User-Roles: TRADE_ACCOUNT` + 空 body | 通过权限校验，进入参数校验：「accountId 需为 3-32 位…」 |
| run_paper.PaperApi.unlock_positions（带 X-User-Roles: TRADE_ORDER） | 返回 `{tradeDate:2026-12-22, accountId:SIM-001, unlockedRows:0}` |

## 四、可观测性实测

- `trade_ops_log` 共 **10** 行：ORDER_CREATED 1、ORDER_CANCELLED 1、ORDER_EXECUTED 1、STRATEGY_PUBLISHED 7；
- 示例 `GET /trade/ops/logs?action=ORDER_CREATED` 的首条：
  `{id:1, occurredAt:"2026-12-22 22:19:55", operator:"admin", action:"ORDER_CREATED", entityType:"TRADE_ORDER", entityId:"ORD-20261222221955243579", detail:"BUY 510300 qty=100 type=LIMIT price=4.5000 tif=GTC strategy=null portfolio=null"}`；
- `GET /trade/ops/overview`：`orderTotal=148`，`fills=142`，`lastFillDate=2026-12-22`，`accounts=2`，`strategyRuns=7`，`openRiskAlerts=11`，`ordersByStatus={CANCELLED:6, EXPIRED:2, FILLED:139, REJECTED:1}`，`recentOps` 5 条；与 SQL 计数一致；
- `GET /trade/ops/logs?limit=5` 最末 5 条为 5 条 STRATEGY_PUBLISHED（publish 脚本重跑）。

## 五、回归

- `python3 scripts/docker-healthcheck.py`：全部通过（8 应用+采集 / 5 基础设施 / 近 10m ERROR 0 / login / orders / chain valid / 行情 / collector）；
- `bash scripts/doc-lint.sh`：0 error 0 warning；
- 基线与上一阶段差异：trade_order 147→148（本轮 admin 测试 LIMIT 单，CANCELLED）；trade_ops_log 从 0→10；strategy_run 7（upsert 未增加）；trade_fill / journal_entry / chain 无新增（admin 单未成交、不记账）；
- 未改前端；未改账务/凭证逻辑；未改网关配置。

## 六、已知限制

- 在服务端口直连（绕过网关）时没有身份校验；仅开发环境可接受；
- 只保护 7 个交易写端点；`POST /trade/fills`（内部成交入账）与所有读接口未加新权限码；
- 权限变更后需重新登录才能刷新 JWT 的 roles 声明；
- 未安装 Prometheus/Grafana/Loki；系统级监控仍用 `docker-healthcheck.py`（可手工/CI 定时执行）。

## 七、变更记录

| 版本 | 日期 | 变更 |
|------|------|------|
| v1.0 | 2026-12-22 | 首版：RBAC 权限测试 + 操作流水/概览实测 + 回归 |