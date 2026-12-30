# PHASE3-18 IT服务第二轮：801103 行业名录与候选股票池数据准备报告

> **文档 ID：** DOC-PHASE3-18-IT-SERVICES-UNIVERSE-DATA-PREP
> **版本：** v0.1 · 2026-12-30
> **阶段：** PHASE3-18（第二轮 IT服务，行业数据准备）
> **状态：** 🧪 数据准备完成；行业候选池 108；仅研究用行业快照，未挂规则、未下单、未改账户
> **目标区间参考：** 2026-01-01～2026-12-29（首个交易日 2026-01-05；末 2026-12-29）
> **上游：** [PHASE3-18 IT服务分钟可行性报告](PHASE3-18-IT-SERVICE-MINUTE-FEASIBILITY-TEST-REPORT.md) · [文档索引](../../INDEX.md)

## 0. 结论

1. **原始当前名单**：申万 `index_component_sw(symbol='801103')` 返回 **123** 只，列为序号/证券代码/证券名称/最新权重/计入日期；原文件与 meta 已存 `.runtime/phase318/raw/`，CSV sha256=`445e03ee24623e09a9e7fd90ae3ad7aeb06e7177662dbd81f2be368c83e5f67d`。
2. **候选股票池 eligible=108，excluded=15**。主要排除：当前 ST/退 10，2026 摘帽 1，指数计入日期晚于 2025-12-31 的 4；2026 新上市、2026-12-29 前退市、无 2025 日线的排除均为 0。
3. **已写入研究快照**：`IND-SW2021-20261229-da8ab1b1`，PUBLIC_POC，is_official=0 / is_poc=1，2 个节点（`SW21-COMPUTER` 计算机 1级 → `SW21-IT-SERV` IT服务Ⅱ 2级），108 只成员。校验和 `da8ab1b1bd5fa5c82cba59a93fb9063d0fcf67be48af5771a2d8377b2da6539a`。
4. **主表也放入 108 只**（`quant_industry_member`，as_of=2026-12-29，source=`SW801103_CURRENT_SNAPSHOT_20261230_ELIGIBLE108`）；`/quant/industry/members?industryCode=SW21-IT-SERV` 返回 108，原有医药 79、旧快照 297 不受影响；未挂 `quant_rule`，未改旧快照。
5. **这是可复现的‘当前 Surviving 成员代理筛选’，不是完整的 2025-12-31 历史时点名单**。未找到可用的历史成员快照；用当前 801103 + `计入日期` 截止做 membership 代理，仍存在幸存者/前视偏差。详细限制见 §4。

## 1. 数据源与原始文件

| 数据源 | 获取接口 | 行数/范围 | 文件 |
|---|---|---|---|
| 申万 801103 当前成分 | `ak.index_component_sw(symbol='801103')` | 123 行；计入日期 2021-12-13～2026-11-03 | `.runtime/phase318/raw/sw_index_component_801103.csv` + `_meta.json` |
| 深交所简称变更 | `ak.stock_info_sz_change_name(symbol='简称变更')` | 7,525 行历史；含变更日期 | `.runtime/phase318/raw/stock_info_sz_change_name.csv` |
| 新浪曾用名（沪市） | `ak.stock_info_change_name(symbol=...)` | 45 只调研；21 只有名称序列，24 只无记录；无日期 | `.runtime/phase318/raw/sina_change_name_SH_801103.json` |
| 东财个股公告（缺曾用名沪股） | `ak.stock_individual_notice_report` 2025-01-01～2026-12-29 | 24 只，风险警示标题命中 0 | `.runtime/phase318/raw/eastmoney_notice_check_missing_SH.json` |
| 东财个股公告（有 ST 历史沪股+300096） | 同上 | 6 只风险标题 0 命中；300096 命中 24 条含 2026-09-24 撤销其他风险警示 | `.runtime/phase318/raw/eastmoney_notice_check_SThistory_2025_2026.json` |

所有源文件 sha256、来源 URL、mtime、限制见 `.runtime/phase318/raw/source_manifest.json`；筛选结果见 `candidates_all_123.json`、`candidates_eligible.json`、`candidates_excluded.json`、`screen_summary.json`、`excluded_codes_by_reason.json`、`delivery_summary.json`。

**未能取得**：`ak.stock_industry_clf_hist_sw()`（申万行业分类历史 `StockClassifyUse_stock.xls`）请求返回 HTTP 502，无本地缓存；`stock_zh_a_disclosure_report_cninfo` 返回 JSON 解析失败，未使用。因此没有权威的 2025-12-31 完整成分表，也没有完整的沪市历史简称日期表。

## 2. 筛选口径（primary）

| 规则 | 数据依据 | 结果 |
|---|---|---|
| 2025 年已存在 | `market_daily_bar` 在 2025 有至少一条日线；不依赖 `market_instrument.list_date`（123 只全为 NULL） | 123 全通过 |
| 2026 新上市 | 无 2025 日线→排除；最晚上市代理为 301638 南网数字首个日线 2025-11-18 | 排除 0 |
| 截至 2026-12-29 未退市 | `market_instrument.status=ACTIVE` 且存在 2026-12-29 日线（123 只均 2026-12-29；delist_date 字段全 NULL） | 排除 0 |
| 当前非 ST及以下 | `market_instrument.name` 含 ST/退 → 当前风险警示 | 排除 10 |
| 2025-12-31 非 ST | 深市：以深交所简称变更记录推 2025-12-31 简称（ST/*ST/退→排除）；沪市无带日期简称历史，见限制 | 2025-12-31 为 ST 的 5 只（均在排除集） |
| 2026 从告警升级为无告警（摘帽） | 深市：2026-01-01～2026-12-29 由含 ST/退简称改为不含者；沪市用东财 2025–2026 公告标题否证 | 深市 `300096 易联众`，2026-09-24 公告撤销其他风险警示；排除 1 |
| 2025 年指数成员 | `计入日期 <= 2025-12-31`（计入日期 > 2025-12-31 剔除） | 排除 4 |

说明：4 只「2026 新纳入 801103」是 `002229 鸿博股份`、`300536 农尚环境`（均为 2026-07-02）、`600666 奥瑞德`（2026-07-02）、`600936 北投科技`（2026-11-03）。它们并非 2026 新上市，但按 `计入日期` 不能证明其是 2025-12-31 成员，剔除。

## 3. 结果

- `eligible`：**108**；`excluded`：**15**（当前 ST 10 + 2026 摘帽 1 + 计入日期晚于 2025-12-31 的 4，无重叠）。
- 当前 ST/退 10：`300020 ST银江`、`300044 *ST赛为`、`300167 ST迪威迅`、`300212 *ST易录`、`300245 ST天玑`、`300290 ST荣科`、`300419 ST浩丰`、`600476 *ST湘邮`、`603869 ST智知`、`688066 *ST航图`。
- 2025-12-31 为 ST 的 5（含当前 ST 与 300096）：`300020`、`300044`、`300096`、`300167`、`300419`。
- 2026 摘帽：`300096 易联众`（2025 年末 ST；2026-09-24 撤销其他风险警示；2026-09-28 简称 ST易联众→易联众）。
- 其它时段曾 ST、但 2025-12-31 已非 ST：`300300 海峡创新`（2025-08-14 摘帽，仍在 eligible）、`300536 农尚环境`（2025-05-23 摘帽；另因计入日期 2026-07-02 已排除）。如果用户的“2025ST”口径是「2025 年内任何时点曾 ST 都排除」，则 `300300` 需再剔除，eligible=107；当前 primary 口径是 2025-12-31 时点，eligible=108。
- 沪市曾用名含 ST 的 6 只（`600131`、`600728`、`600845`、`600589`、`600666`、`688500`）中，600666 已因计入日期 2026-07-02 排除；其余 5 只 2025–2026 东财公告标题未命中任何风险警示/撤销公告，当前非 ST，保留在 eligible（但 2025 年末状态无法由带日期简称证实，见 §4）。
- 108 只完整代码见 `.runtime/phase318/eligible_codes.txt`；每只的原始权重、计入日期、首/末 bar、2025 bar 数、ST flags 和排除原因在 `candidates_all_123.json`。

## 4. 能证明与不能证明（局限）

**能证明**：
- 当前 801103 的 123 只及 `最新权重`、`计入日期`（2026-12-30 抓取）。
- 每只 2025 年有至少一条日线、2026-12-29 有日线；`market_instrument` 均为 ACTIVE。
- 深市 78 只的简称变更日期和 2025-12-31/2026-12-29 名称，来自深交所批量简称变更。
- `300096` 2026 年撤销其他风险警示的公告（2026-09-24）及简称变更（2026-09-28）。

**不能证明 / 不能声称完整**：
1. **不是完整 2025-12-31 成分名单**。只有 2026-12-30 的当前成员；2025 或 2026 被调出 801103 的股票无法从当前接口看到。`计入日期 <= 2025-12-31` 是 current-member 的入场日期筛选，不是 official historical snapshot；`stock_industry_clf_hist_sw`（申万历史分类 xls）当天 HTTP 502，无缓存。
2. **没有历史权重**：`最新权重`是 2026-12-30 快照权重，不能追溯 2025/2026 每日权重。
3. **上市/退市字段为空**：`market_instrument.list_date`、`delist_date` 123 只全 NULL；「2025 已存在」和「未退市」使用日线存在性/ACTIVE 作代理。
4. **沪市历史 ST 不完整**：新浪曾用名无日期（21只成功，24只无记录）；只能对 6 只有 ST 曾用名的沪股和 24 只有缺记录的沪股做 2025–2026 东财公告标题负向筛选（未命中），不能视为官方完整历史风险警示表；`600666`、`600131` 等过去早年是否 ST 无法定时。
5. **存在选择前视/幸存者偏差**：用 2026-12-30 当前名单、2026-12-29 存活关系和 2026 年是否摘帽来构造 2026-01-01 起始的池子，本身使用了 2026 的后验信息。已剔除 2026 新纳入、2026 摘帽、当前 ST，避免最明显的前视；但「今天还在 801103」仍可能比 2025-12-31 的真实集合更优质（survivorship）。
6. **非官方**：`PUBLIC_POC`、`is_official=0`、`is_poc=1`；来源是公开网页抓取，条款未确认；只能作研究池，不能作为官方历史成员或合规结论。

## 5. DB 落地与校验

- 新节点 master：`quant_industry_node` 新增 `SW21-COMPUTER`（计算机，level1，parent NULL）与 `SW21-IT-SERV`（IT服务Ⅱ，level2，parent `SW21-COMPUTER`）；总节点 9→11；未改旧节点。
- 新成员 master：`quant_industry_member` 108 行，`standard_code=SW2021`、`industry_code=SW21-IT-SERV`、`as_of_date=2026-12-29`、`source=SW801103_CURRENT_SNAPSHOT_20261230_ELIGIBLE108`；总数 297→405（原 297 未改）。
- 新快照：`quant_industry_snapshot` / `_node` / `_member`：`IND-SW2021-20261229-da8ab1b1`、`PUBLIC_POC`、`is_official=0`、`is_poc=1`、`node_count=2`、`member_count=108`、`max_depth=2`、`checksum=da8ab1b1...`、`status=PUBLISHED`，写入经 `scripts/research-ops.sh industry-import` 校验（unknownInstrumentCount=0）。
- 旧快照 `IND-SW2021-20261230-50a43444` 的 297 成员未改；`quant_rule` 引用 `SW21-IT-SERV`/`SW21-COMPUTER` 为 0；未下单、未改任何交易/账户/决策。
- `/quant/industry/members?industryCode=SW21-IT-SERV` 返回 108；`?industryCode=SW21-MED` 仍 79。
- 写前备份：`.runtime/phase318/backups/industry_tables_before_20261230.sql`；导入 stdout/stderr：`industry_import_stdout.json`、`industry_import_stderr.log`。
- 导入审计事件已存证（anchor block 20），`chain/verify valid=true`、unanchoredAuditEvents=0；`scripts/docker-healthcheck.py` 全部通过。

## 6. 局限下可执行下一步

1. 如需严格的 2025-12-31 时点成员，需采购/接入历史行业成分快照（含纳入/剔除日期）与历史风险警示名单，再重建 stock universe；当前 108 只能称「当前成分 + 2025 入场截止」的候选代理池，不能称历史时点全集。
2. 本快照未挂 `quant_rule`、未用于交易；是否把 108 作为第二轮行业池由 lead 决策。如果口径是 2025 年内曾 ST 也排除，请再排除 300300（108→107）。
3. 重要缺口：历史权重（用于行业基准/Brinson）尚无；须补真实时点权重或明确以等权/静态权重替代。
