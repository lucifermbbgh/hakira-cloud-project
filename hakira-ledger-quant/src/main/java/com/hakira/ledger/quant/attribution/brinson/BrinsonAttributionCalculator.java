package com.hakira.ledger.quant.attribution.brinson;

import java.math.BigDecimal;
import java.math.MathContext;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Pure Brinson-Fachler arithmetic attribution. No I/O, no rounding until presentation. */
public final class BrinsonAttributionCalculator {
    private static final MathContext MC = MathContext.DECIMAL128;

    private BrinsonAttributionCalculator() {}

    public record SectorResult(String sectorCode, BigDecimal portfolioWeight, BigDecimal benchmarkWeight,
                               BigDecimal portfolioReturn, BigDecimal benchmarkReturn,
                               BigDecimal allocation, BigDecimal selection, BigDecimal interaction, BigDecimal total) {}

    public record DayResult(LocalDate date, BigDecimal portfolioReturn, BigDecimal benchmarkReturn,
                            BigDecimal excessReturn, BigDecimal allocationEffect, BigDecimal selectionEffect,
                            BigDecimal interactionEffect, BigDecimal totalEffect, List<SectorResult> sectors) {}

    /**
     * Brinson-Fachler with optional CASH sector:
     * allocation_i = (wp_i - wb_i) * (Rb_i - Rb);
     * selection_i = wb_i * (Rp_i - Rb_i);
     * interaction_i = (wp_i - wb_i) * (Rp_i - Rb_i).
     * For a CASH sector set wp=cash weight, wb=0, Rp=0, Rb=0.
     */
    public static DayResult calculate(LocalDate date, Map<String, BigDecimal> wp, Map<String, BigDecimal> rp,
                                      Map<String, BigDecimal> wb, Map<String, BigDecimal> rb) {
        Set<String> sectors = new LinkedHashSet<>();
        sectors.addAll(wp.keySet()); sectors.addAll(wb.keySet()); sectors.addAll(rp.keySet()); sectors.addAll(rb.keySet());
        BigDecimal portfolioReturn = BigDecimal.ZERO;
        BigDecimal benchmarkReturn = BigDecimal.ZERO;
        for (String s : sectors) {
            portfolioReturn = portfolioReturn.add(wp.getOrDefault(s, BigDecimal.ZERO).multiply(rp.getOrDefault(s, BigDecimal.ZERO), MC), MC);
            benchmarkReturn = benchmarkReturn.add(wb.getOrDefault(s, BigDecimal.ZERO).multiply(rb.getOrDefault(s, BigDecimal.ZERO), MC), MC);
        }
        List<SectorResult> rows = new ArrayList<>();
        BigDecimal alloc = BigDecimal.ZERO, sel = BigDecimal.ZERO, inter = BigDecimal.ZERO;
        for (String s : sectors) {
            BigDecimal wpi = wp.getOrDefault(s, BigDecimal.ZERO);
            BigDecimal wbi = wb.getOrDefault(s, BigDecimal.ZERO);
            BigDecimal rpi = rp.getOrDefault(s, BigDecimal.ZERO);
            BigDecimal rbi = rb.getOrDefault(s, BigDecimal.ZERO);
            BigDecimal a = wpi.subtract(wbi, MC).multiply(rbi.subtract(benchmarkReturn, MC), MC);
            BigDecimal se = wbi.multiply(rpi.subtract(rbi, MC), MC);
            BigDecimal it = wpi.subtract(wbi, MC).multiply(rpi.subtract(rbi, MC), MC);
            alloc = alloc.add(a, MC); sel = sel.add(se, MC); inter = inter.add(it, MC);
            rows.add(new SectorResult(s, wpi, wbi, rpi, rbi, a, se, it, a.add(se, MC).add(it, MC)));
        }
        BigDecimal total = alloc.add(sel, MC).add(inter, MC);
        return new DayResult(date, portfolioReturn, benchmarkReturn, portfolioReturn.subtract(benchmarkReturn, MC),
                alloc, sel, inter, total, rows);
    }
}
