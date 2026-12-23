# PHASE2-17 Docker Compose 单项目统一 — 详细设计

> **版本：** v1.0 · 2026-12-23
> **阶段：** PHASE2-17
> **状态：** ✅ 已完成并验证（待验收）
> **上游：** [设计文档](../../design/phase2/PHASE2-17-COMPOSE-SINGLE-PROJECT-DESIGN.md)

---

## 一、文件改动

| 文件 | 改动 |
|------|------|
| `docker-compose.yml` | 顶部加 `name: hakira-cloud-project`、`include: - file/docker-compose-infra.yml`；collector 的 `COLLECT_ON_START: "${COLLECT_ON_START:-1}"` |
| `file/docker-compose-infra.yml` | 顶部加 `name: hakira-cloud-project`；`networks.hakira_ledger_net.external: true` |
| `AGENTS.md` | 运维段更新为「统一项目 13 服务、用根 compose、不要单独起 infra、Nacos 单独重建需重启应用」 |
| `docs/design/phase2/PHASE2-11-...-DESIGN.md` 等 | 追加 PHASE2-17 的合并补记（历史两 project 描述保留为背景） |

## 二、合并后的拓扑

```text
docker compose ls
NAME                   STATUS              CONFIG FILES
hakira-cloud-project   running(13)         docker-compose.yml   # include file/docker-compose-infra.yml

13 services: gateway auth entry stock trade workflow task collector
             hakira_ledger_mysql hakira_ledger_nacos hakira_ledger_kafka hakira_ledger_redis hakira_ledger_sentinel
```

- `docker compose` 默认加载根文件，include 使 infra 的 5 个 service 进入同一个 project 对象；
- 容器名、端口、镜像、env 均不变；`container_name` 显式保持；
- 网络：`hakira_ledger_net` external（名字固定）；volume：`hakira_ledger_mysql_data` 固定 `name:`（重建容器仍挂旧卷）。

## 三、迁移命令（实际执行）

```bash
export DOCKER_CONFIG=$PWD/.runtime/docker   # 本机沙箱 buildx 配置
docker compose -p file down
COLLECT_ON_START=0 docker compose up -d
# Nacos 新容器 IP：172.20.0.4 → 172.20.0.6；等 9848 打开后：
docker compose up -d --force-recreate --no-deps gateway auth entry stock trade workflow task
python3 scripts/docker-healthcheck.py
```

- `docker compose -p file down` 用的是合并后的根配置，但 `-p file` 让它命中旧的 5 个 file 容器；网络被应用容器占用，未删除；
- `COLLECT_ON_START=0` 防止 15:05 前后的当日盘中数据被错采（本机 15:02 迁移）；
- 应用容器不是由初始 `up -d` 重建的（compose 判断 config 未变），所以在 Nacos 新 IP 后加 `--force-recreate`；
- 不要用 `docker compose down` 做此迁移：会连应用容器一起停；本次只 down 旧 file 项目的 infra 部分。

## 四、验证点

| 项 | 迁移前 | 迁移后 |
|----|--------|--------|
| `docker compose ls` | file(5) + hakira-cloud-project(8) | **hakira-cloud-project(13)** 唯一 |
| compose ps | 13 分散两组 | 13 全部 running |
| DB | 156/150/152/17/2 | 156/150/152/17/2 不变 |
| chain verify | valid 17/332/152 | valid 17/332/152 不变 |
| healthcheck | 通过 | 通过（含 8/8、5/5、近10m ERROR 0、login、orders=156） |
| collector | next run 17:35 | next run 17:35 |

## 五、变更记录

| 版本 | 日期 | 变更 |
|------|------|------|
| v1.0 | 2026-12-23 | 首版：include 合并、迁移命令、Nacos IP 坑与验证 |