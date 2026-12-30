# 前端工程文档与交付进度

> **文档 ID：** DOC-FE-INDEX
> **版本：** v3.17 · 2026-12-30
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

前端使用 FE-0 至 FE-7，不补零；后端使用 PHASE1/PHASE2/PHASE3 编号。每个结构性迭代形成三件套，测试完成后更新进度。三期前端重排已获用户批准：FE-5 决策与执行、FE-6 实时风险与运营、FE-7 研究与实验。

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

FE-1 已扩展行情研究、7 个策略运行与净值/成交/决策、多账户与 T+1、完整委托执行、组合风控、运营日志和链上存证。二期专项 43/43 单测、9/9 E2E 通过；写操作只读验收，task JDBC SSL 异常和行情盘前时间窗口均已修复；二期交付时 Docker healthcheck 全部通过，当前回归状态详见各 FE 测试报告。

量化研究工作台已采用左侧子菜单，覆盖标的与行业、指标库、规则库、规则命中审查、运行结果看板及独立「决策与复盘」页面。决策页覆盖列表筛选、累计统计、买前报告、T+1 假设费后预览和逐股复盘；真实 CLOSED/CONFIRMED 样例已验收，不自动下单或导出报告。全量 51/51 单测、11/11 E2E 通过，自动化业务写请求为 0。

前端已加入统一 Compose，以 `hakira_ledger_frontend` Nginx 容器提供 5173 服务，生产构建与 SPA 回退已验证。

## 六、三期前端（FE-5–FE-7）

| 阶段 | 范围与对应后端阶段 | 状态 | 交付证据 |
|---|---|---|---|
| FE-5 | 决策与执行闭环：PHASE3-01 NEXT_OPEN 委托/真日历/组合风控；PHASE3-06 手工决策、显式绑定、复盘 precheck 与 Decision 360；独立 SELL/EXIT 档案；复盘样本与账户实现盈亏分区；运行批次创建 BUY 与中文退出模板；买卖真实 /page 分页；PHASE3-12 反馈评价；PHASE3-13～16 事前简报、事中持仓处置、事后四问及 feedbackUse | 🚧 进行中；A1、Decision 360、独立 SELL、反馈评价与人类视图只读验收通过，完整写闭环待授权 | [设计](design/FE-5-QUANT-EXECUTION-LOOP-DESIGN.md) · [详细设计](detailed-design/FE-5-QUANT-EXECUTION-LOOP-DETAILED-DESIGN.md) · [测试报告](test/FE-5-QUANT-EXECUTION-LOOP-TEST-REPORT.md) |
| FE-6 | 实时风险与运营中心：PHASE3-03 账簿/交易复核、PHASE3-04 持仓行情/公告事件、PHASE3-10 运营追溯；负责今日决策台页面壳与统一卡片协议 | 🚧 进行中；B0 数据底座只读切片通过，B1 新增健康门禁待后端恢复 | [设计](design/FE-6-REALTIME-RISK-OPERATIONS-DESIGN.md) · [详细设计](detailed-design/FE-6-REALTIME-RISK-OPERATIONS-DETAILED-DESIGN.md) · [B0 测试报告](test/FE-6-REALTIME-RISK-OPERATIONS-TEST-REPORT.md) |
| FE-7 | 研究与实验工作台：PHASE3-07 时点数据/因子目录/多根树、PHASE3-08 因子验证/回测/实验预登记、PHASE3-09 评估报告 | 🚧 进行中；指标参数/弹窗、规则定义/命中/任务分离只读切片通过，完整研究/实验流程待实现 | [设计](design/FE-7-RESEARCH-EXPERIMENT-WORKBENCH-DESIGN.md) · [详细设计](detailed-design/FE-7-RESEARCH-EXPERIMENT-WORKBENCH-DETAILED-DESIGN.md) · [只读切片测试](test/FE-7-RESEARCH-EXPERIMENT-WORKBENCH-TEST-REPORT.md) |

W1 的 NEXT_OPEN 前端适配已完成，量化研究使用左侧子菜单和独立路由，保留局部页签及共享规则/运行上下文。标的与行业、指标参数与证据弹窗、规则定义/命中/任务分离与真实 RULE Decision 360 候选评价已完成只读切片；完整研究/实验和真实业务写验收仍需后续契约或单独授权。FE-6/FE-7 继续按各自后端契约推进，不虚构未定接口。今日决策台以「验证一个想法 / 担心持仓风险 / 复核一笔交易或账务」分别连接 FE-7、FE-6 和对应证据页。

PHASE3-13～16 已形成面向交易员的三段阅读路径：`/quant/research/decisions` 默认中文事前简报，`/quant/research/in-flight` 为真实分页持仓处置，`/quant/research/post-trade` 为事后四问。原始技术面板独立保留在 `/quant/research/feedback/technical`，默认人类视图不显示内部代码/编号。当前反馈经验全部为“仅观察，未用于买入判断”，不冒充生产评分或闸门。全量 35 个单测文件 105/105、22/22 真实网关 E2E 通过；量化 OpenAPI 网关 404 作为后端文档缺口登记。

> **待 Kimi（前端，2026-12-30）**：阶段交易评价默认/查询日期应取当前研究窗口（SIM-QTEST-01 本年 2026-01-05～2026-11-30）或服务端实际生效 fromDate/toDate；用户 fromDate 早于首笔成交日后端会自动从首笔成交日开始并返回中文 warning，前端要用响应 fromDate 刷新“实际评价区间”，不要再用旧 EVAL_V2_FROM_BEFORE_FIRST_FILL 阻断。错误展示用服务端中文 errorInfo，不拼接 88888/1000 错误码或 EVAL_V2/BRINSON 代码串。本次只改后端，frontend/src 未改；详见 FE-5 详细设计 §13.4。后端 v3.57 起 human post-trade 省略 benchmark 默认 INTERNAL_EW_MED_SEMI_50_50（医药/半导体），前端无需额外传 benchmark；显式旧 INTERNAL_EW_50_50 仍可，raw Brinson 默认旧基准不变。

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
| v3.3 | 2026-12-26 | 用户批准 FE-5/6/7 重排；FE-5 收缩为决策与执行，新增 FE-6/FE-7 设计边界 |
| v3.4 | 2026-12-26 | FE-5 A1 前端适配落地；56 单测通过，新增只读专项通过，全量 E2E/健康门禁受后端环境阻塞 |
| v3.5 | 2026-12-26 | 量化研究改为左侧四个子菜单与独立路由；全量 12/12 E2E 和健康检查通过 |
| v3.6 | 2026-12-26 | FE-6 首个 B0 数据底座只读切片交付；60 单测、13 E2E 通过，B1 新增健康门禁待恢复 |
| v3.7 | 2026-12-28 | 接受 Decision 360 草稿并完成接管复核；63 单测、14 E2E 通过，新增 FE-5 测试报告 |
| v3.8 | 2026-12-29 | 标的与行业、独立指标库、规则库与真实 RULE 360 证据落地；69 单测、15 E2E 通过，B2 Flink JDBC 健康门禁待恢复 |
| v3.9 | 2026-12-29 | 指标参数草稿与证据弹窗、独立规则命中审查、运行任务看板、候选多规则评价读取层；73 单测、16 E2E 通过 |
| v3.10 | 2026-12-29 | 指标/规则目录与独立详情路由分离，跨页小弹窗与候选大抽屉按场景区分；73 单测、16 E2E 通过 |
| v3.11 | 2026-12-29 | 持仓现金概览、独立 SELL 决策档案、候选数量与入选语义落地；78 单测、17/18 E2E，链上校验待后端 |
| v3.12 | 2026-12-29 | 复盘样本与账户实现盈亏分区，运行创建 BUY 上下文和历史回补校验，买卖列表/详情抽屉；83 单测、18/19 E2E，SELL 服务端分页及链上/基础设施健康待后端 |
| v3.13 | 2026-12-29 | 买卖真实 /page 与中文退出模板落地；正持仓日线 asOf、NOT_CLOSED 复盘前置约束及 REVIEWED 分支通过专项验收；86 单测、20/20 E2E，健康检查全部通过 |
| v3.14 | 2026-12-30 | 新增 PHASE3-12 交易反馈与评价工作区：20D 反馈/来源、组合评价 v2、Brinson、TCA 与 Shadow；33 文件 98 单测、21/21 E2E，INSUFFICIENT 和全部 warnings 可见，健康检查全部通过 |
| v3.15 | 2026-12-30 | PHASE3-13～16 人类评价上线：事前中文简报、事中分页处置、事后四问及 feedbackUse；35 文件 105 单测、22/22 E2E，原始技术证据独立保留 |
| v3.16 | 2026-12-30 | 待 Kimi：阶段交易评价默认/查询日期用研究窗口或服务端生效范围；早于首笔自动对齐后的响应日期刷新；业务错误不显示代码串/88888 |
| v3.17 | 2026-12-30 | 后端 human post-trade 省略 benchmark 默认 INTERNAL_EW_MED_SEMI_50_50；前端无需传 benchmark；旧显式基准与 raw Brinson 默认不变 |
