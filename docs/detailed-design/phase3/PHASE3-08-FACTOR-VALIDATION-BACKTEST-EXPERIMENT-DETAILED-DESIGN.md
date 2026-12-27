# PHASE3-08 因子验证、策略回测、全市场批与实验预登记（R2 + B3-scale）— 详细设计

> **文档 ID：** DOC-PHASE3-08-DETAILED-DESIGN
> **版本：** v1.3 · 2026-12-27
> **阶段：** PHASE3-08 · 因子验证、策略回测、全市场批与实验预登记（R2 + B3-scale）
> **状态：** 📝 设计中（v1.3 按 Lead focused review 修订；未实现）
> **维护人：** hakira
> **上游：** [PHASE3-08 总体设计](../../design/phase3/PHASE3-08-FACTOR-VALIDATION-BACKTEST-EXPERIMENT-DESIGN.md) · [PHASE3-07 详细设计 v1.2](PHASE3-07-RESEARCH-DATA-FOUNDATION-DETAILED-DESIGN.md) · [PHASE3-07 设计 v1.2](../../design/phase3/PHASE3-07-RESEARCH-DATA-FOUNDATION-DESIGN.md) · [PHASE3-01 详细设计](PHASE3-01-SIM-EXECUTION-CONVENTION-DETAILED-DESIGN.md) · [PHASE3-01 设计](../../design/phase3/PHASE3-01-SIM-EXECUTION-CONVENTION-DESIGN.md) · [第三期总体设计](../../design/phase3/QUANT-RESEARCH-SYSTEM-OVERALL-DESIGN.md) · [FE-7 详细设计](../../frontend/detailed-design/FE-7-RESEARCH-EXPERIMENT-WORKBENCH-DETAILED-DESIGN.md)
> **关联：** [ARCHITECTURE](../../design/ARCHITECTURE.md) · [ROADMAP](../../requirements/ROADMAP.md) · [INDEX](../../INDEX.md)
> **本轮约束：** 只新增本详细设计与总体设计两份文档；不改 INDEX / ARCHITECTURE / ROADMAP / API-DOCUMENT / 代码 / 旧数据，不 commit。DDL/类名/接口/文件名为实现建议，以评审与 Lead 最终分配为准。
> **基线：** 3-07 设计 v1.2 已 APPROVE；其 phase44 实现进行中、**dev 尚未应用**。本详细设计中的 3-07 表/字段名沿用其设计文档；如果 3-07 实现评审有调整，按变更同步。既有事实（只读）：`quant_metric` 9、`quant_metric_value` 1422、`quant_rule` 3、`quant_rule_run` 4、`quant_decision` 2；`market_instrument` STOCK 5223；`market_daily_bar` 2018-01-02～2026-12-25；`trade_instrument` 87（费率默认 0.00025/最低 5/卖出印花 0.0005/过户 0.00001/lot 100）。
> **v1.1 修订（2026-12-27）：** 处理 Lead review 4 blocking + 非阻断：① parity 唯一算法=复刻 Java `FactorCalculator` 的 double 运算 + `BigDecimal.valueOf(double).setScale(6, HALF_UP)`，250 天 bar 窗口与五枚举 reasonCode（`INVALID_CLOSE_ON_T` 等），新增 `VEC-9-60` 9 指标固定向量；② 回测单一聚合顺序：逐仓 `marketValue=round2(qty×price)` → `positionValue=Σ` → `equity=cash+positionValue`（initialEquity 同序），不变量精确；③ 统一 K=交易日索引差（D 行数 K+1、E_0..E_K、年化 250/K、波动用 K 个日收益）；④ 新增 §3.0 INDUSTRY 共用窗口守卫并在 FactorPanel/FactorValidation/Backtest 三处执行（含负例/错误码/warnings 传递）；⑤ 全量创建路径 `GET_LOCK` mk 必选（含 Experiment 同 definitionHash 无 requestId 并发）；⑥ `quant_backtest_trade` UK 生成规则与验收断言；⑦ 行业非官方/capturedAfterAsOf warnings 传递到报告；⑧ floor 分组 1-based/0-based 等价说明；测试与 AC 同步。
> **v1.2 修订（2026-12-27，focused）：** Lead 1 新 blocking + 非阻断。① **锁 key 改为一律自然键**（不随 requestId 变）：Validation/Correlation/Backtest=`inputChecksum`，Experiment 注册=`definitionHash`（mk:fv/fc/bt/ex）；不同 requestId 同自然键并发串行→后到者 reused，不双 INSERT；requestId 唯一键仍兜底。② Experiment new-version 并发：group 锁 `mk:exg:<group16>`，锁内 `versionNo=MAX+1`，同 group 同 definitionHash 拒绝，`uk_exp_group_version` 冲突重读重试一次/1000 `EXPERIMENT_VERSION_CONFLICT`。③ **warnings/limitations 快照时机**：创建请求时写入对象行（panel/validation/correlation/experiment 新增 `warnings_json`/`limitations_json`，backtest 原有），后续 GET/研究报告只读冻结快照、不重算 guard；作业只追加自身 sample warning；后续新行业快照不改旧对象/reportHash；删去读时重算说法。④ 同步 §3.0/§3.1/§4.1/§4.5/§4.6/§5.2/§6.2/§6.3/§7.2/§7.3/§8.2/§11.2、测试（不同 requestId 同自然键并发四类、new-version 并发、报告快照稳定）与 AC-15/16/18；新增错误码 `EXPERIMENT_VERSION_CONFLICT`。
> **v1.3 修订（2026-12-27，focused）：** 冻结 warnings/limitations 同步到 detail 响应与 TS：§8.2 correlation/experiment 端点说明、§8.3 FactorPanel/Correlation/Experiment detail 要点补齐 warnings+limitations；§9.1 R2FactorPanel/R2FactorCorrelation/R2Experiment TS 接口补 `warnings: R2Warning[]`、`limitations: string[]`；新增 `R2DetailContractTest`（API JSON + TS 字段一致）与 AC-22 断言；明确 Experiment 未给 backtestRunId 时 limitations=universe.limitations_json，warnings 按 §3.0 同 warning 公式（winFrom=windowStartDate）包含 `INDUSTRY_SNAPSHOT_NON_OFFICIAL` 与 `INDUSTRY_SNAPSHOT_CAPTURED_AFTER_ASOF`（登记不做 §3.0 拒绝式窗口守卫），并加 `ExperimentSnapshotWarningTest`。

---

## 一、实现范围、文件清单与不变量

### 1.1 变更清单（计划）

| 文件/模块 | 变更 | 说明 |
|---|---|---|
| `file/phase45_research_validation_backtest.sql`（拟，最终编号由 Lead 分配） | 新增 | 13 张新表（§2），`CREATE TABLE IF NOT EXISTS`，无旧表 ALTER、无 seed、无 DROP。登记 `scripts/db-init.sh` 与 `docs/conventions/目录约定.md`（Lead）。 |
| `hakira-ledger-quant/.../research/controller/ResearchR2Controller.java`（或拆 validation/backtest/experiment/report 多个） | 新增 | `/quant/research/**` 3-08 全部 GET + POST 端点（§8）；`QuantPermission.require(roles, QUANT_VIEW/QUANT_MANAGE)`；写请求校验 `X-User-Name`。 |
| `.../research/service/`：`FactorPanelService`、`FactorValidationService`、`FactorCorrelationService`、`StrategyVersionService`、`BacktestRequestService`、`ExperimentService`、`ExperimentGuard`、`ResearchReportService`、`ResearchOverviewR2Service` | 新增 | 请求创建/校验/规范化/checksum/ID/幂等；读查询/DTO 组装；报告 payload/markdown 生成；决策 experimentId 校验。 |
| `.../research/support/`：`R2CanonicalJson`、`R2Checksums`、`R2Ids`、`R2ReasonCodes`（或复用 3-07 support） | 新增 | canonical JSON / SHA-256 规范（§2.1/§5.12）；ID 生成；稳定 reasonCode。 |
| `.../research/mapper/`：`FactorPanelMapper`、`FactorValidationMapper`、`FactorCorrelationMapper`、`StrategyVersionMapper`、`BacktestMapper`、`ExperimentMapper`、`ResearchReportMapper`、`ResearchR2OverviewMapper` | 新增 | MyBatis 注解 SQL；只读写 §2 新表/共享只读表；不写 3-07/旧表。 |
| `.../research/dto/`：`FactorPanelCreateRequest`、`FactorValidationCreateRequest`、`FactorCorrelationCreateRequest`、`StrategyCreateRequest`、`BacktestCreateRequest`、`ExperimentCreateRequest`、`ReportCreateRequest` 等 | 新增 | 请求/响应 DTO；字段以 §8 为准；`ObjectMapper` 序列化 JSON。 |
| `hakira-ledger-quant/.../quant/service/QuantDecisionService.java`（仅 create 与 createManual） | 修改（极小） | 调 `ExperimentGuard`：`experimentId` 非空时校验存在/REGISTERED/`decision_date ≥ DATE(registered_at)`；不改其它语义/旧数据。 |
| `hakira-ledger-spark/.../spark/r2/`：`ResearchFactorPanelJob`、`ResearchFactorValidationJob`、`ResearchFactorCorrelationJob`、`ResearchBacktestJob` + options | 新增 | 四个 one-shot Spark 作业（§3–§5）；只读 3-07/行情，写 3-08 表 + 账本。 |
| `.../spark/r2/engine/`：`FactorPanelEngine`、`FactorFormulaPort`、`FactorAnomaly`、`ForwardReturnCalculator`、`IcCalculator`、`QuantileCalculator`、`ValidationSummaryCalculator`、`CorrelationCalculator`、`StrategySignalEvaluator`、`BacktestEngine`、`BacktestFeeModel`、`BacktestAccounting`、`BacktestBenchmark`、`BacktestMetrics`、`BacktestResultHasher` | 新增 | 纯函数/可单测的引擎组件（建议）；与 3-07 Java `FactorCalculator` 同公式。 |
| `.../spark/r2/support/`：`R2RunLedger`、`R2Locks`、`R2CanonicalJson`、`R2Checksums`、`R2ResultWriters` | 新增 | 账本/命名锁/孤儿收口/批量写/哈希（对齐 3-07 `ResearchDatasetRunLedger` 风格，独立副本，不改 3-07 类）。 |
| `scripts/research-ops.sh` + `scripts/research_ops.py` | 修改（增量） | 新增 `factor-panel-build` / `factor-validate` / `factor-correlate` / `backtest` / `status`；保留 3-07 子命令语义；锁/attempt/退出码 0/1/2/3。 |
| `scripts/docker-healthcheck.py` | 修改（只读增量） | 3-08 新表存在性/最近作业 FAILED/RUNNING 陈旧/无数据 WARN；不动旧检查与 17 容器断言。 |
| `scripts/ci-local.sh` | 修改（建议） | 若尚未包含，纳入 quant/spark 的 R2 单测；不改旧门禁语义。 |
| `hakira-ledger-quant/src/test/**`、`hakira-ledger-spark/src/test/**` | 新增/修改 | 单测/集成/SQL 断言/parity（§12）；A2 决策测试用合法 experiment 夹具更新（见 §6.3）。 |
| `frontend/`（Kimi） | 后续实现 | 因子验证/回测/实验预登记/报告页 + API 适配 + 单测/E2E（§9）；本轮不改。 |
| `docs/design/API-DOCUMENT.md`、OpenAPI、`frontend/src/api/types/*`、`docs/INDEX.md`、ARCHITECTURE、ROADMAP、`docs/test/phase3/PHASE3-08-*.md` | Lead/Kimi 收口 | 本轮不改；实现/验收后更新；typegen 不手改。 |
| `docker-compose.yml`、`hakira-ledger-flink`、entry/trade/stock/auth/task | 不改 | 无新容器/主题/权限码/调度器；只用既有 `spark-job` profile。 |

### 1.2 写范围与非范围

- 写范围 = 3-08 新表（13）+ `quant_pipeline_run/_attempt` + `audit_log`；读 3-07/行情/规则；实现代码范围为 quant research r2 包、spark r2 包、`QuantDecisionService` 极小改动、ops/healthcheck/ci、迁移与测试。
- 不改 3-07 任何表/数据/API 与实现（research 包不修改）；不改 B0–B3、Flink、collector、trade、entry、frontend（本期）；不写 Kafka；不新增服务/容器/权限。
- 业务失败按既有 `Result<T>`：`BizException(BIZ_ERROR)` → `resultCode=1,errorCode=1000`，`errorInfo` 以稳定 reasonCode 开头（§8.4）；空态 200 + 空数组；GET 无副作用。
- JSON 字段 camelCase；日期 `yyyy-MM-dd`；时间 ISO-8601 `+08:00`；金额/比率为字符串或数字按既有习惯（比率/因子值以 JSON number，金额/价格建议 string 以保精度；以 §8 示例为准）；空值 `null` 不写 0。

### 1.3 不变量（与总体设计 §11.2 一致，实现/测试逐条覆盖）

1. **旧基线不变**：3-07 既有表/数据、`quant_metric_value` 1422、`quant_rule` 3、`quant_rule_run` 4、`quant_decision` 2、3 条规则/9 指标/旧看板不变；不写 3-07/trade/entry/market/B0–B3 表；旧 `/quant/**` API 行为不变。
2. **FactorPanel**：网格 = universe × 区间交易日；每格一行；`ok+missing+invalid=row_count`；OK 才有值（MISSING/INVALID 的 value NULL）；异常只标不改值；公式/缺失/异常与 3-07 Java 批 parity；同一 inputChecksum 未失败对象复用；非 SUCCESS 不可被消费；t 日计算只用 ≤t bar。
3. **验证/相关性**：forwardReturn 固定 `NEXT_OPEN_TO_CLOSE_V1`（t+1 开盘入场、t+h 收盘、NORMAL/open>0、close>0）；IC=Pearson、RankIC=Spearman（平均秩）；分层按 (value,code) 排序 `floor(i×q/n)+1`；聚合可由 daily 行复算；样本不足不补 0/不冒称通过；minObs/minDates 语义一致。
4. **Strategy**：不可变；definitionHash 由规范化 spec 决定；同 hash 复用；metric version 必须精确存在于 `quant_metric_version` 且 hash 一致；无更新/删除接口。
5. **回测**：与 NEXT_OPEN 同口径（§5.5–5.9）；无 t 日成交；执行价=open；只 NORMAL；cap/lot/费用/现金/过期/REJECTED 规则一致；T+1；equity=cash+持仓市值；同 inputChecksum 两次成功 resultHash 相等；旧 SUCCESS 不覆盖；FAILED 重试不重复行；无未来数据。
6. **实验**：REGISTERED 后不可改；new-version 新 id/同 group/version+1/previous 指向旧/definitionHash 不同；minSamples≥20（<30 warning）；主指标/排除/停止键合法；关联决策仅新建时校验；旧行不改。
7. **报告**：仅终态对象可生成；payload 含 refs/limitations/disclaimer；`conclusion.level=DESCRIPTIVE_ONLY`、`verdict=null`；无「验证通过/策略有效」；reportHash 幂等不可变。
8. **安全/账本**：GET 不写；POST 要权限+操作人+audit；写白名单；对象状态机/attempt/锁/孤儿收口如设计；每对象独立 pipeline_definition_id；无新容器/主题/权限码；迁移幂等。
9. **诚实性**：3-08 无 verdict/EXPLORATORY；`sampleStatus` 只是描述性；不代替 3-09 评估。

### 1.4 现实现锚点（只读核查 2026-12-27，改造要避开）

- **3-07 已实现/在设计中的对象**：`ResearchDatasetRunLedger`（`P3_R1_RESEARCH_DATA`、stage `DATASET_BUILD`、命名锁 `hakira:research:dataset:<asOf>`）已存在（spark dataset 包）；quant research 包（3-07）正在实现；**phase44 未落 dev**。3-08 不依赖其代码名称，只按设计字段/表名集成。
- **QuantDecisionService**：`create(QuantDecisionCreateRequest)` 与 `createManual(QuantDecisionManualCreateRequest)` 各自读 `experimentId` 仅检查长度 ≤40 后存库（`QuantDecisionService.java:68,99,149,201` 附近）；3-08 在这两处调用 `ExperimentGuard.check(experimentId, decisionDate)`。旧 3-06 测试（QuantDecisionServiceA2Test 等）若带 dummy experimentId 需要新增 experiment 夹具（实现时）。
- **QuantRuleService.run**：SCORE 的 `percentile(sorted, v) = (less + 0.5*eq)/n`；方向 HIGHER→p、LOWER→1−p、NEUTRAL→`max(0,1−|v−50|/50)`；缺值 p=0；`score=BigDecimal.valueOf(100*sw/totalWeight).setScale(2,HALF_UP)`；排序 `Double.compare(scoreB,scoreA)` 无显式 tie-break；topN 取前 N。3-08 复用公式并在同分时 `code ASC`。TRIGGER 现有排序 triggered 优先、code 升序。
- **交易费率/执行**：`TradeOrderService.execute` 仅 `trade_status=NORMAL` 成交；`cap = floor(volume × rate / lot) × lot − 当日该 order 已成交`；`price=open`；费用按 `trade_instrument` 的 rate/min/stamp/transfer，金额/费用 2 位 HALF_UP，avg 6 位；`trade_time` 09:30；T+1 由 `qty_available` 语义保证（回测用自然 T+1）。`trade_instrument` 当前 87 行、lot=100、费率 0.00025/5/0.0005/0.00001。
- **`quant_metric_version`**（3-07）：`(metric_code, version)` PK，`definition_hash`；9 个 v1；`direction`；`min_history_bars`。3-08 请求策略/验证时必须校验精确版本。
- **`quant_factor_batch/value`（3-07）**：`FB-<date>-...`、`engine_version=quant-factor-v1`、`input_checksum`、`value_status` 枚举；3-08 只读其校验用对照（parity），不写。
- **共享表**：`quant_pipeline_run` 唯一 `(pipeline_definition_id, trade_date, stage)` / `run_key`；`quant_pipeline_run_attempt` 唯一 `(run_id, attempt)`；`audit_log.detail varchar(500)`；`audit_log` 常用列（operation/entity_type/entity_id/operator/detail）按既有 B1/A2 写法。
- **`market_daily_bar`** 列：code/trade_date/open/high/low/close/pre_close/volume/amount/turnover_rate/trade_status/batch_id（PK (code, trade_date)）；**`market_instrument`**：code/name/market/board/asset_type/list_date/delist_date/lot_size/...；`market_calendar`：trade_date/prev_trade_date/next_trade_date/is_open；`market_index_bar`：index_code 同 bar 字段。
- **dev 事实**：phase44 未应用；quant_decision 已有 A2 列；`quant_decision.experiment_id` length 40（3-08 experimentId 规划 `EXP-<yyyyMMdd>-<8hex>`=21 字符）；`quant_metric_value` 1422、`quant_rule_run` 4、`quant_decision` 2。

---

## 二、数据模型（DDL）

### 2.1 总则

- 全部新表 `ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci`；无外键/触发器；`datetime(3)` 存 Asia/Shanghai 本地时间；`json` 列存 JSON 文档（同 B0/3-07）。
- ID 长度 ≤48：`FP-<yyyyMMdd(dateTo)>-<8hex>`、`VL-<yyyyMMdd(dateTo)>-<8hex>`、`FC-<yyyyMMdd(dateTo)>-<8hex>`、`SV-<yyyyMMdd>-<8hex>`、`BT-<yyyyMMdd(start)>-<8hex>`、`EXP-<yyyyMMdd>-<8hex>`、`RPT-<yyyyMMdd>-<8hex>`（8hex 随机，由既有 `IdGeneratorUtil` 截取/生成；同对象的 ID 不复用）。`experimentId ≤40` 兼容 `quant_decision.experiment_id`。
- 所有写入由应用校验；唯一键只做幂等/并发兜底；状态列 `varchar(16)`；金额 `decimal(20,2)`、价格 `decimal(18,4)`、成本 `decimal(18,6)`、比率 `decimal(18,10)`、覆盖率 `decimal(9,6)`；时间戳全 `datetime(3)`。
- `request_id varchar(64)` + `request_hash char(64)` 用于 POST 幂等（validation/correlation/backtest/experiment）；`UNIQUE KEY (request_id)` 对 NULL 多个可用（MySQL 唯一索引允许多 NULL）。`reproduce_of varchar(48)` 仅同 inputChecksum 的复跑。

### 2.2 FactorPanel

```sql
CREATE TABLE IF NOT EXISTS quant_factor_panel (
  panel_id             varchar(48) NOT NULL,
  metric_code          varchar(32) NOT NULL,
  metric_version       varchar(16) NOT NULL,
  definition_hash      char(64)    NOT NULL,
  dataset_version_id   varchar(48) NOT NULL,
  universe_snapshot_id varchar(48) NOT NULL,
  date_from            date        NOT NULL,
  date_to              date        NOT NULL,
  engine_version       varchar(32) NOT NULL,  -- spark-factor-v1
  input_checksum       char(64)    NOT NULL,  -- FACTOR_PANEL_INPUT_V1
  universe_size        int         NOT NULL,
  trade_day_count      int         NOT NULL,
  row_count            bigint      NOT NULL,
  ok_count             bigint      NOT NULL DEFAULT 0,
  missing_count        bigint      NOT NULL DEFAULT 0,
  invalid_count        bigint      NOT NULL DEFAULT 0,
  anomaly_count        bigint      NOT NULL DEFAULT 0,
  coverage_ratio       decimal(9,6) NULL,
  missing_reasons_json json        NULL,
  stats_json           json        NULL,
  warnings_json        json        NULL,  -- §3.0 guard/universe 快照，创建时冻结
  limitations_json     json        NULL,
  status               varchar(16) NOT NULL,  -- REQUESTED/RUNNING/SUCCESS/FAILED
  error_code           varchar(64) NULL,
  error_msg            varchar(500) NULL,
  created_by           varchar(64) NOT NULL,
  created_at           datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  started_at           datetime(3) NULL,
  finished_at          datetime(3) NULL,
  PRIMARY KEY (panel_id),
  KEY idx_fp_input (input_checksum, status),
  KEY idx_fp_metric (metric_code, metric_version, date_to),
  KEY idx_fp_dataset (dataset_version_id, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS quant_factor_panel_value (
  panel_id          varchar(48) NOT NULL,
  trade_date        date        NOT NULL,
  code              varchar(16) NOT NULL,
  value             decimal(24,6) NULL,
  value_status      varchar(16) NOT NULL,  -- OK/MISSING/INVALID
  reason_code       varchar(64) NULL,
  anomaly_flags_json json       NULL,
  PRIMARY KEY (panel_id, trade_date, code),
  KEY idx_fpv_status (panel_id, trade_date, value_status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
```

- `panel_id` 不在 checksum 中；同 inputChecksum 的 SUCCESS/REQUESTED/RUNNING 唯一由应用「查询+锁」复用（不设 unique；FAILED 可多次）。`row_count = universe_size × trade_day_count`；`ok_count+missing_count+invalid_count=row_count`；`coverage_ratio = ok_count/row_count`（6 位）。`anomaly_count` 为带 `EXTREME_ROBUST_Z` 标记的 OK 值数。
- `missing_reasons_json`：`{reasonCode: count}`；`stats_json`：`{formulaEngineVersion, anomalyRuleVersion, anomalyThreshold, anomalyCount, generatedByJob}` 等摘要（非逐日）。

### 2.3 FactorValidation / Correlation

```sql
CREATE TABLE IF NOT EXISTS quant_factor_validation (
  validation_id        varchar(48) NOT NULL,
  panel_id             varchar(48) NOT NULL,
  metric_code          varchar(32) NOT NULL,
  metric_version       varchar(16) NOT NULL,
  definition_hash      char(64)    NOT NULL,
  dataset_version_id   varchar(48) NOT NULL,
  universe_snapshot_id varchar(48) NOT NULL,
  date_from            date        NOT NULL,
  date_to              date        NOT NULL,
  horizons_json        json        NOT NULL,  -- 排序去重正整数数组
  quantile_count       int         NOT NULL,
  min_obs              int         NOT NULL,
  min_dates            int         NOT NULL,
  forward_return_method varchar(32) NOT NULL DEFAULT "NEXT_OPEN_TO_CLOSE_V1",
  engine_version       varchar(32) NOT NULL DEFAULT "spark-validation-v1",
  input_checksum       char(64)    NOT NULL,  -- FACTOR_VALIDATION_INPUT_V1
  sample_status        varchar(16) NULL,  -- ADEQUATE/INSUFFICIENT
  warnings_json        json        NULL,
  limitations_json     json        NULL,
  result_hash          char(64)    NULL,
  reproduce_of         varchar(48) NULL,
  status               varchar(16) NOT NULL,  -- REQUESTED/RUNNING/SUCCESS/FAILED
  error_code           varchar(64) NULL,
  error_msg            varchar(500) NULL,
  request_id           varchar(64) NULL,
  request_hash         char(64)    NULL,
  created_by           varchar(64) NOT NULL,
  created_at           datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  started_at           datetime(3) NULL,
  finished_at          datetime(3) NULL,
  PRIMARY KEY (validation_id),
  UNIQUE KEY uk_fv_request (request_id),
  KEY idx_fv_input (input_checksum, status),
  KEY idx_fv_panel (panel_id, status),
  KEY idx_fv_created (created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS quant_factor_validation_horizon (
  validation_id        varchar(48) NOT NULL,
  horizon_days         int         NOT NULL,
  n_dates              int         NOT NULL DEFAULT 0,
  n_obs                bigint      NOT NULL DEFAULT 0,
  n_dates_quantile     int         NOT NULL DEFAULT 0,
  mean_ic              decimal(18,8) NULL,
  median_ic            decimal(18,8) NULL,
  std_ic               decimal(18,8) NULL,
  icir                 decimal(18,8) NULL,
  positive_ic_ratio    decimal(9,6) NULL,
  mean_rank_ic         decimal(18,8) NULL,
  median_rank_ic       decimal(18,8) NULL,
  std_rank_ic          decimal(18,8) NULL,
  rank_icir            decimal(18,8) NULL,
  positive_rank_ic_ratio decimal(9,6) NULL,
  mean_top_return      decimal(18,8) NULL,
  mean_bottom_return   decimal(18,8) NULL,
  mean_long_short_return decimal(18,8) NULL,
  quantile_mean_returns_json json   NULL,
  sample_status        varchar(16) NOT NULL,  -- ADEQUATE/INSUFFICIENT
  reasons_json         json        NULL,
  PRIMARY KEY (validation_id, horizon_days)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS quant_factor_validation_daily (
  validation_id        varchar(48) NOT NULL,
  signal_date          date        NOT NULL,
  horizon_days         int         NOT NULL,
  entry_date           date        NULL,
  exit_date            date        NULL,
  n                    int         NOT NULL DEFAULT 0,
  ic                   decimal(18,8) NULL,
  rank_ic              decimal(18,8) NULL,
  reason_code          varchar(64) NULL,
  quantile_returns_json json       NULL,
  top_return           decimal(18,8) NULL,
  bottom_return        decimal(18,8) NULL,
  long_short_return    decimal(18,8) NULL,
  PRIMARY KEY (validation_id, signal_date, horizon_days),
  KEY idx_fvd_horizon (validation_id, horizon_days, signal_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS quant_factor_correlation (
  correlation_id       varchar(48) NOT NULL,
  panel_a_id           varchar(48) NOT NULL,
  panel_b_id           varchar(48) NOT NULL,
  metric_a_code        varchar(32) NOT NULL,
  metric_a_version     varchar(16) NOT NULL,
  metric_a_definition_hash char(64) NOT NULL,
  metric_b_code        varchar(32) NOT NULL,
  metric_b_version     varchar(16) NOT NULL,
  metric_b_definition_hash char(64) NOT NULL,
  dataset_version_id   varchar(48) NOT NULL,
  universe_snapshot_id varchar(48) NOT NULL,
  date_from            date        NOT NULL,
  date_to              date        NOT NULL,
  method               varchar(16) NOT NULL DEFAULT "SPEARMAN",
  min_obs              int         NOT NULL,
  min_dates            int         NOT NULL,
  engine_version       varchar(32) NOT NULL DEFAULT "spark-validation-v1",
  input_checksum       char(64)    NOT NULL,  -- FACTOR_CORRELATION_INPUT_V1
  n_dates              int         NULL,
  n_obs                bigint      NULL,
  mean_corr            decimal(18,8) NULL,
  std_corr             decimal(18,8) NULL,
  min_corr             decimal(18,8) NULL,
  max_corr             decimal(18,8) NULL,
  positive_ratio       decimal(9,6) NULL,
  sample_status        varchar(16) NULL,
  daily_corr_json      json        NULL,  -- [{tradeDate,n,corr}] 有效日
  warnings_json        json        NULL,
  limitations_json     json        NULL,
  result_hash          char(64)    NULL,
  reproduce_of         varchar(48) NULL,
  status               varchar(16) NOT NULL,
  error_code           varchar(64) NULL,
  error_msg            varchar(500) NULL,
  request_id           varchar(64) NULL,
  request_hash         char(64)    NULL,
  created_by           varchar(64) NOT NULL,
  created_at           datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  started_at           datetime(3) NULL,
  finished_at          datetime(3) NULL,
  PRIMARY KEY (correlation_id),
  UNIQUE KEY uk_fc_request (request_id),
  KEY idx_fc_input (input_checksum, status),
  KEY idx_fc_panel (panel_a_id, panel_b_id, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
```

> 注：MySQL 的 `DEFAULT "..."` 在默认 sql_mode 下作为字符串可用；实现落盘时可改为单引号字面量（SQL 文件里可正常使用），本设计为避免外层标记冲突用双引号展示。

- `quant_factor_validation` 的 `warnings_json` 为对象数组 `[{code, horizonDays?, message?}]`（沿用 3-07 warnings 必须对象的约定）；`reasons_json` 为 `{reasonCode:count}`。daily 行为日期全集（[dateFrom,dateTo] 内交易日 × horizons），`n=0` 行也必须写（有 reasonCode）；因此数组行数 = 交易日数 × horizon 数（验收可断言）。
- IC/RankIC 为 null 不写 0；`n_dates` 只计 `ic IS NOT NULL` 的日；`n_obs` 为这些日的 n 之和；`n_dates_quantile` 为有 `quantile_returns_json` 的日数。
- `daily_corr_json` 仅含有效日（n≥minObs），最多与区间交易日数同量级；不含无效日（无效日不用于汇总）。

### 2.4 StrategyVersion 与 Backtest

```sql
CREATE TABLE IF NOT EXISTS quant_strategy_version (
  strategy_version_id          varchar(48) NOT NULL,
  strategy_name                varchar(128) NOT NULL,
  description                  varchar(500) NULL,
  version_no                   int         NOT NULL DEFAULT 1,
  previous_strategy_version_id varchar(48) NULL,
  rule_type                    varchar(16) NOT NULL,  -- SCORE/TRIGGER
  logic_op                     varchar(8)  NULL,  -- TRIGGER: AND/OR
  top_n                        int         NOT NULL,
  weighting                    varchar(24) NOT NULL,  -- EQUAL_WEIGHT/SCORE_PROPORTIONAL
  source_rule_id               varchar(32) NULL,
  source_rule_version          int         NULL,
  spec_json                    json        NOT NULL,
  definition_hash              char(64)    NOT NULL,  -- STRATEGY_DEF_V1
  status                       varchar(16) NOT NULL DEFAULT "ACTIVE",
  created_by                   varchar(64) NOT NULL,
  created_at                   datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (strategy_version_id),
  UNIQUE KEY uk_sv_definition (definition_hash),
  KEY idx_sv_name (strategy_name, version_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS quant_backtest_run (
  backtest_id                  varchar(48) NOT NULL,
  strategy_version_id          varchar(48) NOT NULL,
  strategy_definition_hash     char(64)    NOT NULL,
  strategy_spec_json           json        NOT NULL,
  dataset_version_id           varchar(48) NOT NULL,
  universe_snapshot_id         varchar(48) NOT NULL,
  factor_panel_ids_json        json        NOT NULL,
  start_date                   date        NOT NULL,
  end_date                     date        NOT NULL,
  benchmark_code               varchar(48) NOT NULL,
  benchmark_method_version     varchar(32) NOT NULL,
  benchmark_params_json        json        NULL,
  initial_portfolio_state_json json        NOT NULL,
  initial_equity               decimal(20,2) NOT NULL,
  participation_rate           decimal(10,6) NOT NULL,
  fee_model_json               json        NOT NULL,
  execution_policy             varchar(16) NOT NULL DEFAULT "NEXT_OPEN",
  order_type                   varchar(8)  NOT NULL DEFAULT "MARKET",
  tif                          varchar(8)  NOT NULL DEFAULT "DAY",
  engine_version               varchar(32) NOT NULL DEFAULT "spark-backtest-v1",
  input_checksum               char(64)    NOT NULL,  -- BACKTEST_INPUT_V1
  status                       varchar(16) NOT NULL,  -- REQUESTED/RUNNING/SUCCESS/FAILED
  error_code                   varchar(64) NULL,
  error_msg                    varchar(500) NULL,
  metrics_json                 json        NULL,  -- r2-backtest-metrics-v1
  warnings_json                json        NULL,
  limitations_json             json        NULL,
  reproduce_of                 varchar(48) NULL,
  result_hash                  char(64)    NULL,  -- R2_BACKTEST_RESULT_V1
  request_id                   varchar(64) NULL,
  request_hash                 char(64)    NULL,
  created_by                   varchar(64) NOT NULL,
  created_at                   datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  started_at                   datetime(3) NULL,
  finished_at                  datetime(3) NULL,
  PRIMARY KEY (backtest_id),
  UNIQUE KEY uk_bt_request (request_id),
  KEY idx_bt_input (input_checksum, status),
  KEY idx_bt_strategy (strategy_version_id, start_date),
  KEY idx_bt_dataset (dataset_version_id, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS quant_backtest_equity_daily (
  backtest_id           varchar(48) NOT NULL,
  trade_date            date        NOT NULL,
  equity                decimal(20,2) NOT NULL,
  equity_index          decimal(18,10) NOT NULL,
  cash                  decimal(20,2) NOT NULL,
  position_value        decimal(20,2) NOT NULL,
  daily_return          decimal(18,10) NULL,
  benchmark_value       decimal(20,6) NULL,
  benchmark_index       decimal(18,10) NULL,
  benchmark_daily_return decimal(18,10) NULL,
  drawdown              decimal(18,10) NOT NULL DEFAULT 0,
  holdings_count        int         NOT NULL DEFAULT 0,
  buy_amount            decimal(20,2) NOT NULL DEFAULT 0,
  sell_amount           decimal(20,2) NOT NULL DEFAULT 0,
  fees                  decimal(20,2) NOT NULL DEFAULT 0,
  PRIMARY KEY (backtest_id, trade_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS quant_backtest_trade (
  backtest_id       varchar(48) NOT NULL,
  trade_seq         int         NOT NULL,
  signal_date       date        NOT NULL,
  execution_date    date        NOT NULL,
  code              varchar(16) NOT NULL,
  side              varchar(8)  NOT NULL,  -- BUY/SELL
  trigger_code      varchar(32) NULL,  -- REBALANCE/STOP_LOSS/TAKE_PROFIT/MAX_HOLD
  requested_qty     int         NOT NULL,
  filled_qty        int         NOT NULL DEFAULT 0,
  expired_qty       int         NOT NULL DEFAULT 0,
  price             decimal(18,4) NULL,
  amount            decimal(20,2) NULL,
  commission        decimal(18,2) NOT NULL DEFAULT 0,
  stamp_duty        decimal(18,2) NOT NULL DEFAULT 0,
  transfer_fee      decimal(18,2) NOT NULL DEFAULT 0,
  status            varchar(16) NOT NULL,  -- FILLED/PARTIALLY_FILLED/EXPIRED/REJECTED/SKIPPED
  reason_code       varchar(64) NULL,
  rank_no           int         NULL,
  target_weight     decimal(12,8) NULL,
  detail_json       json        NULL,
  PRIMARY KEY (backtest_id, trade_seq),
  UNIQUE KEY uk_bt_trade (backtest_id, signal_date, code, side),
  KEY idx_bt_trade_status (backtest_id, status),
  KEY idx_bt_trade_exec (backtest_id, execution_date, code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS quant_backtest_position_daily (
  backtest_id     varchar(48) NOT NULL,
  trade_date      date        NOT NULL,
  code            varchar(16) NOT NULL,
  qty             int         NOT NULL,
  avg_cost        decimal(18,6) NOT NULL,
  entry_date      date        NOT NULL,
  valuation_price decimal(18,4) NOT NULL,
  price_date      date        NOT NULL,
  market_value    decimal(20,2) NOT NULL,
  weight          decimal(12,8) NULL,
  PRIMARY KEY (backtest_id, trade_date, code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
```

### 2.5 Experiment 与 ResearchReport

```sql
CREATE TABLE IF NOT EXISTS quant_experiment (
  experiment_id          varchar(48) NOT NULL,
  experiment_group_id    varchar(48) NOT NULL,
  version_no             int         NOT NULL DEFAULT 1,
  previous_experiment_id varchar(48) NULL,
  status                 varchar(16) NOT NULL DEFAULT "REGISTERED",
  schema_version         varchar(16) NOT NULL DEFAULT "r2-experiment-v1",
  title                  varchar(200) NOT NULL,
  hypothesis             varchar(2000) NOT NULL,
  falsification_condition varchar(2000) NOT NULL,
  primary_metric         varchar(32) NOT NULL,
  success_criteria_json  json        NOT NULL,
  min_samples            int         NOT NULL,
  sample_unit            varchar(32) NOT NULL DEFAULT "DECISION_CYCLE",
  window_start_date      date        NOT NULL,
  window_end_date        date        NOT NULL,
  dataset_version_id     varchar(48) NOT NULL,
  universe_snapshot_id   varchar(48) NOT NULL,
  strategy_version_id    varchar(48) NOT NULL,
  backtest_run_id        varchar(48) NULL,
  benchmark_json         json        NULL,
  warnings_json          json        NULL,
  limitations_json       json        NULL,
  spec_json              json        NOT NULL,
  definition_hash        char(64)    NOT NULL,  -- EXPERIMENT_DEF_V1
  registered_by          varchar(64) NOT NULL,
  registered_at          datetime(3) NOT NULL,
  request_id             varchar(64) NULL,
  request_hash           char(64)    NULL,
  PRIMARY KEY (experiment_id),
  UNIQUE KEY uk_exp_group_version (experiment_group_id, version_no),
  UNIQUE KEY uk_exp_request (request_id),
  KEY idx_exp_status (status, registered_at),
  KEY idx_exp_hash (definition_hash)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS quant_research_report (
  report_id        varchar(48) NOT NULL,
  report_type      varchar(32) NOT NULL,
  ref_id           varchar(48) NOT NULL,
  title            varchar(200) NOT NULL,
  schema_version   varchar(16) NOT NULL DEFAULT "r2-report-v1",
  payload_json     json        NOT NULL,
  markdown         longtext    NULL,
  report_hash      char(64)    NOT NULL,
  limitations_json json        NULL,
  generated_by     varchar(64) NOT NULL,
  generated_at     datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (report_id),
  UNIQUE KEY uk_rr_ref_hash (report_type, ref_id, report_hash),
  KEY idx_rr_created (generated_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
```

- v1 中 `quant_experiment.status` 只写 `REGISTERED`（无 UPDATE 状态机/撤回 API）；`experiment_group_id` 第一版 = 自身 `experiment_id`，新版本继承旧 group。`spec_json` 是 definitionHash 的唯一来源（字段顺序/规范化见 §6.2）；`definition_hash` 不唯一（允许后续版本回退到某个旧定义，但相对 previous 必须不同）。
- `backtest_run_id` 可空；非空时必须与 strategy/dataset/universe 一致且 SUCCESS（§6.1）。`benchmark_json` 可空（3-09 使用），若给必须合法 INDEX 基准。
- 不含 `request_id` 的表（panel/strategy/report）以自然键（inputChecksum/definitionHash/reportHash）幂等；报告唯一键 `(report_type, ref_id, report_hash)` 保证同 ref 同内容复用。

### 2.6 迁移、回滚与幂等验证

1. `USE hakira_ledger;` + 13 个 `CREATE TABLE IF NOT EXISTS`（顺序：panel/panel_value → validation/horizon/daily → correlation → strategy → backtest/equity/trade/position → experiment → report）；无存储过程（无 ALTER）；无 seed。
2. 幂等：连续执行两次无错、无新增表；旧表结构无变化。验收：迁移前后对 3-07/旧 quant/旧业务表行数 + 关键指标 checksum 对比（§12）。
3. 迁移不建外键；ID/时间/JSON 语义由应用保证；回退不 DROP 表（停用 API/ops 即可），如需清理必须用户确认 + 备份。
4. 迁移落 dev 由 Lead 统一安排（与 3-07 phase44 的顺序：先 44 后 45）；本设计阶段只在临时 schema 验证。

---

## 三、FactorPanel 构建（Spark）

### 3.0 共用窗口守卫（FactorPanel / FactorValidation / Backtest 一致；INDUSTRY universe）

对任何以 universe 股票池回放日期窗口 `[winFrom, winTo]` 的 R2 请求（FactorPanel/FactorValidation 用其 `dateFrom..dateTo`；Backtest 用 `startDate..endDate`），在创建请求时统一执行本守卫（实现为公共 `R2IndustryWindowGuard`，三处调用同一方法、同一错误码）：

1. 前置（3-07 已定义）：universe 存在、`PUBLISHED`、`universe.as_of_date == dataset.as_of_date`；dataset `PUBLISHED` 且 quality≠FAIL。
2. `universe_kind = ALL_A_SHARE`：通过；limitations 继承 3-07 universe 清单（含 `SURVIVORSHIP_BIAS_RISK`/`UNIVERSE_FROZEN_AT_ASOF` 等；若 3-07 未带则 3-08 响应/报告补齐，不删原项）。
3. `universe_kind = INDUSTRY`：
   - 读取 universe 的 `industry_snapshot_id` 对应的 `quant_industry_snapshot`（必须存在且 `status=PUBLISHED`）；
   - **`industrySnapshot.as_of_date ≤ winFrom`**，否则 1000 `INDUSTRY_SNAPSHOT_NOT_EFFECTIVE_AT_WINDOW_START`；
   - 同 `standard_code` 下不得存在 `status=PUBLISHED` 且 `as_of_date ∈ (industrySnapshot.as_of_date, winTo]` 的快照，否则 1000 `INDUSTRY_SNAPSHOT_CHANGES_IN_WINDOW`；
   - 通过后输出 warnings（对象数组，同 3-07 形状）：`authority != LICENSED_OFFICIAL`（或 `is_official=0`）→ `{code:"INDUSTRY_SNAPSHOT_NON_OFFICIAL"}`；`DATE(captured_at) > winFrom` → `{code:"INDUSTRY_SNAPSHOT_CAPTURED_AFTER_ASOF", capturedAt: <ISO +08:00>}`（同 3-07 以 asOf=winFrom 查询的规则）；limitations 继承 universe.limitations_json（含 `INDUSTRY_SNAPSHOT_NON_OFFICIAL` 等）。
4. 其它 `universe_kind` → 1000 `UNIVERSE_KIND_NOT_SUPPORTED`。

- 执行位置：`FactorPanelService` 创建校验（§3.1，winFrom/winTo=请求 dateFrom/dateTo）；`FactorValidationService` 创建校验（§4.1，用 validation 的 dateFrom/dateTo；即使窄于 panel 范围也必须重跑同一守卫）；`BacktestRequestService`（§5.2 第 5 步，winFrom/winTo=startDate/endDate）。`FactorCorrelation` 只消费两个已通过守卫的 panel（公共日期范围是二者范围的子集），不另做守卫。
- **warnings/limitations 快照时机（v1.2 定稿，避免后续新快照改 reportHash）：** §3.0 guard 与 universe 的 `warnings`/`limitations` 只在**创建请求当日**计算一次（同事务），写入对象行的 `warnings_json`/`limitations_json` 列（Panel、Validation、Correlation、Backtest、Experiment 均有；Backtest 原已有）。后续 GET 只读该快照，**不再重算 guard**；作业只允许追加/合并本对象自己的计算 warning（INSUFFICIENT_SAMPLE、SHORT_BACKTEST_WINDOW 等），不得重算/删除行业项；之后导入的新行业快照/新 dataset/universe **不得**改变旧对象的 warnings/limitations，也不得改变同一 ref 再次生成报告的 `reportHash`。Research Report 的 payload.warnings/limitations 只从对象冻结快照取（不重新查询 universe/guard）。非官方 → `INDUSTRY_SNAPSHOT_NON_OFFICIAL`；capturedAfterAsOf → 保留 `capturedAt`。
- 负例：窗口起点早于 industrySnapshot 生效日、窗口内出现更晚 PUBLISHED 快照、universe 非 PUBLISHED/不存在、kind 未知 → 1000 且不落对象；非官方/capturedAfterAsOf warning 必须在 panel/validation/backtest/report 响应中出现（AC-10/AC-18）。

### 3.1 请求创建（quant，POST /factor-panels）

- 请求：`{datasetVersionId, universeSnapshotId, metricCodes?, dateFrom, dateTo}`（metricCodes 省略/空 → 全部 ACTIVE metric；去重；未知 → `METRIC_NOT_FOUND`）。每个 metric 独立一个面板对象/任务。
- 校验顺序：日期格式（`INVALID_DATE_FORMAT`）→ 区间 `dateFrom ≤ dateTo` 且都在 dataset 范围内且为交易日（`INVALID_DATE_RANGE` / 非交易日 `DATE_NOT_TRADING_DAY`）→ dataset 存在且 PUBLISHED 且 quality≠FAIL（`DATASET_VERSION_NOT_FOUND` / `DATASET_VERSION_NOT_PUBLISHED`）→ universe 存在、PUBLISHED、`as_of_date==dataset.as_of_date`（`UNIVERSE_SNAPSHOT_NOT_FOUND` / `UNIVERSE_ASOF_MISMATCH`）→ 共用窗口守卫 §3.0（INDUSTRY 生效日/窗口内切换；错误码见 §3.0；非官方/capturedAfterAsOf warnings 传递）→ metric 存在（`METRIC_NOT_FOUND`）→ metric version 精确存在（`METRIC_VERSION_NOT_FOUND`）→ universe codeCount>0（`EMPTY_UNIVERSE`）→ `universe codeCount ≤ quant.research.factor-panel.max-universe-size`（默认 6000；超出 `FACTOR_PANEL_TOO_LARGE`）→ 请求级全部通过后，按 metric 逐个：算 inputChecksum、查复用，必要时插入 REQUESTED（`created_by`=X-User-Name，`created_at`=now）。
- 创建时把 §3.0 guard/universe 的 `warnings`/`limitations` 快照写入 `quant_factor_panel.warnings_json`/`limitations_json`（同事务；无则 `[]`）；之后 GET 只读该快照、不再重算 guard（后续导入新行业快照不改旧 panel 的 warnings/limitations）。
- 请求级失败整体 1000 不建任何 panel；成功返回每个面板的 detail + `reused`。`POST` 不需要 requestId（checksum 幂等）；查重+插入必须持 §11.2 的 `hakira:r2:mk:fp:<...>` `GET_LOCK`（超时 1000 `CONCURRENT_CREATE_RETRY`）。
- 写审计 `QUANT_FACTOR_PANEL_REQUEST`（同事务；detail ≤500 字：dataset/universe/dates/metricCodes 数/新建/复用数量）。

### 3.2 ID、checksum 与复用

- `panel_id = FP-<yyyyMMdd(dateTo)>-<8hex>`（8hex 随机生成，例如 `IdGeneratorUtil` 的 8 位片段；同 ID 冲突时重试）。
- `input_checksum`（`FACTOR_PANEL_INPUT_V1`，SHA-256，UTF-8/LF）:

```text
FACTOR_PANEL_INPUT_V1
metricCode=<metricCode>
metricVersion=<metricVersion>
definitionHash=<definitionHash>
datasetVersionId=<datasetVersionId>
datasetChecksum=<dataset.checksum>
universeSnapshotId=<universeSnapshotId>
universeChecksum=<universe.checksum>
dateFrom=<yyyy-MM-dd>
dateTo=<yyyy-MM-dd>
engineVersion=spark-factor-v1
```

- 复用：查 `quant_factor_panel WHERE input_checksum=? AND status IN (REQUESTED,RUNNING,SUCCESS) ORDER BY created_at DESC LIMIT 1` → 存在则返回该面板（`reused=true`，不新建）；仅 FAILED 或无 → 新建 REQUESTED。**并发创建（必选）：** 检查-插入期间持 MySQL 命名锁：`GET_LOCK(hakira:r2:mk:fp:<inputChecksum 前 16 hex>, 2)`（专用连接；取得后查重/插入并提交，再释放；拿不到/超时 → 1000 `CONCURRENT_CREATE_RETRY`），保证并发同输入只产生一个 REQUESTED（其余 reused）；不得只用「先查后插」；测试覆盖。
- 同一 panel 对象失败重试（ops）不换 ID/checksum；再次 POST 同输入若仅 FAILED 存在则新建（旧 FAILED 留证）。

### 3.3 输入范围与执行（Spark `ResearchFactorPanelJob`）

- 入口：`research-ops.sh factor-panel-build --panel <panelId> [--triggered-by]` → `docker compose --profile jobs run --rm spark-job spark-submit --class com.hakira.ledger.spark.r2.ResearchFactorPanelJob --conf spark.ui.enabled=false --conf spark.sql.session.timeZone=Asia/Shanghai ... --panelId <id> --triggeredBy <who>`（风格同 3-07/B3）。
- 加载 panel；SUCCESS → 打印已成功并 exit 0（不建 attempt）；否则取锁 `hakira:r2:fp:<panelId>`（`GET_LOCK(...,0)`，独立连接全程持有；失败 exit 3 不建 attempt）；随后收口同对象旧 RUNNING attempt（FAILED `ORPHANED_ATTEMPT`）、新建 attempt（§10.2），设置 panel RUNNING/started_at。
- 复验：dataset/universe/metric_version（同 3.1）；`market_calendar` 必须覆盖 `dateFrom..dateTo` 与所需回看 → 否则 FAILED `CALENDAR_NOT_COVERED`；`dateTo ≤ dataset.as_of_date`；universe items 列表（`quant_universe_snapshot_item`，按 code 升序）。
- 读取（逐 t 与 3-07 FactorBatch 完全同窗口）：对每个交易日 t，bar 窗口 `barWinFrom(t) = max(dataset.date_from, t − 250 天)`（日历日，同 3-07 `FactorBatchService` 的 `tradeDate.minusDays(250)` 再与 dataset.date_from 取较晚者）到 t（含）；只读 `market_daily_bar` 该窗口内 STOCK 行（codes ∈ universe，按 code、trade_date 升序），不读 > t 的任何行；`quant_metric_version` 精确行（含 min_history_bars/direction/data_source/dependencies/hash，`minHistory = min_history_bars ?? FactorCalculator.MIN_HISTORY[metric]`）。
- 计算与判定（与 3-07 `FactorBatchService` + `FactorCalculator` 逐条同序）：对每个 (t, code) 依次：① t 日无 bar → MISSING `NO_BAR_ON_T`；② t 日 close null 或 ≤0 → INVALID `INVALID_CLOSE_ON_T`；③ `validBars` = 该 bar 窗口内 `close>0` 的行数（含 t；close null/≤0 不计）< `minHistory` → MISSING `INSUFFICIENT_HISTORY`；④ 以窗口内 `close>0` 的 bars 按 trade_date 升序交 `FactorFormulaPort` 计算（同 `FactorCalculator.calc`，见 §3.4）→ 结果为 null → MISSING `FORMULA_NOT_AVAILABLE`；⑤ `!Double.isFinite(v)` → INVALID `NON_FINITE_VALUE`；⑥ 否则 OK，`value = BigDecimal.valueOf(v).setScale(6, RoundingMode.HALF_UP)`。reason 五枚举只有：`INSUFFICIENT_HISTORY`、`NO_BAR_ON_T`、`INVALID_CLOSE_ON_T`、`FORMULA_NOT_AVAILABLE`、`NON_FINITE_VALUE`；MISSING/INVALID 与原因对应固定，不得新增/改写 reasonCode。
- 异常：对每个交易日的全部 OK 值（已 setScale(6)）做稳健 z（n≥5、MAD>0：`abs(0.6745×(x−median)/MAD)>8` → `EXTREME_ROBUST_Z`，只标不改值；median/MAD 用 BigDecimal、z 用 double，同 3-07 `FactorAnomalyDetector`）；`anomaly_count` 统计。
- 网格完整性：每个交易日 × 每个 universe code 必须恰有一行（缺失的 code 补 `MISSING/NO_BAR_ON_T` 或按 3-07 reason 语义；不得漏行）；`trade_day_count` = 区间内 is_open=1 天数；`row_count=universe_size×trade_day_count` 必须对平；否则 FAILED `PANEL_GRID_INVARIANT_FAILED`。

### 3.4 公式端口与 parity（硬要求）

- **唯一 parity 算法（v1.1 定稿）**：Spark 端逐字复刻 3-07 Java `FactorCalculator.calc`（与原 `QuantMetricService.calc` 相同）。**全部中间运算用 IEEE-754 double**，表达式、窗口过滤与累加顺序与 Java 一致（bars 按 trade_date 升序；只取窗口内 close>0 的 bars；`avg` 从 from 累加到 to；`VOL20` 的样本方差用 `rs.length−1` 等）。**不得改用 BigDecimal 中间计算、不得改变运算顺序或先四舍五入。** 最终只做 `BigDecimal.valueOf(doubleValue).setScale(6, RoundingMode.HALF_UP)`（与 Java `FactorBatchService` 相同；必须用 Java 的 `BigDecimal.valueOf(double)`/`Double.toString` 最短表示语义，不用 SQL `ROUND` 或 Decimal 近似；Spark 用 map/UDF 调 Java 语义）。异常检测输入为已舍入 6 位的 OK 值，`median/MAD` 用 BigDecimal（同 `FactorAnomalyDetector`）、z 用 double、阈值 8、n≥5 且 MAD>0。
- parity 对拍（AC-02）：① 固定向量 `VEC-9-60`（见下）9 指标逐项相等；② 3-07 的 79 代码 universe @2026-12-25 与 Java FactorBatch 每 metric 的 `(value,value_status,reason_code,anomaly_flags_json)` 全等；③ 短历史（`INSUFFICIENT_HISTORY`）、无 bar（`NO_BAR_ON_T`）、T close null/≤0（`INVALID_CLOSE_ON_T`）等边界；任何差异 → 修到一致或记录偏差并更新设计/评审。
- 3-07 `FACTOR_DEF_V1` 的 `definition_hash` 已固定；3-08 不重算/不改 hash；发现 3-07 定义与本设计不一致时以 3-07 为准（3-07 先评审通过）。
- 面板不写 `quant_factor_batch/value`（3-07 表），避免双引擎混用；两个产物独立、可各自校验。

**9 指标 parity 固定向量 `VEC-9-60`（实现/测试唯一基线，AC-02 必须逐项精确相等）**

- 输入：60 根日线，i=0..59（旧→新）；`close_i = round4(10 + 0.1×i + 0.2×(i mod 7))`（BigDecimal 十进制、HALF_UP 4 位；例：i=0→10.0000、i=1→10.3000、i=2→10.6000、i=57→15.9000、i=58→16.2000、i=59→16.5000）；`amount_i = 1,000,000 + 1,000×i`（2 位）；无 null/无缺失；t=最后 1 根（i=59）；`validBars=60`（≥全部 minHistory）。
- 期望值（Java `FactorCalculator.calc` → `BigDecimal.valueOf(double).setScale(6, HALF_UP)`；本向量在 v1.1 写稿时用编译后的 3-07 `FactorCalculator` 实算得到）：

| metric | expected（6 位） |
|---|---|
| TREND_STRENGTH | 0.219512 |
| ROC20 | 0.122449 |
| VOL20 | 0.514517 |
| AMT20 | 1049500.000000 |
| RSI14 | 62.068966 |
| MA20 | 15.540000 |
| MA60 | 13.530000 |
| CLOSE_MA20_DIST | 0.061776 |
| MA20_SLOPE | 0.034621 |

- 该向量覆盖全部 9 个 v1 指标（同一 60-bar 序列）；Spark 与 quant 测试都固定这 9 个期望值快照，并现场调用 3-07 `FactorCalculator.calc` 对比。原因码边界另测：无 T bar→`NO_BAR_ON_T`；T close null/≤0→`INVALID_CLOSE_ON_T`；窗口内 close>0 的 bar 数 < minHistory→`INSUFFICIENT_HISTORY`；calc 无该 metric→`FORMULA_NOT_AVAILABLE`；非有限值→`NON_FINITE_VALUE`。

### 3.5 写入、失败与状态

- 写前清尾：仅当该 panel 是重试（之前 FAILED）时，`DELETE FROM quant_factor_panel_value WHERE panel_id=?`（或上次失败已清理），避免重复值；SUCCESS 不可重跑。
- 值写入按 trade_date 分批（建议每批 2000–5000 行 JDBC batch；单事务或分批提交后置 SUCCESS）；`status` 在全部值写完、计数/checksum/异常/覆盖率回填后才置 `SUCCESS`（单事务 `UPDATE ... WHERE status=RUNNING`）。任何异常 → 回滚/清理该 panel 值、panel `FAILED` + errorCode/msg、attempt FAILED；不得留半可用值。
- 成功收尾：计算 `row_count/ok/missing/invalid/anomaly/coverage_ratio/missing_reasons_json/stats_json`、`started_at/finished_at`、`status=SUCCESS`；attempt SUCCESS（`output_snapshot_id=panelId`、metrics_json 计数/耗时）；ledger 头 SUCCESS；释放锁/连接。
- 读接口/验证/回测只接受 `status=SUCCESS` 的面板（`FACTOR_PANEL_NOT_SUCCESS` 1000/失败）；列表可列 REQUESTED/RUNNING/FAILED 供运营。
- 面板无单独 resultHash（值 + checksum 可复算）；`input_checksum` 供验证/回测引用；`POST` 同输入复用规则见 §3.2。

### 3.6 性能/容量（未验声明）

- 全市场（如 5215）× 3 日 = ~1.56 万行/面板，9 metric 约 14 万行；全市场 × 250 日 ≈ 130 万行/面板，9 metric ≈ 1170 万行——**未验**；实现后先用小窗口/1–2 metric 实测，再评估全量。
- 建议：Spark 读 JDBC（MySQL）分区并行；一次只跑一个 panel（ops 逐对象锁）；批量 INSERT；对 `quant_factor_panel_value` 的 PK 前缀 `(panel_id, trade_date)` 保证按日批量/查询有效；临时磁盘/内存/Docker 资源不额外承诺。
- 不对 3-07 的 Java FactorBatch 做任何性能替换/迁移；3-07 页面仍走它。

---

## 四、因子验证与相关性（实现级）

### 4.1 FactorValidation 请求与守卫（quant）

- 请求体：`{panelId, dateFrom?, dateTo?, horizons?, quantileCount?, minObs?, minDates?, requestId?, reproduceOf?}`。默认：`dateFrom=panel.date_from`、`dateTo=panel.date_to`、`horizons=[1,2,3,5,10,20]`、`quantileCount=5`、`minObs=20`、`minDates=20`。
- 校验：panel 存在（`FACTOR_PANEL_NOT_FOUND`）；panel SUCCESS（`FACTOR_PANEL_NOT_SUCCESS`）；`dateFrom/dateTo` 合法日期且在 panel 范围内（`INVALID_DATE_RANGE`）；`horizons` 为 1..120 的整数、去重升序后 ≤8 个（`INVALID_HORIZONS`）；`quantileCount` 2..10（`INVALID_QUANTILE_COUNT`）；`minObs` 5..5000（`INVALID_MIN_OBS`）；`minDates` 5..2000（`INVALID_MIN_DATES`）；`requestId` 1..64；`reproduceOf` 若给必须存在、SUCCESS、同 inputChecksum（见 §4.7）；并执行 §3.0 共用窗口守卫（winFrom/winTo=validation 的 dateFrom/dateTo；INDUSTRY 生效日/窗口内切换见 §3.0；warnings 合并）。
- 规范化为请求对象（horizons 排序去重、缺省填值）；`input_checksum = FACTOR_VALIDATION_INPUT_V1`：

```text
FACTOR_VALIDATION_INPUT_V1
panelId=<panelId>
panelInputChecksum=<panel.input_checksum>
metricCode=<metricCode>
metricVersion=<metricVersion>
definitionHash=<definitionHash>
dateFrom=<yyyy-MM-dd>
dateTo=<yyyy-MM-dd>
horizons=<逗号分隔，升序>
quantileCount=<q>
minObs=<n>
minDates=<n>
forwardReturnMethod=NEXT_OPEN_TO_CLOSE_V1
engineVersion=spark-validation-v1
```

- 幂等/复用（顺序与实现，v1.2 定稿）：算 `input_checksum` 后**先取自然键锁** `GET_LOCK(hakira:r2:mk:fv:<sha256(inputChecksum) 前 16 hex>, 2)`（key 不随 requestId 变化；拿不到 → 1000 `CONCURRENT_CREATE_RETRY`），**在锁内**：① `requestId` 已存在：requestHash 同 → 返回原对象（reused=true）；不同 → 1000 `REQUEST_ID_CONFLICT`。② 非 `reproduceOf`：查同 input_checksum 且 status IN (REQUESTED,RUNNING,SUCCESS) 的最早/最近对象 → 返回（reused=true）。③ `reproduceOf`：校验输入一致后新建 REQUESTED（忽略 checksum 复用），`reproduce_of` 记录原 id。④ 否则插入 REQUESTED（id/createdBy/At）；提交后释放锁。写 audit_log `QUANT_FACTOR_VALIDATION_REQUEST`。**不同 requestId、同 payload 并发 → 锁串行，后到者持锁后按 ② 命中既有对象 reused，不双 INSERT；`uk_fv_request` 仅作 requestId 唯一性兜底。**
- 返回 detail（§8.3）。`POST` 不触发 Spark；等待 ops `factor-validate --validation <id>`。

### 4.2 交易日与远期收益（Spark `ResearchFactorValidationJob`）

- 加载 validation 与 panel（SUCCESS 复验）；`dataset/universe/metric_version` 一致性复验（panel 的 dataset/universe 直接沿用，不再查 3-07 的 as_of；`datasetVersion` 只读校验 T0）。
- 交易日历：`market_calendar WHERE is_open=1 AND trade_date BETWEEN dataset.date_from AND dataset.as_of_date ORDER BY trade_date`。`signalDates` = 该列表 ∩ [validation.date_from, validation.date_to]。
- 每个 t 的 `entryDate = 交易日[t]+1`；`exitDate = 交易日[t]+h`（h 是 horizon）；若索引越界（exit 超出日历/超过 dataset.as_of_date）→ daily 行 `n=0, reason_code=NO_FORWARD_WINDOW`（entry/exit 可为 null），不计入汇总。
- 读 bar：`market_daily_bar` 在 [min(entry), max(exit)]（≤dataset.as_of_date）的 STOCK 行（codes ∈ panel universe）；或按 (code,date) 检索。同时读 panel 的 t 日值（按 `trade_date` 分批）。
- 横截面（每个 t,h）：对 panel 在 t 日 `value_status=OK AND value IS NOT NULL` 的每个 code：
  · entry bar 存在；`trade_status = NORMAL`；`open` 非空且 >0；
  · exit bar 存在；`close` 非空且 >0；
  · `r = close(exit) / open(entry) − 1`（BigDecimal/double 均可；最终按 8 位 HALF_UP 存汇总）；
  · 不满足的 code 跳过（不进入 n）。
- `n` = 通过代码数；若 `n < minObs` → `ic/rank_ic = null`、`reason_code=INSUFFICIENT_SAMPLES`（不计算）；否则计算 IC/RankIC（§4.3）；若分子/分母为 0 → null、`NO_VARIANCE`；否者 reason_code=null。
- daily 行必须写：`validation_id, signal_date, horizon_days, entry_date, exit_date, n, ic, rank_ic, reason_code, quantile_returns_json, top_return, bottom_return, long_short_return`（无值的地方 null）。
- 不使用 `close(t)` 作入场价、不用 t 当日 open；不使用窗口外 >dataset.as_of_date 的 bar；不改 3-07 panel。

### 4.3 IC / RankIC 公式与数值

- **Pearson IC**：`ic = Σ(x_i−x̄)(y_i−ȳ) / sqrt(Σ(x_i−x̄)² × Σ(y_i−ȳ)²)`；n≥minObs、分母>0；以 double 计算（与独立手算脚本一致；不使用 float）；结果为 null 时写 NULL。
- **Spearman RankIC**：对 x、y 分别赋秩（升序 1-based；相等值取平均秩：`(firstRank+lastRank)/2`），再对秩做 Pearson；等于秩相关的标准定义。
- 舍入：逐日 IC/RankIC、汇总 mean/median/std/icir 存 `decimal(18,8)`，HALF_UP 8 位；`positive_*_ratio` 存 `decimal(9,6)` HALF_UP 6 位；`n`/`n_obs`/`n_dates` 为整数。
- **不写 0 代替 null**；`ic` 为 null 的日期不计入 n_dates/n_obs；量化聚合只用非 null 日。
- **复算**：horizon 汇总必须能由 daily 行按同一公式重算（AC-04/07）；测试提供独立 Python/SQL 对照。

### 4.4 分层收益（Quantile）

- 仅使用通过 §4.2 过滤的同一横截面（同一批 code/value/fwd）；若 `n < max(minObs, quantileCount)` → 不计算分层（quantile_returns_json/top/bottom/longShort 均为 null）。
- 排序：`value` 升序，`code` 升序（确定性 tie-break）。对 i=0..n−1（排序后 **0-based** 位置）：`group = floor(i * q / n)`（0-based；Q1=group 0 … Qq=group q−1；1-based 组号即总体设计的 `floor(i×q/n)+1`）。
- `quantile_returns_json = [mean(fwd|group=0), ..., mean(fwd|group=q−1)]`（各组等权；空组不可能，因 n≥q）。`top_return = Qq`、`bottom_return = Q1`、`long_short_return = Qq − Q1`（HALF_UP 8 位存）。
- **汇总**：对每个 horizon，取有 `quantile_returns_json` 的日（`n_dates_quantile`）；`quantile_mean_returns_json[j] = mean(daily[j])`（8 位）；top/bottom/longShort 汇总为这些日对应值的均值；`n_dates_quantile=0` 时相关字段 null。
- 不做极值缩尾（与 3-07「异常只标不改值」一致）；不分方向着色——方向由 metric 的 direction 字段说明；`top−bottom` 只是 Qq−Q1。

### 4.5 horizon 汇总、样本状态与 warnings

- 对每个 horizon：`n_dates` = `ic IS NOT NULL` 的 daily 行数；`n_obs` = 这些行 `n` 之和；`mean_ic` = 均值（n_dates=0 → null）；`median_ic`；`std_ic` = 样本标准差（n_dates≥2 才非 null；分母 n_dates−1）；`icir = mean_ic/std_ic`（std>0 才非 null）；`positive_ic_ratio = count(ic>0)/n_dates`（n_dates>0）。RankIC 同。
- `sample_status`（horizon）= `ADEQUATE` if `n_dates ≥ min_dates` else `INSUFFICIENT`；`sample_status`（validation 头）= `ADEQUATE` 当且仅当所有 horizon 都 ADEQUATE，否则 `INSUFFICIENT`。
- `warnings_json`（快照）：创建时先写入 §3.0 行业/universe 的 warnings 快照（`authority != LICENSED_OFFICIAL` 的 `INDUSTRY_SNAPSHOT_NON_OFFICIAL` / `{code:INDUSTRY_SNAPSHOT_CAPTURED_AFTER_ASOF, capturedAt}`），并写 `limitations_json` 快照；作业只追加每个 INSUFFICIENT 的 horizon `{code: INSUFFICIENT_SAMPLE, horizonDays: h, message: n_dates<min_dates}`（按 code 去重、不改写/删除行业项）；如出现全部 horizon 都无可用日期 → 同 warning 即可；无 warning 时写 `[]`；不因少数样本错误而报 1000（仍 SUCCESS，样本不足要诚实）。**读/报告只读该快照，不重算 guard。**
- `reasons_json`（horizon）：对 daily 的 `reason_code` 计数 + 统计 `n<minObs` 的日为 `INSUFFICIENT_SAMPLES`（相同 code）；`NO_VARIANCE`、`NO_FORWARD_WINDOW` 等。
- 读 API 的 detail 返回 `limitations_json` 冻结快照（创建时来自 universe/guard）+ 追加 `FACTOR_VALIDATION_DESCRIPTIVE_ONLY`；不得在读取/报告生成时重新查询 universe/guard（新快照不改旧对象）。

### 4.6 FactorCorrelation（实现级）

- 请求：`{panelAId, panelBId, dateFrom?, dateTo?, minObs?, minDates?, method?, requestId?, reproduceOf?}`；默认 `method=SPEARMAN`、`minObs=20`、`minDates=20`、日期取两 panel 交集。仅支持 SPEARMAN，其它 → 1000 `UNSUPPORTED_CORRELATION_METHOD`。
- 校验：两 panel 存在且 SUCCESS；`dataset_version_id` 与 `universe_snapshot_id` 必须一致（否则 1000 `FACTOR_CORRELATION_PANEL_MISMATCH`）；日期在交集/范围内且非空；minObs/minDates 合法。两个 panel 已通过 §3.0（公共日期范围是子集，不另做守卫）；**创建时**把两 panel 的 `warnings_json`/`limitations_json` 快照去重后写入 correlation 行（之后不再重算；后续新快照不改旧 correlation/报告）。
- `input_checksum = FACTOR_CORRELATION_INPUT_V1`：panelAId/panelA.inputChecksum/panelBId/panelB.inputChecksum/dateFrom/dateTo/method/minObs/minDates/engineVersion。
- 逐交易日 t（两 panel 共同交易日范围 ∩ dataset 交易日）：`INNER JOIN` 两 panel 当日 `value_status=OK AND value IS NOT NULL` 的 code；n<minObs 跳过；否则对两者值做 Spearman（平均秩）得 corr；`daily_corr_json` 记录 `{tradeDate, n, corr}`；累计 n_dates、n_obs。
- 汇总：`mean_corr`、`std_corr`（样本，n_dates≥2）、`min_corr`、`max_corr`、`positive_ratio`（corr>0/n_dates），8/6 位；`sample_status = ADEQUATE if n_dates ≥ min_dates else INSUFFICIENT`；若 n_dates=0 → 汇总字段 null、warnings `INSUFFICIENT_SAMPLE`、仍 SUCCESS。
- 自相关（panelAId=panelBId 或同 metric+同 inputChecksum）：结果应为 1.0（有有效日时）；不需要特殊分支。

### 4.7 resultHash、复跑与状态（验证/相关性）

- `result_hash` 规范：
  · validation：`R2_VALIDATION_RESULT_V1` + `inputChecksum=<...>` + 每个 horizon 按 horizon 升序一行 `horizon|h|nDates|nObs|meanIc|medianIc|stdIc|icir|positiveRatio|meanRankIc|...|sampleStatus` + 每个 daily 按 (signal_date,horizon) 升序一行 `daily|date|h|n|ic|rankIc|reason|top|bottom|longShort` + quantile arrays canonical；SHA-256。
  · correlation：`R2_CORRELATION_RESULT_V1` + `inputChecksum` + 汇总字段 + daily_corr 行（date 升序）；SHA-256。
  · 具体拼接在实现中作为常量/测试夹具固定（§12）；同 inputChecksum 的两次成功对象必须相等。
- `reproduceOf`：仅接受已存在且 SUCCESS 的验证/相关性，其 `input_checksum` 必须等于本次规范化后的 checksum，否则 1000 `REPRODUCE_INPUT_MISMATCH`；新建对象 `reproduce_of=原 id`；原对象不变；可选择是否在原 resultHash 比较（实现可在完成时把比较结果写 warning；验收由测试比较）。
- 状态：`REQUESTED`（POST）→ `RUNNING`（ops 拿到锁并建 attempt 后）→ `SUCCESS`/`FAILED`。POST 同输入默认复用（未失败）；FAILED 重试为同对象新 attempt；不复用 FAILED。
- 失败：对象 FAILED + errorCode/msg + attempt FAILED；清理本次已写的 daily/horizon（避免半可用）；旧成功对象不可被覆盖。

---

## 五、策略版本与回测引擎（实现级）

### 5.1 StrategyVersion 规格、规范化与校验

**spec_json（definition 部分，canonical，`schemaVersion=strategy-spec-v1`）：**

```json
{
  "schemaVersion": "strategy-spec-v1",
  "strategyName": "医药 ROC20 轮动",
  "description": "demo",
  "ruleType": "SCORE",
  "logicOp": null,
  "topN": 10,
  "weighting": "EQUAL_WEIGHT",
  "executionPolicy": "NEXT_OPEN",
  "items": [
    {"metricCode": "ROC20", "metricVersion": "v1", "direction": "HIGHER", "weight": "1.0"}
  ],
  "rebalance": {"frequency": "EVERY_N_DAYS", "n": 5},
  "exitPolicy": {"stopLossPct": null, "takeProfitPct": null, "maxHoldDays": null}
}
```

- `items` 规范化：SCORE 项只保留 `metricCode,metricVersion,direction,weight`（weight 存十进制字符串；`>0`、`≤1000`、总权重>0）；TRIGGER 项只保留 `metricCode,metricVersion,operator,threshold1,threshold2`（operator ∈ {>,>=,<,<=,BETWEEN}；threshold1 必填；BETWEEN 需 threshold2 且 threshold1≤threshold2；其它项 threshold2 必须 null）；未知字段 1000 `INVALID_STRATEGY_ITEM`。`direction` 取自 `quant_metric_version.direction`，客户端不得自定。
- 校验：strategyName 1..128（trim）；description ≤500；ruleType SCORE/TRIGGER；`logicOp`：TRIGGER 必填 AND/OR（缺省 AND），SCORE 必须 null；`topN` 1..100；`weighting`：SCORE 可 EQUAL_WEIGHT/SCORE_PROPORTIONAL，TRIGGER 只可 EQUAL_WEIGHT（否则 `INVALID_WEIGHTING`）；`items` 1..20、每项 metricCode/version 精确存在于 `quant_metric_version` 且 definition hash 一致（`METRIC_VERSION_NOT_FOUND`）；`rebalance.frequency` ∈ {DAILY,EVERY_N_DAYS}；EVERY_N_DAYS 的 n 2..60 整数（DAILY 必须 null）；`exitPolicy` 各字段可选但范围：stopLossPct (0,1)、takeProfitPct (0,2)、maxHoldDays 1..250（越界 `INVALID_EXIT_POLICY`）；均为 null 等价于无退出策略；`executionPolicy` 必须 NEXT_OPEN。
- `definition_hash = SHA-256(canonical JSON of spec_json)`；`canonical JSON` 规则：UTF-8；对象键升序；无多余空白；数组保留业务顺序（items 按请求顺序；rebalance/exitPolicy 字段顺序也规范化）；数值十进制字符串（权重/阈值 `BigDecimal.stripTrailingZeros().toPlainString()`，统一规范化大小写）；null 保留。实现提供 `R2CanonicalJson.canonical(Object)` 并固定测试。
- `sourceRuleId`（可选）：可来自 `quant_rule`；若给则校验存在（`RULE_NOT_FOUND`）并记录 sourceRuleId/sourceRuleVersion（不参与 definitionHash）；不复制规则行、不改规则。
- 创建：算 hash → 查 `quant_strategy_version` by definition_hash；存在返回（reused=true）；否则 `strategyVersionId=SV-<yyyyMMdd>-<8hex>`、versionNo（previousStrategyVersionId 给定时=prev.versionNo+1，否则 1）、previousStrategyVersionId、spec_json、created_by/at；`UNIQUE(definition_hash)` 并发兜底（重复键 → 查回并 reused）。
- `previousStrategyVersionId` 给了但不存在 → 1000 `STRATEGY_VERSION_NOT_FOUND`；给了则 versionNo=prev.versionNo+1（即使 definition 与 prev 不同；同 definition 会先命中复用并返回旧对象，不再新建）。
- 审计 `QUANT_STRATEGY_CREATE`；无 PUT/PATCH/DELETE 路由（实现不应暴露）。

### 5.2 Backtest 请求校验顺序（quant）

1. 解析请求；日期格式、数值格式 → `INVALID_DATE_FORMAT`/`INVALID_NUMBER`；必填/未知顶层字段按 DTO 校验（建议 `FAIL_ON_UNKNOWN_PROPERTIES=false` 但忽略未知键会破坏 checksum 语义 → **拒绝未知顶层字段** `INVALID_BACKTEST_REQUEST`）。
2. strategy 存在（`STRATEGY_VERSION_NOT_FOUND`）、status ACTIVE；重新计算 spec 的 definition_hash 与记录相等（否则 `STRATEGY_DEFINITION_INVALID`）；读 `strategy_spec_json`。
3. dataset 存在（`DATASET_VERSION_NOT_FOUND`）、`status=PUBLISHED`（`DATASET_VERSION_NOT_PUBLISHED`）、`quality_status∈{PASS,WARN}`；universe 存在（`UNIVERSE_SNAPSHOT_NOT_FOUND`）、`universe.as_of_date==dataset.as_of_date`（`UNIVERSE_ASOF_MISMATCH`）；两者 PUBLISHED。
4. 窗口：startDate、endDate 均为 `market_calendar.is_open=1` 的交易日（`DATE_NOT_TRADING_DAY`）、在 `[dataset.date_from, dataset.as_of_date]` 内（`DATE_OUT_OF_DATASET_RANGE`）、start<end（`BACKTEST_WINDOW_TOO_SHORT`）；索引差 ≥1。
5. universe 窗口守卫（§3.0；winFrom=startDate、winTo=endDate）：`ALL_A_SHARE` 通过并继承 limitations；`INDUSTRY` 校验 `industrySnapshot.as_of_date ≤ startDate` 且同 standard 在 `(industrySnapshot.as_of_date, endDate]` 无更晚 PUBLISHED 快照（否则 1000 `INDUSTRY_SNAPSHOT_NOT_EFFECTIVE_AT_WINDOW_START` / `INDUSTRY_SNAPSHOT_CHANGES_IN_WINDOW`），追加 warnings（`INDUSTRY_SNAPSHOT_NON_OFFICIAL` / `INDUSTRY_SNAPSHOT_CAPTURED_AFTER_ASOF`）；kind 其它 → `UNIVERSE_KIND_NOT_SUPPORTED`。
6. factorPanelIds：去重必须等于输入集（重复 id → `FACTOR_PANEL_SET_MISMATCH`）；所需集合 = spec items 的 distinct `(metricCode, metricVersion, definitionHash)`（从 `quant_metric_version` 验证得到 hash；因 items 已带 version，用其 hash）。查询每个 panel：必须 SUCCESS（`FACTOR_PANEL_NOT_SUCCESS`）、dataset/universe 一致（`FACTOR_PANEL_MISMATCH`）、metric+version+hash 对应、`panel.date_from ≤ startDate` 且 `panel.date_to ≥ endDate`（`FACTOR_PANEL_RANGE_INSUFFICIENT`）；集合不等 → `FACTOR_PANEL_SET_MISMATCH`。
7. benchmark：缺省 = `{benchmarkCode: IDX-000300, methodVersion: INDEX_CLOSE_V1}`；按 benchmark_code（或 index_code 短码）查 `quant_benchmark`（存在/ACTIVE → `BENCHMARK_NOT_FOUND`）；`benchmark_type` 必须 INDEX（`UNSUPPORTED_BENCHMARK_TYPE`）；`method_version` 必须 = 参数或行上的（`BENCHMARK_METHOD_MISMATCH`）；保存 `benchmark_code/method_version/params_json={indexCode}`。
8. participationRate 默认 0.10；`0<rate≤1`，scale ≤6（`INVALID_PARTICIPATION_RATE`）。
9. feeModel 合并默认并校验：仅允许 5 个已知键；rate 范围 [0,0.01]，commissionMin [0,1000]，lotSize 必须 100（`INVALID_FEE_MODEL`）；规范化为十进制字符串（scale：rates 6 位、min 2 位）；记录（不取整隐含）。
10. executionPolicy/orderType/tif：缺省填 NEXT_OPEN/MARKET/DAY；给其它值 → `BACKTEST_EXECUTION_NOT_SUPPORTED`。
11. engineVersion：缺省 `spark-backtest-v1`，非空 ≤32；未知也接受（未来版本）。
12. initialPortfolioState：§5.3；算 initialEquity（≥0.01）。
13. `input_checksum = BACKTEST_INPUT_V1`（§5.12）。
14. `reproduceOf` 若给：存在（`REPRODUCE_OF_NOT_FOUND`）、SUCCESS（`BACKTEST_NOT_SUCCESS`）、其 input_checksum 等于本次（`REPRODUCE_INPUT_MISMATCH`）；允许新建。
15. requestId：若存在，查 `request_id` → requestHash 比对（同→返回原 detail + reused；不同→`REQUEST_ID_CONFLICT`）。
16. 非 reproduceOf：查同 input_checksum 的 REQUESTED/RUNNING/SUCCESS → 返回既有（reused=true）。
17. 通过→插入 REQUESTED（所有字段 + initial_equity + **§3.0 的 warnings/limitations 快照写入 `warnings_json`/`limitations_json`（之后不再重算）** + requestId/hash），audit `QUANT_BACKTEST_REQUEST`；返回 detail。

任何步骤失败 → 1000 + reasonCode；不落半对象（校验全部通过后才 INSERT；同事务）。步骤 15–17 的查重与 INSERT 必须在 §11.2 的 `GET_LOCK(hakira:r2:mk:bt:<key16>, 2)` 内完成，**key 始终 = `inputChecksum` 的 sha256 前 16 hex（不按 requestId 变化）**；锁内先 `requestId` 查重，再查同 `inputChecksum` 的未失败对象复用，最后才 INSERT；超时 1000 `CONCURRENT_CREATE_RETRY`。

### 5.3 initialPortfolioState 校验与初始估值

- 结构（规范化）：`{"cash":"1000000.00","positions":[{"code":"600000","qty":1000,"avgCost":"10.000000"}]}`；未知键拒绝。cash 合法十进制、≥0、≤10^15、scale ≤2（多给四舍五入？拒绝更安全：≤2 位）；positions ≤200、code 唯一、qty 正整数且 `qty % 100 == 0`、avgCost >0 且 ≤10^6（scale ≤6）。
- code 必须存在于 `quant_universe_snapshot_item(universe_snapshot_id, code)`（否则 `INITIAL_POSITION_NOT_IN_UNIVERSE`）；positions 为空允许（全现金）。
- startDate 每个持仓 code 的 `market_daily_bar.close` 必须存在且 >0（否则 `INITIAL_STATE_VALUATION_FAILED`）；`initialEquity = cash + Σ_c round(qty_c × close(start)_c, 2, HALF_UP)`（§5.9 单一聚合顺序：逐仓先 round2 再求和，不再对总和二次 round）；必须 ≥0.01（否则 `INITIAL_EQUITY_ZERO`）。
- 初始持仓视为窗口开始前的既有持仓：**T+1 已解锁**，可按信号在 D[1] 开盘卖出；`avgCost` 来自输入（用于 exitPolicy 阈值）；`entryDate` 记为 startDate（maxHoldDays 从 startDate 起算，若给了 maxHoldDays）。

### 5.4 费用模型（`RESEARCH_FEE_V1`）

- 默认：`{model:"RESEARCH_FEE_V1", commissionRate:"0.00025", commissionMin:"5.00", stampDutyRate:"0.0005", transferFeeRate:"0.00001", lotSize:100}`。可覆盖前 4 个费率/最低费；`lotSize` 必须 100（v1，否则 `INVALID_FEE_MODEL`）。
- 对 fill：`amount = round(price×filledQty, 2, HALF_UP)`；`commission = max(round(amount×commissionRate,2,HALF_UP), commissionMin)`；`stampDuty = SELL ? round(amount×stampDutyRate,2,HALF_UP) : 0`；`transferFee = round(amount×transferFeeRate,2,HALF_UP)`；`fees = commission + stampDuty + transferFee`（2 位）。
- 与 `TradeOrderService.execute` 同序同舍入（commission min 在 round 之后取 max；stamp 仅卖；transfer 双向）。
- 不模拟：最低 5 元对极小的拆分单影响、零股、ETF 免税差异（v1 universe 仅 STOCK）、其他费用（经手费/证管费不含，只按上述三项）。limitations 写入 `BACKTEST_FEES_SIMPLIFIED_V1`。

### 5.5 引擎主循环（确定性、伪代码）

```text
输入：dataset, universe(items), panels(按 metric), strategy(spec), start, end, initialState, fee, rate, benchmark
D = market_calendar.is_open=1 in [start, end] 的交易日（升序）；令 K = 索引(end) − 索引(start)，K≥1、D 共 K+1 行、索引 0..K
state = {cash, positions{code→{qty, avgCost, entryDate}}, lastPrice{code→(price,date)}, peak=max(initialEquity,?) }
equity_0 = initialEquity（§5.9 单一聚合 = cash + Σ round2(qty×close(D[0]))；校验等于请求记录值）
benchIndex_0 = 1; benchmark raw = close_index(D[0]); write row for D[0]（dailyReturn=null, drawdown=0, ...）
pending = []  // 由上一个交易日的信号产生
for i = 0..K:
    if i > 0: execute(pending, D[i])  // 见 §5.8；先卖后买；写 trade 行；更新 cash/positions/lastPrice
    更新 lastPrice（若有 bar 且 close>0 → close/priceDate=D[i]）；equity_i = cash + positionValue_i（§5.9 单一聚合）
    if i < K:
        exits = evaluateExit(D[i])  // 仅在 D[i] 有 bar 的持仓上（priceDate==D[i]）；§5.7
        if isRebalanceDay(i): target = selectSignal(D[i], exclude=exits) else target = current positions − exits
        pending = buildOrders(D[i], target, exits, equity_i)  // 目标数量、权重、next open 执行；§5.7
    write equity daily row（在 execute 后、估值后）；peak/drawdown；benchmark row；positions rows
end
metrics = computeMetrics(equityRows, trades, benchmark, K); resultHash = ...
```

- `D` 必须与 request 的 start/end 一致（交易日、min 2 天）；`initialEquity` 复核与记录相等（否则 FAILED `INITIAL_EQUITY_MISMATCH`）。
- `isRebalanceDay(i)`：DAILY → true；EVERY_N_DAYS n → `i % n == 0`（锚定窗口 start，索引 0 必调仓；最后一个交易日 i=K 不产生新信号/新委托）。
- `pending` 只保存 `{signalDate D[i], executionDate D[i+1], code, side, qty, rankNo?, targetWeight?, triggerCode?}`；在 D[i+1] 开盘按 §5.8 执行并写 trade 行。
- 所有比较用 BigDecimal；score/percentile 用 double（与旧实现一致）后按 2 位 HALF_UP；排序显式：`(score DESC, code ASC)` / `(value ASC, code ASC)` / trade `(side SELL first, code ASC)`、`(rankNo ASC, code ASC)`。

### 5.6 信号评估（SCORE / TRIGGER）

- 输入：D[i] 当日的 panel 值（每个 item 的 (metricCode,version,hash) 对应一个 panel；读 `quant_factor_panel_value` 当日 OK 值）；universe items 作为评估全集；`counts` 为 `universe_size`。
- **SCORE**（与 `QuantRuleService.run` 一致，确定性 tie-break）：
  1. 对每个 item，收集全 universe 的非 null 值（`OK`）排序成 `sorted[m]`；若某 code 该 metric 缺失/非 OK → 视为 null。
  2. 对 code，item：`v` 非空 → `p = (less + 0.5*eq)/n`（less/eq 为在 sorted 中 <v / =v 的个数）；`direction` → HIGHER: p；LOWER: 1−p；NEUTRAL: max(0, 1−|v−50|/50)；`v` 空 → p=0。
  3. `sw += weight * p`，按 items 顺序（double）；`score_d = 100.0 * sw / totalWeight`；`score = BigDecimal.valueOf(score_d).setScale(2, HALF_UP)`。
  4. 排序 `score DESC, code ASC`；取前 `topN` 位为选中（`rankNo=1..`，未选中 rank 可记或 null；只有选中进入目标）。
  5. 权重：EQUAL_WEIGHT → `1/k`（scale 8 HALF_UP；不调整余数、余额留现金）；SCORE_PROPORTIONAL → `score_i / Σscore`（scale 8 HALF_UP）；Σscore≤0 → 目标为空 + warning `WEIGHTING_SUM_ZERO`。
- **TRIGGER**：对每个 code，按 items 的 `operator` 对 `v` 判真（缺失→false；`BETWEEN` 闭区间）；`logicOp=AND` 全真、`OR` 任一真；命中 codes 按 code 升序；若命中数 > topN → 取前 topN（code 升序，warning `TRIGGER_TOP_N_TRUNCATED` 记一次）；权重 EQUAL_WEIGHT（1/k）。
- 目标：`selected` 去掉 `exits`（exit flag 的 code 当日不进入目标；exit 含 STOP_LOSS/TAKE_PROFIT/MAX_HOLD）；若全部被剔除 → 目标为空（清仓）。
- `topN` 是对 SCORE/TRIGGER 的最终持有上限（≤100）；k = 实际选中数。

### 5.7 退出规则、目标数量与委托生成（在 D[i] close）

1. **退出判定**（只对持仓且 `priceDate == D[i]` 的 code；停牌/无 bar 日不判）：`r = valuationPrice / avgCost − 1`；按顺序：`stopLossPct` 且 `r ≤ −stopLossPct` → `STOP_LOSS`；`takeProfitPct` 且 `r ≥ takeProfitPct` → `TAKE_PROFIT`；`maxHoldDays` 且 `tradingDayIndex(D[i]) − tradingDayIndex(entryDate) ≥ maxHoldDays` → `MAX_HOLD`。多条命中取先者；`exits[code]=triggerCode`。
2. **目标权重**：isRebalanceDay → §5.6 的 selected（去 exits）；否则 `target = current holdings`（不含 exits 的为原数量）——不新买。
3. **目标数量**：isRebalanceDay 时，对 target 每个 code（有有效 close：`market_daily_bar(code,D[i])` 存在且 close>0）：`targetAmount = equity_i × weight`；`targetQty = floor(targetAmount / (close × lot)) × lot`（lot=100；向下取整；整数，BigDecimal）；无有效 close 的 code → 不生成新委托且若有持仓则保持不动（目标里忽略；warning 不计）。非调仓日目标数量=当前持仓（exits 为 0）。
4. **生成委托（D[i+1] open）**：
   · 对每个持仓 code：若 `exits` 含 → SELL 全部 qty（`triggerCode=exits`）；否则若 isRebalanceDay 且目标数量<持仓 → SELL `持仓−目标`；若目标数量>持仓 → BUY 差额；非调仓日除 exit 外不动。
   · 对每个 target 中未持有、isRebalanceDay 且目标数量>0 → BUY 目标数量；若目标数量=0 但有正权重 → 记 `SKIPPED/BELOW_LOT`（requested=0；见 §5.8，按设计写入）。
   · 每个委托带：signalDate=D[i]、executionDate=D[i+1]、targetWeight（该 code 的权重，SELL 无则 null）、rankNo（BUY 的选中排名）、triggerCode。同一 (signalDate, code, side) 唯一（由上述规则保证）。
   · **唯一键生成规则（必须验收）：** 同一 signalDate、同一 code、同一 side 只能生成一条委托（exit 与 rebalance 意图先合并为单一目标再算差额；退出 code 当日已从目标剔除，故不会同日同 code 既有 BUY 又有 SELL）；`(backtest_id, signal_date, code, side)` 重复是逻辑错误 → FAILED `TRADE_KEY_DUPLICATE`，不得静默 upsert。验收断言：`COUNT(*) = COUNT(DISTINCT signal_date, code, side)`（该 backtest）且 phase45 DDL 的 `uk_bt_trade` 存在。
   · `requestedQty` 必须是 100 的倍数（持仓与 targetQty 均为 100 倍数）。
5. **不再同日买入 exit code**：exits 在选中目标时已移除，所以不会出现同日卖又买。
6. **停牌持仓**：无 bar→用上次 close 估值，不判 exit；若在 target 中则忽略（保留现有数量，不生成买卖）；若被调出 target（有 bar 的日子才会有信号）→ 正常 SELL（下一日能否成交看 execution 日）。

### 5.8 D[i] 开盘执行（与 Java execute 同口径）

- 对 `pending` 中 order 逐条处理（`pending` 仅包含 executionDate=D[i] 的）：**先 SELL 后 BUY**；SELL 按 code 升序；BUY 按 `rankNo ASC, code ASC`。
- 每条 order 依次：
  1. `bar = market_daily_bar(code, D[i])`；若不存在 → `EXPIRED`，`reason_code=NO_BAR`，不成交；
  2. `bar.trade_status != NORMAL` → `EXPIRED`，`reason_code=NON_NORMAL_TRADE_STATUS`；
  3. `bar.open == null || open ≤ 0` → `EXPIRED`，`reason_code=INVALID_OPEN`；
  4. `volume = bar.volume ?? 0`；`cap = floor(volume × participationRate / 100) × 100`；cap ≤0 → `EXPIRED`，`reason_code=VOLUME_CAP_ZERO`；
  5. SELL：`fill = min(requested, cap, heldQty)`（heldQty不足→fill=min(requested,cap,heldQty)；若 held<requested 记 `AVAILABLE_QTY_SHORT`；正常不应出现）；BUY：`fill = min(requested, cap)`。
  6. 若 BUY：`amount = round(open×fill,2)`；按 §5.4 算 fees；若 `cash < amount + fees` → 整笔 `REJECTED`，`reason_code=INSUFFICIENT_CASH`（不部分成交、无状态变更）；
  7. 成交：`price=open`、`amount`、`commission/stampDuty/transferFee/fees`；SELL：`cash += amount − fees`，`position.qty −= fill`（为0删除、`entryDate` 清空）；BUY：`cash −= amount + fees`，若原空则 `entryDate=D[i]`；`avgCost = round((旧qty×旧avgCost + amount + fees)/新qty,6,HALF_UP)`；`position.qty += fill`。
  8. 状态：`fill == requested` → `FILLED`；`0<fill<requested` → `PARTIALLY_FILLED`，`expired_qty=requested−fill`，`reason_code = (fill<cap ? ... : PARTICIPATION_CAP)` 默认 `PARTICIPATION_CAP`；`fill==0`（非 rejected/skipped）→ 无（上述分支已覆盖）。
  9. 写 `quant_backtest_trade`：`trade_seq` 从 1 递增（按执行处理顺序）；`signal_date, execution_date, code, side, requested_qty, filled_qty, expired_qty, price(open 或 null), amount, commission, stamp_duty, transfer_fee, status, reason_code, trigger_code, rank_no, target_weight, detail_json={capQty?, volume?, ...}`。`SKIPPED/BELOW_LOT`（requested=0）也要写行（status=SKIPPED, reason_code=BELOW_LOT, price/amount null，trigger_code=REBALANCE）。
- 未成交/部分成交剩余**当日末作废**（`expired_qty`），不允许顺延补吃；下一日按新信号重新生成委托。与 Java NEXT_OPEN「当日未成完→EXPIRED」对应：本表 `EXPIRED` 表示 0 成交的过期；`PARTIALLY_FILLED` + expiredQty 表示部分成交后的剩余过期。
- **T+1**：因为委托只在 `D[i]` close 生成、`D[i+1]` open 执行，D[i+1] 开盘买入的股票最早只能由 `D[i+1]` close 的信号（`STOP_LOSS` 等）在 `D[i+2]` open 卖出 → 不存在同日买入又卖出。`initialPortfolioState` 持仓视为已解锁。
- **现金不足**：先卖后买使卖出回款可用于同一开盘的买入（与 Java execute 依次 book 的现金语义一致）；买单按 rank/code 顺序消耗现金，靠后的可能 REJECTED。cash 绝不为负（断言）。
- **买入平均成本**：含买入费用；卖出不减 avgCost；清仓清 entryDate/avgCost，重开重置。

### 5.9 逐日估值、权益与持仓（在 D[i] close）

- 价格更新：`bar=market_daily_bar(code,D[i])` 存在且 close>0 → `lastPrice=close, priceDate=D[i]`；否则沿用之前（若从未有价：用初始 start 的 close；若持仓无任何价则不应出现）。
- **单一聚合顺序（v1.1 定稿，全站一致；禁止其它顺序）：** ① 逐仓 `marketValue_c = round(qty_c × valuationPrice_c, 2, HALF_UP)`（按 code 升序累加，BigDecimal 2 位）；② `positionValue_i = Σ_c marketValue_c`（2 位，不再舍入）；③ `equity_i = cash_i + positionValue_i`（cash_i 已是 2 位，不再二次舍入）。**不得**先 `round(cash + Σ qty×price, 2)`，也**不得**用 `positionValue = equity − cash` 反推。`initialEquity` 用同一顺序（§5.3）：`cash_0 + Σ_c round(qty_c × close(D[0])_c, 2)`，且 `equity_0 == initialEquity`。
- `dailyReturn_i = (i==0 ? null : round(equity_i/equity_{i−1} −1, 10))`；`equityIndex_i = round(equity_i/initialEquity, 10)`；`peak_i = max(peak_{i−1}, equity_i)`（peak 初值 initialEquity）；`drawdown_i = round((peak_i − equity_i)/peak_i, 10)`（≥0）。
- `holdingsCount_i = 持仓数（qty>0）`；`buy_amount_i/sell_amount_i/fees_i` = 当日 D[i] 实际成交的 BUY 金额 / SELL 金额 / 三项费用之和（无成交 0）。
- 写 equity 行（含 benchmark 字段，§5.10）；写 position 行：每个 qty>0 的 code：`qty, avgCost, entryDate, valuationPrice=lastPrice, priceDate, marketValue=marketValue_c`（即计入 positionValue 的逐仓值），`weight=round(marketValue_c/equity_i,8)`（equity_i>0；否则 null；weight 仅展示，不参与求和）。
- **不变量（精确、无容差自检）**：`equity_i == cash_i + positionValue_i`；`positionValue_i == Σ position.marketValue`（同 code 顺序、同 2 位舍入）；`equity_0 == initialEquity`；cash ≥ 0；qty 为 100 倍数；`equity_i`/`positionValue_i` 均为 2 位。违反 → FAILED `BACKTEST_ACCOUNTING_INVARIANT_FAILED`（回滚不留半结果）。

### 5.10 基准（INDEX_CLOSE_V1）

- 由 benchmark_code 找 `quant_benchmark.index_code`（如 000300）；读 `market_index_bar` 该 index_code 在 dataset 范围内（`≤ dataset.as_of_date`）的 close。
- 定义 prev(t) = dataset 范围内 < t 的最近一个有 close 的交易日（3-07 口径）；`benchmarkDailyReturn_t = close_t/close_prev − 1`；若 D[i]（i≥1）缺 close 或缺 prev → 整次 FAILED `BENCHMARK_DATA_INCOMPLETE`。
- D[0]：`benchmark_value=close(D[0])`、`benchmark_index=1`、`benchmark_daily_return=null`；D[i]（i≥1）：`benchmark_index_i = benchmark_index_{i−1}×(1+benchmarkDailyReturn_i)`（10 位）、`benchmark_value=close(D[i])`、`benchmark_daily_return=...`。
- 基准只用于对照；不参与信号。

### 5.11 绩效指标（`r2-backtest-metrics-v1`）

令 `K = 交易日索引(end) − 交易日索引(start) = D 行数 − 1`（≥1；D[0..K] 共 K+1 行，`E_0=initialEquity`），`E_0..E_K` 为 equity 行，`B_0=1..B_K` 为 benchmark_index：

| 指标 | 公式 / 舍入 |
|---|---|
| initialEquity / finalEquity | E_0 / E_K（2 位） |
| totalReturn | `E_K/E_0 − 1`（10 位 HALF_UP） |
| annualizedReturn | `(E_K/E_0)^(250/K) − 1`（K 为收益区间数；10 位；250 为 annualizationDays，记录） |
| annualizedVolatility | dailyReturn(1..K) 的样本标准差 × √250；K<2 → null（10 位） |
| maxDrawdown | `max_{i=0..K} (1 − E_i / max_{j≤i} E_j)`（10 位，正幅；记录 maxDrawdownStartDate=峰日、maxDrawdownEndDate=谷日；无回撤 0） |
| benchmarkTotalReturn | `B_K − 1`（10 位） |
| excessTotalReturn | totalReturn − benchmarkTotalReturn（10 位） |
| averageEquity | mean(E_0..E_K)（K+1 个点，6 位） |
| turnoverRatio | `(Σ buy_amount + Σ sell_amount) / (2 × averageEquity)`（单边换手，10 位） |
| totalFees / totalCommission / totalStampDuty / totalTransferFee | 各 trade 费用合计（2 位） |
| feeRatio | totalFees / averageEquity（10 位） |
| buyAmount / sellAmount | 成交金额合计（2 位） |
| filledOrderCount / partialOrderCount / expiredOrderCount / rejectedOrderCount / skippedOrderCount | 按 trade.status 计数（SKIPPED 含 BELOW_LOT） |
| holdingsCountEnd / cashEnd | 最后持仓数 / 最后现金（2 位） |
| annualizationDays | 250（常量，记录在 metrics） |
| metricsVersion | `r2-backtest-metrics-v1` |

- 以 double pow/sqrt 计算并 HALF_UP 舍入（与手算脚本容差 ≤1e-6）；全部字段（包括 null）都写入 metrics_json；不省略 null 键。
- 不在 3-08 输出 `winRate`/`profitFactor`（属 3-09 评估口径）；回测不声称「有效」。

### 5.12 checksum、resultHash、warnings/limitations 与状态

**BACKTEST_INPUT_V1**（SHA-256；行按下列顺序，同值不省略）：

```text
BACKTEST_INPUT_V1
strategyVersionId=<...>
strategyDefinitionHash=<...>
datasetVersionId=<...>
datasetChecksum=<...>
universeSnapshotId=<...>
universeChecksum=<...>
panel|<panelId>|<panel.input_checksum>   （按 panelId 升序，全部 factorPanelIds）
startDate=<yyyy-MM-dd>
endDate=<yyyy-MM-dd>
benchmarkCode=<...>
benchmarkMethodVersion=<...>
benchmarkParams=<canonical JSON>
initialPortfolioState=<canonical JSON>
participationRate=<normalized decimal>
feeModel=<canonical JSON>
executionPolicy=NEXT_OPEN
orderType=MARKET
tif=DAY
engineVersion=<...>
```

- `canonical JSON`：UTF-8；对象键字典序；无空白；数值以规范十进制字符串（`BigDecimal.stripTrailingZeros().toPlainString()`，禁止科学计数）；数组顺序保留（items 为 spec 顺序；panel 行按 id 升序）；字符串 JSON 转义；`null` 保留。`R2CanonicalJson` 与测试夹具固定。
- `resultHash = SHA-256(R2_BACKTEST_RESULT_V1 文本)`：`R2_BACKTEST_RESULT_V1` + `inputChecksum=` + `metrics=<canonical JSON>` + 每个 equity 行（tradeDate 升序）`equity|date|equity|equityIndex|cash|positionValue|benchmarkValue|benchmarkIndex|benchmarkDailyReturn` + 每个 trade 行（signalDate,code,side 升序）`trade|signalDate|code|side|status|requestedQty|filledQty|expiredQty|price|amount|commission|stampDuty|transferFee|reasonCode`；SHA-256（64 hex）。同 inputChecksum 的两次成功必须相等。
- `limitations_json`（string[]）：继承 universe.limitations_json（3-07）+ 追加 `BACKTEST_CORPORATE_ACTIONS_NOT_MODELED`、`BACKTEST_DIVIDENDS_IGNORED`、`BACKTEST_SLIPPAGE_NOT_MODELED`、`BACKTEST_INTRADAY_NOT_MODELED`、`BACKTEST_NO_ACCOUNTING_CHAIN`；如 universe 为 ALL_A_SHARE 且缺 `SURVIVORSHIP_BIAS_RISK`/`UNIVERSE_FROZEN_AT_ASOF` → 补；不删 any。
- `warnings_json`（对象数组）：industry snapshot 的 `INDUSTRY_SNAPSHOT_NON_OFFICIAL`/`INDUSTRY_SNAPSHOT_CAPTURED_AFTER_ASOF` 若适用；`WEIGHTING_SUM_ZERO`（若发生）；`TRIGGER_TOP_N_TRUNCATED`（若发生）；完成时若 K<60 加 `SHORT_BACKTEST_WINDOW`，若 filledOrderCount<20 加 `FEW_TRADES`（仅提示，不改结论）。
- 状态：REQUESTED→RUNNING→SUCCESS/FAILED；作业开始清掉该 backtest 旧（FAILED 时的）equity/trade/position 行再写（同对象重试）；成功后才置 SUCCESS；失败清理半写结果、置 FAILED/error；旧 SUCCESS 不可重跑。
- 请求阶段校验失败不落行；作业阶段发现输入不一致（如 initialEquity 不符、panel 不可用）→ FAILED 对应 errorCode，不留半结果。

### 5.13 作业实现要点（Spark `ResearchBacktestJob`）

- 入口：`research-ops.sh backtest --backtest <backtestId>`；加载 run；SUCCESS→exit 0；锁 `hakira:r2:bt:<backtestId>`（失败 exit 3）；收口旧 RUNNING attempt；新 attempt；置 RUNNING。
- 复验所有输入并重算 `inputChecksum`（与库内一致，否则 `INPUT_CHECKSUM_MISMATCH`）；`initialEquity` 复算（否则 `INITIAL_EQUITY_MISMATCH`）；重建交易日/ benchmark/panel 映射；执行 §5.5–§5.11；分批写 equity/trade/position（每批 500–2000 行）；最后 `UPDATE quant_backtest_run SET status=SUCCESS, metrics_json, result_hash, warnings_json, limitations_json, finished_at ... WHERE status=RUNNING`。
- 全部用 `BigDecimal`/`Math` 固定顺序；不使用并行集合的相遇顺序（或统一 key 排序后再聚合）避免非确定性；目标/交易序列确定。
- 失败：rollback/清理已写 equity/trade/position；置 FAILED/error_code/msg；attempt FAILED。
- 读 API 的 `positions` 可按 tradeDate 取（默认 endDate）；`trades` 过滤 status/code/date，按 (signal_date, code, side) 排序或 trade_seq 升序（真实分页）。

---

## 六、实验预登记（实现级）

### 6.1 请求字段与校验

- `POST /quant/research/experiments` 请求体：

```json
{
  "title": "ROC20 选股前瞻验证 v1",
  "hypothesis": "ROC20 前 20% 的股票在下一个月经费用后跑赢沪深300",
  "falsificationCondition": "若累计 30 个决策周期的净超额收益均值 ≤ 0 或回撤超过 20% 则不支持当前假设",
  "windowStartDate": "2027-01-05",
  "windowEndDate": "2027-06-30",
  "datasetVersionId": "DSV-20261225-0001",
  "universeSnapshotId": "US-20261225-aaaaaaaaaaaa",
  "strategyVersionId": "SV-20261227-bbbbbbbb",
  "backtestRunId": "BT-20261227-cccccccc",
  "benchmark": {"benchmarkCode": "IDX-000300", "methodVersion": "INDEX_CLOSE_V1"},
  "primaryMetric": "EXCESS_RETURN",
  "successCriteria": {"operator": ">=", "threshold": 0},
  "minSamples": 30,
  "sampleUnit": "DECISION_CYCLE",
  "exclusionRules": {"excludeBackfill": true, "excludeCancelled": true, "excludeManualOverride": false},
  "stoppingRules": {"stopAfterDate": null, "stopIfDrawdownExceeds": 0.2, "stopIfLossStreak": null},
  "autoConfirmAllowed": false,
  "requestId": "fe7-exp-20261227-0001"
}
```

- 校验：
  · title 非空 ≤200；hypothesis 非空 ≤2000（建议 ≥10 字）；falsificationCondition 非空 ≤2000。
  · windowStartDate/windowEndDate 合法日期且 start≤end（`INVALID_DATE_RANGE`）；不强制在 calendar 覆盖内（未来窗口）。
  · datasetVersionId：存在、PUBLISHED、quality≠FAIL；universeSnapshotId：存在、PUBLISHED、`as_of_date==dataset.as_of_date`；strategyVersionId：存在、status ACTIVE（`EXPERIMENT_REF_INVALID` 对应 reason 见 §8.4）。
  · backtestRunId 若非空：存在、SUCCESS、其 strategy_version_id/dataset_version_id/universe_snapshot_id 与本次一致，窗口在 run 的 start/end 内可选校验（不强制）；否则相应 1000。
  · benchmark 若非空：规范化 & 校验为 ACTIVE INDEX（与 §5.2 第 7 步同；不写 `benchmark_json=null` 也要可查）。
  · primaryMetric ∈ {NET_RETURN, EXCESS_RETURN, MAX_DRAWDOWN, WIN_RATE, PROFIT_FACTOR}，否则 `UNSUPPORTED_PRIMARY_METRIC`。
  · successCriteria：对象仅 operator/threshold 两键；operator ∈ {>=,>,<=,<}（`INVALID_SUCCESS_CRITERIA`）；threshold 为有限数值（-1e9..1e9），规范化为十进制字符串。
  · minSamples：整数 20..10000；<20 → `MIN_SAMPLES_BELOW_FLOOR`；<30 接受但返回 warning `MIN_SAMPLES_BELOW_RECOMMENDED`（不存 spec；detail 可带）。
  · sampleUnit 必须 `DECISION_CYCLE`（`UNSUPPORTED_SAMPLE_UNIT`）。
  · exclusionRules：对象三键可选布尔 `excludeBackfill`(默认 true)、`excludeCancelled`(默认 true)、`excludeManualOverride`(默认 false)；未知键/非布尔 → `UNSUPPORTED_EXCLUSION_RULE:<key>`。
  · stoppingRules：对象，键仅 `stopAfterDate`（null 或合法日期且 `windowStartDate ≤ date ≤ windowEndDate`）、`stopIfDrawdownExceeds`（null 或 (0,1)）、`stopIfLossStreak`（null 或整数 1..100）；未知键 → `UNSUPPORTED_STOPPING_RULE:<key>`；类型错 `INVALID_STOPPING_RULE`。
  · autoConfirmAllowed：布尔，缺省 false（只存，不在 3-08 执行）。
  · requestId：可选 1..64。

### 6.2 规范化 spec、definitionHash 与不可变登记

- `spec_json` = 下面字段的规范化对象（其余列冗余/索引；`definitionHash` 只由 spec 计算）：`schemaVersion=r2-experiment-v1`、`title`、`hypothesis`、`falsificationCondition`、`primaryMetric`、`successCriteria{operator,threshold}`、`minSamples`、`sampleUnit`、`window{startDate,endDate}`、`datasetVersionId`、`universeSnapshotId`、`strategyVersionId`、`backtestRunId`、`benchmark`（规范化或 null）、`exclusionRules`（三键规范化缺省值）、`stoppingRules`（四值规范化，null 保留）、`autoConfirmAllowed`。
- `definition_hash = SHA-256(R2CanonicalJson.canonical(spec_json))`（规范化规则见 §5.1）。
- 创建流程：校验 → 规范 spec/算 hash → **取 §11.2 mk(ex) 锁（key 始终为 `definitionHash` 的 sha256 前 16 hex；不按 requestId 变；超时 1000 `CONCURRENT_CREATE_RETRY`）** →（锁内）`requestId` 查重（存在：hash 同→原对象+reused；否则 `REQUEST_ID_CONFLICT`）→ 同 definition_hash 的 REGISTERED 已存在→返回已有（reused=true，不新建）→ 否则 `experimentId=EXP-<yyyyMMdd>-<8hex>`、`experimentGroupId=experimentId`、`versionNo=1`、`previousExperimentId=null`、`status=REGISTERED`、`registeredAt=now`、`registeredBy=operator`；同时写 `warnings_json`/`limitations_json` 快照：若给 `backtestRunId` → 原样取其冻结 warnings/limitations；**未给 `backtestRunId` 时** → limitations=`universe.limitations_json`，warnings 按 §3.0 同 warning 公式以 winFrom=windowStartDate 计算：INDUSTRY 快照非官方 → `INDUSTRY_SNAPSHOT_NON_OFFICIAL`，且 **`DATE(industrySnapshot.captured_at) > windowStartDate` → 拷贝 `{code:"INDUSTRY_SNAPSHOT_CAPTURED_AFTER_ASOF", capturedAt}`（明确：包含 capturedAfterAsOf）**（ALL_A_SHARE 无行业 warning）；Experiment 登记不执行 §3.0 的 1000 拒绝式窗口守卫、仅生成同样的 warning 快照；之后不因新快照重算→ INSERT → audit `QUANT_EXPERIMENT_REGISTER`（提交后释放锁）。**不同 requestId、同 definitionHash 并发 → 同一把自然键锁串行，后到者持锁后命中既有对象返回 reused=true；`uk_exp_request` 只作 requestId 唯一性兜底。**
- **不可变**：无 UPDATE/DELETE 路由；应用层也不提供修改/撤回；`definitionHash/registeredAt/registeredBy` 永不改。数据库无触发器（应用约束）；可按实现加只读测试防回归。

### 6.3 新版本（new-version）与决策关联守卫

- `POST /quant/research/experiments/{experimentId}/new-version`：body 同创建（除 id/group/version/previous）。
  · **并发策略（v1.2 定稿）：锁 group。** 取 `GET_LOCK(hakira:r2:mk:exg:<sha256(experimentGroupId) 前 16 hex>, 2)`（group=old.experimentGroupId；不按 requestId 变；超时 1000 `CONCURRENT_CREATE_RETRY`）。锁内：读 old → 同校验 → 规范 spec/算 hash → 若**本 group 内任何现有 version** 的 definitionHash == newHash → 1000 `IDENTICAL_EXPERIMENT_DEFINITION` → `versionNo = MAX(version_no in group) + 1`（old 为最新时即 old.versionNo+1）；`previousExperimentId=old.experimentId`；`experimentGroupId=old.experimentGroupId`；`requestId` 查重（同 §6.2）→ INSERT → audit `QUANT_EXPERIMENT_NEW_VERSION`（detail 含旧→新 id）→ 提交后释放。`uk_exp_group_version` 为最终兜底：若仍重复键（锁失效等）→ 重读 MAX 重试一次，仍失败 → 1000 `EXPERIMENT_VERSION_CONFLICT`（可重试）。两个并发 new-version（同 old、不同 requestId）被 group 锁串行，分别得到连续唯一 versionNo；同一 newHash 已在该 group → 后到 1000 `IDENTICAL_EXPERIMENT_DEFINITION`。
  · `experimentId` 新生成；`status=REGISTERED`；`registeredAt/registeredBy` 新写；`warnings_json`/`limitations_json` 同 §6.2 规则生成快照；旧对象/其他版本不动。
- **ExperimentGuard**（quant `research.service.ExperimentGuard`，被 `QuantDecisionService.create` 与 `createManual` 在落库前调用）：`check(experimentId, decisionDate)`：空/blank → 直接通过；非空 → 查 `quant_experiment`：不存在 → `EXPERIMENT_NOT_FOUND`；`status≠REGISTERED` → `EXPERIMENT_NOT_REGISTERED`；`decisionDate < DATE(registered_at)` → `EXPERIMENT_NOT_YET_REGISTERED`。仅新建决策校验，不回改旧行。
- 旧数据：3-08 之前存在任意 `experiment_id` 的决策（可空/未知）不改；现接口返回原值，3-08 的 `GET /experiments` 不会列出未知 id；关联读取只按 `experiment_id` 精确匹配（不解析字符串）。
- 既有测试：`QuantDecisionServiceA2Test` / `QuantDecisionService*` 若创建带 experimentId 的决策，需准备 `quant_experiment` REGISTERED 夹具并满足 `decision_date ≥ DATE(registered_at)`（或该用例改为不带）。

### 6.4 读取与样本关联（只读，不做评估）

- `GET /experiments/{id}`：detail 含 §8.3 字段 + `spec`（原始 spec_json）+ `warnings`（如 MIN_SAMPLES_BELOW_RECOMMENDED）+ `linkedDecisionCount`。
- `GET /experiments/{id}/decisions?limit=&offset=`：`quant_decision WHERE experiment_id=? ORDER BY decision_date DESC, decision_id DESC`，返回 `{items:[{decisionId,decisionDate,source,ruleId,runId,status,totalBudget,createdAt}], total, limit, offset}`；不计算收益/不评估。
- 3-09 使用约定（§7.2 总体）：`decision_date ∈ [windowStartDate, windowEndDate]` 且 `decision_date ≥ DATE(registered_at)`；3-08 不生成样本进度结论。

---

## 七、Research Report（实现级）

### 7.1 生成与类型

- `POST /quant/research/reports {reportType, refId}`；`reportType ∈ {FACTOR_VALIDATION, FACTOR_CORRELATION, BACKTEST, EXPERIMENT_REGISTRATION}`；ref 终态校验：validation/correlation/backtest 必须 SUCCESS，experiment 必须 REGISTERED；否则 1000 `REPORT_REF_NOT_READY`（不存在 → `REPORT_REF_NOT_FOUND`）。写 audit `QUANT_REPORT_CREATE`。
- 生成 payload（`schemaVersion=r2-report-v1`）与 markdown；算 `reportHash = SHA-256(canonical payload)`；若 `(reportType, refId, reportHash)` 已存在 → 返回已有（reused=true，不新建）；否则 `reportId=RPT-<yyyyMMdd>-<8hex>` 插入。

### 7.2 payload 结构（必含键）

```json
{
  "schemaVersion": "r2-report-v1",
  "reportType": "BACKTEST",
  "refId": "BT-20261227-cccccccc",
  "title": "回测研究报告 · SV-20261227-bbbbbbbb · DSV-20261225-0001",
  "dataAsOf": "2026-12-25",
  "summary": ["窗口 2025-01-02～2025-12-25；...（事实性摘要）"],
  "sections": [
    {"key": "QUESTION", "title": "问题与假设", "items": [{"label": "策略", "value": "..."}]},
    {"key": "DATA", "title": "数据与口径", "items": [{"label": "datasetVersionId", "value": "DSV-..."}, {"label": "universeSnapshotId", "value": "US-..."}]},
    {"key": "METHOD", "title": "方法与参数", "items": [{"label": "executionPolicy", "value": "NEXT_OPEN + MARKET + DAY"}, {"label": "participationRate", "value": "0.1"}]},
    {"key": "RESULTS", "title": "结果", "items": []},
    {"key": "LIMITATIONS", "title": "限制与未验证", "items": []},
    {"key": "REPRODUCE", "title": "复现", "items": [{"label": "inputChecksum", "value": "..."}, {"label": "resultHash", "value": "..."}]}
  ],
  "metrics": {},
  "refs": {"datasetVersionId": "DSV-...", "universeSnapshotId": "US-...", "factorPanelIds": ["FP-..."], "strategyVersionId": "SV-...", "backtestId": "BT-...", "experimentId": null},
  "limitations": ["BACKTEST_DIVIDENDS_IGNORED", "..."],
  "warnings": [],
  "disclaimer": "本报告是历史研究的事实描述，不是“策略有效/验证通过”的结论，不构成投资建议；正式评估按预登记与 PHASE3-09 评估口径。",
  "conclusion": {"level": "DESCRIPTIVE_ONLY", "verdict": null},
  "evaluationStatus": "NOT_EVALUATED"
}
```

- 各类型的 `metrics/refs/sections` 填充：
  · FACTOR_VALIDATION：refs={panelId,metricCode,metricVersion,definitionHash,datasetVersionId,universeSnapshotId}；metrics 含每个 horizon 汇总（同 detail）、sampleStatus、注明的 minObs/minDates/horizons；RESULTS 列 horizon 表格 + 警告；LIMITATIONS 取 validation.limitations_json 冻结快照（创建时来自 universe/guard）+ `FACTOR_VALIDATION_DESCRIPTIVE_ONLY`；WARNINGS 取 validation.warnings_json 冻结快照（创建时行业 warnings + INSUFFICIENT_SAMPLE），不重新查询 universe/guard。
  · FACTOR_CORRELATION：refs={panelAId,panelBId,datasetVersionId,universeSnapshotId}；metrics=correlation summary；RESULTS 含 mean/std/nDates 等；WARNINGS/LIMITATIONS 取 correlation 的 `warnings_json`/`limitations_json` 冻结快照列。
  · BACKTEST：refs 见 §7.2；metrics=backtest metrics_json；DATA/METHOD 含窗口、基准、initialPortfolioState、feeModel、participation、engineVersion、strategyName/definitionHash；LIMITATIONS/WARNINGS 来自 backtest；RESULTS 含 metrics 摘要与每日/明细指针（不复制大表，仅引用端点）。
  · EXPERIMENT_REGISTRATION：refs={experimentId,datasetVersionId,universeSnapshotId,strategyVersionId,backtestRunId,benchmark}；sections 含 hypothesis/falsification/window/primaryMetric/successCriteria/minSamples/sampleUnit/exclusionRules/stoppingRules/autoConfirmAllowed/registeredAt/definitionHash；metrics 为空/null；RESULTS 写「已预登记；尚无前瞻评估/无结论」；`evaluationStatus=NOT_EVALUATED`；WARNINGS/LIMITATIONS 取登记时冻结的 `warnings_json`/`limitations_json` 列。
- **措辞纪律**：payload/markdown 不出现「验证通过」「策略有效」「recommend buy」等；`conclusion.level` 恒 `DESCRIPTIVE_ONLY`、`verdict` 恒 null。3-09 的评估报告另属其阶段，不复用本表写 verdict。

### 7.3 报告生成与 markdown

- 从已持久化的对象快照/结果生成（不重新计算统计；不调用 Spark）；因此同 ref 同内容的 reportHash 稳定（payload 不含 generatedAt/reportId/generatedBy，dataAsOf 取对象 as-of date）。
- **warnings/limitations 原样传播（必测，v1.2 定稿）**：payload.warnings 只取对象已冻结的 `warnings_json`（validation/correlation 含创建时 §3.0 行业 warnings + 作业追加的 `INSUFFICIENT_SAMPLE` 等；backtest 含创建时 §3.0 行业 warnings 及完成时追加的 K<60 等；experiment 取其登记时冻结列），payload.limitations 只取对象 `limitations_json` 冻结列（validation 可加 `FACTOR_VALIDATION_DESCRIPTIVE_ONLY` 常量，不重查 universe）。**报告生成不得重新查询 universe/guard，不得重算、过滤或删除行业 warnings**；之后导入的新行业快照不得改变旧对象/旧报告；同一 ref 数据不变 → reportHash 稳定（不同 ref 或对象 warnings 确实不同 → hash 不同）。
- markdown 由 payload 确定性渲染（同一 payload 同 markdown）：标题、元信息、summary、各 section 列表、metrics 表、limitations/warnings 列表、disclaimer、conclusion。markdown 文本不参与 reportHash（可选亦可）；实现固定模板以便测试。
- `GET /reports/{id}` 返回 `reportId, reportType, refId, title, schemaVersion, reportHash, payload, markdown, generatedBy, generatedAt, reused?`；列表返回摘要。不可修改/删除。
- 权限：生成 POST 需 QUANT_MANAGE + X-User-Name；GET 需 QUANT_VIEW。

---

## 八、API 契约（经 gateway 9000 → quant 9045）

### 8.1 通用约定

- 统一 `Result<T>`（resultCode/errorCode/errorInfo/data）；成功 resultCode=0；业务错误 resultCode=1,errorCode=1000，errorInfo 以稳定 reasonCode 开头（`REASON_CODE: 说明`）；权限文案沿用 `QuantPermission`（无权限: 需要权限 QUANT_VIEW…/QUANT_MANAGE…）。
- gateway 既有 `/quant/**` 路由已覆盖 `/quant/research/**`；不改 gateway/compose。
- 读 GET 需 `X-User-Roles` 含 QUANT_VIEW；写 POST 需 QUANT_MANAGE + 非空 `X-User-Name`（trim 后 1..64，缺 → `MISSING_OPERATOR`）。
- 日期 `yyyy-MM-dd`（非法 `INVALID_DATE_FORMAT`）；时间 ISO-8601 `+08:00`；空值是 null 不写 0；列表 `{items,total,limit,offset}`，`total` 是真实 COUNT；默认 limit 20（1..200），values/trades/daily 默认 100（1..500）；没有真实分页的端点不提供 offset。
- 未知 id 的 GET 详情统一 1000（`*_NOT_FOUND`）；列表无记录 200 + items=[] + total=0。
- 3-07 既有 API 与旧 `/quant/**` 响应不变；3-08 新端点只加 `/quant/research/...`（above）+ 对 `/quant/research/overview` 做**新增字段**（r2 块）不破坏旧字段。

### 8.2 端点总表

| 方法与路径 | 参数 / 请求 | 返回 data 要点 |
|---|---|---|
| `POST /quant/research/factor-panels` | body `{datasetVersionId, universeSnapshotId, metricCodes?, dateFrom, dateTo}` | `{panels:[panelDetail + reused]}`（每个 metric 一个）；请求级校验失败 1000 |
| `GET /quant/research/factor-panels` | `metricCode?`, `datasetVersionId?`, `universeSnapshotId?`, `status?`, `dateFrom?`, `dateTo?`, `limit?`, `offset?` | 面板摘要列表 |
| `GET /quant/research/factor-panels/{panelId}` | — | panelDetail（计数/覆盖率/missingReasons/stats/error/时间戳；`warnings`/`limitations` 取创建时冻结的 `warnings_json`/`limitations_json` 快照，不重算 guard） |
| `GET /quant/research/factor-panels/{panelId}/values` | `tradeDate?`, `code?`, `status?`(OK/MISSING/INVALID), `anomalyOnly?`, `limit?`(100 最大 500), `offset?` | `{items:[{tradeDate,code,value,valueStatus,reasonCode,anomalyFlags}],total,limit,offset}`（按 tradeDate,code 升序） |
| `POST /quant/research/factor-validations` | body `{panelId, dateFrom?, dateTo?, horizons?, quantileCount?, minObs?, minDates?, requestId?, reproduceOf?}` | validationDetail（status=REQUESTED；reused?） |
| `GET /quant/research/factor-validations` | `panelId?`, `metricCode?`, `status?`, `sampleStatus?`, `limit?`, `offset?` | 验证摘要列表 |
| `GET /quant/research/factor-validations/{validationId}` | — | validationDetail（参数、sampleStatus、warnings、limitations、horizonSummaries、resultHash） |
| `GET /quant/research/factor-validations/{validationId}/daily` | `horizonDays?`, `from?`, `to?`, `limit?`(200 最大 500), `offset?` | `{items:[{signalDate,horizonDays,entryDate,exitDate,n,ic,rankIC,reasonCode,quantileReturns,topReturn,bottomReturn,longShortReturn}],total,limit,offset}` |
| `POST /quant/research/factor-correlations` | body `{panelAId, panelBId, dateFrom?, dateTo?, minObs?, minDates?, method?, requestId?, reproduceOf?}` | correlationDetail（status=REQUESTED） |
| `GET /quant/research/factor-correlations` | `panelAId?`, `panelBId?`, `status?`, `limit?`, `offset?` | 列表 |
| `GET /quant/research/factor-correlations/{correlationId}` | — | detail（nDates/nObs/mean/std/min/max/positiveRatio/sampleStatus/daily，**含 `warnings`/`limitations` 冻结快照**） |
| `POST /quant/research/strategies` | body 见 §8.3；`QUANT_MANAGE` | strategyDetail（含 definitionHash、reused） |
| `GET /quant/research/strategies` | `ruleType?`, `status?`, `limit?`, `offset?` | 列表（含 spec 摘要） |
| `GET /quant/research/strategies/{strategyVersionId}` | — | detail（spec、definitionHash、versionNo、previous） |
| `POST /quant/research/backtests` | body 见 §8.3 | backtestDetail（REQUESTED；reused?） |
| `GET /quant/research/backtests` | `strategyVersionId?`, `datasetVersionId?`, `status?`, `inputChecksum?`, `reproduceOf?`, `limit?`, `offset?` | 列表（摘要 metrics/status） |
| `GET /quant/research/backtests/{backtestId}` | — | detail（参数、metrics、warnings、limitations、resultHash、status、initialEquity） |
| `GET /quant/research/backtests/{backtestId}/equity` | `from?`, `to?` | `{backtestId, from, to, items:[equityRow]}`（按 tradeDate 升序） |
| `GET /quant/research/backtests/{backtestId}/trades` | `signalDate?`, `executionDate?`, `code?`, `status?`, `side?`, `limit?`(100 最大 500), `offset?` | `{items:[tradeRow],total,limit,offset}`（按 signalDate,code,side 升序） |
| `GET /quant/research/backtests/{backtestId}/positions` | `tradeDate?`（缺省 endDate）, `code?`, `limit?`(100 最大 500), `offset?` | `{tradeDate, items:[positionRow], total, limit, offset}` |
| `POST /quant/research/experiments` | body 见 §6.1 | experimentDetail（status=REGISTERED；reused?） |
| `GET /quant/research/experiments` | `status?`, `strategyVersionId?`, `datasetVersionId?`, `primaryMetric?`, `limit?`, `offset?` | 列表（摘要含 registeredAt/definitionHash） |
| `GET /quant/research/experiments/{experimentId}` | — | detail（spec、`warnings`/`limitations` 冻结快照、linkedDecisionCount、registeredBy/At、definitionHash） |
| `GET /quant/research/experiments/{experimentId}/decisions` | `limit?`, `offset?` | 关联决策列表（只读，不分页伪造） |
| `POST /quant/research/experiments/{experimentId}/new-version` | body 同创建（不含 group/version/previous） | 新 experimentDetail |
| `POST /quant/research/reports` | body `{reportType, refId}` | reportDetail（含 reused?） |
| `GET /quant/research/reports` | `reportType?`, `refId?`, `limit?`, `offset?` | 列表摘要 |
| `GET /quant/research/reports/{reportId}` | — | detail（payload、markdown、reportHash） |
| `GET /quant/research/overview` | — | 3-07 原字段（若 3-07 实现有）+ `r2:{counts, latestPanels, latestValidations, latestCorrelations, latestBacktests, latestExperiments}`（只读增量） |

### 8.3 关键请求/响应示例

**Strategy 创建请求（SCORE）：**
```json
{
  "strategyName": "医药 ROC20 轮动",
  "description": "demo",
  "ruleType": "SCORE",
  "logicOp": null,
  "topN": 10,
  "weighting": "EQUAL_WEIGHT",
  "items": [{"metricCode": "ROC20", "metricVersion": "v1", "weight": 1.0}],
  "rebalance": {"frequency": "EVERY_N_DAYS", "n": 5},
  "exitPolicy": {"stopLossPct": 0.08, "takeProfitPct": null, "maxHoldDays": 20},
  "previousStrategyVersionId": null,
  "sourceRuleId": null
}
```
**Strategy detail 要点：** `{strategyVersionId, strategyName, versionNo, previousStrategyVersionId, ruleType, logicOp, topN, weighting, spec:{...}, definitionHash, status, createdBy, createdAt, reused}`。

**Backtest 创建请求：**
```json
{
  "strategyVersionId": "SV-20261227-bbbbbbbb",
  "datasetVersionId": "DSV-20261225-0001",
  "universeSnapshotId": "US-20261225-aaaaaaaaaaaa",
  "factorPanelIds": ["FP-20261225-11111111"],
  "startDate": "2025-01-02",
  "endDate": "2025-12-25",
  "benchmark": {"benchmarkCode": "IDX-000300", "methodVersion": "INDEX_CLOSE_V1"},
  "initialPortfolioState": {"cash": "1000000.00", "positions": [{"code": "600000", "qty": 1000, "avgCost": "10.000000"}]},
  "participationRate": 0.10,
  "feeModel": {"commissionRate": "0.00025", "commissionMin": "5.00", "stampDutyRate": "0.0005", "transferFeeRate": "0.00001"},
  "engineVersion": "spark-backtest-v1",
  "requestId": "fe7-bt-20261227-0001",
  "reproduceOf": null
}
```
**Backtest detail 要点：** `{backtestId, status, strategyVersionId, strategyDefinitionHash, datasetVersionId, universeSnapshotId, factorPanelIds, startDate, endDate, benchmark:{benchmarkCode, methodVersion, params}, initialPortfolioState, initialEquity, participationRate, feeModel, executionPolicy, orderType, tif, engineVersion, inputChecksum, metrics:{...}, warnings, limitations, reproduceOf, resultHash, createdBy, createdAt, startedAt, finishedAt, reused?}`。
**Equity row：** `{tradeDate, equity, equityIndex, cash, positionValue, dailyReturn, benchmarkValue, benchmarkIndex, benchmarkDailyReturn, drawdown, holdingsCount, buyAmount, sellAmount, fees}`。
**Trade row：** `{tradeSeq, signalDate, executionDate, code, side, triggerCode, requestedQty, filledQty, expiredQty, price, amount, commission, stampDuty, transferFee, status, reasonCode, rankNo, targetWeight}`（`triggerCode` 来自 `trigger_code` 列）。
**Position row：** `{tradeDate, code, qty, avgCost, entryDate, valuationPrice, priceDate, marketValue, weight}`。

**Factor panel detail 要点：** `{panelId, metricCode, metricName?, metricVersion, definitionHash, datasetVersionId, universeSnapshotId, dateFrom, dateTo, engineVersion, inputChecksum, universeSize, tradeDayCount, rowCount, okCount, missingCount, invalidCount, anomalyCount, coverageRatio, missingReasons, stats, warnings, limitations, status, errorCode, errorMsg, createdBy, createdAt, startedAt, finishedAt, reused?}`。`warnings` 为 `R2Warning[]`（对象数组，无则 `[]`）；`limitations` 为 `string[]`（无则 `[]`）；均来自创建时冻结快照列。
**Validation detail 要点：** `{validationId, panelId, metricCode, metricVersion, definitionHash, datasetVersionId, universeSnapshotId, dateFrom, dateTo, horizons, quantileCount, minObs, minDates, forwardReturnMethod, engineVersion, inputChecksum, sampleStatus, warnings, limitations, horizonSummaries:[{horizonDays,nDates,nObs,nDatesQuantile,meanIc,medianIc,stdIc,icir,positiveIcRatio,meanRankIc,medianRankIc,stdRankIc,rankIcir,positiveRankIcRatio,meanTopReturn,meanBottomReturn,meanLongShortReturn,quantileMeanReturns,sampleStatus,reasons}], status, errorCode, errorMsg, reproduceOf, resultHash, createdBy, createdAt, startedAt, finishedAt, reused?}`。
**Correlation detail 要点：** `{correlationId, panelAId, panelBId, metricA:{metricCode,metricVersion,definitionHash}, metricB:{...}, datasetVersionId, universeSnapshotId, dateFrom, dateTo, method, minObs, minDates, engineVersion, inputChecksum, nDates, nObs, meanCorr, stdCorr, minCorr, maxCorr, positiveRatio, sampleStatus, daily:[{tradeDate,n,corr}], warnings, limitations, status, errorCode, errorMsg, reproduceOf, resultHash, ...}`。`warnings`/`limitations` 来自创建时冻结快照列（无则 `[]`）。
**Experiment detail 要点：** `{experimentId, experimentGroupId, versionNo, previousExperimentId, status, schemaVersion, title, hypothesis, falsificationCondition, primaryMetric, successCriteria:{operator,threshold}, minSamples, sampleUnit, windowStartDate, windowEndDate, datasetVersionId, universeSnapshotId, strategyVersionId, backtestRunId, benchmark, spec, definitionHash, registeredBy, registeredAt, warnings, limitations, linkedDecisionCount, reused?}`。`warnings`/`limitations` 来自登记时冻结快照列（无则 `[]`）。
**Report detail 要点：** `{reportId, reportType, refId, title, schemaVersion, reportHash, payload, markdown, generatedBy, generatedAt, reused?}`。

### 8.4 错误/原因代码（稳定文案）

| reasonCode | 触发 |
|---|---|
| `MISSING_OPERATOR` | 写请求缺 X-User-Name |
| `INVALID_DATE_FORMAT` / `INVALID_DATE_RANGE` / `DATE_NOT_TRADING_DAY` / `DATE_OUT_OF_DATASET_RANGE` | 日期/区间非法或不在交易日/数据集范围 |
| `FACTOR_PANEL_NOT_FOUND` / `FACTOR_PANEL_NOT_SUCCESS` / `FACTOR_PANEL_MISMATCH` / `FACTOR_PANEL_RANGE_INSUFFICIENT` / `FACTOR_PANEL_SET_MISMATCH` / `FACTOR_PANEL_TOO_LARGE` | panel 不存在/非 SUCCESS/与 dataset-universe-metric 不符/范围或集合不匹配/超上限 |
| `FACTOR_VALIDATION_NOT_FOUND` / `FACTOR_CORRELATION_NOT_FOUND` | 验证/相关对象不存在 |
| `FACTOR_CORRELATION_PANEL_MISMATCH` / `UNSUPPORTED_CORRELATION_METHOD` | 两 panel 的 dataset/universe 不一致 / 非 SPEARMAN |
| `INVALID_HORIZONS` / `INVALID_QUANTILE_COUNT` / `INVALID_MIN_OBS` / `INVALID_MIN_DATES` | 验证参数越界 |
| `UNIVERSE_SNAPSHOT_NOT_FOUND` / `UNIVERSE_ASOF_MISMATCH` / `UNIVERSE_KIND_NOT_SUPPORTED` / `DATASET_VERSION_NOT_FOUND` / `DATASET_VERSION_NOT_PUBLISHED` | 3-07 输入不满足 |
| `INDUSTRY_SNAPSHOT_NOT_EFFECTIVE_AT_WINDOW_START` / `INDUSTRY_SNAPSHOT_CHANGES_IN_WINDOW` | 行业快照窗口守卫失败 |
| `EMPTY_UNIVERSE` / `METRIC_NOT_FOUND` / `METRIC_VERSION_NOT_FOUND` | 空 universe / 未知 metric / 版本 hash 精确不匹配 |
| `INVALID_STRATEGY` / `INVALID_STRATEGY_ITEM` / `INVALID_WEIGHTING` / `INVALID_REBALANCE` / `INVALID_EXIT_POLICY` / `TOP_N_OUT_OF_RANGE` | 策略 spec 非法 |
| `STRATEGY_VERSION_NOT_FOUND` / `STRATEGY_DEFINITION_INVALID` | 策略不存在 / 记录 hash 复核不符 |
| `INVALID_BACKTEST_REQUEST` / `INVALID_NUMBER` / `BACKTEST_EXECUTION_NOT_SUPPORTED` / `INVALID_PARTICIPATION_RATE` / `INVALID_FEE_MODEL` | 回测请求参数非法 |
| `INVALID_INITIAL_STATE` / `INITIAL_POSITION_NOT_IN_UNIVERSE` / `INITIAL_STATE_VALUATION_FAILED` / `INITIAL_EQUITY_ZERO` | 初始组合状态非法/无法估值 |
| `BENCHMARK_NOT_FOUND` / `UNSUPPORTED_BENCHMARK_TYPE` / `BENCHMARK_METHOD_MISMATCH` / `BENCHMARK_DATA_INCOMPLETE` | 基准非法或数据缺失（job） |
| `BACKTEST_WINDOW_TOO_SHORT` / `BACKTEST_NOT_FOUND` / `BACKTEST_NOT_SUCCESS` | 窗口 <2 交易日 / 不存在 / 非 SUCCESS |
| `REQUEST_ID_CONFLICT` | 同 requestId 不同 payload |
| `CONCURRENT_CREATE_RETRY` | 自然键命名锁 2s 内未获得（并发创建/重试）；可重试 |
| `REPRODUCE_OF_NOT_FOUND` / `REPRODUCE_INPUT_MISMATCH` | reproduceOf 不存在 / 输入 checksum 不一致 |
| `EXPERIMENT_NOT_FOUND` / `EXPERIMENT_NOT_REGISTERED` / `EXPERIMENT_NOT_YET_REGISTERED` | 决策 experimentId 校验失败（ExperimentGuard） |
| `MIN_SAMPLES_BELOW_FLOOR` / `UNSUPPORTED_PRIMARY_METRIC` / `INVALID_SUCCESS_CRITERIA` / `UNSUPPORTED_SAMPLE_UNIT` / `UNSUPPORTED_EXCLUSION_RULE:<key>` / `UNSUPPORTED_STOPPING_RULE:<key>` / `INVALID_STOPPING_RULE` / `INVALID_EXPERIMENT` | 实验预登记字段非法 |
| `IDENTICAL_EXPERIMENT_DEFINITION` | new-version 定义与该 group 内现有版本相同（含与旧版相同） |
| `EXPERIMENT_VERSION_CONFLICT` | new-version 的 `uk_exp_group_version` 兜底仍冲突（锁失效/并发异常）；可重试 |
| `REPORT_TYPE_INVALID` / `REPORT_REF_NOT_FOUND` / `REPORT_REF_NOT_READY` / `REPORT_NOT_FOUND` | 报告生成/查询非法 |
| `INVALID_UNIVERSE_REQUEST` / `UNSUPPORTED_FILTER:<key>` 等 | 3-07 既有（复用其错误语义） |
| `FACTOR_PANEL_NOT_SUCCESS` / 各 `*_NOT_SUCCESS` | job/读消费非 SUCCESS 对象 |
| 内部 job errorCode | `PANEL_GRID_INVARIANT_FAILED`、`CALENDAR_NOT_COVERED`、`INPUT_CHECKSUM_MISMATCH`、`INITIAL_EQUITY_MISMATCH`、`BACKTEST_ACCOUNTING_INVARIANT_FAILED`、`BENCHMARK_DATA_INCOMPLETE`、`TRADE_KEY_DUPLICATE`、`ORPHANED_ATTEMPT` 等（attempt.error_code） |

### 8.5 写语义与幂等

- 3-08 POST 全部 `QUANT_MANAGE` + `X-User-Name`；同事务 `audit_log`；无副作用重放：`requestId` 幂等（validation/correlation/backtest/experiment）、`definitionHash` 幂等（strategy）、`inputChecksum` 复用（panel/validation/correlation/backtest）、`reportHash` 幂等（report）。
- 同输入默认复用（返回原对象，`reused=true`）；`reproduceOf` 只对 validation/correlation/backtest 另建（同 inputChecksum，新 id）。`requestId` 同值不同 payload → 1000。
- 写对象成功后由 ops 执行 Spark；POST 不写结果表；API 不提供修改/删除已有对象（REQUESTED 也不能取消，v1 由运维按状态处理；3-10 另定）。
- `GET` 均无副作用，不写 audit_log、不写任何表。

---

## 九、FE-7 契约（Kimi 实现）

### 9.1 建议 TS 视图模型（字段以 §8 为准）

```ts
export interface R2FactorPanel {
  panelId: string; metricCode: string; metricName?: string | null; metricVersion: string; definitionHash: string;
  datasetVersionId: string; universeSnapshotId: string; dateFrom: string; dateTo: string;
  engineVersion: string; inputChecksum: string; universeSize: number; tradeDayCount: number; rowCount: number;
  okCount: number; missingCount: number; invalidCount: number; anomalyCount: number; coverageRatio: number | null;
  missingReasons: Record<string, number> | null; stats: Record<string, unknown> | null;
  warnings: R2Warning[]; limitations: string[];
  status: "REQUESTED" | "RUNNING" | "SUCCESS" | "FAILED"; errorCode?: string | null; errorMsg?: string | null;
  createdBy: string; createdAt: string; startedAt?: string | null; finishedAt?: string | null;
}
export interface R2HorizonSummary {
  horizonDays: number; nDates: number; nObs: number; nDatesQuantile: number;
  meanIc: number | null; medianIc: number | null; stdIc: number | null; icir: number | null; positiveIcRatio: number | null;
  meanRankIc: number | null; medianRankIc: number | null; stdRankIc: number | null; rankIcir: number | null; positiveRankIcRatio: number | null;
  meanTopReturn: number | null; meanBottomReturn: number | null; meanLongShortReturn: number | null;
  quantileMeanReturns: number[] | null; sampleStatus: "ADEQUATE" | "INSUFFICIENT"; reasons: Record<string, number> | null;
}
export interface R2FactorValidation {
  validationId: string; panelId: string; metricCode: string; metricVersion: string; definitionHash: string;
  datasetVersionId: string; universeSnapshotId: string; dateFrom: string; dateTo: string;
  horizons: number[]; quantileCount: number; minObs: number; minDates: number;
  forwardReturnMethod: string; engineVersion: string; inputChecksum: string;
  sampleStatus: "ADEQUATE" | "INSUFFICIENT" | null; warnings: R2Warning[]; limitations: string[];
  horizonSummaries: R2HorizonSummary[]; status: "REQUESTED" | "RUNNING" | "SUCCESS" | "FAILED";
  errorCode?: string | null; errorMsg?: string | null; reproduceOf?: string | null; resultHash?: string | null;
  createdBy: string; createdAt: string; startedAt?: string | null; finishedAt?: string | null;
}
export interface R2FactorCorrelation {
  correlationId: string; panelAId: string; panelBId: string;
  metricA: { metricCode: string; metricVersion: string; definitionHash: string };
  metricB: { metricCode: string; metricVersion: string; definitionHash: string };
  datasetVersionId: string; universeSnapshotId: string; dateFrom: string; dateTo: string;
  method: "SPEARMAN"; minObs: number; minDates: number; engineVersion: string; inputChecksum: string;
  nDates: number | null; nObs: number | null; meanCorr: number | null; stdCorr: number | null; minCorr: number | null; maxCorr: number | null;
  positiveRatio: number | null; sampleStatus: "ADEQUATE" | "INSUFFICIENT" | null;
  daily: { tradeDate: string; n: number; corr: number }[] | null; warnings: R2Warning[]; limitations: string[];
  status: string; errorCode?: string | null; resultHash?: string | null;
}
export interface R2Strategy {
  strategyVersionId: string; strategyName: string; versionNo: number; previousStrategyVersionId?: string | null;
  ruleType: "SCORE" | "TRIGGER"; logicOp: "AND" | "OR" | null; topN: number;
  weighting: "EQUAL_WEIGHT" | "SCORE_PROPORTIONAL"; spec: Record<string, unknown>;
  definitionHash: string; status: "ACTIVE"; createdBy: string; createdAt: string;
}
export interface R2Backtest {
  backtestId: string; status: "REQUESTED" | "RUNNING" | "SUCCESS" | "FAILED";
  strategyVersionId: string; datasetVersionId: string; universeSnapshotId: string; factorPanelIds: string[];
  startDate: string; endDate: string;
  benchmark: { benchmarkCode: string; methodVersion: string; params?: Record<string, unknown> | null };
  initialPortfolioState: { cash: string; positions: { code: string; qty: number; avgCost: string }[] };
  initialEquity: string; participationRate: number | string; feeModel: Record<string, unknown>;
  executionPolicy: "NEXT_OPEN"; orderType: "MARKET"; tif: "DAY"; engineVersion: string;
  inputChecksum: string; metrics: Record<string, unknown> | null; warnings: R2Warning[]; limitations: string[];
  reproduceOf?: string | null; resultHash?: string | null; errorCode?: string | null;
  createdBy: string; createdAt: string; startedAt?: string | null; finishedAt?: string | null;
}
export interface R2BacktestEquityRow { tradeDate: string; equity: string; equityIndex: number; cash: string; positionValue: string;
  dailyReturn: number | null; benchmarkValue: number | null; benchmarkIndex: number | null; benchmarkDailyReturn: number | null;
  drawdown: number; holdingsCount: number; buyAmount: string; sellAmount: string; fees: string; }
export interface R2BacktestTradeRow { tradeSeq: number; signalDate: string; executionDate: string; code: string; side: "BUY" | "SELL";
  requestedQty: number; filledQty: number; expiredQty: number; price: string | null; amount: string | null;
  commission: string; stampDuty: string; transferFee: string;
  status: "FILLED" | "PARTIALLY_FILLED" | "EXPIRED" | "REJECTED" | "SKIPPED"; reasonCode: string | null;
  rankNo: number | null; targetWeight: number | null; triggerCode: string | null; }
export interface R2Experiment {
  experimentId: string; experimentGroupId: string; versionNo: number; previousExperimentId?: string | null;
  status: "REGISTERED"; schemaVersion: string; title: string; hypothesis: string; falsificationCondition: string;
  primaryMetric: string; successCriteria: { operator: string; threshold: string }; minSamples: number;
  sampleUnit: "DECISION_CYCLE"; windowStartDate: string; windowEndDate: string;
  datasetVersionId: string; universeSnapshotId: string; strategyVersionId: string; backtestRunId?: string | null;
  benchmark: Record<string, unknown> | null; spec: Record<string, unknown>; definitionHash: string;
  registeredBy: string; registeredAt: string; warnings: R2Warning[]; limitations: string[]; linkedDecisionCount: number;
}
export interface R2ResearchReport { reportId: string; reportType: string; refId: string; title: string;
  schemaVersion: string; reportHash: string; payload: Record<string, unknown>; markdown?: string;
  generatedBy: string; generatedAt: string; }
export interface R2Warning { code: string; horizonDays?: number; capturedAt?: string; message?: string }
```

### 9.2 页面最小字段与行为

| 工作区 | 必须展示/行为 | 数据来源 |
|---|---|---|
| 因子研究 · 验证 | 选 panel（metric/vision/dataset/universe/日期，显示 coverage/缺失/异常）；发起 validation（POST）→ REQUESTED/RUNNING/SUCCESS/FAILED；SUCCESS 显示 sampleStatus、warnings、limitations、每 horizon 汇总表、逐日 IC/RankIC 曲线（真实分页 daily）、分层 Q1..Qq 柱、衰减（跨 horizon）、相关性（panel A/B、nDates、meanCorr、daily）；对缺失/不足样本不显示「通过」；前端不重算统计 | `/factor-panels*`、`/factor-validations*`、`/factor-correlations*` |
| 策略与回测 | 选择/查看不可变 StrategyVersion（spec、definitionHash）；回测表单：dataset/universe/对应 factorPanelIds/窗口/initialPortfolioState/基准/participationRate/费用（默认展示 RESEARCH_FEE_V1）；提交后展示 REQUESTED 与「等待 ops/A3 执行」；结果页：equity/benchmark 曲线、回撤/换手/费用/metrics、trades 5 状态及原因、按日持仓、warnings/limitations、inputChecksum/resultHash；同 inputChecksum 复跑对照（reproduceOf）；不允许编辑旧 run | `/strategies*`、`/backtests*` |
| 实验管理 · 预登记 | 向导步骤（HYPOTHESIS → DATA_READY → STRATEGY_READY → BACKTEST_REVIEWED → READY_TO_REGISTER → REGISTERED）：先显示未冻结摘要；确认后 POST；成功后显示 experimentId、definitionHash、registeredAt、linkedDecisionCount、只读字段；「复制为新版本」→ new-version；不提供编辑/删除；不显示「验证通过」；样本进度/评估显示为「待 3-09」 | `/experiments*`、`/backtests/{id}` |
| 报告 | 选择 reportType+ref 生成或展示已存在报告；展示 conclusion.level DESCRIPTIVE_ONLY、verdict=null、dataAsOf、refs、limitations、warnings、metrics、markdown；跳转 FE-5 Decision 360 / FE-6 数据健康（只读）；不把其当 3-09 评估报告 | `/reports*` |

### 9.3 向导交互要点

- 未冻结前不伪造 experimentId；关闭向导/未提交不写库（可仅保留浏览器状态）。
- 提交前用 GET 校验所选 dataset/universe/strategy/panels 的状态与限制，若不可用禁用提交并显示后端 reasonCode（不自动换最新快照）。
- 成功后转只读；任何修改必须通过「新版本」重新提交全部字段；新版本显示 previousExperimentId/versionNo。
- 对 `sampleStatus=INSUFFICIENT`/warnings 用非绿色/非「通过」文案；不隐藏 limitations；空态与错误各自展示。
- 真实分页用 `total/limit/offset`；不做客户端假 total；无分页端点不显示分页器。

### 9.4 E2E 与测试边界

- 只读 E2E：进入因子验证/回测详情/实验详情/报告页，断言字段来自真实 API（与响应一致）、空态/错误态；不 POST、不触发 ops、不运行回测/不登记实验；预登记弹窗只打开后取消。
- 回归：3-07 多根树/E2E 与旧 `/quant/**` 页面不破坏；容器仍 17、无下游直连、无 console/page error。
- 实现后：Lead 更新 API-DOCUMENT/OpenAPI → Kimi 跑 typegen（不手改）→ typecheck/unit/build/E2E；测试报告由 Lead/Kimi 后置。

---

## 十、作业、ops、调度、健康与配置

### 10.1 `scripts/research-ops.sh` 新增子命令（与 `research_ops.py` 配合）

| 子命令 | 作用 | 退出码 |
|---|---|---|
| `factor-panel-build --panel <panelId> [--triggered-by <who>]` | 调 Spark `ResearchFactorPanelJob` 执行/重试一个面板 | 0 成功或已 SUCCESS；1 作业失败；2 参数/未知 id；3 锁冲突 |
| `factor-validate --validation <validationId>` | Spark `ResearchFactorValidationJob` | 同上 |
| `factor-correlate --correlation <correlationId>` | Spark `ResearchFactorCorrelationJob` | 同上 |
| `backtest --backtest <backtestId>` | Spark `ResearchBacktestJob` | 同上 |
| `status [--type panel/validation/correlation/backtest/experiment/report] [--limit 20]` | 只读列出最近对象与 ledger/attempt 状态（运维视图） | 0 |

- 保留 3-07 的 `dataset-build` / `industry-import` / `status`（status 扩展可选）；不改其参数/锁/账本语义。子命令互相不混用锁。
- 执行前校验对象存在与状态：SUCCESS → 打印并 exit 0；REQUESTED/RUNNING/FAILED 才执行（FAILED 重试同一对象新 attempt）；未知 id → exit 2。
- 与 Spark 的连接：沿用 `docker compose --profile jobs run --rm spark-job ...`（`SPARK_JOB_SERVICE` 可配置）、`MYSQL_*`/`HAKIRA_DB_NAME`、`--triggered-by` 缺省 `$USER`；`spark.sql.session.timeZone=Asia/Shanghai`；不新增容器。

### 10.2 锁、attempt、孤儿与账本映射

- **命名锁**（独立 MySQL 连接，`GET_LOCK(name, 0)`，全程持有；释放前校验 `IS_USED_LOCK(name)=CONNECTION_ID()`；拿不到 → exit 3 不建 attempt）：`hakira:r2:fp:<panelId>`、`hakira:r2:vl:<validationId>`、`hakira:r2:fc:<correlationId>`、`hakira:r2:bt:<backtestId>`（均 ≤64 字符）。
- **账本映射**：

| 对象 | pipeline_definition_id | stage | trade_date | run_id |
|---|---|---|---|---|
| FactorPanel | `P3_R2_FP:<panelId>` | `FACTOR_PANEL_BUILD` | dataset.as_of_date | `QPR-<panelId>` |
| FactorValidation | `P3_R2_VAL:<validationId>` | `FACTOR_VALIDATION` | dataset.as_of_date | `QPR-<validationId>` |
| FactorCorrelation | `P3_R2_CORR:<correlationId>` | `FACTOR_CORRELATION` | dataset.as_of_date | `QPR-<correlationId>` |
| Backtest | `P3_R2_BT:<backtestId>` | `BACKTEST` | dataset.as_of_date | `QPR-<backtestId>` |

- 每对象独立 pipeline_definition_id，避免 `(pipeline_definition_id, trade_date, stage)` 与 3-07/3-10 冲突；`run_key = def|trade_date|stage` 自动唯一；`attempt_id = QPA-<objectId>-<%04d>`。
- **attempt 流程（拿锁后）**：在一个短事务内：① 若该 run 有 status=RUNNING 的旧 attempt → 置 FAILED、error_code=ORPHANED_ATTEMPT、finished_at=now；② 锁 `quant_pipeline_run`（不存在则 INSERT 头，attempt=0）；③ attempt=旧+1；INSERT attempt `RUNNING`（started_at=now, data_cutoff=now, triggered_by）；UPDATE run 头 `RUNNING/attempt/current_attempt_id/run_mode=NORMAL/data_cutoff/triggered_by`；④ 对象置 RUNNING/started_at。
- 成功/失败：attempt SUCCESS/FAILED（finished_at、error_code/msg、metrics_json 计数/耗时、input_snapshot_ids={dataset,universe,panel}、output_snapshot_id=对象 id）；run 头同步；对象 status 同步（成功仅在结果全部写完后）。旧 attempt 从不更新（除孤儿收口 RUNNING→FAILED）。
- 重试（FAILED 对象）：同对象新 attempt（不换对象 ID）；作业开头清理该对象先前失败残留结果行（值/equity/trade/position/horizon/daily），确保最终只有完整成功结果。SUCCESS 对象 ops 拒绝重跑（exit 0）。
- 释放锁/连接；失败时也要释放；不跨对象持锁；不持有长事务锁等待 Spark 计算。作业退出码：成功 0、失败 1、参数 2、锁冲突 3（脚本把 SQL/校验错误的语义映射到这些码）。

### 10.3 健康检查增量（`scripts/docker-healthcheck.py`，只读）

- 新表存在性：13 张缺任意 → 输出 WARN（未迁移环境不误红）；仅告警，不改变旧检查。
- 最近 3-08 作业：查 `quant_pipeline_run`（pipeline_definition_id LIKE `P3_R2_%`）最近窗口（如 24h/最新）status=FAILED → FAIL（带 id/errorCode）；status=RUNNING 且 started/updated 超 30 分钟 → WARN/FAIL（按 B3 风格）；`ORPHANED_ATTEMPT` 计数可见。
- 无 3-08 数据 / 仅 REQUESTED → WARN（提示等待 ops）；无 3-07 数据 → WARN（不阻塞）。
- `/quant/research/overview` 的 r2 块可读（如无权限/失败仅 WARN）；不写库、不重试、不修数；不新增容器，仍 17；不改旧 3-07/B1/B2/B3 检查语义。

### 10.4 配置、调度衔接与回退

- 新增只读配置：`quant.research.factor-panel.max-universe-size`（默认 6000）、`quant.research.r2.enabled`（可选，默认 true；紧急停用新 API）。其余常量（lot 100、250 日）写代码并版本化。
- **无内建调度**：3-08 只提供请求 API + ops 命令；PHASE3-10 A3 可调用 `research-ops.sh <cmd> --<id>` 或根据 REQUESTED 列表批量执行；A3 自行做外层重试/编排，记录其 run。
- **回退**：停用新 API（配置）与 ops 即停止新增；不 DROP 新表；3-07/旧接口/旧 E2E 不受影响；`quant_decision` 的 ExperimentGuard 校验随代码回退（回退前无旧数据变更）。

---

## 十一、权限、审计、幂等与并发

### 11.1 权限矩阵（实现级）

| 动作 | 权限/操作人 | 审计（同事务，detail ≤500 字） |
|---|---|---|
| 全部 3-08 GET（含 overview r2 块） | QUANT_VIEW（`QuantPermission.require(roles,"QUANT_VIEW")`） | 无 |
| POST factor-panels | QUANT_MANAGE + X-User-Name | `QUANT_FACTOR_PANEL_REQUEST`（dataset/universe/dates/metric 数/新/复用） |
| POST factor-validations / factor-correlations | 同上 | `QUANT_FACTOR_VALIDATION_REQUEST` / `QUANT_FACTOR_CORRELATION_REQUEST`（panel/date/horizons/新或复用） |
| POST strategies | 同上 | `QUANT_STRATEGY_CREATE`（strategyVersionId、definitionHash 前缀） |
| POST backtests | 同上 | `QUANT_BACKTEST_REQUEST`（backtestId、strategy/dataset/universe、window、inputChecksum 前缀） |
| POST experiments / new-version | 同上 | `QUANT_EXPERIMENT_REGISTER` / `QUANT_EXPERIMENT_NEW_VERSION`（experimentId、definitionHash 前缀、group/version） |
| POST reports | 同上 | `QUANT_REPORT_CREATE`（reportId、reportType、refId、reportHash 前缀） |
| ops 执行 | 主机 Docker/运维权限（既有） | `triggered_by` 写 ledger；不写 audit_log（与 B3/3-07 一致） |
| 决策 experimentId 校验 | 沿用决策创建权限 | 只读 `quant_experiment`；不改决策写审计 |

- 不新增 `sys_permission` 行/角色；ADMIN 已具备 QUANT_VIEW/QUANT_MANAGE（phase36）。
- 权限校验顺序：先 QUANT_VIEW/MANAGE（既有 `QuantPermission` 文案），写再校验 `X-User-Name`（缺失 1000 `MISSING_OPERATOR`）；不要泄露对象存在性给无权限者（权限先于查对象）。

### 11.2 幂等、并发与协议（实现级）

| 对象 | 创建幂等键 | 复用/冲突行为 | 并发兜底（必选） |
|---|---|---|---|
| FactorPanel | `inputChecksum` | 同输入 REQUESTED/RUNNING/SUCCESS → 返回 reused=true；仅 FAILED → 新建 | `GET_LOCK(hakira:r2:mk:fp:<key16>, 2)`（key=inputChecksum） |
| FactorValidation / Correlation | `requestId`（若有）+ `inputChecksum` | requestId 同 hash → 原对象；不同 → 1000；默认同 inputChecksum 复用；reproduceOf 另建 | **`GET_LOCK(hakira:r2:mk:fv:<key16>, 2)` / `...:mk:fc:<key16>`，key 始终=inputChecksum（不按 requestId）**；`uk_*_request(request_id)` 兜底 |
| StrategyVersion | `definitionHash` | 同 hash 复用（reused=true）；previous 给定时新 versionNo；冲突→查回 | `uk_sv_definition`（重复键→查回 reused） |
| Backtest | `requestId` + `inputChecksum` | 同上；reproduceOf 另建；FAILED 重试同一对象 | **`GET_LOCK(hakira:r2:mk:bt:<key16>, 2)`，key 始终=inputChecksum（不按 requestId）**；`uk_bt_request` 兜底 |
| Experiment（注册） | `requestId` + `definitionHash` | requestId 同→原；同 definitionHash 已有→返回 reused=true | **`GET_LOCK(hakira:r2:mk:ex:<key16>, 2)`，key 始终=definitionHash（不按 requestId）**；`uk_exp_request` 兜底 |
| Experiment（new-version） | `experimentGroupId` + `versionNo` | `versionNo=MAX(group)+1`；同 group 同 definitionHash 拒绝；冲突重试 | **`GET_LOCK(hakira:r2:mk:exg:<sha256(experimentGroupId) 前 16 hex>, 2)`（group 锁）**；`uk_exp_group_version` 兜底 → 重读 MAX 重试一次，否则 1000 `EXPERIMENT_VERSION_CONFLICT` |
| ResearchReport | `reportHash` | `(reportType,refId,reportHash)` 已存在→返回 reused=true | `uk_rr_ref_hash`（重复键→查回 reused） |

- **`GET_LOCK` 是必选实现（非可选、非「可用」），且 v1.2 起锁 key 一律 = 自然键，不随 requestId 变化**：FactorPanel→`inputChecksum`；Validation/Correlation/Backtest→`inputChecksum`；Experiment 注册→`definitionHash`；Experiment new-version→`experimentGroupId`（`mk:exg`，group 锁）。命名锁 `hakira:r2:mk:<kind>:<key16>`，`timeout=2s`，`kind ∈ {fp,fv,fc,bt,ex,exg}`；`key16` = 对 key 的 UTF-8 字符串做 SHA-256 取前 16 hex（inputChecksum 本身是 64 hex，取其前 16 hex）。锁在**专用连接**上：取得 → 锁内查重/插入/审计 → 提交 → 释放；拿不到（超时）→ 1000 `CONCURRENT_CREATE_RETRY`（可重试）。**禁止按 requestId 选择 mk 锁 key**（会导致不同 requestId 同 payload 并发双 INSERT）；不得只靠「SELECT 后 INSERT」或 `SELECT ... FOR UPDATE`（无行可锁）。StrategyVersion/Report 的 definitionHash/reportHash 有唯一约束，重复键→查回 reused 即可，不另加 GET_LOCK。
- `request_hash` = SHA-256(canonical 化的请求体，不含 requestId/operator/时间)；`requestId` 唯一作用域=该表；同 id 不同 hash → `REQUEST_ID_CONFLICT`（不泄露已有对象内容）。
- 三线程并发同一 requestId（同自然键）→ 同一把自然键锁串行；先到者 INSERT，其余持锁后按 requestId 查重回 reused（同 hash）或 1000 `REQUEST_ID_CONFLICT`（异 hash）；`uk_*_request` 是最后兜底。
- **不同 requestId、同自然键（同 inputChecksum / 同 definitionHash）并发（必测）**：两请求锁 key 相同 → 串行；后到者持锁后命中同输入未失败对象 → 返回 reused=true，**不双 INSERT**。必测四类：FactorValidation（fv）、FactorCorrelation（fc）、Backtest（bt）、Experiment 注册（ex）。reproduceOf 的另建不受自然键复用限制（显式复跑），也走同一自然键锁；`reproduceOf` 想控制自身幂等应带 requestId。
- **Experiment new-version 并发**：同 group 的所有 new-version 走 `mk:exg:<group16>` 串行；锁内 `MAX(version_no)+1`；同 group 同 definitionHash 拒绝；`uk_exp_group_version` 冲突→重读 MAX 重试一次，仍失败 1000 `EXPERIMENT_VERSION_CONFLICT`。
- 读-改-写（ops attempt 创建、状态迁移）在短事务内 `SELECT ... FOR UPDATE` 锁 run/对象行；不跨长计算持锁。失败/异常必须回滚对象状态与清理半结果。
- 审计事务：写对象/审计同事务；若审计写失败则整体回滚（与既有 A2/B1 约定一致）。

---

## 十二、测试设计与验收命令

### 12.1 单元/集成测试清单（新增，按实现建议）

**quant（Java/JUnit/Mockito 或纯函数）**：
- `R2CanonicalJsonTest`：键排序/数字规范化/空值/中文/sha256 固定夹具；`R2ChecksumsTest`（panel/validation/correlation/backtest/experiment/strategy 各 input 规范）。
- `FactorPanelRequestTest`：校验顺序/错误码/复用/request 无需 id/并发同 checksum 不重复（`GET_LOCK`；锁超时 `CONCURRENT_CREATE_RETRY`）；共用 §3.0 守卫（INDUSTRY 生效日/窗口切换）。
- `R2IndustryWindowGuardTest`：ALL_A_SHARE 通过；INDUSTRY as_of≤winFrom；窗口内新 PUBLISHED 快照拒绝；非官方/capturedAfterAsOf warnings；三处（panel/validation/backtest）共用同一方法单测。
- `R2CreateLockTest`：mk 锁名（≤64）/key16/超时→1000 `CONCURRENT_CREATE_RETRY`/查重+插入串行化；**锁 key 一律自然键（不随 requestId 变）**；**不同 requestId、同自然键并发（validation/correlation/backtest/experiment 四类）→ 仅 1 个未失败对象、其余 reused，不双 INSERT**；Experiment new-version 同 group 并发 → group 锁串行、versionNo 连续唯一、uk_exp_group_version 冲突重试/1000 `EXPERIMENT_VERSION_CONFLICT`。
- `FactorValidationRequestTest`：horizon 去重排序/范围、quantile/minObs/minDates 边界、reproduceOf/requestId、默认值。
- `StrategySpecTest`：SCORE/TRIGGER 规范化、方向取 version、同分 code tie、无效 items/weight/topN/rebalance/exit、definitionHash 稳定、同 spec 复用、new previous version。
- `BacktestRequestValidationTest`：窗口/守卫（dataset/universe；§3.0 industry snapshot 变化/起点；三处一致）、panel 集合匹配、基准、initial state、fee、participation、执行固定值、未知键拒绝、checksum 变化矩阵；`GET_LOCK` 并发。
- `ExperimentServiceTest`：字段校验、minSamples 边界/警告、success criteria/operator/threshold、exclusion/stopping 白名单、definitionHash、同定义复用、new-version 同定义拒绝/新 id/version；不同 requestId 同 definitionHash 并发 → 1 个 REGISTERED/其余 reused（mk:ex 自然键锁）；并发 new-version 同 group → 连续唯一 versionNo（同 definition 的后到者 `IDENTICAL_EXPERIMENT_DEFINITION`）；`ExperimentGuardTest`：不存在/非 REGISTERED/decision_date 早于登记日/合法。
- `ResearchReportServiceTest`：四类型 payload 结构/必含键/`conclusion.level`/无禁用词（验证通过/策略有效）/reportHash 幂等/非终态拒绝/experiment report 无结论。
- `R2DetailContractTest`（API JSON + TS 契约）：对 `GET factor-panels/{id}`、`factor-correlations/{id}`、`experiments/{id}`、`factor-validations/{id}`、`backtests/{id}` 的 detail JSON 断言 `warnings`（对象数组，元素含 `code`）与 `limitations`（string[]）字段**始终存在**（无内容为 `[]`）；并逐项对照 §9.1 的 `R2FactorPanel`/`R2FactorCorrelation`/`R2Experiment`/`R2FactorValidation`/`R2Backtest` TS 字段（字段缺失/拼写差异必须使测试或 TS 编译失败）。
- `ExperimentSnapshotWarningTest`：Experiment 登记快照：给 `backtestRunId` → warnings/limitations 与其一致；未给 → INDUSTRY 非官方 + `capturedAfterAsOf`（capturedAt > windowStartDate）均在 `warnings_json` 中、limitations 继承 universe；随后导入更新的 industry snapshot → 旧 experiment detail 的 warnings/limitations 不变。
- `R2PermissionTest`（或 controller mock 测试）：无 QUANT_VIEW/无 QUANT_MANAGE/缺操作人/审计调用；GET 无写。
**spark（纯函数优先）**：
- `FactorPanelEngineTest`：网格/计数对平/缺失原因/异常规则（n≥5、MAD>0、阈值 8 才标；不改值）/coverage/错误。
- `FactorFormulaPortParityTest`：固定向量 `VEC-9-60`（§3.4）9 指标逐项相等；并现场调 Java `FactorCalculator` 对拍；250 天窗口/validBars 语义；短历史/无 bar/`INVALID_CLOSE_ON_T` 边界。
- `ForwardReturnCalculatorTest`：t+1 开盘→t+h 收盘、NORMAL/open>0/close>0、calendar 跨周末、horizon 越界、minObs。
- `IcCalculatorTest` / `RankIcTest`：Pearson/Spearman 平均秩、零方差、与独立手算一致性（8 位、容差）。
- `QuantileCalculatorTest`：排序 (value,code)、0-based `group=floor(i×q/n)`（1-based=`+1`；与总体设计一致）、并列、组大小、n<阈值不计算。
- `ValidationSummaryTest`：nDates/nObs/std（n−1）/ICIR/positiveRatio、sampleStatus、warnings、reasons、resultHash 稳定性。
- `CorrelationCalculatorTest`：Spearman/panel mismatch/nDates/自行相关 1.0。
- `StrategySignalEvaluatorTest`：与 QuantRuleService 的百分位/方向/缺失/score 舍入一致；tie code 升序；TRIGGER BETWEEN/AND/OR；topN 截断 warning；SCORE_PROPORTIONAL 权重。
- `BacktestEngineTest`：主循环（初始状态/调仓日/退出/委托生成/开盘执行/估值/基准/最终行数=K+1、E_K）；AC-11~14 的手算夹具；`BacktestAccountingTest`（avgCost 含费用、现金不为负、**逐仓 round2→Σ→equity 单一聚合**（equity==cash+positionValue、positionValue==ΣmarketValue 精确）、初值同序、T+1、partial expired、REJECTED、先卖后买顺序、`(signal_date,code,side)` UK 不重复）；`BacktestMetricsTest`（全部公式/边界 K=1、drawdown 0、无交易、缺基准）；`BacktestResultHasherTest`。
- `R2RunLedgerTest`（如可 mock JdbcTemplate）：attempt 递增、孤儿收口、状态迁移；`R2Locks` 名称长度/复用。
**SQL/迁移**：`PHASE3-08` SQL 静态断言（13 表名、PK/UK、无旧表 ALTER、无种子/无 DROP）或临时 schema 实跑两次；表存在性检查；旧表行数/checksum 断言。
**A2 回归**：更新 `QuantDecisionServiceA2Test` 等带 experimentId 的用例（合法 REGISTERED 夹具；或改为不带）；确认无 experimentId 的旧行为不变；`quant_decision.experiment_id` 仍可空/≤40。

### 12.2 AC-01～AC-22 的验证方式（实现后执行）

| AC | 验证/断言（命令/数据） |
|---|---|
| AC-01 | 3-07 已建 dataset+ALL_A_SHARE universe（如 2026-12-25；codeCount>1000）→ `POST /quant/research/factor-panels`（`metricCodes:["ROC20"]`, dateFrom..dateTo 3 日）→ `research-ops.sh factor-panel-build --panel <id>`。SQL：`SELECT row_count,universe_size,trade_day_count,ok_count+missing_count+invalid_count FROM quant_factor_panel WHERE panel_id=?` 对平；`COUNT(*)=row_count`；每 (trade_date,code) 唯一；GET values 分页对 total。 |
| AC-02 | (a) 固定向量 `VEC-9-60`（§3.4）Spark 与 3-07 `FactorCalculator` 的 9 指标逐项相等（6 位）；(b) 79 代码 universe @2026-12-25 两引擎 9 metric 逐格 `value`(6 位)/`value_status`/`reason_code`/`anomaly_flags_json` 相等；(c) 边界原因码 `NO_BAR_ON_T`/`INVALID_CLOSE_ON_T`/`INSUFFICIENT_HISTORY` 等与 3-07 一致（bar 250 天窗口、validBars 口径）；不得出现旧名 `INVALID_CLOSE`。 |
| AC-03 | 重复 POST 同输入 → 同 panelId、reused=true、`COUNT(panel)=1`；改 metric/universe/date → 新 id；未知 metric/version、dataset 非 PUBLISHED、as_of 不一致、空 universe、>6000 → 1000 reason；ops 造 FAILED 重试 → 同 panel 新 attempt，成功后 `COUNT(*)` 无重复、无残留半值；旧 SUCCESS 不变；并发同输入 POST（GET_LOCK）→ 仅 1 REQUESTED/其余 reused，锁超时 `CONCURRENT_CREATE_RETRY`；INDUSTRY 窗口守卫负例（snapshot 生效日晚于 dateFrom / 窗口内新快照）→ 1000 `INDUSTRY_SNAPSHOT_*` 且不写行。 |
| AC-04 | 夹具 10 codes × 2 dates 含 ties，请求 horizon=1；独立 Python/SQL 算 Pearson/Spearman 平均秩对比 daily ic/rank_ic（容差 ≤1e-6）；常数列 → null+NO_VARIANCE（SQL IS NULL）；horizon 汇总重算一致。 |
| AC-05 | 夹具含周末/假日/停牌/非 NORMAL/缺 entry/缺 exit/close=0，h=1/2/5；SQL 断言 entry/exit 日期与 `close(exit)/open(entry)−1`；样本 n 与排除结果；NO_FORWARD_WINDOW 行；改 t+1 后数据不影响 t 信号/因子（对比运行）。 |
| AC-06 | 小夹具 q=5，n 不整除、ties；SQL/独立脚本按公式分组复算组均值/top/bottom/longShort 与 `quantile_summary` 对拍；n<max(minObs,q) 行 quantile 全 NULL；跨日聚合==daily 均值。 |
| AC-07 | 同 validation 请求 horizons=[1,2,5,10,20]；每 horizon horizon 行与 daily 重算一致；nDates<minDates → sampleStatus INSUFFICIENT + warning；两 horizon 不足的边界。 |
| AC-08 | 两 panel 相关性：独立脚本逐日 Spearman 均值与 mean_corr 一致；同 panel A=B → 1.0；dataset/universe 不一致 → 1000；n 不足 → 不计入 nDates，sampleStatus INSUFFICIENT；缺样本 non-null check。 |
| AC-09 | 用 §8.3 请求 POST strategies；SQL `definition_hash`/spec 规范化断言；同 spec 二次 POST → 同 id reused；改 topN → 新 id；previous 版本 → versionNo+1、旧行不变；非法 items/weight/operator/BETWEEN/topN/weighting/rebalance/exit/unknown metric → 1000；PUT/PATCH/DELETE 无路由/报错。 |
| AC-10 | ① 逐一发送非法 Backtest 请求（窗口、dataset/universe、panel 集/非 SUCCESS、initial state、基准、executionPolicy、participation、fee）→ 1000 且无新行；合法 → REQUESTED；改 initial/fee/participation/benchmark 后 input_checksum 变化。② **INDUSTRY 共用窗口守卫三处负例**：FactorPanel（dateFrom）、FactorValidation（dateFrom）、Backtest（startDate）在 `industrySnapshot.as_of_date > winFrom` 或窗口内存在更晚 PUBLISHED 快照时均 1000 `INDUSTRY_SNAPSHOT_NOT_EFFECTIVE_AT_WINDOW_START` / `INDUSTRY_SNAPSHOT_CHANGES_IN_WINDOW` 且不落对象；成功路径的 `INDUSTRY_SNAPSHOT_NON_OFFICIAL` / `INDUSTRY_SNAPSHOT_CAPTURED_AFTER_ASOF` warnings 三处都可在响应看到。 |
| AC-11 | 构造 2 股票、~5 交易日的 3-07 夹具（或直接用可构建的隔离 dataset）+ 手算脚本：qty、费用、T+1 成交、权益曲线；POST/ops 后比对 `quant_backtest_equity_daily`、`quant_backtest_trade`、metrics；assert 无 trade 的 execution_date≤signal_date；SQL `equity=cash+position_value` 全为 TRUE 且 `position_value = SUM(market_value)`（逐仓先 round2 再求和、无 0.01 差）、`initialEquity == equity_0`；equity 行数=K+1；`COUNT(*)=COUNT(DISTINCT signal_date,code,side)`（uk_bt_trade）；resultHash 可复算。 |
| AC-12 | 夹具：volume 非整百、cap<requested → PARTIALLY_FILLED + expired_qty（不补吃）；cap=0/no bar/LIMIT_UP → EXPIRED；卖后买现金仍不足 → REJECTED 且 cash 不变；买卖顺序/rank 断言；buy on D1 → 最早 sell on D2（按信号逻辑天然）；ASSERT cash≥0。 |
| AC-13 | 请求 rebalance EVERY_N_DAYS=3；SQL 输出信号日索引/选中集合/权重与独立脚本（复用现有 rule 样例的百分位分数）对比；STOP_LOSS/TAKE_PROFIT/MAX_HOLD 夹具：exit 日不买、次日开盘卖；非调仓日只生成 exits 卖；SCORE_PROPORTIONAL 权重和=1（scale 误差内）；TRIGGER 只 EQUAL_WEIGHT 已被校验拒绝。 |
| AC-14 | 同 dataset 的 IDX-000300 与 3-07 `/benchmarks/series` 对拍 benchmarkDailyReturn/benchmarkValue；删除/清空某日 index bar（隔离夹具）→ FAILED BENCHMARK_DATA_INCOMPLETE；按 `K=D 行数−1` 的公式独立脚本算全部 metrics 与 metrics_json 对拍（`annualizedReturn` 用 250/K、波动用 dailyReturn(1..K)、`finalEquity=E_K`、`averageEquity` 含 K+1 点）；limitations 含已列项。 |
| AC-15 | 同输入两次 POST（无 requestId）→ 同对象 reused；带不同 requestId 时第二次用 reproduceOf → 新 id、resultHash 相等；同 requestId 不同 payload → 1000；修改 initial/fee → 新 inputChecksum/新对象；旧 SUCCESS 结果行数/内容不变；FAILED 重试后结果与同输入 SUCCESS 一致。**并发**：不同 requestId、同 inputChecksum 的并发创建（validation、correlation、backtest 各测）→ 锁按 inputChecksum（不随 requestId）串行，仅 1 个未失败对象、其余 reused、DB 1 行；锁超时 1000 `CONCURRENT_CREATE_RETRY`；同 requestId 并发唯一键兜底。 |
| AC-16 | POST experiments → REGISTERED；SQL 逐字段对 spec/definitionHash；PUT/PATCH/DELETE → 失败/不存在路由；new-version 合法 → 新 id、group 同、versionNo=2、previous=旧、registeredAt 新；同定义（含与 group 任一 version 相同）→ 1000；minSamples=19 → 1000；=20 成功+warning（<30）；未知 metric/exclusion/stopping/operator → 1000 且无新行。**并发**：不同 requestId、同 definitionHash 并发注册 → mk:ex 自然键锁串行，仅 1 REGISTERED、其余 reused；两个并发 new-version（同 old、不同 requestId）→ mk:exg group 锁串行，versionNo 连续唯一（同 newHash 的后到者 `IDENTICAL_EXPERIMENT_DEFINITION`），`uk_exp_group_version` 冲突重试/`EXPERIMENT_VERSION_CONFLICT`。 |
| AC-17 | 用合法 REGISTERED experiment 的 id 创建 RULE/MANUAL 决策（A2 测试或 dev 只读/隔离夹具，需用户授权）→ 成功；未知 id → EXPERIMENT_NOT_FOUND；非 REGISTERED 实测（可造 fixture status）→ NOT_REGISTERED；decision_date < DATE(registered_at) → NOT_YET_REGISTERED；GET decisions 分页/total；旧 UNKNOWN experiment_id 行仍可读且不被改。 |
| AC-18 | 对四个终态对象 POST reports；校验 payload 必含键、conclusion、disclaimer、无禁用词（grep markdown/payload）；同 ref 再 POST → 同 reportId（report_hash 幂等）；对 FAILED/REQUESTED 对象 POST → 1000；GET reports 分页/详情 markdown/payload；不可改。**warnings 负例**：用 MANUAL_SEED 且 capturedAt 晚于 winFrom 的行业快照窗口生成 validation/backtest → `report.payload.warnings` 含 `INDUSTRY_SNAPSHOT_NON_OFFICIAL` 与 `{code:"INDUSTRY_SNAPSHOT_CAPTURED_AFTER_ASOF",capturedAt}`，limitations 保留非官方；warnings 不同则 reportHash 不同，不得被过滤。**快照稳定性**：报告生成后向 3-07 导入更晚的 PUBLISHED 行业快照/新 universe 数据 → 旧对象 warnings/limitations 不变，同 ref 再次生成报告的 reportHash 不变（只能读对象冻结列）；DB 中 panel/validation/correlation/experiment 的 warnings_json/limitations_json 与 backtest 的相应列可核对。 |
| AC-19 | 通过脚本：REQUESTED validation/backtest 执行成功 → 检查 `quant_pipeline_run`/attempt（pipeline_definition_id/stage/trade_date/attempt 1、2 递增、status）；SUCCESS 再执行 → exit 0 不新增 attempt；并发起两个 ops 同对象/或手工占锁 → exit 3 无 attempt；人为把旧 attempt 置 RUNNING 后再跑 → 旧变 FAILED ORPHANED_ATTEMPT；未知 id → exit 2；制造作业失败（坏输入）→ exit 1 + 对象 FAILED + errorCode。 |
| AC-20 | 用无 QUANT_VIEW/无 QUANT_MANAGE 的角色调 GET/POST → 1000（含权限文案）；POST 缺 X-User-Name → MISSING_OPERATOR；有效 POST 后查 `audit_log`（operation/entity/operator/detail≤500）；GET 前后对白名单外全表行数/checksum 对比不变（或只读快照）。 |
| AC-21 | 临时 schema/测试库执行 phase45 两遍无错；`SHOW TABLES LIKE quant_%` 增 13；旧表检查（7/79/3/9/1422/4/2）；在未迁移/无数据环境跑 `python3 scripts/docker-healthcheck.py`（或新增检查的只读子集）→ WARN 不 FAIL；造 FAILED/陈旧 RUNNING 检查能 FAIL；`bash scripts/doc-lint.sh`（INDEX 未登记 warning 可接受）、`bash scripts/ci-local.sh`；`docker compose ps` 17 容器。 |
| AC-22 | Lead 更新 API-DOCUMENT/OpenAPI 后 Kimi typegen → typecheck/unit/build；FE-7 只读 E2E 展示真实 API 数据、空态/错误态、无写请求、无 console error；旧 3-07 多根树/E2E、旧 `/quant/**` 页面不回归；E2E 只读（按 FE-7 详细 §9.2）；`R2DetailContractTest` 断言 panel/correlation/experiment/validation/backtest detail JSON 的 `warnings`/`limitations` 字段存在（空则 []）且与 §9.1 TS 一致，Kimi 适配器/TS 编译通过。 |

### 12.3 回归与门禁命令（实现/验收时执行）

```bash
# 量化/Spark 测试（实现后带模块清单；示例）
mvn -pl hakira-ledger-quant,hakira-ledger-spark -am test
# 3-07 + 3-08 SQL 在专用测试库/临时 schema 验证两次；旧表基线 SQL 对拍（只读）
bash scripts/doc-lint.sh
bash scripts/ci-local.sh
python3 scripts/docker-healthcheck.py        # 需既有环境与授权；只读
docker compose ps --format ...               # 仍 17 容器
```

- 本轮（设计）未执行代码/迁移/健康检查变更：只做只读核查；写操作/验收需用户授权与实现后的专用环境。

### 12.4 本轮未验（同总体设计 §16.2）

- 未实现/未迁移；3-07 phase44 未落 dev；全市场性能、Spark-Java 逐值 parity、回测手算、FE-7 页面/E2E、3-09 评估均未验。

---

## 十三、实施顺序、回退与风险

### 13.1 实施步骤（每个小步可验证）

1. 设计评审冻结（总体+详细 v1.1）；Lead 确认迁移文件名/编号与关键默认（§14）。
2. `file/phase45_*.sql`（13 表）在临时 schema 验证两次；登记 db-init/目录约定（Lead）。
3. Spark：`FactorFormulaPort` + `FactorPanelEngine`（与 Java parity 夹具，纯函数单测）→ `ResearchFactorPanelJob`（锁/账本/写）→ `research-ops.sh factor-panel-build`；quant 请求/读 API。
4. FactorValidation/Correlation 引擎 + jobs + quant API（§4）。
5. StrategyVersion + Backtest 引擎（§5 全部）→ `ResearchBacktestJob` + ops + API。
6. Experiment/ExperimentGuard/Report + API（§6/§7）。
7. ops status/锁/孤儿、overview r2、healthcheck、权限/审计；FE-7 页面/typegen（Kimi）。
8. AC-01~22 逐项证据；性能 baseline/未验；回归门禁；由 Lead 更新 API-DOCUMENT/INDEX/ROADMAP/ARCH/测试报告；用户验收。

### 13.2 回退与风险提醒

- 回退只需停用 3-08 API/ops；新表保留不 DROP；不使用其数据即可回 3-07 状态。ExperimentGuard 回退只影响新建校验，不改旧数据。
- 实现评审重点：① 回测与 NEXT_OPEN 同口径（费用/参与率/现金/T+1/过期）；② 时点/防未来与 INDUSTRY 窗口守卫；③ 幂等/attempt/锁/孤儿/半写清理；④ 预登记不可变与 3-06 兼容；⑤ 无 verdict/无「验证通过」；⑥ 3-07 parity；⑦ 全市场性能/约束未验如实。
- 依赖风险：3-07 实现如字段名/接口有变 → 以 3-07 最终实现为准并更新本设计/AC；不允许 3-08 改 3-07 契约去迁就实现。

---

## 十四、决定记录与待确认（与总体设计 §16.3 对应）

1. FactorPanel 采用新表并存（不替代 3-07 FactorBatch）；验收/实现均按此。
2. v1 回测：universe 限定 ALL_A_SHARE 或窗口起点已生效且窗口内不切换的 INDUSTRY；基准只 INDEX_CLOSE_V1；不做行业等权基准。
3. 默认 `RESEARCH_FEE_V1`/participation 0.10/lot 100；`minSamples` 硬下限 20、<30 warning；primaryMetric 五枚举；成功标准单指标 operator+threshold。
4. 预登记直接 REGISTERED、不存 DRAFT；new-version 必须 definitionHash 不同；关联唯一来源为 `quant_decision.experiment_id`。
5. 计算由 ops Spark 异步执行；POST 只建 REQUESTED；A3/运维执行；同 inputChecksum 复用 + `reproduceOf` 复跑；requestId 幂等。
6. Report 只 JSON+markdown，无 verdict/EXPLORATORY，不替代 3-09。
7. 迁移文件名 `phase45_research_validation_backtest.sql`（13 表）与默认配置待 Lead 确认/分配。
8. 若评审要求更强的时间旅行/复权/行业等权基准/全市场全历史性能，单独登记后续阶段，不在 3-08 扩大。

---

## 十五、变更记录

| 版本 | 日期 | 变更 |
|---|---|---|
| v1.0 | 2026-12-27 | 首版：PHASE3-08 详细设计（文件清单/不变量/13 表 DDL/FactorPanel 构建/验证与相关性口径/策略与回测引擎/实验与 ExperimentGuard/报告/API/权限/ops-账本/healthcheck/FE-7 契约/测试与 AC-01~22/实施顺序与未验） |
| v1.1 | 2026-12-27 | 按 Lead 独立 review 修订：统一 parity 算法/reasonCode/VEC-9-60；单一聚合顺序；K 索引；§3.0 共用窗口守卫三处；GET_LOCK 必选/Experiment 并发；trade UK 生成规则；warnings 传播；floor 说明；测试/AC 同步 |
| v1.2 | 2026-12-27 | 按 Lead focused review 修订：锁 key 一律自然键（不随 requestId），不同 requestId 同自然键并发只 1 个未失败对象/其余 reused；Experiment new-version group 锁 + MAX(versionNo)+1 + 冲突重试/`EXPERIMENT_VERSION_CONFLICT`；warnings/limitations 创建时冻结到对象列（DDL 新增列；不重算 guard；新快照不改旧对象/reportHash）；测试/AC-15/16/18 同步 |
| v1.3 | 2026-12-27 | 按 Lead focused review 修订：§8.2/§8.3/§9.1 补齐 FactorPanel/Correlation/Experiment 的 `warnings`+`limitations` detail 字段与 TS 接口；新增 R2DetailContractTest 与 AC-22 断言；明确未给 backtestRunId 的 Experiment 快照包含 capturedAfterAsOf，加 ExperimentSnapshotWarningTest |
