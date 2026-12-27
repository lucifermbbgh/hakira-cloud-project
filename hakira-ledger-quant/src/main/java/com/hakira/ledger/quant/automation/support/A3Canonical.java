package com.hakira.ledger.quant.automation.support;

import com.hakira.ledger.quant.research.r2.support.R2CanonicalJson;
import com.hakira.ledger.quant.research.support.ResearchSupport;

/** A3 canonical JSON / SHA-256 工具（复用 R2 canonical 规则）。 */
public final class A3Canonical {
    private A3Canonical() {}
    public static String canonical(Object value) { return R2CanonicalJson.canonical(value); }
    public static String sha256(Object value) { return R2CanonicalJson.sha256(value); }
    public static String sha256Text(String value) { return ResearchSupport.sha256Hex(value); }
    public static String truncate(String s, int max) { return s == null || s.length() <= max ? s : s.substring(0, max); }
}
