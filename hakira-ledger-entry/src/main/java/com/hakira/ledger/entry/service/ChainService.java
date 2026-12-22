package com.hakira.ledger.entry.service;

import com.hakira.common.exception.BizErrorCode;
import com.hakira.common.exception.BizException;
import com.hakira.common.pojo.common.PageResult;
import com.hakira.common.util.IdGeneratorUtil;
import com.hakira.ledger.entry.chain.ChainHasher;
import com.hakira.ledger.entry.chain.MerkleTree;
import com.hakira.ledger.entry.dto.chain.ChainAnchorRequest;
import com.hakira.ledger.entry.dto.chain.ChainAnchorResponse;
import com.hakira.ledger.entry.dto.chain.ChainBlockDetail;
import com.hakira.ledger.entry.dto.chain.ChainBlockView;
import com.hakira.ledger.entry.dto.chain.ChainIssue;
import com.hakira.ledger.entry.dto.chain.ChainReconcileView;
import com.hakira.ledger.entry.dto.chain.ChainRecordProof;
import com.hakira.ledger.entry.dto.chain.ChainRecordView;
import com.hakira.ledger.entry.dto.chain.ChainVerifyResult;
import com.hakira.ledger.entry.dto.chain.MerkleStep;
import com.hakira.ledger.entry.mapper.ChainMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * PHASE2-07 区块链存证（过渡方案：本地哈希账本 + Merkle 锚定）。
 * <p>
 * 出块：把未存证的凭证（可选审计事件、期间快照）打包成 Merkle 树，生成记录叶子并追加到哈希链；
 * 证明：按记录查询 Merkle 证明并重算当前账簿哈希；校验：全链完整性 + 已存证数据哈希比对；
 * 对账：链上/链下比对结果落 chain_reconcile。后续接 FISCO BCOS 时区块哈希由外部锚定。
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class ChainService {

    public static final String TYPE_VOUCHER = "VOUCHER";
    public static final String TYPE_AUDIT = "AUDIT_EVENT";
    public static final String TYPE_PERIOD = "PERIOD";
    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final int MAX_LIMIT = 2000;

    private final ChainMapper chainMapper;

    private record Draft(String recordType, String bizKey, String payloadHash, String summary) {
    }

    /** 出块锚定：未存证凭证 + 可选审计事件 +（指定期间时）期间当前状态快照，生成一个新区块。 */
    @Transactional(rollbackFor = Exception.class)
    public ChainAnchorResponse anchor(ChainAnchorRequest req) {
        String period = req == null || req.getPeriod() == null || req.getPeriod().isBlank()
                ? null : req.getPeriod().trim();
        if (period != null) {
            if (!period.matches("\\d{6}")) {
                throw new BizException(BizErrorCode.BIZ_ERROR, "period 格式须为 yyyyMM");
            }
            if (chainMapper.periodRow(period) == null) {
                throw new BizException(BizErrorCode.BIZ_ERROR, "会计期间不存在: " + period);
            }
        }
        int limit = req == null || req.getLimit() == null ? 500 : Math.min(Math.max(req.getLimit(), 1), MAX_LIMIT);
        boolean includeAudit = req != null && Boolean.TRUE.equals(req.getIncludeAudit());
        LocalDateTime now = LocalDateTime.now().withNano(0);
        String nowStr = now.format(TS);

        List<Draft> drafts = new ArrayList<>();
        for (Map<String, Object> e : chainMapper.unanchoredVouchers(period, limit)) {
            String entryId = str(e.get("entryId"));
            String payload = ChainHasher.voucherPayloadHash(e, chainMapper.voucherLines(entryId),
                    chainMapper.voucherAux(entryId));
            drafts.add(new Draft(TYPE_VOUCHER, entryId, payload,
                    "凭证 " + safe(e.get("voucherNo")) + "（" + safe(e.get("entryDate")) + "）" + cut(str(e.get("description")), 80)));
        }
        if (includeAudit) {
            for (Map<String, Object> log : chainMapper.unanchoredAuditLogs(limit)) {
                String logId = str(log.get("logId"));
                drafts.add(new Draft(TYPE_AUDIT, logId, ChainHasher.auditPayloadHash(log),
                        "审计 " + safe(log.get("operation")) + " #" + logId));
            }
        }
        if (period != null) {
            Map<String, Object> p = chainMapper.periodRow(period);
            String bizKey = period + "@" + str(p.get("status"));
            Map<String, Object> sum = chainMapper.periodSummary(period);
            String payload = ChainHasher.periodPayloadHash(p, sum);
            ChainRecordView latest = chainMapper.latestPeriodRecord(bizKey);
            if (latest == null) {
                drafts.add(new Draft(TYPE_PERIOD, bizKey, payload,
                        "期间 " + period + " 状态 " + str(p.get("status")) + "，凭证 " + safe(sum.get("cnt")) + " 张"));
            } else if (!payload.equals(latest.getPayloadHash())) {
                // 期间内新增凭证/状态变化后，按快照序号追加新快照：202612@OPEN#2、#3...
                int seq = chainMapper.periodSnapshotCount(bizKey) + 1;
                drafts.add(new Draft(TYPE_PERIOD, bizKey + "#" + seq, payload,
                        "期间 " + period + " 状态 " + str(p.get("status")) + " 快照#" + seq
                                + "，凭证 " + safe(sum.get("cnt")) + " 张"));
            }
        }
        if (drafts.isEmpty()) {
            throw new BizException(BizErrorCode.BIZ_ERROR,
                    "没有需要锚定的记录（凭证/审计/期间均已存证；可指定其他期间或 includeAudit=true）");
        }
        long height = chainMapper.maxHeight() + 1;
        String lastHash = chainMapper.lastBlockHash();
        String prevHash = height <= 1 || lastHash == null ? ChainHasher.GENESIS_PREV : lastHash;
        List<String> leaves = new ArrayList<>();
        Map<String, Integer> typeCounts = new LinkedHashMap<>();
        for (Draft d : drafts) {
            leaves.add(ChainHasher.leafHash(d.recordType, d.bizKey, d.payloadHash));
            typeCounts.merge(d.recordType, 1, Integer::sum);
        }
        String merkleRoot = MerkleTree.root(leaves);
        String anchorType = typeCounts.size() == 1 ? typeCounts.keySet().iterator().next() : "MIXED";
        StringBuilder noteSb = new StringBuilder();
        for (Map.Entry<String, Integer> entry : typeCounts.entrySet()) {
            if (noteSb.length() > 0) {
                noteSb.append(", ");
            }
            noteSb.append(entry.getKey()).append("=").append(entry.getValue());
        }
        String note = noteSb.length() > 255 ? noteSb.substring(0, 255) : noteSb.toString();
        String blockHash = ChainHasher.blockHash(height, prevHash, merkleRoot, nowStr, anchorType, period,
                drafts.size(), note);
        chainMapper.insertBlock(height, blockHash, prevHash, merkleRoot, anchorType, period, drafts.size(), note, now);
        for (int i = 0; i < drafts.size(); i++) {
            Draft d = drafts.get(i);
            chainMapper.insertRecord(height, i, d.recordType, d.bizKey, d.payloadHash, leaves.get(i),
                    cut(d.summary, 255), now);
        }
        log.info("存证出块: height={}, blockHash={}, records={} ({})", height, blockHash, drafts.size(), note);

        ChainAnchorResponse resp = new ChainAnchorResponse();
        resp.setHeight(height);
        resp.setBlockHash(blockHash);
        resp.setPrevHash(prevHash);
        resp.setMerkleRoot(merkleRoot);
        resp.setAnchorType(anchorType);
        resp.setPeriod(period);
        resp.setItemCount(drafts.size());
        resp.setNote(note);
        resp.setCreatedAt(nowStr);
        resp.setVoucherCount(typeCounts.getOrDefault(TYPE_VOUCHER, 0));
        resp.setAuditCount(typeCounts.getOrDefault(TYPE_AUDIT, 0));
        resp.setPeriodCount(typeCounts.getOrDefault(TYPE_PERIOD, 0));
        resp.setRecords(chainMapper.recordsByBlock(height));
        return resp;
    }

    public PageResult<ChainBlockView> blocks(int page, int size) {
        int p = Math.max(page, 1);
        int s = Math.min(Math.max(size, 1), 200);
        long total = chainMapper.countBlocks();
        List<ChainBlockView> list = chainMapper.listBlocks((p - 1) * s, s);
        return PageResult.of(list, total, p, s);
    }

    public ChainBlockDetail blockDetail(long height) {
        ChainBlockView block = chainMapper.blockByHeight(height);
        if (block == null) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "区块不存在: " + height);
        }
        ChainBlockDetail d = new ChainBlockDetail();
        d.setBlock(block);
        d.setRecords(chainMapper.recordsByBlock(height));
        return d;
    }

    /** 单条存证记录的 Merkle 证明 + 当前账簿重算比对。 */
    public ChainRecordProof proof(String recordType, String bizKey) {
        String type = recordType == null ? "" : recordType.trim().toUpperCase();
        if (!TYPE_VOUCHER.equals(type) && !TYPE_AUDIT.equals(type) && !TYPE_PERIOD.equals(type)) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "recordType 只支持 VOUCHER / AUDIT_EVENT / PERIOD");
        }
        if (bizKey == null || bizKey.isBlank()) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "bizKey 不能为空");
        }
        String key = bizKey.trim();
        ChainRecordView rec = chainMapper.recordByBiz(type, key);
        if (rec == null) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "未找到存证记录: " + type + "/" + key);
        }
        ChainBlockView block = chainMapper.blockByHeight(rec.getBlockHeight() == null ? 0 : rec.getBlockHeight());
        if (block == null) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "存证区块不存在: " + rec.getBlockHeight());
        }
        List<ChainRecordView> rows = chainMapper.recordsByBlock(block.getHeight());
        List<String> leaves = new ArrayList<>();
        for (ChainRecordView r : rows) {
            leaves.add(r.getLeafHash());
        }
        int index = rec.getRecordIndex() == null ? 0 : rec.getRecordIndex();
        List<MerkleStep> steps = MerkleTree.proof(leaves, index);
        boolean proofValid = MerkleTree.verify(rec.getLeafHash(), steps, block.getMerkleRoot());
        String current = currentPayloadHash(type, key);
        boolean matches = current != null && current.equals(rec.getPayloadHash());

        ChainRecordProof p = new ChainRecordProof();
        p.setRecordType(type);
        p.setBizKey(key);
        p.setBlockHeight(block.getHeight());
        p.setBlockHash(block.getBlockHash());
        p.setMerkleRoot(block.getMerkleRoot());
        p.setRecordIndex(index);
        p.setPayloadHash(rec.getPayloadHash());
        p.setLeafHash(rec.getLeafHash());
        p.setAnchoredAt(rec.getCreatedAt());
        p.setProof(steps);
        p.setProofValid(proofValid);
        p.setCurrentPayloadHash(current);
        p.setCurrentMatches(matches);
        if (matches) {
            p.setMessage("存证哈希与当前账簿一致");
        } else if (current == null) {
            p.setMessage("当前账簿中未找到对应记录（可能已删除）");
        } else if (TYPE_PERIOD.equals(type)) {
            p.setMessage("期间状态或汇总数据与存证时不一致（如期间状态变更，请重新锚定该期间）");
        } else {
            p.setMessage("当前账簿数据与存证哈希不一致（数据可能被修改）");
        }
        return p;
    }

    /** 全量校验：哈希链完整性 + 已存证凭证/审计事件/期间（当前状态）哈希比对 + 未存证统计。 */
    public ChainVerifyResult verify() {
        List<ChainBlockView> blocks = chainMapper.allBlocks();
        List<ChainIssue> issues = new ArrayList<>();
        String expectedPrev = ChainHasher.GENESIS_PREV;
        long recordCount = 0;
        for (ChainBlockView b : blocks) {
            if (!expectedPrev.equals(b.getPrevHash())) {
                issues.add(issue("PREV_HASH", b.getHeight(), null, null, "前块哈希不一致（链被改写）",
                        b.getPrevHash(), expectedPrev));
            }
            int count = b.getItemCount() == null ? 0 : b.getItemCount();
            String recomputed = ChainHasher.blockHash(b.getHeight(), b.getPrevHash(), b.getMerkleRoot(),
                    b.getCreatedAt(), b.getAnchorType(), b.getPeriod(), count, b.getNote());
            if (!recomputed.equals(b.getBlockHash())) {
                issues.add(issue("BLOCK_HASH", b.getHeight(), null, null, "区块哈希重算不一致（区块头被修改）",
                        b.getBlockHash(), recomputed));
            }
            List<ChainRecordView> rows = chainMapper.recordsByBlock(b.getHeight());
            recordCount += rows.size();
            List<String> leaves = new ArrayList<>();
            for (ChainRecordView r : rows) {
                leaves.add(r.getLeafHash());
            }
            String root = leaves.isEmpty() ? "" : MerkleTree.root(leaves);
            if (!root.equals(b.getMerkleRoot())) {
                issues.add(issue("MERKLE_ROOT", b.getHeight(), null, null, "Merkle 根与块内记录叶子不一致",
                        b.getMerkleRoot(), root));
            }
            if (count != rows.size()) {
                issues.add(issue("ITEM_COUNT", b.getHeight(), null, null, "块内记录数与区块声明不一致",
                        String.valueOf(count), String.valueOf(rows.size())));
            }
            expectedPrev = b.getBlockHash();
        }
        boolean chainValid = issues.isEmpty();

        List<ChainRecordView> voucherRecs = chainMapper.voucherRecords();
        int matchedVouchers = 0;
        int mismatchedVouchers = 0;
        for (ChainRecordView rec : voucherRecs) {
            String current = currentPayloadHash(TYPE_VOUCHER, rec.getBizKey());
            if (current != null && current.equals(rec.getPayloadHash())) {
                matchedVouchers++;
            } else {
                mismatchedVouchers++;
                issues.add(issue(current == null ? "VOUCHER_MISSING" : "VOUCHER_MISMATCH", rec.getBlockHeight(),
                        TYPE_VOUCHER, rec.getBizKey(),
                        current == null ? "已存证凭证在当前账簿中不存在" : "凭证数据与存证哈希不一致（可能被修改）",
                        rec.getPayloadHash(), current));
            }
        }
        List<ChainRecordView> auditRecs = chainMapper.auditRecords();
        int matchedAudit = 0;
        int mismatchedAudit = 0;
        for (ChainRecordView rec : auditRecs) {
            String current = currentPayloadHash(TYPE_AUDIT, rec.getBizKey());
            if (current != null && current.equals(rec.getPayloadHash())) {
                matchedAudit++;
            } else {
                mismatchedAudit++;
                issues.add(issue(current == null ? "AUDIT_MISSING" : "AUDIT_MISMATCH", rec.getBlockHeight(),
                        TYPE_AUDIT, rec.getBizKey(),
                        current == null ? "已存证审计事件不存在" : "审计事件与存证哈希不一致（可能被修改）",
                        rec.getPayloadHash(), current));
            }
        }
        List<ChainRecordView> periodRecs = chainMapper.periodRecords();
        int periodsAnchoredCurrent = 0;
        int matchedPeriods = 0;
        int mismatchedPeriods = 0;
        List<String> unanchoredPeriods = new ArrayList<>();
        for (Map<String, Object> p : chainMapper.allPeriods()) {
            String bizKey = str(p.get("period")) + "@" + str(p.get("status"));
            ChainRecordView rec = chainMapper.latestPeriodRecord(bizKey);
            if (rec == null) {
                unanchoredPeriods.add(bizKey);
                continue;
            }
            periodsAnchoredCurrent++;
            String current = currentPayloadHash(TYPE_PERIOD, bizKey);
            if (current != null && current.equals(rec.getPayloadHash())) {
                matchedPeriods++;
            } else {
                mismatchedPeriods++;
                issues.add(issue("PERIOD_MISMATCH", rec.getBlockHeight(), TYPE_PERIOD, bizKey,
                        "期间快照与存证哈希不一致（期间状态或汇总数据已变化）",
                        rec.getPayloadHash(), current));
            }
        }

        ChainVerifyResult r = new ChainVerifyResult();
        r.setValid(chainValid && mismatchedVouchers == 0 && mismatchedAudit == 0 && mismatchedPeriods == 0);
        r.setChainValid(chainValid);
        r.setBlockCount(blocks.size());
        r.setRecordCount((int) recordCount);
        r.setVoucherRecords(voucherRecs.size());
        r.setMatchedVouchers(matchedVouchers);
        r.setMismatchedVouchers(mismatchedVouchers);
        r.setAuditRecords(auditRecs.size());
        r.setMatchedAudit(matchedAudit);
        r.setMismatchedAudit(mismatchedAudit);
        r.setPeriodRecords(periodRecs.size());
        r.setPeriodsAnchoredCurrent(periodsAnchoredCurrent);
        r.setMatchedPeriods(matchedPeriods);
        r.setMismatchedPeriods(mismatchedPeriods);
        r.setUnanchoredPeriods(unanchoredPeriods.isEmpty() ? null : unanchoredPeriods);
        r.setUnanchoredVouchers(chainMapper.countUnanchoredVouchers());
        r.setUnanchoredAuditEvents(chainMapper.countUnanchoredAudit());
        r.setIssues(issues.isEmpty() ? null : issues);
        r.setCheckedAt(LocalDateTime.now().format(TS));
        return r;
    }

    /** 链上/链下对账：执行全量校验并把结果落 chain_reconcile。 */
    @Transactional(rollbackFor = Exception.class)
    public ChainReconcileView reconcile() {
        ChainVerifyResult v = verify();
        LocalDateTime now = LocalDateTime.now().withNano(0);
        boolean pass = Boolean.TRUE.equals(v.getValid());
        int unanchoredPeriods = v.getUnanchoredPeriods() == null ? 0 : v.getUnanchoredPeriods().size();
        String detail = "链完整性=" + (Boolean.TRUE.equals(v.getChainValid()) ? "OK" : "FAIL")
                + "；凭证存证 " + v.getVoucherRecords() + " 张，匹配 " + v.getMatchedVouchers()
                + "，不一致 " + v.getMismatchedVouchers() + "，未存证 " + v.getUnanchoredVouchers()
                + "；审计事件 " + v.getAuditRecords() + " 条，匹配 " + v.getMatchedAudit()
                + "，不一致 " + v.getMismatchedAudit() + "，未存证 " + v.getUnanchoredAuditEvents()
                + "；期间当前状态已存证 " + v.getPeriodsAnchoredCurrent() + "，匹配 " + v.getMatchedPeriods()
                + "，不一致 " + v.getMismatchedPeriods() + "，未存证期间 " + unanchoredPeriods;
        if (detail.length() > 1000) {
            detail = detail.substring(0, 1000);
        }
        String runId = "CR-" + IdGeneratorUtil.getId();
        chainMapper.insertReconcile(runId, now, Boolean.TRUE.equals(v.getChainValid()), v.getBlockCount(),
                v.getRecordCount(), v.getVoucherRecords(), v.getMatchedVouchers(), v.getMismatchedVouchers(),
                Math.toIntExact(v.getUnanchoredVouchers()), pass ? "PASS" : "FAIL", detail);
        log.info("链上链下对账: runId={}, status={}, detail={}", runId, pass ? "PASS" : "FAIL", detail);
        ChainReconcileView out = new ChainReconcileView();
        out.setRunId(runId);
        out.setRunTime(now.format(TS));
        out.setChainValid(v.getChainValid());
        out.setBlockCount(v.getBlockCount());
        out.setRecordCount(v.getRecordCount());
        out.setAnchoredVouchers(v.getVoucherRecords());
        out.setMatchedVouchers(v.getMatchedVouchers());
        out.setMismatchedVouchers(v.getMismatchedVouchers());
        out.setUnanchoredVouchers(Math.toIntExact(v.getUnanchoredVouchers()));
        out.setStatus(pass ? "PASS" : "FAIL");
        out.setDetail(detail);
        return out;
    }

    public List<ChainReconcileView> reconciles(int limit) {
        return chainMapper.listReconciles(Math.min(Math.max(limit, 1), 200));
    }

    // ==================== 内部方法 ====================

    private String currentPayloadHash(String type, String bizKey) {
        if (TYPE_VOUCHER.equals(type)) {
            Map<String, Object> header = chainMapper.entryHeader(bizKey);
            if (header == null) {
                return null;
            }
            return ChainHasher.voucherPayloadHash(header, chainMapper.voucherLines(bizKey),
                    chainMapper.voucherAux(bizKey));
        }
        if (TYPE_AUDIT.equals(type)) {
            long logId;
            try {
                logId = Long.parseLong(bizKey);
            } catch (Exception e) {
                return null;
            }
            Map<String, Object> row = chainMapper.auditLogById(logId);
            return row == null ? null : ChainHasher.auditPayloadHash(row);
        }
        if (TYPE_PERIOD.equals(type)) {
            int idx = bizKey.indexOf('@');
            if (idx <= 0) {
                return null;
            }
            String period = bizKey.substring(0, idx);
            Map<String, Object> p = chainMapper.periodRow(period);
            if (p == null) {
                return null;
            }
            return ChainHasher.periodPayloadHash(p, chainMapper.periodSummary(period));
        }
        return null;
    }

    private ChainIssue issue(String type, Long blockHeight, String recordType, String bizKey,
                             String message, String anchoredHash, String currentHash) {
        ChainIssue i = new ChainIssue();
        i.setType(type);
        i.setBlockHeight(blockHeight);
        i.setRecordType(recordType);
        i.setBizKey(bizKey);
        i.setMessage(message);
        i.setAnchoredHash(anchoredHash);
        i.setCurrentHash(currentHash);
        return i;
    }

    private static String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    private static String safe(Object o) {
        return o == null ? "" : String.valueOf(o);
    }

    private static String cut(String s, int max) {
        if (s == null) {
            return null;
        }
        return s.length() <= max ? s : s.substring(0, max);
    }
}
