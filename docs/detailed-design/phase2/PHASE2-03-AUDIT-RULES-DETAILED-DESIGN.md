# PHASE2-03 审计规则引擎 — 详细设计

> **版本：** v1.0 · 2026-12-07
> **阶段：** PHASE2-03 · 审计规则引擎
> **状态：** ✅ 已完成
> **前置：** [PHASE2-03 设计](../../design/phase2/PHASE2-03-AUDIT-RULES-DESIGN.md)
> **代码：** `hakira-ledger-entry/.../audit 相关包`

---

## 一、代码结构

| 文件 | 职责 |
|------|------|
| `rule/AuditRule.java` | 规则目录常量（code/name/severity/entityType/sql） |
| `mapper/AuditRuleMapper.java` | 规则执行、findings/run 读写 |
| `service/AuditRuleService.java` | 跑批编排、幂等、统计 |
| `scheduler/AuditRuleScheduler.java` | ```Scheduled` 定时触发 |
| `controller/AuditController.java` | /audit/run、/findings、/ack、/rules |

## 二、跑批流程

```
runAll(operator):
  1. startRun(runId)                     → audit_run RUNNING
  2. before = countFindings()
  3. for rule in 8 条（enabled）:
        rows = runRule(rule.sql)         → 只读 SELECT
        for row in rows:
            upsertFinding(rule, entity_id, detail)
  4. newCount = countFindings() - before
  5. finishRun(runId, ruleCount, hitCount, newCount, status)
```

**为什么用前后计数算 newCount**：MySQL JDBC 默认 `CLIENT_FOUND_ROWS`，`ON DUPLICATE KEY UPDATE` 的返回值不稳定（1/2/0 混用），用总数差更可靠。

## 三、幂等

```sql
INSERT INTO audit_finding(...) VALUES(...)
ON DUPLICATE KEY UPDATE last_seen = NOW(),
                        detail = VALUES(detail),
                        severity = VALUES(severity)
```

- 唯一键 `(rule_code, entity_id)`；
- 已处置（RESOLVED）的命中再次出现时，当前不自动重开（后续可加"复发"处理）。

## 四、处置状态机

```
OPEN ──ack──▶ ACK
OPEN ──ack──▶ FALSE_POSITIVE
OPEN ──ack──▶ RESOLVED
```

接口：`POST /audit/findings/{findingId}/ack?status=RESOLVED&note=...`

## 五、接口清单

| 方法 | 路径 | 说明 |
|------|------|------|
| POST | /audit/run | 手动全量跑批 |
| GET | /audit/findings?status=&limit= | 查询命中 |
| POST | /audit/findings/{id}/ack | 处置 |
| GET | /audit/rules | 规则目录 |

## 六、调度配置

```yaml
audit:
  rule:
    enabled: true
    interval-ms: 300000
    initial-delay-ms: 60000
```

关闭：启动参数 `--audit.rule.enabled=false`；手动触发仍可用。

## 七、局限

| 项 | 说明 |
|----|------|
| 无窗口规则 | 高频操作、5 分钟大额累计需要 Flink |
| 无行情偏离 | 需要行情数据表 |
| T+1 违规 | 需要成交时可用数量快照，当前仅靠模拟器拦截 |
| 规则 SQL 在代码中 | 改规则需重新部署（后续可外置配置） |

## 八、变更记录

| 版本 | 日期 | 变更 |
|------|------|------|
| v1.0 | 2026-12-07 | 首版：代码结构、跑批流程、幂等、接口、调度 |
