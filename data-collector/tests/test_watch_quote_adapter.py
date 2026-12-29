import json
import unittest
from copy import deepcopy
from datetime import datetime, timedelta

from market_collector.watch.http import HttpConnectionError, HttpTimeoutError
from market_collector.watch.quote_adapter import (
    QUOTE_FIELDS,
    QuoteFetchError,
    QuoteRaw,
    build_params,
    compute_stale,
    fetch_quote,
    fetch_quote_json,
    parse_quote_epoch,
    parse_quote_payload,
    secid_for,
)
from market_collector.watch.session import CST

FETCHED_AT = datetime(2025, 12, 25, 14, 58, 2, tzinfo=CST)
QUOTE_TS = 1766645880  # 2025-12-25 14:58:00 +08:00

# Representative Eastmoney push2 stock/get response fixture (synthetic, no network).
PUSH2_FIXTURE = {
    "rc": 0,
    "rt": 4,
    "svr": 181669095,
    "lt": 1,
    "full": 1,
    "data": {
        "f43": 10.9,
        "f44": 11.0,
        "f45": 10.81,
        "f46": 10.85,
        "f47": 401138,
        "f48": 438503617.0,
        "f50": 0.95,
        "f51": 11.89,
        "f52": 9.73,
        "f57": "600000",
        "f58": "浦发银行",
        "f60": 10.81,
        "f86": QUOTE_TS,
        "f168": 0.0,
        "f169": 0.09,
        "f170": 0.83,
        "f124": 1766645882,
    },
}


def payload_with(**data_overrides):
    payload = deepcopy(PUSH2_FIXTURE)
    payload["data"].update(data_overrides)
    return payload


def parse(payload=..., **kwargs):
    opts = dict(code="600000", market="SSE", fetched_at=FETCHED_AT, phase="OPEN")
    opts.update(kwargs)
    body = PUSH2_FIXTURE if payload is ... else payload
    return parse_quote_payload(body, **opts)


class QuoteMappingTest(unittest.TestCase):
    def test_fixture_maps_all_canonical_fields(self):
        raw = parse()
        self.assertIsInstance(raw, QuoteRaw)
        self.assertEqual(raw.code, "600000")
        self.assertEqual(raw.market, "SSE")
        self.assertEqual(raw.price, "10.9")
        self.assertEqual(raw.prev_close, "10.81")
        self.assertEqual(raw.change_pct, "0.83")
        self.assertEqual(raw.high, "11")
        self.assertEqual(raw.low, "10.81")
        self.assertEqual(raw.volume, 401138)
        self.assertEqual(raw.volume_unit, "LOT")
        self.assertEqual(raw.amount, "438503617")
        self.assertEqual(raw.limit_up, "11.89")
        self.assertEqual(raw.limit_down, "9.73")
        self.assertIsNone(raw.halted)
        self.assertEqual(raw.quote_time, datetime(2025, 12, 25, 14, 58, tzinfo=CST))
        self.assertEqual(raw.fetched_at, FETCHED_AT)
        self.assertEqual(raw.trade_date, "2025-12-25")
        self.assertFalse(raw.stale)
        self.assertIsNone(raw.stale_reason)
        self.assertTrue(raw.is_poc)
        self.assertEqual(raw.source, "EASTMONEY_PUSH2")
        data = raw.to_data()
        self.assertEqual(data["quoteTime"], "2025-12-25T14:58:00.000+08:00")
        self.assertEqual(data["fetchedAt"], "2025-12-25T14:58:02.000+08:00")
        self.assertEqual(data["tradeDate"], "2025-12-25")
        self.assertIsNone(data["halted"])
        self.assertEqual(data["source"], "EASTMONEY_PUSH2")
        self.assertTrue(data["isPoc"])
        self.assertEqual(data["volumeUnit"], "LOT")
        self.assertEqual(set(data), {
            "code", "market", "price", "prevClose", "changePct", "volume",
            "volumeUnit", "amount", "high", "low", "limitUp", "limitDown",
            "halted", "quoteTime", "fetchedAt", "tradeDate", "stale",
            "staleReason", "isPoc", "source",
        })
        # no sentiment / target price / forecast fields were invented
        for key in data:
            self.assertNotIn("sentiment", key.lower())
            self.assertNotIn("target", key.lower())
            self.assertNotIn("forecast", key.lower())

    def test_secid_uses_instrument_market_not_code_prefix(self):
        self.assertEqual(secid_for("SSE", "600000"), "1.600000")
        self.assertEqual(secid_for("SZSE", "000001"), "0.000001")
        # 510300 is an SSE ETF: prefix must come from market_instrument.market
        self.assertEqual(secid_for("SSE", "510300"), "1.510300")
        self.assertEqual(secid_for("SZSE", "600000"), "0.600000")
        for market in ("", None, "BSE", "HKEX"):
            with self.subTest(market=market):
                with self.assertRaises(QuoteFetchError) as cm:
                    secid_for(market, "830001")
                self.assertEqual(cm.exception.code, "MARKET_UNSUPPORTED")

    def test_request_params_have_fltt_2_and_all_fields(self):
        params = build_params("1.600000")
        self.assertEqual(params["secid"], "1.600000")
        self.assertEqual(params["fltt"], "2")
        self.assertEqual(params["invt"], "2")
        self.assertEqual(params["fields"], QUOTE_FIELDS)
        for field in ("f43", "f44", "f45", "f46", "f47", "f48", "f50", "f51", "f52",
                      "f57", "f58", "f60", "f86", "f169", "f170", "f168", "f124"):
            self.assertIn(field, QUOTE_FIELDS.split(","))

    def test_f86_seconds_and_millisecond_tolerance(self):
        expected = datetime(2025, 12, 25, 14, 58, tzinfo=CST)
        self.assertEqual(parse_quote_epoch(QUOTE_TS), expected)
        self.assertEqual(parse_quote_epoch(QUOTE_TS * 1000), expected)
        self.assertEqual(parse_quote_epoch(str(QUOTE_TS)), expected)
        self.assertEqual(parse_quote_epoch(str(QUOTE_TS * 1000)), expected)
        self.assertEqual(parse_quote_epoch(float(QUOTE_TS)), expected)
        for bad in (None, "", "-", 0, -1, "NaN", "abc", True):
            with self.subTest(bad=bad):
                self.assertIsNone(parse_quote_epoch(bad))
        raw = parse(payload_with(f86=QUOTE_TS * 1000))
        self.assertEqual(raw.quote_time, expected)

    def test_dash_nan_and_empty_fields_become_null_but_still_publishable(self):
        raw = parse(payload_with(f43="-", f60="NaN", f170="", f51="-", f52=None,
                                 f44="-", f45="NaN", f48="-", f47="-"))
        self.assertIsNone(raw.price)
        self.assertIsNone(raw.prev_close)
        self.assertIsNone(raw.change_pct)
        self.assertIsNone(raw.limit_up)
        self.assertIsNone(raw.limit_down)
        self.assertIsNone(raw.high)
        self.assertIsNone(raw.low)
        self.assertIsNone(raw.amount)
        self.assertIsNone(raw.volume)
        self.assertEqual(raw.quote_time, datetime(2025, 12, 25, 14, 58, tzinfo=CST))
        data = raw.to_data()
        self.assertIsNone(data["price"])  # never fabricated as 0
        self.assertEqual(data["volumeUnit"], "LOT")

    def test_explicit_zero_price_is_null_not_zero(self):
        raw = parse(payload_with(f43=0, f60=0))
        self.assertIsNone(raw.price)
        self.assertIsNone(raw.prev_close)
        # zero change percent is a real value and must stay "0"
        raw_flat = parse(payload_with(f170=0))
        self.assertEqual(raw_flat.change_pct, "0")

    def test_rc_string_zero_is_accepted(self):
        payload = payload_with()
        payload["rc"] = "0"
        self.assertEqual(parse(payload).code, "600000")


class QuoteErrorTest(unittest.TestCase):
    def assertCode(self, code, payload=None, **kwargs):
        with self.assertRaises(QuoteFetchError) as cm:
            parse(payload, **kwargs)
        self.assertEqual(cm.exception.code, code)

    def test_rc_nonzero_and_empty_data_are_errors(self):
        self.assertCode("NO_DATA", payload_with() | {"rc": -1, "data": None})
        self.assertCode("RATE_LIMITED", payload_with() | {"rc": 0, "data": None})
        self.assertCode("RATE_LIMITED", payload_with() | {"rc": 0, "data": {}})
        self.assertCode("RATE_LIMITED", {"rc": 0})

    def test_code_mismatch(self):
        self.assertCode("CODE_MISMATCH", payload_with(f57="000001"))
        self.assertCode("CODE_MISMATCH", payload_with(f57=None))

    def test_quote_time_missing(self):
        for bad in (None, "-", 0, -5, ""):
            with self.subTest(bad=bad):
                self.assertCode("QUOTE_TIME_MISSING", payload_with(f86=bad))

    def test_quote_time_future_over_60s_rejected_and_60s_allowed(self):
        plus60 = int((FETCHED_AT + timedelta(seconds=60)).timestamp())
        plus61 = int((FETCHED_AT + timedelta(seconds=61)).timestamp())
        self.assertEqual(parse(payload_with(f86=plus60)).quote_time, FETCHED_AT + timedelta(seconds=60))
        self.assertCode("QUOTE_TIME_FUTURE", payload_with(f86=plus61))

    def test_non_dict_payload_is_parse_error(self):
        for bad in ([], "x", 1, None):
            with self.subTest(bad=bad):
                self.assertCode("PARSE_ERROR", bad)


class QuoteStaleTest(unittest.TestCase):
    def test_open_299_not_stale_300_not_stale_301_stale(self):
        cases = [(299, False), (300, False), (301, True)]
        for age, expected in cases:
            with self.subTest(age=age):
                quote = FETCHED_AT - timedelta(seconds=age)
                stale, reason = compute_stale(quote, FETCHED_AT, "OPEN", 300)
                self.assertEqual(stale, expected)
                self.assertEqual(reason, "QUOTE_TIME_OLD" if expected else None)
                raw = parse(payload_with(f86=int(quote.timestamp())))
                self.assertEqual(raw.stale, expected)
                self.assertEqual(raw.stale_reason, "QUOTE_TIME_OLD" if expected else None)

    def test_previous_day_is_prev_trading_day_before_age_check(self):
        quote = datetime(2025, 12, 24, 15, 0, tzinfo=CST)
        fetched = datetime(2025, 12, 25, 9, 31, tzinfo=CST)
        stale, reason = compute_stale(quote, fetched, "OPEN", 300)
        self.assertTrue(stale)
        self.assertEqual(reason, "PREV_TRADING_DAY")
        raw = parse(payload_with(f86=int(quote.timestamp())), fetched_at=fetched)
        self.assertTrue(raw.stale)
        self.assertEqual(raw.stale_reason, "PREV_TRADING_DAY")
        self.assertEqual(raw.trade_date, "2025-12-24")

    def test_non_open_phase_never_marks_stale(self):
        old_quote = datetime(2025, 12, 24, 15, 0, tzinfo=CST)
        for phase in ("PRE_OPEN", "BREAK", "AFTER_CLOSE", "NON_TRADING_DAY"):
            with self.subTest(phase=phase):
                stale, reason = compute_stale(old_quote, FETCHED_AT, phase, 300)
                self.assertFalse(stale)
                self.assertIsNone(reason)
                raw = parse(payload_with(f86=int(old_quote.timestamp())), phase=phase)
                self.assertFalse(raw.stale)
                self.assertIsNone(raw.stale_reason)

    def test_slightly_future_quote_within_tolerance_is_not_stale(self):
        raw = parse(payload_with(f86=int((FETCHED_AT + timedelta(seconds=30)).timestamp())))
        self.assertFalse(raw.stale)
        self.assertEqual(raw.quote_time, FETCHED_AT + timedelta(seconds=30))


class QuoteHttpTest(unittest.TestCase):
    def setUp(self):
        self.calls = []
        self.body = json.dumps(PUSH2_FIXTURE).encode("utf-8")

    def getter(self, status=200, body=None):
        body = self.body if body is None else body
        def get(url, *, params=None, headers=None, timeout=None):
            self.calls.append({"url": url, "params": params, "headers": headers, "timeout": timeout})
            return status, body
        return get

    def test_fetch_quote_uses_push2_get_and_fetches_at_after_response(self):
        raw = fetch_quote("600000", "SSE", phase="OPEN", stale_after_seconds=300,
                          timeout_seconds=10, http_get=self.getter(),
                          now_fn=lambda: FETCHED_AT)
        self.assertEqual(raw.fetched_at, FETCHED_AT)
        self.assertEqual(raw.price, "10.9")
        self.assertEqual(len(self.calls), 1)
        call = self.calls[0]
        self.assertEqual(call["url"], "https://push2.eastmoney.com/api/qt/stock/get")
        self.assertEqual(call["params"]["secid"], "1.600000")
        self.assertEqual(call["params"]["fltt"], "2")
        self.assertEqual(call["params"]["invt"], "2")
        self.assertEqual(call["timeout"], 10)
        self.assertIn("hakira-cloud-project/PHASE3-04-POC", call["headers"]["User-Agent"])

    def test_fetches_tencent_fallback_when_eastmoney_transport_fails(self):
        fields = [""] * 55
        values = {0: "1", 1: "浦发银行", 2: "600000", 3: "10.9", 4: "10.81", 5: "10.85",
                  6: "401138", 30: "20251225145800", 32: "0.83", 33: "11.0", 34: "10.81",
                  37: "43850", 47: "11.89", 48: "9.73"}
        for i, v in values.items():
            fields[i] = v
        tencent = ('v_sh600000="' + "~".join(fields) + '";\n').encode("gbk")
        calls = []

        def get(url, *, params=None, headers=None, timeout=None):
            calls.append(url)
            if "push2.eastmoney.com" in url:
                return 503, b"{"
            return 200, tencent

        raw = fetch_quote("600000", "SSE", phase="OPEN", stale_after_seconds=300,
                          timeout_seconds=10, http_get=get, now_fn=lambda: FETCHED_AT)
        self.assertEqual(len(calls), 2)
        self.assertIn("push2.eastmoney.com", calls[0])
        self.assertEqual(calls[1], "https://qt.gtimg.cn/q=sh600000")
        self.assertEqual(raw.source, "TENCENT_QT")
        self.assertEqual(raw.price, "10.9")
        self.assertEqual(raw.prev_close, "10.81")
        self.assertEqual(raw.change_pct, "0.83")
        self.assertEqual(raw.high, "11")
        self.assertEqual(raw.low, "10.81")
        self.assertEqual(raw.volume, 401138)
        self.assertEqual(raw.amount, "438500000")
        self.assertEqual(raw.limit_up, "11.89")
        self.assertEqual(raw.limit_down, "9.73")
        self.assertEqual(raw.quote_time, datetime(2025, 12, 25, 14, 58, tzinfo=CST))
        self.assertFalse(raw.stale)
        self.assertEqual(raw.to_data()["source"], "TENCENT_QT")

    def test_both_sources_fail_returns_quote_error_with_both_codes(self):
        def get(url, *, params=None, headers=None, timeout=None):
            return 503, b"{"
        with self.assertRaises(QuoteFetchError) as cm:
            fetch_quote("600000", "SSE", phase="OPEN", http_get=get, now_fn=lambda: FETCHED_AT)
        self.assertEqual(cm.exception.code, "HTTP_503")
        self.assertIn("eastmoney=HTTP_503", str(cm.exception))
        self.assertIn("tencent=HTTP_503", str(cm.exception))

    def test_unsupported_market_fails_before_any_http_call(self):
        with self.assertRaises(QuoteFetchError) as cm:
            fetch_quote("830001", "BSE", phase="OPEN", http_get=self.getter(),
                        now_fn=lambda: FETCHED_AT)
        self.assertEqual(cm.exception.code, "MARKET_UNSUPPORTED")
        self.assertEqual(self.calls, [])

    def test_http_status_and_transport_classification(self):
        with self.assertRaises(QuoteFetchError) as cm:
            fetch_quote_json("600000", "SSE", http_get=self.getter(429, b"{}"))
        self.assertEqual(cm.exception.code, "RATE_LIMITED")
        with self.assertRaises(QuoteFetchError) as cm:
            fetch_quote_json("600000", "SSE", http_get=self.getter(503, b"{}"))
        self.assertEqual(cm.exception.code, "HTTP_503")
        for exc, expected in ((HttpTimeoutError("t"), "HTTP_TIMEOUT"),
                              (TimeoutError("t"), "HTTP_TIMEOUT"),
                              (HttpConnectionError("c"), "HTTP_ERROR"),
                              (OSError("c"), "HTTP_ERROR")):
            def boom(url, *, params=None, headers=None, timeout=None, exc=exc):
                raise exc
            with self.subTest(exc=type(exc).__name__):
                with self.assertRaises(QuoteFetchError) as cm:
                    fetch_quote_json("600000", "SSE", http_get=boom)
                self.assertEqual(cm.exception.code, expected)

    def test_non_json_or_non_object_is_parse_error(self):
        for body in (b"not-json", b"[1,2]", b"null"):
            with self.subTest(body=body):
                with self.assertRaises(QuoteFetchError) as cm:
                    fetch_quote_json("600000", "SSE", http_get=self.getter(200, body))
                self.assertEqual(cm.exception.code, "PARSE_ERROR")


if __name__ == "__main__":
    unittest.main()
