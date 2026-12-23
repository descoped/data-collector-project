package io.descoped.dc.server.topics;

import java.time.Instant;
import java.util.UUID;

/**
 * The ids a read starts after, which need not be ids of messages: UUIDv7, whose first 48 bits are the time in
 * milliseconds, ordered as unsigned numbers.
 */
final class MessageBounds {

    private static final long RAND_A = 0x0FFFL;
    private static final long RAND_B = 0x3FFF_FFFF_FFFF_FFFFL;
    private static final long VERSION_7 = 0x7000L;
    private static final long VARIANT = 0x8000_0000_0000_0000L;
    private static final long LAST_TIME = 0xFFFF_FFFF_FFFFL;

    private MessageBounds() {
    }

    // whether an id is a time-ordered one
    static boolean isTimeOrdered(UUID id) {
        return id.version() == 7 && id.variant() == 2;
    }

    // the greatest id before every id of the instant's millisecond, or null when nothing is before it
    static UUID before(Instant instant) {
        long millis = Math.min(instant.toEpochMilli(), LAST_TIME);
        return millis <= 0 ? null : greatest(millis - 1);
    }

    // the greatest id before a time-ordered id, or null when nothing is before it
    static UUID before(UUID id) {
        long most = id.getMostSignificantBits();
        long least = id.getLeastSignificantBits();
        if ((least & RAND_B) != 0) {
            return new UUID(most, least - 1);
        }
        if ((most & RAND_A) != 0) {
            return new UUID(most - 1, VARIANT | RAND_B);
        }
        long millis = most >>> 16;
        return millis == 0 ? null : greatest(millis - 1);
    }

    private static UUID greatest(long millis) {
        return new UUID((millis << 16) | VERSION_7 | RAND_A, VARIANT | RAND_B);
    }
}
