import json
import unittest

from market_collector.source import parse_hfq_js


class ParseHfqTest(unittest.TestCase):
    def test_stock_events_sorted_and_base_removed(self):
        text = ('var sh600000hfq=' + json.dumps({"total": 3, "data": [
            {"d": "2025-07-16", "f": "16.6070491973801000"},
            {"d": "2024-07-18", "f": "16.1182559331356000"},
            {"d": "1900-01-01", "f": "1.0000000000000000"},
        ]}) + '/* tail comment */')
        events = parse_hfq_js(text)
        self.assertEqual([e["date"] for e in events], ["2024-07-18", "2025-07-16"])
        self.assertAlmostEqual(events[0]["factor"], 16.1182559331356)
        self.assertIsNone(events[0]["cum_dividend"])

    def test_etf_events_with_cum_dividend(self):
        text = 'var sh510300hfq=' + json.dumps({"total": 2, "data": [
            {"d": "2025-06-18", "f": "1", "s": "1.0", "u": "0.7570000000000000"},
            {"d": "2024-01-18", "f": "1", "s": "1.0", "u": "0.6690000000000000"},
        ]}) + '/* x */'
        events = parse_hfq_js(text)
        self.assertEqual([e["date"] for e in events], ["2024-01-18", "2025-06-18"])
        self.assertEqual(events[1]["factor"], 1.0)
        self.assertAlmostEqual(events[1]["cum_dividend"], 0.757)

    def test_bad_payload_raises(self):
        with self.assertRaises(ValueError):
            parse_hfq_js("not a valid payload")
        with self.assertRaises(Exception):
            parse_hfq_js('var xhfq={"data":[broken, /*' + '*/')


if __name__ == "__main__":
    unittest.main()
