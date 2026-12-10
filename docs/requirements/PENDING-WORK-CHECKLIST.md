# 账簿系统 — 待推进工作清单（Backlog）

> **文档 ID：** DOC-PENDING
> **版本：** v1.2 · 2026-12-08
> **状态：** 活跃
> **用途：** 把「文档与代码不一致」「未完成功能」「工程质量」「本机环境」「Docker 镜像」「迁移适配」「V3 前置」统一收口为一份可排序、可勾选的执行清单
> **使用方式：** 每项含 ID / 优先级 / 预估工期 / 依赖 / 验收口径；按第 10 节的 Sprint 顺序推进
> **关联文档：** [V3 需求分析](V3-BLOCKCHAIN-QUANT-REQUIREMENTS.md) · [交易路线](QUANT-TRADING-ROADMAP.md) · [交付闸门](DELIVERY-GATES.md)
> **定位：** 执行台账（Backlog），不是需求/路线文档。范围与目标以 `requirements/` 下的路线图和需求文档为准；本清单只回答“还差什么、证据、优先级”。

---

## 0. 结论摘要

1. **代码基线是干净的**：master @ 304e1a04（2026-08-19），13 模块中 11 个可构建模块在 Mac（JDK 21）上 `mvn package` 全部成功；flink/spark 只有启动类所以未纳入构建。
2. **文档口径大于实际能力**：ROADMAP/ARCHITECTURE 宣称「16 阶段全部完成」，实测 PHASE1-03（审批流/批处理）与 PHASE1-06（Flink/Spark）只有脚手架 + demo。
3. **本机环境缺三样东西**：业务数据库/注册中心没起、Docker 缺 8 类项目镜像、Python 数据栈与 pnpm 未装。JDK/Maven/Node/Docker 本体都在。
4. **阻断级业务缺陷有 5 个**：网关漏路由、网关认证绕过、审计操作人恒为 system、库存结转凭证绕过期间锁、数据库初始化不可复现。
5. **V3（区块链 + 量化 + 前端）不需要推翻现有代码**：现有会计域逻辑（PHASE1-02/05/07~15）是资产，V3 采用「双写 → 对账 → 切换」的绞杀者模式改造，详见 V3 需求与交易路线。
6. **当前执行主线是交易闭环**（A 股 PHASE2-01–06）：PHASE2-01 模拟器已跑通 118 笔（合成行情），设计/详设/测试三件套已产出；文档总入口见 [INDEX.md](../INDEX.md)。

---

## 1. 清单使用规则

### 1.1 优先级定义

| 级别 | 含义 | 处理窗口 |
|------|------|---------|
| **阻断** | 阻塞系统运行、存在安全/审计硬伤 | 立即（Sprint 0-1） |
| **高** | 业务闭环缺失，影响可演示 / 可验收 | 4 周内 |
| **中** | 工程质量与可运维性 | 随里程碑滚动 |
| **低** | 优化项、可延后 | 有空档再做 |

### 1.2 状态定义

`待办` → `进行中` → `待验收` → `已完成` ／ `搁置（记原因）`

### 1.3 工期口径

人日（1 人日 = 1 名熟练开发 6 小时有效产出）；AI 辅助可压缩 30%~50%，但涉及环境搭建、多机调试、合规核验的项不折算。

### 1.4 复核办法

1. **每条完成项必须有证据**：命令 / 测试报告 / 接口响应 / 文档链接，写在“现状与证据”列；
2. **复核顺序**：D（文档口径）→ F（功能）→ Q（工程质量）→ E/I（环境/镜像）→ M（迁移）→ B（V3 前置）；
3. 状态使用 1.2 词表；`✅` 只用于**有证据**的项，未验证的写“待验收”；
4. **每个闸门复核一次**（见 [DELIVERY-GATES.md](DELIVERY-GATES.md)）：关闭已完成项、调整未完成项优先级；
5. 复核命令：`bash scripts/doc-lint.sh`、`mvn -DskipTests package`、关键接口 curl 冒烟；
6. 某类全部关闭后，整节移入「已完成归档」，不再保留逐条明细。

### 1.5 与需求/路线图的分工

| 文档 | 回答的问题 | 更新时机 |
|------|------------|----------|
| ROADMAP / QUANT | 做什么、按什么顺序 | 阶段/路线调整 |
| V3 需求 / VISUALIZATION | 为什么做、验收标准 | 需求变化 |
| **本清单** | 还差什么、证据、优先级 | 每次修复/闸门复核 |
| DELIVERY-GATES | 何时交给前端、冻结哪版 API | 闸门切换 |

---

## 2. A 类｜文档与已开发内容不一致（D）

| ID | 事项 | 现状与证据 | 期望结果 | 优先级 | 预估 |
|----|------|-----------|---------|---|------|
| D-01 | 阶段完成度口径失真 | [ROADMAP.md](ROADMAP.md) 16 阶段全标 ✅；实际 PHASE1-03 批处理为日志空壳、PHASE1-06 模块仅 11 行启动类 | ROADMAP 增加「完成度分级」列（真正落地 / 框架就绪 / demo），PHASE1-03/06 降级标注 | 阻断 | 0.5 |
| D-02 | API 文档列了网关不可达的接口 | [API-DOCUMENT.md](../design/API-DOCUMENT.md) §8 写「网关入口 :9000」，但 [gateway/application.yml](../hakira-ledger-gateway/src/main/resources/application.yml#L19-L66) 只路由 /login /user /entry /stock /config /workflow /task | 二选一：补 8 组路由（推荐，见 F-01），或文档改为「直连 :9020」 | 阻断 | 0.5 |
| D-03 | README 业务流程含未实现环节 | [README.md](../../README.md) 流程图有「双向核对 → 复核审批 → 自动签字」；docs 全库检索「双向核对」0 命中，代码无实现 | README 标注「规划中」，或在 V3 文档接管该流程设计 | 高 | 0.5 |
| D-04 | 目录约定未覆盖新增文件 | [目录约定](../conventions/目录约定.md) 未列 `docker-compose-bigdata.yml` 与 8 个 `phase*.sql` | 补齐文件表 + SQL 执行顺序（见 F-16） | 高 | 0.5 |
| D-05 | 架构文档端口表不全 | [ARCHITECTURE.md](../design/ARCHITECTURE.md) §7.2 只列 gateway/auth/entry/stock；实际还有 workflow 8085、task 8086、config 3377 | 补全端口表，并标注 V3 新增端口段规划 | 高 | 0.5 |
| D-06 | PHASE1-06 设计文档自相矛盾 | [PHASE1-06-BIG-DATA-DESIGN.md](../design/phase1/PHASE1-06-BIG-DATA-DESIGN.md) 头部状态「🚧 实施中」，ROADMAP 却标 ✅ | 统一状态，改为「基建完成 / 作业未实现」 | 高 | 0.5 |
| D-07 | 测试报告不可回归 | 各阶段 TEST-REPORT 均为 ad-hoc 运行时验证记录（如 P16「mktemp + 重启 entry」），无自动化用例 | 增加「验证方式」字段区分「自动化/手工」，并把可自动化项迁入测试工程 | 中 | 2 |
| D-08 | 遗留项分散 | PHASE1-08 §七（Flowable 对接）、PHASE1-13 §七（坏账比例硬编码）、PHASE1-16 §七（RBAC/多租户）、PHASE1-04 §五（Nacos 外部存储） | 统一收敛到本清单（已收录为 F-06/F-08/F-10/F-11/F-13、I-02） | 中 | 0.5 |
| D-09 | 缺运行手册 | 从零起服务需要：起 infra → 手工跑 10 个 SQL → 起 4 服务 → 登录；无任何文档串联 | 新增 `docs/RUNBOOK.md`（见 Q-06） | 阻断 | 1 |
| D-10 | 新规划无入口 | 本文档 + V3 两份文档尚未被 README / ROADMAP 索引 | README 增加「文档索引」，ROADMAP 增加 V3 章节指针 | 中 | 0.5 |

---

## 3. B 类｜功能未完成（F）

| ID | 事项 | 现状与证据 | 期望结果 | 优先级 | 预估 |
|----|------|-----------|---------|---|------|
| F-01 | 网关漏 8 组业务路由 | `/closing/**` `/report/**` `/cost/**` `/asset/**` `/aging/**` `/baddebt/**` `/budget/**` `/audit/**` 均无路由，只能直连 :9020 | 网关补齐路由 + 统一挂 `JwtAuth` 过滤器 | 阻断 | 0.5 |
| F-02 | 网关认证绕过 | `spring.cloud.gateway.discovery.locator.enabled: true` 自动生成 `/<服务名>/**` 路由，且不挂 JWT 过滤器 → 可免令牌直调内部接口 | 关闭 locator，或为 locator 路由统一加默认过滤器 | 阻断 | 0.5 |
| F-03 | 审计操作人恒为 system | [AuditServiceImpl.java#L47](../hakira-ledger-entry/src/main/java/com/hakira/ledger/entry/service/impl/AuditServiceImpl.java#L44-L47) 硬编码 `setOperator("system")`；网关其实已注入 `X-User-Name`（[JwtAuthGatewayFilterFactory.java#L86](../hakira-ledger-gateway/src/main/java/com/hakira/ledger/gateway/filter/JwtAuthGatewayFilterFactory.java#L86-L88)） | entry 增加拦截器读取 X-User-* → 写审计 operator | 阻断 | 1 |
| F-04 | 审计覆盖范围过窄 | 仅记录 `POST_ENTRY` / `REVERSE_ENTRY` / `CLOSE_PERIOD`；审核/驳回/作废、资产折旧、成本分配、预算变更、登录与用户操作全无日志 | 定义审计事件矩阵（操作 × 实体），补齐关键节点；登录成功/失败单独审计 | 高 | 3 |
| F-05 | 库存结转凭证绕过期间锁与审计 | [CostTransferMapper.java](../hakira-ledger-stock/src/main/java/com/hakira/ledger/stock/mapper/CostTransferMapper.java) 直接 INSERT `journal_entry(status=POSTED)`，不校验 `accounting_period`、不写 audit_log | 抽出「记账写入」共享组件；或改为 stock 调 entry 的 Feign 接口 | 阻断 | 2 |
| F-06 | 批处理对账是空壳 | [DailyReconciliationJob.java#L31](../hakira-ledger-task/src/main/java/com/hakira/ledger/task/batch/DailyReconciliationJob.java#L31-L52) tasklet 只打日志，无 SQL | 落真规则：借贷不平、期末余额勾稽、库存流水与凭证一致性；输出对账结果表 | 高 | 3 |
| F-07 | MQ 未接入业务 | [MqTopicEnum.java](../hakira-ledger-mq/src/main/java/com/hakira/ledger/mq/enums/MqTopicEnum.java) 7 个 topic 全空转；entry/stock 记账后不投递事件 | 记账成功投递凭证事件（含幂等键），供 Flink/审计消费 | 高 | 2 |
| F-08 | Flowable 审批流未接 entry | workflow 服务 H2 内存库、delegate 为 demo（[LedgerValidationDelegate.java](../hakira-ledger-workflow/src/main/java/com/hakira/ledger/workflow/delegate/LedgerValidationDelegate.java)）；entry 用本地状态机 | 按 PHASE1-08 §七 任务推进：MySQL 持久化 + Nacos + entry 调 workflow + 回调改状态 | 高 | 6 |
| F-09 | Flink/Spark 作业未实现 | 两模块仅含 `main()`；集群未部署；只有 [analysis/reconciliation.py](../analysis/reconciliation.py) 手工 demo | V3 中改用「Kafka + Flink 实时审计 + PySpark 批量对账」，Java 模块降级为 submission client 或直接退役 | 中 | 见 V3 |
| F-10 | RBAC 未启用 | [WebSecurityConfig.java](../hakira-ledger-auth/src/main/java/com/hakira/ledger/auth/config/WebSecurityConfig.java) 中 `hasAuthority/hasRole` 全部注释；网关只验签名不校验权限 | 设计 用户-角色-权限 模型并落地到网关/服务注解 | 高 | 5 |
| F-11 | 多租户未做 | 全部业务表无 `tenant_id`；PHASE1-16 §七 已标为待规划 | V3 一并设计（建议租户维度进链上命名空间/通道） | 中 | 8 |
| F-12 | Redis 未使用 | README 技术栈列了缓存，代码 0 引用 | 二选一：删除声明，或落地会话/热点缓存（V3 前不投入） | 低 | 0.5 |
| F-13 | 坏账计提比例硬编码 | [BadDebtServiceImpl.java](../hakira-ledger-entry/src/main/java/com/hakira/ledger/entry/service/impl/BadDebtServiceImpl.java) 账龄比例写死 | 抽象为策略表 `baddebt_policy`，支持按账龄段配置 | 中 | 1.5 |
| F-14 | 账龄未处理部分核销 | 账龄按原始发生额净额分段，未扣减核销/收回金额 | 增加「已核销/已收回」抵扣，输出余额口径 | 中 | 2 |
| F-15 | 缺期间反结账（reopen） | 仅 OPEN→CLOSING→CLOSED 单向；误结账无法回退 | 增加受控 reopen：CLOSED→OPEN（需审批 + 审计 + 校验无后续期间已结账） | 中 | 2 |
| F-16 | 报表科目口径硬编码 | [ReportServiceImpl.java](../hakira-ledger-entry/src/main/java/com/hakira/ledger/entry/service/impl/ReportServiceImpl.java) 利润表科目（6001/6401/6601…）写死 | 引入报表模板表（行次-取数公式），支持准则变体 | 中 | 4 |
| F-17 | 凭证号并发重复风险 | `generateVoucherNo` 用 `MAX(voucher_no)+1`，`voucher_no` 无唯一约束 → 并发录入可能重号 | 加唯一索引 + 重试，或改用号段/序列号发号器 | 高 | 1 |
| F-18 | 电子会计档案缺失 | 无凭证附件、归档、保留期、销毁流程 | V3 并入链上存证 + 对象存储，按《会计档案管理办法》设计 30 年/永久保留 | 中 | 见 V3 |
| F-19 | **Sentinel 在当前环境导致业务 500** | 首次冒烟：`POST /entry/post` 返回 88888；根因 Sentinel `ContextUtil` 静态初始化 → JUL FileHandler 写入 `~/logs/csp` 失败（`NoSuchFileException`），异常中断请求链 | 已用 `--spring.cloud.sentinel.enabled=false` 规避；后续按 ADR-011 移除依赖 | 阻断 | 0.5 |
| F-20 | Nacos 3.x 客户端登录 403 刷屏 | 服务端 `NACOS_AUTH_ENABLE=false`，客户端仍以 nacos/nacos 调 `/v1/auth/users/login` → 403；仅噪音，不影响注册 | 升级 nacos-client 或去掉用户名密码配置 | 中 | 0.5 |
| F-21 | 环境防呆未实现 | 应用不校验 `app.env` 与库名是否匹配，误连 uat 库不会报错 | 启动打印 env/schema + 库名白名单校验 | 中 | 1 |
| F-22 | UAT 未做账号只读 | UAT 库与 dev 用同一个 root 账号，人工可直接改数据 | 建 `ledger_app`（读写）/ `ledger_readonly`（只读）账号，UAT 仅应用可写 | 中 | 1 |

---

## 4. C 类｜工程质量（Q）

| ID | 事项 | 现状与证据 | 期望结果 | 优先级 | 预估 |
|----|------|-----------|---------|---|------|
| Q-01 | 无集成测试 | 仅 `hakira-common` 4 个单测；业务模块 0 测试 | 建立测试金字塔：Service 单测（JUnit5+Mockito）+ 接口集成测试（Testcontainers MySQL） | 高 | 6 |
| Q-02 | 无 CI | 无 `.github/workflows`、无 GitLab CI | GitHub Actions：编译 + 单测 + 镜像构建 | 中 | 2 |
| Q-03 | 可观测性缺失 | 无日志聚合、无 trace、无 metrics；Sentinel dashboard 配了但未部署 | 日志 JSON 化 + Prometheus/Grafana + 可选 SkyWalking | 中 | 5 |
| Q-04 | 密钥明文入库 | [auth/application.yml](../hakira-ledger-auth/src/main/resources/application.yml) 含 GitHub OAuth client-secret；gateway/auth 共享 JWT secret 明文；DB root/root | 迁入 Nacos 加密配置 / 环境变量；轮换已泄露的 OAuth secret | 阻断 | 1.5 |
| Q-05 | 应用无容器化 | 无 Dockerfile、无 nginx 配置、无应用 compose | 每服务 Dockerfile + compose 一键起 | 中 | 3 |
| Q-06 | schema 初始化不自动 | [mysql-init/init.sql](../file/mysql-init/init.sql) 只建 3 个空库；业务表需手工按序跑 10 个脚本 | 建 `db/init/` 编号脚本 + `init-schema.sh`（见 RUNBOOK） | 阻断 | 1 |
| Q-07 | 无 OpenAPI 契约 | ✅ 已引入 springdoc 2.3.0：网关聚合 UI + 各服务 /v3/api-docs；**待办**：前端 openapi-typescript 生成类型 | 类型由 OpenAPI 自动生成 | 高 | 1 |
| Q-08 | 日志规范/脱敏 | 无统一日志字段；凭证金额、对手方等未分级 | 定义日志分级与脱敏规则，禁止打印密码/token | 中 | 1 |

---

## 5. D 类｜本机开发环境（E）

> 实测时间 2026-12-07，主机 MacBook（Apple M5 Pro / arm64 / macOS），磁盘 926G（可用 710G）。

| ID | 项 | 实测结果 | 结论 / 需要做什么 | P |
|----|----|---------|------------------|---|
| E-01 | JDK | `openjdk@21 21.0.13`（`JAVA_HOME=/opt/homebrew/opt/openjdk@21`）；`/Library/Java/JavaVirtualMachines` 仅有 `openjdk-21.jdk`；brew 另装了 `openjdk 27.0.1`（未进 JVM 目录） | ✅ 够用（项目 target 17，JDK 21 编译通过）。**可选**装 JDK 17 做严格对齐；27 不要用 | 低 |
| E-02 | Maven | `3.10.0` ✅；但 `~/.m2` 不存在 | ✅ 可用。**首次构建需下载约 440MB 依赖**；建议先跑一次 `mvn -DskipTests package` 预热 | 高 |
| E-03 | Node / npm | `node v26.13.1`、`npm 11.20.0` ✅；`pnpm` 未安装 | 前端工程若用 pnpm 需 `npm i -g pnpm`；V3 前端建议锁定 Node 22 LTS（26 过新，部分构建链未适配） | 中 |
| E-04 | Python | `Python 3.13.18` + `pip 26.2.2` + `uv` ✅；pandas / numpy / fastapi / pyspark **均未安装** | V3 数据线需 `uv` 建虚拟环境并装 pandas、polars、pyarrow、duckdb、fastapi、uvicorn、scikit-learn、vectorbt（按需） | 中 |
| E-05 | Docker | `Docker 29.9.3` + `Compose v5.7.0` ✅；daemon 走代理 `http.docker.internal:3128`，实测 `docker pull busybox` 成功 | ✅ 可用。注意 shell 直连 `registry-1.docker.io` 超时，**`docker manifest inspect` 之类 CLI 直连会失败，拉镜像仍可用** | 高 |
| E-06 | 端口占用 | 3000、8000 被其他项目容器占用；3307 / 8080 / 8081 / 8088 / 8848 / 9000 / 9010 / 9020 / 9030 / 9848 / 9876 / 9090 / 7077 **全部空闲** | ✅ 本项目端口无冲突；V3 新增端口建议从 10000+ 起规划 | 中 |
| E-07 | 磁盘 | 可用 710Gi；项目目录 666M（含构建产物） | ✅ 足够（镜像约 8-10G，链与数据仓库另需 50G+） | 低 |
| E-08 | Git | `git 2.50.1` ✅，工作区干净，无未提交改动 | ✅ | 低 |
| E-09 | 时区/编码 | `Asia/Shanghai`；文件 UTF-8 | ✅ 无需调整 | 低 |
| E-10 | **服务进程的 HOME 需重定向** | Nacos 客户端缓存写 `~/nacos`、Sentinel 日志写 `~/logs/csp`；在受限执行环境下写入失败 | 已提供 `scripts/start-service.sh`（`HOME=.runtime/home`）；正式开发机可直接用宿主 HOME | 高 | 0.2 |

---

## 6. E 类｜Docker 镜像与基础设施（I）

> 现状：本机镜像只有 `busybox`、`hello-world`、`new-api`、`sillytavern` —— **本项目镜像 0 个**。
>
> **体积口径（2026-12-07 实测，Docker Hub API 按平台读取）**
> - **下载量** = 镜像层压缩后总和（真实网络流量，精确值）
> - **磁盘占用** = 解压后占用（**实测倍率约 3.7~5.0×**，比早期估算高，详见 6.2 修正）
> - 介质：macOS arm64（Apple M5 Pro），默认拉 arm64；无 arm64 的镜像需 `platform: linux/amd64` 走 Rosetta（性能约 -20%~30%）

### 6.1 实测体积总表

| ID | 镜像 | 用途 | 平台 | 下载(压缩) | 磁盘(估算) | P |
|----|------|------|------|-----------|-----------|----|
| I-01 | `mysql:8.0` | 会计库（宿主 3307） | arm64 | **218.5 MB** | **1.09 GB（实测）** | 阻断 ✅ 已部署 |
| I-02 | `nacos/nacos-server:v3.2.3` | 注册/配置中心（8848/9848/8088） | arm64 | **542.2 MB** | **1.99 GB（实测）** | 阻断 ✅ 已部署 |
| I-03 | `nginx:1.27-alpine` | 前端静态托管 / 反向代理 | arm64 | 20.8 MB | ~55 MB | 高 |
| I-04 | `node:22-alpine` | 前端构建（也可用宿主 Node 26） | arm64 | 58.3 MB | ~150 MB | 中 |
| I-05 | `fiscoorg/fiscobcos:v3.12.1` | **V3 联盟链节点（已定 FISCO）** | **amd64 only** | 69.7 MB | ~180 MB | M3 |
| I-06 | `apache/kafka:3.8.0` | 事件总线（V3 主选） | arm64 | 197.1 MB | ~500 MB | M4 |
| I-07 | `apache/rocketmq:5.3.1` | 现有 MQ 模块（过渡保留） | arm64 | 181.2 MB | ~450 MB | 高 |
| I-08 | `flink:1.18.0-scala_2.12` | 流处理（V3 主选） | arm64 | 544.8 MB | ~1.5 GB | M4 |
| I-09 | `apache/spark:3.5.0` | 批处理（V3 改用 PySpark 则仅研究用） | arm64 | 500.1 MB | ~1.3 GB | M4 |
| I-10 | `clickhouse/clickhouse-server:24.8` | 行情/链上分析列存 | arm64 | 164.3 MB | ~450 MB | M5 |
| I-11 | `postgres:16` | 特征库 / BFF 元数据 | arm64 | 157.1 MB | ~430 MB | M5 |
| I-12 | `python:3.12-slim` | 数据服务构建 | arm64 | 41.5 MB | ~110 MB | M5 |
| I-13 | `redis:7-alpine` | 缓存（**已部署容器 6379，业务未接入**） | arm64 | 16.1 MB | **59.3 MB（实测）** | 低 ✅ 已部署 |
| I-14 | `minio/minio` | 凭证附件/原始数据 | **待确认** | ~150 MB（估） | ~350 MB | M5 |
| I-15 | `bladex/sentinel-dashboard:1.8.10` | 限流控制台（**已部署 8858，业务未接入**） | arm64 | 182.4 MB | **531 MB（实测）** | 低 ✅ 已部署 |

### 6.2 分组小计与下载预算

| 分组 | 镜像 | 下载合计 | 磁盘合计（估） | 何时需要 |
|------|------|---------|--------------|---------|
| **G0 立即（M0）** | mysql + nacos | **760.7 MB** | **3.08 GB（实测）** | ✅ 已完成 2026-12-07 |
| G1 前端（M1） | nginx（+可选 node） | 20.8 MB（+58.3） | ~55 MB（+150） | W03 |
| G2 链（M3） | fisco bcos | 69.7 MB | ~180 MB | W10 |
| G3 大数据（M4） | kafka + rocketmq + flink + spark | 1,423.2 MB | ~3.75 GB | W16 |
| G4 数据平台（M5） | clickhouse + postgres + python + minio | ~513 MB | ~1.34 GB | W20 |
| G5 可选 | redis + sentinel | 198.5 MB | **590 MB（实测）** | ✅ 已完成 2026-12-07 |
| **全量合计** | 15 个镜像 | **≈ 2.8 GB** | **≈ 10.5 GB（按实测倍率估）** | |

> 结论：G0 已下载 **761 MB / 实测占盘 3.08 GB**（`docker images`: mysql 1.09 GB + nacos 1.99 GB）。全量预计 ~2.8 GB 流量 / **~10.5 GB** 磁盘，本机 710 GB 可用空间无压力。**注意：早期按 2.5× 估算偏低，实际倍率 3.7~5.0×，后续按 4× 预估。**

### 6.3 注意事项

- **FISCO BCOS 只有 amd64**：`fiscoorg/fiscobcos:v3.12.1` 实测无 arm64 manifest。Mac 上必须 `platform: linux/amd64`（Rosetta 转译）。若对链性能敏感，备选：源码交叉编译 arm64，或把链节点放在 x86 云主机上。
- **Nacos 是最大单件**（542 MB / ~1.1 GB）：如果只是本地开发，可考虑先用 `nacos/nacos-server` 的较小版本，但项目文档锁 3.2.3，暂不替换。
- **minio 仓库地址待确认**：Docker Hub 的 `minio/minio` tags 接口返回 404（可能已迁移），V3-M5 前再核实（备选 `quay.io/minio/minio`）。
- `docker-compose-bigdata.yml` 使用 `external: true` 的 `hakira_ledger_net` 网络，**必须先起 `docker-compose-infra.yml`**，否则报网络不存在。
- Spark Master Web UI 映射宿主 `8080`；Sentinel dashboard 已改用 **8858**（容器内 8858，镜像内置端口），**冲突已解除**（M-04 关闭）。
- 拉取后执行 `docker system df -v` 复核真实占用，并回填本表「磁盘」列。

### 6.4 部署实测记录（2026-12-07，S0 第一段）

| 项 | 实测结果 |
|----|---------|
| 镜像拉取 | mysql:8.0 ✅、nacos/nacos-server:v3.2.3 ✅（官方镜像，走 Docker Desktop 代理） |
| 容器 | `hakira_ledger_mysql`（3307→3306，healthy）、`hakira_ledger_nacos`（8848/9848/8088） |
| 磁盘 | Docker 镜像合计 **3.08 GB**；卷 `hakira_ledger_mysql_data` 214.8 MB |
| 内存 | mysql **389 MiB**、nacos **1.64 GiB**（Nacos 3.x 偏重） |
| 数据库 | `hakira_ledger` 14 张表、`hakira_auth` 1 张表、科目 **82** 条、audit_log 就绪 |
| 初始化脚本 | 新增 `scripts/db-init.sh`（按依赖顺序执行 10 个 SQL，含就绪等待与校验） |
| 服务启动 | auth 9010 / entry 9020 / stock 9030 / gateway 9000 全部 Started |
| 冒烟结果 | 登录 ✅（admin/admin123 签发 JWT）；`POST /entry/post` ✅（entryId 20261207150222394499，借贷各 1000，POSTED）；`GET /audit/logs` ✅（记录 POST_ENTRY，operator=**system**，印证 F-03）；网关无 token → **401**、带 token → **200** ✅ |
| Redis（预置） | `hakira_ledger_redis`：6379，`redis-cli ping` → PONG；内存 11 MiB；镜像 59.3 MB。业务未接入 |
| Sentinel（预置） | `hakira_ledger_sentinel`：8858（镜像内置端口 8858，映射 8858:8858），HTTP 200；内存 162 MiB；镜像 531 MB。业务未接入（客户端仍关闭） |
| 容器内存合计 | mysql 390 MiB + nacos 1.65 GiB + redis 11 MiB + sentinel 162 MiB ≈ **2.2 GiB** |
| 镜像磁盘合计 | 4 个镜像 ≈ **3.67 GB**（mysql 1.09 + nacos 1.99 + sentinel 0.53 + redis 0.06） |

---

## 7. F 类｜迁移与兼容（M）

| ID | 事项 | 现状与证据 | 期望结果 | 优先级 | 预估 |
|----|------|-----------|---------|---|------|
| M-01 | dev profile 指向旧网段 | [entry/bootstrap-dev.yml](../hakira-ledger-entry/src/main/resources/bootstrap-dev.yml)、[auth/application-dev.yml](../hakira-ledger-auth/src/main/resources/application-dev.yml) 等仍写 `192.168.17.133:8848`（Windows/Ubuntu VM 网段） | 统一为 `localhost` 或改用环境变量；或直接删除 dev profile 只留 local | 高 | 0.5 |
| M-02 | 旧数据卷未迁移 | Windows 上的 MySQL 命名卷 `hakira_ledger_mysql_data` 未带到本机 → 即便起容器也是空库 | 按 Q-06 初始化 schema；如需历史数据，另行导出 mysqldump 导入 | 阻断 | 0.5 |
| M-03 | bigdata 依赖 infra 网络 | 见 I 类说明 | RUNBOOK 写明启动顺序 | 高 | 0.2 |
| M-04 | 8080 端口语义冲突 | Spark Master UI vs Sentinel dashboard | ✅ 已解决：Sentinel 用 8858，Spark 保留 8080 | 高 | 0.2 |
| M-05 | 行尾/编码 | 仅 `hakira-ledger-task/.gitattributes` 有配置，其余模块无 | 统一 `.gitattributes`（`* text=auto`，`*.sh eol=lf`） | 中 | 0.2 |
| M-06 | JDK 版本漂移 | 项目 target 17，本机只有 21 | 记录到 RUNBOOK；CI 用 17 与 21 双跑（可选） | 低 | 0.5 |

---

## 8. G 类｜V3 新方向前置（B）

> 详细设计见 [V3 需求分析](V3-BLOCKCHAIN-QUANT-REQUIREMENTS.md) 与 [交易路线](QUANT-TRADING-ROADMAP.md)。此处只列「动手前必须先定」的动作。

| ID | 事项 | 说明 | 产出 | P |
|----|------|------|------|---|
| B-01 | ADR-001 链平台选型 | 自研哈希账本 / Fabric / FISCO BCOS / EVM 兼容，四选一（建议 Fabric 2.5 + 先用哈希账本过渡） | `docs/adr/ADR-001-ledger-platform.md` | 阻断 |
| B-02 | ADR-002 前端框架 | React+AntD vs Vue3+Element Plus | `ADR-002-frontend.md` | 阻断 |
| B-03 | ADR-003 事件总线 | 保留 RocketMQ（Java 生态）还是换 Kafka（多语言/量化必需） | `ADR-003-event-bus.md` | 高 |
| B-04 | ADR-004 分析栈 | Spark(Java) vs PySpark/Polars；ClickHouse vs PG | `ADR-004-analytics-stack.md` | 高 |
| B-05 | 链路安全基线 | 机构私钥存放（本地 keystore / 云 KMS / HSM）、证书签发流程 | 安全设计章节 | 高 |
| B-06 | 上链数据边界 | 哪些字段上链、哪些哈希上链、哪些留链下（隐私 vs 可验证） | 数据模型设计 | 阻断 |
| B-07 | 量化合规边界 | 只做决策支持，还是接实盘执行；对应投顾/私募合规要求 | 合规说明 | 高 |
| B-08 | 文档治理规则 | 新文档命名、状态字段、ADR 模板；避免 D-01 类漂移复发 | `docs/adr/README.md` | 中 |

---

## 9. H 类｜待决议 / 暂不做（X）

| ID | 决策点 | 选项 | 建议 |
|----|--------|------|------|
| X-01 | 是否保留 `hakira-ledger-flink/spark` 两个 Java 模块 | 保留（做提交客户端）/ 退役（改 Python） | 建议退役，V3 用 Python 侧 Flink/PySpark，减少双栈 |
| X-02 | 是否保留 RocketMQ | 保留 / 换 Kafka | 换 Kafka（多语言 + 量化流式必需），RocketMQ 保留至 V3-M4 切换完成 |
| X-03 | 是否引入 Kubernetes | 单机 compose / k8s | 先 compose，节点数 ≥ 4 或需要多机时再上 k8s |
| X-04 | 多租户是否 V3 必做 | 必做 / 后置 | 建议 V3 只做「租户字段 + 查询隔离」最小版，完整隔离后置 |
| X-05 | 是否上公链锚定 | 不上 / 只锚定 Merkle root | 合规与成本考虑，暂不上；保留锚定接口 |
| X-06 | 消息总线（✅ 已决） | Kafka / RocketMQ / 双栈 | **Kafka 单栈**；RocketMQ 模块退役（保留到 M4 切换完成） |
| X-07 | Redis（✅ 已决） | 现在部署 / 暂缓 | **容器已部署（6379），业务不接入**；代码零使用点，pom 死依赖待清理 |
| X-08 | Postgres（✅ 已决） | 引入 / 暂缓 | **暂缓**：MySQL 够用，避免第三套 OLTP |
| X-09 | Sentinel（✅ 已决） | 部署 / 暂缓 | **Dashboard 已部署（8858），客户端保持关闭**；外部调用后续用轻量熔断 |
| X-10 | 数据分层（✅ 已决） | 不分层 / ODS-DWD-DWS-ADS | **采纳**，先落 ODS+DWD+ADS 三层，DWS 出现复用再抽 |
| X-11 | Flume（✅ 已决） | 采用 / 放弃 | **放弃**：交易明细由内部产生，直接 SDK 发 Kafka；无外部文件采集场景 |
| X-12 | 数据治理范围（✅ 已决） | 全套治理 / 最小约定 | **只做命名约定**（见 ../conventions/NAMING-CONVENTIONS.md），不引入元数据平台/质量平台 |
| X-13 | 交易市场范围（✅ 已决） | A股/ETF vs 期货 vs 加密 | **本阶段只做 A 股/ETF**；加密/外汇只记录字段，不开发 |
| X-14 | 成交来源（✅ 已决） | 现成平台 / 自建模拟器 | **自建薄模拟器**（Python），不接 QMT/同花顺 |
| X-15 | 交易路线（✅ 已决） | 见 docs/QUANT-TRADING-ROADMAP.md | PHASE2-01–06，约 12 周，核心决策点 M-1（2027-01-04） |
| X-16 | 环境后缀（✅ 已决） | dev / sit / uat / prod | **dev + uat 已建库**；sit 预留（PHASE2-02/PHASE2-04 联调时启用）；prod 未来 |
| X-17 | 数据迁移工具（✅ 已决） | Flyway / 手工脚本 | **不引入迁移工具**；用 `db-init.sh --env` 参数化重建，UAT 由"初始化+重放"生成 |
| X-18 | 红冲策略（✅ 已决） | 反向分录 / 负数红字 | **允许人工红冲**（走 API）；当前实现为反向分录；UAT/prod 禁止 POSTED→VOID |

---

## 10. 推荐执行顺序（Sprint 0-5）

> 与 [交易路线](QUANT-TRADING-ROADMAP.md) 的 W01-W12 对齐。

| Sprint | 周次 | 主题 | 包含清单项 | 出口标准 |
|--------|------|------|-----------|---------|
| **SPRINT-0** | W01 | 环境与基线可运行 | I-01/I-02、E-02 预热、Q-06、M-02、D-09、M-01 | 一条命令起 infra，一条命令初始化 schema，4 服务能登录跑通一笔记账 |
| **SPRINT-1** | W02 | 阻断项修复与文档纠偏 | F-01、F-02、F-03、F-05、F-17、Q-04、D-01、D-02、D-04、D-05、D-06 | 8 组新路由网关可达且需 JWT；审计 operator 为真实用户；冒烟回归通过 |
| **SPRINT-2** | W03 | 前端骨架 | B-02、E-03、I-07、Q-07 | 登录页 + 主框架 + 凭证列表页可跑 |
| **SPRINT-3** | W04 | 凭证前端 | F-04（部分）、Q-07 | 录入/审核/查询/冲销全链路可视化 |
| **SPRINT-4** | W05 | 账簿与报表前端 | F-16（评估） | 总账/明细账/三大报表可视化 |
| **SPRINT-5** | W06 | 审计与联调 | F-04、Q-01（首套集成测试） | 审计日志 + 追溯页面；CI 跑通首套集成测试 |
| **SPRINT-6+** | W07+ | 进入 V3 主线 | B-01、B-06、F-07… | 见 V3 需求 M2 里程碑 |

---

### 10.1 SPRINT-1 完成记录（2026-12-07）

| 清单项 | 结果 | 验证证据 |
|--------|------|---------|
| F-01 网关补 8 组路由 | ✅ | 网关 `/report/balance-sheet`、`/audit/logs` 均 200 |
| F-02 关闭 discovery.locator | ✅ | `/hakira-ledger-entry/audit/logs` → **404**（不再绕过 JWT） |
| F-03 审计 operator 真实用户 | ✅ | 网关携 JWT 记账后，audit_log.operator = **admin** |
| F-05 库存结转补期间锁 + 审计 | ✅ | 期间置 CLOSED 后出库 → **1009**；恢复 OPEN 后成功；audit_log 出现 `STOCK_COST_TRANSFER admin` |
| F-17 凭证号并发安全 | ✅ | 连续两笔自动生成 `PZ-20261207-001/002`；新增 `voucher_sequence` 表 + `uk_voucher_date` 唯一索引 |
| Q-04 密钥外置 | ✅ 部分 | JWT secret / OAuth client-id·secret / 引导账号改为环境变量；**待办：轮换已泄露的 GitHub secret** |
| D-01 / D-06 阶段口径 | ✅ | ROADMAP 将 PHASE1-03、PHASE1-06 降级标注；PHASE1-06 状态改为「基建完成 / 作业未实现」 |
| D-04 / D-05 文档补全 | ✅ | 目录约定补 bigdata 与 phase SQL；架构端口表补 8085/8086/3377 |
| F-19 Sentinel 兼容问题 | ✅ 已解决 | 固定 `csp.sentinel.log.dir` 后启用客户端，记账恢复正常；Dashboard 8858 可见 |
| E-10 / E-11 运行环境 | ✅ | 启动脚本增加 `-Duser.home`，Nacos 缓存写入错误归零 |

**本轮新增脚本/文件**：`scripts/db-init.sh`、`scripts/start-service.sh`、`file/phase17_voucher_seq.sql`、`hakira-common/.../context/UserContext.java`、entry/stock 的 `UserContextFilter`、stock 的 `PeriodStatusMapper`/`StockAuditLogMapper`。

**踩坑记录**：OAuth `client-id` 改成空占位会导致启动失败（Spring 校验 client-id 非空），已改为 `not-configured` 占位；重建 jar 时旧进程仍在运行会导致关闭期类加载异常，重启顺序应为「先停进程 → 再编译 → 再启动」。

---

## 11. 里程碑口径（与 V3 需求里程碑一致）

| 里程碑 | 目标 | 完成定义 |
|--------|------|---------|
| **M0** 基线收口 | 系统能在本机一键跑起来 | SPRINT-0 + SPRINT-1 全部出口标准达成 |
| **M1** 前端 MVP | 核心账务可视化 | SPRINT-2–5 完成，8 个核心页面可用 |
| **M2** 哈希账本存证 | 凭证不可篡改 + 可验真 | 每笔凭证有链式哈希，按周期出 Merkle root，提供验真接口与页面 |
| **M3** Fabric 联盟链 | 分布式记账主链 | 2 组织 4 节点网络 + 链码 + Java 网关；双写对账 0 差异后切换 |
| **M4** 持续审计 | 大数据审计升级 | Kafka 事件化 + Flink 实时规则 + 批量对账作业真实运行 |
| **M5** 量化数据平台 | 数据→特征→回测→决策 | 3 类数据源接入，10 个特征，1 套回测 + 信号看板 |
| **M6** 治理上线 | 可运维、可合规 | RBAC、多租户最小版、可观测、备份、压测报告 |

---

## 12. 统计与占用估算

| 类别 | 项数 | 预估人日（约） |
|------|------|---------------|
| D 文档一致性 | 10 | 7 |
| F 功能缺口（不含 V3 大项） | 20 | 43.5 |
| Q 工程质量 | 8 | 21.5 |
| E 本机环境 | 9 | 2（含 440MB 依赖预热与首次构建） |
| I 镜像与基础设施 | 15 | 3（拉取与验证，不含 V3 大镜像） |
| M 迁移兼容 | 6 | 2.5 |
| B V3 前置决策 | 8 | 6 |
| **合计（V3 实施前的收口工作）** | **76** | **约 85.2 人日 ≈ 17 周（单人）** |

> 其中 Sprint 0-5 覆盖约 30 人日，可 6 周完成；剩余部分并入 V3 里程碑滚动处理。

---

## 13. 变更记录

| 版本 | 日期 | 变更 |
|------|------|------|
| v1.0 | 2026-12-07 | 首版：核对 16 阶段代码实况、实测本机环境、盘点 Docker 镜像缺口、给出 Sprint 0-5 顺序 |
| v1.1 | 2026-12-08 | 编号统一；优先级中文化 |
| v1.2 | 2026-12-08 | 明确 Backlog 定位；新增复核办法、与需求/路线图分工 |
