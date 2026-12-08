package io.descoped.dc.dsl.syntax;

/**
 * <code>go to url</code>: a step of a journey that opens a URL in its browser session.
 *
 * @param span   where it is in the text
 * @param trivia the comments and blank lines around it
 * @param url    the URL
 */
public record GoTo(Span span, Trivia trivia, Value url) implements JourneyLine {
}
