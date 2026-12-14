# PHASE2-03 审计规则引擎 — 设计文档

> **版本：** v1.0 · 2026-12-07
> **阶段：** PHASE2-03
> **状态：** ✅ 已完成（批处理 SQL 版）
> **关联：** [路线图](../../requirements/QUANT-TRADING-ROADMAP.md) · [详细设计](../../detailed-design/phase2/PHASE2-03-AUDIT-RULES-DETAILED-DESIGN.md) · [测试报告](../../test/phase2/PHASE2-03-AUDIT-RULES-TEST-REPORT.md)

---

## 一、目标

在**不依赖 Flink** 的前提下，建立账务规则审计能力：

1. 8 条只读 SQL 规则，覆盖交易与账簿的一致性；
2. 命中结果幂等落库，可查询、可处置；
3. 定时自动跑 + 手动触发两种方式；
4. 为将来迁移 Flink 实时规则保留同一套规则目录与结果表。

## 二、范围

### 做

- 规则目录（8 条）、命中结果（audit_finding）、跑批记录（audit_run）
- 定时任务（默认 5 分钟）+ 手动接口
- 处置状态：OPEN / ACK / FALSE_POSITIVE / RESOLVED

### 不做

- 实时流式规则（Flink）
- 行情偏离检测（需要行情数据）
- 自动修复（审计只发现，不自动改账）

## 三、架构

```
       ┌──────────────────────────────┐
       │ audit_rule（规则目录，8 条）  │
       └──────────────┬───────────────┘
                      │ 读取 enabled 规则
                      ▼
  @Scheduled(5min) ──▶ AuditRuleService ──▶ 逐条执行只读 SQL
                      │                        │
                      │                        ▼
                      │                 audit_finding（幂等 upsert）
                      ▼                        │
               audit_run（跑批记录）           ▼
                                      GET /audit/findings
                                      POST /audit/findings/{id}/ack
```

**边界**：审计只读，不改账；命中结果只是"待处置项"。

## 四、数据模型

| 表 | 关键字段 | 说明 |
|----|---------|------|
| `audit_rule` | rule_code / rule_name / severity / entity_type / enabled | 规则目录 |
| `audit_finding` | finding_id / rule_code / entity_id / detail / status / first_seen / last_seen | 命中结果 |
| `audit_run` | run_id / start_time / end_time / rule_count / hit_count / new_count / status | 跑批记录 |

**幂等键**：`(rule_code, entity_id)` 唯一；重复命中只更新 `last_seen` 与 `detail`。

## 五、规则清单

| # | 规则 | 级别 | 说明 |
|---|------|------|------|
| 1 | FILL_WITHOUT_VOUCHER | HIGH | 成交没有对应凭证 |
| 2 | VOUCHER_WITHOUT_FILL | HIGH | 凭证关联没有对应成交 |
| 3 | NEGATIVE_CASH | CRITICAL | 账户现金为负 |
| 4 | COST_MISMATCH | HIGH | 1101 余额 ≠ 持仓成本合计 |
| 5 | CROSS_PERIOD | MEDIUM | 成交日与凭证日跨期 |
| 6 | DUPLICATE_VOUCHER | HIGH | 凭证号重复 |
| 7 | CASH_MISMATCH | HIGH | 账户现金 ≠ 1002 余额 |
| 8 | BIG_AMOUNT | MEDIUM | 单笔成交 ≥ 100 万 |

## 六、与 Flink 的关系

| 阶段 | 能力 | 触发 |
|------|------|------|
| **现在** | 5 分钟批处理 SQL | 定时任务 |
| 以后 | 秒级窗口/CEP 规则 | Kafka + Flink（PHASE2-04 之后） |

迁移方式：规则语义不变，SQL 改写成 Flink SQL/CEP；`audit_finding` / 处置流程复用。

## 七、验收标准

- [x] 8 条规则可执行，规则目录可查询
- [x] 人为制造 4 类异常全部检出
- [x] 重复跑批不新增重复结果（幂等）
- [x] 处置接口可用
- [x] 定时任务按 5 分钟运行
- [x] 干净数据跑批命中 0

## 八、风险

| 风险 | 应对 |
|------|------|
| 规则 SQL 写错导致误报 | 每条规则先在 dev 手工验证；UAT 观察 1 周再启用 |
| 规则全表扫描性能 | 当前数据量小；后续加时间窗口/索引 |
| 大额阈值硬编码 | 后续移到 audit_rule.config |
| 与记账同进程 | 接口/表已按可拆分设计，后续可抽独立服务 |

## 九、变更记录

| 版本 | 日期 | 变更 |
|------|------|------|
| v1.0 | 2026-12-07 | 首版：8 条规则、三张表、定时批处理 |
