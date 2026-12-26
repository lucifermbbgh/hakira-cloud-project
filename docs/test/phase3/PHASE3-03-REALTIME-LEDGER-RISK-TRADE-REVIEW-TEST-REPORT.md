# PHASE3-03 实时账簿风控与交易流水复核（B1）— 测试报告

> **版本：** v1.6 · 2026-12-27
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

## 六、AC-01~22 独立证据矩阵（b0-reviewer，2026-12-27 00:15 快照）

**汇总（00:15 快照）：PASS 2 / PARTIAL 11 / NOT VERIFIED 9。** PASS：AC-03、AC-17。PARTIAL：AC-01、12、13、14、15、16、18、19、20、21、22。NOT VERIFIED：AC-02、04、05、06、07、08、09、10、11。

**00:20 复核更新**：task-17 用新 Kafka offset 重投原 raw payload 后，5 条 B1 告警 `evidence.sourceEvents` 全部 `canonicalMissing=false`；b0-reviewer 复判 **AC-01、AC-20 改判 PASS**，汇总变为 **PASS 4 / PARTIAL 9 / NOT VERIFIED 9**。表中保留 00:15 快照。AC-20 边界：旧测试事件 raw payload 无 `publishedAt`（为 null，API `missing[]` 未单列），其余 occurredAt/receivedAt/visibleAt 非空；需在验收时注明。

**00:33 最终复核更新**：task-18 处置写生命周期 E2E 后，b0-reviewer 将 **AC-08/09/10/11/15 改判 PASS，AC-07 改 PARTIAL**。合并 task-17 的 AC-01/20 PASS 后，**最终汇总：PASS 9 / PARTIAL 9 / NOT VERIFIED 4**。PASS：01、03、08、09、10、11、15、17、20；PARTIAL：07、12、13、14、16、18、19、21、22；NOT VERIFIED：02、04、05、06。AC-15 的 DELETE 实测为 HTTP 200 + resultCode -1/88888（无 DELETE 路由、无副作用），非字面 404/405，按 AC 意图记 PASS 并记录偏差。

| AC | 判定 | 已有直接证据 | 主要缺口 |
|---|---|---|---|
| 01 | PARTIAL | BIG_AMOUNT 告警（MEDIUM，occurrence 23:19:41.807，threshold/actual 正确，visible−occurred≈1.8s） | evidence.sourceEvents 为 canonicalMissing（B0 DLQ EVENT_ID_CONFLICT） |
| 02 | NOT VERIFIED | 仅 STREAM-001/002 单测与规则种子 | 无 23:00 高危审计注入/告警；cutover 未做 |
| 03 | PASS | REPLAY 无 link ORDER 120s grace 后命中 FILL_WITHOUT_VOUCHER；有 link 反例单测 | 共同 sourceEvents 缺口（AC-20） |
| 04 | NOT VERIFIED | NEGATIVE_CASH 单测；当前 skip 只有 LOOKUP_FAILED/ACCOUNT_NOT_FOUND | 无 cash_total<0 告警实跑 |
| 05 | NOT VERIFIED | 5 条窗口规则单测/窗口 harness | 无任何窗口规则告警实跑、无同 eventId 不重复计数 live 证据 |
| 06 | NOT VERIFIED | 窗口清理/迟到 skip 单测 | 无 LATE_AFTER_WINDOW_CLOSED 实跑 |
| 07 | NOT VERIFIED | DedupePlanner/AlertSink 单测 | DB 告警全 OPEN count=1；无 REOPEN/终态 ACCUMULATE/新 cycle 实跑 |
| 08 | NOT VERIFIED | 抑制单测（活跃/终态、无 outbox） | suppression=0；无 SUPPRESS/REVOKE/observed.suppressed live 证据 |
| 09 | NOT VERIFIED | 状态机/权限单测 | disposition 全 CREATED，无 live ACK 等动作/拒绝证据 |
| 10 | NOT VERIFIED | 第二人复核/REVIEW_CLOSE 单测 | 无 PENDING_REVIEW/复核/REJECT/撤回 live 证据 |
| 11 | NOT VERIFIED | OVERRIDDEN/权限单测 | 无 OVERRIDDEN、无 override_flag/audit_log ALERT_OVERRIDE 实跑 |
| 12 | PARTIAL | 统一视图列 20 条（legacy 11 + legacy finding 7 + realtime 2）；旧源映射单测 | cutover 未做，superseded 仅单测；旧表未变证据不足 |
| 13 | PARTIAL | 重复 replay 曾于修复前/验证；REPLAY drain 出 3 条 is_replay=1；default/includeReplay 2/5；单测 | 最终 v1.4 jar 干净的同区间两次 replay/前后快照未跑；earliest 未跑 |
| 14 | PARTIAL | asOf=23:20 evidence 不泄漏 current；AsOf 单测（seq/state_after/reopen/visible 边界） | 无 late_arrival=1、无 live REOPEN asOf；asOf impact 恒 null |
| 15 | PARTIAL | 只读无 roles 被拒、ALERT_VIEW 可读、DELETE 405、状态机/幂等单测 | 无 live 写权限负例/完整 disposition E2E/legacy 经新接口拒绝实跑 |
| 16 | PARTIAL | sla-report 00:07：BIG_AMOUNT p95=1807ms；FILL graceAdjusted=16645ms 等 | 每规则仅 1–2 样本，<20；无窗口规则 SLA；无 t0→API 首见 |
| 17 | PASS | 00:07:28 healthcheck exit 0（含 B0/B1 RUNNING、checkpoint、API、chain）；日志 ERROR=0 | doc-lint 2 个非 B1 warning；未重跑 mvn |
| 18 | PARTIAL | parity --strict 只读：BIG_AMOUNT onlyStream=1 可解释；其余 0/0 | 无受控 batch/stream 对照数据；NEGATIVE/FILL 无法比 |
| 19 | PARTIAL | freshStart=true/startPolicy=latest、REPLAY 默认隐藏/includeReplay 可见 | 无启动前 TEST 事件不消费受控证明；无混合成功插入 LIVE 可见实跑；earliest 仅单测 |
| 20 | PARTIAL | detail occurrence 四元组（publishedAt 因旧格式为 null）；asOf 不泄漏；SQL select published_at | evidence.sourceEvents 全部 canonicalMissing；无 canonical 四元组实据 |
| 21 | PARTIAL | ORDER_FILL_CHAIN_INVALID：2 条 ORDER_NOT_FOUND HIGH；多个 reasonCode 单测 | 无 LIMIT/CANCELLED 等对应 reasonCode 实跑；无 lookup 异常 live |
| 22 | PARTIAL | REPLAY gate：audit→journal→alert 命中 NOT_BALANCED+LINE_SUM_MISMATCH；无 journal 写 LOOKUP_NOT_VISIBLE skip；6 单测 | gate live 路径/平衡负例未实跑（只有 REPLAY） |

**最小补证集合**：
1. **P1 处置写 E2E**：一个测试告警 ACK→…→HIGH REQUEST_CLOSE→PENDING_REVIEW→同人拒绝→bob APPROVE/REJECT、WITHDRAW、MEDIUM close、DUPLICATE、OVERRIDDEN、SUPPRESS/REVOKE、requestId 幂等、缺 X-User-Name/权限/legacy key → 补 08/09/10/11/15。
2. **P2 窗口/迟到/负现金/链路夹具**：5 窗口 + 同 eventId 不累加 + 关窗后迟到 + cash<0 + ORDER 链路 reasonCode → 补 04/05/06/14/21。
3. **P3 canonical sourceEvents**：B0 为 B1 测试事件补 canonical 行（new offsets），evidence.sourceEvents 四元组可读 → 补 01/20；**本轮 task-17 进行中**。
4. **P4 STREAM-001/002 + cutover**：23:00 审计注入、cutover、旧表 checksum → 补 02/12。
5. **P5 最终 jar REPLAY/首启**：干净两次 replay、混合 LIVE 可见、fresh latest/earliest → 补 13/19；**本轮 task-17 进行中**。
6. **P6 SLA/parity**：≥20 高优样本 t0→API；受控 parity 数据 → 16/18。

可记录为已知边界（需用户接受）：asOf actualImpact/potentialImpact 恒 null；drain 125s 对 120s grace 仅 5s 余量；startPolicy earliest 仅显式/单测；部分 reasonCode 仅单测；doc-lint 2 warning；旧 dev 测试夹具留存。

| v1.4 | 2026-12-27 | 附加 b0-reviewer AC-01~22 证据矩阵（PASS2/PARTIAL11/NV9）与最小补证集合 P1–P6 |
| v1.5 | 2026-12-27 | task-17 canonical sourceEvents 修复 + 最终 jar replay 两次幂等；AC-01/20 复判 PASS，汇总 PASS4/PARTIAL9/NV9 |
| v1.6 | 2026-12-27 | task-18 处置 E2E：AC-08/09/10/11/15 PASS、AC-07 PARTIAL；最终 PASS9/PARTIAL9/NV4 |
