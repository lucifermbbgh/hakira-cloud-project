package com.hakira.ledger.quant.evaluation.model;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** SampleBuilder 结果：due+confirmed 的样本行（sampleCount）与整条漏斗 counts（含按 source 的三份）。 */
public class SampleBuildResult {
    public List<EvaluationSample> samples = new ArrayList<>();
    public Map<String, Object> counts = new LinkedHashMap<>();
    public Map<String, Object> countsBySource = new LinkedHashMap<>();
    public List<Map<String, Object>> warnings = new ArrayList<>();
}
