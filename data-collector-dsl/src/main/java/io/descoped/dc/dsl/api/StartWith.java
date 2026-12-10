package io.descoped.dc.dsl.api;

import io.descoped.dc.dsl.syntax.IntegerLiteral;
import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.Trivia;


/**
 * <code>start with count at once</code>, in a <code>limits</code> block: where the host limiter starts the host when
 * it knows nothing of it yet.
 *
 * @param span   where it is in the text
 * @param trivia the comments and blank lines around it
 * @param count  the requests at once to start with
 */
public record StartWith(Span span, Trivia trivia, IntegerLiteral count) implements LimitLine {
}
