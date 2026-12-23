# FE-1 交易工作台 — 测试报告

> **文档 ID：** DOC-FE-1-TRADE-WORKSPACE-TEST-REPORT
> **版本：** v3.3 · 2026-12-23
> **状态：** 活跃
> **维护人：** Kimi
> **阶段：** FE-1 · 一期交易工作台与二期交易域扩展
> **阶段状态：** ✅ 二期交易前端与部署健康检查全部通过
> **关联：** [总体设计](../design/FE-1-TRADE-WORKSPACE-DESIGN.md) · [详细设计](../detailed-design/FE-1-TRADE-WORKSPACE-DETAILED-DESIGN.md)

---

## 一、二期真实功能验收

| 用例 | 结果 |
|---|---|
| 策略列表与筛选 | 7 个真实 run（6 BACKTEST + 1 PAPER）展示 |
| 策略详情 | 绩效、120 日净值/基准曲线、13 条成交、31 条决策正常 |
| 多账户 | 2 个账户；SIM-ACCT-02 显示 19,400 股 510300，T+1 可卖 0 |
| 委托执行 | 扩展金额/均价/余量列、详情抽屉、下单/改单/撮合弹窗与权限控制正常 |
| 行情研究 | 510300 标的检索、前复权日线、采集任务与数据集正常 |
| 组合与风控 | PF-001 目标/当前权重、再平衡、风险评估和告警正常 |
| 运营与存证 | 运营概览/日志正常；链 valid=true，15 区块、315 记录全匹配 |
| 截图复核 | `test-results/phase2-strategy.png` 正常 |

## 二、最终自动化

- 五服务 `npm run typegen`：通过。
- `typecheck`：通过。
- Vitest：14 个文件、43/43 用例通过。
- 生产构建：通过，2370 模块，仅主包/BaseChart 体积提示。
- Playwright：9/9 真实网关 E2E 通过；含 2 条二期专项、侧边栏排他展开/滚动和饼图图例不重叠专项。
- 自动化业务写操作、下游端口直连、控制台/page error：均为 0。
- `doc-lint` 与 `git diff --check`：通过。

当前 dev 没有 NEW/PARTIALLY_FILLED 委托，部分成交字段和下单/改单/撤单/撮合/解锁/开户由单测验证；E2E 仅打开并取消写弹窗，不宣称真实写链路已执行。

## 三、部署健康检查复核（2026-12-23）

### 3.1 task JDBC SSL 阻塞已解除

DeepSeek 在 PHASE2-15 / commit `63dd77c0` 为 task JDBC URL 补充 `useSSL=false` 并重建容器。Kimi 独立复跑确认：近 10 分钟应用/采集日志 ERROR/Exception 为 0，网关登录、订单查询、链校验和 collector 调度正常。原 `closing inbound before receiving peer's close_notify` 阻塞已关闭，不再作为当前问题。

### 3.2 行情盘前时间窗口已修复

DeepSeek 已调整健康检查：17:35 采集前按上一已结算交易日，采集后按当天。Kimi 最终复跑全部通过：8 应用/采集容器、5 基础设施容器、近 10 分钟日志、网关、订单、链校验、行情与 collector 均为 OK；行情明确显示 2026-12-22 且符合采集前口径。

前端完整回归再次执行：43/43 单测、构建、9/9 E2E 全部通过。

### 3.3 持仓饼图数据口径复核

SIM-001 返回 10 行，饼图和图例仅使用 8 行正市值数据，159949 与 588000 两条零市值记录被排除。圆心总市值 181,260.70，图例包含名称/市值/占比，扇区与图例复用同一百分比；日期来自 DAILY 数据集最大 dateTo=2026-12-22。全零数组直接显示既有空态，不再绘制等分饼图。截图：`test-results/position-distribution.png`。

### 3.4 量化研究与 Docker 前端验收

量化研究真实验证 7 行业节点、79 成员、9 指标、单股 9 指标值、TRIGGER/SCORE 规则编辑器、SCORE 79 行结果与 TopN 10 行、逐项 value/percentile 明细；未保存或运行规则，写请求为 0。截图：`test-results/quant-research.png`。

前端新增多阶段 Dockerfile、Nginx SPA 配置并加入统一 Compose。`hakira_ledger_frontend` healthy，5173 登录与 `/quant/research` 直接访问均 200，统一项目 running(15)。全量 47/47 单测、生产构建、10/10 E2E 在该容器前端上通过。生产登录不预填密码，E2E 已改为显式填写测试账号。

## 四、变更记录

| 版本 | 日期 | 变更 |
|---|---|---|
| v1.0–v2.0 | 2026-12-12 | 一期交易工作台计划、实现与验收 |
| v3.0 | 2026-12-22 | 二期功能与 7 条 E2E 通过；记录 task SSL 健康检查阻塞 |
| v3.1 | 2026-12-23 | task SSL 修复独立复核通过；记录健康检查盘前行情时间窗口问题 |
| v3.2 | 2026-12-23 | 健康检查全绿；饼图正市值过滤、数字与行情日期验收通过 |
| v3.3 | 2026-12-23 | 量化研究可视化与 Docker Nginx 前端验收通过 |
