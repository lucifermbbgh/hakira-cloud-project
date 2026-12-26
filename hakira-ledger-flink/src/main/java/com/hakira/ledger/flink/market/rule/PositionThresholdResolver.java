package com.hakira.ledger.flink.market.rule;

import com.hakira.ledger.flink.market.model.PortfolioThresholdRow;

import java.io.Serializable;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * §5.5 POSITION_STOP_LOSS / POSITION_TAKE_PROFIT 的有效阈值解析：
 * 每个组合取 ITEM（item_enabled=1 且 item pct 非空）否则 DEFAULT；止损只认 pct<0（取最大，最接近 0），
 * 止盈只认 pct>0（取最小）；相同 pct 按 portfolioId 升序取第一个（EARLIEST_TRIGGER）。
 */
public final class PositionThresholdResolver {
    private PositionThresholdResolver() {}

    public static class Candidate implements Serializable {
        private static final long serialVersionUID = 1L;
        public String portfolioId;
        public BigDecimal pct;
        public String source; // ITEM / DEFAULT

        public Candidate() {}
        public Candidate(String portfolioId, BigDecimal pct, String source) {
            this.portfolioId = portfolioId; this.pct = pct; this.source = source;
        }
    }

    public static class Resolution implements Serializable {
        private static final long serialVersionUID = 1L;
        public BigDecimal effectivePct;
        public String selectedPortfolioId;
        public List<Candidate> candidates = new ArrayList<>();
    }

    public static Resolution resolveStopLoss(List<PortfolioThresholdRow> rows) { return resolve(rows, true); }

    public static Resolution resolveTakeProfit(List<PortfolioThresholdRow> rows) { return resolve(rows, false); }

    static Resolution resolve(List<PortfolioThresholdRow> rows, boolean stopLoss) {
        if (rows == null) return null;
        List<PortfolioThresholdRow> sorted = new ArrayList<>(rows);
        sorted.sort(Comparator.comparing(r -> r.portfolioId == null ? "" : r.portfolioId));
        List<Candidate> candidates = new ArrayList<>();
        for (PortfolioThresholdRow r : sorted) {
            BigDecimal pct = null;
            String src = null;
            if (r.itemEnabled && (stopLoss ? r.itemStopLossPct : r.itemTakeProfitPct) != null) {
                pct = stopLoss ? r.itemStopLossPct : r.itemTakeProfitPct;
                src = "ITEM";
            } else if ((stopLoss ? r.defaultStopLossPct : r.defaultTakeProfitPct) != null) {
                pct = stopLoss ? r.defaultStopLossPct : r.defaultTakeProfitPct;
                src = "DEFAULT";
            }
            if (pct == null) continue;
            boolean valid = stopLoss ? pct.signum() < 0 : pct.signum() > 0;
            if (!valid) continue;
            candidates.add(new Candidate(r.portfolioId, pct, src));
        }
        if (candidates.isEmpty()) return null;
        Candidate best = null;
        for (Candidate c : candidates) {
            if (best == null) { best = c; continue; }
            int cmp = c.pct.compareTo(best.pct);
            if ((stopLoss && cmp > 0) || (!stopLoss && cmp < 0)) {
                best = c;
            } else if (cmp == 0 && c.portfolioId != null && best.portfolioId != null
                    && c.portfolioId.compareTo(best.portfolioId) < 0) {
                best = c;
            }
        }
        Resolution out = new Resolution();
        out.candidates = candidates;
        out.effectivePct = best.pct;
        out.selectedPortfolioId = best.portfolioId;
        return out;
    }
}
