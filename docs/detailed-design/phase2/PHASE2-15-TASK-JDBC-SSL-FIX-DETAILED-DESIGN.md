# PHASE2-15 task JDBC SSL 连接关闭异常修复 — 详细设计

> **版本：** v1.0 · 2026-12-22
> **阶段：** PHASE2-15
> **状态：** ✅ 已修复并复测（待验收）
> **上游：** [设计文档](../../design/phase2/PHASE2-15-TASK-JDBC-SSL-FIX-DESIGN.md)

---

## 一、改动文件

| 文件 | 改动 |
|------|------|
| `docker-compose.yml`（task.environment.HAKIRA_DB_URL） | URL 末尾追加 `&useSSL=false`，并加 PHASE2-15 注释 |
| `hakira-ledger-task/src/main/resources/application.yml`（`hakira.business.datasource.url` 的 `HAKIRA_DB_URL` 默认值） | 默认 URL 追加 `&useSSL=false` |

没有 Java 源代码、表结构、接口文档变更；`docs/design/API-DOCUMENT.md` 版本不变。

修复前 task 实际 URL：

```text
jdbc:mysql://hakira_ledger_mysql:3306/hakira_ledger_dev?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true
```

修复后：

```text
jdbc:mysql://hakira_ledger_mysql:3306/hakira_ledger_dev?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true&useSSL=false
```

## 二、为什么改 URL 就能治本

- 报错发生在 `NativeProtocol.quit()` 的 TLS 收尾（`SSLSocketImpl.shutdownInput`），不在 SQL 执行或业务代码；
- Connector/J 在 URL 未显式关闭时默认尝试 TLS（日志中的 WARN「Establishing SSL connection...」可证）；
- auth/entry/stock/trade/workflow 均已有 `useSSL=false`，它们的日志没有这个问题；
- task 的业务数据源是 `DriverManagerDataSource`：每次 `JdbcTemplate` 操作都新建 + 关闭连接，于是每次关闭都触发该 TLS 收尾问题（调用数量大，日志很容易刷破健康门禁）；
- 在 Docker 内网中取消 JDBC TLS 与现有其他服务一致；以后若要启用 TLS，需要给 MySQL 配置有效证书并使用 `sslMode=VERIFY_CA` 等，不在本次范围。

## 三、部署步骤（已执行）

```bash
mvn -q -Dmaven.repo.local=$PWD/.m2repo -DskipTests -pl hakira-ledger-task -am clean package
DOCKER_CONFIG=$PWD/.runtime/docker docker compose build task
DOCKER_CONFIG=$PWD/.runtime/docker docker compose up -d task
```

- 容器启动后，`docker inspect hakira_ledger_task` 的 `HAKIRA_DB_URL` 含 `useSSL=false`；
- 只读验证：`curl http://localhost:8086/task/reconciliation/runs`、`/results` 多轮；经 gateway 带 admin JWT 3 次；
- 检查 task 日志无 SSLException 后运行 `python3 scripts/docker-healthcheck.py`。

## 四、影响与风险

- 只影响 task→MySQL 的业务库连接层；无接口/数据/凭证逻辑变更；
- 内网明文连接与当前 auth/entry/stock/trade/workflow 相同，风险口径一致；
- 未把 `DriverManagerDataSource` 换成连接池（无必要在本次缺陷修复里扩大改动面）；每次查询新建连接的开销仍存在，属后续优化项；
- 健康检查时间窗内旧 SSL 日志在容器重建后随旧容器日志消失；本次判断不是靠「等日志滚出窗口」，而是修复前可复现 → 修复后同样调用零异常。

## 五、测试计划

- 修复前复现（3 轮 × 2 端点）→ 出现 SSLException；
- 修复后 10 轮 × 2 端点 + 3 次网关调用 → 全部 HTTP 200 / resultCode=0；SSLException、closing inbound、Establishing SSL 计数均 0；
- task 近 10 分钟无 ERROR/Exception；healthcheck exit 0；doc-lint 0/0；无数据写入。

## 六、变更记录

| 版本 | 日期 | 变更 |
|------|------|------|
| v1.0 | 2026-12-22 | 首版：两处 URL 改动、根因说明、部署与测试步骤 |