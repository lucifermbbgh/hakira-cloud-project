package com.hakira.ledger.trade.controller;

import com.hakira.common.exception.BizErrorCode;
import com.hakira.common.exception.BizException;
import com.hakira.common.pojo.common.Result;
import com.hakira.ledger.trade.mapper.TradeEventMapper;
import com.hakira.ledger.trade.service.TradeEventOutboxRelay;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 交易事件发件箱运维接口（PHASE2-04）。
 */
@Tag(name = "交易事件", description = "PHASE2-04 交易事件 outbox：投递、查询、按 eventId 重放（成交记账由 entry 消费事件异步完成）")
@RestController
@RequestMapping("/trade/outbox")
@RequiredArgsConstructor
public class TradeEventController {

    private final TradeEventOutboxRelay tradeEventOutboxRelay;
    private final TradeEventMapper tradeEventMapper;

    @Operation(summary = "立即投递 outbox",
            description = "扫描待投递（NEW）事件并投递到 Kafka（topic 默认 trade-events），返回 {scanned, sent, failed}。后台定时任务默认每 2 秒自动投递一次。")
    @PostMapping("/relay")
    public Result<Map<String, Object>> relayNow() {
        return Result.returnSuccess(tradeEventOutboxRelay.relay());
    }

    @Operation(summary = "查询 outbox 事件（内部事件队列，正常为空）",
            description = "查看交易事件发件箱 trade_event_outbox（成交受理时与业务同事务写入，relay 约 2 秒内投递 Kafka 后变为 SENT，属内部排障接口，不是业务数据）。"
                    + "status 只接受 NEW（待投递）/ SENT（已投递）/ FAILED（超过重试上限，死信）；不传则返回最近事件（所有状态）；传入其他值返回 1000。"
                    + "事件通常在数秒内变为 SENT，且排障后历史事件可能被清理，因此查询结果为空并不代表异常；按创建时间倒序，最多 200 条。")
    @GetMapping
    public Result<List<Map<String, Object>>> list(
            @Parameter(description = "状态过滤：NEW=待投递 / SENT=已投递 / FAILED=超过重试上限（死信）；不传=全部状态；其他值返回 1000", example = "FAILED")
            @RequestParam(value = "status", required = false) String status,
            @Parameter(description = "最多返回条数，取值 1-200", example = "50")
            @RequestParam(value = "limit", defaultValue = "50") int limit) {
        String normalized = status == null || status.isBlank() ? null : status.trim().toUpperCase();
        if (normalized != null && !List.of("NEW", "SENT", "FAILED").contains(normalized)) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "status 只支持 NEW/SENT/FAILED（省略则查询全部）");
        }
        return Result.returnSuccess(tradeEventMapper.listEvents(normalized, Math.min(Math.max(limit, 1), 200)));
    }

    @Operation(summary = "按 eventId 重放事件",
            description = "把指定事件重置为 NEW 并立即重新投递 Kafka；entry 侧按 eventId + fillId 幂等，重复重放不会产生重复凭证。")
    @PostMapping("/replay/{eventId}")
    public Result<Map<String, Object>> replay(
            @Parameter(description = "事件 ID", example = "EVT-20261215153000123456")
            @PathVariable("eventId") String eventId) {
        try {
            return Result.returnSuccess(tradeEventOutboxRelay.replay(eventId));
        } catch (IllegalArgumentException e) {
            throw new BizException(BizErrorCode.BIZ_ERROR, e.getMessage());
        }
    }
}
