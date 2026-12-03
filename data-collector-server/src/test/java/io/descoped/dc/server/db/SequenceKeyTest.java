package io.descoped.dc.server.db;

import io.descoped.dc.api.ids.TimeOrderedIds;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SequenceKeyTest {

    // LMDB's default
    static final int MAX_KEY_SIZE = 511;

    // S5: the length of the position was one signed byte, so a position over 127 bytes was read back as garbage
    @Test
    void thatALongPositionIsReadBackAsItWasWritten() {
        UUID id = TimeOrderedIds.generate();
        for (String position : new String[]{"1", "p".repeat(127), "p".repeat(128), "\u00e5".repeat(200), "p".repeat(MAX_KEY_SIZE - 18)}) {
            ByteBuffer buffer = new SequenceKey(id, position).toByteBuffer(ByteBuffer.allocateDirect(MAX_KEY_SIZE));

            assertEquals(new SequenceKey(id, position), SequenceKey.fromByteBuffer(buffer), position.length() + " characters");
        }
    }

    @Test
    void thatAPositionTheKeyCannotHoldIsRefused() {
        SequenceKey key = new SequenceKey(TimeOrderedIds.generate(), "p".repeat(MAX_KEY_SIZE - 17));
        ByteBuffer buffer = ByteBuffer.allocateDirect(MAX_KEY_SIZE);

        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class, () -> key.toByteBuffer(buffer));

        assertTrue(refused.getMessage().contains("at most " + (MAX_KEY_SIZE - 18) + " bytes"), refused.getMessage());
        assertEquals(0, buffer.position(), "nothing is written");
    }
}
