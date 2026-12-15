import unittest

from market_collector.jobs import sync_daily
from market_collector.quality import summarize

RAW_ROWS = [
    {"date": "2024-12-02", "open": 9.45, "high": 9.50, "low": 9.37, "close": 9.49,
     "volume": 46604260, "amount": 440070881.0, "turnover_rate": 0.1588},
    {"date": "2024-12-03", "open": 9.46, "high": 9.65, "low": 9.41, "close": 9.65,
     "volume": 41926400, "amount": 400570471.0, "turnover_rate": 0.1428},
]
FACTORS = [
    {"date": "2023-07-21", "factor": 15.5, "cum_dividend": None},
    {"date": "2024-07-18", "factor": 16.1, "cum_dividend": None},
]


class FakeSource:
    def __init__(self, rows=None, factors=None, fail_codes=()):
        self.rows = RAW_ROWS if rows is None else rows
        self.factors = FACTORS if factors is None else factors
        self.fail_codes = set(fail_codes)
        self.calls = []

    def daily_bars(self, code, market, asset_type, start, end):
        self.calls.append((code, start, end))
        if code in self.fail_codes:
            raise RuntimeError("source down")
        return list(self.rows), "fake"

    def factor_events(self, code, market):
        if code in self.fail_codes:
            raise RuntimeError("source down")
        return list(self.factors)


class FakeDb:
    def __init__(self, instruments=None, done=(), coverage=None):
        self.instruments = instruments if instruments is not None else [
            {"code": "600000", "name": "浦发银行", "market": "SSE", "asset_type": "STOCK",
             "tick_size": 0.01, "price_limit_pct": 10.0, "status": "ACTIVE"},
        ]
        self.done = set(done)
        self.coverage = coverage or {}
        self.jobs = {}
        self.reports = []
        self.written = {}
        self.datasets = {}
        self.finished = {}
        self._job = 0
        self._ds = 0

    def list_instruments(self, asset_type=None, codes=None):
        return list(self.instruments)

    def calendar_bounds(self, start, end):
        return "2024-12-02", "2024-12-03"

    def completed_daily_codes(self, data_date):
        return set(self.done)

    def completed_settled_codes(self, job_type, data_date):
        return set(self.done)

    def daily_coverage(self):
        return dict(self.coverage)

    def create_dataset(self, data_type, date_from, date_to, row_count, batch_id):
        self._ds += 1
        self.datasets[self._ds] = {"type": data_type, "from": date_from, "to": date_to,
                                   "row_count": row_count, "batch": batch_id}
        return self._ds

    def start_job(self, job_type, data_date=None, batch_id="", target_code=None):
        self._job += 1
        self.jobs[self._job] = {"type": job_type, "data_date": data_date, "batch": batch_id,
                                "target": target_code, "status": "RUNNING"}
        return self._job

    def finish_job(self, job_id, status, fetched=0, inserted=0, error=None):
        self.jobs[job_id].update({"status": status, "fetched": fetched,
                                  "inserted": inserted, "error": error})

    def insert_quality_reports(self, batch_id, issues):
        self.reports.extend([(batch_id, i["rule_code"], i["severity"]) for i in issues])

    def replace_symbol_daily(self, code, bars, factors, batch_id):
        self.written[code] = {"bars": bars, "factors": factors, "batch": batch_id}
        return len(bars)

    def finish_dataset(self, dataset_id, quality_status, row_count, date_from=None, date_to=None):
        self.finished[dataset_id] = {"quality": quality_status, "row_count": row_count}


class SyncDailyTest(unittest.TestCase):
    def test_happy_path_writes_bars_and_factors(self):
        db, src = FakeDb(), FakeSource()
        stats = sync_daily(db, src, start="2024-12-01", end="2024-12-03", sleep_seconds=0,
                           log=lambda *a: None)
        self.assertEqual(stats["processed"], 1)
        self.assertEqual(stats["rows"], 2)
        self.assertEqual(stats["quality_status"], "PASS")
        self.assertEqual(db.datasets[1]["type"], "DAILY")
        bar = db.written["600000"]["bars"]
        self.assertEqual([b["trade_date"] for b in bar], ["2024-12-02", "2024-12-03"])
        self.assertEqual(bar[1]["pre_close"], 9.49)  # 常规日取上一日收盘
        self.assertEqual(bar[1]["trade_status"], "NORMAL")
        self.assertEqual(len(db.written["600000"]["factors"]), 2)
        self.assertEqual(db.finished[1]["quality"], "PASS")
        self.assertEqual(db.jobs[1]["status"], "SUCCESS")
        self.assertEqual(db.jobs[1]["target"], "600000")

    def test_high_quality_issue_rejects_batch(self):
        bad = [dict(RAW_ROWS[0], high=9.30, low=9.50)]  # high < low
        db, src = FakeDb(), FakeSource(rows=bad)
        stats = sync_daily(db, src, start="2024-12-01", end="2024-12-03", sleep_seconds=0,
                           log=lambda *a: None)
        self.assertEqual(stats["failed"], 1)
        self.assertEqual(stats["processed"], 0)
        self.assertNotIn("600000", db.written)
        self.assertEqual([r[1] for r in db.reports if r[2] == "HIGH"], ["OHLC_INVALID"])
        self.assertEqual(db.jobs[1]["status"], "FAILED")
        self.assertEqual(db.finished[1]["quality"], "FAIL")

    def test_resume_skips_completed_codes(self):
        db, src = FakeDb(done={"600000"}, coverage={"600000": "2024-12-03"}), FakeSource()
        stats = sync_daily(db, src, start="2024-12-01", end="2024-12-03", sleep_seconds=0,
                           log=lambda *a: None)
        self.assertEqual(stats["skipped"], 1)
        self.assertEqual(stats["processed"], 0)
        self.assertNotIn("600000", db.written)
        self.assertEqual(db.jobs, {})

    def test_incremental_uses_coverage_window(self):
        db = FakeDb(coverage={"600000": "2024-11-20"})
        src = FakeSource()
        stats = sync_daily(db, src, start="2024-01-01", end="2024-12-03", sleep_seconds=0,
                           incremental=True, resume=False, log=lambda *a: None)
        self.assertEqual(stats["processed"], 1)
        self.assertEqual(src.calls[0][1], "2024-10-21")  # 2024-11-20 - 30 天

    def test_source_failure_marks_job_failed_and_continues(self):
        instruments = [
            {"code": "600000", "name": "A", "market": "SSE", "asset_type": "STOCK",
             "tick_size": 0.01, "price_limit_pct": 10.0, "status": "ACTIVE"},
            {"code": "000001", "name": "B", "market": "SZSE", "asset_type": "STOCK",
             "tick_size": 0.01, "price_limit_pct": 10.0, "status": "ACTIVE"},
        ]
        db = FakeDb(instruments=instruments)
        src = FakeSource(fail_codes={"600000"})
        stats = sync_daily(db, src, start="2024-12-01", end="2024-12-03", sleep_seconds=0,
                           retries=1, log=lambda *a: None)
        self.assertEqual(stats["failed"], 1)
        self.assertEqual(stats["processed"], 1)
        self.assertIn("000001", db.written)
        self.assertEqual(db.finished[1]["quality"], "FAIL")


if __name__ == "__main__":
    unittest.main()