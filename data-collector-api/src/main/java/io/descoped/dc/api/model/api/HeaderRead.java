package io.descoped.dc.api.model.api;

import io.descoped.dc.api.model.core.ModelCollections;

/**
 * A number in a header of an answer: the whole value, or the parameter of an item of the header read as a structured
 * list (RFC 9651), as in <code>header "RateLimit" item "default" key "r"</code>.
 *
 * @param header the name of the header
 * @param item   the item, or {@code null} for the whole value
 * @param key    the parameter of the item, or {@code null} for the whole value
 */
public record HeaderRead(String header, String item, String key) {

    /**
     * Creates the read.
     *
     * @param header the name of the header
     * @param item   the item, or {@code null}
     * @param key    the parameter of the item, or {@code null}
     * @throws NullPointerException     if the name is {@code null}
     * @throws IllegalArgumentException if a name is blank, or only one of the item and the key is given
     */
    public HeaderRead {
        ModelCollections.name(header, "header");
        ModelCollections.optionalName(item, "item");
        ModelCollections.optionalName(key, "key");
        if ((item == null) != (key == null)) {
            throw new IllegalArgumentException("an item and its key go together");
        }
    }

    /**
     * The whole value of a header.
     *
     * @param header the name of the header
     * @return the read
     */
    public static HeaderRead of(String header) {
        return new HeaderRead(header, null, null);
    }
}
