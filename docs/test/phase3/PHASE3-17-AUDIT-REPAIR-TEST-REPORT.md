# PHASE3-17 审计修复与残留清理测试报告

> **文档 ID：** DOC-PHASE3-17-AUDIT-REPAIR
> **版本：** v1.0 · 2026-12-30
> **阶段：** PHASE3-17
> **状态：** 已执行账务修复、账套残留清理、CASH_MISMATCH 规则修复、审计重跑、12-30 数据集补建
> **上游：** [审计与数据缺口只读复核](PHASE3-17-AUDIT-AND-DATA-GAP-REVIEW-TEST-REPORT.md) · [最终验收报告](PHASE3-17-FINAL-ACCEPTANCE-TEST-REPORT.md) · [INDEX](../../INDEX.md)

## 0. 结果摘要

1. `TEST-FILL-FLINK-1` 的 1,200,000 元测试凭证经核验无任何 `trade_fill`；已通过会计冲销凭证 **PZ-20261230-001**（entry_id `20261230195752211123`）冲销，原凭证 `PZ-20261226-001` 状态 REVERSED。冲销后 **1101 账簿余额 = 持仓成本 = 358,762.78**，**1002 余额 = 1,974,193.26 = 全部账户现金合计**。
2. 删除 3 条指向不存在成交的 `trade_voucher_link`（TEST-FILL-FLINK-1、两个 FILL-ORD 20261229）；`trade_fill` / `trade_order` / 旧 12 月 SIM-QTEST-01 数据未修改。
3. 清理旧 SIM-QTEST-03/04/05 及 TEST-FILL 夹具的衍生残留，并备份：`stream_event_record` 6,020、`alert_occurrence` 49、`alert_event_outbox` 51、`realtime_alert` 2、`stream_dlq_event` 4、`event_consume_log` 4、`trade_ops_log` 429、`announcement_event_stock` 26、`auxiliary_value` 3。
4. `CASH_MISMATCH` SQL 已从错误的全账簿 1002 跨账户比较，改为**按账户计算**（`TRADE_ACCOUNT` 辅助维度 → `trade_voucher_link`→`trade_fill.account_id` 回退 → 唯一历史期初 `PZ-OPEN-001` 的 200,000 元归 SIM-001），重新打包并部署 entry；重跑 `/audit/run`：**hitCount=0、newCount=0、openCount=0**。
5. 先前 51 条 OPEN 逐条处置：3 FALSE_POSITIVE（旧跨账户口径的 3 个有效账户假阳性）、37 RESOLVED、11 ACK（STREAM 高危/非工作时间历史告警已复核）；加原本 1 ACK，当前 `audit_finding` 总计 52 条：ACK 12 / RESOLVED 37 / FALSE_POSITIVE 3，**OPEN 0**。
6. 冲销后 anchor 202612（含 1 张冲销凭证、500 条审计事件、1 条期间快照）→ chain **valid=true**，blockCount=60，recordCount=4479，matchedVouchers=3920，matchedPeriods=12，unanchoredVouchers=0。
7. 12-30 研究数据集已补建并发布：**DSV-20261230-0001 / MARKET_DAILY_STOCK / PUBLISHED / PASS**，2018-01-02～2026-12-30，9,516,684 行，checksum `472499e3aed370665490d7cb5a2896177cbadbadc2678c88017668ba6b7f4adb`。

以上数字为 2026-12-30 20:02:39～20:03:39 快照。此后 lead 如调整 SIM-001 资金/持仓，需重新跑审计与对账，本报告不改写。

## 1. COST_MISMATCH 1.2M 的根因和处理

- 原 `journal_entry` `20261226231941585034`（PZ-20261226-001，2026-12-26，POSTED）：描述“买入 600000 12000股 @100.0000，成交号 TEST-FILL-FLINK-1”，借 1101 1,200,000、贷 1002 1,200,000；line_id 734/735，辅助维度 `TRADE_ACCOUNT=TEST-ACC-FLINK-1`（1002 还有 `CASH_FLOW=CF002`）。
- `trade_voucher_link` 有 TEST-FILL-FLINK-1→该 entry；但 `trade_fill`、`trade_order` 均无该成交/委托。原本 1101=1,558,762.78，而 `trade_position.cost_amount`=358,762.78，差恰为 1,200,000。
- 处理：调用会计冲销接口（不删除已过账凭证）`POST /entry/reverse/20261226231941585034`，生成 `20261230195752211123` / **PZ-20261230-001**（借 1002 1,200,000；贷 1101 1,200,000；辅助维度沿用 TEST 账户）；原凭证置 REVERSED。审计日志记录了 REVERSE_ENTRY。
- 冲销后：**1101=358,762.78=SUM(trade_position.cost_amount)**；1002=1,974,193.26=SUM(trade_account.cash_total)；`COST_MISMATCH` 重跑 0 命中。
- 保留：原 POSTED 记录（已 REVERSED）、冲销凭证、其分录、辅助维度与审计日志；未删已过账凭证。`TEST-ACC-FLINK-1` 不是有效交易账户（不在 trade_account）。

## 2. 无效 voucher links 与审计 finding 处置

已删除 `trade_voucher_link` 记录：

| fill_id | entry_id | 原凭证 | 原状态 | 处置 |
|---|---|---|---|---|
| TEST-FILL-FLINK-1 | 20261226231941585034 | PZ-20261226-001 | POSTED→REVERSED | 已冲销，link 删除 |
| FILL-ORD-20261229221322830205-1 | 20261229221324622773 | PZ-20261228-026 | REVERSED | 原为重复卖出冲销，link 删除；凭证/冲销保留 |
| FILL-ORD-20261229221322922385-1 | 20261229221324301818 | PZ-20261228-029 | REVERSED | 同上 |
| FILL-P204-FAIL-001 | — | — | — | 原 link 已不存在，属 stale finding |

`VOUCHER_WITHOUT_FILL` 的 4 条现全部无源对象（0 条仍能关联到现有 link）。

`audit_finding` 未删除，以保留审计轨迹。51 条 OPEN 的最终处置：

- `CASH_MISMATCH` 3 条（SIM-ACCT-02 / SIM-QTEST-01 / SIM-QTEST-02）：**FALSE_POSITIVE**（旧规则跨账户比较假阳性；新规则重跑无命中）。
- `CASH_MISMATCH` 3 条（SIM-QTEST-03/04/05）：RESOLVED（账户及账簿已按授权清理）。
- `COST_MISMATCH` 1 条：RESOLVED（冲销凭证 PZ-20261230-001，1101 与持仓成本一致）。
- `FILL_WITHOUT_VOUCHER` 29 条：RESOLVED（源 trade_fill 已随未经许可账户清理且复核不存在）。
- `VOUCHER_WITHOUT_FILL` 4 条：RESOLVED（见上表）。
- `STREAM-001` 7 条、`STREAM-002` 4 条：ACK（既有冲销/审批/测试操作与本次修复冲销，已复核存在对应凭证，不当作假阳性）。

## 3. 旧账户及 TEST 夹具衍生残留清理

删除前已备份至 `.runtime/phase317/audit_repair_20261230/*.before.sql` 与 `SHA256SUMS.before`。清理以 SIM-QTEST-03/04/05、TEST-FILL-FLINK-1/TEST-ACC-FLINK-1/TEST-ORD-FLINK-1 为条件；对反向操作新产生的审计记录设置 `created_at < 2026-12-30 19:57:52` 窗口，未删本次冲销的新审计证据。

| 表 | 删除行数 |
|---|---:|---|
| stream_event_record | 6,020（其中旧账户 6,018：ORDER_FILLED 6,012 + ACCOUNT_OPENED 3 + AUDIT.TRADE_ACCOUNT_OPENED 3；TEST 夹具 2） |
| alert_occurrence | 49 |
| alert_event_outbox | 51 |
| realtime_alert | 2 |
| stream_dlq_event | 4 |
| event_consume_log | 4 |
| trade_ops_log | 429 |
| announcement_event_stock | 26 |
| auxiliary_value | 3 |
| trade_voucher_link | 3 |

清理后保留的旧夹具/旧账户文本引用仅为审计或追溯对象：原 TEST 凭证及其冲销会计记录、原 chain 存证（仍有效）、审计日志、已处置的 audit_finding、`daily_audit_finding` 历史记录，以及本次冲销新产生的 1 条 alert/realtime/stream 与 2 条 audit_log。没有残留的交易、委托、成交、持仓、决策或可活动账户。

## 4. CASH_MISMATCH 跨账户规则的修复

旧 SQL 问题：`FROM trade_account a CROSS JOIN (SELECT SUM(...) FROM journal_entry_line WHERE subject_code='1002') j`，把每个账户的 `cash_total` 与全账簿 1002 合计比较，导致 3 个有效账户各自“不平”。

现在 `AuditRule.java` 的 `CASH_MISMATCH` 按账户计算每个账户的 1002 余额：优先 `journal_entry_line_aux` 的 `TRADE_ACCOUNT` 维度；缺失时用 `trade_voucher_link → trade_fill.account_id`；历史期初凭证 PZ-OPEN-001 的 200,000 元无辅助维度，与唯一账户 SIM-001 的 `initial_cash` 一致，仅此单据按 `SIM-001` 归属。未启用“全局合计”替代、未删除或隐藏有效账户。

修正后当前四个有效账户：

| 账户 | cash_total | 该账户 1002 账簿余额 | 差 |
|---|---:|---:|---:|
| SIM-001 | 2,929.96 | 2,929.96 | 0.00 |
| SIM-ACCT-02 | 21,207.00 | 21,207.00 | 0.00 |
| SIM-QTEST-01 | 1,850,185.69 | 1,850,185.69 | 0.00 |
| SIM-QTEST-02 | 99,870.61 | 99,870.61 | 0.00 |

上面是修复时快照；lead 后续若做 SIM-001 资金调整，需以其后重跑为准。

## 5. 部署与重跑证据

- 修改：`hakira-ledger-entry/src/main/java/com/hakira/ledger/entry/rule/AuditRule.java`（CASH_MISMATCH SQL）。
- `mvn -pl hakira-ledger-entry -am -DskipTests package`，确认新类进入 jar；`DOCKER_BUILDKIT=0 docker compose build --no-cache entry`，recreate entry；启动 3.5s。
- 20:01:38 重新部署新 class 后首次 `/audit/run`：hitCount=0；20:02:39 再次 `/audit/run`：`ruleCount=8, hitCount=0, newCount=0, openCount=0, status=DONE`。
- `GET /audit/stats`：totalFindings=52，openFindings=0，statusCounts `{ACK:12, FALSE_POSITIVE:3, RESOLVED:37}`。
- `GET /chain/verify`：`valid=true, chainValid=true, blockCount=60, recordCount=4479, matchedVouchers=3920, mismatchedVouchers=0, matchedPeriods=12, mismatchedPeriods=0, unanchoredVouchers=0`。
- `audit/run` 之前唯一可复现 4 hit 是旧规则：重新打包部署前仍是旧 class；部署后已为 0 hit。
- 没有改 SIM-QTEST-01 的 trade_fill（仍 3,746 笔）、quant_decision（482 条）、quant_decision_review（428 条）。

## 6. 12-30 数据集

`bash scripts/research-ops.sh dataset-build --as-of 2026-12-30 --triggered-by phase317-audit-repair`（180秒内返回，RC=0）：

- `DATASET_BUILD_OK datasetVersionId=DSV-20261230-0001 reused=false qualityStatus=PASS`
- `dsv` 2026-12-30 20:03:39：MARKET_DAILY_STOCK v1；date_from=2018-01-02，date_to=2026-12-30，row_count=9,516,684，quality_status=PASS，status=PUBLISHED。
- coverage 当日：row_count 5,215，code_count 5,215，reference_code_count 5,223，coverage_ratio 0.998468，invalid_row_count 0，status=PASS（该 coverage 的参考基数是 current instrument table）。
- 仍没有决策/review/feedback/账务数据集的组件或流事件：本次只补建现有 MARKET_DAILY_STOCK 数据集，未伪造新数据产品。

## 7. 仍未解决（不属于这次规则清理）

1. **没有可签认的完整 2026 年度审计意见**：本次只清理了违规数据、修正一条规则、重跑 8 条旧规则至 0 OPEN；没有年度审计范围/抽样/签认。
2. **公司行动仍未入账**：年度持仓期 10 个 EX_RIGHTS 事件仍缺现金/送转数据（`market_adjust_factor.cum_dividend` 全空）；会计损益仍不是总回报口径。
3. **决策/review/反馈仍未进入大数据数据集/流组件**：现有数据集只覆盖日线行情；`quant_daily_run` 仍非全年连续。
4. **保留的审计/告警记录**：12 ACK（历史 STREAM 告警及本次修复冲销的 STREAM-001）、3 FALSE_POSITIVE、37 RESOLVED 是审计轨迹，不是 OPEN。

## 8. 证据与备份

- 备份：`.runtime/phase317/audit_repair_20261230/*.before.sql`、`SHA256SUMS.before`（清理前行级备份）。
- 审计运行：本报告 20:02:39 runId `20261230200239086914`；audit stats 快照见命令输出。
- 报告：本文件。相关前置只读复核：[PHASE3-17 审计与数据缺口只读复核](PHASE3-17-AUDIT-AND-DATA-GAP-REVIEW-TEST-REPORT.md)。
