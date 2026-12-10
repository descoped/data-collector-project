package io.descoped.dc.dsl.api;

import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.Trivia;

/**
 * <code>left from header "name" [item "item" key "key"]</code>, in the block of a <code>budget</code>: where an
 * answer says what is left of the budget.
 *
 * @param span   where it is in the text
 * @param trivia the comments and blank lines around it
 * @param header the header it is read from
 */
public record LeftFrom(Span span, Trivia trivia, HeaderRead header) implements BudgetLine {
}
