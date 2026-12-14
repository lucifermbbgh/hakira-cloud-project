# PHASE2-02 交易记账适配 — 设计文档

> **版本：** v1.0 · 2026-12-07
> **阶段：** PHASE2-02
> **状态：** ✅ 已完成（dev/uat 双库验证通过）
> **前置：** [PHASE2-01 设计](PHASE2-01-TRADE-SIMULATOR-DESIGN.md) · [交易路线](../../requirements/QUANT-TRADING-ROADMAP.md)

---

## 一、阶段目标

把模拟器产出的 `ORDER_FILLED` 事件转换为**借贷平衡的会计凭证**，并保证：

1. **一成交一凭证**，`fill_id` 幂等（重复投递不重复记账）；
2. 费用按准则计入 **6111 投资收益**，1101 只记成交金额；
3. 提供**对账接口/报告**：持仓、成本、现金、已实现盈亏与交易域一致。

## 二、模块划分

新建 Maven 模块 `hakira-ledger-trade`：

| 包 | 职责 |
|----|------|
| `controller` | 事件接收（`POST /trade/events/fill`）与查询 |
| `service` | 记账适配（成交 → 凭证）、幂等、对账 |
| `mapper` | trade_* 表 + journal_* 表（与 entry 同库） |
| `pojo` | 交易域实体 |

> 复用 `hakira-ledger-api` 的 DTO；复用 entry 的 `JournalEntryMapper` 写入方式（同库直写，与 stock 结转凭证一致）。

## 三、数据流

```
模拟器 events.jsonl
   → （PHASE2-02 先用脚本/HTTP 回放）POST /trade/events/fill
   → TradeBookingService.book(fill)
       1. 幂等校验：trade_voucher_link.fill_id 是否已存在
       2. 生成凭证：journal_entry + journal_entry_line（借贷平衡）
       3. 写关联：trade_voucher_link(fill_id, entry_id, voucher_no)
       4. 写审计：audit_log（operation=TRADE_BOOKED）
   → 对账任务：每日比对 trade_position / trade_account / 6111
```

## 四、凭证映射规则

| 场景 | 借方 | 贷方 |
|------|------|------|
| 买入成交 | 1101 交易性金融资产（成交金额） | 1002 银行存款（成交金额 + 费用） |
| 买入费用 | 6111 投资收益（费用） | —（并入上方贷方金额） |
| 卖出成交 | 1002 银行存款（成交金额 − 费用） | 1101 交易性金融资产（结转成本） |
| 卖出损益 | 1002 / 6111（盈）或 6111（亏） | 6111（盈）/ 1002（亏） |

> 实操：一笔成交生成**一张凭证、多行分录**，保证借方合计 = 贷方合计。
> 成本结转按**移动加权平均**，与 `trade_position.cost_amount` 同口径。

## 五、幂等设计

- 幂等键：`fill_id`（成交唯一）；
- 表 `trade_voucher_link`：`fill_id` 主键、`entry_id`、`voucher_no`、`created_at`；
- 重复事件：查表存在则直接返回原凭证号，不重复写。

## 六、对账口径

| 项 | 交易域 | 账簿 |
|----|--------|------|
| 持仓数量 | `trade_position.qty_total` | 1101 明细按标的汇总数量 |
| 持仓成本 | `trade_position.cost_amount` | 1101 明细余额 |
| 现金 | `trade_account.cash_total` | 1002 余额 − 冻结 |
| 已实现盈亏 | Σ(卖出净额 − 成本) | 6111 发生额（剔除费用部分） |

## 七、验收标准

- [x] 118 笔成交全部生成凭证，借贷平衡
- [x] 重复投递 10 次，账簿无重复凭证
- [x] 持仓/成本/现金/已实现盈亏 4 项差异 = 0
- [x] 审计日志含 `TRADE_BOOKED` 且 operator 为真实用户
- [x] 期间已结账时拒绝记账（复用 PERIOD_CLOSED）

## 八、风险

| 风险 | 应对 |
|------|------|
| 跨服务事务（trade → entry） | PHASE2-02 先同库事务写入；PHASE2-04 改 outbox + 幂等消费 |
| 成本口径与模拟器不一致 | 统一使用移动加权平均，PHASE2-02 联调用对账脚本验证 |
| 凭证号并发 | 复用 PHASE2-01 的 voucher_sequence 发号 |

## 九、变更记录

| 版本 | 日期 | 变更 |
|------|------|------|
| v1.0 | 2026-12-07 | 首版：模块、数据流、凭证映射、幂等与对账 |
