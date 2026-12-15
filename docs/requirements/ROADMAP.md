# 项目路线图（ROADMAP）

> **文档 ID：** DOC-ROADMAP  
> **版本：** v1.0 · 2026-12-15  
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

### 二期（交易）

~~~text
当前执行顺序：
PHASE2-05 → PHASE2-04 → PHASE2-01 → PHASE2-06

已提前完成的依赖阶段：
PHASE2-02（交易记账）  PHASE2-03（交易审计）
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
