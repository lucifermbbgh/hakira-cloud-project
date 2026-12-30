# PHASE3-17 审计与数据缺口只读复核

> **文档 ID：** DOC-PHASE3-17-AUDIT-AND-DATA-GAP-REVIEW
> **版本：** v1.0 · 2026-12-30
> **阶段：** PHASE3-17
> **状态：** 只读复核；未改账、交易、代码或数据
> **范围：** SIM-QTEST-01 的 2026-01-05～2026-11-30 年度窗口，及截至 2026-12-30 19:49 的系统快照
> **上游：** [最终验收报告](PHASE3-17-FINAL-ACCEPTANCE-TEST-REPORT.md) · [详细设计](../../detailed-design/phase3/PHASE3-17-ANNUAL-2026-MED-SEMI-SIMULATION-DETAILED-DESIGN.md) · [INDEX](../../INDEX.md)

> **后续修复：** 本文为修复前只读快照（2026-12-30 19:49）。可立即修复项的处置与复核结果见 [PHASE3-17 审计修复测试报告](PHASE3-17-AUDIT-REPAIR-TEST-REPORT.md)：审计 OPEN=0、chain valid=true、12-30 数据集已发布；公司行动入账与年度正式审计意见仍缺。

## 0. 结论摘要

1. **到今天的审计有自动规则检查，但没有完成一份可签字的 2026 年度完整审计。**
   - `audit_run` 共 2909 次，时间 2026-12-07 23:27:54～2026-12-30 19:46:29，全部 DONE；按 5 分钟频率自动跑 8 条旧审计规则。
   - 查询时 `audit_finding` 为 51 条：50 OPEN、1 ACK。50 OPEN 中 **7 条是当前仍复现的**（3 条 CASH_MISMATCH、1 条 COST_MISMATCH、3 条 VOUCHER_WITHOUT_FILL），43 条是清理前/测试期间遗留的旧 finding（last_seen 仍停在旧时点）。
   - **CASH_MISMATCH 当前 3 条不能直接当作真实现金不平**：旧规则把每个账户的 `cash_total` 与全账簿 1002 的合计余额比较（SQL 没有按账户辅助维度过滤），三条详情显示同一个 `1002 余额=774193.26`。设计文档也已注明该多账户口径缺陷留待 PHASE3-05 全量审计修正。
   - 没有年度审计计划、期间范围实体、完整审计范围/抽样/签认/审计意见表；`daily_audit_finding` 只有 4 条、trade_date 只到 2026-12-25/28（2 个测试日）。
   - 所以准确说法是：**高风险规则巡检在跑，且仍有未关 finding；不能说“今年已经审计过且通过”。**

2. **全年数据没有全部进入大数据平台。**
   - 唯一的已发布研究数据集是 `MARKET_DAILY_STOCK`，2 个版本；最新 `DSV-20261229-0001` 为 2018-01-02～**2026-12-29**、9,511,460 行、PUBLISHED/PASS。`2026-12-30` 的日线已到 6,959 只，但该日尚未重建数据集。
   - 数据集组件只有 `MARKET_DAILY_BAR`、`MARKET_CALENDAR`、`MARKET_INDEX_BAR`；**没有任何决策、review、反馈、账务或成交流组件**。
   - 另一方面，年度成交流确实进过 stream：`stream_event_record` 的 ORDER_FILLED 中有 3,143 条 SIM-QTEST-01 的 2026-01-05～11-30 成交，按 fillId 与 `trade_fill` 一一比对，**3,143/3,143 全匹配**。
   - 决策/review 不在数据集组件，也没有相应 event_type；`quant_daily_run` 只有 2 条（到 2026-12-28），`data_snapshot` 最新 target_date 为 2026-12-28。
   - 清理后 `trade_fill` 中 SIM-QTEST-03/04/05 为 0 行，但 `stream_event_record` 的 ORDER_FILLED 仍分别留有 45/3323/2644 条（共 **6,012 条**）——大数据流中的脏账户残留未清。

3. **公司行动未入账，会计损益确实不完整（不是总回报口径）。**
   - 2026 年 `market_adjust_factor` 共 5,224 行、3,726 只：DIVIDEND 477 行/175 只；EX_RIGHTS 4,747 行/3,551 只。
   - 按“除权除息日前一日累计成交量>0”（即 ex-date 开盘前有持仓）的年度口径，SIM-QTEST-01 2026-01-05～11-30 的持仓期涉及 **10 个 EX_RIGHTS 事件、9 只股票**；DIVIDEND 类 0 个。
   - 全部 4,747 行 EX_RIGHTS 的 `cum_dividend` 都是 NULL；`reason` 只给 EX_RIGHTS，不能把复合复权因子可靠拆成“每股现金分红”和“送转股比例”。DIVIDEND 类均为 factor=1 且 cum_dividend 非空的行，本账户持仓期不涉及。
   - 账套有 `1131 应收股利`、`6111 投资收益`、`1002 银行存款` 等通用科目，但没有公司行动业务事件/过账代码路径；按“分红/股利/送股/转增/配股”搜索 `journal_entry.description` 为 0 条。
   - 因此：**买入/卖出/费用/现金流水账内自洽，但年度投资损益漏了应收/已收股利，送转也未调整持仓数量/成本；不能称为完整会计损益或总回报。**
   - 暂无按金额估计误差的数据基础，不能编造。

## 1. 今年到今天的审计现状

### 1.1 已有对象和最新状态

| 对象 | 截至 2026-12-30 19:49 的事实 |
|---|---|
| `audit_run` | 2909 次；2026-12-07 23:27:54～2026-12-30 19:46:29；全部 DONE；最近批 rule_count=8、hit_count=8、new_count=0 |
| `audit_rule` | 8 条：BIG_AMOUNT、CASH_MISMATCH、COST_MISMATCH、CROSS_PERIOD、DUPLICATE_VOUCHER、FILL_WITHOUT_VOUCHER、NEGATIVE_CASH、VOUCHER_WITHOUT_FILL |
| `audit_finding` | 51 行：50 OPEN、1 ACK；其中 7 条当前仍复现，43 条旧 finding 未清 |
| `daily_audit_finding` | 仅 4 行（2 个 trade_date：2026-12-25、12-28；2 个 rule_code），非年度连续审计 |
| `quant_pipeline_run` | P3_B3_DAILY_LITE 6 次，最高 trade_date=2026-12-28；没有 219 日逐日全量审计链 |

### 1.2 当前仍复现的 OPEN finding（按 last_seen≥2026-12-30 19:46）

| 规则 | 账户/对象 | 详情 | 判断 |
|---|---|---|---|
| CASH_MISMATCH | SIM-ACCT-02 / SIM-QTEST-01 / SIM-QTEST-02 | 三个账户分别与同一个 1002 余额 774,193.26 比较；SIM-QTEST-01 差额 +1,075,992.43 | 旧规则跨账户口径缺陷，不能当真实不平；需要按账户重算并修复规则 |
| COST_MISMATCH | GLOBAL | 1101 账簿余额 1,558,762.78，持仓成本 358,762.78，差 1,200,000.00 | 当前仍复现，未在本任务归因；需要专项核查 |
| VOUCHER_WITHOUT_FILL | FILL-ORD-20261229221322830205-1 等 2 条，及 TEST-FILL-FLINK-1 | 凭证关联没有对应成交 | 2026-12-29 22:13 两条历史更正关联、以及测试夹具；未关闭 |

当前判定：**不能把现有 `audit_run` 说成“完整年度审计通过”。** `chain/verify` 只是审计链 hash/block 统一（最近结果 valid=true、blockCount=59）；healthcheck 是部署健康检查；`verify-day` 是交易逐日流程验收；它们均不等同于会计审计意见。

### 1.3 43 条旧 OPEN finding（清理未完全清零）

| 规则 | 条数 | 说明 |
|---|---:|---|
| CASH_MISMATCH | 3 | SIM-QTEST-03/04/05 已删除，但旧 finding last_seen 仍在 2026-12-30 18:11:28 |
| FILL_WITHOUT_VOUCHER | 29 | 全部 entity_id 在 trade_fill 已不存在（fills_gone=29），是删除 03/04/05 成交后的残留 |
| STREAM-001 | 6 | 2026-12-27～29 的冲销/测试操作，历史 finding 未处置 |
| STREAM-002 | 4 | 同上，非工作时间高危操作，历史 finding 未处置 |
| VOUCHER_WITHOUT_FILL | 1 | 旧夹具 FILL-P204-FAIL-001 |

### 1.4 可调用的审计 API

- 旧版规则审计（PHASE2 旧链路）：`POST /audit/run`、`GET /audit/rules`、`GET /audit/findings?status=&limit=`、`POST /audit/findings/{findingId}/ack?status=&note=`、`GET /audit/stats`、`GET /audit/runs?limit=`、`GET /audit/logs`、`GET /audit/logs/page`、`GET /audit/trace/{entryId}`。查询/回执均为写接口，本次只读未调用写接口。
- B3 全量审计（Spark，PHASE3-05）：`GET /quant/bigdata/b3/overview?tradeDate=`、`GET /quant/bigdata/b3/audit/findings`、`/reconcile/summary`、`/reconcile/diffs`；流/批账本：`GET /quant/bigdata/pipeline-runs`、`GET /quant/bigdata/snapshots`、`GET /quant/bigdata/quality`。
- 说明：目前不存在“按 2026 全年区间、按账户、可签认”的审计 API；现有 `/audit/run` 只重跑旧 8 条规则对当前业务表，`B3` 最新落地只到 12-25/28 的验收数据。

### 1.5 一次完整年度审计至少需要的步骤

1. **范围冻结**：写明账户 SIM-QTEST-01、2026-01-05～11-30（219日）、数据快照/版本、排除的 12 月旧仓、准则与重大性阈值。
2. **完整性**：219 交易日历无漏日；每个交易日决策/订单/成交/review/凭证的覆盖与编号连续性；已闭 390 条 review，未闭 48 条的说明。
3. **账务勾稽（按账户）**：`trade_account.cash_total` vs 账户辅助维度 1002 明细净额；持仓成本 vs 1101 余额；订单↔成交↔trade_voucher_link↔凭证↔分录；期初期末/资金存取/费用；交易对手额与费用重算。
4. **规则检查**：8 条旧 audit rule + B3 的 ORDER_FILL_CHAIN_INVALID / VOUCHER_BOOKING_MISMATCH 等；要按账户辅助维度版本化 CASH_MISMATCH，保留旧规则输出但不拿来下结论。
5. **异常评审**：开放 find 的归因、纠正、重测、ACK/关闭留痕；不允许把规则 bug/已删僵尸 finding 当噪声直接忽略；历史异常不篡改。
6. **独立签认与报告**：抽样复算、审计意见（有保留/否定/无法表示意见）、责任人和日期；存档原始查询/哈希/证据；后续年度（含公司行动）复评。
7. **（若有评价对外使用）**：年度 TWR、Brinson、TCA 与公司行动处理口径一并审阅，明确非总回报限制。

## 2. 全年数据进入大数据平台的现状

### 2.1 已进入的数据

- **市场日线研究数据集**：`quant_dataset_version` 只有 2 个版本：
  - `DSV-20261225-0001`：2026-01-05～12-25、1,236,166 行、PUBLISHED/PASS；
  - `DSV-20261229-0001`：2018-01-02～12-29、9,511,460 行、PUBLISHED/PASS；
  - `quant_dataset_component` 仅 `MARKET_DAILY_BAR`、`MARKET_CALENDAR`、`MARKET_INDEX_BAR`；`quant_dataset_coverage_daily` 2,182 行全 PASS（2018-01-02～2026-12-29）。
- **年度成交流**：`stream_event_record` 事件类型有 ORDER_FILLED、AUDIT.TRADE_BOOKED 等 14 类；SIM-QTEST-01 2026-01-05～11-30 的 3,143 笔 fill 按 fillId 在 ORDER_FILLED 中 3,143/3,143 全部找到。
- 这些成交流是 outbox 的现行结果；年度成交流能进 stream，不代表决策/review/反馈也进了平台。

### 2.2 还没进／还缺

- **12-30 数据集未建**：`market_daily_bar` 已到 2026-12-30（当日 6,959 只、全年 2,183 个交易日），但最新数据集仍只到 12-29；最近 `P3_R1_RESEARCH_DATA` 为 2026-12-29 23:41 SUCCESS，今天 18:54～18:56 的 6 条成功 pipeline 是 `P3_R2_VAL:VL-20261130-*` 因子验证，不是数据集重建。
- **没有决策/review/feedback 的数据集组件或 stream 事件类型**：`quant_dataset_component` 只有市场数据；`stream_event_record` 看不到 QUANT_DECISION/REVIEW/FEEDBACK 类。年度 438 条 HFQ 决策、391 条 review（总表 485 决策/428 review）没有作为数据资产发布到 dataset/stream。
- `data_snapshot` 仅 MARKET_QUOTE_DAILY 与 STREAM_EVENT_DAILY 各 2 条，最新 target_date=2026-12-28；`quant_daily_run` 只 2 条（12-25、12-28 验收），非 2026 全年逐日连续。
- **脏账户流数据未清**：`trade_fill` 已无 SIM-QTEST-03/04/05，但 `stream_event_record` ORDER_FILLED 仍有 6,012 条（03=45、04=3323、05=2644）；与“清理掉未经许可账户数据”不一致。

### 2.3 现在能不能构建/推送？

- 已有 one-shot 命令：`scripts/research-ops.sh dataset-build --as-of 2026-12-30`（Spark `ResearchDatasetBuildJob`，有账本/幂等/质量门；2026-12-29 构建曾 SUCCESS）。12-30 日线已齐 6,959 只，理论上可补建；**这是写操作，且本次是只读复核，没有执行**。需领导确认后再跑，不应长时间等待。
- 对本次 219 日年度窗口（截至 11-30），现有 `DSV-20261229-0001` 已经覆盖全部日期；补 12-30 只影响今日数据完整度，不改变年度评价区间。
- “把年度决策/review/反馈也推到大数据平台”目前**没有现成一键接口**；需要定义 dataset_code/components 或 stream 事件及幂等/重放/权限，再实现 builder。`quant_daily_run` 也需从 2 条验收扩展到逐日链路才能称全年。

## 3. 公司行动（分红/送转）缺口

### 3.1 2026 factor 事件总览

| reason | 事件行 | 股票数 | 备注 |
|---|---:|---:|---|
| DIVIDEND | 477 | 175 | 全部 cum_dividend 非空、factor=1；本账户年度持仓期未涉及 |
| EX_RIGHTS | 4,747 | 3,551 | 全部 cum_dividend=NULL；4,679 条 factor 有变化 |
| 合计 | 5,224 | 3,726 | 2026-01-01～2026-12-30 |

### 3.2 持仓期涉及的事件（10 个，9 只）

口径：SIM-QTEST-01 在 2026-01-05～11-30 内有成交；对每个 ex-date，计算 `trade_fill` 中 trade_date 严格早于 ex-date 的 BUY−SELL 股数 >0，表示除权除息日开盘前持有。该口径没有未成交委托、没有股息再投资。

| ex-date | 股票 | 名称 | ex-date 前持股数 | 事件后 factor |
|---|---|---|---:|---:|
| 2026-06-08 | 600998 | 九州通 | 900 | 3.4220 |
| 2026-06-11 | 600285 | 羚锐制药 | 200 | 9.0527 |
| 2026-06-16 | 000513 | 丽珠集团 | 100 | 10.7510 |
| 2026-06-18 | 600511 | 国药股份 | 100 | 6.4265 |
| 2026-06-30 | 600713 | 南京医药 | 900 | 17.4533 |
| 2026-07-07 | 300759 | 康龙化成 | 100 | 2.3471 |
| 2026-09-10 | 603883 | 老百姓 | 300 | 2.8225 |
| 2026-10-08 | 000739 | 普洛药业 | 100 | 14.0842 |
| 2026-10-16 | 000999 | 华润三九 | 100 | 4.0627 |
| 2026-11-25 | 000513 | 丽珠集团 | 100 | 11.6093 |

### 3.3 现有账簿是否支持

- **没有专用业务事件**：代码搜索 dividend/送转/配股，仅命中行情 DTO/基准说明；没有公司行动服务、分录模板或持仓调整路径。
- **有通用科目**：`1131 应收股利`、`6111 投资收益`、`1002 银行存款`、`4002 资本公积`、`4104 利润分配` 等。理论上可发通用手工凭证，但无业务对象关联、无批次幂等、无自动持仓更新；不符合可审计公司行动处理。
- 已查 `journal_entry.description` 含分红/股利/送股/转增/配股的凭证=0。
- 缺的数据：每只股票每个行动的**现金分红/股（税前、税后）、送股/转增比例、配股比例与价格、股权登记日、除权除息日、派息/到账日、来源公告**；按投资者持有期/法人口径的**股利税**与**零碎股处理**。`market_adjust_factor` 只有复权因子+粗粒度reason，`EX_RIGHTS` 的 `cum_dividend` 全 NULL，**不能拆分现金与送转**。`announcement_event` 只有 63 条、2026-12-25～12-30，没有年度公司行动覆盖。

### 3.4 最小可行改进方案（不改历史账，先做补充凭证版本）

1. **数据**：对上述 10 个事件逐条取上市公司公告/交易所数据，人工核验后建 `corp_action_event`（source/evidence/version/checksum）和 `corp_action_entitlement`（股权登记日后的持仓，现金额、送转股数、税、来源）。运行规则只处理持股期事件，不得由 factor 猜金额。
2. **时点与分录（现金分红）**：股权登记日/除权日确认应收：借 `1131 应收股利`，贷 `6111 投资收益`；到账日：借 `1002 银行存款`，贷 `1131 应收股利`；代扣税如需要：贷 `应交税费—应交个人所得税`（科目需先确认）。这是权责发生制，实际税负按持有期规则核算。
3. **送股/转增**：投资方不确认收益；按公告比例增加股数、总成本不变、单位成本摊薄（不借用 fake trade/order）。需新增带 event_id 的 `trade_position` 调整/权益登记；可能影响可卖数量与 T+1。配股则必须单列认购决策，不从复权因子自动推断。
4. **对账与审计**：事件↔持仓权益↔现金↔应收股利↔投资收益勾稽；未处理登记和现金未达账列清单；历史原凭证保留，不覆盖；以新版本重算总回报口径。
5. **重算**：修复后重跑 219 日 TWR/评价；在此之前所有年度指标只能叫**价格回报口径**，不能说总回报。
6. **工作量估计**：只做这 10 个事件的人工公告录入、分录、持仓调整、复核与重算，约 **3–5 人日**；若要做公告数据自动接入、日常化和全年重放，另需 **1–2 周**，且取决于数据源授权与质量。

## 4. 当前权益与年度窗口已核事实

- SIM-QTEST-01：`initial_cash=2,000,000.00`，当前 `cash_total=1,850,185.69`；`trade_fill` 总计 3,746 笔，其中 2026-01-05～11-30 年窗口 3,143 笔，2026-12-01～12-29 旧 12 月 603 笔。
- 当前 `trade_position` 24 只、7,300 股；账户同时含旧 12 月历史仓位和年度残余。最终验收报告中的当前权益 1,951,856.69 是**混合快照**，不是年度 TWR 的分母/结论。
- 年度 219 日 EVAL_STD_V2 已独立回放：TWR −2.2516%、benchmark −11.1366%、超额 +8.8850pp、maxDD 2.4498%（最终验收报告）；该评价不代表包含旧 12 月后的全账户总回报。

## 5. 优先级与阻塞

| 优先级 | 事项 | 说明/下一步 |
|---|---|---|
| 阻断 | 正式年度审计尚未形成 | 7 条现行 OPEN、43 条旧 finding、CASH_MISMATCH 规则跨账户口径未修；没有范围冻结/抽样/签认报告。对外称‘已审计’前必须完成专项审计或明确保留意见 |
| 阻断 | 公司行动数据缺失 | 10 个持仓期 EX_RIGHTS 无每股现金/送转数据，无法准确入账；会计损益/总回报不完整。先取公告做 corp_action_event+人工核验 |
| 高 | 大数据平台年数据不完整 | 12-30 dataset 未建；决策/review/feedback 未进 dataset/stream；`quant_daily_run` 只到 12-28 且有 2 条。若要‘全年都推送’，需补数据产品设计/重建 |
| 高 | 清理脏数据残留 | stream 中 03/04/05 的 ORDER_FILLED 6,012 条仍存；audit_finding 43 条 stale 未清；应走可逆清理/审计留痕 |
| 高 | 审计规则修正 | CASH_MISMATCH 按账户维度重算（保留旧版本/旧 finding 不篡改）；COST_MISMATCH 的 1,200,000 差额专项核查；VOUCHER_WITHOUT_FILL 3 条逐条处置 |
| 中 | 补建 12-30 数据集 | 已有脚本可一键执行；当前行情 12-30 已齐 6,959 只；本次只读未运行，需确认后执行 |
| 中 | 公司行动自动化 | 上述 10 个可先手工核验；长期接公告/交易所数据源并加审计规则，工作量 1–2 周 |

---

**复核方式**：只读 SQL 查询（audit_run/audit_finding/daily_audit_finding/audit_rule、quant_dataset_version/component/coverage、quant_pipeline_run、quant_daily_run、data_snapshot、stream_event_record、market_adjust_factor、trade_*、journal_entry/account_subject）与代码/文档检索；未执行 `/audit/run`、`dataset-build`、任何过账或数据修改。
