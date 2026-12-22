# FE-1 交易工作台 — 测试报告

> **文档 ID：** DOC-FE-1-TRADE-WORKSPACE-TEST-REPORT
> **版本：** v3.0 · 2026-12-22
> **状态：** 活跃
> **维护人：** Kimi
> **阶段：** FE-1 · 一期交易工作台与二期交易域扩展
> **阶段状态：** ⚠️ 前端功能验收通过；部署健康检查存在 task JDBC SSL 日志阻塞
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
- Playwright：8/8 真实网关 E2E 通过；含 2 条二期专项和 1 条侧边栏排他展开/滚动专项。
- 自动化业务写操作、下游端口直连、控制台/page error：均为 0。
- `doc-lint` 与 `git diff --check`：通过。

当前 dev 没有 NEW/PARTIALLY_FILLED 委托，部分成交字段和下单/改单/撤单/撮合/解锁/开户由单测验证；E2E 仅打开并取消写弹窗，不宣称真实写链路已执行。

## 三、部署健康检查阻塞

最终 `python3 scripts/docker-healthcheck.py` 未通过：8 应用/采集容器和 5 基础设施容器均 running，网关、链校验、行情和 collector 正常，但 task 近 10 分钟有 10 条 Exception。

日志均为 JDBC 连接关闭时的：

```text
javax.net.ssl.SSLException: closing inbound before receiving peer's close_notify
  at com.mysql.cj.protocol.a.NativeProtocol.quit
  at org.springframework.jdbc.datasource.DataSourceUtils.releaseConnection
  at com.hakira.ledger.task.service.ReconciliationService.runs(ReconciliationService.java:129)
```

这不是前端请求或业务结果错误，但按项目健康门禁必须治理。已通知 DeepSeek；不通过等待日志离开时间窗规避。

## 四、变更记录

| 版本 | 日期 | 变更 |
|---|---|---|
| v1.0–v2.0 | 2026-12-12 | 一期交易工作台计划、实现与验收 |
| v3.0 | 2026-12-22 | 二期功能与 7 条 E2E 通过；记录 task SSL 健康检查阻塞 |
