package com.hakira.ledger.spark.b3;

import java.util.LinkedHashMap;
import java.util.Map;

public record MarketQualityResult(String ruleCode, String severity, String status,
                                  long checkedCount, long failedCount, String detail) {
    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ruleCode", ruleCode); m.put("severity", severity); m.put("status", status);
        m.put("checkedCount", checkedCount); m.put("failedCount", failedCount); m.put("detail", detail);
        return m;
    }
}
