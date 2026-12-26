"""Small test doubles for watch unit tests (no network, no real DB)."""
from __future__ import annotations

from copy import deepcopy


class ScriptedCursor:
    def __init__(self, conn):
        self.conn = conn
        self._rows = []

    def __enter__(self):
        return self

    def __exit__(self, *exc):
        return False

    def execute(self, sql, params=None):
        self.conn.executed.append((sql, params))
        self._rows = list(self.conn.next_rows(sql, params))

    def fetchone(self):
        return self._rows.pop(0) if self._rows else None

    def fetchall(self):
        rows, self._rows = self._rows, []
        return rows


class ScriptedConnection:
    """Routes every execute() to a handler or a queue of result rows."""

    def __init__(self, results=None, handler=None):
        self.results = list(results or [])
        self.handler = handler
        self.executed = []
        self.committed = 0
        self.closed = False

    def cursor(self):
        return ScriptedCursor(self)

    def next_rows(self, sql, params):
        if self.handler is not None:
            return self.handler(sql, params)
        if not self.results:
            return []
        result = self.results.pop(0)
        if result is None:
            return []
        if isinstance(result, dict):
            return [result]
        return list(result)

    def commit(self):
        self.committed += 1

    def close(self):
        self.closed = True


class RecordingPublisher:
    def __init__(self, fail_on=None):
        self.published = []
        self.fail_on = fail_on or (lambda topic, key, payload: False)

    def publish(self, topic, key, payload):
        if self.fail_on(topic, key, payload):
            raise RuntimeError("simulated kafka failure")
        self.published.append((topic, key, payload))


class StateRecorder:
    """In-memory stand-in for loops.load_state / loops.record_round."""

    def __init__(self, initial=None):
        self.state = deepcopy(initial)
        self.calls = []

    def load_state(self, conn, source_key, scope_key="WATCH"):
        return deepcopy(self.state)

    def record_round(self, conn, **kwargs):
        from market_collector.watch.state import compute_next_state

        self.calls.append(kwargs)
        self.state = compute_next_state(
            deepcopy(self.state),
            source_key=kwargs["source_key"],
            success=kwargs["success"],
            now=kwargs["now"],
            meta=kwargs.get("meta"),
            error_code=kwargs.get("error_code"),
            error_message=kwargs.get("error_message"),
            cursor=kwargs.get("cursor"),
        )
        return deepcopy(self.state)


class DummyThread:
    def __init__(self, *args, **kwargs):
        self.args = args
        self.kwargs = kwargs
        self.name = kwargs.get("name")
        self.daemon = kwargs.get("daemon")
        self.started = False

    def start(self):
        self.started = True
