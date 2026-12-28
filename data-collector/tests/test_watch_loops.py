import os
import threading
import time
import unittest
from datetime import date, datetime, timedelta, time as dt_time
from unittest.mock import Mock, patch

import daily_scheduler
from market_collector.watch import loops
from market_collector.watch.announcement_adapter import (
    AnnouncementFetchError,
    AnnouncementQueryResult,
    OrgMapCache,
)
from market_collector.watch.loops import (
    RoundOutcome,
    WatchConfig,
    WatchContext,
    announcement_loop,
    quote_loop,
    start_watch_threads,
)
from market_collector.watch.quote_adapter import QuoteFetchError
from market_collector.watch.scope import ScopeSnapshot
from market_collector.watch.session import (
    AFTER_CLOSE,
    CST,
    NON_TRADING_DAY,
    OPEN,
    UNKNOWN,
    CalendarState,
)
from market_collector.watch.state import (
    ANNOUNCEMENT_SOURCE_KEY,
    QUOTE_SOURCE_KEY,
    compute_next_state,
    published_key,
)
from tests.watch_fakes import (
    DummyThread,
    RecordingPublisher,
    ScriptedConnection,
    StateRecorder,
)

QUOTE_NOW = datetime(2026, 12, 25, 10, 0, 0, tzinfo=CST)
ANN_NOW = datetime(2026, 12, 25, 10, 0, 5, tzinfo=CST)
ANN_TIME_MS = int(datetime(2026, 12, 25, 0, 0, tzinfo=CST).timestamp() * 1000)


def cal_state(phase, *, trading=None, covered=True, at=QUOTE_NOW):
    if trading is None:
        trading = phase in (OPEN, "PRE_OPEN", "BREAK", AFTER_CLOSE)
    return CalendarState(phase, covered, trading, at)


class FakeRaw:
    def __init__(self, code, price="10.9", stale=False):
        self.code = code
        self.price = price
        self.stale = stale

    def to_data(self):
        return {
            "code": self.code, "market": "SSE", "price": self.price,
            "quoteTime": "2026-12-25T09:59:00.000+08:00",
            "fetchedAt": "2026-12-25T10:00:00.000+08:00",
            "tradeDate": "2026-12-25", "stale": self.stale,
            "staleReason": None, "isPoc": True, "source": "EASTMONEY_PUSH2",
        }


def make_scope(codes, instruments=None):
    if instruments is None:
        instruments = {}
        for code in codes:
            market = "SSE" if code.startswith(("6", "5")) else "SZSE"
            asset = "ETF" if code == "510300" else "STOCK"
            instruments[code] = {"code": code, "market": market, "asset_type": asset}
    return ScopeSnapshot(codes=list(codes), holdings=[], watch_items=[],
                         instruments=instruments)


def make_config(**overrides):
    base = dict(
        quote_poll_seconds=5, quote_request_interval_ms=250, quote_concurrency=1,
        announcement_poll_seconds=7, announcement_request_interval_ms=300,
        max_backoff_seconds=20, announcement_page_cap=2, http_timeout_seconds=1.0,
        announcement_lookback_days=7,
    )
    base.update(overrides)
    return WatchConfig(**base)


def no_http(*args, **kwargs):
    raise AssertionError("unexpected real HTTP call in unit test")


def make_context(cfg, publisher, now_fn, sleeps, *, org_cache=None, connect=None):
    return WatchContext(
        config=cfg, publisher=publisher,
        connect=connect or (lambda: ScriptedConnection()),
        now=now_fn, sleep=sleeps.append, http_get=no_http, http_post=no_http,
        org_cache=org_cache,
    )


def ann_item(**overrides):
    item = {
        "announcementId": "1224905574",
        "secCode": "600000",
        "announcementTitle": "关于收到监管警示函的公告",
        "announcementTime": ANN_TIME_MS,
        "adjunctUrl": "finalpage/2026-12-25/1224905574.PDF",
        "orgId": "gssh0600000",
        "announcementTypeName": "",
        "announcementContent": "",
    }
    item.update(overrides)
    return item


def empty_query(**kwargs):
    return AnnouncementQueryResult(items=[], pages_fetched=1, total_announcements=0,
                                   truncated=False)


class WatchConfigTest(unittest.TestCase):
    def test_defaults_match_design(self):
        cfg = WatchConfig.from_env({})
        self.assertTrue(cfg.watch_enabled)
        self.assertTrue(cfg.quote_enabled)
        self.assertTrue(cfg.announcement_enabled)
        self.assertEqual(cfg.quote_poll_seconds, 60)
        self.assertEqual(cfg.quote_request_interval_ms, 500)
        self.assertEqual(cfg.quote_concurrency, 8)
        self.assertEqual(cfg.quote_stale_after_seconds, 300)
        self.assertEqual(cfg.announcement_poll_seconds, 600)
        self.assertEqual(cfg.announcement_request_interval_ms, 1000)
        self.assertEqual(cfg.announcement_window_start, dt_time(7, 0))
        self.assertEqual(cfg.announcement_window_end, dt_time(23, 30))
        self.assertEqual(cfg.announcement_lookback_days, 7)
        self.assertEqual(cfg.announcement_page_cap, 5)
        self.assertEqual(cfg.max_backoff_seconds, 1800)
        self.assertEqual(cfg.http_timeout_seconds, 10.0)
        self.assertEqual(cfg.kafka_bootstrap_servers, "kafka:9092")
        self.assertEqual(cfg.quote_source, "EASTMONEY_PUSH2")

    def test_env_overrides_all_design_variables(self):
        env = {
            "KAFKA_BOOTSTRAP_SERVERS": "kafka:9092",
            "WATCH_ENABLED": "0",
            "WATCH_QUOTE_ENABLED": "0",
            "WATCH_ANNOUNCEMENT_ENABLED": "true",
            "WATCH_QUOTE_POLL_SECONDS": "15",
            "WATCH_QUOTE_REQUEST_INTERVAL_MS": "100",
            "WATCH_QUOTE_CONCURRENCY": "4",
            "MARKET_QUOTE_STALE_AFTER_SECONDS": "120",
            "WATCH_ANNOUNCEMENT_POLL_SECONDS": "300",
            "WATCH_ANNOUNCEMENT_REQUEST_INTERVAL_MS": "200",
            "WATCH_ANNOUNCEMENT_WINDOW_START": "07:15",
            "WATCH_ANNOUNCEMENT_WINDOW_END": "22:45",
            "WATCH_ANNOUNCEMENT_LOOKBACK_DAYS": "3",
            "WATCH_ANNOUNCEMENT_PAGE_CAP": "2",
            "WATCH_HTTP_TIMEOUT_SECONDS": "7.5",
            "WATCH_MAX_BACKOFF_SECONDS": "900",
            "WATCH_QUOTE_SOURCE": "EASTMONEY_PUSH2",
        }
        cfg = WatchConfig.from_env(env)
        self.assertFalse(cfg.watch_enabled)
        self.assertFalse(cfg.quote_enabled)
        self.assertTrue(cfg.announcement_enabled)
        self.assertEqual(cfg.quote_poll_seconds, 15)
        self.assertEqual(cfg.quote_request_interval_ms, 100)
        self.assertEqual(cfg.quote_concurrency, 4)
        self.assertEqual(cfg.quote_stale_after_seconds, 120)
        self.assertEqual(cfg.announcement_poll_seconds, 300)
        self.assertEqual(cfg.announcement_request_interval_ms, 200)
        self.assertEqual(cfg.announcement_window_start, dt_time(7, 15))
        self.assertEqual(cfg.announcement_window_end, dt_time(22, 45))
        self.assertEqual(cfg.announcement_lookback_days, 3)
        self.assertEqual(cfg.announcement_page_cap, 2)
        self.assertEqual(cfg.http_timeout_seconds, 7.5)
        self.assertEqual(cfg.max_backoff_seconds, 900)

    def test_invalid_values_fail_fast(self):
        bad_envs = [
            {"WATCH_QUOTE_POLL_SECONDS": "0"},
            {"WATCH_QUOTE_POLL_SECONDS": "abc"},
            {"WATCH_QUOTE_CONCURRENCY": "0"},
            {"WATCH_QUOTE_CONCURRENCY": "33"},
            {"WATCH_ANNOUNCEMENT_WINDOW_START": "25:00"},
            {"WATCH_ANNOUNCEMENT_WINDOW_END": "07:99"},
            {"WATCH_ANNOUNCEMENT_WINDOW_START": "nope"},
            {"WATCH_HTTP_TIMEOUT_SECONDS": "0"},
            {"WATCH_ANNOUNCEMENT_PAGE_CAP": "0"},
            {"WATCH_QUOTE_SOURCE": "SINA"},
        ]
        for env in bad_envs:
            with self.subTest(env=env):
                with self.assertRaises(ValueError):
                    WatchConfig.from_env(env)


class QuoteLoopTest(unittest.TestCase):
    def setUp(self):
        self.cfg = make_config()
        self.now = QUOTE_NOW
        self.sleeps = []
        self.publisher = RecordingPublisher()
        self.recorder = StateRecorder()
        self.ctx = make_context(self.cfg, self.publisher, lambda: self.now, self.sleeps)
        self.scope = make_scope(["000001", "600000"])

    def run_round(self, cal=None, scope=None, fetch=None, *, max_rounds=1, record=True):
        cal = cal or cal_state(OPEN)
        scope = scope if scope is not None else self.scope
        patches = [
            patch.object(loops, "calendar_state", return_value=cal),
            patch.object(loops, "load_scope", return_value=scope),
            patch.object(loops, "load_state", side_effect=self.recorder.load_state),
            patch.object(loops, "record_round", side_effect=self.recorder.record_round),
        ]
        if fetch is not None:
            patches.append(patch.object(loops, "fetch_quote", side_effect=fetch))
        for p in patches:
            p.start()
            self.addCleanup(p.stop)
        quote_loop(self.ctx, max_rounds=max_rounds)

    def test_after_close_skips_fetch_state_without_attempt(self):
        with patch.object(loops, "calendar_state", return_value=cal_state(AFTER_CLOSE)), \
             patch.object(loops, "load_scope", side_effect=AssertionError("no scope")), \
             patch.object(loops, "load_state", side_effect=AssertionError("no state")), \
             patch.object(loops, "record_round", side_effect=AssertionError("no record")), \
             patch.object(loops, "fetch_quote", side_effect=AssertionError("no fetch")):
            quote_loop(self.ctx, max_rounds=1)
        self.assertEqual(self.publisher.published, [])
        self.assertEqual(self.sleeps, [])
        self.assertEqual(self.recorder.calls, [])

    def test_unknown_calendar_records_calendar_unknown_and_skips(self):
        with patch.object(loops, "calendar_state", return_value=cal_state(UNKNOWN, trading=False, covered=False)), \
             patch.object(loops, "mark_calendar_unknown") as mark, \
             patch.object(loops, "load_scope", side_effect=AssertionError("no scope")), \
             patch.object(loops, "fetch_quote", side_effect=AssertionError("no fetch")):
            quote_loop(self.ctx, max_rounds=1)
        self.assertEqual(mark.call_count, 1)
        self.assertEqual(mark.call_args.kwargs["source_key"], QUOTE_SOURCE_KEY)
        self.assertEqual(self.publisher.published, [])

    def test_open_round_success_publishes_both_codes_and_meta(self):
        calls = []
        def fetch(code, market, **kwargs):
            calls.append((code, market, kwargs))
            return FakeRaw(code, price=None if code == "000001" else "10.9",
                           stale=(code == "600000"))
        self.run_round(fetch=fetch)
        self.assertEqual([c[0] for c in calls], ["000001", "600000"])
        self.assertEqual([c[1] for c in calls], ["SZSE", "SSE"])
        for _, _, kwargs in calls:
            self.assertEqual(kwargs["phase"], OPEN)
            self.assertEqual(kwargs["stale_after_seconds"], self.cfg.quote_stale_after_seconds)
            self.assertEqual(kwargs["timeout_seconds"], 1.0)
            self.assertIs(kwargs["http_get"], self.ctx.http_get)
            self.assertIs(kwargs["now_fn"], self.ctx.now)
        self.assertEqual(len(self.publisher.published), 2)
        topics = [p[0] for p in self.publisher.published]
        keys = [p[1] for p in self.publisher.published]
        self.assertEqual(topics, ["market-quote", "market-quote"])
        self.assertEqual(keys, ["000001", "600000"])
        env0 = self.publisher.published[0][2]
        self.assertEqual(env0["type"], "MARKET.QUOTE_SNAPSHOT")
        self.assertEqual(env0["subject"], "000001")
        self.assertEqual(env0["data"]["code"], "000001")
        self.assertTrue(env0["eventId"].startswith("MQ-"))
        self.assertEqual(env0["correlationId"], env0["eventId"])
        self.assertEqual(env0["occurredAt"], env0["data"]["quoteTime"])
        self.assertEqual(env0["publishedAt"], "2026-12-25T10:00:00.000+08:00")
        self.assertEqual(self.sleeps, [0.25])  # interval only between codes
        self.assertEqual(len(self.recorder.calls), 1)
        call = self.recorder.calls[0]
        self.assertTrue(call["success"])
        self.assertIsNone(call["error_code"])
        meta = call["meta"]
        self.assertEqual(meta["codesRequested"], 2)
        self.assertEqual(meta["codesOk"], 2)
        self.assertEqual(meta["codesFailed"], 0)
        self.assertEqual(meta["published"], 2)
        self.assertEqual(meta["noPriceCodes"], 1)
        self.assertEqual(meta["staleQuotes"], 1)
        self.assertEqual(self.recorder.state["consecutive_failures"], 0)
        self.assertEqual(self.recorder.state["last_error_code"], None)

    def test_wait_between_rounds_is_poll_seconds_after_success(self):
        fetch = lambda code, market, **kwargs: FakeRaw(code)
        self.run_round(fetch=fetch, max_rounds=2)
        self.assertEqual(self.sleeps, [0.25, 5, 0.25])
        self.assertEqual(len(self.recorder.calls), 2)
        self.assertEqual(len(self.publisher.published), 4)

    def test_concurrent_120_codes_uses_8_workers_and_keeps_publish_order(self):
        cfg = make_config(quote_concurrency=8, quote_request_interval_ms=0, quote_poll_seconds=5)
        self.ctx = make_context(cfg, self.publisher, lambda: self.now, self.sleeps)
        self.scope = make_scope([f"{600000 + i:06d}" for i in range(120)])
        guard = threading.Lock()
        active = 0
        peak = 0
        def fetch(code, market, **kwargs):
            nonlocal active, peak
            with guard:
                active += 1
                peak = max(peak, active)
            time.sleep(0.01)
            with guard:
                active -= 1
            return FakeRaw(code)
        started = time.monotonic()
        self.run_round(fetch=fetch)
        elapsed = time.monotonic() - started
        self.assertEqual(peak, 8)
        self.assertLess(elapsed, 5)
        self.assertEqual(len(self.publisher.published), 120)
        self.assertEqual([p[1] for p in self.publisher.published], self.scope.codes)
        call = self.recorder.calls[0]
        self.assertTrue(call["success"])
        self.assertEqual(call["meta"]["codesOk"], 120)
        self.assertEqual(call["meta"]["quoteConcurrency"], 8)

    def test_concurrent_success_wait_is_round_elapsed_subtracted_from_60s_budget(self):
        self.cfg = make_config(quote_concurrency=2, quote_request_interval_ms=0, quote_poll_seconds=5)
        self.ctx = make_context(self.cfg, self.publisher, lambda: self.now, self.sleeps)
        self.run_round(fetch=lambda code, market, **kwargs: FakeRaw(code), max_rounds=2)
        self.assertEqual(len(self.sleeps), 1)
        self.assertGreater(self.sleeps[0], 4.5)
        self.assertLessEqual(self.sleeps[0], 5)
        self.assertEqual(len(self.publisher.published), 4)

    def test_partial_failure_publishes_other_code_and_uses_first_error(self):
        def fetch(code, market, **kwargs):
            if code == "000001":
                raise QuoteFetchError("HTTP_500", "boom")
            return FakeRaw(code)
        self.run_round(fetch=fetch)
        self.assertEqual([p[1] for p in self.publisher.published], ["600000"])
        call = self.recorder.calls[0]
        self.assertFalse(call["success"])
        self.assertEqual(call["error_code"], "HTTP_500")
        self.assertEqual(call["meta"]["codesOk"], 1)
        self.assertEqual(call["meta"]["codesFailed"], 1)
        self.assertEqual(call["meta"]["published"], 1)
        self.assertIn("000001", call["error_message"])
        self.assertEqual(self.recorder.state["consecutive_failures"], 1)
        self.assertEqual(self.recorder.state["last_error_code"], "HTTP_500")

    def test_failure_backoff_uses_consecutive_failures_base_and_cap(self):
        self.recorder.state = {"consecutive_failures": 1}  # previous round failed once
        def fetch(code, market, **kwargs):
            raise QuoteFetchError("RATE_LIMITED", "429")
        cal = cal_state(OPEN)
        with patch.object(loops, "calendar_state", return_value=cal), \
             patch.object(loops, "load_scope", return_value=make_scope(["600000"])), \
             patch.object(loops, "load_state", side_effect=self.recorder.load_state), \
             patch.object(loops, "record_round", side_effect=self.recorder.record_round), \
             patch.object(loops, "fetch_quote", side_effect=fetch):
            outcome = loops._quote_round(self.ctx, ScriptedConnection(), QUOTE_NOW)
        self.assertEqual(self.recorder.state["consecutive_failures"], 2)
        self.assertEqual(outcome.wait_seconds, 10)  # 5 * 2^(2-1)
        self.assertFalse(outcome.success)
        self.assertEqual(outcome.error_code, "RATE_LIMITED")
        self.assertEqual(outcome.meta["codesFailed"], 1)
        # cap at 300s when n huge
        self.recorder.state = {"consecutive_failures": 99}
        with patch.object(loops, "calendar_state", return_value=cal), \
             patch.object(loops, "load_scope", return_value=make_scope(["600000"])), \
             patch.object(loops, "load_state", side_effect=self.recorder.load_state), \
             patch.object(loops, "record_round", side_effect=self.recorder.record_round), \
             patch.object(loops, "fetch_quote", side_effect=fetch):
            outcome = loops._quote_round(self.ctx, ScriptedConnection(), QUOTE_NOW)
        self.assertEqual(outcome.wait_seconds, 300)

    def test_kafka_failure_marks_KAFKA_SEND_FAILED_and_stops_round(self):
        self.publisher = RecordingPublisher(fail_on=lambda topic, key, payload: True)
        self.ctx.publisher = self.publisher
        fetch = Mock(side_effect=lambda code, market, **kw: FakeRaw(code))
        self.run_round(fetch=fetch)
        self.assertEqual(fetch.call_count, 2)  # pre-fetched batch; publish failure stops publishing only
        call = self.recorder.calls[0]
        self.assertFalse(call["success"])
        self.assertEqual(call["error_code"], "KAFKA_SEND_FAILED")
        self.assertEqual(call["meta"]["published"], 0)
        self.assertEqual(call["meta"]["codesOk"], 0)
        self.assertEqual(call["meta"]["codesFailed"], 2)

    def test_unsupported_market_counts_error_without_http(self):
        scope = make_scope(["830001"], {"830001": {"code": "830001", "market": "BSE",
                                                         "asset_type": "STOCK"}})
        # Real fetch_quote is used here: secid_for must raise MARKET_UNSUPPORTED before HTTP.
        self.run_round(scope=scope)
        call = self.recorder.calls[0]
        self.assertFalse(call["success"])
        self.assertEqual(call["error_code"], "MARKET_UNSUPPORTED")
        self.assertEqual(call["meta"]["codesFailed"], 1)
        self.assertEqual(self.publisher.published, [])

    def test_full_round_only_writes_source_state_table(self):
        def handler(sql, params):
            s = sql
            if "MAX(trade_date)" in s:
                return [{"max_trade_date": date(2026, 12, 25)}]
            if "SELECT is_open" in s:
                return [{"is_open": 1}]
            if "FROM trade_position" in s:
                return []
            if "FROM market_watch_item" in s:
                return [{"code": "600000", "enabled": 1}]
            if "FROM market_instrument" in s:
                return [{"code": "600000", "name": "浦发银行", "market": "SSE",
                         "asset_type": "STOCK", "status": "ACTIVE"}]
            if "FROM market_data_source_state" in s:
                return []
            if "INSERT INTO market_data_source_state" in s:
                return []
            raise AssertionError("unexpected SQL: " + s)
        conn = ScriptedConnection(handler=handler)
        with patch.object(loops, "fetch_quote",
                          side_effect=lambda code, market, **kw: FakeRaw(code)):
            outcome = loops._quote_round(self.ctx, conn, QUOTE_NOW)
        self.assertTrue(outcome.success)
        self.assertEqual(len(self.publisher.published), 1)
        writes = [sql for sql, _ in conn.executed
                  if sql.lstrip().upper().startswith(("INSERT", "UPDATE", "DELETE"))]
        self.assertEqual(len(writes), 1)
        self.assertIn("market_data_source_state", writes[0])
        for other in ("trade_position", "market_watch_item", "market_instrument",
                      "market_quote_snapshot", "announcement_event"):
            self.assertNotIn(other, writes[0])
        self.assertEqual(conn.committed, 1)
        self.assertEqual(self.recorder.calls, [])

    def test_unexpected_round_exception_is_logged_and_loop_continues(self):

        outcomes = [RuntimeError("boom"), RoundOutcome(True, True, 5)]
        with patch.object(loops, "_quote_round", side_effect=outcomes) as run, \
             patch.object(loops, "logger") as logger:
            quote_loop(self.ctx, max_rounds=2)
        self.assertEqual(run.call_count, 2)
        self.assertEqual(self.sleeps, [5])  # sleeps after the failed round only
        self.assertTrue(logger.exception.called)


class AnnouncementLoopTest(unittest.TestCase):
    def setUp(self):
        self.cfg = make_config()
        self.now = ANN_NOW
        self.sleeps = []
        self.publisher = RecordingPublisher()
        self.recorder = StateRecorder()
        self.cache = OrgMapCache()
        self.cache.set_map({"600000": "gssh0600000", "000001": "gssz0000001"},
                           day=ANN_NOW.date())
        self.ctx = make_context(self.cfg, self.publisher, lambda: self.now, self.sleeps,
                                org_cache=self.cache)
        self.scope = make_scope(["600000"])

    def run_round(self, cal=None, scope=None, query=None, *, max_rounds=1):
        cal = cal or cal_state(OPEN)
        scope = scope if scope is not None else self.scope
        with patch.object(loops, "calendar_state", return_value=cal), \
             patch.object(loops, "load_scope", return_value=scope), \
             patch.object(loops, "load_state", side_effect=self.recorder.load_state), \
             patch.object(loops, "record_round", side_effect=self.recorder.record_round), \
             patch.object(loops, "query_code_announcements", side_effect=query or empty_query):
            announcement_loop(self.ctx, max_rounds=max_rounds)

    def test_outside_window_and_non_trading_day_skip_without_state(self):
        cases = [
            (datetime(2026, 12, 25, 6, 59, 59, tzinfo=CST), cal_state(OPEN, at=ANN_NOW)),
            (datetime(2026, 12, 25, 23, 30, 1, tzinfo=CST), cal_state(OPEN, at=ANN_NOW)),
            (ANN_NOW, cal_state(NON_TRADING_DAY, trading=False, at=ANN_NOW)),
        ]
        for now, cal in cases:
            with self.subTest(now=now, cal=cal.phase):
                self.ctx.now = lambda now=now: now
                with patch.object(loops, "calendar_state", return_value=cal), \
                     patch.object(loops, "load_scope", side_effect=AssertionError), \
                     patch.object(loops, "load_state", side_effect=AssertionError), \
                     patch.object(loops, "record_round", side_effect=AssertionError), \
                     patch.object(loops, "query_code_announcements", side_effect=AssertionError):
                    announcement_loop(self.ctx, max_rounds=1)
        self.assertEqual(self.recorder.calls, [])
        self.assertEqual(self.publisher.published, [])

    def test_unknown_calendar_records_reason_and_skips(self):
        with patch.object(loops, "calendar_state", return_value=cal_state(UNKNOWN, trading=False, covered=False)), \
             patch.object(loops, "mark_calendar_unknown") as mark, \
             patch.object(loops, "load_scope", side_effect=AssertionError), \
             patch.object(loops, "query_code_announcements", side_effect=AssertionError):
            announcement_loop(self.ctx, max_rounds=1)
        self.assertEqual(mark.call_count, 1)
        self.assertEqual(mark.call_args.kwargs["source_key"], ANNOUNCEMENT_SOURCE_KEY)

    def test_in_window_success_publishes_envelope_and_persists_cursor(self):
        queries = []
        def query(http_post, **kwargs):
            queries.append(kwargs)
            return AnnouncementQueryResult(items=[ann_item()], pages_fetched=1,
                                           total_announcements=1, truncated=False)
        self.run_round(query=query)
        self.assertEqual(len(queries), 1)
        q = queries[0]
        self.assertEqual(q["code"], "600000")
        self.assertEqual(q["org_id"], "gssh0600000")
        self.assertEqual(str(q["start_date"]), "2026-12-18")
        self.assertEqual(str(q["end_date"]), "2026-12-25")
        self.assertEqual(q["page_cap"], 2)
        self.assertEqual(q["timeout_seconds"], 1.0)
        self.assertEqual(q["request_interval_seconds"], 0.3)
        self.assertEqual(len(self.publisher.published), 1)
        topic, key, env = self.publisher.published[0]
        self.assertEqual(topic, "announcement-events")
        self.assertEqual(key, "1224905574")
        self.assertEqual(env["type"], "ANNOUNCEMENT.PUBLISHED")
        self.assertEqual(env["subject"], "CNINFO:1224905574")
        self.assertTrue(env["eventId"].startswith("ANN-"))
        self.assertEqual(env["data"]["code"], "600000")
        self.assertEqual(env["data"]["codes"], ["600000"])
        self.assertEqual(env["occurredAt"], "2026-12-25T00:00:00.000+08:00")
        self.assertEqual(env["publishedAt"], "2026-12-25T10:00:05.000+08:00")
        self.assertEqual(len(env["data"]["contentHash"]), 64)
        call = self.recorder.calls[0]
        self.assertTrue(call["success"])
        self.assertIsNone(call["error_code"])
        meta = call["meta"]
        self.assertEqual(meta["codesRequested"], 1)
        self.assertEqual(meta["codesOk"], 1)
        self.assertEqual(meta["codesFailed"], 0)
        self.assertEqual(meta["announcementsFetched"], 1)
        self.assertEqual(meta["announcementsPublished"], 1)
        self.assertEqual(meta["announcementsSkipped"], 0)
        self.assertEqual(meta["uncoveredCodes"], [])
        self.assertFalse(meta["truncated"])
        self.assertFalse(meta["noCoveredCodes"])
        key = published_key("1224905574", "600000", env["data"]["contentHash"])
        self.assertEqual(call["cursor"]["published"], [key])
        self.assertEqual(self.recorder.state["cursor_json"]["published"], [key])
        self.assertEqual(self.sleeps, [])

    def test_second_round_cursor_suppresses_republish_and_uses_overlapped_window(self):
        queries = []
        def query(http_post, **kwargs):
            queries.append(kwargs)
            return AnnouncementQueryResult(items=[ann_item()], pages_fetched=1,
                                           total_announcements=1, truncated=False)
        self.run_round(query=query, max_rounds=2)
        self.assertEqual(len(queries), 2)
        self.assertEqual(str(queries[0]["start_date"]), "2026-12-18")
        self.assertEqual(str(queries[1]["start_date"]), "2026-12-24")  # last_success - 1d
        self.assertEqual(len(self.publisher.published), 1)
        self.assertEqual(len(self.recorder.calls), 2)
        second = self.recorder.calls[1]
        self.assertTrue(second["success"])
        self.assertEqual(second["meta"]["announcementsFetched"], 1)
        self.assertEqual(second["meta"]["announcementsPublished"], 0)
        self.assertEqual(second["meta"]["announcementsSkipped"], 1)
        self.assertEqual(second["meta"]["skippedAlreadyPublished"], 1)
        self.assertEqual(self.sleeps, [7])  # announcement poll seconds

    def test_two_codes_same_announcement_publish_with_per_code_cursor_keys(self):
        self.scope = make_scope(["000001", "600000"])
        self.ctx.org_cache = OrgMapCache()
        self.ctx.org_cache.set_map({"600000": "gssh0600000", "000001": "gssz0000001"},
                                   day=ANN_NOW.date())
        def query(http_post, **kwargs):
            code = kwargs["code"]
            org = "gssh0600000" if code == "600000" else "gssz0000001"
            return AnnouncementQueryResult(items=[ann_item(secCode=code, orgId=org)],
                                           pages_fetched=1, total_announcements=1,
                                           truncated=False)
        self.run_round(query=query)
        self.assertEqual([p[1] for p in self.publisher.published],
                         ["1224905574", "1224905574"])
        self.assertEqual([p[2]["data"]["code"] for p in self.publisher.published],
                         ["000001", "600000"])
        hashes = [p[2]["data"]["contentHash"] for p in self.publisher.published]
        self.assertEqual(hashes[0], hashes[1])  # contentHash excludes code
        self.assertEqual(len(set(hashes)), 1)
        keys = [published_key("1224905574", "000001", hashes[0]),
                published_key("1224905574", "600000", hashes[1])]
        self.assertEqual(self.recorder.calls[0]["cursor"]["published"], keys)
        self.assertEqual(self.recorder.calls[0]["meta"]["announcementsPublished"], 2)
        self.assertEqual(self.sleeps, [0.3])  # between codes only

    def test_uncovered_codes_listed_and_only_covered_queried(self):
        self.scope = make_scope(["510300", "600000", "600009"])
        queried = []
        def query(http_post, **kwargs):
            queried.append(kwargs["code"])
            return empty_query()
        self.run_round(query=query)
        self.assertEqual(queried, ["600000"])
        meta = self.recorder.calls[0]["meta"]
        self.assertEqual(meta["uncoveredCodes"], ["510300", "600009"])
        self.assertEqual(meta["codesRequested"], 1)
        self.assertEqual(meta["codesOk"], 1)
        self.assertFalse(meta["noCoveredCodes"])

    def test_no_covered_codes_is_success_without_org_fetch_or_query(self):
        self.scope = make_scope(["510300"])
        class BoomCache:
            def get_map(self, *args, **kwargs):
                raise AssertionError("org map should not be fetched")
        self.ctx.org_cache = BoomCache()
        self.run_round(query=lambda *a, **k: (_ for _ in ()).throw(AssertionError("no query")))
        call = self.recorder.calls[0]
        self.assertTrue(call["success"])
        self.assertEqual(call["meta"]["noCoveredCodes"], True)
        self.assertEqual(call["meta"]["codesRequested"], 0)
        self.assertEqual(call["meta"]["uncoveredCodes"], ["510300"])
        self.assertEqual(call["meta"]["announcementsPublished"], 0)
        self.assertEqual(self.publisher.published, [])

    def test_org_map_unavailable_fails_round_without_query(self):
        self.ctx.org_cache = OrgMapCache()
        with patch.object(loops, "fetch_org_map",
                          side_effect=AnnouncementFetchError("ORG_MAP_UNAVAILABLE", "down")):
            self.run_round(query=lambda *a, **k: (_ for _ in ()).throw(AssertionError("no query")))
        call = self.recorder.calls[0]
        self.assertFalse(call["success"])
        self.assertEqual(call["error_code"], "ORG_MAP_UNAVAILABLE")
        self.assertEqual(self.publisher.published, [])
        self.assertEqual(self.recorder.state["consecutive_failures"], 1)

    def test_partial_failure_continues_other_code_and_reports_partial_failure(self):
        self.scope = make_scope(["000001", "600000"])
        def query(http_post, **kwargs):
            if kwargs["code"] == "000001":
                raise AnnouncementFetchError("HTTP_500", "boom")
            return AnnouncementQueryResult(items=[ann_item()], pages_fetched=1,
                                           total_announcements=1, truncated=False)
        self.run_round(query=query)
        call = self.recorder.calls[0]
        self.assertFalse(call["success"])
        self.assertEqual(call["error_code"], "PARTIAL_FAILURE")
        self.assertEqual(call["meta"]["codesOk"], 1)
        self.assertEqual(call["meta"]["codesFailed"], 1)
        self.assertEqual(call["meta"]["announcementsPublished"], 1)
        self.assertEqual(len(self.publisher.published), 1)
        self.assertEqual(self.recorder.state["consecutive_failures"], 1)

    def test_failure_backoff_base_and_max_backoff(self):
        self.recorder.state = {"consecutive_failures": 1}
        self.scope = make_scope(["600000"])
        def query(http_post, **kwargs):
            raise AnnouncementFetchError("HTTP_500", "boom")
        with patch.object(loops, "calendar_state", return_value=cal_state(OPEN)), \
             patch.object(loops, "load_scope", return_value=self.scope), \
             patch.object(loops, "load_state", side_effect=self.recorder.load_state), \
             patch.object(loops, "record_round", side_effect=self.recorder.record_round), \
             patch.object(loops, "query_code_announcements", side_effect=query):
            outcome = loops._announcement_round(self.ctx, ScriptedConnection(), ANN_NOW)
        self.assertEqual(self.recorder.state["consecutive_failures"], 2)
        self.assertEqual(outcome.wait_seconds, 14)  # 7 * 2^(2-1)
        self.assertEqual(outcome.error_code, "HTTP_500")  # all codes failed -> specific
        self.recorder.state = {"consecutive_failures": 99}
        with patch.object(loops, "calendar_state", return_value=cal_state(OPEN)), \
             patch.object(loops, "load_scope", return_value=self.scope), \
             patch.object(loops, "load_state", side_effect=self.recorder.load_state), \
             patch.object(loops, "record_round", side_effect=self.recorder.record_round), \
             patch.object(loops, "query_code_announcements", side_effect=query):
            outcome = loops._announcement_round(self.ctx, ScriptedConnection(), ANN_NOW)
        self.assertEqual(outcome.wait_seconds, 20)  # capped by max_backoff_seconds

    def test_truncated_page_is_round_failure_and_not_silent(self):
        def query(http_post, **kwargs):
            return AnnouncementQueryResult(items=[], pages_fetched=2,
                                           total_announcements=200, truncated=True)
        self.run_round(query=query)
        call = self.recorder.calls[0]
        self.assertFalse(call["success"])
        self.assertEqual(call["error_code"], "TRUNCATED")
        self.assertTrue(call["meta"]["truncated"])
        self.assertEqual(call["meta"]["codesFailed"], 1)

    def test_future_announcement_time_is_skipped_and_round_failed(self):
        future_ms = int((ANN_NOW + timedelta(seconds=61)).timestamp() * 1000)
        def query(http_post, **kwargs):
            return AnnouncementQueryResult(items=[ann_item(announcementTime=future_ms)],
                                           pages_fetched=1, total_announcements=1,
                                           truncated=False)
        self.run_round(query=query)
        call = self.recorder.calls[0]
        self.assertFalse(call["success"])
        self.assertEqual(call["error_code"], "ANNOUNCEMENT_TIME_FUTURE")
        self.assertEqual(call["meta"]["announcementsPublished"], 0)
        self.assertEqual(call["meta"]["skippedFuture"], 1)
        self.assertEqual(self.publisher.published, [])

    def test_publish_failure_reports_kafka_send_failed_without_cursor_key(self):
        self.publisher = RecordingPublisher(fail_on=lambda topic, key, payload: True)
        self.ctx.publisher = self.publisher
        def query(http_post, **kwargs):
            return AnnouncementQueryResult(items=[ann_item()], pages_fetched=1,
                                           total_announcements=1, truncated=False)
        self.run_round(query=query)
        call = self.recorder.calls[0]
        self.assertFalse(call["success"])
        self.assertEqual(call["error_code"], "KAFKA_SEND_FAILED")
        self.assertEqual(call["meta"]["announcementsPublished"], 0)
        self.assertEqual(call["cursor"].get("published", []), [])

    def test_announcement_loop_round_exception_does_not_kill_thread(self):
        outcomes = [RuntimeError("boom"), RoundOutcome(True, True, 7)]
        with patch.object(loops, "_announcement_round", side_effect=outcomes) as run, \
             patch.object(loops, "logger") as logger:
            announcement_loop(self.ctx, max_rounds=2)
        self.assertEqual(run.call_count, 2)
        self.assertEqual(self.sleeps, [7])
        self.assertTrue(logger.exception.called)


class WatchThreadStartTest(unittest.TestCase):
    def test_watch_disabled_starts_nothing(self):
        created = []
        def factory(**kwargs):
            created.append(DummyThread(**kwargs))
            return created[-1]
        threads = start_watch_threads(WatchConfig(watch_enabled=False), thread_factory=factory)
        self.assertEqual(threads, [])
        self.assertEqual(created, [])

    def test_starts_two_named_daemon_threads_with_distinct_contexts(self):
        created = []
        def factory(**kwargs):
            thread = DummyThread(**kwargs)
            created.append(thread)
            return thread
        cfg = make_config()
        threads = start_watch_threads(cfg, thread_factory=factory)
        self.assertEqual(len(threads), 2)
        self.assertEqual([t.name for t in threads], ["watch-quote", "watch-announce"])
        self.assertTrue(all(t.daemon for t in threads))
        self.assertTrue(all(t.started for t in threads))
        targets = [t.kwargs["target"] for t in threads]
        self.assertIs(targets[0], loops._thread_entry)
        loop_fns = [t.kwargs["args"][0] for t in threads]
        self.assertIs(loop_fns[0], quote_loop)
        self.assertIs(loop_fns[1], announcement_loop)
        ctxs = [t.kwargs["args"][1] for t in threads]
        self.assertIsNot(ctxs[0], ctxs[1])
        for ctx in ctxs:
            self.assertIs(ctx.config, cfg)
            self.assertIsNone(ctx.publisher)  # lazy publisher, created inside the thread

    def test_per_source_enable_flags(self):
        def factory(**kwargs):
            return DummyThread(**kwargs)
        threads = start_watch_threads(make_config(quote_enabled=False), thread_factory=factory)
        self.assertEqual([t.name for t in threads], ["watch-announce"])
        threads = start_watch_threads(make_config(announcement_enabled=False),
                                      thread_factory=factory)
        self.assertEqual([t.name for t in threads], ["watch-quote"])


class DailySchedulerWatchTest(unittest.TestCase):
    def test_maybe_start_watch_disabled_skips_import_and_threads(self):
        with patch.dict(os.environ, {"WATCH_ENABLED": "0"}, clear=False):
            with patch.object(loops, "start_watch_threads") as start:
                daily_scheduler.maybe_start_watch()
        start.assert_not_called()

    def test_maybe_start_watch_enabled_starts_threads_with_env_config(self):
        cfg = make_config()
        fake_thread = DummyThread(name="watch-quote")
        with patch.dict(os.environ, {"WATCH_ENABLED": "1"}, clear=False):
            with patch.object(loops.WatchConfig, "from_env", return_value=cfg) as from_env, \
                 patch.object(loops, "start_watch_threads", return_value=[fake_thread]) as start:
                daily_scheduler.maybe_start_watch()
        from_env.assert_called_once_with()
        start.assert_called_once_with(cfg)

    def test_maybe_start_watch_failure_does_not_raise(self):
        with patch.dict(os.environ, {"WATCH_ENABLED": "1"}, clear=False):
            with patch.object(loops, "start_watch_threads", side_effect=RuntimeError("boom")):
                daily_scheduler.maybe_start_watch()  # must not raise


if __name__ == "__main__":
    unittest.main()
