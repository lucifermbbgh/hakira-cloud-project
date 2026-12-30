# 账簿系统 — 文档索引

> **文档 ID：** DOC-INDEX
> **版本：** v5.10 · 2026-12-30
> **状态：** 活跃
> **结构：** 路线 / 总体设计 / 详细设计 / 测试 + 约定；前端工程文档独立
> **维护：** 新增/移动/删除文档必须同步本索引；提交前跑 `bash scripts/doc-lint.sh`

---

## 一、阅读顺序

| 顺序 | 文档 | 说明 |
|------|------|------|
| 1 | [../README.md](../README.md) | 项目定位与模块总览 |
| 2 | [conventions/](conventions/) | 先看规则：命名、编号、目录、文档规范 |
| 3 | [requirements/ROADMAP.md](requirements/ROADMAP.md) | 唯一阶段顺序/依赖图 |
| 3b | [requirements/THIRD-PHASE-HANDOFF-2026-12-25.md](requirements/THIRD-PHASE-HANDOFF-2026-12-25.md) | 三期启动交接（2026-12-25；三期 A 已启动，保留参考） |
| 4 | [design/ARCHITECTURE.md](design/ARCHITECTURE.md) · [design/API-DOCUMENT.md](design/API-DOCUMENT.md) | 总体设计（含长期设计/遗留）与接口契约 |
| 5 | [detailed-design/](detailed-design/) · [test/](test/) | 按阶段查阅详细设计与测试 |

---

## 二、目录结构

```text
docs/
├── INDEX.md                      本索引
├── requirements/                 路线（1）
│   ├── ROADMAP.md                唯一阶段顺序图与系统依赖图
│   └── THIRD-PHASE-HANDOFF-2026-12-25.md  三期启动交接（新对话先读）
│   └── ROADMAP.md                唯一阶段顺序图与系统依赖图
├── design/                       总体设计
│   ├── ARCHITECTURE.md
│   ├── API-DOCUMENT.md
│   ├── phase1/PHASE1-01..16-*-DESIGN.md
│   ├── phase2/PHASE2-01..20-*-DESIGN.md
│   └── phase3/PHASE3-01-*-DESIGN.md + PHASE3-02-*-DESIGN.md + PHASE3-03-*-DESIGN.md + QUANT-RESEARCH-SYSTEM-OVERALL-DESIGN.md + BIG-DATA-REALTIME-INTELLIGENCE-DESIGN.md + THIRD-PHASE-STAGE-PLAN-DESIGN.md
├── detailed-design/              详细设计（含 phase1/phase2/phase3）
├── test/                         测试报告（含 phase1/phase2/phase3）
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
```

---

## 三、路线文档（requirements/）

| 文档 | 用途 | 状态 |
|------|------|------|
| [ROADMAP.md](requirements/ROADMAP.md) | 唯一阶段顺序图与系统依赖图（不含进度/设计/排期） | 活跃 |
| [THIRD-PHASE-HANDOFF-2026-12-25.md](requirements/THIRD-PHASE-HANDOFF-2026-12-25.md) | 三期启动交接：验收基线/三期 A-B 边界/工作包/已知坑位/命令 | 历史参考（三期 A 已启动） |

> 设计、进度、验收、长期设计、跨阶段遗留分别在阶段设计/测试与 [ARCHITECTURE.md](design/ARCHITECTURE.md)；前后端协作与交付节奏在 [COLLABORATION-AGREEMENT.md](conventions/COLLABORATION-AGREEMENT.md)。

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
| PHASE2-01 | 交易模拟器 | ✅ 真实行情/限价/部分成交完成（已验收） | [设计](design/phase2/PHASE2-01-TRADE-SIMULATOR-DESIGN.md) |
| PHASE2-02 | 交易记账适配 | ✅ | [设计](design/phase2/PHASE2-02-TRADE-BOOKING-DESIGN.md) |
| PHASE2-03 | 审计规则 | ✅ | [设计](design/phase2/PHASE2-03-AUDIT-RULES-DESIGN.md) |
| PHASE2-04 | 事件化 | ✅ outbox + Kafka + entry 幂等消费（已验收） | [设计](design/phase2/PHASE2-04-EVENTING-DESIGN.md) |
| PHASE2-05 | 行情数据采集 | ✅ 开发/测试项全部完成（标的/日历/日线/复权/分钟/指数/每日调度），已验收 | [设计](design/phase2/PHASE2-05-MARKET-DATA-DESIGN.md) |
| PHASE2-06 | 组合与风控 | ✅ 组合/仓位/限额/止损/告警（已验收） | [设计](design/phase2/PHASE2-06-PORTFOLIO-RISK-DESIGN.md) |
| PHASE2-07 | 区块链存证 | ✅ v1.0 哈希账本 + Merkle 锚定（已验收） | [设计](design/phase2/PHASE2-07-BLOCKCHAIN-DESIGN.md) |
| PHASE2-08 | 信号与策略回测 | ✅ v1.0：3 策略真实行情回测（已验收） | [设计](design/phase2/PHASE2-08-SIGNAL-BACKTEST-DESIGN.md) |
| PHASE2-09 | 模拟盘执行闭环 | ✅ v1.0：策略→风控试算→入账→对账→存证（已验收） | [设计](design/phase2/PHASE2-09-PAPER-EXECUTION-DESIGN.md) |
| PHASE2-10 | 委托管理（订单生命周期） | ✅ v1.0：下单/撤单/按日撮合 + 期间快照版本化（已验收） | [设计](design/phase2/PHASE2-10-ORDER-MANAGEMENT-DESIGN.md) |
| PHASE2-11 | 行情每日采集与 Docker 部署 | ✅ v1.0：行情补到 12-22、collector 容器、7 服务 Docker 化（已验收） | [设计](design/phase2/PHASE2-11-MARKET-DAILY-DOCKER-DESIGN.md) |
| PHASE2-12 | 交易执行语义补全（T+1/部分成交/多账户分账） | ✅ v1.0 已完成（已验收） | [设计](design/phase2/PHASE2-12-TRADE-EXECUTION-SEMANTICS-DESIGN.md) |
| PHASE2-13 | 策略运行结果持久化与查询 API | ✅ v1.0 已完成（已验收） | [设计](design/phase2/PHASE2-13-STRATEGY-RESULT-API-DESIGN.md) |
| PHASE2-14 | 交易操作权限（RBAC）与可观测性 | ✅ v1.0 已完成（已验收） | [设计](design/phase2/PHASE2-14-TRADE-RBAC-OBSERVABILITY-DESIGN.md) |
| PHASE2-15 | task JDBC SSL 连接关闭异常修复 | ✅ v1.0 已修复并复测（已验收） | [设计](design/phase2/PHASE2-15-TASK-JDBC-SSL-FIX-DESIGN.md) |
| PHASE2-16 | SIM-001 多品类持仓样例与 healthcheck 盘前判定 | ✅ v1.0 已完成并验证（已验收） | [设计](design/phase2/PHASE2-16-SIM001-DIVERSIFIED-PORTFOLIO-DESIGN.md) |
| PHASE2-17 | Docker Compose 单项目统一 | ✅ v1.0 已完成并验证（已验收） | [设计](design/phase2/PHASE2-17-COMPOSE-SINGLE-PROJECT-DESIGN.md) |
| PHASE2-18 | 量化研究域：行业分类/指标字典/规则配置 | ✅ v1.0 后端已完成（后端 + 量化研究/决策复盘前端已验收） | [设计](design/phase2/PHASE2-18-QUANT-RESEARCH-DOMAIN-DESIGN.md) |
| PHASE2-19 | 量化决策记录与 T+1 复盘 | ✅ v1.0 已完成并验证（已验收） | [设计](design/phase2/PHASE2-19-QUANT-DECISION-REVIEW-DESIGN.md) |
| PHASE2-20 | 二期验收与收口 | ✅ v1.0 验收通过 | [设计](design/phase2/PHASE2-20-PHASE2-ACCEPTANCE-DESIGN.md) |
| PHASE3-01 | 模拟执行口径统一（三期 A1） | 🧪 测试通过，待用户验收 | [设计](design/phase3/PHASE3-01-SIM-EXECUTION-CONVENTION-DESIGN.md) · [测试报告](test/phase3/PHASE3-01-SIM-EXECUTION-CONVENTION-TEST-REPORT.md) |
| PHASE3-02 | 数据与流批平台底座（三期 B0） | 🧪 实现/独立 review 通过；Spark compose + 79 tests + healthcheck 已补；待用户验收（non-root 等偏差未关） | [设计](design/phase3/PHASE3-02-DATA-STREAM-BATCH-PLATFORM-DESIGN.md) · [测试报告](test/phase3/PHASE3-02-DATA-STREAM-BATCH-PLATFORM-TEST-REPORT.md) |
| PHASE3-03 | 实时账簿风控与交易流水复核（三期 B1） | 🧪 实现/独立 review APPROVE（v1.4 设计；flink 152 / quant 86 tests；LIVE RUNNING；AC PASS9/PARTIAL9/NV4；待用户验收） | [设计](design/phase3/PHASE3-03-REALTIME-LEDGER-RISK-TRADE-REVIEW-DESIGN.md) · [测试报告](test/phase3/PHASE3-03-REALTIME-LEDGER-RISK-TRADE-REVIEW-TEST-REPORT.md) |
| PHASE3-04 | 持仓/关注行情与官方公告事件中心（三期 B2） | 🧪 实现/独立实现 review APPROVE（v1.2；flink 206 / quant 114 / collector 147；B2 LIVE RUNNING；AC PASS3/PARTIAL11/NV1；待用户验收） | [设计](design/phase3/PHASE3-04-WATCHLIST-MARKET-ANNOUNCEMENT-DESIGN.md) · [测试报告](test/phase3/PHASE3-04-WATCHLIST-MARKET-ANNOUNCEMENT-TEST-REPORT.md) |
| PHASE3-05 | 日终规模化底座：全量审计、行情质量/快照、流批对账（三期 B3-lite） | 🧪 实现+迁移+首跑 + 57 Spark tests；独立实现 review APPROVE（blocking 已关闭）；待用户验收 | [设计](design/phase3/PHASE3-05-DAILY-AUDIT-QUALITY-RECONCILE-DESIGN.md) · [测试报告](test/phase3/PHASE3-05-DAILY-AUDIT-QUALITY-RECONCILE-TEST-REPORT.md) |
| PHASE3-06 | 决策闭环 2.0：手工决策与强绑定；含决策说明书/复盘审核（三期 A2） | 🧪 实现+迁移+旧数据只读 smoke；独立实现 review APPROVE（360 fixes）；待用户验收 | [设计](design/phase3/PHASE3-06-DECISION-CLOSURE-2.0-DESIGN.md) · [测试报告](test/phase3/PHASE3-06-DECISION-CLOSURE-2.0-TEST-REPORT.md) |
| PHASE3-07 | 研究数据底座：时点行业、全市场与因子目录（三期 A4/R1） | 🧪 实现 + phase44 迁移 + 首次 DatasetBuild SUCCESS（reuse 成功）；独立实现 review APPROVE（2 blocking 关闭）；待用户验收 | [设计](design/phase3/PHASE3-07-RESEARCH-DATA-FOUNDATION-DESIGN.md) · [测试报告](test/phase3/PHASE3-07-RESEARCH-DATA-FOUNDATION-TEST-REPORT.md) |
| PHASE3-08 | 因子验证、策略回测、全市场批与实验预登记（三期 R2/B3-scale） | 🧪 实现 + phase45 迁移 + 真实 API→Spark→报告 E2E；独立实现 review APPROVE（1 blocking 已修）；待用户验收 | [设计](design/phase3/PHASE3-08-FACTOR-VALIDATION-BACKTEST-EXPERIMENT-DESIGN.md) · [测试报告](test/phase3/PHASE3-08-FACTOR-VALIDATION-BACKTEST-EXPERIMENT-TEST-REPORT.md) |
| PHASE3-09 | 评估标准与评估报告：统一指标、样本口径、EXPLORATORY（三期 R3） | 🧪 实现 + phase46 迁移 + API 负例 smoke；独立实现 review APPROVE（3 blocking 已修）；待用户验收 | [设计](design/phase3/PHASE3-09-EVALUATION-STANDARD-REPORT-DESIGN.md) · [测试报告](test/phase3/PHASE3-09-EVALUATION-STANDARD-REPORT-TEST-REPORT.md) |
| PHASE3-10 | 自动化日跑与全链复现：日跑编排、幂等/重试、run ledger、全链回放（三期 A3） | 🧪 实现 + phase47 迁移 + 真实 BACKFILL 6-stage E2E + NORMAL 11-stage 集成（mock trade/entry）；独立实现 review APPROVE；待用户验收 | [设计](design/phase3/PHASE3-10-AUTOMATED-DAILY-RUN-FULL-CHAIN-REPLAY-DESIGN.md) · [测试报告](test/phase3/PHASE3-10-AUTOMATED-DAILY-RUN-FULL-CHAIN-REPLAY-TEST-REPORT.md) |
| PHASE3-11 | 三期总验收（预审）：全量回归、五条终局判据、证据/缺口收口 | 🚧 预审完成，待用户验收（未签收）；A3 BACKFILL + NORMAL 11-stage 集成（mock）已跑，真实 trade/entry 待补 | [设计](design/phase3/PHASE3-11-THIRD-PHASE-ACCEPTANCE-DESIGN.md) · [预审报告](test/phase3/PHASE3-11-THIRD-PHASE-ACCEPTANCE-TEST-REPORT.md) |
| PHASE3-12 | 交易反馈指标与决策经验闭环 | ✅ 用户 2026-12-30 确认阶段完成（分析底座/只读评价；生产闸门未启用）；未完成项转 PHASE3-13 | [设计](design/phase3/PHASE3-12-TRADING-FEEDBACK-EXPERIENCE-DESIGN.md) · [详细设计](detailed-design/phase3/PHASE3-12-TRADING-FEEDBACK-EXPERIENCE-DETAILED-DESIGN.md) · [测试报告](test/phase3/PHASE3-12-TRADING-FEEDBACK-EXPERIENCE-TEST-REPORT.md) |
| PHASE3-13 | 术语中文化与人类事前决策简报 | 🧪 实现 + 开发自测通过（待用户验收） | [设计](design/phase3/PHASE3-13-HUMAN-DECISION-EVALUATION-DESIGN.md) · [详细设计](detailed-design/phase3/PHASE3-13-HUMAN-DECISION-EVALUATION-DETAILED-DESIGN.md) · [测试报告](test/phase3/PHASE3-13-HUMAN-DECISION-EVALUATION-TEST-REPORT.md) |
| PHASE3-14 | 事中评价：T+1 持仓处置与复盘人类视图 | 🧪 已实现并部署，开发自测通过（待用户验收） | [设计](design/phase3/PHASE3-14-INFLIGHT-HUMAN-VIEW-DESIGN.md) · [详细设计](detailed-design/phase3/PHASE3-14-INFLIGHT-HUMAN-VIEW-DETAILED-DESIGN.md) · [测试报告](test/phase3/PHASE3-14-INFLIGHT-HUMAN-VIEW-TEST-REPORT.md) |
| PHASE3-15 | 事后评价：组合回顾、归因、执行与经验的人类视图 | 🧪 已实现并部署，开发自测通过（待用户验收） | [设计](design/phase3/PHASE3-15-POSTTRADE-HUMAN-VIEW-DESIGN.md) · [详细设计](detailed-design/phase3/PHASE3-15-POSTTRADE-HUMAN-VIEW-DETAILED-DESIGN.md) | · [测试报告](test/phase3/PHASE3-15-POSTTRADE-HUMAN-VIEW-TEST-REPORT.md)
| PHASE3-16 | 反馈经验进入下一轮决策报告与闸门 | 🧪 实现 + 开发自测通过（待用户验收）；validation 门禁保持 INSUFFICIENT，<br>未启用评分/闸门 | [设计](design/phase3/PHASE3-16-FEEDBACK-DECISION-INTEGRATION-DESIGN.md) · [详细设计](detailed-design/phase3/PHASE3-16-FEEDBACK-DECISION-INTEGRATION-DETAILED-DESIGN.md) · [测试报告](test/phase3/PHASE3-16-FEEDBACK-DECISION-INTEGRATION-TEST-REPORT.md) |
| PHASE3-17 | 2026 医药+半导体日线交易模拟（唯一 AI 账户 SIM-QTEST-01；219/219 交易日，2026-01-05～11-30） | ✅ 已完成，待用户验收（逐日 review；EVAL v2 OK 219日、Brinson 新基准 218/219；反馈样本量 ADEQUATE 但方向不支持，未开闸门） | [设计](design/phase3/PHASE3-17-ANNUAL-2026-MED-SEMI-SIMULATION-DESIGN.md) · [详细设计](detailed-design/phase3/PHASE3-17-ANNUAL-2026-MED-SEMI-SIMULATION-DETAILED-DESIGN.md) · [最终验收报告](test/phase3/PHASE3-17-FINAL-ACCEPTANCE-TEST-REPORT.md) |

> 第三期唯一总体设计（跨阶段，非 PHASE 编号）：[第三期 量化研究分析与大数据平台 — 总体设计](design/phase3/QUANT-RESEARCH-SYSTEM-OVERALL-DESIGN.md)（DeepSeek + Kimi 联合设计，v1.5 · 2026-12-26；阶段/FE 已获用户确认）。
>
> 三期 B 大数据与实时智能设计（2026-12-26 用户列为三期第一重点）：[三期 B 大数据与实时智能 — 设计](design/phase3/BIG-DATA-REALTIME-INTELLIGENCE-DESIGN.md)。
>
> 三期阶段步骤与排期（2026-12-26 **用户已确认** **PHASE3-01～11**、20 周基线 = 16 周功能 + 4 周缓冲；v1.2 进入进行中）：[第三期阶段步骤与排期 — 设计文档](design/phase3/THIRD-PHASE-STAGE-PLAN-DESIGN.md)。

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
| PHASE2-04 | 事件化 | [详细设计](detailed-design/phase2/PHASE2-04-EVENTING-DETAILED-DESIGN.md) |
| PHASE2-05 | 行情数据采集 | [详细设计](detailed-design/phase2/PHASE2-05-MARKET-DATA-DETAILED-DESIGN.md) |
| PHASE2-06 | 组合与风控 | [详细设计](detailed-design/phase2/PHASE2-06-PORTFOLIO-RISK-DETAILED-DESIGN.md) |
| PHASE2-07 | 区块链存证 | [详细设计](detailed-design/phase2/PHASE2-07-BLOCKCHAIN-DETAILED-DESIGN.md) |
| PHASE2-08 | 信号与策略回测 | [详细设计](detailed-design/phase2/PHASE2-08-SIGNAL-BACKTEST-DETAILED-DESIGN.md) |
| PHASE2-09 | 模拟盘执行闭环 | [详细设计](detailed-design/phase2/PHASE2-09-PAPER-EXECUTION-DETAILED-DESIGN.md) |
| PHASE2-10 | 委托管理（订单生命周期） | [详细设计](detailed-design/phase2/PHASE2-10-ORDER-MANAGEMENT-DETAILED-DESIGN.md) |
| PHASE2-11 | 行情每日采集与 Docker 部署 | [详细设计](detailed-design/phase2/PHASE2-11-MARKET-DAILY-DOCKER-DETAILED-DESIGN.md) |
| PHASE2-12 | 交易执行语义补全（T+1/部分成交/多账户分账） | [详细设计](detailed-design/phase2/PHASE2-12-TRADE-EXECUTION-SEMANTICS-DETAILED-DESIGN.md) |
| PHASE2-13 | 策略运行结果持久化与查询 API | [详细设计](detailed-design/phase2/PHASE2-13-STRATEGY-RESULT-API-DETAILED-DESIGN.md) |
| PHASE2-14 | 交易操作权限（RBAC）与可观测性 | [详细设计](detailed-design/phase2/PHASE2-14-TRADE-RBAC-OBSERVABILITY-DETAILED-DESIGN.md) |
| PHASE2-15 | task JDBC SSL 连接关闭异常修复 | [详细设计](detailed-design/phase2/PHASE2-15-TASK-JDBC-SSL-FIX-DETAILED-DESIGN.md) |
| PHASE2-16 | SIM-001 多品类持仓样例与 healthcheck 盘前判定 | [详细设计](detailed-design/phase2/PHASE2-16-SIM001-DIVERSIFIED-PORTFOLIO-DETAILED-DESIGN.md) |
| PHASE2-17 | Docker Compose 单项目统一 | [详细设计](detailed-design/phase2/PHASE2-17-COMPOSE-SINGLE-PROJECT-DETAILED-DESIGN.md) |
| PHASE2-18 | 量化研究域：行业分类/指标字典/规则配置 | [详细设计](detailed-design/phase2/PHASE2-18-QUANT-RESEARCH-DOMAIN-DETAILED-DESIGN.md) |
| PHASE2-19 | 量化决策记录与 T+1 复盘 | [详细设计](detailed-design/phase2/PHASE2-19-QUANT-DECISION-REVIEW-DETAILED-DESIGN.md) |
| PHASE2-20 | 二期验收与收口 | [详细设计](detailed-design/phase2/PHASE2-20-PHASE2-ACCEPTANCE-DETAILED-DESIGN.md) |
| PHASE3-01 | 模拟执行口径统一（三期 A1） | [详细设计](detailed-design/phase3/PHASE3-01-SIM-EXECUTION-CONVENTION-DETAILED-DESIGN.md) |
| PHASE3-02 | 数据与流批平台底座（三期 B0） | [详细设计](detailed-design/phase3/PHASE3-02-DATA-STREAM-BATCH-PLATFORM-DETAILED-DESIGN.md) |
| PHASE3-03 | 实时账簿风控与交易流水复核（三期 B1） | [详细设计](detailed-design/phase3/PHASE3-03-REALTIME-LEDGER-RISK-TRADE-REVIEW-DETAILED-DESIGN.md) |
| PHASE3-04 | 持仓/关注行情与官方公告事件中心（三期 B2） | [详细设计](detailed-design/phase3/PHASE3-04-WATCHLIST-MARKET-ANNOUNCEMENT-DETAILED-DESIGN.md) |
| PHASE3-05 | 日终规模化底座：全量审计、行情质量/快照、流批对账（三期 B3-lite） | [详细设计](detailed-design/phase3/PHASE3-05-DAILY-AUDIT-QUALITY-RECONCILE-DETAILED-DESIGN.md) |
| PHASE3-06 | 决策闭环 2.0：手工决策与强绑定；含决策说明书/复盘审核（三期 A2） | [详细设计](detailed-design/phase3/PHASE3-06-DECISION-CLOSURE-2.0-DETAILED-DESIGN.md) |
| PHASE3-07 | 研究数据底座：时点行业、全市场与因子目录（三期 A4/R1） | [详细设计](detailed-design/phase3/PHASE3-07-RESEARCH-DATA-FOUNDATION-DETAILED-DESIGN.md) |
| PHASE3-08 | 因子验证、策略回测、全市场批与实验预登记（三期 R2/B3-scale） | [详细设计](detailed-design/phase3/PHASE3-08-FACTOR-VALIDATION-BACKTEST-EXPERIMENT-DETAILED-DESIGN.md) |
| PHASE3-09 | 评估标准与评估报告：统一指标、样本口径、EXPLORATORY（三期 R3） | [详细设计](detailed-design/phase3/PHASE3-09-EVALUATION-STANDARD-REPORT-DETAILED-DESIGN.md) |
| PHASE3-10 | 自动化日跑与全链复现：日跑编排、幂等/重试、run ledger、全链回放（三期 A3） | [详细设计](detailed-design/phase3/PHASE3-10-AUTOMATED-DAILY-RUN-FULL-CHAIN-REPLAY-DETAILED-DESIGN.md) |
| PHASE3-11 | 三期总验收：方案/详细步骤/证据矩阵 | [详细设计](detailed-design/phase3/PHASE3-11-THIRD-PHASE-ACCEPTANCE-DETAILED-DESIGN.md) |
| PHASE3-12 | 交易反馈指标与决策经验闭环 | [详细设计](detailed-design/phase3/PHASE3-12-TRADING-FEEDBACK-EXPERIENCE-DETAILED-DESIGN.md) |
| PHASE3-13 | 术语中文化与事前决策简报 | [详细设计](detailed-design/phase3/PHASE3-13-HUMAN-DECISION-EVALUATION-DETAILED-DESIGN.md) |
| PHASE3-14 | 事中评价（T+1 持仓处置与复盘） | [详细设计](detailed-design/phase3/PHASE3-14-INFLIGHT-HUMAN-VIEW-DETAILED-DESIGN.md) |
| PHASE3-15 | 事后评价（组合/归因/执行/经验） | [详细设计](detailed-design/phase3/PHASE3-15-POSTTRADE-HUMAN-VIEW-DETAILED-DESIGN.md) | · [测试报告](test/phase3/PHASE3-15-POSTTRADE-HUMAN-VIEW-TEST-REPORT.md)
| PHASE3-16 | 反馈经验进入下一轮决策报告与闸门 | [详细设计](detailed-design/phase3/PHASE3-16-FEEDBACK-DECISION-INTEGRATION-DETAILED-DESIGN.md) |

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
| PHASE2-04 | 事件化 | [测试报告](test/phase2/PHASE2-04-EVENTING-TEST-REPORT.md) |
| PHASE2-05 | 行情数据采集 | [测试报告](test/phase2/PHASE2-05-MARKET-DATA-TEST-REPORT.md)（已验收） |
| PHASE2-06 | 组合与风控 | [测试报告](test/phase2/PHASE2-06-PORTFOLIO-RISK-TEST-REPORT.md)（已验收） |
| PHASE2-07 | 区块链存证 | [测试报告](test/phase2/PHASE2-07-BLOCKCHAIN-TEST-REPORT.md)（已验收） |
| PHASE2-08 | 信号与策略回测 | [测试报告](test/phase2/PHASE2-08-SIGNAL-BACKTEST-TEST-REPORT.md)（已验收） |
| PHASE2-09 | 模拟盘执行闭环 | [测试报告](test/phase2/PHASE2-09-PAPER-EXECUTION-TEST-REPORT.md)（已验收） |
| PHASE2-10 | 委托管理（订单生命周期） | [测试报告](test/phase2/PHASE2-10-ORDER-MANAGEMENT-TEST-REPORT.md)（已验收） |
| PHASE2-11 | 行情每日采集与 Docker 部署 | [测试报告](test/phase2/PHASE2-11-MARKET-DAILY-DOCKER-TEST-REPORT.md)（已验收） |
| PHASE2-12 | 交易执行语义补全（T+1/部分成交/多账户分账） | [测试报告](test/phase2/PHASE2-12-TRADE-EXECUTION-SEMANTICS-TEST-REPORT.md)（已验收） |
| PHASE2-13 | 策略运行结果持久化与查询 API | [测试报告](test/phase2/PHASE2-13-STRATEGY-RESULT-API-TEST-REPORT.md)（已验收） |
| PHASE2-14 | 交易操作权限（RBAC）与可观测性 | [测试报告](test/phase2/PHASE2-14-TRADE-RBAC-OBSERVABILITY-TEST-REPORT.md)（已验收） |
| PHASE2-15 | task JDBC SSL 连接关闭异常修复 | [测试报告](test/phase2/PHASE2-15-TASK-JDBC-SSL-FIX-TEST-REPORT.md)（已验收） |
| PHASE2-16 | SIM-001 多品类持仓样例与 healthcheck 盘前判定 | [测试报告](test/phase2/PHASE2-16-SIM001-DIVERSIFIED-PORTFOLIO-TEST-REPORT.md)（已验收） |
| PHASE2-17 | Docker Compose 单项目统一 | [测试报告](test/phase2/PHASE2-17-COMPOSE-SINGLE-PROJECT-TEST-REPORT.md)（已验收） |
| PHASE2-18 | 量化研究域：行业分类/指标字典/规则配置 | [测试报告](test/phase2/PHASE2-18-QUANT-RESEARCH-DOMAIN-TEST-REPORT.md)（已验收） |
| PHASE2-19 | 量化决策记录与 T+1 复盘 | [测试报告](test/phase2/PHASE2-19-QUANT-DECISION-REVIEW-TEST-REPORT.md)（已验收） |
| PHASE2-20 | 二期验收与收口 | [测试报告](test/phase2/PHASE2-20-PHASE2-ACCEPTANCE-TEST-REPORT.md)（✅ 验收通过） |
| PHASE3-01 | 模拟执行口径统一 | [测试报告](test/phase3/PHASE3-01-SIM-EXECUTION-CONVENTION-TEST-REPORT.md)（🧪 测试通过，待用户验收） |
| PHASE3-02 | 数据与流批平台底座（B0） | [测试报告](test/phase3/PHASE3-02-DATA-STREAM-BATCH-PLATFORM-TEST-REPORT.md)（🧪 测试通过；待用户验收） |
| PHASE3-03 | 实时账簿风控与交易流水复核（B1） | [测试报告](test/phase3/PHASE3-03-REALTIME-LEDGER-RISK-TRADE-REVIEW-TEST-REPORT.md)（🧪 实现/独立 review APPROVE；待用户验收） |
| PHASE3-04 | 持仓/关注行情与官方公告事件中心（B2） | [测试报告](test/phase3/PHASE3-04-WATCHLIST-MARKET-ANNOUNCEMENT-TEST-REPORT.md)（🧪 实现/独立实现 review APPROVE；待用户验收） |
| PHASE3-05 | 日终规模化底座（B3-lite） | [测试报告](test/phase3/PHASE3-05-DAILY-AUDIT-QUALITY-RECONCILE-TEST-REPORT.md)（🧪 实现/迁移/首跑+集成测试；review APPROVE；待用户验收） |
| PHASE3-06 | 决策闭环 2.0（A2） | [测试报告](test/phase3/PHASE3-06-DECISION-CLOSURE-2.0-TEST-REPORT.md)（🧪 实现/迁移/只读 smoke；review APPROVE） |
| PHASE3-07 | 研究数据底座（A4/R1） | [测试报告](test/phase3/PHASE3-07-RESEARCH-DATA-FOUNDATION-TEST-REPORT.md)（🧪 实现/迁移/首次 DatasetBuild；review APPROVE） |
| PHASE3-08 | 因子验证、策略回测、全市场批与实验预登记（R2/B3-scale） | [测试报告](test/phase3/PHASE3-08-FACTOR-VALIDATION-BACKTEST-EXPERIMENT-TEST-REPORT.md)（🧪 实现/迁移/真实 E2E；review APPROVE） |
| PHASE3-09 | 评估标准与评估报告（R3） | [测试报告](test/phase3/PHASE3-09-EVALUATION-STANDARD-REPORT-TEST-REPORT.md)（🧪 实现/迁移/API 负例 smoke；review APPROVE） |
| PHASE3-10 | 自动化日跑与全链复现（A3） | [测试报告](test/phase3/PHASE3-10-AUTOMATED-DAILY-RUN-FULL-CHAIN-REPLAY-TEST-REPORT.md)（🧪 实现/迁移/BACKFILL 6-stage E2E；review APPROVE） |
| PHASE3-11 | 三期总验收（预审） | [预审报告](test/phase3/PHASE3-11-THIRD-PHASE-ACCEPTANCE-TEST-REPORT.md)（🚧 预审完成，待用户验收；未签收） |
| PHASE3-17 | HFQ 指标与 SW21-SEMI 数据底座 | [测试报告](test/phase3/PHASE3-17-HFQ-METRIC-BASELINE-TEST-REPORT.md)（🧪 数据底座测试通过；待用户验收） |
| PHASE3-17 | 日线退出引擎与 DAILY_BF 受控回补 | [测试报告](test/phase3/PHASE3-17-DAILY-EXIT-TEST-REPORT.md)（🧪 引擎/服务/预检/可逆真实记账 IT；241日回补未开始） |
| PHASE3-17 | 历史废例：原首日试跑（SIM-QTEST-03，已清理，不得引用） | [测试报告](test/phase3/PHASE3-17-ANNUAL-LOOP-DAY1-TEST-REPORT.md)（❌ 已失效：HFQ 执行价/SELL 漏单；账户及数据已清理） |
| PHASE3-17 | 历史废例：价格口径与 SELL 漏单纠偏（SIM-QTEST-04 五日，已清理） | [测试报告](test/phase3/PHASE3-17-PRICE-BASIS-CORRECTION-TEST-REPORT.md)（❌ 已失效：04 未经许可账户已清理；纠偏代码保留） |
| PHASE3-17 | 历史废例：HFQ 缺失 bar 修正与 SIM-QTEST-04 试跑 | [测试报告](test/phase3/PHASE3-17-HFQ-MISSING-BAR-CORRECTION-TEST-REPORT.md)（❌ 04 账户已清理；HFQ 缺失 bar 修正仍有效） |
| PHASE3-17 | 年度回补逐日 review 自动补录（SIM-QTEST-01，1-05～1-09） | [测试报告](test/phase3/PHASE3-17-ANNUAL-REVIEW-STEP-TEST-REPORT.md)（🧪 6条补录、4条未就绪；旧38条未动） |
| PHASE3-17 | 全年反馈与评价验证（SIM-QTEST-01，219日）：feedback 5D/20D重建、因子再验证、eval v2/Brinson/TCA/human post | [测试报告](test/phase3/PHASE3-17-FEEDBACK-AND-EVALUATION-TEST-REPORT.md)（初查记录；最终评价修复与验收见最终验收报告） |
| PHASE3-17 | 评价修复追补：EVAL_STD_V2停牌延续、Brinson新医药/半导体基准、TCA换手、human | [测试报告](test/phase3/PHASE3-17-EVALUATION-REPAIR-TEST-REPORT.md)（✅ EVAL OK 219日；Brinson新基准218日、仅首日skip；TCA换手5.98） |
| PHASE3-17 | 最终验收（唯一 AI 账户 SIM-QTEST-01，219/219 日，2026-01-05～11-30） | [最终验收报告](test/phase3/PHASE3-17-FINAL-ACCEPTANCE-TEST-REPORT.md)（✅ 已完成，待用户验收；EVAL v2 OK 219日、Brinson 218/219、反馈方向不支持、未开闸门） |
| PHASE3-17 | 审计与数据缺口只读复核（截至2026-12-30）：自动规则审计/大数据平台/公司行动 | [只读复核报告](test/phase3/PHASE3-17-AUDIT-AND-DATA-GAP-REVIEW-TEST-REPORT.md)（无完整年度审计；7条现行OPEN；数据集到12-29；年度持仓期10个EX_RIGHTS未入账） |
| PHASE3-17 | 审计修复与残留清理（2026-12-30）：冲销1.2M测试凭证、CASH_MISMATCH按账户修复、清理6,020条旧流/429条ops log、审计OPEN=0、12-30数据集补建 | [审计修复测试报告](test/phase3/PHASE3-17-AUDIT-REPAIR-TEST-REPORT.md)（OPEN=0；chain valid；DSV-20261230-0001 PASS；公司行动/年度完整审计仍缺） |
| PHASE3-18 | 第二轮 IT服务数据准备：全年1min/5min可得性与无前视执行口径 | [测试报告](test/phase3/PHASE3-18-IT-SERVICE-MINUTE-FEASIBILITY-TEST-REPORT.md)（🧪 现有DB全年仅日线；baostock可补5min但不能1min；未交易/未改账） |
| PHASE3-18 | 第二轮IT服务行业名录/候选股票池（801103；eligible108 / excluded15） | [数据准备报告](test/phase3/PHASE3-18-IT-SERVICES-UNIVERSE-DATA-PREP-TEST-REPORT.md)（🧪 PUBLIC_POC快照 IND-SW2021-20261229-da8ab1b1；节点/成员master已写；未挂规则） |
| PHASE3-18 | 第二轮IT服务实时数据准备：Baostock 2026全年5min不复权回补（123只，1,416,384行，29,508股票日） | [回补QA报告](test/phase3/PHASE3-18-BAOSTOCK-5MIN-BACKFILL-TEST-REPORT.md)（🧪 240/239/235日覆盖；115只240日；无半天/重复/补0；daily聚合约99.4%三项一致；旧000938 Sina数据已备份并被Baostock统一替换） |
| PHASE3-18 | 第二轮IT服务HFQ指标与评分规则：108只，2025-2026共483日指标；QR-IT-SERV-SCORE-V1-HFQ；241日Top10 | [HFQ规则/信号测试报告](test/phase3/PHASE3-18-IT-SERVICE-HFQ-RULE-SIGNAL-TEST-REPORT.md)（🧪 新建SCORE规则top10；2026每日10只全有；缺52值不补造；旧值hash不变；未下单） |
| PHASE3-18 | 第二轮IT服务交易loop（SIM-QTEST-03，10万元，每只100股/最多10只/1000股；首日2026-01-05） | [执行设计](design/phase3/PHASE3-18-IT-SERVICES-SECOND-ROUND-EXECUTION-DESIGN.md) · [首日测试报告](test/phase3/PHASE3-18-IT-SERVICE-ANNUAL-LOOP-DAY1-TEST-REPORT.md)（🧪 只跑1/240日：10 BUY×100股=1000股、无SELL；reconcile0；review未就绪；chain/audit/health通过；5min已采集但首版仍日线） |
| PHASE3-18 | 第二轮IT服务首周交易（SIM-QTEST-03，2026-01-05～01-09，5/240日）：daily-exit guard允许03、1-06幂等补完 | [首周测试报告](test/phase3/PHASE3-18-IT-SERVICE-ANNUAL-LOOP-WEEK1-TEST-REPORT.md)（🧪 45 BUY/35 SELL成交、80凭证POSTED、7 EXPIRED涨跌停、3 review闭环；首周末权益101,669.24；chain valid 22/audit0/health pass；5min首版未用） |
| PHASE3-18 | 第二轮 IT服务 2026 全年最终验收（SIM-QTEST-03，240/240日，2026-01-05～12-29） | [最终验收报告](test/phase3/PHASE3-18-FINAL-ACCEPTANCE-TEST-REPORT.md)（✅ 交易完成，待用户验收；EVAL v2 OK 240日 TWR −43.75%、maxDD 49.28%；review 238/238 CLOSED；3 CONFIRMED未闭合；feedback 5D/20D重建；5min未用于执行、旧仓三日卖出超1000口径与审计瞬态披露） |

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
| [FE-5 决策与执行闭环总体设计](frontend/design/FE-5-QUANT-EXECUTION-LOOP-DESIGN.md) | 决策执行、反馈评价与 PHASE3-13～16 事前/事中/事后人类阅读路径 |
| [FE-5 决策与执行闭环详细设计](frontend/detailed-design/FE-5-QUANT-EXECUTION-LOOP-DETAILED-DESIGN.md) | 委托、Decision 360、Human API、分页处置、四问抽屉与反馈快照适配 |
| [FE-5 决策执行与人类评价测试报告](frontend/test/FE-5-QUANT-EXECUTION-LOOP-TEST-REPORT.md) | A1、Decision 360、反馈评价、事前/事中/事后真实验收及后续写闭环需求 |
| [FE-6 实时风险与运营中心总体设计](frontend/design/FE-6-REALTIME-RISK-OPERATIONS-DESIGN.md) | 今日决策台、账簿/交易复核、行情/公告事件、风险处置与运营追溯 |
| [FE-6 实时风险与运营中心详细设计](frontend/detailed-design/FE-6-REALTIME-RISK-OPERATIONS-DETAILED-DESIGN.md) | 今日卡片、轮询/时效、处置状态、公告复核与测试设计 |
| [FE-6 B0 数据底座只读切片测试报告](frontend/test/FE-6-REALTIME-RISK-OPERATIONS-TEST-REPORT.md) | LIVE/DLQ/快照/质量/pipeline attempts 的真实验收、全量回归与健康证据 |
| [FE-7 研究与实验工作台总体设计](frontend/design/FE-7-RESEARCH-EXPERIMENT-WORKBENCH-DESIGN.md) | 数据快照、因子/回测、实验预登记、评估报告与多根树 |
| [FE-7 研究与实验工作台详细设计](frontend/detailed-design/FE-7-RESEARCH-EXPERIMENT-WORKBENCH-DETAILED-DESIGN.md) | 研究向导、样本纪律、证据链、递归树与测试设计 |
| [FE-7 指标、规则与行业只读切片测试报告](frontend/test/FE-7-RESEARCH-EXPERIMENT-WORKBENCH-TEST-REPORT.md) | 参数草稿、指标弹窗、独立命中审查、运行任务、多根树及实例/命中/多规则契约 |
| [NOVA 前端系统优化升级方案（用户参考）](frontend/NOVA 前端系统优化升级方案.md) | V1.0，仅作视觉与空间引擎参考，非批准实施方案 |
| [NOVA 前端系统优化升级方案 V1.1 图文版（用户参考）](frontend/NOVA_前端系统优化升级方案_V1.1_图文版.docx) | 图文概念与主题参考，非批准实施方案 |
| [NOVA 独立前端原型开发交接与新对话提示](frontend/NOVA-PROTOTYPE-HANDOFF-2026-12-26.md) | frontend-nova 独立目录、运行拓扑、首批范围、真实接口、验收与协作边界 |

> 前端工程进度以 `frontend/README.md` 为准。

---

## 九、生命周期与清理记录

| 文档 | 处理 | 说明 |
|------|------|------|
| V3-BLOCKCHAIN-QUANT-ROADMAP.md | **已删除**（2026-12-08） | 历史排期，已不再维护 |
| file/目录约定.md | **已删除**（2026-12-08） | 内容合并到 conventions/目录约定.md |
| PHASE1-01–19 三件套 | 保留 | 历史交付资产，四类结构中的设计/详设/测试 |
| KIMI-HANDOFF-2026-12-08.md | **已删除**（2026-12-10） | FE-0–FE-2 内容已由前端工程文档和 sessions 承接 |
| BACKEND-TO-FRONTEND-HANDOFF-2026-12-10.md | **已删除**（2026-12-10） | 新增接口与限制已迁入 FE-2 报表运行三件套 |
| QUANT-TRADING-ROADMAP.md | **已删除**（2026-12-15） | 阶段顺序/依赖并入 ROADMAP；设计内容并入 ARCHITECTURE |
| PENDING-WORK-CHECKLIST.md | **已删除**（2026-12-15） | 有效遗留并入 ARCHITECTURE §6.5；已完成项清理 |
| ACCOUNTING-READINESS.md | **已删除**（2026-12-15） | 一期验收完成，状态不再单独维护 |
| V3-BLOCKCHAIN-QUANT-REQUIREMENTS.md | **已删除**（2026-12-15） | 链/量化长期设计并入 ARCHITECTURE §6.2.3/§6.2.4 |
| VISUALIZATION-REQUIREMENTS.md | **已删除**（2026-12-15） | 前端页面已交付，内容由 frontend 三件套承接 |
| FRONTEND-KICKOFF.md | **已删除**（2026-12-15） | FE-0–FE-4 已完成，缺口表失效 |
| DELIVERY-GATES.md | **已删除**（2026-12-15） | 协作/交付节奏并入 COLLABORATION-AGREEMENT |
| docs/sessions/ | **已删除**（2026-12-22） | 初始交接会话已被前端三件套、测试报告和协作信箱承接，不再保留 |

---

## 十、当前进度

| 模块 | 状态 |
|------|------|
| 账簿核心（记账/结账/报表） | ✅ 可用；报表支持未结账回退 |
| 交易域 | ⚠️ 二期部分：模拟器（含真实行情/限价/部分成交）/记账/审计/事件化/组合与风控/区块链存证 v1.0/信号与策略回测 v1.0/模拟盘执行闭环 v1.0/委托管理 v1.0 完成；行情日历/标的/日线/复权/分钟/指数真实入库（补到 2026-12-22）；每日采集容器 + 7 服务 Docker 部署完成；FISCO BCOS 接入留后续 |
| 审计 | ✅ 留痕 + 追溯 + 8 条规则 + 统计看板 |
| 权限 | ✅ RBAC 后端（角色/权限/用户角色/me） |
| 前端 | 一期完成；二期交易域功能已接入，43 项单测与 8 条 E2E 通过；task SSL 已修复；healthcheck 盘前判定已修正（PHASE2-16），当前全绿 |
| 三期 A / 三期 B | 阶段计划已确认（PHASE3-01～11，20 周基线 16+4）；PHASE3-01 实现/测试通过、待用户验收；PHASE3-02 B0 实现/独立 review 通过，Spark compose/79 tests/healthcheck 已补，偏差（non-root 等）未关、待用户验收；FE-5/6/7 文档已重排 |
| 文档治理 | ✅ 单一路线图 + 设计/测试承载 + 约定 + doc-lint + pre-commit；新增非设计/测试文档需用户确认 |

---

## 十一、文档校验

| 规则 | 位置 |
|------|------|
| 文档类型、头部、生命周期 | [conventions/DOCUMENTATION-STANDARDS.md](conventions/DOCUMENTATION-STANDARDS.md) |
| 目录与 SQL 顺序 | [conventions/目录约定.md](conventions/目录约定.md) |
| 编号：一期 PHASE1-{NN}、二期 PHASE2-{NN}、三期 PHASE3-{NN} | [conventions/NAMING-CONVENTIONS.md](conventions/NAMING-CONVENTIONS.md) |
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
| v3.3 | 2026-12-14 | 交易数据采集与 API UI 入口登记 |
| v4.0 | 2026-12-15 | 文档收敛：唯一 ROADMAP 图；删除平行路线/待办/就绪/闸门/交接文档；新增文档审批规则 |
| v4.1 | 2026-12-15 | 登记 PHASE2-05 日线/复权/质量规则进展与测试报告 |
| v4.2 | 2026-12-15 | 登记 PHASE2-05 分钟线/指数/每日调度完成、接口 OpenAPI 说明 |
| v4.3 | 2026-12-15 | 新增 PHASE2-04 事件化三件套并登记；PHASE2-05 状态更新为待验收 |
| v4.4 | 2026-12-15 | PHASE2-01 真实行情/限价/部分成交完成，状态更新为待验收；三件套版本更新 |
| v4.5 | 2026-12-16 | 新增 PHASE2-06 组合与风控三件套并登记；状态更新为待验收 |
| v4.6 | 2026-12-22 | 新增 PHASE2-07 区块链存证三件套并登记；状态更新为待验收 |
| v4.7 | 2026-12-22 | PHASE2-07 设计 v1.1：概念说明（本地哈希账本/原文核对/全量校验与 Merkle 证明）、数据模型说明、国内联盟链选型论证；凭证哈希不含 status 并重建基线 |
| v4.8 | 2026-12-22 | 新增 PHASE2-08 信号与策略回测三件套并登记；状态更新为待验收 |
| v4.9 | 2026-12-22 | 新增 PHASE2-09 模拟盘执行闭环三件套并登记；状态更新为待验收 |
| v4.10 | 2026-12-22 | 新增 PHASE2-10 委托管理三件套并登记；状态更新为待验收 |
| v4.11 | 2026-12-22 | 新增 PHASE2-11 行情每日采集与 Docker 部署设计/测试报告并登记 |
| v4.12 | 2026-12-22 | PHASE2-11 v1.1：部署规范化补充（healthcheck、AGENTS 运维约束、Nacos 403 修复） |
| v4.13 | 2026-12-22 | PHASE2-12 交易执行语义补全设计三件套（设计完成，待开发） |
| v4.14 | 2026-12-22 | PHASE2-12 已实现并测试通过（T+1、部分成交/改单、多账户分账）；测试报告补实测 |
| v4.15 | 2026-12-22 | PHASE2-13 策略运行结果持久化与查询 API（7 run：6 回测 + 1 PAPER）完成 |
| v4.16 | 2026-12-22 | PHASE2-14 交易操作 RBAC + 可观测性（trade_ops_log、ops API）完成 |
| v3.3 | 2026-12-08 | 登记前后端协作约定及异步信箱、文件锁握手协议 |
| v3.4 | 2026-12-10 | 新增 FE-2 报表运行三件套；清理已完成的前后交接文档 |
| v3.5 | 2026-12-10 | 后端修复后 FE-2 类型生成与完整只读验收通过 |
| v3.6 | 2026-12-13 | 登记 FE-1/FE-4 三件套；一期前端全部验收完成 |
| v4.17 | 2026-12-22 | 二期交易前端进展；删除失效初始会话存档及索引 |
| v4.19 | 2026-12-23 | task SSL 修复复核通过；记录健康检查行情盘前时间窗口问题 |
| v4.18 | 2026-12-22 | PHASE2-15 task JDBC SSL 连接关闭异常修复（useSSL=false）；健康检查恢复全绿 |
| v4.20 | 2026-12-23 | PHASE2-16 SIM-001 多品类样例持仓（8 只）+ trade_instrument 补 6 只 + healthcheck 17:35 采集前判定修正 |
| v4.21 | 2026-12-23 | PHASE2-17 Docker Compose 单项目统一（根 compose include infra，hakira-cloud-project 13 容器） |
| v4.22 | 2026-12-23 | PHASE2-18 量化研究域：申万2021医药二级 79 股、9 指标、TRIGGER/SCORE 规则、/quant/** 12 接口、quant 服务（14 容器） |
| v4.23 | 2026-12-23 | PHASE2-19 量化决策记录与 T+1 复盘设计三件套（设计完成，待开发） |
| v4.24 | 2026-12-23 | PHASE2-19 已实现并测试：决策卡/confirm/preview/review/stats，真实 T+1 联调净 +74.30 元 |
| v4.25 | 2026-12-24 | PHASE2-20 二期验收与收口：PHASE2-01–19 全部已验收，二期 v1.0 完成；新增验收三件套与三期候选 |
| v4.26 | 2026-12-25 | 新增三期启动交接文档（先读；三期 A/B 建议与工作包/坑位） |
| v4.27 | 2026-12-25 | 三期立项：PHASE3-01 模拟执行口径统一设计/详细设计；新增 phase3 目录、编号与 FE-5 |
| v4.28 | 2026-12-25 | 登记 FE-5 三期 A 量化执行闭环总体设计与详细设计；实现和测试报告后置 |
| v4.29 | 2026-12-25 | 与 Kimi 联合设计并落盘《三期 A 量化研究分析系统总体设计》（非 PHASE 编号）；阶段/FE 建议待确认；doc-lint FE 变量修复 + FE-5 两件套入提交 |
| v4.30 | 2026-12-26 | 用户将大数据与实时智能列为三期第一重点：新增《三期 B 大数据与实时智能 — 设计》与总体设计 v1.1（产品目标、阶段/FE 重排）；ROADMAP/ARCHITECTURE 同步 |
| v4.31 | 2026-12-26 | 三期编号 3-01～11 与阶段步骤/16 周排期草案；把 B 专文改称「设计」并归为总体设计子域（非第二份总体设计）；待用户确认 |
| v4.32 | 2026-12-26 | 按 Kimi review 修正：A2 提前为 3-06、B3 缩为 3-05（B3-lite）、全市场批移入 3-08；20 周基线（16 功能 + 4 缓冲） |
| v4.33 | 2026-12-26 | 用户确认阶段计划/20 周基线/FE 重排/数据源官方公告+公开 POC（暂不付费）；开始 W1（PHASE3-01 实现、PHASE3-02 设计/开发） |
| v4.34 | 2026-12-26 | 登记 FE-6/FE-7 设计与详细设计；FE-5 收缩为 PHASE3-01/06 决策与执行闭环 |
| v4.35 | 2026-12-26 | 登记 PHASE3-02 B0 总体设计/详细设计 v1.1（设计评审中）；阶段计划已确认、W1 开发开始 |
| v4.36 | 2026-12-26 | PHASE3-01 实现/测试/独立 review 通过、待用户验收；B0 v1.2 评审通过并实现中；FE-5/6/7 重排；API v3.36/typegen |
| v4.37 | 2026-12-26 | PHASE3-02 B0 实现/独立 review APPROVE、测试报告；API v3.37 十个只读接口；17 容器/phase40 登记；未验项（Spark Docker 镜像、部分 AC）显式记录 |
| v4.38 | 2026-12-26 | B0 补验：Spark compose/JDK17/daily-close 实测；79 tests；healthcheck 补强；reconcile PENDING；--runId 清理；待用户验收 |
| v4.39 | 2026-12-26 | 全量 E2E 12/12；B0 AC 矩阵与 Lead 补验（AC-10/18/19 新增通过，PASS 11/PARTIAL9/NV1）；Flink jar 挂载修复；登记 PHASE3-03 B1 设计与详设 v1.0 |
| v4.40 | 2026-12-26 | PHASE3-03 B1 设计经两轮评审（v1.1 修 5 blocking、v1.2 修 N1/N2）**APPROVE**；3 项非阻断待实现前修；实现仍待用户门禁 |
| v4.41 | 2026-12-26 | B1 设计 v1.3：3 项非阻断（拓扑门分支/origin 残留/重复键 LIVE 可见性）已修；实现仍待用户门禁 |
| v4.42 | 2026-12-26 | 量化研究子菜单改造；登记用户提供的 NOVA 参考资料（非批准实施方案） |
| v4.43 | 2026-12-26 | 新增 NOVA 独立前端原型交接文档与新对话提示（frontend-nova 并行验证，非生产迁移） |
| v4.44 | 2026-12-26 | FE-6 B0 数据底座只读切片及测试报告；Decision 360 解释与复盘审核方案 |
| v4.45 | 2026-12-26 | PHASE3-03 B1 实现：7 表/12 规则/quant API/Flink 作业/ops；两轮实现 review（3 blocking → APPROVE）；设计 v1.4；B1 测试报告 |
| v4.46 | 2026-12-27 | B1 AC 证据 PASS9/PARTIAL9/NV4；PHASE3-04 B2 设计 v1.1 评审 APPROVE（5 blocking→关闭） |
| v4.47 | 2026-12-27 | PHASE3-04 B2 实现（7 表/6 规则/quant/Flink/collector）、部署 smoke、实现 review 4 blocking→APPROVE；B2 测试报告 |
| v4.48 | 2026-12-27 | B2 AC 矩阵 3 PASS/11 PARTIAL/1 NV；PHASE3-05 B3-lite 设计 v1.1、PHASE3-06 A2 设计 v1.2 评审通过 |
| v4.49 | 2026-12-27 | PHASE3-05 B3-lite、PHASE3-06 A2 实现/迁移/首跑；B3/A2 测试报告；登记 PHASE3-07 设计 v1.0 |
| v4.50 | 2026-12-27 | B3 57 tests（含 17 集成）→ review APPROVE；A2 360 修复 → review APPROVE；PHASE3-07 设计 v1.2 评审通过 |
| v4.51 | 2026-12-27 | PHASE3-07 实现/phase44 迁移/首次 DatasetBuild 1,236,166 行 SUCCESS；登记 PHASE3-08 设计 v1.0 |
| v4.52 | 2026-12-27 | PHASE3-07 实现 review APPROVE（Universe 2 blocking 关闭）；quant 191 tests；PHASE3-08 设计 v1.1 |
| v4.53 | 2026-12-27 | PHASE3-08 设计 v1.3 评审通过（v1.0→v1.3 共 6 轮 blocking 收口） |
| v4.54 | 2026-12-27 | PHASE3-08 R2 实现/phase45 迁移/真实 API→Spark→报告 E2E；测试报告 v1.0 |
| v4.55 | 2026-12-27 | PHASE3-08 实现 review APPROVE（同 metricCode 多版本 key blocking 已修）；quant 239 / spark 167 |
| v4.56 | 2026-12-27 | PHASE3-09 设计 v1.1 评审通过；API-DOCUMENT v3.39 追补 PHASE3-04～08 接口 |
| v4.57 | 2026-12-27 | PHASE3-10 设计 v1.2 评审通过（phase47） |
| v4.58 | 2026-12-27 | PHASE3-09 实现 review APPROVE（3 blocking 已修）；quant 282 tests；phase46 已落 dev |
| v4.59 | 2026-12-27 | PHASE3-10 A3 实现/phase47 迁移/只读 API smoke；quant 302、spark 182 tests |
| v4.60 | 2026-12-27 | PHASE3-10 A3 实现 review APPROVE（3 blocking 修复：PAUSED/tx/deadline）；quant 311 tests |
| v4.61 | 2026-12-27 | 登记 PHASE3-11 总验收预审三件套（待用户验收）；A3 真实 BACKFILL E2E；API-DOCUMENT v3.40 |
| v4.62 | 2026-12-27 | A3 NORMAL 11-stage 集成测试通过（固定 Clock、mock trade/entry）；quant 312 tests；验收报告 v0.2 |
| v4.63 | 2026-12-27 | 全量 ci-local --with-write 通过（WRITE SMOKE PASSED）；验收预审报告 v0.3 |
| v4.64 | 2026-12-28 | 接受 Decision 360 草稿并完成接管复核；登记 FE-5 A1 与 Decision 360 只读切片测试报告 |
| v4.65 | 2026-12-29 | 登记 FE-7 指标、规则与行业只读切片测试报告；FE-5 增加真实 RULE 快照、评分贡献、候选与数量约束证据 |
| v4.66 | 2026-12-29 | FE-7 增加参数草稿、独立命中审查、运行任务及实例/命中/多规则契约；FE-5 增加候选多规则评价与一手预算否决说明 |
| v4.67 | 2026-12-29 | 指标/规则目录与独立详情路由分离；命中审查显式判定入口、跨页指标完整页与候选大抽屉验收 |
| v4.68 | 2026-12-29 | 登记持仓现金概览、独立 SELL/EXIT 同层档案与父 BUY 导航、候选入选/整手/可下单性展示及链上校验阻塞 |
| v4.69 | 2026-12-29 | 登记复盘样本与账户实现盈亏分区、运行批次创建 BUY、买卖详情抽屉与 SELL 分页兼容；完整服务端分页待后端契约 |
| v4.70 | 2026-12-29 | 登记买卖真实 /page、中文退出模板、正持仓日线 asOf、NOT_CLOSED 复盘前置约束及 REVIEWED 分支验收；86 单测、20/20 E2E，健康检查全部通过 |
| v4.71 | 2026-12-29 | 新增 PHASE3-12 交易反馈指标与决策经验闭环设计草案（提案，未实施、待确认） |
| v4.72 | 2026-12-29 | PHASE3-12 v0.2：整合 GIPS/TWR、Brinson 归因、既有 IC/RankIC 因子验证、DSR/多重检验与 TCA 到反馈评价设计 |
| v4.73 | 2026-12-29 | PHASE3-12 反馈指标层 MVP 实现（phase52 /quant/feedback API，STOCK/INDUSTRY，20D，11指标） |
| v4.74 | 2026-12-29 | PHASE3-12 评估 v2 已上线：TWR/风险调整/基准超额只读接口（EVAL_STD_V2），真实 SIM-QTEST-01 smoke 通过 |
| v4.75 | 2026-12-29 | PHASE3-12 phase53：3个 FB 指标注册；接入 R2 FactorValidation（17日/5,214标的/425 OK；h5 RankIC 0.1514 等）；探索性 INSUFFICIENT，不晋级 |
| v4.76 | 2026-12-29 | PHASE3-12 Brinson（allocation/selection/interaction；内部50/50等权）与 TCA（成单率/滑点/shortfall/换手）只读接口上线 |
| v4.77 | 2026-12-29 | PHASE3-12 反馈闸门只读 Shadow 预览 API 上线；validation INSUFFICIENT，不激活规则 |
| v4.78 | 2026-12-29 | 收口 PHASE3-12 详细设计与测试报告（反馈指标/评估v2/因子验证/Brinson/TCA/shadow，验证不足不启用生产规则） |
| v4.79 | 2026-12-29 | PHASE3-12 最终门禁复跑：doc-lint 0/0、healthcheck 全部通过、chain valid=true；开发自测完成，待用户验收 |
| v4.80 | 2026-12-30 | 新增前端 PHASE3-12 交易反馈与评价工作区：20D 反馈/来源、组合评价 v2、Brinson、TCA、Shadow 与样本不足证据，全部只读；33 文件 98 单测、21/21 E2E，健康检查全部通过 |
| v4.81 | 2026-12-30 | 用户确认 PHASE3-12 阶段完成；新增 PHASE3-13 人类决策评价体系与人机双视图设计（事前/事中/事后，术语/Brief/决策报告集成） |
| v4.82 | 2026-12-30 | 按用户要求 PHASE3-13 拆步：当前仅设计 3-13A（术语中文化+人类事前决策简报）；13B 事中/13C 事后/13D 反馈入决策仅占位 |
| v4.83 | 2026-12-30 | 按用户要求取消字母代号：顺序建立 PHASE3-13/14/15/16（术语+事前/事中/事后/反馈入决策），四阶段设计一次完成 |
| v4.84 | 2026-12-30 | 补齐 PHASE3-13～16 详细设计并在 INDEX 登记（此前只落了设计文档；详细设计现已落盘） |
| v4.85 | 2026-12-30 | PHASE3-13 实现：/quant/human/decisions/{id}/brief（中文化 Human Brief，focusCode 可选）与 /quant/human/glossary；8项测试/真实smoke通过；待用户验收 |
| v4.86 | 2026-12-30 | PHASE3-14 实现：/quant/human/in-flight 列表+详情（T+1、1分钟/收盘结果、成交、复盘中文化）；phase3-14 设计/详细设计状态更新与测试报告登记 |
| v4.87 | 2026-12-30 | PHASE3-15 人类事后评价只读 API 实现并部署（四问题摘要/中文warnings/证据），API-DOCUMENT v3.48；测试3+1通过 |
| v4.88 | 2026-12-30 | PHASE3-16 实现：phase54 feedbackUse 快照/幂等回填、detail/360 集成、Human Brief snapshot 读取；验证门禁未满足，不启用评分/闸门 |
| v4.89 | 2026-12-30 | PHASE3-13～16 前端人类评价：事前中文简报、事中真实分页处置、事后四问及 feedbackUse；原始技术证据独立；35 文件 105 单测、22/22 E2E |
| v4.90 | 2026-12-30 | 新增 PHASE3-17 2026 全年医药+半导体日线交易模拟设计（新账户/241日/每日10万；分钟与新闻不混入主实验） |
| v4.91 | 2026-12-30 | 新增 PHASE3-17 详细设计：hfq复权、日线退出规则、DAILY_BF结算、241日批量回补与验收 |
| v4.92 | 2026-12-30 | PHASE3-17 数据底座：SW21-SEMI 180只/静态快照；5个_HFQ指标、2个HFQ规则、322日回填；旧指标值和旧规则未改；HFQ测试报告登记 |
| v4.93 | 2026-12-30 | PHASE3-17 日线退出评估/DAILY_BF 受控回补：phase56、/quant/daily-exit、/trade/daily-exit-backfill、DAILY_BF precheck；日线退出测试报告登记；未启动241日回补 |
| v4.94 | 2026-12-30 | PHASE3-17 首日 2026-01-05 日线回补试跑：脚本、7成交/7凭证/8委托1涨停expired、phase57补半导体trade_instrument、对平；未继续1-06 |
| v4.95 | 2026-12-30 | PHASE3-17 纠偏：HFQ仅信号、raw执行/账务；03废例保留、04校正5日重跑通过；补SELL委托与verify断言；phase57 trade_instrument |
| v4.96 | 2026-12-30 | PHASE3-17缺失bar HFQ修正：2-02失败根因、computeHfq跳过+删除旧值、75日重算、旧top10未变、04跑至2-06 |
| v4.97 | 2026-12-30 | PHASE3-17 年度回补新增逐日 review 自动补录（READY-only；reviewDate=最后卖出日；回补1-05～1-09 6条；4条未就绪）；旧38条未动 |
| v4.98 | 2026-12-30 | PHASE3-17 反馈与评价：重建5D/20D；新因子验证ADEQUATE但方向未复现；eval v2因688432缺价INSUFFICIENT_DATA；Brinson仍旧医药/银行基准；TCA可用；未开闸门 |
| v4.99 | 2026-12-30 | PHASE3-17 评价修复：EVAL_STD_V2停牌沿用前收恢复219日/资本金已含initial_cash；Brinson可选新医药/半导体基准；TCA换手恢复；未开闸门 |
| v5.00 | 2026-12-30 | PHASE3-17 Brinson新基准价格可得性补正：无bar持仓沿用前收、pre_close空用前收、usedDays218/219；旧基准仍203日输出不变；报告v0.2 |
| v5.01 | 2026-12-30 | PHASE3-17 最终验收：唯一AI账户 SIM-QTEST-01、219/219日；EVAL v2 OK219日；Brinson新基准218/219；反馈样本量ADEQUATE但方向不支持、未开闸门；03/04/05旧账已清理；INDEX旧废例报告标注 |
| v5.02 | 2026-12-30 | PHASE3-17 审计与数据缺口只读复核：有自动规则巡检但无完整年度审计；7条现行OPEN；数据集只到12-29；年度持仓期10个EX_RIGHTS未入账；stream仍有已删账户事件 |
| v5.03 | 2026-12-30 | PHASE3-17 审计修复：冲销 TEST-FILL-FLINK-1 1.2M测试凭证、修复并按账户重跑 CASH_MISMATCH、清旧03/04/05残留；audit OPEN=0、chain valid(60块)、DSV-20261230-0001发布 |
| v5.04 | 2026-12-30 | PHASE3-18 IT服务数据准备：现有分钟仅1min 9日/5min 52日（IT候选0/1只），baostock 5min全全年样本通过但1min不支持；给出日线无前视/DAILY_BF与5min边界设计 |
| v5.05 | 2026-12-30 | PHASE3-18 IT服务行业名录：801103当前123→eligible108/excluded15；SW21-COMPUTER/SW21-IT-SERV节点和PUBLIC_POC快照落库；历史时点成员/全量历史ST仍缺 |
| v5.06 | 2026-12-30 | PHASE3-18 Baostock 5min全年回补完成：123只/29,508股票日/1,416,384行，115只240日、7只239日、301218235日；全覆盖日48根；daily对比open/close/volume99.41%一致、high/low边界差异已量化；旧000938 Sina数据2,452行备份后由Baostock统一替换；1min仍不可得 |
| v5.07 | 2026-12-30 | PHASE3-18 IT服务HFQ指标与评分规则：新建QR-IT-SERV-SCORE-V1-HFQ（TopN10、权重30/25/20/15/10）；2025-2026共483日259,253指标行；241日rule_run/26,028结果，每日Top10；2026缺52值不补造；旧值hash不变；尚未下单 |
| v5.08 | 2026-12-30 | PHASE3-18 IT服务交易loop+首日2026-01-05：SIM-QTEST-03，MANUAL Top10×100股/1000股上限；10 BUY全FILLED、无SELL、10凭证POSTED、recon0；首日as-of close权益100,270.69；补108只trade_instrument；chain valid 21、audit0；仅1/240日 |
| v5.09 | 2026-12-30 | PHASE3-18 首周1-05～09：daily-exit guard允许SIM-QTEST-03并保持04/05拒；1-06幂等补完无重复；5日verify通过、5/240；80 fills全POSTED；3 review；1-09 close权益101,669.24；chain22/audit0/health通过 |
| v5.10 | 2026-12-30 | PHASE3-18 第二轮 IT服务最终验收：SIM-QTEST-03，240/240日、CLOSED238/CONFIRMED3、review238；EVAL v2 TWR−43.75%、maxDD49.28%；TCA 4,355成交/费用25,773.21/换手180.50；feedback 5D/20D重建；5min未用于执行；未启用gate |
