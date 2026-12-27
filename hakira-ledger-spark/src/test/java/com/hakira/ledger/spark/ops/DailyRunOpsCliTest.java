package com.hakira.ledger.spark.ops;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PHASE3-10 daily-run-ops CLI tests: real scripts/daily-run-ops.sh + daily_run_ops.py,
 * local java HttpServer fake gateway (records method/path/query/headers/body).
 */
class DailyRunOpsCliTest {
    private static final ObjectMapper OM = new ObjectMapper();

    private record CliResult(int code, String out) {}
    private record Recorded(String method, String path, String query,
                            String authorization, String userName, String body) {}
    private record Resp(int status, String body) {}
    @FunctionalInterface interface Responder { Resp respond(Recorded r) throws Exception; }

    private static final String WAITING_DETAIL = String.join("",
            "{\"dailyRun\":{\"dailyRunId\":\"QDR-20261228-a1b2c3d4\",\"pipelineDefinitionId\":\"P3_A3_DAILY_DEFAULT\",",
            "\"tradeDate\":\"2026-12-28\",\"status\":\"WAITING_CONFIRMATION\",\"currentStage\":\"CHAIN_VERIFY\",\"pendingConfirmationCount\":2},",
            "\"counts\":{\"decisions\":1,\"pendingConfirmation\":2,\"orders\":0,\"reviews\":0,\"evaluations\":1},",
            "\"latestReplay\":{\"replayId\":\"QCR-20261228-9abcdef0\",\"valid\":true,\"issueCount\":0},\"stages\":[]}");

    private static final String SUCCESS_DETAIL = String.join("",
            "{\"dailyRun\":{\"dailyRunId\":\"QDR-20261228-a1b2c3d4\",\"pipelineDefinitionId\":\"P3_A3_DAILY_DEFAULT\",",
            "\"tradeDate\":\"2026-12-28\",\"status\":\"SUCCESS\",\"currentStage\":\"CHAIN_VERIFY\"},",
            "\"counts\":{\"decisions\":1,\"pendingConfirmation\":0}}");

    private static final String FAILED_DETAIL = String.join("",
            "{\"dailyRun\":{\"dailyRunId\":\"QDR-20261228-0badc0de\",\"pipelineDefinitionId\":\"P3_A3_DAILY_DEFAULT\",",
            "\"tradeDate\":\"2026-12-28\",\"status\":\"FAILED\",\"currentStage\":\"ORDER_CREATE\"},",
            "\"counts\":{\"decisions\":1,\"pendingConfirmation\":0}}");

    private static final String OVERVIEW = String.join("",
            "{\"tradeDate\":\"2026-12-28\",\"asOf\":\"2026-12-28T17:50:00+08:00\",\"pipelines\":[",
            "{\"pipelineDefinitionId\":\"P3_A3_DAILY_DEFAULT\",\"pipelineName\":\"default\",\"versionNo\":1,\"status\":\"ACTIVE\",",
            "\"latestRun\":{\"dailyRunId\":\"QDR-20261228-a1b2c3d4\",\"status\":\"WAITING_CONFIRMATION\",\"currentStage\":\"CHAIN_VERIFY\",",
            "\"pendingConfirmationCount\":2,\"latestReplay\":{\"replayId\":\"QCR-1\",\"valid\":true,\"issueCount\":0}}},",
            "{\"pipelineDefinitionId\":\"P3_A3_OTHER\",\"pipelineName\":\"other\",\"versionNo\":1,\"status\":\"ACTIVE\",\"latestRun\":null}]}");

    private static Path root() {
        Path p = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        while (p != null) {
            if (Files.exists(p.resolve("scripts/daily-run-ops.sh"))) return p;
            p = p.getParent();
        }
        throw new IllegalStateException("project root not found");
    }

    private static Map<String, String> env(String... kv) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) m.put(kv[i], kv[i + 1]);
        return m;
    }

    private static CliResult runCli(Map<String, String> env, String... args) throws Exception {
        List<String> cmd = new ArrayList<>();
        cmd.add("/bin/bash");
        cmd.add(root().resolve("scripts/daily-run-ops.sh").toString());
        cmd.addAll(List.of(args));
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.directory(root().toFile());
        pb.environment().put("A3_OPERATOR", "a3-tester");
        pb.environment().put("HAKIRA_ADMIN_USER", "admin");
        pb.environment().put("HAKIRA_ADMIN_PASSWORD", "admin123");
        pb.environment().put("HAKIRA_GATEWAY_URL", "http://127.0.0.1:1");
        pb.environment().putAll(env);
        pb.redirectErrorStream(true);
        Process p = pb.start();
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertTrue(p.waitFor(30, TimeUnit.SECONDS), "daily-run-ops CLI timed out: " + out);
        return new CliResult(p.exitValue(), out);
    }

    private static final class Gateway implements AutoCloseable {
        final HttpServer server;
        final int port;
        final List<Recorded> requests = Collections.synchronizedList(new ArrayList<>());

        Gateway(Responder responder) throws IOException {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", exchange -> handle(exchange, responder));
            server.setExecutor(Executors.newCachedThreadPool(r -> {
                Thread t = new Thread(r, "fake-a3-gateway");
                t.setDaemon(true);
                return t;
            }));
            server.start();
            port = server.getAddress().getPort();
        }

        private void handle(HttpExchange exchange, Responder responder) throws IOException {
            try {
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                String rawQuery = exchange.getRequestURI().getRawQuery();
                Recorded rec = new Recorded(exchange.getRequestMethod(),
                        exchange.getRequestURI().getPath(),
                        rawQuery == null ? "" : rawQuery,
                        exchange.getRequestHeaders().getFirst("Authorization"),
                        exchange.getRequestHeaders().getFirst("X-User-Name"),
                        body);
                requests.add(rec);
                Resp resp;
                try {
                    resp = responder.respond(rec);
                } catch (Exception exc) {
                    resp = new Resp(500, "{\"error\":" + OM.writeValueAsString(String.valueOf(exc)) + "}");
                }
                if (resp == null) resp = new Resp(404, "{}");
                byte[] bytes = resp.body().getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
                exchange.sendResponseHeaders(resp.status(), bytes.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(bytes);
                }
            } finally {
                exchange.close();
            }
        }

        String url() { return "http://127.0.0.1:" + port; }

        @Override public void close() { server.stop(0); }
    }

    private static List<Recorded> api(Gateway gw) {
        return gw.requests.stream().filter(r -> r.path().startsWith("/quant/automation")).toList();
    }

    private static Resp loginOk() {
        return new Resp(200, "{\"resultCode\":0,\"data\":{\"token\":\"test-token\"}}");
    }

    private static Resp ok(String dataJson) {
        return new Resp(200, "{\"resultCode\":0,\"data\":" + dataJson + "}");
    }

    private static Resp bizErr(String info) throws Exception {
        return new Resp(200, "{\"resultCode\":1,\"errorCode\":1000,\"errorInfo\":" + OM.writeValueAsString(info) + "}");
    }

    @Test
    void runPostsExpectedRequestAndPrintsSummary() throws Exception {
        try (Gateway gw = new Gateway(r -> {
            if ("/login".equals(r.path())) return loginOk();
            if ("POST".equals(r.method()) && "/quant/automation/daily-runs".equals(r.path())) return ok(WAITING_DETAIL);
            return new Resp(404, "{}");
        })) {
            CliResult r = runCli(env("HAKIRA_GATEWAY_URL", gw.url()), "run",
                    "--trade-date", "2026-12-28", "--pipeline", "P3_A3_DAILY_DEFAULT", "--operator", "qa");
            assertEquals(0, r.code(), r.out());
            assertTrue(r.out().contains("dailyRunId=QDR-20261228-a1b2c3d4"), r.out());
            assertTrue(r.out().contains("status=WAITING_CONFIRMATION"), r.out());
            assertTrue(r.out().contains("currentStage=CHAIN_VERIFY"), r.out());
            assertTrue(r.out().contains("pendingConfirmation=2"), r.out());
            assertTrue(r.out().contains("counts="), r.out());
            assertFalse(r.out().contains("test-token"), r.out());
            assertFalse(r.out().contains("admin123"), r.out());

            assertEquals(2, gw.requests.size(), gw.requests.toString());
            Recorded login = gw.requests.get(0);
            assertEquals("POST", login.method());
            assertEquals("/login", login.path());
            assertTrue(login.body().contains("username=admin"), login.body());
            List<Recorded> api = api(gw);
            assertEquals(1, api.size());
            Recorded req = api.get(0);
            assertEquals("POST", req.method());
            assertEquals("/quant/automation/daily-runs", req.path());
            assertEquals("Bearer test-token", req.authorization());
            assertEquals("qa", req.userName());
            JsonNode body = OM.readTree(req.body());
            assertEquals("P3_A3_DAILY_DEFAULT", body.get("pipelineDefinitionId").asText());
            assertEquals("2026-12-28", body.get("tradeDate").asText());
            assertEquals("NORMAL", body.get("runMode").asText());
            assertFalse(body.has("backfillReason"));
            assertFalse(body.has("requestId"));
        }
    }

    @Test
    void runBackfillFieldsJsonAndFailedStatusExitOne() throws Exception {
        try (Gateway gw = new Gateway(r -> {
            if ("/login".equals(r.path())) return loginOk();
            if ("POST".equals(r.method()) && "/quant/automation/daily-runs".equals(r.path())) return ok(FAILED_DETAIL);
            return new Resp(404, "{}");
        })) {
            CliResult r = runCli(env("HAKIRA_GATEWAY_URL", gw.url()), "run",
                    "--trade-date", "2026-12-28", "--pipeline", "P3_A3_DAILY_DEFAULT",
                    "--mode", "BACKFILL", "--reason", "补跑原因", "--request-id", "req-1", "--operator", "qa");
            assertEquals(1, r.code(), r.out());
            assertTrue(r.out().contains("status=FAILED"), r.out());
            Recorded req = api(gw).get(0);
            JsonNode body = OM.readTree(req.body());
            assertEquals("BACKFILL", body.get("runMode").asText());
            assertEquals("补跑原因", body.get("backfillReason").asText());
            assertEquals("req-1", body.get("requestId").asText());

            CliResult j = runCli(env("HAKIRA_GATEWAY_URL", gw.url()), "run",
                    "--trade-date", "2026-12-28", "--pipeline", "P3_A3_DAILY_DEFAULT",
                    "--mode", "BACKFILL", "--reason", "补跑原因", "--request-id", "req-1",
                    "--operator", "qa", "--json");
            assertEquals(1, j.code(), j.out());
            JsonNode out = OM.readTree(j.out().trim());
            assertEquals("FAILED", out.path("dailyRun").path("status").asText());
            assertEquals("QDR-20261228-0badc0de", out.path("dailyRun").path("dailyRunId").asText());
        }
    }

    @Test
    void lockBusyAndApiErrorsMapToExitCodes() throws Exception {
        try (Gateway gw = new Gateway(r -> {
            if ("/login".equals(r.path())) return loginOk();
            if ("/quant/automation/tick".equals(r.path())) return bizErr("DAILY_RUN_LOCK_BUSY: tick busy");
            if ("busy".equals(r.userName())) return bizErr("DAILY_RUN_LOCK_BUSY: busy");
            return bizErr("DAILY_PIPELINE_NOT_FOUND: P3_A3_X");
        })) {
            CliResult lock = runCli(env("HAKIRA_GATEWAY_URL", gw.url()), "run",
                    "--trade-date", "2026-12-28", "--pipeline", "P3_A3_X", "--operator", "busy");
            assertEquals(3, lock.code(), lock.out());
            assertTrue(lock.out().contains("DAILY_RUN_LOCK_BUSY"), lock.out());

            CliResult nf = runCli(env("HAKIRA_GATEWAY_URL", gw.url()), "run",
                    "--trade-date", "2026-12-28", "--pipeline", "P3_A3_X", "--operator", "qa");
            assertEquals(1, nf.code(), nf.out());
            assertTrue(nf.out().contains("DAILY_PIPELINE_NOT_FOUND"), nf.out());

            CliResult tickBusy = runCli(env("HAKIRA_GATEWAY_URL", gw.url()), "tick", "--operator", "qa");
            assertEquals(3, tickBusy.code(), tickBusy.out());
            assertTrue(tickBusy.out().contains("DAILY_RUN_LOCK_BUSY"), tickBusy.out());
            assertFalse(tickBusy.out().contains("test-token"), tickBusy.out());
        }
    }

    @Test
    void argumentValidationReturnsTwoBeforeNetwork() throws Exception {
        try (Gateway gw = new Gateway(r -> loginOk())) {
            List<String[]> cases = new ArrayList<>();
            cases.add(new String[]{"run"});
            cases.add(new String[]{"run", "--trade-date", "2026-12-28"});
            cases.add(new String[]{"run", "--trade-date", "2026/12/28", "--pipeline", "P3_A3_X"});
            cases.add(new String[]{"run", "--trade-date", "2026-12-28", "--pipeline", "P3_A3_X", "--mode", "FAKE"});
            cases.add(new String[]{"run", "--trade-date", "2026-12-28", "--pipeline", "P3_A3_X",
                    "--mode", "BACKFILL"});
            cases.add(new String[]{"run", "--trade-date", "2026-12-28", "--pipeline", "P3_A3_X",
                    "--request-id", "x".repeat(65)});
            cases.add(new String[]{"run", "--trade-date", "2026-12-28", "--pipeline", "P3_A3_X",
                    "--reason", "x".repeat(501)});
            cases.add(new String[]{"run", "--trade-date", "2026-12-28", "--pipeline", "bad id"});
            cases.add(new String[]{"tick", "--pipeline", "bad id"});
            cases.add(new String[]{"retry"});
            cases.add(new String[]{"retry", "--daily-run-id", "bad id"});
            cases.add(new String[]{"cancel", "--daily-run-id", "QDR-20261228-abcdef01"});
            cases.add(new String[]{"cancel", "--daily-run-id", "QDR-20261228-abcdef01", "--reason", "  "});
            cases.add(new String[]{"verify", "--daily-run-id", "QDR-20261228-abcdef01", "--bogus"});
            cases.add(new String[]{"status", "--trade-date", "not-a-date"});
            cases.add(new String[]{"status", "--run-id", "bad id"});
            cases.add(new String[]{"prereq", "--trade-date", "2026/12/28"});
            cases.add(new String[]{"prereq", "--trade-date", "2026-12-28", "--as-of", "not-iso"});
            cases.add(new String[]{"run", "--trade-date", "2026-12-28", "--pipeline", "P3_A3_X",
                    "--operator", "x".repeat(65)});
            for (String[] args : cases) {
                CliResult r = runCli(env("HAKIRA_GATEWAY_URL", gw.url()), args);
                assertEquals(2, r.code(), String.join(" ", args) + " -> " + r.out());
            }
            assertTrue(gw.requests.isEmpty(), "invalid args must not reach gateway: " + gw.requests);
        }
    }

    @Test
    void operatorResolutionUsesEnvAndRejectsEmpty() throws Exception {
        try (Gateway gw = new Gateway(r -> {
            if ("/login".equals(r.path())) return loginOk();
            if ("POST".equals(r.method()) && "/quant/automation/daily-runs".equals(r.path())) return ok(SUCCESS_DETAIL);
            return new Resp(404, "{}");
        })) {
            Map<String, String> base = env("HAKIRA_GATEWAY_URL", gw.url(), "A3_OPERATOR", "env-op");
            CliResult r1 = runCli(base, "run", "--trade-date", "2026-12-28", "--pipeline", "P3_A3_DAILY_DEFAULT");
            assertEquals(0, r1.code(), r1.out());
            assertEquals("env-op", api(gw).get(api(gw).size() - 1).userName());

            CliResult r2 = runCli(base, "run", "--trade-date", "2026-12-28", "--pipeline", "P3_A3_DAILY_DEFAULT",
                    "--operator", "cli-op");
            assertEquals(0, r2.code(), r2.out());
            assertEquals("cli-op", api(gw).get(api(gw).size() - 1).userName());

            int before = gw.requests.size();
            Map<String, String> noOp = env("HAKIRA_GATEWAY_URL", gw.url(), "A3_OPERATOR", "",
                    "USER", "", "SUDO_USER", "");
            CliResult missing = runCli(noOp, "run", "--trade-date", "2026-12-28", "--pipeline", "P3_A3_DAILY_DEFAULT");
            assertEquals(2, missing.code(), missing.out());
            assertEquals(before, gw.requests.size(), "missing operator must not call gateway");
        }
    }

    @Test
    void tickPrintsOutcomesAndMapsFailedAndLockBusy() throws Exception {
        String tickOkJson = "{\"asOf\":\"2026-12-27T23:00:00+08:00\",\"results\":["
                + "{\"pipelineDefinitionId\":\"P3_A3_DAILY_DEFAULT\",\"outcome\":\"ADVANCED\","
                + "\"dailyRunId\":\"QDR-1\",\"status\":\"RUNNING\"},"
                + "{\"pipelineDefinitionId\":\"P3_A3_OTHER\",\"outcome\":\"NOOP\"}]}";
        try (Gateway gw = new Gateway(r -> {
            if ("/login".equals(r.path())) return loginOk();
            if ("/quant/automation/tick".equals(r.path())) return ok(tickOkJson);
            return new Resp(404, "{}");
        })) {
            CliResult r = runCli(env("HAKIRA_GATEWAY_URL", gw.url()), "tick",
                    "--pipeline", "P3_A3_DAILY_DEFAULT", "--operator", "qa");
            assertEquals(0, r.code(), r.out());
            assertTrue(r.out().contains("outcome=ADVANCED"), r.out());
            assertTrue(r.out().contains("outcome=NOOP"), r.out());
            Recorded req = api(gw).get(0);
            assertEquals("POST", req.method());
            assertEquals("/quant/automation/tick", req.path());
            assertEquals("qa", req.userName());
            assertEquals("P3_A3_DAILY_DEFAULT",
                    OM.readTree(req.body()).path("pipelineDefinitionId").asText());
        }
        try (Gateway gw = new Gateway(r -> {
            if ("/login".equals(r.path())) return loginOk();
            if ("/quant/automation/tick".equals(r.path())) return ok(
                    "{\"results\":[{\"pipelineDefinitionId\":\"P3_A3_X\",\"outcome\":\"FAILED\","
                            + "\"status\":\"FAILED\",\"reason\":\"UPSTREAM_TIMEOUT\"}]}");
            return new Resp(404, "{}");
        })) {
            CliResult r = runCli(env("HAKIRA_GATEWAY_URL", gw.url()), "tick", "--operator", "qa");
            assertEquals(1, r.code(), r.out());
            assertTrue(r.out().contains("outcome=FAILED"), r.out());
            assertTrue(r.out().contains("reason=UPSTREAM_TIMEOUT"), r.out());
            JsonNode body = OM.readTree(api(gw).get(0).body());
            assertTrue(body.isObject() && body.isEmpty(), body.toString());
        }
        try (Gateway gw = new Gateway(r -> {
            if ("/login".equals(r.path())) return loginOk();
            if ("/quant/automation/tick".equals(r.path())) return ok(
                    "{\"results\":[{\"pipelineDefinitionId\":\"P3_A3_X\",\"outcome\":\"LOCK_BUSY\"}]}");
            return new Resp(404, "{}");
        })) {
            CliResult r = runCli(env("HAKIRA_GATEWAY_URL", gw.url()), "tick", "--operator", "qa");
            assertEquals(3, r.code(), r.out());
            assertTrue(r.out().contains("outcome=LOCK_BUSY"), r.out());
        }
    }

    @Test
    void retryCancelVerifyPathsBodiesAndExitCodes() throws Exception {
        String cancelDetail = "{\"dailyRun\":{\"dailyRunId\":\"QDR-20261228-abcdef01\",\"status\":\"CANCELLED\"},"
                + "\"counts\":{\"pendingConfirmation\":0}}";
        String verifyOk = "{\"replayId\":\"QCR-20261228-9abcdef0\",\"valid\":true,\"issueCount\":0,"
                + "\"manifestHash\":\"abc123\",\"reused\":false}";
        try (Gateway gw = new Gateway(r -> {
            if ("/login".equals(r.path())) return loginOk();
            if (r.path().endsWith("/retry")) return ok(SUCCESS_DETAIL);
            if (r.path().endsWith("/cancel")) return ok(cancelDetail);
            if (r.path().endsWith("/verify")) return ok(verifyOk);
            return new Resp(404, "{}");
        })) {
            String id = "QDR-20261228-abcdef01";
            CliResult retry = runCli(env("HAKIRA_GATEWAY_URL", gw.url()), "retry",
                    "--daily-run-id", id, "--operator", "qa");
            assertEquals(0, retry.code(), retry.out());
            CliResult cancel = runCli(env("HAKIRA_GATEWAY_URL", gw.url()), "cancel",
                    "--daily-run-id", id, "--reason", "stop now", "--operator", "qa");
            assertEquals(0, cancel.code(), cancel.out());
            CliResult verify = runCli(env("HAKIRA_GATEWAY_URL", gw.url()), "verify",
                    "--daily-run-id", id, "--operator", "qa");
            assertEquals(0, verify.code(), verify.out());
            assertTrue(verify.out().contains("replayId=QCR-20261228-9abcdef0"), verify.out());
            assertTrue(verify.out().contains("valid=true"), verify.out());
            assertTrue(verify.out().contains("issueCount=0"), verify.out());
            assertTrue(verify.out().contains("manifestHash=abc123"), verify.out());

            List<Recorded> calls = api(gw);
            assertEquals(3, calls.size());
            assertEquals("/quant/automation/daily-runs/" + id + "/retry", calls.get(0).path());
            assertEquals("POST", calls.get(0).method());
            assertEquals("qa", calls.get(1).userName());
            assertEquals("/quant/automation/daily-runs/" + id + "/cancel", calls.get(1).path());
            assertEquals("stop now", OM.readTree(calls.get(1).body()).path("reason").asText());
            assertEquals("/quant/automation/daily-runs/" + id + "/verify", calls.get(2).path());
            assertEquals("", calls.get(2).body());
            assertNotNull(calls.get(2).authorization());
        }
        try (Gateway gw = new Gateway(r -> {
            if ("/login".equals(r.path())) return loginOk();
            if (r.path().endsWith("/retry")) return ok(FAILED_DETAIL);
            if (r.path().endsWith("/verify")) return ok(
                    "{\"replayId\":\"QCR-bad\",\"valid\":false,\"issueCount\":3,\"manifestHash\":\"abcdef\"}");
            return new Resp(404, "{}");
        })) {
            String id = "QDR-20261228-abcdef01";
            CliResult retry = runCli(env("HAKIRA_GATEWAY_URL", gw.url()), "retry",
                    "--daily-run-id", id, "--operator", "qa");
            assertEquals(1, retry.code(), retry.out());
            assertTrue(retry.out().contains("status=FAILED"), retry.out());
            CliResult verify = runCli(env("HAKIRA_GATEWAY_URL", gw.url()), "verify",
                    "--daily-run-id", id, "--operator", "qa");
            assertEquals(1, verify.code(), verify.out());
            assertTrue(verify.out().contains("valid=false"), verify.out());
            assertTrue(verify.out().contains("replayId=QCR-bad"), verify.out());
            assertTrue(verify.out().contains("issueCount=3"), verify.out());
            assertTrue(verify.out().contains("manifestHash=abcdef"), verify.out());
        }
    }

    @Test
    void statusReadsOverviewRunDetailJsonAndPrintsNone() throws Exception {
        try (Gateway gw = new Gateway(r -> {
            if ("/login".equals(r.path())) return loginOk();
            if ("/quant/automation/overview".equals(r.path())) return ok(OVERVIEW);
            if ("/quant/automation/daily-runs/QDR-20261228-a1b2c3d4".equals(r.path())) return ok(WAITING_DETAIL);
            return new Resp(404, "{}");
        })) {
            CliResult ov = runCli(env("HAKIRA_GATEWAY_URL", gw.url()), "status",
                    "--trade-date", "2026-12-28");
            assertEquals(0, ov.code(), ov.out());
            Recorded req = api(gw).get(0);
            assertEquals("GET", req.method());
            assertEquals("/quant/automation/overview", req.path());
            assertTrue(req.query().contains("tradeDate=2026-12-28"), req.query());
            assertEquals("Bearer test-token", req.authorization());
            assertEquals(null, req.userName());
            assertTrue(ov.out().contains("tradeDate=2026-12-28"), ov.out());
            assertTrue(ov.out().contains("P3_A3_DAILY_DEFAULT latestRun=QDR-20261228-a1b2c3d4"), ov.out());
            assertTrue(ov.out().contains("status=WAITING_CONFIRMATION"), ov.out());
            assertTrue(ov.out().contains("currentStage=CHAIN_VERIFY"), ov.out());
            assertTrue(ov.out().contains("pending=2"), ov.out());
            assertTrue(ov.out().contains("latestReplay.valid=true"), ov.out());
            assertTrue(ov.out().contains("P3_A3_OTHER latestRun=none"), ov.out());

            CliResult filtered = runCli(env("HAKIRA_GATEWAY_URL", gw.url()), "status",
                    "--pipeline", "P3_A3_DAILY_DEFAULT");
            assertEquals(0, filtered.code(), filtered.out());
            Recorded f = api(gw).get(api(gw).size() - 1);
            assertTrue(f.query().contains("pipelineDefinitionId=P3_A3_DAILY_DEFAULT"), f.query());
            assertFalse(filtered.out().contains("P3_A3_OTHER"), filtered.out());
            assertTrue(filtered.out().contains("P3_A3_DAILY_DEFAULT"), filtered.out());

            CliResult detail = runCli(env("HAKIRA_GATEWAY_URL", gw.url()), "status",
                    "--run-id", "QDR-20261228-a1b2c3d4");
            assertEquals(0, detail.code(), detail.out());
            Recorded d = api(gw).get(api(gw).size() - 1);
            assertEquals("/quant/automation/daily-runs/QDR-20261228-a1b2c3d4", d.path());
            assertTrue(detail.out().contains("dailyRunId=QDR-20261228-a1b2c3d4"), detail.out());
            assertTrue(detail.out().contains("pendingConfirmation=2"), detail.out());
            assertTrue(detail.out().contains("latestReplay.valid=true"), detail.out());

            CliResult json = runCli(env("HAKIRA_GATEWAY_URL", gw.url()), "status",
                    "--run-id", "QDR-20261228-a1b2c3d4", "--json");
            assertEquals(0, json.code(), json.out());
            JsonNode jd = OM.readTree(json.out().trim());
            assertEquals("WAITING_CONFIRMATION", jd.path("dailyRun").path("status").asText());
        }
        try (Gateway gw = new Gateway(r -> {
            if ("/login".equals(r.path())) return loginOk();
            if ("/quant/automation/overview".equals(r.path())) return ok("{\"tradeDate\":\"2026-12-28\",\"pipelines\":[]}");
            return new Resp(404, "{}");
        })) {
            CliResult none = runCli(env("HAKIRA_GATEWAY_URL", gw.url()), "status",
                    "--trade-date", "2026-12-28");
            assertEquals(0, none.code(), none.out());
            assertTrue(none.out().toLowerCase().contains("none"), none.out());
        }
        try (Gateway gw = new Gateway(r -> {
            if ("/login".equals(r.path())) return loginOk();
            return bizErr("DAILY_RUN_NOT_FOUND: missing");
        })) {
            CliResult err = runCli(env("HAKIRA_GATEWAY_URL", gw.url()), "status",
                    "--run-id", "QDR-20261228-aaaaaaaa");
            assertEquals(1, err.code(), err.out());
            assertTrue(err.out().contains("DAILY_RUN_NOT_FOUND"), err.out());
        }
    }

    private static void installFakeBash(Path dir) throws Exception {
        Path bin = dir.resolve("bin");
        Files.createDirectories(bin);
        String script = String.join("\n",
                "#!/usr/bin/env python3",
                "import json, os, sys",
                "entry = {'args': sys.argv[1:]}",
                "with open(os.environ['A3_FAKE_BASH_LOG'], 'a', encoding='utf-8') as f:",
                "    print(json.dumps(entry), file=f, flush=True)",
                "print('FAKE_BASH_RUN ' + ' '.join(sys.argv[1:]), flush=True)",
                "tok = os.environ.get('A3_FAKE_BASH_FAIL_TOKEN', '')",
                "if tok and any(tok in a for a in sys.argv[1:]):",
                "    raise SystemExit(int(os.environ.get('A3_FAKE_BASH_FAIL_CODE', '1')))",
                "raise SystemExit(0)");
        Path bash = bin.resolve("bash");
        Files.writeString(bash, script + "\n", StandardCharsets.UTF_8);
        Files.setPosixFilePermissions(bash, PosixFilePermissions.fromString("rwxr-xr-x"));
    }

    private static List<List<String>> bashCalls(Path log) throws Exception {
        List<List<String>> out = new ArrayList<>();
        for (String line : Files.readAllLines(log, StandardCharsets.UTF_8)) {
            if (line.isBlank()) continue;
            JsonNode n = OM.readTree(line);
            List<String> args = new ArrayList<>();
            for (JsonNode x : n.get("args")) args.add(x.asText());
            out.add(args);
        }
        return out;
    }

    @Test
    void prereqRunsSubcommandsInOrderAndStopsOnFailure(@TempDir Path dir) throws Exception {
        Path log = dir.resolve("bash.log");
        Files.writeString(log, "", StandardCharsets.UTF_8);
        installFakeBash(dir);
        Map<String, String> env = env(
                "PATH", dir.resolve("bin") + ":" + System.getenv("PATH"),
                "A3_FAKE_BASH_LOG", log.toString());

        CliResult base = runCli(env, "prereq", "--trade-date", "2026-12-28");
        assertEquals(0, base.code(), base.out());
        List<List<String>> calls = bashCalls(log);
        assertEquals(2, calls.size(), calls.toString());
        assertEquals(List.of("scripts/bigdata-ops.sh", "daily-close", "--trade-date", "2026-12-28"), calls.get(0));
        assertEquals(List.of("scripts/b3-ops.sh", "daily", "--trade-date", "2026-12-28"), calls.get(1));
        assertTrue(base.out().contains("FAKE_BASH_RUN"), base.out());

        Files.writeString(log, "", StandardCharsets.UTF_8);
        CliResult full = runCli(env, "prereq", "--trade-date", "2026-12-28", "--collect",
                "--as-of", "2026-12-28T17:50:00+08:00");
        assertEquals(0, full.code(), full.out());
        calls = bashCalls(log);
        assertEquals(3, calls.size(), calls.toString());
        assertEquals(List.of("scripts/market-collect-daily.sh"), calls.get(0));
        assertEquals(List.of("scripts/bigdata-ops.sh", "daily-close", "--trade-date", "2026-12-28"), calls.get(1));
        assertEquals(List.of("scripts/b3-ops.sh", "daily", "--trade-date", "2026-12-28",
                "--as-of", "2026-12-28T17:50:00+08:00"), calls.get(2));

        Files.writeString(log, "", StandardCharsets.UTF_8);
        Map<String, String> failBudget = env(
                "PATH", dir.resolve("bin") + ":" + System.getenv("PATH"),
                "A3_FAKE_BASH_LOG", log.toString(),
                "A3_FAKE_BASH_FAIL_TOKEN", "bigdata-ops.sh",
                "A3_FAKE_BASH_FAIL_CODE", "3");
        CliResult failed = runCli(failBudget, "prereq", "--trade-date", "2026-12-28", "--collect");
        assertEquals(3, failed.code(), failed.out());
        calls = bashCalls(log);
        assertEquals(2, calls.size(), "must stop before b3: " + calls);

        Files.writeString(log, "", StandardCharsets.UTF_8);
        Map<String, String> failCollect = env(
                "PATH", dir.resolve("bin") + ":" + System.getenv("PATH"),
                "A3_FAKE_BASH_LOG", log.toString(),
                "A3_FAKE_BASH_FAIL_TOKEN", "market-collect-daily.sh",
                "A3_FAKE_BASH_FAIL_CODE", "1");
        CliResult failedCollect = runCli(failCollect, "prereq", "--trade-date", "2026-12-28", "--collect");
        assertEquals(1, failedCollect.code(), failedCollect.out());
        assertEquals(1, bashCalls(log).size());

        Files.writeString(log, "", StandardCharsets.UTF_8);
        CliResult bad = runCli(env, "prereq", "--trade-date", "2026-12-28", "--as-of", "not-iso");
        assertEquals(2, bad.code(), bad.out());
        assertTrue(bashCalls(log).isEmpty(), "invalid prereq args must not start subprocesses");
    }
}
