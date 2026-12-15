# PHASE2-04 交易域事件化 — 测试报告

> **版本：** v1.0 · 2026-12-15
> **阶段：** PHASE2-04
> **状态：** ✅ 开发/测试通过（待验收）
> **设计：** [设计文档](../../design/phase2/PHASE2-04-EVENTING-DESIGN.md) · [详细设计](../../detailed-design/phase2/PHASE2-04-EVENTING-DETAILED-DESIGN.md)

---

## 一、结论

PHASE2-04 事件化链路已打通并验证：

- trade 受理成交只写业务表 + outbox（同库事务），凭证由 entry 消费 Kafka 事件异步生成；
- 幂等：重复 POST 返回原凭证；同一事件重放 10 次账簿无重复；
- 失败可重试：已结账期间事件被 entry 拒绝并记入死信台账（FAILED），期间修复后重投同一事件成功；
- 对账不变：记账前后 `/trade/reconcile` 的现金/持仓成本/已实现损益三项差额均为 0；
- 测试数据验收后已清理，dev 恢复基线（118 fills / 118 links / 119 entries，账户现金 184,786.81）。

## 二、环境

| 项 | 值 |
|----|-----|
| 服务 | trade 9040、entry 9020（`--workflow.enabled=true`）重启后验证；网关 9000 |
| Kafka | 容器 `hakira_ledger_kafka`（localhost:29092）；topic `trade-events`（自动创建，1 分区） |
| entry 消费组 | `entry-trade-booking`（启动日志：`partitions assigned: [trade-events-0]`） |
| 数据库 | `hakira_ledger_dev`（`file/phase24_trade_events.sql` 已执行） |
| 构建 | `mvn -DskipTests -pl hakira-ledger-trade,hakira-ledger-entry -am clean package` 成功 |

## 三、端到端验证

### 3.1 正常记账（FILL-P204-TEST-001）

```http
POST /trade/fills  (X-User-Name: admin)
{ "fillId":"FILL-P204-TEST-001", "orderId":"ORD-P204-TEST-001", "accountId":"SIM-001",
  "code":"600000", "side":"BUY", "price":10.00, "qty":100, "amount":1000.00,
  "commission":5.00, "stampDuty":0, "transferFee":0.01, "tradeDate":"2026-12-15" }
```

| # | 检查 | 结果 |
|---|------|------|
| 1 | POST 响应 | `{"fillId":"FILL-P204-TEST-001","entryId":null,"voucherNo":null,"duplicate":false,"status":"ACCEPTED"}` ✅ |
| 2 | 约 2–5 秒后 outbox | `EVT-20261215145543621555` status=SENT，retry_count=0 ✅ |
| 3 | consume log | status=SUCCESS，entry_id=`20261215145544602773`，voucher_no=`PZ-20261215-001` ✅ |
| 4 | 凭证 | 2026-12-15 POSTED，借=贷=1005.01：借 1101 1000.00 / 借 6111 5.01 / 贷 1002 1005.01 ✅ |
| 5 | 现金流辅助 | 1002 行 CASH_FLOW=CF002 ✅ |
| 6 | 成交-凭证关联 | trade_voucher_link(FILL-P204-TEST-001→20261215145544602773, PZ-20261215-001, operator=admin) ✅ |
| 7 | 审计 | audit_log：`TRADE_BOOKED`，operator=admin，entity=凭证ID ✅ |
| 8 | 重复 POST 同 fillId | `duplicate=true, status=BOOKED, entryId/voucherNo=原凭证` ✅ |

### 3.2 对账（记账前后）

| 指标 | 记账前 | 记账后 | 差额 |
|------|-------:|-------:|-----:|
| 现金（账户 vs 账簿） | 184,786.81 / 184,786.81 | 183,781.80 / 183,781.80 | diffCash=0 |
| 持仓成本（账户 vs 账簿） | 13,372.00 / 13,372.00 | 14,372.00 / 14,372.00 | diffCost=0 |
| 已实现损益（账户 vs 账簿） | −1,841.19 / −1,841.19 | −1,846.20 / −1,846.20 | diffPnl=0 |

### 3.3 事件重放 10 次（幂等）

`POST /trade/outbox/replay/EVT-20261215145543621555` × 10（每次均被 relay 重新投递 Kafka：scanned=1, sent=1, failed=0）：

| 对象 | 重放后计数 |
|------|-----------:|
| journal_entry（该 fill 关联） | 1 |
| journal_entry_line | 3 |
| trade_voucher_link | 1 |
| event_consume_log（该 fill） | 1 |
| audit_log TRADE_BOOKED | 1 |

entry 日志记录 10 次“交易事件重复投递”并直接返回原凭证，未产生重复分录。

### 3.4 失败死信与重试（直投 Kafka 构造已结账期间事件）

| 步骤 | 结果 |
|------|------|
| 1. 将 202712 期间置 CLOSED；向 `trade-events` 直投 ORDER_FILLED（eventId=`EVT-P204-FAIL-001`，fillId=`FILL-P204-FAIL-001`，tradeDate=2027-12-15） | event_consume_log：status=FAILED，retry_count=1，error_msg=`会计期间已结账，拒绝分录写入：202712` ✅ |
| 2. 将 202712 期间改为 OPEN，重投同一事件 | event_consume_log 转 SUCCESS，entry_id=`20261215145618507340`，voucher_no=`PZ-20271215-001`，retry_count=1 ✅ |

说明：Kafka 消费失败不抛出（偏移前进、不阻塞分区），失败记录落 `event_consume_log` 作为死信台账；修复后通过重放/重投同一事件重试。

## 四、验收后数据清理

验证完成后删除两笔测试凭证及其分录/辅助核算/关联/台账/审计记录，恢复 SIM-001 现金与 600000 持仓：

| 项 | 清理后 |
|----|--------|
| SIM-001 现金 / 持仓 600000 | 184,786.81 / 1000 股（成本 9,215.00） |
| trade_fill / trade_order / trade_voucher_link | 118 / 118 / 118 |
| journal_entry | 119 |
| trade_event_outbox / event_consume_log | 0 / 0 |
| `/trade/reconcile` | diffCash=0, diffCost=0, diffPnl=0 |

## 五、边界

- 已实现事件类型：ORDER_FILLED；ORDER_CANCELLED / TRADE_CORRECTED 为契约预留（当前忽略并记录日志）；
- 消费失败不自动回投 Kafka，需通过 outbox replay（生产者侧事件）或重新投递；
- `trade-events` 为单分区（自动创建），多分区/顺序消费留待生产化调整；
- `POST /trade/fills` 现在异步返回 ACCEPTED（不再同步返回凭证号），重复投递在记账完成后返回原凭证。

## 六、变更记录

| 版本 | 日期 | 变更 |
|------|------|------|
| v1.0 | 2026-12-15 | 首版：端到端、重放 10 次、失败重试、对账与数据清理 |