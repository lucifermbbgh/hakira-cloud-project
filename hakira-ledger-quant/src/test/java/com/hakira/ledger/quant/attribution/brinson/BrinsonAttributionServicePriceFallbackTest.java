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
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class BrinsonAttributionServicePriceFallbackTest {
    private static Map<String,Object> m(Object...kv){Map<String,Object>x=new LinkedHashMap<>();for(int i=0;i<kv.length;i+=2)x.put(String.valueOf(kv[i]),kv[i+1]);return x;}
    private static Date d(String s){return Date.valueOf(s);}
    private static void bar(List<Map<String,Object>> out,String code,String date,String close,String preClose){
        out.add(m("code",code,"trade_date",d(date),"close",new BigDecimal(close),"pre_close",preClose==null?null:new BigDecimal(preClose),"trade_status","NORMAL"));
    }
    private static BrinsonAttributionRepository repo(String scenario){
        BrinsonAttributionRepository repo=mock(BrinsonAttributionRepository.class);
        when(repo.findAccount("A")).thenReturn(m("initial_cash",100000,"cash_total",99000));
        when(repo.firstFillDate("A")).thenReturn(LocalDate.parse("2026-01-05"));
        when(repo.lastFillDate("A")).thenReturn(LocalDate.parse("2026-01-07"));
        when(repo.tradingDates(any(),any())).thenReturn(List.of(LocalDate.parse("2026-01-05"),LocalDate.parse("2026-01-06"),LocalDate.parse("2026-01-07")));
        when(repo.industryMembersMedSemi()).thenReturn(List.of(m("code","MED1","industryCode","SW21-MED"),m("code","MED2","industryCode","SW21-MED"),m("code","SEMI1","industryCode","SW21-SEMI")));
        when(repo.membershipAsOf()).thenReturn(LocalDate.parse("2026-12-30"));
        when(repo.listFills(eq("A"),any())).thenReturn(List.of(m("trade_date",d("2026-01-05"),"code","MED1","side","BUY","qty","100","amount","1000","commission","0","stamp_duty","0","transfer_fee","0")));
        List<Map<String,Object>> bs=new ArrayList<>();
        bar(bs,"MED1","2026-01-05","10","10");
        bar(bs,"MED2","2026-01-05","20","20");
        bar(bs,"SEMI1","2026-01-05","30","30");
        if (scenario.equals("missingBar")) {
            // MED1 has no bar on 1/6: held value must use last close; MED2 remains to make MED benchmark non-empty.
            bar(bs,"MED2","2026-01-06","20.4","20");
            bar(bs,"SEMI1","2026-01-06","33","30");
            bar(bs,"MED1","2026-01-07","10.5","10.5");
            bar(bs,"MED2","2026-01-07","20.4","20.4");
            bar(bs,"SEMI1","2026-01-07","33","33");
        } else {
            // MED1 has a close but NULL pre_close on 1/6. It must use 1/5 close (10), not the future 1/7 close (999).
            bar(bs,"MED1","2026-01-06","10.5",null);
            bar(bs,"MED2","2026-01-06","20.4","20");
            bar(bs,"SEMI1","2026-01-06","33","30");
            bar(bs,"MED1","2026-01-07","999","999");
            bar(bs,"MED2","2026-01-07","999","999");
            bar(bs,"SEMI1","2026-01-07","999","999");
        }
        when(repo.dailyBars(anyCollection(),any(),any())).thenReturn(bs);
        return repo;
    }

    @Test
    @SuppressWarnings("unchecked")
    void newBenchmarkCarriesForwardMissingBarForHeldStock() {
        Map<String,Object> out=new BrinsonAttributionService(repo("missingBar")).evaluate("A","2026-01-05","2026-01-07",BrinsonAttributionService.BENCHMARK_INTERNAL_EW_MED_SEMI_50_50);
        assertEquals("OK",out.get("status"));
        assertEquals(2,((Number)((Map<String,Object>)out.get("summary")).get("usedDays")).intValue());
        Map<String,Object> dq=(Map<String,Object>)out.get("dataQuality");
        assertEquals(1,((Number)dq.get("carriedForwardCloseCount")).intValue());
        assertTrue(((List<String>)out.get("warnings")).contains("SUSPENDED_CLOSE_CARRIED_FORWARD"));
        assertEquals("2026-01-06", ((Map<String,Object>)((List<?>)out.get("daily")).get(0)).get("tradeDate"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void newBenchmarkUsesOnlyPriorCloseWhenPreCloseIsNull() {
        Map<String,Object> out=new BrinsonAttributionService(repo("nullPreClose")).evaluate("A","2026-01-05","2026-01-07",BrinsonAttributionService.BENCHMARK_INTERNAL_EW_MED_SEMI_50_50);
        assertEquals("OK",out.get("status"));
        assertEquals(2,((Number)((Map<String,Object>)out.get("summary")).get("usedDays")).intValue());
        Map<String,Object> dq=(Map<String,Object>)out.get("dataQuality");
        assertEquals(1,((Number)dq.get("preCloseFallbackCount")).intValue());
        assertTrue(((List<String>)out.get("warnings")).contains("PRE_CLOSE_FALLBACK_PRIOR_CLOSE"));
        Map<String,Object> firstDay=(Map<String,Object>)((List<?>)out.get("daily")).get(0);
        assertEquals("2026-01-06",firstDay.get("tradeDate"));
        assertEquals(0.0005,((BigDecimal)firstDay.get("portfolioReturn")).doubleValue(),0.000001);
    }
}
