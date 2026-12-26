# 项目路线图（ROADMAP）

> **文档 ID：** DOC-ROADMAP
> **版本：** v1.6 · 2026-12-26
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

### 三期（2026-12-26 拟定 PHASE3-01～11；待用户确认）

~~~text
PHASE3-01 模拟执行口径统一（A1，设计已落盘；与 3-02 并行）
     ╲
PHASE3-02 数据与流批平台底座（B0，大数据第一重点）
  → PHASE3-03 实时账簿风控与交易流水复核（B1）
  → PHASE3-04 持仓/关注行情与官方公告事件中心（B2）
  → PHASE3-05 日终规模化底座（B3-lite；全市场批移入 3-08）
  → PHASE3-06 决策闭环 2.0（A2：手工决策/强绑定；不等评估）
  → PHASE3-07 研究数据底座（时点行业/全市场/因子目录）
  → PHASE3-08 因子验证、策略回测、全市场批与实验预登记
  → PHASE3-09 评估标准与评估报告
  → PHASE3-10 自动化日跑与全链复现（A3）
  → PHASE3-11 三期总验收（含 4 周缓冲）
~~~

> 阶段步骤/交付/验收/**20 周排期（16 周功能 + 4 周缓冲）**：[第三期阶段步骤与排期 — 设计文档](../design/phase3/THIRD-PHASE-STAGE-PLAN-DESIGN.md)（2026-12-26 v1.1 拟定，待用户确认）。
> 总体设计：[第三期 量化研究分析与大数据平台 — 总体设计](../design/phase3/QUANT-RESEARCH-SYSTEM-OVERALL-DESIGN.md)；[三期 B 大数据与实时智能 — 设计](../design/phase3/BIG-DATA-REALTIME-INTELLIGENCE-DESIGN.md)。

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

### 三期依赖

~~~text
PHASE3-02（B0 数据/流批平台底座）→ PHASE3-03（B1 实时风控）→ PHASE3-04（B2 行情/公告）
  → PHASE3-05（B3-lite 日终底座）→ PHASE3-07（研究数据底座）
  → PHASE3-08（因子验证 / 回测 / 全市场批 / 预登记）→ PHASE3-09（评估）
→ PHASE3-10（A3 日跑）→ PHASE3-11（总验收）

PHASE3-01（A1 执行契约）→ PHASE3-06（A2 决策闭环）；3-06 不等 3-09。
3-07 同时依赖 3-02、3-05；3-09 同时依赖 3-06、3-08；3-10 依赖 3-05、3-06、3-08、3-09。
3-01 与 3-02 并行。
~~~

## 三、三期 B 目标与范围（2026-12-26 第一重点）

- 会计账簿实时风控与交易流水复核（重复、遗漏、异常金额、账实不一致、错误时序）。
- 持仓/关注股票的实时/分钟级行情异动，以及官方公告/消息事件的关联、待复核（事实/推断/证据/动作）。
- 日终规模化批处理：全市场因子/规则/回测/全量审计/流批对账。
- 详见 [三期 B 大数据与实时智能 — 设计](../design/phase3/BIG-DATA-REALTIME-INTELLIGENCE-DESIGN.md)。原「等全市场日频批量压力 / 实时需求触发再立项」的判断已由用户 2026-12-26 指示取代。

> 三期 A 的 PHASE3-01 设计见 [PHASE3-01 设计](../design/phase3/PHASE3-01-SIM-EXECUTION-CONVENTION-DESIGN.md)。

> 三期启动交接（2026-12-25；三期 A 已启动，部分判断已被 2026-12-26 用户更新覆盖，保留参考）：[THIRD-PHASE-HANDOFF-2026-12-25.md](THIRD-PHASE-HANDOFF-2026-12-25.md)。
