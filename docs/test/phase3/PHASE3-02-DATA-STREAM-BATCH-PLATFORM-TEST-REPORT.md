# PHASE3-02 数据与流批平台底座（B0）— 测试报告

> **版本：** v1.4 · 2026-12-26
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

- **11:50 再次 OOM 事件（全量 E2E 期间）**：Nacos 再次 OOM（RestartCount 34，随后已重建）导致网关/应用大量 ERROR；Flink LIVE job 也因 `No resolvable bootstrap urls` 失败。已将 Java 应用 heap 进一步降为 Xmx224m（gateway 256m），Nacos heap 512m、Kafka heap 512m（JVM_XMS/JVM_XMX 与 KAFKA_HEAP_OPTS），并重建 Nacos/Kafka/8 应用/Flink；`stream-up` 重新提交 `SJR-20261226-120017-12f3`（attempt 5）RUNNING；`docker-healthcheck` 全部通过。全量前端 E2E 当时 9/12（环境故障）；修复后 **2026-12-26 12:15 重跑 → 12/12 passed (29.8s)**。

## 五、后续验收前必补

1. ✅ Spark 镜像构建 + JDK17 实测 + compose daily-close 默认路径 + 同 asOf 重跑（2026-12-26 已补验，见 §三1）；
2. ✅ 测试补强（79 tests）已完成；仍需在报告逐项整理 AC-01~21 的完整取证表；
3. ✅ healthcheck checkpoint 新鲜度/Flink 日志、ops 小问题已修；非 root 已按实现偏差记（不记通过，后续再硬化）；
4. ⏳ 用户验收签。**PHASE3-02 目前不宣称通过验收。**

## 六、签署

- 实现：b0-architect；独立实现 review：b0-reviewer（APPROVE + 未验项）；
- Lead 收口：b0-reviewer 报告、API-DOCUMENT v3.37、INDEX/ARCHITECTURE 口径；
- 用户验收：⏳ 待签。

---

## 七、AC-01~21 证据矩阵（独立验证）

> 独立验证：b0-reviewer，2026-12-26（数值为 12:16–12:25 的只读快照，运行值会继续变化；只读核对：DB 查询、只读 API、容器/healthcheck、测试重跑；未注入事件、未执行 daily-close/replay/写接口）。结论口径：**PASS** = AC 的关键断言有直接运行证据；**PARTIAL** = 部分断言有运行或单测证据，存在未验子项；**NOT VERIFIED** = 无端到端直接证据（可能仅有代码或规则单测）。本表不把未直接取证项记为 PASS。依据：总体设计 v1.4 §10.2、详细设计 v1.4 §8.3。

| AC | 结论 | 证据（独立核对） | 缺口 / 余险 |
|---|---|---|---|
| AC-01 | **PASS** | `stream_event_record` 中 `TEST-20261226-0001` 恰 1 行；经 gateway（ADMIN token）`GET /quant/bigdata/stream/events/TEST-20261226-0001` 返回 topic=trade-events、partition=0、offset=45、occurredAt=2026-12-26T10:49:00.000、visibleAt=2026-12-26T10:50:00.878、eventIdOrigin=ENVELOPE；ingestRunId=SJR-20261226-104727-c6aa；该 run output_count=94，且 `ingest_run_id` 对应 canonical 恰 94 行；receivedAt 10:50:00.714 → visibleAt 10:50:00.878（约 164ms） | 「≤30s」用 receivedAt→visibleAt 近似（收到即入箱）；独立注入时刻未单列 |
| AC-02 | **PARTIAL** | REPLAY `SJR-20261226-105436-5eff`：attempt=1、SUCCESS、finished_at=10:54:53.350、input_count=1、output_count=0、duplicate_count=1；canonical `TEST-20261226-0001` 仍 1 行；DLQ 仍 8 行；Kafka group `flink-b0-stream-ingest-replay` 不存在（未提交位点）；`scripts/bigdata_ops.py:240` replay 用前台 `flink run`（无 -d）并返回退出码 | ops 退出码 0 未留存独立日志（只有 SUCCESS 终态与脚本逻辑佐证；本轮为只读未复跑 replay） |
| AC-03 | **PASS** | `stream_dlq_event` dlq_id=1：event_id=TEST-20261226-0001、reason_code=EVENT_ID_CONFLICT、payload_hash=99ee3afd…（canonical 为 8863dc47…，两者不同）、status=RESOLVED；canonical `TEST-20261226-0001` 仍 1 行且 hash 保持原值；`StreamEventJdbcSinkTest` 9 tests 覆盖同 id 同 hash→duplicate、同 id 异 hash→DLQ、coordinate conflict | — |
| AC-04 | **PASS** | DLQ 共 8 行覆盖 5 类拒绝码：JSON_INVALID 1、ENVELOPE_INVALID 1、EVENT_TIME_INVALID 1、SCHEMA_UNSUPPORTED 2、EVENT_TIME_FUTURE 2，与 run1 `dlq_count=8` 一致；当前 Flink LIVE job `9fde…` RUNNING、healthcheck 通过；`EventEnvelopeNormalizerTest` 10 tests 覆盖上述拒绝码 | 「注入时作业仍 RUNNING」为当前观察，注入瞬间状态未抓拍 |
| AC-05 | **PASS** | `TEST-LATE-1`：occurred_at=2026-12-24 09:00:00、visible_at=10:50:33.155、late_arrival=1；全表 late_arrival=1 共 35 行；run1 ledger late_count=36、watermark_at=2026-12-26 10:48:39.999（非空）；`LateMarkFunctionTest` 6 tests（早于 wm 迟到、等于/晚于不迟到、MIN/MAX 不误报、计数累加、不丢元素） | late_count=36 比 canonical 中 late_arrival=1 的 35 行多 1：账本计数含后续判重/冲突记录的 late 增量（非数据丢失），口径可在文档写明 |
| AC-06 | **PARTIAL** | LIVE attempts 1→5 各有独立账本行；checkpoint_no 分别 25/3/11/52/34；attempts 逐次重提均有独立行（attempt2 CANCELLED、attempt3/4 FAILED）；canonical 94 行、event_id 为 PK（无重复）；当前 attempt5 从 committed offsets 47/57 恢复，checkpoint 持续推进（healthcheck：checkpointNo=34、age=20s≤300s） | 缺受控的「checkpoint→重启→再注入新事件」：visible_at≥11:00 的 canonical 为 0 行，无法直接证明重启后新事件不丢；目前仅由 checkpoint/幂等代码与账本佐证。另 started/finished 时间显示 attempt2 与 3、attempt3 与 4 有重叠，stream-up 的旧作业判定/终态回写关系需进一步核对（幂等 sink 可兜底，本表不据此断言数据损坏） |
| AC-07 | **PARTIAL** | attempt1、3=FAILED/HEARTBEAT_TIMEOUT；attempt2=CANCELLED/JOB_CANCELLED（finished_at=11:04:07.620，error_msg 记 REST CANCELED）；attempt4=FAILED/FLINK_JOB_FAILED；attempt5 当前 RUNNING；旧 attempt 行均保留。`bigdata_ops.py:305/324` reconcile 已覆盖 PENDING 超时；`BigDataQueryMapperSqlTest` 验证 stale = RUNNING 且 heartbeat 超 120s 的 SQL | 未在线观察到 `stale=true`（当前 RUNNING 行心跳新鲜；只有 SQL 单测/代码证据）；「attempt 1 保留」有直接数据 |
| AC-08 | **PASS** | quant_pipeline_run SUCCESS（attempts 1–4）；attempt1/2 共享 asOf=10:54:58 且 output 同一 snapshot `…798000`（snapshots 未因重试增加）；该 asOf snapshot：rowCount=2、checksum=a2fec916…、PUBLISHED/WARN；quality 5 行；lineage 当前 6 条；用 DB 数据独立重算 checksum（event_id 升序，每行 event_id 后以分隔符接 raw_payload_hash 再换行连接）结果为 a2fec916…，与存储一致；asOf=12:06:47 的 attempts 3/4 也成功，attempt4 复用同一 PUBLISHED 快照 | attempts 1/2 为初始验收（asOf 10:54:58）；之后补验把 attempts 推到 4，属新增 asOf 的独立证据 |
| AC-09 | **PARTIAL** | 两个 data_snapshot：as_of 10:54:58 与 12:06:47，均 rowCount=2、checksum 相同、snapshotId 不同；API snapshot detail 返回 asOf；换新 as_of 会生成新 snapshot_id 已见（`…798000`→`…007000`） | 两快照之间没有同一 trade_date 的新事件（visible_at≥11:00 的 canonical 为 0），故「asOf 后新增同 T 事件、旧快照不变、新 asOf 纳入新事件」未实测 |
| AC-10 | **NOT VERIFIED** | DB 无 QUALITY_GATE_FAILED 的 quant run/attempt，也无 status=FAILED 的 data_snapshot（4 个 attempt 全 SUCCESS，2 个 snapshot 均 PUBLISHED）；仅 `DailyQualityRulesTest.emptyDayFailsHasEvents` 验证空日规则 FAIL；`DailyStreamCloseJob:131` 有 QUALITY_GATE_FAILED 代码路径 | 缺端到端：无事件/OPEN DLQ 日 daily-close 的非 0 退出码、run FAILED、snapshot status=FAILED 未实跑 |
| AC-11 | **PASS** | 无 token 经 gateway → HTTP 401；仅带 `X-User-Roles: QUANT_MANAGE` 直连 quant 9045 调 `/quant/bigdata/stream/jobs` → `resultCode=1, errorCode="1000", errorInfo=无权限: 需要权限 QUANT_VIEW`；带 `QUANT_VIEW` 或 gateway ADMIN token → `resultCode=0`；`BigDataController` 11 个端点均 require QUANT_VIEW 且全为 GET；`BigDataQueryServiceTest.quantViewRequired` | auth 库只有 admin 一个用户且 ADMIN 有 QUANT_VIEW；未用「经 gateway 的真实无 QUANT_VIEW 账号」实测，改用直连 + X-User-Roles 头验证控制器层 |
| AC-12 | **PARTIAL** | `docker compose ls` → hakira-cloud-project running(17)，compose ps 17 个；spark-job 不常驻；JM/TM `java -version`=17.0.21.1；spark 镜像 `java -version`=17.0.21.1、`spark-submit --version`=3.5.0；5 topic retention=30/30/7/30/30 天、1 分区 1 副本、cleanup.policy=delete；LIVE job 9fde… RUNNING、checkpoint 新鲜；healthcheck --since 1m exit 0；REPLAY SUCCESS 无 UnsupportedClassVersionError | **non-root 未实现**：`docker exec hakira_ledger_flink_taskmanager id` → uid=0(root)（需求写「非 root flink 可写 /flink/checkpoint」不成立）→ 本 AC 不能 PASS；另「init-topics 全新环境」未从零验证（topic 已在，代码有 --create --if-not-exists） |
| AC-13 | **PARTIAL** | healthcheck 通过：gateway 登录、/trade/orders total=220、/quant/industries nodes=7、/chain/verify valid=true blocks=25 records=426 matchedVouchers=197、行情新鲜；近 1m 应用+采集+Flink 容器 ERROR/Exception=0；Lead 报告 `ci-local.sh --no-smoke` PASS（本表独立复跑 79 个 B0 单测 exit 0、doc-lint 0 error）；phase40 已登记 db-init；git 中 audit_finding/risk_alert/AuditStreamConsumer 业务代码未改 | B0 上线后无新 trade→entry 成交：trade_fill 193 / journal_entry 197 最新为 12-24，canonical 无 ≥11:00 事件；AuditStreamConsumer 无新 STREAM-001/002（audit_finding 6 行、risk_alert 11 行，最新 12-24/12-22，无基线对比）；ci-local 未独立复跑；旧容器无新 ERROR 只覆盖 1m 窗口 |
| AC-14 | **PASS** | grep：flink 无 STREAM-001/002、dedupeKey、alert_disposition、risk_alert 引用；market-quote/announcement-events/alert-events 只出现在 `scripts/bigdata_ops.py:33-35` init-topics；BigDataController 无写映射；flink main 无外部 http(s)/付费源；无新外部数据源 | — |
| AC-15 | **PARTIAL** | 仅 SQL 层单测：`AsOfDlqSqlTest` 5 tests（SQL 含 first_seen_at>=T、<T+1、<=asOf、resolved_at IS NULL OR >asOf，且不读 status；绑定值与边界矩阵）；`DailyQualityRulesTest` 仅测规则。DB 无可匹配的端到端样本：两个 snapshot 的 T=12-25，而 8 条 DLQ 的 first_seen 均在 12-26（T 日窗口外） | 缺端到端：asOf 后投 OPEN DLQ → 重跑旧 asOf 不变、新 asOf 计入、resolve 后旧 asOf 仍按当时 OPEN 计，均未实跑 |
| AC-16 | **PASS** | REPLAY `SJR-20261226-105436-5eff`：SUCCESS、finished_at=10:54:53.350 非空、duplicate_count=1；REPLAY group 无位点；stream_job_run 中仅此一条 REPLAY 行，未生成/改写 LIVE 账本；`StreamIngestJob:121-123` 等 JobExecutionResult 后 finishSuccess | 「前台 attached」由脚本 `bigdata_ops.py:240`（flink run 无 -d）与代码佐证；独立退出码日志未留 |
| AC-17 | **NOT VERIFIED** | stream_job_run 无 FAILED 的 REPLAY 行（唯一 REPLAY 为 SUCCESS）；无 replay 非 0 退出码留存；仅代码：`StreamIngestJob:126-138` catch 写 FAILED 后 rethrow，RunLedger 单测覆盖 finishFailed；`bigdata_ops.py:240` 返回 flink run 退出码 | 缺端到端：账本 RUNNING 后失败的 REPLAY 行 FAILED+finished_at+error_code/error_msg、ops 退出码非 0、不残留 RUNNING 均未实跑 |
| AC-18 | **PARTIAL** | LIVE cancel：attempt2 CANCELLED、finished_at=11:04:07.620、error_code=JOB_CANCELLED、error_msg 记 REST CANCELED；后续 attempt3 新行（旧 attempt 保留）；reconcile 只更新 PENDING/RUNNING 行、已终态不回退（`bigdata_ops.py:299` 起） | REPLAY 被取消（main 捕获 JobCancellationException→CANCELLED）无 DB 行/日志证据，仅代码与单测；stream-cancel 未单独留日志 |
| AC-19 | **NOT VERIFIED** | DB 无 status=FAILED 的 data_snapshot，也无 SNAPSHOT_ASOF_FAILED 的 run/attempt；仅代码 `DailyStreamCloseJob:127`（SNAPSHOT_ASOF_FAILED）与设计 §5.2 步骤 7；无对应端到端测试 | 缺端到端：造 FAILED 快照后同 asOf 重跑 → 不复用/不覆盖、FAILED(SNAPSHOT_ASOF_FAILED)；换新 asOf → PUBLISHED |
| AC-20 | **PARTIAL** | `stream_dlq_event` dlq_id=1：status=RESOLVED、resolved_at=10:57:26.128、resolved_by=acceptance、resolve_reason=`acceptance resolve test`；本轮执行 `bash scripts/bigdata-ops.sh resolve-dlq --dlq-id 2`（缺 --reason）→ 输出 `resolve-dlq requires non-empty --reason`、exit 1，dlq 2 仍 OPEN；resolve 后无自动重放（该冲突事件仍未进 canonical） | 「瞬态 DLQ 按原 offset replay 可修复入库」无证据（两条 EVENT_TIME_FUTURE 仍 OPEN、无 TEST-BAD-5 canonical）；成功 resolve 的字段是历史写入，未重做写测试 |
| AC-21 | **NOT VERIFIED** | quant_pipeline_run_attempt 只有 4 个 SUCCESS（T=12-25，NORMAL），无 CALENDAR_MISSING 或 NON_TRADING_DAY 的 run/attempt；仅代码 `DailyStreamCloseJob:61/65` 与 DailyStreamCloseOptions；无 job 级单测 | 缺端到端：market_calendar 无 T 行 → FAILED(CALENDAR_MISSING) 退出 1；is_open=0 → SKIPPED(NON_TRADING_DAY) 退出 0；两者均不写 snapshot/quality |

**汇总（21 项）：PASS 8 / PARTIAL 9 / NOT VERIFIED 4。**

- PASS（8）：AC-01、AC-03、AC-04、AC-05、AC-08、AC-11、AC-14、AC-16
- PARTIAL（9）：AC-02、AC-06、AC-07、AC-09、AC-12、AC-13、AC-15、AC-18、AC-20
- NOT VERIFIED（4）：AC-10、AC-17、AC-19、AC-21

**本轮独立执行的只读验证（摘要）**：
- `mvn -q -o -Dmaven.repo.local=.m2repo -pl hakira-ledger-flink,hakira-ledger-spark,hakira-ledger-quant test` → exit 0（surefire：79 tests、0 failures、0 errors；flink 45/spark 12/quant 22；报告时间 12:19）。
- `bash scripts/doc-lint.sh` → 0 error。
- `docker compose ls` → running(17)；`docker compose ps` → 17 服务；`docker exec … java -version` → 17.0.21.1；`docker exec hakira_ledger_flink_taskmanager id` → uid=0(root)；`docker run --entrypoint java hakira-cloud-project-spark-job -version` → 17.0.21.1；`spark-submit --version` → 3.5.0。
- `python3 scripts/docker-healthcheck.py --since 1m` → exit 0（checkpointNo=34 age=20s、LIVE RUNNING、链校验通过）。
- DB 只读查询：stream_event_record / stream_dlq_event / stream_job_run / data_snapshot / data_quality_result / data_lineage / quant_pipeline_run_attempt / audit_finding / risk_alert / trade_fill / journal_entry / market_calendar。
- 只读 HTTP：gateway ADMIN 登录后 GET `/quant/bigdata/**`；无 token 401；直连 quant 9045 + `X-User-Roles: QUANT_MANAGE` 得 1000（见 AC-11）。
- `resolve-dlq` 缺 `--reason` 的拒绝路径（exit 1，未改 DB）。未注入事件、未执行 daily-close/replay、未改 DB。

**余险与未关闭项**：AC-12 的 non-root 未实现（不记通过）；AC-10/17/19/21 缺端到端失败/取消/日历路径；AC-15/AC-20 的 as-of DLQ 与瞬态重放仅 SQL/单测或历史数据；AC-13 未在 B0 上线后实测 trade→entry 与旧 STREAM 消费者；本轮只读，未重新制造失败快照/取消 REPLAY。

## 八、Lead 补验（2026-12-26 12:22–12:27）

> 以下为 b0-reviewer 矩阵之后的新证据；不修改其原判，按新证据更新汇总。

- **AC-10 → PASS**：`daily-close --trade-date 2026-12-01 --as-of 2026-12-26T12:20:00` → exit 1；quant_pipeline_run FAILED、attempt QUALITY_GATE_FAILED；data_quality_result：**DAILY_HAS_EVENTS HIGH FAIL**、DAILY_DLQ_OPEN/DAILY_LATE_EVENTS/SNAPSHOT_CHECKSUM_REPRODUCIBLE/AS_OF_RANGE_VALID PASS；data_snapshot FAILED/FAIL、rowCount=0。
- **AC-19 → PASS**：同 asOf 12:25 再跑 → exit1，attempt2 FAILED **SNAPSHOT_ASOF_FAILED**（error_msg: existing data_snapshot for same as_of has status=FAILED; use a new asOf）；原 FAILED snapshot 未被覆盖/新增。
- **AC-21 → PARTIAL**：`daily-close --trade-date 1900-01-01` → exit1，attempt1 FAILED **CALENDAR_MISSING**（market_calendar has no row for 1900-01-01）。`is_open=0 → SKIPPED` 分支未实测（calendar 无周末行）。
- **AC-18 → PASS（补 REPLAY 取消）**：REPLAY `SJR-20261226-122334-1454` 经 Flink REST cancel(202) → ledger CANCELLED、error_code=JOB_CANCELLED、finished_at=12:26:45.981；LIVE attempt6 未受影响继续 RUNNING。
- **AC-17 仍 NOT VERIFIED + 新发现**：尝试越界 offset REPLAY（trade-events 999999→1000000）没有失败，而是 RUNNING 等待（原以为会失败）；后经 REST cancel 记 CANCELLED（同 AC-18）。说明「越界 offset 会失败」的触发假设不成立；需补 offset 校验或换失败触发方式。不影响已 APPROVE 的实现判断，但 AC-17 尚不能签。
- **附带修复（挂载）**：发现 `mvn clean` 重建 target 目录后，原挂 target 的 Flink jar 目录会变空（inode 失效）；已改为挂模块目录 `./hakira-ledger-flink:/opt/flink/hakira-ledger-flink:ro`，`JOB_JAR=/opt/flink/hakira-ledger-flink/target/hakira-ledger-flink-job.jar`；重建 Flink 后 stream-up 成功（LIVE attempt6 RUNNING）。
- **补验后汇总（合并 reviewer 原矩阵）**：**PASS 11 / PARTIAL 9 / NOT VERIFIED 1（AC-17）**。
