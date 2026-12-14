# FE-1 交易工作台完善 — 详细设计

> **文档 ID：** DOC-FE-1-TRADE-WORKSPACE-DETAILED-DESIGN
> **版本：** v1.1 · 2026-12-12
> **状态：** 活跃
> **维护人：** Kimi
> **阶段：** FE-1 · 交易工作台完善
> **阶段状态：** ✅ 已完成
> **关联：** [总体设计](../design/FE-1-TRADE-WORKSPACE-DESIGN.md) · [测试报告](../test/FE-1-TRADE-WORKSPACE-TEST-REPORT.md)

---

## 一、实现结构

- 扩展 `api/trade.ts`：账户总览、每日盈亏、成交/委托分页和对账明细模型。
- 将 `FillsPlaceholderView` 替换为真实 `TradeFillsView`，新增 `TradeOrdersView`。
- 新增成交/委托共享分页表格与筛选区，筛选条件同步 URL。
- 驾驶舱通过账户 ID 并发获取账户总览、持仓、对账和每日盈亏；总权益直接取 `totalEquity`。
- 每日对账增加明细表，包含标的、数量、交易持仓成本、账簿成本、差额和匹配状态。

## 二、真实模型

成交包含 fillId/orderId/accountId/code/side/price/qty/amount/commission/stampDuty/transferFee/tradeTime。委托包含 orderId/orderType/side/qty/filledQty/status/tradeDate/createTime。每日盈亏包含 tradeDate/realizedGross/fees/netPnl。对账明细包含 rows、allMatched、cash/diff 和标的成本差异。

## 三、测试

单测覆盖 Map 适配、分页参数、金额和状态；E2E 验证真实成交/委托分页、账户权益、盈亏序列及对账明细，不调用任何交易写入接口。

## 四、变更记录

| 版本 | 日期 | 变更 |
|---|---|---|
| v1.0 | 2026-12-12 | 建立交易工作台详细设计 |
| v1.1 | 2026-12-12 | 交易工作台真实网关验收完成 |
