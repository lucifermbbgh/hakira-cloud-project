package com.hakira.ledger.quant.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hakira.ledger.quant.SurefireWarmupBase;
import com.hakira.common.exception.BizException;
import com.hakira.ledger.quant.mapper.BigDataQueryMapper;
import com.hakira.ledger.quant.security.QuantPermission;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** PHASE3-02 B0: quant BigDataQueryService 只读查询语义（limit/stale/不存在 1000/日期与 JSON 适配）。 */
class BigDataQueryServiceTest extends SurefireWarmupBase {

    private BigDataQueryMapper mapper;
    private BigDataQueryService service;

    @BeforeEach
    void setUp() {
        mapper = mock(BigDataQueryMapper.class);
        service = new BigDataQueryService(mapper, new ObjectMapper());
    }

    private static Map<String, Object> row(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]);
        return m;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> firstItem(Map<String, Object> data) {
        return ((List<Map<String, Object>>) data.get("items")).get(0);
    }

    @Test
    void clampLimitDefaultsAndBounds() {
        assertEquals(20, BigDataQueryService.clampLimit(null));
        assertEquals(1, BigDataQueryService.clampLimit(0));
        assertEquals(1, BigDataQueryService.clampLimit(-5));
        assertEquals(100, BigDataQueryService.clampLimit(500));
        assertEquals(30, BigDataQueryService.clampLimit(30));
    }

    @Test
    void quantViewRequired() {
        assertDoesNotThrow(() -> QuantPermission.require("QUANT_VIEW,QUANT_MANAGE", "QUANT_VIEW"));
        BizException ex = assertThrows(BizException.class, () -> QuantPermission.require("QUANT_MANAGE", "QUANT_VIEW"));
        assertTrue(ex.getMessage().contains("QUANT_VIEW"));
        assertEquals("1000", ex.getErrorCode());
        assertThrows(BizException.class, () -> QuantPermission.require(null, "QUANT_VIEW"));
    }

    @Test
    void streamRunsClampsLimitMapsStaleAndNormalizesRow() {
        when(mapper.streamRuns("STREAM_INGEST_NORMALIZE", "running", 100)).thenReturn(List.of(row(
                "run_id", "SJR-1",
                "status", "RUNNING",
                "is_stale", 1,
                "late_arrival", 1,
                "is_replay", 0,
                "rn", 1L,
                "heartbeat_at", Timestamp.valueOf("2026-12-28 18:00:00.0"))));
        when(mapper.countStreamRuns("STREAM_INGEST_NORMALIZE", "running")).thenReturn(7L);

        Map<String, Object> data = service.streamRuns("STREAM_INGEST_NORMALIZE", "running", 500);

        assertEquals(100, data.get("limit"));
        assertEquals(7L, data.get("total"));
        Map<String, Object> item = firstItem(data);
        assertEquals("SJR-1", item.get("runId"));
        assertEquals("RUNNING", item.get("status"));
        assertEquals(Boolean.TRUE, item.get("stale"));
        assertEquals(Boolean.TRUE, item.get("lateArrival"));
        assertEquals(Boolean.FALSE, item.get("isReplay"));
        assertEquals("2026-12-28T18:00:00.000", item.get("heartbeatAt"));
        assertFalse(item.containsKey("isStale"));
        assertFalse(item.containsKey("is_stale"));
        assertFalse(item.containsKey("rn"));
        verify(mapper).streamRuns("STREAM_INGEST_NORMALIZE", "running", 100);
        verify(mapper).countStreamRuns("STREAM_INGEST_NORMALIZE", "running");
    }

    @Test
    void streamRunsDefaultsLimitTo20WhenMissing() {
        when(mapper.streamRuns(null, null, 20)).thenReturn(List.of());
        when(mapper.countStreamRuns(null, null)).thenReturn(0L);

        Map<String, Object> data = service.streamRuns(null, null, null);

        assertEquals(20, data.get("limit"));
        assertEquals(0L, data.get("total"));
        verify(mapper).streamRuns(null, null, 20);
        verify(mapper).countStreamRuns(null, null);
    }

    @Test
    void streamJobsCamelCasesAndMapsStaleZeroToFalse() {
        when(mapper.streamJobs()).thenReturn(List.of(row(
                "job_code", "STREAM_INGEST_NORMALIZE",
                "run_id", "SJR-1",
                "is_stale", 0)));

        List<Map<String, Object>> jobs = service.streamJobs();

        assertEquals(1, jobs.size());
        Map<String, Object> job = jobs.get(0);
        assertEquals("STREAM_INGEST_NORMALIZE", job.get("jobCode"));
        assertEquals("SJR-1", job.get("runId"));
        assertEquals(Boolean.FALSE, job.get("stale"));
        assertFalse(job.containsKey("isStale"));
        verify(mapper).streamJobs();
    }

    @Test
    void streamRunDetailFormatsDbTimesAndParsesJsonColumns() {
        when(mapper.streamRun("SJR-1")).thenReturn(row(
                "run_id", "SJR-1",
                "trade_date", Date.valueOf("2026-12-28"),
                "started_at", Timestamp.valueOf("2026-12-28 09:00:00.5"),
                "finished_at", LocalDateTime.parse("2026-12-28T09:05:00.050"),
                "input_from_offsets", "{\"trade-events\":[{\"partition\":0,\"offset\":1}]}",
                "input_to_offsets", "[{\"partition\":0,\"offset\":2}]",
                "committed_offsets", "null",
                "metrics_json", "{\"rowCount\":3}",
                "rn", 1L));

        Map<String, Object> out = service.streamRunDetail("SJR-1");

        assertEquals("2026-12-28T09:00:00.500", out.get("startedAt"));
        assertEquals("2026-12-28T09:05:00.050", out.get("finishedAt"));
        assertEquals("2026-12-28", out.get("tradeDate"));
        assertEquals(Map.of("trade-events", List.of(Map.of("partition", 0, "offset", 1))), out.get("inputFromOffsets"));
        assertEquals(List.of(Map.of("partition", 0, "offset", 2)), out.get("inputToOffsets"));
        assertEquals("null", out.get("committedOffsets"), "非 JSON 文本原样保留");
        assertEquals(Map.of("rowCount", 3), out.get("metrics"));
        assertFalse(out.containsKey("metricsJson"));
        assertFalse(out.containsKey("rn"));
    }

    @Test
    void invalidJsonTextIsKeptAsIs() {
        when(mapper.streamRun("SJR-bad")).thenReturn(row("metrics_json", "{not-json"));

        Map<String, Object> out = service.streamRunDetail("SJR-bad");

        assertEquals("{not-json", out.get("metrics"));
    }

    @Test
    void missingRunEventSnapshotPipelineThrowBizError1000() {
        when(mapper.streamRun("missing")).thenReturn(null);
        when(mapper.streamEvent("missing")).thenReturn(null);
        when(mapper.snapshot("missing")).thenReturn(null);
        when(mapper.pipelineRun("missing")).thenReturn(null);

        BizException run = assertThrows(BizException.class, () -> service.streamRunDetail("missing"));
        assertEquals("1000", run.getErrorCode());
        assertTrue(run.getMessage().contains("运行记录不存在: missing"));

        BizException event = assertThrows(BizException.class, () -> service.streamEventDetail("missing"));
        assertEquals("1000", event.getErrorCode());
        assertTrue(event.getMessage().contains("事件不存在: missing"));

        BizException snapshot = assertThrows(BizException.class, () -> service.snapshotDetail("missing"));
        assertEquals("1000", snapshot.getErrorCode());
        assertTrue(snapshot.getMessage().contains("快照不存在: missing"));

        BizException pipeline = assertThrows(BizException.class, () -> service.pipelineRunDetail("missing"));
        assertEquals("1000", pipeline.getErrorCode());
        assertTrue(pipeline.getMessage().contains("流水线运行不存在: missing"));
    }

    @Test
    void streamEventDetailParsesDataJsonAndAddsLineage() {
        when(mapper.streamEvent("E-1")).thenReturn(row(
                "event_id", "E-1",
                "data_json", "{\"code\":\"600036\"}",
                "raw_payload_hash", "h1"));
        when(mapper.lineage("EVENT", "E-1")).thenReturn(List.of(row("lineage_id", 7L, "target_id", "E-1")));

        Map<String, Object> out = service.streamEventDetail("E-1");

        assertEquals("E-1", out.get("eventId"));
        assertEquals(Map.of("code", "600036"), out.get("data"));
        assertFalse(out.containsKey("dataJson"));
        assertEquals(1, ((List<?>) out.get("lineage")).size());
        verify(mapper).lineage("EVENT", "E-1");
    }

    @Test
    void snapshotDetailParsesSourceRefsJsonAndLineage() {
        when(mapper.snapshot("SNP-1")).thenReturn(row(
                "snapshot_id", "SNP-1",
                "source_refs_json", "{\"table\":\"stream_event_record\"}",
                "as_of", Timestamp.valueOf("2026-12-28 18:00:00.0")));
        when(mapper.lineage("SNAPSHOT", "SNP-1")).thenReturn(List.of(row("lineage_id", 1L, "target_id", "SNP-1")));

        Map<String, Object> out = service.snapshotDetail("SNP-1");

        assertEquals("SNP-1", out.get("snapshotId"));
        assertEquals("2026-12-28T18:00:00.000", out.get("asOf"));
        assertEquals(Map.of("table", "stream_event_record"), out.get("sourceRefsJson"));
        assertEquals(1, ((List<?>) out.get("lineage")).size());
        verify(mapper).lineage("SNAPSHOT", "SNP-1");
    }

    @Test
    @SuppressWarnings("unchecked")
    void pipelineRunDetailAddsAttemptsParsesMetricsAndSnapshotIds() {
        when(mapper.pipelineRun("QPR-1")).thenReturn(row("run_id", "QPR-1", "attempt", 2, "status", "FAILED"));
        when(mapper.pipelineAttempts("QPR-1")).thenReturn(List.of(
                row("attempt_id", "QPA-1", "metrics_json", "{\"rowCount\":3}", "input_snapshot_ids", "[]"),
                row("attempt_id", "QPA-2", "metrics_json", null, "input_snapshot_ids", "[\"SNP-1\"]")));

        Map<String, Object> out = service.pipelineRunDetail("QPR-1");

        assertEquals("QPR-1", out.get("runId"));
        List<Map<String, Object>> attempts = (List<Map<String, Object>>) out.get("attempts");
        assertEquals(2, attempts.size());
        assertEquals(Map.of("rowCount", 3), attempts.get(0).get("metrics"));
        assertEquals(List.of(), attempts.get(0).get("inputSnapshotIds"));
        assertFalse(attempts.get(0).containsKey("metricsJson"));
        assertEquals(List.of("SNP-1"), attempts.get(1).get("inputSnapshotIds"));
        verify(mapper).pipelineAttempts("QPR-1");
    }

    @Test
    void dlqDefaultsToOpenAndClampsLimit() {
        when(mapper.dlq("OPEN", 20)).thenReturn(List.of(row("dlq_id", 1L, "status", "OPEN")));
        when(mapper.countDlq("OPEN")).thenReturn(1L);

        Map<String, Object> data = service.dlqList(null, null);
        assertEquals(20, data.get("limit"));
        assertEquals(1L, data.get("total"));
        assertEquals("OPEN", firstItem(data).get("status"));
        verify(mapper).dlq("OPEN", 20);
        verify(mapper).countDlq("OPEN");

        when(mapper.dlq("ALL", 1)).thenReturn(List.of());
        when(mapper.countDlq("ALL")).thenReturn(0L);
        Map<String, Object> all = service.dlqList(" ALL ", 0);
        assertEquals(1, all.get("limit"));
        verify(mapper).dlq("ALL", 1);
        verify(mapper).countDlq("ALL");
    }

    @Test
    void snapshotsQualityPipelineRunsNormalizeDatesAndClampLimits() {
        when(mapper.snapshots("STREAM_EVENT_DAILY", "2026-12-28", 5)).thenReturn(List.of());
        when(mapper.countSnapshots("STREAM_EVENT_DAILY", "2026-12-28")).thenReturn(0L);
        Map<String, Object> snaps = service.snapshots("STREAM_EVENT_DAILY", " 2026-12-28 ", 5);
        assertEquals(5, snaps.get("limit"));
        assertEquals(0L, snaps.get("total"));
        verify(mapper).snapshots("STREAM_EVENT_DAILY", "2026-12-28", 5);

        when(mapper.snapshots(null, null, 20)).thenReturn(List.of());
        when(mapper.countSnapshots(null, null)).thenReturn(0L);
        service.snapshots(null, "   ", null);
        verify(mapper).snapshots(null, null, 20);

        when(mapper.quality("STREAM_EVENT_DAILY", "2026-12-28", 10)).thenReturn(List.of());
        when(mapper.countQuality("STREAM_EVENT_DAILY", "2026-12-28")).thenReturn(0L);
        Map<String, Object> quality = service.quality("STREAM_EVENT_DAILY", "2026-12-28", 10);
        assertEquals(10, quality.get("limit"));
        verify(mapper).quality("STREAM_EVENT_DAILY", "2026-12-28", 10);

        when(mapper.quality(null, null, 20)).thenReturn(List.of());
        when(mapper.countQuality(null, null)).thenReturn(0L);
        service.quality(null, "  ", null);
        verify(mapper).quality(null, null, 20);

        when(mapper.pipelineRuns("P3_B0_DAILY_CLOSE", "2026-12-28", 7)).thenReturn(List.of());
        when(mapper.countPipelineRuns("P3_B0_DAILY_CLOSE", "2026-12-28")).thenReturn(0L);
        Map<String, Object> runs = service.pipelineRuns("P3_B0_DAILY_CLOSE", " 2026-12-28 ", 7);
        assertEquals(7, runs.get("limit"));
        verify(mapper).pipelineRuns("P3_B0_DAILY_CLOSE", "2026-12-28", 7);
        verify(mapper).countPipelineRuns("P3_B0_DAILY_CLOSE", "2026-12-28");
    }

    @Test
    void invalidDateRejectedWithBizError1000BeforeQuerying() {
        BizException tradeDate = assertThrows(BizException.class, () -> service.snapshots(null, "2026/12/28", null));
        assertEquals("1000", tradeDate.getErrorCode());
        assertTrue(tradeDate.getMessage().contains("tradeDate 格式应为 yyyy-MM-dd"));

        BizException targetDate = assertThrows(BizException.class, () -> service.quality(null, "20261228", null));
        assertEquals("1000", targetDate.getErrorCode());
        assertTrue(targetDate.getMessage().contains("targetDate 格式应为 yyyy-MM-dd"));

        BizException pipelineDate = assertThrows(BizException.class, () -> service.pipelineRuns(null, "bad-date", null));
        assertEquals("1000", pipelineDate.getErrorCode());
        assertTrue(pipelineDate.getMessage().contains("tradeDate 格式应为 yyyy-MM-dd"));

        verifyNoInteractions(mapper);
    }
}
