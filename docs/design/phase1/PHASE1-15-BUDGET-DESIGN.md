# PHASE1-15 预算管理 — 设计文档

> **版本：** v1.1 · 2026-12-12
> **状态：** ⚠️ 基本完成；分页设计完成，开发待排
> **阶段：** PHASE1-15（依赖 PHASE1-07 科目体系 + PHASE1-10 报表）
> **模块：** hakira-ledger-entry（账务域）

---

## 一、阶段目标

> **2026-12-10 设计审计补记**：预算编制/执行/差异功能已实现；查询接口未分页，作为一期收口项（PHASE1-15 剩余）。

预算编制、预算执行监控、预算差异分析。

| 功能 | 说明 |
|------|------|
| 预算编制 | 按期间 + 科目设置预算金额 |
| 执行监控 | 实际发生额 vs 预算金额 |
| 差异分析 | 差异 = 实际 − 预算，超支/结余标识 |

---

## 二、核心概念

### 2.1 预算维度
按会计期间（YYYYMM）+ 科目编码（subject_code）编制预算，一期一科目一预算金额。

### 2.2 实际发生额方向
| 科目方向 | 实际发生额 |
|---------|-----------|
| 借方（D，费用类） | 借 − 贷（净借方） |
| 贷方（C，收入类） | 贷 − 借（净贷方） |

### 2.3 差异
`差异 = 实际 − 预算`；费用类差异 > 0 = 超支，收入类差异 < 0 = 未达标。

---

## 三、数据模型（新增 1 张表）

### budget（预算表）
| 字段 | 类型 | 说明 |
|------|------|------|
| period + subject_code | — | 复合主键（期间 + 科目） |
| budget_amount | decimal(18,2) | 预算金额 |
| version | int | 乐观锁 |

---

## 四、功能设计

### 4.1 预算编制（POST /budget/set）
按期间 + 科目设置/更新预算金额（upsert + 乐观锁）。

### 4.2 执行监控（GET /budget/query?period=YYYYMM）
返回每科目的预算金额 + 实际发生额 + 差异 + 超支/结余标识。

### 4.3 差异分析（GET /budget/variance?period=YYYYMM）
汇总差异，输出超支科目明细。

---

## 五、接口设计

| 方法 | 路径 | 说明 |
|------|------|------|
| POST | /budget/set | 编制/更新预算 |
| GET | /budget/query?period=YYYYMM | 执行监控（全量，保留兼容） |
| GET | /budget/variance?period=YYYYMM | 差异分析（全量超支，保留兼容） |
| GET | /budget/query/page?period=&page=&size= | 执行监控分页 |
| GET | /budget/variance/page?period=&page=&size= | 差异分析分页 |

### 5.1 查询分页设计（2026-12-12）

**背景**：预算编制按科目逐条设置，不存在“编制列表分页”；分页只针对执行监控/差异分析的查询结果。

| 项 | 设计 |
|----|------|
| 分页参数 | page 从 1 起，默认 1；size 默认 20，最大 200 |
| 响应 | BudgetPageResponse：period、page、size、total、totalBudget、totalActual、totalVariance、items |
| 总量口径 | total 是过滤后的总行数；三个合计也是过滤后全量合计，不是当前页合计 |
| 差异分页 | /budget/variance/page 只包含 overBudget=true 的科目，total/合计同样按过滤后口径 |
| 兼容 | 旧 /budget/query、/budget/variance 不变，继续返回全量 BudgetResponse |
| 实现 | 一期复用现有内存计算后切片（预算科目约 82 个）；超过 1000 条再改 SQL 分页 |
| 前端 | 新页面用 page 接口；旧页面不需要改 |

分页响应示例：

    {
      "period": "202612",
      "page": 1,
      "size": 20,
      "total": 35,
      "totalBudget": 100000.00,
      "totalActual": 80000.00,
      "totalVariance": -20000.00,
      "items": [ ... ]
    }

---

## 六、验证

见 PHASE1-15-BUDGET-TEST-REPORT.md：编制费用/收入预算 → 录入实际分录 →
执行监控（差异计算）→ 差异分析（超支标识）。

分页补充验证：

- page=1/size=20 与 page=2 不重复；
- total 与全量结果数一致；
- 差异分页只返回超支项；
- 旧接口返回不变。

---

## 七、变更记录

| 版本 | 日期 | 变更 |
|------|------|------|
| v1.0 | 2026-08-15 | 首版：预算编制/执行/差异 |
| v1.1 | 2026-12-12 | 补查询分页设计（query/page、variance/page） |
