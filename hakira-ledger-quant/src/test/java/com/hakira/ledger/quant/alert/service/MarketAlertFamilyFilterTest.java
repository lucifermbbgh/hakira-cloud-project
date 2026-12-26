package com.hakira.ledger.quant.alert.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hakira.common.exception.BizException;
import com.hakira.ledger.quant.SurefireWarmupBase;
import com.hakira.ledger.quant.alert.AlertFixtures;
import com.hakira.ledger.quant.alert.mapper.AlertLegacyMapper;
import com.hakira.ledger.quant.alert.mapper.AlertMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** PHASE3-04 C4：B1 告警列表/摘要/rules 可选 family 过滤；无 family 原语义不变；未知 family→1000。 */
class MarketAlertFamilyFilterTest extends SurefireWarmupBase {
    private AlertMapper alertMapper;
    private AlertLegacyMapper legacyMapper;
    private RealtimeAlertService service;
    private final ObjectMapper om = new ObjectMapper();

    private static Map<String, String> params(String... kv) {
        Map<String, String> q = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) q.put(kv[i], kv[i + 1]);
        return q;
    }

    private static Map<String, Object> rule(String code, String name, String family) {
        Map<String, Object> r = AlertFixtures.rule(code, name, "MEDIUM", 0);
        r.put("family", family);
        return r;
    }

    @BeforeEach
    void setUp() {
        alertMapper = mock(AlertMapper.class);
        legacyMapper = mock(AlertLegacyMapper.class);
        service = new RealtimeAlertService(alertMapper, new AlertLegacyViewService(legacyMapper, om), om);
        when(alertMapper.listRuleFamilies()).thenReturn(List.of(
                AlertFixtures.row("family", "MARKET_QUOTE"), AlertFixtures.row("family", "TRADE_FLOW")));
        when(alertMapper.listRules()).thenReturn(List.of(
                rule("BIG_AMOUNT", "大额成交", "TRADE_FLOW"),
                rule("QUOTE_DAILY_MOVE", "日内大幅波动", "MARKET_QUOTE")));
        Map<String, Object> a1 = AlertFixtures.alert("ALT-B1", "BIG_AMOUNT", "MEDIUM", "OPEN");
        Map<String, Object> a2 = AlertFixtures.alert("ALT-MK", "QUOTE_DAILY_MOVE", "MEDIUM", "OPEN");
        when(alertMapper.listRealtimeAlerts(any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(List.of(a1, a2));
        when(alertMapper.acknowledgedAlertIds(any())).thenReturn(List.of());
        when(legacyMapper.supersededRuleCodes()).thenReturn(List.of());
        when(legacyMapper.listAuditFindings()).thenReturn(List.of());
        when(legacyMapper.listRiskAlerts()).thenReturn(List.of());
        when(legacyMapper.countAuditFindingsOpen(any(), any())).thenReturn(4L);
        when(legacyMapper.countRiskAlertsOpen(any())).thenReturn(2L);
        when(legacyMapper.countSupersededFindings(any(), any())).thenReturn(1L);
    }

    @SuppressWarnings("unchecked")
    @Test
    void listAndSummaryFilterByFamilyAndExcludeLegacy() {
        Map<String, Object> famList = service.list(params("family", "MARKET_QUOTE"), "ALERT_VIEW", "alice");
        assertEquals(1, famList.get("total"));
        assertEquals("ALT-MK", ((List<Map<String, Object>>) famList.get("items")).get(0).get("alertId"));
        assertEquals("MARKET_QUOTE", ((List<Map<String, Object>>) famList.get("items")).get(0).get("family"));
        // family 过滤时完全不碰 legacy 表
        verifyNoInteractions(legacyMapper);

        BizException unknown = assertThrows(BizException.class,
                () -> service.list(params("family", "NOPE"), "ALERT_VIEW", "alice"));
        assertTrue(unknown.getMessage().contains("未知 family: NOPE"));

        Map<String, Object> legacyFam = service.list(params("source", "LEGACY_AUDIT_FINDING", "family", "MARKET_QUOTE"),
                "ALERT_VIEW", "alice");
        assertEquals(0, legacyFam.get("total"));

        Map<String, Object> all = service.list(params(), "ALERT_VIEW", "alice");
        assertEquals(2, all.get("total"));

        Map<String, Object> sumFam = service.summary(null, null, "MARKET_QUOTE");
        Map<String, Object> rt = (Map<String, Object>) sumFam.get("realtime");
        assertEquals(1, rt.get("active"));
        assertEquals("MARKET_QUOTE", sumFam.get("family"));
        assertEquals(Boolean.TRUE, sumFam.get("legacyExcludedByFamily"));
        Map<String, Object> lg = (Map<String, Object>) sumFam.get("legacy");
        assertEquals(0L, lg.get("auditFindingOpen"));
        assertEquals(0L, lg.get("riskAlertOpen"));
        assertEquals(0L, lg.get("supersededExcluded"));
        assertEquals(1, ((List<?>) sumFam.get("byRule")).size());
        assertEquals("QUOTE_DAILY_MOVE", ((Map<?, ?>) ((List<?>) sumFam.get("byRule")).get(0)).get("ruleCode"));

        Map<String, Object> sumAll = service.summary(null, null);
        assertNull(sumAll.get("family"));
        assertEquals(4L, ((Map<String, Object>) sumAll.get("legacy")).get("auditFindingOpen"));
        assertEquals(2, ((Map<String, Object>) sumAll.get("realtime")).get("active"));

        Map<String, Object> rulesFam = service.rules("MARKET_QUOTE");
        assertEquals(1, ((List<?>) rulesFam.get("items")).size());
        assertEquals(2, ((List<?>) service.rules(null).get("items")).size());
        assertThrows(BizException.class, () -> service.rules("NOPE"));
        assertThrows(BizException.class, () -> service.summary(null, null, "NOPE"));
    }

    @Test
    void evalSkipsFamilyUsesMapperFamilyOverload() {
        when(alertMapper.countEvalSkips(null, null, List.of("MARKET_QUOTE"))).thenReturn(1L);
        when(alertMapper.listEvalSkips(null, null, List.of("MARKET_QUOTE"), 20, 0)).thenReturn(new ArrayList<>());
        Map<String, Object> data = service.evalSkips(null, null, "MARKET_QUOTE", null, null);
        assertEquals(1L, data.get("total"));
        assertThrows(BizException.class, () -> service.evalSkips(null, null, "NOPE", null, null));
    }
}
