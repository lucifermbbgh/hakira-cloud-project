# PHASE3-03 实时账簿风控与交易流水复核（B1）— 测试报告

> **版本：** v1.3 · 2026-12-27
> **阶段：** PHASE3-03（三期 B1：实时账簿风控与交易流水复核）
> **状态：** 🧪 实现完成、独立实现 review **APPROVE**（首轮 3 blocking 已关闭）；**待用户验收**；AC-01~22 尚未逐项全部取证
> **依据：** [设计](../../design/phase3/PHASE3-03-REALTIME-LEDGER-RISK-TRADE-REVIEW-DESIGN.md)（v1.4） · [详细设计](../../detailed-design/phase3/PHASE3-03-REALTIME-LEDGER-RISK-TRADE-REVIEW-DETAILED-DESIGN.md)（v1.4）
> **关联：** [PHASE3-02 测试报告](PHASE3-02-DATA-STREAM-BATCH-PLATFORM-TEST-REPORT.md) · [API-DOCUMENT](../../design/API-DOCUMENT.md) · [阶段步骤与排期](../../design/phase3/THIRD-PHASE-STAGE-PLAN-DESIGN.md)

---

## 一、结论

PHASE3-03 B1 已按 v1.4 设计实现：7 张新表 + 12 条规则 v1.0 种子、`/quant/realtime/**` 只读聚合与唯一处置写接口、Flink `STREAM_RISK_REVIEW`（LIVE/REPLAY 同一入口）、运维脚本与 healthcheck 检查。实现经过独立 review：首轮 REQUEST_CHANGES（3 blocking），修复后 focused 复核 **APPROVE**（3 条均关闭，无新 blocking）。

- **测试**：Flink 152（B0 48 + B1 104）、quant 86（B0 22 + B1 64）、spark 12；最终 `ci-local.sh --no-smoke` 通过（23:48 后）；doc-lint **0 error / 2 warning**（FE-5、FE-7 测试报告后置）；frontend typecheck 通过、unit 60/60、全量 E2E **13/13 passed（35.1s）**。
- **运行**：B0 `b0-stream-ingest-normalize`、B1 `b1-stream-risk-review` LIVE 均 RUNNING；B1 runId `SJR-20261226-234305-a62f`（attempt 5），9 tasks RUNNING / 0 failed，checkpoint 与 heartbeat 新鲜；3 条 REPLAY 告警留在 dev（`has_live_occurrence=0`、`origin=REPLAY`，当前默认视图隐藏）。
- **关键补齐**：REPLAY bounded drain（默认 125000ms）已实现并实跑：`FILL_WITHOUT_VOUCHER`（120s grace 后）、`VOUCHER_BOOKING_MISMATCH`（audit 后提交 gate）、`LOOKUP_NOT_VISIBLE` skip 均在 REPLAY E2E 中产出；asOf 不泄漏 current 业务节点/未来 dataCutoff；duplicate LIVE 不再提升 has_live_occurrence（设计 v1.4）。
- **尚未完成**：AC-01~22 未逐项逐条关闭；部分操作仅单测（outbox-retry、savepoint 升级、startPolicy earliest、reconcile 心跳超时、cutover clean、parity --strict、真实 SLA 样本）；用户验收未签。**23:53:46 及 00:06:09 全量 `docker-healthcheck.py` 全部通过**（10m ERROR 窗口已清零；00:06 B0 checkpoint 72 / B1 checkpoint 46，B1 run 4ec3… RUNNING）。

**不宣称 PHASE3-03 验收通过**；本报告只证明实现与已验证证据，用户验收由后续门禁完成。

## 二、交付范围

| 范围 | 交付 |
|---|---|
| DB | `file/phase41_realtime_alert.sql`：7 张新表 + 12 条 `alert_rule` v1.0 种子（`legacy_superseded=0`）；`scripts/db-init.sh` 已登记，dev 连跑两遍幂等；`file/phase41_realtime_alert_rbac.sql`：ALERT_VIEW / ALERT_DISPOSE / ALERT_CLOSE_REVIEW / RISK_OVERRIDE + 角色映射 |
| quant | `/quant/realtime/alerts`（列表/摘要/详情/证据/rules/eval-skips）只读；`POST /quant/realtime/alerts/{id}/dispositions` 唯一写；状态机、第二人复核、RISK_OVERRIDE、抑制、requestId 幂等、`seq` + `state_after_json` asOf 回放、outbox relay（@Scheduled 2s）、audit_log 镜像；旧 audit_finding / risk_alert 统一只读视图 |
| Flink | 新作业 `STREAM_RISK_REVIEW`（LIVE/REPLAY）：12 条规则目录、规则/观测/窗口求值、5 条窗口算子（seenEventIds 防重复）、FillGrace 120s、CommitVisibilityGate（3s+[2,5,10]s）、水印、AlertJdbcSink、EvalSkipJdbcSink、RiskRunLedger、metrics；`ReplayDrainSource`（v1.4 修复） |
| ops | `scripts/realtime-ops.sh` / `realtime_ops.py`（10 子命令）；`scripts/docker-healthcheck.py` 增加 B1 作业/账本/API 检查；`scripts/ci-local.sh` py_compile；`docker-compose.yml` quant Kafka env + Flink TM `slots=3` / `metaspace=256m` / `process=1024m` |
| 未改 | 旧业务表、canonical 表、旧告警表、entry/trade/task 代码、B0 `/quant/bigdata/**` 行为、frontend |

## 三、验证证据

### 3.1 单测与本地 CI

| 项 | 结果 |
|---|---|
| Flink | 152 tests（B1 104，含 ReplayDrainSource 5、operator harness、窗口/闸/规则单测）PASS |
| quant | 86 tests（B1 64：状态机、asOf、权限、SQL 断言、证据、ledger 并发/幂等）PASS |
| spark | 12 tests PASS（未改 B0） |
| `bash scripts/ci-local.sh --no-smoke` | 最终 **CI LOCAL PASSED**（23:48 后，review 修复后复跑）；BUILD/TEST OK |
| `bash scripts/doc-lint.sh` | 0 error / 2 warning（FE-5、FE-7 测试报告后置） |
| frontend | `npm run typecheck` PASS；unit 18 files / **60/60** PASS；E2E **13/13**（`npm run test:e2e` 35.1s，含 B0 数据底座页） |

说明：本机 Surefire 3.6.0 有 SUREFIRE-3460 动态 agent 回归；quant 测试通过 `SurefireWarmupBase` 规避。

### 3.2 运行状态（2026-12-26 23:45 后）

- B0 LIVE：job `78bed60e29858b082855fbfec800a51f`，runId `SJR-20261226-232947-1704`，checkpoint 推进；
- B1 LIVE：job `4ec3f1ed749a437ba0b14333ee01ae89`，runId `SJR-20261226-234305-a62f`（attempt 5），9 tasks RUNNING / 0 failed（最终 jar 含 drain + B3 修复）；
- `scripts/docker-healthcheck.py`：B1 作业 RUNNING、B1 账本心跳/checkpoint 新鲜、`/quant/realtime/alerts/summary` resultCode=0 均 OK；23:42:54 REPLAY 收尾时 Kafka client `Selector$CloseMode` 的 4 条 JM ERROR 已在 23:53 后过期。**00:06:09 全量 healthcheck 全部通过**（近 10m ERROR 为 0；B0 checkpoint 72，B1 checkpoint 46；此前 23:53:46 也通过）。
- 环境事件：23:42 Nacos 重启（原因未定；post-restart 已按 AGENTS 重建 gateway/auth/entry/stock/trade/workflow/task/quant 的 JVM DNS 缓存）。随后 chain/verify 因新 REPLAY 期 fixture 报 PERIOD_MISMATCH，已按既有期间快照版本化流程 `POST /chain/anchor {period:202612, includeAudit:true}` 追加 block 27；随后发现 gate fixture `TEST-RPL-GATE-0001` 让 SIM-001 对账多 1000 差异（`f0-f2` E2E 失败）。通过正常 `/entry/post` 追加余额平衡的冲正凭证 `PZ-20261226-002`（借 1101/贷 1002 各 1000）恢复对账，再 anchor 到 block 28（verify valid=true、matchedVouchers=200、blocks=28）。再跑全量 E2E 13/13。旧区块未改。

### 3.3 REPLAY E2E（REPLAY drain 修复后）

- REPLAY ledger `SJR-20261226-234047-a3f0`（replayKey `b1-replay-e2e-drain`）SUCCESS，23:40:48 → 23:42:54（约 126s），input=3、output=3、duplicate=0、dlq=2，metrics `replayDrainMs=125000`；
- `TEST-B1-RPL-ORDER-0001`：无 voucher link 的 ORDER_FILLED → **FILL_WITHOUT_VOUCHER**（occurrence visible 23:42:49.645，约于处理时后 120s，证明 bounded input 结束后作业仍存活等 timer）；
- `TEST-B1-RPL-GATE-0001`：先 audit-events，23:40:58 后写 journal fixture → **VOUCHER_BOOKING_MISMATCH**（visible 23:40:59.304，actual.reasonCodes=[NOT_BALANCED, LINE_SUM_MISMATCH]），gate 在重试窗口内命中；
- `TEST-B1-RPL-GATE-0002`：始终无 journal → **alert_eval_skip(LOOKUP_NOT_VISIBLE)**，证明 gate 重试耗尽同样走完；
- 3 条 REPLAY 告警均为 `origin=REPLAY`、`has_live_occurrence=0`、`occurrence_count=1`、status=OPEN；同批 duplicate 测试：`input=2,output=0,duplicate=2`，无新增 outbox/occurrence（修复前 bug 后的重放验证）。

### 3.4 实现 review 修复回归

- **B1 REPLAY drain**：`ReplayDrainSource/DrainSourceReader` 仅包 REPLAY，bounded 输入结束后保持作业到 drain 到期；默认 `--replayDrainMs=125000`；单测 5 个；实际 E2E 见 §3.3。
- **asOf**：`AlertEvidenceService` 的 asOf 分支完全跳过 current 业务表查询（order/fill/voucherLink/voucher/relatedEntries/consumeLog/outbox/tradeOpsLog/auditLog 为空或 null），缺失进 missing；`detail/list` 以 asOf occurrence 聚合及 observed 回放返回 dataCutoff/evidenceAsOf/dataAsOf/lastEventAt/expected/actual；实测 `asOf=23:20` 不再返回 23:24 的 dataCutoff。`actualImpact/potentialImpact` 在 asOf 下恒 null（observed 未存 impact，非阻断，文档明确口径）。
- **B3**：设计 v1.4 撤销 v1.3 duplicate-LIVE 提升；只有成功插入的 `is_replay=0` occurrence 才计入 `has_live_occurrence`；duplicate 分支只 COMMIT + duplicateCount；current 与 asOf 一致（旧 v1.3 口径已撤销）。quant 新增 duplicated LIVE 隐藏回归测试。
- **权限**：`REVIEW_CLOSE` 在 operator 缺失时 `allowedActions` 不再标记为允许（服务端仍拒绝）。
- **旧测试数据修复**：两条 23:19 的 LIVE 告警（此前旧 `ON DUPLICATE KEY` affectedRows bug 导致 `occurrence_count=2` 而只有 1 条 occurrence）已按 occurrence 修复为 occurrence_count=1、last_seen_at/data_cutoff/evidence_as_of 与唯一 occurrence 一致。该两条不作为 AC-13/20 证据。

### 3.5 尚未实跑 / 已知缺口

- AC-01~22 未逐项逐条生成证据矩阵；本文仅列本轮已跑；验收前建议补完整 AC 证据表。
- 未实跑：`outbox-retry` 命令、savepoint 升级（risk-cancel/--savepoint、risk-up --savepoint）、`--startPolicy earliest`（仅单测）、`risk-reconcile-runs` 的 HEARTBEAT_TIMEOUT/PENDING 分支、cutover `clean=true`、`parity --strict`、真实 SLA 样本；（全量 10m healthcheck 已于 23:53:46 复跑通过）
- 未做写接口权限负例/E2E：quant builder 做过本地 DB 冒烟（ACK→ACKNOWLEDGED、幂等、HIGH PENDING_REVIEW、同人复核拒绝、bob APPROVE、asOf、SUPPRESS、outbox SENT、audit_log），但未沉淀为完整可重复 E2E；
- Kafka client 关闭时的 `NoClassDefFoundError: Selector$CloseMode` 4 条 JM ERROR 是 flink-connector-kafka 3.2.0-1.18 与 Flink 1.18 kafka-clients 版本不匹配的日志噪音，不致命，仍会导致 10m health 窗口失败，未在本次升依赖；
- REPLAY drain 默认 125s 对 120s grace 只留 5s 余量，背压/checkpoint 延迟大时建议 `--drain-ms` 调大（或后续调默认）；
- asOf `actualImpact`/`potentialImpact` 恒 null（观察 JSON 未存 impact）；
- 测试夹具仍留在 dev（`TEST-B1-FLINK-SMOKE-0001`、`TEST-B1-RPL-*`、`TEST-RPL-GATE-*`、`journal_entry TEST-RPL-GATE-0001`）；验收/UI 演示前应标注或清理；
- 23:42 Nacos 重启后按 AGENTS 重建依赖 JVM；后续需复查是否再次重启（可能与内存压力有关；TM 1024m + 各 JVM 余额）。

## 四、复现命令

```bash
bash scripts/ci-local.sh --no-smoke
python3 scripts/docker-healthcheck.py
bash scripts/realtime-ops.sh risk-status
bash scripts/realtime-ops.sh risk-replay --help
cd frontend && npm run typecheck && npm run test:unit && npm run build && npm run test:e2e
```

## 五、变更记录

| 版本 | 日期 | 变更 |
|---|---|---|
| v1.0 | 2026-12-26 | 首版：PHASE3-03 B1 实现 + 两轮实现 review（首轮 REQUEST_CHANGES 3 blocking，复核 APPROVE）+ REPLAY drain/asOf/B3 证据 |
| v1.1 | 2026-12-26 | 23:53:46 全量 healthcheck 全部通过（窗口清零）；终态证据更新 |
| v1.2 | 2026-12-26 | 记录 SIM-001 对账恢复（冲正凭证 + anchor 28）；frontend typecheck/unit 60/60/E2E 13/13；最终 ci-local 通过 |
| v1.3 | 2026-12-27 | 00:06:09 全量 healthcheck 再次通过（B0 checkpoint 72 / B1 checkpoint 46）；记录最终状态 |
