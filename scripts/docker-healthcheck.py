#!/usr/bin/env python3
"""PHASE2-11 Docker 部署健康检查（供人和 AI 运行的一键只读检查）。

用法：python3 scripts/docker-healthcheck.py [--since 10m]
退出码：0 全通过；1 存在失败。
检查内容：compose 容器状态、近期日志 ERROR/Exception、gateway 登录与关键只读接口、
          行情最新交易日（对比 market_calendar）、collector 调度状态。
"""
from __future__ import annotations

import argparse
import hashlib
import json
import os
import re
import subprocess
import sys
import urllib.error
import urllib.parse
import urllib.request
from datetime import date, datetime, time

GATEWAY = "http://localhost:9000"
APP = ["gateway", "auth", "entry", "stock", "trade", "quant", "workflow", "task", "collector"]
INFRA = ["mysql", "nacos", "kafka", "redis", "sentinel"]
FLINK = ["flink_jobmanager", "flink_taskmanager"]
CKPT_MAX_AGE_SECONDS = 300
CKPT_START_GRACE_SECONDS = 120

# PHASE3-08 R2（只读增量；不改旧检查）
R2_TABLES = (
    "quant_factor_panel", "quant_factor_panel_value",
    "quant_factor_validation", "quant_factor_validation_horizon",
    "quant_factor_validation_daily", "quant_factor_correlation",
    "quant_strategy_version", "quant_backtest_run",
    "quant_backtest_equity_daily", "quant_backtest_trade",
    "quant_backtest_position_daily", "quant_experiment", "quant_research_report",
)
R2_RUNNING_STALE_SECONDS = 1800
R2_STAGE_LOCK_PREFIX = {
    "FACTOR_PANEL_BUILD": "hakira:r2:fp:",
    "FACTOR_VALIDATION": "hakira:r2:vl:",
    "FACTOR_CORRELATION": "hakira:r2:fc:",
    "BACKTEST": "hakira:r2:bt:",
}


def sh(cmd):
    p = subprocess.run(cmd, capture_output=True, text=True)
    return p.returncode, (p.stdout or p.stderr or "").strip()


def api(path, token=None, method="GET"):
    req = urllib.request.Request(GATEWAY + path, method=method)
    if token:
        req.add_header("Authorization", "Bearer " + token)
    with urllib.request.urlopen(req, timeout=20) as resp:
        return json.loads(resp.read().decode("utf-8"))


def parse_dt(value):
    """quant API 时间格式（yyyy-MM-ddTHH:mm:ss.SSS，无时区按本机时区）。"""
    if not isinstance(value, str) or not value.strip():
        return None
    s = value.strip()
    if s.endswith("Z"):
        s = s[:-1] + "+00:00"
    try:
        dt = datetime.fromisoformat(s)
    except ValueError:
        return None
    if dt.tzinfo is not None:
        dt = dt.astimezone().replace(tzinfo=None)
    return dt


def checkpoint_verdict(runrow, now=None, label="B0 LIVE"):
    """返回 (是否新鲜, 说明)。checkpointAt 为空时按启动时间给 120s 宽限，不误报初始 None。"""
    now = now or datetime.now()
    ckpt_at = parse_dt(runrow.get("checkpointAt"))
    if ckpt_at:
        age = int((now - ckpt_at).total_seconds())
        msg = f"{label} checkpoint runId={runrow.get('runId')} checkpointNo={runrow.get('checkpointNo')} age={age}s"
        if age <= CKPT_MAX_AGE_SECONDS:
            return True, msg + f" <= {CKPT_MAX_AGE_SECONDS}s"
        return False, msg + f" > {CKPT_MAX_AGE_SECONDS}s (checkpointAt={runrow.get('checkpointAt')})"
    started = (parse_dt(runrow.get("startedAt")) or parse_dt(runrow.get("heartbeatAt"))
               or parse_dt(runrow.get("createdAt")))
    age = int((now - started).total_seconds()) if started else 999999
    msg = f"{label} 启动后尚无 checkpoint: runId={runrow.get('runId')} age={age}s"
    if age <= CKPT_START_GRACE_SECONDS:
        return True, msg + f"（{CKPT_START_GRACE_SECONDS}s 宽限内）"
    return False, msg + f" > {CKPT_START_GRACE_SECONDS}s 宽限"


def _db_rows(sql):
    cmd = ["docker", "exec", "-i", os.getenv("MYSQL_CONTAINER", "hakira_ledger_mysql"), "mysql",
           "-u" + os.getenv("MYSQL_USER", "root"), "-p" + os.getenv("MYSQL_PASS", "root"), "-N", "-B",
           os.getenv("HAKIRA_DB_NAME", "hakira_ledger_dev"), "-e", sql]
    rc, out = sh(cmd)
    if rc != 0:
        raise RuntimeError((out or "")[:300])
    return [line.split("\t") for line in out.splitlines() if line.strip()]


def market_source_rows():
    rows = _db_rows("SELECT source_key, degraded, COALESCE(last_attempt_at,''), COALESCE(last_success_at,'') "
                    "FROM market_data_source_state;")
    out = {}
    for r in rows:
        if len(r) < 4:
            continue
        out[r[0]] = {"degraded": int(r[1] or 0), "last_attempt_at": r[2], "last_success_at": r[3]}
    return out


def market_source_verdict(rows, phase, now=None, trading_day=True, quote_poll=60, ann_poll=600,
                          win_start="07:00", win_end="23:30"):
    """§9.4 会话感知来源健康：OPEN 时强制 quote 新鲜；交易时段窗内强制 announcement；否则 WARN。返回 [(level,msg)]。"""
    now = now or datetime.now()
    out = []
    phase = str(phase or "UNKNOWN").upper()
    try:
        qlimit = 3 * int(quote_poll) + 60
        alimit = 2 * int(ann_poll) + 60
    except Exception:
        qlimit, alimit = 240, 1260
    q = rows.get("EASTMONEY_PUSH2_QUOTE")
    a = rows.get("CNINFO_ANNOUNCEMENT")
    if phase == "OPEN":
        if not q:
            out.append(("fail", "B2 来源 EASTMONEY_PUSH2_QUOTE 无 market_data_source_state 行（sessionPhase=OPEN）"))
        else:
            la = parse_dt(q.get("last_attempt_at"))
            ls = parse_dt(q.get("last_success_at"))
            okq = q.get("degraded", 0) == 0 and la is not None and ls is not None \
                and (now - la).total_seconds() <= qlimit and (now - ls).total_seconds() <= qlimit
            msg = (f"B2 来源 EASTMONEY_PUSH2_QUOTE degraded={q.get('degraded')} last_attempt={q.get('last_attempt_at')} "
                   f"last_success={q.get('last_success_at')} 阈值 {qlimit}s")
            out.append(("ok" if okq else "fail", msg))
    else:
        out.append(("warn", f"B2 来源 EASTMONEY_PUSH2_QUOTE 新鲜度未强制（sessionPhase={phase}；仅交易 OPEN 时 FAIL）"))
    try:
        ws = datetime.strptime(win_start, "%H:%M").time()
        we = datetime.strptime(win_end, "%H:%M").time()
    except Exception:
        ws, we = time(7, 0), time(23, 30)
    in_window = ws <= now.time() <= we
    if phase == "UNKNOWN":
        out.append(("warn", "B2 来源健康 sessionPhase=UNKNOWN（交易日历未覆盖），仅 WARN 不 FAIL"))
    elif trading_day and in_window:
        if not a:
            out.append(("fail", "B2 来源 CNINFO_ANNOUNCEMENT 无 market_data_source_state 行（公告窗口内交易日）"))
        else:
            la = parse_dt(a.get("last_attempt_at"))
            oka = a.get("degraded", 0) == 0 and la is not None and (now - la).total_seconds() <= alimit
            msg = (f"B2 来源 CNINFO_ANNOUNCEMENT degraded={a.get('degraded')} last_attempt={a.get('last_attempt_at')} "
                   f"阈值 {alimit}s")
            out.append(("ok" if oka else "fail", msg))
    else:
        out.append(("warn", f"B2 来源 CNINFO_ANNOUNCEMENT 新鲜度未强制（交易日={trading_day} 窗口内={in_window}）"))
    return out


def research_overview_verdict(d):
    """PHASE3-07 overview 的静态判定：返回 [(level,msg)]；无数据/非官方只 WARN，不 FAIL。"""
    out = []
    counts = d.get("counts") if isinstance(d.get("counts"), dict) else {}
    total = 0
    for v in counts.values():
        if isinstance(v, (int, float)):
            total += v
    industries = d.get("industrySnapshots") or []
    if not counts:
        total = (len(industries) + len(d.get("latestDatasetVersions") or [])
                 + len(d.get("latestFactorBatches") or []))
    if total == 0:
        out.append(("warn", "PHASE3-07 research overview 计数全为 0（无研究数据，不 FAIL）"))
    if not industries:
        out.append(("warn", "PHASE3-07 无行业快照（phase44/种子未就绪，不 FAIL）"))
    elif all(not bool(x.get("isOfficial")) for x in industries if isinstance(x, dict)):
        out.append(("warn", "PHASE3-07 行业快照均为非官方/人工种子（isOfficial=false；当前授权真实状态，不 FAIL）"))
    else:
        out.append(("ok", f"PHASE3-07 行业快照 {len(industries)} 个（含官方/公开 POC）"))
    batches = d.get("latestFactorBatches") or []
    failed = [b for b in batches if isinstance(b, dict) and str(b.get("status") or "").upper() == "FAILED"]
    if failed:
        out.append(("warn", f"PHASE3-07 最近因子批含 FAILED {len(failed)} 个（按需触发，不当作平台故障）"))
    if d.get("latestDatasetBuild") is None:
        out.append(("warn", "PHASE3-07 尚无 DATASET_BUILD attempt"))
    return out


def _sqlq(v):
    return str(v).replace("'", "''")


def research_dataset_db_verdict(now=None):
    """PHASE3-07 DATASET_BUILD 账本判定（只读 MySQL；返回 [(level,msg)]）。"""
    now = now or datetime.now()
    out = []
    rows = _db_rows("SELECT a.attempt_id,r.trade_date,a.status,a.attempt," +
                    "COALESCE(a.error_code,''),COALESCE(a.output_snapshot_id,'')," +
                    "COALESCE(a.started_at,'') FROM quant_pipeline_run r " +
                    "JOIN quant_pipeline_run_attempt a ON a.run_id=r.run_id " +
                    "WHERE r.pipeline_definition_id='P3_R1_RESEARCH_DATA' AND r.stage='DATASET_BUILD' " +
                    "ORDER BY r.trade_date DESC,a.attempt DESC LIMIT 1;")
    if not rows or len(rows[0]) < 7:
        return [("warn", "PHASE3-07 无任何 DATASET_BUILD attempt")]
    attempt_id, trade_date, status, _attempt, error_code, ds_id, started_at = rows[0][:7]
    status = (status or "").upper()
    if status == "FAILED":
        out.append(("fail", f"PHASE3-07 最近 asOf={trade_date} 的 DATASET_BUILD 最新 attempt FAILED " +
                           f"attemptId={attempt_id} errorCode={error_code}"))
    elif status == "RUNNING":
        started = parse_dt(started_at)
        age = int((now - started).total_seconds()) if started else None
        if age is not None and age > 1800:
            out.append(("fail", f"PHASE3-07 DATASET_BUILD RUNNING 陈旧 attemptId={attempt_id} " +
                               f"asOf={trade_date} age={age}s > 1800s（孤儿，重新 dataset-build 可收口）"))
        else:
            out.append(("ok", f"PHASE3-07 DATASET_BUILD RUNNING attemptId={attempt_id} asOf={trade_date} age={age}s"))
    elif status == "SUCCESS":
        q = _db_rows("SELECT COALESCE(quality_status,''),COALESCE(status,'') FROM quant_dataset_version " +
                     "WHERE dataset_version_id='" + _sqlq(ds_id) + "';")
        quality = q[0][0] if q and len(q[0]) > 0 else ""
        if quality == "WARN":
            rr = _db_rows("SELECT COALESCE(GROUP_CONCAT(rule_code ORDER BY rule_code),'') " +
                          "FROM data_quality_result WHERE dataset='" + _sqlq(ds_id) + "' " +
                          "AND status<>'PASS';")
            rules = rr[0][0] if rr and rr[0] else ""
            out.append(("warn", f"PHASE3-07 最新 datasetVersionId={ds_id} qualityStatus=WARN rules={rules}"))
        else:
            out.append(("ok", f"PHASE3-07 最近 asOf={trade_date} 最新 attempt SUCCESS datasetVersionId={ds_id}"))
    else:
        out.append(("warn", f"PHASE3-07 DATASET_BUILD 最新 attempt 状态={status} attemptId={attempt_id}"))

    running = _db_rows("SELECT a.attempt_id,r.trade_date,COALESCE(a.started_at,'') FROM quant_pipeline_run r " +
                       "JOIN quant_pipeline_run_attempt a ON a.run_id=r.run_id " +
                       "WHERE r.pipeline_definition_id='P3_R1_RESEARCH_DATA' AND r.stage='DATASET_BUILD' " +
                       "AND a.status='RUNNING';")
    for rid, tdate, started_raw in [x[:3] for x in running if len(x) >= 3]:
        started = parse_dt(started_raw)
        age = int((now - started).total_seconds()) if started else None
        if age is not None and age > 1800:
            out.append(("fail", f"PHASE3-07 DATASET_BUILD 存在陈旧 RUNNING attemptId={rid} " +
                               f"asOf={tdate} age={age}s > 1800s"))

    built = _db_rows("SELECT COALESCE(MAX(as_of_date),'') FROM quant_dataset_version " +
                     "WHERE status='PUBLISHED';")
    latest = _db_rows("SELECT COALESCE(MAX(trade_date),'') FROM market_calendar WHERE is_open=1;")
    built_date = built[0][0] if built and built[0] else ""
    latest_date = latest[0][0] if latest and latest[0] else ""
    if built_date and latest_date and built_date < latest_date:
        gap = _db_rows("SELECT COUNT(*) FROM market_calendar WHERE is_open=1 " +
                       "AND trade_date > '" + _sqlq(built_date) + "' " +
                       "AND trade_date <= '" + _sqlq(latest_date) + "';")
        try:
            gap_n = int(gap[0][0]) if gap and gap[0] else 0
        except ValueError:
            gap_n = 0
        if gap_n > 7:
            out.append(("warn", f"PHASE3-07 最近成功构建 asOf={built_date} 距最新日历交易日 " +
                               f"{latest_date} > 7 个交易日（gap={gap_n}）"))
    return out


# ---------------------------------------------------------------- PHASE3-08 R2

def research_r2_table_verdict(existing_tables):
    """PHASE3-08：13 张 phase45 新表存在性；缺任意只 WARN（未迁移环境不误红）。"""
    if isinstance(existing_tables, dict):
        existing_tables = existing_tables.keys()
    have = {str(x).strip().lower() for x in (existing_tables or [])}
    missing = [t for t in R2_TABLES if t not in have]
    if missing:
        return [("warn", "PHASE3-08 R2 新表缺失 " + str(len(missing)) + "/13（" +
                         ", ".join(missing) + "）；phase45 未迁移只 WARN，不 FAIL")]
    return [("ok", "PHASE3-08 R2 新表 13/13 存在")]


def research_r2_overview_verdict(overview):
    """PHASE3-08：/quant/research/overview 的 r2 块可读性（仅 OK/WARN）。"""
    out = []
    if not isinstance(overview, dict):
        return [("warn", "PHASE3-08 research overview 响应非对象（不 FAIL）")]
    r2 = overview.get("r2")
    if not isinstance(r2, dict):
        return [("warn", "PHASE3-08 research overview 尚无 r2 块（新 API 未部署/配置关闭；不 FAIL）")]
    counts = r2.get("counts") if isinstance(r2.get("counts"), dict) else {}
    total = sum(v for v in counts.values()
                if isinstance(v, (int, float)) and not isinstance(v, bool))
    latest_keys = ("latestPanels", "latestValidations", "latestCorrelations",
                   "latestBacktests", "latestExperiments")
    if not counts:
        for k in latest_keys:
            v = r2.get(k)
            if isinstance(v, list):
                total += len(v)
    if total == 0:
        out.append(("warn", "PHASE3-08 overview.r2 无数据（等待请求/ops；不 FAIL）"))
    else:
        detail = (",".join(str(k) + "=" + str(v) for k, v in counts.items())
                  if counts else ("latest=" + str(total)))
        out.append(("ok", "PHASE3-08 overview.r2 可读（" + detail[:180] + "）"))
    failed = []
    for k in latest_keys:
        v = r2.get(k)
        if isinstance(v, list):
            for it in v:
                if isinstance(it, dict) and str(it.get("status") or "").upper() == "FAILED":
                    ident = (it.get("panelId") or it.get("validationId") or it.get("correlationId")
                             or it.get("backtestId") or it.get("experimentId") or k)
                    failed.append(str(ident))
    if failed:
        out.append(("warn", "PHASE3-08 overview.r2 最近列表含 FAILED " + str(len(failed)) +
                           " 个: " + ",".join(failed[:5])))
    return out


def research_r2_jobs_verdict(runs, orphan_count=0, now=None):
    """PHASE3-08 ledger/attempt：最近 FAILED → FAIL；RUNNING > 30m 且锁未持有 → FAIL。"""
    out = []
    if isinstance(now, str):
        now = parse_dt(now)
    now = now or datetime.now()
    try:
        orphan_count = int(orphan_count or 0)
    except (TypeError, ValueError):
        orphan_count = 0
    if not runs:
        out.append(("warn", "PHASE3-08 尚无 P3_R2_% ledger/attempt 记录（无内建调度；等待 research-ops，不 FAIL）"))
        if orphan_count > 0:
            out.append(("warn", "PHASE3-08 ORPHANED_ATTEMPT 计数=" + str(orphan_count)))
        return out
    failed_total = 0
    stale_total = 0
    for r in runs:
        if not isinstance(r, dict):
            continue
        status = str(r.get("status") or "").upper()
        stage = str(r.get("stage") or "")
        run_id = str(r.get("runId") or r.get("run_id") or "")
        attempt_id = str(r.get("attemptId") or r.get("attempt_id") or "")
        error_code = str(r.get("errorCode") or r.get("error_code") or "")
        if status == "FAILED":
            failed_total += 1
            if failed_total <= 10:
                out.append(("fail", "PHASE3-08 " + stage + " FAILED runId=" + run_id +
                                   " attemptId=" + attempt_id + " errorCode=" + error_code))
        elif status == "RUNNING":
            started = parse_dt(r.get("startedAt") or r.get("updatedAt") or "")
            age = int((now - started).total_seconds()) if started else None
            if age is not None and age > R2_RUNNING_STALE_SECONDS:
                lock_held = r.get("lockHeld")
                if lock_held is True:
                    out.append(("warn", "PHASE3-08 " + stage + " RUNNING 超过 30 分钟但命名锁仍持有 runId=" +
                                       run_id + " age=" + str(age) + "s（可能长作业；不 FAIL）"))
                elif lock_held is False:
                    stale_total += 1
                    out.append(("fail", "PHASE3-08 " + stage + " RUNNING 陈旧且命名锁未持有 runId=" + run_id +
                                       " attemptId=" + attempt_id + " age=" + str(age) +
                                       "s > " + str(R2_RUNNING_STALE_SECONDS) + "s（重跑同对象可收口）"))
                else:
                    stale_total += 1
                    out.append(("fail", "PHASE3-08 " + stage + " RUNNING 超过 30 分钟 runId=" + run_id +
                                       " age=" + str(age) + "s（命名锁状态未确认，按陈旧 FAIL）"))
            else:
                out.append(("ok", "PHASE3-08 " + stage + " RUNNING runId=" + run_id +
                                  " age=" + str(age) + "s"))
        elif status == "PENDING":
            out.append(("warn", "PHASE3-08 " + stage + " PENDING runId=" + run_id + "（尚未执行）"))
    if failed_total > 10:
        out.append(("fail", "PHASE3-08 另有 " + str(failed_total - 10) + " 个 FAILED P3_R2_% run"))
    if orphan_count > 0:
        out.append(("warn", "PHASE3-08 ORPHANED_ATTEMPT 计数=" + str(orphan_count) +
                           "（历史孤儿 attempt；重跑同对象收口）"))
    else:
        out.append(("ok", "PHASE3-08 ORPHANED_ATTEMPT 计数=0"))
    if failed_total == 0 and stale_total == 0:
        out.append(("ok", "PHASE3-08 R2 ledger 最近 " + str(len(runs)) +
                          " 条无 FAILED/陈旧 RUNNING"))
    return out


def _r2_existing_tables():
    names = ",".join("'" + t + "'" for t in R2_TABLES)
    rows = _db_rows("SELECT table_name FROM information_schema.tables " +
                    "WHERE table_schema=DATABASE() AND table_name IN (" + names + ");")
    return {str(r[0]).strip().lower() for r in rows if r and r[0]}


def _r2_definition_object_id(pipeline_definition_id):
    s = str(pipeline_definition_id or "")
    if ":" in s:
        return s.split(":", 1)[1].strip()
    if s.startswith("QPR-"):
        return s[4:].strip()
    return ""


def _r2_lock_state(run):
    prefix = R2_STAGE_LOCK_PREFIX.get(str(run.get("stage") or "").upper())
    oid = _r2_definition_object_id(run.get("defId") or run.get("pipelineDefinitionId") or run.get("runId"))
    if not prefix or not oid:
        return None
    lock = prefix + oid
    if len(lock) > 64:
        return None
    try:
        rows = _db_rows("SELECT IS_USED_LOCK('" + _sqlq(lock) + "');")
    except Exception:  # noqa: BLE001
        return None
    if not rows or not rows[0]:
        return None
    val = str(rows[0][0] or "").strip().upper()
    if val in ("", "NULL", "NONE"):
        return False
    try:
        return int(float(val)) > 0
    except ValueError:
        return True


def research_r2_db_verdict(now=None):
    """PHASE3-08 R2 只读 DB 检查（新表存在性/对象数/最近 ledger/孤儿）。"""
    out = []
    try:
        existing = _r2_existing_tables()
    except Exception as exc:  # noqa: BLE001
        return [("warn", "PHASE3-08 R2 新表存在性查询失败（未迁移/无权限；不 FAIL）: " + str(exc)[:200])]
    out.extend(research_r2_table_verdict(existing))
    if any(t not in existing for t in R2_TABLES):
        return out
    count_sql = " UNION ALL ".join([
        "SELECT 'panel',COUNT(*),COALESCE(SUM(status='REQUESTED'),0) FROM quant_factor_panel",
        "SELECT 'validation',COUNT(*),COALESCE(SUM(status='REQUESTED'),0) FROM quant_factor_validation",
        "SELECT 'correlation',COUNT(*),COALESCE(SUM(status='REQUESTED'),0) FROM quant_factor_correlation",
        "SELECT 'backtest',COUNT(*),COALESCE(SUM(status='REQUESTED'),0) FROM quant_backtest_run",
        "SELECT 'experiment',COUNT(*),0 FROM quant_experiment",
        "SELECT 'report',COUNT(*),0 FROM quant_research_report",
        "SELECT 'strategy',COUNT(*),0 FROM quant_strategy_version",
    ]) + ";"
    count_rows = _db_rows(count_sql)
    total = 0
    requested = 0
    for r in count_rows:
        if len(r) >= 3:
            total += int(float(r[1] or 0))
            requested += int(float(r[2] or 0))
    if total == 0:
        out.append(("warn", "PHASE3-08 尚无对象数据（factor-panel/validation/correlation/backtest/"
                           "experiment/report/strategy 均为 0；等待 POST 请求 + research-ops）"))
    else:
        out.append(("ok", "PHASE3-08 R2 对象/策略版本共 " + str(total) + " 个（REQUESTED=" +
                          str(requested) + "）"))
        if requested > 0:
            out.append(("warn", "PHASE3-08 有 " + str(requested) +
                               " 个 REQUESTED 对象待 research-ops 执行（无内建调度）"))
    try:
        ds = _db_rows("SELECT COUNT(*) FROM quant_dataset_version WHERE status='PUBLISHED';")
        n_ds = int(float(ds[0][0] or 0)) if ds and ds[0] else 0
        if n_ds == 0:
            out.append(("warn", "PHASE3-08 依赖的 3-07 PUBLISHED dataset=0（无 3-07 数据，不阻塞）"))
    except Exception as exc:  # noqa: BLE001
        out.append(("warn", "PHASE3-08 依赖的 3-07 dataset 计数读取失败（不阻塞）: " + str(exc)[:160]))
    run_rows = _db_rows(
        "SELECT r.run_id,r.pipeline_definition_id,r.stage,r.trade_date,r.status," +
        "COALESCE(r.current_attempt_id,''),COALESCE(a.status,''),COALESCE(a.error_code,'')," +
        "COALESCE(a.started_at,''),COALESCE(r.updated_at,'') " +
        "FROM quant_pipeline_run r LEFT JOIN quant_pipeline_run_attempt a " +
        "ON a.attempt_id=r.current_attempt_id " +
        "WHERE r.pipeline_definition_id LIKE 'P3_R2_%' " +
        "ORDER BY COALESCE(r.updated_at,a.started_at) DESC LIMIT 200;")
    runs = []
    for r in run_rows:
        if len(r) < 10:
            continue
        run = {
            "runId": r[0], "defId": r[1], "stage": r[2], "tradeDate": r[3],
            "status": r[4], "attemptId": r[5], "attemptStatus": r[6], "errorCode": r[7],
            "startedAt": r[8], "updatedAt": r[9], "lockHeld": None,
        }
        if str(run["status"]).upper() == "RUNNING":
            run["lockHeld"] = _r2_lock_state(run)
        runs.append(run)
    try:
        oc = _db_rows("SELECT COUNT(*) FROM quant_pipeline_run_attempt a " +
                      "JOIN quant_pipeline_run r ON r.run_id=a.run_id " +
                      "WHERE r.pipeline_definition_id LIKE 'P3_R2_%' " +
                      "AND a.status='FAILED' AND a.error_code='ORPHANED_ATTEMPT';")
        orphan_count = int(float(oc[0][0] or 0)) if oc and oc[0] else 0
    except Exception:  # noqa: BLE001
        orphan_count = 0
        out.append(("warn", "PHASE3-08 ORPHANED_ATTEMPT 计数读取失败（不阻塞）"))
    out.extend(research_r2_jobs_verdict(runs, orphan_count, now))
    return out


# ---------------------------------------------------------------- PHASE3-10 A3

A3_RUNNING_STALE_SECONDS = 1800


def a3_lock_name(pipeline_definition_id, trade_date):
    """设计 §3.3 锁名：hakira:a3:<sha256(pipelineDefinitionId|tradeDate)[:16]>。"""
    raw = str(pipeline_definition_id or "") + "|" + str(trade_date or "")
    return "hakira:a3:" + hashlib.sha256(raw.encode("utf-8")).hexdigest()[:16]


def research_a3_run_verdict(run, detail=None, lock_held=None, now=None, latest_trading_day=None):
    """PHASE3-10：最新 NORMAL daily_run 只读健康判定（fail/warn/ok/info）。"""
    out = []
    if isinstance(now, str):
        now = parse_dt(now)
    now = now or datetime.now()
    run = run if isinstance(run, dict) else {}
    detail = detail if isinstance(detail, dict) else {}
    dd = detail.get("dailyRun") if isinstance(detail.get("dailyRun"), dict) else {}
    dc = detail.get("counts") if isinstance(detail.get("counts"), dict) else {}
    rid = run.get("dailyRunId") or run.get("daily_run_id") or dd.get("dailyRunId") or ""
    status = str(run.get("status") or dd.get("status") or "").upper()
    stage = run.get("currentStage") or run.get("current_stage") or dd.get("currentStage") or ""
    error_code = ""
    stages = detail.get("stages") if isinstance(detail.get("stages"), list) else []
    for s in stages:
        if (isinstance(s, dict) and s.get("stage") == stage
                and str(s.get("status") or "").upper() == "FAILED"):
            error_code = s.get("errorCode") or ""
            break
    if status == "FAILED":
        out.append(("fail", "PHASE3-10 A3 daily_run FAILED dailyRunId=" + str(rid) +
                           " currentStage=" + str(stage) + " errorCode=" + str(error_code)))
    elif status == "RUNNING":
        started_raw = (run.get("startedAt") or run.get("started_at") or dd.get("startedAt")
                       or run.get("updatedAt") or "")
        started = parse_dt(started_raw)
        age = int((now - started).total_seconds()) if started else None
        if lock_held is True:
            out.append(("warn", "PHASE3-10 A3 RUNNING 慢作业（命名锁仍持有）dailyRunId=" + str(rid) +
                               " stage=" + str(stage) + " age=" + str(age) + "s"))
        elif age is not None and age > A3_RUNNING_STALE_SECONDS:
            out.append(("fail", "PHASE3-10 A3 RUNNING 孤儿（age=" + str(age) +
                               "s > " + str(A3_RUNNING_STALE_SECONDS) +
                               "s 且无命名锁）；tick/retry 可收口 dailyRunId=" + str(rid) +
                               " stage=" + str(stage)))
        elif age is None:
            out.append(("warn", "PHASE3-10 A3 RUNNING 无法判断年龄（started_at 为空）dailyRunId=" +
                               str(rid) + " stage=" + str(stage)))
        else:
            out.append(("ok", "PHASE3-10 A3 RUNNING dailyRunId=" + str(rid) +
                              " stage=" + str(stage) + " age=" + str(age) + "s"))
    elif status == "WAITING_CONFIRMATION":
        pending = dc.get("pendingConfirmation")
        if pending is None:
            pending = dd.get("pendingConfirmationCount", "")
        out.append(("warn", "PHASE3-10 A3 WAITING_CONFIRMATION 待人工确认（正常）dailyRunId=" +
                           str(rid) + " pendingConfirmation=" + str(pending)))
        deadline_raw = run.get("formalDeadlineAt") or run.get("formal_deadline_at") or dd.get("formalDeadlineAt")
        deadline = parse_dt(deadline_raw)
        if deadline is not None and now > deadline:
            out.append(("warn", "PHASE3-10 A3 WAITING_CONFIRMATION 已过 formal_deadline_at（应 EXPIRED/待 tick）dailyRunId=" +
                               str(rid)))
    elif status == "EXPIRED":
        out.append(("warn", "PHASE3-10 A3 daily_run EXPIRED dailyRunId=" + str(rid)))
    elif status in ("CANCELLED", "SKIPPED", "PENDING"):
        out.append(("info", "PHASE3-10 A3 daily_run status=" + status + " dailyRunId=" + str(rid)))
    elif status == "SUCCESS":
        out.append(("ok", "PHASE3-10 A3 daily_run SUCCESS dailyRunId=" + str(rid) +
                          " currentStage=" + str(stage)))
    else:
        out.append(("warn", "PHASE3-10 A3 daily_run status=" + (status or "UNKNOWN") +
                           " dailyRunId=" + str(rid)))
    lr = detail.get("latestReplay") if isinstance(detail.get("latestReplay"), dict) else run.get("latestReplay")
    if isinstance(lr, dict) and (lr.get("valid") is False
                                 or str(lr.get("valid")).lower() == "false"):
        out.append(("fail", "PHASE3-10 A3 latestReplay valid=false replayId=" +
                           str(lr.get("replayId") or "") + " issueCount=" +
                           str(lr.get("issueCount"))))
    if latest_trading_day:
        td = run.get("tradeDate") or run.get("trade_date") or dd.get("tradeDate") or ""
        if td and str(td) < str(latest_trading_day):
            out.append(("warn", "PHASE3-10 A3 最新交易日 " + str(latest_trading_day) +
                               " 尚无 A3 daily_run（最近 tradeDate=" + str(td) + "；不 FAIL）"))
    return out


def research_a3_healthcheck(token):
    """PHASE3-10 A3 只读健康检查：表/最新 NORMAL run detail/锁/latestReplay；异常仅 WARN。"""
    try:
        rows = _db_rows("SELECT table_name FROM information_schema.tables " +
                        "WHERE table_schema=DATABASE() AND table_name='quant_daily_run';")
    except Exception as exc:  # noqa: BLE001
        return [("warn", "PHASE3-10 A3 表存在性查询失败（未迁移/无权限；不 FAIL）: " + str(exc)[:200])]
    if not any(r and str(r[0]).strip().lower() == "quant_daily_run" for r in rows):
        return [("warn", "PHASE3-10 A3 表尚未迁移/启用（quant_daily_run 缺失；不 FAIL）")]
    try:
        trows = _db_rows("SELECT trade_date FROM quant_daily_run " +
                         "ORDER BY trade_date DESC,created_at DESC,daily_run_id DESC LIMIT 1;")
    except Exception as exc:  # noqa: BLE001
        return [("warn", "PHASE3-10 A3 quant_daily_run 读取失败（不 FAIL）: " + str(exc)[:200])]
    dates = [str(r[0]).strip() for r in trows if r and re.match(r"^\d{4}-\d{2}-\d{2}$", str(r[0]).strip())]
    if not dates:
        return [("warn", "PHASE3-10 尚无 A3 daily_run（调度未启用/未运行；不 FAIL）")]
    tstar = dates[0]
    try:
        run_rows = _db_rows(
            "SELECT daily_run_id,pipeline_definition_id,trade_date,status,COALESCE(current_stage,'')," +
            "COALESCE(formal_deadline_at,''),COALESCE(started_at,''),COALESCE(updated_at,'') " +
            "FROM quant_daily_run WHERE run_mode='NORMAL' AND trade_date='" +
            _sqlq(tstar) + "' ORDER BY created_at DESC,daily_run_id DESC LIMIT 1;")
    except Exception as exc:  # noqa: BLE001
        return [("warn", "PHASE3-10 A3 quant_daily_run 读取失败（不 FAIL）: " + str(exc)[:200])]
    run_rows = [r for r in run_rows if len(r) >= 8]
    if not run_rows:
        return [("warn", "PHASE3-10 A3 " + tstar + " 尚无 NORMAL daily_run（不 FAIL）")]
    r = run_rows[0]
    run = {"dailyRunId": r[0], "pipelineDefinitionId": r[1], "tradeDate": r[2], "status": r[3],
           "currentStage": r[4], "formalDeadlineAt": r[5], "startedAt": r[6], "updatedAt": r[7]}
    rid = str(run["dailyRunId"] or "")
    latest_td = ""
    try:
        tdrows = _db_rows("SELECT COALESCE(MAX(trade_date),'') FROM market_calendar " +
                          "WHERE is_open=1 AND trade_date <= CURRENT_DATE();")
        latest_td = (tdrows[0][0] if tdrows and tdrows[0]
                     and re.match(r"^\d{4}-\d{2}-\d{2}$", str(tdrows[0][0]).strip()) else "")
    except Exception:  # noqa: BLE001
        latest_td = ""
    out = []
    try:
        ov = api("/quant/automation/overview", token)
        if not (isinstance(ov, dict) and str(ov.get("resultCode")) == "0"):
            out.append(("warn", "PHASE3-10 GET /quant/automation/overview 非 0 resultCode（不 FAIL）: " +
                               str(ov)[:160]))
    except urllib.error.HTTPError as he:
        out.append(("warn", "PHASE3-10 GET /quant/automation/overview HTTP " + str(he.code) +
                           "（不 FAIL）"))
    except Exception as exc:  # noqa: BLE001
        out.append(("warn", "PHASE3-10 GET /quant/automation/overview 异常（不 FAIL）: " + str(exc)[:160]))
    detail = None
    try:
        dj = api("/quant/automation/daily-runs/" + urllib.parse.quote(rid, safe=""), token)
        if isinstance(dj, dict) and str(dj.get("resultCode")) == "0" and isinstance(dj.get("data"), dict):
            detail = dj.get("data")
        else:
            out.append(("warn", "PHASE3-10 GET daily-run detail 非 0 resultCode（不 FAIL）: " +
                               str(dj)[:160]))
    except urllib.error.HTTPError as he:
        out.append(("warn", "PHASE3-10 GET daily-run detail HTTP " + str(he.code) + "（不 FAIL）"))
    except Exception as exc:  # noqa: BLE001
        out.append(("warn", "PHASE3-10 GET daily-run detail 异常（不 FAIL）: " + str(exc)[:160]))
    if isinstance(detail, dict) and isinstance(detail.get("dailyRun"), dict):
        dd = detail["dailyRun"]
        for k in ("dailyRunId", "pipelineDefinitionId", "tradeDate", "status", "currentStage",
                  "formalDeadlineAt", "startedAt", "updatedAt"):
            if dd.get(k) not in (None, ""):
                run[k] = dd.get(k)
    if detail is None or not isinstance(detail.get("latestReplay"), dict):
        try:
            rr = _db_rows(
                "SELECT replay_id,valid,issue_count FROM quant_chain_replay WHERE daily_run_id='" +
                _sqlq(rid) + "' ORDER BY created_at DESC,replay_id DESC LIMIT 1;")
            if rr and len(rr[0]) >= 3:
                run["latestReplay"] = {"replayId": rr[0][0],
                                       "valid": str(rr[0][1]).lower() in ("1", "true"),
                                       "issueCount": rr[0][2]}
        except Exception:  # noqa: BLE001
            pass
    lock_held = None
    if str(run.get("status") or "").upper() == "RUNNING":
        lock = a3_lock_name(run.get("pipelineDefinitionId"), run.get("tradeDate"))
        try:
            lrows = _db_rows("SELECT IS_USED_LOCK('" + _sqlq(lock) + "');")
            v = str(lrows[0][0] or "").strip().upper() if lrows and lrows[0] else "NULL"
            if v in ("", "NULL", "NONE", "0"):
                lock_held = False
            elif v.isdigit():
                lock_held = int(v) > 0
            else:
                lock_held = None
        except Exception:  # noqa: BLE001
            lock_held = None
    out.extend(research_a3_run_verdict(run, detail, lock_held, latest_trading_day=latest_td))
    return out


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--since", default="10m", help="检查近期日志的时间窗口（docker logs --since）")
    args = ap.parse_args()
    ok = True

    def good(msg):
        print("[OK]   " + msg)

    def bad(msg):
        nonlocal ok
        ok = False
        print("[FAIL] " + msg)

    print(f"== Docker 部署健康检查 {date.today()} ==")
    rc, out = sh(["docker", "ps", "--format", "{{.Names}}|{{.State}}"])
    states = dict(line.split("|", 1) for line in out.splitlines() if "|" in line)
    missing = [n for n in [f"hakira_ledger_{x}" for x in APP] if states.get(n) != "running"]
    if missing:
        bad("容器未运行: " + ", ".join(missing))
    else:
        good(f"应用+采集容器 {len(APP)}/{len(APP)} running")
    infra_missing = [n for n in [f"hakira_ledger_{x}" for x in INFRA] if states.get(n) != "running"]
    if infra_missing:
        bad("基础设施容器未运行: " + ", ".join(infra_missing))
    else:
        good("基础设施容器 5/5 running（mysql/nacos/kafka/redis/sentinel）")

    # 近期日志 ERROR / Exception
    errors = {}
    for n in APP + FLINK:
        c = f"hakira_ledger_{n}"
        rc, out = sh(["docker", "logs", "--since", args.since, c])
        cnt = sum(1 for line in (out or "").splitlines()
                  if re.search(r"(^|\s)ERROR(\s|$)|FATAL|Exception:|Caused by:", line))
        errors[n] = cnt
    bad_logs = {k: v for k, v in errors.items() if v > 0}
    if bad_logs:
        bad(f"近 {args.since} 日志有 ERROR/Exception: " + ", ".join(f"{k}={v}" for k, v in bad_logs.items()))
    else:
        good(f"近 {args.since} 全部应用/采集/Flink 容器日志 ERROR/Exception 为 0")

    # gateway 登录 + 关键只读接口
    token = None
    try:
        data = urllib.parse.urlencode({"username": "admin", "password": "admin123"}).encode()
        req = urllib.request.Request(GATEWAY + "/login", data=data, method="POST")
        with urllib.request.urlopen(req, timeout=20) as r:
            j = json.loads(r.read().decode("utf-8"))
        token = (j.get("data") or {}).get("token")
        if not token:
            bad("gateway /login 未返回 token: " + str(j)[:200])
        else:
            good("gateway /login 成功（JWT 已签发）")
    except Exception as exc:  # noqa: BLE001
        bad(f"gateway /login 异常: {exc}")

    if token:
        try:
            j = api("/trade/orders?page=1&size=1", token)
            good(f"GET /trade/orders → resultCode=0, total={j.get('data', {}).get('total')}")
            j = api("/quant/industries", token)
            qd = j.get("data") or []
            if j.get("resultCode") == 0 and qd:
                good(f"GET /quant/industries → resultCode=0, nodes={len(qd)}")
            else:
                bad(f"GET /quant/industries 异常: {str(j)[:200]}")
            j = api("/chain/verify", token)
            v = j.get("data") or {}
            if j.get("resultCode") == 0 and v.get("valid"):
                good(f"GET /chain/verify → valid=true, blocks={v.get('blockCount')}, records={v.get('recordCount')}, matchedVouchers={v.get('matchedVouchers')}")
            else:
                bad(f"chain verify invalid: valid={v.get('valid')}, mismatched={v.get('mismatchedVouchers')}")
            today_date = date.today()
            today = today_date.isoformat()
            cal = api(f"/market/calendar?start={date.fromordinal(today_date.toordinal()-20).isoformat()}&end={today}", token).get("data") or []
            opens = [c["tradeDate"] for c in cal if c.get("isOpen") in (1, True) and c.get("tradeDate", "") <= today]
            # PHASE2-16：collector 每交易日 17:35 才采当日行情；在此之前应比对上一已结算交易日，不能把当日算作缺失。
            pre_collect = False
            if opens and opens[-1] == today and datetime.now().time() < time(17, 35) and len(opens) > 1:
                pre_collect = True
                opens = opens[:-1]
            latest_expected = opens[-1] if opens else None
            if latest_expected:
                bars = api(f"/market/bars/daily?code=510300&start={latest_expected}&end={today}", token).get("data") or {}
                items = bars.get("items") or []
                latest_bar = items[-1]["tradeDate"] if items else None
                if pre_collect and latest_bar == today:
                    good(f"行情最新交易日 {latest_bar}（今日日线已提前到位，尚未到 17:35 定时采集）")
                elif latest_bar == latest_expected:
                    note = "；今日 17:35 采集前，按上一已结算交易日" if pre_collect else ""
                    good(f"行情最新交易日 {latest_bar}（510300 与交易日历一致{note}）")
                else:
                    bad(f"行情未补齐：交易日历最新={latest_expected}，510300 日线最新={latest_bar}")
            else:
                bad("无法从 /market/calendar 读取最近交易日")
        except Exception as exc:  # noqa: BLE001
            bad(f"gateway 只读接口异常: {exc}")

    # PHASE3-02 B0：Flink 容器/JDK17/LIVE 作业 + B0 账本 API
    flink_missing = [n for n in ("hakira_ledger_flink_jobmanager", "hakira_ledger_flink_taskmanager")
                     if states.get(n) != "running"]
    if flink_missing:
        bad("Flink 容器未运行: " + ", ".join(flink_missing))
    else:
        good("B0 Flink 容器 2/2 running（flink_jobmanager/flink_taskmanager）")
    try:
        rc, jv = sh(["docker", "exec", "hakira_ledger_flink_jobmanager", "java", "-version"])
        if 'version "17.' in (jv or ""):
            good("Flink 镜像 java -version = 17")
        else:
            bad("Flink 镜像不是 JDK17（应固定 flink:1.18.0-scala_2.12-java17 或 Dockerfile.flink）: " + (jv or "")[:120])
    except Exception as exc:  # noqa: BLE001
        bad(f"Flink java -version 检查异常: {exc}")
    try:
        flink_base = (os.getenv("FLINK_REST_URL") or "http://127.0.0.1:18081").rstrip("/")
        with urllib.request.urlopen(flink_base + "/jobs/overview", timeout=10) as r:
            fj = json.loads(r.read().decode("utf-8"))
        live = [j for j in fj.get("jobs", [])
                if j.get("name") == "b0-stream-ingest-normalize" and j.get("state") == "RUNNING"]
        if live:
            good("B0 Flink LIVE job RUNNING: " + live[0].get("jid", ""))
        else:
            bad("B0 Flink LIVE job 未 RUNNING（b0-stream-ingest-normalize）")
        # PHASE3-03 B1：STREAM_RISK_REVIEW 作业必须 RUNNING
        b1live = [j for j in fj.get("jobs", [])
                  if j.get("name") == "b1-stream-risk-review" and j.get("state") == "RUNNING"]
        if b1live:
            good("B1 Flink LIVE job RUNNING: " + b1live[0].get("jid", ""))
        else:
            bad("B1 Flink LIVE job 未 RUNNING（b1-stream-risk-review；缺失请运行 bash scripts/realtime-ops.sh risk-up）")
        # PHASE3-04 B2：STREAM_MARKET_REVIEW 作业必须 RUNNING
        b2live = [j for j in fj.get("jobs", [])
                  if j.get("name") == "b2-stream-market-review" and j.get("state") == "RUNNING"]
        if b2live:
            good("B2 Flink LIVE job RUNNING: " + b2live[0].get("jid", ""))
        else:
            bad("B2 Flink LIVE job 未 RUNNING（b2-stream-market-review；缺失请运行 bash scripts/market-ops.sh market-up）")
    except Exception as exc:  # noqa: BLE001
        bad(f"Flink REST 不可达({flink_base}): {exc}")
    if token:
        try:
            j = api("/quant/bigdata/stream/runs?jobCode=STREAM_INGEST_NORMALIZE&status=RUNNING&limit=20", token)
            arr = (j.get("data") or {}).get("items") or []
            runrow = next((x for x in arr if x.get("runMode") == "LIVE" and not x.get("stale")), None)
            if j.get("resultCode") == 0 and runrow:
                good(f"GET /quant/bigdata/stream/runs → LIVE RUNNING checkpoint={runrow.get('checkpointNo')}")
                fresh, msg = checkpoint_verdict(runrow)
                (good if fresh else bad)(msg)
            else:
                bad("GET /quant/bigdata/stream/runs 未返回健康 LIVE 运行: " + str(j)[:200])
        except Exception as exc:  # noqa: BLE001
            bad(f"B0 quant API 异常: {exc}")
        # PHASE3-03 B1：stream_job_run（job_code=STREAM_RISK_REVIEW）LIVE 行 RUNNING 且心跳新鲜
        try:
            j = api("/quant/bigdata/stream/runs?jobCode=STREAM_RISK_REVIEW&status=RUNNING&limit=20", token)
            arr = (j.get("data") or {}).get("items") or []
            runrow = next((x for x in arr if x.get("runMode") == "LIVE" and not x.get("stale")), None)
            if j.get("resultCode") == 0 and runrow:
                good(f"B1 STREAM_RISK_REVIEW LIVE RUNNING runId={runrow.get('runId')} "
                     f"heartbeat={runrow.get('heartbeatAt')} checkpoint={runrow.get('checkpointNo')}")
                fresh, msg = checkpoint_verdict(runrow, label="B1 LIVE")
                (good if fresh else bad)(msg)
            else:
                bad("GET /quant/bigdata/stream/runs 未返回健康 B1 LIVE 运行（jobCode=STREAM_RISK_REVIEW）: "
                    + str(j)[:200])
        except Exception as exc:  # noqa: BLE001
            bad(f"B1 quant stream/runs API 异常: {exc}")
        # PHASE3-03 B1：只读 API /quant/realtime/alerts/summary（ALERT_VIEW；admin token）
        try:
            j = api("/quant/realtime/alerts/summary", token)
            if j.get("resultCode") == 0 and isinstance(j.get("data"), dict):
                good("GET /quant/realtime/alerts/summary → resultCode=0（B1 实时告警摘要）")
            else:
                bad("GET /quant/realtime/alerts/summary 异常: " + str(j)[:200])
        except Exception as exc:  # noqa: BLE001
            bad(f"B1 quant realtime API 异常: {exc}")
        # PHASE3-04 B2：stream_job_run（job_code=STREAM_MARKET_REVIEW）LIVE 行 RUNNING 且心跳/checkpoint 新鲜
        try:
            j = api("/quant/bigdata/stream/runs?jobCode=STREAM_MARKET_REVIEW&status=RUNNING&limit=20", token)
            arr = (j.get("data") or {}).get("items") or []
            runrow = next((x for x in arr if x.get("runMode") == "LIVE" and not x.get("stale")), None)
            if j.get("resultCode") == 0 and runrow:
                good(f"B2 STREAM_MARKET_REVIEW LIVE RUNNING runId={runrow.get('runId')} "
                     f"heartbeat={runrow.get('heartbeatAt')} checkpoint={runrow.get('checkpointNo')}")
                fresh, msg = checkpoint_verdict(runrow, label="B2 LIVE")
                (good if fresh else bad)(msg)
            else:
                bad("GET /quant/bigdata/stream/runs 未返回健康 B2 LIVE 运行（jobCode=STREAM_MARKET_REVIEW）: "
                    + str(j)[:200])
        except Exception as exc:  # noqa: BLE001
            bad(f"B2 quant stream/runs API 异常: {exc}")
        # PHASE3-04 B2：market summary / quotes / alerts?family=MARKET_QUOTE + 会话感知来源健康
        try:
            j = api("/quant/market/summary", token)
            sdata = j.get("data") or {}
            if j.get("resultCode") == 0 and isinstance(sdata, dict):
                good("GET /quant/market/summary → resultCode=0")
                phase = str(sdata.get("sessionPhase") or (sdata.get("session") or {}).get("phase") or "UNKNOWN").upper()
                trading = sdata.get("isTradingDay")
                if trading is None:
                    trading = datetime.now().weekday() < 5
                try:
                    rows = market_source_rows()
                    for level, msg in market_source_verdict(
                            rows, phase, trading_day=bool(trading),
                            quote_poll=os.getenv("WATCH_QUOTE_POLL_SECONDS", "60"),
                            ann_poll=os.getenv("WATCH_ANNOUNCEMENT_POLL_SECONDS", "600"),
                            win_start=os.getenv("WATCH_ANNOUNCEMENT_WINDOW_START", "07:00"),
                            win_end=os.getenv("WATCH_ANNOUNCEMENT_WINDOW_END", "23:30")):
                        if level == "ok":
                            good(msg)
                        elif level == "fail":
                            bad(msg + "（排查: bash scripts/market-ops.sh source-status / collector 日志）")
                        else:
                            print("[WARN] " + msg)
                except Exception as exc:  # noqa: BLE001
                    bad(f"B2 来源健康读取失败: {exc}")
            else:
                bad("GET /quant/market/summary 异常: " + str(j)[:200])
        except Exception as exc:  # noqa: BLE001
            bad(f"B2 quant market summary API 异常: {exc}")
        try:
            j = api("/quant/market/quotes?limit=1", token)
            (good if j.get("resultCode") == 0 else bad)("GET /quant/market/quotes?limit=1 → resultCode=" + str(j.get("resultCode")))
            j = api("/quant/realtime/alerts?family=MARKET_QUOTE&limit=1", token)
            (good if j.get("resultCode") == 0 else bad)("GET /quant/realtime/alerts?family=MARKET_QUOTE&limit=1 → resultCode=" + str(j.get("resultCode")))
        except Exception as exc:  # noqa: BLE001
            bad(f"B2 quant market read API 异常: {exc}")
        # PHASE3-05 B3-lite：只读检查 B3 账本/API/孤儿（无记录 WARN 不 FAIL）
        try:
            rows = _db_rows("SELECT COALESCE(MAX(trade_date),'') FROM quant_pipeline_run "
                            "WHERE pipeline_definition_id='P3_B3_DAILY_LITE';")
            tstar = rows[0][0] if rows and rows[0] and rows[0][0] else None
            if not tstar:
                print("[WARN] B3 daily has no recorded run yet（无内建调度；不因此 FAIL）")
                tstar = date.today().isoformat()
            j = api(f"/quant/bigdata/b3/overview?tradeDate={tstar}", token)
            if j.get("resultCode") == 0 and isinstance(j.get("data"), dict):
                good(f"GET /quant/bigdata/b3/overview?tradeDate={tstar} → resultCode=0")
                stages = {s.get("stage"): s for s in (j["data"].get("stages") or []) if isinstance(s, dict)}
                if any(s.get("runId") for s in stages.values()):
                    for st in ("AUDIT_FULL", "MARKET_QUALITY_SNAPSHOT", "RECONCILE_STREAM_BATCH"):
                        s = stages.get(st) or {}
                        status = s.get("status")
                        if status == "FAILED":
                            bad(f"B3 {st} 最新 attempt FAILED attemptId={s.get('attemptId')} errorCode={s.get('errorCode')}")
                        elif status == "RUNNING":
                            lock = _db_rows(f"SELECT IS_USED_LOCK('hakira:b3:daily:{tstar}');")
                            used = bool(lock and lock[0] and lock[0][0] and lock[0][0] != 'NULL')
                            started = parse_dt(s.get("startedAt"))
                            age = int((datetime.now() - started).total_seconds()) if started else 0
                            if used:
                                good(f"B3 {st} RUNNING（锁持有中；age={age}s）")
                            elif age > 1800:
                                bad(f"B3 {st} RUNNING 但当日锁未持有超过 30 分钟（孤儿 attempt，同 T 重跑可收口）")
                            else:
                                print(f"[WARN] B3 {st} RUNNING 且当日锁未持有（age={age}s；同 T 重跑可收口）")
                        elif status in ("SUCCESS", "SKIPPED"):
                            pass
                        else:
                            print(f"[WARN] B3 {st} 状态={status}")
                else:
                    print("[WARN] B3 尚无 stage 记录（未运行/非交易日不判 FAIL）")
                try:
                    rj = api(f"/quant/bigdata/b3/reconcile/summary?tradeDate={tstar}", token)
                    if rj.get("resultCode") == 0 and isinstance(rj.get("data"), dict):
                        und = rj["data"].get("unexplainedCount") or 0
                        if und:
                            print(f"[WARN] B3 流批对账 unexplainedCount={und}（NEEDS_REVIEW，需人工查证）")
                        else:
                            good("B3 流批对账 summary 可读（无未解释差异）")
                    else:
                        bad("GET /quant/bigdata/b3/reconcile/summary 异常: " + str(rj)[:200])
                except Exception as exc:  # noqa: BLE001
                    bad(f"B3 reconcile summary API 异常: {exc}")
            else:
                bad("GET /quant/bigdata/b3/overview 异常: " + str(j)[:200])
        except Exception as exc:  # noqa: BLE001
            bad(f"B3 账本/API 只读检查失败: {exc}")

        # PHASE3-07 研究数据底座：overview + DATASET_BUILD 账本（只读；新表缺失仅 WARN）
        try:
            ov = None
            overview_ok = False
            try:
                ov = api("/quant/research/overview", token)
            except urllib.error.HTTPError as he:
                if he.code == 404:
                    print("[WARN] GET /quant/research/overview 404（phase44 未迁移/新 API 未部署，不阻断旧检查）")
                else:
                    bad(f"GET /quant/research/overview HTTP {he.code}（PHASE3-07 research API 不可用）")
            except Exception as exc:  # noqa: BLE001
                bad(f"GET /quant/research/overview 异常: {exc}")
            if ov is not None:
                if ov.get("resultCode") != 0:
                    # quant 的 QuantExceptionHandler 把 DataAccessException 映射为 HTTP200 resultCode=1
                    # （未迁移时 errorInfo='查询失败: ...'）；按设计未迁移环境只 WARN，不阻断旧检查。
                    info = str(ov.get("errorInfo") or "")
                    print("[WARN] GET /quant/research/overview resultCode=1（未迁移/查询失败，按设计不 FAIL）: "
                          + info[:200])
                else:
                    overview_ok = True
                    od = ov.get("data") or {}
                    good("GET /quant/research/overview → resultCode=0")
                    for lvl, msg in research_overview_verdict(od):
                        if lvl == "fail":
                            bad(msg)
                        elif lvl == "warn":
                            print("[WARN] " + msg)
                        else:
                            good(msg)
                    for lvl, msg in research_r2_overview_verdict(od):
                        if lvl == "fail":
                            bad(msg)
                        elif lvl == "warn":
                            print("[WARN] " + msg)
                        else:
                            good(msg)
            if overview_ok:
                try:
                    for lvl, msg in research_dataset_db_verdict():
                        if lvl == "fail":
                            bad(msg)
                        elif lvl == "warn":
                            print("[WARN] " + msg)
                        else:
                            good(msg)
                except Exception as exc:  # noqa: BLE001
                    print(f"[WARN] PHASE3-07 dataset 账本读取失败（不阻断旧检查）: {str(exc)[:240]}")
        except Exception as exc:  # noqa: BLE001
            print(f"[WARN] PHASE3-07 research 检查异常（不阻断旧检查）: {str(exc)[:240]}")

        # PHASE3-08 R2：只读增量（13 表存在性/最近 FAILED/陈旧 RUNNING/无数据 WARN；不动旧检查）
        try:
            for lvl, msg in research_r2_db_verdict():
                if lvl == "fail":
                    bad(msg)
                elif lvl == "warn":
                    print("[WARN] " + msg)
                else:
                    good(msg)
        except Exception as exc:  # noqa: BLE001
            print(f"[WARN] PHASE3-08 R2 账本读取失败（不阻断旧检查）: {str(exc)[:240]}")

        # PHASE3-10 A3：只读增量（表存在性/最新 NORMAL run detail/锁/latestReplay；异常仅 WARN）
        try:
            for lvl, msg in research_a3_healthcheck(token):
                if lvl == "fail":
                    bad(msg)
                elif lvl == "warn":
                    print("[WARN] " + msg)
                elif lvl == "info":
                    print("[INFO] " + msg)
                else:
                    good(msg)
        except Exception as exc:  # noqa: BLE001
            print(f"[WARN] PHASE3-10 A3 检查异常（不阻断旧检查）: {str(exc)[:240]}")

    _rc, out = sh(["docker", "logs", "--tail", "500", "hakira_ledger_collector"])
    _lines = [line.strip() for line in (out or "").splitlines() if line.strip()]
    _schedule = [line for line in _lines
                 if "[collector] next run" in line or "[collector] start" in line]
    tail = _schedule[-1] if _schedule else (_lines[-1] if _lines else "")
    if _schedule:
        good("collector 调度日志: " + tail[:160])
    else:
        bad("collector 未见调度日志: " + tail[:160])

    print("== " + ("全部通过" if ok else "存在失败项，请检查上面 FAIL") + " ==")
    return 0 if ok else 1


if __name__ == "__main__":
    raise SystemExit(main())
