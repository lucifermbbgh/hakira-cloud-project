# PHASE2-07 区块链存证 — 详细设计

> **版本：** v1.1 · 2026-12-22
> **阶段：** PHASE2-07
> **状态：** ✅ 开发/测试完成（待验收；v1.1 凭证哈希剔除 status）
> **上游：** [设计文档](../../design/phase2/PHASE2-07-BLOCKCHAIN-DESIGN.md)

---

## 一、DDL（file/phase27_chain_proof.sql）

| 表 | 列与约束 |
|----|---------|
| chain_block | height bigint PK（连续递增）/ block_hash varchar(64) / prev_hash varchar(64) / merkle_root varchar(64) / anchor_type varchar(32) / period varchar(6) NULL / item_count int / note varchar(255) / created_at datetime |
| chain_record | record_id bigint AUTO_INCREMENT PK / block_height bigint / record_index int / record_type varchar(32) / biz_key varchar(64) / payload_hash varchar(64) / leaf_hash varchar(64) / summary varchar(255) / created_at datetime；UNIQUE(block_height, record_index)、UNIQUE(record_type, biz_key)；KEY(record_type, biz_key) |
| chain_reconcile | run_id varchar(32) PK / run_time datetime / chain_valid tinyint(1) / block_count / record_count / anchored_vouchers / matched_vouchers / mismatched_vouchers / unanchored_vouchers / status varchar(16) / detail varchar(1000)；KEY(run_time) |

已登记：`scripts/db-init.sh`（`run_sql phase27_chain_proof.sql`）、`docs/conventions/目录约定.md`；dev/uat 均已执行。

## 二、代码结构（hakira-ledger-entry）

| 类/文件 | 说明 |
|---------|------|
| chain/ChainHasher | SHA-256、金额规范化、VOUCHER/AUDIT_EVENT/PERIOD 载荷哈希、叶哈希、区块哈希、创世 prevHash |
| chain/MerkleTree | root(leaves)、proof(leaves, index)、verify(leaf, steps, root)；奇数层复制最后一个节点 |
| dto/chain/*（10 个） | ChainAnchorRequest/Response、ChainBlockView、ChainRecordView、ChainBlockDetail、ChainRecordProof、MerkleStep、ChainIssue、ChainVerifyResult、ChainReconcileView（均带 @Schema 中文说明） |
| mapper/ChainMapper | 区块/记录/对账读写；未存证凭证（status != DRAFT）、审计事件、期间与汇总查询；待比对数据的读取 |
| service/ChainService | anchor / blocks / blockDetail / proof / verify / reconcile / reconciles；currentPayloadHash 统一重算口径 |
| controller/ChainController | `/chain/**` 7 个接口，@Tag(name="区块链存证") + @Operation/@Parameter/@RequestBody 说明 |
| 网关 application.yml | 新增 `chain-api` 路由：`/chain/**` → `lb://hakira-ledger-entry`，JwtAuth |
| scripts/smoke_accounting.py | 新增只读检查 `chain verify & proof` |

## 三、算法与流程

### 3.1 哈希口径

- 金额 `amount()`：BigDecimal 保留 2 位 HALF_UP 的 plainString；日期/时间取字符串（`entryDate` 为 yyyy-MM-dd；`createdAt`/`createTime`/`closedAt` 为 yyyy-MM-dd HH:mm:ss）；
- **VOUCHER 载荷不包含 `status`**（v1.1）：POSTED→REVERSED/VOID 等属于合法业务状态流转（冲销会新增反向凭证并把原凭证置 REVERSED），不能误报为篡改；也不包含 `version`、`create_time`、`update_time`、`workflow_instance_id`；
- 仅对 `status != DRAFT` 的凭证出块（草稿可编辑，不进入哈希）；
- 载荷 JSON：用 `LinkedHashMap` 固定插入顺序（Jackson 输出顺序即插入顺序），列表按业务顺序（分录按 line_no，aux 按 line_no/dimension/value）；
- 叶子：`sha256(recordType + "|" + bizKey + "|" + payloadHash)`；
- 区块：`sha256(height + "|" + prevHash + "|" + merkleRoot + "|" + createdAt + "|" + anchorType + "|" + (period or "") + "|" + itemCount + "|" + (note or ""))`。

### 3.2 出块（POST /chain/anchor）

1. 校验 period（可选，6 位数字且在 `accounting_period` 存在）；limit 限制 1~2000（默认 500）；
2. 收集：`unanchoredVouchers(period, limit)`（`status != 'DRAFT'` 且无 VOUCHER 存证记录）、可选 `unanchoredAuditLogs(limit)`、可选期间快照（`recordByBiz(PERIOD, period@status)` 不存在时）；
3. 无记录 → 1000「没有需要锚定的记录」；
4. 计算 sort 后叶序：先 VOUCHER、后 AUDIT_EVENT、最后 PERIOD；`merkleRoot = MerkleTree.root(leaves)`；
5. `height = maxHeight + 1`，`prevHash = lastBlockHash`（首块 64 个 0）；`now = LocalDateTime.now().withNano(0)`；
6. `anchorType` = 仅一类则取该类型，否则 `MIXED`；`note` = 各类型计数（如 `VOUCHER=39, PERIOD=1`）；
7. 计算 `blockHash`，依次插入 `chain_block` 与 `chain_record`（record_index 从 0 递增）；事务内完成；
8. 返回区块头 + `voucherCount/auditCount/periodCount` + 块内记录。

### 3.3 证明（GET /chain/records/{recordType}/{bizKey}）

1. 按 `(recordType, bizKey)` 取唯一存证记录；不存在 → 1000；
2. 取所在区块与块内全部记录叶子（按 record_index）；生成 `MerkleStep` 列表（每个 step.position 为兄弟节点位置 LEFT/RIGHT）；
3. `proofValid = MerkleTree.verify(leaf, steps, block.merkleRoot)`；
4. `currentPayloadHash`：VOUCHER 用当前 `journal_entry` + 分录 + 辅助核算重算；AUDIT_EVENT 用当前 `audit_log` 重算；PERIOD 用当前期间行 + 当前汇总重算（状态不同则哈希不同）；
5. `currentMatches = (currentPayloadHash == payloadHash)`；`message` 给出中文结论。

### 3.4 全量校验（GET /chain/verify）

- 区块循环（按 height 升序）：检查 prevHash 是否等于前块 blockHash（首块为创世）、重算 blockHash 比对、按块内记录重算 Merkle 根比对、item_count 与记录数比对；
- 已存证 VOUCHER/AUDIT_EVENT 逐条重算当前载荷哈希比对（缺失 → `*_MISSING`，不一致 → `*_MISMATCH`）；
- 期间：对当前 `accounting_period(status)` 的 `period@status` 查找存证记录，缺失 → 记入 `unanchoredPeriods`；存在则比对载荷哈希；
- 统计 `unanchoredVouchers`（`status != DRAFT` 且未存证）、`unanchoredAuditEvents`；
- `chainValid` = 区块级问题为空；`valid` = chainValid 且无 VOUCHER/AUDIT/PERIOD 哈希不一致；
- 返回问题明细 `issues`（类型见设计文档 §六）。

### 3.5 对账（POST /chain/reconcile、GET /chain/reconciles）

- 调用 `verify()`；`status = valid ? PASS : FAIL`；拼接 `detail`（链完整性、凭证/审计/期间存证与匹配计数、未存证数）；
- `run_id = "CR-" + IdGeneratorUtil.getId()`；写入 `chain_reconcile`；返回该行；
- 历史查询按 `run_time DESC, run_id DESC`，limit 1~200（默认 50）。

## 四、接口与错误码

| 方法 | 路径 | 成功返回 |
|------|------|---------|
| POST | /chain/anchor | ChainAnchorResponse |
| GET | /chain/blocks?page=&size= | PageResult<ChainBlockView> |
| GET | /chain/blocks/{height} | ChainBlockDetail |
| GET | /chain/records/{recordType}/{bizKey} | ChainRecordProof |
| GET | /chain/verify | ChainVerifyResult |
| POST | /chain/reconcile | ChainReconcileView |
| GET | /chain/reconciles?limit= | List<ChainReconcileView> |

错误统一 `resultCode=1, errorCode=1000`：period 非 yyyyMM / 期间不存在；无待锚定记录；recordType 非法；bizKey 为空；存证记录不存在；区块不存在。

## 五、测试计划

| 用例 | 方法 |
|------|------|
| 出块 | POST /chain/anchor（期间 + includeAudit）；重复锚定 1000；期间非法 1000 |
| 区块查询 | GET /chain/blocks 与 /chain/blocks/{height}（含记录顺序） |
| 记录证明 | VOUCHER / AUDIT_EVENT / PERIOD 的 proofValid、currentMatches、路径步数 |
| 全量校验 | GET /chain/verify（全部匹配、未存证 0） |
| 篡改检测 | 改凭证分录金额 → VOUCHER_MISMATCH；改区块头 → BLOCK_HASH；还原后恢复通过 |
| 对账 | POST /chain/reconcile（PASS 落表）；GET /chain/reconciles |
| 回归 | smoke_accounting.py（含 chain verify & proof）、doc-lint |

## 六、变更记录

| 版本 | 日期 | 变更 |
|------|------|------|
| v1.0 | 2026-12-22 | 首版：表、哈希/Merkle 算法、出块/证明/校验/对账流程与接口 |
| v1.1 | 2026-12-22 | 凭证载荷哈希剔除 status（只存证非草稿凭证）；补充概念说明引用设计文档 §3.1~3.3、链选型论证引用设计文档 §十 |