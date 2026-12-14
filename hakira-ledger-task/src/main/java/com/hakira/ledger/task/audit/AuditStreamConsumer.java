package com.hakira.ledger.task.audit;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.time.OffsetDateTime;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * PHASE1-06 审计流式作业：
 * Kafka 审计事件 → 实时规则 → audit_finding。
 *
 * 一期只做审计作业，不引入 Flink/Spark 集群；平台化放二期。
 */
@Component
@Slf4j
@RequiredArgsConstructor
@ConditionalOnProperty(name = "audit.kafka.enabled", havingValue = "true", matchIfMissing = true)
public class AuditStreamConsumer {

    private static final Set<String> HIGH_RISK_OPERATIONS =
            Set.of("REVERSE_ENTRY", "VOID_ENTRY", "APPROVAL_CALLBACK");

    private final JdbcTemplate businessJdbcTemplate;
    private final ObjectMapper objectMapper;

    @KafkaListener(
            topics = "${audit.kafka.topic:audit-events}",
            groupId = "${spring.kafka.consumer.group-id:audit-stream-task}")
    public void onEvent(String payload) {
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> event = objectMapper.readValue(payload, Map.class);
            String operation = String.valueOf(event.getOrDefault("operation", ""));
            String entityType = String.valueOf(event.getOrDefault("entityType", "UNKNOWN"));
            String entityId = String.valueOf(event.getOrDefault("entityId", ""));
            String detail = String.valueOf(event.getOrDefault("detail", ""));
            String operator = String.valueOf(event.getOrDefault("operator", "system"));

            if (HIGH_RISK_OPERATIONS.contains(operation)) {
                upsertFinding("STREAM-001", "高危操作实时审计", "HIGH",
                        entityType, entityId,
                        "实时审计命中：" + operation + "，操作人=" + operator + "，详情=" + detail);
            }

            int hour = parseHour(event.get("occurredAt"));
            if (HIGH_RISK_OPERATIONS.contains(operation) && (hour < 6 || hour >= 22)) {
                upsertFinding("STREAM-002", "非工作时间高危操作", "HIGH",
                        entityType, entityId,
                        "非工作时间高危操作：hour=" + hour + "，operation=" + operation);
            }
        } catch (Exception e) {
            log.error("审计流式事件处理失败: payload={}", payload, e);
        }
    }

    private int parseHour(Object occurredAt) {
        try {
            return OffsetDateTime.parse(String.valueOf(occurredAt)).getHour();
        } catch (Exception e) {
            return OffsetDateTime.now().getHour();
        }
    }

    private void upsertFinding(String ruleCode, String ruleName, String severity,
                               String entityType, String entityId, String detail) {
        Integer exists = businessJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM audit_finding WHERE rule_code = ? AND entity_id = ? AND status = 'OPEN'",
                Integer.class, ruleCode, entityId);
        if (exists != null && exists > 0) {
            return;
        }
        String findingId = "ST-" + UUID.randomUUID().toString().replace("-", "").substring(0, 30);
        String safeDetail = detail.length() > 900 ? detail.substring(0, 900) : detail;
        businessJdbcTemplate.update(
                "INSERT INTO audit_finding(finding_id, rule_code, rule_name, severity, entity_type, entity_id, detail, status) " +
                        "VALUES(?, ?, ?, ?, ?, ?, ?, 'OPEN')",
                findingId, ruleCode, ruleName, severity, entityType, entityId, safeDetail);
        log.info("实时审计命中: rule={}, entity={}, finding={}", ruleCode, entityId, findingId);
    }
}
