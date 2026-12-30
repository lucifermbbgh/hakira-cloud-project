package com.hakira.ledger.quant.human;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.Locale;

/** Formatting helpers for PHASE3-13 human-readable text; never creates financial numbers. */
public final class HumanTextFormatter {
    private HumanTextFormatter() {}

    public static String money(BigDecimal v) {
        if (v == null) return "未提供金额";
        return new DecimalFormat("#,##0.00", DecimalFormatSymbols.getInstance(Locale.CHINA)).format(v.setScale(2, RoundingMode.HALF_UP)) + " 元";
    }

    public static String largeAmount(BigDecimal v) {
        if (v == null) return "未提供金额";
        BigDecimal abs = v.abs();
        if (abs.compareTo(BigDecimal.valueOf(100000000L)) >= 0) return v.divide(BigDecimal.valueOf(100000000L), 2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString() + " 亿元";
        if (abs.compareTo(BigDecimal.valueOf(10000L)) >= 0) return v.divide(BigDecimal.valueOf(10000L), 2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString() + " 万元";
        return money(v);
    }

    public static String qty(Long q) {
        if (q == null) return "未提供数量";
        return q + " 股";
    }

    public static String pct(BigDecimal ratio, int digits) {
        if (ratio == null) return "未提供";
        return ratio.multiply(BigDecimal.valueOf(100)).setScale(digits, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString() + "%";
    }

    public static String topPercent(BigDecimal scorePercentile) {
        if (scorePercentile == null) return "无法判断";
        BigDecimal top = BigDecimal.ONE.subtract(scorePercentile).multiply(BigDecimal.valueOf(100));
        int rounded = Math.max(0, top.setScale(0, RoundingMode.HALF_UP).intValue());
        return "同行业前 " + Math.max(1, rounded) + "%";
    }

    public static String contribution(BigDecimal weight, BigDecimal scorePercentile) {
        if (weight == null || scorePercentile == null) return "无可比贡献";
        BigDecimal c = weight.multiply(scorePercentile).setScale(1, RoundingMode.HALF_UP);
        String total = weight.setScale(0, RoundingMode.HALF_UP).toPlainString();
        return c.stripTrailingZeros().toPlainString() + " / " + total + " 分";
    }

    public static String factorValue(String metricCode, BigDecimal value) {
        if (value == null) return "未提供";
        return switch (metricCode) {
            case "TREND_STRENGTH" -> pct(value, 1);
            case "ROC20" -> pct(value, 1);
            case "VOL20" -> pct(value, 1);
            case "AMT20" -> money(value);
            case "RSI14" -> value.setScale(1, RoundingMode.HALF_UP).toPlainString();
            default -> value.stripTrailingZeros().toPlainString();
        };
    }
}
