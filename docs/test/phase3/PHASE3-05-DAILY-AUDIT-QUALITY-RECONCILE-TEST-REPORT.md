# PHASE3-05 日终规模化底座（B3-lite）— 测试报告

> **版本：** v1.0 · 2026-12-27
> **阶段：** PHASE3-05（三期 B3-lite）
> **状态：** 🧪 实现 + 迁移 + 首跑通过；独立实现 review **REQUEST_CHANGES**（1 blocking：缺 job/lock/ledger 集成测试）；待用户验收
> **依据：** [设计](../../design/phase3/PHASE3-05-DAILY-AUDIT-QUALITY-RECONCILE-DESIGN.md)（v1.1） · [详细设计](../../detailed-design/phase3/PHASE3-05-DAILY-AUDIT-QUALITY-RECONCILE-DETAILED-DESIGN.md)（v1.1）

## 一、交付

- `file/phase43_daily_audit_quality_reconcile.sql`：4 张新表；已加入 `scripts/db-init.sh` 并在 dev 连续执行两次；
- Spark：`DailyFullAuditJob` / `DailyMarketQualityJob` / `DailyReconcileJob` + `b3/**`（B3Lock、B3RunLedger、FullAuditCatalog、MarketQualityRules、ReconcileClassifier 等）；
- quant：`/quant/bigdata/b3/**` 5 个 QUANT_VIEW 只读 API（overview、audit findings、market-daily、reconcile summary/diffs）；
- ops：`scripts/b3-ops.sh` / `b3_ops.py`（audit-full、market-quality、reconcile、daily、status、cutover-status）；`docker-healthcheck.py` 增加 B3 只读检查；
- 集成：`scripts/db-init.sh`（两 phase43 SQL）、`scripts/ci-local.sh`（b3_ops py_compile、trade 测试）、`docs/conventions/目录约定.md`。

## 二、已跑证据

- 测试：Spark **40**（B3 28）/ quant **154**（含 B3 11 与 A2 29）/ trade **36** / flink **206**，均 0 failures；`ci-local --no-smoke` **PASS**。
- 迁移：phase43 DAILY 在临时 schema 两次成功；已对 dev 备份并执行两次；4 张表存在。
- 首次 `b3-ops.sh daily --trade-date 2026-12-25 --triggered-by lead`（02:03）：
  - `AUDIT_FULL` SUCCESS（runId QPR-20261225-AUDIT_FULL，attemptId QPA-20261225-AUDIT_FULL-0001，totalHits=2：VOUCHER_WITHOUT_FILL、COST_MISMATCH；为 dev 测试夹具导致的真实 findings）；
  - `MARKET_QUALITY` SUCCESS overall=WARN，snapshot `SNP-MARKET_QUOTE_DAILY-20261225-1798308198672`，rowCount=1，coverage WATCH_UNIVERSE/notFullMarket=true，missingCount=7；
  - `RECONCILE` SUCCESS overall=CONSISTENT，diffCount=0，unexplained=0；
  - 查询五个 API 成功后 healthcheck **02:05:14 全部通过**；07:29 再检健康通过。
- 旧数据/权限：`/quant/bigdata/b3/overview?tradeDate=2026-12-25`、findings、reconcile summary、snapshot 详情均 resultCode=0；QUANT_VIEW 权限路径沿用 B0。
- 部署：phase43 migration（与 A2 共用 phase43 前缀、不同文件）→ 重建 quant → 重建 spark-job 镜像；A2 同时重建 trade。期间 Nacos 在 Spark 运行后重启一次（原因未确认，memory 压力嫌疑），已按 AGENTS 重建 gateway/auth/entry/stock/trade/workflow/task/quant；之后 02:05、07:29 健康全通过。

## 三、实现 review 待关闭

b0-reviewer 对源码的静态复核：**REQUEST_CHANGES（1 blocking）**：
- 缺设计 §9.1 的 FullAuditRulesTest、B3OpsCliTest、Daily*Job、B3RunLedger、B3Lock 的执行测试；Spark 40 中 B3 只有 28 个纯函数测试。要求在隔离 MySQL schema/Spark local 运行 job+lock+ledger+full-audit-rule 的集成测试，至少覆盖 AC-01~13 的关键写入断言。
- 真实 dev 首跑（上面）提供了一部分运行时证据，但不能替代自动化测试。
- 非阻断：`DailyReconcileJob.loadFirstLiveStart` 取全量 MIN(started_at) 未按 audit cutoff 截断，原因码可能不准（应加 started_at<=auditCutoff）；CASH 无辅助维度历史行的 SIM-001 fallback 风险需隔离夹具；Spark→Java 类型、真实 MySQL DDL/GET_LOCK 生命周期等仍需更多验证。

## 四、未验 / 已知边界

- AC-01~16 未逐项矩阵；锁冲突/并发/孤儿恢复（ORPHANED_ATTEMPT）、SNAPSHOT_SCOPE_CHANGED、quality gate 失败、strict 退出 1、NEEDS_REVIEW、scope 变化等尚未做成自动化断言（部分纯函数单测已覆盖）。
- 未重跑所有 b3-ops 子命令；未测 daily 多 T 并行、参数错误 2/锁冲突 3。
- `b3-ops` 的调度与 healthcheck 的锁/孤儿检查未在真实失败路径上操作。
- Nacos 重启原因未定；建议后续给 Spark 限制 driver/executor 内存（或评估环境 memory）后再长跑。

## 五、变更记录

| 版本 | 日期 | 变更 |
|---|---|---|
| v1.0 | 2026-12-27 | 首版：B3-lite 实现/迁移/首跑/健康；独立实现 review 1 blocking 未关 |
