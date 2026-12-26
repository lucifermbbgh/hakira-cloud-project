"""Small stdlib HTTP helpers for the watch collectors.

The public functions return ``(status, body_bytes)`` for every HTTP status
that produced a response (including 429/5xx so callers can classify them).
Transport failures raise typed exceptions.
"""
from __future__ import annotations

import socket
import urllib.error
import urllib.parse
import urllib.request
from typing import Any


class HttpTimeoutError(Exception):
    """Request timed out or connection could not be established in time."""


class HttpConnectionError(Exception):
    """Transport-level error without a usable HTTP response."""


def _send(request: urllib.request.Request, timeout: float) -> tuple[int, bytes]:
    try:
        with urllib.request.urlopen(request, timeout=timeout) as resp:
            return int(resp.status), resp.read()
    except urllib.error.HTTPError as exc:
        try:
            body = exc.read()
        except Exception:  # noqa: BLE001 - body is best effort
            body = b""
        return int(exc.code), body
    except urllib.error.URLError as exc:
        reason = getattr(exc, "reason", exc)
        if isinstance(reason, (TimeoutError, socket.timeout)) or "timed out" in str(reason).lower():
            raise HttpTimeoutError(str(exc)) from exc
        raise HttpConnectionError(str(exc)) from exc
    except (TimeoutError, socket.timeout) as exc:
        raise HttpTimeoutError(str(exc)) from exc
    except Exception as exc:  # noqa: BLE001 - classify every transport problem
        raise HttpConnectionError(str(exc)) from exc


def http_get(url: str, *, params: dict[str, Any] | None = None,
             headers: dict[str, str] | None = None,
             timeout: float = 10.0) -> tuple[int, bytes]:
    """GET with query params; returns (status, body bytes)."""
    if params:
        query = urllib.parse.urlencode({k: v for k, v in params.items() if v is not None})
        if query:
            url = f"{url}&{query}" if "?" in url else f"{url}?{query}"
    request = urllib.request.Request(url, headers=dict(headers or {}), method="GET")
    return _send(request, timeout)


def http_post_form(url: str, *, form: dict[str, Any] | None = None,
                   headers: dict[str, str] | None = None,
                   timeout: float = 10.0) -> tuple[int, bytes]:
    """POST application/x-www-form-urlencoded; returns (status, body bytes)."""
    body = urllib.parse.urlencode(form or {}).encode("utf-8")
    hdrs = dict(headers or {})
    hdrs.setdefault("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
    request = urllib.request.Request(url, data=body, headers=hdrs, method="POST")
    return _send(request, timeout)
