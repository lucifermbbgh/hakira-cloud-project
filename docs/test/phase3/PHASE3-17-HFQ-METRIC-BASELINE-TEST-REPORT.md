# PHASE3-17 HFQ 指标与 SW21-SEMI 数据底座 — 测试报告

> **阶段：** PHASE3-17（数据底座子项；全年交易模拟尚未开始）
> **时间：** 2026-12-30
> **提交范围：** phase55 / quant_industry_node / quant_metric / quant_rule / HFQ 计算路径
> **状态：** 🧪 数据底座完成并自测通过（待用户验收）

## 1. 本次交付

- 新增 SW21-SEMI 半导体行业节点（180 只：PHASE3-17-内部半导体研究池-V1）。来源：申万 801081 当前成分快照，非官方历史时点成员。
- 新增 2026-12-30 行业快照：IND-SW2021-20261230-50a43444；全量节点 9、成员 297（医药 79 + 银行 38 + 半导体 180），根 3；content checksum = 50a43444f285fd0a3147d891a83074370c27f1826afc16a24e16a61d3e2d7205。重建后与真实内容重算一致。
- 修复旧行业成员查询的 as-of 选择：由“全局最新日期”改为“每个 industry_code 各自最新”，否则 SW21-SEMI 的 2026-12-30 会把旧医药池隐藏。旧 SW21-MED 成员仍为 79，SW21-BANK 仍为 38。
- 新增 HFQ 指标定义与版本：TREND_STRENGTH_HFQ、ROC20_HFQ、VOL20_HFQ、AMT20_HFQ、RSI14_HFQ。data_source=MARKET_DAILY_BAR_HFQ；definition_hash 按 FACTOR_DEF_V1 生成。
- 新增规则：QR-MED-SCORE-V1-HFQ（SW21-MED，5 个 HFQ 指标，权重 30/25/20/15/10，topN10）；QR-SEMI-SCORE-V1-HFQ（SW21-SEMI，同权重）。原有 QR-MED-SCORE-V1、QR-BANK-SCORE-V1 未改。
- 新增 POST /quant/metrics/compute-hfq?tradeDate=&industryCode= （QUANT_MANAGE，只写 *_HFQ 指标码；不调用旧 compute）。
- 新 HTTP 路由：_HFQ 规则运行时自动调用 computeHfq；旧规则仍走旧 compute。

## 2. HFQ 计算口径

- 后复权四价 = market_daily_bar 的 open/high/low/close × 生效 factor，保留 4 位小数（与现有 /market/data hfq 的 price scale 一致）。
- factor 来自 market_adjust_factor，按 trade_date 向前生效；事件前及无记录时按 factor=1。
- AMT20_HFQ 使用原始 market_daily_bar.amount 的 20 日均值（成交额不随复权价缩放）；RSI/ROC/波动/趋势使用 hfq close 与 high/low/open 四价。
- 600285 于 2026-06-11 的 EX_RIGHTS factor=9.0526538364；手工用前163日 hfq 价复算 TREND_STRENGTH_HFQ=-0.004774、ROC20_HFQ=-0.011063、VOL20_HFQ=0.212766、RSI14_HFQ=55.020753、AMT20_HFQ=142,589,463.90，均与 quant_metric_value 一致（6 位小数）。
- 与现有 /market/data hfq API 采用相同的 4 位价格舍入，避免手工核对差异。

## 3. 测试数据覆盖

- 预热：2025-09-01～2025-12-31 共 82 个交易日，两行业均计算 HFQ；共 99,777 条 HFQ 值。
- 2026 验证日：2026-01-05，两行业 1,225 条 HFQ 值；两个规则 run.hitCount=10、universe 79/180。
- 批量安全验证后继续到 2026-12-29：240 个交易日，2026 年 HFQ 值 304,082 条（5 个 HFQ 指标、259 个有值代码）。
- 全期间：2025-09-01～2026-12-29 共 322 个交易日、403,859 条 HFQ 值。
- 两 HFQ 规则各 322 条 run（644 条，240 个 2026 日期），所有 run 的 hitCount=10；universe 分别 79/180。未创建任何 quant_decision/订单/成交；12-30 日线还未入库，未计算。
- 新指标字典：/quant/metrics 从 12 条变 17 条（9 个旧 + 5 HFQ + 3 FB）；SW21-SEMI 成员 180，SW21-MED 仍79，SW21-BANK 仍38；行业节点 9。

## 4. 旧指标隔离证据

- 操作前保存 baseline：trade_date 2026-11-30～2026-12-28 的旧指标 value 共 22,113 行，sha256=392af2884974748cb859b63457fc84b5dd6c008501be1eeb0244fe3ff77554f4。
- 操作后同范围、排除 *_HFQ 后：22,113 行、同 sha256，完全一致（match=true）。
- 注意：未排除 HFQ 时同一范围有三万条新增 HFQ 行，这是预期的新指标；旧指标不是被覆盖。
- 旧 quant_metric 定义（12 条包含 FB）：sha256=fe85250be897d5b98e533c08ecc1245e5c5cdba5ff08f21b3429270a9922ef41，前后一致。
- 没有新增旧规则 run；HFQ 规则运行后 quant_decision 当日新增 0。
- 回填的旧值基础来自原 9 指标（22113 = 21 日期 × 约1053）；HFQ 是新增不替换。

## 5. 自动化测试

新增 HfqMetricServiceTest：3/3 通过（2026-12-30）：
- adjustHfqBars 确认只对四价复权、event 按日期生效、amount 不变；
- computeHfq 只写 5 个 _HFQ 码，valueRows=5；
- 旧 compute 只写 9 个旧码，没有 _HFQ。
HumanGlossaryTest：3/3 通过（新增 HFQ 术语与半导体行业标签）。
QuantMetricSeriesTest 通过（既有序列行为）。
全量 quant 模块测试：357 passed / 0 failed / 0 errors（2026-12-30）。
全量后旧值 22,113 行 sha256 再次核对一致。
注：Surefire Java agent 偶发 StackWalkerStrategy 启动异常，测试中仅把服务日志级别设为 OFF 规避；不影响生产接口。

## 6. 限制与后续

- SW21-SEMI 是当前静态名单，不是 2026 历史时点成分；16 只纳入日期晚于 2026-01-05；存在前视/幸存者偏差，报告需明示。
- 2026-12-30 日线尚未到库，本轮未计算；
- HFQ 指标只生成数据，尚未进入决策/交易/反馈实际验证（后者是下一阶段开发）。
- HFQ 计算按 4 位复权价舍入；原始价格与复权因子分列，不能用 hfq 价称为真实可成交价。
