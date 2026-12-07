package io.descoped.dc.core.document;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * A {@link DecodingBodyHandler} that holds the decoded body in memory: the response of a request it receives has it as
 * its body.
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
        byte[] whole = new byte[length];
        int at = 0;
        for (byte[] piece : pieces) {
            System.arraycopy(piece, 0, whole, at, piece.length);
            at += piece.length;
        }
        pieces.clear();
        body = whole;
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
