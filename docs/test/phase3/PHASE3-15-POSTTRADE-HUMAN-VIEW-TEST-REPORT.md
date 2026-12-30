# PHASE3-15 事后评价：组合回顾、归因、执行与经验 — 测试报告

> **文档 ID：** DOC-PHASE3-15-REPORT
> **版本：** v0.1 · 2026-12-30
> **阶段：** PHASE3-15
> **状态：** 🧪 已实现并部署，开发自测通过（待用户验收）
> **维护人：** hakira
> **上游：** [PHASE3-15 设计](../../design/phase3/PHASE3-15-POSTTRADE-HUMAN-VIEW-DESIGN.md) · [详细设计](../../detailed-design/phase3/PHASE3-15-POSTTRADE-HUMAN-VIEW-DETAILED-DESIGN.md) · [INDEX](../../INDEX.md)

## 1. 本次交付

- 只读 API：GET /quant/human/post-trade?accountId=&fromDate=&toDate=，需 QUANT_VIEW。
- 新包：com.hakira.ledger.quant.human.posttrade；HumanPostTradeController、HumanPostTradeService。
- 复用 PHASE3-12 的 EvaluationV2Service、BrinsonAttributionService、TcaService 与 quant_factor_validation / quant_factor_panel 数据。
- 不改原始 3-12 API/数字；不新建表；不修改 v1 规则、交易、凭证。

## 2. 测试结果

- HumanPostTradeServiceTest 3/3；HumanPostTradeContractTest 1/1（QUANT_VIEW 权限、无权限抛业务异常）。
- Maven package 成功；quant 重建部署成功；真实 gateway 请求 resultCode=0。
- 真实 smoke（SIM-QTEST-01，2026-12-01～2026-12-29）：
  - 顶层 schemaVersion=human-posttrade-v1、stage=post、fromDate=2026-12-01、toDate/asOfDate=2026-12-29。
  - 四个区块：performance / attribution / execution / experience，均非空。
  - performance headline：时间加权收益 -0.16%、最大回撤 0.37%、同期沪深300 -4.92%、跑赢4.76个百分点，明确“仅21个交易日，短样本只作参考”。
  - performance 指标与 EVAL_V2 对平：时间加权收益 -0.1571%、最大回撤 0.3687%、相对基准超额 4.76 个百分点；Sharpe -2.3681、Sortino -3.4192、Calmar -5.0700。
  - attribution：行业配置贡献 -0.83%、选股贡献 3.60%、交互贡献 -3.48%、平均现金仓位 93.3%、现金拖累 -0.79%；按20个归因日计算，首日无期初持仓已明确说明。
  - execution：594策略订单、583成交/11撤单、成单率98.15%、数量成交率99.5%、费用3151.99元、换手1.20倍；下一交易日开盘成交434笔滑点0.00个基点；历史盘中回补成交没有独立基准，提示“无法判断”，不显示0滑点。
  - experience：三组反馈因子状态均为证据不足；覆盖0.48%（425/88,638），5日有效样本9日/215条；20日观察尚无结果；usableForDecision=false，注明本轮不用于下一笔买入。
- 默认响应（移除 technicalDetails 后）的 JSON 字符串中不包含：EVAL_STD_V2、allocation、INTRADAY_BF、NO_FORWARD_WINDOW、INSUFFICIENT、v2（实际 smoke 验证计数均为0）。原始标准/警告码只存在 technicalDetails。
- 16 条警告均已转成中文 text + whatToDo，并带 source（组合表现/行业归因/执行质量/反馈经验）。
- healthcheck（2026-12-30）全部通过；chain/verify valid=true、mismatch=0。
- 只读：请求不写任何 quant_decision、trade_order、trade_fill、journal_entry；服务只有 SELECT 与纯转换。

## 3. 已知限制

- 依赖的原始数据各自有范围：Brinson 实际使用 20 天（12-01 无上一日持仓被跳过），Evaluation V2 为 21 天；已在响应中分别标注。
- 评估为21交易日短样本机械年化，仅信息性；Brinson 基准为内部50/50等权政策参考，非官方、非可交易；归因收益为毛收益；行业成员静态。
- 反馈因子仍 INSUFFICIENT；experience 只在人话层表达，不改变真实验证状态。
- 本接口不提供全量逐日序列/明细列表分页；这些仍按需用3-12原 API；不修改原 API。
- 未改前端；未发 Kimi 消息（按任务边界）。
