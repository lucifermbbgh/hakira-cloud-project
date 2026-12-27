package com.hakira.ledger.spark.r2.engine;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/** 远期收益 NEXT_OPEN_TO_CLOSE_V1：t 信号 → t+1 开盘入场、t+h 收盘出场；NORMAL/open>0/close>0。 */
public final class ForwardReturnCalculator {
    private ForwardReturnCalculator() {}

    public record Bar(BigDecimal open, BigDecimal close, String tradeStatus) {}

    public record Sample(String code, BigDecimal factorValue, double forwardReturn) {}

    public record Window(LocalDate entryDate, LocalDate exitDate, boolean available) {}

    public static Window window(List<LocalDate> tradingDays, int signalIndex, int horizon) {
        int entryIdx = signalIndex + 1;
        int exitIdx = signalIndex + horizon;
        if (horizon < 1 || entryIdx >= tradingDays.size() || exitIdx >= tradingDays.size()) {
            LocalDate entry = entryIdx < tradingDays.size() && entryIdx >= 0 ? tradingDays.get(entryIdx) : null;
            LocalDate exit = exitIdx < tradingDays.size() && exitIdx >= 0 ? tradingDays.get(exitIdx) : null;
            return new Window(entry, exit, false);
        }
        return new Window(tradingDays.get(entryIdx), tradingDays.get(exitIdx), true);
    }

    /** 返回通过过滤的横截面样本（按 code 升序）；factorValues 只应含 OK/non-null 值。 */
    public static List<Sample> crossSection(Window w, Map<String, BigDecimal> factorValues,
                                            Map<LocalDate, Map<String, Bar>> barsByDate) {
        List<Sample> out = new ArrayList<>();
        if (!w.available() || factorValues == null || factorValues.isEmpty()) return out;
        Map<String, Bar> entryBars = barsByDate.getOrDefault(w.entryDate(), Map.of());
        Map<String, Bar> exitBars = barsByDate.getOrDefault(w.exitDate(), Map.of());
        for (Map.Entry<String, BigDecimal> e : factorValues.entrySet()) {
            if (e.getValue() == null) continue;
            Bar eb = entryBars.get(e.getKey());
            if (eb == null || !"NORMAL".equals(eb.tradeStatus())) continue;
            if (eb.open() == null || eb.open().signum() <= 0) continue;
            Bar xb = exitBars.get(e.getKey());
            if (xb == null || xb.close() == null || xb.close().signum() <= 0) continue;
            double r = xb.close().doubleValue() / eb.open().doubleValue() - 1.0;
            out.add(new Sample(e.getKey(), e.getValue(), r));
        }
        out.sort(Comparator.comparing(Sample::code));
        return out;
    }
}
