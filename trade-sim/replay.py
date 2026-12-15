"""把模拟器成交事件回放到交易记账服务（PHASE-18）。

用法：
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


if __name__ == "__main__":
    main()
