# PHASE3-09 评估标准与评估报告（R3）— 详细设计

> **文档 ID：** DOC-PHASE3-09-DETAILED-DESIGN  
> **版本：** v1.1 · 2026-12-27  
> **阶段：** PHASE3-09 · 评估标准与评估报告（R3）  
> **状态：** 📝 设计中（v1.1 按 Lead 独立 review 修订；未实现）  
> **维护人：** hakira  
> **上游：** [PHASE3-09 总体设计](../../design/phase3/PHASE3-09-EVALUATION-STANDARD-REPORT-DESIGN.md) · [PHASE3-06 详细设计](PHASE3-06-DECISION-CLOSURE-2.0-DETAILED-DESIGN.md) · [PHASE3-08 详细设计](PHASE3-08-FACTOR-VALIDATION-BACKTEST-EXPERIMENT-DETAILED-DESIGN.md) · [PHASE3-06 设计](../../design/phase3/PHASE3-06-DECISION-CLOSURE-2.0-DESIGN.md) · [PHASE3-08 设计](../../design/phase3/PHASE3-08-FACTOR-VALIDATION-BACKTEST-EXPERIMENT-DESIGN.md) · [第三期总体设计](../../design/phase3/QUANT-RESEARCH-SYSTEM-OVERALL-DESIGN.md) · [FE-7 详细设计](../../frontend/detailed-design/FE-7-RESEARCH-EXPERIMENT-WORKBENCH-DETAILED-DESIGN.md)  
> **关联：** [ARCHITECTURE](../../design/ARCHITECTURE.md) · [ROADMAP](../../requirements/ROADMAP.md) · [INDEX](../../INDEX.md)  
> **本轮约束：** 只新增本详细设计与总体设计两份文档；不改 INDEX / ARCHITECTURE / ROADMAP / API-DOCUMENT / 代码 / 旧数据，不 commit。DDL、类名、接口/字段名、SQL 文件名均为实现建议，以评审与 Lead 最终分配为准；实现须待评审通过和 Lead 开工确认。  
> **基线（2026-12-27 只读核查）：** 3-06/3-08 已实现（phase43/45 已落 dev）；dev 事实：`quant_experiment` 1、`quant_backtest_run` 1、`quant_research_report` 2、`quant_decision` 2（旧行：experiment_id NULL、confirmed_at NULL）、`quant_decision_snapshot` 0、`quant_decision_memo` 0、`quant_decision_review` 1、`quant_decision_review_audit` 0、`trade_order.decision_id` 非空 0；`quant_evaluation_report` 不存在。`market_index_bar` 8 指数、`market_calendar` 至 2026-12-31。**现在只能产出 EXPLORATORY（sampleCount=0）**。
>
> **v1.1 修订（2026-12-27，按 Lead 独立 review 5 blocking + 非阻断）：** ① as-of 订单状态规则（§3.3：`create_time≤asOfEnd`、as-of fills、`updated_at`、`trade_ops_log` ORDER_CANCELLED/ORDER_EXECUTED）；classify/orderOutcomes 改用它；② comparison.groups 加完整 `counts`（与报告 counts 同结构、按 source、含 excluded/nonFormal/未交易/未闭环；`sampleCount=counts.sampleCount`；RULE+MANUAL=报告 counts）；③ observations 覆盖 15 指标 key；winRate/profitFactor n=reviewedCount，无亏损 PF=null 仍 n=reviewedCount → READY+INCONCLUSIVE；FE 每项 n 契约；④ 基准 valid close 同时判 `c0≤0` 与 `c1≤0`；⑤ F-03 加 `frozen_at≤asOfEnd`（`SNAPSHOT_FROZEN_AFTER_ASOF`）。另：AC-20 asOf/Clock 注明、checks evidence、跨日 confirm 测试、review.benchmark_return 对齐。

---

## 一、实现范围、文件清单与不变量

### 1.1 变更清单（计划）

| 文件 / 模块 | 变更 | 说明 |
|---|---|---|
| `file/phase46_evaluation_report.sql`（拟，最终编号由 Lead 分配） | 新增 | 2 张新表（§2）：`quant_evaluation_report`、`quant_evaluation_sample`；`CREATE TABLE IF NOT EXISTS`；无 ALTER/seed/DROP。登记 `scripts/db-init.sh` 与 `docs/conventions/目录约定.md`（Lead）。 |
| `hakira-ledger-quant/.../quant/evaluation/controller/EvaluationController.java` | 新增 | `/quant/research/evaluations/**` 的 POST/GET/samples/export（§6）；`QuantPermission.require(roles, "QUANT_VIEW"/"QUANT_MANAGE")` + `ResearchSupport.requireOperator`（同 `R2Controller` 的 `view/manage` 写法）。 |
| `.../quant/evaluation/service/EvaluationReportService.java` | 新增 | 编排：读 experiment → 调 SampleBuilder → Metrics → Verdict → Comparison → Hasher → 幂等/锁 → 写报告+样本+audit → 返回详情；list/get/samples/export 读取。 |
| `.../quant/evaluation/service/EvaluationSampleBuilder.java` | 新增 | frame / due / disposition / excluded / formalEligible（F-01–F-08）/ counts / samples；只读 SQL 由 Repository 提供。 |
| `.../quant/evaluation/service/EvaluationMetricsCalculator.java` | 新增 | EVAL_STD_V1 指标、逐周期基准重算、observations、舍入（§4）。 |
| `.../quant/evaluation/service/EvaluationVerdictResolver.java` | 新增 | `sampleStatus` / `conclusionLevel` / `verdict` / `verdictReason` / `blockingReasons` / `stopping`（§4.5–4.6）。 |
| `.../quant/evaluation/service/EvaluationComparisonCalculator.java` | 新增 | RULE/MANUAL 分组、universe 过滤、配对、checks、status（§4.7）。 |
| `.../quant/evaluation/support/EvaluationSupport.java` | 新增 | 常量（EVAL_STD_V1 等）、reason code、BigDecimal 舍入 helper、时间 helper；复用 `R2CanonicalJson`、`ResearchSupport`、`R2WriteGuard`（不改它们）。 |
| `.../quant/evaluation/mapper/EvaluationRepository.java` | 新增 | JdbcTemplate SQL：读 experiment/decision/snapshot/item/order/fill/review/audit/universe item/benchmark/index/calendar；写 2 新表 + `audit_log`。 |
| `.../quant/evaluation/dto/`（或 Map 入参） | 新增 | `EvaluationGenerateRequest`（experimentId/asOfDate/requestId）；响应按 §5/§6 组装。可沿用 `R2Req` 风格校验。 |
| `hakira-ledger-quant/src/test/java/.../quant/evaluation/**` | 新增 | 单测/契约测试（§10）：SampleBuilder/Metrics/Verdict/Stopping/Comparison/Hash/Controller/Contract。 |
| `scripts/docker-healthcheck.py` | 可选只读增量 | v1 可不改；若加：新表缺失 → WARN、无评估数据 → WARN；不改旧检查/17 容器。 |
| `frontend/`（Kimi） | 后续 | FE-7 评估报告页 + API 适配 + 只读 E2E（§8）；本轮不改。 |
| `docs/design/API-DOCUMENT.md`、OpenAPI、`frontend/src/api/types/*`、INDEX、ARCHITECTURE、ROADMAP、`docs/test/phase3/PHASE3-09-*.md` | Lead/Kimi 收口 | 本轮不改；实现/验收后更新；typegen 不手改。 |
| `docker-compose.yml`、Flink/Spark、trade/entry/stock、3-06/3-08 既有 Java 类、3-07 research 类、`quant_pipeline_run` | 不改 | 无新容器/主题/权限码/调度器；评估是 quant 同步聚合；不改旧服务语义。 |

### 1.2 写范围、非范围与通用约定

- **写范围** = 仅 `quant_evaluation_report`、`quant_evaluation_sample`、`audit_log`（新报告同事务）；读 3-06/3-08/行情/日历/基准/universe 成员表。实现代码范围仅为新增 `quant/evaluation/**` 与迁移/测试（+ Lead 的 docs/登记、Kimi 的 FE）。
- **不改** 3-06/3-08/3-07 任何表/数据/API/实现；不改 B0–B3、Flink、collector、trade、entry、market、frontend（本期）；不写 Kafka；不新增服务/容器/权限。
- **业务失败**：`ResearchSupport.bad(reasonCode, msg)` → `Result` 包装 `resultCode=1,errorCode=1000`，`errorInfo` 以稳定 reasonCode 开头；参数/业务校验失败不落任何行。
- **JSON** camelCase；日期 `yyyy-MM-dd`；时间 ISO-8601 `+08:00`；空值 `null`（不写 0）；数值：比率为 JSON number（BigDecimal，≤6 位）、金额按 3-08 风格可用字符串或数字（以 API-DOCUMENT 为准；建议金额字符串保留 2 位——本设计的 TS 字段给 `string | null`，若实现统一 number 需同步合约测试）。
- **分页**：`ResearchSupport.parseLimit(limit, 20, 200)` / `parseOffset`，`{items,total,limit,offset}`，`total` 为真 COUNT；无分页端点不提供 offset。
- **时间**：`Clock` bean（Asia/Shanghai）取 today / now；可注入测试。

### 1.3 不变量（与总体设计 §9.3 一致，实现/测试逐条覆盖）

1. **样本对平**：`frameCount = pendingDueCount + notConfirmedCount + sampleCount`；`sampleCount = excludedCount + afterExclusionCount`；`afterExclusionCount = nonFormalCount + formalSampleCount`；`formalSampleCount = reviewedCount + openCount + noTradeCount + cancelledCount`；`reviewedCount ≤ formalSampleCount ≤ sampleCount`。
2. **frame/时点**：`experiment_id=e`、`decision_date ∈ [windowStart, effectiveWindowEnd]`、`decision_date ≥ DATE(registered_at)`、`decision_date ≤ asOfDate`；`pendingDue`/`notConfirmed` 不入分母。
3. **排除/正式资格**：`exclusionRules` 按冻结值；F-01–F-08 复核（不信任缓存 `formalEligible`）；被排除/非正式仍留分母与样本行；无订单 NO_TRADE 可正式。
4. **门槛/诚实**：G1（窗口关闭）+ G2（`formalSampleCount ≥ minSamples`）+ G3（`primaryMetricN ≥ minSamples`）全过才 `READY`；EXPLORATORY ⇒ verdict null；停止规则触发不得 `CRITERIA_MET`；负结论/无结论合法；禁用词扫描。
5. **指标**：`EVAL_STD_V1` 唯一口径；只在 `inMetric`（formal ∧ REVIEWED）样本上；周期等权；6/2 位 HALF_UP；缺数据 null；`observations` 正确；手算一致。
6. **基准**：实验冻结 benchmark（缺省 000300）+ INDEX_CLOSE_V1；`b_i` 8 位→6 位同 3-06 公式；≤ asOf；缺失 null；`review.benchmark_return` 只展示/差异 warning；不改 review 行。
7. **不可变/幂等**：同 `(experiment, reportHash)` 复用；`requestId` 幂等/冲突；无 UPDATE/DELETE；新数据 → 新报告；旧报告不变。
8. **as-of 防未来**：业务日期 ≤ asOfDate；as-of 时间戳 ≤ asOfEnd；状态按时间戳派生；不读 asOf 之后的 review/audit/订单/成交/行情。
9. **对照**：同一预登记实验、描述性、同日期/账户/预算配对、同 universe 过滤、无 verdict/无显著性。
10. **停止规则**：§4.6 解释；`stopAfterDate` 只截断窗口；`STOPPED_BY_RULE`/`STOPPED_BEFORE_THRESHOLD` 语义正确。
11. **权限/审计/写边界**：GET 不写；POST 要 `QUANT_MANAGE`+操作人+audit；仅 2 新表 + audit_log；无新容器/主题/权限码；迁移幂等；旧数据/旧接口不变。
12. **A3 契约**：`POST /quant/research/evaluations` + `EvaluationReportService.generate(...)`；A3 不传 run/attempt/gate；3-09 独立重算正式资格；A3 读 `stopping.fired`；幂等语义见 §9.2。

### 1.4 现实现锚点（2026-12-27 只读核查；改造要避开）

- **3-06 复盘字段**（`quant_decision_review`，phase37 + phase43）：`review_id, decision_id(UNIQUE), review_date, buy_amount, sell_amount, fees, gross_pnl, net_pnl, net_return decimal(14,6), benchmark_return, excess_return, mae, mfe, open_gap_pct, win tinyint, exit_reason, follow_up, detail_json, reviewed_by, input_digest`。`DecisionReviewService`：`netReturn = netPnl.divide(buyAmt+buyFee, 6, HALF_UP)`；`benchmarkReturn = b1.divide(b0, 8, HALF_UP).subtract(ONE).setScale(6, HALF_UP)`，其中 `selectBenchmarkClose` 写死 `market_index_bar.index_code='000300'`；`excess = netReturn − benchReturn`；`win = netPnl>0`；`mae/mfe` 按买入金额加权。**3-09 不改这些行/代码**。
- **3-06 决策字段**（`quant_decision`，phase43 增列）：`source varchar(8) DEFAULT RULE`、`experiment_id varchar(40) NULL`、`confirmed_by/at`、`cancelled_by/at`、`cancel_reason`、`backfill tinyint`、`backfill_reason`；`rule_id/rule_version/run_id` 可空；`data_cutoff datetime`。`quant_decision_snapshot` 有 `capture_stage`、`frozen_at`、`snapshot_hash`；`quant_decision_review_audit` 有 `audit_no`、`process_verdict`、`process_note`、`created_at`，`UNIQUE(decision_id, audit_no)`。
- **3-06 实现 `formalEligible`**（`DecisionPrecheckService`）：`!backfill && cutoff != null && cutoff ≤ decisionDate 23:59:59 && snapshot != null && captureStage=CREATE`（不校验 confirmed_at / 订单 create_time / 订单政策）。3-09 的正式资格以此为基础 **加严**（F-01–F-08），**不读取**这个派生值；也**不修改** `DecisionPrecheckService`。
- **3-06 订单关联**：`trade_order.decision_id` 为唯一关系（禁止用 `strategy`）；列：`order_id, account_id, code, side, order_type, price, qty, filled_qty, status(NEW/PARTIALLY_FILLED/FILLED/CANCELLED/REJECTED/EXPIRED), tif, execution_policy, signal_date, portfolio_id, decision_id, trade_date, create_time, updated_at, ...`（`updated_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP`）。`trade_fill`：`fill_id, order_id, account_id, code, side, price, qty, amount, commission, stamp_duty, transfer_fee, trade_date, trade_time`。`quant_decision_item`：`decision_id, code, ...`。
- **as-of 状态时间证据（v1.1 只读核查）**：`trade_ops_log(id, occurred_at, operator, action, entity_type, entity_id, detail)`；dev 可见 action：`ORDER_CREATED`、`ORDER_CANCELLED`、`ORDER_FILLED`、`ORDER_EXECUTED`（entity_id=执行日 date）、`ORDER_AMENDED`（代码中）；**无逐单 EXPIRED/REJECTED 事件**（在 execute 中与 ORDER_EXECUTED 批处理 `/ 状态置位`）→ §3.3 的 as-of 状态派生规则；`trade_fill.trade_time` 可做当日截止。
- **3-08 实验**（`quant_experiment` phase45）：`experiment_id varchar(48)`、`experiment_group_id`、`version_no`、`previous_experiment_id`、`status=REGISTERED`、`primary_metric`、`success_criteria_json`、`min_samples`、`sample_unit`、`window_start_date`、`window_end_date`、`dataset_version_id`、`universe_snapshot_id`、`strategy_version_id`、`backtest_run_id`、`benchmark_json`、`warnings_json`、`limitations_json`、`spec_json`（含 exclusionRules/stoppingRules）、`definition_hash`、`registered_by/at`、`request_id/hash`。`quant_decision.experiment_id` 长度 40；实验 ID 形如 `EXP-yyyyMMdd-8hex`（21 字符）。
- **3-07 只读表**：`quant_benchmark(benchmark_code, benchmark_type, index_code, method_version, status, ...)`（8 个 ACTIVE INDEX + EQW-SW2021）；`quant_universe_snapshot_item(universe_snapshot_id, code, ...)`；`market_index_bar(index_code, trade_date, close, ...)`；`market_calendar(trade_date, is_open, next_trade_date, ...)`（覆盖到 2026-12-31，2026-12-28 为交易日）。
- **可复用工具（不改）**：`R2CanonicalJson.canonical/sha256/decimal`（键升序、无空白、十进制 normalize）；`R2WriteGuard.withNaturalKeyLock(kind, key, supplier)`（独立连接 GET_LOCK 2s + TransactionTemplate；锁名 `hakira:r2:mk:<kind>:<sha16>`；超时 `CONCURRENT_CREATE_RETRY`）；`ResearchSupport.bad / requireOperator / parseLimit / parseOffset / sha256Hex / nowShanghai / toLocalDate`；`R2Views.page`；`ResearchAuditRepository.insertAudit(operation, operator, entityType, entityId, detail)`；`QuantPermission.require(roles, "QUANT_VIEW"|"QUANT_MANAGE")`；`R2Req` 的 body/onlyKeys/reqStr/optStr/reqInt 校验风格。
- **dev 基线**：见文档头；`quant_evaluation_report` 不存在；当前 dev 只能 EXPLORATORY。

---

## 二、数据模型（DDL）

### 2.1 总则

- `ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci`；无外键/触发器；`datetime(3)` 存 Asia/Shanghai 本地时间；JSON 用 `json` 列（同 3-08 phase45）。
- ID：`reportId = EV-<yyyyMMdd(asOfDate)>-<8hex>`（≤48，随机 8hex，不复用）。`decision_id` 沿用原值（≤40）。
- 数值：`primary_metric_value decimal(24,10) NULL`（发布值本身 6 位；列宽留余）；金额 `decimal(18,2)`；收益/比率 `decimal(14,6)`；计数 `int`。所有写入由应用校验；唯一键做幂等/并发兜底。
- 时间戳 `generated_at datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)`（应用可显式写 Clock 值）。`request_id varchar(64)` + `request_hash char(64)` 可选。
- 无 UPDATE/DELETE 代码路径；无触发器；数据不可变由应用保证 + 测试断言「无 UPDATE SQL」。
- 可能为空的 JSON：`comparison_json`/`stopping_json`/`warnings_json`/`limitations_json`/`refs_json` 可 NULL；实现建议一律写 `[]`/`{}`/对象（非 NULL）以便前端，但列定义允许 NULL。

### 2.2 `quant_evaluation_report`

```sql
CREATE TABLE IF NOT EXISTS quant_evaluation_report (
  report_id                  varchar(48)   NOT NULL,
  experiment_id              varchar(48)   NOT NULL,
  experiment_definition_hash char(64)      NOT NULL,
  as_of_date                 date          NOT NULL,
  schema_version             varchar(16)   NOT NULL DEFAULT 'r3-eval-v1',
  rule_version               varchar(32)   NOT NULL DEFAULT 'EVAL_STD_V1',
  conclusion_level           varchar(16)   NOT NULL COMMENT 'EXPLORATORY/FORMAL',
  sample_status              varchar(32)   NOT NULL COMMENT 'WINDOW_OPEN/INSUFFICIENT_SAMPLE/INSUFFICIENT_PRIMARY_METRIC/STOPPED_BEFORE_THRESHOLD/READY',
  verdict                    varchar(24)   NULL COMMENT 'CRITERIA_MET/CRITERIA_NOT_MET/STOPPED_BY_RULE/INCONCLUSIVE',
  primary_metric             varchar(32)   NOT NULL,
  success_criteria_json      json          NOT NULL,
  min_samples                int           NOT NULL,
  primary_metric_value       decimal(24,10) NULL,
  primary_metric_n           int           NOT NULL DEFAULT 0,
  sample_count               int           NOT NULL DEFAULT 0,
  formal_sample_count        int           NOT NULL DEFAULT 0,
  reviewed_count             int           NOT NULL DEFAULT 0,
  blocking_reasons_json      json          NOT NULL,
  counts_json                json          NOT NULL,
  metrics_json               json          NOT NULL,
  comparison_json            json          NULL,
  stopping_json              json          NULL,
  warnings_json              json          NULL,
  limitations_json           json          NULL,
  refs_json                  json          NULL,
  sample_digest              char(64)      NOT NULL,
  payload_json               json          NOT NULL COMMENT 'canonical payload（不含 reportId/generatedAt/generatedBy/markdown）',
  markdown                   longtext      NULL,
  report_hash                char(64)      NOT NULL,
  request_id                 varchar(64)   NULL,
  request_hash               char(64)      NULL,
  generated_by               varchar(64)   NOT NULL,
  generated_at               datetime(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (report_id),
  UNIQUE KEY uk_eval_exp_hash (experiment_id, report_hash),
  UNIQUE KEY uk_eval_request (request_id),
  KEY idx_eval_exp_asof (experiment_id, as_of_date, generated_at),
  KEY idx_eval_level (conclusion_level, generated_at),
  KEY idx_eval_status (sample_status, generated_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE3-09 评估报告（不可变）';
```

- `uk_eval_exp_hash` 是幂等核心（同实验同 reportHash 只能一份）；`uk_eval_request` 仅 requestId 幂等；`idx_eval_exp_asof` 供「按实验/asOf 最新报告」查询；`idx_eval_level/status` 供列表过滤。
- `payload_json` 与详情返回的 payload 一致（canonical 输入）；`report_hash = SHA-256(canonical(payload_json 语义对象))`；`payload_json` 写入时可以是规范化 JSON 文本，但验算以 `R2CanonicalJson.canonical(读回对象)` 为准（**读回后需按 §5.2 规则重新规范**）。

### 2.3 `quant_evaluation_sample`

```sql
CREATE TABLE IF NOT EXISTS quant_evaluation_sample (
  report_id               varchar(48)  NOT NULL,
  decision_id             varchar(40)  NOT NULL,
  decision_date           date         NOT NULL,
  account_id              varchar(32)  NULL,
  source                  varchar(8)   NOT NULL,
  disposition             varchar(24)  NOT NULL,
  disposition_reason      varchar(64)  NULL,
  excluded                tinyint(1)   NOT NULL DEFAULT 0,
  exclusion_reasons_json  json         NULL,
  formal_eligible         tinyint(1)   NOT NULL DEFAULT 0,
  formal_reasons_json     json         NULL,
  in_formal_sample        tinyint(1)   NOT NULL DEFAULT 0,
  in_metric               tinyint(1)   NOT NULL DEFAULT 0,
  review_id               varchar(40)  NULL,
  review_date             date         NULL,
  net_return              decimal(14,6) NULL,
  net_pnl                 decimal(18,2) NULL,
  benchmark_return        decimal(14,6) NULL,
  excess_return           decimal(14,6) NULL,
  review_benchmark_return decimal(14,6) NULL,
  mae                     decimal(14,6) NULL,
  mfe                     decimal(14,6) NULL,
  win                     tinyint(1)   NULL,
  fees                    decimal(18,2) NULL,
  buy_amount              decimal(18,2) NULL,
  sell_amount             decimal(18,2) NULL,
  total_budget            decimal(18,2) NOT NULL,
  pair_key                varchar(128) NULL,
  detail_json             json         NULL,
  PRIMARY KEY (report_id, decision_id),
  KEY idx_eval_sample_disp (report_id, disposition, source),
  KEY idx_eval_sample_decision (decision_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE3-09 评估报告逐决策样本快照';
```

- `account_id` 允许 NULL（历史数据缺账户不阻断；sample 行可空）。`source` 取 `quant_decision.source`（RULE/MANUAL）。
- `exclusion_reasons_json` / `formal_reasons_json` 为字符串数组（无则 `[]`）；`excluded` / `formal_eligible` / `in_formal_sample` / `in_metric` 为冗余布尔，便于过滤（谓词：`in_formal_sample = excluded=0 AND formal_eligible=1`；`in_metric = in_formal_sample ∧ disposition='REVIEWED'`）。
- `benchmark_return` = 本报告评估基准重算值（§4.3）；`review_benchmark_return` = 原 `quant_decision_review.benchmark_return`（可能 null）。`win` 由 `net_pnl>0` 派生（0/1；无 review 为 null）。
- `pair_key` 仅对照集合中的样本填入（同日期/账户/预算键串，≤128）；其余 NULL。`detail_json` 可放 `exclusionReasons`/`formalReasons`/`orderOutcomes`/`notes` 等扩展信息（不参与 reportHash 之外的额外事实）。
- 样本行只对应 `sampleCount` 的 due+confirmed 决策周期；`pendingDue`/`notConfirmed` 不入表（只入 counts）。

### 2.4 迁移、幂等、回滚

- `file/phase46_evaluation_report.sql`：首行注释 + `USE hakira_ledger;`（db-init 按 schema 替换）+ 两条 `CREATE TABLE IF NOT EXISTS`；无 ALTER/无 seed/无 DROP/无存储过程/无触发器。
- 验证：迁移连跑两次无错；`SHOW TABLES` 有 2 张；旧表行数与 checksum 不变；`scripts/db-init.sh` 登记至 phase45 之后（Lead）；`docs/conventions/目录约定.md` 登记（Lead）。
- **回退**：不自动 DROP；停用 `/quant/research/evaluations/**` 即停止新增；旧表/旧接口不受影响。清理新表须用户确认 + 备份后人工处理。
- 兼容：`quant_decision.experiment_id varchar(40)` 与 `quant_experiment.experiment_id varchar(48)` 宽度差异不影响（实际 ID 21 字符）；`experiment_id` 在报告表用 varchar(48) 对齐 experiment 表。

---

## 三、样本构建（实现级）

### 3.1 读取输入（只读 SQL 示意；`?` 为 JdbcTemplate 占位符）

```sql
-- 实验（REGISTERED；不存在/状态不符 → 1000）
SELECT experiment_id, experiment_group_id, version_no, title, hypothesis, falsification_condition,
       primary_metric, success_criteria_json, min_samples, sample_unit, window_start_date, window_end_date,
       dataset_version_id, universe_snapshot_id, strategy_version_id, backtest_run_id, benchmark_json,
       warnings_json, limitations_json, spec_json, definition_hash, registered_by, registered_at
FROM quant_experiment WHERE experiment_id = ?;

-- 关联实验的全部决策（先取全部再在 Java 分桶；frame/outOfFrame）
SELECT decision_id, account_id, source, decision_date, data_cutoff, status, backfill,
       confirmed_at, cancelled_at, total_budget
FROM quant_decision WHERE experiment_id = ? ORDER BY decision_date ASC, decision_id ASC;

-- snapshot（formal F-03；frozen_at 需非空且 <= asOfEnd）
SELECT decision_id, capture_stage, frozen_at FROM quant_decision_snapshot WHERE decision_id IN (...);

-- as-of 订单集合：create_time <= asOfEnd；有 signal_date 用 signal_date；legacy 无 signal_date 用 trade_date
SELECT order_id, decision_id, account_id, code, side, order_type, tif, execution_policy,
       signal_date, trade_date, create_time, updated_at, status, qty, filled_qty
FROM trade_order
WHERE decision_id IN (...)
  AND create_time <= ?
  AND ( (signal_date IS NOT NULL AND signal_date <= ?) OR (signal_date IS NULL AND trade_date <= ?) )
ORDER BY decision_id, order_id;

-- as-of 成交：只取 trade_date < asOfDate，或 trade_date = asOfDate 且 trade_time <= asOfEnd
SELECT f.fill_id, f.order_id, o.decision_id, f.code, f.side, f.qty, f.amount,
       f.commission, f.stamp_duty, f.transfer_fee, f.trade_date, f.trade_time
FROM trade_fill f JOIN trade_order o ON o.order_id = f.order_id
WHERE o.decision_id IN (...)
  AND ( f.trade_date < ? OR (f.trade_date = ? AND f.trade_time <= ?) );

-- as-of 订单状态证据（v1.1）：<= asOfEnd 的订单事件；ORDER_EXECUTED 的 entity_id 是执行日字符串
SELECT entity_id AS order_id, action, occurred_at, detail FROM trade_ops_log
WHERE entity_type = 'TRADE_ORDER' AND entity_id IN (...) AND occurred_at <= ?
  AND action IN ('ORDER_CANCELLED','ORDER_FILLED','ORDER_AMENDED');
SELECT entity_id AS trade_date, MIN(occurred_at) AS occurred_at, MAX(occurred_at) AS last_occurred_at
FROM trade_ops_log
WHERE entity_type = 'TRADE_ORDER' AND action = 'ORDER_EXECUTED' AND occurred_at <= ?
GROUP BY entity_id;

-- review：全部取出（为区分 REVIEW_PENDING）；值只在 review_date <= asOfDate 时使用
SELECT review_id, decision_id, review_date, buy_amount, sell_amount, fees, net_pnl, net_return,
       benchmark_return, excess_return, mae, mfe, win
FROM quant_decision_review WHERE decision_id IN (...);

-- review audit（<= asOfEnd；按 audit_no 取每决策最新一条；DEVIATION → manual override）
SELECT decision_id, audit_no, process_verdict FROM quant_decision_review_audit
WHERE decision_id IN (...) AND created_at <= ? ORDER BY decision_id, audit_no;

-- 公平对照：实验 universe 成员 + 决策项
SELECT code FROM quant_universe_snapshot_item WHERE universe_snapshot_id = ?;
SELECT decision_id, code FROM quant_decision_item WHERE decision_id IN (...);

-- 基准：quant_benchmark（benchmark_code → index_code / method_version / status） + index close
SELECT benchmark_code, benchmark_type, index_code, method_version, status FROM quant_benchmark WHERE benchmark_code = ?;
SELECT trade_date, close FROM market_index_bar WHERE index_code = ? AND trade_date IN (?, ?, ...);
```

- **日历**：`nextTradingDay(S)` 取 `market_calendar` 中 `trade_date > S AND is_open=1` 的最小 `trade_date`（与 `QuantDecisionMapper.selectNextTradingDate` 同 SQL；可在内存里按日期排序后二分/预取）。不存在 → `ResearchSupport.bad("CALENDAR_NOT_COVERED", …)`。
- **`exclusionRules` / `stoppingRules`** 在 `quant_experiment.spec_json`（3-08 规范 spec）；`benchmark` 在 `benchmark_json`（可能 NULL）；`successCriteria` 在 `success_criteria_json`；`warnings_json`/`limitations_json` 原样带出。解析缺失键用 3-08 缺省（exclusion 三键默认 true/true/false，stopping 三字段 null）。
- **`asOfEnd`** = `asOfDate.atTime(23, 59, 59, 999_000_000)`；`executionOpen(d)` = `LocalDateTime.of(nextTradingDay(d), LocalTime.of(9,30))`（Asia/Shanghai，`Clock` 只用于 today）。
- 所有查询在**同一事务**（或只读快照）内执行；`POST` 的计算 + 写入在 `R2WriteGuard.withNaturalKeyLock("ev", experimentId + "|" + asOfDate, …)` 的事务里。

### 3.2 请求校验与计划（`EvaluationPlan`）

1. `experimentId` 非空（≤48）；`asOfDate` 必填 `yyyy-MM-dd`；`requestId` 可选 ≤64；body 仅允许这三个键（其它 → `INVALID_EVALUATION_REQUEST`）。
2. 读 experiment：不存在 → `EXPERIMENT_NOT_FOUND`；`status != REGISTERED` → `EXPERIMENT_NOT_REGISTERED`。
3. `asOfDate` 校验：日期合法（`INVALID_AS_OF_DATE`）；`market_calendar.is_open=1`（`AS_OF_NOT_TRADING_DAY`）；`asOfDate ≤ today(Asia/Shanghai)`（`AS_OF_IN_FUTURE`）；`asOfDate ≥ DATE(registered_at)`（`AS_OF_BEFORE_REGISTRATION`）；`asOfDate ≥ window_start_date`（`AS_OF_BEFORE_WINDOW_START`）；日历能给出所需 nextTradingDay（`CALENDAR_NOT_COVERED`）。
4. 计划：`windowStart = window_start_date`；`effectiveWindowEnd = stopAfterDate != null ? min(window_end_date, stopAfterDate) : window_end_date`；`registeredDate = DATE(registered_at)`；`minSamples = min_samples`；`primaryMetric`；`successCriteria`；`exclusionRules`；`stoppingRules`；`benchmark`；`spec`。
5. 若 `registeredDate > effectiveWindowEnd` → warning `WINDOW_ENDED_BEFORE_REGISTRATION`（不报错；结果必然 sampleCount=0 → EXPLORATORY）。

### 3.3 分桶与 disposition（确定性顺序：按 `decision_date ASC, decision_id ASC` 遍历）

```text
linkedCount = 0; frameCount = 0; pendingDueCount = 0; notConfirmedCount = 0; sampleCount = 0; outOfFrameCount = 0
for d in linkedDecisions (ordered):
  linkedCount++
  if !(windowStart <= d.decision_date <= effectiveWindowEnd)
     || d.decision_date < registeredDate || d.decision_date > asOfDate:
       outOfFrameCount++; continue
  frameCount++
  nd = nextTradingDay(d.decision_date)   // null → CALENDAR_NOT_COVERED
  if nd > asOfDate: pendingDueCount++; continue                  // 未到评价时点，不入分母
  if d.confirmed_at == null || d.confirmed_at > asOfEnd: notConfirmedCount++; continue   // 未确认，不入分母
  sampleCount++
  classify(d)   // 见下
```

**`asOfOrderStatus(o)`（v1.1 新增；所有 disposition / `orderOutcomes` 均用它，不用当前 `trade_order.status`）：**

```text
// 前置：o ∈ ordersAsOf（create_time <= asOfEnd 且 business date 条件满足）；filledAsOf 只由 as-of fills 求和
filledAsOf(o) = Σ trade_fill.qty where order_id=o.order_id
               and (trade_date < asOfDate OR (trade_date = asOfDate AND trade_time <= asOfEnd))
executedAsOf(d) = ∃ trade_ops_log(action='ORDER_EXECUTED', entity_type='TRADE_ORDER', entity_id=d, occurred_at <= asOfEnd)
if o.updated_at <= asOfEnd:
    if filledAsOf(o) != o.filled_qty:  asOfStatus = INCONSISTENT; warning ORDER_ASOF_FILL_MISMATCH
    else:                              asOfStatus = o.status        // 记录自 asOf 后未改，当前 status 可信
else:                                                                 // asOf 后改过：必须派生
    if filledAsOf(o) == o.qty:                       asOfStatus = FILLED
    else if ∃ ORDER_CANCELLED(o, occurred_at<=asOfEnd): asOfStatus = CANCELLED
    else if o.status == REJECTED && executedAsOf(o.trade_date): asOfStatus = REJECTED
    else if o.status == EXPIRED  && executedAsOf(o.trade_date): asOfStatus = EXPIRED
    else if filledAsOf(o) > 0:                       asOfStatus = PARTIALLY_FILLED
    else:                                            asOfStatus = NEW
```

- 依据：`trade_order.updated_at`（最后一次记录更新时间）、`trade_fill`（as-of 成交量/`trade_time`）、`trade_ops_log`（ORDER_CANCELLED 的发生时间；ORDER_EXECUTED 的执行日事件以 `occurred_at` 记，`entity_id`=执行日字符串）。**不删/不改旧表**，不新增列。
- `trade_ops_log` 无逐单 EXPIRED/REJECTED 事件 → 用 `trade_date` 的 `ORDER_EXECUTED`（≤asOfEnd）事件推断（已在 asOf 前执行当日 → 当日未成完的 DAY/NEXT_OPEN 单过期/被拒）；这是**近似**（limitation `ORDER_ASOF_STATUS_APPROXIMATE`），若 execute 在 asOf 后才发生，则维持 NEW/PARTIALLY_FILLED（不会提前算终态）。
- `updated_at ≤ asOfEnd` 时，若 `filledAsOf != o.filled_qty` → 数据不一致：样本 disposition=OPEN + `INCONSISTENT_STATE`（不判正式指标），并加 warning `ORDER_ASOF_FILL_MISMATCH`（计入 orderOutcomes.other 或按没有可信状态的 OPEN）。

**`classify(d)`（只对 sampleCount 的样本行）：**

```text
rv = reviewByDecision.get(d.decision_id)                         // 可能为 null
if rv != null && rv.review_date <= asOfDate:
    disposition=REVIEWED; reason=REVIEW_EXISTS; copy review values (value fields only)
else if cancelledAsOf(d):                                         // cancelled_at != null ? cancelled_at<=asOfEnd
                                                                  //   : (status=CANCELLED && cancelled_at==null → 兼容旧行，warning CANCELLED_AT_MISSING)
    disposition=CANCELLED; reason=DECISION_CANCELLED
else:
    orders = ordersAsOf(d.decision_id); fills = fillsAsOf(d.decision_id)
    st(o) = asOfOrderStatus(o)                                     // §3.3 规则；INCONSISTENT 视作 OPEN
    openOrder = orders.any(st(o) in {NEW, PARTIALLY_FILLED, INCONSISTENT})
    if fills.isEmpty():
        if orders.isEmpty():              disposition=NO_TRADE; reason=NO_LINKED_ORDERS
        else if openOrder:                 disposition=OPEN; reason=ORDERS_ACTIVE
        else if orders.any(st(o) == FILLED): disposition=OPEN; reason=INCONSISTENT_STATE   // FILLED 却无成交
        else:                              disposition=NO_TRADE; reason=ORDERS_TERMINAL_NO_FILL
    else:
        if rv != null && rv.review_date > asOfDate: disposition=OPEN; reason=REVIEW_PENDING
        else if openOrder:                          disposition=OPEN; reason=ORDERS_ACTIVE
        else:                                       disposition=OPEN; reason=POSITION_OPEN
```

- `ordersAsOf` = §3.1 的 as-of 订单集合（含 `create_time ≤ asOfEnd`）；`fillsAsOf` = as-of 成交（`trade_date < asOfDate` 或 `= asOfDate 且 trade_time ≤ asOfEnd`）。**不得**用当前 `status` 直接代替 as-of 判定，也不用当前 `filled_qty`/`filled_amount` 代替 as-of 量：统一用 `asOfOrderStatus` 与 as-of fills。`cancelled_at > asOfEnd` → 不进 CANCELLED 分支；`confirmed_at > asOfEnd` → 已在 `notConfirmed` 排除；`review_date > asOf` → 不进 REVIEWED。
- `dispositionReason` 固定码（v1）：`REVIEW_EXISTS`、`DECISION_CANCELLED`、`NO_LINKED_ORDERS`、`ORDERS_TERMINAL_NO_FILL`、`ORDERS_ACTIVE`、`POSITION_OPEN`、`REVIEW_PENDING`、`INCONSISTENT_STATE`。
- 不在 `sampleCount` 的 `pendingDue`/`notConfirmed` **不写样本行**（只计入 counts）。

### 3.4 排除（`exclusionRules`）与正式资格（F-01–F-08）

```text
// 排除（按固定顺序；全部命中都保留在样本行；counts 的 excludedByReason 按「首因」计，和 = excludedCount）
exclusionReasons = []
if exclusionRules.excludeBackfill && d.backfill == 1: exclusionReasons.add(BACKFILL)
if exclusionRules.excludeCancelled && disposition == CANCELLED: exclusionReasons.add(CANCELLED)
if exclusionRules.excludeManualOverride && latestAudit(decisionId, auditNoAsc, created_at <= asOfEnd).process_verdict == DEVIATION:
    exclusionReasons.add(MANUAL_OVERRIDE)
excluded = !exclusionReasons.isEmpty()

// 正式资格（在原始行上复核；不读取任何缓存 formalEligible）
formalReasons = []
F-01 if d.backfill == 1: formalReasons.add(BACKFILL)
F-02 if d.data_cutoff == null: formalReasons.add(DATA_CUTOFF_MISSING)
   else if d.data_cutoff > d.decision_date 23:59:59: formalReasons.add(DATA_CUTOFF_AFTER_DECISION_DAY)
F-03 snapshot = snapshotByDecision.get(id)
   if snapshot == null: formalReasons.add(SNAPSHOT_MISSING)
   else if capture_stage != CREATE: formalReasons.add(SNAPSHOT_NOT_CREATE)
   else if frozen_at == null: formalReasons.add(SNAPSHOT_NOT_FROZEN)
   else if frozen_at > asOfEnd: formalReasons.add(SNAPSHOT_FROZEN_AFTER_ASOF)
F-04 if d.confirmed_at == null: formalReasons.add(CONFIRMED_AT_MISSING)
   else if d.confirmed_at > executionOpen(d.decision_date): formalReasons.add(CONFIRMED_AFTER_EXECUTION_OPEN)
for o in ordersAsOf(id) (order_id ASC):
  F-05 if o.execution_policy != NEXT_OPEN: formalReasons.add(ORDER_POLICY_NOT_NEXT_OPEN)
     if o.order_type != MARKET: formalReasons.add(ORDER_TYPE_NOT_MARKET)
     if o.tif != DAY: formalReasons.add(ORDER_TIF_NOT_DAY)
  F-06 if o.signal_date == null: formalReasons.add(ORDER_SIGNAL_DATE_MISSING)
     else if o.trade_date != nextTradingDay(o.signal_date): formalReasons.add(ORDER_TRADE_DATE_MISMATCH)
  F-07 if o.signal_date != null && o.create_time > executionOpen(o.signal_date): formalReasons.add(ORDER_CREATED_AFTER_EXECUTION_OPEN)
  F-08 if o.side == BUY && o.signal_date != null && o.signal_date != d.decision_date: formalReasons.add(BUY_SIGNAL_DATE_MISMATCH)
formalReasons = distinct(formalReasons) in fixed code order
formalEligible = formalReasons.isEmpty()
inFormalSample = !excluded && formalEligible
inMetric = inFormalSample && disposition == REVIEWED
```

- **F-01–F-08 失败原因按固定码顺序去重**（示例顺序：BACKFILL, DATA_CUTOFF_MISSING, DATA_CUTOFF_AFTER_DECISION_DAY, SNAPSHOT_MISSING, SNAPSHOT_NOT_CREATE, SNAPSHOT_NOT_FROZEN, CONFIRMED_AT_MISSING, CONFIRMED_AFTER_EXECUTION_OPEN, ORDER_POLICY_NOT_NEXT_OPEN, ORDER_TYPE_NOT_MARKET, ORDER_TIF_NOT_DAY, ORDER_SIGNAL_DATE_MISSING, ORDER_TRADE_DATE_MISMATCH, ORDER_CREATED_AFTER_EXECUTION_OPEN, BUY_SIGNAL_DATE_MISMATCH, SNAPSHOT_FROZEN_AFTER_ASOF）；`nonFormalByReason` 只在 `!excluded && !formalEligible` 时按首因计数（和 = nonFormalCount）。
- **as-of 订单范围**：`ordersAsOf` 含 `create_time ≤ asOfEnd` 且（`signal_date ≤ asOfDate`，或 `signal_date IS NULL AND trade_date ≤ asOfDate`）；之后的订单不计入本报告（as-of 快照）。`executionOpen(signal_date)` 需要 `nextTradingDay(signal_date)` 可算（日历缺失 → `CALENDAR_NOT_COVERED`）。
- **BUY signal_date**：只对 `side=BUY` 的订单检查 `signal_date = decision_date`（3-06 对 linked BUY 已约束）；SELL 的 signal_date 只需非空/日期匹配。
- `orderOutcomes` 汇总：对 **inFormalSample 决策的 as-of 订单** 按 **`asOfOrderStatus`** 计数：`total, filled, partiallyFilled, expired, rejected, cancelled, new, active(=NEW+PARTIALLY_FILLED), other`（INCONSISTENT→other）。

### 3.5 counts 组装（字段与对平）

```json
{
  "linkedCount": 0, "frameCount": 0, "pendingDueCount": 0, "notConfirmedCount": 0,
  "sampleCount": 0, "excludedCount": 0, "excludedByReason": {"BACKFILL":0,"CANCELLED":0,"MANUAL_OVERRIDE":0},
  "afterExclusionCount": 0, "nonFormalCount": 0,
  "nonFormalByReason": {"BACKFILL":0,"DATA_CUTOFF_MISSING":0,"DATA_CUTOFF_AFTER_DECISION_DAY":0,"SNAPSHOT_MISSING":0,
                        "SNAPSHOT_NOT_CREATE":0,"SNAPSHOT_NOT_FROZEN":0,"SNAPSHOT_FROZEN_AFTER_ASOF":0,"CONFIRMED_AT_MISSING":0,"CONFIRMED_AFTER_EXECUTION_OPEN":0,
                        "ORDER_POLICY_NOT_NEXT_OPEN":0,"ORDER_TYPE_NOT_MARKET":0,"ORDER_TIF_NOT_DAY":0,"ORDER_SIGNAL_DATE_MISSING":0,
                        "ORDER_TRADE_DATE_MISMATCH":0,"ORDER_CREATED_AFTER_EXECUTION_OPEN":0,"BUY_SIGNAL_DATE_MISMATCH":0},
  "formalSampleCount": 0, "reviewedCount": 0, "openCount": 0, "noTradeCount": 0, "cancelledCount": 0,
  "outOfFrameCount": 0,
  "dispositionReasonCounts": {"REVIEW_EXISTS":0, "...":0},
  "orderOutcomes": {"total":0,"filled":0,"partiallyFilled":0,"expired":0,"rejected":0,"cancelled":0,"new":0,"active":0,"other":0}
}
```

**计算顺序**（先 `sampleCount` 后再算 excluded / nonFormal / formal 桶）：

1. `excludedCount = count(excluded)`；`excludedByReason`：按 `exclusionReasons[0]` 计数（首因：BACKFILL → CANCELLED → MANUAL_OVERRIDE 的固定顺序）；`afterExclusionCount = sampleCount − excludedCount`。
2. `nonFormalCount = count(!excluded && !formalEligible)`；`nonFormalByReason` 按 `formalReasons[0]`；`formalSampleCount = afterExclusionCount − nonFormalCount`。
3. `reviewedCount = count(inFormalSample && disposition==REVIEWED)`；`openCount` / `noTradeCount` / `cancelledCount` 同法（formalSample 的 disposition 桶）；`formalSampleCount = reviewedCount + openCount + noTradeCount + cancelledCount`（断言）。
4. `outOfFrameCount = linkedCount − frameCount`；`dispositionReasonCounts` 对全部 sample 行按 `dispositionReason` 计数（`REVIEW_EXISTS`、`NO_LINKED_ORDERS` 等；不跨桶）。
5. **断言**（任一失败 → `EVALUATION_INVARIANT_VIOLATION` 1000，不落行）：对平恒等式（§1.3 第 1 条）+ `excludedCount = Σ excludedByReason` + `nonFormalCount = Σ nonFormalByReason` + `formalSampleCount = Σ formalDispositions`。

### 3.6 as-of 截止清单（实现必须逐项过滤）

| 对象 | 截止规则 |
|---|---|
| linked decisions | `quant_decision.experiment_id=e`（全部）；frame 要求 `decision_date ≤ asOfDate` |
| due | `nextTradingDay(decision_date) ≤ asOfDate` |
| 确认 | `confirmed_at ≤ asOfEnd` |
| 取消 | `cancelled_at ≤ asOfEnd` |
| review（REVIEWED） | `review_date ≤ asOfDate`（且用其字段值） |
| review audit | `created_at ≤ asOfEnd`；按 `audit_no` 取最大者为 current |
| 订单 | `create_time ≤ asOfEnd` 且（`signal_date ≤ asOfDate`；无 signal_date 时 `trade_date ≤ asOfDate`） |
| 订单状态 | 按 §3.3 `asOfOrderStatus`（`updated_at` / as-of fills / `ORDER_CANCELLED` / `ORDER_EXECUTED` occurred_at ≤ asOfEnd） |
| 订单 updated_at | `≤ asOfEnd` → 当前 status 可用（须与 filledAsOf 一致）；`> asOfEnd` → 派生，不用当前 status/filled_qty |
| 成交 | `trade_date < asOfDate`，或 `trade_date = asOfDate 且 trade_time ≤ asOfEnd` |
| ops 事件 | `trade_ops_log.occurred_at ≤ asOfEnd`（ORDER_CANCELLED / ORDER_EXECUTED；后者按 `trade_date = entity_id` 匹配） |
| snapshot（F-03） | 存在且 `capture_stage=CREATE` 且 `frozen_at` 非空且 `≤ asOfEnd`（`SNAPSHOT_NOT_FROZEN` / `SNAPSHOT_FROZEN_AFTER_ASOF`） |
| 基准 | `decision_date`、`review_date` 两端的 `close`（均 ≤ asOfDate）且 `> 0` |
| 生成时间 | `generatedAt`（Clock）只用于记录/排序，不参与过滤与 hash |

---

## 四、评估指标与状态机（实现级）

### 4.1 常量、舍入 helper 与观察集

```java
// EvaluationSupport（建议）
static final String RULE_VERSION = "EVAL_STD_V1";
static final String SCHEMA_VERSION = "r3-eval-v1";
static final String COMPARISON_VERSION = "MANUAL_VS_RULE_V1";
static final String PAIRING_RULE = "SAME_DECISION_DATE_ACCOUNT_BUDGET_V1";
static final MathContext MC = MathContext.DECIMAL128;
static BigDecimal bd(Object o) { ... }                    // 只接受 BigDecimal/String/整数，禁止 double 中间运算
static BigDecimal ratio(BigDecimal v) { return v == null ? null : v.setScale(6, RoundingMode.HALF_UP); }   // 6 位
static BigDecimal money(BigDecimal v) { return v == null ? null : v.setScale(2, RoundingMode.HALF_UP); }   // 2 位
static BigDecimal mean(List<BigDecimal> xs, int scale) {
    if (xs.isEmpty()) return null;
    BigDecimal sum = xs.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
    return sum.divide(BigDecimal.valueOf(xs.size()), MC).setScale(scale, RoundingMode.HALF_UP);
}
```

- **观察集** `R` = samples where `inMetric=true`（= `inFormalSample && disposition=REVIEWED`），按 `(review_date ASC, decision_id ASC)` 排序（`review_date` 是 review 的业务日期；同日按 `decision_id` 升序，`decision_id` 唯一）。
- 所有指标只用 `R` 的字段：`net_return, net_pnl, mae, mfe, fees, buy_amount, sell_amount, total_budget` 及其重算的 `benchmark_return`/`excess_return`。**不得**把 `excluded`/`nonFormal`/`OPEN`/`NO_TRADE` 当 0 收益入指标（它们只进 counts）。
- `reviewedCount = R.size()`；`observations` 为各指标的合法观察数（见 §4.2）。
- **顺序**：`maxDrawdown`、`observedLossStreak` 使用同一顺序 `(review_date ASC, decision_id ASC)`；`mean/median/std` 与顺序无关（排序只用于确定性序列指标）。

### 4.2 指标公式与边界（`EVAL_STD_V1`）

> 记号同总体设计 §4.4。实现容器用 `LinkedHashMap` 固定 key 顺序；JSON 输出数值为 BigDecimal（序列化为 number；6 位/2 位）。

| key | 实现式 | 边界 / observations key |
|---|---|---|
| `netReturn` | `mean(R.net_return 非空, 6)` | n=0 → null；`observations.netReturn` |
| `benchmarkReturn` | `mean(R.benchmark_return 非空, 6)`（§4.3 重算） | n=0 → null；`observations.benchmarkReturn` |
| `excessReturn` | `mean(R.excess_return 非空, 6)` | n=0 → null；`observations.excessReturn` |
| `winRate` | `count(np_i > 0) / reviewedCount` → 6 位 | reviewedCount=0 → null；`observations.winRate=reviewedCount` |
| `profitFactor` | `pos=Σ max(np_i,0)`；`neg=abs(Σ min(np_i,0))`；`neg>0 ? pos/neg (6位) : null` | 无亏损/全 0 → null（不写 Infinity/0）；**`observations.profitFactor = reviewedCount`（值 null 仍为 reviewedCount，不是 0）** |
| `maxDrawdown` | 见下伪代码 | 无合法 nr → null；`observations.maxDrawdown` = 参与序列的合法周期数 |
| `avgMae` | `mean(R.mae 非空, 6)` | n=0 → null；`observations.avgMae` = 非空 mae 数 |
| `avgMfe` | `mean(R.mfe 非空, 6)` | n=0 → null；`observations.avgMfe` = 非空 mfe 数 |
| `fees` | `Σ R.fees` → 2 位 | R 空 → null（不是 0）；`observations.fees = reviewedCount` |
| `turnover` | `Σ(buy_i+sell_i) / (2×Σ budget_i)`（DECIMAL128 后 6 位） | R 空或 Σbudget=0 → null；`observations.turnover = reviewedCount` |
| `feeRatio` | `fees / Σ buy_i`（6 位） | Σbuy=0 或 R 空 → null；`observations.feeRatio = reviewedCount` |
| `totalNetPnl` | `Σ R.net_pnl` → 2 位 | R 空 → null；`observations.totalNetPnl = reviewedCount` |
| `avgNetPnl` | `totalNetPnl / reviewedCount` → 2 位 HALF_UP | reviewedCount=0 → null；`observations.avgNetPnl = reviewedCount` |
| `stdNetReturn` | 样本标准差（n−1）见下 | n<2 → null；`observations.stdNetReturn` = 非空 net_return 数 |
| `stdExcessReturn` | 同上，对 excess | n<2 → null；`observations.stdExcessReturn` = 非空 excess_return 数 |

**`observations` 完整定义（15 个 key，与 `R3EvaluationObservations` 一一对应）：**

| metric key | `observations[key]` 的 n |
|---|---|
| `netReturn` | 非空 `net_return` 数 |
| `benchmarkReturn` | 非空 `benchmark_return` 数 |
| `excessReturn` | 非空 `excess_return` 数 |
| `winRate` | `reviewedCount` |
| `profitFactor` | `reviewedCount`（无亏损 value=null 仍为 reviewedCount，不是 0） |
| `maxDrawdown` | 参与复合序列的非空 `net_return` 周期数 |
| `avgMae` / `avgMfe` | 非空 `mae` / `mfe` 数 |
| `fees` / `turnover` / `feeRatio` / `totalNetPnl` / `avgNetPnl` | `reviewedCount` |
| `stdNetReturn` / `stdExcessReturn` | 非空 `net_return` / `excess_return` 数 |

- observations 必须 **15 个 key 全存在且为整数（0+，不为 null）**；`reviewedCount=0` → 全 0、数值全 null。
- 无亏损/全 0 净盈亏 → `profitFactor=null` 但 `observations.profitFactor=reviewedCount`；`primaryMetricN = observations[primaryMetric]` 仍可能 ≥ minSamples → G3 可过 → `READY` + `INCONCLUSIVE`（不是 EXPLORATORY）；`winRate=0` 是正常数值。

**`maxDrawdown` 伪代码（顺序：`(review_date, decision_id)` 升序；每一步落 6 位）：**

```java
BigDecimal equity = BigDecimal.ONE;  // 1.000000
BigDecimal peak = equity;
BigDecimal maxDd = null; int used = 0;
for (Sample s : R) {
    if (s.netReturn == null) continue;
    equity = equity.multiply(BigDecimal.ONE.add(s.netReturn)).setScale(6, HALF_UP);
    if (equity.compareTo(peak) > 0) peak = equity;
    BigDecimal dd = BigDecimal.ONE.subtract(equity.divide(peak, MC)).setScale(6, HALF_UP);
    maxDd = (maxDd == null || dd.compareTo(maxDd) > 0) ? dd : maxDd;
    used++;
}
// maxDd==null → metrics.maxDrawdown=null；observations.maxDrawdown=used
```

**`std` 伪代码：** 用 `mean` 的**未舍入**结果（`sum/n`，DECIMAL128）求 `Σ(x_i−mean)²`，除以 `n−1`，`.sqrt(MC)`，然后 `setScale(6, HALF_UP)`。`n<2 → null`。只用已落盘的 6 位 `net_return`/`excess_return` 作为 x_i。

**手算对照示例（fixture；均为 `inMetric` 样本，review 顺序 i1、i2、i3）：**

| 周期 | net_return | net_pnl | benchmark_return | excess | mae | mfe | fees | buy_amount | sell_amount | total_budget | win |
|---|---|---|---|---|---|---|---|---|---|---|---|
| i1 | 0.02 | 200.00 | 0.01 | 0.01 | -0.02 | 0.03 | 20.00 | 10000.00 | 10200.00 | 20000.00 | 1 |
| i2 | -0.01 | -100.00 | 0.01 | -0.02 | -0.03 | 0.01 | 20.00 | 10000.00 | 9900.00 | 20000.00 | 0 |
| i3 | 0.04 | 400.00 | 0.01 | 0.03 | -0.01 | 0.05 | 20.00 | 10000.00 | 10400.00 | 20000.00 | 1 |

→ `netReturn=0.016667`、`benchmarkReturn=0.010000`、`excessReturn=0.006667`、`winRate=0.666667`、`profitFactor=6.000000`、`maxDrawdown=0.010000`、`avgMae=-0.020000`、`avgMfe=0.030000`、`fees=60.00`、`feeRatio=0.002000`、`turnover=0.504167`、`totalNetPnl=500.00`、`avgNetPnl=166.67`、`stdNetReturn=0.025166`、`stdExcessReturn=0.025166`；`observations` 全为 3。验证 `maxDrawdown`：E1=1.020000 → E2=1.009800 → dd=1−1.0098/1.02=0.010000 → E3=1.050192（新高）→ max=0.010000。

**空/退化矩阵（测试必须覆盖）：** `reviewedCount=0` → 全部数值 null（observations 全 0）；`reviewedCount=1` → std null、其他按定义；全部 net_pnl≥0 → profitFactor null；净收益全部为 0 → winRate 0、profitFactor null（neg=0）；部分 mae/mfe null → 只按非空求均值且 observations 减少；`excess` 部分 null → 只按非空；不补 0。

### 4.3 基准解析与逐周期重算（实现级）

```java
// 1) 解析预登记基准
Benchmark b = parse(experiment.benchmark_json);          // 可空
if (b == null) { b = new Benchmark("IDX-000300", "INDEX_CLOSE_V1"); warnings.add(BENCHMARK_DEFAULTED_000300); }
BenchmarkRow row = repo.findBenchmark(b.benchmarkCode);    // quant_benchmark
boolean resolved = row != null && "ACTIVE".equals(row.status) && "INDEX".equals(row.benchmarkType)
        && "INDEX_CLOSE_V1".equals(b.methodVersion) && "INDEX_CLOSE_V1".equals(row.methodVersion)
        && row.indexCode != null;
if (!resolved) { warnings.add(BENCHMARK_UNRESOLVED); /* 所有 b_i = null */ }

// 2) 对 R 的每个周期重算（与 3-06 DecisionReviewService 逐位一致）
Map<LocalDate, BigDecimal> closes = repo.indexCloses(row.indexCode, datesNeeded); // decision_date + review_date，≤ asOfDate
for (Sample s : R) {
    BigDecimal c0 = closes.get(s.decisionDate), c1 = closes.get(s.reviewDate);
    if (!resolved || c0 == null || c1 == null || c0.signum() <= 0 || c1.signum() <= 0) { s.benchmarkReturn = null; missing++; continue; }
    BigDecimal r = c1.divide(c0, 8, RoundingMode.HALF_UP);
    s.benchmarkReturn = r.subtract(BigDecimal.ONE).setScale(6, RoundingMode.HALF_UP);
    s.excessReturn = s.netReturn == null ? null : s.netReturn.subtract(s.benchmarkReturn).setScale(6, RoundingMode.HALF_UP);
    if (s.reviewBenchmarkReturn != null && s.reviewBenchmarkReturn.compareTo(s.benchmarkReturn) != 0) diff++;
}
if (missing > 0) warnings.add(BENCHMARK_DATA_MISSING(missing));
if (diff > 0) warnings.add(REVIEW_BENCHMARK_BASIS_DIFFERS(diff));
```

- `review_benchmark_return` 原样保留到样本行；**绝不**用于聚合。`review.net_return` 为空时 `excess=null`；`benchmark` 缺失只让 `benchmarkReturn`/`excessReturn` 的观察数下降，不影响其它指标（除非 primaryMetric 是 EXCESS_RETURN）。
- **valid close 判定（v1.1）**：`c0` 与 `c1` 任一缺失或 `≤ 0` → `b_i=null`（不能只查 c0）；`benchmarkMissing++`，`observations.benchmarkReturn`/`excessReturn` 减少，不补 0；测试覆盖 c0=0/c0<0/c1=0/c1<0。
- **与 `review.benchmark_return` 对齐（v1.1 说明）**：3-06 的 `benchmark_return = b1.divide(b0, 8, HALF_UP) − 1 → setScale(6, HALF_UP)`（index_code 固定 000300）；本设计对实验基准 `IDX-000300 → index_code=000300` 使用同一公式与同一 `[decision_date, review_date]` 收盘 → **逐位相等**（AC-09 断言 diff=0）。实验基准为其它指数 → 用该 index 重算，与旧 `review.benchmark_return` 不同属预期，记 `REVIEW_BENCHMARK_BASIS_DIFFERS`（count），不修改 review 行。
- 当实验基准就是 `IDX-000300` 时，`b_i` 应与 `review.benchmark_return` **逐位相等**（两边都用 8 位 ratio → 6 位）；`diff>0` 视为异常数据 warning（测试 AC-09 断言为 0）。
- 若 `benchmark_json` 为 `{"benchmarkCode":"IDX-000300","methodVersion":"INDEX_CLOSE_V1","params":...}`，仅取 `benchmarkCode/methodVersion`；未知/非 INDEX/非 ACTIVE → unresolved。

### 4.4 主指标映射与 `successCriteria` 比较

```java
BigDecimal value = switch (primaryMetric) {
  NET_RETURN -> m.netReturn; EXCESS_RETURN -> m.excessReturn; MAX_DRAWDOWN -> m.maxDrawdown;
  WIN_RATE -> m.winRate; PROFIT_FACTOR -> m.profitFactor; default -> bad("UNSUPPORTED_PRIMARY_METRIC"); };
int n = switch (primaryMetric) { ... m.observations 对应值 ... };
boolean match = switch (criteria.operator) {   // criteria 来自 3-08 冻结，已校验 >=,>,<=,<
  ">=" -> value.compareTo(threshold) >= 0; ">" -> value.compareTo(threshold) > 0;
  "<=" -> value.compareTo(threshold) <= 0; "<" -> value.compareTo(threshold) < 0;
  default -> bad("INVALID_SUCCESS_CRITERIA"); };
```

- 比较用已发布的 6 位 `primaryMetricValue`（`numeric`）与 `threshold`（字符串转 BigDecimal）。`primaryMetricValue` 落库列 `decimal(24,10)`，但来源值 6 位。

### 4.5 门槛与状态机（确定性实现）

```java
boolean windowClosed = !asOfDate.isBefore(plan.effectiveWindowEnd);
boolean stopFired = stop.triggered.length > 0;

List<String> blocking = new ArrayList<>();
if (!windowClosed) blocking.add("WINDOW_NOT_CLOSED");
boolean insufficientSample = counts.formalSampleCount < plan.minSamples;
boolean insufficientMetric = primaryMetricN < plan.minSamples;
if (insufficientSample) blocking.add("INSUFFICIENT_SAMPLE");
if (insufficientMetric) blocking.add("INSUFFICIENT_PRIMARY_METRIC");

if (!windowClosed) { sampleStatus = "WINDOW_OPEN"; conclusionLevel = "EXPLORATORY"; verdict = null; }
else if (stopFired && (insufficientSample || insufficientMetric)) {
    sampleStatus = "STOPPED_BEFORE_THRESHOLD"; conclusionLevel = "EXPLORATORY"; verdict = null;
    blocking.add("STOPPING_RULE_FIRED");
} else if (insufficientSample) { sampleStatus = "INSUFFICIENT_SAMPLE"; conclusionLevel = "EXPLORATORY"; verdict = null; }
else if (insufficientMetric) { sampleStatus = "INSUFFICIENT_PRIMARY_METRIC"; conclusionLevel = "EXPLORATORY"; verdict = null; }
else {
    sampleStatus = "READY"; conclusionLevel = "FORMAL"; blocking.clear();
    if (stopFired) verdict = "STOPPED_BY_RULE";
    else if (primaryMetricValue == null) verdict = "INCONCLUSIVE";
    else verdict = match ? "CRITERIA_MET" : "CRITERIA_NOT_MET";
}
// 不变量断言：conclusionLevel=EXPLORATORY ⇔ verdict==null；conclusionLevel=FORMAL ⇔ sampleStatus=READY ∧ blocking.isEmpty()
```

- `blockingReasons` 的枚举与顺序：`WINDOW_NOT_CLOSED` → `INSUFFICIENT_SAMPLE` → `INSUFFICIENT_PRIMARY_METRIC` → `STOPPING_RULE_FIRED`（仅非 READY 时加入；READY 必须为 `[]`）。
- `verdictReason`（仅 FORMAL 非空，字符串固定模板；测试断言）：
  - `CRITERIA_MET` / `CRITERIA_NOT_MET`：`"<primaryMetric>=<value> <operator> <threshold> → <true|false>"`（如 `"EXCESS_RETURN=0.006667 >= 0 → true"`）；
  - `STOPPED_BY_RULE`：`"STOPPED_BY_RULE: <triggered join> (<detail>)"`，如 `"STOPPED_BY_RULE: stopIfDrawdownExceeds=0.2, maxDrawdown=0.010000"`；
  - `INCONCLUSIVE`：`"PRIMARY_METRIC_UNDEFINED: PROFIT_FACTOR=null (NO_LOSSES)"`（无亏损场景）。
- `WINDOW_OPEN`：即使 `formalSampleCount` 已 ≥ minSamples（例如窗口未关但已累积够），也绝不 READY（门槛含 G1）。
- 判断使用 `asOfDate` 与 `effectiveWindowEnd`（`LocalDate.compareTo`），绝不用 `now` 代替。
- **PF=null / winRate=0 的 n 与状态（v1.1）**：`observations.winRate = observations.profitFactor = reviewedCount`；若 `primaryMetric=PROFIT_FACTOR` 且无亏损（value=null）但 G1–G3 通过（G3 用 `observations.profitFactor=reviewedCount ≥ minSamples`）→ `sampleStatus=READY`、`conclusionLevel=FORMAL`、`verdict=INCONCLUSIVE`（**不是 EXPLORATORY**）；`winRate=0` 正常按数值比较。

### 4.6 停止规则（实现级）

```java
Stopping stop = new Stopping();
stop.stopAfterDate = plan.stopAfterDate; stop.effectiveWindowEnd = plan.effectiveWindowEnd;
stop.windowClosed = windowClosed; stop.stopIfDrawdownExceeds = plan.stopIfDrawdownExceeds;
stop.stopIfLossStreak = plan.stopIfLossStreak;
stop.maxDrawdown = metrics.maxDrawdown;
// 尾部连亏：R 顺序 (review_date, decision_id) 从尾往前；nr<0 计 1，否则（含 null）break
int streak = 0; for (int i = R.size()-1; i>=0; i--) { BigDecimal nr = R.get(i).netReturn; if (nr != null && nr.signum() < 0) streak++; else break; }
stop.observedLossStreak = streak;
List<String> trig = new ArrayList<>();
if (plan.stopIfDrawdownExceeds != null && metrics.maxDrawdown != null
    && metrics.maxDrawdown.compareTo(plan.stopIfDrawdownExceeds) > 0) trig.add("STOP_IF_DRAWDOWN_EXCEEDS");
if (plan.stopIfLossStreak != null && streak >= plan.stopIfLossStreak) trig.add("STOP_IF_LOSS_STREAK");
stop.triggered = trig; stop.fired = !trig.isEmpty();
```

- 阈值来自 `quant_experiment.spec_json.stoppingRules`（3-08 校验：drawdown (0,1)、streak 1..100、stopAfterDate ∈ [windowStart, windowEnd]）；为 null 表示未设该规则。
- `stopAfterDate` 已在 plan 里用于 `effectiveWindowEnd`；`effectiveWindowEnd < window_end_date` 时加 warning `WINDOW_TRUNCATED_BY_STOP_AFTER_DATE`。
- `fired=true` 的证据：只有 G2/G3 过才 `READY`（verdict STOPPED_BY_RULE）；否则（或其他门槛不过）为 `STOPPED_BEFORE_THRESHOLD`。**绝不** `CRITERIA_MET`。
- 不改 frame（除 stopAfterDate）；不改 decision/order 状态；不自动停单（3-10 负责遵守）。

### 4.7 人工 vs 规则公平对照（实现级）

**步骤（确定性）：**

1. `U` = `quant_universe_snapshot_item` where `universe_snapshot_id = experiment.universe_snapshot_id` 的 code 集合；`items(d)` = `quant_decision_item` 的 code 集合。
2. 对照基础池 `C0` = samples where `inMetric=true`（= formal ∧ REVIEWED，与指标同一批），按 `source` 分组。
3. 对每个 `d ∈ C0`：`inUniverse = !items(d).isEmpty() && U.containsAll(items(d))`；`C = {d ∈ C0 | inUniverse}`；其余进入 `excludedFromComparison`（`{decisionId, source, reason: "OUTSIDE_EXPERIMENT_UNIVERSE" | "NO_DECISION_ITEMS"}` 计数）。**它们不因此退出正式样本或指标**。
4. `groups[g]`（g ∈ RULE, MANUAL）——**完整 counts，与报告 counts 同结构**（只限 source=g 的决策）：
   - `counts` = 与报告 `counts` 同字段（linkedCount, frameCount, pendingDueCount, notConfirmedCount, sampleCount, excludedCount, excludedByReason, afterExclusionCount, nonFormalCount, nonFormalByReason, formalSampleCount, reviewedCount, openCount, noTradeCount, cancelledCount, outOfFrameCount, dispositionReasonCounts, orderOutcomes），按 `quant_decision.source=g` 重算的**完整漏斗**（含 excluded/nonFormal/未交易/未闭环/未到期）；
   - `sampleCount = counts.sampleCount`（**分母全部，不剔除 excluded/nonFormal**）；`reviewedCount = counts.reviewedCount`；`formalSampleCount = counts.formalSampleCount`；
   - `comparisonEligibleCount` = `C` 中 source=g 数；`deviationCount` = `inFormalSample` by source 中最新 audit `process_verdict=DEVIATION` 的数量（仅披露）；
   - `metrics` = 用 `EvaluationMetricsCalculator` 对 `C` 中该 source 重算（同公式）；无样本 → `metrics=null`；
   - **断言**：对所有 counts 字段 `groups.RULE.counts[f] + groups.MANUAL.counts[f] == report.counts[f]`；`sampleCount == counts.sampleCount` 等。
5. 配对：`key = decisionDate + "|" + accountId + "|" + totalBudget.setScale(2).toPlainString()`（accountId 为 null 时用 `"-"` 占位并在 detail 标注）；对 `C` 按 key 分组：
   - `ruleCount=1 && manualCount=1` → 一对；`ruleCount+manualCount>0` 但非 1+1 → `ambiguousKeyCount++`；
   - 只有 RULE → `unpairedRuleCount += ruleCount`；只有 MANUAL → `unpairedManualCount += manualCount`。
6. 每对 `p`：`netReturnDiff = manual.netReturn − rule.netReturn`（任一 null → null）；`excessReturnDiff` 同理；`manualWins/ruleWins/ties` 按 netReturnDiff 的 >0/<0/=0（null 不计）；`pairedNetReturnN` 为 diff 非空对数；`pairedExcessReturnN` 同理。
7. 汇总（6 位）：`meanNetReturnDiff` / `medianNetReturnDiff` / `meanExcessReturnDiff` / `medianExcessReturnDiff`（仅非空 diff；中位：排序，奇数取中，偶数取中间两数均值 → 6 位）。`pairs[]` 含 `{decisionDate, accountId, totalBudget, ruleDecisionId, manualDecisionId, ruleNetReturn, manualNetReturn, netReturnDiff, ruleExcessReturn, manualExcessReturn, excessReturnDiff}`，按 `(decisionDate, accountId, totalBudget)` 升序。
8. `checks[]`（顺序固定）：`SAME_PRE_REGISTERED_EXPERIMENT` PASS；`SAME_AS_OF_AND_WINDOW` PASS；`SAME_FORMAL_ELIGIBILITY_AND_EXCLUSIONS` PASS；`SAME_EXECUTION_POLICY` PASS；`SAME_FEE_SCHEDULE` PASS；`SAME_UNIVERSE_SCOPE` PASS（detail 含剔除数）；`PAIR_SAME_DATE_ACCOUNT_BUDGET`：`eligiblePairCount>0 → PASS`，否则 `UNKNOWN`（detail `NO_MATCHED_PAIRS`）。每项 `{code, status, detail}`（`detail` 必填=可验证依据：计数/ID/规则版本；如 `SAME_FEE_SCHEDULE` 记 `groups[g].metrics.feeRatio` 与 `trade_fill` 实际费用字段 + limitation `FEE_SCHEDULE_NOT_VERSIONED`；`SAME_UNIVERSE_SCOPE` 记剔除数）。任一组 `comparisonEligibleCount=0` 时不计算 checks（`checks=[]`、status=INSUFFICIENT）。
9. `status`：任一组 `comparisonEligibleCount=0` → `INSUFFICIENT`；否则任一 check `FAIL` → `NOT_COMPARABLE`；否则有 `UNKNOWN` 或 `eligiblePairCount=0` → `DESCRIPTIVE_ONLY`；否则 `COMPARABLE`。`comparable = status=="COMPARABLE"`。`reasons` 给对应码（`NO_COMPARISON_SAMPLES` / `NO_MATCHED_PAIRS` / `FAIRNESS_CHECK_FAILED:<code>`）。
10. `notes` 固定文案（描述性、无显著性、同预登记实验）；**不**产生 `verdict`、**不**影响报告 `verdict`。

**comparison JSON 形状（建议）：**

```json
{
  "comparisonVersion": "MANUAL_VS_RULE_V1", "status": "INSUFFICIENT", "comparable": false, "reasons": ["NO_COMPARISON_SAMPLES"],
  "excludedFromComparison": [{"decisionId": "QD-...", "source": "MANUAL", "reason": "OUTSIDE_EXPERIMENT_UNIVERSE"}],
  "checks": [],
  "groups": {
    "RULE":   {"sampleCount": 0, "reviewedCount": 0, "formalSampleCount": 0, "comparisonEligibleCount": 0, "deviationCount": 0, "metrics": null,
               "counts": {"linkedCount": 0, "frameCount": 0, "pendingDueCount": 0, "notConfirmedCount": 0, "sampleCount": 0,
                          "excludedCount": 0, "excludedByReason": {}, "afterExclusionCount": 0, "nonFormalCount": 0, "nonFormalByReason": {},
                          "formalSampleCount": 0, "reviewedCount": 0, "openCount": 0, "noTradeCount": 0, "cancelledCount": 0,
                          "outOfFrameCount": 0, "dispositionReasonCounts": {}, "orderOutcomes": {}}},
    "MANUAL": {"...": "同上（完整 counts 结构，sampleCount=counts.sampleCount）"}
  },
  "pairing": {"rule": "SAME_DECISION_DATE_ACCOUNT_BUDGET_V1", "eligiblePairCount": 0, "ambiguousKeyCount": 0,
              "unpairedRuleCount": 0, "unpairedManualCount": 0, "pairedNetReturnN": 0, "pairedExcessReturnN": 0,
              "meanNetReturnDiff": null, "medianNetReturnDiff": null, "meanExcessReturnDiff": null, "medianExcessReturnDiff": null,
              "manualWins": 0, "ruleWins": 0, "ties": 0, "pairs": []},
  "notes": ["描述性对照，不构成人工/规则优劣结论，不做显著性检验。"]
}
```

### 4.8 warnings / limitations 生成（确定性顺序）

**warnings**：先原样放入 `experiment.warnings_json` 的对象数组（不改写），再按下表追加（同 code 已存在则只补 detail，不重复）；无 → `[]`。

| code | 触发 | 附加字段 |
|---|---|---|
| `WINDOW_ENDED_BEFORE_REGISTRATION` | `DATE(registered_at) > window_end_date` | — |
| `WINDOW_TRUNCATED_BY_STOP_AFTER_DATE` | `stopAfterDate != null && stopAfterDate < window_end_date` | `stopAfterDate` |
| `BENCHMARK_DEFAULTED_000300` | `benchmark_json` 为 null | — |
| `BENCHMARK_UNRESOLVED` | 基准不存在/非 ACTIVE/非 INDEX/method 不匹配/indexCode 空 | `benchmarkCode` |
| `BENCHMARK_DATA_MISSING` | 某周期缺 index close → `b_i=null` | `count` |
| `REVIEW_BENCHMARK_BASIS_DIFFERS` | 重算 `b_i` ≠ `review.benchmark_return`（>1e-6） | `count` |
| `NON_FORMAL_SAMPLES_PRESENT` | `nonFormalCount > 0` | `count` |
| `EXCLUDED_SAMPLES_PRESENT` | `excludedCount > 0` | `count` |
| `CANCELLED_AT_MISSING` | 旧行 status=CANCELLED 但 cancelled_at 为 null 被按 CANCELLED 处理 | `count` |
| `REVIEWS_AFTER_ASOF_EXCLUDED` | 存在 `review_date > asOfDate` 的 review（被按 as-of 视为未复盘） | `count` |
| `ORDER_ASOF_FILL_MISMATCH` | `updated_at ≤ asOfEnd` 但 `filledAsOf ≠ filled_qty`（数据不一致；sample 记 INCONSISTENT/OPEN） | `count` |

**limitations**：`experiment.limitations_json` 原样 + 本报告固定/条件项（去重、保序）：

- 固定：`EVAL_STD_V1`、`SMALL_SAMPLE_NO_STATISTICAL_INFERENCE`、`NO_STATISTICAL_SIGNIFICANCE_TEST`、`NOT_INVESTMENT_ADVICE`、`AS_OF_BY_BUSINESS_DATE`、`EVALUATION_MEAN_BY_CYCLE`、`MAX_DRAWDOWN_COMPOUNDED_CYCLE_SEQUENCE`、`TURNOVER_BUDGET_BASED`、`REVIEW_MAE_MFE_WINDOW_USER_SELECTED`、`OVERLAPPING_RETURNS_POSSIBLE`、`BENCHMARK_INDEX_CLOSE_V1`（基准解析成功时）、`ORDER_ASOF_STATUS_APPROXIMATE`、`FEE_SCHEDULE_NOT_VERSIONED`；
- 条件：`BENCHMARK_DEFAULTED_000300`（默认基准时，进 warning 已足够，可不再放 limitation）、`MANUAL_OVERRIDE_ONLY_BY_REVIEW_AUDIT`（experiment 有 excludeManualOverride 或始终）、`COMPARISON_DESCRIPTIVE_ONLY`、`STOP_AFTER_DATE_TRUNCATES_WINDOW`（stopAfterDate 生效）、`NO_VALID_FORWARD_SAMPLES`（formalSampleCount=0）。
- `disclaimer` 固定常量（见总体设计 §4.9）。

---

## 五、报告生成：payload、canonical、reportHash 与 markdown

### 5.1 payload 字段（`payload_json` 语义；`R3EvaluationReport` 去掉 meta 后的对象）

| key | 类型 | 说明 |
|---|---|---|
| `schemaVersion` | string | `r3-eval-v1` |
| `ruleVersion` | string | `EVAL_STD_V1` |
| `experimentId` | string | 3-08 experiment_id |
| `experimentDefinitionHash` | string | 3-08 definition_hash（引用；防预登记漂移） |
| `experiment` | object | 冻结快照：`experimentId, experimentGroupId, versionNo, title, hypothesis, falsificationCondition, primaryMetric, successCriteria{operator,threshold}, minSamples, sampleUnit, windowStartDate, windowEndDate, effectiveWindowEnd, exclusionRules{3键}, stoppingRules{3键}, benchmark(null or object), registeredAt, registeredBy, definitionHash` |
| `asOfDate` | string | 评价截止交易日 |
| `windowClosed` | boolean | `asOfDate ≥ effectiveWindowEnd` |
| `conclusionLevel` | string | EXPLORATORY / FORMAL |
| `sampleStatus` | string | 5 枚举（§4.5） |
| `verdict` | string \| null | 4 枚举；EXPLORATORY 必为 null |
| `verdictReason` | string \| null | 判定表达式（§4.5） |
| `blockingReasons` | string[] | 非 READY 时给原因码（§4.5）；READY 为 `[]` |
| `primaryMetric` / `successCriteria` / `minSamples` | — | 3-08 冻结复本 |
| `primaryMetricValue` | number \| null | 主指标值（6 位） |
| `primaryMetricN` | int | 主指标观察数 |
| `counts` | object | §3.5 全字段（`linkedCount … orderOutcomes`） |
| `metrics` | object | §4.2 全字段 + `definitionsVersion`, `scope`, `observations` |
| `comparison` | object | §4.7 全字段（始终存在；status 可能 INSUFFICIENT） |
| `stopping` | object | §4.6 字段：stopAfterDate/effectiveWindowEnd/windowClosed/stopIfDrawdownExceeds/stopIfLossStreak/fired/triggered/maxDrawdown/observedLossStreak |
| `warnings` | object[] | §4.8（原样带实验 warnings + 追加） |
| `limitations` | string[] | §4.8 |
| `refs` | object | experimentId, definitionHash, datasetVersionId, universeSnapshotId, strategyVersionId, backtestRunId(null), benchmarkCode(null), benchmarkMethodVersion(null), benchmarkIndexCode(null), universeSnapshotItemCount(null) |
| `sampleDigest` | string(64) | §5.2 |
| `disclaimer` | string | 固定常量（总体设计 §4.9） |

**报告详情响应** = 上述 payload 顶层字段（展平）+ `reportId`、`reportHash`、`generatedBy`、`generatedAt`、`markdown?`、`reused?`（仅 POST）。`payload_json` = 去掉这 6 个 meta 后的对象；`reportHash` 只对 payload 计算。

**`report` 列表项（summary）**：`reportId, experimentId, experimentTitle, asOfDate, conclusionLevel, sampleStatus, verdict, primaryMetric, primaryMetricValue, primaryMetricN, minSamples, sampleCount, formalSampleCount, reviewedCount, reportHash, generatedBy, generatedAt`。

**`samples` 行**：`decisionId, decisionDate, accountId, source, disposition, dispositionReason, excluded, exclusionReasons[], formalEligible, formalReasons[], inFormalSample, inMetric, reviewId, reviewDate, netReturn, netPnl, benchmarkReturn, excessReturn, reviewBenchmarkReturn, mae, mfe, win, fees, buyAmount, sellAmount, totalBudget, pairKey`（与 §2.3 列一一对应；数值按 `decimal` 序列化，建议字符串保精度；见 §6.1）。

### 5.2 canonical、`sampleDigest`、`reportHash`

```java
// 1) 样本行（按 decision_id 升序）— 顺序固定，字段固定：
//    decisionId, decisionDate, accountId, source, disposition, dispositionReason, excluded, exclusionReasons,
//    formalEligible, formalReasons, inFormalSample, inMetric, reviewId, reviewDate, netReturn, netPnl, benchmarkReturn,
//    excessReturn, reviewBenchmarkReturn, mae, mfe, win, fees, buyAmount, sellAmount, totalBudget, pairKey
String sampleDigest = R2CanonicalJson.sha256(canonicalSampleRows);

// 2) payload（LinkedHashMap；所有数值为 BigDecimal，日期为 yyyy-MM-dd 字符串；数值用 R2CanonicalJson.decimal 规范）
payload.put("sampleDigest", sampleDigest);
String reportHash = R2CanonicalJson.sha256(payload);   // = SHA-256(canonical(payload))
```

- **canonical 规则**：沿用 `R2CanonicalJson.canonical`（Map 键升序；无空白；String 标准转义；BigDecimal `stripTrailingZeros().toPlainString()`，0 → `0`；数组按插入顺序）。**实现要求**：payload 构造只用 BigDecimal/整数/布尔/String/List/LinkedHashMap；**禁止**把 double 放进去（否则 canonical 数值不稳定）。读回校验用 Jackson `USE_BIG_DECIMAL_FOR_FLOATS`（或按字符串解析 BigDecimal）再 canonical，避免 double 表示误差。
- **`sampleDigest`** 的输入是样本行的 canonical 对象（键升序由 canonical 保证）；样本行不包含 reportId；字段与 `GET .../samples` 返回一致（数值 BigDecimal/字符串统一）。
- **`reportHash`** 不包含 `reportId / generatedAt / generatedBy / markdown / reused`；相同 payload → 相同 hash（幂等复用）；任一事实/计数/指标/警告/限制/样本 digest 变化 → 新 hash。
- 可选 `sampleDigest` 复核：从 `GET .../samples` 全量读取（分页拼齐）→ 按 decisionId 排序 → canonical → sha256 → 对比。

### 5.3 markdown 模板（确定性，由 payload 渲染）

```markdown
# PHASE3-09 评估报告 · <experiment.title>

- experimentId: <experimentId>
- ruleVersion: EVAL_STD_V1
- asOfDate: <asOfDate>
- 实验定义哈希: <experimentDefinitionHash>

## 1. 结论等级

**<conclusionLevel>**  ·  sampleStatus: <sampleStatus>  ·  verdict: <verdict 或 "—">

- blockingReasons: <comma 或 "—">
- verdictReason: <verdictReason 或 "—">

## 2. 预登记实验（冻结）

- 主指标 / 成功标准 / minSamples: <primaryMetric> <operator> <threshold> / <minSamples>
- 窗口: <windowStartDate> ~ <windowEndDate>（effectiveWindowEnd: <effectiveWindowEnd>；windowClosed: <bool>）
- datasetVersionId / universeSnapshotId / strategyVersionId / backtestRunId: ...

## 3. 样本口径（分母 = 预登记且到评价时点的决策周期）

| 项 | 数量 |
|---|---|
| linkedCount | ... |
| frameCount | ... |
| pendingDueCount | ... |
| notConfirmedCount | ... |
| sampleCount（分母） | ... |
| excludedCount | ... |
| nonFormalCount | ... |
| formalSampleCount | ... |
| reviewedCount | ... |
| openCount / noTradeCount / cancelledCount | ... |

## 4. 评估指标（EVAL_STD_V1；scope=REVIEWED_CYCLES）

| 指标 | 值 | 观察数 |
|---|---|---|
| netReturn | ... | ... |
| benchmarkReturn | ... | ... |
| excessReturn | ... | ... |
| winRate | ... | ... |
| profitFactor | ... | ... |
| maxDrawdown | ... | ... |
| avgMae / avgMfe | ... | ... |
| fees / feeRatio / turnover | ... | ... |
| totalNetPnl / avgNetPnl | ... | ... |
| stdNetReturn / stdExcessReturn | ... | ... |

## 5. 停止规则

<stopping 摘要：fired、triggered、maxDrawdown、observedLossStreak、effectiveWindowEnd>

## 6. 人工 vs 规则公平对照（描述性）

<status / checks / groups 计数与指标 / pairing 摘要（eligiblePairCount、mean/median diff、wins/losses/ties）/ 限制>

## 7. 限制与警告

- limitations: ...
- warnings: ...

## 8. 追溯

<refs（dataset/universe/strategy/backtest）；说明 samples 端点可按 decisionId 查逐决策证据；Decision 360 跳转>

## 免责声明

<disclaimer>
```

- 渲染规则：数值 `toPlainString()` 固定 6 位（或金额 2 位）；null → `—`；数组空 → `—`；布尔 `true/false`；不含 `reportId/generatedAt/generatedBy`（保证同 payload 同 markdown；若模板需要可只出现在 API 返回的 meta 里，不写入 markdown 正文）。
- **不得**出现禁用词（总体设计 §4.9）；测试扫描 `payload` JSON + markdown（`策略有效|验证通过|推荐买入|稳赚|保证收益|跑赢大盘`；disclaimer 已不含禁用词，全文扫描无需白名单）。

### 5.4 幂等、并发与事务（实现级流程）

```text
generate(experimentId, asOfDate, operator, requestId):
  // controller: permission QUANT_MANAGE + requireOperator; body must be {experimentId, asOfDate, requestId?}
  // 语法级校验（非空/格式/requestId≤64）→ 1000
  return writeGuard.withNaturalKeyLock("ev", experimentId + "|" + asOfDate, () -> {
    // 锁内：experiment 查询 + status 检查 + asOf 全部校验（§3.2）
    if (requestId != null) {
      ex = repo.findReportByRequestId(requestId);
      if (ex != null) {
        if (!sha256(canonical({experimentId, asOfDate, ruleVersion})).equals(ex.request_hash)) throw bad("REQUEST_ID_CONFLICT");
        return detail(ex) + {reused: true};             // 同 requestId 重试：永远返回原报告
      }
    }
    computed = compute(experiment, asOfDate);             // samples → counts → metrics → verdict → comparison → payload → hashes
    ex = repo.findReportByExperimentAndHash(experimentId, computed.reportHash);
    if (ex != null) return detail(ex) + {reused: true};    // 幂等：同数据同 asOf → 原报告
    reportId = "EV-" + yyyyMMdd(asOfDate) + "-" + randomHex8();
    insert quant_evaluation_report; batch insert quant_evaluation_sample;
    audit.insertAudit("QUANT_EVALUATION_REPORT_CREATE", operator, "EVALUATION_REPORT", reportId, detail≤500);
    return detail(new report) + {reused: false};
  });
```

- 锁：复用 `R2WriteGuard.withNaturalKeyLock("ev", experimentId + "|" + asOfDate, …)` → 锁名 `hakira:r2:mk:ev:<sha16>`，超时 2s → `CONCURRENT_EVALUATE_RETRY`（可重试）；锁跨事务提交；`inTransaction` 保证「报告 + 样本 + 审计」同事务。
- 锁异常/事务异常 → 全部回滚；不留半写报告；无部分样本行。
- `DuplicateKeyException`（锁失效/跨节点等兜底）：按 `requestId` 重读 → reused；否则按 `(experimentId, reportHash)` 重读 → reused；仍无 → `EVALUATION_INVARIANT_VIOLATION`。
- `requestHash = SHA-256(canonical({"experimentId":…,"asOfDate":"yyyy-MM-dd","ruleVersion":"EVAL_STD_V1"}))`；`requestId` 全局唯一（`uk_eval_request`）；`reused=true` 不写 audit、不写新行。
- **不可变**：没有 UPDATE/DELETE 路径（含 Mapper/Repository 无对应 SQL）；测试检查代码/表行在重复 GET 下不变。

---

## 六、API 契约（经 gateway 9000 → quant 9045）

### 6.1 通用约定

- 统一 `Result<T>`（`resultCode`/`errorCode`/`errorInfo`/`data`）；成功 `resultCode=0`；业务失败 `resultCode=1,errorCode=1000`，`errorInfo` 以稳定 reasonCode 开头（`REASON_CODE: 说明`）；权限文案沿用 `QuantPermission`。
- gateway 既有 `/quant/**` 路由覆盖 `/quant/research/evaluations/**`；不改 gateway/compose。
- GET/导出需 `X-User-Roles` 含 `QUANT_VIEW`；POST 需 `QUANT_MANAGE` + 非空 `X-User-Name`（trim 后 1..64，缺 → `MISSING_OPERATOR`）。
- 日期 `yyyy-MM-dd`（非法 → `INVALID_AS_OF_DATE`）；时间 ISO-8601 `+08:00`；空值 `null`（不写 0）；列表 `{items,total,limit,offset}`（`total` 为真 COUNT；默认 limit 20，最大 200；samples 默认 50，最大 200）；没有真实分页的端点不提供 offset。
- 未知 `reportId` 的 GET → 1000 `EVALUATION_NOT_FOUND`；列表无记录 → 200 + `items=[]` + `total=0`；未知 `experimentId` 的 POST → 1000 `EXPERIMENT_NOT_FOUND`。
- 数值序列化：`metrics` / `primaryMetricValue` 用 JSON number（BigDecimal 6 位，可被 `USE_BIG_DECIMAL_FOR_FLOATS` 读回）；金额字段（`fees`/`totalNetPnl`/`avgNetPnl` 等）建议 JSON number（2 位）或字符串统一由 API-DOCUMENT 定稿（TS 用 `number | string` 需同步契约测试）；`successCriteria.threshold` 固定为十进制字符串（同 3-08）。

### 6.2 端点总表

| 方法与路径 | 参数 / 请求 | 返回 data 要点 |
|---|---|---|
| `POST /quant/research/evaluations` | body `{experimentId, asOfDate, requestId?}`（只允许这三个键；`requestId` ≤64） | 报告详情（§5.1+meta）+ `reused`；状态 200（业务失败为 1000 Result） |
| `GET /quant/research/evaluations` | `experimentId?`, `conclusionLevel?`, `sampleStatus?`, `verdict?`, `asOfFrom?`, `asOfTo?`, `limit?`(默认 20 最大 200), `offset?` | `{items:[summary], total, limit, offset}`（generatedAt DESC, reportId DESC） |
| `GET /quant/research/evaluations/{reportId}` | — | 报告详情（payload 字段 + `reportId/reportHash/generatedBy/generatedAt/markdown`）；`reused` 不出现 |
| `GET /quant/research/evaluations/{reportId}/samples` | `source?`(RULE/MANUAL), `disposition?`, `excluded?`, `formalEligible?`, `inFormalSample?`, `inMetric?`, `limit?`(默认 50 最大 200), `offset?` | `{items:[sampleRow], total, limit, offset}`；按 `decision_date ASC, decision_id ASC` |
| `GET /quant/research/evaluations/{reportId}/export`（`format=json` 或 `format=markdown`，默认 markdown） | 非法 format → `INVALID_EXPORT_FORMAT` | 原始文件（不包 Result）：json=canonical payload / markdown=markdown 列；`Content-Disposition: attachment; filename="evaluation-<reportId>.json"` 或 `...md`；`Content-Type` 对应 |

- `GET list` 的 `experimentTitle` 由 `quant_experiment.title` join 得到（只读）。
- `verdict` 过滤值仅 FORMAL 有；`verdict=NONE` 不支持（传空）——实现时可将未知枚举 1000 `INVALID_EVALUATION_REQUEST`。

### 6.3 关键请求 / 响应示例

**POST 请求：**
```json
{"experimentId":"EXP-20261227-ac066181","asOfDate":"2026-12-28","requestId":"fe7-eval-20261228-0001"}
```

**POST/GET 详情（当前 dev 预期：EXPLORATORY，sampleCount 0；节点略去全量 counts/limitations）：**
```json
{
  "resultCode": 0, "errorCode": null, "errorInfo": null,
  "data": {
    "reportId": "EV-20261228-1a2b3c4d",
    "reportHash": "<sha256>",
    "schemaVersion": "r3-eval-v1",
    "ruleVersion": "EVAL_STD_V1",
    "experimentId": "EXP-20261227-ac066181",
    "experimentDefinitionHash": "<sha256>",
    "experiment": {"title":"PHASE3-08 E2E MA20 预登记","primaryMetric":"EXCESS_RETURN","successCriteria":{"operator":">=","threshold":"0"},"minSamples":30,"windowStartDate":"2026-12-21","windowEndDate":"2026-12-25","effectiveWindowEnd":"2026-12-25","registeredAt":"2026-12-27T21:55:47.894+08:00","exclusionRules":{"excludeBackfill":true,"excludeCancelled":true,"excludeManualOverride":false},"stoppingRules":{"stopAfterDate":null,"stopIfDrawdownExceeds":"0.2","stopIfLossStreak":null},"benchmark":{"benchmarkCode":"IDX-000300","methodVersion":"INDEX_CLOSE_V1"},"definitionHash":"<sha256>"},
    "asOfDate": "2026-12-28",
    "windowClosed": true,
    "conclusionLevel": "EXPLORATORY",
    "sampleStatus": "INSUFFICIENT_SAMPLE",
    "verdict": null, "verdictReason": null,
    "blockingReasons": ["INSUFFICIENT_SAMPLE"],
    "primaryMetric": "EXCESS_RETURN", "successCriteria": {"operator": ">=", "threshold": "0"},
    "minSamples": 30, "primaryMetricValue": null, "primaryMetricN": 0,
    "counts": {"linkedCount":0,"frameCount":0,"pendingDueCount":0,"notConfirmedCount":0,"sampleCount":0,"excludedCount":0,"afterExclusionCount":0,"nonFormalCount":0,"formalSampleCount":0,"reviewedCount":0,"openCount":0,"noTradeCount":0,"cancelledCount":0,"outOfFrameCount":0,"excludedByReason":{},"nonFormalByReason":{},"dispositionReasonCounts":{},"orderOutcomes":{"total":0,"filled":0,"partiallyFilled":0,"expired":0,"rejected":0,"cancelled":0,"new":0,"active":0,"other":0}},
    "metrics": {"definitionsVersion":"EVAL_STD_V1","scope":"REVIEWED_CYCLES","netReturn":null,"benchmarkReturn":null,"excessReturn":null,"winRate":null,"profitFactor":null,"maxDrawdown":null,"avgMae":null,"avgMfe":null,"fees":null,"feeRatio":null,"turnover":null,"totalNetPnl":null,"avgNetPnl":null,"stdNetReturn":null,"stdExcessReturn":null,"observations":{"netReturn":0,"benchmarkReturn":0,"excessReturn":0,"winRate":0,"profitFactor":0,"maxDrawdown":0,"avgMae":0,"avgMfe":0,"fees":0,"turnover":0,"feeRatio":0,"totalNetPnl":0,"avgNetPnl":0,"stdNetReturn":0,"stdExcessReturn":0}},
    "comparison": {"comparisonVersion":"MANUAL_VS_RULE_V1","status":"INSUFFICIENT","comparable":false,"reasons":["NO_COMPARISON_SAMPLES"],"checks":[],"groups":{"RULE":{"sampleCount":0,"reviewedCount":0,"formalSampleCount":0,"comparisonEligibleCount":0,"deviationCount":0,"metrics":null,"counts":{"linkedCount":0,"frameCount":0,"pendingDueCount":0,"notConfirmedCount":0,"sampleCount":0,"excludedCount":0,"afterExclusionCount":0,"nonFormalCount":0,"formalSampleCount":0,"reviewedCount":0,"openCount":0,"noTradeCount":0,"cancelledCount":0,"outOfFrameCount":0,"excludedByReason":{},"nonFormalByReason":{},"dispositionReasonCounts":{},"orderOutcomes":{"total":0,"filled":0,"partiallyFilled":0,"expired":0,"rejected":0,"cancelled":0,"new":0,"active":0,"other":0}}},"MANUAL":{"...":"同上（完整 counts 结构）"}},"pairing":{"rule":"SAME_DECISION_DATE_ACCOUNT_BUDGET_V1","eligiblePairCount":0,"ambiguousKeyCount":0,"unpairedRuleCount":0,"unpairedManualCount":0,"pairedNetReturnN":0,"pairedExcessReturnN":0,"meanNetReturnDiff":null,"medianNetReturnDiff":null,"meanExcessReturnDiff":null,"medianExcessReturnDiff":null,"manualWins":0,"ruleWins":0,"ties":0,"pairs":[]},"notes":["描述性对照，不构成人工/规则优劣结论，不做显著性检验。"]},
    "stopping": {"stopAfterDate":null,"effectiveWindowEnd":"2026-12-25","windowClosed":true,"stopIfDrawdownExceeds":0.2,"stopIfLossStreak":null,"fired":false,"triggered":[],"maxDrawdown":null,"observedLossStreak":0},
    "warnings": [{"code":"WINDOW_ENDED_BEFORE_REGISTRATION"},{"code":"SHORT_BACKTEST_WINDOW","message":"K<60"}],
    "limitations": ["SMALL_SAMPLE_NO_STATISTICAL_INFERENCE", "..."],
    "refs": {"experimentId":"EXP-20261227-ac066181","definitionHash":"<sha256>","datasetVersionId":"DSV-20261225-0001","universeSnapshotId":"US-20261225-fe0ed574d9b3","strategyVersionId":"SV-20261227-14c92968","backtestRunId":"BT-20261218-afed2d63","benchmarkCode":"IDX-000300","benchmarkMethodVersion":"INDEX_CLOSE_V1","benchmarkIndexCode":"000300","universeSnapshotItemCount":5215},
    "sampleDigest": "<sha256 of [] sample rows>",
    "disclaimer": "本报告按预登记口径给出评估结论或探索性描述，不构成投资建议；CRITERIA_MET 仅限该实验的窗口、样本与指标，不代表对未来收益的承诺，也不可外推。",
    "generatedBy": "admin", "generatedAt": "2026-12-28T10:00:00.000+08:00",
    "markdown": "# PHASE3-09 评估报告 · ...",
    "reused": false
  }
}
```

**列表 item：** `{reportId, experimentId, experimentTitle, asOfDate, conclusionLevel, sampleStatus, verdict, primaryMetric, primaryMetricValue, primaryMetricN, minSamples, sampleCount, formalSampleCount, reviewedCount, reportHash, generatedBy, generatedAt}`。
**samples item：** `{decisionId, decisionDate, accountId, source, disposition, dispositionReason, excluded, exclusionReasons, formalEligible, formalReasons, inFormalSample, inMetric, reviewId, reviewDate, netReturn, netPnl, benchmarkReturn, excessReturn, reviewBenchmarkReturn, mae, mfe, win, fees, buyAmount, sellAmount, totalBudget, pairKey}`。

### 6.4 错误 / 原因代码（稳定文案）

| reasonCode | 触发 |
|---|---|
| `MISSING_OPERATOR` | POST 缺 `X-User-Name`（trim 空） |
| `INVALID_EVALUATION_REQUEST` | body 非法：缺 experimentId/asOfDate、未知键、类型错、requestId>64、list 过滤值非法 |
| `EXPERIMENT_NOT_FOUND` / `EXPERIMENT_NOT_REGISTERED` | experiment 不存在 / status ≠ REGISTERED |
| `INVALID_AS_OF_DATE` | asOfDate 缺失或格式非法 |
| `AS_OF_NOT_TRADING_DAY` | `market_calendar.is_open != 1` 或日历无该日 |
| `AS_OF_IN_FUTURE` | `asOfDate > today`（Asia/Shanghai） |
| `AS_OF_BEFORE_REGISTRATION` | `asOfDate < DATE(registered_at)` |
| `AS_OF_BEFORE_WINDOW_START` | `asOfDate < window_start_date` |
| `CALENDAR_NOT_COVERED` | 需要 `nextTradingDay` 但日历缺下一交易日 |
| `EVALUATION_NOT_FOUND` | reportId 不存在（detail/samples/export） |
| `INVALID_EXPORT_FORMAT` | export format 非 json/markdown |
| `REQUEST_ID_CONFLICT` | 同 requestId 不同请求内容（requestHash 不同） |
| `CONCURRENT_EVALUATE_RETRY` | 自然键命名锁 2s 未获得（可重试） |
| `EVALUATION_INVARIANT_VIOLATION` | 内部对平/不变量断言失败（不落行；实现需告警） |
| `EVALUATION_HASH_MISMATCH` | 读回校验发现 payload 与 report_hash 不一致（内部） |
| 权限错误 | `QuantPermission` 既有文案（无 QUANT_VIEW / 无 QUANT_MANAGE） |

### 6.5 写语义、幂等、只读

- POST 业务失败返回 1000 且不落任何行（事务回滚）；成功 `resultCode=0`，新建 `reused=false`，复用 `reused=true`。
- 同 requestId 同 payload → 原报告；异 payload → `REQUEST_ID_CONFLICT`；重复 POST 同 (experimentId, asOfDate) 同数据 → 原报告 reused；新数据 → 新报告（旧报告不变）。
- 全部 GET/export 无副作用：不写 `audit_log`、不写表；导出为读取 `payload_json`/`markdown`/sample 行。
- 不提供 PUT/PATCH/DELETE；不提供「重新计算覆盖」端点。

---

## 七、权限、审计、并发与性能

### 7.1 权限矩阵（实现级）

| 动作 | 权限 | 说明 |
|---|---|---|
| GET list/detail/samples/export | `QUANT_VIEW` | 经 gateway JWT；无权限 → 1000（QuantPermission 文案） |
| POST 生成评估报告 | `QUANT_MANAGE` + 非空 `X-User-Name` | 缺操作人 → `MISSING_OPERATOR`；同事务 audit |
| 读 experiment/decision/review/universe/benchmark/index/calendar | 内部只读 | 不增加对外接口权限要求 |
| 新权限码 / RBAC | 无 | ADMIN 已有 QUANT_VIEW/QUANT_MANAGE |

### 7.2 审计（实现级）

- operation `QUANT_EVALUATION_REPORT_CREATE`；entity_type `EVALUATION_REPORT`；entity_id = `reportId`；operator = `X-User-Name`；detail ≤500 字：`experimentId=…; asOfDate=…; conclusionLevel=…; sampleStatus=…; sampleCount=…; formalSampleCount=…; reviewedCount=…; reportHashPrefix=…`（超长截断；不含敏感/大字段）。
- 仅**新建**报告写一条；`reused=true` 不写；GET/export 不写。审计与报告/样本同事务：插入失败 → 整体回滚。
- `ResearchAuditRepository.insertAudit(...)` 复用（若 3-09 使用另一 Repository 同样写入 `audit_log` 的同列）。

### 7.3 并发与锁（实现级）

- 锁 kind `ev`，key `experimentId + "|" + asOfDate`；`R2WriteGuard.withNaturalKeyLock`（独立连接 GET_LOCK 2s、跨事务提交、finally RELEASE_LOCK）；超时 → `CONCURRENT_EVALUATE_RETRY`（可重试）。
- 锁内重查 requestId → 查 (experiment, reportHash) → 插入；`DuplicateKeyException` 兜底重读（requestId 优先，其次 hash）→ reused；无法解析 → `EVALUATION_INVARIANT_VIOLATION`。
- 潜在锁顺序：与 3-08 的 `mk:*` 锁互不交叉（本阶段只读 3-08 数据，不取 3-08 锁）；不存在「先拿 3-08 锁再拿 ev 锁」的路径。
- 同 experiment 不同 asOf 可并行（不同锁）；各自报告独立。

### 7.4 查询/性能（实现建议）

- `list`：`SELECT … FROM quant_evaluation_report WHERE … ORDER BY generated_at DESC, report_id DESC LIMIT ? OFFSET ?` + `COUNT(*)`；`experimentTitle` join `quant_experiment`（按 experiment_id）。
- `samples`：`SELECT … FROM quant_evaluation_sample WHERE report_id=? [AND filters] ORDER BY decision_date, decision_id LIMIT ? OFFSET ?` + COUNT；用 `idx_eval_sample_disp (report_id, disposition, source)`；`inMetric` 等过滤可加列（v1 无索引，数据量小）。
- `detail`：一条 report 行；`markdown`/`payload_json` 为大字段，`list` 不选它们（只选 summary 列）。
- 生成：决策/订单/成交/review 查询以 `decision_id IN (...)`（每批 ≤500），避免 N+1；index close 批量 `IN (dates)`；`quant_benchmark` 单行；`universe items` 一次查询。
- 时间预算（未验）：20–200 个决策周期应在亚秒~秒级；无外部 IO（除 MySQL）；不调用 Spark/HTTP。

---

## 八、FE-7 契约（Kimi 实现）

### 8.1 TS 视图模型（字段以 §5/§6 为准）

```ts
export type R3ConclusionLevel = "EXPLORATORY" | "FORMAL";
export type R3SampleStatus = "WINDOW_OPEN" | "INSUFFICIENT_SAMPLE" | "INSUFFICIENT_PRIMARY_METRIC" | "STOPPED_BEFORE_THRESHOLD" | "READY";
export type R3Verdict = "CRITERIA_MET" | "CRITERIA_NOT_MET" | "STOPPED_BY_RULE" | "INCONCLUSIVE";
export type R3PrimaryMetric = "NET_RETURN" | "EXCESS_RETURN" | "MAX_DRAWDOWN" | "WIN_RATE" | "PROFIT_FACTOR";
export type R3Source = "RULE" | "MANUAL";
export type R3Disposition = "REVIEWED" | "OPEN" | "NO_TRADE" | "CANCELLED";

export interface R3Warning { code: string; message?: string; capturedAt?: string; count?: number; [k: string]: unknown }
export interface R3SuccessCriteria { operator: ">=" | ">" | "<=" | "<"; threshold: string }

export interface R3EvaluationObservations {
  netReturn: number; benchmarkReturn: number; excessReturn: number; winRate: number; profitFactor: number;
  maxDrawdown: number; avgMae: number; avgMfe: number; fees: number; turnover: number; feeRatio: number;
  totalNetPnl: number; avgNetPnl: number; stdNetReturn: number; stdExcessReturn: number;
}
export interface R3EvaluationMetrics {
  definitionsVersion: "EVAL_STD_V1"; scope: "REVIEWED_CYCLES";
  netReturn: number | null; benchmarkReturn: number | null; excessReturn: number | null;
  winRate: number | null; profitFactor: number | null; maxDrawdown: number | null;
  avgMae: number | null; avgMfe: number | null; fees: number | null; turnover: number | null;
  feeRatio: number | null; totalNetPnl: number | null; avgNetPnl: number | null;
  stdNetReturn: number | null; stdExcessReturn: number | null; observations: R3EvaluationObservations;
}
export interface R3OrderOutcomes { total: number; filled: number; partiallyFilled: number; expired: number;
  rejected: number; cancelled: number; new: number; active: number; other: number }
export interface R3EvaluationCounts {
  linkedCount: number; frameCount: number; pendingDueCount: number; notConfirmedCount: number;
  sampleCount: number; excludedCount: number; excludedByReason: Record<string, number>;
  afterExclusionCount: number; nonFormalCount: number; nonFormalByReason: Record<string, number>;
  formalSampleCount: number; reviewedCount: number; openCount: number; noTradeCount: number; cancelledCount: number;
  outOfFrameCount: number; dispositionReasonCounts: Record<string, number>; orderOutcomes: R3OrderOutcomes;
}
export interface R3FairnessCheck { code: string; status: "PASS" | "FAIL" | "UNKNOWN"; detail: string }
export interface R3GroupMetrics {
  counts: R3EvaluationCounts;
  sampleCount: number; reviewedCount: number; formalSampleCount: number; comparisonEligibleCount: number;
  deviationCount: number; metrics: R3EvaluationMetrics | null;
}
export interface R3PairedDiff {
  decisionDate: string; accountId: string | null; totalBudget: string;
  ruleDecisionId: string; manualDecisionId: string;
  ruleNetReturn: number | null; manualNetReturn: number | null; netReturnDiff: number | null;
  ruleExcessReturn: number | null; manualExcessReturn: number | null; excessReturnDiff: number | null;
}
export interface R3EvaluationComparison {
  comparisonVersion: "MANUAL_VS_RULE_V1";
  status: "COMPARABLE" | "DESCRIPTIVE_ONLY" | "INSUFFICIENT" | "NOT_COMPARABLE";
  comparable: boolean; reasons: string[];
  excludedFromComparison: { decisionId: string; source: R3Source; reason: string }[];
  checks: R3FairnessCheck[];
  groups: { RULE: R3GroupMetrics; MANUAL: R3GroupMetrics };
  pairing: { rule: "SAME_DECISION_DATE_ACCOUNT_BUDGET_V1"; eligiblePairCount: number; ambiguousKeyCount: number;
    unpairedRuleCount: number; unpairedManualCount: number; pairedNetReturnN: number; pairedExcessReturnN: number;
    meanNetReturnDiff: number | null; medianNetReturnDiff: number | null;
    meanExcessReturnDiff: number | null; medianExcessReturnDiff: number | null;
    manualWins: number; ruleWins: number; ties: number; pairs: R3PairedDiff[] };
  notes: string[];
}
export interface R3EvaluationStopping {
  stopAfterDate: string | null; effectiveWindowEnd: string; windowClosed: boolean;
  stopIfDrawdownExceeds: number | null; stopIfLossStreak: number | null;
  fired: boolean; triggered: string[]; maxDrawdown: number | null; observedLossStreak: number;
}
export interface R3EvaluationRefs {
  experimentId: string; definitionHash: string; datasetVersionId: string; universeSnapshotId: string;
  strategyVersionId: string; backtestRunId: string | null; benchmarkCode: string | null;
  benchmarkMethodVersion: string | null; benchmarkIndexCode: string | null; universeSnapshotItemCount: number | null;
}
export interface R3ExperimentSnapshot {
  experimentId: string; experimentGroupId: string; versionNo: number; title: string; hypothesis: string;
  falsificationCondition: string; primaryMetric: R3PrimaryMetric; successCriteria: R3SuccessCriteria;
  minSamples: number; sampleUnit: "DECISION_CYCLE"; windowStartDate: string; windowEndDate: string;
  effectiveWindowEnd: string;
  exclusionRules: { excludeBackfill: boolean; excludeCancelled: boolean; excludeManualOverride: boolean };
  stoppingRules: { stopAfterDate: string | null; stopIfDrawdownExceeds: number | string | null; stopIfLossStreak: number | null };
  benchmark: Record<string, unknown> | null; registeredAt: string; registeredBy: string; definitionHash: string;
}
export interface R3EvaluationReport {
  reportId: string; reportHash: string; schemaVersion: "r3-eval-v1"; ruleVersion: "EVAL_STD_V1";
  experimentId: string; experimentDefinitionHash: string; experiment: R3ExperimentSnapshot;
  asOfDate: string; windowClosed: boolean;
  conclusionLevel: R3ConclusionLevel; sampleStatus: R3SampleStatus; verdict: R3Verdict | null;
  verdictReason: string | null; blockingReasons: string[];
  primaryMetric: R3PrimaryMetric; successCriteria: R3SuccessCriteria;
  minSamples: number; primaryMetricValue: number | null; primaryMetricN: number;
  counts: R3EvaluationCounts; metrics: R3EvaluationMetrics; comparison: R3EvaluationComparison;
  stopping: R3EvaluationStopping; warnings: R3Warning[]; limitations: string[]; refs: R3EvaluationRefs;
  sampleDigest: string; disclaimer: string;
  generatedBy: string; generatedAt: string; markdown?: string | null; reused?: boolean;
}
export interface R3EvaluationSummary {
  reportId: string; experimentId: string; experimentTitle: string; asOfDate: string;
  conclusionLevel: R3ConclusionLevel; sampleStatus: R3SampleStatus; verdict: R3Verdict | null;
  primaryMetric: R3PrimaryMetric; primaryMetricValue: number | null; primaryMetricN: number; minSamples: number;
  sampleCount: number; formalSampleCount: number; reviewedCount: number; reportHash: string;
  generatedBy: string; generatedAt: string;
}
export interface R3EvaluationSample {
  decisionId: string; decisionDate: string; accountId: string | null; source: R3Source;
  disposition: R3Disposition; dispositionReason: string | null;
  excluded: boolean; exclusionReasons: string[]; formalEligible: boolean; formalReasons: string[];
  inFormalSample: boolean; inMetric: boolean; reviewId: string | null; reviewDate: string | null;
  netReturn: number | null; netPnl: number | null; benchmarkReturn: number | null; excessReturn: number | null;
  reviewBenchmarkReturn: number | null; mae: number | null; mfe: number | null; win: boolean | null;
  fees: number | null; buyAmount: number | null; sellAmount: number | null; totalBudget: number;
  pairKey: string | null;
}
```

### 8.2 页面最小字段与行为

| 工作区 | 必须展示 / 行为 | 数据来源 |
|---|---|---|
| 实验详情 → 评估报告标签/卡片 | 该实验的评估历史（asOfDate、conclusionLevel、sampleStatus、verdict、sampleCount/formalSampleCount/reviewedCount、generatedAt；按 generatedAt 倒序）；「生成评估快照」：选 asOfDate（交易日）→ POST → 显示新/复用报告；生成中 loading；失败展示 errorInfo（reasonCode 原样）；不可编辑、不可删除；`reused=true` 提示「复用既有报告（数据未变）」 | `GET/POST /quant/research/evaluations` |
| 报告详情 · 结论等级 | **主视觉 = conclusionLevel**：EXPLORATORY 用中性/警示非绿色、显著文字「探索性，无正式结论」+ blockingReasons；FORMAL 显示 verdict 与限定文案「达到预登记成功标准（仅限本实验窗口与样本）」/「未达到预登记成功标准」/「因预登记停止规则停止」/「无法判定」；`verdictReason` 原样；**不显示**「验证通过 / 策略有效 / 推荐买入」；disclaimer 常显 | detail |
| 样本口径 | counts 漏斗（linked → frame → pendingDue/notConfirmed → sample → excluded → nonFormal → formal → reviewed/open/noTrade/cancelled）；excludedByReason/nonFormalByReason/dispositionReasonCounts/orderOutcomes；reviewedCount 是子集（不画成 100% 分母）；`outOfFrameCount` 说明；samples 表（分页、按 disposition/source/excluded/formalEligible/inFormalSample/inMetric 过滤）；每行 `decisionId` 链接 FE-5 Decision 360 | detail.counts + `/samples` |
| 指标 | 固定表：netReturn, benchmarkReturn, excessReturn, winRate, profitFactor, maxDrawdown, avgMae, avgMfe, fees, turnover + feeRatio/totalNetPnl/avgNetPnl/stdNetReturn/stdExcessReturn；**每项显示 n = `observations[*]`（15 个 key 全覆盖，含 fees/turnover/feeRatio/totalNetPnl/avgNetPnl/stdNetReturn/stdExcessReturn；无亏损 PF=null 但 n=reviewedCount）**；null 显示「—」（不写 0）；`definitionsVersion/scope` 可见；`turnover` 标注「预算口径单边换手」；`maxDrawdown` 标注「复合周期序列」 | detail.metrics |
| 停止规则 / 限制 / 警告 | stopping（fired、triggered、maxDrawdown、observedLossStreak、effectiveWindowEnd、windowClosed）；warnings 原样（带 code/message/count）；limitations 原样（含实验来源）；不得折叠隐藏 | detail |
| 人工 vs 规则对照 | status 标签（COMPARABLE/DESCRIPTIVE_ONLY/INSUFFICIENT/NOT_COMPARABLE）+ reasons；checks 表（PASS/FAIL/UNKNOWN + detail 可验证依据）；**两组完整 counts（与报告 counts 同结构，含 excluded/nonFormal/open/noTrade/cancelled）** 与 metrics；pairing（eligiblePairCount、ambiguous、unpaired、mean/median diff、wins/losses/ties、pairs 表）；显著显示「描述性对照，无优劣/显著性结论」；`excludedFromComparison` 计数与原因 | detail.comparison |
| 导出 | 「导出 Markdown」「导出 JSON」按钮 → `GET .../export`（下载）；不提供 PDF/Excel/CSV 按钮 | `/export` |
| 跨页链接 | 实验 → 3-08 实验详情/回测；dataset/universe/strategy/backtest → 既有 FE-7 页；decisionId → FE-5 Decision 360（订单/成交/凭证）；不新建 Decision 360 副本；数据异常可跳 FE-6 | refs |

### 8.3 交互与硬约束

- 前端**不**重算指标、配对、diff、样本计数；只展示后端字段。
- EXPLORATORY 主视觉必须与 FORMAL 明显区分（颜色/文案/图标不能把 EXPLORATORY 标「通过」）；FORMAL 的 CRITERIA_MET 必须带「仅限本实验窗口与样本」限定，禁止等号「策略有效」。
- 空态：无报告 → 说明「尚无评估快照，可按交易日生成（需要 QUANT_MANAGE）」；无样本 → 展示 counts=0 与 blockingReasons；错误 → 展示 errorInfo + 重试（GET 可重试；POST 重试安全，幂等）。
- 真实分页：list/samples 用 `total/limit/offset`；不存在分页的端点不显示分页；不伪造 total。
- 写按钮仅 `canManage`（QUANT_MANAGE）可见/可用；缺 X-User-Name 不会由前端伪造；401 走既有登录处理。
- 日期/金额/状态沿用既有 `formatDate`/`formatAmount`/`StatusTag`/`MoneyText` 组件（3-06/3-08 已用风格）；比率 6 位显示统一。

### 8.4 只读 E2E 与测试边界（Kimi）

- 只读 E2E：进入评估报告列表/详情（若已有报告）或空态；断言展示字段与 `GET` 响应一致（conclusionLevel/sampleStatus/verdict/counts/metrics，**含每项指标的 observations n**）；切换 samples 过滤/分页；打开导出（文件下载可接受，检查状态 200）；不调用 POST；不生成新报告。
- 不得直连下游/数据库；无 console/page error；不破坏既有 3-07/3-08 页面与旧 3-01/3-06/3-08 E2E。
- 类型：Lead 更新 API-DOCUMENT/OpenAPI 后 Kimi 跑 `npm run typegen`（不手改生成物）；`R3ContractTest`（后端 JSON 键）与 TS 接口字段对拍（同 `R2DetailContractTest` 做法）。
- 真实写验收（生成报告）需单独授权；自动化只用只读 + fixture 单测；测试报告由 Lead/Kimi 后置（不新建占位）。

---

## 九、计算位置、作业与 PHASE3-10（A3）衔接

### 9.1 计算位置与实现步骤（建议）

1. `EvaluationController.generate(...)`：`manage(roles, operator)` → 校验 body → `EvaluationReportService.generate(experimentId, asOfDate, operator, requestId)` → `Result.returnSuccess(detail)`。
2. `EvaluationReportService.generate`：`R2WriteGuard.withNaturalKeyLock("ev", experimentId+"|"+asOfDate, …)` → 校验（§3.2）→ 读入（§3.1）→ `EvaluationSampleBuilder.build` → `EvaluationMetricsCalculator.compute` → `EvaluationVerdictResolver.resolve` → `EvaluationComparisonCalculator.compute` → payload/hash/markdown → 幂等查重 → insert report + samples + audit → detail。
3. GET 方法：`list/get/samples/export` 只读（不拿锁、不写）。
4. 纯函数单元（SampleBuilder/Metrics/Verdict/Comparison/Hasher）不依赖 Spring，可直接单测；Repository 用 `JdbcTemplate`（参考 `R2Repository` 风格）；Clock 注入。

### 9.2 A3（PHASE3-10）调用契约（与总体设计 §8.1 一致；双方文档互指）

- **入口**：`POST /quant/research/evaluations`（gateway 9000 → quant 9045；`X-User-Roles: QUANT_MANAGE`，`X-User-Name` 非空）；body `{experimentId, asOfDate, requestId?}`（`asOfDate=tradeDate`，必须交易日）。服务方法 `EvaluationReportService.generate(String experimentId, LocalDate asOfDate, String operator, String requestId)`。
- **返回**：报告详情（§5.1 + meta）；A3 使用 `reportId, reportHash, conclusionLevel, sampleStatus, verdict, verdictReason, stopping.fired, counts.sampleCount/formalSampleCount/reviewedCount`。
- **幂等**：同 `(experimentId, asOfDate, 数据, EVAL_STD_V1)` → 同 reportHash → `reused=true` 原报告（重试安全）；新数据 → 新报告；可选 requestId（≤64，建议 `a3-<tradeDate>-<sha16(runId:attempt)>`）；同 requestId 异 payload → `REQUEST_ID_CONFLICT`。没有 `(experimentId, asOfDate)` 唯一约束。
- **A3 不传 run/attempt/gate 清单**：3-09 不读 `quant_daily_*`；正式资格由 3-09 按 F-01–F-08 独立重算（含 `confirmed_at` 与订单 `create_time` ≤ 执行日 09:30）；A3 的 gate 应与 F-01–F-08 同口径；A3 在自己的 ledger 记录 reportId/reportHash。
- **触发建议**：每交易日收盘数据补齐后，对每个 REGISTERED 实验（`tradeDate ≥ DATE(registered_at)` 且 ≥ windowStartDate）调用一次；`WINDOW_OPEN`/`EXPLORATORY` 是 HTTP 200 正常结果，不是错误。
- **停止**：A3 读到 `stopping.fired=true` 后停止为该实验新增样本/确认（3-09 不自动停单/确认）。
- **错误**：`CONCURRENT_EVALUATE_RETRY` 可重试；其余 1000 不重试、记录原因；HTTP 5xx 的重试/告警归 A3。3-09 不建调度/重试/账本。
- **边界**：A3 不改 EVAL_STD_V1、不跳预登记、不把 EXPLORATORY 当正式结论；3-09 不写 A3 的 pipeline/ledger。

### 9.3 运维/配置/健康/回退

- 无新配置项（最多只读上限，如无必要不加）；无新 Compose 服务；无新权限码；无新 Kafka 主题；Spark profile 不需要。
- healthcheck：v1 不改；若实现新增只读检查（新表缺 → WARN、无评估数据 → WARN），不得影响既有检查与 17 容器。
- 回退：停用 `/quant/research/evaluations/**`；不 DROP 新表；旧 `/quant/**`、`/quant/research/**` 不受影响。若代码回退，已落报告仍只读（表保留）。

---

## 十、测试设计与验收命令

### 10.1 单元 / 集成测试清单（建议类名；实现后按此建）

| 测试类（建议） | 覆盖 | AC |
|---|---|---|
| `EvaluationSampleBuilderTest` | frame 条件、due、notConfirmed、outOfFrame、disposition/asOf（review_date>asOf → REVIEW_PENDING；cancelled_at>asOfEnd；fills/orders as-of；**asOfOrderStatus：updated_at≤asOfEnd、as-of 后成交/撤单/过期、ORDER_EXECUTED 事件、filledAsOf≠filled_qty 的 INCONSISTENT**）、`orderOutcomes` 用 as-of 状态、排除规则、F-01–F-08 每个负例与组合（含 frozen_at>asOfEnd / 跨日 confirm） | AC-02～05 |
| `EvaluationCountsTest` | counts 字段、首因计数、四条对平恒等式、`reviewedCount ≤ formalSampleCount ≤ sampleCount`、orderOutcomes | AC-02/04/05 |
| `EvaluationBenchmarkTest` | 基准解析（缺省/未解析/非 INDEX/方法不符）、逐周期 8→6 位公式与 3-06 对拍、缺 close→null、**c0≤0 / c1≤0 边界**、`REVIEW_BENCHMARK_BASIS_DIFFERS`、observations 减少 | AC-09 |
| `EvaluationMetricsCalculatorTest` | §4.2 手算 fixture 全套断言；空/退化矩阵（reviewedCount=0/1、无亏损 profitFactor=null、部分 null、全 0）；**observations 15 key 完整（profitFactor/winRate=reviewedCount、PF=null 时 n 不变等）**；maxDrawdown 顺序/复合；std | AC-07/08 |
| `EvaluationVerdictResolverTest` | WINDOW_OPEN / INSUFFICIENT_SAMPLE / INSUFFICIENT_PRIMARY_METRIC / STOPPED_BEFORE_THRESHOLD / READY；blockingReasons 顺序；verdict 4 枚举；operators 边界（等于阈值）；5 个 primaryMetric 映射；verdictReason 模板；EXPLORATORY⇒verdict null | AC-06/07 |
| `EvaluationStoppingRulesTest` | stopAfterDate 截断 effectiveWindowEnd；maxDrawdown>阈值触发（严格大于）；loss streak 尾部计数/中断；触发且达标 → STOPPED_BY_RULE；触发且不足 → STOPPED_BEFORE_THRESHOLD；未触发不影响 verdict | AC-12 |
| `EvaluationComparisonCalculatorTest` | universe 过滤与剔除计数；**groups[g].counts 完整漏斗 + RULE+MANUAL=报告 counts 对平**；配对键 1+1 成对/0 或≥2 不成对/单侧计数；diff 均值/中位/胜平负；checks 状态与 detail 依据；status 枚举；无 verdict；**PF=null → READY+INCONCLUSIVE** | AC-13 |
| `EvaluationReportHasherTest` | canonical payload、sampleDigest、reportHash 稳定性；字段变化→hash 变化；markdown 同 payload 同文本；禁用词扫描 | AC-10/19 |
| `EvaluationReportServiceTest` | generate：新建/reused；同 requestId 同/异 payload；新 review → 新报告；旧报告行不变；审计只在新报告；锁超时映射 | AC-11/14/18 |
| `EvaluationControllerTest` | 路由、权限（QUANT_VIEW/QUANT_MANAGE）、MISSING_OPERATOR、body 校验、错误码、list/samples 过滤分页、export headers/format；GET 不写 | AC-14/15 |
| `R3ContractTest` | 后端 detail/list/samples JSON 键与 TS 接口字段对拍（同 `R2DetailContractTest`）；`warnings`/`limitations`/`comparison`/`stopping` 始终存在；空数组而非缺键；**observations 15 个 key 完整**；**groups[g].counts 字段完整**；`checks[].detail` 必填 | AC-16 |
| SQL/迁移测试（临时 schema） | phase46 连跑两次；表/索引；旧表基线（行数/checksum）；as-of/过滤 SQL 断言（可参考 `R2…SqlTest` 写法） | AC-01/17 |

**Fixture 建议**：最小实验（`window=[2026-01-05,2026-01-20]`、`registered_at=2026-01-06 10:00`、`minSamples=2/3`、`primaryMetric=EXCESS_RETURN`、criteria `>=0`）+ 手工构造 decisions/reviews/orders/fills/snapshot/audit；使用固定 Clock；每个 AC 独立一套 fixture，避免互相污染（AC-02～12 用内存对象，AC-01/17/20 用临时 schema/只读 dev）。

### 10.2 AC-01～AC-20 验证方式（实现后执行；当前全部未验）

| AC | 验证方式 / 关键断言 |
|---|---|
| 01 | 临时 schema 跑 `phase46_evaluation_report.sql` 两次 → 无错；`SHOW TABLES`/`SHOW INDEX` 断言 2 表与索引；旧表行数/checksum 前后相等。 |
| 02 | `EvaluationSampleBuilderTest` fixture：断言 frame/pendingDue/notConfirmed/sampleCount 与四条对平；`reviewedCount` 是子集。 |
| 03 | 同测试：review_date>asOf→OPEN/REVIEW_PENDING；cancelled_at>asOfEnd 不 CANCELLED；fills/orders 仅 ≤asOf；no-order → NO_TRADE/NO_LINKED_ORDERS；全终态零成交 → ORDERS_TERMINAL_NO_FILL；有成交未复盘 → POSITION_OPEN；有在途 → ORDERS_ACTIVE；**as-of 订单状态**：`create_time > asOfEnd` 不入订单集合；`updated_at≤asOfEnd` 用当前 status；`updated_at>asOfEnd` 用 as-of fills + ORDER_CANCELLED/ORDER_EXECUTED 派生（asOf 后成交→NEW/PARTIALLY_FILLED；asOf 后 cancel/expire 不按终态）；`orderOutcomes` 同口径；filledAsOf≠filled_qty → INCONSISTENT。 |
| 04 | 同测试：三个 exclusion 开关组合；最新 audit 的 DEVIATION（≤asOfEnd）才排除；`excludedByReason` 首因之和 = excludedCount；sampleCount 不变；样本行仍在。 |
| 05 | `EvaluationSampleBuilderTest` F-01–F-08 各负例：`formalReasons` 对应、`nonFormalCount` 增、`inFormalSample=false`、`inMetric=false`；零订单 NO_TRADE 且 F-01–F-04 过 → formalEligible=true；**F-03 负例 frozen_at 为空/`>asOfEnd` → SNAPSHOT_NOT_FROZEN / SNAPSHOT_FROZEN_AFTER_ASOF**；**跨日 confirm**：decision_date=D，confirm D+2（写 confirmed_at/frozen_at）；asOf=D+1 → due 但 notConfirmed；asOf=D+2 → 入样但 F-04 CONFIRMED_AFTER_EXECUTION_OPEN；另 confirmed_at≤asOfEnd 但 frozen_at>asOfEnd 的不一致夹具 → SNAPSHOT_FROZEN_AFTER_ASOF。 |
| 06 | `EvaluationVerdictResolverTest`：三门槛依次不满足 → 三个非 READY 状态 + blocking；READY 才 FORMAL；EXPLORATORY verdict null；window open 优先。 |
| 07 | 同测试：4 operator 的 equality 边界；5 primaryMetric 映射；CRITERIA_MET/NOT_MET 双向；null → INCONCLUSIVE；**PROFIT_FACTOR 无亏损（value=null、observations.profitFactor=reviewedCount≥minSamples）→ READY+INCONCLUSIVE（不是 EXPLORATORY）**；winRate=0 数值比较；reason 模板；禁用词扫描。 |
| 08 | `EvaluationMetricsCalculatorTest` §4.2 fixture 全部数值与 observations（**15 key 完整**；winRate/profitFactor n=reviewedCount；fees/turnover/feeRatio/totalNetPnl/avgNetPnl n=reviewedCount；无亏损 PF=null 时 n 不变）；空/退化矩阵；maxDrawdown 手算；std。 |
| 09 | `EvaluationBenchmarkTest`：①实验基准 905 → 用 905 重算、不采用 review 的 300；②缺 close → null、obs 减；**c0≤0 与 c1≤0 分别→ null（valid close 双侧判定）**；③benchmark null → 默认 300 + warning；④未解析 → obs 0 → EXCESS_RETURN 主指标 INSUFFICIENT_PRIMARY_METRIC；⑤空/无亏损等边界；⑥同 300 时与 review.benchmark_return 逐位一致（diff=0）。 |
| 10 | `EvaluationReportHasherTest`/Service：≤asOf 才入；**asOf 后的 ops/updated_at 不改变 as-of 状态；create_time > asOfEnd 不入 as-of 订单集合**；asOf 校验错误码；同数据同 asOf → 同 hash/reused；新增数据 → 新报告、旧报告不变。 |
| 11 | `EvaluationReportServiceTest` + 并发（2 线程/或 mock 锁）：reused；requestId 冲突；并发仅 1 报告；新 review 新报告；DuplicateKey 重读。 |
| 12 | `EvaluationStoppingRulesTest`：stopAfterDate 截断/窗口关闭；drawdown、streak 边界（= 不触发、> 触发）；STOPPED_BY_RULE 优先于 CRITERIA_MET；STOPPED_BEFORE_THRESHOLD；未设规则不触发。 |
| 13 | `EvaluationComparisonCalculatorTest`：**groups[g].counts 完整（含 excluded/nonFormal/open/noTrade/cancelled），RULE+MANUAL=报告 counts 逐字段**；universe 剔除计数；配对 1+1/歧义/单侧；diff/median/胜平负手算；checks detail 可验证依据 / status 四枚举；无 verdict 字段。 |
| 14 | `EvaluationControllerTest`：权限/缺操作人/audit mock 调用参数；service 写白名单（仅 3 类）；GET 无写；审计字段。 |
| 15 | 同测试：错误码矩阵（未知 experiment、非 REGISTERED（mock）、非法 asOf 各码）；列表过滤/真分页；samples 过滤/排序；export JSON/MD 头与内容；非法 format；未知 body key。 |
| 16 | `R3ContractTest` + Kimi 页面/E2E：字段一致；**observations 15 key 完整且每项 n 显示一致**；EXPLORATORY 主视觉；counts 对平；空值「—」；无禁用词；只读 E2E 无写请求/无 console error。 |
| 17 | 回归：量化模块全测试、旧 E2E；`quant_research_report` DESCRIPTIVE_ONLY 断言；17 容器/healthcheck；`ci-local`、`doc-lint`。 |
| 18 | `EvaluationReportServiceTest`：重复 asOf 调用复用；无调度代码（代码检查）；`stopping.fired` 可被读取（契约测试）；A3 边界仅文档+契约（3-10 实现时验证）。 |
| 19 | `EvaluationReportHasherTest`：重算 reportHash/sampleDigest；markdown 重渲染一致；禁用词扫描；disclaimer 存在。 |
| 20 | dev 只读（需写授权）：**2026-12-27（周日）真实 Clock 下 asOf=2026-12-28 → AS_OF_IN_FUTURE（不得成功）；自 2026-12-28 起可执行，或测试注入 Clock=2026-12-28（及以后交易日）**；执行后 → EXPLORATORY / INSUFFICIENT_SAMPLE / sampleCount=0 / verdict null / warning WINDOW_ENDED_BEFORE_REGISTRATION；GET list/detail/samples/export 可用；旧行数不变。无授权时仅做 GET 空态、权限拒绝与 AS_OF_IN_FUTURE 校验。 |

### 10.3 回归与门禁命令（示例；以仓库实际脚本为准）

```bash
# 量化/后端单测（含新增 Evaluation*Test、R3ContractTest）
mvn -pl hakira-ledger-quant -am test
# 如仓库有统一本地门禁（3-08 记录）：
bash scripts/ci-local.sh --no-smoke
# 文档 lint（INDEX 未登记由 Lead 收口；本阶段应仅有预期 warning）
bash scripts/doc-lint.sh
# 运行环境健康检查（只读；不改 compose 服务数，仍 17 容器）
python3 scripts/docker-healthcheck.py
# 迁移演练（临时 schema；不要对 dev 盲跑；由实现/Lead 执行）
#   mysql ... < file/phase46_evaluation_report.sql   (两次，第二次无错)
```

- 回归基线：`quant_decision` 2、`quant_decision_review` 1、`quant_experiment` 1、`quant_decision_snapshot` 0、`trade_order.decision_id` 非空 0 等保持（除非授权写测试数据）；旧 3-06/3-08 API 行为不变。
- 前端四步（Kimi，实现后）：`npm run typecheck` → `npm run test:unit` → `npm run build` → `npm run test:e2e`（复用 5173、只读 E2E 不写）。

### 10.4 本轮未验（与总体设计 §12.2 一致）

- v1.1 仅为设计：**AC-01～20 全部未验**，无实现/测试报告；不得在评审中标 PASS。
- 正式 FORMAL 路径仅能由 fixture 验证（当前 dev 无正式样本）；真实前瞻样本需时间积累（W20 前不足属正常）。
- 基准重算、index bar 覆盖、缺失行为、对照配对、锁并发、迁移幂等均未实测。
- FE-7 页面/typegen/E2E 未实现；3-10 对 `stopping.fired` 的执行在 3-10 设计中验证。

---

## 十一、实施顺序、W13–W14 拆分、回退与风险

**前置/依赖**：3-06/3-08 已实现（phase43/45 已落 dev）；3-07 的 `quant_benchmark`/`quant_universe_snapshot_item` 在 dev。实现须待评审通过 + Lead 开工确认；迁移文件名由 Lead 分配。

| 步 | 工作 | 依赖 | 产出 / AC |
|---|---|---|---|
| 1 | 评审冻结（总体 + 详设）；迁移草案 + 临时 schema 连跑两次 | 设计通过 | AC-01 |
| 2 | `EvaluationRepository` 输入查询 + `EvaluationSampleBuilder`（frame/due/disposition/exclusion/formal F-01–F-08）+ counts | 1 | AC-02～05 |
| 3 | `EvaluationMetricsCalculator` + `EvaluationBenchmarkTest`（EVAL_STD_V1、benchmark 重算、observations） | 2 | AC-08/09 |
| 4 | `EvaluationVerdictResolver` + `EvaluationStoppingRulesTest`（状态机、停止规则） | 2,3 | AC-06/07/12 |
| 5 | payload/canonical/sampleDigest/reportHash/markdown + 持久化 + 幂等/锁 + `EvaluationReportService` + API（POST/list/detail/samples） | 2–4 | AC-10/11/14/15/19 |
| 6 | `EvaluationComparisonCalculator` + export + 权限/审计/契约测试 | 5 | AC-13/14/16 |
| 7 | FE-7 页面/typegen/只读 E2E（Kimi）；dev smoke（授权）；A3 边界 smoke；回归 | 1–6 | AC-16/17/18/20 |
| 8 | 全 AC 证据、测试报告（Lead）、API-DOCUMENT/OpenAPI/INDEX/ROADMAP/ARCHITECTURE（Lead）、收口 | 全部 | 阶段验收 |

**W13（03-22～03-26）**：步 1–5（迁移、样本、计数、指标、状态机、停止规则、报告/hash、核心 API）+ 单测 AC-01～12、14、19（单元/集成部分）；周中评审自查。
**W14（03-29～04-02）**：步 6–8（comparison、export、契约测试、FE-7 页面/typegen/只读 E2E、dev smoke、A3 边界、回归、全 AC 证据、收口）。
**缩小顺序（若紧）**：先保样本对平/正式资格/指标/状态机/reportHash 幂等（诚实性核心）；可后置 comparison 的 pairs 明细、markdown 导出、FE 全量页面；**不缩** minSamples/EXPLORATORY 门槛、F-01–F-08、不补 0、不用「策略有效」、不可变/reportHash、不写旧表。

**风险**（同总体设计 §12.1）：真实样本不足（预期）、review 硬编码 000300（已用重算缓解）、3-06 formalEligible 不含开盘边界（3-09 加严 F-01–F-08）、as-of 业务日期 vs 录入时间（D17 + limitation）、review_date 人为选择（limitation）、小样本统计非显著（不做显著性）、excludeManualOverride 仅来自 audit（limitation）、指标口径为 v1 自定（写死+版本）、分母语义歧义（三层计数 + 对平 + 待确认）、同 asOf 多版本报告（列表+文案）、并发（锁+UK）、迁移编号（Lead 分配）、4 周缓冲才可能有样本（G6 允许 EXPLORATORY）。

**回退**：不 DROP 新表；停用/回滚新 API 即停止新增；已落报告保留只读；旧表/旧接口不受影响。若发现口径错误：停用评估入口 → 修复后发新 `EVAL_STD` 版本（`EVAL_STD_V2`）写新报告，不修改旧报告。

---

## 十二、决定记录、与 PHASE3-10 对齐与待确认

### 12.1 关键决定（对应总体设计 §0 的 D1–D18）

- 采用「样本漏斗 + 三层计数 + 正式资格 F-01–F-08 + minSamples（formalSampleCount 与 primaryMetricN 双门槛）+ EXPLORATORY 状态机 + 停止规则解释」；指标集合 `EVAL_STD_V1`（含基准重算）写死。
- 报告不可变、`reportHash` 幂等；只新增 `quant_evaluation_report` / `quant_evaluation_sample` 两表 + audit_log；同步计算归 quant。
- 人工 vs 规则：同一预登记实验内的描述性分区 + 配对差异（同日期/账户/预算，同 universe 成员）；无 verdict、无显著性。

### 12.2 与 a7-architect（PHASE3-10 A3）对齐（2026-12-27，双方消息确认）

- 生成入口：`POST /quant/research/evaluations`，body `{experimentId, asOfDate, requestId?}`，`X-User-Roles: QUANT_MANAGE`，`X-User-Name` 非空；服务方法 `EvaluationReportService.generate(experimentId, asOfDate, operator, requestId)`；不是只读派生、无 CLI/Spark。
- 表/幂等：`quant_evaluation_report`（PK report_id）+ `quant_evaluation_sample`（PK report_id, decision_id）；唯一 `(experiment_id, report_hash)`；同 asOf 同数据 → reused，新数据 → 新报告；A3 重试安全；可选 requestId。
- 正式资格：不信任缓存 `formalEligible`；3-09 按 F-01–F-08 独立重算；**包含** `confirmed_at` / 订单 `create_time` ≤ 执行日 09:30 的边界（F-04/F-07）；A3 的 gate 与 F-01–F-08 同口径。
- A3 **不传** run/attempt/gate 清单；3-09 不读 `quant_daily_*`；A3 把 reportId/reportHash 记入自己的 ledger；`stopping.fired=true` 后 A3 停止为该实验新增样本；`WINDOW_OPEN`/`EXPLORATORY` 是正常 200。
- 两侧文档互指：总体设计 §8.1、本详设 §9.2。

### 12.3 待确认（同总体设计 §12.3，不阻塞）

1. 门槛比较对象：`formalSampleCount ≥ minSamples` 且 `primaryMetricN ≥ minSamples`（双门槛）——是否接受？
2. 所有指标只在 `formalSample ∩ REVIEWED` 上计算（EXPLORATORY 同口径）——是否接受？
3. 基准按实验冻结值重算（不沿用 3-06 review 的硬编码 000300）——是否接受？
4. as-of 用业务日期（迟录入但 review_date ≤ asOf 的 review 计入新报告）——是否接受？
5. 人工 vs 规则只做描述性对照，不另设预登记对象/verdict——是否接受？
6. 停止规则解释（stopAfterDate 截断窗口；drawdown/streak → STOPPED_BY_RULE / STOPPED_BEFORE_THRESHOLD）——是否接受？
7. `excludeManualOverride` = 最新 review audit（≤asOfEnd）`processVerdict=DEVIATION`——是否接受？
8. 表名 `quant_evaluation_report` / `quant_evaluation_sample`、迁移 `file/phase46_evaluation_report.sql`（拟）——由 Lead 确认。
9. 导出 v1 仅 JSON + Markdown，不做 PDF/Excel/CSV——是否接受？

---

## 十三、变更记录

| 版本 | 日期 | 变更 |
|---|---|---|
| v1.0 | 2026-12-27 | 首版详细设计：范围/不变量/锚点、2 表 DDL 与迁移、样本构建（frame/due/disposition/排除/F-01–F-08/counts）、EVAL_STD_V1 指标实现与手算 fixture、基准重算、门槛状态机、停止规则、人工 vs 规则 comparison、payload/hash/markdown、API/错误码、权限/审计/并发/性能、FE-7 TS 契约、A3 调用契约、测试清单与 AC-01～20 验证、W13–W14 拆分、待确认 |
| v1.1 | 2026-12-27 | 按 Lead 独立 review 修订：as-of 订单状态规则（`updated_at`/as-of fills/`trade_ops_log`；ordersAsOf+`create_time≤asOfEnd`；classify/orderOutcomes 同步；新增 warning/limitation）；comparison.groups 加完整 counts（RULE+MANUAL=报告 counts）；observations 15 key 定义与 profitFactor/winRate n、PF=null→READY+INCONCLUSIVE、FE 每项 n；基准 valid close 双侧判定与 review.benchmark_return 对齐；F-03 frozen_at≤asOfEnd 与跨日 confirm 测试；TS/契约测试/AC-20 Clock 注释/checks evidence；AC-03/05/07/08/09/13/16/20 更新 |

