# 账簿系统 — 文档索引

> **文档 ID：** DOC-INDEX
> **版本：** v3.7 · 2026-12-14
> **状态：** 活跃
> **结构：** 需求 / 总体设计 / 详细设计 / 测试 + 约定；Kimi 交接区单独保留
> **维护：** 新增/移动/删除文档必须同步本索引；提交前跑 `bash scripts/doc-lint.sh`

---

## 一、阅读顺序

| 顺序 | 文档 | 说明 |
|------|------|------|
| 1 | [../README.md](../README.md) | 项目定位与模块总览 |
| 2 | [conventions/](conventions/) | 先看规则：命名、编号、目录、文档规范 |
| 3 | [requirements/](requirements/) | 需求、路线、待办 |
| 4 | [design/ARCHITECTURE.md](design/ARCHITECTURE.md) · [design/API-DOCUMENT.md](design/API-DOCUMENT.md) | 总体设计与接口契约 |
| 5 | [detailed-design/](detailed-design/) · [test/](test/) | 按阶段查阅详细设计与测试 |

---

## 二、目录结构

```text
docs/
├── INDEX.md                      本索引
├── requirements/                 需求与规划（7）
│   ├── ROADMAP.md                会计域 PHASE1-01–16
│   ├── QUANT-TRADING-ROADMAP.md  交易域 PHASE2-01–06
│   ├── PENDING-WORK-CHECKLIST.md 待办与优先级
│   ├── V3-BLOCKCHAIN-QUANT-REQUIREMENTS.md  长期需求（部分已取代）
│   ├── VISUALIZATION-REQUIREMENTS.md        前端页面需求
│   ├── DELIVERY-GATES.md                    交付闸门与前端节奏
│   └── ACCOUNTING-READINESS.md              会计域就绪度
├── design/                       总体设计（21）
│   ├── ARCHITECTURE.md
│   ├── API-DOCUMENT.md
│   ├── phase1/PHASE1-01..16-*-DESIGN.md
│   └── phase2/PHASE2-01..06-*-DESIGN.md + PHASE2-MILESTONES.md
├── detailed-design/              详细设计（19）
├── test/                         测试报告（19）
├── conventions/                  强制规范（5）
│   ├── NAMING-CONVENTIONS.md
│   ├── DOCUMENTATION-STANDARDS.md
│   ├── 目录约定.md
│   ├── COLLABORATION-AGREEMENT.md
│   └── ENVIRONMENT-STRATEGY.md
├── frontend/                     前端工程文档（Kimi 管理）
│   ├── README.md                 前端进度与协作边界
│   ├── design/                   FE 阶段总体设计
│   ├── detailed-design/          FE 阶段详细设计
│   └── test/                     FE 阶段测试报告
├── FRONTEND-KICKOFF.md           当前前端分期与接口缺口
└── sessions/                     Kimi 会话记录（勿动）
```

---

## 三、需求文档（requirements/）

| 文档 | 用途 | 状态 |
|------|------|------|
| [ROADMAP.md](requirements/ROADMAP.md) | 会计域 PHASE1-01–16 路线与状态 | 活跃 |
| [QUANT-TRADING-ROADMAP.md](requirements/QUANT-TRADING-ROADMAP.md) | 交易域 PHASE2-01–06 路线 | 活跃 |
| [PENDING-WORK-CHECKLIST.md](requirements/PENDING-WORK-CHECKLIST.md) | 唯一待办与优先级清单 | 活跃 |
| [V3-BLOCKCHAIN-QUANT-REQUIREMENTS.md](requirements/V3-BLOCKCHAIN-QUANT-REQUIREMENTS.md) | 链上存证、长期治理、M0–M4 里程碑 | 部分已取代 |
| [VISUALIZATION-REQUIREMENTS.md](requirements/VISUALIZATION-REQUIREMENTS.md) | 前端页面、角色、数据需求 | 活跃 |
| [DELIVERY-GATES.md](requirements/DELIVERY-GATES.md) | 后端→前端交接闸门（Gate A–D） | 活跃 |
| [PHASE2-MILESTONES.md](requirements/PHASE2-MILESTONES.md) | 二期里程碑、开发/测试/验收勾选 | 活跃 |
| [ACCOUNTING-READINESS.md](requirements/ACCOUNTING-READINESS.md) | 会计域设计/开发/测试/上线就绪度 | 活跃 |

> V3 需求中：前端页面以 VISUALIZATION 为准；量化路线以 QUANT 为准；原 V3 排期文档已删除。

### 需求文档边界（按模块拆分，互不复制）

| 范围 | 权威文档 | 说明 |
|------|----------|------|
| 会计/审计后端 | V3-REQ + PHASE 三件套 | 长期链/治理在 V3 需求；已交付细节在 PHASE 设计 |
| 前端页面 | VISUALIZATION | 页面、角色、数据需求 |
| 交易/量化 | QUANT | 记账 + 交易系统路线与验收 |
| 执行台账 | PENDING | 只记剩余项、证据、优先级；不重复需求 |
| 交接节奏 | DELIVERY-GATES | API 冻结版本与前端批次 |

---

## 四、总体设计文档（design/）

| 文档 | 用途 |
|------|------|
| [ARCHITECTURE.md](design/ARCHITECTURE.md) | 模块划分、端口、部署拓扑 |
| [API-DOCUMENT.md](design/API-DOCUMENT.md) | 唯一接口契约（约定 + 全部接口） |
| [api/v1.0/README.md](api/v1.0/README.md) | 2026-12-08 接口快照（冻结基线） |
| [PHASE1-DESIGN-AUDIT-REPORT.md](design/DESIGN-AUDIT-REPORT-2026-12-10.md) | 一期设计审计（Batch 1：PHASE1-01–08） |

### 阶段总体设计

| 阶段 | 主题 | 状态 | 文档 |
|------|------|------|------|
| PHASE1-01 | 模块架构重构 | ✅ | [设计](design/phase1/PHASE1-01-MODULE-REFACTOR-DESIGN.md) |
| PHASE1-02 | 复式记账核心 | ✅ | [设计](design/phase1/PHASE1-02-LEDGER-CORE-DESIGN.md) |
| PHASE1-03 | 审批流与批处理 | ✅ 后端单级完成；多级二期 | [设计](design/phase1/PHASE1-03-WORKFLOW-BATCH-DESIGN.md) |
| PHASE1-04 | 基础设施部署 | ✅ | [设计](design/phase1/PHASE1-04-INFRA-DEPLOYMENT-DESIGN.md) |
| PHASE1-05 | 持久化与安全 | ✅ | [设计](design/phase1/PHASE1-05-PERSISTENCE-OPTIMIZATION-DESIGN.md) |
| PHASE1-06 | 大数据分析层 | ✅ 一期审计作业完成；平台二期 | [设计](design/phase1/PHASE1-06-BIG-DATA-DESIGN.md) |
| PHASE1-07 | 科目与辅助核算 | ✅ | [设计](design/phase1/PHASE1-07-ACCOUNT-SUBJECT-DESIGN.md) |
| PHASE1-08 | 凭证管理深化 | ✅ 核心完成；Flowable 归 03 | [设计](design/phase1/PHASE1-08-VOUCHER-MANAGEMENT-DESIGN.md) |
| PHASE1-09 | 期末结账 | ✅ | [设计](design/phase1/PHASE1-09-PERIOD-END-CLOSING-DESIGN.md) |
| PHASE1-10 | 财务报表 | ✅ numbered 行/现金期初期末完成 | [设计](design/phase1/PHASE1-10-FINANCIAL-STATEMENTS-DESIGN.md) |
| PHASE1-11 | 成本核算 | ✅ | [设计](design/phase1/PHASE1-11-COST-ACCOUNTING-DESIGN.md) |
| PHASE1-12 | 固定资产 | ✅ | [设计](design/phase1/PHASE1-12-FIXED-ASSET-DESIGN.md) |
| PHASE1-13 | 往来账龄与坏账 | ✅ | [设计](design/phase1/PHASE1-13-AGING-DESIGN.md) |
| PHASE1-14 | 存货计价 | ✅ | [设计](design/phase1/PHASE1-14-INVENTORY-DESIGN.md) |
| PHASE1-15 | 预算管理 | ✅ 分页完成 | [设计](design/phase1/PHASE1-15-BUDGET-DESIGN.md) |
| PHASE1-16 | 审计合规 | ✅ | [设计](design/phase1/PHASE1-16-AUDIT-DESIGN.md) |
| PHASE2-01 | 交易模拟器 | 🚧 AkShare 待接 | [设计](design/phase2/PHASE2-01-TRADE-SIMULATOR-DESIGN.md) |
| PHASE2-02 | 交易记账适配 | ✅ | [设计](design/phase2/PHASE2-02-TRADE-BOOKING-DESIGN.md) |
| PHASE2-03 | 审计规则 | ✅ | [设计](design/phase2/PHASE2-03-AUDIT-RULES-DESIGN.md) |
| PHASE2-04 | 事件化 | ⬜ 设计待补 | — |
| PHASE2-05 | 行情数据采集 | 🚧 M1：表/API/采集器骨架 | [设计](design/phase2/PHASE2-05-MARKET-DATA-DESIGN.md) |
| PHASE2-06 | 组合与风控 | ⬜ 设计待补 | — |

---

## 五、详细设计文档（detailed-design/）

| 阶段 | 主题 | 文档 |
|------|------|------|
| PHASE1-01 | 模块架构重构 | [详细设计](detailed-design/phase1/PHASE1-01-MODULE-REFACTOR-DETAILED-DESIGN.md) |
| PHASE1-02 | 复式记账核心 | [详细设计](detailed-design/phase1/PHASE1-02-LEDGER-CORE-DETAILED-DESIGN.md) |
| PHASE1-03 | 审批流与批处理 | [详细设计](detailed-design/phase1/PHASE1-03-WORKFLOW-BATCH-DETAILED-DESIGN.md) |
| PHASE1-04 | 基础设施部署 | [详细设计](detailed-design/phase1/PHASE1-04-INFRA-DEPLOYMENT-DETAILED-DESIGN.md) |
| PHASE1-05 | 持久化与安全 | [详细设计](detailed-design/phase1/PHASE1-05-PERSISTENCE-OPTIMIZATION-DETAILED-DESIGN.md) |
| PHASE1-06 | 大数据分析层 | [详细设计](detailed-design/phase1/PHASE1-06-BIG-DATA-DETAILED-DESIGN.md) |
| PHASE1-07 | 科目与辅助核算 | [详细设计](detailed-design/phase1/PHASE1-07-ACCOUNT-SUBJECT-DETAILED-DESIGN.md) |
| PHASE1-08 | 凭证管理深化 | [详细设计](detailed-design/phase1/PHASE1-08-VOUCHER-MANAGEMENT-DETAILED-DESIGN.md) |
| PHASE1-09 | 期末结账 | [详细设计](detailed-design/phase1/PHASE1-09-PERIOD-END-CLOSING-DETAILED-DESIGN.md) |
| PHASE1-10 | 财务报表 | [详细设计](detailed-design/phase1/PHASE1-10-FINANCIAL-STATEMENTS-DETAILED-DESIGN.md) |
| PHASE1-11 | 成本核算 | [详细设计](detailed-design/phase1/PHASE1-11-COST-ACCOUNTING-DETAILED-DESIGN.md) |
| PHASE1-12 | 固定资产 | [详细设计](detailed-design/phase1/PHASE1-12-FIXED-ASSET-DETAILED-DESIGN.md) |
| PHASE1-13 | 往来账龄与坏账 | [详细设计](detailed-design/phase1/PHASE1-13-AGING-DETAILED-DESIGN.md) |
| PHASE1-14 | 存货计价 | [详细设计](detailed-design/phase1/PHASE1-14-INVENTORY-DETAILED-DESIGN.md) |
| PHASE1-15 | 预算管理 | [详细设计](detailed-design/phase1/PHASE1-15-BUDGET-DETAILED-DESIGN.md) |
| PHASE1-16 | 审计合规 | [详细设计](detailed-design/phase1/PHASE1-16-AUDIT-DETAILED-DESIGN.md) |
| PHASE2-01 | 交易模拟器 | [详细设计](detailed-design/phase2/PHASE2-01-TRADE-SIMULATOR-DETAILED-DESIGN.md) |
| PHASE2-02 | 交易记账适配 | [详细设计](detailed-design/phase2/PHASE2-02-TRADE-BOOKING-DETAILED-DESIGN.md) |
| PHASE2-03 | 审计规则 | [详细设计](detailed-design/phase2/PHASE2-03-AUDIT-RULES-DETAILED-DESIGN.md) |
| PHASE2-05 | 行情数据采集 | [详细设计](detailed-design/phase2/PHASE2-05-MARKET-DATA-DETAILED-DESIGN.md) |

---

## 六、测试文档（test/）

| 阶段 | 主题 | 文档 |
|------|------|------|
| PHASE1-01 | 模块架构重构 | [测试报告](test/phase1/PHASE1-01-MODULE-REFACTOR-TEST-REPORT.md) |
| PHASE1-02 | 复式记账核心 | [测试报告](test/phase1/PHASE1-02-LEDGER-CORE-TEST-REPORT.md) |
| PHASE1-03 | 审批流与批处理 | [测试报告](test/phase1/PHASE1-03-WORKFLOW-BATCH-TEST-REPORT.md) |
| PHASE1-04 | 基础设施部署 | [测试报告](test/phase1/PHASE1-04-INFRA-DEPLOYMENT-TEST-REPORT.md) |
| PHASE1-05 | 持久化与安全 | [测试报告](test/phase1/PHASE1-05-PERSISTENCE-OPTIMIZATION-TEST-REPORT.md) |
| PHASE1-06 | 大数据分析层 | [测试报告](test/phase1/PHASE1-06-BIG-DATA-TEST-REPORT.md) |
| PHASE1-07 | 科目与辅助核算 | [测试报告](test/phase1/PHASE1-07-ACCOUNT-SUBJECT-TEST-REPORT.md) |
| PHASE1-08 | 凭证管理深化 | [测试报告](test/phase1/PHASE1-08-VOUCHER-MANAGEMENT-TEST-REPORT.md) |
| PHASE1-09 | 期末结账 | [测试报告](test/phase1/PHASE1-09-PERIOD-END-CLOSING-TEST-REPORT.md) |
| PHASE1-10 | 财务报表 | [测试报告](test/phase1/PHASE1-10-FINANCIAL-STATEMENTS-TEST-REPORT.md) |
| PHASE1-11 | 成本核算 | [测试报告](test/phase1/PHASE1-11-COST-ACCOUNTING-TEST-REPORT.md) |
| PHASE1-12 | 固定资产 | [测试报告](test/phase1/PHASE1-12-FIXED-ASSET-TEST-REPORT.md) |
| PHASE1-13 | 往来账龄与坏账 | [测试报告](test/phase1/PHASE1-13-AGING-TEST-REPORT.md) |
| PHASE1-14 | 存货计价 | [测试报告](test/phase1/PHASE1-14-INVENTORY-TEST-REPORT.md) |
| PHASE1-15 | 预算管理 | [测试报告](test/phase1/PHASE1-15-BUDGET-TEST-REPORT.md) |
| PHASE1-16 | 审计合规 | [测试报告](test/phase1/PHASE1-16-AUDIT-TEST-REPORT.md) |
| PHASE2-01 | 交易模拟器 | [测试报告](test/phase2/PHASE2-01-TRADE-SIMULATOR-TEST-REPORT.md) |
| PHASE2-02 | 交易记账适配 | [测试报告](test/phase2/PHASE2-02-TRADE-BOOKING-TEST-REPORT.md) |
| PHASE2-03 | 审计规则 | [测试报告](test/phase2/PHASE2-03-AUDIT-RULES-TEST-REPORT.md) |
| PHASE2-05 | 行情数据采集 | [测试计划](test/phase2/PHASE2-05-MARKET-DATA-TEST-REPORT.md)（未执行） |

---

## 七、约定文档（conventions/，强制）

| 文档 | 用途 |
|------|------|
| [NAMING-CONVENTIONS.md](conventions/NAMING-CONVENTIONS.md) | 数据库/Java/REST/Kafka/数仓/文件/端口/Git 命名与编号 |
| [DOCUMENTATION-STANDARDS.md](conventions/DOCUMENTATION-STANDARDS.md) | 文档类型、头部、状态、生命周期、评审 |
| [目录约定.md](conventions/目录约定.md) | docs/file/scripts/frontend 放置规则与 SQL 顺序 |
| [ENVIRONMENT-STRATEGY.md](conventions/ENVIRONMENT-STRATEGY.md) | dev/sit/uat/prod 环境策略 |
| [COLLABORATION-AGREEMENT.md](conventions/COLLABORATION-AGREEMENT.md) | 前后端目录边界、接口协调、异步信箱、共享文件锁与握手协议 |

---

## 八、前端工程文档与交接区（Kimi 管理）

| 文档 | 说明 |
|------|------|
| [frontend/README.md](frontend/README.md) | 前端工程进度、文档体系与联合开发约定 |
| [FE-1 交易工作台总体设计](frontend/design/FE-1-TRADE-WORKSPACE-DESIGN.md) | 权益、盈亏、成交/委托和对账明细 |
| [FE-1 交易工作台详细设计](frontend/detailed-design/FE-1-TRADE-WORKSPACE-DETAILED-DESIGN.md) | 交易分页、Map 适配和页面行为 |
| [FE-1 交易工作台测试报告](frontend/test/FE-1-TRADE-WORKSPACE-TEST-REPORT.md) | 真实交易数据与全量回归结果 |
| [FE-2 报表运行总体设计](frontend/design/FE-2-REPORT-OPERATIONS-DESIGN.md) | 报表模板、CSV 导出和批处理对账设计 |
| [FE-2 报表运行详细设计](frontend/detailed-design/FE-2-REPORT-OPERATIONS-DETAILED-DESIGN.md) | 模板、Blob 下载和 task 适配设计 |
| [FE-2 报表运行测试报告](frontend/test/FE-2-REPORT-OPERATIONS-TEST-REPORT.md) | 预检、自动化结果与 task 阻塞证据 |
| [FE-3 总体设计](frontend/design/FE-3-AUDIT-DESIGN.md) | 审计中心页面、路由、组件与验收设计 |
| [FE-3 详细设计](frontend/detailed-design/FE-3-AUDIT-DETAILED-DESIGN.md) | 审计 API 适配、页面行为与测试设计 |
| [FE-3 测试报告](frontend/test/FE-3-AUDIT-TEST-REPORT.md) | 审计自动化与授权人工写验收结果 |
| [FE-4 系统管理总体设计](frontend/design/FE-4-SYSTEM-GOVERNANCE-DESIGN.md) | 用户、角色权限和字典工作台 |
| [FE-4 系统管理详细设计](frontend/detailed-design/FE-4-SYSTEM-GOVERNANCE-DETAILED-DESIGN.md) | RBAC、用户白名单和只读字典设计 |
| [FE-4 系统管理测试报告](frontend/test/FE-4-SYSTEM-GOVERNANCE-TEST-REPORT.md) | 系统管理真实验收与安全边界 |
| [FRONTEND-KICKOFF.md](FRONTEND-KICKOFF.md) | 当前前端分期与接口/契约缺口 |
| [sessions/](sessions/) | 前端历史对话记录；由 Kimi 管理 |

> FRONTEND-KICKOFF 继续维护当前分期与接口缺口；前端工程进度以 `frontend/README.md` 为准。sessions 仅保留历史追溯。

---

## 九、生命周期与清理记录

| 文档 | 处理 | 说明 |
|------|------|------|
| V3-BLOCKCHAIN-QUANT-ROADMAP.md | **已删除**（2026-12-08） | M5 由 QUANT 取代；M0–M4 里程碑保留在 V3 需求 |
| file/目录约定.md | **已删除**（2026-12-08） | 内容合并到 conventions/目录约定.md |
| V3-BLOCKCHAIN-QUANT-REQUIREMENTS.md | 部分已取代 | 前端/量化部分让位；链与治理仍有效 |
| PHASE1-01–19 三件套 | 保留 | 历史交付资产，四类结构中的设计/详设/测试 |
| KIMI-HANDOFF-2026-12-08.md | **已删除**（2026-12-10） | FE-0–FE-2 内容已由前端工程文档和 sessions 承接 |
| BACKEND-TO-FRONTEND-HANDOFF-2026-12-10.md | **已删除**（2026-12-10） | 新增接口与限制已迁入 FE-2 报表运行三件套和当前缺口表 |

---

## 十、当前进度

| 模块 | 状态 |
|------|------|
| 账簿核心（记账/结账/报表） | ✅ 可用；报表支持未结账回退 |
| 交易域 | ⚠️ 二期部分：模拟器/记账/审计接口有，行情/事件化/组合未做 |
| 审计 | ✅ 留痕 + 追溯 + 8 条规则 + 统计看板 |
| 权限 | ✅ RBAC 后端（角色/权限/用户角色/me） |
| 前端 | FE-0–FE-4 一期全部完成；五服务类型生成、36 项单测、构建、5 条 E2E 与 FE-3 人工写验收通过 |
| 文档治理 | ✅ 四类结构 + 约定 + doc-lint + pre-commit |

---

## 十一、文档校验

| 规则 | 位置 |
|------|------|
| 文档类型、头部、生命周期 | [conventions/DOCUMENTATION-STANDARDS.md](conventions/DOCUMENTATION-STANDARDS.md) |
| 目录与 SQL 顺序 | [conventions/目录约定.md](conventions/目录约定.md) |
| 编号：一期 PHASE1-{NN}、二期 PHASE2-{NN} | [conventions/NAMING-CONVENTIONS.md](conventions/NAMING-CONVENTIONS.md) |
| 自动校验 | `bash scripts/doc-lint.sh` |
| 提交拦截 | `bash scripts/install-git-hooks.sh` |

---

## 十二、变更记录

| 版本 | 日期 | 变更 |
|------|------|------|
| v1.0 | 2026-12-07 | 首版：阅读顺序、阶段索引 |
| v2.0 | 2026-12-08 | 编号统一、生命周期表 |
| v3.0 | 2026-12-08 | 四类目录重构；删除 V3 排期与 file 目录约定；Kimi 交接区隔离 |
| v3.1 | 2026-12-08 | 新增前端工程文档入口与 FE-3 三件套；交接包转为历史追溯 |
| v3.2 | 2026-12-08 | 记录 FE-3 代码与只读验收完成及真实写操作待验收状态 |
| v3.3 | 2026-12-08 | 登记前后端协作约定及异步信箱、文件锁握手协议 |
| v3.4 | 2026-12-10 | 新增 FE-2 报表运行三件套；清理已完成的前后交接文档 |
| v3.5 | 2026-12-10 | 后端修复后 FE-2 类型生成与完整只读验收通过 |
| v3.6 | 2026-12-13 | 登记 FE-1/FE-4 三件套；一期前端全部验收完成 |
