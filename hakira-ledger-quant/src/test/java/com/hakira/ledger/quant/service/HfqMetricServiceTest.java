package com.hakira.ledger.quant.service;

import com.hakira.ledger.quant.mapper.QuantIndustryMapper;
import com.hakira.ledger.quant.mapper.QuantMetricMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeAll;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class HfqMetricServiceTest {

    @BeforeAll
    static void muteServiceLogsForSurefire() {
        ch.qos.logback.classic.Logger logger =
                (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(QuantMetricService.class);
        logger.setLevel(ch.qos.logback.classic.Level.OFF);
    }

    @Test
    void adjustHfqBarsUsesFactorAsOfDateOnAllFourPricesAndKeepsAmount() {
        LocalDate d1 = LocalDate.parse("2026-06-10");
        LocalDate d2 = LocalDate.parse("2026-06-11");
        List<Map<String, Object>> bars = List.of(
                bar(d1, "10", "11", "9.5", "10.5", "1000"),
                bar(d2, "9", "9.8", "8.8", "9.5", "2000"));
        Map<String, Object> f = new LinkedHashMap<>();
        f.put("tradeDate", d2); f.put("factor", new BigDecimal("2"));
        List<Map<String, Object>> out = QuantMetricService.adjustHfqBars(bars, List.of(f));
        assertEquals(0, new BigDecimal("10.5000").compareTo((BigDecimal) out.get(0).get("close")));
        assertEquals(0, new BigDecimal("19.0000").compareTo((BigDecimal) out.get(1).get("close")));
        assertEquals(0, new BigDecimal("18.0000").compareTo((BigDecimal) out.get(1).get("open")));
        assertEquals(0, new BigDecimal("19.6000").compareTo((BigDecimal) out.get(1).get("high")));
        assertEquals(0, new BigDecimal("17.6000").compareTo((BigDecimal) out.get(1).get("low")));
        assertEquals(new BigDecimal("2000"), out.get(1).get("amount"));
        assertEquals(new BigDecimal("2"), out.get(1).get("hfqFactor"));
    }

    @Test
    void computeHfqWritesOnlyTheFiveHfqMetricCodes() {
        QuantMetricMapper mapper = mock(QuantMetricMapper.class);
        QuantIndustryMapper ind = mock(QuantIndustryMapper.class);
        QuantMetricService svc = new QuantMetricService(mapper, ind);
        LocalDate date = LocalDate.parse("2025-09-01");
        Map<String, Object> member = new LinkedHashMap<>();
        member.put("code", "600285"); member.put("industryCode", "SW21-MED");
        when(ind.listMembers("SW2021")).thenReturn(List.of(member));
        when(mapper.selectBars(anyList(), any(LocalDate.class), eq(date))).thenReturn(bars(date));
        when(mapper.selectAdjustFactors(anyList())).thenReturn(List.of());
        Map<String, Object> out = svc.computeHfq("2025-09-01", "SW21-MED");
        ArgumentCaptor<String> codes = ArgumentCaptor.forClass(String.class);
        verify(mapper, times(5)).upsertValue(eq(date), eq("600285"), codes.capture(), any(BigDecimal.class));
        assertEquals(java.util.Set.copyOf(QuantMetricService.HFQ_METRIC_CODES), java.util.Set.copyOf(codes.getAllValues()));
        assertEquals("HFQ", out.get("metricSet"));
        assertEquals(5, out.get("valueRows"));
    }

    @Test
    void missingBarSkipsHfqAndDeletesStaleValuesForThatDate() {
        QuantMetricMapper mapper = mock(QuantMetricMapper.class);
        QuantIndustryMapper ind = mock(QuantIndustryMapper.class);
        QuantMetricService svc = new QuantMetricService(mapper, ind);
        LocalDate date = LocalDate.parse("2026-02-02");
        Map<String, Object> member = new LinkedHashMap<>();
        member.put("code", "300666"); member.put("industryCode", "SW21-SEMI");
        when(ind.listMembers("SW2021")).thenReturn(List.of(member));
        List<Map<String, Object>> oldBars = bars(date);
        oldBars.removeIf(b -> date.equals(b.get("tradeDate")));
        when(mapper.selectBars(anyList(), any(LocalDate.class), eq(date))).thenReturn(oldBars);
        when(mapper.selectAdjustFactors(anyList())).thenReturn(List.of());
        when(mapper.deleteHfqValues(date, "300666")).thenReturn(5);
        Map<String, Object> out = svc.computeHfq("2026-02-02", "SW21-SEMI");
        verify(mapper).deleteHfqValues(date, "300666");
        verify(mapper, never()).upsertValue(any(), anyString(), anyString(), any(BigDecimal.class));
        assertEquals(0, out.get("codeWithMetrics") == null ? out.get("codesWithMetrics") : out.get("codeWithMetrics"));
        assertEquals(0, out.get("valueRows"));
        assertEquals(1, out.get("codesSkippedNoBar"));
        assertEquals(5, out.get("staleHfqRowsRemoved"));
    }

    @Test
    void legacyComputeNeverWritesHfqCodes() {
        QuantMetricMapper mapper = mock(QuantMetricMapper.class);
        QuantIndustryMapper ind = mock(QuantIndustryMapper.class);
        QuantMetricService svc = new QuantMetricService(mapper, ind);
        LocalDate date = LocalDate.parse("2025-09-01");
        Map<String, Object> member = new LinkedHashMap<>();
        member.put("code", "600285"); member.put("industryCode", "SW21-MED");
        when(ind.listMembers("SW2021")).thenReturn(List.of(member));
        when(mapper.selectBars(anyList(), any(LocalDate.class), eq(date))).thenReturn(bars(date));
        svc.compute("2025-09-01", "SW21-MED");
        ArgumentCaptor<String> codes = ArgumentCaptor.forClass(String.class);
        verify(mapper, times(9)).upsertValue(eq(date), eq("600285"), codes.capture(), any(BigDecimal.class));
        assertTrue(codes.getAllValues().stream().noneMatch(c -> c.endsWith("_HFQ")));
    }

    private static List<Map<String, Object>> bars(LocalDate date) {
        List<Map<String, Object>> out = new ArrayList<>();
        LocalDate start = date.minusDays(59);
        for (int i = 0; i < 60; i++) {
            double c = 10 + i * 0.05;
            out.add(bar(start.plusDays(i), String.valueOf(c), String.valueOf(c + 0.2), String.valueOf(c - 0.2), String.valueOf(c), String.valueOf(1000000 + i * 1000)));
        }
        return out;
    }

    private static Map<String, Object> bar(LocalDate d, String o, String h, String l, String c, String amount) {
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("code", "600285"); b.put("tradeDate", d);
        b.put("open", new BigDecimal(o)); b.put("high", new BigDecimal(h));
        b.put("low", new BigDecimal(l)); b.put("close", new BigDecimal(c));
        b.put("amount", new BigDecimal(amount)); b.put("volume", 1000L); b.put("tradeStatus", "NORMAL");
        return b;
    }
}
