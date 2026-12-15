package com.hakira.ledger.entry.tradeevent;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * PHASE2-04 交易事件 Kafka 消费者（entry）：topic 默认 trade-events，消费组默认 entry-trade-booking。
 */
@Component
@Slf4j
@RequiredArgsConstructor
@ConditionalOnProperty(name = "trade.events.kafka.enabled", havingValue = "true", matchIfMissing = true)
public class TradeEventConsumer {

    private final TradeEventBookingService tradeEventBookingService;

    @KafkaListener(
            topics = "${trade.events.topic:trade-events}",
            groupId = "${spring.kafka.consumer.group-id:entry-trade-booking}")
    public void onEvent(String payload) {
        try {
            tradeEventBookingService.process(payload);
        } catch (Exception e) {
            log.error("交易事件消费异常: payload={}", payload, e);
        }
    }
}
