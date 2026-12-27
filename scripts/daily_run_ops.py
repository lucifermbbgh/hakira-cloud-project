#!/usr/bin/env python3
"""PHASE3-10 A3 自动化日跑运维 CLI（prereq / run / tick / retry / cancel / verify / status）。

认证沿用 scripts/docker-healthcheck.py：POST {HAKIRA_GATEWAY_URL}/login（admin/admin123，可由
HAKIRA_ADMIN_USER/HAKIRA_ADMIN_PASSWORD 覆盖）取得 token；写请求另带 X-User-Name。
operator 解析顺序：--operator、环境变量 A3_OPERATOR、$USER（再 SUDO_USER）；为空 → exit 2。

退出码：0 成功；1 业务失败/API 非锁错误；2 参数或配置错误；3 DAILY_RUN_LOCK_BUSY。
prereq 按顺序调用既有脚本并原样返回其退出码（失败即停，不调用 A3 API）。
本 CLI 只做薄编排；锁、幂等、状态机与 attempt 全部由 quant 服务端负责。
"""
from __future__ import annotations

import json
import os
import re
import subprocess
import sys
import urllib.error
import urllib.parse
import urllib.request
from datetime import date, datetime

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
os.chdir(ROOT)


class UsageError(Exception):
    """参数/配置错误 → exit 2（在发起任何网络请求前抛出）。"""


class ApiFailure(Exception):
    """API 业务失败：code=1；DAILY_RUN_LOCK_BUSY → code=3。"""

    def __init__(self, message, code=1):
        super().__init__(message)
        self.code = code


def gateway_url():
    return (os.getenv("HAKIRA_GATEWAY_URL") or "http://localhost:9000").rstrip("/")


def parse_opts(args, value_opts, bool_opts=()):
    opts = {}
    i = 0
    while i < len(args):
        a = args[i]
        if not a.startswith("--") or len(a) <= 2:
            raise UsageError("unexpected argument: " + str(a))
        body = a[2:]
        if "=" in body:
            k, v = body.split("=", 1)
            inline = True
        else:
            k, v, inline = body, None, False
        if k in bool_opts:
            opts[k] = (v.strip().lower() not in ("0", "false", "no", "off")) if inline else True
        elif k in value_opts:
            if not inline:
                if i + 1 >= len(args):
                    raise UsageError("missing value for --" + k)
                i += 1
                v = args[i]
            opts[k] = v
        else:
            raise UsageError("unknown option: --" + k)
        i += 1
    return opts


def valid_ymd(s):
    if not isinstance(s, str) or not re.match(r"^\d{4}-\d{2}-\d{2}$", s):
        return False
    try:
        date.fromisoformat(s)
        return True
    except ValueError:
        return False


def valid_as_of(s):
    if not isinstance(s, str) or not s.strip():
        return False
    t = s.strip()
    if t.endswith("Z"):
        t = t[:-1] + "+00:00"
    try:
        datetime.fromisoformat(t)
        return True
    except ValueError:
        return False


def valid_object_id(value, max_len):
    return (isinstance(value, str) and bool(value) and len(value) <= max_len
            and re.match(r"^[A-Za-z0-9][A-Za-z0-9._:-]*$", value) is not None)


def require_trade_date(o):
    td = (o.get("trade-date") or "").strip()
    if not valid_ymd(td):
        raise UsageError("--trade-date yyyy-MM-dd is required and must be valid")
    return td


def require_pipeline(o, required=True):
    p = o.get("pipeline")
    if p is None:
        if required:
            raise UsageError("--pipeline is required")
        return None
    p = str(p).strip()
    if not valid_object_id(p, 64):
        raise UsageError("invalid --pipeline (1..64 chars, [A-Za-z0-9._:-])")
    return p


def require_run_id(o):
    rid = (o.get("daily-run-id") or "").strip()
    if not valid_object_id(rid, 48):
        raise UsageError("invalid --daily-run-id (1..48 chars, [A-Za-z0-9._:-])")
    return rid


def resolve_operator(o):
    v = o.get("operator")
    if v is None:
        v = (os.getenv("A3_OPERATOR") or os.getenv("USER") or os.getenv("SUDO_USER") or "")
    v = str(v).strip()
    if not v:
        raise UsageError("operator is required: pass --operator, set A3_OPERATOR or USER")
    if len(v) > 64:
        raise UsageError("operator too long (max 64)")
    return v


def login():
    user = os.getenv("HAKIRA_ADMIN_USER") or "admin"
    password = os.getenv("HAKIRA_ADMIN_PASSWORD") or "admin123"
    data = urllib.parse.urlencode({"username": user, "password": password}).encode("utf-8")
    req = urllib.request.Request(gateway_url() + "/login", data=data, method="POST")
    try:
        with urllib.request.urlopen(req, timeout=20) as r:
            j = json.loads(r.read().decode("utf-8"))
    except Exception as exc:  # noqa: BLE001
        raise ApiFailure("login failed: " + str(exc)[:240], 1)
    token = (j.get("data") or {}).get("token") if isinstance(j, dict) else None
    if not token:
        raise ApiFailure("login did not return a token", 1)
    return token


def _unwrap(j):
    rc = j.get("resultCode")
    if rc is not None and str(rc) != "0":
        info = (j.get("errorInfo") or j.get("errorMsg") or j.get("message")
                or ("resultCode=" + str(rc)))
        code = 3 if "DAILY_RUN_LOCK_BUSY" in str(info) else 1
        raise ApiFailure(str(info), code)
    return j.get("data")


def api_request(method, path, token, body=None, operator=None):
    data = json.dumps(body, ensure_ascii=False).encode("utf-8") if body is not None else None
    req = urllib.request.Request(gateway_url() + path, data=data, method=method)
    if data is not None:
        req.add_header("Content-Type", "application/json")
    req.add_header("Authorization", "Bearer " + token)
    if operator:
        req.add_header("X-User-Name", operator)
    try:
        with urllib.request.urlopen(req, timeout=60) as r:
            raw = r.read().decode("utf-8")
    except urllib.error.HTTPError as he:
        raw = he.read().decode("utf-8", "replace")
        try:
            j = json.loads(raw)
        except Exception:  # noqa: BLE001
            j = None
        if isinstance(j, dict) and j.get("resultCode") is not None:
            return _unwrap(j)
        raise ApiFailure("HTTP " + str(he.code) + ": " + raw[:240].replace("\n", " "), 1)
    except ApiFailure:
        raise
    except Exception as exc:  # noqa: BLE001
        raise ApiFailure("request failed: " + str(exc)[:240], 1)
    try:
        j = json.loads(raw)
    except Exception:  # noqa: BLE001
        raise ApiFailure("API response is not JSON: " + raw[:200].replace("\n", " "), 1)
    if not isinstance(j, dict):
        raise ApiFailure("API response is not a JSON object", 1)
    return _unwrap(j)


def _detail_parts(data):
    if not isinstance(data, dict):
        return {}, {}
    dr = data.get("dailyRun") if isinstance(data.get("dailyRun"), dict) else {}
    counts = data.get("counts") if isinstance(data.get("counts"), dict) else {}
    return dr, counts


def print_detail_summary(data):
    if not isinstance(data, dict):
        data = {}
    dr, counts = _detail_parts(data)
    rid = dr.get("dailyRunId") or (data or {}).get("dailyRunId") or ""
    status = dr.get("status") or (data or {}).get("status") or ""
    stage = dr.get("currentStage") or dr.get("current_stage") or (data or {}).get("currentStage") or ""
    pending = counts.get("pendingConfirmation")
    if pending is None:
        pending = dr.get("pendingConfirmationCount")
    if pending is None:
        pending = (data or {}).get("pendingConfirmation")
    print("dailyRunId=%s status=%s currentStage=%s pendingConfirmation=%s" %
          (rid, status, stage, "" if pending is None else pending))
    if counts:
        print("counts=" + json.dumps(counts, ensure_ascii=False, sort_keys=True))


def detail_exit_code(data):
    if not isinstance(data, dict):
        data = {}
    dr, _ = _detail_parts(data)
    status = str(dr.get("status") or (data or {}).get("status") or "").upper()
    return 1 if status == "FAILED" else 0


def emit_json(data):
    print(json.dumps(data, ensure_ascii=False))


def cmd_run(args):
    o = parse_opts(args, {"trade-date", "pipeline", "mode", "reason", "request-id", "operator"},
                    {"json"})
    td = require_trade_date(o)
    pipeline = require_pipeline(o)
    mode = str(o.get("mode") or "NORMAL").strip().upper()
    if mode not in ("NORMAL", "BACKFILL"):
        raise UsageError("--mode must be NORMAL or BACKFILL")
    reason_raw = o.get("reason")
    reason = str(reason_raw).strip() if reason_raw is not None else None
    if reason is not None and len(reason) > 500:
        raise UsageError("--reason too long (max 500)")
    if mode == "BACKFILL" and not reason:
        raise UsageError("--reason is required for --mode BACKFILL")
    request_id = o.get("request-id")
    if request_id is not None:
        request_id = str(request_id)
        if not request_id.strip() or len(request_id) > 64:
            raise UsageError("--request-id must be 1..64 chars")
    operator = resolve_operator(o)
    token = login()
    body = {"pipelineDefinitionId": pipeline, "tradeDate": td, "runMode": mode}
    if reason:
        body["backfillReason"] = reason
    if request_id:
        body["requestId"] = request_id
    data = api_request("POST", "/quant/automation/daily-runs", token, body, operator)
    if o.get("json"):
        emit_json(data)
    else:
        print_detail_summary(data)
    return detail_exit_code(data)


def cmd_tick(args):
    o = parse_opts(args, {"pipeline", "operator"}, {"json"})
    pipeline = require_pipeline(o, required=False)
    operator = resolve_operator(o)
    token = login()
    body = {"pipelineDefinitionId": pipeline} if pipeline else {}
    data = api_request("POST", "/quant/automation/tick", token, body, operator)
    if not isinstance(data, dict):
        raise ApiFailure("tick response data is not a JSON object", 1)
    results = data.get("results") if isinstance(data.get("results"), list) else []
    if o.get("json"):
        emit_json(data)
    else:
        if not results:
            print("results=[]")
        for r in results:
            if not isinstance(r, dict):
                r = {}
            bits = ["pipelineDefinitionId=" + str(r.get("pipelineDefinitionId") or ""),
                    "outcome=" + str(r.get("outcome") or "")]
            for k in ("dailyRunId", "status", "reason"):
                if r.get(k) is not None:
                    bits.append(k + "=" + str(r.get(k)))
            print(" ".join(bits))
    failed = any(str(r.get("outcome") or "").upper() == "FAILED"
                 or str(r.get("status") or "").upper() == "FAILED"
                 for r in results if isinstance(r, dict))
    lock_busy = any(str(r.get("outcome") or "").upper() == "LOCK_BUSY"
                    for r in results if isinstance(r, dict))
    if failed:
        return 1
    if lock_busy:
        return 3
    return 0


def cmd_retry(args):
    o = parse_opts(args, {"daily-run-id", "operator"}, {"json"})
    rid = require_run_id(o)
    operator = resolve_operator(o)
    token = login()
    data = api_request("POST", "/quant/automation/daily-runs/" + urllib.parse.quote(rid, safe="") +
                        "/retry", token, {}, operator)
    if o.get("json"):
        emit_json(data)
    else:
        print_detail_summary(data)
    return detail_exit_code(data)


def cmd_cancel(args):
    o = parse_opts(args, {"daily-run-id", "reason", "operator"}, {"json"})
    rid = require_run_id(o)
    reason = o.get("reason")
    if reason is None or not str(reason).strip():
        raise UsageError("--reason is required")
    if len(str(reason)) > 500:
        raise UsageError("--reason too long (max 500)")
    operator = resolve_operator(o)
    token = login()
    data = api_request("POST", "/quant/automation/daily-runs/" + urllib.parse.quote(rid, safe="") +
                        "/cancel", token, {"reason": str(reason)}, operator)
    if o.get("json"):
        emit_json(data)
    else:
        print_detail_summary(data)
    return detail_exit_code(data)


def cmd_verify(args):
    o = parse_opts(args, {"daily-run-id", "operator"}, {"json"})
    rid = require_run_id(o)
    operator = resolve_operator(o)
    token = login()
    data = api_request("POST", "/quant/automation/daily-runs/" + urllib.parse.quote(rid, safe="") +
                        "/verify", token, None, operator)
    if not isinstance(data, dict):
        data = {}
    valid = data.get("valid") is True or str(data.get("valid")).lower() == "true"
    if o.get("json"):
        emit_json(data)
    else:
        print("replayId=%s valid=%s issueCount=%s manifestHash=%s reused=%s" %
              (data.get("replayId", ""), "true" if valid else "false",
               data.get("issueCount", ""), data.get("manifestHash", ""),
               data.get("reused", "")))
    return 0 if valid else 1


def print_overview(data, pipeline_filter=None):
    if not isinstance(data, dict):
        print("none")
        return
    td = data.get("tradeDate") or data.get("trade_date") or ""
    as_of = data.get("asOf") or data.get("as_of") or ""
    if td or as_of:
        line = ("tradeDate=" + str(td)) if td else ""
        if as_of:
            line += (" " if line else "") + "asOf=" + str(as_of)
        print(line)
    pipelines = data.get("pipelines")
    if not isinstance(pipelines, list):
        pipelines = data.get("items") if isinstance(data.get("items"), list) else []
    if not pipelines:
        print("none")
        return
    any_run = False
    for p in pipelines:
        if not isinstance(p, dict):
            continue
        pid = p.get("pipelineDefinitionId") or p.get("pipeline_definition_id") or ""
        if pipeline_filter and pid != pipeline_filter:
            continue
        latest = p.get("latestRun") or p.get("latest_run")
        if not isinstance(latest, dict):
            print(str(pid) + " latestRun=none")
            continue
        any_run = True
        lr = latest.get("latestReplay") or latest.get("latest_replay")
        lr_valid = ""
        if isinstance(lr, dict) and lr.get("valid") is not None:
            lr_valid = str(lr.get("valid")).lower()
        pending = latest.get("pendingConfirmationCount")
        if pending is None:
            pending = latest.get("pendingConfirmation")
        stage = latest.get("currentStage") or latest.get("current_stage") or ""
        print("%s latestRun=%s status=%s currentStage=%s pending=%s latestReplay.valid=%s" %
              (str(pid), str(latest.get("dailyRunId") or latest.get("daily_run_id") or ""),
               str(latest.get("status") or ""), str(stage),
               "" if pending is None else pending, lr_valid))
    if not any_run:
        print("none")


def print_detail_status(data):
    if not isinstance(data, dict):
        data = {}
    dr, counts = _detail_parts(data)
    lr = data.get("latestReplay")
    lr_valid = ""
    if isinstance(lr, dict) and lr.get("valid") is not None:
        lr_valid = str(lr.get("valid")).lower()
    pending = counts.get("pendingConfirmation")
    if pending is None:
        pending = dr.get("pendingConfirmationCount")
    print("dailyRunId=%s pipelineDefinitionId=%s tradeDate=%s status=%s currentStage=%s "
          "pendingConfirmation=%s latestReplay.valid=%s" %
          (dr.get("dailyRunId") or "", dr.get("pipelineDefinitionId") or "",
           dr.get("tradeDate") or "", dr.get("status") or "",
           dr.get("currentStage") or "", "" if pending is None else pending, lr_valid))


def cmd_status(args):
    o = parse_opts(args, {"trade-date", "pipeline", "run-id"}, {"json"})
    td = o.get("trade-date")
    if td is not None and not valid_ymd(str(td).strip()):
        raise UsageError("invalid --trade-date yyyy-MM-dd")
    td = str(td).strip() if td is not None else None
    pipeline_filter = require_pipeline(o, required=False)
    run_id = o.get("run-id")
    if run_id is not None:
        run_id = str(run_id).strip()
        if not valid_object_id(run_id, 48):
            raise UsageError("invalid --run-id")
    token = login()
    if run_id:
        data = api_request("GET", "/quant/automation/daily-runs/" +
                           urllib.parse.quote(run_id, safe=""), token)
        if o.get("json"):
            emit_json(data)
        else:
            print_detail_status(data)
        return 0
    qs = []
    if td:
        qs.append(("tradeDate", td))
    if pipeline_filter:
        qs.append(("pipelineDefinitionId", pipeline_filter))
    path = "/quant/automation/overview"
    if qs:
        path += "?" + urllib.parse.urlencode(qs)
    data = api_request("GET", path, token)
    if o.get("json"):
        emit_json(data)
        return 0
    print_overview(data, pipeline_filter)
    return 0


def cmd_prereq(args):
    o = parse_opts(args, {"trade-date", "as-of", "operator"}, {"collect", "json"})
    td = require_trade_date(o)
    as_of = o.get("as-of")
    if as_of is not None:
        as_of = str(as_of).strip()
        if not valid_as_of(as_of):
            raise UsageError("invalid --as-of ISO-8601 datetime")
    steps = []
    if o.get("collect"):
        steps.append(["bash", "scripts/market-collect-daily.sh"])
    steps.append(["bash", "scripts/bigdata-ops.sh", "daily-close", "--trade-date", td])
    b3 = ["bash", "scripts/b3-ops.sh", "daily", "--trade-date", td]
    if as_of:
        b3 += ["--as-of", as_of]
    steps.append(b3)
    for cmd in steps:
        print("==> prereq: " + " ".join(cmd), flush=True)
        sys.stdout.flush()
        sys.stderr.flush()
        try:
            p = subprocess.run(cmd)
        except Exception as exc:  # noqa: BLE001
            print("prereq failed to start: " + str(exc), file=sys.stderr)
            return 1
        if p.returncode != 0:
            return p.returncode
    return 0


COMMANDS = {
    "prereq": cmd_prereq,
    "run": cmd_run,
    "tick": cmd_tick,
    "retry": cmd_retry,
    "cancel": cmd_cancel,
    "verify": cmd_verify,
    "status": cmd_status,
}


def main():
    if len(sys.argv) < 2 or sys.argv[1] not in COMMANDS:
        print("usage: daily-run-ops.sh <prereq|run|tick|retry|cancel|verify|status> ...",
              file=sys.stderr)
        return 2
    try:
        return COMMANDS[sys.argv[1]](sys.argv[2:])
    except UsageError as exc:
        print("usage error: " + str(exc), file=sys.stderr)
        return 2
    except ApiFailure as exc:
        print("A3 API error: " + str(exc), file=sys.stderr)
        return exc.code
    except SystemExit as exc:
        return int(exc.code) if isinstance(exc.code, int) else 2
    except Exception as exc:  # noqa: BLE001
        print("daily-run-ops failed: " + str(exc)[:500], file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
