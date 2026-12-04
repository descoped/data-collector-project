package io.descoped.dc.core.engine;

/**
 * The document a query reads: a response body as it came, or a part of a document (an item, an element of an
 * {@code each}) as its parser gave it, with its bytes.
 *
 * @param node  the parsed part, a JSON node or an XML document, or {@code null} for a body that is not parsed yet
 * @param bytes the bytes: the body, or the part as its parser writes it
 */
record Doc(Object node, byte[] bytes) {

    /**
     * A body, not parsed yet.
     *
     * @param bytes the body
     * @return the document
     */
    static Doc of(byte[] bytes) {
        return new Doc(null, bytes);
    }
}
