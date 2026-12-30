package com.hakira.ledger.quant.human.posttrade;

import com.hakira.ledger.quant.attribution.brinson.BrinsonAttributionService;
import com.hakira.ledger.quant.evaluation.v2.EvaluationV2Service;
import com.hakira.ledger.quant.tca.TcaService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class HumanPostTradeServiceTest {
    private static Map<String,Object> m(Object... kv) {
        Map<String,Object> x = new LinkedHashMap<>();
        for (int i=0; i<kv.length; i+=2) x.put(String.valueOf(kv[i]), kv[i+1]);
        return x;
    }
    private static Map<String,Object> metricMap() {
        return m("sampleDays",21,"twr",-0.00157104,"annualizedReturn",-0.0186904311,"annualizedVolatility",0.0079543741,
                "sharpeRatio",-2.3680652962,"sortinoRatio",-3.4192498371,"calmarRatio",-5.0699501312,
                "maxDrawdown",0.0036865118,"maxDrawdownDurationDays",17,"benchmarkTwr",-0.0491721597,
                "excessReturn",0.0476011197,"annualizedExcessReturn",0.4352718131,"trackingErrorAnnualized",0.0783273244,
                "informationRatio",7.4415528064);
    }
    private static Map<String,Object> evaluation() {
        return m("standard","EVAL_STD_V2","schemaVersion","r3-eval-v2-portfolio-v1","status","OK","fromDate","2026-12-01","toDate","2026-12-29",
                "asOfDate","2026-12-29","metrics",metricMap(),
                "dataQuality",m("cashReconciles",true,"priceMissingCount",0,"benchmarkMissingCount",0,"fillCount",603),
                "warnings",List.of("RISK_FREE_RATE_ZERO_ASSUMED"));
    }
    private static Map<String,Object> brinson() {
        List<Map<String,Object>> sec = new ArrayList<>();
        sec.add(m("industryCode","SW21-MED","industryName","医药","allocationEffect",0.0037011183,"selectionEffect",0.0391394328,
                "interactionEffect",-0.0370644715,"totalEffect",0.0057760796,"averagePortfolioWeight",0.0180079275,"averageBenchmarkWeight",0.5));
        sec.add(m("industryCode","SW21-BANK","industryName","银行","allocationEffect",-0.0041153764,"selectionEffect",-0.0030962382,
                "interactionEffect",0.0022637174,"totalEffect",-0.0049478972,"averagePortfolioWeight",0.0486460473,"averageBenchmarkWeight",0.5));
        sec.add(m("industryCode","CASH","industryName","现金","allocationEffect",-0.0078814668,"selectionEffect",0.0,
                "interactionEffect",0.0,"totalEffect",-0.0078814668,"averagePortfolioWeight",0.9333460252,"averageBenchmarkWeight",0.0));
        return m("standard","BRINSON_ATTRIBUTION_V1","status","OK","requestedFromDate","2026-12-01","usedFromDate","2026-12-02","usedToDate","2026-12-29",
                "benchmark",m("benchmarkName","内部医药/银行 50/50 行业等权政策基准","official",false),
                "summary",m("usedDays",20,"portfolioReturnCompounded",0.0008432574,"benchmarkReturnCompounded",0.0077310416,
                        "excessReturnCompounded",-0.0068877842,"allocationEffect",-0.0082957248,"selectionEffect",0.0360431945,
                        "interactionEffect",-0.0348007541,"totalEffect",-0.0070532844,"linkingGap",0.0001655002),
                "sectors",sec,
                "dataQuality",m("daysUsed",20,"daysRequested",21),
                "warnings",List.of("BENCHMARK_INTERNAL_NOT_OFFICIAL: 内部政策基准", "BRINSON_RETURNS_GROSS_OF_FEES: 毛收益"));
    }
    private static Map<String,Object> tca() {
        List<Map<String,Object>> pol = new ArrayList<>();
        pol.add(m("policy","NEXT_OPEN","orderCount",434,"filledOrderCount",434,"cancelledOrderCount",0,"orderFillRate",1.0,
                "quantityFillRate",1.0,"feeAmount",2324.53,"comparableOrderCount",434,"qtyWeightedAverageSlippageBps",0.0));
        pol.add(m("policy","INTRADAY_BF","orderCount",137,"filledOrderCount",137,"cancelledOrderCount",0,"orderFillRate",1.0,
                "quantityFillRate",1.0,"feeAmount",739.76,"comparableOrderCount",0,"qtyWeightedAverageSlippageBps",null));
        pol.add(m("policy","UNCLASSIFIED_POLICY","orderCount",23,"filledOrderCount",12,"cancelledOrderCount",11,"orderFillRate",0.52173913,
                "quantityFillRate",0.75555556,"feeAmount",87.7,"comparableOrderCount",0,"qtyWeightedAverageSlippageBps",null));
        return m("standard","TCA_V1","status","OK","fromDate","2026-12-01","toDate","2026-12-29","asOfDate","2026-12-29",
                "overview",m("orderCount",594,"filledOrderCount",583,"cancelledOrderCount",11,"orderFillRate",0.98148148,
                        "quantityFillRate",0.99495413,"feeAmount",3151.99,"buyPlanFillRate",1.0,"turnoverRate",1.20019332,
                        "qtyWeightedAverageSlippageBps",0.0),
                "slippage",m("comparableOrderCount",434,"qtyWeightedAverageSlippageBps",0.0),
                "byPolicy",pol,"warnings",List.of("INTRADAY_BF_NO_INDEPENDENT_BENCHMARK","CURRENT_ORDER_STATUS_NOT_RECONSTRUCTED_HISTORICALLY"));
    }
    private JdbcTemplate jdbc() {
        JdbcTemplate j = mock(JdbcTemplate.class);
        when(j.queryForList(anyString())).thenAnswer(inv -> {
            String sql = inv.getArgument(0);
            if (sql.contains("FROM quant_factor_validation WHERE")) return List.of(
                    m("validation_id","VL-1","metric_code","FB_WIN_RATE_20D","date_from","2026-12-07","date_to","2026-12-29","sample_status","INSUFFICIENT","status","SUCCESS"),
                    m("validation_id","VL-2","metric_code","FB_NET_PNL_20D","date_from","2026-12-07","date_to","2026-12-29","sample_status","INSUFFICIENT","status","SUCCESS"),
                    m("validation_id","VL-3","metric_code","FB_LOSS_STREAK","date_from","2026-12-07","date_to","2026-12-29","sample_status","INSUFFICIENT","status","SUCCESS"));
            if (sql.contains("FROM quant_factor_panel WHERE")) return List.of(
                    m("metric_code","FB_WIN_RATE_20D","trade_day_count",17,"universe_size",5214,"row_count",88638,"ok_count",425,"missing_count",88213,"coverage_ratio",0.0048),
                    m("metric_code","FB_NET_PNL_20D","trade_day_count",17,"universe_size",5214,"row_count",88638,"ok_count",425,"missing_count",88213,"coverage_ratio",0.0048),
                    m("metric_code","FB_LOSS_STREAK","trade_day_count",17,"universe_size",5214,"row_count",88638,"ok_count",425,"missing_count",88213,"coverage_ratio",0.0048));
            throw new AssertionError("unexpected sql: " + sql);
        });
        when(j.queryForList(anyString(), any(Object[].class))).thenAnswer(inv -> {
            String sql = inv.getArgument(0);
            if (sql.contains("quant_factor_validation_horizon")) return List.of(
                    m("validation_id","VL-1","horizon_days",5,"n_dates",9,"n_obs",215,"mean_rank_ic",0.1513785,"rank_icir",0.4161643,"sample_status","ADEQUATE"),
                    m("validation_id","VL-1","horizon_days",20,"n_dates",0,"n_obs",0,"mean_rank_ic",null,"rank_icir",null,"sample_status","INSUFFICIENT"),
                    m("validation_id","VL-2","horizon_days",5,"n_dates",9,"n_obs",215,"mean_rank_ic",-0.17047274,"rank_icir",-0.46509047,"sample_status","ADEQUATE"),
                    m("validation_id","VL-3","horizon_days",5,"n_dates",9,"n_obs",215,"mean_rank_ic",-0.19188403,"rank_icir",-0.76311822,"sample_status","ADEQUATE"));
            throw new AssertionError("unexpected sql: " + sql);
        });
        return j;
    }
    private Map<String,Object> call() {
        EvaluationV2Service ev = mock(EvaluationV2Service.class);
        BrinsonAttributionService br = mock(BrinsonAttributionService.class);
        TcaService tc = mock(TcaService.class);
        when(ev.evaluate(anyString(), any(), any(), anyString(), any())).thenReturn(evaluation());
        when(br.evaluate(anyString(), any(), any(), any())).thenReturn(brinson());
        when(tc.summary(anyString(), any(), any(), any())).thenReturn(tca());
        HumanPostTradeService service = new HumanPostTradeService(ev, br, tc, jdbc());
        return service.view("SIM-QTEST-01", "2026-12-01", "2026-12-29");
    }

    @Test
    void responseHasFourQuestionBlocksAndChineseValues() {
        Map<String,Object> x = call();
        assertEquals("human-posttrade-v1", x.get("schemaVersion"));
        assertEquals("post", x.get("stage"));
        assertEquals("2026-12-01", x.get("fromDate"));
        assertEquals("2026-12-29", x.get("asOfDate"));
        assertTrue(x.containsKey("performance") && x.containsKey("attribution") && x.containsKey("execution") && x.containsKey("experience"));
        assertTrue(String.valueOf(x.get("headline")).contains("时间加权收益"));
        Map<String,Object> exp = (Map<String,Object>)x.get("experience");
        assertEquals("证据不足", exp.get("statusText"));
        assertEquals(3, ((List<?>)exp.get("details")).size());
        assertTrue(String.valueOf(exp.get("headline")).contains("不用于"));
        assertEquals(Boolean.FALSE, exp.get("usableForDecision"));
    }

    @Test
    void defaultPublicTextContainsNoInternalVocabularyAndKeepsRawInTechnicalDetails() {
        Map<String,Object> x = call();
        Map<String,Object> withoutTech = new LinkedHashMap<>(x); withoutTech.remove("technicalDetails");
        String text = String.valueOf(withoutTech);
        assertFalse(text.contains("EVAL_STD_V2"));
        assertFalse(text.contains("INTRADAY_BF"));
        assertFalse(text.contains("NO_FORWARD_WINDOW"));
        assertFalse(text.contains("allocation"));
        assertFalse(text.contains("INSUFFICIENT"));
        assertFalse(text.contains("v2"));
        assertTrue(String.valueOf(x.get("technicalDetails")).contains("EVAL_STD_V2"));
    }

    @Test
    void performanceValuesAreFormattedFromTheExistingEvaluationNotRecalculated() {
        Map<String,Object> perf = (Map<String,Object>)call().get("performance");
        List<Map<String,Object>> metrics = (List<Map<String,Object>>)perf.get("metrics");
        Map<String,Object> twr = metrics.stream().filter(y -> "时间加权收益".equals(y.get("label"))).findFirst().orElseThrow();
        assertEquals("-0.1571%", twr.get("value"));
        assertEquals("EV-1", twr.get("evidenceRef"));
        assertTrue(String.valueOf(perf.get("headline")).contains("-0.16%"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void screenshotRangeBeforeFirstFillIsAcceptedAndShowsClampedStartWarning() {
        EvaluationV2Service ev = mock(EvaluationV2Service.class);
        BrinsonAttributionService br = mock(BrinsonAttributionService.class);
        TcaService tc = mock(TcaService.class);
        Map<String,Object> clampedEval = new LinkedHashMap<>(evaluation());
        clampedEval.put("fromDate", "2026-01-05");
        clampedEval.put("toDate", "2026-12-30");
        clampedEval.put("asOfDate", "2026-12-30");
        clampedEval.put("warnings", List.of("RISK_FREE_RATE_ZERO_ASSUMED", "FROM_DATE_CLAMPED_TO_FIRST_FILL"));
        when(ev.evaluate(anyString(), any(), any(), anyString(), any())).thenReturn(clampedEval);
        when(br.evaluate(anyString(), any(), any(), any())).thenReturn(brinson());
        when(tc.summary(anyString(), any(), any(), any())).thenReturn(tca());

        Map<String,Object> out = new HumanPostTradeService(ev, br, tc, jdbc())
                .view("SIM-QTEST-01", "2026-01-01", "2026-12-30");

        assertEquals("2026-01-05", out.get("fromDate"));
        assertEquals("2026-12-30", out.get("toDate"));
        assertTrue(String.valueOf(out.get("warnings")).contains("评价开始日早于首笔成交日"));
        assertFalse(String.valueOf(out).contains("EVAL_V2"));
    }

    @Test
    void noBenchmarkDefaultsToMedSemiButExplicitOldBenchmarkStillPassesThrough() {
        EvaluationV2Service ev = mock(EvaluationV2Service.class);
        BrinsonAttributionService br = mock(BrinsonAttributionService.class);
        TcaService tc = mock(TcaService.class);
        when(ev.evaluate(anyString(), any(), any(), anyString(), any())).thenReturn(evaluation());
        when(br.evaluate(anyString(), any(), any(), any())).thenReturn(brinson());
        when(tc.summary(anyString(), any(), any(), any())).thenReturn(tca());
        HumanPostTradeService service = new HumanPostTradeService(ev, br, tc, jdbc());

        service.view("SIM-QTEST-01", "2026-12-01", "2026-12-29");
        service.view("SIM-QTEST-01", "2026-12-01", "2026-12-29", BrinsonAttributionService.BENCHMARK_INTERNAL_EW_50_50);

        ArgumentCaptor<String> benchmark = ArgumentCaptor.forClass(String.class);
        verify(br, times(2)).evaluate(anyString(), any(), any(), benchmark.capture());
        assertEquals(List.of(BrinsonAttributionService.BENCHMARK_INTERNAL_EW_MED_SEMI_50_50,
                BrinsonAttributionService.BENCHMARK_INTERNAL_EW_50_50), benchmark.getAllValues());
    }

    @Test
    void simQtest03NoBenchmarkDefaultsToItServicesWhileExplicitOldStillPassesThrough() {
        EvaluationV2Service ev = mock(EvaluationV2Service.class);
        BrinsonAttributionService br = mock(BrinsonAttributionService.class);
        TcaService tc = mock(TcaService.class);
        when(ev.evaluate(anyString(), any(), any(), anyString(), any())).thenReturn(evaluation());
        when(br.evaluate(anyString(), any(), any(), any())).thenReturn(brinson());
        when(tc.summary(anyString(), any(), any(), any())).thenReturn(tca());
        HumanPostTradeService service = new HumanPostTradeService(ev, br, tc, jdbc());

        service.view("SIM-QTEST-03", "2026-12-01", "2026-12-29");
        service.view("SIM-QTEST-03", "2026-12-01", "2026-12-29", BrinsonAttributionService.BENCHMARK_INTERNAL_EW_50_50);

        ArgumentCaptor<String> benchmark = ArgumentCaptor.forClass(String.class);
        verify(br, times(2)).evaluate(anyString(), any(), any(), benchmark.capture());
        assertEquals(List.of(BrinsonAttributionService.BENCHMARK_INTERNAL_EW_IT_SERV_100,
                BrinsonAttributionService.BENCHMARK_INTERNAL_EW_50_50), benchmark.getAllValues());
    }
}
