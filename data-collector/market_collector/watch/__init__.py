"""PHASE3-04 B2 watch collectors (quotes + official announcements).

Importing this package has no side effects and never imports kafka-python
eagerly: the publisher imports it lazily on first use, so WATCH_ENABLED=0
or unit tests do not need the dependency installed.
"""

__all__ = [
    "scope",
    "session",
    "envelope",
    "quote_adapter",
    "announcement_adapter",
    "state",
    "publish",
    "loops",
]
