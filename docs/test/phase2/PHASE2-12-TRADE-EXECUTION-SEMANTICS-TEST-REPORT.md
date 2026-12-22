# PHASE2-12 交易执行语义补全 — 测试报告

> **版本：** v1.0 · 2026-12-22
> **阶段：** PHASE2-12
> **状态：** 🟡 设计完成，待开发/测试
> **设计：** [设计文档](../../design/phase2/PHASE2-12-TRADE-EXECUTION-SEMANTICS-DESIGN.md) · [详细设计](../../detailed-design/phase2/PHASE2-12-TRADE-EXECUTION-SEMANTICS-DETAILED-DESIGN.md)

---

## 一、当前状态

本阶段目前只完成**设计文档**，尚未开始实现；本测试报告为占位，实现后在同一提交中补全实际测试结果（按以往阶段标准：实测数据、命令输出、回归结果、基线变化、限制）。

## 二、测试计划（实现后执行）

| 类别 | 用例 | 证据要求 |
|------|------|---------|
| T+1 | 买入当日 SELL 被拒；unlock 后下一交易日 SELL 成功；unlock 幂等 / accountId 过滤 | HTTP 响应码/错误文案、qty_available 变化 |
| 部分成交 | 大单受 participationRate×volume 限制 → PARTIALLY_FILLED；GTC 次日续撮 → FILLED；DAY 未成完 → EXPIRED | 订单状态/已成交数量/多次 fillId |
| 撤单余量 / 改单 | PARTIALLY_FILLED 可撤；NEW/PARTIALLY_FILLED 可改 price/qty；非法状态/值 1000 | 订单详情前后对比 |
| 多账户 | `POST /trade/accounts` 开户 → 开户凭证 1002/4001 + TRADE_ACCOUNT；两账户独立持仓；账户级 reconcile 三项 diff=0；SIM-001 仍 0 | 账户/凭证/对账查询 |
| 存证 | 新凭证带 aux 后 `/chain/verify` valid=true，旧凭证 hash 不变，chain reconcile PASS | verify 输出 |
| 回归 | `smoke_accounting.py`、`doc-lint`、healthcheck、`test_rules/test_signals/test_paper`、PHASE2-09 run_paper（补 unlock） | 命令与输出 |
| 基线 | 记录 trade_order/trade_fill/journal_entry/chain 计数变化、SIM-001 现金/持仓/对账 | 前后对比表 |

## 三、变更记录

| 版本 | 日期 | 变更 |
|------|------|------|
| v1.0 | 2026-12-22 | 占位：仅设计完成，测试待实现后补 |