# PHASE3-02 数据与流批平台底座（B0）— 详细设计

> **文档 ID：** DOC-PHASE3-02-DETAILED-DESIGN
> **版本：** v1.4 · 2026-12-26
> **阶段：** PHASE3-02（三期 B0：数据与流批平台底座）
> **状态：** 🧪 实现完成，独立验证中（设计 v1.3 已评审 APPROVE；用户 2026-12-26 已批准开发）
> **上游：** [PHASE3-02 设计](../../design/phase3/PHASE3-02-DATA-STREAM-BATCH-PLATFORM-DESIGN.md)
> **关联：** [第三期总体设计](../../design/phase3/QUANT-RESEARCH-SYSTEM-OVERALL-DESIGN.md) · [PHASE1-06 大数据详细设计](../phase1/PHASE1-06-BIG-DATA-DETAILED-DESIGN.md) · [PHASE2-17 Compose 单项目](../phase2/PHASE2-17-COMPOSE-SINGLE-PROJECT-DETAILED-DESIGN.md) · [PHASE2-18 量化研究域](../phase2/PHASE2-18-QUANT-RESEARCH-DOMAIN-DETAILED-DESIGN.md) · [API-DOCUMENT](../../design/API-DOCUMENT.md)

> 本文给出 PHASE3-02（B0）的表结构、事件契约规范化、Flink/Spark 作业、只读接口、运维脚本与测试设计；总体目标/边界/验收语义以总体设计为准。**设计及 8 项决定已获 Lead 2026-12-26 确认（见 §十）；实现按 task-4 推进。**
> **评审修订（v1.2，2026-12-26）：** b0-reviewer 的 B1–B3 阻塞与 9 项非阻塞已全部落实到本文（镜像 JDK17、as-of DLQ/质量、账本终态写者、快照复用、committed_offsets、REPLAY 独立 group、jar 路径、init-topics、日历缺行、resolve-dlq、未来 occurredAt、非 root 卷属主、AS_OF 容差）。
> **v1.3 澄清（2026-12-26）：** REPLAY 取消由 main 捕获 `JobCancellationException` 写 CANCELLED（reconcile 仅更新 RUNNING 行，FAILED 不改 CANCELLED）；AC-17 失败 REPLAY 须在账本 RUNNING 后失败；AC-20 的原 offset replay 只适用于时间依赖/瞬态 DLQ（格式/内容非法须修好后新发新 offset）；shade 追加排除 logback/log4j-to-slf4j，normalize 伪代码显式传 nowMs。
> **实现状态（2026-12-26 补强后）：** Spark compose 镜像/JDK17/daily-close 已实测；79 unit tests（45/12/22）与 healthcheck 补强已落。仍为偏差：dev compose 未设 user，Flink JM/TM root（非 root 不作为本次验收通过项）；/stream/runs 与 /snapshots 列表 JSON 列仍为字符串（detail 解析）；sourceRefsJson 字段；audit 新信封 ENVELOPE 端到端未观察。详见测试报告。

---

## 一、实现范围与文件清单

### 1.1 变更清单（计划，实际命名以实现评审为准）

| 文件 / 模块 | 变更 | 说明 |
|---|---|---|
| `file/phase40_data_stream_platform.sql`（暂拟，编号顺延） | 新增 8 张表 | 幂等 `CREATE TABLE IF NOT EXISTS`；不动旧表；登记 `scripts/db-init.sh` 与 `docs/conventions/目录约定.md` |
| `hakira-ledger-flink/pom.xml` | 依赖 + 打包 | `flink-connector-kafka`（与 Flink 1.18 匹配的 3.1.x-1.18）、`mysql-connector-j`、`jackson-databind`；Flink core 在 job jar 中 `provided`；**`maven-shade-plugin` 的 `finalName=hakira-ledger-flink-job`、`outputDirectory=${project.build.directory}`（→ `target/hakira-ledger-flink-job.jar`），shade 排除 `org.springframework.boot:*`/`org.springframework:*`（Spring Boot starter）**；不能用 Spring Boot fat jar 当 Flink 用户 jar |
| `hakira-ledger-flink/src/main/java/com/hakira/ledger/flink/job/StreamIngestJob.java` | 新增（主类） | LIVE / REPLAY 同一入口，参数见 §4.1 |
| `hakira-ledger-flink/.../job/StreamIngestOptions.java` | 新增 | 参数解析、默认值、校验 |
| `hakira-ledger-flink/.../model/RawKafkaRecord.java` | 新增 | topic/partition/offset/timestamp/value bytes |
| `hakira-ledger-flink/.../model/NormalizedEvent.java` | 新增 | 规范化事件（含 occurredAtEpochMs、lateArrival、eventIdOrigin） |
| `hakira-ledger-flink/.../model/DlqRecord.java` | 新增 | reasonCode/reasonDetail/原始 payload |
| `hakira-ledger-flink/.../contract/EventEnvelopeNormalizer.java` | 新增（纯函数） | §3 的规则；不依赖 Flink，便于单测 |
| `hakira-ledger-flink/.../source/KafkaRecordDeserialization.java` | 新增 | 实现 `KafkaRecordDeserializationSchema<RawKafkaRecord>`，保留 topic/partition/offset/时间戳 |
| `hakira-ledger-flink/.../function/ParseValidateFunction.java` | 新增（ProcessFunction） | 调 normalizer；坏事件走 side output（DLQ）；计 input_count |
| `hakira-ledger-flink/.../function/LateMarkFunction.java` | 新增（ProcessFunction） | 比较当前 watermark，标记 `late_arrival`、计 `late_count` |
| `hakira-ledger-flink/.../sink/StreamEventJdbcSink.java` | 新增（RichSinkFunction） | 批量 + `ON DUPLICATE KEY UPDATE` 幂等；同 id 不同 hash → DLQ |
| `hakira-ledger-flink/.../sink/StreamDlqJdbcSink.java` | 新增（RichSinkFunction） | `stream_dlq_event` 幂等写（同坐标同原因 update last_seen） |
| `hakira-ledger-flink/.../ledger/StreamRunLedger.java` | 新增 | `stream_job_run` 起行、计数/心跳、checkpoint、终态 |
| `hakira-ledger-flink/src/test/java/...` | 新增单测 | normalizer / late / 计数 / 幂等判定（§8.1） |
| `hakira-ledger-spark/pom.xml` | 依赖 + 打包 | Spark 依赖 `provided`；MySQL Driver；shade job jar `target/hakira-ledger-spark-job.jar`（`finalName=hakira-ledger-spark-job`），shade 排除 Spring Boot starter |
| `hakira-ledger-spark/.../spark/job/DailyStreamCloseJob.java` | 新增（主类） | 日终事件收口（§5） |
| `hakira-ledger-spark/.../spark/job/DailyStreamCloseOptions.java` | 新增 | 参数解析（tradeDate/asOf/triggeredBy/runMode） |
| `hakira-ledger-spark/.../spark/job/EventChecksum.java` | 新增 | 排序 + SHA-256；可单测 |
| `hakira-ledger-spark/.../spark/job/DailyQualityRules.java` | 新增 | 质量规则与 PASS/WARN/FAIL 判定 |
| `hakira-ledger-spark/src/test/java/...` | 新增单测 | checksum 稳定性、质量判定 |
| `hakira-ledger-quant/.../controller/BigDataController.java` | 新增 | `/quant/bigdata/**` 只读接口，`QUANT_VIEW` |
| `hakira-ledger-quant/.../service/BigDataQueryService.java` | 新增 | 查询/组装/`stale` 计算/limit 校验 |
| `hakira-ledger-quant/.../mapper/BigDataQueryMapper.java` | 新增 | 8 张表只读 SQL（+ pipeline attempts） |
| `hakira-ledger-entry/.../entry/audit/AuditEventPublisher.java` | 修改（小） | 追加**可空** eventId + type/source/schemaVersion/data（信封）；**保留**原扁平字段（Lead 2026-12-26 已确认） |
| `hakira-ledger-trade/.../service/TradeBookingService.java`、`TradeAccountService.java` | 修改（小） | 事件信封追加 `schemaVersion: "1.0"`、可选 `publishedAt`；其余字段不动 |
| `docker-compose.yml` | 修改 | 增加 flink-jobmanager / flink-taskmanager（**`flink:1.18.0-scala_2.12-java17`**）、命名卷、一次性 `flink-volume-init`（chown 卷到 flink UID/GID）；`spark-job`（profile `jobs`，一次性，镜像 JDK17） |
| `docker/Dockerfile.sparkjob` | 新增 | **固定 JDK17**（`eclipse-temurin:17-jre-jammy` 为基，多阶段从 `apache/spark:3.5.0` 拷 `/opt/spark`，或已实测 JDK17 的 Spark tag）+ spark job jar（`/opt/spark/jars/hakira-ledger-spark-job.jar`）+ mysql-connector-j（一次性 `local[2]`）；构建后 `java -version`=17、`spark-submit --version` 必须通过 |
| `file/docker-compose-bigdata.yml` | 标为历史（不删除） | Lead 在顶部注明被 PHASE3-02（根 compose 的 Flink 服务）取代；不入根 compose、不再单独启动 |
| `scripts/bigdata-ops.sh` | 新增 | init-topics / init-volumes / stream-up / stream-status / stream-cancel / replay / daily-close / reconcile-runs / resolve-dlq（§7） |
| `scripts/db-init.sh` | 修改 | 追加 phase40 SQL 执行 |
| `scripts/docker-healthcheck.py` | 修改 | Flink 容器/作业/checkpoint/心跳 + `/quant/bigdata/**` 检查（§7.5） |
| `scripts/ci-local.sh` | 修改 | 去掉对 `hakira-ledger-flink`/`hakira-ledger-spark` 的构建排除，纳入两模块单测 |
| `docs/design/API-DOCUMENT.md`、`docs/INDEX.md`、`docs/requirements/ROADMAP.md`、`docs/design/ARCHITECTURE.md`、`AGENTS.md`、`docs/conventions/目录约定.md` | 修改（Lead 负责） | 接口文档、索引、容器 15→17、SQL 登记；**B0 本轮不改** |
| `frontend/` | 不改 | B0 无前端；FE-6/FE-7 另阶段 |

> **写范围（Lead 2026-12-26 已确认）：** T4 写范围已扩展为 `hakira-ledger-quant`（只读 API）、`hakira-ledger-entry`（`AuditEventPublisher` 补信封/可空 eventId，向后兼容）、`hakira-ledger-trade`（`schemaVersion`）、`docs/design/API-DOCUMENT.md`（仅 B0）。上表其余 Lead 负责项按归属执行。

### 1.2 不变量（实现时不可违反）

1. 不修改/删除 `stream_event_record` 的既有行；canonical 存储只插不改。
2. 幂等裁决在 MySQL 唯一键（`event_id`、`(topic, partition_no, kafka_offset)`）；Flink state 不承担去重。
3. 任何写入计数/质量/账本的路径失败都要可见（抛异常或写 FAILED），不得 catch 后静默。
4. 不改 `audit_finding`/`risk_alert`/`journal_entry`/`trade_*`；不调用业务写接口。
5. 时间一律 `Asia/Shanghai` 落库（`datetime(3)`）；解析带 offset 的 ISO-8601 并统一换算。
6. `data_snapshot` 的 `(snapshot_type, target_date, as_of)` 唯一且不可变；同键重跑 checksum 必须一致。
7. 新增 3 个 topic 只建不消费/生产；不新增外部数据源、不付费。

---

## 二、数据模型（DDL）

### 2.1 总则

- 迁移文件 `file/phase40_data_stream_platform.sql`（暂拟），只 `CREATE TABLE IF NOT EXISTS`，不 `ALTER` 旧表，不写种子业务数据；重复执行安全。
- 表沿用项目约定：`ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci`；时间 `datetime(3)`；无外键（与现有库一致），靠应用 + 唯一键保证。
- 字段长度是可实现约束（Flink normalizer 超长 → DLQ `ENVELOPE_INVALID` 或截断 detail 到 1000 字符）。

### 2.2 `stream_event_record`（canonical 事件）

```sql
CREATE TABLE IF NOT EXISTS stream_event_record (
    event_id         varchar(80)  NOT NULL COMMENT '事件业务唯一键（信封 eventId；或 legacy 派生）',
    event_type       varchar(64)  NOT NULL COMMENT 'ORDER_FILLED / AUDIT.REVERSE_ENTRY ...',
    source           varchar(48)  NOT NULL COMMENT 'trade-service / entry-service ...',
    schema_version   varchar(16)  NOT NULL DEFAULT '1.0',
    event_id_origin  varchar(16)  NOT NULL DEFAULT 'ENVELOPE' COMMENT 'ENVELOPE / DERIVED_OFFSET',
    topic            varchar(48)  NOT NULL,
    partition_no     int          NOT NULL,
    kafka_offset     bigint       NOT NULL,
    occurred_at      datetime(3)  NOT NULL COMMENT '事件时间 occurredAt → Asia/Shanghai',
    published_at     datetime(3)  NULL,
    received_at      datetime(3)  NOT NULL COMMENT 'Kafka record timestamp → Asia/Shanghai',
    visible_at       datetime(3)  NOT NULL COMMENT '首次成功写入时间（as-of 边界）',
    trade_date       date         NULL COMMENT 'data.tradeDate，否则 occurredAt 的上海日期',
    late_arrival     tinyint      NOT NULL DEFAULT 0 COMMENT '1=处理时 occurred_at < 当前 watermark',
    is_replay        tinyint      NOT NULL DEFAULT 0 COMMENT '首次入库时为 REPLAY 运行',
    subject          varchar(100) NULL,
    correlation_id   varchar(64)  NULL,
    raw_payload_hash char(64)     NOT NULL COMMENT 'Kafka value 原始字节 SHA-256 hex',
    raw_payload      longtext     NOT NULL COMMENT '原始 JSON 文本（不重排、不可变）',
    data_json        json         NOT NULL COMMENT '规范化后的 data 对象',
    ingest_run_id    varchar(48)  NOT NULL COMMENT '首次入库的 stream_job_run.run_id',
    created_at       datetime(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (event_id),
    UNIQUE KEY uk_stream_event_coord (topic, partition_no, kafka_offset),
    KEY idx_stream_event_date_visible (trade_date, visible_at),
    KEY idx_stream_event_type (event_type, trade_date),
    KEY idx_stream_event_occurred (occurred_at),
    KEY idx_stream_event_run (ingest_run_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='B0 canonical 事件（只插不改）';
```

- `raw_payload_hash` = 对 Kafka value 的原始 UTF-8 字节做 SHA-256（小写 hex）；判断 eventId 冲突与日终 checksum 都用它。
- `visible_at` 是写入时的服务端时间（`CURRENT_TIMESTAMP(3)` 或 JVM `now`），**不是** `received_at`。
- `is_replay` 只在首次写入时取当时 run_mode；后续重放不更新既有行（幂等忽略），所以它描述“这条记录最初如何入库”，而不是“它被重放过”。
- `late_arrival` 同理只记首次到达时的判定；重放迟到不计入（replay 的 ledger 计数另算）。

### 2.3 `stream_dlq_event`（坏事件）

```sql
CREATE TABLE IF NOT EXISTS stream_dlq_event (
    dlq_id          bigint       NOT NULL AUTO_INCREMENT,
    topic           varchar(48)  NOT NULL,
    partition_no    int          NOT NULL,
    kafka_offset    bigint       NOT NULL,
    event_id        varchar(80)  NULL,
    reason_code     varchar(48)  NOT NULL COMMENT 'JSON_INVALID/ENVELOPE_INVALID/SCHEMA_UNSUPPORTED/EVENT_TIME_INVALID/EVENT_TIME_FUTURE/EVENT_ID_CONFLICT/PAYLOAD_TOO_LARGE/INTERNAL_ERROR',
    reason_detail   varchar(1000) NULL,
    payload_hash    char(64)     NULL,
    raw_payload     longtext     NULL,
    ingest_run_id   varchar(48)  NULL,
    status          varchar(16)  NOT NULL DEFAULT 'OPEN',
    first_seen_at   datetime(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    last_seen_at    datetime(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    resolved_at     datetime(3)  NULL COMMENT 'resolve-dlq 时间；as-of 质量用 resolved_at > as_of 判当时 OPEN',
    resolved_by     varchar(64)  NULL,
    resolve_reason  varchar(500) NULL,
    PRIMARY KEY (dlq_id),
    UNIQUE KEY uk_stream_dlq (topic, partition_no, kafka_offset, reason_code),
    KEY idx_stream_dlq_status (status, first_seen_at),
    KEY idx_stream_dlq_event (event_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='B0 流式坏事件（OPEN/RESOLVED，不自动重放）';
```

- 幂等写：`INSERT ... ON DUPLICATE KEY UPDATE last_seen_at=CURRENT_TIMESTAMP(3), ingest_run_id=VALUES(ingest_run_id), reason_detail=VALUES(reason_detail)`。同一记录重放不会膨胀。**不要**在 upsert 里改 `resolved_*`。
- **关闭路径（v1.2）**：`bigdata-ops.sh resolve-dlq --dlq-id <id> --reason "<原因>" [--resolved-by <user>]` → 仅 `status='OPEN'` 可 UPDATE 为 `RESOLVED`，写 `resolved_at=NOW(3)`、`resolved_by`、`resolve_reason`（reason 必填且非空，否则非 0 退出）；无 HTTP 写接口。**不自动重放**：**原 offset replay 只对时间依赖/瞬态原因的 DLQ 有效**（如 `EVENT_TIME_FUTURE`（时钟/容差修好后）、DB 中断等）；`JSON_INVALID`/`ENVELOPE_INVALID`/`SCHEMA_UNSUPPORTED`/`EVENT_ID_CONFLICT` 等内容/格式非法事件原样重放仍会进 DLQ（只更新 last_seen/reason_detail），必须修复生产者后**新发新 offset（新 eventId）**。对瞬态 DLQ 可按原 offset 重投；重投成功入 canonical，DLQ 行保留且保持 RESOLVED（同坐标同原因再次写入时只更新 last_seen/reason_detail，不回退成 OPEN）。
- 手工 SQL 兜底（仅事故时）：`UPDATE stream_dlq_event SET status='RESOLVED', resolved_at=NOW(3), resolved_by=?, resolve_reason=? WHERE dlq_id=? AND status='OPEN'`；必须同时填 reason，不提供删除。
- **as-of 判定**：某时刻 as-of 是否 OPEN = `first_seen_at <= as_of AND (resolved_at IS NULL OR resolved_at > as_of)`；不能用“当前 status”判断历史。

### 2.4 `stream_job_run`（流式运行账本，按 attempt 一行）

```sql
CREATE TABLE IF NOT EXISTS stream_job_run (
    run_id            varchar(48)  NOT NULL,
    job_code          varchar(64)  NOT NULL COMMENT 'STREAM_INGEST_NORMALIZE',
    job_version       varchar(40)  NOT NULL COMMENT '构建版本/commit',
    run_mode          varchar(16)  NOT NULL COMMENT 'LIVE / REPLAY',
    logical_run_key   varchar(160) NOT NULL COMMENT 'JOB:LIVE 或 JOB:REPLAY:<requestKey>',
    attempt           int          NOT NULL COMMENT '同一 logical_run_key 下从 1 递增',
    status            varchar(16)  NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING/RUNNING/SUCCESS/FAILED/CANCELLED',
    flink_job_id      varchar(64)  NULL,
    checkpoint_no     bigint       NULL,
    checkpoint_at     datetime(3)  NULL,
    watermark_at      datetime(3)  NULL COMMENT '最近一次 checkpoint 时的当前 watermark（有限值）',
    input_from_offsets json        NULL COMMENT '启动起点 {topic:[{partition,offset}]}（LIVE 为解析后起点；REPLAY=startOffsets）',
    input_to_offsets   json        NULL COMMENT 'REPLAY 的结束 offset（exclusive）',
    committed_offsets  json        NULL COMMENT 'LIVE 启动时 group 已提交位点（可能为空）；REPLAY 为 null',
    input_count       bigint       NOT NULL DEFAULT 0,
    output_count      bigint       NOT NULL DEFAULT 0 COMMENT '新落 canonical 的行数',
    duplicate_count   bigint       NOT NULL DEFAULT 0,
    late_count        bigint       NOT NULL DEFAULT 0,
    dlq_count         bigint       NOT NULL DEFAULT 0,
    started_at        datetime(3)  NULL,
    heartbeat_at      datetime(3)  NULL,
    finished_at       datetime(3)  NULL,
    error_code        varchar(64)  NULL,
    error_msg         varchar(1000) NULL,
    replay_of_run_id  varchar(48)  NULL,
    triggered_by      varchar(64)  NULL,
    metrics_json      json         NULL,
    created_at        datetime(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (run_id),
    UNIQUE KEY uk_stream_run_attempt (logical_run_key, attempt),
    KEY idx_stream_run_job (job_code, status, started_at),
    KEY idx_stream_run_heartbeat (status, heartbeat_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='B0 流式作业运行账本（每次提交/重试一行）';
```

- `logical_run_key`：LIVE = `STREAM_INGEST_NORMALIZE:LIVE`（多次重提共用，attempt 递增）；REPLAY = `STREAM_INGEST_NORMALIZE:REPLAY:<replayKey>`（一次重放请求一个 key，`replayKey` 由 CLI 生成时间戳）。
- `run_id` 示例：`SJR-20261226-143102-a1`（CLI 或 job 生成，全局唯一）。
- 状态迁移：`PENDING → RUNNING → SUCCESS | FAILED | CANCELLED`。终态不回退；重试是新 attempt。
- `stale` 不落库：读接口用 `status=RUNNING AND heartbeat_at < NOW(3) - INTERVAL 120 SECOND` 计算布尔值。
- **终态写者（v1.2，按 run_mode）**：REPLAY 以前台 attached 提交，`main` 在 `env.execute()` 返回/抛异常后写 SUCCESS/FAILED + `finished_at`；LIVE 用 `flink run -d`，main 只写 RUNNING（**不存在“main 返回→SUCCESS”**），终态由 `reconcile-runs` 读 Flink REST 回写（FINISHED→SUCCESS、FAILED→FAILED `FLINK_JOB_FAILED`、CANCELED→CANCELLED，均写 finished_at）；Flink REST 不可达且心跳过期→FAILED `HEARTBEAT_TIMEOUT`；`stream-cancel` 取消后轮询 REST 并触发 reconcile。
- 唯一键 `(logical_run_key, attempt)` 用来保证并发提交冲突可见（重复提交同一 attempt 报唯一键错，CLI 提示“已有运行中 attempt”）。

### 2.5 `quant_pipeline_run` 与 `quant_pipeline_run_attempt`

```sql
CREATE TABLE IF NOT EXISTS quant_pipeline_run (
    run_id                 varchar(48) NOT NULL,
    pipeline_definition_id varchar(64) NOT NULL COMMENT 'B0: P3_B0_DAILY_CLOSE',
    trade_date             date        NOT NULL,
    stage                  varchar(40) NOT NULL COMMENT 'B0: STREAM_DAILY_CLOSE',
    run_key                varchar(220) NOT NULL COMMENT 'pipeline_definition_id|trade_date|stage',
    status                 varchar(16) NOT NULL DEFAULT 'PENDING',
    attempt                int         NOT NULL DEFAULT 0 COMMENT '当前最新 attempt 序号',
    current_attempt_id     varchar(48) NULL,
    run_mode               varchar(16) NOT NULL DEFAULT 'NORMAL' COMMENT 'NORMAL / BACKFILL',
    data_cutoff            datetime(3) NULL,
    triggered_by           varchar(64) NULL,
    created_at             datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at             datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (run_id),
    UNIQUE KEY uk_quant_pipeline_run (pipeline_definition_id, trade_date, stage),
    UNIQUE KEY uk_quant_pipeline_run_key (run_key),
    KEY idx_quant_pipeline_status (status, trade_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='日终/批运行账本（逻辑运行，A3 复用）';

CREATE TABLE IF NOT EXISTS quant_pipeline_run_attempt (
    attempt_id         varchar(48) NOT NULL,
    run_id             varchar(48) NOT NULL,
    attempt            int         NOT NULL,
    status             varchar(16) NOT NULL COMMENT 'PENDING/RUNNING/SUCCESS/FAILED/CANCELLED/SKIPPED',
    started_at         datetime(3) NULL,
    finished_at        datetime(3) NULL,
    data_cutoff        datetime(3) NULL,
    input_snapshot_ids json        NULL,
    output_snapshot_id varchar(48) NULL,
    metrics_json       json        NULL,
    error_code         varchar(64) NULL,
    error_msg          varchar(1000) NULL,
    triggered_by       varchar(64) NULL,
    created_at         datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (attempt_id),
    UNIQUE KEY uk_quant_attempt (run_id, attempt),
    KEY idx_quant_attempt_status (status, started_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='批运行每次尝试（不覆盖旧 attempt）';
```

- 逻辑键 = `(pipeline_definition_id, trade_date, stage)` 唯一；`run_key` 是同一三元组的字符串形式，便于日志/排障。
- `run_id` 示例 `QPR-20261226-STREAM_DAILY_CLOSE`（或 UUID，只要 ≤48 且稳定唯一）；`attempt_id` 示例 `QPA-20261228-STREAM_DAILY_CLOSE-0001`（= `QPA-` + run_id 去掉 `QPR-` 前缀 + attempt 4 位，≤48；含 stage，避免多 stage 同日碰撞）。
- `P3_B0_DAILY_CLOSE` / `STREAM_DAILY_CLOSE` 在实现中常量化；一旦逻辑变更须改 `pipeline_definition_id` 版本（如 `P3_B0_DAILY_CLOSE_V2`），不复用旧名。
- `input_snapshot_ids` 预留给后续（B0 日终的输入不是 `data_snapshot` 而是活表 + as-of，可写 `null`）；`metrics_json` 存 `rowCount/checksum/durationMs/dlqOpen/lateCount`。

### 2.6 `data_quality_result`

```sql
CREATE TABLE IF NOT EXISTS data_quality_result (
    result_id      bigint       NOT NULL AUTO_INCREMENT,
    scope          varchar(16)  NOT NULL COMMENT 'BATCH（预留 STREAM）',
    dataset        varchar(64)  NOT NULL COMMENT 'B0: STREAM_EVENT_DAILY',
    target_date    date         NOT NULL,
    rule_code      varchar(64)  NOT NULL,
    severity       varchar(8)   NOT NULL COMMENT 'HIGH/MEDIUM/LOW',
    status         varchar(8)   NOT NULL COMMENT 'PASS/WARN/FAIL',
    checked_count  bigint       NOT NULL DEFAULT 0,
    failed_count   bigint       NOT NULL DEFAULT 0,
    detail         varchar(1000) NULL,
    run_id         varchar(48)  NOT NULL COMMENT 'quant_pipeline_run.run_id（逻辑运行）',
    as_of          datetime(3)  NOT NULL,
    created_at     datetime(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (result_id),
    UNIQUE KEY uk_data_quality (dataset, target_date, rule_code, run_id),
    KEY idx_quality_dataset_date (dataset, target_date, as_of)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='B0 日终质量结果（按逻辑 run 覆盖为最新重试结果；attempt 历史在 attempt.metrics_json）';
```

- 写：Spark 用 `INSERT ... ON DUPLICATE KEY UPDATE status=VALUES(status), checked_count=..., failed_count=..., detail=..., as_of=VALUES(as_of)`；同一逻辑 run 的重试覆盖质量行，不新增重复行。
- `run_id` NOT NULL，且与唯一键组合避免 NULL 导致唯一键失效。

### 2.7 `data_snapshot`

```sql
CREATE TABLE IF NOT EXISTS data_snapshot (
    snapshot_id     varchar(48)  NOT NULL,
    snapshot_type   varchar(32)  NOT NULL COMMENT 'B0: STREAM_EVENT_DAILY',
    target_date     date         NOT NULL,
    as_of           datetime(3)  NOT NULL,
    source_refs_json json        NOT NULL COMMENT '表/谓词/T 及可选 offset/run 引用',
    row_count       bigint       NOT NULL,
    checksum        char(64)     NOT NULL COMMENT '见 §5.3',
    quality_status  varchar(8)   NOT NULL COMMENT 'PASS/WARN/FAIL',
    status          varchar(16)  NOT NULL COMMENT 'PUBLISHED/FAILED',
    run_id          varchar(48)  NULL,
    created_by      varchar(64)  NULL,
    created_at      datetime(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (snapshot_id),
    UNIQUE KEY uk_data_snapshot (snapshot_type, target_date, as_of),
    KEY idx_snapshot_date (snapshot_type, target_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='B0 不可变数据快照清单';
```

- 只插不改：同 `(snapshot_type, target_date, as_of)` 已存在时，**仅当 `status=PUBLISHED` 且 checksum 相同** → 复用 `snapshot_id`（不插新行）；既有 `status=FAILED` → **不复用、不覆盖**，本次运行 FAILED（`error_code=SNAPSHOT_ASOF_FAILED`，需换新 `as_of` 重建）；`PUBLISHED` 但 checksum 不同 → 不更新旧行，质量 HIGH 失败 + 本次运行 FAILED。
- `status=FAILED` 的快照仅作失败证据，**下游不得消费**；只有 `PUBLISHED`（`quality_status=PASS|WARN`）才可作为可信输入。
- `snapshot_id` 示例：`SNP-STREAM_EVENT_DAILY-20261226-1798286400123`（≤48）；或 UUID；唯一即可。

### 2.8 `data_lineage`

```sql
CREATE TABLE IF NOT EXISTS data_lineage (
    lineage_id  bigint       NOT NULL AUTO_INCREMENT,
    target_type varchar(24)  NOT NULL COMMENT 'SNAPSHOT/QUALITY/ALERT(预留)/...',
    target_id   varchar(96)  NOT NULL,
    source_type varchar(24)  NOT NULL COMMENT 'RUN/SNAPSHOT/STREAM_EVENT_RECORD/EVENT(预留)',
    source_id   varchar(160) NOT NULL,
    relation    varchar(24)  NOT NULL COMMENT 'DERIVED_FROM/AGGREGATES/CHECKS',
    job_code    varchar(64)  NULL,
    run_id      varchar(48)  NULL,
    created_at  datetime(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (lineage_id),
    UNIQUE KEY uk_data_lineage (target_type, target_id, source_type, source_id, relation),
    KEY idx_lineage_source (source_type, source_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='B0 轻量血缘边（记录内嵌来源在 stream_event_record）';
```

- B0 写入示例：`(SNAPSHOT, snapshotId) DERIVED_FROM (RUN, runId)`；`(SNAPSHOT, snapshotId) AGGREGATES (STREAM_EVENT_RECORD, "STREAM_EVENT_DAILY:2026-12-26")`；`(QUALITY, "STREAM_EVENT_DAILY:2026-12-26") CHECKS (SNAPSHOT, snapshotId)`。
- 预留：`(ALERT, alertId) DERIVED_FROM (EVENT, eventId)` 等由 PHASE3-03 写入；B0 不创建告警表。

---

## 三、事件契约规范化（EventEnvelopeNormalizer，纯函数）

### 3.1 信封与规范化字段

输入 = `RawKafkaRecord{ topic, partition, offset, recordTimestamp, valueBytes }`；输出 = `NormalizationResult`（`NormalizedEvent` 或 `DlqRecord`），无副作用，可单测。

```json
{
  "eventId": "EVT-20261226143102-8f3a1c",
  "type": "ORDER_FILLED",
  "source": "trade-service",
  "subject": "SIM-001",
  "occurredAt": "2026-12-26T14:31:02.123+08:00",
  "publishedAt": "2026-12-26T14:31:02.300+08:00",
  "schemaVersion": "1.0",
  "correlationId": "EVT-20261226143102-8f3a1c",
  "data": { "fillId": "FILL-ORD-1-1", "orderId": "ORD-1", "accountId": "SIM-001", "code": "600036", "tradeDate": "2026-12-26", "price": 10.50, "qty": 100 }
}
```

`NormalizedEvent` 字段与 canonical 表列一一对应：

| 字段 | 规则 |
|---|---|
| `eventId` | 信封 path：trim 后非空、≤80；legacy audit path：`"AUD-" + sha256(topic|partition|offset).substring(0, 24)`（小写 hex）。 |
| `eventIdOrigin` | `ENVELOPE` 或 `DERIVED_OFFSET`（仅 legacy audit）。 |
| `eventType` | 信封 `type`（trim、≤64）；legacy audit = `"AUDIT." + operation`（operation 空 → `ENVELOPE_INVALID`）。 |
| `source` | 信封 `source`（≤48）；legacy audit = `entry-service`。 |
| `schemaVersion` | 缺省 `"1.0"`；必须匹配 `^[0-9]+\.[0-9]+$`；major 必须为 1，否则 `SCHEMA_UNSUPPORTED`。 |
| `occurredAtEpochMs` | `OffsetDateTime.parse(occurredAt)`；失败则试 `LocalDateTime.parse(...).atZone(Asia/Shanghai)`；再失败 → `EVENT_TIME_INVALID`。 |
| `occurredAt`（DB） | 上述时间换算到 `Asia/Shanghai` 的 `LocalDateTime`，落 `datetime(3)`。 |
| 未来时间闸门 | 如果 `occurredAtEpochMs > nowMs + maxFutureSkewMs`（默认 60000）→ `EVENT_TIME_FUTURE`。`normalize(raw, nowMs)` 的 `nowMs` 显式传入，便于单测（不在纯函数内部调 `now()`）。 |
| `publishedAt` | 可选，解析失败置 null（不拒收）；缺省 null。 |
| `receivedAt` | `recordTimestamp`（Kafka record 时间）换算 `Asia/Shanghai`；Kafka 无时间戳时用当前时间。 |
| `tradeDate` | 若 `data.tradeDate` 存在且是合法 `yyyy-MM-dd` 用它；否则 `occurredAt` 的 `Asia/Shanghai` 日期。**不**用当前日期。 |
| `subject` | 信封 `subject`（≤100）；legacy audit 可填 `entityId`。 |
| `correlationId` | 信封 `correlationId`（≤64）。 |
| `dataJson` | 信封 `data`（必须是 JSON 对象，序列化为 JSON）；legacy audit = `{operation, entityType, entityId, detail, operator}`。 |
| `rawPayload` | Kafka value 原始 UTF-8 文本（不重排）；`rawPayloadHash = sha256(valueBytes)` 小写 hex。 |

### 3.2 识别路径（先信封，后 legacy audit）

```text
bytes → UTF-8 JSON 解析
  ├─ 不是合法 JSON 或顶层不是对象                     → DLQ JSON_INVALID
  ├─ 有 eventId 或（type 与 data 同时存在）            → 信封路径（§3.3）
  ├─ 有 operation 与 occurredAt（无 eventId）          → legacy audit 映射（§3.4）
  └─ 其他                                             → DLQ ENVELOPE_INVALID
```

> 注意：`entry` 的 `AuditEventPublisher` 升级后会**同时**带信封字段和旧扁平字段，此时走信封路径，`type=AUDIT.<operation>`、`source=entry-service`；旧消费者 `AuditStreamConsumer` 仍读顶层 `operation/entityType/entityId/detail/operator/occurredAt`，不受影响。

### 3.3 信封路径校验与拒绝码

| 条件 | reason_code | detail 示例 |
|---|---|---|
| value 不是合法 JSON / 非对象 | `JSON_INVALID` | 解析异常 message 前 300 字 |
| `eventId` 缺失/空/超 80 | `ENVELOPE_INVALID` | `eventId missing` |
| `type` 缺失/空/超 64 | `ENVELOPE_INVALID` | `type missing` |
| `source` 缺失/空/超 48 | `ENVELOPE_INVALID` | `source missing` |
| `data` 缺失或不是对象 | `ENVELOPE_INVALID` | `data must be object` |
| `occurredAt` 缺失/无法解析 | `EVENT_TIME_INVALID` | `occurredAt unparseable: ...` |
| `occurredAt` 晚于 `now + 60s`（`maxFutureSkewMs`） | `EVENT_TIME_FUTURE` | `occurredAt=... now=... maxFutureSkewMs=60000` |
| `schemaVersion` 非 x.y 或 major ≠ 1 | `SCHEMA_UNSUPPORTED` | `schemaVersion=2.0 (supported major=1)` |
| value 字节 > `maxPayloadBytes`（默认 1 MiB） | `PAYLOAD_TOO_LARGE` | `bytes=...` |
| 写 canonical 时同 eventId 的 `raw_payload_hash` 不同 | `EVENT_ID_CONFLICT` | `existingHash=... newHash=...` |
| 未预期异常 | `INTERNAL_ERROR` | 异常类名 + message（截 900 字） |

- DLQ 的 `event_id` 尽量填（能解析出时）；`payload_hash` 有字节就填；`raw_payload` 超长时截断到 e.g. 64KB 并在 detail 注明（`rawTruncated=true`）。
- 校验顺序：payload size → JSON → 路径 → 必填/长度 → schemaVersion → occurredAt 解析 → 未来时间闸门（> now+60s）→ tradeDate 归一。遇到第一个失败即 DLQ（每记录一条）。

### 3.4 legacy audit 映射（无 eventId 时）

```text
eventId      = "AUD-" + hex(sha256(topic + "|" + partition + "|" + offset))[0:24]
eventType    = "AUDIT." + trim(operation)
source       = "entry-service"
schemaVersion= "1.0"
occurredAt   = 扁平 occurredAt（缺失/非法 → EVENT_TIME_INVALID，不用 now() 兜底）
data         = { operation, entityType, entityId, detail, operator }
subject      = entityId（可选）
tradeDate    = occurredAt 的上海日期
eventIdOrigin= DERIVED_OFFSET
```

- 派生 id 只对“同一条 Kafka 记录（同 topic/partition/offset）”稳定；同一条审计事件被重新发布（新 offset）会得到新 id → 不能去重。Lead 2026-12-26 已确认：`AuditEventPublisher` 增补**可空** eventId + 信封（保留旧扁平字段）；历史/无 eventId 事件仍按上述 offset 派生，跨 offset 重复发布无去重为**已知限制**。把 `event_id_origin=DERIVED_OFFSET` 暴露在 API 里，B1 不得把这种记录当“可去重业务事件”做高优告警。

### 3.5 现有生产侧的增量修改（向后兼容）

**`TradeBookingService` / `TradeAccountService`**（写 outbox 时）在信封里追加：
```json
{
  "eventId": "EVT-...", "type": "ORDER_FILLED", "source": "trade-service",
  "occurredAt": "2026-12-26T14:31:02.123+08:00",
  "publishedAt": "2026-12-26T14:31:02.300+08:00",
  "schemaVersion": "1.0",
  "data": { }
}
```
- 已有 `eventId/type/source/occurredAt/data` 保持不变；只加 `schemaVersion`、可选 `publishedAt`。旧的 outbox 行无这些字段，normalizer 默认 1.0。entry `TradeEventConsumer` 反序列化到 Map/DTO 时忽略未知字段（实施时确认其 ObjectMapper 未开启 FAIL_ON_UNKNOWN_PROPERTIES）。

**`AuditEventPublisher.publish(...)`**（Lead 2026-12-26 已确认）：生成**可空**的 `eventId="AUD-"+IdGeneratorUtil.getId()`（发布时生成）；顶层追加 `eventId/type ("AUDIT."+operation)/source ("entry-service")/schemaVersion ("1.0")/data ({operation,entityType,entityId,detail,operator})`；**保留**原 `operation/entityType/entityId/detail/operator/occurredAt` 扁平字段（`AuditStreamConsumer` 继续读）。Kafka key 继续用 entityId（不改分区键）。

---

## 四、Flink 作业 `STREAM_INGEST_NORMALIZE` 详细设计

### 4.1 入口、参数与环境变量

主类：`com.hakira.ledger.flink.job.StreamIngestJob`；作业名：LIVE = `b0-stream-ingest-normalize`，REPLAY = `b0-stream-ingest-replay`。

| 参数 | 默认 | 说明 |
|---|---|---|
| `--mode` | `LIVE` | `LIVE`（无界，committed offsets 起步）或 `REPLAY`（有界，显式起止 offset） |
| `--startOffsets` | null | REPLAY 必填：`{"trade-events":[{"partition":0,"offset":100}],"audit-events":[{"partition":0,"offset":50}]}` |
| `--endOffsets` | null | REPLAY 必填：同结构，**exclusive** 结束位点 |
| `--replayKey` | 时间戳 | REPLAY 的 `logical_run_key` 后缀，生成 `STREAM_INGEST_NORMALIZE:REPLAY:<replayKey>` |
| `--group-id` | `flink-b0-stream-ingest-live` | **仅 LIVE 可改**；REPLAY 强制使用独立 group `flink-b0-stream-ingest-replay`（不得用 LIVE group），不读已提交位点、不提交 group 位点 |
| `--maxFutureSkewMs` | `60000` | `occurredAt > now + 该值` → DLQ `EVENT_TIME_FUTURE`；与 AS_OF 容差同口径 |
| `--watermarkOutOfOrderMs` | `30000` | 乱序容忍 |
| `--idleMs` | `60000` | 分区空闲判定 |
| `--checkpointIntervalMs` | `30000` | checkpoint 间隔 |
| `--parallelism` | `1` | B0 固定 1（事件量小；并行度提升需重新评估 watermark/分区） |
| `--maxPayloadBytes` | `1048576` | 超过 → DLQ PAYLOAD_TOO_LARGE |
| `--jobVersion` | 构建注入（如 `phase3-02-v1.0.0`） | 落账本 |
| `--triggeredBy` | `ops` | 落账本（由 CLI 传 `$USER`） |
| `--name` | 上述作业名 | Flink 作业名 |

环境变量（不把密码放 CLI 参数）：`KAFKA_BOOTSTRAP_SERVERS=kafka:9092`、`HAKIRA_DB_URL`、`HAKIRA_DB_USER`、`HAKIRA_DB_PASSWORD`、`CHECKPOINT_DIR=file:///flink/checkpoint`、`TZ=Asia/Shanghai`。

### 4.2 拓扑

```text
KafkaSource<RawKafkaRecord>  (topics: trade-events, audit-events)
        │
        ▼
ParseValidateFunction  ── side output [dlq] ──► StreamDlqJdbcSink ──► stream_dlq_event
        │ valid NormalizedEvent
        ▼
assignTimestampsAndWatermarks(forBoundedOutOfOrderness(30s))
        │
        ▼
LateMarkFunction (对比当前 watermark → late_arrival / late_count)
        │
        ▼
StreamEventJdbcSink ── 幂等 insert / conflict→DLQ ──► stream_event_record / stream_dlq_event
        │
        └─ 计数/心跳/checkpoint 通知 ─► stream_job_run（UPDATE 累加 + 心跳）
```

- 两条 branch（valid 与 dlq side output）由不同 sink 处理；DLQ sink 的 `EVENT_ID_CONFLICT` 来自 valid sink 的冲突判定（valid sink 直接写 DLQ 表，不回流 side output，避免拓扑环路）。
- 并行度 1；不 keyBy、不用 keyed state、不用 window（B0）；sink 的幂等在 MySQL。

### 4.3 Kafka Source 与反序列化

- source：`KafkaSource.<RawKafkaRecord>builder()`，`setBootstrapServers(env)`、`setTopics("trade-events","audit-events")`、自定义 `KafkaRecordDeserializationSchema`（见下）、`setGroupId(groupId)`。
- LIVE：`setStartingOffsets(OffsetsInitializer.committedOffsets(OffsetResetStrategy.EARLIEST))`；首次启动/无已提交位点 → 从保留窗口最早开始（把现存事件补进 canonical，幂等）；`.setProperty("commit.offsets.on.checkpoint", "true")`。
- REPLAY：`setStartingOffsets(OffsetsInitializer.offsets(startOffsets))`；`setBounded(OffsetsInitializer.offsets(endOffsets))`（Flink 1.18 `KafkaSource.Builder#setBounded`）；**独立 group `flink-b0-stream-ingest-replay`，不读取 committed offsets，显式 `commit.offsets.on.checkpoint=false`（不提交 group 位点）**；REPLAY 正确性只取决于显式起止 offset + sink 幂等。若实现的 connector 版本不支持 offset 形式的 setBounded：改用 connector 支持的 bounded 写法（按时间边界或由作业内部按 `(topic,partition,offset)` 终止，需单测覆盖），**不得静默多读/漏读**。
- `RawKafkaRecord`：`topic`、`partition`、`offset`、`recordTimestamp`、`valueBytes`（byte[]）。由 `ConsumerRecord` 直接构造（不能用 SimpleStringSchema，因为会丢分区/offset 血缘）。
- Source parallelism 1；水印不会因分区空闲永久卡住（B0 单分区；`withIdleness(60s)` 为将来多分区准备）。

### 4.4 解析/校验、水印与迟到（关键逻辑）

```java
// ParseValidateFunction.processElement（示意）
try {
    long nowMs = System.currentTimeMillis();
    NormalizationResult r = normalizer.normalize(raw, nowMs);
    if (r.isOk()) out.collect(r.event());
    else ctx.output(DLQ_TAG, r.dlq());
} catch (Exception e) {
    ctx.output(DLQ_TAG, DlqRecord.internal(raw, e));
}
ledger.addInput(runId, 1);

// assignTimestampsAndWatermarks（示意）
WatermarkStrategy.<NormalizedEvent>forBoundedOutOfOrderness(Duration.ofMillis(outOfOrderMs))
    .withTimestampAssigner((e, ts) -> e.occurredAtEpochMs)
    .withIdleness(Duration.ofMillis(idleMs));

// LateMarkFunction.processElement（示意；context 为 ProcessFunction.Context）
long wm = ctx.timerService().currentWatermark();
boolean late = wm != Long.MIN_VALUE && e.occurredAtEpochMs < wm;
e.setLateArrival(late);
if (late) ledger.addLate(runId, 1);
out.collect(e);
```

- 迟到边界：`occurredAt < watermark` 才算迟到；等于 watermark 不算。`forBoundedOutOfOrderness` 下 watermark = maxSeen − 30s。
- `occurredAt` 缺失/非法/超过 now+`maxFutureSkewMs`（`EVENT_TIME_FUTURE`）都是 DLQ，不会进入 watermark。
- 迟到只标记，不丢、不重排、不改 `occurred_at`；B0 不对 `late_arrival=1` 的记录做窗口补算（B1 规则自定 allowedLateness/补算策略）。
- 语义说明：B0 用非 keyed `ProcessFunction`；并行度 1 时只有一个 subtask，watermark 比较就是全局最小值；并行度 >1 时需要 keyBy 或接受 operator 级 watermark，**B0 不启用**。
- **Lead 确认（2026-12-26）：** `occurredAt` 沿用 `OffsetDateTime.now()`（事件发生/发布时间，非 `trade_date` 09:30）；它不等同交易日/业务时间，`trade_date` 为单独字段（优先 `data.tradeDate`，否则 `occurredAt` 的上海日期）。

### 4.5 幂等 JDBC sink（`StreamEventJdbcSink`）

- 结构：`RichSinkFunction<NormalizedEvent>`；`open()` 建立 JDBC 连接（`com.mysql.cj.jdbc.Driver`；`rewriteBatchedStatements=true`）；内存缓冲（50 条或 1000ms 刷一次；`close()` 时 flush）。
- 无 XA / 两阶段提交：**at-least-once + 业务键幂等**；checkpoint 恢复后重放是允许且安全的。
- 每批使用（先在缓冲内按 eventId 去重不是必须；以 DB 为准）：

```sql
INSERT INTO stream_event_record
  (event_id, event_type, source, schema_version, event_id_origin, topic, partition_no, kafka_offset,
   occurred_at, published_at, received_at, visible_at, trade_date, late_arrival, is_replay,
   subject, correlation_id, raw_payload_hash, raw_payload, data_json, ingest_run_id)
VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
ON DUPLICATE KEY UPDATE event_id = event_id;
```

- 结果归类（每条）：
  - 新插入（affected rows=1）→ `output_count++`；
  - 冲突（affected rows=0）→ 按 `event_id` 查已有 `raw_payload_hash`：相同 → `duplicate_count++`（ignored）；不同 → 写 `stream_dlq_event`（`EVENT_ID_CONFLICT`）+ `dlq_count++`；查不到行（说明是 `(topic,partition,offset)` 唯一键撞但 event_id 不同，属契约异常）→ DLQ `EVENT_ID_CONFLICT` detail 注明 `coordinate conflict`；
  - 其他 SQL 异常 → 抛出，让 Flink 重启/失败；**不吞异常、不计成功**。
- 批量 upsert 的 affected rows 判定在 MySQL Connector/J `rewriteBatchedStatements=true` 下需实测；若不可靠，退化为逐条 execute + 读 hash（B0 量小可接受），验收以行为为准。
- `visible_at` 由 JVM 生成（`LocalDateTime.now(ZoneId.of("Asia/Shanghai"))` 截到毫秒）或 DB `CURRENT_TIMESTAMP(3)`；同一批次同一时刻。

```sql
INSERT INTO stream_dlq_event (topic, partition_no, kafka_offset, event_id, reason_code, reason_detail,
                              payload_hash, raw_payload, ingest_run_id)
VALUES (?,?,?,?,?,?,?,?,?)
ON DUPLICATE KEY UPDATE last_seen_at = CURRENT_TIMESTAMP(3),
                        ingest_run_id = VALUES(ingest_run_id),
                        reason_detail = VALUES(reason_detail);
```

### 4.6 Checkpoint / 重启 / 位点提交

| 项 | 值 | 说明 |
|---|---|---|
| interval | 30s | `env.enableCheckpointing(30_000, CheckpointingMode.EXACTLY_ONCE)` |
| min-pause | 10s | `setMinPauseBetweenCheckpoints(10_000)` |
| timeout | 120s | `setCheckpointTimeout(120_000)` |
| max concurrent | 1 | `setMaxConcurrentCheckpoints(1)` |
| unaligned | false | B0 不做 |
| externalized | RETAIN_ON_CANCELLATION | 取消保留，便于排障/升级 |
| storage | `file:///flink/checkpoint` | JM/TM 共享命名卷 `/flink/checkpoint`；savepoint 卷 `/flink/savepoints` |
| restart | fixed-delay 3 次 × 10s | 尝试完仍失败 → Flink 作业 FAILED；LIVE 账本终态由 `reconcile-runs` 读 REST 回写；REPLAY 由 main 写 FAILED |
| offset 提交 | LIVE: `commit.offsets.on.checkpoint=true`；REPLAY: **false** | LIVE 提交到 `flink-b0-stream-ingest-live` 用于重启续读；REPLAY 用独立 group `flink-b0-stream-ingest-replay` 且不提交；checkpoint 里的 offset 用于 Flink 恢复 |

- 业务去重不在 state：B0 的 state 只有 source offset 与少量元数据；从 checkpoint/savepoint 恢复或从已提交 offset 重提都安全（sink 幂等）。
- 主机/JM 重启：Flink 不会自动重新提交作业。运维执行 `bigdata-ops.sh stream-up`：先查 Flink REST 是否有同名 LIVE RUNNING，有则不重复提交；没有则从已提交 offset 重提（新 attempt）。
- 作业升级：优先 `flink cancel -s <savepointDir>` → `flink run -s ...`；也可直接从 committed offsets 重提（业务结果一致，因为 sink 幂等）。具体操作写进 runbook（实现时）。

### 4.7 运行账本写入（`StreamRunLedger`）

1. 作业启动（`main`：提交前可先插 `PENDING` 行；`env.executeAsync()` 拿到 JobClient 后补 `flink_job_id` 并置 `RUNNING`）：insert `stream_job_run`：`run_id`、`job_code=STREAM_INGEST_NORMALIZE`、`job_version`、`run_mode`、`logical_run_key`（LIVE=`STREAM_INGEST_NORMALIZE:LIVE`；REPLAY=`...:REPLAY:<replayKey>`）、`attempt` = 同 logical_run_key 的 `MAX(attempt)+1`（数据库唯一键兜底；冲突→重读重试）、`status=RUNNING`、`started_at=now`、`heartbeat_at=now`、`flink_job_id`、`triggered_by`、`replay_of_run_id`（可选）。**启动位点（v1.2）**：LIVE 在提交前用 Kafka Admin `listConsumerGroupOffsets(group)` 读 group 已提交位点 → `committed_offsets`（可能为空）；解析实际起点（committed 否则 earliest）→ `input_from_offsets`；REPLAY：`committed_offsets=null`、`input_from_offsets=startOffsets`、`input_to_offsets=endOffsets`。
2. 计数：sink/parse 每次 flush 调 `ledger.addCounters(runId, input, output, duplicate, late, dlq)`（SQL 原子 `col = col + ?`）；同时 `heartbeat_at = NOW(3)`。
3. 心跳：在 `ParseValidateFunction.open()` 启一个轻量调度线程（每 15s）`UPDATE stream_job_run SET heartbeat_at=NOW(3) WHERE run_id=? AND status='RUNNING'`；`close()` 关闭。
4. checkpoint 回调：`notifyCheckpointComplete`（source/sink 之一）→ `UPDATE stream_job_run SET checkpoint_no=?, checkpoint_at=NOW(3), watermark_at=?, heartbeat_at=NOW(3) WHERE run_id=?`；`watermark_at` 取当前 watermark；为 `Long.MIN_VALUE/Long.MAX_VALUE` 时写 NULL。
5. **终态（v1.2，按 run_mode）**：
   - **REPLAY**：`bigdata-ops.sh replay` 用**前台 attached** 方式提交（`flink run` 不带 `-d`；或作业 main 内 `JobClient.getJobExecutionResult().get()` 等待），main 在 `env.execute()` 正常返回 → `SUCCESS` + `finished_at`；抛异常 → `FAILED` + `finished_at` + `error_code`（如 `FLINK_JOB_FAILED`）+ error_msg 截 1000；**捕获 `JobCancellationException` → `CANCELLED` + `finished_at`，并 rethrow（脚本退出码非 0）；FAILED 写完后同样 rethrow**。ops 脚本拿到退出码后再调一次 `reconcile-runs --run-id`，**只对仍为 RUNNING 的行生效**（已是 SUCCESS/FAILED/CANCELLED 的行不改；不会把 FAILED 改成 CANCELLED）。
   - **LIVE**（`flink run -d`）：main 在 `executeAsync` 返回后**只**更新 `flink_job_id` 并置 RUNNING，**不写 SUCCESS/FAILED**（detached 下 main 返回不代表作业成功）。终态由 `reconcile-runs`（读 Flink REST `/jobs/{jid}` 或 `/jobs/overview`）：FINISHED→`SUCCESS`、FAILED→`FAILED`(`FLINK_JOB_FAILED`，error_msg 取 REST 异常摘要)、CANCELED→`CANCELLED`，均写 `finished_at`；REST 不可达且 `heartbeat_at` 超过 120s → `FAILED`(`HEARTBEAT_TIMEOUT`)。`stream-cancel` 调 cancel 后轮询 REST 到 CANCELED 并触发 reconcile。
   - 只对 `status='RUNNING'` 的当次 run 行更新；终态不回退。
6. 只更新自己的 run 行；不覆盖旧 attempt。ledger SQL 失败必须 log.error 并尽量抛出让 Flink 失败（不得静默）。

### 4.8 依赖与 job jar 打包（实现要点）

- **JDK17 镜像**：集群镜像 `flink:1.18.0-scala_2.12-java17` 提供 Java17 运行时（`docker run --rm --entrypoint java <image> -version` 实测 17）；若 registry 无该 tag，则用 `docker/Dockerfile.flink` 固定 Temurin 17 + Flink 1.18.0 发行版（不能使用默认 JDK11 镜像，也不把模块降到 Java11——pom `java.version=17` 且 Spring Boot 3 需 17）。
- `flink-streaming-java`、`flink-clients` 在 job jar 中 **provided**（集群提供）；`flink-connector-kafka`（3.1.x-1.18）、`mysql-connector-j`、`jackson-databind`、`slf4j-api` 打入 job jar（slf4j 实现由集群提供）。
- 用 `maven-shade-plugin` 产出 **`hakira-ledger-flink/target/hakira-ledger-flink-job.jar`**（`finalName=hakira-ledger-flink-job`，`outputDirectory=${project.build.directory}`，不再用 classifier）；`artifactSet` 排除 `org.springframework.boot:*`、`org.springframework:*`、**`ch.qos.logback:*`、`org.apache.logging.log4j:*`（logback / log4j-to-slf4j）**、provided 的 Flink 依赖（更稳妥：dependency 把 `spring-boot-starter` 设 `provided`，从源头不带 logback）；`Transformers`：`ManifestResourceTransformer(mainClass=...StreamIngestJob)` + `ServicesResourceTransformer`（保留 connector 的 META-INF/services）。
- **三处路径统一**：构建产物 `hakira-ledger-flink/target/hakira-ledger-flink-job.jar` = compose 挂载 `/opt/flink/hakira-ledger-flink/target/hakira-ledger-flink-job.jar` = `stream-up` 的 `flink run ... /opt/flink/hakira-ledger-flink/target/hakira-ledger-flink-job.jar`。
- **不要**把 Spring Boot `repackage` 的 fat jar 当 Flink 用户 jar（嵌套 jar 布局 Flink 不能加载）；原启动类/Spring 依赖只影响开发期，不参与 job jar。
- 校验：`jar tf hakira-ledger-flink/target/hakira-ledger-flink-job.jar | grep -E "StreamIngestJob|mysql|kafka"`，并确认 jar 内**没有** `BOOT-INF/`、`org/springframework/boot`；`flink run` 提交时若无类 → 检查是否误打成 provided。
- 历史坑（[PHASE1-06 详细设计](../phase1/PHASE1-06-BIG-DATA-DETAILED-DESIGN.md)）：hostname 不能用下划线；`FLINK_PROPERTIES` 的冒号需 YAML 块/引号；跨节点文件用共享卷（checkpoint/savepoint）。

---

## 五、Spark 日终骨架 `DAILY_STREAM_CLOSE` 详细设计

### 5.1 入口、参数与运行形态

- 主类 `com.hakira.ledger.spark.job.DailyStreamCloseJob`；只支持 `--master local[2]` 的一次性 `spark-submit`（B0 无常驻 Spark 集群）。
- **镜像（JDK17 固定）**：`docker/Dockerfile.sparkjob` 不能用默认 `apache/spark:3.5.0`（JDK11）；以 `eclipse-temurin:17-jre-jammy` 为基、多阶段从 `apache/spark:3.5.0` 拷贝 `/opt/spark`（设 `SPARK_HOME=/opt/spark`、`JAVA_HOME`、PATH），或选用已实测为 JDK17 的 Spark 3.5.0 tag；把 `hakira-ledger-spark/target/hakira-ledger-spark-job.jar` 拷到 `/opt/spark/jars/hakira-ledger-spark-job.jar`、mysql-connector-j 到 `/opt/spark/jars/`。镜像构建后必须实测 `java -version` 为 17 与 `spark-submit --version`。compose service `spark-job`（`profiles: ["jobs"]`，不给 `container_name`）。
- 调用：`bash scripts/bigdata-ops.sh daily-close --trade-date 2026-12-28 [--as-of 2026-12-28T18:00:00] [--triggered-by ops]` → 内部执行 `docker compose --profile jobs run --rm spark-job /opt/spark/bin/spark-submit --master local[2] --class ...DailyStreamCloseJob --conf spark.ui.enabled=false --conf spark.sql.session.timeZone=Asia/Shanghai /opt/spark/jars/hakira-ledger-spark-job.jar --tradeDate ... --asOf ... --triggeredBy ...`。

| 参数 | 必填 | 默认 | 说明 |
|---|---|---|---|
| `--tradeDate` | 是 | — | `yyyy-MM-dd`；必须存在 `market_calendar` 且 `is_open=1` 才是交易日 |
| `--asOf` | 否 | 启动时刻（Asia/Shanghai，截毫秒） | 数据截至（`visible_at <= as_of`）；必须 ≥ T 00:00:00 且 ≤ 现在+60 秒（否则 AS_OF_RANGE_VALID FAIL） |
| `--triggeredBy` | 否 | `ops` | 落账本 |
| `--runMode` | 否 | `NORMAL` | `NORMAL` / `BACKFILL`；B0 手动触发默认 NORMAL |

**触发**：B0 不新增调度器。由人在 17:35 采集完成之后手工执行（或宿主 cron），要求用户/运维给出 T 与 asOf；A3（PHASE3-10）以后把同一 stage 纳入自动日跑。触发前不做额外行情依赖检查（本作业只读事件，不读日线）。

### 5.2 执行步骤（顺序固定）

1. 解析参数、校验日期格式；JDBC 连接（`com.mysql.cj.jdbc.Driver`，URL 带 `useSSL=false&serverTimezone=Asia/Shanghai`）。
2. 查 `market_calendar`（v1.2）：
   - **无该日行**（或日历缺失）→ 按步骤 3 建/取逻辑 run 与 attempt，状态 `FAILED`、`error_code=CALENDAR_MISSING`，退出码 1；**不生成快照、不写质量**（日历缺口不是“非交易日”）。
   - `is_open=0` → 建/取 run 与 attempt，状态 `SKIPPED`、`error_code=NON_TRADING_DAY`，退出码 0；**不生成快照、不写质量**。
   - `is_open=1` → 继续。
3. 取/建 `quant_pipeline_run`（`pipeline_definition_id=P3_B0_DAILY_CLOSE`、`trade_date=T`、`stage=STREAM_DAILY_CLOSE`）：
   ```sql
   -- 不存在则 INSERT：run_id=QPR-<yyyyMMdd>-STREAM_DAILY_CLOSE, status='PENDING', attempt=0
   SELECT run_id, attempt FROM quant_pipeline_run
    WHERE pipeline_definition_id=? AND trade_date=? AND stage=? FOR UPDATE;
   -- newAttempt = attempt + 1; attempt_id = QPA-<run_id 去 QPR- 前缀>-<attempt 4 位>
   INSERT INTO quant_pipeline_run_attempt(attempt_id, run_id, attempt, status, started_at, data_cutoff, triggered_by)
   VALUES (?, ?, ?, 'RUNNING', NOW(3), ?, ?);
   UPDATE quant_pipeline_run SET status='RUNNING', attempt=?, current_attempt_id=?, data_cutoff=?,
          triggered_by=?, updated_at=NOW(3) WHERE run_id=?;
   ```
4. 启动 SparkSession（`spark.sql.session.timeZone=Asia/Shanghai`）；用 JDBC 读取「T 日且 visible_at≤asOf」的 `event_id, raw_payload_hash`：
   ```sql
   SELECT event_id, raw_payload_hash FROM stream_event_record
    WHERE trade_date = ? AND visible_at <= ?
   ```
   在 Spark 里计算 rowCount 与 checksum（§5.3）。另查询 as-of 时点的 OPEN DLQ（**v1.2：不得读“当前 OPEN 状态”**）：
   ```sql
   SELECT COUNT(*) FROM stream_dlq_event
    WHERE first_seen_at >= ? AND first_seen_at < ?          -- [T 00:00, T+1 00:00)
      AND first_seen_at <= ?                              -- asOf
      AND (resolved_at IS NULL OR resolved_at > ?)        -- as-of 时点当时仍 OPEN
   ```
   `lateCount = 上述事件切片中 late_arrival=1` 的数量。
5. 查既有快照 `data_snapshot WHERE snapshot_type='STREAM_EVENT_DAILY' AND target_date=T AND as_of=asOf`。
6. 计算 5 条质量规则（§5.4），得到 overall（PASS/WARN/FAIL）。
7. 快照写/复用（v1.2）：
   - 既有快照存在、**`status=PUBLISHED`** 且 checksum 相同 → 复用其 `snapshot_id`，不插新行（attempt 记为 SUCCESS，`metrics_json.snapshotReused=true`）；
   - 既有快照存在且 `status=FAILED` → **不复用、不覆盖**（即使 checksum 相同/不同）；本次 run FAILED，`error_code=SNAPSHOT_ASOF_FAILED`；需换新 `asOf` 重建；
   - 既有快照 `status=PUBLISHED` 但 checksum 不同 → `SNAPSHOT_CHECKSUM_REPRODUCIBLE` FAIL；不改旧行；本次 run FAILED；
   - 不存在 → INSERT 新 `data_snapshot`（`status = PUBLISHED` if overall≠FAIL else `FAILED`；`quality_status=overall`；`source_refs_json={"table":"stream_event_record","tradeDate":T,"visibleAtLte":asOf}`；`run_id`=逻辑 run_id）；
8. Upsert `data_quality_result`（每条规则一行，`ON DUPLICATE KEY UPDATE`，`run_id`=逻辑 run_id，`as_of`=asOf）；
9. 写 `data_lineage`（`INSERT IGNORE`）：`SNAPSHOT←RUN`、`SNAPSHOT←STREAM_EVENT_RECORD`（source_id = `STREAM_EVENT_DAILY:<T>`）、`QUALITY←SNAPSHOT`；
10. 更新 attempt 与逻辑 run 的终态：
    - overall ≠ FAIL → `SUCCESS`；质量 FAIL → `FAILED`、`error_code=QUALITY_GATE_FAILED`；
    - `attempt.status`、`finished_at`、`output_snapshot_id`、`metrics_json`（rowCount/checksum/dlqOpen/lateCount/durationMs）；逻辑 run 同状态；
11. 退出码：SUCCESS → 0；FAILED → 1；SKIPPED → 0。

- 整体重复执行是幂等的：逻辑 run 唯一；attempt 递增；快照按 `(type,date,as_of)` 唯一；质量行按 `(dataset,date,rule,run_id)` upsert；血缘 unique。
- 任何一步 SQL/Spark 异常：捕获后把 attempt/run 置 FAILED（`error_code=SPARK_JOB_FAILED`，error_msg 截 1000），再以非 0 退出；**不得留 RUNNING 假象**。
- 错误码补充：`CALENDAR_MISSING`（日历无该日行，FAILED，非 SKIPPED）、`SNAPSHOT_ASOF_FAILED`（既有同 as_of 快照 FAILED 不复用）、`NON_TRADING_DAY`（is_open=0 → SKIPPED）。

### 5.3 checksum（确定性）

```text
rows = 按 event_id 升序排列的 (event_id, raw_payload_hash)
text = 每行 "event_id|raw_payload_hash" 以 "\n" 连接（不追加末尾换行；0 行 = 空串）
checksum = sha256(UTF-8(text)) 的 64 位小写 hex
0 行时 checksum = e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855
```

- 单测：同样输入任意顺序（先排序）→ 同 hash；改一个 hash → 变；0 行 → 空串 hash。
- 数据量在 B0 很小（每天百级），用 driver 收集 `(event_id, raw_payload_hash)` 排序后计算可接受；更大规模时可用 Spark SQL `sort_array(collect_list(concat(event_id,'|',raw_payload_hash)))` + `sha2(...,256)`（结果须与上述逐字节一致，需测试）。

### 5.4 质量规则与门槛（初版）

| rule_code | severity | checked_count | failed_count | FAIL/WARN 条件 |
|---|---|---|---|---|
| `DAILY_HAS_EVENTS` | HIGH | 1 | rowCount=0 ? 1 : 0 | rowCount = 0 → FAIL |
| `DAILY_DLQ_OPEN` | HIGH | 1 | dlqOpen>0 ? 1 : 0 | as-of 时点（`first_seen_at`∈[T,T+1) 且 `first_seen_at<=asOf` 且 `(resolved_at IS NULL OR resolved_at>asOf)`）存在 OPEN DLQ → FAIL |
| `DAILY_LATE_EVENTS` | MEDIUM | rowCount | lateCount | lateCount>0 → WARN |
| `SNAPSHOT_CHECKSUM_REPRODUCIBLE` | HIGH | 1 | 既有快照且 checksum 不同 ? 1 : 0 | 不一致 → FAIL |
| `AS_OF_RANGE_VALID` | HIGH | 1 | 越界 ? 1 : 0 | asOf < T 00:00 或 > now+60s → FAIL |

- 每条结果 `status`：severity=HIGH 且 failed → `FAIL`；severity=MEDIUM 且 failed → `WARN`；否则 `PASS`。`detail` 记实际数值（如 `tradeDate=..., rowCount=0`）。
- 汇总 overall：任一 `FAIL` → `FAIL`；否则任一 `WARN` → `WARN`；否则 `PASS`。
- overall=FAIL → `quant_pipeline_run`/attempt `FAILED`，`error_code=QUALITY_GATE_FAILED`，新快照（若本次新建）`status=FAILED`（保留证据，不是 PUBLISHED）；overall∈{PASS,WARN} → SUCCESS、快照 `PUBLISHED`。
- 校验「数据截至」的说明：快照是 as-of 的；T 日之后到达的迟到事件不在旧快照，新的 asOf 才能纳入（新快照）。
- **as-of 一致性（v1.2）**：除 `AS_OF_RANGE_VALID` 的 now 容差判定外，5 条规则只依赖 `(T, asOf)` 与 as-of 切片；`DAILY_DLQ_OPEN` 用 `first_seen_at <= asOf` 与 `resolved_at > asOf` 还原当时状态；asOf 之后新增/关闭 DLQ，重跑旧 asOf 时质量、退出码与 checksum 不变。
- 既有 `status=FAILED` 快照不复用（见 §5.2 步骤 7）；`SNAPSHOT_CHECKSUM_REPRODUCIBLE` 仅在既有 `PUBLISHED` 同 asOf 快照 checksum 不一致时 FAIL。

### 5.5 资源与边界

- `--master local[2]`、`--driver-memory 1g`（B0 小数据）；一次性容器 60–120s 内应完成。
- 只读 `stream_event_record`、`stream_dlq_event`、`market_calendar`；只写 `quant_pipeline_run*`、`data_snapshot`、`data_quality_result`、`data_lineage`。
- 未来 PHASE3-05 复用 `quant_pipeline_run` 增加 stage（如 `AUDIT_FULL`、`MARKET_QUALITY`）与 `pipeline_definition_id` 版本；B0 不预建空 stage。

---

## 六、只读 API 契约（quant 服务，经 gateway 9000）

### 6.1 通用约定

- 前缀 `/quant/bigdata`（Spring `@RequestMapping("/quant/bigdata")`，quant 服务 9045）。
- **权限**：除另有说明，每个端点先 `QuantPermission.require(roles, "QUANT_VIEW")`（`X-User-Roles` 来自网关 JWT）；缺权限抛既有 `BizException(BIZ_ERROR, "无权限: 需要权限 QUANT_VIEW（请重新登录以刷新权限）")` → `resultCode=1, errorCode=1000`。B0 **无写接口**。
- 响应封装 `Result<T>`：`{ "resultCode": 0, "errorCode": null, "errorInfo": null, "data": ... }`。
- 列表 `limit`：默认 20，范围 1–100（超出夹取或 1000；实现固定一种并写测试）。B0 列表只做 `ORDER BY ... DESC LIMIT ?`，`data = {items, limit, total}`；**不分页假数据**。
- 不存在：`resultCode=1,errorCode=1000,errorInfo="...不存在: <id>"`。参数日期格式错 → 1000。
- 所有返回带时间的对象：时间字符串 `yyyy-MM-dd HH:mm:ss.SSS`（Asia/Shanghai）或 ISO 8601 带偏移；同一 API 内统一（实现选 ISO-8601 带 `+08:00`）。`asOf` 字段无值时为 `null`。

### 6.2 端点清单

| 方法 + 路径 | 查询参数 | 说明 / data 形状 |
|---|---|---|
| `GET /quant/bigdata/stream/jobs` | — | 每个 job_code 的最新 attempt：`[{jobCode, runId, jobVersion, runMode, attempt, status, stale, flinkJobId, checkpointNo, checkpointAt, watermarkAt, heartbeatAt, startedAt, finishedAt, inputCount, outputCount, duplicateCount, lateCount, dlqCount}]` |
| `GET /quant/bigdata/stream/runs` | `jobCode?`, `status?`, `limit?` | `{items:[与上同类但为历史 attempt], limit, total}`，按 `started_at desc, attempt desc` |
| `GET /quant/bigdata/stream/runs/{runId}` | — | attempt 详情 + `inputFromOffsets, inputToOffsets, committedOffsets, errorCode, errorMsg, replayOfRunId, triggeredBy, metrics` |
| `GET /quant/bigdata/stream/events/{eventId}` | — | canonical 事件 + `lineage[]`（`data` 为 json 对象；`rawPayload` 原文可选返回）；不存在 1000 |
| `GET /quant/bigdata/stream/dlq` | `status?=OPEN|RESOLVED`, `limit?` | `{items:[{dlqId, topic, partitionNo, kafkaOffset, eventId, reasonCode, reasonDetail, status, firstSeenAt, lastSeenAt, resolvedAt, resolvedBy, resolveReason, ingestRunId}], limit, total}` |
| `GET /quant/bigdata/snapshots` | `type?`, `tradeDate?`, `limit?` | `{items:[快照摘要], limit, total}` |
| `GET /quant/bigdata/snapshots/{snapshotId}` | — | 快照详情：`snapshotId, snapshotType, targetDate, asOf, rowCount, checksum, qualityStatus, status, runId, sourceRefsJson, createdBy, createdAt, lineage[]` |
| `GET /quant/bigdata/quality` | `dataset?`, `targetDate?`, `limit?` | `{items:[{resultId, scope, dataset, targetDate, ruleCode, severity, status, checkedCount, failedCount, detail, runId, asOf}], limit, total}` |
| `GET /quant/bigdata/pipeline-runs` | `pipelineDefinitionId?`, `tradeDate?`, `limit?` | `{items:[{runId, pipelineDefinitionId, tradeDate, stage, status, attempt, runMode, dataCutoff, triggeredBy, updatedAt}], limit, total}` |
| `GET /quant/bigdata/pipeline-runs/{runId}` | — | 逻辑 run + `attempts:[{attemptId, attempt, status, startedAt, finishedAt, dataCutoff, outputSnapshotId, metrics, errorCode, errorMsg}]` |

### 6.3 关键响应示例

`GET /quant/bigdata/stream/jobs`（节选）：
```json
{ "resultCode": 0, "data": [
  { "jobCode": "STREAM_INGEST_NORMALIZE", "runId": "SJR-20261226-143102-a1", "jobVersion": "phase3-02-v1.0.0",
    "runMode": "LIVE", "attempt": 2, "status": "RUNNING", "stale": false,
    "checkpointNo": 128, "checkpointAt": "2026-12-26T15:10:00.000+08:00",
    "watermarkAt": "2026-12-26T15:09:36.100+08:00",
    "heartbeatAt": "2026-12-26T15:10:12.300+08:00",
    "inputCount": 5201, "outputCount": 5188, "duplicateCount": 11, "lateCount": 2, "dlqCount": 2 }
] }
```

`GET /quant/bigdata/stream/events/{eventId}`（节选）：
```json
{ "resultCode": 0, "data": {
  "eventId": "TEST-20261226-0001", "eventType": "ORDER_FILLED", "source": "trade-service",
  "schemaVersion": "1.0", "eventIdOrigin": "ENVELOPE",
  "topic": "trade-events", "partitionNo": 0, "kafkaOffset": 120,
  "occurredAt": "2026-12-26T14:31:02.123+08:00", "receivedAt": "2026-12-26T14:31:02.510+08:00",
  "visibleAt": "2026-12-26T14:31:03.002+08:00", "tradeDate": "2026-12-26",
  "lateArrival": false, "isReplay": false, "payloadHash": "…64 hex…", "ingestRunId": "SJR-…",
  "data": { "fillId": "FILL-…", "orderId": "ORD-…", "accountId": "SIM-001", "code": "600036" },
  "lineage": []
} }
```

`GET /quant/bigdata/pipeline-runs/{runId}`（节选）：
```json
{ "resultCode": 0, "data": {
  "runId": "QPR-20261228-STREAM_DAILY_CLOSE", "pipelineDefinitionId": "P3_B0_DAILY_CLOSE",
  "tradeDate": "2026-12-28", "stage": "STREAM_DAILY_CLOSE", "status": "SUCCESS", "attempt": 2,
  "runMode": "NORMAL", "dataCutoff": "2026-12-28T18:00:00.000+08:00",
  "attempts": [
    { "attemptId": "QPA-20261228-STREAM_DAILY_CLOSE-0001", "attempt": 1, "status": "FAILED", "errorCode": "QUALITY_GATE_FAILED" },
    { "attemptId": "QPA-20261228-STREAM_DAILY_CLOSE-0002", "attempt": 2, "status": "SUCCESS", "outputSnapshotId": "SNP-…" }
  ]
} }
```

### 6.4 `stale` 与查询实现注意

- `stale` = `status=="RUNNING" && heartbeatAt < now - 120s`（服务端按 `Asia/Shanghai`）；不落库。
- `GET /quant/bigdata/stream/jobs` 取每个 jobCode 的 `attempt` 最大行（窗口函数或子查询 + `idx_stream_run_job`）；B0 只有 1 个 jobCode。
- `data` 表的 JSON 列以 `Map`/`List` 返回（Jackson 解析），写接口没有。`rawPayload` 在大响应里谨慎：event 详情可返回，列表不返回。
- 空态：列表返回 `{"items": [], "limit": 20, "total": 0}`，HTTP 200 / resultCode 0；不抛 500。

---

## 七、运维脚本、Compose 与环境

### 7.1 环境变量与配置（新增）

| 变量 | 用于 | 说明 |
|---|---|---|
| `HAKIRA_DB_URL` | Flink / Spark 作业 | 沿用应用口径：`jdbc:mysql://hakira_ledger_mysql:3306/hakira_ledger_dev?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true&useSSL=false` |
| `HAKIRA_DB_USER` / `HAKIRA_DB_PASSWORD` | Flink / Spark | dev 沿用 compose 现有账号；生产用最小权限专用账号 |
| `KAFKA_BOOTSTRAP_SERVERS` | Flink | `kafka:9092` |
| `CHECKPOINT_DIR` | Flink | `file:///flink/checkpoint`（共享卷） |
| `SAVEPOINT_DIR` | Flink ops | `file:///flink/savepoints` |
| `TZ` | 全部 | `Asia/Shanghai` |

### 7.2 `scripts/bigdata-ops.sh` 子命令（拟）

脚本要求：`set -euo pipefail`；以仓库根定位；使用 `docker compose` / `docker exec`，不硬编码主机密码（环境变量可选覆盖）；所有会写账本的命令带 `--triggered-by`（默认 `$USER`）。

| 子命令 | 动作 |
|---|---|
| `init-topics` | 先等 broker 就绪（重试、失败非 0 退出）；对 **5 个 topic 一律** `--create --if-not-exists --partitions 1 --replication-factor 1 --config ...`（全新环境也可用），再 `--alter --add-config`（已存在时幂等），最后 `--describe` 必须显示 5 个 topic 与正确 retention；见 §7.3 |
| `init-volumes` | 准备/校验 Flink 卷属主：执行一次性 `flink-volume-init`（root chown 到镜像 `flink` UID/GID），打印 `id` 与 `stat`；也可由 JM/TM 的 `depends_on: service_completed_successfully` 自动完成 |
| `stream-up` | 先调 `reconcile-runs` 收口旧 LIVE 运行；再查 Flink REST（`127.0.0.1:8081/jobs/overview`）是否有 `b0-stream-ingest-normalize` RUNNING；有则打印不重复提交；否则 `docker exec hakira_ledger_flink_jobmanager flink run -d -m flink-jobmanager:8081 -c com.hakira.ledger.flink.job.StreamIngestJob /opt/flink/hakira-ledger-flink/target/hakira-ledger-flink-job.jar --mode LIVE --triggeredBy "$USER"`。提交后等待账本出现 RUNNING/flink_job_id；LIVE 终态由 `reconcile-runs` 回写（不由 main 写）。可用 `--savepoint <path>` 覆盖（升级用，B0 不自动） |
| `stream-status` | 打印 Flink 作业/checkpoint（REST）+ `GET /quant/bigdata/stream/jobs` 摘要（若无 token，则用只读 SQL） |
| `stream-cancel [--savepoint]` | 取消 `b0-stream-ingest-normalize`；`--savepoint` 时 `flink cancel -s /flink/savepoints/snap-<ts> <jobId>`；**轮询 Flink REST 到 CANCELED 后调 `reconcile-runs --run-id` 写 `CANCELLED` + `finished_at`**；打印 savepoint 路径 |
| `replay --from <json> --to <json> [--replay-key <ts>]` | **前台 attached（`flink run` 不带 `-d`，同步等待退出码）** 提交有界 REPLAY 作业（`--mode REPLAY --startOffsets --endOffsets --replayKey`）；REPLAY 强制独立 group `flink-b0-stream-ingest-replay`、`commit.offsets.on.checkpoint=false`；`--from/--to` 形如 `{"trade-events":[{"partition":0,"offset":120}]}`，to 为 exclusive；main 负责 REPLAY 终态（SUCCESS/FAILED/被取消→CANCELLED）并 rethrow 失败；结束后调 `reconcile-runs --run-id` 只兜底仍 RUNNING 的行；失败非 0 退出。并发已有 REPLAY 不阻止（幂等） |
| `daily-close --trade-date <yyyy-MM-dd> [--as-of <iso>] [--run-mode NORMAL]` | 经 `docker compose --profile jobs run --rm spark-job ... spark-submit ... DailyStreamCloseJob --tradeDate ... --asOf ...`；透传退出码 |
| `reconcile-runs [--run-id <id>] [--stale-seconds 120]` | **终态判定（v1.2）**：对 `status='RUNNING'` 的行，用 `flink_job_id` 查 Flink REST `/jobs/{jid}`：FINISHED→SUCCESS，FAILED→FAILED(`FLINK_JOB_FAILED`，error_msg REST 摘要)，CANCELED→CANCELLED，均写 `finished_at`；REST 不可达/查无此 job 且 `heartbeat_at` 早于 now−120s → FAILED(`HEARTBEAT_TIMEOUT`)；已终态行不动；无 `--run-id` 时扫全部 RUNNING。打印每个 runId 与前后状态 |
| `resolve-dlq --dlq-id <id> --reason "<原因>" [--resolved-by <user>]` | 仅 `status='OPEN'`：`UPDATE stream_dlq_event SET status='RESOLVED', resolved_at=NOW(3), resolved_by=?, resolve_reason=? WHERE dlq_id=? AND status='OPEN'`；reason 必填（空 → 非 0 退出）；不改 canonical、不自动重放。修复后用 `replay --from/--to` 按原 offset 重投**只适用于时间依赖/瞬态 DLQ**；`JSON_INVALID`/`ENVELOPE_INVALID` 等须修复生产者后新发新 offset/新 eventId（原样重放仍会 DLQ） |
| `status` | 汇总 `docker compose ps`（flink）、Flink REST 作业状态、最近 `stream_job_run` / `quant_pipeline_run`（只读 SQL） |

- `stream-up` 不做数据库 schema 初始化；DDL 走 `scripts/db-init.sh --env dev`（幂等）。
- 脚本不提供“删除事件/清空 canonical/跳过 DLQ”的危险命令；回退只回退新增设施与代码（见 §9）。
- `reconcile-runs` 是 LIVE 终态的唯一写者（除 `stream-cancel` 取消后调用它）；可由宿主 cron 每 1 分钟执行；只更新账本，不提交/取消作业。`stream-up` 前与 `stream-cancel` 后必须调用。

### 7.3 Topic 初始化命令（`init-topics` 内部）

```bash
KAFKA="docker exec hakira_ledger_kafka /opt/kafka/bin/kafka-topics.sh --bootstrap-server kafka:9092"
# 等 broker 就绪：kafka-topics.sh --list 重试成功（最多 60s），失败非 0 退出
# 5 个 topic 一律 --create --if-not-exists（全新/已有环境都适用；不删消息）
$KAFKA --create --if-not-exists --topic trade-events --partitions 1 --replication-factor 1 \
       --config retention.ms=2592000000 --config cleanup.policy=delete
$KAFKA --create --if-not-exists --topic audit-events --partitions 1 --replication-factor 1 \
       --config retention.ms=2592000000 --config cleanup.policy=delete
$KAFKA --create --if-not-exists --topic market-quote --partitions 1 --replication-factor 1 \
       --config retention.ms=604800000 --config cleanup.policy=delete
$KAFKA --create --if-not-exists --topic announcement-events --partitions 1 --replication-factor 1 \
       --config retention.ms=2592000000 --config cleanup.policy=delete
$KAFKA --create --if-not-exists --topic alert-events --partitions 1 --replication-factor 1 \
       --config retention.ms=2592000000 --config cleanup.policy=delete
# 对已存在（或刚创建）的 topic 显式固化配置：Kafka 3.7 的 kafka-topics.sh 不支持 --add-config，
# 改用 kafka-configs.sh --alter（幂等；不删除消息）
CFG="docker exec hakira_ledger_kafka /opt/kafka/bin/kafka-configs.sh --bootstrap-server kafka:9092"
for t in trade-events audit-events announcement-events alert-events; do
  $CFG --alter --entity-type topics --entity-name "$t" --add-config retention.ms=2592000000,cleanup.policy=delete
done
$CFG --alter --entity-type topics --entity-name market-quote --add-config retention.ms=604800000,cleanup.policy=delete
$KAFKA --describe   # 必须列出 5 个 topic、正确分区与 retention；否则 init-topics 非 0 退出
```

- **全新环境（v1.2）**：不能只改配置（topic 不存在会失败）——5 个 topic 先统一 `--create --if-not-exists`，再用 `kafka-configs.sh --alter` 固化。**实现注记（task-4）**：Kafka 3.7 的 `kafka-topics.sh` 已不支持 `--add-config`（实测报 `add-config is not a recognized option`），因此实现改用 `kafka-configs.sh --alter --entity-type topics --entity-name ... --add-config ...`。
- 先 `--describe` 核对当前分区数与配置；修改不删除消息。不要改 `KAFKA_AUTO_CREATE_TOPICS_ENABLE`（保留旧链路行为）。

### 7.4 Compose 变更（骨架，非最终 YAML）

```yaml
  flink-volume-init:                   # 一次性 root 初始化卷属主；不计常驻 17
    image: busybox:1.36
    user: "0:0"
    command: ["sh", "-c", "mkdir -p /flink/checkpoint /flink/savepoints && chown -R <FLINK_UID>:<FLINK_GID> /flink"]
    volumes:
      - hakira_ledger_flink_ckpt:/flink/checkpoint
      - hakira_ledger_flink_savepoints:/flink/savepoints
    restart: "no"

  flink-jobmanager:
    image: flink:1.18.0-scala_2.12-java17
    container_name: hakira_ledger_flink_jobmanager
    hostname: flink-jobmanager            # 连字符：不能用下划线
    command: jobmanager
    depends_on:
      flink-volume-init:
        condition: service_completed_successfully
    environment:
      TZ: Asia/Shanghai
      JOB_MANAGER_RPC_ADDRESS: flink-jobmanager
      KAFKA_BOOTSTRAP_SERVERS: kafka:9092
      HAKIRA_DB_URL: "jdbc:mysql://hakira_ledger_mysql:3306/hakira_ledger_dev?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true&useSSL=false"
      HAKIRA_DB_USER: root
      HAKIRA_DB_PASSWORD: root
      CHECKPOINT_DIR: file:///flink/checkpoint
      FLINK_PROPERTIES: |
        jobmanager.memory.process.size: 1024m
        state.checkpoints.dir: file:///flink/checkpoint
        state.savepoints.dir: file:///flink/savepoints
        execution.checkpointing.externalized-checkpoint-retention: RETAIN_ON_CANCELLATION
    volumes:
      - ./hakira-ledger-flink/target:/opt/flink/usrlib:ro
      - hakira_ledger_flink_ckpt:/flink/checkpoint
      - hakira_ledger_flink_savepoints:/flink/savepoints
    ports:
      - "127.0.0.1:8081:8081"
    networks: [hakira_ledger_net]
    restart: unless-stopped

  flink-taskmanager:
    image: flink:1.18.0-scala_2.12-java17
    container_name: hakira_ledger_flink_taskmanager
    hostname: flink-taskmanager
    command: taskmanager
    depends_on:
      flink-volume-init:
        condition: service_completed_successfully
      flink-jobmanager:
        condition: service_started
    environment:
      TZ: Asia/Shanghai
      KAFKA_BOOTSTRAP_SERVERS: kafka:9092
      HAKIRA_DB_URL: "jdbc:mysql://hakira_ledger_mysql:3306/hakira_ledger_dev?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true&useSSL=false"
      HAKIRA_DB_USER: root
      HAKIRA_DB_PASSWORD: root
      CHECKPOINT_DIR: file:///flink/checkpoint
      FLINK_PROPERTIES: |
        jobmanager.rpc.address: flink-jobmanager
        taskmanager.numberOfTaskSlots: 4
        taskmanager.memory.process.size: 2048m
        state.checkpoints.dir: file:///flink/checkpoint
        state.savepoints.dir: file:///flink/savepoints
    volumes:
      - hakira_ledger_flink_ckpt:/flink/checkpoint
      - hakira_ledger_flink_savepoints:/flink/savepoints
    networks: [hakira_ledger_net]
    restart: unless-stopped

  spark-job:                          # 仅 profile jobs 下的一次性容器；docker compose up -d 不启动；镜像 Dockerfile.sparkjob 固定 JDK17
    profiles: ["jobs"]
    build:
      context: .
      dockerfile: docker/Dockerfile.sparkjob
    environment:
      TZ: Asia/Shanghai
      HAKIRA_DB_URL: "jdbc:mysql://hakira_ledger_mysql:3306/hakira_ledger_dev?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true&useSSL=false"
      HAKIRA_DB_USER: root
      HAKIRA_DB_PASSWORD: root
    networks: [hakira_ledger_net]

volumes:
  hakira_ledger_flink_ckpt:
    name: hakira_ledger_flink_ckpt
  hakira_ledger_flink_savepoints:
    name: hakira_ledger_flink_savepoints
```

- 实施时以真实 compose 校验（`docker compose config -q`）与 `docker compose ps` 为准；HOSTNAME 环境变量与 `JOB_MANAGER_RPC_ADDRESS` 需在 1.18 镜像下验证（1.18 推荐 `FLINK_PROPERTIES` 里的 `jobmanager.rpc.address`；实现以镜像实际行为为准）。
- **镜像 JDK17（v1.2）**：JM/TM 必须 `flink:1.18.0-scala_2.12-java17`；`spark-job` 由 `Dockerfile.sparkjob` 固定 JDK17（不允许默认 JDK11 的 `apache/spark:3.5.0` 直接跑）。验收：`docker compose exec flink-jobmanager java -version`、`... flink-taskmanager java -version` 主版本均为 17；`docker compose --profile jobs run --rm --entrypoint java spark-job -version` 为 17；随后 `stream-up` 与一次 `replay` 冒烟不得出现 `UnsupportedClassVersionError`。
- **非 root 卷属主（v1.2）**：`<FLINK_UID>:<FLINK_GID>` 必须替换为实测值（`docker run --rm --entrypoint id flink:1.18.0-scala_2.12-java17` 输出），不得凭空写 1000；`flink-volume-init` 以 root 只做 chown（JM/TM 仍以镜像默认非 root `flink` 运行）。验收：`docker compose exec flink-taskmanager sh -c 'id && test -w /flink/checkpoint && test -w /flink/savepoints'` 成功，且 Flink REST 出现 completed checkpoint（AC-06/AC-12）。
- `file/docker-compose-bigdata.yml` 不再启动；禁止两个 compose 同时起 Flink（端口 8081 冲突）。
- 容器总数：15 → 17（`flink-jobmanager`、`flink-taskmanager`）；`flink-volume-init` 与 `spark-job` 为一次性，不计常驻。
- **实现注记（task-4，2026-12-26）**：本机 Docker Hub 不可达，无法拉取官方 `flink:1.18.0-scala_2.12-java17`；实现新增 `docker/Dockerfile.flink`（`eclipse-temurin:17-jre` 的 JDK17 叠加 `flink:1.18.0-scala_2.12`）构建本地镜像 `hakira-ledger-flink:1.18.0-java17`，已实测 `java -version`=17、stream-up 与 replay 无类版本错误。改该镜像在 compose 里 `build` + `image`。
- **宿主端口实现注记**：本机 8081 被其他进程占用，compose 实际映射 `127.0.0.1:18081:8081`；脚本/healthcheck 用 `FLINK_REST_URL`（默认 `http://127.0.0.1:18081`）访问 REST；容器内 REST 仍 8081。
- **内存实现注记**：本机 Docker VM 仅 7.7GiB，按 1024m/2048m 启动 Flink 后 Nacos 被 OOM 杀（重启循环）。实现把 JM 降为 512m（off-heap 64m、metaspace 128m、overhead min 64m）、TM 768m（metaspace 128m、overhead min 64m、framework heap/off-heap 各 64m、managed 32m、network 32–64m）、slots 2；后按 AGENTS 用 `--force-recreate --no-deps gateway auth entry stock trade workflow task` 刷新 Nacos DNS；并给 8 个 Java 应用加 `JAVA_OPTS`（-Xms64m；-Xmx320m，gateway 384m）留出内存余量（实测 Nacos 稳定、`python3 scripts/docker-healthcheck.py --since 1m` 全通过）。
- **挂载实现注记**：Flink JM 改为挂模块目录 `./hakira-ledger-flink:/opt/flink/hakira-ledger-flink:ro`（仍以 `/opt/flink/hakira-ledger-flink/target/hakira-ledger-flink-job.jar` 提交）。单文件 bind mount 在 `mvn package` 重建替换 inode 后会继续挂旧文件，导致提交时 `NoClassDefFoundError`；即使挂 `target` 目录，`mvn clean` 重建目录对象后也可能变空。改为挂模块目录 `./hakira-ledger-flink:/opt/flink/hakira-ledger-flink:ro`（对象跨 clean 不变）并从 `target/` 提交新 jar。

### 7.5 Healthcheck 扩展（`scripts/docker-healthcheck.py`，只读）

1. 容器状态新增：`hakira_ledger_flink_jobmanager`、`hakira_ledger_flink_taskmanager` 必须 running；原 15 容器检查保留。
2. Flink REST `GET http://127.0.0.1:8081/jobs/overview`：存在 `name=b0-stream-ingest-normalize` 且 `state=RUNNING`。
3. Flink checkpoint：`GET /jobs/<jid>/checkpoints` → 最近一次 completed checkpoint 的 `latest.completed` 时间在 5 分钟内（作业刚启动可给 120s 宽限）；失败则 FAIL。
4. 账本：用 admin 登录 token 调 `GET http://localhost:9000/quant/bigdata/stream/jobs`，要求有 `jobCode=STREAM_INGEST_NORMALIZE, runMode=LIVE, status=RUNNING, stale=false` 的行；HTTP/权限/空 → FAIL。
5. `/quant/bigdata/quality|snapshots` 只做 HTTP 200 探活，**不要求日终快照存在**（B0 无调度）。最近一次 `quant_pipeline_run` 若为 FAILED → 打印 FAIL 提示（是否最终返回 1 由实现定：建议 FAIL）。
6. 近 10 分钟日志 ERROR 扫描列表加入 `hakira_ledger_flink_jobmanager`、`hakira_ledger_flink_taskmanager`。
7. `scripts/ci-local.sh` 去掉 `-pl '!hakira-ledger-flink,!hakira-ledger-spark'` 的排除，构建并跑两模块单测；如依赖下载导致 CI 变慢，至少单独一步 `mvn -pl hakira-ledger-flink,hakira-ledger-spark -am test`。
8. 镜像 JDK17：`docker compose exec flink-jobmanager java -version`、`flink-taskmanager java -version` 主版本必须为 17（可另验 `spark-job` 镜像）；不是 17 → FAIL，提示“不得用默认 JDK11 镜像”。
9. 卷属主可写：`docker exec hakira_ledger_flink_taskmanager sh -c 'id && test -w /flink/checkpoint && test -w /flink/savepoints'` 返回 0，且 checkpoint 成功；否则 FAIL（用 `FLINK_UID/GID` + `flink-volume-init` 修复）。

> **实现补强（2026-12-26）**：healthcheck 将 Flink JM/TM 加入近 `--since` 日志扫描；checkpoint 新鲜度使用 `/quant/bigdata/stream/runs` 的 `checkpointAt`（≤300s OK；初始 None 用 startedAt/heartbeatAt/createdAt 120s 宽限）。`bigdata-ops.sh` 的 `--savepoint` 为可选布尔 flag；`reconcile-runs` 对 `PENDING` 超 120s 也置 FAILED(HEARTBEAT_TIMEOUT)；`--runId` 死参数已从 StreamIngestOptions 与详设移除。列表 API JSON 字段仍为字符串（接受偏差）。

---

## 八、测试设计与验收命令

### 8.1 单元测试（新增，不依赖 Docker 的优先）

| 模块 / 测试类 | 覆盖 |
|---|---|
| flink · `EventEnvelopeNormalizerTest` | trade 现行信封（无 schemaVersion）→ 1.0；带 schemaVersion 1.0；schemaVersion 2.0 → SCHEMA_UNSUPPORTED；缺 eventId/type/source/data → ENVELOPE_INVALID；坏 occurredAt → EVENT_TIME_INVALID；无 offset 的 occurredAt 按上海解释；**未来时间：nowMs 注入，occurredAt = now+60s 通过、now+60s+1ms → EVENT_TIME_FUTURE**；tradeDate 优先 data.tradeDate 否则 occurredAt 日期；legacy audit（operation + occurredAt）→ `AUDIT.<op>` / `AUD-` 派生稳定 / eventIdOrigin；非法 JSON → JSON_INVALID；非对象 → ENVELOPE_INVALID；payload 超限 → PAYLOAD_TOO_LARGE |
| flink · `LateMarkFunctionTest` | watermark 前（早于 wm）→ late=1；等于/晚于 wm → late=0；watermark 未初始化（MIN）→ late=0；late 计数累加 |
| flink · `RunLedgerTest` | logical_run_key + attempt 唯一；状态迁移；stale 判定 SQL 边界（119s/121s）；reconcile 的 REST 状态映射 FINISHED→SUCCESS / FAILED→FAILED(FLINK_JOB_FAILED) / CANCELED→CANCELLED / 查无 job 且心跳过期→HEARTBEAT_TIMEOUT；REPLAY 终态由 main 写 |
| flink · sink 归类（可用 H2 MySQL 模式或 mock JDBC + 集成脚本） | 新插入 output+1；同 id 同 hash duplicate+1 不写；同 id 不同 hash → DLQ 冲突且原行不变；DLQ upsert 同坐标不增行 |
| spark · `EventChecksumTest` | 排序后同 hash；不同顺序同 hash；0 行空串 hash；改一个 hash 变 |
| spark · `DailyQualityRulesTest` | PASS/WARN/FAIL 汇总；HIGH 失败 → FAIL；MEDIUM 失败 → WARN；SKIPPED 非交易日；**as-of DLQ：first_seen_at<=asOf 且 (resolved_at IS NULL OR resolved_at>asOf) 才计 OPEN，first_seen_at>asOf 或 resolved_at<=asOf 不计**；AS_OF 60s 边界；既有 FAILED 快照不被复用 |
| quant · `BigDataQueryServiceTest` | `limit` 夹取；`stale` 计算；不存在 → 1000；无 `QUANT_VIEW` 被拒（可用既有测试风格 Mockito） |

- Flink 运行期测试用 `flink-test-utils-junit`（`MiniClusterExtension` / `OneInputStreamOperatorTestHarness`）做 watermark/迟到/ProcessFunction；不要求 Docker。
- Spark 侧把 checksum/质量判定抽为纯 Java（不依赖 Spark 上下文）以方便单测。

### 8.2 验收步骤（命令示例；写操作仅限测试事件，业务写接口需用户另行授权）

```bash
# 0) 构建与迁移
mvn -q -Dmaven.repo.local=.m2repo -pl hakira-ledger-flink,hakira-ledger-spark -am -DskipTests package
bash scripts/db-init.sh --env dev            # 幂等跑 phase40（按现有入口）
bash scripts/db-init.sh --env dev            # 再跑一次确认幂等
bash scripts/bigdata-ops.sh init-topics
bash scripts/bigdata-ops.sh init-volumes

# 0.5) 镜像 JDK17 与卷属主（必须 17；非 root flink 可写卷）
docker compose exec flink-jobmanager java -version
docker compose exec flink-taskmanager java -version
docker compose --profile jobs run --rm --entrypoint java spark-job -version
docker compose exec flink-taskmanager sh -c 'id && test -w /flink/checkpoint && test -w /flink/savepoints'

# 1) 起流（Flink JM/TM 由 compose up -d 启动，随后）
bash scripts/bigdata-ops.sh stream-up
bash scripts/bigdata-ops.sh stream-status

# 2) 注入合成事件（TEST- 前缀；不是业务写入）
EVENT='{"eventId":"TEST-20261226-0001","type":"ORDER_FILLED","source":"acceptance-test",'
      '"occurredAt":"2026-12-26T14:31:02.123+08:00","schemaVersion":"1.0",'
      '"data":{"fillId":"TEST-FILL-1","accountId":"SIM-001","code":"600036","tradeDate":"2026-12-26"}}'
printf '%s' "$EVENT" | docker exec -i hakira_ledger_kafka /opt/kafka/bin/kafka-console-producer.sh \
  --bootstrap-server kafka:9092 --topic trade-events

# 3) 读接口（先按现有登录方式拿 $TOKEN；需 QUANT_VIEW）
curl -s -H "Authorization: Bearer $TOKEN" http://localhost:9000/quant/bigdata/stream/events/TEST-20261226-0001
curl -s -H "Authorization: Bearer $TOKEN" http://localhost:9000/quant/bigdata/stream/jobs

# 4) 同 offset 重放（前台 attached；先 --describe 找 0:120 之类的位点；结束后看 REPLAY 终态）
bash scripts/bigdata-ops.sh replay --from '{"trade-events":[{"partition":0,"offset":120}]}' \
       --to '{"trade-events":[{"partition":0,"offset":121}]}'
bash scripts/bigdata-ops.sh reconcile-runs
bash scripts/bigdata-ops.sh resolve-dlq --dlq-id 1 --reason 'TEST 坏事件已确认'

# 5) 日终快照（示例 T；需要 T 是交易日且有事件）
bash scripts/bigdata-ops.sh daily-close --trade-date 2026-12-28 --as-of 2026-12-28T18:00:00
curl -s -H "Authorization: Bearer $TOKEN" "http://localhost:9000/quant/bigdata/pipeline-runs?tradeDate=2026-12-28"

# 6) 回归门禁
python3 scripts/docker-healthcheck.py
bash scripts/ci-local.sh
bash scripts/doc-lint.sh
```

### 8.3 逐项断言（对应总体设计 AC-01~21）

| AC | 断言（在 §8.2 步骤后） |
|---|---|
| AC-01 | `SELECT COUNT(*) FROM stream_event_record WHERE event_id='TEST-20261226-0001'` = 1；`visible_at`、`trade_date` 非空；API 返回 200 且 `eventIdOrigin=ENVELOPE` |
| AC-02 | replay 前后 canonical 同 event 行数 = 1；REPLAY run `status=SUCCESS`、`finished_at` 非空且 `duplicate_count>0`；REPLAY 独立 group 未提交位点；`stream_dlq_event` 行数不变；ops 退出码 0 |
| AC-03 | 用同 eventId、不同 payload 再发：`stream_dlq_event.reason_code='EVENT_ID_CONFLICT'` 出现 1 行；canonical 原 `raw_payload_hash` 不变 |
| AC-04 | 分别发 5 条坏事件：DLQ 的 `reason_code` 分别 `JSON_INVALID`/`ENVELOPE_INVALID`/`EVENT_TIME_INVALID`/`SCHEMA_UNSUPPORTED`/**`EVENT_TIME_FUTURE`（occurredAt 超 now+60s）**；作业仍 RUNNING；ledger `dlq_count` 增加 |
| AC-05 | 发一条 `occurredAt` 早于当前 watermark 的合法事件：canonical 落库 1 行且 `late_arrival=1`；ledger `late_count` +1；`watermark_at` 写入 |
| AC-06 | 记录 checkpoint_no → 重启 TM（或 cancel + stream-up）：作业恢复 RUNNING；新 checkpoint_no > 旧；canonical 无重复；ledger attempt 符合预期（人工重提=新 attempt） |
| AC-07 | （隔离环境）让 LIVE 作业失败/取消 → `reconcile-runs` 读 Flink REST → 旧 attempt `FAILED`/`CANCELLED` 且 `finished_at` 非空；REST 不可达且心跳>120s → `FAILED(HEARTBEAT_TIMEOUT)`；重试 `stream-up` → 新 attempt，旧 attempt 行保留；API `stale` 判定 |
| AC-08 | `quant_pipeline_run` 唯一行 `status=SUCCESS, attempt=1`；attempt 1 SUCCESS；`data_snapshot` 1 行（`as_of` 一致、`status=PUBLISHED`、`row_count`/`checksum` 非空）；`data_quality_result` 5 行；`data_lineage` 有边；重跑同 as-of → attempt=2、snapshot 仍 1 行、checksum 一致（仅复用 PUBLISHED） |
| AC-09 | 记下快照 row_count/checksum；再发一条 `trade_date` 相同但 `visible_at > as_of` 的事件；旧快照不变；用新 as-of 再 daily-close → 新 snapshot_id 且 row_count +1；旧行不可变 |
| AC-10 | 用无事件交易日（或注入 1 条 OPEN DLQ）跑 daily-close：退出码非 0；`DAILY_HAS_EVENTS`/`DAILY_DLQ_OPEN` FAIL；run FAILED（`QUALITY_GATE_FAILED`）；若新建快照则 `status=FAILED` |
| AC-11 | 不带 `QUANT_VIEW` 的 token 调 `/quant/bigdata/stream/jobs` → `resultCode=1, errorCode=1000` 含“QUANT_VIEW”；带权限 → 200 |
| AC-12 | `docker compose ps` 含 17 个 running；`flink-jobmanager`/`flink-taskmanager` 与 `spark-job` 镜像 `java -version` 主版本 17；`stream-up` 与 `replay` 冒烟无 `UnsupportedClassVersionError`；`flink` 非 root `id` 且 `/flink/checkpoint` 可写、checkpoint 成功；`kafka-topics.sh --describe` 显示 5 topic 与 retention/分区（全新环境 init-topics 先通）；`python3 scripts/docker-healthcheck.py` 退出 0；旧 bigdata compose 没启动 |
| AC-13 | 用现有只读冒烟/链校验/对账接口看 PHASE2 基线不变；`trade-events` 正常路径（旧 outbox 事件）仍能记账；`AuditStreamConsumer` 仍产出旧规则 finding（若触发）；`bash scripts/ci-local.sh`、`bash scripts/doc-lint.sh` 通过 |
| AC-14 | `git diff`/审查确认：无新外部数据源，无 3 个预留 topic 的生产/消费代码，无告警规则/处置代码 |
| AC-15 | 记下旧 asOf 的 `DAILY_DLQ_OPEN` 结果/退出码/checksum；在 `first_seen_at>asOf` 新增 1 条 OPEN DLQ（T 日）→ 重跑旧 asOf 上述值不变、快照不变；新 asOf 才计入；之后 resolve（`resolved_at>asOf`）旧 asOf 仍按当时 OPEN 计 |
| AC-16 | 成功 REPLAY：前台 attached 结束退出码 0；`stream_job_run` REPLAY 行 `SUCCESS` + `finished_at` 非空；LIVE 账本不受影响 |
| AC-17 | 失败 REPLAY：**账本已写 RUNNING 后**失败（如格式合法但越界/无效 offset/partition；或隔离环境临时停 DB）：REPLAY 行 `FAILED` + `finished_at` + `error_code/error_msg`；main 写 FAILED 后 rethrow，`bigdata-ops.sh replay` 退出码非 0；不残留 RUNNING |
| AC-18 | 取消 LIVE（`stream-cancel`）：Flink REST `CANCELED` 后账本 `CANCELLED` + `finished_at`（reconcile 仅改 RUNNING 行）；取消 REPLAY：main 捕获 `JobCancellationException` 写 `CANCELLED` 并 rethrow 非 0；无 RUNNING 残留；后续 `stream-up` 新 attempt |
| AC-19 | 既有同 as_of FAILED 快照后重跑：不复用/不覆盖 FAILED 快照；run `FAILED`（`SNAPSHOT_ASOF_FAILED`）；换新 as_of 成功 PUBLISHED |
| AC-20 | `resolve-dlq`：OPEN DLQ 带 reason → `status=RESOLVED`、`resolved_at/by/reason` 落库；缺 reason 非 0 退出；不自动重放。**时间依赖/瞬态 DLQ（如 `EVENT_TIME_FUTURE`）** 修好后按原 offset `replay` 可成功入库且 DLQ 保持 RESOLVED；`JSON_INVALID`/`ENVELOPE_INVALID` 原样重放仍 DLQ，须修复生产者后新发新 offset/新 eventId |
| AC-21 | `market_calendar` 无 T 行 → run `FAILED`（`CALENDAR_MISSING`），非 SKIPPED；`is_open=0` → `SKIPPED`（`NON_TRADING_DAY`）；两者均不生成快照/不写质量 |

---

## 九、实施顺序、回退与风险

### 9.1 实施顺序（建议，每个小步可验证）

1. **DDL**：`file/phase40_data_stream_platform.sql` + 登记 `db-init.sh`；在 dev 复跑两次验证幂等；确认 8 张表。
2. **契约纯函数**：`EventEnvelopeNormalizer` + 单测；同时改 entry `AuditEventPublisher`（追加字段、保留扁平）与 trade 信封 `schemaVersion`（确认旧消费者不受影响）。
3. **Flink LIVE 链路**：Kafka source → ParseValidate（DLQ side output）→ watermark → LateMark → 幂等 sink → DLQ sink → `stream_job_run`；`mvn` job jar + compose JM/TM/卷；`init-topics`、`stream-up`。
4. **Checkpoint/恢复/重放**：`replay`（有界）+ `reconcile-runs`；按 §8.3 AC-01~07、AC-16~18 取证。
5. **Spark daily-close**：checksum/质量/快照/血缘/账本；Dockerfile.sparkjob + compose profile；按 AC-08~10、AC-15、AC-19~21 取证。
6. **quant 只读接口**：`BigDataController` + service + mapper；`QUANT_VIEW`；按 AC-11 取证。
7. **门禁与文档**：healthcheck、ci-local、test report（Lead）、API-DOCUMENT/INDEX/ROADMAP/ARCHITECTURE/AGENTS 容器数（Lead）；AC-12~14。

### 9.2 回退

- 代码/设施：`docker compose stop flink-jobmanager flink-taskmanager` 并回退 compose 配置；旧 15 容器路径不受影响（Kafka topic 的 retention 修改是运维配置，可改回）。
- 数据：新增 8 张独立表；回退阶段可保留数据（留证）或手动 drop 新表，**绝不动旧表**；迁移脚本幂等，重跑安全。
- 入口/量化：`/quant/bigdata/**` 为新增只读接口，回退即移除 controller/mapper；不改旧 API。
- 事件契约：`schemaVersion`/信封字段是追加；回退生产侧字段不影响旧消费者（旧字段保留）。

### 9.3 风险与边界提醒（与总体设计 §10.3 一致）

- **范围**：3 周内不做任何 B1 规则/前端/调度；按 §9.1 推进，垂直链路 + 账本优先，保证 AC-01~21 可验收。
- **eventId（已确认）**：entry 改 `AuditEventPublisher` 追加拿可空 eventId + 信封；历史/无 eventId 仍 `DERIVED_OFFSET`，跨 offset 重复发布不能去重（已知限制），B1 不得依赖其做高优告警去重。
- **打包/运行坑**：**镜像必须 JDK17**（Flink `flink:1.18.0-scala_2.12-java17`；Spark `Dockerfile.sparkjob` 固定 Temurin17；不降 Java11）；Spring Boot fat jar 不能当 Flink 用户 jar；Flink 依赖 `provided`；shade 排除 Spring Boot starter；MySQL driver 进 job jar / Spark 镜像；job jar 路径三处一致；下划线 hostname 与 `FLINK_PROPERTIES` 冒号按 [PHASE1-06 详细设计](../phase1/PHASE1-06-BIG-DATA-DETAILED-DESIGN.md) 的教训处理。
- **账本终态（v1.2）**：LIVE 用 `flink run -d`，main 不写 SUCCESS；`reconcile-runs`/`stream-cancel` 读 Flink REST 回写终态；REPLAY 前台 attached，main 写 SUCCESS/FAILED + finished_at。
- **as-of 与 DLQ（v1.2）**：`DAILY_DLQ_OPEN` 用 `first_seen_at <= asOf` 且 `resolved_at > asOf`；`resolve-dlq --reason` 关闭；未来 occurredAt > now+60s → DLQ；AS_OF 容差 60s；日历缺行 FAILED。
- **卷属主（v1.2）**：Flink 非 root 运行；`flink-volume-init` chown 到镜像 flink UID/GID；`test -w` + checkpoint 成功为验收。
- **T4 写范围（已确认）**：Lead 2026-12-26 同意扩展 T4：quant（只读 API）、entry（信封/可空 eventId）、trade（schemaVersion）、API-DOCUMENT（仅 B0）；原风险关闭。
- **时间/时区**：全链路 Asia/Shanghai；Spark session tz 必须设置；不用 `now()` 推导 `tradeDate`。
- **无 HA**：单 broker / 单 JM / 手动 stream-up；不做 Flink 自动重提交；B0 接受。
- **重放保留**：30 天；audit 无 outbox，超期不可重放（Lead 2026-12-26 已接受，不阻塞 B0）。
- **契约预留**：`market-quote`/`announcement-events`/`alert-events` 只建 topic；B1/B2 设计若调整 data 字段，须保持 §3.1 信封。

---

## 十、决定记录（Lead 2026-12-26 已确认 8 项；与总体设计 §十二 相同）

1. **T4 写范围（同意扩展）**：`hakira-ledger-quant`（只读 API）、`hakira-ledger-entry`（`AuditEventPublisher` 补信封/eventId，向后兼容）、`hakira-ledger-trade`（`schemaVersion`）、`docs/design/API-DOCUMENT.md`（仅 B0）。
2. **API 归属（同意）**：`/quant/bigdata/**` 放 quant 服务且只读（`QUANT_VIEW`）；B0 不做 HTTP 写/重放，重放与启停走 `scripts/bigdata-ops.sh` 并记账本。
3. **Kafka 配置（同意）**：`trade-events`/`audit-events` 显式 30 天；新建 `market-quote`(7d)、`announcement-events`(30d)、`alert-events`(30d) 三个预留 topic（1 分区/1 副本/delete）；B0 只建、不生产不消费。
4. **Spark 形态（同意）**：B0 用一次性 `local[2]` 容器（不常驻 Master/Worker）；旧 `file/docker-compose-bigdata.yml` **标为历史、不删除**，顶部注明被替代（Lead 处理该文件）。
5. **容器数（同意）**：根 compose 15 → 17（+ Flink JM/TM）；`AGENTS.md`/healthcheck/测试报告由 Lead 同步。
6. **audit-events 的 eventId（同意）**：增补 `eventId`（可空）+ 信封，保留旧扁平字段；legacy audit 仍按 `topic|partition|offset` 派生稳定 eventId，重复发布该兜底无跨 offset 去重（已知限制）。
7. **交易日/事件时间（同意）**：`occurredAt` 沿用 `OffsetDateTime.now()`（事件发生/发布时间，非 `trade_date` 09:30）；文档明确它不等同交易日/业务时间，`trade_date` 是单独字段（`data.tradeDate` 优先，否则 occurredAt 的上海日期）。
8. **保留期（接受）**：30 天（trade/audit/announcement/alert）与 7 天（market-quote）；audit 无 outbox 的重放窗口限制记入风险，不阻塞 B0。

**遗留（不阻塞 B0）：** Flink connector offset bounded 读的实现写法在 task-4 联调验证（§4.3）；预留 topic 的 `data` 字段草案可在 PHASE3-03/04 设计细化但不得改 §3.1 信封；超出保留窗口的 audit 重放与重复发布去重按决定 6/8 接受，需要时另立设计（如审计 outbox）。

> **v1.2 评审修订：** b0-reviewer 的 B1–B3 阻塞与 9 项非阻塞已全部落实（详见 §四~§八、§十一 变更记录）。

---

## 十一、变更记录

| 版本 | 日期 | 变更 |
|---|---|---|
| v1.0 | 2026-12-26 | 首版：PHASE3-02 B0 详细设计（8 张表 DDL、信封规范化与 legacy audit 映射、Flink 作业拓扑/迟到/幂等 sink/checkpoint/账本、Spark 日终快照/质量/血缘/账本、`/quant/bigdata/**` 只读 API、`bigdata-ops.sh`、compose 与 healthcheck、单测与 AC-01~14 验收断言、实施顺序/回退/风险、开放问题） |
| v1.1 | 2026-12-26 | 按 Lead 2026-12-26 确认的 8 项决定收口：§1.1 写范围与旧 bigdata compose 改“标历史不删除”；§3.4/§3.5 audit eventId 可空+信封（legacy offset 派生、已知限制）；§4.4 明确 occurredAt 语义；§9.3 T4 风险关闭、保留期已接受；§十 开放问题改为决定记录 |
| v1.2 | 2026-12-26 | 按 b0-reviewer 评审修订：**B1** 镜像 JDK17（Flink `1.18.0-scala_2.12-java17`；Spark `Dockerfile.sparkjob` 固定 Temurin17/实测 JDK17 tag，不降 Java11）+ `java -version`/stream-up/replay 冒烟；**B2** `DAILY_DLQ_OPEN` 加 `first_seen_at<=asOf` 与 `resolved_at>asOf`、`stream_dlq_event.resolved_at/by/reason`、AS_OF 容差 60s、AC-15；**B3** 账本终态按 run_mode：REPLAY 前台 attached、main 写 SUCCESS/FAILED+finished_at；LIVE `-d` 仅 RUNNING，`reconcile-runs`/`stream-cancel` 读 Flink REST 回写（含 FAILED/CANCELLED）+ AC-16~18；**非阻塞**：快照仅复用 PUBLISHED（FAILED→SNAPSHOT_ASOF_FAILED）、`committed_offsets` 落库、REPLAY 独立 group 不提交、job jar 路径三处统一（`hakira-ledger-flink-job.jar`/`hakira-ledger-spark-job.jar`）且 shade 排除 Spring Boot、init-topics 全新环境 `--create --if-not-exists`、日历缺行 FAILED（`CALENDAR_MISSING`）、`resolve-dlq`、未来 occurredAt（>now+60s）→ DLQ `EVENT_TIME_FUTURE`、Flink 非 root 卷 `flink-volume-init` chown/实测、`committed_offsets` API 字段、AC-19~21 |
| v1.3 | 2026-12-26 | 按 Lead 4 条澄清：REPLAY 取消由 main 捕获 `JobCancellationException` 写 CANCELLED 并 rethrow（reconcile 仅更新 RUNNING 行、不把 FAILED 改 CANCELLED）；AC-17 失败 REPLAY 须在账本 RUNNING 后失败（合法格式但无效/越界 offset），main 写 FAILED 后 rethrow、脚本非 0；AC-20 原 offset replay 只适用于时间依赖/瞬态 DLQ，`JSON_INVALID`/`ENVELOPE_INVALID` 须修复后新发新 offset；shade 追加排除 logback/log4j-to-slf4j（或 starter provided），§4.4 normalize 伪代码显式传 nowMs |
| v1.4 | 2026-12-26 | 实现补验：Spark compose 镜像/JDK17/daily-close 已实测；B0 tests 去重 79（flink45/spark12/quant22）；healthcheck 补 Flink 日志扫描与 checkpoint 新鲜度；reconcile 加 PENDING 超时；移除 --runId 死参数；记录非 root、列表 JSON 等实现偏差 |
