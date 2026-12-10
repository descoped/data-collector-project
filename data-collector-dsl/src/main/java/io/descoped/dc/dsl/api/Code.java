package io.descoped.dc.dsl.api;

import io.descoped.dc.dsl.syntax.IntegerLiteral;
import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.SyntaxNode;


/**
 * A status code, <code>200</code>, or a range of them, <code>200..206</code>.
 *
 * @param span where it is in the text
 * @param from the code, or the first code of the range
 * @param to   the last code of the range, or {@code null} for one code
 */
public record Code(Span span, IntegerLiteral from, IntegerLiteral to) implements SyntaxNode {
}
