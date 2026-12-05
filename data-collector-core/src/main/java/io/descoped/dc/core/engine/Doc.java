package io.descoped.dc.core.engine;

import java.util.function.Function;

/**
 * The document a query reads: a response body as it came, or an item (of {@code items}, or an element of an
 * {@code each}) as the query that split it gave it, with its bytes, written when they are first needed: to store the
 * item, or for a query of another language to read it.
 */
final class Doc {

    private final Object node;
    private final Function<Object, byte[]> writer;
    private volatile byte[] bytes;

    private Doc(Object node, Function<Object, byte[]> writer, byte[] bytes) {
        this.node = node;
        this.writer = writer;
        this.bytes = bytes;
    }

    /**
     * A body, not parsed yet.
     *
     * @param bytes the body
     * @return the document
     */
    static Doc of(byte[] bytes) {
        return new Doc(null, null, bytes);
    }

    /**
     * An item, as the query that split it gave it.
     *
     * @param node   the item
     * @param writer writes the item as the bytes that are stored
     * @return the document
     */
    static Doc item(Object node, Function<Object, byte[]> writer) {
        return new Doc(node, writer, null);
    }

    /**
     * The item as its query gave it.
     *
     * @return the item, or {@code null} for a body
     */
    Object node() {
        return node;
    }

    /**
     * The bytes: the body, or the item as its query writes it.
     *
     * @return the bytes
     */
    byte[] bytes() {
        byte[] written = bytes;
        if (written == null && node != null) {
            // two threads may both write the item; the race is benign, since a writer gives the same bytes each time
            written = writer.apply(node);
            bytes = written;
        }
        return written;
    }
}
