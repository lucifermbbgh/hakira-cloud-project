import unittest

from market_collector.normalize import infer_market, normalize_calendar, normalize_instruments


class NormalizeTest(unittest.TestCase):
    def test_calendar_links_prev_next(self):
        rows = normalize_calendar(["2026-01-05", "2026-01-02"])
        self.assertEqual([r["trade_date"] for r in rows], ["2026-01-02", "2026-01-05"])
        self.assertIsNone(rows[0]["prev_trade_date"])
        self.assertEqual(rows[0]["next_trade_date"], "2026-01-05")
        self.assertEqual(rows[1]["prev_trade_date"], "2026-01-02")

    def test_market_inference(self):
        self.assertEqual(infer_market("600000"), "SSE")
        self.assertEqual(infer_market("000001"), "SZSE")
        self.assertEqual(infer_market("510300", "ETF"), "SSE")
        self.assertEqual(infer_market("159915", "ETF"), "SZSE")

    def test_instruments_dedup_and_skip_invalid(self):
        rows = normalize_instruments([
            {"code": "600000", "name": "浦发银行"},
            {"code": "600000", "name": "浦发银行2"},
            {"code": "abc", "name": "坏代码"},
            {"code": "510300", "name": "沪深300ETF", "asset_type": "ETF"},
        ])
        self.assertEqual([r["code"] for r in rows], ["510300", "600000"])
        self.assertEqual(rows[0]["asset_type"], "ETF")


if __name__ == "__main__":
    unittest.main()
