package com.hakira.ledger.quant.research.r2.support;

import com.hakira.ledger.quant.research.support.ResearchSupport;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class R2ChecksumsTest {
    private static final LocalDate D1 = LocalDate.of(2026, 1, 5);
    private static final LocalDate D2 = LocalDate.of(2026, 12, 25);

    @Test
    void factorPanelInputTextIsStable() {
        String expected = "FACTOR_PANEL_INPUT_V1\n" +
                "metricCode=ROC20\nmetricVersion=v1\ndefinitionHash=hash1\n" +
                "datasetVersionId=DSV1\ndatasetChecksum=dschk\nuniverseSnapshotId=US1\nuniverseChecksum=uschk\n" +
                "dateFrom=2026-01-05\ndateTo=2026-12-25\nengineVersion=spark-factor-v1\n";
        assertEquals(expected, R2Checksums.factorPanelInputText("ROC20", "v1", "hash1", "DSV1", "dschk", "US1", "uschk", D1, D2));
        assertEquals(ResearchSupport.sha256Hex(expected), R2Checksums.factorPanelInput("ROC20", "v1", "hash1", "DSV1", "dschk", "US1", "uschk", D1, D2));
    }

    @Test
    void validationInputTextIsStable() {
        String expected = "FACTOR_VALIDATION_INPUT_V1\n" +
                "panelId=FP1\npanelInputChecksum=pchk\nmetricCode=ROC20\nmetricVersion=v1\ndefinitionHash=hash1\n" +
                "dateFrom=2026-01-05\ndateTo=2026-12-25\nhorizons=1,2,5\nquantileCount=5\nminObs=20\nminDates=20\n" +
                "forwardReturnMethod=NEXT_OPEN_TO_CLOSE_V1\nengineVersion=spark-validation-v1\n";
        assertEquals(expected, R2Checksums.factorValidationInputText("FP1", "pchk", "ROC20", "v1", "hash1", D1, D2, List.of(1, 2, 5), 5, 20, 20));
        assertEquals(ResearchSupport.sha256Hex(expected), R2Checksums.factorValidationInput("FP1", "pchk", "ROC20", "v1", "hash1", D1, D2, List.of(1, 2, 5), 5, 20, 20));
    }

    @Test
    void correlationInputLabelsAreFixed() {
        String expected = "FACTOR_CORRELATION_INPUT_V1\n" +
                "panelAId=FP1\npanelAInputChecksum=achk\npanelBId=FP2\npanelBInputChecksum=bchk\n" +
                "dateFrom=2026-01-05\ndateTo=2026-12-25\nmethod=SPEARMAN\nminObs=20\nminDates=20\nengineVersion=spark-validation-v1\n";
        assertEquals(expected, R2Checksums.factorCorrelationInputText("FP1", "achk", "FP2", "bchk", D1, D2, "SPEARMAN", 20, 20));
        assertEquals(ResearchSupport.sha256Hex(expected), R2Checksums.factorCorrelationInput("FP1", "achk", "FP2", "bchk", D1, D2, "SPEARMAN", 20, 20));
    }

    @Test
    void backtestInputSortsPanelsAndNormalizesRate() {
        String expected = "BACKTEST_INPUT_V1\n" +
                "strategyVersionId=SV1\nstrategyDefinitionHash=sdef\ndatasetVersionId=DSV1\ndatasetChecksum=dschk\n" +
                "universeSnapshotId=US1\nuniverseChecksum=uschk\n" +
                "panel|FP-A|chkA\npanel|FP-B|chkB\n" +
                "startDate=2026-01-05\nendDate=2026-12-25\nbenchmarkCode=IDX-000300\nbenchmarkMethodVersion=INDEX_CLOSE_V1\n" +
                "benchmarkParams={\"indexCode\":\"000300\"}\n" +
                "initialPortfolioState={\"cash\":\"100.00\",\"positions\":[]}\n" +
                "participationRate=0.1\n" +
                "feeModel={\"commissionMin\":\"5\"}\n" +
                "executionPolicy=NEXT_OPEN\norderType=MARKET\ntif=DAY\nengineVersion=spark-backtest-v1\n";
        var panels = List.of(R2Checksums.panelRef("FP-B", "chkB"), R2Checksums.panelRef("FP-A", "chkA"));
        assertEquals(expected, R2Checksums.backtestInputText("SV1", "sdef", "DSV1", "dschk", "US1", "uschk", panels, D1, D2,
                "IDX-000300", "INDEX_CLOSE_V1", "{\"indexCode\":\"000300\"}",
                "{\"cash\":\"100.00\",\"positions\":[]}", "0.1", "{\"commissionMin\":\"5\"}",
                "NEXT_OPEN", "MARKET", "DAY", "spark-backtest-v1"));
    }
}
