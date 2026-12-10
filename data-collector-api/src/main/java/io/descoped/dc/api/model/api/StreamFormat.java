package io.descoped.dc.api.model.api;

/**
 * The format of a response that {@link StreamItems} splits.
 */
public enum StreamFormat {

    /**
     * A JSON array: each of its elements is an item.
     */
    JSON,

    /**
     * An XML document: each child element of its root is an item.
     */
    XML
}
