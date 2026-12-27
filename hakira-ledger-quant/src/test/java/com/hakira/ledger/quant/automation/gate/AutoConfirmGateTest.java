package com.hakira.ledger.quant.automation.gate;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** AutoConfirmGate 默认关闭/固定顺序/错误码。 */
class AutoConfirmGateTest {
    private static AutoConfirmGate.Facts allPass(boolean experimentOnly, boolean normal) {
        return new AutoConfirmGate.Facts(experimentOnly, normal, true, true, true, true, true, true, false, true, true, true, true);
    }
    @Test void allPass() { assertNull(AutoConfirmGate.evaluate(allPass(true, true))); }
    @Test void modeOffNeverAutoConfirms() {
        assertEquals("AUTO_CONFIRM_NOT_ALLOWED", AutoConfirmGate.evaluate(allPass(false, true)));
        assertEquals("AUTO_CONFIRM_NOT_ALLOWED", AutoConfirmGate.evaluate(allPass(true, false)));
    }
    @Test void fixedOrderAndStableCodes() {
        AutoConfirmGate.Facts f = new AutoConfirmGate.Facts(true, true, true, false, false, false, false, false, true, false, false, false, false);
        assertEquals("AUTO_CONFIRM_NO_EXPERIMENT", AutoConfirmGate.evaluate(f));
        f = new AutoConfirmGate.Facts(true, true, true, true, false, false, false, false, true, false, false, false, false);
        assertEquals("AUTO_CONFIRM_NOT_REGISTERED", AutoConfirmGate.evaluate(f));
        f = new AutoConfirmGate.Facts(true, true, true, true, true, false, false, false, true, false, false, false, false);
        assertEquals("AUTO_CONFIRM_BEFORE_REGISTRATION", AutoConfirmGate.evaluate(f));
        f = new AutoConfirmGate.Facts(true, true, true, true, true, true, false, false, true, false, false, false, false);
        assertEquals("AUTO_CONFIRM_NOT_ALLOWED", AutoConfirmGate.evaluate(f));
        f = new AutoConfirmGate.Facts(true, true, true, true, true, true, true, false, true, false, false, false, false);
        assertEquals("AUTO_CONFIRM_OUT_OF_WINDOW", AutoConfirmGate.evaluate(f));
        f = new AutoConfirmGate.Facts(true, true, true, true, true, true, true, true, true, false, false, false, false);
        assertEquals("AUTO_CONFIRM_EXPERIMENT_STOPPED", AutoConfirmGate.evaluate(f));
        f = new AutoConfirmGate.Facts(true, true, true, true, true, true, true, true, false, false, false, false, false);
        assertEquals("AUTO_CONFIRM_STRATEGY_NOT_RULE_LINKED", AutoConfirmGate.evaluate(f));
        f = new AutoConfirmGate.Facts(true, true, true, true, true, true, true, true, false, true, false, false, false);
        assertEquals("AUTO_CONFIRM_STRATEGY_RULE_VERSION_MISMATCH", AutoConfirmGate.evaluate(f));
        f = new AutoConfirmGate.Facts(true, true, true, true, true, true, true, true, false, true, true, true, false);
        assertEquals("FORMAL_WINDOW_CLOSED", AutoConfirmGate.evaluate(f));
        f = new AutoConfirmGate.Facts(true, true, true, true, true, true, true, true, false, true, true, false, true);
        assertEquals("FORMAL_GATE_FAILED", AutoConfirmGate.evaluate(f));
    }
}
