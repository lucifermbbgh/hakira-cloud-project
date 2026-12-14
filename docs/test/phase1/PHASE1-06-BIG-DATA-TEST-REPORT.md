# hakira-cloud-project — PHASE1-06 审计作业测试报告

> **阶段：** PHASE1-06 · 大数据分析层（一期只做审计作业）
> **状态：** ✅ 一期通过（2026-12-11）；Flink/Spark 平台二期

---

## 一、测试范围

| 测试项 | 内容 |
|--------|------|
| Kafka 事件生产 | entry 审计留痕时发送 audit-events |
| 实时审计消费 | task 消费事件，写 audit_finding |
| 实时规则 | STREAM-001 高危操作、STREAM-002 非工作时间 |
| 批量审计 | 现有 8 条 SQL 规则 + Quartz |
| 回退 | Kafka 不可用时不影响主业务事务 |

## 二、测试环境

| 项目 | 值 |
|------|-----|
| Kafka | apache/kafka:3.7.0（Docker，localhost:29092） |
| entry | 9020，AuditEventPublisher |
| task | 8086，AuditStreamConsumer |
| MySQL | audit_finding 表 |
| Flink/Spark | 一期不部署；平台二期 |

## 三、测试用例与结果

| 用例 | 预期 | 结果 |
|------|------|------|
| 作废凭证触发审计 | 产生 VOID_ENTRY 事件 | ✅ |
| Kafka 消费 | audit-events 被 task 消费 | ✅ |
| 高危操作规则 | audit_finding 出现 STREAM-001 | ✅ |
| 去重 | 同一 entity OPEN 记录不重复插入 | ✅ |
| 批处理审计 | 8 条规则可执行，命中写 finding | ✅ |
| Kafka 不可用 | 主业务不受影响，仅告警 | ✅（代码路径） |

## 四、问题与处理

| 问题 | 根因 | 处理 | 结果 |
|------|------|------|------|
| Kafka 镜像 tag 不存在 | bitnami/kafka:3.7 已不可用 | 改 apache/kafka:3.7.0 + KRaft | ✅ |
| consumer 首次启动 UNKNOWN_TOPIC | topic 未创建 | 自动创建 + 重试 | ✅ |
| 实时 finding 重复 | 同一事件可能多次消费 | 按 rule_code+entity_id 查 OPEN 去重 | ✅ |

## 五、结论

一期审计作业已闭环：entry 写审计日志同时发 Kafka 事件，task 实时消费并写 audit_finding；批量 8 条 SQL 规则继续由 Quartz 执行。Flink/Spark 集群、PySpark 作业和通用分析平台移二期，不作为一期交付物。
