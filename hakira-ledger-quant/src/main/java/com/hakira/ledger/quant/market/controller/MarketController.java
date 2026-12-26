package com.hakira.ledger.quant.market.controller;

import com.hakira.common.pojo.common.Result;
import com.hakira.ledger.quant.market.dto.AnnouncementReviewRequest;
import com.hakira.ledger.quant.market.dto.WatchlistUpsertRequest;
import com.hakira.ledger.quant.market.service.MarketAlertEvidenceService;
import com.hakira.ledger.quant.market.service.MarketAnnouncementReviewService;
import com.hakira.ledger.quant.market.service.MarketAnnouncementService;
import com.hakira.ledger.quant.market.service.MarketQuoteService;
import com.hakira.ledger.quant.market.service.MarketSummaryService;
import com.hakira.ledger.quant.market.service.MarketWatchlistService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** PHASE3-04 B2 持仓/关注行情与官方公告事件中心 API（经 gateway /quant/market；读 ALERT_VIEW）。 */
@Tag(name = "持仓/关注行情与公告事件中心（B2）", description = "PHASE3-04：关注列表/阈值、有效范围行情、摘要、公告列表/详情/复核、market 告警证据")
@RestController
@RequestMapping("/quant/market")
@RequiredArgsConstructor
public class MarketController {
    private final MarketWatchlistService watchlistService;
    private final MarketQuoteService quoteService;
    private final MarketSummaryService summaryService;
    private final MarketAnnouncementService announcementService;
    private final MarketAnnouncementReviewService reviewService;
    private final MarketAlertEvidenceService evidenceService;

    @Operation(summary = "有效关注列表（持仓 ∪ 启用手工关注）", description = "source=ALL/HOLDING/MANUAL；limit 1-500 默认100；排序 code ASC；需 ALERT_VIEW")
    @GetMapping("/watchlist")
    public Result<Map<String, Object>> watchlist(
            @RequestParam(value = "source", required = false) String source,
            @RequestParam(value = "limit", required = false) Integer limit,
            @RequestParam(value = "offset", required = false) Integer offset,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        return Result.returnSuccess(watchlistService.list(source, limit, offset, roles));
    }

    @Operation(summary = "UPSERT 手工关注/阈值（整体替换）", description = "需 WATCHLIST_MANAGE + X-User-Name；校验代码存在/阈值范围/小数位；audit_log 同事务")
    @PutMapping("/watchlist/{code}")
    public Result<Map<String, Object>> putWatchlist(@PathVariable("code") String code,
            @RequestBody(required = false) WatchlistUpsertRequest request,
            @RequestHeader(value = "X-User-Name", required = false) String operator,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        return Result.returnSuccess(watchlistService.upsert(code, request, operator, roles));
    }

    @Operation(summary = "删除手工关注（幂等）", description = "需 WATCHLIST_MANAGE + X-User-Name；持仓自动范围不受影响")
    @DeleteMapping("/watchlist/{code}")
    public Result<Map<String, Object>> deleteWatchlist(@PathVariable("code") String code,
            @RequestHeader(value = "X-User-Name", required = false) String operator,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        return Result.returnSuccess(watchlistService.delete(code, operator, roles));
    }

    @Operation(summary = "有效范围行情（最新快照 + 新鲜度/会话/来源健康）", description = "code CSV / stale / asOf / limit 1-500 / offset；顶层 source/isPoc/notice")
    @GetMapping("/quotes")
    public Result<Map<String, Object>> quotes(
            @RequestParam(value = "code", required = false) String code,
            @RequestParam(value = "stale", required = false) String stale,
            @RequestParam(value = "asOf", required = false) String asOf,
            @RequestParam(value = "limit", required = false) Integer limit,
            @RequestParam(value = "offset", required = false) Integer offset,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        return Result.returnSuccess(quoteService.list(code, stale, asOf, limit, offset, roles));
    }

    @Operation(summary = "行情/公告中心摘要", description = "watchlist/quotes/sourceHealth/alerts(MARKET_QUOTE)/announcements + source/isPoc/notice")
    @GetMapping("/summary")
    public Result<Map<String, Object>> summary(
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        return Result.returnSuccess(summaryService.summary(roles));
    }

    @Operation(summary = "公告列表", description = "status CSV / code / from / to / includeUnlinked / limit 1-100 / offset；默认排除 NOT_LINKED")
    @GetMapping("/announcements")
    public Result<Map<String, Object>> announcements(
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "code", required = false) String code,
            @RequestParam(value = "from", required = false) String from,
            @RequestParam(value = "to", required = false) String to,
            @RequestParam(value = "includeUnlinked", required = false) String includeUnlinked,
            @RequestParam(value = "limit", required = false) Integer limit,
            @RequestParam(value = "offset", required = false) Integer offset,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        return Result.returnSuccess(announcementService.list(status, code, from, to, includeUnlinked, limit, offset, roles));
    }

    @Operation(summary = "公告摘要计数", description = "pendingReview/reviewed/misassociated/notLinked + coverage；source CNINFO / isPoc / notice")
    @GetMapping("/announcements/summary")
    public Result<Map<String, Object>> announcementSummary(
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        return Result.returnSuccess(announcementService.summary(roles));
    }

    @Operation(summary = "公告详情", description = "links/holdings/evidence.quoteContext/actions/reviews/revisions；inferences=[]；无情绪/预测字段")
    @GetMapping("/announcements/{announcementKey}")
    public Result<Map<String, Object>> announcementDetail(@PathVariable("announcementKey") String announcementKey,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        return Result.returnSuccess(announcementService.detail(announcementKey, roles));
    }

    @Operation(summary = "公告复核动作（MARK_REVIEWED/MARK_MISASSOCIATED/REOPEN_REVIEW）", description = "需 ANNOUNCEMENT_REVIEW + X-User-Name；requestId 幂等；状态快照/审计")
    @PostMapping("/announcements/{announcementKey}/review-actions")
    public Result<Map<String, Object>> reviewAction(@PathVariable("announcementKey") String announcementKey,
            @RequestBody(required = false) AnnouncementReviewRequest request,
            @RequestHeader(value = "X-User-Name", required = false) String operator,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        return Result.returnSuccess(reviewService.act(announcementKey, request, operator, roles));
    }

    @Operation(summary = "market 告警证据（MARKET_QUOTE 规则）", description = "asOf/occurrenceLimit；occurrences/quotes/canonical/dispositions/suppressions；asOf 时 current=null")
    @GetMapping("/alerts/{alertId}/evidence")
    public Result<Map<String, Object>> alertEvidence(@PathVariable("alertId") String alertId,
            @RequestParam(value = "asOf", required = false) String asOf,
            @RequestParam(value = "occurrenceLimit", required = false) Integer occurrenceLimit,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        return Result.returnSuccess(evidenceService.evidence(alertId, asOf, occurrenceLimit, roles));
    }
}
