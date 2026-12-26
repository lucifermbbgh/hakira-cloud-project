package com.hakira.ledger.quant.market.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hakira.common.exception.BizException;
import com.hakira.ledger.quant.SurefireWarmupBase;
import com.hakira.ledger.quant.market.dto.WatchlistUpsertRequest;
import com.hakira.ledger.quant.market.mapper.MarketWatchlistMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** PHASE3-04 B2 MarketWatchlistService：有效范围合成/阈值视图/PUT 校验/DELETE/audit_log/权限。 */
class MarketWatchlistServiceTest extends SurefireWarmupBase {
    private static final String ROLES = "ALERT_VIEW,WATCHLIST_MANAGE";
    private MarketWatchlistMapper mapper;
    private MarketWatchlistService service;

    private static Map<String, Object> row(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]);
        return m;
    }

    @BeforeEach
    void setUp() {
        mapper = mock(MarketWatchlistMapper.class);
        Clock clock = Clock.fixed(Instant.parse("2026-12-27T02:00:00Z"), ZoneId.of("Asia/Shanghai"));
        service = new MarketWatchlistService(mapper, new ObjectMapper(), clock);
        when(mapper.listActivePositions()).thenReturn(List.of(
                row("accountId", "SIM-001", "accountName", "模拟账户01", "code", "600000", "qtyTotal", 600,
                        "qtyAvailable", 600, "costPrice", new BigDecimal("10.580000")),
                row("accountId", "SIM-001", "accountName", "模拟账户01", "code", "510300", "qtyTotal", 100,
                        "qtyAvailable", 100, "costPrice", new BigDecimal("4.000000"))));
        when(mapper.listActiveManual()).thenReturn(List.of(row("code", "600000", "enabled", 1,
                "alertBelowPrice", new BigDecimal("9.8000"), "alertAbovePrice", null, "changePctAbs", null,
                "note", "观察", "updatedBy", "admin", "updatedAt", java.sql.Timestamp.valueOf("2026-12-27 09:00:00"))));
        when(mapper.listInstruments()).thenReturn(List.of(
                row("code", "600000", "name", "浦发银行", "market", "SSE", "assetType", "STOCK"),
                row("code", "510300", "name", "300ETF", "market", "SSE", "assetType", "ETF")));
        when(mapper.listActivePortfolios()).thenReturn(List.of(
                row("portfolioId", "PF-001", "accountId", "SIM-001"),
                row("portfolioId", "PF-PAPER", "accountId", "SIM-001")));
        when(mapper.listEnabledPortfolioItems()).thenReturn(List.of(row("portfolioId", "PF-001", "code", "600000")));
        when(mapper.selectDailyMoveRuleParams()).thenReturn(row("paramsJson", "{\"changePctAbsGte\":\"5.0\"}"));
    }

    @SuppressWarnings("unchecked")
    @Test
    void effectiveScopeMergesHoldingsAndManualWithThresholds() {
        Map<String, Object> data = service.list(null, null, null, ROLES);
        assertEquals(2, data.get("total"));
        assertEquals("2026-12-27T10:00:00.000+08:00", data.get("generatedAt"));
        List<Map<String, Object>> items = (List<Map<String, Object>>) data.get("items");
        assertEquals("510300", items.get(0).get("code"));
        assertEquals(List.of("HOLDING"), items.get(0).get("sources"));
        assertNull(items.get(0).get("manual"));
        Map<String, Object> it = items.get(1);
        assertEquals("600000", it.get("code"));
        assertEquals("浦发银行", it.get("name"));
        assertEquals(List.of("HOLDING", "MANUAL"), it.get("sources"));
        Map<String, Object> h = ((List<Map<String, Object>>) it.get("holdings")).get(0);
        assertEquals("SIM-001", h.get("accountId"));
        assertEquals(600, h.get("qtyTotal"));
        assertEquals("10.580000", h.get("costPrice"));
        assertEquals(List.of("PF-001", "PF-PAPER"), h.get("portfolioIds"));
        assertEquals(List.of("PF-001"), h.get("portfolioItemIds"));
        Map<String, Object> th = (Map<String, Object>) it.get("thresholds");
        assertEquals("9.80", th.get("alertBelowPrice"));
        assertNull(th.get("alertAbovePrice"));
        assertEquals("5.0", th.get("changePctAbsEffective"));
        assertEquals("RULE_DEFAULT", th.get("changePctAbsSource"));
        assertEquals("观察", ((Map<String, Object>) it.get("manual")).get("note"));
    }

    @SuppressWarnings("unchecked")
    @Test
    void sourceFilterAndPagingApply() {
        Map<String, Object> manualOnly = service.list("MANUAL", 100, 0, ROLES);
        assertEquals(1, manualOnly.get("total"));
        assertEquals("600000", ((List<Map<String, Object>>) manualOnly.get("items")).get(0).get("code"));
        Map<String, Object> paged = service.list(null, 1, 1, ROLES);
        assertEquals(2, paged.get("total"));
        assertEquals(1, ((List<?>) paged.get("items")).size());
        assertEquals("600000", ((List<Map<String, Object>>) paged.get("items")).get(0).get("code"));
        assertThrows(BizException.class, () -> service.list(null, 0, 0, ROLES));
        assertThrows(BizException.class, () -> service.list(null, 501, 0, ROLES));
        assertThrows(BizException.class, () -> service.list(null, 20, -1, ROLES));
        assertThrows(BizException.class, () -> service.list("NOPE", 20, 0, ROLES));
        assertThrows(BizException.class, () -> service.list(null, 20, 0, "QUANT_VIEW"));
    }

    @Test
    void upsertValidatesCodeThresholdsAndPermissions() {
        WatchlistUpsertRequest ok = new WatchlistUpsertRequest();
        ok.setAlertBelowPrice("9.80");
        BizException noPerm = assertThrows(BizException.class, () -> service.upsert("600000", ok, "alice", "ALERT_VIEW"));
        assertTrue(noPerm.getMessage().contains("WATCHLIST_MANAGE"));
        BizException noOp = assertThrows(BizException.class, () -> service.upsert("600000", ok, null, ROLES));
        assertTrue(noOp.getMessage().contains("缺少 X-User-Name"));
        BizException notExist = assertThrows(BizException.class, () -> service.upsert("999999", ok, "alice", ROLES));
        assertTrue(notExist.getMessage().contains("代码不存在: 999999"));
        WatchlistUpsertRequest both = new WatchlistUpsertRequest();
        both.setAlertBelowPrice("9.80"); both.setAlertAbovePrice("9.80");
        BizException th = assertThrows(BizException.class, () -> service.upsert("600000", both, "alice", ROLES));
        assertTrue(th.getMessage().contains("阈值不合法：alertBelowPrice 必须小于 alertAbovePrice"));
        WatchlistUpsertRequest badPct = new WatchlistUpsertRequest();
        badPct.setChangePctAbs("50.1");
        BizException pct = assertThrows(BizException.class, () -> service.upsert("600000", badPct, "alice", ROLES));
        assertTrue(pct.getMessage().contains("changePctAbs 必须在 (0,50] 内"));
        WatchlistUpsertRequest neg = new WatchlistUpsertRequest(); neg.setAlertBelowPrice("-1");
        assertThrows(BizException.class, () -> service.upsert("600000", neg, "alice", ROLES));
        WatchlistUpsertRequest longNote = new WatchlistUpsertRequest(); longNote.setNote("x".repeat(501));
        assertThrows(BizException.class, () -> service.upsert("600000", longNote, "alice", ROLES));
        WatchlistUpsertRequest scale = new WatchlistUpsertRequest(); scale.setAlertBelowPrice("9.12345");
        assertThrows(BizException.class, () -> service.upsert("600000", scale, "alice", ROLES));
    }

    @Test
    void upsertCreatesThenUpdatesWithAudit() {
        WatchlistUpsertRequest r = new WatchlistUpsertRequest();
        r.setAlertBelowPrice("9.80"); r.setAlertAbovePrice("12.50"); r.setChangePctAbs("3.5"); r.setNote("观察");
        when(mapper.selectWatchItem("600000")).thenReturn(null, row("code", "600000", "enabled", 1,
                "alertBelowPrice", new BigDecimal("9.8000"), "alertAbovePrice", new BigDecimal("12.5000"),
                "changePctAbs", new BigDecimal("3.5000"), "note", "观察", "updatedBy", "alice",
                "updatedAt", java.sql.Timestamp.valueOf("2026-12-27 10:00:00")));
        Map<String, Object> out = service.upsert("600000", r, "alice", ROLES);
        assertEquals("CREATED", out.get("action"));
        assertEquals("9.80", ((Map<?, ?>) out.get("manual")).get("alertBelowPrice"));
        assertEquals("3.5", ((Map<?, ?>) out.get("manual")).get("changePctAbs"));
        verify(mapper).upsertWatchItem(eq("600000"), eq(new BigDecimal("9.80")), eq(new BigDecimal("12.50")),
                eq(new BigDecimal("3.5")), eq("观察"), eq("alice"));
        verify(mapper).insertAuditLog(eq("MARKET_WATCHLIST_UPSERT"), eq("alice"), eq("MARKET_WATCH_ITEM"),
                eq("600000"), anyString());

        when(mapper.selectWatchItem("600000")).thenReturn(row("code", "600000", "enabled", 1,
                "updatedAt", java.sql.Timestamp.valueOf("2026-12-27 10:00:00")),
                row("code", "600000", "enabled", 1, "updatedAt", java.sql.Timestamp.valueOf("2026-12-27 10:00:00")));
        Map<String, Object> up = service.upsert("600000", new WatchlistUpsertRequest(), "bob", ROLES);
        assertEquals("UPDATED", up.get("action"));
    }

    @Test
    void deleteIsIdempotentAndAudits() {
        when(mapper.deleteWatchItem("600000")).thenReturn(1);
        Map<String, Object> out = service.delete("600000", "alice", ROLES);
        assertEquals(Boolean.TRUE, out.get("deleted"));
        verify(mapper).insertAuditLog(eq("MARKET_WATCHLIST_DELETE"), eq("alice"), eq("MARKET_WATCH_ITEM"),
                eq("600000"), eq("{\"deleted\":true}"));
        when(mapper.deleteWatchItem("600000")).thenReturn(0);
        Map<String, Object> out2 = service.delete("600000", "alice", ROLES);
        assertEquals(Boolean.FALSE, out2.get("deleted"));
        assertThrows(BizException.class, () -> service.delete("600000", null, ROLES));
        assertThrows(BizException.class, () -> service.delete("600000", "alice", "ALERT_VIEW"));
        verify(mapper, never()).deleteWatchItem("999999");
    }

    @Test
    void effectiveCodesAndCurrentContextUseActiveScope() {
        assertTrue(service.effectiveCodes().containsAll(List.of("600000", "510300")));
        Map<String, Object> ctx = service.currentContext("600000");
        assertNotNull(ctx);
        assertEquals(1, ((List<?>) ctx.get("holdings")).size());
        assertNotNull(ctx.get("manual"));
        assertNotNull(ctx.get("thresholds"));
        assertNull(service.currentContext("000001"));
        assertFalse(service.effectiveCodes().contains("000001"));
    }
}
