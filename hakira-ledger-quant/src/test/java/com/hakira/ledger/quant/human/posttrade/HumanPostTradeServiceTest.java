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
                "opening",m("date","2025-12-31","equity",100000.0),
                "closing",m("equity",98429.0,"cash",45000.0,"positionValue",53429.0),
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
    @SuppressWarnings("unchecked")
    void summaryNarrativeIsOrderedStructuredAndCoversAllReturnedMetricDetails() {
        Map<String,Object> x = call();
        Map<String,Object> n = (Map<String,Object>) x.get("summaryNarrative");
        assertNotNull(n);
        assertEquals("阶段交易评价·完整总结", n.get("title"));
        assertEquals("2026-12-29", n.get("asOfDate"));
        assertEquals(6, n.get("sectionCount"));
        String coverage = String.valueOf(n.get("coverage"));
        assertTrue(coverage.contains("覆盖组合表现 13 项"));
        assertTrue(coverage.contains("行业归因 7 项及 3 个归因板块"));
        assertTrue(coverage.contains("执行质量 6 项及 3 类执行方式"));
        assertTrue(coverage.contains("反馈经验 3 项"));
        assertFalse(String.valueOf(n).contains("。。"));

        List<Map<String,Object>> secs = (List<Map<String,Object>>) n.get("sections");
        assertEquals(6, secs.size());
        assertEquals(List.of("scope","performance","attribution","execution","experience","warnings"),
                secs.stream().map(s -> s.get("key")).toList());
        assertEquals(List.of("一、评价范围与数据质量","二、这段时间表现","三、钱从哪里来","四、执行质量","五、哪些交易经验可用","六、口径提醒与限制"),
                secs.stream().map(s -> s.get("title")).toList());
        for (Map<String,Object> s : secs) {
            assertFalse(String.valueOf(s.get("text")).isBlank());
            assertFalse(((List<?>)s.get("bullets")).isEmpty());
        }
        assertTrue(String.valueOf(secs.get(0).get("text")).contains("100,000.00"));
        assertTrue(String.valueOf(secs.get(0).get("text")).contains("98,429.00"));

        Map<String,Object> perf = (Map<String,Object>) x.get("performance");
        List<Map<String,Object>> perfMetrics = (List<Map<String,Object>>) perf.get("metrics");
        List<String> perfBullets = (List<String>) secs.get(1).get("bullets");
        assertEquals(perfMetrics.size(), perfBullets.size());
        for (Map<String,Object> m : perfMetrics) assertTrue(perfBullets.stream().anyMatch(s -> s.contains(String.valueOf(m.get("label")) + "：" + m.get("value"))));

        Map<String,Object> attr = (Map<String,Object>)x.get("attribution");
        List<String> attrBullets = (List<String>) secs.get(2).get("bullets");
        for (Map<String,Object> m : (List<Map<String,Object>>)attr.get("metrics")) assertTrue(attrBullets.stream().anyMatch(s -> s.contains(String.valueOf(m.get("label")) + "：" + m.get("value"))));
        for (Map<String,Object> s : (List<Map<String,Object>>)attr.get("sectors")) {
            assertTrue(attrBullets.stream().anyMatch(b -> b.startsWith(String.valueOf(s.get("name")) + "：") && b.contains(String.valueOf(s.get("averagePortfolioWeight"))) && b.contains(String.valueOf(s.get("totalContribution")))));
        }
        assertTrue(attrBullets.stream().anyMatch(s -> s.contains(String.valueOf(attr.get("benchmarkText")))));
        assertTrue(attrBullets.stream().anyMatch(s -> s.contains(String.valueOf(attr.get("coverageText")))));

        Map<String,Object> exec = (Map<String,Object>)x.get("execution");
        List<String> execBullets = (List<String>) secs.get(3).get("bullets");
        for (Map<String,Object> m : (List<Map<String,Object>>)exec.get("metrics")) assertTrue(execBullets.stream().anyMatch(s -> s.contains(String.valueOf(m.get("label")) + "：" + m.get("value"))));
        for (Map<String,Object> p : (List<Map<String,Object>>)exec.get("policySummaries")) assertTrue(execBullets.stream().anyMatch(s -> s.startsWith(String.valueOf(p.get("label")) + "：") && s.contains(String.valueOf(p.get("slippageText")))));
        assertTrue(execBullets.stream().anyMatch(s -> s.contains(String.valueOf(exec.get("note")))));

        List<Map<String,Object>> expDetails = (List<Map<String,Object>>)((Map<String,Object>)x.get("experience")).get("details");
        List<String> expBullets = (List<String>) secs.get(4).get("bullets");
        assertEquals(expDetails.size(), expBullets.size());
        for (Map<String,Object> d : expDetails) {
            assertTrue(expBullets.stream().anyMatch(s -> s.contains(String.valueOf(d.get("label"))) && s.contains(String.valueOf(d.get("statusText"))) && s.contains(String.valueOf(d.get("coverageText")))));
        }

        List<Map<String,Object>> w = (List<Map<String,Object>>) x.get("warnings");
        List<String> warnBullets = (List<String>) secs.get(5).get("bullets");
        assertEquals(w.size(), warnBullets.size());
        for (Map<String,Object> one : w) assertTrue(warnBullets.stream().anyMatch(s -> s.contains(String.valueOf(one.get("text")))));
    }

    @Test
    @SuppressWarnings("unchecked")
    void summaryNarrativeExplainsMissingBenchmarkAndNullCashReconcileWithoutFakingNumbers() {
        EvaluationV2Service ev = mock(EvaluationV2Service.class);
        BrinsonAttributionService br = mock(BrinsonAttributionService.class);
        TcaService tc = mock(TcaService.class);
        Map<String,Object> missing = new LinkedHashMap<>(evaluation());
        Map<String,Object> metrics = new LinkedHashMap<>((Map<String,Object>) missing.get("metrics"));
        metrics.put("benchmarkTwr", null); metrics.put("excessReturn", null); metrics.put("annualizedExcessReturn", null);
        metrics.put("trackingErrorAnnualized", null); metrics.put("informationRatio", null); metrics.put("sampleDays", 242);
        missing.put("metrics", metrics);
        Map<String,Object> dq = new LinkedHashMap<>((Map<String,Object>) missing.get("dataQuality"));
        dq.put("benchmarkMissingCount", 1); dq.put("cashReconciles", null); dq.put("carriedForwardCloseCount", 11); dq.put("sampleDays", 242);
        missing.put("dataQuality", dq); missing.put("sampleDays", 242);
        missing.put("warnings", List.of("BENCHMARK_DAYS_MISSING_1", "BENCHMARK_RETURNS_INCOMPLETE"));
        when(ev.evaluate(anyString(), any(), any(), anyString(), any())).thenReturn(missing);
        when(br.evaluate(anyString(), any(), any(), any())).thenReturn(brinson());
        when(tc.summary(anyString(), any(), any(), any())).thenReturn(tca());

        Map<String,Object> x = new HumanPostTradeService(ev, br, tc, jdbc()).view("SIM-QTEST-01", "2026-01-05", "2026-12-31");
        Map<String,Object> perf = (Map<String,Object>) x.get("performance");
        assertTrue(String.valueOf(perf.get("headline")).contains("暂无数据"));
        assertTrue(String.valueOf(perf.get("headline")).contains("无法比较基准"));
        assertTrue(String.valueOf(perf.get("dataQualityText")).contains("暂无数据"));
        assertFalse(String.valueOf(perf.get("dataQualityText")).contains("存在差异"));
        String all = String.valueOf(x.get("summaryNarrative"));
        assertTrue(all.contains("基准缺失：1 条"));
        assertTrue(all.contains("基准数据不完整"));
        assertTrue(all.contains("现金重建对账：暂无数据"));
        assertFalse(all.contains("存在差异"));
        assertTrue(String.valueOf(x.get("warnings")).contains("基准有 1 个交易日缺行情"));
        assertTrue(String.valueOf(x.get("warnings")).contains("基准日收益不完整"));
        List<Map<String,Object>> ns = (List<Map<String,Object>>)((Map<String,Object>)x.get("summaryNarrative")).get("sections");
        assertTrue(String.valueOf(ns.get(1).get("bullets")).contains("暂无数据"));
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
