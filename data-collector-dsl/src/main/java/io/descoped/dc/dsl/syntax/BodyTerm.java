package io.descoped.dc.dsl.syntax;

/**
 * <code>body</code>: the whole answer as text.
 *
 * @param span where it is in the text
 * @param as   the name after <code>as</code>, or {@code null}
 */
public record BodyTerm(Span span, Name as) implements Term {
}
