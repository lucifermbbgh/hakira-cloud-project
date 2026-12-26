# PHASE3-02 数据与流批平台底座（B0）— 测试报告

> **版本：** v1.2 · 2026-12-26
> **阶段：** PHASE3-02（三期 B0：数据与流批平台底座）
> **状态：** 🧪 实现/独立 review 通过；**Spark compose + 测试补强 + healthcheck 补强已完成；待用户验收（非 root 等偏差未关闭）**
> **依据：** [设计](../../design/phase3/PHASE3-02-DATA-STREAM-BATCH-PLATFORM-DESIGN.md) · [详细设计](../../detailed-design/phase3/PHASE3-02-DATA-STREAM-BATCH-PLATFORM-DETAILED-DESIGN.md)
> **关联：** [PHASE3-01 测试报告](PHASE3-01-SIM-EXECUTION-CONVENTION-TEST-REPORT.md) · [API-DOCUMENT v3.37](../../design/API-DOCUMENT.md) · [阶段步骤与排期](../../design/phase3/THIRD-PHASE-STAGE-PLAN-DESIGN.md)

---

## 一、结论

2026-12-26 B0 最小垂直链路已实现，**独立实现 review（b0-reviewer）verdict: APPROVE，无 blocking**；原 Spark Docker 镜像/compose 缺口已补验通过，测试与 healthcheck 缺口已补强（B0 测试 79 个）。**仍不宣称 PHASE3-02 验收通过（非 root 偏差、部分 AC 取证/用户验收未完成）**：

- **已通过**：B0 单测 **79**（flink 45 / spark 12 / quant 22，Lead 复跑）全绿；`ci-local.sh --no-smoke` 通过（已包含 quant 单测）；17 容器 running；Flink LIVE job RUNNING、checkpoint 推进；Flink JM/TM 实测 Java 17；`docker-healthcheck` 全部通过（当前 10m 窗口）；8 张 B0 新表；canonical/ DLQ / 账本 / 快照 / 质量 / 血缘有实际运行数据；5 个 topic 保留期正确；11 个只读 API 经 gateway 正常、无 token 401。
- **尚未完成**：非 root 设计声明未实现（容器实际 root）；部分 AC 未逐项取证；audit 新信封 ENVELOPE 端到端未观察；list API JSON 列字符串（接受偏差）；`--runId` 已移除。healthcheck 已补 checkpoint 新鲜度/Flink 日志扫描。

**范围**：B0 只做 Flink `STREAM_INGEST_NORMALIZE` + Spark `DAILY_STREAM_CLOSE` + 账本/质量/快照/只读 API；**无 B1/B2 规则、告警处置、watchlist、前端页面、付费数据源**。

## 二、实际证据（独立复核）

| 项 | 结果 |
|---|---|
| 单测 | `mvn -o -Dmaven.repo.local=.m2repo -pl hakira-ledger-flink,hakira-ledger-spark,hakira-ledger-quant test` → BUILD SUCCESS；**79 tests / 0 failures**（flink 45：Normalizer 10、RunLedger 12、EventSink 9、DlqSink 3、LateMark 6、Options 5；spark 12：Quality 4、Checksum 3、AsOfDlqSql 5；quant 22：QueryService 14、MapperSql 8）；trade 33 另行见 PHASE3-01 报告 |
| 本地 CI | `bash scripts/ci-local.sh --no-smoke` → CI LOCAL PASSED（BUILD/TEST OK；doc-lint 0 error）；ci-local 已加入 quant 单测（测试补强后） |
| 容器 | 17 个 running；flink_jobmanager/flink_taskmanager running，java -version = Temurin 17.0.21；`docker compose --profile jobs config -q` OK；**spark-job 镜像已构建**：`java -version`=Temurin 17.0.21.1、`spark-submit --version` 通过（Scala 2.12.18 / OpenJDK 17） |
| Flink 实时 | LIVE job RUNNING（如 3f8b6b…），checkpointNo=12；心跳新鲜；REPLAY（独立 group）SUCCESS + finished_at + duplicate_count=1；CANCELLED 终态 + finished_at 实测；HEARTBEAT_TIMEOUT→FAILED 曾实测 |
| 事件 | stream_event_record 94 行（含 2 TEST-*），含 ORDER_FILLED/AUDIT.*/ACCOUNT_OPENED；DLQ 8 行（1 RESOLVED + 7 OPEN），覆盖 JSON_INVALID / ENVELOPE_INVALID / EVENT_TIME_INVALID / SCHEMA_UNSUPPORTED / EVENT_TIME_FUTURE / EVENT_ID_CONFLICT；迟到 late_arrival=1；重复 eventId 同 hash 忽略 duplicate_count=2；异 hash→DLQ |
| 日终 | daily-close（asOf 10:54:58）→ quant_pipeline_run SUCCESS（attempt 2）、data_snapshot PUBLISHED/WARN（rowCount=2、checksum 已独立重算一致）、data_quality_result 5 行、data_lineage 3；**Spark compose 路径** daily-close asOf 12:06:47 → attempt 3 SUCCESS 新 snapshot（checksum 同 a2fec916…）；同 asOf 再跑 → attempt 4 SUCCESS 复用 PUBLISHED 快照，snapshot 总数仍 2、不新增行 |
| Kafka | 5 topic 存在；retention：trade/audit/announcement/alert 30d、market-quote 7d；1 分区 1 副本、cleanup.policy=delete；LIVE group 已提交 audit=47/trade=57；replay group 不存在（REPLAY 未提交 group 位点） |
| API | `/quant/bigdata/**` 11 个 GET 端点均要求 QUANT_VIEW；经 gateway 实际 200；无 token 401；无 HTTP 写/重放端点 |
| 范围 | 无 STREAM-001/002、dedupeKey、alert_disposition 等 B1 规则引用；预留 topic 仅在 init-topics 出现，无生产/消费；无新外部源 |
| 迁移 | `file/phase40_data_stream_platform.sql` 幂等；8 张新表；已登记 db-init（Lead 已登记目录约定）；dev 实际执行 + 复跑 |

## 三、独立 review 结论与未关闭项

verdict: **APPROVE**（代码与现有证据可接受，无 blocking）。**原 review 未关闭/未验证项及 v1.2 补强状态**：

1. **Spark Docker 路径（AC-12 部分）— 已补验通过（2026-12-26）**：Docker Hub 恢复后拉取 `apache/spark:3.5.0`，构建 `hakira-cloud-project-spark-job` 成功；`docker compose --profile jobs run --rm --entrypoint java spark-job -version` → Temurin 17.0.21.1；`spark-submit --version` 通过；`daily-close` 默认 compose 路径 asOf 12:06:47 → attempt 3 SUCCESS、新 snapshot；同 asOf 重跑 → attempt 4 SUCCESS、复用 PUBLISHED 快照（snapshot 2 不增）。原 Docker Hub 不可达、仅本地 classpath 的缺口已关闭。
2. **测试覆盖 — v1.2 已补强**：新增 LateMark 6、RunLedger 12、EventSink 9、DlqSink 3、AsOfDlqSql 5、quant Query 14/Mapper 8（B0 共 79 tests 全绿）；ci-local 已加 quant。仍有 AC-01~21 未全逐项取证（部分仅 DB/人工证据），本报告不把未取证项标 PASS。未能单测：newRun 的 MAX(attempt)+1（需真 MySQL）、reconcile-runs 的 REST 状态映射（Python 脚本）—实现 review 已读代码。
3. **非 root 声明**：compose 未设 user，Flink JM/TM 实际 root；设计所说的非 root flink 运行未实现，`flink-volume-init` 暂无实际作用。本次验收不把非 root 记通过。
4. **文档/实现小偏差 — 部分已修**：healthcheck 已加 checkpoint 新鲜度（≤300s，初始 120s 宽限）和 Flink JM/TM 日志扫描（实测 `checkpointNo=23 age=20s`，healthcheck exit 0）；`--savepoint` 裸 flag 已修；reconcile 已覆盖 PENDING 超时；`--runId` 已从 Java 参数/详设删除；列表接口 JSON 列仍为字符串（detail 解析，接受偏差）；API `sourceRefsJson` 字段（Lead 改文档）；audit ENVELOPE 路径尚未在 DB 观察到（现有 audit 为 DERIVED_OFFSET）；`typegen:quant` 因 gateway 无 `/docs/quant/v3/api-docs` 路由而 404（无 quant.ts，未生成）。

## 四、运行基线与环境说明

- **内存**：加入 Flink 后本机 Docker VM 7.7GiB 曾 OOM Nacos；已给 Flink JM 512m / TM 768m，并给 8 个 Java 应用加 JAVA_OPTS（多数 Xmx320m；gateway 384m）。调整后 Nacos 稳定、healthcheck 通过；该内存调整保留在 dev compose 中（B0 运行所需，已记入详细设计实现注记）。
- **端口**：宿主 8081 被占用，Flink REST 映射 `127.0.0.1:18081`（`FLINK_REST_URL` 可覆盖）。
- **镜像**：Flink 用 `docker/Dockerfile.flink`（Temurin17 覆盖 flink:1.18.0-scala_2.12，本地镜像 `hakira-ledger-flink:1.18.0-java17`）。**Spark**：Docker Hub 恢复后可拉取 `apache/spark:3.5.0`；`docker/Dockerfile.sparkjob` 构建成功并在 compose daily-close 实测。
- **保留验证数据**：dev B0 新表留存 TEST 合成事件 2 条、DLQ 8 条、snapshot 1、quality 5、lineage 3、pipeline run 1/attempt 2、stream_job_run 4 个 LIVE attempt + REPLAY 等，作为本报告证据；未改动既有业务表。

## 四、运行基线与环境说明（续）

- **11:50 再次 OOM 事件（全量 E2E 期间）**：Nacos 再次 OOM（RestartCount 34，随后已重建）导致网关/应用大量 ERROR；Flink LIVE job 也因 `No resolvable bootstrap urls` 失败。已将 Java 应用 heap 进一步降为 Xmx224m（gateway 256m），Nacos heap 512m、Kafka heap 512m（JVM_XMS/JVM_XMX 与 KAFKA_HEAP_OPTS），并重建 Nacos/Kafka/8 应用/Flink；`stream-up` 重新提交 `SJR-20261226-120017-12f3`（attempt 5）RUNNING；`docker-healthcheck` 全部通过。全量前端 E2E 当时 9/12（环境故障），修复后未重跑。

## 五、后续验收前必补

1. ✅ Spark 镜像构建 + JDK17 实测 + compose daily-close 默认路径 + 同 asOf 重跑（2026-12-26 已补验，见 §三1）；
2. ✅ 测试补强（79 tests）已完成；仍需在报告逐项整理 AC-01~21 的完整取证表；
3. ✅ healthcheck checkpoint 新鲜度/Flink 日志、ops 小问题已修；非 root 已按实现偏差记（不记通过，后续再硬化）；
4. ⏳ 用户验收签。**PHASE3-02 目前不宣称通过验收。**

## 六、签署

- 实现：b0-architect；独立实现 review：b0-reviewer（APPROVE + 未验项）；
- Lead 收口：b0-reviewer 报告、API-DOCUMENT v3.37、INDEX/ARCHITECTURE 口径；
- 用户验收：⏳ 待签。
