package io.descoped.dc.dsl.api;

import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.Trivia;

/**
 * <code>renews from header "name" [item "item" key "key"] as form</code>, in the block of a <code>budget</code>:
 * where an answer says when the budget renews, and how it writes the time.
 *
 * @param span   where it is in the text
 * @param trivia the comments and blank lines around it
 * @param header the header it is read from
 * @param form   how the time is written
 */
public record RenewsFrom(Span span, Trivia trivia, HeaderRead header, RenewsForm form) implements BudgetLine {
}
