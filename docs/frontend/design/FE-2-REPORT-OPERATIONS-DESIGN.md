# FE-2 报表运行与批处理对账 — 总体设计

> **文档 ID：** DOC-FE-2-REPORT-OPERATIONS-DESIGN
> **版本：** v1.1 · 2026-12-10
> **状态：** 活跃
> **维护人：** Kimi
> **阶段：** FE-2 · 报表运行与批处理对账迭代
> **阶段状态：** ✅ 已完成（代码与只读验收通过）
> **关联：** [前端进度](../README.md) · [API 文档](../../design/API-DOCUMENT.md)

---

## 一、目标

在既有会计工作台之上补充报表模板维护、三大报表 CSV 下载和批处理对账，使用 2026-12-10 后端新增真实接口，不改变既有凭证与报表查询语义。

## 二、范围

### 做

- 利润表模板：行编码、项目名称、取数科目、排序、启用的查看与编辑；覆盖式保存前二次确认。
- 报表中心：按当前页签和会计期间下载资产负债表、利润表或现金流量表 CSV。
- 批处理对账：运行历史、指定运行规则结果、手动执行确认与结果刷新。
- Map 和 task 响应运行时适配，加载、空态、错误、金额和时间统一展示。

### 不做

- 多准则、同比/环比、Excel、导出审计、Flowable 和大数据平台。
- 自动化不执行模板 PUT 或对账跑批 POST，不制造业务异常。
- 不新增 npm 依赖，不直连 task 8086。

## 三、页面与路由

| 路由 | 页面 | 能力 |
|---|---|---|
| `/accounting/reports` | 报表中心 | 当前报表 CSV 下载、模板管理入口 |
| `/accounting/report-templates` | 报表模板管理 | 利润表模板编辑与覆盖保存 |
| `/accounting/reconciliation-runs` | 批处理对账 | 运行历史、规则结果、手动对账 |

两个新页面加入会计核算菜单，均继承认证守卫。

## 四、接口映射

| 能力 | 方法与路径 | 契约说明 |
|---|---|---|
| 模板查询 | `GET /report/templates?reportCode=INCOME_STATEMENT` | List<Map>，当前 10 行 |
| 模板保存 | `PUT /report/templates/{reportCode}` | 数组覆盖保存，返回行数 |
| CSV 下载 | `GET /report/export/{reportType}?period=` | Blob、UTF-8 BOM、Content-Disposition |
| 对账历史 | `GET /task/reconciliation/runs` | 最近运行列表 |
| 对账结果 | `GET /task/reconciliation/results?runId=` | 不传 ID 查最近一次 |
| 手动对账 | `POST /task/reconciliation/run` | 只写对账记录，不改会计凭证 |

## 五、验收标准

- 模板 10 行真实展示，编辑不直接修改源数据，保存确认可取消。
- 三类报表使用当前期间下载 CSV，错误 JSON 不得保存成 CSV 文件。
- 对账历史可选择，结果按 runId 刷新，当前 4 条规则结果可见。
- 自动化无模板保存和对账跑批写请求，无下游端口直连。
- 类型检查、单元测试、生产构建、全部 E2E 和文档校验通过。

## 六、变更记录

| 版本 | 日期 | 变更 |
|---|---|---|
| v1.0 | 2026-12-10 | 建立报表模板、CSV 导出和批处理对账总体设计 |
| v1.1 | 2026-12-10 | 后端修复后完成代码与只读验收 |
