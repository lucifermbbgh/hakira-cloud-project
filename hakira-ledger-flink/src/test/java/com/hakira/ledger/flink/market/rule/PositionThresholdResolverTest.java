package com.hakira.ledger.flink.market.rule;

import com.hakira.ledger.flink.market.model.PortfolioThresholdRow;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import static com.hakira.ledger.flink.market.MarketTestSupport.row;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** §5.5 阈值解析：ITEM 覆盖 DEFAULT、止损取最大负值、止盈取最小正值、相同 pct 取 portfolioId 升序。 */
class PositionThresholdResolverTest {

    @Test
    void stopLossTakesClosestToZeroAmongValidCandidates() {
        List<PortfolioThresholdRow> rows = List.of(
                row("PF-PAPER", "-0.06", "0.20", "-0.06", null, true),
                row("PF-002", "-0.08", "0.15", null, null, false));
        PositionThresholdResolver.Resolution res = PositionThresholdResolver.resolveStopLoss(rows);
        assertEquals(new BigDecimal("-0.06"), res.effectivePct);
        assertEquals("PF-PAPER", res.selectedPortfolioId);
        assertEquals(2, res.candidates.size());
        assertEquals("DEFAULT", res.candidates.get(0).source);
        assertEquals("ITEM", res.candidates.get(1).source);
    }

    @Test
    void itemDisabledFallsBackToDefaultAndInvalidSignIsIgnored() {
        List<PortfolioThresholdRow> rows = new ArrayList<>();
        rows.add(row("PF-A", "-0.10", "0.20", "-0.02", "0.05", false)); // item disabled -> fallback DEFAULT
        rows.add(row("PF-B", "-0.05", "0.10", "0.03", "-0.01", true));  // invalid signs for both -> fallback DEFAULT
        // item_enabled 且 item 非空时用 item；item 符号非法 → 该组合无候选（不回落 DEFAULT）
        PositionThresholdResolver.Resolution stop = PositionThresholdResolver.resolveStopLoss(rows);
        assertEquals(new BigDecimal("-0.10"), stop.effectivePct);
        assertEquals("PF-A", stop.selectedPortfolioId);
        assertEquals(1, stop.candidates.size());

        PositionThresholdResolver.Resolution take = PositionThresholdResolver.resolveTakeProfit(rows);
        assertEquals(new BigDecimal("0.20"), take.effectivePct);
        assertEquals("PF-A", take.selectedPortfolioId);
        assertEquals(1, take.candidates.size());
    }

    @Test
    void takeProfitTakesSmallestPositiveAndItemOverridesDefault() {
        List<PortfolioThresholdRow> rows = List.of(
                row("PF-2", "-0.05", "0.15", null, null, false),
                row("PF-1", "-0.05", "0.20", null, "0.10", true));
        PositionThresholdResolver.Resolution res = PositionThresholdResolver.resolveTakeProfit(rows);
        assertEquals(new BigDecimal("0.10"), res.effectivePct);
        assertEquals("PF-1", res.selectedPortfolioId);
        assertEquals("ITEM", res.candidates.get(0).source);
    }

    @Test
    void tiesUseSmallestPortfolioIdAndEmptyCandidatesYieldNull() {
        List<PortfolioThresholdRow> rows = List.of(
                row("PF-B", "-0.05", "0.10", null, null, false),
                row("PF-A", "-0.05", "0.10", null, null, false));
        assertEquals("PF-A", PositionThresholdResolver.resolveStopLoss(rows).selectedPortfolioId);
        assertEquals("PF-A", PositionThresholdResolver.resolveTakeProfit(rows).selectedPortfolioId);
        assertNull(PositionThresholdResolver.resolveStopLoss(List.of(row("PF-X", null, null, null, null, true))));
        assertNull(PositionThresholdResolver.resolveTakeProfit(List.of()));
    }
}