#!/usr/bin/env python3
"""PHASE2-11 Docker 每日行情采集调度器。

交易时段收盘后按序执行：sync-calendar → sync-daily --incremental → sync-index → sync-minute。
环境变量：
  COLLECT_TIME=17:35      每日采集时间（COLLECT_TZ，默认 Asia/Shanghai）
  COLLECT_ON_START=1      容器启动立即补采一次（幂等增量；默认 1）
  SKIP_DAILY/SKIP_INDEX/SKIP_MINUTE=1 跳过对应步骤
  COLLECT_TZ=Asia/Shanghai
  WATCH_ENABLED=1        启 watch 行情/公告后台线程（0=关闭；不看 COLLECT_ON_START）
"""
from __future__ import annotations

import logging
import os
import subprocess
import sys
import time
from datetime import datetime, timedelta, timezone

CST = timezone(timedelta(hours=8), "Asia/Shanghai")

HERE = os.path.dirname(os.path.abspath(__file__))


def _run_step(name: str, argv: list[str], env: dict) -> int:
    print(f"[collector] ---- {name} ----", flush=True)
    t0 = time.time()
    try:
        rc = subprocess.call([sys.executable, "-m", "market_collector", *argv], cwd=HERE, env=env)
    except Exception as exc:  # noqa: BLE001
        print(f"[collector] {name} exception: {exc}", flush=True)
        rc = 1
    print(f"[collector] {name} rc={rc} elapsed={time.time() - t0:.0f}s", flush=True)
    return rc


def run_collect() -> int:
    env = dict(os.environ)
    env.setdefault("PYTHONUNBUFFERED", "1")
    print(f"[collector] start {datetime.now():%Y-%m-%d %H:%M:%S}", flush=True)
    rc = _run_step("calendar", ["sync-calendar"], env)
    if os.getenv("SKIP_DAILY", "0") != "1":
        rc = max(rc, _run_step("daily", ["sync-daily", "--incremental", "--workers", "4", "--sleep", "0.05",
                                        "--retries", "3"], env))
    if os.getenv("SKIP_INDEX", "0") != "1":
        rc = max(rc, _run_step("index", ["sync-index", "--retries", "3"], env))
    if os.getenv("SKIP_MINUTE", "0") != "1":
        rc = max(rc, _run_step("minute", ["sync-minute", "--interval", "5", "--workers", "3", "--sleep", "0.03",
                                         "--retries", "3"], env))
    print(f"[collector] done rc={rc}", flush=True)
    return rc


def next_run(now: datetime, hour: int, minute: int) -> datetime:
    candidate = now.replace(hour=hour, minute=minute, second=0, microsecond=0)
    if candidate <= now:
        candidate += timedelta(days=1)
    while candidate.weekday() >= 5:
        candidate += timedelta(days=1)
    return candidate


def maybe_start_watch() -> None:
    """PHASE3-04 B2: 按 WATCH_ENABLED 启动 watch 后台线程（daemon，不动 17:35 调度）。

    WATCH_ENABLED=0 时不 import watch 模块 / 不初始化 Kafka。启动失败只记日志，
    不影响原有日终采集主循环。
    """
    raw = os.getenv("WATCH_ENABLED", "1").strip().lower()
    if raw not in ("1", "true", "yes", "on"):
        print(f"[collector] watch disabled (WATCH_ENABLED={raw})", flush=True)
        return
    try:
        logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(message)s")
        from market_collector.watch.loops import WatchConfig, start_watch_threads
        threads = start_watch_threads(WatchConfig.from_env())
        names = ", ".join(t.name for t in threads) or "none"
        print(f"[collector] watch threads: {names}", flush=True)
    except Exception as exc:  # noqa: BLE001 - watch 启动失败不能拖垮日终调度
        print(f"[collector] watch start failed: {exc}", flush=True)


def main() -> int:
    tz = CST
    try:
        hour, minute = [int(x) for x in os.getenv("COLLECT_TIME", "17:35").split(":")]
    except ValueError:
        print("[collector] invalid COLLECT_TIME, expected HH:MM", flush=True)
        return 2
    maybe_start_watch()
    if os.getenv("COLLECT_ON_START", "1") == "1":
        run_collect()
    while True:
        now = datetime.now(tz)
        nxt = next_run(now, hour, minute)
        print(f"[collector] next run {nxt.isoformat()} (sleep {int((nxt - now).total_seconds())}s)", flush=True)
        while True:
            remaining = (nxt - datetime.now(tz)).total_seconds()
            if remaining <= 0:
                break
            time.sleep(min(remaining, 300))
        run_collect()


if __name__ == "__main__":
    raise SystemExit(main())
