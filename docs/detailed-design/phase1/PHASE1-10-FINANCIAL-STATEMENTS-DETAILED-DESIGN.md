# PHASE1-10 财务报表体系（三大报表）— 详细设计

> **版本：** v1.3 · 2026-12-12
> **阶段：** PHASE1-10 · 财务报表
> **状态：** ✅ 基础报表完成；quant-cas-v1 XLSX 渲染 MVP 完成，行次覆盖待补
> **前置：** PHASE1-10-FINANCIAL-STATEMENTS-DESIGN.md

---

## 一、数据来源

| 报表 | 查询 | 数据源 |
|------|------|--------|
| 资产负债表 | selectBalanceByPeriod | account_balance 期末余额 JOIN account_subject |
| 利润表 | selectProfitLossByPeriod | journal_entry_line 聚合（排除结转凭证） |
| 现金流量表 | selectCashFlowByPeriod | journal_entry_line JOIN aux（CASH_FLOW 维度） |
| 模板 | file/report-templates/quant-cas-v1/ | xlsx + accounts.csv + lines.csv + manifest.json |
| 导出审计 | report_export_log | 导出记录 |

---

## 二、现有核心实现

### 2.1 资产负债表

selectBalanceByPeriod 读物化期末余额 + JOIN 科目字典取 category/balance_direction。
按 category 分组，金额归约：资产（含成本）= 借正贷负，负债/权益 = 贷正借负。
校验 资产合计 = 负债合计 + 权益合计。

### 2.2 利润表

selectProfitLossByPeriod 从流水聚合损益类科目发生额，JOIN journal_entry 排除结转凭证
（description NOT LIKE '结转%'）。净额：D 方向 = 借 - 贷，C 方向 = 贷 - 借。
当前按固定科目映射计算营业利润 → 利润总额 → 净利润。

### 2.3 现金流量表（直接法）

selectCashFlowByPeriod 聚合现金科目（1001/1002/1012）按 CASH_FLOW 维度：
流入 = 借方发生，流出 = 贷方发生。净流量 = 流入 - 流出。

---

## 三、接口清单

| 方法 | 路径 | 说明 |
|------|------|------|
| GET | /report/balance-sheet?period=YYYYMM | 资产负债表数据 |
| GET | /report/income-statement?period=YYYYMM | 利润表数据 |
| GET | /report/cash-flow?period=YYYYMM | 现金流量表数据 |
| GET | /report/export/{type}?period= | CSV 数据导出 |

新模板渲染接口待实现，旧接口保持兼容。

---

## 四、quant-cas-v1 模板实现设计

### 4.1 模板资产

目录 file/report-templates/quant-cas-v1/：

- examples/report-enhancement/量化交易公司三大报表模板.xlsx：唯一版式源文件；
- accounts.csv：166 科目，93 明细；
- lines.csv：285 行次、行号、单元格地址；
- manifest.json：列映射、合并单元格、维度。

### 4.2 表结构（待建）

| 表 | 关键字段 |
|----|----------|
| report_template_def | template_id、name、standard_code、version、file_path、status |
| report_template_line | template_id、sheet、line_code、section、side、row_no、line_name、indent、flags、current_cell、base_cell |
| report_template_account | template_id、account_code、level1_code、detail_name、account_name、level、category、note |
| report_export_log | report_type、period、template_id、format、operator、ip、status、error |

### 4.3 行次编码

- 资产：BS-A-{Excel 行号}，C/D；
- 负债/权益：BS-L-{Excel 行号}，G/H；
- 利润表：IS-{Excel 行号}，C/D；
- 现金流量表：CF-{Excel 行号}，C/D。

### 4.4 渲染类

| 类 | 职责 |
|----|------|
| ReportTemplateAssetService | 读取 manifest/CSV，导入模板定义/行次/科目 |
| ReportLayoutRenderer | 加载源版式 xlsx，按 line_code + 列填充，保留样式/合并格 |
| ReportDataAdapter | 把现有报表数据映射到 quant-cas-v1 行次 |
| ReportExportLogMapper | 导出日志 |
| ReportTemplateController | 模板查询/渲染/导出接口 |

### 4.5 渲染流程

1. 取 examples 下的源版式 xlsx；
2. 取本期/上期数据；
3. 按 lines.csv 的 current_cell/base_cell 填值；
4. 保留合并单元格、字体、行高、打印区域、签字位；
5. 输出 XLSX；
6. 写 report_export_log。

### 4.6 科目表导入

- accounts.csv 的代码格式为 1002-03；现有 account_subject 为 100201；
- 导入时保留外部编码 + 生成内部映射；
- 明细科目用于取数映射，不改变现有制单编码规则，除非另行迁移。

### 4.7 渲染实现（2026-12-12）

类：

- ReportLayoutCatalog：读取 lines.json（285 行）；
- ReportLayoutService：POI 加载源 xlsx，按行次填 current_cell/base_cell；
- ReportController：GET /report/render/{reportType}?period=。

已验证覆盖：

| 报表 | 已填行次 |
|------|---------|
| 资产负债表 | 12 |
| 利润表 | 25 |
| 现金流量表 | 13 |

未覆盖的“其中”行留空；后续补行业科目映射与导出审计。

### 4.8 测试

- 模板尺寸/合并单元格与源文件一致；
- 逐行填入后金额、期间、签字位正确；
- 导出 XLSX 可打开且样式不丢失；
- 旧 /report/* 数据接口不回归；
- 旧 report_template 空表时报表回退硬编码。

---

## 五、关键坑与教训

1. **利润表不能读结账后物化值**：结账时损益类科目被结转凭证归零，
   account_balance 里损益科目净额为 0；利润表必须读结转前原始发生额。

2. **现金流量表依赖 CASH_FLOW 辅助核算**：现金科目必须挂 CASH_FLOW 维度，
   才能按经营/投资/筹资归集。

3. **报表模板不是取数表**：正式报表需要版式、行次、合并格、签字位；
   report_template 只能做取数映射，不能代替版式模板。

4. **XLSX 不是重新生成表格**：必须加载模板填充，否则会丢失法定格式。
