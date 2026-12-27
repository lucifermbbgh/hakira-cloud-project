package com.hakira.ledger.spark.ops;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PHASE3-10 A3 healthcheck increment: pure verdict functions + fake _db_rows/api
 * through the real scripts/docker-healthcheck.py (no Docker/MySQL/API writes).
 */
class A3HealthcheckTest {
    private static final ObjectMapper OM = new ObjectMapper();
    private static final String NOW = "2026-12-27 12:00:00";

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
            "db_calls = []",
            "api_calls = []",
            "def fake_db(sql):",
            "    db_calls.append(sql)",
            "    for needle, out in fx.get('responses', []):",
            "        if needle in sql:",
            "            return out",
            "    raise RuntimeError('unexpected sql: ' + sql[:200])",
            "def fake_api(path, token=None, method='GET'):",
            "    api_calls.append(path)",
            "    if 'overview' in path:",
            "        v = fx.get('overview')",
            "    elif 'daily-runs/' in path:",
            "        v = fx.get('detail')",
            "    else:",
            "        v = None",
            "    if v is None:",
            "        raise RuntimeError('unexpected api: ' + path)",
            "    return v",
            "m._db_rows = fake_db",
            "m.api = fake_api",
            "print(json.dumps({'verdict': m.research_a3_healthcheck('test-token'),",
            "                  'db_calls': db_calls, 'api_calls': api_calls}, ensure_ascii=False))");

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

    private static Object json(String s) throws Exception {
        return OM.readValue(s, Object.class);
    }

    private static JsonNode callHealthKw(String fn, Map<String, Object> kw) throws Exception {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("positional", List.of());
        payload.put("keyword", kw);
        String out = runPython(CALL_SCRIPT, healthcheck().toString(), fn, OM.writeValueAsString(payload));
        return OM.readTree(out.trim());
    }

    private static JsonNode callHealthPos(String fn, Object... args) throws Exception {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("positional", List.of(args));
        payload.put("keyword", Map.of());
        String out = runPython(CALL_SCRIPT, healthcheck().toString(), fn, OM.writeValueAsString(payload));
        return OM.readTree(out.trim());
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

    private static JsonNode runVerdict(String runJson, String detailJson, Boolean lockHeld,
                                       String now, String latestTradingDay) throws Exception {
        Map<String, Object> kw = new LinkedHashMap<>();
        kw.put("run", json(runJson));
        kw.put("detail", detailJson == null ? null : json(detailJson));
        kw.put("lock_held", lockHeld);
        kw.put("now", now);
        kw.put("latest_trading_day", latestTradingDay);
        return callHealthKw("research_a3_run_verdict", kw);
    }

    @Test
    void a3LockNameMatchesDesignSha256Contract() throws Exception {
        JsonNode name = callHealthPos("a3_lock_name", "P3_A3_DAILY_DEFAULT", "2026-12-28");
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        String expected = "hakira:a3:" + HexFormat.of().formatHex(
                md.digest("P3_A3_DAILY_DEFAULT|2026-12-28".getBytes(StandardCharsets.UTF_8))).substring(0, 16);
        assertEquals(expected, name.asText());
        assertEquals(26, name.asText().length());
    }

    @Test
    void runVerdictCoversFailedStaleRunningWaitingExpiredAndReplayInvalid() throws Exception {
        String failedRun = "{\"dailyRunId\":\"QDR-FAIL-1\",\"status\":\"FAILED\",\"currentStage\":\"ORDER_CREATE\",\"tradeDate\":\"2026-12-28\"}";
        String failedDetail = "{\"stages\":[{\"stage\":\"ORDER_CREATE\",\"status\":\"FAILED\",\"errorCode\":\"ORDER_CREATE_UPSTREAM_ERROR\"}]}";
        JsonNode v = runVerdict(failedRun, failedDetail, false, NOW, null);
        assertTrue(has(v, "fail", "QDR-FAIL-1"), v.toString());
        assertTrue(has(v, "fail", "ORDER_CREATE_UPSTREAM_ERROR"), v.toString());

        String runningFresh = "{\"dailyRunId\":\"QDR-RUN-1\",\"status\":\"RUNNING\",\"currentStage\":\"METRIC\",\"tradeDate\":\"2026-12-28\",\"startedAt\":\"2026-12-27 11:50:00\"}";
        v = runVerdict(runningFresh, null, false, NOW, null);
        assertTrue(anyLevel(v, "ok"), v.toString());
        assertFalse(anyLevel(v, "fail"), v.toString());
        assertFalse(anyLevel(v, "warn"), v.toString());

        String runningStale = "{\"dailyRunId\":\"QDR-RUN-2\",\"status\":\"RUNNING\",\"currentStage\":\"METRIC\",\"tradeDate\":\"2026-12-28\",\"startedAt\":\"2026-12-27 10:00:00\"}";
        v = runVerdict(runningStale, null, false, NOW, null);
        assertTrue(has(v, "fail", "RUNNING"), v.toString());
        assertTrue(has(v, "fail", "孤儿"), v.toString());
        assertFalse(anyLevel(v, "ok"), v.toString());

        v = runVerdict(runningStale, null, true, NOW, null);
        assertFalse(anyLevel(v, "fail"), v.toString());
        assertTrue(has(v, "warn", "命名锁仍持有"), v.toString());

        String waitingPast = "{\"dailyRunId\":\"QDR-WAIT-1\",\"status\":\"WAITING_CONFIRMATION\",\"currentStage\":\"CHAIN_VERIFY\",\"tradeDate\":\"2026-12-28\",\"formalDeadlineAt\":\"2026-12-27 09:30:00\"}";
        v = runVerdict(waitingPast, "{\"counts\":{\"pendingConfirmation\":1}}", null, NOW, null);
        assertTrue(has(v, "warn", "WAITING_CONFIRMATION"), v.toString());
        assertTrue(has(v, "warn", "formal_deadline_at"), v.toString());
        assertFalse(anyLevel(v, "fail"), v.toString());

        String waitingFuture = "{\"dailyRunId\":\"QDR-WAIT-2\",\"status\":\"WAITING_CONFIRMATION\",\"currentStage\":\"CHAIN_VERIFY\",\"tradeDate\":\"2026-12-28\",\"formalDeadlineAt\":\"2026-12-27 13:00:00\"}";
        v = runVerdict(waitingFuture, null, null, NOW, null);
        assertTrue(anyLevel(v, "warn"), v.toString());
        assertFalse(has(v, "warn", "formal_deadline_at"), v.toString());

        v = runVerdict("{\"dailyRunId\":\"QDR-EXP-1\",\"status\":\"EXPIRED\",\"tradeDate\":\"2026-12-28\"}", null, null, NOW, null);
        assertTrue(has(v, "warn", "EXPIRED"), v.toString());
        v = runVerdict("{\"dailyRunId\":\"QDR-CAN-1\",\"status\":\"CANCELLED\",\"tradeDate\":\"2026-12-28\"}", null, null, NOW, null);
        assertTrue(has(v, "info", "CANCELLED"), v.toString());
        v = runVerdict("{\"dailyRunId\":\"QDR-SKP-1\",\"status\":\"SKIPPED\",\"tradeDate\":\"2026-12-28\"}", null, null, NOW, null);
        assertTrue(has(v, "info", "SKIPPED"), v.toString());
        assertFalse(anyLevel(v, "fail"), v.toString());
        v = runVerdict("{\"dailyRunId\":\"QDR-OK-1\",\"status\":\"SUCCESS\",\"currentStage\":\"CHAIN_VERIFY\",\"tradeDate\":\"2026-12-28\"}", null, null, NOW, null);
        assertTrue(anyLevel(v, "ok"), v.toString());

        String okRun = "{\"dailyRunId\":\"QDR-OK-2\",\"status\":\"SUCCESS\",\"tradeDate\":\"2026-12-28\"}";
        v = runVerdict(okRun, "{\"latestReplay\":{\"replayId\":\"QCR-BAD\",\"valid\":false,\"issueCount\":3}}",
                null, NOW, null);
        assertTrue(has(v, "fail", "latestReplay valid=false"), v.toString());
        assertTrue(has(v, "fail", "QCR-BAD"), v.toString());
        assertTrue(has(v, "fail", "issueCount=3"), v.toString());

        v = runVerdict("{\"dailyRunId\":\"QDR-OLD-1\",\"status\":\"SUCCESS\",\"tradeDate\":\"2026-12-25\"}",
                null, null, NOW, "2026-12-28");
        assertTrue(has(v, "warn", "最新交易日 2026-12-28"), v.toString());
    }

    private record A3DbResult(JsonNode verdict, JsonNode dbCalls, JsonNode apiCalls) {}

    private static A3DbResult a3Db(Object fixture) throws Exception {
        String out = runPython(DB_SCRIPT, healthcheck().toString(), OM.writeValueAsString(fixture));
        JsonNode n = OM.readTree(out.trim());
        return new A3DbResult(n.get("verdict"), n.get("db_calls"), n.get("api_calls"));
    }

    private static List<Object> resp(String needle, Object rows) {
        return List.of(needle, rows);
    }

    private static Object tables() throws Exception {
        return json("[[\"quant_daily_run\"]]");
    }

    private static Object runRow(String id, String status, String stage, String startedAt) throws Exception {
        return json("[[\"" + id + "\",\"P3_A3_DAILY_DEFAULT\",\"2026-12-28\",\"" + status + "\",\"" + stage
                + "\",\"2026-12-29 09:30:00\",\"" + startedAt + "\",\"2026-12-28 17:51:00\"]]");
    }

    private static Map<String, Object> fixture(List<Object> responses, Object overview, Object detail) {
        Map<String, Object> fx = new LinkedHashMap<>();
        fx.put("responses", responses);
        if (overview != null) fx.put("overview", overview);
        if (detail != null) fx.put("detail", detail);
        return fx;
    }

    @Test
    void healthcheckWarnsWhenPhase47TableMissingOrNoDailyRun() throws Exception {
        Object warningRow = json("[[\"mysql: [Warning] Using a password on the command line interface can be insecure.\"]]");
        Map<String, Object> missing = fixture(List.of(resp("information_schema.tables", warningRow)), null, null);
        A3DbResult r = a3Db(missing);
        assertTrue(has(r.verdict(), "warn", "尚未迁移"), r.verdict().toString());
        assertFalse(anyLevel(r.verdict(), "fail"), r.verdict().toString());
        assertEquals(1, r.dbCalls().size(), r.dbCalls().toString());
        assertTrue(r.apiCalls().isEmpty(), r.apiCalls().toString());

        Map<String, Object> noRun = fixture(List.of(
                resp("information_schema.tables", tables()),
                resp("SELECT trade_date FROM quant_daily_run", warningRow)), null, null);
        A3DbResult nr = a3Db(noRun);
        assertTrue(has(nr.verdict(), "warn", "尚无 A3 daily_run"), nr.verdict().toString());
        assertFalse(anyLevel(nr.verdict(), "fail"), nr.verdict().toString());
        assertTrue(nr.apiCalls().isEmpty(), nr.apiCalls().toString());
    }

    @Test
    void healthcheckFailsLatestFailedRunWithStageAndErrorCode() throws Exception {
        Object overview = json("{\"resultCode\":0,\"data\":{\"tradeDate\":\"2026-12-28\",\"pipelines\":[]}}");
        Object detail = json("{\"resultCode\":0,\"data\":{"
                + "\"dailyRun\":{\"dailyRunId\":\"QDR-20261228-a1b2c3d4\",\"pipelineDefinitionId\":\"P3_A3_DAILY_DEFAULT\","
                + "\"tradeDate\":\"2026-12-28\",\"status\":\"FAILED\",\"currentStage\":\"ORDER_CREATE\"},"
                + "\"stages\":[{\"stage\":\"ORDER_CREATE\",\"status\":\"FAILED\",\"errorCode\":\"ORDER_CREATE_UPSTREAM_ERROR\"}],"
                + "\"latestReplay\":{\"replayId\":\"QCR-1\",\"valid\":true,\"issueCount\":0},"
                + "\"counts\":{\"pendingConfirmation\":0}}}");
        Map<String, Object> fx = fixture(List.of(
                resp("information_schema.tables", tables()),
                resp("SELECT trade_date FROM quant_daily_run", json("[[\"2026-12-28\"]]")),
                resp("WHERE run_mode='NORMAL'", runRow("QDR-20261228-a1b2c3d4", "FAILED", "ORDER_CREATE", "2026-12-28 17:50:00")),
                resp("market_calendar", json("[[\"2026-12-28\"]]"))), overview, detail);
        A3DbResult r = a3Db(fx);
        assertTrue(has(r.verdict(), "fail", "QDR-20261228-a1b2c3d4"), r.verdict().toString());
        assertTrue(has(r.verdict(), "fail", "ORDER_CREATE_UPSTREAM_ERROR"), r.verdict().toString());
        assertEquals(2, r.apiCalls().size(), r.apiCalls().toString());
        assertTrue(r.apiCalls().get(0).asText().contains("/quant/automation/overview"), r.apiCalls().toString());
        assertTrue(r.apiCalls().get(1).asText().contains("/quant/automation/daily-runs/QDR-20261228-a1b2c3d4"),
                r.apiCalls().toString());
    }

    @Test
    void healthcheckFailsReplayInvalidAndWarnsOnOverviewApiError() throws Exception {
        Object overview = json("{\"resultCode\":1,\"errorCode\":1000,\"errorInfo\":\"NO_PERMISSION: read\"}");
        Object detail = json("{\"resultCode\":0,\"data\":{"
                + "\"dailyRun\":{\"dailyRunId\":\"QDR-20261228-aaaaaaaa\",\"pipelineDefinitionId\":\"P3_A3_DAILY_DEFAULT\","
                + "\"tradeDate\":\"2026-12-28\",\"status\":\"SUCCESS\",\"currentStage\":\"CHAIN_VERIFY\"},"
                + "\"latestReplay\":{\"replayId\":\"QCR-BAD\",\"valid\":false,\"issueCount\":3},"
                + "\"counts\":{\"pendingConfirmation\":0}}}");
        Map<String, Object> fx = fixture(List.of(
                resp("information_schema.tables", tables()),
                resp("SELECT trade_date FROM quant_daily_run", json("[[\"2026-12-28\"]]")),
                resp("WHERE run_mode='NORMAL'", runRow("QDR-20261228-aaaaaaaa", "SUCCESS", "CHAIN_VERIFY", "2026-12-28 17:50:00")),
                resp("market_calendar", json("[[\"2026-12-28\"]]"))), overview, detail);
        A3DbResult r = a3Db(fx);
        assertTrue(has(r.verdict(), "fail", "latestReplay valid=false"), r.verdict().toString());
        assertTrue(has(r.verdict(), "fail", "issueCount=3"), r.verdict().toString());
        assertTrue(has(r.verdict(), "warn", "overview"), r.verdict().toString());
    }

    @Test
    void healthcheckRunningStaleDiffersByLockHeld() throws Exception {
        Object overview = json("{\"resultCode\":0,\"data\":{\"tradeDate\":\"2026-12-28\",\"pipelines\":[]}}");
        Object detail = json("{\"resultCode\":0,\"data\":{"
                + "\"dailyRun\":{\"dailyRunId\":\"QDR-20261228-bbbbbbbb\",\"pipelineDefinitionId\":\"P3_A3_DAILY_DEFAULT\","
                + "\"tradeDate\":\"2026-12-28\",\"status\":\"RUNNING\",\"currentStage\":\"METRIC\"},"
                + "\"latestReplay\":{\"replayId\":\"QCR-2\",\"valid\":true,\"issueCount\":0},"
                + "\"counts\":{\"pendingConfirmation\":0}}}");
        List<Object> baseResponses = new ArrayList<>(List.of(
                resp("information_schema.tables", tables()),
                resp("SELECT trade_date FROM quant_daily_run", json("[[\"2026-12-28\"]]")),
                resp("WHERE run_mode='NORMAL'", runRow("QDR-20261228-bbbbbbbb", "RUNNING", "METRIC", "2020-01-01 00:00:00")),
                resp("market_calendar", json("[[\"2026-12-28\"]]"))));

        List<Object> noLockResponses = new ArrayList<>(baseResponses);
        noLockResponses.add(resp("IS_USED_LOCK", json("[[\"NULL\"]]")));
        A3DbResult stale = a3Db(fixture(noLockResponses, overview, detail));
        assertTrue(has(stale.verdict(), "fail", "RUNNING 孤儿"), stale.verdict().toString());
        boolean lockQuery = false;
        for (JsonNode c : stale.dbCalls()) {
            if (c.asText().contains("IS_USED_LOCK('hakira:a3:")) lockQuery = true;
        }
        assertTrue(lockQuery, stale.dbCalls().toString());

        List<Object> lockResponses = new ArrayList<>(baseResponses);
        lockResponses.add(resp("IS_USED_LOCK", json("[[\"12345\"]]")));
        A3DbResult held = a3Db(fixture(lockResponses, overview, detail));
        assertFalse(anyLevel(held.verdict(), "fail"), held.verdict().toString());
        assertTrue(has(held.verdict(), "warn", "命名锁仍持有"), held.verdict().toString());
    }
}
