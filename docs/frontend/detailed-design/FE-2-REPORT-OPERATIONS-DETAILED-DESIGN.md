# FE-2 报表运行与批处理对账 — 详细设计

> **文档 ID：** DOC-FE-2-REPORT-OPERATIONS-DETAILED-DESIGN
> **版本：** v2.0 · 2026-12-12
> **状态：** 活跃
> **维护人：** Kimi
> **阶段：** FE-2 · 报表运行与批处理对账迭代
> **阶段状态：** ✅ 已完成
> **关联：** [总体设计](../design/FE-2-REPORT-OPERATIONS-DESIGN.md) · [测试报告](../test/FE-2-REPORT-OPERATIONS-TEST-REPORT.md)

---

## 一、实现结构

- `api/report.ts`：CSV/XLSX Blob、覆盖率、导出日志和预算分页。
- `ReportCenterView.vue`：当前报表双格式下载。
- `ReportDeliveryView.vue`：quant-cas-v1 覆盖率指标/行明细和导出审计分页。
- `BudgetView.vue`：执行/差异 Tab、合计指标、科目明细和 ServerPagination。
- `BatchReconciliationView.vue`：运行选择、规则结果和手动对账。
- 旧 `ReportTemplatesView`、`ReportTemplateEditor` 和旧 PUT 调用已删除。

## 二、二进制与 Map 适配

`requestReportBinary` 统一处理 CSV/XLSX 的 responseType=blob 和 JSON 错误。覆盖率包含 templateId、行统计及 mapped/zeroFilled/value；导出日志包含 reportType、period、format、templateId、operator、status、ip、createdAt。金额使用 MoneyText，时间统一格式化。

## 三、预算与对账

预算使用生成的 BudgetPageResponse，保留 period/page/size/total 和三类合计；空结果展示真实空态。对账 task 已纳入 `typegen:task`，页面仍对 Map 响应做运行时校验；手动执行有确认、loading 和结果刷新，自动化只取消。

## 四、测试

单测覆盖双格式 Blob、JSON 错误、覆盖率、导出日志、预算参数和对账请求；E2E 实际下载 CSV/XLSX，检查 BOM/PK，查询覆盖率、导出记录、预算和对账，不产生写请求。

## 五、变更记录

| 版本 | 日期 | 变更 |
|---|---|---|
| v1.0 | 2026-12-10 | 建立报表运行与批处理对账详细设计 |
| v1.1 | 2026-12-10 | task 纳入 OpenAPI 类型生成，代码与只读验收完成 |
| v2.0 | 2026-12-12 | 完成正式 XLSX、只读模板覆盖、导出审计和预算设计 |
