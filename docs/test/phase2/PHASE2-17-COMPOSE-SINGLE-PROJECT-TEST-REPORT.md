# PHASE2-17 Docker Compose 单项目统一 — 测试报告

> **版本：** v1.0 · 2026-12-23
> **阶段：** PHASE2-17
> **状态：** ✅ 已完成并验证（待验收）
> **设计：** [设计文档](../../design/phase2/PHASE2-17-COMPOSE-SINGLE-PROJECT-DESIGN.md) · [详细设计](../../detailed-design/phase2/PHASE2-17-COMPOSE-SINGLE-PROJECT-DETAILED-DESIGN.md)

---

## 一、结论

两个 Compose project 已合并为 **hakira-cloud-project 一个项目、13 个容器**（8 应用+采集 + 5 基础设施）。`docker compose ls` 不再出现 `file` 组；既有 MySQL 数据、账务、链校验完全保留；最终 `docker-healthcheck.py` 全绿。

## 二、迁移前

- `docker compose ls`：`file running(5)`（file/docker-compose-infra.yml）+ `hakira-cloud-project running(8)`（docker-compose.yml）；
- DB 基线：trade_order=156、trade_fill=150、journal_entry=152、chain_block=17、trade_account=2；
- 网络 `hakira_ledger_net` 固定名，MySQL 卷 `hakira_ledger_mysql_data` 固定名（创建于 2026-12-07）——分组的只是 project 标签。

## 三、迁移过程与问题

1. 根 `docker-compose.yml`：`name: hakira-cloud-project` + `include: file/docker-compose-infra.yml`；infra：`name: hakira-cloud-project`、网络 `external: true`；`docker compose config --services` 返回 13 个 service；
2. `docker compose -p file down`：删除旧 5 个 file 容器；网络仍被应用占用、MySQL 卷未动；
3. `COLLECT_ON_START=0 docker compose up -d`：重建基础设施 + collector，`docker compose ls` 立刻变为单一 `hakira-cloud-project running(13)`；
4. **首次 healthcheck 失败**（必须追根因，不能等时间窗）：gateway/auth/entry/stock/task 等大量 `Nacos gRPC UNAVAILABLE: Connection refused: nacos/172.20.0.4:9848`（auth 436 条、gateway/entry/stock/task 各约 218–221 条等）。根因：Nacos 重建后 IP 172.20.0.4→172.20.0.6，7 个 Java 服务未重启、JVM DNS 缓存仍用旧 IP；
5. Nacos 于 15:02:44 就绪、9848 已开；执行 `docker compose up -d --force-recreate --no-deps gateway auth entry stock trade workflow task` → 7 服务重新解析 nacos 地址；
6. 之后 healthcheck 全绿。期间 trade 有 1 条 MySQL CommunicationsException（MySQL 刚重建的短暂 startup 竞态）随 restart 消失，之后 10m 严格 ERROR 匹配 0。

## 四、迁移后验证

- `docker compose ls`：`hakira-cloud-project running(13)`（外加无关的 mba-kb）→ 原 `file` 组消失；
- `docker compose ps`：13/13 running；
- DB：**156/150/152/17/2**，与迁移前一致；`/chain/verify` valid=true、blocks 17、records 332、matchedVouchers 152；
- `python3 scripts/docker-healthcheck.py`：**全部通过**（8/8 应用+采集、5/5 基础设施、近10m ERROR 0、login、GET /trade/orders total=156、chain valid、行情最新 2026-12-22（17:35 采集前按上一已结算日）、collector next run 2026-12-23 17:35）；
- 清理 4 个旧 Kafka/Redis 匿名 dangling 卷后确认无残留 dangling；MySQL 命名卷仍在；
- 未改业务代码 / 数据库 schema / API；迁移后未跑任何写业务操作。

## 五、遗留说明

- 本次迁移以 `COLLECT_ON_START=0` 启动 collector（15:02 时点避免盘中触发当日采集），所以当前 collector 容器 env 为 0；next run 仍是 17:35；下一次无需该变量的 `docker compose up -d` 会按默认 1 重建；
- Nacos 没有持久卷、Kafka/Redis 原用匿名卷 → 重建后 Nacos 状态与 Kafka 日志/消费位点重置（dev；账务、凭证、链都在 MySQL，未受影响）。后续可给 Nacos/Kafka 配固定卷；
- 若单独重建 Nacos，请记得等就绪后 force-recreate 7 个 Java 服务刷新 DNS；
- Kimi 的未提交前端改动（TradeDashboardView.vue、position-chart.spec.ts 等）本轮没有触碰、没有提交。

## 六、变更记录

| 版本 | 日期 | 变更 |
|------|------|------|
| v1.0 | 2026-12-23 | 首版：单项目 13 容器合并 + 迁移验证 + Nacos IP 坑 |