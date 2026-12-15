# PHASE2-04 交易域事件化 — 详细设计

> **版本：** v1.0 · 2026-12-15
> **状态：** ✅ 已完成（开发/测试；待验收）
> **阶段：** PHASE2-04
> **上游：** [设计文档](../../design/phase2/PHASE2-04-EVENTING-DESIGN.md)

---

## 一、数据模型（file/phase24_trade_events.sql）

### 1.1 trade_event_outbox 新增列

| 列 | 类型 | 说明 |
|----|------|------|
| last_error | varchar(500) | 最近一次投递/处理失败原因（告警排查） |

已有列：event_id(PK) / event_type / payload(json) / status(NEW/SENT/FAILED) / retry_count / create_time / update_time。

### 1.2 event_consume_log（新增，entry 消费幂等 + 死信台账）

| 列 | 类型 | 说明 |
|----|------|------|
| event_id | varchar(64) PK | 事件 ID |
| event_type | varchar(32) | ORDER_FILLED 等 |
| biz_key | varchar(64) | 业务幂等键（ORDER_FILLED=fillId） |
| status | varchar(16) | PROCESSING / SUCCESS / FAILED |
| entry_id / voucher_no | varchar | 生成的凭证 |
| retry_count | int | 失败重试次数 |
| error_msg | varchar(500) | 失败原因（死信） |
| created_at / updated_at | datetime | 时间 |

唯一约束：`UNIQUE KEY uk_type_biz(event_type, biz_key)`；状态索引 `idx_status`。

## 二、trade 模块改动

| 类 | 说明 |
|----|------|
| TradeBookingService.book | 保留校验、持仓/现金/成交写入；删除凭证与审计写入；同事务写 outbox（eventId=`EVT-`+雪花ID）；返回新增 status 字段（ACCEPTED/BOOKED） |
| TradeEventMapper | insertEvent / selectPending / markSent / markAttempt / selectEvent / resetForReplay / listEvents |
| TradeEventOutboxRelay | `@Scheduled(fixedDelay=trade.events.relay-interval-ms, 默认 2000)` 扫描 NEW（batch 50）→ KafkaTemplate.send(topic, eventId, payload).get(5s) → SENT；失败 retry_count+1、last_error，≥max-retries 置 FAILED；`replay(eventId)` reset→NEW 并立即 relay |
| TradeEventController | `POST /trade/outbox/relay`、`GET /trade/outbox?status=&limit=`、`POST /trade/outbox/replay/{eventId}`（带 OpenAPI 说明，Knife4j 分组「交易事件」） |
| TradeMapper | 新增 selectLink(fillId) 返回 entryId/voucherNo，用于重复投递返回原凭证 |
| 配置 | pom 增加 spring-kafka；application.yml 增加 spring.kafka.producer 与 trade.events.* |
| 启动类 | 增加 @EnableScheduling |

`POST /trade/fills` 响应：`{fillId, entryId, voucherNo, duplicate, status}`（`status` 新增；凭证生成前 `entryId/voucherNo` 为 null）。

## 三、entry 模块改动（com.hakira.ledger.entry.tradeevent）

| 类 | 说明 |
|----|------|
| TradeEventConsumer | `@KafkaListener(topics=${trade.events.topic:trade-events}, groupId=${spring.kafka.consumer.group-id:entry-trade-booking})`；`trade.events.kafka.enabled=false` 可关闭 |
| TradeEventBookingService | process：解析信封 → 幂等（selectLog / selectByBizKey）→ TransactionTemplate 内 book → 更新 consume log；失败记 FAILED（不抛出，不阻塞分区） |
| book（事务内） | 期间校验（CLOSED 拒绝/缺失建 OPEN）→ 按 side 生成行（买：1101/6111费用/1002；卖：1002/6111费用/6111损益/1101结转）→ 科目校验 → 借贷平衡 → 写入 journal_entry / journal_entry_line（STATUS=POSTED）→ CASH_FLOW=CF002 → trade_voucher_link → 审计 TRADE_BOOKED（operator 取事件 data.operator） |
| TradeEventConsumeMapper | 台账 query/insert/update、insertVoucherLink、tagInvestingCashFlow |
| 配置 | spring.kafka.consumer（group-id/auto-offset-reset=earliest/String 反序列化）+ trade.events.kafka.enabled / trade.events.topic |

## 四、配置项

| 配置 | 默认 | 说明 |
|------|------|------|
| KAFKA_BOOTSTRAP_SERVERS | localhost:29092 | trade/entry 共用 |
| TRADE_EVENTS_ENABLED | true | trade relay 开关 |
| TRADE_EVENTS_TOPIC | trade-events | 事件 topic |
| TRADE_EVENTS_RELAY_INTERVAL_MS | 2000 | 定时投递间隔 |
| trade.events.relay-batch-size | 50 | 每轮扫描条数 |
| trade.events.max-retries | 3 | 投递重试上限 → FAILED |
| TRADE_EVENTS_KAFKA_ENABLED | true | entry 消费监听开关 |
| TRADE_EVENTS_GROUP | entry-trade-booking | entry 消费组 |

## 五、测试计划

| 用例 | 方法 |
|------|------|
| 端到端受理→记账 | POST /trade/fills → outbox SENT → consume log SUCCESS → 凭证/链接/审计 |
| 重复受理 | 同 fillId 再次 POST → duplicate=true、status=BOOKED、返回原凭证 |
| 重放幂等 | POST /trade/outbox/replay/{eventId} ×10 → 凭证/分录/链接/台账/审计计数不变 |
| 失败可重试 | 直投 Kafka 已结账期间事件 → consume log FAILED；期间改为 OPEN 重投同一事件 → SUCCESS |
| 对账不变 | 记账前后 GET /trade/reconcile 三项差额保持 0 |
| 测试数据清理 | 删除测试凭证/链接/台账/审计并恢复账户与持仓，对账差额仍为 0 |

## 六、变更记录

| 版本 | 日期 | 变更 |
|------|------|------|
| v1.0 | 2026-12-15 | 首版：outbox/consume 台账、trade 投递器与重放接口、entry 消费记账、配置与测试计划 |