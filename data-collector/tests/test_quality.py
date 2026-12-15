import unittest

from market_collector.quality import check_daily, summarize


def row(d="2024-12-02", o=10.0, h=10.5, l=9.8, c=10.2, v=1000, a=10200.0, pct=1.0):
    return {"trade_date": d, "open": o, "high": h, "low": l, "close": c,
            "volume": v, "amount": a, "pct_change": pct}


class QualityTest(unittest.TestCase):
    def test_clean_rows_pass(self):
        issues = check_daily([row()], factor_event_count=3)
        self.assertEqual(issues, [])
        self.assertEqual(summarize(issues), "PASS")

    def test_ohlc_invalid_is_high(self):
        issues = check_daily([row(h=9.0, l=10.0)], factor_event_count=1)
        codes = {i["rule_code"]: i["severity"] for i in issues}
        self.assertEqual(codes.get("OHLC_INVALID"), "HIGH")
        self.assertEqual(summarize(issues), "FAIL")

    def test_negative_volume_is_high(self):
        issues = check_daily([row(v=-1)], factor_event_count=1)
        self.assertIn("VOLUME_NEGATIVE", [i["rule_code"] for i in issues if i["severity"] == "HIGH"])

    def test_duplicate_and_invalid_reported(self):
        issues = check_daily([row()], invalid_rows=2, duplicate_dates=1, factor_event_count=1)
        codes = {i["rule_code"] for i in issues}
        self.assertTrue({"BAD_ROW", "DUP_DATE"} <= codes)
        self.assertEqual(summarize(issues), "FAIL")

    def test_price_jump_medium_for_stock(self):
        issues = check_daily([row(pct=16.0)], asset_type="STOCK", price_limit_pct=10.0,
                             factor_event_count=1)
        self.assertEqual(summarize(issues), "WARN")
        self.assertEqual(issues[0]["rule_code"], "PRICE_JUMP")
        # 20% 限制的创业板：16% 不触发
        issues2 = check_daily([row(pct=16.0)], asset_type="STOCK", price_limit_pct=20.0,
                              factor_event_count=1)
        self.assertEqual(issues2, [])
        # ETF 不做该规则
        issues3 = check_daily([row(pct=30.0)], asset_type="ETF", price_limit_pct=10.0,
                              factor_event_count=1)
        self.assertEqual(issues3, [])


if __name__ == "__main__":
    unittest.main()
