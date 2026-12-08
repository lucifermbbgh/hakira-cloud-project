# 账簿系统 — 文档索引

> **文档 ID：** DOC-INDEX
> **版本：** v3.0 · 2026-12-08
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
| 6 | [KIMI-HANDOFF-2026-12-08.md](KIMI-HANDOFF-2026-12-08.md) | 仅前端交接使用（Kimi 管理） |

---

## 二、目录结构

```text
docs/
├── INDEX.md                      本索引
├── requirements/                 需求与规划（7）
│   ├── ROADMAP.md                会计域 PHASE-01–16
│   ├── QUANT-TRADING-ROADMAP.md  交易域 PHASE-17–22
│   ├── PENDING-WORK-CHECKLIST.md 待办与优先级
│   ├── V3-BLOCKCHAIN-QUANT-REQUIREMENTS.md  长期需求（部分已取代）
│   ├── VISUALIZATION-REQUIREMENTS.md        前端页面需求
│   ├── DELIVERY-GATES.md                    交付闸门与前端节奏
│   └── ACCOUNTING-READINESS.md              会计域就绪度
├── design/                       总体设计（21）
│   ├── ARCHITECTURE.md
│   ├── API-DOCUMENT.md
│   └── PHASE-01..19-*-DESIGN.md
├── detailed-design/              详细设计（19）
├── test/                         测试报告（19）
├── conventions/                  强制规范（4）
│   ├── NAMING-CONVENTIONS.md
│   ├── DOCUMENTATION-STANDARDS.md
│   ├── 目录约定.md
│   └── ENVIRONMENT-STRATEGY.md
├── FRONTEND-KICKOFF.md           前端开工清单（交接区）
├── KIMI-HANDOFF-2026-12-08.md    Kimi 交接（勿动）
└── sessions/                     Kimi 会话记录（勿动）
```

---

## 三、需求文档（requirements/）

| 文档 | 用途 | 状态 |
|------|------|------|
| [ROADMAP.md](requirements/ROADMAP.md) | 会计域 PHASE-01–16 路线与状态 | 活跃 |
| [QUANT-TRADING-ROADMAP.md](requirements/QUANT-TRADING-ROADMAP.md) | 交易域 PHASE-17–22 路线 | 活跃 |
| [PENDING-WORK-CHECKLIST.md](requirements/PENDING-WORK-CHECKLIST.md) | 唯一待办与优先级清单 | 活跃 |
| [V3-BLOCKCHAIN-QUANT-REQUIREMENTS.md](requirements/V3-BLOCKCHAIN-QUANT-REQUIREMENTS.md) | 链上存证、长期治理、M0–M4 里程碑 | 部分已取代 |
| [VISUALIZATION-REQUIREMENTS.md](requirements/VISUALIZATION-REQUIREMENTS.md) | 前端页面、角色、数据需求 | 活跃 |
| [DELIVERY-GATES.md](requirements/DELIVERY-GATES.md) | 后端→前端交接闸门（Gate A–D） | 活跃 |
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

### 阶段总体设计

| 阶段 | 主题 | 状态 | 文档 |
|------|------|------|------|
| PHASE-01 | 模块架构重构 | ✅ | [设计](design/PHASE-01-MODULE-REFACTOR-DESIGN.md) |
| PHASE-02 | 复式记账核心 | ✅ | [设计](design/PHASE-02-LEDGER-CORE-DESIGN.md) |
| PHASE-03 | 审批流与批处理 | ⚠️ 框架就绪 | [设计](design/PHASE-03-WORKFLOW-BATCH-DESIGN.md) |
| PHASE-04 | 基础设施部署 | ✅ | [设计](design/PHASE-04-INFRA-DEPLOYMENT-DESIGN.md) |
| PHASE-05 | 持久化与安全 | ✅ | [设计](design/PHASE-05-PERSISTENCE-OPTIMIZATION-DESIGN.md) |
| PHASE-06 | 大数据分析层 | ⚠️ 基建完成 | [设计](design/PHASE-06-BIG-DATA-DESIGN.md) |
| PHASE-07 | 科目与辅助核算 | ✅ | [设计](design/PHASE-07-ACCOUNT-SUBJECT-DESIGN.md) |
| PHASE-08 | 凭证管理深化 | ✅ | [设计](design/PHASE-08-VOUCHER-MANAGEMENT-DESIGN.md) |
| PHASE-09 | 期末结账 | ✅ | [设计](design/PHASE-09-PERIOD-END-CLOSING-DESIGN.md) |
| PHASE-10 | 财务报表 | ✅ | [设计](design/PHASE-10-FINANCIAL-STATEMENTS-DESIGN.md) |
| PHASE-11 | 成本核算 | ✅ | [设计](design/PHASE-11-COST-ACCOUNTING-DESIGN.md) |
| PHASE-12 | 固定资产 | ✅ | [设计](design/PHASE-12-FIXED-ASSET-DESIGN.md) |
| PHASE-13 | 往来账龄与坏账 | ✅ | [设计](design/PHASE-13-AGING-DESIGN.md) |
| PHASE-14 | 存货计价 | ✅ | [设计](design/PHASE-14-INVENTORY-DESIGN.md) |
| PHASE-15 | 预算管理 | ✅ | [设计](design/PHASE-15-BUDGET-DESIGN.md) |
| PHASE-16 | 审计合规 | ✅ | [设计](design/PHASE-16-AUDIT-DESIGN.md) |
| PHASE-17 | 交易模拟器 | 🚧 AkShare 待接 | [设计](design/PHASE-17-TRADE-SIMULATOR-DESIGN.md) |
| PHASE-18 | 交易记账适配 | ✅ | [设计](design/PHASE-18-TRADE-BOOKING-DESIGN.md) |
| PHASE-19 | 审计规则 | ✅ | [设计](design/PHASE-19-AUDIT-RULES-DESIGN.md) |

---

## 五、详细设计文档（detailed-design/）

| 阶段 | 主题 | 文档 |
|------|------|------|
| PHASE-01 | 模块架构重构 | [详细设计](detailed-design/PHASE-01-MODULE-REFACTOR-DETAILED-DESIGN.md) |
| PHASE-02 | 复式记账核心 | [详细设计](detailed-design/PHASE-02-LEDGER-CORE-DETAILED-DESIGN.md) |
| PHASE-03 | 审批流与批处理 | [详细设计](detailed-design/PHASE-03-WORKFLOW-BATCH-DETAILED-DESIGN.md) |
| PHASE-04 | 基础设施部署 | [详细设计](detailed-design/PHASE-04-INFRA-DEPLOYMENT-DETAILED-DESIGN.md) |
| PHASE-05 | 持久化与安全 | [详细设计](detailed-design/PHASE-05-PERSISTENCE-OPTIMIZATION-DETAILED-DESIGN.md) |
| PHASE-06 | 大数据分析层 | [详细设计](detailed-design/PHASE-06-BIG-DATA-DETAILED-DESIGN.md) |
| PHASE-07 | 科目与辅助核算 | [详细设计](detailed-design/PHASE-07-ACCOUNT-SUBJECT-DETAILED-DESIGN.md) |
| PHASE-08 | 凭证管理深化 | [详细设计](detailed-design/PHASE-08-VOUCHER-MANAGEMENT-DETAILED-DESIGN.md) |
| PHASE-09 | 期末结账 | [详细设计](detailed-design/PHASE-09-PERIOD-END-CLOSING-DETAILED-DESIGN.md) |
| PHASE-10 | 财务报表 | [详细设计](detailed-design/PHASE-10-FINANCIAL-STATEMENTS-DETAILED-DESIGN.md) |
| PHASE-11 | 成本核算 | [详细设计](detailed-design/PHASE-11-COST-ACCOUNTING-DETAILED-DESIGN.md) |
| PHASE-12 | 固定资产 | [详细设计](detailed-design/PHASE-12-FIXED-ASSET-DETAILED-DESIGN.md) |
| PHASE-13 | 往来账龄与坏账 | [详细设计](detailed-design/PHASE-13-AGING-DETAILED-DESIGN.md) |
| PHASE-14 | 存货计价 | [详细设计](detailed-design/PHASE-14-INVENTORY-DETAILED-DESIGN.md) |
| PHASE-15 | 预算管理 | [详细设计](detailed-design/PHASE-15-BUDGET-DETAILED-DESIGN.md) |
| PHASE-16 | 审计合规 | [详细设计](detailed-design/PHASE-16-AUDIT-DETAILED-DESIGN.md) |
| PHASE-17 | 交易模拟器 | [详细设计](detailed-design/PHASE-17-TRADE-SIMULATOR-DETAILED-DESIGN.md) |
| PHASE-18 | 交易记账适配 | [详细设计](detailed-design/PHASE-18-TRADE-BOOKING-DETAILED-DESIGN.md) |
| PHASE-19 | 审计规则 | [详细设计](detailed-design/PHASE-19-AUDIT-RULES-DETAILED-DESIGN.md) |

---

## 六、测试文档（test/）

| 阶段 | 主题 | 文档 |
|------|------|------|
| PHASE-01 | 模块架构重构 | [测试报告](test/PHASE-01-MODULE-REFACTOR-TEST-REPORT.md) |
| PHASE-02 | 复式记账核心 | [测试报告](test/PHASE-02-LEDGER-CORE-TEST-REPORT.md) |
| PHASE-03 | 审批流与批处理 | [测试报告](test/PHASE-03-WORKFLOW-BATCH-TEST-REPORT.md) |
| PHASE-04 | 基础设施部署 | [测试报告](test/PHASE-04-INFRA-DEPLOYMENT-TEST-REPORT.md) |
| PHASE-05 | 持久化与安全 | [测试报告](test/PHASE-05-PERSISTENCE-OPTIMIZATION-TEST-REPORT.md) |
| PHASE-06 | 大数据分析层 | [测试报告](test/PHASE-06-BIG-DATA-TEST-REPORT.md) |
| PHASE-07 | 科目与辅助核算 | [测试报告](test/PHASE-07-ACCOUNT-SUBJECT-TEST-REPORT.md) |
| PHASE-08 | 凭证管理深化 | [测试报告](test/PHASE-08-VOUCHER-MANAGEMENT-TEST-REPORT.md) |
| PHASE-09 | 期末结账 | [测试报告](test/PHASE-09-PERIOD-END-CLOSING-TEST-REPORT.md) |
| PHASE-10 | 财务报表 | [测试报告](test/PHASE-10-FINANCIAL-STATEMENTS-TEST-REPORT.md) |
| PHASE-11 | 成本核算 | [测试报告](test/PHASE-11-COST-ACCOUNTING-TEST-REPORT.md) |
| PHASE-12 | 固定资产 | [测试报告](test/PHASE-12-FIXED-ASSET-TEST-REPORT.md) |
| PHASE-13 | 往来账龄与坏账 | [测试报告](test/PHASE-13-AGING-TEST-REPORT.md) |
| PHASE-14 | 存货计价 | [测试报告](test/PHASE-14-INVENTORY-TEST-REPORT.md) |
| PHASE-15 | 预算管理 | [测试报告](test/PHASE-15-BUDGET-TEST-REPORT.md) |
| PHASE-16 | 审计合规 | [测试报告](test/PHASE-16-AUDIT-TEST-REPORT.md) |
| PHASE-17 | 交易模拟器 | [测试报告](test/PHASE-17-TRADE-SIMULATOR-TEST-REPORT.md) |
| PHASE-18 | 交易记账适配 | [测试报告](test/PHASE-18-TRADE-BOOKING-TEST-REPORT.md) |
| PHASE-19 | 审计规则 | [测试报告](test/PHASE-19-AUDIT-RULES-TEST-REPORT.md) |

---

## 七、约定文档（conventions/，强制）

| 文档 | 用途 |
|------|------|
| [NAMING-CONVENTIONS.md](conventions/NAMING-CONVENTIONS.md) | 数据库/Java/REST/Kafka/数仓/文件/端口/Git 命名与编号 |
| [DOCUMENTATION-STANDARDS.md](conventions/DOCUMENTATION-STANDARDS.md) | 文档类型、头部、状态、生命周期、评审 |
| [目录约定.md](conventions/目录约定.md) | docs/file/scripts/frontend 放置规则与 SQL 顺序 |
| [ENVIRONMENT-STRATEGY.md](conventions/ENVIRONMENT-STRATEGY.md) | dev/sit/uat/prod 环境策略 |

---

## 八、交接区（Kimi 管理，本轮未修改）

| 文档 | 说明 |
|------|------|
| [FRONTEND-KICKOFF.md](FRONTEND-KICKOFF.md) | 前端开工清单、FE-0–FE-4 分期、Kimi 提示词 |
| [KIMI-HANDOFF-2026-12-08.md](KIMI-HANDOFF-2026-12-08.md) | 前端 FE-0–FE-2 交接包；由 Kimi 读取/修改/删除 |
| [sessions/](sessions/) | 前端历史对话记录；由 Kimi 管理 |

> FRONTEND-KICKOFF 归入交接区；KIMI-HANDOFF 与 sessions **本轮未修改**，由 Kimi 更新。

---

## 九、生命周期与清理记录

| 文档 | 处理 | 说明 |
|------|------|------|
| V3-BLOCKCHAIN-QUANT-ROADMAP.md | **已删除**（2026-12-08） | M5 由 QUANT 取代；M0–M4 里程碑保留在 V3 需求 |
| file/目录约定.md | **已删除**（2026-12-08） | 内容合并到 conventions/目录约定.md |
| V3-BLOCKCHAIN-QUANT-REQUIREMENTS.md | 部分已取代 | 前端/量化部分让位；链与治理仍有效 |
| PHASE-01–19 三件套 | 保留 | 历史交付资产，四类结构中的设计/详设/测试 |

---

## 十、当前进度

| 模块 | 状态 |
|------|------|
| 账簿核心（记账/结账/报表） | ✅ 可用；报表支持未结账回退 |
| 交易域 | ✅ 模拟器/记账/审计/查询接口；行情待接 |
| 审计 | ✅ 留痕 + 追溯 + 8 条规则 + 统计看板 |
| 权限 | ✅ RBAC 后端（角色/权限/用户角色/me） |
| 前端 | FE-0–FE-2 已交付；FE-3/FE-4 待做 |
| 文档治理 | ✅ 四类结构 + 约定 + doc-lint + pre-commit |

---

## 十一、文档校验

| 规则 | 位置 |
|------|------|
| 文档类型、头部、生命周期 | [conventions/DOCUMENTATION-STANDARDS.md](conventions/DOCUMENTATION-STANDARDS.md) |
| 目录与 SQL 顺序 | [conventions/目录约定.md](conventions/目录约定.md) |
| 编号：仅 PHASE-{NN} | [conventions/NAMING-CONVENTIONS.md](conventions/NAMING-CONVENTIONS.md) |
| 自动校验 | `bash scripts/doc-lint.sh` |
| 提交拦截 | `bash scripts/install-git-hooks.sh` |

---

## 十二、变更记录

| 版本 | 日期 | 变更 |
|------|------|------|
| v1.0 | 2026-12-07 | 首版：阅读顺序、阶段索引 |
| v2.0 | 2026-12-08 | 编号统一、生命周期表 |
| v3.0 | 2026-12-08 | 四类目录重构；删除 V3 排期与 file 目录约定；Kimi 交接区隔离 |
