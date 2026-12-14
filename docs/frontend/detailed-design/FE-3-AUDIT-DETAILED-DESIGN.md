# FE-3 审计中心 — 详细设计

> **文档 ID：** DOC-FE-3-AUDIT-DETAILED-DESIGN
> **版本：** v2.0 · 2026-12-12
> **状态：** 活跃
> **维护人：** Kimi
> **阶段：** FE-3 · 审计中心
> **阶段状态：** ✅ 已完成
> **关联：** [总体设计](../design/FE-3-AUDIT-DESIGN.md) · [测试报告](../test/FE-3-AUDIT-TEST-REPORT.md)

---

## 一、模块结构

```text
src/
├── api/audit.ts
├── types/audit.ts
├── views/audit/
│   ├── AuditDashboardView.vue
│   ├── FindingListView.vue
│   ├── RuleCatalogView.vue
│   ├── AuditRunsView.vue
│   ├── AuditTraceView.vue
│   └── AuditLogsView.vue
└── components/audit/
    ├── AuditStatsCards.vue
    ├── AuditTrendChart.vue
    ├── FindingTable.vue
    ├── AckDialog.vue
    ├── RuleCatalog.vue
    ├── AuditRunTable.vue
    ├── TraceTimeline.vue
    └── AuditLogTable.vue
```

同时修改路由、侧边栏、状态映射、业务样式和凭证详情页；不新增 npm 依赖。

## 二、API 与页面模型

`api/audit.ts` 提供以下方法，全部调用统一 `request<T>()`：

| 方法 | 职责 |
|---|---|
| `getAuditStats()` | 获取并适配看板统计 |
| `getAuditRules()` | 获取规则目录并转换蛇形字段和 enabled |
| `getAuditFindings(params)` | 按 status、limit 获取命中 |
| `ackFinding(findingId, params)` | 以 query 传递处置状态和备注 |
| `runAuditRules()` | 手动执行全部规则并适配本轮统计 |
| `getAuditRuns(limit)` | 获取最近跑批 |
| `getAuditTrace(entryId)` | 获取生成类型定义的追溯响应 |
| `getAuditLogs(params)` | 获取日志分页并补齐 PageResult 默认值 |

页面模型包括 `AuditStats`、`AuditRule`、`AuditFinding`、`AuditRun`、`AuditRunResult` 和筛选类型。Map 响应先经 `expectRecord`/`expectRecordArray` 校验，再读取字段；规则、命中等数据库返回的蛇形字段与 camelCase 均可消费。

## 三、真实契约适配

| 数据 | 适配规则 |
|---|---|
| 规则 | `rule_code/rule_name/entity_type` 转为 `ruleCode/ruleName/entityType`，`enabled` 转布尔 |
| 命中 | `finding_id/rule_code/rule_name/entity_type/entity_id/first_seen/last_seen/ack_by/ack_time/ack_note` 转驼峰 |
| 统计 | 读取 totalFindings、openFindings、statusCounts、openBySeverity、openByRule、trend、lastRun、recentRuns |
| 跑批 | 读取 runId、ruleCount、hitCount、newCount、startTime、endTime、status、errorMsg；时间支持 ISO T |
| 处置状态 | OPEN 可转为 ACK、FALSE_POSITIVE、RESOLVED |
| 跑批状态 | DONE 为成功，PARTIAL 为部分失败，FAILED 为失败 |
| 金额与 ID | 金额兼容 string/number 并走 MoneyText；雪花 ID 不保留为 JS number |

## 四、页面行为

### 4.1 看板

首屏只请求 `/audit/stats`，由同一响应渲染指标、图表和最近跑批，避免重复请求。趋势和分布无数据时显示空态，不绘制虚假零值序列。手动跑批确认后禁用按钮；完成后展示规则数、命中数和新增数，PARTIAL 使用警告提示，最后重新加载统计。

### 4.2 命中与处置

状态筛选和 limit 同步 URL，查询时只发送接口已有参数。列表显示规则、严重度、实体、详情、首次/最近命中和状态。OPEN 行可打开处置弹窗；弹窗提交 query 参数，返回 1 视为成功，返回 0 提示未更新。成功后同时刷新当前列表；看板在下次进入时重新取数。

### 4.3 规则与跑批

规则目录只读，按严重度和编码展示，不提供伪造的启停操作。跑批页使用 limit 限量查询，不显示服务端分页；时间使用 `formatDateTime`，错误信息缺失显示 `--`。

### 4.4 追溯与日志

追溯页监听 entryId 参数变化并重新加载，依次展示凭证头、分录与辅助核算、movements 空态或表格。凭证详情增加命名路由跳转。日志页使用 `/audit/logs/page` 和 `ServerPagination`，页码、页大小同步 URL，翻页后回到表格顶部。

## 五、错误与状态

- 首次加载使用 Skeleton；请求失败使用 DataState 错误与重试；成功但无数据使用 Empty。
- 写操作失败保留弹窗和输入，成功后才关闭；重复点击由 loading 禁止。
- 401 由现有拦截器统一处理，页面不另行保存 token。
- 图表组件在数据清空时显示空态，ECharts 实例仍按既有封装销毁。

## 六、测试设计

- 单元测试覆盖 Map 适配、状态映射、API query 参数、处置返回 0/1、路由认证和弹窗交互。
- Playwright 真实访问看板、规则、命中、跑批、日志和追溯，验证只读响应、空态、分页及 9000 请求边界。
- 跑批只打开确认框后取消；处置通过 Mock 单元测试，不调用真实 POST。
- 全量执行类型检查、单元测试、生产构建和 E2E，结果写入测试报告。

## 七、变更记录

| 版本 | 日期 | 变更 |
|---|---|---|
| v1.0 | 2026-12-08 | 建立 FE-3 API、组件、状态和测试详细设计 |
| v1.1 | 2026-12-08 | 实现与只读验收完成；保留真实跑批和处置人工验收差距 |
| v2.0 | 2026-12-12 | 真实跑批与 ACK 人工验收通过，FE-3 完成 |
