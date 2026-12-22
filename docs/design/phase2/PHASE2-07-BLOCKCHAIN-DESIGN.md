# PHASE2-07 区块链存证 — 设计文档

> **版本：** v1.1 · 2026-12-22
> **阶段：** PHASE2-07（区块链存证）
> **状态：** ✅ 开发/测试完成（v1.0 过渡方案：本地哈希账本 + Merkle 锚定；v1.1 概念说明补充 + 凭证哈希剔除 status；FISCO BCOS 接入留后续；待验收）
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
| VOUCHER | entryId, entryDate, voucherNo, description, totalDebit, totalCredit, lines[{lineNo, subjectCode, subjectName, description, debit, credit, aux[]}]（aux 为 `dimension=value` 升序；**不含 status**，status 属于合法状态流转，见 §3.1） | entry_id |
| AUDIT_EVENT | logId, operation, operator, entityType, entityId, detail, createTime | log_id |
| PERIOD | period, status, closedAt, voucherCount, totalDebit, totalCredit | 期间@状态（如 `202601@OPEN`） |

### 3.1 本地哈希账本是什么、怎么生效（概念说明，v1.1 补充）

- **它不是会计账簿本身**：账簿权威数据仍是 `journal_entry` / `journal_entry_line` / `journal_entry_line_aux`（以及 `audit_log`、`accounting_period`）。哈希账本是**旁路存证层**（`chain_block` / `chain_record` / `chain_reconcile` 三张表），**不生成凭证、不写分录、不改余额**，因此不参与记账。
- **形态**：一条只增不改的哈希链。每个区块（`chain_block`）记录高度、前驱区块哈希、本块记录叶子的 Merkle 根、区块哈希；每条存证记录（`chain_record`）对应一个业务对象（VOUCHER / AUDIT_EVENT / PERIOD），保存 `bizKey`、载荷哈希、叶子哈希、所属区块与块内序号。表关系：`chain_block` 1 ── N `chain_record`（通过 `block_height`）；`chain_reconcile` 是独立的对账流水表。
- **怎么生效**：先有账（凭证由 entry 记账或交易事件化生成），再拍照存档。调用 `POST /chain/anchor` 时，服务读取"当时"数据库里的凭证/审计/期间，计算规范化载荷哈希、叶子哈希与 Merkle 根，追加一个区块并把记录写入 `chain_record`（单事务）。**未调用 anchor 的新凭证不会被自动存证**，`verify` 会把它计入 `unanchoredVouchers`。
- **两个 POST 接口的区别**（都不产生会计凭证、不修改账簿）：
  - `POST /chain/anchor` = **出块盖章**：把尚未存证的凭证/审计/期间打包进新区块（哈希上链），写入 `chain_block`/`chain_record`；
  - `POST /chain/reconcile` = **全量体检并留痕**：执行全量校验，把 PASS/FAIL 结果写入 `chain_reconcile`，不改动链上记录。
- **不能做什么**：本地哈希链没有多节点共识/外部公证，拥有数据库或服务端权限的人理论上可以整体重算伪造；接外部联盟链锚定 `block_hash` 后，才获得由链共识背书的外部不可篡改性（本期不开发）。

### 3.2 链上只有哈希，如何核对 / 还原凭证原文（实际流程）

**先说结论**：链上（`chain_record`）**只存哈希，不存凭证原文**，所以**不能从链上"还原"出分录、金额、时间等原文**；原文始终保存在链下账务表。链上哈希的作用是核对"当前账簿原文是否与存证时完全一致"。这是设计上的取舍（"凭证头/摘要、分录哈希锚定；分录明细存链下"）。

**读取原文**：

- 单张凭证详情（含分录行与辅助核算）：`GET /entry/{entryId}`；
- 成批检索：`POST /entry/search`；或用既有报表/账簿查询；
- 直接查库：`journal_entry` / `journal_entry_line` / `journal_entry_line_aux`。

**核对一张凭证（示例：entryId = 20260101000000000001）**：

1. `GET /entry/20260101000000000001` → 拿到凭证日期、凭证号、摘要、借贷合计、科目、分录、辅助核算；
2. `GET /chain/records/VOUCHER/20260101000000000001` → 拿到存证记录：`payloadHash`、`leafHash`、所属区块、`merkleRoot`、Merkle 证明 `proof[]`、`proofValid`、`currentMatches`、`message`；
3. 判读：`proofValid=true` 表示"这条记录确实属于该区块，且区块 Merkle 根未被改"；`currentMatches=true` 表示"用当前账簿原文重算的载荷哈希 == 存证哈希"，即当前原文与存证时一致；`false` 则表示被改动或缺失（`issues` 会给出 `VOUCHER_MISMATCH` / `VOUCHER_MISSING` 及定位）；
4. 批量体检：`GET /chain/verify`（只读）逐条重算全部已存证凭证/审计/期间并检查 4 个区块的哈希链；`POST /chain/reconcile` 与 verify 同口径，并把结果（PASS/FAIL + 计数）落 `chain_reconcile` 供追溯；
5. 对外出示证明：`proof[]` + `leafHash` + `merkleRoot` + 区块头（`GET /chain/blocks/{height}`）+ 前驱链 + 哈希公式（§三、详细设计 §三）可被第三方独立重算验证。

**"一致"的范围（与本地账簿逐字段的关系）**：

- 纳入 VOUCHER 哈希：`entryId`、`entryDate`、`voucherNo`、`description`、`totalDebit`、`totalCredit`、全部分录（`lineNo`、`subjectCode`、`subjectName`、`description`、`debitAmount`、`creditAmount`）及辅助核算（`dimension=value`）；
- **不纳入**：`status`（POSTED→REVERSED/VOID 等是合法业务状态流转，v1.1 起剔除，避免冲销被误报为篡改）、`version`、`create_time`、`update_time`、`workflow_instance_id`；AUDIT_EVENT 纳入 `logId/operation/operator/entityType/entityId/detail/createTime`；PERIOD 纳入 `period/status/closedAt/voucherCount/totalDebit/totalCredit`；
- 因此"一致"= 业务内容（金额、分录、科目、日期、辅助核算等）一致且未被修改，不是"数据库每一列都参与哈希"。

### 3.3 全量存证校验 与 存证记录与 Merkle 证明 是什么（v1.1 补充）

| 接口 | 通俗叫法 | 做什么 | 回答的问题 | 读写 |
|------|---------|--------|-----------|------|
| `GET /chain/verify` | **全库体检** | ① 校验 4 类链完整性：前驱哈希、区块哈希重算、Merkle 根重算、记录数；② 逐条重算已存证凭证与审计事件的当前哈希并与存证比对；③ 检查当前期间状态是否已存证、是否匹配；④ 统计未存证凭证/审计/期间；⑤ 返回 `valid`、`chainValid`、匹配/不一致计数、`issues` 明细 | "整本账簿 + 整条链有没有任何一处被改过？" | 只读 |
| `GET /chain/records/{recordType}/{bizKey}` | **单张凭证的防伪证明** | 返回该业务对象的存证记录、所在区块与 Merkle 根、**Merkle 证明路径**（一组兄弟节点哈希，从叶子逐级拼回根）；`proofValid` 重算校验"叶子在区块里"；`currentMatches` 重算当前账簿哈希校验"内容未变" | "这**一张**凭证当时存证了吗？内容还是原来的吗？能不能给出可独立验证的证明？" | 只读 |
| `POST /chain/reconcile` | **批量对账并留档** | 执行与 verify 相同的校验，把结论（PASS/FAIL、区块数、记录数、存证/匹配/不一致/未存证数）写入 `chain_reconcile` | "今天对过账了吗？结论是什么？" | 写对账流水 |

类比：凭证原文＝文件，`payloadHash`＝文件指纹，`chain_record`＝登记簿里的指纹条目，区块＝把整批指纹汇总成 Merkle 根的"公证批次"，Merkle 证明＝证明"这枚指纹确实属于该批次且批次汇总未被改"；`verify`＝把所有文件重新按一遍指纹并核对整条登记链。

代码位置与文档：设计（本节、§六）、详细设计 §三（哈希/Merkle 算法、出块/证明/校验步骤）、测试报告 §三（实际用例结果）。

## 四、数据模型（表结构与关系）

| 表 | 关键字段 | 说明 |
|----|---------|------|
| `chain_block` | height(PK), block_hash, prev_hash, merkle_root, anchor_type, period, item_count, note, created_at | 哈希链区块；height 连续递增；anchor_type：VOUCHER / AUDIT_EVENT / PERIOD / MIXED |
| `chain_record` | record_id(PK), block_height, record_index, record_type, biz_key, payload_hash, leaf_hash, summary, created_at；UNIQUE(block_height, record_index)、UNIQUE(record_type, biz_key) | 存证记录（叶子）；(record_type,biz_key) 唯一防重复存证 |
| `chain_reconcile` | run_id(PK), run_time, chain_valid, block_count, record_count, anchored_vouchers, matched_vouchers, mismatched_vouchers, unanchored_vouchers, status, detail | 链上/链下对账记录（PASS/FAIL） |

> **"数据模型"说明（v1.1）**：文档中的"数据模型"指**关系型逻辑数据模型**（表、字段、主键/唯一键、表间关系），它落到实现就是 `file/phase27_chain_proof.sql` 的表结构——所以这里看到 SQL 是正常的，不是另有网络层模型。关系：`chain_block` 1 ── N `chain_record`（`block_height`）；`chain_reconcile` 独立。若后续接 FISCO BCOS，链上合约只存 `block_hash` 等锚定值，本地这三张表不变。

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

- **只存证非草稿凭证**（`status != DRAFT`）：草稿可编辑，不进入哈希；冲销会新增一张反向凭证并把原凭证状态置为 REVERSED（合法状态流转）——**v1.1 起凭证哈希不包含 status**，因此不会被误报为篡改；
- 期间快照以 `period@status` 为业务键：期间状态变更（如结账）后需再次锚定该期间以存证新状态；旧状态记录仍保留在链上；**PHASE2-10 起：状态不变但期间内新增凭证导致载荷变化时，再次 `anchor {period}` 会追加 `period@status#2`、`#3`… 新快照，verify 按最新快照（block_height 最大）比对**；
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

## 十、国内联盟链选型论证（待定，本期不开发）

> 背景：本期只做本地哈希账本；"上什么链"尚未决策，先做论证备用。范围限定国内联盟链/联盟链基础设施，不考虑海外公链与国内公链币类项目（ARCHITECTURE：不做公链、发币）。

**需求画像（决定选型权重）**：只把 `chain_block.block_hash`（少量、周期性）锚定上链；不需要把分录全量上链；需要国密/合规、可私有化部署、Java 接入、运维可控；若未来扩展到跨机构（会计师事务所/监管/审计）对账，则需要多方共识与权限管理。

| 平台（主体） | 性质/许可 | 合约与开发 | 主要作用/强项 | 对本项目的适配与注意事项 |
|------------|----------|--------------|----------------|---------------------------|
| **FISCO BCOS**（微众银行/金链盟生态） | 开源联盟链（Apache 2.0）；可私有化 | Solidity 合约、Java SDK（3.x 微服务架构）；WeBASE 运维组件 | 国内金融/政务/审计落地多，联盟链生态活跃，国密支持，文档与社区成熟 | 与 ARCHITECTURE 既定方向（Solidity + Java SDK）一致，最省集成成本；需自建联盟节点（可先 2~4 节点）与运维 |
| **长安链 ChainMaker**（北京微芯研究院/国家区块链创新中心） | 开源 + 商业支持 | 多语言合约（Go/Rust/C++/Solidity 等），并行共识高吞吐；信创适配 | 政企/信创/国家创新中心生态；适合有信创合规要求或需要高吞吐 | 若项目进入政务/国企信创清单，优先对标；Java/Go SDK 都有；需要评估团队熟悉度 |
| **蚂蚁链 AntChain**（蚂蚁集团） | 商业联盟链 / BaaS | 企业级合约平台与工具链；强生态 | 跨机构可信协作、供应链金融、司法/溯源；商业 SLA 与托管 | 商业采购与厂商绑定；适合未来有对外协作/司法需求时评估，不建议仅做内部审计锚定时引入 |
| **腾讯云 TBaaS / 至信链**（腾讯） | 商业云 BaaS + 司法存证联盟链 | 多底层可选（含国产链）、司法存证接口 | 云上托管运维、司法出证场景（至信链）；接入快捷 | 若未来需要"司法级"存证/出证，可考虑至信链；内部台账自证用托管成本偏高 |
| **趣链 Hyperchain**（趣链科技） | 商业金融级联盟链 | 金融级共识、BaaS 平台、企业支持 | 银行/金融行业客户多，强金融合规场景 | 商业模式为主，开源程度与二次开发成本需评估；金融客户生态是主要优势 |
| **百度超级链 XuperChain**（百度） | 开源联盟链 | 模块化可定制，支持多种共识/合约 | 版权、司法存证、数据流通落地 | 生态与社区活跃度相对前两者弱；若无需其特性，优先级较低 |
| **"星火·链网"**（信通院牵头，国家级基础设施） | 国家区块链基础设施 | 标识注册/解析、链间互联；非底层链单一产品 | 国家级可信数据/标识基础设施，适合跨平台互认 | 更适合作为公共底座/标识体系参与，不是内部存证首选；若未来对接国家标识可再评估 |
| **BSN 区块链服务网络** | 国家/地方共建的服务网络 | 提供多种联盟链/开放链部署环境 | 降低建链/部署门槛的"网络+服务" | 是部署渠道而非链技术本身；可与上面的链组合 |

**推荐**：

1. 暂不选定、不开发（与当前结论一致）；本地哈希账本已把"锚定接口"收敛为 `chain_block.block_hash`，选谁都能接；
2. 若后续启动：先在 **FISCO BCOS** 与 **长安链** 做 2 节点/4 节点 POC（部署、国密、Java SDK、合约发布 block hash、外部校验），按 PoC 复杂度与组织合规要求二选一；
3. 只有在需要司法出证、跨机构协作、托管运维时再评估蚂蚁链/腾讯至信链/趣链等商业 BaaS；
4. 不纳入：以太坊等海外公链、国内公链币类；Hyperledger Fabric 虽在国内有部署但为海外基金会项目，本期按要求不展开。

**参考（外部资料，仅作事实依据）**：FISCO BCOS 官网/版本说明（fisco.com.cn）、长安链文档（docs.chainmaker.org.cn）、各厂商公开产品页；以上为 2026-12 的公开信息，采购前需以最新合规/报价为准。

## 十一、变更记录

| 版本 | 日期 | 变更 |
|------|------|------|
| v1.0 | 2026-12-22 | 首版：过渡方案哈希账本 + Merkle 锚定（凭证/审计/期间），证明/校验/对账接口与口径 |
| v1.1 | 2026-12-22 | 补充概念说明（本地哈希账本形态/生效方式、原文核对流程、Merkle 证明与全量校验含义、数据模型说明）；凭证哈希剔除 status（冲销/作废等合法状态流转不误报）；新增国内联盟链选型论证（待定，不开发） |
| v1.2 | 2026-12-22 | PHASE2-10 补充：期间快照可追加 `period@status#N`（载荷变化时），verify 以最新快照为准 |