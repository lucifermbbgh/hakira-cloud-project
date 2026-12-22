# PHASE2-11 行情每日采集与 Docker 部署 — 详细设计

> **版本：** v1.0 · 2026-12-22
> **阶段：** PHASE2-11
> **状态：** ✅ 开发/测试完成（待验收）
> **上游：** [设计文档](../../design/phase2/PHASE2-11-MARKET-DAILY-DOCKER-DESIGN.md)

---

## 一、文件与改动

| 文件 | 内容 |
|------|------|
| `docker/Dockerfile.collector` | Python 3.12-slim 采集镜像；`TZ=CST-8`；`pip install requirements.txt`；COPY data-collector；CMD `daily_scheduler.py` |
| `data-collector/daily_scheduler.py` | 每日采集调度（工作日 17:35，COLLECT_ON_START=1，四步顺序采集） |
| `docker-compose.yml` | 新增 `collector` 服务；gateway 增加 `HAKIRA_GATEWAY_URI_*` 与 `SPRING_CLOUD_NACOS_CONFIG_SERVER_ADDR/DISCOVERY_SERVER_ADDR`；task 增加 Nacos addr；trade 增加 `KAFKA_BOOTSTRAP_SERVERS`；7 服务 Nacos host 改 `nacos:8848` |
| `file/docker-compose-infra.yml` | nacos 服务增加 `networks.hakira_ledger_net.aliases: [nacos]` |
| `hakira-ledger-gateway/src/main/resources/application.yml` | 6 类 localhost URI 改为 `${HAKIRA_GATEWAY_URI_<NAME>:http://localhost:<port>}` |
| `.dockerignore` | 追加 `data-collector/.venv`、`data-collector/raw`、`**/__pycache__`、`trade-sim/out*` |
| `README.md` | 「部署」段改为 Docker Compose（infra → build → up → collector 日志） |

## 二、daily_scheduler.py 逻辑

```text
CST = timezone(timedelta(hours=8))
run_collect():
  sync-calendar
  sync-daily --incremental --workers 4 --sleep 0.05 --retries 3   (SKIP_DAILY=1 跳过)
  sync-index --retries 3                                          (SKIP_INDEX=1 跳过)
  sync-minute --interval 5 --workers 3 --sleep 0.03 --retries 3   (SKIP_MINUTE=1 跳过)
main():
  COLLECT_ON_START=1 → 启动立即 run_collect()
  loop:
    now=datetime.now(CST); nxt=next_run(now, COLLECT_TIME)  # 今日时间已过→明天；跳过周六周日
    sleep(min(remaining, 300)) 循环直到到点；run_collect()
```

- 子进程 cwd=`data-collector`，继承环境（MARKET_DB_HOST 等由 compose 提供）；
- 退出码 rc 仅打印/日志（不重启容器）；
- `COLLECT_TIME` 解析失败退出码 2。

## 三、compose 关键环境

```yaml
gateway:
  SPRING_APPLICATION_JSON: ... nacos.host=nacos:8848 ...
  SPRING_CLOUD_NACOS_CONFIG_SERVER_ADDR: nacos:8848
  SPRING_CLOUD_NACOS_DISCOVERY_SERVER_ADDR: nacos:8848
  HAKIRA_GATEWAY_URI_AUTH: http://auth:9010
  HAKIRA_GATEWAY_URI_ENTRY: http://entry:9020
  HAKIRA_GATEWAY_URI_STOCK: http://stock:9030
  HAKIRA_GATEWAY_URI_TRADE: http://trade:9040
  HAKIRA_GATEWAY_URI_TASK: http://task:8086
  HAKIRA_GATEWAY_URI_WORKFLOW: http://workflow:8085
task:
  SPRING_CLOUD_NACOS_DISCOVERY_SERVER_ADDR: nacos:8848
  SPRING_CLOUD_NACOS_CONFIG_SERVER_ADDR: nacos:8848
trade:
  KAFKA_BOOTSTRAP_SERVERS: kafka:9092
collector:
  TZ: CST-8; MARKET_DB_HOST=hakira_ledger_mysql; MARKET_DB_PORT=3306; MARKET_DB_NAME=hakira_ledger_dev;
  MARKET_DB_USER=root; MARKET_DB_PASSWORD=root; COLLECT_TIME=17:35; COLLECT_ON_START=1
```

所有应用服务:`SPRING_APPLICATION_JSON` 的 `hakira.nacos.host` = `nacos:8848`、`hakira.db.host` = `hakira_ledger_mysql:3306`（MySQL 的 JDBC 可接受带下划线 host）。

## 四、Nacos 别名与 gateway 路由

- 已在运行容器上执行：`docker network disconnect hakira_ledger_net hakira_ledger_nacos && docker network connect --alias nacos hakira_ledger_net hakira_ledger_nacos`（不重建 Nacos，保留其状态）；
- `file/docker-compose-infra.yml` 已写入 alias 供以后重建使用；
- gateway 路由模板：原 `uri: http://localhost:9040` → `uri: ${HAKIRA_GATEWAY_URI_TRADE:http://localhost:9040}`；同样的 6 个服务（AUTH 9010 / ENTRY 9020 / STOCK 9030 / TRADE 9040 / TASK 8086 / WORKFLOW 8085）；
- 本地 java 方式运行 gateway 时环境变量未设 → 默认仍 localhost；Docker 里 compose 注入。

## 五、验证命令

```bash
docker compose ps
docker logs hakira_ledger_collector --tail 20
docker logs hakira_ledger_gateway --since 1m | grep -c "127.0.0.1:9848"   # 期望 0
curl -s http://localhost:9000/login -d "username=admin&password=admin123"  # token
curl -s "http://localhost:9000/trade/orders?page=1&size=1" -H "Authorization: Bearer <token>"
curl -s "http://localhost:9000/chain/verify" -H "Authorization: Bearer <token>"
curl -s "http://localhost:9000/market/bars/daily?code=510300&start=2026-12-20&end=2026-12-22" -H "Authorization: Bearer <token>"
docker run --rm --entrypoint python hakira-cloud-project-collector -c "import akshare,pymysql;print(akshare.__version__)"
```

## 六、运维要点

- 调整采集时间：改 compose 的 `COLLECT_TIME` 后 `docker compose up -d collector`；
- 只跑某一步：`SKIP_DAILY/SKIP_INDEX/SKIP_MINUTE`；
- 手动立即采集：`docker compose run --rm -e COLLECT_ON_START=1 collector`（会跑全流程后进入等待）；
- 日志：`docker logs -f hakira_ledger_collector`；
- 若重建基础设施后 Nacos DNS 别名丢掉 → 用 `docker network connect --alias nacos ...` 或按 infra compose（已含 aliases）重建；
- akshare 在 `--workers 4` 下出现 V8 mini_racer 崩溃时，把 daily 的 workers 改 3（见测试报告）。

## 七、变更记录

| 版本 | 日期 | 变更 |
|------|------|------|
| v1.0 | 2026-12-22 | 首版：文件/调度逻辑/环境变量/域名与路由/验证命令 |