# PHASE3-11 三期总验收 — 设计文档

> **文档 ID：** DOC-PHASE3-11-DESIGN
> **版本：** v1.0 · 2026-12-27
> **阶段：** PHASE3-11 · 三期总验收（含 4 周缓冲）
> **状态：** 🚧 进行中（预审方案落盘；待用户验收，未签收）
> **维护人：** hakira
> **上游：** [第三期阶段步骤与排期 — 设计](THIRD-PHASE-STAGE-PLAN-DESIGN.md) · [第三期量化研究分析与大数据平台 — 总体设计](QUANT-RESEARCH-SYSTEM-OVERALL-DESIGN.md) · [三期 B 大数据与实时智能 — 设计](BIG-DATA-REALTIME-INTELLIGENCE-DESIGN.md) · [ROADMAP](../../requirements/ROADMAP.md) · [INDEX](../../INDEX.md)
> **关联：** [PHASE3-11 详细设计](../../detailed-design/phase3/PHASE3-11-THIRD-PHASE-ACCEPTANCE-DETAILED-DESIGN.md) · [PHASE3-11 预审报告](../../test/phase3/PHASE3-11-THIRD-PHASE-ACCEPTANCE-TEST-REPORT.md) · [ARCHITECTURE](../ARCHITECTURE.md) · [文档规范](../../conventions/DOCUMENTATION-STANDARDS.md)

> **本轮性质：** 三期总验收的预审方案。**不新增业务功能**，只新增本设计、配套详细设计与预审报告三份文档；不改代码、既有阶段设计、INDEX、ARCHITECTURE、ROADMAP，不 commit。用户验收结论只能由用户作出；本套文档不写「验收通过」或「正式签收」。

---

## 一、目的与边界

PHASE3-11 是三期最后一项，只做验收与收口，不新增功能。本阶段要回答三个问题：

1. PHASE3-01～PHASE3-10 的交付是否齐全、可追溯，`ci-local` / `doc-lint` / `healthcheck` / `chain verify` 等基本门禁是否通过；
2. [总体设计](QUANT-RESEARCH-SYSTEM-OVERALL-DESIGN.md) §1.5 的五条产品终局判据是否有直接证据，未验与缺口是否如实登记；
3. 用户是否可以据此决定签收、带边界签收、退回补证或暂缓。

**边界：**

- 验收只读；不改业务代码、既有设计、索引和数据，不做新的业务写操作（写路径验收需用户单独授权）；
- 不重开已验收的 PHASE2（2026-12-24）结论，不回写历史凭证、历史数据与旧区块；
- 不以验收名义新增功能、补数据、降低样本门槛或把 `EXPLORATORY` 改称「验证通过」；
- 验收通过不等于生产就绪，也不代表任何策略有效或盈利；
- 本设计、详细设计与预审报告不是用户签收单；用户验收记录由 Lead 在用户决定后按规范收口。

## 二、验收对象

对象为 PHASE3-01～PHASE3-10 的三件套（设计、详细设计、测试报告）、实现 review 结论与当前运行证据。各阶段三件套均已在 [INDEX](../../INDEX.md) 登记（PHASE3-11 三份新文档待 Lead 收口登记）；独立实现 review 均为 **APPROVE**（详见各测试报告头部与 §四），但**各阶段至今仍是「待用户验收」**，没有一项已被用户正式签收。

| 阶段 | 主题 | 设计 / 详细设计 | 测试报告 | 记录的实现 review |
|---|---|---|---|---|
| PHASE3-01 | 模拟执行口径统一（A1） | [设计](PHASE3-01-SIM-EXECUTION-CONVENTION-DESIGN.md)（v1.2）· [详设](../../detailed-design/phase3/PHASE3-01-SIM-EXECUTION-CONVENTION-DETAILED-DESIGN.md)（v1.1） | [测试报告](../../test/phase3/PHASE3-01-SIM-EXECUTION-CONVENTION-TEST-REPORT.md) | trade-reviewer APPROVE（1 blocking 已修） |
| PHASE3-02 | 数据与流批平台底座（B0） | [设计](PHASE3-02-DATA-STREAM-BATCH-PLATFORM-DESIGN.md)（v1.4）· [详设](../../detailed-design/phase3/PHASE3-02-DATA-STREAM-BATCH-PLATFORM-DETAILED-DESIGN.md)（v1.4） | [测试报告](../../test/phase3/PHASE3-02-DATA-STREAM-BATCH-PLATFORM-TEST-REPORT.md) | b0-reviewer APPROVE |
| PHASE3-03 | 实时账簿风控与交易流水复核（B1） | [设计](PHASE3-03-REALTIME-LEDGER-RISK-TRADE-REVIEW-DESIGN.md)（v1.4）· [详设](../../detailed-design/phase3/PHASE3-03-REALTIME-LEDGER-RISK-TRADE-REVIEW-DETAILED-DESIGN.md)（v1.4） | [测试报告](../../test/phase3/PHASE3-03-REALTIME-LEDGER-RISK-TRADE-REVIEW-TEST-REPORT.md) | b0-reviewer APPROVE |
| PHASE3-04 | 持仓/关注行情与官方公告事件中心（B2） | [设计](PHASE3-04-WATCHLIST-MARKET-ANNOUNCEMENT-DESIGN.md)（v1.2）· [详设](../../detailed-design/phase3/PHASE3-04-WATCHLIST-MARKET-ANNOUNCEMENT-DETAILED-DESIGN.md)（v1.2） | [测试报告](../../test/phase3/PHASE3-04-WATCHLIST-MARKET-ANNOUNCEMENT-TEST-REPORT.md) | b0-reviewer APPROVE（4 blocking 已关） |
| PHASE3-05 | 日终规模化底座（B3-lite） | [设计](PHASE3-05-DAILY-AUDIT-QUALITY-RECONCILE-DESIGN.md)（v1.1）· [详设](../../detailed-design/phase3/PHASE3-05-DAILY-AUDIT-QUALITY-RECONCILE-DETAILED-DESIGN.md)（v1.1） | [测试报告](../../test/phase3/PHASE3-05-DAILY-AUDIT-QUALITY-RECONCILE-TEST-REPORT.md) | b0-reviewer APPROVE |
| PHASE3-06 | 决策闭环 2.0（A2） | [设计](PHASE3-06-DECISION-CLOSURE-2.0-DESIGN.md)（v1.2）· [详设](../../detailed-design/phase3/PHASE3-06-DECISION-CLOSURE-2.0-DETAILED-DESIGN.md)（v1.2） | [测试报告](../../test/phase3/PHASE3-06-DECISION-CLOSURE-2.0-TEST-REPORT.md) | b0-reviewer APPROVE（3 blocking 已关） |
| PHASE3-07 | 研究数据底座（A4/R1） | [设计](PHASE3-07-RESEARCH-DATA-FOUNDATION-DESIGN.md)（v1.2）· [详设](../../detailed-design/phase3/PHASE3-07-RESEARCH-DATA-FOUNDATION-DETAILED-DESIGN.md)（v1.2） | [测试报告](../../test/phase3/PHASE3-07-RESEARCH-DATA-FOUNDATION-TEST-REPORT.md) | b0-reviewer APPROVE（2 blocking 已关） |
| PHASE3-08 | 因子验证、回测、全市场批与实验预登记（R2/B3-scale） | [设计](PHASE3-08-FACTOR-VALIDATION-BACKTEST-EXPERIMENT-DESIGN.md)（v1.3）· [详设](../../detailed-design/phase3/PHASE3-08-FACTOR-VALIDATION-BACKTEST-EXPERIMENT-DETAILED-DESIGN.md)（v1.3） | [测试报告](../../test/phase3/PHASE3-08-FACTOR-VALIDATION-BACKTEST-EXPERIMENT-TEST-REPORT.md) | b0-reviewer APPROVE（1 blocking 已修） |
| PHASE3-09 | 评估标准与评估报告（R3） | [设计](PHASE3-09-EVALUATION-STANDARD-REPORT-DESIGN.md)（v1.1）· [详设](../../detailed-design/phase3/PHASE3-09-EVALUATION-STANDARD-REPORT-DETAILED-DESIGN.md)（v1.1） | [测试报告](../../test/phase3/PHASE3-09-EVALUATION-STANDARD-REPORT-TEST-REPORT.md) | b0-reviewer APPROVE（3 blocking 已关） |
| PHASE3-10 | 自动化日跑与全链复现（A3） | [设计](PHASE3-10-AUTOMATED-DAILY-RUN-FULL-CHAIN-REPLAY-DESIGN.md)（v1.2）· [详设](../../detailed-design/phase3/PHASE3-10-AUTOMATED-DAILY-RUN-FULL-CHAIN-REPLAY-DETAILED-DESIGN.md)（v1.2） | [测试报告](../../test/phase3/PHASE3-10-AUTOMATED-DAILY-RUN-FULL-CHAIN-REPLAY-TEST-REPORT.md) | b0-reviewer APPROVE（3 blocking 已关） |

范围分组（按阶段计划）：A1 / A2 / A3、B0–B3、R1–R3；其中 B3-scale 在 PHASE3-08 承接，本表保留阶段编号，不另设编号。

## 三、判定口径

| 结论 | 含义 |
|---|---|
| **PASS** | 关键断言有直接运行证据或可复跑测试证据；文档、命令、结果可互相印证 |
| **PARTIAL** | 部分有运行/测试证据，仍有未验子项或仅单测证据覆盖；不得写成完全通过 |
| **NOT VERIFIED** | 没有端到端直接证据（可能只有代码、设计或单测） |
| **待用户决定** | 事实已清，是否接受为已知边界或要求补证由用户决定 |

- **阻断**（验收前必须关闭，或由用户明确书面接受）：硬门禁失败；证据与声明矛盾；核心交付缺失且未获用户暂缓/接受；核心旅程无法重放；接口/文档 SSOT 断链；风险无归属。
- 判定用语只用「阻断 / 高 / 中 / 低」。PASS 必须有证据；没有直接证据的不得记 PASS；不得将 `EXPLORATORY` 或样本不足写成「验证通过」。
- 证据分四类：运行证据（只读命令/DB/API，记录时间）、测试证据（命令与 Surefire/unittest 统计）、文档证据（三件套/索引/登记）、审核证据（独立 review 结论与 blocking 关闭记录）。
- 本项目当前日期为 2026-12-27，W1 尚未开始（按阶段计划 W1=2026-12-28），真实评估样本尚未到 W20；**G6 允许 `EXPLORATORY`**。样本不足本身不构成「策略无效」，也不构成验收失败；但不能据此声称「策略有效」或「验证通过」。

## 四、验收进入条件与硬门禁

### 4.1 进入条件

1. PHASE3-01～10 的实现、独立实现 review、测试报告、迁移与部署记录已落盘；
2. 本轮不改业务代码与既有设计；验收方案与详细设计已落盘（本套三份）；
3. 固定基线：分支 `release-202612-quantTrading`，HEAD `8b8e036762e7ca0be48a83473c34c3e5a7852339`（2026-12-27 预审时）；后续复跑必须以实际 HEAD 为准并在报告中记录；
4. 只读证据采集；写路径/写数据必须另行获得用户授权。

### 4.2 硬门禁

| 门禁 | 检查 | 通过判据 |
|---|---|---|
| G-01 | 文档三件套与链接 | PHASE3-01～10 设计/详设/测试报告均存在；INDEX 有登记；PHASE3-11 三份待 Lead 登记 |
| G-02 | 文档规范 | `bash scripts/doc-lint.sh` → 0 error；warning 逐条说明与归属 |
| G-03 | 编译与单测 | `bash scripts/ci-local.sh` 退出码 0；`BUILD/TEST OK`；`CI LOCAL PASSED`；只读冒烟 `SMOKE PASSED`（不执行 `--with-write`） |
| G-04 | 部署健康 | `python3 scripts/docker-healthcheck.py` 退出码 0；近 10 分钟 ERROR/Exception 为 0；WARN 逐条记录 |
| G-05 | 容器 | `docker compose ls` → `hakira-cloud-project running(17)`；`docker compose ps` 17 服务 running |
| G-06 | 实时链路 | B0/B1/B2 三个 LIVE Flink 作业 RUNNING；checkpoint 新鲜（age ≤ 300s）；run ledger 与心跳新鲜 |
| G-07 | 链 | `GET /chain/verify` → valid=true；chainValid=true；mismatchedVouchers/mismatchedAudit/mismatchedPeriods 均为 0；unanchoredVouchers=0 |
| G-08 | 数据基线 | `quant_industry_node 7 / member 79 / quant_rule 3 / quant_metric 9` 不变；历史 `quant_metric_value 1422`（12-18/12-22 各 711）不变，A3 合法新增 2026-12-25 的 711 后总 **2133**；phase39～47 已应用且旧数据未回填；无未解释差异 |
| G-09 | 变更边界 | 验收轮只新增三份 PHASE3-11 文档；不改代码、既有设计、INDEX/ARCH/ROADMAP；不 commit |
| G-10 | 阶段 review | PHASE3-01～10 独立实现 review APPROVE；blocking 已关闭并在测试报告留痕 |
| G-11 | 证据纪律 | 每个 PASS 有可复跑命令/时间/输出；未验不写成通过；样本不足写 `EXPLORATORY`/`INSUFFICIENT`；不造假数据 |
| G-12 | 用户决定 | 总验收结论由用户作出；未签前文档只写「预审」「待用户验收」 |

**门禁失败的处理：** 任一门禁为「阻断」→ 不得提交「全部通过」结论；可如实列为阻断项并给出责任人与关闭条件，由 Lead 收口、用户决定接受或暂缓。

### 4.3 退出标准

1. 三轮证据链闭合：PHASE3-01～10 各自测试报告的 AC 矩阵与已知缺口均有归属，没有「未验却写 PASS」；
2. 硬门禁全部有本轮（或复跑）时间戳；任何 PARTIAL/NOT VERIFIED 都显式列出；
3. 五条产品终局判据逐条有证据/缺口与预审判定（见 §五）；
4. 全链回放/链校验有实际结果；A3 仅 BACKFILL 6-stage 已跑、NORMAL 11-stage/真实 trade-entry 未跑时记为阻断/待用户决定，不得隐去；
5. 三件套与 INDEX/ARCHITECTURE/ROADMAP 收口（Lead 负责；本轮不越权改）；
6. 遗留事项有成文的后续归属；不改 PHASE2 已验收结论；
7. 用户完成验收决定并留痕后，才可把 PHASE3-11 标为完成；未签前保持「待用户验收」。

## 五、五条产品终局判据矩阵

依据 [总体设计](QUANT-RESEARCH-SYSTEM-OVERALL-DESIGN.md) §1.5；每条须有直接证据才可判通过。**当前预审结果见 [预审报告 §五](../../test/phase3/PHASE3-11-THIRD-PHASE-ACCEPTANCE-TEST-REPORT.md)，本表只固定验收要求与判定口径。**

| # | 产品终局判据 | 所需证据 | 不满足时的处理 |
|---|---|---|---|
| 判据 1 | 任何正式结论都可复核（另一授权用户能看懂并重新验证，不靠原作者手工补脚本） | 至少一份可点开、可复算的正式/评估报告（报告 hash、样本 digest、输入版本、指标口径）；只读 API/导出可读；他人按文档命令复算一致 | 无报告 → 记未验（不得称已达）；报告可读但样本不足 → `EXPLORATORY`，不等于正式结论 |
| 判据 2 | 任何正式决策都有完整证据链；尚未执行时明确告诉用户下一步，不只报错 | Decision 360 可读；review-precheck 对无关联/未执行返回 `NOT_READY`/`NO_LINKED_ORDERS` 等下一步；decision→order→fill→review 显式关联；旧数据只读兼容 | 只读旧例或仅单测 → PARTIAL；没有写链路 E2E 时如实列缺口 |
| 判据 3 | 「验证通过」有统一纪律：预登记、样本外、冻结样本门槛；允许无结论与负结论 | 预登记实验 `REGISTERED` 不可改；样本门槛冻结（如 minSamples=30）；验证 INSUFFICIENT；正式资格 F-01–F-08 与 `EXPLORATORY` 可实现且经测试；未达标不生成正式结论 | 机制具备但真实样本不足 → 如实记「机制通过、样本未达」；不降门槛、不把探索当正式 |
| 判据 4 | 高价值风险能被及时处置（分钟级发现，有负责人/时限/结果） | 告警—身份—负责人/时限—处置记录—关闭结果闭环；证据可查；时延/SLA 有样本；B1/B2 注入、去重、处置、复核、抑制、幂等有运行证据 | 仅单测或 SLA 样本 <20 → PARTIAL；不得只看告警数量 |
| 判据 5 | 用户能据此决定继续、调整或停止策略；依据是费后、样本外、足够样本，盈利不是承诺的验收条件 | 报告含费后/基准/超额/回撤/样本量；预登记停止规则；评估可追溯；`EXPLORATORY` 结论诚实；停止闸可验证 | 无真实报告/样本不足 → NOT VERIFIED；用户可接受 W20 时点状态并允许后续补验 |

## 六、证据清单

| 证据 ID | 证据 | 采集（详细设计章节） | 通过判据 |
|---|---|---|---|
| EV-01 | 范围与改动边界（git 状态、HEAD、三份新文档） | §三 S1、S10 | G-09 满足；仅三份新文档；不 commit |
| EV-02 | 三件套完整性、INDEX 登记、链接 | §三 S2 | G-01；Link 可打开；阶段编号各 3 份 |
| EV-03 | 独立实现 review 结论（PHASE3-01～10） | §三 S2 / 报告 §四 | G-10；APPROVE 或如实记未通过 |
| EV-04 | 本地 CI（编译、单测、只读冒烟、doc-lint） | §三 S3 | G-03；exit 0；SMOKE PASSED |
| EV-05 | 测试数（quant / spark / flink / trade / collector） | §三 S3 的 Surefire 统计 | 无 failure/error；总数与报告一致或差异有解释 |
| EV-06 | 文档规范 | §三 S2 | 0 error；warning 有归属 |
| EV-07 | 容器与部署健康 | §三 S4 | G-05、G-04 |
| EV-08 | 链校验 | §三 S5 | G-07 |
| EV-09 | Flink 三 LIVE 作业与 checkpoint | §三 S6 | G-06；checkpoint age ≤ 300s |
| EV-10 | DB 迁移与基线 | §三 S7 | G-08；7/79/3/9 与历史 1422 不变，A3 后 metric_value 2133（+711）；phase39～47 |
| EV-11 | B0 AC-01～21 矩阵与偏差 | 报告 §六；[B0 测试报告](../../test/phase3/PHASE3-02-DATA-STREAM-BATCH-PLATFORM-TEST-REPORT.md) | 汇总数与缺口如实；不把 NV 写 PASS |
| EV-12 | B1 AC-01～22 矩阵、处置 E2E、sourceEvents 修复 | 报告 §六；[B1 测试报告](../../test/phase3/PHASE3-03-REALTIME-LEDGER-RISK-TRADE-REVIEW-TEST-REPORT.md) | PASS/PARTIAL/NV 数一致；blocking 无遗留 |
| EV-13 | B2 AC-01～15 矩阵 | 报告 §六；[B2 测试报告](../../test/phase3/PHASE3-04-WATCHLIST-MARKET-ANNOUNCEMENT-TEST-REPORT.md) | 同上 |
| EV-14 | B3/A2/R1/R2 实际对象（数据集、因子、回测、实验、报告） | §三 S7、S8 | 关键对象存在且状态如实（INSUFFICIENT/REGISTERED/DESCRIPTIVE_ONLY） |
| EV-15 | R3 评估现状 | §三 S7、S8 | `quant_evaluation_report/sample` 计数、负例 smoke、样例时间限制如实 |
| EV-16 | A3 日跑与全链回放现状 | §三 S7、S8 | 真实 BACKFILL 6-stage + replay/lineage 已跑；NORMAL 11-stage/真实 trade-entry 未跑写阻断 |
| EV-17 | 数据授权与 POC 来源 | §三 S4、S8 | 官方授权未取得/`isOfficial=false`/POC 事实如实，不称呼正式实时 |
| EV-18 | 前端 FE-5/6/7 状态 | 报告 §七；[前端 README](../../frontend/README.md) | 按实际交付/暂缓记录；不称前端完成 |
| EV-19 | 既有 AC 未验项、环境事件与风险 | 报告 §六、§七 | 每项有归属（阻断/待用户决定/已知边界） |
| EV-20 | 用户验收记录 | 用户签收后由 Lead 收口 | 未签前只写待用户验收；验收结论归用户 |

## 七、验收组织与流程

1. **Lead** 固定 HEAD 与时间，确认本轮只读；
2. **验收代理（a8-acceptance）** 按 [详细设计](../../detailed-design/phase3/PHASE3-11-THIRD-PHASE-ACCEPTANCE-DETAILED-DESIGN.md) 采集证据并写 [预审报告](../../test/phase3/PHASE3-11-THIRD-PHASE-ACCEPTANCE-TEST-REPORT.md)；
3. 独立 review 的既有结论作为审核证据引用，不重新替 reviewer/tester 作结论；
4. 预审报告列「阻断 / 待收口 / 已知边界 / 待用户决定」；Lead 复核并关闭可立即关闭的文档收口项；
5. **用户** 决定：签收 / 带边界签收 / 补证后复验 / 暂缓。用户决定前不得把状态改为完成；
6. 用户决定后 Lead 更新 INDEX、ARCHITECTURE、ROADMAP/状态头并留痕；后续事项另列跟进，不塞入三期功能。

## 八、已知缺口与处置边界（预审基线）

以下为当前已知、在预审中再次确认的缺口；预审报告会给出证据与归属。**不由验收文档擅自宣布「已接受」。**

| 缺口 | 归属 | 预审处置 |
|---|---|---|
| A3（PHASE3-10）已跑通真实 pipeline + BACKFILL 6-stage + replay/lineage（Lead 23:39：P3_A3_ACCEPT_R16 / QDR-20261225-72c2b223 SUCCESS，replay valid，lineage 8/7）；**仍缺 NORMAL 11-stage 与真实 trade/entry 全链**（2026-12-27 非交易日/Clock 限制）、auto-confirm/stop 闸真实路径 | Lead / a7-architect（A3 实现） | **验收阻断（剩余）**：补 NORMAL 或由用户明确接受时点边界；不能称全链验收完成 |
| API-DOCUMENT 文档 SSOT（预审中已闭合） | Lead / API 文档维护 | 2026-12-27 23:36 已由 v3.39 更新为 **v3.40**，收录 PHASE3-09 5 端点与 PHASE3-10 17 端点；原文档阻断已关闭。OpenAPI/typegen 未更新，归前端暂缓边界 |
| R3 尚无真实评估报告：`quant_evaluation_report=0`、`sample=0`；登记日 2026-12-27，2026-12-27 前无合法 asOfDate，预计 2026-12-28 起 | 时间/样本；a6-architect 可补验 | 待用户决定：G6 允许 `EXPLORATORY`，可作为已知边界；不得称已生成正式结论 |
| 数据授权：行业快照 `isOfficial=false`（仅 MANUAL_SEED 人工种子，88/79 成员），未获官方申万授权；行情/公告为公开 POC | 用户/Lead | 以「非官方/未授权」标注为边界；不得用于正式结论；待授权后另起 |
| 前端：FE-5 A1 适配完成但未完成后续；FE-6 有 B0 只读切片；FE-7 仅设计；FE-5/FE-7 测试报告缺失（doc-lint WARN）；Kimi 额度已尽暂缓 | 用户/Lead（Kimi） | 待用户决定是否以「后端先行、前端暂缓」验收；不得写前端完成 |
| 各阶段 AC 未全绿：B0 PASS 11/PARTIAL 9/NV 1；B1 PASS 9/PARTIAL 9/NV 4；B2 PASS 3/PARTIAL 11/NV 1；B0 non-root 未实现等 | 各阶段 owner / Lead | 已在各测试报告登记；不自行判通过；按用户决定接受边界或补证 |
| PHASE3-01 真实 NEXT_OPEN 写链路、PHASE3-06 A2 新写链路 E2E 未在 dev 跑（需用户单独授权） | Lead / trade / a2-owner | 已知缺口；待用户授权；不得称端到端写链路已验 |
| 文档收口：INDEX 中 3-07 测试报告行仍写「review 待审」；ARCHITECTURE 头部和第 474 行仍是 3-01 设计中的旧状态；INDEX/ARCH 未登记 PHASE3-11 | Lead | 文档收口项，不阻断业务；Lead 更新后复跑 doc-lint |

> 预审期间并发收口：Lead 于 2026-12-27 23:36 更新 [API-DOCUMENT](../API-DOCUMENT.md) 至 v3.40（PHASE3-09 5 端点 + PHASE3-10 17 端点，v3.40 changelog）；该文档阻断项已关闭，不列入阻断；OpenAPI/typegen 未更新的部分归入前端暂缓边界。

## 九、不新增功能约束

1. 本轮只新增三份 PHASE3-11 文档；不改业务代码、前端、SQL、配置、既有设计/测试报告；
2. 不执行任何业务写操作（不建决策、不建单、不注入事件、不改告警、不重锚链、不改快照、不更新数据）；只读查询与只读 API；
3. 不重跑会写数据的 `--with-write` 冒烟；不改 dev 业务数据或历史数据；
4. 验收中若发现需要修改的缺陷/文档，由对应 owner 另处理；验收轮内只记录、不新增功能；
5. 不 commit；不把 `.agents` 宿主文件或生成物写入交付；
6. 不把「G6 允许 EXPLORATORY」当作用户已经接受；不得替用户宣布任何结论。

## 十、参考与变更记录

参考：[阶段计划 §PHASE3-11](THIRD-PHASE-STAGE-PLAN-DESIGN.md)（目标、步骤、验收、G6）、[总体设计 §1.5](QUANT-RESEARCH-SYSTEM-OVERALL-DESIGN.md)（五条产品终局判据）、[三期 B 设计](BIG-DATA-REALTIME-INTELLIGENCE-DESIGN.md)、[ARCHITECTURE §6.2.6](../ARCHITECTURE.md)、各阶段测试报告（§二表）。

| 版本 | 日期 | 变更 |
|---|---|---|
| v1.0 | 2026-12-27 | 首版：PHASE3-11 总验收方案（验收对象/口径/门禁/五判据/证据清单/退出标准/不新增功能约束） |
