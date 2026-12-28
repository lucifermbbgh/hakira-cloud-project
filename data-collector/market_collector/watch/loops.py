"""Watch collector loops (quote + announcement) and daemon thread startup.

Thread model (detailed design 3.1): two daemon threads, one round at a time
per source, sequential requests, a short-lived DB connection per round, lazy
KafkaPublisher per thread. One failed round logs/records state and never kills
the thread.
"""
from __future__ import annotations

import logging
import os
import time as _time
from concurrent.futures import ThreadPoolExecutor
from dataclasses import dataclass, field
from datetime import datetime, time as dt_time
from threading import Thread
from typing import Any, Callable

from .announcement_adapter import (
    ALLOWED_MARKETS,
    AnnouncementFetchError,
    OrgMapCache,
    announcement_query_window,
    fetch_org_map,
    filter_unpublished,
    parse_announcement_items,
    query_code_announcements,
    split_announcement_targets,
)
from .envelope import announcement_envelope, quote_envelope
from .http import http_get as default_http_get
from .http import http_post_form as default_http_post
from .publish import (
    TOPIC_ANNOUNCEMENT_EVENTS,
    TOPIC_MARKET_QUOTE,
    KafkaPublisher,
)
from .quote_adapter import QuoteFetchError, fetch_quote
from .scope import load_scope
from .session import (
    UNKNOWN,
    calendar_state,
    in_window,
    to_cst,
)
from .state import (
    ANNOUNCEMENT_SOURCE_KEY,
    QUOTE_SOURCE_KEY,
    backoff_seconds,
    compute_next_state,
    connect_db,
    load_state,
    mark_calendar_unknown,
    now_cst,
    published_key,
    record_round,
    with_published,
)

logger = logging.getLogger("market_collector.watch")

QUOTE_MAX_BACKOFF_SECONDS = 300
SUPPORTED_QUOTE_SOURCE = "EASTMONEY_PUSH2"


def _parse_hhmm(value: str) -> dt_time:
    try:
        hour, minute = [int(part) for part in str(value).strip().split(":")]
    except (TypeError, ValueError) as exc:
        raise ValueError(f"invalid HH:MM value: {value!r}") from exc
    if not (0 <= hour <= 23 and 0 <= minute <= 59):
        raise ValueError(f"invalid HH:MM value: {value!r}")
    return dt_time(hour, minute)


def _env_bool(env, name: str, default: bool) -> bool:
    raw = env.get(name)
    if raw is None or str(raw).strip() == "":
        return default
    return str(raw).strip().lower() in ("1", "true", "yes", "on")


def _env_num(env, name: str, default, cast, minimum=None) -> Any:
    raw = env.get(name)
    if raw is None or str(raw).strip() == "":
        value = default
    else:
        try:
            value = cast(str(raw).strip())
        except (TypeError, ValueError) as exc:
            raise ValueError(f"invalid {name}={raw!r}") from exc
    if minimum is not None and value < minimum:
        raise ValueError(f"{name} must be >= {minimum}")
    return value


def _quote_concurrency_from_env(env) -> int:
    value = _env_num(env, "WATCH_QUOTE_CONCURRENCY", 8, int, 1)
    if value > 32:
        raise ValueError("WATCH_QUOTE_CONCURRENCY must be <= 32")
    return value


@dataclass(frozen=True)
class WatchConfig:
    watch_enabled: bool = True
    quote_enabled: bool = True
    announcement_enabled: bool = True
    quote_poll_seconds: int = 60
    quote_request_interval_ms: int = 500
    quote_concurrency: int = 8
    quote_stale_after_seconds: int = 300
    announcement_poll_seconds: int = 600
    announcement_request_interval_ms: int = 1000
    announcement_window_start: dt_time = dt_time(7, 0)
    announcement_window_end: dt_time = dt_time(23, 30)
    announcement_lookback_days: int = 7
    announcement_page_cap: int = 5
    max_backoff_seconds: int = 1800
    http_timeout_seconds: float = 10.0
    kafka_bootstrap_servers: str = "kafka:9092"
    quote_source: str = SUPPORTED_QUOTE_SOURCE

    @classmethod
    def from_env(cls, env=None) -> "WatchConfig":
        env = os.environ if env is None else env
        quote_source = str(env.get("WATCH_QUOTE_SOURCE") or SUPPORTED_QUOTE_SOURCE).strip()
        if quote_source != SUPPORTED_QUOTE_SOURCE:
            raise ValueError("WATCH_QUOTE_SOURCE only supports EASTMONEY_PUSH2")
        return cls(
            watch_enabled=_env_bool(env, "WATCH_ENABLED", True),
            quote_enabled=_env_bool(env, "WATCH_QUOTE_ENABLED", True),
            announcement_enabled=_env_bool(env, "WATCH_ANNOUNCEMENT_ENABLED", True),
            quote_poll_seconds=_env_num(env, "WATCH_QUOTE_POLL_SECONDS", 60, int, 1),
            quote_request_interval_ms=_env_num(env, "WATCH_QUOTE_REQUEST_INTERVAL_MS", 500, int, 0),
            quote_concurrency=_quote_concurrency_from_env(env),
            quote_stale_after_seconds=_env_num(env, "MARKET_QUOTE_STALE_AFTER_SECONDS", 300, int, 1),
            announcement_poll_seconds=_env_num(env, "WATCH_ANNOUNCEMENT_POLL_SECONDS", 600, int, 1),
            announcement_request_interval_ms=_env_num(
                env, "WATCH_ANNOUNCEMENT_REQUEST_INTERVAL_MS", 1000, int, 0,
            ),
            announcement_window_start=_parse_hhmm(env.get("WATCH_ANNOUNCEMENT_WINDOW_START", "07:00")),
            announcement_window_end=_parse_hhmm(env.get("WATCH_ANNOUNCEMENT_WINDOW_END", "23:30")),
            announcement_lookback_days=_env_num(env, "WATCH_ANNOUNCEMENT_LOOKBACK_DAYS", 7, int, 0),
            announcement_page_cap=_env_num(env, "WATCH_ANNOUNCEMENT_PAGE_CAP", 5, int, 1),
            max_backoff_seconds=_env_num(env, "WATCH_MAX_BACKOFF_SECONDS", 1800, int, 1),
            http_timeout_seconds=_env_num(env, "WATCH_HTTP_TIMEOUT_SECONDS", 10.0, float, 0.1),
            kafka_bootstrap_servers=str(env.get("KAFKA_BOOTSTRAP_SERVERS") or "kafka:9092"),
            quote_source=quote_source,
        )


@dataclass
class WatchContext:
    config: WatchConfig
    publisher: Any = None
    connect: Callable[[], Any] | None = None
    now: Callable[[], datetime] | None = None
    sleep: Callable[[float], None] | None = None
    http_get: Callable[..., Any] | None = None
    http_post: Callable[..., Any] | None = None
    stop_event: Any = None
    org_cache: Any = None

    def __post_init__(self) -> None:
        if self.now is None:
            self.now = now_cst
        if self.sleep is None:
            self.sleep = _time.sleep
        if self.http_get is None:
            self.http_get = default_http_get
        if self.http_post is None:
            self.http_post = default_http_post
        if self.connect is None:
            self.connect = connect_db
        if self.org_cache is None:
            self.org_cache = OrgMapCache()

    def current_time(self) -> datetime:
        return to_cst(self.now())

    def get_publisher(self):
        if self.publisher is None:
            self.publisher = KafkaPublisher(self.config.kafka_bootstrap_servers)
        return self.publisher

    def wait(self, seconds: float) -> None:
        if self.stop_event is not None:
            self.stop_event.wait(seconds)
        else:
            self.sleep(seconds)


@dataclass
class RoundOutcome:
    attempted: bool
    success: bool
    wait_seconds: float
    error_code: str | None = None
    meta: dict = field(default_factory=dict)


def _record_source_state(context: WatchContext, conn, prev: dict | None, *, source_key: str,
                         tag: str, success: bool, now: datetime, meta: dict | None,
                         error_code: str | None, error_message: str | None,
                         cursor: dict | None = None) -> dict:
    try:
        return record_round(
            conn, source_key=source_key, success=success, now=now, meta=meta,
            error_code=error_code, error_message=error_message, cursor=cursor,
        )
    except Exception:  # noqa: BLE001 - state write failure must not kill the round
        logger.exception("[%s] state write failed", tag)
        try:
            return compute_next_state(
                prev, source_key=source_key, success=success, now=now, meta=meta,
                error_code=error_code, error_message=error_message, cursor=cursor,
            )
        except Exception:  # noqa: BLE001
            return dict(prev or {})


def _quote_fetch_result(context: WatchContext, code: str, market: str, phase: str) -> dict[str, Any]:
    cfg = context.config
    try:
        raw = fetch_quote(
            code, market, phase=phase,
            stale_after_seconds=cfg.quote_stale_after_seconds,
            timeout_seconds=cfg.http_timeout_seconds,
            http_get=context.http_get, now_fn=context.now,
        )
        return {"code": code, "raw": raw, "error_code": None, "error_message": None}
    except QuoteFetchError as exc:
        return {"code": code, "raw": None, "error_code": exc.code, "error_message": f"{code}: {exc.message}"}
    except Exception as exc:  # noqa: BLE001
        logger.exception("[watch-quote] unexpected fetch failure code=%s", code)
        return {"code": code, "raw": None, "error_code": "INTERNAL_ERROR", "error_message": f"{code}: {exc}"}


def _quote_fetch_batch(context: WatchContext, codes: list[str], instruments: dict,
                       phase: str) -> list[dict[str, Any] | None]:
    """Fetch one quote round; default 8 workers, with per-worker request pacing.

    Fetching runs concurrently, but Kafka publishing stays on the caller thread
    in original code order. A worker keeps the old request spacing between its
    own requests; concurrent workers may therefore overlap, by design.
    """
    if not codes:
        return []
    cfg = context.config
    workers = max(1, min(int(cfg.quote_concurrency), len(codes)))
    interval = cfg.quote_request_interval_ms / 1000.0

    def work(indices) -> dict[int, dict[str, Any]]:
        out: dict[int, dict[str, Any]] = {}
        for pos, idx in enumerate(indices):
            if context.stop_event is not None and context.stop_event.is_set():
                break
            if pos > 0 and interval > 0:
                context.sleep(interval)
            code = codes[idx]
            inst = instruments.get(code) or {}
            market = str(inst.get("market") or "").strip().upper()
            out[idx] = _quote_fetch_result(context, code, market, phase)
        return out

    if workers == 1:
        got = work(range(len(codes)))
        return [got.get(i) for i in range(len(codes))]

    results: list[dict[str, Any] | None] = [None] * len(codes)
    chunks = [list(range(worker, len(codes), workers)) for worker in range(workers)]
    with ThreadPoolExecutor(max_workers=workers, thread_name_prefix="watch-quote") as executor:
        futures = [executor.submit(work, chunk) for chunk in chunks if chunk]
        for future in futures:
            for idx, result in future.result().items():
                results[idx] = result
    return results


def _quote_round(context: WatchContext, conn, now: datetime) -> RoundOutcome:
    cfg = context.config
    started = _time.monotonic()
    cal = calendar_state(conn, now)
    if cal.phase == UNKNOWN:
        try:
            mark_calendar_unknown(
                conn, source_key=QUOTE_SOURCE_KEY,
                message="market_calendar does not cover today",
            )
        except Exception:  # noqa: BLE001
            logger.exception("[watch-quote] CALENDAR_UNKNOWN state write failed")
        return RoundOutcome(False, True, cfg.quote_poll_seconds, None,
                            {"sessionPhase": UNKNOWN})
    if cal.phase != "OPEN":
        return RoundOutcome(False, True, cfg.quote_poll_seconds, None,
                            {"sessionPhase": cal.phase})
    prev = load_state(conn, QUOTE_SOURCE_KEY) or {}
    snapshot = load_scope(conn)
    codes = list(snapshot.codes)
    instruments = snapshot.instruments
    meta = {
        "codesRequested": len(codes), "codesOk": 0, "codesFailed": 0,
        "noPriceCodes": 0, "staleQuotes": 0, "published": 0, "roundMs": 0,
        "quoteConcurrency": max(1, min(int(cfg.quote_concurrency), len(codes))),
    }
    errors: list[str] = []
    first_error_message: str | None = None
    codes_ok = 0
    fetched = _quote_fetch_batch(context, codes, instruments, cal.phase)
    for item in fetched:
        if item is None:
            continue
        code = item["code"]
        if item["error_code"] is not None:
            errors.append(item["error_code"])
            first_error_message = first_error_message or item["error_message"]
            continue
        raw = item["raw"]
        envelope = quote_envelope(raw.to_data(), context.current_time())
        try:
            context.get_publisher().publish(TOPIC_MARKET_QUOTE, code, envelope)
        except Exception as exc:  # noqa: BLE001
            errors.append("KAFKA_SEND_FAILED")
            first_error_message = first_error_message or f"{code}: {exc}"
            break
        codes_ok += 1
        if raw.price is None:
            meta["noPriceCodes"] += 1
        if raw.stale:
            meta["staleQuotes"] += 1
    meta["codesOk"] = codes_ok
    meta["codesFailed"] = len(codes) - codes_ok
    meta["published"] = codes_ok
    meta["roundMs"] = int((_time.monotonic() - started) * 1000)
    success = codes_ok == len(codes) and not errors
    error_code = errors[0] if errors else None
    new_state = _record_source_state(
        context, conn, prev, source_key=QUOTE_SOURCE_KEY, tag="watch-quote",
        success=success, now=now, meta=meta, error_code=error_code,
        error_message=first_error_message, cursor=None,
    )
    if success:
        wait = cfg.quote_poll_seconds
    else:
        wait = backoff_seconds(
            cfg.quote_poll_seconds, new_state.get("consecutive_failures") or 1,
            QUOTE_MAX_BACKOFF_SECONDS,
        )
    return RoundOutcome(True, success, wait, error_code, meta)


def _announcement_round(context: WatchContext, conn, now: datetime) -> RoundOutcome:
    cfg = context.config
    started = _time.monotonic()
    cal = calendar_state(conn, now)
    if cal.phase == UNKNOWN:
        try:
            mark_calendar_unknown(
                conn, source_key=ANNOUNCEMENT_SOURCE_KEY,
                message="market_calendar does not cover today",
            )
        except Exception:  # noqa: BLE001
            logger.exception("[watch-announce] CALENDAR_UNKNOWN state write failed")
        return RoundOutcome(False, True, cfg.announcement_poll_seconds, None,
                            {"sessionPhase": UNKNOWN})
    if not cal.trading_day:
        return RoundOutcome(False, True, cfg.announcement_poll_seconds, None,
                            {"sessionPhase": cal.phase})
    now_cst = to_cst(now)
    if not in_window(now_cst.time(), cfg.announcement_window_start,
                     cfg.announcement_window_end):
        return RoundOutcome(False, True, cfg.announcement_poll_seconds, None,
                            {"sessionPhase": cal.phase, "inWindow": False})
    prev = load_state(conn, ANNOUNCEMENT_SOURCE_KEY) or {}
    raw_cursor = prev.get("cursor_json")
    cursor: dict = dict(raw_cursor) if isinstance(raw_cursor, dict) else {}
    snapshot = load_scope(conn)
    codes = list(snapshot.codes)
    instruments = snapshot.instruments
    today = now_cst.date()

    def stock_market(code: str) -> bool:
        inst = instruments.get(code) or {}
        asset = str(inst.get("asset_type") or "").strip().upper()
        market = str(inst.get("market") or "").strip().upper()
        return asset == "STOCK" and market in ALLOWED_MARKETS

    stock_codes = [c for c in codes if stock_market(c)]
    org_map: dict = {}
    if stock_codes:
        try:
            org_map = context.org_cache.get_map(
                today,
                lambda: fetch_org_map(
                    context.http_get, timeout_seconds=cfg.http_timeout_seconds,
                ),
            )
        except AnnouncementFetchError as exc:
            meta = {
                "codesRequested": 0, "codesOk": 0, "codesFailed": 0,
                "announcementsFetched": 0, "announcementsPublished": 0,
                "announcementsSkipped": 0, "uncoveredCodes": sorted(codes),
                "truncated": False, "noCoveredCodes": False,
                "roundMs": int((_time.monotonic() - started) * 1000),
            }
            new_state = _record_source_state(
                context, conn, prev, source_key=ANNOUNCEMENT_SOURCE_KEY,
                tag="watch-announce", success=False, now=now, meta=meta,
                error_code=exc.code, error_message=exc.message, cursor=cursor,
            )
            wait = backoff_seconds(
                cfg.announcement_poll_seconds,
                new_state.get("consecutive_failures") or 1,
                cfg.max_backoff_seconds,
            )
            return RoundOutcome(True, False, wait, exc.code, meta)
    covered, uncovered = split_announcement_targets(codes, instruments, org_map)
    meta = {
        "codesRequested": len(covered), "codesOk": 0, "codesFailed": 0,
        "announcementsFetched": 0, "announcementsPublished": 0,
        "announcementsSkipped": 0, "uncoveredCodes": uncovered,
        "truncated": False, "noCoveredCodes": not covered, "roundMs": 0,
    }
    skipped = {
        "invalid": 0, "mismatch": 0, "future": 0, "url_invalid": 0,
        "duplicate": 0, "already_published": 0,
    }
    if not covered:
        meta["roundMs"] = int((_time.monotonic() - started) * 1000)
        _record_source_state(
            context, conn, prev, source_key=ANNOUNCEMENT_SOURCE_KEY,
            tag="watch-announce", success=True, now=now, meta=meta,
            error_code=None, error_message=None, cursor=cursor,
        )
        return RoundOutcome(True, True, cfg.announcement_poll_seconds, None, meta)

    start_date, end_date = announcement_query_window(
        today, prev.get("last_success_at"), cfg.announcement_lookback_days,
    )
    errors: list[str] = []
    first_error_message: str | None = None
    codes_ok = 0
    transport_failure = False
    fetched = 0
    published = 0
    for idx, target in enumerate(covered):
        if context.stop_event is not None and context.stop_event.is_set():
            break
        if idx > 0:
            context.sleep(cfg.announcement_request_interval_ms / 1000.0)
        code = target["code"]
        org_id = target["org_id"]
        code_ok = True
        seen: set[str] = set()
        try:
            qres = query_code_announcements(
                context.http_post, code=code, org_id=org_id,
                start_date=start_date, end_date=end_date,
                page_cap=cfg.announcement_page_cap,
                timeout_seconds=cfg.http_timeout_seconds,
                sleep_fn=context.sleep,
                request_interval_seconds=cfg.announcement_request_interval_ms / 1000.0,
            )
        except AnnouncementFetchError as exc:
            errors.append(exc.code)
            first_error_message = first_error_message or f"{code}: {exc.message}"
            transport_failure = True
            continue
        except Exception as exc:  # noqa: BLE001
            logger.exception("[watch-announce] unexpected query failure code=%s", code)
            errors.append("INTERNAL_ERROR")
            first_error_message = first_error_message or f"{code}: {exc}"
            transport_failure = True
            continue
        if qres.truncated:
            meta["truncated"] = True
            errors.append("TRUNCATED")
            first_error_message = first_error_message or f"{code}: page cap reached"
            code_ok = False
        outcome = parse_announcement_items(
            qres.items, query_code=code, org_id=org_id,
            fetched_at=context.current_time(), seen_ids=seen,
        )
        fetched += outcome.raw_count
        skipped["invalid"] += outcome.skipped_invalid
        skipped["mismatch"] += outcome.skipped_mismatch
        skipped["future"] += outcome.skipped_future
        skipped["url_invalid"] += outcome.skipped_url_invalid
        skipped["duplicate"] += outcome.skipped_duplicate
        if outcome.error_codes:
            errors.extend(outcome.error_codes)
            first_error_message = first_error_message or f"{code}: {outcome.error_codes[0]}"
            code_ok = False
        to_publish, already_published = filter_unpublished(outcome.items, cursor)
        skipped["already_published"] += already_published
        publish_failed = False
        for raw in to_publish:
            envelope = announcement_envelope(raw.to_data(), context.current_time())
            try:
                context.get_publisher().publish(
                    TOPIC_ANNOUNCEMENT_EVENTS, raw.announcement_id, envelope,
                )
            except Exception as exc:  # noqa: BLE001
                errors.append("KAFKA_SEND_FAILED")
                first_error_message = first_error_message or f"{code}: {exc}"
                publish_failed = True
                code_ok = False
                break
            cursor = with_published(
                cursor,
                [published_key(raw.announcement_id, raw.code, raw.content_hash)],
            )
            published += 1
        if publish_failed:
            transport_failure = True
            break
        if code_ok:
            codes_ok += 1
    meta["codesOk"] = codes_ok
    meta["codesFailed"] = len(covered) - codes_ok
    meta["announcementsFetched"] = fetched
    meta["announcementsPublished"] = published
    meta["announcementsSkipped"] = fetched - published
    meta["skippedInvalid"] = skipped["invalid"]
    meta["skippedMismatch"] = skipped["mismatch"]
    meta["skippedFuture"] = skipped["future"]
    meta["skippedUrlInvalid"] = skipped["url_invalid"]
    meta["skippedDuplicate"] = skipped["duplicate"]
    meta["skippedAlreadyPublished"] = skipped["already_published"]
    meta["roundMs"] = int((_time.monotonic() - started) * 1000)
    success = codes_ok == len(covered) and not errors and not meta["truncated"]
    error_code = errors[0] if errors else None
    if transport_failure and codes_ok > 0 and error_code is not None:
        error_code = "PARTIAL_FAILURE"
    new_state = _record_source_state(
        context, conn, prev, source_key=ANNOUNCEMENT_SOURCE_KEY,
        tag="watch-announce", success=success, now=now, meta=meta,
        error_code=error_code, error_message=first_error_message, cursor=cursor,
    )
    if success:
        wait = cfg.announcement_poll_seconds
    else:
        wait = backoff_seconds(
            cfg.announcement_poll_seconds,
            new_state.get("consecutive_failures") or 1,
            cfg.max_backoff_seconds,
        )
    return RoundOutcome(True, success, wait, error_code, meta)


def _event_wait(context: WatchContext, stop_event, seconds: float) -> None:
    if stop_event is not None:
        stop_event.wait(seconds)
    else:
        context.sleep(seconds)


def quote_loop(context: WatchContext, stop_event=None, max_rounds: int | None = None) -> None:
    """Run quote rounds until stopped. Exceptions are logged, never fatal to the thread."""
    cfg = context.config
    ev = stop_event if stop_event is not None else context.stop_event
    if ev is not None:
        context.stop_event = ev
    rounds = 0
    while True:
        if ev is not None and ev.is_set():
            break
        if max_rounds is not None and rounds >= max_rounds:
            break
        rounds += 1
        started = _time.monotonic()
        wait = cfg.quote_poll_seconds
        conn = None
        try:
            conn = context.connect()
            outcome = _quote_round(context, conn, context.current_time())
            wait = outcome.wait_seconds
            # Concurrent quote mode targets start-to-start cadence: a slow
            # round consumes its share of the 60s budget instead of adding 60s
            # after the round. Failures keep their full exponential backoff.
            if outcome.success and cfg.quote_concurrency > 1:
                wait = max(0.0, wait - max(0.0, _time.monotonic() - started))
        except Exception:  # noqa: BLE001 - single round failure must not kill the thread
            logger.exception("[watch-quote] round failed (thread keeps running)")
        finally:
            if conn is not None:
                try:
                    conn.close()
                except Exception:  # noqa: BLE001
                    pass
        if max_rounds is not None and rounds >= max_rounds:
            break
        if ev is not None and ev.is_set():
            break
        _event_wait(context, ev, wait)


def announcement_loop(context: WatchContext, stop_event=None, max_rounds: int | None = None) -> None:
    """Run announcement rounds until stopped. Exceptions are logged, never fatal."""
    cfg = context.config
    ev = stop_event if stop_event is not None else context.stop_event
    if ev is not None:
        context.stop_event = ev
    rounds = 0
    while True:
        if ev is not None and ev.is_set():
            break
        if max_rounds is not None and rounds >= max_rounds:
            break
        rounds += 1
        wait = cfg.announcement_poll_seconds
        conn = None
        try:
            conn = context.connect()
            outcome = _announcement_round(context, conn, context.current_time())
            wait = outcome.wait_seconds
        except Exception:  # noqa: BLE001
            logger.exception("[watch-announce] round failed (thread keeps running)")
        finally:
            if conn is not None:
                try:
                    conn.close()
                except Exception:  # noqa: BLE001
                    pass
        if max_rounds is not None and rounds >= max_rounds:
            break
        if ev is not None and ev.is_set():
            break
        _event_wait(context, ev, wait)


def _thread_entry(loop_fn, context: WatchContext, name: str) -> None:
    try:
        loop_fn(context)
    except Exception:  # noqa: BLE001
        logger.exception("[%s] watch thread stopped unexpectedly", name)


def start_watch_threads(config: WatchConfig | None = None, *,
                        thread_factory: Callable[..., Any] | None = None) -> list:
    """Start daemon watch threads when enabled (WATCH_ENABLED=0 -> none)."""
    cfg = config or WatchConfig.from_env()
    if not cfg.watch_enabled:
        return []
    factory = thread_factory or Thread
    threads = []
    if cfg.quote_enabled:
        context = WatchContext(config=cfg)
        threads.append(factory(
            target=_thread_entry, args=(quote_loop, context, "watch-quote"),
            name="watch-quote", daemon=True,
        ))
    if cfg.announcement_enabled:
        context = WatchContext(config=cfg)
        threads.append(factory(
            target=_thread_entry, args=(announcement_loop, context, "watch-announce"),
            name="watch-announce", daemon=True,
        ))
    for thread in threads:
        thread.start()
    logger.info("[collector] watch threads started: %s",
                ", ".join(getattr(t, "name", "?") for t in threads) or "none")
    return threads
