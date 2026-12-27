# PHASE3-09 评估标准与评估报告（R3）— 测试报告

> **版本：** v1.1 · 2026-12-27
> **阶段：** PHASE3-09（三期 R3）
> **状态：** 🧪 实现 + phase46 迁移 + API 负例 smoke；独立实现 review **APPROVE**（3 blocking 已修）；待用户验收
> **依据：** [设计](../../design/phase3/PHASE3-09-EVALUATION-STANDARD-REPORT-DESIGN.md)（v1.1） · [详细设计](../../detailed-design/phase3/PHASE3-09-EVALUATION-STANDARD-REPORT-DETAILED-DESIGN.md)（v1.1）

## 一、交付

- `file/phase46_evaluation_report.sql`：`quant_evaluation_report` + `quant_evaluation_sample`（含唯一键/索引）；已登记 db-init / 目录约定；dev 备份后两遍成功。
- quant `evaluation/**`：`EvaluationController`（`/quant/research/evaluations` POST/GET/detail/samples/export）、`EvaluationReportService`、`EvaluationSampleBuilder`、`EvaluationMetricsCalculator`、`EvaluationVerdictResolver`、`EvaluationComparisonCalculator`、`EvaluationReportHasher`、`EvaluationRepository`、support/model。
- EVAL_STD_V1 15 指标、observations 15 key、样本漏斗/四条恒等式、as-of 订单状态（不直接信当前状态）、F-01–F-08 正式资格、minSamples 双门槛、EXPLORATORY/verdict、基准重算 c0/c1 校验、停止规则、人工 vs 规则比较、reportHash/sampleDigest、幂等/锁/audit。
- API：POST 同步生成不可变报告；list/detail/samples(真实分页)/export(json|markdown)；权限 QUANT_VIEW/QUANT_MANAGE；写操作人 X-User-Name。

## 二、已跑证据

- 测试：quant **282**（evaluation 新增 37 + review 修复 6）；review 修复后 `bash scripts/ci-local.sh --no-smoke` → **CI LOCAL PASSED**（BUILD/TEST OK；doc-lint 0 error/4 warning（其中 3-09 测试报告待登记）；smoke skipped）；其余模块此前为 spark 167、trade 36、flink 206。
- phase46：临时 schema 两遍幂等；dev 备份 `/tmp/pre_phase46_backup.sql` 后两遍成功：`quant_evaluation_report`、`quant_evaluation_sample` 存在；旧基线 7/79/9/1422/2 未变。
- 部署：重建并重启 quant；健康 22:55 全部通过。
- API smoke：`POST /quant/research/evaluations` `{experimentId:'EXP-20261227-ac066181', asOfDate:'2026-12-25'}` → 预期 `resultCode=1, errorCode=1000, errorInfo=...AS_OF_BEFORE_REGISTRATION: 2026-12-25`；未生成报告。
- 当前真实日期 2026-12-27（周日）且登记日 12-27，**没有合法 asOfDate**：asOf ≤ today 下 12-25 早于登记，12-26 非交易日、12-27 非交易日，12-28 尚未到。因此 AC-20 的真实 EXPLORATORY 报告尚未生成（设计明确：12-28 起或注入 Clock）；dev experiments 只有 1，无关联决策样本。

## 三、未验 / 待 review

- 独立实现 review task-54：首轮 REQUEST_CHANGES 3 blocking → 已修 → **APPROVE**。① stoppedReason 从 stopping.maxDrawdown 取值；② DuplicateKey 兜底 requestId→(experimentId,reportHash) 重读→reused→仍无 EVALUATION_INVARIANT_VIOLATION；③ markdown samples 链接用实际 reportId（hash 不含 reportId）渲染。另修 F-07 create_time null 失败、warnings 合并、markdown 保留 message/capturedAt。
- 真实 DB repository 集成、真实报告生成/导出、幂等/requestId、正式/非正式边界均未在 dev 活数据上验；a6 使用 dev 只读列名 dry-run + 临时库迁移 + 37 单测。
- AC-01~20 未逐项矩阵；AC-20 时间限制作上述说明；无关联决策所以当前只能 EXPLORATORY sampleCount=0。
- 未更新 API-DOCUMENT（3-09 的 `/quant/research/evaluations` 需后续补）、OpenAPI/typegen；前端 FE-7 暂缓（用户告知 Kimi 额度已尽，暂不调用前端开发）。

## 四、变更记录

| 版本 | 日期 | 变更 |
|---|---|---|
| v1.0 | 2026-12-27 | 首版：phase46 + evaluation 实现、迁移、API 负例 smoke；review 待完成 |
| v1.1 | 2026-12-27 | 实现 review APPROVE（3 blocking 修复）；quant 282 tests；最终 ci-local PASS |
