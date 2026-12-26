# PHASE3-06 决策闭环 2.0（A2）— 测试报告

> **版本：** v1.1 · 2026-12-27
> **阶段：** PHASE3-06（三期 A2）
> **状态：** 🧪 实现 + 迁移 + 旧数据只读 smoke 通过；独立实现 review **APPROVE**（首轮 3 blocking 已关闭）；待用户验收
> **依据：** [设计](../../design/phase3/PHASE3-06-DECISION-CLOSURE-2.0-DESIGN.md)（v1.2） · [详细设计](../../detailed-design/phase3/PHASE3-06-DECISION-CLOSURE-2.0-DETAILED-DESIGN.md)（v1.2）

## 一、交付

- `file/phase43_decision_closure.sql`：quant_decision source/backfill/experiment_id 等列/可空/索引、decision snapshot、memo、review-audit、trade_order.decision_id；已在 dev（备份后）执行两次幂等，旧数据未回填；
- quant：MANUAL 创建、memo（PUT，锁）、confirm/cancel、precheck、按 `decision_id` 的 review、review-audits（request_hash 幂等）、Decision 360、attention、source/backfill/formalEligible；写接口 QUANT_MANAGE + X-User-Name；
- trade：OrderCreateRequest/Amend 加 decisionId；create/amend 共用 validateDecisionLink（锁 decision、状态/账户/方向/数量/占用 CASE、signalDate、NEXT_OPEN+DAY）；列表 decisionId 过滤、DECISION_ORDER_BOUND 审计；
- 分享 RULE/MANUAL today-only + backfill 规则、formalEligible=false 的 backfill 路径；Decision 360 里包含 memo/snapshot/provenance/review/audit/legacy/missing；
- 集成：`scripts/db-init.sh`（phase43 decision + daily）、`scripts/ci-local.sh`（纳入 trade 测试）、`docs/conventions`。

## 二、已跑证据

- 测试：quant **160**（含 A2 29 新测试 + 360 review 修复 6 项）、trade **36**（含 3 新测试）、spark 40、flink 206；`ci-local --no-smoke` PASS。
- 迁移：临时 schema 两次通过并已 DROP；dev 备份后双跑成功；`quant_decision_memo/snapshot/review_audit` 等表存在、`trade_order.decision_id`、`quant_decision.source` 存在。
- 旧决策只读 smoke（/quant/decisions 列表两条旧数据）：
  - QD-20261223225038781576 CLOSED → `/review-precheck` **LEGACY_READ_ONLY**、legacy=true、formalEligible=false，warning LEGACY_SNAPSHOT_MISSING（不再 1000）；`/360` 返回 legacy=true 与 decision 内容；
  - QD-20261223224905901357 CONFIRMED 无委托 → `/review-precheck` **NOT_READY**、primaryBlocker=NO_LINKED_ORDERS、warnings 为 LEGACY_SNAPSHOT_MISSING、canCancel=true；`/360` 成功；
  - 证明旧数据只读兼容、无关联不抛 1000、决策 360 可读；
- 注意：本轮**未执行** A2 新写链路（手工创建→memo→confirm→委托绑定→review→review-audit）的 API E2E，也未做并发真库测试；只验证了迁移 + 旧数据只读。
- 部署：重建 quant/trade；healthcheck 于 02:05、07:29 全部通过；A2 的请求可能仍等待独立实现 review。

## 三、review 状态 / 未验

- 设计 v1.2 已独立 review APPROVE（含 4+1 blocking 修复）。
- 实现独立 review：**APPROVE**（b0-reviewer）。首轮 REQUEST_CHANGES 3 blocking 已修：① 360 reconciliation/execSummary 缺失值改 null（无订单/无成交不再写 0）；② timeline 列出全部 memo 版本（listMemoVersions，不只取 latest）；③ provenance.thesis：MANUAL 无 memo → MISSING，只有 RULE+snapshot.rule 才 DERIVED。另修 RULE 早于 T15 cutoff ≤ now；quant 160 tests 全绿。
- 未验：手工创建/确认/取消、memo 锁与冻结、review 只写一次、review-audit 幂等、attention 卡片、360 新字段、真实 `decision_id` 委托绑定/改单/占用 CASE、权限/缺 X-User-Name 负例、并发/唯一键等；测试报告以上仅列核心单测与旧数据只读 smoke。
- 尚未更新 API-DOCUMENT（后续 Lead 收口）；索引状态将更新为 review APPROVE。

## 四、实现 review 修复（v1.1）

| 项目 | 修复/证据 |
|---|---|
| 360 reconciliation 缺失 | 无订单全 null；有订单无 fill 时 linked* 有值、filled*/openQty/buyAmount/sellAmount/fees null；execSummary 同；新增测试 2 |
| memo timeline | 新增 QuantDecisionMapper.listMemoVersions(ORDER BY memo_version)，timeline 逐版本 MEMO_SAVED；新增 timelineIncludesEveryMemoVersion |
| provenance.thesis | 非空 memo=AUTHORED；RULE+snapshot.rule=DERIVED；MANUAL 无 memo=MISSING；新增 2 测试 |
| RULE future cutoff | 非回溯 RULE 固定 T15 增加 cutoff<=now 校验；新增测试 |


## 四、变更记录

| 版本 | 日期 | 变更 |
|---|---|---|
| v1.0 | 2026-12-27 | 首版：A2 实现/迁移/旧数据只读 smoke；实现 review 未完成 |
| v1.1 | 2026-12-27 | 实现 review APPROVE（3 blocking 关闭）；quant 160 tests；新增 360 memo/provenance 修复记录 |
