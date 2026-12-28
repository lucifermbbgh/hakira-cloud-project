# PHASE2-11 行情每日采集与 Docker 服务部署 — 设计文档

> **版本：** v1.2 · 2026-12-28
> **阶段：** PHASE2-11（行情运维 / Docker 化部署）
> **状态：** ✅ 开发/测试完成（待验收）
> **模块：** `docker-compose.yml`、`docker/Dockerfile.collector`、`data-collector/daily_scheduler.py`、`file/docker-compose-infra.yml`、`hakira-ledger-gateway/src/main/resources/application.yml`、`.dockerignore`

---

## 一、目标

1. 补齐最新行情（至 2026-12-22：日历/日线/指数/5 分钟线）；
2. 把每日行情采集做成常驻服务（每交易日 17:35），随应用一起部署；（17:35 的来源与更正见 §八）
3. 应用服务从本机 `java -jar` 进程切换到 **Docker Compose** 部署（基础设施 + 7 个应用服务 + 新增 collector 容器）。

## 二、Docker 拓扑（hakira_ledger_net）

| 容器 | 镜像 | 作用 |
|------|------|------|
| hakira_ledger_mysql / nacos / kafka / redis / sentinel | 既有 infra compose | 基础设施（未改数据） |
| hakira_ledger_gateway (9000) | hakira-cloud-project-gateway | 网关/JWT/路由 |
| hakira_ledger_auth (9010) | ...-auth | 登录/用户 |
| hakira_ledger_entry (9020) | ...-entry | 账簿/凭证/存证/事件消费 |
| hakira_ledger_stock (9030) | ...-stock | 库存 |
| hakira_ledger_trade (9040) | ...-trade | 交易/行情/组合风控/委托 |
| hakira_ledger_workflow (8085)、hakira_ledger_task (8086) | ...-workflow / ...-task | 审批流程 / 定时任务 |
| **hakira_ledger_collector**（无端口） | hakira-cloud-project-collector | **新增**：每交易日收盘后行情采集调度器 |

七个 `hakira-cloud-project-*` 容器就是 `docker-compose.yml` 里的 gateway/auth/entry/stock/trade/workflow/task 应用模块（原来以本机 java 进程运行，现改成容器，一份模块一份容器，不是重复部署）。

## 三、采集调度容器（PHASE2-11 新增）

**镜像** `docker/Dockerfile.collector`：`python:3.12-slim`（不装 apt/tzdata，`ENV TZ=CST-8` 用 POSIX 时区）→ `pip install -r data-collector/requirements.txt`（akshare 1.20.88、pymysql 2.2.8）→ COPY `data-collector/` → `CMD python -u daily_scheduler.py`。

**调度器** `data-collector/daily_scheduler.py`：

- 环境变量：`COLLECT_TIME=17:35`（固定 UTC+8）、`COLLECT_ON_START=1`（容器启动立即补采一次）、`SKIP_DAILY/SKIP_INDEX/SKIP_MINUTE=1`；
- **17:35 的来源与更正见 §八**：没有实测依据的保守设定，不是交易所/行情源标准。
- 每个工作日到点顺序执行（子进程 `python -m market_collector …`）：`sync-calendar` → `sync-daily --incremental --workers 4 --sleep 0.05 --retries 3` → `sync-index --retries 3` → `sync-minute --interval 5 --workers 3 --sleep 0.03 --retries 3`；
- 流程与宿主机 `scripts/market-collect-daily.sh` 一致（该脚本仍保留）；仅按周一至周五定时，节假日照跑但采集器按交易日历判定无新交易日 → 幂等；
- 时间计算用 `datetime.timezone(timedelta(hours=8))`，不依赖 `zoneinfo/tzdata`；
- 日志 stdout：`docker logs hakira_ledger_collector`。

**compose 服务**：

```yaml
  collector:
    build: { context: ., dockerfile: docker/Dockerfile.collector }
    container_name: hakira_ledger_collector
    environment:
      TZ: CST-8
      MARKET_DB_HOST: hakira_ledger_mysql
      MARKET_DB_PORT: "3306"
      MARKET_DB_NAME: hakira_ledger_dev
      MARKET_DB_USER: root
      MARKET_DB_PASSWORD: root
      COLLECT_TIME: "17:35"
      COLLECT_ON_START: "1"
    networks: [hakira_ledger_net]
    restart: unless-stopped
```

## 四、切到 Docker 部署时的必要修复

| # | 问题（原 compose 配置） | 处理 |
|---|------------------------|------|
| 1 | 7 个服务 `SPRING_APPLICATION_JSON` 里 Nacos 主机 `hakira_ledger_nacos` 含下划线 → Java Nacos gRPC 客户端 URI 解析失败（`Invalid host or port: hakira_ledger_nacos 9848`）→ gateway/auth/entry/stock/task 启动失败重启 | 给 Nacos 容器增加合法 DNS 别名 **nacos**（已 `docker network connect --alias nacos`，并在 `file/docker-compose-infra.yml` 的 nacos 服务 `networks.aliases: [nacos]` 持久化）；compose 中 Nacos host 改为 `nacos:8848` |
| 2 | gateway 有静态 localhost 路由（`http://localhost:9010/9020/9030/9040/8085/8086`，如 trade-api、market-api、docs-*） | `application.yml` 参数化为 `${HAKIRA_GATEWAY_URI_<NAME>:http://localhost:<port>}`（本地默认不变），compose 对 gateway 设置 `HAKIRA_GATEWAY_URI_*` 为 `http://<service>:<port>` |
| 3 | gateway 的 nacos-config starter 在 bootstrap 阶段连 `127.0.0.1:9848` 持续报错（`_config-0 Fail to connect server … after trying N times`） | gateway 环境增加 `SPRING_CLOUD_NACOS_CONFIG_SERVER_ADDR=nacos:8848`、`SPRING_CLOUD_NACOS_DISCOVERY_SERVER_ADDR=nacos:8848` |
| 4 | **task** `application.yml` 没配置 `spring.cloud.nacos.discovery.server-addr`（也未用 `hakira.nacos.host` 占位符）→ Nacos 客户端默认 127.0.0.1:8848 → 注册失败 → `NacosException: Client not connected, current status:STARTING` → 容器 `Restarting (1)` | task 环境增加 `SPRING_CLOUD_NACOS_DISCOVERY_SERVER_ADDR=nacos:8848`、`SPRING_CLOUD_NACOS_CONFIG_SERVER_ADDR=nacos:8848` |
| 5 | trade 的 outbox relay 需要 Kafka 但 compose 未给 trade 传 `KAFKA_BOOTSTRAP_SERVERS`（默认 localhost:29092） | trade 环境增加 `KAFKA_BOOTSTRAP_SERVERS: kafka:9092` |
| 6 | Docker 构建上下文过大（.venv 242M、raw 413M、out-* 等） | `.dockerignore` 追加 `data-collector/.venv`、`data-collector/raw`、`**/__pycache__`、`trade-sim/out*` |
| 7 | Python 基础镜像 + apt-get tzdata 在构建时超时 | collector 镜像不装 apt，用 `TZ=CST-8`；`python:3.12-slim` 先 `docker pull` 再 build |

> 本次运行环境（DSH 沙箱）中 docker CLI 不能在 `~/.docker` 写 buildx 活动文件：用 `DOCKER_CONFIG=$PWD/.runtime/docker`（已复制 `cli-plugins`、`config.json`、`contexts`）。这是本机执行环境的处理，不影响仓库/其它机器。

## 五、操作命令

```bash
# 基础设施（已起则跳过）
docker compose -f file/docker-compose-infra.yml up -d
# 建镜像（需先 mvn package 生成各服务 jar；本次已建）
docker compose build
# 启动全部应用 + collector
docker compose up -d
docker compose ps
docker logs -f hakira_ledger_collector
# 如需重启某服务
docker compose up -d --force-recreate gateway
```

## 六、范围外 / 后续

- 没有为「每日模拟盘 run_paper daily」加容器定时（仍是宿主机/手动；可后续加 paper-scheduler 容器）；
- 无采集告警/失败重试之外的通知；无 K8s/外部监控；
- 采集器的节假日只依赖周一–周五 + 交易日历无数据判定（不做中国节假日判断）；
- Nacos 别名依赖 infra compose 的 alias（运行中的容器已手动 connect；重建议务必带新配置）。

## 七、部署规范化补充（v1.1）

- **Compose 项目命名**：`docker compose ls` 显示两个 project：`file`（来自 `file/docker-compose-infra.yml`，5 个基础设施容器）与 `hakira-cloud-project`（根 `docker-compose.yml`，7 应用 + collector）。Docker Desktop 的 “file” 是 **Compose 项目分组**（不是容器，也不是额外的文件服务）；CLI `docker ps -a` 里看到的是 hakira_ledger_mysql/nacos/kafka/redis/sentinel。重命名 project 会重建容器，本次不动；后续维护窗口可给两个 compose 加 `name:` 统一命名。 **PHASE2-17 已统一：根 compose include infra，hakira-cloud-project running(13)，`file` 组消失。**
- **一键健康检查** `scripts/docker-healthcheck.py`（只读，退出码 0/1）：容器运行状态（8 应用/采集 + 5 基础设施）、近 10 分钟日志 ERROR/Exception 计数、gateway 登录、/trade/orders、/chain/verify、交易日历 vs 510300 最新日线、collector 下一调度时间。
- **AI 运维约束**（写入 `AGENTS.md`）：每次服务/配置变更后必须运行健康检查；任何容器 Restarting 或日志持续 ERROR 必须定位首因（不得视为“只是刷屏”）；健康检查失败前不得宣称完成。
- **补修 Nacos 403 登录循环**：健康检查暴露 auth/entry/stock 近 10 分钟 ERROR 240/120/120 条，`naming.security HttpLoginProcessor login failed 403` 每 5s 一次。原因：这三个服务的 yml 有 `username: ${hakira.nacos.username}` / `password: ${hakira.nacos.password}` 占位符，而 Nacos 鉴权关闭（NACOS_AUTH_ENABLE=false）且 compose 未提供值 → 客户端仍尝试登录被拒。处置：compose 给 auth/entry/stock 注入 `HAKIRA_NACOS_USERNAME: ""`、`HAKIRA_NACOS_PASSWORD: ""`（空 → 客户端跳过 login），重建后近 25s ERROR=0，健康检查通过。

## 八、17:35 采集时点依据与更正（2026-12-28 补记）

**结论：17:35 没有实测依据。它是 PHASE2-11 当时选的保守盘后时间，不是交易所规定、不是行情源 SLA，也不能作为程序/对话的阻塞点。**

### 8.1 当时的选择依据（如实记录）

- 仓内 `data-collector/README.md` 的宿主机 cron 示例是 `30 17 * * 1-5`（17:30）；容器化 `daily_scheduler.py` 的 `COLLECT_TIME` 设成 17:35，compose 同样——只是比原来的 17:30 晚 5 分钟；
- 当时唯一的出发点是：A 股 15:00 收盘，Sina/腾讯/东财的日线不是收盘瞬间就可取，怕太早采到空数据/被限流，所以留了“盘后 2 小时 35 分”的安全余量；
- **设计文档当时只写了 `COLLECT_TIME=17:35` 的设定，没有写任何来源、测量或对比**（§三为原文）。这是不足：后来的人容易误以为这个时间有硬依据。

### 8.2 事后实测（只作校准，不改变原设定的事实）

- 2026-12-28 15:10 左右，直接调用新浪日线接口：600036、000001 的 2026-12-28 日线均返回 0 行 → 收盘后立刻采当天日线不一定有数据；
- 2026-12-24 16:45 曾手动补采成功（12-24 日线已可取）→ 说明 17:35 至少在那天不是最早可用时间，偏保守；
- 同日探测东方财富接口触发了 `Push2RateLimitError` → 太早或反复轮询可能被限流；不宜简单改成 15:05 密集轮询；
- 这些只是单日样本，不能得出“行情源一定在 X 点更新”的 SLA。

### 8.3 更正与硬性教训（后续必须遵守）

1. **17:35 只能作为旧日线批采的保守调度时间；不得把它当作“只能等”的理由，也不得让程序/agent 在该点前 sleep 等待。**
2. 采数前先检查数据是否可用；未就绪才做有限次退避重试（有限次数、有上限），不要无限 while sleep，更不要把等待作为不行动的理由。
3. 想提前，必须用实际数据测出稳定可用时点（连续几个交易日 15:05 起探少量代表标的、取稳定点 + 缓冲）；`COLLECT_TIME` 可通过环境变量改；未测前不要乱猜一个新时间。
4. **不要把日终批采和盘中价格混为一谈**：本文件说的是 T 日日线入 `market_daily_bar`；盘中价格/动态市值要有独立的实时/快照行情链路（如 Phase3 的 watch-quote 60 秒快照），不能被 17:35 的日终采集封锁；
5. 这只是一条日终采集的调度缺陷，**不改变**“收盘后决策 → 下一交易日开盘执行”的防未来函数口径。

### 8.4 关联事实

- `daily_scheduler.py` 到 17:35 前只是 `time.sleep(min(remaining,300))` 看表：每天打印一条 `next run ... (sleep Ns)`，不请求行情源；它不解释“不断等待”的整体观感。
- （Phase3 当前）还有独立的 watch-quote 约 60 秒 / watch-announcement 约 600 秒轮询；它们与这里的 17:35 日终采集无关。
- 这段补记是 2026-12-28 对 17:35 成因而做的纠正；原设计正文保留，不改写成看起来有依据的伪历史。

## 九、变更记录

| 版本 | 日期 | 变更 |
|------|------|------|
| v1.0 | 2026-12-22 | 首版：行情补采至 12-22、每日采集容器、7 个应用服务 Docker 化及必要修复 |
| v1.1 | 2026-12-22 | 补充：Compose 项目命名说明、docker-healthcheck.py、AGENTS 运维约束、auth/entry/stock Nacos 403 登录循环修复 |
| v1.2 | 2026-12-28 | 补记 17:35 的来源与更正：无实测依据的保守缓冲；不得当程序/对话阻塞点；与盘中行情链路分开 |
