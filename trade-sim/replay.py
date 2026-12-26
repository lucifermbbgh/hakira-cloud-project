"""【LEGACY 已停用，不可直写】把模拟器成交事件回放到交易记账服务（PHASE-18）。

PHASE3-01 起 POST /trade/fills 已停用（返回 1000），正式模拟执行口径为 NEXT_OPEN 委托链：
POST /trade/orders → POST /trade/orders/execute（见 run_paper.py）。本脚本仅保留作历史回放调试参考，
不再作为验收/生产执行入口；默认拒绝写入（LEGACY_WRITES_ENABLED=False）。

历史用法（停用前）：
    python3 replay.py                  # 回放 out/events.jsonl 中全部 ORDER_FILLED
    python3 replay.py --repeat 2       # 连发两遍，验证幂等
    python3 replay.py --limit 5        # 只回放前 5 笔
    python3 replay.py --events out-real/events.jsonl   # 回放真实行情回放产出的事件
"""
from __future__ import annotations

import argparse
import json
import os
import urllib.request

BASE = os.path.dirname(os.path.abspath(__file__))
EVENTS = os.path.join(BASE, "out", "events.jsonl")
LEGACY_WRITES_ENABLED = False  # PHASE3-01：/trade/fills 已停用，不直写


def post(url: str, payload: dict, operator: str) -> dict:
    data = json.dumps(payload).encode("utf-8")
    req = urllib.request.Request(
        url, data=data, method="POST",
        headers={"Content-Type": "application/json", "X-User-Name": operator},
    )
    with urllib.request.urlopen(req, timeout=15) as resp:
        return json.loads(resp.read().decode("utf-8"))


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--url", default="http://localhost:9040/trade/fills")
    parser.add_argument("--operator", default="sim-user")
    parser.add_argument("--repeat", type=int, default=1)
    parser.add_argument("--limit", type=int, default=0)
    parser.add_argument("--events", default="out/events.jsonl",
                        help="事件文件（相对 trade-sim 目录；真实行情回放用 out-real/events.jsonl）")
    args = parser.parse_args()

    if not LEGACY_WRITES_ENABLED:
        print("[LEGACY] replay.py 已停用：POST /trade/fills 不再接受写入（PHASE3-01）；",
              "请使用 run_paper.py 的 NEXT_OPEN 委托链（/trade/orders → /trade/orders/execute）。")
        return 2

    events_path = args.events if os.path.isabs(args.events) else os.path.join(BASE, args.events)
    with open(events_path, encoding="utf-8") as fh:
        events = [json.loads(line) for line in fh if line.strip()]
    fills = [e["data"] for e in events if e["type"] == "ORDER_FILLED"]
    if args.limit:
        fills = fills[: args.limit]

    ok = duplicate = fail = 0
    for round_no in range(1, args.repeat + 1):
        for fill in fills:
            try:
                resp = post(args.url, fill, args.operator)
                if resp.get("resultCode") != 0:
                    fail += 1
                    print(f"[FAIL] {fill['fillId']} {resp.get('errorCode')} {resp.get('errorInfo')}")
                elif resp.get("data", {}).get("duplicate"):
                    duplicate += 1
                else:
                    ok += 1
            except Exception as exc:  # noqa: BLE001
                fail += 1
                print(f"[ERR ] {fill['fillId']} {exc}")
        print(f"-- 第 {round_no} 轮完成: 新增 {ok}, 重复 {duplicate}, 失败 {fail}")

    print(json.dumps({"fills": len(fills), "repeat": args.repeat,
                      "ok": ok, "duplicate": duplicate, "fail": fail}, ensure_ascii=False))
    return 0 if fail == 0 else 1


if __name__ == "__main__":
    raise SystemExit(main())
