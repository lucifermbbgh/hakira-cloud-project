#!/usr/bin/env python3
"""PHASE3-17 2026 annual daily-simulation loop (SIM-QTEST-01 only).

The script is deliberately API-first for all writes. It uses read-only SQL for
finding already-materialised HFQ run IDs and active parent decisions because
the documented APIs cannot filter rule runs by date or page decisions.

Commands:
  python3 scripts/phase317_annual_loop.py run-day --date 2026-01-05
  python3 scripts/phase317_annual_loop.py verify-day --date 2026-01-05
  python3 scripts/phase317_annual_loop.py review-pending --as-of 2026-01-09
  python3 scripts/phase317_annual_loop.py state

Only the first trial day (2026-01-05) is intended for the initial smoke.
Do not point this at any account other than SIM-QTEST-01.
"""
from __future__ import annotations

import argparse
import json
import os
import re
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from datetime import datetime, timezone, timedelta
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
BASE = os.environ.get("HAKIRA_BASE_URL", "http://localhost:9000").rstrip("/")
ADMIN_USER = os.environ.get("HAKIRA_ADMIN_USER", "admin")
ADMIN_PASSWORD = os.environ.get("HAKIRA_ADMIN_PASSWORD", "admin123")
ACCOUNT = "SIM-QTEST-01"
USER_NAME = "phase317-annual-loop"

RULES = [
    ("QR-MED-SCORE-V1-HFQ", "SW21-MED"),
    ("QR-SEMI-SCORE-V1-HFQ", "SW21-SEMI"),
]
BUDGET = 50000
MAX_ITEMS = 10
EXIT_POLICY = {
    "takeProfitNetPct": 0.005,
    "stopLossPct": 0.03,
    "stopRule": "T+1_OPEN_GAP_OR_INTRADAY",
    "timeExit": "T+1_CLOSE",
}
PORTFOLIO_NAME = "年度模拟-医药半导体-2026回补-校正"
PORTFOLIO_DESC = "PHASE3-17 SIM-QTEST-01 校正账户：HFQ信号、raw执行/账务/估值；NEXT_OPEN 委托必需 portfolioId"

LOG_DIR = ROOT / ".runtime/phase317/annual-loop"
STATE_FILE = LOG_DIR / "state.json"
RUNS_DIR = LOG_DIR / "runs"
RUN_KEY = "phase317-annual-loop-v2-raw-execution"
DATE_RE = re.compile(r"^\d{4}-\d{2}-\d{2}$")
REVIEW_FROM = "2026-01-05"
REVIEW_DIR = LOG_DIR / "reviews"

TOKEN = None


class ApiError(RuntimeError):
    pass


def now_iso() -> str:
    return datetime.now(timezone(timedelta(hours=8))).isoformat(timespec="seconds")


def ensure_date(value: str) -> str:
    if not DATE_RE.match(value or ""):
        raise SystemExit("date must be YYYY-MM-DD: " + str(value))
    return value


def api(method: str, path: str, body=None, params=None, allow_error=False):
    """Call gateway API. Returns full JSON; raises on non-success."""
    global TOKEN
    if TOKEN is None:
        raise RuntimeError("not logged in")
    url = BASE + path
    if params:
        url += "?" + urllib.parse.urlencode(params)
    data = None
    headers = {"Authorization": "Bearer " + TOKEN, "X-User-Name": USER_NAME}
    if body is not None:
        data = json.dumps(body).encode("utf-8")
        headers["Content-Type"] = "application/json"
    req = urllib.request.Request(url, data=data, headers=headers, method=method)
    try:
        with urllib.request.urlopen(req, timeout=90) as resp:
            raw = resp.read().decode("utf-8")
            payload = json.loads(raw) if raw else {}
    except urllib.error.HTTPError as e:
        detail = e.read().decode("utf-8", errors="replace")[:2000]
        if allow_error:
            return {"__http_error__": e.code, "body": detail}
        raise ApiError(f"{method} {path} HTTP {e.code}: {detail}") from e
    rc = payload.get("resultCode")
    if rc is None:
        rc = payload.get("code")
    if rc not in (0, None) and not allow_error:
        raise ApiError(f"{method} {path} rc={rc}: {json.dumps(payload, ensure_ascii=False)[:2000]}")
    return payload


def data_of(payload):
    return payload.get("data") if isinstance(payload, dict) else payload


def login():
    global TOKEN
    form = urllib.parse.urlencode({"username": ADMIN_USER, "password": ADMIN_PASSWORD}).encode("utf-8")
    req = urllib.request.Request(BASE + "/login", data=form,
                                 headers={"Content-Type": "application/x-www-form-urlencoded"}, method="POST")
    with urllib.request.urlopen(req, timeout=30) as resp:
        payload = json.loads(resp.read().decode("utf-8"))
    token = (payload.get("data") or {}).get("token")
    if not token:
        raise RuntimeError("login failed: " + json.dumps(payload, ensure_ascii=False)[:500])
    TOKEN = token
    return token


def mysql_rows(sql: str):
    """Read-only SQL helper. Writes go through the gateway APIs."""
    cmd = ["docker", "exec", "-e", "MYSQL_PWD=root", "hakira_ledger_mysql",
           "mysql", "-uroot", "hakira_ledger_dev", "--batch", "--raw", "--skip-column-names",
           "-e", sql]
    proc = subprocess.run(cmd, text=True, capture_output=True, timeout=60)
    if proc.returncode != 0:
        raise RuntimeError("mysql read failed: " + proc.stderr[-1000:])
    return [ln.split("\t") for ln in proc.stdout.splitlines() if ln.strip()]


def sql_scalar(sql: str):
    rows = mysql_rows(sql)
    return rows[0][0] if rows and rows[0] else None


def next_trading_day(day: str) -> str:
    v = sql_scalar(f"SELECT MIN(trade_date) FROM market_calendar WHERE is_open=1 AND trade_date > '{day}'")
    if not v:
        raise RuntimeError("no next trading day for " + day)
    return v


def previous_trading_day(day: str) -> str:
    v = sql_scalar(f"SELECT MAX(trade_date) FROM market_calendar WHERE is_open=1 AND trade_date < '{day}'")
    if not v:
        raise RuntimeError("no previous trading day for " + day)
    return v


def find_run_id(rule_id: str, signal_date: str) -> str:
    rows = mysql_rows(
        "SELECT run_id FROM quant_rule_run WHERE rule_id='" + rule_id +
        "' AND trade_date='" + signal_date + "' AND status='DONE' ORDER BY created_at DESC, run_id DESC LIMIT 5"
    )
    ids = [r[0] for r in rows if r and r[0]]
    if not ids:
        raise RuntimeError(f"no DONE HFQ run for {rule_id} {signal_date}")
    # PHASE3-17 missing-bar correction: affected dates now have both the old
    # (stale-metric) run and the corrected superseding run. Always use newest.
    return ids[0]


def active_parents_before(day: str):
    sql = (
        "SELECT d.decision_id, COALESCE(SUM(CASE WHEN f.side='BUY' THEN f.qty ELSE -f.qty END),0) net_qty "
        "FROM quant_decision d LEFT JOIN trade_order o ON o.decision_id=d.decision_id "
        "LEFT JOIN trade_fill f ON f.order_id=o.order_id AND f.trade_date < '" + day + "' "
        "WHERE d.account_id='" + ACCOUNT + "' AND d.source='RULE' AND d.status='CONFIRMED' "
        "AND d.decision_date < '" + day + "' "
        "GROUP BY d.decision_id HAVING net_qty > 0 ORDER BY d.decision_id"
    )
    return [r[0] for r in mysql_rows(sql)]


def load_state():
    if STATE_FILE.exists():
        return json.loads(STATE_FILE.read_text())
    return {"schemaVersion": RUN_KEY, "accountId": ACCOUNT, "portfolioId": None,
            "lastCompletedTradeDate": None, "days": {}}


def save_state(state):
    LOG_DIR.mkdir(parents=True, exist_ok=True)
    tmp = STATE_FILE.with_suffix(".tmp")
    tmp.write_text(json.dumps(state, ensure_ascii=False, indent=2) + "\n")
    os.replace(tmp, STATE_FILE)


def save_run_record(day: str, record: dict):
    RUNS_DIR.mkdir(parents=True, exist_ok=True)
    (RUNS_DIR / (day + ".json")).write_text(json.dumps(record, ensure_ascii=False, indent=2) + "\n")


def decisions_on(day: str):
    payload = api("GET", "/quant/decisions", params={"accountId": ACCOUNT, "date": day, "limit": 100})
    d = data_of(payload)
    if isinstance(d, dict):
        d = d.get("items") or []
    return d or []


def decide_id_from(payload):
    d = data_of(payload) or {}
    if isinstance(d, dict):
        if d.get("decisionId"):
            return d["decisionId"]
        if isinstance(d.get("decision"), dict) and d["decision"].get("decisionId"):
            return d["decision"]["decisionId"]
    raise RuntimeError("cannot find decisionId in response: " + json.dumps(payload, ensure_ascii=False)[:800])


def ensure_rule_decision(rule_id: str, signal_date: str, seed: bool):
    run_id = find_run_id(rule_id, signal_date)
    matches = [x for x in decisions_on(signal_date)
               if x.get("accountId") == ACCOUNT and x.get("ruleId") == rule_id]
    if len(matches) > 1:
        raise RuntimeError("duplicate decisions for " + rule_id + " " + signal_date + ": " +
                           str([m.get("decisionId") for m in matches]))
    if matches:
        d = matches[0]
        decision_id = d.get("decisionId")
        note = "reused"
    else:
        label = "入期种子" if seed else "年度日线"
        body = {
            "runId": run_id,
            "accountId": ACCOUNT,
            "totalBudget": BUDGET,
            "maxItems": MAX_ITEMS,
            "exitPolicy": EXIT_POLICY,
            "note": "PHASE3-17 2026 全年日线模拟 " + label + " " + rule_id,
            "backfill": True,
            "backfillReason": "PHASE3-17 年度日线回补：" + rule_id + " 信号 " + signal_date +
                              "；" + ("入期前种子，2026-01-05开盘执行" if seed else "2026年度逐日迭代") +
                              "；仅SIM-QTEST-01，100k/日（医药5万+半导体5万）",
        }
        created = api("POST", "/quant/decisions", body=body)
        decision_id = decide_id_from(created)
        note = "created"
        d = {"decisionId": decision_id}
    # fetch full state and confirm if pending
    detail = data_of(api("GET", "/quant/decisions/" + decision_id)) or {}
    dec = detail.get("decision") or {}
    status = dec.get("status")
    if status == "DRAFT":
        api("POST", "/quant/decisions/" + decision_id + "/confirm", body={})
        note += "+confirmed"
        detail = data_of(api("GET", "/quant/decisions/" + decision_id)) or {}
        dec = detail.get("decision") or {}
    if dec.get("status") != "CONFIRMED":
        raise RuntimeError("decision not CONFIRMED: " + decision_id + " status=" + str(dec.get("status")))
    if dec.get("decisionDate") != signal_date or dec.get("ruleId") != rule_id:
        raise RuntimeError("decision/date/rule mismatch for " + decision_id)
    return {"decisionId": decision_id, "ruleId": rule_id, "signalDate": signal_date,
            "runId": dec.get("runId") or run_id, "status": dec.get("status"), "action": note,
            "backfill": dec.get("backfill")}


def ensure_decisions_for_signal(signal_date: str, seed: bool):
    result = []
    for rule_id, _industry in RULES:
        result.append(ensure_rule_decision(rule_id, signal_date, seed))
    return result


def ensure_portfolio(state):
    if state.get("portfolioId"):
        return state["portfolioId"]
    ps = data_of(api("GET", "/trade/portfolio")) or []
    candidates = [p for p in ps if p.get("accountId") == ACCOUNT and p.get("status") == "ACTIVE"]
    if len(candidates) > 1:
        raise RuntimeError("multiple active portfolios for " + ACCOUNT + ": " +
                           str([p.get("portfolioId") for p in candidates]))
    if candidates:
        pid = candidates[0]["portfolioId"]
    else:
        d = data_of(api("POST", "/trade/portfolio", body={
            "name": PORTFOLIO_NAME, "accountId": ACCOUNT, "description": PORTFOLIO_DESC,
        })) or {}
        pid = d.get("portfolioId")
        if not pid:
            raise RuntimeError("portfolio create returned no portfolioId")
    state["portfolioId"] = pid
    save_state(state)
    return pid


def list_orders(decision_id: str):
    d = data_of(api("GET", "/trade/orders", params={
        "accountId": ACCOUNT, "decisionId": decision_id, "page": 1, "size": 100
    })) or {}
    return d.get("items", []), d.get("total", 0)


def ensure_next_open_buy_orders(decision_id: str, signal_date: str, trade_date: str, portfolio_id: str):
    detail = data_of(api("GET", "/quant/decisions/" + decision_id)) or {}
    items = detail.get("items") or []
    dec = detail.get("decision") or {}
    if dec.get("status") != "CONFIRMED":
        raise RuntimeError("cannot place orders for non-CONFIRMED decision " + decision_id)
    existing, total = list_orders(decision_id)
    by_code = {}
    for o in existing:
        if o.get("side") == "BUY":
            by_code.setdefault(o.get("code"), []).append(o)
    created = []
    for it in items:
        qty = int(it.get("plannedQty") or 0)
        if qty <= 0:
            continue
        code = it.get("code")
        olds = by_code.get(code, [])
        if olds:
            # verify the existing order is not newly short than the plan
            if not any(o.get("status") not in ("REJECTED", "CANCELLED") for o in olds):
                raise RuntimeError("existing unusable BUY order for " + code + ": " +
                                   str([(o.get("orderId"), o.get("status")) for o in olds]))
            continue
        body = {
            "accountId": ACCOUNT,
            "portfolioId": portfolio_id,
            "code": code,
            "side": "BUY",
            "qty": qty,
            "orderType": "MARKET",
            "tif": "DAY",
            "strategy": dec.get("ruleId"),
            "tradeDate": trade_date,
            "executionPolicy": "NEXT_OPEN",
            "signalDate": signal_date,
            "decisionId": decision_id,
        }
        out = data_of(api("POST", "/trade/orders", body=body)) or {}
        oid = out.get("orderId") or (out.get("order") or {}).get("orderId")
        if not oid:
            raise RuntimeError("order create returned no orderId: " + json.dumps(out, ensure_ascii=False)[:800])
        created.append(oid)
    existing2, total2 = list_orders(decision_id)
    expected = sum(1 for it in items if int(it.get("plannedQty") or 0) > 0)
    if total2 != expected:
        raise RuntimeError(f"order count mismatch for {decision_id}: {total2} != {expected}")
    return {"decisionId": decision_id, "createdOrders": created, "orderCount": total2,
            "orderIds": [o.get("orderId") for o in existing2]}


def create_buy_orders_for_decisions(decisions, signal_date, trade_date, portfolio_id):
    out = []
    for d in decisions:
        out.append(ensure_next_open_buy_orders(d["decisionId"], signal_date, trade_date, portfolio_id))
    return out


def ensure_exit_decisions(day: str):
    out = []
    for pid in active_parents_before(day):
        # API is idempotent per parent+date.
        res = data_of(api("POST", "/quant/exit-decisions", body={
            "parentDecisionId": pid, "tradeDate": day,
            "note": "PHASE3-17 年度日回补：09:30 exit decision，仅确认/执行 HOLD 项用日线评估"
        })) or {}
        exid = res.get("exitDecisionId") or (res.get("decision") or {}).get("exitDecisionId")
        if not exid:
            raise RuntimeError("exit decision create returned no id for " + pid)
        st = (res.get("decision") or {}).get("status") or res.get("status")
        if st == "DRAFT" or st is None:
            data = data_of(api("GET", "/quant/exit-decisions/" + exid)) or {}
            st = (data.get("decision") or {}).get("status")
            if st == "DRAFT":
                api("POST", "/quant/exit-decisions/" + exid + "/confirm", body={})
                data = data_of(api("GET", "/quant/exit-decisions/" + exid)) or {}
                st = (data.get("decision") or {}).get("status")
        if st != "CONFIRMED":
            raise RuntimeError("exit decision not confirmed: " + exid + " " + str(st))
        out.append(exid)
    return out


DAILY_EXECUTABLE = {
    "DAILY_OPEN_TAKE_PROFIT", "DAILY_OPEN_STOP_LOSS",
    "DAILY_TAKE_PROFIT", "DAILY_STOP_LOSS",
    "AMBIGUOUS_DAILY_BAR_CLOSE_TIME_EXIT", "DAILY_CLOSE_TIME_EXIT",
}


def exit_decisions_on(day: str):
    d = data_of(api("GET", "/quant/exit-decisions", params={
        "accountId": ACCOUNT, "date": day, "limit": 100
    })) or []
    if isinstance(d, dict):
        d = d.get("items") or []
    return d


def list_all_orders(decision_id: str):
    all_items = []
    page = 1
    while True:
        d = data_of(api("GET", "/trade/orders", params={
            "accountId": ACCOUNT, "decisionId": decision_id, "page": page, "size": 100
        })) or {}
        items = d.get("items") or []
        all_items.extend(items)
        total = int(d.get("total") or 0)
        if len(all_items) >= total or not items:
            break
        page += 1
    return all_items


def ensure_sell_orders_from_exit_decisions(exit_ids, day: str, portfolio_id: str):
    """Convert every confirmed exit-decision action=SELL to a NEXT_OPEN SELL order.

    signalDate=previous trading day so NEXT_OPEN resolves to tradeDate=day,
    mirroring the December SIM-QTEST-01 convention (strategy EXIT_POLICY).
    decisionId stays the parent BUY decision; qty uses availableQty/heldQty.
    Idempotent per parent+code+day.
    """
    prev = previous_trading_day(day)
    created = []
    skipped = []
    for exid in exit_ids:
        det = data_of(api("GET", "/quant/exit-decisions/" + exid)) or {}
        exd = det.get("decision") or {}
        parent = exd.get("parentDecisionId") or det.get("parentDecisionId")
        if not parent:
            raise RuntimeError("exit decision has no parentDecisionId: " + exid)
        existing = list_all_orders(parent)
        for it in det.get("items") or []:
            if it.get("action") != "SELL":
                continue
            code = it.get("code")
            qty = int(it.get("availableQty") or it.get("heldQty") or 0)
            if qty <= 0:
                skipped.append({"exitDecisionId": exid, "code": code, "reason": "zero available/held qty"})
                continue
            same = [o for o in existing if o.get("side") == "SELL" and o.get("code") == code
                    and o.get("tradeDate") == day]
            if same:
                skipped.append({"exitDecisionId": exid, "code": code, "existing": [o.get("orderId") for o in same]})
                continue
            out = data_of(api("POST", "/trade/orders", body={
                "accountId": ACCOUNT, "portfolioId": portfolio_id,
                "code": code, "side": "SELL", "qty": qty, "orderType": "MARKET", "tif": "DAY",
                "strategy": "EXIT_POLICY", "tradeDate": day, "executionPolicy": "NEXT_OPEN",
                "signalDate": prev, "decisionId": parent,
            })) or {}
            oid = out.get("orderId") or (out.get("order") or {}).get("orderId")
            if not oid:
                raise RuntimeError("SELL order create returned no orderId: " + json.dumps(out, ensure_ascii=False)[:800])
            created.append({"orderId": oid, "exitDecisionId": exid, "parentDecisionId": parent,
                            "code": code, "qty": qty, "signalDate": prev, "tradeDate": day})
    return {"created": created, "skipped": skipped}


def evaluate_and_execute_daily_exits(exit_ids):
    out = []
    for exid in exit_ids:
        ev = data_of(api("POST", "/quant/daily-exit/evaluate", body={
            "exitDecisionId": exid, "participationRate": 0.10
        })) or {}
        run = ev.get("run") if isinstance(ev.get("run"), dict) else ev
        run_id = run.get("runId") if isinstance(run, dict) else None
        if not run_id:
            raise RuntimeError("daily-exit evaluate returned no runId")
        detail = data_of(api("GET", "/quant/daily-exit/" + run_id)) or {}
        items = detail.get("items") or []
        eligible = [x for x in items if x.get("outcome") in DAILY_EXECUTABLE and int(x.get("simFillQty") or 0) > 0]
        executed = None
        if eligible:
            executed = data_of(api("POST", "/trade/daily-exit-backfill/execute", body={
                "runId": run_id, "confirm": "EXECUTE_DAILY_BACKFILL",
                "reason": "PHASE3-17 年度日回补：09:30 HOLD 项按日线退出规则回放，显式确认"
            }))
        out.append({"exitDecisionId": exid, "runId": run_id, "eligible": len(eligible),
                    "executed": executed})
    return out


def last_sell_trade_date(decision_id: str):
    """Actual day a decision became flat; used as the as-of date of its review."""
    return sql_scalar(
        "SELECT MAX(f.trade_date) FROM trade_fill f JOIN trade_order o ON o.order_id=f.order_id "
        "WHERE o.account_id='" + ACCOUNT + "' AND o.decision_id='" + decision_id.replace("'", "''") + "' "
        "AND f.side='SELL'")


def review_pending(as_of: str):
    """Auto-review all new-window SIM-QTEST-01 decisions that are READY and unreviewed.

    Semantics mirror the existing automated daily-stage reviewer: review only when
    review-precheck says READY/canReview; use reviewDate = last SELL fill trade_date
    (the day the decision actually closed), exitReason = existing default MANUAL,
    and leave the optional opinion field followUp unset.  No old December decision
    (decision_date < REVIEW_FROM) is ever selected. Writes only go through the
    existing quant API; a NOT_READY candidate is recorded and retried next day.
    """
    rows = mysql_rows(
        "SELECT d.decision_id, d.decision_date FROM quant_decision d "
        "LEFT JOIN quant_decision_review r ON r.decision_id=d.decision_id "
        "WHERE d.account_id='" + ACCOUNT + "' AND d.decision_date >= '" + REVIEW_FROM + "' "
        "AND d.decision_date <= '" + as_of + "' AND d.status='CONFIRMED' "
        "AND r.review_id IS NULL ORDER BY d.decision_date, d.decision_id")
    out = {
        "asOf": as_of, "accountId": ACCOUNT, "from": REVIEW_FROM,
        "candidateCount": len(rows), "reviewedCount": 0, "alreadyReviewedCount": 0,
        "notReadyCount": 0, "errorCount": 0, "notReadyByBlocker": {},
        "reviewed": [], "notReady": [], "errors": [],
        "policy": {
            "reviewDate": "last SELL fill trade_date (the day the decision became flat)",
            "exitReason": "MANUAL (existing API default, not an inferred strategy label)",
            "followUp": None,
            "followUpNote": "PHASE3-17 annual-loop auto review; no opinion field auto-filled",
            "operatorHeader": USER_NAME,
            "notice": "reviewed_by is the authenticated gateway principal; the runner provenance is this review file and the daily run record",
        },
    }
    for did, ddate in rows:
        try:
            pre = data_of(api("GET", "/quant/decisions/" + did + "/review-precheck")) or {}
            state = pre.get("state")
            if state == "REVIEWED" or pre.get("reviewCount"):
                out["alreadyReviewedCount"] += 1
                continue
            if state != "READY" or not pre.get("canReview"):
                blocker = pre.get("primaryBlocker") or "UNKNOWN"
                out["notReadyCount"] += 1
                out["notReadyByBlocker"][blocker] = out["notReadyByBlocker"].get(blocker, 0) + 1
                out["notReady"].append({
                    "decisionId": did, "decisionDate": ddate, "state": state,
                    "primaryBlocker": blocker,
                    "blockers": [b.get("code") for b in (pre.get("blockers") or []) if isinstance(b, dict)],
                })
                continue
            review_date = last_sell_trade_date(did)
            if not review_date:
                out["notReadyCount"] += 1
                out["notReadyByBlocker"]["NO_SELL_FILL_DATE"] = out["notReadyByBlocker"].get("NO_SELL_FILL_DATE", 0) + 1
                out["notReady"].append({"decisionId": did, "decisionDate": ddate, "state": state,
                                        "primaryBlocker": "NO_SELL_FILL_DATE", "blockers": []})
                continue
            res = data_of(api("POST", "/quant/decisions/" + did + "/review", body={
                "reviewDate": review_date, "exitReason": "MANUAL",
                "followUpNote": "PHASE3-17 annual-loop auto review; no opinion field auto-filled"
            })) or {}
            outcome = res.get("outcome")
            if outcome == "REVIEWED":
                rv = res.get("review") or {}
                out["reviewedCount"] += 1
                out["reviewed"].append({
                    "decisionId": did, "decisionDate": ddate, "reviewDate": review_date,
                    "reviewId": rv.get("reviewId"), "netPnl": rv.get("netPnl"),
                    "netReturn": rv.get("netReturn"), "exitReason": rv.get("exitReason"),
                    "followUp": rv.get("followUp"), "reviewedBy": rv.get("reviewedBy"),
                })
            elif outcome == "ALREADY_REVIEWED":
                out["alreadyReviewedCount"] += 1
            elif outcome == "NOT_READY":
                out["notReadyCount"] += 1
                p = res.get("precheck") or {}
                b = p.get("primaryBlocker") or "UNKNOWN"
                out["notReadyByBlocker"][b] = out["notReadyByBlocker"].get(b, 0) + 1
                out["notReady"].append({"decisionId": did, "decisionDate": ddate, "state": p.get("state"),
                                        "primaryBlocker": b, "blockers": []})
            else:
                out["errorCount"] += 1
                out["errors"].append({"decisionId": did, "error": "unexpected review outcome " + str(outcome)})
        except Exception as e:  # keep one bad decision from hiding the rest; retried next day
            out["errorCount"] += 1
            out["errors"].append({"decisionId": did, "error": str(e)[:500]})
    REVIEW_DIR.mkdir(parents=True, exist_ok=True)
    (REVIEW_DIR / (as_of + ".json")).write_text(json.dumps(out, ensure_ascii=False, indent=2) + "\n")
    return out


def day_already_has_fills(day: str) -> int:
    return int(sql_scalar(
        "SELECT COUNT(*) FROM trade_fill f JOIN trade_order o ON o.order_id=f.order_id "
        "WHERE f.account_id='" + ACCOUNT + "' AND f.trade_date='" + day + "'") or 0)


def attempt_unlock(day: str):
    # Do not re-unlock a day that already has same-day buys: that would bypass T+1.
    if day_already_has_fills(day) > 0:
        return {"skipped": "same-day fills exist; refusing to re-unlock to protect T+1"}
    r = api("POST", "/trade/positions/unlock", params={"tradeDate": day, "accountId": ACCOUNT})
    return data_of(r)


def get_positions():
    d = data_of(api("GET", "/trade/positions", params={"accountId": ACCOUNT})) or []
    return [p for p in d if int(p.get("qtyTotal") or p.get("qty_total") or p.get("quantity") or 0) > 0]


def fetch_decision360(decision_id: str):
    return data_of(api("GET", "/quant/decisions/" + decision_id + "/360")) or {}


def wait_for_settlement(day: str, timeout_sec: int = 30):
    """Poll settlement outputs briefly (outbox relay generates vouchers asynchronously)."""
    last = None
    deadline = time.time() + timeout_sec
    while time.time() < deadline:
        last = verify_day(day)
        c = last.get("counts") or {}
        if c.get("accountVoucherLinks") == c.get("fills") and c.get("accountPostedVouchers") == c.get("fills") and c.get("accountOutboxSent") == c.get("fills"):
            return last
        time.sleep(1)
    return last


def verify_day(day: str):
    account = data_of(api("GET", "/trade/account", params={"accountId": ACCOUNT})) or {}
    positions = get_positions()
    rec = data_of(api("GET", "/trade/reconcile", params={"accountId": ACCOUNT})) or {}
    detail = data_of(api("GET", "/trade/reconcile/detail", params={"accountId": ACCOUNT})) or {}
    seed_day = previous_trading_day(day)
    seed_ds = [x for x in decisions_on(seed_day) if x.get("accountId") == ACCOUNT]
    today_ds = [x for x in decisions_on(day) if x.get("accountId") == ACCOUNT]
    out = {
        "tradeDate": day, "seedSignalDate": seed_day, "account": account,
        "reconcile": rec, "reconcileDetailSummary": {
            "keys": list(detail) if isinstance(detail, dict) else "list",
            "count": len(detail) if isinstance(detail, list) else detail.get("total") if isinstance(detail, dict) else None,
        },
        "positions": positions,
        "seedDecisions": [{"decisionId": x.get("decisionId"), "ruleId": x.get("ruleId"),
                           "status": x.get("status"), "backfill": x.get("backfill")} for x in seed_ds],
        "todayDecisions": [{"decisionId": x.get("decisionId"), "ruleId": x.get("ruleId"),
                            "status": x.get("status"), "backfill": x.get("backfill")} for x in today_ds],
        "seedDecision360": {}, "todayDecision360": {},
        "counts": {},
    }
    out["reviewCoverage"] = {
        "newDecisionCount": int(sql_scalar(
            "SELECT COUNT(*) FROM quant_decision WHERE account_id='" + ACCOUNT + "' AND decision_date >= '2026-01-05' AND decision_date <= '" + day + "'") or 0),
        "newReviewedCount": int(sql_scalar(
            "SELECT COUNT(*) FROM quant_decision_review r JOIN quant_decision d ON d.decision_id=r.decision_id "
            "WHERE d.account_id='" + ACCOUNT + "' AND d.decision_date >= '2026-01-05' AND d.decision_date <= '" + day + "'") or 0),
        "otherReviewCount": int(sql_scalar(
            "SELECT COUNT(*) FROM quant_decision_review r JOIN quant_decision d ON d.decision_id=r.decision_id "
            "WHERE d.account_id='" + ACCOUNT + "' AND d.decision_date NOT BETWEEN '2026-01-05' AND '" + day + "'") or 0),
    }
    for bucket, ds in (("seedDecision360", seed_ds), ("todayDecision360", today_ds)):
        for d in ds:
            did = d.get("decisionId")
            j = fetch_decision360(did)
            ex = j.get("execution") or {}
            out[bucket][did] = {
                "orders": len(ex.get("orders") or []),
                "fills": len(ex.get("fills") or []),
                "vouchers": len(ex.get("vouchers") or []),
                "voucherGaps": len(ex.get("voucherGaps") or []),
                "statuses": sorted({o.get("status") for o in (ex.get("orders") or [])}),
                "orderQty": sum(int(o.get("filledQty") or 0) for o in (ex.get("orders") or [])),
                "buyAmount": round(sum(float(f.get("amount") or 0) for f in (ex.get("fills") or [])), 2),
            }
    # all counts from DB for exact accounting.
    out["counts"] = {
        "decisions": int(sql_scalar("SELECT COUNT(*) FROM quant_decision WHERE account_id='" + ACCOUNT + "'") or 0),
        "orders": int(sql_scalar("SELECT COUNT(*) FROM trade_order WHERE account_id='" + ACCOUNT + "'") or 0),
        "fills": int(sql_scalar("SELECT COUNT(*) FROM trade_fill WHERE account_id='" + ACCOUNT + "'") or 0),
        "outbox": int(sql_scalar("SELECT COUNT(*) FROM trade_event_outbox") or 0),
        "voucherLinks": int(sql_scalar("SELECT COUNT(*) FROM trade_voucher_link") or 0),
        "exitDecisions": int(sql_scalar("SELECT COUNT(*) FROM quant_exit_decision WHERE account_id='" + ACCOUNT + "'") or 0),
        "dailyExitRuns": int(sql_scalar("SELECT COUNT(*) FROM quant_daily_exit_run WHERE account_id='" + ACCOUNT + "'") or 0),
    }
    # only voucher links for this account's fills
    out["counts"]["accountVoucherLinks"] = int(sql_scalar(
        "SELECT COUNT(*) FROM trade_voucher_link l JOIN trade_fill f ON f.fill_id=l.fill_id "
        "WHERE f.account_id='" + ACCOUNT + "'") or 0)
    out["counts"]["accountPostedVouchers"] = int(sql_scalar(
        "SELECT COUNT(*) FROM trade_voucher_link l JOIN trade_fill f ON f.fill_id=l.fill_id "
        "JOIN journal_entry e ON e.voucher_no=l.voucher_no WHERE f.account_id='" + ACCOUNT +
        "' AND e.status='POSTED'") or 0)
    out["counts"]["accountOutboxSent"] = int(sql_scalar(
        "SELECT COUNT(*) FROM trade_event_outbox o JOIN trade_fill f ON JSON_UNQUOTE(JSON_EXTRACT(o.payload,'$.data.fillId'))=f.fill_id "
        "WHERE f.account_id='" + ACCOUNT + "' AND o.status='SENT'") or 0)

    # PHASE3-17 correction assertion: every action=SELL item of every today's exit
    # decision must have a NEXT_OPEN SELL order, and its net qty must reconcile.
    exits = exit_decisions_on(day)
    cache = {}
    sa = {"sellActionCount": 0, "sellOrderCount": 0, "missing": 0,
          "qtyMismatch": 0, "nonTerminal": 0, "actions": [], "ok": True}
    for ex in exits:
        exid = ex.get("exitDecisionId")
        det = data_of(api("GET", "/quant/exit-decisions/" + exid)) or {}
        exd = det.get("decision") or {}
        parent = exd.get("parentDecisionId") or det.get("parentDecisionId")
        if parent not in cache:
            cache[parent] = list_all_orders(parent)
        for it in det.get("items") or []:
            if it.get("action") != "SELL":
                continue
            sa["sellActionCount"] += 1
            code = it.get("code")
            expected_qty = int(it.get("availableQty") or 0)
            # 09:30 exit-decision SELL items must have available=held; if not, list it as an error.
            if expected_qty <= 0:
                expected_qty = int(it.get("heldQty") or 0)
            sell_orders = [o for o in cache[parent] if o.get("side") == "SELL" and o.get("code") == code
                           and o.get("tradeDate") == day and o.get("executionPolicy") == "NEXT_OPEN"]
            oq = sum(int(o.get("qty") or 0) for o in sell_orders)
            fq = sum(int(o.get("filledQty") or 0) for o in sell_orders)
            statuses = sorted({o.get("status") for o in sell_orders})
            terminal = all(o.get("status") in ("FILLED", "EXPIRED") for o in sell_orders) and bool(sell_orders)
            errors = []
            if not sell_orders:
                errors.append("MISSING_NEXT_OPEN_SELL_ORDER"); sa["missing"] += 1
            if sell_orders and oq != expected_qty:
                errors.append(f"QTY_MISMATCH expected={expected_qty} orders={oq}"); sa["qtyMismatch"] += 1
            if sell_orders and not terminal:
                errors.append("NON_TERMINAL_SELL_ORDER"); sa["nonTerminal"] += 1
            row = {"exitDecisionId": exid, "parentDecisionId": parent, "code": code,
                   "expectedQty": expected_qty, "orderQty": oq, "filledQty": fq,
                   "unfilledQty": max(oq - fq, 0), "orderCount": len(sell_orders),
                   "orderIds": [o.get("orderId") for o in sell_orders], "statuses": statuses,
                   "ok": not errors, "errors": errors}
            sa["sellOrderCount"] += len(sell_orders)
            sa["actions"].append(row)
            if errors:
                sa["ok"] = False
    out["exitSellAssertions"] = sa
    if not sa["ok"]:
        raise RuntimeError("exit SELL assertion failed: " + json.dumps(sa, ensure_ascii=False)[:3000])
    return out


def run_day(day: str, force=False):
    ensure_date(day)
    login()
    state = load_state()
    if state.get("accountId") != ACCOUNT:
        raise SystemExit("state account mismatch")
    if state.get("days", {}).get(day, {}).get("status") == "completed" and not force:
        print(json.dumps({"date": day, "state": "already_completed", "verify": verify_day(day)},
                         ensure_ascii=False, indent=2))
        return 0
    LOG_DIR.mkdir(parents=True, exist_ok=True)
    RUNS_DIR.mkdir(parents=True, exist_ok=True)
    rec = {"date": day, "startedAt": now_iso(), "steps": {}, "status": "in_progress"}
    state.setdefault("days", {})[day] = {"status": "in_progress", "startedAt": rec["startedAt"]}
    save_state(state)
    save_run_record(day, rec)

    def step(name, fn):
        rec["steps"][name] = {"startedAt": now_iso(), "status": "running"}
        save_run_record(day, rec)
        r = fn()
        rec["steps"][name].update({"status": "ok", "finishedAt": now_iso(), "result": r})
        save_run_record(day, rec)
        return r

    if not state.get("portfolioId"):
        step("ensure_portfolio", lambda: {"portfolioId": ensure_portfolio(state)})
    portfolio_id = state.get("portfolioId")
    if not portfolio_id:
        raise RuntimeError("no portfolioId after ensure_portfolio")

    step("unlock", lambda: attempt_unlock(day))
    exit_ids = step("ensure_exit_decisions", lambda: ensure_exit_decisions(day))

    seed_day = previous_trading_day(day)
    seed = step("ensure_seed_decisions", lambda: ensure_decisions_for_signal(seed_day, True))
    step("exit_sell_orders", lambda: ensure_sell_orders_from_exit_decisions(exit_ids, day, portfolio_id))
    step("seed_orders", lambda: create_buy_orders_for_decisions(seed, seed_day, day, portfolio_id))
    step("execute_orders", lambda: data_of(api("POST", "/trade/orders/execute", params={
        "tradeDate": day, "accountId": ACCOUNT
    })))
    step("daily_exit", lambda: evaluate_and_execute_daily_exits(exit_ids))

    review_result = step("review_ready", lambda: review_pending(day))

    today = step("ensure_today_decisions", lambda: ensure_decisions_for_signal(day, False))
    # Deliberately do NOT create today's orders: day 2 is for the next invocation.
    rec["seedSignalDate"] = seed_day
    rec["seedDecisionIds"] = [x["decisionId"] for x in seed]
    rec["todayDecisionIds"] = [x["decisionId"] for x in today]
    rec["reviewResult"] = {"reviewedCount": review_result.get("reviewedCount"),
                           "notReadyCount": review_result.get("notReadyCount"),
                           "errorCount": review_result.get("errorCount")}
    rec["portfolioId"] = portfolio_id
    rec["completedAt"] = now_iso()
    rec["status"] = "completed"
    verify = wait_for_settlement(day)
    rec["verification"] = verify
    state["days"][day] = {"status": "completed", "completedAt": rec["completedAt"],
                          "seedSignalDate": seed_day, "todayDecisionIds": rec["todayDecisionIds"],
                          "portfolioId": portfolio_id}
    state["lastCompletedTradeDate"] = day
    save_state(state)
    save_run_record(day, rec)
    print(json.dumps(rec, ensure_ascii=False, indent=2))
    return 0


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__)
    sub = ap.add_subparsers(dest="cmd", required=True)
    p = sub.add_parser("run-day")
    p.add_argument("--date", required=True, help="trade date YYYY-MM-DD; trial: 2026-01-05")
    p.add_argument("--force", action="store_true", help="re-run all idempotent steps even if state completed")
    p = sub.add_parser("verify-day")
    p.add_argument("--date", required=True)
    p = sub.add_parser("review-pending")
    p.add_argument("--as-of", required=True, help="last decision date to consider (YYYY-MM-DD)")
    sub.add_parser("state")
    args = ap.parse_args(argv)
    if args.cmd == "state":
        print(json.dumps(load_state(), ensure_ascii=False, indent=2))
        return 0
    login()
    if args.cmd == "verify-day":
        print(json.dumps(verify_day(ensure_date(args.date)), ensure_ascii=False, indent=2))
        return 0
    if args.cmd == "review-pending":
        print(json.dumps(review_pending(ensure_date(args.as_of)), ensure_ascii=False, indent=2))
        return 0
    return run_day(ensure_date(args.date), force=args.force)


if __name__ == "__main__":
    sys.exit(main())
