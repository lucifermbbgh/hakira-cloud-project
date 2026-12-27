# PHASE3-07 研究数据底座（A4/R1）— 测试报告

> **版本：** v1.1 · 2026-12-27
> **阶段：** PHASE3-07（三期 A4/R1）
> **状态：** 🧪 实现 + phase44 迁移 + 首个 DatasetBuild 成功；独立实现 review **APPROVE**（2 blocking 已关闭）；待用户验收
> **依据：** [设计](../../design/phase3/PHASE3-07-RESEARCH-DATA-FOUNDATION-DESIGN.md)（v1.2） · [详细设计](../../detailed-design/phase3/PHASE3-07-RESEARCH-DATA-FOUNDATION-DETAILED-DESIGN.md)（v1.2）

## 一、交付

- `file/phase44_research_data_foundation.sql`：12 张新表 + quant_metric 动态扩列/9 个 v1 定义版本/2 个行业快照种子/基准种子；已加入 `scripts/db-init.sh` 与目录约定。
- quant `research/**`：行业快照/多根树/成员、DatasetVersion 查询、Universe filter/checksum/冻结、Factor catalog/batch/value/异常、Benchmark、Research overview；19+ `/quant/research/**` 端点；`FactorCalculator` 共享（QuantMetricService.calc 委托，旧行为保持）。
- Spark `ResearchDatasetBuildJob` + dataset/**：命名锁/attempt/孤儿、checksum、coverage、7 项质量规则、lineage、复用零写入/新版本 supersedes/FAILED gate；driver 侧流式 checksum（不建 SparkSession）。
- `scripts/research-ops.sh`（dataset-build/industry-import/status）+ `docker-healthcheck.py` 增量检查。
- 集成：db-init、ci-local（research_ops py_compile）、目录约定（Lead）。

## 二、已跑证据

- 测试：quant **191**（research 31 新测试）、spark **88**（B3 57 + research 31 新，含 8 job integration）、trade 36、flink 206；全绿；review 修复后最终 `ci-local --no-smoke` **PASS**（BUILD/TEST OK；doc-lint 0 error/3 warning；smoke skipped）。
- phase44 在临时 schema 两遍幂等并 DROP；dev 备份后执行两遍成功；旧基线 `quant_industry_node 7 / member 79 / quant_rule 3 / quant_metric 9 / quant_metric_value 1422` 不变；2 个快照（旧种子 7/79；多根 MANUAL_SEED 11/88/2 根/深度3）。
- 部署：重建 quant + spark-job；`GET /quant/research/overview` resultCode=0（industry snapshots、latestDatasetBuild 等）。
- 首次 `research-ops.sh dataset-build --as-of 2026-12-25 --from 2026-01-05 --triggered-by lead`：**SUCCESS**，`DSV-20261225-0001`，rowCount **1,236,166**，qualityStatus PASS，checksum `70c83ad9733558c53be54837f7bca69192f5753d46ed6dc5b25dd8eb7944837a`，dateFrom 2026-01-05 → dateTo 2026-12-25，attempt 1。
- 第二次同参数：**reused=true**（同 datasetVersionId/checksum，attempt 2；复用不新 dataset）；这一轮前把 Spark driver memory 限制到 512m（见下）。
- healthcheck：迁移后 08:27 首次（overview OK，行业非官方 WARN、无 build WARN）；dataset-build 后因 Nacos 被重启曾失败，恢复并 08:29 **全部通过**；08:30 第二次 build 后 Nacos 未再重启（待最终 10m 窗口再确认）。

## 三、重要环境事件 / 修正

- 首次 dataset-build 以默认 Spark driver 内存（约 1g）运行时，Nacos 发生重启（与 B3 Spark 运行后相同，memory 压力嫌疑）。已按 AGENTS 重建 gateway/auth/entry/stock/trade/workflow/task/quant，并**在 b3_ops.py / research_ops.py 的 spark-submit 加 `--conf spark.driver.memory=512m`**。第二次 dataset-build 期间 Nacos 保持 up（08:30），待更长观察。
- B3/A2 上线后的 Kafka fetch timeout 曾持续，08:00 左右重启 Kafka（compose 服务名为 `hakira_ledger_kafka`）后旧日志过期，08:10 全绿；属于基础设施事件，与 3-07 代码无直接关联。

## 四、未验 / 风险

- 独立实现 review（task-40）**APPROVE**（2 blocking 关闭：Universe 显式 snapshot standardCode/PUBLISHED 校验；并发 DuplicateKeyException 后重读 reused=true；补测试）。`IndustryService.listSnapshots` status 默认 PUBLISHED。Lead 又修 `MarketSupport.snapshotView` volume=null 的数值三元解箱 NPE。
- PHASE3-08 设计 v1.1 的 review 进行中（不计入 3-07）。
- AC-01~20 未逐项矩阵；未真实调用 industry-import（已用临时 schema 做 CLI 验证）、未在 dev 创建 universe/factor-batch、未跑全量因子计算/基准接口；未做多根树 UI/FE-7 E2E。
- 全历史（2018 起 ~950 万行）dataset-build 耗时未测（本次仅 2026-01-05 起 1.24M 行）；官方申万授权/历史文件未获得，仅有 MANUAL_SEED 非官方种子；多根参考快照为测试夹具。
- healthcheck 的 research 相关检查为新增，真正的 FAILED/陈旧分支未在 dev 现场触发。

## 五、变更记录

| 版本 | 日期 | 变更 |
|---|---|---|
| v1.0 | 2026-12-27 | 首版：PHASE3-07 实现/迁移/首次 DatasetBuild/复用；review 待完成；记录 Nacos memory 事件与 512m 临时修正 |
| v1.1 | 2026-12-27 | 实现 review APPROVE（Universe 2 blocking 已关闭）；quant 191 tests |
