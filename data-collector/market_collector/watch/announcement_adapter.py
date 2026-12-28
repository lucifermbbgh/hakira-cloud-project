"""CNINFO (巨潮) official announcement adapter (the only announcement source in v1).

Pure parsing/classification helpers plus injectable HTTP calls; no DB writes
and no PDF downloads. Only official secCode, official title/date and official
links are used. No sentiment/forecast/target-price fields exist anywhere.
"""
from __future__ import annotations

import html
import json
import math
import re
from dataclasses import dataclass, field
from datetime import date, datetime, timedelta
from decimal import Decimal, InvalidOperation
from typing import Any, Callable, Iterable, Sequence
from urllib.parse import urlencode, urlparse

from .envelope import content_hash, iso_cst
from .http import HttpTimeoutError, http_get as default_http_get
from .http import http_post_form as default_http_post
from .session import CST, to_cst
from .state import published_key, published_keys

SOURCE = "CNINFO"
ORG_MAP_URL = "http://www.cninfo.com.cn/new/data/szse_stock.json"
QUERY_URL = "http://www.cninfo.com.cn/new/hisAnnouncement/query"
DETAIL_HOST = "www.cninfo.com.cn"
PDF_HOST = "static.cninfo.com.cn"
DETAIL_URL_PREFIX = "http://www.cninfo.com.cn/new/disclosure/detail"
PDF_URL_PREFIX = "http://static.cninfo.com.cn/"
REFERER = "http://www.cninfo.com.cn/"
USER_AGENT = "hakira-cloud-project/PHASE3-04-POC (internal)"
DEFAULT_PAGE_SIZE = 30
CATEGORY_RULE_VERSION = "1.0"
ALLOWED_MARKETS = ("SSE", "SZSE")
FUTURE_TOLERANCE_SECONDS = 60

# Ordered: first match wins (design 3.5). Classification is title-only, never
# an impact judgement and never a sentiment score.
CATEGORY_KEYWORDS: tuple[tuple[str, tuple[str, ...]], ...] = (
    ("PERFORMANCE", ("业绩", "预告", "快报")),
    ("PERIODIC_REPORT", ("年度报告", "半年度报告", "季度报告", "年报", "半年报", "季报")),
    ("REGULATORY", ("问询", "监管", "处罚", "立案", "警示")),
    ("TRADING_HALT", ("停牌", "复牌")),
    ("DIVIDEND", ("分红", "权益分派", "派息")),
    ("CONTRACT", ("重大合同", "中标")),
    ("M_A", ("收购", "重组", "重大资产")),
    ("SHAREHOLDER_CHANGE", ("减持", "增持")),
)


class AnnouncementFetchError(Exception):
    """Round/code-level announcement failure carrying the design error code."""

    def __init__(self, code: str, message: str = ""):
        super().__init__(message or code)
        self.code = code
        self.message = message or code


class AnnouncementItemError(Exception):
    """Per-item validation failure (invalid / mismatch / future / URL)."""

    def __init__(self, code: str, message: str = ""):
        super().__init__(message or code)
        self.code = code
        self.message = message or code


def classify_title(title: str) -> str | None:
    """Keyword category from the official title only; None when nothing matches."""
    text = str(title or "")
    for category, keywords in CATEGORY_KEYWORDS:
        if any(k in text for k in keywords):
            return category
    return None


def _as_date(value: Any) -> date | None:
    if value is None:
        return None
    if isinstance(value, datetime):
        return to_cst(value).date() if value.tzinfo else value.date()
    if isinstance(value, date):
        return value
    try:
        return date.fromisoformat(str(value)[:10])
    except (TypeError, ValueError):
        return None


def _date_str(value: Any) -> str:
    d = _as_date(value)
    if d is None:
        raise ValueError(f"invalid date: {value!r}")
    return d.isoformat()


def _to_int(value: Any) -> int | None:
    if value is None or isinstance(value, bool):
        return None
    try:
        if isinstance(value, Decimal):
            return int(value)
        if isinstance(value, (int, float)):
            return int(value)
        text = str(value).strip()
        if not text or text == "-":
            return None
        return int(Decimal(text))
    except (InvalidOperation, ValueError, TypeError):
        return None


def _ms_to_datetime(ms: int) -> datetime:
    seconds, millis = divmod(int(ms), 1000)
    return datetime.fromtimestamp(seconds, tz=CST) + timedelta(milliseconds=millis)


# ---------------------------------------------------------------- orgId map

def parse_org_map(payload: Any) -> dict[str, str]:
    if not isinstance(payload, dict):
        raise AnnouncementFetchError("ORG_MAP_UNAVAILABLE", "org map payload is not an object")
    rows = payload.get("stockList")
    if not isinstance(rows, list):
        raise AnnouncementFetchError("ORG_MAP_UNAVAILABLE", "org map missing stockList")
    mapping: dict[str, str] = {}
    for row in rows:
        if not isinstance(row, dict):
            continue
        code = str(row.get("code") or "").strip()
        org_id = str(row.get("orgId") or "").strip()
        if code and org_id:
            mapping[code] = org_id
    if not mapping:
        raise AnnouncementFetchError("ORG_MAP_UNAVAILABLE", "org map is empty")
    return mapping


def fetch_org_map(http_get: Callable | None = None, *, timeout_seconds: float = 10.0) -> dict[str, str]:
    getter = http_get or default_http_get
    headers = {"User-Agent": USER_AGENT, "Accept": "application/json"}
    try:
        status, body = getter(ORG_MAP_URL, params=None, headers=headers, timeout=timeout_seconds)
    except Exception as exc:  # noqa: BLE001
        raise AnnouncementFetchError("ORG_MAP_UNAVAILABLE", f"org map request failed: {exc}") from exc
    if status != 200:
        raise AnnouncementFetchError("ORG_MAP_UNAVAILABLE", f"org map HTTP {status}")
    try:
        text = body.decode("utf-8") if isinstance(body, (bytes, bytearray)) else str(body)
        payload = json.loads(text)
    except Exception as exc:  # noqa: BLE001
        raise AnnouncementFetchError("ORG_MAP_UNAVAILABLE", f"org map not JSON: {exc}") from exc
    return parse_org_map(payload)


class OrgMapCache:
    """Process-local orgId cache: refresh a successful map once per day; keep last good map on failure."""

    def __init__(self) -> None:
        self._map: dict[str, str] = {}
        self._last_success_day: date | None = None
        self._last_attempt_day: date | None = None

    @property
    def current(self) -> dict[str, str]:
        return dict(self._map)

    def set_map(self, mapping: dict[str, str], day: Any = None) -> None:
        self._map = dict(mapping)
        self._last_success_day = _as_date(day) if day is not None else None
        self._last_attempt_day = self._last_success_day

    def get_map(self, today: Any, fetch_fn: Callable[[], dict]) -> dict[str, str]:
        day = _as_date(today)
        if self._map and (self._last_success_day == day or self._last_attempt_day == day):
            return dict(self._map)
        self._last_attempt_day = day
        try:
            mapping = fetch_fn()
        except Exception as exc:  # noqa: BLE001
            if self._map:
                return dict(self._map)
            if isinstance(exc, AnnouncementFetchError):
                raise
            raise AnnouncementFetchError("ORG_MAP_UNAVAILABLE", str(exc)) from exc
        if not isinstance(mapping, dict) or not mapping:
            if self._map:
                return dict(self._map)
            raise AnnouncementFetchError("ORG_MAP_UNAVAILABLE", "org map is empty")
        self._map = dict(mapping)
        self._last_success_day = day
        return dict(self._map)


def split_announcement_targets(codes: Sequence[str], instruments: dict[str, dict],
                               org_map: dict[str, str]) -> tuple[list[dict], list[str]]:
    """Covered stock targets vs uncovered codes (non-stock/other market/no orgId)."""
    covered: list[dict] = []
    uncovered: list[str] = []
    for code in sorted({str(c).strip() for c in codes if str(c).strip()}):
        inst = instruments.get(code) or {}
        market = str(inst.get("market") or "").strip().upper()
        asset = str(inst.get("asset_type") or "").strip().upper()
        org_id = (org_map or {}).get(code)
        if asset == "STOCK" and market in ALLOWED_MARKETS and org_id:
            covered.append({"code": code, "market": market, "org_id": org_id})
        else:
            uncovered.append(code)
    return covered, uncovered


# -------------------------------------------------------------- query / pages

def build_query_form(code: str, org_id: str, page_num: int, page_size: int,
                     start_date: Any, end_date: Any) -> dict[str, str]:
    return {
        "pageNum": str(page_num),
        "pageSize": str(page_size),
        "column": "szse",
        "tabName": "fulltext",
        "plate": "",
        "stock": f"{code},{org_id}",
        "searchkey": "",
        "secid": "",
        "category": "",
        "trade": "",
        "seDate": f"{_date_str(start_date)}~{_date_str(end_date)}",
        "sortName": "",
        "sortType": "",
        "isHLtitle": "true",
    }


def announcement_query_window(today: Any, last_success_date: Any = None,
                              lookback_days: int = 7) -> tuple[date, date]:
    end = _as_date(today)
    if end is None:
        raise ValueError(f"invalid today: {today!r}")
    start = end - timedelta(days=int(lookback_days))
    last = _as_date(last_success_date)
    if last is not None:
        start = max(start, last - timedelta(days=1))
    if start > end:
        start = end
    return start, end


def _query_headers() -> dict:
    return {
        "User-Agent": USER_AGENT,
        "Referer": REFERER,
        "Content-Type": "application/x-www-form-urlencoded; charset=UTF-8",
    }


def fetch_announcement_page(http_post: Callable | None = None, *, code: str, org_id: str,
                            page_num: int, start_date: Any, end_date: Any,
                            page_size: int = DEFAULT_PAGE_SIZE,
                            timeout_seconds: float = 10.0) -> dict:
    poster = http_post or default_http_post
    form = build_query_form(code, org_id, page_num, page_size, start_date, end_date)
    try:
        status, body = poster(
            QUERY_URL, form=form, headers=_query_headers(), timeout=timeout_seconds,
        )
    except Exception as exc:  # noqa: BLE001 - classified below
        if isinstance(exc, (HttpTimeoutError, TimeoutError)):
            raise AnnouncementFetchError("HTTP_TIMEOUT", str(exc)) from exc
        raise AnnouncementFetchError("HTTP_ERROR", str(exc)) from exc
    if status == 429:
        raise AnnouncementFetchError("RATE_LIMITED", "HTTP 429")
    if status != 200:
        raise AnnouncementFetchError(f"HTTP_{status}", f"HTTP {status}")
    try:
        text = body.decode("utf-8") if isinstance(body, (bytes, bytearray)) else str(body)
        payload = json.loads(text)
    except Exception as exc:  # noqa: BLE001
        raise AnnouncementFetchError("PARSE_ERROR", f"not valid JSON: {exc}") from exc
    if not isinstance(payload, dict):
        raise AnnouncementFetchError("PARSE_ERROR", "announcement payload is not an object")
    announcements = payload.get("announcements")
    if announcements is None and _to_int(payload.get("totalAnnouncement")) == 0:
        # CNINFO returns announcements:null when the valid query has zero rows
        # (totalAnnouncement=0); this is an empty result, not a parse failure.
        payload["announcements"] = []
    elif not isinstance(announcements, list):
        raise AnnouncementFetchError("PARSE_ERROR", "response missing announcements array")
    return payload


@dataclass
class AnnouncementQueryResult:
    items: list[dict] = field(default_factory=list)
    pages_fetched: int = 0
    total_announcements: int = 0
    truncated: bool = False


def query_code_announcements(http_post: Callable | None = None, *, code: str, org_id: str,
                             start_date: Any, end_date: Any, page_cap: int = 5,
                             page_size: int = DEFAULT_PAGE_SIZE,
                             timeout_seconds: float = 10.0,
                             sleep_fn: Callable[[float], None] | None = None,
                             request_interval_seconds: float = 0.0) -> AnnouncementQueryResult:
    """Query one code page by page; cap pages and expose truncation instead of hiding it."""
    cap = max(1, int(page_cap))
    first = fetch_announcement_page(
        http_post, code=code, org_id=org_id, page_num=1, start_date=start_date,
        end_date=end_date, page_size=page_size, timeout_seconds=timeout_seconds,
    )
    items = list(first.get("announcements") or [])
    total = _to_int(first.get("totalAnnouncement"))
    if total is None or (total == 0 and items):
        total = len(items)
    pages = max(1, math.ceil(total / page_size)) if total > 0 else 1
    truncated = pages > cap
    pages_to_fetch = min(pages, cap)
    for page_num in range(2, pages_to_fetch + 1):
        if sleep_fn is not None and request_interval_seconds > 0:
            sleep_fn(request_interval_seconds)
        payload = fetch_announcement_page(
            http_post, code=code, org_id=org_id, page_num=page_num,
            start_date=start_date, end_date=end_date, page_size=page_size,
            timeout_seconds=timeout_seconds,
        )
        items.extend(list(payload.get("announcements") or []))
    return AnnouncementQueryResult(
        items=items, pages_fetched=pages_to_fetch, total_announcements=total,
        truncated=truncated,
    )


# ------------------------------------------------------------ item normalizers

def validate_detail_url(url: str) -> str:
    parsed = urlparse(str(url or ""))
    if parsed.scheme not in ("http", "https") or (parsed.hostname or "").lower() != DETAIL_HOST:
        raise AnnouncementItemError("URL_INVALID", f"detail url host not allowed: {url!r}")
    return url


def build_detail_url(code: str, announcement_id: str, org_id: str, announcement_ms: Any) -> str:
    query = urlencode([
        ("stockCode", code),
        ("announcementId", announcement_id),
        ("orgId", org_id),
        ("announcementTime", str(announcement_ms)),
    ])
    url = f"{DETAIL_URL_PREFIX}?{query}"
    return validate_detail_url(url)


def normalize_pdf_url(adjunct_url: Any) -> str | None:
    if adjunct_url is None:
        return None
    raw = str(adjunct_url).strip()
    if not raw:
        return None
    if raw.startswith("//"):
        raw = "http:" + raw
    parsed = urlparse(raw)
    if parsed.scheme:
        if parsed.scheme in ("http", "https") and (parsed.hostname or "").lower() == PDF_HOST:
            return raw
        return None
    return PDF_URL_PREFIX + raw.lstrip("/")


def clean_excerpt(content: Any) -> str | None:
    if content is None:
        return None
    text = str(content)
    if not text.strip():
        return None
    text = re.sub(r"<[^>]+>", " ", text)
    text = html.unescape(text)
    text = " ".join(text.split())
    if not text:
        return None
    return text[:1000]


@dataclass
class AnnouncementRaw:
    announcement_id: str
    code: str
    title: str
    published_at: datetime
    fetched_at: datetime
    content_hash: str
    data: dict

    def to_data(self) -> dict:
        return self.data


def normalize_announcement(item: Any, *, query_code: str, org_id: str,
                           fetched_at: datetime) -> AnnouncementRaw:
    if not isinstance(item, dict):
        raise AnnouncementItemError("INVALID", "announcement item is not an object")
    announcement_id = str(item.get("announcementId") or "").strip()
    title = str(item.get("announcementTitle") or "").strip()
    ms = _to_int(item.get("announcementTime"))
    if not announcement_id or not title or ms is None or ms <= 0:
        raise AnnouncementItemError("INVALID", "missing announcementId/title/announcementTime")
    title = title[:500]
    sec_code = str(item.get("secCode") or "").strip()
    if sec_code != str(query_code):
        raise AnnouncementItemError(
            "CODE_MISMATCH", f"secCode {sec_code!r} != query code {query_code!r}",
        )
    published_at = _ms_to_datetime(ms)
    ft = to_cst(fetched_at)
    if published_at > ft + timedelta(seconds=FUTURE_TOLERANCE_SECONDS):
        raise AnnouncementItemError("ANNOUNCEMENT_TIME_FUTURE", "publishedAt more than 60s ahead of fetchedAt")
    item_org = str(item.get("orgId") or "").strip() or str(org_id)
    url = build_detail_url(sec_code, announcement_id, item_org, ms)
    pdf_url = normalize_pdf_url(item.get("adjunctUrl"))
    digest = content_hash(announcement_id, title, published_at, pdf_url)
    source_category = (
        str(item.get("announcementTypeName") or "").strip()
        or str(item.get("announcementType") or "").strip()
    )
    if source_category:
        category: str | None = source_category[:64]
        category_method: str | None = "SOURCE"
        category_rule_version: str | None = None
    else:
        category = classify_title(title)
        category_method = "KEYWORD_V1" if category else None
        category_rule_version = CATEGORY_RULE_VERSION if category else None
    data = {
        "announcementId": announcement_id,
        "source": SOURCE,
        "code": sec_code,
        "codes": [sec_code],
        "title": title,
        "url": url,
        "pdfUrl": pdf_url,
        "publishedAt": iso_cst(published_at),
        "publishedAtPrecision": "DATE",
        "fetchedAt": iso_cst(ft),
        "contentHash": digest,
        "excerpt": clean_excerpt(item.get("announcementContent")),
        "category": category,
        "categoryMethod": category_method,
        "categoryRuleVersion": category_rule_version,
        "isPoc": True,
    }
    return AnnouncementRaw(
        announcement_id=announcement_id, code=sec_code, title=title,
        published_at=published_at, fetched_at=ft, content_hash=digest, data=data,
    )


@dataclass
class ParsedAnnouncements:
    items: list[AnnouncementRaw] = field(default_factory=list)
    raw_count: int = 0
    skipped_invalid: int = 0
    skipped_mismatch: int = 0
    skipped_future: int = 0
    skipped_url_invalid: int = 0
    skipped_duplicate: int = 0
    error_codes: list[str] = field(default_factory=list)
    all_invalid: bool = False

    @property
    def skipped_total(self) -> int:
        return (self.skipped_invalid + self.skipped_mismatch + self.skipped_future
                + self.skipped_url_invalid + self.skipped_duplicate)


def parse_announcement_items(items: Sequence[Any], *, query_code: str, org_id: str,
                             fetched_at: datetime, seen_ids: set | None = None) -> ParsedAnnouncements:
    result = ParsedAnnouncements(raw_count=len(items))
    seen = seen_ids if seen_ids is not None else set()
    for item in items:
        try:
            raw = normalize_announcement(
                item, query_code=query_code, org_id=org_id, fetched_at=fetched_at,
            )
        except AnnouncementItemError as exc:
            if exc.code == "INVALID":
                result.skipped_invalid += 1
            elif exc.code == "CODE_MISMATCH":
                result.skipped_mismatch += 1
            elif exc.code == "ANNOUNCEMENT_TIME_FUTURE":
                result.skipped_future += 1
                result.error_codes.append("ANNOUNCEMENT_TIME_FUTURE")
            elif exc.code == "URL_INVALID":
                result.skipped_url_invalid += 1
                result.error_codes.append("URL_INVALID")
            else:
                result.skipped_invalid += 1
            continue
        if raw.announcement_id in seen:
            result.skipped_duplicate += 1
            continue
        seen.add(raw.announcement_id)
        result.items.append(raw)
    if items and result.skipped_invalid == len(items):
        result.all_invalid = True
        result.error_codes.append("PARSE_ERROR")
    return result


def filter_unpublished(announcements: Iterable[AnnouncementRaw],
                       cursor: dict | None) -> tuple[list[AnnouncementRaw], int]:
    """Drop announcements already published for this exact code+content hash."""
    keys = set(published_keys(cursor))
    kept: list[AnnouncementRaw] = []
    skipped = 0
    for ann in announcements:
        key = published_key(ann.announcement_id, ann.code, ann.content_hash)
        if key in keys:
            skipped += 1
            continue
        kept.append(ann)
    return kept, skipped
