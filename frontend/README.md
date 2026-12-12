# 财务账簿会计审计一体化系统前端

一期前端已覆盖 FE-0 登录与工程、FE-1 交易工作台、FE-2 会计/报表/预算/批处理对账、FE-3 审计中心和 FE-4 系统权限字典。设计、详细设计、测试报告和进度统一维护在 `../docs/frontend/`。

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

登录账号：`admin / admin123`。

## 验证命令

```bash
npm run typegen      # auth/entry/stock/trade/task
npm run typecheck
npm run test:unit
npm run build
npm run test:e2e     # 复用已启动的 5173
```

首次 E2E 执行 `npx playwright install chromium`。自动化全程只读；`POST /entry/search` 是查询，不属于写操作。

## 页面地图

| 阶段 | 页面与能力 |
|---|---|
| FE-0 | 登录、主布局、认证守卫、统一请求与通用组件 |
| FE-1 | 账户总权益、每日盈亏、持仓估值、成交/委托分页、对账汇总与标的明细 |
| FE-2 | 凭证、账簿、三大报表、CSV/XLSX、模板覆盖与导出记录、预算执行/差异、批处理对账 |
| FE-3 | 审计看板、规则、命中处置、跑批、日志、凭证追溯 |
| FE-4 | 用户角色、角色权限、科目/辅助核算/标的/账户字典 |

正式报表模板由后端 `quant-cas-v1` 管理，旧 `/accounting/report-templates` 仅保留重定向，不提供旧行编辑。

## 工程约束

- `src/api/types/` 为 OpenAPI 生成物，不手改；Map 响应使用运行时适配。
- 金额兼容 string/number，使用 Decimal 与 MoneyText；日期时间统一格式化，状态使用 StatusTag。
- 仅真实支持的接口使用服务端分页，不伪造数据或分页。
- 页面具备 loading、空态、错误与重试；接口缺口登记 `../docs/FRONTEND-KICKOFF.md` 第 2 节。
- 系统用户采用字段白名单，密码哈希等敏感响应字段不进入模型或 DOM。
- 写操作不进入自动化；FE-3 的授权人工跑批与 ACK 已完成，其他业务写操作仍需单独授权。

## 当前验收基线

- 类型生成：auth/entry/stock/trade/task 全部通过。
- 类型检查：通过。
- Vitest：12 个文件、36/36 用例通过。
- 生产构建：通过，仅有主包和 BaseChart 分包体积提示。
- Playwright：5/5 真实网关 E2E 通过。
- FE-3 人工写验收：跑批 DONE，真实命中 ACK=1，处置留痕复核通过。
- 文档校验：0 错误、0 警告。

详细结果见 `../docs/frontend/test/` 下 FE-1 至 FE-4 测试报告。
