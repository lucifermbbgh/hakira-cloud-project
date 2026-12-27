package com.hakira.ledger.spark.r2;

import com.hakira.ledger.spark.r2.support.R2JobArgs;
import com.hakira.ledger.spark.r2.support.R2Locks;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class R2LocksAndArgsTest {
    @Test
    void lockNamesMatchDesignAndFit64CharsWith48CharIds() {
        assertEquals("hakira:r2:fp:FP-20261225-11111111", R2Locks.panelLock("FP-20261225-11111111"));
        assertEquals("hakira:r2:vl:VL-20261225-11111111", R2Locks.validationLock("VL-20261225-11111111"));
        assertEquals("hakira:r2:fc:FC-20261225-11111111", R2Locks.correlationLock("FC-20261225-11111111"));
        assertEquals("hakira:r2:bt:BT-20261225-11111111", R2Locks.backtestLock("BT-20261225-11111111"));
        String id = "X".repeat(48);
        assertTrue(R2Locks.panelLock(id).length() <= 64);
        assertTrue(R2Locks.validationLock(id).length() <= 64);
        assertTrue(R2Locks.correlationLock(id).length() <= 64);
        assertTrue(R2Locks.backtestLock(id).length() <= 64);
    }

    @Test
    void jobArgsParseStrictAndTriggeredByDefault() {
        R2JobArgs a = R2JobArgs.parse(new String[]{"--panelId", "FP-1", "--triggeredBy", "qa"}, "panelId");
        assertEquals("FP-1", a.id());
        assertEquals("qa", a.triggeredBy());
        R2JobArgs b = R2JobArgs.parse(new String[]{"--validationId=VL-2"}, "validationId");
        assertEquals("VL-2", b.id());
        assertTrue(b.triggeredBy() != null && !b.triggeredBy().isBlank());
        assertThrows(IllegalArgumentException.class, () -> R2JobArgs.parse(new String[]{}, "panelId"));
        assertThrows(IllegalArgumentException.class, () -> R2JobArgs.parse(new String[]{"--x", "1"}, "panelId"));
        assertThrows(IllegalArgumentException.class, () -> R2JobArgs.parse(
                new String[]{"--panelId", "X".repeat(49)}, "panelId"));
    }
}
