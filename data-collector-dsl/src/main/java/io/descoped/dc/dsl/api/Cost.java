package io.descoped.dc.dsl.api;

import io.descoped.dc.dsl.syntax.IntegerLiteral;
import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.StringLiteral;
import io.descoped.dc.dsl.syntax.Trivia;

/**
 * <code>cost units [plus n per item query | or header "name" | or query] [for [method] "path"]</code>, in a
 * <code>limits</code> block: the units an attempt to the host spends of its budgets.
 *
 * @param span   where it is in the text
 * @param trivia the comments and blank lines around it
 * @param units  the units spent before the attempt starts
 * @param answer what the answer adds or tells, or {@code null} when it does neither
 * @param method the method it holds for, as written ({@code get}, {@code head}, ...), or {@code null} for any
 * @param path   the path it holds for, or {@code null} for every request
 */
public record Cost(Span span, Trivia trivia, IntegerLiteral units, CostAnswer answer, String method,
                   StringLiteral path) implements LimitLine {
}
