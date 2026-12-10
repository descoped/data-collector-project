package io.descoped.dc.dsl.api;

import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.Value;


/**
 * A whole number, <code>true</code> or <code>false</code> as a query of its own, which gives itself:
 * <code>stop when jq '.total' = 0</code>.
 *
 * @param span  where it is in the text
 * @param value the number or the boolean
 */
public record LiteralTerm(Span span, Value value) implements Term {
}
