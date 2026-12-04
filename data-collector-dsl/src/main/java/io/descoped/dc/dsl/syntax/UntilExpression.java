package io.descoped.dc.dsl.syntax;

/**
 * <code>until ${...}</code>: the loop ends when the expression is true.
 *
 * @param span      where it is in the text
 * @param trivia    the comments and blank lines around it
 * @param condition the expression
 */
public record UntilExpression(Span span, Trivia trivia, Expression condition) implements PaginateLine {
}
