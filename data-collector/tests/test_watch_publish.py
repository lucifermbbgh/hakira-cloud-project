import json
import unittest

from market_collector.watch.publish import (
    DEFAULT_RETRY_BACKOFFS,
    TOPIC_ANNOUNCEMENT_EVENTS,
    TOPIC_MARKET_QUOTE,
    KafkaPublishError,
    KafkaPublisher,
)


class FakeFuture:
    def __init__(self, outcome):
        self.outcome = outcome
        self.timeouts = []

    def get(self, timeout=None):
        self.timeouts.append(timeout)
        if self.outcome == "get_fail":
            raise RuntimeError("broker timeout")
        return "ok"


class FakeProducer:
    def __init__(self, owner, kwargs):
        self.owner = owner
        self.kwargs = kwargs
        self.sent = []
        self.futures = []
        self.closed = 0

    def send(self, topic, key=None, value=None):
        outcome = self.owner.next_outcome()
        self.sent.append({"topic": topic, "key": key, "value": value, "outcome": outcome})
        if outcome == "send_fail":
            raise RuntimeError("send failed")
        future = FakeFuture(outcome)
        self.futures.append(future)
        return future

    def close(self, timeout=None):
        self.closed += 1


class ScriptedKafka:
    def __init__(self, outcomes=()):
        self.outcomes = list(outcomes)
        self.producers = []

    def next_outcome(self):
        return self.outcomes.pop(0) if self.outcomes else "ok"

    def factory(self, **kwargs):
        producer = FakeProducer(self, kwargs)
        self.producers.append(producer)
        return producer


class PublishTest(unittest.TestCase):
    def make(self, outcomes=(), **kwargs):
        script = ScriptedKafka(outcomes)
        sleeps = []
        publisher = KafkaPublisher(
            "kafka:9092,broker2:9092",
            producer_factory=script.factory,
            sleep_fn=sleeps.append,
            **kwargs,
        )
        return publisher, script, sleeps

    def test_success_sends_utf8_compact_json_with_producer_options(self):
        publisher, script, sleeps = self.make(["ok"])
        payload = {"eventId": "MQ-test", "type": "MARKET.QUOTE_SNAPSHOT",
                   "data": {"name": "浦发银行", "n": 1}}
        before = json.dumps(payload, ensure_ascii=False)
        publisher.publish(TOPIC_MARKET_QUOTE, "600000", payload)
        self.assertEqual(len(script.producers), 1)
        kwargs = script.producers[0].kwargs
        self.assertEqual(kwargs["bootstrap_servers"], ["kafka:9092", "broker2:9092"])
        self.assertEqual(kwargs["acks"], "all")
        self.assertEqual(kwargs["retries"], 3)
        self.assertEqual(kwargs["linger_ms"], 50)
        self.assertEqual(kwargs["request_timeout_ms"], 10000)
        self.assertEqual(kwargs["max_block_ms"], 10000)
        sent = script.producers[0].sent[0]
        self.assertEqual(sent["topic"], "market-quote")
        self.assertEqual(sent["key"], b"600000")
        self.assertIsInstance(sent["value"], bytes)
        text = sent["value"].decode("utf-8")
        self.assertIn("浦发银行", text)
        self.assertNotIn(": ", text)
        self.assertNotIn(", ", text)
        self.assertEqual(json.loads(text), payload)
        self.assertEqual(script.producers[0].futures[0].timeouts, [10.0])
        self.assertEqual(sleeps, [])
        self.assertEqual(json.dumps(payload, ensure_ascii=False), before)
        self.assertEqual(TOPIC_ANNOUNCEMENT_EVENTS, "announcement-events")

    def test_retries_reuse_same_payload_bytes_and_event_id(self):
        publisher, script, sleeps = self.make(["get_fail", "send_fail", "ok"])
        payload = {"eventId": "MQ-same", "data": {"price": "10.9"}}
        publisher.publish(TOPIC_MARKET_QUOTE, "600000", payload)
        self.assertEqual(len(script.producers), 3)
        all_sent = [sent for prod in script.producers for sent in prod.sent]
        self.assertEqual(len(all_sent), 3)
        self.assertEqual(len({sent["value"] for sent in all_sent}), 1)
        self.assertEqual(len({sent["key"] for sent in all_sent}), 1)
        for sent in all_sent:
            self.assertEqual(json.loads(sent["value"])["eventId"], "MQ-same")
            self.assertEqual(sent["topic"], "market-quote")
        self.assertEqual(sleeps, [0.5, 1.0])
        self.assertEqual([p.closed for p in script.producers], [1, 1, 0])

    def test_exhausted_retries_raise_kafka_send_failed_then_next_round_rebuilds(self):
        publisher, script, sleeps = self.make(["get_fail"] * 4)
        with self.assertRaises(KafkaPublishError) as cm:
            publisher.publish(TOPIC_MARKET_QUOTE, "600000", {"eventId": "MQ-x"})
        self.assertEqual(cm.exception.code, "KAFKA_SEND_FAILED")
        self.assertEqual(len(script.producers), 4)
        self.assertEqual(sleeps, [0.5, 1.0, 2.0])
        self.assertEqual([p.closed for p in script.producers], [1, 1, 1, 1])
        all_sent = [sent for prod in script.producers for sent in prod.sent]
        self.assertEqual(len(all_sent), 4)
        self.assertEqual(len({sent["value"] for sent in all_sent}), 1)
        script.outcomes = ["ok"]
        publisher.publish(TOPIC_ANNOUNCEMENT_EVENTS, "1224905574", {"eventId": "ANN-x"})
        self.assertEqual(len(script.producers), 5)
        self.assertEqual(script.producers[-1].sent[0]["topic"], "announcement-events")
        self.assertEqual(script.producers[-1].sent[0]["key"], b"1224905574")

    def test_custom_retry_backoffs_and_zero_backoff_single_attempt(self):
        publisher, script, sleeps = self.make(["get_fail", "ok"], retry_backoffs=())
        with self.assertRaises(KafkaPublishError):
            publisher.publish(TOPIC_MARKET_QUOTE, "600000", {"eventId": "MQ-x"})
        self.assertEqual(sleeps, [])
        self.assertEqual(len(script.producers), 1)
        self.assertEqual(len(script.producers[0].sent), 1)
        self.assertEqual(DEFAULT_RETRY_BACKOFFS, (0.5, 1.0, 2.0))

    def test_producer_creation_failure_is_retried_and_wrapped(self):
        attempts = []
        sleeps = []
        def factory(**kwargs):
            attempts.append(kwargs)
            if len(attempts) < 3:
                raise OSError("kafka not ready")
            return FakeProducer(ScriptedKafka(), kwargs)
        publisher = KafkaPublisher("kafka:9092", producer_factory=factory, sleep_fn=sleeps.append)
        publisher.publish(TOPIC_MARKET_QUOTE, "600000", {"eventId": "MQ-x", "data": {}})
        self.assertEqual(len(attempts), 3)
        self.assertEqual(sleeps, [0.5, 1.0])
        attempts.clear()
        def always_fail(**kwargs):
            attempts.append(kwargs)
            raise OSError("kafka down")
        publisher2 = KafkaPublisher("kafka:9092", producer_factory=always_fail, sleep_fn=sleeps.append)
        with self.assertRaises(KafkaPublishError) as cm:
            publisher2.publish(TOPIC_MARKET_QUOTE, "600000", {"eventId": "MQ-x"})
        self.assertEqual(cm.exception.code, "KAFKA_SEND_FAILED")
        self.assertEqual(len(attempts), 4)

    def test_constructor_is_lazy_and_close_is_idempotent(self):
        # kafka-python is intentionally not installed in the unit-test venv;
        # importing/constructing the publisher must still work (lazy import).
        publisher = KafkaPublisher("kafka:9092")
        self.assertIsNone(publisher._producer)
        publisher.close()
        self.assertIsNone(publisher._producer)
        script = ScriptedKafka(["ok", "ok"])
        publisher = KafkaPublisher("kafka:9092", producer_factory=script.factory)
        publisher.publish(TOPIC_MARKET_QUOTE, "600000", {"eventId": "MQ-1"})
        self.assertEqual(script.producers[0].closed, 0)
        publisher.close()
        self.assertEqual(script.producers[0].closed, 1)
        publisher.close()
        self.assertEqual(script.producers[0].closed, 1)
        publisher.publish(TOPIC_MARKET_QUOTE, "600000", {"eventId": "MQ-2"})
        self.assertEqual(len(script.producers), 2)


if __name__ == "__main__":
    unittest.main()
