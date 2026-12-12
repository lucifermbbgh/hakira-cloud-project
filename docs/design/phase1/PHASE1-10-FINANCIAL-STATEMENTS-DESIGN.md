# PHASE1-10 财务报表体系（三大报表）— 设计文档

> **版本：** v1.5 · 2026-12-12
> **状态：** ✅ 基础报表 + quant-cas-v1 numbered 行渲染完成（其中明细无数据留空）
> **阶段：** PHASE1-10（依赖 PHASE1-07 科目体系 + PHASE1-09 期末结账）
> **模块：** hakira-ledger-entry（账务域）

---

## 一、阶段目标

输出三大财务报表：资产负债表、利润表、现金流量表；并以量化交易公司 CAS 模板为正式版式基准，支持后续正式报送。

---

## 二、数据模型

### 2.1 业务取数表（已有）

- account_balance（期末余额物化）→ 资产负债表、利润表
- journal_entry_line + journal_entry_line_aux（CASH_FLOW 维度）→ 现金流量表
- account_subject（category / balance_direction / parent_code）→ 报表科目分类

### 2.2 系统模板资产（2026-12-11 起）

目录：file/report-templates/quant-cas-v1/

| 文件 | 作用 |
|------|------|
| examples/report-enhancement/量化交易公司三大报表模板.xlsx | 唯一版式源文件（会企01/02/03表） |
| accounts.csv | 科目表：166 个科目，93 个明细 |
| lines.csv | 285 个报表行次、行号、单元格地址 |
| manifest.json | 模板元数据、列映射、合并单元格 |
| README.md | 使用约定 |

### 2.3 模板数据表（待建）

| 表 | 用途 |
|----|------|
| report_template_def | 模板定义：template_id、name、standard_code、version、file_path、status |
| report_template_line | 行次：template_id、sheet、line_code、section、side、row_no、line_name、indent、is_section/is_detail/is_subtotal、current_cell、base_cell |
| report_template_account | 科目：template_id、account_code、level1_code、detail_name、account_name、level、category、note |
| report_export_log | 导出审计：报表、期间、模板、格式、操作人、IP、状态 |

旧的 report_template 表保留兼容，但**不再预置旧利润表模板**；旧行已清理。

---

## 三、功能设计

### 3.1 资产负债表

读取期间 account_balance，按 category 分组；模板版式保留资产/负债/权益左右分栏、行次 1–73、期末/年初。

### 3.2 利润表

读取损益类科目本期发生额，按模板行次 1–24 归集；保留“其中”项、营业利润/利润总额/净利润层级。

### 3.3 现金流量表

现金类科目按 CASH_FLOW 维度聚合；模板保留行次 1–39 和补充资料（间接法）。

---

## 四、接口设计（现有）

| 方法 | 路径 | 说明 |
|------|------|------|
| GET | /report/balance-sheet?period=YYYYMM | 资产负债表数据 |
| GET | /report/income-statement?period=YYYYMM | 利润表数据 |
| GET | /report/cash-flow?period=YYYYMM | 现金流量表数据 |
| GET | /report/export/{type}?period= | 数据导出（CSV） |

> 新版式渲染接口在模板引擎实现后补充，需保持旧数据接口兼容。

---

## 五、验证

- 现有三大报表数据正确、资产负债表平衡；
- 新模板能按行次/单元格填充，样式/合并单元格不丢失；
- 科目表可导入并与现有 account_subject 映射；
- 旧模板清理后，报表回退旧计算逻辑仍可用。

---

## 六、会计报表清单

| 报表 | 接口 | 状态 |
|------|------|------|
| 科目余额表 | /closing/balance | ✅ |
| 试算平衡表 | /closing/trial-balance | ✅ |
| 资产负债表 | /report/balance-sheet | ✅ 数据；新版式待接 |
| 利润表 | /report/income-statement | ✅ 数据；新版式待接 |
| 现金流量表 | /report/cash-flow | ✅ 数据；新版式待接 |
| 总账/明细账/日记账 | /report/ledger、detail-ledger、journal | ✅ |
| 成本/资产/账龄/存货 | /cost、/asset、/aging、/stock | ✅ |

---

## 七、系统报表模板设计（quant-cas-v1）

### 7.1 设计返工说明

2026-12-11 起废弃旧方案：

- 旧方案把 report_template 当报表模板，只做“行次→科目编码”；
- 旧样例是数据导出表，不是会企01/02/03版式；
- 旧的多准则/通用 XLSX 设计不能生成正式报表。

新方案以用户提供的《量化交易公司三大报表模板.xlsx》为唯一版式基准。

### 7.2 模板分层

| 层 | 资产 | 作用 |
|----|------|------|
| 科目表 | accounts.csv | 量化行业科目、明细科目 |
| 取数映射 | lines.csv + 后续映射表 | 行次→科目树/公式 |
| 版式 | 源 xlsx + manifest.json | 行次、合并格、期间列、签字位 |

三层必须分开，不能再用一张 report_template 表代替。

### 7.3 模板规模

| Sheet | 行×列 | 关键结构 |
|-------|------|----------|
| 会计科目表 | 169 行 × 5 列 | 166 科目，93 明细 |
| 资产负债表 | 58 行 × 8 列 | 左右两栏，行次 1–73，期末/年初 |
| 利润表 | 78 行 × 4 列 | 行次 1–24，本期/上期 |
| 现金流量表 | 116 行 × 4 列 | 行次 1–39，含补充资料 |

### 7.4 行次编码与列映射

- 资产：BS-A-{Excel 行号}，C/D 列；
- 负债/权益：BS-L-{Excel 行号}，G/H 列；
- 利润表：IS-{Excel 行号}，C/D 列；
- 现金流量表：CF-{Excel 行号}，C/D 列。

行号仅用于定位；正式“行次”保留在 lines.csv 的 line_no。

### 7.5 渲染流程

1. 加载 examples 下的源版式（不复制第二份）；
2. 按 template_id 取行次/科目映射；
3. 按 line_code + 列映射填入金额；
4. 保留合并单元格、字体、行高、打印区域、签字位；
5. 输出正式 XLSX。

CSV 只导出数据行，不承担法定版式。

### 7.6 与旧模板的差异

| 维度 | 旧 report_template | 新 quant-cas-v1 |
|------|--------------------|------------------|
| 定位 | 利润表取数映射 | 正式版式 + 科目 + 行次 |
| 报表 | 只覆盖利润表部分行 | 三大报表完整版式 |
| 科目 | 82 通用一级 + 4 示例 | 166 科目 + 93 明细 |
| 行次 | 无 | 行次 1–73/1–24/1–39 |
| 输出 | 数据 CSV/XLSX 表 | 会企01/02/03正式表 |
| 多准则 | 先做了抽象 | 暂缓；本模板 CAS 专用 |

### 7.7 旧模板清理

- 删除 examples/report-enhancement 下自造的旧样例（report-enhancement-example.xlsx 等）；
- **用户提供的源文件保留在 examples/report-enhancement/量化交易公司三大报表模板.xlsx，不再删除**；
- 清空 report_template 旧行；
- 旧种子 SQL 只保留建表，不再插入旧模板；
- 新模板资产在 file/report-templates/quant-cas-v1/；
- 系统模板 = 源 xlsx + 侧车映射（manifest/accounts.csv/lines.csv）；不再复制第二份 xlsx，避免版本漂移；
- 源文件仅作对照，不参与渲染。

### 7.8 实施步骤

| 步骤 | 内容 | 预估 |
|------|------|------|
| 1 | 模板资产入库、表结构、导入脚本 | 1 天 |
| 2 | 报表行次/科目映射与试算 | 1–1.5 天 |
| 3 | 版式渲染（保留样式/合并格） | 1.5–2 天 |
| 4 | 导出审计、接口、回归 | 1 天 |

约 4.5–5.5 人日；不含多准则/合并报表。

### 7.9 渲染 MVP 进度（2026-12-12）

已实现：

- GET /report/render/{reportType}?period=；
- 加载 quant-cas-v1 源 xlsx；
- 按 lines.json 的 current_cell/base_cell 填值；
- 保留合并单元格、字体、金额格式、Sheet 尺寸；
- 基准期：资产负债表取上年 12 月，利润表/现金流量表取上月；
- 模板缺失/基准期无数据时留空或 0，不阻断。

当前覆盖：

| 报表 | 已映射行次 | 说明 |
|------|-----------|------|
| 资产负债表 | 12 显式 + 61 零填充 = 73 | 所有 numbered 财务行已渲染；26 个 section/其中行为空 |
| 利润表 | 28 | 所有 numbered 主要行已渲染；“其中”明细空白 |
| 现金流量表 | 19 显式 + 23 零填充 = 42 | 三大活动 numbered 行 + 期初/期末现金已渲染 |

覆盖接口：GET /report/render/coverage?reportType=&period=。

已覆盖：

- 所有 numbered 财务行（section/其中明细按结构留空）；
- 现金流量表期初/期末现金（按期间开始日前现金科目累计）；
- 导出审计日志；
- Docker 内渲染回归通过（entry 镜像 + 模板挂载）。

明确留空：

- “其中”明细行（无明细数据）；
- 行业细分科目（证券/期货/期权细分）；
- 每股收益（非上市/一人有限公司不适用）。

### 7.10 非目标

- IFRS 等多准则版式；
- 准则间科目重分类、税务调整、合并报表；
- 固定版式之外的拖拽式报表设计器。

---

## 八、变更记录

| 版本 | 日期 | 变更 |
|------|------|------|
| v1.0 | 2026-08-15 | 首版：三大报表与报表清单 |
| v1.1 | 2026-12-09 | 修正旧说明；补报表模板/CSV 导出 |
| v1.2 | 2026-12-10 | 四项增强纳入一期 |
| v1.3 | 2026-12-11 | 补多准则/同比/Excel/导出审计设计 |
| v1.4 | 2026-12-11 | 设计返工：废弃旧取数模板/通用 XLSX；以 quant-cas-v1 正式版式模板为基准 |
| v1.5 | 2026-12-12 | 实现 XLSX 渲染 MVP；记录行次覆盖与限制 |
| v1.6 | 2026-12-12 | numbered 行零填充；新增覆盖率接口 |
| v1.7 | 2026-12-12 | 补现金流量表期初/期末现金，一期收口 |
| v1.8 | 2026-12-12 | Docker 内渲染回归通过 |
