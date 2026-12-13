package io.descoped.dc.core.engine;

import io.descoped.dc.core.document.DocumentKind;

import java.util.function.Function;

/**
 * The document a query reads: a response body, decoded, with its kind ({@link DocumentKind}), or an item (of {@code items}, or an element of an
 * {@code each}) as the query that split it gave it, with its bytes, written when they are first needed: to store the
 * item, or for a query of another language to read it.
 */
public final class Doc {

    private final Object node;
    private final Function<Object, byte[]> writer;
    private volatile byte[] bytes;
    private final DocumentKind kind;

    private Doc(Object node, Function<Object, byte[]> writer, byte[] bytes, DocumentKind kind) {
        this.node = node;
        this.writer = writer;
        this.bytes = bytes;
        this.kind = kind;
    }

    /**
     * A body, not parsed yet.
     *
     * @param bytes the body
     * @param kind  its kind
     * @return the document
     */
    public static Doc response(byte[] bytes, DocumentKind kind) {
        return new Doc(null, null, bytes, kind);
    }

    /**
     * An item, as the query that split it gave it.
     *
     * @param node   the item
     * @param writer writes the item as the bytes that are stored
     * @return the document
     */
    public static Doc item(Object node, Function<Object, byte[]> writer) {
        return new Doc(node, writer, null, null);
    }

    /**
     * The kind of a body.
     *
     * @return the kind, or {@code null} for an item
     */
    DocumentKind kind() {
        return kind;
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
    public byte[] bytes() {
        byte[] written = bytes;
        if (written == null && node != null) {
            // two threads may both write the item; the race is benign, since a writer gives the same bytes each time
            written = writer.apply(node);
            bytes = written;
        }
        return written;
    }
}
