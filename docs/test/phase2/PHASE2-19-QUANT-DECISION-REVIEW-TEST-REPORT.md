# PHASE2-19 量化决策记录与 T+1 复盘 — 测试报告（占位）

> **版本：** v1.0 · 2026-12-23
> **阶段：** PHASE2-19
> **状态：** 🟡 设计完成，待开发（尚无实现/无实测）
> **设计：** [设计文档](../../design/phase2/PHASE2-19-QUANT-DECISION-REVIEW-DESIGN.md) · [详细设计](../../detailed-design/phase2/PHASE2-19-QUANT-DECISION-REVIEW-DETAILED-DESIGN.md)

---

本阶段目前只完成设计文档；测试在实现后补：

- 决策生成/确认/取消状态机；
- 从 2026-12-22 QR-MED-SCORE-V1 的 run 生成决策卡（Top10、100,000 预算）；
- `trade_order.strategy = decision_id` 的成交关联；
- preview（T+1 开盘 gap / 假设费后收益 / 止损止盈触及）；
- review（费后净收益/基准/超额/MAE/MFE）与手算比对；
- 累计 stats；权限与异常（无委托、未到行情日）；
- doc-lint、healthcheck、回归 PHASE2-18。

当前无测试结论，不得宣称通过。