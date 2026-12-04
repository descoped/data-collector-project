package io.descoped.dc.dsl.syntax;

/**
 * <code>json-items</code>: the entries of a top-level JSON array, read as a stream.
 *
 * @param span where it is in the text
 * @param as   the name after <code>as</code>, or {@code null}
 */
public record JsonItemsTerm(Span span, Name as) implements Term {
}
