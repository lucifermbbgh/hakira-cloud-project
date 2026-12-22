# PHASE2-07 区块链存证 — 测试报告

> **版本：** v1.1 · 2026-12-22
> **阶段：** PHASE2-07
> **状态：** ✅ 开发/测试通过（v1.0 本地哈希账本 + Merkle 锚定；v1.1 凭证哈希不含 status 并重建基线；待验收）
> **设计：** [设计文档](../../design/phase2/PHASE2-07-BLOCKCHAIN-DESIGN.md) · [详细设计](../../detailed-design/phase2/PHASE2-07-BLOCKCHAIN-DETAILED-DESIGN.md)

---

## 一、结论

PHASE2-07 v1.0 已完成并验证：凭证 / 审计事件 / 期间快照经 Merkle 锚定写入本地哈希链（4 个区块、259 条记录），Merkle 证明与当前账簿重算一致，全量校验通过；篡改凭证分录或区块头可被校验发现并定位，还原后恢复通过；链上链下对账 PASS 并落表。

**v1.1 变更**：复核"哈希是否与账簿一致"时发现凭证载荷包含 `status`，而冲销会把原凭证置 REVERSED——属于合法流转但会被误报篡改；已把 `status` 移出 VOUCHER 哈希（其他覆盖字段不变、仍只存证非草稿凭证），并清空重建本地链基线（4 区块 / 259 记录 / 1 条对账 PASS，锚定时间 2026-12-22 15:34:32）。下表数字为该基线。

## 二、环境

| 项 | 值 |
|----|-----|
| 服务 | entry 9020、gateway 9000 重新构建并重启（2026-12-22 15:03）；其余服务在线 |
| 数据库 | dev/uat 执行 `file/phase27_chain_proof.sql`（chain_block / chain_record / chain_reconcile） |
| 路由 | 网关新增 `/chain/**` → `lb://hakira-ledger-entry`（JwtAuth），经 `http://localhost:9000/chain/**` 验证 |
| 账簿基线 | 119 张凭证（202601: 39 / 202602: 40 / 202603: 40，全部 POSTED）；audit_log 136 条；期间 202601/202602/202603/202612 均 OPEN |
| 文档 | Knife4j 新增「区块链存证」分组（7 个接口，DTO 带字段说明） |

## 三、验证记录

### 3.1 存证前基线（GET /chain/verify）

blockCount=0、recordCount=0、unanchoredVouchers=119、unanchoredAuditEvents=136、unanchoredPeriods=[202601@OPEN, 202602@OPEN, 202603@OPEN, 202612@OPEN]；valid=true（空链）。

### 3.2 出块锚定

| 高度 | 请求 | 类型 | 记录数 | 区块哈希 | 前块哈希 | Merkle 根 | 出块时间 |
|:---:|---|---|---:|---|---|---|---|
| 1 | period=202612, includeAudit=true | MIXED（AUDIT_EVENT 136 + PERIOD 1） | 137 | `a4bf36f8fe8f70fe311fc2f0588f31bcd21f02d6c9ba2888b53cc81d984aee20` | `0000…0000`（创世） | `8d8de9cbb204a71d32276a1ea531c37f6a30b5bad8906beb91edede297e00319` | 2026-12-22 15:34:32 |
| 2 | period=202601 | MIXED（VOUCHER 39 + PERIOD 1） | 40 | `e8e082c381d1d1fee27c2421f2cfbe67ab0e9dd75b0eb1619c1abb11d639f3fb` | `a4bf36f8…984aee20` | `bfe8e4628bfde05efe787576bf9563d19cd2474e5c7cff4a7e0efe012da8a917` | 2026-12-22 15:34:32 |
| 3 | period=202602 | MIXED（VOUCHER 40 + PERIOD 1） | 41 | `01e4dd808a2f65a60754c6eeecbcb5a18ad260491f7d6168701ab320eb1d69fc` | `e8e082c3…d639f3fb` | `f103e182538fdd2f37fb06170a65969356431882523f4f25904ad3cb86b730eb` | 2026-12-22 15:34:32 |
| 4 | period=202603 | MIXED（VOUCHER 40 + PERIOD 1） | 41 | `feaa2375397b6a93b0ac00b16d0acf15750c1cb92f128c2f9386ebeb6248dea6` | `01e4dd80…eb1d69fc` | `0274fb31a2bd9c24f9d343e119fd4241c39291625c845654a13e77879d71cf74` | 2026-12-22 15:34:32 |

> 说明：dev 现有 119 张凭证均落在 202601~202603（交易模拟器的合成回放日期），202612 无凭证，因此 block 1 只有审计事件与期间快照；每块的 `note` 记录类型计数（如 `VOUCHER=39, PERIOD=1`）。

重复锚定 `period=202601`：返回 1000「没有需要锚定的记录（凭证/审计/期间均已存证；可指定其他期间或 includeAudit=true）」。

### 3.3 区块查询与 Merkle 证明

- `GET /chain/blocks?page=1&size=10`：total=4，按高度倒序（4,3,2,1）；
- `GET /chain/blocks/2`：40 条记录（VOUCHER 39 + PERIOD 1），首条 `VOUCHER / 20260101000000000001`（index 0），末条 `PERIOD / 202601@OPEN`（index 39）；
- `GET /chain/records/VOUCHER/20260101000000000001`：blockHeight=2、recordIndex=0、proof 6 步、`proofValid=true`、`currentMatches=true`、message=「存证哈希与当前账簿一致」；
- `GET /chain/records/PERIOD/202601@OPEN`：blockHeight=2、recordIndex=39、proof 6 步、`proofValid=true`、`currentMatches=true`；
- `GET /chain/records/AUDIT_EVENT/1`：blockHeight=1、recordIndex=0、proof 8 步、`proofValid=true`、`currentMatches=true`。

### 3.4 全量校验（全部锚定后）

`GET /chain/verify`：valid=true、chainValid=true、blockCount=4、recordCount=259、voucherRecords=119、matchedVouchers=119、mismatchedVouchers=0、auditRecords=136、matchedAudit=136、mismatchedAudit=0、periodsAnchoredCurrent=4、matchedPeriods=4、mismatchedPeriods=0、unanchoredVouchers=0、unanchoredAuditEvents=0、issues=null。

### 3.5 篡改检测与合法状态流转（验证后已还原）

| 操作 | verify 结果 | proof 结果 | 还原后 |
|------|------------|-----------|--------|
| `journal_entry_line` 20260101000000000001 第 1 行 debit 200000.00 → 200001.00 | valid=false、chainValid=true、matchedVouchers=118、mismatchedVouchers=1；issue：`VOUCHER_MISMATCH`，bizKey=20260101000000000001 | proofValid=true、currentMatches=false、message=「当前账簿数据与存证哈希不一致（数据可能被修改）」 | 还原 200000.00 → verify 全绿 |
| `chain_block` height=4 的 note → `TAMPERED` | valid=false、chainValid=false；issue：`BLOCK_HASH`，blockHeight=4，message=「区块哈希重算不一致（区块头被修改）」 | — | 还原 `VOUCHER=40, PERIOD=1` → verify 全绿 |
| `journal_entry` 20260101000000000001 的 status POSTED → REVERSED（模拟冲销合法状态流转） | valid=true、matchedVouchers=119、mismatchedVouchers=0、issues=null（v1.1 status 不参与哈希，不再误报） | — | 还原 POSTED → verify 全绿 |

### 3.6 链上/链下对账

`POST /chain/reconcile` → runId=`CR-20261222153442340276`、runTime=2026-12-22 15:34:42、chainValid=true、blockCount=4、recordCount=259、anchoredVouchers=119、matchedVouchers=119、mismatchedVouchers=0、unanchoredVouchers=0、status=**PASS**；detail=「链完整性=OK；凭证存证 119 张，匹配 119，不一致 0，未存证 0；审计事件 136 条，匹配 136，不一致 0，未存证 0；期间当前状态已存证 4，匹配 4，不一致 0，未存证期间 0」。

`GET /chain/reconciles?limit=5`：1 条记录，status=PASS。

### 3.7 参数校验

| 请求 | 结果 |
|------|------|
| POST /chain/anchor `{"period":"202613"}` | 1000：会计期间不存在: 202613 |
| POST /chain/anchor `{"period":"2026"}` | 1000：period 格式须为 yyyyMM |
| GET /chain/records/XXX/1 | 1000：recordType 只支持 VOUCHER / AUDIT_EVENT / PERIOD |
| GET /chain/records/VOUCHER/NOPE | 1000：未找到存证记录: VOUCHER/NOPE |
| GET /chain/blocks/999 | 1000：区块不存在: 999 |

### 3.8 冒烟与文档

- `python3 scripts/smoke_accounting.py`：新增只读检查 `chain verify & proof`（verify + 最新区块详情 + 首条记录 proof）后 **SMOKE PASSED**；
- `bash scripts/doc-lint.sh`：0 error / 0 warning；
- entry `/v3/api-docs`：tags 含「区块链存证」，paths 含 7 个 `/chain/**` 接口。

## 四、说明与边界

- dev 保留 v1.1 重建后的存证基线：4 个区块 / 259 条记录 / 1 条对账 PASS（runId `CR-20261222153442340276`）；锚定时间 2026-12-22 15:34:32；
- v1.1 清空了 v1.0 的旧链（旧凭证哈希含 status）并按新口径重新锚定；篡改/状态流转测试的改动均已精确还原；
- 未存证项只提示（不计 FAIL）；`status`、`version`、`create_time/update_time`、`workflow_instance_id` 不参与凭证哈希，详见设计文档 §3.2；
- v1.0 为**本地哈希账本 + Merkle 锚定**（设计既定的过渡方案）；FISCO BCOS 合约与外部锚定适配器留待后续；
- 未做定时出块/对账调度（当前手动调用接口）；未对草稿凭证（DRAFT）存证；期间状态变化后需对期间重新锚定；
- 本地账本仍可能被具有数据库/服务端权限者整体重算伪造——外部链锚定后不可篡改保证由链共识提供。

## 五、变更记录

| 版本 | 日期 | 变更 |
|------|------|------|
| v1.0 | 2026-12-22 | 首版：出块 4 个/259 条记录、Merkle 证明、全量校验、篡改检测、对账 PASS、参数校验与冒烟 |
| v1.1 | 2026-12-22 | 凭证哈希剔除 status 并重建链基线（新区块哈希/对账 runId）；补充合法状态流转不误报验证；区块哈希与对账号更新 |