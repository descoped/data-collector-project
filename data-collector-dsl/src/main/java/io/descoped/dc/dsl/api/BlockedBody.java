package io.descoped.dc.dsl.api;

import io.descoped.dc.dsl.syntax.IntegerLiteral;
import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.Trivia;


/**
 * <code>blocked when body under size KB</code>, in a <code>limits</code> block: a 2xx answer smaller than this is a
 * block page, not content.
 *
 * @param span      where it is in the text
 * @param trivia    the comments and blank lines around it
 * @param kilobytes the size, in kilobytes of 1024 bytes
 */
public record BlockedBody(Span span, Trivia trivia, IntegerLiteral kilobytes) implements LimitLine {
}
