import json
from datetime import datetime
from pathlib import Path

from .db import MarketDb
from .normalize import normalize_calendar, normalize_instruments
from .source import AkShareSource

RAW_DIR = Path(__file__).resolve().parent.parent / "raw"


def _snapshot(name: str, payload) -> Path:
    RAW_DIR.mkdir(parents=True, exist_ok=True)
    path = RAW_DIR / f"{name}-{datetime.now():%Y%m%d%H%M%S}.json"
    path.write_text(json.dumps(payload, ensure_ascii=False), encoding="utf-8")
    return path


def sync_calendar(db: MarketDb, source: AkShareSource) -> dict:
    batch = f"CAL-{datetime.now():%Y%m%d%H%M%S}"
    job_id = db.start_job("CALENDAR", batch_id=batch)
    try:
        raw = source.trading_calendar()
        _snapshot("calendar", raw)
        rows = normalize_calendar(raw)
        inserted = db.upsert_calendar(rows)
        db.finish_job(job_id, "SUCCESS", len(raw), inserted)
        return {"batch": batch, "fetched": len(raw), "inserted": inserted}
    except Exception as e:
        db.finish_job(job_id, "FAILED", error=str(e))
        raise


def sync_instruments(db: MarketDb, source: AkShareSource) -> dict:
    batch = f"INS-{datetime.now():%Y%m%d%H%M%S}"
    job_id = db.start_job("INSTRUMENT", batch_id=batch)
    try:
        raw = source.instruments()
        _snapshot("instruments", raw)
        rows = normalize_instruments(raw)
        inserted = db.upsert_instruments(rows)
        db.finish_job(job_id, "SUCCESS", len(raw), inserted)
        return {"batch": batch, "fetched": len(raw), "inserted": inserted}
    except Exception as e:
        db.finish_job(job_id, "FAILED", error=str(e))
        raise
