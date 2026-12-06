package io.descoped.dc.dsl.syntax;

/**
 * A name as a term of a query: the value of that name, such as <code>key</code>, the key of an item.
 *
 * @param span where it is in the text
 * @param name the name
 * @param as   the name after <code>as</code>, or {@code null}
 */
public record NameTerm(Span span, Name name, Name as) implements Term {
}
