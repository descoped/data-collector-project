package io.descoped.dc.core.executor;

import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;

// the timeouts the event of a run's start tells are whole seconds, a part of a second rounded up, so a timeout under
// a second is not told as none (0)
class ModelEngineRunTest {

    @Test
    void aTimeoutIsToldInWholeSecondsRoundedUp() {
        assertEquals(0, ModelEngineRun.seconds(Duration.ZERO));
        assertEquals(1, ModelEngineRun.seconds(Duration.ofMillis(500)));
        assertEquals(15, ModelEngineRun.seconds(Duration.ofSeconds(15)));
        assertEquals(61, ModelEngineRun.seconds(Duration.ofMillis(60_001)));
        assertEquals(Integer.MAX_VALUE, ModelEngineRun.seconds(Duration.ofDays(100_000)));
    }
}
