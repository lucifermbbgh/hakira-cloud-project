# 账簿系统 — API 文档（v3.0）

> **版本：** v3.60 · 2026-12-31
> **定位：** **唯一权威 API 文档**（通用约定 + 接口清单 + 规划中接口）。原 API 盘点文档已合并至此，不再单独维护。
> **网关入口：** `http://localhost:9000`（统一路由 + JWT 校验）
> **直连端口：** auth 9010 / entry 9020 / stock 9030 / trade 9040
> **Swagger UI（聚合）：** `http://localhost:9000/swagger-ui.html`
> **OpenAPI JSON：** `http://localhost:9000/v3/api-docs`（网关自身）、`/docs/{entry|stock|trade}/v3/api-docs`（各服务）
> **关联：** [前端工程](../frontend/README.md) · [命名约定](../conventions/NAMING-CONVENTIONS.md)

---

## 0. v3.0 变更

| 变更 | 说明 |
|------|------|
| 合并接口盘点 | 原 `API-INVENTORY.md` 的端点清单、网关路由、缺口并入本文档 |
| 新增交易域 | `/trade/fills`、`/trade/positions`、`/trade/reconcile` |
| 新增审计规则 | `/audit/run`、`/audit/findings`、`/audit/findings/{id}/ack`、`/audit/rules` |
| 新增通用约定 | 鉴权、分页、时间/金额、幂等、版本、CORS |
| 新增规划接口 | 可视化前置接口清单（阻断/高/中/低） |

---

## 1. 通用约定

### 1.1 返回体 Result<T>

| 字段 | 类型 | 说明 |
|------|------|------|
| resultCode | int | 0=成功，1=业务失败，-1=系统异常 |
| errorCode | String | 业务错误码 |
| errorInfo | String | 错误信息 |
| data | T | 返回数据 |

### 1.2 业务错误码

| 错误码 | 含义 |
|--------|------|
| 1000 | 业务处理失败 |
| 1001 | 借贷不平衡 |
| 1002 | 库存不足 |
| 1003 | 分录不存在 |
| 1004 | 会计科目不存在 |
| 1005 | 数据已被修改（乐观锁冲突） |
| 1006 | 辅助核算维度不存在 |
| 1007 | 辅助核算维度值不存在 |
| 1008 | 凭证状态不允许当前操作 |
| 1009 | 会计期间已结账，拒绝写入 |
| 1010 | 会计期间状态不允许当前操作 |
| 88888 | 系统异常 |
| 99999 | 系统繁忙（限流/降级） |

### 1.3 鉴权

```
POST /login (form)  →  DBUserManager + BCrypt  →  JWT
后续请求：Authorization: Bearer <token>
网关校验 JWT → 注入 X-User-Name / X-User-Roles / X-User-Id → 下游服务
```

- 免鉴权路径：`/login`、`/oauth2/**`、`/logout`；
- 下游服务通过过滤器读取 `X-User-Name` 作为审计操作人；
- 网关已关闭 `discovery.locator`，避免绕过 JWT。

### 1.4 分页约定（✅ 已实现 2026-12-08）

| 项 | 约定 |
|----|------|
| 请求 | `page`（1 起）、`size`（默认 20，最大 200） |
| 响应 | `{ items: [], total: 0, page: 1, size: 20 }` |
| 适用范围 | 所有列表接口（凭证、成交、审计命中、库存流水等） |
| 现状 | `/entry/search` 已支持 page/size/total；其余列表接口逐步改造 |

### 1.5 时间 / 金额 / ID

| 类型 | 约定 |
|------|------|
| 日期 | `yyyy-MM-dd` |
| 时间 | `yyyy-MM-dd HH:mm:ss`（服务端时区 Asia/Shanghai） |
| 金额 | 字符串两位小数（如 `\"1000.00\"`），禁止 float |
| ID | 字符串（雪花 ID 20 位） |

### 1.6 幂等

| 场景 | 幂等键 |
|------|--------|
| 成交记账 | `fill_id`（trade_fill 主键 + trade_voucher_link 唯一） |
| 凭证号 | `voucher_sequence` + `LAST_INSERT_ID` |
| 未来 HTTP 写接口 | `Idempotency-Key` 请求头（规划） |

### 1.7 版本与兼容

- 当前不加路径版本；
- **v1.0** 是 2026-12-08 的会计域契约快照（见 [docs/api/v1.0/](../api/v1.0/README.md)），不是 URL 版本；
- **冻结** = 已有字段/语义不改，只允许新增；破坏性变更升 v1.1 并等下一个闸门，不删除/修改旧契约，避免前端返工；
- 未来若加路径版本，统一 `/api/v1` 前缀（网关处理），旧路径保留一个版本周期。

### 1.8 CORS（✅ 已实现 2026-12-08）

- 网关统一 CORS：`allowedOriginPatterns: "*"`、`allowedMethods: "*"`、`allowCredentials: true`；
- 前端本地（`http://localhost:5173`）已可直接跨域调用；
- 生产环境需收紧为具体域名（上线前处理）。

---

## 2. 网关路由（17 组）

| 路由 ID | 路径 | 目标 |
|---------|------|------|
| auth-pages | `/login,/oauth2/**,/logout` | auth |
| auth-api | `/user/**` | auth |
| entry-api | `/entry/**` | entry |
| stock-api | `/stock/**` | stock |
| config-api | `/config/**` | config |
| workflow-api | `/workflow/**` | workflow |
| task-api-route | `/task/**` | task |
| closing-api | `/closing/**` | entry |
| report-api | `/report/**` | entry |
| cost-api | `/cost/**` | entry |
| asset-api | `/asset/**` | entry |
| aging-api | `/aging/**` | entry |
| baddebt-api | `/baddebt/**` | entry |
| budget-api | `/budget/**` | entry |
| audit-api | `/audit/**` | entry |
| trade-api | `/trade/**` | trade:9040 |
| market-api | `/market/**` | trade:9040（PHASE2-05） |

> 除 auth-pages 外，全部挂 `JwtAuth`。

---

## 3. 服务接口

### 3.1 auth（认证）

| 方法 | 路径 | 说明 |
|------|------|------|
| GET | /login | 登录页（HTML） |
| POST | /login | 表单登录，返回 token/roles |
| GET | /oauthGithub | GitHub OAuth 回调页 |
| GET | /user/getList | 用户列表 |
| POST | /user/register | 注册 |
| POST | /user/registerByForm | 表单注册 |

#### RBAC（/rbac/**，需 JWT）

| 方法 | 路径 | 说明 |
|------|------|------|
| GET | /rbac/roles | 角色列表（含 permissionIds、userCount） |
| POST | /rbac/roles | 新建角色 |
| PUT | /rbac/roles/{id} | 修改角色 |
| DELETE | /rbac/roles/{id} | 删除角色（有用户时拒绝） |
| PUT | /rbac/roles/{id}/permissions | 设置角色权限 |
| GET | /rbac/permissions | 权限清单（菜单/按钮） |
| GET | /rbac/users/{userId}/roles | 用户角色 |
| PUT | /rbac/users/{userId}/roles | 设置用户角色 |
| GET | /rbac/me | 当前用户角色与权限（前端菜单用） |

### 3.2 entry（会计域）

#### 凭证

| 方法 | 路径 | 说明 |
|------|------|------|
| POST | /entry/post | 录入凭证（借贷平衡/科目/期间校验） |
| GET | /entry/{entryId} | 凭证详情（含分录行/辅助核算） |
| POST | /entry/search | 条件查询（**无分页**） |
| POST | /entry/submit/{entryId} | 提交审核 DRAFT→PENDING |
| POST | /entry/approve/{entryId} | 审核通过 PENDING→POSTED |
| POST | /entry/reject/{entryId} | 驳回 PENDING→DRAFT |
| POST | /entry/reverse/{entryId}?reason= | 冲销（反向凭证，原凭证 REVERSED；reason 记审计） |
| POST | /entry/void/{entryId}?reason= | 作废（DRAFT→VOID；POSTED 默认禁止，可用配置放开；reason 记审计） |

#### 结账

| 方法 | 路径 | 说明 |
|------|------|------|
| GET | /closing/balance | 科目余额 |
| POST | /closing/reopen?period=&reason= | 反结账（CLOSED→OPEN，清理结转凭证与物化余额） |
| GET | /closing/trial-balance | 试算平衡 |
| POST | /closing/profit-transfer | 损益结转 |
| POST | /closing/close | 月结 |

#### 报表

| 方法 | 路径 | 说明 |
|------|------|------|
| GET | /report/balance-sheet | 资产负债表 |
| GET | /report/income-statement | 利润表 |
| GET | /report/cash-flow | 现金流量表 |
| GET | /report/ledger | 总账 |
| GET | /report/detail-ledger | 明细账 |
| GET | /report/journal | 日记账 |
| GET | /report/templates?reportCode= | 报表模板（默认 INCOME_STATEMENT） |
| PUT | /report/templates/{reportCode} | 覆盖式保存报表模板 |
| GET | /report/export/{reportType}?period= | CSV 导出（balance-sheet/income-statement/cash-flow） |
| GET | /report/render/{reportType}?period= | 按 quant-cas-v1 正式模板渲染 XLSX（balance-sheet/income-statement/cash-flow） |
| GET | /report/render/coverage?reportType=&period= | 模板行次覆盖统计 |
| GET | /report/export/logs?page=&size= | 报表导出审计分页 |

> **报表取数说明（2026-12-08）**：资产负债表/总账在 `account_balance` 为空（未结账）时自动回退为“流水累计”；损益类未结转金额计入权益“本期损益（未结转）”。现金流量表依赖 `CASH_FLOW` 辅助核算，交易凭证已自动打标（投资活动 CF002），期初资金为筹资活动 CF003。

#### 成本 / 资产 / 往来 / 预算 / 坏账

| 方法 | 路径 | 说明 |
|------|------|------|
| POST | /cost/allocate-overhead | 制造费用分配 |
| GET | /cost/cost-sheet | 成本计算单 |
| POST | /asset/create | 资产卡片 |
| GET | /asset/{assetCode} | 资产详情 |
| GET | /asset/list | 资产列表（全量） |
| GET | /asset/page?page=&size= | 资产分页 |
| POST | /asset/depreciate | 折旧计提 |
| POST | /asset/dispose/{assetCode} | 资产处置 |
| GET | /partner/list | 往来单位 |
| GET | /aging/receivable | 应收账龄 |
| GET | /aging/payable | 应付账龄 |
| POST | /budget/set | 预算编制 |
| GET | /budget/query | 预算执行 |
| GET | /budget/variance | 预算差异（全量兼容） |
| GET | /budget/query/page?period=&page=&size= | 预算执行分页 |
| GET | /budget/variance/page?period=&page=&size= | 预算差异分页 |
| POST | /baddebt/provision | 坏账计提 |
| POST | /baddebt/writeoff | 坏账核销 |
| POST | /baddebt/recover | 坏账收回 |
| GET | /baddebt/policy | 坏账计提政策（账龄段比例） |
| PUT | /baddebt/policy | 更新坏账计提政策 |

#### 审计（操作留痕 + 规则引擎）

| 方法 | 路径 | 说明 |
|------|------|------|
| GET | /audit/logs?limit= | 操作审计日志（最近 N 条） |
| GET | /audit/logs/page?page=&size= | 审计日志分页 |

> 审计事件已覆盖：凭证录入/提交/审核/驳回/冲销/作废、结账、固定资产登记/折旧/处置、成本分配、预算编制、坏账计提/核销/收回、库存入库/出库/盘点。
| GET | /audit/trace/{entryId} | 全链路追溯 |
| POST | /audit/run | 手动执行全部审计规则 |
| GET | /audit/findings?status=&limit= | 规则命中列表 |
| POST | /audit/findings/{findingId}/ack?status=&note= | 处置命中 |
| GET | /audit/rules | 规则目录 |
| GET | /audit/stats | 审计统计（状态/严重度/规则/趋势/最近跑批） |
| GET | /audit/runs?limit= | 跑批历史 |

#### 字典（前端下拉）

| 方法 | 路径 | 说明 |
|------|------|------|
| GET | /subject/list | 科目字典（82 条） |
| GET | /aux/dimensions | 辅助核算维度 + 维度值（6 维度） |

### 3.3 stock（库存）

| 方法 | 路径 | 说明 |
|------|------|------|
| POST | /stock/inbound | 入库 |
| POST | /stock/outbound | 出库（FIFO/加权平均 + 成本结转） |
| POST | /stock/stocktake | 盘点 |
| GET | /stock/snapshot/{itemCode} | 库存快照 |
| GET | /stock/movements/{itemCode} | 库存流水（按物料，无分页） |
| GET | /stock/movements?page=&size=&itemCode=&fromDate=&toDate= | 库存流水（分页） |

### 3.4 trade（交易域）

| 方法 | 路径 | 说明 |
|------|------|------|
| POST | /trade/fills | 已停用（PHASE3-01）：先校验 TRADE_ORDER，再固定返回 1000「/trade/fills 已停用，请使用 /trade/orders + /trade/orders/execute」；历史 GET /trade/fills 保留 |
| GET | /trade/positions?accountId= | 持仓列表（含名称/市值/浮动盈亏；qtyAvailable 为 T+1 当日可卖数；PHASE2-12 可传 accountId 只看该账户，不传仍全量兼容） |
| GET | /trade/positions/page?accountId=&page=1&size=20 | 当前正持仓服务端分页，返回 {items,page,size,total,totalPages}；默认过滤 qty_total=0；市值/浮盈亏按最新日线收盘价（或 last_price）估值 |
| GET | /trade/account?accountId= | 账户总览（现金+市值=总权益） |
| GET | /trade/instruments | 标的字典（前端下拉） |
| GET | /trade/accounts | 模拟账户字典 |
| GET | /trade/fills?page=&size=&code=&side=&fromDate=&toDate= | 成交流水（分页；含 code 对应的中文 name） |
| GET | /trade/orders?page=&size=&accountId=&status=&code=&side=&source=&decisionId=&fromDate=&toDate= | 委托流水（分页；PHASE2-10：返回 price/orderType/tif/source/strategy/portfolioId/createdBy/rejectReason/updatedAt 等；PHASE3-01 增 executionPolicy/signalDate；PHASE3-06 A2 增 decisionId，支持 decisionId 精确过滤；含 name） |
| POST | /trade/orders | 创建委托（PHASE2-10 / PHASE3-01）：body accountId/code/side/qty/orderType(MARKET/LIMIT)/price/tif/portfolioId/strategy/tradeDate/executionPolicy/signalDate → 返回详情（status=NEW）。`executionPolicy=NEXT_OPEN`：signalDate 必填且须交易日、后端按 market_calendar 算下一交易日为 tradeDate（传入须相等）、tif 仅 DAY（缺省 DAY）、portfolioId 必填且 portfolio.account_id==accountId；空=legacy（原行为，tif 默认 GTC）。创建时 portfolio 风控试算不过 → 1000，不落单；PHASE3-06 A2 增可选 decisionId：决策须为 CONFIRMED 且账户一致、executionPolicy=NEXT_OPEN、BUY 的 signalDate=决策日（SELL 不可早于决策日）、code 须属于决策计划、数量不超计划（SELL 不超已买入成交；占用量：有效委托计 qty，撤/拒/过期仅计 filled_qty）；创建时写 trade_order.decision_id，此后不可改绑 |
| GET | /trade/orders/{orderId} | 委托详情 + fills（fillId/price/amount/fee/voucherNo/entryId）；增 executionPolicy/signalDate（legacy 为 null）；PHASE3-06 A2 增 decisionId（可空） |
| POST | /trade/orders/{orderId}/cancel | 撤单：PHASE2-12 起 NEW / PARTIALLY_FILLED 均可撤剩余 → CANCELLED（filled_qty/filled_amount 保留）；其他状态返回 1000 |
| POST | /trade/orders/execute?tradeDate=&accountId=&participationRate=0.10 | 按日撮合（PHASE2-12 / PHASE3-01：NEW/PARTIALLY_FILLED，支持部分成交）：单日上限 = floor(volume×participationRate/lot)×lot − 本委托当日 trade_fill.qty 合计（重复 execute 同日幂等）；NEXT_OPEN 仅扫 trade_date=执行日，当日期末未成完（含部分成交剩余）→ EXPIRED；legacy 仍 trade_date≤执行日（GTC 续撮、DAY 当日期末 EXPIRED）；成交 trade_time=执行日 09:30，每笔写 ORDER_FILLED ops；accountId 传入时过期范围仅本账户；成交走 book()→凭证 |
| PATCH | /trade/orders/{orderId} | 改单（PHASE2-12 / PHASE3-01）：NEW/PARTIALLY_FILLED 可改；body {price?,qty?}：price 仅 LIMIT 正数；qty 为 lot 倍数且须 > filled_qty；有 portfolioId 的委托按生效价量重新风控试算，不过不改单；executionPolicy/signalDate/tradeDate 不可改（传了忽略）；PHASE3-06 A2：decisionId 仅创建时可设，传非空 decisionId → 1000 |
| POST | /trade/positions/unlock?tradeDate=&accountId= | T+1 日终解锁：qty_available=qty_total（幂等；不产生凭证；交易日 15:05 自动调度同名逻辑） |
| POST | /trade/accounts | 交易账户开户（PHASE2-12）：body {accountId,name,initialCash} → trade_account + TRADE_ACCOUNT 辅助值 + ACCOUNT_OPENED outbox 事件 → entry 生成 1002/4001 开户凭证（带 TRADE_ACCOUNT 辅助维度） |
| GET | /trade/pnl/daily?fromDate=&toDate=&accountId= | 已实现盈亏日序列（PHASE2-12 可传 accountId 过滤；不传全量兼容） |
| GET | /trade/pnl/summary?fromDate=&toDate=&accountId= | 账户已实现盈亏汇总（聚合 `/trade/pnl/daily`）：{accountId,fromDate,toDate,days,actualFromDate,actualToDate,cumulativeNetPnl,cumulativeFees,realizedGross}；无数据 days=0 且合计为 0 |
| GET | /trade/reconcile?accountId= | 交易域与账簿对账（汇总） |
| GET | /trade/reconcile/detail?accountId= | 对账明细（按标的对比持仓成本与 1101） |
| POST | /trade/outbox/relay | 立即投递 outbox（NEW→Kafka；返回 scanned/sent/failed） |
| GET | /trade/outbox?status=&limit= | 查询 outbox 事件（内部事件队列，status 仅支持 NEW/SENT/FAILED；不传=全部状态；非法值返回 1000） |
| POST | /trade/outbox/replay/{eventId} | 按 eventId 重放（重置 NEW 并立即投递；entry 幂等不重复记账） |
| GET | /trade/portfolio | 组合列表（账户、成分数量） |
| POST | /trade/portfolio | 创建组合（名称/账户/成分/限额；同账户名称唯一） |
| GET | /trade/portfolio/{portfolioId} | 组合详情（目标权重 vs 当前持仓、现金/持仓市值/权益、浮盈亏、止损止盈状态、违规项） |
| PUT | /trade/portfolio/{portfolioId}/items | 设置组合成分（整体替换；权重合计≤总仓位上限、单标的≤单标的上限） |
| GET | /trade/portfolio/{portfolioId}/rebalance | 再平衡建议（目标数量按手取整、买卖差额与金额、剩余现金） |
| GET | /trade/portfolio/{portfolioId}/risk-limit | 查询风控限额 |
| PUT | /trade/portfolio/{portfolioId}/risk-limit | 更新风控限额（单标的上限/总仓位上限/单笔金额/默认止损止盈） |
| GET | /trade/portfolio/{portfolioId}/risk | 组合风控评估（只读；OK/WARN 与违规项） |
| POST | /trade/portfolio/{portfolioId}/risk/check | 委托前风控试算（不落库；限额/单笔金额/现金/可卖数量） |
| POST | /trade/risk/scan?portfolioId= | 风控扫描并生成告警（不传则全部组合；同组合+标的+规则去重） |
| GET | /trade/risk/alerts?portfolioId=&status=&ruleType=&limit= | 风控告警列表（OPEN/ACKED） |
| POST | /trade/risk/alerts/{alertId}/ack | 确认告警（OPEN→ACKED，记录 X-User-Name；已处理返回 1000） |
| POST | /trade/strategy/runs | PHASE2-13 发布策略运行结果（upsert by runId；body 含 strategy/label/mode/window/benchmarkCode/initialCash/params/summary/equity[]/fills[]/decisions[]/latestSignal） |
| GET | /trade/strategy/runs?strategy=&mode=&limit=20 | 策略运行列表（按 window_end 倒序；含汇总列 + latestSignal） |
| GET | /trade/strategy/runs/{runId} | 策略运行详情（summary/params/equity/fills/decisions/latestSignal） |
| GET | /trade/strategy/runs/{runId}/equity | 净值序列 |
| GET | /trade/strategy/runs/{runId}/fills | 成交明细 |
| GET | /trade/strategy/runs/{runId}/decisions | 决策明细 |
| GET | /trade/ops/logs?action=&limit=50 | 交易操作流水（PHASE2-14）：operator/action/entityType/entityId/detail；action 过滤；limit 1-200 |
| GET | /trade/ops/overview | 交易运营概览：ordersByStatus/orderTotal/fills/lastFillDate/accounts/strategyRuns/openRiskAlerts/generatedAt/recentOps |
| GET | /market/instruments?market=&assetType=&status=&keyword=&page=&size= | 行情标的（分页） |
| GET | /market/calendar?start=&end= | 交易日历 |
| GET | /market/bars/daily?code=&start=&end=&adjust=none\|qfq\|hfq | 日线（复权可选；返回 {code,name,adjust,items}） |
| GET | /market/bars/minute?code=&tradeDate=&interval= | 分钟线（interval=1/5/15/30/60，默认 5；tradeDate 省略取最近交易日；返回 {code,name,tradeDate,interval,items}） |
| GET | /market/index/bars?code=&start=&end= | 指数日线（8 个常用指数；返回 {code,name,items}；指数名称来自 market_index） |
| GET | /market/jobs?page=&size= | 采集任务（日线/分钟/指数任务含 targetCode 与 targetName） |
| GET | /market/datasets?dataType= | 数据集版本（dataType：DAILY / MINUTE / INDEX） |

> 交易操作权限说明（PHASE2-14，2026-12-22）：写操作需网关 JWT 的 `roles` 声明携带权限码（网关以 `X-User-Roles` 传给 trade，缺失即拒绝）：`POST /trade/orders`、`POST /trade/orders/{id}/cancel`、`PATCH /trade/orders/{id}`、`POST /trade/orders/execute`、`POST /trade/positions/unlock` 需 **TRADE_ORDER**；`POST /trade/accounts` 需 **TRADE_ACCOUNT**；`POST /trade/strategy/runs` 需 **TRADE_STRATEGY**。角色默认：ADMIN 全有；TRADER 只有 TRADE_ORDER。权限变更后需重新登录（JWT 权限声明登录时生成）。读接口仍为登录即可；`POST /trade/fills` 已于 PHASE3-01 停用（先校验 TRADE_ORDER，后返回 1000；GET 保留）。可观测性：`GET /trade/ops/logs`、`/trade/ops/overview`。
> 策略运行结果说明（PHASE2-13，2026-12-22）：`strategy_run` 表（汇总列 + payload_json）；7 个 run 已发布：6 个 BACKTEST（3 策略×120/500 交易日）+ 1 个 PAPER（PHASE2-09 模拟盘）；`equity` 行含 date/equity/cash/strategyNav/benchmarkNav/benchmarkClose/exposure，`fills` 行含 fillId/orderId/tradeDate/time/code/side/price/qty/amount/totalFee，`decisions` 为 [{date,event,detail}]；列表无分页 total（limit≤100）。发布脚本 `trade-sim/publish_strategy.py`。
> 交易执行语义说明（PHASE2-12，2026-12-22）：T+1——买入当日 `qty_available` 不增加（新仓 0），卖出校验/扣减可用数量，交易日 15:05 自动解锁 + `POST /trade/positions/unlock`；委托新增状态 `PARTIALLY_FILLED`，`execute` 按 `floor(volume×participationRate/lot)×lot` 单日上限部分成交（默认 0.10），多次成交 fillId=`FILL-{orderId}-{n}`；`trade_order` 新增 `filled_amount`/`avg_fill_price`；多账户——`TRADE_ACCOUNT` 辅助维度写入全部交易凭证分录（旧无维度凭证按 SIM-001 兼容归属，不改 hash），`/trade/reconcile`、`/trade/account`、`/trade/positions`、`/trade/pnl/daily` 改为账户级；开户见 `POST /trade/accounts` + `ACCOUNT_OPENED` 事件。详见 `docs/design/phase2/PHASE2-12-TRADE-EXECUTION-SEMANTICS-DESIGN.md`。
> 委托管理说明（PHASE2-10，2026-12-22）：`trade_order` 扩展 source(FILL/MANUAL/STRATEGY)/strategy/tif/portfolio_id/created_by/updated_at；状态 NEW→FILLED/CANCELLED/REJECTED/EXPIRED。execute 逐笔按 `market_daily_bar` 撮合（无行情/非 NORMAL 跳过；DAY 当日未成交→EXPIRED；资金/持仓不足→REJECTED）；成交 fillId=`FILL-`+orderId，复用 `TradeBookingService.book()` 生成凭证；带 portfolioId 的委托执行前再风控试算。字段口径详见 `docs/design/phase2/PHASE2-10-ORDER-MANAGEMENT-DESIGN.md`。
> **PHASE3-01 执行口径说明（2026-12-26）**：`executionPolicy=NEXT_OPEN` + `signalDate`（T 收盘→T+1 开盘）；tradeDate 由后端按 `market_calendar` 算（未传信号日 / 下一交易日不存在 → 1000）；tif 只许 DAY（缺省 DAY），portfolioId 必填且组合须归属 account；创建/改单/执行三处做 portfolio 风控。`execute` 的 `accountId` 同时限定扫描与日终 EXPIRED 的 UPDATE 范围（不传则全量，保持兼容）；legacy（execution_policy NULL）不套用 NEXT_OPEN 限制。NEXT_OPEN 成交 trade_time=09:30（legacy 历史 15:00 不动），逐笔 `ORDER_FILLED` ops；同日参与率额度按 trade_fill 当日累计扣减。迁移 `file/phase39_trade_execution_convention.sql`。详见 `docs/design/phase3/PHASE3-01-SIM-EXECUTION-CONVENTION-DESIGN.md`。
> 组合与风控说明（PHASE2-06，2026-12-16）：权重用 0~1 小数；当前价取最新日线收盘（无行情回退持仓最后价/成本价）；总权益 = 账户现金 + 持仓市值；止损/止盈按 (当前价−成本价)/成本价 与生效阈值比较（成分级优先，否则组合默认）；再平衡按 targetQty=floor(权益×目标权重/价格/每手)×每手；告警规则 MAX_SINGLE_WEIGHT(HIGH)/MAX_TOTAL_POSITION(MEDIUM)/STOP_LOSS(HIGH)/TAKE_PROFIT(LOW)，委托前试算另有 MAX_ORDER_AMOUNT/INSUFFICIENT_CASH/INSUFFICIENT_POSITION；成交后自动触发评估（只告警不阻断成交）；示例组合 PF-001 见 `file/phase26_portfolio_risk.sql`。
> 交易事件说明（PHASE2-04，2026-12-15）：`POST /trade/fills` 响应新增 `status`（ACCEPTED/BOOKED）；凭证由 entry 消费 Kafka `trade-events` 异步生成（幂等键 eventId + fillId），可在 `trade_voucher_link` / 重复投递 / `/trade/reconcile` 获取结果；`/trade/outbox/**` 为运维接口（Knife4j 分组「交易事件」）。
> 行情接口说明（PHASE2-05，2026-12-15）：`adjust=none` 返回未复权原值；`hfq` 股票按乘以后复权因子、ETF 按累计分红加；`qfq` 股票按 `f_t/f_latest`、ETF 按 `−(u_latest−u_t)`；非法 adjust 或日期返回 1000。响应项含 `preClose`/`turnoverRate`/`tradeStatus`，复权时附 `adjustFactor`（股票）或 `cumDividend`（ETF）。
> 分钟线默认覆盖沪深 300 成分 + 10 只常用 ETF（新浪源，约最近 2000 根）；指数默认 8 个：000001/399001/399006/000300/000905/000852/000688/000016。以上接口均已加 OpenAPI 中文说明与响应字段 schema，可在 Knife4j 查看。

**成交事件请求体：**

```json
{
  "fillId": "FILL-20260106-000001",
  "orderId": "ORD-20260105-000001",
  "accountId": "SIM-001",
  "code": "600000",
  "side": "BUY",
  "price": "9.90",
  "qty": 1000,
  "amount": "9900.00",
  "commission": "5.00",
  "stampDuty": "0.00",
  "transferFee": "0.10",
  "tradeDate": "2026-01-06"
}
```

### 3.5 区块链存证（PHASE2-07）

| 方法 | 路径 | 说明 |
|------|------|------|
| POST | /chain/anchor | 出块锚定（请求体可空：`period`、`includeAudit`、`limit`）；返回新区块与块内记录；无可锚定记录返回 1000。`period` 快照：无快照时 bizKey=`period@status`；载荷变化时追加 `period@status#N`（PHASE2-10） |
| GET | /chain/blocks?page=&size= | 区块列表（高度倒序分页） |
| GET | /chain/blocks/{height} | 区块详情 + 块内记录（按 recordIndex 升序） |
| GET | /chain/records/{recordType}/{bizKey} | 存证记录 + Merkle 证明（proofValid）+ 当前账簿重算比对（currentMatches）；recordType：VOUCHER / AUDIT_EVENT / PERIOD；bizKey：entry_id / log_id / 期间@状态 |
| GET | /chain/verify | 全量校验（只读）：链完整性 + 已存证数据哈希比对 + 未存证统计 + issues |
| POST | /chain/reconcile | 链上/链下对账并写入 chain_reconcile（PASS/FAIL） |
| GET | /chain/reconciles?limit= | 对账历史（默认 50，最多 200） |

> 区块链存证说明（PHASE2-07，2026-12-22；PHASE2-10 补充期间快照版本化；PHASE2-12：新凭证分录带 TRADE_ACCOUNT 辅助维度并参与 aux 哈希；旧凭证无维度、hash 不变）：`POST /chain/anchor {period}` 若该期间已有快照且 `periodPayloadHash` 与当前重算不一致（期间内新增凭证/状态变化），会追加新的快照 bizKey `period@status#N`（旧快照保留、旧区块不变）；`GET /chain/verify` 以最新快照（按 block_height 取最新）判断 matchedPeriods；因此期间新增凭证后需再调用一次 `anchor {period}`（或由 `run_paper.py finalize()` 自动处理 PERIOD_MISMATCH）。过渡方案（本地哈希账本 + Merkle 锚定，后续接 FISCO BCOS）：链上（chain_block/chain_record）只存哈希（载荷哈希/叶子哈希/Merkle 根/区块哈希），**业务明细（分录/金额/日期）不写进链上**，原文仍从 `GET /entry/{entryId}` 或账簿表读取；`GET /chain/records/VOUCHER/{entryId}` 用 `proofValid`（Merkle 证明）+ `currentMatches`（当前账簿重算比对）核对"当前原文与存证时一致"；`GET /chain/verify` 全量校验、`POST /chain/reconcile` 批量对账并留痕（新表 `chain_reconcile`）；`POST /chain/anchor` 只出块盖章，不生成凭证/不改余额。凭证哈希覆盖 entryId/entryDate/voucherNo/description/借贷合计/全部分录与辅助核算，**不含 status**（冲销/作废等合法状态流转不误报）；仅对 `status != DRAFT` 凭证、审计事件、期间当前状态快照（period@status）存证；每类记录唯一键 `(record_type, biz_key)` 防重复；`valid = chainValid 且已存证数据无哈希不一致`（未存证项只提示）。概念与还原/核对流程、全量校验与 Merkle 证明说明、数据模型说明、国内联盟链选型论证见 `docs/design/phase2/PHASE2-07-BLOCKCHAIN-DESIGN.md` §3.1~3.3、§四、§十。网关路由 `/chain/**` → entry 服务。

### 3.6 workflow / task

| 方法 | 路径 | 说明 |
|------|------|------|
| POST | /workflow/approval/start | 发起审批（body 必填 entryId；返回 processInstanceId） |
| GET | /workflow/approval/tasks?group=manager | 待办任务 |
| POST | /workflow/approval/complete/{taskId} | 按 taskId 完成任务（兼容旧入口） |
| POST | /workflow/approval/complete-by-entry/{entryId}?approved= | 按 entryId 完成审批（entry 内部使用） |
| POST | /task/reconciliation/run | 手动触发对账（4 条真实 SQL 规则） |
| GET | /task/reconciliation/runs | 最近对账运行记录 |
| GET | /task/reconciliation/results?runId= | 对账规则结果；不传 runId 取最近一次 |

> OpenAPI 网关入口：entry `/docs/entry/v3/api-docs`、task `/docs/task/v3/api-docs`；均返回标准 OpenAPI JSON，供前端 typegen。

### 3.7 建议下线的 Demo 接口

`/sentinel/**`、`/config/info`、`/test/**` 共 17 个端点，不对前端暴露，建议后续删除。

---

### 3.8 量化研究域（PHASE2-18，独立 domain `hakira-ledger-quant` 9045）

| 方法 | 路径 | 说明 |
|------|------|------|
| GET | /quant/industries | 申万2021 行业节点（SW21-MED + 6 个 L2），含 memberCount |
| GET | /quant/industry/members?industryCode= | 行业成员快照（不传=全部医药；L1 含全部二级；可传某二级） |
| GET | /quant/metrics | 指标字典（9 个 v0.1：TREND_STRENGTH/ROC20/VOL20/AMT20/RSI14/MA20/MA60/CLOSE_MA20_DIST/MA20_SLOPE） |
| POST | /quant/metrics/compute?tradeDate=&industryCode= | 计算并 upsert 该行业当日指标快照（需 QUANT_MANAGE） |
| GET | /quant/metrics/values?tradeDate=&code= | 单只股票当日 9 个指标值 |
| GET | /quant/rules | 规则列表（含 items） |
| GET | /quant/rules/{ruleId} | 规则详情（含 items） |
| POST | /quant/rules | 新建规则（TRIGGER/SCORE）；需 QUANT_MANAGE；body 见下 |
| PUT | /quant/rules/{ruleId} | 更新规则（version+1、整体替换 items，旧 run 保留 rule_version）；需 QUANT_MANAGE |
| POST | /quant/rules/{ruleId}/run?tradeDate= | 运行规则；TRIGGER 命中列表 / SCORE 0–100 分排名 + TopN(triggered=1) + detail；需 QUANT_MANAGE |
| GET | /quant/rules/{ruleId}/runs?limit=20 | 该规则运行历史 |
| GET | /quant/runs/{runId} | 运行详情 {run, results[]} |

> 量化规则请求 body：`{ruleId?, ruleName, ruleType:"TRIGGER"|"SCORE", logicOp?("AND"|"OR"), industryCode?, description?, topN?, status?, items:[{metricCode, operator?, threshold1?, threshold2?, weight?}]}`；TRIGGER 用 operator/threshold1(threshold2)，SCORE 用 weight。规则示例：`QR-MED-TRIGGER-V1`（RSI14<70 且趋势>0 且 VOL20<0.60 且 AMT20≥5000万）、`QR-MED-SCORE-V1`（趋势30+动量25+低波20+流动性15+RSI健康10，TopN=10）。写接口需 `X-User-Roles` 含 `QUANT_MANAGE`（ADMIN 已授）；读接口 JWT 即可。详见 PHASE2-18 设计。

### 3.9 量化决策与复盘（PHASE2-19；PHASE3-06 A2 增强）

| 方法 | 路径 | 说明 |
|------|------|------|
| POST | /quant/decisions | 从 rule run 生成 DRAFT 决策卡（RULE）：body {runId, accountId, totalBudget, maxItems?, exitPolicy?, note?, experimentId?, backfill?, backfillReason?}；取 run 中 triggered=1 的最多 maxItems；非回溯须 run.tradeDate==today，历史 run 须 backfill=true + backfillReason（backfill=1、formalEligible=false）；同事务写 snapshot；需 QUANT_MANAGE + X-User-Name；返回 detail |
| POST | /quant/decisions/manual | 手工决策（DRAFT，MANUAL）：body {accountId, decisionDate, dataCutoff?, totalBudget, exitPolicy?, note?, experimentId?, backfill?, backfillReason?, items[{code, plannedQty?, targetWeight?, note?}], memo?, sourceRefs[{type:ANNOUNCEMENT/ALERT, id}]}；decisionDate 须交易日、非回溯须 today；dataCutoff 默认决策日 15:00 且须 ≥15:00、≤now；items 1–100 且 plannedQty/targetWeight 二选一；sourceRefs.capturedAt 须 ≤min(cutoff, 决策日末)；需 QUANT_MANAGE + X-User-Name；返回 detail |
| GET | /quant/decisions?accountId=&date=&status=&source=&limit=20 | 决策列表（DRAFT/CONFIRMED/CLOSED/CANCELLED）；source=RULE/MANUAL 可选；limit 1–100；无服务端分页 |
| GET | /quant/decisions/attention?accountId=&limit=50 | FE-6 今日决策台读模型：四类卡片（DECISION_PENDING_CONFIRM / DECISION_PENDING_EXECUTION / DECISION_CLOSURE_EXCEPTION / DECISION_READY_TO_REVIEW），返回 {generatedAt, asOf, counts{pendingConfirm,pendingExecution,closureExceptions,readyToReview,total}, items}；limit 1–100 |
| GET | /quant/decisions/{decisionId} | {decision, items, review, memo, reviewPrecheck, legacy}；decision 含 source/backfill/exitPolicy 等；legacy 为旧数据只读提示 |
| GET | /quant/decisions/{decisionId}/review-precheck | 只读复盘前置：state=NOT_READY/READY/REVIEWED/LEGACY_READ_ONLY、canReview/canCancel、primaryBlocker、blockers[]/warnings[]/counts/executionWindow/formalEligible；无关联不再 1000 |
| GET | /quant/decisions/{decisionId}/360 | Decision 360 只读聚合：decisionDoc（memo/snapshot/provenance）、execution（orders/fills/vouchers/reconciliation/ops/auditLog）、review/reviewAudits/timeline/missing；legacy 数据 200 + legacyCompat |
| PUT | /quant/decisions/{decisionId}/memo | 决策说明书（仅 DRAFT；追加 memo_version，锁行）；body {question?, thesis?, assumptions?[], evidence?[], invalidation?[], alternatives?[{code, reason}], risks?[], note?}（a2-memo-v1）；需 QUANT_MANAGE + X-User-Name；确认后不可写 |
| POST | /quant/decisions/{decisionId}/confirm | DRAFT→CONFIRMED，冻结 memo 与 snapshot；MANUAL 须最小 memo（question/thesis/evidence≥1/invalidation≥1）；需 QUANT_MANAGE + X-User-Name |
| POST | /quant/decisions/{decisionId}/cancel | DRAFT 可取消（body {reason?}）；CONFIRMED 仅在零关联委托、无 review 且 reason 必填时可取消；需 QUANT_MANAGE + X-User-Name |
| GET | /quant/decisions/{decisionId}/preview?tradeDate= | T+1 预览（不落库）：openGapPct / hypoNetReturn(open,close,high) / openStop / intradayStop / takeProfit；按标准股票费率估算 |
| POST | /quant/decisions/{decisionId}/review | T+1 复盘（按显式 decision_id 的委托/成交，不读 strategy；每决策最多一次）：body {reviewDate?, exitReason?, followUp?, followUpNote?}；READY 才写；NOT_READY/ALREADY_REVIEWED 返回 resultCode=0 的 {applied:false, outcome, reviewCount, review, precheck}；需 QUANT_MANAGE + X-User-Name |
| POST | /quant/decisions/{decisionId}/review-audits | 追加复盘审核（append-only、auditNo 递增）：body {reviewId, requestId?, processVerdict:COMPLIANT/DEVIATION/UNKNOWN, processNote?, judgmentVerdict:RIGHT/WRONG/MIXED/INCONCLUSIVE, judgmentBasis, attribution?[{code, note}], sampleLimitations?[], nextLessons?[], evidenceRefs?[]}；需已有 review；requestId 幂等（request_hash 不含 auditNo）；需 QUANT_MANAGE + X-User-Name |
| GET | /quant/decisions/stats?accountId=&from=&to= | 累计：decisions/reviewed/winRate/cumulativeNetPnl/cumulativeFees/avgNetReturn/avgExcessReturn/profitFactor/maxDrawdownPct |


> 银行行业研究池：`quant_industry_node.SW21-BANK / quant_industry_member` 为按 A 股名称包含“银行”的 38 只非 ST/ACTIVE 银行研究池（source=`bank_name_pool_20261229`），**不是**官方申万 SW21-BANK 快照（官方快照仅 9 只）。`QR-BANK-SCORE-V1` 复用 `QR-MED-SCORE-V1` 的 5 个指标、权重、TopN10；所有 9 个指标定义共用，不新增指标 code。迁移：`file/phase49_quant_bank_industry.sql`。

> 服务端分页（2026-12-29，符合 KIMI-20261229-013）：`GET /quant/decisions` 与 `GET /quant/exit-decisions` 传入 `page`（从1开始）+ `size`（1..100）时返回 `{items,page,size,total,totalPages}`；不传 page 保留旧 `List` + limit 兼容。另有 `/quant/decisions/page`、`/quant/exit-decisions/page` 同形接口。`/quant/decisions` 的 items 带 `decisionType=BUY`，`/quant/exit-decisions` 的 items 带 `decisionType=SELL`。已验证：decisions total 26，exit-decisions total 133。

#### 3.9.1 SELL/EXIT 决策（与 BUY 决策同层级，2026-12-29）

| 方法 | 路径 | 说明 |
|------|------|------|
| GET | /quant/exit-decisions?accountId=&date=&status=&limit=20 | 卖出决策列表（decisionType=SELL；DRAFT/CONFIRMED）；limit 1–100；读接口 JWT |
| GET | /quant/exit-decisions/{exitDecisionId} | {decision, items, parentDecision, execution}；items 含 heldQty/availableQty/buyAmount/buyFees/avgCost/observedPrice/sellAmount/sellFees/netReturn/action/exitReason/detail；execution 为父 BUY decision 下同日的 SELL 委托/成交（沿用父子决策对账关系） |
| POST | /quant/exit-decisions | body {parentDecisionId, tradeDate, note?}；按父 BUY decision 的**开盘前未平持仓**、实际成交成本+买入费用、冻结 exitPolicy、tradeDate 09:30 开盘价生成 DRAFT 卖出决策；同 parent+date 幂等；需 QUANT_MANAGE + X-User-Name |
| POST | /quant/exit-decisions/{exitDecisionId}/confirm | DRAFT→CONFIRMED；需 QUANT_MANAGE + X-User-Name |

> SELL 决策约定：`source=EXIT_POLICY`，`dataCutoff=tradeDate 09:30`；`action=SELL` 只在开盘实际成本净收益命中 takeProfitNetPct 或 stopLossPct 时，`HOLD` 表示“开盘未触发，等待盘中/收盘”，不是最终持有结论。首版**不使用当日 high/low/close**（不做事后倒推）。同一 parent 的订单仍通过 trade_order.decision_id=parent 绑定，以保持既有 buy/sell 对账；exit decision 用 parentDecisionId+decisionDate 过滤 SELL 委托/成交。卖出决策与买入决策同层，前端可按类型页签/筛选展示。

> A2 约定：决策 source=RULE/MANUAL，确认时冻结 memo 与输入快照；委托通过 `POST /trade/orders` 的 `decisionId` 显式绑定（见 3.4），review 只按 `trade_order.decision_id` 取成交、不读 strategy，旧 `strategy=decisionId` 仅保留为历史只读线索（legacy）。PHASE2-19 旧决策的详情/360/precheck 仍 200 可读（legacy=true；CLOSED 且无 snapshot 的旧复盘显示 LEGACY_READ_ONLY）。exitReason：TAKE_PROFIT_NET / STOP_LOSS / TIME_EXIT / MANUAL；followUp：BULLISH/HOLD/BEARISH/NO_ACTION（只是观点，不做空）。确认、取消、复盘、memo、review-audits 均需 `QUANT_MANAGE` + 非空 `X-User-Name`；读接口 JWT 即可，不新增权限码。详见 [PHASE3-06 设计](phase3/PHASE3-06-DECISION-CLOSURE-2.0-DESIGN.md) v1.2 / [详细设计](../detailed-design/phase3/PHASE3-06-DECISION-CLOSURE-2.0-DETAILED-DESIGN.md) v1.2。实现：`hakira-ledger-quant/src/main/java/com/hakira/ledger/quant/controller/QuantDecisionController.java`。

### 3.10 大数据平台 B0 只读接口（PHASE3-02）

| 方法 | 路径 | 说明 |
|------|------|------|
| GET | /quant/bigdata/stream/jobs | 流作业每个 job_code 的最新 attempt + stale（RUNNING 且心跳>120s） |
| GET | /quant/bigdata/stream/runs?jobCode=&status=&limit= | 流作业 attempt 列表（limit 1–100，默认 20；返回 items/limit/total） |
| GET | /quant/bigdata/stream/runs/{runId} | 流作业 attempt 详情（input/committed offsets、checkpoint、stale、metrics） |
| GET | /quant/bigdata/stream/events/{eventId} | canonical 事件证据（stream_event_record + data + lineage） |
| GET | /quant/bigdata/stream/dlq?status=OPEN&limit= | DLQ 列表；status OPEN/RESOLVED/ALL（默认 OPEN）；含 resolvedAt/by/reason |
| GET | /quant/bigdata/snapshots?type=&tradeDate=&limit= | 数据快照列表（limit 1–100，默认 20） |
| GET | /quant/bigdata/snapshots/{snapshotId} | 快照详情（asOf/rowCount/checksum/qualityStatus/status/sourceRefsJson/lineage） |
| GET | /quant/bigdata/quality?dataset=&targetDate=&limit= | 日终质量结果 |
| GET | /quant/bigdata/pipeline-runs?pipelineDefinitionId=&tradeDate=&limit= | 日终 pipeline 账本列表 |
| GET | /quant/bigdata/pipeline-runs/{runId} | pipeline 逻辑 run + attempts（metrics/errorCode/outputSnapshotId） |

> B0（PHASE3-02）全部 `/quant/bigdata/**` 只读，需 `X-User-Roles` 含 `QUANT_VIEW`（ADMIN 已授）；无 HTTP 写/重放接口。起流/重放/日终/对账/解决 DLQ 走 `scripts/bigdata-ops.sh`（记账本 triggered_by）。事件写/快照数据由 Flink/Spark 内部产生。

### 3.11 实时风险与交易复核（PHASE3-03 B1）

| 方法 | 路径 | 说明 |
|------|------|------|
| GET | /quant/realtime/alerts | 统一告警列表（REALTIME + MARKET_QUOTE + legacy）：`source/status/severity/ruleCode/accountId/code/owner/overdue/from/to/includeSuperseded/includeReplay/origin/asOf/family/limit/offset`；REALTIME 默认仅返回 `has_live_occurrence=1` 的告警；纯 REPLAY 需 `includeReplay=true`；`family` CSV 可选（未知族→1000），不传含全部族 |
| GET | /quant/realtime/alerts/summary | 摘要：`asOf/includeReplay/family`；按严重度/规则计数、oldestUnhandled、legacy 计数；传 `family` 时只统计匹配 REALTIME（legacy 三计数为 0） |
| GET | /quant/realtime/alerts/{alertId} | 实时告警详情（仅 `ALT-`）：`asOf/occurrenceLimit`；occurrences/dispositions/suppressions/permissions/allowedActions 等 |
| GET | /quant/realtime/alerts/{alertId}/evidence | 证据链：`asOf`；canonical sourceEvents + observed/current 业务节点 + observations/dispositions/missing；asOf 下不返回 current 与未来值 |
| GET | /quant/realtime/rules | alert_rule 规则目录（B1 12 条 + PHASE3-04 MARKET_QUOTE 6 条）；可选 `family` 过滤；含参数/窗口/阈值/复核要求 |
| GET | /quant/realtime/eval-skips | 未评估/迟到跳过记录：`ruleCode/reasonCode/family/limit/offset` |
| POST | /quant/realtime/alerts/{alertId}/dispositions | 唯一写端点：`action` + `requestId`（幂等）等；`X-User-Name` 必填，`X-User-Roles` 权限按动作判定 |

> 权限：`ALERT_VIEW` 可读；写 `action` 需要 `ALERT_DISPOSE`（ACKNOWLEDGE/CLAIM/ASSIGN/START/COMMENT/ESCALATE/REQUEST_RECHECK/REQUEST_CLOSE/WITHDRAW_CLOSE_REQUEST/SUPPRESS/REVOKE_SUPPRESSION 等），`REVIEW_CLOSE` 需 `ALERT_CLOSE_REVIEW`，`RISK_OVERRIDE` 是独立权限。请求体字段：action/requestId/note/owner/closeResult/reason/basis/duplicateOfAlertId/suppressedUntil/suppressionId/reviewDecision/reviewNote。状态机、第二人复核、抑制、asOf 与重复键语义见 `docs/design/phase3/PHASE3-03-REALTIME-LEDGER-RISK-TRADE-REVIEW-DESIGN.md` v1.4；asOf 强制当前节点为 null。B1 实现/复核结果见 [测试报告](../test/phase3/PHASE3-03-REALTIME-LEDGER-RISK-TRADE-REVIEW-TEST-REPORT.md)。PHASE3-04 B2 起 `family` 允许 `MARKET_QUOTE`（行情异动 6 条规则）；market 告警证据见 3.12，列表/详情/处置仍复用本组端点。

### 3.12 持仓/关注行情与官方公告事件中心（PHASE3-04 B2）

| 方法 | 路径 | 说明 |
|------|------|------|
| GET | /quant/market/watchlist?source=&limit=&offset= | 有效关注（持仓 ∪ 启用手工关注）：`source=ALL/HOLDING/MANUAL`（默认 ALL）、`limit` 1–500 默认 100、`offset`；items 含持仓、手工阈值与上下文，真实 `total` |
| PUT | /quant/market/watchlist/{code} | 新增/更新手工关注（整体替换）：body {alertBelowPrice?, alertAbovePrice?, changePctAbs?, note?}（null 清空；两价 0<below<above；changePctAbs 在 (0,50]；小数≤4 位；code 须存在）；需 WATCHLIST_MANAGE + X-User-Name；返回 {code, action:CREATED/UPDATED, manual} |
| DELETE | /quant/market/watchlist/{code} | 删除手工关注行（幂等，不影响持仓自动范围）：返回 {code, deleted}；需 WATCHLIST_MANAGE + X-User-Name |
| GET | /quant/market/quotes?code=&stale=&asOf=&limit=&offset= | 有效范围行情（最新快照 + 新鲜度/会话/来源健康）：`code` 可 CSV、`stale=true/false`、`asOf?`、`limit` 1–500 默认 100、`offset`；顶层 source/isPoc/sessionPhase/calendarCovered/sourceHealth/coverage/notice；items 含 snapshot/freshness/stale/staleReason/dataAgeSeconds/thresholds |
| GET | /quant/market/summary | 行情/公告中心摘要：watchlist、quotes、sourceHealth、alerts（MARKET_QUOTE）、announcements（pendingReview/reviewed/misassociated/notLinked/coverage）+ source/isPoc/notice |
| GET | /quant/market/announcements?status=&code=&from=&to=&includeUnlinked=&limit=&offset= | 公告列表：status CSV（PENDING_REVIEW/REVIEWED/MISASSOCIATED/NOT_LINKED；默认前三种，另可用 includeUnlinked=true）、code、from/to（时间范围 `[from,to)`）、limit 1–100 默认 20、offset；真实分页 |
| GET | /quant/market/announcements/summary | 公告计数：pendingReview/reviewed/misassociated/notLinked + coverage；source CNINFO/isPoc/notice |
| GET | /quant/market/announcements/{announcementKey} | 公告详情：links/holdings、evidence.quoteContext、actions、reviews、revisions；`inferences=[]`，无情绪/预测字段；未知公告→1000 |
| POST | /quant/market/announcements/{announcementKey}/review-actions | 公告复核动作：body {action:MARK_REVIEWED/MARK_MISASSOCIATED/REOPEN_REVIEW, requestId（必填，幂等）, code?, reason?, note?}；MARK_MISASSOCIATED 需 code+reason，REOPEN_REVIEW 需 reason；状态：PENDING_REVIEW→REVIEWED/MISASSOCIATED，REVIEWED/MISASSOCIATED→PENDING_REVIEW；需 ANNOUNCEMENT_REVIEW + X-User-Name；返回复核结果含 stateAfterJson |
| GET | /quant/market/alerts/{alertId}/evidence?asOf=&occurrenceLimit= | market 告警证据（仅 `family=MARKET_QUOTE`，其他→1000 指引用 B1）：occurrenceLimit 1–100 默认 20；occurrences/quotes/canonical/dispositions/suppressions/missing/notes；传 asOf 时当前节点 current=null |

> B2 约定：前缀 `/quant/market`（gateway 9000 → quant 9045）。读需 `ALERT_VIEW`；写 `WATCHLIST_MANAGE` / `ANNOUNCEMENT_REVIEW` 且 `X-User-Name` 必填（同事务写 audit_log）；告警处置复用 B1 权限与 `/quant/realtime/alerts/{id}/dispositions`。行情主源 `EASTMONEY_PUSH2`（POC），传输失败时可回退公开 POC `TENCENT_QT`（source 明示实际来源、isPoc=true）、公告源 `CNINFO`（POC），响应带 source/isPoc/notice；无来源的情绪分数、目标价、涨跌预测不提供（`inferences` 恒 `[]`），未知值用 `null`。`quotes` 与 market 证据支持 `asOf`（`visible_at ≤ asOf`，晚于当前+60s→1000），其他列表不提供 asOf。分页返回真实 `total`。实现：`hakira-ledger-quant/src/main/java/com/hakira/ledger/quant/market/controller/MarketController.java`；详见 [PHASE3-04 设计](phase3/PHASE3-04-WATCHLIST-MARKET-ANNOUNCEMENT-DESIGN.md) v1.2 / [详细设计](../detailed-design/phase3/PHASE3-04-WATCHLIST-MARKET-ANNOUNCEMENT-DETAILED-DESIGN.md) v1.2。

### 3.13 日终规模化底座 B3-lite 只读接口（PHASE3-05）

| 方法 | 路径 | 说明 |
|------|------|------|
| GET | /quant/bigdata/b3/overview?tradeDate= | B3 三阶段摘要（tradeDate 必填）：stages（AUDIT_FULL/MARKET_QUALITY_SNAPSHOT/RECONCILE_STREAM_BATCH 最新 attempt 状态）、audit（dailyAnomalyCount/reconcileOnlyCount/byRule）、marketDaily（snapshotId/qualityStatus/rowCount/scopeCapturedAt 等）、reconcile（overall）；无记录 200 空态 |
| GET | /quant/bigdata/b3/audit/findings?tradeDate=&attemptId=&ruleCode=&deliveryClass=&limit=&offset= | 全量审计 findings：默认最新 AUDIT_FULL attempt；deliveryClass=DAILY_ANOMALY/RECONCILE_ONLY；limit 1–100 默认 20；items 含证据、subjectId 为裸值；真实 total |
| GET | /quant/bigdata/b3/market-daily/{snapshotId}?limit=&offset= | 仅 `MARKET_QUOTE_DAILY` 快照详情（其他类型→1000）：manifest + sourceRefs（scope/missing/coverageScope/notFullMarket/isPoc）+ items（每代码一行，含 quoteMissing）；limit 1–500 默认 100 |
| GET | /quant/bigdata/b3/reconcile/summary?tradeDate=&attemptId= | 流批对账 summary：默认最新 RECONCILE_STREAM_BATCH attempt；overall/rules/auditAttemptId/cutoff/reconciledAt；无 attempt 时 200 {attemptId:null, overallStatus:NOT_RUN} |
| GET | /quant/bigdata/b3/reconcile/diffs?tradeDate=&attemptId=&ruleCode=&explained=&limit=&offset= | 对账差异列表：explained=true/false；limit 1–100 默认 20；items 含 diffType/reasonCode/explained/explanation/evidence；空态 200、真实 total |

> B3 约定：前缀 `/quant/bigdata/b3`，全部只读且需 `QUANT_VIEW`，无 HTTP 写/触发端点；日终执行走主机侧 `scripts/b3-ops.sh`（audit-full / market-quality / reconcile / daily / status / cutover-status）；attemptId 如传须属于该 tradeDate/stage。实现：`hakira-ledger-quant/src/main/java/com/hakira/ledger/quant/b3/controller/B3DailyController.java`；详见 [PHASE3-05 设计](phase3/PHASE3-05-DAILY-AUDIT-QUALITY-RECONCILE-DESIGN.md) v1.1 / [详细设计](../detailed-design/phase3/PHASE3-05-DAILY-AUDIT-QUALITY-RECONCILE-DETAILED-DESIGN.md) v1.1。

### 3.14 研究数据底座（PHASE3-07 R1）

| 方法 | 路径 | 说明 |
|------|------|------|
| GET | /quant/research/overview | 研究底座只读概览：industrySnapshots/latestDatasetVersions/latestFactorBatches/latestDatasetBuild/counts + r2（PHASE3-08 增量）；healthcheck 消费 |
| GET | /quant/research/industries/snapshots?standardCode=&status=&limit=&offset= | 行业快照列表（含 authority/source/licenseRef/licenseNote/isOfficial/isPoc/asOfDate/capturedAt/计数/status；status 默认 PUBLISHED） |
| GET | /quant/research/industries/tree?standardCode=&asOf=&snapshotId= | 多标准/多根递归森林：standards[] 含 roots[]/orphans[]/warnings[]、capturedAt/capturedAfterAsOf、authority/isOfficial/isPoc/licenseRef/licenseNote；按 asOf 时点解析 |
| GET | /quant/research/industries/members?industryCode=&standardCode=&asOf=&snapshotId=&includeDescendants= | 指定 T 或显式快照的行业成员（industryCode 必填，includeDescendants 默认 true）；无快照返回 resolution=NO_SNAPSHOT 与空 members；不可达→1000 |
| GET | /quant/research/dataset-versions?datasetCode=&asOfDate=&status=&limit=&offset= | DatasetVersion 列表 |
| GET | /quant/research/dataset-versions/{id} | 版本详情：components[]/coverageSummary/quality[]/lineageEdges[]/sourceRefs/limitations |
| GET | /quant/research/dataset-versions/{id}/coverage?from=&to= | 逐交易日覆盖；区间过大（>2000 行未缩窄）→1000 |
| GET | /quant/research/universe-snapshots?datasetVersionId=&asOfDate=&industryCode=&limit=&offset= | UniverseSnapshot 列表 |
| GET | /quant/research/universe-snapshots/{id} | 详情：filters/excludedSummary/limitations/dataset/industry/checksum/frozenAt/createdBy/At |
| GET | /quant/research/universe-snapshots/{id}/items?code=&industryCode=&limit=&offset= | 代码表（limit 默认 100、≤500；code 升序；真实 total） |
| POST | /quant/research/universe-snapshots | 冻结 UniverseSnapshot（按 checksum 幂等）：body {universeKind:ALL_A_SHARE/INDUSTRY, asOfDate, datasetVersionId, standardCode?, industryCode?, industrySnapshotId?, includeDescendants?, filters?}；ALL_A_SHARE 不接受行业字段，INDUSTRY 需 industryCode；filters 仅 requireBarOnT/excludeTradeStatuses/markets/boards/minAvgAmount20；需 QUANT_MANAGE + X-User-Name；返回 detail + reused |
| GET | /quant/research/factors | 因子目录（9 个 v1 + 定义字段/版本/definitionHash/definitionVerified） |
| GET | /quant/research/factors/{metricCode}/versions | 因子定义版本历史 |
| POST | /quant/research/factor-batches | 按冻结 universe 计算因子（每 metric 一批，同 inputChecksum 复用）：body {universeSnapshotId, metricCodes?, tradeDate?}（tradeDate 若传须等于 universe.asOfDate）；需 QUANT_MANAGE + X-User-Name；返回 {tradeDate, datasetVersionId, universeSnapshotId, engineVersion, batches[]} |
| GET | /quant/research/factor-batches?metricCode=&tradeDate=&universeSnapshotId=&datasetVersionId=&status=&limit=&offset= | FactorBatch 列表 |
| GET | /quant/research/factor-batches/{batchId} | 批次详情（counts/missingReasons/stats/lineage/error/时间戳/createdBy） |
| GET | /quant/research/factor-batches/{batchId}/values?code=&status=&anomalyOnly=&limit=&offset= | 完整网格/缺失/异常：status=OK/MISSING/INVALID；limit 默认 100（≤500）；真实分页 |
| GET | /quant/research/benchmarks | 基准目录：指数列表 + 行业等权配置 |
| GET | /quant/research/benchmarks/series?benchmarkCode=&datasetVersionId=&from=&to= | 指数基准序列（只读计算） |
| GET | /quant/research/benchmarks/industry-equal-weight?industryCode=&datasetVersionId=&standardCode=&industrySnapshotId=&from=&to= | 行业等权序列（只读计算；不使用 as_of > t 的快照） |

> R1 约定：前缀 `/quant/research`（gateway 9000 → quant 9045）。全部 GET 需 `QUANT_VIEW`；2 个 POST 需 `QUANT_MANAGE` + 非空 `X-User-Name`（同事务 audit_log）。列表 limit 默认 20（1–200）、offset 默认 0，items/values 默认 100（≤500），total 为真实 COUNT；空态 200。warnings 为对象数组（如 INDUSTRY_TREE_CYCLE / INDUSTRY_TREE_ORPHAN / INDUSTRY_SNAPSHOT_CAPTURED_AFTER_ASOF），limitations 为 string[]；来源字段 authority/isOfficial/isPoc/licenseRef/licenseNote 必须保留（人工种子标非官方）。实现：`hakira-ledger-quant/src/main/java/com/hakira/ledger/quant/research/controller/ResearchController.java`；详见 [PHASE3-07 设计](phase3/PHASE3-07-RESEARCH-DATA-FOUNDATION-DESIGN.md) v1.2 / [详细设计](../detailed-design/phase3/PHASE3-07-RESEARCH-DATA-FOUNDATION-DETAILED-DESIGN.md) v1.2。

### 3.15 因子验证、策略回测与实验预登记（PHASE3-08 R2）

| 方法 | 路径 | 说明 |
|------|------|------|
| POST | /quant/research/factor-panels | 请求因子面板（每个 metric 独立面板）：body {datasetVersionId, universeSnapshotId, metricCodes?, dateFrom, dateTo}；校验 dataset/universe asOf 一致与行业窗口守卫；需 QUANT_MANAGE + X-User-Name；返回 {panels:[panelDetail + reused]}；初始 REQUESTED，Spark 异步计算 |
| GET | /quant/research/factor-panels?metricCode=&datasetVersionId=&universeSnapshotId=&status=&dateFrom=&dateTo=&limit=&offset= | 因子面板列表（真实分页） |
| GET | /quant/research/factor-panels/{panelId} | 面板详情（计数/覆盖率/missingReasons/stats/error；warnings/limitations 为创建时冻结快照） |
| GET | /quant/research/factor-panels/{panelId}/values?tradeDate=&code=&status=&anomalyOnly=&limit=&offset= | 面板值（真实分页）：status=OK/MISSING/INVALID、anomalyOnly；limit 默认 100（≤500）；items 含 tradeDate/code/value/valueStatus/reasonCode/anomalyFlags |
| POST | /quant/research/factor-validations | 请求因子验证（IC/RankIC/分层/衰减）：body {panelId, dateFrom?, dateTo?, horizons?, quantileCount?, minObs?, minDates?, requestId?, reproduceOf?}；horizons 为 1..8 个 1..120 整数（默认 1/2/3/5/10/20）、quantileCount 2–10 默认 5、minObs 默认 20、minDates 默认 20；需 QUANT_MANAGE + X-User-Name；返回 validationDetail（REQUESTED/reused） |
| GET | /quant/research/factor-validations?panelId=&metricCode=&status=&sampleStatus=&limit=&offset= | 验证列表 |
| GET | /quant/research/factor-validations/{validationId} | 验证详情：horizons/参数、sampleStatus、horizonSummaries、warnings、limitations、resultHash |
| GET | /quant/research/factor-validations/{validationId}/daily?horizonDays=&from=&to=&limit=&offset= | 逐日 IC/RankIC 序列（limit 默认 100 ≤500）；items 含 signalDate/horizonDays/entryDate/exitDate/n/ic/rankIC/quantileReturns 等 |
| POST | /quant/research/factor-correlations | 请求因子相关性（同日跨股票 Spearman）：body {panelAId, panelBId, dateFrom?, dateTo?, minObs?, minDates?, method?, requestId?, reproduceOf?}；method 仅 SPEARMAN；两 panel 须同 dataset/universe；需 QUANT_MANAGE + X-User-Name；返回 correlationDetail（REQUESTED/reused） |
| GET | /quant/research/factor-correlations?panelAId=&panelBId=&status=&limit=&offset= | 相关性列表 |
| GET | /quant/research/factor-correlations/{correlationId} | 相关性详情：nDates/nObs/mean/std/min/max/positiveRatio/sampleStatus/daily；warnings/limitations 冻结快照 |
| POST | /quant/research/strategies | 创建不可变策略版本：body {strategyName, description?, ruleType:SCORE/TRIGGER, logicOp?（仅 TRIGGER：AND/OR）, topN 1–100, weighting:EQUAL_WEIGHT/SCORE_PROPORTIONAL（TRIGGER 仅 EQUAL_WEIGHT）, items[], rebalance（必填）{frequency:DAILY/EVERY_N_DAYS, n?}, exitPolicy?, executionPolicy?:NEXT_OPEN, previousStrategyVersionId?, sourceRuleId?}；SCORE item {metricCode, metricVersion, weight}，TRIGGER item {metricCode, metricVersion, operator, threshold1, threshold2?}；同 definitionHash 复用；需 QUANT_MANAGE + X-User-Name |
| GET | /quant/research/strategies?ruleType=&status=&limit=&offset= | 策略版本列表 |
| GET | /quant/research/strategies/{strategyVersionId} | 策略版本详情（spec/definitionHash/versionNo/previous） |
| POST | /quant/research/backtests | 创建回测请求（初始 REQUESTED，由 research-ops 执行）：body {strategyVersionId, datasetVersionId, universeSnapshotId, factorPanelIds[], startDate, endDate, benchmark?{benchmarkCode?, methodVersion?}（缺省 IDX-000300）, initialPortfolioState?{cash, positions[{code, qty, avgCost}]}, participationRate?（0<r≤1，默认 0.10）, feeModel?, executionPolicy?:NEXT_OPEN, orderType?:MARKET, tif?:DAY, engineVersion?, requestId?, reproduceOf?}；factorPanelIds 须与策略所需面板精确匹配；同 inputChecksum 复用；需 QUANT_MANAGE + X-User-Name |
| GET | /quant/research/backtests?strategyVersionId=&datasetVersionId=&universeSnapshotId=&status=&inputChecksum=&reproduceOf=&limit=&offset= | 回测列表 |
| GET | /quant/research/backtests/{backtestId} | 回测详情：参数、metrics、warnings、limitations、resultHash、status、initialEquity、reused? |
| GET | /quant/research/backtests/{backtestId}/equity?from=&to= | 回测日权益/基准序列（按 tradeDate 升序） |
| GET | /quant/research/backtests/{backtestId}/trades?signalDate=&executionDate=&code=&status=&side=&limit=&offset= | 回测成交/跳过明细（limit 默认 100 ≤500；真实分页） |
| GET | /quant/research/backtests/{backtestId}/positions?tradeDate=&code=&limit=&offset= | 回测逐日持仓（tradeDate 缺省 endDate；limit 默认 100 ≤500） |
| POST | /quant/research/experiments | 实验预登记（直接 REGISTERED，不可变、无修改接口）：body {title, hypothesis, falsificationCondition, windowStartDate, windowEndDate, datasetVersionId, universeSnapshotId, strategyVersionId, backtestRunId?, benchmark?, primaryMetric:NET_RETURN/EXCESS_RETURN/MAX_DRAWDOWN/WIN_RATE/PROFIT_FACTOR, successCriteria{operator, threshold}, minSamples（≥20、≤10000）, sampleUnit?:DECISION_CYCLE, exclusionRules?, stoppingRules?, autoConfirmAllowed?, requestId?}；同 definitionHash 复用；需 QUANT_MANAGE + X-User-Name |
| GET | /quant/research/experiments?status=&strategyVersionId=&datasetVersionId=&primaryMetric=&limit=&offset= | 实验列表 |
| GET | /quant/research/experiments/{experimentId} | 实验详情（spec/warnings/limitations/linkedDecisionCount/registeredBy/At/definitionHash） |
| GET | /quant/research/experiments/{experimentId}/decisions?limit=&offset= | 实验关联决策（只读） |
| POST | /quant/research/experiments/{experimentId}/new-version | 以旧实验创建新版本：body 同创建（不含 group/version/previous）；同 group、versionNo+1、previous=旧；同 group 相同 definitionHash→1000；需 QUANT_MANAGE + X-User-Name |
| POST | /quant/research/reports | 生成不可变 Research Report 快照：body {reportType:FACTOR_VALIDATION/FACTOR_CORRELATION/BACKTEST/EXPERIMENT_REGISTRATION, refId}；仅对终态对象；同 ref+payload hash 复用；payload 含 conclusion.level=DESCRIPTIVE_ONLY、verdict=null；需 QUANT_MANAGE + X-User-Name |
| GET | /quant/research/reports?reportType=&refId=&limit=&offset= | Research Report 列表 |
| GET | /quant/research/reports/{reportId} | Research Report 详情：payload/markdown/reportHash/generatedBy/At |

> R2 约定：前缀 `/quant/research`，全部 GET 需 `QUANT_VIEW`；全部 POST 需 `QUANT_MANAGE` + 非空 `X-User-Name`（同事务 audit_log）。列表 limit 默认 20（1–200），values/trades/daily 默认 100（1–500），total 为真实 COUNT；POST 返回 reused=true 表示复用既有对象；创建后由 `scripts/research-ops.sh`（factor-panel-build / factor-validate / factor-correlate / backtest）出 Spark one-shot 执行异步作业，HTTP 不直接计算；GET overview 的 r2 块为只读增量。warnings 为对象数组、limitations 为 string[]，均为创建时冻结快照；报告与 sampleStatus 只作历史描述，不作“策略有效”结论。实现：`hakira-ledger-quant/src/main/java/com/hakira/ledger/quant/research/r2/controller/R2Controller.java`；详见 [PHASE3-08 设计](phase3/PHASE3-08-FACTOR-VALIDATION-BACKTEST-EXPERIMENT-DESIGN.md) v1.3 / [详细设计](../detailed-design/phase3/PHASE3-08-FACTOR-VALIDATION-BACKTEST-EXPERIMENT-DETAILED-DESIGN.md) v1.3。

### 3.16 评估标准与评估报告（PHASE3-09 R3）

| 方法 | 路径 | 说明 |
|------|------|------|
| POST | /quant/research/evaluations | 同步生成（或复用）评估报告快照：body 仅允许 {experimentId, asOfDate, requestId?}；实验须 REGISTERED，asOfDate 须交易日、≤今天、≥登记日与窗口开始；同 experiment+asOf 同数据同 reportHash 返回 reused=true（新数据→新报告），requestId 幂等（异 payload→1000 REQUEST_ID_CONFLICT）；需 QUANT_MANAGE + X-User-Name；返回报告详情 + reused，新建写 audit QUANT_EVALUATION_REPORT_CREATE |
| GET | /quant/research/evaluations?experimentId=&conclusionLevel=&sampleStatus=&verdict=&asOfFrom=&asOfTo=&limit=&offset= | 评估报告列表（generatedAt DESC, reportId DESC）：conclusionLevel=EXPLORATORY/FORMAL；sampleStatus=WINDOW_OPEN/INSUFFICIENT_SAMPLE/INSUFFICIENT_PRIMARY_METRIC/STOPPED_BEFORE_THRESHOLD/READY；verdict=CRITERIA_MET/CRITERIA_NOT_MET/STOPPED_BY_RULE/INCONCLUSIVE；limit 默认 20 最大 200；真实 total |
| GET | /quant/research/evaluations/{reportId} | 报告详情：reportId/reportHash、experiment 冻结信息与 refs、asOfDate、windowClosed、conclusionLevel、sampleStatus、verdict/verdictReason、blockingReasons、primaryMetric/primaryMetricValue/primaryMetricN、counts、metrics、comparison（人工 vs 规则描述性对照）、stopping、warnings/limitations、sampleDigest、disclaimer、generatedBy/At、markdown；未知→1000 EVALUATION_NOT_FOUND |
| GET | /quant/research/evaluations/{reportId}/samples?source=&disposition=&excluded=&formalEligible=&inFormalSample=&inMetric=&limit=&offset= | 逐决策样本（真实分页，按 decision_date, decision_id 升序）：source=RULE/MANUAL、disposition=REVIEWED/OPEN/NO_TRADE/CANCELLED，excluded/formalEligible/inFormalSample/inMetric 为布尔过滤；limit 默认 50 最大 200；items 含 decisionId/decisionDate/accountId/source/disposition/excluded/exclusionReasons/formalEligible/formalReasons/inFormalSample/inMetric/reviewId/netReturn/netPnl/benchmarkReturn/excessReturn/mae/mfe/win/fees/pairKey 等 |
| GET | /quant/research/evaluations/{reportId}/export?format= | 导出评估报告：format=json 或 markdown（默认 markdown）；成功时直接返回原始文件（不包 Result）：Content-Disposition attachment，filename=evaluation-{reportId}.json/.md；非法 format→1000 INVALID_EXPORT_FORMAT |

> R3 约定：前缀 `/quant/research/evaluations`（gateway 9000 → quant 9045）。GET/export 需 `QUANT_VIEW`；POST 需 `QUANT_MANAGE` + 非空 `X-User-Name`；不新增权限码，无 PUT/PATCH/DELETE。评估报告为不可变快照；`conclusionLevel=EXPLORATORY`（样本不足/窗口未开→没有已验证结论，`verdict=null`）或 `FORMAL`（sampleStatus=READY 才可能 `CRITERIA_MET`/`CRITERIA_NOT_MET`/`STOPPED_BY_RULE`/`INCONCLUSIVE`）；`CRITERIA_MET` 仅限该实验窗口与预登记口径，不构成投资建议，也不代表策略有效。POST 失败不落行（1000 + 稳定 reasonCode，如 `EXPERIMENT_NOT_FOUND`/`AS_OF_IN_FUTURE`/`AS_OF_NOT_TRADING_DAY`）；全部 GET/export 无副作用。实现：`hakira-ledger-quant/src/main/java/com/hakira/ledger/quant/evaluation/controller/EvaluationController.java`；详见 [PHASE3-09 设计](phase3/PHASE3-09-EVALUATION-STANDARD-REPORT-DESIGN.md) v1.1 / [详细设计](../detailed-design/phase3/PHASE3-09-EVALUATION-STANDARD-REPORT-DETAILED-DESIGN.md) v1.1。

### 3.17 自动化日跑与全链复现（PHASE3-10 A3）

| 方法 | 路径 | 说明 |
|------|------|------|
| GET | /quant/automation/overview?tradeDate=&pipelineDefinitionId= | 自动化日跑概览：tradeDate 缺省=最近有 run 的日（无记录用今天）；按 ACTIVE 定义列 latestRun 摘要（status/currentStage/waitingReason/executionDate/formalDeadlineAt/pendingConfirmationCount/triggeredBy/triggerSource/latestReplay）；返回 {tradeDate, asOf, pipelines[]} |
| GET | /quant/automation/pipelines?status=&limit=&offset= | 日跑定义列表（limit 默认 20 最大 100；真实 total）：items 含 pipelineDefinitionId/pipelineName/versionNo/status/definitionHash/definition/createdBy/At/updatedBy/At |
| GET | /quant/automation/pipelines/{pipelineDefinitionId} | 日跑定义详情（同上）；未知→1000 DAILY_PIPELINE_NOT_FOUND |
| POST | /quant/automation/pipelines | 创建日跑定义：body {pipelineDefinitionId?（P3_A3_ 前缀，可自动生成）, pipelineName（1..128）, definition}；definition 须 schemaVersion=a3-daily-def-v1、lanes 1..20（laneKey/ruleId/accountId/portfolioId/totalBudget 必填，maxItems?/exitPolicy?/experimentId?/note?/enabled?）、至少 1 个 enabled=true；dataReadiness?{minBarRows?, requireB0DailyClose?, requireB3Daily?}；需 QUANT_MANAGE + X-User-Name；返回定义详情，写 A3_PIPELINE_CREATED |
| PUT | /quant/automation/pipelines/{pipelineDefinitionId} | 更新日跑定义（versionNo+1，新 definitionHash；不改既有 run 的定义快照）：body {pipelineName?, definition?, status?:ACTIVE/PAUSED} 至少一项；需 QUANT_MANAGE + X-User-Name；返回新详情，写 A3_PIPELINE_UPDATED |
| GET | /quant/automation/daily-runs?tradeDate=&pipelineDefinitionId=&status=&runMode=&experimentId=&limit=&offset= | 日跑列表（真实分页）：status=PENDING/RUNNING/WAITING_CONFIRMATION/SUCCESS/FAILED/CANCELLED/SKIPPED/EXPIRED；runMode=NORMAL/BACKFILL；experimentId 按本 run EVALUATION 或 DECISION_CREATE 的 experiment_id 过滤；items 为 run 摘要 |
| GET | /quant/automation/daily-runs/{dailyRunId} | 日跑详情：{dailyRun（含 dailyRunId/status/currentStage/waitingReason/executionDate/formalDeadlineAt/definitionHash/triggeredBy/triggerSource/backfillReason/requestId/canRetry/canCancel/confirmationWindowClosed）, definitionSnapshot, autoConfirmPolicy, stages（最新 attempt + runId/attemptId/status/error/metrics）, pendingDecisions, reports, latestReplay, counts, links}；未知→1000 DAILY_RUN_NOT_FOUND |
| POST | /quant/automation/daily-runs | 创建或推进日跑（ensure&advance；无独立 resume）：body {pipelineDefinitionId, tradeDate, runMode?:NORMAL/BACKFILL, backfillReason?, requestId?}；BACKFILL 必须 backfillReason 1..500；NORMAL 同 def+tradeDate 自然键幂等返回既有；BACKFILL 每次新 runSeq（同 requestId 幂等）；requestId≤64，异内容→1000 REQUEST_ID_CONFLICT；锁忙→1000 DAILY_RUN_LOCK_BUSY；需 QUANT_MANAGE + X-User-Name（记 triggered_by，triggerSource=MANUAL）；返回 detail（即使 status=FAILED/WAITING_CONFIRMATION 也 resultCode=0） |
| POST | /quant/automation/daily-runs/{dailyRunId}/retry | 重试 FAILED 日跑（崩溃 RUNNING 先收口再续跑）：body 可空；从失败阶段新建 attempt 续跑，其他状态→1000 DAILY_RUN_INVALID_STATE；需 QUANT_MANAGE + X-User-Name；返回 detail，写 A3_DAILY_RUN_RETRIED |
| POST | /quant/automation/daily-runs/{dailyRunId}/cancel | 取消日跑（不撤单、不删业务事实）：body {reason}（1..500 必填）；仅 PENDING/WAITING_CONFIRMATION/EXPIRED/FAILED→CANCELLED，其他→1000 DAILY_RUN_INVALID_STATE；需 QUANT_MANAGE + X-User-Name；返回 detail，写 A3_DAILY_RUN_CANCELLED |
| POST | /quant/automation/daily-runs/{dailyRunId}/verify | 生成/复用全链回放 manifest（只追加 quant_chain_replay，不改业务事实）：body 可空；RUNNING→1000 DAILY_RUN_LOCK_BUSY；返回 {replayId, valid, issueCount, manifestHash, reused, manifest}；需 QUANT_MANAGE + X-User-Name；写 A3_DAILY_RUN_VERIFIED |
| GET | /quant/automation/daily-runs/{dailyRunId}/replays?limit=&offset= | 回放列表（真实分页）：items 含 replayId/manifestHash/valid/issueCount/createdBy/createdAt 等；未知→1000 DAILY_RUN_NOT_FOUND |
| GET | /quant/automation/replays/{replayId} | 回放详情（含 manifestJson、issuesJson、valid、issueCount、createdBy/At）；未知→1000 REPLAY_NOT_FOUND |
| GET | /quant/automation/daily-runs/{dailyRunId}/lineage?limit= | 全链 lineage 只读图：nodes[]/edges[]/truncated/nodeCount/edgeCount；limit 节点上限默认 2000（≤2000）；未知→1000 DAILY_RUN_NOT_FOUND |
| GET | /quant/automation/attention?tradeDate= | 今日注意力卡片（默认最近 run 日/今天）：{tradeDate, asOf, cards[]}，type=DAILY_RUN_FAILED/DAILY_RUN_WAITING_CONFIRMATION/DAILY_RUN_EXPIRED/CHAIN_VERIFY_INVALID/EXPERIMENT_STOPPED；card 含 type/severity/title/summary/refs/actions |
| GET | /quant/automation/experiments/{experimentId}/status | 实验日跑/停止状态：{experimentId, stopped, stopsAt, stopReportId, stopTriggered[], latestReport?, latestRunRefs[]}（latestReport 含 reportId/asOfDate/conclusionLevel/sampleStatus/verdict/stoppingFired） |
| POST | /quant/automation/tick | 调度 tick：body 可空或 {pipelineDefinitionId?}；先过期超时 WAITING，再续跑全部未终态 run（含 PAUSED 定义既有 run），仅 ACTIVE 且数据就绪时为 today 创建 NORMAL run；返回 {asOf, results:[{pipelineDefinitionId, outcome, dailyRunId?, status?, reason?}]}（outcome=ADVANCED/NOOP/EXPIRED/SKIPPED/FAILED/LOCK_BUSY 等）；需 QUANT_MANAGE + X-User-Name |

> A3 约定：前缀 `/quant/automation`（gateway 9000 → quant 9045）。GET 需 `QUANT_VIEW`；全部 POST/PUT 需 `QUANT_MANAGE` + 非空 `X-User-Name`（缺失→1000 MISSING_OPERATOR，写入 triggered_by 与 A3_* audit_log）；无新权限码。列表 limit 默认 20（1–100）、offset≥0，total 为真实 COUNT；日期 yyyy-MM-dd、时间 ISO-8601 +08:00。**自动确认默认 OFF**：`a3.auto-confirm.mode` / 环境变量 `A3_AUTO_CONFIRM_MODE` 仅 `OFF`/`EXPERIMENT_ONLY`，创建 daily run 时冻结进 `autoConfirmPolicy`，全程按快照；没有 HTTP 接口能把任意 DRAFT 批量确认。即使 `EXPERIMENT_ONLY`，也须 AUTO_CONFIRM 内部闸门全部通过（NORMAL、RULE、非回溯、预登记且 autoConfirmAllowed=true、窗口内、未停止、规则版本对齐、正式闸门通过且在 formalDeadlineAt 前）才以 `system:a3-auto-confirm` 调 A2 confirm；OFF 时只统计待人工确认，决策留 DRAFT。写语义：`POST daily-runs` 是 ensure&advance（NORMAL 按 def+tradeDate 自然键幂等；BACKFILL 每次新 runSeq、以 requestId 幂等；无可单独 resume 端点；FAILED/WAITING 的 detail 仍 resultCode=0，锁忙 1000）；retry 仅 FAILED 或崩溃 RUNNING；cancel 不改委托/凭证且仅限 PENDING/WAITING/EXPIRED/FAILED；verify 只追加 replay，不重算业务；tick 不重做已成功阶段，PAUSED 定义不新建 run。自动步骤操作人 `system:a3-daily`。实现：`hakira-ledger-quant/src/main/java/com/hakira/ledger/quant/automation/AutomationController.java`；详见 [PHASE3-10 设计](phase3/PHASE3-10-AUTOMATED-DAILY-RUN-FULL-CHAIN-REPLAY-DESIGN.md) v1.2 / [详细设计](../detailed-design/phase3/PHASE3-10-AUTOMATED-DAILY-RUN-FULL-CHAIN-REPLAY-DETAILED-DESIGN.md) v1.2。

### 3.18 1分钟盘中退出评估与受控回放成交（2026-12-29）

> **非正式前瞻**：以下 API 只用于历史（12-18～12-29）回补/复盘；不是正式 NEXT_OPEN+MARKET 前瞻口径。所有 evaluate 结果均保存在独立 `quant_intraday_exit_*` 表，不写 `trade_order`/`trade_fill`。只有显式调用 `/trade/intraday-backfill/execute` 后，才会按已确认的模拟结果落地正式委托/成交；未成交/歧义/跌停/成交量不足结果不会落单。

| 方法 | 路径 | 说明 |
|------|------|------|
| POST | /quant/intraday-exit/evaluate | body {exitDecisionId, participationRate?:0.10}；要求 exit decision=CONFIRMED；只评估 action=HOLD 的项（SELL项记 SKIPPED_OPEN_ACTION_*）。用 market_minute_bar interval_min=1 回放；同 exitDecisionId 幂等。返回 {run:{runId,...summary}, items:[...]}。需 QUANT_MANAGE |
| GET | /quant/intraday-exit?accountId=&tradeDate=&limit= | 1分钟评估 run 列表（limit 默认20、最大100）；每个 run 含 summary.outcomes |
| GET | /quant/intraday-exit/{runId} | 1分钟评估详情 {run, items[]}；items 的 outcome：SIMULATED_FILLED_TAKE_PROFIT / SIMULATED_FILLED_STOP_LOSS / SIMULATED_PARTIAL_VOLUME_CAP / SIMULATED_TIME_EXIT / UNFILLED_LIMIT_DOWN / UNFILLED_VOLUME / UNFILLED_NO_NEXT_BAR / UNFILLED_NO_PRICE / AMBIGUOUS_BAR / NO_BARS / NO_TRADE / SKIPPED_OPEN_ACTION_* / UNSUPPORTED_TIME_EXIT_POLICY；simFill* 均为模拟，不是真实成交 |
| POST | /trade/intraday-backfill/execute | **内部回补，非正式前瞻**。body {runId, confirm:"EXECUTE_INTRADAY_BACKFILL", reason:"至少8字"}；需 TRADE_ORDER + X-User-Name。对 4 类可落地结果（SIMULATED_FILLED_TAKE_PROFIT / SIMULATED_FILLED_STOP_LOSS / SIMULATED_TIME_EXIT / SIMULATED_PARTIAL_VOLUME_CAP）按 simFillTime/simFillPrice/simFillQty 写 trade_order+trade_fill+outbox→凭证。T+1可用不足、父决策未确认、没有portfolioId则拒绝整体回填（事务回滚）；未成交/AMBIGUOUS不落单。同 run 重放返回 ALREADY_BOOKED。 |
| GET | /trade/intraday-backfill/executions?runId= | 回补落地映射：code/outcome/price/requestedQty/bookedQty/unfilledQty/orderId/fillId/entryId/voucherNo/simulatedFillTime/consumedTradeTime/commission/...；表 quant_intraday_exit_execution |

**回放成交字典**：`trade_order` 的 `execution_policy=INTRADAY_BF`、`strategy=INTRADAY_EXIT`、`tif=DAY`、`order_type=LIMIT`、`source=STRATEGY`，`decision_id=父BUY决策`、`portfolio_id=父买入委托的portfolioId`、`signal_date=父决策日`。`trade_fill.trade_time` 为模拟的下一可观察 1min bar 时刻（time exit 用 15:00），不是09:30。`quant_intraday_exit_execution` 记录每 run+code 只落地一次；`unfilledQty` 保留部分成交未回补数量，不造假成交。凭证由既有 `trade_event_outbox` ORDER_FILLED relay 生成。

### 3.19 交易反馈指标（PHASE3-12 MVP，2026-12-29）

> `quant_feedback_daily` 按 accountId/scopeType/scopeId/windowDays/asOf 汇总已闭合 review，只读证据；不改 v1 规则、不生成决策/委托/凭证。首版只物化 `window=20`；`SELL/STOP_LOSS` 之外的 exit_reason 为 MANUAL 时 stopLossCount/pctStopped 为 0。

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | /quant/feedback/summary?accountId=&scopeType=STOCK\|INDUSTRY&scopeId=&asOf=&window=20 | 返回 accountId/scopeType/scopeId/windowDays/requestedAsOf/definitionVersion=FEEDBACK_V1/asOfDate/status=OK\|NO_FEEDBACK_DATA/sampleCount/fromDate/toDate/sourceDigest/sourceReviewIds/metrics。metrics 含 reviewCount/winRate/netPnl/netReturn/profitFactor/avgWin/avgLoss/lossStreak/stopLossCount/pctStopped/daysSinceLastLoss；无数据时 value 为 null 不补 0。asOf 取 <= 该日最新快照 |
| GET | /quant/feedback/reviews?accountId=&scopeType=&scopeId=&asOf=&window=20 | 返回构成当前反馈的逐股票/行业 review 列表：reviewId/decisionId/reviewDate/netPnl/buyAmount/buyFees/exitReason/win/netReturn/reviewNetPnl/reviewWin；可回链来源 |
| POST | /quant/feedback/rebuild?accountId=&window=20&fromDate=&toDate= | 内部重建 quant_feedback_daily；需 QUANT_MANAGE + X-User-Name；不写规则/决策/交易；返回重建统计 |


### 3.20 组合风险评价 v2（PHASE3-12，只读）

> `EVAL_STD_V2` 独立于 EVAL_STD_V1，不改原评估报告/公式；由 trade_fill + market_daily_bar 重建每日权益，支持 2026-11-30 期初 1.9M 资本注入；不是正式前瞻结论。

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | /quant/research/evaluations/v2/portfolio?accountId=&fromDate=&toDate=&benchmarkCode=IDX-000300&riskFreeRate=0 | 需 QUANT_VIEW。返回 standard=EVAL_STD_V2、schemaVersion、status=OK\|INSUFFICIENT_DATA、accountId/asOfDate/fromDate/toDate/openingDate/sampleDays、benchmark/assumptions/opening/closing、metrics、dataQuality、capitalFlows、warnings、daily。metrics 含 TWR、年化收益/波动、Sharpe、Sortino、Calmar、maxDrawdown、maxDrawdownDurationDays、benchmarkTwr、excessReturn、annualizedExcessReturn、trackingErrorAnnualized、informationRatio 等。缺行情/基准不补 0；发现期间新外部资本流抛 EVAL_V2_IN_PERIOD_CAPITAL_FLOW_UNSUPPORTED。年化按252日、riskFreeRate 默认0并给 warning；短样本仅供评价 | PHASE3-17修复（v3.54）：持有股当日缺 close 时使用 <= 该日最近有效 close 延续估值、该日收益按0，warning SUSPENDED_CLOSE_CARRIED_FORWARD；无任何前收才保留 INSUFFICIENT；不写market_daily_bar、不使用未来价；dataQuality增 missingCloseCount/carriedForwardCloseCount/carriedForwardCloseExamples；已有总实收资本等于initial_cash的期间4001凭证记为CAPITAL_ALREADY_IN_INITIAL_CASH_NOT_NEW_FLOW（不是新流入）。 PHASE3-17修复（v3.56）：fromDate早于账户首笔成交日时自动对齐到首笔成交日并继续评价（fromDate为生效日、requestedFromDate保留原请求、fromDateClamped=true、fromDateClampNote中文说明、warnings含FROM_DATE_CLAMPED_TO_FIRST_FILL）；toDate早于生效fromDate、日期格式错误、非交易日、未知账户/基准等返回中文业务提示，消息不含EVAL_V2代码串；不改变有效范围的metrics/daily。


### 3.21 Brinson 行业归因（PHASE3-12，只读）

> 基准 `INTERNAL_EW_50_50`（医药/银行每日各50%的内部等权政策基准），**不是官方/可交易指数**；静态行业成员 2026-12-23，20个交易日的诊断口径。
> v3.59 可选基准：`INTERNAL_EW_IT_SERV_100`（SW21-IT-SERV 资格成员100%等权；仅用快照 IND-SW2021-20261229-da8ab1b1 的108只，不混入已排除15只）；旧 INTERNAL_EW_50_50 与 INTERNAL_EW_MED_SEMI_50_50 行为不变。human post-trade 对 SIM-QTEST-03 省略 benchmark 默认 IT 基准，其他账户仍默认 med/semi；显式旧基准仍可。

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | /quant/research/attributions/brinson?accountId=&fromDate=&toDate= | QUANT_VIEW。返回 standard=BRINSON_ATTRIBUTION_V1、status、summary（portfolioReturnCompounded/benchmarkReturnCompounded/excessReturnCompounded/allocationEffect/selectionEffect/interactionEffect/totalEffect/linkingGap）、sectors（行业+现金）、daily、benchmark、methodology、warnings、dataQuality。组合权重由 trade_fill 重建、日收益用 pre_close→close；现金作为 sector。含 `BENCHMARK_INTERNAL_NOT_OFFICIAL`、`INDUSTRY_MEMBERSHIP_STATIC`、`BRINSON_RETURNS_GROSS_OF_FEES` 等 warnings，不补造缺失基准 | v3.54新增可选 benchmark=INTERNAL_EW_50_50(默认，医药/银行) | INTERNAL_EW_MED_SEMI_50_50（医药/半导体各50%，静态成员79+180）；旧默认summary/权重/警告不变。 v3.55仅INTERNAL_EW_MED_SEMI_50_50启用：持仓无bar沿用最后可得close(收益0；SUSPENDED_CLOSE_CARRIED_FORWARD；dataQuality.carriedForwardCloseCount/Examples)；当日有close但pre_close空用截至前一日最近close(不用未来；PRE_CLOSE_FALLBACK_PRIOR_CLOSE；dataQuality.preCloseFallbackCount/Examples)；benchmark成员无bar仍排除；首日无持仓仍跳过。旧INTERNAL_EW_50_50此回退不启用，输出/usedDays203不变。新基准usedDays=218。 v3.56：fromDate早于首笔成交日时自动对齐到firstFill（fromDate/requestedFromDate/fromDateClamped/fromDateClampNote；warnings含FROM_DATE_CLAMPED_TO_FIRST_FILL），不改变有效范围归因数字；旧新基准价格回退规则不变。

### 3.22 交易执行质量 TCA（PHASE3-12，只读）

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | /quant/research/tca/summary?accountId=&fromDate=&toDate=&asOf= | QUANT_VIEW。只读策略订单执行质量：overview/byPolicy/bySide/slippage/decisionReference/unfilledReasons/warnings。含成单率、数量成交率、买卖成交、费用、换手（gross notional / avg daily equity）、NEXT_OPEN对照market_daily_bar.open的滑点/implementation shortfall；INTRADAY_BF无独立基准返回null（`INTRADAY_BF_NO_INDEPENDENT_BENCHMARK`）；`asOf`按trade_date截断且订单status为当前快照（`CURRENT_ORDER_STATUS_NOT_RECONSTRUCTED_HISTORICALLY`）；决策参考价变化只作信息（`DECISION_REFERENCE_MOVE_IS_NOT_EXECUTION_SLIPPAGE`），不能当成交滑点 |


### 3.23 反馈闸门 Shadow 预览（PHASE3-12，只读）

> 因反馈因子验证 `INSUFFICIENT`，此接口仅用于候选级回顾，不是生产策略/闸门，不改 v1 规则、不生成决策订单。

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | /quant/feedback/gate-preview?accountId=&ruleId=&date=&window=20&lossStreakThreshold=2&outcomeAsOf= | QUANT_VIEW。返回 shadowOnly=true/productionPolicy=false、thresholds、candidates[code/name/rankNo/score/feedback/gateDecision=WOULD_BLOCK\|WOULD_PASS\|NO_FEEDBACK_DATA/wouldBlock/blockReasons/subsequentOutcome=KNOWN_REVIEW_LOOKBACK], comparison（blocked/unblocked 的 review 数、netPnl、winRate）, warnings。`subsequentOutcome` 是候选股票级历史 review 回顾，`retrospectiveOnly=true`，不是当时可知、也不是组合收益。固定 warnings 包括 SHADOW_ONLY_NOT_PRODUCTION_POLICY、FEEDBACK_FACTOR_VALIDATION_INSUFFICIENT、RETROSPECTIVE_OUTCOMES |


### 3.24 PHASE3-13 人类事前决策简报与术语（只读）

> 默认响应已中文化；除 technicalDetails 与 contracts 外，不得出现 metricCode/ruleId/runId/decisionId/orderId/内部版本号。仅支持 BUY；SELL 属 PHASE3-14。全部只读。

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | /quant/human/decisions/{decisionId}/brief?focusCode= | QUANT_VIEW。返回 schemaVersion=human-pre-brief-v1、stage=pre、asOfDate、title、focusStockName（可选）、statusText、conclusionText（基于真实 plannedQty/预算/状态）、reasons[最多3条，text/evidenceRef/metricLabel/description/displayValue/unit/contributionText]、risks[level/levelText/text]、actionText、confidence{asOfDate,label,sampleCount,sampleText,explanation}、feedbackUse{state=OBSERVED_ONLY|NOT_APPLICABLE,stateText,reason,evidenceRef}、reviewSummary、evidence[EV-1..4]、technicalDetails（raw code/id/ruleVersion/run/detail_json引用）。focusCode 可选，必须在本决策候选中；仅改变以哪只候选展示理由。无数据时不编造、证据不足显示中文原因。 |
| GET | /quant/human/glossary | QUANT_VIEW。HUMAN_VIEW_BOOK_V1 术语字典：metrics/rules/statuses/exitReasons/validationStatuses/executionTerms，各有 code+中文label/description/unit。用于前端映射，不作为默认页可见文案。 |


### 3.25 PHASE3-14 人类事中评价（只读，2026-12-30）

> 默认字段中文化；原始 action/exit_reason/outcome/code 只放 technicalDetails。asOfDate 取所列交易日退出决策时点的持仓快照，不代表收盘后剩余持仓；不是逐秒历史。

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | /quant/human/in-flight?accountId=&asOfDate=&page=1&size=20 | QUANT_VIEW。按 asOfDate 列出持仓处置组；返回 schemaVersion=human-inflight-v1/stage=in/asOfDate/requestedAsOfDate/title/conclusionText/summary{groupCount,itemCount,heldQty,availableQty,sellItemCount,needActionCount,watchCount,doneCount}/page/size/total/totalPages/items（组摘要、statusText、detailRef）/warnings。size 1..100。asOfDate 缺省取账户最新 exit decision 日期 |
| GET | /quant/human/in-flight/{parentDecisionId}?accountId=&asOfDate= | QUANT_VIEW。返回该父决策最近一份不晚于 asOfDate 的持仓处置；含 items[holdingText/actionText/statusText/reasonText/resultText/reviewText/evidenceRef/technicalDetails]、review、summary、warnings、evidence、technicalDetails。只读；无写接口 |


### 3.26 PHASE3-15 人类事后评价（只读，2026-12-30）

> 四问题结构：表现 / 归因 / 执行 / 经验是否可用。默认输出中文；原始内部码只在 technicalDetails。复用 3-12 数字，不重算、不改原 API；需 QUANT_VIEW。

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | /quant/human/post-trade?accountId=&fromDate=&toDate= | 返回 schemaVersion=human-posttrade-v1、stage=post、asOfDate、headline、performance、attribution、execution、experience、warnings、evidenceRefs、technicalDetails。performance 含时间加权收益/最大回撤/相对基准超额等中文指标；attribution 为行业配置/选股/交互/现金拖累；execution 为成单率/成交率/费用/换手/滑点（无独立基准为“无法判断”）；experience 展示反馈因子证据状态、覆盖率、5日观察，当前证据不足且不用于下一步买入。warning 统一中文 text/whatToDo/source；raw code 与源标准只在 technicalDetails。 | v3.54可选 benchmark 参数；v3.57起省略benchmark默认INTERNAL_EW_MED_SEMI_50_50（医药/半导体），v3.59起 SIM-QTEST-03 默认 INTERNAL_EW_IT_SERV_100（IT服务100%等权，108只静态快照），显式INTERNAL_EW_50_50仍可；raw Brinson默认仍是旧INTERNAL_EW_50_50不变。benchmark文案随响应动态显示；停牌沿用前收加入中文警告。 v3.55行业归因中文警告新增PRE_CLOSE_FALLBACK_PRIOR_CLOSE（及SUSPENDED_CLOSE_CARRIED_FORWARD）。 v3.56：fromDate早于首笔成交日自动对齐首笔成交日开始评价（响应fromDate为生效日，含中文clamp警告）；业务错误均用中文errorInfo，不显示EVAL_V2/BRINSON代码串或88888。 v3.60新增顶层summaryNarrative（不删改原字段）：title/asOfDate/accountId/fromDate/toDate/coverage/sectionCount/sections[]；sections固定6节，key依次 scope/performance/attribution/execution/experience/warnings，每节{key,title,text,bullets[]}；text为中文短文，bullets列全部performance.metrics、attribution.metrics/sectors、execution.metrics/policySummaries、experience details（statusText/5日/20日/coverageText/usableForDecision）、去重warnings（text+whatToDo），缺失为暂无数据；无LLM，由已计算块确定性组装。


### 3.27 PHASE3-16 feedbackUse 快照与验证门禁（2026-12-30）

> phase54 新增 quant_decision_feedback_snapshot；validation 顶层仍 INSUFFICIENT，当前只允许 OBSERVED_ONLY / NOT_APPLICABLE，不启用 APPLIED、EXCLUDED、反馈评分或闸门。

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | /quant/decisions/{decisionId} | 既有响应新增顶层 feedbackUse：{state,stateText,reason,evidenceRef,feedbackProfileVersion,validationStatus,validationId,asOfDate,policyVersion,source}；老字段保持不变。反馈Use 优先来自不可变快照 |
| GET | /quant/decisions/{decisionId}/360 | 同上新增顶层 feedbackUse；其余旧字段不变 |
| GET | /quant/human/decisions/{decisionId}/brief | feedbackUse（state/stateText/reason/evidenceRef）优先读快照；3-13 原响应结构不变 |
| POST | /quant/feedback/decision-snapshots/backfill?accountId= | QUANT_MANAGE + X-User-Name。幂等补建缺失 quant_decision_feedback_snapshot，已存在不覆盖；只写快照，不改决策/规则/订单；当前可返回 total/created/existing |

当前约束：snapshot 的 feedback_use 只允许 OBSERVED_ONLY（有验证且证据不足）或 NOT_APPLICABLE（无验证）；validation_status=INSUFFICIENT；不用新数据造 APPLIED/EXCLUDED。回填记录 source=BACKFILL:…，不是当时已验证的证明。


### 3.28 PHASE3-17 HFQ 指标与 SW21-SEMI（2026-12-30）

> phase55 新增 SW21-SEMI（180只静态研究池）及 5 个 _HFQ 指标/2 个 HFQ 规则。旧 9 指标、旧 quant_metric_value、QR-MED-SCORE-V1 均不修改。

| 方法 | 路径 | 说明 |
|---|---|---|
| POST | /quant/metrics/compute-hfq?tradeDate=&industryCode= | QUANT_MANAGE。只计算并写 5 个 *_HFQ 指标（TREND_STRENGTH_HFQ/ROC20_HFQ/VOL20_HFQ/AMT20_HFQ/RSI14_HFQ）；hfq 四价=raw×as-of factor（4位小数），amount 原值；幂等；**目标日无daily bar的code不得产出/保留HFQ值，旧 *_HFQ会被删除**；返回 metricSet=HFQ/universeSize/codesWithMetrics/valueRows/codesSkippedNoBar/staleHfqRowsRemoved |
| POST | /quant/rules/QR-MED-SCORE-V1-HFQ/run?tradeDate= | 同原五指标权重但使用 _HFQ 指标；SW21-MED；TopN10；运行自动走 compute-hfq，不触碰旧指标 |
| POST | /quant/rules/QR-SEMI-SCORE-V1-HFQ/run?tradeDate= | 同上，行业 SW21-SEMI（静态研究池180只）；TopN10 |

新增行业/规则：quant_industry_node SW21-SEMI=半导体；quant_industry_member 增加 180 只（as_of_date=2026-12-30，source=SW801081_CURRENT_SNAPSHOT_20261230）；quant_industry_snapshot IND-SW2021-20261230-50a43444（9节点/297成员，非官方静态，checksum 50a43444...）。行业成员旧读接口的 as-of 选择改为每个 industry_code 各自最新，SW21-MED 仍79、SW21-BANK仍38。

已回填：2025-09-01～2025-12-31 预热82日 + 2026-01-05～2026-12-29 240日，共322交易日；HFQ 值403,859条；两规则各322条 run，hitCount均为10。2026-12-30待日线入库。旧值基线（2026-11-30～12-28，22,113行）前后sha256一致，未变。2026-12-30 missing-bar修正：75个受影响日期重算、150次规则重跑、删除396条stale *_HFQ（值304082→303686）；1-05～1-30 top10成员/triggered未变。

### 3.29 PHASE3-17 日线退出评估与 DAILY_BF 受控回补（2026-12-30）

> **日线退出账号授权（2026-12-30 PHASE3-18 更新）：** daily-exit evaluate/backfill 允许 **SIM-QTEST-01**（原校正账套）、**SIM-QTEST-03**（PHASE3-18 第二轮 IT服务；旧03脏数据已清理并重开）和 **SIM-QTEST-01-IT-*** 测试夹具；**SIM-QTEST-04/05 及其他旧账户拒绝**。**HFQ 仅用于信号/指标；9:30 exit decision、daily-exit 的阈值判定/模拟成交/账务/估值全部用 market_daily_bar 未复权 raw 日线 OHLC**，不使用 1 分钟数据。evaluate 为模拟（不写订单），只有显式 confirm+reason 调用 trade daily-exit-backfill 才落正式 order/fill/outbox→凭证。非正式前瞻。

| 方法 | 路径 | 说明 |
|---|---|---|
| POST | /quant/daily-exit/evaluate | body {exitDecisionId, participationRate?:0.10}；需 QUANT_MANAGE；exit decision 必须 CONFIRMED；仅评估 action=HOLD 的项（SELL 项记 SKIPPED_OPEN_ACTION_*）。按 market_daily_bar 的 raw 未复权 OHLC 与 09:30 后字段；HFQ 仅用于信号指标；同 exitDecisionId 幂等。返回 {run, items[]}，run.summary 有 outcomes/heldQty/availableQty/simFillQty/simRemainingQty/priceBasis=RAW_EXECUTION_PRICE |
| GET | /quant/daily-exit?accountId=&tradeDate=&limit= | run 列表（limit 默认20、最大100） |
| GET | /quant/daily-exit/{runId} | 评估详情；items 含 heldQty/availableQty/takeProfitPrice/stopLossPrice/outcome/triggerReason/triggerHigh/triggerLow/simFillPrice/simFillTime/simFillQty/simRemainingQty/fillPhase/fillTimePrecision/detail |

日线 outcome：DAILY_OPEN_TAKE_PROFIT / DAILY_OPEN_STOP_LOSS（开盘 gap，09:30，SESSION_OPEN）；DAILY_TAKE_PROFIT / DAILY_STOP_LOSS（仅触一边，阈值价回放，15:00，DAY_APPROXIMATE）；AMBIGUOUS_DAILY_BAR_CLOSE_TIME_EXIT（high/low 同时触止盈止损→不猜先后，用 close timeExit）；DAILY_CLOSE_TIME_EXIT（未触发收盘退出）。UNFILLED_DAILY_LIMIT_DOWN、UNFILLED_DAILY_VOLUME、NO_DAILY_BAR、SKIPPED_NOT_T1_AVAILABLE、SKIPPED_NO_COST、SKIPPED_ZERO_QTY、UNSUPPORTED_TIME_EXIT_POLICY、NO_DAILY_TRADE 不产生成交。部分成交量仍用同一 outcome，simFillQty<heldQty 且 simRemainingQty>0，下一交易日重新评估剩余。

| 方法 | 路径 | 说明 |
|---|---|---|
| POST | /trade/daily-exit-backfill/execute | body {runId, confirm:"EXECUTE_DAILY_BACKFILL", reason:"至少8字"}；需 TRADE_ORDER + X-User-Name。仅接受可成交的 6 类 DAILY outcome；未成交/跌停/量不足不落单。每笔生成正式 trade_order/trade_fill + trade_event_outbox（由原链路生成凭证）；幂等。fillTimePrecision=DAY_APPROXIMATE 的 15:00 只代表日级近似，不是真实分钟；必须显式确认 |
| GET | /trade/daily-exit-backfill/executions?runId= | 落地映射：outcome/simulatedFillTime/consumedTradeTime/price/requestedQty/bookedQty/unfilledQty/orderId/fillId/entryId/voucherNo/fillPhase/fillTimePrecision/warnings |

**结算约定：** trade_order.execution_policy=DAILY_BF、strategy=DAILY_EXIT、tif=DAY、order_type=LIMIT、source=STRATEGY、decision_id=父BUY决策、signal_date=父决策日；**每次 09:30 exit-decision action=SELL 还必须生成 NEXT_OPEN SELL 委托**：strategy=EXIT_POLICY、signalDate=上一交易日、tradeDate=当日、decision_id=父BUY、qty=availableQty，并走 /trade/orders/execute 以 raw open 成交；遗漏由 verify-day 断言；DecisionPrecheckService 的关联委托完整性枚举许可 NEXT_OPEN / INTRADAY_BF / DAILY_BF（旧语义不变）。表新增 phase56 quant_daily_exit_run / quant_daily_exit_item / quant_daily_exit_execution。2026-01-05～12-30 的 241 日编排未启动；不写旧账户、不写旧 3-12 指标。

## 4. 规划中接口（可视化前置）

| 优先级 | 接口 | 用途 |
|--------|------|------|
| ✅ | GET /subject/list | 科目字典（82 条） |
| ✅ | GET /aux/dimensions | 辅助核算维度（6 维度含值） |
| ✅ | GET /trade/instruments | 标的字典（2 条） |
| ✅ | GET /trade/accounts | 模拟账户（1 条） |
| ✅ | POST /entry/search 支持 page/size/total | 凭证分页 |
| ✅ | GET /trade/fills | 成交查询（分页） |
| ✅ | GET /trade/orders | 委托查询（分页，PHASE2-10 扩展过滤/字段） |
| ✅ | POST /trade/orders + cancel + detail + execute | 委托下单/撤单/详情/按日撮合（PHASE2-10） |
| ✅ | PATCH /trade/orders/{id}、POST /trade/positions/unlock、POST /trade/accounts | 改单 / T+1 解锁 / 开户（PHASE2-12） |
| ✅ | GET /trade/pnl/daily | 盈亏日序列 |
| ✅ | GET /trade/reconcile/detail | 对账差异明细 |
| ✅ | GET /trade/account | 账户总览 |
| ✅ | /trade/positions 扩展 | 名称/市值/浮盈字段 |
| 中 | GET /audit/stats | 审计统计/趋势 |
| 中 | GET /audit/runs | 跑批历史 |
| 中 | GET /stock/movements?page= | 库存流水列表 |
| 低 | /user/roles 等 | RBAC 权限（未实现） |

---

## 5. OpenAPI / Swagger 方案

**状态：✅ 已落地（2026-12-14）**——springdoc 已接入 auth / entry / stock / trade / task / workflow / gateway；网关聚合 6 组。

### 5.1 访问入口

| 入口 | 地址 | 说明 |
|------|------|------|
| **Swagger UI（聚合，推荐）** | `http://localhost:9000/swagger-ui.html` | 6 分组：auth / entry / stock / trade / task / workflow |
| 网关 OpenAPI | `http://localhost:9000/v3/api-docs` | 网关自身 |
| **Knife4j（增强，按服务）** | `http://localhost:9020/doc.html`、`http://localhost:9040/doc.html` | 中文界面/调试；网关不聚合 Knife4j |
| entry 文档 | `http://localhost:9000/docs/entry/v3/api-docs` | 代理到 9020 |
| stock 文档 | `http://localhost:9000/docs/stock/v3/api-docs` | 代理到 9030 |
| trade 文档 | `http://localhost:9000/docs/trade/v3/api-docs` | 代理到 9040 |
| auth 文档 | `http://localhost:9000/docs/auth/v3/api-docs` | 代理到 9010（10 个路径） |
| task 文档 | `http://localhost:9000/docs/task/v3/api-docs` | 代理到 8086 |
| workflow 文档 | `http://localhost:9000/docs/workflow/v3/api-docs` | 代理到 8085 |

### 5.2 约定

| 层 | 方案 |
|----|------|
| 服务端 | 各服务引入 `springdoc-openapi`（2.x），暴露 `/v3/api-docs` 与 Swagger UI |
| 网关 | 网关用 Swagger UI 配置多个 `urls`，统一入口查看各服务文档 |
| 前端 | `openapi-typescript` 从 `/v3/api-docs` 生成类型与请求客户端 |
| CI | 构建时对比 OpenAPI 快照，接口变更必须显式提交 |
| 文档分工 | 本文档 = 约定 + 路由 + 缺口；接口字段细节由 OpenAPI 自动生成，不再手写两份 |

> 迁移路径：先加 springdoc → 再生成前端类型 → 最后把本文档中手工接口表逐步收敛为“链接 + 约定”。

---

## 6. 变更记录

| 版本 | 日期 | 变更 |
|------|------|------|
| v2.0 | 2026-08-15 | 16 阶段接口初版 |
| v3.0 | 2026-12-08 | 合并盘点文档；补交易/审计规则接口；补通用约定与规划接口 |
| v3.1 | 2026-12-08 | 接入 springdoc（聚合 Swagger UI）；网关 CORS 生效 |
| v3.2 | 2026-12-08 | 凭证分页落地；新增科目/辅助核算/标的/账户字典；接入 auth 文档 |
| v3.3 | 2026-12-08 | 报表未结账回退；现金流量辅助核算；新增成交/委托/盈亏日序列接口 |
| v3.4 | 2026-12-08 | 新增账户总览、对账明细；持仓补充名称/市值/浮盈 |
| v3.5 | 2026-12-08 | 新增审计统计/跑批历史；库存流水分页 |
| v3.6 | 2026-12-08 | 新增 RBAC：角色/权限/用户角色/me |
| v3.7 | 2026-12-08 | 冲销/作废支持 reason；POSTED 作废默认禁止；审计覆盖扩展 |
| v3.8 | 2026-12-08 | 坏账计提政策表 + 查询/更新接口 |
| v3.9 | 2026-12-08 | 账龄按 FIFO 核销/收款抵扣；坏账收回贷方补 CUSTOMER 维度 |
| v3.10 | 2026-12-08 | 新增期间反结账；资产/审计日志分页 |
| v3.11 | 2026-12-08 | PHASE1-03 批处理对账落地：运行记录/规则结果接口 |
| v3.12 | 2026-12-08 | PHASE1-10 报表模板：利润表行次-科目映射可配置 |
| v3.13 | 2026-12-09 | 三大报表 CSV 导出 |
| v3.14 | 2026-12-10 | task 接入 springdoc；网关补 task OpenAPI 路由 |
| v3.15 | 2026-12-10 | PHASE1-03 Flowable 接入 entry：审批/驳回回调、开关回退 |
| v3.16 | 2026-12-12 | 新增 quant-cas-v1 XLSX 模板渲染接口 |
| v3.17 | 2026-12-12 | 预算查询分页；报表导出审计查询 |
| v3.18 | 2026-12-12 | 报表渲染覆盖率接口；numbered 行零填充 |
| v3.19 | 2026-12-14 | 补 workflow 文档分组；记录 Swagger/Knife4j 入口 |
| v3.20 | 2026-12-14 | PHASE2-05：market_* 表与 5 个行情查询接口 |
| v3.21 | 2026-12-15 | 日线复权参数 adjust、响应结构与 jobs targetCode；日线/复权/质量规则上线 |
| v3.22 | 2026-12-15 | 行情/交易接口补齐 OpenAPI 注解（分组、接口说明、参数说明与示例）；行情响应改为带字段说明的 DTO |
| v3.23 | 2026-12-15 | 新增分钟线、指数日线查询接口；每日调度采集任务与数据集类型补充说明 |
| v3.24 | 2026-12-15 | PHASE2-04 事件化：/trade/fills 异步受理语义、/trade/outbox relay/query/replay 接口 |
| v3.25 | 2026-12-15 | /trade/outbox 查询参数 status 校验（仅 NEW/SENT/FAILED 或省略）与说明完善 |
| v3.26 | 2026-12-15 | 返回中文名称：日线/分钟线/指数响应加 name；采集任务加 targetName；成交流水/委托流水加 name；新增 market_index 名称字典表 |
| v3.27 | 2026-12-16 | PHASE2-06 组合与风控：/trade/portfolio/**、/trade/risk/** 12 个接口与口径说明 |
| v3.28 | 2026-12-22 | PHASE2-07 区块链存证：/chain/** 7 个接口（出块/区块/证明/校验/对账）与口径说明 |
| v3.29 | 2026-12-22 | 存证说明补充：原文读取与核对流程、凭证哈希不含 status（v1.1）、数据模型与链选型文档指引 |
| v3.30 | 2026-12-22 | PHASE2-10 委托管理：POST /trade/orders、/{orderId}、/{orderId}/cancel、/execute；GET /trade/orders 过滤扩展；期间快照版本化（period@status#N）说明 |
| v3.31 | 2026-12-22 | PHASE2-12 交易执行语义：T+1 可卖冻结/解锁、部分成交/撤单余量/改单、TRADE_ACCOUNT 账户维度与账户级对账、POST /trade/accounts |
| v3.32 | 2026-12-22 | PHASE2-13 策略运行结果：POST/GET /trade/strategy/runs 及 equity/fills/decisions 查询，strategy_run 表 |
| v3.33 | 2026-12-22 | PHASE2-14 RBAC（TRADE_ORDER/TRADE_ACCOUNT/TRADE_STRATEGY 写操作权限校验）+ 可观测性 GET /trade/ops/logs、/trade/ops/overview |
| v3.34 | 2026-12-23 | PHASE2-18 量化研究域：/quant/**（行业/指标/规则/运行）12 接口；TRIGGER/SCORE；quant_* 表 |
| v3.35 | 2026-12-23 | PHASE2-19 决策记录与 T+1 复盘：/quant/decisions/** 8 接口；quant_decision* 表；strategy=decision_id 关联；preview/review/stats |
| v3.36 | 2026-12-26 | PHASE3-01 模拟执行口径统一：NEXT_OPEN/signalDate、真日历下一交易日、tif=DAY、强制 portfolio & account 归属风控、同日参与率幂等、日终 EXPIRED、09:30 trade_time、ORDER_FILLED ops、POST /trade/fills 停用 |
| v3.37 | 2026-12-26 | PHASE3-02 B0 只读 API：/quant/bigdata/** 10 接口（stream jobs/runs/events/dlq、snapshots、quality、pipeline-runs）；QUANT_VIEW |
| v3.38 | 2026-12-26 | PHASE3-03 B1 实时风险与交易复核：/quant/realtime/** 6 只读 + 1 处置写；ALERT_VIEW/ALERT_DISPOSE/ALERT_CLOSE_REVIEW/RISK_OVERRIDE；asOf；12 rules |
| v3.39 | 2026-12-27 | PHASE3-04～PHASE3-08 接口追补：PHASE3-04 B2 /quant/market/** 10 接口（并给 B1 的 alerts/summary/rules/eval-skips 加 family 过滤）；PHASE3-05 B3-lite /quant/bigdata/b3/** 5 只读；PHASE3-06 A2 决策闭环 6 新接口（manual/memo/precheck/360/attention/review-audits）与旧决策/委托 decisionId 语义修正；PHASE3-07 R1 /quant/research/** 20 接口；PHASE3-08 R2 同前缀 28 接口（factor-panels/validations/correlations/strategies/backtests/experiments/reports） |
| v3.40 | 2026-12-27 | PHASE3-09 R3 评估标准与报告：/quant/research/evaluations 5 接口（生成/列表/详情/样本/导出，EXPLORATORY/FORMAL、不可变报告）；PHASE3-10 A3 自动化日跑与全链复现：/quant/automation/** 17 接口（pipelines/daily-runs/retry/cancel/verify/replays/lineage/attention/experiment status/tick），auto-confirm 默认 OFF，ensure&advance/requestId 幂等；QUANT_VIEW/QUANT_MANAGE |
| v3.41 | 2026-12-29 | 1分钟盘中退出评估（模拟，/quant/intraday-exit/**）；受控内部回放成交 API（/trade/intraday-backfill/**，非正式前瞻，INTRADAY_BF）；phase50/51 表；先 evaluate 后显式 confirm+reason 才落正式 order/fill/outbox/voucher |
| v3.42 | 2026-12-29 | PHASE3-12 交易反馈指标 MVP：/quant/feedback/summary、/quant/feedback/reviews、/quant/feedback/rebuild；phase52 quant_feedback_daily；11项20D反馈指标，as-of可回放 |
| v3.43 | 2026-12-29 | PHASE3-12 评估 v2：GET /quant/research/evaluations/v2/portfolio（TWR/年化/Sharpe/Sortino/Calmar/IR/maxDD；资本流处理；只读独立于 EVAL_STD_V1） |
| v3.44 | 2026-12-29 | PHASE3-12 Brinson 行业归因与 TCA 执行质量只读 API 上线；基准为内部等权政策，warnings/不可比价为null |
| v3.45 | 2026-12-29 | PHASE3-12 反馈闸门 Shadow 预览 API：只读候选级 WOULD_BLOCK/WOULD_PASS，不激活规则，不下单 |
| v3.46 | 2026-12-30 | PHASE3-13 人类事前决策简报（/quant/human/decisions/{decisionId}/brief?focusCode=）与 HUMAN_VIEW_BOOK_V1 术语字典；中文理由/风险/证据/反馈只观察；只读 |
| v3.47 | 2026-12-30 | PHASE3-14 人类事中评价只读 API：/quant/human/in-flight 列表与详情（T+1、09:30退出、1分钟/收盘结果、成交、复盘、中文术语；无写操作） |
| v3.48 | 2026-12-30 | PHASE3-15 人类事后评价只读 API（/quant/human/post-trade）：四问题摘要、中文 warnings、原始码只留 technicalDetails |
| v3.49 | 2026-12-30 | PHASE3-16 phase54 feedbackUse 快照/回填/决策详情+360 集成；Human Brief 从快照读取；验证门禁只 OBSERVED_ONLY，未启用闸门/评分 |
| v3.50 | 2026-12-30 | PHASE3-17 数据底座：SW21-SEMI 180只/静态快照；5个_HFQ指标与2个HFQ规则；POST /quant/metrics/compute-hfq；旧指标/旧规则不改；322日HFQ回填 |
| v3.51 | 2026-12-30 | PHASE3-17 日线退出评估 /quant/daily-exit + DAILY_BF 受控回补 /trade/daily-exit-backfill；phase56 三表；仅 SIM-QTEST-03；未启动241日回补 |
| v3.52 | 2026-12-30 | PHASE3-17 纠偏：HFQ只用于信号/指标；daily-exit/成交/账务/估值改raw；guard改SIM-QTEST-04（03废例）；补exit decision SELL→NEXT_OPEN SELL委托；04 重跑1-05～1-09 |
| v3.53 | 2026-12-30 | PHASE3-17 缺失bar HFQ修正：compute-hfq无当日bar不产出/删除旧值；重算75日/150规则run；04 2-02恢复并跑至2-06；旧1-05～1-30 top10成员未变 |
| v3.54 | 2026-12-30 | PHASE3-17评价修复：EVAL_STD_V2停牌沿用前收+资本金初判；Brinson/ human post-trade可选新医药半导体基准；TCA换手有平均权益；未改旧数据、未开闸门 |
| v3.55 | 2026-12-30 | PHASE3-17 Brinson新基准仅新代码启用停牌前收延续/pre_close前收回退（218/219日，仅首日skip）；旧基准仍203日不变；报告补正 |
| v3.56 | 2026-12-30 | 阶段交易评价日期范围宽容：eval v2/Brinson fromDate早于首笔成交日自动对齐并给warning，有效区间数字不变；日期/参数校验改为中文业务提示，不暴露EVAL_V2/BRINSON代码串或88888；前端默认日期/错误展示待Kimi |
| v3.57 | 2026-12-30 | human post-trade 省略 benchmark 默认改为 INTERNAL_EW_MED_SEMI_50_50（218日年度归因）；显式传旧 INTERNAL_EW_50_50 仍可；raw Brinson 默认旧基准不变；日期clamp等 v3.56 行为不变 || v3.58 | 2026-12-30 | PHASE3-18 daily-exit 账号 guard：允许 SIM-QTEST-03（第二轮 IT服务）加入 SIM-QTEST-01/01-IT 夹具；04/05仍拒；1-06 幂等补完与首周执行 |
| v3.59 | 2026-12-30 | PHASE3-18 IT服务基准适配：Brinson新增 INTERNAL_EW_IT_SERV_100（快照108只，100%等权，IT无分类改有行业），human post-trade 对 SIM-QTEST-03 默认新基准；旧med+bank/med+semi与旧默认不变；新增中文warning；不改交易/数据 |
| v3.60 | 2026-12-31 | 阶段交易评价新增顶层 summaryNarrative（保留原 headline/四块结构）：title/asOfDate/coverage/sectionCount/sections[]，固定六节 scope/performance/attribution/execution/experience/warnings，每节 {key,title,text,bullets?}；由已算 performance/attribution/execution/experience 的 metrics、sectors、policySummaries、details 与去重 warnings 确定性组装，不用LLM；全量指标label/value/description、行业权重贡献、执行方式与滑点口径、3项反馈经验、全部口径提醒；缺失值明确“暂无数据”。补 BENCHMARK_DAYS_MISSING_n / BENCHMARK_RETURNS_INCOMPLETE 中文warning；cashReconciles=null 的 dataQualityText 改为暂无数据（原误报差异） |
