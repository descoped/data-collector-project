package io.descoped.dc.dsl.syntax;

/**
 * <code>xml-items</code>: the children of an XML root, read as a stream.
 *
 * @param span where it is in the text
 * @param as   the name after <code>as</code>, or {@code null}
 */
public record XmlItemsTerm(Span span, Name as) implements Term {
}
