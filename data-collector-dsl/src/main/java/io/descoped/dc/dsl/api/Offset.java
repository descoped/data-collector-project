package io.descoped.dc.dsl.api;

import io.descoped.dc.dsl.syntax.IntegerLiteral;
import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.SyntaxNode;


/**
 * <code>+ n</code> or <code>- n</code> after the query of a <code>next</code>: a whole number added to the query's
 * value, or taken from it.
 *
 * @param span   where it is in the text
 * @param minus  whether the sign is <code>-</code>
 * @param amount the whole number after the sign
 */
public record Offset(Span span, boolean minus, IntegerLiteral amount) implements SyntaxNode {
}
