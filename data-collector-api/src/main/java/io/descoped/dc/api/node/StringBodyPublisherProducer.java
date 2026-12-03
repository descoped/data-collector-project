package io.descoped.dc.api.node;

/**
 * A producer of a request body from a text.
 *
 * @param text the text, a template
 */
public record StringBodyPublisherProducer(Template text) implements BodyPublisherProducer {
}
