# FE-2 报表运行与批处理对账 — 详细设计

> **文档 ID：** DOC-FE-2-REPORT-OPERATIONS-DETAILED-DESIGN
> **版本：** v1.1 · 2026-12-10
> **状态：** 活跃
> **维护人：** Kimi
> **阶段：** FE-2 · 报表运行与批处理对账迭代
> **阶段状态：** ✅ 已完成（代码与只读验收通过）
> **关联：** [总体设计](../design/FE-2-REPORT-OPERATIONS-DESIGN.md) · [测试报告](../test/FE-2-REPORT-OPERATIONS-TEST-REPORT.md)

---

## 一、代码结构

- `api/report.ts`：新增模板查询/保存与 Blob 导出，复用统一 request。
- `api/task.ts`、`types/task.ts`：对账运行和结果模型及 Map 适配。
- `views/accounting/ReportTemplatesView.vue`：模板加载、校验、覆盖保存确认。
- `components/accounting/ReportTemplateEditor.vue`：独立草稿编辑，避免直接修改查询结果。
- `views/accounting/BatchReconciliationView.vue`：运行选择、结果查询、手动对账。
- `components/accounting/ReconciliationRunTable.vue`、`ReconciliationResultTable.vue`：运行与结果展示。
- `utils/downloadBlob.ts`：对象 URL 下载与释放。

## 二、模板设计

模板行使用 `id/reportCode/lineCode/lineName/subjectCodes/sort/status`。查询适配蛇形和驼峰字段；行编码只读，项目名称、科目、排序和启用状态可编辑。保存前校验行编码、名称和正整数排序，确认后 PUT 完整数组；失败保留草稿，成功后重新查询。

## 三、CSV 下载

请求使用 `responseType: blob`，根据当前页签映射 `balance-sheet/income-statement/cash-flow`。若响应 Blob 为 JSON，则解析 Result 并抛出 ApiError，避免把业务错误保存成 CSV。下载文件名使用 `{reportType}-{period}.csv`；对象 URL 使用后释放。

## 四、批处理对账

首屏加载运行历史和选中运行的规则结果；默认选中最近一条。选择其他运行后以 runId 查询结果。手动执行有确认、loading、防重复提交和结果提示，成功后选中新 runId 并刷新历史与结果。task OpenAPI 已通过 `/docs/task/v3/api-docs` 提供并纳入 `npm run typegen:task`；`api/task.ts` 保留真实 Map 响应的运行时字段校验，生成类型用于记录服务契约。

## 五、测试设计

- 单测：模板 Map 适配、PUT 参数、CSV Blob、JSON 错误、对象 URL 下载、对账运行/结果和编辑器草稿。
- E2E：真实下载 CSV 并检查 BOM/内容，模板 10 行与保存取消，对账历史/4 条结果/指定 runId 查询与执行取消。
- 断言没有 PUT、跑批 POST 或下游服务直连，控制台无正常流程错误。

## 六、变更记录

| 版本 | 日期 | 变更 |
|---|---|---|
| v1.0 | 2026-12-10 | 建立报表运行与批处理对账详细设计 |
| v1.1 | 2026-12-10 | task 纳入 OpenAPI 类型生成，代码与只读验收完成 |
