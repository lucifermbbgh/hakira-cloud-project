# PHASE3-16 反馈经验进入下一轮决策报告与闸门 — 详细设计

> **文档 ID：** DOC-PHASE3-16-DETAILED
> **版本：** v0.2 · 2026-12-30
> **阶段：** PHASE3-16
> **状态：** 🧪 实现+开发自测通过（待用户验收）；已实现 phase54/快照/feedbackUse；评分闸门未启用
> **维护人：** hakira
> **上游：** [PHASE3-16 设计](../../design/phase3/PHASE3-16-FEEDBACK-DECISION-INTEGRATION-DESIGN.md) · [INDEX](../../INDEX.md)

## 1. 交付范围

让反馈经验有两条正式消费路径：1）写入每次 BUY 决策报告的 feedbackUse 快照；2）在验证通过后，以新规则版本进入评分或触发式闸门。当前 validation 为 INSUFFICIENT；默认只能显示“仅观察/未启用”，不得启用生产闸门。

## 2. 数据模型（拟增 phase54）

表 quant_decision_feedback_snapshot：

- decision_id VARCHAR PK（本次 BUY 决策）
- account_id, rule_id, rule_version, decision_date
- as_of_date (允许读取的反馈截止日)
- feedback_use：NOT_APPLICABLE / OBSERVED_ONLY / APPLIED / EXCLUDED
- feedback_profile_version：如 FEEDBACK_V1 或经批准的新版本
- validation_status / validation_id
- reason_text：中文原因（如“反馈因子证据不足，本次未参与买入”）
- metrics_json：本决策引用到的 FB 指标快照（含 source_review_ids、from/to）
- policy_version / gate_policy_hash
- created_at / created_by
- UNIQUE(decision_id)；不更新旧快照（决策创建后不可变）。

新规则版本及闸门配置建议放独立版本表；禁止改现有 quant_rule v1 的字段。

## 3. feedbackUse 解析与写入

### 3.1 解析顺序（确定性）

1. 决策为 BUY 且无 feedback 数据 / 不在范围 → NOT_APPLICABLE；
2. 该 rule_version 未启用反馈（v1）→ OBSERVED_ONLY；报告里展示“仅观察”；
3. 有已批准规则/闸门命中 → APPLIED 或 EXCLUDED；
4. 只有经过用户批准、预登记的 feedback rule_version 才可 APPLIED/EXCLUDED；
5. 任何 validation 不满足 precondition → 只能 OBSERVED_ONLY（不能 APPLIED）。

当前默认：所有新 BUY 决策通过 v1 产生 → 一律 OBSERVED_ONLY，并且 reason_text 写“反馈因子验证目前证据不足（覆盖率 0.48%；观察期 h20 尚无结果）”。

### 3.2 写入时机

- BUY 决策创建时，与 quant_decision 同事务插入 snapshot（后续实现）；
- 或由本阶段提供回填 job 为历史 40 条决策补 snapshot（不修改旧 decision/memo）；
- snapshot 一次写入不可变；后续验证变化不回写历史 snapshot，只在当前新决策使用新 validation。

## 4. 触发式闸门（新规则版本）

准入门槛：h（至少 5/20 中预登记所要求的 horizon）样本充足、预登记验证通过、样本外稳定、覆盖达到阈值、无多重检验问题、与 v1 比较有增量且风险可接受、用户批准。

实现规则（待验证后参数化，不在本稿写死数值）：

- 对候选 code 查 as-of feedback 指标；
- 命中：如连续亏损 / 止损计数 / 20日净收益低于阈值 → 不生成该 BUY；原因写 EXCLUDED；
- 冷却按交易日计算，只影响新 BUY，不阻止已有仓位退出；
- 所有阈值、window、cooldown 写入规则版本/配置，报告记录 policy_version 和 gate hash；
- 不通过验证时只做 read-only shadow preview，不改变 quant_decision。

## 5. 评分式新规则（后置）

- 新 rule_id（如 QR-MED-SCORE-V2-FEEDBACK）与 v1 独立，不覆盖；
- 反馈指标须和评分/闸门显示同一 as-of snapshot；
- 权重来自验证，不能从 12 月 29 天样本手调；
- 规则报告必须可解释中文：“本次反馈经验扣分/加分原因”。

## 6. 决策报告与人类可读性

- 3-13 的 Human Brief 已预留 feedbackUse 段；3-16 将其来自 snapshot，而不是前端推断；
- OBSERVED_ONLY 中文固定：
  “反馈经验：仅观察，未用于本次买入。原因：历史样本不足，尚未验证。”
- EXCLUDED：“未买入；该股票触发了已批准的反馈闸门。（附规则版本/阈值/证据）”
- APPLIED：“本次使用了反馈经验（规则版本 X）。依据：……”
- 证据：validation id、snapshot id、原始 review 列表；只在 technicalDetails；
- 旧决策若没有 snapshot：报告显示“未记录反馈经验（旧决策）”，不补写历史。

## 7. 开关与回滚

- 新规则版本需 feature flag / active rule status；默认关闭；
- 若数据质量或验证失效，切换回仅 OBSERVED_ONLY；
- 不以修改已成交或已产生决策来“修复”历史；
- 保留旧 v1 路径与原报告。

## 8. 测试与验收（实现时）

- 当前 INSUFFICIENT：新 BUY 全部 OBSERVED_ONLY，不影响决策结果；报告中中文清楚；
- 构造测试：验证通过 + 闸门命中 → EXCLUDED；未命中 → OBSERVED_ONLY/APPLIED 由规则版本决定；
- 验证未通过时不得写入 APPLIED（强制拒绝）；
- 快照不可变；asOf 早于 review 日期不可见；无未来泄漏；
- 同一 rule_version 的闸门复算幂等；
- 不得回写/修改旧决策、旧 memo、旧凭证、旧链；
- human/machine 报告同源：数字与 3-12 API 一致；
- full end-to-end：创建 BUY → snapshot → human brief → dual view。

## 9. 现在不实现的部分

- 不把验证改判 INSUFFICIENT → PASS；
- 不开启闸门、不改现有 v1 评分；
- 不凭空设阈值权重；
- 先完成 3-13～3-15 后，待后续前瞻样本足够，再评审本详细设计并确认实现。
