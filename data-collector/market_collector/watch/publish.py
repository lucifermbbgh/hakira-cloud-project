"""Kafka publisher for watch events (kafka-python imported lazily)."""
from __future__ import annotations

import json
import time
from typing import Any, Callable, Sequence

TOPIC_MARKET_QUOTE = "market-quote"
TOPIC_ANNOUNCEMENT_EVENTS = "announcement-events"
KAFKA_SEND_FAILED = "KAFKA_SEND_FAILED"
DEFAULT_RETRY_BACKOFFS: tuple[float, ...] = (0.5, 1.0, 2.0)
DEFAULT_SEND_TIMEOUT_SECONDS = 10.0


class KafkaPublishError(Exception):
    """A synchronous publish failed after all retries for this payload."""

    def __init__(self, message: str = "", code: str = KAFKA_SEND_FAILED):
        super().__init__(message or code)
        self.code = code


class KafkaPublisher:
    """Synchronous publisher: acks=all, same payload retried with 0.5/1/2s backoff.

    The producer is created lazily (so importing this module never needs
    kafka-python) and is discarded after a failure so the next attempt / next
    round rebuilds a clean connection.
    """

    def __init__(self, bootstrap_servers: str | Sequence[str] = "kafka:9092", *,
                 producer_factory: Callable[..., Any] | None = None,
                 retry_backoffs: Sequence[float] = DEFAULT_RETRY_BACKOFFS,
                 send_timeout_seconds: float = DEFAULT_SEND_TIMEOUT_SECONDS,
                 sleep_fn: Callable[[float], None] | None = None):
        if isinstance(bootstrap_servers, str):
            servers = [part.strip() for part in bootstrap_servers.split(",") if part.strip()]
        else:
            servers = [str(part) for part in (bootstrap_servers or [])]
        self.bootstrap_servers = servers
        self._producer_factory = producer_factory
        self._producer: Any = None
        self._retry_backoffs = tuple(retry_backoffs or ())
        self._send_timeout = float(send_timeout_seconds)
        self._sleep = sleep_fn or time.sleep

    def _producer_class(self):
        if self._producer_factory is not None:
            return self._producer_factory
        from kafka import KafkaProducer  # lazy import: WATCH_ENABLED=0 / tests never need it
        return KafkaProducer

    def _make_producer(self):
        cls = self._producer_class()
        return cls(
            bootstrap_servers=self.bootstrap_servers,
            acks="all",
            retries=3,
            linger_ms=50,
            request_timeout_ms=10000,
            max_block_ms=10000,
        )

    def _get_producer(self):
        if self._producer is None:
            self._producer = self._make_producer()
        return self._producer

    def _drop_producer(self) -> None:
        producer, self._producer = self._producer, None
        if producer is not None:
            try:
                producer.close(timeout=1)
            except Exception:  # noqa: BLE001 - best effort cleanup
                pass

    def publish(self, topic: str, key: str, payload: dict) -> None:
        """Publish one envelope and wait for ack; same payload object on every retry."""
        value = json.dumps(payload, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
        key_bytes = key.encode("utf-8") if isinstance(key, str) else bytes(key)
        last_exc: Exception | None = None
        attempts = 1 + len(self._retry_backoffs)
        for attempt in range(attempts):
            try:
                producer = self._get_producer()
                future = producer.send(topic, key=key_bytes, value=value)
                future.get(timeout=self._send_timeout)
                return
            except Exception as exc:  # noqa: BLE001 - wrapped as KafkaPublishError below
                last_exc = exc
                self._drop_producer()
                if attempt < len(self._retry_backoffs):
                    self._sleep(self._retry_backoffs[attempt])
        raise KafkaPublishError(
            f"kafka send failed topic={topic} key={key}: {last_exc}",
        ) from last_exc

    def close(self) -> None:
        self._drop_producer()
