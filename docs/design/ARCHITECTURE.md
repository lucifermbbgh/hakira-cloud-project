# hakira-cloud-project — 总体设计文档

> **文档 ID：** DOC-ARCH
> **版本：** v1.55 · 2026-12-27
> **状态：** 活跃
> **项目名称：** hakira-cloud-project（原名 Elysia）
> **定位：** 会计账簿数据处理集成系统（复式记账）
> **技术栈：** Spring Cloud Alibaba 微服务
> **阶段覆盖：** 一期 16 段；二期 PHASE2-01–20 已验收（2026-12-24）；三期 PHASE3-01～10 已实现并经独立 review APPROVE（待用户验收）；PHASE3-11 总验收预审完成（待用户验收，未签收）。

---

## 目录

1. [项目全景](#1-项目全景)
2. [技术栈总览](#2-技术栈总览)
3. [系统架构](#3-系统架构)
4. [模块职责划分](#4-模块职责划分)
5. [核心业务数据流](#5-核心业务数据流)
6. [分阶段实施路线](#6-分阶段实施路线)
7. [部署架构](#7-部署架构)
8. [项目结构](#8-项目结构)

---

## 1. 项目全景

### 1.1 项目目标

将原 Elysia 单体/杂乱项目重构为**会计账簿数据处理集成系统**，以**复式记账**为核心定位，构建一套基于 Spring Cloud Alibaba 的微服务架构，覆盖从「凭证录入 → 分录记账 → 库存核算 → 审批流 → 批处理对账 → 大数据分析」的完整会计数据处理链路。

### 1.2 核心需求

| 需求 | 说明 |
|------|------|
| 复式记账 | 会计分录借贷平衡校验，一借多贷/一贷多借 |
| 用户认证 | JWT 令牌认证，数据库用户 + BCrypt 密码哈希 |
| 库存核算 | 入库/出库流水 + 当前库存快照，乐观锁防并发 |
| 审批流 | Flowable 工作流引擎，凭证审批 |
| 批处理 | Quartz 定时调度 + Spring Batch 批量对账 |
| 数据持久化 | MySQL 分区表存储，会计数据不丢失 |
| 大数据分析 | Flink 流式 + Spark 批式分析 |

### 1.3 设计原则

| 原则 | 说明 |
|------|------|
| 微服务拆分 | 按业务域拆分为独立服务，gateway 统一入口 |
| 强一致性 | 会计数据用 RocketMQ 保证事务/顺序/延迟消息 |
| 数据持久化 | 会计流水落 MySQL，分区表按月归档 |
| 安全第一 | JWT + BCrypt，生产禁用明文密码 |
| 兼容演进 | 编译目标 17，实际 JDK 21 向下兼容 |

---

## 2. 技术栈总览

| 层级 | 技术选型 | 版本 | 用途 |
|------|---------|------|------|
| 语言 | Java | 17（JDK 21 编译） | 微服务开发 |
| 框架 | Spring Boot | 3.2.0 | 应用框架 |
| 微服务 | Spring Cloud Alibaba | 2023.0.1.0 | 微服务治理 |
| 注册/配置中心 | Nacos | v3.2.3 | 服务注册 + 配置管理 |
| 网关 | Spring Cloud Gateway | — | 统一路由 + JWT 校验 |
| 认证 | Spring Security + JWT | — | 登录认证 + 令牌签发 |
| 限流熔断 | Sentinel | — | 流控降级 |
| 消息队列 | Kafka（目标）/ RocketMQ（旧选型） | Kafka 3.x | 审计/交易事件流；RocketMQ 待迁移 |
| 远程调用 | OpenFeign | — | 服务间调用 |
| ORM | MyBatis / MyBatis-Plus | 3.0.0 / 3.5.5 | 数据访问 |
| 数据库 | MySQL | 8.0 | 会计数据存储 |
| 审批流 | Flowable | — | 工作流引擎 |
| 批处理 | Spring Batch + Quartz | — | 批量对账 + 定时调度 |
| 大数据 | Flink / Spark | — | 流式/批式分析 |

> **技术栈审查（2026-12-10）**：消息队列目标统一为 **Kafka**（审计/交易事件流）；RocketMQ 为旧选型，代码与文档在 PHASE1-06 审查/迁移。其余旧选型（如 Hadoop 生态、重复组件）在逐 PHASE 设计审计时登记、统一修正，不允许代码与文档各写一套。

---

## 3. 系统架构

### 3.1 微服务架构图

```
                          ┌─────────────────────────────┐
                          │   hakira-ledger-gateway      │  :9000
                          │   统一路由 + JWT 校验          │
                          └──────────────┬──────────────┘
                                         │ 路由转发
        ┌────────────────┬───────────────┼───────────────┬────────────────┐
        ▼                ▼               ▼               ▼                ▼
┌──────────────┐  ┌──────────────┐  ┌──────────────┐  ┌──────────────┐  ┌──────────────┐
│     auth     │  │    entry     │  │    stock     │  │   workflow   │  │     task     │
│  认证中心     │  │  分录服务    │  │  库存服务    │  │  审批流服务   │  │  批处理服务   │
│  :9010       │  │  :9020       │  │  :9030       │  │  (Flowable)  │  │  (Quartz+    │
│ JWT+BCrypt  │  │ 复式记账     │  │ 入出库+快照  │  │              │  │   Batch)     │
└──────┬───────┘  └──────┬───────┘  └──────┬───────┘  └──────┬───────┘  └──────┬───────┘
       │                 │                 │                 │                 │
       └─────────────────┴────────┬────────┴─────────────────┴─────────────────┘
                                  ▼
                    ┌─────────────────────────────┐
                    │         MySQL 8.0            │  :3307
                    │  hakira_nacos / hakira_auth  │
                    │  hakira_ledger（5 张分区表）  │
                    └─────────────────────────────┘

                    ┌─────────────────────────────┐
                    │      Nacos v3.2.3           │  :8848(API) :9848(gRPC) :8088(控制台)
                    │   注册中心 + 配置中心（内置存储）│
                    └─────────────────────────────┘
```

### 3.2 服务调用关系

```
gateway ──JWT校验──> auth（签发/校验令牌）
gateway ──路由──> entry / stock / workflow / task
entry  ──OpenFeign──> auth（可选：用户校验）
workflow ──> entry（审批通过后记账）
task ──> entry / stock（对账时读分录/库存）
```

---

## 4. 模块职责划分

| 模块 | 前缀 | 职责 |
|------|------|------|
| `hakira-common` | — | 公共库：Result 返回体、BizException、IdGenerator、工具类 |
| `hakira-fury` | — | Fury 序列化（实验性） |
| `hakira-ledger-api` | ledger | 接口定义 + DTO（IEntryService、IStockService 等） |
| `hakira-ledger-gateway` | ledger | 纯路由 + JWT 校验 |
| `hakira-ledger-auth` | ledger | 认证中心：登录、用户管理、JWT 签发 |
| `hakira-ledger-entry` | ledger | 分录服务：复式记账（借贷平衡 + 科目校验） |
| `hakira-ledger-stock` | ledger | 库存服务：入出库流水 + 快照 |
| `hakira-ledger-trade` | ledger | 交易域：成交记账、持仓、对账（PHASE2-02） |
| `hakira-ledger-config` | ledger | 配置中心 |
| `hakira-ledger-mq` | ledger | 消息模块（RocketMQ 已弃用，V3 统一 Kafka；代码保留） |
| `hakira-ledger-workflow` | ledger | Flowable 审批流 |
| `hakira-ledger-flink` | ledger | Flink 流式分析 |
| `hakira-ledger-spark` | ledger | Spark 批式分析 |
| `hakira-ledger-task` | ledger | Quartz 调度 + Spring Batch 批处理 |

---

## 5. 核心业务数据流

### 5.1 分录记账流程

```
POST /entry/post（凭证录入）
        │
        ▼
借贷平衡校验（借方合计 = 贷方合计，不等抛 1001）
        │
        ▼
科目合法性校验（科目编码须在 account_subject 存在，否则抛 1004）
        │
        ▼
生成分录ID（雪花ID 20位）+ 解析记账日期
        │
        ▼
事务写入：journal_entry（头）+ journal_entry_line（行）
        │
        ▼
返回 JournalEntryResponse（POSTED）
```

### 5.2 库存核算流程

```
POST /stock/inbound（入库）
        │
        ▼
查快照 → 首次则 insert 快照，否则乐观锁 update（version+1）
        │
        ▼
insert stock_movement（INBOUND 流水）
        │
        ▼
返回 StockMovementResponse

POST /stock/outbound（出库）
        │
        ▼
查快照 → 库存不足抛 1002
        │
        ▼
乐观锁 update 快照（current_quantity -= quantity）
        │
        ▼
insert stock_movement（OUTBOUND 流水）
```

### 5.3 认证流程

```
POST /login（用户名+密码）
        │
        ▼
DBUserManager 查 hakira_auth.hakira_user
        │
        ▼
BCryptPasswordEncoder 匹配哈希密码
        │
        ▼
签发 JWT → 返回 token + roles
        │
        ▼
gateway 校验 JWT → 放行/401
```

---

## 6. 分阶段实施路线

> 完整路线图（含依赖关系、阶段目标、关键任务拆解）见 [ROADMAP.md](../requirements/ROADMAP.md)。

### 6.0 一期/二期范围基线（2026-12-10）

> 逐阶段审计证据见 [DESIGN-AUDIT-REPORT-2026-12-10.md](DESIGN-AUDIT-REPORT-2026-12-10.md)。

| 期 | 范围 | PHASE |
|----|------|-------|
| **一期** | 会计域全部会计 + 审计；含工作流、大数据审计；仅后端 | **PHASE1-01–16** |
| **二期（V3）** | 区块链上链记账 + 量化交易平台 | PHASE2-01–06，区块链 PHASE2-07 起 |
| 前端 | 一期 FE-0–FE-4 已完成；三期 A 前端 FE-5 已获用户批准（2026-12-25，Kimi 管理） | — |

一期 16 段状态：

| 状态 | 段数 | PHASE |
|------|------|-------|
| ✅ 完成 | 16 | PHASE1-01–16 全部完成 |
| ⚠️ 部分 | 0 | — |
| ❌ 未完成 | 0 | — |

一期关键口径：

- **Flowable 进一期**，归属 PHASE1-03，是工作流接入实现，不是二期；
- **PHASE1-06 一期只做审计作业**（Kafka 事件 + Spring Consumer 实时规则 + 现有 8 条批处理 SQL），不做通用大数据平台；Flink/Spark/PySpark 平台化放二期；
- **PHASE1-10 正式模板进一期**：quant-cas-v1 版式渲染、numbered 行、现金期初期末已完成；其中明细按无数据留空；多准则/IFRS 放二期；
- **一期出口**包含本地 Docker 质量门禁（编译、单测、冒烟、doc-lint），不做云部署；
- 技术栈旧选型（如 RocketMQ → Kafka）在文档审查中统一修正，代码迁移列入对应 PHASE。

### 6.1 会计域 16 阶段（一期，2026-12-14 验收）

> 一期 16 段全部验收通过；PHASE1-03 单级 Flowable、PHASE1-06 Kafka 审计作业、PHASE1-15 预算分页均已收口。

| 阶段 | 主题 | 状态 |
|------|------|:---:|
| PHASE1-01 | 模块架构重构（market→ledger） | ✅ |
| PHASE1-02 | 会计复式记账核心业务（ledger-core） | ✅ |
| PHASE1-03 | 审批流与批处理（Flowable + Quartz + Batch） | ✅ |
| PHASE1-04 | 基础设施部署与冒烟测试（MySQL + Nacos） | ✅ |
| PHASE1-05 | 数据持久化与安全优化 | ✅ |
| PHASE1-06 | 大数据分析层（一期：Kafka 审计作业） | ✅ |
| PHASE1-07 | 会计科目与辅助核算体系（82 科目 + 6 维度） | ✅ |
| PHASE1-08 | 凭证管理深化（状态机/冲销/自动编号） | ✅ |
| PHASE1-09 | 期末结账与账务结转（顺序约束/幂等） | ✅ |
| PHASE1-10 | 财务报表体系（三大报表 + 账簿 + 正式模板） | ✅ |
| PHASE1-11 | 成本核算（料工费归集/制造费用分配） | ✅ |
| PHASE1-12 | 固定资产管理（直线法/双倍余额递减折旧） | ✅ |
| PHASE1-13 | 应收应付与往来账龄（账龄分析/坏账处理） | ✅ |
| PHASE1-14 | 存货核算与计价（加权平均/FIFO/盘点/结转） | ✅ |
| PHASE1-15 | 预算管理（编制/监控/差异分析/分页） | ✅ |
| PHASE1-16 | 审计合规与系统治理（审计日志/数据追溯） | ✅ |

### 6.2 交易域（二期，PHASE2-01–06）

**总体目标：** A 股/ETF 可复现数据底座 → 事件化 → 模拟交易闭环 → 信号 → 组合风控 → 区块链存证。

> 阶段编号是路线编号，不是开工顺序。PHASE2-04 未缺失，只是排在数据采集之后。

当前执行顺序（2026-12-14 重排）：

1. PHASE2-05 行情数据采集（数据先行，MySQL 存储）
2. PHASE2-04 事件化
3. PHASE2-01 模拟器接真实行情
4. PHASE2-06 组合与风控（已验收）
5. PHASE2-07 区块链存证（v1.0，已验收）
6. PHASE2-08 信号与策略回测（v1.0，已验收）
7. PHASE2-09 模拟盘执行闭环（v1.0，已验收）
8. PHASE2-10 委托管理（v1.0，已验收）
9. PHASE2-11 行情每日采集与 Docker 部署（v1.0，已验收）

| 阶段 | 主题 | 状态 | 设计 |
|------|------|------|------|
| PHASE2-01 | 交易模拟器 | ✅ 真实行情回放、限价/部分成交完成（已验收） | [设计](phase2/PHASE2-01-TRADE-SIMULATOR-DESIGN.md) |
| PHASE2-02 | 交易记账适配 | ✅ dev/uat 验证 | [设计](phase2/PHASE2-02-TRADE-BOOKING-DESIGN.md) |
| PHASE2-03 | 审计规则 | ✅ 8 条规则 | [设计](phase2/PHASE2-03-AUDIT-RULES-DESIGN.md) |
| PHASE2-04 | 事件化 | ✅ outbox + Kafka + entry 幂等消费（已验收） | [设计](phase2/PHASE2-04-EVENTING-DESIGN.md) · [详设](../detailed-design/phase2/PHASE2-04-EVENTING-DETAILED-DESIGN.md) |
| PHASE2-05 | 行情数据采集 | ✅ 开发/测试项全部完成（含分钟/指数/调度），已验收 | [设计](phase2/PHASE2-05-MARKET-DATA-DESIGN.md) · [详设](../detailed-design/phase2/PHASE2-05-MARKET-DATA-DETAILED-DESIGN.md) |
| PHASE2-06 | 组合与风控 | ✅ 组合/仓位/限额/止损告警（已验收） | [设计](phase2/PHASE2-06-PORTFOLIO-RISK-DESIGN.md) · [详设](../detailed-design/phase2/PHASE2-06-PORTFOLIO-RISK-DETAILED-DESIGN.md) |
| PHASE2-07 | 区块链存证 | ✅ v1.0 过渡方案：哈希账本 + Merkle 锚定（已验收） | [设计](phase2/PHASE2-07-BLOCKCHAIN-DESIGN.md) · [详设](../detailed-design/phase2/PHASE2-07-BLOCKCHAIN-DETAILED-DESIGN.md) |
| PHASE2-08 | 信号与策略回测 | ✅ v1.0：3 策略真实行情回测（ETF 动量轮动/均线/RSI）（已验收） | [设计](phase2/PHASE2-08-SIGNAL-BACKTEST-DESIGN.md) · [详设](../detailed-design/phase2/PHASE2-08-SIGNAL-BACKTEST-DETAILED-DESIGN.md) |
| PHASE2-09 | 模拟盘执行闭环 | ✅ v1.0：策略→风控试算→成交入账→凭证/对账→存证（已验收） | [设计](phase2/PHASE2-09-PAPER-EXECUTION-DESIGN.md) · [详设](../detailed-design/phase2/PHASE2-09-PAPER-EXECUTION-DETAILED-DESIGN.md) |
| PHASE2-10 | 委托管理（订单生命周期） | ✅ v1.0：下单/撤单/详情/查询/按日撮合 + 期间快照版本化（已验收） | [设计](phase2/PHASE2-10-ORDER-MANAGEMENT-DESIGN.md) · [详设](../detailed-design/phase2/PHASE2-10-ORDER-MANAGEMENT-DETAILED-DESIGN.md) |
| PHASE2-11 | 行情每日采集与 Docker 部署 | ✅ v1.0：行情补到 12-22、collector 容器、7 服务 Docker 化（已验收） | [设计](phase2/PHASE2-11-MARKET-DAILY-DOCKER-DESIGN.md) · [详设](../detailed-design/phase2/PHASE2-11-MARKET-DAILY-DOCKER-DETAILED-DESIGN.md) |
| PHASE2-12 | 交易执行语义补全 | ✅ v1.0：T+1 可卖冻结 / 部分成交·改单 / 多账户分账（已验收） | [设计](phase2/PHASE2-12-TRADE-EXECUTION-SEMANTICS-DESIGN.md) · [详设](../detailed-design/phase2/PHASE2-12-TRADE-EXECUTION-SEMANTICS-DETAILED-DESIGN.md) |
| PHASE2-13 | 策略运行结果持久化与查询 API | ✅ v1.0：strategy_run + 7 run + 6 个查询端点（已验收） | [设计](phase2/PHASE2-13-STRATEGY-RESULT-API-DESIGN.md) · [详设](../detailed-design/phase2/PHASE2-13-STRATEGY-RESULT-API-DETAILED-DESIGN.md) |
| PHASE2-14 | 交易操作权限（RBAC）与可观测性 | ✅ v1.0：TRADE_ORDER/ACCOUNT/STRATEGY 权限 + trade_ops_log + ops API（已验收） | [设计](phase2/PHASE2-14-TRADE-RBAC-OBSERVABILITY-DESIGN.md) · [详设](../detailed-design/phase2/PHASE2-14-TRADE-RBAC-OBSERVABILITY-DETAILED-DESIGN.md) |
| PHASE2-15 | task JDBC SSL 连接关闭异常修复 | ✅ v1.0：task URL 补 useSSL=false（已验收） | [设计](phase2/PHASE2-15-TASK-JDBC-SSL-FIX-DESIGN.md) · [详设](../detailed-design/phase2/PHASE2-15-TASK-JDBC-SSL-FIX-DETAILED-DESIGN.md) |
| PHASE2-16 | SIM-001 多品类持仓样例与 healthcheck 盘前判定 | ✅ v1.0：8 只样例持仓，权重 29.12%→3.50%；healthcheck 17:35 前按上一已结算交易日（已验收） | [设计](phase2/PHASE2-16-SIM001-DIVERSIFIED-PORTFOLIO-DESIGN.md) · [详设](../detailed-design/phase2/PHASE2-16-SIM001-DIVERSIFIED-PORTFOLIO-DETAILED-DESIGN.md) |
| PHASE2-17 | Docker Compose 单项目统一 | ✅ v1.0：根 compose include infra，hakira-cloud-project 13 容器（已验收） | [设计](phase2/PHASE2-17-COMPOSE-SINGLE-PROJECT-DESIGN.md) · [详设](../detailed-design/phase2/PHASE2-17-COMPOSE-SINGLE-PROJECT-DETAILED-DESIGN.md) |
| PHASE2-18 | 量化研究域：行业分类/指标/规则配置 | ✅ v1.0 后端：独立 quant 服务（9045，/quant/**），申万2021医药二级、9指标、TRIGGER/SCORE规则（可视化 UI 待接入；已验收） | [设计](phase2/PHASE2-18-QUANT-RESEARCH-DOMAIN-DESIGN.md) · [详设](../detailed-design/phase2/PHASE2-18-QUANT-RESEARCH-DOMAIN-DETAILED-DESIGN.md) |
| PHASE2-19 | 量化决策记录与 T+1 复盘 | ✅ v1.0：decision/decision_item/review、preview、累计 stats（已验收） | [设计](phase2/PHASE2-19-QUANT-DECISION-REVIEW-DESIGN.md) · [详设](../detailed-design/phase2/PHASE2-19-QUANT-DECISION-REVIEW-DETAILED-DESIGN.md) |

各阶段验收勾选见阶段三件套与测试报告。

### 6.2.1 前端归属

一期前端 FE-0–FE-4 已完成并验证；二期前端在行情/信号、组合/风控接口冻结并经用户确认后另立阶段，不提前开工。

三期 A 前端 FE-5 已获用户批准（2026-12-25，Kimi 管理，三件套在 `docs/frontend/`）。


### 6.2.2 PHASE2-04 事件化设计（已实施，2026-12-15）

**目标：** 交易域不再通过同步 HTTP 直接驱动记账；成交事件写入 outbox，消费者幂等记账，支持重放与失败重试。

~~~text
成交/订单
   │
   ▼
trade_event_outbox（同库事务）
   │  poll / relay
   ▼
Kafka 或 HTTP 适配器
   │
   ▼
entry 记账消费者（幂等键 fillId）
   │
   ▼
journal_entry / 对账 / 审计
~~~

| 项 | 约定 |
|----|------|
| 事件信封 | CloudEvents 风格：eventId、type、source、occurredAt、data |
| 事件类型 | ORDER_FILLED、ORDER_CANCELLED、TRADE_CORRECTED |
| 幂等 | eventId + fillId 唯一；重复投递返回原凭证 |
| 存储 | outbox 与业务同库事务写入，先落库再投递 |
| 失败 | 重试 + 死信表；告警可查 |
| 重放 | 按 eventId 重放 10 次，账簿结果不变 |
| 边界 | 交易域只发事件；entry 只认事件，不读交易内部表 |

**验收：** 事件重放 10 次账簿无重复；失败可重试；对账结果不变。

### 6.2.3 PHASE2-07 区块链设计

**状态：** v1.0 过渡方案已实施（2026-12-22）：本地哈希账本 + Merkle 锚定（凭证/审计/期间快照），FISCO BCOS 接入与链码留后续；已验收。

**已定决策：**

- 联盟链：FISCO BCOS 3.x；合约语言 Solidity；Java SDK 调用；
- 过渡方案：先做哈希账本/Merkle 锚定，再接 FISCO；不直接全量上链；
- 链上主方案：凭证头/摘要上链，分录明细存链下并哈希锚定；大额/关联交易可白名单全量上链；
- 迁移：双写 → 每日对账 → 差异为 0 后切换 → 保留回滚窗口。

**链上数据：**

| 对象 | 内容 |
|------|------|
| voucher | 凭证号、日期、期间、金额合计、摘要哈希、附件哈希 |
| line hash | 分录行哈希（明细存链下） |
| period | OPEN/CLOSING/CLOSED |
| balance | 期间科目余额读数 |
| proof | 期间 Merkle root |

**链码职责：** PostVoucher（借贷平衡、期间锁、凭证号唯一）、ReverseVoucher、ClosePeriod、ReopenPeriod（受控）、QueryProof、RegisterSubject/Partner、AnchorDocument。

**审计：** 链上交易不可改；链下审计规则继续保留；链上/链下每日对账；反结账/大额冲销需审批与留痕。

**暂不做：** 公链、发币、实盘自动交易、完整多租户。

**链选型（待定，不开发）：** 国内联盟链对比与推荐（FISCO BCOS / 长安链 / 蚂蚁链 / 腾讯至信链 / 趣链 / 超级链 / 星火链网 / BSN）见 [PHASE2-07 设计文档 §十](phase2/PHASE2-07-BLOCKCHAIN-DESIGN.md)；本地哈希账本已把锚定接口收敛为 `chain_block.block_hash`，后续选链不返工。

**v1.0 已实现（2026-12-22）：** `chain_block`（高度/前驱哈希/Merkle 根/区块哈希）、`chain_record`（VOUCHER/AUDIT_EVENT/PERIOD 记录与叶子哈希；唯一键防重复存证）、`chain_reconcile`（链上链下对账）；接口 `/chain/anchor`、`/chain/blocks`、`/chain/records/{recordType}/{bizKey}`（Merkle 证明 + 当前重算）、`/chain/verify`（全链与数据哈希校验）、`/chain/reconcile`、`/chain/reconciles`；网关 `/chain/**` → entry。详见 [设计](phase2/PHASE2-07-BLOCKCHAIN-DESIGN.md) 与 [详设](../detailed-design/phase2/PHASE2-07-BLOCKCHAIN-DETAILED-DESIGN.md)。

### 6.2.4 量化平台长期设计

当前交易主线是 A 股/ETF、MySQL 单库；以下为长期能力边界，不改变 PHASE2-05 当前范围。

| 数据域 | 内容 | 当前/后续 |
|--------|------|-----------|
| 市场域 | K 线、指数、成交量、停牌/复权 | PHASE2-05 当前 |
| 账务域 | 科目余额、报表、预算、账龄 | 现有 MySQL |
| 链上域 | 凭证/审计事件 | PHASE2-07 v1.0 哈希账本已实现；FISCO 合约后接 |
| 宏观/另类 | 利率、公告、情绪等 | 后续，需数据授权 |
| 可信度域 | 审计完整性、异常事件统计 | 后续特征 |

**分析能力：** 财报分析、因子研究、回测、信号、组合风控、实时监控。回测/信号/组合已按阶段落地（PHASE2-06 组合风控、PHASE2-08 信号与策略回测、PHASE2-09 模拟盘执行闭环、PHASE2-10 委托管理：下单/撤单/按日撮合，成交复用 book()→凭证，期间快照可追加 #N；分钟级/多因子/ML/实时监控留后续）。

**合规边界：** 不做实盘自动执行；ExecutionAdapter 只留接口；数据需确认授权；策略参数、回测、信号全程留痕。

**技术边界：** 当前 MySQL；ClickHouse/Parquet/Dagster/MLflow 等为后续评估项，不在 PHASE2-05 引入。

**跨语言边界：** Java 负责会计核心/交易/链网关；Python 负责数据采集/分析；如未来引入 Node BFF，只做聚合不直连业务写库；跨语言通过 REST/Kafka Schema 通信，不共享写表。事件统一 CloudEvents 信封。

**数据分层：** 当前用 MySQL 表承载；后续需要时按 ODS→DWD→DWS→ADS 分层重算，遵循“原始可回放、派生可重算”。

**PHASE2-06 已实现（2026-12-16）：** 投资组合（`portfolio` / `portfolio_item` / `portfolio_risk_limit`）与风控告警（`risk_alert`）：目标权重 vs 当前持仓、再平衡建议、限额（单标的/总仓位/单笔金额）、止损/止盈、委托前试算、扫描与成交后触发告警、确认；接口 `/trade/portfolio/**`、`/trade/risk/**`。详见 [设计](phase2/PHASE2-06-PORTFOLIO-RISK-DESIGN.md) 与 [详设](../detailed-design/phase2/PHASE2-06-PORTFOLIO-RISK-DETAILED-DESIGN.md)。

### 6.2.5 二期阶段验收矩阵

> 进度与验收只在设计/测试文档复核；路线图只保留顺序与依赖。三列全部完成才算完成，验收必须有测试证据。

| 阶段 | 交付内容 | 开发 | 测试 | 验收 | 证据/状态 |
|------|---------|:---:|:---:|:---:|-----------|
| PHASE2-01 | 合成行情、撮合、T+1、费用 | [x] | [x] | [x] | 测试报告 |
| PHASE2-01 | AkShare 真实行情、限价/部分成交 | [x] | [x] | [x] | 真实日线 7 日/5分钟 5 日/部分成交场景恒等式 0；测试报告；已验收 |
| PHASE2-02 | 成交→凭证、幂等、四项对账 | [x] | [x] | [x] | 测试报告 |
| PHASE2-03 | 8 条审计规则、异常/处置/跑批 | [x] | [x] | [x] | 测试报告 |
| PHASE2-04 | outbox、事件重放、幂等消费 | [x] | [x] | [x] | 端到端/重放 10 次/失败重试/对账 0；测试报告；已验收 |
| PHASE2-05 | 标的、交易日历、真实数据源 | [x] | [x] | [x] | 真实 8797 日历 / 6972 标的（2026-12-15 重同步 +1 只）；已验收 |
| PHASE2-05 | 日线、复权、历史回填 | [x] | [x] | [x] | 2018-01-02~2026-12-15：6972/6972 标的、10,905,995 行；因子 63,277 变更点；已验收 |
| PHASE2-05 | 日线质量规则、重试、幂等、断点续采 | [x] | [x] | [x] | HIGH 拒绝该标的、MEDIUM 报告；续采/幂等已验证；已验收 |
| PHASE2-05 | 每日调度（定时增量） | [x] | [x] | [x] | 增量窗口/结算日口径/脚本锁已验；已验收 |
| PHASE2-05 | 分钟线/指数 | [x] | [x] | [x] | 分钟 310 只/610,700 行（5 分钟，HS300+ETF）；指数 8 只/16,881 行；查询 API 已验；已验收 |
| PHASE2-06 | 多标的组合、仓位、限额/止损 | [x] | [x] | [x] | 组合详情/再平衡/试算/限额校验/扫描去重/成交触发；测试报告；已验收 |
| PHASE2-07 | 区块链存证 | [x] | [x] | [x] | 4 区块/259 记录；证明/校验/篡改检测/对账 PASS；测试报告；已验收 |
| PHASE2-08 | 信号、策略与真实行情回测 | [x] | [x] | [x] | 3 策略 × 120/500 交易日真实日线回测；单测 4/4；现金恒等式 0；决策/成交/净值产物；测试报告；已验收 |
| PHASE2-09 | 模拟盘执行闭环 | [x] | [x] | [x] | 120 日回填 15 笔（6 买 9 卖）；风控试算 0 拒绝；凭证 119→134；对账三项 0；链 7 区块 291 记录全匹配；daily 幂等；单测 3/3；已验收 |
| PHASE2-10 | 委托管理（订单生命周期） | [x] | [x] | [x] | 5 个接口；7 笔手工委托（2 FILLED/4 CANCELLED/1 EXPIRED）；2 笔成交入账；对账 0；期间快照 #2 后 verify 全绿；chain reconcile PASS |
| PHASE2-11 | 行情每日采集与 Docker 部署 | [x] | [x] | [x] | 行情补到 12-22；collector 容器 17:35 调度（next run 12-23）；7 服务 Docker 化；gateway 路由/Nacos 修复；测试报告 |
| PHASE2-12 | 交易执行语义补全 | [x] | [x] | [x] | T+1/部分成交/改单/多账户；PHASE2-12 报告；PHASE2-20 验收 |
| PHASE2-13 | 策略运行结果持久化与查询 API | [x] | [x] | [x] | strategy_run/6个查询端点；PHASE2-13 报告；PHASE2-20 验收 |
| PHASE2-14 | 交易操作权限（RBAC）与可观测性 | [x] | [x] | [x] | TRADE_* 权限、trade_ops_log、ops API；PHASE2-14 报告；PHASE2-20 验收 |
| PHASE2-15 | task JDBC SSL 修复 | [x] | [x] | [x] | useSSL=false，复测无 SSLException；PHASE2-15 报告；PHASE2-20 验收 |
| PHASE2-16 | SIM-001 多品类样例与 healthcheck 盘前判定 | [x] | [x] | [x] | 8 只样例、healthcheck 17:35 前规则；PHASE2-16 报告；PHASE2-20 验收 |
| PHASE2-17 | Docker Compose 单项目统一 | [x] | [x] | [x] | 单 project、external 网络/卷；PHASE2-17 报告；PHASE2-20 验收 |
| PHASE2-18 | 量化研究域（行业/指标/规则） | [x] | [x] | [x] | /quant/** + 前端行业指标目录/规则/看板；PHASE2-18 报告；PHASE2-20 验收 |
| PHASE2-19 | 量化决策记录与 T+1 复盘 | [x] | [x] | [x] | decision/review/preview/stats + 前端第4 tab；PHASE2-19 报告；PHASE2-20 验收 |
| PHASE2-20 | 二期验收与收口 | [x] | [x] | [x] | ci-local/前端 typecheck+51单测+build+11E2E/healthcheck/chain；PHASE2-20 报告；二期 0 阻断 |

**PHASE2-20 二期验收结论（2026-12-24）**：PHASE2-01–19 验收全部通过（`[x]`），二期 v1.0 完成，0 阻断；证据见 [PHASE2-20 验收报告](../test/phase2/PHASE2-20-PHASE2-ACCEPTANCE-TEST-REPORT.md)。

### 6.2.6 三期（PHASE3-01 起，已启动；三期 B 为 2026-12-26 第一重点）

| 阶段 | 主题 | 状态 | 设计 |
|------|------|------|------|
| PHASE3-01 | 模拟执行口径统一（A1） | 🧪 测试通过，待用户验收（独立 review APPROVE） | [设计](phase3/PHASE3-01-SIM-EXECUTION-CONVENTION-DESIGN.md) · [详设](../detailed-design/phase3/PHASE3-01-SIM-EXECUTION-CONVENTION-DETAILED-DESIGN.md) · [测试报告](../test/phase3/PHASE3-01-SIM-EXECUTION-CONVENTION-TEST-REPORT.md) |
| PHASE3-02 | 数据与流批平台底座（B0） | 🧪 实现/独立 review 通过；Spark compose + 79 tests + healthcheck 已补；待用户验收（non-root 等偏差未关） | [设计](phase3/PHASE3-02-DATA-STREAM-BATCH-PLATFORM-DESIGN.md) · [详设](../detailed-design/phase3/PHASE3-02-DATA-STREAM-BATCH-PLATFORM-DETAILED-DESIGN.md) · [测试报告](../test/phase3/PHASE3-02-DATA-STREAM-BATCH-PLATFORM-TEST-REPORT.md) |
| PHASE3-03 | 实时账簿风控与交易流水复核（B1） | 🧪 实现/独立 review APPROVE（v1.4 设计；flink 152 / quant 86 tests；LIVE RUNNING；AC PASS9/PARTIAL9/NV4；待用户验收） | [设计](phase3/PHASE3-03-REALTIME-LEDGER-RISK-TRADE-REVIEW-DESIGN.md) · [详设](../detailed-design/phase3/PHASE3-03-REALTIME-LEDGER-RISK-TRADE-REVIEW-DETAILED-DESIGN.md) · [测试报告](../test/phase3/PHASE3-03-REALTIME-LEDGER-RISK-TRADE-REVIEW-TEST-REPORT.md) |
| PHASE3-04 | 持仓/关注行情与官方公告事件中心（B2） | 🧪 实现/独立实现 review APPROVE（v1.2；flink 206 / quant 114 / collector 147；B2 LIVE RUNNING；AC PASS3/PARTIAL11/NV1；待用户验收） | [设计](phase3/PHASE3-04-WATCHLIST-MARKET-ANNOUNCEMENT-DESIGN.md) · [详设](../detailed-design/phase3/PHASE3-04-WATCHLIST-MARKET-ANNOUNCEMENT-DETAILED-DESIGN.md) · [测试报告](../test/phase3/PHASE3-04-WATCHLIST-MARKET-ANNOUNCEMENT-TEST-REPORT.md) |
| PHASE3-05 | 日终规模化底座：全量审计、行情质量/快照、流批对账（B3-lite） | 🧪 实现+迁移+首跑 + 57 Spark tests；独立实现 review APPROVE（blocking 已关闭）；待用户验收 | [设计](phase3/PHASE3-05-DAILY-AUDIT-QUALITY-RECONCILE-DESIGN.md) · [详设](../detailed-design/phase3/PHASE3-05-DAILY-AUDIT-QUALITY-RECONCILE-DETAILED-DESIGN.md) · [测试报告](../test/phase3/PHASE3-05-DAILY-AUDIT-QUALITY-RECONCILE-TEST-REPORT.md) |
| PHASE3-06 | 决策闭环 2.0：手工决策与强绑定；含决策说明书/复盘审核（A2） | 🧪 实现+迁移+旧数据只读 smoke；独立实现 review APPROVE（360 fixes）；待用户验收 | [设计](phase3/PHASE3-06-DECISION-CLOSURE-2.0-DESIGN.md) · [详设](../detailed-design/phase3/PHASE3-06-DECISION-CLOSURE-2.0-DETAILED-DESIGN.md) · [测试报告](../test/phase3/PHASE3-06-DECISION-CLOSURE-2.0-TEST-REPORT.md) |
| PHASE3-07 | 研究数据底座：时点行业、全市场与因子目录（A4/R1） | 🧪 实现 + phase44 迁移 + 首次 DatasetBuild SUCCESS（reuse 成功）；独立实现 review APPROVE（2 blocking 关闭）；待用户验收 | [设计](phase3/PHASE3-07-RESEARCH-DATA-FOUNDATION-DESIGN.md) · [详设](../detailed-design/phase3/PHASE3-07-RESEARCH-DATA-FOUNDATION-DETAILED-DESIGN.md) · [测试报告](../test/phase3/PHASE3-07-RESEARCH-DATA-FOUNDATION-TEST-REPORT.md) |
| PHASE3-08 | 因子验证、策略回测、全市场批与实验预登记（R2/B3-scale） | 🧪 实现 + phase45 迁移 + 真实 API→Spark→报告 E2E；独立实现 review APPROVE（1 blocking 已修）；待用户验收 | [设计](phase3/PHASE3-08-FACTOR-VALIDATION-BACKTEST-EXPERIMENT-DESIGN.md) · [详设](../detailed-design/phase3/PHASE3-08-FACTOR-VALIDATION-BACKTEST-EXPERIMENT-DETAILED-DESIGN.md) |
| PHASE3-09 | 评估标准与评估报告：统一指标、样本口径、EXPLORATORY（R3） | 🧪 实现 + phase46 迁移 + API 负例 smoke；独立实现 review APPROVE（3 blocking 已修）；待用户验收 | [设计](phase3/PHASE3-09-EVALUATION-STANDARD-REPORT-DESIGN.md) · [详设](../detailed-design/phase3/PHASE3-09-EVALUATION-STANDARD-REPORT-DETAILED-DESIGN.md) · [测试报告](../test/phase3/PHASE3-09-EVALUATION-STANDARD-REPORT-TEST-REPORT.md) |
| PHASE3-10 | 自动化日跑与全链复现：日跑编排、幂等/重试、run ledger、全链回放（A3） | 🧪 实现 + phase47 迁移 + 真实 BACKFILL 6-stage E2E + NORMAL 11-stage 集成（mock trade/entry）；独立实现 review APPROVE；待用户验收 | [设计](phase3/PHASE3-10-AUTOMATED-DAILY-RUN-FULL-CHAIN-REPLAY-DESIGN.md) · [详设](../detailed-design/phase3/PHASE3-10-AUTOMATED-DAILY-RUN-FULL-CHAIN-REPLAY-DETAILED-DESIGN.md) |
| PHASE3-11 | 三期总验收：全量回归、五条终局判据、证据/缺口收口（预审） | 🚧 预审完成，待用户验收（未签收）；A3 BACKFILL + NORMAL 11-stage 集成（mock）已跑，真实 trade/entry 待补 | [设计](phase3/PHASE3-11-THIRD-PHASE-ACCEPTANCE-DESIGN.md) · [详设](../detailed-design/phase3/PHASE3-11-THIRD-PHASE-ACCEPTANCE-DETAILED-DESIGN.md) · [预审报告](../test/phase3/PHASE3-11-THIRD-PHASE-ACCEPTANCE-TEST-REPORT.md) |

三期 A 已启动：A1 = PHASE3-01；**三期 B 大数据与实时智能已由用户 2026-12-26 列为三期第一重点**（不再是「等触发」）。用户 2026-12-26 已确认阶段编号 **PHASE3-01～11**、20 周基线、FE 重排与官方公告+公开 POC 数据源：3-02 数据/流批底座 → 3-03 实时账簿风控 → 3-04 行情/公告事件 → 3-05 日终规模化底座（B3-lite）→ 3-06 决策闭环 2.0（A2 提前）→ 3-07 研究数据底座 → 3-08 因子验证/回测/全市场批/预登记 → 3-09 评估 → 3-10 日跑 → 3-11 总验收；20 周基线（16 功能 + 4 缓冲）。

- 总体设计（跨阶段，非 PHASE 编号）：[第三期 量化研究分析与大数据平台 — 总体设计](phase3/QUANT-RESEARCH-SYSTEM-OVERALL-DESIGN.md)（DeepSeek + Kimi 联合设计，v1.5 · 2026-12-26；阶段/FE 已获用户确认）。
- 三期 B 子域设计：[三期 B 大数据与实时智能 — 设计](phase3/BIG-DATA-REALTIME-INTELLIGENCE-DESIGN.md)。
- 阶段步骤/交付/验收/排期：[第三期阶段步骤与排期 — 设计文档](phase3/THIRD-PHASE-STAGE-PLAN-DESIGN.md)（2026-12-26 用户已确认；v1.2 进行中）。

### 6.3 业务能力清单

| 业务域 | 能力 | 主要接口 |
|--------|------|---------|
| 凭证 | 录入 / 冲销 / 状态机 / 自动编号 | `/entry/*` |
| 结账 | 期末结转 / 试算平衡 / 科目余额 | `/closing/*` |
| 报表 | 三大报表 + 总账/明细账/日记账 | `/report/*` |
| 成本 | 成本归集 / 制造费用分配 / 成本单 | `/cost/*` |
| 资产 | 资产卡片 / 折旧计提 / 处置 | `/asset/*` |
| 往来 | 账龄分析 / 坏账计提/核销/收回 | `/aging/*` `/baddebt/*` |
| 存货 | 计价 / 盘点 / 出库成本结转 | `/stock/*` |
| 预算 | 编制 / 执行监控 / 差异分析 | `/budget/*` |
| 审计 | 审计日志 / 数据全链路追溯 | `/audit/*` |

### 6.4 后续规划
- **PHASE2-20 二期验收与收口**：✅ v1.0（2026-12-24）。二期 v1.0 完成；验收与三期候选见 [PHASE2-20 设计](phase2/PHASE2-20-PHASE2-ACCEPTANCE-DESIGN.md)。
- **三期 A（已启动，PHASE3-01 起）**：A1 = 模拟执行口径统一（设计已确认，待实现）；A2–A5 待编号，顺序见 ROADMAP；**三期 B 大数据与实时智能为用户 2026-12-26 列明的三期第一重点**（B0–B3，设计中；原「未立项/等触发」作废）。

- **PHASE2-05 行情数据采集**：日历/标的/日线/复权/分钟/指数/每日调度已验收；
- **PHASE2-04 事件化**：已完成（outbox + Kafka + entry 幂等消费 + 重放/死信），已验收；
- **PHASE2-06 组合与风控**：已完成（组合/仓位/限额/止损/告警 + 成交触发），已验收；
- **PHASE2-07 区块链存证**：v1.0 过渡方案已完成（本地哈希账本 + Merkle 锚定 + 证明/校验/对账），FISCO BCOS 接入留后续，已验收；
- **PHASE2-08 信号与策略回测**：v1.0 已完成（ETF 动量轮动 / 双均线 / RSI 反转 + 真实日线回测、绩效、决策日志与净值曲线），分钟级/多因子/滑点留后续，已验收；
- **PHASE2-09 模拟盘执行闭环**：v1.0 已完成（策略信号→PF-PAPER 风控试算→POST /trade/fills→凭证→对账→存证；backfill/daily；120 日回填 15 笔）；Java 委托/撤单 API、多账户分账、cron 安装留后续，已验收；
- **PHASE2-10 委托管理**：v1.0 已完成（Java trade 委托 API：下单/撤单/详情/查询/按日撮合；trade_order 扩展列；期间快照版本化）；部分成交/T+1 冻结/前端接入留后续，已验收；
- **PHASE2-11 行情每日采集与 Docker 部署**：v1.0 已完成（行情补到 12-22；collector 容器每日 17:35；7 个应用服务 Docker 化；Nacos/gateway/task 配置修复）；`run_paper daily` 容器调度留后续，已验收；
- **PHASE2-12 交易执行语义补全**：✅ v1.0 已完成（T+1 可卖冻结、部分成交/撤单余量/改单、TRADE_ACCOUNT 辅助维度与账户级对账、开户 API），已验收；
- **PHASE2-13 策略运行结果持久化与查询 API**：✅ v1.0 已完成（strategy_run 表、发布/列表/详情/equity/fills/decisions，7 个 run），已验收；
- **PHASE2-14 交易操作权限（RBAC）与可观测性**：✅ v1.0 已完成（TRADE_ORDER/TRADE_ACCOUNT/TRADE_STRATEGY 强制校验、trade_ops_log 操作流水、/trade/ops/logs 与 overview），已验收；三点缺口全部完成；
- **PHASE2-15 task JDBC SSL 连接关闭异常修复**：✅ 已修复并复测（task 的 HAKIRA_DB_URL / 默认 URL 补 useSSL=false，与其余服务一致；修复前可复现、修复后 23 次对账调用零 SSLException，healthcheck 全绿）；
- **PHASE2-16 SIM-001 多品类持仓样例与 healthcheck 盘前判定**：✅ 已完成并验证（SIM-001 通过真实委托/撮合买入 8 只、权重 29.12%→3.50%，新增 6 只可交易 ETF 词典；healthcheck 在交易日 17:35 采集前按上一已结算交易日比对行情；数据 10 条中 8 条有市值、2 条 0 股残留）；
- **PHASE2-18 量化研究域**：✅ v1.0 已验收（独立 `hakira-ledger-quant` 服务 9045、`/quant/**` 12 端点；申万2021 医药 L1+6 L2，79 只人工种子，9 指标，TRIGGER/SCORE 规则与 runs；`QUANT_MANAGE` 权限；compose 14→15 容器（含 frontend）；前端行业指标目录/规则/看板与决策复盘页已交付）。
- **PHASE2-19 量化决策记录与 T+1 复盘**：✅ v1.0 已完成并验证（quant_decision/quant_decision_item/quant_decision_review；规则 run → 决策卡 → trade_order.strategy=decision_id → preview/review → stats；真实 T+1 联调 6 只成交、净 +74.30 元）；已验收；
- **多租户 / 生产硬化 / 多准则**：不进当前交易主线，按需另立阶段。

> 前端另开 `hakira-ledger-web` 项目实现，不在本路线内。

### 6.5 工程遗留与风险

以下为一期/二期仍有效的跨阶段遗留，不再单列待办文档：

| 类别 | 项 | 处理建议 |
|------|----|----------|
| 会计增强 | 明细科目全链路（见 PHASE1-07 §七） | 后续阶段 |
| 会计增强 | 账龄部分核销/收回抵扣、期间反结账、凭证号并发 | 归入对应 PHASE1 设计后续 |
| 会计增强 | 电子会计档案/附件归档、其中明细/行业细分、多准则/IFRS、PDF | 与存储/报表方案一起排 |
| 治理 | 多租户、UAT 只读账号、密钥外置 | 生产硬化前处理 |
| 质量 | 业务模块集成测试、可观测性、日志脱敏 | 持续 |
| 环境 | Nacos 客户端 403 噪音、环境防呆 | 低优先 |
| 二期 | FISCO BCOS 接入与定时出块/对账（PHASE2-01/04/05/06/07 已有实现已验收） | 按 ROADMAP 顺序 |

> 已完成项不再保留；新增跨阶段事项先并入本节，确需独立文档时按文档规范先询问。

> 各阶段设计/详细设计/测试文档命名：`PHASE1-{NN}-主题-DESIGN.md`、`PHASE2-{NN}-主题-DESIGN.md`、`PHASE3-{NN}-主题-DESIGN.md`，详细设计与测试报告同规则。

---

## 7. 部署架构

### 7.1 基础设施

| 组件 | 容器名 | 端口 | 说明 |
|------|--------|------|------|
| MySQL | hakira_ledger_mysql | 3307→3306 | 会计账本数据库（8.0） |
| Nacos | hakira_ledger_nacos | 8848/9848/8088→8080 | 注册/配置中心（内置 derby） |
| Kafka | hakira_ledger_kafka | 9092 | 一期审计事件（目标栈） |

### 7.2 应用服务端口

| 服务 | 端口 |
|------|------|
| gateway | 9000 |
| auth | 9010 |
| entry | 9020 |
| stock | 9030 |
| trade | 9040 |
| workflow（Flowable，MySQL） | 8085 |
| task（Quartz + Batch） | 8086 |
| config（Nacos 配置样例） | 3377 |

### 7.3 部署方式

- 基础设施：`file/docker-compose-infra.yml`（由根 `docker-compose.yml` include 并入同一 hakira-cloud-project，PHASE2-17）
- 应用服务：根目录 `docker-compose.yml` + `docker/Dockerfile.app`，先 `mvn clean package -DskipTests` 再 `docker compose up -d --build`（**必须 clean**，避免增量 fat jar 的 Tomcat 嵌套类残留）
- 本地开发仍可 `java -jar` 启动；容器与本地共用 `hakira_ledger_net` 网络
- 服务不设 context-path，由 gateway 统一路由

---

## 8. 项目结构

```
hakira-cloud-project/
├── hakira-common/          # 公共库
├── hakira-fury/            # Fury 序列化（实验）
├── hakira-ledger-api/      # 接口定义 + DTO
├── hakira-ledger-gateway/  # 网关
├── hakira-ledger-auth/     # 认证中心
├── hakira-ledger-entry/    # 分录服务
├── hakira-ledger-stock/    # 库存服务
├── hakira-ledger-trade/    # 交易域（PHASE2-02）
├── hakira-ledger-config/   # 配置中心
├── hakira-ledger-mq/       # 消息模块（RocketMQ 已弃用）
├── hakira-ledger-workflow/ # Flowable 审批流
├── hakira-ledger-flink/    # Flink（规划）
├── hakira-ledger-spark/    # Spark（规划）
├── hakira-ledger-task/     # Quartz + Batch
├── frontend/               # Vue 3 前端（独立工程）
├── file/                   # 部署编排 + SQL（见 docs/conventions/目录约定.md）
└── docs/                   # 需求/总体设计/详细设计/测试/约定
```

---

## 9. 变更记录

| 版本 | 日期 | 变更 |
|------|------|------|
| v1.0 | 2026-07-xx | 初版 |
| v1.1 | 2026-12-08 | 补文档头 |
| v1.2 | 2026-12-08 | 补 trade 9040 模块/端口；修正 03/06 状态；补交易域 17–19；项目结构四类目录 |
| v1.4 | 2026-12-15 | PHASE2-05 日线/复权/质量规则进展：验收矩阵与批次说明更新 |
| v1.5 | 2026-12-15 | PHASE2-05 分钟线/指数/每日调度完成；验收矩阵更新；接口 OpenAPI 说明补齐 |
| v1.6 | 2026-12-15 | PHASE2-04 事件化完成：outbox → Kafka → entry 幂等消费；矩阵与 6.2.2/6.4 更新 |
| v1.7 | 2026-12-15 | PHASE2-01 收尾完成：真实行情回放（日线/分钟线，默认 7 日）、限价/部分成交/撤单；矩阵更新 |
| v1.8 | 2026-12-16 | PHASE2-06 组合与风控完成：组合/仓位/限额/止损/告警与成交触发；矩阵与 6.2.4 更新 |
| v1.9 | 2026-12-22 | PHASE2-07 v1.0 区块链存证完成：哈希账本/Merkle 锚定、证明/校验/对账；6.2.3 与矩阵更新 |
| v1.10 | 2026-12-22 | PHASE2-07 设计补充概念说明/还原流程/链选型论证（待定）；凭证哈希剔除 status 并重建基线；6.2.3 增加链选型指引 |
| v1.11 | 2026-12-22 | 新增 PHASE2-08 信号与策略回测（交易域决策层）：3 策略真实行情回测、绩效与决策日志；6.2/6.2.4/6.2.5 更新 |
| v1.12 | 2026-12-22 | 新增 PHASE2-09 模拟盘执行闭环：策略→风控试算→成交入账→凭证/对账→存证；120 日回填 15 笔，账实一致；6.2/6.2.4/6.2.5 更新 |
| v1.13 | 2026-12-22 | 新增 PHASE2-10 委托管理：Java 委托 API（下单/撤单/详情/查询/按日撮合）、trade_order 扩展列、期间快照版本化；6.2/6.2.4/6.2.5 更新 |
| v1.14 | 2026-12-22 | 新增 PHASE2-11 行情每日采集与 Docker 部署：collector 容器、7 服务 Docker 化、Nacos/gateway/task 配置修复 |
| v1.15 | 2026-12-22 | PHASE2-11 v1.1：docker-healthcheck、AGENTS 运维约束、Nacos 403 登录循环修复、Compose 项目分组说明 |
| v1.16 | 2026-12-22 | PHASE2-12 交易执行语义补全设计三件套（设计完成，待开发） |
| v1.17 | 2026-12-22 | PHASE2-12 已实现并测试通过（T+1、部分成交/改单、多账户分账、TRADE_ACCOUNT 维度） |
| v1.18 | 2026-12-22 | PHASE2-13 策略运行结果持久化与查询 API（strategy_run、7 run、6 个查询端点）完成 |
| v1.19 | 2026-12-22 | PHASE2-14 交易操作 RBAC + 可观测性（trade_ops_log、ops 接口、3 权限码）完成 |
| v1.20 | 2026-12-22 | PHASE2-15 task JDBC SSL 连接关闭异常修复（useSSL=false，健康检查恢复全绿） |
| v1.21 | 2026-12-23 | PHASE2-16 SIM-001 多品类样例持仓 + trade_instrument 补 6 只 + healthcheck 盘前判定 |
| v1.22 | 2026-12-23 | PHASE2-17 Docker Compose 单项目统一（root include infra，13 容器） |
| v1.23 | 2026-12-23 | PHASE2-18 量化研究域上线（quant 服务 9045、14 容器、申万2021医药、9指标、TRIGGER/SCORE 规则） |
| v1.24 | 2026-12-23 | PHASE2-19 量化决策记录与 T+1 复盘设计三件套（设计完成，待开发） |
| v1.25 | 2026-12-23 | PHASE2-19 已实现并测试（决策卡/confirm/preview/review/stats，真实 T+1 联调） |
| v1.26 | 2026-12-24 | PHASE2-20 二期验收通过：PHASE2-01–19 验收三列全 [x]，二期 v1.0 收口；验收矩阵补齐 2-12–20 |
| v1.27 | 2026-12-25 | 三期 A 启动：PHASE3-01 模拟执行口径统一设计+详细设计（待实现）；FE-5 获用户批准 |
| v1.28 | 2026-12-25 | 三期 A 量化研究分析系统总体设计（DeepSeek + Kimi 联合）：证据链、分层架构、领域对象、阶段/FE 建议待确认 |
| v1.29 | 2026-12-26 | 用户将大数据与实时智能列为三期第一重点：新增《三期 B 大数据与实时智能 — 设计》；总体设计 v1.1（产品目标/阶段/FE 重排） |
| v1.30 | 2026-12-26 | 拟定三期 PHASE3-01～11 阶段序列与 16 周排期；阶段步骤与排期设计文档登记；B 设计改称子域设计 |
| v1.31 | 2026-12-26 | 按 Kimi review 修正阶段依赖（A2→3-06、B3-lite→3-05、全市场批→3-08）；20 周基线（16+4 缓冲） |
| v1.32 | 2026-12-26 | W1：PHASE3-01 实现/测试通过；PHASE3-02 B0 实现/独立 review APPROVE（验收证据未齐）；17 容器、Flink/Spark B0、FE-5/6/7 重排 |
| v1.33 | 2026-12-26 | B0 补验：Spark compose 实测、79 tests、healthcheck 补强、reconcile PENDING、--runId 清理 |
| v1.34 | 2026-12-26 | PHASE3-02 E2E 12/12、AC 补验；Flink jar 挂载改模块目录；登记 PHASE3-03 B1 设计/详设 v1.0（待评审） |
| v1.35 | 2026-12-26 | PHASE3-03 B1 设计 v1.2 两轮评审 APPROVE（5+2 blocking 已关闭）；3 非阻断待实现前修 |
| v1.36 | 2026-12-26 | B1 设计 v1.3：3 项非阻断已修；实现仍待用户门禁 |
| v1.37 | 2026-12-26 | PHASE3-03 B1 实现 + 两轮实现 review（3 blocking → APPROVE）；设计 v1.4；Flink 152 / quant 86 tests；LIVE RUNNING；待用户验收 |
| v1.38 | 2026-12-27 | B1 AC PASS9 / PARTIAL9 / NV4；PHASE3-04 B2 设计 v1.1 评审 APPROVE；登记设计与详设 |
| v1.39 | 2026-12-27 | PHASE3-04 B2 实现 + 实现 review APPROVE；B1 C1 savepoint 重启；B2 LIVE RUNNING；B2 测试报告 |
| v1.40 | 2026-12-27 | B2 AC PASS3/PARTIAL11/NV1；PHASE3-05 B3-lite 设计 v1.1 与 PHASE3-06 A2 设计 v1.2 评审通过（登记） |
| v1.41 | 2026-12-27 | PHASE3-05 B3-lite 与 PHASE3-06 A2 实现/迁移/首跑；测试报告；PHASE3-07 设计 v1.0 完稿 |
| v1.42 | 2026-12-27 | B3 集成测试补齐 → review APPROVE；A2 360 fixes → review APPROVE；PHASE3-07 设计 v1.2 评审通过 |
| v1.43 | 2026-12-27 | PHASE3-07 实现/迁移/首次 DatasetBuild；登记 PHASE3-08 设计 v1.0 |
| v1.44 | 2026-12-27 | PHASE3-07 实现 review APPROVE（Universe 2 blocking 关闭）；quant 191 tests；PHASE3-08 设计 v1.1 |
| v1.45 | 2026-12-27 | PHASE3-08 设计 v1.3 评审通过 |
| v1.46 | 2026-12-27 | PHASE3-08 R2 实现/phase45 迁移/真实 E2E；测试报告 v1.0 |
| v1.47 | 2026-12-27 | PHASE3-08 实现 review APPROVE（同 metricCode 多版本 key blocking 已修）；quant 239 / spark 167 |
| v1.48 | 2026-12-27 | PHASE3-09 设计 v1.1 评审通过；API-DOCUMENT v3.39 |
| v1.49 | 2026-12-27 | PHASE3-10 设计 v1.2 评审通过 |
| v1.50 | 2026-12-27 | PHASE3-09 实现 review APPROVE；quant 282 tests；phase46 已落 dev |
| v1.51 | 2026-12-27 | PHASE3-10 A3 实现/phase47 迁移/只读 API smoke；quant 302、spark 182 tests |
| v1.52 | 2026-12-27 | PHASE3-10 A3 实现 review APPROVE（PAUSED/tx/deadline 修复）；quant 311 tests |
| v1.53 | 2026-12-27 | 登记 PHASE3-11 总验收预审三件套（待用户验收）；A3 真实 BACKFILL E2E；API-DOCUMENT v3.40 |
| v1.54 | 2026-12-27 | A3 NORMAL 11-stage 集成测试通过（固定 Clock、mock trade/entry）；quant 312 tests；验收报告 v0.2 |
| v1.55 | 2026-12-27 | 全量 ci-local --with-write 通过；验收预审报告 v0.3 |
