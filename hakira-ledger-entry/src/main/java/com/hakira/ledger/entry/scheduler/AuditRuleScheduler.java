package com.hakira.ledger.entry.scheduler;

import com.hakira.ledger.entry.service.AuditRuleService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 审计规则定时任务：默认每 5 分钟跑一次，可用配置关闭或调整间隔。
 */
@Component
@EnableScheduling
@RequiredArgsConstructor
@Slf4j
public class AuditRuleScheduler {

    private final AuditRuleService auditRuleService;

    @Value("${audit.rule.enabled:true}")
    private boolean enabled;

    @Scheduled(initialDelayString = "${audit.rule.initial-delay-ms:60000}",
            fixedDelayString = "${audit.rule.interval-ms:300000}")
    public void run() {
        if (!enabled) {
            return;
        }
        try {
            auditRuleService.runAll("scheduler");
        } catch (Exception e) {
            log.error("审计定时任务失败", e);
        }
    }
}
