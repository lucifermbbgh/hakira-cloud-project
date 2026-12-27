package com.hakira.ledger.quant.evaluation.model;

import com.hakira.ledger.quant.evaluation.support.EvaluationSupport;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** PHASE3-09 评估计划：从已登记冻结的 quant_experiment 行解析（只读，不修改）。 */
public class EvaluationPlan {
    public String experimentId;
    public String experimentGroupId;
    public Integer versionNo;
    public String title;
    public String hypothesis;
    public String falsificationCondition;
    public String primaryMetric;
    public String criteriaOperator;
    public BigDecimal criteriaThreshold;
    public String criteriaThresholdText;
    public int minSamples;
    public String sampleUnit;
    public LocalDate windowStartDate;
    public LocalDate windowEndDate;
    public LocalDate effectiveWindowEnd;
    public LocalDate registeredDate;
    public LocalDateTime registeredAt;
    public String registeredBy;
    public String definitionHash;
    public String datasetVersionId;
    public String universeSnapshotId;
    public String strategyVersionId;
    public String backtestRunId;
    public Map<String, Object> benchmark;
    public Map<String, Object> exclusionRules;
    public Map<String, Object> stoppingRules;
    public boolean excludeBackfill;
    public boolean excludeCancelled;
    public boolean excludeManualOverride;
    public LocalDate stopAfterDate;
    public BigDecimal stopIfDrawdownExceeds;
    public Integer stopIfLossStreak;
    public List<Map<String, Object>> experimentWarnings = new ArrayList<>();
    public List<String> experimentLimitations = new ArrayList<>();

    @SuppressWarnings("unchecked")
    public static EvaluationPlan from(Map<String, Object> e) {
        EvaluationPlan p = new EvaluationPlan();
        p.experimentId = EvaluationSupport.str(e.get("experiment_id"));
        p.experimentGroupId = EvaluationSupport.str(e.get("experiment_group_id"));
        p.versionNo = EvaluationSupport.integer(e.get("version_no"));
        p.title = EvaluationSupport.str(e.get("title"));
        p.hypothesis = EvaluationSupport.str(e.get("hypothesis"));
        p.falsificationCondition = EvaluationSupport.str(e.get("falsification_condition"));
        p.primaryMetric = EvaluationSupport.str(e.get("primary_metric"));
        p.minSamples = EvaluationSupport.intVal(e.get("min_samples"), 0);
        p.sampleUnit = EvaluationSupport.str(e.get("sample_unit"));
        p.windowStartDate = EvaluationSupport.date(e.get("window_start_date"));
        p.windowEndDate = EvaluationSupport.date(e.get("window_end_date"));
        p.registeredAt = EvaluationSupport.dateTime(e.get("registered_at"));
        p.registeredDate = p.registeredAt == null ? null : p.registeredAt.toLocalDate();
        p.registeredBy = EvaluationSupport.str(e.get("registered_by"));
        p.definitionHash = EvaluationSupport.str(e.get("definition_hash"));
        p.datasetVersionId = EvaluationSupport.str(e.get("dataset_version_id"));
        p.universeSnapshotId = EvaluationSupport.str(e.get("universe_snapshot_id"));
        p.strategyVersionId = EvaluationSupport.str(e.get("strategy_version_id"));
        p.backtestRunId = EvaluationSupport.str(e.get("backtest_run_id"));

        Map<String, Object> sc = EvaluationSupport.asMap(e.get("success_criteria_json"));
        p.criteriaOperator = EvaluationSupport.str(sc.get("operator"));
        Object thr = sc.get("threshold");
        p.criteriaThresholdText = thr == null ? "0" : (thr instanceof BigDecimal bd ? bd.toPlainString() : String.valueOf(thr));
        p.criteriaThreshold = EvaluationSupport.dec(thr) == null ? BigDecimal.ZERO : EvaluationSupport.dec(thr);

        Object bj = e.get("benchmark_json");
        p.benchmark = (bj == null) ? null : EvaluationSupport.asMap(bj);

        Map<String, Object> spec = EvaluationSupport.asMap(e.get("spec_json"));
        Map<String, Object> ex = EvaluationSupport.asMap(spec.get("exclusionRules"));
        p.excludeBackfill = ex.containsKey("excludeBackfill") ? EvaluationSupport.bool(ex.get("excludeBackfill")) : true;
        p.excludeCancelled = ex.containsKey("excludeCancelled") ? EvaluationSupport.bool(ex.get("excludeCancelled")) : true;
        p.excludeManualOverride = ex.containsKey("excludeManualOverride") ? EvaluationSupport.bool(ex.get("excludeManualOverride")) : false;
        p.exclusionRules = new LinkedHashMap<>();
        p.exclusionRules.put("excludeBackfill", p.excludeBackfill);
        p.exclusionRules.put("excludeCancelled", p.excludeCancelled);
        p.exclusionRules.put("excludeManualOverride", p.excludeManualOverride);

        Map<String, Object> st = EvaluationSupport.asMap(spec.get("stoppingRules"));
        Object sad = st.get("stopAfterDate");
        if (sad != null && !String.valueOf(sad).isBlank()) p.stopAfterDate = LocalDate.parse(String.valueOf(sad).trim());
        p.stopIfDrawdownExceeds = EvaluationSupport.dec(st.get("stopIfDrawdownExceeds"));
        p.stopIfLossStreak = EvaluationSupport.integer(st.get("stopIfLossStreak"));
        p.stoppingRules = new LinkedHashMap<>();
        p.stoppingRules.put("stopAfterDate", p.stopAfterDate == null ? null : p.stopAfterDate.toString());
        p.stoppingRules.put("stopIfDrawdownExceeds", p.stopIfDrawdownExceeds == null ? null : p.stopIfDrawdownExceeds.stripTrailingZeros().toPlainString());
        p.stoppingRules.put("stopIfLossStreak", p.stopIfLossStreak);

        p.effectiveWindowEnd = (p.stopAfterDate != null && p.stopAfterDate.isBefore(p.windowEndDate)) ? p.stopAfterDate : p.windowEndDate;
        p.experimentWarnings = EvaluationSupport.mapList(e.get("warnings_json"));
        p.experimentLimitations = EvaluationSupport.stringList(e.get("limitations_json"));
        return p;
    }

    public String successCriteriaOperator() { return criteriaOperator; }
    public BigDecimal successCriteriaThreshold() { return criteriaThreshold; }
    public boolean stopAfterDateTruncates() {
        return stopAfterDate != null && windowEndDate != null && stopAfterDate.isBefore(windowEndDate);
    }
}
