# hakira-cloud-project — PHASE1-03 审批流与批处理方案设计

> **阶段：** PHASE1-03 · 审批流与批处理（Flowable + Quartz + Spring Batch）
> **状态：** ⚠️ 批处理对账已完成；Flowable 一期接入中
> **关联提交：** c66c50a2

---

## 一、阶段目标

在会计核心业务基础上，引入**工作流审批**与**定时批处理**能力：凭证/业务经审批流流转，定期批量对账，形成「业务 → 审批 → 批处理」的闭环。

> **2026-12-10 设计审计修正**：原文把本阶段标为“已完成”，但 Flowable 只完成了 demo，entry 仍是本地状态机；批处理 tasklet 原为日志空壳。当前对账已实现（4 规则 + 结果表），Flowable 纳入一期，接入 entry 前本阶段不能标“完成”。

## 二、阶段范围

| 服务 | 模块 | 职责 |
|------|------|------|
| 审批流服务 | `hakira-ledger-workflow` | Flowable 工作流引擎，审批流程 |
| 批处理服务 | `hakira-ledger-task` | Quartz 定时调度 + Spring Batch 批量对账 |

## 三、设计要点

### 3.1 审批流设计（Flowable）

| 决策 | 方案 |
|------|------|
| 引擎 | Flowable 工作流引擎 |
| 流程 | 发起审批 → 待办任务 → 完成任务 |
| 接口 | `/workflow/approval/start`、`/tasks`、`/complete/{taskId}` |

### 3.2 一期 Flowable 集成方案（2026-12-10 补设计）

> 目标：把 workflow demo 接到 entry 凭证状态机，同时不破坏现有前端凭证接口。

| 项 | 方案 |
|----|------|
| workflow 持久化 | Flowable 表放 MySQL 的 `hakira_workflow` schema；H2 仅测试用 |
| 服务注册 | workflow 接入 Nacos，entry 通过服务名调用 |
| 流程定义 | `ledger-entry-approval.bpmn20.xml`，变量 entryId/voucherNo/initiator |
| 发起审批 | entry 提交凭证时调用 workflow `/workflow/approval/start`；本地状态 DRAFT→PENDING |
| 审批完成 | workflow 完成任务后回调 entry 内部接口；通过 POSTED，驳回回 DRAFT |
| 兼容开关 | `workflow.enabled=false` 时保留现有本地状态机，前端接口不变 |
| 幂等 | 回调按 entryId + 流程实例 ID 幂等；重复回调不改变最终状态 |
| 失败处理 | workflow 不可用：提交接口返回明确错误，不允许静默跳过审批 |
| 验收 | 提交→PENDING、审批通过→POSTED、驳回→DRAFT；重复回调幂等；关闭开关走本地状态机 |

**范围边界**：本期只做单级审批；多级/会签/加签、多租户流程隔离放二期。

### 3.3 批处理设计（Quartz + Batch）

| 决策 | 方案 |
|------|------|
| 调度 | Quartz 定时触发 |
| 批处理 | Spring Batch 批量对账 |
| 模块 | task 单模块承载（不拆分） |
| 接口 | `/task/reconciliation/run`（手动触发对账） |

## 四、业务接口设计

### 4.1 审批流（`/workflow/approval`）

| 接口 | 方法 | 功能 |
|------|------|------|
| `/start` | POST | 发起审批流程 |
| `/tasks` | GET | 查询待办任务 |
| `/complete/{taskId}` | POST | 完成指定任务 |

### 4.2 批处理（`/task/reconciliation`）

| 接口 | 方法 | 功能 |
|------|------|------|
| `/run` | POST | 手动触发对账任务 |

## 五、阶段验收标准

- [x] 审批流发起/查询/完成可用
- [x] 对账任务可手动触发
- [x] Quartz 定时调度 + Batch 批处理集成
