# PHASE3-16 反馈经验进入下一轮决策报告与闸门 — 测试报告

> **文档 ID：** DOC-PHASE3-16-REPORT
> **版本：** v0.1 · 2026-12-30
> **阶段：** PHASE3-16
> **状态：** 开发自测通过（待用户验收）；验证门禁保持 INSUFFICIENT，未启用生产闸门/评分
> **维护人：** hakira
> **上游：** [设计](../../design/phase3/PHASE3-16-FEEDBACK-DECISION-INTEGRATION-DESIGN.md) · [详细设计](../../detailed-design/phase3/PHASE3-16-FEEDBACK-DECISION-INTEGRATION-DETAILED-DESIGN.md) · [INDEX](../../INDEX.md)

## 1. 本轮实现范围

- 新增 phase54 quant_decision_feedback_snapshot（decision_id 主键，不可变快照）。
- 新增 FeedbackDecisionSnapshotService：按最新反馈因子 validation 解析状态；当前只返回 OBSERVED_ONLY / NOT_APPLICABLE，从不返回 APPLIED / EXCLUDED。
- QuantDecisionService.create（RULE）加事务，并在决策创建成功后写 feedbackUse 快照；manualCreate 同样接入。
- detail 与 Decision 360 响应新增顶层 feedbackUse（向后兼容，不改旧字段）。
- PHASE3-13 Human Brief 的 feedbackUse 优先读取 snapshot，无 snapshot 时回退原验证读取。
- 新幂等接口：POST /quant/feedback/decision-snapshots/backfill?accountId= （QUANT_MANAGE），用于补建缺失快照；重复调用不覆盖已有快照。
- 未实现/未启用：反馈评分、触发式闸门、权重/阈值、新规则版本；当前 validation 为 INSUFFICIENT，按设计禁止。

## 2. 迁移与数据

- 迁移：file/phase54_quant_decision_feedback_snapshot.sql；已登记 scripts/db-init.sh 和 docs/conventions/目录约定.md，应用到 hakira_ledger_dev。
- 回填结果（2026-12-30）：SIM-QTEST-01 42 条 → created=42；再次调用 total42 created0 existing42。
- 随后全账户回填：total45，补齐其余 3 条，created3；再次调用 total45 created0 existing45。
- 当前：quant_decision 45 / quant_decision_feedback_snapshot 45 / distinct feedback_use=1（全部 OBSERVED_ONLY）；validation_status 全部 INSUFFICIENT。
- 样本确认：QD-20261229220213906131 的 brief/detail/360 都返回 feedbackUse=OBSERVED_ONLY，stateText=仅观察，未用于本次买入判断，reason 写明证据不足。

## 3. 自动测试

- FeedbackDecisionSnapshotServiceTest：3/3 通过。view 返回 OBSERVED_ONLY/中文状态/证据不足/asOf；已存在 snapshot 时 ensureForDecision 幂等、不 update；当前 INSUFFICIENT 解析为 OBSERVED_ONLY，不会 APPLIED。
- HumanDecisionBriefServiceTest：5/5 通过，新增 readsFeedbackUseFromSnapshot（优先读快照）。
- QuantDecisionServiceA2Test：5/5 通过，新增校验 create 路径调用 ensureForDecision。
- 说明：测试命令曾出现一次 Surefire WarmupBase/StackWalkerStrategy 偶发初始化错误；同命令重跑通过，非产品断言失败。目标测试均失败0。
- 编译/打包通过；quant 重建部署后 API smoke 通过。
- 最终 healthcheck 全部通过；chain/verify valid=true、mismatchedPeriods=0。

## 4. 行为与不变量

- 当前所有 feedbackUse 只有 OBSERVED_ONLY；/quant/decisions/{id} 和 /360 返回新增 feedbackUse（老字段保留）。
- 没有修改 v1 SCORE，没有新规则版本，没有反馈评分/闸门。
- 本次 snapshot 回填只写 quant_decision_feedback_snapshot；不改决策、委托、成交、凭证、review。
- snapshot 没有 update/delete API；INSERT IGNORE 保证幂等，已有记录不覆盖。
- “决策报告/Decision360 明确未启用反馈经验 + 原因”已满足。
- feedbackUse 中的 state 等为人类可读；validationId 等 raw 字段只出现在 detail/360 的结构化技术字段中，不进入 Human Brief 默认反馈字段。

## 5. 限制和门禁状态

- **验证门禁仍生效**：FB 因子 validation 顶层 INSUFFICIENT、h20 NO_FORWARD_WINDOW、覆盖0.48%。未实现 APPLIED/EXCLUDED 路径。
- 回填 snapshot 是 2026-12-30 生成，as_of_date 取 decision_date，created_by=BACKFILL:admin；它是现在的回看记录，不能当作当时就已存在的验证证明。
- validation_id 存最新 validation 的代表 id（当前 VL-20261229-40e8fa49）；所有三个 validation 的明细写入 metrics_json。
- 快照不可变由无 update 入口/幂等插入保证，未加 DB trigger。
- 需前瞻样本通过后，才另行评审/实现触发式或评分式新规则版本。

## 6. 验收

- 用户可见：决策详情与 Decision360 都能看到“仅观察，未用于本次买入判断/原因”。
- 后续：等用户验收。未改 frontend，未联系 Kimi。
