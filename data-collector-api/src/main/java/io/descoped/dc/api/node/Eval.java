package io.descoped.dc.api.node;

/**
 * A query that evaluates an expression, optionally after binding the result of a sub-query to a variable.
 *
 * @param query      the sub-query whose result is bound to {@code bind}, or {@code null} if none is set
 * @param bind       the name of the variable the sub-query's result is bound to
 * @param expression the expression, whose value is the query's result
 */
public record Eval(Query query, String bind, Expression expression) implements Query {
}
