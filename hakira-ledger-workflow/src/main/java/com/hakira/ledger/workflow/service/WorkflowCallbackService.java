package com.hakira.ledger.workflow.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 审批完成后回调 entry 更新凭证状态。
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class WorkflowCallbackService {

    private final RestTemplate restTemplate;

    @Value("${hakira.entry.url:http://localhost:9020}")
    private String entryUrl;

    @Value("${hakira.entry.callback-token:hakira-workflow-dev}")
    private String callbackToken;

    public void callback(String entryId, boolean approved, String processInstanceId) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("entryId", entryId);
        body.put("approved", approved);
        body.put("processInstanceId", processInstanceId);

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-Workflow-Token", callbackToken);

        String url = entryUrl + "/entry/internal/approval/callback";
        try {
            ResponseEntity<Map> response = restTemplate.postForEntity(
                    url, new HttpEntity<>(body, headers), Map.class);
            Object code = response.getBody() == null ? null : response.getBody().get("resultCode");
            if (!response.getStatusCode().is2xxSuccessful() || !"0".equals(String.valueOf(code))) {
                throw new IllegalStateException("entry 审批回调失败: " + response.getBody());
            }
            log.info("审批回调成功: entryId={}, approved={}, processInstanceId={}",
                    entryId, approved, processInstanceId);
        } catch (Exception e) {
            log.error("审批回调失败: entryId={}, approved={}", entryId, approved, e);
            throw new IllegalStateException("审批已提交但 entry 回调失败，请重试回调: " + e.getMessage(), e);
        }
    }
}
