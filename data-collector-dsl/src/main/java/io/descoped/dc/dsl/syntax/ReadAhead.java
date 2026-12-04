package io.descoped.dc.dsl.syntax;

/**
 * <code>read-ahead n</code>: how many positions before the end of a page the next page is fetched.
 *
 * @param span      where it is in the text
 * @param trivia    the comments and blank lines around it
 * @param positions the number of positions
 */
public record ReadAhead(Span span, Trivia trivia, IntegerLiteral positions) implements PaginateLine {
}
