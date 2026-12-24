package io.descoped.dc.server.topics;

import io.descoped.dc.api.ids.TimeOrderedIds;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The id before an id or an instant, which a read of a topic starts after: a time-ordered id that no id comes between.
 */
class MessageBoundsTest {

    private static final long VARIANT = 0x8000_0000_0000_0000L;
    private static final long RAND_B = 0x3FFF_FFFF_FFFF_FFFFL;

    @Test
    void thatTheIdBeforeAnIdIsTheNextSmallerTimeOrderedOne() {
        UUID id = new UUID((5L << 16) | 0x7001L, VARIANT | 1);
        assertEquals(new UUID((5L << 16) | 0x7001L, VARIANT), MessageBounds.before(id));
        assertEquals(new UUID((5L << 16) | 0x7000L, VARIANT | RAND_B), MessageBounds.before(MessageBounds.before(id)));
        UUID firstOfItsTime = new UUID((5L << 16) | 0x7000L, VARIANT);
        UUID before = MessageBounds.before(firstOfItsTime);
        assertEquals(new UUID((4L << 16) | 0x7FFFL, VARIANT | RAND_B), before);
        assertTrue(MessageBounds.isTimeOrdered(before));
        assertNull(MessageBounds.before(new UUID(0x7000L, VARIANT)), "nothing is before the first id of all");
    }

    @Test
    void thatEveryIdOfAnInstantIsAfterTheBoundOfTheInstant() {
        UUID id = TimeOrderedIds.generate();
        UUID bound = MessageBounds.before(Instant.ofEpochMilli(TimeOrderedIds.timestamp(id)));
        assertTrue(TimeOrderedIds.ORDER.compare(bound, id) < 0);
        assertEquals(TimeOrderedIds.timestamp(id) - 1, TimeOrderedIds.timestamp(bound));
        assertNull(MessageBounds.before(Instant.EPOCH));
    }
}
