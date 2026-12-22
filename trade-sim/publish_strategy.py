#!/usr/bin/env python3
"""PHASE2-13 策略运行结果发布脚本：读取 trade-sim 回测输出并 POST /trade/strategy/runs。

用法（trade-sim/ 目录）：
    python3 publish_strategy.py                          # 默认读 out-strategy, out-strategy-500d
    python3 publish_strategy.py --dirs out-strategy
    python3 publish_strategy.py --base-url http://localhost:9040
"""
from __future__ import annotations

import argparse
import csv
import json
import os
import urllib.error
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))


def _num(v):
    if v is None or v == "":
        return None
    return float(v)


def _int(v):
    if v is None or v == "":
        return None
    try:
        return int(float(v))
    except Exception:
        return None


def _load(dir_path):
    with open(os.path.join(dir_path, "summary.json"), encoding="utf-8") as fh:
        summary = json.load(fh)
    win = summary.get("window") or {}
    strategy = summary.get("strategy") or os.path.basename(dir_path)
    days = win.get("trading_days")
    end = (win.get("end") or "").replace("-", "")
    run_id = f"BT-{strategy}-{days}-{end}"

    equity = []
    with open(os.path.join(dir_path, "equity.csv"), encoding="utf-8") as fh:
        for r in csv.DictReader(fh):
            equity.append({
                "date": r["date"], "equity": _num(r.get("equity")), "cash": _num(r.get("cash")),
                "strategyNav": _num(r.get("strategy_nav")), "benchmarkNav": _num(r.get("benchmark_nav")),
                "benchmarkClose": _num(r.get("benchmark_close")), "exposure": _num(r.get("exposure")),
            })

    fills = []
    with open(os.path.join(dir_path, "fills.csv"), encoding="utf-8") as fh:
        for r in csv.DictReader(fh):
            fills.append({
                "fillId": r.get("fill_id"), "orderId": r.get("order_id"), "tradeDate": r.get("trade_date"),
                "time": r.get("time"), "code": r.get("code"), "side": r.get("side"),
                "price": _num(r.get("price")), "qty": _int(r.get("qty")), "amount": _num(r.get("amount")),
                "commission": _num(r.get("commission")), "stampDuty": _num(r.get("stamp_duty")),
                "transferFee": _num(r.get("transfer_fee")), "totalFee": _num(r.get("total_fee")),
            })

    decisions = []
    with open(os.path.join(dir_path, "decisions.csv"), encoding="utf-8") as fh:
        for r in csv.DictReader(fh):
            try:
                detail = json.loads(r.get("detail") or "{}")
            except Exception:
                detail = {"raw": r.get("detail")}
            decisions.append({"date": r.get("date"), "event": r.get("event"), "detail": detail})

    latest_signal = None
    for d in reversed(decisions):
        if d.get("event") == "rebalance_signal":
            latest_signal = d
            break
    if latest_signal is None and decisions:
        latest_signal = decisions[-1]

    payload = {
        "runId": run_id, "strategy": strategy, "label": summary.get("label"),
        "mode": "BACKTEST", "window": win, "benchmarkCode": summary.get("benchmark_code", "000300"),
        "initialCash": _num(summary.get("initial_cash")), "params": summary.get("params") or {},
        "summary": summary, "equity": equity, "fills": fills, "decisions": decisions,
        "latestSignal": latest_signal,
    }
    return payload


def _post(base_url, payload):
    data = json.dumps(payload, ensure_ascii=False).encode("utf-8")
    req = urllib.request.Request(base_url.rstrip("/") + "/trade/strategy/runs", data=data, method="POST",
                                 headers={"Content-Type": "application/json", "X-User-Name": "strategy-publisher",
                                          "X-User-Roles": "TRADE_STRATEGY"})
    try:
        with urllib.request.urlopen(req, timeout=60) as resp:
            return json.loads(resp.read().decode("utf-8"))
    except urllib.error.HTTPError as e:
        return {"resultCode": -1, "errorInfo": e.read().decode("utf-8", "ignore")[:400]}



def _load_paper():
    """PHASE2-09 模拟盘 120 日回填结果 → mode=PAPER 的 run。"""
    base = os.path.join(HERE, "out-paper")
    sp = os.path.join(base, "backfill_summary.json")
    if not os.path.isfile(sp):
        return None
    with open(sp, encoding="utf-8") as fh:
        summary = json.load(fh)
    win = summary.get("window") or {}
    days = win.get("trading_days")
    end = (win.get("end") or "").replace("-", "")
    init = float(summary.get("initial_equity") or 0)
    run_id = f"PAPER-{summary.get('strategy')}-{days}-{end}"
    try:
        with open(os.path.join(base, "state.json"), encoding="utf-8") as fh:
            state = json.load(fh)
        params = state.get("params") or {}
    except Exception:
        params = {}
    equity = []
    base_close = None
    with open(os.path.join(base, "equity.csv"), encoding="utf-8") as fh:
        rows = list(csv.DictReader(fh))
    if rows:
        base_close = _num(rows[0].get("benchmark_close"))
    for r in rows:
        eq = _num(r.get("equity"))
        bc = _num(r.get("benchmark_close"))
        equity.append({
            "date": r["date"], "equity": eq, "cash": _num(r.get("cash")),
            "strategyNav": round(eq / init * 100, 4) if init and eq is not None else None,
            "benchmarkNav": round(bc / base_close * 100, 4) if base_close and bc is not None else None,
            "benchmarkClose": bc, "exposure": None,
        })
    fills = []
    with open(os.path.join(base, "fills.json"), encoding="utf-8") as fh:
        for r in json.load(fh):
            if r.get("status") not in ("ACCEPTED", "FILLED"):
                continue
            fills.append({
                "fillId": r.get("fillId"), "orderId": r.get("orderId"), "tradeDate": r.get("tradeDate") or r.get("date"),
                "time": "15:00", "code": r.get("code"), "side": r.get("side"), "price": _num(r.get("price")),
                "qty": _int(r.get("qty")), "amount": _num(r.get("amount")), "commission": _num(r.get("commission")),
                "stampDuty": _num(r.get("stampDuty")), "transferFee": _num(r.get("transferFee")),
                "totalFee": _num(r.get("commission")),
            })
    decisions = []
    with open(os.path.join(base, "decisions.csv"), encoding="utf-8") as fh:
        for r in csv.DictReader(fh):
            try:
                detail = json.loads(r.get("detail") or "{}")
            except Exception:
                detail = {"raw": r.get("detail")}
            decisions.append({"date": r.get("date"), "event": r.get("event"), "detail": detail})
    latest_signal = None
    for d in reversed(decisions):
        if d.get("event") == "rebalance_signal":
            latest_signal = d
            break
    if latest_signal is None and decisions:
        latest_signal = decisions[-1]
    summary = dict(summary)
    summary["fees_total"] = f"{sum((x.get('commission') or 0) for x in fills):.2f}"
    return {
        "runId": run_id, "strategy": summary.get("strategy"), "label": summary.get("label"), "mode": "PAPER",
        "window": win, "benchmarkCode": "000300", "initialCash": init, "params": params,
        "summary": summary, "equity": equity, "fills": fills, "decisions": decisions, "latestSignal": latest_signal,
    }


def publish_paper(base_url):
    payload = _load_paper()
    if payload is None:
        print("[skip] out-paper/backfill_summary.json 不存在")
        return 0
    resp = _post(base_url, payload)
    if resp.get("resultCode") == 0:
        print(f"[OK] {payload['runId']} (PAPER) equity={len(payload['equity'])} fills={len(payload['fills'])} decisions={len(payload['decisions'])}")
        return 1
    print(f"[FAIL] {payload['runId']}: {str(resp.get('errorInfo'))[:300]}")
    return 0


def main():
    ap = argparse.ArgumentParser(description="PHASE2-13 发布策略回测结果到 /trade/strategy/runs")
    ap.add_argument("--base-url", default="http://localhost:9040")
    ap.add_argument("--dirs", default="out-strategy,out-strategy-500d", help="逗号分隔的回测输出目录")
    args = ap.parse_args()
    published = 0
    for d in [x.strip() for x in args.dirs.split(",") if x.strip()]:
        path = d if os.path.isabs(d) else os.path.join(HERE, d)
        if not os.path.isdir(path):
            print(f"[skip] 目录不存在: {path}")
            continue
        for strategy in ("etf_momentum", "ma_cross", "rsi_reversal"):
            sub = os.path.join(path, strategy)
            if not os.path.isfile(os.path.join(sub, "summary.json")):
                continue
            payload = _load(sub)
            resp = _post(args.base_url, payload)
            if resp.get("resultCode") == 0:
                print(f"[OK] {payload['runId']} equity={len(payload['equity'])} fills={len(payload['fills'])} decisions={len(payload['decisions'])}")
                published += 1
            else:
                print(f"[FAIL] {payload['runId']}: {str(resp.get('errorInfo'))[:300]}")
    published += publish_paper(args.base_url)
    print(f"published {published} runs")
    try:
        with urllib.request.urlopen(args.base_url.rstrip("/") + "/trade/strategy/runs?limit=50", timeout=30) as r:
            lst = json.loads(r.read().decode("utf-8"))["data"]
        print(f"GET /trade/strategy/runs -> {len(lst)} runs:")
        for x in lst:
            print(" ", x.get("runId"), x.get("strategy"), x.get("mode"), x.get("tradingDays"), x.get("totalReturn"))
    except Exception as e:  # noqa: BLE001
        print("list failed:", e)


if __name__ == "__main__":
    main()
