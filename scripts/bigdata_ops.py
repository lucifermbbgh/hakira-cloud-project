#!/usr/bin/env python3
"""PHASE3-02 B0 运维入口（实际由 scripts/bigdata-ops.sh 调用）。

子命令：init-topics / init-volumes / stream-up / stream-status / stream-cancel /
        replay / daily-close / reconcile-runs / resolve-dlq / status
"""
from __future__ import annotations

import json
import os
import subprocess
import sys
import time
import urllib.error
import urllib.request

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
os.chdir(ROOT)
FLINK_URL = os.getenv("FLINK_REST_URL", "http://127.0.0.1:18081").rstrip("/")
MYSQL_CONTAINER = os.getenv("MYSQL_CONTAINER", "hakira_ledger_mysql")
KAFKA_CONTAINER = os.getenv("KAFKA_CONTAINER", "hakira_ledger_kafka")
JM_CONTAINER = os.getenv("FLINK_JM_CONTAINER", "hakira_ledger_flink_jobmanager")
DB_NAME = os.getenv("HAKIRA_DB_NAME", "hakira_ledger_dev")
LIVE_JOB_NAME = "b0-stream-ingest-normalize"
JOB_JAR = "/opt/flink/hakira-ledger-flink/target/hakira-ledger-flink-job.jar"
MAIN_CLASS = "com.hakira.ledger.flink.job.StreamIngestJob"
SPARK_CLASS = "com.hakira.ledger.spark.job.DailyStreamCloseJob"
BOOL_FLAGS = {"savepoint"}

TOPICS = [
    ("trade-events", 2592000000),
    ("audit-events", 2592000000),
    ("market-quote", 604800000),
    ("announcement-events", 2592000000),
    ("alert-events", 2592000000),
]


def user():
    return os.getenv("USER") or os.getenv("SUDO_USER") or "ops"


def run(cmd, input_text=None, timeout=None):
    return subprocess.run(cmd, input=input_text, text=True, capture_output=True, timeout=timeout)


def must(cmd, input_text=None, timeout=None):
    p = run(cmd, input_text=input_text, timeout=timeout)
    if p.returncode != 0:
        raise RuntimeError("command failed (%s): %s\n%s" % (p.returncode, " ".join(cmd), (p.stderr or p.stdout or "")[-2000:]))
    return p


def mysql(sql, timeout=30):
    p = run(["docker", "exec", "-i", MYSQL_CONTAINER, "mysql", "-uroot", "-proot", "-N", "-B", DB_NAME],
            input_text=sql, timeout=timeout)
    if p.returncode != 0:
        raise RuntimeError("mysql failed: " + (p.stderr or p.stdout or "").strip()[:800])
    return p.stdout.strip()


def sql_str(s):
    return "'" + str(s).replace("\\", "\\\\").replace("'", "''") + "'"


def parse_opts(args):
    opts = {}
    i = 0
    while i < len(args):
        a = args[i]
        if not a.startswith("--"):
            raise SystemExit("unexpected argument: " + a)
        if "=" in a:
            k, v = a[2:].split("=", 1)
            if k in BOOL_FLAGS:
                v = v.strip().lower() not in ("0", "false", "no", "off")
        else:
            k = a[2:]
            if k in BOOL_FLAGS:
                opts[k] = True
                i += 1
                continue
            i += 1
            if i >= len(args):
                raise SystemExit("missing value for --" + k)
            v = args[i]
        opts[k] = v
        i += 1
    return opts


def http_json(path, timeout=8):
    with urllib.request.urlopen(FLINK_URL + path, timeout=timeout) as r:
        return json.loads(r.read().decode("utf-8"))


def flink_overview():
    try:
        return http_json("/jobs/overview").get("jobs", [])
    except Exception:
        return None


def flink_job_status(jid):
    try:
        d = http_json("/jobs/" + jid)
        return d.get("status") or d.get("state")
    except urllib.error.HTTPError as e:
        if e.code == 404:
            return "NOT_FOUND"
        return None
    except Exception:
        return None


def init_topics(_opts):
    base = ["docker", "exec", KAFKA_CONTAINER, "/opt/kafka/bin/kafka-topics.sh", "--bootstrap-server", "kafka:9092"]
    print("[init-topics] waiting for Kafka ...")
    for _ in range(30):
        p = run(base + ["--list"], timeout=20)
        if p.returncode == 0:
            break
        time.sleep(2)
    else:
        raise RuntimeError("Kafka not ready after 60s")
    for topic, retention in TOPICS:
        p = run(base + ["--create", "--if-not-exists", "--topic", topic, "--partitions", "1",
                        "--replication-factor", "1", "--config", "retention.ms=%d" % retention,
                        "--config", "cleanup.policy=delete"])
        if p.returncode != 0:
            raise RuntimeError("create topic %s failed: %s" % (topic, (p.stderr or p.stdout)[-500:]))
    cfg = ["docker", "exec", KAFKA_CONTAINER, "/opt/kafka/bin/kafka-configs.sh", "--bootstrap-server", "kafka:9092"]
    for topic, retention in TOPICS:
        must(cfg + ["--alter", "--entity-type", "topics", "--entity-name", topic,
                    "--add-config", "retention.ms=%d,cleanup.policy=delete" % retention])
    d = must(base + ["--describe"])
    print(d.stdout)
    for topic, retention in TOPICS:
        if topic not in d.stdout:
            raise RuntimeError("describe missing topic: " + topic)
    print("[init-topics] OK: 5 topics explicit retention (30d/7d)")
    return 0


def init_volumes(_opts):
    uid = os.getenv("FLINK_UID", "9999")
    gid = os.getenv("FLINK_GID", "9999")
    for vol in ("hakira_ledger_flink_ckpt", "hakira_ledger_flink_savepoints"):
        must(["docker", "volume", "create", vol])
    must(["docker", "run", "--rm",
          "-v", "hakira_ledger_flink_ckpt:/flink/checkpoint",
          "-v", "hakira_ledger_flink_savepoints:/flink/savepoints",
          "busybox:latest", "sh", "-c",
          "mkdir -p /flink/checkpoint /flink/savepoints && chown -R %s:%s /flink" % (uid, gid)])
    p = must(["docker", "run", "--rm",
              "-v", "hakira_ledger_flink_ckpt:/flink/checkpoint",
              "-v", "hakira_ledger_flink_savepoints:/flink/savepoints",
              "busybox:latest", "sh", "-c",
              "stat -c '%u:%g %n' /flink/checkpoint /flink/savepoints"])
    print(p.stdout)
    print("[init-volumes] OK (FLINK_UID=%s FLINK_GID=%s)" % (uid, gid))
    return 0


def stream_up(_opts):
    reconcile_runs({})
    jobs = flink_overview()
    if jobs is None:
        raise RuntimeError("Flink REST not reachable: " + FLINK_URL)
    for j in jobs:
        if j.get("name") == LIVE_JOB_NAME and j.get("state") == "RUNNING":
            print("[stream-up] already RUNNING: jid=%s" % j.get("jid"))
            return 0
    if not os.path.isfile("hakira-ledger-flink/target/hakira-ledger-flink-job.jar"):
        raise RuntimeError("missing hakira-ledger-flink/target/hakira-ledger-flink-job.jar (run mvn package first)")
    p = run(["docker", "exec", JM_CONTAINER, "flink", "run", "-d", "-m", "flink-jobmanager:8081",
             "-c", MAIN_CLASS, JOB_JAR, "--mode", "LIVE", "--triggeredBy", user()])
    print(p.stdout)
    if p.stderr:
        print(p.stderr, file=sys.stderr)
    if p.returncode != 0:
        raise RuntimeError("stream-up submit failed: " + p.stdout[-500:])
    for _ in range(20):
        out = mysql("SELECT run_id, attempt, status FROM stream_job_run WHERE job_code='STREAM_INGEST_NORMALIZE' "
                    "AND run_mode='LIVE' ORDER BY created_at DESC, attempt DESC LIMIT 1;")
        if out:
            parts = out.splitlines()[0].split("\t")
            if len(parts) >= 3 and parts[2] == "RUNNING":
                print("[stream-up] RUNNING runId=%s attempt=%s" % (parts[0], parts[1]))
                return 0
        time.sleep(1.5)
    print("[stream-up] submitted, but ledger RUNNING not observed yet; check stream-status", file=sys.stderr)
    return 0


def stream_status(_opts):
    p = run(["docker", "ps", "--filter", "name=hakira_ledger_flink", "--format", "{{.Names}}|{{.Status}}"])
    print("== flink containers ==")
    print(p.stdout.strip())
    jobs = flink_overview()
    print("== Flink REST jobs ==")
    if jobs is None:
        print("unreachable: " + FLINK_URL)
    else:
        for j in jobs:
            print("%s | %s | %s" % (j.get("jid"), j.get("name"), j.get("state")))
    print("== latest stream_job_run ==")
    print(mysql("SELECT run_id, run_mode, attempt, status, COALESCE(flink_job_id,'-'), "
                "COALESCE(error_code,'-'), input_count, output_count, duplicate_count, late_count, dlq_count "
                "FROM stream_job_run ORDER BY created_at DESC, attempt DESC LIMIT 8;"))
    print("== latest quant_pipeline_run ==")
    print(mysql("SELECT run_id, trade_date, status, attempt FROM quant_pipeline_run ORDER BY updated_at DESC LIMIT 5;"))
    return 0


def stream_cancel(opts):
    jobs = flink_overview() or []
    targets = [j for j in jobs if j.get("name") == LIVE_JOB_NAME and j.get("state") not in ("FINISHED", "CANCELED", "FAILED")]
    if not targets:
        print("[stream-cancel] no active live job")
        return 0
    for j in targets:
        cmd = ["docker", "exec", JM_CONTAINER, "flink", "cancel", "-m", "flink-jobmanager:8081"]
        if opts.get("savepoint"):
            cmd += ["-s", "/flink/savepoints/snap-" + time.strftime("%Y%m%d%H%M%S")]
        cmd.append(j["jid"])
        p = run(cmd)
        print(p.stdout.strip())
        if p.stderr:
            print(p.stderr.strip(), file=sys.stderr)
        for _ in range(20):
            if flink_job_status(j["jid"]) in ("CANCELED", "FINISHED", "FAILED"):
                break
            time.sleep(1)
    reconcile_runs({})
    print("[stream-cancel] done")
    return 0


def replay(opts):
    if "from" not in opts or "to" not in opts:
        raise SystemExit("usage: replay --from <json> --to <json> [--replay-key <k>] [--triggered-by <u>]")
    rk = opts.get("replay-key") or time.strftime("%Y%m%d%H%M%S")
    tb = opts.get("triggered-by") or user()
    cmd = ["docker", "exec", JM_CONTAINER, "flink", "run", "-m", "flink-jobmanager:8081",
           "-c", MAIN_CLASS, JOB_JAR, "--mode", "REPLAY", "--startOffsets", opts["from"],
           "--endOffsets", opts["to"], "--replayKey", rk, "--triggeredBy", tb]
    p = run(cmd)
    print(p.stdout)
    if p.stderr:
        print(p.stderr, file=sys.stderr)
    reconcile_runs({})
    print("[replay] exit=%d replayKey=%s" % (p.returncode, rk))
    return p.returncode


def daily_close(opts):
    if "trade-date" not in opts:
        raise SystemExit("usage: daily-close --trade-date yyyy-MM-dd [--as-of iso] [--run-mode NORMAL] [--triggered-by u]")
    td = opts["trade-date"]
    as_of = opts.get("as-of")
    triggered = opts.get("triggered-by") or user()
    run_mode = opts.get("run-mode") or "NORMAL"
    extra = ["--tradeDate", td, "--triggeredBy", triggered, "--runMode", run_mode]
    if as_of:
        extra += ["--asOf", as_of]
    cp_file = os.getenv("BIGDATA_SPARK_LOCAL_CP")
    if cp_file:
        with open(cp_file) as f:
            cp = f.read().strip()
        java = os.path.join(os.environ.get("JAVA_HOME", ""), "bin", "java") if os.environ.get("JAVA_HOME") else "java"
        opens = []
        for pkg in ["java.base/java.lang", "java.base/java.lang.invoke", "java.base/java.lang.reflect",
                    "java.base/java.io", "java.base/java.net", "java.base/java.nio", "java.base/java.util",
                    "java.base/java.util.concurrent", "java.base/java.util.concurrent.atomic",
                    "java.base/sun.nio.ch", "java.base/sun.nio.cs", "java.base/sun.security.action",
                    "java.base/sun.util.calendar"]:
            opens.append("--add-opens=" + pkg + "=ALL-UNNAMED")
        env = dict(os.environ)
        env.setdefault("HAKIRA_DB_URL", "jdbc:mysql://127.0.0.1:3307/" + DB_NAME
                       + "?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai"
                         "&allowPublicKeyRetrieval=true&useSSL=false")
        env.setdefault("HAKIRA_DB_USER", "root")
        env.setdefault("HAKIRA_DB_PASSWORD", "root")
        env.setdefault("SPARK_LOCAL_IP", "127.0.0.1")
        cmd = [java] + opens + ["-Dspark.master=local[2]", "-Dspark.ui.enabled=false",
                                 "-cp", "hakira-ledger-spark/target/classes:" + cp,
                                 SPARK_CLASS] + extra
        p = subprocess.run(cmd, env=env)
        return p.returncode
    cmd = ["docker", "compose", "--profile", "jobs", "run", "--rm", "spark-job",
           "/opt/spark/bin/spark-submit", "--master", "local[2]", "--class", SPARK_CLASS,
           "--conf", "spark.ui.enabled=false", "--conf", "spark.sql.session.timeZone=Asia/Shanghai",
           "/opt/spark/jars/hakira-ledger-spark-job.jar"] + extra
    p = subprocess.run(cmd)
    return p.returncode


def reconcile_runs(opts):
    stale = int(opts.get("stale-seconds", "120"))
    run_id = opts.get("run-id")
    sql = ("SELECT run_id, run_mode, status, COALESCE(flink_job_id,''), "
           "COALESCE(TIMESTAMPDIFF(SECOND, COALESCE(heartbeat_at, created_at), NOW(3)), 999999), "
           "COALESCE(TIMESTAMPDIFF(SECOND, checkpoint_at, NOW(3)), 999999) "
           "FROM stream_job_run WHERE status IN ('RUNNING','PENDING')")
    if run_id:
        sql += " AND run_id=" + sql_str(run_id)
    sql += " ORDER BY created_at ASC;"
    out = mysql(sql)
    changed = 0
    if not out:
        print("[reconcile-runs] no RUNNING/PENDING rows")
        return 0
    for line in out.splitlines():
        parts = line.split("\t")
        if len(parts) < 6:
            continue
        rid, mode, cur, jid = parts[0], parts[1], parts[2], parts[3]
        age, ckpt_age = int(parts[4] or 999999), int(parts[5] or 999999)
        rest = None
        status = None
        error_code = None
        error_msg = None
        if cur == "PENDING":
            if age > stale:
                status, error_code, error_msg = "FAILED", "HEARTBEAT_TIMEOUT", "pending age=%ds > %ds" % (age, stale)
        else:
            rest = flink_job_status(jid) if jid else None
            if rest == "FINISHED":
                status, error_msg = "SUCCESS", None
            elif rest == "FAILED":
                status, error_code, error_msg = "FAILED", "FLINK_JOB_FAILED", "flink REST job status=FAILED jid=" + jid
            elif rest == "CANCELED":
                status, error_code, error_msg = "CANCELLED", "JOB_CANCELLED", "flink REST job status=CANCELED jid=" + jid
            elif rest is None or rest == "NOT_FOUND":
                if age > stale:
                    status, error_code, error_msg = "FAILED", "HEARTBEAT_TIMEOUT", "heartbeat age=%ds > %ds" % (age, stale)
        if not status:
            continue
        sql_u = ("UPDATE stream_job_run SET status=%s, finished_at=COALESCE(finished_at, NOW(3)), "
                 "error_code=%s, error_msg=%s WHERE run_id=%s AND status=%s; SELECT ROW_COUNT();"
                 % (sql_str(status), sql_str(error_code) if error_code else "NULL",
                    sql_str(error_msg) if error_msg else "NULL", sql_str(rid), sql_str(cur)))
        res = mysql(sql_u)
        last = res.splitlines()[-1] if res else "0"
        print("[reconcile-runs] runId=%s %s %s -> %s (rest=%s, age=%s)" % (rid, mode, cur, status, rest, age))
        if last == "1":
            changed += 1
    print("[reconcile-runs] updated=%d" % changed)
    return 0


def resolve_dlq(opts):
    dlq_id = opts.get("dlq-id")
    reason = opts.get("reason")
    if not dlq_id or not dlq_id.isdigit():
        raise SystemExit("usage: resolve-dlq --dlq-id <numeric id> --reason '<原因>' [--resolved-by <user>]")
    if not reason or not reason.strip():
        raise SystemExit("resolve-dlq requires non-empty --reason")
    by = opts.get("resolved-by") or user()
    sql = ("UPDATE stream_dlq_event SET status='RESOLVED', resolved_at=NOW(3), resolved_by=%s, resolve_reason=%s "
           "WHERE dlq_id=%s AND status='OPEN'; SELECT ROW_COUNT();"
           % (sql_str(by), sql_str(reason.strip()), dlq_id))
    res = mysql(sql)
    last = res.splitlines()[-1] if res else "0"
    if last != "1":
        raise RuntimeError("DLQ %s not found or not OPEN" % dlq_id)
    print("[resolve-dlq] dlqId=%s -> RESOLVED by=%s" % (dlq_id, by))
    return 0


COMMANDS = {
    "init-topics": init_topics,
    "init-volumes": init_volumes,
    "stream-up": stream_up,
    "stream-status": stream_status,
    "stream-cancel": stream_cancel,
    "replay": replay,
    "daily-close": daily_close,
    "reconcile-runs": reconcile_runs,
    "resolve-dlq": resolve_dlq,
    "status": stream_status,
}


def main():
    if len(sys.argv) < 2 or sys.argv[1] in ("-h", "--help", "help"):
        print("usage: bigdata-ops.sh <%s>" % "|".join(COMMANDS))
        return 0
    cmd = sys.argv[1]
    if cmd not in COMMANDS:
        print("unknown command: " + cmd, file=sys.stderr)
        return 2
    try:
        return COMMANDS[cmd](parse_opts(sys.argv[2:])) or 0
    except SystemExit:
        raise
    except Exception as e:  # noqa: BLE001
        print("[bigdata-ops] ERROR: " + str(e), file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())
