# PHASE3-06 决策闭环 2.0：手工决策与强绑定（A2）— 详细设计

> **文档 ID：** DOC-PHASE3-06-DETAILED-DESIGN
> **版本：** v1.2 · 2026-12-27
> **阶段：** PHASE3-06 · 决策闭环 2.0：手工决策与强绑定（三期 A2）
> **状态：** ✅ 设计评审通过（v1.2；待实现/验收）
> **维护人：** hakira
> **上游：** [PHASE3-06 决策闭环 2.0 — 设计](../../design/phase3/PHASE3-06-DECISION-CLOSURE-2.0-DESIGN.md)
> **关联：** [PHASE3-01 详细设计](PHASE3-01-SIM-EXECUTION-CONVENTION-DETAILED-DESIGN.md) · [PHASE3-03 详细设计](PHASE3-03-REALTIME-LEDGER-RISK-TRADE-REVIEW-DETAILED-DESIGN.md) · [PHASE3-04 详细设计](PHASE3-04-WATCHLIST-MARKET-ANNOUNCEMENT-DETAILED-DESIGN.md) · [FE-5 总体设计](../../frontend/design/FE-5-QUANT-EXECUTION-LOOP-DESIGN.md) · [FE-6 总体设计](../../frontend/design/FE-6-REALTIME-RISK-OPERATIONS-DESIGN.md) · [API-DOCUMENT](../../design/API-DOCUMENT.md) · [ARCHITECTURE](../../design/ARCHITECTURE.md) · [ROADMAP](../../requirements/ROADMAP.md)
>
> **复核修订（v1.2，2026-12-27）：** Lead focused 复核指出 v1.1 的 RULE 历史 run 仍 formalEligible=true；已修：非回溯 RULE 仅允许 `run.tradeDate == today`（Asia/Shanghai），历史 run 必须显式 `backfill=true` + `backfillReason` → `snapshot.captureStage=BACKFILL`、`formalEligible=false`（复用 backfill 字段，不设 RULE replay 例外）；3-09 只接受 `formalEligible=true`；AC-20 增 RULE 历史 run 用例。
>
> 目标/非目标、验收与边界以总体设计为准。本文给实现级字段、DDL、算法、JSON 契约、错误文案、测试与验收命令。**本轮只写设计，不写代码、不改 INDEX、不 commit。** DDL / 类名 / 路径为建议，实现评审可调整；任何调整不得改变总体设计的不变量与验收语义。
>
> **评审修订（v1.1，2026-12-27）：** Lead 独立评审 v1.0 REQUEST_CHANGES 已处理：① 数量上限对部分成交的 CANCELLED/REJECTED/EXPIRED 按 filled_qty 占用（未成交部分释放，create/amend 共用，AC-19）；② PUT memo 与 confirm/cancel 统一锁 decision 行、confirm 锁后重读最新 memo；③ review-audit 幂等用排除 auditNo 的 request_hash，先查 requestId 再分配 auditNo；④ 时间真实性：非回溯 MANUAL 仅 Today，历史日期须显式 backfill（captureStage=BACKFILL，formalEligible=false，sourceRefs capturedAt 校验；AC-20）；另统一 provenance、CLOSED 无 review→STATE_INCONSISTENT、metrics 历史定义 unknown、AC-16/17 与并发等未验。

---

## 一、实现范围、文件清单与不变量

### 1.1 变更清单（计划）

| 文件 / 模块 | 变更 | 说明 |
|---|---|---|
| `file/phase43_decision_closure.sql` | 新增 | 幂等迁移：`quant_decision` 列/可空/索引、`quant_decision_snapshot`、`quant_decision_memo`、`quant_decision_review` 两列、`quant_decision_review_audit`、`trade_order.decision_id`（§2）；不改旧数据、不回填 `strategy`。登记 `scripts/db-init.sh`（phase42 后）与 `docs/conventions/目录约定.md`（Lead）。 |
| `hakira-ledger-quant/.../controller/QuantDecisionController.java` | 修改 | 新增手动创建、memo、precheck、review-audit、360、attention 路由；原有 create/confirm/cancel/review 补 `X-User-Name` 必填与操作人传递；list 加 `source`；详情/列表返回新字段（§4）。 |
| `hakira-ledger-quant/.../service/QuantDecisionService.java` | 修改 | RULE create 接快照/memo/experimentId；新增 manual create、memo、confirm/cancel 冻结与取消规则；detail 增加 memo/precheck/legacy；移除旧 strategy-based review（由其服务接管）；`preview` 不动。 |
| `.../service/DecisionSnapshotBuilder.java` | 新增 | 生成 RULE/MANUAL snapshot、贡献/未选原因、canonical hash；规则版本不匹配与缺失标注（§3.4）。 |
| `.../service/DecisionMemoService.java` | 新增 | memo 内容规格化、hash、版本追加、最小校验、冻结；确认后的写拒绝（§3.5）。 |
| `.../service/DecisionPrecheckService.java` | 新增 | blocker/nextStep/action、canReview/canCancel、计数、窗口计算（§3.7）。 |
| `.../service/DecisionReviewService.java` | 新增（从 QuantDecisionService 拆出） | 只按 `trade_order.decision_id` 取 orders/fills；READY 才写；写一次不覆盖（§3.8）。 |
| `.../service/DecisionReviewAuditService.java` | 新增 | 复盘审核校验、追加、requestId 幂等、hash（§3.9）。 |
| `.../service/Decision360Service.java` | 新增 | 360 聚合与 legacy/missing/timeline（§3.12、§4.10）。 |
| `.../service/DecisionAttentionService.java` | 新增 | FE-6 四类卡片读模型（§3.10、§4.12）。 |
| `.../support/DecisionHash.java` | 新增 | canonical JSON（键排序/固定小数位）与 SHA-256 hex；snapshot、memo、audit 共用（§3.4）。 |
| `.../mapper/QuantDecisionMapper.java` | 修改 | 投影加新列；insert 加 source/experimentId 等；查询/插入 snapshot/memo/review-audit；link-based review 查询；去掉 `deleteReview` 的调用路径。可拆独立 mapper（§5）。 |
| `.../dto/QuantDecisionCreateRequest.java`、`QuantDecisionController` 请求 DTO | 修改/新增 | `QuantDecisionCreateRequest` +`experimentId` +`backfill` +`backfillReason`；新增 `QuantDecisionManualCreateRequest`、`DecisionMemoRequest`、`DecisionCancelRequest`、`DecisionReviewAuditRequest`；`QuantDecisionReviewRequest` 原字段不变（review 由 `UNIQUE(decision_id)` 天然防重，不引入 requestId）（§4）。 |
| `hakira-ledger-trade/.../dto/order/OrderCreateRequest.java` | 修改 | +`decisionId`（可空）；不改其它字段语义。 |
| `hakira-ledger-trade/.../service/TradeOrderService.java` | 修改 | create 带 decisionId 时校验（账户/状态/items/方向/数量/signalDate/executionPolicy），对决策行加锁，写 `decision_id`，ops/audit；amend 改 qty 重新校验；`decisionId` 不可改（§3.11）。 |
| `hakira-ledger-trade/.../mapper/TradeOrderMapper.java`（+ `DecisionLinkMapper`） | 修改/新增 | ORDER_COLUMNS、insert、列表过滤、详情带 `decisionId`；新增只读 quant 决策/项查询与关联量汇总；加锁 select（§5）。 |
| `hakira-ledger-trade/.../controller/TradeOrderController.java` | 修改 | 文档/参数：POST 增加 decisionId；GET 列表增加可选 decisionId 过滤；响应自动多字段。 |
| `hakira-ledger-quant/src/test/java/.../decision/**`、`hakira-ledger-trade/src/test/java/.../**` | 新增/修改 | 单测与 SQL 断言（§10.1）；现有 trade/quant 单测适配新投影。 |
| `scripts/ci-local.sh` | 修改（建议） | 把 `hakira-ledger-trade` 纳入 `mvn ... test`（A2 改 trade，必须回归）；不动其它门禁语义。 |
| `docs/design/API-DOCUMENT.md`、OpenAPI、前端类型、`docs/INDEX.md`、ARCHITECTURE、ROADMAP、目录约定、测试报告 | Lead / Kimi | 本轮不改；实现/验收后更新。 |
| `frontend/` | 不改 | FE-5/FE-6（Kimi）按 §7 契约实现；本阶段只给契约。 |
| `hakira-ledger-entry`、`stock`、`task`、Flink/Spark、`docker-compose.yml` | 不改 | 无新服务/容器/主题/作业；记账、凭证、链逻辑不动。 |

### 1.2 写范围与非范围

- 写范围 = 上述 quant + trade + phase43 SQL + 测试 +（实现时）`scripts/ci-local.sh`。不改旧表数据行（除用户显式确认/取消/复盘产生的状态/留痕），不改历史 review 的数字，不回填 `decision_id` 或 `strategy`。
- 不在 A2 做：自动确认/自动下单/自动评估、`quant_experiment`、多轮 review 数值重算、复盘审核多人审批、新权限码、前端页面、新的实时/批作业。
- 所有写接口必须由实现复核：业务失败用 `BizException(BIZ_ERROR)` → `resultCode=1,errorCode=1000`；review 的“未就绪/已复盘”属正常业务结果，`resultCode=0` 返回结构化 outcome（§4.9）。

### 1.3 不变量（来自总体设计 §11.3，实现/测试必须逐条覆盖）

1. `source ∈ {RULE,MANUAL}` 创建后不变；RULE 必须有 `rule_id/rule_version/run_id`（旧行仍满足）；MANUAL 三者 NULL。
2. 仅有 DRAFT 可 confirm/cancel（CONFIRMED 取消另加“零关联、零 review、必填 reason”）；confirm 后 `confirmed_by/at` 非空，snapshot 存在且 `frozen_at` 非空，最新 memo（如有）为 FROZEN。
3. 冻结后任何 memo 新版本/内容修改、items/预算/account/date 修改被拒；无相应编辑 API。
4. `trade_order.decision_id` 只在 `POST /trade/orders` 写入，之后任何接口不改；无 `decision_id` 指向不存在决策的委托（应用校验）。
5. 占用数量（v1.1）：同 decision+code 的 BUY 占用数量 + 本次 qty ≤ plannedQty；SELL 占用数量 + 本次 qty ≤ 已关联 BUY 成交总 qty；占用 = active 整单 qty / CANCELLED·REJECTED·EXPIRED 的 filled_qty（未成交释放）；filled_qty>qty 阻断；create/amend 共用同一 CASE；一个委托只出现在一个决策下。
6. review 只来自 `decision_id` 对应委托的 fills；不读 `strategy`；一决策最多一条 review；存在后不再写/删。
7. review_audit `(decision_id, audit_no)` 递增、`request_id` 幂等；只追加，无 update/delete API。
8. 旧行（迁移前）除 `source` 默认 'RULE' 外不改；旧 review 保留；旧 `strategy` 命中不算 link；旧决策 360/precheck 不抛 1000。
9. 读接口不写；所有 nextStep 只是提示，不自动 confirm/下单/execute/复盘。
10. 新代码永不调用 `deleteReview`；`quant_decision_review` 的 `UNIQUE(decision_id)` 保留。
11. 时间真实性（v1.1/v1.2）：非回溯 MANUAL 仅 `decisionDate==today`、非回溯 RULE 仅 `run.tradeDate==today`；历史 MANUAL/RULE 的 `backfill=true`+reason → `backfill=1`、snapshot `captureStage='BACKFILL'`、`formalEligible=false`；正式资格要求 dataCutoff ≤ decisionDate 23:59:59 且 captureStage=CREATE；sourceRefs 的 capturedAt ≤ min(dataCutoff, decisionDate 23:59:59)（实际 first_* 时间，不是 now）；无记录不得造证。

### 1.4 现实现锚点（只读核查，改造要避开这些写法）

- `QuantDecisionService.create`（:42-98）从 result 循环取 `triggered=1`；`perWeight = min(0.95/N, 0.10)`（先 4 位 HALF_UP 再 cap）；`targetAmount=budget×perWeight` 2 位 HALF_UP；`qty=floor(targetAmount/ref/100)*100`；`dataCutoff=T 15:00`；`ruleId/ruleVersion/runId` 原样取 run。
- `QuantDecisionService.review`（:204-313）按 `strategy` 取订单/成交（mapper :77-85）；`deleteReview` + `insertReview` 覆盖；总买入=总卖出才过；detail 只写 items/orderCount/fillCount；随后 `updateStatus(CLOSED)`。
- `quant_decision_review` 只有 `UNIQUE(decision_id)`；`QuantDecisionMapper.selectReview` 依赖该唯一。A2 保留。
- `QuantRuleService.update`（:71-76）先改版本再 `deleteItems` 重建；旧版本 items 不保留；`QuantRuleService.run`（:186-260）生成 TRIGGER `score=null`、SCORE `score` 2 位；SCORE detail `value/weight/percentile(4位)/direction`，TRIGGER `value/operator/threshold1/threshold2/pass`。
- `TradeOrderService.create`（:75-210）/`amend`（:246-313）现有顺序：字段校验 → NEXT_OPEN 日期/组合 → portfolio risk → insert → ops；`OrderCreateRequest` 无 decisionId；`TradeOrderMapper.ORDER_COLUMNS`（:20-27）无 decisionId；insertNewOrder（:82-94）。
- `TradeOrderMapper.selectOpenOrders` 等执行路径不按 decision 过滤，A2 不改。
- `QuantDecisionController` 现有 create/confirm/cancel/review 只校验 `QUANT_MANAGE`，不透传 operator 到 service（create 取 `X-User-Name` 用作 createdBy）；A2 统一要求非空操作人。
- `MarketClockConfig` 已提供 `Clock`（Asia/Shanghai，B2）；A2 复用（测试可注入固定 Clock）。

---

## 二、数据模型（DDL）

### 2.1 总则与幂等

- 迁移文件：`file/phase43_decision_closure.sql`，`USE hakira_ledger;`（`scripts/db-init.sh` 用 sed 替换为当前 schema）。
- 沿用 phase30/39/42 的 information_schema 判列/判索引 + 预编译 DDL 模式。典型：

```sql
-- 伪代码模式（实际按 phase39 的 phase39_add_col/phase43 前缀实现，结束时 DROP PROCEDURE）
IF NOT EXISTS (SELECT 1 FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='quant_decision' AND COLUMN_NAME='source')
  THEN ALTER TABLE quant_decision ADD COLUMN source varchar(8) NOT NULL DEFAULT 'RULE' COMMENT '来源：RULE/MANUAL' AFTER account_id;
END IF;
-- 改 NOT NULL 为 NULL 前先查 IS_NULLABLE='NO'；改索引前查 information_schema.STATISTICS
```

- 新表 `CREATE TABLE IF NOT EXISTS`；新列 `ADD COLUMN` 仅缺失时；改 nullable 仅 `IS_NULLABLE='NO'` 时（`MODIFY` 保留原 COMMENT）；索引查 `STATISTICS` 后添加。不写 UPDATE/DELETE 回填。允许重复执行两次。

### 2.2 `quant_decision`（ALTER）

| 列 | 定义 | 说明 |
|---|---|---|
| `source` | `varchar(8) NOT NULL DEFAULT 'RULE'` | 旧行由默认值得 RULE（不另 UPDATE）；服务端只写 RULE/MANUAL |
| `experiment_id` | `varchar(40) NULL` | A2 预留引用值，无 FK/存在性校验 |
| `confirmed_by` / `confirmed_at` | `varchar(64) NULL` / `datetime NULL` | 确认留痕；旧行 NULL=未知，不从 createdAt 推断 |
| `cancelled_by` / `cancelled_at` | `varchar(64) NULL` / `datetime NULL` | 取消留痕 |
| `cancel_reason` | `varchar(500) NULL` | CONFIRMED 取消时必填；DRAFT 可空 |
| `backfill` | `tinyint(1) NOT NULL DEFAULT 0` | 1=显式回溯补录（v1.1/v1.2）；非回溯 MANUAL 只能 decisionDate=today、非回溯 RULE 只能 run.tradeDate=today；旧行默认 0 |
| `backfill_reason` | `varchar(500) NULL` | backfill=true 时 1..500 必填 |
| `rule_id` / `rule_version` / `run_id` | 改为可 NULL（原类型不变：varchar(32) / int / varchar(40)） | MANUAL 为 NULL；RULE 仍非空；旧值不动 |

- 新索引：`idx_qd_source_date (source, decision_date)`；`quant_decision` 既有 `idx_qd_account_date`、`idx_qd_run` 保留。
- 没有修改 `data_cutoff / total_budget / max_items / exit_policy_json / status / note / created_by / created_at / updated_at` 的定义。

### 2.3 `quant_decision_snapshot`（新）

```sql
CREATE TABLE IF NOT EXISTS quant_decision_snapshot (
  decision_id varchar(40) NOT NULL COMMENT '决策 ID（一分决策一份）',
  schema_version varchar(16) NOT NULL DEFAULT 'a2-snapshot-v1',
  capture_stage varchar(16) NOT NULL DEFAULT 'CREATE' COMMENT 'CREATE=正常；BACKFILL=显式回溯；LEGACY_CONFIRM=旧 DRAFT 确认时补建',
  data_cutoff datetime NOT NULL COMMENT '数据截止（Asia/Shanghai）',
  universe_json longtext NOT NULL COMMENT '股票池',
  rule_json longtext NULL COMMENT '规则定义快照；MANUAL 为 NULL',
  metrics_json longtext NULL COMMENT '创建时当前指标元数据（非 run 历史定义）',
  metrics_definition_complete tinyint(1) NOT NULL DEFAULT 0 COMMENT '0=无法证明与 run 时定义一致（无历史版本）；MANUAL 可 1',
  factor_trace_json longtext NOT NULL COMMENT '因子原始值/百分位/贡献；无则 []',
  candidates_json longtext NOT NULL COMMENT '候选与未选原因',
  constraints_json longtext NOT NULL COMMENT '约束/预算/执行口径',
  calculation_json longtext NOT NULL COMMENT '数量计算过程',
  source_refs_json longtext NULL COMMENT '公告/告警来源小摘要（MANUAL）',
  unknowns_json longtext NULL COMMENT '缺失/不可得清单',
  snapshot_hash char(64) NOT NULL COMMENT 'canonical JSON 的 SHA-256 hex',
  created_by varchar(64) NULL,
  created_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  frozen_at datetime NULL COMMENT '确认时写入；内容从不改',
  PRIMARY KEY (decision_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE3-06 A2 决策输入快照（冻结，不重算）';
```

- 除确认时写 `frozen_at` 外不 UPDATE；无 DELETE API/语句；`snapshot_hash` 不对 `frozen_at/created_at` 计算。

### 2.4 `quant_decision_memo`（新）

```sql
CREATE TABLE IF NOT EXISTS quant_decision_memo (
  memo_id varchar(40) NOT NULL,
  decision_id varchar(40) NOT NULL,
  memo_version int NOT NULL COMMENT '每决策从 1 递增；只追加',
  state varchar(16) NOT NULL DEFAULT 'DRAFT' COMMENT 'DRAFT/FROZEN',
  content_json longtext NOT NULL COMMENT 'a2-memo-v1 规范 JSON',
  content_hash char(64) NOT NULL,
  created_by varchar(64) NULL,
  created_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  frozen_by varchar(64) NULL,
  frozen_at datetime NULL,
  frozen_key varchar(40) GENERATED ALWAYS AS (IF(state = 'FROZEN', decision_id, NULL)) STORED,
  PRIMARY KEY (memo_id),
  UNIQUE KEY uk_qdm_decision_version (decision_id, memo_version),
  UNIQUE KEY uk_qdm_one_frozen (frozen_key),
  KEY idx_qdm_decision_state (decision_id, state)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE3-06 A2 决策说明书版本（DRAFT 追加，确认冻结）';
```

- 应用层：只有 DRAFT 决策可插新版本；每决策只有一条 frozen_key 非 NULL（生成列唯一 = DB 最后防线）；冻结时只能 `UPDATE ... SET state='FROZEN',frozen_by=?,frozen_at=? WHERE memo_id=? AND state='DRAFT'`（内容/hash 不改）。冻结后拒绝新版本。
- 读取：最新版本 = `ORDER BY memo_version DESC LIMIT 1`；`FROZEN` 即确认时版本。历史 DRAFT 版本保留但 360 只展示最新（可含 `memoVersion` 与 `state` 供审计）。

### 2.5 `quant_decision_review`（ALTER，最小）

- 新增 `reviewed_by varchar(64) NULL COMMENT '生成复盘的操作人'`、`input_digest char(64) NULL COMMENT '关联订单/成交证据摘要 SHA-256'`。
- **保留** `UNIQUE KEY uk_qdr_decision (decision_id)`；不存多轮。既有 review 行不变；新代码不再 `DELETE`/不覆盖已存在行，只 `INSERT` 一次。
- 旧 `review_id`、金额/收益列、`detail_json`、`follow_up` 等语义不变；`detail_json` 由新代码追加 `linkedOrderIds/linkedFillIds/computedBy` 字段（见 §3.8）。

### 2.6 `quant_decision_review_audit`（新）

```sql
CREATE TABLE IF NOT EXISTS quant_decision_review_audit (
  audit_id varchar(40) NOT NULL,
  decision_id varchar(40) NOT NULL,
  review_id varchar(40) NOT NULL COMMENT '所审核的 quant_decision_review.review_id',
  audit_no int NOT NULL COMMENT '每决策从 1 递增；只追加',
  process_verdict varchar(16) NOT NULL COMMENT 'COMPLIANT/DEVIATION/UNKNOWN',
  process_note varchar(1000) NULL COMMENT 'DEVIATION 时必填',
  judgment_verdict varchar(16) NOT NULL COMMENT 'RIGHT/WRONG/MIXED/INCONCLUSIVE',
  judgment_basis varchar(2000) NOT NULL,
  attribution_json longtext NULL COMMENT '[{code,note}]',
  sample_limitations_json longtext NOT NULL COMMENT 'string[]，>=1',
  next_lessons_json longtext NOT NULL COMMENT 'string[]，>=1',
  evidence_refs_json longtext NULL COMMENT 'string[]，可选，<=20',
  request_id varchar(64) NULL COMMENT '幂等键（客户端生成）',
  request_hash char(64) NULL COMMENT 'requestId 幂等比较用：不含 auditNo/auditId/时间/operator 的请求内容 hash',
  content_hash char(64) NOT NULL,
  operator varchar(64) NOT NULL,
  created_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (audit_id),
  UNIQUE KEY uk_qdra_decision_no (decision_id, audit_no),
  UNIQUE KEY uk_qdra_decision_request (decision_id, request_id),
  KEY idx_qdra_review (review_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE3-06 A2 复盘审核（append-only）';
```


- 无 update/delete 语句和 API。`request_id` 为 NULL 可重复（MySQL UNIQUE 允许多 NULL）；非 NULL 时同决策同 request 只能一条。
- `content_hash` 计算字段：`reviewId|auditNo|processVerdict|processNote|judgmentVerdict|judgmentBasis|attribution|sampleLimitations|nextLessons|evidenceRefs` 的 canonical JSON（不含 auditId/operator/createdAt/requestId）；**含 auditNo，不能用于 requestId 幂等比较**。
- `request_hash char(64) NULL`：requestId 幂等比较专用，= sha256(canonicalJson({reviewId,processVerdict,processNote,judgmentVerdict,judgmentBasis,attribution,sampleLimitations,nextLessons,evidenceRefs}))，**不含 auditNo/auditId/createdAt/operator/requestId**。只在 requestId 非空时写。

### 2.7 `trade_order.decision_id`（ALTER）

```sql
ALTER TABLE trade_order
  ADD COLUMN decision_id varchar(40) NULL COMMENT '显式关联的量化决策（PHASE3-06；仅创建写入；NULL=未关联/旧数据）' AFTER portfolio_id,
  ADD INDEX idx_trade_order_decision (decision_id, account_id);
```

- 不加外键；旧 220 行全 NULL（不 UPDATE）。`strategy` 字段、长度、既有索引和语义保留；不再用于关联。
- 与 `ORDER_COLUMNS` 的 `decisionId` 对应（§5.2）。

### 2.8 迁移执行、幂等与回退

1. 先加列/改 nullable → 建新表 → 建索引；全部幂等后执行第二遍确认无改动。`scripts/db-init.sh` 在 phase42 之后加 `run_sql phase43_decision_closure.sql`；`docs/conventions/目录约定.md` 由 Lead 登记。
2. 验证 SQL（只读）：`information_schema.STATISTICS` 查索引、`COLUMNS` 查 `source`/`decision_id`/可空性、`TABLES` 查 3 张新表；再对比迁移前后旧表 checksum/行数/关键列值。
3. 回退：列/表增量为前向兼容；**代码回退到旧版**会重新走 `deleteReview`（删唯一 review）和 `strategy` 关联，因此只允许在尚未发生任何 A2 新写入的窗口回退；已写入后不得回退到会重算/改写的旧逻辑。回退 SQL 可不 DROP（保留列/表不碍旧代码），但不得用旧 review 代码写。
4. 迁移不启用触发器；无后台回填任务；无 `quant_decision` 旧行 UPDATE。

---

## 三、业务规则与算法

### 3.1 通用约定

- 时间：`decisionDate/reviewDate` 用 `yyyy-MM-dd`；`dataCutoff` 接受带 +08:00 的 ISO-8601 日期时间（如 `2026-12-25T15:00:00+08:00`），服务端转成 Asia/Shanghai 的 LocalDateTime 写库；返回按现有 quant JSON 格式，新增时间说明用 Asia/Shanghai。
- `Clock`：复用 B2 的 `MarketClockConfig` 的 `Clock` bean（Asia/Shanghai），测试用固定 Clock；`today=LocalDate.now(clock)`、`now=LocalDateTime.now(clock)`。
- 所有写接口（除特别说明）要求 `X-User-Roles` 含 `QUANT_MANAGE` 且 `X-User-Name` 非空；管理权限校验失败沿用 `QuantPermission.require`（`resultCode=1,errorCode=1000`）；缺操作人 → `缺少操作人（X-User-Name）`。网关会给经认证的前端请求注入这两个头。
- 业务错误统一 `BizException(BizErrorCode.BIZ_ERROR, 中文原因)`；不要吞异常/伪造成功。事务 `@Transactional(rollbackFor=Exception.class)`。
- 金额/数量的字段与精度沿用现有：totalBudget 2 位、referencePrice 4 位、estimatedAmount 2 位、targetWeight 4 位、avg 6 位；不引入浮点做金额。
- 所有 SQL 参数化；读接口不写表；不调用 `deleteReview`；不读 `strategy` 作为关系（legacy 展示除外）。

### 3.2 RULE create 的增量（`POST /quant/decisions`）

在现有校验基础上只做以下扩展，**selected 规则/权重/数量的算法保持原样**：

1. 新增可选 `experimentId`（trim；≤40；空视作 null）、`backfill`（bool 默认 false）、`backfillReason`（backfill=true 时 1..500 必填）。不接受请求里自填 `source`（只由入口决定）。
2. 校验 `run.tradeDate` 在 `market_calendar.is_open=1`；不是交易日/无日历 → 1000。其余 `run 存在 / accountId 存在 / budget>0 / maxItems 1..100 / 有 triggered / 参考价齐` 沿用。
2a. **时间真实性（v1.2）**：`today=LocalDate.now(clock)`；`backfill` 默认 false。**非回溯时要求 `run.tradeDate == today`（Asia/Shanghai），否则 1000**；`run.tradeDate != today` 时必须 `backfill=true` 且 `backfillReason` 1..500，否则 1000。`backfill=true` → `quant_decision.backfill=1`、`backfill_reason`、snapshot `captureStage='BACKFILL'`、`formalEligible=false`；`backfill=false` 且 `run.tradeDate==today` → `CREATE`。**A2 不设 RULE replay 例外**（历史 run 不进入正式评估）。
3. 按既有逻辑选 `picked`（`triggered=1` 到 maxItems/rank 顺序）并算 items（`rank_no/score/triggered/target_weight/planned_qty/reference_price/estimated_amount` 不变）。`data_cutoff` 仍 = `T 15:00`。
4. 同事务生成 snapshot（§3.4）与可选 memo（本接口不收 memo；DRAFT 通过 `PUT memo` 补）。`source='RULE'`、`rule_id/rule_version/run_id` 保留、`confirmed_*` NULL。
5. 响应仍 `detail(decisionId)`（§4.7），只是 `decision` 多 `source='RULE'` 等新字段，顶层多 `memo`/`reviewPrecheck`/`legacy`。

### 3.3 MANUAL create（`POST /quant/decisions/manual`）

请求字段见 §4.4。处理步骤（单事务）：

1. **基础**：`accountId` 必填且 `trade_account` 存在；`decisionDate` 必填且由 `market_calendar` 验证为交易日；`totalBudget` 必填 >0（按现有 setScale(2, HALF_UP) 存）；`exitPolicy` 为空则使用现有 `defaultExitPolicy()`（与 RULE 一致）；`note` 可选（≤1000，现有列宽）；`experimentId` 可选（≤40）。`maxItems` 不接收（MANUAL 的 `max_items=NULL`）。
1a. **时间真实性（v1.1）**：`today=LocalDate.now(clock)`；`backfill` 可选布尔默认 false。`decisionDate != today` 时必须 `backfill=true` 且 `backfillReason` 1..500，否则 1000；`backfill=true` 一律存 `quant_decision.backfill=1` + `backfill_reason`、snapshot `captureStage='BACKFILL'`、`formalEligible=false`。`backfill=false` 时 `decisionDate == today`。
2. **dataCutoff**：请求未给 → 默认 `decisionDate 15:00`；给了则按 §3.1 解析。要求 `cutoff >= decisionDate 15:00` 且 `cutoff <= now(clock)`（相等允许）；不满足 → 1000，文案明确。正式样本资格另要求 `dataCutoff <= decisionDate 23:59:59` 且 `backfill=false`、`captureStage=CREATE`（§3.7）；`backfill=true` 一律 `formalEligible=false`。
3. **items**：`1..100` 个，code 非空且去重；`market_instrument` 必须存在（带 name/lot_size；lot 缺省 100）。对每只查 `market_daily_bar` 在 `decisionDate` 的 `close`（必须非空；停牌/无日线 → 1000，文案含 code/日期）。`rank_no = 请求顺序 1..N`；`score=null`；`triggered=1`（“被选中”的展示语义）。
4. **数量**：每个 item 必须且只能给 `plannedQty` 或 `targetWeight` 之一（都给/都不给 → 1000）。
   - `plannedQty`：>0 且 % lotSize == 0；否则 1000。`estimatedAmount = round(referencePrice × plannedQty, 2)`；`targetWeight = round(plannedQty × referencePrice / totalBudget, 4)`（仅展示/约束快照）。
   - `targetWeight`：>0 且 ≤1；`targetAmount = round(totalBudget × targetWeight, 2)`；`plannedQty = floor(targetAmount / (referencePrice × lotSize)) × lotSize`（沿用现有 `divide(scale=0, DOWN)` 逻辑）；qty 为 0 → 1000「预算不足 1 手」。`estimatedAmount = round(referencePrice × plannedQty, 2)`。
5. **预算**：`Σ estimatedAmount ≤ totalBudget`，否则 1000；不限 RULE 的 10% 单票上限、不强制 95% 预算使用。
6. **memo**（可选）：按 §3.5 规范化和校验；在 create 中只写类型/长度，不要求最小完整；若提供则 `memo_version=1,DRAFT`。未提供不建 memo 行（confirm 会要求）。
7. **sourceRefs**（可选，≤20，按 `(type,id)` 去重）：type 仅 `ANNOUNCEMENT` / `ALERT`（大小写归一化）；逐条查 `announcement_event.announcement_key` / `realtime_alert.alert_id`，不存在 → 1000。最小摘要：announcement id/title/source/publishedAt/url + `capturedAt=first_fetched_at`；alert id/title/severity/ruleCode/status/firstSeenAt + `capturedAt=first_seen_at`（**不是 now**）。**校验 `capturedAt != null && capturedAt <= min(dataCutoff, decisionDate 23:59:59)`；不满足 → 1000「来源在数据截止/决策日之后才可见，不能作为当时依据」**。不把 announcement 状态/review_status 当解除依据，也不改它们。
8. **落库**：`quant_decision`（source=MANUAL、rule_id/rule_version/run_id=NULL、data_cutoff、total_budget、max_items NULL、exit_policy_json、status=DRAFT、created_by=operator、experiment_id）+ items + snapshot（factorTrace 空、rule null、manual candidates/constraints/calculation、universe、sourceRefs）+ 可选 memo v1 + `audit_log DECISION_CREATED`（decision 列含 `backfill/backfill_reason`）。任何失败全部回滚。

**无正式记录（招商银行临时对照）：** 只能写 unknown/未记录；不允许通过新建回填决策或 sourceRefs/evidence 引用，造出“当时有记录/当时理由”。

### 3.4 快照 builder 与 JSON（`quant_decision_snapshot` 内容）

**Hash 规范。** `snapshot_hash = SHA-256(canonicalJson(payload))`；payload = 下表所有 JSON 字段 + `schemaVersion/dataCutoff`，不含 `snapshotHash/createdAt/frozenAt`。canonical：Map 键字典序、无多余空白、数组保持顺序；金额统一 2 位、比率 6 位、percentile 4 位、weight 按源明细原值打印；用 Java `BigDecimal.toPlainString` 固定。建议 `DecisionHash.sha256Canonical(Object)` 用 `ObjectMapper`（`ORDER_MAP_ENTRIES_BY_KEYS`、关闭 pretty）实现；对同一对象重复计算要幂等。

**RULE snapshot 形状（键可少，但已实现字段必须齐全）：**

```json
{
  "schemaVersion": "a2-snapshot-v1",
  "captureStage": "CREATE",
  "dataCutoff": "2026-12-25T15:00:00+08:00",
  "universe": {"type":"RULE_RUN","industryCode":"SW21-MED","size":79,"runId":"QRUN-...","codes":["000423","..."],"note":null},
  "rule": {
    "ruleId":"QR-MED-SCORE-V1","ruleName":"医药评分","ruleVersion":1,"ruleType":"SCORE",
    "logicOp":"AND","industryCode":"SW21-MED","topN":10,"description":"...","status":"ACTIVE",
    "items":[{"seq":1,"metricCode":"TREND_STRENGTH","operator":null,"threshold1":null,"threshold2":null,"weight":30.00}],
    "currentVersion":1,"definitionComplete":true,"warnings":[]
  },
  "metrics": [{"metricCode":"TREND_STRENGTH","metricName":"趋势强度","direction":"HIGHER","unit":"ratio",
               "formula":"close/MA60-1","windowDays":60,"version":"v1"}],
  "metricsDefinitionComplete": false,
  "factorTrace": [{
    "code":"000423","name":"东阿阿胶","selected":true,"rankNo":1,"score":89.42,"triggered":true,
    "traceStatus":"COMPLETE",
    "items":[{"metricCode":"TREND_STRENGTH","rawValue":0.113816,"percentile":0.9304,"direction":"HIGHER",
               "weight":30.00,"contributionPoints":27.912,"contributionShare":0.3174,
               "pass":null,"operator":null,"threshold1":null,"threshold2":null}]
  }],
  "candidates": [
    {"code":"000423","name":"东阿阿胶","rankNo":1,"score":89.42,"triggered":true,"selected":true,"orderable":true,"reasonCode":"SELECTED","reason":null},
    {"code":"600276","name":"恒瑞医药","rankNo":11,"score":78.12,"triggered":true,"selected":false,"orderable":false,"reasonCode":"BEYOND_MAX_ITEMS","reason":"triggered=1 但超出 maxItems=10 截取"}
  ],
  "constraints": {
    "totalBudget":100000.00,"maxItems":10,"targetWeightFormula":"min(round(0.95 / N, 4, HALF_UP), 0.10)",
    "targetWeight":0.095,"budgetUseRatio":0.95,"perItemWeightCap":0.10,"lotSize":100,
    "referencePriceBasis":"market_daily_bar.close@decisionDate",
    "executionPolicy":"NEXT_OPEN","tif":"DAY","formalOrderType":"MARKET",
    "exitPolicy":{"takeProfitNetPct":0.005,"stopLossPct":0.03,"stopRule":"T+1_OPEN_GAP_OR_INTRADAY","timeExit":"T+1_CLOSE"}
  },
  "calculation": [{
    "code":"000423","targetWeight":0.095,"targetAmount":9500.00,"referencePrice":50.12,
    "plannedQty":100,"estimatedAmount":5012.00,
    "formula":"targetAmount=round(totalBudget×targetWeight,2); plannedQty=floor(targetAmount/(referencePrice×lotSize))×lotSize",
    "inputs":{"totalBudget":100000.00,"targetWeight":0.095,"referencePrice":50.12,"lotSize":100},
    "rounding":"targetAmount HALF_UP 2dp; qty DOWN to lot"
  }],
  "sourceRefs": [],
  "unknowns": [{"field":"metrics.definition","reason":"METRIC_DEFINITION_VERSION_UNVERIFIED"}],
  "roundingNote": "contributionPoints=100×weight×percentile/Σweight; contributionShare=weight×percentile/Σ(weight×percentile); percentile 来自已存 detail（4位），与记录的 score 可能有 ≤0.01 分舍入差；不反改 score。"
}
```

- `universe.codes` 与 `candidates[].code` 应为 run 的全部结果 code（与 `universe_size` 对比；不一致 → 加 unknown `RUN_RESULT_INCOMPLETE`）；`size` 用 run.universeSize。
- `rule.definitionComplete`：仅当 `quant_rule` 仍存在且 `quant_rule.version == quant_rule_run.rule_version` 时为 true 并复制 items；否则 false，`items=[]`，`unknowns` 加 `{field:'rule.definition',reason:'RULE_VERSION_MISMATCH'|'RULE_MISSING', detail:'run=v1,current=v2'}`，并放 `currentVersion`。绝不把新版本定义冒充旧版本。
- `metrics`（v1.1 限制）：取创建时 `quant_metric` 当前行复制（含 version）仅作“创建时当前元数据”，**不代表 run 时定义（没有历史版本可核验）**：快照固定 `metricsDefinitionComplete=false`（存 `metrics_definition_complete` 列）、`unknowns` 加 `{field:'metrics.definition', reason:'METRIC_DEFINITION_VERSION_UNVERIFIED'}`；缺某 metric 仍 null/unknown。原始值/百分位/贡献不依赖这段元数据，仍从 run detail 原样复制，不重算；后续改 quant_metric 不改快照。MANUAL：metrics=[]、metricsDefinitionComplete=true（无引用指标）。
- `sourceRefs`：每项 `{type,id,label,occurredAt,capturedAt,source?,url?,severity?,ruleCode?,status?}`；`capturedAt` 取 `announcement_event.first_fetched_at` / `realtime_alert.first_seen_at`（不是 now）；`capturedAt == null` 或 `capturedAt > min(dataCutoff, decisionDate 23:59:59)` → 1000，不进快照。无正式记录写 unknown，不造 id。
- `factorTrace`：遍历所有 run result；`selected` = 在 decision items 中。SCORE 逐项：`rawValue=detail.value`、`percentile=detail.percentile`、`direction/weight` 复制、`contributionPoints = 100*w*p/Σw`（Σw=0→null）、`contributionShare = w*p/Σ(w*p)`（分母 0→null）。TRIGGER 逐项：复制 `value/operator/threshold1/threshold2/pass`，`percentile/contributionPoints/contributionShare` 均 null，顶层 `factorTrace[i].notApplicable='TRIGGER_NO_SCORE'`（明确原因）；`unknowns` 不重复记 N/A。`detail_json` 解析失败/缺项 → `traceStatus='UNKNOWN'` + unknown，不失败 create。
- `candidates`：对每个 result：selected→`SELECTED`；`triggered=1 && !selected`→`BEYOND_MAX_ITEMS`；`triggered=0`→`NOT_TRIGGERED`；`orderable = plannedQty>0`（`selected` 且 qty=0 时 `selected:true, orderable:false, reasonCode:'SELECTED'`，另给 `reason:'plannedQty=0，无法委托'`）。`reason` 是机械描述，不写主观评价。
- `constraints/calculation`：严格按现有 create 顺序复现：`perWeight=round(0.95/N,4,HALF_UP); if >0.10 then 0.10; targetAmount=round(totalBudget×perWeight,2); qty = floor(targetAmount/(referencePrice×100))×100; estimatedAmount=round(referencePrice×qty,2)`。`lotSize=100`（现有代码固定）；`referencePriceBasis` 等元信息可加。`targetWeight` 等为快照顶层字段（同一 N 全 items 相同）。

**MANUAL snapshot 形状（差异）：** `captureStage=CREATE`（backfill=false）或 `BACKFILL`（backfill=true）、`metricsDefinitionComplete=true`（metrics=[]）、`universe={type:'MANUAL_ITEMS',industryCode:null,size:N,runId:null,codes:[...]}`、`rule=null`、`metrics=[]`、`factorTrace=[]`、`constraints.weightFormula='MANUAL_REQUEST'`（不写 min/TopN 规则）、`candidates` 的每个 item `selected=true, triggered=1, score=null`、`calculation` 每项按 §3.3 的公式（含 `plannedQty` 或 `targetWeight` 输入）。另加顶层布尔字段 `factorTraceNotApplicable:true`；`unknowns` 不含“没有规则”，因为这是 MANUAL 的 N/A 而非缺失。`sourceRefs` 若给则写上述小摘要；无则 `[]`。

**旧 DRAFT 补建：** 迁移前已存在且 `quant_decision_snapshot` 缺失的 DRAFT，可在 confirm 时调用同一 `buildRuleSnapshot(decision,run)`：`capture_stage='LEGACY_CONFIRM'`、`created_at=now`、`frozen_at=now`；此时仍按“当前 rule 版本是否等于 run 版本”判断并写 unknowns；360 显示 `captureStage` + 提示“快照在确认时补建”。旧 CONFIRMED/CLOSED 不补建（保持 legacy）。

### 3.5 决策说明书 memo（内容、校验、冻结）

**内容（规范后永远包含全部 key；缺省数组=[]、文本=null）：**

```json
{
  "schemaVersion": "a2-memo-v1",
  "question": "...",
  "thesis": "...",
  "assumptions": ["..."],
  "evidence": ["..."],
  "invalidation": ["..."],
  "alternatives": [{"code":"601398","reason":"..."}],
  "risks": ["..."],
  "note": "..."
}
```

- 归一化：空白 → null；字符串 trim；数组去掉全空项；保留顺序；`schemaVersion` 固定；`content_hash=sha256(canonicalJson(content))`。
- 长度/数量上限：question ≤500；thesis ≤2000；assumptions/invalidation/risks 各 ≤20 条、每条 ≤500；evidence ≤20 条、每条 ≤1000；alternatives ≤20 项，每项 reason 1..500、code 可空则 null、code 非空 ≤16；note ≤1000；总 JSON ≤64KB（超过 1000）。
- 写：`PUT /quant/decisions/{id}/memo` = 全量替换（不是 PATCH）；**事务内先 `selectDecisionForUpdate(decisionId)` 重查**（null→1000；status 非 DRAFT→1000），再在锁内 `MAX(memo_version)+1` 并 insert `state='DRAFT'`、`created_by=operator`、`content_hash`；同事务 `audit_log DECISION_MEMO_SAVED`（detail 含 memoVersion/contentHash）。不得先读 status/version 再插而不锁；旧版本留档，不改。
- 冻结：`confirm` 时取 `memo_version` 最新一行；若存在必须 state=DRAFT；校验通过后只 `UPDATE state='FROZEN', frozen_by, frozen_at`；**不重算/不改 content_json/hash**。冻结后再 PUT / 再确认 → 1000。
- **并发（v1.1）：** `PUT memo`、confirm、cancel 都必须在**事务内先 `selectDecisionForUpdate`**；confirm 必须在取得锁后 `selectLatestMemo` **重读最新版本**再校验/冻结（不能用加锁前读到的 memo）。PUT 先提交 → confirm 冻结新版本；confirm/cancel 先提交 → PUT 拿到锁后见非 DRAFT → 1000 且不插入（不产生新版本）。`UNIQUE(decision_id, memo_version)` 是最后防线；遇 `DuplicateKeyException` 回滚后返回 1000「决策说明书并发更新，请重试」，不得继续写/半提交。
- 最小校验（只在 MANUAL 的 confirm 执行）：非空字符串 `question`、`thesis`、`evidence` ≥1 条非空、`invalidation` ≥1 条非空；否则 1000 `决策说明书不完整：…`。DRAFT 保存不校验完整性（只校验类型/长度）。RULE confirm 不要求 memo（自动信息来自 snapshot）。
- 读取：detail 顶层 `memo` 返回最新 memo（state/content/hash/versions/created/frozen 元数据）；无则 null。360 的 `decisionDoc.memo` 同。

### 3.6 confirm / cancel 的服务步骤

```text
confirm(decisionId, operator):
  require QUANT_MANAGE + operator非空
  tx: d = selectDecisionForUpdate(decisionId); if null -> 1000
      d.status must == DRAFT else 1000
      if d.source == MANUAL: memo = latestMemo(decisionId)  // 锁后重读最新版本，不用加锁前的缓存
          requireStateDRAFT + validateMinimum(memo) || 1000 缺项
      snapshot = selectSnapshot(decisionId)
      if snapshot == null && d.source == RULE: snapshot = buildRuleSnapshot(d, run) // LEGACY_CONFIRM，仅旧 DRAFT
      if snapshot == null: 1000
      if d.source == RULE: require d.rule_id/rule_version/run_id 非空
      // 确认快照内容与 decision 一致：data_cutoff 相等（snapshot 的 dataCutoff 复制自 decision）
      update snapshot.frozen_at = now
      if memo != null: freeze latest (DRAFT->FROZEN, frozen_by/at)
      update decision: status=CONFIRMED, confirmed_by=operator, confirmed_at=now
      write audit_log DECISION_CONFIRMED
      return detail(decisionId)

cancel(decisionId, reason, operator):
  require QUANT_MANAGE + operator非空
  tx: d = selectDecisionForUpdate(decisionId); if null -> 1000
      if status == DRAFT: reason 可空（trim ≤500）
      else if status == CONFIRMED:
          require reason 非空 1..500
          countOrders(decision_id)=0 else 1000（“已有 N 条关联委托，不能取消；请新建决策”）
          review must == null
      else -> 1000
      update status=CANCELLED, cancelled_by/at, cancel_reason
      audit DECISION_CANCELLED
      return detail
```

- `confirm` 不自动生成/绑定任何委托。`cancel` 不删除任何数据（snapshot/memo/review 历史保留可读）。
- 对历史 CONFIRMED 且零委托零 review（如 `QD-20261223224905901357`）允许走 CONFIRMED 取消（需 reason）；这是用户显式动作。不修改其它旧行。

### 3.7 复盘 precheck 算法

**输入：** decision（含 source/status/account/decision_date）、items（plannedQty 合计）、`trade_order WHERE decision_id`（全状态）、其 `trade_fill`（join order）、`quant_decision_review`、review_audit 计数、snapshot 是否存在、market_calendar 的下一交易日。读接口不加锁。

**判定顺序（先阻断，后状态）：**

1. decision 不存在 → 1000（唯一 1000 的情况之一）。
2. `status=DRAFT`：blockers 加 `NOT_CONFIRMED`；若 `source=MANUAL` 且最新 memo 不满足最小校验，再加 `MEMO_INCOMPLETE`。state=NOT_READY。
3. `status=CANCELLED`：blocker `DECISION_CANCELLED`。state=NOT_READY。
4. 否则（CONFIRMED/CLOSED）：先读 orders/fills 与 review。**先判 `status==CLOSED`**：若 `review == null` → blocker `STATE_INCONSISTENT`、state=NOT_READY（不是 LEGACY_READ_ONLY，也不进入 READY）；若 `review != null && snapshot == null` → state=LEGACY_READ_ONLY、canReview=false、blockers=[]（旧已复盘只读）；若 `review != null && snapshot != null` → 后续按 REVIEWED 处理。旧 CONFIRMED 无 link 继续按下列通用规则。
5. **LINK_INTEGRITY**：对每条 linked order 检查 account 与 decision.account 一致、code 在 items、side ∈ BUY/SELL、executionPolicy 为 NEXT_OPEN（若历史数据不满足）→ 任一失败加 `LINK_INTEGRITY_ERROR`（最高优先）。
6. `linkedOrderCount==0` → blocker `NO_LINKED_ORDERS`；nextStep 根据 `executionWindow.passed`：false“创建 NEXT_OPEN 委托并填 decisionId、signalDate=决策日”；true“执行日已过，请新建决策或带 reason 取消本决策（如可取消）”。action `CREATE_LINKED_ORDER` / `CREATE_DECISION`。
7. 有订单但 `fillCount==0`：有任一 status ∈ {NEW, PARTIALLY_FILLED} → `ORDERS_PENDING_EXECUTION`（nextStep 到执行日 execute）；否则（全部 CANCELLED/REJECTED/EXPIRED）→ `ORDERS_TERMINATED_NO_FILL`（nextStep 新建决策/查明原因，不存在重试同一 T+1 的路径）。
8. 有成交但 BUY qty==0 → `NO_BUY_FILL`。
9. 对每个 item code：`buyQty != sellQty`（含无 SELL / 部分未卖）或 `sellQty==0` → `NOT_CLOSED`（nextStep：按退出策略创建带同一 decisionId 的 SELL 委托；数量≤已买成交）；把 openQty = Σ(buy−sell) 放 counts。**总合计相等但单股不相等也不放行**。
9b. 任一 linked order 仍为 `NEW`/`PARTIALLY_FILLED` → 加 `ORDERS_PENDING_EXECUTION`（即使已有成交/已闭合，也要等执行或当日末过期）；不得进入 READY。
10. 若 `status==CLOSED`：`review==null` 已在 step 4 标 `STATE_INCONSISTENT`（保持 NOT_READY）；`review!=null` 且非 legacy → state=REVIEWED、canReview=false（已复盘只读，不再写）。
11. 无 blocker 且 `status==CONFIRMED`：review==null → state=READY、canReview=true；review!=null（异常）→ REVIEWED。
12. `canCancel = status==DRAFT || (status==CONFIRMED && linkedOrderCount==0 && review==null)`。

**Warnings（不影响 state）：**
- `NON_FORMAL_SAMPLE`：任一 linked order 的 `order_type != 'MARKET'`（非 NEXT_OPEN 已被 link 校验拒绝，仍作防御）。`formalSample = !hasNonFormal`。
- `HAS_CANCELLED_OR_REJECTED_ORDERS`：存在 status ∈ {CANCELLED,REJECTED}。
- `PARTIAL_FILL_REMAINING_EXPIRED`：存在 EXPIRED 且 filled_qty>0。
- `NO_REVIEW_AUDIT`：state=REVIEWED 且 reviewAuditCount==0。
- `LEGACY_SNAPSHOT_MISSING`：snapshot 缺失（旧数据）。
- `BACKFILL_NON_FORMAL`：decision.backfill=1（回溯，不进入正式样本）。
- `NON_FORMAL_TEMPORAL`：dataCutoff 晚于 decisionDate 23:59:59（formalEligible=false）。

**`executionWindow`：** `decisionDate` → `market_calendar` 的最小 `trade_date > decisionDate AND is_open=1` 为 `nextTradingDate`（无则 null）；`today=LocalDate.now(clock)`；`passed = nextTradingDate != null && today.isAfter(nextTradingDate)`（执行日当天仍可建单/执行）。不靠系统时钟判断复盘是否可做。

**正式样本资格（v1.1/v1.2）：** `formalEligible = !decision.backfill && decision.data_cutoff <= decisionDate 23:59:59 && snapshot != null && snapshot.captureStage == 'CREATE'`。旧数据（无 snapshot）/backfill/截止晚于决策日一律 false；**A2 只作资格，3-09 只接受 `formalEligible=true`** 且仍需 NEXT_OPEN+MARKET、样本门槛；非回溯历史 RULE run 在 create 即 1000，**无 RULE replay 例外**。

**返回字段（同 §4.8）：** `decisionId, generatedAt, legacy, formalEligible, state, canReview, canCancel, primaryBlocker, blockers[], warnings[], counts{}, executionWindow{}, reviewCount, reviewAuditCount, latestReviewId`。`counts` 固定：`plannedQty, linkedOrderCount, orderStatusCounts{}, linkedFillCount, buyQty, sellQty, openQty, buyAmount, sellAmount, fees, boundBuyQty, boundSellQty, reviewCount, reviewAuditCount`。无成交时已计算合计为 0 的金额返回 0；缺失/不可得才用 null（不能用 0 冒充未知）。

### 3.8 逐笔复盘（link-based，写一次）

**调用：** `POST /quant/decisions/{decisionId}/review`。处理：

1. 先校验请求格式（reviewDate 格式/≥decisionDate；exitReason ∈ 既有枚举；followUp ∈ 既有枚举）→ 格式错 1000。未知字段忽略（Jackson 默认）。
2. 事务内：`selectDecisionForUpdate`；若 DRAFT/CANCELLED → 走 precheck 的 NOT_READY 结果（不写，resultCode=0），不抛 1000；decision 不存在→1000。
3. 计算 `precheck`；若已有 review：返回 `{applied:false,outcome:'ALREADY_REVIEWED',review:<原>,precheck,reviewCount:1}`（不写任何表）。若 `precheck.state != READY`：返回 `{applied:false,outcome:'NOT_READY',review:null,precheck}`，不写。
4. 取数：`SELECT ... FROM trade_order WHERE decision_id=#{decisionId} AND account_id=#{accountId} ORDER BY order_id`；`SELECT f.* FROM trade_fill f JOIN trade_order o ON o.order_id=f.order_id WHERE o.decision_id=#{decisionId} AND o.account_id=#{accountId} ORDER BY f.trade_date, f.fill_id`。**绝不出现 `strategy` 条件**。
5. 计算与原 PHASE2-19 相同：逐 code buy/sell qty/amount/fees；netPnl、netReturn、benchmark(000300 decision→reviewDate)、excess、MAE/MFE（decisionDate..reviewDate 高低价 / buyAvg）、openGapPct（现有公式：reviewDate 当日 open / buyAvg−1；注意与 preview 的 openGap 含义不同，沿用旧 review）、win、exitReason、followUp、followUpNote。复核 `allBuy>0 && allSell>0` 且 per-code buy==sell；不满足则 precheck NOT_READY（上面已先判）。
6. `detail_json`：保留旧 `items[]`（逐股字段不变）；`orderCount`=关联订单数，`fillCount`=关联成交数；新增 `linkedOrderIds[]`、`linkedFillIds[]`、`computedBy:'A2_LINKED'`、`reviewDateBasis` 等可选。`input_digest = sha256(按 fillId 排序的 'fillId|orderId|qty|amount|commission|stampDuty|transferFee|tradeDate' 各行连接)`，写 `input_digest` 列。
7. `reviewId='QRV-'+IdGeneratorUtil.getId()`；insert `quant_decision_review`（含 reviewed_by=operator、input_digest；所有既有列照旧），`decision.status='CLOSED'`（仅从 CONFIRMED）；`audit_log DECISION_REVIEWED`（含 reviewId、reviewDate、netPnl、orderCount、fillCount）。
8. 返回 `{applied:true,outcome:'REVIEWED',precheck:<重算后 state=REVIEWED>,review:<新> ,reviewCount:1}`。

**幂等：** 无 `requestId` 也可：第二次 POST 发现已有 review → ALREADY_REVIEWED，无写入。不得调用 `deleteReview`。原 `QuantDecisionService.review` 的 strategy 查询与 delete 逻辑移除（可保留旧私有方法仅测试引用？不建议，删）。

**统计：** `GET /quant/decisions/stats` 仍用 `quant_decision_review` 的唯一性；不改 SQL 逻辑（如把 `SELECT` 列加 reviewed_by 无影响）。`review` 旧字段语义保持（exitReason 默认 MANUAL 等）。

### 3.9 复盘审核（append-only）

**校验（顺序）：**
1. decision 存在且 `selectDecisionForUpdate` 加锁（与 review 并发串行）；`quant_decision_review` 必须存在（否则 1000 `需先生成复盘，才能追加复盘审核`）。
2. `reviewId` 必填且等于该决策的 review.reviewId；不等 → 1000（`reviewId 与当前复盘不一致`）。
3. `processVerdict ∈ {COMPLIANT, DEVIATION, UNKNOWN}`；若 DEVIATION，`processNote` trim 非空 1..1000；其他可空 ≤1000。
4. `judgmentVerdict ∈ {RIGHT, WRONG, MIXED, INCONCLUSIVE}`；`judgmentBasis` trim 1..2000 必填。
5. `attribution[]`（≤8 项）：`code ∈ {THESIS, DATA, EXECUTION, RISK_CONTROL, TIMING, MARKET_NOISE, PROCESS, OTHER, NONE}`；非 NONE 的 `note` 1..500 必填；`judgmentVerdict ∈ {WRONG, MIXED}` 时至少 1 项 code ≠ NONE 且 note 非空（`错误归因至少选择一项（非 NONE）并说明`）；RIGHT 时可空/可 NONE。
6. `sampleLimitations[]` 1..10 条、每条 trim 1..500；`nextLessons[]` 1..10 条、每条 trim 1..500。`evidenceRefs[]` 0..20 条、每条 ≤200。
7. `requestId` 可选、trim ≤64；先算 `request_hash`（按 §2.6，不含 auditNo/auditId/时间/operator/requestId）。**content_hash 含 auditNo，不参与幂等比较。**
8. **先查 requestId、再分配 auditNo：** 在决策行锁内，若 requestId 非空先 `selectReviewAuditByRequestId(decisionId, requestId)`。已存在：`request_hash` 相同 → 原记录（原 auditId/auditNo）返回，`idempotent=true`，不分配/不插入；不同 → 1000 `requestId 已用于另一次复盘审核`。不存在：才计算 `audit_no=COALESCE(MAX(audit_no),0)+1` 并 insert（写 request_id、request_hash）；`requestId` 为空不查直接追加新 audit_no。
9. 同一 decision 可追加多条（不同 requestId/无 requestId → 不同 `audit_no`）；`audit_id='QRA-'+IdGeneratorUtil`；`audit_no` 唯一键防并发重号。`contentHash` 按 §2.6 定义（含 auditNo）；写 operator（必须非空）、created_at、可选 requestId/request_hash；写 `audit_log DECISION_REVIEW_AUDITED`（detail ≤500：auditId/auditNo/processVerdict/judgmentVerdict/reviewId）。
10. 并发：决策行锁串行；`UNIQUE(decision_id, request_id)` 是最后防线。插入遇 `DuplicateKeyException` 时回滚该次请求后按 requestId 重读：request_hash 相同 → 返回原 audit（idempotent=true）；不同 → 1000；不得返回 500 或重复 audit_no。响应含全部输入字段 + `auditId/auditNo/operator/createdAt/contentHash/idempotent`。不改变 decision 状态、不改 existing audit。

**不变量测试：** 同 requestId 重试返回原 auditId/auditNo 且不增行（先查 requestId、用 request_hash 比较，不因 MAX+1 的 auditNo 变化误判）；同 requestId 异内容 1000；并发唯一键同内容重读幂等/异内容 1000；WRONG 无归因被拒；DEVIATION 无 processNote 被拒；sampleLimitations/nextLessons 空数组被拒；无 review 被拒；不同 reviewId 被拒。

### 3.10 FE-6 今日决策台读模型（`GET /quant/decisions/attention`）

- 输入参数：可选 `accountId`、`limit`（1..100，默认 50）。只取状态 DRAFT/CONFIRMED 的决策；不提供 includeClosed 参数。只读，无写。
- 取 qd 状态为 DRAFT/CONFIRMED 的决策（account 过滤），按 `created_at DESC, decision_id DESC`；对每条调用同一 `DecisionPrecheckService`（与 detail/precheck 完全一致）。统计先做全量分类再按 limit 截断；`counts` 取截断前总数。
- 分类：
  - `DRAFT` → `DECISION_PENDING_CONFIRM`（severity `MEDIUM`），nextStep 取 precheck 主 blocker / 人工确认；
  - `CONFIRMED` 且 `state==READY` → `DECISION_READY_TO_REVIEW`（`MEDIUM`）；
  - `CONFIRMED` 且 precheck 主 blocker = `ORDERS_PENDING_EXECUTION` → `DECISION_PENDING_EXECUTION`（`LOW`）；
  - `CONFIRMED` 的其余（NO_LINKED_ORDERS / ORDERS_TERMINATED_NO_FILL / NO_BUY_FILL / NOT_CLOSED / LINK_INTEGRITY_ERROR / STATE_INCONSISTENT）→ `DECISION_CLOSURE_EXCEPTION`（`HIGH`）；
  - 其它（如 CLOSED 已在后续步骤到达）不纳入。
- 每条字段：`id=cardId='QDC-'+decisionId+'-'+分类短码`、`type`、`severity`、`title`、`status=decision.status`、`state=precheck.state`、`occurredAt`（confirmedAt 或 createdAt，取有值的第一个）、`dataAsOf=decision.dataCutoff`、`subjectRef={type:'QUANT_DECISION',id:decisionId}`、`accountId`、`decisionDate`、`executionDate`（calendar 下一交易日，null 则未知）、`primaryBlocker`、`nextStep`、`actions[{code,label}]`。`actions` 只表示入口，权限由 FE 结合当前用户决定；不自动执行。
- 动作映射：`OPEN_DECISION_360` 总是；DRAFT 可 `EDIT_MEMO`（缺 memo）/`CONFIRM_DECISION`；`NO_LINKED_ORDERS` 且窗口未过 → `CREATE_LINKED_ORDER`，窗口已过 → `CREATE_DECISION`；`NOT_CLOSED` → `CREATE_LINKED_ORDER`；`ORDERS_PENDING_EXECUTION` → `OPEN_ORDERS`；READY → `OPEN_REVIEW`；`canCancel` → `CANCEL_DECISION`。
- 响应：`{generatedAt, asOf:'yyyy-MM-dd', counts:{total,pendingConfirm,pendingExecution,closureExceptions,readyToReview}, items:[...]}`；`counts.total` = 四类之和；`items.length <= limit`。无卡片时 items=[]，FE 显示“今天无需行动”（不是错误）。
- 性能：dev 决策数量很小；实现可用逐条 precheck（N 次查询）。若以后数量大，可在后续换成聚合 SQL；A2 不预优化/不改写既有列表。

### 3.11 Trade：决策绑定校验（`TradeOrderService` + `DecisionLinkMapper`）

**入口：** `OrderCreateRequest.decisionId`（trim、非空转 null）；`OrderAmendRequest.decisionId` 仅用于拒绝（可选字段，非空 → 1000），不写入/改绑。

**创建时的位置：** 现有顺序（字段校验 → NEXT_OPEN 分支/tradeDate/portfolio 归属 → portfolio 风控 → insert/ops）中，在 **portfolio 风控之前、insert 之前**加上：若 decisionId 非空 → `decisionLinkValidator.validateForCreate(...)`（同事务、已 `selectDecisionForUpdate`）。若失败抛 BizException，整个事务回滚（risk 即使已算也无写入）。**校验顺序实际以现有代码结构实现为准，但必须在 insert 之前、锁住决策行后完成所有数量计算。**

**伪代码：**

```text
validateForCreate(decisionId, accountId, code, side, qty, orderType, executionPolicy, signalDate, tif):
  d = linkMapper.selectDecisionForUpdate(decisionId)   // SELECT ... FROM quant_decision WHERE decision_id=? FOR UPDATE
  if d == null -> 1000 量化决策不存在
  if d.status != 'CONFIRMED' -> 1000 决策不是 CONFIRMED（当前 X），不能关联委托
  if d.source not in (RULE,MANUAL) -> 1000
  if d.account_id != accountId -> 1000 账户与决策不一致（决策 account，委托 account）
  if executionPolicy != NEXT_OPEN -> 1000 关联决策的委托必须使用 executionPolicy=NEXT_OPEN
  if tif != DAY or signalDate == null -> 相应既有 NEXT_OPEN 错误（create 已有）
  item = linkMapper.selectItem(decisionId, code) or -> 1000 标的不属于该决策
  if side == 'BUY':
     if !signalDate.equals(d.decision_date) -> 1000 BUY 委托 signalDate 必须等于决策日 T
     used = linkMapper.sumLinkedOrderQty(decisionId, code, 'BUY', excludeOrderId=null)  // 占用数量按 §3.11 的 CASE（部分成交终态只计 filled_qty）
     if used + qty > item.planned_qty -> 1000 超出决策计划数量：已用 X，本次 Y，计划 Z
  else if side == 'SELL':
     if signalDate.isBefore(d.decision_date) -> 1000 SELL signalDate 不能早于决策日
     bought = linkMapper.sumLinkedBuyFilledQty(decisionId, code)  // join fill; side BUY
     sold = linkMapper.sumLinkedOrderQty(decisionId, code, 'SELL', excludeOrderId=null)
     if sold + qty > bought -> 1000 SELL 数量超过该决策已买入成交数量：可卖 X，本次 Y
  else -> 1000（side 已被现有校验限制）

// amend(qty 变化，且该 order.decision_id != null)：
  d = selectDecisionForUpdate(order.decision_id) ; must status=CONFIRMED (否则 1000)
  if newQty != null: 重算 used(exclude self) / bought / sold(exclude self) 后按上规则判定；不改 decision_id
```

**SQL 口径（写入 §5 的 mapper）：**

```sql
-- create/amend 共用同一占用表达式（mapper fragment/helper；不得两处不同）：
--   CASE WHEN status IN ('NEW','PARTIALLY_FILLED','FILLED') THEN qty
--        WHEN status IN ('CANCELLED','REJECTED','EXPIRED') THEN GREATEST(COALESCE(filled_qty,0),0)
--        ELSE qty END
-- BUY 已用（有效占用）：当次为创建时 excludeOrderId 可忽略；amend 需 AND order_id <> #{excludeOrderId}
SELECT COALESCE(SUM(CASE WHEN status IN ('NEW','PARTIALLY_FILLED','FILLED') THEN qty WHEN status IN ('CANCELLED','REJECTED','EXPIRED') THEN GREATEST(COALESCE(filled_qty,0),0) ELSE qty END),0)
  FROM trade_order
 WHERE decision_id=#{decisionId} AND code=#{code} AND side='BUY'
   /* AND order_id <> #{excludeOrderId} */

-- SELL 已用（同占用口径）与 BUY 已成交
SELECT COALESCE(SUM(CASE WHEN status IN ('NEW','PARTIALLY_FILLED','FILLED') THEN qty WHEN status IN ('CANCELLED','REJECTED','EXPIRED') THEN GREATEST(COALESCE(filled_qty,0),0) ELSE qty END),0)
  FROM trade_order
 WHERE decision_id=#{decisionId} AND code=#{code} AND side='SELL'
   /* AND order_id <> #{excludeOrderId} */

SELECT COALESCE(SUM(f.qty),0) FROM trade_fill f JOIN trade_order o ON o.order_id=f.order_id
 WHERE o.decision_id=#{decisionId} AND f.code=#{code} AND f.side='BUY'

-- 统一锁（跨模块只读 + 行锁，不写 quant 表）
SELECT decision_id, account_id, decision_date, status, source, rule_id, rule_version, run_id
  FROM quant_decision WHERE decision_id=#{decisionId} FOR UPDATE
```

- **占用数量（create/amend 共用 SQL/CASE，v1.1 修订）：** `NEW`/`PARTIALLY_FILLED`/`FILLED` 计整笔 `qty`；`CANCELLED`/`REJECTED`/`EXPIRED` 只计 `GREATEST(COALESCE(filled_qty,0),0)`（已成交部分不释放，未成交部分释放）。`filled_qty > qty` 视为不一致并阻断。BUY 数量封顶来自 `quant_decision_item.planned_qty`；SELL 封顶来自已关联 BUY 的 `trade_fill.qty` 实际成交，减已关联 SELL 的**占用数量**。
- **不采用 `GREATEST(qty, filled_qty)`：** 那会把已撤销/拒绝的未成交部分也当作占用，违背“仅未成交部分释放”；`filled_qty > qty` 属数据不一致，**阻断**而不是取大值吞掉。create 与 amend 必须调用同一个 mapper fragment/helper，SQL 断言/单测两处都验证。
- 同一决策、同 code、同日多次订单都走同一锁，保证并发不超发。**锁后求和必须用当前读**：`SELECT qty, ... FROM ... FOR UPDATE` 后 Java 求和（见 §6.3），不能依赖 RR 下可能已打开的旧快照。若锁等待超时/异常 → 1000，整体回滚。
- 创建成功：`insertNewOrder(..., decision_id)`；现有 `source = strategy==null ? MANUAL : STRATEGY` 不改（decision 关联不依赖 strategy）；`ORDER_CREATED` 的 `trade_ops_log.detail` 追加 ` decisionId=…`；若 decisionId 非空，额外写 `audit_log` `DECISION_ORDER_BOUND`（operator、entity_type='TRADE_ORDER'、entity_id=orderId、detail JSON ≤500：decisionId/accountId/code/side/qty/signalDate）。
- 迁移/旧数据：`decision_id` 为 NULL 的委托不参与任何 link 校验；`strategy=…` 仍可显示但不再影响 review/360。`amend` 对旧 order 无 decision_id 的行为不变。不提供补绑接口。
- 未改变 `execute`：它只按既有 NEXT_OPEN 规则处理，成交自动属于其 order，review 通过 join 取到；无需在 fill 上写 decision_id。

### 3.12 Decision 360 的装配与 legacy

**读查询：**
1. `selectDecision`、`listItems`（按 decisionId）；`selectSnapshot`（可空）；`selectLatestMemo`（可空）；`selectReview`（可空）；`selectReviewAudits`（audit_no 升序）。
2. `listLinkedOrders(decisionId, accountId)` + `listLinkedFills(decisionId, accountId)`（与 review 相同的 join；**无 strategy**）；`listVoucherLinks(fillIds)` + `journal_entry` 头（entry_id / voucher_no / entry_date / status / total_debit / total_credit；如需行明细再做二次查询，默认不内嵌全部行）。
3. `listTradeOps(orderIds)`（`entity_id IN orderIds`，按时间倒序限 200）；`listAuditLog(decisionId + orderIds + fillIds)`（按时间倒序限 200）。
4. `legacy`：`snapshot == null` 即 `true`（旧 CONFIRMED/CLOSED）；不因 `memo` 有无而改变。legacy 时 `legacyCompat.strategyMatchedOrderIds = SELECT order_id FROM trade_order WHERE strategy=#{decisionId} AND account_id=#{accountId}`（只读）并带 `notice`；**不**把这些送入 `execution.orders`。
5. legacy 的旧 review：保留 `review` 结果并加 `legacy:true`；`reviewAudits` 仍为空/少。旧 review 的 `detail` 解析同旧逻辑。

**拼装要点：**
- `decisionDoc` = `memo`（最新 memo 行：`memoId/memoVersion/state/content/contentHash/createdBy/createdAt/frozenBy/frozenAt`） + `snapshot`（若存在；把各 JSON 列解析为对象，并带 `contentHash=snapshot_hash`、`captureStage`、`metricsDefinitionComplete`、`createdAt`、`frozenAt`） + `completeness {frozen: snapshot!=null && frozenAt!=null, memoFrozen: memo.state=='FROZEN'}` + `provenance{}`（`roundingNote` 在 snapshot 内）。
- `provenance` 统一枚举（v1.1）：`AUTHORED`（当时人写 memo）/ `RULE_METADATA`（规则/指标元数据原文）/ `SNAPSHOT_FACT`（当时快照事实/输入）/ `DERIVED`（由快照/运行结果机械计算）/ `NOT_APPLICABLE`（MANUAL 无规则/指标/因子）/ `MISSING`（未记录）；旧值 `RULE_DERIVED`/`MANUAL_INPUT`/`FACT` 一律废弃。取值规则：有 memo 对应文本且非空 → `AUTHORED`；RULE 有 rule.description → question=`RULE_METADATA`；无 memo 的 thesis → `DERIVED`（由 snapshot.rule + run facts 机械拼接）；dataCutoff/universe/constraints/exitPolicy → `SNAPSHOT_FACT`；ruleVersion/metrics → `RULE_METADATA`（MANUAL → `NOT_APPLICABLE`）；factorTrace/calculation/notSelected → `DERIVED`（MANUAL factorTrace → `NOT_APPLICABLE`）；无 → `MISSING`。每项缺失在顶层 `missing[]` 列出（`{field,reason}`）。
- `execution.orders[]`：字段包括 orderId/accountId/code/name?（name 可从 items/标的补，可为空）/side/orderType/price/qty/filledQty/filledAmount/avgFillPrice/status/rejectReason/tradeDate/signalDate/executionPolicy/portfolioId/createdBy/createTime/decisionId/fills[]（fillId/price/qty/amount/commission/stampDuty/transferFee/tradeDate/tradeTime）。只由 `decision_id` 取。
- `execution.vouchers[]`：`fillId, entryId, voucherNo, entryDate, status, totalDebit, totalCredit`（无 link → 不出现在数组）；可选 `execution.voucherGaps[]` 列有 fill 无 link 的 fillId（只读提示，不算 blocker）。
- `execution.reconciliation[]`：按 decision items 的 code：`{code, plannedQty, linkedBuyQty, filledBuyQty, linkedSellQty, filledSellQty, openQty, buyAmount, sellAmount, fees}`；`linked*` 含所有关联委托（含撤/拒，透明）；`filled*` 是实际 fill qty；`openQty=filledBuy−filledSell`。不写 0 给不存在的数据：缺失为 null；没有 items 的 code 不列。`summary` 同源合计。
- `timeline[]`：将所有可确定的事件按时间升序（同一时间按 type 固定次序）：created、每个 memo 版本创建、confirmed、orders created（每单）、fills（trade_time）、vouchers（link create_time）、review、每个 reviewAudit、cancelled。每项 `{at,type,refId,title,actor}`；无时间的字段不编造（如旧行 confirmedAt null → 不产生 confirmed 时间线）。
- 顶层 `missing[]` 包含：`snapshot`（旧）、`memo`（未写）、`review`（未复盘）、`voucher`（无链接）等；由服务按实际 null 计算。**不是错误**，接口成功返回。

---

## 四、API 契约（经 gateway 9000；quant 9045 / trade 9040）

### 4.1 通用约定

- 全部走网关 `http://localhost:9000`，统一 `Result<T>{resultCode,errorCode,errorInfo,data}`：成功 `resultCode=0`；业务失败 `resultCode=1,errorCode=1000,errorInfo=<中文原因>`；不新增错误码体系。
- 写接口 headers：`Authorization: Bearer …`（网关转成 JWT 鉴权并用 `X-User-Roles`/`X-User-Name` 注入下游）；直连 9045/9040 做测试时需显式带 `X-User-Roles` 与 `X-User-Name`。网关会覆盖外部伪造的这两个头。
- 读接口仅 JWT 登录；无需新增权限。所有分页只在现有声明支持处；`decisions` 列表仍 `limit`（1..100）不做服务端分页；attention 的 limit 规则见 §4.12。
- 时间/金额格式沿用现有 API-DOCUMENT 与 quant 响应（本文示例为语义展示，以 API-DOCUMENT 最终文本为准）；`dataCutoff` 入参为 ISO-8601 带 +08:00。
- 所有新增路由放在现有 `QuantDecisionController`（`/quant/decisions`）下；`GET /quant/decisions/attention` 与 `/stats` 同理是精确路径，优先于 `/{decisionId}`。

### 4.2 端点总表

| 方法 | 路径 | 状态 | 权限 | 成功响应 `data` |
|---|---|---|---|---|
| POST | `/quant/decisions` | 改 | QUANT_MANAGE + operator | detail（§4.7） |
| POST | `/quant/decisions/manual` | 新 | QUANT_MANAGE + operator | detail（§4.4/4.7） |
| PUT | `/quant/decisions/{decisionId}/memo` | 新 | QUANT_MANAGE + operator | memo 记录（§4.5） |
| POST | `/quant/decisions/{decisionId}/confirm` | 改 | QUANT_MANAGE + operator | detail |
| POST | `/quant/decisions/{decisionId}/cancel` | 改 | QUANT_MANAGE + operator | detail |
| GET | `/quant/decisions` | 改 | JWT | 列表（加 source 过滤） |
| GET | `/quant/decisions/{decisionId}` | 改 | JWT | detail（加 memo/precheck/legacy） |
| GET | `/quant/decisions/{decisionId}/preview` | 不变 | JWT | 原 preview |
| GET | `/quant/decisions/stats` | 不变（查询逻辑仍唯一） | JWT | 原 stats 字段 |
| GET | `/quant/decisions/{decisionId}/review-precheck` | 新 | JWT | precheck（§4.8） |
| POST | `/quant/decisions/{decisionId}/review` | 改 | QUANT_MANAGE + operator | review outcome（§4.9） |
| POST | `/quant/decisions/{decisionId}/review-audits` | 新 | QUANT_MANAGE + operator | audit（§4.11） |
| GET | `/quant/decisions/{decisionId}/360` | 新 | JWT | Decision 360（§4.10） |
| GET | `/quant/decisions/attention` | 新 | JWT | 卡片读模型（§4.12） |
| POST | `/trade/orders` | 改 | TRADE_ORDER | 原详情 + decisionId |
| GET | `/trade/orders`、`/trade/orders/{orderId}` | 改 | JWT | 原响应 + decisionId；列表可选 decisionId 过滤 |

### 4.3 `POST /quant/decisions`（RULE 创建，增量）

请求：原字段 `runId, accountId, totalBudget, maxItems?, exitPolicy?, note?` + 可选 `experimentId`（≤40）+ 可选 `backfill`（bool 默认 false）、`backfillReason`（backfill=true 时 1..500）。示例：

```json
{
  "runId": "QRUN-20261223221053891405",
  "accountId": "SIM-001",
  "totalBudget": 100000,
  "maxItems": 10,
  "exitPolicy": {"takeProfitNetPct":0.005,"stopLossPct":0.03,"stopRule":"T+1_OPEN_GAP_OR_INTRADAY","timeExit":"T+1_CLOSE"},
  "note": "规则选股",
  "experimentId": null,
  "backfill": false,
  "backfillReason": null
}
```

- 响应：`detail`（§4.7）；其中 `decision.source='RULE'`，同时已生成 snapshot（§3.4）和 reviewPrecheck。可选择再 `PUT memo`。
- 新增校验：run.tradeDate 为交易日（`market_calendar`）；**非回溯 `run.tradeDate == today`，否则 1000；`run.tradeDate != today` 必须 `backfill=true` + `backfillReason`（1..500），→ backfill=1、captureStage=BACKFILL、formalEligible=false**；experimentId ≤40；`maxItems` 为空仍默认 10（原逻辑）。

### 4.4 `POST /quant/decisions/manual`（新）

请求：

```json
{
  "accountId": "SIM-001",
  "decisionDate": "2026-12-25",
  "dataCutoff": "2026-12-25T15:00:00+08:00",
  "totalBudget": 100000.00,
  "exitPolicy": {"takeProfitNetPct":0.005,"stopLossPct":0.03,"stopRule":"T+1_OPEN_GAP_OR_INTRADAY","timeExit":"T+1_CLOSE"},
  "note": "人工研究记录",
  "experimentId": null,
  "backfill": false,
  "backfillReason": null,
  "items": [
    {"code": "600036", "plannedQty": 300},
    {"code": "600000", "targetWeight": 0.15, "note": "可空"}
  ],
  "memo": {
    "question": "问题/假设",
    "thesis": "理由/逻辑",
    "assumptions": ["可空"],
    "evidence": ["当时依据（至少一条）"],
    "invalidation": ["失效条件（至少一条）"],
    "alternatives": [{"code": "601398", "reason": "为什么没选它"}],
    "risks": ["可空"],
    "note": "可空"
  },
  "sourceRefs": [
    {"type": "ANNOUNCEMENT", "id": "ANN-..."},
    {"type": "ALERT", "id": "ALT-..."}
  ]
}
```

| 字段 | 规则 |
|---|---|
| accountId | 必填、存在 |
| decisionDate | 必填、必须是交易日；参考价 = 当日 `market_daily_bar.close` |
| dataCutoff | 可空；默认 `decisionDate 15:00`；≥ 当日 15:00 且 ≤ now；正式资格另需 cutoff ≤ decisionDate 23:59:59；见 §3.3 |
| totalBudget | 必填 >0；存 2 位 |
| exitPolicy | 可空 → 默认同 RULE；对象原样存 |
| items | 1..100、code 唯一、每项 `plannedQty` 与 `targetWeight` 恰给一个（规则见 §3.3）；`note` 可空不落库 |
| memo | 可空；给了则按 §3.5 规范化并作为 memo v1 DRAFT；未给则无 memo（confirm 会被拒） |
| sourceRefs | 可空；≤20；type 仅 ANNOUNCEMENT/ALERT；id 必须存在；`capturedAt` 取源首次采集时间且 ≤ min(dataCutoff, decisionDate 23:59:59)，否则 1000 |
| experimentId | 可空 ≤40 |
| backfill | 可空 bool，默认 false；非回溯 MANUAL decisionDate 必须 today、非回溯 RULE run.tradeDate 必须 today；历史数据必须 true 并填 reason |
| backfillReason | backfill=true 时必填 1..500；否则可空 |

响应（`detail`，字段与现有对齐并新增）：`decision.ruleId=null`、`ruleVersion=null`、`runId=null`、`source='MANUAL'`、`maxItems=null`、`experimentId` 等；items 的 `rankNo` 为请求顺序、`score=null`、`triggered=1`、`targetWeight`/`plannedQty`/`referencePrice`/`estimatedAmount` 由 §3.3 计算；`memo` 为 v1 或 null；`decision` 含 `backfill`/`backfillReason`；`reviewPrecheck` 为 `NOT_READY/NOT_CONFIRMED`。HTTP 状态仍 200（网关 Result 语义），失败为 resultCode=1 errorCode=1000。

### 4.5 `PUT /quant/decisions/{decisionId}/memo`（新）

请求体（全量替换，字段即 §3.5；缺省视为空/null；忽略未知字段）：

```json
{
  "question": "问题/假设",
  "thesis": "理由/逻辑",
  "assumptions": ["..."],
  "evidence": ["..."],
  "invalidation": ["..."],
  "alternatives": [{"code": "601398", "reason": "..."}],
  "risks": ["..."],
  "note": "..."
}
```

响应 `data`：

```json
{
  "decisionId": "QD-...",
  "memoId": "QDM-...",
  "memoVersion": 2,
  "state": "DRAFT",
  "content": { "schemaVersion":"a2-memo-v1", "question":"...", "thesis":"...", "assumptions":["..."], "evidence":["..."], "invalidation":["..."], "alternatives":[{"code":"601398","reason":"..."}], "risks":["..."], "note":"..." },
  "contentHash": "<sha256>",
  "createdBy": "alice",
  "createdAt": "...",
  "frozenBy": null,
  "frozenAt": null
}
```

- 仅 DRAFT 可写（否则 1000 `已确认/已取消的决策不可修改决策说明书`）；每次成功 `memo_version+1`（新行），不覆盖旧版本。确认后再 PUT → 1000；原冻结内容的 hash 不变。**写事务先 `selectDecisionForUpdate` 重查 DRAFT，`memo_version` 仅在锁内分配（§3.5）；与 confirm/cancel 并发由决策行锁串行，`UNIQUE(decision_id, memo_version)` 冲突 → 1000 并发重试且不留半成品。**

### 4.6 confirm / cancel（语义修改）

- `POST /quant/decisions/{decisionId}/confirm`：无请求体；QUANT_MANAGE + operator。返回 detail。仅 DRAFT。MANUAL 必须已有满足最小 memo；快照存在且 `data_cutoff` 一致；写入冻结与确认留痕；失败 1000 给出缺项/原因。
- `POST /quant/decisions/{decisionId}/cancel`：请求体可空或 `{ "reason": "..." }`。DRAFT：可取消（reason 可空）；CONFIRMED：必须 reason 1..500、零关联委托、无 review；其它状态 1000。返回 detail（`status`、`cancelledBy/At/cancelReason`）。

### 4.7 列表 / 详情 / 统计（增量）

**`GET /quant/decisions`**：查询参数增加可选 `source=RULE|MANUAL`（大小写归一化，非法 1000）；其它 `accountId/date/status/limit` 不变。列表项 `decision` 投影新增：`source, experimentId, confirmedBy, confirmedAt, cancelledBy, cancelledAt, cancelReason, backfill, backfillReason`；`ruleId/ruleVersion/runId` 可 null。

**`GET /quant/decisions/{decisionId}`**：仍 `{decision, items, review}`，新增顶层：
```json
{
  "decision": { "decisionId":"QD-...", "accountId":"SIM-001", "source":"RULE", "ruleId":"QR-...", "ruleVersion":1, "runId":"QRUN-...", "experimentId":null, "backfill":false, "backfillReason":null,
                "decisionDate":"2026-12-25", "dataCutoff":"...", "totalBudget":100000.00, "maxItems":10, "exitPolicy":{...},
                "status":"CONFIRMED", "note":"...", "createdBy":"alice", "createdAt":"...", "updatedAt":"...",
                "confirmedBy":"alice", "confirmedAt":"...", "cancelledBy":null, "cancelledAt":null, "cancelReason":null },
  "items": [ ... 原字段 ... ],
  "review": null,
  "memo": { "memoId":"QDM-...", "memoVersion":1, "state":"FROZEN", "content":{...}, "contentHash":"...", "frozenAt":"...", "frozenBy":"alice" },
  "reviewPrecheck": { /* 同 §4.8 */ },
  "legacy": false
}
```
- `review` 非空时在原字段上加 `reviewedBy`、`inputDigest`、`legacy`（旧决策 true），`detail` 解析不变；`memo` 最新版本（无则 null）；`legacy = snapshot 不存在`。
- **`GET /quant/decisions/stats`**：响应字段/口径不变（`review` 仍唯一 → 无需改 SQL）；`decisions` 同时统计 RULE/MANUAL（原 count 已按 quant_decision，自然包含）。

### 4.8 `GET /quant/decisions/{decisionId}/review-precheck`（新）

返回 `data`（同时作为 detail 的 `reviewPrecheck`）：

```json
{
  "decisionId": "QD-20261223224905901357",
  "generatedAt": "2026-12-27T01:20:00+08:00",
  "legacy": true,
  "formalEligible": false,
  "state": "NOT_READY",
  "canReview": false,
  "canCancel": true,
  "primaryBlocker": "NO_LINKED_ORDERS",
  "blockers": [
    {"code":"NO_LINKED_ORDERS","message":"尚未关联任何委托且执行日已过","nextStep":"执行日已过：请新建决策或带 reason 取消本决策","action":"CREATE_DECISION"}
  ],
  "warnings": [{"code":"LEGACY_SNAPSHOT_MISSING","message":"该决策创建于决策说明书冻结前，未冻结输入快照"}],
  "counts": {
    "plannedQty": 1000, "linkedOrderCount": 0, "orderStatusCounts": {},
    "linkedFillCount": 0, "buyQty": 0, "sellQty": 0, "openQty": 0,
    "buyAmount": null, "sellAmount": null, "fees": null,
    "boundBuyQty": 0, "boundSellQty": 0,
    "reviewCount": 0, "reviewAuditCount": 0
  },
  "executionWindow": {"decisionDate":"2026-12-22","nextTradingDate":"2026-12-23","today":"2026-12-27","passed":true},
  "reviewCount": 0,
  "reviewAuditCount": 0,
  "latestReviewId": null
}
```

- `state`：`NOT_READY` | `READY` | `REVIEWED` | `LEGACY_READ_ONLY`。`canReview` 仅在 `READY` 为 true；`REVIEWED`（已复盘）为 false；`LEGACY_READ_ONLY` 仅 `CLOSED + review!=null + snapshot==null` 的旧数据；`CLOSED` 但无 review → `NOT_READY` + `STATE_INCONSISTENT`（不是 LEGACY_READ_ONLY）。`formalEligible` 见 §3.7 公式：false 只说明不是正式样本资格，不阻断复盘。
- blocker `code` 全集：`NOT_CONFIRMED`、`MEMO_INCOMPLETE`、`DECISION_CANCELLED`、`NO_LINKED_ORDERS`、`ORDERS_PENDING_EXECUTION`、`ORDERS_TERMINATED_NO_FILL`、`NO_BUY_FILL`、`NOT_CLOSED`、`LINK_INTEGRITY_ERROR`、`STATE_INCONSISTENT`；warning code 见 §3.7。
- `action` 值域：`CONFIRM_DECISION`、`EDIT_MEMO`、`CREATE_DECISION`、`CREATE_LINKED_ORDER`、`OPEN_ORDERS`、`VIEW_ORDERS`、`VIEW_EVIDENCE`（FE 据此展示按钮；不是自动动作）。`blockers[]` 按总体设计 §7.1 的优先级给出，`primaryBlocker = blockers[0].code`（无则 null）。
- 本接口永不因“无关联/未执行/未闭环”返回 1000；decision 不存在才 1000。

### 4.9 `POST /quant/decisions/{decisionId}/review`（语义修改）

请求（原字段不变，无新必填）：
```json
{ "reviewDate": "2026-12-29", "exitReason": "TIME_EXIT", "followUp": "HOLD", "followUpNote": "后续观点" }
```

三种成功响应（HTTP 200 / resultCode=0）：
```json
// 1) 成功写入（state 之前为 READY）
{ "decisionId":"QD-...", "applied":true, "outcome":"REVIEWED", "reviewCount":1, "review":{ /* 新 review 行，含 items 与 reviewId … */ }, "precheck": { "state":"REVIEWED", "canReview":false, ... } }
// 2) 未就绪：不写，不抛 1000
{ "decisionId":"QD-...", "applied":false, "outcome":"NOT_READY", "reviewCount":0, "review":null, "precheck": { /* §4.8，state=NOT_READY */ } }
// 3) 已复盘：原样返回，不覆盖
{ "decisionId":"QD-...", "applied":false, "outcome":"ALREADY_REVIEWED", "reviewCount":1, "review":{ /* 既有 review */ }, "precheck":{ "state":"REVIEWED", "canReview":false, ... } }
```

- `review` 对象与 detail.review 相同（含 `detail.items`、`orderCount/fillCount/linkedOrderIds/linkedFillIds`），新增 `reviewedBy`、`inputDigest`。
- 格式错误（reviewDate 早于 decisionDate/不可解析、exitReason/followUp 非法）仍 1000。读取仅按 `trade_order.decision_id`，无 strategy。
- 多次调用已复盘：始终 ALREADY_REVIEWED（`applied=false`），无写。

### 4.10 `GET /quant/decisions/{decisionId}/360`（新）

响应 `data` 顶层（完整字段名；数组可为空，对象缺失为 null，不编造）：
```json
{
  "generatedAt": "2026-12-27T01:20:00+08:00",
  "decisionId": "QD-...",
  "legacy": false,
  "formalEligible": true,
  "decision": { /* 同 §4.7 detail.decision */ },
  "items": [ /* 同 detail.items */ ],
  "decisionDoc": {
    "completeness": { "frozen": true, "memoFrozen": true },
    "provenance": { "question":"AUTHORED", "thesis":"AUTHORED", "dataCutoff":"SNAPSHOT_FACT", "universe":"SNAPSHOT_FACT",
                    "ruleVersion":"RULE_METADATA", "factorTrace":"DERIVED", "constraints":"SNAPSHOT_FACT",
                    "calculation":"DERIVED", "notSelected":"DERIVED", "alternatives":"AUTHORED",
                    "invalidation":"AUTHORED", "exitPolicy":"SNAPSHOT_FACT", "assumptions":"MISSING" },
    "memo": { "memoId":"QDM-...", "memoVersion":1, "state":"FROZEN", "content":{...}, "contentHash":"...", "createdBy":"alice", "createdAt":"...", "frozenBy":"alice", "frozenAt":"..." },
    "snapshot": {
      "schemaVersion":"a2-snapshot-v1", "captureStage":"CREATE", "contentHash":"...", "dataCutoff":"...",
      "createdAt":"...", "frozenAt":"...", "universe":{...}, "rule":{...}, "metrics":[...], "metricsDefinitionComplete":false, "factorTrace":[...],
      "candidates":[...], "constraints":{...}, "calculation":[...], "sourceRefs":[...], "unknowns":[...],
      "roundingNote":"...", "factorTraceNotApplicable": null
    }
  },
  "execution": {
    "linked": true,
    "orders": [ { "orderId":"ORD-...", "accountId":"SIM-001", "code":"600036", "side":"BUY", "orderType":"MARKET",
                   "price":null, "qty":300, "filledQty":300, "filledAmount":10000.00, "avgFillPrice":33.33,
                   "status":"FILLED", "rejectReason":null, "executionPolicy":"NEXT_OPEN", "signalDate":"2026-12-25",
                   "tradeDate":"2026-12-28", "portfolioId":"PF-...", "createdBy":"alice", "createTime":"...", "decisionId":"QD-...",
                   "fills": [ { "fillId":"FILL-ORD-...-1", "price":33.33, "qty":300, "amount":9999.00, "commission":5.00,
                                "stampDuty":0.00, "transferFee":0.10, "tradeDate":"2026-12-28", "tradeTime":"2026-12-28T09:30:00" } ] } ],
    "fills": [ /* 同上述 fill 平铺，可含 orderId */ ],
    "vouchers": [ { "fillId":"FILL-...", "entryId":"...", "voucherNo":"...", "entryDate":"...", "status":"...", "totalDebit":..., "totalCredit":... } ],
    "voucherGaps": [],
    "reconciliation": [ { "code":"600036", "plannedQty":300, "linkedBuyQty":300, "filledBuyQty":300, "linkedSellQty":300,
                          "filledSellQty":300, "openQty":0, "buyAmount":..., "sellAmount":..., "fees":... } ],
    "summary": { "orderCount":2, "fillCount":2, "buyQty":300, "sellQty":300, "buyAmount":..., "sellAmount":..., "fees":... },
    "ops": [ { "occurredAt":"...", "operator":"alice", "action":"ORDER_CREATED", "entityType":"TRADE_ORDER", "entityId":"ORD-...", "detail":"…decisionId=QD-..." } ],
    "auditLog": [ { "createTime":"...", "operator":"alice", "operation":"DECISION_CONFIRMED", "entityType":"QUANT_DECISION", "entityId":"QD-...", "detail":"..." } ]
  },
  "precheck": { /* §4.8 */ },
  "review": { /* 同 detail.review */ },
  "reviewAudits": [ { "auditId":"QRA-...", "auditNo":1, "reviewId":"QRV-...", "processVerdict":"COMPLIANT", "processNote":"...",
                      "judgmentVerdict":"WRONG", "judgmentBasis":"...", "attribution":[{"code":"THESIS","note":"..."}],
                      "sampleLimitations":["..."], "nextLessons":["..."], "evidenceRefs":[], "operator":"alice", "createdAt":"...", "contentHash":"..." } ],
  "timeline": [ { "at":"...", "type":"ORDER_CREATED", "refId":"ORD-...", "title":"...", "actor":"alice" } ],
  "missing": [ { "field":"review", "reason":"NOT_YET" } ],
  "legacyCompat": null
}
```

- 旧决策：`legacy=true`；`decisionDoc.snapshot=null/memo=null`；`execution.orders=[]`；`legacyCompat={isLegacy:true,snapshotMissing:true,strategyMatchedOrderCount:13,strategyMatchedOrderIds:[...],notice:'…不是决策关联…'}`；`review.legacy=true`（若有）；`missing` 列 snapshot/memo 等。
- `legacyCompat` 仅旧决策非 null（`strategy` 只在这里被读，且不进入 orders/summary/复盘计算）。
- `reconciliation` 以 decision items 的 code 为准；`openQty=filledBuyQty−filledSellQty`。若存在 items 之外的 fill → `missing`/warning 记录，不静默忽略（见 §3.12）。
- `formalEligible` 按 §3.7 条件计算；`decision.backfill` 可查；旧数据 false。360 不写任何表；缺数据返回 null/[] + missing，不抛 1000（除 decision 不存在）。

### 4.11 `POST /quant/decisions/{decisionId}/review-audits`（新）

请求：
```json
{
  "reviewId": "QRV-...",
  "requestId": "uuid-optional",
  "processVerdict": "COMPLIANT",
  "processNote": "按冻结计划执行，无偏离",
  "judgmentVerdict": "WRONG",
  "judgmentBasis": "结果与决策时假设相反；依据……",
  "attribution": [ { "code": "THESIS", "note": "对息差见底的假设错误" } ],
  "sampleLimitations": [ "仅一笔、单一交易日，不能外推" ],
  "nextLessons": [ "下一次先确认……" ],
  "evidenceRefs": [ "FILL-...", "snapshot.rule.ruleVersion" ]
}
```

响应 `data`：
```json
{ "auditId":"QRA-...", "decisionId":"QD-...", "reviewId":"QRV-...", "auditNo":1,
  "processVerdict":"COMPLIANT", "processNote":"...", "judgmentVerdict":"WRONG", "judgmentBasis":"...",
  "attribution":[{"code":"THESIS","note":"..."}], "sampleLimitations":["..."], "nextLessons":["..."],
  "evidenceRefs":[], "operator":"alice", "createdAt":"...", "contentHash":"...", "idempotent":false }
```
- 校验失败 1000；**先按 (decision_id,requestId) 查已有 audit，用 `request_hash`（排除 auditNo）比对**：相同 → 原 auditId/auditNo 返回 `idempotent=true`（不增行、不增号）；异内容 → 1000；不存在才 `MAX(audit_no)+1` 插入并写 request_hash；多调用不同 requestId/无 requestId → 各自递增 auditNo；并发唯一键冲突回滚后按 requestId 重读（一致返回既有，不一致 1000）。无更新/删除接口。读取走 360 的 `reviewAudits`。

### 4.12 `GET /quant/decisions/attention`（新，FE-6 读模型）

查询：`accountId?`、`limit?`（1..100 默认 50）。响应：
```json
{
  "generatedAt": "2026-12-27T01:20:00+08:00",
  "asOf": "2026-12-27",
  "counts": { "total": 1, "pendingConfirm": 0, "pendingExecution": 0, "closureExceptions": 1, "readyToReview": 0 },
  "items": [
    {
      "id": "QDC-QD-20261223224905901357-CLOSURE_EXCEPTION",
      "type": "DECISION_CLOSURE_EXCEPTION",
      "severity": "HIGH",
      "title": "决策 QD-20261223224905901357 无关联委托，无法进入复盘",
      "status": "CONFIRMED",
      "state": "NOT_READY",
      "occurredAt": "2026-12-23T...",
      "dataAsOf": "2026-12-22T15:00:00+08:00",
      "subjectRef": {"type":"QUANT_DECISION","id":"QD-20261223224905901357"},
      "accountId": "SIM-001",
      "decisionDate": "2026-12-22",
      "executionDate": "2026-12-23",
      "primaryBlocker": "NO_LINKED_ORDERS",
      "nextStep": "执行日已过：请新建决策或带 reason 取消本决策",
      "actions": [{"code":"OPEN_DECISION_360","label":"查看证据"},{"code":"CREATE_DECISION","label":"新建决策"},{"code":"CANCEL_DECISION","label":"取消决策"}]
    }
  ]
}
```
- 四类 type 与字段见 §3.10；`subjectRef.type='QUANT_DECISION'`；`occurredAt` 取 confirmedAt 或 createdAt（旧确认时间未知则用 createdAt 并允许 FE 标注未知），`dataAsOf=dataCutoff`；`executionDate` 由日历算、null=未知。
- counts 四项之和 = total；空的 items 返回 []（不是错误）。不新增“decision 卡片”写动作；actions 只是进入 FE-5 的入口。

### 4.13 Trade 委托 API（增量）

**`POST /trade/orders`** 请求新增可选 `decisionId`：
```json
{ "accountId":"SIM-001", "portfolioId":"PF-PAPER", "code":"600036", "side":"BUY", "qty":300,
  "orderType":"MARKET", "tif":"DAY", "executionPolicy":"NEXT_OPEN", "signalDate":"2026-12-25",
  "decisionId":"QD-..." }
```
- 有 decisionId 时：按 §3.11 校验（CONFIRMED、account、items、BUY signalDate=决策日、数量/SELL 已买成交约束、NEXT_OPEN、DAY、portfolio 既有校验）；成功响应/详情的 order 增加 `decisionId`。响应字段位置同现有 `detail(orderId)`。
- 无 decisionId 时行为完全不变（legacy 及现有创建）。
- **`GET /trade/orders`** 新增可选查询参数 `decisionId`（等值过滤；空忽略）；COUNT 与列表用同一条件。列表项/详情 `ORDER_COLUMNS` 增加 `o.decision_id AS decisionId`。原有 `strategy` 字段继续存在。
- **`PATCH /trade/orders/{orderId}`**：不再接受/传 decisionId（如实现接受 DTO 字段，非空 → 1000 `decisionId 只能在创建委托时设置，不能改绑`）；改 qty 时若已有 link 则重新校验（§3.11）。
- 没有新增 `/trade/orders/{id}/bind-decision` 之类接口。

### 4.14 主要错误文案（示例，实现按此语义）

| 场景 | errorInfo（示例） |
|---|---|
| 缺操作人 | `缺少操作人（X-User-Name）` |
| 非交易日/无日历 | `decisionDate 不是交易日: 2026-12-27` |
| 截止过早/过晚 | `数据截止不得早于决策日 15:00` / `数据截止不得晚于当前时间` |
| 手工标的无价 | `决策日无收盘价: 600000 @2026-12-25` |
| item 数量 | `plannedQty 必须是 lotSize（当前 100）的整数倍且 >0` / `预算不足 1 手: 600036` |
| 超预算 | `计划金额合计 103500.00 超过 totalBudget 100000.00` |
| 最小 memo | `决策说明书不完整：question、thesis、evidence、invalidation 必填` |
| 冻结后写 | `当前状态 CONFIRMED 不可修改决策说明书` |
| 确认不可 | `当前状态 DRAFT 不能取消（仅 …）` / 缺快照/缺 memo |
| 手工取消 | `CONFIRMED 决策取消必须填写 reason` / `已有 1 条关联委托，不能取消` |
| 绑定 | 对应 §3.11 的中文文案（账户不一致/标的不属于该决策/超出决策计划数量/SELL … 超过已买入成交数量/signalDate …） |
| review 未就绪 | **不是 1000**：`resultCode=0`，`outcome=NOT_READY`（§4.9）；参数格式错误才 1000 |
| 已复盘 | 同 `ALREADY_REVIEWED`，无 1000 |
| 复盘审核 | `需先生成复盘，才能追加复盘审核` / `reviewId 与当前复盘不一致` / `错误归因至少选择一项（非 NONE）并说明` / `sampleLimitations 至少一项` / `nextLessons 至少一项` |
| 来源引用 | `来源引用不存在: ANNOUNCEMENT ANN-...` |
| 来源晚于截止 | `来源在数据截止/决策日之后才可见，不能作为当时依据` |
| 时间真实性 | `非回溯的手工决策 decisionDate 必须为今天: <today>` / `非回溯的 RULE 决策要求 run.tradeDate 为今天: <runDate>` / `历史数据需 backfill=true 并填写 backfillReason` |

---

## 五、Mapper 与关键 SQL（实现指引）

### 5.1 `QuantDecisionMapper` 的改动

- **投影列**：`selectDecision` / `listDecisions` 的 SELECT 加入 `source, experiment_id AS experimentId, confirmed_by AS confirmedBy, confirmed_at AS confirmedAt, cancelled_by AS cancelledBy, cancelled_at AS cancelledAt, cancel_reason AS cancelReason, backfill, backfill_reason AS backfillReason`；`rule_id AS ruleId, rule_version AS ruleVersion, run_id AS runId` 保持（可 null）。
- **列表过滤**：`listDecisions(accountId,date,status,source,limit)` 加可选 `AND source=#{source}`；`limit` 仍 1..100。`countDecisions` 用于 stats 保持原样（仍全部 source）。
- **插入**：`insertDecision` 的列加入 `source, experiment_id, backfill, backfill_reason`；其余列原样。`confirmed_*` 等不在插入时写（NULL）。MANUAL 的 `rule_id/rule_version/run_id` 显式传 NULL（JDBC 需 `jdbcType=...`/明确 null 处理，现有 MyBatis 默认可以）。
- **状态更新（带 DRAFT 条件，返回 0 表示并发/状态不符）**：
  - `confirmDecision(decisionId, operator, now)` → `UPDATE quant_decision SET status='CONFIRMED', confirmed_by=?, confirmed_at=?, updated_at=CURRENT_TIMESTAMP WHERE decision_id=? AND status='DRAFT'`；
  - `cancelDecision(decisionId, operator, reason, now)` → `... SET status='CANCELLED', cancelled_by=?, cancelled_at=?, cancel_reason=?, updated_at=... WHERE decision_id=? AND status=?`（DRAFT 或 CONFIRMED）；
  - `selectDecisionForUpdate(decisionId)` → `SELECT ... FROM quant_decision WHERE decision_id=? FOR UPDATE`。
- **review 查询替换**：删除/停用 `selectDecisionOrders(decisionId, accountId)`、`selectDecisionFills(decisionId, accountId)` 的 strategy 版；新版：
```sql
-- listLinkedOrders: 只按 decision_id（可传 accountId，建议同时校验）
SELECT o.order_id AS orderId, o.account_id AS accountId, o.code, o.side, o.order_type AS orderType,
       o.price, o.qty, o.filled_qty AS filledQty, o.filled_amount AS filledAmount, o.avg_fill_price AS avgFillPrice,
       o.status, o.reject_reason AS rejectReason, o.trade_date AS tradeDate, o.signal_date AS signalDate,
       o.execution_policy AS executionPolicy, o.portfolio_id AS portfolioId, o.created_by AS createdBy,
       o.create_time AS createTime, o.decision_id AS decisionId
  FROM trade_order o WHERE o.decision_id=#{decisionId} /* AND o.account_id=#{accountId} */
 ORDER BY o.order_id

-- listLinkedFills: 经 order join 取 fill，无 strategy
SELECT f.fill_id AS fillId, f.order_id AS orderId, f.account_id AS accountId, f.code, f.side, f.price, f.qty, f.amount,
       f.commission, f.stamp_duty AS stampDuty, f.transfer_fee AS transferFee, f.trade_date AS tradeDate, f.trade_time AS tradeTime
  FROM trade_fill f JOIN trade_order o ON o.order_id=f.order_id
 WHERE o.decision_id=#{decisionId} /* AND o.account_id=#{accountId} */
 ORDER BY f.trade_date, f.fill_id
```
- `selectReview` SELECT 加 `reviewed_by AS reviewedBy, input_digest AS inputDigest`；`insertReview` 加这两个列参数（保留 `uk_qdr_decision`）。**移除 `deleteReview` 调用**；是否保留方法是实现细节，但不得有调用路径。
- 新增 mapper 方法（可放独立 Mapper 文件，设计只需命名稳定）：`insertSnapshot / selectSnapshot / freezeSnapshot`；`insertMemo / selectLatestMemo / maxMemoVersion / freezeMemo`；`insertReviewAudit / maxAuditNo / selectReviewAudits / selectReviewAuditByRequestId / countReviewAudits`；`countLinkedOrders / sumLinkedBuyOrderQty / sumLinkedSellOrderQty / sumLinkedBuyFilledQty`（trade 侧，见 §5.2）；`selectSourceRefs` 所需的只读查询。
- **not null 字段处理**：MyBatis 传 `null` 要使用 jdbcType（或对可变参数用 `<if>`）；本轮若现有代码风格不做 jdbcType，建议对 `rule_id/rule_version/run_id` 用 `#{ruleId,jdbcType=VARCHAR}` 等。

### 5.2 Trade：`TradeOrderMapper` 与 `DecisionLinkMapper`

- `ORDER_COLUMNS` 末尾追加 `o.decision_id AS decisionId`（受 `selectOrder/pageOrders` 共用）。
- `insertNewOrder` 参数列表/列新增 `decision_id`（在 `portfolio_id` 后或任意一致位置）；`VALUES(..., #{decisionId})`。所有调用（主代码、测试、其它模块若有）需同步。
- `pageOrders/countOrders` 增加可选 `decisionId` 条件：`<if test="decisionId != null and decisionId != ''">AND o.decision_id = #{decisionId}</if>`；controller 把 query 参数传下（列表接口签名新增参数，兼容默认 null）。
- 新增 `DecisionLinkMapper`（trade 模块，`@Mapper`；同库只读 quant 表 + 当前读 trade）：
  - `selectDecisionForUpdate(decisionId)`：`SELECT decision_id AS decisionId, account_id AS accountId, decision_date AS decisionDate, status, source, rule_id AS ruleId, rule_version AS ruleVersion, run_id AS runId FROM quant_decision WHERE decision_id=#{decisionId} FOR UPDATE`；
  - `selectDecisionItem(decisionId, code)`：`SELECT code, planned_qty AS plannedQty FROM quant_decision_item WHERE decision_id=? AND code=?`；
  - `lockLinkedOrdersForDecision(decisionId)`：`SELECT order_id, code, side, qty, filled_qty, status FROM trade_order WHERE decision_id=? FOR UPDATE`（**当前读**，用于 sum 前避免 RR 旧快照；实现用同一占用 CASE 在 Java 汇总，不能整单排除终态）；
  - `lockLinkedBuyFilledQty(decisionId, code)`：`SELECT f.qty FROM trade_fill f JOIN trade_order o ON o.order_id=f.order_id WHERE o.decision_id=? AND f.code=? AND f.side='BUY' FOR UPDATE`（同样当前读；注意 `FOR UPDATE` 不允许与 GROUP BY/聚合混用时分成行查询）；
  - `selectOrderDecisionId(orderId)` 可直接从 `selectOrder` 的 map 取 `decisionId`，无需新 SQL。
- SQL 断言测试要确保新 review 查询字符串不含 `strategy`；新增 `decision_id` 列/索引出现在 migration 断言中。

### 5.3 Precheck / attention 的查询集合

- `countLinkedOrders`：`SELECT COUNT(*) FROM trade_order WHERE decision_id=#{decisionId}`；按状态分组 `SELECT status, COUNT(*) cnt FROM ... GROUP BY status`。
- 成交聚合：`SELECT f.code, f.side, COALESCE(SUM(f.qty),0) qty, COALESCE(SUM(f.amount),0) amount, COALESCE(SUM(f.commission),0) comm, ... FROM trade_fill f JOIN trade_order o ON ... WHERE o.decision_id=#{decisionId} GROUP BY f.code, f.side`。
- review 数/审计数：`SELECT COUNT(*) FROM quant_decision_review WHERE decision_id=?`（0/1）；`SELECT COUNT(*) FROM quant_decision_review_audit WHERE decision_id=?`。
- `nextTradingDate`：`SELECT MIN(trade_date) FROM market_calendar WHERE trade_date > #{decisionDate} AND is_open=1`。
- 计划数量：`SUM(planned_qty)` + `listItems`；逐 code 比较用 items map 与 fills map。只有 items 内 code 的差额参与 NOT_CLOSED；若 fills 出现 items 外 code → `LINK_INTEGRITY_ERROR`。
- attention：`listDecisionsByStatuses(accountId, ['DRAFT','CONFIRMED'], limit+?)`（先全量分类再截断；dev 规模小可直接全量）；分类/排序在 Java 完成；counts 在截断前统计。

### 5.4 360 的查询清单

- `selectSnapshot`（各 JSON 列 → ObjectMapper 解析；解析失败不应 500：按缺失/null 返回并把原因写 missing）；`selectLatestMemo`；`selectReviewAudits`；`listLinkedOrders/Fills`（同 review）；`listVoucherLinksByFillIds`（`SELECT fill_id AS fillId, entry_id AS entryId, voucher_no AS voucherNo FROM trade_voucher_link WHERE fill_id IN (...)`）+ `selectJournalEntries(entryIds)`（只读 header；如接分录则 `SELECT entry_id,line_no,subject_code,debit_amount,credit_amount ...`）；
- `listTradeOpsByOrderIds`：`SELECT occurred_at AS occurredAt, operator, action, entity_type AS entityType, entity_id AS entityId, detail FROM trade_ops_log WHERE entity_id IN (...) ORDER BY occurred_at DESC,id DESC LIMIT 200`；
- `listAuditLogByEntityIds`：`SELECT create_time AS createTime, operator, operation, entity_type AS entityType, entity_id AS entityId, detail FROM audit_log WHERE entity_id IN (...) ORDER BY create_time DESC, log_id DESC LIMIT 200`；
- legacy hints：仅当 `legacy` 才 `SELECT order_id AS orderId FROM trade_order WHERE strategy=#{decisionId} /* accountId 可选 */`（只读、不 join 入 execution）。
- 所有 `IN` 列表必须非空才执行（空列表不做 `IN ()`）；查询分片或上限（如 500 个 ids）避免超长 SQL。

---

## 六、权限、审计、幂等与并发

### 6.1 权限与操作人

| 动作 | 校验 |
|---|---|
| 所有决策写接口（含 create RULE/MANUAL、PUT memo、confirm、cancel、review、review-audits） | `QuantPermission.require(roles, "QUANT_MANAGE")`；`operator = trim(X-User-Name)` 非空，否则 1000 |
| 读 decisions/detail/precheck/360/attention/stats | 现状（JWT；控制器不新增权限校验） |
| trade POST /trade/orders（带 decisionId） | 现有 `TRADE_ORDER` 校验 + 现有 portfolio/风控；不需要 QUANT_MANAGE |
| trade GET/其它 | 现状 |

- 实现建议：`DecisionPermission.requireManage(roles, operator)`（包装 `QuantPermission.require` + 非空检查）；controller 的写方法加 `@RequestHeader(value="X-User-Name", required=false) String operator` 并传入 service。`confirm/cancel/review` 现有 controller 没有传 operator，需补。
- 不需要新增 `sys_permission` 或角色种子 SQL；不改 RBAC 文件。
- 网关会覆盖客户端传入的 X-User-*；直连 9045/9040 的测试脚本需显式带（见 §10.2）。

### 6.2 audit_log / ops 事件与 detail 上限

| 触发 | operation | entity_type / entity_id | detail 关键字段（≤500 字符；超长截断并保留关键 id） |
|---|---|---|---|
| RULE/MANUAL create | `DECISION_CREATED` | QUANT_DECISION / decisionId | source, accountId, decisionDate, totalBudget, itemCount, ruleId/runId 或 manual；snapshotHash 前 12 |
| PUT memo | `DECISION_MEMO_SAVED` | 同上 | memoVersion, contentHash 前 12, state |
| confirm | `DECISION_CONFIRMED` | 同上 | source, snapshotHash 前 12, memoVersion/frozen |
| cancel | `DECISION_CANCELLED` | 同上 | fromStatus, reason(截断), operator |
| review 写入 | `DECISION_REVIEWED` | 同上 | reviewId, reviewDate, netPnl, netReturn, orderCount, fillCount |
| review-audit | `DECISION_REVIEW_AUDITED` | 同上 | auditId, auditNo, processVerdict, judgmentVerdict, reviewId |
| trade 带 decisionId 建单 | `DECISION_ORDER_BOUND` | TRADE_ORDER / orderId | decisionId, accountId, code, side, qty, signalDate |

- 另：`trade_ops_log` 的既有 `ORDER_CREATED` detail 末尾追加 ` decisionId=…`；`ORDER_AMENDED` 可附带新 qty；`ORDER_FILLED` 等不变。
- `audit_log` 与业务写入同事务；若插入审计失败，业务回滚。审计 detail 不是新的业务数据源，解析失败不得影响读接口。
- 旧数据没有 A2 审计记录；不补写。

### 6.3 幂等与并发

| 操作 | 幂等/并发处理 |
|---|---|
| manual/RULE create | 不设 requestId；重复提交会新建决策（客户端应禁重复点击）；insert 独立 decisionId |
| PUT memo | 每次成功一个新 memo_version（同一内容重试也新增版本，旧版本保留）；无副作用（不改变已冻结历史） |
| confirm | 对 decision 行 `FOR UPDATE`；`WHERE status='DRAFT'` 更新 0 行 → 1000/并发失败；不重复冻结 |
| cancel | 同上；CONFIRMED 取消要求锁内 count orders=0 & review=null；count 查询同事务 |
| review | 对 decision 行 `FOR UPDATE`；读 review 已存在 → ALREADY_REVIEWED（不写）；唯一键作为最后防线；`DuplicateKeyException` → 重读为 ALREADY_REVIEWED（不 500） |
| review-audit | 决策行锁内**先查 requestId**（`request_hash` 不含 auditNo）再分配 `audit_no`；重复 requestId 同内容返回原 auditId/auditNo+idempotent，异内容 1000；无 requestId 才追加新号；`UNIQUE(decision_id, request_id)` 最后防线，冲突回滚重读同内容返回既有、异内容 1000 |
| 委托建单/改单数量校验 | 以 `selectDecisionForUpdate` 为串行化锁；锁后必须用**当前读**（`SELECT ... FOR UPDATE` 行再 Java 求和 / 或等价 current read）取数量，不能依赖 RR 旧快照；锁顺序统一 decision → trade 行 |

**锁与事务边界要点：**
- trade create 在插入前 `selectDecisionForUpdate`；同一事务插入 order → 提交后才释放锁。两个并发请求同决策必然串行；第二个拿到锁后必须看到第一个已提交的 order（用锁定读）。
- trade amend 对 linked order 的 qty 校验同样先锁决策行；不应在已改了 `trade_order` 后再校验失败（先校验后 update）。
- quant confirm/cancel/review/review-audit 都先锁 decision 行（与 trade 的锁同向）；quant 不在持锁后去 `FOR UPDATE` trade 行（只普通读），避免与 trade 交叉死锁。若未来需要 lock trade 行，必须重新审查顺序。
- 读接口（precheck/360/attention）不加锁、不开启写事务；它们的计数是某一时点的快照，无需强一致。
- 唯一键/数据库约束是最后防线：捕获 `DuplicateKeyException` 时对 review 读回已存在记录（ALREADY_REVIEWED），对 audit 返 1000 或重试一次；不得抛 500。

---

## 七、FE-5 / FE-6 契约（落实细节）

### 7.1 FE-5 页面与动作

| 区域 | 数据/调用 | 交互要求 |
|---|---|---|
| 决策列表/筛选 | `GET /quant/decisions?accountId&date&status&source&limit` | 新增来源标签 RULE/MANUAL；`ruleId` 可空显示“手工”/`--`；无 `decisionId` 的手工决策亦然 |
| 新建手工决策 | `POST /quant/decisions/manual` | 表单字段：accountId、decisionDate（默认 today；非回溯不能选历史日期；历史日期勾选“回溯补录”并必填 backfillReason）、dataCutoff、totalBudget、exitPolicy、items（plannedQty/targetWeight 二选一，显示参考价/预计金额）、memo 最小项、可选 sourceRefs（仅 capturedAt≤min(cutoff,决策日末) 的源）。保存草稿后清空敏感输入；回显 backfill/formalEligible=false 并显著标“回溯·非正式”；resultCode=1 显示 errorInfo |
| 从运行创建 RULE（现有入口） | `POST /quant/decisions` | 显示 run.tradeDate 与 today；非今日 run 必须勾选“回溯补录”并必填 backfillReason（否则禁用提交/后端 1000）；回显 backfill/formalEligible=false 并显著标“回溯·非正式”；不得静默把历史 run 当正式样本 |
| 编辑说明书 | `PUT /quant/decisions/{id}/memo` | 仅 DRAFT 可编辑；保存后版本号+1；confirm 前提示“确认将冻结说明书与输入快照”；确认后全部只读 |
| 确认/取消 | `POST …/confirm`、`POST …/cancel` | 仅 DRAFT 显示确认/取消；CONFIRMED 零委托可“取消并填写原因”（需 precheck.canCancel）；确认后显示 confirmedAt/By（旧为空显示“未知”） |
| 复盘 precheck | `GET …/review-precheck` 或 detail.reviewPrecheck | **所有**决策以服务端 precheck 为准决定按钮；NOT_READY 显示“执行与闭环异常”区：primaryBlocker.message + nextStep + action 按钮。禁止仅按 status 判断可复盘 |
| 复盘 | `POST …/review` | 用返回 outcome：REVIEWED 进入复盘区；NOT_READY 展示 precheck 面板（不当作异常 toast）；ALREADY_REVIEWED 保留既有复盘并提示追加审核；review 结果不再提供“重新生成”覆盖按钮 |
| 复盘审核 | `POST …/review-audits` | 表单：processVerdict/processNote、judgmentVerdict/judgmentBasis、attribution 多选+note、sampleLimitations、nextLessons、evidenceRefs；确认后追加并清空；无编辑/删除按钮 |
| Decision 360 | `GET …/360` | 三块：决策说明书（memo+snapshot+provenance）、执行证据（orders/fills/vouchers/ops/audit/reconciliation）、复盘与复盘审核（review+reviewAudits+timeline）。旧决策显示 legacy/未知，不虚构；legacyCompat 单独一栏“非关联依据” |
| 委托表单（`/trade/orders`） | `POST /trade/orders`、`GET /trade/orders?decisionId=` | 从决策进入带 decisionId、accountId、signalDate=decisionDate（BUY）只读/预填；不提供修改 decisionId；SELL 选 signalDate ≥ 决策日；显示“决策计划 vs 已用/已成交”或由 360 查看；`strategy` 提示改为“仅历史兼容，不构成关联” |

### 7.2 precheck → UI 映射（稳定文案由 FE 自己组织，下面为语义）

| 条件 | 显示 | 禁用“复盘” | 主按钮/下一步 |
|---|---|---|---|
| DRAFT / NOT_CONFIRMED | 待确认 | 是 | 确认决策 / 编辑说明书（MEMO_INCOMPLETE） |
| NO_LINKED_ORDERS | 执行与闭环异常：无关联委托 | 是 | 创建关联委托（窗口未过）或新建决策/取消（窗口已过） |
| ORDERS_PENDING_EXECUTION | 待执行 | 是 | 去委托页执行 |
| ORDERS_TERMINATED_NO_FILL | 执行异常：全部委托未成交 | 是 | 新建决策 |
| NOT_CLOSED | 闭环异常：尚未卖出/数量不闭合 | 是 | 创建带同一 decisionId 的 SELL 委托 |
| LINK_INTEGRITY_ERROR / STATE_INCONSISTENT | 执行与闭环异常：数据不一致 | 是 | 查看证据/转人工 |
| READY | 可复盘 | 否 | 开始复盘 |
| REVIEWED | 已复盘 | 是（不显示再次复盘） | 追加复盘审核（when audit empty/追加） |
| LEGACY_READ_ONLY | 旧复盘只读 | 是 | 查看历史 |

### 7.3 360 三块、来源标签与术语

- 决策说明书：按 `provenance` 给每段加标签：`AUTHORED`=“当时人写”、`RULE_METADATA`=“规则元数据”、`SNAPSHOT_FACT`=“当时快照事实”、`DERIVED`=“当时计算/推导”、`NOT_APPLICABLE`=“不适用（手工/无规则）”、`MISSING`=“未记录（未知）”。任何缺失不要用默认值/0/“--”伪装。
- 旧数据：顶部黄色警示条“该决策创建于 PHASE3-06 前，未冻结决策说明书/输入快照；以下为历史记录，不能作为当时依据补写”。`legacyCompat.strategyMatchedOrderIds` 显示在单独“旧 strategy 匹配（只读提示）”区，并明确“不是决策关联依据，未计入执行证据”。
- 执行证据：默认按 order 聚合（展开 fills）；display `execution.vouchers` 有/无凭证；`reconciliation` 展示 plan vs actual；`ops/auditLog` 折叠显示。外链到既有 `/trade/orders/{orderId}` 与凭证/审计追溯页。
- 复盘/审核：保留既有净收益、基准、超额、MAE/MFE、openGap；最新 reviewAudit 摘要 + 全部历史；显示 `judgmentVerdict` 标签与依据；“判断正确不等于赚钱，盈利不等于判断正确”作为文案提示（可放说明）。
- 因子视角：原始值/百分位/贡献表格用 snapshot.factorTrace；明确“贡献是评分贡献（分），不是盈亏归因”；TRIGGER 的 N/A 显示“不适用（TRIGGER 无评分）”；MANUAL 显示“不适用（手工决策无规则/因子）”。

### 7.4 FE-6 今日决策台

- 拉 `GET /quant/decisions/attention`；按 `type` 映射到 FE-6 四类卡片；`subjectRef` 用于进入 FE-5 360；`actions` 仅展示/跳转，实际写操作由 FE-5 发起并做权限。
- `DECISION_CLOSURE_EXCEPTION` 卡片标题 + `nextStep` 必须直白；不得出现“可复盘”字样或调用 review。`DECISION_PENDING_CONFIRM` 卡片显示 decisionId/account/decisionDate/executionDate/status；不直接确认或下单（跳转 FE-5）。
- `counts` 直接用于卡片角标；“今天无需行动”空态仍保留。轮询 15–30s 由 FE-6 现有机制负责，本阶段不新增 SSE/WS。

### 7.5 契约测试（FE 实现后）

- 单测：列表/详情/360 对 `ruleId/ruleVersion/runId/maxItems` 为 null 的解析；precheck state→按钮/文案映射；outcome 三态处理；reviewAudit 半可选字段；contributions 不出现时。
- E2E（只读；不执行确认/下单/复盘写）：旧无委托决策详情显示“执行与闭环异常/不可复盘”；旧已复盘显示 legacy；手工决策（若 dev 有 DRAFT）显示 memo 缺项提示；360 三块加载。写操作验收需用户授权，不使用 E2E 自动写。
- 前端执行 `npm run typecheck && npm run test:unit && npm run build && npm run test:e2e`（按 AGENTS.md/FE-5）；本阶段不实现/不声称已通过。

---

## 八、配置、部署、兼容与回退

### 8.1 配置与部署

- 无新环境变量、无新服务/容器、无新 Kafka 主题/Flink 作业；`docker-compose.yml` 不改。quant 复用已有 `Clock` bean（`MarketClockConfig`）；若该 bean 仅在 market 包内注册，quant 其它 service 按类型注入即可。
- 数据库迁移：`file/phase43_decision_closure.sql` 新增并登记 `scripts/db-init.sh`（phase42 之后）；`docs/conventions/目录约定.md` Lead 同步。无 RBAC SQL（不新增权限）。
- 上线顺序（dev/uat）：①备份并执行 phase43（幂等）→ ②部署新 quant（新列/新表可读）→ ③部署新 trade（用 decision_id 校验/写入）→ ④验证。由于迁移是 add-only，旧代码在新库上仍可工作（忽略新列）；新 trade 依赖新列/新 quant 表读；因此先迁移、再部署。若需要最小中断，两个服务尽量同批切换，切换窗口内不要经旧 trade 下带 decisionId 的单（旧 trade 不认该字段）。
- API-DOCUMENT/OpenAPI/前端 types：Lead/Kimi 按本契约更新（`npm run typegen`，不手改生成类型）。
- `scripts/ci-local.sh`：建议将 `hakira-ledger-trade` 加入现有 `mvn ... test` 的 `-pl` 列表（A2 修改 trade，必须回归）；不改 smoke/write 默认行为。
- `scripts/docker-healthcheck.py`：不新增检查（现有 quant `/quant/industries` 等已覆盖进程存活）；验收时照常跑 healthcheck，若 10 分钟 ERROR 窗口有与 A2 相关的异常必须查根因、不得声称完成。

### 8.2 回退

- 迁移仅 add 列/表/索引，不 drop；应用回退视为紧急选项：**旧 `QuantDecisionService.review` 会 delete+insert 覆盖 review、旧代码按 strategy 关联**，与 A2 的不可变原则冲突；一旦有 A2 新写入，不应回退到旧写逻辑（只读降级或修复新代码）。
- 若仅回退 trade 新校验，已有 `decision_id` 列留存但旧代码不会写/读它（关联暂时失效）；恢复后不要自动纠正旧数据。
- 回退前备份 `quant_decision*`、`trade_order`。

---

## 九、兼容情景矩阵（验收时逐项核对）

| 情景 | 行为 |
|---|---|
| 旧 CLOSED + review（`QD-20261223225038781576`） | detail/list 原样可读（新字段补 null/legacy）；precheck `LEGACY_READ_ONLY`；360 legacy=true，snapshot/memo null、execution.orders=[]、legacyCompat 13 条 strategy 只读提示；review legacy=true；不重算、不改旧 review、不补快照 |
| 旧 CONFIRMED 无委托（`QD-20261223224905901357`） | detail 可读；precheck `NOT_READY/NO_LINKED_ORDERS`，canReview=false、canCancel=true、executionWindow.passed=true；POST review 返回 NOT_READY 而非 1000；可显式 cancel（reason）或新建决策；不自动把 strategy 订单/任何委托算给它 |
| 迁移前 DRAFT（若存在） | 仍可 PUT memo/confirm；confirm 时因 snapshot 缺失且 source=RULE → 用 builder 生成 `captureStage='LEGACY_CONFIRM'` 快照并冻结；RULE 不强制 memo；不允许 MANUAL 旧行（A2 前无 MANUAL） |
| 旧 strategy 命中的委托 | `decision_id=NULL`，永不进入 link/review/execution；只在 legacy 360 的 legacyCompat 展示；不回填；`strategy` 继续能展示 |
| 历史日期 MANUAL / 回溯 | 非回溯 decisionDate≠today → 1000；显式 backfill=true+reason → decision.backfill=1、captureStage=BACKFILL、formalEligible=false（不得进正式样本）；sourceRefs capturedAt>min(cutoff,决策日末) → 1000；无正式记录（招商银行临时对照）仅显示 unknown/未记录，不造 sourceRef/evidenceId |
| CLOSED 无 review（异常数据） | precheck state=NOT_READY + blocker STATE_INCONSISTENT（不是 LEGACY_READ_ONLY）；旧 CLOSED 且有 review + 无 snapshot → LEGACY_READ_ONLY |
| 新 RULE 决策 | 创建即有 snapshot/memo 可选；confirm 冻结；绑定/复盘/360 走新逻辑；旧 `preview` 不变 |
| RULE 历史 run（run.tradeDate != today） | 非回溯 → 1000；显式 backfill=true+reason → decision.backfill=1、snapshot.captureStage=BACKFILL、formalEligible=false（不进入正式样本；A2 无 RULE replay 例外）；run/rule/result 保留为回溯依据 |
| 新 MANUAL 决策 | rule 三列 NULL；必须最小 memo 才能 confirm；snapshot 无 rule/factorTrace（N/A）；bind 校验同 RULE；取消规则同 RULE |
| CONFIRMED 有订单（任何状态） | 不可取消决策；precheck 按订单/成交状态给 pending/异常/ready；不自动改单 |
| 部分成交后过期、剩仓未卖 | precheck `NOT_CLOSED`/openQty>0，不能复盘；已买成交可用 SELL 关联（上限）、可复盘仅在 fully closed |
| 已复盘 CLOSED | 不可再写 review；`POST review` 返回 ALREADY_REVIEWED；可追加 review-audit；360 全部历史可读；不可新增委托（trade 校验 status != CONFIRMED） |
| 归档/删除 | 不提供删除 decision/review/audit；只 CANCELLED（受规则限制）；数据永久可读 |

---

## 十、测试设计与验收命令

### 10.1 单元测试清单（新增/修改；全部 Mockito 为主，不连真实库）

| 测试类 | 关键用例与断言 |
|---|---|
| `DecisionSnapshotBuilderTest` | SCORE：targetWeight 公式 `min(round(0.95/N,4),0.10)`、targetAmount/plannedQty/estimatedAmount 精确保留 old 行为；每条 detail 的 rawValue/percentile/direction/weight/contributionPoints/contributionShare 与手算一致（含 Σw、Σwp=0 → null）；`roundingNote` 存在。TRIGGER：无 percentile/contrib 且明确 notApplicable；candidates 的 `NOT_TRIGGERED`/`BEYOND_MAX_ITEMS`/`SELECTED`/`orderable=false` 原因正确。规则版本不匹配 → definitionComplete=false、items=[]、unknowns 有原因、不冒充新版本。MANUAL → rule=null、factorTrace=[]、factorTraceNotApplicable=true、无伪造因子。同一输入 hash 稳定；字段顺序不影响 hash；改动任一内容 hash 变。另：RULE metricsDefinitionComplete=false + unknown `METRIC_DEFINITION_VERSION_UNVERIFIED`（MANUAL metricsDefinitionComplete=true）；backfill → captureStage=BACKFILL。 |
| `DecisionMemoServiceTest` | PUT 生成 v1→v2（同一决策多行、内容不覆盖旧版）；规范化（null/空数组/trim/schemaVersion）；长度限制；manual 最小校验缺项错误列全；DRAFT 可存不完整；RULE 无 memo 可确认；confirm 后 PUT 被拒且冻结 hash 不变；冻结仅更新 state/时间，不改 content/hash；冻结后再确认/取消不改变 memo。并发单测：PUT memo 必须先 `selectDecisionForUpdate`；PUT 先提交→confirm 锁后重读并冻结新版本；confirm/cancel 先提交→PUT 1000 且不插行；`DuplicateKey`(decision_id,memo_version) → 1000 不留半成品。 |
| `QuantDecisionServiceA2Test` | manual create：非交易日、dataCutoff < T15:00 / > now、重复 code、无 close、plannedQty/targetWeight 都给或都不给、lot 不整除、targetWeight 0/超预算、qty=0、sourceRefs 不存在/类型非法 → 1000 且无落库；non-backfill decisionDate≠today → 1000；历史日期 backfill=true+reason 合法 → backfill=1、captureStage=BACKFILL、formalEligible=false；backfill=true 无 reason → 1000；sourceRefs capturedAt 缺失或 >min(cutoff,决策日末) → 1000（含 now 不得当 capturedAt）；合法 → source=MANUAL、rule 三列 null、experimentId 存、items 顺序 rank；confirm：DRAFT→CONFIRMED、confirmedBy/At、snapshot.frozenAt、memo FROZEN、audit 调用；manual 缺 memo 被拒；cancel：DRAFT、CONFIRMED 零订单、CONFIRMED 有订单拒、CANCELLED/CLOSED 拒；旧 DRAFT confirm → captureStage=LEGACY_CONFIRM（如果实现该兼容）。旧 RULE create 的选定/数量算法与旧测试一致。RULE create 时间真实性（v1.2）：非回溯 run.tradeDate≠today → 1000；历史 run backfill=true+reason 合法 → backfill=1、captureStage=BACKFILL、formalEligible=false；backfill=true 无 reason → 1000；默认 backfill=false 只在 run.tradeDate==today 通过。 |
| `DecisionPrecheckServiceTest` | 每一 blocker 状态夹具：DRAFT（含 MANUAL 缺 memo→两个 blocker）、CANCELLED、NO_LINKED_ORDERS（window 未过 / 已过 nextStep 不同）、ORDERS_PENDING_EXECUTION（含已有成交但仍有 NEW/PARTIALLY_FILLED 委托）、ORDERS_TERMINATED_NO_FILL、NO_BUY_FILL、NOT_CLOSED（无 SELL、部分未卖、单股不平）、LINK_INTEGRITY_ERROR、READY、REVIEWED、LEGACY_READ_ONLY（仅 CLOSED+review+无 snapshot）；CLOSED 无 review → NOT_READY + STATE_INCONSISTENT（不是 LEGACY_READ_ONLY）；formalEligible：backfill / cutoff>决策日末 / 旧数据 => false，正常新决策 true；canReview 仅 READY；canCancel 规则；warnings（NON_FORMAL_SAMPLE、PARTIAL_FILL_REMAINING_EXPIRED 等）；固定 Clock 下 executionWindow/passed；counts 与合计；state 不因旧数据抛错（除不存在）。 |
| `DecisionReviewServiceTest` | NOT_READY 返回 outcome 且 0 写（verify 无 insert/update）；ALREADY_REVIEWED 返回原 review、无 delete/insert；READY 只调用 decisionId 版订单/成交查询（verify 不调用 strategy 版）；review values 与手算一致（buy/sell/net/benchmark/MAE/MFE/openGap）；per-code 不平时不走写；inputDigest 与 linkedOrderIds/FillIds 写 detail；reviewedBy=operator；audit_log DECISION_REVIEWED；CLOSED；exitReason/reviewDate 非法仍 1000。 |
| `DecisionReviewAuditServiceTest` | 无 review/错 reviewId 拒；processVerdict 枚举/DEVIATION 必须 processNote；judgment 枚举/basis 必填；WRONG/MIXED 无有效归因拒；RIGHT 可 NONE；sampleLimitations/nextLessons 至少 1 条；evidenceRefs 上限；audit_no 1、2…；同 requestId 同内容重试返回原 auditId/auditNo 且 idempotent=true（用 request_hash，排除 auditNo；不得再度 MAX+1 导致误判）、先查 requestId 后分配 auditNo（不产生新行/新号）、同 requestId 异内容 1000、并发唯一键冲突同内容重读幂等/异内容 1000；contentHash 稳定且含 auditNo；operator 必填；audit_log 调用。 |
| `Decision360ServiceTest` | 新 RULE/MANUAL 的 360 顶层键齐全；decisionDoc/snapshot/factorTrace/provenance/missing 正确（provenance 只用统一枚举 AUTHORED/RULE_METADATA/SNAPSHOT_FACT/DERIVED/NOT_APPLICABLE/MISSING；无当时记录（招商银行临时对照）显示 missing/unknown，不造 sourceRef/evidenceId）；execution.orders 只来自 decision_id（用 mock 验证没有 strategy 查询）；reconciliation openQty 计算；vouchers/voucherGaps；timeline 顺序与缺失时间；legacy 旧决策：snapshot/memo null、execution.orders=[]、legacyCompat.strategyMatchedOrderIds 有值、review.legacy=true、precheck LEGACY_READ_ONLY；无 review/no missing 不抛 1000。 |
| `DecisionAttentionServiceTest` | 四类卡片的分类/severity/nextStep/actions；REVIEWED/CLOSED 不入卡片；counts=四类之和且 limit 截断前统计；accountId 过滤；空 → items=[]；`subjectRef={QUANT_DECISION,id}`；旧 CONFIRMED 无委托为 CLOSURE_EXCEPTION 且有下一步。 |
| `DecisionMapperSqlTest` | 反射读 `@Select`/`@Insert` 文本：新 review 查询不含 `strategy`、含 `o.decision_id=#{decisionId}`；投影含 source/experiment/confirmed/cancelled/backfill/backfillReason；insert 含 source/experiment；插入 review 含 reviewed_by/input_digest；不存在 deleteReview 调用（服务测试也可 verify）；list 过滤含 source/decisionId。 |
| `DecisionPermissionTest` | `requireManage`：无 QUANT_MANAGE → 1000；有权限但 operator 空/空白 → 1000；合法通过。读接口不调用权限（控制器回归可轻量）。 |
| `TradeOrderDecisionLinkTest`（trade） | 合法 BUY（signalDate=决策日）绑定成功；合法 SELL（signalDate≥决策日、qty≤已买成交）成功；决策不存在/DRAFT/CANCELLED/CLOSED、账户不符、code 不在 items、BUY signalDate 不符、SELL signalDate 早于决策日、SELL 超已买、BUY 超计划、非 NEXT_OPEN、GTC（非 DAY 由既有拒绝）→ 1000 且 insert 未调用；占用口径：active 计 qty；CANCELLED/REJECTED/EXPIRED 只计 filled_qty（未成交部分释放）；补「部分成交→撤单→再次下单/改单」场景（不超计划/已买成交）、filled_qty>qty 不一致阻断；amend 增 qty 超限拒绝/减 qty 通过/无 decision 不变；验证 `selectDecisionForUpdate` 在数量查询前调用；insert 带 decisionId；`ORDER_CREATED` detail 含 decisionId，audit `DECISION_ORDER_BOUND` 被调；GET 列表 filter 传递。 |
| 既有 `TradeOrderServiceConventionTest` 等 | 适配 `insertNewOrder` 新参、ORDER_COLUMNS 新字段、构造 mock 返回值（新增字段可能 null）；既有 NEXT_OPEN/CDP 语义用例全部保持通过。 |

- 单测命名/包路径建议按现有结构（`src/test/java/.../decision/service/...`、`.../trade/service/...`）；不新增 inline mock maker（沿用现有 SurefireWarmupBase 配置）。
- 需要 SQL 级真实验证的（migration 两遍、唯一键/索引、行锁并发）不在 Mockito 单测中替代；按 §10.2 在专用 schema/dev 验证并记录，写入须经授权。

### 10.2 迁移、接口与门禁命令（实现完成后执行；本轮设计不执行写操作）

```bash
# 0) 编译与单测（实现后）
mvn -q -Dmaven.repo.local=.m2repo -pl hakira-ledger-quant test
mvn -q -Dmaven.repo.local=.m2repo -pl hakira-ledger-trade test
mvn -q -Dmaven.repo.local=.m2repo -DskipTests clean package

# 1) 迁移幂等（写；需授权/专用环境；dev 用 sed 把 USE hakira_ledger 换成 dev schema）
docker exec -i hakira_ledger_mysql mysql -uroot -proot < <(sed 's/hakira_ledger/hakira_ledger_dev/g' file/phase43_decision_closure.sql)
# 再执行一次，必须无错误/无新增

# 2) 只读结构/数据核对（示例）
docker exec hakira_ledger_mysql mysql -uroot -proot -N -B hakira_ledger_dev -e \
  "SELECT COUNT(*), SUM(decision_id IS NULL) FROM trade_order; \
   SELECT decision_id, source, rule_id, run_id FROM quant_decision ORDER BY decision_id; \
   SELECT COUNT(*) FROM quant_decision_review; \
   SHOW COLUMNS FROM quant_decision LIKE 'source'; SHOW COLUMNS FROM trade_order LIKE 'decision_id';"

# 3) 只读 API smoke（旧数据；不需要写授权）
# 登录拿 token（网关 9000），然后：
# GET /quant/decisions
# GET /quant/decisions/QD-20261223224905901357
# GET /quant/decisions/QD-20261223224905901357/review-precheck   → 200, state=NOT_READY, primaryBlocker=NO_LINKED_ORDERS, canReview=false
# GET /quant/decisions/QD-20261223225038781576/360              → 200, legacy=true, legacyCompat 有 13 条只读提示
# GET /quant/decisions/attention?limit=50                        → 旧 CONFIRMED 无委托为 CLOSURE_EXCEPTION

# 4) 写链路验收（仅用户授权后；专用测试决策/账户；记录前后，不污染生产业务）
# 手工建 DRAFT（无 memo）→ confirm 被拒→ PUT memo(最小) → confirm → POST /trade/orders 带 decisionId(NEXT_OPEN) → execute → 创建 SELL(同 decisionId) → execute → precheck READY → review → review-audit ×2
# 另验证：account/数量/signalDate 错误、amend 超限、重复 review(ALREADY_REVIEWED)、同 requestId audit 幂等

# 5) 门禁（实现/文档收口后）
bash scripts/ci-local.sh                 # 如 ci-local 已纳入 trade；无写 smoke 默认
python3 scripts/docker-healthcheck.py
bash scripts/doc-lint.sh                 # 需 Lead 已登记 INDEX；否则仅提示新增文档未登记
cd frontend && npm run typecheck && npm run test:unit && npm run build && npm run test:e2e
```

- 上述 `#4` 的写步骤**本轮设计不执行**；实现阶段需要用户明确授权后再做，且使用专用账户/测试夹具并记录请求/响应/前后行数；不得用真实凭证/业务数据做自动化测试。
- `doc-lint` 在本文件尚未被 Lead 登记 INDEX 前可能提示未登记；不能为了绕过而改 INDEX（本任务禁止）。实现收口由 Lead 完成。

### 10.3 AC-01～AC-20 的实现级证据映射

| AC | 主要自动化证据 | 只读/集成/人工检查 |
|---|---|---|
| AC-01 | migration 重跑；`DecisionMapperSqlTest`（列/表/索引存在性检查可读 `information_schema`） | 迁移后旧 `quant_decision` 2 行、`trade_order` 220 行、review 1 行前后对比；`decision_id IS NULL` 220；旧 detail 200 |
| AC-02 | `QuantDecisionServiceA2Test` RULE 创建/确认；`DecisionSnapshotBuilderTest` | API smoke RULE 新夹具；确认后 frozen；stats 字段不变 |
| AC-03 | `QuantDecisionServiceA2Test` manual/confirm/cancel；`DecisionMemoServiceTest` manual 最小 | API 走查 source/rule null/experimentId；CONFIRMED 有单不可取消 |
| AC-04 | `DecisionMemoServiceTest` 缺项/通过；`Decision360ServiceTest` missing/provenance | detail/360 缺字段显示“未记录（未知）”；DRAFT 不完整可存 |
| AC-05 | `DecisionSnapshotBuilderTest`（公式/贡献/未选/版本不匹配/hash）； | 创建 snapshot 后改规则/指标重读不变；`roundingNote` 可见；MANUAL 无规则字段 |
| AC-06 | `DecisionMemoServiceTest` frozen 后 PUT 拒；`QuantDecisionServiceA2Test` confirm 后；verify 无 update 内容 | 确认后尝试 PUT / 修改字段 → 1000；旧 frozen hash 不变 |
| AC-07 | `TradeOrderDecisionLinkTest` 校验矩阵；`TradeOrderServiceConventionTest` 回归；SQL 断言 | dev/授权写 smoke 的成功 BUY/SELL + 拒绝文案；旧数据 NULL |
| AC-08 | `TradeOrderDecisionLinkTest` 数量上限（占用 CASE）/amend/锁定调用；并发需集成验证（AC-19 补部分成交终态用例） | 用两并发请求验证决策行锁（授权写或专用事务）；边界 qty |
| AC-09 | `DecisionReviewServiceTest` 只调用 decision_id 版查询；`DecisionMapperSqlTest` 无 strategy | 用旧 `strategy=decisionId` 数据验证不进 review；新 linked 手算对账 |
| AC-10 | `DecisionPrecheckServiceTest` 所有 code/state/nextStep/window（含 CLOSED 无 review→STATE_INCONSISTENT、formalEligible）；`DecisionAttentionServiceTest` | dev 只读：旧 CONFIRMED precheck 200/NOT_READY；POST review 返回 NOT_READY（非 1000，需授权写路径或 mock） |
| AC-11 | `DecisionReviewServiceTest` NOT_READY/ALREADY_REVIEWED/READY；`QuantDecisionServiceA2Test` CLOSED | 写 smoke：先确认无 link 的 review 200 NOT_READY；second review 不改原 review |
| AC-12 | `DecisionReviewAuditServiceTest` 全部校验/幂等/auditNo（request_hash 不含 auditNo、先查 requestId）；`Decision360ServiceTest` reviewAudits | API 写 smoke 追加两条、同 requestId 幂等（原 auditId/auditNo）；无修改历史 |
| AC-13 | `Decision360ServiceTest` 结构/legacy/missing/timeline；`DecisionMapperSqlTest` | dev 只读 360 新旧决策对比；UI 契约验收（Kimi） |
| AC-14 | `QuantDecisionServiceA2Test` sourceRefs 存在/不存在/去重/capturedAt≤cutoff；`DecisionSnapshotBuilderTest` sourceRefs | 公告/告警 id 真实只读查询；B2 跳转契约走查（不算自动建单） |
| AC-15 | `DecisionPermissionTest`；service 测试 verify audit_log/ops；`TradeOrderDecisionLinkTest` operator/audit | 直连缺 QUANT_MANAGE/缺 X-User-Name 返回 1000；读取无写；审记条数核对 |
| AC-16 | —（设计期给契约） | 实现后 Kimi 前端单测/typecheck/build/只读 E2E；逐项走查 §7 映射；未实现前不标 PASS |
| AC-17 | `DecisionAttentionServiceTest` 分类/counts/actions | attention 只读（旧 CONFIRMED 卡片）、FE-6 契约走查 |
| AC-18 | 全部单测 + `mvn ... package`；ci-local（含 trade） | doc-lint（Lead 登记后）、healthcheck、frontend 四步（实现后）；容器/主题未新增的 diff 核对 |
| AC-19 | `TradeOrderDecisionLinkTest` + SQL 断言：部分成交→撤销/拒绝/过期后只保留 filled_qty 占用，已成交不能释放；再次下单/改单不超 plannedQty / BUY 成交总量；create/amend 同 CASE；filled>qty 阻断 | 授权写/并发集成 |
| AC-20 | 非回溯 MANUAL decisionDate≠today 或非回溯 RULE run.tradeDate≠today→1000；历史 MANUAL/RULE backfill=true+reason→backfill=1、captureStage=BACKFILL、formalEligible=false；cutoff>决策日末→false；sourceRefs capturedAt>min(cutoff,决策日末)→1000；无当时记录（招商银行临时对照）显示 unknown，不造 sourceRef/evidenceId；backfill 不进正式样本；3-09 只接受 formalEligible=true | 单测 + 只读 360 / 授权写 smoke |

**设计期判定：AC-01～AC-20 全部未验（尚未实现），不得标 PASS。** 其中 AC-16/17 依赖 FE 实现；AC-08 的并发/真库、AC-12 并发唯一键、AC-19/20、AC-01 迁移、AC-05 快照等仅为验证计划。

### 10.4 未验证 / 需后续授权（设计阶段如实写明）

- 本轮没有实现代码，没有执行迁移、写 API、复盘或前端。只有 2026-12-27 的只读仓库/dev 查询（§10.2 #2/#3 的 precheck 等是设计预期，需实现后实测）。
- 真实写入的验收（建手工决策、确认、建关联委托、执行、复盘、审计）需要用户单独授权与专用测试账户/数据；未授权前只能以单元/mock 结果为准，不得宣称 E2E 通过。
- FE-5/FE-6 契约的实现和测试由 Kimi 负责；本文件不等于前端通过。
- `doc-lint` 的新文档 INDEX 登记由 Lead 完成；未登记前 lint 预期可能报缺登记。
- 并发/锁的真实 InnoDB 行为、MySQL 版本对生成列 `frozen_key` 的支持需在迁移验收实测（当前项目 MySQL 8）。
- **设计期判定：AC-01～AC-20 全部未验（尚未实现，不能标 PASS）。** 明确：AC-16/17 依赖 Kimi FE 实现；AC-08 的并发真库用例、AC-12 的并发唯一键用例、AC-19/20、AC-01 迁移、AC-05 快照等仅为本文件计划的验证。

---

## 十一、实施顺序、回退与风险

### 11.1 实施顺序（每个小步可编译、可验证）

1. **迁移与模型**：写 `phase43_decision_closure.sql`，确认重复执行；quant mapper 投影/插入加新列（不启用新逻辑），编译 + 既有单测；旧 API 读回归（旧数据仍可读）。
2. **快照 & 说明书 & 手工决策**：`DecisionHash`、`DecisionSnapshotBuilder`、`DecisionMemoService`；RULE create 接 snapshot/experimentId；manual create、PUT memo、confirm/cancel 冻结；时间真实性（backfill/formalEligible/captureStage、sourceRefs capturedAt）；单测与只读 detail 验证。
3. **Trade link**：`trade_order.decision_id` + `DecisionLinkMapper` + create/amend 校验 + 锁 + ops/audit；trade 单测；确保 `insertNewOrder` 调用点全部更新；不动 execute。
4. **Precheck & review & review-audit**：DecisionPrecheckService；review 改 link/只写一次/结构化 outcome；review-audit 服务；单测；旧 CONFIRMED 只读验证。
5. **360 & attention**：`Decision360Service`、`DecisionAttentionService`；旧/新决策只读验证；缺失/legacy 用例。
6. **收口**：`scripts/ci-local.sh` 纳入 trade；API-DOCUMENT/OpenAPI/typegen（Lead/Kimi）、FE-5/FE-6 契约验收；测试报告由 Lead 补；迁移执行记录/健康检查。

### 11.2 回退/风险提醒（实现评审重点）

- 风险：trade 并发数量校验若用 RR 旧快照会超卖 → 锁决策行 + 当前读（§6.3）；必须在测试/评审中确认。
- 风险：`X-User-Name` 强制后直连/旧脚本失败 → 仅影响写接口，API-DOCUMENT 写明；网关前端正常。
- 风险：旧规则版本不可恢复 → 只能在创建时冻结；创建时版本不匹配写 missing，不冒充。
- 风险：把 `reviews`/`review` 多轮混淆 → v1 明确唯一 review，追加的是 review-audit；不做多轮重算。
- 风险：`doc-lint` INDEX 未登记、FE 未实现期间被误标 AC PASS → 验收只认实际命令证据。
- 回退见 §8.2：A2 新写发生后不回退到旧 review/旧 strategy 关联写路径。

---

## 十二、决定记录与待确认

**已定（实现遵循）：** D1–D14 见总体设计 §0；本文特别强调：只支持创建委托时绑定 decisionId（无补绑）；review 一决策一条且写一次；复盘审核 append-only；`canReview` 仅 READY；不新增权限码；`experiment_id` 只存不校验；旧数据 `legacy` 不补写。

**待 Lead/用户确认（不阻塞评审，未回复按本设计默认）：**
1. A2 仅把 `experiment_id` 作为预留值（3-08 再做存在性/预登记校验），是否接受？
2. 是否同意不新增权限码、不做“四眼/第二人”复盘审核（同一 operator 可写，留痕）？
3. 是否同意 CONFIRMED 且零关联委托、零 review 时可带 reason 取消（含旧 `QD-20261223224905901357`）？
4. 是否确认不给已有/已成交委托提供补绑或改绑（防事后挑样本）？
5. 是否确认手工最小 memo 为 question + thesis + evidence≥1 + invalidation≥1（其余缺省显示未知）？
6. 是否确认 FE-6 用 `GET /quant/decisions/attention` 接入今日决策台卡片（字段最终按 FE-6 统一协议微调）？

## 十三、变更记录

| 版本 | 日期 | 变更 |
|---|---|---|
| v1.0 | 2026-12-27 | 首版详细设计：phase43 幂等 DDL（snapshot/memo/review-audit/decision_id）、快照与 memo 规格、手工决策校验、confirm/cancel、precheck、link-based 只写一次 review、append-only review audit、360/attention、API/权限/审计/锁、FE-5/FE-6 契约、测试与 AC-01~18 映射、实施与未决 |
| v1.1 | 2026-12-27 | 按 Lead 独立评审 v1.0 REQUEST_CHANGES 修订：占用数量 CASE（部分成交终态按 filled_qty；create/amend 共用；AC-19）、memo PUT 先锁 decision 行且 confirm 锁后重读最新 memo、review-audit request_hash 先查 requestId 后分配 auditNo、backfill/formalEligible/sourceRefs capturedAt 时间真实性（AC-20）；统一 provenance 枚举、CLOSED 无 review→STATE_INCONSISTENT、metricsDefinitionComplete/unknown、AC-16/17 FE 与 AC-08 并发等未验。 |
| v1.2 | 2026-12-27 | Lead focused 复核：非回溯 RULE 仅允许 run.tradeDate==today；历史 run 必须显式 backfill=true+backfillReason → backfill=1、snapshot.captureStage=BACKFILL、formalEligible=false（不设 RULE replay 例外）；3-09 只接受 formalEligible=true；AC-20 增 RULE 历史 run 用例，补 RULE create 校验/测试。 |



