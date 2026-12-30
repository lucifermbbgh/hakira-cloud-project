package com.hakira.ledger.quant.attribution.brinson;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.sql.Date;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class BrinsonAttributionServiceBenchmarkTest {
    private static Map<String,Object> m(Object...kv){Map<String,Object>x=new LinkedHashMap<>();for(int i=0;i<kv.length;i+=2)x.put(String.valueOf(kv[i]),kv[i+1]);return x;}
    private static Date d(String s){return Date.valueOf(s);}
    private static List<Map<String,Object>> members(String... pairs){
        List<Map<String,Object>> out=new ArrayList<>();
        for(int i=0;i<pairs.length;i+=2) out.add(m("code",pairs[i],"industryCode",pairs[i+1]));
        return out;
    }
    private static List<Map<String,Object>> bars(){
        List<Map<String,Object>> out=new ArrayList<>();
        for(String code:List.of("MED1","BANK1","SEMI1")) for(String dt:List.of("2026-01-05","2026-01-06","2026-01-07")){
            String close = code.equals("BANK1") ? "20" : code.equals("SEMI1") ? (dt.equals("2026-01-05") ? "30" : "33") : (dt.equals("2026-01-05") ? "10" : "10.5");
            String pre = code.equals("SEMI1") ? (dt.equals("2026-01-07") ? "33" : "30") : (dt.equals("2026-01-06") ? "10" : "20");
            if(code.equals("BANK1")) pre="20"; if(code.equals("MED1") && dt.equals("2026-01-07")) pre="10.5";
            out.add(m("code",code,"trade_date",d(dt),"close",new BigDecimal(close),"pre_close",new BigDecimal(pre),"trade_status","NORMAL"));
        }
        for(String code:List.of("IT1","IT2")) for(String dt:List.of("2026-01-05","2026-01-06","2026-01-07")){
            out.add(m("code",code,"trade_date",d(dt),"close",new BigDecimal("20"),"pre_close",new BigDecimal("20"),"trade_status","NORMAL"));
        }
        return out;
    }
    private static BrinsonAttributionRepository repo(String mode){
        BrinsonAttributionRepository repo=mock(BrinsonAttributionRepository.class);
        when(repo.findAccount("A")).thenReturn(m("initial_cash",100000,"cash_total",99000));
        when(repo.firstFillDate("A")).thenReturn(LocalDate.parse("2026-01-05"));
        when(repo.lastFillDate("A")).thenReturn(LocalDate.parse("2026-01-07"));
        when(repo.tradingDates(any(),any())).thenReturn(List.of(LocalDate.parse("2026-01-05"),LocalDate.parse("2026-01-06"),LocalDate.parse("2026-01-07")));
        when(repo.industryMembers()).thenReturn(members("MED1","SW21-MED","BANK1","SW21-BANK"));
        when(repo.industryMembersMedSemi()).thenReturn(members("MED1","SW21-MED","SEMI1","SW21-SEMI"));
        when(repo.industryMembersItService()).thenReturn(members("IT1","SW21-IT-SERV","IT2","SW21-IT-SERV"));
        when(repo.membershipAsOf()).thenReturn(LocalDate.parse("2026-12-30"));
        when(repo.listFills(eq("A"),any())).thenReturn(List.of(m("trade_date",d("2026-01-05"),"code","MED1","side","BUY","qty","100","amount","1000","commission","0","stamp_duty","0","transfer_fee","0")));
        when(repo.dailyBars(anyCollection(),any(),any())).thenReturn(bars());
        return repo;
    }

    @Test
    @SuppressWarnings("unchecked")
    void newMedSemiBenchmarkWeightsAndMembersAreUsed() {
        BrinsonAttributionService svc=new BrinsonAttributionService(repo("new"));
        Map<String,Object> out=svc.evaluate("A","2026-01-05","2026-01-07",BrinsonAttributionService.BENCHMARK_INTERNAL_EW_MED_SEMI_50_50);
        assertEquals("OK",out.get("status"));
        Map<String,Object> bench=(Map<String,Object>)out.get("benchmark");
        assertEquals("INTERNAL_EW_MED_SEMI_50_50",bench.get("benchmarkCode"));
        assertEquals(Map.of("SW21-MED",new BigDecimal("0.5"),"SW21-SEMI",new BigDecimal("0.5")),bench.get("benchmarkWeights"));
        assertEquals(2,((Number)bench.get("benchmarkMemberCount")).intValue());
        assertTrue(((List<String>)out.get("warnings")).contains("BENCHMARK_INTERNAL_NOT_OFFICIAL: INTERNAL_EW_MED_SEMI_50_50 是内部政策基准，不是官方或可交易指数"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void itServicesBenchmarkUsesOnlySnapshotMembersAnd100PercentWeight() {
        BrinsonAttributionService svc = new BrinsonAttributionService(repo("new"));
        Map<String,Object> out = svc.evaluate("A","2026-01-05","2026-01-07",BrinsonAttributionService.BENCHMARK_INTERNAL_EW_IT_SERV_100);
        assertEquals("OK", out.get("status"));
        Map<String,Object> bench = (Map<String,Object>) out.get("benchmark");
        assertEquals("INTERNAL_EW_IT_SERV_100", bench.get("benchmarkCode"));
        assertTrue(String.valueOf(bench.get("benchmarkName")).contains("IT服务"));
        Map<String,Object> weights = (Map<String,Object>) bench.get("benchmarkWeights");
        assertEquals(1, weights.size());
        assertEquals(0, new BigDecimal("1").compareTo((BigDecimal) weights.get("SW21-IT-SERV")));
        assertEquals(2, ((Number) bench.get("benchmarkMemberCount")).intValue());
        assertEquals("IND-SW2021-20261229-da8ab1b1", bench.get("membershipSnapshotId"));
        List<String> warnings = (List<String>) out.get("warnings");
        assertTrue(warnings.stream().anyMatch(w -> w.startsWith("BENCHMARK_WEIGHTS_FIXED_IT_SERV_100")));
        assertTrue(warnings.stream().anyMatch(w -> w.startsWith("INDUSTRY_MEMBERSHIP_STATIC_IT_SERVICES")));
        assertFalse(warnings.stream().anyMatch(w -> w.contains("50_50")));
    }

    @Test
    @SuppressWarnings("unchecked")
    void defaultOldBenchmarkRemainsMedBank50_50() {
        BrinsonAttributionService svc=new BrinsonAttributionService(repo("old"));
        Map<String,Object> out=svc.evaluate("A","2026-01-05","2026-01-07");
        assertEquals("OK",out.get("status"));
        Map<String,Object> bench=(Map<String,Object>)out.get("benchmark");
        assertEquals("INTERNAL_EW_50_50",bench.get("benchmarkCode"));
        assertEquals(Map.of("SW21-MED",new BigDecimal("0.5"),"SW21-BANK",new BigDecimal("0.5")),bench.get("benchmarkWeights"));
        assertEquals(2,((Number)bench.get("benchmarkMemberCount")).intValue());
    }

    @Test
    @SuppressWarnings("unchecked")
    void fromDateBeforeFirstFillClampsToFirstFillAndMatchesExplicitRange() {
        BrinsonAttributionService svc = new BrinsonAttributionService(repo("new"));
        Map<String,Object> explicit = svc.evaluate("A","2026-01-05","2026-01-07",BrinsonAttributionService.BENCHMARK_INTERNAL_EW_MED_SEMI_50_50);
        Map<String,Object> clamped = svc.evaluate("A","2026-01-01","2026-01-07",BrinsonAttributionService.BENCHMARK_INTERNAL_EW_MED_SEMI_50_50);

        assertEquals("OK", clamped.get("status"));
        assertEquals("2026-01-05", clamped.get("fromDate"));
        assertEquals("2026-01-01", clamped.get("requestedFromDate"));
        assertEquals(true, clamped.get("fromDateClamped"));
        assertTrue(String.valueOf(clamped.get("fromDateClampNote")).contains("首笔成交日"));
        assertTrue(((List<String>) clamped.get("warnings")).contains("FROM_DATE_CLAMPED_TO_FIRST_FILL"));
        assertFalse(((List<String>) explicit.get("warnings")).contains("FROM_DATE_CLAMPED_TO_FIRST_FILL"));
        assertEquals(explicit.get("summary"), clamped.get("summary"));
        assertEquals(explicit.get("daily"), clamped.get("daily"));
        assertEquals(explicit.get("usedDays"), clamped.get("usedDays"));
    }
}
