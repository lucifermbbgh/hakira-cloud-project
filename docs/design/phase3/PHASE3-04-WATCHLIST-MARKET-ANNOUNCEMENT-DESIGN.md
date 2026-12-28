# PHASE3-04 持仓/关注行情与官方公告事件中心（B2）— 设计文档

> **文档 ID：** DOC-PHASE3-04-DESIGN
> **版本：** v1.2 · 2026-12-27
> **阶段：** PHASE3-04 · 持仓/关注行情与官方公告事件中心（三期 B2）
> **状态：** 🧪 v1.2 设计评审通过；实现/独立实现 review APPROVE；待用户验收
> **维护人：** hakira
> **模块：** data-collector（watch 采集）· hakira-ledger-flink（新作业 `STREAM_MARKET_REVIEW`）· hakira-ledger-quant（`/quant/market/**`）· `file/phase42_market_watch_announcement*.sql` · `scripts/market-ops.sh` · 前端 FE-6 契约
> **上游：** [三期阶段步骤与排期 — 设计](THIRD-PHASE-STAGE-PLAN-DESIGN.md) · [三期 B 大数据与实时智能 — 设计](BIG-DATA-REALTIME-INTELLIGENCE-DESIGN.md) · [第三期量化研究分析与大数据平台 — 总体设计](QUANT-RESEARCH-SYSTEM-OVERALL-DESIGN.md) · [PHASE3-02 数据与流批平台底座 — 设计](PHASE3-02-DATA-STREAM-BATCH-PLATFORM-DESIGN.md) · [PHASE3-03 实时账簿风控与交易流水复核 — 设计](PHASE3-03-REALTIME-LEDGER-RISK-TRADE-REVIEW-DESIGN.md)
> **关联：** [PHASE3-04 详细设计](../../detailed-design/phase3/PHASE3-04-WATCHLIST-MARKET-ANNOUNCEMENT-DETAILED-DESIGN.md) · [PHASE3-02 详细设计](../../detailed-design/phase3/PHASE3-02-DATA-STREAM-BATCH-PLATFORM-DETAILED-DESIGN.md) · [PHASE3-03 详细设计](../../detailed-design/phase3/PHASE3-03-REALTIME-LEDGER-RISK-TRADE-REVIEW-DETAILED-DESIGN.md) · [FE-6 实时风险与运营中心 — 总体设计](../../frontend/design/FE-6-REALTIME-RISK-OPERATIONS-DESIGN.md) · [FE-6 详细设计](../../frontend/detailed-design/FE-6-REALTIME-RISK-OPERATIONS-DETAILED-DESIGN.md) · [ARCHITECTURE](../ARCHITECTURE.md) · [API-DOCUMENT](../API-DOCUMENT.md) · [ROADMAP](../../requirements/ROADMAP.md) · [INDEX](../../INDEX.md) · [PHASE2-06 组合风控](../phase2/PHASE2-06-PORTFOLIO-RISK-DESIGN.md) · [PHASE2-05 行情数据](../phase2/PHASE2-05-MARKET-DATA-DESIGN.md)
>
> **本轮约束：** 只新增本设计与详细设计两份文档；不改代码、不改 INDEX / ARCHITECTURE / ROADMAP / API-DOCUMENT、不改旧表数据、不 commit。实现须等评审通过且 Lead/用户批准开工。DDL、类名、路径均为实现建议，实际命名以实现评审为准。
> **用户确认（2026-12-26）：** 官方公告（巨潮/交易所官网）+ 公开 POC（当前已配置 AkShare；东方财富为 POC 来源），暂不采购付费信源；PHASE3-04 第一版只做**单数据源 POC**，不做正式实时承诺。
> **设计前实测（2026-12-27，只读探测，非验收，详见 §2.4）：** 东方财富 push2 单标的接口可取最新价/昨收/涨跌停/涨跌幅/行情时间，但须按 `market_instrument.market` 选 `secid`，且连续请求已观察到空响应（需限速退避）；巨潮公告查询响应字段可用、`announcementTime` 为上海日期 00:00（日期精度）、`announcementTypeName` 常为空；CNINFO 股票/基金映射均不含 510300 → **ETF 公告第一版不覆盖**；dev 现有持仓 8 个不同代码中仅 600000 是股票。
> **运行补记（2026-12-28，待用户复核）：** 今日盘中 `EASTMONEY_PUSH2` 连续 `HTTP_ERROR`（last success 09:30），healthcheck 开盘时段 FAIL。为恢复公开 POC 可用性，collector **仅在主源传输失败时**回退到公开行情 POC 腾讯 `TENCENT_QT`，`source` 字段明示实际来源（`isPoc=true`），绝不把腾讯标成东方财富；B2 的 QuoteData 允许 `EASTMONEY_PUSH2` 或 `TENCENT_QT`。这是对 D1「v1 单源」的窄例外（未接付费源、未把回退伪装成主源）；用户可要求回退。
> **评审修订（v1.1，2026-12-27）：** 按 Lead / b0-reviewer 5 条 blocking + 5 项澄清修改：C3 `RuleLookup extends java.io.Serializable` + `InstantiationUtil` 往返/`env.getStreamGraph().getJobGraph()` 真实 job graph 构建测试（B1 默认构造也不坏）；新 revision 仅对当前有效范围且 `data.codes` 命中的 link 处理（MISASSOCIATED 不自动复活、out-of-scope 旧 link 保留原状态）；任何新 link（含同 hash 新 code / 新加入关注且公告在查询窗口内）必回 `PENDING_REVIEW` 并清 reviewed 字段，collector 游标改 `announcementId|code|contentHash`（不回溯窗口前公告）；quotes/summary/公告列表·摘要·详情顶层补齐 `isPoc/source/notice` + 字段扫描；quant 注入 `Clock`，AC-03 日历未覆盖→UNKNOWN 改注入固定 Clock=2027-01-04 的单测；统一 `POSITION_FIELDS_INVALID`/pct 非法 skip 口径；AC-11 删除类调用只断言无副作用不硬断 404/405；详设 §4.1 启动顺序改为先 `newRun` 再校验/`finishFailed`；C4 family 计数影响与上线/回滚顺序写明。

---

## 0. 摘要与关键决定

**B2 第一版不是「行情大屏 / 新闻流」，而是让用户只看到「需要处理」的持仓/关注变化与官方公告，并能进入待复核（事实 / 推断 / 证据 / 动作）。**

交付一条垂直链路：

1. **有效关注范围**：`trade_position(qty_total>0)`（全账户自动纳入）+ `market_watch_item(enabled=1)`（手工关注/阈值）。不建全市场行情瀑布；采集与规则都只对这一范围。
2. **行情快照适配器（POC）**：`data-collector` 在交易时段对有效关注代码轮询东方财富 push2 单标的快照（单源，`isPoc=true`），发布 `MARKET.QUOTE_SNAPSHOT` 到 `market-quote`；每个快照必须有 `quoteTime`（来源时间）与 `fetchedAt`（采集时间）。源失败/限流 → 退避与 `market_data_source_state` 降级，保留最后快照并显著标「过期/休市」，不以旧价冒充实时。
3. **快照与规则**：Flink 新作业 `STREAM_MARKET_REVIEW` 复用 B0 信封规范化、canonical 写入、DLQ、`stream_job_run`；写 `market_quote_snapshot` 并评估 6 条 v1.0 可行动异动规则（阈值/成本/止损/止盈/日内大幅波动/触及涨跌停）。命中**复用 B1 告警模型与处置**：`realtime_alert` / `alert_occurrence` / `alert_disposition` / `alert_suppression` / `alert_event_outbox`、`/quant/realtime/alerts/{id}/dispositions`。
4. **官方公告事件（CNINFO 单源）**：`data-collector` 只按有效关注范围内的**沪深股票**代码轮询巨潮公告（不抓全市场、不抓 PDF 全文）；发布 `ANNOUNCEMENT.PUBLISHED` 到 `announcement-events`。Flink 按公告官方代码（`secCode`）精确关联当前持仓/手工关注，写 `announcement_event` / 修订 / 关联 / 待复核，不按名称或标题猜代码。
5. **公告事件复核**：`announcement_event.review_status`（`PENDING_REVIEW → REVIEWED / MISASSOCIATED`，可 `REOPEN`）+ append-only `announcement_review_action`；事实/推断/证据/动作分节返回；**不产生情绪分数、涨跌预测、目标价**，`inferences` 恒为空并说明；`action` 仅阅读原文、标记已复核、标记误关联、加入关注；进入人工决策草稿留给 PHASE3-06（按钮禁用并说明）。
6. **观测与运维**：复用 `stream_job_run`（job_code `STREAM_MARKET_REVIEW`）、`stream_dlq_event`、`alert_eval_skip`、`/quant/bigdata/**` 的作业/事件查询；新增 `market_data_source_state`（来源健康/降级）与 `scripts/market-ops.sh`；`docker-healthcheck.py` 增加会话感知的检查；仍 17 个常驻容器（不新增容器）。

**关键决定（供评审）：**

| # | 决定 | 说明 |
|---|---|---|
| D1 | **单源 POC、明示非实时** | 行情只接东方财富 push2（`EASTMONEY_PUSH2`，`isPoc=true`）；公告只接巨潮（`CNINFO`）。不接付费源、不启第二源；降级=标 `stale`/`degraded`，**不静默切源**；源适配器接口预留但 v1 仅启用一个。 |
| D2 | **关注范围动态合成** | 有效范围 = 现有持仓（`qty_total>0`，所有账户）∪ 手工关注（`market_watch_item.enabled=1`）。持仓不落「自动关注表」副本，避免同步滞后；手工关注只存阈值/备注；卖出或取消关注后不再触发新告警，已有告警保留。 |
| D3 | **快照事件化 + 载荷确定性 eventId** | `eventId = "MQ-" + sha256(canonical_json(data))[0:24]`（完整 data 含 `fetchedAt`/`stale`；**同一 eventId ⇔ 同一载荷**）。同一轮发送重试同 id 幂等；下一轮重新采集（新 `fetchedAt`）是新观测（新 id；告警由 occurrence 桶幂等吸收）。Kafka `market-quote` → Flink 写 canonical + `market_quote_snapshot`。 |
| D4 | **四个时间分开、过期可见** | `quoteTime`（源）→信封 `occurredAt`；`fetchedAt`（采集）；`receivedAt`（Kafka）；`visibleAt`（入库，as-of 界）。`stale` 只在开市时段按「快照是当日 + 数据年龄 ≤ 300s」判；开市时段过期快照**不触发新告警**（仍保留可看、ledger 计数），非交易时段显示「休市/截至」不冒充实时。会话阶段由 `market_calendar` + Asia/Shanghai 交易时段计算（缺日历行按「日历是否覆盖今日」区分非交易日与日历未更新）。 |
| D5 | **规则 v1.0 六条** | `WATCH_PRICE_THRESHOLD`（MEDIUM）、`QUOTE_DAILY_MOVE`（MEDIUM）、`QUOTE_LIMIT_REACHED`（HIGH）、`POSITION_COST_BREAK`（MEDIUM）、`POSITION_STOP_LOSS`（HIGH）、`POSITION_TAKE_PROFIT`（MEDIUM）。全部只对有效关注范围、只由有效快照触发；**不做**全市场、无差别异动、情绪。B2-MAY 见 §6.6。 |
| D6 | **去重/静默/分级复用 B1 生命周期** | 不新建第二套告警表。全部写 `realtime_alert` / `alert_occurrence` / `alert_disposition` / `alert_suppression` / `alert_event_outbox`，复用 B1 `AlertSinkCore` 与处置 API、`allowedActions`、`ACK≠已解决`、高等级抑制需 `RISK_OVERRIDE`。`occurrence_key = {ruleCode}@{version}\|QB:{subjectId}:{bucketStartEpochSec}`：按上海自然日内 N 分钟桶（N=`dedupe_window_minutes`）每规则每主体最多 1 个 occurrence；同一桶重复命中是 duplicate，累计进下一个桶。B2 规则 `reopen_policy=REOPEN`、`close_requires_second_review=0`。 |
| D7 | **规则目录复用 `alert_rule`，按 family 划清归属** | B2 规则追加进 `alert_rule`（`family=MARKET_QUOTE`）。B1 启动校验只加载/比对 B1 的 4 个 family（`RuleCatalogLoader` 加 family 过滤，行为默认不变）；B2 作业用自己的 `MarketRuleCatalog` 逐字段校验（不匹配 → `RULE_CATALOG_MISMATCH` FAILED）。不新增 `market_rule` 表。 |
| D8 | **复用 B1 告警 API，做兼容性小改** | `/quant/realtime/alerts`、`/{id}`、`/dispositions` 原样复用；为列表与 summary 增加可选 `family` 过滤（默认仍=全部实时告警，B2 告警进入统一列表与计数；FE-6 风险页若不想要 market 可传 B1 family）。新增 `GET /quant/market/alerts/{alertId}/evidence`（market 证据）。B1 兼容改动为 C1–C5（loader family 过滤、`RiskRunLedger` jobCode 参数化、`AlertJdbcSink` 规则查找注入 3 处 Flink 内部小改 + `/quant/realtime/alerts`/summary 可选 `family` + B0 sink helper 抽取），不改 B1 数据模型/状态机/权限语义（详设 §1.4/§6.2）。 |
| D9 | **公告单源 CNINFO，只覆盖沪深股票** | 只按有效关注范围内的股票代码逐只查询；**不抓全市场**、不抓 PDF 全文。CNINFO 官方 `secCode` 精确匹配；缓存 `orgId` 映射（`szse_stock.json`）；ETF（示例 510300 不在 CNINFO 股票/基金映射）v1 不覆盖，接口字段 `coverage` 明示「STOCK_ONLY」，页面提示「该标的暂无公告覆盖」，不猜不补。 |
| D10 | **公告身份/修订** | `announcement_key = ANN-<sha256(source\|announcementId)[0:20]>`（一次公告），`announcement_revision` 按 `content_hash` 追加（`content_hash` 不含所查询代码，保证同一公告被多个关注代码查到时不产生假修订）。每条事件 `data.codes[]` 只放该次查询的官方 `secCode`（v1 不解析多标的）；`eventId = "ANN-" + sha256(canonical_json(data))[0:24]`（data 含 code/`fetchedAt`；同公告同内容重复采集不产生新 revision）。新 revision → review 重置 PENDING_REVIEW。 |
| D11 | **公告待复核不是告警** | 不把公告塞进 `realtime_alert`（不设 severity、不判情绪）；用 `announcement_event.review_status` + `announcement_event_stock`（关联与误关联）+ `announcement_review_action`（append-only，`seq` + `state_after_json` + `request_id` 幂等）。复用 B1 的权限写法、`X-User-Name` 校验、`requestId` 幂等、`audit_log` 镜像与错误码口径；新增权限 `WATCHLIST_MANAGE`、`ANNOUNCEMENT_REVIEW`。 |
| D12 | **无情绪/预测/目标价** | DDL、事件、API 均不存在 `sentiment` / `sentimentScore` / `targetPrice` / `forecast` 字段；公告详情 `inferences` 固定 `[]` + `inferenceNotice`；`evidence.sectorComparison=null` 并说明行业数据在 PHASE3-07 才接入；不做 LLM 摘要/推断。 |
| D13 | **复用 B0/B1 运行底座** | Flink 新作业 `STREAM_MARKET_REVIEW`（Flink 名 `b2-stream-market-review`），消费 `market-quote` + `announcement-events`，写 canonical（复用 B0 规范化/SQL 语义）、`market_quote_snapshot`、公告表、B1 告警表；复用 `stream_job_run`/`stream_dlq_event`/`alert_eval_skip`/`data_lineage` 预留；collector 在现有 `collector` 容器内以线程运行 watch 循环（**不新增容器**，仍 17）。 |
| D14 | **数据源合规边界** | 公开网页接口不等于正式授权；只做内部 POC，每 worker 限速（默认报价 ≥500ms/请求、公告 ≥1000ms/请求）、同一来源同一时刻单轮、轮内报价按 WATCH_QUOTE_CONCURRENCY（默认 8）受控并发、不自建代理绕限流、不重分发、不绕过登录/验证码；只存标题/摘要/URL 与官方链接，不落 PDF 全文；接口与页面始终展示来源/`isPoc`/时间；取得授权或采购前不承诺对外或正式实时。 |
| D15 | **旧风控只读并存** | 不修改 `risk_alert` / `audit_finding` / `trade_*` / `journal_*`；旧 `/trade/risk/scan` 的 STOP_LOSS/TAKE_PROFIT 与 B2 新告警来源不同（日终/成交后 vs 盘中快照）。**复用既有 `portfolio_item`/`portfolio_risk_limit` 的止损止盈阈值作为唯一配置源**，不新增阈值表；两者并存与去重策略见 §6.4；是否停用旧扫描留待确认，不在 B2 动旧代码。 |

**第一版用户最少要看到：** 当前持仓/手工关注列表与阈值；最新快照的 来源 / 来源时间 / 采集时间 / 数据年龄 / 休市或过期标识；只来自有效规则的异动卡片（级别、状态、阈值 vs 实际、账户/标的、证据、处置入口）；官方公告（标题/来源/原文链接/发布时间/采集时间/官方代码）、关联到的持仓与关注（账户/数量/成本/组合/为何相关）、待复核状态与复核动作；明确「无情绪分数与涨跌预测」。

---

## 一、目标、用户结果与非目标

### 1.1 目标与可验证结果

| 目标 | 可验证的结果 |
|---|---|
| G1 只关注「关注/持有」且只提示需处理 | 有效范围=持仓∪手工关注；范围外代码不产生告警；每条规则命中都有明确阈值/事实依据与账户/标的主体。 |
| G2 来源与时间可追溯 | 每个快照带 `quoteTime`、`fetchedAt`、`source`、`isPoc`；每条异动 occurrence 可回到快照事件与 canonical；`market_quote_snapshot` 与 `stream_event_record` 都可查。 |
| G3 行情过期可见、不装实时 | 开市时段数据年龄 > 阈值/非今日快照 → `stale=true` 且不触发新告警；非交易时段返回 `sessionPhase` 与「截至」时间，不标为当前实时；源失败进入降级并展示原因；POC 标识全程可见。 |
| G4 actionable 异动 + 去重/静默/分级 | 6 条 v1.0 规则按快照评估；同规则同主体同桶 1 个 occurrence；复用 B1 的严重级、去重/重开/抑制/处置与 `allowedActions`；抑制不删历史。 |
| G5 官方公告可开、关联正确、进入待复核 | 公告链接来自官方域名；只按官方代码关联当前持仓/关注（列出账户/数量/成本/组合/为何相关）；未持有/未关注不进入待复核；复核状态机与误关联可追溯。 |
| G6 不制造情绪噪音 | DDL/API 无情绪分数、涨跌预测、目标价；`inferences` 为空并说明；公告详情只给事实、关联、可核对证据与有限动作。 |
| G7 复用与可运营 | 不新建第二套告警/处置/账本；不新增常驻容器；`stream_job_run` 有新 job_code 运行；`scripts/market-ops.sh` 可起停/重放/对账/查源；`docker-healthcheck.py` 会话感知；失败重试/降级可查。 |

### 1.2 非目标（B2 第一版明确不做）

- **不做正式实时行情、不做交易所授权/Level-1/L2、不采购 Tushare Pro/Wind/iFinD/Choice、不接券商 QMT**；不承诺「数据源延迟 ≤60s」。只承诺「平台收到快照后，页面可见目标」并分开显示源延迟。
- **不做全市场扫描/涨幅榜/热度榜/无差别异动推送**；不做 5 分钟窗口、放量、创新高低、组合权重、复牌等（列 B2-MAY，见 §6.6），不落全市场快照。
- **不做情绪分数、AI 摘要、利好利空判断、涨跌预测、目标价、自动交易、自动平仓/改单**；不做事件影响评分 `event_impact`。
- **不接第二数据源**（新浪/腾讯/东方财富公告/交易所官网等）：适配器接口预留，v1 默认不启用；源失败不静默切源。
- **不做 ETF/基金公告覆盖**（CNINFO 映射不含场内 ETF，实测 510300 不在其股票/基金映射）；不做公告 PDF 全文抓取/解析、不做行业对照（行业数据在 PHASE3-07）。
- 不做 PHASE3-05 的日终全量行情质量/全市场快照、不做 PHASE3-06 的人工决策草稿、不做 PHASE3-10 的自动日跑/调度；`加入关注` 之外的后续动作留待。
- 不做通知渠道（邮件/企业微信/短信/推送）、不做 Prometheus/Grafana、不做用户级关注列表/账户级数据隔离（沿用 B1：`ALERT_VIEW` 全量可见）。
- 不改旧表（`risk_alert` / `audit_finding` / `trade_*` / `journal_*` / `market_daily_bar` 等），不改旧接口；不迁移/不删除旧 `risk_alert`；不改 B1 既有语义/参数（仅 D8 的兼容性小改）。
- 不新增常驻容器（仍 17）；不改 Kafka 分区/保留；不引入 ClickHouse/Parquet。

### 1.3 与相邻阶段的边界（依赖与衔接）

| 领域 | 归属 | B2 的动作 |
|---|---|---|
| 事件信封 / canonical / DLQ / 账本 / 日终快照 / 回放 | PHASE3-02（B0） | 复用 `EventEnvelopeNormalizer`、`stream_event_record`、`stream_dlq_event`、`stream_job_run`、`stream_job_code` 约定；**不改 B0 ingest 作业订阅的 topic**；新增的 `market-quote`/`announcement-events` 消费者是 B2 自己的作业；B0 canonical 写入语义复用（抽 helper）。 |
| 告警模型 / 生命周期 / 处置 / 处置权限 / outbox | PHASE3-03（B1） | 复用 `realtime_alert` 等 5 张表与处置 API/状态机/`allowedActions`/`audit_log` 镜像；`alert_rule` 追加 MARKET_QUOTE family；按详设 §1.4 做 C1–C5 兼容小改（默认行为不变）。 |
| 关注/持仓来源 | 既有 trade/portfolio（只读） | 只读 `trade_position`、`trade_account`、`portfolio`、`portfolio_item`、`portfolio_risk_limit`、`market_instrument`、`market_calendar`；**不写**这些表。 |
| 公告待复核 → 人工决策草稿 | PHASE3-06（A2） | B2 只提供 `announcement_key`/`code` 与禁用按钮/原因；B2 不创建 `quant_decision`。 |
| 日终行情质量 / 全市场快照 | PHASE3-05（B3-lite） | B2 的 `market_quote_snapshot` 可作其输入（本阶段不改其表）；B2 不做日终 quality/snapshot。 |
| 行业对照 / 时点行业 / 事件研究候选 | PHASE3-07（A4+R1）起 | B2 `evidence.sectorComparison=null`；公告/事件进研究候选不在 B2。 |
| 自动日跑 / 调度 / 全链复现 | PHASE3-10（A3） | B2 只提供 `market-ops.sh` 手工/宿主 cron 运维；不内建调度器。 |
| FE-6 行情与公告事件中心、今日决策台 | FE-6（Kimi） | B2 给契约（§13/详设 §7）；不改 `frontend/`。 |

---

## 二、现状盘点与设计前实测（2026-12-27）

### 2.1 已可复用的底座与资产

| 资产 | 现状 / B2 用法 |
|---|---|
| `stream_event_record` | B0 canonical（PK event_id、UNIQUE(topic,partition_no,kafka_offset)、`event_id_origin`、`occurred_at/published_at/received_at/visible_at`、`trade_date`、`data_json`、`raw_payload`、`ingest_run_id`）；**只插不改**。B2 新事件（MARKET.QUOTE_SNAPSHOT / ANNOUNCEMENT.PUBLISHED）在 B2 作业中经同一规范化/SQL 语义写入，`ingest_run_id` 为 B2 `stream_job_run.run_id`。 |
| `stream_dlq_event` | 坏事件 DLQ（`reason_code`、`first_seen_at/last_seen_at`、`status=OPEN/RESOLVED`、`resolved_*`）；B2 复用同一表与 `resolve-dlq`，`ingest_run_id`=B2 run。 |
| `stream_job_run` | attempt 账本（`status` PENDING/RUNNING/SUCCESS/FAILED/CANCELLED、`run_mode` LIVE/REPLAY、`logical_run_key`、`attempt`、`checkpoint_*`、`heartbeat_at`、`input/output/duplicate/dlq_count`、`metrics_json`）；B2 新 `job_code=STREAM_MARKET_REVIEW`。 |
| `alert_rule` / `realtime_alert` / `alert_occurrence` / `alert_disposition` / `alert_suppression` / `alert_event_outbox` / `alert_eval_skip` | B1 表与 `/quant/realtime/**`。B2 把 market 规则写进 `alert_rule`（family MARKET_QUOTE），命中走同一 `AlertSinkCore`→`realtime_alert` 等；复用 `alert_eval_skip`（quote 字段缺失/查询失败）、复用 `alert_event_outbox`→`alert-events`（无需新消费者）。 |
| `data_lineage` | 预留；B2 证据通过 occurrence 的 eventId 回 `stream_event_record`/`market_quote_snapshot`，不依赖 lineage 边。 |
| Kafka `market-quote`（7d）/ `announcement-events`（30d） | B0 已建 topic 与信封契约；B2 首次生产。单分区；不启用 compaction。 |
| `trade_position` / `trade_account` / `portfolio` / `portfolio_item` / `portfolio_risk_limit` | 只读：持仓自动关注、成本、账户现金、组合/止损止盈阈值、组合关联。 |
| `market_instrument` / `market_calendar` | 只读：代码/市场/名称/资产类型；交易日历（只存开市日，`is_open=1`）。 |
| `audit_log` | 写镜像行（与 B1 同法）：`operation`/`operator`/`entity_type`/`entity_id`/`detail`。 |
| `data-collector`（AkShare 1.20.78、pymysql；`daily_scheduler.py`；容器 `collector`） | 复用容器与 DB 配置；新增 watch 后台线程（报价/公告）与 `kafka-python` 依赖；`COLLECT_ON_START` 只影响每日采集，不影响 watch 开关。 |
| `scripts/realtime-ops.sh` / `realtime_ops.py` / `bigdata-ops.sh` | 风格参照（`set -euo pipefail`、compose/exec、不硬编码新密码、写 triggered_by）；B2 新写 `scripts/market-ops.sh`（与 `market_ops.py`），不改旧脚本（`bigdata-ops.sh resolve-dlq` 仍可处理 B2 DLQ）。 |
| `docker-healthcheck.py` | 现有 17 容器/Flink 作业/B1 检查；B2 追加会话感知的源健康与 B2 作业/API 检查；不新增容器。 |

### 2.2 现有持仓/组合（dev，只读核查）

- `trade_position` 中 `qty_total>0` 的**不同代码 8 个**：159915、510300、510500、510880、511010、512880、518880、600000；其中**仅 600000（浦发银行，SIM-001，600 股，成本 10.58）是股票**，其余 7 个是 ETF。→ 第一版公告覆盖（仅股票）下，dev 当前只有 600000 会进入公告待复核；页面必须展示 ETF「未覆盖」而不是空白/伪造。
- 活跃组合：`PF-001`（SIM-001，默认止损 -8% / 止盈 +15%）、`PF-PAPER`（SIM-001，默认止损 -6% / 止盈 +20%）；两组合均无 per-item 止损止盈覆盖。→ 同一账户同一持仓存在两个「生效阈值」→ 需要明确的合并规则（§4.3：取最早触发者，并在 observed 记录候选与选中组合）。
- `market_instrument` 6972 条：SSE 股票 2318 + ETF 968；SZSE 股票 2905 + ETF 781。→ 代码校验可用；ETF 体量大且与持仓相关，公告不覆盖需明示。
- `market_calendar` 只存开市日（8797 行，`is_open=1`，最大 2026-12-31，无 2026-12-26/27 行）→ `sessionPhase` 的「缺行」需区分：`today ≤ max(trade_date)` 且无行 = 非交易日；`today > max(trade_date)` = 日历未覆盖（`UNKNOWN` + 健康告警）。

### 2.3 B0/B1 现状对 B2 的硬约束（实现前必须知道）

1. **B1 规则目录校验会拒绝「多出来的 enabled 规则」**：`RiskRuleCatalog.validateEnabledRules` 对 `alert_rule where enabled=1` 的全部行要求 = B1 12 条；B2 追加规则前，必须让 B1 的 `RuleCatalogLoader` 只取 B1 family（D7/§9）。否则 B1 作业下次启动会 `RULE_CATALOG_MISMATCH` 而失败。
2. **B1 账本与 sink 写死了 B1 规则目录**：`RiskRunLedger.JOB_CODE` 常量 = `STREAM_RISK_REVIEW`；`AlertJdbcSink.invoke` 用 `RiskRuleCatalog.get(hit.ruleCode)`。B2 复用它们必须参数化（§9，D8）。
3. **B0 ingest 订阅固定 `KafkaOffsets.TOPICS` = trade-events/audit-events**；`KafkaOffsets.TOPICS` 同时被 B1 作业用作订阅清单 → **不要**把 market 两个 topic 加进 `KafkaOffsets.TOPICS`（否则 B1 会消费到无关事件）。B2 用自己的源与常量。
4. **B0 canonical 的唯一键 `(topic, partition_no, kafka_offset)`**：同一 MySQL 中若某 Kafka 坐标已写过 canonical，不能再向该坐标投第二条不同 eventId 的测试事件（会产生 `EVENT_ID_CONFLICT`）；B2 验收只向新 offset 投递合成事件。
5. **B0 对 `occurredAt > now+60s` 拒收**：行情 `occurredAt=quoteTime`、公告 `occurredAt=publishedAt` 均为源时间；源时钟超前 >60s 的快照/公告会被 DLQ（`EVENT_TIME_FUTURE`），采集侧也要先丢弃并计失败，不能改写成当前时间。
6. **`alert_rule` 无 `domain/job` 列**：B2 不改表结构，用 `family` 划归属（B1 4 个既有 family，B2 用 `MARKET_QUOTE`）；B2 自己的规则校验在 `MarketRuleCatalog`。
7. **既有 `/quant/realtime/alerts` 默认返回全部实时告警**（按 `has_live_occurrence=1`）并与 `alert_rule` 关联规则名/family；B2 告警同表 → 默认会进入统一列表/摘要与 `byRule`。为避免「风险页混入行情异动」，B2 给列表/摘要增加可选 `family` 过滤，FE-6 可按需要过滤（§10/§13）。

### 2.4 数据源设计前实测（只读探测，2026-12-27；非验收、非 SLA）

| 探测 | 结果 | 对设计的影响 |
|---|---|---|
| 东财 push2 单标的 GET `https://push2.eastmoney.com/api/qt/stock/get?secid=1.600000&fltt=2&invt=2&fields=...` | `rc=0`，`data` 有 f43 最新价 10.9、f44 高 11.0、f45 低 10.81、f46 开 10.83、f47 总手 401138、f48 金额 438503617.0、f50 量比、f51 涨停 11.89、f52 跌停 9.73、f57 代码、f58 名称、f60 昨收 10.81、f86=1798186311（epoch 秒 → 2026-12-25 16:11:51 +08）、f170 涨幅 0.83 等；`secid=1.510300`（SSE ETF）同样可取 f43/f51/f52/f86/f170 等 | 可用单标的公开 POC 快照；`secid` 必须按 `market_instrument.market`（SSE→1，SZSE→0），**不能**沿用 AkShare `stock_bid_ask_em` 的「代码 6 开头=1」判定（5 开头的 SSE ETF 会错）；**`quoteTime` 取源 f86，绝不拿 `fetchedAt` 冒充**。 |
| 短时间连续 GET 两个 secid | 第二次探测返回空响应（疑似限流/风控） | 采集必须保守限速（默认每 worker ≥500ms/请求）、遇空/429/超时退避（60→120→300s）、不无界并发、不换 IP/代理绕限流；2026-12-28 用户要求受控并发以支持约 120 个代码的分钟级更新，默认 WATCH_QUOTE_CONCURRENCY=8；若源返回限流/空响应，按退避并降级。 |
| f86 语义 | 实测值落在 2026-12-25 16:11:51 +08（周五收盘后），不是 15:00 整 | f86 为源侧「最近更新时间」，作为 `quoteTime`/「数据截至」；页面写「来源时间」不写「成交时间」；源字段语义实现前再核。`f124=0` 不可用作时间。 |
| f292（状态码） | 600000 返回 13，但含义未验证 | v1 **不依据未验证状态码判停牌**；`halted` 无已证实来源时为 `null`，停牌类规则列 B2-MAY。 |
| CNINFO `new/hisAnnouncement/query`（POST，`column=szse`，`stock=600000,gssh0600000`，`seDate=2025-12-01~2025-12-31`） | 返回 `announcements[]`：`announcementId`、`secCode`、`secName`、`orgId`、`announcementTitle`、`announcementTime`（ms，1767024000000 = 2025-12-30 00:00 +08，日期精度）、`adjunctUrl`（`finalpage/2025-12-30/1224905574.PDF`）、`columnId`、`pageColumn`、`announcementType`（`01010503\|\|...`）、`announcementTypeName=null`、`announcementContent=""`、`secNameList=null` | 公告 adapter 用该公开查询（单只股票、限速、分页）；`publishedAt` 记官方日期（00:00 +08，`publishedAtPrecision=DATE`），不称「凌晨发布」；`announcementTypeName` 空时 `category` 走标题关键词分类（`categoryMethod=KEYWORD_V1`，非影响判断）或为空；`codes[]` 只取官方 `secCode`（`secNameList` 实测 null，多标的仅按 secCode，限制）。 |
| CNINFO 代码映射 `new/data/szse_stock.json` / `fund_stock.json` | 600000→orgId `gssh0600000`；两份映射（6276 / 1246 条）**均不含 510300**（实测）；`szse_stock.json` 无基金类目 | v1 公告**只覆盖沪深股票**；ETF 未覆盖明示；不为 ETF 猜 orgId/借其他源补。 |
| 巨潮公开查询接口文档/ToS | 无正式开放 API 文档可查；需限速并确认条款 | 只做内部 POC、只按关注代码查询、不批量抓全市场/PDF；记录来源与官方链接；对外使用前须用户确认授权/条款。 |

### 2.5 B2 要闭合的缺口

1. 无关注范围（持仓自动/手工）、无阈值、无「只看关注」的范围控制；2. 无快照/数据年龄/过期/降级/来源状态；3. 无 actionable 异动规则与去重/静默/分级（只有旧 `risk_alert` 的日终/成交后扫描，无生命周期）；4. 无官方公告采集、实体关联、修订/去重、待复核与复核留痕；5. 无可复用的运行账本/观测给新采集源（collector 只有日终采集日志）；6. 无 FE-6 可用的行情/公告只读 API 与契约。

---

## 三、总体架构

### 3.1 组件与数据流

```text
  既有只读：trade_position / trade_account / portfolio* / market_instrument / market_calendar
        │（有效关注范围：持仓 qty_total>0 ∪ market_watch_item.enabled=1；阈值/成本/组合）
        ▼
  data-collector（现有 collector 容器内 watch 线程；不新增容器）
    ├─ QuoteWatchLoop：交易时段按有效代码 → 东财 push2 单标的（限速/退避）
    │     → 规范化快照 → MARKET.QUOTE_SNAPSHOT（eventId 内容确定哈希）→ Kafka market-quote（7d）
    ├─ AnnouncementWatchLoop：交易覆盖股票代码 → CNINFO 查询（限速/分页/去重）
    │     → ANNOUNCEMENT.PUBLISHED（codes[]=[secCode]）→ Kafka announcement-events（30d）
    └─ market_data_source_state：每轮 last_attempt/last_success/consecutive_failures/degraded

  Kafka market-quote + announcement-events
        ▼
  Flink STREAM_MARKET_REVIEW（job_code=STREAM_MARKET_REVIEW，Flink 名 b2-stream-market-review，p=1）
    ├─ 复用 B0 EventEnvelopeNormalizer（信封校验/规范化；未来时间 DLQ；legacy 不适用）
    ├─ 复用 B0 canonical 写入语义（stream_event_record，ingest_run_id=B2 run）+ DLQ（stream_dlq_event）
    ├─ MARKET.QUOTE_SNAPSHOT → market_quote_snapshot（只插；PK event_id）
    │     → 有效范围/持仓/组合阈值查找（只读）→ 6 条规则评估（纯函数）→ AlertHit
    │     → 复用 B1 AlertSinkCore：realtime_alert / alert_occurrence / alert_disposition(system) /
    │        alert_event_outbox（alert-events 由 B1 relay 发出）/ stream_job_run 计数
    ├─ ANNOUNCEMENT.PUBLISHED → announcement_event（+ revision）→ 仅按官方 secCode 关联
    │     当前持仓/手工关注 → announcement_event_stock（holdings 快照 + why）→ PENDING_REVIEW
    └─ alert_eval_skip（字段缺失/查找失败）；metrics_json；checkpoint；LIVE/REPLAY 账本

  hakira-ledger-quant  /quant/market/**（经 gateway 9000，JWT→X-User-*；读 ALERT_VIEW）
    ├─ 只读：watchlist / quotes / summary / announcements / announcements summary / announcements detail
    ├─ market 告警证据：GET /quant/market/alerts/{alertId}/evidence（market alert）
    ├─ 写：PUT/DELETE watchlist（WATCHLIST_MANAGE）；POST announcements/{key}/review-actions（ANNOUNCEMENT_REVIEW）
    ├─ 复用 B1：GET /quant/realtime/alerts?family=MARKET_QUOTE…；GET /…/alerts/{id}；
    │            POST /…/alerts/{id}/dispositions（B1 状态机/复核/覆盖/抑制/幂等）
    └─ audit_log 镜像（watchlist upsert/delete、announcement review）

  FE-6 行情与公告事件中心 / 今日决策台（Kimi 实现；轮询 15–30s；不直连 Kafka/Flink/DB）
```

| 组件 | B2 职责 | 不负责 |
|---|---|---|
| data-collector watch 线程 | 交易时段/查询窗口判定；单源适配、限速退避、状态表；生成并发布事件；确定性 eventId | 不做业务规则、不直接写告警/公告表（只写来源状态表）；不做通知 |
| Flink `STREAM_MARKET_REVIEW` | 规范化/canonical/DLQ、快照落表、规则评估、公告关联/修订、写 B1 告警/outbox、账本 metrics | 不写业务表、`risk_alert`、`audit_finding`；不做公告复核动作；不做全市场扫描/日终批 |
| quant `/quant/market/**` | 只读视图、来源健康/摘要、watchlist 写、公告复核写、market 证据 | 不算规则、不做重放、不写行情/公告事实；不改旧接口 |
| 复用 B1 告警 API/处置 | 统一告警列表/详情/证据/处置（family 过滤新增） | 不改 B1 状态机/权限语义 |
| `scripts/market-ops.sh` | 启停/状态/重放/对账/来源状态/DLQ 查看；写 `triggered_by` | 不自动调度、不做业务写入 |
| FE-6 | 展示与交互，只调用契约 API | 不发明动作、不展示未契约字段/情绪分数 |

### 3.2 写入边界（硬约束）

| 写者 | 可写 | 绝不写 |
|---|---|---|
| data-collector watch | `market_data_source_state`；Kafka `market-quote` / `announcement-events` | 其他所有 MySQL 表（除来源状态表）；不改行情/业务/告警 |
| Flink `STREAM_MARKET_REVIEW` | `stream_event_record`/`stream_dlq_event`（复用 B0 语义）、`stream_job_run`（新 job_code）、`market_quote_snapshot`、`announcement_event`、`announcement_revision`、`announcement_event_stock`、`realtime_alert`/`alert_occurrence`/`alert_disposition`（仅系统 CREATED/REOPENED）/`alert_event_outbox`/`alert_eval_skip` | `trade_*`、`journal_*`、`audit_finding`、`risk_alert`、`portfolio*`、`market_instrument`、`market_calendar`、`market_daily_bar`、`market_watch_item`、`announcement_review_action`、`alert_suppression` |
| quant 服务 | `market_watch_item`、`announcement_review_action`、`announcement_event`（review_status/reviewed_* 字段，经事务）、`announcement_event_stock`（link_status/misassociated_* 字段）、`realtime_alert` 等（仅通过 B1 `AlertDispositionService`）、`audit_log`（镜像行） | 业务表、`stream_*`、`risk_alert`、`audit_finding`、`market_quote_snapshot`、`announcement_revision`、`alert_suppression` 直接写（由 B1 处置服务写） |
| B1 既有组件 | 不变；B1 的 `AlertJdbcSink` 在 B2 作业中被以 B2 规则目录实例化使用（参数化） | — |

### 3.3 一次行情异动端到端旅程（以 `POSITION_STOP_LOSS` 为例）

1. collector 在开市时段读取有效范围（8 个代码 + 手工关注）；对 SIM-001 的 600000 取快照：`quoteTime`、`price=9.90`、`stale=false` 等；`eventId=MQ-…`；发布 `MARKET.QUOTE_SNAPSHOT`（subject=600000，`occurredAt=quoteTime`）到 `market-quote`。
2. `STREAM_MARKET_REVIEW` 解析/校验 → 写 canonical（`stream_event_record`，`ingest_run_id=B2 run`）→ 写 `market_quote_snapshot`（PK event_id，重复插入幂等）→ 查 scope/持仓/阈值：SIM-001 持有 600000（600 股，成本 10.58）；活跃组合 PF-001（止损 -8% → 9.7336）与 PF-PAPER（默认 -6% → 9.9452）→ **最早触发 merge** 取 -6%（PF-PAPER）→ `price 9.90 ≤ cost×0.94=9.9452` → hit。
3. hit 的 `occurrenceKey=POSITION_STOP_LOSS@1.0|QB:SIM-001:600000:<bucketStartEpochSec>`（`dedupe_window_minutes=1440`，上海自然日桶）；`subjectType=POSITION`、`subjectId=SIM-001:600000`、`accountId=SIM-001`、`code=600000`；`occurredAt=quoteTime`、`detectedAt=now`、`isReplay=runMode==REPLAY`；`observedJson` 记录快照、持仓、阈值候选/选中、桶；`actualImpact` 记录按快照价估算的浮动盈亏（`estimated=true`），`potentialImpact=null`。
4. `AlertSinkCore` 事务：`alert_occurrence` 幂等插入（重复即 duplicate）；新建/累计/重开 `realtime_alert`（`family=MARKET_QUOTE` 经 `alert_rule` 关联）；系统 `CREATED` disposition + `alert_event_outbox`（供 B1 relay 发 `alert-events`）；更新 `stream_job_run` 计数与 metrics。
5. FE-6 轮询 `GET /quant/realtime/alerts?family=MARKET_QUOTE`（或统一列表）看到 HIGH 卡片；`GET /quant/realtime/alerts/{id}` 拿 `allowedActions`；`GET /quant/market/alerts/{id}/evidence` 看快照证据（quoteTime/fetchedAt/source/isPoc/stale、持仓/阈值/桶/impact）。
6. 用户 `ACKNOWLEDGE`（`POST /quant/realtime/alerts/{id}/dispositions`，B1 原接口）→ `ACKNOWLEDGED`（仍非解决）；`SUPPRESS` 对该 HIGH 规则需 `RISK_OVERRIDE` 且填理由（B1 既有）；`REQUEST_CLOSE` 填 `closeResult`+`reason`+`basis`（B2 规则 `close_requires_second_review=0` → 直接终态）；同桶再命中只是 duplicate；下个桶命中会按 B1 语义累计/重开。
7. 后续快照若 `stale=true`：只入 `market_quote_snapshot` 与 API 展示（`stale` 警示），不产生新 hit；ledger `staleQuoteCount++`。

### 3.4 一次公告事件复核端到端旅程

1. collector 在公告查询窗口（默认 07:00–23:30）按有效范围中的**股票**代码（如 600000）查询 CNINFO（带 orgId，分页，限速），规范化 `ANNOUNCEMENT.PUBLISHED`（`announcementId`、`secCode`、`title`、`url`、`pdfUrl`、`publishedAt`(日期)、`fetchedAt`、`contentHash`、`category`、`codes=[600000]`）发到 `announcement-events`。
2. Flink 写 canonical（eventId=`ANN-…`、subject=`CNINFO:<announcementId>`、occurredAt=publishedAt）→ `announcement_event`（`announcement_key`，按 source+announcementId 唯一）与 `announcement_revision`（`content_hash` 新→ revision+1）→ 仅对 `codes[]` 中的官方代码查 `market_instrument`（存在）/持仓（`qty_total>0`）/手工关注（enabled）→ 有交集才写 `announcement_event_stock`（`link_status=ACTIVE`，`holdings_json` 快照：账户/数量/成本/组合/市值/权重及价格来源；`watch_json`；`why`）→ 置 `review_status=PENDING_REVIEW`。无交集 → `NOT_LINKED`（不进待复核）。
3. FE-6 公告列表 `GET /quant/market/announcements?status=PENDING_REVIEW` 看到公告；详情 `GET /quant/market/announcements/{key}` 返回事实（标题/来源/官方链接/发布时间/采集时间/官方代码）、关联（持仓/关注及为何相关）、`inferences=[]` + 说明、行情上下文（最新快照及 stale/来源/时间；相关性不代表因果）、`actions`（阅读原文=链接；标记已复核/误关联=有权限时 allowed；加入关注=有 `WATCHLIST_MANAGE` 时；创建人工决策草稿=disabled，原因 PHASE3-06）。
4. 用户 `POST /quant/market/announcements/{key}/review-actions`（`requestId` 幂等）：`MARK_REVIEWED` → `REVIEWED`（移出待复核）；`MARK_MISASSOCIATED`（需 `code`+`reason`）→ 该 `announcement_event_stock.link_status=MISASSOCIATED`、公告 `MISASSOCIATED`；`REOPEN_REVIEW` → 回 `PENDING_REVIEW`（仅当前有效范围内被标 MISASSOCIATED 的 link 恢复 ACTIVE；out-of-scope 旧 link 保留原状态）；每次写 `announcement_review_action`（`seq`、`state_after_json`）与 `audit_log` 镜像。
5. 「加入关注」= `PUT /quant/market/watchlist/{code}`（需 `WATCHLIST_MANAGE`，写 `market_watch_item` + `audit_log`）；不自动产生决策、不自动下单。
6. 同一公告收到新 contentHash → `revision+1`：只对 `data.codes[]` 中当前 in-scope 的 link 保持/新建 ACTIVE；**MISASSOCIATED 不自动复活；out-of-scope 旧 link 保留原状态**；in-scope 且命中的 ACTIVE link 存在 → `PENDING_REVIEW`（清 reviewed 字段），否则保持 `MISASSOCIATED` 或 `NOT_LINKED`。同一 contentHash 重复采集：同 code 幂等无变化；**新加入关注且公告仍在查询窗口内 → 新 link → `PENDING_REVIEW`（清 reviewed 字段，即便此前已 REVIEWED/MISASSOCIATED）**。collector `cursor_json.published` 按 `announcementId|code|contentHash`（非全局），不回溯查询窗口之前的公告。

### 3.5 部署与容器（仍 17）

- **不新增常驻容器**：Flink 提交到 B0 已有的 JM/TM；watch 线程在既有 `collector` 容器内（修改 `daily_scheduler.py` 启动后台线程 + 新 `market_collector/watch/*` 模块）；quant 现有服务新增 controller/service；`collector` 的 `requirements.txt` 增加 `kafka-python`（纯 Python，需在镜像构建时安装，`Dockerfile.collector` 不变）。
- **docker-compose**：`collector.environment` 增加 watch 变量（`KAFKA_BOOTSTRAP_SERVERS=kafka:9092`、`WATCH_ENABLED`、`WATCH_QUOTE_POLL_SECONDS`、`WATCH_ANNOUNCEMENT_POLL_SECONDS`、`MARKET_QUOTE_STALE_AFTER_SECONDS` 等，见详设 §9.2）；`quant` 增加 `MARKET_QUOTE_STALE_AFTER_SECONDS`（与 collector 同默认 300）以便 API 与采集判定一致；不新增 service/volume/network，不改 topic/分区/保留。
- **迁移**：`file/phase42_market_watch_announcement.sql`（7 张新表 + B2 规则种子）登记 `scripts/db-init.sh`；`file/phase42_market_watch_announcement_rbac.sql`（hakira_auth，手工执行，不入 db-init）；不改旧表（`alert_rule` 追加行）；详设登记到 `目录约定.md` 由 Lead 负责（本轮不做）。
- **回退**：`market-ops.sh market-cancel` 停 B2 作业；collector 设 `WATCH_ENABLED=0` 停 watch 线程；quant 回退版本（`/quant/market/**` 仅新增，B1 旧 API 仍工作）；B2 新表保留（不删证据），不 DROP；B1 loader 改动回退到仅 B1 family 过滤仍兼容。

---

## 四、关注范围、手工关注与阈值

### 4.1 有效关注范围（动态合成，不落副本）

```sql
-- 有效关注代码（每次评估/查询时计算；POC 量小，直接查库）
SELECT DISTINCT code FROM trade_position WHERE qty_total > 0
UNION
SELECT code FROM market_watch_item WHERE enabled = 1
```

- **持仓自动纳入**：任何账户 `trade_position.qty_total > 0` 的代码都自动在范围内（不要求有 `portfolio_item`/`portfolio`）；卖出后 `qty_total=0` 即自动退出范围（不再触发新规则；历史告警保留）。不新建「自动关注表」副本（避免同步滞后/双写）。
- **手工关注**：`market_watch_item`（PK `code`）：`enabled`、`alert_below_price`、`alert_above_price`、`change_pct_abs`（百分比，覆盖默认 5%）、`note`、`created_by/updated_by/created_at/updated_at`。`PUT` upsert 即 `enabled=1`；`DELETE` 删除手工行（若仍有持仓，代码仍在范围内）。
- **代码校验**：手工关注只接受存在于 `market_instrument` 的 6 位代码（去空白）；不存在 → 1000。阈值：价格 > 0；同时给 below/above 时 `below < above`；`change_pct_abs` 在 (0, 50]；`note ≤ 500`。所有阈值可空（纯关注）。
- **范围外行为**：不采集、不评估、不产生新告警；`market_quote_snapshot` 仍可能保留到已到达的在途快照（事实），但 `/quant/market/quotes` 只返回当前有效范围代码；已有 `realtime_alert` 不自动关闭（B1 不变式），由人处置。
- **范围读取失败**：不猜范围；记录 `alert_eval_skip`（`LOOKUP_FAILED`）与 ledger 计数，不产生告警（避免对非关注标的误报）。

### 4.2 阈值语义（手工关注）

| 字段 | 作用规则 | 语义 |
|---|---|---|
| `alert_below_price` | `WATCH_PRICE_THRESHOLD` | 快照 `price ≤ alert_below_price` → 命中（“跌破关注价”） |
| `alert_above_price` | `WATCH_PRICE_THRESHOLD` | 快照 `price ≥ alert_above_price` → 命中（“突破关注价”） |
| `change_pct_abs` | `QUOTE_DAILY_MOVE` | 非空时覆盖规则默认 `changePctAbsGte=5.0`（百分数值，如 3.5 表示 3.5%）；空则用规则默认 |
| `note` | — | 只做展示（≤500） |

- 阈值只在**手工关注行存在且 enabled** 时生效；仅持仓（无手工行）时 `WATCH_PRICE_THRESHOLD` 不适用（不命中、非错误）。要为一个持仓也设价格阈值，直接 `PUT` 同一 code 的手工行（此时 `sources=["HOLDING","MANUAL"]`）。
- 两条阈值独立判断；若同一快照同时满足两条（人为非法阈值已校验拒绝），`observed.threshold` 记录两个判定（`hitSide` 取 `BELOW`，确定性）；一次 occurrence 一条告警。
- 阈值不做方向推断（不把“跌破”当卖出信号），只陈述事实 `expected` vs `actual`。

### 4.3 持仓止损/止盈阈值（复用既有组合配置，不新增配置表）

- 生效阈值来源（唯一配置源）：`portfolio_item.stop_loss_pct / take_profit_pct`（若该组合有该 code 的 item 且启用、值非空）→ 否则 `portfolio_risk_limit.default_stop_loss_pct / default_take_profit_pct`（组合默认，可空）。**不新建 watchlist 止损止盈配置**；`portfolio*` 表只读。
- 对账户+代码，取该账户所有 `portfolio.status=ACTIVE` 的生效阈值（每个组合一个候选；item 用 item 值，否则默认；默认也空则无候选）。
- **多组合合并（默认，待确认）**：取**最早触发**——止损取最大 pct（如 -6% > -8% → 触发价 9.9452 更高，先触发），止盈取最小 pct（+15% 先于 +20%）。`observed.threshold.candidates[]` 记录每个 portfolioId/pct/来源（ITEM/DEFAULT），`selectedPortfolioId/pct` 记录选中；无候选 → 该规则不命中（不是错误）。
- 没有 `portfolio` 或没有配置止损/止盈的账户 → 不产生 STOP_LOSS/TAKE_PROFIT 告警；仍有 `POSITION_COST_BREAK`（成本线）与通用 `QUOTE_DAILY_MOVE`/`QUOTE_LIMIT_REACHED`。
- 成本线 `POSITION_COST_BREAK`：`price < trade_position.cost_price`（严格小于；`cost_price>0` 才评估）。
- 触发器：`POSITION_STOP_LOSS`：`price ≤ cost_price × (1 + stop_loss_pct)`（pct 为负，如 -0.06；结果按高精度 BigDecimal 比较，展示 4 位）；`POSITION_TAKE_PROFIT`：`price ≥ cost_price × (1 + take_profit_pct)`。cost≤0/成本缺失 → 不命中并写 `alert_eval_skip`（`POSITION_FIELDS_INVALID`）；**pct 符号非法的候选一律忽略、不写 skip**（无候选按未配置，不命中）。
- **与旧 `risk_alert` 的关系**：旧 PHASE2-06/14 的 STOP_LOSS/TAKE_PROFIT 用「最新收盘价/持仓最后价」在 `POST /trade/risk/scan` 与成交后 `onFill` 扫描，结构为 `risk_alert`（只有 OPEN/ACKED、无生命周期），并被 B1 统一视图作为 `LEGACY_RISK_ALERT` 只读呈现；B2 用盘中快照（`quoteTime` 为源时间）与 B1 生命周期。**B2 不写 `risk_alert`、不停旧扫描、不改旧代码**；两者可能对同一持仓同时出现，来源/时点/`legacyReadOnly` 可区分；是否停旧扫描/合并展示留给用户确认（§16 未决）。

### 4.4 关注范围与阈值变更的生效时点

- `PUT/DELETE watchlist` 即时生效（下一次快照评估/查询可见）；不追溯历史（历史告警/快照不重写）。
- 持仓变化：`trade_position` 由 trade 服务在其事务中更新；B2 下一快照评估即读取新持仓；可能有一瞬竞态（旧快照+新持仓）→ 记录在 `observed`（`evaluatedAt` 与读到的持仓快照），不声称完全一致。
- 阈值变更不影响已存在告警的 `expected/actual`（occurrence 留存每次观测）；新桶命中使用新阈值。

---

## 五、行情快照适配器与数据时效

### 5.1 单源与事件契约（B0 topic `market-quote`，7 天）

- **v1 唯一启用源**：`source=EASTMONEY_PUSH2`（东方财富 push2 单标的，公开 POC，`isPoc=true`）；采集器 `collector` 内 watch 线程；`market_instrument.market` 决定 `secid`（SSE=1，SZSE=0；北交所/其他 v1 未验证，若范围出现则跳过并在 ledger/状态记 `MARKET_UNSUPPORTED`，不猜）。**不启新浪/腾讯等第二源**；适配器接口预留（`QuoteSourceAdapter`），`WATCH_QUOTE_SOURCE` 仅允许 `EASTMONEY_PUSH2`。
- Envelope：`eventId` / `type=MARKET.QUOTE_SNAPSHOT` / `source=market-collector` / `subject=code` / `occurredAt=quoteTime` / `publishedAt`=采集器发布时刻 / `schemaVersion=1.0` / `correlationId=eventId` / `data`。
- 首次生产 `data` v1.0 字段（后续只增不改；价格类用十进制字符串避免浮点）：

| 字段 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `code` | string | 是 | 6 位代码（与 `market_instrument.code` 一致） |
| `market` | string | 是 | `SSE` / `SZSE` |
| `price` | decimal string / null | 是（可 null） | 最新价；源 `f43`；停牌/无成交可为 null（不得填 0） |
| `prevClose` | decimal string / null | 否 | 昨收 `f60` |
| `changePct` | decimal string / null | 否 | 涨跌幅（百分数值，0.83 = 0.83%）；`f170` |
| `volume` / `volumeUnit` | integer / null；string | 否 | 源成交量（手，`f47`；`volumeUnit="LOT"`，不换算） |
| `amount` | decimal string / null | 否 | 成交额（元，`f48`） |
| `high` / `low` | decimal string / null | 否 | 最高/最低 `f44/f45` |
| `limitUp` / `limitDown` | decimal string / null | 否 | 涨停/跌停 `f51/f52`；源不给 → null |
| `halted` | boolean / null | 否 | 源明确停牌状态才给；**v1 无已证实字段 → null**（不得猜） |
| `quoteTime` | ISO-8601 +08:00 | 是 | 源时间 `f86`（epoch 秒 → Asia/Shanghai）；缺失/非法 → 不发布并计失败 `QUOTE_TIME_MISSING` |
| `fetchedAt` | ISO-8601 +08:00 | 是 | 采集器完成该次请求的本机时间（Asia/Shanghai） |
| `tradeDate` | yyyy-MM-dd | 是 | `quoteTime` 的上海日期（B0 normalizer 优先用 data.tradeDate） |
| `stale` | boolean | 是 | 采集时刻按 §5.2 判定的过期标记 |
| `staleReason` | string / null | 否 | `QUOTE_TIME_OLD` / `PREV_TRADING_DAY` / `SOURCE_MARKED_STALE` |
| `isPoc` | boolean | 是 | 公开 POC 固定 true |
| `source` | string | 是 | `EASTMONEY_PUSH2` |

- **eventId 确定性**：`MQ-` + `sha256(canonical_json(data))[0:24]`（lower hex；`canonical_json` = 键排序、紧凑、UTF-8；十进制字符串规范化：无指数、去多余尾零）。**同一 eventId ⇔ 同一 data 载荷**（含 `fetchedAt`/`stale`）。同一轮发送重试 → 同 payload → 同 eventId 幂等；下一轮重采（新 `fetchedAt`）→ 新 eventId（新观测，不造成业务重复：告警由 occurrence 桶吸收）；**不得**让同一 eventId 携带不同载荷（B0 会 `EVENT_ID_CONFLICT`）。
- **采集前校验**：`quoteTime > fetchedAt + 60s` → 丢弃并计 `QUOTE_TIME_FUTURE`（不发布；否则 B0 会 DLQ）；`quoteTime` 必填；`price` 缺失允许发布（`price=null`，规则不评估并 skip），但 `quoteTime` 缺失不发布。

### 5.2 交易时段、数据年龄、过期与降级

**会话阶段 `sessionPhase(now)`**（Asia/Shanghai；读 `market_calendar`）：
- 无任何日历行，或 `now.date > max(market_calendar.trade_date)` → `UNKNOWN`（`calendarCovered=false`；采集暂停；API 告警提示日历未覆盖）；
- `now.date ≤ max(trade_date)` 且无该日开市行 → `NON_TRADING_DAY`；
- 有该日开市行：`<09:30` → `PRE_OPEN`；`[09:30,11:30)` 或 `[13:00,15:00)` → `OPEN`；`[11:30,13:00)` → `BREAK`；`≥15:00` → `AFTER_CLOSE`。（v1 不在集合竞价/盘后/收盘补拉时段轮询。）

**采集轮询**：`sessionPhase==OPEN` 时按 `WATCH_QUOTE_POLL_SECONDS`（默认 60）轮询有效范围全部代码；非 OPEN 不轮询（不伪装实时）。单轮按 `WATCH_QUOTE_CONCURRENCY`（默认 8，1–32）分片并发取数；每个 worker 内相邻请求仍间隔 `WATCH_QUOTE_REQUEST_INTERVAL_MS`（默认 500ms），Kafka 发布仍按原代码顺序在主线程执行。并发模式按轮次开始到开始计算 60 秒预算（扣除本轮耗时）；失败仍按 §5.4 退避。

**`quoteAge = fetchedAt − quoteTime`、`dataAge(now) = now − quoteTime`、`fetchedAge(now) = now − fetchedAt`**；`stale`（采集时）判定：在 `sessionPhase(fetchedAt)==OPEN` 时若 `quoteAge > WATCH_QUOTE_STALE_AFTER_SECONDS`（默认 300s）→ stale `QUOTE_TIME_OLD`；若 `quoteTime` 的上海日期 ≠ 当日 → `PREV_TRADING_DAY`。非 OPEN 采集时（正常不会采集）→ `stale=false`，由会话阶段说明。

**API 侧实时计算**（`GET /quant/market/quotes`，可带 `asOf`；参考时刻 `ref=asOf ?? now`）：
- `sessionPhase(ref)`、`dataAgeSeconds=max(0, ref−quoteTime)`、`fetchedAgeSeconds=max(0, ref−fetchedAt)`；
- `freshness`：无任何快照 → `NO_DATA`；有快照且 `sessionPhase!=OPEN` → `CLOSED_MARKET`（显示「休市/截至」）；OPEN 且（快照交易日≠今日 或 `dataAgeSeconds > staleAfter` 或 `snapshot.stale=1`）→ `STALE`（`staleReason`：`PREV_TRADING_DAY` / `QUOTE_TIME_OLD` / `SOURCE_MARKED_STALE`）；否则 `FRESH`；`UNKNOWN` → `UNKNOWN`；当日开市但无当日快照 → `NO_SNAPSHOT_TODAY`（若只有昨日快照，展示为“上次快照，非今日”并 stale）。
- `stale`（API 顶层）= `freshness==STALE`。API 同时返回快照内采集时的 `stale`/`staleReason`（重命名为 `staleAtFetch`/`staleAtFetchReason`）以区分。
- **过期策略**：Flink 只对 `stale=false` 的快照评估规则；`stale=true` 仍入 `market_quote_snapshot` 并可查（保留最后值+警示），不产生新 hit（ledger `staleQuoteCount++`）；API 绝不把 `CLOSED_MARKET` 标为 `FRESH`，界面把 `dataAgeSeconds` 显著展示。
- 例：周五收盘后周六的 `sessionPhase=NON_TRADING_DAY`，`freshness=CLOSED_MARKET`、`dataAgeSeconds` 仍照实（例如 20h），不写 `stale=true`，页面显示「休市 · 截至 周五 16:11」。开盘后 `OPEN`，若无新快照 → `STALE`/`NO_SNAPSHOT_TODAY`。

**来源状态 `market_data_source_state`（PK `source_key,scope_key`）**：`source_key`=`EASTMONEY_PUSH2_QUOTE` / `CNINFO_ANNOUNCEMENT`，`scope_key`=`WATCH`；`last_attempt_at`、`last_success_at`、`consecutive_failures`、`degraded`、`degraded_since`、`last_error_code`、`last_error_msg`（≤500）、`last_ok_meta_json`（如 `{codesRequested,codesOk,codesFailed,quotesStored,staleQuotes,announcementsFetched,announcementsNew,truncated}`）、`cursor_json`（公告轮询窗口）/`updated_at`。
- 一轮：`last_attempt_at=now`；**全部成功** → `last_success_at=now`、`consecutive_failures=0`、`degraded=0`、`degraded_since=null`、`last_error_*=null`；**部分/全部失败** → `consecutive_failures++`、写 error（部分失败 `PARTIAL_FAILURE` + meta 列失败代码数），连续 ≥3 轮 → `degraded=1`、`degraded_since=now`（若原为 0）。恢复条件 = 下一次全成功自动清除。
- 退避：失败后下一轮至少等待 `min(base*2^(n-1), 300s)`（base=interval；公告类似）；限制：不并发、不重试风暴、不换 IP/代理。`degraded` 只表示来源/采集健康，不隐藏最后成功快照（api 仍返回 stale/截至）。
- 公告轮询：只在查询窗口内（默认 07:00–23:30）；仅对有效范围中 `market_instrument.asset_type=STOCK` 的代码查询；无股票关注时 `last_ok_meta_json.noCoveredCodes=true`（不判失败）。ETF/未覆盖代码在 `/quant/market/summary.coverage` 列出。

### 5.3 适配器映射（东财 push2 → 快照字段；实现细则见详设 §3.3）

| 源字段（`stock/get` 字段） | 快照字段 | 备注 |
|---|---|---|
| `f57` / `f58` | 校验 code / 名称（以 `market_instrument.name` 为准展示） | 名称展示可用源或表；两处不一致时以 `market_instrument` |
| `f43` / `f60` | `price` / `prevClose` | `fltt=2` 小数；`"-"` → null |
| `f170` / `f169` | `changePct` / （记入 observed 可选） | 百分数值，不 ×100 |
| `f44` / `f45` / `f46` | `high` / `low` / `open`（可选） | open 可加入 v1.0 可选字段 |
| `f47` / `f48` | `volume`（手，unit=LOT） / `amount`（元） | 不换算数量单位 |
| `f51` / `f52` | `limitUp` / `limitDown` | null 则 `QUOTE_LIMIT_REACHED` 跳过并 skip 记录 |
| `f86` | `quoteTime` | epoch 秒 → Asia/Shanghai ISO；`f124=0` 不可用 |
| — | `fetchedAt` | 采集完成时间 |
| — | `stale` / `staleReason` | §5.2 计算 |
| — | `tradeDate` | `quoteTime` 上海日期 |
| — | `halted` | v1 恒 null（未证实字段，不猜） |
| `rc != 0` / `data` 缺失 / HTTP 错误 / 空响应 | 失败（error code） | 不产出快照、不写假数据 |

### 5.4 失败重试汇总（采集/流处理/接口）

| 环节 | 失败 | 行为 / 可见性 |
|---|---|---|
| collector 行情单代码请求 | 超时/空响应/非 0 rc/解析失败 | 该代码本轮失败；空/限流标记 `RATE_LIMITED`；退避；state 记失败；下一轮重试（重新取数） |
| collector 行情 Kafka 发送 | 发送失败 | 本轮内同 payload 重试 3 次（同 eventId，幂等）；仍失败 → state `last_error_code=KAFKA_SEND_FAILED`，本轮失败，不写 DB；下一轮重采（新 `fetchedAt` → 新 eventId；业务幂等） |
| collector 公告请求 | 超时/429/5xx/解析失败 | 同轮该代码失败、退避、state；不切换到其他源；列表页显示来源异常与上次成功时间 |
| collector 公告分页截断 | 超过 `pageCap` | 记录 `truncated=true` 并计失败（不静默丢）；下一轮以重叠窗口重查；不伪造完整 |
| Flink 信封/字段非法 | 坏 JSON/缺字段/未来时间/非白名单 URL/源 | `stream_dlq_event`（reason_code；OPEN），ledger `dlq_count++`；`bigdata-ops.sh resolve-dlq` 可处理 |
| Flink 查找失败 | scope/持仓/阈值/关联 DB 异常 | 不产生 hit；`alert_eval_skip`（`LOOKUP_FAILED`/`POSITION_LOOKUP_FAILED`/`WATCH_ITEM_LOOKUP_FAILED`）；ledger 计数；日志 ERROR；连接型异常由 Flink 重启重放（skip 幂等） |
| Flink 作业失败 | checkpoint/重启策略耗尽 | ledger `FAILED`（`FLINK_JOB_FAILED`）；healthcheck 失败；`market-up` 新 attempt；savepoint 升级 |
| 源限流/持续失败 | 连续失败 ≥3 轮 | `degraded=1`；API summary/sourceHealth 与页面显示「行情来源降级，展示最后成功快照（截至…)」；健康检查（仅活跃时段）失败 |
| 告警处置 API | 非法参数/权限/状态 | B1 原口径 1000；不改数据 |
| 公告复核 API | 非法状态/请求 | 1000 且无副作用；requestId 重复返回原结果 |

### 5.5 数据源合规与 ToS 边界

- 只使用用户确认的公开源组合：**官方公告=巨潮 CNINFO**；**公开 POC 行情=东方财富 push2**（AkShare 已配置）；不接 Tushare Pro、Wind、iFinD、Choice、交易所付费 L1、券商 QMT 等；不采购。
- 这些公开页面/查询接口**不是正式开放 API 授权**，可能限流/变更/中断；无 SLA。使用前/对外使用前由用户确认条款；本阶段只做内部 POC，结果不作为投资建议。
- 限速：单线程顺序请求、最小间隔（行情 500ms、公告 1000ms，可调大）、单轮失败指数退避到 300s；不绕过登录/验证码/风控、不使用代理池/多 IP 轮换、不并发轰炸；收到 429/空响应即退避。
- 抓取范围：行情只覆盖有效关注代码（不抓全市场列表）；公告只按关注股票逐只查询（不抓全市场公告库）；不下载/存储 PDF 全文，只存官方标题（≤500）、短摘要（≤1000，源给出的标题性内容）、官方链接；展示时标明来源并给出原文链接。
- 本地保存：`market_quote_snapshot` 只存公开行情字段；`announcement_event` 只存标题/官方链接/发布时间/分类/代码；不存用户隐私。保留：Kafka 7d/30d；MySQL 快照在 POC 不自动清理（数据量小，§16 风险）；不重分发数据。
- 不从非官方媒体/传言补齐公告；公告源失败 → 显示来源异常与重试/上次成功时间，不切未批准源。
- 对外/商用前必须另行取得授权或采购合规行情/公告源；`isPoc=true` 与提示文案在 API/UI 一直可见。

---

## 六、Actionable 异动规则（v1.0）

### 6.1 规则清单（v1.0 六条 · MUST）

均为 `family=MARKET_QUOTE`、`trigger_type=EVENT`（每条有效行情快照评估）、`close_requires_result=1`、`close_requires_second_review=0`、`reopen_policy=REOPEN`、`legacy_rule_code=NULL`、`enabled=1`；`dedupe_window_minutes` 同时作为 occurrence 的桶大小。

| rule_code | 名称 | 级别 | subject | 阈值/参数 | 桶 (分钟) | 何时触发（简述） |
|---|---|---|---|---|---|---|
| `WATCH_PRICE_THRESHOLD` | 关注价阈值触发 | MEDIUM | `SECURITY:<code>` | 手工关注行的 `alert_below_price`/`alert_above_price` | 240 | 快照价 ≤ below 或 ≥ above（需有手工关注行且有阈值） |
| `QUOTE_DAILY_MOVE` | 日内大幅波动 | MEDIUM | `SECURITY:<code>` | 默认 `changePctAbsGte=5.0`；手工关注行 `change_pct_abs` 可覆盖 | 240 | `abs(changePct) ≥ 阈值`（涨跌两个方向） |
| `QUOTE_LIMIT_REACHED` | 触及涨跌停 | HIGH | `SECURITY:<code>` | `priceEpsilon=0.0001`；需源给 limitUp/limitDown | 240 | `price ≥ limitUp − eps` 或 `price ≤ limitDown + eps` |
| `POSITION_COST_BREAK` | 跌破持仓成本线 | MEDIUM | `POSITION:<accountId>:<code>` | `cost_price>0` 且 `price < cost_price` | 1440 | 任一持有该 code 且 `qty_total>0` 的账户 |
| `POSITION_STOP_LOSS` | 触及持仓止损线 | HIGH | `POSITION:<accountId>:<code>` | 组合生效 `stop_loss_pct`（§4.3），多组合取最早触发 | 1440 | `price ≤ cost_price × (1+stop_loss_pct)` |
| `POSITION_TAKE_PROFIT` | 触及持仓止盈线 | MEDIUM | `POSITION:<accountId>:<code>` | 组合生效 `take_profit_pct`（§4.3），多组合取最早触发 | 1440 | `price ≥ cost_price × (1+take_profit_pct)` |

- **只对有效关注范围**：`SECURITY` 规则只在 code ∈ 有效范围时评估；`POSITION` 规则只对 `trade_position.qty_total>0` 的账户。规则只读当前范围/持仓，不对历史回填。
- 阈值可在 `alert_rule.params_json` 调整（新 `rule_version`；`enabled` 控制）；改阈值/版本需新 seed 行，不就地改已发布行。
- 期望值与实际值：`expected_json` 存规则阈值（与比较符）；`actual_json` 存本次快照的实际价格/涨跌幅/限价/成本；`observed_json` 存完整快照+范围/持仓/阈值候选+桶+评估时间（详见详设 §5）。

### 6.2 评估语义（快照驱动、按桶幂等）

- 每条通过校验且 `stale=false` 的快照：先查有效范围（code 不在 → 不评估；快照仍落表）；`price=null` → 相关规则不评估（skip `QUOTE_PRICE_MISSING`）；按规则逐一评估，可同事件多条命中（不同 ruleCode → 不同 dedupeKey）。
- **occurrence_key**：`{ruleCode}@{ruleVersion}|QB:{subjectId}:{bucketStartEpochSec}`；`bucketStart` 按 Asia/Shanghai 自然日对齐的 `dedupe_window_minutes` 分钟桶：`localMidnight + floor(秒差 / (N*60))*(N*60)`；240 分钟 → 08:00–12:00 / 12:00–16:00 等（覆盖上午/下午各一段）；1440 → 上海自然日。`occurrence.window_start/window_end` 即桶起止；重复命中同桶 → duplicate（不计新 occurrence/不改状态）；新桶 → B1 `AlertSinkCore` 正常累计/重开/新 cycle。
- `occurredAt=quoteTime`、`publishedAt=信封 publishedAt`、`receivedAt=Kafka 记录时间`、`detectedAt=now`、`visibleAt=入库 now`、`event_id=quote eventId`、`source_event_ids=[eventId]`、`late_arrival=0`（B2 无事件时间窗口/水印；`occurredAt` 仅用于桶与展示）、`is_replay=runMode==REPLAY`。
- **幂等**：`alert_occurrence.occurrence_key` 唯一键最终裁决；canonical 主键、快照 PK、公告唯一键各自幂等；重放不重复。**不因为 canonical 已存在就跳过评估**（避免上次写入告警前失败的半完成状态）。
- **一条快照触发多条规则**：并发/顺序在单并行度下逐条事务；`AlertSinkCore` 幂等；`outbox` 每 hit 事件。
- **迟到/乱序**：B2 不使用水印/窗口，不依赖到达顺序；桶按 `quoteTime` 计算，晚到的旧快照仍按它自己的桶评估（可能产生旧桶的 occurrence；幂等）；`visible_at` 仍是 as-of 边界。
- **数据不足**（字段缺失、阈值/持仓查询失败、limit 未知）→ 不命中；写 `alert_eval_skip`（rule_code=受影响规则，event_id，reason_code：`QUOTE_PRICE_MISSING`/`QUOTE_CHANGE_PCT_MISSING`/`QUOTE_LIMIT_UNKNOWN`/`LOOKUP_FAILED`/`POSITION_LOOKUP_FAILED`/`WATCH_ITEM_LOOKUP_FAILED`/`POSITION_FIELDS_INVALID`），ledger `invalidCount`/`dlq_count` 可见。

### 6.3 分级、去重、静默（复用 B1，不新造）

- 级别：HIGH（触及止损线/涨跌停）、MEDIUM（阈值、日内大幅波动、成本线、止盈）；B2 无 CRITICAL。`realtime_alert.severity` 来自规则。
- `dedupeKey = {ruleCode}@{version}|{subjectType}:{subjectId}`（由 `AlertHit.dedupeKey()` 生成）；同 key 同桶不重复，桶外按 B1 去重周期/重开策略。
- 静默：`SUPPRESS` 通过 B1 处置接口（MEDIUM：`ALERT_DISPOSE`；HIGH：`RISK_OVERRIDE` + 理由；≤72h、不可超期）；抑制期内命中仍记 occurrence 与计数、`observed.suppressed=true`、**不发任何 outbox**（B1 抑制优先语义）；到期恢复。
- 处理时限 `due_minutes`：HIGH 240 / MEDIUM 1440（草案）；`overdue`、摘要、`allowedActions` 全由 B1 生成；`close_requires_second_review=0`：REQUEST_CLOSE 填 `closeResult`+`reason`+`basis` 后直接终态（`OVERRIDDEN` 仍需 `RISK_OVERRIDE` + 第二人复核，B1 既有）。
- 通知：无（与 B1 一致）；`alert-events` 只是平台生命周期事件，由 B1 relay 产出，本阶段无消费者（可为后续通知用）。
- 不删除告警；不自动关闭；不自动交易/平仓/改单。

### 6.4 与旧 `risk_alert` / 组合风控的关系

- **不改**旧表/旧接口/旧扫描；既有 `risk_alert` 与 `/trade/risk/alerts` 行为不变。B1 统一列表/摘要里的 `LEGACY_RISK_ALERT` 仍按原样只读展示。
- B2 的 STOP_LOSS/TAKE_PROFIT 复用**同一组合配置**（`portfolio_item`/`portfolio_risk_limit`），但数据源是盘中快照，写 B1 生命周期表；两者对同一持仓可能并存（例如旧日终扫描的 STOP_LOSS 与 B2 的 POSITION_STOP_LOSS）。区别：旧行 `legacyReadOnly=true`、无 `family`、没有 occurrence/处置；新行 `family=MARKET_QUOTE`、有完整 occurrence/证据/处置。
- **默认展示**：FE-6 行情事件页只查 `family=MARKET_QUOTE`（不混入 legacy）；风险中心统一列表可即过滤也可看全部（B2 只给 `family` 参数，不改变 B1 默认 SQL 语义）；摘要新增分 family 的计数（§10）。是否停用旧 STOP_LOSS/TAKE_PROFIT 扫描、是否将 legacy 纳入 market family 迁移 → 未决（§16），不在 B2 改旧生产方。
- **不新设** `event_impact`、`news_event`、`quant_watchlist` 等被大设计建议但本版用更精简命名的表（说明：`market_watch_item` 取代 `quant_watchlist(_item)` 的 POC 形态：集合关注、无多列表、无用户归属；`announcement_event*` 取代 `news_event*`；`event_impact` 明确不建）。

### 6.5 时间与价格精度

- 价格类统一 BigDecimal（字符串入、字符串出）：比较用原值（scale 4~6）；显示 4 位（ETF 源 3 位也按源精度保留 4 位字符串不丢值）；涨跌幅百分数值 scale 4 以上；金额 2 位。遇 NaN/空字符串/`-` → null，不转 0。
- 一条 quote 快照的 `quoteTime` 是源侧时间；`tradeDate` 为其上海日期；B0 未来时间闸门 60s 仍生效。
- 交易日按 `market_calendar`；不拿 `occurred_at` 的“今天”猜交易日。

### 6.6 B2-MAY（首版不实现、不阻塞验收）

`QUOTE_MOVE_5M`（5 分钟窗口，需要 Flink keyed 窗口状态/基线）、`QUOTE_VOLUME_SURGE`（放量，需要均量基线）、`QUOTE_NEW_HIGH_LOW`（N 日新高/低，需日线）、`QUOTE_HALTED` / `QUOTE_RESUMED`（需源可靠 halted 状态，当前未验证）、`PORTFOLIO_WEIGHT_BREACH`（单票/总仓位超限，需组合权益估算）、`QUOTE_PRICE_THRESHOLD` 的多档位阈值。任何 MAY 规则必须新 `rule_version`/新 seed，并在实现前确认数据可得、阈值与验收；不在 v1 验收。

---

## 七、官方公告接入、实体关联与待复核

### 7.1 来源与采集（v1 单源：巨潮 CNINFO）

- 只按有效关注范围中的**沪深股票**代码（`market_instrument.asset_type=STOCK` 且市场 SSE/SZSE）查询；`orgId` 来自 CNINFO `szse_stock.json`（按 code 映射，每日缓存/失败保留旧缓存）。ETF/基金不在映射（实测 510300 不在 `szse_stock.json`/`fund_stock.json`）→ **不覆盖、不猜**；API `coverage` 明示 `STOCK_ONLY` 与未覆盖的代码。
- 查询：POST `http://www.cninfo.com.cn/new/hisAnnouncement/query`（`column=szse`、`stock=<code>,<orgId>`、`pageNum/pageSize=30`、`seDate`、`sortName`/`sortType` 按官方返回）；请求头 UA/Referer 按公开访问；单只代码顺序请求；间隔 ≥1000ms；分页直到 `totalAnnouncement` 或 `pageCap`；超过 cap 计 `truncated` 失败（不静默丢）。
- 窗口：查询窗口默认 07:00–23:30（`WATCH_ANNOUNCEMENT_WINDOW_*`）；轮询周期默认 600s；`seDate` 用 `[last_success_date − 1 天, today]` 重叠窗口 + collector 游标按 **`announcementId|code|contentHash`** 去重（不是全局 announcementId|contentHash；新加入关注的 code 可在窗口内被重新查到并建新 link → 待复核）。首次启动若从未成功 → 回溯 `ANNOUNCEMENT_LOOKBACK_DAYS=7`（可配），不抓更早历史（不回溯窗口之前）。
- 解析映射：`announcementId`（官方 id）、`secCode`、`secName`、`orgId`、`announcementTitle`（→ title）、`announcementTime`（ms → Asia/Shanghai，日期精度 → publishedAt 00:00）、`adjunctUrl`（→ `pdfUrl = <官方静态域>/<adjunctUrl>`）、`announcementType`/`announcementTypeName`（→ category 原始值/映射；`announcementTypeName` 为空时用关键词分类 `categoryMethod=KEYWORD_V1` 或 null）、`columnId`、`pageColumn`；detail URL：`http://www.cninfo.com.cn/new/disclosure/detail?stockCode=<secCode>&announcementId=<id>&orgId=<orgId>&announcementTime=<ms>`。
- `url` 必须是官方域名（`www.cninfo.com.cn` 详情；`static.cninfo.com.cn` PDF）；Flink 校验 host/协议，非法 → DLQ `ANNOUNCEMENT_URL_INVALID`；`source` 必须 `CNINFO`（否则 DLQ `ANNOUNCEMENT_SOURCE_UNSUPPORTED`）。
- **不抓 PDF 全文**、不存全文；`excerpt` 只来自源返回的标题性摘要（≤1000），可 null；`category` 仅作标题关键词归类，标注 `categoryMethod`（不是影响判断）。

### 7.2 公告事件契约（B0 topic `announcement-events`，30 天）

Envelope：`eventId=ANN-…`、`type=ANNOUNCEMENT.PUBLISHED`、`source=market-collector`、`subject=CNINFO:<announcementId>`、`occurredAt=publishedAt`、`publishedAt`=采集发布时刻、`schemaVersion=1.0`。

| data 字段 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `announcementId` | string | 是 | CNINFO 官方 id（≤64） |
| `source` | string | 是 | `CNINFO` |
| `code` / `codes` | string / string[] | 是 | 该次查询的官方 `secCode`（`codes=[code]`；v1 不解析多标的） |
| `title` | string | 是 | 官方标题（≤500） |
| `url` / `pdfUrl` | string | 是/否 | 官方详情链接 / 官方 PDF（若 `adjunctUrl` 有） |
| `publishedAt` | ISO-8601 +08:00 | 是 | 官方日期（00:00 +08；`publishedAtPrecision=DATE`） |
| `fetchedAt` | ISO-8601 +08:00 | 是 | 采集时间 |
| `contentHash` | 64 hex | 是 | 稳定字段哈希（不含 code/fetchedAt）：`sha256(source\|announcementId\|title\|publishedAt\|pdfUrl)` |
| `excerpt` | string / null | 否 | 源标题性摘要（≤1000） |
| `category` | string / null | 否 | 源类目或关键词归类 code |
| `categoryMethod` | string / null | 否 | `SOURCE` / `KEYWORD_V1` / null；`categoryRuleVersion` |
| `isPoc` | boolean | 是 | v1 公告为官方公开源，仍标 `isPoc`（非正式授权源） |

- **eventId**：`ANN-` + `sha256(canonical_json(data))[0:24]`（data 含 code/`fetchedAt`）。同一载荷重发 → 同 eventId；重新采集（新 `fetchedAt`）→ 新 eventId 但同 `contentHash` → `announcement_event`/revision 幂等（不新增 revision/待复核）；同一公告被两个关注代码查到 → 两个 eventId（各带一个 code）但同 `announcement_key`/`content_hash`（不产生假 revision）；内容变化 → 新 contentHash → revision+1。
- **不按名称/标题关联**：`codes[]` 只来自源 `secCode`；`secNameList` 实测 null，多标的未解析；以官方代码精确匹配 `market_instrument`/持仓/关注；无法匹配 → `NOT_LINKED`/不关联。

### 7.3 实体关联（唯一依据：官方代码）

- 对公告的 `codes[]` 每个代码：① 查 `market_instrument` 存在且为 `STOCK`（不存在 → 不关联；记入详情 `unmappedCodes`，不猜名称/代码）；② 是否在有效关注范围：有持仓（`trade_position.qty_total>0`）或手工关注（`market_watch_item.enabled=1`）→ 有则建 `announcement_event_stock`（`announcement_key`,`code` 唯一），`link_status=ACTIVE`；无则不建（公告 `NOT_LINKED`，不进待复核）。
- 每条 link 保存关联时事实快照（`holdings_json`）：每个持有账户 `{accountId, qtyTotal, qtyAvailable, costPrice, portfolioIds（账户 ACTIVE 组合，及该 code 的 portfolio_item 所属组合）, marketValue, weightPct, priceUsed, priceQuoteTime, priceSource, priceStale, weightBasis, weightNullReason}`；`watch_json`：`{enabled, alertBelowPrice, alertAbovePrice, changePctAbs, note}`（无手工行则 null）；`why` 文本（“持有：SIM-001 600 股，成本 10.58，组合 PF-001；手工关注”）。
- **权重**：`weightPct = 持仓市值 / 账户权益`（0~1 字符串 4 位）；权益=`trade_account.cash_total` + 该账户所有持仓 `qty×最新快照价`（取 visible_at ≤ 关联时刻的最新快照）；**任一持仓缺快照/价格** → `weightPct=null` 并写 `weightNullReason`（不填 0）；用到的快照注明来源/时间/stale。`portfolioIds`：该账户所有 ACTIVE 组合；`portfolioItemIds`：其中 `portfolio_item` 含该 code 且 enabled=1 的组合。`why` 存文字但字段事实同时结构化。
- **关联时机**：评估时（`linked_at=now`，`visible_at` 处理时）；之后持仓变化不重写 link（快照事实）；当前持仓看 `/quant/market/watchlist`；详设 §7.8。若公告 revision 到达：只对 `data.codes` 中当前有效范围命中的 link 保持/新建 ACTIVE；MISASSOCIATED 不自动复活；out-of-scope 旧 link 不新增、不改旧状态。
- **误关联**：`MARK_MISASSOCIATED` 需 `code`（须是该公告 ACTIVE link）+ `reason`；该 link `link_status=MISASSOCIATED`（`misassociated_by/at/reason`），公告 `review_status=MISASSOCIATED`；`REOPEN_REVIEW` 仅把当前有效范围内的 MISASSOCIATED link 恢复 ACTIVE（out-of-scope 保留原状态）。

### 7.4 待复核状态机与动作

```text
  (无 link) NOT_LINKED
  新 link（含同 hash 新 code / 新加入关注且公告在查询窗口内） → PENDING_REVIEW（清 reviewed 字段）
  PENDING_REVIEW ──MARK_REVIEWED────────► REVIEWED
  PENDING_REVIEW ──MARK_MISASSOCIATED──► MISASSOCIATED（选中的 link 标 MISASSOCIATED）
  REVIEWED / MISASSOCIATED ──REOPEN_REVIEW──► PENDING_REVIEW（仅当前有效范围内 MISASSOCIATED link 恢复 ACTIVE；清 reviewed 字段）
  新 contentHash（新 revision）：仅 data.codes 中当前 in-scope 且 ACTIVE 的 link 参与；存在 → PENDING_REVIEW（清 reviewed 字段）；
    MISASSOCIATED 不自动恢复；out-of-scope 旧 link 保留原状态；无 in-scope ACTIVE link → 保持 MISASSOCIATED / NOT_LINKED
```

| 动作 | 允许起始状态 | 权限 | 必填 | 效果 |
|---|---|---|---|---|
| `MARK_REVIEWED` | PENDING_REVIEW | `ANNOUNCEMENT_REVIEW` | —（note 可选） | review_status=REVIEWED，reviewed_by/at；移出待复核 |
| `MARK_MISASSOCIATED` | PENDING_REVIEW | `ANNOUNCEMENT_REVIEW` | `code` + `reason` | 该 link MISASSOCIATED；review_status=MISASSOCIATED；移出待复核 |
| `REOPEN_REVIEW` | REVIEWED / MISASSOCIATED | `ANNOUNCEMENT_REVIEW` | `reason` | review_status=PENDING_REVIEW；仅当前有效范围内的 MISASSOCIATED link 恢复 ACTIVE（out-of-scope 保留原状态）；清 reviewed 字段；pending_since=now |

- 所有动作：`requestId`（客户端 UUID，`(announcement_key, request_id)` 唯一）必填；重复请求返回原 action（`idempotent=true`），不重复写；缺 `X-User-Name` → 1000；状态不允许 → 1000 且不改数据；无 DELETE 接口；历史 append-only。
- 每次动作写 `announcement_review_action`：`seq` 自增（as-of 排序）、`action_id`、`announcement_key`、`action`、`code`、`request_id`、`operator`、`operator_roles`、`note`、`reason`、`from_status`、`to_status`、`state_after_json`（reviewStatus/reviewedBy/reviewedAt/reviewNote/pendingSince/linkStatuses）、`created_at`；并镜像 `audit_log`（`operation=ANNOUNCEMENT_<ACTION>`，`entity_type=ANNOUNCEMENT`，`entity_id=announcement_key`）。
- 读接口不提供 as-of（v1）：`review_status` 为当前值；`pendingSince`/`firstVisibleAt` 等时间可查；存储已具备 `seq` + `state_after_json`（后续可加 asOf）。
- 待复核队列默认 = `review_status=PENDING_REVIEW`（有 in-scope link 的公告）；`MARK_REVIEWED`/`MARK_MISASSOCIATED` 后不再排队；新 revision 仅在仍有 in-scope ACTIVE link 时再次进入；**任何新 link（含同 hash 新 code / 新加入关注窗口内）必然回 PENDING_REVIEW 并清 reviewed 字段（即使此前 REVIEWED/MISASSOCIATED）**；MISASSOCIATED 链接不因 revision 自动复活；collector 游标按 announcementId|code|contentHash；不回溯窗口之前公告。

### 7.5 事实 / 推断 / 证据 / 动作（不可混淆）

- **事实**：标题、官方来源（CNINFO）、`announcementId`、`url`/`pdfUrl`、`publishedAt`（日期精度）、`fetchedAt`、官方代码（`codes`）、源类目/关键词归类（带 method）。没有的字段为 null，不编造。
- **关联**：官方代码对应当前持仓/手工关注（账户、数量、成本、组合、权重及价格来源/stale、`why`）；关联是事实，不是“利好/利空”。
- **推断**：v1 **不做**任何自动影响判断、情绪、方向、概率。`inferences: []` + `inferenceNotice`（“第一版不做影响判断、情绪分数、涨跌预测或目标价；本栏为空”）。UI 不得用颜色/排序暗示利好利空。
- **证据**：官方原文入口（详情/PDF）；关联快照与数据时间/来源（行情上下文，带 stale 标记）；行业/历史同类事件对照 v1 不做（`sectorComparison=null` + 原因：行业数据 PHASE3-07 才接入）；明确「相关性不代表因果」；`evidenceAsOf` 为读取时刻。
- **动作**：`OPEN_ORIGINAL`（前端打开官方链接，只读）、`MARK_REVIEWED`、`MARK_MISASSOCIATED`、`ADD_TO_WATCHLIST`（调 watchlist PUT）、`CREATE_DECISION_DRAFT`（v1 `allowed=false`，reason=`PHASE3-06 提供`）。不出现“自动买入/卖出/自动下单”。

---

## 八、数据模型、迁移与权限（概要；DDL 见详设 §2）

| 表 | 用途 | 关键约束 |
|---|---|---|
| `market_watch_item` | 手工关注 + 阈值（持仓自动不落表） | PK `code`；`enabled`；`alert_below_price/alert_above_price/change_pct_abs/note`；`created_by/updated_by` |
| `market_quote_snapshot` | 有效快照规范化投影（按 event_id） | PK `event_id`；`code/trade_date/price/prev_close/change_pct/volume/amount/high/low/limit_up/limit_down/halted/quote_time/fetched_at/source/is_poc/stale/stale_reason/received_at/visible_at/is_replay/run_id`；索引 `(code,quote_time)`、`(trade_date,code)`、`visible_at` |
| `market_data_source_state` | 来源采集健康/降级 | PK `(source_key,scope_key)`；`last_attempt_at/last_success_at/consecutive_failures/degraded/degraded_since/last_error_code/last_error_msg/last_ok_meta_json/cursor_json` |
| `announcement_event` | 一条官方公告（source+announcementId）当前状态 | PK `announcement_key`；UNIQUE `(source,source_announcement_id)`；`title/url/pdf_url/published_at/published_at_precision/category/category_method/category_rule_version/excerpt/codes_json/first_fetched_at/first_visible_at/latest_fetched_at/latest_content_hash/latest_revision_no/latest_event_id/review_status/pending_since/reviewed_by/reviewed_at/review_note` |
| `announcement_revision` | 按内容哈希的修订（append-only） | PK `(announcement_key,revision_no)`；UNIQUE `(announcement_key,content_hash)`；`title/excerpt/fetched_at/visible_at/event_id(first)/created_at` |
| `announcement_event_stock` | 公告—代码关联（官方代码 ∩ 持仓/关注） | PK `(announcement_key,code)`；`link_status(ACTIVE/MISASSOCIATED)`、`holdings_json`、`watch_json`、`why`、`linked_at`、`misassociated_by/at/reason` |
| `announcement_review_action` | 公告复核动作（append-only、幂等、as-of seq） | PK `action_id`；UNIQUE `(announcement_key,request_id)`；`seq` 自增唯一；`action/code/operator/note/reason/from_status/to_status/state_after_json/created_at` |
| `alert_rule`（既有表追加行，不改结构） | B2 规则目录（`family=MARKET_QUOTE`） | 6 条 v1.0 种子（§6.1）；B1 loader 按 family 过滤（§9） |
| 复用（不新增表） | `realtime_alert`/`alert_occurrence`/`alert_disposition`/`alert_suppression`/`alert_event_outbox`/`alert_eval_skip`；`stream_event_record`/`stream_dlq_event`/`stream_job_run`；`audit_log`（镜像） | 表结构不改；B2 只按既有语义写 |

- 迁移：`file/phase42_market_watch_announcement.sql`（`USE hakira_ledger;`；`CREATE TABLE IF NOT EXISTS`；B2 `alert_rule` 种子 `INSERT IGNORE`；不 ALTER 旧表；登记 `scripts/db-init.sh`；复跑幂等）。
- 权限：`file/phase42_market_watch_announcement_rbac.sql`（hakira_auth，手工执行，不入 db-init）：新增 `WATCHLIST_MANAGE`（关注/阈值维护）、`ANNOUNCEMENT_REVIEW`（公告复核动作）；默认 ADMIN、AUDITOR 获得，TRADER 只读（与 B1 一致；待确认）；读 `/quant/market/**` 复用 `ALERT_VIEW`；market 告警处置复用 B1 `ALERT_DISPOSE`/`ALERT_CLOSE_REVIEW`/`RISK_OVERRIDE`。
- **不建**：`event_impact`、`quant_watchlist(_item)`、`news_event(_stock)`、额外规则/处置/告警表（理由见 D11/D15/§6.4）。

---

## 九、复用 B0/B1 与 B1 兼容性小改（摘要，细则见详设 §1.4 / §6.2）

| 改动 | 位置 | 对 B1 的影响 |
|---|---|---|
| B1 规则加载按 family 过滤：`RuleCatalogLoader.loadEnabled` 的 SQL 限定 `family IN (B1 四类)`（或校验器忽略非 B1 family） | Flink `risk/job/RuleCatalogLoader` + `RiskRuleCatalog` | 默认行为不变（当前 enabled 全是 B1 规则）；不做此改动则 B2 种子会让 B1 启动 `RULE_CATALOG_MISMATCH`；B1 单测新增「MARKET_QUOTE 行被忽略」 |
| `RiskRunLedger` jobCode 参数化（旧构造函数/默认常量仍 `STREAM_RISK_REVIEW`） | Flink `risk/ledger/RiskRunLedger` | B1 行为/作业名/账本不变；B2 用 `STREAM_MARKET_REVIEW` 复用同账本 SQL |
| `AlertJdbcSink` 规则查找注入（默认 `RiskRuleCatalog::get`；新 overload 用 `MarketRuleCatalog`；**`RuleLookup extends java.io.Serializable`**、静态无捕获方法引用） | Flink `risk/sink/AlertJdbcSink` | B1 不传新参数行为不变；B2 复用 `AlertSinkCore`（不复制）；加 `AlertSinkSerializationTest`（`InstantiationUtil` 往返 + `env.getStreamGraph().getJobGraph()` 真实 job graph 构建，B1 默认构造也不坏） |
| `/quant/realtime/alerts` 与 `/summary` 增加可选 `family` 过滤（逗号分隔，默认 null=全部）；`/rules` 可加可选 `family` | quant `AlertMapper`/`RealtimeAlertService`/controller | 默认结果含 B2 告警（统一告警），`family` 只做附加过滤；B1 既有参数/响应字段不变；B1 既有测试需按需补 family 用例并确认不依赖总数为 12 |
| 新增 `/quant/market/alerts/{alertId}/evidence`（market 专属证据） | quant 新 `MarketAlertEvidenceService` | 不改 B1 `/quant/realtime/alerts/{id}/evidence` 的固定分节 |
| B0 canonical/DLQ 写入 SQL 语义复用（建议抽 `CanonicalEventWriter`/`DlqWriter` helper，B0 `StreamEventJdbcSink` 行为不变） | Flink `sink/*` → `contract/*` | 不改 B0 表/行为；B0 测试需保持；不修改 `KafkaOffsets.TOPICS` |
| 不改 `alert_rule` 表结构；不改 `realtime_alert` 等表结构；不改 B1 处置 API/权限 | — | B1 既有状态机/复核/覆盖/抑制/幂等语义完全复用 |

- 所有 B1 兼容改动随 B2 实现提交、附回归测试；在测试报告注明「B1 行为回归通过」。若评审认为不应改 B1 代码：替代方案是为 B2 建立独立规则表并扩展告警元数据解析，但那会重复轮子并引入双规则目录，故本设计选前者。
- **C4 对 B1 计数的影响（v1.1）：** 不传 `family`（默认）时 `/quant/realtime/alerts` 与 `/summary` 把 `MARKET_QUOTE` 告警计入 `realtime` 计数/`byRule` 与列表 `total`（B2 无告警时计数不变；legacy 三计数不受影响）；传 `family` 时只统计匹配 family 的 REALTIME、legacy 三段为 0。`/quant/realtime/rules` 默认由 12 条变 18 条（带 family 可只看 12 条）。B1 依赖总数/计数的测试改为按 family 断言。
- **上线顺序（v1.1）：** ① 先部署 C1–C5 代码（新 Flink jar + quant family 过滤），用 savepoint 重启 B1 作业使其运行 C1 代码（此时仍只有 B1 12 条规则）；② 再执行 `phase42` 迁移（7 表 + MARKET_QUOTE 种子）与 RBAC；③ 再启 B2 作业/collector（collector 先 `WATCH_ENABLED=0` 验证）；④ B1 回归。**不得**在 B1 仍是未含 C1 的旧代码时执行 seed 后重启（会 `RULE_CATALOG_MISMATCH`）。回滚相反：停 B2 作业/collector → `UPDATE alert_rule SET enabled=0 WHERE family='MARKET_QUOTE'` → 回退代码（新表数据保留）。

---

## 十、API 概要（`hakira-ledger-quant`，经 gateway 9000）

### 10.1 端点清单

| 方法与路径 | 权限 | 用途 |
|---|---|---|
| `GET /quant/market/watchlist` | `ALERT_VIEW` | 有效关注列表（持仓+手工合成；含账户/数量/成本/组合、阈值） |
| `PUT /quant/market/watchlist/{code}` | `WATCHLIST_MANAGE` | 新增/更新手工关注与阈值 |
| `DELETE /quant/market/watchlist/{code}` | `WATCHLIST_MANAGE` | 删除手工关注行（不影响持仓自动范围） |
| `GET /quant/market/quotes` | `ALERT_VIEW` | 有效范围每代码的最新快照 + 数据年龄/来源/过期/会话阶段；可按 code 过滤、`asOf`、`stale` |
| `GET /quant/market/summary` | `ALERT_VIEW` | 行情/公告事件中心摘要（会话、关注数、过期数、来源健康、market 告警计数、公告待复核数、覆盖） |
| `GET /quant/market/announcements` | `ALERT_VIEW` | 公告列表（默认有 link；status/code/from/to 过滤；真实分页） |
| `GET /quant/market/announcements/summary` | `ALERT_VIEW` | 公告待复核/已复核/误关联计数 |
| `GET /quant/market/announcements/{announcementKey}` | `ALERT_VIEW` | 公告详情（事实/关联/推断空/证据/动作/复核历史） |
| `POST /quant/market/announcements/{announcementKey}/review-actions` | `ANNOUNCEMENT_REVIEW` | 公告复核动作（MARK_REVIEWED/MARK_MISASSOCIATED/REOPEN_REVIEW；requestId 幂等） |
| `GET /quant/market/alerts/{alertId}/evidence` | `ALERT_VIEW` | market 告警证据（快照/主体/observed/current/timeline；支持 asOf 只读） |
| `GET /quant/realtime/alerts?family=MARKET_QUOTE&…`（B1 既有 + 新可选 family） | `ALERT_VIEW` | market 异动卡片列表（复用统一列表；字段/排序/分页同 B1） |
| `GET /quant/realtime/alerts/{alertId}`（B1 既有） | `ALERT_VIEW` | 告警详情（含 allowedActions） |
| `POST /quant/realtime/alerts/{alertId}/dispositions`（B1 既有） | B1 权限 | 认领/知悉/开始/评论/关闭/抑制等（同 B1 动作矩阵） |

- 响应：`Result<T>`（`resultCode/errorCode/errorInfo/data`）；业务失败 `resultCode=1,errorCode="1000"`；时间 ISO-8601 +08:00；`limit` 默认 20（1–100）、`offset≥0`、`total` 真实 COUNT；时间范围 `[from,to)`。
- 错误示例：`无权限: 需要权限 ALERT_VIEW（请重新登录以刷新权限）`、`缺少 X-User-Name`、`代码不存在: 999999`、`阈值不合法：alertBelowPrice 必须小于 alertAbovePrice`、`公告未关联任何持仓/关注，不能复核: <key>`、`当前状态 REVIEWED 不允许动作 MARK_REVIEWED`、`未知公告: <key>`、`asOf 不能晚于当前时间 + 60s`。
- 价格/金额/权重：字符串十进制；未知 null；不得 0 填充。`isPoc/source/sourceNotice` 在 quotes/summary/detail 中返回。
- `asOf`：仅 `/quant/market/quotes` 与 market 告警证据支持（`visible_at ≤ asOf`；参考时刻 `ref=asOf`；未来 >60s → 1000）；公告/关注列表 v1 不提供 asOf。quant market 服务注入 `java.time.Clock`（默认 Asia/Shanghai，测试可固定）用于 now/asOf 未来校验/会话判断；AC-03 的「日历未覆盖→UNKNOWN」用固定 Clock=2027-01-04 单测验证。

### 10.2 关键响应模型（节选；完整字段见详设 §7）

`GET /quant/market/quotes`：`items[]` 每项 = `{code,name,market,assetType,inScope,sources,holdings[],manual{},snapshot{eventId,price,prevClose,changePct,volume,volumeUnit,amount,high,low,limitUp,limitDown,halted,quoteTime,fetchedAt,tradeDate,source,isPoc,visibleAt,staleAtFetch,staleAtFetchReason}, dataAgeSeconds, fetchedAgeSeconds, sessionPhase, freshness, stale, staleReason, thresholds{}}`；顶层 `generatedAt, asOf, source, isPoc, sessionPhase, calendarCovered, sourceHealth, coverage, notice`（`source="EASTMONEY_PUSH2"`、`isPoc=true`）。

`GET /quant/market/summary`：`{generatedAt, source:"EASTMONEY_PUSH2+CNINFO", isPoc:true, sessionPhase, calendarCovered, watchlist{holdingCodes,manualCodes,effectiveCodes}, quotes{withSnapshot,stale,noSnapshotToday}, sourceHealth{quotes{},announcements{}}, alerts{active,bySeverity{},overdue}, announcements{pendingReview,reviewed,misassociated,notLinked,coverage,uncoveredCodes[]}, notice}`。

`GET /quant/market/announcements/{key}`：`{announcementKey, source:"CNINFO", isPoc:true, sourceAnnouncementId, title, url, pdfUrl, publishedAt, publishedAtPrecision, latestFetchedAt, firstFetchedAt, firstVisibleAt, revisionNo, latestContentHash, category, categoryMethod, categoryRuleVersion, excerpt, codes[], unmappedCodes[], reviewStatus, pendingSince, reviewedBy, reviewedAt, reviewNote, links[{code,name,market,linkStatus,linkRole,why,holdings[],watch{},misassociated*}], inferences:[], inferenceNotice, evidence{quoteContext[],sectorComparison:null,sectorComparisonUnavailableReason,disclaimer}, actions[{action,allowed,reason,method,url}], reviews[], revisions[]}`。

`GET /quant/market/alerts/{id}/evidence`（仅 `family=MARKET_QUOTE` 的 alert；其他 → 1000 提示用 B1 证据）：`{alertId, rule{code,version,name,family,severity,params}, occurrences[], quotes[](snapshot + canonicalMissing), scopeAtEval, positionsAtEval, current(仅无 asOf), dispositions[], suppressions[], missing[], notes[], asOf}`。

- 无任何 `sentimentScore`/`targetPrice`/`forecast` 字段；`inferences` 恒 `[]`；`evidence.sectorComparison` 恒 null 且有原因；所有未知值为 null。

---

## 十一、作业、运行账本、运维与观测

### 11.1 Flink 作业 `STREAM_MARKET_REVIEW`

| 项 | 值 |
|---|---|
| job_code / Flink 名 / 包 | `STREAM_MARKET_REVIEW` / `b2-stream-market-review` / `com.hakira.ledger.flink.market.*` |
| 输入 | Kafka `market-quote`（7d）、`announcement-events`（30d）；复用 B0 `EventEnvelopeNormalizer` |
| 并行度 / checkpoint | 1 / interval 30s、EXACTLY_ONCE、timeout 120s、max-concurrent 1、unaligned 关、externalized RETAIN_ON_CANCELLATION、`CHECKPOINT_DIR=file:///flink/checkpoint` |
| LIVE group / logical_run_key | `flink-b2-market-review-live` / `STREAM_MARKET_REVIEW:LIVE`；默认 `--startPolicy latest`（fresh 从 latest 起，不回填） |
| REPLAY group / logical_run_key | `flink-b2-market-review-replay`（不提交位点、不读 LIVE 位点）/ `STREAM_MARKET_REVIEW:REPLAY:<replayKey>`；有界 `--from/--to`（to exclusive），前台 attached，main 写终态 |
| 账本 | 复用 `stream_job_run`：`job_version=phase3-04-v1.0.0`（示例）、attempt 递增、heartbeat ≤30s、stale 判定、reconcile 同 B0/B1 口径 |
| 输出 | `stream_event_record`/`stream_dlq_event`（复用 SQL 语义，`ingest_run_id`=B2 run）、`market_quote_snapshot`、`announcement_event`/`announcement_revision`/`announcement_event_stock`、B1 告警表（via `AlertSinkCore`）、`alert_eval_skip`；更新 `stream_job_run` 计数 `metrics_json` |
| 指标 metrics_json | `quotesSeen/quotesStale/quotesOutOfScope/quotesEvaluated`, `canonicalInserted/canonicalDuplicates`, `snapshotsStored/snapshotDuplicates`, `ruleHits`(按 code), `alertsCreated/alertsReopened/alertsAccumulated`, `announcementsSeen/announcementsNew/announcementsRevised/announcementsDuplicate`, `announcementLinksCreated`, `pendingReviewCreated`, `evalSkips`, `dlqCount`, `startPolicy/freshStart`, `ruleCatalogVersion`, `lastWriteAt` |
| 终态写者 | 同 B0/B1：REPLAY 前台 main 写 SUCCESS/FAILED/CANCELLED；LIVE `flink run -d` 只写 RUNNING，终态由 `market-reconcile-runs` 读 Flink REST 回写（FINISHED→SUCCESS、FAILED→FAILED、CANCELED→CANCELLED、REST 不可达且心跳 >120s→FAILED `HEARTBEAT_TIMEOUT`）；只改 RUNNING 行 |
| 失败重启 | fixed-delay 3 × 10s（同 B0/B1）；耗尽 → FAILED → healthcheck 失败 → `market-up` 新 attempt |

- **canonical 写入**：B2 作业把 B0 `StreamEventJdbcSink` 的规范化/SQL 幂等语义抽出共用（不修改 B0 订阅与表）；`event_id` PK + `(topic,partition,offset)` 唯一裁决；重复 eventId 同 hash → duplicate；不同 hash → `EVENT_ID_CONFLICT` DLQ。**评估不因 canonical duplicate 跳过**。
- **不写回**：不写任何业务表/`risk_alert`/`audit_finding`；不写 `market_watch_item`/`announcement_review_action`（由 quant 写）。

### 11.2 collector watch 线程（现有容器内）

- `data-collector/daily_scheduler.py` 启动时按 `WATCH_ENABLED` 启两个 daemon 线程（`quote_loop`、`announcement_loop`），独立 try/except 与退避；不阻塞/不终止每日 17:35 采集循环；`COLLECT_ON_START` 与 watch 开关无关。
- 线程循环：sleep 到下一个 tick → 计算 sessionPhase → 读有效范围（只读 DB）→ 适配源（同一来源单轮、轮内受控并发、每 worker 限速）→ 组 envelope → Kafka send（`acks=all`）→ 更新 `market_data_source_state`；日志带 `[watch-quote]`/`[watch-announce]` 前缀；异常不抛出线程。
- 环境变量（默认）：`WATCH_ENABLED=1`、`WATCH_QUOTE_ENABLED=1`、`WATCH_ANNOUNCEMENT_ENABLED=1`、`WATCH_QUOTE_POLL_SECONDS=60`、`WATCH_QUOTE_REQUEST_INTERVAL_MS=500`、`WATCH_QUOTE_CONCURRENCY=8`、`MARKET_QUOTE_STALE_AFTER_SECONDS=300`、`WATCH_ANNOUNCEMENT_POLL_SECONDS=600`、`WATCH_ANNOUNCEMENT_REQUEST_INTERVAL_MS=1000`、`WATCH_ANNOUNCEMENT_WINDOW_START=07:00`、`WATCH_ANNOUNCEMENT_WINDOW_END=23:30`、`WATCH_ANNOUNCEMENT_LOOKBACK_DAYS=7`、`WATCH_ANNOUNCEMENT_PAGE_CAP=5`、`WATCH_HTTP_TIMEOUT_SECONDS=10`、`WATCH_MAX_BACKOFF_SECONDS=1800`。

### 11.3 运维脚本 `scripts/market-ops.sh`（配套 `market_ops.py`）

| 子命令 | 动作 |
|---|---|
| `market-up [--savepoint <path>] [--start-policy latest\|earliest] [--triggered-by <user>]` | 先 reconcile 旧 LIVE；查 Flink REST 是否已有 `b2-stream-market-review` RUNNING；否则 `flink run -d -c com.hakira.ledger.flink.market.job.MarketReviewJob …jar --mode LIVE`；等账本 RUNNING；写 triggered_by |
| `market-status` | Flink REST 作业/checkpoint + 最近 `stream_job_run`（STREAM_MARKET_REVIEW）+ 24h 快照/告警/公告计数（只读） |
| `market-cancel [--savepoint]` | `flink cancel [-s dir]` → 轮询 CANCELED → reconcile 写 CANCELLED + finished_at |
| `market-replay --from <json> --to <json> [--replay-key <key>]` | 前台 attached 有界 REPLAY（独立 group、不提交位点、main 写终态）；失败非 0 |
| `market-reconcile-runs [--run-id] [--stale-seconds 120]` | 仅 `job_code=STREAM_MARKET_REVIEW AND status IN (RUNNING,PENDING)` 按 Flink REST/心跳回写 |
| `source-status` | 读 `market_data_source_state` + 近 24h 快照/公告/待复核计数（只读） |
| `watchlist-dump [--source HOLDING\|MANUAL]` | 打印有效关注范围/阈值（只读 SQL） |
| `dlq-list [--limit 50]` | 列出 `stream_dlq_event` 中 `market-quote`/`announcement-events` 的 OPEN 行（只读） |
| `rule-list [--enabled]` | 打印 `alert_rule where family=MARKET_QUOTE`（只读） |

- `scripts/market_ops.py` 用 `docker exec hakira_ledger_mysql mysql -N -B` 执行只读 SQL（风格同 B0/B1，不硬编码新密码）。`outbox-retry` 复用 B1 `realtime-ops.sh outbox-retry`；`resolve-dlq` 复用 B0 `bigdata-ops.sh resolve-dlq`。

### 11.4 健康检查（`scripts/docker-healthcheck.py` 扩展，只读、会话感知）

1. 常驻容器仍 17；Flink JM/TM 既有检查不变；B0 `b0-stream-ingest-normalize`、B1 `b1-stream-risk-review` 仍 RUNNING（回归）。
2. `b2-stream-market-review` 在 `/jobs/overview` 为 RUNNING；最新 `stream_job_run`（`STREAM_MARKET_REVIEW`）RUNNING 且 `heartbeat_at` ≤120s；checkpoint ≤300s（初始按 started_at/heartbeat_at；同 B1）。
3. 来源健康（**只在活跃窗口判失败**）：`sessionPhase==OPEN` 时 `EASTMONEY_PUSH2_QUOTE` 最近一次 `last_attempt_at`/`last_success_at` 不早于 `3×poll + 60s` 且 `degraded=0`；公告窗口（07:00–23:30）内 `CNINFO_ANNOUNCEMENT` 的 `last_attempt_at` 不早于 `2×poll + 60s` 且 `degraded=0`；窗口外只 WARN 不 FAIL（不拿收盘后无请求误报失败）。
4. 只读 API：登录 admin 后 `GET /quant/market/summary` 200 且 resultCode 0；`GET /quant/market/quotes` 200；`GET /quant/realtime/alerts?family=MARKET_QUOTE&limit=1` 200。
5. 近 10 分钟 `collector`、`quant`、Flink JM/TM 的 ERROR/Exception 扫描（沿用既有模式）；`collector` 日志中出现 `[watch-quote]`/`[watch-announce]` ERROR 计入。
6. `docker compose ps` 仍 17 running；不新增服务/卷/网络/topic。

### 11.5 可观测性

- 运行：`stream_job_run`（作业/attempt/metrics）、`stream_dlq_event`（坏事件）、`alert_eval_skip`（字段缺失/查询失败）、`market_data_source_state`（源健康/降级/last_error/last_ok_meta）、`/quant/market/summary`、`/quant/bigdata/stream/jobs` 可见 B2 job（需确认按 job_code 分组，B1 已实现该视图）。
- 业务：`realtime_alert`（family 经 alert_rule）、`alert_occurrence`、`alert_disposition`、`alert_event_outbox`、`announcement_event`/revision/link/review_action、`market_quote_snapshot`。
- 无 Prometheus/Grafana/Alertmanager；无外发通知；指标来自表字段/API/ops 只读命令；持续 ERROR 必须查根因。

---

## 十二、时效目标（不是 SLA；源延迟与平台延迟分开）

| 段 | 定义 | B2 目标 / 测量 |
|---|---|---|
| 源 → 采集 | 官方/源侧时间 `quoteTime` → `fetchedAt` | POC 轮询 60s + 限速；**不承诺**；API 用 `dataAgeSeconds` 展示 |
| 采集 → Kafka 可读 | `fetchedAt` → `receivedAt`（Kafka 记录时间） | 观测（kafka-python 同步 send / acks=all）；不设独立 SLA |
| Kafka → 可见 | `receivedAt` → `visibleAt`（快照/告警入库）与 API 可见 | 目标 p95 ≤60s（B 设计「平台收到快照后页面可见」；后端实测 `visibleAt − receivedAt`；典型秒级）；不足如实记录 |
| 公告采集 → 关联完成 | `data.fetchedAt` → `announcement_event.first_visible_at`/link `linked_at` | 目标 ≤5 分钟（「采集成功后 ≤5 分钟完成关联」）；**不承诺官方发布 → 采集**（轮询周期 600s，另计） |
| 前端显示 | API 已可见 → 浏览器可见 | FE-6 轮询 15–30s；目标端到端 p95 ≤60s（由 FE-6 埋点验证，不在 B2 后端假称完成） |
| 数据年龄 | 展示时刻 − `quoteTime` | API 返回 `dataAgeSeconds`；过期阈值 300s（开市时段）；页面显著展示 |

- 不把 POC 轮询造成的 60s 源延迟藏进「平台延迟」；不把 300s 过期阈值说成实时；不使用「实时行情」字样，统一「公开 POC 快照（非交易所实时）」。

---

## 十三、FE-6 契约（前端由 Kimi 实现；本阶段只给契约）

| FE-6 需求 | B2 提供 |
|---|---|
| 行情与公告事件中心 `/realtime/events` | `GET /quant/market/watchlist`、`/quotes`、`/summary`；`/announcements` 列表/详情/`summary`；`family=MARKET_QUOTE` 的统一告警列表；market 告警证据 |
| 关注列表（持仓自动+手工）与阈值 | watchlist 列表显示 `sources`（HOLDING/MANUAL）、持仓账户/数量/成本/组合、手工阈值/备注；`PUT/DELETE` 需 `WATCHLIST_MANAGE`；无权限按钮禁用并说明 |
| 快照展示来源时间/采集时间/数据年龄/来源/降级 | 每项返回 `snapshot.quoteTime/fetchedAt/source/isPoc`、`dataAgeSeconds/fetchedAgeSeconds`、`sessionPhase`、`freshness/stale/staleReason`、`holdings[]`、`thresholds`；页面醒目标「公开 POC · 非交易所实时」与「休市/截至」 |
| 过期数据保留最后值并警示、不冒充当前实时 | `freshness=STALE/CLOSED_MARKET/NO_SNAPSHOT_TODAY`；`stale` 项页面灰显 + 「数据可能过期，截至 …」；不进入“当前可行动”计数（告警不会由过期快照新建）；`/summary.quotes.stale` |
| actionable 异动卡片（只显示真命中） | `GET /quant/realtime/alerts?family=MARKET_QUOTE&…` 复用 B1 列表/详情（severity/status/occurredAt/dataAsOf/code/accountId/expected/actual/actualImpact/owner/dueAt/allowedActions）；证据走 `/quant/market/alerts/{id}/evidence`；不按涨跌颜色推断买卖方向 |
| 异动处置（认领/知悉/开始/评论/升级/关闭/抑制） | `POST /quant/realtime/alerts/{id}/dispositions`（B1 原接口/权限/状态机/复核/覆盖）；`allowedActions` 由后端算；`ACK≠已解决`；无删除；`SUPPRESS` 的 `RISK_OVERRIDE` 规则同 B1 |
| 今日决策台「公告待复核」 | `GET /quant/market/announcements/summary`（pendingReview 等）/`/quant/market/summary`；卡片 `subjectRef={type:"ANNOUNCEMENT",id:announcementKey}`；可进入公告详情；无数据时“今天无需行动” |
| 公告详情固定分节 | 事实（标题/来源/原文链接/公告 ID/发布时间/采集时间/代码/类目）、关联（账户/持仓/成本/组合/权重/为何相关）、推断（固定空+说明）、证据（行情上下文+stale+「相关性不代表因果」；行业对照 null+原因）、动作（阅读原文/已复核/误关联/加入关注/人工决策草稿=PHASE3-06 禁用） |
| 公告动作 | `POST …/review-actions`（`requestId` 幂等；`allowedActions` 同样由后端按状态+权限计算）；加入关注=`PUT /quant/market/watchlist/{code}`（另需 `WATCHLIST_MANAGE`）；无 DELETE |
| 无情绪分数/预测/目标价 | 响应无这些字段；不显示 sentimentScore/targetPrice/涨跌预测；不展示未经批准的媒体源/新闻流；来源失败仅显示来源异常与重试/上次成功 |
| 轮询/失败/降级 | 告警/公告 15–30s，行情可 30–60s；页面隐藏暂停、恢复先刷新、失败保留旧数据并标“可能过期+重试”；不把旧数据说成实时；`summary.sourceHealth` 显示降级原因/上次成功 |
| 数据健康卡片 | `/quant/market/summary`：`sessionPhase`、`calendarCovered`、`quotes.stale/noSnapshotToday`、`sourceHealth`、`coverage`（STOCK_ONLY/uncoveredCodes）；可提示「ETF 公告未覆盖」 |
| 空态 | 无关注→引导添加手工关注；无快照→“暂无今日快照/来源降级”；无待复核公告→“今日无待复核公告”；无 market 告警→空列表，不伪造计数 |

- 契约不实现前端；`frontend/` 不改。实现后 FE-6 按约定跑 typegen/typecheck/unit/build/E2E（真实网关只读；写动作需单独授权）。

---

## 十四、实施步骤与排期（W5–W6，2 周；单源 POC）

| 步骤 | 内容 | 产出/自检 |
|---|---|---|
| 1 | `file/phase42_market_watch_announcement.sql`（7 表 + B2 规则种子）+ RBAC 迁移；登记 `db-init.sh`；复跑两次幂等；B1 loader family 过滤兼容小改 + 回归 | 表/种子/权限存在；B1 作业仍能启动通过校验；旧表无变化 |
| 2 | collector watch 模块（scope/session/quote/announcement/envelope/state/publish/loops）+ `daily_scheduler` 线程入口 + `requirements.txt` kafka-python + compose env + 单测 | 合成/夹具测试；限速/退避/状态；不发假数据 |
| 3 | Flink 作业骨架（parse/normalizer、canonical+DLQ helper、快照表、账本、ops `market-up/status/reconcile`）+ 运行 | LIVE RUNNING；canonical/快照可查；账本可见 |
| 4 | 规则目录（seed 校验）+ 评估纯函数 + 桶 key + `AlertJdbcSink` 目录注入 + 规则命中写 B1 告警/outbox | 单测边界；AC-04~08 |
| 5 | 公告处理：事件校验、`announcement_event`/修订/关联/待复核 + 账本 metrics | AC-09~10；无假关联 |
| 6 | quant `/quant/market/**` 只读（watchlist/quotes/summary/announcements/evidence）+ 列表/摘要 `family` 过滤 + watchlist 写 | API 200/1000；AC-01~07 |
| 7 | 公告复核 API/权限/幂等/audit_log + RBAC + 页面契约联调（FE-6 只读） | AC-11~12 |
| 8 | healthcheck / ci-local / 验收（AC-01~15）/ 回退步骤；Lead 更新 API-DOCUMENT/INDEX/ROADMAP/ARCHITECTURE/测试报告；FE-6 联调 | 门禁 G3 证据；doc-lint/healthcheck 通过 |

- 两周仅适合单源 POC：步骤 2 的源适配与限速实测最可能顺延（源变更/限流/条款）；B2-MAY 规则与第二源不阻塞验收、不做；若源不稳定，如实降级与记录，不用假数据/媒体源补。
- 每个步骤先可验证再往下；实现 review 前用详设 §10 单测/AC 自检。

---

## 十五、验收标准（AC-01~15；命令/断言详见详设 §10）

（自动化注入只用合成 `TEST-` 事件 + 测试夹具，不调用凭证/委托等业务写接口；真实源联调只读、需网络；写验收需用户另行授权。所有测试事件投递到新 Kafka offset，避免 B0 canonical 坐标冲突。）

| ID | 场景 | 期望 |
|---|---|---|
| AC-01 | 关注范围自动+手工：持仓代码自动在 `/quant/market/watchlist`；`PUT` 600000 设阈值；`DELETE` 后仍有持仓；卖出至 0 且无手工 → 不在范围 | `sources`/阈值/持仓信息正确；范围外不产告警；无全市场代码 |
| AC-02 | 快照事件：向 `market-quote` 注入有效 `MARKET.QUOTE_SNAPSHOT`（有效关注代码） | canonical 可查（sourceEvents/ingest_run_id）；`market_quote_snapshot` 落表；`/quotes` 返回 `quoteTime/fetchedAt/source/isPoc/dataAgeSeconds/sessionPhase`；缺 quoteTime 不发布/计失败；未来时间 DLQ |
| AC-03 | 过期/降级/会话：注入 `stale=true` 快照；构造来源失败状态（夹具/停掉源） | `/quotes` 返回 `stale=true/staleReason`、保留最后值；不产生新告警、ledger `staleQuoteCount` 增加；`/summary.sourceHealth` 显示 `degraded` + 原因/上次成功；恢复清除；非交易时段 `freshness=CLOSED_MARKET`（`sessionPhase=NON_TRADING_DAY/AFTER_CLOSE` 等）不标 FRESH；日历未覆盖 → `UNKNOWN`（**注入固定 `Clock`=2027-01-04 的单元测试验证**：asOf 同刻不被未来校验拒，`sessionPhase=UNKNOWN`/`calendarCovered=false`；不改系统时间，集成验收不用 2027 asOf） |
| AC-04 | `WATCH_PRICE_THRESHOLD` / `QUOTE_DAILY_MOVE`：注入低于手工阈值、`±5%` 以上快照 | 分别产生 MEDIUM market 告警（family=MARKET_QUOTE）；expected/actual/observed 正确；occurrence 指向 quote eventId；低于阈值不命中；同桶重复仅 duplicate |
| AC-05 | 持仓规则：600000 快照 9.90（成本 10.58；PF-001/PF-PAPER 生效阈值） | 命中 `POSITION_STOP_LOSS` HIGH（选中最早触发 -6%/PF-PAPER，observed 有候选）、`POSITION_COST_BREAK`；`actualImpact` 为估算浮动盈亏（有 formula/estimated，不是 0）；无阈值账户不命中 STOP/TAKE；止盈专测用天花板价 |
| AC-06 | 涨跌停/无效字段：price≥limitUp 注入 → `QUOTE_LIMIT_REACHED` HIGH；limit 字段 null → 命中不产生且 `alert_eval_skip(QUOTE_LIMIT_UNKNOWN)`；让代码退出关注范围再注入 → 无新告警 | 只对有效范围；skip 可查；不改旧表 |
| AC-07 | 去重/分级/静默/重开：同 rule+subject 同桶多次快照 → 1 occurrence；下一桶 → 累计；MEDIUM SUPPRESS → 期内无新告警/无 outbox；HIGH 用 ALERT_DISPOSE SUPPRESS 被拒（需 RISK_OVERRIDE）；关闭后新桶命中 → REOPEN；DUE 240/1440 | 复用 B1 语义；`/quant/realtime/alerts?family=MARKET_QUOTE` 可见；`/dispositions` 生效 |
| AC-08 | 重放幂等：`market-replay` 同一 offset 区间两次；REPLAY 新建告警、LIVE 命中 | 第二次不新增 canonical/快照/occurrence/告警（duplicate 增），状态/计数不变；REPLAY 纯告警 `hasLiveOccurrence=0` 默认列表/summary 不含、`includeReplay=true` 可见；后续 LIVE occurrence → 默认可见（B1 语义）；REPLAY run SUCCESS |
| AC-09 | 公告事件/来源/修订：注入 CNINFO 合成公告（有效代码 600000，url 官方域）→ 列表/详情；同公告同内容重复；改 title 同 announcementId 再注入；url 非官方域注入 | 首条 canonical + `announcement_event` + revision 1 + `PENDING_REVIEW`；`publishedAt` 日期精度、`url/pdfUrl` 官方；重复无新行；改内容 revision+1 且重置 `PENDING_REVIEW`；非法 url → DLQ `ANNOUNCEMENT_URL_INVALID` |
| AC-10 | 关联正确：公告 codes 含 600000 + 非关注代码；公告仅含 ETF 510300；多持仓/多关注注入 | 只为 600000 建 link（`holdings_json` 账户/数量/成本/组合/权重；权重缺价时为 null+原因；`why` 正确）；非关注代码不建 link；仅 ETF 公告 `NOT_LINKED` 且 coverage=STOCK_ONLY；未知代码不猜名/不关联 |
| AC-11 | 待复核流程与「无情绪」：`MARK_REVIEWED`、`MARK_MISASSOCIATED`（缺 code/reason 被拒）、`REOPEN_REVIEW`、`requestId` 重放、状态非法动作、缺 X-User-Name | 状态/action seq/state_after_json/audit_log 正确；重复 requestId 幂等且不新增行；**DELETE 类调用不受支持且无副作用（不硬断言 404/405）**；详情 `inferences=[]`、无 sentiment/targetPrice/forecast 字段；`CREATE_DECISION_DRAFT` allowed=false 原因 PHASE3-06 |
| AC-12 | 权限边界：无 ALERT_VIEW 读 → 1000；无 WATCHLIST_MANAGE PUT/DELETE → 1000；无 ANNOUNCEMENT_REVIEW review → 1000；B1 disposition 权限仍适用；缺 X-User-Name | 新权限生效且不绕过；B1 既有 API/权限/状态机回归通过 |
| AC-13 | 时效/数据年龄：注入带 `occurredAt/receivedAt` 的快照/公告并记录首见时间 | 后端 `visibleAt − receivedAt` p95 ≤60s（目标，实测记录）；公告 `firstVisibleAt − fetchedAt` ≤5 分钟（目标）；`dataAgeSeconds` 与 API 计算一致；未达如实记录不篡改口径；源延迟单列 |
| AC-14 | 数据源合规边界：`quotes`/`summary`/`announcement` 列表·摘要·详情**顶层**均含 `isPoc/source/notice`（字段扫描断言）；公告 detail 无情绪字段；模拟 CNINFO 失败 | 不切未批准源、不伪造公告；显示来源异常/上次成功；quotes 始终标 POC、非交易所实时；`sourceHealth`/coverage 正确 |
| AC-15 | 运行与回归：17 容器 running；`b2-stream-market-review` RUNNING；`stream_job_run` 有 STREAM_MARKET_REVIEW 心跳/checkpoint；B0/B1 作业仍 RUNNING；healthcheck 0；ci-local（含 collector 单测）通过；doc-lint 0 error；业务表/旧告警表 checksum 与行数不变 | 无回归；无新增 ERROR；B0 `/quant/bigdata/**` 与其他旧接口行为不变；B1 `/quant/realtime/**` 既有参数/状态机/处置语义不变，**默认统一计数含 MARKET_QUOTE（传 `family=` 可按 family 隔离，C4）**；旧 `risk_alert`/`audit_finding` 不被 B2 写 |

- 验收记录写入 `docs/test/phase3/PHASE3-04-WATCHLIST-MARKET-ANNOUNCEMENT-TEST-REPORT.md`（Lead/测试者在实现后创建；本轮不创建占位文件）。

---

## 十六、风险、限制、未验证与待确认

### 16.1 风险与缓解

| 风险 | 级别 | 缓解 |
|---|---|---|
| 单源 POC 源不稳定/限流/字段变化（push2 已观察到空响应、f86 语义/closed 时间不理想） | 高 | 保守限速+退避+受控并发（轮内 8 worker）；state 降级可见；保留最后快照并标 stale/休市；源适配器可替换；实现前重测并留记录；不承诺正式实时；必要时由用户决定第二源/授权 |
| 公开源条款/合规（无正式开放 API 授权、可能不允许自动化查询/再分发） | 高 | 仅内部 POC、只查关注代码、不抓全市场/PDF 全文、不重分发；用户确认条款；取得授权前不对外；`isPoc` 标识；不绕过限制 |
| 公告只覆盖股票、dev 持仓多为 ETF → 公告中心可能很少内容 | 高（产品预期） | 明示 `coverage=STOCK_ONLY`、ETF「未覆盖」；不伪造/不用媒体源补；后续阶段评估交易所基金公告源或授权 |
| 误报/噪音（阈值太敏感、行情瞬时波动、多组合阈值） | 中 | 桶 occurrence（每桶最多一次）+ B1 去重/静默/重开；阈值新 rule_version；默认 5% 与 300s 过期保守；试运行观察后调；多组合取最早触发并记录候选 |
| 行情过期仍被当“当前价”（用户误读） | 中 | API `freshness/stale/dataAgeSeconds/sessionPhase`；过期不触发新告警；页面灰显+提示；不承诺实时；POC 标识 |
| B1 兼容改动引入回归（loader/ledger/sink/family filter） | 中 | 改动小且默认行为不变；新增 B1 回归测试；实现前跑 B1 单测/回归；`/quant/realtime/**` 既有参数/响应保持；测试报告记录 |
| 公告关联错误（官方代码列表不全/多标的/名称相似） | 中 | 只按官方 `secCode` 精确匹配；不猜名/不解析标题代码；未知 code 不关联；`why`/证据可查；误关联动作可回退 |
| 阈值与旧 `risk_alert` 重复/口径不一致 | 中 | 复用同一组合配置；文档说明差异（盘中快照 vs 日终/成交后扫描）；FE 分 family 展示；是否停旧扫描待用户确认 |
| 两周范围+源适配偏紧 | 中 | 首版只 6 条 MUST 规则、单源、无 LLM；MAY 延后；步骤可独立验证；源问题顺延并如实记录 |
| 公告修订/重复采集导致 review 重置/翻倍 | 低 | contentHash 不含 code/fetchedAt；announcement_key（source+id）唯一；revision 按 hash 唯一；同 hash 幂等；新 hash 才重置 |
| 快照表/事件量增长（POC 小但长期） | 低 | POC 仅关注代码×60s；索引与 MySQL 容量观察；不自动清理；后续阶段（3-05）再定保留/归档 |
| 无账户级数据隔离、无通知、无自动调度（沿用 B1） | 中 | 文档/未决明确；不假称已做；由用户/后续阶段决定 |
| `alert_rule` 追加后 `/quant/realtime/alerts` 默认列表/统计变化 | 中 | 提供 `family` 过滤；B2 文档明示口径；FE-6 风险页按需传 family；B1 既有默认“全部实时告警”语义保留（B2 归入统一告警） |
| 交易日历/源时间/时区错误 | 中 | 统一 Asia/Shanghai；日历未覆盖 → UNKNOWN（不猜交易日）；`occurredAt=源时间`；B0 未来时间闸门；日期精度标注 |

### 16.2 明确限制

- 行情是**公开 POC 的轮询快照**，不是交易所实时、不是逐笔、无 SLA；采集周期 60s、数据年龄阈值 300s，非交易时段不轮询。
- 公告采集依赖 CNINFO 公开查询，无正式 API 文档/协议；仅覆盖沪深股票、仅查询关注代码、仅标题/短摘要/链接（无 PDF 全文）；`secNameList` 未用，多标的公告可能只关联 `secCode`；关键词分类不是影响判断。
- 规则只有 6 条 v1.0；不对全市场、不做 5 分钟/放量/新高/新低/复权/组合权重/复牌/停牌；不预测方向。
- 权重按最新快照与账户现金估算；缺任一持仓快照 → 权重 null（不填 0）；持仓/阈值读取为评估时点，可能有瞬间竞态，已写入 observed。
- 公告列表/详情/关注列表 v1 不提供 as-of 时间旅行；只 quotes 与 market 告警证据支持 asOf；`visible_at` 已记录。
- 当前没有用户级关注列表、账户级可见性隔离、通知/升级/值班；`ALERT_VIEW` 可看全部账户关注/持仓（同 B1 现实）。
- B2 不写 `data_snapshot` / `data_quality_result`（日终行情质量/全市场快照在 PHASE3-05）。

### 16.3 未验证 / 未决（待 Lead/用户确认，不阻塞评审）

1. **东财 POC 字段与限速**：`f86` 是否恒为可信来源时间、`f292` 状态含义、限流阈值/错误码；实现前需再实测并留证；若 `f86` 不可用或源不稳定，源适配器无法满足「有来源时间」，需用户确认替代公开源（当前单源约束）。
2. **公开源 ToS/条款**：CNINFO 与东方财富公开接口是否允许该频率/方式内部使用；正式/对外前是否需授权/采购；用户确认。
3. **公告覆盖**：ETF 未覆盖是否接受；是否要在后续阶段接入交易所基金公告或采购。
4. **多组合阈值合并**：取「最早触发」是否符合口径，还是指定一个主组合/只挂 portfolio_id 告警；是否改旧 `risk_alert` 接管。
5. **新权限分配**：`WATCHLIST_MANAGE`、`ANNOUNCEMENT_REVIEW` 默认 ADMIN/AUDITOR（TRADER 只读）是否符合；是否允许 TRADER 管理关注/复核公告。
6. **统一告警口径**：B2 告警进 `/quant/realtime/alerts` 默认列表/摘要（统一告警）是否接受；FE-6 风险页是否要默认排除 `MARKET_QUOTE`；`family` 过滤的默认行为确认。
7. **`halted`/停牌/复牌、5 分钟窗口、放量、新高低、组合权重** 等 MAY 规则是否在首版后追加（需要源字段验证/新 rule_version）。
8. **旧 STOP_LOSS/TAKE_PROFIT 扫描与 B2 并存**：是否接受一段时间的双提示；何时停旧扫描（需改 trade 代码/审批，不在 B2）。
9. **公告 as-of / 复核历史时间旅行**、用户级关注列表、账户级隔离、通知渠道 → 后续阶段。
10. **公告多标的**：`secNameList` 字段当前实测 null；是否要引入更完整的官方多标的映射（可能需交易所源）。
11. **快照保留/清理策略**：POC 不清理；后续阶段定 retention。
12. **轮询默认值**：60s/600s/300s/1s 间隔是否接受（源限流可能要求更保守）。

---

## 十七、变更记录

| 版本 | 日期 | 变更 |
|---|---|---|
| v1.0 | 2026-12-27 | 首版：PHASE3-04（B2）总体设计 — 目标/非目标/边界、现状与设计前实测（东财 push2/CNINFO 字段、ETF 不覆盖、多组合阈值）、架构与写入边界、关注范围与阈值、行情快照适配/时效/降级/ToS、6 条 v1.0 规则与 B2-MAY、CNINFO 公告接入/实体关联/待复核状态机、7 张新表与 B1 兼容小改、API 概要、作业/账本/ops/healthcheck、时效口径、FE-6 契约、实施步骤、AC-01~15、风险/限制/未决 |
| v1.1 | 2026-12-27 | 按 Lead/b0-reviewer 独立评审（5 blocking + 5 澄清）：RuleLookup Serializable 与序列化测试；revision 仅按 in-scope∩data.codes 恢复/不复活 MISASSOCIATED/out-of-scope 保留；新 link 必回 PENDING_REVIEW、collector 游标 announcementId\|code\|contentHash、不回溯窗口前公告；quotes/summary/公告顶层 isPoc/source/notice 字段与扫描；注入 Clock + AC-03 固定 Clock 单测；pct 非法 skip 口径统一；AC-11 不硬断言 404/405；§4.1 启动顺序；C4 计数影响与上线/回滚顺序 |
| v1.2 | 2026-12-27 | 实现 review 定稿：observed scope 用 manual:boolean + manualThresholds:object（原 manual 对象改名）；其余不变 |
