package io.descoped.dc.dsl.journey;

import io.descoped.dc.dsl.api.Query;
import io.descoped.dc.dsl.syntax.DurationLiteral;
import io.descoped.dc.dsl.syntax.JourneyLine;
import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.Trivia;
import io.descoped.dc.dsl.syntax.Value;


/**
 * <code>wait for url value up to duration</code>, <code>wait for text value up to duration</code>, <code>wait for
 * query up to duration</code> or <code>wait for redirect up to duration</code>: a step of a journey that waits until
 * the page matches, or the issuer's redirect is caught, at most the duration.
 *
 * @param span    where it is in the text
 * @param trivia  the comments and blank lines around it
 * @param kind    what it waits for
 * @param element the selector of the element, for {@link WaitKind#ELEMENT}; else {@code null}
 * @param value   the URL or the text, for {@link WaitKind#URL} and {@link WaitKind#TEXT}; else {@code null}
 * @param upTo    the longest wait
 */
public record WaitFor(Span span, Trivia trivia, WaitKind kind, Query element, Value value, DurationLiteral upTo)
        implements JourneyLine {
}
