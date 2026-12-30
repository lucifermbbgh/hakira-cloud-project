package com.hakira.ledger.quant.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hakira.ledger.quant.mapper.QuantDailyExitMapper;
import com.hakira.ledger.quant.mapper.QuantExitDecisionMapper;
import com.hakira.ledger.quant.mapper.QuantMetricMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class QuantDailyExitServiceTest {
    @Mock private QuantDailyExitMapper dailyMapper;
    @Mock private QuantExitDecisionMapper exitMapper;
    @Mock private QuantMetricMapper metricMapper;
    private QuantDailyExitService service;
    private static final LocalDate DATE = LocalDate.of(2026, 1, 6);

    private static Map<String,Object> m(Object... kv) {
        Map<String,Object> x = new LinkedHashMap<>();
        for (int i=0;i<kv.length;i+=2) x.put((String)kv[i], kv[i+1]);
        return x;
    }

    @BeforeEach
    void setUp() {
        service = new QuantDailyExitService(dailyMapper, exitMapper, metricMapper, new ObjectMapper());
        when(exitMapper.selectById("EXD-1")).thenReturn(m(
                "exitDecisionId","EXD-1","parentDecisionId","QD-1","accountId","SIM-QTEST-01",
                "decisionDate",DATE,"status","CONFIRMED",
                "policyJson","{\"takeProfitNetPct\":0.005,\"stopLossPct\":0.03,\"timeExit\":\"T+1_CLOSE\"}"));
        when(exitMapper.listItems("EXD-1")).thenReturn(new ArrayList<>(List.of(m(
                "code","600285","name","羚锐制药","heldQty",1000,"availableQty",1000,
                "buyAmount",new BigDecimal("10000.00"),"buyFees",BigDecimal.ZERO,"avgCost",new BigDecimal("10.0"),"action","HOLD"))));
        when(metricMapper.selectBars(any(), any(), any())).thenReturn(List.of(m(
                "code","600285","tradeDate",DATE,"open",new BigDecimal("10.00"),"high",new BigDecimal("10.50"),
                "low",new BigDecimal("9.95"),"close",new BigDecimal("10.20"),
                "amount",new BigDecimal("100000"),"volume",1000000L,"tradeStatus","NORMAL")));
    }

    @Test
    void evaluatePersistsRawBasedDailyOutcome() {
        AtomicReference<Map<String,Object>> savedRun = new AtomicReference<>();
        List<Map<String,Object>> savedItems = new ArrayList<>();
        when(dailyMapper.findByExitDecision("EXD-1")).thenReturn(null);
        doAnswer(inv -> { savedRun.set(new LinkedHashMap<>(inv.getArgument(0))); return 1; }).when(dailyMapper).insertRun(any());
        doAnswer(inv -> { savedItems.add(new LinkedHashMap<>(inv.getArgument(0))); return 1; }).when(dailyMapper).insertItem(any());
        when(dailyMapper.selectRun(anyString())).thenAnswer(inv -> new LinkedHashMap<>(savedRun.get()));
        when(dailyMapper.listItems(anyString())).thenAnswer(inv -> new ArrayList<>(savedItems));

        Map<String,Object> out = service.evaluate(new LinkedHashMap<>(Map.of("exitDecisionId","EXD-1")), "tester");
        Map<String,Object> run = (Map<String,Object>) out.get("run");
        List<Map<String,Object>> items = (List<Map<String,Object>>) out.get("items");
        assertEquals("DONE", run.get("status")); assertEquals("SIM-QTEST-01", run.get("accountId"));
        assertEquals(1, items.size());
        assertEquals("DAILY_TAKE_PROFIT", items.get(0).get("outcome"));
        assertEquals(new BigDecimal("10.0601"), new BigDecimal(String.valueOf(items.get(0).get("simFillPrice"))));
        assertEquals(1000, ((Number)items.get(0).get("simFillQty")).intValue());
        assertEquals("2026-01-06", String.valueOf(run.get("tradeDate")));
        assertEquals("RAW_EXECUTION_PRICE", ((Map<?,?>)run.get("summary")).get("priceBasis"));
        Map<?,?> detail = (Map<?,?>)items.get(0).get("detail");
        assertEquals("RAW_EXECUTION_PRICE", detail.get("priceBasis"));
        assertEquals(10.0, ((Number)detail.get("rawOpen")).doubleValue());
        verify(metricMapper, never()).selectAdjustFactors(any());
        verify(dailyMapper).insertRun(any());
        verify(dailyMapper, times(1)).insertItem(any());
        assertEquals(1, savedItems.size());
    }

    @Test
    void evaluateIsIdempotentByExitDecision() {
        Map<String,Object> existing = m("runId","DXR-EXISTING");
        when(dailyMapper.findByExitDecision("EXD-1")).thenReturn(existing);
        when(dailyMapper.selectRun("DXR-EXISTING")).thenReturn(m(
                "runId","DXR-EXISTING","exitDecisionId","EXD-1","status","DONE","tradeDate",DATE));
        when(dailyMapper.listItems("DXR-EXISTING")).thenReturn(new ArrayList<>());
        Map<String,Object> out = service.evaluate(new LinkedHashMap<>(Map.of("exitDecisionId","EXD-1")), "tester");
        assertEquals("DXR-EXISTING", ((Map<?,?>)out.get("run")).get("runId"));
        verify(dailyMapper, never()).insertRun(any());
        verify(dailyMapper, never()).insertItem(any());
    }

    @Test
    void nonHoldOpenActionIsSkippedNotTriggeredAgain() {
        when(dailyMapper.findByExitDecision("EXD-1")).thenReturn(null);
        when(exitMapper.listItems("EXD-1")).thenReturn(List.of(m(
                "code","600285","name","羚锐制药","heldQty",1000,"availableQty",1000,
                "buyAmount",new BigDecimal("10000.00"),"buyFees",BigDecimal.ZERO,"avgCost",new BigDecimal("10.0"),"action","SELL")));
        AtomicReference<Map<String,Object>> savedRun = new AtomicReference<>();
        List<Map<String,Object>> savedItems = new ArrayList<>();
        doAnswer(inv -> { savedRun.set(new LinkedHashMap<>(inv.getArgument(0))); return 1; }).when(dailyMapper).insertRun(any());
        doAnswer(inv -> { savedItems.add(new LinkedHashMap<>(inv.getArgument(0))); return 1; }).when(dailyMapper).insertItem(any());
        when(dailyMapper.selectRun(anyString())).thenAnswer(inv -> new LinkedHashMap<>(savedRun.get()));
        when(dailyMapper.listItems(anyString())).thenAnswer(inv -> new ArrayList<>(savedItems));
        Map<String,Object> out = service.evaluate(new LinkedHashMap<>(Map.of("exitDecisionId","EXD-1")), "tester");
        Map<String,Object> it = ((List<Map<String,Object>>)out.get("items")).get(0);
        assertEquals("SKIPPED_OPEN_ACTION_SELL", it.get("outcome"));
        assertEquals(0, ((Number)it.get("simFillQty")).intValue());
    }

    @Test
    void allowsPhase318SecondRoundAccount03() {
        when(exitMapper.selectById("EXD-03")).thenReturn(m(
                "exitDecisionId","EXD-03","parentDecisionId","QD-03","accountId","SIM-QTEST-03",
                "decisionDate",DATE,"status","CONFIRMED","policyJson","{}"));
        when(dailyMapper.findByExitDecision("EXD-03")).thenReturn(m("runId","DXR-EXISTING-03"));
        when(dailyMapper.selectRun("DXR-EXISTING-03")).thenReturn(m(
                "runId","DXR-EXISTING-03","exitDecisionId","EXD-03","accountId","SIM-QTEST-03",
                "status","DONE","tradeDate",DATE));
        when(dailyMapper.listItems("DXR-EXISTING-03")).thenReturn(new ArrayList<>());
        Map<String,Object> out = service.evaluate(new LinkedHashMap<>(Map.of("exitDecisionId","EXD-03")), "tester");
        assertEquals("SIM-QTEST-03", ((Map<?,?>)out.get("run")).get("accountId"));
    }

    @Test
    void stillRejectsUnauthorized04And05() {
        for (String denied : List.of("SIM-QTEST-04", "SIM-QTEST-05")) {
            String exid = "EXD-" + denied;
            when(exitMapper.selectById(exid)).thenReturn(m(
                    "exitDecisionId", exid, "parentDecisionId", "QD-DENIED", "accountId", denied,
                    "decisionDate", DATE, "status", "CONFIRMED", "policyJson", "{}"));
            assertThrows(com.hakira.common.exception.BizException.class,
                    () -> service.evaluate(new LinkedHashMap<>(Map.of("exitDecisionId", exid)), "tester"));
            verify(dailyMapper, never()).insertRun(any());
        }
    }

    @Test
    void rejectsLegacyAccountToProtectRawPriceLedgers() {
        when(exitMapper.selectById("EXD-OLD")).thenReturn(m(
                "exitDecisionId","EXD-OLD","parentDecisionId","QD-OLD","accountId","SIM-QTEST-02",
                "decisionDate",DATE,"status","CONFIRMED","policyJson","{}"));
        assertThrows(com.hakira.common.exception.BizException.class,
                () -> service.evaluate(new LinkedHashMap<>(Map.of("exitDecisionId","EXD-OLD")), "tester"));
        verify(dailyMapper, never()).insertRun(any());
    }
}
