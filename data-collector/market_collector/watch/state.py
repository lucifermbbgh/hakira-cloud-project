"""market_data_source_state round accounting (the only MySQL table the collector writes)."""
from __future__ import annotations

import json
from datetime import datetime
from typing import Any, Iterable

from .session import CST, to_cst

QUOTE_SOURCE_KEY = "EASTMONEY_PUSH2_QUOTE"
ANNOUNCEMENT_SOURCE_KEY = "CNINFO_ANNOUNCEMENT"
SCOPE_KEY = "WATCH"
MAX_PUBLISHED_KEYS = 5000

_STATE_COLUMNS = (
    "source_key, scope_key, last_attempt_at, last_success_at, consecutive_failures, "
    "degraded, degraded_since, last_error_code, last_error_msg, "
    "last_ok_meta_json, cursor_json, updated_at"
)


def now_cst() -> datetime:
    return datetime.now(CST)


def to_db_time(value: datetime) -> datetime:
    """Store Asia/Shanghai wall-clock time in naive DATETIME columns."""
    if value.tzinfo is None:
        return value
    return value.astimezone(CST).replace(tzinfo=None)


def connect_db(cfg=None):
    """Open a short-lived collector DB connection using MARKET_DB_* config."""
    import pymysql

    from ..config import DbConfig

    cfg = cfg or DbConfig()
    return pymysql.connect(
        host=cfg.host, port=cfg.port, user=cfg.user, password=cfg.password,
        database=cfg.database, charset="utf8mb4", autocommit=False,
        cursorclass=pymysql.cursors.DictCursor,
    )


def _decode_json(value: Any) -> Any:
    if value is None or isinstance(value, (dict, list)):
        return value
    if isinstance(value, (bytes, bytearray)):
        value = value.decode("utf-8")
    if isinstance(value, str):
        text = value.strip()
        if not text:
            return None
        try:
            return json.loads(text)
        except ValueError:
            return None
    return value


def _dump_json(value: Any) -> str | None:
    if value is None:
        return None
    if isinstance(value, str):
        return value
    return json.dumps(value, ensure_ascii=False, separators=(",", ":"))


def load_state(conn, source_key: str, scope_key: str = SCOPE_KEY) -> dict | None:
    with conn.cursor() as cur:
        cur.execute(
            f"SELECT {_STATE_COLUMNS} FROM market_data_source_state "
            "WHERE source_key=%s AND scope_key=%s",
            (source_key, scope_key),
        )
        row = cur.fetchone()
    if not row:
        return None
    state = dict(row)
    state["last_ok_meta_json"] = _decode_json(state.get("last_ok_meta_json"))
    state["cursor_json"] = _decode_json(state.get("cursor_json"))
    return state


def _base_state(prev: dict | None, source_key: str, scope_key: str) -> dict:
    prev = prev or {}
    return {
        "source_key": source_key,
        "scope_key": scope_key,
        "last_attempt_at": prev.get("last_attempt_at"),
        "last_success_at": prev.get("last_success_at"),
        "consecutive_failures": int(prev.get("consecutive_failures") or 0),
        "degraded": int(prev.get("degraded") or 0),
        "degraded_since": prev.get("degraded_since"),
        "last_error_code": prev.get("last_error_code"),
        "last_error_msg": prev.get("last_error_msg"),
        "last_ok_meta_json": prev.get("last_ok_meta_json"),
        "cursor_json": prev.get("cursor_json"),
    }


def compute_next_state(prev: dict | None, *, source_key: str, scope_key: str = SCOPE_KEY,
                       success: bool, now: datetime, meta: dict | None = None,
                       error_code: str | None = None, error_message: str | None = None,
                       cursor: dict | None = None) -> dict:
    """Pure round-accounting algorithm (detailed design 3.7).

    - success: reset failures/degraded/error, stamp last_success, store meta and cursor.
    - failure: failures+1, 3rd consecutive failure enters degraded (degraded_since kept
      on later failures); last_success and last_ok_meta are preserved.
    - ``cursor``: when supplied (e.g. after partial publishes) it replaces the previous
      cursor; when None the previous cursor is preserved.
    """
    state = _base_state(prev, source_key, scope_key)
    attempt = to_db_time(now)
    if cursor is not None:
        state["cursor_json"] = cursor
    state["last_attempt_at"] = attempt
    if success:
        state["last_success_at"] = attempt
        state["consecutive_failures"] = 0
        state["degraded"] = 0
        state["degraded_since"] = None
        state["last_error_code"] = None
        state["last_error_msg"] = None
        if meta is not None:
            state["last_ok_meta_json"] = meta
        return state
    failures = state["consecutive_failures"] + 1
    state["consecutive_failures"] = failures
    code = error_code or "INTERNAL_ERROR"
    state["last_error_code"] = code
    raw_msg = error_message if error_message is not None else ""
    state["last_error_msg"] = (str(raw_msg).strip() or code)[:500]
    if failures >= 3 and state["degraded"] == 0:
        state["degraded"] = 1
        state["degraded_since"] = attempt
    elif state["degraded"] == 1 and state["degraded_since"] is None:
        state["degraded_since"] = attempt
    return state


def compute_skipped_state(prev: dict | None, *, source_key: str,
                          scope_key: str = SCOPE_KEY, error_code: str = "CALENDAR_UNKNOWN",
                          error_message: str | None = None) -> dict:
    """Calendar UNKNOWN skip: not an attempt, not a failure; only records the reason."""
    state = _base_state(prev, source_key, scope_key)
    state["last_error_code"] = error_code
    msg = error_message or error_code
    state["last_error_msg"] = msg[:500]
    return state


def upsert_state(conn, state: dict) -> None:
    sql = (
        "INSERT INTO market_data_source_state (source_key, scope_key, last_attempt_at, "
        "last_success_at, consecutive_failures, degraded, degraded_since, last_error_code, "
        "last_error_msg, last_ok_meta_json, cursor_json) "
        "VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s) "
        "ON DUPLICATE KEY UPDATE last_attempt_at=VALUES(last_attempt_at), "
        "last_success_at=VALUES(last_success_at), "
        "consecutive_failures=VALUES(consecutive_failures), degraded=VALUES(degraded), "
        "degraded_since=VALUES(degraded_since), last_error_code=VALUES(last_error_code), "
        "last_error_msg=VALUES(last_error_msg), "
        "last_ok_meta_json=VALUES(last_ok_meta_json), cursor_json=VALUES(cursor_json)"
    )
    params = (
        state.get("source_key"), state.get("scope_key") or SCOPE_KEY,
        state.get("last_attempt_at"), state.get("last_success_at"),
        int(state.get("consecutive_failures") or 0), int(state.get("degraded") or 0),
        state.get("degraded_since"), state.get("last_error_code"), state.get("last_error_msg"),
        _dump_json(state.get("last_ok_meta_json")), _dump_json(state.get("cursor_json")),
    )
    with conn.cursor() as cur:
        cur.execute(sql, params)
    conn.commit()


def record_round(conn, *, source_key: str, scope_key: str = SCOPE_KEY, success: bool,
                 now: datetime, meta: dict | None = None, error_code: str | None = None,
                 error_message: str | None = None, cursor: dict | None = None) -> dict:
    prev = load_state(conn, source_key, scope_key)
    state = compute_next_state(
        prev, source_key=source_key, scope_key=scope_key, success=success, now=now,
        meta=meta, error_code=error_code, error_message=error_message, cursor=cursor,
    )
    upsert_state(conn, state)
    return state


def mark_calendar_unknown(conn, *, source_key: str, scope_key: str = SCOPE_KEY,
                          message: str | None = None) -> dict:
    prev = load_state(conn, source_key, scope_key)
    state = compute_skipped_state(
        prev, source_key=source_key, scope_key=scope_key,
        error_code="CALENDAR_UNKNOWN", error_message=message,
    )
    upsert_state(conn, state)
    return state


def backoff_seconds(base_seconds: float, consecutive_failures: int, cap_seconds: float) -> float:
    """min(base * 2^(n-1), cap) for the next wait after ``n`` failed rounds."""
    n = max(1, int(consecutive_failures or 1))
    return min(base_seconds * (2 ** (n - 1)), cap_seconds)


def published_key(announcement_id: str, code: str, content_hash: str) -> str:
    return f"{announcement_id}|{code}|{content_hash}"


def published_keys(cursor: dict | None) -> list[str]:
    if not isinstance(cursor, dict):
        return []
    values = cursor.get("published")
    if not isinstance(values, list):
        return []
    return [str(v) for v in values]


def with_published(cursor: dict | None, new_keys: Iterable[str],
                   limit: int = MAX_PUBLISHED_KEYS) -> dict:
    """Insertion-ordered ``published`` key list, de-duplicated, capped to last ``limit``."""
    out = dict(cursor) if isinstance(cursor, dict) else {}
    keys = published_keys(cursor)
    existing = set(keys)
    for key in new_keys or []:
        key = str(key)
        if key not in existing:
            keys.append(key)
            existing.add(key)
    if limit is not None and limit > 0 and len(keys) > limit:
        keys = keys[-int(limit):]
    out["published"] = keys
    return out
