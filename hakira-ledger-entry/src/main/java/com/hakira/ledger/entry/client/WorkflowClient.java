package com.hakira.ledger.entry.client;

import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import java.util.Map;

/**
 * Flowable 审批服务客户端（PHASE1-03）。
 * 使用可配置 URL，避免 Feign 契约在不同 Spring Cloud 版本下的兼容问题。
 */
@Component
@RequiredArgsConstructor
public class WorkflowClient {

    private final RestTemplate restTemplate;

    @Value("${workflow.url:http://localhost:8085}")
    private String workflowUrl;

    public Map<String, Object> start(Map<String, Object> body) {
        return post("/workflow/approval/start", body);
    }

    public Map<String, Object> completeByEntry(String entryId, boolean approved) {
        return post("/workflow/approval/complete-by-entry/" + entryId + "?approved=" + approved, null);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> post(String path, Map<String, Object> body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        Map<String, Object> response = restTemplate.postForObject(
                workflowUrl + path, new HttpEntity<>(body, headers), Map.class);
        return response == null ? Map.of() : response;
    }
}
