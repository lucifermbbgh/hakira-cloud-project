import unittest
from decimal import Decimal

from market_collector.normalize import (
    apply_daily_context, infer_market, normalize_calendar, normalize_daily_rows,
    normalize_instruments, price_limit_for, tick_size_for,
)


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

    def test_instruments_limit_and_tick(self):
        rows = normalize_instruments([
            {"code": "600000", "name": "浦发银行"},
            {"code": "300750", "name": "宁德时代"},
            {"code": "688981", "name": "中芯国际"},
            {"code": "600001", "name": "ST某某"},
            {"code": "510300", "name": "沪深300ETF", "asset_type": "ETF"},
        ])
        by_code = {r["code"]: r for r in rows}
        self.assertEqual(by_code["600000"]["price_limit_pct"], Decimal("10.00"))
        self.assertEqual(by_code["300750"]["price_limit_pct"], Decimal("20.00"))
        self.assertEqual(by_code["688981"]["price_limit_pct"], Decimal("20.00"))
        self.assertEqual(by_code["600001"]["price_limit_pct"], Decimal("5.00"))
        self.assertEqual(by_code["510300"]["price_limit_pct"], Decimal("10.00"))
        self.assertEqual(by_code["510300"]["tick_size"], Decimal("0.001"))
        self.assertEqual(by_code["600000"]["tick_size"], Decimal("0.01"))
        self.assertEqual(price_limit_for("300001", "某公司", "STOCK"), Decimal("20.00"))
        self.assertEqual(tick_size_for("STOCK"), Decimal("0.01"))


class DailyNormalizeTest(unittest.TestCase):
    RAW = [
        {"date": "2024-12-03", "open": 9.46, "high": 9.65, "low": 9.41, "close": 9.65,
         "volume": 41926400, "amount": 400570471.0, "turnover_rate": 0.1428},
        {"date": "2024-12-02", "open": 9.45, "high": 9.50, "low": 9.37, "close": 9.49,
         "volume": 46604260, "amount": 440070881.0, "turnover_rate": 0.1588},
        {"date": "2024-12-02", "open": 9.46, "high": 9.51, "low": 9.38, "close": 9.50,
         "volume": 46604261, "amount": 440070882.0, "turnover_rate": 0.1588},
        {"date": "bad-date", "open": 1, "high": 1, "low": 1, "close": 1},
        {"date": "2024-12-04", "open": None, "high": 1, "low": 1, "close": 1},
    ]

    def test_sorted_dedup_and_invalid_count(self):
        out = normalize_daily_rows(self.RAW)
        self.assertEqual([r["trade_date"] for r in out["rows"]], ["2024-12-02", "2024-12-03"])
        self.assertEqual(out["duplicate_dates"], 1)
        self.assertEqual(out["invalid_rows"], 2)
        # 保留同一日期最后一条
        self.assertEqual(out["rows"][0]["close"], 9.50)
        self.assertEqual(out["rows"][0]["volume"], 46604261)
        self.assertEqual(out["rows"][1]["turnover_rate"], 0.1428)

    def test_suspended_placeholder_row_removed(self):
        out = normalize_daily_rows([
            {"date": "2024-11-05", "open": 11.5, "high": 11.8, "low": 11.4, "close": 11.7,
             "volume": 100, "amount": 1170},
            {"date": "2024-11-06", "open": 0, "high": 0, "low": 0, "close": 11.7,
             "volume": 0, "amount": None},
        ])
        self.assertEqual([r["trade_date"] for r in out["rows"]], ["2024-11-05"])
        self.assertEqual(out["suspended_rows"], 1)

    def test_pre_close_and_limit_up_without_events(self):
        data = normalize_daily_rows([
            {"date": "2024-12-02", "open": 10.0, "high": 11.0, "low": 10.0, "close": 11.0,
             "volume": 100, "amount": 1100},
            {"date": "2024-12-03", "open": 11.0, "high": 11.0, "low": 10.5, "close": 11.0,
             "volume": 100, "amount": 1100},
        ])["rows"]
        rows = apply_daily_context(data, [], "STOCK", 10.0, 0.01)
        # 2024-12-03：close 11.00 == round(11.00*1.1,2)? 前收 11.00 -> 涨停 12.10，不触发
        self.assertEqual(rows[1]["pre_close"], 11.0)
        self.assertEqual(rows[1]["trade_status"], "NORMAL")

        data2 = normalize_daily_rows([
            {"date": "2024-12-02", "open": 10.0, "high": 11.0, "low": 10.0, "close": 11.0,
             "volume": 100, "amount": 1100},
            {"date": "2024-12-03", "open": 12.1, "high": 12.1, "low": 12.1, "close": 12.1,
             "volume": 100, "amount": 1210},
        ])["rows"]
        rows2 = apply_daily_context(data2, [], "STOCK", 10.0, 0.01)
        self.assertEqual(rows2[1]["trade_status"], "LIMIT_UP")
        self.assertAlmostEqual(rows2[1]["pct_change"], 10.0, places=2)

    def test_stock_ex_date_factor_adjusts_pre_close(self):
        data = normalize_daily_rows([
            {"date": "2024-07-17", "open": 9.0, "high": 9.1, "low": 8.9, "close": 9.04,
             "volume": 100, "amount": 904},
            {"date": "2024-07-18", "open": 8.8, "high": 8.9, "low": 8.7, "close": 8.77,
             "volume": 100, "amount": 877},
        ])["rows"]
        events = [
            {"trade_date": "2023-07-21", "factor": 15.0, "cum_dividend": None},
            {"trade_date": "2024-07-18", "factor": 16.0, "cum_dividend": None},
        ]
        rows = apply_daily_context(data, events, "STOCK", 10.0, 0.01)
        # 9.04 * 15/16 = 8.475
        self.assertAlmostEqual(rows[1]["pre_close"], 8.475, places=3)

    def test_etf_dividend_additive_pre_close(self):
        data = normalize_daily_rows([
            {"date": "2024-01-17", "open": 4.2, "high": 4.25, "low": 4.18, "close": 4.2,
             "volume": 100, "amount": 420},
            {"date": "2024-01-18", "open": 4.1, "high": 4.15, "low": 4.09, "close": 4.13,
             "volume": 100, "amount": 413},
        ])["rows"]
        events = [
            {"trade_date": "2023-01-16", "factor": 1.0, "cum_dividend": 0.6},
            {"trade_date": "2024-01-18", "factor": 1.0, "cum_dividend": 0.669},
        ]
        rows = apply_daily_context(data, events, "ETF", 10.0, 0.001)
        # 4.2 - (0.669 - 0.600) = 4.131
        self.assertAlmostEqual(rows[1]["pre_close"], 4.131, places=3)


if __name__ == "__main__":
    unittest.main()
