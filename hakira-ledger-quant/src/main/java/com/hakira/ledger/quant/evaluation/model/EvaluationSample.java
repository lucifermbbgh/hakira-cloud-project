package com.hakira.ledger.quant.evaluation.model;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** PHASE3-09 逐决策样本快照（in-memory 模型；映射到 quant_evaluation_sample）。 */
public class EvaluationSample {
    public String decisionId;
    public LocalDate decisionDate;
    public String accountId;
    public String source;
    public String disposition;
    public String dispositionReason;
    public boolean excluded;
    public List<String> exclusionReasons = new ArrayList<>();
    public boolean formalEligible;
    public List<String> formalReasons = new ArrayList<>();
    public boolean inFormalSample;
    public boolean inMetric;
    public String reviewId;
    public LocalDate reviewDate;
    public BigDecimal netReturn;
    public BigDecimal netPnl;
    public BigDecimal benchmarkReturn;
    public BigDecimal excessReturn;
    public BigDecimal reviewBenchmarkReturn;
    public BigDecimal mae;
    public BigDecimal mfe;
    public BigDecimal fees;
    public BigDecimal buyAmount;
    public BigDecimal sellAmount;
    public BigDecimal totalBudget;
    public Boolean win;
    public String pairKey;
    /** 最新（≤ asOfEnd）复盘审核 process_verdict=DEVIATION；仅用于 comparison.deviationCount，不写入样本表。 */
    public boolean manualOverrideFlag;

    /** sampleDigest 的规范字段（顺序固定；与详设 §5.2 字段清单一致）。 */
    public Map<String, Object> toDigestMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("decisionId", decisionId);
        m.put("decisionDate", decisionDate == null ? null : decisionDate.toString());
        m.put("accountId", accountId);
        m.put("source", source);
        m.put("disposition", disposition);
        m.put("dispositionReason", dispositionReason);
        m.put("excluded", excluded);
        m.put("exclusionReasons", exclusionReasons == null ? new ArrayList<>() : exclusionReasons);
        m.put("formalEligible", formalEligible);
        m.put("formalReasons", formalReasons == null ? new ArrayList<>() : formalReasons);
        m.put("inFormalSample", inFormalSample);
        m.put("inMetric", inMetric);
        m.put("reviewId", reviewId);
        m.put("reviewDate", reviewDate == null ? null : reviewDate.toString());
        m.put("netReturn", netReturn);
        m.put("netPnl", netPnl);
        m.put("benchmarkReturn", benchmarkReturn);
        m.put("excessReturn", excessReturn);
        m.put("reviewBenchmarkReturn", reviewBenchmarkReturn);
        m.put("mae", mae);
        m.put("mfe", mfe);
        m.put("win", win);
        m.put("fees", fees);
        m.put("buyAmount", buyAmount);
        m.put("sellAmount", sellAmount);
        m.put("totalBudget", totalBudget);
        m.put("pairKey", pairKey);
        return m;
    }
}
