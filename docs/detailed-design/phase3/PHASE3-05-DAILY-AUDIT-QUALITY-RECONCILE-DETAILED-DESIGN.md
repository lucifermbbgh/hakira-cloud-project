# PHASE3-05 日终规模化底座（B3-lite）— 详细设计

> **文档 ID：** DOC-PHASE3-05-DETAILED-DESIGN
> **版本：** v1.1 · 2026-12-27
> **阶段：** PHASE3-05 · 日终规模化底座（三期 B3-lite）
> **状态：** ✅ 设计评审通过（v1.1；待实现/验收）
> **维护人：** hakira
> **上游：** [PHASE3-05 设计](../../design/phase3/PHASE3-05-DAILY-AUDIT-QUALITY-RECONCILE-DESIGN.md)
> **关联：** [PHASE3-02 详细设计](PHASE3-02-DATA-STREAM-BATCH-PLATFORM-DETAILED-DESIGN.md) · [PHASE3-03 详细设计](PHASE3-03-REALTIME-LEDGER-RISK-TRADE-REVIEW-DETAILED-DESIGN.md) · [PHASE3-04 详细设计](PHASE3-04-WATCHLIST-MARKET-ANNOUNCEMENT-DETAILED-DESIGN.md) · [API-DOCUMENT](../../design/API-DOCUMENT.md) · [ARCHITECTURE](../../design/ARCHITECTURE.md) · [ROADMAP](../../requirements/ROADMAP.md) · [INDEX](../../INDEX.md)
>
> 本文给出 PHASE3-05（B3-lite）的可实现级设计：数据模型 DDL、账本/锁/孤儿收口、全量审计 8 条规则、行情质量与日终快照、三规则流批对账、只读 API、运维/健康检查、测试与 AC 证据。目标/非目标/边界以总体设计为准。**本轮不实现代码；DDL/类名/路径/脚本名均为实现建议，实际命名以实现评审为准。**
>
> **评审修订（v1.1，2026-12-27）：** 按 Lead 独立评审 REQUEST_CHANGES（3 阻断）：① 快照 checksum 升 `MARKET_QUOTE_DAILY_CHECKSUM_V2`（覆盖 scope/missing/selected/口径版本），复用前核对 `sourceRefs.scopeCodes`/`missingCodes`/`selectionRule`/版本；同 asOf 关注域变化返回 `FAILED SNAPSHOT_SCOPE_CHANGED`、不复用旧快照，要求新 asOf；补充增/删关注 code 的 AC-08/09/10。② 对账解释事件过滤 `canonical.is_replay=0`、`alert_eval_skip.is_replay=0`，纯 replay 给独立 `REPLAY_ONLY_EVENT`，不冒充 LIVE 触发；AC-12 补 replay 夹具。③ `subject_id` 一律裸值（fillId/accountId/voucherNo/`(NULL)`/`GLOBAL`），`subject_type` 独立列，DDL/规则/API/AC 明确断言。非阻断：CASH fallback 风险、API `scopeCapturedAt`、质量展示语义固定、scope 变化 AC。

---

## 一、实现范围、文件清单与不变量

### 1.1 变更清单（计划）

| 文件 / 模块 | 变更 | 说明 |
|---|---|---|
| `file/phase43_daily_audit_quality_reconcile.sql` | 新增 | 4 张新表（§2）：`daily_audit_finding`、`market_daily_snapshot_item`、`stream_batch_reconcile_summary`、`stream_batch_reconcile_diff`；`CREATE TABLE IF NOT EXISTS`；无 ALTER/无种子；登记 `scripts/db-init.sh`（phase42 后）与 `docs/conventions/目录约定.md`（Lead） |
| `hakira-ledger-spark/src/main/java/com/hakira/ledger/spark/job/DailyFullAuditJob.java` | 新增 | 全量审计 one-shot 作业（main 类）；输入 `--tradeDate/--triggeredBy` |
| `.../spark/job/DailyMarketQualityJob.java` | 新增 | 行情质量+日终快照 one-shot 作业；输入 `--tradeDate/--asOf/--triggeredBy` |
| `.../spark/job/DailyReconcileJob.java` | 新增 | 流批对账 one-shot 作业；输入 `--tradeDate/--triggeredBy/--strict`（`--strict` 只控制退出码） |
| `.../spark/b3/B3RunLedger.java`、`B3Lock.java`、`B3CalendarGuard.java`、`B3Json.java`、`B3Time.java` | 新增 | 新 attempt/孤儿收口/命名锁/日历守卫/时间/JSON helper；不改 B0 `DailyStreamCloseJob` 与其私有 helper |
| `.../spark/b3/FullAuditCatalog.java`、`FullAuditQueries.java` | 新增 | 8 条规则目录（版本/级别/分流/主体）与只读 SQL；含 `CASH_MISMATCH@2.0` 口径 |
| `.../spark/b3/MarketQualityRules.java`、`MarketDailySelector.java` | 新增 | 7 条质量规则纯函数/评估；关注域、切片、选择、checksum |
| `.../spark/b3/ReconcileQueries.java`、`ReconcileClassifier.java` | 新增 | 对账两侧集合读取、版本校验、原因分类（纯函数可单测） |
| `hakira-ledger-spark/src/test/java/com/hakira/ledger/spark/b3/**` | 新增 | 单测（§9.1）；不依赖 Docker 优先；可复用 B0 `EventChecksumTest` 风格 |
| `hakira-ledger-quant/src/main/java/com/hakira/ledger/quant/b3/controller/B3DailyController.java`、`service/B3DailyQueryService.java`、`mapper/B3DailyQueryMapper.java`、`dto/**` | 新增 | 5 个只读端点（§7）；新包不改 B0 `BigDataController` 行为；`@RequestMapping("/quant/bigdata/b3")` |
| `hakira-ledger-quant/src/test/java/com/hakira/ledger/quant/b3/**` | 新增 | 服务/控制器字段、权限、空态、分页/过滤单测 |
| `scripts/b3-ops.sh`、`scripts/b3_ops.py` | 新增 | CLI：audit-full / market-quality / reconcile / daily / status / cutover-status（§8）；默认 `triggered_by=$USER` |
| `scripts/db-init.sh` | 修改（小） | phase42 后追加 `run_sql phase43_daily_audit_quality_reconcile.sql` |
| `scripts/docker-healthcheck.py` | 修改 | 追加 B3 API/账本/孤儿/锁只读检查（§8.4）；不改既有检查 |
| `scripts/ci-local.sh` | 修改（小） | `py_compile b3_ops.py`；Spark 新测试已随 `-pl hakira-ledger-spark test` 自动纳入 |
| `docs/design/API-DOCUMENT.md`、`docs/INDEX.md`、`docs/requirements/ROADMAP.md`、`docs/design/ARCHITECTURE.md`、`docs/conventions/目录约定.md`、测试报告 | Lead / 实现后 | 本轮不改；API 文档补 5 个端点；测试报告待实现后写 |
| `docker-compose.yml`、`frontend/`、B0/B1/B2 作业与表、旧审计调度配置 | **不改** | 复用既有 `spark-job` profile；不新增容器/卷/服务/权限；不写 `frontend/` |

### 1.2 写范围与非范围

- 写范围：本表列出的 Spark/quant 新增包、`file/phase43_*.sql`、`scripts/b3-ops.sh` + `b3_ops.py`、`scripts/db-init.sh`、`scripts/docker-healthcheck.py`、`scripts/ci-local.sh`；实现阶段的 docs（Lead）另计。
- 不写：`hakira-ledger-trade`、`hakira-ledger-entry`、`hakira-ledger-stock`、`hakira-ledger-task`、`hakira-ledger-auth`、`hakira-ledger-gateway`；不改 B0/B1/B2 既有 Java/作业/表/迁移/脚本（B0/B1/B2 只读引用其代码约定）；不写旧表任一行业务数据。
- 运行时只修改 §1.3 允许的共享表/新表与非终态账本字段；不运行任何交易/凭证/冲销/审核/作废等业务写接口。

### 1.3 不变量（实现时不可违反）

1. **业务只读**：`journal_entry(_line/_line_aux)`、`trade_*`、`market_*`（除新快照明细）、`audit_rule/finding/run`、`realtime_alert*`、`stream_event_record/dlq/job_run`、`alert_rule`、`market_quote_snapshot`、`market_watch_item`、`market_data_source_state`、`market_calendar` 只读；禁止 INSERT/UPDATE/DELETE。
2. **只写白名单**：`quant_pipeline_run`、`quant_pipeline_run_attempt`、`daily_audit_finding`、`data_quality_result`（仅 `dataset=MARKET_QUOTE_DAILY`）、`data_snapshot`（仅 `snapshot_type=MARKET_QUOTE_DAILY`）、`market_daily_snapshot_item`、`data_lineage`、`stream_batch_reconcile_summary`、`stream_batch_reconcile_diff`。
3. **不改历史**：旧业务/旧审计/旧告警/旧事件/既有 `data_snapshot` 与既有 `data_quality_result` 不 UPDATE/DELETE；本流程旧 attempt 的 `metrics_json` 与 findings/diffs 不改；唯一允许的状态更正是流程内 RUNNING→终态与旧孤儿 RUNNING→`FAILED ORPHANED_ATTEMPT`。
4. **审计固定 8 条、5+3**：`AUDIT_FULL` 永远覆盖 8 条目录；3 条 B1 重叠规则 `RECONCILE_ONLY`，5 条 `DAILY_ANOMALY`；不读 `audit_rule.enabled` 做目录裁剪；`CASH_MISMATCH` 用 `2.0` 账户口径；`COST_MISMATCH` 保持全局 1.0 谓词。
5. **不新开告警/处置**：B3 不写 `realtime_alert`/`alert_occurrence`/`alert_disposition`/`alert_suppression`/`alert_event_outbox`/`alert_eval_skip`；不写旧 `audit_finding`；不通过 HTTP 写任何表；B1 规则/阈值/版本不改。
6. **不冒充全市场/收盘价**：`MARKET_QUOTE_DAILY` 永远 `coverageScope=WATCH_UNIVERSE`、`notFullMarket=true`、`isPoc` 从原快照继承；`snapshotKind=LAST_OBSERVED_QUOTE`；不得用其做结算或声称交易所收盘价。
7. **时间不混用**：审计/对账以 `observedAt` 表示当前态观测，不可被参数设成历史；行情快照以 `visible_at <= as_of` 为唯一 as-of；`trade_date` 是业务归属不用于替代 `visible_at`；`occurred_at` 不替代 `trade_date`。
8. **一切结果按 attempt 隔离**：finding/diff/summary 带 `run_id`+`attempt_id`；`UNIQUE` 仅吸收同一 attempt 的重复键；重复调用=新 attempt；旧结果不可变；API 默认最新 attempt，传 `attemptId` 才能看旧。
9. **快照不可变**：`data_snapshot` 仅新增或复用；同 `(type,T,as_of)` 必须 PUBLISHED、v2 checksum 相同且 `sourceRefs.scopeCodes`/`missingCodes`/`selectionRule`/口径版本一致才复用；scope 元数据变化 → `SNAPSHOT_SCOPE_CHANGED` 且必须新 asOf，旧快照不动；元数据相同但 checksum 不同 → `MARKET_SNAPSHOT_REPRODUCIBLE` FAIL；已有 FAILED → 不复用/不覆盖；`data_snapshot.status=FAILED` 永不可被下游当可信输入。
10. **并发/恢复**：每个 B3 Spark 作业必须先在独立连接上 `GET_LOCK('hakira:b3:daily:T',0)` 且全程持有；拿不到锁退出 3、不建 attempt；持锁后才可收口同 T 的旧 RUNNING；释放锁/异常由 finally；不同 T 可以并行。
11. **失败不静默**：业务跳过必须 `SKIPPED` 并写 error_code 原因；真实失败 attempt=FAILED 且命令非 0；数据库异常不得留下半截结果（结果+attempt 终态同一事务）；参数/锁错误不留半截账本。
12. **日历**：`T > 今天` → `TRADE_DATE_IN_FUTURE` FAILED；T 在已覆盖范围内无开市行/`is_open=0` → `NON_TRADING_DAY` SKIPPED；`T > MAX(trade_date)` → `CALENDAR_NOT_COVERED` FAILED；不得把未覆盖当日当非交易日。空关注域 → `WATCH_SCOPE_EMPTY` SKIPPED；不伪造空快照。
13. **权限**：API 仅 `QUANT_VIEW`（既有）；不新增 RBAC；无 HTTP 写/触发端点；运维写账本只限主机侧脚本，`triggered_by` 必填默认 `$USER`。
14. **最小部署**：不新增常驻容器/卷/Compose 服务/Kafka topic/Flink 作业；仍 17 容器；只复用 `spark-job` profile；不改 `frontend/`。

### 1.4 命名与公共约定

- `PIPELINE_DEFINITION_ID = P3_B3_DAILY_LITE`；stages 固定为 `AUDIT_FULL`、`MARKET_QUALITY_SNAPSHOT`、`RECONCILE_STREAM_BATCH`；`run_key = pipeline_definition_id + "|" + tradeDate + "|" + stage`。
- `run_id = QPR-<yyyyMMdd>-<stage>`、`attempt_id = QPA-<yyyyMMdd>-<stage>-<attempt 4 位>`（如 `QPA-20261228-MARKET_QUALITY_SNAPSHOT-0001`，≤48 字符）。`engineVersion = phase3-05-v1.1.0`（代码常量；构建版本可另进 metrics）；`ruleCatalogVersion = FULL_AUDIT_1.0`。
- 逻辑语义/规则/快照口径变更必须使用新的 pipelineDefinitionId/stage 版本（如 `P3_B3_DAILY_LITE_V2`），旧行不改写；不要复用旧名混不同语义。
- 复用 B0 的 `spark.sql.session.timeZone=Asia/Shanghai`、JDBC URL `useSSL=false&serverTimezone=Asia/Shanghai`、驱动 `com.mysql.cj.jdbc.Driver`、`local[2]`、one-shot `spark-submit` 形态、退出 0/1 语义；B3 只外加退出 2/3。
- 所有 Spark 作业在 driver 上用独立锁连接 + 独立短事务连接；查数用只读 SQL（Spark JDBC 读取只读表时也仅 SELECT）；所有表名/日期/SQL 占位均由代码常量与参数绑定，不拼接外部字符串。

---

## 二、数据模型（DDL）

### 2.1 总则

- 迁移 `file/phase43_daily_audit_quality_reconcile.sql`：`USE hakira_ledger;`；只 `CREATE TABLE IF NOT EXISTS`；无 `INSERT` 种子、无 `ALTER`、无外键/触发器；重复执行幂等；沿用 `ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci` 与 `datetime(3)`（Asia/Shanghai）。
- 完整列/索引如下；字段长度是实现约束；索引长度均已检查（utf8mb4）。

### 2.2 `daily_audit_finding`（全量审计命中，按 attempt 不可变）

```sql
CREATE TABLE IF NOT EXISTS daily_audit_finding (
    finding_id      bigint       NOT NULL AUTO_INCREMENT,
    run_id          varchar(48)  NOT NULL COMMENT 'quant_pipeline_run.run_id（逻辑运行）',
    attempt_id      varchar(48)  NOT NULL COMMENT 'quant_pipeline_run_attempt.attempt_id',
    trade_date      date         NOT NULL COMMENT '本次日终运行归属日 T；非历史 as-of',
    observed_at     datetime(3)  NOT NULL COMMENT '当前业务表实际观测时刻（Asia/Shanghai）',
    rule_code       varchar(64)  NOT NULL,
    rule_version    varchar(16)  NOT NULL,
    rule_name       varchar(128) NOT NULL,
    severity        varchar(8)   NOT NULL COMMENT 'CRITICAL/HIGH/MEDIUM/LOW',
    delivery_class  varchar(24)  NOT NULL COMMENT 'DAILY_ANOMALY / RECONCILE_ONLY',
    subject_type    varchar(32)  NOT NULL COMMENT '旧 rule.entity_type / B1 subject_type；单独列，不含 ID',
    subject_id      varchar(128) NOT NULL COMMENT '与旧 entity_id/B1 subject_id 同裸值：fillId/accountId/voucherNo/(NULL)/GLOBAL；禁止 TYPE: 前缀',
    entity_date     date         NULL COMMENT '有业务日时填 fill.trade_date；其余 NULL',
    detail          varchar(1000) NOT NULL COMMENT '人类可读摘要；截断到 1000',
    evidence_json   json         NOT NULL COMMENT '实际值/阈值/口径/实体引用；详设 §4.3',
    created_at      datetime(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (finding_id),
    UNIQUE KEY uk_daily_audit_finding (attempt_id, rule_code, rule_version, subject_type, subject_id),
    KEY idx_daily_audit_date_rule (trade_date, rule_code),
    KEY idx_daily_audit_run (run_id),
    KEY idx_daily_audit_subject (subject_type, subject_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE3-05 全量审计命中（每 attempt 追加，不更新/不删除）';
```

- 只插入；无 UPDATE/DELETE/删除接口；重试创建新 attempt 新行，旧行保留。`finding_id` 只作稳定行号，不替代 `(attempt_id, rule, subject)` 业务唯一键。
- `delivery_class` 由 B3 目录写死（不来自数据库开关）；`evidence_json` 不存健康态/无关敏感信息。

### 2.3 `market_daily_snapshot_item`（`MARKET_QUOTE_DAILY` 快照明细）

```sql
CREATE TABLE IF NOT EXISTS market_daily_snapshot_item (
    snapshot_id  varchar(48) NOT NULL COMMENT 'data_snapshot.snapshot_id（snapshot_type=MARKET_QUOTE_DAILY）',
    code         varchar(16) NOT NULL,
    event_id     varchar(80) NOT NULL COMMENT '入选的 market_quote_snapshot.event_id（原行不可变）',
    trade_date   date        NOT NULL,
    created_at   datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (snapshot_id, code),
    KEY idx_mkt_daily_item_date (trade_date, code),
    KEY idx_mkt_daily_item_event (event_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE3-05 行情日终快照逐 code 引用（只插不改）';
```

- 每个 `(snapshot_id, code)` 仅一行；`event_id` 必须指向已存在且 `trade_date` 一致的 `market_quote_snapshot`，写前校验；不写价格等第二份副本（查询时 join 原快照，避免漂移）。
- 缺失的 code 不造行；见 `source_refs_json.missingCodes` 与质量 detail。

### 2.4 `stream_batch_reconcile_summary`（每规则汇总）

```sql
CREATE TABLE IF NOT EXISTS stream_batch_reconcile_summary (
    summary_id        bigint      NOT NULL AUTO_INCREMENT,
    run_id            varchar(48) NOT NULL,
    attempt_id        varchar(48) NOT NULL,
    trade_date        date        NOT NULL,
    observed_at       datetime(3) NOT NULL COMMENT '比较截止（= 输入 AUDIT_FULL 的 observedAt）',
    audit_attempt_id  varchar(48) NOT NULL COMMENT '被比较的 AUDIT_FULL attempt',
    rule_code         varchar(64) NOT NULL,
    rule_version      varchar(16) NOT NULL,
    batch_count       int         NOT NULL DEFAULT 0,
    stream_count      int         NOT NULL DEFAULT 0,
    both_count        int         NOT NULL DEFAULT 0,
    batch_only_count  int         NOT NULL DEFAULT 0,
    stream_only_count int         NOT NULL DEFAULT 0,
    explained_count   int         NOT NULL DEFAULT 0,
    unexplained_count int         NOT NULL DEFAULT 0,
    overall_status    varchar(16) NOT NULL COMMENT 'CONSISTENT / EXPLAINED / NEEDS_REVIEW',
    created_at        datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (summary_id),
    UNIQUE KEY uk_sbr_summary (attempt_id, rule_code, rule_version),
    KEY idx_sbr_summary_date (trade_date, rule_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE3-05 流批对账每规则汇总（每 attempt 不可变）';
```

- 三条规则各一行；`overall_status` 仅由 `unexplained_count`/diff 数推导（无差=CONSISTENT，差且无未解释=EXPLAINED，存在未解释=NEEDS_REVIEW）。

### 2.5 `stream_batch_reconcile_diff`（逐差异）

```sql
CREATE TABLE IF NOT EXISTS stream_batch_reconcile_diff (
    diff_id       bigint       NOT NULL AUTO_INCREMENT,
    run_id        varchar(48)  NOT NULL,
    attempt_id    varchar(48)  NOT NULL,
    trade_date    date         NOT NULL,
    observed_at   datetime(3)  NOT NULL COMMENT '比较截止（= 输入 AUDIT_FULL 的 observedAt）',
    rule_code     varchar(64)  NOT NULL,
    rule_version  varchar(16)  NOT NULL,
    subject_type  varchar(32)  NOT NULL,
    subject_id    varchar(128) NOT NULL,
    diff_type     varchar(16)  NOT NULL COMMENT 'BATCH_ONLY / STREAM_ONLY',
    reason_code   varchar(64)  NOT NULL COMMENT '见 §6.3 的固定枚举',
    explained     tinyint      NOT NULL DEFAULT 0 COMMENT '1=有确定性证据解释；0=UNEXPLAINED 需人工查证',
    explanation   varchar(1000) NULL COMMENT '人类可读原因（脱敏，无凭据）',
    evidence_json json         NULL COMMENT '判定所需事实（事件/观测/liveStart/grace 等）',
    created_at    datetime(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (diff_id),
    UNIQUE KEY uk_sbr_diff (attempt_id, rule_code, rule_version, subject_type, subject_id),
    KEY idx_sbr_diff_date (trade_date, rule_code),
    KEY idx_sbr_diff_explained (attempt_id, explained)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE3-05 流批对账差异（每 attempt 不可变）';
```

- 一个 subject 只可能在一侧，所以唯一键不含 `diff_type`；重算进新 attempt 而非覆盖。

### 2.6 复用的 B0 共享对象（B3 写入口径）

| 对象 | B3 写什么 | 规则 |
|---|---|---|
| `quant_pipeline_run` | 三 stage 各一条逻辑 run；`status/attempt/current_attempt_id/run_mode/data_cutoff/triggered_by/updated_at` | 初始 PENDING 或直接建首 attempt；`attempt` 为最新序号；`run_mode` v1.1 仅 `NORMAL`；逻辑 run 头允许指向最新 attempt |
| `quant_pipeline_run_attempt` | 每次尝试一条：`attempt_id/run_id/attempt/status/started_at/finished_at/data_cutoff/input_snapshot_ids/output_snapshot_id/metrics_json/error_code/error_msg/triggered_by` | 开始 `RUNNING`；终态 `SUCCESS/FAILED/SKIPPED`；`metrics_json` 固定 schema（§3.5）；旧 attempt 行除 RUNNING→ORPHANED 外不动 |
| `data_snapshot` | `snapshot_type=MARKET_QUOTE_DAILY` 一条；`target_date=T`、`as_of`、`source_refs_json`、`row_count`、`checksum`、`quality_status`、`status`、`run_id`、`created_by` | 仅 MARKET_QUALITY_SNAPSHOT 阶段；新插或复用；旧行不动；`created_by` 可记 `triggered_by` |
| `data_quality_result` | `scope=BATCH`、`dataset=MARKET_QUOTE_DAILY`、`target_date=T`、7 条 `rule_code`；`run_id`=逻辑 run；`as_of`=asOf | `INSERT ... ON DUPLICATE KEY UPDATE status, checked_count, failed_count, detail, as_of`（同 B0）；逐 attempt 规则明细另在 `metrics_json.rules[]` |
| `data_lineage` | §5.5 三条边；`job_code='DAILY_MARKET_QUALITY'`；`run_id`=逻辑 run | `INSERT IGNORE` 同 B0；不改既有边 |

`output_snapshot_id`：仅 `MARKET_QUALITY_SNAPSHOT` 写新/复用的 snapshot_id（含新建 FAILED 的证据快照）；其他 stage `NULL`。`input_snapshot_ids`：B3 不用该字段表达审计输入（审计 attempt 用 `metrics_json.auditAttemptId`，reconcile summary 也用 `audit_attempt_id`）；写 `NULL`。

**snapshot_id 生成：** `SNP-MARKET_QUOTE_DAILY-<yyyyMMdd(T)>-<asOf 的 epoch millis>`（≤48；若冲突由唯一键/复用逻辑判定）。**快照 checksum：** §5.4。

### 2.7 迁移执行、幂等与回退

- `scripts/db-init.sh` 在 `run_sql phase42_market_watch_announcement.sql` 后加 `run_sql phase43_daily_audit_quality_reconcile.sql`；执行前备份（按现有习惯），dev 连续执行两次应无错、表/索引存在、行数 0、旧表行数/checksum 不变。
- 目录登记（`docs/conventions/目录约定.md`）由 Lead 负责；本轮不改。
- 回退：不自动 DROP；停用 `b3-ops.sh` 即可停止新增；需要清理由用户确认备份后人工处理。新表可继续保留只读；旧调度 flags 回滚见 §8.5。

---

## 三、运行账本、命名锁与时间语义

### 3.1 账本身份

- 常量：`PIPELINE_DEFINITION_ID = P3_B3_DAILY_LITE`，`stages = AUDIT_FULL | MARKET_QUALITY_SNAPSHOT | RECONCILE_STREAM_BATCH`。
- 逻辑 run 唯一键 `(pipeline_definition_id, trade_date, stage)` 复用 B0 表结构；`quant_pipeline_run.run_key` 固定拼 `pipeline_definition_id|trade_date|stage`。
- `run_id = QPR-<yyyyMMdd>-<stage>`；`attempt_id = QPA-<yyyyMMdd>-<stage>-<attempt 4 位>`；B3 三个 stage 的 `run_id` 不同（避免 B0 单 stage 的示例命名冲突）。
- `triggered_by`：默认 `$USER`（缺失 `ops`）；`--triggered-by` 截到 64 字符；写入逻辑 run 的当前触发者与每个 attempt。`run_mode='NORMAL'`（v1.1 唯一合法值）。

### 3.2 命名锁与孤儿收口（核心伪代码）

```text
T = tradeDate；name = "hakira:b3:daily:" + T          // ≤64 字符，三个 stage 共用
lockConn.setAutoCommit(true)
SELECT GET_LOCK(name, 0)
  1  -> 获得；0/NULL -> 打印 LOCK_BUSY，退出 3（不建 attempt、不改任何行）

tx(普通连接)：
  1) SELECT run_id,status,attempt,current_attempt_id FROM quant_pipeline_run
       WHERE pipeline_definition_id=? AND trade_date=? FOR UPDATE
  2) 对全部本 pipeline+T 的旧 attempt WHERE status='RUNNING'：
       UPDATE ... SET status='FAILED', error_code='ORPHANED_ATTEMPT',
                    error_msg='previous B3 job lost lock/connection; finalized on next lock acquisition',
                    finished_at=NOW(3)
     对这些 attempt 所属的逻辑 run（若 current_attempt_id 指向它且仍 RUNNING）：status='FAILED', updated_at=NOW(3)
  3) SELECT 目标 stage 的逻辑 run FOR UPDATE；不存在则 INSERT（新 run_id、attempt=0、PENDING）
  4) newAttempt = 当前 attempt + 1；attempt_id = "QPA-"+yyyyMMdd+"-"+stage+"-"+%04d
     INSERT quant_pipeline_run_attempt(attempt_id, run_id, attempt, status='RUNNING',
            started_at=NOW(3), data_cutoff=?, triggered_by=?)
     UPDATE quant_pipeline_run SET status='RUNNING', attempt=newAttempt, current_attempt_id=attemptId,
            data_cutoff=?, triggered_by=?, run_mode='NORMAL', updated_at=NOW(3) WHERE run_id=?
COMMIT

…只读 computes + 结果事务写入 + attempt 终态（§4–§6）…
finally: SELECT IS_USED_LOCK(name)=CONNECTION_ID() 确认仍持有 → SELECT RELEASE_LOCK(name)；close
```

- **锁连接必须独立、全程存活**：不能把 `GET_LOCK` 放在短事务连接上后被池回收；不得在持锁期间关闭/换连接。驱动线程死亡/MySQL 断开连接时自动释锁。写结果前应用同一 `lockConn` 复核 `IS_USED_LOCK(name)=CONNECTION_ID()`；若已丢锁立即中止、不写结果（未终态 attempt 留待同 T 下次启动收口）。
- **孤儿收口**只在成功取得该 T 的锁后执行；此时不存在别的本 T B3 存活进程。它只改 `quant_pipeline_run_attempt` 的 `status/error_code/error_msg/finished_at` 和 run 头 `status/updated_at`，不改 metrics/查询结果。被收口的 `current_attempt_id` 等指针保留，新的 attempt 会覆盖为最新。
- **锁冲突不建 attempt**：第二个并发调用不会把正在运行的 attempt 标失败（它拿不到锁，直接退出 3）。同 T 不同 stage 也不会并发（共用锁）；不同 T 可并行。`b3-ops daily` 阶段间释放锁是已知窗口（默认顺序调用，不会同时写）。
- 若在收口事务后、计算前 `INSERT`/写结果失败：在另一短连接把当前 attempt 置 `FAILED`（`SPARK_JOB_FAILED`/具体 errorCode）写 finished_at，然后释放锁并退出 1；具体错误码见 §4–§6。若整个进程被杀、来不及写终态，则留 RUNNING，同 T 下次持锁收口。

### 3.3 结果写入事务与错误处理

- 计算阶段只读；在驱动端收集本批结果（B3-lite 数据量小，当前百级/千级；全量上限由运维窗口约束），然后在**一个事务**里写结果行 + 更新 attempt 终态/逻辑 run 终态/输出 snapshot。任何异常回滚该事务，使用新的短连接写 attempt `FAILED` + `finished_at` + `error_code`/`error_msg`（1000 字符截断），返回 1。
- 终态写入要求：`attempt.status` ∈ SUCCESS/FAILED/SKIPPED；写 `finished_at=NOW(3)`；`SUCCESS` 的 `metrics_json` 必须完整；`FAILED` 至少有 `error_code/error_msg`；`SKIPPED` 写 `error_code` 原因并可写 minimal metrics。逻辑 run 头置同样终态并更新 `updated_at`。不覆盖其他 attempt。
- `SKIPPED` 与 `FAILED` 不同：非交易日/无关注域为空集 → SKIPPED（退出 0）；日历未覆盖、超未来、质量门失败、前置缺失、规则版本不一致、SQL 异常 → FAILED（退出 1）。不得把未知/故障转成 SKIPPED。
- 所有错误码固定枚举（v1.1）：`CALENDAR_NOT_COVERED`、`TRADE_DATE_IN_FUTURE`、`NON_TRADING_DAY`、`WATCH_SCOPE_EMPTY`、`QUALITY_GATE_FAILED`、`SNAPSHOT_ASOF_FAILED`、`SNAPSHOT_SCOPE_CHANGED`、`SPARK_JOB_FAILED`、`ORPHANED_ATTEMPT`、`AUDIT_PREREQUISITE_MISSING`、`AUDIT_PREREQUISITE_NOT_SUCCESS`、`RULE_VERSION_MISMATCH`。参数/锁错误不建 attempt，用退出码 2/3。

### 3.4 时间语义（强制区分）

| 名称 | 定义 | 用在哪 | 不能用于 |
|---|---|---|---|
| `tradeDate` T | 业务归属/日终运行日（Asia/Shanghai，`yyyy-MM-dd`） | 账本、快照 target_date、findings 的日归属、对账的 T 日对象筛选 | 不代表数据可见截止，不用于 as-of 过滤 |
| `observedAt` | 全量审计拿到锁后取的当前时刻（Asia/Shanghai，ms）；对账的比较截止继承输入 AUDIT_FULL 的该值 | 审计 finding 的 observed_at、attempt.data_cutoff（审计）、对账的 cutoff | 不是历史时点；不用于行情 `visible_at` 过滤 |
| `asOf` | 行情快照的显式数据可见截止；缺省=触发时冻结 | 行情切片 `visible_at <= as_of`、快照 as_of、quality as_of、attempt.data_cutoff | 不用于审计/对账历史重建；`asOf` 可调但受 `[T00:00, now+60s]` 限制 |
| `visibleAt` | 数据首次入库时间（B0 canonical、B2 quote 已有） | 行情 as-of 切片、B1 LIVE occurrence 截止 | 不是事件时间/交易日 |
| `occurredAt` | 事件时间（可能是源时间/记账时刻） | B1 窗口/证据；不在 B3 作日期过滤 | 不替代 `trade_date`、不替代 `visible_at` |
| `reconciledAt` | 对账作业实际执行时间 | 仅 metrics 记录 | 不是比较截止；比较截止用输入 audit 的 observedAt |

- `now` 固定用 `ZoneId.of("Asia/Shanghai")`；数据库 `datetime(3)` 存本地时间；API 输出 ISO-8601 带 `+08:00`；字符串比较/参数统一 `yyyy-MM-dd HH:mm:ss.SSS`。
- **关键：对账两边的截止对齐到 audit.observedAt**：stream LIVE occurrence 只取 `visible_at <= audit.observedAt`；batch 集是 audit attempt 已固化的 findings；这样对账晚跑不会把审计之后新到的流告警算入差异。`attempt.data_cutoff` 与 summary/diff 的 `observed_at` 都写 audit.observedAt；`metrics_json.reconciledAt` 才写对账执行时间。
- **当前态限制**：`AUDIT_FULL`/`RECONCILE_STREAM_BATCH` 读业务现行表，没有行的历史版本；`observedAt` 只是观测时间标记，不是可复算快照边界。跨表读取无 serializable 保证；重跑旧 T 会反映重跑时状态；不声称历史可复算、不做时间旅行。
- 不接受 `run_mode=BACKFILL`/非 `NORMAL`（`b3-ops` 参数错退出 2）；`as_of` 只能改变 `MARKET_QUALITY_SNAPSHOT` 的可见截止，不能改审计/对账。若 `as_of` 早于 T 00:00 或晚于 now+60s：不拒绝入参，按 `MARKET_AS_OF_VALID` FAIL 落账（便于审计证据）；日期格式不合法则参数错退出 2。

### 3.5 `metrics_json` 固定摘要字段

**AUDIT_FULL**：
```json
{
  "engineVersion": "phase3-05-v1.1.0",
  "ruleCatalogVersion": "FULL_AUDIT_1.0",
  "observedAt": "2026-12-25T18:05:00.123+08:00",
  "scope": "ALL_CURRENT_DATA",
  "ruleCount": 8,
  "totalHits": 2,
  "dailyAnomalyHits": 2,
  "reconcileOnlyHits": 0,
  "rules": [
    {"ruleCode": "BIG_AMOUNT", "ruleVersion": "1.0", "deliveryClass": "RECONCILE_ONLY", "severity": "MEDIUM", "checkedCount": 193, "hitCount": 0}
  ],
  "durationMs": 1234
}
```
`rules` 必含 8 条（顺序按目录固定，便于 diff）；`checkedCount` 定义见 §4.2；`durationMs` 由作业自己测（非数据库时间）。

**MARKET_QUALITY_SNAPSHOT**：
```json
{
  "engineVersion": "phase3-05-v1.1.0",
  "asOf": "2026-12-25T18:00:00.000+08:00",
  "nowAt": "2026-12-25T18:05:00.123+08:00",
  "scopeCapturedAt": "2026-12-25T18:05:00.123+08:00",
  "scopeCount": 8,
  "sliceRowCount": 1,
  "selectedRowCount": 1,
  "missingCount": 7,
  "missingCodes": ["159915", "510300"],
  "qualityOverall": "WARN",
  "rules": [{"ruleCode": "MARKET_SCOPE_COVERAGE", "severity": "MEDIUM", "status": "WARN", "checkedCount": 8, "failedCount": 7, "detail": "missing=7, sample=[...]"}],
  "snapshotId": "SNP-MARKET_QUOTE_DAILY-20261225-1798192800000",
  "snapshotReused": false,
  "checksum": "<64 hex>",
  "durationMs": 1234
}
```
`sliceRowCount` = 关注域内且 `trade_date=T`、`visible_at<=asOf` 的行数；`rules` 必含 7 条（顺序固定）；`missingCodes` 可截到 100 个样例，完整数量见 `missingCount`/`source_refs_json`；`snapshotId` 可为 null（被 as-of 阻断/质量门失败未新插时）。

**RECONCILE_STREAM_BATCH**：
```json
{
  "engineVersion": "phase3-05-v1.1.0",
  "auditAttemptId": "QPA-20261225-AUDIT_FULL-0001",
  "auditRunId": "QPR-20261225-AUDIT_FULL",
  "cutoffAt": "2026-12-25T18:05:00.123+08:00",
  "reconciledAt": "2026-12-25T18:06:30.456+08:00",
  "firstLiveStartAt": "2026-12-26T10:00:00.000+08:00",
  "ruleVersionCheck": [{"ruleCode": "BIG_AMOUNT", "ruleVersion": "1.0", "enabledCount": 1}],
  "rules": [{"ruleCode": "BIG_AMOUNT", "ruleVersion": "1.0", "batchCount": 2, "streamCount": 2, "bothCount": 2, "batchOnlyCount": 0, "streamOnlyCount": 0, "explainedCount": 0, "unexplainedCount": 0, "overallStatus": "CONSISTENT"}],
  "diffCount": 0,
  "explainedCount": 0,
  "unexplainedCount": 0,
  "overallStatus": "CONSISTENT",
  "durationMs": 1234
}
```
`rules` 必含 3 条（顺序 `BIG_AMOUNT`、`FILL_WITHOUT_VOUCHER`、`NEGATIVE_CASH`）；`overallStatus` 取三规则汇总（见 §6.4）。

---

## 四、全量审计作业 `DailyFullAuditJob`

### 4.1 入口、输入与执行步骤

- 主类 `com.hakira.ledger.spark.job.DailyFullAuditJob`；参数 `--tradeDate yyyy-MM-dd`（必填）、`--triggeredBy`（默认 `$USER`/`ops`，≤64）。无 `--asOf`、无 `--runMode=BACKFILL`。
- 固定 `engineVersion=phase3-05-v1.1.0`、`ruleCatalogVersion=FULL_AUDIT_1.0`、`scope=ALL_CURRENT_DATA`。
- 步骤：① 解析参数/校验 date（错→退出 2，不建 attempt）；② 建独立锁连接并 `GET_LOCK`（拿不到→退出 3）；③ 捕获 `observedAt = now(Asia/Shanghai)`；④ 按 §3.2 开新 attempt（`data_cutoff=observedAt`）；⑤ 日历守卫（§4.2）；⑥ 只读计算 8 条规则；⑦ 汇总 metrics；⑧ 单事务写 findings + attempt 终态 + 逻辑 run 头；⑨ 释放锁，按结果退出 0/1。
- 日历守卫顺序：`T > today` → `FAILED TRADE_DATE_IN_FUTURE`；否则读 `market_calendar` 的 T 行/最大日期；T 有行且 `is_open=1` 继续；T 有行 `is_open=0` 或（T 无行且 T ≤ `MAX(trade_date)` 且表非空）→ `SKIPPED NON_TRADING_DAY`；无任何日历行或 T > `MAX(trade_date)` → `FAILED CALENDAR_NOT_COVERED`。SKIPPED/FAILED 只写 attempt/逻辑 run 终态（metrics 含 `reason`），不写 findings。
- 失败退出式：日历守卫失败/计算异常/写入异常 → 终态 FAILED + 退出 1；第 2 步锁失败退出 3，第 1 步参数失败退出 2。

### 4.2 规则目录（固定、无数据库开关）

`deliveryClass` 由 `FullAuditCatalog` 写死；`checkedCount` 定义在表中；`rule_name` 继承旧名称（`CASH_MISMATCH` 名称不变但版本=2.0）。

**`subject_id` 存储格式（硬约束）：** 必须与旧 `audit_finding.entity_id` / B1 `realtime_alert.subject_id` **同一裸值**——`TRADE_FILL` 用 fillId（如 `FILL-20261225-001`），`TRADE_ACCOUNT` 用 accountId（如 `SIM-001`），`TRADE_VOUCHER_LINK` 用 link 的 fillId，`JOURNAL_ENTRY` 用 voucherNo（NULL 用 `(NULL)`），`GLOBAL` 用 `GLOBAL`；`subject_type` 单独列。**禁止**在 `subject_id` 存 `TRADE_FILL:<fillId>` / `TRADE_ACCOUNT:<accountId>` 等带前缀值——否则流批按 `(subject_type, subject_id)` 的集合全不交。

| rule_code@version | 级 | deliveryClass | subjectType | checkedCount（本规则的检查对象数） | entity_date |
|---|---|---|---|---|---|
| `BIG_AMOUNT@1.0` | MEDIUM | RECONCILE_ONLY | TRADE_FILL | `trade_fill` 总行数 | `trade_fill.trade_date` |
| `FILL_WITHOUT_VOUCHER@1.0` | HIGH | RECONCILE_ONLY | TRADE_FILL | `trade_fill` 总行数 | `trade_fill.trade_date` |
| `NEGATIVE_CASH@1.0` | CRITICAL | RECONCILE_ONLY | TRADE_ACCOUNT | `trade_account` 总行数 | NULL |
| `VOUCHER_WITHOUT_FILL@1.0` | HIGH | DAILY_ANOMALY | TRADE_VOUCHER_LINK | `trade_voucher_link` 总行数 | NULL（link 无 fill；若有 fill 缺失也不猜日期） |
| `CROSS_PERIOD@1.0` | MEDIUM | DAILY_ANOMALY | TRADE_FILL | `trade_fill ⋈ trade_voucher_link ⋈ journal_entry` 的匹配行数 | `trade_fill.trade_date` |
| `DUPLICATE_VOUCHER@1.0` | HIGH | DAILY_ANOMALY | JOURNAL_ENTRY | 按 `voucher_no` 分组的组数（含 NULL 组） | NULL |
| `COST_MISMATCH@1.0` | HIGH | DAILY_ANOMALY | GLOBAL | 1（一次全局检查） | NULL |
| `CASH_MISMATCH@2.0` | HIGH | DAILY_ANOMALY | TRADE_ACCOUNT | `trade_account` 总行数 | NULL |

### 4.3 8 条规则详细定义（谓词/证据）

> 公共：所有表均只读；账簿类合计不按 `journal_entry.status` 过滤（与旧规则/现有报表一致；冲销是原 REVERSED + 反向 POSTED 都计入，净额抵消）；金额比较用 `BigDecimal/Decimal`，绝对差 `> 0.005` 才算不符；证据不填假 0/null，空就是空。

#### 4.3.1 `BIG_AMOUNT@1.0`（RECONCILE_ONLY）

```sql
SELECT fill_id, account_id, code, amount, trade_date
FROM trade_fill WHERE amount >= 1000000
```
- `subject_type=TRADE_FILL`、`subject_id=<fill_id>`（裸值）；entity_date=`trade_date`。
- evidence：`{"amount":"...","threshold":"1000000","accountId":"...","code":"...","tradeDate":"..."}`。

#### 4.3.2 `FILL_WITHOUT_VOUCHER@1.0`（RECONCILE_ONLY）

```sql
SELECT f.fill_id, f.account_id, f.code, f.amount, f.trade_date
FROM trade_fill f LEFT JOIN trade_voucher_link l ON l.fill_id = f.fill_id
WHERE l.fill_id IS NULL
```
- `subject_type=TRADE_FILL`、`subject_id=<fill_id>`（裸值）；entity_date=`trade_date`。
- evidence：成交字段 + `linkFound=false` + 宽限/事件是否可见不是本规则判定（那是 B1）；B1 对账原因另见 §6.3。

#### 4.3.3 `NEGATIVE_CASH@1.0`（RECONCILE_ONLY）

```sql
SELECT account_id, name, cash_total, cash_available, frozen_cash
FROM trade_account WHERE cash_total < 0
```
- `subject_type=TRADE_ACCOUNT`、`subject_id=<account_id>`（裸值）；entity_date=NULL；evidence 原值（字符串十进制）。

#### 4.3.4 `VOUCHER_WITHOUT_FILL@1.0`（DAILY_ANOMALY）

```sql
SELECT l.fill_id, l.entry_id, l.voucher_no, l.operator, l.create_time
FROM trade_voucher_link l LEFT JOIN trade_fill f ON f.fill_id = l.fill_id
WHERE f.fill_id IS NULL
```
- `subject_type=TRADE_VOUCHER_LINK`、`subject_id=<fill_id>`（裸值，沿用旧 entity_type/entity_id）；entity_date=NULL。
- evidence：link 的 `fillId/entryId/voucherNo` + `fillFound=false`。

#### 4.3.5 `CROSS_PERIOD@1.0`（DAILY_ANOMALY）

```sql
SELECT f.fill_id, f.trade_date AS fill_trade_date, l.entry_id, e.entry_date, l.voucher_no
FROM trade_fill f
JOIN trade_voucher_link l ON l.fill_id = f.fill_id
JOIN journal_entry e ON e.entry_id = l.entry_id
WHERE YEAR(f.trade_date) * 100 + MONTH(f.trade_date)
   <> YEAR(e.entry_date) * 100 + MONTH(e.entry_date)
```
- `subject_type=TRADE_FILL`、`subject_id=<fill_id>`（裸值）；entity_date=`f.trade_date`；evidence 含 `fillTradeDate/entryDate/entryId/voucherNo`。
- 只 JOIN 到 link/entry 的成交才进入；无 link 由 `FILL_WITHOUT_VOUCHER`、无 fill 由 `VOUCHER_WITHOUT_FILL` 负责，本规则不重复报。

#### 4.3.6 `DUPLICATE_VOUCHER@1.0`（DAILY_ANOMALY）

```sql
SELECT voucher_no, COUNT(*) AS cnt
FROM journal_entry
GROUP BY voucher_no
HAVING COUNT(*) > 1
```
- `subject_type=JOURNAL_ENTRY`、`subject_id=<voucher_no>`（裸值，无前缀）；`voucher_no IS NULL` 的分组（若存在）以 `subject_id='(NULL)'` 表示，并在 evidence 中明确 `voucherNo=null`（沿用旧 SQL 把 NULL 作为一组的行为；不把 NULL 伪造成真实凭证号）。entity_date=NULL。
- evidence：`{voucherNo, count, entries:[{entryId,entryDate,status}]}`（entries 可截到 50 条并写 `truncated`）。

#### 4.3.7 `COST_MISMATCH@1.0`（DAILY_ANOMALY，保持旧全局谓词）

```sql
SELECT ledger_1101, position_cost, ledger_1101 - position_cost AS diff
FROM (
  SELECT
    (SELECT COALESCE(SUM(debit_amount - credit_amount), 0)
       FROM journal_entry_line WHERE subject_code='1101') AS ledger_1101,
    (SELECT COALESCE(SUM(cost_amount), 0) FROM trade_position) AS position_cost
) t
WHERE ABS(ledger_1101 - position_cost) > 0.005
```
- `subject_type=GLOBAL`、`subject_id=GLOBAL`（裸值；旧 entity_type/entity_id）；entity_date=NULL；severity HIGH。
- evidence：`ledger1101`、`positionCost`、`diff`、`tolerance="0.005"`、`byAccount`（按 §4.3.8 同样的 TRADE_ACCOUNT 归集，各 account 的 1101 净额、`trade_position.cost_amount` 合计、diff；无行的账户不补 0 的假行，`byAccount`只是定位辅助，不改变命中条件）。

#### 4.3.8 `CASH_MISMATCH@2.0`（DAILY_ANOMALY，账户口径修正）

```sql
WITH attributed AS (
  SELECT l.line_id,
         COALESCE(aux.value_code, 'SIM-001') AS account_id,
         l.debit_amount - l.credit_amount AS net
  FROM journal_entry_line l
  LEFT JOIN journal_entry_line_aux aux
    ON aux.line_id = l.line_id AND aux.dimension_code = 'TRADE_ACCOUNT'
  WHERE l.subject_code = '1002'
), per_account AS (
  SELECT account_id, SUM(net) AS ledger_1002
  FROM attributed GROUP BY account_id
)
SELECT a.account_id, a.cash_total,
       COALESCE(p.ledger_1002, 0) AS ledger_1002,
       a.cash_total - COALESCE(p.ledger_1002, 0) AS diff
FROM trade_account a
LEFT JOIN per_account p ON p.account_id = a.account_id
WHERE ABS(a.cash_total - COALESCE(p.ledger_1002, 0)) > 0.005
```
- `subject_type=TRADE_ACCOUNT`、`subject_id=<account_id>`（裸值）；entity_date=NULL；severity HIGH。
- evidence：`cashTotal/ledger1002/diff/tolerance/accountingBasis="TRADE_ACCOUNT_AUX_PLUS_SIM001_FALLBACK_V1"`；可选 `attributedLineCount`、`fallbackLineCount`（只为定位，不参与判定）。
- 口径说明：无 `TRADE_ACCOUNT` 辅助维度的 1002 行按 `COALESCE(aux.value_code,'SIM-001')` 全归 `SIM-001`（与 `TradeMapper.subjectBalanceByAccount` 相同）；不按凭证状态过滤。当前设计只读观察：旧全局 SQL 4 条、2.0 结果 0 条（非验收数据）。
- **Fallback 风险（v1.1 显式）：** 该 COALESCE 会把所有缺少 TRADE_ACCOUNT 的行记到 SIM-001，包括理论上可能实际属于其他账户的历史行；若存在，可能同时造成 SIM-001 误报与真实账户漏报（不是「不误归」）。当前只读 4 个账户按此口径相等，但不是普遍保证；不按摘要/描述反推账户、不自动修改旧账；发现疑似缺维度行先人工核对归属，另立数据修复治理。

### 4.4 Spark 读取、结果组装与事务

- 在 `SparkSession.builder().config("spark.sql.session.timeZone","Asia/Shanghai")...` 下用 JDBC 读入本作业需要的只读表/视图，执行上述 SQL/等价 DataFrame；只 SELECT。可按 `trade_fill/trade_voucher_link/trade_account/trade_position/journal_entry/journal_entry_line/journal_entry_line_aux` 的全量或安全过滤子集读取（`audit` 需全量审，不按 T 过滤）；不写回 MySQL 中间表。
- 将每条规则结果收集到驱动（按 `rule_code` 顺序稳定、每规则 subject 去重并保持确定顺序；若 SQL 出现重复主体，按 subject 聚合 evidence 而不写重复键）。结果集为空是合法 SUCCESS，`hitCount=0`。
- `evidence_json` 统一为对象：`expected/actual/diff/...` 字段；所有嵌套实数用十进制字符串或数值（遵守 JSON 数值安全；金额用字符串）；detail 截断到 1000（先截断再写）；不写任何令牌/数据库连接。
- 写事务（一个数据库事务，**不是** Spark DataFrameWriter）：① `INSERT daily_audit_finding` 全部命中；② 更新 `quant_pipeline_run_attempt` 为 SUCCESS/FAILED + `finished_at` + `metrics_json`；③ 更新 `quant_pipeline_run` 头状态/updated_at。异常回滚；另开短连接把该 attempt 置 FAILED `SPARK_JOB_FAILED`（200 字以内 error_msg）并写 finished_at，退出 1。
- 指标 `checkedCount` 来自 §4.2 定义；`hitCount` 等于本次写入的 findings 数（同一 attempt/rule 唯一）；`dailyAnomalyHits` = 5 条 `DAILY_ANOMALY` 规则命中总数，`reconcileOnlyHits` = 3 条，不混计；`ruleCount=8` 固定。

### 4.5 旧规则的版本/开关与校验

- B3 目录与旧 `AuditRule.ALL` 的语义关系：除 `CASH_MISMATCH` 升 2.0 采用账户口径外，其余 7 条谓词/主体与旧规则 1:1（`COST_MISMATCH` 仅加逐账户证据，不改全局命中）。`rule_version` 写在每条 finding 与 metrics；没有 `audit_rule.version` 可依赖，B3 以代码常量 + pipelineDefinitionId 为版本边界。
- 启动时不校验 `audit_rule.enabled`（旧调度状态不影响 B3；不能让 B1 已接管的 3 条淡出）；也不改旧 `audit_rule`。`cutover-status` 只读打印当前旧 flags，供人工按总体设计 §8.4 切换。
- `AUDIT_FULL` 的 `observedAt` 是启动后读取的当前态观测，不是可复算快照；若数据在运行中变化，结果可能反映混合读取。不得在 API/文档把它写作 `asOf` 或历史时点。

---

## 五、行情质量与日终快照作业 `DailyMarketQualityJob`

### 5.1 入口、参数与顺序

- 主类 `com.hakira.ledger.spark.job.DailyMarketQualityJob`；参数 `--tradeDate`（必填）、`--asOf`（ISO-8601 带偏移或 `yyyy-MM-dd HH:mm:ss[.SSS]` 按 Asia/Shanghai 解释，毫秒截断）、`--triggeredBy`。无 `--runMode`（只 NORMAL）。`asOf` 缺省=作业拿到锁后冻结的当前时刻。
- 步骤：① 参数校验（格式错→退 2）；② 拿锁（冲突→退 3）；③ `nowAt=now`、`asOf` 取显式或 `nowAt`；④ 开新 attempt（`data_cutoff=asOf`）；⑤ 日历/未来日守卫（同 §4.1 的 T 规则）；⑥ 取当前关注域；空→`SKIPPED WATCH_SCOPE_EMPTY`；⑦ 读取切片/选择/缺失集；⑧ 算 checksum、质量规则（7 条）；⑨ 找已有 snapshot，决定复用/阻断/新建；⑩ 单事务写结果/质量/血缘/快照/attempt；⑪ 释放锁，退出 0/1。
- 日历守卫优先于空关注域；非交易日→`SKIPPED NON_TRADING_DAY`，不写质量/快照。`T > today`→`FAILED TRADE_DATE_IN_FUTURE`；`T > MAX(market_calendar.trade_date)`→`FAILED CALENDAR_NOT_COVERED`。
- `asOf` 不在 `[T 00:00, nowAt+60s]`：不提前退出，由 `MARKET_AS_OF_VALID` FAIL 落质量并失败；但参数不能解析/日期格式错则退出 2。

### 5.2 关注域、切片和每 code 入选规则

**关注域（当前态，执行时读取，记 `scopeCapturedAt`）：**
```sql
SELECT DISTINCT code FROM (
  SELECT code FROM trade_position WHERE qty_total > 0
  UNION
  SELECT code FROM market_watch_item WHERE enabled = 1
) u ORDER BY code
```
与 B2 的定义一致；持仓自动 + 手工 enabled，不落副本。无 code → `SKIPPED WATCH_SCOPE_EMPTY`。

**切片：** `market_quote_snapshot` 中 `trade_date = T` 且 `visible_at <= asOf` 的行；`sliceRowCount` = 这些行中 `code IN scope` 的行数；`in-scope slice` 用于 HAS_QUOTES/FIELD_VALID。出范围 code 的行情不进入此快照，也不进入 `selected`。

**每 code 选择（确定性）：**
```sql
WITH scoped AS (
  SELECT s.* FROM market_quote_snapshot s
  WHERE s.trade_date = ? AND s.visible_at <= ?
    AND s.code IN ( /* 当前关注域 code 集合 */ )
), ranked AS (
  SELECT scoped.*,
         ROW_NUMBER() OVER (PARTITION BY code
           ORDER BY quote_time DESC, visible_at DESC, event_id DESC) AS rn
  FROM scoped
)
SELECT * FROM ranked WHERE rn = 1 ORDER BY code
```
- 不因 `stale=1` 而换选更早行：选择「截至 asOf 最后可见快照」，保留 stale 标志并 WARN。空价 `price=null` 是合法的「无有效价」，不得填 0。
- `missingCodes = scopeCodes - selected.code`；`selectedRowCount = COUNT(*) selected`；`scopeCount=scopeCodes.size`。不把缺失 code 写成 0 行。
- 落库前校验每条入选 `event_id` 在 `market_quote_snapshot` 存在、`trade_date=T`、`visible_at<=asOf`；否则作业失败（SQL 不一致，不写假 item）。

### 5.3 质量规则（7 条）

单条状态：`failedCount>0` 时，severity=HIGH → `FAIL`、severity=MEDIUM → `WARN`；`failedCount==0` → `PASS`。`overall`：任一 FAIL→FAIL；否则任一 WARN→WARN；否则 PASS。每条 `detail` ≤1000；`checked_count/failed_count` 按表；`run_id`=逻辑 run id；`as_of`=asOf；`dataset='MARKET_QUOTE_DAILY'`，`scope='BATCH'`。

| rule_code | 级 | checked_count | failed_count / 判定 |
|---|---|---|---|
| `MARKET_AS_OF_VALID` | HIGH | 1 | 1 if `asOf < T 00:00` or `asOf > nowAt+60s` else 0；detail 记实际/边界 |
| `MARKET_HAS_QUOTES` | HIGH | 1 | 1 if 关注域非空且 `sliceRowCount == 0` else 0 |
| `MARKET_SCOPE_COVERAGE` | MEDIUM | `scopeCount` | `missingCount`；detail `missing=<n>, sample=<前 20 个 code>`；missing>0 → WARN |
| `MARKET_FIELD_VALID` | HIGH | `sliceRowCount` | 不合法行数（见下）；detail 列前 5 个 `eventId:reason` |
| `MARKET_STALE_PRESENT` | MEDIUM | `selectedRowCount` | 入选行中 `stale=1` 的数量；detail 记数量与前 5 个 code |
| `MARKET_SOURCE_DEGRADED` | MEDIUM | 1 | `EASTMONEY_PUSH2_QUOTE/WATCH` 当前状态不存在或 `degraded=1` →1，否则 0；detail 记 `stateMissing`/`degradedSince`/`lastErrorCode`（当前态，不是 asOf 历史） |
| `MARKET_SNAPSHOT_REPRODUCIBLE` | HIGH | 1 | 仅当已有同 `(MARKET_QUOTE_DAILY,T,asOf)` 的 PUBLISHED 快照、scope 元数据一致、且其 v2 checksum ≠ 本次 checksum → 1；否则 0。已有 FAILED 走 `SNAPSHOT_ASOF_FAILED` 门；scope/missing/口径元数据不符走 `SNAPSHOT_SCOPE_CHANGED` 门，均不算本规则 |

**`MARKET_FIELD_VALID` 的逐行不合法条件（按 `sliceRowCount` 的全量关注域切片，不只入选行）：**

1. `code` / `quote_time` / `fetched_at` / `trade_date` 为空（schema 多数 NOT NULL，仍防御性检查）；
2. `trade_date <> DATE(quote_time)`；
3. `quote_time > fetched_at + INTERVAL 60 SECOND`；
4. `price` 非 null 时 `price <= 0`；任何非 null 的 `prev_close/high/low/limit_up/limit_down/volume/amount` 为负数；
5. 若 `high` 和 `low` 非 null：`high < low`；
6. 若 `price/high/low` 非 null：`price < low - 0.0001` 或 `price > high + 0.0001`；
7. 若 `limit_up` 和 `limit_down` 非 null：`limit_up < limit_down`。

`price`、`high`、`low`、`prev_close`、`limit_up`、`limit_down`、`halted` 为 null 均为允许（停牌/源未提供等），**不**计入 failed；`volume=0`、`amount=0` 合法；不比较 `price` 与涨跌停（避免源口径/除权等假阳性）；`halted` 不推断。

`MARKET_SOURCE_DEGRADED` 读 `market_data_source_state WHERE source_key='EASTMONEY_PUSH2_QUOTE' AND scope_key='WATCH'`；该表无历史版本，仅能表达现在；因此在 detail 与 metrics 里写 `nowAt`（当前态观测）。

### 5.4 快照构建、质量门与复用（顺序很重要）

1. **算 checksum（v2，`MARKET_QUOTE_DAILY_CHECKSUM_V2`）：** 构造规范化 JSON 对象：`{"checksumVersion":"MARKET_QUOTE_DAILY_CHECKSUM_V2","tradeDate":"<T>","asOf":"<asOf ISO+08:00>","coverageScope":"WATCH_UNIVERSE","notFullMarket":true,"isPoc":true,"snapshotKind":"LAST_OBSERVED_QUOTE","selectionRule":"quote_time_desc_visible_at_desc_event_id_desc","qualityRulesVersion":"MARKET_QUOTE_DAILY_QUALITY_V1","scopeCodes":[升序],"missingCodes":[升序],"selected":[{"code":"...","eventId":"..."} 按 code 升序]}`；canonical JSON = 键名按字典序递归排序、紧凑分隔符（无空白），UTF-8；`checksum = SHA-256 hex(UTF-8(canonical JSON))`。**不包含** `scopeCapturedAt`（观测时刻；否则同 asOf 重跑会变）。0 selected 仍按含 scope/missing 的对象求 hash，不再使用旧「空串 hash」。两个口径版本常量必须同写入 `source_refs_json`。
2. **找已有快照：** `SELECT snapshot_id,status,checksum,source_refs_json FROM data_snapshot WHERE snapshot_type='MARKET_QUOTE_DAILY' AND target_date=T AND as_of=asOf`（唯一键至多一条）。
3. **算 scope 元数据比对与 7 条质量：** 解析已有 `source_refs_json`，比较 `scopeCodes`/`missingCodes`（先升序归一）与 `selectionRule`/`checksumVersion`/`qualityRulesVersion`/`coverageScope`/`notFullMarket`，得到 `scopeChanged` 门标记（仅针对已有 PUBLISHED：元数据不全或不一致）。`MARKET_SNAPSHOT_REPRODUCIBLE` 仅在 `scopeChanged=false` 且 PUBLISHED checksum ≠ 本次 v2 checksum 时置 FAIL；`scopeChanged=true` 时该规则记 PASS（不误报为 checksum 问题）。其余 6 条质量规则照常计算并 upsert；`overall` 照常归并，但最终 attempt 状态以分支中的 `SNAPSHOT_SCOPE_CHANGED` 为优先（不会被 overall 覆盖成 SUCCESS）。
4. **分支（按顺序判定）：**
   - 已有 `status=FAILED`：本次 **不复用/不覆盖**；无论质量如何，attempt=`FAILED`、`error_code=SNAPSHOT_ASOF_FAILED`、`error_msg` 说明需新 asOf；不插入/修改 snapshot/items；仍把本次质量结果 upsert 到 `data_quality_result`（最新逻辑 run 结果）并写 attempt metrics（`snapshotId=null`, `snapshotReused=false`）；`output_snapshot_id=null`。
   - 已有 `status=PUBLISHED` 且 scope/missing/selectionRule/口径版本元数据不全或与本次不一致（**包括关注域同 asOf 增/删 code、selected 未变**）：attempt=`FAILED`、`error_code=SNAPSHOT_SCOPE_CHANGED`、error_msg 说明必须新 asOf；**不复用旧 snapshot、不插新 snapshot/items、不改旧 snapshot**；`output_snapshot_id=null`；质量结果照常 upsert；旧 snapshot 保持。
   - 已有 `status=PUBLISHED`、元数据一致且 checksum 相同：`snapshotReused=true`，沿用旧 snapshot_id；不插新 manifest、不插入/修改 items；`output_snapshot_id=旧 id`；写质量（最新）；若 `overall=FAIL` 则 attempt=`FAILED QUALITY_GATE_FAILED`（旧 PUBLISHED 仍保持，不变；理论罕见），否则 SUCCESS。
   - 已有 `status=PUBLISHED`、元数据一致且 checksum 不同：`MARKET_SNAPSHOT_REPRODUCIBLE` FAIL（overall 含其 FAIL），attempt=`FAILED QUALITY_GATE_FAILED`（error_msg 记 `SNAPSHOT_CHECKSUM_MISMATCH`）；旧 snapshot/items 不动；不新插；`output_snapshot_id=null`；质量 upsert 仍发生。
   - 无已有快照：生成 `snapshot_id=SNP-MARKET_QUOTE_DAILY-<yyyyMMdd(T)>-<asOf epoch millis>`；`row_count=selectedRowCount`、`checksum`、`quality_status=overall`、`status = overall==FAIL ? FAILED : PUBLISHED`、`run_id=逻辑 run`、`created_by=triggered_by`；插入 `data_snapshot`；插入 `market_daily_snapshot_item`（选中集非空时；**FAILED 快照的 items 也可能存在，仅作证据，不可被当可信快照消费**）；`output_snapshot_id=新 id`。`overall=FAIL` → attempt FAILED (`QUALITY_GATE_FAILED`)，否则 SUCCESS。
5. **质量行：** 只要有计算（包括 `SNAPSHOT_ASOF_FAILED`/`SNAPSHOT_SCOPE_CHANGED` 分支）都 upsert 7 行；用 `INSERT ... ON DUPLICATE KEY UPDATE status=...,checked_count=...,failed_count=...,detail=...,as_of=VALUES(as_of)`，`run_id=逻辑 run_id`；`severity` 每次都写。质量行只是逻辑 run 最新 attempt 的 upsert 摘要，逐 attempt 明细始终保存在 `metrics_json.rules[]`。
6. **血缘：** 仅当存在可用 snapshot（新建或复用）时写 `data_lineage` 三边（`INSERT IGNORE`，见 §5.5）；FAILED 新建也可写（证明其血缘、状态=FAILED）；blocked/mismatch/scope-changed（无 snapshot 新写）不写。
7. **终态事务：** 将上述 manifest/items/quality/lineage/attempt/run 头全部放在一个 DB 事务；失败回滚并另写 attempt FAILED `SPARK_JOB_FAILED`（若无更具体原因）。退出码：SUCCESS/SKIPPED→0；FAILED→1；参数→2；锁→3。

- `data_snapshot.source_refs_json` 固定至少：
  `{"dataset":"MARKET_QUOTE_DAILY","table":"market_quote_snapshot","tradeDate":"<T>","visibleAtLte":"<asOf>","checksumVersion":"MARKET_QUOTE_DAILY_CHECKSUM_V2","qualityRulesVersion":"MARKET_QUOTE_DAILY_QUALITY_V1","coverageScope":"WATCH_UNIVERSE","notFullMarket":true,"scopeCapturedAt":"<nowAt>","scopeCodes":[...升序],"missingCodes":[...升序],"selectionRule":"quote_time_desc_visible_at_desc_event_id_desc","isPoc":true,"snapshotKind":"LAST_OBSERVED_QUOTE"}`。
- 快照 `target_date=T`；`as_of=asOf`；`row_count=selected` 的 code 数（不是切片行数）；`quality_status=overall`；`status` 如上；`run_id` 是逻辑 run_id。
- **质量展示语义（v1.1 固定）：** `data_quality_result` / `/quant/bigdata/quality` 是逻辑 run **最新 attempt** 的 upsert 7 行；逐 attempt 规则明细在 `metrics_json.rules[]`（不可变）。`data_snapshot.quality_status` 是快照创建时冻结的不可变属性，复用旧快照不随新 attempt 更新。`/b3/overview.marketDaily.qualityStatus` = 最新 attempt 的 `metrics.qualityOverall`，其 `status` = 输出快照 manifest 状态；`GET /b3/market-daily/{snapshotId}` 与 B0 `/snapshots/{snapshotId}` 返回 manifest 的 `qualityStatus`。不得把 `/quality` 的最新 attempt 值改写成旧快照的 qualityStatus；现有 PUBLISHED 的 `quality_status`/`row_count` 不改。

### 5.5 血缘（`data_lineage`）

仅当本阶段得到 snapshot_id（新建或复用）时写：

| target_type | target_id | source_type | source_id | relation |
|---|---|---|---|---|
| `SNAPSHOT` | `snapshot_id` | `RUN` | 逻辑 `run_id` | `DERIVED_FROM` |
| `SNAPSHOT` | `snapshot_id` | `MARKET_QUOTE_SNAPSHOT` | `MARKET_QUOTE_DAILY:<T>:<asOf ISO>` | `AGGREGATES` |
| `QUALITY` | `MARKET_QUOTE_DAILY:<T>` | `SNAPSHOT` | `snapshot_id` | `CHECKS` |

`job_code='DAILY_MARKET_QUALITY'`；`INSERT IGNORE` 同 B0；不更新既有边。B3 审计/对账不在 `data_lineage` 造关系图（以 `attempt_id`+`evidence_json` 为准）。

### 5.6 边界与验证注意

- **不是全市场/不是收盘价：** 只用 `market_quote_snapshot`，不读全市场 daily bar 做替代；不写 `market_dataset`/`market_quality_report`（旧采集域）；API 必须保留 `isPoc`/`coverageScope`/`notFullMarket`。
- **当前关注域限制 / 同 asOf scope 变化：** scope 是执行时点，不是 T 日历史范围；旧快照 `scopeCodes`/`missingCodes` 永久冻结，不能反推历史持仓/关注。当前关注域同 asOf 增/删 code 时与旧 `sourceRefs` 不符 → 拒绝复用（`SNAPSHOT_SCOPE_CHANGED`，旧快照不改），必须换新 asOf；不得把旧 scope 缺项悄悄挂到旧 snapshot。
- **周末/非交易日**：不运行质量（只 SKIPPED），避免 12-26/12-27 这类的测试数据被当成日终交易日；验收应选有开市行的 T（例如 2026-12-25）或专门夹具。
- **当日常见 WARN**：dev 的 8 个关注代码通常只有少数有当日行情；覆盖 WARN 是设计内，不阻断快照（但 missingCount 清晰可见）。若 `MARKET_FIELD_VALID` HIGH 失败，绝不可降级为 WARN 继续 PUBLISHED。
- **空范围**：无 code 时只写 SKIPPED 的 attempt，不建 manifest/items/quality；API overview 的 `marketDaily` 为 null 且 stage=SKIPPED。

---

## 六、流批对账作业 `DailyReconcileJob`

### 6.1 入口、前置与步骤

- 主类 `com.hakira.ledger.spark.job.DailyReconcileJob`；参数 `--tradeDate`（必填）、`--triggeredBy`、`--strict`（布尔，仅影响写完账本后的退出码，不影响落账）。v1.1 只 NORMAL。
- 步骤：① 参数校验；② 拿锁（冲突退 3）；③ 开新 attempt（初值 `data_cutoff=NULL`）；④ 日历守卫（同 §4.1；非交易日 SKIPPED，失败退出 1）；⑤ 取 `AUDIT_FULL` **最新 attempt**（按 `attempt DESC`），无→FAILED `AUDIT_PREREQUISITE_MISSING`；非 SUCCESS→FAILED `AUDIT_PREREQUISITE_NOT_SUCCESS`；⑥ 校验 3 条 `alert_rule.enabled=1` 恰为支持版本（1.0），否则 FAILED `RULE_VERSION_MISMATCH`；⑦ 读 batch 集、stream 集、解释所需事实；⑧ 算 summary/diff；⑨ 终态事务写两表 + attempt/run 头（`data_cutoff=audit.observedAt`）；⑩ 释放锁；按 `--strict`/结果退出。
- 前置缺失/版本错都**不写 summary/diff**，仅 attempt FAILED + error_code/error_msg + 最小 metrics（若有 auditAttemptId 则记）。
- **不以旧成功 attempt 掩盖最新失败**：若最新 AUDIT_FULL 是 FAILED/其他非 SUCCESS，直接前置失败；不使用更早的 SUCCESS。

### 6.2 比较两侧集合（以交集/差集比主体，不看告警状态/数量）

**Batch 侧（来自输入 audit attempt 的不可变 findings）：**
```sql
-- BIG_AMOUNT / FILL_WITHOUT_VOUCHER：T 日口径（按 entity_date）
SELECT subject_type, subject_id FROM daily_audit_finding
WHERE attempt_id = ? AND rule_code = ? AND rule_version = '1.0' AND entity_date = ?;
-- NEGATIVE_CASH：当前账户态，无 T 过滤
SELECT subject_type, subject_id FROM daily_audit_finding
WHERE attempt_id = ? AND rule_code = 'NEGATIVE_CASH' AND rule_version = '1.0';
```

**Stream 侧（B1 只读；截止统一为 `cutoffAt = audit.observedAt`）：**
```sql
-- BIG_AMOUNT / FILL_WITHOUT_VOUCHER：T 日对象 = canonical 的 trade_date 归属，不用 occurredAt 日期
SELECT DISTINCT a.subject_type, a.subject_id
FROM realtime_alert a
JOIN alert_occurrence o ON o.alert_id = a.alert_id
JOIN stream_event_record e ON e.event_id = o.event_id
WHERE a.rule_code = ? AND a.rule_version = '1.0'
  AND a.has_live_occurrence = 1
  AND o.rule_code = ? AND o.rule_version = '1.0'
  AND o.is_replay = 0
  AND o.visible_at <= ?
  AND e.trade_date = ?;

-- NEGATIVE_CASH：当前账户态，全部 LIVE occurrence（按 cutoff）
SELECT DISTINCT a.subject_type, a.subject_id
FROM realtime_alert a
WHERE a.rule_code = 'NEGATIVE_CASH' AND a.rule_version = '1.0'
  AND a.has_live_occurrence = 1
  AND EXISTS (
    SELECT 1 FROM alert_occurrence o
    WHERE o.alert_id = a.alert_id
      AND o.rule_code = 'NEGATIVE_CASH' AND o.rule_version = '1.0'
      AND o.is_replay = 0 AND o.visible_at <= ?
  );
```

- 用 `EXISTS` + `visible_at <= cutoffAt` 还原「在审计观测截止时的可见 LIVE occurrence」；不拿当前 `has_live_occurrence`/状态替代 occurrence 查询（`has_live_occurrence` 仅作为默认可见性的条件）。`is_replay=1` 的纯回填 occurrence 不计入；同一 subject 多次 occurrence 只取一个主体。流侧 LIVE 判定以 `alert_occurrence.is_replay=0` 为准，不额外用 `stream_event_record.is_replay`（首次入库来源）排除已存在的 LIVE occurrence；但 §6.3 解释用 `orderEvents`/`skipped` 必须过滤 canonical/`alert_eval_skip` 的 `is_replay=0`。
- 不在当前 `alert_rule.enabled=1` 中的版本不比较（前置已校验）。`firstLiveStartAt = SELECT MIN(started_at) FROM stream_job_run WHERE job_code='STREAM_RISK_REVIEW' AND run_mode='LIVE'`（无则 null）；仅用于解释 B1 首启之前的历史事件。
- 交集 = batch∩stream（by subject_type+subject_id）；两侧 `subject_id` 都是**裸值**（B1 为 fillId/accountId，B3 同名裸值，禁止 `TRADE_FILL:` 等前缀），直接 equality 即可；`batchOnly`/`streamOnly` 即两侧差集。summary 计数：`batchCount`/`streamCount`/`bothCount`/`batchOnlyCount`/`streamOnlyCount`。
- **边界提醒：** 若某 B1 告警的 occurrence 没有对应 canonical（或 canonical 的 trade_date≠T、visible_at 晚于 cutoff），它不在本比较的 T 日 stream 集内；本设计以 canonical 为归日依据，缺失 canonical 不对账、不猜日期。

### 6.3 差异原因分类（每个 diff 恰有一个 reason_code）

**通用判定事实：**

- `firstLiveStartAt`：B1 LIVE job 首次 `started_at`（无则 null）。
- `orderEvents(subject)`（LIVE-only）：`stream_event_record` 中 `event_type='ORDER_FILLED'`、`visible_at <= cutoffAt` 且 **`is_replay=0`** 的 canonical 事件；对两条 fill 规则还要求 `trade_date=T` 且 `data_json.fillId=subject_id`；对现金规则要求 `data_json.accountId=subject_id`（不按 T 限）。事件时间用 `visible_at`；不要用 `occurred_at` 日期或 `DATE(occurred_at)` 归日。
- `replayOrderEvents(subject)`：同上，但只取 canonical `is_replay=1` 的事件，仅用于识别纯 replay（不参与 live 触发/宽限/skip 判定）。
- `skipped(rule,eventIds)`：`alert_eval_skip s` JOIN `stream_event_record e ON e.event_id=s.event_id AND e.is_replay=0`；要求 `s.rule_code=rule AND s.rule_version='1.0'`、**`s.is_replay=0`**、`s.event_id IN (orderEvents ids)`、`s.detected_at <= cutoffAt`（只认 LIVE skip；replay skip 不算 live 解释）。
- `graceMs = 120000`（或取 `alert_rule.enabled=1` 的 FILL_WITHOUT_VOUCHER `params_json.graceMs`；B1 `rule_version=1.0` 应为 120000）。
- **`explained=1` 仅用于下表列出的确定性分类；其余一律 `UNEXPLAINED`/0。** 所有条件都只读已持久化事实，不根据「可能」下结论。

| 规则 | diff_type | 按此顺序判定（命中第一条即停） | reason_code | explained |
|---|---|---|---|---|
| 三条共有 | BATCH_ONLY | `orderEvents` 为空且 `replayOrderEvents` 非空（只有 replay canonical，无 live 事件） | `REPLAY_ONLY_EVENT` | 1 |
| 三条共有 | BATCH_ONLY | `firstLiveStartAt == null`（且上述 replay-only 未命中） | `STREAM_LIVE_NOT_STARTED` | 1 |
| `BIG_AMOUNT` | BATCH_ONLY | `orderEvents` 为空 | `NO_ORDER_FILLED_EVENT` | 1 |
| `BIG_AMOUNT` | BATCH_ONLY | `orderEvents` 全部 `visible_at < firstLiveStartAt` | `BEFORE_LIVE_START` | 1 |
| `BIG_AMOUNT` | BATCH_ONLY | `skipped(rule, eventIds)` 为真 | `STREAM_EVAL_SKIPPED` | 1 |
| `FILL_WITHOUT_VOUCHER` | BATCH_ONLY | `orderEvents` 为空 | `NO_ORDER_FILLED_EVENT` | 1 |
| `FILL_WITHOUT_VOUCHER` | BATCH_ONLY | `orderEvents` 全部 `visible_at < firstLiveStartAt` | `BEFORE_LIVE_START` | 1 |
| `FILL_WITHOUT_VOUCHER` | BATCH_ONLY | `MIN(orderEvents.visible_at) > cutoffAt - graceMs`（全部相关事件仍在宽限窗口内；用可见时间作下界，B1 计时更晚，故安全） | `GRACE_PENDING` | 1 |
| `FILL_WITHOUT_VOUCHER` | BATCH_ONLY | `skipped` 为真 | `STREAM_EVAL_SKIPPED` | 1 |
| `NEGATIVE_CASH` | BATCH_ONLY | `orderEvents` 为空（且 replay-only 未命中；没有 live ORDER_FILLED 事件触发过 B1） | `EVENT_TRIGGERED_ONLY` | 1 |
| `NEGATIVE_CASH` | BATCH_ONLY | `orderEvents` 全部 `visible_at < firstLiveStartAt` | `BEFORE_LIVE_START` | 1 |
| `NEGATIVE_CASH` | BATCH_ONLY | `skipped` 为真 | `STREAM_EVAL_SKIPPED` | 1 |
| `BIG_AMOUNT` | STREAM_ONLY | `trade_fill` 无此 `fill_id` | `BATCH_SUBJECT_MISSING` | 1 |
| `BIG_AMOUNT` | STREAM_ONLY | `trade_fill.amount < 1000000` | `STATE_CHANGED_AFTER_STREAM` | 1 |
| `FILL_WITHOUT_VOUCHER` | STREAM_ONLY | `trade_fill` 无此 `fill_id` | `BATCH_SUBJECT_MISSING` | 1 |
| `FILL_WITHOUT_VOUCHER` | STREAM_ONLY | 当前存在 `trade_voucher_link` | `STATE_CHANGED_AFTER_STREAM` | 1 |
| `NEGATIVE_CASH` | STREAM_ONLY | `trade_account` 无此 `account_id` | `BATCH_SUBJECT_MISSING` | 1 |
| `NEGATIVE_CASH` | STREAM_ONLY | `trade_account.cash_total >= 0` | `STATE_CHANGED_AFTER_STREAM` | 1 |
| 任一 | 任一 | 以上均不命中 | `UNEXPLAINED` | 0 |

`reason_code` 固定枚举：`STREAM_LIVE_NOT_STARTED`、`NO_ORDER_FILLED_EVENT`、`REPLAY_ONLY_EVENT`、`BEFORE_LIVE_START`、`GRACE_PENDING`、`STREAM_EVAL_SKIPPED`、`EVENT_TRIGGERED_ONLY`、`BATCH_SUBJECT_MISSING`、`STATE_CHANGED_AFTER_STREAM`、`UNEXPLAINED`。**所有解释用 canonical 查询强制 `is_replay=0`；`alert_eval_skip` 强制 `is_replay=0`（并 JOIN canonical `is_replay=0`），replay-only 永远不作为 live 触发证据。**

**证据（`evidence_json`）每类至少包含：** `firstLiveStartAt`、该 subject 的 `orderEventIds`/`visibleAt`（live canonical；若相关，最多 50 条）、`replayEventIds`/`replayVisibleAt`（REPLAY_ONLY_EVENT 时）、`graceMs`（FILL 规则）、`skip` 命中的 `skipId/reasonCode`（若有）、`current`（fill amount / link exists / cash_total；STREAM_ONLY 时）、`ruleVersionCheck`。`explanation` 用中文短句写清事实，不写「系统可能…」等推测；`UNEXPLAINED` 也给出查证上下文。

**边界示例：**

- BATCH_ONLY `FILL_WITHOUT_VOUCHER`、事件刚可见 30 秒：`GRACE_PENDING`（宽限 120s 未到；B1 尚未计时结束，**不是**告警遗漏）。
- STREAM_ONLY `NEGATIVE_CASH`、当前账户现金已转正：`STATE_CHANGED_AFTER_STREAM`（告警在观测时点合法存在，账本不撤销历史告警；对账只解释差异）。
- BATCH_ONLY `NEGATIVE_CASH`、账户只有 `ACCOUNT_OPENED` 事件、从未有 `ORDER_FILLED`：`EVENT_TRIGGERED_ONLY`（B1 只按 ORDER_FILLED 观察；这正是 full audit 的价值）。
- BATCH_ONLY `BIG_AMOUNT`、T 日事件可见但有 live job 且无 skip，B1 无告警：`UNEXPLAINED`（需复核，不自动认为 B1 漏报）。
- BATCH_ONLY `BIG_AMOUNT`、T 日只有 canonical `is_replay=1` 的 ORDER_FILLED（live job 已启动、无 live canonical 事件、无 live alert）：`REPLAY_ONLY_EVENT`（不是 `NO_ORDER_FILLED_EVENT`、不冒充 live 触发）。

### 6.4 汇总状态、严格模式与退出码

- 每规则：`diff=0` → `CONSISTENT`；`diff>0` 且全部 `explained=1` → `EXPLAINED`；存在 `explained=0` → `NEEDS_REVIEW`。规则汇总写 `stream_batch_reconcile_summary`。
- 整体：三规则全 CONSISTENT → `CONSISTENT`；否则任一规则 NEEDS_REVIEW → `NEEDS_REVIEW`；否则 `EXPLAINED`。写 metrics `overallStatus`、`diffCount/explainedCount/unexplainedCount`。
- **attempt 状态：** 计算并写入成功即 `SUCCESS`（即使 NEEDS_REVIEW）；`--strict` 不改账本，只在写完后：`overallStatus==NEEDS_REVIEW` → 退出 1，否则 0。默认不带 strict 的退出 0（对账完成、差异可见）。前置/版本/计算异常 → attempt FAILED 退出 1。
- 不要把 `NEEDS_REVIEW` 当「流程成功就不管」：API/overview 明确返回，healthcheck 给 WARN（见 §8.4）；验收的受控用例用 `--strict`。
- `data_cutoff` 与 summary/diff 的 `observed_at` = `audit.observedAt`；metrics 的 `reconciledAt` = 本次执行时间；不把 `observedAt` 写成当前时间。

### 6.5 结果写入事务与指标

- 终态事务（成功路径）：① INSERT 3 条 summary；② INSERT 全部 diff；③ UPDATE attempt 为 `SUCCESS`、`data_cutoff=cutoffAt`、`finished_at`、`metrics_json`；④ UPDATE 逻辑 run 头。前置/版本/计算失败不进入这个事务，不写 summary/diff，按 §6.1 只写 attempt FAILED；异常回滚后 attempt FAILED `SPARK_JOB_FAILED`，退出 1。
- 成功 metrics：§3.5 的 RECONCILE_STREAM_BATCH schema（`ruleVersionCheck`、`firstLiveStartAt`、`rules`、`diffCount/explainedCount/unexplainedCount/overallStatus`、`cutoffAt/reconciledAt`、`auditAttemptId`）。
- metrics 的 `auditAttemptId` 必须引用本次读的**最新** AUDIT_FULL attempt；summary 的 `audit_attempt_id` 与之一致。若之后有新的 AUDIT_FULL，旧 summary 不动，重跑对账才使用新 audit。

---

## 七、只读 API 契约（`hakira-ledger-quant`，经 gateway 9000）

### 7.1 通用约定

- 前缀 `/quant/bigdata/b3`（`B3DailyController`，`@RequestMapping("/quant/bigdata/b3")`）；所有端点先 `QuantPermission.require(roles, "QUANT_VIEW")`，无权限 → `Result{resultCode:1,errorCode:"1000",errorInfo:"无权限: 需要权限 QUANT_VIEW（请重新登录以刷新权限）"}`。
- 统一 `Result<T>`：`{resultCode,errorCode,errorInfo,data}`；成功 `resultCode=0`；业务/参数错 `resultCode=1,errorCode="1000"`（沿用 B0 的错误码风格）；不存在/参数非法/跨日期 attempt 都返回 1000 文案，不返回 500。
- 时间输出 ISO-8601 带 `+08:00`（如 `2026-12-25T18:05:00.123+08:00`）；`tradeDate` 输入 `yyyy-MM-dd`。价格/量额等十进制字段按字符串（未知 = null，不用 0 填充）；计数为整数；`evidence`/`sourceRefs` 为 JSON 对象。
- `limit` 默认 20（快照 items 默认 100）；`limit` 范围 1–100（快照 items 1–500），越界或非整数 → 1000；`offset` 默认 0，<0 或非整数 → 1000；列表 `data` 同时返回 `limit/offset/total`（真实 `COUNT(*)`），空结果 `items=[]`、`total=0`、HTTP 200。仅这些有真实 SQL 分页的列表支持分页；不伪造分页。
- `attemptId` 省略时：取该 `tradeDate` 下对应 stage 的**最新 attempt**（按 attempt 数字最大，不论状态）；显式传入必须属于该 `tradeDate` 与 stage，否则 1000。不存在任何 attempt 时列表/摘要返回 200 空态。
- **无 HTTP 写接口**（无 POST/PUT/DELETE 路由，不触发/不重试/不修改）；写只能走主机 `b3-ops.sh`。所有读取只读。

### 7.2 `GET /quant/bigdata/b3/overview`

- 查询参数：`tradeDate`（必填）。权限 `QUANT_VIEW`。
- `data`：
  - `tradeDate`、`generatedAt`。
  - `stages[]`：固定三元素（顺序 `AUDIT_FULL`、`MARKET_QUALITY_SNAPSHOT`、`RECONCILE_STREAM_BATCH`）；每个有则给 `{stage,runId,attemptId,attempt,status,dataCutoff,startedAt,finishedAt,errorCode,errorMsg,metrics}`，无则 `{stage,status:"NOT_RUN"}`。
  - `audit`：最新 AUDIT_FULL attempt 的 `{attemptId,observedAt,ruleCount,dailyAnomalyCount,reconcileOnlyCount,byRule:[{ruleCode,ruleVersion,severity,deliveryClass,checkedCount,hitCount}]}`；无 attempt → null；从 attempt metrics/按 attempt 查 findings 得到，保持与列表一致。
  - `marketDaily`：最新 MARKET_QUALITY_SNAPSHOT attempt 的 `{attemptId,asOf,snapshotId,status,qualityStatus,rowCount,scopeCount,missingCount,snapshotReused,coverageScope,notFullMarket,isPoc,scopeCapturedAt}`；无 attempt → null；`status` 取输出 data_snapshot.status（无则 null），`qualityStatus` 取本次 attempt metrics.qualityOverall（manifest.qualityStatus 只在快照详情里作为不可变快照属性返回），其余计数取 metrics/sourceRefs。
  - `reconcile`：最新 RECONCILE_STREAM_BATCH attempt 的 `{attemptId,auditAttemptId,cutoffAt,overallStatus,diffCount,explainedCount,unexplainedCount,rules:[summary...]}`；无 successful summary → null。
- 该端点供 A3/FE-6 一个入口看三阶段概况；任何阶段缺/失败不 500，按空态/null 返回，原样给出 latest attempt 的 status/error。

### 7.3 `GET /quant/bigdata/b3/audit/findings`

- 参数：`tradeDate` 必填；`attemptId?`；`ruleCode?`（精确匹配）；`deliveryClass?`（`DAILY_ANOMALY|RECONCILE_ONLY`）；`limit?/offset?`。
- `data`：`{tradeDate,attemptId,attemptStatus,observedAt,items,limit,offset,total}`。无 attempt 时 `attemptId=null/attemptStatus=null/observedAt=null/items=[]/total=0`。
- `items[]`：`{findingId,runId,attemptId,tradeDate,observedAt,ruleCode,ruleVersion,ruleName,severity,deliveryClass,subjectType,subjectId,entityDate,detail,evidence,createdAt}`。例如 `{"subjectType":"TRADE_FILL","subjectId":"FILL-20261225-001"}`、`{"subjectType":"TRADE_ACCOUNT","subjectId":"SIM-001"}`；`subjectId` 是裸值，**不得**返回或存储 `TRADE_FILL:...` 前缀。按 `ruleCode ASC, subjectType ASC, subjectId ASC, findingId ASC` 稳定排序（测试锁定）；`total` 为应用相同过滤的真实 COUNT。
- 默认最新 attempt 包含全部 `deliveryClass`；「当日异常」由调用方/overview 区分 `DAILY_ANOMALY` 与 `RECONCILE_ONLY`，API 不隐藏任何一侧。非法 deliveryClass/未知 attempt → 1000。

### 7.4 `GET /quant/bigdata/b3/market-daily/{snapshotId}`

- 路径 `snapshotId`（必填）；参数 `limit?`（默认 100，1–500）、`offset?`。仅接受 `data_snapshot.snapshot_type='MARKET_QUOTE_DAILY'`；不存在或非该类型 → 1000「不是 MARKET_QUOTE_DAILY 快照/不存在」。
- `data`：`snapshotId,snapshotType,targetDate,asOf,rowCount,checksum,qualityStatus,status,runId,createdBy,createdAt,coverageScope,notFullMarket,isPoc,snapshotKind,scopeCapturedAt,scopeCount,missingCount,missingCodes,sourceRefs,lineage[],items[],limit,offset,total`。
- `items[]` 按 `code ASC`：`{code,eventId,quoteTime,fetchedAt,source,isPoc,stale,staleReason,visibleAt,isReplay,price,prevClose,changePct,volume,amount,high,low,limitUp,limitDown,halted,quoteMissing}`；通过 `market_daily_snapshot_item.event_id` join `market_quote_snapshot`；若缺失原行，item 返回 `quoteMissing=true` 且价格/时间等空值为 null（不编造、不 500、不隐藏该 item）。`total` = item 行数（真实 COUNT）。
- 新端点用对象字段 `sourceRefs`（B0 既有端点字段名 `sourceRefsJson` 保持不变）；`missingCodes` 从 `source_refs_json.missingCodes` 解析返回（无则 []）；`lineage[]` 沿用 B0 snapshot 详情的边模型。`status=FAILED` 的快照仍可只读查证据（API 标 `status=FAILED`，不得让前端误以为可消费）。

### 7.5 `GET /quant/bigdata/b3/reconcile/summary`

- 参数：`tradeDate` 必填、`attemptId?`。
- `data`：`{tradeDate,runId,attemptId,attemptStatus,auditAttemptId,cutoffAt,reconciledAt,overallStatus,diffCount,explainedCount,unexplainedCount,rules:[{ruleCode,ruleVersion,batchCount,streamCount,bothCount,batchOnlyCount,streamOnlyCount,explainedCount,unexplainedCount,overallStatus}]}`。
- 无 attempt 时 200 空态：`attemptId:null,attemptStatus:null,overallStatus:"NOT_RUN",rules:[],diffCount:0,explainedCount:0,unexplainedCount:0`。前置失败/无 summary 的 attempt：对应 attemptStatus/error 原样显示，`overallStatus:null`、`rules:[]`、三计数=0（不是 CONSISTENT）。

### 7.6 `GET /quant/bigdata/b3/reconcile/diffs`

- 参数：`tradeDate` 必填、`attemptId?`、`ruleCode?`、`explained?`（true/false）、`limit?/offset?`。
- `data`：`{attemptId,items,limit,offset,total}`；`items[]`：`{diffId,runId,attemptId,tradeDate,observedAt,ruleCode,ruleVersion,subjectType,subjectId,diffType,reasonCode,explained,explanation,evidence,createdAt}`；排序固定为 `ruleCode ASC, subjectId ASC, diffId ASC`（测试锁定）。
- 无 attempt/无 diff 时 200 空列表；未知 attemptId→1000；`explained` 非法→1000。

### 7.7 复用既有只读端点（不改其行为）

- `GET /quant/bigdata/pipeline-runs?pipelineDefinitionId=P3_B3_DAILY_LITE&tradeDate=T` 与 `/{runId}`：三阶段逻辑 run + attempts + `metrics_json`；这是完整账本明细。
- `GET /quant/bigdata/quality?dataset=MARKET_QUOTE_DAILY&targetDate=T`：逻辑 run 最新质量 7 行；`GET /quant/bigdata/snapshots?type=MARKET_QUOTE_DAILY&tradeDate=T` 与 `/{snapshotId}`：manifest/lineage。
- 这些端点由既有 `BigDataController` 提供，B3 不修改其参数、返回字段或权限；只新增 dataset/snapshot_type/pipelineDefinitionId 枚举值与 5 个 `/b3/**` 端点。

### 7.8 响应示例（overview，节选）

```json
{
  "resultCode": 0,
  "errorCode": null,
  "errorInfo": null,
  "data": {
    "tradeDate": "2026-12-25",
    "generatedAt": "2026-12-25T19:00:00.000+08:00",
    "stages": [
      {"stage": "AUDIT_FULL", "runId": "QPR-20261225-AUDIT_FULL", "attemptId": "QPA-20261225-AUDIT_FULL-0001", "attempt": 1, "status": "SUCCESS", "dataCutoff": "2026-12-25T18:05:00.000+08:00", "metrics": {"ruleCount": 8, "totalHits": 2, "dailyAnomalyHits": 2, "reconcileOnlyHits": 0}},
      {"stage": "MARKET_QUALITY_SNAPSHOT", "runId": "QPR-20261225-MARKET_QUALITY_SNAPSHOT", "attemptId": "QPA-20261225-MARKET_QUALITY_SNAPSHOT-0001", "attempt": 1, "status": "SUCCESS", "dataCutoff": "2026-12-25T18:00:00.000+08:00", "metrics": {"qualityOverall": "WARN", "rowCount": 1}},
      {"stage": "RECONCILE_STREAM_BATCH", "runId": "QPR-20261225-RECONCILE_STREAM_BATCH", "attemptId": "QPA-20261225-RECONCILE_STREAM_BATCH-0001", "attempt": 1, "status": "SUCCESS", "dataCutoff": "2026-12-25T18:05:00.000+08:00", "metrics": {"overallStatus": "EXPLAINED"}}
    ],
    "audit": {"attemptId": "QPA-20261225-AUDIT_FULL-0001", "ruleCount": 8, "dailyAnomalyCount": 2, "reconcileOnlyCount": 0, "byRule": []},
    "marketDaily": {"attemptId": "QPA-20261225-MARKET_QUALITY_SNAPSHOT-0001", "snapshotId": "SNP-MARKET_QUOTE_DAILY-20261225-1798192800000", "status": "PUBLISHED", "qualityStatus": "WARN", "rowCount": 1, "scopeCount": 8, "missingCount": 7, "snapshotReused": false, "coverageScope": "WATCH_UNIVERSE", "notFullMarket": true, "isPoc": true, "scopeCapturedAt": "2026-12-25T18:05:00.123+08:00"},
    "reconcile": {"attemptId": "QPA-20261225-RECONCILE_STREAM_BATCH-0001", "auditAttemptId": "QPA-20261225-AUDIT_FULL-0001", "overallStatus": "EXPLAINED", "diffCount": 1, "explainedCount": 1, "unexplainedCount": 0, "rules": []}
  }
}
```
（示例编号/数值仅示意字段，非验收期望；实际 `dailyAnomalyCount` 等按数据而定。）

---

## 八、运维脚本、配置、健康检查与切换

### 8.1 `scripts/b3-ops.sh` + `scripts/b3_ops.py`

与 `bigdata-ops.sh` 同风格（`set -euo pipefail`、仓库根定位、`docker compose`/`docker exec`、不硬编码新密码、`triggered_by` 默认 `$USER`）；Python 仅用标准库（与现有脚本一致，不加包依赖）。环境变量沿用 `MYSQL_CONTAINER`、`MYSQL_USER`、`MYSQL_PASS`、`HAKIRA_DB_NAME`（默认 `hakira_ledger_dev`）；新增可选 `SPARK_JOB_SERVICE`（默认 `spark-job`）；不使用 `FLINK_REST_URL`。

| 子命令 | 参数 | 动作 / 退出 |
|---|---|---|
| `audit-full` | `--trade-date T`、`--triggered-by` | 调 `DailyFullAuditJob`；透传 0/1/3；参数错 2。 |
| `market-quality` | `--trade-date T`、`--as-of ISO`（可选）、`--triggered-by` | 调 `DailyMarketQualityJob`；缺省 as-of 在作业拿到锁后冻结；透传 0/1/3；参数错 2。 |
| `reconcile` | `--trade-date T`、`--strict`（布尔，可 `--strict=false`）、`--triggered-by` | 调 `DailyReconcileJob`；透传 0/1/3（`--strict` 的 1 是业务差异非失败）；参数错 2。 |
| `daily` | `--trade-date T`、`--as-of ISO`（可选）、`--triggered-by` | 按 `audit-full → market-quality → reconcile` 顺序调用；无 `--as-of` 时在本命令启动冻结一次并传 `market-quality`；任一步非 0 立即返回该码。**不调用 B0 daily-close**，不传 `--strict`（调用方需 strict 请分开调 reconcile）。 |
| `status` | `--trade-date T`（可选） | 只读打印最近 B3 runs/attempts/关键 metrics（SQL）；无写。 |
| `cutover-status` | — | 只读打印 5 条旧 `audit_rule.enabled`、最近一次 `AUDIT_FULL` 成功尝试/观察时间；不自动切换。 |

**Spark 调用模板（不新增 compose 服务）：**

```text
docker compose --profile jobs run --rm spark-job \
  /opt/spark/bin/spark-submit --master local[2] \
  --class com.hakira.ledger.spark.job.DailyFullAuditJob \
  --conf spark.ui.enabled=false --conf spark.sql.session.timeZone=Asia/Shanghai \
  /opt/spark/jars/hakira-ledger-spark-job.jar \
  --tradeDate 2026-12-25 --triggeredBy ops
```
- 每次调用前检查 jar 存在；**改代码后必须 `docker compose --profile jobs build spark-job`**（Dockerfile 是 COPY jar，不是 mount；不重建会跑旧 jar）。脚本不自动 build/不自动改 schema；缺前置时打印下一步并以 1/2 退出。
- 宿主 cron（仅运维临时选择，不随仓库提交）调用前须确认 T 日业务/行情数据就绪；`daily` 不探测/不等待。正式调度与就绪编排归 A3，B3 只提供 CLI。
- `b3-ops.sh` 不接受 `--run-mode BACKFILL`（v1.1）；不提供触发 HTTP；不调用 B1/B2 的 ops 写入口。`--strict=false`/布尔解析与 B0 的 BOOL_FLAGS 同风格。
- `b3_ops.py` 的 `mysql()`/`sql_str()` 模式参考 `bigdata_ops.py`；只读 `status`/`cutover-status` 绝不 `UPDATE`；写账本只由 Spark 作业执行。

### 8.2 环境/配置/部署

- 无新增环境变量必选项、无新密钥、无新 compose service/volume/topic。Spark 用现有 `spark-job` 的 `HAKIRA_DB_URL`（含 `useSSL=false&serverTimezone=Asia/Shanghai`）、`HAKIRA_DB_USER/PASSWORD`、`TZ=Asia/Shanghai`。
- 迁移登记 `scripts/db-init.sh`（phase42 后）；镜像构建 `docker compose --profile jobs build spark-job`，quant 重建（含新 controller jar）按既有流程；不新增常驻容器，`docker compose ps` 仍 17。
- 现有 B0/B1/B2 服务/作业无需 downtime；B3 只读引用它们。部署顺序建议：phase43 迁移 → 重建 quant/重启 quant → 重建 spark-job → 直接执行一次 `b3-ops.sh audit-full/market-quality/reconcile` 或 `daily` 冒烟。

### 8.3 回退

- 功能回退：停止调用 `b3-ops.sh`（无后台服务）；需要撤 quant API 时回退 quant 镜像/代码；B0/B1/B2 不受影响；回退 Spark 代码要重建 spark-job。
- 数据：新表与共享账本中的 B3 行保留（不自动 DROP/清空）；不删除旧行。清理必须用户确认、备份后手工。旧调度开关回滚见 §8.5。
- 旧 `audit_finding`/旧调度在本阶段默认不动（只有影子期后用户验收通过才按 §8.5 改 5 条）；不改 B1/B2 代码，因此无需回退 B1/B2。

### 8.4 `scripts/docker-healthcheck.py` 增量（只读）

在既有检查之后追加，不改变原 17 容器/B0/B1/B2 断言与退出语义；不写库、不重试、不解锁：

1. **找 T\*：** 只读查 `SELECT MAX(trade_date) FROM quant_pipeline_run WHERE pipeline_definition_id='P3_B3_DAILY_LITE'`。无记录 → 输出 WARN「B3 daily has no recorded run yet（无内建调度）」，不使 healthcheck 失败（不因周末/未跑误报）。
2. **API：** 用现有 admin 登录 token 调 `GET /quant/bigdata/b3/overview?tradeDate=<T*>`，要求 HTTP 200 且 `resultCode==0`；若 T* 存在，调 `GET /quant/bigdata/b3/reconcile/summary?tradeDate=<T*>` 也要求 200。无 T* 时可挑选一个已有 B3 的最近日期/跳过（WARN）；不因 404/空态失败。
3. **最新阶段状态：** 对 T* 的 3 个 stage 按 `attempt DESC LIMIT 1`：任一最新 attempt 为 `FAILED` → FAIL（输出 stage/attemptId/errorCode）；缺失 stage → WARN；最新为 RUNNING 且 `started_at` 已超过 30 分钟但 `SELECT IS_USED_LOCK('hakira:b3:daily:<T*>')` 为 NULL → FAIL「orphaned attempt，同 T 重跑可收口」；若锁仍被持有 → 视为运行中（>30 分钟打 WARN，不误判）；RUNNING 较短且无锁 → WARN。
4. **对账：** 最新 `RECONCILE_STREAM_BATCH` attempt 的 summary 若 `unexplainedCount>0` / any `NEEDS_REVIEW` → WARN「流批差异需人工查证」（默认不失败；可选 `--b3-strict-reconcile` 才 FAIL——待确认）。`EXPLAINED` 不报错（差异已解释）。
5. **跳过信息：** 最新 attempt `SKIPPED`（`NON_TRADING_DAY`/`WATCH_SCOPE_EMPTY`）视为正常，不因 skip 判失败。
6. **不新增日志扫描对象：** Spark one-shot 运行日志随命令输出，没有常驻容器；以账本/API 为准。healthcheck 仍不自动重跑/不自动修数。

### 8.5 旧规则开关切换 runbook（验收后人工；非自动化）

**前置：** B3 AC-01~16 通过、影子期核对无意外、备份数据库、用户/Lead 批准；B1 的 3 条按 B1 自己的 §8.5 处理，B3 不代替。

```sql
-- 备份后人工执行；仅 B3 自有的 5 条；不改旧 finding 数据；B1 接管的 3 条不动
UPDATE hakira_ledger_dev.audit_rule SET enabled = 0
 WHERE rule_code IN ('VOUCHER_WITHOUT_FILL','CROSS_PERIOD','DUPLICATE_VOUCHER',
                     'COST_MISMATCH','CASH_MISMATCH');
-- 回滚：把上述 rule_code 的 enabled 改回 1
```
- 切换前 `bash scripts/b3-ops.sh cutover-status` 记录 5 条当前 flags 与最近 AUDIT_FULL 成功；切换后旧 `audit_finding` 对 5 条不再新增，但旧行保留且旧接口仍可读。
- B3 执行不读旧 flags：切不切都不影响 B3 全量审计的 8 条目录；这是有意设计。不修改 `audit_run` 旧收据；全局 `audit.rule.enabled` 停旧调度/清理 `audit_run` 暂不做（见 §11 开放项）。
- B1 接管的 3 条若尚未按 B1 cutover 关闭旧调度，旧 `audit_finding` 仍可能新增（B1 规则与 B3 证据并存）；这是 B1 的遗留，不是 B3 自动接管对象。

---

## 九、测试设计与验收证据

### 9.1 单元测试清单（不依赖 Docker 的优先）

| 测试类（建议） | 断言要点 |
|---|---|
| `B3CalendarGuardTest` | 覆盖内开市行 → 继续；覆盖内无行/`is_open=0` → SKIPPED NON_TRADING_DAY；空日历/超 `MAX(trade_date)` → FAILED CALENDAR_NOT_COVERED；T>today → FAILED TRADE_DATE_IN_FUTURE；优先顺序锁死 |
| `FullAuditCatalogTest` | 固定 8 条、code/version/severity/deliveryClass/subjectType 精确；3 个 RECONCILE_ONLY 与 5 个 DAILY_ANOMALY 不串；`CASH_MISMATCH=2.0`；无 `audit_rule` 读取依赖 |
| `FullAuditRulesTest` | Spark `local[1]` 小夹具逐条断言：`BIG_AMOUNT` 边界 `==1000000` 命中；`FILL_WITHOUT_VOUCHER`/`VOUCHER_WITHOUT_FILL` 双向；`CROSS_PERIOD` 同月不命中/跨月命中；`DUPLICATE_VOUCHER` 含 NULL 组；`COST_MISMATCH` 全局差额 0.005 边界；`CASH_MISMATCH@2.0` 辅助维度账户、无 TRADE_ACCOUNT 行 fallback 归 SIM-001、多账户不会用全局余额重复报；所有 finding `subject_type` 独立且 `subject_id` 为裸值（`TRADE_FILL`/fillId、`TRADE_ACCOUNT`/accountId、`JOURNAL_ENTRY`/voucherNo、`(NULL)`、`GLOBAL`，无前缀） |
| `MarketQualityRulesTest` | 7 条规则状态/计数/边界：asOf 下界/上界、空切片、覆盖缺失、字段各非法条件、null price 允许、stale、来源缺失/degraded、同 as-of scope 元数据不同（SNAPSHOT_SCOPE_CHANGED 门，不走 reproducibility FAIL）、元数据相同 checksum 不同（repro FAIL）；overall FAIL>WARN>PASS |
| `MarketDailySelectorTest` | 切片必须 `visible_at<=asOf`；同 code 按 `quote_time DESC, visible_at DESC, event_id DESC` 确定性选一；缺失集 = scope - selected；**v2 canonical checksum** 含 scopeCodes（升序）/missingCodes（升序）/selected（code 升序）/口径版本，与手算一致；selected 不变但 scope 增/删一个 code → checksum 变且 metadata 比较拒绝复用；canonical JSON 排序不影响结果 |
| `ReconcileClassifierTest` | 三规则每 reason_code 的触发条件/优先级/explained 值；`UNEXPLAINED` 只在无分类时；summary 的交集/差集计数；overall CONSISTENT/EXPLAINED/NEEDS_REVIEW；`--strict` 退出语义（纯函数）；orderEvents 只取 canonical `is_replay=0`、skipped 只取 `is_replay=0` 的 alert_eval_skip；纯 replay canonical 无 live alert → `REPLAY_ONLY_EVENT`；subject_type+裸 subject_id 才相交 |
| `B3OpsCliTest`（可选纯 Python） | 参数解析、缺省 as-of、`daily` 顺序与遇错即停、退出码映射、`--strict` 透传；不启动 Docker |
| quant `B3DailyQueryServiceTest` / `B3DailyControllerTest` | overview/字段映射（含 `marketDaily.scopeCapturedAt` 与来自 metrics 的 `qualityStatus`）；latest attempt vs explicit attempt；缺省空态；limit/offset/total；findings filters 且 `subjectType` 独立、`subjectId` 裸值无前缀；diffs 的 `explained=false`；错误 attempt/日期/类型 → 1000；无权限 1000 文案；无写路由 |

### 9.2 集成/验收约定与命令环境

- **不执行任何业务写接口**（凭证保存/提交/审核/冲销/作废/委托/成交/持仓/关注等）；不调用交易、entry 写 API；自动化只做 B3 的只读作业/接口验证和白名单内写入。
- 首选在 dev 现有数据上执行只读 B3 流程（B3 只写允许的新表/账本）；需要构造质量 FAIL/差异/空关注域时，用**隔离库或 `TEST-` 夹具**（直接 SQL 或 B2/B1 已有的合成事件测试方法；不改历史数据）。不改业务表；测试夹具记录名称/日期，保留证据；清理需用户确认并备份。
- 命令基线（需先构建/迁移）：`docker compose --profile jobs build spark-job`；`bash scripts/db-init.sh --env dev`；quant 重建/重启使新 API 生效；示例：
  `T=2026-12-25`（开市日；验收也可用其他已有夹具交易日）、`AS_OF` 用实际 `now` 且不早于 T；token 通过既有 admin 登录获得。
- 读接口示例：`curl -s -H "Authorization: Bearer $TOKEN" "http://localhost:9000/quant/bigdata/b3/overview?tradeDate=$T"`；DB 断言用 `docker exec hakira_ledger_mysql mysql -uroot -proot -N -B hakira_ledger_dev -e "..."`（或既有脚本 helper）。`$T`/`$AS_OF` 按实际替换；示例中的日期/数值仅示意。

### 9.3 AC-01~16：命令与断言（对应总体设计 §10）

**AC-01 全量审计 8 条覆盖与 5+3 分流**
```bash
bash scripts/b3-ops.sh audit-full --trade-date $T --triggered-by tester
# 断言（API 或 SQL）：最新 AUDIT_FULL attempt=SUCCESS；metrics.ruleCount=8、dailyAnomalyHits+reconcileOnlyHits=totalHits；
# 8 个 rules[] 完整且顺序固定；daily audit findings 每条 deliveryClass ∈ {DAILY_ANOMALY,RECONCILE_ONLY}；
# 每条 finding：subject_type 独立（TRADE_FILL/TRADE_ACCOUNT/TRADE_VOUCHER_LINK/JOURNAL_ENTRY/GLOBAL）、
#   subject_id 是裸值（fillId/accountId/voucherNo/'(NULL)'/GLOBAL，无 TYPE: 前缀），可与 B1 subject_id 直接相等相交；
# COUNT(findings 按 rule) == metrics.rules[*].hitCount；旧 audit_finding 前后行数/内容和 checksum 不变。
```
**AC-02 `CASH_MISMATCH@2.0` 账户口径**
```bash
# 夹具（隔离库）：A 账户 cash_total 与该户 1002 辅助维度净额差 0.01；B 账户相等；一条无辅助维度 1002 行按 SIM-001 回退；
bash scripts/b3-ops.sh audit-full --trade-date $T --triggered-by tester
# 断言：A 命中 CASH_MISMATCH@2.0（subject_type=TRADE_ACCOUNT、subject_id=A，裸值）；B 不命中；SIM-001 按现有口径计算；
#   无 TRADE_ACCOUNT 辅助维度的 1002 行按 fallback 归 SIM-001（记录该风险，不据此臆断真实归属）；
# evidence 含 cashTotal/ledger1002/diff/accountingBasis；不出现旧全局 1002 对每个账户的重复误报；
# 旧 audit_finding 的 CASH_MISMATCH 行原样保留（不改不删）。dev 只读参照：旧 4 条、2.0 0 条（非正式断言）。
```
**AC-03 审计重复执行与历史不变**
```bash
bash scripts/b3-ops.sh audit-full --trade-date $T --triggered-by tester
# 保存 attempt1 findings 行/各字段与 metrics，再执行一次同命令
bash scripts/b3-ops.sh audit-full --trade-date $T --triggered-by tester
# 断言：最新 attempt=2；attempt1 的 findings/diff/metrics 完全不变；attempt2 的 finding 唯一键无重复；
# 数据未变时两次 hit set 与 metrics counts 相等；quant_pipeline_run.attempt=2、current_attempt_id=attempt2。
```
**AC-04 日历/非交易日/未来日**
```bash
bash scripts/b3-ops.sh daily --trade-date 2026-12-27 --triggered-by tester   # 覆盖内无开市行
# 断言：exit 0；三阶段均为 SKIPPED、errorCode=NON_TRADING_DAY；无 findings/snapshot/quality/diff。
bash scripts/b3-ops.sh audit-full --trade-date 2026-12-28 --triggered-by tester   # T>today（以实际今天为准选择）
# 断言：exit 1；FAILED TRADE_DATE_IN_FUTURE；无结果。
# 隔离夹具把 MAX(market_calendar.trade_date) 缩到 T 之前（T≤今天）：断言 CALENDAR_NOT_COVERED、exit 1、非 SKIPPED。
```
**AC-05 同 T 并发锁**
```bash
# 夹具：用独立 MySQL 会话 SELECT GET_LOCK('hakira:b3:daily:'+T,0) 持锁（或并发启动两个作业），再执行：
bash scripts/b3-ops.sh audit-full --trade-date $T --triggered-by tester; echo $?   # 期望 3
# 断言：输出 LOCK_BUSY；此期间 quant_pipeline_run_attempt 不新增；不改任何行；释放锁后同命令成功新建 attempt；
# 正常完成后 SELECT IS_USED_LOCK('hakira:b3:daily:'+T) 为 NULL。
```
**AC-06 崩溃孤儿恢复**
```bash
# 隔离夹具：保留一条本 pipeline/T 的 RUNNING 旧 attempt（或实际 kill 一次运行中 spark-job），确保该 T 无锁；
bash scripts/b3-ops.sh audit-full --trade-date $T --triggered-by tester
# 断言：旧 attempt→FAILED ORPHANED_ATTEMPT + finished_at，旧 metrics/findings 不变；新 attempt SUCCESS；
# 该 T 不再有 RUNNING 残留；逻辑 run 指向最新 attempt。
```
**AC-07 行情质量与日终快照成功**
```bash
bash scripts/b3-ops.sh market-quality --trade-date $T --as-of $AS_OF --triggered-by tester
# 断言：attempt SUCCESS；dataset=MARKET_QUOTE_DAILY 有 7 条质量结果（/quality 可查）；
# data_snapshot type=MARKET_QUOTE_DAILY、as_of=$AS_OF、status∈PUBLISHED、quality_status=PASS|WARN；row_count=selected code 数；
# 每个 item 的 code/event_id 来自 visible_at≤asOf 且 trade_date=T 的 market_quote_snapshot；每 code 恰一条；
# source_refs 与 overview.marketDaily 有 coverageScope=WATCH_UNIVERSE、notFullMarket=true、isPoc、scopeCount/missingCount/scopeCapturedAt；
# source_refs 含 checksumVersion=MARKET_QUOTE_DAILY_CHECKSUM_V2、qualityRulesVersion=MARKET_QUOTE_DAILY_QUALITY_V1；v2 checksum 按 §5.4 规范可重算（含 scope/missing/selected）；
# data_lineage 有三边（SNAPSHOT DERIVED_FROM RUN；SNAPSHOT AGGREGATES MARKET_QUOTE_SNAPSHOT；QUALITY CHECKS SNAPSHOT）。
```
**AC-08 快照复跑幂等 + 同 asOf 边界/scope 变更**
```bash
bash scripts/b3-ops.sh market-quality --trade-date $T --as-of $AS_OF --triggered-by tester   # 记 snapshot_id/m1
bash scripts/b3-ops.sh market-quality --trade-date $T --as-of $AS_OF --triggered-by tester
# 断言：attempt 递增；snapshot_id 相同、data_snapshot 行数不增；metrics.snapshotReused=true；items/checksum 不变；
# 再向隔离库插入同 T 但 visible_at > $AS_OF 的新 quote，重跑同 $AS_OF：新 quote 不进入 items/snapshot；旧快照行/items 字节级不变。
# --- 同 asOf 关注域变更（selected 不变）---
# 隔离夹具：加入一个当前不在 scope 且 T 日无报价的 code 到手工关注（不改 positions/selected）；记录旧 snapshot_id/checksum/scopes：
bash scripts/b3-ops.sh market-quality --trade-date $T --as-of $AS_OF --triggered-by tester; echo $?   # 1
# 断言：attempt FAILED SNAPSHOT_SCOPE_CHANGED；旧 snapshot/checksum/items/source_refs 完全不变；不新插 data_snapshot；不能复用旧快照；
# 删除该手工关注 code 使 scope 恢复后，同 $AS_OF 再跑：成功复用旧 snapshot（snapshotReused=true，无新快照）；
# 再在隔离夹具中删除一个当前 scope 内的手工关注 code（非持仓、T 日无报价）：同 $AS_OF 亦 FAILED SNAPSHOT_SCOPE_CHANGED（增/删都拒绝同 asOf）；恢复夹具。
```
**AC-09 新 asOf（scope 变更后）与质量失败阻断**
```bash
# 重新制造 scope 变更夹具（同 AC-08：同 T 增/删一个手工关注 code，保持 selected 不变）；用新 asOf 重跑：
bash scripts/b3-ops.sh market-quality --trade-date $T --as-of $AS_OF_2 --triggered-by tester
# 断言：新 snapshot_id 生成（scope 变化不能被同 asOf 复用）；新 source_refs.scopeCodes/missingCodes/checksum 反映新 scope，旧 PUBLISHED/items 不变；恢复夹具。
# 另外：隔离夹具：一个 T/asOf1 的新快照含字段非法（如 high<low），另一边有合法旧 PUBLISHED；另用合法数据生成新的 asOf2 快照。
bash scripts/b3-ops.sh market-quality --trade-date $T_BAD --as-of $AS_OF_1 --triggered-by tester; echo $?  # 1
# 断言：MARKET_FIELD_VALID FAIL；attempt FAILED QUALITY_GATE_FAILED；新 data_snapshot status=FAILED、quality_status=FAIL；不是 PUBLISHED；
bash scripts/b3-ops.sh market-quality --trade-date $T_BAD --as-of $AS_OF_1 --triggered-by tester; echo $?  # 1
# 断言：SNAPSHOT_ASOF_FAILED；旧 FAILED 快照/质量不被覆盖；
bash scripts/b3-ops.sh market-quality --trade-date $T_GOOD --as-of $AS_OF_2 --triggered-by tester
# 断言：新 asOf2 生成新 snapshot_id；旧 PUBLISHED 快照/items/checksum 不变；新合法快照可 PUBLISHED。
```
**AC-10 WARN 不阻断 + 空范围 + scope 变化**
```bash
# 夹具：关注域部分无行情/有 stale/来源 degraded 或状态缺失 -> 质量对应 MEDIUM WARN，attempt SUCCESS，快照 PUBLISHED/WARN；
# null price 行不作为 FIELD_VALID 失败，仍可入选；
# 隔离夹具清空有效 watch/positions：market-quality -> attempt SKIPPED WATCH_SCOPE_EMPTY、exit 0，无新 data_snapshot/质量/items；
# scope 增/删导致的 missingCount/覆盖 WARN 变化只在新 asOf 快照/质量里生效；同 asOf 仍报 SNAPSHOT_SCOPE_CHANGED 且旧快照的 scope/missing/quality 不变；
# 输出始终含 isPoc/source/coverageScope/notFullMarket/scopeCapturedAt；无误称全市场或收盘价字段。
```
**AC-11 流批一致受控集合**
```bash
# 夹具：T 日可控 B1 LIVE occurrence 与 AUDIT_FULL 命中三条规则的对象集完全一致（覆盖 BIG_AMOUNT/FILL_WITHOUT_VOUCHER/NEGATIVE_CASH）；
bash scripts/b3-ops.sh reconcile --trade-date $T --strict --triggered-by tester; echo $?   # 0
# 断言：3 条 summary；batchCount=streamCount=bothCount、all diff=0、overallStatus=CONSISTENT；
# 两边 subject_type 独立且 subject_id 都是裸值（如 TRADE_FILL/fillId、TRADE_ACCOUNT/accountId），直接 equality 能相交（无前缀）；
# metrics.unexplainedCount=0；--strict exit 0；attempt SUCCESS；summary.audit_attempt_id=最新 AUDIT_FULL attempt（且为 SUCCESS）。
```
**AC-12 流批差异可解释**
```bash
# 夹具：FILL_WITHOUT_VOUCHER 的全部相关 ORDER_FILLED 事件 visible_at 都在 cutoff-120s 内且未命中（GRACE_PENDING）；
# BIG_AMOUNT stream-only 但当前 fill.amount<1000000（STATE_CHANGED_AFTER_STREAM）；
# NEGATIVE_CASH batch-only 账户无 ORDER_FILLED 事件（EVENT_TRIGGERED_ONLY）；可另造 BATCH_ONLY before live start；
# REPLAY_ONLY_EVENT：live job 已启动；该 T 的 fill 只有 canonical is_replay=1 的 ORDER_FILLED（无 live canonical 事件/无 live alert），
#   断言 reason=REPLAY_ONLY_EVENT（不是 NO_ORDER_FILLED_EVENT/STREAM_LIVE_NOT_STARTED，不冒充 live 触发）；replay skip 也不计入；
bash scripts/b3-ops.sh reconcile --trade-date $T --strict --triggered-by tester; echo $?   # 0
# 断言：每条 diff 有合法 reason_code/explanation/evidence；对应 explained=1；overallStatus=EXPLAINED；unexplainedCount=0；
# summary 计数一致；B1 realtime_alert/alert_occurrence 未被修改；--strict exit 0。
```
**AC-13 未解释差异与严格模式**
```bash
# 夹具：live 事件（after firstLiveStart、已过宽限、规则版本匹配）但 B1 无告警/无 skip -> diff；
bash scripts/b3-ops.sh reconcile --trade-date $T --triggered-by tester; echo $?   # 0（差异可见）
# 断言：UNEXPLAINED/explained=0；rule/overall NEEDS_REVIEW；unexplainedCount≥1；attempt 仍 SUCCESS；输出 result/total 正确；
bash scripts/b3-ops.sh reconcile --trade-date $T --strict --triggered-by tester; echo $?   # 1
# 断言：账本/差异不被 strict 改写；不写 B1 告警/业务表；--strict 仅退出码 1。
```
**AC-14 运行账本与只读 API**
```bash
curl -s -H "Authorization: Bearer $TOKEN" "http://localhost:9000/quant/bigdata/b3/overview?tradeDate=$T"   # resultCode=0, 三 stage
curl -s -H "Authorization: Bearer $TOKEN" "http://localhost:9000/quant/bigdata/b3/audit/findings?tradeDate=$T&limit=2&offset=0"
curl -s -H "Authorization: Bearer $TOKEN" "http://localhost:9000/quant/bigdata/b3/audit/findings?tradeDate=$T&attemptId=<旧 attemptId>"
curl -s -H "Authorization: Bearer $TOKEN" "http://localhost:9000/quant/bigdata/b3/reconcile/summary?tradeDate=$T"
curl -s -H "Authorization: Bearer $TOKEN" "http://localhost:9000/quant/bigdata/b3/reconcile/diffs?tradeDate=$T&explained=false&limit=20&offset=0"
curl -s -H "Authorization: Bearer $TOKEN" "http://localhost:9000/quant/bigdata/b3/market-daily/<snapshotId>?limit=100&offset=0"
curl -s -H "Authorization: Bearer $TOKEN" "http://localhost:9000/quant/bigdata/pipeline-runs?pipelineDefinitionId=P3_B3_DAILY_LITE&tradeDate=$T"
# 断言：三阶段 run/attempt 和 metrics 可见；latest 与显式 attemptId 历史都正确；过滤/total/limit/offset 真实；
# findings.subjectType 独立、subjectId 裸值无前缀；overview.marketDaily 含 scopeCapturedAt；
# 质量展示语义：overview.marketDaily.qualityStatus=最新 attempt metrics.qualityOverall；market-daily/snapshots 详情 qualityStatus=manifest（旧 PUBLISHED 复用不更新）；
# 无记录日/无结果列表返回 200 且空态；未知/跨日期 attempt → 1000；无写路由。
```
**AC-15 权限与只读/范围不变量**
```bash
# 无 QUANT_VIEW 的用户调 /quant/bigdata/b3/overview → resultCode=1,errorCode=1000；持 QUANT_VIEW（admin）→ 200。
# 执行三阶段前对业务表/旧审计/旧告警/旧事件/既有 data_snapshot 记录 CHECKSUM TABLE（或行数+业务关键列 hash）；
bash scripts/b3-ops.sh daily --trade-date $T --triggered-by tester
# 断言：上述业务/旧表 checksum 不变；只有白名单新表/共享账本行变化（新 B3 dataset/snapshot type 或 ledger stage）；
# 未写入 realtime_alert/alert_occurrence/audit_finding/stream_event_record；
# API/DB 输出始终有 isPoc/coverageScope=WATCH_UNIVERSE/notFullMarket=true；docker compose ps 仍 17。
```
**AC-16 回归、运维入口与 healthcheck**
```bash
docker compose ps --status running   # 17 个常驻服务；B0/B1/B2 作业/健康检查既有部分通过
python3 scripts/docker-healthcheck.py --since 10m
# 断言：无 B3 记录时 healthcheck 仅 WARN 不 FAIL；本 T 最新 B3 FAILED 时 FAIL；RUNNING 且锁未持超过 30 分钟 FAIL；
# 对账全为 EXPLAINED 时不误报，NEEDS_REVIEW WARN；既有 B0/B1/B2 检查/17 容器断言不破坏。
bash scripts/b3-ops.sh daily --trade-date $T --triggered-by tester   # 0；顺序三阶段；日志有各自 attemptId
bash scripts/b3-ops.sh audit-full --trade-date $T --run-mode BACKFILL; echo $?   # 2（v1.1 拒绝）
bash scripts/ci-local.sh && bash scripts/doc-lint.sh
# 断言：ci-local 通过（含新 Spark 单测）；doc-lint 0 error（Lead 登记 INDEX/测试报告前可有未登记 warning）；无新增持续 ERROR。
```

> 上列 `$T`、`$AS_OF`、`T_BAD/T_GOOD`、`$TOKEN` 为实际验收变量/夹具占位；目标/场景与总体设计 AC-01~16 一一对应。验收时若使用 dev 既有数据，先只读核对实际范围/数量；不要将 2026-12-27 周日测试快照当作交易日验收。

---

## 十、实施顺序、回退与风险

### 10.1 实施顺序（每步可独立验证）

1. 备份；新增 `phase43_daily_audit_quality_reconcile.sql`、登记 `db-init.sh`；连续执行两次幂等；旧表 checksum 不变。
2. Spark 公共：`B3CalendarGuard`、attempt 开立/孤儿收口/锁 helper、时间/JSON；单测 + DB 夹具验证锁冲突/孤儿/日历。
3. `DailyFullAuditJob` + 8 条规则目录/谓词/SQL（含 `CASH_MISMATCH@2.0`、全局 `COST_MISMATCH`） + findings 事务；AC-01~06。
4. `DailyMarketQualityJob`：关注域/切片/选择/checksum/7 质量规则/快照/items/lineage；AC-07~10。
5. `DailyReconcileJob`：规则版本校验/两侧集合/原因分类/summary/diff/`--strict`；AC-11~13。
6. `hakira-ledger-quant` 新 `b3` 包（controller/service/mapper/dto）+ 单测；AC-14/15。
7. `scripts/b3-ops.sh` + `b3_ops.py`、healthcheck 增量、`ci-local.sh` py_compile；整套 AC-01~16 证据；Lead 写 API-DOCUMENT/INDEX/测试报告并决定是否执行影子 cutover。

- 实现中不得顺手改 B0/B1/B2 语义；新增字段/索引不得改旧表。若发现旧 B0 `data_quality_result`/`data_snapshot` 行为与本设计冲突，先停下来升设计版本，不静默绕开。

### 10.2 回退与清理

- 功能回退：停 `b3-ops.sh` 调用；回退 quant 镜像/代码与 Spark 代码并重建 `spark-job` 镜像；B0/B1/B2 作业不需停。
- 数据：不自动 DROP 新表、不删旧 B3 结果/账本/快照（保留证据）；如确需清理，用户确认 + 备份 + 人工。
- 旧调度 flags：若已按 §8.5 切换，回滚 `enabled=1`；B3 findings 不删；B1 cutover 独立回滚。

### 10.3 详细设计级补充风险与实现约束（其余承接总体设计 §13）

| 项 | 约束/缓解 |
|---|---|
| Spark SQL 与 MySQL 方言 | 规则谓词以「逻辑 SQL」给出，需保证 Spark SQL 等价：月份比较用 `YEAR*100+MONTH`（不用 MySQL 专用 `DATE_FORMAT('%Y%m')`）；聚合比较改写为子查询避免 `FROM DUAL`；单测必须验证与 MySQL 手算一致（尤其 `CASH_MISMATCH@2.0`） |
| 驱动 collect 结果规模 | B3-lite 假设结果集小；`daily_audit_finding` 可能随历史异常增大，需在压测后决定是否改为 Spark 写/分页；当前不做投机性写入方案 |
| 跨表读取一致性 | 运行中业务写入可能混合读取；记录 observedAt、在低写入窗口运行、结果可按新 attempt 重跑；不承诺 serializable / 历史复算 |
| CASH 无辅助维度行 fallback 风险 | `COALESCE(aux.value_code,'SIM-001')` 与现有账簿一致，但非 SIM-001 的缺维度历史行会被记到 SIM-001（可能误报+漏报）；当前只读 4 账户相等非普遍保证；不猜、不自动修账，人工核对后再治理 |
| `GET_LOCK` 连接生命周期（重点未验） | 独立锁连接、禁止归还连接池、写前复核 `IS_USED_LOCK=CONNECTION_ID`、finally RELEASE；必须用并发/杀进程实测覆盖 AC-05/06；丢锁即中止 |
| `data_quality_result` 覆盖 | B0 约定按逻辑 run upsert；逐 attempt 质量明细在 `metrics_json`；不能把 `/quality` 当每个 attempt 的历史列表（旧 attempt 通过 pipeline-runs 详情查 metrics） |
| JSON `scopeCodes`/`missingCodes` 体积 | `source_refs_json` 存全部 scope/missing 列表；关注域增长到很大时需改设计（例如单独 scope 表），当前小范围可接受；`metrics.missingCodes` 截 100 |
| 对账归日边界 | stream 侧 join canonical 的 `trade_date`，不用 `occurred_at` 日期；无 canonical/跨日事件不计入 T 集，差异可能因此落在 BATCH_ONLY；原因会写 `NO_ORDER_FILLED_EVENT`（如确实无 canonical），需人工识别 |
| B1 规则升级 | 只接受 enabled 三条=1.0；版本化升级必须同时发布新 B3 目录/stage/definition 版本，不能偷偷改现有比较 |
| 关注域历史不可重建 | `scopeCodes` 是执行时点；历史 asOf 重跑（若未来支持）也不能把 scope 当年；本版仅 NORMAL；风险文档 |
| 旧调度并发双写未切换 | 影子期旧 `audit_finding` 可能继续产生；B1 统一视图并存；不影响 B3 结果；切换由用户批准 |

---

## 十一、决定记录与待确认

### 11.1 实现确定（按总体设计 D1–D12 细化）

1. 只新增 4 表；不建锁表/规则表/第二套告警表；账本/快照/质量/血缘复用 B0。
2. 3 个 stage、`P3_B3_DAILY_LITE` 固定命名；每次执行新 attempt；同 T 三阶段共用 `hakira:b3:daily:<T>` MySQL 命名锁；孤儿 RUNNING 在下次持锁后自动收口为 `FAILED ORPHANED_ATTEMPT`。
3. 全量审计固定 8 条：5 条 `DAILY_ANOMALY`、3 条 `RECONCILE_ONLY`；`CASH_MISMATCH@2.0` 以辅助维度按户算（SIM-001 回退），`COST_MISMATCH@1.0` 全局；不写旧表、不造新告警。
4. 行情快照唯一 as-of 语义，`MARKET_QUOTE_DAILY` 只覆盖关注域/POC；7 条质量规则，FAIL 阻断；仅在 PUBLISHED、v2 checksum 相同且 scope/missing/selection/口径版本元数据一致时复用，同 asOf scope 变化 → `SNAPSHOT_SCOPE_CHANGED`（新 asOf）；FAILED 永不复用。
5. 对账只比三条 B1 重叠规则；以 audit.observedAt 统一截止；每条差异明确 reason_code + explained + evidence；`NEEDS_REVIEW` 不翻转 attempt SUCCESS，`--strict` 控制验收退出；不改告警。
6. API 5 个新只读端点 `/quant/bigdata/b3/**` 统一 `QUANT_VIEW`；无 HTTP 写/无新 RBAC；不新增容器/前端；运维只走 `b3-ops.sh`。
7. 日历使用覆盖感知守卫；`NON_TRADING_DAY`/`WATCH_SCOPE_EMPTY` SKIPPED，未覆盖/未来为 FAILED；不伪造。

### 11.2 待确认（同总体设计 §13.3；默认按本设计，不阻塞评审）

- B3 行情日终快照只限 B2 关注域、不做全市场（默认是）。
- 接受 `CASH_MISMATCH@2.0` 按账户口径修正而非保持旧全局误报（默认是）。
- B3 findings 只作只读证据、不建立告警/处置生命周期（默认是）。
- 验收后关闭 5 条 B3 自有的旧 `audit_rule.enabled`，以及是否要另加全局停旧调度配置（默认仅 5 条、人工切换）。
- `NEEDS_REVIEW` 的账本/健康检查口径（默认 attempt SUCCESS + healthcheck WARN + strict 退出 1；若要求 healthcheck 直接 FAIL 请明示）。
- 行情质量 `MARKET_SCOPE_COVERAGE`/`MARKET_STALE_PRESENT`/`MARKET_SOURCE_DEGRADED` 保持 MEDIUM WARN；是否改 HIGH 阻断（默认否）。
- `daily` 只串 B3 三阶段、不调用 B0 daily-close（默认是；A3 负责完整顺序）。
- v1.1 拒 `BACKFILL`，历史 as-of/回溯重建不在本阶段（默认是）。

---

## 十二、变更记录

| 版本 | 日期 | 变更 |
|---|---|---|
| v1.0 | 2026-12-27 | 首版 PHASE3-05 B3-lite 详细设计：文件/不变量、4 张新表 DDL、账本/GET_LOCK/孤儿/时间语义与 metrics、全量审计 8 规则（含 `CASH_MISMATCH@2.0`、`COST_MISMATCH` 全局谓词与证据）、行情 7 质量规则与 `MARKET_QUOTE_DAILY` 快照/items/血缘、三规则对账原因矩阵、5 个只读 API、b3-ops/healthcheck/cutover runbook、16 条 AC 命令与断言、实施/回退/风险/待确认；只写设计文档、不碰代码/INDEX、不 commit |
| v1.1 | 2026-12-27 | 按独立评审 REQUEST_CHANGES：DDL/API/规则统一 `subject_type` 独立 + `subject_id` 裸值（含断言）；checksum v2 完整规范（scopeCodes/missingCodes/selected/口径版本，不含 scopeCapturedAt）与先比 metadata 再判复用；新增 `SNAPSHOT_SCOPE_CHANGED` 门及 AC-08/09/10 增/删关注用例；orderEvents/skipped 过滤 canonical/alert_eval_skip `is_replay=0` 并新增 `REPLAY_ONLY_EVENT` 与 AC-12 replay 夹具；补 CASH 非 SIM 无辅助维度 fallback 风险、overview `scopeCapturedAt`、质量展示语义；engineVersion→phase3-05-v1.1.0；版本 v1.1 |
