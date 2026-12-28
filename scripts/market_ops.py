#!/usr/bin/env python3
"""PHASE3-04 B2 行情/公告 Flink 运维入口（由 scripts/market-ops.sh 调用）。

子命令：market-up / market-status / market-cancel / market-replay / market-reconcile-runs /
        source-status / watchlist-dump / dlq-list / rule-list
只读 SQL + 账本终态回写；不自动调度；不写业务表。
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
MYSQL_USER = os.getenv("MYSQL_USER", "root")
MYSQL_PASS = os.getenv("MYSQL_PASS", "root")
DB_NAME = os.getenv("HAKIRA_DB_NAME", "hakira_ledger_dev")
JM_CONTAINER = os.getenv("FLINK_JM_CONTAINER", "hakira_ledger_flink_jobmanager")
LIVE_JOB_NAME = "b2-stream-market-review"
JOB_CODE = "STREAM_MARKET_REVIEW"
JOB_JAR = "/opt/flink/hakira-ledger-flink/target/hakira-ledger-flink-job.jar"
LOCAL_JAR = "hakira-ledger-flink/target/hakira-ledger-flink-job.jar"
MAIN_CLASS = "com.hakira.ledger.flink.market.job.MarketReviewJob"
TERMINAL_JOB_STATES = ("FINISHED", "CANCELED", "FAILED")
MARKET_RULES = ("WATCH_PRICE_THRESHOLD", "QUOTE_DAILY_MOVE", "QUOTE_LIMIT_REACHED",
                "POSITION_COST_BREAK", "POSITION_STOP_LOSS", "POSITION_TAKE_PROFIT")


def user():
    return os.getenv("USER") or os.getenv("SUDO_USER") or "ops"


def run(cmd, input_text=None, timeout=None):
    return subprocess.run(cmd, input=input_text, text=True, capture_output=True, timeout=timeout)


def mysql(sql, timeout=30):
    cmd = ["docker", "exec", "-i", MYSQL_CONTAINER, "mysql", "-u" + MYSQL_USER, "-p" + MYSQL_PASS,
           "-N", "-B", DB_NAME]
    p = run(cmd, input_text=sql, timeout=timeout)
    if p.returncode != 0:
        raise RuntimeError("mysql failed: " + (p.stderr or p.stdout or "").strip()[:800])
    return p.stdout.strip()


def sql_str(s):
    return "'" + str(s).replace("\\", "\\\\").replace("'", "''") + "'"


def parse_opts(args, bool_flags=(), optional_value_flags=()):
    opts = {}
    i = 0
    while i < len(args):
        a = args[i]
        if not a.startswith("--"):
            raise SystemExit("unexpected argument: " + a)
        if "=" in a:
            k, v = a[2:].split("=", 1)
            if k in bool_flags:
                v = v.strip().lower() not in ("0", "false", "no", "off")
            opts[k] = v
            i += 1
            continue
        k = a[2:]
        if k in bool_flags:
            opts[k] = True
            i += 1
            continue
        if k in optional_value_flags:
            if i + 1 < len(args) and not args[i + 1].startswith("--"):
                opts[k] = args[i + 1]
                i += 2
            else:
                opts[k] = True
                i += 1
            continue
        i += 1
        if i >= len(args):
            raise SystemExit("missing value for --" + k)
        opts[k] = args[i]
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


def ensure_free_slot(action):
    try:
        ov = http_json("/overview")
    except Exception:
        return
    if int(ov.get("slots-available", 0)) < 1:
        raise RuntimeError(
            action + " requires a free Flink task slot but slots-available=0 (slots-total=%s, jobs-running=%s). "
            "请停掉/挪出空闲 slot 或提高 taskmanager.numberOfTaskSlots 后重试。"
            % (ov.get("slots-total"), ov.get("jobs-running")))


def latest_ledger_row():
    out = mysql("SELECT run_id, attempt, status, COALESCE(flink_job_id,''), COALESCE(error_code,'-'), "
                "COALESCE(error_msg,'-') FROM stream_job_run WHERE job_code='STREAM_MARKET_REVIEW' "
                "ORDER BY created_at DESC, attempt DESC LIMIT 1;")
    if not out:
        return None
    parts = out.splitlines()[0].split("\t")
    while len(parts) < 6:
        parts.append("")
    return parts


def market_up(opts):
    reconcile_runs({})
    jobs = flink_overview()
    if jobs is None:
        raise RuntimeError("Flink REST not reachable: " + FLINK_URL)
    for j in jobs:
        if j.get("name") == LIVE_JOB_NAME and j.get("state") == "RUNNING":
            print("[market-up] already RUNNING: jid=%s" % j.get("jid"))
            return 0
    ensure_free_slot("market-up")
    if not os.path.isfile(LOCAL_JAR):
        raise RuntimeError("missing " + LOCAL_JAR + " (run mvn -pl hakira-ledger-flink -am package first)")
    policy = (opts.get("start-policy") or "latest").lower()
    if policy not in ("latest", "earliest"):
        raise SystemExit("--start-policy must be latest or earliest")
    triggered = opts.get("triggered-by") or user()
    cmd = ["docker", "exec", JM_CONTAINER, "flink", "run", "-d", "-m", "flink-jobmanager:8081"]
    if opts.get("savepoint"):
        if opts["savepoint"] is True:
            raise SystemExit("market-up --savepoint requires a path")
        cmd += ["-s", opts["savepoint"]]
    cmd += ["-c", MAIN_CLASS, JOB_JAR, "--mode", "LIVE", "--startPolicy", policy, "--triggeredBy", triggered]
    p = run(cmd)
    print(p.stdout.strip())
    if p.stderr.strip():
        print(p.stderr.strip(), file=sys.stderr)
    if p.returncode != 0:
        raise RuntimeError("market-up submit failed: " + (p.stdout or p.stderr or "")[-800:])
    for _ in range(30):
        row = latest_ledger_row()
        if row and row[2] == "RUNNING" and row[3]:
            print("[market-up] RUNNING runId=%s attempt=%s flinkJobId=%s startPolicy=%s"
                  % (row[0], row[1], row[3], policy))
            return 0
        if row and row[2] in ("FAILED", "SUCCESS", "CANCELLED"):
            raise RuntimeError("market-up ledger reached %s before RUNNING: runId=%s error=%s %s"
                               % (row[2], row[0], row[4], row[5]))
        time.sleep(1.5)
    raise RuntimeError("market-up submitted but ledger RUNNING not observed within 30s; check market-status")


def market_status(_opts):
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
        live = [j for j in jobs if j.get("name") == LIVE_JOB_NAME and j.get("state") == "RUNNING"]
        if live:
            try:
                cp = http_json("/jobs/" + live[0].get("jid") + "/checkpoints")
                print("[market-status] checkpoints counts=%s" % (cp.get("counts") or {}))
            except Exception as e:  # noqa: BLE001
                print("[market-status] checkpoints unavailable: %s" % e)
    print("== stream_job_run latest 3 attempts (job_code=STREAM_MARKET_REVIEW) ==")
    print(mysql("SELECT run_id, run_mode, attempt, status, COALESCE(flink_job_id,'-'), COALESCE(error_code,'-'), "
                "COALESCE(TIMESTAMPDIFF(SECOND, heartbeat_at, NOW(3)), -1), input_count, output_count, duplicate_count, "
                "dlq_count, COALESCE(checkpoint_no,-1), COALESCE(checkpoint_at,'-'), COALESCE(metrics_json,'-') "
                "FROM stream_job_run WHERE job_code='STREAM_MARKET_REVIEW' ORDER BY created_at DESC, attempt DESC LIMIT 3;"))
    print("== last 24h B2 counts: snapshots | market alerts | announcements | pending_review ==")
    codes = ",".join(sql_str(c) for c in MARKET_RULES)
    print(mysql("SELECT (SELECT COUNT(*) FROM market_quote_snapshot WHERE visible_at >= NOW(3) - INTERVAL 24 HOUR), "
                "(SELECT COUNT(*) FROM realtime_alert WHERE rule_code IN (" + codes + ") AND created_at >= NOW(3) - INTERVAL 24 HOUR), "
                "(SELECT COUNT(*) FROM announcement_event WHERE latest_fetched_at >= NOW(3) - INTERVAL 24 HOUR), "
                "(SELECT COUNT(*) FROM announcement_event WHERE review_status='PENDING_REVIEW');"))
    return 0


def market_cancel(opts):
    jobs = flink_overview()
    if jobs is None:
        raise RuntimeError("Flink REST not reachable: " + FLINK_URL)
    targets = [j for j in jobs if j.get("name") == LIVE_JOB_NAME and j.get("state") not in TERMINAL_JOB_STATES]
    if not targets:
        print("[market-cancel] no active live job")
        return 0
    for j in targets:
        jid = j["jid"]
        sp = opts.get("savepoint")
        if sp is True:
            sp = "/flink/savepoints/snap-b2-" + time.strftime("%Y%m%d%H%M%S")
        cmd = ["docker", "exec", JM_CONTAINER, "flink", "cancel", "-m", "flink-jobmanager:8081"]
        if sp:
            cmd += ["-s", sp]
        cmd.append(jid)
        p = run(cmd)
        print(p.stdout.strip())
        if p.stderr.strip():
            print(p.stderr.strip(), file=sys.stderr)
        if p.returncode != 0:
            raise RuntimeError("market-cancel failed: " + (p.stdout or p.stderr or "")[-800:])
        for _ in range(30):
            if flink_job_status(jid) in TERMINAL_JOB_STATES:
                break
            time.sleep(1)
        rid_out = mysql("SELECT run_id FROM stream_job_run WHERE job_code='STREAM_MARKET_REVIEW' "
                        "AND status IN ('RUNNING','PENDING') AND flink_job_id=%s "
                        "ORDER BY created_at DESC LIMIT 1;" % sql_str(jid))
        if rid_out:
            reconcile_runs({"run-id": rid_out.splitlines()[0].strip()})
        else:
            reconcile_runs({})
        if sp:
            print("[market-cancel] savepoint=" + sp)
    print("[market-cancel] done")
    return 0


def market_replay(opts):
    if "from" not in opts or "to" not in opts:
        raise SystemExit("usage: market-replay --from <json> --to <json> [--replay-key <key>] [--triggered-by <u>]")
    rk = opts.get("replay-key") or time.strftime("%Y%m%d%H%M%S")
    tb = opts.get("triggered-by") or user()
    ensure_free_slot("market-replay")
    cmd = ["docker", "exec", JM_CONTAINER, "flink", "run", "-m", "flink-jobmanager:8081",
           "-c", MAIN_CLASS, JOB_JAR, "--mode", "REPLAY", "--startOffsets", opts["from"],
           "--endOffsets", opts["to"], "--replayKey", rk, "--triggeredBy", tb]
    p = subprocess.run(cmd)
    print("[market-replay] exit=%d replayKey=%s" % (p.returncode, rk))
    try:
        reconcile_runs({})
    except Exception as e:  # noqa: BLE001
        print("[market-replay] reconcile warning: %s" % e, file=sys.stderr)
    return p.returncode


def reconcile_runs(opts):
    stale = int(opts.get("stale-seconds", "120"))
    run_id = opts.get("run-id")
    sql = ("SELECT run_id, run_mode, status, COALESCE(flink_job_id,''), "
           "COALESCE(TIMESTAMPDIFF(SECOND, COALESCE(heartbeat_at, created_at), NOW(3)), 999999) "
           "FROM stream_job_run WHERE job_code='STREAM_MARKET_REVIEW' AND status IN ('RUNNING','PENDING')")
    if run_id:
        sql += " AND run_id=" + sql_str(run_id)
    sql += " ORDER BY created_at ASC;"
    out = mysql(sql)
    changed = 0
    if not out:
        print("[market-reconcile-runs] no RUNNING/PENDING rows")
        return 0
    for line in out.splitlines():
        parts = line.split("\t")
        if len(parts) < 5:
            continue
        rid, mode, cur, jid = parts[0], parts[1], parts[2], parts[3]
        try:
            age = int(parts[4] or 999999)
        except ValueError:
            age = 999999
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
        sql_u = ("UPDATE stream_job_run SET status=%s, finished_at=NOW(3), error_code=%s, error_msg=%s "
                 "WHERE run_id=%s AND status=%s; SELECT ROW_COUNT();"
                 % (sql_str(status), sql_str(error_code) if error_code else "NULL",
                    sql_str(error_msg) if error_msg else "NULL", sql_str(rid), sql_str(cur)))
        res = mysql(sql_u)
        last = res.splitlines()[-1] if res else "0"
        print("[market-reconcile-runs] runId=%s %s %s -> %s (rest=%s, age=%s)" % (rid, mode, cur, status, rest, age))
        if last == "1":
            changed += 1
    print("[market-reconcile-runs] updated=%d" % changed)
    return 0


def source_status(_opts):
    print("== market_data_source_state ==")
    print("source_key\tscope\tlast_attempt_at\tlast_success_at\tconsecutive_failures\tdegraded\tdegraded_since\tlast_error\tlast_ok_meta")
    print(mysql("SELECT source_key, scope_key, COALESCE(last_attempt_at,'-'), COALESCE(last_success_at,'-'), "
                "consecutive_failures, degraded, COALESCE(degraded_since,'-'), "
                "COALESCE(LEFT(CONCAT_WS(':', last_error_code, last_error_msg),240),'-'), "
                "COALESCE(LEFT(last_ok_meta_json,160),'-') "
                "FROM market_data_source_state ORDER BY source_key, scope_key;"))
    print("== last 24h: snapshots | announcements | pending_review ==")
    print(mysql("SELECT (SELECT COUNT(*) FROM market_quote_snapshot WHERE visible_at >= NOW(3) - INTERVAL 24 HOUR), "
                "(SELECT COUNT(*) FROM announcement_event WHERE latest_fetched_at >= NOW(3) - INTERVAL 24 HOUR), "
                "(SELECT COUNT(*) FROM announcement_event WHERE review_status='PENDING_REVIEW');"))
    return 0


def watchlist_dump(opts):
    src = (opts.get("source") or "").upper()
    if src and src not in ("HOLDING", "MANUAL"):
        raise SystemExit("--source must be HOLDING or MANUAL")
    base = ("SELECT c.code, COALESCE(h.accts,'-'), COALESCE(h.qty,0), COALESCE(w.enabled,0), "
            "COALESCE(w.alert_below_price,'-'), COALESCE(w.alert_above_price,'-'), COALESCE(w.change_pct_abs,'-'), "
            "COALESCE(w.note,'-') FROM "
            "(SELECT code FROM trade_position WHERE qty_total>0 UNION SELECT code FROM market_watch_item WHERE enabled=1) c "
            "LEFT JOIN (SELECT code, GROUP_CONCAT(DISTINCT account_id ORDER BY account_id) accts, SUM(qty_total) qty "
            "           FROM trade_position WHERE qty_total>0 GROUP BY code) h ON h.code=c.code "
            "LEFT JOIN market_watch_item w ON w.code=c.code ")
    if src == "HOLDING":
        base += "WHERE h.accts IS NOT NULL "
    elif src == "MANUAL":
        base += "WHERE w.enabled=1 "
    base += "ORDER BY c.code;"
    print("code\tholding_accounts\tqty_total\twatch_enabled\talert_below_price\talert_above_price\tchange_pct_abs\tnote")
    print(mysql(base))
    return 0


def dlq_list(opts):
    try:
        limit = int(opts.get("limit", "50"))
    except ValueError:
        raise SystemExit("--limit must be an integer")
    if limit < 1 or limit > 500:
        raise SystemExit("--limit must be 1..500")
    print("dlq_id\ttopic\tpartition_no\tkafka_offset\tevent_id\treason_code\tstatus\tfirst_seen_at")
    print(mysql("SELECT dlq_id, topic, partition_no, kafka_offset, COALESCE(event_id,'-'), reason_code, status, first_seen_at "
                "FROM stream_dlq_event WHERE topic IN ('market-quote','announcement-events') AND status='OPEN' "
                "ORDER BY dlq_id DESC LIMIT %d;" % limit))
    return 0


def rule_list(opts):
    sql = ("SELECT rule_code, rule_version, rule_name, severity, dedupe_window_minutes, reopen_policy, due_minutes, enabled "
           "FROM alert_rule WHERE family='MARKET_QUOTE'")
    if opts.get("enabled"):
        sql += " AND enabled=1"
    sql += " ORDER BY rule_code, rule_version;"
    print("rule_code\tversion\tname\tseverity\tdedupe_min\treopen\tdue_min\tenabled")
    print(mysql(sql))
    return 0


COMMANDS = {
    "market-up": (market_up, (), ()),
    "market-status": (market_status, (), ()),
    "market-cancel": (market_cancel, (), ("savepoint",)),
    "market-replay": (market_replay, (), ()),
    "market-reconcile-runs": (reconcile_runs, (), ()),
    "source-status": (source_status, (), ()),
    "watchlist-dump": (watchlist_dump, (), ()),
    "dlq-list": (dlq_list, (), ()),
    "rule-list": (rule_list, ("enabled",), ()),
}


def main():
    if len(sys.argv) < 2 or sys.argv[1] in ("-h", "--help", "help"):
        print("usage: market-ops.sh <%s>" % "|".join(COMMANDS))
        return 0
    cmd = sys.argv[1]
    if cmd not in COMMANDS:
        print("unknown command: " + cmd, file=sys.stderr)
        return 2
    fn, bools, optional = COMMANDS[cmd]
    try:
        return fn(parse_opts(sys.argv[2:], bool_flags=bools, optional_value_flags=optional)) or 0
    except SystemExit:
        raise
    except Exception as e:  # noqa: BLE001
        print("[market-ops] ERROR: " + str(e), file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())
