# 前端开工清单与 Kimi 提示词

> **版本：** v1.0 · 2026-12-08
> **用途：** 交接给前端（Kimi）的完整上下文：已完成的后端准备、接口约定、工程约定、分期任务、可复制提示词
> **关联：** [API 文档](design/API-DOCUMENT.md) · [可视化需求](requirements/VISUALIZATION-REQUIREMENTS.md) · [命名约定](conventions/NAMING-CONVENTIONS.md)

---

## 1. 已完成的准备（后端侧）

| # | 准备项 | 状态 | 说明 |
|---|--------|------|------|
| 1 | API 文档统一 | ✅ | [API-DOCUMENT.md](design/API-DOCUMENT.md) v3.2，唯一权威 |
| 2 | OpenAPI | ✅ | springdoc 2.3.0，各服务 `/v3/api-docs` |
| 3 | 文档聚合 | ✅ | 网关 Swagger UI：`http://localhost:9000/swagger-ui.html` |
| 4 | Knife4j 增强 | ✅ | 升级 4.5.0，各服务 `/doc.html`（entry/stock/trade/auth） |
| 5 | CORS | ✅ | 网关放行 `http://localhost:5173` |
| 6 | 登录鉴权 | ✅ | `POST /login` 返回 JWT；网关注入用户头 |
| 7 | 凭证分页 | ✅ | `POST /entry/search` 支持 page/size，返回 items/total/page/size |
| 8 | 字典接口 | ✅ | 科目 82、辅助核算 6 维度；标的 2、账户 1 |
| 9 | 审计接口 | ✅ | 日志/追溯/规则/命中/处置 |
| 10 | 测试数据 | ✅ | dev 库 118 笔成交、119 张凭证、审计命中可造 |
| 11 | 服务运行 | ✅ | gateway 9000 / auth 9010 / entry 9020 / stock 9030 / trade 9040 |

## 2. 访问信息

| 项 | 值 |
|----|-----|
| 网关（前端唯一入口） | `http://localhost:9000` |
| 登录 | `POST /login`，form：`username=admin&password=admin123` |
| 令牌 | 响应 `data.token`；后续 `Authorization: Bearer <token>` |
| 前端开发端口 | 5173（CORS 已放行） |
| 聚合 Swagger | `http://localhost:9000/swagger-ui.html` |
| Knife4j | `http://localhost:9020/doc.html`（entry）、9030、9040、9010 |

## 3. 接口约定（必须遵守）

| 项 | 约定 |
|----|------|
| 返回体 | `{ resultCode, errorCode, errorInfo, data }`；0 成功 |
| 分页 | 请求 `page`（1 起）/`size`；响应 `{ items, total, page, size }` |
| 金额 | 字符串两位小数（如 `\"1000.00\"`），前端格式化为千分位 |
| 日期 | `yyyy-MM-dd`；时间 `yyyy-MM-dd HH:mm:ss` |
| 错误 | `resultCode != 0` 时展示 `errorInfo`；401 跳登录 |
| 分页接口 | `POST /entry/search` 已支持；其余列表待改造 |
| 禁止 | 不要直连 9020/9030/9040，只走 9000 |

### 3.1 当前可用接口（摘要）

| 域 | 接口 |
|----|------|
| 认证 | `POST /login`、`GET /user/getList` |
| 凭证 | `POST /entry/post`、`GET /entry/{id}`、`POST /entry/search`、`POST /entry/reverse/{id}`、`submit/approve/reject/void` |
| 账簿/报表 | `/closing/*`、`/report/*` |
| 交易 | `POST /trade/fills`、`GET /trade/positions`、`GET /trade/reconcile`、`/trade/instruments`、`/trade/accounts` |
| 库存 | `/stock/inbound`、`outbound`、`stocktake`、`snapshot/{code}`、`movements/{code}` |
| 审计 | `/audit/logs`、`/audit/trace/{id}`、`/audit/run`、`/audit/findings`、`/audit/findings/{id}/ack`、`/audit/rules` |
| 字典 | `/subject/list`、`/aux/dimensions` |

### 3.2 尚未提供（不要编造，先占位）

| 接口 | 用途 | 计划 |
|------|------|------|
| ~~`GET /trade/fills`~~ | 成交列表 | ✅ 已提供（分页） |
| ~~`GET /trade/orders`~~ | 委托列表 | ✅ 已提供（分页） |
| ~~`GET /trade/pnl/daily`~~ | 盈亏曲线 | ✅ 已提供 |
| ~~`GET /trade/account`~~ | 账户总权益（现金/市值/总权益） | ✅ 已提供 |
| ~~`GET /trade/positions`（响应扩展）~~ | 名称/市值/浮盈字段 | ✅ 已提供（无行情时按成本价估值） |
| ~~`GET /trade/reconcile/detail`~~ | 对账差异明细（按标的） | ✅ 已提供 |
| ~~`GET /audit/stats`、`/audit/runs`~~ | 审计统计/跑批历史 | ✅ 已提供 |
| ~~`GET /stock/movements?page=`~~ | 库存流水分页 | ✅ 已提供 |

## 4. 技术栈与工程约定

| 项 | 约定 |
|----|------|
| 框架 | Vue 3 + Vite + TypeScript |
| UI | Element Plus 2.14.9（npm 官方及镜像均无 5.x） |
| 状态 | Pinia |
| 路由 | Vue Router 4 |
| 图表 | ECharts 5 |
| HTTP | Axios（统一拦截器） |
| 工程位置 | 项目根目录新建 `frontend/`（独立 npm 工程，后续可拆仓库） |
| 环境变量 | `VITE_API_BASE=http://localhost:9000` |
| 类型生成 | `openapi-typescript` 从 4 个服务的 `/v3/api-docs` 生成 |
| 目录 | `src/api`、`src/views`、`src/components`、`src/stores`、`src/router`、`src/utils` |

类型生成命令（示例）：

```bash
npx openapi-typescript http://localhost:9000/docs/auth/v3/api-docs -o src/api/types/auth.ts
npx openapi-typescript http://localhost:9000/docs/entry/v3/api-docs -o src/api/types/entry.ts
npx openapi-typescript http://localhost:9000/docs/stock/v3/api-docs -o src/api/types/stock.ts
npx openapi-typescript http://localhost:9000/docs/trade/v3/api-docs -o src/api/types/trade.ts
```

## 5. 分期任务

| 期 | 内容 | 依赖 | 验收 |
|----|------|------|------|
| **FE-0 工程与登录** | Vite 工程、Element Plus、布局、登录页、token、Axios 拦截器、路由守卫、类型生成 | 无 | `npm run dev` 启动；登录后可进主页；未登录跳登录；401 自动登出 |
| **FE-1 交易** | 驾驶舱（权益/持仓/对账）、持仓页、对账页 | FE-0 | 真实调用 `/trade/*`；金额/日期格式统一 |
| **FE-2 会计** | 凭证工作台（列表分页/详情/录入/冲销）、账簿、三大报表 | FE-0 | 列表分页可用；凭证借贷平衡校验；报表可展示 |
| **FE-3 审计** | 规则目录、命中列表、处置、手动跑批、凭证追溯 | FE-0 | 命中可筛选/处置；跑批有结果提示 |
| **FE-4 系统** | 科目/辅助核算/标的/账户下拉与展示 | FE-0 | 下拉数据来自真实接口 |

> **FE-x 是前端实施阶段，不是后端 PHASE。** 对应关系：FE-3 审计、FE-4 系统/字典；后端阶段见 [DELIVERY-GATES.md](requirements/DELIVERY-GATES.md)。

### 5.1 FE-3 / FE-4 页面清单（交接 Kimi）

| 阶段 | 路由 | 页面 | 主要接口 |
|------|------|------|----------|
| FE-3 | /audit/dashboard | 审计看板（状态/严重度/规则/趋势/最近跑批） | GET /audit/stats |
| FE-3 | /audit/findings | 命中列表、筛选、处置 | GET /audit/findings、POST /audit/findings/{id}/ack |
| FE-3 | /audit/rules | 规则目录 | GET /audit/rules |
| FE-3 | /audit/runs | 跑批历史 | GET /audit/runs |
| FE-3 | /audit/trace/:entryId | 凭证全链路追溯 | GET /audit/trace/{entryId} |
| FE-4 | /system/users | 用户列表 | GET /user/getList |
| FE-4 | /system/roles | 角色/权限配置 | GET/POST/PUT/DELETE /rbac/roles、PUT /rbac/roles/{id}/permissions |
| FE-4 | /system/dictionaries | 科目/辅助核算/标的/账户 | GET /subject/list、/aux/dimensions、/trade/instruments、/trade/accounts |

## 6. Kimi 提示词（直接复制）

```text
你是「账簿系统」的前端负责人。请先阅读项目 docs/ 下的四份文档：
1. docs/FRONTEND-KICKOFF.md（本清单，含准备现状、接口约定、分期）
2. docs/design/API-DOCUMENT.md（唯一权威接口文档）
3. docs/requirements/VISUALIZATION-REQUIREMENTS.md（页面与数据需求）
4. docs/conventions/NAMING-CONVENTIONS.md（命名约定）

【背景】
- 后端已运行，前端只能调用网关 http://localhost:9000，不要直连 9010/9020/9030/9040。
- 登录：POST /login，表单 username=admin&password=admin123，响应 data.token；后续请求带 Authorization: Bearer <token>。
- 统一返回体 { resultCode, errorCode, errorInfo, data }，resultCode=0 表示成功。
- 分页返回 { items, total, page, size }；凭证列表接口 POST /entry/search 已支持 page/size。
- 金额是字符串两位小数；日期 yyyy-MM-dd；时间 yyyy-MM-dd HH:mm:ss。
- 网关已放开 CORS：http://localhost:5173。

【技术栈（固定）】
Vue 3 + Vite + TypeScript + Element Plus 5 + Pinia + Vue Router 4 + ECharts 5 + Axios。
在项目根目录新建 frontend/ 作为独立 npm 工程；Node 22 LTS 优先。
使用 openapi-typescript 从以下地址生成类型：
- http://localhost:9000/docs/auth/v3/api-docs
- http://localhost:9000/docs/entry/v3/api-docs
- http://localhost:9000/docs/stock/v3/api-docs
- http://localhost:9000/docs/trade/v3/api-docs

【第一步：先给计划，不要写业务代码】
1. 阅读上述文档；
2. 输出一份实施计划：目录结构、路由表、组件拆分、依赖清单、FE-0-FE-2 页面与接口映射；
3. 等我确认后再开始编码。

【任务分期】
FE-0 工程与登录：Vite 工程、Element Plus、侧边栏/顶栏布局、登录页、token 存储、Axios 封装（自动带 token、Result 解包、401 跳登录）、路由守卫、环境变量 VITE_API_BASE。
FE-1 交易：驾驶舱（账户权益/持仓/对账状态）、持仓页、对账页；接口 /trade/positions、/trade/reconcile、/trade/accounts。
FE-2 会计：凭证工作台（列表分页/筛选/详情/录入/冲销）、账簿、三大报表；接口见 API 文档。
FE-3 审计：规则目录、命中列表、处置、手动跑批、凭证追溯；接口 /audit/*。
FE-4 系统与字典：科目、辅助核算、标的、账户。

【约束】
- 不修改后端代码；接口以 docs/design/API-DOCUMENT.md 为准。
- 缺失接口不要编造，记录到 docs/requirements/FRONTEND-KICKOFF.md 第 3.2 节，先用占位或空态。
- 表格用 Element Plus，金额右对齐千分位，日期统一格式化，状态用 Tag。
- 每个页面提供 loading、空态、错误提示。
- 每完成一个阶段，输出：变更文件、启动方式、验收步骤。

【验收】
- npm run dev 启动在 5173；
- 登录成功后可访问受保护路由，未登录跳登录；
- FE-0/FE-1 页面真实调用网关数据（非 mock）；
- 浏览器控制台无报错，接口错误有提示。
```

## 7. 协作规则

| 规则 | 说明 |
|------|------|
| 接口变更 | 后端改接口必须同步 API-DOCUMENT；前端以文档为准 |
| 类型漂移 | 每次后端接口变更后重新生成类型 |
| 缺口 | 缺接口先占位，不用假数据冒充真实接口 |
| 提交 | 前端独立仓库/目录，不混入后端提交 |

## 8. 变更记录

| 版本 | 日期 | 变更 |
|------|------|------|
| v1.0 | 2026-12-08 | 首版：准备清单、接口约定、分期、Kimi 提示词 |
