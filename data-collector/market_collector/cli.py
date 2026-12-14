import argparse
import sys

from .config import DbConfig
from .db import MarketDb
from .jobs import sync_calendar, sync_instruments
from .source import AkShareSource


def main() -> int:
    parser = argparse.ArgumentParser(description="PHASE2-05 行情采集器")
    parser.add_argument("command", choices=["sync-calendar", "sync-instruments"])
    args = parser.parse_args()

    db = MarketDb(DbConfig())
    try:
        source = AkShareSource()
        if args.command == "sync-calendar":
            print(sync_calendar(db, source))
        else:
            print(sync_instruments(db, source))
        return 0
    except Exception as e:
        print(f"FAILED: {e}", file=sys.stderr)
        return 1
    finally:
        db.close()


if __name__ == "__main__":
    raise SystemExit(main())
