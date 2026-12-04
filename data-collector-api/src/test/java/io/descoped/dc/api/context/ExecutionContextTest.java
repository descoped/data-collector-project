package io.descoped.dc.api.context;

import io.descoped.dc.api.CorrelationIds;
import org.junit.jupiter.api.Test;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The execution context of today's engine: its global state, and the correlation ids bound to it.
 */
class ExecutionContextTest {

    @Test
    void thatTheValueIsStoredOnceAndReturned() {
        ExecutionContext context = ExecutionContext.empty();
        AtomicInteger calls = new AtomicInteger();
        String first = context.globalStateIfAbsent("key", () -> "value-" + calls.incrementAndGet());
        String second = context.globalStateIfAbsent("key", () -> "value-" + calls.incrementAndGet());
        assertEquals("value-1", first);
        assertEquals("value-1", second);
        assertEquals(1, calls.get());
    }

    @Test
    void thatCorrelationIdIsBoundAndUnboundFromContext() {
        ExecutionContext context = ExecutionContext.empty();
        CorrelationIds cid = CorrelationIds.of(context);
        UUID uuid = cid.add();
        assertEquals(cid.first(), uuid);
        assertEquals(cid.last(), uuid);
    }
}
