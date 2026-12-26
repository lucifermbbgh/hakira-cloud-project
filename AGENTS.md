# AGENTS.md — hakira-cloud-project（账簿系统）

本项目是「财务账簿会计审计一体化系统」：Spring Boot 多模块后端（gateway/auth/entry/stock/trade/…）+ 独立 Vue 3 前端（`frontend/`）。

## 文档索引（改动前必读）

| 文档 | 作用 |
|---|---|
| `docs/INDEX.md` | 文档总索引 |
| `docs/requirements/ROADMAP.md` | **唯一**阶段顺序图与系统依赖图 |
| `docs/design/ARCHITECTURE.md` | 总体架构、长期设计、跨阶段遗留 |
| `docs/design/API-DOCUMENT.md` | **唯一权威**接口文档 |
| `docs/frontend/README.md` | **前端工程文档唯一入口**：交付进度、阶段三件套与联合开发约定 |
| `docs/conventions/COLLABORATION-AGREEMENT.md` | **前后端协作双方必读**：目录边界、接口协调、异步信箱、交付节奏 |
| `docs/conventions/NAMING-CONVENTIONS.md` | 命名约定 |
| `docs/conventions/DOCUMENTATION-STANDARDS.md` / `docs/conventions/目录约定.md` | 文档规范 / 目录与文件放置规则 |

## 运行环境

- 后端服务：gateway 9000 / auth 9010 / entry 9020 / stock 9030 / trade 9040 / quant 9045 / workflow 8085 / task 8086；前端**只能**调用网关 `http://localhost:9000`。
- 前端：`frontend/`，Node 22 LTS；开发用 `npm run dev`，Docker 用根目录 `docker compose up -d --build --no-deps frontend`，均为 `http://localhost:5173`（Vite `strictPort`，端口占用会失败）。
- 登录：`POST /login`，`username=admin&password=admin123`，表单格式。

## 前端约定（frontend/）

- 技术栈：Vue 3 + Vite + TS + Pinia + Vue Router 4 + Element Plus **2.14.9**（5.x 不存在）+ ECharts 5 + Axios。
- 所有请求经 `src/api/http.ts`：Bearer 注入、`Result<T>` 解包、401 清 token 回登录；新接口不得另建 axios 实例。
- `src/api/types/*.ts` 是 `openapi-typescript` 生成物，禁止手改；后端改接口后跑 `npm run typegen`。
- 交易与字典接口在 OpenAPI 中是 `Map<String,Object>`，由 `src/api/runtime.ts` 运行时适配，字段以真实响应为准。
- 金额统一 `formatAmount` + `decimal.js`；日期用 `formatDate`/`formatDateTime`；状态用 `StatusTag`；每页需 loading/空态/错误提示。
- 分页只能用于文档和真实契约明确支持的接口（当前已验证 `POST /entry/search`、`GET /audit/logs/page`），不得伪造服务端分页；缺口接口登记到当前阶段设计/前端 README，用空态占位，**禁止造假数据**。
- 校验：`npm run typecheck` → `npm run test:unit` → `npm run build` → `npm run test:e2e`（E2E 复用已启动的 5173）。
- 自动化测试**不执行**凭证保存/提交/审核/冲销/作废等后端写操作。

## 后端约定

- 接口变更必须同步 `docs/design/API-DOCUMENT.md`，并重新生成前端类型。
- 不改动与任务无关的模块；提交按模块拆分，示例提交信息风格：`feat(entry): …` / `fix(stock): …` / `docs: …`。

## 文档规范（强制）

- 阶段只写 `PHASE1-{NN}`（一期）、`PHASE2-{NN}`（二期）或 `PHASE3-{NN}`（三期），禁止路线代号与英文 Phase 写法；
- 不新建平行的路线/待办/就绪度/闸门/里程碑文档；顺序与依赖只进 `ROADMAP.md`，设计/进度/规划只进设计或测试文档；
- **除设计文档、测试文档外，新增任何文档前必须先询问用户**，说明目的、现有文档为何不能承载、归属与维护方式；
- 优先级只写 阻断/高/中/低，禁止 P 编号；
- 前端阶段只写 `FE-0`–`FE-7`（2026-12-26 用户批准 FE 重排：FE-6 实时风险与运营中心、FE-7 研究与实验工作台）；
- 新增/改名文档必须登记 `docs/INDEX.md`，并遵循 `docs/conventions/DOCUMENTATION-STANDARDS.md`；
- 提交前执行 `bash scripts/doc-lint.sh`（可安装 pre-commit：`bash scripts/install-git-hooks.sh`）。

## 交付习惯

- 每个阶段结束输出：变更文件清单、启动方式、验收步骤、验证命令结果。
- 不提交 `node_modules/`、`dist/`、`test-results/`、`.m2repo/` 等生成物。

## 运维与可观测性（PHASE2-11 起，必须遵守）

- 服务用 Docker Compose 运行：根 `docker-compose.yml`（`name: hakira-cloud-project`，`include: file/docker-compose-infra.yml`）是一个 project，共 **17** 容器（8 应用 + frontend + collector + Flink JM/TM + MySQL/Nacos/Kafka/Redis/Sentinel；PHASE3-02 起）。统一用根目录 `docker compose ...`（ps/logs/up/down/build）；`docker compose ls` 应只显示 `hakira-cloud-project running(17)`（另有无关的 mba-kb）。**不要**单独 `docker compose -f file/docker-compose-infra.yml up`。网络 `hakira_ledger_net` 是 external、MySQL 卷 `hakira_ledger_mysql_data` 固定名。若单独重建 Nacos（无卷，IP 会变），Nacos 就绪后必须 `docker compose up -d --force-recreate --no-deps gateway auth entry stock trade workflow task` 刷新 JVM DNS 缓存，否则 9848 connection refused；迁移时可用 `COLLECT_ON_START=0` 临时防盘中采集。
- 任何影响服务/配置的改动后，必须运行 `python3 scripts/docker-healthcheck.py`（只读，退出码 0=通过）：容器状态、近 10 分钟 ERROR 日志、gateway 登录与关键接口、行情新鲜度、collector 调度；**健康检查不通过或容器 Restarting 时不得宣称完成**。
- 日志中持续出现的 ERROR/Exception 必须查根因，**不得视为「只是刷屏」**。常用：`docker logs --since 5m hakira_ledger_<svc> | grep -E "(^| )ERROR|Exception:|Caused by:"`。
- 配置坑：task 的 `HAKIRA_DB_URL` 必须与其他服务一样带 `useSSL=false`（否则 Connector/J 8 走 TLS，每次 `JdbcTemplate` 关连接会报 `SSLException: closing inbound before receiving peer's close_notify`，健康检查失败；PHASE2-15）；Nacos host 用 `nacos:8848`（别名，不能用带下划线的容器名）；gateway 静态路由走 `HAKIRA_GATEWAY_URI_*`；gateway/task 的 Nacos 地址用 `SPRING_CLOUD_NACOS_DISCOVERY_SERVER_ADDR` 等环境变量；auth/entry/stock 的 `${hakira.nacos.username}` 占位符要注入空串（Nacos 鉴权关闭时不要传用户名）；trade 需 `KAFKA_BOOTSTRAP_SERVERS=kafka:9092`。
- 部署文档：`docs/design/phase2/PHASE2-11-MARKET-DAILY-DOCKER-DESIGN.md` 与测试报告。
