package com.hakira.ledger.spark.r2.engine;

import com.hakira.ledger.spark.r2.support.R2CanonicalJson;
import com.hakira.ledger.spark.r2.support.R2Checksums;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/** R2_BACKTEST_RESULT_V1：inputChecksum + canonical metrics + 有序 equity/trade 行。 */
public final class BacktestResultHasher {
    private BacktestResultHasher() {}

    public static String resultHash(String inputChecksum, Map<String, Object> metrics,
                                    List<BacktestEngine.EquityRow> equity,
                                    List<BacktestEngine.TradeRow> trades) {
        StringBuilder sb = new StringBuilder();
        sb.append("R2_BACKTEST_RESULT_V1\n");
        sb.append("inputChecksum=").append(inputChecksum).append('\n');
        sb.append("metrics=").append(R2CanonicalJson.canonical(metrics)).append('\n');
        List<BacktestEngine.EquityRow> es = new ArrayList<>(equity);
        es.sort(Comparator.comparing(BacktestEngine.EquityRow::tradeDate));
        for (BacktestEngine.EquityRow e : es) {
            sb.append("equity|").append(e.tradeDate()).append('|')
                    .append(n(e.equity())).append('|').append(n(e.equityIndex())).append('|')
                    .append(n(e.cash())).append('|').append(n(e.positionValue())).append('|')
                    .append(n(e.benchmarkValue())).append('|').append(n(e.benchmarkIndex())).append('|')
                    .append(n(e.benchmarkDailyReturn())).append('\n');
        }
        List<BacktestEngine.TradeRow> ts = new ArrayList<>(trades);
        ts.sort(Comparator.comparing(BacktestEngine.TradeRow::signalDate)
                .thenComparing(BacktestEngine.TradeRow::code)
                .thenComparing(BacktestEngine.TradeRow::side));
        for (BacktestEngine.TradeRow t : ts) {
            sb.append("trade|").append(t.signalDate()).append('|').append(t.code()).append('|')
                    .append(t.side()).append('|').append(t.status()).append('|')
                    .append(t.requestedQty()).append('|').append(t.filledQty()).append('|')
                    .append(t.expiredQty()).append('|').append(n(t.price())).append('|')
                    .append(n(t.amount())).append('|').append(n(t.commission())).append('|')
                    .append(n(t.stampDuty())).append('|').append(n(t.transferFee())).append('|')
                    .append(t.reasonCode() == null ? "\\N" : t.reasonCode()).append('\n');
        }
        return R2Checksums.sha256Hex(sb.toString());
    }

    private static String n(BigDecimal v) {
        return v == null ? "\\N" : v.toPlainString();
    }
}
