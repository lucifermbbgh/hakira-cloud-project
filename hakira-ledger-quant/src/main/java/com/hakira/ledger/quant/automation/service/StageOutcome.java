package com.hakira.ledger.quant.automation.service;

import java.util.LinkedHashMap;
import java.util.Map;

/** 单个 stage 一次 attempt 的结果。 */
public record StageOutcome(String status, String errorCode, String errorMsg, Map<String,Object> metrics) {
    public static StageOutcome success(Map<String,Object> metrics) { return new StageOutcome("SUCCESS", null, null, metrics == null ? new LinkedHashMap<>() : metrics); }
    public static StageOutcome skipped(String code, String msg, Map<String,Object> metrics) { return new StageOutcome("SKIPPED", code, msg, metrics == null ? new LinkedHashMap<>() : metrics); }
    public static StageOutcome failed(String code, String msg) { return new StageOutcome("FAILED", code, msg, new LinkedHashMap<>()); }
    public static StageOutcome failed(String code, String msg, Map<String,Object> metrics) { return new StageOutcome("FAILED", code, msg, metrics == null ? new LinkedHashMap<>() : metrics); }
}
