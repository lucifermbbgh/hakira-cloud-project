# 账簿系统 — API 文档（v3.0）

> **版本：** v3.38 · 2026-12-26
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
| GET | /trade/account?accountId= | 账户总览（现金+市值=总权益） |
| GET | /trade/instruments | 标的字典（前端下拉） |
| GET | /trade/accounts | 模拟账户字典 |
| GET | /trade/fills?page=&size=&code=&side=&fromDate=&toDate= | 成交流水（分页；含 code 对应的中文 name） |
| GET | /trade/orders?page=&size=&accountId=&status=&code=&side=&source=&fromDate=&toDate= | 委托流水（分页；PHASE2-10：返回 price/orderType/tif/source/strategy/portfolioId/createdBy/rejectReason/updatedAt 等；PHASE3-01 增 executionPolicy/signalDate；含 name） |
| POST | /trade/orders | 创建委托（PHASE2-10 / PHASE3-01）：body accountId/code/side/qty/orderType(MARKET/LIMIT)/price/tif/portfolioId/strategy/tradeDate/executionPolicy/signalDate → 返回详情（status=NEW）。`executionPolicy=NEXT_OPEN`：signalDate 必填且须交易日、后端按 market_calendar 算下一交易日为 tradeDate（传入须相等）、tif 仅 DAY（缺省 DAY）、portfolioId 必填且 portfolio.account_id==accountId；空=legacy（原行为，tif 默认 GTC）。创建时 portfolio 风控试算不过 → 1000，不落单 |
| GET | /trade/orders/{orderId} | 委托详情 + fills（fillId/price/amount/fee/voucherNo/entryId）；增 executionPolicy/signalDate（legacy 为 null） |
| POST | /trade/orders/{orderId}/cancel | 撤单：PHASE2-12 起 NEW / PARTIALLY_FILLED 均可撤剩余 → CANCELLED（filled_qty/filled_amount 保留）；其他状态返回 1000 |
| POST | /trade/orders/execute?tradeDate=&accountId=&participationRate=0.10 | 按日撮合（PHASE2-12 / PHASE3-01：NEW/PARTIALLY_FILLED，支持部分成交）：单日上限 = floor(volume×participationRate/lot)×lot − 本委托当日 trade_fill.qty 合计（重复 execute 同日幂等）；NEXT_OPEN 仅扫 trade_date=执行日，当日期末未成完（含部分成交剩余）→ EXPIRED；legacy 仍 trade_date≤执行日（GTC 续撮、DAY 当日期末 EXPIRED）；成交 trade_time=执行日 09:30，每笔写 ORDER_FILLED ops；accountId 传入时过期范围仅本账户；成交走 book()→凭证 |
| PATCH | /trade/orders/{orderId} | 改单（PHASE2-12 / PHASE3-01）：NEW/PARTIALLY_FILLED 可改；body {price?,qty?}：price 仅 LIMIT 正数；qty 为 lot 倍数且须 > filled_qty；有 portfolioId 的委托按生效价量重新风控试算，不过不改单；executionPolicy/signalDate/tradeDate 不可改（传了忽略） |
| POST | /trade/positions/unlock?tradeDate=&accountId= | T+1 日终解锁：qty_available=qty_total（幂等；不产生凭证；交易日 15:05 自动调度同名逻辑） |
| POST | /trade/accounts | 交易账户开户（PHASE2-12）：body {accountId,name,initialCash} → trade_account + TRADE_ACCOUNT 辅助值 + ACCOUNT_OPENED outbox 事件 → entry 生成 1002/4001 开户凭证（带 TRADE_ACCOUNT 辅助维度） |
| GET | /trade/pnl/daily?fromDate=&toDate=&accountId= | 已实现盈亏日序列（PHASE2-12 可传 accountId 过滤；不传全量兼容） |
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

### 3.9 量化决策与复盘（PHASE2-19）

| 方法 | 路径 | 说明 |
|------|------|------|
| POST | /quant/decisions | 从 runId 生成 DRAFT 决策卡：body {runId, accountId, totalBudget, maxItems?, exitPolicy?, note?}；取 run 中 triggered=1 的最多 maxItems；target_weight=min(0.95/N,0.10)；需 QUANT_MANAGE |
| GET | /quant/decisions?accountId=&date=&status=&limit=20 | 决策列表（DRAFT/CONFIRMED/CLOSED/CANCELLED） |
| GET | /quant/decisions/{decisionId} | {decision, items, review(可空)}；decision 含 exitPolicy 对象 |
| POST | /quant/decisions/{decisionId}/confirm | DRAFT→CONFIRMED（冻结）；需 QUANT_MANAGE |
| POST | /quant/decisions/{decisionId}/cancel | DRAFT→CANCELLED；需 QUANT_MANAGE |
| GET | /quant/decisions/{decisionId}/preview?tradeDate= | T+1 预览（不落库）：openGapPct / hypoNetReturn(open,close,high) / openStop / intradayStop / takeProfit；按标准股票费率估算 |
| POST | /quant/decisions/{decisionId}/review | 用 trade_order.strategy=decisionId 的成交做复盘（要求 BUY/SELL 总股数相等）：body {reviewDate?, exitReason?, followUp?, followUpNote?}；写 quant_decision_review，decision→CLOSED；需 QUANT_MANAGE |
| GET | /quant/decisions/stats?accountId=&from=&to= | 累计：decisions/reviewed/winRate/cumulativeNetPnl/cumulativeFees/avgNetReturn/avgExcessReturn/profitFactor/maxDrawdownPct |

> 决策→交易关联约定：下单时把 `trade_order.strategy` 设为 `decision_id`（不新增关联表）；review 仅按该 strategy 查成交，不猜。exitReason：TAKE_PROFIT_NET / STOP_LOSS / TIME_EXIT / MANUAL；followUp：BULLISH/HOLD/BEARISH/NO_ACTION（只是观点，不做空）。2026-12-23 实测：12-18 决策→12-21 买→12-22 卖，6 只成交，净 +74.30 元、费后 +0.14%、超额 +1.00%。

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
| GET | /quant/realtime/alerts | 统一告警列表（REALTIME + legacy）：`source/status/severity/ruleCode/accountId/code/owner/overdue/from/to/includeSuperseded/includeReplay/origin/asOf/limit/offset`；REALTIME 默认仅返回 `has_live_occurrence=1` 的告警；纯 REPLAY 需 `includeReplay=true` |
| GET | /quant/realtime/alerts/summary | 摘要：`asOf/includeReplay`；按严重度/规则计数、oldestUnhandled、legacy 计数 |
| GET | /quant/realtime/alerts/{alertId} | 实时告警详情（仅 `ALT-`）：`asOf/occurrenceLimit`；occurrences/dispositions/suppressions/permissions/allowedActions 等 |
| GET | /quant/realtime/alerts/{alertId}/evidence | 证据链：`asOf`；canonical sourceEvents + observed/current 业务节点 + observations/dispositions/missing；asOf 下不返回 current 与未来值 |
| GET | /quant/realtime/rules | 12 条 alert_rule v1.0 目录（参数/窗口/阈值/复核要求） |
| GET | /quant/realtime/eval-skips | 未评估/迟到跳过记录：`ruleCode/reasonCode/limit/offset` |
| POST | /quant/realtime/alerts/{alertId}/dispositions | 唯一写端点：`action` + `requestId`（幂等）等；`X-User-Name` 必填，`X-User-Roles` 权限按动作判定 |

> 权限：`ALERT_VIEW` 可读；写 `action` 需要 `ALERT_DISPOSE`（ACKNOWLEDGE/CLAIM/ASSIGN/START/COMMENT/ESCALATE/REQUEST_RECHECK/REQUEST_CLOSE/WITHDRAW_CLOSE_REQUEST/SUPPRESS/REVOKE_SUPPRESSION 等），`REVIEW_CLOSE` 需 `ALERT_CLOSE_REVIEW`，`RISK_OVERRIDE` 是独立权限。请求体字段：action/requestId/note/owner/closeResult/reason/basis/duplicateOfAlertId/suppressedUntil/suppressionId/reviewDecision/reviewNote。状态机、第二人复核、抑制、asOf 与重复键语义见 `docs/design/phase3/PHASE3-03-REALTIME-LEDGER-RISK-TRADE-REVIEW-DESIGN.md` v1.4；asOf 强制当前节点为 null。B1 实现/复核结果见 [测试报告](../test/phase3/PHASE3-03-REALTIME-LEDGER-RISK-TRADE-REVIEW-TEST-REPORT.md)。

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
