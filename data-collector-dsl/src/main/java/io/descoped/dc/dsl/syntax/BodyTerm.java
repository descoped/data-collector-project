package io.descoped.dc.dsl.syntax;

/**
 * <code>body</code>: the whole answer as text.
 *
 * @param span where it is in the text
 */
public record BodyTerm(Span span) implements Term {
}
