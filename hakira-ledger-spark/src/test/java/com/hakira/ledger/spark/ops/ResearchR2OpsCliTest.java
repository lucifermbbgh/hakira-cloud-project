package com.hakira.ledger.spark.ops;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PHASE3-08 research-ops R2 subcommands: real scripts/research-ops.sh + research_ops.py,
 * fake docker binary capturing spark-submit / mysql calls (no dev/DB writes).
 */
class ResearchR2OpsCliTest {
    private static final ObjectMapper OM = new ObjectMapper();

    private record Result(int code, String out, List<List<String>> calls, List<String> sqls) {}

    private static Path root() {
        Path p = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        while (p != null) {
            if (Files.exists(p.resolve("scripts/research-ops.sh"))) return p;
            p = p.getParent();
        }
        throw new IllegalStateException("project root not found");
    }

    private static Path fakeDocker(Path dir) throws Exception {
        Path bin = dir.resolve("bin");
        Files.createDirectories(bin);
        List<String> lines = List.of(
                "#!/usr/bin/env python3",
                "import json, os, sys",
                "args = sys.argv[1:]",
                "entry = {'args': args}",
                "if 'exec' in args:",
                "    entry['stdin'] = sys.stdin.read()",
                "with open(os.environ['RESEARCH_FAKE_DOCKER_LOG'], 'a', encoding='utf-8') as f:",
                "    f.write(json.dumps(entry) + '\\n')",
                "if 'exec' in args:",
                "    sql = entry.get('stdin', '')",
                "    ft = os.environ.get('RESEARCH_FAKE_MYSQL_FAIL_TOKEN', '')",
                "    if ft and ft in sql:",
                "        sys.stderr.write('fake mysql error\\n')",
                "        raise SystemExit(1)",
                "    if 'SELECT status FROM quant_' in sql:",
                "        st = os.environ.get('RESEARCH_FAKE_OBJECT_STATUS', '')",
                "        if st and st != '__MISSING__':",
                "            sys.stdout.write(st + '\\n')",
                "    else:",
                "        sys.stdout.write(os.environ.get('RESEARCH_FAKE_MYSQL_OUT', ''))",
                "    raise SystemExit(0)",
                "fail = os.environ.get('RESEARCH_FAKE_FAIL_CLASS', '')",
                "if fail and any(fail in a for a in args):",
                "    sys.stdout.write('fake spark stdout\\n')",
                "    sys.stderr.write('fake spark stderr\\n')",
                "    raise SystemExit(int(os.environ.get('RESEARCH_FAKE_FAIL_CODE', '1')))",
                "raise SystemExit(0)");
        Path docker = bin.resolve("docker");
        Files.writeString(docker, String.join("\n", lines) + "\n", StandardCharsets.UTF_8);
        Files.setPosixFilePermissions(docker, PosixFilePermissions.fromString("rwxr-xr-x"));
        return bin;
    }

    private static Result runWith(Path dir, Map<String, String> env, String... args) throws Exception {
        Path bin = fakeDocker(dir);
        Path log = dir.resolve("docker.log");
        Files.writeString(log, "", StandardCharsets.UTF_8);
        List<String> cmd = new ArrayList<>();
        cmd.add("bash");
        cmd.add(root().resolve("scripts/research-ops.sh").toString());
        cmd.addAll(List.of(args));
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.directory(root().toFile());
        Map<String, String> env2 = new LinkedHashMap<>();
        env2.put("PATH", bin + ":" + System.getenv("PATH"));
        env2.put("RESEARCH_FAKE_DOCKER_LOG", log.toString());
        env2.put("RESEARCH_FAKE_OBJECT_STATUS", "");
        env2.put("RESEARCH_FAKE_MYSQL_OUT", "");
        env2.put("RESEARCH_FAKE_MYSQL_FAIL_TOKEN", "");
        env2.put("RESEARCH_FAKE_FAIL_CLASS", "");
        env2.put("RESEARCH_FAKE_FAIL_CODE", "1");
        env2.put("USER", "ops-tester");
        env2.putAll(env);
        pb.environment().putAll(env2);
        pb.redirectErrorStream(true);
        Process p = pb.start();
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertTrue(p.waitFor(30, TimeUnit.SECONDS), "research-ops CLI timed out: " + out);
        List<List<String>> calls = new ArrayList<>();
        List<String> sqls = new ArrayList<>();
        for (String line : Files.readAllLines(log, StandardCharsets.UTF_8)) {
            if (line.isBlank()) continue;
            JsonNode n = OM.readTree(line);
            List<String> a = new ArrayList<>();
            for (JsonNode x : n.get("args")) a.add(x.asText());
            calls.add(a);
            if (n.has("stdin")) sqls.add(n.get("stdin").asText());
        }
        return new Result(p.exitValue(), out, calls, sqls);
    }

    private static Result run(Path dir, String... args) throws Exception {
        return runWith(dir, Map.of(), args);
    }

    private static void assertPair(List<String> a, String key, String val) {
        int i = a.indexOf(key);
        assertTrue(i >= 0 && i + 1 < a.size(), "missing " + key + " in " + a);
        assertEquals(val, a.get(i + 1), key);
    }

    private static List<String> sparkCall(Result r) {
        return r.calls().stream().filter(c -> !c.contains("exec")).findFirst()
                .orElseThrow(() -> new AssertionError("no compose/spark call in: " + r.out()));
    }

    private static boolean isReadOnlySql(String sql) {
        String u = sql.toUpperCase();
        return !u.contains("INSERT ") && !u.contains("UPDATE ") && !u.contains("DELETE ")
                && !u.contains("ALTER ") && !u.contains("DROP ") && !u.contains("TRUNCATE ");
    }

    @Test
    void factorPanelBuildPrechecksStatusThenRunsAlignedSparkCli(@TempDir Path dir) throws Exception {
        Result r = runWith(dir, Map.of("RESEARCH_FAKE_OBJECT_STATUS", "REQUESTED"),
                "factor-panel-build", "--panel", "FP-20261225-a1b2c3d4", "--triggered-by", "qa");
        assertEquals(0, r.code(), r.out());
        assertEquals(2, r.calls().size(), r.out());
        assertTrue(r.calls().get(0).contains("exec"));
        assertEquals("SELECT status FROM quant_factor_panel WHERE panel_id='FP-20261225-a1b2c3d4' LIMIT 1;",
                r.sqls().get(0).trim());
        List<String> a = sparkCall(r);
        assertEquals("compose", a.get(0));
        assertTrue(a.containsAll(List.of("--profile", "jobs", "run", "--rm", "spark-job")), a.toString());
        assertPair(a, "--class", "com.hakira.ledger.spark.job.ResearchFactorPanelJob");
        assertPair(a, "--panelId", "FP-20261225-a1b2c3d4");
        assertPair(a, "--triggeredBy", "qa");
        assertPair(a, "--master", "local[2]");
        assertTrue(a.contains("/opt/spark/bin/spark-submit"));
        assertTrue(a.contains("/opt/spark/jars/hakira-ledger-spark-job.jar"));
        assertTrue(a.contains("spark.ui.enabled=false"));
        assertTrue(a.contains("spark.sql.session.timeZone=Asia/Shanghai"));
        assertTrue(a.contains("spark.driver.memory=512m"));
    }

    @Test
    void allR2JobKindsMapToTheirSparkMainAndIdArg(@TempDir Path dir) throws Exception {
        record KindCase(String cmd, String flag, String id, String idFlag, String cls, String table) {}
        List<KindCase> cases = List.of(
                new KindCase("factor-panel-build", "--panel", "FP-1", "--panelId",
                        "com.hakira.ledger.spark.job.ResearchFactorPanelJob", "quant_factor_panel"),
                new KindCase("factor-validate", "--validation", "VL-1", "--validationId",
                        "com.hakira.ledger.spark.job.ResearchFactorValidationJob", "quant_factor_validation"),
                new KindCase("factor-correlate", "--correlation", "FC-1", "--correlationId",
                        "com.hakira.ledger.spark.job.ResearchFactorCorrelationJob", "quant_factor_correlation"),
                new KindCase("backtest", "--backtest", "BT-1", "--backtestId",
                        "com.hakira.ledger.spark.job.ResearchBacktestJob", "quant_backtest_run"));
        for (KindCase c : cases) {
            Result r = runWith(dir, Map.of("RESEARCH_FAKE_OBJECT_STATUS", "FAILED"),
                    c.cmd(), c.flag(), c.id());
            assertEquals(0, r.code(), r.out());
            assertEquals(2, r.calls().size(), r.out());
            String sql = r.sqls().get(0);
            assertTrue(sql.contains("FROM " + c.table()), sql);
            assertTrue(sql.contains("'" + c.id() + "'"), sql);
            List<String> a = sparkCall(r);
            assertPair(a, "--class", c.cls());
            assertPair(a, c.idFlag(), c.id());
            assertPair(a, "--triggeredBy", "ops-tester");
        }
    }

    @Test
    void successObjectExitsZeroWithoutSparkRun(@TempDir Path dir) throws Exception {
        Result r = runWith(dir, Map.of("RESEARCH_FAKE_OBJECT_STATUS", "SUCCESS"),
                "backtest", "--backtest", "BT-DONE");
        assertEquals(0, r.code(), r.out());
        assertEquals(1, r.calls().size(), r.out());
        assertTrue(r.calls().get(0).contains("exec"));
        assertTrue(r.out().toLowerCase().contains("success"), r.out());
    }

    @Test
    void unknownOrMalformedIdExitsTwoWithoutSpark(@TempDir Path dir) throws Exception {
        Result unknown = runWith(dir, Map.of(), "factor-panel-build", "--panel", "FP-NOPE");
        assertEquals(2, unknown.code(), unknown.out());
        assertEquals(1, unknown.calls().size());
        assertTrue(unknown.out().contains("unknown"), unknown.out());
        Result malformed = run(dir, "factor-panel-build", "--panel", "FP-1; DROP TABLE x");
        assertEquals(2, malformed.code(), malformed.out());
        assertTrue(malformed.calls().isEmpty(), malformed.out());
    }

    @Test
    void argumentErrorsReturnTwoBeforeDocker(@TempDir Path dir) throws Exception {
        List<String[]> cases = List.of(
                new String[]{"factor-panel-build"},
                new String[]{"factor-panel-build", "--panel"},
                new String[]{"factor-validate", "--validation"},
                new String[]{"factor-correlate", "--correlation"},
                new String[]{"backtest", "--backtest"},
                new String[]{"factor-validate", "--panel", "FP-1"},
                new String[]{"backtest", "--backtest", "BT-1", "--bogus", "x"},
                new String[]{"factor-correlate", "--correlation=FC-1", "extra"});
        for (String[] args : cases) {
            Result r = run(dir, args);
            assertEquals(2, r.code(), r.out());
            assertTrue(r.calls().isEmpty(), r.out());
        }
    }

    @Test
    void sparkExitCodesPropagateAndUnexpectedOnesBecomeOne(@TempDir Path dir) throws Exception {
        for (String code : List.of("1", "2", "3")) {
            Result r = runWith(dir, Map.of("RESEARCH_FAKE_OBJECT_STATUS", "REQUESTED",
                            "RESEARCH_FAKE_FAIL_CLASS", "ResearchBacktestJob",
                            "RESEARCH_FAKE_FAIL_CODE", code),
                    "backtest", "--backtest", "BT-1");
            assertEquals(Integer.parseInt(code), r.code(), r.out());
            assertTrue(r.out().contains("fake spark stdout"), r.out());
        }
        Result weird = runWith(dir, Map.of("RESEARCH_FAKE_OBJECT_STATUS", "REQUESTED",
                        "RESEARCH_FAKE_FAIL_CLASS", "ResearchBacktestJob",
                        "RESEARCH_FAKE_FAIL_CODE", "7"),
                "backtest", "--backtest", "BT-1");
        assertEquals(1, weird.code(), weird.out());
    }

    @Test
    void envOverridesSelectJobMainClass(@TempDir Path dir) throws Exception {
        Result r = runWith(dir, Map.of("RESEARCH_FAKE_OBJECT_STATUS", "REQUESTED",
                "RESEARCH_R2_PANEL_JOB_CLASS", "example.AltPanelJob"),
                "factor-panel-build", "--panel", "FP-1");
        assertEquals(0, r.code(), r.out());
        assertPair(sparkCall(r), "--class", "example.AltPanelJob");
        Result p = runWith(dir, Map.of("RESEARCH_FAKE_OBJECT_STATUS", "REQUESTED",
                "RESEARCH_R2_JOB_PACKAGE", "com.hakira.ledger.spark.r2"),
                "factor-validate", "--validation", "VL-1");
        assertEquals(0, p.code(), p.out());
        assertPair(sparkCall(p), "--class", "com.hakira.ledger.spark.r2.ResearchFactorValidationJob");
    }

    @Test
    void statusByTypeIsReadOnlyAndListsObjectAndLedger(@TempDir Path dir) throws Exception {
        record KindCase(String kind, String table, String prefix) {}
        List<KindCase> cases = List.of(
                new KindCase("panel", "quant_factor_panel", "P3_R2_FP:"),
                new KindCase("validation", "quant_factor_validation", "P3_R2_VAL:"),
                new KindCase("correlation", "quant_factor_correlation", "P3_R2_CORR:"),
                new KindCase("backtest", "quant_backtest_run", "P3_R2_BT:"),
                new KindCase("experiment", "quant_experiment", null),
                new KindCase("report", "quant_research_report", null));
        for (KindCase c : cases) {
            Result r = runWith(dir, Map.of("RESEARCH_FAKE_MYSQL_OUT", "col1\tcol2\n"),
                    "status", "--type", c.kind(), "--limit", "5");
            assertEquals(0, r.code(), r.out());
            assertFalse(r.calls().isEmpty());
            for (List<String> call : r.calls()) {
                assertTrue(call.contains("exec"), call.toString());
                assertFalse(call.contains("run"), call.toString());
            }
            for (String sql : r.sqls()) assertTrue(isReadOnlySql(sql), sql);
            String all = String.join("\n", r.sqls());
            assertTrue(all.contains("FROM " + c.table()), all);
            assertTrue(all.contains("LIMIT 5"), all);
            assertTrue(r.out().contains("col1\tcol2"), r.out());
            if (c.prefix() != null) {
                assertEquals(2, r.calls().size(), r.out());
                assertTrue(all.contains("quant_pipeline_run"), all);
                assertTrue(all.contains("quant_pipeline_run_attempt"), all);
                assertTrue(all.contains(c.prefix()), all);
            } else {
                assertEquals(1, r.calls().size(), r.out());
            }
        }
    }

    @Test
    void statusTypeAndLimitValidation(@TempDir Path dir) throws Exception {
        List<String[]> cases = List.of(
                new String[]{"status", "--type", "all"},
                new String[]{"status", "--type", "strategy"},
                new String[]{"status", "--limit", "0"},
                new String[]{"status", "--limit", "abc"},
                new String[]{"status", "--limit", "1.5"},
                new String[]{"status", "--limit", "-1"});
        for (String[] args : cases) {
            Result r = run(dir, args);
            assertEquals(2, r.code(), r.out());
            assertTrue(r.calls().isEmpty(), r.out());
        }
    }

    @Test
    void defaultStatusKeepsPhase307AndAddsR2ReadOnlySummary(@TempDir Path dir) throws Exception {
        Result r = runWith(dir, Map.of("RESEARCH_FAKE_MYSQL_OUT", "x\n"),
                "status", "--as-of", "2026-12-25");
        assertEquals(0, r.code(), r.out());
        for (List<String> call : r.calls()) {
            assertTrue(call.contains("exec"), call.toString());
            assertFalse(call.contains("run"), call.toString());
        }
        for (String sql : r.sqls()) assertTrue(isReadOnlySql(sql), sql);
        String all = String.join("\n", r.sqls());
        assertTrue(all.contains("quant_industry_snapshot"), all);
        assertTrue(all.contains("P3_R1_RESEARCH_DATA"), all);
        assertTrue(all.contains("DATASET_BUILD"), all);
        assertTrue(all.contains("quant_factor_batch"), all);
        assertTrue(all.contains("quant_factor_panel"), all);
        assertTrue(all.contains("P3_R2_FP:"), all);
        assertTrue(all.contains("quant_research_report"), all);
    }

    @Test
    void defaultStatusSurvivesMissingPhase45Tables(@TempDir Path dir) throws Exception {
        Result r = runWith(dir, Map.of("RESEARCH_FAKE_MYSQL_OUT", "x\n",
                        "RESEARCH_FAKE_MYSQL_FAIL_TOKEN", "quant_factor_panel"),
                "status", "--as-of", "2026-12-25");
        assertEquals(0, r.code(), r.out());
        assertTrue(r.out().contains("PHASE3-08 R2 status skipped"), r.out());
    }
}
