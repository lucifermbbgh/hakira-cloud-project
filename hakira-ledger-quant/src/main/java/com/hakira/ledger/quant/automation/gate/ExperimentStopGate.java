package com.hakira.ledger.quant.automation.gate;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** stopping 停止闸：quant_daily_experiment_stop 有行 OR 任一 3-09 报告 stopping_json.fired=true。 */
@Component
public class ExperimentStopGate {
    private final JdbcTemplate jdbc;
    public ExperimentStopGate(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public boolean isStopped(String experimentId) {
        if (experimentId == null || experimentId.isBlank()) return false;
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM (SELECT 1 FROM quant_daily_experiment_stop WHERE experiment_id = ? " +
                "UNION ALL SELECT 1 FROM quant_evaluation_report WHERE experiment_id = ? " +
                "AND COALESCE(JSON_UNQUOTE(JSON_EXTRACT(stopping_json, '$.fired')), 'false') = 'true') x",
                Integer.class, experimentId, experimentId);
        return n != null && n > 0;
    }

    public Map<String, Object> details(String experimentId) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("experimentId", experimentId);
        out.put("stopped", isStopped(experimentId));
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT experiment_id, stopped_at, report_id, report_hash, triggered_json FROM quant_daily_experiment_stop WHERE experiment_id = ?", experimentId);
        if (!rows.isEmpty()) out.put("stop", rows.get(0));
        return out;
    }
}
