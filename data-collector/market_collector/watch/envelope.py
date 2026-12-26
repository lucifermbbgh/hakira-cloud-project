"""Deterministic canonical JSON, event ids and Kafka envelopes."""
from __future__ import annotations

import hashlib
import json
from datetime import datetime
from decimal import Decimal, InvalidOperation
from typing import Any

from .session import CST, to_cst

SCHEMA_VERSION = "1.0"
ENVELOPE_SOURCE = "market-collector"


def canon_dec(value: Any) -> str | None:
    """Canonical decimal string: plain (no exponent), trailing zeros removed, 0 -> '0'.

    None / empty / '-' / NaN / Infinity -> None. Never fabricates 0 for missing data.
    """
    if value is None or isinstance(value, bool):
        return None
    if isinstance(value, str):
        text = value.strip()
        if not text or text == "-" or text.lower() in ("nan", "none", "null"):
            return None
        try:
            dec = Decimal(text)
        except InvalidOperation:
            return None
    elif isinstance(value, Decimal):
        dec = value
    elif isinstance(value, int):
        dec = Decimal(value)
    elif isinstance(value, float):
        if value != value or value in (float("inf"), float("-inf")):
            return None
        dec = Decimal(str(value))
    else:
        try:
            dec = Decimal(str(value))
        except InvalidOperation:
            return None
    if not dec.is_finite():
        return None
    if dec == 0:
        return "0"
    return format(dec.normalize(), "f")


def canonical_json(obj: Any) -> str:
    """Stable JSON: sorted keys, compact separators, UTF-8 characters kept."""
    return json.dumps(obj, sort_keys=True, separators=(",", ":"), ensure_ascii=False)


def _hash24(text: str) -> str:
    return hashlib.sha256(text.encode("utf-8")).hexdigest()[:24]


def quote_event_id(data: dict) -> str:
    return "MQ-" + _hash24(canonical_json(data))


def announcement_event_id(data: dict) -> str:
    return "ANN-" + _hash24(canonical_json(data))


def iso_cst(value: datetime) -> str:
    """ISO-8601 with +08:00 at millisecond precision."""
    return to_cst(value).isoformat(timespec="milliseconds")


def content_hash(announcement_id: str, title: str, published_at: datetime,
                 pdf_url: str | None) -> str:
    """Announcement revision identity: excludes code and fetchedAt on purpose."""
    published = to_cst(published_at).strftime("%Y-%m-%d %H:%M:%S")
    payload = f"CNINFO|{announcement_id}|{title}|{published}|{pdf_url or ''}"
    return hashlib.sha256(payload.encode("utf-8")).hexdigest()


def quote_envelope(data: dict, published_at: datetime) -> dict:
    event_id = quote_event_id(data)
    return {
        "eventId": event_id,
        "type": "MARKET.QUOTE_SNAPSHOT",
        "source": ENVELOPE_SOURCE,
        "subject": data["code"],
        "occurredAt": data["quoteTime"],
        "publishedAt": iso_cst(published_at),
        "schemaVersion": SCHEMA_VERSION,
        "correlationId": event_id,
        "data": data,
    }


def announcement_envelope(data: dict, published_at: datetime) -> dict:
    event_id = announcement_event_id(data)
    return {
        "eventId": event_id,
        "type": "ANNOUNCEMENT.PUBLISHED",
        "source": ENVELOPE_SOURCE,
        "subject": f"CNINFO:{data['announcementId']}",
        "occurredAt": data["publishedAt"],
        "publishedAt": iso_cst(published_at),
        "schemaVersion": SCHEMA_VERSION,
        "correlationId": event_id,
        "data": data,
    }
