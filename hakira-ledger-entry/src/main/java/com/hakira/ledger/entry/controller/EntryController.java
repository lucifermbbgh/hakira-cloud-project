package com.hakira.ledger.entry.controller;

import com.hakira.common.pojo.common.Result;
import com.hakira.ledger.api.dto.entry.JournalEntryRequest;
import com.hakira.ledger.api.dto.entry.JournalEntryResponse;
import com.hakira.ledger.api.dto.entry.EntrySearchRequest;
import com.hakira.ledger.api.entry.IEntryService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/entry")
@Slf4j
@RequiredArgsConstructor
public class EntryController {
    private final IEntryService entryService;

    @Value("${workflow.callback-token:hakira-workflow-dev}")
    private String workflowCallbackToken;

    @PostMapping("/post")
    public Result<JournalEntryResponse> postEntry(@RequestBody JournalEntryRequest request) {
        log.info("收到记账请求: voucherNo={}", request.getVoucherNo());
        JournalEntryResponse response = entryService.postEntry(request);
        return Result.returnSuccess(response);
    }

    @GetMapping("/{entryId}")
    public Result<JournalEntryResponse> getEntry(@PathVariable("entryId") String entryId) {
        return Result.returnSuccess(entryService.getEntry(entryId));
    }

    @PostMapping("/search")
    public Result<com.hakira.common.pojo.common.PageResult<JournalEntryResponse>> searchEntries(@RequestBody EntrySearchRequest request) {
        return Result.returnSuccess(entryService.searchEntries(request));
    }

    @PostMapping("/reverse/{entryId}")
    public Result<JournalEntryResponse> reverseEntry(@PathVariable("entryId") String entryId,
                                                     @RequestParam(value = "reason", required = false) String reason) {
        log.info("收到冲销请求: entryId={}, reason={}", entryId, reason);
        return Result.returnSuccess(entryService.reverseEntry(entryId, reason));
    }

    @PostMapping("/void/{entryId}")
    public Result<JournalEntryResponse> voidEntry(@PathVariable("entryId") String entryId,
                                                   @RequestParam(value = "reason", required = false) String reason) {
        return Result.returnSuccess(entryService.voidEntry(entryId, reason));
    }

    @PostMapping("/submit/{entryId}")
    public Result<JournalEntryResponse> submitForApproval(@PathVariable("entryId") String entryId) {
        return Result.returnSuccess(entryService.submitForApproval(entryId));
    }

    @PostMapping("/approve/{entryId}")
    public Result<JournalEntryResponse> approveEntry(@PathVariable("entryId") String entryId) {
        return Result.returnSuccess(entryService.approveEntry(entryId));
    }

    @PostMapping("/reject/{entryId}")
    public Result<JournalEntryResponse> rejectEntry(@PathVariable("entryId") String entryId) {
        return Result.returnSuccess(entryService.rejectEntry(entryId));
    }

    /** 内部回调：仅由 workflow 直接调用，不经过网关 */
    @PostMapping("/internal/approval/callback")
    public Result<JournalEntryResponse> approvalCallback(
            @RequestHeader(value = "X-Workflow-Token", required = false) String token,
            @RequestBody Map<String, Object> body) {
        if (!workflowCallbackToken.equals(token)) {
            return Result.returnFail("FORBIDDEN", "非法审批回调");
        }
        String entryId = String.valueOf(body.get("entryId"));
        boolean approved = Boolean.parseBoolean(String.valueOf(body.get("approved")));
        String processInstanceId = body.get("processInstanceId") == null
                ? null : String.valueOf(body.get("processInstanceId"));
        return Result.returnSuccess(entryService.handleApprovalCallback(entryId, approved, processInstanceId));
    }
}
