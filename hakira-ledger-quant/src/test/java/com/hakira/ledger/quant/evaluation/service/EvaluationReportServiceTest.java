package com.hakira.ledger.quant.evaluation.service;

import com.hakira.common.exception.BizException;
import com.hakira.ledger.quant.SurefireWarmupBase;
import com.hakira.ledger.quant.evaluation.EvaluationFixtures;
import com.hakira.ledger.quant.evaluation.mapper.EvaluationRepository;
import com.hakira.ledger.quant.evaluation.model.EvaluationSample;
import com.hakira.ledger.quant.research.mapper.ResearchAuditRepository;
import com.hakira.ledger.quant.research.r2.support.R2WriteGuard;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class EvaluationReportServiceTest extends SurefireWarmupBase {
    @Mock EvaluationRepository repo;
    @Mock R2WriteGuard writeGuard;
    @Mock ResearchAuditRepository audit;
    private final EvaluationSampleBuilder sampleBuilder = new EvaluationSampleBuilder();
    private final EvaluationMetricsCalculator metricsCalculator = new EvaluationMetricsCalculator();
    private final EvaluationVerdictResolver verdictResolver = new EvaluationVerdictResolver();
    private final EvaluationComparisonCalculator comparisonCalculator = new EvaluationComparisonCalculator(metricsCalculator);
    private final Clock clock = Clock.fixed(Instant.parse("2026-01-25T02:00:00Z"), ZoneId.of("Asia/Shanghai"));
    private EvaluationReportService service;
    private final AtomicReference<Map<String, Object>> savedRow = new AtomicReference<>();
    private Map<String, Object> d1, snap, o1, f1, rv, item;

    @BeforeEach
    void setUp() {
        service = new EvaluationReportService(repo, sampleBuilder, metricsCalculator, verdictResolver,
                comparisonCalculator, writeGuard, audit, clock);
        when(writeGuard.withNaturalKeyLock(anyString(), anyString(), any()))
                .thenAnswer(inv -> ((Supplier<?>) inv.getArgument(2)).get());
        when(repo.findExperiment(anyString())).thenReturn(null);
        when(repo.findEvaluationByExperimentAndHash(anyString(), anyString())).thenReturn(null);
        when(repo.findEvaluationByRequestId(anyString())).thenReturn(null);
        when(repo.findEvaluation(anyString())).thenReturn(null);
        when(repo.calendarIsOpen(any())).thenReturn(1);
        when(repo.nextTradingDay(any())).thenAnswer(inv -> EvaluationFixtures.nextTradingDay(inv.getArgument(0)));
        when(repo.listOrderCancelTimes(any(), any())).thenReturn(new LinkedHashMap<>());
        when(repo.listExecutedAtByTradeDate(any())).thenReturn(new LinkedHashMap<>());
        when(repo.insertSamples(anyList())).thenAnswer(inv -> ((List<?>) inv.getArgument(0)).size());
        when(repo.insertReport(anyMap())).thenAnswer(inv -> { savedRow.set(inv.getArgument(0)); return 1; });
        stubHappyData(EvaluationFixtures.experimentRow());
    }

    private void stubHappyData(Map<String, Object> exp) {
        when(repo.findExperiment(String.valueOf(exp.get("experiment_id")))).thenReturn(exp);
        d1 = EvaluationFixtures.decision("D1", "2026-01-07", "RULE");
        snap = EvaluationFixtures.snapshot("2026-01-07 20:00:00"); snap.put("decision_id", "D1");
        o1 = EvaluationFixtures.order("O1", "D1", "BUY", "2026-01-07", "2026-01-08", "2026-01-07 20:05:00",
                "2026-01-08 10:00:00", "FILLED", 100, 100);
        f1 = EvaluationFixtures.fill("F1", "O1", "D1", "2026-01-08", "2026-01-08 09:30:00", 100);
        rv = EvaluationFixtures.review("R1", "D1", "2026-01-15"); rv.put("decision_id", "D1");
        item = EvaluationFixtures.map("decision_id", "D1", "code", "600000");
        when(repo.listLinkedDecisions(String.valueOf(exp.get("experiment_id")))).thenReturn(new ArrayList<>(List.of(d1)));
        when(repo.listSnapshots(anyList())).thenReturn(new ArrayList<>(List.of(snap)));
        when(repo.listOrders(anyList())).thenReturn(new ArrayList<>(List.of(o1)));
        when(repo.listFills(anyList())).thenReturn(new ArrayList<>(List.of(f1)));
        when(repo.listReviews(anyList())).thenReturn(new ArrayList<>(List.of(rv)));
        when(repo.listAudits(anyList())).thenReturn(new ArrayList<>());
        when(repo.listDecisionItems(anyList())).thenReturn(new ArrayList<>(List.of(item)));
        when(repo.listUniverseCodes("US-T1")).thenReturn(new ArrayList<>(List.of("600000")));
    }

    private Map<String, Object> body(String exp, String asOf, String requestId) {
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("experimentId", exp); b.put("asOfDate", asOf);
        if (requestId != null) b.put("requestId", requestId);
        return b;
    }

    private void assertBad(Map<String, Object> body, String code) {
        BizException e = assertThrows(BizException.class, () -> service.generate(body, "alice"));
        assertTrue(e.getMessage().contains(code), "expected " + code + " got " + e.getMessage());
    }

    @Test
    void generateBuildsExploratoryReportRowsAndAudit() {
        Map<String, Object> d = service.generate(body("EXP-TEST-1", "2026-01-20", null), "alice");
        assertEquals("EXPLORATORY", d.get("conclusionLevel"));
        assertEquals("INSUFFICIENT_SAMPLE", d.get("sampleStatus"));
        assertNull(d.get("verdict"));
        assertEquals(Boolean.FALSE, d.get("reused"));
        assertTrue(String.valueOf(d.get("reportId")).startsWith("EV-20260120-"));
        assertEquals(64, String.valueOf(d.get("reportHash")).length());
        assertEquals(64, String.valueOf(d.get("sampleDigest")).length());
        assertEquals("alice", d.get("generatedBy"));
        assertEquals("2026-01-25T10:00:00.000+08:00", d.get("generatedAt"));
        assertTrue(((List<?>) d.get("blockingReasons")).contains("INSUFFICIENT_SAMPLE"));
        assertTrue(String.valueOf(d.get("markdown")).contains("PHASE3-09 评估报告"));
        Map<String, Object> counts = castMap(d.get("counts"));
        assertEquals(1, counts.get("sampleCount"));
        assertEquals(1, counts.get("formalSampleCount"));
        assertEquals(0, counts.get("nonFormalCount"));
        Map<String, Object> metrics = castMap(d.get("metrics"));
        Map<String, Object> obs = castMap(metrics.get("observations"));
        assertEquals(15, obs.size());
        assertEquals(1, obs.get("netReturn"));
        assertEquals(0, obs.get("excessReturn")); // benchmark unresolved → excess observations 0

        Map<String, Object> row = savedRow.get();
        assertEquals(d.get("reportHash"), row.get("report_hash"));
        assertNotNull(row.get("payload_json"));
        assertNotNull(row.get("counts_json"));
        ArgumentCaptor<List<Map<String, Object>>> sc = ArgumentCaptor.forClass(List.class);
        verify(repo).insertSamples(sc.capture());
        assertEquals(1, sc.getValue().size());
        assertEquals("D1", sc.getValue().get(0).get("decision_id"));
        assertEquals(1, sc.getValue().get(0).get("in_metric"));
        assertEquals(1, sc.getValue().get(0).get("formal_eligible"));
        verify(audit).insertAudit(eq("QUANT_EVALUATION_REPORT_CREATE"), eq("alice"), eq("EVALUATION_REPORT"),
                eq(String.valueOf(d.get("reportId"))), anyString());
        verify(repo, times(1)).insertReport(anyMap());
    }

    @Test
    void sameDataReusesExistingReportByHash() {
        Map<String, Object> first = service.generate(body("EXP-TEST-1", "2026-01-20", null), "alice");
        when(repo.findEvaluationByExperimentAndHash(anyString(), anyString())).thenAnswer(inv -> savedRow.get());
        Map<String, Object> second = service.generate(body("EXP-TEST-1", "2026-01-20", null), "bob");
        assertEquals(first.get("reportId"), second.get("reportId"));
        assertEquals(Boolean.TRUE, second.get("reused"));
        assertEquals("alice", second.get("generatedBy"));
        verify(repo, times(1)).insertReport(anyMap());
        verify(repo, times(1)).insertSamples(anyList());
        verify(audit, times(1)).insertAudit(anyString(), anyString(), anyString(), anyString(), anyString());
    }

    @Test
    void requestIdIsIdempotentAndConflictsOnDifferentBody() {
        Map<String, Object> first = service.generate(body("EXP-TEST-1", "2026-01-20", "rq-1"), "alice");
        when(repo.findEvaluationByRequestId("rq-1")).thenAnswer(inv -> savedRow.get());
        Map<String, Object> second = service.generate(body("EXP-TEST-1", "2026-01-20", "rq-1"), "alice");
        assertEquals(first.get("reportId"), second.get("reportId"));
        assertEquals(Boolean.TRUE, second.get("reused"));
        verify(repo, times(1)).insertReport(anyMap());
        BizException e = assertThrows(BizException.class,
                () -> service.generate(body("EXP-TEST-1", "2026-01-19", "rq-1"), "alice"));
        assertTrue(e.getMessage().contains("REQUEST_ID_CONFLICT"), e.getMessage());
    }

    @Test
    void validationErrorsAndCodes() {
        Map<String, Object> bad = body("EXP-TEST-1", "2026-01-20", null);
        bad.put("xxx", 1);
        assertBad(bad, "INVALID_EVALUATION_REQUEST");
        assertBad(body("EXP-TEST-1", "2026-13-40", null), "INVALID_AS_OF_DATE");
        assertBad(body("EXP-TEST-1", "2026-01-26", null), "AS_OF_IN_FUTURE");
        when(repo.calendarIsOpen(LocalDate.of(2026, 1, 19))).thenReturn(0);
        assertBad(body("EXP-TEST-1", "2026-01-19", null), "AS_OF_NOT_TRADING_DAY");
        when(repo.calendarIsOpen(LocalDate.of(2026, 1, 5))).thenReturn(1);
        assertBad(body("EXP-TEST-1", "2026-01-05", null), "AS_OF_BEFORE_REGISTRATION");
        Map<String, Object> exp2 = EvaluationFixtures.experimentRow();
        exp2.put("registered_at", "2026-01-02 10:00:00");
        when(repo.findExperiment("EXP-TEST-1")).thenReturn(exp2);
        when(repo.calendarIsOpen(LocalDate.of(2026, 1, 3))).thenReturn(1);
        assertBad(body("EXP-TEST-1", "2026-01-03", null), "AS_OF_BEFORE_WINDOW_START");
        // calendar coverage
        when(repo.findExperiment("EXP-TEST-1")).thenReturn(EvaluationFixtures.experimentRow());
        when(repo.nextTradingDay(LocalDate.of(2026, 1, 20))).thenReturn(null);
        assertBad(body("EXP-TEST-1", "2026-01-20", null), "CALENDAR_NOT_COVERED");
        assertBad(body("EXP-NOT-FOUND", "2026-01-20", null), "EXPERIMENT_NOT_FOUND");
        Map<String, Object> draft = EvaluationFixtures.experimentRow(); draft.put("status", "DRAFT");
        when(repo.findExperiment("EXP-TEST-1")).thenReturn(draft);
        assertBad(body("EXP-TEST-1", "2026-01-20", null), "EXPERIMENT_NOT_REGISTERED");
    }

    @Test
    void formalEndToEndPathWithBenchmarkAndOneSample() {
        Map<String, Object> exp = EvaluationFixtures.experimentRow();
        exp.put("primary_metric", "NET_RETURN"); exp.put("min_samples", 1);
        when(repo.findExperiment("EXP-TEST-1")).thenReturn(exp);
        when(repo.findBenchmark("IDX-000300")).thenReturn(EvaluationFixtures.map(
                "benchmark_code", "IDX-000300", "benchmark_type", "INDEX", "index_code", "000300",
                "method_version", "INDEX_CLOSE_V1", "status", "ACTIVE"));
        Map<LocalDate, BigDecimal> closes = new LinkedHashMap<>();
        closes.put(LocalDate.parse("2026-01-07"), new BigDecimal("1000"));
        closes.put(LocalDate.parse("2026-01-15"), new BigDecimal("1010"));
        when(repo.indexCloses(eq("000300"), any())).thenReturn(closes);

        Map<String, Object> d = service.generate(body("EXP-TEST-1", "2026-01-20", null), "alice");
        assertEquals("FORMAL", d.get("conclusionLevel"));
        assertEquals("READY", d.get("sampleStatus"));
        assertEquals("CRITERIA_MET", d.get("verdict"));
        assertTrue(((List<?>) d.get("blockingReasons")).isEmpty());
        assertEquals("NET_RETURN", d.get("primaryMetric"));
        assertEquals(0, new BigDecimal("0.018000").compareTo((BigDecimal) d.get("primaryMetricValue")));
        assertEquals(1, d.get("primaryMetricN"));
        Map<String, Object> metrics = castMap(d.get("metrics"));
        // benchmark re-computed with default 000300 → 1010/1000 - 1 = 0.01
        assertEquals(new BigDecimal("0.010000"), metrics.get("benchmarkReturn"));
        Map<String, Object> cmp = castMap(d.get("comparison"));
        assertEquals("INSUFFICIENT", cmp.get("status")); // no MANUAL samples; comparison is descriptive only
        // defaulted benchmark warning still present when benchmark_json is null
        assertTrue(((List<?>) d.get("warnings")).stream().anyMatch(w -> "BENCHMARK_DEFAULTED_000300".equals(castMap(w).get("code"))));
    }

    @Test
    void getAndExportAndSamplesWork() {
        Map<String, Object> d = service.generate(body("EXP-TEST-1", "2026-01-20", null), "alice");
        String rid = String.valueOf(d.get("reportId"));
        when(repo.findEvaluation(rid)).thenReturn(savedRow.get());
        Map<String, Object> got = service.get(rid);
        assertEquals(rid, got.get("reportId"));
        assertEquals(d.get("reportHash"), got.get("reportHash"));
        var md = service.export(rid, "markdown");
        assertTrue(md.content.contains("PHASE3-09 评估报告"));
        assertEquals("evaluation-" + rid + ".md", md.filename);
        var js = service.export(rid, "json");
        assertTrue(js.content.startsWith("{"));
        assertEquals("evaluation-" + rid + ".json", js.filename);
        BizException e = assertThrows(BizException.class, () -> service.export(rid, "csv"));
        assertTrue(e.getMessage().contains("INVALID_EXPORT_FORMAT"));
        assertThrows(BizException.class, () -> service.get("EV-NOT-FOUND"));

        Map<String, Object> sampleRow = new LinkedHashMap<>();
        sampleRow.put("decision_id", "D1"); sampleRow.put("decision_date", "2026-01-07");
        sampleRow.put("account_id", "ACC-T"); sampleRow.put("source", "RULE"); sampleRow.put("disposition", "REVIEWED");
        sampleRow.put("disposition_reason", "REVIEW_EXISTS"); sampleRow.put("excluded", 0);
        sampleRow.put("exclusion_reasons_json", "[]"); sampleRow.put("formal_eligible", 1);
        sampleRow.put("formal_reasons_json", "[]"); sampleRow.put("in_formal_sample", 1); sampleRow.put("in_metric", 1);
        sampleRow.put("review_id", "R1"); sampleRow.put("review_date", "2026-01-15");
        sampleRow.put("net_return", new BigDecimal("0.018000")); sampleRow.put("total_budget", new BigDecimal("20000.00"));
        when(repo.listSamples(eq(rid), isNull(), isNull(), isNull(), isNull(), isNull(), isNull(), anyInt(), anyInt()))
                .thenReturn(new ArrayList<>(List.of(sampleRow)));
        when(repo.countSamples(eq(rid), isNull(), isNull(), isNull(), isNull(), isNull(), isNull())).thenReturn(1L);
        Map<String, Object> page = service.samples(rid, null, null, null, null, null, null, null, null);
        assertEquals(1L, page.get("total"));
        List<?> items = (List<?>) page.get("items");
        assertEquals(1, items.size());
        Map<String, Object> sv = castMap(items.get(0));
        assertEquals("D1", sv.get("decisionId"));
        assertEquals("REVIEWED", sv.get("disposition"));
        assertEquals(Boolean.TRUE, sv.get("inMetric"));
        assertEquals(Boolean.FALSE, sv.get("excluded"));
    }

    @Test
    void duplicateKeyWithDifferentRequestIdFallsBackToHash() {
        Map<String, Object> first = service.generate(body("EXP-TEST-1", "2026-01-20", "rq-A"), "alice");
        when(repo.findEvaluationByRequestId("rq-B")).thenReturn(null);
        when(repo.findEvaluationByExperimentAndHash(anyString(), anyString())).thenReturn(null, savedRow.get());
        doThrow(new DuplicateKeyException("dup")).when(repo).insertReport(anyMap());
        Map<String, Object> second = service.generate(body("EXP-TEST-1", "2026-01-20", "rq-B"), "alice");
        assertEquals(first.get("reportId"), second.get("reportId"));
        assertEquals(Boolean.TRUE, second.get("reused"));
        verify(repo, times(2)).insertReport(anyMap());
        verify(repo, times(1)).insertSamples(anyList());
    }

    @Test
    void duplicateKeyWithoutRequestIdFallsBackToHash() {
        Map<String, Object> first = service.generate(body("EXP-TEST-1", "2026-01-20", null), "alice");
        when(repo.findEvaluationByExperimentAndHash(anyString(), anyString())).thenReturn(null, savedRow.get());
        doThrow(new DuplicateKeyException("dup")).when(repo).insertReport(anyMap());
        Map<String, Object> second = service.generate(body("EXP-TEST-1", "2026-01-20", null), "alice");
        assertEquals(first.get("reportId"), second.get("reportId"));
        assertEquals(Boolean.TRUE, second.get("reused"));
        verify(repo, times(2)).insertReport(anyMap());
    }

    @Test
    void duplicateKeyWithNoReadableWinnerIsInvariantError() {
        service.generate(body("EXP-TEST-1", "2026-01-20", null), "alice");
        when(repo.findEvaluationByExperimentAndHash(anyString(), anyString())).thenReturn(null);
        doThrow(new DuplicateKeyException("dup")).when(repo).insertReport(anyMap());
        BizException e = assertThrows(BizException.class,
                () -> service.generate(body("EXP-TEST-1", "2026-01-20", null), "alice"));
        assertTrue(e.getMessage().contains("EVALUATION_INVARIANT_VIOLATION"), e.getMessage());
    }

    @Test
    void sameCodeWarningMergesCountAndKeepsDetail() {
        Map<String, Object> exp = EvaluationFixtures.experimentRow();
        exp.put("warnings_json", "[{\"code\":\"EXCLUDED_SAMPLES_PRESENT\",\"count\":2,\"detail\":\"exp-detail\"}]");
        when(repo.findExperiment("EXP-TEST-1")).thenReturn(exp);
        d1.put("backfill", 1);
        Map<String, Object> detail = service.generate(body("EXP-TEST-1", "2026-01-20", null), "alice");
        List<?> ws = (List<?>) detail.get("warnings");
        int occurrences = 0;
        Map<String, Object> merged = null;
        for (Object o : ws) {
            Map<String, Object> wm = castMap(o);
            if ("EXCLUDED_SAMPLES_PRESENT".equals(wm.get("code"))) { occurrences++; merged = wm; }
        }
        assertEquals(1, occurrences);
        assertNotNull(merged);
        assertEquals(3, ((Number) merged.get("count")).intValue());
        assertEquals("exp-detail", merged.get("detail"));
    }

    @Test
    void detailHasAllR3ContractKeysAndObservationKeys() {
        Map<String, Object> d = service.generate(body("EXP-TEST-1", "2026-01-20", null), "alice");
        for (String k : List.of("reportId", "reportHash", "schemaVersion", "ruleVersion", "experimentId",
                "experimentDefinitionHash", "experiment", "asOfDate", "windowClosed", "conclusionLevel", "sampleStatus",
                "verdict", "verdictReason", "blockingReasons", "primaryMetric", "successCriteria", "minSamples",
                "primaryMetricValue", "primaryMetricN", "counts", "metrics", "comparison", "stopping", "warnings",
                "limitations", "refs", "sampleDigest", "disclaimer", "generatedBy", "generatedAt", "markdown", "reused")) {
            assertTrue(d.containsKey(k), "missing detail key " + k);
        }
        Map<String, Object> counts = castMap(d.get("counts"));
        for (String k : List.of("linkedCount", "frameCount", "pendingDueCount", "notConfirmedCount", "sampleCount",
                "excludedCount", "excludedByReason", "afterExclusionCount", "nonFormalCount", "nonFormalByReason",
                "formalSampleCount", "reviewedCount", "openCount", "noTradeCount", "cancelledCount", "outOfFrameCount",
                "dispositionReasonCounts", "orderOutcomes")) {
            assertTrue(counts.containsKey(k), "missing counts key " + k);
        }
        Map<String, Object> metrics = castMap(d.get("metrics"));
        assertEquals("EVAL_STD_V1", metrics.get("definitionsVersion"));
        assertEquals("REVIEWED_CYCLES", metrics.get("scope"));
        Map<String, Object> obs = castMap(metrics.get("observations"));
        for (String k : List.of("netReturn", "benchmarkReturn", "excessReturn", "winRate", "profitFactor",
                "maxDrawdown", "avgMae", "avgMfe", "fees", "turnover", "feeRatio", "totalNetPnl", "avgNetPnl",
                "stdNetReturn", "stdExcessReturn")) {
            assertTrue(obs.containsKey(k), "missing observations key " + k);
        }
        Map<String, Object> cmp = castMap(d.get("comparison"));
        for (String k : List.of("comparisonVersion", "status", "comparable", "reasons", "excludedFromComparison",
                "checks", "groups", "pairing", "notes")) {
            assertTrue(cmp.containsKey(k), "missing comparison key " + k);
        }
        Map<String, Object> groups = castMap(cmp.get("groups"));
        for (String g : List.of("RULE", "MANUAL")) {
            Map<String, Object> gm = castMap(groups.get(g));
            for (String k : List.of("counts", "sampleCount", "reviewedCount", "formalSampleCount",
                    "comparisonEligibleCount", "deviationCount", "metrics")) {
                assertTrue(gm.containsKey(k), "missing group key " + g + "." + k);
            }
            assertTrue(castMap(gm.get("counts")).keySet().containsAll(counts.keySet()), "group counts must mirror");
        }
        Map<String, Object> stopping = castMap(d.get("stopping"));
        for (String k : List.of("stopAfterDate", "effectiveWindowEnd", "windowClosed", "stopIfDrawdownExceeds",
                "stopIfLossStreak", "fired", "triggered", "maxDrawdown", "observedLossStreak")) {
            assertTrue(stopping.containsKey(k), "missing stopping key " + k);
        }
        Map<String, Object> refs = castMap(d.get("refs"));
        for (String k : List.of("experimentId", "definitionHash", "datasetVersionId", "universeSnapshotId",
                "strategyVersionId", "backtestRunId", "benchmarkCode", "benchmarkMethodVersion",
                "benchmarkIndexCode", "universeSnapshotItemCount")) {
            assertTrue(refs.containsKey(k), "missing refs key " + k);
        }
        for (Object w : (List<?>) d.get("warnings")) assertTrue(castMap(w).containsKey("code"));
        assertEquals(64, String.valueOf(d.get("reportHash")).length());
        assertEquals(64, String.valueOf(d.get("sampleDigest")).length());
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> castMap(Object o) { return (Map<String, Object>) o; }
}
