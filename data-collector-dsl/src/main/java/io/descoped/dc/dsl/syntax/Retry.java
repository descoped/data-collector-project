package io.descoped.dc.dsl.syntax;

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
