package com.hakira.ledger.spark.b3;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FullAuditCatalogTest {
    @Test
    void fixedEightRulesAndFivePlusThreeSplit() {
        assertEquals(8, FullAuditCatalog.RULES.size());
        Set<String> codes = new HashSet<>();
        long daily = 0, recon = 0;
        for (FullAuditCatalog.Rule r : FullAuditCatalog.RULES) {
            assertTrue(codes.add(r.ruleCode()));
            if (FullAuditCatalog.DAILY_ANOMALY.equals(r.deliveryClass())) daily++;
            else if (FullAuditCatalog.RECONCILE_ONLY.equals(r.deliveryClass())) recon++;
            assertFalseBlank(r.ruleName()); assertFalseBlank(r.severity()); assertFalseBlank(r.subjectType());
        }
        assertEquals(5, daily); assertEquals(3, recon);
    }

    @Test
    void cashMismatchIsVersion20AndOverlapRulesAreReconcileOnly() {
        assertEquals("2.0", FullAuditCatalog.get("CASH_MISMATCH").ruleVersion());
        assertEquals("1.0", FullAuditCatalog.get("COST_MISMATCH").ruleVersion());
        assertEquals(FullAuditCatalog.RECONCILE_ONLY, FullAuditCatalog.get("BIG_AMOUNT").deliveryClass());
        assertEquals(FullAuditCatalog.RECONCILE_ONLY, FullAuditCatalog.get("FILL_WITHOUT_VOUCHER").deliveryClass());
        assertEquals(FullAuditCatalog.RECONCILE_ONLY, FullAuditCatalog.get("NEGATIVE_CASH").deliveryClass());
        assertEquals(FullAuditCatalog.DAILY_ANOMALY, FullAuditCatalog.get("DUPLICATE_VOUCHER").deliveryClass());
    }

    @Test
    void subjectTypeIsSeparateFromSubjectId() {
        assertEquals("TRADE_FILL", FullAuditCatalog.get("BIG_AMOUNT").subjectType());
        assertEquals("TRADE_ACCOUNT", FullAuditCatalog.get("NEGATIVE_CASH").subjectType());
        assertEquals("TRADE_VOUCHER_LINK", FullAuditCatalog.get("VOUCHER_WITHOUT_FILL").subjectType());
        assertEquals("JOURNAL_ENTRY", FullAuditCatalog.get("DUPLICATE_VOUCHER").subjectType());
        assertEquals("GLOBAL", FullAuditCatalog.get("COST_MISMATCH").subjectType());
        assertThrows(IllegalArgumentException.class, () -> FullAuditCatalog.get("NOPE"));
    }

    private static void assertFalseBlank(String s) { assertTrue(s != null && !s.isBlank()); }
}
