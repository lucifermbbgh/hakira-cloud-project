package com.hakira.ledger.api.entry;

import com.hakira.ledger.api.dto.entry.JournalEntryRequest;
import com.hakira.ledger.api.dto.entry.JournalEntryResponse;
import com.hakira.ledger.api.dto.entry.EntrySearchRequest;

import java.util.List;

/**
 * 会计分录服务接口 — 复式记账核心
 */
public interface IEntryService {
    /** 录入一笔记账凭证（借贷分录） */
    JournalEntryResponse postEntry(JournalEntryRequest request);

    /** 查询分录详情 */
    JournalEntryResponse getEntry(String entryId);

    /** 按条件查询分录列表 */
    com.hakira.common.pojo.common.PageResult<JournalEntryResponse> searchEntries(EntrySearchRequest request);

    /** 冲销凭证（生成反向分录，原凭证置 REVERSED） */
    JournalEntryResponse reverseEntry(String entryId, String reason);

    /** 作废凭证（POSTED/DRAFT → VOID） */
    JournalEntryResponse voidEntry(String entryId, String reason);

    /** 提交审核（DRAFT → PENDING） */
    JournalEntryResponse submitForApproval(String entryId);

    /** 审核通过（PENDING → POSTED） */
    JournalEntryResponse approveEntry(String entryId);

    /** 审核驳回（PENDING → DRAFT） */
    JournalEntryResponse rejectEntry(String entryId);

    /** Flowable 审批回调：通过 → POSTED，驳回 → DRAFT（幂等） */
    JournalEntryResponse handleApprovalCallback(String entryId, boolean approved, String processInstanceId);
}
