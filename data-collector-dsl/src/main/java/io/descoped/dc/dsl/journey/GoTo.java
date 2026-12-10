package io.descoped.dc.dsl.journey;

import io.descoped.dc.dsl.syntax.JourneyLine;
import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.Trivia;
import io.descoped.dc.dsl.syntax.Value;


/**
 * <code>go to url</code>: a step of a journey that opens a URL in its browser session.
 *
 * @param span   where it is in the text
 * @param trivia the comments and blank lines around it
 * @param url    the URL
 */
public record GoTo(Span span, Trivia trivia, Value url) implements JourneyLine {
}
