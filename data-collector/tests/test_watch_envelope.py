import json
import unittest
from datetime import datetime, timedelta, timezone
from decimal import Decimal

from market_collector.watch.envelope import (
    announcement_envelope,
    announcement_event_id,
    canon_dec,
    canonical_json,
    content_hash,
    iso_cst,
    quote_envelope,
    quote_event_id,
)
from market_collector.watch.session import CST


def sample_quote_data():
    return {
        "code": "600000",
        "market": "SSE",
        "price": "10.9",
        "prevClose": "10.81",
        "changePct": "0.83",
        "volume": 401138,
        "volumeUnit": "LOT",
        "amount": "438503617",
        "high": "11",
        "low": "10.81",
        "limitUp": "11.89",
        "limitDown": "9.73",
        "halted": None,
        "quoteTime": "2025-12-25T14:58:00.000+08:00",
        "fetchedAt": "2025-12-25T14:58:02.000+08:00",
        "tradeDate": "2025-12-25",
        "stale": False,
        "staleReason": None,
        "isPoc": True,
        "source": "EASTMONEY_PUSH2",
    }


def sample_announcement_data():
    return {
        "announcementId": "1224905574",
        "source": "CNINFO",
        "code": "600000",
        "codes": ["600000"],
        "title": "关于收到监管警示函的公告",
        "url": "http://www.cninfo.com.cn/new/disclosure/detail?stockCode=600000&announcementId=1224905574&orgId=gssh0600000&announcementTime=1767024000000",
        "pdfUrl": "http://static.cninfo.com.cn/finalpage/2025-12-30/1224905574.PDF",
        "publishedAt": "2025-12-30T00:00:00.000+08:00",
        "publishedAtPrecision": "DATE",
        "fetchedAt": "2025-12-30T08:00:00.000+08:00",
        "contentHash": "a" * 64,
        "excerpt": None,
        "category": "REGULATORY",
        "categoryMethod": "KEYWORD_V1",
        "categoryRuleVersion": "1.0",
        "isPoc": True,
    }


class CanonDecTest(unittest.TestCase):
    def test_plain_decimal_without_trailing_zero_or_exponent(self):
        cases = {
            Decimal("10.900"): "10.9",
            Decimal("0.830"): "0.83",
            Decimal("0.000"): "0",
            Decimal("-0.00"): "0",
            Decimal("1E+3"): "1000",
            Decimal("0.0000010"): "0.000001",
            "1.2300": "1.23",
            10.9: "10.9",
            0: "0",
            123: "123",
        }
        for raw, expected in cases.items():
            with self.subTest(raw=raw):
                self.assertEqual(canon_dec(raw), expected)

    def test_missing_or_non_finite_is_none(self):
        for raw in (None, "", "   ", "-", "NaN", "nan", "nan", Decimal("NaN"),
                    Decimal("Infinity"), Decimal("-Infinity"), float("nan"),
                    float("inf"), "not-a-number"):
            with self.subTest(raw=raw):
                self.assertIsNone(canon_dec(raw))

    def test_bool_is_not_a_number(self):
        self.assertIsNone(canon_dec(True))
        self.assertIsNone(canon_dec(False))


class CanonicalJsonTest(unittest.TestCase):
    def test_sorted_compact_and_utf8(self):
        text = canonical_json({"b": 1, "a": "浦发", "nested": {"z": None, "y": [1, 2]}})
        self.assertEqual(text, '{"a":"浦发","b":1,"nested":{"y":[1,2],"z":null}}')
        self.assertEqual(canonical_json({"a": 1, "b": 2}), canonical_json({"b": 2, "a": 1}))
        self.assertEqual(json.loads(text), {"a": "浦发", "b": 1, "nested": {"y": [1, 2], "z": None}})


class EventIdTest(unittest.TestCase):
    def test_quote_event_id_is_deterministic_and_load_sensitive(self):
        data = sample_quote_data()
        event_id = quote_event_id(data)
        self.assertTrue(event_id.startswith("MQ-"))
        self.assertEqual(len(event_id), 27)
        self.assertEqual(event_id, quote_event_id(dict(data)))
        self.assertEqual(event_id[3:], event_id[3:].lower())
        for field, value in (("fetchedAt", "2025-12-25T14:58:03.000+08:00"),
                             ("price", "11.0"), ("stale", True),
                             ("staleReason", "QUOTE_TIME_OLD")):
            changed = dict(data)
            changed[field] = value
            self.assertNotEqual(event_id, quote_event_id(changed), field)

    def test_announcement_event_id_sensitive_to_code_and_fetched_at(self):
        data = sample_announcement_data()
        event_id = announcement_event_id(data)
        self.assertTrue(event_id.startswith("ANN-"))
        self.assertEqual(len(event_id), 28)
        self.assertEqual(event_id, announcement_event_id(dict(data)))
        for field, value in (("code", "000001"), ("codes", ["000001"]),
                             ("fetchedAt", "2025-12-30T09:00:00.000+08:00")):
            changed = dict(data)
            changed[field] = value
            self.assertNotEqual(event_id, announcement_event_id(changed), field)

    def test_content_hash_ignores_code_and_fetched_at_but_tracks_revision_fields(self):
        published = datetime(2025, 12, 30, 0, 0, tzinfo=CST)
        base = content_hash("1224905574", "公告标题", published, "http://static.cninfo.com.cn/a.PDF")
        self.assertEqual(len(base), 64)
        self.assertEqual(
            base,
            content_hash("1224905574", "公告标题", published,
                         "http://static.cninfo.com.cn/a.PDF"),
        )
        # signature has no code/fetchedAt arguments at all; other fields change the hash
        self.assertNotEqual(base, content_hash("1224905574", "公告标题2", published,
                                              "http://static.cninfo.com.cn/a.PDF"))
        self.assertNotEqual(base, content_hash("1224905574", "公告标题",
                                              published + timedelta(seconds=1),
                                              "http://static.cninfo.com.cn/a.PDF"))
        self.assertNotEqual(base, content_hash("1224905574", "公告标题", published,
                                              "http://static.cninfo.com.cn/b.PDF"))
        self.assertNotEqual(base, content_hash("1224905575", "公告标题", published,
                                              "http://static.cninfo.com.cn/a.PDF"))
        self.assertNotEqual(base, content_hash("1224905574", "公告标题", published, None))

    def test_iso_cst_millisecond_format(self):
        utc = datetime(2025, 12, 25, 6, 58, 0, tzinfo=timezone.utc)
        self.assertEqual(iso_cst(utc), "2025-12-25T14:58:00.000+08:00")
        naive = datetime(2025, 12, 25, 14, 58, 0)
        self.assertEqual(iso_cst(naive), "2025-12-25T14:58:00.000+08:00")
        self.assertEqual(iso_cst(datetime(2025, 12, 25, 14, 58, 0, 123000, tzinfo=CST)),
                         "2025-12-25T14:58:00.123+08:00")


class EnvelopeTest(unittest.TestCase):
    def test_quote_envelope_fields(self):
        data = sample_quote_data()
        published = datetime(2025, 12, 25, 14, 58, 2, 120000, tzinfo=CST)
        env = quote_envelope(data, published)
        self.assertEqual(env["type"], "MARKET.QUOTE_SNAPSHOT")
        self.assertEqual(env["source"], "market-collector")
        self.assertEqual(env["schemaVersion"], "1.0")
        self.assertEqual(env["subject"], "600000")
        self.assertEqual(env["occurredAt"], data["quoteTime"])
        self.assertEqual(env["publishedAt"], "2025-12-25T14:58:02.120+08:00")
        self.assertEqual(env["eventId"], quote_event_id(data))
        self.assertEqual(env["correlationId"], env["eventId"])
        self.assertIs(env["data"], data)

    def test_announcement_envelope_fields(self):
        data = sample_announcement_data()
        published = datetime(2025, 12, 30, 8, 0, 5, tzinfo=CST)
        env = announcement_envelope(data, published)
        self.assertEqual(env["type"], "ANNOUNCEMENT.PUBLISHED")
        self.assertEqual(env["subject"], "CNINFO:1224905574")
        self.assertEqual(env["occurredAt"], data["publishedAt"])
        self.assertEqual(env["eventId"], announcement_event_id(data))
        self.assertEqual(env["correlationId"], env["eventId"])
        self.assertEqual(env["source"], "market-collector")
        self.assertEqual(env["publishedAt"], "2025-12-30T08:00:05.000+08:00")


if __name__ == "__main__":
    unittest.main()
