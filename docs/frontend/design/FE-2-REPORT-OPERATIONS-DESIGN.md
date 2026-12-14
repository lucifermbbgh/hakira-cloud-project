# FE-2 报表运行与批处理对账 — 总体设计

> **文档 ID：** DOC-FE-2-REPORT-OPERATIONS-DESIGN
> **版本：** v2.0 · 2026-12-12
> **状态：** 活跃
> **维护人：** Kimi
> **阶段：** FE-2 · 报表运行与批处理对账迭代
> **阶段状态：** ✅ 已完成
> **关联：** [前端进度](../README.md) · [API 文档](../../design/API-DOCUMENT.md)

---

## 一、目标与重设计

报表中心同时提供轻量 CSV 和正式 XLSX；旧行模板编辑不符合 quant-cas-v1 的后端管理职责，因此改为只读“模板覆盖与导出记录”。预算以执行和差异两个视图提供真实分页，批处理对账保持独立运行工作台。

## 二、页面与接口

| 路由 | 页面 | 接口 |
|---|---|---|
| `/accounting/reports` | 报表中心 | `/report/export/{type}`、`/report/render/{type}` |
| `/accounting/report-delivery` | 模板覆盖与导出记录 | `/report/render/coverage`、`/report/export/logs` |
| `/accounting/report-templates` | 历史入口 | 重定向 report-delivery |
| `/accounting/budget` | 预算执行/差异 | `/budget/query/page`、`/budget/variance/page` |
| `/accounting/reconciliation-runs` | 批处理对账 | `/task/reconciliation/run/runs/results` |

## 三、边界

- 正式模板由后端 quant-cas-v1 管理，前端不调用旧模板 PUT。
- XLSX/CSV 均为 Blob；业务错误 JSON 不得下载成报表文件。
- 覆盖率保留未映射和空值，不伪造金额；导出记录使用真实分页。
- 自动化不执行模板、预算或对账写操作，不直连 task 8086。
- 多准则、同比/环比和大数据平台不在本次范围。

## 四、验收

CSV BOM 和 XLSX ZIP 头正确，覆盖率与导出日志真实展示，预算两个分页接口可用，对账历史/结果/执行取消通过，全部前端回归通过。

## 五、变更记录

| 版本 | 日期 | 变更 |
|---|---|---|
| v1.0 | 2026-12-10 | 建立报表模板、CSV 导出和批处理对账总体设计 |
| v1.1 | 2026-12-10 | 后端修复后完成代码与只读验收 |
| v2.0 | 2026-12-12 | 重设计正式 XLSX、模板覆盖/导出记录和预算分页 |
