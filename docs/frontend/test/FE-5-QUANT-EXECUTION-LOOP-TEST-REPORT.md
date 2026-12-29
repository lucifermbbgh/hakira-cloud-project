# FE-5 决策与执行闭环 — A1 与 Decision 360 只读切片测试报告

> **文档 ID：** DOC-FE-5-QUANT-EXECUTION-LOOP-TEST-REPORT
> **版本：** v1.1 · 2026-12-29
> **状态：** 活跃
> **维护人：** Kimi
> **阶段：** FE-5 · 决策与执行闭环
> **阶段状态：** 🚧 进行中（A1 与 Decision 360 只读证据通过；完整决策闭环写验收待授权）
> **关联：** [总体设计](../design/FE-5-QUANT-EXECUTION-LOOP-DESIGN.md) · [详细设计](../detailed-design/FE-5-QUANT-EXECUTION-LOOP-DETAILED-DESIGN.md) · [PHASE3-01 后端报告](../../test/phase3/PHASE3-01-SIM-EXECUTION-CONVENTION-TEST-REPORT.md) · [PHASE3-02 B0 报告](../../test/phase3/PHASE3-02-DATA-STREAM-BATCH-PLATFORM-TEST-REPORT.md)

---

## 一、验收范围与结论

本报告覆盖两部分，**不代表 FE-5 全部完成**：

1. PHASE3-01 NEXT_OPEN 前端适配。
2. `9e6ef9be` Decision 360 只读证据草稿及 Kimi 接管后的契约/空值/legacy 补全。

接受 `9e6ef9be` 作为 FE-5 草稿而非回退：实现调用真实 `/quant/decisions/{id}/360`，能呈现未确认、未关联委托、缺失快照、执行阻塞、历史 legacy 和下一步，不包含静态伪造决策证据。

当前仅认可只读展示，不把其当作完整 decision→order→fill→review 写闭环验收。

## 二、A1 NEXT_OPEN 验收

- 常规新建默认 `NEXT_OPEN + MARKET + DAY`，展示 signalDate、组合和真实下一交易日。
- 组合按账户/ACTIVE 过滤，零组合禁止提交，多组合人工选择，禁止回退到无关组合。
- `/market/calendar` 计算下一交易日；非交易日、日历缺失和无下一交易日明确失败，不按自然日加一。
- 列表/详情区分 NEXT_OPEN 与 legacy；创建后展示后端返回的执行日。
- execute 适配 filled/rejected/skipped/expired 与剩余过期明细；成交时间按响应展示。
- 决策预览日期使用真实日历，日历失败禁用生成。
- 未调用 `POST /trade/fills`，未执行真实业务写操作。

## 三、Decision 360 接管复核

### 3.1 真实样例

| 样例 | 验收结果 |
|---|---|
| 新增 DRAFT | 显示 `NOT_CONFIRMED`、决策尚未确认、先确认决策、未关联及非正式研究状态 |
| `QD-20261223224905901357`（CONFIRMED） | 显示 `NO_LINKED_ORDERS`、尚未关联委托、下一步新建决策或带 reason 取消，不误导为可复盘 |
| `QD-20261223225038781576`（CLOSED） | 显示 legacy、历史只读、快照未冻结及 strategy 命中仅作历史线索，不当作显式执行证据 |

### 3.2 接管修正

- 主阻塞按后端 `primaryBlocker` 匹配，不再固定取 blockers 第一项。
- blockers/warnings/missing/timeline/vouchers/voucherGaps 使用空集合默认值，避免空值导致页面异常。
- `legacyCompat` 补齐 `isLegacy/snapshotMissing/strategyMatchedOrderCount/strategyMatchedOrderIds` 类型，明确历史命中只作线索。
- 真实 E2E 覆盖上述三类决策、执行关联、凭证缺口和状态标签，拦截业务写请求和下游端口直连。
- 原量化决策测试改为读取真实列表/stats，并显式选择 CLOSED，不再写死只有两个决策或默认详情。

### 3.3 RULE 决策说明书与计算证据

真实 `QD-20261228230511446896` 已展开 `snapshot.rule`、79 条 `factorTrace`、79 条 `candidates`、10 条 `calculation` 与冻结 `constraints`：

- 逐股展示 rawValue、percentile、direction、weight、contributionPoints、contributionShare，明确只解释 SCORE 评分而非盈亏。
- 入选与可下单分开；未触发/未入选原因可读，3 只入选但 `plannedQty=0` 标的保留后端 reason，并用真实 calculation 验证目标金额不足一手。
- 展示预算、预计金额、余额、参考价、整手、公式、舍入、NEXT_OPEN/DAY 和退出参数；未确认、无委托、BACKFILL 与非正式样本状态醒目可见。
- 保留 provenance、unknowns、sourceRefs、reviewAudits 的真实状态；没有人工 memo 或审核记录时不生成评价。

## 四、自动化结果

- `npm run typecheck`：通过。
- `npm run test:unit`：21 个文件，**69/69 通过**；含 Decision 360 主阻塞、空集合、真实 RULE 因子贡献、零数量原因与数量计算测试。
- `npm run build`：通过，2399 个模块，仅有主包和 BaseChart 分包体积提示。
- `npm run test:e2e`：**15/15 通过**，包含完整 RULE 快照、Decision 360、指标库、规则库、B0、NEXT_OPEN 和原有业务回归。
- `python3 scripts/docker-healthcheck.py`：**未通过**。09:26 仍为 Nacos 9848 旧日志与 quant ClientAbort；09:31 这些旧异常已滚出窗口，但剩余 `flink_taskmanager=5`：B2 `CanonicalEventWriter.write` 使用失效 MySQL 连接，触发 `wait_timeout`，导致 Kafka 记录反序列化失败。网关登录、量化接口、凭证链、行情和三个 Flink LIVE job 探针正常，但不能据此宣称全栈健康门禁通过。
- `git diff --check`：通过。

截图：`frontend/test-results/decision-evidence-360.png`（候选与零数量原因）、`decision-evidence-360-factors.png`（评分贡献）、`decision-evidence-360-legacy.png`（历史兼容）。

## 五、完整 FE-5 闭环仍需

1. **受控手工决策样本**：包含完整 question/thesis/evidence/invalidation/memo、CONFIRMED、显式 decisionId 委托、成交、review 与 review-audits；或由用户提供一次授权创建并执行该样本。
2. **前端关联建单适配**：`POST /trade/orders` 请求需支持并提交 `decisionId`，从决策详情进入时预填且不可错绑其他账户；后端已提供显式 `trade_order.decision_id` 语义。
3. **解释与审核展示**：真实 RULE 的指标命中/评分贡献、未选原因、数量约束已完成；仍需真实 CONFIRMED 样本的 memo、过程审核、review-audits、局限与下一次建议，不能用 BACKFILL 或空审核记录代替。
4. **单独授权写验收**： memo→confirm→linked order→execute→review→review-audits，核对 reconcile、chain、权限和幂等。自动化只读 E2E 不替代该步骤。

当前只读 Decision 360 无需另造解释字段；后续过程审核必须提供可追踪证据与评价方法。评分贡献沿用后端 contributionPoints/contributionShare 和 roundingNote，不能用 weight 伪造 PnL 贡献。FE-7 指标序列契约、独立排名、批次质量与 EXIT 缺口另见 FE-7 测试报告。

## 六、变更记录

| 版本 | 日期 | 变更 |
|---|---|---|
| v1.0 | 2026-12-28 | A1 与 Decision 360 只读切片验收；接受 `9e6ef9be` 为草稿，补主阻塞/legacy/动态样例，完整写闭环待授权 |
| v1.1 | 2026-12-29 | 真实 RULE 快照、79 条因子/候选轨迹、零数量计算与约束验收；69 单测、15 E2E 通过，B2 Flink JDBC 健康门禁待恢复 |
