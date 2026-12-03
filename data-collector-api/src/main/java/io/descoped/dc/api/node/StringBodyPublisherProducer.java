package io.descoped.dc.api.node;

import io.descoped.dc.api.security.Masking;

/**
 * A producer of a request body from a text.
 *
 * @param text the text, a template
 */
public record StringBodyPublisherProducer(Template text) implements BodyPublisherProducer {

    /**
     * The kind, without the text: a body may hold a secret.
     *
     * @return the text for a log or a message
     */
    @Override
    public String toString() {
        return "StringBodyPublisherProducer[text=" + Masking.MASK + "]";
    }
}
