import unittest

from market_collector.normalize import normalize_minute_rows
from market_collector.quality import check_index, check_minute, summarize


class MinuteNormalizeTest(unittest.TestCase):
    def test_sorted_dedup_and_time_split(self):
        raw = [
            {"bar_time": "2026-12-15 14:50:00", "open": 10.0, "high": 10.1, "low": 9.9, "close": 10.0,
             "volume": 1000, "amount": 10000},
            {"bar_time": "2026-12-15 09:35:00", "open": 10.0, "high": 10.1, "low": 9.9, "close": 10.0,
             "volume": 1000, "amount": 10000},
            {"bar_time": "2026-12-15 09:35:00", "open": 10.0, "high": 10.1, "low": 9.9, "close": 10.02,
             "volume": 1200, "amount": 12000},
            {"bar_time": "bad", "open": 1, "high": 1, "low": 1, "close": 1},
        ]
        out = normalize_minute_rows(raw, 5)
        self.assertEqual([(r["trade_date"], r["bar_time"]) for r in out["rows"]],
                         [("2026-12-15", "09:35:00"), ("2026-12-15", "14:50:00")])
        self.assertEqual(out["duplicate_bars"], 1)
        self.assertEqual(out["invalid_rows"], 1)
        self.assertEqual(out["rows"][0]["close"], 10.02)
        self.assertEqual(out["rows"][0]["interval_min"], 5)
        self.assertEqual(out["rows"][1]["bar_time"], "14:50:00")

    def test_quality_rules_minute(self):
        clean = [{"trade_date": "2026-12-15", "bar_time": "09:35:00", "open": 10.0, "high": 10.1,
                  "low": 9.9, "close": 10.0, "volume": 100, "amount": 1000}]
        self.assertEqual(check_minute(clean), [])
        bad = [dict(clean[0], high=9.0, low=10.0)]
        issues = check_minute(bad)
        self.assertEqual(issues[0]["rule_code"], "OHLC_INVALID")
        self.assertEqual(issues[0]["severity"], "HIGH")
        self.assertEqual(summarize(issues), "FAIL")
        dup = check_minute(clean, invalid_rows=1, duplicate_bars=2)
        codes = {i["rule_code"] for i in dup}
        self.assertTrue({"BAD_ROW", "DUP_BAR"} <= codes)


class IndexQualityTest(unittest.TestCase):
    def test_index_rules(self):
        rows = [
            {"trade_date": "2024-12-02", "open": 3900.0, "high": 3960.0, "low": 3890.0, "close": 3940.0,
             "volume": 1000, "amount": 100000},
        ]
        self.assertEqual(check_index(rows), [])
        self.assertEqual(check_index(rows, duplicate_dates=1)[0]["rule_code"], "DUP_DATE")
        self.assertEqual(check_index(rows, invalid_rows=2)[0]["severity"], "HIGH")
        bad = [dict(rows[0], low=4000.0, high=3900.0)]
        self.assertEqual(check_index(bad)[0]["rule_code"], "OHLC_INVALID")


if __name__ == "__main__":
    unittest.main()
