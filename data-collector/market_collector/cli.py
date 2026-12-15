import argparse
import json
import sys

from .config import DbConfig
from .db import MarketDb
from .jobs import sync_calendar, sync_daily, sync_index, sync_instruments, sync_minute
from .source import AkShareSource


def main() -> int:
    parser = argparse.ArgumentParser(description="PHASE2-05 行情采集器")
    parser.add_argument("command", choices=["sync-calendar", "sync-instruments", "sync-daily",
                                          "sync-minute", "sync-index"])
    parser.add_argument("--start", default="2018-01-01", help="日线起始日 yyyy-MM-dd")
    parser.add_argument("--end", default=None, help="日线截止日 yyyy-MM-dd（默认今天）")
    parser.add_argument("--codes", default=None, help="逗号分隔的标的代码，只采这些")
    parser.add_argument("--asset-type", default=None, choices=["STOCK", "ETF"])
    parser.add_argument("--limit", type=int, default=None, help="最多处理多少个标的")
    parser.add_argument("--sleep", type=float, default=0.2, help="标的间休眠秒数")
    parser.add_argument("--retries", type=int, default=3, help="单标的取数重试次数")
    parser.add_argument("--workers", type=int, default=1, help="取数并发数（写库仍串行）")
    parser.add_argument("--incremental", action="store_true", help="日线增量模式：只回补最近30天窗口")
    parser.add_argument("--interval", type=int, default=5, choices=[1, 5, 15, 30, 60],
                        help="分钟线周期（分钟），默认 5")
    parser.add_argument("--force", action="store_true", help="忽略已完成记录，强制重采")
    args = parser.parse_args()

    db = MarketDb(DbConfig())
    try:
        source = AkShareSource()
        if args.command == "sync-calendar":
            print(json.dumps(sync_calendar(db, source), ensure_ascii=False))
        elif args.command == "sync-instruments":
            print(json.dumps(sync_instruments(db, source), ensure_ascii=False))
        elif args.command == "sync-index":
            codes = [c.strip() for c in args.codes.split(",") if c.strip()] if args.codes else None
            result = sync_index(db, source, codes=codes, start=args.start, end=args.end,
                                sleep_seconds=args.sleep, retries=args.retries, resume=not args.force)
        elif args.command == "sync-minute":
            codes = [c.strip() for c in args.codes.split(",") if c.strip()] if args.codes else None
            result = sync_minute(db, source, interval=args.interval, codes=codes,
                                 limit=args.limit, end=args.end, sleep_seconds=args.sleep,
                                 retries=args.retries, workers=args.workers, resume=not args.force)
        else:
            codes = [c.strip() for c in args.codes.split(",") if c.strip()] if args.codes else None
            result = sync_daily(
                db, source, start=args.start, end=args.end, codes=codes,
                asset_type=args.asset_type, limit=args.limit,
                sleep_seconds=args.sleep, retries=args.retries, workers=args.workers,
                incremental=args.incremental, resume=not args.force)
            print(json.dumps(result, ensure_ascii=False))
        return 0
    except Exception as e:
        print(f"FAILED: {e}", file=sys.stderr)
        return 1
    finally:
        db.close()


if __name__ == "__main__":
    raise SystemExit(main())
