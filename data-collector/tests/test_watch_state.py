import json
import unittest
from datetime import datetime, timedelta

from market_collector.watch import state as st
from market_collector.watch.session import CST
from tests.watch_fakes import ScriptedConnection

NOW = datetime(2026, 12, 25, 10, 0, 0, tzinfo=CST)


def plain(dt):
    return dt.astimezone(CST).replace(tzinfo=None)


def db_row(state):
    row = dict(state)
    for key in ("last_ok_meta_json", "cursor_json"):
        value = row.get(key)
        row[key] = None if value is None else json.dumps(value, ensure_ascii=False)
    row["updated_at"] = datetime(2026, 12, 25, 9, 0)
    return row


class StateTransitionTest(unittest.TestCase):
    def test_success_clears_failures_and_stamps_times(self):
        state = st.compute_next_state(
            None, source_key=st.QUOTE_SOURCE_KEY, success=True, now=NOW,
            meta={"codesRequested": 1}, cursor={"published": ["k"]},
        )
        self.assertEqual(state["source_key"], "EASTMONEY_PUSH2_QUOTE")
        self.assertEqual(state["scope_key"], "WATCH")
        self.assertEqual(state["last_attempt_at"], plain(NOW))
        self.assertEqual(state["last_success_at"], plain(NOW))
        self.assertEqual(state["consecutive_failures"], 0)
        self.assertEqual(state["degraded"], 0)
        self.assertIsNone(state["degraded_since"])
        self.assertIsNone(state["last_error_code"])
        self.assertIsNone(state["last_error_msg"])
        self.assertEqual(state["last_ok_meta_json"], {"codesRequested": 1})
        self.assertEqual(state["cursor_json"], {"published": ["k"]})

    def test_failures_1_2_no_degrade_3rd_degrades_and_keeps_since(self):
        prev = st.compute_next_state(
            None, source_key=st.QUOTE_SOURCE_KEY, success=True, now=NOW,
            meta={"ok": True}, cursor={"published": ["k"]},
        )
        f1 = st.compute_next_state(
            prev, source_key=st.QUOTE_SOURCE_KEY, success=False,
            now=NOW + timedelta(minutes=1), meta={"ignored": True},
            error_code="HTTP_500", error_message="x" * 600,
        )
        self.assertEqual(f1["consecutive_failures"], 1)
        self.assertEqual(f1["degraded"], 0)
        self.assertIsNone(f1["degraded_since"])
        self.assertEqual(f1["last_success_at"], plain(NOW))
        self.assertEqual(f1["last_ok_meta_json"], {"ok": True})
        self.assertEqual(f1["cursor_json"], {"published": ["k"]})
        self.assertEqual(f1["last_error_code"], "HTTP_500")
        self.assertEqual(len(f1["last_error_msg"]), 500)
        self.assertEqual(f1["last_attempt_at"], plain(NOW + timedelta(minutes=1)))

        f2 = st.compute_next_state(f1, source_key=st.QUOTE_SOURCE_KEY, success=False,
                                   now=NOW + timedelta(minutes=2), error_code="HTTP_500")
        self.assertEqual(f2["consecutive_failures"], 2)
        self.assertEqual(f2["degraded"], 0)
        self.assertIsNone(f2["degraded_since"])

        t3 = NOW + timedelta(minutes=3)
        f3 = st.compute_next_state(f2, source_key=st.QUOTE_SOURCE_KEY, success=False,
                                   now=t3, error_code="HTTP_500")
        self.assertEqual(f3["consecutive_failures"], 3)
        self.assertEqual(f3["degraded"], 1)
        self.assertEqual(f3["degraded_since"], plain(t3))

        f4 = st.compute_next_state(f3, source_key=st.QUOTE_SOURCE_KEY, success=False,
                                   now=NOW + timedelta(minutes=4), error_code="HTTP_500")
        self.assertEqual(f4["consecutive_failures"], 4)
        self.assertEqual(f4["degraded"], 1)
        self.assertEqual(f4["degraded_since"], plain(t3))
        self.assertEqual(f4["last_success_at"], plain(NOW))
        self.assertEqual(f4["last_ok_meta_json"], {"ok": True})

    def test_success_after_degraded_recovers_everything(self):
        prev = st.compute_next_state(None, source_key=st.QUOTE_SOURCE_KEY, success=True,
                                     now=NOW, meta={"m": 1})
        for i in range(1, 4):
            prev = st.compute_next_state(prev, source_key=st.QUOTE_SOURCE_KEY, success=False,
                                         now=NOW + timedelta(minutes=i), error_code="RATE_LIMITED")
        self.assertEqual(prev["degraded"], 1)
        t_ok = NOW + timedelta(minutes=10)
        ok = st.compute_next_state(prev, source_key=st.QUOTE_SOURCE_KEY, success=True,
                                   now=t_ok, meta={"m": 2})
        self.assertEqual(ok["consecutive_failures"], 0)
        self.assertEqual(ok["degraded"], 0)
        self.assertIsNone(ok["degraded_since"])
        self.assertIsNone(ok["last_error_code"])
        self.assertIsNone(ok["last_error_msg"])
        self.assertEqual(ok["last_success_at"], plain(t_ok))
        self.assertEqual(ok["last_ok_meta_json"], {"m": 2})
        self.assertEqual(ok["last_attempt_at"], plain(t_ok))

    def test_failure_may_persist_merged_cursor_after_partial_publish(self):
        prev = st.compute_next_state(None, source_key=st.ANNOUNCEMENT_SOURCE_KEY, success=True,
                                     now=NOW, cursor={"published": ["a"]})
        merged = st.with_published(prev["cursor_json"], ["b"])
        f1 = st.compute_next_state(prev, source_key=st.ANNOUNCEMENT_SOURCE_KEY, success=False,
                                   now=NOW + timedelta(minutes=1), error_code="PARTIAL_FAILURE",
                                   cursor=merged)
        self.assertEqual(f1["cursor_json"]["published"], ["a", "b"])
        self.assertEqual(f1["consecutive_failures"], 1)

    def test_error_message_defaults_and_internal_error_code(self):
        f = st.compute_next_state(None, source_key=st.QUOTE_SOURCE_KEY, success=False,
                                  now=NOW, error_code=None, error_message=None)
        self.assertEqual(f["last_error_code"], "INTERNAL_ERROR")
        self.assertEqual(f["last_error_msg"], "INTERNAL_ERROR")
        f2 = st.compute_next_state(None, source_key=st.QUOTE_SOURCE_KEY, success=False,
                                   now=NOW, error_code="NO_DATA", error_message="")
        self.assertEqual(f2["last_error_code"], "NO_DATA")
        self.assertEqual(f2["last_error_msg"], "NO_DATA")

    def test_calendar_unknown_skip_preserves_counters_and_success(self):
        prev = st.compute_next_state(None, source_key=st.QUOTE_SOURCE_KEY, success=True,
                                     now=NOW, meta={"ok": 1}, cursor={"published": ["a"]})
        skipped = st.compute_skipped_state(prev, source_key=st.QUOTE_SOURCE_KEY,
                                           error_message="calendar not covered")
        self.assertEqual(skipped["last_error_code"], "CALENDAR_UNKNOWN")
        self.assertEqual(skipped["last_error_msg"], "calendar not covered")
        self.assertEqual(skipped["consecutive_failures"], 0)
        self.assertEqual(skipped["degraded"], 0)
        self.assertEqual(skipped["last_attempt_at"], prev["last_attempt_at"])
        self.assertEqual(skipped["last_success_at"], prev["last_success_at"])
        self.assertEqual(skipped["last_ok_meta_json"], {"ok": 1})
        self.assertEqual(skipped["cursor_json"], {"published": ["a"]})
        fresh = st.compute_skipped_state(None, source_key=st.ANNOUNCEMENT_SOURCE_KEY)
        self.assertEqual(fresh["consecutive_failures"], 0)
        self.assertIsNone(fresh["last_attempt_at"])
        self.assertEqual(fresh["last_error_code"], "CALENDAR_UNKNOWN")

    def test_backoff_seconds_exponential_and_capped(self):
        self.assertEqual(st.backoff_seconds(60, 1, 300), 60)
        self.assertEqual(st.backoff_seconds(60, 2, 300), 120)
        self.assertEqual(st.backoff_seconds(60, 3, 300), 240)
        self.assertEqual(st.backoff_seconds(60, 4, 300), 300)
        self.assertEqual(st.backoff_seconds(60, 10, 300), 300)
        self.assertEqual(st.backoff_seconds(600, 1, 1800), 600)
        self.assertEqual(st.backoff_seconds(600, 2, 1800), 1200)
        self.assertEqual(st.backoff_seconds(600, 3, 1800), 1800)
        self.assertEqual(st.backoff_seconds(600, 0, 1800), 600)


class StateDbTest(unittest.TestCase):
    def test_upsert_only_targets_source_state_with_serialized_json(self):
        conn = ScriptedConnection(results=[[]])
        state = st.compute_next_state(None, source_key=st.QUOTE_SOURCE_KEY, success=True,
                                      now=NOW, meta={"codesRequested": 2},
                                      cursor={"published": ["x"]})
        st.upsert_state(conn, state)
        self.assertEqual(conn.committed, 1)
        sql, params = conn.executed[0]
        self.assertIn("INSERT INTO market_data_source_state", sql)
        self.assertIn("ON DUPLICATE KEY UPDATE", sql)
        for other in ("trade_position", "market_quote_snapshot", "announcement_event",
                      "realtime_alert", "market_watch_item"):
            self.assertNotIn(other, sql)
        self.assertEqual(len(params), 11)
        self.assertEqual(params[0], "EASTMONEY_PUSH2_QUOTE")
        self.assertEqual(params[1], "WATCH")
        self.assertEqual(params[4], 0)
        self.assertEqual(params[5], 0)
        self.assertEqual(json.loads(params[9]), {"codesRequested": 2})
        self.assertEqual(json.loads(params[10]), {"published": ["x"]})

    def test_load_state_decodes_json_columns_and_returns_none_when_missing(self):
        state = st.compute_next_state(None, source_key=st.QUOTE_SOURCE_KEY, success=True,
                                      now=NOW, meta={"m": 1}, cursor={"published": ["x"]})
        row = db_row(state)
        conn = ScriptedConnection(results=[[row]])
        loaded = st.load_state(conn, st.QUOTE_SOURCE_KEY)
        self.assertEqual(loaded["last_ok_meta_json"], {"m": 1})
        self.assertEqual(loaded["cursor_json"], {"published": ["x"]})
        self.assertEqual(loaded["consecutive_failures"], 0)
        conn_empty = ScriptedConnection(results=[[]])
        self.assertIsNone(st.load_state(conn_empty, st.QUOTE_SOURCE_KEY))

    def test_record_round_loads_computes_and_upserts(self):
        stored = {}
        executed = []
        def handler(sql, params):
            executed.append((sql, params))
            if sql.lstrip().upper().startswith("SELECT"):
                return [db_row(stored)] if stored else []
            if "INSERT INTO market_data_source_state" in sql:
                stored.update({
                    "source_key": params[0], "scope_key": params[1],
                    "last_attempt_at": params[2], "last_success_at": params[3],
                    "consecutive_failures": params[4], "degraded": params[5],
                    "degraded_since": params[6], "last_error_code": params[7],
                    "last_error_msg": params[8],
                    "last_ok_meta_json": json.loads(params[9]) if params[9] else None,
                    "cursor_json": json.loads(params[10]) if params[10] else None,
                })
                return []
            raise AssertionError(sql)
        conn = ScriptedConnection(handler=handler)
        result = st.record_round(conn, source_key=st.QUOTE_SOURCE_KEY, success=True,
                                 now=NOW, meta={"codesRequested": 0})
        self.assertEqual(result["consecutive_failures"], 0)
        self.assertEqual(result["last_ok_meta_json"], {"codesRequested": 0})
        self.assertEqual(conn.committed, 1)
        self.assertEqual(len(executed), 2)
        self.assertTrue(executed[0][0].startswith("SELECT"))
        self.assertIn("market_data_source_state", executed[0][0])

    def test_mark_calendar_unknown_only_sets_reason(self):
        prev = st.compute_next_state(None, source_key=st.ANNOUNCEMENT_SOURCE_KEY, success=True,
                                     now=NOW, meta={"ok": True})
        conn = ScriptedConnection(results=[[db_row(prev)], []])
        new_state = st.mark_calendar_unknown(
            conn, source_key=st.ANNOUNCEMENT_SOURCE_KEY, message="not covered",
        )
        self.assertEqual(new_state["last_error_code"], "CALENDAR_UNKNOWN")
        self.assertEqual(new_state["consecutive_failures"], 0)
        self.assertEqual(new_state["last_attempt_at"], prev["last_attempt_at"])
        self.assertEqual(new_state["last_success_at"], prev["last_success_at"])
        self.assertEqual(new_state["last_ok_meta_json"], {"ok": True})
        sql, params = conn.executed[1]
        self.assertIn("INSERT INTO market_data_source_state", sql)
        self.assertEqual(params[7], "CALENDAR_UNKNOWN")
        self.assertEqual(params[8], "not covered")

    def test_published_key_format_and_helpers(self):
        key = st.published_key("1224905574", "600000", "a" * 64)
        self.assertEqual(key, "1224905574|600000|" + "a" * 64)
        self.assertEqual(st.published_keys(None), [])
        self.assertEqual(st.published_keys({"published": ["a", "b"]}), ["a", "b"])
        self.assertEqual(st.published_keys({"published": "bad"}), [])
        cursor = st.with_published({"published": ["a"], "windowStart": "x"}, ["a", "b"])
        self.assertEqual(cursor["published"], ["a", "b"])
        self.assertEqual(cursor["windowStart"], "x")


if __name__ == "__main__":
    unittest.main()
