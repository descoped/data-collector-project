package io.descoped.dc.dsl.syntax;

/**
 * <code>limit n entries</code>: stop after n entries.
 *
 * @param span    where it is in the text
 * @param trivia  the comments and blank lines around it
 * @param entries the number of entries
 */
public record Limit(Span span, Trivia trivia, IntegerLiteral entries) implements Header {
}
