package io.descoped.dc.core.document;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/**
 * A {@link DecodingBodyHandler} that holds the decoded body in memory: the response of a request it receives has it as
 * its body. The pieces the body arrives in are wiped once the body is whole, or fails: the body is the one copy of them
 * dc keeps, and what reads a body that holds a token wipes it.
 */
public class MemoryBodyHandler extends DecodingBodyHandler<byte[]> {

    private final List<byte[]> pieces = new ArrayList<>();
    private int length;
    private volatile byte[] body = new byte[0];

    /**
     * Creates the handler.
     *
     * @param maxBytes the most decoded bytes it reads, at most what an array holds
     * @param bound    what sets the most, as the refusal of a larger body names it
     */
    public MemoryBodyHandler(long maxBytes, String bound) {
        super(maxBytes, bound);
    }

    @Override
    void write(ByteBuffer bytes) {
        byte[] piece = new byte[bytes.remaining()];
        bytes.get(piece);
        pieces.add(piece);
        length = Math.addExact(length, piece.length);
    }

    @Override
    void finished() {
        body = assemble(pieces, length);
    }

    @Override
    void release() {
        wipe(pieces);
    }

    // the pieces as one array; they are wiped and dropped
    static byte[] assemble(List<byte[]> pieces, int length) {
        byte[] whole = new byte[length];
        int at = 0;
        for (byte[] piece : pieces) {
            System.arraycopy(piece, 0, whole, at, piece.length);
            at += piece.length;
        }
        wipe(pieces);
        return whole;
    }

    private static void wipe(List<byte[]> pieces) {
        pieces.forEach(piece -> Arrays.fill(piece, (byte) 0));
        pieces.clear();
    }

    @Override
    public byte[] body() {
        return body;
    }

    @Override
    public Optional<byte[]> inMemory() {
        return Optional.of(body);
    }
}
