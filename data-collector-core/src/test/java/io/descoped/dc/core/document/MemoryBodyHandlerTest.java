package io.descoped.dc.core.document;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MemoryBodyHandlerTest {

    // the pieces a body arrives in may hold a token: once the body is whole, only the body holds it
    @Test
    void thatThePiecesAreWipedOnceTheBodyIsWhole() {
        byte[] first = {'t', 'o'};
        byte[] second = {'k', 'e', 'n'};
        List<byte[]> pieces = new ArrayList<>(List.of(first, second));

        byte[] whole = MemoryBodyHandler.assemble(pieces, 5);

        assertArrayEquals(new byte[]{'t', 'o', 'k', 'e', 'n'}, whole);
        assertArrayEquals(new byte[2], first);
        assertArrayEquals(new byte[3], second);
        assertTrue(pieces.isEmpty());
    }
}
