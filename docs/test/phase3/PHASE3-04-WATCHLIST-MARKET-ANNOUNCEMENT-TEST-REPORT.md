# PHASE3-04 持仓/关注行情与官方公告事件中心（B2）— 测试报告

> **版本：** v1.1 · 2026-12-27
> **阶段：** PHASE3-04（三期 B2）
> **状态：** 🧪 实现完成；设计 v1.2、实现独立 review **APPROVE**（首轮 4 blocking 已关闭）；**待用户验收**；AC 证据矩阵 **PASS 3 / PARTIAL 11 / NOT VERIFIED 1**
> **依据：** [设计](../../design/phase3/PHASE3-04-WATCHLIST-MARKET-ANNOUNCEMENT-DESIGN.md)（v1.2） · [详细设计](../../detailed-design/phase3/PHASE3-04-WATCHLIST-MARKET-ANNOUNCEMENT-DETAILED-DESIGN.md)（v1.2）
> **关联：** [PHASE3-03 测试报告](PHASE3-03-REALTIME-LEDGER-RISK-TRADE-REVIEW-TEST-REPORT.md) · [阶段步骤与排期](../../design/phase3/THIRD-PHASE-STAGE-PLAN-DESIGN.md)

## 一、结论

PHASE3-04 B2 已按 v1.2 设计实现并部署到 dev：7 张新表 + 6 条 MARKET_QUOTE 规则（alert_rule 共 18）、quant `/quant/market/**` 10 端点与 family 过滤、Flink `STREAM_MARKET_REVIEW`、collector watch 模块、market-ops/healthcheck/ci-local。实现经过独立 review：首轮 REQUEST_CHANGES（4 blocking），修复后 focused 复核 **APPROVE**；设计 v1.1/v1.2 另经独立 review 通过。

- **测试**：flink 206（B1 原 152 + B2/C1-C5；新增 MarketQuoteProcessTest 9 / MarketIngestFunctionTest 4 等）、quant 114（原 86 + market 28）、collector 147（原 25 + watch 122）；`ci-local --no-smoke` 通过（含 collector watch 单测）；设计所述流程最低的单元覆盖已具备。
- **部署顺序已按 C1-first 执行**：savepoint 停 B1（旧 4ec3…）→ 用 C1 兼容 jar `risk-up --savepoint` 恢复（新 608b… / runId SJR-20261227-005256-a1e8，attempt 6，RUNNING）→ 执行 phase42 迁移（7 表 / 6 MARKET_QUOTE / 总18）→ 重建 quant、collector → 建 topic（market-quote 7d / announcement-events 30d）→ 起 B2（3c82… runId SJR-20261227-010737-c107，attempt2，RUNNING）→ WATCH_ENABLED=1（watch threads started）。
- **首轮 smoke**：向 market-quote 注入 TEST-B2-Q-0001（600000，price 9.90，changePct −8.42）→ canonical 可查、quotes 有快照、family=MARKET_QUOTE 出现 3 条告警：POSITION_STOP_LOSS HIGH / POSITION_COST_BREAK MEDIUM / QUOTE_DAILY_MOVE MEDIUM。向 announcement-events 注入 TEST-B2-ANN-0001 → canonical + PENDING_REVIEW + link 600000 HOLDING（weightPct null 有原因）+ isPoc/source/notice 字段。
- **修复后复跑**：新桶 TEST-B2-Q-0002（quoteTime 2026-12-24 14:58）后 3 条告警 occurrence_count 各 2；actualJson unrealizedPnlPct 已是 **−0.06427**（ratio 5 位），evidence scopeAtEval 为 `{manual:false, holding:true, inScope:true, holdingAccounts:['SIM-001'], manualThresholds:null}`。
- **未完成**：AC-01~15 已有首轮 live 证据矩阵（3 PASS / 11 PARTIAL / 1 NV，见 §七）；未 live 验的还包括 B2 REPLAY、处置/抑制/REOPEN、degraded/恢复、无阈值账户、多持仓/多关注、真实 collector 时延等；数据源联调（非交易日/窗口外）未做。**不宣称验收通过**。

## 二、交付范围（相对 v1.2）

| 范围 | 交付 |
|---|---|
| DB/RBAC | `file/phase42_market_watch_announcement.sql` 7 表 + 6 条 MARKET_QUOTE 种子；`*_rbac.sql`：WATCHLIST_MANAGE / ANNOUNCEMENT_REVIEW；`db-init.sh` 已登记；dev 两次执行幂等 |
| quant | `/quant/market/**`（watchlist GET/PUT/DELETE、quotes、summary、announcements list/summary/detail、review-actions、alerts/{id}/evidence）；`MarketClockConfig`；`RealtimeAlertController`/Mapper/Service 可 optional `family`；`market.quote-stale-after-seconds` |
| Flink | C1 family 过滤、C2 jobCode ledger 重载、C3 可序列化 RuleLookup + sink 注参、C5 canonical/DLQ helper 抽取；`market/**` 包（MarketReviewJob、6 规则、QuoteEvaluate、AnnouncementLink、Canonical/DLQ writer、metrics）；`STREAM_MARKET_REVIEW` |
| collector | `data-collector/market_collector/watch/**`（scope/session/envelope/quote/announcement/state/publish/loops/http）；daily_scheduler watch 线程；requirements 加 kafka-python；147 测试 |
| ops | `scripts/market-ops.sh`+`market_ops.py` 9 子命令；`docker-healthcheck.py` B2 作业/账本/API/来源 session 感知；`ci-local.sh` py_compile + collector 单测；`docker-compose.yml` collector WATCH_* / quant MARKET_QUOTE_STALE_AFTER_SECONDS |

## 三、实现 review 与修复

b0-reviewer 独立复核（只读）首轮 **REQUEST_CHANGES（4 blocking）**，关闭后 **APPROVE**：

1. **lookup 失败仍可命中**：QuoteEvaluateFunction 引入 failedRules/ thresholdsFailed 掩码；watch 失败写 WATCH_ITEM_LOOKUP_FAILED 并屏蔽 WATCH_PRICE_THRESHOLD+QUOTE_DAILY_MOVE；position 失败写 POSITION_LOOKUP_FAILED；threshold 失败仅屏蔽 STOP/TAKE，不影响 POSITION_COST_BREAK；补 MarketQuoteProcessTest 9。
2. **EVENT_ID_CONFLICT 仍下下游**：MarketIngestFunction 在 conflictDlq 分支只计数/写 DLQ 后 return；inserted/duplicate 继续；补 MarketIngestFunctionTest 4（insert/duplicate/conflict）。
3. **unrealizedPnlPct 合同不一致**：按设计示例（v1.2 明确 5 位 HALF_UP）改为 ratio −0.06427，actualJson/测试同步；旧 smoke 行的旧值未迁移，本次用新桶 Q-0002 实证新值。
4. **scope.manual 被阈值对象覆盖**：scope 定稿 `manual:boolean` + `manualThresholds:object|null`（设计 v1.2 同步）；evidence 实测 manual=false、manualThresholds=null。

未发现的 C1–C5/B1 回归：B1 使用 savepoint 恢复后 RUNNING；C4 family 实测 list family=MARKET_QUOTE=3、TRADE_FLOW=6、无 family=32；rules=6/5/18；summary family 过滤 legacy=0。

## 四、验证命令 / 运行证据

```bash
mvn -q -Dmaven.repo.local=.m2repo -pl hakira-ledger-flink test   # 206 tests
mvn -q -Dmaven.repo.local=.m2repo -pl hakira-ledger-quant test    # 114 tests
(cd data-collector && PYTHONPATH=. .venv/bin/python -m unittest discover -s tests -q)   # 147 tests
bash scripts/market-ops.sh market-status
python3 scripts/docker-healthcheck.py
```

- B0 runId `SJR-20261226-232947-1704`（78bed60e…）RUNNING；B1 `SJR-20261227-005256-a1e8`（608b1202…）RUNNING；B2 `SJR-20261227-010737-c107`（3c82d042…）RUNNING；
- B2 ledger（01:09 前）input_count=1/output=3/duplicate=0/dlq=0/checkpoint=3；snapshot=2、announcement_event=1、link=1、market alerts=3（occurrence_count 各 2）；
- 首次 deploy 时曾因缺 topic 让 B2 RESTARTING，创建 topics 后恢复 RUNNING；collector 初始 daily 补采 2183 codes 耗时 ~9 分钟（启动日志导致 healthcheck collector log 检查暂时 FAIL，补采/调度结束后应恢复）；
- **2026-12-27 01:09:56 全量 `docker-healthcheck.py` 全部通过**：B0/B1/B2 LIVE 均 RUNNING，B2 checkpoint=5，collector 启动补采 daily 2183/2183、minute 310 完成（71s）并出现 `next run 2026-12-28T17:35:00+08:00`；来源新鲜度因 NON_TRADING_DAY 仅 WARN。此前 00:54 缺 topic 的 Flink ERROR、collector 启动补采期间日志检查均已过期恢复。

## 五、已知缺口与未验

- **AC-01~15 未逐项矩阵**：本文只覆盖首轮 smoke + 实际修复复跑；仍需逐项补证（watchlist 写/越界范围、缺 quoteTime/未来时间 DLQ、stale/degraded、5 条规则阈值边界、QUOTE_LIMIT、TAKE_PROFIT、桶/REOPEN/SUPPRESS、REPLAY、公告三次 review action、权限负例、SLA 20 条、数据源真实联调）。
- 真实数据源联调不在本轮（non-trading-day / 窗口外，未联网采集）；collector watch 只经过 147 fake 单测与启动 threads 日志。
- `MarketDlqTest`（全 DLQ reason）、`MarketLeadSignTest`（lead sign）尚无；已补 MarketQuoteProcessTest + MarketIngestFunctionTest。
- market-ops `market-replay` 等 B2 操作尚未实跑；仅 unit 与 market-up/status/cancel 走真。
- 旧 smoke 3 条告警的旧 actualJson 仍为 −6.4272（修复前 run 6e18…）；新桶 Q-0002 已写为 −0.06427。需要澄清非迁移历史值；旧值不应作为当前契约证据。
- 测试数据（TEST-B2-Q-0001/0002、TEST-B2-ANN-0001）留在 dev；验收/演示前可标注或清理。
- doc-lint 既有 FE-5/FE-7 2 warning；B2 刚加入时曾 5 warning（PHASE3-04 test report & phase42 registration）；登记后应为 3 warning（PHASE3-04、FE-5、FE-7）→ 具体见文末。

## 六、变更记录

| 版本 | 日期 | 变更 |
|---|---|---|
| v1.0 | 2026-12-27 | 首版：B2 实现 + 设计/实现 review 通过 + 首轮 smoke/修复复跑；待用户验收 |
| v1.1 | 2026-12-27 | 附 b0-reviewer AC-01~15 首轮 evidence matrix（3 PASS / 11 PARTIAL / 1 NV） |

## 七、AC-01~15 独立证据矩阵（b0-reviewer，2026-12-27 01:26 快照）

**汇总：PASS 3 / PARTIAL 11 / NOT VERIFIED 1。** PASS：AC-04、06、11；NOT VERIFIED：AC-08；其余 PARTIAL。

| AC | 判定 | 已有证据 | 缺口 / 最小补证 |
|---|---|---|---|
| 01 | PARTIAL | watchlist 8 codes；PUT/DELETE 600000，sources=HOLDING+MANUAL→HOLDING；600036 out-of-scope 无告警；audit 3 | 未验“卖出至 0 且无手工→不在范围” |
| 02 | PARTIAL | 缺 quoteTime→DLQ + 无 snapshot；未来 occurredAt→DLQ；有效快照 API 字段完整 | 未查有效 quote 的 canonical/sourceEvents/ingest_run_id |
| 03 | PARTIAL | stale 快照仍落表、无评估、quotesStale=1；非交易 CLOSED_MARKET；Clock 单测 UNKNOWN | 未验 source degraded/recovery、OPEN 下 STALE |
| 04 | PASS | WATCH 9.73<9.80 MEDIUM；4.99不中/5.0中；expected/actual/observed manual+manualThresholds；同桶 duplicate/新桶 | 无 |
| 05 | PARTIAL | STOP 9.9452/PF-PAPER、COST −408、TAKE 12.20/PF-001、ratio −0.06427、impact formula | 无阈值账户 STOP/TAKE 不命中未做 |
| 06 | PASS | 11.89 LIMIT_UP HIGH；9.73 LIMIT_DOWN；limit=null → QUOTE_LIMIT_UNKNOWN skip 可查 | 无 |
| 07 | PARTIAL | 同桶 duplicate、下一桶累计、无 ALERT_DISPOSE 被拒 | 未做 SUPPRESS/无 outbox、HIGH 需 RISK_OVERRIDE、REOPEN、DUE |
| 08 | NOT VERIFIED | 无 B2 REPLAY 实跑 | market-replay 同区间两次；duplicate/不改行数/状态；REPLAY 默认隐藏 includeReplay 可见 |
| 09 | PARTIAL | rev1 PENDING、同 hash 无新行、新 hash rev2 重置、非法 URL DLQ | 未明确断言 canonical/publishedAtPrecision/官方 URL/PDF 域 |
| 10 | PARTIAL | 多 codes 仅 link 600000；ETF-only NOT_LINKED+coverage；holdings weight null+原因 | 多持仓/多关注未测 |
| 11 | PASS | MARK_REVIEWED/MISASSOCIATED/REOPEN、幂等、非法状态、缺 X-User-Name、DELETE review-actions 无副作用、inferences=[]、无情绪字段 | announcements/{key} DELETE 未单测（可选） |
| 12 | PARTIAL | 无 ALERT_VIEW 读、无 WATCHLIST_MANAGE PUT、缺 X-User-Name、无 ALERT_DISPOSE disposition、无 ANNOUNCEMENT_REVIEW review | 未测 DELETE watchlist 无权限；B1 旧状态机回归未重跑 |
| 13 | PARTIAL | 合成 quote visible−received n12 avg20.7ms max33ms；dataAgeSeconds 可读 | 真实 collector 源时延/公告 fetched→visible 未测 |
| 14 | PARTIAL | quotes/summary/announcement list·detail 顶层 source/isPoc/notice；无情绪字段；coverage/sourceHealth 字段 | 未验 announcements/summary 顶层；CNINFO 失败→不切源未测 |
| 15 | PARTIAL | 17 容器；B0/B1/B2 RUNNING；B2 ledger/心跳/checkpoint；healthcheck exit=0 | ci-local、doc-lint、checksum 本轮未重跑；旧接口回归未全面 |

**最小补证顺序**：① AC-07 处置/抑制/REOPEN；② AC-08 两次 REPLAY；③ AC-03 degraded+恢复+OPEN stale；④ AC-05 无阈值账户；⑤ AC-10 多持仓/多关注；⑥ AC-13 交易时段真实 collector 时延；顺手 AC-01/02/09/12/14/15。matrix 仅证据缺口，无代码 blocking。

## 八、2026-12-28 运行补记 — 主行情源故障与显式 TENCENT_QT 回退

- 13:00 开盘后 `EASTMONEY_PUSH2_QUOTE` 连续 `HTTP_ERROR`（last success 09:30），healthcheck OPEN 阶段 FAIL；CNINFO 12:32 的 DNS 错误 13:02 自恢复。
- 新增降级路径测试：`test_fetches_tencent_fallback_when_eastmoney_transport_fails`（collector quote adapter；Tencent GBK 解析+source=TENCENT_QT）、`acceptsTencentQtFallbackSourceAndStoresSnapshot`（B2 Flink QuoteData 允许 TENCENT_QT 并落 snapshot）。collector **148/148 PASS**；`mvn -pl hakira-ledger-flink test` PASS。
- 用 savepoint 重启 B2（jobId `e79a27d657d7678495f7168031319ff6`）后，`market_quote_snapshot` 出现 `TENCENT_QT` 行；13:11 一轮 8/8 codesOk（7 条 TENCENT_QT + 159915 仍 `EASTMONEY_PUSH2`）；13:12:47 与 13:18 的 healthcheck 均 exit 0。回退后全量 `ci-local --with-write` exit 0。
- **边界**：主源仍为 EASTMONEY_PUSH2，TENCENT_QT 仅在主源传输失败时使用且 source 明示，不静默改标。这是对 D1「v1 单源」的窄运行例外，**待用户确认是否保留**；若拒绝，回退补丁并接受源故障期间降级 FAIL。详见 PHASE3-11 预审报告 v0.6。
