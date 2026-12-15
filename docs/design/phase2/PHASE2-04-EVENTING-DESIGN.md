# PHASE2-04 交易域事件化 — 设计文档

> **版本：** v1.0 · 2026-12-15
> **状态：** ✅ 已完成（开发/测试；待验收）
> **阶段：** PHASE2-04（交易域事件化）
> **模块：** hakira-ledger-trade（事件生产）· hakira-ledger-entry（事件消费记账）
> **关联：** [ROADMAP](../../requirements/ROADMAP.md) · [ARCHITECTURE](../../design/ARCHITECTURE.md) §6.2.2

---

## 一、阶段目标

交易域不再通过同步 HTTP 直接驱动记账：成交写入 `trade_event_outbox`（与业务同库事务），由 relay 投递 Kafka，entry 消费 ORDER_FILLED 事件并幂等生成凭证，支持重放与失败重试。

## 二、总体设计

```text
POST /trade/fills（成交受理）
   └─ 同库事务：trade_order / trade_fill / trade_position / trade_account
                + trade_event_outbox(NEW)          ← 先落库，事务提交后才可投递
   │
   ▼  relay（@Scheduled 2s 或 POST /trade/outbox/relay；按 eventId 投递）
Kafka topic: trade-events
   │
   ▼  entry TradeEventConsumer（group=entry-trade-booking）
TradeEventBookingService.process
   ├─ 幂等：event_consume_log（eventId 主键 + (event_type, biz_key=fillId) 唯一）
   ├─ 事务：期间校验 → 生成凭证（1101 / 6111 / 1002）→ CASH_FLOW=CF002
   ├─ 回写 trade_voucher_link(fill_id→entry_id,voucher_no,operator) + 审计 TRADE_BOOKED
   └─ 失败：event_consume_log FAILED + error_msg（死信台账，可重放重试）
```

## 三、事件契约（CloudEvents 风格）

```json
{
  "eventId": "EVT-20261215145543621555",
  "type": "ORDER_FILLED",
  "source": "trade-service",
  "occurredAt": "2026-12-15T14:55:43.621+08:00",
  "data": {
    "fillId": "FILL-20261215-000001", "orderId": "...", "accountId": "SIM-001",
    "code": "600000", "side": "BUY", "price": 10.0, "qty": 100,
    "amount": 1000.00, "commission": 5.00, "stampDuty": 0, "transferFee": 0.01, "fees": 5.01,
    "costBasis": null, "tradeDate": "2026-12-15", "operator": "admin",
    "description": "买入 600000 100股 @10.0，成交号 FILL-..."
  }
}
```

事件类型：ORDER_FILLED（已实现）；ORDER_CANCELLED / TRADE_CORRECTED 为契约预留（当前忽略并记录日志）。

## 四、幂等与重放

| 场景 | 行为 |
|------|------|
| 同一 eventId 再次投递 | event_consume_log 命中 SUCCESS → 直接返回原凭证，不重复记账 |
| 不同 eventId、同一 fillId | (event_type, biz_key) 唯一 → 命中 SUCCESS → 返回原凭证 |
| POST /trade/fills 重复 fillId | 已生成凭证 → `duplicate=true, status=BOOKED` 返回原凭证；已受理未记账 → `duplicate=true, status=ACCEPTED` |
| 重放 | `POST /trade/outbox/replay/{eventId}`：事件重置 NEW 并立即投递；实测 10 次重放账簿无重复 |

## 五、失败与死信

- 投递失败：outbox `retry_count+1` + `last_error`，达到 `max-retries`（默认 3）置 `FAILED`（`GET /trade/outbox?status=FAILED` 可查）；
- 消费失败：`event_consume_log.status=FAILED` + `error_msg` + `retry_count+1`（Kafka 偏移前进，不阻塞分区）；修复原因后重放事件即可重试，成功即转 SUCCESS；
- 告警/排查入口：`GET /trade/outbox`、`event_consume_log`、entry 日志（“交易事件记账失败”）。

## 六、边界与约束

- 交易域只发事件，不再直接写 `journal_entry`；
- entry 只认事件数据（不读 trade_fill/trade_position 等交易表），仅回写成交-凭证关联表 `trade_voucher_link` 与审计；
- 凭证号：entry 按 `PZ-YYYYMMDD-NNN` 以当日最大号 +1 生成（与既有 trade 生成的凭证号规则一致）；
- 期间校验：交易受理时与 entry 消费时各校验一次（CLOSED 拒绝）；
- 异步语义：`POST /trade/fills` 返回 `status=ACCEPTED`，`voucherNo/entryId` 待消费完成后通过 `GET /trade/reconcile`、`trade_voucher_link` 或重复投递结果获取；
- 事件 topic 默认 `trade-events`，Kafka 默认 `localhost:29092`（可用 `KAFKA_BOOTSTRAP_SERVERS` 覆盖）。

## 七、验收

见 [PHASE2-04 测试报告](../../test/phase2/PHASE2-04-EVENTING-TEST-REPORT.md)：端到端记账、10 次重放无重复、失败→修复→重放成功、对账差额保持 0。

---

## 八、变更记录

| 版本 | 日期 | 变更 |
|------|------|------|
| v1.0 | 2026-12-15 | 首版：outbox → Kafka → entry 幂等消费、失败与死信、重放 |