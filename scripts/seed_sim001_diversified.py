#!/usr/bin/env python3
"""PHASE2-16：用 SIM-001 的现金买入 8 只多品类标的，形成有明显权重梯度的持仓样例。

用法:
    python3 scripts/seed_sim001_diversified.py
    python3 scripts/seed_sim001_diversified.py --dry-run

流程: 建 8 笔 MARKET 委托（tradeDate=2026-12-22）→ 按日撮合（10% 参与率，量足够 → 全成）→ unlock →
等待 entry 记账 → 校验 SIM-001 三项对账差=0 → 打印各持仓市值权重。
若 SIM-001 已有任何正持仓则直接退出（防重复）。
"""
from __future__ import annotations

import argparse
import json
import sys
import time
import urllib.request

# 目标权重约: 29 / 20 / 15 / 12 / 8 / 7 / 5 / 3 (%)；不同品类：宽基/成长/红利/黄金/国债/中盘/行业/个股
PLAN = [
    ("510300", 13000, "宽基", "沪深300ETF华泰柏瑞"),
    ("159915", 15000, "成长", "创业板ETF易方达"),
    ("510880", 8000, "红利", "红利ETF华泰柏瑞"),
    ("518880", 3000, "商品", "黄金ETF华安"),
    ("511010", 100, "债券", "国债ETF国泰"),
    ("510500", 2000, "中盘", "中证500ETF南方"),
    ("512880", 10000, "行业", "证券ETF国泰"),
    ("600000", 600, "个股", "浦发银行"),
]
DEFAULT_BASE = "http://localhost:9040"
TRADE_DATE = "2026-12-22"
ACCOUNT = "SIM-001"
HEADERS = {"X-User-Name": "admin", "X-User-Roles": "TRADE_ORDER"}


def call(base, method, path, body=None, headers=None):
    data = None if body is None else json.dumps(body).encode()
    hs = {"Content-Type": "application/json", **(headers or HEADERS)}
    req = urllib.request.Request(base + path, data=data, method=method, headers=hs)
    with urllib.request.urlopen(req, timeout=60) as resp:
        return json.loads(resp.read())


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--base-url", default=DEFAULT_BASE)
    ap.add_argument("--dry-run", action="store_true")
    args = ap.parse_args()
    base = args.base_url.rstrip("/")

    pos = call(base, "GET", f"/trade/positions?accountId={ACCOUNT}")["data"]
    if any((p.get("quantity") or 0) > 0 for p in pos):
        print("ABORT: SIM-001 已有正持仓；本脚本不重复下单。")
        return 0
    acc = call(base, "GET", f"/trade/account?accountId={ACCOUNT}")["data"]
    print(f"SIM-001 当前现金 {acc.get('cash')} / 总权益 {acc.get('totalEquity')}")
    if args.dry_run:
        for code, qty, bucket, name in PLAN:
            print(f"  {code} {name} {bucket} qty={qty}")
        return 0

    created = []
    for code, qty, bucket, name in PLAN:
        r = call(base, "POST", "/trade/orders", {
            "accountId": ACCOUNT, "code": code, "side": "BUY", "qty": qty,
            "orderType": "MARKET", "tradeDate": TRADE_DATE,
        })
        if r.get("resultCode") != 0:
            print(f"CREATE FAIL {code}: {r.get('errorInfo')}")
            return 1
        oid = r["data"]["orderId"]
        created.append((code, qty, bucket, name, oid))
        print(f"created {code} {name} {bucket} qty={qty} orderId={oid}")

    r = call(base, "POST", f"/trade/orders/execute?tradeDate={TRADE_DATE}&accountId={ACCOUNT}&participationRate=0.10")
    ex = r.get("data") or {}
    print("execute:", r.get("resultCode"), {k: ex.get(k) for k in ("scanned", "filledCount", "rejectedCount", "skippedCount", "expiredCount")})
    if r.get("resultCode") != 0 or ex.get("filledCount") != len(PLAN):
        print("EXECUTE UNEXPECTED:", json.dumps(r, ensure_ascii=False)[:1500])
        return 1

    u = call(base, "POST", f"/trade/positions/unlock?tradeDate={TRADE_DATE}&accountId={ACCOUNT}")
    print("unlock:", u.get("resultCode"), (u.get("data") or {}).get("unlockedRows"))

    rec = None
    for _ in range(30):
        rec = call(base, "GET", f"/trade/reconcile?accountId={ACCOUNT}")["data"]
        if (abs(float(rec.get("diffCash", 1))) < 0.005 and abs(float(rec.get("diffCost", 1))) < 0.005
                and abs(float(rec.get("diffPnl", 1))) < 0.005 and float(rec.get("positionCost") or 0) > 0):
            break
        time.sleep(2)
    print("reconcile:", {k: rec.get(k) for k in ("cashAccount", "cashLedger", "diffCash", "positionCost", "costLedger", "diffCost", "realizedPnl", "pnlLedger", "diffPnl")})

    pos = call(base, "GET", f"/trade/positions?accountId={ACCOUNT}")["data"]
    total = sum(float(p.get("marketValue") or 0) for p in pos)
    print(f"持仓市值合计 {total:.2f}（{len(pos)} 只）")
    for p in sorted(pos, key=lambda x: -float(x.get("marketValue") or 0)):
        print(f"  {p['code']} {p['name']} qty={p['quantity']} 市值={p['marketValue']} 占={float(p['marketValue'])/total*100:.2f}%")
    return 0


if __name__ == "__main__":
    sys.exit(main())
