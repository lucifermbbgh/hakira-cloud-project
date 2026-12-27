package com.hakira.ledger.spark.r2.support;

import com.hakira.ledger.spark.r2.engine.CorrelationCalculator;
import com.hakira.ledger.spark.r2.engine.ValidationSummaryCalculator;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/** PHASE3-08 R2 输入 checksum 与验证/相关性 resultHash（逐行文本、LF 结尾、SHA-256）。 */
public final class R2Checksums {
    private R2Checksums() {}

    public static final String PANEL_ENGINE_VERSION = "spark-factor-v1";
    public static final String VALIDATION_ENGINE_VERSION = "spark-validation-v1";
    public static final String BACKTEST_ENGINE_VERSION = "spark-backtest-v1";
    public static final String FORWARD_RETURN_METHOD = "NEXT_OPEN_TO_CLOSE_V1";
    public static final String CORRELATION_METHOD = "SPEARMAN";

    public record PanelRef(String panelId, String inputChecksum) {}

    public static String sha256Hex(String text) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] bytes = md.digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(bytes.length * 2);
            for (byte b : bytes) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** stripTrailingZeros().toPlainString()；null 原样返回 null。 */
    public static String normalize(BigDecimal v) {
        return v == null ? null : v.stripTrailingZeros().toPlainString();
    }

    private static String tid(String s) { return s == null ? "" : s; }

    public static String factorPanelInput(String metricCode, String metricVersion, String definitionHash,
                                          String datasetVersionId, String datasetChecksum,
                                          String universeSnapshotId, String universeChecksum,
                                          LocalDate dateFrom, LocalDate dateTo, String engineVersion) {
        StringBuilder sb = new StringBuilder();
        sb.append("FACTOR_PANEL_INPUT_V1\n");
        sb.append("metricCode=").append(tid(metricCode)).append('\n');
        sb.append("metricVersion=").append(tid(metricVersion)).append('\n');
        sb.append("definitionHash=").append(tid(definitionHash)).append('\n');
        sb.append("datasetVersionId=").append(tid(datasetVersionId)).append('\n');
        sb.append("datasetChecksum=").append(tid(datasetChecksum)).append('\n');
        sb.append("universeSnapshotId=").append(tid(universeSnapshotId)).append('\n');
        sb.append("universeChecksum=").append(tid(universeChecksum)).append('\n');
        sb.append("dateFrom=").append(dateFrom).append('\n');
        sb.append("dateTo=").append(dateTo).append('\n');
        sb.append("engineVersion=").append(tid(engineVersion)).append('\n');
        return sha256Hex(sb.toString());
    }

    public static String factorValidationInput(String panelId, String panelInputChecksum,
                                                String metricCode, String metricVersion,
                                                String definitionHash, LocalDate dateFrom, LocalDate dateTo,
                                                List<Integer> horizons, int quantileCount, int minObs,
                                                int minDates, String forwardReturnMethod,
                                                String engineVersion) {
        List<Integer> hs = new ArrayList<>(horizons);
        hs.sort(Integer::compareTo);
        StringBuilder horizonCsv = new StringBuilder();
        for (int i = 0; i < hs.size(); i++) { if (i > 0) horizonCsv.append(','); horizonCsv.append(hs.get(i)); }
        StringBuilder sb = new StringBuilder();
        sb.append("FACTOR_VALIDATION_INPUT_V1\n");
        sb.append("panelId=").append(tid(panelId)).append('\n');
        sb.append("panelInputChecksum=").append(tid(panelInputChecksum)).append('\n');
        sb.append("metricCode=").append(tid(metricCode)).append('\n');
        sb.append("metricVersion=").append(tid(metricVersion)).append('\n');
        sb.append("definitionHash=").append(tid(definitionHash)).append('\n');
        sb.append("dateFrom=").append(dateFrom).append('\n');
        sb.append("dateTo=").append(dateTo).append('\n');
        sb.append("horizons=").append(horizonCsv).append('\n');
        sb.append("quantileCount=").append(quantileCount).append('\n');
        sb.append("minObs=").append(minObs).append('\n');
        sb.append("minDates=").append(minDates).append('\n');
        sb.append("forwardReturnMethod=").append(tid(forwardReturnMethod)).append('\n');
        sb.append("engineVersion=").append(tid(engineVersion)).append('\n');
        return sha256Hex(sb.toString());
    }

    public static String factorCorrelationInput(String panelAId, String panelAInputChecksum,
                                                String panelBId, String panelBInputChecksum,
                                                LocalDate dateFrom, LocalDate dateTo, String method,
                                                int minObs, int minDates, String engineVersion) {
        StringBuilder sb = new StringBuilder();
        sb.append("FACTOR_CORRELATION_INPUT_V1\n");
        sb.append("panelAId=").append(tid(panelAId)).append('\n');
        sb.append("panelAInputChecksum=").append(tid(panelAInputChecksum)).append('\n');
        sb.append("panelBId=").append(tid(panelBId)).append('\n');
        sb.append("panelBInputChecksum=").append(tid(panelBInputChecksum)).append('\n');
        sb.append("dateFrom=").append(dateFrom).append('\n');
        sb.append("dateTo=").append(dateTo).append('\n');
        sb.append("method=").append(tid(method)).append('\n');
        sb.append("minObs=").append(minObs).append('\n');
        sb.append("minDates=").append(minDates).append('\n');
        sb.append("engineVersion=").append(tid(engineVersion)).append('\n');
        return sha256Hex(sb.toString());
    }

    public static String backtestInput(String strategyVersionId, String strategyDefinitionHash,
                                       String datasetVersionId, String datasetChecksum,
                                       String universeSnapshotId, String universeChecksum,
                                       List<PanelRef> panels, LocalDate startDate, LocalDate endDate,
                                       String benchmarkCode, String benchmarkMethodVersion,
                                       String benchmarkParamsCanonical, String initialPortfolioStateCanonical,
                                       BigDecimal participationRate, String feeModelCanonical,
                                       String executionPolicy, String orderType, String tif,
                                       String engineVersion) {
        List<PanelRef> sorted = new ArrayList<>(panels);
        sorted.sort(Comparator.comparing(PanelRef::panelId));
        StringBuilder sb = new StringBuilder();
        sb.append("BACKTEST_INPUT_V1\n");
        sb.append("strategyVersionId=").append(tid(strategyVersionId)).append('\n');
        sb.append("strategyDefinitionHash=").append(tid(strategyDefinitionHash)).append('\n');
        sb.append("datasetVersionId=").append(tid(datasetVersionId)).append('\n');
        sb.append("datasetChecksum=").append(tid(datasetChecksum)).append('\n');
        sb.append("universeSnapshotId=").append(tid(universeSnapshotId)).append('\n');
        sb.append("universeChecksum=").append(tid(universeChecksum)).append('\n');
        for (PanelRef p : sorted) {
            sb.append("panel|").append(tid(p.panelId())).append('|')
                    .append(tid(p.inputChecksum())).append('\n');
        }
        sb.append("startDate=").append(startDate).append('\n');
        sb.append("endDate=").append(endDate).append('\n');
        sb.append("benchmarkCode=").append(tid(benchmarkCode)).append('\n');
        sb.append("benchmarkMethodVersion=").append(tid(benchmarkMethodVersion)).append('\n');
        sb.append("benchmarkParams=").append(tid(benchmarkParamsCanonical)).append('\n');
        sb.append("initialPortfolioState=").append(tid(initialPortfolioStateCanonical)).append('\n');
        sb.append("participationRate=").append(normalize(participationRate)).append('\n');
        sb.append("feeModel=").append(tid(feeModelCanonical)).append('\n');
        sb.append("executionPolicy=").append(tid(executionPolicy)).append('\n');
        sb.append("orderType=").append(tid(orderType)).append('\n');
        sb.append("tif=").append(tid(tif)).append('\n');
        sb.append("engineVersion=").append(tid(engineVersion)).append('\n');
        return sha256Hex(sb.toString());
    }

    public static String validationResultHash(String inputChecksum,
                                              List<ValidationSummaryCalculator.HorizonResult> horizons,
                                              List<ValidationSummaryCalculator.DailyResult> daily) {
        List<ValidationSummaryCalculator.HorizonResult> hs = new ArrayList<>(horizons);
        hs.sort(Comparator.comparingInt(ValidationSummaryCalculator.HorizonResult::horizonDays));
        List<ValidationSummaryCalculator.DailyResult> ds = new ArrayList<>(daily);
        ds.sort(Comparator.comparing(ValidationSummaryCalculator.DailyResult::signalDate)
                .thenComparingInt(ValidationSummaryCalculator.DailyResult::horizonDays));
        StringBuilder sb = new StringBuilder();
        sb.append("R2_VALIDATION_RESULT_V1\n");
        sb.append("inputChecksum=").append(inputChecksum).append('\n');
        for (ValidationSummaryCalculator.HorizonResult h : hs) {
            sb.append("horizon|").append(h.horizonDays()).append('|').append(h.nDates()).append('|')
                    .append(h.nObs()).append('|').append(h.nDatesQuantile()).append('|')
                    .append(sd(h.meanIc())).append('|').append(sd(h.medianIc())).append('|')
                    .append(sd(h.stdIc())).append('|').append(sd(h.icir())).append('|')
                    .append(sd(h.positiveIcRatio())).append('|').append(sd(h.meanRankIc())).append('|')
                    .append(sd(h.medianRankIc())).append('|').append(sd(h.stdRankIc())).append('|')
                    .append(sd(h.rankIcIr())).append('|').append(sd(h.positiveRankIcRatio())).append('|')
                    .append(sd(h.meanTopReturn())).append('|').append(sd(h.meanBottomReturn())).append('|')
                    .append(sd(h.meanLongShortReturn())).append('|').append(h.sampleStatus()).append('|')
                    .append(h.quantileMeanReturns() == null ? "\\N"
                            : R2CanonicalJson.canonical(h.quantileMeanReturns())).append('|')
                    .append(h.reasons() == null ? "\\N" : R2CanonicalJson.canonical(h.reasons()))
                    .append('\n');
        }
        for (ValidationSummaryCalculator.DailyResult d : ds) {
            sb.append("daily|").append(d.signalDate()).append('|').append(d.horizonDays()).append('|')
                    .append(d.entryDate() == null ? "\\N" : d.entryDate()).append('|')
                    .append(d.exitDate() == null ? "\\N" : d.exitDate()).append('|')
                    .append(d.n()).append('|').append(sd(d.ic())).append('|').append(sd(d.rankIc())).append('|')
                    .append(d.reasonCode() == null ? "\\N" : d.reasonCode()).append('|')
                    .append(sd(d.topReturn())).append('|').append(sd(d.bottomReturn())).append('|')
                    .append(sd(d.longShortReturn())).append('|')
                    .append(d.quantileReturns() == null ? "\\N"
                            : R2CanonicalJson.canonical(d.quantileReturns())).append('\n');
        }
        return sha256Hex(sb.toString());
    }

    public static String correlationResultHash(String inputChecksum, String method,
                                               CorrelationCalculator.Outcome o) {
        List<CorrelationCalculator.DailyCorr> ds = new ArrayList<>(o.daily());
        ds.sort(Comparator.comparing(CorrelationCalculator.DailyCorr::tradeDate));
        StringBuilder sb = new StringBuilder();
        sb.append("R2_CORRELATION_RESULT_V1\n");
        sb.append("inputChecksum=").append(inputChecksum).append('\n');
        sb.append("method=").append(method).append('\n');
        sb.append("nDates=").append(o.nDates()).append('\n');
        sb.append("nObs=").append(o.nObs()).append('\n');
        sb.append("meanCorr=").append(sd(o.meanCorr())).append('\n');
        sb.append("stdCorr=").append(sd(o.stdCorr())).append('\n');
        sb.append("minCorr=").append(sd(o.minCorr())).append('\n');
        sb.append("maxCorr=").append(sd(o.maxCorr())).append('\n');
        sb.append("positiveRatio=").append(sd(o.positiveRatio())).append('\n');
        sb.append("sampleStatus=").append(o.sampleStatus()).append('\n');
        for (CorrelationCalculator.DailyCorr d : ds) {
            sb.append("daily|").append(d.tradeDate()).append('|').append(d.n()).append('|')
                    .append(sd(d.corr())).append('\n');
        }
        return sha256Hex(sb.toString());
    }

    private static String sd(BigDecimal v) {
        return v == null ? "\\N" : v.toPlainString();
    }
}
