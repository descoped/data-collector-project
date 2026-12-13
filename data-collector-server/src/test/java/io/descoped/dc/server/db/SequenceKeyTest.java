package io.descoped.dc.server.db;

import io.descoped.dc.api.content.ContentStoreLimits;
import io.descoped.dc.api.ids.TimeOrderedIds;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SequenceKeyTest {

    // LMDB's default
    static final int MAX_KEY_SIZE = 511;

    static ByteBuffer key(SequenceKey key) {
        return key.toByteBuffer(ByteBuffer.allocateDirect(SequenceKey.KEY_BYTES));
    }

    // S5: the length of the position was one signed byte, so a position over 127 bytes was read back as garbage; and
    // dup-1: the key held a position of at most 493 bytes, though a store takes 2000
    @Test
    void thatAPositionIsReadBackAsItWasWritten() {
        UUID id = TimeOrderedIds.generate();
        for (String position : new String[]{"1", "p".repeat(127), "p".repeat(128), "å".repeat(200), "p".repeat(MAX_KEY_SIZE),
                "p".repeat(ContentStoreLimits.DEFAULT_MAX_POSITION_BYTES), "å".repeat(ContentStoreLimits.DEFAULT_MAX_POSITION_BYTES / 2)}) {
            SequenceKey written = new SequenceKey(id, position);

            assertEquals(written, SequenceKey.fromByteBuffers(key(written), written.positionToByteBuffer()), position.length() + " characters");
        }
    }

    @Test
    void thatTheKeyIsTheSameLengthForEveryPositionAndTellsPositionsApart() {
        UUID id = TimeOrderedIds.generate();
        ByteBuffer short1 = key(new SequenceKey(id, "1"));
        ByteBuffer long1 = key(new SequenceKey(id, "p".repeat(2000)));
        ByteBuffer short2 = key(new SequenceKey(id, "2"));

        assertEquals(SequenceKey.KEY_BYTES, short1.remaining());
        assertEquals(SequenceKey.KEY_BYTES, long1.remaining());
        assertTrue(SequenceKey.KEY_BYTES <= MAX_KEY_SIZE);
        assertNotEquals(short1, short2);
        assertNotEquals(short1, long1);
        // the same position, another message: the same first 32 bytes, the id after them
        ByteBuffer again = key(new SequenceKey(TimeOrderedIds.generate(), "1"));
        assertEquals(short1.slice(0, 32), again.slice(0, 32));
    }
}
