package com.hakira.ledger.spark.dataset;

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

/** PHASE3-07 research-ops CLI：真实 scripts/research-ops.sh + research_ops.py，fake docker 记录命令。 */
class ResearchOpsCliTest {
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
        String script = String.join("\n",
                "#!/usr/bin/env python3",
                "import json, os, sys",
                "args = sys.argv[1:]",
                "entry = {'args': args}",
                "if 'exec' in args:",
                "    entry['stdin'] = sys.stdin.read()",
                "with open(os.environ['RESEARCH_FAKE_DOCKER_LOG'], 'a', encoding='utf-8') as f:",
                "    f.write(json.dumps(entry) + '\\n')",
                "if 'exec' in args:",
                "    sys.stdout.write(os.environ.get('RESEARCH_FAKE_MYSQL_OUT', ''))",
                "    raise SystemExit(0)",
                "fail = os.environ.get('RESEARCH_FAKE_FAIL_CLASS', '')",
                "if fail and any(fail in a for a in args):",
                "    raise SystemExit(int(os.environ.get('RESEARCH_FAKE_FAIL_CODE', '1')))",
                "raise SystemExit(0)");
        Path docker = bin.resolve("docker");
        Files.writeString(docker, script + "\n", StandardCharsets.UTF_8);
        Files.setPosixFilePermissions(docker, PosixFilePermissions.fromString("rwxr-xr-x"));
        return bin;
    }

    private static Result runWith(Path dir, String failClass, String failCode, String mysqlOut,
                                  String... args) throws Exception {
        Path bin = fakeDocker(dir);
        Path log = dir.resolve("docker.log");
        Files.writeString(log, "", StandardCharsets.UTF_8);
        List<String> cmd = new ArrayList<>();
        cmd.add("bash");
        cmd.add(root().resolve("scripts/research-ops.sh").toString());
        cmd.addAll(List.of(args));
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.directory(root().toFile());
        pb.environment().put("PATH", bin + ":" + System.getenv("PATH"));
        pb.environment().put("RESEARCH_FAKE_DOCKER_LOG", log.toString());
        pb.environment().put("RESEARCH_FAKE_FAIL_CLASS", failClass);
        pb.environment().put("RESEARCH_FAKE_FAIL_CODE", failCode);
        pb.environment().put("RESEARCH_FAKE_MYSQL_OUT", mysqlOut);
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
        return runWith(dir, "", "1", "", args);
    }

    private static void assertPair(List<String> a, String key, String val) {
        int i = a.indexOf(key);
        assertTrue(i >= 0 && i + 1 < a.size(), "missing " + key + " in " + a);
        assertEquals(val, a.get(i + 1), key);
    }

    @Test
    void datasetBuildForwardsAllArgsAndPropagatesExitCodes(@TempDir Path dir) throws Exception {
        Result ok = run(dir, "dataset-build", "--as-of", "2026-12-25", "--from", "2026-01-05",
                "--triggered-by", "qa");
        assertEquals(0, ok.code(), ok.out());
        assertEquals(1, ok.calls().size());
        List<String> a = ok.calls().get(0);
        assertTrue(String.join(" ", a).contains("com.hakira.ledger.spark.job.ResearchDatasetBuildJob"), a.toString());
        assertPair(a, "--asOf", "2026-12-25");
        assertPair(a, "--from", "2026-01-05");
        assertPair(a, "--triggeredBy", "qa");
        assertTrue(a.contains("spark-job"));
        assertTrue(a.contains("/opt/spark/jars/hakira-ledger-spark-job.jar"));
        assertFalse(a.contains("--savepoint"));

        Result defaultFrom = run(dir, "dataset-build", "--as-of", "2026-12-25");
        assertPair(defaultFrom.calls().get(0), "--from", "2018-01-02");

        Result busy = runWith(dir, "ResearchDatasetBuildJob", "3", "", "dataset-build",
                "--as-of", "2026-12-25");
        assertEquals(3, busy.code());
        Result failed = runWith(dir, "ResearchDatasetBuildJob", "1", "", "dataset-build",
                "--as-of", "2026-12-25");
        assertEquals(1, failed.code());
    }

    @Test
    void datasetBuildArgumentErrorsReturnTwoWithoutDocker(@TempDir Path dir) throws Exception {
        Result badDate = run(dir, "dataset-build", "--as-of", "20261225");
        assertEquals(2, badDate.code());
        assertTrue(badDate.calls().isEmpty());
        Result missing = run(dir, "dataset-build");
        assertEquals(2, missing.code());
        Result reversed = run(dir, "dataset-build", "--as-of", "2026-12-25", "--from", "2026-12-26");
        assertEquals(2, reversed.code());
        assertTrue(reversed.calls().isEmpty());
    }

    @Test
    void industryImportIdentityRulesFailBeforeWriting(@TempDir Path dir) throws Exception {
        String base = "{\"standardCode\":\"SW2021\",\"standardName\":\"申万行业分类（2021版）\","
                + "\"standardVersion\":\"2021\",\"asOfDate\":\"2026-12-25\","
                + "\"authority\":\"MANUAL_SEED\",\"sourceName\":\"json-source\","
                + "\"nodes\":[{\"industryCode\":\"R1\",\"industryName\":\"根\",\"level\":1,\"parentCode\":null}],"
                + "\"members\":[]}";
        Path json = dir.resolve("sw.json");
        Files.writeString(json, base, StandardCharsets.UTF_8);
        Result conflict = run(dir, "industry-import", "--file", json.toString(), "--standard", "SW2021",
                "--as-of", "2026-12-25", "--source-name", "cli-source");
        assertEquals(1, conflict.code());
        assertTrue(conflict.out().contains("IDENTITY_FIELD_CONFLICT:sourceName"), conflict.out());

        String poc = "{\"standardCode\":\"SW2021\",\"standardName\":\"申万行业分类（2021版）\","
                + "\"standardVersion\":\"2021\",\"asOfDate\":\"2026-12-25\","
                + "\"authority\":\"PUBLIC_POC\",\"nodes\":[{\"industryCode\":\"R1\","
                + "\"industryName\":\"根\",\"level\":1,\"parentCode\":null}],\"members\":[]}";
        Path pocJson = dir.resolve("poc.json");
        Files.writeString(pocJson, poc, StandardCharsets.UTF_8);
        Result missingSource = run(dir, "industry-import", "--file", pocJson.toString(),
                "--standard", "SW2021", "--as-of", "2026-12-25");
        assertEquals(1, missingSource.code());
        assertTrue(missingSource.out().contains("MISSING_FIELD:sourceName"), missingSource.out());

        String official = poc.replace("PUBLIC_POC", "LICENSED_OFFICIAL")
                .replace("\"nodes\"", "\"sourceName\":\"official-src\",\"nodes\"");
        Path offJson = dir.resolve("official.json");
        Files.writeString(offJson, official, StandardCharsets.UTF_8);
        Result missingLicense = run(dir, "industry-import", "--file", offJson.toString(),
                "--standard", "SW2021", "--as-of", "2026-12-25");
        assertEquals(1, missingLicense.code());
        assertTrue(missingLicense.out().contains("MISSING_FIELD:licenseRef"), missingLicense.out());
        // 校验失败不写库（无 mysql 调用）
        assertTrue(conflict.calls().isEmpty() && missingSource.calls().isEmpty()
                && missingLicense.calls().isEmpty());

        Result missingArg = run(dir, "industry-import", "--file", json.toString());
        assertEquals(2, missingArg.code());
    }

    @Test
    void statusIsReadOnlyAndSelectsResearchTables(@TempDir Path dir) throws Exception {
        Result st = runWith(dir, "", "1", "x\n", "status", "--as-of", "2026-12-25");
        assertEquals(0, st.code(), st.out());
        assertTrue(st.calls().size() >= 3);
        for (List<String> call : st.calls()) {
            assertTrue(call.contains("exec") && !call.contains("run"), call.toString());
        }
        String allSql = String.join("\n", st.sqls());
        assertTrue(allSql.contains("quant_industry_snapshot"), allSql);
        assertTrue(allSql.contains("P3_R1_RESEARCH_DATA"), allSql);
        assertTrue(allSql.contains("DATASET_BUILD"), allSql);
        assertTrue(allSql.contains("quant_factor_batch"), allSql);
        assertTrue(st.sqls().stream().allMatch(s -> !s.toUpperCase().contains("INSERT ")
                && !s.toUpperCase().contains("UPDATE ") && !s.toUpperCase().contains("DELETE ")), allSql);
        Result bad = run(dir, "status", "--as-of", "2026/12/25");
        assertEquals(2, bad.code());
        Result unknown = run(dir, "nope");
        assertEquals(2, unknown.code());
    }
}