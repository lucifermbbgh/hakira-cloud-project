# FE-6 实时风险与运营中心 — B0 数据底座只读切片测试报告

> **文档 ID：** DOC-FE-6-REALTIME-RISK-OPERATIONS-TEST-REPORT
> **版本：** v1.6 · 2026-12-29
> **状态：** 活跃
> **维护人：** Kimi
> **阶段：** FE-6 · 实时风险与运营中心
> **阶段状态：** 🚧 进行中（B0 数据底座只读切片通过；其他实时风险与公告能力待实现）
> **关联：** [总体设计](../design/FE-6-REALTIME-RISK-OPERATIONS-DESIGN.md) · [详细设计](../detailed-design/FE-6-REALTIME-RISK-OPERATIONS-DETAILED-DESIGN.md) · [PHASE3-02 后端报告](../../test/phase3/PHASE3-02-DATA-STREAM-BATCH-PLATFORM-TEST-REPORT.md)

---

## 一、验收范围与结论

本次仅验收 `/realtime/bigdata`「数据底座运行状态」只读切片，不宣称 FE-6 全部完成。页面已提供真实 B0 运行复核入口，无启动、回放、取消、处置或其他业务写按钮。

- LIVE 作业、checkpoint No/时间/年龄、心跳和 stale 状态。
- 各 jobCode 最新 attempt；LIVE 单独使用 `stream/runs?status=RUNNING`，避免把最新 REPLAY/CANCELLED 误当成当前作业。
- DLQ 状态筛选、真实 total、拒绝原因、事件证据及验收测试标识。
- 快照 asOf、rowCount、checksum、qualityStatus、状态、来源引用与血缘。
- 质量规则、严重度、检查/失败计数和详情。
- pipeline 运行状态、attempt、dataCutoff、triggeredBy，以及逐次 attempts、输出快照和 metrics。
- PHASE3-02 后端验收报告链接。

## 二、实现文件

- `frontend/src/api/bigdata.ts`：B0 运行时模型、列表适配和真实参数。
- `frontend/src/views/realtime/BigDataOperationsView.vue`：四个只读视图及 pipeline/快照详情抽屉。
- `frontend/src/router/routes.ts`、`frontend/src/components/layout/AppSidebar.vue`：`实时运营 → 数据底座`入口。
- `frontend/src/utils/statusMaps.ts`：快照 PUBLISHED 状态展示。
- `frontend/tests/unit/bigdata.spec.ts`：4 条 API 与适配测试。
- `frontend/tests/e2e/bigdata-operations.spec.ts`：真实网关专项验收。
- `frontend/tests/unit/router.spec.ts`、`frontend/tests/e2e/sidebar-navigation.spec.ts`：新路由和菜单排他展开回归。

## 三、真实网关验收

专项 E2E 使用 admin 登录并直接读取 9000 的真实 JSON，对照页面与详情，不使用 Mock 数据或业务写操作：

| 验收点 | 结果与证据 |
|---|---|
| LIVE/checkpoint | 页面显示实际 LIVE runId、checkpointNo、checkpoint/heartbeat 时间与新鲜度 |
| 最新 attempt | 最新 REPLAY/CANCELLED 与 LIVE 分开显示，未混淆当前运行状态 |
| DLQ | 页面 total 与接口一致，拒绝原因、TEST 标识、状态及处置字段正确 |
| 快照 | checksum、qualityStatus、asOf、rowCount 与接口一致；血缘抽屉显示 DERIVED_FROM/AGGREGATES |
| 质量 | 规则、严重度、checkedCount/failedCount、detail 与真实响应一致 |
| 日终账本 | runId、status、attempt、dataCutoff 正确；详情行数与 attempts 数组一致，输出快照正确 |
| 报告入口 | B0 验收报告链接指向 GitHub 的 PHASE3-02 测试报告 |
| 安全边界 | 业务写请求、下游端口直连、console/page error 均为 0 |

截图：`frontend/test-results/bigdata-operations.png`。

## 四、自动化与健康门禁

- `npm run typecheck`：通过。
- `npm run test:unit`：29 个文件，**86/86 通过**。
- `npm run build`：通过，2434 个模块，仅有主包和 BaseChart 分包体积提示。
- `npm run test:e2e`：**20/20 通过**，包含 B0、买卖真实分页、中文退出模板、NOT_CLOSED 禁用、账户实现盈亏、正持仓 asOf、NEXT_OPEN、Decision 360、动态饼图及原有全部真实网关回归。
- `python3 scripts/docker-healthcheck.py`：**全部通过**。`GET /chain/verify` 为 valid=true（31 区块、753 记录、471 匹配凭证）；近 10 分钟错误日志为 0，B0/B1/B2 LIVE 均 RUNNING，checkpoint=33。B0 只读页面与前端 20/20 E2E 均正常。
- `bash scripts/doc-lint.sh`：0 错误、3 警告（后端 `file/phase48_quant_exit_decision.sql`、`file/phase49_quant_bank_industry.sql`、`file/phase50_quant_intraday_exit.sql` 未登记目录约定，由后端处理）。
- `git diff --check`：通过。

## 五、未验收与后续边界

- 未执行启动、取消、回放、daily-close、DLQ 处置等写操作，不能据此宣称管理写链路通过。
- 页面加载年龄以本次加载数据计算，不包含持续轮询和 SLA 压测。
- B1 实时账簿风控/交易复核、B2 持仓行情与公告、A5 处置、今日决策台完整卡片和自动日跑编排均未在本切片验收。

## 六、变更记录

| 版本 | 日期 | 变更 |
|---|---|---|
| v1.0 | 2026-12-26 | B0 数据底座只读切片：API、页面、真实 E2E、全量回归与健康检查通过 |
| v1.1 | 2026-12-29 | 回归更新为 69 单测、15 E2E；Nacos/quant 旧异常已滚出窗口，B2 Flink JDBC `wait_timeout` 使全栈健康门禁未通过 |
| v1.2 | 2026-12-29 | 回归更新为 73 单测、16 E2E；Nacos 反复重启及三个 LIVE 未运行使全栈健康门禁仍未通过 |
| v1.3 | 2026-12-29 | 目录/独立详情与候选抽屉结构改造通过 73 单测、16 E2E；后端健康阻塞单独记录 |
| v1.4 | 2026-12-29 | 现金概览与 SELL 独立档案通过真实验收；78 单测、17/18 E2E，链上期间哈希校验待后端 |
| v1.5 | 2026-12-29 | 回归更新为 83 单测、18/19 E2E；近期错误日志恢复为 0，链上与三个 LIVE 健康门禁仍未通过 |
| v1.6 | 2026-12-29 | 回归更新为 86 单测、20/20 E2E；链上 valid=true、三个 LIVE RUNNING，健康检查全部通过 |
