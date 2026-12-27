#!/usr/bin/env python3
"""PHASE3-05 B3-lite 运维入口（audit-full / market-quality / reconcile / daily / status / cutover-status）。

只读 status/cutover-status；作业写仅由 Spark job 落 B3 新表/共享账本。无内建调度。
环境变量沿用 MYSQL_CONTAINER、MYSQL_USER、MYSQL_PASS、HAKIRA_DB_NAME；无新密钥。
"""
from __future__ import annotations

import os
import re
import subprocess
import sys
from datetime import datetime, timedelta, timezone

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
os.chdir(ROOT)
MYSQL_CONTAINER = os.getenv("MYSQL_CONTAINER", "hakira_ledger_mysql")
MYSQL_USER = os.getenv("MYSQL_USER", "root")
MYSQL_PASS = os.getenv("MYSQL_PASS", "root")
DB_NAME = os.getenv("HAKIRA_DB_NAME", "hakira_ledger_dev")
SPARK_SERVICE = os.getenv("SPARK_JOB_SERVICE", "spark-job")
SHANGHAI = timezone(timedelta(hours=8))

STAGES = {
    "audit-full": ("AUDIT_FULL", "com.hakira.ledger.spark.job.DailyFullAuditJob"),
    "market-quality": ("MARKET_QUALITY_SNAPSHOT", "com.hakira.ledger.spark.job.DailyMarketQualityJob"),
    "reconcile": ("RECONCILE_STREAM_BATCH", "com.hakira.ledger.spark.job.DailyReconcileJob"),
}


def user():
    return os.getenv("USER") or os.getenv("SUDO_USER") or "ops"


def mysql_query(sql, timeout=60):
    p = subprocess.run(["docker", "exec", "-i", MYSQL_CONTAINER, "mysql", "-u" + MYSQL_USER,
                        "-p" + MYSQL_PASS, "-N", "-B", DB_NAME], input=sql, text=True,
                       capture_output=True, timeout=timeout)
    if p.returncode != 0:
        raise RuntimeError((p.stderr or p.stdout or "")[:800])
    return p.stdout.strip()


def parse_opts(args, value_opts, bool_opts):
    opts = {}
    i = 0
    while i < len(args):
        a = args[i]
        if not a.startswith("--") or len(a) <= 2:
            raise SystemExit(2)
        body = a[2:]
        if "=" in body:
            k, v = body.split("=", 1)
            inline = True
        else:
            k, v, inline = body, None, False
        if k in bool_opts:
            if inline:
                opts[k] = v.strip().lower() not in ("0", "false", "no", "off")
            elif i + 1 < len(args) and args[i + 1].lower() in ("true", "false"):
                opts[k] = args[i + 1].lower() == "true"
                i += 1
            else:
                opts[k] = True
        elif k in value_opts:
            if not inline:
                if i + 1 >= len(args):
                    raise SystemExit(2)
                i += 1
                v = args[i]
            opts[k] = v
        else:
            raise SystemExit(2)
        i += 1
    return opts


def require_trade_date(opts):
    td = opts.get("trade-date")
    if not td or not re.match(r"^\d{4}-\d{2}-\d{2}$", td):
        print("usage: --trade-date yyyy-MM-dd is required", file=sys.stderr)
        raise SystemExit(2)
    return td


def now_iso():
    return datetime.now(SHANGHAI).isoformat(timespec="milliseconds")


def spark_args(stage, td, triggered_by, as_of=None, strict=False):
    _stage, main_class = STAGES[stage]
    args = ["docker", "compose", "--profile", "jobs", "run", "--rm", SPARK_SERVICE,
            "/opt/spark/bin/spark-submit", "--master", "local[2]",
            "--class", main_class,
            "--conf", "spark.ui.enabled=false", "--conf", "spark.sql.session.timeZone=Asia/Shanghai",
            "--conf", "spark.driver.memory=512m",
            "/opt/spark/jars/hakira-ledger-spark-job.jar",
            "--tradeDate", td, "--triggeredBy", triggered_by]
    if as_of is not None:
        args += ["--asOf", as_of]
    if strict:
        args += ["--strict"]
    return args


def run_stage(stage, td, triggered_by, as_of=None, strict=False):
    args = spark_args(stage, td, triggered_by, as_of=as_of, strict=strict)
    p = subprocess.run(args, text=True, capture_output=True)
    if p.stdout:
        sys.stdout.write(p.stdout)
    if p.stderr:
        sys.stderr.write(p.stderr)
    return p.returncode


def triggered_by(opts):
    v = (opts.get("triggered-by") or user()).strip()
    return v[:64] if v else "ops"


def cmd_audit_full(args):
    o = parse_opts(args, {"trade-date", "triggered-by"}, set())
    return run_stage("audit-full", require_trade_date(o), triggered_by(o))


def cmd_market_quality(args):
    o = parse_opts(args, {"trade-date", "as-of", "triggered-by"}, set())
    return run_stage("market-quality", require_trade_date(o), triggered_by(o), as_of=o.get("as-of"))


def cmd_reconcile(args):
    o = parse_opts(args, {"trade-date", "triggered-by"}, {"strict"})
    return run_stage("reconcile", require_trade_date(o), triggered_by(o), strict=bool(o.get("strict")))


def cmd_daily(args):
    o = parse_opts(args, {"trade-date", "as-of", "triggered-by"}, set())
    td = require_trade_date(o)
    trig = triggered_by(o)
    asof = o.get("as-of") or now_iso()
    for stage, ao in (("audit-full", None), ("market-quality", asof), ("reconcile", None)):
        rc = run_stage(stage, td, trig, as_of=ao)
        if rc != 0:
            return rc
    return 0


def cmd_status(args):
    o = parse_opts(args, {"trade-date"}, set())
    td = o.get("trade-date")
    where = " WHERE r.pipeline_definition_id='P3_B3_DAILY_LITE'"
    if td:
        where += " AND r.trade_date='" + td.replace("'", "''") + "'"
    sql = ("SELECT r.stage,r.trade_date,r.status,r.attempt,COALESCE(r.current_attempt_id,''),"
           "COALESCE(a.data_cutoff,''),COALESCE(a.error_code,''),COALESCE(a.metrics_json,'') "
           "FROM quant_pipeline_run r LEFT JOIN quant_pipeline_run_attempt a ON a.attempt_id=r.current_attempt_id "
           + where + " ORDER BY r.trade_date DESC,r.stage ASC LIMIT 60;")
    try:
        print(mysql_query(sql))
    except Exception as exc:  # noqa: BLE001
        print("B3 status failed: " + str(exc), file=sys.stderr)
        return 1
    return 0


def cmd_cutover_status(args):
    if args:
        print("cutover-status takes no arguments", file=sys.stderr)
        return 2
    sql = ("SELECT rule_code,enabled FROM audit_rule WHERE rule_code IN "
           "('VOUCHER_WITHOUT_FILL','CROSS_PERIOD','DUPLICATE_VOUCHER','COST_MISMATCH','CASH_MISMATCH') "
           "ORDER BY rule_code;")
    try:
        print("-- legacy audit_rule.enabled (5 B3-owned rules) --")
        print(mysql_query(sql))
        print("-- latest AUDIT_FULL attempt --")
        print(mysql_query("SELECT a.attempt_id,a.status,COALESCE(a.data_cutoff,''),COALESCE(a.error_code,'') "
                          "FROM quant_pipeline_run r JOIN quant_pipeline_run_attempt a ON a.attempt_id=r.current_attempt_id "
                          "WHERE r.pipeline_definition_id='P3_B3_DAILY_LITE' AND r.stage='AUDIT_FULL' "
                          "ORDER BY r.trade_date DESC LIMIT 1;"))
    except Exception as exc:  # noqa: BLE001
        print("B3 cutover-status failed: " + str(exc), file=sys.stderr)
        return 1
    return 0


COMMANDS = {
    "audit-full": cmd_audit_full,
    "market-quality": cmd_market_quality,
    "reconcile": cmd_reconcile,
    "daily": cmd_daily,
    "status": cmd_status,
    "cutover-status": cmd_cutover_status,
}


def main():
    if len(sys.argv) < 2 or sys.argv[1] not in COMMANDS:
        print("usage: b3-ops.sh <audit-full|market-quality|reconcile|daily|status|cutover-status> ...", file=sys.stderr)
        return 2
    try:
        return COMMANDS[sys.argv[1]](sys.argv[2:])
    except SystemExit as e:
        return int(e.code) if isinstance(e.code, int) else 2
    except Exception as exc:  # noqa: BLE001
        print("B3 ops failed: " + str(exc), file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())

