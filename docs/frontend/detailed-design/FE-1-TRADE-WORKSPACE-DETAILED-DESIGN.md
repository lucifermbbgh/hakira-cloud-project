# FE-1 交易工作台 — 详细设计

> **文档 ID：** DOC-FE-1-TRADE-WORKSPACE-DETAILED-DESIGN
> **版本：** v3.2 · 2026-12-26
> **状态：** 活跃
> **维护人：** Kimi
> **阶段：** FE-1 · 一期交易工作台与二期交易域扩展
> **阶段状态：** ✅ 二期交易前端与部署健康检查全部通过
> **关联：** [总体设计](../design/FE-1-TRADE-WORKSPACE-DESIGN.md) · [测试报告](../test/FE-1-TRADE-WORKSPACE-TEST-REPORT.md)

---

## 一、模块边界

- `api/trade.ts`：账户、持仓、订单、盈亏、对账及交易写操作。
- `api/strategy.ts`：策略列表/详情/equity/fills/decisions 与运营概览/日志。
- `api/market.ts`：行情标的、日线/分钟线、任务与数据集。
- `api/portfolio.ts`：组合、限额、再平衡、风险评估和告警。
- `api/chain.ts`：链验证、区块和对账历史。
- `stores/tradeAccount.ts`：共享账户列表与 selectedAccountId。
- `api/quant.ts`：行业/指标/规则/运行与决策/预览/复盘模型；quant OpenAPI 网关入口暂缺，按真实响应运行时适配。
- `components/quant/`：QuantCatalog、QuantRuleEditor、QuantRunDashboard、QuantDecisionReview；规则与决策写操作需 QUANT_MANAGE，自动化只读。
- 量化研究使用左侧四个子菜单和独立路由，`QuantResearchView` 按 `route.meta.quantTab` 渲染对应组件；`selectedRuleId/selectedRunId` 在同一组件内共享，运行跳转携带 runId。业务域使用菜单，决策详情等局部工作模式继续使用页签。

## 二、真实契约适配

策略列表使用驼峰汇总列；详情 summary/window 内保留 snake_case 数据，通过显式读取映射为页面指标。equity 使用 date/strategyNav/benchmarkNav/exposure；fills 和 decisions 分接口按需加载。订单增加 filledAmount/avgFillPrice/remainingQty/price/tif/source/strategy/portfolioId/rejectReason/updatedAt。持仓增加 accountId/qtyAvailable/costPrice。

## 三、写操作模型

订单创建 `{accountId,code,side,qty,orderType,price,tif,tradeDate}`；改单 `{price?,qty?}`；撮合 `{tradeDate,accountId,participationRate}`；解锁 `{tradeDate,accountId}`；开户 `{accountId,name,initialCash}`。所有请求走统一 request，权限不足 HTTP 200/resultCode=1 由 ApiError 展示。

## 四、只读工作台

行情页默认检索 510300 并查询近 120 日前复权日线；策略详情首屏绩效与净值，成交/决策 Tab 按需加载；组合页选择组合后并发详情/再平衡/风险，告警独立限量；链页首屏 verify 与区块分页，对账历史按 limit。

量化决策列表与 stats 并发加载，详情只在选择决策时加载，预览只在点击生成后加载。列表使用限量查询，不伪造分页；详情保留买前排名、分数、目标权重、计划数量和预估金额，预览展示汇总与逐项假设费后收益/止损止盈，复盘展示汇总和 `detail.items` 逐股成交收益。stats 的 `profitFactor=null` 显示 `--`，比率统一百分号格式化。

复盘只汇总 `trade_order.strategy=decisionId` 的成交，要求 BUY/SELL 总股数相等。决策写操作通过统一 `request` 发送，权限失败与业务错误沿用 Result 错误提示；真实 E2E 仅查询两个既有样例并打开/取消创建弹窗，不新增真实决策或买卖单。

## 五、测试

单测覆盖策略/订单/账户参数、Map 适配和权限错误透传；决策专项覆盖筛选参数、详情嵌套 review、预览汇总/逐项、stats 及四个写接口请求契约。E2E 验证真实 7 run、净值图、2 账户切换、部分成交字段、行情、组合、运营与链验证，写操作仅打开弹窗后取消。

量化运行 E2E 从真实详情响应读取 avgScore，避免将后续重算产生的可变指标硬编码；决策 E2E 以真实样例验收买前报告、复盘与 T+1 预览，并断言业务写请求、下游直连和浏览器异常均为 0。

## 六、变更记录

| 版本 | 日期 | 变更 |
|---|---|---|
| v1.0–v1.1 | 2026-12-12 | 一期交易工作台详设与验收 |
| v2.0 | 2026-12-22 | 二期 API、共享账户、写权限与只读工作台详设 |
| v3.0 | 2026-12-23 | 量化行业/指标/规则/运行与 Docker 部署详设 |
| v3.1 | 2026-12-24 | 决策/预览/复盘运行时适配与只读验收设计 |
| v3.2 | 2026-12-26 | 量化研究子菜单路由、quantTab 渲染和导航测试设计 |
