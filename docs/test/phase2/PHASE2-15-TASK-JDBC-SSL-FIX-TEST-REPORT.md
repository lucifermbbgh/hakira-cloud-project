# PHASE2-15 task JDBC SSL 连接关闭异常修复 — 测试报告

> **版本：** v1.0 · 2026-12-22
> **阶段：** PHASE2-15
> **状态：** ✅ 已修复并复测（待验收）
> **设计：** [设计文档](../../design/phase2/PHASE2-15-TASK-JDBC-SSL-FIX-DESIGN.md) · [详细设计](../../detailed-design/phase2/PHASE2-15-TASK-JDBC-SSL-FIX-DETAILED-DESIGN.md)

---

## 一、结论

**修复前可复现 → 修复后同样调用零异常 → healthcheck 全绿**。task 的 JDBC URL 补 `useSSL=false` 后，task 日志 `SSLException`、`closing inbound`、`Establishing SSL` 计数均为 0，`docker-healthcheck.py` exit 0；只读调用，无数据变更。

## 二、修复前

- `docker logs hakira_ledger_task | grep -ac "closing inbound"` = **124**（容器 10:35 UTC 启动后累计）；按时间：10:42 11 条、14:13 11、14:20 11、15:11 3+2、15:19 5、15:23 5、15:36 5；
- 堆栈：`NativeProtocol.quit` → `SSLSocketImpl.shutdownInput` → `ConnectionImpl.realClose` → `DataSourceUtils.releaseConnection` → `ReconciliationService.runs:129` / `results:122`；
- 同屏 WARN：`Establishing SSL connection without server's identity verification is not recommended...`；
- 直接复现：调 `GET http://localhost:8086/task/reconciliation/runs` 与 `/results` 各 3 次 → 6 次均 HTTP 200，但 task 日志再次出现 SSLException（`MESSAGE: closing inbound before receiving peer's close_notify`）；
- 说明：接口返回值正常，异常发生在 JDBC 连接关闭阶段。

## 三、修复后验证

- 重建 task jar/镜像并重启：`docker inspect hakira_ledger_task` 的 `HAKIRA_DB_URL` 已含 `useSSL=false`；
- 直接调用 10 轮 ×（runs + results）= 20 次：**全部 HTTP 200**，`runs` resultCode=0、20 行；
- 再经网关带 admin JWT 调 `/task/reconciliation/runs` 3 次：全部 HTTP 200，resultCode=0，20 行；
- 重启后的 task 日志统计：`SSLException` **0**、`closing inbound` **0**、`Establishing SSL` **0**、严格 ERROR/Exception 匹配 **0**；
- `python3 scripts/docker-healthcheck.py`：**全部通过**（8 应用+采集 / 5 基础设施 / 近 10m ERROR 0 / login / orders total=148 / chain valid 15 块 315 记录 144 凭证 / 行情 2026-12-22 / collector next run 2026-12-23 17:35）；
- `docker ps`：task 及全部服务 Up，无 Restarting；
- `bash scripts/doc-lint.sh`：0 error 0 warning；
- 数据：只做 GET 调用，无新增对账任务、无账务/凭证/链变化（orders 148、fills 142、accounts 2、strategyRuns 7 与修复前一致）。

## 四、边界

- 只取消 task→MySQL 的 JDBC TLS（与 auth/entry/stock/trade/workflow 保持一致）；未改 Java/表/接口；
- **不是**等旧异常滚出 10 分钟时间窗：修复前当场复现，修复后重新发起同样调用且不再出现；
- `DriverManagerDataSource` 每查询新建连接的开销仍在（未在本次修复中换成连接池）；如后续要求高并发可再做连接池化；
- 若未来重新启用 JDBC TLS，需配置可信证书与 `sslMode=VERIFY_CA`，不能简单回到默认 `PREFERRED`。

## 五、变更记录

| 版本 | 日期 | 变更 |
|------|------|------|
| v1.0 | 2026-12-22 | 首版：复现证据 + 修复后 23 次调用零异常 + healthcheck 全绿 |