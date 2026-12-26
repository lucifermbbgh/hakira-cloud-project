package com.hakira.ledger.quant.alert.controller;

import com.hakira.common.pojo.common.Result;
import com.hakira.ledger.quant.alert.dto.DispositionRequest;
import com.hakira.ledger.quant.alert.security.AlertPermission;
import com.hakira.ledger.quant.alert.service.AlertDispositionService;
import com.hakira.ledger.quant.alert.service.AlertEvidenceService;
import com.hakira.ledger.quant.alert.service.RealtimeAlertService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** PHASE3-03 B1 实时风险与交易复核 API（经网关 /quant/realtime，鉴权 JWT + X-User-Roles/X-User-Name）。 */
@Tag(name = "实时风险与交易复核（B1）", description = "PHASE3-03：统一告警列表/摘要/详情/证据/规则/eval-skips（只读，asOf）与唯一处置写端点")
@RestController
@RequestMapping("/quant/realtime")
@RequiredArgsConstructor
public class RealtimeAlertController {

    private final RealtimeAlertService alertService;
    private final AlertDispositionService dispositionService;
    private final AlertEvidenceService evidenceService;

    private static void requireView(String roles) {
        AlertPermission.require(roles, AlertPermission.ALERT_VIEW);
    }

    @Operation(summary = "统一告警列表（REALTIME + legacy）", description = "source/status/severity/ruleCode/accountId/code/owner/overdue/from/to/includeSuperseded/includeReplay/origin/asOf/limit/offset；需 ALERT_VIEW")
    @GetMapping("/alerts")
    public Result<Map<String, Object>> alerts(@RequestParam Map<String, String> params,
            @RequestHeader(value = "X-User-Roles", required = false) String roles,
            @RequestHeader(value = "X-User-Name", required = false) String operator) {
        requireView(roles);
        return Result.returnSuccess(alertService.list(params, roles, operator));
    }

    @Operation(summary = "告警摘要计数", description = "asOf/includeReplay；realtime 计数 + legacy 旧源计数 + byRule + oldestUnhandled；需 ALERT_VIEW")
    @GetMapping("/alerts/summary")
    public Result<Map<String, Object>> summary(
            @RequestParam(value = "asOf", required = false) String asOf,
            @RequestParam(value = "includeReplay", required = false) String includeReplay,
            @RequestParam(value = "family", required = false) String family,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        requireView(roles);
        return Result.returnSuccess(alertService.summary(asOf, includeReplay, family));
    }

    @Operation(summary = "实时告警详情（仅 ALT-）", description = "asOf/occurrenceLimit；含 occurrences/dispositions/suppressions/permissions/allowedActions；需 ALERT_VIEW")
    @GetMapping("/alerts/{alertId}")
    public Result<Map<String, Object>> detail(@PathVariable("alertId") String alertId,
            @RequestParam(value = "asOf", required = false) String asOf,
            @RequestParam(value = "occurrenceLimit", required = false) Integer occurrenceLimit,
            @RequestHeader(value = "X-User-Roles", required = false) String roles,
            @RequestHeader(value = "X-User-Name", required = false) String operator) {
        requireView(roles);
        return Result.returnSuccess(alertService.detail(alertId, asOf, occurrenceLimit, roles, operator));
    }

    @Operation(summary = "告警证据链", description = "asOf；canonical sourceEvents + 业务表当前/观测 + observations/dispositions/missing；需 ALERT_VIEW")
    @GetMapping("/alerts/{alertId}/evidence")
    public Result<Map<String, Object>> evidence(@PathVariable("alertId") String alertId,
            @RequestParam(value = "asOf", required = false) String asOf,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        requireView(roles);
        return Result.returnSuccess(evidenceService.evidence(alertId, asOf));
    }

    @Operation(summary = "规则目录（alert_rule）", description = "参数/窗口/阈值/复核要求；需 ALERT_VIEW")
    @GetMapping("/rules")
    public Result<Map<String, Object>> rules(
            @RequestParam(value = "family", required = false) String family,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        requireView(roles);
        return Result.returnSuccess(alertService.rules(family));
    }

    @Operation(summary = "未评估/迟到跳过记录", description = "ruleCode/reasonCode/limit/offset；需 ALERT_VIEW")
    @GetMapping("/eval-skips")
    public Result<Map<String, Object>> evalSkips(
            @RequestParam(value = "ruleCode", required = false) String ruleCode,
            @RequestParam(value = "reasonCode", required = false) String reasonCode,
            @RequestParam(value = "family", required = false) String family,
            @RequestParam(value = "limit", required = false) Integer limit,
            @RequestParam(value = "offset", required = false) Integer offset,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        requireView(roles);
        return Result.returnSuccess(alertService.evalSkips(ruleCode, reasonCode, family, limit, offset));
    }

    @Operation(summary = "追加告警处置（唯一写端点）", description = "X-User-Name 必填；action 决定权限（ALERT_DISPOSE / ALERT_CLOSE_REVIEW / RISK_OVERRIDE）；requestId 幂等；状态机限制见设计 §5")
    @PostMapping("/alerts/{alertId}/dispositions")
    public Result<Map<String, Object>> dispose(@PathVariable("alertId") String alertId,
            @RequestBody DispositionRequest request,
            @RequestHeader(value = "X-User-Name", required = false) String operator,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        return Result.returnSuccess(dispositionService.dispose(alertId, request, operator, roles));
    }
}
