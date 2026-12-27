package com.hakira.ledger.spark.ops;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PHASE3-08 healthcheck read-only increment: pure verdict functions + fake _db_rows
 * through the real scripts/docker-healthcheck.py (no Docker/MySQL/dev writes).
 */
class ResearchR2HealthcheckTest {
    private static final ObjectMapper OM = new ObjectMapper();
    private static final List<String> R2_TABLES = List.of(
            "quant_factor_panel", "quant_factor_panel_value",
            "quant_factor_validation", "quant_factor_validation_horizon",
            "quant_factor_validation_daily", "quant_factor_correlation",
            "quant_strategy_version", "quant_backtest_run",
            "quant_backtest_equity_daily", "quant_backtest_trade",
            "quant_backtest_position_daily", "quant_experiment", "quant_research_report");

    private static final String CALL_SCRIPT = String.join("\n",
            "import importlib.util, json, sys",
            "spec = importlib.util.spec_from_file_location('hc', sys.argv[1])",
            "m = importlib.util.module_from_spec(spec); spec.loader.exec_module(m)",
            "a = json.loads(sys.argv[3])",
            "print(json.dumps(getattr(m, sys.argv[2])(*a['positional'], **a.get('keyword', {})), ensure_ascii=False))");

    private static final String DB_SCRIPT = String.join("\n",
            "import importlib.util, json, sys",
            "spec = importlib.util.spec_from_file_location('hc', sys.argv[1])",
            "m = importlib.util.module_from_spec(spec); spec.loader.exec_module(m)",
            "fx = json.loads(sys.argv[2])",
            "calls = []",
            "def fake(sql):",
            "    calls.append(sql)",
            "    for needle, out in fx['responses']:",
            "        if needle in sql:",
            "            return out",
            "    raise RuntimeError('unexpected sql: ' + sql[:160])",
            "m._db_rows = fake",
            "print(json.dumps({'verdict': m.research_r2_db_verdict(fx.get('now')), 'calls': calls}, ensure_ascii=False))");

    private static Path root() {
        Path p = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        while (p != null) {
            if (Files.exists(p.resolve("scripts/docker-healthcheck.py"))) return p;
            p = p.getParent();
        }
        throw new IllegalStateException("project root not found");
    }

    private static Path healthcheck() {
        return root().resolve("scripts/docker-healthcheck.py");
    }

    private static String runPython(String script, String... extraArgs) throws Exception {
        List<String> cmd = new ArrayList<>();
        cmd.add("python3");
        cmd.add("-c");
        cmd.add(script);
        cmd.addAll(List.of(extraArgs));
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.directory(root().toFile());
        pb.redirectErrorStream(true);
        Process p = pb.start();
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertTrue(p.waitFor(30, TimeUnit.SECONDS), "python timed out: " + out);
        assertEquals(0, p.exitValue(), out);
        return out;
    }

    private static JsonNode callHealth(String fn, List<?> positional) throws Exception {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("positional", positional);
        payload.put("keyword", Map.of());
        String out = runPython(CALL_SCRIPT, healthcheck().toString(), fn,
                OM.writeValueAsString(payload));
        return OM.readTree(out.trim());
    }

    private static Object json(String s) throws Exception {
        return OM.readValue(s, Object.class);
    }

    private static boolean anyLevel(JsonNode verdict, String level) {
        for (JsonNode e : verdict) if (level.equals(e.get(0).asText())) return true;
        return false;
    }

    private static boolean has(JsonNode verdict, String level, String needle) {
        for (JsonNode e : verdict) {
            if (level.equals(e.get(0).asText()) && e.get(1).asText().contains(needle)) return true;
        }
        return false;
    }

    @Test
    void tableExistenceVerdictWarnsUntilAll13Phase45TablesExist() throws Exception {
        JsonNode missing = callHealth("research_r2_table_verdict", List.of(List.of("quant_factor_panel")));
        assertTrue(has(missing, "warn", "12/13"), missing.toString());
        assertTrue(has(missing, "warn", "quant_research_report"), missing.toString());
        assertFalse(anyLevel(missing, "fail"), missing.toString());

        JsonNode all = callHealth("research_r2_table_verdict", List.of(R2_TABLES));
        assertTrue(has(all, "ok", "13/13"), all.toString());
        assertFalse(anyLevel(all, "warn"), all.toString());
        assertFalse(anyLevel(all, "fail"), all.toString());
    }

    @Test
    void overviewR2BlockVerdictIsWarnOnlyAndDetectsNoData() throws Exception {
        JsonNode noBlock = callHealth("research_r2_overview_verdict", List.of(json("{}")));
        assertTrue(has(noBlock, "warn", "r2"), noBlock.toString());
        assertFalse(anyLevel(noBlock, "fail"), noBlock.toString());

        Object empty = json("{\"r2\":{\"counts\":{\"factorPanels\":0}}}");
        JsonNode emptyV = callHealth("research_r2_overview_verdict", List.of(empty));
        assertTrue(has(emptyV, "warn", "无数据"), emptyV.toString());
        assertFalse(anyLevel(emptyV, "fail"), emptyV.toString());

        Object ready = json("{\"r2\":{\"counts\":{\"factorPanels\":2,\"factorValidations\":1}," +
                "\"latestPanels\":[{\"panelId\":\"FP-1\",\"status\":\"SUCCESS\"}]}}");
        JsonNode readyV = callHealth("research_r2_overview_verdict", List.of(ready));
        assertTrue(anyLevel(readyV, "ok"), readyV.toString());
        assertFalse(anyLevel(readyV, "warn"), readyV.toString());
        assertFalse(anyLevel(readyV, "fail"), readyV.toString());

        Object withFailed = json("{\"r2\":{\"counts\":{\"backtests\":1}," +
                "\"latestBacktests\":[{\"backtestId\":\"BT-1\",\"status\":\"FAILED\"}]}}");
        JsonNode failedV = callHealth("research_r2_overview_verdict", List.of(withFailed));
        assertTrue(has(failedV, "warn", "BT-1"), failedV.toString());
        assertFalse(anyLevel(failedV, "fail"), failedV.toString());
    }

    @Test
    void jobsVerdictFailsFailedAndStaleRunningAndWarnsWhenLockHeld() throws Exception {
        JsonNode none = callHealth("research_r2_jobs_verdict",
                List.of(List.of(), 0, "2026-12-27 12:00:00"));
        assertTrue(has(none, "warn", "P3_R2_%"), none.toString());
        assertFalse(anyLevel(none, "fail"), none.toString());

        Object failedRun = json("[{\"runId\":\"QPR-FP-1\",\"stage\":\"FACTOR_PANEL_BUILD\"," +
                "\"status\":\"FAILED\",\"attemptId\":\"QPA-FP-1-0001\",\"errorCode\":\"BOOM\"}]");
        JsonNode failed = callHealth("research_r2_jobs_verdict",
                List.of(failedRun, 0, "2026-12-27 12:00:00"));
        assertTrue(has(failed, "fail", "QPR-FP-1"), failed.toString());
        assertTrue(has(failed, "fail", "BOOM"), failed.toString());

        Object staleRun = json("[{\"runId\":\"QPR-FP-1\",\"stage\":\"FACTOR_PANEL_BUILD\"," +
                "\"status\":\"RUNNING\",\"attemptId\":\"A1\"," +
                "\"startedAt\":\"2026-12-27 10:00:00\",\"lockHeld\":false}]");
        JsonNode stale = callHealth("research_r2_jobs_verdict",
                List.of(staleRun, 0, "2026-12-27 12:00:00"));
        assertTrue(has(stale, "fail", "RUNNING"), stale.toString());
        assertTrue(has(stale, "fail", "1800"), stale.toString());

        Object lockedRun = json("[{\"runId\":\"QPR-FP-1\",\"stage\":\"FACTOR_PANEL_BUILD\"," +
                "\"status\":\"RUNNING\",\"startedAt\":\"2026-12-27 10:00:00\",\"lockHeld\":true}]");
        JsonNode locked = callHealth("research_r2_jobs_verdict",
                List.of(lockedRun, 0, "2026-12-27 12:00:00"));
        assertTrue(has(locked, "warn", "命名锁仍持有"), locked.toString());
        assertFalse(anyLevel(locked, "fail"), locked.toString());

        Object freshRun = json("[{\"runId\":\"QPR-FP-1\",\"stage\":\"FACTOR_PANEL_BUILD\"," +
                "\"status\":\"RUNNING\",\"startedAt\":\"2026-12-27 11:50:00\",\"lockHeld\":false}]");
        JsonNode fresh = callHealth("research_r2_jobs_verdict",
                List.of(freshRun, 0, "2026-12-27 12:00:00"));
        assertTrue(anyLevel(fresh, "ok"), fresh.toString());
        assertFalse(anyLevel(fresh, "fail"), fresh.toString());

        Object okRun = json("[{\"runId\":\"QPR-FP-1\",\"stage\":\"FACTOR_PANEL_BUILD\"," +
                "\"status\":\"SUCCESS\"}]");
        JsonNode clean = callHealth("research_r2_jobs_verdict",
                List.of(okRun, 0, "2026-12-27 12:00:00"));
        assertTrue(has(clean, "ok", "ORPHANED_ATTEMPT 计数=0"), clean.toString());
        JsonNode orphan = callHealth("research_r2_jobs_verdict",
                List.of(okRun, 2, "2026-12-27 12:00:00"));
        assertTrue(has(orphan, "warn", "ORPHANED_ATTEMPT"), orphan.toString());
        assertTrue(has(orphan, "warn", "2"), orphan.toString());
    }

    private record DbResult(JsonNode verdict, JsonNode calls) {}

    private static DbResult dbVerdict(String fixtureJson) throws Exception {
        String out = runPython(DB_SCRIPT, healthcheck().toString(), fixtureJson);
        JsonNode n = OM.readTree(out.trim());
        return new DbResult(n.get("verdict"), n.get("calls"));
    }

    private static String tablesRowsJson() throws Exception {
        List<List<String>> rows = new ArrayList<>();
        for (String t : R2_TABLES) rows.add(List.of(t));
        return OM.writeValueAsString(rows);
    }

    private static String countResp(int panel, int requested) throws Exception {
        List<List<String>> rows = new ArrayList<>();
        rows.add(List.of("panel", String.valueOf(panel), String.valueOf(requested)));
        for (String k : List.of("validation", "correlation", "backtest", "experiment", "report", "strategy")) {
            rows.add(List.of(k, "0", "0"));
        }
        return "[\"UNION ALL\"," + OM.writeValueAsString(rows) + "]";
    }

    @Test
    void dbVerdictWarnsAndSkipsWhenPhase45TablesMissing() throws Exception {
        String fx = "{\"responses\":[[\"information_schema.tables\",[]]]}";
        DbResult r = dbVerdict(fx);
        assertTrue(has(r.verdict(), "warn", "13/13"), r.verdict().toString());
        assertFalse(anyLevel(r.verdict(), "fail"), r.verdict().toString());
        assertEquals(1, r.calls().size(), r.calls().toString());
    }

    @Test
    void dbVerdictWarnsOnNoDataAndOnlyRequestedWithoutFailing() throws Exception {
        String noData = "{\"now\":\"2026-12-27 12:00:00\",\"responses\":[" +
                "[\"information_schema.tables\"," + tablesRowsJson() + "]," +
                countResp(0, 0) + "," +
                "[\"quant_dataset_version\",[[\"0\"]]]," +
                "[\"ORPHANED_ATTEMPT\",[[\"0\"]]]," +
                "[\"quant_pipeline_run r\",[]]]}";
        DbResult r = dbVerdict(noData);
        assertTrue(has(r.verdict(), "warn", "尚无对象数据"), r.verdict().toString());
        assertTrue(has(r.verdict(), "warn", "PUBLISHED dataset=0"), r.verdict().toString());
        assertTrue(has(r.verdict(), "warn", "尚无 P3_R2_% ledger"), r.verdict().toString());
        assertFalse(anyLevel(r.verdict(), "fail"), r.verdict().toString());

        String requested = "{\"now\":\"2026-12-27 12:00:00\",\"responses\":[" +
                "[\"information_schema.tables\"," + tablesRowsJson() + "]," +
                countResp(1, 1) + "," +
                "[\"quant_dataset_version\",[[\"1\"]]]," +
                "[\"ORPHANED_ATTEMPT\",[[\"0\"]]]," +
                "[\"quant_pipeline_run r\",[]]]}";
        DbResult req = dbVerdict(requested);
        assertTrue(has(req.verdict(), "warn", "REQUESTED"), req.verdict().toString());
        assertFalse(anyLevel(req.verdict(), "fail"), req.verdict().toString());
    }

    @Test
    void dbVerdictFailsRecentFailedRunWithErrorCode() throws Exception {
        String run = "[\"QPR-FP-1\",\"P3_R2_FP:FP-1\",\"FACTOR_PANEL_BUILD\",\"2026-12-25\"," +
                "\"FAILED\",\"QPA-FP-1-0001\",\"FAILED\",\"BOOM\"," +
                "\"2026-12-27 10:00:00\",\"2026-12-27 10:01:00\"]";
        String fx = "{\"now\":\"2026-12-27 12:00:00\",\"responses\":[" +
                "[\"information_schema.tables\"," + tablesRowsJson() + "]," +
                countResp(1, 0) + "," +
                "[\"quant_dataset_version\",[[\"1\"]]]," +
                "[\"ORPHANED_ATTEMPT\",[[\"0\"]]]," +
                "[\"quant_pipeline_run r\",[" + run + "]]]}";
        DbResult r = dbVerdict(fx);
        assertTrue(has(r.verdict(), "fail", "QPR-FP-1"), r.verdict().toString());
        assertTrue(has(r.verdict(), "fail", "BOOM"), r.verdict().toString());
    }

    @Test
    void dbVerdictStaleRunningFailsWithoutLockButWarnsWhenLockHeld() throws Exception {
        String run = "[\"QPR-FP-1\",\"P3_R2_FP:FP-1\",\"FACTOR_PANEL_BUILD\",\"2026-12-25\"," +
                "\"RUNNING\",\"QPA-FP-1-0001\",\"RUNNING\",\"\"," +
                "\"2026-12-27 10:00:00\",\"2026-12-27 10:01:00\"]";
        String head = "{\"now\":\"2026-12-27 12:00:00\",\"responses\":[" +
                "[\"information_schema.tables\"," + tablesRowsJson() + "]," +
                countResp(1, 0) + "," +
                "[\"quant_dataset_version\",[[\"1\"]]],";
        String noLock = head +
                "[\"IS_USED_LOCK\",[[\"NULL\"]]]," +
                "[\"ORPHANED_ATTEMPT\",[[\"0\"]]]," +
                "[\"quant_pipeline_run r\",[" + run + "]]]}";
        DbResult stale = dbVerdict(noLock);
        assertTrue(has(stale.verdict(), "fail", "RUNNING"), stale.verdict().toString());
        assertTrue(stale.verdict().toString().contains("1800"), stale.verdict().toString());
        boolean lockQuerySeen = false;
        for (JsonNode c : stale.calls()) if (c.asText().contains("IS_USED_LOCK('")
                && c.asText().contains("hakira:r2:fp:FP-1")) lockQuerySeen = true;
        assertTrue(lockQuerySeen, stale.calls().toString());

        String held = head +
                "[\"IS_USED_LOCK\",[[\"77\"]]]," +
                "[\"ORPHANED_ATTEMPT\",[[\"0\"]]]," +
                "[\"quant_pipeline_run r\",[" + run + "]]]}";
        DbResult locked = dbVerdict(held);
        assertFalse(anyLevel(locked.verdict(), "fail"), locked.verdict().toString());
        assertTrue(has(locked.verdict(), "warn", "命名锁仍持有"), locked.verdict().toString());
    }
}
