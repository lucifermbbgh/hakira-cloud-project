# 项目路线图（ROADMAP）

> **文档 ID：** DOC-ROADMAP
> **版本：** v1.1 · 2026-12-24
> **状态：** 活跃
> **说明：** 本文件只保留阶段顺序图与系统依赖图；设计、进度、验收、排期由各阶段设计/测试文档与 ARCHITECTURE 承载。

## 一、阶段顺序图

### 一期（会计/审计）

~~~text
PHASE1-01 → PHASE1-02 → PHASE1-03 → PHASE1-04 → PHASE1-05
     → PHASE1-06 / PHASE1-07 / PHASE1-08 / PHASE1-09
     → PHASE1-10 / PHASE1-11 / PHASE1-12 / PHASE1-13 / PHASE1-14
     → PHASE1-15 → PHASE1-16
~~~

### 二期（交易）— 已验收（PHASE2-20，2026-12-24）

~~~text
PHASE2-05 → PHASE2-04 → PHASE2-01 → PHASE2-06（基础依赖）
已提前完成的依赖阶段：PHASE2-02（交易记账）、PHASE2-03（交易审计）
二期执行序列（已验收）：PHASE2-07 → PHASE2-08 → PHASE2-09 → PHASE2-10 → PHASE2-11 → PHASE2-12
  → PHASE2-13 → PHASE2-14 → PHASE2-15 → PHASE2-16 → PHASE2-17 → PHASE2-18 → PHASE2-19 → PHASE2-20（验收与收口）
~~~

## 二、系统依赖图

### 一期依赖

~~~text
PHASE1-01
   └─→ PHASE1-02
         ├─→ PHASE1-03
         ├─→ PHASE1-04
         └─→ PHASE1-05
               ├─→ PHASE1-06（大数据审计作业）
               └─→ PHASE1-07（科目体系）
                     ├─→ PHASE1-08（凭证管理）
                     ├─→ PHASE1-11（成本）
                     ├─→ PHASE1-12（固定资产）
                     └─→ PHASE1-13（往来账龄）
                           ├─→ PHASE1-09（结账）
                           └─→ PHASE1-14（存货计价）
                                 └─→ PHASE1-10（财务报表）
                                       └─→ PHASE1-15（预算）
                                             └─→ PHASE1-16（审计治理，横切）
~~~

### 二期依赖

~~~text
PHASE2-05（行情数据） ─────────────┐
PHASE2-04（事件化） ───────────────┼─→ PHASE2-01（模拟器/真实行情）
                                  │        ├─→ PHASE2-02（交易记账）
                                  │        │        └─→ PHASE2-03（交易审计）
                                  │        └─→ PHASE2-06（组合/风控）
                                  └──────────────→ PHASE2-06
~~~

## 三、第三期候选（未立项，未编号）

~~~text
PHASE2-20（二期收口）
  → 三期候选 A：模拟执行口径统一 / 决策-复盘闭环 2.0
  → 三期候选 B：自动化日跑 / 评估标准（同行业、等资金、20–30 次）
  → 三期候选 C：官方行业 / 全市场数据与因子（多根行业树 UI 修复）
  → 三期候选 D：风控告警处置链 / 运营可视
候选 C → 专项：Spark 日批 → Flink 实时（仅在数据量或实时需求触发时）
~~~

> 第三期仅为候选评估，尚未立项；不代表已承诺范围。详见 [PHASE2-20 设计 §六](../design/phase2/PHASE2-20-PHASE2-ACCEPTANCE-DESIGN.md)。

> 三期启动交接（新对话先读；未立项）：[THIRD-PHASE-HANDOFF-2026-12-25.md](THIRD-PHASE-HANDOFF-2026-12-25.md)。
