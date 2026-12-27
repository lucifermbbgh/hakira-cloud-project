package com.hakira.ledger.quant.research.r2.support;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class R2WriteGuardTest {
    @Test
    void lockNameIsShortStableAndNaturalKeyBased() {
        String a = R2WriteGuard.lockName("fv", "checksum-aaaaaaaaaaaa");
        assertTrue(a.startsWith("hakira:r2:mk:fv:"));
        assertTrue(a.length() <= 64);
        assertEquals(a, R2WriteGuard.lockName("fv", "checksum-aaaaaaaaaaaa"));
        assertNotEquals(a, R2WriteGuard.lockName("fv", "checksum-bbbbbbbbbbbb"));
        assertNotEquals("hakira:r2:mk:fv:" + "checksum-aaaaaaaaaaaa".substring(0, 16), a);
        assertTrue(R2WriteGuard.lockName("exg", "EXP-GROUP").startsWith("hakira:r2:mk:exg:"));
    }
}