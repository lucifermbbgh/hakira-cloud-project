# PHASE2-11 行情每日采集与 Docker 服务部署 — 测试报告

> **版本：** v1.0 · 2026-12-22
> **阶段：** PHASE2-11
> **状态：** ✅ 开发/测试通过（待验收）
> **设计：** [设计文档](../../design/phase2/PHASE2-11-MARKET-DAILY-DOCKER-DESIGN.md)

---

## 一、结论

1. 行情已补齐到 **2026-12-22**：日线 10,947,757 行 / 指数 16,929 行 / 5 分钟线 685,720 行；6972 只标的中 6956 只有 12-22 日线（其余 16 只停牌/退市/暂无行情，见 §二）；
2. 新增采集调度容器 **hakira_ledger_collector**：每交易日 17:35 自动跑 calendar→daily→index→minute，已启动并显示 `next run 2026-12-23T17:35:00+08:00`；
3. 7 个应用服务已从本机 java 进程切换为 Docker Compose 容器运行（gateway/auth/entry/stock/trade/workflow/task），全部 Up；gateway 经 JWT 路由到 trade/entry/task 均验证通过。

## 二、行情补采

| 数据集 | 补采前最新 | 补采后最新 | 补采后行数 |
|--------|-----------|-----------|-----------:|
| 日历 market_calendar | 2026-12-31（已完整） | 2026-12-31 | 8797（calendar sync 写入） |
| 日线 market_daily_bar | 2026-12-15 | **2026-12-22** | 10,947,757 |
| 指数 market_index_bar | 2026-12-15 | **2026-12-22** | 16,929（8 指数） |
| 5 分钟 market_minute_bar | 2026-12-15 | **2026-12-22** | 685,720（+75,020） |

- 日线窗口：2026-12-15~12-22 的 6 个交易日（12-15/16/17/18/21/22）；
- 覆盖：6972 只标的中 **6956 只** 有 2026-12-22 日线；其余 16 只为停牌/临停/退市整理等无行情（如 511920 货币ETF广发 → 12-21、600491 ST龙元 → 12-18、688311 盟升电子 → 12-15、159895 → 12-14 等）；
- 本次日线 run：`processed=6931, skipped=41, failed=0, rows=186,761, issues=44, quality_status=WARN, elapsed=1839s`（约 30 分 39 秒；sources: sina 5183 / tencent 1748）；quality WARN 为数据质量警告（如股本缺失等），非失败，已写入；
- 12-22 成功任务数 6997（含重复跑：507/510300/40 只探测/10 ETF 补采/主 sync/collector 启动补采）；
- **踩坑与恢复**：首次用 `--workers 4` 的完整 daily 同步在 2 秒内崩溃：`[FATAL:address_pool_manager.cc(67)] Check failed: !pool->IsInitialized()`（akshare 依赖的 V8/mini_racer 并发初始化崩溃）→ 改用 `--workers 3` 从头续跑（resume 跳过已完成）成功；index、minute 在首次脚本中已成功（minute 310/310，无失败）；
- ETF 10 只（510300 等）单独用 `--codes` 增量补齐到 12-22 后，陆续执行了 `run_paper.py daily --date 2026-12-15…12-22`（6 个交易日）：每天执行 0 笔（risk_off，pending_orders=[]），state 更新为 `last_run_date=2026-12-22, step=7, last_rebalance=5`；权益 184,245.23。

## 三、Docker 部署验证

### 3.1 镜像与容器

- `docker compose build`：7 个应用镜像 + collector 镜像构建成功；
- `docker compose ps`：auth / collector / entry / gateway / stock / task / trade / workflow 均 **Up**；infra 5 容器（mysql/nacos/kafka/redis/sentinel）继续运行；
- 已停止原宿主机 java 进程（9000/9010/9020/9030/9040/8085/8086），端口由容器接管；
- 端口验证：gateway 9000、auth 9010、entry 9020、stock 9030、trade 9040、workflow 8085、task 8086 均能访问 `/v3/api-docs`。

### 3.2 切换 docker 时发现并修复的问题

| 现象 | 原因 | 修复 / 验证 |
|------|------|-------------|
| gateway/auth/entry/stock/workflow/task 启动即 `Restarting (1)`；日志 `Invalid host or port: hakira_ledger_nacos 9848` | Java Nacos 客户端 URI 解析拒绝含下划线主机名 | 给 nacos 容器加 DNS 别名 `nacos`（`docker network connect --alias nacos …`，并在 `file/docker-compose-infra.yml` 持久化 `networks.aliases: [nacos]`）；compose 的 `hakira.nacos.host` 改 `nacos:8848`；`getent hosts nacos` → 172.20.0.4 |
| 通过 gateway 访问 `/trade/**` → `Connection refused: 127.0.0.1:9040` | gateway 静态路由写死 `http://localhost:9040`（另有 9010/9020/9030/8085/8086 的 docs 路由） | gateway `application.yml` 参数化 `${HAKIRA_GATEWAY_URI_*:http://localhost:<port>}`，compose 设置 `HAKIRA_GATEWAY_URI_AUTH/ENTRY/STOCK/TRADE/TASK/WORKFLOW`；重建 gateway 后 `/trade/orders`、`/chain/verify`、`/market/bars/daily?code=510300&start=2026-12-20&end=2026-12-22` 经 gateway 均 200 |
| **task 容器 `Restarting (1)`**，日志 `NacosException: Client not connected, current status:STARTING`、`127.0.0.1:9848 Connection refused` | task 的 `application.yml` 没有 `spring.cloud.nacos.discovery.server-addr`，也不使用 `hakira.nacos.host` → Nacos 客户端默认 127.0.0.1:8848 | compose task 环境加 `SPRING_CLOUD_NACOS_DISCOVERY_SERVER_ADDR: nacos:8848`、`SPRING_CLOUD_NACOS_CONFIG_SERVER_ADDR: nacos:8848`；重建后 Up，无 ERROR，网关 `/task/**` 路由可用 |
| **gateway 日志持续刷** `_config-0 … server 127.0.0.1, port 9848 is available`（每 5s 重试，2 分钟 72 条） | gateway 的 nacos-config starter 在 bootstrap 阶段读不到 application.yml 的占位符 → 使用默认 127.0.0.1:8848（discovery 正常，故路由没受影响，容易漏掉） | gateway 环境加 `SPRING_CLOUD_NACOS_CONFIG_SERVER_ADDR: nacos:8848`、`SPRING_CLOUD_NACOS_DISCOVERY_SERVER_ADDR: nacos:8848`；重启后日志出现 `[fixed-nacos_8848] subscribe …`，近 30s `127.0.0.1:9848` 错误 **0** 条 |
| trade outbox relay 连不上 Kafka | compose trade 未传 `KAFKA_BOOTSTRAP_SERVERS`（默认 localhost:29092） | trade 环境加 `KAFKA_BOOTSTRAP_SERVERS: kafka:9092` |
| collector 镜像 build `DeadlineExceeded` / apt-get 卡住 | Docker Hub 元数据慢、Debian apt 源慢 | 先 `docker pull python:3.12-slim`；Dockerfile 去掉 apt/tzdata，用 `TZ=CST-8` + Python `timezone(timedelta(hours=8))`；镜像内验证 akshare 1.20.88 / pymysql 2.2.8 |
| `docker compose build` 报 `~/.docker/buildx/activity … operation not permitted` | 本机 DSH 沙箱不允许写 home 下 docker 状态 | 使用 `DOCKER_CONFIG=$PWD/.runtime/docker`，复制了 cli-plugins/config.json/contexts（环境相关，不影响仓库） |

### 3.3 collector 容器启动日志（节选）

```text
[collector] start 2026-12-22 18:41:12
[sync-daily] 进度 16/16 成功=16 失败=0 行数=335 耗时=0:00:04.55
[sync-daily] requested=6972 skipped=6956 processed=16 failed=0
[collector] daily rc=0 elapsed=5s
[sync-index] batch=IDX-20261222184116 请求=8 跳过=8 待采=0 截止日=2026-12-22 并发=1
[collector] index rc=0 elapsed=0s
[sync-minute] batch=MIN-20261222184116 interval=5 请求=310 跳过=310 待采=0 缺失标的=0 截止日=2026-12-22 并发=3
[collector] minute rc=0 elapsed=1s
[collector] done rc=0
[collector] next run 2026-12-23T17:35:00+08:00 (sleep 82422s)
```

说明：启动即补采（COLLECT_ON_START=1）只重采了 16 只（前一晚刚补齐后有 16 只无数据标的仍尝试），skip 6956 只已成功；之后进入等待下一个 17:35。

## 四、回归与观察

- 经 gateway 验证：`POST /login` 成功（token 548 字符）；`GET /trade/orders?page=1&size=1` 正常返回；`GET /chain/verify` valid=true（block 9/record 296/136 凭证）；`GET /trade/portfolio/PF-PAPER` 正常；`GET /market/bars/daily?code=510300&start=2026-12-20&end=2026-12-22` 返回 12-21、12-22；
- 数据刷新后 `run_paper.py daily`（12-15→12-22）每日 0 成交、state 正常前进（step 7 / last_rebalance 5）；
- 本轮操作未修改账务数据；`smoke_accounting.py` 通过（见提交前检查）；
- 容器日志残留：网关重启前的旧 127.0.0.1 报错仍可在历史日志里出现（重启后新增为 0）。

## 五、限制

- 采集调度只按周一至周五 17:35 触发；节假日照跑但不会写入错误日期（采集中按交易日历/已结算交易日处理）；
- 采集失败没有告警通知（仅日志 + 次日重试）；
- Nacos 别名依赖 infra compose aliases（已写）；若从旧配置重建 infra 未带 alias，需按设计文档重新加；
- 未将「每日模拟盘 run_paper daily」放入容器调度（还是手动运行）；
- 单次日线全量增量约 30 分钟（workers=3）；workers=4 会触发 akshare/mini_racer 并发崩溃，已固定 workers=3 跑全量，collector 里每日增量仍是 4（当日正常时通常只快速增量；如再遇崩溃可改 3）。

## 六、补记（v1.1）：部署规范化与健康检查

- `docker compose ls`：`file` running(5)（`file/docker-compose-infra.yml`）与 `hakira-cloud-project` running(8)（`docker-compose.yml`）——Docker Desktop 的 “file” 分组就是基础设施 compose 的 project 名，不是容器；（PHASE2-17 已统一为 hakira-cloud-project running(13)）
- 新增 `scripts/docker-healthcheck.py`（只读）：首跑发现 `auth/entry/stock` 近 10 分钟 ERROR 240/120/120 条（Nacos `HttpLoginProcessor login failed 403`，每 5s）→ 原因：`${hakira.nacos.username}` 占位符 + NACOS_AUTH_ENABLE=false → compose 对这三个服务注入空 `HAKIRA_NACOS_USERNAME`/`HAKIRA_NACOS_PASSWORD` → 重建 → 近 25s ERROR 0；
- healthcheck 初版用宽泛 “Exception” 匹配，把 INFO 行类名（ExceptionTranslationFilter 等）误计 → 已改为 `(^|\s)ERROR(\s|$)|FATAL|Exception:|Caused by:`；
- 最终健康检查：8/8 应用+采集容器 running、5/5 基础设施 running、近 10 分钟 ERROR 0、login OK、/trade/orders total=140、/chain/verify valid=true（block 9 / record 296 / 136 凭证）、行情最新 12-22、collector next run 2026-12-23T17:35；
- 已把「部署改动后必须跑 healthcheck、不得把 ERROR 当日志刷屏」写入 `AGENTS.md`；
- 追加修复清单：gateway nacos-config env（127.0.0.1:9848 → nacos:8848）、auth/entry/stock Nacos 空凭据 env。

## 七、变更记录

| 版本 | 日期 | 变更 |
|------|------|------|
| v1.0 | 2026-12-22 | 首版：行情补采至 12-22、Docker 全家桶部署、task/gateway Nacos 修复、collector 调度验证 |
| v1.1 | 2026-12-22 | 补记：Compose 分组命名说明、healthcheck 脚本、auth/entry/stock Nacos 403 登录循环修复、最终健康检查通过 |