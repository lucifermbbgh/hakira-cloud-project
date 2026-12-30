#!/usr/bin/env python3
"""PHASE3-18 2026 IT服务 second-round annual daily-simulation loop (SIM-QTEST-03 only).

One industry: SW21-IT-SERV (eligible 108). Signals are the saved daily-HFQ
Top10 RuleRun QR-IT-SERV-SCORE-V1-HFQ. Sizing is MANUAL: each selected name
gets 100 shares, at most 10 names and 1000 shares per day, selected by rule
rank while affordable from this account's cash only. No funding transfers.

Commands:
  python3 scripts/phase318_annual_loop.py run-day --date 2026-01-05
  python3 scripts/phase318_annual_loop.py verify-day --date 2026-01-05
  python3 scripts/phase318_annual_loop.py review-pending --as-of 2026-01-09
  python3 scripts/phase318_annual_loop.py state

Only the first trial day (2026-01-05) is intended for the initial smoke.
Do not point this at any account other than SIM-QTEST-03.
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
from decimal import Decimal, ROUND_HALF_UP
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
BASE = os.environ.get("HAKIRA_BASE_URL", "http://localhost:9000").rstrip("/")
ADMIN_USER = os.environ.get("HAKIRA_ADMIN_USER", "admin")
ADMIN_PASSWORD = os.environ.get("HAKIRA_ADMIN_PASSWORD", "admin123")
ACCOUNT = "SIM-QTEST-03"
USER_NAME = "phase318-annual-loop"

RULE_ID = "QR-IT-SERV-SCORE-V1-HFQ"
INDUSTRY_CODE = "SW21-IT-SERV"
UNIT_QTY = 100
MAX_TOTAL_SHARES = 1000
BUDGET = 100000
MAX_ITEMS = 10
EXIT_POLICY = {
    "takeProfitNetPct": 0.005,
    "stopLossPct": 0.03,
    "stopRule": "T+1_OPEN_GAP_OR_INTRADAY",
    "timeExit": "T+1_CLOSE",
}
PORTFOLIO_NAME = "年度模拟-IT服务-第二轮-2026"
PORTFOLIO_DESC = "PHASE3-18 SIM-QTEST-03 IT服务108只：日线HFQ信号Top10→MANUAL 每只100股、最多10只/1000股；raw执行/账务/估值；NEXT_OPEN 委托必需 portfolioId"

LOG_DIR = ROOT / ".runtime/phase318/annual-loop"
STATE_FILE = LOG_DIR / "state.json"
RUNS_DIR = LOG_DIR / "runs"
RUN_KEY = "phase318-annual-loop-v1"
DATE_RE = re.compile(r"^\d{4}-\d{2}-\d{2}$")
REVIEW_FROM = "2025-12-31"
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
    # PHASE3-18 missing-bar correction: affected dates now have both the old
    # (stale-metric) run and the corrected superseding run. Always use newest.
    return ids[0]


def active_parents_before(day: str):
    sql = (
        "SELECT d.decision_id, COALESCE(SUM(CASE WHEN f.side='BUY' THEN f.qty ELSE -f.qty END),0) net_qty "
        "FROM quant_decision d LEFT JOIN trade_order o ON o.decision_id=d.decision_id "
        "LEFT JOIN trade_fill f ON f.order_id=o.order_id AND f.trade_date < '" + day + "' "
        "WHERE d.account_id='" + ACCOUNT + "' AND d.status='CONFIRMED' "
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


def est_buy_fee(amount: Decimal, rate: str, minimum: str, transfer_rate: str) -> Decimal:
    amt = Decimal(str(amount))
    fee = max(amt * Decimal(str(rate)), Decimal(str(minimum))) + amt * Decimal(str(transfer_rate))
    return fee.quantize(Decimal('0.01'), rounding=ROUND_HALF_UP)


def rule_top_candidates(signal_date: str):
    """Return the saved RuleRun Top10 with raw reference close and buy-fee rates."""
    run_id = find_run_id(RULE_ID, signal_date)
    rows = mysql_rows(
        "SELECT r.code, r.name, r.score, r.rank_no, b.close, "
        "COALESCE(t.commission_rate,0.00025), COALESCE(t.commission_min,5), "
        "COALESCE(t.transfer_fee_rate,0.00001) "
        "FROM quant_rule_result r JOIN quant_rule_run u ON u.run_id=r.run_id "
        "JOIN market_daily_bar b ON b.code=r.code AND b.trade_date=u.trade_date "
        "LEFT JOIN trade_instrument t ON t.code=r.code "
        "WHERE u.run_id='" + run_id + "' AND u.status='DONE' AND r.triggered=1 "
        "ORDER BY r.rank_no, r.code")
    if len(rows) > MAX_ITEMS:
        raise RuntimeError('rule top list > MAX_ITEMS for ' + signal_date + ': ' + str(len(rows)))
    out = []
    for code, name, score, rank_no, close, cr, cmin, tr in rows:
        amount = (Decimal(str(close)) * Decimal(UNIT_QTY)).quantize(Decimal('0.01'), rounding=ROUND_HALF_UP)
        out.append({'code': code, 'name': name, 'score': score, 'rankNo': int(rank_no),
                    'close': close, 'amount': amount,
                    'fee': est_buy_fee(amount, cr, cmin, tr)})
    meta = mysql_rows("SELECT rule_version, universe_size, hit_count, avg_score, created_at "
                      "FROM quant_rule_run WHERE run_id='" + run_id + "'")
    info = meta[0] if meta else ['', '', '', '', '']
    return run_id, {'ruleVersion': info[0], 'universeSize': info[1], 'hitCount': info[2],
                    'avgScore': info[3], 'runCreatedAt': info[4]}, out


def manual_decision_ids(signal_date: str):
    rows = mysql_rows(
        "SELECT decision_id FROM quant_decision WHERE account_id='" + ACCOUNT +
        "' AND decision_date='" + signal_date + "' AND source='MANUAL' "
        "AND note LIKE 'PHASE3-18%' ORDER BY decision_id")
    return [r[0] for r in rows]


def ensure_manual_decision(signal_date: str, seed: bool):
    """Create/reuse one MANUAL Top10 decision per signal day, using RuleRun evidence."""
    run_id, run_meta, candidates = rule_top_candidates(signal_date)
    existing = manual_decision_ids(signal_date)
    if len(existing) > 1:
        raise RuntimeError('duplicate PHASE3-18 manual decisions for ' + signal_date + ': ' + str(existing))
    if existing:
        decision_id = existing[0]
        action = 'reused'
    else:
        account = data_of(api('GET', '/trade/account', params={'accountId': ACCOUNT})) or {}
        avail_raw = account.get('cashAvailable', account.get('cash'))
        if avail_raw is None:
            raise RuntimeError('account has no cashAvailable')
        cap = min(Decimal(str(avail_raw)), Decimal(BUDGET)).quantize(Decimal('0.01'), rounding=ROUND_HALF_UP)
        selected = []
        used = Decimal('0.00')
        for c in candidates[:MAX_ITEMS]:
            total = c['amount'] + c['fee']
            if used + total <= cap:
                selected.append(c)
                used += total
        if not selected:
            raise RuntimeError('no affordable top candidate for ' + signal_date + ': cash=' + str(cap))
        shares = UNIT_QTY * len(selected)
        if len(selected) > MAX_ITEMS or shares > MAX_TOTAL_SHARES or shares < UNIT_QTY:
            raise RuntimeError('sizing cap violated: items=' + str(len(selected)) + ' shares=' + str(shares))
        label = '入期种子' if seed else '年度日线'
        ranking_text = ';'.join(str(c['rankNo']) + ':' + c['code'] + ':' + str(c['close']) for c in selected)
        note = ('PHASE3-18 IT服务 ' + label + ' | RuleRun=' + run_id + ' | rule=' + RULE_ID +
                ' | MANUAL sizing override: top10按排名, 每只100股, 最多10只/1000股; selected=' +
                str(len(selected)) + ' shares=' + str(shares) + ' | signal=' + signal_date)
        if len(note) > 1000:
            raise RuntimeError('note too long')
        memo = {
            'question': 'IT服务第二轮：今日候选为什么是这些，数量为什么是100股/只？',
            'thesis': '使用已存证的 QR-IT-SERV-SCORE-V1-HFQ RuleRun top10 原排名；MANUAL只做数量约束：每只100股、最多10只、总股数不超过1000，且仅用SIM-QTEST-03可用现金按排名选可负担标的。',
            'assumptions': ['信号日=' + signal_date + '；不使用晚于信号日的数据',
                            'RuleRun=' + run_id + ' rule=' + RULE_ID + ' universe=' + str(run_meta.get('universeSize')) + ' hitCount=' + str(run_meta.get('hitCount')),
                            '每只plannedQty=100；≤10只；总股数≤1000；不换账户不追加资金'],
            'evidence': ['ruleRunId=' + run_id, 'ruleId=' + RULE_ID, 'rank:code:close=' + ranking_text,
                         'selectedGross=' + str(sum((c['amount'] for c in selected), Decimal('0.00'))),
                         'estimatedBuyFees=' + str(sum((c['fee'] for c in selected), Decimal('0.00'))),
                         'cashAvailable=' + str(avail_raw) + ' totalBudget=' + str(cap)],
            'invalidation': ['若信号失效、数据超时或账户现金/持仓受限，不以其他账户补钱；按实际可成交数量执行'],
            'risks': ['RuleRun 依赖上游日线 HFQ 指标；本决策不改变其评分和排名'],
            'note': 'PHASE3-18 manual sizing-only；RuleRun evidence见evidence/note；sourceRefs仅支持ANNOUNCEMENT/ALERT，故不伪造sourceRefs。'
        }
        body = {
            'accountId': ACCOUNT, 'decisionDate': signal_date,
            'totalBudget': float(cap), 'exitPolicy': EXIT_POLICY,
            'note': note, 'backfill': True,
            'backfillReason': ('PHASE3-18历史回补：按已存证RuleRun ' + run_id + ' top10生成MANUAL决策；'
                               '仅把每只数量设为100股、最多10只/1000股并受SIM-QTEST-03自有现金限制；不修改RuleRun排名；不使用晚于信号日数据。'),
            'items': [{'code': c['code'], 'plannedQty': UNIT_QTY,
                       'note': 'RuleRun rank ' + str(c['rankNo']) + '; score ' + str(c['score'])} for c in selected],
            'memo': memo,
        }
        if len(body['backfillReason']) > 500:
            raise RuntimeError('backfillReason > 500')
        created = api('POST', '/quant/decisions/manual', body=body)
        decision_id = decide_id_from(created)
        action = 'created'
    detail = data_of(api('GET', '/quant/decisions/' + decision_id)) or {}
    dec = detail.get('decision') or {}
    if dec.get('status') == 'DRAFT':
        api('POST', '/quant/decisions/' + decision_id + '/confirm', body={})
        action += '+confirmed'
        detail = data_of(api('GET', '/quant/decisions/' + decision_id)) or {}
        dec = detail.get('decision') or {}
    if dec.get('status') != 'CONFIRMED':
        raise RuntimeError('decision not CONFIRMED: ' + decision_id + ' status=' + str(dec.get('status')))
    if dec.get('decisionDate') != signal_date or dec.get('accountId') != ACCOUNT or dec.get('source') != 'MANUAL':
        raise RuntimeError('decision/date/source mismatch for ' + decision_id)
    items = detail.get('items') or []
    if len(items) > MAX_ITEMS or sum(int(i.get('plannedQty') or 0) for i in items) > MAX_TOTAL_SHARES:
        raise RuntimeError('manual decision sizing cap violated: ' + decision_id)
    return {'decisionId': decision_id, 'ruleId': RULE_ID, 'signalDate': signal_date,
            'runId': run_id, 'status': dec.get('status'), 'action': action,
            'backfill': dec.get('backfill'), 'source': dec.get('source'),
            'selectedCount': len(items), 'plannedShares': sum(int(i.get('plannedQty') or 0) for i in items)}


def ensure_decisions_for_signal(signal_date: str, seed: bool):
    return [ensure_manual_decision(signal_date, seed)]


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
            "strategy": dec.get("ruleId") or "PHASE3-18-IT-SERV-MANUAL",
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
            "note": "PHASE3-18 年度日回补：09:30 exit decision，仅确认/执行 HOLD 项用日线评估"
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
    mirroring the December SIM-QTEST-03 convention (strategy EXIT_POLICY).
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
                "reason": "PHASE3-18 年度日回补：09:30 HOLD 项按日线退出规则回放，显式确认"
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
    """Auto-review all new-window SIM-QTEST-03 decisions that are READY and unreviewed.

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
            "followUpNote": "PHASE3-18 annual-loop auto review; no opinion field auto-filled",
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
                "followUpNote": "PHASE3-18 annual-loop auto review; no opinion field auto-filled"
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
            "SELECT COUNT(*) FROM quant_decision WHERE account_id='" + ACCOUNT + "' AND decision_date >= '" + REVIEW_FROM + "' AND decision_date <= '" + day + "'") or 0),
        "newReviewedCount": int(sql_scalar(
            "SELECT COUNT(*) FROM quant_decision_review r JOIN quant_decision d ON d.decision_id=r.decision_id "
            "WHERE d.account_id='" + ACCOUNT + "' AND d.decision_date >= '" + REVIEW_FROM + "' AND d.decision_date <= '" + day + "'") or 0),
        "otherReviewCount": int(sql_scalar(
            "SELECT COUNT(*) FROM quant_decision_review r JOIN quant_decision d ON d.decision_id=r.decision_id "
            "WHERE d.account_id='" + ACCOUNT + "' AND d.decision_date NOT BETWEEN '" + REVIEW_FROM + "' AND '" + day + "'") or 0),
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

    # PHASE3-18 correction assertion: every action=SELL item of every today's exit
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
    # PHASE3-18: per-decision share cap / lot and per-day affordability, no first-day sells.
    size_rows = mysql_rows(
        "SELECT d.decision_id,d.decision_date,COUNT(i.code),COALESCE(SUM(i.planned_qty),0),"
        "COALESCE(SUM(CASE WHEN i.planned_qty IS NULL OR i.planned_qty<" + str(UNIT_QTY) +
        " OR i.planned_qty%" + str(UNIT_QTY) + "<>0 THEN 1 ELSE 0 END),0) "
        "FROM quant_decision d LEFT JOIN quant_decision_item i ON i.decision_id=d.decision_id "
        "WHERE d.account_id='" + ACCOUNT + "' AND d.decision_date BETWEEN '" + REVIEW_FROM + "' AND '" + day + "' "
        "GROUP BY d.decision_id,d.decision_date ORDER BY d.decision_date,d.decision_id")
    sz = {"ok": True, "decisions": [], "problems": []}
    for did, ddate, n_items, qty, bad_lots in size_rows:
        n_i = int(n_items); q_i = int(float(qty)); bad_i = int(float(bad_lots or 0))
        ok = (n_i >= 1 and n_i <= MAX_ITEMS and q_i >= UNIT_QTY and q_i <= MAX_TOTAL_SHARES and bad_i == 0)
        row = {"decisionId": did, "decisionDate": ddate, "itemCount": n_i, "plannedShares": q_i,
               "badLotCount": bad_i, "ok": ok}
        sz["decisions"].append(row)
        if not ok:
            sz["ok"] = False; sz["problems"].append(row)
    # Every PHASE3-18 decision must be a MANUAL decision whose note carries the RuleRun evidence.
    dn_rows = mysql_rows("SELECT decision_id, source, rule_id, note FROM quant_decision WHERE account_id='" + ACCOUNT +
                         "' AND decision_date BETWEEN '" + REVIEW_FROM + "' AND '" + day + "' ORDER BY decision_id")
    dz = {"ok": True, "problems": [], "decisions": []}
    for did, source, rid, note in dn_rows:
        nt = note or ''
        ok = source == 'MANUAL' and ('RuleRun=' in nt) and (RULE_ID in nt)
        dz["decisions"].append({"decisionId": did, "source": source, "ruleId": rid,
                                "hasRuleRunEvidence": 'RuleRun=' in nt, "hasRuleIdEvidence": RULE_ID in nt})
        if not ok: dz["ok"] = False; dz["problems"].append(did)
    od_rows = mysql_rows("SELECT side,COUNT(*),COALESCE(SUM(qty),0),COALESCE(SUM(filled_qty),0) "
                         "FROM trade_order WHERE account_id='" + ACCOUNT + "' AND trade_date='" + day + "' "
                         "GROUP BY side ORDER BY side")
    od = {"buyOrderQty": 0, "buyFilledQty": 0, "sellOrderQty": 0, "sellFilledQty": 0, "bySide": []}
    for side, cnt, oqty, fqty in od_rows:
        od["bySide"].append({"side": side, "orderCount": int(cnt), "qty": int(float(oqty)), "filledQty": int(float(fqty))})
        if side == 'BUY': od["buyOrderQty"] = int(float(oqty)); od["buyFilledQty"] = int(float(fqty))
        if side == 'SELL': od["sellOrderQty"] = int(float(oqty)); od["sellFilledQty"] = int(float(fqty))
    first_day = (day == '2026-01-05')
    no_sell_ok = (not first_day) or (od["sellOrderQty"] == 0 and od["sellFilledQty"] == 0 and len(exits) == 0)
    if od["buyOrderQty"] > MAX_TOTAL_SHARES or od["buyFilledQty"] > MAX_TOTAL_SHARES:
        sz["ok"] = False; sz["problems"].append({'dayBuyOverCap': {'qty': od["buyOrderQty"], 'filled': od["buyFilledQty"]}})
    if first_day and (od["buyOrderQty"] < UNIT_QTY or od["buyFilledQty"] < UNIT_QTY):
        sz["ok"] = False; sz["problems"].append({'firstDayMinMissing': od})
    out["sizingAssertions"] = sz
    out["decisionEvidenceAssertions"] = dz
    out["dailyOrderSizing"] = od
    out["firstDayNoSellAssertion"] = {"firstDay": first_day, "ok": no_sell_ok,
                                        "sellOrderQty": od["sellOrderQty"], "sellFilledQty": od["sellFilledQty"],
                                        "exitDecisionCount": len(exits)}
    if not sz["ok"] or not dz["ok"] or not no_sell_ok:
        raise RuntimeError('PHASE3-18 sizing/evidence/no-sell assertion failed: ' + json.dumps({'sizing': sz, 'evidence': dz, 'noSell': out["firstDayNoSellAssertion"]}, ensure_ascii=False)[:3000])

    close_rows = mysql_rows(
        "SELECT p.code,p.qty_total,COALESCE(b.close,p.cost_price) FROM trade_position p "
        "LEFT JOIN market_daily_bar b ON b.code=p.code AND b.trade_date='" + day + "' "
        "WHERE p.account_id='" + ACCOUNT + "' AND p.qty_total>0 ORDER BY p.code")
    mv = 0.0; missing = []
    for code, qty, px in close_rows:
        if px is None or float(px) <= 0:
            missing.append(code); continue
        mv += float(px) * int(float(qty))
    cash_now = float(account.get('cashAvailable') or account.get('cash') or 0)
    out['asOfCloseValuation'] = {
        'date': day, 'cash': round(cash_now, 2), 'marketValue': round(mv, 2),
        'totalEquity': round(cash_now + mv, 2), 'missingClose': missing,
        'note': 'Calculated from trade_position x same-day raw close; the trade/account API marketValue uses the latest database date and is NOT the simulation-date valuation.'
    }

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
