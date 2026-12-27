# PHASE3-10 自动化日跑与全链复现（A3）— 测试报告

> **版本：** v1.3 · 2026-12-27
> **阶段：** PHASE3-10（三期 A3）
> **状态：** 🧪 实现 + phase47 迁移 + 真实 BACKFILL 6-stage E2E + NORMAL 11-stage 集成测试（Clock 固定、trade/entry mock）；独立实现 review **APPROVE**；待用户验收
> **依据：** [设计](../../design/phase3/PHASE3-10-AUTOMATED-DAILY-RUN-FULL-CHAIN-REPLAY-DESIGN.md)（v1.2） · [详细设计](../../detailed-design/phase3/PHASE3-10-AUTOMATED-DAILY-RUN-FULL-CHAIN-REPLAY-DETAILED-DESIGN.md)（v1.2）

## 一、交付

- `file/phase47_automated_daily_run.sql`：5 张新表/索引（quant_daily_pipeline_def、quant_daily_run、quant_daily_action、quant_daily_experiment_stop、quant_chain_replay），已登记 db-init/目录约定。
- quant `automation/**`（21 main）：17 个 `/quant/automation/**` API；DailyPipelineDefService、DailyRunService（ensure/advance/locks/attempt/retry/cancel/verify/finalize）、DailyStageExecutor 11 stage、DailyActionTxService、DailyTickService、DailyReplayService、DailyQueryService、AutomationMapper、Trade/EntryClient、A3FormalGate/AutoConfirmGate/ExperimentStopGate、A3 support。
- quant application.yml：`a3.auto-confirm.mode=OFF`、trade/entry base-url/timeout；docker-compose quant env：`HAKIRA_A3_TRADE_BASE_URL=http://trade:9040`、`HAKIRA_A3_ENTRY_BASE_URL=http://entry:9020`、`A3_AUTO_CONFIRM_MODE=OFF`。
- `scripts/daily-run-ops.sh` + `daily_run_ops.py`：prereq/run/tick/retry/cancel/verify/status（退出码 0/1/2/3）；`docker-healthcheck.py` A3 只读增量（daily_run FAILED/陈旧 RUNNING/锁/WAITING/EXPIRED/replay invalid/无 run 等）。
- 设计要点：NORMAL 11 stage / BACKFILL 6 stage；复用 quant_pipeline_run(_attempt)；默认 OFF + EXPERIMENT_ONLY；A3FormalGate 与 3-09 v1.1 对齐；stopping.fired 阻断 ORDER_CREATE；probe 合规；全链回放 manifest/verify；无新服务/主题。

## 二、测试与迁移证据

- 测试：quant **312**（automation 20 + review 修复 9 + NORMAL 11-stage 集成 1，共 5 个 env-gated 真 MySQL 集成默认 skip；临时 schema 全过）、spark **182**（新增 A3Ops CLI 9 + A3 health 6）、trade 36、flink 206；全绿。review 修复后最终 `bash scripts/ci-local.sh --no-smoke` → **CI LOCAL PASSED**（doc-lint 0 error/2 warning；smoke skipped）。
- phase47：a7 在隔离 schema 双重执行并做 API/DDL 冒烟；Lead 备份 `/tmp/pre_phase47_backup.sql` 后对 dev 执行两遍成功：5 张表存在；旧基线（quant_metric_value 1422、quant_decision 2、factor_panel 2、evaluation_report 0）未变。
- 部署：quant 按新 compose env 重建/重启；`docker compose config --quiet` OK；healthcheck 23:18 全部通过（仅 WARN：PHASE3-10 尚无 A3 daily_run，调度未启用）。
- 只读 API smoke：`GET /quant/automation/overview`、`/pipelines`、`/attention` 均 resultCode=0；`daily-run-ops.sh status --json` 返回 pipelines []。
- **真实 A3 BACKFILL E2E**（23:39）：创建 pipeline definition `P3_A3_ACCEPT_R16`（v1 ACTIVE，lane med-score / QR-MED-SCORE-V1 / SIM-001 / PF-001，budget 10000）→ `POST /quant/automation/daily-runs`（tradeDate 2026-12-25，mode BACKFILL，reason）→ `dailyRunId QDR-20261225-72c2b223`，status **SUCCESS**，6 stages `GUARD/METRIC/RULE_RUN/DECISION_CREATE/EVALUATION/CHAIN_VERIFY` 全 SUCCESS（attempt 1）；counts decisions=1/pendingConfirmation=1/orders=0/evaluations=0；pending decision `QD-20261227233922403402` DRAFT。
- 回放/血缘：`latestReplay QCR-20261225-1bbb569a`，valid=true，issueCount=0，manifestHash `d9ab17eb816c90c9f90e32c01042c24bdd15ac04ac533a51cc299a4f9d2180f0`；replays total 1；lineage nodeCount=8/edgeCount=7；`GET daily-run detail` 可读。
- **NORMAL 11-stage 集成测试**（`A3FullNormalChainIntegrationTest`，env-gated）：固定 Clock=2026-12-25 17:50、隔离 MySQL 临时 schema、@MockBean TradeClient/EntryClient；11 stages GUARD→EXECUTE_ORDERS→REVIEW→METRIC→RULE_RUN→DECISION_CREATE→AUTO_CONFIRM→ORDER_CREATE→EVALUATION→ANCHOR→CHAIN_VERIFY 全部 SUCCESS attempt=1；daily_run WAITING_CONFIRMATION（默认 OFF，pending 1 DRAFT，无订单/无 AUTO_CONFIRM/ORDER_CREATE action）；EVALUATION reportCount=1；replay valid=true issueCount=0（9 checks，manifest stages 10，knownLimitations waiting snapshot），verify reused=true。**未走真实 trade/entry**。

## 三、未验 / 待 review

- 独立实现 review task-57：首轮 REQUEST_CHANGES 3 blocking → 已修 → **APPROVE**。blocking：① PAUSED 不应阻断既有 run（tick 用 listAllPipelines/listUnresolvedRuns；只新建 run 要求 ACTIVE）；② createDecision 业务异常捕获移出 @Transactional（StageExecutor 外层 catch + REQUIRES_NEW recordDecisionSkipped；真 MySQL 集成验证 rollback+SKIPPED）；③ AUTO_CONFIRM/ORDER_CREATE 每个动作前重读 Clock，超 deadline 写 SKIPPED FORMAL_WINDOW_CLOSED。另 countActionable 加 planned_qty>0；manifest limitation。
- 已做真实 BACKFILL 6-stage pipeline/run/replay/lineage；**未做 NORMAL 11 stage 全链 E2E**（依赖 trade/entry/3-09、当前周日/Clock 限制）；未触发失败/重试/取消/verify 的真实写路径。
- 未实测 auto-confirm EXPERIMENT_ONLY 真实确认、formal gate 跨午夜/stop/ORDER_CREATE probe 的真实 upstream 调用；这些只由单测/mock/隔离 schema 验证。
- 未做真实 trade/entry 联调；未做跨日 WAITING → 新确认 → ORDER_CREATE 的真实环境测试；BACKFILL 未包含 ORDER_CREATE/EXECUTE/ANCHOR，NORMAL 11-stage 仍需下个交易日/Clock 验证。
- 未更新 API-DOCUMENT/OpenAPI/typegen（3-09 评估 API 也仍待补），FE-6/FE-7 按用户要求暂不调用 Kimi 前端。

## 四、变更记录

| 版本 | 日期 | 变更 |
|---|---|---|
| v1.0 | 2026-12-27 | 首版：phase47 迁移 + quant automation/ops 实现 + 只读 API smoke；review 待完成 |
| v1.1 | 2026-12-27 | 实现 review APPROVE（3 blocking 修复：PAUSED/tx/deadline）；quant 311 tests；最终 ci-local PASS |
| v1.2 | 2026-12-27 | 真实 A3 BACKFILL 6-stage E2E SUCCESS；CHAIN_VERIFY valid，replay/lineage 可读 |
| v1.3 | 2026-12-27 | NORMAL 11-stage 集成测试（固定 Clock、mock trade/entry）通过；quant 312 tests |
