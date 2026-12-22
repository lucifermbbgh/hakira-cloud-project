# PHASE2-07 区块链存证 — 设计文档

> **版本：** v1.0 · 2026-12-22
> **阶段：** PHASE2-07（区块链存证）
> **状态：** ✅ 开发/测试完成（v1.0 过渡方案：本地哈希账本 + Merkle 锚定；FISCO BCOS 接入留后续；待验收）
> **模块：** hakira-ledger-entry（`com.hakira.ledger.entry.chain` / `ChainService` / `ChainController`；`file/phase27_chain_proof.sql`；网关 `/chain/**`）
> **关联：** [ROADMAP](../../requirements/ROADMAP.md) · [ARCHITECTURE](../ARCHITECTURE.md) §6.2.3

---

## 一、阶段目标

按 ARCHITECTURE §6.2.3 的既定方向：**先做哈希账本 / Merkle 锚定，再接 FISCO BCOS**；链上只存哈希，业务明细留在链下（账务表）。本期交付可独立运行、可校验、可对账的存证底座：

1. 不可篡改的**哈希链**：每个区块包含高度、前驱哈希、Merkle 根、区块哈希；
2. 凭证 / 审计事件 / 期间快照的**规范化载荷哈希**写入区块记录，叶子组成 Merkle 树；
3. 可按业务对象查询 **Merkle 证明** 并重算当前账簿哈希比对；
4. **全链校验**（区块哈希、前驱哈希、Merkle 根、记录数）与**链上/链下对账**结果落表；
5. 后续接 FISCO BCOS 时，只需把区块哈希对外锚定（出块逻辑与数据模型不变）。

## 二、范围

### 2.1 本期做

- 出块锚定：未存证的凭证（`status != DRAFT`）、可选未存证审计事件、指定期间的当前状态快照（`period@status`）；每类每次最多 `limit` 条（默认 500，最大 2000）；
- Merkle 树与证明（`MerkleStep`）；记录唯一键 `(record_type, biz_key)` 防重复存证；
- 区块列表/详情、记录证明、全量校验、链上链下对账与对账历史接口；
- 网关路由 `/chain/**` → entry（JwtAuth）；Knife4j 分组「区块链存证」；
- 表：`chain_block` / `chain_record` / `chain_reconcile`（`file/phase27_chain_proof.sql`，已登记 `db-init.sh` 与目录约定）。

### 2.2 本期不做（后续阶段/适配器）

- FISCO BCOS 3.x 节点、Solidity 链码（PostVoucher/ReverseVoucher/ClosePeriod 等）与 Java SDK 对接——留待接入外部链时实现；
- 附件哈希/链上完整凭证发布、白名单全量上链；
- 定时自动出块/自动对账调度（当前通过接口或脚本调用，可接调度）；
- 公链、发币、多租户。

## 三、总体设计

```text
账务表（链下）                        存证层（链上哈希，本服务）
 journal_entry / lines / aux   ──▶  VOUCHER 记录 ─┐
 audit_log                     ──▶  AUDIT_EVENT 记录 ├─▶ Merkle 树（叶子 = SHA256(type|bizKey|payloadHash)）
 accounting_period (+汇总)      ──▶  PERIOD 记录（period@status）┘
                                                        │
                                                        ▼
                                         chain_block（高度↑，prevHash，blockHash，merkleRoot）
                                                        │
                     ┌──────────────────┬───────────────┴───────────────┐
                     ▼                  ▼                               ▼
              /chain/records/...    /chain/verify              /chain/reconcile
              Merkle 证明 + 重算     全链校验 + 数据哈希比对      对账结论落 chain_reconcile
```

**哈希口径**（全部 SHA-256 小写 hex，UTF-8）：

| 对象 | 规范 |
|------|------|
| 载荷（payload） | 固定字段顺序的规范化 JSON（金额统一 2 位小数字符串），见下表 |
| 叶子 leaf | `SHA256(recordType + "\|" + bizKey + "\|" + payloadHash)` |
| Merkle 根 | 二叉；奇数层最后一个节点与自身配对复制；`SHA256(left + right)`；空块不出块 |
| 区块哈希 | `SHA256(height\|prevHash\|merkleRoot\|createdAt\|anchorType\|period\|itemCount\|note)`；创世块 `prevHash` = 64 个 `0` |
| 时间 | `yyyy-MM-dd HH:mm:ss`（秒级，与 DB datetime 一致；参与哈希） |

**载荷字段**：

| 类型 | 字段（顺序固定） | bizKey |
|------|------------------|--------|
| VOUCHER | entryId, entryDate, voucherNo, description, status, totalDebit, totalCredit, lines[{lineNo, subjectCode, subjectName, description, debit, credit, aux[]}]（aux 为 `dimension=value` 升序） | entry_id |
| AUDIT_EVENT | logId, operation, operator, entityType, entityId, detail, createTime | log_id |
| PERIOD | period, status, closedAt, voucherCount, totalDebit, totalCredit | 期间@状态（如 `202601@OPEN`） |

## 四、数据模型（file/phase27_chain_proof.sql）

| 表 | 关键字段 | 说明 |
|----|---------|------|
| `chain_block` | height(PK), block_hash, prev_hash, merkle_root, anchor_type, period, item_count, note, created_at | 哈希链区块；height 连续递增；anchor_type：VOUCHER / AUDIT_EVENT / PERIOD / MIXED |
| `chain_record` | record_id(PK), block_height, record_index, record_type, biz_key, payload_hash, leaf_hash, summary, created_at；UNIQUE(block_height, record_index)、UNIQUE(record_type, biz_key) | 存证记录（叶子）；(record_type,biz_key) 唯一防重复存证 |
| `chain_reconcile` | run_id(PK), run_time, chain_valid, block_count, record_count, anchored_vouchers, matched_vouchers, mismatched_vouchers, unanchored_vouchers, status, detail | 链上/链下对账记录（PASS/FAIL） |

## 五、接口（网关 `/chain/**` → entry）

| 方法 | 路径 | 说明 |
|------|------|------|
| POST | /chain/anchor | 出块锚定（可空请求体；`period`、`includeAudit`、`limit`）→ 新区块与块内记录 |
| GET | /chain/blocks?page=&size= | 区块列表（高度倒序分页） |
| GET | /chain/blocks/{height} | 区块详情 + 块内记录 |
| GET | /chain/records/{recordType}/{bizKey} | 存证记录 + Merkle 证明 + 当前账簿重算比对 |
| GET | /chain/verify | 全量校验（只读） |
| POST | /chain/reconcile | 链上/链下对账并落表 |
| GET | /chain/reconciles?limit= | 对账历史 |

## 六、校验与对账口径

- `verify` 检查：区块前驱哈希、区块哈希重算、Merkle 根（按块内记录叶子重算）、记录数一致性；已存证 VOUCHER / AUDIT_EVENT 逐条重算当前载荷哈希比对；当前期间状态（`period@当前状态`）是否已存证并比对；未存证统计（凭证/审计/期间）；
- `issues` 类型：`PREV_HASH`、`BLOCK_HASH`、`MERKLE_ROOT`、`ITEM_COUNT`、`VOUCHER_MISMATCH`、`VOUCHER_MISSING`、`AUDIT_MISMATCH`、`AUDIT_MISSING`、`PERIOD_MISMATCH`；
- `valid` = 哈希链完整 且 已存证数据无任何哈希不一致（**未存证项只提示，不算失效**）；
- `reconcile`：`status=PASS` 当且仅当 `valid=true`；`FAIL` 则说明链或数据被改动；`detail` 给出计数说明；
- `proof`：`proofValid` 用叶子+证明路径重算 Merkle 根；`currentMatches` 用当前账簿重算载荷哈希与存证比对；期间状态变化时 `PERIOD` 会显示不一致或待重新锚定。

## 七、边界与假设

- **只存证非草稿凭证**（`status != DRAFT`）：草稿可编辑，不进入哈希；已入账凭证常态 POSTED，冲销会新增一张反向凭证（原凭证不变），不会造成已存证数据变化；
- 期间快照以 `period@status` 为业务键：期间状态变更（如结账）后需再次锚定该期间以存证新状态；旧状态记录仍保留在链上；
- 区块与记录只增不改；表无更新/删除接口；
- 时间精度到秒并参与哈希，出块时间由服务生成（`now.withNano(0)`）；
- 出块写库在单事务内；记录唯一键防并发重复存证；
- FISCO 接入时：`chain_block.block_hash` 作为对外锚定值发布到链上合约（适配器），本地校验逻辑不变。

## 八、验收标准

- [x] 三张存证表建表（dev/uat 已执行，db-init/目录约定登记）；
- [x] 出块（凭证/审计/期间）、区块查询、记录证明、全量校验、对账与对账历史接口可用（Knife4j 中文说明）；
- [x] 哈希链连续（4 个区块 prevHash 串联）、Merkle 证明可验证、已存证 119 凭证 + 136 审计 + 4 期间全部匹配；
- [x] 篡改检测：改凭证行/改区块头 → 校验失败并定位；还原后校验恢复通过；
- [x] 对账 PASS 并落表；重复锚定被 1000 拒绝；非法参数 1000；
- [x] `smoke_accounting.py`（新增 chain verify & proof 只读检查）通过、`doc-lint` 0/0。

## 九、风险与后续

| 项 | 说明 |
|----|------|
| 本地哈希账本 ≠ 外部不可篡改 | 服务端/DB 管理员仍可整体重算伪造；接 FISCO 后由外部链锚定区块哈希、多节点共识增强不可篡改性 |
| FISCO 适配器未实现 | 接口与数据模型已按"区块哈希可外部锚定"设计，后续新增 Provider + 合约即可 |
| 定时出块/对账未接入 | 当前手动接口调用（可配每日批处理/定时任务）；未存证项在 verify 中提示 |
| 期间快照范围 | 仅期间状态 + 凭证数/借贷合计，不含科目余额表级明细（后续可扩展） |

## 十、变更记录

| 版本 | 日期 | 变更 |
|------|------|------|
| v1.0 | 2026-12-22 | 首版：过渡方案哈希账本 + Merkle 锚定（凭证/审计/期间），证明/校验/对账接口与口径 |