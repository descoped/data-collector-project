package io.descoped.dc.dsl.api;

import io.descoped.dc.dsl.syntax.DurationLiteral;
import io.descoped.dc.dsl.syntax.IntegerLiteral;
import io.descoped.dc.dsl.syntax.RequestLine;
import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.Trivia;


/**
 * <code>retry while status every duration</code>: ask again while the answer has this status.
 *
 * @param span   where it is in the text
 * @param trivia the comments and blank lines around it
 * @param status the status
 * @param every  the time between two tries
 */
public record Retry(Span span, Trivia trivia, IntegerLiteral status, DurationLiteral every) implements RequestLine {
}
