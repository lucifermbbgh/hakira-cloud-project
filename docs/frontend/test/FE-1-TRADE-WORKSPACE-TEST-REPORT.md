# FE-1 交易工作台 — 测试报告

> **文档 ID：** DOC-FE-1-TRADE-WORKSPACE-TEST-REPORT
> **版本：** v3.7 · 2026-12-29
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

### 3.5 量化决策与复盘验收（2026-12-24）

量化研究第 4 页签「决策与复盘」已在 Docker Nginx 前端上通过真实网关验收：

- 决策列表返回 2 条真实记录，展示决策 ID、日期、规则/版本、账户、预算、状态与创建时间；账户/日期/状态筛选与独立统计区间参数由单测覆盖。
- CLOSED 样例 `QD-20261223225038781576`（SIM-QTEST-01）展示 10 条买前项和 6 条逐股复盘；买入 53,123.00、卖出 53,285.00、费用 87.70、净盈亏 74.30、净收益 0.14%、超额收益 1.00%，委托 13、成交 12。
- CONFIRMED 样例 `QD-20261223224905901357`（SIM-001）的 2026-12-23 T+1 预览展示 10 条逐项记录；开盘止损 0、盘中止损 0、止盈 3，并展示假设费后收益与逐项信号。
- stats 展示决策 2 / 已复盘 1、胜率 100.00%、累计净盈亏 74.30、累计费用 87.70、平均净收益 0.14%、平均超额收益 1.00%、空 Profit Factor 和最大回撤。
- 创建弹窗仅打开后取消；决策创建/确认/取消/复盘请求契约仅做 Mock 单测，未执行真实决策写操作，未新增买卖单。业务写请求、9045 等下游直连、console/page error 均为 0。
- 截图 `test-results/quant-decisions.png` 已复核，金额、比率和逐股表格无重叠。旧量化运行用例改为从真实详情响应读取 avgScore，不再硬编码历史计算结果。
- 最终回归：类型检查通过，16 个单测文件 51/51 用例通过，生产构建通过（2381 模块），11/11 E2E 通过。

### 3.6 健康门禁复核

首次健康检查捕获 00:08 Nacos 重启产生的 gRPC 连接拒绝旧日志，以及 E2E 快速导航的客户端断连旧日志。Nacos 容器退出码为 0、`OOMKilled=false`，随后重连恢复，具体重启触发者未确认。未重启服务、清理日志或缩短检查窗口。

保持服务运行并等待旧日志自然退出默认 10 分钟窗口后，复跑 `python3 scripts/docker-healthcheck.py` 全部通过：9/9 应用与采集、5/5 基础设施运行，近 10 分钟 ERROR/Exception 为 0；登录、169 条委托查询、7 个行业节点、链 `valid=true`（19 区块、359 记录、165 匹配凭证）、行情 2026-12-23 和 collector 调度均正常。`hakira_ledger_frontend` 保持 healthy。

### 3.7 账户现金概览（2026-12-29）

- `PositionsView.vue` 在账户选择器下增加全宽 `AccountCashOverview.vue`，复用真实 `GET /trade/account?accountId=`，以 `cashAvailable` 为主卡，配合同账户 `totalEquity/marketValue/unrealizedPnl`；辅助展示 `initialCash/positionCost/positionCount`。
- 切账户先清空上一账户数据，再并行查询资金与持仓；资金和持仓分别 loading/error/retry，空仓仍显示现金，`cashAvailable=0` 显示 0.00，不把 initialCash 或 cash 误当 cashAvailable。
- 真实 `SIM-QTEST-01` 响应与页面金额、持仓数逐项一致；新增 2 条组件单测和 1 条真实 E2E，截图 `frontend/test-results/account-cash-overview.png`。
- 本轮 26 个单测文件 78/78 通过；全量 E2E 17/18，通过现金、SELL、决策等场景，唯一失败为后端 `202612@OPEN` 期间存证哈希不一致，未据此宣称全栈健康。

### 3.8 账户累计已实现盈亏（2026-12-29）

- `TradeDashboardView.vue` 新增 `AccountRealizedPnlCard.vue`，使用同一账户的 `/trade/pnl/daily`，默认截至今天，支持自定义区间与一键回到截至今日。
- 卡片以 Decimal 分别汇总累计已实现净盈亏、累计费用、已实现毛盈亏和记录天数；查询区间与实际首末记录日分开，空记录使用空态，不伪造 0。
- 明确该口径不含持仓浮动盈亏，也不与决策复盘样本盈亏相加。真实 SIM-QTEST-01 截至 12-29 为净盈亏 187.32、费用 1651.91；12-01～17 为净盈亏 284.11、费用 1457.12。
- 新增 2 条组件单测和真实 `account-realized-pnl.spec.ts`，已验证截至今日与指定区间；截图 `account-realized-pnl-dashboard.png`、`decision-pnl-separated.png`。

### 3.9 正持仓与最新日线估值（2026-12-29）

- `PositionTable.vue` 在展示层过滤 quantity<=0 或空数量，防止兼容响应重新出现零持仓行；新增 2 条组件单测。
- 真实 SIM-QTEST-01 返回 20 行正数量持仓，与 `/trade/account` 的 positionCount=20 一致；市值 303,514.00、浮动盈亏 +1,733.77、总权益 2,001,921.09 均以接口动态断言为准，不写死后续读数。
- 持仓页与驾驶舱显示“最新可用日线收盘”及 DAILY 数据集最大 dateTo asOf，日期加载失败有提示和重试。
- 真实 `account-cash-overview.spec.ts` 已核对正数量、行数、positionCount 和 asOf；动态饼图继续按实际市值和占比验收。
- 委托/成交沿用真实分页；操作流水因接口仅支持 limit，收敛为最近 50 条与表格内部滚动，明确无 total，不伪造页码。

## 四、变更记录

| 版本 | 日期 | 变更 |
|---|---|---|
| v1.0–v2.0 | 2026-12-12 | 一期交易工作台计划、实现与验收 |
| v3.0 | 2026-12-22 | 二期功能与 7 条 E2E 通过；记录 task SSL 健康检查阻塞 |
| v3.1 | 2026-12-23 | task SSL 修复独立复核通过；记录健康检查盘前行情时间窗口问题 |
| v3.2 | 2026-12-23 | 健康检查全绿；饼图正市值过滤、数字与行情日期验收通过 |
| v3.3 | 2026-12-23 | 量化研究可视化与 Docker Nginx 前端验收通过 |
| v3.4 | 2026-12-24 | 量化决策、T+1 预览与复盘验收；51 单测、11 E2E 与健康门禁通过 |
| v3.5 | 2026-12-29 | 持仓账户现金概览通过真实接口与 E2E；SELL 独立档案通过，链上期间哈希校验待后端 |
| v3.6 | 2026-12-29 | 驾驶舱增加截至今日/区间账户已实现盈亏总卡；真实汇总与复盘样本口径分离并通过专项 E2E |
| v3.7 | 2026-12-29 | 持仓表格过滤零/空数量，持仓页与驾驶舱标明最新日线收盘及 DAILY asOf；真实 20 行正持仓与 positionCount 一致 |
