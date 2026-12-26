# PHASE3-05 日终规模化底座（B3-lite）— 测试报告

> **版本：** v1.1 · 2026-12-27
> **阶段：** PHASE3-05（三期 B3-lite）
> **状态：** 🧪 实现 + 迁移 + 首跑通过；独立实现 review **APPROVE**（首轮 1 blocking 已被新集成测试关闭）；待用户验收
> **依据：** [设计](../../design/phase3/PHASE3-05-DAILY-AUDIT-QUALITY-RECONCILE-DESIGN.md)（v1.1） · [详细设计](../../detailed-design/phase3/PHASE3-05-DAILY-AUDIT-QUALITY-RECONCILE-DETAILED-DESIGN.md)（v1.1）

## 一、交付

- `file/phase43_daily_audit_quality_reconcile.sql`：4 张新表；已加入 `scripts/db-init.sh` 并在 dev 连续执行两次；
- Spark：`DailyFullAuditJob` / `DailyMarketQualityJob` / `DailyReconcileJob` + `b3/**`（B3Lock、B3RunLedger、FullAuditCatalog、MarketQualityRules、ReconcileClassifier 等）；
- quant：`/quant/bigdata/b3/**` 5 个 QUANT_VIEW 只读 API（overview、audit findings、market-daily、reconcile summary/diffs）；
- ops：`scripts/b3-ops.sh` / `b3_ops.py`（audit-full、market-quality、reconcile、daily、status、cutover-status）；`docker-healthcheck.py` 增加 B3 只读检查；
- 集成：`scripts/db-init.sh`（两 phase43 SQL）、`scripts/ci-local.sh`（b3_ops py_compile、trade 测试）、`docs/conventions/目录约定.md`。

## 二、已跑证据

- 测试：Spark **57**（B3 45，含 17 个新集成/job/CLI 测试）/ quant **160**（含 B3 11、A2 29 + fix 6）/ trade **36** / flink **206**，均 0 failures/errors/skipped；`ci-local --no-smoke` PASS。
- 迁移：phase43 DAILY 在临时 schema 两次成功；已对 dev 备份并执行两次；4 张表存在。
- 首次 `b3-ops.sh daily --trade-date 2026-12-25 --triggered-by lead`（02:03）：
  - `AUDIT_FULL` SUCCESS（runId QPR-20261225-AUDIT_FULL，attemptId QPA-20261225-AUDIT_FULL-0001，totalHits=2：VOUCHER_WITHOUT_FILL、COST_MISMATCH；为 dev 测试夹具导致的真实 findings）；
  - `MARKET_QUALITY` SUCCESS overall=WARN，snapshot `SNP-MARKET_QUOTE_DAILY-20261225-1798308198672`，rowCount=1，coverage WATCH_UNIVERSE/notFullMarket=true，missingCount=7；
  - `RECONCILE` SUCCESS overall=CONSISTENT，diffCount=0，unexplained=0；
  - 查询五个 API 成功后 healthcheck **02:05:14 全部通过**；07:29 再检健康通过。
- 旧数据/权限：`/quant/bigdata/b3/overview?tradeDate=2026-12-25`、findings、reconcile summary、snapshot 详情均 resultCode=0；QUANT_VIEW 权限路径沿用 B0。
- 部署：phase43 migration（与 A2 共用 phase43 前缀、不同文件）→ 重建 quant → 重建 spark-job 镜像；A2 同时重建 trade。期间 Nacos 在 Spark 运行后重启一次（原因未确认，memory 压力嫌疑），已按 AGENTS 重建 gateway/auth/entry/stock/trade/workflow/task/quant；之后 02:05、07:29 健康全通过。

## 三、实现 review 结论：APPROVE（blocking 已关闭）

b0-reviewer 首轮 **REQUEST_CHANGES（1 blocking）**：缺 job/lock/ledger/全量审计 SQL/b3-ops 的执行测试。b3-architect 补测后复核 **APPROVE**，并独立执行 `mvn -q ... -pl hakira-ledger-spark -Dtest='B3*Test' test` exit 0：Spark 57 tests（B3 45，新增 17），failures/errors/skipped 0；测试后无 `b3_it_*` schema 残留。

- `B3IntegrationSupport`：MySQL 127.0.0.1:3307 的独立 `b3_it_*` schema，`CREATE TABLE ... LIKE hakira_ledger_dev` 建结构 + phase43 DDL；无 MySQL 时 Assume 跳过；未写 dev 数据。
- `B3FullAuditIntegrationTest`(3)：8 条规则真实 Spark SQL 夹具、5+3 分流、subject 裸值、CASH@2.0 aux/fallback、重跑 attempt 隔离；`B3LockLedgerIntegrationTest`(3)：真实 GET_LOCK/孤儿 ORPHANED_ATTEMPT/日历三种终态；`B3MarketQualityIntegrationTest`(3)：checksum V2/复用/scope change/FAILED 门；`B3ReconcileIntegrationTest`(4)：解释差异/REPLAY_ONLY/严格模式/start cutoff；`B3OpsCliTest`(4)：真实 bash CLI + fake docker 顺序/退出码。
- 非阻断已修：`DailyReconcileJob.loadFirstLiveStart` 加 `started_at<=auditCutoff`；CASH 无维度历史行 fallback 隔离夹具。
- 残留非阻断：quant B3 API 仍为 Mockito/SQL 字符串测试（缺真实 MySQL API 集成）；B3 healthcheck 增量无自动化测试；B3Db.fromEnv 测试 system property 覆盖可能泄漏到同 JVM 其他测试（当前全绿）；无 MySQL 时集成测试会 Assume 跳过，CI 需保证 3307 可达。
## 四、未验 / 已知边界

- AC-01~16 尚未逐项矩阵；本轮 17 个集成/CLI 测试覆盖锁/孤儿/attempt、8 规则、checksum/scope、reconcile strict 等关键写入断言；quant B3 API 的真实 MySQL 集成/healthcheck 自动化仍缺。
- 未重跑所有 b3-ops 子命令全部真实场景（无 MySQL 时集成会 Assume 跳过）；未测 daily 多 T 并行。
- 真实 dev 首跑（02:03）与 02:05 / 07:29 健康已通过；Nacos 在 B3 Spark 运行后重启一次，原因未定；建议限制 Spark driver/executor 内存后再长跑。
- B3 的 cutover（旧 5 条 audit_rule disabled / 回滚）未执行，仍待用户验收后人工 runbook。
## 五、变更记录

| 版本 | 日期 | 变更 |
|---|---|---|
| v1.0 | 2026-12-27 | 首版：B3-lite 实现/迁移/首跑/健康；独立实现 review 1 blocking 未关 |
| v1.1 | 2026-12-27 | 补 17 个隔离 MySQL+Spark local 集成/job/CLI 测试，review 1 blocking → APPROVE；Spark 57/quant 160 |
