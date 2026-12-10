package io.descoped.dc.api.model.api;

import io.descoped.dc.api.model.core.ModelCollections;

import java.util.List;

/**
 * A multipart body.
 *
 * @param parts the parts, in the order written
 */
public record Multipart(List<Part> parts) implements RequestBody {

    /**
     * Creates the body, with an unmodifiable copy of its parts, in the order given.
     *
     * @param parts the parts
     * @throws NullPointerException if the parts are {@code null} or hold {@code null}
     */
    public Multipart {
        parts = ModelCollections.list(parts, "parts");
    }
}
