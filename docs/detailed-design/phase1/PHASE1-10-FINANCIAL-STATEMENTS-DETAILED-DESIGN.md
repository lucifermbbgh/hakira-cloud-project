# PHASE1-10 财务报表体系（三大报表）— 详细设计

> **版本：** v1.1 · 2026-12-11
> **阶段：** PHASE1-10 · 财务报表
> **状态：** ✅ 基础报表完成；四项增强设计完成，待开发
> **前置：** PHASE1-10-FINANCIAL-STATEMENTS-DESIGN.md

---

## 一、数据来源（复用现有表，不新增）

| 报表 | 查询 | 数据源 |
|------|------|--------|
| 资产负债表 | selectBalanceByPeriod | account_balance 期末余额 JOIN account_subject |
| 利润表 | selectProfitLossByPeriod | journal_entry_line 聚合（排除结转凭证） |
| 现金流量表 | selectCashFlowByPeriod | journal_entry_line JOIN aux（CASH_FLOW 维度） |
| 模板 | report_template + report_standard | 准则/行次/公式 |
| 导出审计 | report_export_log | 导出记录 |

## 二、核心实现

### 2.1 资产负债表
`selectBalanceByPeriod` 读物化期末余额 + JOIN 科目字典取 `category`/`balance_direction`。
按 category 分组，金额归约：资产（含成本）= 借正贷负，负债/权益 = 贷正借负。
校验 `资产合计 = 负债合计 + 权益合计`。

### 2.2 利润表
`selectProfitLossByPeriod` 从流水聚合损益类科目发生额，**JOIN journal_entry 排除结转凭证**
（`description NOT LIKE '结转%'`）。净额：D 方向 = 借 - 贷（费用正），C 方向 = 贷 - 借（收入正）。
按固定科目编码映射计算营业利润 → 利润总额 → 净利润。

### 2.3 现金流量表（直接法）
`selectCashFlowByPeriod` 聚合现金科目（1001/1002/1012）按 CASH_FLOW 维度（CF001/002/003）：
流入 = 借方发生，流出 = 贷方发生。净流量 = 流入 - 流出。

---

## 三、接口清单

| 方法 | 路径 | 说明 |
|------|------|------|
| GET | /report/balance-sheet?period=YYYYMM | 资产负债表 |
| GET | /report/income-statement?period=YYYYMM | 利润表 |
| GET | /report/cash-flow?period=YYYYMM | 现金流量表 |

---

## 四、一期增强实现设计（2026-12-11）

### 4.1 SQL 迁移

新增 file/phase10_report_enhancement.sql：

- report_template 增加 standard_code、parent_code、line_type、formula、direction、level；
- 唯一键改为 (standard_code, report_code, line_code)；
- 新增 report_standard、report_export_log；
- 旧数据回填 CAS/SUBJECT。

### 4.2 核心类

| 类 | 职责 |
|----|------|
| ReportTemplateMapper | 按 standard_code + report_code 查模板；旧接口兼容 |
| ReportTemplateService | 准则/模板查询与覆盖保存；CAS 模板种子 |
| ReportTemplateEngine | SUBJECT/CATEGORY/CASHFLOW/CALC 计算；CALC 白名单解析 |
| ReportServiceImpl | 优先模板，缺失回退旧逻辑；组装 comparison |
| ReportComparisonService | YoY/MoM 基准期与 change/changeRate |
| ReportExportService | CSV 保持；新增 POI xlsx |
| ReportExportLogMapper | 导出日志写入/分页查询 |

### 4.3 模板迁移兼容

- 现有 GET /report/templates 不传 standardCode 时按 CAS 返回；
- 旧 PUT body 不含 lineType/formula 时按 SUBJECT + subjectCodes 处理；
- 旧 unique key 数据迁移后仍可查询；
- 无模板时无条件回退旧 ReportServiceImpl 计算。

### 4.4 多准则

- 准则列表由 report_standard 提供，CAS 默认；
- PUT 只覆盖指定 standardCode + reportCode 的模板，不影响其他准则；
- 响应新增 standardCode/standardName/lines；
- 非 CAS 不做科目重分类，只按模板行次取数。

### 4.5 同比/环比

- 报表接口 compare=YoY|MoM；
- 基准期由 period 计算：YoY 减 1 年，MoM 减 1 月；
- comparison.lines 的 current/base/change/changeRate 与模板行次对齐；
- 基准期无数据时 base=0、baseAvailable=false。

### 4.6 Excel

- 依赖 org.apache.poi:poi-ooxml；
- 复用 ReportExportService 的行数据，新增 xlsx 分支；
- 金额格式 #,##0.00；表头冻结；元数据 Sheet；
- 文本公式注入防护。

### 4.7 导出审计

- 导出前生成 logId，写 report_export_log；
- 成功/失败都更新 status；AuditService.record 记录操作；
- GET /report/export/logs 分页查询；
- 日志写失败不回滚导出，记录 error 日志。

### 4.8 测试点

- 默认 CAS 报表字段不变；
- 自定义 IFRS 模板不影响 CAS；
- 模板缺失/公式异常回退旧逻辑；
- YoY/MoM、基准期缺失；
- xlsx 打开、金额、公式注入；
- 导出日志与审计日志。

---

## 五、关键坑与教训

1. **利润表不能读结账后物化值**：结账时损益类科目被结转凭证归零，
   `account_balance` 里损益科目 `period_debit == period_credit`（净额 0）。
   利润表必须读**结转前**的原始发生额 → 改为从 `journal_entry_line` 聚合，
   JOIN `journal_entry` 用 `description NOT LIKE '结转%'` 排除结转凭证。

2. **现金流量表依赖 CASH_FLOW 辅助核算**：现金科目（1001/1002/1012）必须在分录行
   挂 CASH_FLOW 维度，报表才能按经营/投资/筹资分类。否则现金流入流出无法归集到
   三大活动（这是现金流量表的本质要求）。

3. **资产负债表读物化值（O(1)）**：报表查询走 `account_balance` 物化值，不扫流水，
   这是 PHASE1-09 余额物化设计在报表层的收益——报表即时输出无需重算全量流水。
