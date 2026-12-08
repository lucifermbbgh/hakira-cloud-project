# PHASE-10 财务报表体系（三大报表）— 设计文档

> **版本：** v1.0 · 2026-08-15
> **状态：** ✅ 已完成
> **阶段：** PHASE-10（依赖 PHASE-07 科目体系 + PHASE-09 期末结账）
> **模块：** hakira-ledger-entry（账务域）

---

## 一、阶段目标

输出三大财务报表：资产负债表、利润表、现金流量表。

| 报表 | 核心公式 | 数据来源 |
|------|---------|---------|
| 资产负债表 | 资产 = 负债 + 所有者权益 | account_balance 期末余额（物化） |
| 利润表 | 收入 - 费用 = 净利润 | 损益类科目本期发生额 |
| 现金流量表 | 现金流入 - 流出 = 净流量 | CASH_FLOW 辅助核算维度聚合 |

---

## 二、数据模型

**复用现有表，不新增**：
- `account_balance`（期末余额物化）→ 资产负债表、利润表
- `journal_entry_line` + `journal_entry_line_aux`（CASH_FLOW 维度）→ 现金流量表
- `account_subject`（category / balance_direction）→ 报表科目分类

---

## 三、功能设计

### 3.1 资产负债表
读取期间 `account_balance`，按 `category` 分组：
- 资产 = 资产类（1xxx）+ 成本类（5xxx，并入存货）
- 负债 = 负债类（2xxx）
- 权益 = 权益类（4xxx）

期末余额按 balance_direction 归约（借正/贷负）后分类，校验「资产合计 = 负债合计 + 权益合计」。

### 3.2 利润表
读取损益类科目本期发生额，按固定科目映射计算：

```
营业收入 = 6001 主营业务收入 + 6051 其他业务收入（净贷方）
营业成本 = 6401 主营业务成本 + 6402 其他业务成本（净借方）
税金及附加 = 6403
期间费用 = 6601 销售费用 + 6602 管理费用 + 6603 财务费用
投资收益 = 6111（净贷方为正）
营业利润 = 营业收入 - 营业成本 - 税金及附加 - 期间费用 + 投资收益
营业外收支 = 6301 营业外收入 - 6711 营业外支出
利润总额 = 营业利润 + 营业外收支
所得税费用 = 6801
净利润 = 利润总额 - 所得税费用
```

### 3.3 现金流量表（直接法）
现金类科目（1001 库存现金 / 1002 银行存款 / 1012 其他货币资金）按 CASH_FLOW
辅助核算维度（CF001 经营 / CF002 投资 / CF003 筹资）聚合：
- 流入 = 现金科目借方发生；流出 = 现金科目贷方发生
- 净流量 = 流入 - 流出

---

## 四、接口设计

| 方法 | 路径 | 说明 |
|------|------|------|
| GET | /report/balance-sheet?period=YYYYMM | 资产负债表 |
| GET | /report/income-statement?period=YYYYMM | 利润表 |
| GET | /report/cash-flow?period=YYYYMM | 现金流量表 |

---

## 五、验证

见 PHASE-10-FINANCIAL-STATEMENTS-TEST-REPORT.md：录入带 CASH_FLOW 维度的分录，
验证三大报表数据正确性 + 资产负债表平衡校验。

---

## 六、会计报表清单（完成 / 未完成）

> 本节为会计报表全量清单，标注完成状态。账簿类（总账/明细账/日记账）当前未实现，
> 专项报表随后续阶段落地。

| 报表 | 分类 | 接口 | 状态 |
|------|------|------|------|
| 科目余额表 | 账务类 | /closing/balance | ✅ 已完成（PHASE-09） |
| 试算平衡表 | 账务类 | /closing/trial-balance | ✅ 已完成（PHASE-09） |
| 资产负债表 | 三大主表 | /report/balance-sheet | ✅ 已完成（PHASE-10） |
| 利润表 | 三大主表 | /report/income-statement | ✅ 已完成（PHASE-10） |
| 现金流量表 | 三大主表 | /report/cash-flow | ✅ 已完成（PHASE-10） |
| 总账（科目总分类账） | 账簿类 | /report/ledger | ✅ 已完成 |
| 明细账（明细分类账） | 账簿类 | /report/detail-ledger | ✅ 已完成 |
| 日记账（序时账） | 账簿类 | /report/journal | ✅ 已完成 |
| 成本计算单 / 成本报表 | 专项 | /cost/cost-sheet | ✅ 已完成（PHASE-11） |
| 固定资产折旧表 | 专项 | /asset/list + /asset/{code} | ✅ 已完成（PHASE-12） |
| 往来账龄分析表 | 专项 | /aging/receivable + /aging/payable | ✅ 已完成（PHASE-13） |
| 存货收发存报表 | 专项 | /stock/movements + /stock/snapshot | ✅ 已完成（PHASE-14） |
