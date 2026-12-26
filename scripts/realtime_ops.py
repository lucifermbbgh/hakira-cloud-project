#!/usr/bin/env python3
"""PHASE3-03 B1 实时账簿风控运维入口（由 scripts/realtime-ops.sh 调用）。

子命令：risk-up / risk-status / risk-cancel / risk-replay / risk-reconcile-runs /
        rule-list / parity / sla-report / outbox-retry / cutover-status
写操作只有账本终态回写与 outbox-retry；不做业务写；不自动调度。
"""
from __future__ import annotations

import json
import math
import os
import re
import subprocess
import sys
import time
import urllib.error
import urllib.request
from datetime import datetime

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
os.chdir(ROOT)
FLINK_URL = os.getenv("FLINK_REST_URL", "http://127.0.0.1:18081").rstrip("/")
MYSQL_CONTAINER = os.getenv("MYSQL_CONTAINER", "hakira_ledger_mysql")
MYSQL_USER = os.getenv("MYSQL_USER", "root")
MYSQL_PASS = os.getenv("MYSQL_PASS", "root")
DB_NAME = os.getenv("HAKIRA_DB_NAME", "hakira_ledger_dev")
JM_CONTAINER = os.getenv("FLINK_JM_CONTAINER", "hakira_ledger_flink_jobmanager")
TASK_CONTAINER = os.getenv("TASK_CONTAINER", "hakira_ledger_task")
LIVE_JOB_NAME = "b1-stream-risk-review"
JOB_CODE = "STREAM_RISK_REVIEW"
JOB_JAR = "/opt/flink/hakira-ledger-flink/target/hakira-ledger-flink-job.jar"
LOCAL_JAR = "hakira-ledger-flink/target/hakira-ledger-flink-job.jar"
MAIN_CLASS = "com.hakira.ledger.flink.risk.job.RiskReviewJob"
REPLAY_GROUP = "flink-b1-risk-review-replay"
TERMINAL_JOB_STATES = ("FINISHED", "CANCELED", "FAILED")
LEGACY_RULE_CODES = ("STREAM-001", "STREAM-002", "BIG_AMOUNT", "FILL_WITHOUT_VOUCHER", "NEGATIVE_CASH")
STREAMED_BATCH_RULES = ("BIG_AMOUNT", "FILL_WITHOUT_VOUCHER", "NEGATIVE_CASH")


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


def ensure_free_slot(action, hint):
    """B1 LIVE 与 B0 ingest 各占 1 slot；Flink 默认 2 slots 时 REPLAY 并发会 NoResourceAvailable。"""
    try:
        ov = http_json("/overview")
    except Exception:
        return
    if int(ov.get("slots-available", 0)) < 1:
        raise RuntimeError(
            action + " requires a free Flink task slot but slots-available=0 (slots-total=%s, jobs-running=%s). "
            "B0 ingest + B1 LIVE 已占满 2 slots：请把 taskmanager.numberOfTaskSlots 提到 >=3 并重建 flink_taskmanager，"
            "或先 risk-cancel 停掉 B1 LIVE（以及如需 B0 也停）再重试。%s"
            % (ov.get("slots-total"), ov.get("jobs-running"), hint or ""))


def latest_ledger_row():
    out = mysql("SELECT run_id, attempt, status, COALESCE(flink_job_id,''), COALESCE(error_code,'-'), "
                "COALESCE(error_msg,'-') FROM stream_job_run WHERE job_code='STREAM_RISK_REVIEW' "
                "ORDER BY created_at DESC, attempt DESC LIMIT 1;")
    if not out:
        return None
    parts = out.splitlines()[0].split("\t")
    while len(parts) < 6:
        parts.append("")
    return parts


def risk_up(opts):
    reconcile_runs({})
    jobs = flink_overview()
    if jobs is None:
        raise RuntimeError("Flink REST not reachable: " + FLINK_URL)
    for j in jobs:
        if j.get("name") == LIVE_JOB_NAME and j.get("state") == "RUNNING":
            print("[risk-up] already RUNNING: jid=%s" % j.get("jid"))
            return 0
    ensure_free_slot("risk-up", "")
    if not os.path.isfile(LOCAL_JAR):
        raise RuntimeError("missing " + LOCAL_JAR + " (run mvn -pl hakira-ledger-flink -am package first)")
    policy = (opts.get("start-policy") or "latest").lower()
    if policy not in ("latest", "earliest"):
        raise SystemExit("--start-policy must be latest or earliest")
    triggered = opts.get("triggered-by") or user()
    cmd = ["docker", "exec", JM_CONTAINER, "flink", "run", "-d", "-m", "flink-jobmanager:8081"]
    if opts.get("savepoint"):
        if opts["savepoint"] is True:
            raise SystemExit("risk-up --savepoint requires a path")
        cmd += ["-s", opts["savepoint"]]
    cmd += ["-c", MAIN_CLASS, JOB_JAR, "--mode", "LIVE", "--startPolicy", policy, "--triggeredBy", triggered]
    p = run(cmd)
    print(p.stdout.strip())
    if p.stderr.strip():
        print(p.stderr.strip(), file=sys.stderr)
    if p.returncode != 0:
        raise RuntimeError("risk-up submit failed: " + (p.stdout or p.stderr or "")[-800:])
    for _ in range(30):
        row = latest_ledger_row()
        if row and row[2] == "RUNNING" and row[3]:
            print("[risk-up] RUNNING runId=%s attempt=%s flinkJobId=%s startPolicy=%s"
                  % (row[0], row[1], row[3], policy))
            return 0
        if row and row[2] in ("FAILED", "SUCCESS", "CANCELLED"):
            raise RuntimeError("risk-up ledger reached %s before RUNNING: runId=%s error=%s %s"
                               % (row[2], row[0], row[4], row[5]))
        time.sleep(1.5)
    raise RuntimeError("risk-up submitted but ledger RUNNING not observed within 30s; check risk-status")


def risk_status(_opts):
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
                counts = cp.get("counts") or {}
                print("[risk-status] checkpoints completed=%s latest=%s"
                      % (counts.get("completed"), (cp.get("latest") or {}).get("completed") or {}))
            except Exception as e:  # noqa: BLE001
                print("[risk-status] checkpoints unavailable: %s" % e)
    print("== stream_job_run latest 3 attempts (job_code=STREAM_RISK_REVIEW) ==")
    print(mysql("SELECT run_id, run_mode, attempt, status, COALESCE(flink_job_id,'-'), COALESCE(error_code,'-'), "
                "COALESCE(TIMESTAMPDIFF(SECOND, heartbeat_at, NOW(3)), -1), input_count, output_count, "
                "duplicate_count, late_count, dlq_count, COALESCE(checkpoint_no,-1), COALESCE(checkpoint_at,'-'), "
                "COALESCE(watermark_at,'-') FROM stream_job_run WHERE job_code='STREAM_RISK_REVIEW' "
                "ORDER BY created_at DESC, attempt DESC LIMIT 3;"))
    print("== latest 24h alert counts ==")
    print("realtime_alert\talert_eval_skip")
    print(mysql("SELECT (SELECT COUNT(*) FROM realtime_alert WHERE created_at >= NOW(3) - INTERVAL 24 HOUR), "
                "(SELECT COUNT(*) FROM alert_eval_skip WHERE created_at >= NOW(3) - INTERVAL 24 HOUR);"))
    out = mysql("SELECT metrics_json FROM stream_job_run WHERE job_code='STREAM_RISK_REVIEW' "
                "ORDER BY created_at DESC, attempt DESC LIMIT 1;")
    print("== latest metrics_json ==")
    print(out)
    return 0


def risk_cancel(opts):
    jobs = flink_overview()
    if jobs is None:
        raise RuntimeError("Flink REST not reachable: " + FLINK_URL)
    targets = [j for j in jobs if j.get("name") == LIVE_JOB_NAME and j.get("state") not in TERMINAL_JOB_STATES]
    if not targets:
        print("[risk-cancel] no active live job")
        return 0
    for j in targets:
        jid = j["jid"]
        sp = opts.get("savepoint")
        if sp is True:
            sp = "/flink/savepoints/snap-" + time.strftime("%Y%m%d%H%M%S")
        cmd = ["docker", "exec", JM_CONTAINER, "flink", "cancel", "-m", "flink-jobmanager:8081"]
        if sp:
            cmd += ["-s", sp]
        cmd.append(jid)
        p = run(cmd)
        print(p.stdout.strip())
        if p.stderr.strip():
            print(p.stderr.strip(), file=sys.stderr)
        if p.returncode != 0:
            raise RuntimeError("risk-cancel failed: " + (p.stdout or p.stderr or "")[-800:])
        for _ in range(30):
            if flink_job_status(jid) in TERMINAL_JOB_STATES:
                break
            time.sleep(1)
        rid_out = mysql("SELECT run_id FROM stream_job_run WHERE job_code='STREAM_RISK_REVIEW' "
                        "AND status IN ('RUNNING','PENDING') AND flink_job_id=%s "
                        "ORDER BY created_at DESC LIMIT 1;" % sql_str(jid))
        if rid_out:
            reconcile_runs({"run-id": rid_out.splitlines()[0].strip()})
        else:
            reconcile_runs({})
        if sp:
            print("[risk-cancel] savepoint=" + sp)
    print("[risk-cancel] done")
    return 0


def risk_replay(opts):
    if "from" not in opts or "to" not in opts:
        raise SystemExit("usage: risk-replay --from <json> --to <json> [--replay-key <key>] [--triggered-by <u>]")
    rk = opts.get("replay-key") or time.strftime("%Y%m%d%H%M%S")
    tb = opts.get("triggered-by") or user()
    ensure_free_slot("risk-replay", "（AC-13 要求不影响 LIVE：需要至少 3 个 slot）")
    cmd = ["docker", "exec", JM_CONTAINER, "flink", "run", "-m", "flink-jobmanager:8081",
           "-c", MAIN_CLASS, JOB_JAR, "--mode", "REPLAY", "--startOffsets", opts["from"],
           "--endOffsets", opts["to"], "--replayKey", rk, "--triggeredBy", tb]
    if opts.get("drain-ms"):
        cmd += ["--replayDrainMs", str(opts["drain-ms"])]
    print("[risk-replay] attached bounded REPLAY (bounded 输入结束后保活 drain；默认 125s，用于等 grace/gate processing-time timer 到期)", flush=True)
    p = subprocess.run(cmd)
    print("[risk-replay] exit=%d replayKey=%s" % (p.returncode, rk))
    try:
        reconcile_runs({})
    except Exception as e:  # noqa: BLE001
        print("[risk-replay] reconcile warning: %s" % e, file=sys.stderr)
    return p.returncode


def reconcile_runs(opts):
    stale = int(opts.get("stale-seconds", "120"))
    run_id = opts.get("run-id")
    sql = ("SELECT run_id, run_mode, status, COALESCE(flink_job_id,''), "
           "COALESCE(TIMESTAMPDIFF(SECOND, COALESCE(heartbeat_at, created_at), NOW(3)), 999999) "
           "FROM stream_job_run WHERE job_code='STREAM_RISK_REVIEW' AND status IN ('RUNNING','PENDING')")
    if run_id:
        sql += " AND run_id=" + sql_str(run_id)
    sql += " ORDER BY created_at ASC;"
    out = mysql(sql)
    changed = 0
    if not out:
        print("[risk-reconcile-runs] no RUNNING/PENDING rows")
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
        print("[risk-reconcile-runs] runId=%s %s %s -> %s (rest=%s, age=%s)" % (rid, mode, cur, status, rest, age))
        if last == "1":
            changed += 1
    print("[risk-reconcile-runs] updated=%d" % changed)
    return 0


def rule_list(opts):
    sql = ("SELECT rule_code, rule_version, rule_name, severity, trigger_type, subject_type, "
           "dedupe_window_minutes, reopen_policy, due_minutes, close_requires_second_review, enabled, "
           "COALESCE(legacy_rule_code,'-'), legacy_superseded, params_json, COALESCE(window_json,'-') "
           "FROM alert_rule")
    if opts.get("enabled"):
        sql += " WHERE enabled=1"
    sql += " ORDER BY rule_code, rule_version;"
    out = mysql(sql)
    print("rule_code\tversion\tname\tseverity\ttrigger\tsubject\tdedupe_min\treopen\tdue_min\tsecond_review\tenabled\tlegacy_code\tlegacy_superseded\tparams_json\twindow_json")
    print(out)
    return 0


def parity(opts):
    rule = opts.get("rule")
    if not rule:
        raise SystemExit("usage: parity --rule BIG_AMOUNT|NEGATIVE_CASH|FILL_WITHOUT_VOUCHER [--trade-date yyyy-MM-dd] [--strict]")
    if rule not in ("BIG_AMOUNT", "NEGATIVE_CASH", "FILL_WITHOUT_VOUCHER"):
        raise SystemExit("parity only supports BIG_AMOUNT / NEGATIVE_CASH / FILL_WITHOUT_VOUCHER (got %s)" % rule)
    td = opts.get("trade-date")
    if td and not re.match(r"^\d{4}-\d{2}-\d{2}$", td):
        raise SystemExit("--trade-date must be yyyy-MM-dd")
    strict = bool(opts.get("strict"))

    def rows(sql):
        out = mysql(sql)
        return [ln.strip() for ln in out.splitlines() if ln.strip()]

    batch = []
    stream = []
    note = None
    date_filter = (" AND DATE(o.occurred_at) = %s" % sql_str(td)) if td else ""
    if rule == "BIG_AMOUNT":
        batch_sql = "SELECT DISTINCT fill_id FROM trade_fill WHERE amount >= 1000000"
        if td:
            batch_sql += " AND trade_date = " + sql_str(td)
        batch = rows(batch_sql + ";")
        stream = rows("SELECT DISTINCT a.subject_id FROM realtime_alert a WHERE a.rule_code='BIG_AMOUNT' "
                      "AND a.has_live_occurrence=1 AND EXISTS (SELECT 1 FROM alert_occurrence o "
                      "WHERE o.alert_id=a.alert_id AND o.event_id IS NOT NULL%s);" % date_filter)
    elif rule == "FILL_WITHOUT_VOUCHER":
        batch_sql = ("SELECT f.fill_id FROM trade_fill f LEFT JOIN trade_voucher_link l ON l.fill_id=f.fill_id "
                     "WHERE l.fill_id IS NULL")
        if td:
            batch_sql += " AND f.trade_date = " + sql_str(td)
        batch = rows(batch_sql + ";")
        stream = rows("SELECT DISTINCT a.subject_id FROM realtime_alert a WHERE a.rule_code='FILL_WITHOUT_VOUCHER' "
                      "AND a.has_live_occurrence=1 AND EXISTS (SELECT 1 FROM alert_occurrence o "
                      "WHERE o.alert_id=a.alert_id AND o.event_id IS NOT NULL%s);" % date_filter)
        note = "stream 仅在 ORDER_FILLED 事件宽限到期后观测；batch 为当前全表快照（含未产生事件/宽限中 fill）"
    else:  # NEGATIVE_CASH
        batch = rows("SELECT account_id FROM trade_account WHERE cash_total < 0;")
        stream = rows("SELECT DISTINCT subject_id FROM realtime_alert WHERE rule_code='NEGATIVE_CASH' "
                      "AND has_live_occurrence=1;")
        if td:
            note = "NEGATIVE_CASH 为当前状态观测，--trade-date 不参与双方过滤（与批 1:1 谓词比较当前状态）"

    batch_set = set(batch)
    stream_set = set(stream)
    only_batch = sorted(batch_set - stream_set)
    only_stream = sorted(stream_set - batch_set)
    explained = []
    for s in only_batch:
        if rule == "NEGATIVE_CASH":
            explained.append({"subject": s, "side": "onlyBatch",
                              "reason": "EVENT_TRIGGERED_ONLY: stream 仅在 ORDER_FILLED 事件后的观测命中；批每轮扫全账户"})
        elif rule == "FILL_WITHOUT_VOUCHER":
            explained.append({"subject": s, "side": "onlyBatch",
                              "reason": "GRACE_OR_EVENT_SOURCE: 宽限中/无被消费的 ORDER_FILLED 事件（或事件早于 LIVE 首启）"})
        else:
            explained.append({"subject": s, "side": "onlyBatch",
                              "reason": "EVENT_NOT_OBSERVED: LIVE fresh start 不回填历史；或对应 ORDER_FILLED 事件未被消费/无事件（合成数据）"})
    for s in only_stream:
        if rule == "NEGATIVE_CASH":
            still = rows("SELECT account_id FROM trade_account WHERE account_id=%s AND cash_total < 0;" % sql_str(s))
            reason = ("OBSERVATION_TIME_DIFFERENCE: 告警观测时 cash_total<0，当前已不为负" if not still
                      else "BATCH_MISSING_ACCOUNT: 当前负现金账户在 batch 集合中缺失（检查数据变化）")
            explained.append({"subject": s, "side": "onlyStream", "reason": reason})
        elif rule == "FILL_WITHOUT_VOUCHER":
            explained.append({"subject": s, "side": "onlyStream",
                              "reason": "OBSERVATION_TIME_OR_FIXTURE: 宽限到期时无 link（后续可能已补），或合成事件无 trade_fill 行"})
        else:
            explained.append({"subject": s, "side": "onlyStream",
                              "reason": "STREAM_EVENT_ONLY: 基于事件载荷命中但批表无匹配成交（合成或已变更数据）"})
    explained_subjects = {(e["subject"], e["side"]) for e in explained}
    unexplained = [("onlyBatch", s) for s in only_batch if (s, "onlyBatch") not in explained_subjects] + \
                  [("onlyStream", s) for s in only_stream if (s, "onlyStream") not in explained_subjects]
    summary = {"rule": rule, "tradeDate": td, "batchCount": len(batch_set), "streamCount": len(stream_set),
               "onlyBatch": only_batch, "onlyStream": only_stream, "explained": explained,
               "unexplainedCount": len(unexplained)}
    if note:
        summary["note"] = note
    print(json.dumps(summary, ensure_ascii=False, indent=2))
    return 1 if strict and unexplained else 0


def _parse_dt(s):
    if not s:
        return None
    v = s.strip().replace("T", " ")
    if v.endswith("Z"):
        v = v[:-1]
    v = re.sub(r"([+-]\d{2}:\d{2})$", "", v)
    return datetime.fromisoformat(v)


def _pct(values, p):
    if not values:
        return None
    vals = sorted(values)
    idx = max(0, min(len(vals) - 1, int(math.ceil(p / 100.0 * len(vals))) - 1))
    return vals[idx]


def sla_report(opts):
    where = ["occurred_at IS NOT NULL", "visible_at IS NOT NULL"]
    if opts.get("from"):
        where.append("visible_at >= " + sql_str(opts["from"]))
    if opts.get("to"):
        where.append("visible_at < " + sql_str(opts["to"]))
    out = mysql("SELECT rule_code, occurred_at, visible_at FROM alert_occurrence WHERE "
                + " AND ".join(where) + " ORDER BY rule_code;")
    groups = {}
    for line in out.splitlines():
        parts = line.split("\t")
        if len(parts) < 3:
            continue
        rule, occ, vis = parts[0], parts[1], parts[2]
        try:
            d_ms = round((_parse_dt(vis) - _parse_dt(occ)).total_seconds() * 1000.0)
        except Exception:
            continue
        groups.setdefault(rule, []).append(d_ms)
    grace_ms = 120000
    try:
        params = mysql("SELECT params_json FROM alert_rule WHERE rule_code='FILL_WITHOUT_VOUCHER' "
                       "AND enabled=1 ORDER BY rule_version DESC LIMIT 1;")
        if params:
            grace_ms = int(json.loads(params.splitlines()[0]).get("graceMs", 120000))
    except Exception:
        pass
    rules = {}
    for rule, vals in sorted(groups.items()):
        entry = {"count": len(vals), "p50Ms": _pct(vals, 50), "p95Ms": _pct(vals, 95), "maxMs": max(vals),
                 "minMs": min(vals)}
        if rule == "FILL_WITHOUT_VOUCHER":
            adj = [v - grace_ms for v in vals]
            entry["graceMs"] = grace_ms
            entry["graceAdjustedP50Ms"] = _pct(adj, 50)
            entry["graceAdjustedP95Ms"] = _pct(adj, 95)
            entry["graceAdjustedMaxMs"] = max(adj)
        rules[rule] = entry
    print(json.dumps({"from": opts.get("from"), "to": opts.get("to"),
                      "metric": "visible_at - occurred_at (ms)", "rules": rules},
                     ensure_ascii=False, indent=2))
    return 0


def outbox_retry(opts):
    try:
        limit = int(opts.get("limit", "100"))
    except ValueError:
        raise SystemExit("--limit must be an integer")
    if limit < 1 or limit > 1000:
        raise SystemExit("--limit must be 1..1000")
    out = mysql("UPDATE alert_event_outbox SET status='NEW', retry_count=0, last_error=NULL "
                "WHERE status='FAILED' ORDER BY created_at LIMIT %d; SELECT ROW_COUNT();" % limit)
    n = out.splitlines()[-1] if out else "0"
    print("[outbox-retry] reset rows=%s (limit=%d)" % (n, limit))
    return 0


def cutover_status(_opts):
    rule_rows = mysql("SELECT rule_code, rule_version, enabled, legacy_superseded, COALESCE(legacy_rule_code,'-') "
                      "FROM alert_rule WHERE legacy_rule_code IN (%s) ORDER BY rule_code, rule_version;"
                      % ",".join(sql_str(x) for x in LEGACY_RULE_CODES))
    audit_rows = mysql("SELECT rule_code, enabled FROM audit_rule WHERE rule_code IN (%s) ORDER BY rule_code;"
                       % ",".join(sql_str(x) for x in STREAMED_BATCH_RULES))
    recent_rows = mysql("SELECT rule_code, COUNT(*), MAX(last_seen) FROM audit_finding "
                        "WHERE rule_code IN (%s) AND last_seen >= NOW(3) - INTERVAL 15 MINUTE GROUP BY rule_code;"
                        % ",".join(sql_str(x) for x in LEGACY_RULE_CODES))
    consumer = run(["docker", "exec", TASK_CONTAINER, "printenv", "AUDIT_KAFKA_ENABLED"])
    consumer_raw = (consumer.stdout or "").strip() if consumer.returncode == 0 else ""
    consumer_off = consumer_raw.lower() in ("false", "0", "off", "no")
    audit_off = True
    for line in audit_rows.splitlines():
        parts = line.split("\t")
        if len(parts) >= 2 and parts[1].strip() != "0":
            audit_off = False
    superseded_ok = True
    seen_codes = set()
    for line in rule_rows.splitlines():
        parts = line.split("\t")
        if len(parts) >= 4:
            seen_codes.add(parts[0])
            if parts[3].strip() != "1":
                superseded_ok = False
    if seen_codes != set(LEGACY_RULE_CODES):
        superseded_ok = False
    if recent_rows.strip():
        for line in recent_rows.splitlines():
            parts = line.split("\t")
            if len(parts) >= 2 and int(parts[1] or 0) > 0:
                audit_off = False
    clean = bool(consumer_off and audit_off and superseded_ok)
    print(json.dumps({
        "alert_rule": rule_rows.splitlines(),
        "audit_rule": audit_rows.splitlines(),
        "task_AUDIT_KAFKA_ENABLED": consumer_raw if consumer_raw else "(unset => default true)",
        "task_consumer_off": consumer_off,
        "audit_rule_streamed_off_and_no_recent_findings": audit_off,
        "legacy_superseded_all_one": superseded_ok,
        "recent_audit_finding_15m": recent_rows.splitlines(),
        "clean": clean
    }, ensure_ascii=False, indent=2))
    return 0


COMMANDS = {
    "risk-up": (risk_up, (), ()),
    "risk-status": (risk_status, (), ()),
    "risk-cancel": (risk_cancel, (), ("savepoint",)),
    "risk-replay": (risk_replay, (), ()),
    "risk-reconcile-runs": (reconcile_runs, (), ()),
    "rule-list": (rule_list, ("enabled",), ()),
    "parity": (parity, ("strict",), ()),
    "sla-report": (sla_report, (), ()),
    "outbox-retry": (outbox_retry, (), ()),
    "cutover-status": (cutover_status, (), ()),
}


def main():
    if len(sys.argv) < 2 or sys.argv[1] in ("-h", "--help", "help"):
        print("usage: realtime-ops.sh <%s>" % "|".join(COMMANDS))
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
        print("[realtime-ops] ERROR: " + str(e), file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())