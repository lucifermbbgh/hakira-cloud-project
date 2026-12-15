package com.hakira.ledger.trade.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hakira.ledger.trade.mapper.TradeEventMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * 交易事件 outbox 投递器（PHASE2-04）。
 * <p>
 * 定时扫描 NEW 事件并按 eventId 投递 Kafka（topic 默认 trade-events）；
 * 失败累加 retry_count 并记录 last_error，达到 max-retries 置 FAILED（死信可查）；
 * 支持按 eventId 重放（reset → NEW → 立即投递），entry 侧以 eventId + fillId 幂等。
 */
@Component
@Slf4j
@RequiredArgsConstructor
public class TradeEventOutboxRelay {

    private final TradeEventMapper tradeEventMapper;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final ObjectMapper objectMapper;

    @Value("${trade.events.enabled:true}")
    private boolean enabled;

    @Value("${trade.events.topic:trade-events}")
    private String topic;

    @Value("${trade.events.relay-batch-size:50}")
    private int batchSize;

    @Value("${trade.events.max-retries:3}")
    private int maxRetries;

    @Scheduled(fixedDelayString = "${trade.events.relay-interval-ms:2000}")
    public void scheduledRelay() {
        if (!enabled) {
            return;
        }
        try {
            Map<String, Object> result = relay();
            if (!Integer.valueOf(0).equals(result.get("sent"))) {
                log.info("outbox 投递: {}", result);
            }
        } catch (Exception e) {
            log.warn("outbox 投递调度异常: {}", e.getMessage());
        }
    }

    /** 扫描 NEW 事件并投递，返回 {scanned, sent, failed}。 */
    public synchronized Map<String, Object> relay() {
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("scanned", 0);
        summary.put("sent", 0);
        summary.put("failed", 0);
        if (!enabled) {
            summary.put("enabled", false);
            return summary;
        }
        List<Map<String, Object>> events = tradeEventMapper.selectPending(batchSize);
        int sent = 0;
        int failed = 0;
        for (Map<String, Object> event : events) {
            String eventId = String.valueOf(event.get("eventId"));
            String payload = String.valueOf(event.get("payload"));
            int retryCount = event.get("retryCount") == null ? 0 : ((Number) event.get("retryCount")).intValue();
            try {
                kafkaTemplate.send(topic, eventId, payload).get(5, TimeUnit.SECONDS);
                tradeEventMapper.markSent(eventId);
                sent++;
            } catch (Exception e) {
                int next = retryCount + 1;
                String status = next >= maxRetries ? "FAILED" : "NEW";
                String error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                tradeEventMapper.markAttempt(eventId, next, status, error.length() > 500 ? error.substring(0, 500) : error);
                failed++;
                log.warn("outbox 投递失败: eventId={}, retry={}, status={}, error={}", eventId, next, status, error);
            }
        }
        summary.put("scanned", events.size());
        summary.put("sent", sent);
        summary.put("failed", failed);
        return summary;
    }

    /** 按 eventId 重放：重置为 NEW 并立即投递。 */
    public Map<String, Object> replay(String eventId) {
        Map<String, Object> event = tradeEventMapper.selectEvent(eventId);
        if (event == null) {
            throw new IllegalArgumentException("事件不存在: " + eventId);
        }
        tradeEventMapper.resetForReplay(eventId);
        Map<String, Object> summary = relay();
        summary.put("eventId", eventId);
        return summary;
    }
}
