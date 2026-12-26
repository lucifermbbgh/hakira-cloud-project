package com.hakira.ledger.spark.b3;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** AC-16 B3OpsCliTest：真实调用 scripts/b3-ops.sh + b3_ops.py，用临时 fake docker 观察命令与退出码。 */
class B3OpsCliTest {
    private static final ObjectMapper OM = new ObjectMapper();

    private record Result(int code, String out, List<List<String>> calls, List<String> sqls) {}

    private static Path root() {
        Path p = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        while (p != null) {
            if (Files.exists(p.resolve("scripts/b3-ops.sh"))) return p;
            p = p.getParent();
        }
        throw new IllegalStateException("project root not found");
    }

    private static Path fakeDocker(Path dir) throws Exception {
        Path bin = dir.resolve("bin");
        Files.createDirectories(bin);
        String script = String.join("\n",
                "#!/usr/bin/env python3",
                "import json, os, sys",
                "args = sys.argv[1:]",
                "entry = {'args': args}",
                "if 'exec' in args:",
                "    entry['stdin'] = sys.stdin.read()",
                "with open(os.environ['B3_FAKE_DOCKER_LOG'], 'a', encoding='utf-8') as f:",
                "    f.write(json.dumps(entry) + '\\n')",
                "if 'exec' in args:",
                "    sys.stdout.write(os.environ.get('B3_FAKE_MYSQL_OUT', 'MySQL-TSV'))",
                "    raise SystemExit(0)",
                "fail = os.environ.get('B3_FAKE_FAIL_CLASS', '')",
                "if fail and any(fail in a for a in args):",
                "    raise SystemExit(int(os.environ.get('B3_FAKE_FAIL_CODE', '1')))",
                "raise SystemExit(0)");
        Path docker = bin.resolve("docker");
        Files.writeString(docker, script + "\n", StandardCharsets.UTF_8);
        Files.setPosixFilePermissions(docker, PosixFilePermissions.fromString("rwxr-xr-x"));
        return bin;
    }

    private static Result run(Path dir, String... args) throws Exception {
        return run(dir, MapEnv.empty(), args);
    }

    private record MapEnv(String failClass, String failCode, String mysqlOut) {
        static MapEnv empty() { return new MapEnv("", "1", "MySQL-TSV"); }
    }

    private static Result run(Path dir, MapEnv extra, String... args) throws Exception {
        Path bin = fakeDocker(dir);
        Path log = dir.resolve("docker.log");
        Files.writeString(log, "", StandardCharsets.UTF_8);
        List<String> cmd = new ArrayList<>();
        cmd.add("bash"); cmd.add(root().resolve("scripts/b3-ops.sh").toString());
        cmd.addAll(List.of(args));
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.directory(root().toFile());
        pb.environment().put("PATH", bin + ":" + System.getenv("PATH"));
        pb.environment().put("B3_FAKE_DOCKER_LOG", log.toString());
        pb.environment().put("B3_FAKE_FAIL_CLASS", extra.failClass());
        pb.environment().put("B3_FAKE_FAIL_CODE", extra.failCode());
        pb.environment().put("B3_FAKE_MYSQL_OUT", extra.mysqlOut());
        pb.redirectErrorStream(true);
        Process p = pb.start();
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertTrue(p.waitFor(30, TimeUnit.SECONDS), "b3-ops CLI timed out: " + out);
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

    private static List<String> flatten(List<List<String>> calls) {
        List<String> out = new ArrayList<>(); for (List<String> c : calls) out.add(String.join(" ", c)); return out;
    }

    private static void assertPair(List<String> a, String key, String val) {
        int i = a.indexOf(key); assertTrue(i >= 0 && i + 1 < a.size(), "missing " + key + " in " + a);
        assertEquals(val, a.get(i + 1), key);
    }

    @Test
    void stageCommandsAndDailyForwardAllArgsInOrder(@TempDir Path dir) throws Exception {
        Result audit = run(dir, "audit-full", "--trade-date", "2026-12-25", "--triggered-by", "alice");
        assertEquals(0, audit.code()); assertEquals(1, audit.calls().size());
        List<String> a = audit.calls().get(0);
        assertTrue(String.join(" ", a).contains("com.hakira.ledger.spark.job.DailyFullAuditJob"), a.toString());
        assertPair(a, "--tradeDate", "2026-12-25"); assertPair(a, "--triggeredBy", "alice");
        assertFalse(a.contains("--asOf")); assertFalse(a.contains("--strict"));

        Result market = run(dir, "market-quality", "--trade-date", "2026-12-25",
                "--as-of", "2026-12-25T18:00:00+08:00", "--triggered-by", "bob");
        assertEquals(0, market.code()); List<String> m = market.calls().get(0);
        assertTrue(String.join(" ", m).contains("DailyMarketQualityJob"));
        assertPair(m, "--asOf", "2026-12-25T18:00:00+08:00"); assertPair(m, "--triggeredBy", "bob");

        Result rec = run(dir, "reconcile", "--trade-date", "2026-12-25", "--strict", "--triggered-by", "carol");
        assertEquals(0, rec.code()); List<String> r = rec.calls().get(0);
        assertTrue(String.join(" ", r).contains("DailyReconcileJob"));
        assertTrue(r.contains("--strict")); assertPair(r, "--triggeredBy", "carol");
        Result recNoStrict = run(dir, "reconcile", "--trade-date", "2026-12-25");
        assertEquals(0, recNoStrict.code()); assertFalse(recNoStrict.calls().get(0).contains("--strict"));

        Result daily = run(dir, "daily", "--trade-date", "2026-12-25", "--triggered-by", "dave");
        assertEquals(0, daily.code()); assertEquals(3, daily.calls().size());
        assertTrue(String.join(" ", daily.calls().get(0)).contains("DailyFullAuditJob"));
        assertTrue(String.join(" ", daily.calls().get(1)).contains("DailyMarketQualityJob"));
        assertTrue(String.join(" ", daily.calls().get(2)).contains("DailyReconcileJob"));
        List<String> dm = daily.calls().get(1);
        int ai = dm.indexOf("--asOf"); assertTrue(ai >= 0 && ai + 1 < dm.size());
        assertTrue(dm.get(ai + 1).matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}\\.\\d{3}\\+08:00"), dm.get(ai + 1));
        assertFalse(dm.contains("--strict")); assertEquals("compose", daily.calls().get(0).get(0));
    }

    @Test
    void dailyStopsAtFirstNonZeroAndPropagatesExitCode(@TempDir Path dir) throws Exception {
        MapEnv failMarket = new MapEnv("DailyMarketQualityJob", "7", "MySQL-TSV");
        Result r = run(dir, failMarket, "daily", "--trade-date", "2026-12-25", "--triggered-by", "it");
        assertEquals(7, r.code()); assertEquals(2, r.calls().size());
        assertTrue(String.join(" ", r.calls().get(0)).contains("DailyFullAuditJob"));
        assertTrue(String.join(" ", r.calls().get(1)).contains("DailyMarketQualityJob"));
        assertFalse(flatten(r.calls()).stream().anyMatch(c -> c.contains("DailyReconcileJob")));
        MapEnv failAudit = new MapEnv("DailyFullAuditJob", "5", "MySQL-TSV");
        Result r2 = run(dir, failAudit, "daily", "--trade-date", "2026-12-25");
        assertEquals(5, r2.code()); assertEquals(1, r2.calls().size());
    }

    @Test
    void invalidArgsExit2AndNeverCallDocker(@TempDir Path dir) throws Exception {
        Result badOpt = run(dir, "audit-full", "--trade-date", "2026-12-25", "--run-mode", "BACKFILL");
        assertEquals(2, badOpt.code()); assertEquals(0, badOpt.calls().size());
        Result missingDate = run(dir, "audit-full");
        assertEquals(2, missingDate.code()); assertEquals(0, missingDate.calls().size());
        Result badMarket = run(dir, "market-quality", "--trade-date", "2026-12-25", "--strict");
        assertEquals(2, badMarket.code()); assertEquals(0, badMarket.calls().size());
        Result unknown = run(dir, "wat");
        assertEquals(2, unknown.code()); assertEquals(0, unknown.calls().size());
    }

    @Test
    void statusAndCutoverQueriesAreReadOnlyMysqlSelects(@TempDir Path dir) throws Exception {
        Result status = run(dir, "status", "--trade-date", "2026-12-25");
        assertEquals(0, status.code()); assertEquals(1, status.sqls().size());
        String sql = status.sqls().get(0); assertTrue(sql.contains("SELECT "));
        assertFalse(sql.toUpperCase().matches("(?s).*\\b(INSERT|UPDATE|DELETE|ALTER|DROP|TRUNCATE)\\b.*"));
        Result cutover = run(dir, "cutover-status");
        assertEquals(0, cutover.code()); assertEquals(2, cutover.sqls().size());
        assertTrue(cutover.sqls().get(0).contains("audit_rule"));
        assertTrue(cutover.sqls().get(1).contains("AUDIT_FULL"));
        assertTrue(cutover.sqls().stream().allMatch(s -> s.trim().toUpperCase().startsWith("SELECT")));
    }
}