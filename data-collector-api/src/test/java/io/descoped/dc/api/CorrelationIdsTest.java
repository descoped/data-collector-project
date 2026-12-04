package io.descoped.dc.api;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CorrelationIdsTest {

    @Test
    void thatAnInterruptedGetKeepsTheInterrupt() {
        CorrelationIds cid = CorrelationIds.create();
        cid.add();
        Thread.currentThread().interrupt();
        assertThrows(RuntimeException.class, cid::get);
        assertTrue(Thread.interrupted(), "the interrupt is restored");
    }
}
