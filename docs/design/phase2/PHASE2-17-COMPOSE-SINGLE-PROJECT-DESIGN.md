# PHASE2-17 Docker Compose 单项目统一 — 设计文档

> **版本：** v1.0 · 2026-12-23
> **阶段：** PHASE2-17（部署规范化）
> **状态：** ✅ 已完成并验证（待验收）
> **文件：** `docker-compose.yml`、`file/docker-compose-infra.yml`、`AGENTS.md`

---

## 一、为什么之前是两个组

Docker Compose 的 **project name 默认取 compose 文件所在目录名**：

- 一期基础设施 compose 在 `file/docker-compose-infra.yml` → project `file`（5 个：MySQL/Nacos/Kafka/Redis/Sentinel）；
- 二期应用 compose 在仓库根 `docker-compose.yml` → project `hakira-cloud-project`（7 个应用 + collector）。

两者并非刻意分成两套服务：网络一直共用固定名 `hakira_ledger_net`，MySQL 卷一直共用固定名 `hakira_ledger_mysql_data`，所以实际是**同一个网络、同一个数据库**。分开的只是 Compose 的 project 标签，后果是 `docker compose ls`/Docker Desktop 显示两个组，`docker compose up/down/logs` 不能一次覆盖 13 个容器，容易误操作。早期没统一是历史遗留（PHASE1-04 的 file/ 目录 + PHASE2-11 才新增根 compose）。

## 二、方案

1. 根 `docker-compose.yml` 顶部：`name: hakira-cloud-project` + `include: [file/docker-compose-infra.yml]`（Compose v5.7 支持 include）；
2. `file/docker-compose-infra.yml` 顶部同样 `name: hakira-cloud-project`（直接看该文件也属于同一 project）；网络声明加 `external: true`（共享网络，不随 down 删除）；
3. `collector.environment.COLLECT_ON_START` 改成 `${COLLECT_ON_START:-1}`：迁移时可以临时 `COLLECT_ON_START=0` 避免盘中触发当日采集；日常默认仍是 1；
4. 统一后的项目：**13 个服务**（gateway/auth/entry/stock/trade/workflow/task/collector + MySQL/Nacos/Kafka/Redis/Sentinel），根目录 `docker compose ...` 一条命令管理全部。

## 三、迁移步骤（已执行）

1. 记录基线：`docker compose ls` 两个组、DB 计数 156/150/152/17/2；
2. `docker compose -p file down`：只删旧的 5 个 `file` 容器，网络因被应用使用未被删除，MySQL 命名卷未动；
3. `COLLECT_ON_START=0 docker compose up -d`：按新 project 重建 5 基础设施 + 重建 collector、套用新标签；应用容器先继续运行；
4. **关键坑**：Nacos 没有持久卷，重建后 IP 从 172.20.0.4 变 172.20.0.6。未重启的 7 个 Java 服务受 JVM DNS 缓存影响仍连旧 IP:9848 → 一直 `Connection refused` 刷 ERROR；
5. Nacos 就绪后执行 `docker compose up -d --force-recreate --no-deps gateway auth entry stock trade workflow task` → 服务重新解析 nacos，错误消失；
6. 清理旧容器留下的 4 个 dangling 匿名卷（Kafka/Redis；旧数据已在重建时不再使用）。**MySQL 命名卷 `hakira_ledger_mysql_data` 保留**。

## 四、数据安全与影响

- MySQL 记账数据全部保留：迁移前后计数 156/150/152/17/2（order/fill/journal/chain_block/account）完全一致；`/chain/verify` valid=true（17 块/332 记录/152 凭证）；
- Redis 原本不持久化（`--save ""`）；Kafka 原用匿名卷，随容器重建；Kafka 事件日志与消费位点重置（dev 环境，不影响账本/凭证/链，均在 MySQL）。后续若要保 Kafka，可给 Kafka 配固定 named volume；
- Nacos 无卷，重建后为初始状态；服务重新注册即恢复；
- 所有应用服务重建后 healthcheck 全绿：8 应用+采集、5 基础设施、近 10m ERROR 0、login、orders total=156、chain valid、行情盘前判定、collector next run 17:35；
- `docker compose ls` 只剩 `hakira-cloud-project running(13)`（另有与项目无关的 mba-kb，不动）。

## 五、使用约定

- 从现在起统一在仓库根 `docker compose ...`（`ps/logs/up/down/build`），所有 13 个 service 在同一 project；
- **不要**单独用 `docker compose -f file/docker-compose-infra.yml up` 起基础设施（它是 include 组成部分，不是独立项目入口）；
- 如果将来只重建 Nacos：等 Nacos 就绪后必须重启/重建 7 个 Java 应用容器（或至少 gateway/auth/entry/stock/trade/workflow/task）刷新 DNS 缓存，否则 9848 会 connection refused；
- 迁移窗口后 `collector` 当前容器 env 为 `COLLECT_ON_START=0`（仅本次安全起见），下一次无该环境变量的 `docker compose up -d` 会恢复默认 1；当前调度仍是 17:35。

## 六、变更记录

| 版本 | 日期 | 变更 |
|------|------|------|
| v1.0 | 2026-12-23 | 根 compose include 基础设施，统一为 hakira-cloud-project 13 服务；记录 Nacos IP/ DNS 缓存坑与迁移验证 |