# PHASE3-07 研究数据底座：时点行业、全市场与因子目录（A4 数据 + R1）— 详细设计

> **文档 ID：** DOC-PHASE3-07-DETAILED-DESIGN
> **版本：** v1.2 · 2026-12-27
> **阶段：** PHASE3-07 · 研究数据底座：时点行业、全市场与因子目录（A4 数据 + R1）
> **状态：** ✅ 设计评审通过（v1.2；待实现/验收）
> **维护人：** hakira
> **上游：** [PHASE3-07 研究数据底座 — 设计](../../design/phase3/PHASE3-07-RESEARCH-DATA-FOUNDATION-DESIGN.md)
> **关联：** [PHASE3-02 详细设计](PHASE3-02-DATA-STREAM-BATCH-PLATFORM-DETAILED-DESIGN.md) · [PHASE3-05 详细设计](PHASE3-05-DAILY-AUDIT-QUALITY-RECONCILE-DETAILED-DESIGN.md) · [PHASE3-06 详细设计](PHASE3-06-DECISION-CLOSURE-2.0-DETAILED-DESIGN.md) · [PHASE2-18 量化研究域 — 设计](../../design/phase2/PHASE2-18-QUANT-RESEARCH-DOMAIN-DESIGN.md) · [FE-7 总体设计](../../frontend/design/FE-7-RESEARCH-EXPERIMENT-WORKBENCH-DESIGN.md) · [FE-7 详细设计](../../frontend/detailed-design/FE-7-RESEARCH-EXPERIMENT-WORKBENCH-DETAILED-DESIGN.md) · [ARCHITECTURE](../../design/ARCHITECTURE.md) · [ROADMAP](../../requirements/ROADMAP.md)
>
> **focused 复核修订（v1.2，2026-12-27）：** 统一 warnings/orphans JSON：`warnings: IndustryWarning[]` 对象数组（CYCLE `{code,nodeKeys}` / ORPHAN `{code,orphanCount,nodeKeys}` / CAPTURED_AFTER_ASOF `{code,capturedAt}`；`capturedAfterAsOf` boolean 与对象并存）；`orphans: IndustryOrphanNode[]` 独立扁平 DTO（无 children/subtreeMemberCount），树节点走 `IndustryTreeNode[]`；API 示例/TS interface/FE 文案/序列化与 TS 契约测试同步；resolveMembers 统一可达/环过滤（不可达 → 1000 `INDUSTRY_CODE_NOT_REACHABLE`）。
>
> **复核修订（v1.1，2026-12-27）：** 处理 Lead 独立评审 4 项阻断：① Dataset 复用零写入（§4.3/§4.5/§1.3/AC-08）；② IndustryTreeBuilder 全图 SCC + 可达性（§3.3/AC-05/测试）；③ CLI/JSON 身份字段冲突退出1 + PUBLIC_POC sourceName 必填（§3.4/§10.1/AC-04）；④ Universe `frozen_at`/`frozenAt`（§2.4/§8/AC-11）。非阻断：capturedAfterAsOf warning、parity 仅 OK、quant_metric 扩列动态幂等、未验照实。
>
> **本轮约束：** 只新增本设计与总体设计两份文档；不改 INDEX / ARCHITECTURE / ROADMAP / API-DOCUMENT / 代码 / 旧数据，不 commit。DDL、类名、路径、迁移文件名均为实现建议，实现评审可调整，但不得改变总体设计的不变量与验收语义。**未获授权前，行业快照只能是 `MANUAL_SEED` 并显式非官方；不付费采购数据。**

---

## 一、实现范围、文件清单与不变量

### 1.1 变更清单（计划）

| 文件/模块 | 变更 | 说明 |
|---|---|---|
| `file/phase44_research_data_foundation.sql`（拟，实际编号/文件名由 Lead 分配） | 新增 | 12 张新表 + `quant_metric` 扩列 + 回填 9 个 v1 定义版本 + 快照回填（2026-12-23 旧种子）+ 多根参考快照（2026-12-26，非官方）+ 基准目录种子。幂等：`CREATE TABLE IF NOT EXISTS` + `information_schema` 判列/判索引 + 动态 DDL（同 `file/phase43_decision_closure.sql` 模式）。登记 `scripts/db-init.sh` 与 `docs/conventions/目录约定.md`（Lead）。 |
| `hakira-ledger-quant/.../research/controller/QuantResearchController.java` | 新增 | `/quant/research/**` 读端点 + 两个 `QUANT_MANAGE` 写端点（§8）；`QuantPermission.require(roles,"QUANT_VIEW"/"QUANT_MANAGE")`；`X-User-Name` 必填校验仅写端点。 |
| `.../research/service/IndustrySnapshotService.java`、`IndustryTreeBuilder.java`、`IndustryResolver.java` | 新增 | 快照解析（显式/按 T/最新/无快照）、森林构建（多根/递归/孤儿/环检测）、子树成员、成员计数；纯函数可单测（§3）。 |
| `.../research/service/DatasetVersionQueryService.java`、`UniverseSnapshotService.java`、`UniverseFilterEngine.java` | 新增 | dataset 详情/覆盖/质量/lineage 查询；universe 冻结（过滤、排除原因、checksum、幂等）、列表/详情/items（§4–5）。 |
| `.../research/service/FactorCatalogService.java`、`FactorBatchService.java`、`FactorCalculator.java`、`FactorAnomalyDetector.java`、`FactorDefinitionHash.java` | 新增 | 因子目录/版本；`POST factor-batches` 的校验、复用、共享引擎计算、值网格写入、覆盖/异常/lineage/audit（§6）。`FactorCalculator` 抽出现 `QuantMetricService.calc` 的 9 公式（同一实现，行为不变）。 |
| `.../research/service/BenchmarkService.java`、`BenchmarkCalculator.java` | 新增 | 基准目录、指数序列、行业等权序列（§7）。只读，无落库。 |
| `.../research/service/ResearchOverviewService.java`、`ResearchJson.java`（或 `support/`） | 新增 | `/quant/research/overview` 只读摘要；canonical JSON/规范化工具（与既有 B0/B3 canonical 惯例一致）。 |
| `.../research/mapper/ResearchIndustryMapper.java`、`ResearchDatasetMapper.java`、`UniverseSnapshotMapper.java`、`FactorCatalogMapper.java`、`FactorBatchMapper.java`、`BenchmarkMapper.java` | 新增 | MyBatis 注解 SQL；只读写 §2 新表/共享表；不写旧 `quant_industry_*`、`quant_metric_value`、market/trade/entry。 |
| `.../research/dto/*.java` | 新增 | 请求/响应 DTO（`UniverseCreateRequest`、`FactorBatchCreateRequest` 等）；字段以 §8 为准；用 `ObjectMapper` 序列化 JSON。 |
| `hakira-ledger-spark/.../job/ResearchDatasetBuildJob.java` + `dataset/*`（`ResearchDatasetBuildOptions`、`ResearchDatasetChecksum`、`ResearchDatasetQualityRules`、`ResearchDatasetBuilder` 等） | 新增 | one-shot Spark 作业：命名锁/attempt、读三张行情表、checksum、覆盖、质量、lineage、dataset 版本写入（§4）；类名/包名为建议。 |
| `scripts/research-ops.sh` + `scripts/research_ops.py`（拟） | 新增 | `dataset-build`（调 Spark，同 B3 方式）、`industry-import`（本地 JSON 校验+事务写）、`status`（只读）。无调度循环。 |
| `scripts/docker-healthcheck.py` | 修改（只读增量） | 新增 `/quant/research/overview` 检查、最新 DATASET_BUILD FAILED/RUNNING 陈旧、非官方提示、无数据仅 WARN（§10.6）。 |
| `scripts/ci-local.sh` | 修改（建议） | 纳入 quant 新单测与 spark 新单测（若既有脚本按模块跑，确认不遗漏）；不改旧门禁语义。 |
| `hakira-ledger-quant/src/test/...`、`hakira-ledger-spark/src/test/...` | 新增/修改 | 单测与 SQL 断言（§12）：resolver/tree、filters、checksum、quality rules、factor engine parity/anomaly、benchmark、API 校验。 |
| `frontend/`（Kimi） | 后续实现 | `QuantCatalog.vue` 多根递归、`api/research.ts` 或 `api/quant.ts` 新办法、FE-7 数据/股票池/因子研究页、单测/E2E 更新（§9）；本轮不改。 |
| `docs/design/API-DOCUMENT.md`、OpenAPI、`frontend/src/api/types/*`、`docs/INDEX.md`、ARCHITECTURE、ROADMAP、`docs/test/phase3/PHASE3-07-*.md` | Lead/Kimi 收口 | 本轮不改；实现/验收后更新；typegen 不得手改生成物。 |
| `docker-compose.yml`、`hakira-ledger-flink`、`hakira-ledger-entry`、`hakira-ledger-trade`、`hakira-ledger-stock`、`hakira-ledger-auth`、`hakira-ledger-task` | 不改 | 无新容器/主题/权限码/调度器；只用既有 `spark-job` profile。 |

### 1.2 写范围与非范围

- 写范围 = quant 新 research 包 + Spark 新 job + MySQL 新迁移/种子 + `research-ops` + healthcheck 增量 +（实现后）单测；运行期写表仅 §3 白名单。
- 不改旧 `quant_industry_*` / `quant_metric_value` / `quant_rule*` 行与语义；不改 B0/B3 表结构与作业；不改交易/账务/告警/公告/决策；不写 Kafka；不装新服务。
- 所有业务失败按既有 `Result<T>` 返回：`BizException(BIZ_ERROR)` → `resultCode=1,errorCode=1000`，`errorInfo` 带稳定 reasonCode 文本（§8.4）；列表空态返回 200 空数组。
- JSON 字段 camelCase，日期 `yyyy-MM-dd`、datetime ISO-8601 带 `+08:00`；空值为 `null` 不用 0 替代；JSON 数值保留后端计算精度（金额/价格按字符串或既有数值习惯，因子值为 6 位小数数字/可空）。

### 1.3 不变量（实现/测试必须逐条覆盖；与总体设计 §11.2 一致）

1. **旧基线不变**：`quant_industry_node` 7、`quant_industry_member` 79（2026-12-23）、`quant_rule` 3、`quant_metric` 9、`quant_metric_value` 1422；旧接口行为与原 E2E 业务断言（规则看板 79/10/5）不变。
2. **时点行业**：快照内节点/成员一致；无孤儿/环（导入拒绝；读取容错只报告不静默丢）；同快照一 code 一行业；`is_official` 仅 `LICENSED_OFFICIAL` 且 `license_ref` 非空；`as_of_date ≤ T` 才可用于创建 T 时点 universe/factor；无快照不回落到更晚快照/其它标准。
3. **DatasetVersion**：仅当 `dataset_code/as_of_date/date_from/date_to` 同、`status='PUBLISHED'` 且 `checksum/checksum_version/engine_version` 全相同才复用；复用**零写入**（除新 attempt 与逻辑 run 头），不 upsert/不改旧 dataset 的 quality/coverage/lineage/组件（旧证据不更新，不产生唯一键冲突）；不同 checksum/口径/范围新建 `version_no` 并 `supersedes`；旧 PUBLISHED 行/组件/覆盖/质量/lineage/values 不改；`FAILED` 不被下游消费；质量 HIGH 失败 → `FAILED` + attempt FAILED `QUALITY_GATE_FAILED`；组件计数/checksum 与 manifest 一致。
4. **UniverseSnapshot**：`universe_snapshot_id` 由 checksum 决定；同内容同 ID/复用；items 写入不可改；`as_of_date == dataset_version.as_of_date`；`excluded_count = base_count − code_count` 且 `excluded_summary_json` 合计相等；未知过滤键 1000 `UNSUPPORTED_FILTER`；`limitations_json` 必含 §5.1 项。
5. **FactorBatch/Value**：每个 universe code 恰一行 value；`value_count + missing_count + invalid_count = universe_size`；`OK` 才有值，`MISSING/INVALID` 为 NULL；异常只标不改值；同 `input_checksum` 的 SUCCESS 复用、旧批不改；FAILED 无值行；`metric_version/definition_hash` 必须精确匹配 `quant_metric_version`；`trade_date == universe.as_of_date == dataset.as_of_date`；`definition_hash` 与 canonical 一致。
6. **基准**：指数/等权每个返回日都有 `status`；不使用 `as_of_date > t` 的行业快照；无快照/无合格成员不编造 0；数值手算一致；方法/数据集 id 随响应返回。
7. **安全/边界**：GET 不写；写 API 需要 `QUANT_MANAGE` + 非空 `X-User-Name`；HTTP 写有 `audit_log` 同事务镜像；ops 写 `triggered_by`；不写交易/账务/旧审计/告警/B0–B3 表；迁移可重复执行；无新容器/主题/权限码。

### 1.4 现实现锚点（只读核查 2026-12-27，改造要避开）

- **行业接口**：`QuantMetricService.industries()`（`QuantMetricService.java:44-57`）固定 `STANDARD=SW2021`，成员数用 `ic.equals(code) || ic.startsWith(code + "-")` 前缀统计；`members()`（`:59-69`）同样前缀匹配且 `industryMapper.listMembers(STANDARD)` 取全局最新 `MAX(as_of_date)`；`industryCodes()` 只返回旧节点；`compute()`（`:83-116`）用旧 members + `metricMapper.selectBars(codes, date.minusDays(250), date)`，`calc()`（`:118-170`）是 private，只有满足窗口才 `put` 某指标（不是每个指标都输出 null 行）。
- **行业 Mapper**：`QuantIndustryMapper.listNodes` 固定 `WHERE standard_code=#{standardCode} ORDER BY level, industry_code`；`listMembers` 用 `(SELECT MAX(x.as_of_date) FROM quant_industry_member x WHERE x.standard_code=#{standardCode})`；成员查询 `LEFT JOIN market_instrument`。旧表无 `snapshot_id`、无 `authority/license`。
- **前端单根**：`QuantCatalog.vue:22-26` `treeData = root ? [{...root, children: industries.filter(parentCode === root.industryCode)}] : []`；`find(item => !item.parentCode)` 只取一个根；只挂一层；`:11-12` 写死 `tradeDate='2026-12-22'`、`selectedIndustry='SW21-MED'`；`el-tree :node-key="industryCode"`；`frontend/src/api/quant.ts:175-181` 只调旧 `/quant/industries`。
- **因子目录/值**：`QuantMetricMapper.listMetrics` 选固定列（不含新扩展字段）；`upsertValue` 以 `(trade_date, code, metric_code)` 覆盖；`listValuesForCode` 按日查；无定义版本表。
- **旧数据量（dev）**：`quant_industry_node=7`、`quant_industry_member=79`（as_of 2026-12-23）、`quant_metric=9`、`quant_metric_value=1422`（12-18/12-22 各 711）、`quant_rule=3`、`quant_rule_run=4`、`quant_rule_result=316`；`market_instrument=6972`（STOCK 5223 / ETF 1749，ACTIVE 全部，`list_date`/`delist_date` 全 NULL）；`market_daily_bar=10,968,625`（2018-01-02～2026-12-25；STOCK 9,481,882）；`market_calendar=8797`（至 2026-12-31；区间 2180 个交易日）；`market_index_bar` 8 指数（000688 1693 行，其余 2180，区间 16953 行）；2026-12-25 STOCK bar 5215 只；`pre_close` NULL 24,016 行；2026-12-25 无 SUSPENDED（仅 NORMAL/LIMIT_UP/LIMIT_DOWN）。
- **共享表风格**：`quant_pipeline_run` 唯一 `(pipeline_definition_id, trade_date, stage)`、`quant_pipeline_run_attempt` 唯一 `(run_id,attempt)`；`data_quality_result` 唯一 `(dataset,target_date,rule_code,run_id)`（逻辑 run upsert 最新；attempt 明细在 `metrics_json`）；`data_lineage` 唯一 `(target_type,target_id,source_type,source_id,relation)`；`data_snapshot` 唯一 `(snapshot_type,target_date,as_of)`，仅 PUBLISHED 可消费，FAILED 不复用；`audit_log.detail varchar(500)`。B3 ops 使用 `spark-job` profile、`local[2]`、`docker compose --profile jobs run --rm spark-job`、命名锁 `GET_LOCK`、退出码 0/1/2/3。
- **不要重复踩**：`QuantCatalog` 单根（A4 handoff）；不要带临时 `SW21-BANK` 做旧验收（handoff），本轮若是按 D12 保留参考快照，须在设计中作为显式非官方快照并更新 E2E，而非临时拼进旧表。

---

## 二、数据模型（DDL）

### 2.1 总则

- 全部新表 `ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci`；无外键/触发器；主键/唯一键长度均 < 3072 bytes；`datetime(3)` 存 Asia/Shanghai 本地时间；`json` 列保存 JSON 文档（与 B0 phase40 一致）。
- ID 长度 ≤48：`IND-<standardCode>-<yyyyMMdd>-<hash8>`、`DSV-<yyyyMMdd>-<versionNo4>`、`US-<yyyyMMdd>-<hash12>`、`FB-<yyyyMMdd>-<12 hex>`。所有 `created_by/triggered_by/operator` varchar(64)。
- 所有写入由应用校验，不依赖数据库 CHECK（沿用项目惯例）；唯一键只做并发安全/幂等兜底。
- 新增表列名以本节为准；实现可调类型长度但不得改语义/可空/唯一键顺序。

### 2.2 时点行业快照

```sql
CREATE TABLE IF NOT EXISTS quant_industry_snapshot (
  snapshot_id       varchar(48)  NOT NULL,
  standard_code     varchar(16)  NOT NULL,
  standard_name     varchar(64)  NOT NULL,
  standard_version  varchar(16)  NOT NULL COMMENT '2021',
  as_of_date        date         NOT NULL COMMENT '生效基准日；T 时点=as_of_date<=T 的最近快照',
  authority         varchar(24)  NOT NULL COMMENT 'LICENSED_OFFICIAL | PUBLIC_POC | MANUAL_SEED',
  is_official       tinyint(1)   NOT NULL DEFAULT 0 COMMENT '仅 authority=LICENSED_OFFICIAL 且 license_ref 非空时=1',
  is_poc            tinyint(1)   NOT NULL DEFAULT 0 COMMENT 'authority=PUBLIC_POC 时=1',
  source_name       varchar(128) NOT NULL,
  source_url        varchar(500) NULL,
  source_file_hash  char(64)     NULL COMMENT '导入文件 SHA-256（可选但建议）',
  license_ref       varchar(255) NULL COMMENT '授权编号/批准记录；LICENSED_OFFICIAL 必填',
  license_note      varchar(500) NULL,
  captured_at       datetime(3)  NOT NULL COMMENT '导入/采集时刻（Asia/Shanghai）',
  node_count        int          NOT NULL,
  root_count        int          NOT NULL,
  member_count      int          NOT NULL,
  max_depth         tinyint      NOT NULL,
  checksum          char(64)     NOT NULL COMMENT 'IND_SNAPSHOT_V1',
  checksum_version  varchar(32)  NOT NULL DEFAULT 'IND_SNAPSHOT_V1',
  status            varchar(16)  NOT NULL DEFAULT 'PUBLISHED',
  note              varchar(500) NULL,
  created_by        varchar(64)  NOT NULL,
  created_at        datetime(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (snapshot_id),
  UNIQUE KEY uk_ind_snapshot (standard_code, as_of_date, authority, checksum),
  KEY idx_ind_snapshot_resolve (standard_code, as_of_date, status, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE3-07 时点行业快照头（不可变，按 as_of_date 生效）';

CREATE TABLE IF NOT EXISTS quant_industry_snapshot_node (
  snapshot_id    varchar(48)  NOT NULL,
  industry_code  varchar(32)  NOT NULL,
  industry_name  varchar(128) NOT NULL,
  level          tinyint      NOT NULL COMMENT '根=1；子=父+1',
  parent_code    varchar(32)  NULL COMMENT '根为 NULL；同快照内引用',
  PRIMARY KEY (snapshot_id, industry_code),
  KEY idx_ind_node_parent (snapshot_id, parent_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE3-07 时点行业快照节点';

CREATE TABLE IF NOT EXISTS quant_industry_snapshot_member (
  snapshot_id    varchar(48) NOT NULL,
  code           varchar(16) NOT NULL,
  industry_code  varchar(32) NOT NULL,
  PRIMARY KEY (snapshot_id, code),
  KEY idx_ind_member_industry (snapshot_id, industry_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE3-07 时点行业快照成员（同快照一 code 一行业）';
```

- `status` v1 只写 `PUBLISHED`；导入校验失败不写任何行（无半快照）；无删除 API；历史快照不 UPDATE。
- `is_official` / `is_poc` 由服务端按 authority 派生并校验，不接受客户端传值覆盖。
- `quant_industry_snapshot_member.name` 不存；读取时 `LEFT JOIN market_instrument` 取当前名称（名称变化不改旧快照；UI 标注当前名）。

### 2.3 DatasetVersion 与覆盖

```sql
CREATE TABLE IF NOT EXISTS quant_dataset_version (
  dataset_version_id           varchar(48) NOT NULL,
  dataset_code                 varchar(32) NOT NULL COMMENT 'MARKET_DAILY_STOCK',
  version_no                   int         NOT NULL COMMENT '按 dataset_code+as_of_date 从 1 递增',
  scope                        varchar(32) NOT NULL COMMENT 'CN_A_SHARE_STOCK',
  as_of_date                   date        NOT NULL COMMENT '数据截止交易日 T（=date_to）',
  as_of_time                   datetime(3) NOT NULL COMMENT '构建完成冻结时刻',
  date_from                    date        NOT NULL,
  date_to                      date        NOT NULL,
  row_count                    bigint      NOT NULL COMMENT '组件行数之和',
  checksum                     char(64)    NOT NULL COMMENT 'RESEARCH_DATASET_V1',
  checksum_version             varchar(32) NOT NULL DEFAULT 'RESEARCH_DATASET_V1',
  quality_status               varchar(8)  NOT NULL COMMENT 'PASS/WARN/FAIL',
  status                       varchar(16) NOT NULL COMMENT 'PUBLISHED/FAILED',
  source                       varchar(128) NOT NULL COMMENT 'market_daily_bar+market_calendar+market_index_bar',
  source_refs_json             json        NOT NULL,
  coverage_summary_json        json        NULL,
  supersedes_dataset_version_id varchar(48) NULL,
  run_id                       varchar(48) NULL COMMENT 'quant_pipeline_run 逻辑 run',
  engine_version               varchar(32) NOT NULL COMMENT 'p3-07-dataset-v1',
  created_by                   varchar(64) NOT NULL,
  created_at                   datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (dataset_version_id),
  UNIQUE KEY uk_dsv_version (dataset_code, as_of_date, version_no),
  KEY idx_dsv_asof (dataset_code, as_of_date, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE3-07 研究数据集版本（不可变清单；非物理副本）';

CREATE TABLE IF NOT EXISTS quant_dataset_component (
  component_id         bigint      NOT NULL AUTO_INCREMENT,
  dataset_version_id   varchar(48) NOT NULL,
  component_type       varchar(32) NOT NULL COMMENT 'MARKET_DAILY_BAR | MARKET_CALENDAR | MARKET_INDEX_BAR',
  source_table         varchar(64) NOT NULL,
  date_from            date        NULL,
  date_to              date        NULL,
  row_count            bigint      NOT NULL,
  distinct_code_count  bigint      NULL,
  checksum             char(64)    NOT NULL,
  checksum_version     varchar(32) NOT NULL,
  quality_status       varchar(8)  NOT NULL COMMENT 'PASS/WARN/FAIL',
  detail_json          json        NULL,
  created_at           datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (component_id),
  UNIQUE KEY uk_ds_component (dataset_version_id, component_type)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE3-07 数据集组件清单';

CREATE TABLE IF NOT EXISTS quant_dataset_coverage_daily (
  dataset_version_id    varchar(48) NOT NULL,
  coverage_key          varchar(32) NOT NULL DEFAULT 'MARKET_DAILY_BAR',
  trade_date            date        NOT NULL,
  row_count             bigint      NOT NULL,
  code_count            int         NOT NULL,
  reference_code_count  int         NULL,
  coverage_ratio        decimal(9,6) NULL,
  invalid_row_count     int         NOT NULL DEFAULT 0,
  status                varchar(8)  NOT NULL COMMENT 'PASS/WARN/FAIL（当日）',
  detail_json           json        NULL,
  PRIMARY KEY (dataset_version_id, coverage_key, trade_date),
  KEY idx_dsc_trade (trade_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE3-07 数据集逐交易日覆盖';
```

- `source_refs_json` 至少：`datasetCode/scope/asOfDate/dateFrom/dateTo/checksumVersion/componentTypes/sourceBasis/sourceNote`（`sourceBasis` 例如 `PUBLIC_POC_MARKET_DATA`；**不对 market 日线宣称官方**）；可加 `collectNote`。
- `coverage_summary_json` 形状见 §4.4。
- `quant_dataset_version` 不设 `(dataset_code,as_of_date,checksum)` 唯一：同 checksum 的成功版本复用由服务在锁内查询判定；失败版与成功版可能同 checksum 但要可区分（见 §4.5）。

### 2.4 UniverseSnapshot

```sql
CREATE TABLE IF NOT EXISTS quant_universe_snapshot (
  universe_snapshot_id   varchar(48) NOT NULL,
  universe_kind          varchar(24) NOT NULL COMMENT 'ALL_A_SHARE | INDUSTRY',
  as_of_date             date        NOT NULL COMMENT '必须=dataset_version.as_of_date',
  dataset_version_id     varchar(48) NOT NULL,
  industry_snapshot_id   varchar(48) NULL,
  industry_code          varchar(32) NULL,
  include_descendants    tinyint(1)  NOT NULL DEFAULT 1,
  filters_json           json        NOT NULL COMMENT '规范化后的完整过滤条件（含默认值）',
  checksum               char(64)    NOT NULL COMMENT 'UNIVERSE_V1',
  checksum_version       varchar(32) NOT NULL DEFAULT 'UNIVERSE_V1',
  base_count             int         NOT NULL,
  code_count             int         NOT NULL,
  excluded_count         int         NOT NULL,
  excluded_summary_json  json        NULL,
  limitations_json       json        NOT NULL,
  status                 varchar(16) NOT NULL DEFAULT 'PUBLISHED',
  created_by             varchar(64) NOT NULL,
  created_at             datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  frozen_at              datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '冻结时刻；插入时=created_at，此后不可改',
  PRIMARY KEY (universe_snapshot_id),
  UNIQUE KEY uk_universe_snapshot_checksum (checksum),
  KEY idx_us_asof (as_of_date, dataset_version_id, universe_kind)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE3-07 冻结 UniverseSnapshot';

CREATE TABLE IF NOT EXISTS quant_universe_snapshot_item (
  universe_snapshot_id varchar(48) NOT NULL,
  code                 varchar(16) NOT NULL,
  name                 varchar(64) NULL,
  market               varchar(8)  NULL,
  board                varchar(16) NULL,
  industry_code        varchar(32) NULL,
  PRIMARY KEY (universe_snapshot_id, code),
  KEY idx_usi_code (code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE3-07 冻结 Universe 代码表';
```

- `universe_snapshot_id = US-<yyyyMMdd(asOf)>-<checksum 前12位>`；`uk_universe_snapshot_checksum` 保证同内容同 ID；`reuse` 不重新插 item。
- `filters_json` 规范化见 §5.2；`limitations_json` 必含项见 §5.1。
- **`frozen_at`（v1.1 定稿）：** 创建事务插入时显式令 `frozen_at = created_at = NOW(3)`；此后任何接口不改；复用返回既有值。API 详情/列表/创建响应都返回 `frozenAt`（主字段，FE-7 用它）与 `createdAt`（同时返回、值相等；便于既有审计习惯）。`frozen_at` 不参与 checksum（同内容复用同 ID/同 frozenAt）。

### 2.5 `quant_metric` 扩列与 `quant_metric_version`

```sql
-- 脚本开头（同 phase43）：定义 phase44_add_col（information_schema.columns 判列 + 动态 PREPARE），之后只 CALL，不写裸 ALTER。
DROP PROCEDURE IF EXISTS phase44_add_col;
DELIMITER $$
CREATE PROCEDURE phase44_add_col(IN p_table VARCHAR(64), IN p_col VARCHAR(64), IN p_ddl VARCHAR(2000))
BEGIN
  IF NOT EXISTS (SELECT 1 FROM information_schema.columns
                 WHERE table_schema = DATABASE() AND table_name = p_table AND column_name = p_col) THEN
    SET @phase44_ddl = p_ddl;
    PREPARE phase44_stmt FROM @phase44_ddl;
    EXECUTE phase44_stmt;
    DEALLOCATE PREPARE phase44_stmt;
  END IF;
END$$
DELIMITER ;
CALL phase44_add_col('quant_metric', 'data_source',
  'ALTER TABLE quant_metric ADD COLUMN data_source varchar(64) NULL COMMENT ''因子数据来源，如 MARKET_DAILY_BAR''');
CALL phase44_add_col('quant_metric', 'dependencies_json',
  'ALTER TABLE quant_metric ADD COLUMN dependencies_json json NULL COMMENT ''依赖字段数组，如 ["market_daily_bar.close"]''');
CALL phase44_add_col('quant_metric', 'min_history_bars',
  'ALTER TABLE quant_metric ADD COLUMN min_history_bars int NULL COMMENT ''计算所需最少有效 bar 数''');
CALL phase44_add_col('quant_metric', 'definition_hash',
  'ALTER TABLE quant_metric ADD COLUMN definition_hash char(64) NULL COMMENT ''FACTOR_DEF_V1 canonical SHA-256''');
-- 迁移末尾 DROP PROCEDURE IF EXISTS phase44_add_col; 重复执行两次无错、列只存在一份

CREATE TABLE IF NOT EXISTS quant_metric_version (
  metric_code         varchar(32) NOT NULL,
  version             varchar(16) NOT NULL,
  metric_name         varchar(64) NOT NULL,
  category            varchar(32) NULL,
  unit                varchar(16) NULL,
  direction           varchar(8)  NOT NULL COMMENT 'HIGHER/LOWER/NEUTRAL',
  formula             varchar(500) NULL,
  window_days         int         NULL,
  min_history_bars    int         NULL,
  data_source         varchar(64) NULL,
  dependencies_json   json        NULL,
  description         varchar(500) NULL,
  definition_hash     char(64)    NOT NULL COMMENT 'FACTOR_DEF_V1',
  status              varchar(16) NOT NULL DEFAULT 'ACTIVE',
  created_by          varchar(64) NULL,
  created_at          datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (metric_code, version),
  KEY idx_metric_version_hash (metric_code, definition_hash)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE3-07 因子定义不可变版本';
```

- 扩列全部可空、无默认/不改旧列顺序语义；旧 `QuantMetricMapper.listMetrics` 的显式列查询保持可用。**4 条扩列一律经上述 `phase44_add_col` 动态幂等调用**（不得出现裸 `ALTER TABLE quant_metric ADD COLUMN`），重复执行迁移无 error、不重复加列；索引如新增同样用 information_schema 判索引 + PREPARE。
- 9 个 v1 版本的 `min_history_bars`、依赖、data_source 见 §6.1；`definition_hash` 按 §6.1 canonical；回填后 `quant_metric` 与 `quant_metric_version` 的 v1 定义逐字段一致。
- 不建立 `quant_metric` → `quant_metric_version` 触发器；运行期只读 version 表（§6.1）。

### 2.6 FactorBatch / FactorValue

```sql
CREATE TABLE IF NOT EXISTS quant_factor_batch (
  batch_id              varchar(48) NOT NULL,
  metric_code           varchar(32) NOT NULL,
  metric_version        varchar(16) NOT NULL,
  definition_hash       char(64)    NOT NULL,
  trade_date            date        NOT NULL COMMENT '= universe.as_of_date = dataset.as_of_date',
  dataset_version_id    varchar(48) NOT NULL,
  universe_snapshot_id  varchar(48) NOT NULL,
  engine_version        varchar(32) NOT NULL COMMENT 'quant-factor-v1',
  input_checksum        char(64)    NOT NULL COMMENT 'FACTOR_INPUT_V1',
  universe_size         int         NOT NULL,
  value_count           int         NOT NULL DEFAULT 0,
  missing_count         int         NOT NULL DEFAULT 0,
  invalid_count         int         NOT NULL DEFAULT 0,
  anomaly_count         int         NOT NULL DEFAULT 0,
  coverage_ratio        decimal(9,6) NULL,
  missing_reasons_json  json        NULL,
  stats_json            json        NULL,
  status                varchar(16) NOT NULL COMMENT 'RUNNING/SUCCESS/FAILED',
  error_code            varchar(64) NULL,
  error_msg             varchar(500) NULL,
  started_at            datetime(3) NOT NULL,
  finished_at           datetime(3) NULL,
  created_by            varchar(64) NOT NULL,
  created_at            datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (batch_id),
  KEY idx_fb_reuse (metric_code, metric_version, trade_date, universe_snapshot_id, dataset_version_id, status),
  KEY idx_fb_created (created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE3-07 因子计算批（一 metric 一批）';

CREATE TABLE IF NOT EXISTS quant_factor_value (
  batch_id            varchar(48) NOT NULL,
  code                varchar(16) NOT NULL,
  value               decimal(24,6) NULL,
  value_status        varchar(16) NOT NULL COMMENT 'OK/MISSING/INVALID',
  reason_code         varchar(64) NULL,
  anomaly_flags_json  json        NULL,
  PRIMARY KEY (batch_id, code),
  KEY idx_fv_batch_status (batch_id, value_status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE3-07 因子值完整网格（MISSING/INVALID 值为 NULL，不写 0）';
```

- `batch_id = FB-<yyyyMMdd(tradeDate)>-<随机/序列 12 hex>`；同一成功键复用旧批不新建；旧批/值无更新 API。
- `stats_json`：`{anomalyRuleVersion, n, median, mad, threshold, validValueMin, validValueMax}`（数值用字符串或数字，精度同计算）；`missing_reasons_json`：`{"INSUFFICIENT_HISTORY":12,"...":0}`（只列非零或全部枚举均可，响应也包含零值枚举）。

### 2.7 基准目录

```sql
CREATE TABLE IF NOT EXISTS quant_benchmark (
  benchmark_code   varchar(48) NOT NULL,
  benchmark_name   varchar(64) NOT NULL,
  benchmark_type   varchar(24) NOT NULL COMMENT 'INDEX | INDUSTRY_EQUAL_WEIGHT',
  index_code       varchar(16) NULL,
  standard_code    varchar(16) NULL,
  industry_code    varchar(32) NULL,
  method_version   varchar(32) NOT NULL COMMENT 'INDEX_CLOSE_V1 | INDUSTRY_EW_DAILY_V1',
  weighting        varchar(24) NULL COMMENT 'EQUAL_DAILY',
  source_table     varchar(64) NULL,
  is_poc           tinyint(1)  NOT NULL DEFAULT 1,
  is_official      tinyint(1)  NOT NULL DEFAULT 0,
  description      varchar(500) NULL,
  status           varchar(16) NOT NULL DEFAULT 'ACTIVE',
  created_at       datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (benchmark_code),
  KEY idx_bench_type (benchmark_type, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE3-07 基准目录（指数基准 + 行业等权方法模板）';
```

- 种子 8 个指数：`IDX-000001` 上证指数、`IDX-000016` 上证50、`IDX-000300` 沪深300、`IDX-000688` 科创50、`IDX-000852` 中证1000、`IDX-000905` 中证500、`IDX-399001` 深证成指、`IDX-399006` 创业板指；`benchmark_type='INDEX'`、`index_code` 为对应 6 位、`method_version='INDEX_CLOSE_V1'`、`source_table='MARKET_INDEX_BAR'`、`is_poc=1`、`is_official=0`。
- 方法模板：`EQW-SW2021`（`benchmark_name='行业等权（日度等权）'`、`benchmark_type='INDUSTRY_EQUAL_WEIGHT'`、`standard_code='SW2021'`、`industry_code=NULL`、`method_version='INDUSTRY_EW_DAILY_V1'`、`weighting='EQUAL_DAILY'`、`source_table='MARKET_DAILY_BAR'`、`is_poc=1`）。
- 说明：基准目录可被运维更新（仅元数据），不提供 HTTP 写；序列不落库，按 §7 读时计算。

### 2.8 迁移、回填与种子（幂等、可验证）

**迁移脚本结构（同一文件或分 DDL/seed 两个文件，由 Lead 定）：**

1. `USE hakira_ledger;` + 判列/判索引存储过程 `phase44_add_col` / `phase44_add_idx`（沿用 phase43 模板）；建 12 张 `CREATE TABLE IF NOT EXISTS`；给 `quant_metric` 加 4 列（`data_source/dependencies_json/min_history_bars/definition_hash`）。
2. 回填 `quant_metric`（仅当新列为 NULL）：9 个既有指标写入 data_source/dependencies/min_history_bars；`definition_hash` 按 §6.1 计算；插入 `quant_metric_version` 9 行（`INSERT IGNORE`，内容与 v1 回填后 `quant_metric` 一致）；`created_by='phase44_seed'`。
3. 回填旧人工种子快照（若不存在）：从 `quant_industry_standard` 取 `SW2021`、`quant_industry_node` 7 行、`quant_industry_member` 79 行（`as_of_date` 取该标准最新；`source=manual_seed_sw2021_v0`）→ 生成 `quant_industry_snapshot` 头：`as_of_date` 用成员快照日（2026-12-23）、`authority='MANUAL_SEED'`、`is_official=0`、`is_poc=0`、`standard_version='2021'`、`source_name='manual_seed_sw2021_v0'`、`license_note='非官方人工种子；仅开发/演示，不得用于正式结论'`、`captured_at='2026-12-23 22:07:59'`（= 旧 `quant_industry_member.created_at` 的实际生成时刻，避免把旧种子误标为 T 后导入）、`node_count=7/root_count=1/member_count=79/max_depth=2`、checksum 按 §3.5 计算、snapshot_id 按 §3.5 生成。节点/成员原样复制（不改旧表）。
4. 多根参考快照（D12；`IF NOT EXISTS` 幂等）：`SW2021 @ 2026-12-26`、`MANUAL_SEED`、`is_official=0`、`is_poc=0`、`standard_version='2021'`、`source_name='manual_seed_sw2021_v1_non_official'`、`license_note='非官方人工种子（含多根测试夹具），不得用于正式结论'`；节点 = 旧 7 节点 + `SW21-BANK` 银行(L1,null) + `SW21-BANK-BIG` 国有大型银行(L2,parent SW21-BANK) + `SW21-BANK-BIG-III` 国有大型银行Ⅲ(L3,parent SW21-BANK-BIG) + `SW21-BANK-JOINT` 股份制银行(L2,parent SW21-BANK) → 11 节点/2 根/深度 3；成员 = 旧 79（原样）+ 9：`SW21-BANK-BIG-III` ← 601398/601939/601988/601288/601658/601328；`SW21-BANK-JOINT` ← 600036/601166/600000 → 88 成员。`captured_at` = 迁移/导入时刻（2026-12-27，晚于其生效日 2026-12-26，故 asOf=2026-12-26 查询时带 `INDUSTRY_SNAPSHOT_CAPTURED_AFTER_ASOF` warning，见 §3.2）。所有字段值/字符以 `market_instrument.name` 当前名或常见名为准（仅参考种子，非官方分类）。
5. 基准目录种子：`INSERT IGNORE INTO quant_benchmark ...` 8 指数 + `EQW-SW2021` 模板（§2.7）。
6. 迁移不改旧表行、不删除旧数据、不创建旧表索引；脚本末尾 `DROP PROCEDURE IF EXISTS phase44_add_col/phase44_add_idx`。

**迁移幂等验证（实现后执行，写操作需专用环境/授权）：** 连续执行两次无错；对照迁移前后 `CHECKSUM TABLE` 或行数+关键列 hash：`quant_industry_standard/node/member`、`quant_metric_value`、`quant_rule*` 行数/内容不变（`quant_metric` 仅新增列值）；新表行数符合种子预期（行业快照 2 个、基准 9 行、版本 9 行）。

**回退**：不自动 DROP；停用 `research-ops.sh`、新 API/FE 即可停止新增；旧表/旧接口/旧前端仍可用。若需清理，须用户确认 + 备份后人工处理；不需要回滚 `quant_metric` 新列（旧 SQL 不读取即兼容）。

---

## 三、时点行业：解析、校验与导入

### 3.1 解析算法（服务端，唯一实现）

```text
resolveIndustrySnapshot(standardCode, asOf, snapshotId):
  if snapshotId != null:
     s = snapshotMapper.byId(snapshotId)  // 不存在 -> INDUSTRY_SNAPSHOT_NOT_FOUND
     return {s, resolution='EXPLICIT', requestedAsOf=asOf}
  if asOf != null:
     rows = snapshots where standard_code=? and status='PUBLISHED' and as_of_date<=asOf
     if rows.empty: return NO_SNAPSHOT + INDUSTRY_SNAPSHOT_NOT_AVAILABLE
     s = rows.orderBy(as_of_date desc, authorityRank desc, created_at desc, snapshot_id desc).first
     return {s, resolution='EFFECTIVE_ASOF', exactAsOfMatch=(s.as_of_date==asOf)}
  // 最新浏览（树缺省/列表）
  rows = snapshots where standard_code=? and status='PUBLISHED'
  if rows.empty: return NO_SNAPSHOT
  s = rows.orderBy(as_of_date desc, authorityRank desc, created_at desc, snapshot_id desc).first
  return {s, resolution='LATEST', requestedAsOf=null}
```

- `authorityRank`: `LICENSED_OFFICIAL=3`、`PUBLIC_POC=2`、`MANUAL_SEED=1`。SQL 用 `FIELD(authority,'MANUAL_SEED','PUBLIC_POC','LICENSED_OFFICIAL')` 或 CASE。
- 条件里必须同时过滤 `standard_code` 与 `status='PUBLISHED'`；`as_of_date <= T` 用参数绑定日期，**禁止在内存里把最新快照回填给更早 T**。
- 「最新浏览」允许无 `asOf`；一旦传 `asOf` 就严格按生效日。无 `standardCode` 的 tree 请求：对 `quant_industry_snapshot` 中存在快照的所有 standard 分别解析（一个标准一个森林）。
- **创建侧限制**：`POST universe-snapshots` / `POST factor-batches` 使用的行业快照必须 `as_of_date <= asOfDate`，显式 `snapshotId` 违反 → 1000 `INDUSTRY_SNAPSHOT_FUTURE`；纯读 `members/tree?snapshotId=` 允许查看任意快照（返回 requestedAsOf/resolution 供界面核对）。

### 3.2 捕获时间与 as-of 的严格边界（v1 定稿）

- 语义时间只有 `as_of_date`（生效基准日）：v1 解析与创建侧约束都**只看 `as_of_date ≤ T`**；`captured_at` 是来源/审计时间，不作为未来函数判断条件。
- 原因：官方历史分类文件的下载/录入时间可能晚于生效日；它描述的是生效日起的分类。对于 POC/人工种子，导入时强制 `as_of_date ≤ 导入当天`，不允许写未来生效日；多根参考快照 2026-12-26 的导入日期 2026-12-27 满足。
- 若未来要更严格地禁止「T 之后才被系统知道的生效日≤T 的快照」参与 T 时点正式研究，可在 3-08/3-09 以 datasetVersion 的构建时间或 `captured_at` 再做一层冻结（本阶段不做，记录为边界）；不得在 3-07 里用 `created_at` 改旧 T 结果。
- **T 后导入的可见 warning（v1.2 统一对象形状）：** 当请求带 `asOf=T` 且解析到的快照 `DATE(captured_at) > T`（Asia/Shanghai 日期）时，响应返回便捷 boolean `capturedAfterAsOf=true`，并在 `warnings`（`IndustryWarning[]` 对象数组，**不是 string[]**）追加对象 `{code:'INDUSTRY_SNAPSHOT_CAPTURED_AFTER_ASOF', capturedAt:'<ISO-8601 +08:00>'}`；**不拒绝/不阻断**（官方历史文件可在后录入）；`members` 与 `tree`（逐 standard）都必须给；`asOf` 为空的最新浏览不给该 warning。创建 universe 时若使用该快照，把字符串 `INDUSTRY_SNAPSHOT_CAPTURED_AFTER_ASOF` 加入 `limitations_json`（limitations 仍是 string[]；并保留 capturedAt）。旧 2026-12-23 种子 captured_at=2026-12-23 不触发；参考快照 2026-12-26 的 captured_at 晚于 12-26 会触发（供 AC 验证）。

### 3.3 树构建与子树成员（不用前缀）

```text
buildForest(snapshotId):
  nodes = SELECT * FROM quant_industry_snapshot_node WHERE snapshot_id=? ORDER BY industry_code
  byCode = map(nodes); childMap = map<parent, list>  // 只收 parent 已在 byCode 的边
  roots = nodes where parent_code is null

  // 1) 全图强连通分量（Tarjan/迭代）——不依赖是否有根，所有环分量都报
  cyclicSccs = SCCs where (size > 1) or (self-loop)
  for scc in cyclicSccs:
     warnings.add({ code:'INDUSTRY_TREE_CYCLE', nodeKeys: sorted(snapshotId+':'+code for code in scc) })

  // 2) 从 roots 出发做可达性 DFS；不进入任何环分量（visited 防重/防死循环）
  visited = set(); stack = [r for r in roots if r.code not in union(cyclicSccs)]
  while stack nonempty:
     n = stack.pop(); if n.code in visited or n.code in union(cyclicSccs): continue
     visited.add(n.code); for c in childMap[n.code]: stack.push(c)
  // 3) 所有不可达节点统一入 orphans（独立扁平 DTO IndustryOrphanNode，不丢失，不含 children/subtreeMemberCount）：
  //    父缺失的孤儿及其全部后代、无根纯环的全部成员、环的下游节点、以及因环被阻断的分支
  orphanDto(n) = { nodeKey: snapshotId+':'+n.industry_code, industryCode: n.industry_code,
                   industryName: n.industry_name, level: n.level, parentCode: n.parent_code,
                   directMemberCount: directMemberCount[n.industry_code] }
  orphans = [orphanDto(n) for n in nodes where n.code not in visited]  // 按 level, industryCode 排序；扁平，无 children
  if orphans nonempty: warnings.add({ code:'INDUSTRY_TREE_ORPHAN', orphanCount: orphans.size, nodeKeys: sorted(orphans.nodeKey), })
  roots = roots where code in visited; children[n] = visited children only（按 industryCode 升序；叶 []）
  // IndustryTreeNode = { nodeKey, industryCode, industryName, level, parentCode, directMemberCount, subtreeMemberCount, children }
  memberCounts: 读 member 聚合(direct per industryCode)；仅 visited 树节点后序累加 subtree = direct + Σ child.subtree
  nodeKey = snapshotId + ':' + industryCode
  return {roots: IndustryTreeNode[], orphans: IndustryOrphanNode[], warnings: IndustryWarning[],
          nodeCount: |nodes|, rootCount: |roots|, memberCount: distinct member codes, maxDepth: max visited level or 0}
  // 其中 warnings 的 Tree 项为对象：{code:'INDUSTRY_TREE_CYCLE', nodeKeys:[...]} / {code:'INDUSTRY_TREE_ORPHAN', orphanCount, nodeKeys:[...]};
  // 解析层有 capturedAt>T 时再追加 {code:'INDUSTRY_SNAPSHOT_CAPTURED_AFTER_ASOF', capturedAt:'<ISO+08:00>'}（见 §3.2）

resolveMembers(snapshotId, industryCode, includeDescendants):
  forest = buildForest(snapshotId)  // 同一快照复用同一次 visited/children/环分量结果
  if industryCode not in snapshot nodes -> INDUSTRY_CODE_NOT_FOUND (1000)
  if industryCode not in forest.visited (孤儿/环/环下游) -> 1000 INDUSTRY_CODE_NOT_REACHABLE
  subtree = includeDescendants ? forest.validSubtreeDescendants(industryCode) : {industryCode}  // 只走已校验的 visited children，环分支不进入
  rows = memberMapper.bySnapshotAndIndustries(snapshotId, subtree)  // SQL IN 参数化
  join market_instrument 取当前 name（LEFT JOIN，缺名保留 code 为空名）
  return distinct members（PK 保证唯一）, memberCount
```

- 递归用显式栈 + visited，避免树深爆栈；`children[]` 递归树由 `buildForest` 产出，成员计数在同一遍 DFS 中计算。
- **全图可达性（v1.1）：** 环检测用全图 SCC（不限是否有根/是否从根可达）；所有不可达节点（父缺失的孤儿及其**全部后代**、**无根纯环**全部成员、环的下游分支）统一进 `orphans[]`，绝不丢节点；每个环分量都产 `INDUSTRY_TREE_CYCLE` warning（nodeKeys），有 orphans 另产 `INDUSTRY_TREE_ORPHAN` warning。测试必须含「孤儿带子节点」「无根纯环」「根可达环分支」三种夹具。
- **warnings/orphans JSON 形状（v1.2 定稿，消除 v1.1 不一致）：** `warnings` 一律为对象数组 `IndustryWarning[]`（**禁止 string[]**）：`{code:'INDUSTRY_TREE_CYCLE', nodeKeys:[...]}`、`{code:'INDUSTRY_TREE_ORPHAN', orphanCount, nodeKeys:[...]}`、`{code:'INDUSTRY_SNAPSHOT_CAPTURED_AFTER_ASOF', capturedAt:'...'}`；`capturedAfterAsOf` 保留为 boolean 便捷字段（与 `INDUSTRY_SNAPSHOT_CAPTURED_AFTER_ASOF` 对象并存，二者同时给，取值一致）。`orphans` 为独立扁平 DTO `IndustryOrphanNode[]`：`{nodeKey,industryCode,industryName,level,parentCode,directMemberCount}`（**无 `children`/`subtreeMemberCount`**）；`roots/children` 才是 `IndustryTreeNode[]`（含 `subtreeMemberCount`/`children`）。序列化 DTO 与 FE TS 类型必须同名同形；补 Jackson 序列化测试 + TS 契约测试（见 §12.1）。
- **resolveMembers 一致过滤（v1.2）：** 复用 `buildForest` 的 visited/环分量结果：请求节点不在快照 → `INDUSTRY_CODE_NOT_FOUND`；节点存在但不可达（孤儿/环/环下游）→ 1000 `INDUSTRY_CODE_NOT_REACHABLE`；合法节点的子树只走 visited children，不进入环/孤儿分支（与树展示一致）。
- `includeDescendants` 默认 `true`；`industryCode` 不支持为空（成员接口必须指定行业；树接口不需要）。
- 旧 `SW21-MED` 子树包含 6 个 L2（CHEM/TCM/BIO/DEVICE/SERVICE/COMMERCE），79 成员不变；新参考快照的银行分支独立，不影响医药子树计数。

### 3.4 导入 JSON、校验与事务

**输入 JSON（`research-ops.sh industry-import --file ...`）：**

```json
{
  "standardCode": "SW2021",
  "standardName": "申万行业分类（2021版）",
  "standardVersion": "2021",
  "asOfDate": "2026-12-26",
  "sourceName": "manual_seed_sw2021_v1_non_official",
  "sourceUrl": null,
  "licenseRef": null,
  "licenseNote": "非官方人工种子（含多根测试夹具），不得用于正式结论",
  "nodes": [{"industryCode":"SW21-MED","industryName":"医药生物","level":1,"parentCode":null}],
  "members": [{"code":"600276","industryCode":"SW21-MED-CHEM"}]
}
```

命令行还提供 `--standard-name`、`--standard-version`、`--authority`、`--source-name`、`--source-url`、`--license-ref`、`--license-note`、`--captured-at`（默认导入当前时间）、`--note`、`--source-file-hash`、`--triggered-by`。

**身份/元数据取值规则（v1.1 定稿，消除 CLI/JSON 歧义）：**

1. 参与同一性校验的字段：`standardCode, standardName, standardVersion, asOfDate, authority, sourceName, sourceUrl, licenseRef, licenseNote`。对每个字段：若 CLI 参数**显式提供**且 JSON 同名字段非 null，两者 trim 后必须逐字相等，否则 **退出 1 `IDENTITY_FIELD_CONFLICT:<field>`，不写任何行**；只提供一方时用该方；两方都未提供时：`authority` 默认 `MANUAL_SEED`，其余保持空（再按必填校验）。**CLI 不是静默覆盖 JSON**，冲突必须显式报错；`--authority` 的默认值只在 CLI/JSON 都未给 authority 时生效（CLI 默认不应掩盖 JSON 的不同取值）。
2. 必填与取值：`--standard`（=standardCode）与 `--as-of`（=asOfDate）CLI 必填（缺 → 退出 2）；`standardName`（≤64）、`standardVersion`（≤16）必须有有效值（CLI 或 JSON；缺 → 退出 1 `MISSING_FIELD:<field>`）；`asOfDate` 合法且 ≤ 今日；节点/成员按下方校验。
3. `authority` 枚举 `MANUAL_SEED|PUBLIC_POC|LICENSED_OFFICIAL`；`sourceName` 非空 ≤128 是**所有** authority 的必填（含 `PUBLIC_POC`；缺 → `MISSING_FIELD:sourceName`）；`PUBLIC_POC` 另须 `sourceUrl` 非空（`MISSING_FIELD:sourceUrl`）；`LICENSED_OFFICIAL` 另须 `licenseRef` 非空（`MISSING_FIELD:licenseRef`）；`sourceUrl` ≤500、`licenseRef` ≤255、`licenseNote` ≤500。
4. `capturedAt`、`note`、`triggered_by`、`sourceFileHash` 不由 JSON 身份字段决定：`capturedAt` 取 `--captured-at`（默认当前时刻；必须 ≥ asOfDate 00:00:00 且 ≤ now，否则退出 1 `INVALID_CAPTURED_AT`）、`note` 取 `--note`、`triggered_by` 取 `--triggered-by`。`source_file_hash` = 输入文件字节 SHA-256；若传 `--source-file-hash` 且与计算值不符 → 退出 1 `SOURCE_FILE_HASH_MISMATCH`。所有比较大小写敏感、trim 首尾空白（空串与 null 在可选字段中视为等价）。

**校验（全部在写事务前，失败退出 1，不写任何行）：**

1. `standardCode` 1..16、`standardName` 1..64、`standardVersion` 1..16、`asOfDate` 为合法日期且 ≤ 今日；`nodes` 非空；`members` 可为空（仅层级无成分也允许，标注 `member_count=0`）。
2. node：`industryCode` 非空 ≤32 且在本批唯一；`industryName` 非空 ≤128；`level` 1..10；`parentCode` 为 null 或必须在本批 node 中存在；无自环；沿 parent 链无环；`level == parent.level + 1`（root.level=1）；根数 ≥1；`maxDepth ≤10`；至少有一个根 `parentCode=null`。
3. member：`code` 非空 ≤16 且在本批唯一（一 code 一行业）；`industryCode` 必须在本批 nodes 存在；`code` 正则 `^[0-9A-Za-z._-]{2,16}$`（本项目 6 位数字为主；不因不存在于 market_instrument 而拒绝，记 warning）。
4. 字段不得含 `|`、CR、LF（checksum 行协议分隔符）；名称可含中文/其它正常字符。过长截断不允许，直接拒绝。
5. identity/authority 规则（v1.1）：按上方「身份/元数据取值规则」先消解 CLI/JSON（冲突或缺失则退出1、不写行）；`sourceName` 对所有 authority 必填；`PUBLIC_POC` 另须 `sourceUrl` 非空；`LICENSED_OFFICIAL` 另须 `licenseRef` 非空；`is_official/is_poc` 由 authority 派生，不由输入指定。非允许 authority 拒绝。
6. 数据告警（不拒绝；写 snapshot `note`，导入 CLI stdout 以摘要 `warnings` 给出）：成员 code 不在 `market_instrument`（`unknownInstrumentCount`），成员总数为 0，节点无成员；这些不阻止快照，供研究人查看。**导入 CLI 的 `warnings` 是摘要对象，不属于 §8 树/成员 API 的 `IndustryWarning[]` 契约**。
7. 导入失败 reasonCode（stderr/退出码 1，不写任何行）：`IDENTITY_FIELD_CONFLICT:<field>`、`MISSING_FIELD:<field>`、`INVALID_AUTHORITY`、`INVALID_CAPTURED_AT`、`SOURCE_FILE_HASH_MISMATCH` 以及结构校验错误（重复 code/环/孤儿/level 错/字段超长/禁用字符）。

**写入（单事务）：**

1. 计算 checksum（§3.5）；`snapshot_id = 'IND-' + standardCode + '-' + yyyyMMdd(asOfDate) + '-' + checksum.substring(0,8)`（若 >48 截断 standardCode 到 16 已保证总长 ≤ 4+16+1+8+1+8=38）。
2. 若同 `(standard_code, as_of_date, authority, checksum)` 已有快照 → 不插入，输出 `reused=true` 与该 snapshotId（幂等）；若同 snapshotId 存在但字段不同（理论哈希碰撞/同日手工同 hash）→ 拒绝并报错，不改旧行。
3. 插入 `quant_industry_snapshot`（is_official/is_poc 派生、counts、captured_at、created_by=triggered_by）；插入 nodes、members（`INSERT IGNORE` 不用，PK 冲突即回滚）；可选同连接写 `audit_log`（operation `QUANT_INDUSTRY_IMPORT`, entity_type `INDUSTRY_SNAPSHOT`, entity_id snapshotId, detail 含 standard/asOf/authority/memberCount ≤500）。
4. 输出：`snapshotId,reused,authority,isOfficial,isPoc,nodeCount,rootCount,memberCount,maxDepth,checksum,warnings`；退出 0。SQL/校验异常 → 回滚、stderr 输出 reasonCode、退出 1；参数缺/格式错退出 2。

### 3.5 校验和规范 `IND_SNAPSHOT_V1`

UTF-8、LF 换行；字段以 `|` 分隔；空值写空串；**排序**：节点按 `industryCode` 的 Unicode 码点升序（ASCII code 与 Java String 比较一致；实现用 code 排序，不按名称），成员按 `code` 升序。

```text
IND_SNAPSHOT_V1
standardCode=<standardCode>
standardVersion=<standardVersion>
asOfDate=<yyyy-MM-dd>
authority=<authority>
node|<industryCode>|<industryName>|<level>|<parentCode or empty>
...（每个节点一行，按 code 升序）
member|<code>|<industryCode>
...（每个成员一行，按 code 升序）
```

每行以 `\n` 结尾（最后一行也有换行）；`checksum = lowercase hex(SHA-256(UTF-8(text)))`。不含 `standardName/sourceName/sourceUrl/license*/capturedAt/createdAt/note`（这些是元数据/授权信息，不参与内容身份）；`authority` 参与 checksum。实现和测试用同一字符串拼接规则；给出的 JSON 输入可被独立脚本复算校验。

### 3.6 旧接口兼容

- `QuantIndustryMapper` / `QuantMetricService` 旧读接口与 `compute()` 不改（读旧表）；新 research 服务只读新快照表；旧 `quant_industry_*` 与旧快照回填内容一致（2026-12-23 7/79）因此两边结果对得上。
- 不把旧 `/quant/industries` 切到新快照（避免滚动改旧 E2E/规则编辑器）；FE-7 新树/成员接口用新 API；对旧接口加 OpenAPI 描述“legacy v0，最近人工种子”不改变行为。
- 可加兼容测试：旧 `/quant/industries` 返回 7 行且含 `memberCount`；`/quant/industry/members?industryCode=SW21-MED` 返回 79；`/quant/metrics` 9；`/quant/rules` 3。

---

## 四、DatasetVersion 构建、校验与血缘

### 4.1 入口、参数与守卫

- 入口命令：`scripts/research-ops.sh dataset-build --as-of YYYY-MM-DD [--from YYYY-MM-DD] [--triggered-by who]` → 通过 `docker compose --profile jobs run --rm spark-job /opt/spark/bin/spark-submit --master local[2] --class com.hakira.ledger.spark.job.ResearchDatasetBuildJob --conf spark.ui.enabled=false --conf spark.sql.session.timeZone=Asia/Shanghai /opt/spark/jars/hakira-ledger-spark-job.jar --asOf YYYY-MM-DD [--from ...] --triggeredBy who`（与 `scripts/b3_ops.py` 的调用方式一致；若实现把全部参数放进 `spark-job` jar 的 `--class` manifest 也可）。
- 参数：`--asOf` 必填（日期格式错→退出 2）；`--from` 默认 `2018-01-02`（可显式指定，格式错→2）；`--triggeredBy` 缺省 `$USER`。
- 守卫：① `asOf` 不是 `market_calendar.is_open=1` 的交易日 → attempt `FAILED` `AS_OF_NOT_TRADING_DAY` 退出 1（先建 attempt 留证；若日期格式错才在参数阶段退出 2）；② `asOf > 今日` → `FAILED TRADE_DATE_IN_FUTURE`；③ `from > asOf` → 参数错退出 2；④ `from` 不在日历开市日或日历无覆盖（from/to 外 `market_calendar` 无天数）→ `FAILED CALENDAR_NOT_COVERED`（先建 attempt）；⑤ 区间无任何 STOCK bar → `RESEARCH_DAILY_HAS_BARS` 质量 FAIL（dataset FAILED、attempt FAILED QUALITY_GATE_FAILED）。
- 锁：MySQL `GET_LOCK('hakira:research:dataset:' + asOf, 0)` 独立连接全程持有；失败退出 3（不建 attempt、不改任何行）。原因同 B3（锁连接必须独立、存活到结束、释放前 `IS_USED_LOCK = CONNECTION_ID()` 校验）。
- 账本身份：`pipeline_definition_id='P3_R1_RESEARCH_DATA'`、`stage='DATASET_BUILD'`、`trade_date=asOf`、`run_key='P3_R1_RESEARCH_DATA|' + asOf + '|DATASET_BUILD'`；`run_id='QPR-' + yyyyMMdd(asOf) + '-DATASET_BUILD'`（≤48，避免与其他 stage 冲突）；`attempt_id='QPA-' + yyyyMMdd(asOf) + '-DATASET_BUILD-' + %04d`。`quant_pipeline_run` 头在不存在时插入（`attempt=0`），每次执行新 attempt（先收口旧 RUNNING → 新建）。
- attempt 字段：`status=RUNNING`、`started_at=now`、`data_cutoff=asOfTime`（取本次拿到锁后冻结的时刻，Asia/Shanghai，ms）、`triggered_by`、`run_mode='NORMAL'`、`input_snapshot_ids=null`、`output_snapshot_id=datasetVersionId`（成功或质量失败但写出 dataset 版本时）。

### 4.2 输入范围、组件与 checksum 规范

**组件与 SQL 行范围（都按 `trade_date BETWEEN date_from AND date_to`，且 `date_to = as_of_date`）：**

| component_type | 行选择 | 排序 | 行校验和内容（`RESEARCH_DS_COMPONENT_V1`） |
|---|---|---|---|
| `MARKET_DAILY_BAR` | `market_daily_bar b JOIN market_instrument i ON i.code=b.code AND i.asset_type='STOCK'`，区间内全部行 | `code ASC, trade_date ASC` | 字段：code, trade_date, open, high, low, close, pre_close, volume, amount, turnover_rate, trade_status；行内以竖线（0x7C）连接、每行 LF 结尾；NULL→`\N`；Decimal→`toPlainString()` 的数据库标度，如 18,4/20,2/12,6；bigint 十进制；不含 `batch_id` |
| `MARKET_CALENDAR` | `market_calendar` 区间内全部行 | `trade_date ASC` | 字段：trade_date, prev_trade_date, next_trade_date, is_open；行内以竖线连接 |
| `MARKET_INDEX_BAR` | `market_index_bar` 区间内全部行（当前 8 个指数） | `index_code ASC, trade_date ASC` | 字段：index_code, trade_date, open, high, low, close, volume, amount；行内以竖线连接 |

- 每个组件文本前缀一行 `RESEARCH_DS_COMPONENT_V1|<componentType>|<dateFrom>|<dateTo>\n`，随后上述行；`SHA-256(UTF-8)` → 64 位小写 hex。 `\N` 是反斜杠+N 两字符（定义常数 `nullToken="\\N"`，实现测试固定）。
- `MARKET_DAILY_BAR` 的 `distinct_code_count` = distinct code；`MARKET_CALENDAR` 该字段 NULL；`MARKET_INDEX_BAR` = distinct index_code。`row_count` 为行数。
- **整体 checksum `RESEARCH_DATASET_V1`**：

```text
RESEARCH_DATASET_V1
datasetCode=MARKET_DAILY_STOCK
scope=CN_A_SHARE_STOCK
asOfDate=<yyyy-MM-dd>
dateFrom=<yyyy-MM-dd>
dateTo=<yyyy-MM-dd>
component|MARKET_CALENDAR|<rowCount>|<checksum>
component|MARKET_DAILY_BAR|<rowCount>|<checksum>
component|MARKET_INDEX_BAR|<rowCount>|<checksum>
```

（component 行按 componentType 字典序；每行 LF 结尾；整体 SHA-256）。**不包含** `asOfTime`/`createdAt`/`createdBy`/`run_id`/`batch_id`（同一数据重复构建 checksum 相同；构建时刻不改变内容身份）。`checksum_version='RESEARCH_DATASET_V1'`。
- `row_count` = 三组件 row_count 之和；`source` 固定 `market_daily_bar+market_calendar+market_index_bar`，`source_refs_json` 存 `{datasetCode,scope,asOfDate,dateFrom,dateTo,checksumVersion,sourceBasis:'PUBLIC_POC_MARKET_DATA',tables:[...],filters:{assetType:'STOCK'}}`。

### 4.3 构建流程（顺序与事务）

```text
1. 参数校验（格式）；连 MySQL；SET time_zone='+08:00'；now = Asia/Shanghai
2. 取命名锁；失败退出 3。拿到后在事务 A：
   - 若有本 pipeline+date 的旧 RUNNING attempts → status=FAILED, error_code=ORPHANED_ATTEMPT, finished_at=now（同 B3）
   - SELECT ... FOR UPDATE 逻辑 run；不存在则 INSERT（attempt=0）
   - attempt = 当前 attempt+1；INSERT quant_pipeline_run_attempt（RUNNING，started_at=now, data_cutoff=asOfTime=now, triggered_by）
   - UPDATE quant_pipeline_run 头 → RUNNING / attempt / current_attempt_id / data_cutoff=now / run_mode='NORMAL' / triggered_by
3. 只读计算（不写结果）：
   a. 日历守卫（asOf 交易日、from/to 有覆盖、非未来）；若失败 → 走“失败收口”（见 5）
   b. 读三组件行并流式算各组件 checksum/count/distinct（按排序键；Spark 读取排序后逐分区归并 SHA-256；实现可用本地 collector 或 DataFrame 排序后 driver 流式更新 MessageDigest；内存不整表加载）
   c. 整体 checksum；组件 quality 初值；逐日覆盖统计（§4.4）；质量规则（§4.4）
   d. asOfTime = 本次锁后冻结时间（attempt.data_cutoff）；如晚于 now 毫秒级可复用
4. 确定版本（在写事务 B 内，先 SELECT 锁/查询）：
   existingPublished = 同 dataset_code+as_of_date+date_from+date_to 且 status='PUBLISHED' 按 created_at desc 第一条
   reuse = existingPublished != null
           && checksum == existingPublished.checksum
           && checksum_version == existingPublished.checksum_version
           && engine_version == existingPublished.engine_version
   if reuse: 仅新建本次 attempt（SUCCESS，metrics.reused=true，datasetVersionId=旧 id）+ 更新逻辑 run 头；
             不插入/不更新 dataset_version、component、coverage、data_quality_result、data_lineage；
             不改旧 dataset 任何字段/质量/血缘证据；退出 0。
   else: version_no = COALESCE(MAX(version_no),0)+1 for (dataset_code,as_of_date)；
         datasetVersionId = 'DSV-'+yyyyMMdd(asOf)+'-'+%04d(version_no)；
         supersedes = existingPublished?.id（同 date_from/date_to 同范围的最新 PUBLISHED；无则 null）；
         quality_status 由规则聚合；dataset.status = (quality_status=='FAIL' ? 'FAILED':'PUBLISHED')。
5. 写事务 B（单事务；任何异常回滚并另写 attempt FAILED）：
   if reuse: 仅更新本次 attempt → SUCCESS、finished_at、metrics_json={datasetVersionId,checksum,reused:true,qualityStatus:existing.quality_status}；
             更新逻辑 run 头对应终态/attempt；不写 dataset/组件/覆盖/质量/lineage/audit。
   if !reuse:
     写 dataset_version 行（even FAIL，作为失败证据）
     写 3 个 quant_dataset_component 行
     写逐日 coverage 行（仅 MARKET_DAILY_BAR）
     upsert data_quality_result 各规则行（dataset=datasetVersionId, target_date=asOfDate, run_id=逻辑 run, as_of=asOfTime）
     写 data_lineage 边（§4.6）
     写 attempt 终态：若 quality_status=='FAIL' → FAILED QUALITY_GATE_FAILED（exit 1）；否则 SUCCESS（exit 0）
     attempt.metrics_json = {datasetVersionId, checksum, rowCount, components:{...}, coverage:{...}, quality:{...}, reused:false, qualityStatus}
     写逻辑 run 头 → 对应终态、attempt、current_attempt_id、updated_at
6. 释放命名锁；退出 0/1
```

- **复用语义唯一（v1.1 定稿）：** reuse=true 时除本 attempt 与逻辑 run 头外**零写入**：不插入/不更新 dataset_version/component/coverage/`data_quality_result`/`data_lineage`，不改旧 dataset 任何字段；既有质量/血缘/覆盖保持创建时值（不产生唯一键冲突，也不把旧证据改成新 as_ofTime）。
- **复用条件完整：** 同 `dataset_code + as_of_date + date_from + date_to`、`status='PUBLISHED'`、`checksum` 相同、`checksum_version` 相同、`engine_version` 相同。任一不同（含范围/引擎/口径版本/校验和不同）→ 新建 `version_no`，旧 PUBLISHED 不动。
- Spark 使用 JDBC 直连 MySQL（沿用 B0/B3 的 `spark-job` 运行形态/环境变量）；若实现把计算拆为驱动 + executor，必须保证 checksum 的排序与行格式与上述完全一致（用单分区排序或确定性 union）。
- 计算阶段只读；写结果单事务，取消/异常后不得留下半写 dataset 行/值；若进程被 kill 来不及写终态，留 RUNNING 由同 asOf 下次拿锁时收口为 `ORPHANED_ATTEMPT`。
- **质量失败也要有可查证据**：写 dataset_version（status=FAILED）、组件、覆盖、质量规则行与 lineage；attempt FAILED（`QUALITY_GATE_FAILED`），退出 1；旧 PUBLISHED 不动；同 asOf 后续重试新 attempt/新 version（锁序列化）。
- **失败收口辅助函数**：计算前守卫失败（无日历/未来日）时，可只写 attempt FAILED + 不写 dataset 行；但必须保证账本/错误可查，不假装成功。

### 4.4 覆盖与质量规则（实现级）

**逐日覆盖（`quant_dataset_coverage_daily`，coverage_key=`MARKET_DAILY_BAR`）：** 对 `market_calendar` 中 `date_from ≤ trade_date ≤ date_to` 且 `is_open=1` 的每个日期 t：

```text
rowCount[t]   = COUNT(*) FROM market_daily_bar b JOIN market_instrument i ON i.code=b.code AND i.asset_type='STOCK' WHERE b.trade_date=t
codeCount[t]  = COUNT(DISTINCT b.code) 同上
invalidCount[t] = 按 RESEARCH_FIELD_VALID 谓词统计 t 日非法行数
referenceCodeCount = COUNT(*) FROM market_instrument WHERE asset_type='STOCK'（构建时当前标的表；=5223 现 dev）
coverageRatio = round(codeCount/referenceCodeCount, 6)（referenceCodeCount=0 则 NULL）
status[t] = rowCount==0 ? 'FAIL' : (prevCodeCount!=null && codeCount < 0.8*prevCodeCount ? 'WARN' : 'PASS')
detail_json = {referenceBasis:'CURRENT_INSTRUMENT_TABLE_SURVIVORSHIP_BIASED', prevCodeCount, asOfNote:'coverage vs current instrument table, not historical listing count'}
prevCodeCount 取上一个开市日（按 t 升序）的 codeCount（区间内第一个为 null）
```

**`coverage_summary_json`：** `{tradeDayCount, daysWithoutStockBar, warnDayCount, failDayCount, referenceCodeCount, referenceBasis:'CURRENT_INSTRUMENT_TABLE_SURVIVORSHIP_BIASED', minCodeCount, maxCodeCount, indexCoverage:{indexCode:{rowCount, firstDate, lastDate}}}`；`indexCoverage` 信息性，不参与门禁。

**质量规则（写入 `data_quality_result`；`severity` 固定如下；每规则 `detail` ≤1000）：**

| rule_code | severity | checked_count | failed_count / 条件 |
|---|---|---|---|
| `RESEARCH_AS_OF_VALID` | HIGH | 1 | `asOf` 是开市日且 ≤buildDay 且 `from≤asOf` 失败数 1 否则 0 |
| `RESEARCH_CALENDAR_PRESENT` | HIGH | 1 | 区间内 `market_calendar` 行数 == 0 时 1 |
| `RESEARCH_BAR_DATE_IN_CALENDAR` | HIGH | STOCK bar 行数 | 行的 `trade_date` 不在 `market_calendar` 或 `is_open<>1` 的行数 |
| `RESEARCH_DAILY_HAS_BARS` | HIGH | 区间开市日数 | 没有 STOCK bar 的交易日数 |
| `RESEARCH_FIELD_VALID` | HIGH | STOCK bar 行数 | 非法行数：`high<low`；`close` 非空且 ≤0；`pre_close` 非空且 ≤0；`volume` 非空且 <0；`amount` 非空且 <0；`close/high/low` 均非空且 `close` 不在 `[low-0.0001, high+0.0001]`；`code`/`trade_date` 为空（防御。**空 `pre_close`/空 `close` 不自动算非法**；现有数据 pre_close NULL 24016 行不会导致 FAIL） |
| `RESEARCH_BAR_COVERAGE_DROP` | MEDIUM | 区间开市日数 | 当日 `codeCount < 0.8×前一开市日 codeCount` 的天数 |
| `RESEARCH_COMPONENT_COUNT_MATCH` | HIGH | 3 | 实际计算的三组件 rowCount/checksum 与将要写入的 manifest 不一致项数（应为 0） |

状态映射：`failedCount>0` 时 HIGH→`FAIL`、MEDIUM→`WARN`；否则 `PASS`。整体：任一 FAIL→`FAIL`；否则任一 WARN→`WARN`；否则 `PASS`。`data_quality_result` 行的 `checked_count/failed_count/detail` 按上表；`run_id` = 逻辑 run id；`as_of=asOfTime`；`dataset=datasetVersionId`；`target_date=asOfDate`；`scope='BATCH'`。逐 attempt 的规则明细与统计同步写 `attempt.metrics_json.rules[]`（不可变）。**仅新建 dataset 版本时写入/upsert 质量行；reuse=true 时零写入（不 upsert，旧质量行与 as_of 不变，§4.5）。**

### 4.5 版本、复用与修订

- `version_no` 在命名锁内分配（同一 `dataset_code+as_of_date` 顺序 1,2,3...；任何新建行包括 FAILED 都占用号；不重号）。ID `DSV-<yyyyMMdd>-<0001>`。
- 复用判定：只在 `status='PUBLISHED'`、`checksum` 相同、`checksum_version` 相同、`engine_version` 相同且 `date_from/date_to` 相同（`dataset_code/as_of_date` 同）时复用。reuse=true **零写入**（除本次 attempt 与逻辑 run 头）：不新增/不修改 dataset/component/coverage/`data_quality_result`/lineage 行，旧质量证据与 as_of 保持创建时值；仅新建 attempt（SUCCESS、`metrics_json.reused=true`、datasetVersionId=旧 id）并更新逻辑 run 头，退出 0。下游按旧 datasetVersionId 读取原 quality/coverage。
- 同键不同 checksum（或 checksum_version/engine_version/范围不同）：新建 version_no 下一号，`supersedes_dataset_version_id` 指向此前同 `date_from/date_to` 的最新 PUBLISHED（没有则 null）；旧 PUBLISHED 行/组件/覆盖/质量/lineage 均不改。
- 旧 FAILED 版本不被复用、不阻塞新版本；旧 FAILED 证据保留。下游任何接口只消费 `status='PUBLISHED'` 的 dataset；WARN 可消费但需把 qualityStatus 带到 UI。
- 当前数据同 asOf 重复构建：`asOfTime` 不在 checksum 中、数据未变 → checksum 相同 → 复用，不产生新版本；只有内容/范围/scope/checksumVersion 不同才新版本。`engine_version` 本阶段固定 `p3-07-dataset-v1`；若未来改变计算口径，必须同时升级 checksumVersion/引擎版本并视为新版本（不复用旧版本）。
- **修订检测（不自动改旧版本）**：运行 `dataset-build` 同 asOf/range 时若已存在 PUBLISHED 但 checksum 不同 → 新版本 + supersedes；旧 version 保持可读；可选提供 `verify`（本阶段不要求）重新算同 asOf/range 与最新比较，产生 `REVISION_DETECTED` 证据（未做，列未验）。

### 4.6 血缘（`data_lineage`）

`INSERT IGNORE`，`job_code='RESEARCH_DATASET_BUILD'`，`run_id`=逻辑 run；dataset 版本写入后：

| target_type / target_id | source_type / source_id | relation |
|---|---|---|
| `DATASET_VERSION` / `<dsvId>` | `RUN` / `<runId>` | `DERIVED_FROM` |
| `DATASET_VERSION` / `<dsvId>` | `MARKET_DAILY_BAR` / `<date_from>..<date_to>` | `AGGREGATES` |
| `DATASET_VERSION` / `<dsvId>` | `MARKET_CALENDAR` / `<date_from>..<date_to>` | `AGGREGATES` |
| `DATASET_VERSION` / `<dsvId>` | `MARKET_INDEX_BAR` / `<date_from>..<date_to>` | `AGGREGATES` |

- 失败版本也写同组边（证明其来源）；不动 B0/B3 既有边。`source_type` 长度 `MARKET_DAILY_BAR`=15、`MARKET_INDEX_BAR`=16 ≤ `varchar(24)`。

### 4.7 读接口字段（详见 §8）

- `GET /quant/research/dataset-versions` 列表：id、datasetCode、versionNo、scope、asOfDate、dateFrom、dateTo、rowCount、checksum、qualityStatus、status、createdAt、supersedesDatasetVersionId、engineVersion。
- 详情附带 `components[]`、`coverageSummary`、`quality[]`（`data_quality_result` 同 dataset 最新 run 行）、`lineageEdges[]`、`sourceRefs`、`limitations`。覆盖端点返回逐日 items（默认区间全部，返回上限 2000 行；超过要求传 from/to；不静默截断——`total` 真实）。

---

## 五、UniverseSnapshot 构建、过滤与幂等

### 5.1 请求与不变量

```json
{
  "universeKind": "INDUSTRY",
  "asOfDate": "2026-12-25",
  "datasetVersionId": "DSV-20261225-0001",
  "standardCode": "SW2021",
  "industryCode": "SW21-MED",
  "industrySnapshotId": null,
  "includeDescendants": true,
  "filters": { "requireBarOnT": true }
}
```

- `universeKind` 仅 `ALL_A_SHARE` / `INDUSTRY`。`asOfDate` 是 `yyyy-MM-dd`；必须存在 `datasetVersionId` 且 `status='PUBLISHED'`；`dataset.as_of_date == asOfDate` 否则 1000 `UNIVERSE_ASOF_MISMATCH`。
- `ALL_A_SHARE`：不接受非空 `industryCode`/`industrySnapshotId`（`INVALID_UNIVERSE_REQUEST`）；基础候选 = `market_instrument` 中 `asset_type='STOCK'` 的全部代码（当前 5223；不按上市日/状态历史筛）。
- `INDUSTRY`：`industryCode` 必填；`industrySnapshotId` 缺省时按 `standardCode`（缺省 `SW2021`）+ `asOfDate` 用 §3.1 解析；显式 snapshot 必须存在、`as_of_date ≤ asOfDate`（`INDUSTRY_SNAPSHOT_FUTURE`）、且是 `standardCode` 的快照；`industryCode` 必须在该快照节点中（`INDUSTRY_CODE_NOT_FOUND`）。基础候选 = 该节点子树（`includeDescendants` 默认 true）成员去重；`includeDescendants=false` 只取直接挂在该节点的成员。
- **不变量**：`limitations_json` 必含 `LIST_DATE_UNAVAILABLE`、`INSTRUMENT_STATUS_NOT_HISTORICAL`；`ALL_A_SHARE` 另含 `SURVIVORSHIP_BIAS_RISK`；`INDUSTRY` 快照 `is_official=0` 时含 `INDUSTRY_SNAPSHOT_NON_OFFICIAL`；使用了 T 日 bar 过滤时含 `DAILY_BAR_NO_VISIBLE_AT`；使用 `minAvgAmount20` 时含 `AMOUNT20_FILTER_USES_DATASET_RANGE`；行业快照 `DATE(captured_at) > asOfDate` 时含 `INDUSTRY_SNAPSHOT_CAPTURED_AFTER_ASOF`。`limitations_json` 是字符串数组，别名为 `limitations`。允许过滤后 `codeCount=0`（空行业/全部被排除）：仍可生成 PUBLISHED 快照（空 items、排除计数对平）供证据查看；但不得用于因子批（`EMPTY_UNIVERSE`）。

### 5.2 规范化过滤条件（filters）

允许键与默认值（未知键 → 1000 `UNSUPPORTED_FILTER:<key>`，绝不忽略）：

| 键 | 默认 | 类型/允许值 | 说明/排除顺序 |
|---|---|---|---|
| `requireBarOnT` | `true` | boolean | T 日该代码在 `market_daily_bar`（STOCK）有行（任意 trade_status）。无 bar → `NO_BAR_ON_T` |
| `excludeTradeStatuses` | `[]` | string[]，元素 ∈ {`NORMAL`,`LIMIT_UP`,`LIMIT_DOWN`,`SUSPENDED`}；去重并排序；`null` 视同 `[]` | 仅当 T bar 存在且 `trade_status` ∈ 列表 → `TRADE_STATUS_EXCLUDED` |
| `markets` | `null` | string[]（如 `SSE`,`SZSE`）或 null；去重排序；空数组=不限 | 当前 `market_instrument.market` ∈ 列表；否则 `MARKET_FILTER` |
| `boards` | `null` | string[]（如 `主板`,`创业板`,`科创板`）或 null；去重排序；空数组=不限 | 当前 `market_instrument.board` ∈ 列表；否则 `BOARD_FILTER` |
| `minAvgAmount20` | `null` | 非负数字/字符串，最多 2 位小数，Java `BigDecimal` ≥0 | 近 20 个开市日均值门槛；计算与判定见 §5.3；不足 20 日有值 → `INSUFFICIENT_HISTORY_FOR_AMOUNT20`，均值不足 → `MIN_AVG_AMOUNT20` |

- **不支持并拒绝**的键：`minListDays`、`minListingDays`、`excludeST`、`excludeNewListing`、`assetTypes`、`listDateAfter`、`delistDateBefore` 及任何未列出键 → 1000 `UNSUPPORTED_FILTER:<key>`（响应说明因 `list_date/delist_date` NULL、无历史状态/名称而无法诚实计算；不带字段静默忽略）。
- **规范化 JSON**（用于 checksum，键按字典序、紧凑无空白）：`{"boards":null,"excludeTradeStatuses":[],"markets":null,"minAvgAmount20":null,"requireBarOnT":true}`；`minAvgAmount20` 用 `stripTrailingZeros().toPlainString()`（如 `50000000`），数字 0 写 `0`；`markets/boards/excludeTradeStatuses` 数组元素按字符串字典序排序去重；`null` 与非空数组原样。请求未给 `filters` 时等价于默认值。

### 5.3 过滤算法（确定性顺序，每个代码只记第一个排除原因）

```text
T = request.asOfDate; ds = datasetVersion; snapshot = resolveIndustry(...)（INDUSTRY 时）
baseCodes =
  ALL_A_SHARE: SELECT code,name,market,board FROM market_instrument WHERE asset_type='STOCK' ORDER BY code
  INDUSTRY:   distinct members of snapshot subtree (includeDescendants) ORDER BY code
baseCount = |baseCodes|

// 20 日均额前置检查（若需要）：
days20 = SELECT trade_date FROM market_calendar WHERE is_open=1 AND trade_date<=T ORDER BY trade_date DESC LIMIT 20
         （过滤到 ds.date_from..ds.date_to；若其日期跨度不在 dataset 范围内或 ds.date_from > min(days20) → 1000 FILTER_LOOKBACK_INSUFFICIENT）
amountByCode = SELECT code, trade_date, amount FROM market_daily_bar
               WHERE trade_date IN days20 AND code IN baseCodes（且行是 STOCK 标的）

for code in baseCodes (code 升序):
   inst = instrumentMap[code]
   if inst == null: exclude 'NOT_IN_INSTRUMENT'; continue
   if inst.asset_type != 'STOCK': exclude 'NOT_STOCK_ASSET'; continue
   if markets != null && inst.market not in markets: exclude 'MARKET_FILTER'; continue
   if boards != null && inst.board not in boards: exclude 'BOARD_FILTER'; continue
   barT = barMap[code]  // SELECT code,trade_date,trade_status FROM market_daily_bar WHERE trade_date=T AND code IN baseCodes
   if requireBarOnT && barT == null: exclude 'NO_BAR_ON_T'; continue
   if barT != null && barT.trade_status in excludeTradeStatuses: exclude 'TRADE_STATUS_EXCLUDED'; continue
   if minAvgAmount20 != null:
      vals = amountByCode[code] restricted to days20
      if vals.size < 20 或任一 amount == null: exclude 'INSUFFICIENT_HISTORY_FOR_AMOUNT20'; continue
      avg = sum(vals)/20 (BigDecimal); if avg < minAvgAmount20: exclude 'MIN_AVG_AMOUNT20'; continue
   include code → item {code,name,market,board, industryCode: (INDUSTRY ? snapshot.memberIndustry[code] : null)}

excludedSummary = map reason→count; excludedCount = baseCount − codeCount == Σ counts（断言）
```

- **顺序固定**：`NOT_IN_INSTRUMENT → NOT_STOCK_ASSET → MARKET_FILTER → BOARD_FILTER → NO_BAR_ON_T → TRADE_STATUS_EXCLUDED → INSUFFICIENT_HISTORY_FOR_AMOUNT20 → MIN_AVG_AMOUNT20`。同代码只计第一个原因（因此 summary 可加总）。
- `requireBarOnT=false` 且 `excludeTradeStatuses` 非空时：无 T bar 的代码不因 trade_status 被排除（没有状态可判），保持 include；`excludeTradeStatuses` 仅在 bar 存在时生效。
- `minAvgAmount20`：20 个开市日必须是 `market_calendar` 中 `trade_date ≤ T` 且 **全部落在 dataset 范围 `[date_from,date_to]` 内**（因为只能使用数据集版本内的数据）；若 dataset 范围不够 20 个开市日 → 整个创建拒绝 `FILTER_LOOKBACK_INSUFFICIENT`（不能只用有值日凑平均）。某代码 20 日中缺行或 amount NULL → `INSUFFICIENT_HISTORY_FOR_AMOUNT20`。
- SQL 查询为只读；`baseCodes` 的 `market/board/name` 是冻结时当前标的表值（非历史），limitation 已声明。

### 5.4 checksum、ID 与幂等创建

```text
UNIVERSE_V1
universeKind=<ALL_A_SHARE|INDUSTRY>
asOfDate=<yyyy-MM-dd>
datasetVersionId=<datasetVersionId>
industrySnapshotId=<snapshotId or empty>
industryCode=<code or empty>
includeDescendants=<1|0>
filters=<canonical filters JSON（§5.2）>
code|<code>
...（按 code ASCII 升序，每行 LF）
```

每行 LF 结尾；`SHA-256(UTF-8)` 小写 hex；`universe_snapshot_id = 'US-' + yyyyMMdd(asOfDate) + '-' + checksum.substring(0,12)`。`checksum_version='UNIVERSE_V1'`。

**创建事务（幂等/并发）：**

1. 在事务内先 `SELECT ... FROM quant_universe_snapshot WHERE checksum=?`；存在 → 直接返回该行 + `reused=true`（不重复插 item；不改任何行）。
2. 否则计算 items/excludedSummary/limitations/checksum；`INSERT` header（用 `INSERT IGNORE` 或捕获 duplicate）→ 若 duplicate（并发同 checksum）回滚重读并返回 existing；否则 `INSERT` 全部 items（批量）→ 写 `data_lineage`（§5.6）→ 写 `audit_log`（仅新建）→ COMMIT。
3. 写事务失败回滚全部（无半快照）；`audit_log` 与 header/items 同事务。
4. 返回详情 + `reused`（新建 false / 复用 true）。

- 同 checksum 复用不需要 requestId；`universe_snapshot_id` 由 checksum 决定（见上）；任何字段（含 filters、includeDescendants、industrySnapshotId、dataset 版本）变化 → checksum 变 → 新 id。
- 不同 `universeKind`/不同 industry 等只要 checksum 唯一键保证不冲突；`uk_universe_snapshot_checksum(checksum)` 强制。

### 5.5 校验与错误（示例）

- 未知 dataset → `DATASET_VERSION_NOT_FOUND`；dataset 为 FAILED → `DATASET_VERSION_NOT_PUBLISHED`；asOf 不等 → `UNIVERSE_ASOF_MISMATCH`。
- `INDUSTRY` + 显式 snapshot 的 `as_of_date > asOfDate` → `INDUSTRY_SNAPSHOT_FUTURE`；没有生效快照 → `INDUSTRY_SNAPSHOT_NOT_AVAILABLE`；行业 code 不存在 → `INDUSTRY_CODE_NOT_FOUND`。
- 过滤未知键 → `UNSUPPORTED_FILTER:<key>`；类型不符 → `INVALID_UNIVERSE_REQUEST: <field>`；`ALL_A_SHARE` 带行业字段 → `INVALID_UNIVERSE_REQUEST`；`INDUSTRY` 缺 industryCode → 同；`minAvgAmount20<0`/小数位>2 → `INVALID_UNIVERSE_REQUEST`。
- 这些都是 `resultCode=1,errorCode=1000`，`errorInfo` 以 reasonCode 开头；不创建任何 snapshot/item/audit 行（校验先于写）。

### 5.6 血缘与响应摘要

- 写：`UNIVERSE_SNAPSHOT/us DERIVED_FROM DATASET_VERSION/ds`；`INDUSTRY` 另 `UNIVERSE_SNAPSHOT/us DERIVED_FROM INDUSTRY_SNAPSHOT/snap`；`job_code='RESEARCH_UNIVERSE_BUILD'`，`run_id=null`；`INSERT IGNORE`。
- 详情返回 `industry` 解析摘要（standardCode、snapshotId、asOfDate、authority、isOfficial、isPoc、licenseNote）供 UI 标非官方；`dataset` 摘要（datasetVersionId、asOfDate、checksum、qualityStatus）供级联校验。

---

## 六、因子目录、FactorBatch、覆盖与异常

### 6.1 定义 hash（`FACTOR_DEF_V1`）与 9 个 v1 回填

```text
FACTOR_DEF_V1
metricCode=<metric_code>
version=<version>
metricName=<metric_name>
category=<category or empty>
unit=<unit or empty>
direction=<HIGHER|LOWER|NEUTRAL>
formula=<formula or empty>
windowDays=<int or empty>
minHistoryBars=<int or empty>
dataSource=<data_source or empty>
dependencies=<canonical JSON array of strings, sorted, compact；无则 []>
```

每行 LF 结尾；`SHA-256(UTF-8)` 小写 hex。`dependencies` 排序去重；`dependencies_json` 存数组（同样排序）。回填字段：

| metric_code | min_history_bars | data_source | dependencies |
|---|---|---|---|
| `TREND_STRENGTH` | 60 | `MARKET_DAILY_BAR` | `["market_daily_bar.close"]` |
| `ROC20` | 21 | `MARKET_DAILY_BAR` | `["market_daily_bar.close"]` |
| `VOL20` | 21 | `MARKET_DAILY_BAR` | `["market_daily_bar.close"]` |
| `AMT20` | 20 | `MARKET_DAILY_BAR` | `["market_daily_bar.amount"]` |
| `RSI14` | 15 | `MARKET_DAILY_BAR` | `["market_daily_bar.close"]` |
| `MA20` | 20 | `MARKET_DAILY_BAR` | `["market_daily_bar.close"]` |
| `MA60` | 60 | `MARKET_DAILY_BAR` | `["market_daily_bar.close"]` |
| `CLOSE_MA20_DIST` | 20 | `MARKET_DAILY_BAR` | `["market_daily_bar.close"]` |
| `MA20_SLOPE` | 25 | `MARKET_DAILY_BAR` | `["market_daily_bar.close"]` |

- 这些阈值精确对应现 `QuantMetricService.calc` 的 `if (n >= ...)`：20→MA20/CLOSE_MA20_DIST/AMT20；21→ROC20/VOL20；15→RSI14；60→MA60/TREND_STRENGTH；25→MA20_SLOPE。公式/名称/unit/description 原样不变；`version` 仍 `v1`。
- `FactorCatalogService` 读当前 `quant_metric` 并验证 `quant_metric_version(metric_code, metric_version)` 的 `definition_hash` 与按当前字段复算的 hash 一致 → `definitionVerified=true`；否则 false 并在 API 标记（不静默当有效）。`FactorBatchService` 必须要求 version 行存在且 hash 一致，否则 1000 `METRIC_VERSION_NOT_FOUND`。

### 6.2 FactorBatch 请求与处理流程

```json
{ "universeSnapshotId": "US-20261225-xxxxxxxxxxxx", "metricCodes": ["MA20", "AMT20"] }
```

`metricCodes` 省略/空 = `SELECT metric_code FROM quant_metric WHERE status='ACTIVE' ORDER BY category, metric_code`（现 9 个）；去重；未知 code → 1000 `METRIC_NOT_FOUND`（整个请求不建任何批）；`metric_code` 存在但无 version 行/`definition_hash` 不匹配 → 1000 `METRIC_VERSION_NOT_FOUND`（整个请求不建批）。`universeSnapshotId` 不存在/非 PUBLISHED → 1000；`universe.codeCount == 0` → 1000 `EMPTY_UNIVERSE`；`universe.codeCount > quant.research.factor-batch.max-universe-size`（默认 1000）→ 1000 `FACTOR_BATCH_TOO_LARGE`。`tradeDate` 不在请求中（如需传则必须等于 universe.as_of_date，否则 1000；建议不传）。

**逐 metric 算法（获取/复用）：**

```text
u = universe; ds = dataset(u.dataset_version_id)
assert u.status=PUBLISHED & ds.status=PUBLISHED & ds.as_of_date=u.as_of_date (否则已拒绝)
items = sorted SELECT code FROM quant_universe_snapshot_item WHERE universe_snapshot_id=u.id
winFrom = max(ds.date_from, u.as_of_date.minusDays(250))  // 与 legacy 的 250 自然日窗口一致
bars = SELECT code,trade_date,close,amount FROM market_daily_bar
        WHERE code IN items AND trade_date BETWEEN winFrom AND u.as_of_date ORDER BY code,trade_date
barsChecksum = sha256(lines "code|trade_date|close|amount\n" (null→\N; decimal toPlainString))
barsChecksum prefix = "FACTOR_BARS_V1\n"

for metric in metricCodes:
  v = quant_metric_version[metric, quant_metric.version]  // 精确 hash
  inputChecksum = FACTOR_INPUT_V1(...见下)
  existing = SELECT * FROM quant_factor_batch WHERE metric_code=? AND metric_version=? AND definition_hash=?
             AND trade_date=u.as_of_date AND dataset_version_id=u.dataset_version_id AND universe_snapshot_id=u.id
             AND engine_version=? AND input_checksum=? AND status='SUCCESS' ORDER BY created_at DESC, batch_id DESC LIMIT 1
  if existing != null: 响应该批 + reused=true; continue
  compute values (6.3/6.4) in memory;
  BEGIN TX:
    SELECT * FROM quant_universe_snapshot WHERE universe_snapshot_id=? FOR UPDATE
    re-check existing SUCCESS（同上，避免并发重复）
      if exists: COMMIT; 返回 reused
    batchId = 'FB-' + yyyyMMdd(tradeDate) + '-' + randomHex12（检查未被占用）
    INSERT quant_factor_batch (status='SUCCESS', started_at=now, finished_at=now, counts, missing_reasons_json, stats_json, created_by=user)
    INSERT quant_factor_value 批量（每个 code 恰一行）
    INSERT IGNORE data_lineage（3 条边，见 6.6）
    INSERT audit_log (operation='QUANT_FACTOR_BATCH_CREATE', entity_id=batchId, detail<=500)
  COMMIT
  on 计算/校验异常（事务前）: 新 tx INSERT quant_factor_batch(status='FAILED', error_code, error_msg, 0 values)；response status FAILED
```

**`FACTOR_INPUT_V1` canonical：**

```text
FACTOR_INPUT_V1
metricCode=<metric_code>
metricVersion=<version>
definitionHash=<definition_hash>
engineVersion=<engine_version>
tradeDate=<yyyy-MM-dd>
datasetVersionId=<id>
datasetChecksum=<dataset.checksum>
universeSnapshotId=<id>
universeChecksum=<universe.checksum>
barsChecksum=<barsChecksum hex>
```

每行 LF 结尾；SHA-256 小写 hex。`barsChecksum` 的构成：`FACTOR_BARS_V1\n` 前缀 + 按 `(code, trade_date)` 排序的每行 `code|trade_date|close|amount`（NULL→`\N`；decimal `toPlainString`；行尾 LF）。`engineVersion='quant-factor-v1'`（常量）。`inputChecksum` 同时绑定 dataset/universe checksum 与实际 bars；源表修订 → barsChecksum 变 → 不复用旧批。

### 6.3 共享公式引擎与每个代码的结果判定

- `FactorCalculator.calc(List<Bar>)`：从 `QuantMetricService.calc` 抽取的**同一套公式**（`TREND_STRENGTH`/`ROC20`/`VOL20`/`AMT20`/`RSI14`/`MA20`/`MA60`/`CLOSE_MA20_DIST`/`MA20_SLOPE`），仅把 `private` 提为共享类；旧 `compute()` 改为调用它并在结果上保持完全相同（数值/精度）。现有逻辑：过滤 `close != null && close>0` 的 bars 后按日期升序计算；`amount` null 按 0（与 legacy 一致）；输出仅包含满足阈值的指标。
- 对每个 universe code（按 code 升序，全部必落一行）：

| 条件（按顺序） | valueStatus | reason_code | value |
|---|---|---|---|
| T 日无 bar 行（在窗口/数据集中） | `MISSING` | `NO_BAR_ON_T` | null |
| T 日 `close` 为空或 ≤0 | `INVALID` | `INVALID_CLOSE_ON_T` | null |
| 窗口内有效 bars 数（close 非空>0）< `min_history_bars` | `MISSING` | `INSUFFICIENT_HISTORY` | null |
| 共享引擎结果不含该 metric（阈值满足但异常） | `MISSING` | `FORMULA_NOT_AVAILABLE` | null |
| 结果非有限（NaN/Infinity） | `INVALID` | `NON_FINITE_VALUE` | null |
| 其他 | `OK` | null | `BigDecimal.valueOf(v).setScale(6, HALF_UP)` |

- value 6 位小数（与旧 `quant_metric_value` 精度一致）；`MISSING`/`INVALID` value 必须 SQL NULL；`reason_code` 仅上述枚举（并保留未知值透传不行：枚举校验）。`value_count` = status OK 行数，`missing_count` = MISSING 行数，`invalid_count` = INVALID 行数，`coverage_ratio = value_count / universe_size` 6 位 HALF_UP。
- **异常（在整批 OK 值上，跨代码横截面）：** n=value_count；若 n≥5：median = 排序后中位数（偶数取中间两数平均）；dev_i = |x_i − median|；MAD=median(dev_i)。若 MAD > 0：`modifiedZ_i = 0.6745 × (x_i − median) / MAD`；若 |modifiedZ_i| > 8.0 → `anomaly_flags_json = ["EXTREME_ROBUST_Z"]`。MAD=0 或 n<5 → 不标；不缩尾、不改 value。`anomaly_count` = 有 ≥1 flag 的 OK 行数。`stats_json` = `{anomalyRuleVersion:'ROBUST_Z_8_V1', n, median, mad, threshold:8.0}`（数值用 double 或十进制字符串；同批可复算）。
- `missing_reasons_json` = `{"INSUFFICIENT_HISTORY":...,"NO_BAR_ON_T":...,"INVALID_CLOSE_ON_T":...,"FORMULA_NOT_AVAILABLE":...,"NON_FINITE_VALUE":...}`（包含 0 值键；与值行聚合一致）。
- **legacy parity（v1.1 明确）：** 只比较旧 `compute` **实际输出该 metric key** 且 batch `value_status='OK'` 的 `(code,metric)` 对，两值必须相等（6 位）；旧 compute 未输出 key 时 batch 必须为非 OK（`MISSING`/`INVALID`），不得把 null 当数值比较；batch 不写 `quant_metric_value`。测试夹具：小 universe + 短窗口，同时含「历史足够 → 9 指标 OK」与「历史不足 → 该 metric 缺 key → MISSING」两组代码，覆盖两分支；另含 close 空/≤0、amount 空。

### 6.4 写入事务、失败与复用细节

- 计算在事务外/只读完成；结果在单事务内写 batch + values + lineage + audit；事务失败回滚（无半写），再以新连接写 FAILED 批（不写 values/lineage；`error_code` 为 `FACTOR_COMPUTE_FAILED`/`FACTOR_WRITE_FAILED` 等，`error_msg` ≤500）。
- 复用判定字段全匹配：`metric_code, metric_version, definition_hash, trade_date, dataset_version_id, universe_snapshot_id, engine_version, input_checksum` 且 `status='SUCCESS'`；重复 POST 返回已有批 `reused=true`（响应不写值/不写 audit），不改旧批/旧值。若同键只有 FAILED → 不复用，新建批重算。
- FAILED 批无 `quant_factor_value`；`batch_id` 新生成；响应 200（`resultCode=0`）并在 `batches[].status='FAILED'` + errorCode/errorMsg；若请求级校验失败则整体 1000。
- 单次 POST 的多个 metric：按 `metricCodes` 顺序逐个处理；某 metric 计算/写入失败不影响已成功批次，也不阻止后续 metric（响应给出各批状态）；全部完成后返回。请求级校验（universe/dataset/metric 不存在/超限）在建批前统一做，失败整体 1000。
- 读：`GET .../factor-batches/{id}` 返回 `metricName`（取 version 行）、`definitionVerified`（应 true）、counts、missingReasons、stats、lineage、error；`values` 的真实分页与过滤见 §8。

### 6.5 运行形态与 PHASE3-08 边界

- v1 因子批由 quant 服务同步执行（Java 共享引擎）；`max-universe-size` 默认 1000 可配置（本项目单实例、MySQL；不新增 worker）。
- 全市场（5000+）×9 的规模化执行、流/批一致性、factor 验证（IC/RankIC 等）在 PHASE3-08；3-08 必须继续使用 `quant_metric_version/definition_hash` 的同一目录口径（可换 Spark 实现但需对拍）。
- 不提供修改/删除批次、手工插值、人工补漏 API；修复数据→新 datasetVersion→新批；旧批永远可查。

---

## 七、基准与行业等权（实现级）

### 7.1 基准目录与查找

- `GET /quant/research/benchmarks`：从 `quant_benchmark` 读 `status='ACTIVE'`：`indexes[]`（INDEX 行）与 `industryEqualWeight`（INDUSTRY_EQUAL_WEIGHT 模板）。未知/非 ACTIVE 的 benchmarkCode 请求 → 1000 `BENCHMARK_NOT_FOUND`。
- `GET /quant/research/benchmarks/series`：`benchmarkCode`（必须是 INDEX 基准）、`datasetVersionId`（必须 PUBLISHED）、`from/to` 可选（默认 dataset.date_from / dataset.as_of_date；须在 dataset 范围内，否则 1000 `BENCHMARK_RANGE_INVALID`）。
- `GET /quant/research/benchmarks/industry-equal-weight`：`industryCode` 必填、`standardCode` 默认 `SW2021`、`datasetVersionId` 必填、`industrySnapshotId` 可选、`from/to` 同上。
- 区间内的日期集合 = `market_calendar` 中 `from ≤ trade_date ≤ to` 且 `is_open=1` 的日期（升序）；每个日期都返回一项（含 status），不跳过无数据日。

### 7.2 指数序列（`INDEX_CLOSE_V1`）

```text
for t in tradingDays(from,to):
  row = market_index_bar[index_code, t]（dataset 范围内，不限定 dataset code）
  if row == null: item(t, dailyReturn=null, status='MISSING', reasonCode='NO_INDEX_BAR')
  else if row.close == null || row.close <= 0: status='MISSING', reasonCode='NULL_CLOSE'
  else:
     prev = 最近一个 t' < t 的 market_index_bar[index_code, t']（在 dataset [date_from,date_to] 内；按 trade_date desc limit 1）
     if prev == null || prev.close == null || prev.close <= 0:
        status='MISSING', reasonCode='NO_PREV_CLOSE'
     else:
        dailyReturn = (row.close / prev.close - 1)（BigDecimal，12 位小数 HALF_UP）；status='OK'
```

- 响应每项含 `tradeDate`、`close`（当日指数收盘，可为 null）、`dailyReturn`（可为 null）、`status`（`OK|MISSING`）、`reasonCode`（null 或上列）；`summary`：`days/okDays/missingDays`；响应头带 `benchmarkCode/name/type/methodVersion/datasetVersionId/from/to/source/isPoc/limitations`。
- `source='MARKET_INDEX_BAR'`、`isPoc=true`、`limitations` 含 `PUBLIC_POC_INDEX_DATA_NOT_LICENSED`、`INDEX_PRICE_RETURN_NO_DIVIDENDS`、`NOT_INVESTABLE_REFERENCE`。
- 前值必须取 dataset 范围内 `< t` 的最近有值 bar（不跨出 dataset 范围读当前表未来数据）；首日无前值时给 `null+NO_PREV_CLOSE`，不伪造。

### 7.3 行业等权序列（`INDUSTRY_EW_DAILY_V1`）

```text
for t in tradingDays(from,to):
  if industrySnapshotId 显式: snap = byId；要求 snap.standard_code==standardCode 且 snap.as_of_date <= from（否则 1000 INDUSTRY_SNAPSHOT_FUTURE/BENCHMARK_NOT_FOUND）
  else: snap = resolveLatestEffective(standardCode, asOf=t)（§3.1；无则 status='MISSING', reason='INDUSTRY_SNAPSHOT_NOT_AVAILABLE'）
  nodes = subtree(snap, industryCode, includeDescendants=true); codes = distinct members
  if industryCode 不在 snap -> status='MISSING', reason='INDUSTRY_CODE_NOT_FOUND_IN_SNAPSHOT'
  eligible = []
  for code in codes:
     b = stock bar at t（dataset 范围内 market_daily_bar；asset STOCK）
     if b == null || b.close == null || b.close<=0 || b.pre_close == null || b.pre_close<=0 || b.trade_status=='SUSPENDED': skip
     eligible.add(code)
  if subtree member count == 0: status='MISSING', reason='NO_SUBTREE_MEMBERS'
  else if eligible empty: dailyReturn=null, status='MISSING', reason='NO_ELIGIBLE_MEMBER'
  else: dailyReturn = sum(b.close / b.pre_close - 1 for eligible) / eligible.size（BigDecimal，12 位 HALF_UP）；status='OK'
  item = {tradeDate:t, dailyReturn, eligibleCount:eligible.size, subtreeMemberCount:codes.size,
          coverageRatio: eligible/size (6 位 HALF_UP), industrySnapshotId:snap.snapshot_id,
          industrySnapshotAsOfDate:snap.as_of_date, status, reasonCode}
```

- 用 **当天 t 生效** 的行业快照（普通模式）；不使用 `as_of_date > t` 的快照；无显式 snapshot 时每天可在 `industrySnapshotId` 上不同（快照切换日体现），响应 `items[].industrySnapshotId` 记录所用快照。
- 合格成员条件明确：t 日在 dataset 内有 STOCK bar、`close>0`、`pre_close>0`、`trade_status≠'SUSPENDED'`；`pre_close` NULL（现有数据有此情况）不计入也不报错；跌停/涨停仍计入（研究参考，不模拟可交易性）。
- 平均用 `BigDecimal` 求和后除 `eligibleCount`（scale=12，HALF_UP）；`coverageRatio` scale=6 HALF_UP。`industryCode` 对应树中任意节点（L1/L2/任意层）；成员即该节点子树叶子/挂载成员；空子树→`NO_SUBTREE_MEMBERS`。
- 响应头：`industryCode`、`industryName`（由解析到的快照节点，若日间不同以最后一个？统一返回请求 industryCode 与 standardCode；`industryName` 可省或取首次解析；契约以 `items[].industrySnapshotId` 为准）、`standardCode`、`methodVersion`、`datasetVersionId`、`from/to`、`limitations`（`NOT_INVESTABLE_REFERENCE`、`INDUSTRY_EQUAL_WEIGHT_DAILY`、`PRICE_RETURN_USES_PRE_CLOSE`、`NO_TRADING_COST`、`NO_DIVIDEND_ADJUSTMENT`、`ASOF_SNAPSHOT_PER_DAY`）；`summary`。

### 7.4 限制

- 两个基准都只供研究对照：不含分红/费用/换手/交易限制；指数数据来自公开 POC，未取得交易所正式授权；不可当作可交易收益承诺。
- 指数序列不做复权；`market_index_bar` 是价格指数（现有采集）。行业等权用 `pre_close` 作为前收（前收可能为除权参考价），仅用 `close/pre_close-1` 的等权平均；3-08 若要更细口径（如自由流通市值加权、总收益）须另立方法版本，不修改 `INDUSTRY_EW_DAILY_V1` 的语义。

---

## 八、API 契约（经 gateway 9000 → quant 9045）

### 8.1 通用约定

- 统一 `Result<T>`（`resultCode/errorCode/errorInfo/data`）；成功 `resultCode=0`；业务错误 `resultCode=1,errorCode=1000` 且 `errorInfo` 含稳定 `reasonCode`（格式 `REASON_CODE: 说明`）；权限错误文案沿用 `QuantPermission`：`无权限: 需要权限 QUANT_VIEW…` / `QUANT_MANAGE…`。
- gateway 既有路由 `Path=/quant/**` 已覆盖 `/quant/research/**`，不需改 gateway/compose。
- 所有 `/quant/research/**` 先校验网关 `X-User-Roles` 含 `QUANT_VIEW`（读）或 `QUANT_MANAGE`（写）；写请求另需非空 `X-User-Name`（trim 后 1..64），缺失 → 1000 `MISSING_OPERATOR: 缺少操作人 X-User-Name`。
- 日期参数 `yyyy-MM-dd`（非法格式 → 1000 `INVALID_DATE_FORMAT`）；datetime 输出 ISO-8601 带 `+08:00`；空值是 `null` 不写 0；列表 `limit` 默认 20（可指定 1..200），`offset` 默认 0（或 items/values 默认 limit 100/最大 500，见各端点）；列表统一返回 `{items, total, limit, offset}`，`total` 是真实 COUNT（不是猜的）；**没有服务端真实分页的端点不提供 offset，也不假造分页**。
- 未知 id 的 GET 详情统一 1000（reasonCode 见 §8.4）；列表无记录返回 200 + `items:[]` + `total:0`。
- 所有响应可加字段不破坏旧字段；`asOf*`/`authority`/`isOfficial`/`isPoc`/`licenseNote`/`limitations` 属于契约必需，不得省略或用默认值掩盖。

### 8.2 端点总表

| 方法与路径 | 参数（querystring）/请求体 | 返回 data（要点） |
|---|---|---|
| `GET /quant/research/overview` | — | `{industrySnapshots:[…], latestDatasetVersions:[…], latestFactorBatches:[…], counts:{…}}`；只读摘要 |
| `GET /quant/research/industries/snapshots` | `standardCode?`, `status?`(默认 PUBLISHED), `limit?`, `offset?` | 列表头摘要：`snapshotId, standardCode, standardName, standardVersion, asOfDate, authority, isOfficial, isPoc, sourceName, licenseRef, licenseNote, capturedAt, nodeCount, rootCount, memberCount, maxDepth, checksum, status` |
| `GET /quant/research/industries/tree` | `standardCode?`, `asOf?`, `snapshotId?` | `asOf, standards:[{standardCode, standardName, standardVersion, snapshotId, snapshotAsOfDate, requestedAsOf, resolution, exactAsOfMatch, reasonCode, authority, isOfficial, isPoc, sourceName, sourceUrl, licenseRef, licenseNote, capturedAt, capturedAfterAsOf, nodeCount, rootCount, memberCount, maxDepth, roots:IndustryTreeNode[], orphans:IndustryOrphanNode[], warnings:IndustryWarning[]}]` |
| `GET /quant/research/industries/members` | `industryCode` 必填；`standardCode?`(默认 SW2021)，`asOf?`, `snapshotId?`, `includeDescendants?`(默认 true) | 解析摘要（含 `capturedAt/capturedAfterAsOf:boolean/warnings:IndustryWarning[]`）+ `industryCode/industryName/includeDescendants/memberCount/members:[{code,name,industryCode,industryName}]`；无快照→`snapshotId:null, resolution:'NO_SNAPSHOT', reasonCode:'INDUSTRY_SNAPSHOT_NOT_AVAILABLE', members:[]`；不可达节点→1000 `INDUSTRY_CODE_NOT_REACHABLE` |
| `GET /quant/research/dataset-versions` | `datasetCode?`, `asOfDate?`, `status?`, `limit?`, `offset?` | 版本摘要列表（§8.3） |
| `GET /quant/research/dataset-versions/{id}` | — | 版本详情：字段 + `components[]` + `coverageSummary` + `quality[]` + `lineageEdges[]` + `sourceRefs` + `limitations` |
| `GET /quant/research/dataset-versions/{id}/coverage` | `from?`, `to?` | `{datasetVersionId, from, to, total, items:[{tradeDate,rowCount,codeCount,referenceCodeCount,coverageRatio,invalidRowCount,status}]}`；期间 >2000 行且未缩窄 → 1000 `COVERAGE_RANGE_TOO_LARGE` |
| `GET /quant/research/universe-snapshots` | `datasetVersionId?`, `asOfDate?`, `industryCode?`, `limit?`, `offset?` | universe 摘要列表 |
| `GET /quant/research/universe-snapshots/{id}` | — | 头 + `filters` + `excludedSummary` + `limitations` + `dataset` 摘要 + `industry` 解析摘要 + `checksum` + `frozenAt` + `createdBy/At` |
| `GET /quant/research/universe-snapshots/{id}/items` | `code?`, `industryCode?`, `limit?`(默认 100 最大 500), `offset?` | `{items:[{code,name,market,board,industryCode}], total, limit, offset}`（code 升序） |
| `POST /quant/research/universe-snapshots` | 请求体见 §5.1；`QUANT_MANAGE` + `X-User-Name` | 详情 + `reused`；校验错 1000（reasonCode） |
| `GET /quant/research/factors` | — | `{items:[{metricCode,metricName,category,unit,direction,formula,windowDays,minHistoryBars,dataSource,dependencies:[...],description,version,definitionHash,definitionVerified,status}]}` |
| `GET /quant/research/factors/{metricCode}/versions` | — | `{metricCode, items:[{version, metricName,…definitionHash, status, createdBy, createdAt}]}`（version 升序）；未知 metric → `METRIC_NOT_FOUND` |
| `POST /quant/research/factor-batches` | `{universeSnapshotId, metricCodes?}`；`QUANT_MANAGE` + `X-User-Name` | `{tradeDate,datasetVersionId,universeSnapshotId,engineVersion,batches:[batchDetail+reused]}` |
| `GET /quant/research/factor-batches` | `metricCode?`, `tradeDate?`, `universeSnapshotId?`, `datasetVersionId?`, `status?`, `limit?`, `offset?` | 批次列表摘要 |
| `GET /quant/research/factor-batches/{batchId}` | — | 批次详情（含 metricName/definitionVerified/counts/missingReasons/stats/lineage/error/timestamps/createdBy） |
| `GET /quant/research/factor-batches/{batchId}/values` | `code?`, `status?`(OK/MISSING/INVALID), `anomalyOnly?`, `limit?`(100 最大 500), `offset?` | `{items:[{code,value,valueStatus,reasonCode,anomalyFlags}], total, limit, offset}`（code 升序） |
| `GET /quant/research/benchmarks` | — | `{indexes:[{benchmarkCode,benchmarkName,indexCode,methodVersion,isPoc,isOfficial,status}], industryEqualWeight:{benchmarkName,standardCode,methodVersion,weighting,formula,isPoc,isOfficial,status}}` |
| `GET /quant/research/benchmarks/series` | `benchmarkCode`, `datasetVersionId`, `from?`, `to?` | 指数序列（§7.2 字段） |
| `GET /quant/research/benchmarks/industry-equal-weight` | `industryCode`, `datasetVersionId`, `standardCode?`, `industrySnapshotId?`, `from?`, `to?` | 行业等权序列（§7.3 字段） |

**8.2.1 行业树/成员 DTO（v1.2 唯一契约）**

- `IndustryTreeNode`（`roots[]` 与各层 `children[]`）：`{nodeKey, industryCode, industryName, level, parentCode, directMemberCount, subtreeMemberCount, children: IndustryTreeNode[]}`。
- `IndustryOrphanNode`（`orphans[]`，扁平、按 level,industryCode 排序）：`{nodeKey, industryCode, industryName, level, parentCode, directMemberCount}`；**没有 `children`、`subtreeMemberCount`**（它们不是树节点；不能复用 `IndustryTreeNode` 类型）。
- `IndustryWarning`（所有 `warnings[]` 元素；**必须是对象，不能是 string**）：`{code, nodeKeys?, orphanCount?, capturedAt?}`，code 取值与必填字段：
  - `INDUSTRY_TREE_CYCLE`：`nodeKeys` = 该环 SCC 全部成员 nodeKeys（升序、去重）；每个环分量一条。
  - `INDUSTRY_TREE_ORPHAN`：`orphanCount` = 不可达节点总数（= `orphans.length`），`nodeKeys` = 全部不可达 nodeKeys（升序）；有 orphans 时一条。
  - `INDUSTRY_SNAPSHOT_CAPTURED_AFTER_ASOF`：`capturedAt` = 快照捕获时间（ISO-8601 +08:00）；仅当请求带 asOf 且 `DATE(captured_at)>asOf` 时出现；`standard.capturedAfterAsOf` 为同值 boolean 便捷字段（true 时必带此对象，false 时无此对象；asOf 为空时二者分别为 false/无）。
  - FE TS 用闭合 union 定义 code；遇未知 code 忽略其附加字段并显示通用警示，不能崩。树端点的 `warnings` 同时可含结构 warning 与 captured warning；`members` 端点的 `warnings` 用同一 `IndustryWarning[]` 形状。
- `capturedAfterAsOf`（boolean）与 `capturedAt` 始终保留；`warnings` 中不再出现裸字符串 code；`limitations_json`/`limitations` 仍是 string[]（不属于 `warnings`）。

```ts
type IndustryWarning =
  | { code: 'INDUSTRY_TREE_CYCLE'; nodeKeys: string[] }
  | { code: 'INDUSTRY_TREE_ORPHAN'; orphanCount: number; nodeKeys: string[] }
  | { code: 'INDUSTRY_SNAPSHOT_CAPTURED_AFTER_ASOF'; capturedAt: string };
interface IndustryOrphanNode { nodeKey: string; industryCode: string; industryName: string; level: number;
  parentCode: string | null; directMemberCount: number; }
```

### 8.3 关键响应示例

**`GET /quant/research/industries/tree?asOf=2026-12-26`（节选）：**

```json
{
  "asOf": "2026-12-26",
  "standards": [{
    "standardCode": "SW2021",
    "standardName": "申万行业分类（2021版）",
    "standardVersion": "2021",
    "snapshotId": "IND-SW2021-20261226-xxxxxxxx",
    "snapshotAsOfDate": "2026-12-26",
    "requestedAsOf": "2026-12-26",
    "resolution": "EFFECTIVE_ASOF",
    "exactAsOfMatch": true,
    "reasonCode": null,
    "authority": "MANUAL_SEED",
    "isOfficial": false,
    "isPoc": false,
    "sourceName": "manual_seed_sw2021_v1_non_official",
    "sourceUrl": null,
    "licenseRef": null,
    "licenseNote": "非官方人工种子（含多根测试夹具），不得用于正式结论",
    "capturedAt": "2026-12-27T00:30:00.000+08:00",
    "capturedAfterAsOf": true,
    "nodeCount": 11, "rootCount": 2, "memberCount": 88, "maxDepth": 3,
    "roots": [
      { "nodeKey": "IND-SW2021-20261226-xxxxxxxx:SW21-MED", "industryCode": "SW21-MED",
        "industryName": "医药生物", "level": 1, "parentCode": null,
        "directMemberCount": 0, "subtreeMemberCount": 79,
        "children": [ { "industryCode": "SW21-MED-CHEM", "industryName": "化学制药", "level": 2, "parentCode": "SW21-MED", "directMemberCount": 15, "subtreeMemberCount": 15, "children": [] } ] },
      { "nodeKey": "IND-SW2021-20261226-xxxxxxxx:SW21-BANK", "industryCode": "SW21-BANK", "industryName": "银行", "level": 1, "parentCode": null, "directMemberCount": 0, "subtreeMemberCount": 9, "children": [] }
    ],
    "orphans": [],
    "warnings": [
      { "code": "INDUSTRY_SNAPSHOT_CAPTURED_AFTER_ASOF", "capturedAt": "2026-12-27T00:30:00.000+08:00" }
    ]
  }]
}
```

**`GET /quant/research/industries/members?asOf=2026-12-25&standardCode=SW2021&industryCode=SW21-MED`（要点）：** `snapshotId` 为 12-23 快照、`snapshotAsOfDate='2026-12-23'`、`requestedAsOf='2026-12-25'`、`resolution='EFFECTIVE_ASOF'`、`exactAsOfMatch=false`、`authority='MANUAL_SEED'`、`isOfficial=false`、`capturedAfterAsOf=false`（旧种子 captured_at=2026-12-23）、`warnings=[]`、`memberCount=79`、`members[].industryCode` 来自快照成员归属。`asOf=2026-12-26` 用参考快照时 `capturedAfterAsOf=true` 且 `warnings` 为对象数组 `[{code:'INDUSTRY_SNAPSHOT_CAPTURED_AFTER_ASOF',capturedAt:'2026-12-27T00:30:00.000+08:00'}]`。无快照示例：`{"snapshotId":null,"resolution":"NO_SNAPSHOT","reasonCode":"INDUSTRY_SNAPSHOT_NOT_AVAILABLE","members":[],"memberCount":0}`。

**`GET /quant/research/dataset-versions/{id}`（要点）：**

```json
{
  "datasetVersionId": "DSV-20261225-0001", "datasetCode": "MARKET_DAILY_STOCK", "versionNo": 1,
  "scope": "CN_A_SHARE_STOCK", "asOfDate": "2026-12-25", "asOfTime": "2026-12-25T18:40:00.000+08:00",
  "dateFrom": "2026-01-05", "dateTo": "2026-12-25", "rowCount": 1236166, "checksum": "…64hex…",
  "checksumVersion": "RESEARCH_DATASET_V1", "qualityStatus": "WARN", "status": "PUBLISHED",
  "source": "market_daily_bar+market_calendar+market_index_bar", "engineVersion": "p3-07-dataset-v1",
  "runId": "QPR-20261225-DATASET_BUILD", "createdAt": "2026-12-25T18:40:00.000+08:00", "createdBy": "ops",
  "supersedesDatasetVersionId": null,
  "components": [
    { "componentType": "MARKET_DAILY_BAR", "rowCount": 1234024, "distinctCodeCount": 5216, "checksum": "…", "qualityStatus": "WARN" },
    { "componentType": "MARKET_CALENDAR", "rowCount": 238, "distinctCodeCount": null, "checksum": "…", "qualityStatus": "PASS" },
    { "componentType": "MARKET_INDEX_BAR", "rowCount": 1904, "distinctCodeCount": 8, "checksum": "…", "qualityStatus": "PASS" }
  ],
  "coverageSummary": { "tradeDayCount": 238, "daysWithoutStockBar": 0, "warnDayCount": 0, "failDayCount": 0,
                       "referenceCodeCount": 5223, "referenceBasis": "CURRENT_INSTRUMENT_TABLE_SURVIVORSHIP_BIASED",
                       "minCodeCount": 5070, "maxCodeCount": 5215, "indexCoverage": { "000300": { "rowCount": 238 } } },
  "quality": [ { "ruleCode": "RESEARCH_DAILY_HAS_BARS", "severity": "HIGH", "status": "PASS", "checkedCount": 238, "failedCount": 0, "detail": "…" } ],
  "lineageEdges": [ { "targetType": "DATASET_VERSION", "targetId": "DSV-20261225-0001", "sourceType": "RUN", "sourceId": "QPR-20261225-DATASET_BUILD", "relation": "DERIVED_FROM" } ],
  "sourceRefs": { "datasetCode": "MARKET_DAILY_STOCK", "scope": "CN_A_SHARE_STOCK", "sourceBasis": "PUBLIC_POC_MARKET_DATA" },
  "limitations": ["DAILY_BAR_NO_VISIBLE_AT", "INSTRUMENT_LIST_DATE_UNAVAILABLE", "DATASET_IS_CHECKSUM_MANIFEST_NOT_PHYSICAL_COPY"]
}
```

（数值为示意，不是验收阈值。）

**`POST /quant/research/universe-snapshots` 返回（新建/复用）：** `{…universe detail…, "reused": false}`；detail 含 `universeSnapshotId, universeKind, asOfDate, datasetVersionId, industrySnapshotId, industryCode, includeDescendants, filters, baseCount, codeCount, excludedCount, excludedSummary, checksum, limitations, dataset:{datasetVersionId,asOfDate,checksum,qualityStatus}, industry:{…authority/isOfficial/licenseNote} | null, frozenAt, createdBy, createdAt`（`frozenAt == createdAt`）。列表摘要也返回 `frozenAt`。

**批次详情（要点）：** `batchId, metricCode, metricName, metricVersion, definitionHash, definitionVerified, tradeDate, datasetVersionId, universeSnapshotId, engineVersion, inputChecksum, universeSize, valueCount, missingCount, invalidCount, anomalyCount, coverageRatio, missingReasons, stats, status, errorCode, errorMsg, startedAt, finishedAt, createdBy, reused（仅 POST 响应）, lineage[:]`。

### 8.4 错误/原因代码（稳定文案）

| reasonCode | 触发 | HTTP/结果 |
|---|---|---|
| `INDUSTRY_SNAPSHOT_NOT_FOUND` | 显式 snapshotId 不存在 | 1000 |
| `INDUSTRY_SNAPSHOT_NOT_AVAILABLE` | 无 `as_of_date ≤ asOf` 的 PUBLISHED 快照；无任何快照（最新浏览为空则 200 空态用同 reasonCode） | 读可 200 空态；创建=1000 |
| `INDUSTRY_SNAPSHOT_FUTURE` | 显式快照 as_of > 创建用 T | 1000 |
| `INDUSTRY_CODE_NOT_FOUND` | industryCode 不在快照节点 | 1000 |
| `INDUSTRY_CODE_NOT_REACHABLE` | industryCode 在快照节点中但属于不可达集合（孤儿/环/环下游），members 不给成员 | 1000 |
| `INVALID_UNIVERSE_REQUEST` | kind/字段组合/类型/负数/小数位等 | 1000 |
| `UNSUPPORTED_FILTER:<key>` | filters 含不支持/未知键 | 1000 |
| `UNIVERSE_ASOF_MISMATCH` | asOf ≠ dataset.as_of_date | 1000 |
| `FILTER_LOOKBACK_INSUFFICIENT` | `minAvgAmount20` 但 dataset 范围不足 20 开市日 | 1000 |
| `DATASET_VERSION_NOT_FOUND` / `DATASET_VERSION_NOT_PUBLISHED` | dataset 不存在/非 PUBLISHED | 1000 |
| `UNIVERSE_SNAPSHOT_NOT_FOUND` | universe 不存在 | 1000 |
| `METRIC_NOT_FOUND` | metricCode 不存在 | 1000 |
| `METRIC_VERSION_NOT_FOUND` | 无精确 version/hash 行 / 定义验证失败 | 1000 |
| `EMPTY_UNIVERSE` | universe codeCount=0 却创建因子批 | 1000 |
| `FACTOR_BATCH_TOO_LARGE` | universe codeCount > 配置上限（默认 1000） | 1000 |
| `FACTOR_BATCH_NOT_FOUND` | batchId 不存在 | 1000 |
| `BENCHMARK_NOT_FOUND` | benchmarkCode 不存在/非 ACTIVE/非 INDEX 调 series | 1000 |
| `BENCHMARK_RANGE_INVALID` | from/to 缺/反/越出 dataset 范围 | 1000 |
| `COVERAGE_RANGE_TOO_LARGE` | coverage 查询超过 2000 行未缩窄 | 1000 |
| `INVALID_DATE_FORMAT` / `INVALID_DATE_RANGE` | 日期格式/区间非法 | 1000 |
| `MISSING_OPERATOR` | 写请求缺 `X-User-Name` | 1000 |
| `FORBIDDEN`（沿用现有权限文案） | 缺 QUANT_VIEW / QUANT_MANAGE | 1000 |
| `INDUSTRY_TREE_ORPHAN` / `INDUSTRY_TREE_CYCLE` | 读取防御提示（warnings，不 1000） | 200 + warnings |

### 8.5 写语义与兼容

- 写 API（`POST /universe-snapshots`、`POST /factor-batches`）：`QUANT_MANAGE` 校验；`X-User-Name` 必填；写事务内含 `audit_log`；幂等由 checksum / inputChecksum + SUCCESS 查询保证；不要求 requestId（无重复副作用）。
- `GET` 均无副作用，不写 `audit_log`、不写任何表；不带 `X-User-Name` 也可（只要 QUANT_VIEW）。
- 旧 `/quant/**` 路径/响应不改；新 `/quant/research/**` 与旧 `/quant/industries` 不冲突；`/quant/research/benchmarks` 新路径不会被旧路由遮蔽。
- OpenAPI/API-DOCUMENT 由 Lead 在实现时补；前端在 API-DOCUMENT 更新后跑 `npm run typegen`，不得手改 `frontend/src/api/types/*`。

---

## 九、FE-7 契约与 QuantCatalog 改造（Kimi 实现）

### 9.1 视图模型（建议 TS，字段以 §8 为准）

```ts
type IndustryWarning =
  | { code: 'INDUSTRY_TREE_CYCLE'; nodeKeys: string[] }
  | { code: 'INDUSTRY_TREE_ORPHAN'; orphanCount: number; nodeKeys: string[] }
  | { code: 'INDUSTRY_SNAPSHOT_CAPTURED_AFTER_ASOF'; capturedAt: string };
interface IndustryTreeNode {
  nodeKey: string; industryCode: string; industryName: string; level: number; parentCode: string | null;
  directMemberCount: number; subtreeMemberCount: number; children: IndustryTreeNode[];
}
interface IndustryOrphanNode {
  nodeKey: string; industryCode: string; industryName: string; level: number;
  parentCode: string | null; directMemberCount: number;
}
interface ResearchIndustryStandard {
  standardCode: string; standardName: string; standardVersion: string;
  snapshotId: string | null; snapshotAsOfDate: string | null; requestedAsOf: string | null;
  resolution: 'EXPLICIT' | 'EFFECTIVE_ASOF' | 'LATEST' | 'NO_SNAPSHOT';
  exactAsOfMatch: boolean | null; reasonCode: string | null;
  authority: 'LICENSED_OFFICIAL' | 'PUBLIC_POC' | 'MANUAL_SEED' | null;
  isOfficial: boolean; isPoc: boolean; sourceName: string | null; sourceUrl: string | null;
  licenseRef: string | null; licenseNote: string | null; capturedAt: string | null;
  capturedAfterAsOf: boolean;
  nodeCount: number; rootCount: number; memberCount: number; maxDepth: number;
  roots: IndustryTreeNode[]; orphans: IndustryOrphanNode[]; warnings: IndustryWarning[];
}
interface DatasetVersionRef { datasetVersionId: string; asOfDate: string; dateFrom: string; dateTo: string;
  scope: string; checksum: string; qualityStatus: 'PASS'|'WARN'|'FAIL'; status: 'PUBLISHED'|'FAILED';
  rowCount: number; versionNo: number; supersedesDatasetVersionId: string | null; createdAt: string; }
interface UniverseSnapshotRef { universeSnapshotId: string; universeKind: 'ALL_A_SHARE'|'INDUSTRY';
  asOfDate: string; datasetVersionId: string; industrySnapshotId: string | null; industryCode: string | null;
  codeCount: number; excludedCount: number; checksum: string; limitations: string[]; createdAt: string; }
interface FactorBatchRef { batchId: string; metricCode: string; metricVersion: string; definitionHash: string;
  tradeDate: string; datasetVersionId: string; universeSnapshotId: string; engineVersion: string;
  inputChecksum: string; status: 'SUCCESS'|'FAILED'; universeSize: number; valueCount: number;
  missingCount: number; invalidCount: number; anomalyCount: number; coverageRatio: number | null; reused?: boolean; }
```

（这些是展示模型，不要求与后端字段完全相同；适配层用 `runtime` 的 `expectRecord/readString/optionalNumber` 等既有工具，禁止 `ts-ignore` 猜测字段。）

### 9.2 多根递归树（`QuantCatalog.vue` 必改）

1. 新 API 适配：`getResearchIndustryForest(params)` 调 `/quant/research/industries/tree`（参数 `standardCode?, asOf?, snapshotId?`）；保留旧 `getQuantIndustries` 只给旧规则编辑器/兼容，不经它渲染新树。
2. **渲染全部标准与全部根**：把响应 `data.standards` 逐个渲染（多标准时用 tabs/分组或树顶分组）；每个 standard 的 `roots[]` 全部渲染；不得 `find(!parentCode)` 只取一个。
3. **递归**：直接使用 `children[]` 递归子组件（或自己按 `parentKey+parentCode` 构造树；叶子 `children:[]`）；`el-tree` 的 `node-key="nodeKey"`，不要用 `industryCode`（跨标准/跨快照重复）。`default-expand-all` 可保留，或根懒加载；节点子层数不限于 1。
4. **孤儿与告警**：若 `orphans[]` 非空（`IndustryOrphanNode[]`，**全部不可达节点：孤儿子树、无根纯环、环下游**），在树下方「未归属（孤儿节点）」分组显示（只读用 `nodeKey/industryCode/industryName/level/parentCode/directMemberCount`，不要求 `children/subtreeMemberCount`，不丢）；`warnings` 为 `IndustryWarning[]` **对象数组（不是 string[]）**：按 `warning.code` 渲染警示条——`INDUSTRY_TREE_CYCLE` 显示 `nodeKeys`，`INDUSTRY_TREE_ORPHAN` 显示 `orphanCount + nodeKeys`，未知 code 显示通用警示、不崩溃；空快照（无快照）显示“无生效行业快照”空态并禁用成员/研究动作，不能自动换成另一个日期/标准的快照。
5. **来源标签**：树/快照头显示 `authority` 标签（§9.4）、`sourceName`、`snapshotAsOfDate`（生效基准日）、`capturedAt`、`licenseNote`；非官方时标签必须常驻，不用 tooltip 隐藏。`isOfficial=false` 的数据不得显示“官方/全行业官方”文案。若 `capturedAfterAsOf=true`，另显示「行业快照在 T 之后导入」警示（来自 `warnings` 对象 `{code:'INDUSTRY_SNAPSHOT_CAPTURED_AFTER_ASOF', capturedAt}` 的 `capturedAt`）与实际 capturedAt；不伪装为 T 时点当时已知。
6. **成员**：点击节点时用该节点的 `snapshotId`（与 `industryCode`）调用 `/quant/research/industries/members?...&includeDescendants=true`，显示 `memberCount` + 成员表（代码/名称/所属行业）；空成员、空快照、加载失败分开状态。不能继续用旧 API 的“最新”（会导致 T/快照不一致）。
7. **默认日期**：不再写死 `tradeDate='2026-12-22'`；由页面查询参数/最新可用数据版本或用户选择的 T 驱动；切换 asOf/snapshot 后清空旧选中成员/旧响应，防竞态回填。
8. **指标字典**：可继续用旧 `/quant/metrics`（9 行，E2E 不变）或改用 `/quant/research/factors`（需适配 `dependencies`、`minHistoryBars`、`definitionHash`、`definitionVerified`）；若用新接口，旧“9 个 v1 指标”文案/行数保持。

### 9.3 数据与股票池 / 因子研究页最小契约

> FE-7 设计中的 `/quant/research/datasets`、`/quant/research/factors` 是**前端路由**；后端 API 以 §8 为准（`/quant/research/dataset-versions`、`/quant/research/factors` 等）。新增前端页面不新增第二条后端入口。

| 区块 | 交互/展示要求 | API |
|---|---|---|
| 数据集列表/详情 | 卡片显示 id、asOf、range、scope、checksum、rowCount、qualityStatus/status、createdAt、supersedes；详情组件表、质量规则、覆盖摘要、limitations、lineage 入口；FAILED 不能选为上游并解释原因 | `GET /dataset-versions`、`/{id}`、`/{id}/coverage` |
| 时点行业树 | 全标准/全根/递归（§9.2）；标签；成员 | `GET /industries/tree`、`/industries/members`、`/industries/snapshots` |
| 股票池冻结表单 | 必填 dataset（asOf 等于 universe asOf）；kind 切换显示对应字段；INDUSTRY 需选生效行业快照或自动解析（显示解析结果与 authority）；过滤只给支持项（`requireBarOnT`、`excludeTradeStatuses`、`markets`、`boards`、`minAvgAmount20`）；提交前显示质量摘要/阻断提示；提交成功后跳详情；`UNSUPPORTED_FILTER` 显示后端文案；不提供 minListDays/ST 筛选控件 | `POST /universe-snapshots` |
| Universe 详情 | 头部/过滤/排除原因/limitations/checksum/frozenAt；items 真实分页（limit/offset，按 total）；复用标识；数据集/行业快照链接 | `GET /universe-snapshots/{id}`、`/{id}/items` |
| 因子目录 | 9 个指标：名称/公式/方向/窗口/最小历史/依赖/版本/hash/definitionVerified/状态；版本历史抽屉；definitionVerified=false 警示 | `GET /factors`、`/{metricCode}/versions` |
| 因子批 | 创建（选 universe、可多选 metricCodes）→ 展示每批状态/覆盖/缺失/异常/复用；不提供修改值/删除；值表支持 status/anomalyOnly 过滤与真实分页；错误码/失败原因可见 | `POST /factor-batches`、`GET /factor-batches*` |
| 基准 | 8 指数 + 行业等权选择；输入 dataset/from/to/industry；显示日收益序列与缺失日原因/覆盖/eligibleCount、methodVersion、isPoc、limitations；不把基准线画成“策略业绩”或保证收益 | `GET /benchmarks*` |
| 通用 | 空态/加载/错误/无权限；切换上级（dataset/industry/asOf）后旧响应不得覆盖；非官方与 POC 标签区分（§9.4）；金额/比率按项目格式化，空值显示 `--` 不写 0；不伪造分页 | — |

### 9.4 来源标签与文案（前端统一）

| authority / 条件 | 徽标文案 | 颜色语义 | 必须附加显示 |
|---|---|---|---|
| `LICENSED_OFFICIAL` 且 `isOfficial=true` | 「官方授权」 | 成功/中性 | `sourceName`、`licenseRef`、`capturedAt`、`snapshotAsOfDate` |
| `PUBLIC_POC` | 「公开 POC（非官方）」 | 警告 | `sourceName`、`sourceUrl`、`licenseNote`、`snapshotAsOfDate`、`isPoc=true` |
| `MANUAL_SEED` | 「人工种子（非官方）」 | 警告 | `sourceName`、`licenseNote`、`capturedAt`、`snapshotAsOfDate` |
| 指数基准 `isPoc=true` | 「公开 POC 行情（非官方/非投资建议）」 | 警告 | `source`、`methodVersion`、limitations |
| 全市场 universe | 展示 `limitations` 中的「幸存者偏差风险/上市日不可得/历史状态不可得」 | 警告 | limitations 全部（可折叠但默认可展开） |

- 非官方标签出现在树节点上方/快照选择器/详情卡/报告引用处；不得只放在 hover title；`Quality WARN` 不得显示「数据完全可信」。

### 9.5 E2E 更新（真实只读）与基线说明

**数据前提（D12，待 Lead 确认）**：旧快照 2026-12-23 保留；新增非官方参考快照 2026-12-26（11 节点/2 根/88 成员，银行 4 节点/9 成员，医药子树 7/79 不变）。E2E 只读；写数据（dataset/universe/factor batch）由环境准备/独立授权步骤完成，不在 Playwright 用例里调用写接口。

`frontend/tests/e2e/quant-research.spec.ts` 建议断言：

1. `/quant/research` 页加载后（新 FE）：请求 `/quant/research/industries/tree`（拦截/等待）；树节点总数为 11（全部展开；若懒加载则逐级展开后断言）；可见根文本「医药生物」「银行」；可见 3 层节点「国有大型银行Ⅲ」；非官方标签「人工种子（非官方）」可见。
2. 点击「医药生物」→ `/quant/research/industries/members` 返回 79 成员 → `.quant-catalog-grid .el-table__body tbody tr` 计数 79（保留原业务基线）；指标字典 9、规则 3；运行看板 79/10、明细 5、益丰药房可见（不改旧断言内容，只改数据来源/数量断言）。
3. 旧断言 `.el-tree-node` 7 改为 11（或按最终种子计算）；增加“2 根 + 3 层 + 医药 79”语义断言；**不得删除新增银行根来凑 7**。
4. 若 Kimi 本轮已实现数据/股票池/因子页：补只读旅程（dataset 卡片→coverage 空/数据；universe 详情 items 真实分页；因子批详情 coverage/missing 展示；无数据时提示非伪造）；写动作（提交冻结/计算批）不在 E2E 自动执行（独立授权验收）。
5. 全局断言继续：无 console/pageerror、无下游 9010 等直连、无写请求（除登录）、无伪造分页；截图 `test-results/quant-research.png` 更新。

**前端单测**：`quant.spec.ts` 更新 API mock；新增森林/递归/孤儿/多标准 `nodeKey`、来源标签、cascade 乱序响应/空快照/质量阻断/异常文案用例。

---

## 十、作业、ops、调度、健康检查与配置

### 10.1 `scripts/research-ops.sh`（拟）

薄 shell 包装 `python3 scripts/research_ops.py "$@"`（同 `b3-ops.sh`）；环境变量沿用 `MYSQL_CONTAINER`（默认 `hakira_ledger_mysql`）、`MYSQL_USER`/`MYSQL_PASS`（默认 root/root，dev only）、`HAKIRA_DB_NAME`（默认 `hakira_ledger_dev`）、`SPARK_JOB_SERVICE`（默认 `spark-job`）；无新密钥。

| 子命令 | 参数 | 行为 | 退出码 |
|---|---|---|---|
| `dataset-build` | `--as-of YYYY-MM-DD`（必填）、`--from YYYY-MM-DD`（默认 2018-01-02）、`--triggered-by`（默认 `$USER` / `ops`） | 参数校验→调 Spark `ResearchDatasetBuildJob`；透传 stdout/stderr；成功末行含 `DATASET_BUILD_OK datasetVersionId=… reused=…`；失败含 `ERROR_CODE=…` | 0 成功/复用；1 作业/质量失败；2 参数错；3 锁冲突（子进程映射） |
| `industry-import` | `--file <json>` 必填、`--standard SW2021` 必填、`--as-of YYYY-MM-DD` 必填、`--standard-name`、`--standard-version`、`--authority MANUAL_SEED/PUBLIC_POC/LICENSED_OFFICIAL`（仅当 CLI/JSON 都未提供时默认 MANUAL_SEED）、`--source-name`、`--source-url`、`--license-ref`、`--license-note`、`--source-file-hash`、`--captured-at`、`--note`、`--triggered-by` | 按 §3.4 消解 CLI/JSON 身份字段（冲突退出 1，不静默覆盖）→ 校验 → 单事务写快照/节点/成员（+audit）；同 checksum 复用；不联网；`sourceName` 对所有 authority 必填，PUBLIC_POC 另须 `sourceUrl` | 0 成功/复用；1 校验/写入/身份冲突失败；2 参数错 |
| `status` | `--as-of YYYY-MM-DD`（可选） | 只读打印：最近行业快照（标准/日期/authority/成员数）、最近 dataset build attempts（stage/status/attempt/datasetVersionId/error）、因子批状态计数 | 0；查询失败 1 |

- 其他子命令保持缺省（不做 `worker`/`run-all`/定时循环）。`research_ops.py` 需通过 `python3 -m py_compile`；依赖仅标准库 + 现有 `docker` CLI/MySQL 容器，不新增 Python 包。
- 日志：dataset-build 的 Spark 日志进容器 stdout/stderr，Python 透传；错误文本截断 ≤800，不打印密码。

### 10.2 dataset-build 锁、attempt、孤儿与重试（详细）

```text
name = 'hakira:research:dataset:' + asOf                       // ≤64
lockConn.setAutoCommit(true); SELECT GET_LOCK(name, 0)
 1 -> 获得；0/NULL -> stderr 'LOCK_BUSY'；exit 3（不建 attempt，不改任何行）
tx(普通连接)：
  SELECT run_id,status,attempt,current_attempt_id FROM quant_pipeline_run
    WHERE pipeline_definition_id='P3_R1_RESEARCH_DATA' AND trade_date=asOf AND stage='DATASET_BUILD' FOR UPDATE
  若不存在 -> INSERT quant_pipeline_run(run_id='QPR-'+yyyyMMdd+'-DATASET_BUILD', status='PENDING', attempt=0, run_key=...)
  对本 logical run 的旧 attempts WHERE status='RUNNING'：
     UPDATE ... SET status='FAILED', error_code='ORPHANED_ATTEMPT', error_msg='previous DATASET_BUILD lost lock/connection', finished_at=NOW(3)
     若 run 头仍 RUNNING 则置 FAILED/updated_at=NOW(3)
  newAttempt = 当前 attempt+1；attempt_id='QPA-'+yyyyMMdd+'-DATASET_BUILD-'+%04d
  INSERT quant_pipeline_run_attempt(attempt_id, run_id, attempt, status='RUNNING', started_at=NOW(3), data_cutoff=asOfTime, triggered_by=…)
  UPDATE quant_pipeline_run SET status='RUNNING', attempt=newAttempt, current_attempt_id=attemptId,
        data_cutoff=asOfTime, triggered_by=…, run_mode='NORMAL', updated_at=NOW(3) WHERE run_id=…
COMMIT
… compute … 单事务写结果+终态（§4.3 步骤 5）…
finally: 校验 IS_USED_LOCK(name)=CONNECTION_ID() → SELECT RELEASE_LOCK(name)；close
```

- 持锁连接独立、全程存活；不得在持锁期间换连接/被连接池回收；写结果前用同一连接复核仍持锁（丢了立即中止，不写结果，attempt 留 RUNNING 待下次收口）。
- **orphan 收口**只在本 asOf 成功拿锁后执行；只改旧 attempt 的 `status/error_code/error_msg/finished_at`（以及仍 RUNNING 的 run 头 `status/updated_at`），不改 metrics 或结果行。
- 重试 = 新 attempt；同一 asOf 串行；不同 asOf 可并行（命名锁按 asOf），但都写同一逻辑 run 不同 `trade_date` 行。
- 若计算/写事务抛异常：在另一连接把本次 attempt 置 `FAILED`（`SPARK_JOB_FAILED` 或具体 errorCode）+ finished_at、error_msg ≤1000、run 头 FAILED；退出 1。若进程被 kill 未写终态，留下 RUNNING，下次同 asOf 拿锁收口为 `ORPHANED_ATTEMPT`。
- `attempt.metrics_json` 固定摘要字段：`datasetVersionId, checksum, checksumVersion, rowCount, componentCount, components:[{type,rowCount,checksum}], coverage:{tradeDayCount,daysWithoutStockBar,warnDayCount}, quality:{overall,rules:[{ruleCode,severity,status,checkedCount,failedCount}]}, reused, qualityStatus, reusedFromDatasetVersionId?`（旧 attempt 不可变；写入后仅供查看）。

### 10.3 调度与 A3 衔接

- **PHASE3-07 不实现内建调度/常驻循环**；只提供命令与 API。数据中心 runbook：交易日采集完成（`data-collector` 日线/日历/指数成功后）→ `bash scripts/research-ops.sh dataset-build --as-of T [--from ...]` → 需要时 FE/API 冻结 universe、触发因子批 → 基准读按需。
- **A3 契约（PHASE3-10）**：可调用 `research-ops.sh dataset-build` 及其退出码/账本；可通过网关调用两个写 API（服务账号需 `QUANT_MANAGE` + 操作人）；A3 不得直接写本阶段表、不得改旧 attempt/旧版本；失败重试由 A3 记外层 run；A3 负责整日顺序/重试策略；A3 需要遵守 `asOf == dataset.as_of_date == universe.as_of_date == factor.trade_date`。
- PHASE3-07 验收不依赖自动调度；手工触发即可复现。

### 10.4 健康检查增量（`scripts/docker-healthcheck.py`，只读）

1. 新检查通过既有登录会话/token 调 `GET /quant/research/overview`（若 healthcheck 有统一 API helper 复用）；超时/5xx → **FAIL**（新 API 不可用）；404/表不存在（尚未迁移的环境）→ **WARN**（不阻断旧检查）；返回 200 但所有计数 0 → **WARN**（无研究数据，不 FAIL）。
2. 行业快照：若 `overview.industrySnapshots` 空 → WARN「无行业快照」；非空且全部 `isOfficial=false` → WARN（文案含「非官方/人工种子」，不 FAIL；这是当前授权的真实状态）。
3. dataset：最近 asOf 的最新 attempt `FAILED` → **FAIL**（error_code 带出）；存在 `RUNNING` 且 started_at 超过 30 分钟 → **FAIL**（陈旧/孤儿）；无任何 attempt → WARN；最新为 SUCCESS 但 `qualityStatus=WARN` → WARN（显示规则）；若最近成功构建的 asOf 距最新日历交易日 > 7 个交易日 → WARN（仅在日历已覆盖范围；不按“今天”猜）。
4. 因子批：最近批次含 FAILED → WARN（按需触发，不当作平台故障）；不 FAIL；无批次 → 不提示或 WARN。
5. 不修改既有容器/DB/gateway/auth/collector/Flink/Spark 检查；容器数仍期望 17；不写库、不重试、不修数；新增代码不能在新表缺失时抛异常中断旧检查。

### 10.5 配置与部署

- 无新容器/新 compose 服务/新 Kafka 主题/新 Flink 作业；复用既有 `spark-job` profile 和 `hakira-ledger-spark` jar（重建镜像含新 class）。
- 新配置（建议）`quant.research.factor-batch.max-universe-size: 1000`（`application.yml` 可覆盖；超过给 `FACTOR_BATCH_TOO_LARGE`）；无新环境变量/密钥。
- 迁移文件登记到 `scripts/db-init.sh`（phase43 之后）与 `docs/conventions/目录约定.md`（Lead）；迁移后重跑 healthcheck 与 `ci-local.sh`。
- 运行顺序与旧阶段兼容：B0/B3 的既有 API 返回可能因新增 dataset 质量行（dataset=DSV-…）而在未过滤查询中多出记录？`data_quality_result.dataset` 为 datasetVersionId（不是旧固定类型）；旧 `/quant/bigdata/quality?dataset=MARKET_QUOTE_DAILY&targetDate=…` 不受影响；`/quant/bigdata/quality` 无 dataset 过滤时可能多出新 dataset 行——调用方需按 dataset 过滤；在 API 文档说明（不改旧行为）。

### 10.6 回退

- 部署/迁移后如要回退：停用新 FE 入口与 ops 命令即可；新表/新列可保留（旧 SQL 不受影响）；旧 `/quant/**` 与旧前端仍工作；不自动 DROP 表、不删除历史快照/版本/批；必要时由用户确认 + 备份后人工清理。
- Spark 作业失败不影响 B0/B3 既有作业；不修改它们。

---

## 十一、权限、审计、幂等与并发

### 11.1 权限矩阵（实现级）

| 入口 | 校验位置 | 要求 | 说明 |
|---|---|---|---|
| 所有 `GET /quant/research/**` | `QuantResearchController` 入口 helper | `QuantPermission.require(roles,"QUANT_VIEW")`；roles 从 `X-User-Roles` | 读不写库；无角色菜单不改变 |
| `POST /quant/research/universe-snapshots` | 同 controller | `QuantPermission.require(roles,"QUANT_MANAGE")`；`X-User-Name` trim 非空 ≤64 | 缺操作人 1000 `MISSING_OPERATOR`；operator 写 audit_log |
| `POST /quant/research/factor-batches` | 同 controller | 同上 | 批次 `created_by` = 操作人 |
| ops `dataset-build` | 主机权限 | Docker compose/spark-job 权限；`--triggered-by` | 写 `triggered_by`/`created_by` |
| ops `industry-import` | 主机权限 | 同；`--triggered-by` | 写 `created_by`；可选 `audit_log` operator=triggered_by |
| 旧接口 | 现有各 controller | 保持现状 | 不改 |

- 不新增 `sys_permission`/`sys_role_permission` 行；不改变 ADMIN 已有权限；`QUANT_VIEW`/`QUANT_MANAGE` 已在 phase36 定义。

### 11.2 审计（`audit_log`，同事务镜像）

`audit_log(operation, operator, entity_type, entity_id, detail)`；`detail` ≤500 字符（超出截断可选字段，但核心 id/计数不得截掉导致歧义）：

| operation | entity_type / entity_id | detail 示例（紧凑 JSON 或 key=value） |
|---|---|---|
| `QUANT_UNIVERSE_CREATE` | `UNIVERSE_SNAPSHOT` / universeSnapshotId | `universeKind=INDUSTRY;asOfDate=2026-12-25;codeCount=79;excludedCount=0;checksum=<12位前缀>` |
| `QUANT_FACTOR_BATCH_CREATE` | `FACTOR_BATCH` / batchId | `metric=MA20;tradeDate=2026-12-25;universe=<id>;valueCount=79;missingCount=0;coverage=1.000000` |
| `QUANT_INDUSTRY_IMPORT`（ops 可选） | `INDUSTRY_SNAPSHOT` / snapshotId | `standard=SW2021;asOfDate=2026-12-26;authority=MANUAL_SEED;memberCount=88;reused=false` |

- 仅新建/复用策略：universe 创建无论复用（不写）只对新建写 audit；factor batch 只对新建写 audit（reused 不重复写，避免刷日志）；audit 写失败导致事务回滚（不出现对象无审计）。
- ops 的 `industry-import` 用 Python 直连 MySQL（docker exec）时，与 header/nodes/members 同一连接同一事务写 audit_log（若实现采用 CLI 事务）。
- 不写 `trade_ops_log`/旧业务表。

### 11.3 幂等/并发实现要点

1. **Universe**：checksum 唯一键 + `SELECT` 先查 + 插入冲突重读；返回 `reused`。同内容调用不产生新行、不写新 audit；创建 transaction 单连接。
2. **FactorBatch**：计算（只读）→ 写事务锁 `quant_universe_snapshot` 行使同 universe 的查重/插入串行 → 查同 key SUCCESS → 有则 `reused=true`（不写）→ 无则插入 batch + values + lineage + audit → commit。锁只覆盖写事务而非长时间计算；不同 universe 并行。并发两次同 key：后到者在锁内查到 SUCCESS 后返回 reused。
3. **Dataset build**：命名锁串行同 asOf；attempt 唯一 `(run_id,attempt)`；旧 attempt 不可变（RUNNING 孤儿除外）；写版本前 `SELECT` 现有 PUBLISHED；`version_no` 在锁内 `MAX+1`，`uk_dsv_version` 兜底；失败事务回滚后另写 attempt FAILED。
4. **Industry import**：事务内查同 `(standard,asOf,authority,checksum)` → 复用；插入冲突回滚重读；快照不可更新。
5. **复用条件**：universe 仅按 checksum（复用不改 frozenAt）；factor batch 按 §6.4 全字段 + inputChecksum + SUCCESS；dataset 按 dataset_code/as_of/range + checksum/checksum_version/engine_version + PUBLISHED，且复用零写入（只新 attempt/run 头）；industry import 按四元组 + checksum。

---

## 十二、测试设计与验收命令

### 12.1 单元/集成测试清单

| 模块 | 测试（建议名） | 覆盖 |
|---|---|---|
| quant | `IndustryTreeBuilderTest` | 多根（2 根）、递归 3 层、`nodeKey`、`subtreeMemberCount`、空树；**孤儿带子节点 → 全部进 orphans**；**无根纯环 → 全部进 orphans + 每个环分量都报 `INDUSTRY_TREE_CYCLE`**；根可达环分支 → 环及下游进 orphans、不丢不循环；`INDUSTRY_TREE_ORPHAN` warning |
| quant | `IndustryResolverTest` | `as_of_date <= T` 边界、显式 snapshot 优先、authority 等级顺序、同日多样本确定性、无快照 `NO_SNAPSHOT` 不回落、创建侧 `INDUSTRY_SNAPSHOT_FUTURE`；`DATE(captured_at) > T` → `capturedAfterAsOf=true` + `warnings` 对象 `{code:'INDUSTRY_SNAPSHOT_CAPTURED_AFTER_ASOF', capturedAt}`；`asOf=null` 无该 warning；resolveMembers 对孤儿/环/环下游节点 → 1000 `INDUSTRY_CODE_NOT_REACHABLE`，合法子树只走 visited children |
| quant | `IndustryContractSerializationTest`（Jackson + 契约向量） | 序列化 tree/members：`warnings` 是 JSON object array（CYCLE 有 nodeKeys；ORPHAN 有 orphanCount+nodeKeys；CAPTURED_AFTER_ASOF 有 capturedAt），永不为 string[]；`orphans` 元素只含 IndustryOrphanNode 6 字段、无 children/subtreeMemberCount；`capturedAfterAsOf` 为 boolean；快照 warnings 与 tree standard 一致；未知 code 解析容错 |
| quant | `IndustryImportValidationTest` | 重复 code/industry、缺 parent、环、level 错、竖线/换行拒绝、authority 规则、未知 instrument 告警不拒绝、checksum 可复算；**CLI/JSON 同名字段冲突退出1不写行；PUBLIC_POC 缺 sourceName/sourceUrl 退出1；standardName/standardVersion 缺失退出1；authority 默认只在两边都未给时生效** |
| quant | `UniverseFilterEngineTest` | 默认过滤、顺序与排除原因、requireBarOnT、trade_status、markets/boards、`minAvgAmount20` 边界（缺 20 日、缺行、阈值相等）、unknown filter 拒绝、excluded 对平、filters 规范化 |
| quant | `ResearchHashTest` | 4 种 canonical（IND_SNAPSHOT_V1/UNIVERSE_V1/FACTOR_DEF_V1/FACTOR_INPUT_V1）向量、排序、NULL、decimal 格式、稳定重复 |
| quant | `FactorCalculatorParityTest` | 9 指标与旧 `QuantMetricService.calc` 同输入同值（含 close 空/≤0、amount 空、n 阈值）；legacy compute 回归；**只对 legacy 有 key 且 batch=OK 的值断言相等，legacy 无 key → batch 非 OK（MISSING/INVALID），不为 null 比较**；夹具同时含 OK/不足历史两组代码 |
| quant | `FactorAnomalyDetectorTest` | n<5、MAD=0、阈值边界 8、异常只标不改值、median 偶数、stats 字段 |
| quant | `FactorBatchServiceTest`（Mockito） | 请求校验/全或无、复用查询条件、成功事务写入、失败回滚与 FAILED 批、cap、`inputChecksum` 组成、valueStatus 网格、计数对平 |
| quant | `BenchmarkCalculatorTest` | 指数 close/prev、无前值/无 bar、行业等权均值、pre_close 空、SUSPENDED、日间快照切换、显式 snapshot、无快照/无合格成员、覆盖率、区间边界 |
| quant | `ResearchPermissionControllerTest` | QUANT_VIEW/MANAGE、缺操作人、GET 不写、结果包装 |
| spark | `ResearchDatasetChecksumTest` | 组件行协议/排序/NULL/总体 checksum 固定向量；空区间 |
| spark | `ResearchDatasetQualityRulesTest` | 7 规则 happy path/单条失败、HIGH→FAIL/MEDIUM→WARN、detail；`RESEARCH_BAR_COVERAGE_DROP` 80% 边界；pre_close NULL 不算非法 |
| spark | `ResearchDatasetBuildOptionsTest` | 参数校验/默认 from/日期格式/退出码映射 |
| spark | `ResearchDatasetBuildJobIT`（专用库夹具可选） | 复用零写入：同输入重跑仅新 attempt/run 头，dataset/component/coverage/quality（含 as_of）/lineage 行数与内容不变；checksum/checksum_version/engine_version/date_from/date_to 变化 → 新版本+supersedes；失败收口/账本/lineage；不连 dev |
| quant | `UniverseSnapshotServiceTest` | 创建/复用（同 checksum 同 id）、`frozen_at=created_at` 且复用不变、frozenAt 在列表/详情/创建响应返回、排除计数对平、审计只在新建写 |
| FE（Kimi） | `quant.spec.ts`/新 `research.spec.ts` 单测 | 新 API 适配、多根递归/孤儿（IndustryOrphanNode 扁平 DTO）/多标准 nodeKey、来源标签、cascade 乱序、空快照、质量阻断、错误文案；**TS 类型契约（IndustryWarning union/IndustryOrphanNode/ResearchIndustryStandard，用真实 JSON fixture 做编译时检查）**；warning 对象渲染（CYCLE nodeKeys/ORPHAN orphanCount/未知 code 不崩） |

- 所有新增纯函数优先不连 MySQL 的单测；SQL 断言放集成夹具/专用库，不写 dev 业务表。现有 quant/spark 测试全部保持通过（`SurefireWarmupBase` 等既有基类不破坏）。

### 12.2 AC-01～AC-20 验证命令与断言（实现后执行；写操作需专用环境/用户授权）

通用：先登录 `POST http://localhost:9000/login`（表单 admin/admin123，按项目现有方式取 token），以下 `$TOKEN` 为 Bearer；只读 curl 经 gateway 9000。`DSV`/`US` 为实际返回值，示例值不是固定。

- **AC-01** `GET /quant/research/industries/members?standardCode=SW2021&asOf=2026-12-25&industryCode=SW21-MED`：断言 `resultCode=0`；`snapshotAsOfDate=2026-12-23`、`resolution=EFFECTIVE_ASOF`、`authority=MANUAL_SEED`、`isOfficial=false`、`memberCount=79`、79 个 code 唯一、各成员 industryCode 属 6 个 L2；无 `as_of_date>2026-12-25` 的快照被用。
- **AC-02** 同端点 `asOf=2026-12-22`：`resultCode=0`、`snapshotId=null`、`resolution=NO_SNAPSHOT`、`reasonCode=INDUSTRY_SNAPSHOT_NOT_AVAILABLE`、`memberCount=0`、`members=[]`；隔离夹具建 asOf=12-22 的 dataset 后 `POST universe-snapshots` → 1000 同 reasonCode，且新表无该请求的快照行。
- **AC-03** `asOf=2026-12-25` 与 `asOf=2026-12-26`、`GET tree?snapshotId=<旧快照>`：分别 1 根/7 节点/79 成员、2 根/11 节点/88 成员、显式旧快照仍 7/79 + `resolution=EXPLICIT`；`asOf` 等于 `as_of_date` 时生效；12-25 无 capturedAfterAsOf warning，12-26 参考快照 `capturedAfterAsOf=true`、`warnings` 为对象数组含 `{code:'INDUSTRY_SNAPSHOT_CAPTURED_AFTER_ASOF', capturedAt:'...'}`（不是 string[]）。
- **AC-04** 用 ops 在隔离库导入三种 authority；无 `licenseRef` 的 LICENSED_OFFICIAL → 退出 1、无新增 snapshot；`MANUAL_SEED`/`PUBLIC_POC` 返回 `isOfficial=false`、`isPoc` 仅 POC=1、`licenseNote/sourceName` 非空；**PUBLIC_POC 不给 sourceName → 退出 1 `MISSING_FIELD:sourceName` 且不写行；CLI 与 JSON 同名字段（如 sourceName/standardName/asOfDate）不一致 → 退出 1 `IDENTITY_FIELD_CONFLICT:<field>` 且不写行；仅 JSON 提供 standardName/standardVersion 可正常导入；两者都缺 → `MISSING_FIELD`**；请求体尝试 `isOfficial=true` 被忽略/拒绝；`POST` 不能创建行业快照（无该路由）。
- **AC-05** `GET /quant/research/industries/tree`（无参数）返回包含 `SW2021` 2 根/11 节点/`maxDepth=3`；所有 `nodeKey` 唯一；`children` 递归含 `SW21-BANK-BIG-III`；医药子树 `subtreeMemberCount=79`；用隔离夹具构造「孤儿带子节点」「无根纯环」「根可达环分支」并导入 → 校验拒绝；若直接向测试表塞这三类夹具，API 全部不可达节点进 `orphans[]`（扁平 IndustryOrphanNode[]，无 children/subtreeMemberCount）、每个环分量产出对象 warning `{code:'INDUSTRY_TREE_CYCLE',nodeKeys}`、有孤儿产 `{code:'INDUSTRY_TREE_ORPHAN',orphanCount,nodeKeys}`，不丢节点/不无限递归；`resolveMembers` 对孤儿/环节点 → 1000 `INDUSTRY_CODE_NOT_REACHABLE`。
- **AC-06** 迁移前后/新代码部署前后：旧 `GET /quant/industries` 7 行；`GET /quant/industry/members?industryCode=SW21-MED` 79 行；`GET /quant/metrics` 9；`GET /quant/rules` 3；`SELECT COUNT(*) quant_metric_value`=1422 且 checksum 不变；旧 `/quant/runs/...`/规则结果 316 保持；E2E 旧业务断言保留。
- **AC-07** `bash scripts/research-ops.sh dataset-build --as-of 2026-12-25 --from 2026-01-05 --triggered-by qa` → 退出 0；`GET /quant/research/dataset-versions?asOfDate=2026-12-25` 有 PUBLISHED 版本；SQL 对拍 `SELECT COUNT(*) FROM market_daily_bar b JOIN market_instrument i ON i.code=b.code WHERE i.asset_type='STOCK' AND b.trade_date BETWEEN '2026-01-05' AND '2026-12-25'` = `components[MARKET_DAILY_BAR].rowCount`；日历/指数行数同理；coverage 每个开市日一行且 `sum(code_count)`/每日值 = SQL；`data_quality_result` 7 rules 存在（dataset=DSV id）；`data_lineage` 4 类边；`quant_pipeline_run_attempt` status SUCCESS + metrics；详情/coverage API 可读。
- **AC-08** 重复同命令：返回同 `datasetVersionId`、`reused=true`、`SELECT COUNT(*) quant_dataset_version` 不增，且 `quant_dataset_component`/`quant_dataset_coverage_daily`/`data_quality_result`（含 `as_of`）/`data_lineage` 行数与内容（checksum）不变（复用零写入，仅 attempt 新增与 run 头更新）；隔离夹具 UPDATE 一条 bar 后同 asOf 再跑：新 `version_no`/新 id、`supersedesDatasetVersionId`=旧 id、旧行/组件/覆盖/values 字节不变、checksum 不同；另验证 `checksum_version` 或 `engine_version` 不同（隔离夹具）→ 不复用而新建版本；attempt 新增历史不覆盖。
- **AC-09** 隔离夹具：删除某开市日全部 STOCK bar 或写入 `high<low` 行 → build 退出 1；dataset `status=FAILED`、`quality_status=FAIL`、`quant_pipeline_run_attempt` FAILED `QUALITY_GATE_FAILED`；`data_quality_result` 对应 HIGH FAIL 行有 failedCount/detail；旧版本不变；拿该 FAILED id 建 universe/factor → 1000 `DATASET_VERSION_NOT_PUBLISHED`；无 item/值行写入。
- **AC-10** `POST universe-snapshots {"universeKind":"ALL_A_SHARE","asOfDate":"2026-12-25","datasetVersionId":"<AC-07 的 DSV>"}` → `codeCount=5215`（SQL 对拍：当前 `market_instrument` STOCK 5223 且有 T bar 5215）；`baseCount=5223`、`excludedCount=8`、`excludedSummary.NO_BAR_ON_T=8`；`limitations` 含 `SURVIVORSHIP_BIAS_RISK`/`LIST_DATE_UNAVAILABLE`；items 分页 total=5215；同请求第二次 `reused=true` 同 id。
- **AC-11** `POST universe-snapshots {"universeKind":"INDUSTRY","asOfDate":"2026-12-25","datasetVersionId":"<AC-07 DSV>","standardCode":"SW2021","industryCode":"SW21-MED"}` → `codeCount=79`、items 与 AC-01 成员一致、`industrySnapshotId`=12-23 旧快照、`industry.authority=MANUAL_SEED`、`frozenAt` 非空且 `frozenAt == createdAt`、重复 POST 返回同 `frozenAt`（不刷新）；请求 asOf 与 dataset 不一致 → `UNIVERSE_ASOF_MISMATCH`；新增 12-26 快照后再读旧 US → 79 条/checksum/items 不变；隔离夹具改快照不影响旧 US。
- **AC-12** 隔离夹具准备有/无 T bar、SUSPENDED/其他、低于/高于阈值、不足 20 日/足够 20 日的代码；分别 POST：断言 `requireBarOnT` 两态、`excludeTradeStatuses`、`markets`、`boards`、`minAvgAmount20` 结果与独立 SQL 手算一致；`minAvgAmount20` 在 dataset range 不足 20 日 → 1000 `FILTER_LOOKBACK_INSUFFICIENT`；传 `minListDays`/未知键 → 1000 `UNSUPPORTED_FILTER:<key>` 且 `SELECT COUNT(*)` universe 表不增；`excludedCount=baseCount-codeCount` 且 summary 求和一致。
- **AC-13** `GET /quant/research/factors` → 9 items，均含 dataSource/dependencies/minHistoryBars/version/definitionHash/definitionVerified=true；`quant_metric_version` 9 行；`GET /factors/MA20/versions` 可见 v1；隔离夹具插入 `quant_metric` 定义改但无对应 version/hash 或 hash 不匹配 → `POST factor-batches` 1000 `METRIC_VERSION_NOT_FOUND`（不静默用当前）；batch 记录的 metricVersion/definitionHash 与目录一致。
- **AC-14** 用 AC-11 的 79 universe + `POST factor-batches`（metricCodes 省略或 9 个）→ 9 个 SUCCESS 批，每批 `universeSize=valueCount=79`、`missingCount=invalidCount=0`、`coverageRatio=1.0`，总 711 个 value 行；独立脚本/ SQL 按 `calc` 口径复算 MA20/ROC20/RSI14/AMT20（窗口 `trade_date ≥ T-250天` 内 close 非空>0 的 bars）与 6 位小数对拍；**legacy `compute` 同输入同 universe 只比较其实际输出且 batch=OK 的值，legacy 缺 key 者 batch 必须非 OK（用短历史夹具验证），不比较 null**；`SELECT COUNT(*) quant_metric_value` 仍 1422、旧 `/quant/metrics/values` 结果不变。
- **AC-15** 隔离夹具含历史不足、T 无 bar、T close NULL/≤0、离群值：每批 value 行数 = universeSize；`MISSING`/`INVALID` 行 `value IS NULL`、reasonCode 属枚举；`value_count+missing_count+invalid_count=universe_size`；`missingReasons` = 按 status/reason 聚合；离群值只 `EXTREME_ROBUST_Z`、原值未改；n<5 或 MAD=0 不标；`stats.n/median/mad` 可复算。
- **AC-16** 重复同 POST → 各批 `reused=true`，`quant_factor_batch`/`quant_factor_value` 行数不增，旧批字段不变；换 `datasetVersionId`/universe/定义（隔离夹具）→ 新 batchId；`inputChecksum` 变（改一条 close 的隔离夹具）→ 新批；数据不变但 `quant_metric_version` 内容/snapshot 不同 → `METRIC_VERSION_NOT_FOUND`；全市场 5215 universe → 1000 `FACTOR_BATCH_TOO_LARGE`（默认 1000 cap）；模拟事务失败（测试故障注入/非法行）→ 批 FAILED、0 value 行；不存在/未知 metric → 1000 `METRIC_NOT_FOUND`。
- **AC-17** `GET /quant/research/benchmarks` → `indexes.length=8` 含 `IDX-000300`，`industryEqualWeight.methodVersion=INDUSTRY_EW_DAILY_V1`，`isPoc=true`；`GET .../benchmarks/series?benchmarkCode=IDX-000300&datasetVersionId=<DSV>&from=2026-01-05&to=2026-12-25`：任取 3 日按 `close_t/close_prev−1` 手算（12 位）一致；首日/无前值 -> null + `NO_PREV_CLOSE`；造无 bar 日 -> null + `NO_INDEX_BAR`；区间越界 → `BENCHMARK_RANGE_INVALID`。
- **AC-18** 小夹具：标准有快照日 12-23、次日 12-24 变更（在隔离库），成员含 suspend/pre_close NULL/无 bar 的代码；调用行业等权：12-22 → `NO_SNAPSHOT/INDUSTRY_SNAPSHOT_NOT_AVAILABLE`；12-23、12-24 各用当日最近生效快照（非未来），日收益=合格成员 `close/pre_close−1` 均值（12 位）与手算一致；`eligibleCount/subtreeMemberCount/coverageRatio` 对；显式 `industrySnapshotId`（as_of≤from）固定；无合格成员→`NO_ELIGIBLE_MEMBER`；无快照→对应 reason；日期集合仅开市日。
- **AC-19** 权限：用无 QUANT_VIEW 的令牌/角色调任一 `/quant/research/**` GET → `resultCode=1,errorCode=1000` 文案含 QUANT_VIEW；无 QUANT_MANAGE 调 POST → 同（含 QUANT_MANAGE）；有 QUANT_MANAGE 但缺 `X-User-Name` → `MISSING_OPERATOR`；有效写成功后 `audit_log` 有对应 operation/entity_id；对只读 GET 前后对旧业务表/旧种子表做 checksum：不变；对 POST 后除 §3 白名单表外 checksum 不变（重点：`data_snapshot`、`market_*`、`trade_*`、`entry` 类、`audit_finding`、`risk_alert`、旧 `quant_industry_*` 不变）。
- **AC-20** 迁移：对隔离库连续执行 SQL 两次 → 无错、无重复行、旧表/旧指标值不变；`python3 -m py_compile scripts/research_ops.py scripts/docker-healthcheck.py`；`bash scripts/research-ops.sh status` 只读；锁冲突并发（两个同 as-of build）第二个退 3、无新 attempt；健康检查在无研究数据时仅 WARN，最新 DATASET_BUILD FAILED 时 FAIL、陈旧 RUNNING 时 FAIL；`python3 scripts/docker-healthcheck.py` 退出 0；`docker compose ps` 17 容器；`bash scripts/doc-lint.sh` 0 error（INDEX 未登记/测试报告缺失为 Lead 收口 warning）；更新后的 `frontend` E2E 通过（AC-05/06 的多根+79/3/9 断言）、`npm run typecheck`/`test:unit`/`build`/`test:e2e`；`bash scripts/ci-local.sh` 通过。

### 12.3 回归与门禁命令（实现后由实现者/评审执行）

```bash
# 后端单测（新增 + 既有）
mvn -q -Dmaven.repo.local=.m2repo -pl hakira-ledger-quant,hakira-ledger-spark test
# Python ops/health 语法
python3 -m py_compile scripts/research_ops.py scripts/b3_ops.py scripts/docker-healthcheck.py
# 文档（本轮也会出现 INDEX/测试报告未登记的 WARN，不阻断；error 必须 0）
bash scripts/doc-lint.sh
# 本地门禁
bash scripts/ci-local.sh
# 服务健康（只读；实现部署后）
python3 scripts/docker-healthcheck.py
# 前端（Kimi 实现后）
(cd frontend && npm run typecheck && npm run test:unit && npm run build && npm run test:e2e)
```

### 12.4 本轮未验/需后续取证（同总体设计 §16.2）

- 官方授权、历史覆盖与条款未验；未付费、未联网抓取；官方导入验收待授权。
- DatasetVersion 全历史 build 的耗时/资源未验（AC 用 2026-01-05 起的窗口）；在 W17–W20 数据核对窗口中实测。
- 因子 Java 批全市场性能未验（cap 1000）；不把 v1 性能当全市场承诺。
- 前端 FE-7 页面/E2E 真实运行结果待 Kimi 实现后验证；本轮只给契约与断言要求。
- D12 多根参考快照是否保留待 Lead 确认；不认可则改临时夹具（AC-05 需独立夹具）。
- `market_instrument` 历史上市日/退市缺失导致的幸存者偏差不是实现 bug，已列限制；后续补数据须另立设计。

---

## 十三、实施顺序、回退与风险

### 13.1 实施步骤（每个小步可验证）

1. **迁移+种子**（§2）：12 新表/扩列/回填/种子；连续执行两次；旧表行数不变；`SELECT` 核对 2 个行业快照（7/79、11/88）与 9 版本。
2. **行业解析/树/成员**（§3）：纯函数 + SQL + API；单测 AC-01~05；FE（Kimi）可并行改 `QuantCatalog`。
3. **DatasetVersion Spark 作业 + 读 API**（§4）：checksum 向量、质量规则、覆盖、账本/锁/孤儿；AC-07~09。
4. **UniverseSnapshot API**（§5）：过滤引擎、排除计数、幂等；AC-10~12。
5. **因子目录/版本 + FactorBatch**（§6）：共享引擎/异常/覆盖/复用；AC-13~16。
6. **基准序列**（§7）：指数/行业等权；AC-17~18。
7. **ops/health/权限/审计/E2E**（§10–11、§9.5）：AC-19~20；`research-ops.sh status`；healthcheck 增量；测试报告/API-DOCUMENT/OpenAPI/typegen/INDEX/ROADMAP（Lead/Kimi）。

### 13.2 回退与风险提醒（实现评审重点）

- 迁移用幂等 DDL；实施前备份；失败不 DROP 旧表/不删旧行；`quant_metric` 扩列只加可空字段，旧 SQL 可运行。
- 不要把 `DatasetVersion` 做成 `data_snapshot` 的新 type（避免混用 B0/B3 语义）；不要改 B0/B3 作业/表；不要写 `quant_metric_value`。
- 不要用旧函数的前缀/`MAX(as_of)`/单根逻辑实现新接口；不要让前端递归依赖旧 `/quant/industries`。
- 不要写 `audit_log.detail` 超过 500 或被截断到丢失关键 id；不要把密码/内网串写入日志；不要自动重试写操作。
- 计算/读事务分开，避免长事务持锁；因子批/Universe checksum 公式必须只一个实现（共享类）并有固定向量测试。
- 质量规则对 `pre_close` NULL 不得判非法（现有数据 24016 行 NULL）；`RESEARCH_BAR_COVERAGE_DROP` 80% 阈值只针对前一开市日 codeCount，不用当前 5223 做历史门槛。
- 现有 dev 数据在 2018–2026 范围 0 天无 STOCK bar、0 行 OHLC 明显非法；若实现后 build 报 FAIL，先查是否规则写错/窗口错，而不是改数据或降级规则。
- 官方/非官方标签必须在后端权威字段与前端显示上都一致；不要在 API 省略 `isOfficial=false`。

---

## 十四、决定记录与待确认

决策 D1–D14 与依据见 [总体设计 §0](../../design/phase3/PHASE3-07-RESEARCH-DATA-FOUNDATION-DESIGN.md)；本节列出实现会用到的默认值：

- ID 规则：`IND-<standardCode>-<yyyyMMdd>-<checksum8>`、`DSV-<yyyyMMdd>-<versionNo4>`、`US-<yyyyMMdd>-<checksum12>`、`FB-<yyyyMMdd>-<12hex>`。
- 常量：`engineVersion='quant-factor-v1'`、`engineVersion(dataset)='p3-07-dataset-v1'`、`pipeline_definition_id='P3_R1_RESEARCH_DATA'`、stage=`DATASET_BUILD`、`pipeline definition/stage` 命名固定；`authority` 枚举、reasonCode 枚举见上。
- `max-universe-size=1000`；`from` 默认 2018-01-02；`requireBarOnT` 默认 true；`includeDescendants` 默认 true；`minHistoryBars` 表见 §6.1。

**待确认（默认按本设计，不阻塞评审/实现；详见总体设计 §16.3）：** 多根参考种子保留（D12）；未授权前不使用公开 POC 行业快照；全市场口径 STOCK SSE+SZSE；FactorBatch v1 cap 1000/Java；旧接口暂不改；迁移文件名/阶段文件由 Lead 分配并登记 INDEX。

---

## 十五、变更记录

| 版本 | 日期 | 变更 |
|---|---|---|
| v1.0 | 2026-12-27 | 首版（对应总体设计 v1.0）：实现范围/文件清单/不变量与现实现锚点、12 表 DDL 与迁移种子、时点行业解析/校验/checksum/导入、DatasetVersion 构建/覆盖/质量/血缘、UniverseSnapshot 过滤/幂等、因子目录/版本/FactorBatch/值网格/异常、基准与行业等权、API 契约与错误码、FE-7 契约与 E2E 更新、ops/health、权限审计并发、单测与 AC-01~20 验证命令、实施/回退/风险 |
| v1.1 | 2026-12-27 | Lead 独立评审 REQUEST_CHANGES 修复：§4.3/§4.5/§1.3/§11.3/AC-08 复用零写入+复用条件（checksum_version/engine_version/date_from/date_to）、禁止旧质量/lineage upsert；§3.3 全图 SCC+可达性字段与测试（孤儿带后代/无根纯环/根可达环）；§3.4/§10.1 CLI/JSON 身份字段冲突退1、PUBLIC_POC sourceName 必填、standardName/Version 规则；§2.4/§8/§9/AC-11 Universe `frozen_at`/`frozenAt`；§3.2 capturedAfterAsOf warning；§6.3/AC-14 只比较 OK；§2.5 `phase44_add_col` 动态幂等 SQL；测试清单同步 |
| v1.2 | 2026-12-27 | Lead focused review 阻断修复：§3.3/§8.2.1/§9.1/§9.2/§3.2/§8.3 统一 `warnings: IndustryWarning[]` 对象数组（CYCLE/ORPHAN/CAPTURED_AFTER_ASOF；capturedAfterAsOf boolean + capturedAt 对象）；定义独立 `IndustryOrphanNode` 扁平 DTO（无 children/subtreeMemberCount）与 `IndustryTreeNode`；§3.3 resolveMembers 复用 forest visited/环过滤（新增 1000 `INDUSTRY_CODE_NOT_REACHABLE`）；补 Jackson 序列化与 FE TS 契约测试；§12.1/AC-03/AC-05 同步 |

