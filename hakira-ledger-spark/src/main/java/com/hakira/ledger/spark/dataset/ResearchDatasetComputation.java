package com.hakira.ledger.spark.dataset;

import java.util.List;
import java.util.Map;

/** DatasetVersion 构建的不可变计算结果（只读计算结果 + 将要写入的 manifest）。 */
public record ResearchDatasetComputation(
        List<ComponentManifest> components,
        long rowCount,
        String checksum,
        List<ResearchDatasetQualityRules.RuleResult> rules,
        String qualityStatus,
        List<ResearchDatasetCoverage.DailyCoverage> coverage,
        Map<String, Object> coverageSummary,
        Map<String, Object> sourceRefs) {

    public record ComponentManifest(String componentType, long rowCount, Long distinctCodeCount,
                                    String checksum, String qualityStatus) {}
}
