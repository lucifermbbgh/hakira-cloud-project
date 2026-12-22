# PHASE2-15 task JDBC SSL 连接关闭异常修复 — 设计文档

> **版本：** v1.0 · 2026-12-22
> **阶段：** PHASE2-15（部署缺陷修复，非新功能）
> **状态：** ✅ 已修复并复测（待验收）
> **来源：** `KIMI-20261222-001`（BLOCKER）、`KIMI-20261222-002`（HANDOFF）
> **文件：** `docker-compose.yml`、`hakira-ledger-task/src/main/resources/application.yml`

---

## 一、问题

Kimi 二期前端交付的最终 `docker-healthcheck.py` 未通过：容器、网关、链校验、行情与 collector 均正常，但 task 近 10 分钟日志中出现 10 条 Exception。日志均为 JDBC 连接关闭时的：

```text
javax.net.ssl.SSLException: closing inbound before receiving peer's close_notify
  at java.base/sun.security.ssl.SSLSocketImpl.shutdownInput
  at com.mysql.cj.protocol.a.NativeProtocol.quit(NativeProtocol.java:1284)
  at com.mysql.cj.jdbc.ConnectionImpl.realClose(ConnectionImpl.java:1911)
  at org.springframework.jdbc.datasource.DataSourceUtils.releaseConnection(DataSourceUtils.java:360)
  at com.hakira.ledger.task.service.ReconciliationService.runs(ReconciliationService.java:129)
```

调用 `GET /task/reconciliation/runs`、`GET /task/reconciliation/results` 返回 HTTP 200 且数据正确，但每次连接关闭都记录 SSLException（同时 Connector/J 报 WARN `Establishing SSL connection without server's identity verification is not recommended`）。

## 二、根因

- task 的业务库 `JdbcTemplate` 用 `DriverManagerDataSource`（**非连接池**），每次查询都会新建 JDBC 连接、用完关闭；
- task 的 `HAKIRA_DB_URL`（docker-compose）与 `application.yml` 默认 URL **都没有 `useSSL=false`**；Connector/J 8.0.46 默认 `sslMode=PREFERRED`，于是经 TLS 连接 MySQL 8.0.46；
- 关闭连接时 Connector/J `NativeProtocol.quit()` → `SSLSocketImpl.shutdownInput()` 读不到对端 `close_notify` → `SSLException: closing inbound before receiving peer's close_notify`；
- 其余已部署服务（auth/entry/stock/trade/workflow）的 JDBC URL 都带 `useSSL=false`，仅 task 漏配（PHASE2-11 编排引入任务业务库时未带 SSL 参数）。

因此不是业务对账失败，也不是前端请求错误；但按项目健康门禁必须从配置根因修复，不能等异常滚出 10 分钟日志窗。

## 三、修复

给 task 的数据库 URL 补 `useSSL=false`，与其余服务的连接口径一致：

- `docker-compose.yml` 的 task `HAKIRA_DB_URL` 追加 `&useSSL=false`（并加注释说明）；
- `hakira-ledger-task/src/main/resources/application.yml` 的默认 URL 追加 `&useSSL=false`；
- 不改 Java 逻辑、不改表结构、不改 API；重建 task jar/镜像并重启容器。

task 与 MySQL 在同一 Docker 网络内，其他服务也采用同一 no-SSL 口径，因此不使用 TLS 不会引入新的信任问题。

## 四、验收标准

- 修复前可复现：`/task/reconciliation/runs` 与 `/results` 每次调用都在 task 日志出现 SSLException；
- 修复后反复调用（10 轮直接 + 3 次网关）：HTTP 200 / resultCode=0，task 日志 `SSLException`、`closing inbound`、`Establishing SSL` 均为 0；
- `python3 scripts/docker-healthcheck.py` 全部通过（exit 0），容器无重启；
- `doc-lint` 0/0；无数据变更（只读调用）。

## 五、变更记录

| 版本 | 日期 | 变更 |
|------|------|------|
| v1.0 | 2026-12-22 | 首版：根因（task JDBC URL 未禁用 SSL）+ 两处 URL 修复 + 验证 |