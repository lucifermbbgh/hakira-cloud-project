# PHASE3-08 因子验证、策略回测、全市场批与实验预登记（R2/B3-scale）— 测试报告

> **版本：** v1.1 · 2026-12-27
> **阶段：** PHASE3-08（三期 R2/B3-scale）
> **状态：** 🧪 实现 + phase45 迁移 + 真实 API→Spark→报告 E2E 通过；独立实现 review **APPROVE**（1 blocking 已修）；待用户验收
> **依据：** [设计](../../design/phase3/PHASE3-08-FACTOR-VALIDATION-BACKTEST-EXPERIMENT-DESIGN.md)（v1.3） · [详细设计](../../detailed-design/phase3/PHASE3-08-FACTOR-VALIDATION-BACKTEST-EXPERIMENT-DETAILED-DESIGN.md)（v1.3）

## 一、交付

- `file/phase45_research_validation_backtest.sql`：13 张新表（panel/value、validation/horizon/daily、correlation、strategy_version、backtest run/equity/trade/position、experiment、research_report；含 v1.3 冻结 warnings/limitations 列），已在 db-init/目录约定登记，dev 备份后连续执行两遍。
- quant R2 包：`/quant/research/**` 新 GET/POST（factor-panels/validations/correlations、strategies、backtests+equity/trades/positions、experiments(+new-version/decisions)、reports、overview.r2）；自然键 `GET_LOCK`、requestId 幂等、inputChecksum 复用、reproduce、ExperimentGuard（QuantDecisionService 极小接入）、report descriptive-only。
- Spark R2：4 个 one-shot job（ResearchFactorPanelJob / ResearchFactorValidationJob / ResearchFactorCorrelationJob / ResearchBacktestJob）+ engine/support（FactorPanelEngine、FactorFormulaPort、IC/RankIC、quantile、forward return、BacktestEngine/FeeModel/Accounting/Benchmark/Metrics/ResultHasher、R2RunLedger/Locks/Checksums）。
- ops：`research-ops.sh` 增加 factor-panel-build / factor-validate / factor-correlate / backtest / status；healthcheck 只读 R2 增量（13 表缺失 WARN、FAILED/陈旧 RUNNING/孤儿/锁检查）。

## 二、测试与迁移证据

- 测试：quant **239**（R2 新增 46 + review 修复 2）、spark **167**（R2 新增 58 + 修复 3；含 4 个隔离 MySQL jobs IT；另有 R2OpsCli 11 / R2Healthcheck 7）、trade 36、flink 206，全绿；review 修复后最终 `bash scripts/ci-local.sh --no-smoke` → **CI LOCAL PASSED**（BUILD/TEST OK；doc-lint 0 error/2 warning；smoke skipped）。
- phase45 在临时/隔离 schema 验证幂等；dev 备份 `/tmp/pre_phase45_backup.sql` 后执行两遍成功：13/13 新表；旧基线 7/79/3/9/1422/4/2 不变。
- 部署：quant 重建并重启（新 R2 API）；spark-job 镜像重建（R2 jobs）；`GET /quant/research/overview` 返回 r2 块 counts。
- Nacos 在连续 R2 Spark 作业后于 21:55 再次重启（512m driver 内存仍发生；业务 gateway/Flink 正常）；本报告末尾 healthcheck 以重启后结果为准。

## 三、真实 dev E2E（2026-12-27 21:52–21:55）

从 3-07 dataset 创建 ALL_A_SHARE Universe，走完 PHASE3-08 主链路：

| 对象 | ID/结果 |
|---|---|
| Universe | `US-20261225-fe0ed574d9b3`，5215 codes，8 excluded（`NO_BAR_ON_T`），createdBy admin |
| FactorPanel MA20 | `FP-20261225-449905e5`，SUCCESS，31,290 rows，ok 31,265，anomaly 922，coverage 0.999201 |
| FactorPanel MA60 | `FP-20261225-1addb454`，SUCCESS，31,290 rows，ok 31,221，anomaly 903，coverage 0.997795 |
| FactorValidation | `VL-20261225-f4b6f8c9`，SUCCESS，sampleStatus=INSUFFICIENT（horizons 2、daily 12 行、minObs/minDates=5）；**不冒称通过** |
| FactorCorrelation | `FC-20261225-46d88223`，SUCCESS，ADEQUATE，nDates 6，meanCorr≈0.9972 |
| StrategyVersion | `SV-20261227-14c92968`，ACTIVE，SCORE，topN 20，MA20 v1 |
| BacktestRun | `BT-20261218-afed2d63`，SUCCESS，K=5，equity 6 行，trade 48 行，initialEquity 1000000.00；resultHash `791cc1609eafecae952425d5eaf468df95b68d9cb7c17c99e08cfd9b7a285264` |
| Experiment | `EXP-20261227-ac066181`，REGISTERED，v1，EXCESS_RETURN，minSamples 30 |
| Reports | `RPT-20261227-29ddc84c`（EXPERIMENT_REGISTRATION）与 `RPT-20261227-fdeabfb1`（BACKTEST），conclusion.level=DESCRIPTIVE_ONLY，reportHash 已落 |

- 每个环节均为：HTTP POST 建 REQUESTED → `research-ops.sh ... --triggered-by lead` 触发对应 Spark job → DB/API 读回 SUCCESS；非手工改表。
- 用了短窗口（2026-12-18..25；validation minObs/minDates=5）以控制资源；样本不足被如实标 INSUFFICIENT。

## 四、实现 review / 未验

- 独立实现 review task-45：首轮 REQUEST_CHANGES 1 blocking → 已修 → **APPROVE**。blocking：同 metricCode 多版本被按 metricCode 作为 map key 覆盖；Spark `factorValues`/`StrategySignalEvaluator` 改用 `metricCode@metricVersion` 并校验重复 key，BacktestService 拒绝同 code@version 的两个 panel（`FACTOR_PANEL_SET_MISMATCH`），保留同 code 多版本合法语义；新增 5 个测试（quant 2 + spark 3）。
- 未做全市场全历史性能（5,215 codes × 更长窗口/250 交易日）与时延压力；未做真实 worker 并发/锁冲突、duplicate-key 的 MySQL 并发 E2E；只跑了全部主链路单链路。
- 未逐项执行 AC-01~22 的负例（industry 快照窗口守卫、INSUFFICIENT_SAMPLE 的各种组合、requestId 冲突、reproduceOf、Experiment new-version/并发、初始持仓等）；部分由单测/隔离 IT 覆盖。
- 未做 FE-7 页面/TS 函数契约 E2E；未更新 API-DOCUMENT/OpenAPI/typegen；官方行业授权/全历史性能未验。
- Nacos 重启的原因未完全定位（当前 memory 压力嫌疑）；每次连续 Spark 作业后需关注 healthcheck 日志窗口。

## 五、变更记录

| 版本 | 日期 | 变更 |
|---|---|---|
| v1.0 | 2026-12-27 | 首版：PHASE3-08 实现/迁移/真实 API→Spark E2E；review 待完成 |
| v1.1 | 2026-12-27 | 实现 review APPROVE（同 metricCode 多版本 key blocking 已修）；quant 239/spark 167；最终 ci-local PASS |
