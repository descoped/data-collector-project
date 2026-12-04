package io.descoped.dc.dsl.syntax;

/**
 * <code>var name = query</code> at the start of an items block: a variable read from the item.
 *
 * @param span   where it is in the text
 * @param trivia the comments and blank lines around it
 * @param name   the name of the variable
 * @param query  the query
 */
public record ItemVariable(Span span, Trivia trivia, Name name, Query query) implements Statement {
}
