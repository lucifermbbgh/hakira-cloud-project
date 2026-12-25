# 前端工程文档与交付进度

> **文档 ID：** DOC-FE-INDEX
> **版本：** v3.2 · 2026-12-25
> **状态：** 活跃
> **维护人：** Kimi
> **关联：** [../INDEX.md](../INDEX.md) · [../design/API-DOCUMENT.md](../design/API-DOCUMENT.md)

---

## 一、单一事实来源

| 主题 | 唯一权威 |
|---|---|
| 页面与角色实现 | 本目录 FE 阶段三件套 |
| 接口契约 | [API 文档](../design/API-DOCUMENT.md) |
| 当前缺口 | 记录在对应 FE 阶段设计与接口文档 |
| 前端进度 | 本文档 |
| 阶段设计与测试 | `design/`、`detailed-design/`、`test/` |

## 二、目录与命名

```text
docs/frontend/
├── README.md
├── design/FE-{N}-{TOPIC}-DESIGN.md
├── detailed-design/FE-{N}-{TOPIC}-DETAILED-DESIGN.md
└── test/FE-{N}-{TOPIC}-TEST-REPORT.md
```

前端使用 FE-0 至 FE-5，不补零；后端使用 PHASE1/PHASE2/PHASE3 编号。每个结构性迭代形成三件套，测试完成后更新进度。

## 三、一期交付进度

| 阶段 | 范围 | 状态 | 交付证据 |
|---|---|---|---|
| FE-0 | 工程、登录、布局、认证与请求基础设施 | ✅ 已完成 | 既有工程及全量回归 |
| FE-1 | 权益、盈亏、持仓估值、成交/委托、对账明细 | ✅ 已完成 | [设计](design/FE-1-TRADE-WORKSPACE-DESIGN.md) · [详细设计](detailed-design/FE-1-TRADE-WORKSPACE-DETAILED-DESIGN.md) · [测试](test/FE-1-TRADE-WORKSPACE-TEST-REPORT.md) |
| FE-2 | 凭证、账簿、报表、CSV/XLSX、模板覆盖、导出记录、预算、批处理对账 | ✅ 已完成 | [设计](design/FE-2-REPORT-OPERATIONS-DESIGN.md) · [详细设计](detailed-design/FE-2-REPORT-OPERATIONS-DETAILED-DESIGN.md) · [测试](test/FE-2-REPORT-OPERATIONS-TEST-REPORT.md) |
| FE-3 | 审计看板、规则、命中、跑批、追溯、日志 | ✅ 已完成 | [设计](design/FE-3-AUDIT-DESIGN.md) · [详细设计](detailed-design/FE-3-AUDIT-DETAILED-DESIGN.md) · [测试](test/FE-3-AUDIT-TEST-REPORT.md) |
| FE-4 | 用户、角色权限与基础字典 | ✅ 已完成 | [设计](design/FE-4-SYSTEM-GOVERNANCE-DESIGN.md) · [详细设计](detailed-design/FE-4-SYSTEM-GOVERNANCE-DETAILED-DESIGN.md) · [测试](test/FE-4-SYSTEM-GOVERNANCE-TEST-REPORT.md) |

## 四、一期验收基线

- auth/entry/stock/trade/task OpenAPI 类型生成通过。
- 类型检查通过；Vitest 12 文件、36/36 用例通过。
- 生产构建通过，仅主包和 BaseChart 分包体积提示。
- Playwright 5/5 真实网关 E2E 通过，无下游端口直连。
- 自动化不执行业务写操作；FE-3 授权人工跑批与 ACK 已复核留痕。
- `bash scripts/doc-lint.sh`：0 错误、0 警告。

## 五、二期交易域扩展

FE-1 已扩展行情研究、7 个策略运行与净值/成交/决策、多账户与 T+1、完整委托执行、组合风控、运营日志和链上存证。二期专项 43/43 单测、9/9 E2E 通过；写操作只读验收，task JDBC SSL 异常和行情盘前时间窗口均已修复；最新 Docker healthcheck 全部通过，详见 FE-1 测试报告。

量化研究工作台已完成行业/指标目录、TRIGGER/SCORE 编辑、运行结果看板，以及「决策与复盘」第 4 页签。决策页覆盖列表筛选、累计统计、买前报告、T+1 假设费后预览和逐股复盘；真实 CLOSED/CONFIRMED 样例已验收，不自动下单或导出报告。全量 51/51 单测、11/11 E2E 通过，自动化业务写请求为 0。

前端已加入统一 Compose，以 `hakira_ledger_frontend` Nginx 容器提供 5173 服务，生产构建与 SPA 回退已验证。

## 六、三期 A 前端（FE-5）

| 阶段 | 范围 | 状态 | 交付证据 |
|---|---|---|---|
| FE-5 | 三期 A 量化执行闭环：NEXT_OPEN 委托、真日历与组合风控、决策/成交/复盘、评估、行业树和告警处置 | 📝 设计中；A1 对应 PHASE3-01，实现待批准 | [设计](design/FE-5-QUANT-EXECUTION-LOOP-DESIGN.md) · [详细设计](detailed-design/FE-5-QUANT-EXECUTION-LOOP-DETAILED-DESIGN.md) · 测试报告后置 |

FE-5 不拆临时子编号。本轮只落盘总体设计与详细设计，不修改前端代码、不执行业务写操作、不启动三期 B；A2–A5 等各自后端契约与实现批准后进行。

## 七、持续迭代与协作

1. 任务开始读取协作约定、对方 outbox、锁和 Git 状态。
2. 契约变化先更新 API 文档/OpenAPI，再生成类型和适配。
3. 共享文件修改前取锁，完成后释放；临时沟通只使用 `.runtime/collaboration/`。
4. 页面具备 loading、空态、错误与重试；金额、日期、状态和分页遵守现有工程约定。
5. 新功能先登记三件套，测试通过后更新本页，不以 Mock 冒充真实验收。

## 八、变更记录

| 版本 | 日期 | 变更 |
|---|---|---|
| v1.0 | 2026-12-08 | 建立前端工程文档体系和协作边界 |
| v1.1–v1.3 | 2026-12-08 至 2026-12-10 | FE-3、FE-2 报表运行迭代及只读验收 |
| v2.0 | 2026-12-12 | FE-1 至 FE-4 一期前端全部完成并通过验收 |
| v2.1 | 2026-12-22 | 二期交易域前端功能与自动化通过；健康检查待 task SSL 日志治理 |
| v2.2 | 2026-12-23 | task SSL 修复复核通过；区分记录健康检查行情盘前时间窗口问题 |
| v3.0 | 2026-12-23 | 量化研究可视化与前端 Docker 部署完成；47 单测、10 E2E 通过 |
| v3.1 | 2026-12-24 | 决策、T+1 预览与复盘报告验收；51 单测、11 E2E 通过 |
| v3.2 | 2026-12-25 | 开放 FE-5 编号；新增三期 A 前端总体设计与详细设计，实现和测试报告待批/后置 |
