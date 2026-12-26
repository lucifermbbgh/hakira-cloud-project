package com.hakira.ledger.quant.alert.service;

import com.hakira.ledger.quant.alert.mapper.AlertDispositionMapper;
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

/** PHASE3-03 B1 outbox → Kafka alert-events relay（@Scheduled，约 2s，批量 50，3 次重试置 FAILED）。 */
@Component
@Slf4j
@RequiredArgsConstructor
public class AlertEventRelay {

    private final AlertDispositionMapper dispositionMapper;
    private final KafkaTemplate<String, String> kafkaTemplate;

    @Value("${alert.events.relay-enabled:true}")
    private boolean enabled;

    @Value("${alert.events.topic:alert-events}")
    private String topic;

    @Value("${alert.events.relay-batch-size:50}")
    private int batchSize;

    @Value("${alert.events.max-retries:3}")
    private int maxRetries;

    @Scheduled(fixedDelayString = "${alert.events.relay-interval-ms:2000}")
    public void scheduledRelay() {
        if (!enabled) return;
        try {
            Map<String, Object> result = relay();
            if (!Integer.valueOf(0).equals(result.get("sent"))) log.info("alert-events outbox 投递: {}", result);
        } catch (Exception e) {
            log.warn("alert-events outbox 投递调度异常: {}", e.getMessage());
        }
    }

    /** 扫描 NEW 事件并投递，返回 {scanned, sent, failed}。 */
    public synchronized Map<String, Object> relay() {
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("scanned", 0);
        summary.put("sent", 0);
        summary.put("failed", 0);
        if (!enabled) { summary.put("enabled", false); return summary; }
        List<Map<String, Object>> events = dispositionMapper.selectPendingOutbox(batchSize);
        int sent = 0;
        int failed = 0;
        if (events != null) for (Map<String, Object> event : events) {
            String eventId = String.valueOf(event.get("eventId"));
            String payload = String.valueOf(event.get("payload"));
            String dedupeKey = event.get("dedupeKey") == null ? eventId : String.valueOf(event.get("dedupeKey"));
            int retryCount = event.get("retryCount") == null ? 0 : ((Number) event.get("retryCount")).intValue();
            try {
                kafkaTemplate.send(topic, dedupeKey, payload).get(5, TimeUnit.SECONDS);
                dispositionMapper.markOutboxSent(eventId);
                sent++;
            } catch (Exception e) {
                int next = retryCount + 1;
                String status = next >= maxRetries ? "FAILED" : "NEW";
                String error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                dispositionMapper.markOutboxAttempt(eventId, next, status, error.length() > 500 ? error.substring(0, 500) : error);
                failed++;
                log.warn("alert-events outbox 投递失败: eventId={}, retry={}, status={}, error={}", eventId, next, status, error);
            }
        }
        summary.put("scanned", events == null ? 0 : events.size());
        summary.put("sent", sent);
        summary.put("failed", failed);
        return summary;
    }
}
