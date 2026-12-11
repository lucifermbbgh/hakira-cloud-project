# PHASE1-10 财务报表体系（三大报表）— 设计文档

> **版本：** v1.3 · 2026-12-11
> **状态：** ⚠️ 报表类型已实现；四项增强设计完成（§7），待开发
> **阶段：** PHASE1-10（依赖 PHASE1-07 科目体系 + PHASE1-09 期末结账）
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

见 PHASE1-10-FINANCIAL-STATEMENTS-TEST-REPORT.md：录入带 CASH_FLOW 维度的分录，
验证三大报表数据正确性 + 资产负债表平衡校验。

---

## 六、会计报表清单（完成 / 未完成）

> 本节为会计报表全量清单，按“**报表类型是否已实现**”标注；账簿类与专项报表已在后续阶段完成。
> 报表产品化增强（多准则、同比/环比、Excel、导出审计）**不在本清单范围**，见 §6.2。

| 报表 | 分类 | 接口 | 状态 |
|------|------|------|------|
| 科目余额表 | 账务类 | /closing/balance | ✅ 已完成（PHASE1-09） |
| 试算平衡表 | 账务类 | /closing/trial-balance | ✅ 已完成（PHASE1-09） |
| 资产负债表 | 三大主表 | /report/balance-sheet | ✅ 已完成（PHASE1-10） |
| 利润表 | 三大主表 | /report/income-statement | ✅ 已完成（PHASE1-10） |
| 现金流量表 | 三大主表 | /report/cash-flow | ✅ 已完成（PHASE1-10） |
| 总账（科目总分类账） | 账簿类 | /report/ledger | ✅ 已完成 |
| 明细账（明细分类账） | 账簿类 | /report/detail-ledger | ✅ 已完成 |
| 日记账（序时账） | 账簿类 | /report/journal | ✅ 已完成 |
| 成本计算单 / 成本报表 | 专项 | /cost/cost-sheet | ✅ 已完成（PHASE1-11） |
| 固定资产折旧表 | 专项 | /asset/list + /asset/{code} | ✅ 已完成（PHASE1-12） |
| 往来账龄分析表 | 专项 | /aging/receivable + /aging/payable | ✅ 已完成（PHASE1-13） |
| 存货收发存报表 | 专项 | /stock/movements + /stock/snapshot | ✅ 已完成（PHASE1-14） |

### 6.1 实现范围（2026-12-09 复核）

- 上表 12 类报表接口均已实现并返回数据；
- 利润表行次-科目映射已模板化（report_template 表）；
- 三大报表支持 CSV 导出（/report/export/{type}）；
- 现有 /report/* JSON 结构与旧版兼容。

### 6.2 一期增强项（设计待补，开发前先评审）

> 2026-12-10 范围确认：以下四项全部纳入一期 PHASE1-10；本节只登记范围，具体设计在开发前补齐并评审。

| 增强项 | 一期状态 | 设计状态 |
|--------|----------|----------|
| 资产负债表/现金流量表的多准则模板 | ⬜ 未实现 | ✅ 已设计（§7） |
| 同比/环比列 | ⬜ 未实现 | ✅ 已设计（§7） |
| Excel（xlsx）导出 | ⬜ 未实现（当前 CSV） | ✅ 已设计（§7） |
| 导出动作审计 | ⬜ 未实现 | ✅ 已设计（§7） |

## 七、一期报表增强设计（2026-12-11）

> 本节只定义方案与验收，开发前评审；不改变现有 /report/* 默认返回结构。

### 7.1 范围与非目标

| 纳入一期 | 不纳入一期 |
|----------|------------|
| 多准则模板（以 CAS 为默认，其他准则可配置） | 法定准则转换、税务调整、合并报表 |
| 同比/环比 | 历史数据重述、外币折算 |
| Excel（xlsx）导出 | 报表设计器、拖拽式自定义报表 |
| 导出动作审计 | 报表订阅/邮件推送 |

**多准则的边界**：只做“行次、取数口径、展示顺序”的模板化，不做两套准则之间的科目重分类和税务差异调整。IFRS 等模板由配置维护，系统不承诺自动符合外部审计要求。

### 7.2 数据模型

现有 report_template 保留，做增量迁移：

| 字段 | 类型 | 说明 |
|------|------|------|
| standard_code | varchar(32) | 准则编码，默认 CAS |
| parent_code | varchar(64) | 父行次，支持层级 |
| line_type | varchar(16) | HEADER / SUBJECT / CATEGORY / CASHFLOW / CALC |
| formula | varchar(1000) | 取数表达式；SUBJECT 时兼容 subject_codes |
| direction | tinyint | 1 正 / -1 反 |
| level | tinyint | 展示层级 |

唯一键从 report_code + line_code 调整为 standard_code + report_code + line_code。迁移时旧数据统一回填 CAS、SUBJECT，formula=subject_codes。

新增两张表：

| 表 | 用途 | 关键字段 |
|----|------|----------|
| report_standard | 准则字典 | code、name、status、sort |
| report_export_log | 导出审计 | id、report_type、period、standard_code、format、operator、ip、status、error_msg、created_at |

### 7.3 模板引擎

新增 ReportTemplateEngine，按 line_type 计算：

| 类型 | 取数 |
|------|------|
| HEADER | 不取数，只做分组标题 |
| SUBJECT | 按科目编码列表汇总净额（利润表） |
| CATEGORY | 按 account_subject.category + 科目前缀汇总（资产负债表） |
| CASHFLOW | 按 CASH_FLOW 辅助核算编码汇总（现金流量表） |
| CALC | 引用其他行次的加减表达式，如 operatingProfit = operatingRevenue - operatingCost |

CALC 只允许行次编码、数字、加減乘除和括号，禁止脚本/SpEL，避免注入。

取数顺序：

1. 找 standard_code + report_code 的有效模板；
2. 按 sort/level 计算；
3. 模板缺失或某行计算失败时，回退到现有硬编码逻辑；
4. 默认 CAS 模板不存在时，使用旧逻辑，保证现有接口不变。

### 7.4 多准则与响应

- 报表接口新增可选参数 standardCode，默认 CAS；
- CAS 模板行次编码复用现有 DTO 字段，旧字段不变；
- 非 CAS 或模板含自定义行次时，在响应中新增 lines 数组：
  - lineCode、lineName、level、amount、parentCode；
- 同时返回 standardCode、standardName；
- 模板管理接口按 standardCode 隔离，PUT 覆盖式保存同一准则的模板。

### 7.5 同比/环比

报表接口新增可选参数 compare：

| 值 | 基准期 |
|----|--------|
| 无 | 不计算 |
| YoY | 上年同月 |
| MoM | 上月 |

响应新增 comparison 对象：

| 字段 | 说明 |
|------|------|
| mode | YoY / MoM |
| basePeriod | 基准期间 |
| baseAvailable | 基准期是否有数据 |
| lines | lineCode、current、base、change、changeRate |

规则：

- change = current - base；
- changeRate = change / base，base 为 0 时返回 null；
- 基准期未结账/无数据：base=0、baseAvailable=false，不报错；
- 不做历史重述，基准期数据以当前库为准。

### 7.6 Excel 导出

现有 /report/export/{type} 增加 format 参数：

| format | 行为 |
|--------|------|
| csv（默认） | 保持现有 CSV 行为 |
| xlsx | Apache POI 生成工作簿 |

Excel 结构：

- Sheet1 报表：期间、准则、行次、金额、同比/环比列（如请求）；
- Sheet2 元数据：生成时间、操作人、报表类型、期间、准则、模板版本；
- 金额格式 #,##0.00；表头冻结；列宽自适应；
- 文件名：{reportType}-{period}-{standardCode}.xlsx；
- 单元格文本做 Excel 公式注入防护（= + - @ 开头加单引号）。

### 7.7 导出审计

- 每次导出写 report_export_log；
- 同时调用 AuditService.record("EXPORT_REPORT", ...)，记录报表类型、期间、准则、格式；
- 记录 operator（JWT）、ip、状态、错误信息；
- 审计写入失败不回滚导出，但必须记录 error 日志并落 status=LOG_FAILED；
- 提供只读查询：GET /report/export/logs?page=&size=，默认按时间倒序。

### 7.8 接口变更（新增，不破坏旧契约）

| 方法 | 路径 | 说明 |
|------|------|------|
| GET | /report/standards | 准则列表 |
| GET | /report/templates?reportCode=&standardCode= | 模板查询，standardCode 默认 CAS |
| PUT | /report/templates/{reportCode}?standardCode= | 模板保存，按准则隔离 |
| GET | /report/{type}?period=&standardCode=&compare= | 三大报表，新增可选参数 |
| GET | /report/export/{type}?period=&standardCode=&format= | csv/xlsx |
| GET | /report/export/logs?page=&size= | 导出审计查询 |

旧调用不传新参数时行为与 v3.15 完全一致。

### 7.9 验收标准

| 用例 | 预期 |
|------|------|
| 不传 standardCode | 默认 CAS，旧响应字段不变 |
| 切换 IFRS 模板 | 返回 IFRS 行次与 lines，CAS 模板不被修改 |
| 模板缺失/计算失败 | 回退旧逻辑，并记录 warn |
| YoY/MoM | comparison 的 change/changeRate 正确，基准缺失标记 baseAvailable=false |
| xlsx 导出 | 文件可打开，金额/期间/准则正确 |
| CSV 旧调用 | 与当前行为一致 |
| 导出审计 | report_export_log 与 audit_log 各一条，失败有状态 |
| 权限 | 导出/模板保存仅授权角色可操作（复用 RBAC） |

### 7.10 实施顺序与估算

| 步骤 | 内容 | 预估 |
|------|------|------|
| 1 | SQL 迁移、准则/模板/导出日志表 | 1 天 |
| 2 | 模板引擎 + 多准则 API + CAS 模板种子 | 1–1.5 天 |
| 3 | 同比/环比 | 1 天 |
| 4 | Excel 导出（POI） | 1 天 |
| 5 | 导出审计 + 查询接口 | 0.5 天 |
| 6 | 回归测试、API 文档、前端契约同步 | 1 天 |

合计约 5.5–6 人日；不包含前端页面开发。

---

## 八、变更记录

| 版本 | 日期 | 变更 |
|------|------|------|
| v1.0 | 2026-08-15 | 首版：三大报表与报表清单 |
| v1.1 | 2026-12-09 | 修正“账簿类未实现”的旧说明；补报表模板/CSV 导出；拆分“已实现类型”与“未实现增强项” |
| v1.2 | 2026-12-10 | 报表四项增强明确纳入一期；开发前先补设计 |
| v1.3 | 2026-12-11 | 完成多准则/同比环比/Excel/导出审计设计（§7） |
