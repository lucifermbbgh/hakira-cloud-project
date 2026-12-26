package com.hakira.ledger.quant;

import org.junit.jupiter.api.BeforeAll;

/**
 * Workaround for Maven Surefire 3.6.0 regression (SUREFIRE-3460): the first captured console output on a
 * thread with a null TCCL (e.g. the Attach Listener printing the ByteBuddy dynamic-agent warning when
 * Mockito initializes) poisons StackWalkerStrategy with an NPE in its static initializer. Warming up the
 * console capture on the JUnit thread before any Mockito setup avoids the poisoned class.
 */
public abstract class SurefireWarmupBase {
    @BeforeAll
    public static void warmupSurefireConsoleCapture() {
        System.out.println("[quant-tests] surefire console warmup");
    }
}
