# 财务账簿会计审计一体化系统前端

前端已覆盖一期 FE-0–FE-4，并在 FE-1 扩展二期行情研究、策略运行、多账户执行、组合风控、运营与链上存证，以及量化研究的行业/指标、规则、运行和决策复盘。设计、详细设计、测试报告和进度统一维护在 `../docs/frontend/`。

## 环境与启动

- Node.js 22.12+，npm 10+。
- 网关 `http://localhost:9000`，开发地址 `http://localhost:5173`。
- 所有请求经 `src/api/http.ts`，禁止直连后端服务端口。

```bash
cd frontend
npm install
cp .env.example .env.development  # 已存在时跳过
npm run typegen
npm run dev
```

登录账号：`admin / admin123`。`.env.development` 为本地开发配置，已在 `.gitignore` 排除，不提交环境覆盖或凭据。

## 验证命令

```bash
npm run typegen      # auth/entry/stock/trade/task；quant 文档路由恢复后可运行 typegen:quant
npm run typecheck
npm run test:unit
npm run build
npm run test:e2e     # 复用已启动的 5173
```

首次 E2E 执行 `npx playwright install chromium`。自动化全程只读；`POST /entry/search` 是查询，不属于写操作。

## Docker 部署

```bash
cd ..
docker compose up -d --build --no-deps frontend
```

容器 `hakira_ledger_frontend` 使用 Node 22 构建、Nginx 托管生产文件，映射 `5173:80`，支持 SPA 路由回退。构建参数 `VITE_API_BASE` 默认 `http://localhost:9000`；远程部署应在构建时改为浏览器可访问的网关地址。

## 页面地图

| 阶段 | 页面与能力 |
|---|---|
| FE-0 | 登录、主布局、认证守卫、统一请求与通用组件 |
| FE-1 | 多账户权益/盈亏/正持仓与最新日线 asOf、现金概览、截至今日/区间账户已实现盈亏总卡、成交与委托执行、行情研究、策略净值/成交/决策、组合风控、运营与链上存证 |
| FE-2 | 凭证、账簿、三大报表、CSV/XLSX、模板覆盖与导出记录、预算执行/差异、批处理对账 |
| FE-3 | 审计看板、规则、命中处置、跑批、日志、凭证追溯 |
| FE-4 | 用户角色、角色权限、科目/辅助核算/标的/账户字典 |
| 量化研究 | 左侧子菜单：标的与行业 `/quant/research/catalog`、指标目录 `/quant/research/metrics`、规则目录 `/quant/research/rules`、规则命中审查 `/quant/research/hits`、运行任务 `/quant/research/runs`、决策与复盘 `/quant/research/decisions`；指标详情 `/quant/research/metrics/:metricCode`、规则详情 `/quant/research/rules/:ruleId` 为独立动态路由 |
| FE-7 | 指标参数草稿、真实序列与累计和、规则定义/命中/任务分离、多根行业树；实例持久化、独立指标排名、批次质量和完整实验流程仍为后续边界 |
| FE-5 | 买入/卖出决策同层档案：复盘样本与账户实现盈亏分区、运行批次创建 BUY（历史回补原因与中文退出模板）、真实 /page 分页、详情抽屉、BUY Decision 360、SELL 退出判断与 execution；创建/确认需人工二次确认 |
| FE-6 | 实时运营 → 数据底座 `/realtime/bigdata`：LIVE/checkpoint、DLQ、快照质量与日终 attempts，全部只读 |
| PHASE3-12 | 量化研究 → 交易反馈与评价 `/quant/research/feedback`：20D 股票/行业反馈与来源追溯、组合评价 v2、Brinson、TCA、Shadow；顶层 INSUFFICIENT，全部只读 |

正式报表模板由后端 `quant-cas-v1` 管理，旧 `/accounting/report-templates` 仅保留重定向，不提供旧行编辑。

## 工程约束

- `src/api/types/` 为 OpenAPI 生成物，不手改；Map 响应使用运行时适配。
- 金额兼容 string/number，使用 Decimal 与 MoneyText；日期时间统一格式化，状态使用 StatusTag。
- 仅真实支持的接口使用服务端分页，不伪造数据或分页。
- 页面具备 loading、空态、错误与重试；接口缺口登记到对应 FE 阶段设计或测试文档。
- 系统用户采用字段白名单，密码哈希等敏感响应字段不进入模型或 DOM。
- 写操作不进入自动化；FE-3 的授权人工跑批与 ACK 已完成，其他业务写操作仍需单独授权。

## 当前验收基线

- 类型生成：auth/entry/stock/trade/task 全部通过。
- 类型检查：通过。
- Vitest：33 个文件、98/98 用例通过。
- 生产构建：通过，2464 个模块，仅有主包和 BaseChart 分包体积提示。
- Playwright：**21/21 真实网关 E2E 通过**（含 PHASE3-12 反馈评价、买卖真实分页、中文退出模板、NOT_CLOSED 禁用、账户实现盈亏、正持仓 asOf、NEXT_OPEN、Decision 360 及原有回归）。
- FE-3 人工写验收：跑批 DONE，真实命中 ACK=1，处置留痕复核通过。
- 文档校验：0 错误、0 警告。
- Docker healthcheck：**全部通过**。`GET /chain/verify` 为 valid=true（34 区块、1061 记录、776 匹配凭证）；近 10 分钟错误日志为 0，B0/B1/B2 LIVE 均 RUNNING，checkpoint=391；前端类型、86/86 单测、构建和 20/20 E2E 均通过。

详细结果见 `../docs/frontend/test/` 下各 FE 阶段测试报告，本次新增交互与待补契约见 FE-5、FE-7 报告。
