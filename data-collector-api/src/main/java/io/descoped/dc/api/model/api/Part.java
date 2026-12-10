package io.descoped.dc.api.model.api;

import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.model.core.ModelCollections;

import java.util.Objects;

/**
 * A part of a {@link Multipart} body: a text part, or a file part when it has a file name.
 *
 * @param name    the part's name
 * @param file    the part's file name, or {@code null} for a text part
 * @param value   the part's content
 * @param charset the name of the charset of the content, or {@code null} for UTF-8
 */
public record Part(String name, Value file, Value value, String charset) {

    /**
     * Creates the part.
     *
     * @param name    the part's name
     * @param file    the file name, or {@code null}
     * @param value   the content
     * @param charset the name of the charset, or {@code null}
     * @throws NullPointerException     if the name or the content is {@code null}
     * @throws IllegalArgumentException if the name or the charset is blank
     */
    public Part {
        ModelCollections.name(name, "name");
        Objects.requireNonNull(value, "value");
        ModelCollections.optionalName(charset, "charset");
    }
}
