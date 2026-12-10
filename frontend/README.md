# 财务账簿会计审计一体化系统前端

基于 Vue 3、Vite、TypeScript、Pinia、Vue Router、Element Plus、ECharts 和 Axios 的独立前端工程。当前已交付 FE-0 工程与登录、FE-1 交易、FE-2 会计，以及 FE-3 审计中心的代码和只读验收。

前端设计、详细设计、测试报告和阶段进度统一维护在 `../docs/frontend/`。

## 环境要求

- Node.js 22.12+（推荐 Node 22 LTS）
- npm 10+
- 后端网关运行于 `http://localhost:9000`
- 开发地址为 `http://localhost:5173`

所有运行期请求都通过 `VITE_API_BASE` 指向 9000 网关，禁止直连 9010/9020/9030/9040。工程使用 Element Plus 2.14.9，不尝试安装不存在的 5.x 版本。

## 安装与启动

```bash
cd frontend
npm install
cp .env.example .env.development  # 已存在时可跳过
npm run typegen                   # 后端 OpenAPI 可用时执行
npm run dev
```

登录地址：`http://localhost:5173/login`  
开发账号：`admin / admin123`

## 常用命令

```bash
npm run dev          # 5173 开发服务器，strictPort
npm run typegen      # 从网关生成 auth/entry/stock/trade/task 类型
npm run typegen:entry # 只更新 entry（含报表与审计）类型
npm run typegen:task  # 只更新 task（批处理对账）类型
npm run typecheck    # Vue + TypeScript 类型检查
npm run test:unit    # Vitest 单元测试
npm run build        # 类型检查与生产构建
npm run test:e2e     # Playwright 真实网关只读测试
```

首次执行 E2E 前安装匹配浏览器：

```bash
npx playwright install chromium
```

E2E 默认复用已启动的 5173 服务，覆盖 FE-0–FE-3；不执行凭证保存、审核、冲销、作废、审计跑批、命中处置、模板保存或批处理对账等真实写操作。`POST /entry/search` 是只读查询，不属于写操作。

## 已实现页面

| 阶段 | 页面 | 主要接口 |
|---|---|---|
| FE-0 | 登录、主布局、路由守卫 | `POST /login` |
| FE-1 | 交易驾驶舱 | `/trade/accounts`、`/trade/positions`、`/trade/reconcile` |
| FE-1 | 持仓与成本、每日对账 | `/trade/positions`、`/trade/reconcile` |
| FE-1 | 成交记录空态 | 历史占位，后端查询接口已提供，待后续页面升级 |
| FE-2 | 凭证工作台与详情 | `/entry/search`、`/entry/post`、状态操作接口 |
| FE-2 | 总账/明细账/日记账 | `/report/ledger`、`/report/detail-ledger`、`/report/journal` |
| FE-2 | 三大报表与 CSV 导出 | `/report/balance-sheet`、`/report/income-statement`、`/report/cash-flow`、`/report/export/*` |
| FE-2 | 报表模板管理 | `GET /report/templates`、`PUT /report/templates/{reportCode}` |
| FE-2 | 批处理对账 | `/task/reconciliation/run`、`runs`、`results` |
| FE-3 | 审计看板 | `GET /audit/stats`、`POST /audit/run` |
| FE-3 | 异常命中与处置 | `GET /audit/findings`、`POST /audit/findings/{id}/ack` |
| FE-3 | 规则目录、跑批历史 | `GET /audit/rules`、`GET /audit/runs` |
| FE-3 | 凭证全链路追溯 | `GET /audit/trace/{entryId}` |
| FE-3 | 操作审计日志 | `GET /audit/logs/page` |

## 工程约定

- `src/api/types/` 为 OpenAPI 生成文件，不手工修改。
- `src/api/http.ts` 自动携带 Bearer Token，解包 `Result<T>`，处理业务错误和 401。
- 登录过滤器返回 `{ code, data, message }`，仅认证模块单独兼容；其他接口使用 `Result<T>`。
- 交易、字典、报表模板和审计部分接口声明为 `Map<String, Object>`，由运行时适配层校验并兼容蛇形/驼峰字段。
- 金额兼容 string/number，展示使用 `formatAmount` 与 `MoneyText`，计算使用 Decimal。
- 日期时间使用 `formatDate`/`formatDateTime`，状态使用 `StatusTag`。
- 只有真实契约支持的接口使用服务端分页；审计命中只有 `status/limit`，不伪造分页。
- 页面统一提供加载、空态、错误提示和重试。
- 不生成模拟业务数据；接口缺口以 `../docs/FRONTEND-KICKOFF.md` 第 2 节为准。

## 验收建议

1. 未登录访问受保护页面，应跳登录并携带 redirect；无效 token 刷新后自动退出。
2. 检查交易、凭证、账簿和报表的真实数据及既有交互。
3. 审计看板应显示真实统计与最近跑批；无命中时趋势和分布显示空态。
4. 规则目录应显示 8 条真实规则；跑批历史显示 DONE/PARTIAL 等真实状态。
5. 异常命中可按状态筛选并同步 URL；没有命中时显示空态，不制造处置数据。
6. 操作日志可翻页，页码与页大小同步 URL。
7. 从凭证详情进入全链路追溯，检查凭证头、分录、辅助核算和库存流水空态。
8. 手动跑批和命中处置在自动化中只验证确认、参数、提示与刷新逻辑；真实写入需单独授权后人工验收。
9. 报表中心可下载当前页签 CSV；模板页可编辑并取消覆盖保存；批处理对账可选择运行记录并取消手动执行。
10. 控制台无正常流程错误，Network 中只有 9000 网关业务请求。

## 当前验证基线

- `vue-tsc`：通过。
- Vitest：11 个文件、30 个用例通过。
- 生产构建：通过；仅有主包和图表分包体积提示。
- Playwright：FE-0–FE-2 基线、FE-2 报表运行与批处理对账、FE-3 三条真实网关 E2E 全部通过。
- 真实审计跑批、命中处置、模板保存和批处理对账：未执行，保留人工写验收项。

详细结果见 `../docs/frontend/test/FE-3-AUDIT-TEST-REPORT.md` 和 `../docs/frontend/test/FE-2-REPORT-OPERATIONS-TEST-REPORT.md`。
