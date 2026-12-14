# PHASE2-02 交易记账适配 — 详细设计

> **版本：** v1.0 · 2026-12-07
> **阶段：** PHASE2-02· **状态：** ✅ dev/uat 双库回放验证通过
> **前置：** [PHASE2-02 设计](../../design/phase2/PHASE2-02-TRADE-BOOKING-DESIGN.md) · [PHASE2-01 模拟器详设](PHASE2-01-TRADE-SIMULATOR-DETAILED-DESIGN.md)

---

## 一、模块结构

```
hakira-ledger-trade/                 # 端口 9040
├── controller/TradeController       # /trade/fills /positions /reconcile
├── service/TradeBookingService      # 成交→凭证、幂等、对账
├── mapper/TradeMapper               # trade_* + journal_* + audit_log
├── dto/FillEventRequest             # 成交事件 DTO
└── config/TradeExceptionHandler     # BizException → Result
```

依赖：`hakira-common`、spring-boot-starter-web、mybatis、mysql-connector-j。
**不接 Nacos**（本地固定端口，网关用 `http://localhost:9040` 直连）。

## 二、凭证模板

### 2.1 买入

| 行 | 科目 | 借 | 贷 |
|----|------|----|----|
| 1 | 1101 交易性金融资产 | 成交金额 | 0 |
| 2 | 6111 投资收益（费用） | 费用合计 | 0 |
| 3 | 1002 银行存款 | 0 | 成交金额 + 费用 |

平衡：借 = 金额 + 费用 = 贷 ✅

### 2.2 卖出

设：金额 A、费用 F、结转成本 C、盈亏 G = A − C

| 行 | 科目 | 借 | 贷 |
|----|------|----|----|
| 1 | 1002 银行存款 | A − F | 0 |
| 2 | 6111 投资收益（费用） | F | 0 |
| 3 | 6111（盈利）/ 6111（亏损） | 亏损 −G | 盈利 G |
| 4 | 1101 交易性金融资产 | 0 | C |

- 盈利：借 = (A−F)+F = A；贷 = G+C = A ✅
- 亏损 L=−G：借 = (A−F)+F+L = C；贷 = C ✅

### 2.3 成本结转

```
C = round(持仓成本 × 卖出数量 / 持仓数量, 2)   # 移动加权平均
新成本 = 原成本 − C
```

### 2.4 期初资金凭证

账户初始 20 万必须有来源，否则 1002 余额与账户现金差 20 万。初始化时写入：

| 科目 | 借 | 贷 |
|------|----|----|
| 1002 银行存款 | 200,000 | 0 |
| 4001 实收资本 | 0 | 200,000 |

凭证号 `PZ-OPEN-001`，entry_id 固定、幂等（见 `file/phase18_trade_opening.sql`）。

## 三、幂等与并发

| 场景 | 处理 |
|------|------|
| 同一 fillId 重复投递 | 查 `trade_voucher_link`，存在则直接返回原凭证（duplicate=true） |
| 成交已写但无凭证关联 | 抛业务异常，人工排查（不应出现） |
| 凭证号并发 | `voucher_sequence` + `LAST_INSERT_ID`（与 entry 同机制） |
| 重复成交写库 | `trade_fill.fill_id` 主键兜底 |

## 四、期间校验

- 记账前查 `accounting_period`：CLOSED → 抛 1009；
- 期间不存在 → 自动建 OPEN；
- 与 entry/stock 同一套期间表。

## 五、对账口径（/trade/reconcile）

| 项 | 交易域 | 账簿 |
|----|--------|------|
| 现金 | `trade_account.cash_total` | 1002 借方−贷方 |
| 持仓成本 | Σ `trade_position.cost_amount` | 1101 借方−贷方 |
| 已实现损益 | Σ(卖出金额−成本) − Σ费用 | 6111 贷方−借方 |

返回三项差额（diffCash/diffCost/diffPnl），必须全为 0。

## 六、回放脚本

```bash
cd trade-sim
python3 replay.py                                  # 回放到 dev:9040
python3 replay.py --url http://localhost:9041/trade/fills   # 回放到 uat:9041
python3 replay.py --repeat 2                       # 验证幂等
```

脚本读取 `out/events.jsonl` 中的 `ORDER_FILLED`，逐条 POST，汇总新增/重复/失败。

## 七、限制

| 限制 | 说明 |
|------|------|
| 单账户 | 默认 SIM-001，事件可带 accountId |
| 无冲销原因 | 后续加 reason |
| 不做部分红冲 | 仅全额反向 |
| 不接消息队列 | 当前 HTTP 回放，PHASE2-04 改 outbox/Kafka |
| 无环境防呆 | 靠启动参数指定库名（待补 F-21） |

## 八、变更记录

| 版本 | 日期 | 变更 |
|------|------|------|
| v1.0 | 2026-12-07 | 首版：凭证模板、幂等、期间校验、对账公式、回放脚本 |
