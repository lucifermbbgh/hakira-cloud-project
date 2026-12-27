package com.hakira.ledger.spark.r2;

import com.hakira.ledger.spark.r2.support.R2Checksums;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** 与 quant R2Checksums 逐行文本一致（固定 SHA-256 向量由独立 Python 脚本复算）。 */
class R2ChecksumsTest {
    private static final String DH = "016bd8ce2f1d0cba691ce2cd2b7637afedae4873d275252a01781a739f3af5b0";
    private static final String DS = "1111111111111111111111111111111111111111111111111111111111111111";
    private static final String US = "2222222222222222222222222222222222222222222222222222222222222222";
    private static final String BH = "3333333333333333333333333333333333333333333333333333333333333333";
    private static final LocalDate FROM = LocalDate.parse("2026-12-23");
    private static final LocalDate TO = LocalDate.parse("2026-12-25");

    @Test
    void sha256AndNormalizeBasics() {
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
                R2Checksums.sha256Hex("abc"));
        assertEquals("0.1", R2Checksums.normalize(new BigDecimal("0.100000")));
        assertEquals("1", R2Checksums.normalize(new BigDecimal("1.000")));
        assertEquals("0", R2Checksums.normalize(BigDecimal.ZERO));
        assertNull(R2Checksums.normalize(null));
    }

    @Test
    void factorPanelInputFixedVector() {
        String h = R2Checksums.factorPanelInput("ROC20", "v1", DH, "DSV-20261225-0001", DS,
                "US-20261225-aaaaaaaaaaaa", US, FROM, TO, "spark-factor-v1");
        assertEquals("9df5dbc305e4cfc7ed202bef82160c6dae95b3d0e4819703b1f5f226d2723f92", h);
        assertNotEquals(h, R2Checksums.factorPanelInput("ROC20", "v1", DH, "DSV-20261225-0001", DS,
                "US-20261225-aaaaaaaaaaaa", US, FROM, TO.minusDays(1), "spark-factor-v1"));
    }

    @Test
    void factorValidationInputFixedVectorAndHorizonSort() {
        String panel = "9df5dbc305e4cfc7ed202bef82160c6dae95b3d0e4819703b1f5f226d2723f92";
        String h = R2Checksums.factorValidationInput("FP-20261225-11111111", panel, "ROC20", "v1", DH,
                FROM, TO, List.of(5, 1, 2), 5, 20, 20, "NEXT_OPEN_TO_CLOSE_V1", "spark-validation-v1");
        assertEquals("0de7b222bfb8331451635c16d794e8599e763a51e32d44eb32c5c4e8075ecc2e", h);
    }

    @Test
    void factorCorrelationInputFixedVector() {
        String panel = "9df5dbc305e4cfc7ed202bef82160c6dae95b3d0e4819703b1f5f226d2723f92";
        String h = R2Checksums.factorCorrelationInput("FP-20261225-11111111", panel,
                "FP-20261225-22222222", BH, FROM, TO, "SPEARMAN", 20, 20, "spark-validation-v1");
        assertEquals("2bdcc5ffc03fb94db94168b833764d47db7c662e9a7ae7d47352ad9184499976", h);
    }

    @Test
    void backtestInputFixedVectorSortsPanelsAndNormalizesParticipation() {
        String panel = "9df5dbc305e4cfc7ed202bef82160c6dae95b3d0e4819703b1f5f226d2723f92";
        List<R2Checksums.PanelRef> refs = List.of(
                new R2Checksums.PanelRef("FP-20261225-22222222", BH),
                new R2Checksums.PanelRef("FP-20261225-11111111", panel));
        String init = "{\"cash\":\"1000000.00\",\"positions\":[{\"avgCost\":\"10.000000\",\"code\":\"600000\",\"qty\":1000}]}";
        String fee = "{\"commissionMin\":\"5.00\",\"commissionRate\":\"0.00025\",\"lotSize\":100,\"model\":\"RESEARCH_FEE_V1\",\"stampDutyRate\":\"0.0005\",\"transferFeeRate\":\"0.00001\"}";
        String h = R2Checksums.backtestInput("SV-20261225-11111111", BH, "DSV-20261225-0001", DS,
                "US-20261225-aaaaaaaaaaaa", US, refs, FROM, TO, "IDX-000300", "INDEX_CLOSE_V1",
                "{\"indexCode\":\"000300\"}", init, new BigDecimal("0.100000"), fee,
                "NEXT_OPEN", "MARKET", "DAY", "spark-backtest-v1");
        assertEquals("8c9fc311e34479c8b64b7f1b8aedb1a0305d2dba3f5b839e3a2020c03caeec66", h);
    }
}
