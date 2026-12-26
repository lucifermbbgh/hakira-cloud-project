package com.hakira.ledger.quant.alert.support;

import java.security.SecureRandom;
import java.time.format.DateTimeFormatter;

/** 告警侧 ID 生成：ALT-/ADP-/AOC-/ASP- + yyyyMMddHHmmss + '-' + 6 位随机 hex。 */
public final class AlertIds {
    private AlertIds() {}
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

    public static String next(String prefix) {
        String ts = AlertTime.now().format(TS);
        return prefix + "-" + ts + "-" + String.format("%06x", RANDOM.nextInt(0x1000000));
    }
}
