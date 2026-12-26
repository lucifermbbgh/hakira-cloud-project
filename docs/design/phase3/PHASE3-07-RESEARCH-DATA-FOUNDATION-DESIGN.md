# PHASE3-07 研究数据底座：时点行业、全市场与因子目录（A4 数据 + R1）— 设计文档

> **文档 ID：** DOC-PHASE3-07-DESIGN
> **版本：** v1.2 · 2026-12-27
> **阶段：** PHASE3-07 · 研究数据底座：时点行业、全市场与因子目录（A4 数据 + R1）
> **状态：** ✅ 设计评审通过（v1.2；待实现/验收）
> **维护人：** hakira
> **模块：** hakira-ledger-quant（研究数据读/写 API）· hakira-ledger-spark（DatasetVersion 构建）· `file/phase44_research_data_foundation.sql`（拟，实际编号由 Lead 分配）· `scripts/research-ops.sh`（拟）· 前端 FE-7 契约（Kimi 实现）
> **上游：** [第三期阶段步骤与排期 — 设计](THIRD-PHASE-STAGE-PLAN-DESIGN.md) · [第三期量化研究分析与大数据平台 — 总体设计](QUANT-RESEARCH-SYSTEM-OVERALL-DESIGN.md) · [三期 B 大数据与实时智能 — 设计](BIG-DATA-REALTIME-INTELLIGENCE-DESIGN.md)
> **关联：** [PHASE3-07 详细设计](../../detailed-design/phase3/PHASE3-07-RESEARCH-DATA-FOUNDATION-DETAILED-DESIGN.md) · [PHASE3-02 数据与流批平台底座 — 设计](PHASE3-02-DATA-STREAM-BATCH-PLATFORM-DESIGN.md) · [PHASE3-05 日终规模化底座 — 设计](PHASE3-05-DAILY-AUDIT-QUALITY-RECONCILE-DESIGN.md) · [PHASE3-06 决策闭环 2.0 — 设计](PHASE3-06-DECISION-CLOSURE-2.0-DESIGN.md) · [PHASE2-18 量化研究域 — 设计](../phase2/PHASE2-18-QUANT-RESEARCH-DOMAIN-DESIGN.md) · [FE-7 研究与实验工作台 — 总体设计](../../frontend/design/FE-7-RESEARCH-EXPERIMENT-WORKBENCH-DESIGN.md) · [FE-7 详细设计](../../frontend/detailed-design/FE-7-RESEARCH-EXPERIMENT-WORKBENCH-DETAILED-DESIGN.md) · [ARCHITECTURE](../ARCHITECTURE.md) · [ROADMAP](../../requirements/ROADMAP.md) · [INDEX](../../INDEX.md)
>
> **本轮约束：** 只新增本设计与详细设计两份文档；不改 INDEX / ARCHITECTURE / ROADMAP / API-DOCUMENT / 代码 / 旧数据，不 commit。DDL、类名、接口路径与 SQL 文件名均为实现建议，实际以实现评审和 Lead 分配为准；实现须待评审通过和 Lead 开工确认。**不付费采购数据**；未获授权前行业数据只能是人工种子并显式标「非官方」。
> **复核修订（v1.1，2026-12-27）：** Lead 独立评审 v1.0 REQUEST_CHANGES 的 4 项阻断已处理：① DatasetVersion 复用统一为「零写入」（只新 attempt/run 头），条件补 `checksum_version`/`date_from`/`date_to`/`engine_version`，不再 upsert 旧质量/血缘；② 行业树改为全图 SCC + roots 可达性遍历，所有不可达节点（孤儿带后代/无根纯环/环下游）入 orphans、每个环分量报 `INDUSTRY_TREE_CYCLE`；③ industry-import CLI/JSON 同名字段冲突退出 1（不静默覆盖），`sourceName` 对所有 authority 必填（含 PUBLIC_POC），补 standardName/Version 规则；④ Universe 新增 `frozen_at`（=created_at，不可改），API/FE 统一用 `frozenAt`。非阻断：T 后导入 capturedAt warning、legacy parity 仅比较 OK 值+夹具、`quant_metric` 扩列动态幂等 SQL、未验照实。
> **focused 复核修订（v1.2，2026-12-27）：** warnings/orphans JSON 契约统一：`warnings` 一律为对象数组 `IndustryWarning[]`（`{code,nodeKeys?,orphanCount?,capturedAt?}`；`capturedAfterAsOf` 保留 boolean 便捷字段并与对象 warning 并存，不再 string[]）；`orphans` 改为独立扁平 `IndustryOrphanNode[]`（nodeKey/industryCode/industryName/level/parentCode/directMemberCount，无 children/subtreeMemberCount），root/children 才是 `IndustryTreeNode[]`；同步 API 示例/TS interface/FE 文案/测试；`resolveMembers` 复用森林 visited/环过滤，不可达节点 1000 `INDUSTRY_CODE_NOT_REACHABLE`；capturedAt>T 仍是对象 warning `{code:'INDUSTRY_SNAPSHOT_CAPTURED_AFTER_ASOF',capturedAt}` + capturedAt/boolean。
> **设计前只读核查（2026-12-27，仓库 + `hakira_ledger_dev`）：** 行业 1 标准 / 7 节点（申万 2021 医药生物 L1 + 6 个 L2）/ 79 成员（`as_of_date=2026-12-23`，`source=manual_seed_sw2021_v0`）；指标 9 / 指标值 1422（仅 2026-12-18、2026-12-22 各 711）/ 规则 3 / 规则运行 4。行情：`market_instrument` 6972（STOCK 5223 + ETF 1749），全部 `ACTIVE`，`list_date`/`delist_date` 全部 NULL；`market_daily_bar` 10,968,625 行（2018-01-02～2026-12-25；STOCK 9,481,882 行），2026-12-25 有 STOCK 日线 5215 只（5223 只为当前标的表）；`market_calendar` 8797 行（至 2026-12-31；区间内 2180 个交易日）；`market_index_bar` 8 个指数（000688 为 1693 行，其余 2180 行；区间内合计 16953 行）。`quant_industry_member` 主键 `(standard_code, as_of_date, code)`；`quant_industry_node` 无版本/快照列。仓库与 dev 实际值见 §2，非验收阈值。

---

## 0. 摘要与关键决定

**PHASE3-07 把「研究输入」从手工种子 + 最新快照，升级为可查询、可冻结、可复算、可追溯的版本化数据底座；同时不破坏既有 7 节点 / 79 成员 / 3 规则的医药基线。**

```text
时点行业快照（标准 + 生效日 + 授权等级）─┐
                                        ├─→ UniverseSnapshot（冻结代码表）─→ FactorBatch（quant_factor_value + 覆盖/缺失/异常）
DatasetVersion（行情/日历/指数 + 校验和）─┘                  │
                                                            ├─→ 基准：8 个指数 + 行业等权（按 T 时点成分）
                                                            └─→ 供 PHASE3-08 因子验证 / 回测 / 实验引用
```

| # | 决定 | 说明 |
|---|---|---|
| D1 | **时点行业 = 不可变快照（生效日 + 标准 + 来源/授权 + 内容校验和），按 `as_of_date ≤ T` 解析最近生效快照** | 新表 `quant_industry_snapshot / _node / _member` 保存完整快照；`as_of_date` 是生效基准日。查询 T 时点成员：显式 `snapshotId` 优先；否则取 `as_of_date ≤ T`、按 `as_of_date DESC → authority 等级 → created_at DESC → snapshot_id DESC` 唯一选一个；无快照返回明确原因，**不回落到更晚快照**。旧 `quant_industry_standard/node/member` 与本轮旧接口原样保留（只读兼容），新快照由它们回填 2026-12-23 人工种子；**不删除/不改写 7 节点、79 成员、3 规则、9 指标**。 |
| D2 | **授权分级：`LICENSED_OFFICIAL` / `PUBLIC_POC` / `MANUAL_SEED`；只有 `LICENSED_OFFICIAL` 可 `isOfficial=true`** | 未获授权前，行业快照只能导入 `MANUAL_SEED`，来源/授权/许可说明字段必填，API 返回 `isOfficial=false` 并让 FE-7 显著标「非官方」。`LICENSED_OFFICIAL` 必须有 `licenseRef`（授权编号/批准记录），不能由请求参数自称官方。公开 POC（AkShare/乐咕乐股/官网公开页）只用于核对或经用户另行确认的 POC 快照，始终非官方，不编造历史成分、不把当前成分回溯历史。 |
| D3 | **多根递归行业树：新树接口一次返回全部标准与全部根；`QuantCatalog.vue` 按 `parentCode` 递归组树，不再 `find` 第一个无父节点** | 契约字段 `nodeKey`、`roots[]`/`children[]`（`IndustryTreeNode[]`，含 `subtreeMemberCount`）最深递归、`orphans[]`（独立扁平 `IndustryOrphanNode[]`：nodeKey/industryCode/industryName/level/parentCode/directMemberCount，无 children/subtreeMemberCount）不静默丢弃、`warnings[]` 为对象数组 `IndustryWarning[]`（非 string[]：`{code,nodeKeys?,orphanCount?,capturedAt?}`）；`nodeKey` 用 `snapshotId + ':' + industryCode` 避免跨标准/跨版本冲突；`capturedAfterAsOf` boolean 便捷字段与对象 warning 并存。旧 `/quant/industries`、`/quant/industry/members` 保持原响应形状（继续读旧表）以兼容既有调用；FE-7 新页面改用 `/quant/research/**`。 |
| D4 | **DatasetVersion = 复合、不可变的研究数据集版本清单（不是 `data_snapshot`）** | `quant_dataset_version` + `quant_dataset_component` + `quant_dataset_coverage_daily`；`dataset_code=MARKET_DAILY_STOCK`、`scope=CN_A_SHARE_STOCK`；组件 `MARKET_DAILY_BAR` / `MARKET_CALENDAR` / `MARKET_INDEX_BAR`。`as_of_date` 为数据截止交易日，`date_to=as_of_date`；用 Spark 一次性作业构建并写 `quant_pipeline_run*` 账本；同输入同校验和复用，数据修订生成新 `version_no` 并记 `supersedes`，`FAILED` 不可被下游消费。**不是物理副本**：`market_daily_bar` 无行级 `visible_at`，旧版本在源表被修订后不能时间旅行，只能 checksum 校验发现差异并重建新版本（仍写进未验/风险）。 |
| D5 | **复用 B0/B3 的快照语义、质量与血缘，不重造平台** | 质量写入既有 `data_quality_result`（`scope=BATCH`、`dataset=datasetVersionId`、`target_date=as_of_date`、`run_id=逻辑 run`、`as_of=asOfTime`），沿用 HIGH 失败→FAILED 门与逻辑 run upsert 语义（仅新建 dataset 版本写入；dataset 复用零写入）；血缘写既有 `data_lineage`（新增对象类型与 `DEPENDS_ON` relation）；账本复用 `quant_pipeline_run / quant_pipeline_run_attempt`；**不改** B0/B3 的 `STREAM_EVENT_DAILY`、`MARKET_QUOTE_DAILY` 及其 API/作业；`MARKET_QUOTE_DAILY` 仍不是研究数据集版本（PHASE3-05 边界不变）。 |
| D6 | **UniverseSnapshot = 按 T 冻结的显式代码表（可审计的 as-of 股票池）** | `universe_kind` 只支持 `ALL_A_SHARE` 与 `INDUSTRY`；`as_of_date` 必须等于 `dataset_version.as_of_date`（避免用更晚截止的数据做更早日期的池）；行业池来自 T 有生效的行业快照。过滤：`requireBarOnT`（默认 true）、`excludeTradeStatuses`、`markets`、`boards`、`minAvgAmount20`，规范化后计算、记录每种排除原因计数；**不支持** `minListDays` / ST 历史等（现有 `list_date`/`delist_date` 全 NULL、状态无历史），请求出现即 `UNSUPPORTED_FILTER`，不默默忽略。`universe_snapshot_id = US-<asOfCompact>-<checksum 前12位>`，同校验和复用；`limitations_json` 明示幸存者偏差与无历史状态。 |
| D7 | **因子目录沿用并扩展 `quant_metric`；定义也有不可变版本 `quant_metric_version`** | `quant_metric` 增 `data_source`、`dependencies_json`、`min_history_bars`、`definition_hash`；每次定义变更追加 `quant_metric_version(metric_code, version)` 行（旧行不改）；现有 9 个 v1 指标回填 v1 版与 hash。公式/口径不变（复用现 `QuantMetricService.calc` 的同一套实现为共享引擎），目录展示公式、窗口、方向、依赖、版本、状态、hash。本阶段不新增指标写接口；实现/运维改定义必须新增 version 行，否则因子批失败 `METRIC_VERSION_NOT_FOUND`。 |
| D8 | **FactorBatch 按「因子 × tradeDate × UniverseSnapshot × DatasetVersion × 引擎」一批；值表是完整网格，缺失/异常显式** | 新表 `quant_factor_batch`（状态、覆盖计数、`input_checksum`、`definition_hash`）与 `quant_factor_value`（每个 universe 代码恰一行：`OK` / `MISSING` / `INVALID`，值为 NULL 不写 0，带 `reasonCode` 与 `anomalyFlags`）。异常只做稳健 z 标记（`abs(0.6745×(x−median)/MAD) > 8` 且 MAD>0、n≥5），不改值、不缩尾。同 `input_checksum` 且成功批存在→复用；旧批/旧值不可变。**旧 `quant_metric_value`、旧 `/quant/metrics/compute` 与 `/quant/metrics/values` 行为不改**。v1 用 Java 共享引擎；单次批 universe 上限默认 1000（可配置，超过报 `FACTOR_BATCH_TOO_LARGE`），全市场规模化批与因子验证在 PHASE3-08。 |
| D9 | **基准与行业等权是可复算的只读序列，不新落副本表；必须带数据集版本与 T 时点口径** | `quant_benchmark` 目录种子：8 个指数基准（`IDX-000300` 等，`INDEX_CLOSE_V1`；来源为现有公开 POC 行情，标 `isPoc=true`）+ 行业等权方法模板（`INDUSTRY_EW_DAILY_V1`）。指数序列 `dailyReturn = close_t / close_prev − 1`（前值取数据集范围内该指数前一个有值交易日）；行业等权序列：每日用当日生效行业快照（`as_of_date ≤ t`）的子树叶集，合格成员 `close>0`、`pre_close>0`、`trade_status≠SUSPENDED` 且当日有 bar，`dailyReturn = mean(close_t/pre_close_t − 1)`；返回合格数/子树成员数/覆盖比/所用 snapshotId。无生效快照或无可算成员的日子返回 `null + reasonCode`，不编造 0。**不是可交易指数**：不含分红、费用、调仓成本。 |
| D10 | **写入边界：重活由 ops 触发 Spark，轻量冻结由 QUANT_MANAGE HTTP API 完成；无内建调度器** | `scripts/research-ops.sh dataset-build`（拟）以 `spark-job` profile 运行 one-shot `ResearchDatasetBuildJob`，命名锁 `hakira:research:dataset:<asOf>`、attempt、孤儿收口、退出码 0/1/2/3，风格同 B3；`industry-import` 读本地 JSON 文件校验后事务导入（不自动爬取）。HTTP 写仅：`POST /quant/research/universe-snapshots`、`POST /quant/research/factor-batches`。**不新增容器、Kafka 主题、Flink 作业或新权限码**；PHASE3-07 不做定时调度，PHASE3-10 A3 再调用相同命令/接口。 |
| D11 | **权限沿用 QUANT_VIEW / QUANT_MANAGE；写操作要操作人并留审计** | `/quant/research/**` 读要求 `QUANT_VIEW`；两个 HTTP 写要求 `QUANT_MANAGE` + 非空 `X-User-Name`。写操作同事务写 `audit_log`（`detail` ≤500 字，只放关键 ID/计数/校验和）。ops 导入/构建以 `--triggered-by` / `$USER` 记 `created_by`/`triggered_by`。不新增 RBAC 行；不写交易/账务/告警/旧审计域。 |
| D12 | **基线不破坏 + 多根 E2E：旧 2026-12-23 种子快照不动，另建议新增「非官方人工种子多根参考快照」** | 新快照 `SW2021 @ 2026-12-26`（`MANUAL_SEED`，非官方）：完整保留医药子树 7 节点 / 79 成员（成员归属不变），新增银行分支（L1 `SW21-BANK` → L2 `SW21-BANK-BIG` → L3 `SW21-BANK-BIG-III`，另一 L2 `SW21-BANK-JOINT`，共 4 个节点 + 9 只成员），合计 **11 节点 / 2 根 / 88 成员 / 最大深度 3**。旧快照、旧表、3 条规则、9 个指标、1422 条指标值全部不动。FE-7 E2E 从「7 个 `.el-tree-node`」更新为「全部根可见（2 根）+ 递归 3 层 + 医药子树 7/79 + 3 规则/9 指标/运行看板 79/10/5 不变」；**不得通过删除新增根来通过测试**。若 Lead 不认可参考种子，则改 E2E 前临时导入并清理（见 §13 待确认）。 |
| D13 | **范围硬边界** | 不做官方数据采购/付费源；不做基本面因子；不做 IC/RankIC/分层/衰减/相关性、BacktestRun、Experiment、评估报告（3-08/09）；不做全市场大规模因子批排程（3-08）；不做官方行业历史成分的编造或把当前成分回溯历史；不改 A1 执行口径、A2 决策绑定、B0–B3 已验收表/语义；不自动确认/下单/改账。 |
| D14 | **三周高风险拆分：授权无关的底座先做，官方授权是数据交付门** | 可立即做（Track A）：迁移/快照+回填、多根树 API 与 FE 改造、DatasetVersion 构建、UniverseSnapshot、因子目录版本+FactorBatch、基准序列、AC-01~20。依赖授权的（Track B）：官方申万 2021 全行业/成分导入与正式「官方」结论。若 W11 前拿不到授权，交付 `MANUAL_SEED` 非官方人工种子，官方导入列未验并顺延 W17–W20 数据核对缓冲；**不以人工种子冒充官方**。 |

**第一版用户最少要看到：** 有生效日的行业树（全部根、全部层级、成员数、授权标签）；给定 T 可查 T 时点成员与所用快照；数据集版本的 asOf/范围/组件/校验和/质量/覆盖/血缘；冻结的 universe（代码、过滤条件、排除原因、数量）；因子目录（公式/方向/窗口/版本/hash）、计算批与覆盖/缺失/异常/复用状态；8 个指数基准与行业等权序列；非官方数据始终带显著标记。

---

## 一、目标、可验证结果与非目标

### 1.1 目标（可验证）

| 目标（阶段计划步骤 ①～⑦） | 可验证结果 |
|---|---|
| ① 官方申万 2021 全行业层级与成分（来源/授权/版本；`as_of_date` 时点快照） | 新快照表可存任意数量根/层级；每条快照带 `standard_code/version`、`as_of_date`、`authority`、`source_name/source_url`、`license_ref/note`、`captured_at`、`checksum`；给定 T 与行业可解析 T 时点成员且不回落未来；授权未到前全部显式非官方。 |
| ② universe snapshot 与过滤 | `POST /quant/research/universe-snapshots` 冻结出显式 item 列表、规范化 filters、base/excluded/code count 与逐原因排除汇总、checksum；同输入复用、不同输入新 id；可用 GET 查详情与全量 item（真实 offset 分页）；过滤确定且与 SQL 手算一致。 |
| ③ DatasetVersion / 覆盖 / 质量记录 | Spark 构建产生 `PUBLISHED/FAILED` 版本、组件行数与 checksum、逐交易日覆盖、`data_quality_result` 规则、`data_lineage` 边、账本 attempt；重跑同内容复用、修订生成新版本、FAILED 被下游拒绝。 |
| ④ 因子目录与 FactorBatch（沿用/扩 quant_metric） | `quant_metric` 扩展并回填 9 个 v1 定义版本；目录与版本历史可查；对冻结 universe 按 T 计算 9 个因子产生每代码一行 `quant_factor_value` 与逐因子批次；批记录 `metricVersion/definitionHash/inputChecksum/engineVersion`。 |
| ⑤ 因子值覆盖、缺失/异常 | 批详情给 `universeSize/valueCount/missingCount/invalidCount/anomalyCount/coverageRatio/missingReasons`；`valueStatus` 与 `reasonCode` 可解释；覆盖查询可用 `status`/`code` 过滤；异常只标记原值不变。 |
| ⑥ 多根递归行业树与 E2E（修复 QuantCatalog 单根假设） | 新 tree 接口返回全部标准/根/递归子节点/孤儿；`QuantCatalog.vue` 不再只取第一个根；E2E 显示 2 根 + 3 层 + 医药 7/79 子树 + 3 规则不变。 |
| ⑦ 基准/行业等权数据 | 基准目录含 8 指数 + 行业等权方法；按 datasetVersion 的指数序列与行业等权序列可直接查、可手算对拍；每日用当日生效行业快照并返回覆盖/缺失原因。 |

### 1.2 非目标（PHASE3-07 明确不做）

- 不做因子验证（IC/RankIC、分层收益、衰减、相关性）、策略/回测（BacktestRun）、实验预登记（Experiment）、评估报告（3-08/09）；不做全市场因子/回测的 Spark 批排程（3-08 的 B3-scale）。
- 不做基本面因子（估值/质量/成长）与付费/商业数据接入；不做新闻情绪、公告事件回填、公告进入研究的自动链接。
- 不实现官方数据自动下载/爬虫；不在未确认条款前批量抓取或再分发第三方数据；不把 POC 当正式授权。
- 不提供官方行业历史成分的「重建」：来源没有的历史时点不补造、不用当前成分反推过去；官方若只提供当前文件也只形成该日/该批次起算的快照。
- 不更改既有 `quant_metric_value`、`/quant/metrics/compute`、`/quant/metrics/values`、规则运行与决策读取逻辑；不删除/改写旧人工种子表；不改变 3 条规则/9 个指标/既有 E2E 业务数据的语义。
- 不做逐笔可见性（`visible_at`）的日线历史回放；不引入 ClickHouse/Parquet/新存储；不改 B0/B3 的 `data_snapshot`、质量规则、缺口。
- 不做调度器/常驻 worker/新容器；不自动确认、不下单、不自动改账；不新增权限码。
- 不在 PHASE3-07 承诺全市场 5000 只 × 9 因子的在线批量性能；不承诺官方行业授权一定能拿到。

### 1.3 与相邻阶段/既有资产的边界

| 相邻 | PHASE3-07 做 | 留给对方/明确不做 |
|---|---|---|
| PHASE3-02 B0 | 复用 `quant_pipeline_run*`、`data_quality_result`、`data_lineage` 的语义与写入口径；新增 dataset 质量规则与对象类型；只读引用 B0 事件快照不受影响 | 不改 B0 表结构/作业/`STREAM_DAILY_CLOSE`/API 行为；不把 DatasetVersion 塞进 `data_snapshot` |
| PHASE3-05 B3-lite | 复用快照/质量/门禁/attempt 模式与账本；新增研究数据集版本与基准；`dataset-build` 采用同一 `spark-job` profile、命名锁、退出码风格 | 不修改 B3 的 `MARKET_QUOTE_DAILY` 快照、7 条质量规则、三 stage、`b3-ops.sh`；`MARKET_QUOTE_DAILY` 不是研究数据集 |
| PHASE3-06 A2 | 无强制改动；3-08 策略/回测可引用 DatasetVersion/UniverseSnapshot/FactorBatch ID；A2 `quant_decision_snapshot` 的已有结构不动 | 不改决策状态机、memo、Decision 360、订单绑定；不在 A2 快照里重算因子/行业 |
| PHASE3-08 / 09 | 提供 `datasetVersionId / universeSnapshotId / factorBatchId / metricVersion` 的稳定引用与只读 API；基准方法版本化；覆盖/质量可查 | 不做因子验证、回测、实验、评估、全市场规模化批、Spark 全市场因子执行；不出「策略有效」结论 |
| PHASE3-10 A3 | 给出 `research-ops.sh dataset-build` 命令、幂等/账本/退出码和读接口，A3 可调用；给出建议日序（采集后再 build） | 不在 3-07 内建定时调度、自动确认、自动执行或全链复现；A3 自行负责外层编排与重试策略 |
| FE-7（Kimi） | 给出 `/quant/research/**` 读 API 与 `POST universe/factor-batches` 契约、多根树/来源标签/级联选择/E2E 改造要求 | 本阶段只写设计不改 `frontend/`；类型生成（typegen）与页面实现归 Kimi 后续；不新增第二条前端入口 |
| FE-6 | 只读研究接口可被 FE-6 的“数据异常”卡片链接（如数据集构建失败/非官方提示）；无需改 FE-6 | 不改实时告警/行情/公告状态机、证据链接合同及其 API |

---

## 二、现状盘点（2026-12-27 只读）与缺口

### 2.1 既有资产与硬事实

| 资产 | 现状（仓库 + `hakira_ledger_dev`；仅作设计依据，不是验收阈值） | 对本阶段的意义 |
|---|---|---|
| `quant_industry_standard/node/member` | 1 个标准 `SW2021`（`version=2021`，`source=public SW2021 names; seed manual 2026-12-23`）；7 个节点（`SW21-MED` 及 6 个 L2）无版本/无快照 id；79 个成员全部 `as_of_date=2026-12-23`、`source=manual_seed_sw2021_v0`；PK `(standard_code, as_of_date, code)`；无 (standard, as_of) 快照头/节点快照/授权/来源凭证字段 | 数据量小且为非官方；需要新快照结构承载多根/多层/历史/授权，但旧表与 79 成员不能动 |
| `QuantMetricService.industries()/members()` + `QuantIndustryMapper` | `listNodes(STANDARD)` 固定 `SW2021`；`industries()` 用 `industryCode` 前缀匹配统计成员数（`QuantMetricService.java:44-57`）；`members()` 用同前缀匹配并取 **全标准全局最新 `MAX(as_of_date)`**（`QuantMetricService.java:59-69`、`QuantIndustryMapper.java:17-22`）；`compute()` 用同一 members + `date.minusDays(250)` 日线，公式 `calc()` 私有且只产出满足窗口的指标（`QuantMetricService.java:83-170`） | 前缀计数/全局最新/单标准不能扩展到官方全行业或多根；新服务要按显式 parent/快照/T 解析，且复用 `calc` 公式口径而不是重写 |
| `QuantCatalog.vue` + `frontend/src/api/quant.ts` | 树 `treeData` 仅 `industries.find(item => !item.parentCode)` 取第一个根，并只挂一层 `children`（`QuantCatalog.vue:22-26`）；默认写死 `tradeDate='2026-12-22'`、`selectedIndustry='SW21-MED'`（`:11-12`）；`getQuantIndustries` 只映射 `/quant/industries` 且丢弃 API 无字段（`quant.ts:175-181`） | 多根/多层/多标准 UI 的直接 bug 来源；新契约必须用 `nodeKey` 递归，保留 7/79 回归 |
| `quant_metric / quant_metric_value` | 9 个指标（趋势/动量/风险/流动性/超买超卖）、方向/公式/窗口/版本 `v1`；`quant_metric_value` PK `(trade_date, code, metric_code)`，共 1422 行（仅 12-18、12-22 各 711）；无定义历史版本表、无数据来源/依赖/最小历史/批次字段 | 需要定义版本与批次隔离；旧值表不能被新批覆盖；9 个公式是基线 |
| `quant_rule / quant_rule_item / quant_rule_run` | 3 条规则（`QR-MED-TRIGGER-V1`、`QR-MED-SCORE-V1` 等）、4 次运行、316 条结果；规则 `industry_code='SW21-MED'`，更新会 version+1 并替换 items | 新行业树必须保留 `SW21-MED` 代码与层级；不改规则语义/E2E 运行看板 |
| `market_instrument` | 6972 行 = STOCK 5223 + ETF 1749；全部 `status='ACTIVE'`；`list_date` 0 行非空、`delist_date` 0 行非空；`board` 有主板 3194/创业板 1411/科创板 618/ETF 1749；`market` 仅 SSE 3286 / SZSE 3686（含 ETF） | **无法做上市天数/退市/ST 历史过滤**；全市场 universe 只能基于当前标的表 + 观测数据，必须显式写幸存者偏差限制；不能编造 `list_date` |
| `market_daily_bar` | 10,968,625 行（2018-01-02～2026-12-25）；STOCK 9,481,882 行；2026-12-25 STOCK 有 bar 5215 只（8 只无 bar）；区间内 2180 个交易日；无 `visible_at`；`trade_status` 仅 NORMAL/LIMIT_UP/LIMIT_DOWN（2026-12-25 无 SUSPENDED 样本）；`pre_close` 有 24,016 行 NULL；OHLC 明显非法 0 行；本设计时点无「有日历无任何 STOCK bar」的交易日 | 日线是可变事实表，DatasetVersion 只能做清单+校验和不做物理副本；质量规则可对现数据 PASS；等权用 `pre_close` 时需允许 NULL→不合格；全市场默认池需衡量 5215 vs 5223 |
| `market_calendar` | 8797 行（1990-12-19～2026-12-31），区间 2018-01-02～2026-12-25 有 2180 个交易日；覆盖到 2026-12-31 | 以 `market_calendar` 判定交易日与区间；跨年/过期需重新采集（风险） |
| `market_index_bar` / `market_index` | 8 个指数：000001、000016、000300、000688、000852、000905、399001、399006；各 2180 行（000688 1693 行）；区间合计 16953 行；名称/类别在 `market_index` | 可直接作为 8 个指数基准；是公开源采集（非交易所授权）→ `isPoc` |
| B0/B3 共享对象 | `quant_pipeline_run/_attempt`、`data_quality_result`、`data_snapshot`、`data_lineage` 已存在（dev 有 `STREAM_EVENT_DAILY` 4 个快照、10 条质量结果、B0 运行账本）；B3 表在 dev 未必已建（设计基于已落盘 B3 设计） | 复用账本/质量/血缘；不改 B0/B3 定义；快照语义/门禁风格照搬 |
| PHASE3-02/05 设计的硬边界 | `data_snapshot` 仅 PUBLISHED 可消费、FAILED 不复用；质量规则 HIGH 失败 → FAILED；`quant_pipeline_run` 唯一 `(pipeline_definition_id, trade_date, stage)`；质量按逻辑 run upsert 最新、attempt 明细在 `metrics_json`；`MARKET_QUOTE_DAILY` 只覆盖关注域 POC、不是全市场/不是研究数据集版本 | 新对象继承这些不变量；新 dataset 版本另立表，但质量/账本/血缘复用 |

**实现锚点（改造要避开）：** `QuantIndustryMapper.listNodes` 的 `WHERE standard_code=#{standardCode}` + `listMembers` 的全局 `MAX(as_of_date)`；`QuantMetricService.industries()`/`members()` 的字符串前缀；`QuantCatalog.vue` 的 `find` 单根与单层 children；`quant_metric_value` 以 `(trade_date, code, metric_code)` 主键覆盖写；`quant_industry_member` PK `(standard_code, as_of_date, code)` 一 code 一行业。详见详细设计 §1.4。

### 2.2 要闭合的缺口

| 缺口 | 说明（本阶段闭合） |
|---|---|
| 行业数据只有医药 79 只人工种子、无快照头/授权/版本/来源 | 新快照三表 + 来源/授权/checksum/生效日 + 按 T 解析；旧种子回填；官方授权缺位时保持非官方标识，不伪造全行业历史成分 |
| 查询只看「最新」、不计 T、且前缀判定层级 | 新 API 用 `as_of_date ≤ T` + parent 递归 + 显式快照；无快照不回落 |
| 无多根/多标准树契约，QuantCatalog 单根单层 | 新 tree API 返回全部 standards/roots/递归 children；FE 递归组件 + E2E |
| 无全市场 universe / 过滤 / 冻结 | `quant_universe_snapshot + item`、确定性过滤、排除原因、checksum、`limit/offset` 真分页 |
| 无数据集版本/覆盖/质量/血缘 | `quant_dataset_version + component + coverage_daily`，Spark 构建，`data_quality_result`/`data_lineage`/`quant_pipeline_run*` 复用 |
| 因子无目录版本、无批次、缺值/异常不可解释 | `quant_metric` 扩列 + `quant_metric_version` + `quant_factor_batch` + `quant_factor_value`；缺失/异常状态与 coverage 汇总 |
| 无基准/行业等权 | `quant_benchmark` 目录 + 指数/行业等权只读序列 API（按 datasetVersion + 当日生效行业快照），方法版本化 |
| 无 ops/health/E2E | `research-ops.sh`、只读 healthcheck 增量、更新 E2E 与 AC |

### 2.3 本阶段不承诺

- 不承诺「官方全行业成分」在未获授权时可交付：只承诺模型、导入路径、权威标签与人工种子；正式官方验收要等授权数据到货并记录 `licenseRef`。
- 不承诺历史时点全市场真 universe：`market_instrument.list_date/delist_date` 全 NULL、退市标的不在库，all-market universe 有幸存者偏差；只能给冻结清单+明确局限，不当作无偏全市场研究样本。
- 不承诺源表修订后旧 DatasetVersion 仍可重建原样输入：只做 checksum 发现、拒绝静默覆盖、要求新版本；不提供时间旅行副本。
- 不承诺全市场因子批性能/生产调度：3-08 的 Spark 批再扩展；本阶段 Java 批用于冻结小/中 universe 与验收。
- 不承诺付费数据源、实时公告/行情的影响评估、任何策略有效性结论。

---

## 三、总体架构、数据流与时间语义

### 3.1 组件与写入边界

```text
  data-collector / 既有 market_* 表（只读）         研发/运维：本地 JSON 行业文件
              │                                              │
              ▼                                              ▼
  Spark ResearchDatasetBuildJob                 scripts/research-ops.sh industry-import
   ├─ 读 market_daily_bar / calendar / index_bar     └─ 校验树/成员/权威 → 事务写快照表
   ├─ 算组件 checksum / 覆盖 / 质量/血缘
   └─ 单事务写 dataset_version/components/coverage/quality/lineage/ledger
              │                                              │
              └──────────────┬───────────────────────────────┘
                             ▼
   hakira-ledger-quant  /quant/research/**（读 QUANT_VIEW；写 QUANT_MANAGE）
   ├─ 行业解析/树/成员（按 T 或显式 snapshotId）
   ├─ 读 dataset versions / 覆盖 / 质量 / 血缘
   ├─ POST universe-snapshots → universe_snapshot + item + lineage
   ├─ POST factor-batches → factor_batch + value + coverage/异常 + lineage
   └─ 基准目录/序列（只读计算：指数 bar；行业等权 = 行业快照 + 日线）
                             │
                             ▼
          FE-7（Kimi）：数据与股票池 / 因子研究页、多根树、cascade 选择、来源标签
```

| 组件 | PHASE3-07 职责 | 不负责 |
|---|---|---|
| `hakira-ledger-spark` | 新增 one-shot `ResearchDatasetBuildJob`（建议类名 `com.hakira.ledger.spark.job.ResearchDatasetBuildJob`）：读既有表、校验与 checksum、覆盖、质量、血缘、账本/attempt；复用 `spark-job` profile/JDK17 | 不做因子计算（3-07 因子在 quant Java 引擎）、不做定时调度、不写业务事实表、不改 B0/B3 作业 |
| `hakira-ledger-quant` | 新 `/quant/research/**` 控制器：行业解析/树、dataset 读、universe 冻结、因子目录/批、基准序列；纯函数与 SQL；`QUANT_VIEW`/`QUANT_MANAGE` | 不写 `market_*` / trade / entry / 旧审计；不做 dataset 构建（重活在 Spark）；不自动下单/改账 |
| `scripts/research-ops.sh` + `scripts/research_ops.py`（拟） | `dataset-build` 调 Spark；`industry-import` 读 JSON 并校验、事务写快照/审计；`status` 只读。沿用 `MYSQL_CONTAINER/MYSQL_USER/MYSQL_PASS/HAKIRA_DB_NAME/SPARK_JOB_SERVICE` 环境变量与 `triggered-by` | 不常驻、不爬取网络、不改 `bigdata-ops.sh` / `b3-ops.sh` / `market-ops.sh`；不直接写因子/universe（由 quant API 负责） |
| `file/phase44_research_data_foundation.sql`（拟） | 幂等新表 12 张 + `quant_metric` 扩列/回填 9 个 v1 定义版本（`quant_metric_version`）；种子：回填 2026-12-23 人工种子快照、多根参考快照、基准目录、指标版本 | 不改旧表行/旧索引/旧种子；不 DROP 历史；迁移编号由 Lead 分配并登记 `scripts/db-init.sh`、`docs/conventions/目录约定.md`（Lead） |
| `scripts/docker-healthcheck.py` | 增量只读检查：研究表存在/最新构建状态/非官方提示/RUNNING 陈旧；无数据仅 WARN、不阻断旧检查 | 不重试、不修数、不写库、不改变 17 容器断言 |
| `frontend/`（Kimi） | 改 `QuantCatalog.vue` 多根递归；新增数据/股票池、因子研究页；API 适配；E2E 更新 | 本阶段不改前端代码；不在前端重算统计、不虚构 API/分页/官方标签 |

**写边界（硬约束）：**

- 只写本阶段新表、`quant_metric_version`、`quant_universe_snapshot(_item)`、`quant_factor_batch/value`、以及既有共享对象：`quant_pipeline_run(_attempt)`（仅 DATASET_BUILD 逻辑 run/新 attempt）、`data_quality_result`（`dataset=datasetVersionId`）、`data_lineage`（新 target/source 类型）、`audit_log`（HTTP 写镜像）。
- 永远只读：`market_instrument`、`market_daily_bar`、`market_calendar`、`market_index_bar`、`market_index`、`quant_industry_standard/node/member`（旧种子）、`quant_metric`（除迁移扩列/回填外运行期只读）、`quant_metric_value`、`quant_rule*`、`quant_decision*`、`trade_*`、`journal_entry*`、`audit_finding`、`risk_alert`、B0/B1/B2/B3 表（`data_snapshot`、`stream_*`、`market_quote_snapshot` 等）。
- 禁止：`INSERT/UPDATE/DELETE` 任何交易/账务/旧审计/旧告警/旧事件/旧快照；不改 `data_snapshot` 的 B0/B3 行；不写 Kafka；不调用业务写 HTTP API；不执行任何交易/下单/确认。
- 新 dataset 版本的质量只按 B0/B3 既有语义 upsert 逻辑 run 最新；dataset 复用（同内容同口径）零写入，不 upsert 质量/血缘/覆盖；`quant_pipeline_run` 头与当前 attempt 按状态机合法流转；旧 attempt 除 `RUNNING→FAILED ORPHANED_ATTEMPT` 外不改。

### 3.2 时间语义（强制区分）

| 名称 | 定义 | 用于 | 不能用于 |
|---|---|---|---|
| `tradeDate` / `asOfDate`（T） | 信号日/数据截止交易日（Asia/Shanghai，`yyyy-MM-dd`，必须为 `market_calendar.is_open=1` 的交易日；PHASE3-07 中 dataset / universe / factor batch 同一 T） | dataset `as_of_date`、universe `as_of_date`、factor `trade_date`；行业成员解析 `as_of_date ≤ T` | 不是构建时刻，不是可见时刻 |
| 行业 `as_of_date` | 行业快照的生效基准日（当天起生效，直到下一个快照） | 解析 `as_of_date ≤ T` 的最近快照；显式 snapshotId 可以看任意快照，但创建 universe/因子必须 `snapshot.as_of_date ≤ T` | 不是「该日采集」的证明；也不是必须恰好等于 T |
| `capturedAt` | 行业快照导入/采集时刻（Asia/Shanghai，ms） | 来源/授权证据、审计 | 不用于 as-of 过滤（生效日才是） |
| `asOfTime` | DatasetVersion 构建完成时冻结的时刻（ms，Asia/Shanghai） | `data_quality_result.as_of`、attempt `data_cutoff`、审计 | 不是 T；不用于市场行情可见性（日线无 `visible_at`） |
| `visibleAt` | B0/B2/B3 事件/报价的首次可见时刻 | 只用于 B0/B3 自身 as-of 切片 | 日线/行业快照/因子值没有该语义，不假装有 |
| `now` | 构建/校验时读取的系统时刻（Asia/Shanghai） | `RESEARCH_AS_OF_VALID` 的未来日校验、capturedAt、createdAt | 不能作为历史时点研究输入的过滤条件 |

- 所有 DB 时间列 `datetime(3)` 存 Asia/Shanghai 本地时间（与本项目其他阶段一致）；API 输出 ISO-8601 带 `+08:00`。
- **防未来（硬规则）**：行业成员只用 `as_of_date ≤ T` 的快照；行业等权对每个 t 都用 `as_of_date ≤ t` 的快照；universe/factor 的 T 必须等于 dataset 的 `as_of_date`；因子的输入 bars 只到 T；`capturedAt` 只是来源/审计时间，不参与语义解析（v1 解析只看 `as_of_date ≤ T`，见详细设计 §3.2）；不得用更晚生效的快照或更晚数据改旧 T 的结果。

### 3.3 对象关系与主链

```text
quant_industry_snapshot (snapshot_id, standard, as_of_date, authority, checksum)
      │ 1..n node / member
      ▼
quant_universe_snapshot (universe_snapshot_id, as_of_date, dataset_version_id,
                         industry_snapshot_id?, industry_code?, filters_json, checksum)
      │ 1..n item(code,name,market,board,industry_code?)
      ▼
quant_factor_batch (batch_id, metric_code+version+definition_hash, trade_date,
                    dataset_version_id, universe_snapshot_id, engine_version, input_checksum, status)
      │ 1..n quant_factor_value(batch_id, code, value, value_status, reason_code, anomaly_flags_json)
      ▼
quant_dataset_version (dataset_version_id, as_of_date, date_from, date_to, checksum, quality_status,
                        status, version_no, supersedes) ─ 1..n component / coverage_daily
      │ data_lineage
      └─→ PHASE3-08 StrategyVersion / BacktestRun / Experiment（后续引用这些 ID；本阶段不建表）
```

- 主链引用均用显式 ID（`datasetVersionId` / `universeSnapshotId` / `industrySnapshotId` / `batchId` / `metricCode@version`），不允许靠名称/字符串拼。
- 不可变：行业快照、DatasetVersion 的 PUBLISHED 行、UniverseSnapshot、FactorBatch（终态）与 FactorValue、旧 `quant_metric_value` 产物均不改；修订/重算产生新版本或新批。

---

## 四、时点行业与数据源/授权

### 4.1 数据源与合规/授权（不付费）

| 来源 | 形态 | 授权/使用边界 | 本阶段允许的用途 |
|---|---|---|---|
| **申万宏源研究 下载中心（2021 新版行业分类）** — `https://www.swsresearch.com/institute_sw/allIndex/downloadCenter/industryType` | 官网「下载中心 / 2021 新版分类 / 全部行业分类下载」的行业分类文件（公开页面）；历史成分是否随包提供、覆盖到何日须向来源确认，不能凭页面推断 | **未签授权/未确认条款前不得当作官方授权数据**；许可条款与再分发限制须用户/法务确认；仅在取得可核验的 `licenseRef` 后以 `LICENSED_OFFICIAL` 导入；下载文件记录 `sourceUrl/sourceFileHash/capturedAt`；不自动爬取、不再分发 | 正式官方数据到货后的 `LICENSED_OFFICIAL` 快照（Track B；待授权）；在授权前只允许人工核对，不进入正式结论 |
| **公开 POC（AkShare / 乐咕乐股 / 官网公开页）** — 例如 `index_first_info_sw` / `index_second_info_sw` / `index_third_info_sw` / `index_third_cons_sw`（乐咕乐股）与 `index_component_sw`（申万宏源研究指数成分）；数据文档见 AkShare 文档 | 公开页面抓取、通常只给**当前**层级/成分，无历史 as-of；接口限流/变动风险；条款未确认 | 始终 `PUBLIC_POC`（`isOfficial=false, isPoc=true`），不能当官方；不用它「重建历史」；默认本阶段行业快照**只用人工种子**（任务约束）；POC 仅用于人工核对或经用户明确同意后作为显式非官方 POC 快照；不付费、不加商业源 | 可选的人工核对；不建议作为正式行业快照输入 |
| **人工种子（既有 + 扩展）** | 现有 `quant_industry_standard/node/member`（2026-12-23 医药 7 节点/79 成员，`source=manual_seed_sw2021_v0`）；本阶段可加显式标注的多根参考种子（D12） | 始终 `MANUAL_SEED`，非官方；不得用于宣称官方全市场/正式结论；显著标识来源与 `licenseNote` | **未获授权前的唯一行业快照来源**；用于 E2E、开发、演示；回填为 `IND-SW2021-20261223-...` 快照 |
| 指数/日线/日历（已有 `market_*`） | `data-collector` 采集的新浪/腾讯/东财/AkShare 公网日线、指数（现 8 个）、日历；既有 `market_dataset/market_quality_report` 为采集域 | 公开源 POC，无交易所正式授权；只作内部研究 POC；页面/报告须保留来源与 POC 性质；不付费 | DatasetVersion 的 `MARKET_DAILY_BAR/CALENDAR/INDEX_BAR` 组件；基准中的指数序列标 `isPoc=true` |

**授权落库字段（industry snapshot）：** `authority`、`is_official`、`is_poc`、`source_name`、`source_url`、`source_file_hash`、`license_ref`、`license_note`、`captured_at`、`standard_code/version`、`as_of_date`。`LICENSED_OFFICIAL` 无 `license_ref` 时导入直接拒绝；`MANUAL_SEED`/`PUBLIC_POC` 永远不能 `isOfficial=true`。官方数据的正式「官方」表述只允许在 `authority=LICENSED_OFFICIAL && isOfficial=true` 的对象上出现。

### 4.2 行业快照模型（概要；DDL 见详细设计 §2.2）

- `quant_industry_snapshot`：`snapshot_id`（PK）、`standard_code`、`standard_name`、`standard_version`、`as_of_date`（生效基准日）、`authority`、`is_official`、`is_poc`、`source_name`、`source_url`、`source_file_hash`、`license_ref`、`license_note`、`captured_at`、`node_count/root_count/member_count/max_depth`、`checksum/checksum_version`、`status`、`note`、`created_by/created_at`。
- `quant_industry_snapshot_node`：`(snapshot_id, industry_code)` PK，`industry_name`、`level`、`parent_code`（根为 NULL）；无跨快照引用，父子都在同一快照内。
- `quant_industry_snapshot_member`：`(snapshot_id, code)` PK，`industry_code`；一个代码在同一快照中恰属一个行业（直接归属；通常为叶节点，亦允许内部节点）。`name` 不在快照中，读取时 join 当前 `market_instrument`（名称非历史语义）。
- `quant_industry_snapshot` 的 `checksum` 只覆盖内容（standardCode/version/asOfDate/authority + 排序 nodes + 排序 members），不含 sourceName/capturedAt 等元数据；`IND_SNAPSHOT_V1` 细节见详细设计 §3.5。
- 约束：同一 `(standard_code, as_of_date, authority, checksum)` 重复导入→复用同一 snapshot；不更新旧快照；变更 = 新快照（可同日不同 authority 或多个手工版本，由解析顺序/显式 snapshotId 决定）。旧 `quant_industry_*` 不改。

### 4.3 时点解析与成员语义（核心契约）

1. **输入**：`standardCode`（默认 `SW2021` 仅兼容方便；新 FE 显示全部标准时显式传）、`asOf=T`（可选）、`snapshotId`（可选）。
2. **显式 `snapshotId`**：直接使用该快照（不存在 → 1000 `INDUSTRY_SNAPSHOT_NOT_FOUND`）；返回 `resolution='EXPLICIT'` 与 `requestedAsOf`。创建 universe/因子时必须额外满足 `snapshot.as_of_date ≤ T`，否则 1000 `INDUSTRY_SNAPSHOT_FUTURE`。
3. **按 T 解析**：在该标准 `status='PUBLISHED'` 的快照中选 `as_of_date ≤ T` 的最近日期；同日期按 authority 等级（`LICENSED_OFFICIAL` > `PUBLIC_POC` > `MANUAL_SEED`）→ `created_at DESC` → `snapshot_id DESC` 唯一确定。返回 `resolution='EFFECTIVE_ASOF'`、`snapshotId`、`snapshotAsOfDate`、`requestedAsOf`；`exactAsOfMatch = (snapshotAsOfDate == T)`。
4. **无 `asOf`、无 snapshotId**（树/最新浏览）：每个标准取最新 PUBLISHED 快照（最大 `as_of_date`，同日期按上述顺序），返回 `resolution='LATEST'`、`requestedAsOf=null`。
5. **无有效快照**：读接口返回 **200 空态**（`snapshotId=null`、`resolution='NO_SNAPSHOT'`、`reasonCode='INDUSTRY_SNAPSHOT_NOT_AVAILABLE'`、`members=[]`/`roots=[]`），**不回落到更晚快照或另一个标准**；创建 universe/因子时返回 1000 同 reasonCode。`asOf` 小于最早快照日、或标准无任何快照即属此列。
6. **行业子树**：对指定 `industryCode`，用快照内 `parent_code` 递归找全部后代（含自身）；成员 = 这些节点的 member 行去重；不使用 `industry_code` 字符串前缀（旧数据恰好能用前缀不代表官方 code 能）。`includeDescendants=false` 时只取该节点直接成员。
7. **成员计数**：API 返回 `directMemberCount`（直接挂在本节点的成员数）与 `subtreeMemberCount`（自身 + 后代）；不把未归属/其他行业成员算进去。`resolveMembers` 复用同一森林的 visited/环分量：合法节点子树只走 visited children（不进入环/孤儿分支）；节点存在但不可达（孤儿/环/环下游）→ 1000 `INDUSTRY_CODE_NOT_REACHABLE`。
8. **T 后导入 warning（v1.2 统一对象）**：请求带 `asOf=T` 且解析到的快照 `DATE(captured_at) > T` 时，响应 `capturedAfterAsOf=true`（boolean）、`warnings` 追加对象 `{code:'INDUSTRY_SNAPSHOT_CAPTURED_AFTER_ASOF', capturedAt:'<ISO+08:00>'}`（warnings 一律 `IndustryWarning[]`，**不是 string[]**），不拒绝；`members`/`tree` 都返回；`asOf` 为空的最新浏览不报。创建 universe 用这种快照时把字符串该码写入 `limitations_json`（limitations 仍 string[]）。旧 12-23 种子 capturedAt=旧 member 实际生成时刻（2026-12-23）不触发；参考快照 12-26 在迁移日导入会触发（供 AC）。

### 4.4 导入校验、权威与版本

- **输入 JSON**（详细设计 §3.4）：`standardCode/standardName/standardVersion/asOfDate/nodes[]/members[]`；nodes 至少 1 个根；所有 `parentCode` 必须在同快照内存在（否则整批拒绝，不落树）；无环；无重复 `industryCode`；无重复 member `code`；`level` 与根深度一致（root=1，子=父+1）；成员 `industryCode` 必须存在；行业代码/代码字段禁止 `|`、CR/LF（checksum 规范分隔）。
- **可容忍的数据告警（不整批拒绝）：** 成员 code 不在 `market_instrument` → 该成员仍入快照（成员可能未采集），快照 `note` + 导入 CLI 摘要 `warnings`/`unknownInstrumentCount`（**不是**树/成员 API 的 `IndustryWarning[]`）；后续 universe 过滤自然排除并计 `NOT_IN_INSTRUMENT`。
- **权威规则与 CLI/JSON 优先级（v1.1）**：`sourceName` 对所有 authority 必填；`PUBLIC_POC` 另须 `sourceUrl` 非空；`LICENSED_OFFICIAL` 另须 `licenseRef` 非空；`MANUAL_SEED` 的 `is_official=0`；不允许通过 API/JSON 自定 `isOfficial`。行业导入的身份/元数据（standardCode/Name/Version、asOfDate、authority、sourceName/sourceUrl、licenseRef/licenseNote）中，CLI 与 JSON 同名字段都给出且不一致 → **退出 1 `IDENTITY_FIELD_CONFLICT:<field>`、不写任何行**（CLI 不做静默覆盖）；只一方给出则用该方；`--authority` 仅在两者都未给时默认 `MANUAL_SEED`；`standardName`/`standardVersion`/`sourceName` 缺失 → 退出1（`MISSING_FIELD`）。审计记录 `created_by=triggered_by`。
- **版本**：`as_of_date` 必须 ≤ 导入日的日期（不能是未来生效）；同一 `standard_code + authority + as_of_date` 可有多快照（不同 checksum/内容），通过解析顺序或 snapshotId 明确选择。发生分类修订→导入新快照（新的 as_of_date 或新 checksum/版本）；不 UPDATE 旧节点/成员。
- **快照 checksum/ID**：`snapshot_id = IND-<standardCode>-<yyyyMMdd(asOf)>-<checksum 前8位>`（≤48）；同 checksum 重复导入复用并返回 existing；校验和算法固定 `IND_SNAPSHOT_V1`。
- **导入事务**：校验全部通过后单事务插入 header/nodes/members（+ audit_log 可选）；失败回滚，无半快照。导入命令 idempotent；输出 `snapshotId/reused/authority/memberCount`。

### 4.5 多根树契约（概要；完整 JSON 见详细设计 §8）

`GET /quant/research/industries/tree?standardCode=&asOf=&snapshotId=`（`QUANT_VIEW`）：

- 返回 `asOf`（请求的 asOf 或 null）+ `standards[]`，每项：`standardCode/Name/Version`、`snapshotId`、`snapshotAsOfDate`、`authority`、`isOfficial`、`isPoc`、`sourceName`、`sourceUrl`、`licenseRef`、`licenseNote`、`capturedAt`、`capturedAfterAsOf`、`nodeCount/rootCount/memberCount/maxDepth`、`resolution`、`roots: IndustryTreeNode[]`、`orphans: IndustryOrphanNode[]`、`warnings: IndustryWarning[]`（对象数组，定义见 §4.3 第 8 条）。
- 节点：`nodeKey`（`snapshotId:industryCode`）、`industryCode`、`industryName`、`level`、`parentCode`、`directMemberCount`、`subtreeMemberCount`、`children[]`（递归，叶子 `[]`）。**所有 `parentCode IS NULL` 的节点都进 `roots[]`**；不得只取第一个 root。
- 防御式契约（v1.1）：森林构建做**全图强连通分量/环检测 + 从 roots 的可达性遍历**；所有不可达节点（父缺失的孤儿及其全部后代、无根纯环、环的下游）全部进 `orphans[]`，不静默丢；每个环分量都产 `INDUSTRY_TREE_CYCLE` warning（带有序 nodeKeys），有孤儿另加 `INDUSTRY_TREE_ORPHAN`（含数量/节点）warning。导入仍拒绝孤儿/环（正常 orphans 为空）；测试须覆盖「孤儿带子节点」「无根纯环」「根可达环分支」。
- 未传 `standardCode` 且未传 `snapshotId` 时，返回**所有**有快照的标准（无快照的标准列 `snapshotId=null`、`reasonCode=INDUSTRY_SNAPSHOT_NOT_AVAILABLE`）；`standardCode` 传了只返回该标准；`snapshotId` 传了只返回该快照所属标准。
- 跨标准/跨快照的 `industryCode` 可能重复，因此 FE 的 `el-tree node-key` 必须用 `nodeKey`，不能用 `industryCode`；同快照内 `industryCode` 唯一。

### 4.6 旧接口与基线

- 旧 `/quant/industries`、`/quant/industry/members`、`/quant/metrics`、`/quant/metrics/compute`、`/quant/metrics/values`、`/quant/rules*` **响应形状与行为保持不变**（继续读旧 `quant_industry_*` / `quant_metric*` / `quant_rule*`）。旧 `quant_industry_*` 7 节点/79 成员/3 规则/9 指标/1422 指标值不删不改。
- 新 `/quant/research/**` 是新研究数据的唯一真源；FE-7 新页面与 QuantCatalog 树改造使用新 API；如需保留旧 API 的调用方（规则编辑器的行业下拉、旧规则运行）可继续使用旧数据（SW21-MED 代码在旧/新快照一致）。
- 不在本轮把旧 `/quant/industries` 改为读快照表，避免同步改旧 E2E/规则编辑器风险；若后续要统一，另立迁移/兼容设计与版本说明。

---

## 五、UniverseSnapshot 与过滤

### 5.1 定义与不变量

- **UniverseSnapshot = 在确定的 as-of T、DatasetVersion、行业快照、过滤条件下冻结的显式代码表**。冻结时保存全量 item，此后行业快照/标的表/日线变化不影响旧快照。
- `universe_kind ∈ {ALL_A_SHARE, INDUSTRY}`：
  - `ALL_A_SHARE`：基础候选 = `market_instrument` 中 `asset_type='STOCK'`（当前标的表；不按 `list_date`/退市筛选，因为全是 NULL/无退市；显式记幸存者偏差）。
  - `INDUSTRY`：必须给 `industryCode` 与生效的 `industrySnapshotId`（显式或按 T 解析）；基础候选 = 该快照子树成员（去重）。可 `includeDescendants=true`（默认；L1 含全部下级）或 false（只直接挂在该节点的成员）。
- **`as_of_date`（T）必须等于 `dataset_version.as_of_date`**；`DatasetVersion` 必须 `status='PUBLISHED'` 且 `quality_status ∈ {PASS,WARN}`；`WARN` 允许但响应/UI 展示警告，`FAIL`/`FAILED` 直接拒绝。`UNIVERSE_ASOF_MISMATCH` / `DATASET_VERSION_NOT_PUBLISHED`。
- `filters_json` 保存规范化后的完整过滤条件（含默认值）；`checksum` 覆盖 kind/T/datasetVersionId/industrySnapshotId/industryCode/includeDescendants/normalizedFilters/sorted codes。`universe_snapshot_id = US-<yyyyMMdd(T)>-<checksum 前12位>`；同 checksum 重复创建复用已有（`reused=true`），不存在同内容多份。
- `base_count / code_count / excluded_count` 必须对平：`excluded_count = base_count − code_count`；`excluded_summary_json` 每类原因计数相加 = `excluded_count`（同一代码只取第一个触发原因，顺序固定，见详细设计 §5.2）。
- `limitations_json` 至少含 `LIST_DATE_UNAVAILABLE`、`INSTRUMENT_STATUS_NOT_HISTORICAL`（使用当前标的表做市场/板块/状态判断）；`ALL_A_SHARE` 另含 `SURVIVORSHIP_BIAS_RISK`；`INDUSTRY` 快照非官方时含 `INDUSTRY_SNAPSHOT_NON_OFFICIAL`；用了 T 日 bar 过滤时含 `DAILY_BAR_NO_VISIBLE_AT`；行业快照 `captured_at` 晚于 asOfDate 时含 `INDUSTRY_SNAPSHOT_CAPTURED_AFTER_ASOF`。
- `item(code,name,market,board,industryCode?)`：`name/market/board` 取冻结时 `market_instrument` 当前值（非历史，明确 limitation）；`industryCode` 对 INDUSTRY 池为快照成员叶子（或其直接挂的节点）；对 ALL_A_SHARE 为 NULL（未做行业映射）。
- **冻结时间（v1.1）：** `quant_universe_snapshot.frozen_at` 为创建事务插入时刻（= `created_at`，此后不可改，复用返回原值）；API 列表/详情/创建响应同时返回 `frozenAt`/`createdAt` 且相等；**FE-7 的 `frozenAt` 就是它**，不再只靠 createdAt 推断。`frozen_at` 不参与 checksum。

### 5.2 支持的过滤器（v1，固定语义）

| 字段 | 默认 | 语义 | 排除原因 |
|---|---|---|---|
| `requireBarOnT` | `true` | 该代码在 `market_daily_bar`（STOCK，数据集范围内 `trade_date=T`）有 bar（任一行；`trade_status` 可为 NULL） | `NO_BAR_ON_T` |
| `excludeTradeStatuses` | `[]` | 仅当 T 日 bar 存在且其 `trade_status` 属于列表时排除；合法值 `NORMAL`/`LIMIT_UP`/`LIMIT_DOWN`/`SUSPENDED`（大小写敏感） | `TRADE_STATUS_EXCLUDED` |
| `markets` | `null` | `market_instrument.market` 在列表中（如 `SSE`/`SZSE`）；`null`/空=不限 | `MARKET_FILTER` |
| `boards` | `null` | `market_instrument.board` 在列表中（如 `主板`/`创业板`/`科创板`）；`null`/空=不限 | `BOARD_FILTER` |
| `minAvgAmount20` | `null` | 近 20 个交易日（`market_calendar` 中 `trade_date ≤ T` 的连续 20 个开市日，必须全部落在 dataset 范围内；不足→整个创建拒绝 `FILTER_LOOKBACK_INSUFFICIENT`）的 `market_daily_bar.amount` 简单均值 ≥ 阈值；20 日中有任一缺失/amount NULL → 排除（不是只算有值日） | `INSUFFICIENT_HISTORY_FOR_AMOUNT20`；均值不达标→ `MIN_AVG_AMOUNT20` |
| `minListDays`、`excludeST` 等其它键 | — | **不支持**；`list_date/delist_date` 全 NULL、无历史名称/状态，无法诚实计算；请求出现直接 1000 `UNSUPPORTED_FILTER`（带字段名），不忽略、不伪算 | — |

过滤顺序固定：**基础候选 → （INDUSTRY 子树）→ `markets` → `boards` → `requireBarOnT` → `excludeTradeStatuses` → `minAvgAmount20`**；一个代码只记第一个排除原因，保证 `excluded_summary` 可加总。`INDUSTRY` 成员若不在 `market_instrument` 或不是 STOCK，先以 `NOT_IN_INSTRUMENT` / `NOT_STOCK_ASSET` 排除（不静默 drop）；`ALL_A_SHARE` 的 `asset_type` 已固定 STOCK，不接受 `assetTypes` 等未列键（出现按 unknown filter 拒绝）。

### 5.3 写/读 API 概要

- `POST /quant/research/universe-snapshots`（`QUANT_MANAGE` + `X-User-Name`）：创建并立即冻结，返回 `universeSnapshotId/reused/asOfDate/datasetVersionId/industrySnapshotId/industryCode/includeDescendants/filters/codeCount/excludedCount/excludedSummary/checksum/limitations/frozenAt/createdAt/authority...`；同 checksum 复用返回已有（`reused=true`，`frozenAt` 不变）。无独立 requestId，checksum 即幂等键。
- `GET /quant/research/universe-snapshots?datasetVersionId=&asOfDate=&industryCode=&limit=&offset=`；`GET /quant/research/universe-snapshots/{id}`（头+过滤+排除+数据集摘要+行业解析摘要+limitations）；`GET /quant/research/universe-snapshots/{id}/items?code=&industryCode=&limit=&offset=`。列表/items 的 `limit/offset` 是真实 SQL 分页，不放虚假 total。

---

## 六、DatasetVersion、覆盖、质量与血缘

### 6.1 模型与语义

- `quant_dataset_version`：`dataset_version_id`、`dataset_code='MARKET_DAILY_STOCK'`、`version_no`（每 dataset_code+as_of 递增）、`scope='CN_A_SHARE_STOCK'`、`as_of_date`、`as_of_time`、`date_from`、`date_to=as_of_date`、`row_count`（所有组件行数之和）、`checksum`、`checksum_version='RESEARCH_DATASET_V1'`、`quality_status`（PASS/WARN/FAIL）、`status`（PUBLISHED/FAILED）、`source`、`source_refs_json`、`coverage_summary_json`、`supersedes_dataset_version_id`、`run_id`、`engine_version`、`created_by/created_at`。
- 组件（`quant_dataset_component`，按 `component_type` 唯一）：`MARKET_DAILY_BAR`（STOCK 日线，区间内全部行，值内容校验和不含 `batch_id`）、`MARKET_CALENDAR`（区间内全部日历行）、`MARKET_INDEX_BAR`（区间内全部指数行，当前 8 个）；每组件存 `row_count`、`distinct_code_count`、`checksum`、`quality_status`、`detail_json`。
- **不是物理副本**：DatasetVersion 是「清单 + 校验和 + 覆盖/质量记录」；源表 `market_daily_bar` 无 `visible_at`、可被 collector/重采覆写；旧版本在源表修订后重算会 checksum 不一致（视为发现差异，不悄悄改旧行；须新建版本；详见 §12 风险与详细设计 §4.6）。
- **构建**：`scripts/research-ops.sh dataset-build --as-of T [--from D] [--triggered-by]` 触发 Spark one-shot `ResearchDatasetBuildJob`。`T` 必须是 `market_calendar` 开市日且 ≤ 今日；`date_from` 默认 `2018-01-02` 或显式指定（须 ≤ T 且在日历内）；`date_to=T`。命名锁 `hakira:research:dataset:<T>`；`pipeline_definition_id=P3_R1_RESEARCH_DATA`、`stage=DATASET_BUILD`、`trade_date=T`，复用 B0 账本；每次构建/重试 = 新 attempt（唯一 `(run_id,attempt)`）；旧 attempt 不改（RUNNING 孤儿按 B3 模式收口）。
- **复用/修订**：仅当同 `dataset_code/as_of_date/date_from/date_to` 且 `PUBLISHED` 且 `checksum`、`checksum_version`、`engine_version` 全相同 → 复用；复用**零写入**（除新 attempt 与逻辑 run 头）：不新增/不修改 dataset、组件、覆盖、`data_quality_result`、`data_lineage`（旧质量证据保持创建时值，不产生唯一键冲突）；同键不同 checksum/口径/范围 → 新 `version_no`，`supersedes_dataset_version_id = 之前最新 PUBLISHED`；同内容但旧版本为 `FAILED` 不复用（可新建新版本；旧 FAILED 留证据）；`FAILED` 不可被 universe/因子消费。
- **质量门**：整体 quality_status 由 `data_quality_result` 规则归并（任一 HIGH FAIL → FAIL；否则任一 MEDIUM WARN → WARN；否则 PASS）；FAIL → dataset `status=FAILED`、attempt `FAILED`（`QUALITY_GATE_FAILED`）、退出码 1；WARN → PUBLISHED 但 UI 警告；PASS → PUBLISHED。
- **ID/版本**：`dataset_version_id = DSV-<yyyyMMdd(asOf)>-<version_no 补零4位>`（v1 仅一个 dataset_code，按 `dataset_code+as_of_date` 递增；唯一键 `(dataset_code, as_of_date, version_no)`）。`version_no` 在命名锁/事务内分配，不复用已存在版本号。

### 6.2 覆盖（coverage）

- `quant_dataset_coverage_daily(dataset_version_id, coverage_key='MARKET_DAILY_BAR', trade_date, row_count, code_count, reference_code_count, coverage_ratio, invalid_row_count, status, detail_json)`：区间内每个开市日一行。`reference_code_count` = 构建时 `market_instrument` 中 `asset_type='STOCK'` 的行数（当前 5223），只在 `detail_json.referenceBasis='CURRENT_INSTRUMENT_TABLE_SURVIVORSHIP_BIASED'` 语义下给参考；**不作为历史完整性门槛**（历史年份上市公司少，比值天然偏低）。`row_count/code_count/invalid_row_count` 是事实。`status`：当日 0 条 STOCK bar → FAIL；当日 `code_count < 80% × 前一开市日 code_count` → WARN；否则 PASS（现 dev 范围该规则 0 个 WARN）。`coverage_ratio` 6 位小数 = `code_count / reference_code_count`（仅 UI 参考）。
- `coverage_summary_json`（dataset 头）：`tradeDayCount`、`daysWithoutStockBar`、`warnDayCount`、`failDayCount`、`referenceCodeCount`、`referenceBasis`、`minCodeCount/maxCodeCount`、`indexCoverage`（每指数的行数/首末日期，信息性）。**真正的质量门**是 `RESEARCH_DAILY_HAS_BARS`（HIGH: 任一开市日无 STOCK bar）与 `RESEARCH_FIELD_VALID`（HIGH: OHLC 等非法行），不用当前 5223 做历史门槛。
- 因子值覆盖用 `quant_factor_batch` 汇总（见 §7），不去覆盖表重复存；数据覆盖查 `/quant/research/dataset-versions/{id}/coverage`，因子覆盖查批详情/批 coverage 接口。

### 6.3 质量（复用 `data_quality_result`）

`data_quality_result`：`scope='BATCH'`、`dataset=<dataset_version_id>`、`target_date=as_of_date`、`rule_code`、`severity`、`status`、`checked_count`、`failed_count`、`detail`（≤1000）、`run_id=逻辑 run`、`as_of=as_of_time`；每规则按 `(dataset,target_date,rule_code,run_id)` upsert（**仅新建 dataset 版本时写入**；dataset 复用零写入，不 upsert/不改旧质量行，见 §6.1）；逐 attempt 明细另记 attempt `metrics_json.rules[]`（不可变）。v1 规则：

| rule_code | 级 | 检查 / FAIL 条件 |
|---|---|---|
| `RESEARCH_AS_OF_VALID` | HIGH | `as_of_date` 是 `market_calendar.is_open=1` 的交易日、≤今日、`date_from ≤ as_of_date`；否则 FAIL。实际构建在组件计算前先做守卫：非交易日/未来日 → attempt FAILED（`AS_OF_NOT_TRADING_DAY`/`TRADE_DATE_IN_FUTURE`），不写 dataset 版本行；本规则保留作质量证据/防御 |
| `RESEARCH_CALENDAR_PRESENT` | HIGH | 区间内 `market_calendar` 行数 > 0 |
| `RESEARCH_BAR_DATE_IN_CALENDAR` | HIGH | 区间内 STOCK bar 的 `trade_date` 都在工作日历（`is_open=1`）中；否则计入失败 |
| `RESEARCH_DAILY_HAS_BARS` | HIGH | 区间内每个开市日至少有 1 条 STOCK bar；`failed_count` = 无 bar 的交易日数 |
| `RESEARCH_FIELD_VALID` | HIGH | STOCK bar 非法行数：`high<low`、`close≤0`（非空时）、`pre_close≤0`（非空）、`volume/amount<0`、`close` 超出 `[low-0.0001, high+0.0001]`（三者非空）、`trade_date` 不在日历；空值/停牌不自动视为非法 |
| `RESEARCH_BAR_COVERAGE_DROP` | MEDIUM | 当日 `code_count < 80% × 前一开市日 code_count` 的天数；>0 → WARN（不等于失败） |
| `RESEARCH_COMPONENT_COUNT_MATCH` | HIGH | 三组件实际计数/checksum 与 manifest 一致（实现自检，保证写入事务自洽） |

### 6.4 血缘（复用 `data_lineage`）

- 新增 target_type：`DATASET_VERSION`、`UNIVERSE_SNAPSHOT`、`FACTOR_BATCH`；source_type 可含 `DATASET_VERSION`、`UNIVERSE_SNAPSHOT`、`INDUSTRY_SNAPSHOT`、`RUN`、`MARKET_DAILY_BAR`、`MARKET_CALENDAR`、`MARKET_INDEX_BAR`、`METRIC_VERSION`；relation 沿用 `DERIVED_FROM`/`AGGREGATES`，新增允许值 `DEPENDS_ON`（用于因子批→指标定义版本）。
- DatasetVersion 构建：`DATASET_VERSION/dsv DERIVED_FROM RUN/runId`；`DATASET_VERSION/dsv AGGREGATES MARKET_DAILY_BAR/<from>..<to>`（calendar/index 同理）；`job_code='RESEARCH_DATASET_BUILD'`。
- UniverseSnapshot：`UNIVERSE_SNAPSHOT/us DERIVED_FROM DATASET_VERSION/dsv`；INDUSTRY 另 `UNIVERSE_SNAPSHOT/us DERIVED_FROM INDUSTRY_SNAPSHOT/indId`；`job_code='RESEARCH_UNIVERSE_BUILD'`，`run_id` 可空（HTTP 创建无账本）。
- FactorBatch：`FACTOR_BATCH/batch DERIVED_FROM UNIVERSE_SNAPSHOT/us`、`FACTOR_BATCH/batch DERIVED_FROM DATASET_VERSION/dsv`、`FACTOR_BATCH/batch DEPENDS_ON METRIC_VERSION/<metricCode>@<version>`；`job_code='RESEARCH_FACTOR_BATCH'`。
- 写边一律 `INSERT IGNORE`（沿用 `data_lineage` 唯一键）；不改既有边；API 返回各自 `lineage` 摘要。B0/B3 既有 lineage 规则不受影响。

---

## 七、因子目录与 FactorBatch

### 7.1 因子目录（沿用/扩 quant_metric）

- 扩列（可空/默认，兼容旧 SQL）：`data_source`（如 `MARKET_DAILY_BAR`）、`dependencies_json`（如 `["market_daily_bar.close"]`）、`min_history_bars`、`definition_hash char(64)`。旧 9 个指标回填：`data_source='MARKET_DAILY_BAR'`、`min_history_bars`（TREND_STRENGTH 60 / ROC20 21 / VOL20 21 / AMT20 20 / RSI14 15 / MA20 20 / MA60 60 / CLOSE_MA20_DIST 20 / MA20_SLOPE 25）、依赖（close 或 close+amount）、`definition_hash`（`FACTOR_DEF_V1` canonical SHA-256）。
- 新表 `quant_metric_version(metric_code, version)` 不可变定义快照（同 `quant_metric` 的字段 + hash + `created_by/at`）；迁移回填现有 9 个 `v1` 版本。`GET /quant/research/factors` 读当前 `quant_metric`（version 对应 version row 存在）；`GET /quant/research/factors/{metricCode}/versions` 读历史。
- **定义变更纪律**：本阶段无指标写 API；任何定义变更要新增 `(metric_code, version)` 行（新 version 或同 version 新 hash 不允许；`definition_hash` 不同时必须用新 version），旧 version 行不改；因子批只认 `quant_metric_version` 中的精确 `(metric_code, version, definition_hash)`，找不到则请求失败 `METRIC_VERSION_NOT_FOUND`。
- 公式口径不变：复用现 `QuantMetricService.calc` 的 9 个公式（同一实现抽共享纯函数/组件，`/quant/metrics/compute` 可继续调用但行为与数值不变）；不新增基本面/IC 等。

### 7.2 FactorBatch 与值

- `quant_factor_batch`：`batch_id`（`FB-...`）、`metric_code/metric_version/definition_hash`、`trade_date`（= universe.as_of_date = dataset.as_of_date）、`dataset_version_id`、`universe_snapshot_id`、`engine_version`（建议 `quant-factor-v1`）、`input_checksum`（`FACTOR_INPUT_V1`：dataset/universe checksum + metric 定义 hash + engine + 实际输入 bar 行 hash）、`universe_size`、`value_count`、`missing_count`、`invalid_count`、`anomaly_count`、`coverage_ratio`、`missing_reasons_json`、`stats_json`、`status`（`RUNNING/SUCCESS/FAILED`）、`error_code/error_msg`、`started_at/finished_at`、`created_by/created_at`。
- `quant_factor_value`：`(batch_id, code)` PK；`value decimal(24,6) NULL`、`value_status`（`OK/MISSING/INVALID`）、`reason_code`（枚举，详见详细设计 §6.4）、`anomaly_flags_json`（数组或 null）；**每个 universe item 恰一行**；`MISSING/INVALID` 的 value=NULL，不填 0。计数对平：`value_count + missing_count + invalid_count = universe_size`；`coverage_ratio = value_count / universe_size`（6 位小数）。
- `POST /quant/research/factor-batches`（`QUANT_MANAGE` + `X-User-Name`）请求：`{universeSnapshotId, metricCodes?: [...]}`（省略/空 = 全部 ACTIVE 因子；去重、未知 → 1000 `METRIC_NOT_FOUND`）。`tradeDate` 强制取 `universe.as_of_date`，不允许客户端改；若 universe 非 PUBLISHED 或 dataset 非 PUBLISHED → 1000。响应：`{tradeDate,datasetVersionId,universeSnapshotId,engineVersion,batches:[...]}`，每项含 `reused`。按 metric 独立一个批、独立事务；请求级校验失败（universe/dataset/metric/版本/上限）→ 整体 1000 且不建批；计算/写入失败 → 生成 FAILED 批（无值行，error 可见）；不出现半写值。
- 幂等/复用：同一 `(metric_code, metric_version, definition_hash, trade_date, dataset_version_id, universe_snapshot_id, engine_version, input_checksum)` 已有 SUCCESS 批 → 复用（`reused=true`，不写新批/值）；否则新建批（新 `batch_id`）；FAILED 批保留不回退；相同输入重算不允许覆盖 SUCCESS。批的 `input_checksum` 不同（源数据被修订/新 dataset 等）→ 新批。
- v1 运行形态：quant Java 同步计算；一次 `POST` 轮询所有选定 metric（每个 1 批）；单批 universe 上限 `quant.research.factor-batch.max-universe-size`（默认 1000，超过 1000 `FACTOR_BATCH_TOO_LARGE`）；9 个公式沿用共享引擎；不适用于全市场大规模，3-08 再 Spark 化（仍引用同一 metric version/hash）。
- 缺失/异常：见详细设计 §6.4；`INSUFFICIENT_HISTORY`（窗口内有效 bar 数 < `min_history_bars`）、`NO_BAR_ON_T`、`INVALID_CLOSE`、`FORMULA_NOT_AVAILABLE` 等；异常规则为横截面稳健 z（n≥5 且 MAD>0，`abs(0.6745×(x−median)/MAD) > 8` → flag `EXTREME_ROBUST_Z`；否则不标），**只标不改值**；`stats_json` 记录 n/median/MAD/阈值版本。
- 读取：`GET /quant/research/factor-batches?...` 列表、`.../{batchId}` 详情（含覆盖/缺失原因/版本/lineage）、`.../{batchId}/values?code=&status=&anomalyOnly=&limit=&offset=`（真实分页；返回 value/status/reason/anomalyFlags）。不提供修改值/删除批 API。

---

## 八、基准与行业等权

### 8.1 目录与口径

- `quant_benchmark` 目录（只读、种子）：8 个指数基准 `IDX-000001/000016/000300/000688/000852/000905/399001/399006`（`benchmark_type='INDEX'`、`index_code`、`method_version='INDEX_CLOSE_V1'`、`source_table='MARKET_INDEX_BAR'`、`is_poc=1`、`is_official=0`）；1 个行业等权方法模板 `EQW-SW2021`（`benchmark_type='INDUSTRY_EQUAL_WEIGHT'`、`standard_code='SW2021'`、`industry_code=NULL`、`method_version='INDUSTRY_EW_DAILY_V1'`、`weighting='EQUAL_DAILY'`、`is_poc=1`）。
- **指数序列**：给定 `datasetVersionId`（已 PUBLISHED）与 `from/to`（须在 dataset 范围内），对 8 个指数或指定 `benchmarkCode`：`close` 取 `market_index_bar` row；`dailyReturn = close_t / close_prev − 1`，`close_prev` 取该指数在 dataset 范围内 `< t` 最近一个有 bar 的交易日；无前值→`null + reason=NO_PREV_CLOSE`；无当日 bar→`null + reason=NO_INDEX_BAR`。JSON 返回 `close`/`dailyReturn`/`status/reasonCode`/`source`；不伪造缺失日。
- **行业等权序列**（`INDUSTRY_EW_DAILY_V1`）：对每个交易日 t：① 取 `standardCode`（默认 `SW2021`）且 `as_of_date ≤ t` 的生效行业快照（同 §4.3 顺序；可显式 `industrySnapshotId` 固定）；② 取 `industryCode` 子树成员（去重）；③ 合格成员 = 在 t 日有 STOCK bar、`close>0`、`pre_close>0`、`trade_status≠'SUSPENDED'`；④ `dailyReturn_t = mean(close_t/pre_close_t − 1)`（BigDecimal/十进制算术，最终 12 位小数）；`eligibleCount`、`subtreeMemberCount`、`coverageRatio=eligibleCount/subtreeMemberCount`、`industrySnapshotId`；无生效快照→`null+INDUSTRY_SNAPSHOT_NOT_AVAILABLE`；有快照但无合格成员→`null+NO_ELIGIBLE_MEMBER`。区间起点前一个交易日不足时，若需要 t 前值由 `pre_close` 提供，不依赖区间外 bar。**不使用未来成员，不把当前成分回溯历史**。
- 返回不落库（可复算）；每个响应带 `methodVersion`、`datasetVersionId`、`industrySnapshotId`（或每日所用 id）、`from/to`、`source`、`isPoc`、`limitations`。`from/to` 外无效日期参数 1000。
- 限制：不是可交易指数/策略基准——不含分红、费用、换手/调仓成本、停牌无法交易处理；只作研究对照的参考口径；3-08 回测须在结果中固定 `benchmarkCode/methodVersion/datasetVersionId` 并在报告里显示。

### 8.2 API 概要

- `GET /quant/research/benchmarks`：8 指数列表 + 行业等权方法描述（`standardCode/methodVersion/weighting/formula`）+ 数据来源/`isPoc` 标识。
- `GET /quant/research/benchmarks/series?benchmarkCode=IDX-000300&datasetVersionId=&from=&to=`（指数；接受 `IDX-000300` 短码/完整码同义，规范码以目录为准）。
- `GET /quant/research/benchmarks/industry-equal-weight?industryCode=&standardCode=&datasetVersionId=&from=&to=&industrySnapshotId=`（行业等权）。

---

## 九、数据模型与迁移（概要）

**新增 12 张表（独立新表，不改旧表；完整 DDL 见详细设计 §2）：**

| # | 表 | 用途/关键约束 |
|---|---|---|
| 1 | `quant_industry_snapshot` | 时点行业快照头（标准/生效日/authority/来源/授权/checksum/计数） |
| 2 | `quant_industry_snapshot_node` | 快照内节点（`(snapshot_id, industry_code)` PK；parent 同快照） |
| 3 | `quant_industry_snapshot_member` | 快照内成员（`(snapshot_id, code)` PK；一 code 一行业） |
| 4 | `quant_dataset_version` | 研究数据集版本头（asOf/范围/checksum/quality/status/version_no/supersedes/run） |
| 5 | `quant_dataset_component` | 组件清单（类型/行数/checksum/质量；`(dataset_version_id, component_type)` 唯一） |
| 6 | `quant_dataset_coverage_daily` | 交易日覆盖（`(dataset_version_id, coverage_key, trade_date)` PK） |
| 7 | `quant_universe_snapshot` | 冻结 universe 头（kind/T/dataset/行业快照/过滤/计数/checksum/limitations） |
| 8 | `quant_universe_snapshot_item` | 冻结代码表（`(universe_snapshot_id, code)` PK） |
| 9 | `quant_metric_version` | 因子定义不可变版本（`(metric_code, version)` PK + definition_hash） |
| 10 | `quant_factor_batch` | 因子计算批（metric×T×dataset×universe×engine/inputChecksum/status/覆盖） |
| 11 | `quant_factor_value` | 因子值完整网格（`(batch_id, code)` PK；status/reason/anomalyFlags） |
| 12 | `quant_benchmark` | 基准目录（8 指数 + 行业等权方法模板、methodVersion、isPoc） |

**扩列与回填：** `quant_metric` 增 `data_source`、`dependencies_json`、`min_history_bars`、`definition_hash`（可空→回填旧 9 行）；回填 `quant_metric_version` 9 个 v1；回填旧 7/79 为新快照 `SW2021 @ 2026-12-23`（authority=MANUAL_SEED，非官方，内容与原表一致）；加多根参考快照 `SW2021 @ 2026-12-26`（D12）与基准/方法种子。旧行、旧索引、旧主键不变。

**迁移：** `file/phase44_research_data_foundation.sql`（拟；实际文件名/编号由 Lead 分配）使用 `CREATE TABLE IF NOT EXISTS` + `information_schema` 判列/判索引 + 动态 DDL（沿用 phase43 幂等写法），登记 `scripts/db-init.sh` 与 `docs/conventions/目录约定.md`；无 FK/触发器；utf8mb4_unicode_ci；时间 `datetime(3)`；JSON 类型按项目惯例或 longtext 视实现；迁移执行前备份、连续执行两次无错、旧表/旧数据 checksum 不变。**回退**：不自动 DROP 新表；停用 ops/新 API 即可回退使用；旧前端/旧接口仍可用；旧表从未改动。

---

## 十、API 概要（经 gateway 9000；完整契约见详细设计 §8）

| 方法与路径 | 权限 | 用途 |
|---|---|---|
| `GET /quant/research/industries/snapshots?standardCode=&limit=` | QUANT_VIEW | 行业快照列表（含 authority/source/license/计数） |
| `GET /quant/research/industries/tree?standardCode=&asOf=&snapshotId=` | QUANT_VIEW | 多标准/多根递归森林（含 orphans/warnings/来源标签） |
| `GET /quant/research/industries/members?industryCode=&standardCode=&asOf=&snapshotId=&includeDescendants=` | QUANT_VIEW | 指定 T 或显式快照的行业成员（含解析元数据/无快照原因） |
| `GET /quant/research/dataset-versions?datasetCode=&asOfDate=&status=&limit=&offset=` | QUANT_VIEW | 数据集版本列表 |
| `GET /quant/research/dataset-versions/{id}` | QUANT_VIEW | 版本详情 + 组件 + 质量 + 覆盖摘要 + lineage |
| `GET /quant/research/dataset-versions/{id}/coverage?from=&to=` | QUANT_VIEW | 逐交易日覆盖 |
| `GET /quant/research/universe-snapshots?...` / `GET .../{id}` / `GET .../{id}/items` | QUANT_VIEW | universe 列表/详情/全量 items（真实 offset 分页） |
| `POST /quant/research/universe-snapshots` | QUANT_MANAGE + X-User-Name | 按 T 冻结 universe（幂等）；写 audit_log |
| `GET /quant/research/factors` / `GET /quant/research/factors/{metricCode}/versions` | QUANT_VIEW | 因子目录/定义版本历史 |
| `POST /quant/research/factor-batches` | QUANT_MANAGE + X-User-Name | 按冻结 universe 计算指定/全部因子（每 metric 一批；幂等复用）；写 audit_log |
| `GET /quant/research/factor-batches?...` / `/{batchId}` / `/{batchId}/values` | QUANT_VIEW | 批列表/详情（覆盖/缺失/异常/lineage）/值查询（真实 offset 分页） |
| `GET /quant/research/benchmarks` / `.../series` / `.../industry-equal-weight` | QUANT_VIEW | 基准目录、指数序列、行业等权序列（只读计算） |
| `GET /quant/research/overview` | QUANT_VIEW | 研究底座只读总览（最新 dataset/行业快照/因子批状态；healthcheck 用） |

**既有 API 不变：** `/quant/industries`、`/quant/industry/members`、`/quant/metrics*`、`/quant/rules*`、`/quant/runs/*`、`/quant/bigdata/**` 不改语义；新 API 不写业务表；返回统一 `Result<T>`（`resultCode/errorCode/errorInfo/data`），业务失败 `resultCode=1,errorCode=1000`（错误文案含稳定 reasonCode，详见详细设计 §8.4）；日期 `yyyy-MM-dd`、时间 ISO-8601 `+08:00`；空态返回 200 + 空数组/`null` + 说明，不伪造记录/分页；`limit` 默认 20/50、上限 200，items/values 用真实 SQL offset。

---

## 十一、权限、审计与不变量

### 11.1 权限矩阵

| 动作 | 权限 | 操作人/审计 |
|---|---|---|
| `/quant/research/**` 全部 GET | `QUANT_VIEW`（`QuantPermission.require(roles,"QUANT_VIEW")`） | JWT；不写 audit_log |
| `POST universe-snapshots`、`POST factor-batches` | `QUANT_MANAGE` + 非空 `X-User-Name` | 同事务写 `audit_log`（operation `QUANT_UNIVERSE_CREATE` / `QUANT_FACTOR_BATCH_CREATE`；operator=用户名；entity_id=对象 id；detail≤500 字含关键计数/checksum 前缀）；缺操作人 1000 |
| `research-ops.sh dataset-build` | 主机 Docker/运维权限（沿用 B3 ops） | `triggered_by` 写 `quant_pipeline_run`/attempt 的 `triggered_by`、dataset `created_by` |
| `research-ops.sh industry-import` | 主机 Docker/运维权限 | `created_by=triggered_by`；可选 `audit_log` `QUANT_INDUSTRY_IMPORT`（同一 DB 连接/事务） |
| 基准/目录读取、dataset 读取 | `QUANT_VIEW` | 只读 |
| 旧接口 | 保持现状（旧读 JWT；旧写 QUANT_MANAGE） | 不改 |

不新增 `sys_permission` 行；ADMIN 已拥有 `QUANT_VIEW`/`QUANT_MANAGE`（phase36）。不新增四眼/审批；来源授权是数据治理字段而非权限码。

### 11.2 不变量（实现/测试逐条覆盖）

1. 旧 `quant_industry_standard/node/member`、`quant_metric_value`、`quant_rule*` 在 PHASE3-07 的所有运行后行数/内容不变（迁移仅扩 `quant_metric` 列与新增表；旧 E2E 7/79/3 保留）。
2. 行业快照：节点/成员属于同一 snapshot；一个 code 在同一快照只属一个 industry；父子无环/无孤儿；`isOfficial` 仅 `LICENSED_OFFICIAL` 且 `licenseRef` 非空；`as_of_date` 解析不回落未来；<br>显式 snapshotId 可看旧快照，但创建 T 时点 universe 时 snapshot.as_of_date ≤ T。
3. DatasetVersion：仅同 `dataset_code/as_of_date/date_from/date_to` 且 `PUBLISHED`、`checksum/checksum_version/engine_version` 全相同才复用；复用**零写入**（除新 attempt 与逻辑 run 头），不 upsert/不改旧 dataset 的 quality/coverage/lineage/组件；内容/口径/范围不同新建 version；旧 PUBLISHED 行/组件/覆盖/值不改；FAILED 绝不被下游消费；任 HIGH 质量失败 → FAILED + attempt FAILED（非静默）；每个通过校验的组件计数与 manifest 一致。
4. UniverseSnapshot：ID 由 checksum 决定，同内容同 ID；items 写入后不改；`as_of_date == dataset.as_of_date`；`excluded_count = base_count − code_count` 且 summary 计数和 = excluded_count；未知过滤键 1000 拒绝；`limitations_json` 必含相关限制。
5. FactorBatch：`value_count+missing_count+invalid_count == universe_size`；每个 universe code 恰一行 value；OK 才有值，MISSING/INVALID 值 NULL；anomaly 只标不改值；同 input_checksum 的 SUCCESS 复用，不复写旧批/旧值；FAILED 无值行；definition/version/hash 完全匹配；`trade_date == universe.as_of_date == dataset.as_of_date`。
6. 基准：指数/等权每个返回日都有 status；不使用 `as_of_date > t` 的行业快照；无快照成员日不编造；数值与手算一致（详细设计 AC-17/18）。
7. 安全边界：GET 不写任何表；写 API 仅 QUANT_MANAGE + 用户名；不写交易/账务/旧审计/告警/B0-B3 表；无新容器、无新 Kafka 主题、无新权限码；所有新建表由迁移可重复执行创建。

---

## 十二、多根树与 FE-7 契约（概要；详细契约见详细设计 §9）

### 12.1 修复 QuantCatalog 单根假设

- `QuantCatalog.vue` 改用 `GET /quant/research/industries/tree`：以每个 standard 的 `roots[]` 作为顶层节点；用 `children[]` 递归组件；不写 `find(item => !item.parentCode)`，不只取一层，不只取一个标准；`el-tree` 的 `node-key` 用 `nodeKey`。
- 若 `orphans[]` 非空（独立扁平 `IndustryOrphanNode[]`）：在树顶部/下方显式「未归属」分组显示，不静默丢弃；`warnings[]` 为 `IndustryWarning[]` 对象数组（不是 string[]），按 `code` 展示 `nodeKeys`/`orphanCount`/`capturedAt`。
- 每个标准/快照显示标签：`LICENSED_OFFICIAL` → 「官方授权」；`PUBLIC_POC` → 「公开 POC（非官方）」；`MANUAL_SEED` → 「人工种子（非官方）」；同时显示 `sourceName`、`capturedAt`、`snapshotAsOfDate`（生效日），非官方时 `licenseNote`；不得把非官方显示为官方或省略标签。若 `capturedAfterAsOf=true`，同时显示对象 warning `{code:'INDUSTRY_SNAPSHOT_CAPTURED_AFTER_ASOF', capturedAt}` 的实际捕获时间（不得伪装为 T 当时已知）。
- 成员列表显示 (代码/名称/行业) 与 `memberCount`；点击节点调用 `/quant/research/industries/members`（带节点所在 snapshotId、industryCode、includeDescendants=true）取成员；空态/失败/无快照各自状态，不能自动加载另一个快照/日期顶替。

### 12.2 FE-7 数据与股票池 / 因子研究页最小字段

| 区域 | 必须展示 | 数据来源 |
|---|---|---|
| 数据集版本列表/详情 | `datasetVersionId`、`asOfDate`、`dateFrom/dateTo`、`scope`、`source`、`checksum`（缩略/可复制）、`rowCount`、`qualityStatus`、`status`、`createdAt`、`supersedesDatasetVersionId`、组件摘要、质量规则与失败原因、覆盖摘要 | `/quant/research/dataset-versions`、`/{id}`、`/{id}/coverage` |
| 时点行业树 | 多根/多层、全部标准、成员数、authority 标签、来源/捕获时间/生效日、orphans/warnings | `/quant/research/industries/tree` |
| 股票池冻结表单 | 必选 datasetVersionId/asOfDate；选 INDUSTRY+行业快照/industryCode 或 ALL_A_SHARE；过滤条件（仅已支持项）；只读显示将排除的限制；提交前可看质量摘要/阻断；冻结后字段只读 | `POST /quant/research/universe-snapshots`；GET 详情/items |
| Universe 详情 | `universeSnapshotId`、`asOfDate`、`datasetVersionId`、`industrySnapshotId`/`industryCode`、filters、base/code/excluded 计数、excludedSummary、items（真实分页）、limitations、checksum、frozenAt | `universe-snapshots/{id}` `/items` |
| 因子目录 | 9 个指标：`metricCode/metricName/category/direction/unit/formula/windowDays/minHistoryBars/dataSource/dependencies/version/definitionHash/status`；版本历史 | `/quant/research/factors`、`/{metricCode}/versions` |
| 因子批 | batchId、metricVersion/definitionHash、tradeDate、datasetVersionId、universeSnapshotId、engineVersion、inputChecksum、status、universeSize/valueCount/missingCount/invalidCount/anomalyCount/coverageRatio、missingReasons、值状态/原因/异常标记；值查询真实分页 | `POST /quant/research/factor-batches`；GET 批详情/values |
| 基准 | 8 指数 + 行业等权；选 datasetVersion/区间/行业；`dailyReturn` 序列、缺失日原因、覆盖/成员数、`methodVersion`、`isPoc`、限制说明 | `/quant/research/benchmarks*` |

- 级联选择：数据集→universe→因子批；切换上层的旧响应不得覆盖新选择；无合法快照/无质量通过版本时禁用后续动作并解释。
- 非官方/质量警告不可用绿色「数据完全可信」；qualityStatus=WARN 需展示具体规则。
- FE 不重算 IC/回测/基准统计；不渲染伪造的数据点/分页/官方标签；错误显示后端的 reasonCode/说明。

### 12.3 E2E 更新与基线说明（重要）

- **保留**：旧快照 `SW2021 @ 2026-12-23`（7 节点/79 成员，MANUAL_SEED）与旧表、3 条规则、9 个指标、1422 指标值、规则运行看板 79/10/5 全部不变。
- **新增数据**：`SW2021 @ 2026-12-26` 多根参考快照（非官方人工种子）：医药子树原样（7 节点/79 成员）+ 银行分支 4 节点/9 成员（`SW21-BANK` L1 → `SW21-BANK-BIG` L2 → `SW21-BANK-BIG-III` L3；`SW21-BANK-JOINT` L2）；合计 11 节点/2 根/88 成员/深度 3。
- **E2E 更新（`frontend/tests/e2e/quant-research.spec.ts`）**：默认树（最新快照）断言根数 ≥2 且包含「医药生物」「银行」；全部节点展开 11、含 3 层“国有大型银行Ⅲ”；点击（或定位）医药生物后成员 79 行（保留原 79 业务断言）；指标 9、规则 3、运行看板 79/10/5/益丰药房不变；新增断言可见非官方标签。不得把断言改成只剩 1 个根，不得删除 `SW21-BANK` 分支来通过。单元测试补多根/三层/孤儿/跨标准 nodeKey 冲突。
- 若 Lead 不认可参考种子：E2E 前由专用夹具步骤临时导入多根快照并清理（测试不得污染 dev 长期数据）；或仅对 UI 用真实响应结构的 route stub 验证多根（但真实接口仍须以独立夹具测试 AC-05）。默认推荐保留 D12 非官方参考快照（已标非官方，不用于正式结论）。

---

## 十三、验收标准（AC-01～AC-20；命令/断言见详细设计 §12）

| ID | 场景 | 期望 |
|---|---|---|
| AC-01 | 给定 T=2026-12-25、行业 SW21-MED：`members?asOf=2026-12-25&industryCode=SW21-MED&standardCode=SW2021` | 解析到 `SW2021 @ 2026-12-23`（最近 `as_of_date≤T`）；79 个唯一成员；`resolution=EFFECTIVE_ASOF`、`authority=MANUAL_SEED`、`isOfficial=false`；无未来快照；成员归属 6 个 L2 正确 |
| AC-02 | 无快照不回落：`asOf=2026-12-22`（早于最早 12-23）或未知行业标准 | 200 空态：`snapshotId=null`、`resolution=NO_SNAPSHOT`、`reasonCode=INDUSTRY_SNAPSHOT_NOT_AVAILABLE`、`members=[]`；不回落到 12-23 或 12-26；用该 asOf 创建 universe/因子批 1000 同 reasonCode |
| AC-03 | 生效边界与显式快照：`asOf=2026-12-25` vs `2026-12-26`；传 `snapshotId=旧种子` | 12-25 取旧快照（1 根/7 节点/79 成员，无 capturedAfterAsOf warning）；12-26 取多根快照（2 根/11 节点/88 成员，capturedAfterAsOf=true 且 warnings 为对象数组含 `{code:'INDUSTRY_SNAPSHOT_CAPTURED_AFTER_ASOF',capturedAt}`）；显式旧 snapshotId 在 12-26 仍返回旧内容并标 `resolution=EXPLICIT`；边界 T==as_of_date 生效 |
| AC-04 | 权威等级与导入身份：导入 MANUAL_SEED/PUBLIC_POC；PUBLIC_POC 缺 sourceName；CLI 与 JSON 同名字段冲突；尝试不带 licenseRef 的 LICENSED_OFFICIAL；请求里伪造 isOfficial | 非授权数据 `isOfficial=false`、`authority` 正确、API 带 `licenseNote/sourceName`；PUBLIC_POC 缺 sourceName → 退出1 `MISSING_FIELD:sourceName`；CLI/JSON 冲突 → 退出1 `IDENTITY_FIELD_CONFLICT:<field>` 且不写行（不做静默覆盖）；LICENSED_OFFICIAL 无 licenseRef 拒绝且无快照写入；任何请求不能把 authority 改为官方；`capturedAt/asOfDate` 可查 |
| AC-05 | 多根递归树：新增参考快照；`tree` 缺省/带 asOf/snapshotId；构造孤儿带子节点/无根纯环/根可达环分支 | 缺省显示 2 根 11 节点、递归 3 层、`nodeKey` 全唯一、医药子树 7/79；不可达节点全进扁平 `orphans[]` 不丢（无 children/subtreeMemberCount）；每个环分量有对象 warning `{code:'INDUSTRY_TREE_CYCLE',nodeKeys}`；`warnings` 非 string[]；孤儿/环节点 members → 1000 `INDUSTRY_CODE_NOT_REACHABLE`；导入环/孤儿/重复 code 被拒且无半快照 |
| AC-06 | 旧接口与 7/79/3 基线：改前/改后行与接口对照 | 旧 `/quant/industries` 7 行、`/quant/industry/members?industryCode=SW21-MED` 79 行、`/quant/metrics` 9、`/quant/rules` 3、`quant_metric_value` 1422 行与 checksum 不变；旧规则运行/看板结果不变 |
| AC-07 | DatasetVersion 构建（如 `--as-of 2026-12-25 --from 2026-01-05`）：Spark 作业 + API + SQL 对拍 | 生成 PUBLISHED 版本（PASS 或 WARN + 明示）；组件行数 = SQL 计数（STOCK bar/日历/指数）；checksum 复算一致；coverage 每个开市日一行、计数对平；`data_quality_result` 规则行齐全（status 正确）；`data_lineage` 3 类边与 run 边存在；attempt SUCCESS、`output_snapshot_id` / metrics 可见；GET 详情/覆盖可查 |
| AC-08 | 复用与修订：同参数再跑；隔离夹具改一条 bar/pre_close 后同 asOf 重跑 | 同输入（checksum/checksum_version/engine_version/日期范围均相同）：返回同 datasetVersionId、`reused=true`、不新增 version/组件/覆盖/质量/lineage 行、旧行字节与 `data_quality_result.as_of` 不变（只新增 attempt 与 run 头更新）；改数据：checksum 变 → 新 `version_no`/新 ID、`supersedes` 指旧，旧 PUBLISHED 行/组件/覆盖不改；旧版本仍可读；attempt 历史保留 |
| AC-09 | 数据质量门：隔离夹具制造无 bar 交易日 / 非法 OHLC / 日历缺失 | `RESEARCH_DAILY_HAS_BARS` 或 `RESEARCH_FIELD_VALID` HIGH FAIL → dataset status=FAILED、attempt FAILED `QUALITY_GATE_FAILED`、退出 1；quality 行有 failedCount/detail；旧 version 不变；universe/因子请求拒绝 `DATASET_VERSION_NOT_PUBLISHED`；不写半成品 |
| AC-10 | 全市场 universe：`universeKind=ALL_A_SHARE, asOfDate=2026-12-25, datasetVersionId=<对应>`（默认 requireBarOnT=true） | codeCount=5215（当前快照 SQL 对拍；非阈值）；baseCount=5223、excludedCount=8、排除摘要 `NO_BAR_ON_T=8`；limitations 含 `SURVIVORSHIP_BIAS_RISK` 等；checksum 稳定；items 真实分页、total=codeCount；同请求复用同 ID |
| AC-11 | 行业 universe：`INDUSTRY, SW21-MED, asOf 2026-12-25, datasetVersionId`；后续修改行业快照再查旧快照 | codeCount=79（与 AC-01 成员一致）；items 与成员一致；`industrySnapshotId` 为 12-23 旧种子；`UNIVERSE_ASOF_MISMATCH`（dataset asOf≠请求 asOf）拒绝；随后出现 12-26 新快照不影响旧 universe 的 79 条/checksum |
| AC-12 | 过滤与不支持项：夹具含无 bar、停牌、超阈值/不足 20 日；请求 `minListDays` | `requireBarOnT=false` 含无 bar、true 排除；`excludeTradeStatuses`、`markets`、`boards` 按表语义；`minAvgAmount20=5000万` 与手算一致（20 日全在 dataset 范围）；`minListDays`/未知键 → 1000 `UNSUPPORTED_FILTER:<key>` 不建快照；排除计数相加对平 |
| AC-13 | 因子目录与定义版本：迁移后 9 指标 + 显示扩展字段 + 版本历史 + 故意改 hash 不用新 version | 9 个 `v1` 行在 `quant_metric_version`（hash 可复算），`/quant/research/factors` 返回 dataSource/dependencies/minHistoryBars/definitionHash；`GET .../versions` 可见；批次记录精确 `metricVersion/definitionHash`；版本不匹配/缺失 → 1000 `METRIC_VERSION_NOT_FOUND`，不静默用当前定义 |
| AC-14 | FactorBatch 复算（79 universe × 9 metrics @2026-12-25，dataset 覆盖足够）；含短历史 parity 夹具 | 9 个 SUCCESS 批，每批 universeSize=79、valueCount=79、共 711 个值；抽查 MA20/ROC20/RSI14/AMT20 与独立 SQL/手算一致（6 位）；legacy parity **只比较 legacy 输出且 batch=OK 的值**，legacy 缺 key 的短历史夹具中 batch 必须为 MISSING/INVALID（不把 null 当值比较）；coverage=1；旧 `quant_metric_value` 1422 行不变；`/quant/metrics/values` 行为不变；T 前数据变化不影响已存批 |
| AC-15 | 缺失/异常：夹具含历史不足、T 无 bar、T close 空/≤0、异常值（稳健 z>8） | 每个 universe 代码仍一行：`MISSING`/`INVALID` 有 reasonCode 且 value=null（不是 0）；`value_count+missing_count+invalid_count=universe_size`；`missingReasons` 与行聚合一致；异常仅 `EXTREME_ROBUST_Z` 标记、原值未改，MAD=0 或 n<5 不标；stats 可查 |
| AC-16 | FactorBatch 幂等/不可变/失败回滚：同请求重复；换 engineVersion 或 universe；模拟中途失败 | 同请求返回已有 SUCCESS 批 `reused=true`、值行不重复、旧批不变；不同 universe/engine/dataset 产生新批；失败批 FAILED 无 value 行、错误可见；未知 metric 1000；universe > 上限（config 1000）→ `FACTOR_BATCH_TOO_LARGE`；`tradeDate` 不接受客户端覆盖 |
| AC-17 | 指数基准：目录 8 个 + `IDX-000300` 序列（dataset 范围内） | 目录含 8 指数 + 行业等权方法 + `isPoc=true`；000300 dailyReturn 与 `close_t/close_prev−1` 手算一致；首日无前值 → null/`NO_PREV_CLOSE`；无当日 bar → null/`NO_INDEX_BAR`；不补假日期；区间外/未发布 dataset 拒绝 |
| AC-18 | 行业等权：小夹具跨两个行业快照生效日；含停牌/pre_close 空/无 bar 成员 | 每个 t 使用 `as_of_date ≤ t` 的最新生效快照；dailyReturn = 合格成员 `close/pre_close−1` 均值（12 位/展示精度），合格成员才计入；返回 eligibleCount/subtreeMemberCount/coverageRatio/industrySnapshotId；无快照→null+`INDUSTRY_SNAPSHOT_NOT_AVAILABLE`；无合格→null+`NO_ELIGIBLE_MEMBER`；未来快照不参与 |
| AC-19 | 权限/只读/写边界：无 QUANT_VIEW 调 GET；无 QUANT_MANAGE 调 POST；缺 X-User-Name 调 POST；读写前后旧业务表 checksum | 无权限→`resultCode=1,errorCode=1000` 文案含所需权限；写缺操作人拒绝；有效写成功并 `audit_log` 镜像；GET 前后全表 checksum 不变；只新增白名单表行；不写 trade/entry/audit_finding/risk_alert/data_snapshot/market_* |
| AC-20 | 迁移/运维/健康/E2E 回归：迁移连续两遍；无新数据时 healthcheck；FE-7 真实只读 E2E | 迁移两遍无错、旧数据/旧接口 7/79/3 不变；`research-ops.sh` 参数/锁/失败退出码符合（2/3/1）、status 可读账本；healthcheck 无数据只 WARN 不 FAIL、FAILED 最新构建会 FAIL、RUNNING 过期能发现；E2E 全根递归 2 根/11 节点/医药 79/规则 3/指标 9 与看板回归通过、无 console/page error、无写请求、无下游直连；仍 17 容器；doc-lint 0 error（INDEX 未登记 warning 由 Lead 收口）；ci-local 通过 |

---

## 十四、作业、调度、运维与健康（概要）

- **作业/命令（拟 `scripts/research-ops.sh`；Python 逻辑在 `scripts/research_ops.py`，沿用 B3 风格）：**
  - `dataset-build --as-of T [--from D] [--triggered-by]` → Spark `ResearchDatasetBuildJob`（`spark-job` profile、`local[2]`、JDK17、`--conf spark.sql.session.timeZone=Asia/Shanghai`）；退出码 0=SUCCESS/复用，1=FAILED（含质量门），2=参数错，3=锁冲突；日志/账本/API 三处可查；不自动重试。
  - `industry-import --file <json> --standard SW2021 --as-of D --authority MANUAL_SEED|LICENSED_OFFICIAL|PUBLIC_POC --source-name ... [--source-url ... --license-ref ... --license-note ... --source-file-hash ... --note ... --triggered-by ...]`：本地文件→校验→事务写快照（同 checksum 复用）；失败退出 1/2，无半快照。**不联网抓取**。
  - `status [--as-of T]`：只读查询最近 dataset/行业快照/factor 批/账本；无写。
- **调度**：PHASE3-07 **无内建调度器**；手工/宿主调用；建议日序（交给 PHASE3-10 A3）：采集完成后 → `dataset-build --as-of T`（当日 T 有完整日线/日历）→ 需要时调 universe/factor API → benchmark 读接口按需算。A3 调用同一命令/接口，不直接写本阶段表；A3 需要自行记录外层运行与重试策略。
- **锁/并发/孤儿**：dataset-build 用 MySQL 命名锁 `hakira:research:dataset:<yyyy-MM-dd>`（≤64 字符）在独立连接全程持有（同 B3）；冲突退出 3 不建 attempt；持锁后把本 pipeline+date 的旧 RUNNING attempt 置 FAILED `ORPHANED_ATTEMPT` 再建新 attempt；旧 attempt 其余不变。universe 创建靠 checksum 唯一键 + 事务；factor 批在计算完成后的写事务里 `SELECT ... FOR UPDATE` 锁定 universe 行再查已有 SUCCESS/写批+值+lineage+audit，防重复；不跨长事务持有数据库锁。
- **健康检查（`scripts/docker-healthcheck.py`，只读）**：新增 `GET /quant/research/overview`（可能 404 时只 WARN）；表存在/最新 dataset 构建 attempt FAILED（对最近应有日期）→ FAIL；RUNNING 超过 30 分钟（或孤儿）→ FAIL/WARN；仅非官方行业快照 → WARN（文案含「非官方/人工种子」）；无研究数据 → WARN 不 FAIL；新接口/旧检查不互相阻断；容器数仍 17；健康检查不写库、不重试、不修数。
- **配置/部署**：不加容器/主题/新权限；`application.yml` 新增只读上限 `quant.research.factor-batch.max-universe-size=1000`（如需要可配置），`research-ops.sh` 复用既有 `MYSQL_*`/`HAKIRA_DB_NAME`/`SPARK_JOB_SERVICE` 环境变量；不改 compose 服务数。
- **回退**：停用 `research-ops.sh` 与 FE-7 新页面即可停止新增；旧表/旧接口/旧 E2E 仍可用；新表不自动 DROP（需用户确认备份后人工清理）；`quant_metric` 扩列向后兼容（旧 SQL 不选新列）。

---

## 十五、实施顺序、依赖与三周拆分（W9–W11）

**前置/依赖**：PHASE3-02（B0）的账本/质量/血缘/快照语义；PHASE3-05（B3-lite）的 Spark/profile/锁/attempt 模式；PHASE3-06 不阻塞。FE-7（Kimi）依赖本设计 API 契约。官方数据授权/条款是 Track B 的外部前置。

| 步 | 工作 | 依赖 | 可并行/产出 |
|---|---|---|---|
| 1 | 迁移+种子：12 新表、`quant_metric` 扩列、9 v1 定义版本、回填旧 2026-12-23 快照、多根参考快照 D12、基准目录 | Lead 分配迁移文件名；详细设计 v1.0 通过 | AC-01~06 基础；可与 2/3 并行 |
| 2 | 行业解析/树/成员 API + 纯函数（resolver/tree builder）+ 测试；FE `QuantCatalog` 改造（Kimi） | 1 | AC-01~05；多语言/多根/孤儿/无回落 |
| 3 | DatasetVersion：Spark 作业、checksum/覆盖/质量/血缘/账本、读 API | 1；B0/B3 共享表 | AC-07~09；与 4/5 可部分并行 |
| 4 | UniverseSnapshot：过滤引擎、校验、冻结 API、items/详情读 | 1、3（dataset id） | AC-10~12 |
| 5 | 因子目录扩列/版本 API；共享因子引擎；FactorBatch+FactorValue+coverage/anomaly+复用；读 API | 1、4 | AC-13~16 |
| 6 | 基准目录 API + 指数序列 + 行业等权序列 | 1、2、3 | AC-17~18 |
| 7 | ops 脚本/锁/账本/status、healthcheck 增量、E2E 更新、权限/审计、全量 AC 回归 | 1–6 | AC-19~20 |
| 8 | 文档收口（API-DOCUMENT/OpenAPI/typegen/INDEX/ROADMAP/ARCH/测试报告由 Lead/Kimi） | 7 | 阶段验收 |

**三周排布建议（高风险，留 W17–W20 数据核对缓冲）：**

- **W9（02-22～02-26）**：设计评审/冻结；迁移+种子+快照回填；行业解析/树 API + 单测；FE 树改造与 E2E 规划；数据集 Spark 骨架/checksum 规范；尽快确认 Track B 授权/条款（不阻塞）。
- **W10（03-01～03-05）**：DatasetVersion 构建+覆盖/质量/血缘+API；UniverseSnapshot API/过滤；因子目录扩展/version 回填；FactorBatch 引擎与值/覆盖/异常；基准序列；对应单测/SQL 断言。
- **W11（03-08～03-12）**：ops/锁/账本/healthcheck、权限/审计、E2E 多根更新、全 AC 回归、缺陷修复、设计评审收口；官方授权到货则导入并验收，否则明确未验/顺延 W17–W20；**不把人工种子宣称成官方**。

**可先做（不依赖授权）：** 1、2、3、4、5、6、7 全部底座与测试；多根参考种子（D12）。**依赖外部授权：** 官方申万 2021 全行业层级/成分导入、官方口径验收。**若三周内做不完（缩小）**：先保 AC-01~06、AC-07（一个小窗口）、AC-10/11、AC-13/14、AC-17/18、AC-19/20 核心；全市场批性能/官方导入/完整 FE-7 页面按阶段计划移到 3-08/FE-7 后续，不降质量门/不造数据。

---

## 十六、风险、未验与待确认

### 16.1 风险与缓解

| 风险 | 影响 | 缓解/边界 |
|---|---|---|
| 官方行业数据授权未拿到 / 条款不清 | 无法交付「官方全行业成分」与正式官方结论 | 模型、导入、标签先做；默认人工种子并显式非官方；Track B 待授权，W17–W20 缓冲；不付费不私自爬取、不伪造历史 |
| 公开 POC 只有当前成分、无历史 as-of；接口变化/限流 | 不能做「历史时点行业」；POC 可用性无 SLA | 不把 POC 当前成分回溯历史；快照自首次捕获起积累；POC 仅非官方核对；失败明确、记录来源/时间 |
| `market_instrument.list_date/delist_date` 全 NULL、无退市标的 | 全市场/全行业研究存在幸存者偏差；上市天数/ST 过滤无法做 | 不支持 `minListDays` 等，请求显式拒绝；`limitations_json` 明示；报告/回测须展示；后续补数据（数据采集/授权）再扩展 |
| `market_daily_bar` 可变、无 `visible_at`；构建与采集并发 | DatasetVersion 非物理快照，旧输入修订后不可复算；构建可能读到半日数据 | 构建后置采集完成；质量规则（每日有 bar、字段合法、覆盖骤降）门禁；checksum 记录/复核，修订→新版本不覆盖；不承诺时间旅行；未验写明 |
| 因子批 Java 引擎性能/一致性 | 全市场大 universe 性能未验；与未来 Spark 实现可能漂移 | v1 上限 1000 + 明确 3-08 扩展；共享公式/定义的 `metric_version/definition_hash` 单一来源；批次值不可变、可复算校验；不把 v1 性能当全市场规模承诺 |
| 三周排期紧 + FE/授权依赖 | 质量或范围被迫缩水 | 先 Track A 底座；AC/范围可验收拆分；W17–W20 缓冲；不把未验证/未授权写成完成 |
| 新表/迁移与并行任务文件编号冲突 | 迁移/目录/门禁混乱 | 文件名由 Lead 统一分配（phase44 为拟）；只新增表/扩列，旧表不动；migration 幂等并登记 db-init/目录约定 |
| E2E 多根种子争议 | 加银行分支被误当官方数据 | 明确 `MANUAL_SEED`/非官方/`licenseNote`；旧 7/79 快照保留；E2E 单独断言；可选临时夹具方案（待确认） |
| 指标定义被直接改库绕过版本表 | 批次定义不可复现 | 运行期只读 `quant_metric_version`；batch 记录 definition_hash；无版本行则失败；变更流程文档化 |
| healthcheck 依赖新数据 | 无数据环境误报 | 无研究数据仅 WARN；不阻断旧检查/17 容器；FAIL 只对真实失败/陈旧 RUNNING |

### 16.2 未验 / 必须后续取证

- 官方申万 2021 行业分类/成分的真实授权、历史覆盖范围、再分发条款、下载文件与 `as_of` 语义——**未验**（本轮不联网取数、不付费）。
- 全市场全历史 DatasetVersion 构建耗时/存储/校验和复算性能——**未验**（设计只给小窗口 AC；需在实现/验收阶段实测，期间用 W17–W20 数据核对）。
- 全市场 5000×9 因子 Java 批性能与内存——**未验**；明确 cap 1000，全市场交 3-08。
- 行业等权/指数基准与 3-08 回测口径的最终一致性（费用/分红/停牌可交易处理）——**未验**；本阶段只定义研究参考日收益序列。
- 公开 POC 数据源可用性/字段稳定性/速率限制——**未验**；不付费、不做 SLA。
- 真实 FE-7 页面（Kimi）与 E2E 的最终断言/截图——**未验**；本轮只给契约与 E2E 改造要求。
- 多根参考快照（D12）是否保留在 dev——**待 Lead 确认**（默认推荐；若不认可改临时夹具）。

### 16.3 待确认（默认按本设计，不阻塞评审）

1. 多根参考种子快照 `SW2021 @ 2026-12-26`（非官方手工种子 + 银行分支）保留为 dev 参考/E2E 数据，还是改测试前临时导入并清理？（默认：保留，标非官方）
2. 未授权前是否绝对不使用公开 POC 的行业层级/成分（默认：不用作行业快照，只人工核对）；若用户同意 POC 快照，仍标 `PUBLIC_POC` 非官方。
3. 「全市场」默认口径：`ALL_A_SHARE = STOCK`（SSE+SZSE，现无 BSE 数据），默认 `requireBarOnT=true`（2026-12-25 为 5215 只）；未上市/退市/ST 无法筛（受限说明）。是否接受？
4. DatasetVersion 默认 `--from`（建议 2018-01-02 全历史；验收用小窗口；实现后测性能）与是否允许只建近 N 年。
5. FactorBatch v1 上限 1000、只做 Java 引擎、9 个既有指标；全市场批量/验证交 3-08；是否认可？
6. 基准默认/输出：8 指数 + 行业等权方法都提供；3-08 回测默认基准另定（000300/行业等权）；本阶段不决定「有效」标准。
7. 旧 `/quant/industries`、`/quant/industry/members`、`/quant/metrics*` 暂时保持读旧表作为兼容（不改为读新快照）；是否同意后续单独迁移。
8. 迁移文件名/编号（`phase44_research_data_foundation.sql` 为拟）由 Lead 分配；测试报告/INDEX/ROADMAP/API-DOCUMENT 更新由 Lead/Kimi 收口。

---

## 十七、变更记录

| 版本 | 日期 | 变更 |
|---|---|---|
| v1.0 | 2026-12-27 | 首版（A4/R1 研究数据底座）：范围/非范围、现状与缺口、数据源与授权、时点行业快照与解析、多根树、DatasetVersion/覆盖/质量/血缘、UniverseSnapshot、因子目录与 FactorBatch、基准/行业等权、表/迁移/权限/API/ops/health、FE-7 契约、AC-01~20、三周拆分与未验 |
| v1.1 | 2026-12-27 | 处理 Lead 独立评审 REQUEST_CHANGES：Dataset 复用统一零写入并补 checksum_version/engine_version/范围条件与 AC-08/不变量；行业树全图 SCC+可达性（孤儿子树/无根纯环/环下游全部入 orphans + 每环 warning）；industry-import CLI/JSON 冲突即失败 + `sourceName` 对 PUBLIC_POC 也必填；Universe 新增 `frozen_at`/`frozenAt`；capturedAt 晚于 T 的 warning；legacy parity 只比较 OK 值并加短历史夹具；`quant_metric` 扩列动态幂等 SQL；未验照实（不新增范围） |
| v1.2 | 2026-12-27 | 处理 Lead focused review 新阻断：warnings 统一为对象数组 `IndustryWarning[]`（`capturedAfterAsOf` boolean 与 `{code:'INDUSTRY_SNAPSHOT_CAPTURED_AFTER_ASOF',capturedAt}` 对象并存，非 string[]）；`orphans` 独立扁平 `IndustryOrphanNode[]`（无 children/subtreeMemberCount），`roots/children` 为 `IndustryTreeNode[]`；同步 D3/§4.3/§4.5/§12.1、API/TS/FE/AC-03/05 与测试；resolveMembers 统一 reachable/环过滤（不可达 → 1000 `INDUSTRY_CODE_NOT_REACHABLE`）；新增序列化/TS 契约测试 |
