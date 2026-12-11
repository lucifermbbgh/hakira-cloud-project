package com.hakira.ledger.entry.audit;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 审计事件 Kafka 生产者（PHASE1-06）。
 * Kafka 不可用时只记录告警，不影响主业务事务。
 */
@Component
@Slf4j
@RequiredArgsConstructor
public class AuditEventPublisher {

    private final KafkaTemplate<String, String> kafkaTemplate;
    private final ObjectMapper objectMapper;

    @Value("${audit.kafka.enabled:true}")
    private boolean enabled;

    @Value("${audit.kafka.topic:audit-events}")
    private String topic;

    public void publish(String operation, String entityType, String entityId,
                        String detail, String operator) {
        if (!enabled) {
            return;
        }
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("operation", operation);
        event.put("entityType", entityType);
        event.put("entityId", entityId);
        event.put("detail", detail);
        event.put("operator", operator);
        event.put("occurredAt", OffsetDateTime.now().toString());
        try {
            String payload = objectMapper.writeValueAsString(event);
            kafkaTemplate.send(topic, entityId == null ? "unknown" : entityId, payload)
                    .whenComplete((result, ex) -> {
                        if (ex != null) {
                            log.warn("审计事件发送失败: topic={}, entityId={}", topic, entityId, ex);
                        }
                    });
        } catch (Exception e) {
            log.warn("审计事件序列化失败: entityId={}", entityId, e);
        }
    }
}
