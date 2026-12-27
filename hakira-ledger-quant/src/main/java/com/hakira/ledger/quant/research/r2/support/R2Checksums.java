package com.hakira.ledger.quant.research.r2.support;

import com.hakira.ledger.quant.research.support.ResearchSupport;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** PHASE3-08 R2 输入 checksum（逐行文本 + LF，SHA-256）；与 Spark 侧完全同文本。 */
public final class R2Checksums {
    private R2Checksums() {}

    private static String nz(Object v) { return v == null ? "" : String.valueOf(v); }
    private static String line(String k, Object v) { return k + "=" + nz(v) + "\n"; }

    public static String factorPanelInputText(String metricCode, String metricVersion, String definitionHash,
                                               String datasetVersionId, String datasetChecksum,
                                               String universeSnapshotId, String universeChecksum,
                                               LocalDate dateFrom, LocalDate dateTo) {
        StringBuilder sb = new StringBuilder();
        sb.append("FACTOR_PANEL_INPUT_V1\n");
        sb.append(line("metricCode", metricCode));
        sb.append(line("metricVersion", metricVersion));
        sb.append(line("definitionHash", definitionHash));
        sb.append(line("datasetVersionId", datasetVersionId));
        sb.append(line("datasetChecksum", datasetChecksum));
        sb.append(line("universeSnapshotId", universeSnapshotId));
        sb.append(line("universeChecksum", universeChecksum));
        sb.append(line("dateFrom", dateFrom));
        sb.append(line("dateTo", dateTo));
        sb.append(line("engineVersion", "spark-factor-v1"));
        return sb.toString();
    }

    public static String factorPanelInput(String metricCode, String metricVersion, String definitionHash,
                                           String datasetVersionId, String datasetChecksum,
                                           String universeSnapshotId, String universeChecksum,
                                           LocalDate dateFrom, LocalDate dateTo) {
        return ResearchSupport.sha256Hex(factorPanelInputText(metricCode, metricVersion, definitionHash, datasetVersionId,
                datasetChecksum, universeSnapshotId, universeChecksum, dateFrom, dateTo));
    }

    private static String horizonsCsv(List<Integer> horizons) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < horizons.size(); i++) { if (i > 0) sb.append(','); sb.append(horizons.get(i)); }
        return sb.toString();
    }

    public static String factorValidationInputText(String panelId, String panelInputChecksum, String metricCode,
                                                    String metricVersion, String definitionHash, LocalDate dateFrom,
                                                    LocalDate dateTo, List<Integer> horizons, int quantileCount,
                                                    int minObs, int minDates) {
        StringBuilder sb = new StringBuilder();
        sb.append("FACTOR_VALIDATION_INPUT_V1\n");
        sb.append(line("panelId", panelId));
        sb.append(line("panelInputChecksum", panelInputChecksum));
        sb.append(line("metricCode", metricCode));
        sb.append(line("metricVersion", metricVersion));
        sb.append(line("definitionHash", definitionHash));
        sb.append(line("dateFrom", dateFrom));
        sb.append(line("dateTo", dateTo));
        sb.append(line("horizons", horizonsCsv(horizons)));
        sb.append(line("quantileCount", quantileCount));
        sb.append(line("minObs", minObs));
        sb.append(line("minDates", minDates));
        sb.append(line("forwardReturnMethod", "NEXT_OPEN_TO_CLOSE_V1"));
        sb.append(line("engineVersion", "spark-validation-v1"));
        return sb.toString();
    }

    public static String factorValidationInput(String panelId, String panelInputChecksum, String metricCode,
                                                String metricVersion, String definitionHash, LocalDate dateFrom,
                                                LocalDate dateTo, List<Integer> horizons, int quantileCount,
                                                int minObs, int minDates) {
        return ResearchSupport.sha256Hex(factorValidationInputText(panelId, panelInputChecksum, metricCode, metricVersion,
                definitionHash, dateFrom, dateTo, horizons, quantileCount, minObs, minDates));
    }

    public static String factorCorrelationInputText(String panelAId, String panelAInputChecksum, String panelBId,
                                                     String panelBInputChecksum, LocalDate dateFrom, LocalDate dateTo,
                                                     String method, int minObs, int minDates) {
        StringBuilder sb = new StringBuilder();
        sb.append("FACTOR_CORRELATION_INPUT_V1\n");
        sb.append(line("panelAId", panelAId));
        sb.append(line("panelAInputChecksum", panelAInputChecksum));
        sb.append(line("panelBId", panelBId));
        sb.append(line("panelBInputChecksum", panelBInputChecksum));
        sb.append(line("dateFrom", dateFrom));
        sb.append(line("dateTo", dateTo));
        sb.append(line("method", method));
        sb.append(line("minObs", minObs));
        sb.append(line("minDates", minDates));
        sb.append(line("engineVersion", "spark-validation-v1"));
        return sb.toString();
    }

    public static String factorCorrelationInput(String panelAId, String panelAInputChecksum, String panelBId,
                                                 String panelBInputChecksum, LocalDate dateFrom, LocalDate dateTo,
                                                 String method, int minObs, int minDates) {
        return ResearchSupport.sha256Hex(factorCorrelationInputText(panelAId, panelAInputChecksum, panelBId,
                panelBInputChecksum, dateFrom, dateTo, method, minObs, minDates));
    }

    public static String backtestInputText(String strategyVersionId, String strategyDefinitionHash,
                                           String datasetVersionId, String datasetChecksum,
                                           String universeSnapshotId, String universeChecksum,
                                           List<Map<String, String>> panels, LocalDate startDate, LocalDate endDate,
                                           String benchmarkCode, String benchmarkMethodVersion,
                                           String benchmarkParamsCanonical, String initialPortfolioStateCanonical,
                                           String participationRateNormalized, String feeModelCanonical,
                                           String executionPolicy, String orderType, String tif, String engineVersion) {
        List<Map<String, String>> sorted = new ArrayList<>(panels == null ? List.of() : panels);
        sorted.sort(Comparator.comparing(p -> String.valueOf(p.get("panelId"))));
        StringBuilder sb = new StringBuilder();
        sb.append("BACKTEST_INPUT_V1\n");
        sb.append(line("strategyVersionId", strategyVersionId));
        sb.append(line("strategyDefinitionHash", strategyDefinitionHash));
        sb.append(line("datasetVersionId", datasetVersionId));
        sb.append(line("datasetChecksum", datasetChecksum));
        sb.append(line("universeSnapshotId", universeSnapshotId));
        sb.append(line("universeChecksum", universeChecksum));
        for (Map<String, String> p : sorted) {
            sb.append("panel|").append(nz(p.get("panelId"))).append('|').append(nz(p.get("inputChecksum"))).append('\n');
        }
        sb.append(line("startDate", startDate));
        sb.append(line("endDate", endDate));
        sb.append(line("benchmarkCode", benchmarkCode));
        sb.append(line("benchmarkMethodVersion", benchmarkMethodVersion));
        sb.append(line("benchmarkParams", benchmarkParamsCanonical));
        sb.append(line("initialPortfolioState", initialPortfolioStateCanonical));
        sb.append(line("participationRate", participationRateNormalized));
        sb.append(line("feeModel", feeModelCanonical));
        sb.append(line("executionPolicy", executionPolicy));
        sb.append(line("orderType", orderType));
        sb.append(line("tif", tif));
        sb.append(line("engineVersion", engineVersion));
        return sb.toString();
    }

    public static String backtestInput(String strategyVersionId, String strategyDefinitionHash,
                                        String datasetVersionId, String datasetChecksum,
                                        String universeSnapshotId, String universeChecksum,
                                        List<Map<String, String>> panels, LocalDate startDate, LocalDate endDate,
                                        String benchmarkCode, String benchmarkMethodVersion,
                                        String benchmarkParamsCanonical, String initialPortfolioStateCanonical,
                                        String participationRateNormalized, String feeModelCanonical,
                                        String executionPolicy, String orderType, String tif, String engineVersion) {
        return ResearchSupport.sha256Hex(backtestInputText(strategyVersionId, strategyDefinitionHash, datasetVersionId,
                datasetChecksum, universeSnapshotId, universeChecksum, panels, startDate, endDate, benchmarkCode,
                benchmarkMethodVersion, benchmarkParamsCanonical, initialPortfolioStateCanonical, participationRateNormalized,
                feeModelCanonical, executionPolicy, orderType, tif, engineVersion));
    }

    /** 便捷构造 panel 引用（用于输入 checksum 的 panel 行）。 */
    public static Map<String, String> panelRef(String panelId, String inputChecksum) {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("panelId", panelId); m.put("inputChecksum", inputChecksum);
        return m;
    }

    public static String normalizedDecimal(BigDecimal v) { return R2CanonicalJson.decimal(v); }
}
