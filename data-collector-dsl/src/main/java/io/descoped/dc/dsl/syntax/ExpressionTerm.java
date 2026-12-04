package io.descoped.dc.dsl.syntax;

/**
 * <code>${...}</code> as a term of a query.
 *
 * @param span       where it is in the text
 * @param expression the expression
 * @param as         the name after <code>as</code>, or {@code null}
 */
public record ExpressionTerm(Span span, Expression expression, Name as) implements Term {
}
