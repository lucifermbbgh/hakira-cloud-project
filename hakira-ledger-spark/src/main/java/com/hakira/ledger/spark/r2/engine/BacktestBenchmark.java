package com.hakira.ledger.spark.r2.engine;

import com.hakira.ledger.spark.r2.support.R2JobException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** 基准 INDEX_CLOSE_V1：benchmarkDailyReturn=close_t/close_prev−1；B_0=1，B_i=B_{i−1}×(1+ret_i)。 */
public final class BacktestBenchmark {
    private BacktestBenchmark() {}

    public record Row(BigDecimal value, BigDecimal index, BigDecimal dailyReturn) {}

    public static Map<LocalDate, Row> compute(List<LocalDate> tradingDays, Map<LocalDate, BigDecimal> closes) {
        TreeMap<LocalDate, BigDecimal> sorted = new TreeMap<>();
        if (closes != null) {
            for (Map.Entry<LocalDate, BigDecimal> e : closes.entrySet()) {
                if (e.getKey() != null && e.getValue() != null) sorted.put(e.getKey(), e.getValue());
            }
        }
        Map<LocalDate, Row> out = new LinkedHashMap<>();
        BigDecimal prevIndex = BigDecimal.ONE.setScale(10, RoundingMode.HALF_UP);
        for (int i = 0; i < tradingDays.size(); i++) {
            LocalDate d = tradingDays.get(i);
            BigDecimal close = sorted.get(d);
            if (close == null) {
                throw new R2JobException("BENCHMARK_DATA_INCOMPLETE", "no benchmark close at " + d);
            }
            BigDecimal value = close.setScale(6, RoundingMode.HALF_UP);
            if (i == 0) {
                out.put(d, new Row(value, prevIndex, null));
                continue;
            }
            Map.Entry<LocalDate, BigDecimal> prev = sorted.headMap(d, false).lastEntry();
            if (prev == null) {
                throw new R2JobException("BENCHMARK_DATA_INCOMPLETE", "no previous benchmark close before " + d);
            }
            BigDecimal ret = close.divide(prev.getValue(), 16, RoundingMode.HALF_UP)
                    .subtract(BigDecimal.ONE).setScale(10, RoundingMode.HALF_UP);
            BigDecimal idx = prevIndex.multiply(BigDecimal.ONE.add(ret)).setScale(10, RoundingMode.HALF_UP);
            out.put(d, new Row(value, idx, ret));
            prevIndex = idx;
        }
        return out;
    }
}
